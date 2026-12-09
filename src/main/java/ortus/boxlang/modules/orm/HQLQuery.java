/**
 * [BoxLang]
 *
 * Copyright [2023] [Ortus Solutions, Corp]
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package ortus.boxlang.modules.orm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.hibernate.Session;
import org.hibernate.metamodel.model.domain.EntityDomainType;

import ortus.boxlang.modules.orm.config.ORMKeys;
import ortus.boxlang.modules.orm.observability.ORMObserver;
import ortus.boxlang.runtime.BoxRuntime;
import ortus.boxlang.runtime.context.IBoxContext;
import ortus.boxlang.runtime.context.IJDBCCapableContext;
import ortus.boxlang.runtime.dynamic.casters.ArrayCaster;
import ortus.boxlang.runtime.dynamic.casters.BooleanCaster;
import ortus.boxlang.runtime.dynamic.casters.CastAttempt;
import ortus.boxlang.runtime.dynamic.casters.IntegerCaster;
import ortus.boxlang.runtime.dynamic.casters.StructCaster;
import ortus.boxlang.runtime.jdbc.QueryParameter;
import ortus.boxlang.runtime.scopes.Key;
import ortus.boxlang.runtime.types.Array;
import ortus.boxlang.runtime.types.IStruct;
import ortus.boxlang.runtime.types.Struct;

/**
 * HQL Query representation
 * This class is responsible for processing HQL queries, binding parameters,
 * and executing the query against the ORM session.
 *
 * @since 1.0.0
 */
public class HQLQuery {

	private Key							datasource;
	private Session						session;
	private ORMApp						ormApp;
	private IBoxContext					context;
	private ORMContext					ormContext;

	private List<QueryParameter>		parameters;
	private int							parameterCount;
	private IStruct						options;
	private String						hql;
	private List<String>				HQLWithParamTokens	= new ArrayList<>();
	/** The integer literals bound as parameters when the HQL compiles only that way (see {@link HQLLiteralBinder}). */
	private HQLLiteralBinder.Rewrite	literals;

	private static final String			UPDATE_PREFIX		= "UPDATE";
	private static final String			DELETE_PREFIX		= "DELETE";

	public HQLQuery( IBoxContext context, String hql, Object bindings, IStruct options ) {
		this.options		= options;
		this.context		= context.getParentOfType( IJDBCCapableContext.class );
		this.hql			= hql;

		this.ormContext		= ORMContext.getForContext( this.context );
		this.ormApp			= ormContext.requireORMApp();
		this.datasource		= options.containsKey( Key.datasource ) ? Key.of( options.getAsString( Key.datasource ) ) : null;
		this.session		= ormContext.getSession( datasource );

		this.parameterCount	= 0;
		this.parameters		= processBindings( bindings );
	}

	/**
	 * Create a query from HQL whose parameters are already numbered {@code ?1..?n} in order, one scalar value per
	 * placeholder (lists already expanded). Used by {@code entityCriteria()}, which builds its own HQL: nothing is parsed
	 * or rewritten, and every value is bound as-is.
	 *
	 * @param context The context the query runs in.
	 * @param hql     HQL using {@code ?1..?n} positional parameters.
	 * @param values  One value per placeholder, in order.
	 * @param options Query options (datasource, maxResults, offset, cacheable, cacheName, timeout, readOnly, fetchSize,
	 *                comment, hints).
	 *
	 * @return The query, ready to {@link #prepare(boolean)} or {@link #execute()}.
	 */
	public static HQLQuery ofNumbered( IBoxContext context, String hql, List<Object> values, IStruct options ) {
		HQLQuery query = new HQLQuery( context, hql, null, options );
		for ( Object value : values ) {
			// Wrapped so QueryParameter keeps the value untouched (a struct or entity is never read as queryparam options).
			query.parameters.add( QueryParameter.fromAny( Struct.of( Key.value, value ) ) );
		}
		return query;
	}

	/**
	 * The HQL this query runs (after named/positional parameters were rewritten to {@code ?1..?n}).
	 *
	 * @return The HQL.
	 */
	public String getHQL() {
		return this.hql;
	}

	/**
	 * The Hibernate session this query runs in.
	 *
	 * @return The session.
	 */
	public Session getSession() {
		return this.session;
	}

	private List<QueryParameter> processBindings( Object bindings ) {
		if ( bindings == null ) {
			return new ArrayList<>();
		}
		CastAttempt<Array> castAsArray = ArrayCaster.attempt( bindings );
		if ( castAsArray.wasSuccessful() ) {
			Array castedArray = castAsArray.get();
			// Short circuit for empty arrays to simplify our checks below
			if ( castedArray.isEmpty() ) {
				return new ArrayList<>();
			}
			// An array could be an array of structs where a name is specified in each struct, which we massage back into a struct
			int		foundNames		= 0;
			IStruct	possibleStruct	= Struct.of();
			for ( Object item : castedArray ) {
				CastAttempt<IStruct> itemStructAttempt = StructCaster.attempt( item );
				if ( itemStructAttempt.wasSuccessful() ) {
					IStruct itemStruct = itemStructAttempt.get();
					if ( itemStruct.containsKey( Key._NAME ) ) {
						foundNames++;
						possibleStruct.put( Key.of( itemStruct.get( Key._NAME ) ), itemStruct );
					}
				}
			}
			// All items in the array are structs with names
			if ( foundNames == castedArray.size() ) {
				return buildParameterList( null, possibleStruct );
			} else if ( foundNames > 0 ) {
				throw new ortus.boxlang.modules.orm.errors.ORMException( ortus.boxlang.modules.orm.errors.ORMErrorType.QUERY_PARAMETER,
				    "The query params array mixes named structs ({ name, value }) and unnamed values.",
				    "Give every struct a name (named parameters) or none of them (positional parameters)." );
			}
			// No structs with names were found, or possbly no structs were found at all!
			return buildParameterList( castedArray, null );
		}
		CastAttempt<IStruct> castAsStruct = StructCaster.attempt( bindings );
		if ( castAsStruct.wasSuccessful() ) {
			return buildParameterList( null, castAsStruct.get() );
		}

		// We always have bindings, since we exit early if there are none
		String className = bindings.getClass().getName();
		throw new ortus.boxlang.modules.orm.errors.ORMException( ortus.boxlang.modules.orm.errors.ORMErrorType.QUERY_PARAMETER,
		    "Query params must be a struct (named :params) or an array (positional ? params), but received a "
		        + bindings.getClass().getSimpleName() + ".",
		    "Example: ormExecuteQuery( \"from User where id = :id\", { id : 1 } )." );
	}

	/**
	 * Build one query parameter. A non-empty array value is a list parameter, as in bx-orm 1: Hibernate 5 bound a
	 * collection value with {@code setParameterList()}, so {@code approver = :employee} with {@code [ employee ]} and
	 * {@code id in (:ids)} with a plain array both worked. {@code { value : ..., list : true }} still works.
	 *
	 * @param value The parameter value: a value, an array, or a {@code { value, sqltype, list, ... }} struct.
	 *
	 * @return The parameter.
	 */
	private static QueryParameter toParameter( Object value ) {
		if ( value instanceof Array array && !array.isEmpty() ) {
			return QueryParameter.fromAny( Struct.of( "value", array, "list", true ) );
		}
		return QueryParameter.fromAny( value );
	}

	/**
	 * Process a struct of named query bindings into a list of
	 * {@link QueryParameter} instances.
	 * <p>
	 * Also performs SQL string replacement to convert named parameters to
	 * positional placeholders.
	 *
	 * @param sql        The SQL string to execute
	 * @param parameters An `IStruct` of `String` `name` to either an `Object`
	 *                   `value` or a `queryparam` `IStruct`.
	 */
	@SuppressWarnings( { "null", "unchecked" } )
	private List<QueryParameter> buildParameterList( Array positionalParameters, IStruct namedParameters ) {
		List<QueryParameter> params = new ArrayList<>();
		// Short circuit for no parameters
		if ( positionalParameters == null && namedParameters == null ) {
			return params;
		} else if ( positionalParameters != null && positionalParameters.isEmpty() ) {
			return params;
		} else if ( namedParameters != null && namedParameters.isEmpty() ) {
			return params;
		}

		boolean			isPositional		= positionalParameters != null;
		String			HQL					= sanitizeHQL( this.hql );
		// This is the HQL string with the named parameters replaced with positional placeholders
		StringBuilder	newHQL				= new StringBuilder();
		// This is the name of the current named parameter being processed
		StringBuilder	paramName			= new StringBuilder();
		// This is the name (index) of the current positional parameter being processed, like ?1 or ?23
		StringBuilder	positionName		= new StringBuilder();
		// This is the current HQL token being processed. We'll save these for later when we apply the parameters.
		// We could techincally finalize this string now, but we'd end up casting all the values twice which seems inefficient.
		StringBuilder	HQLWithParamToken	= new StringBuilder();
		// Track the named params we encounter for validation below
		Set<Key>		foundNamedParams	= new HashSet<>();

		// 0 = Default state, processing HQL
		// 1 = Inside a string literal
		// 2 = Inside a single line comment
		// 3 = Inside a multi-line comment
		// 4 = Inside a named parameter
		// 5 = Inside a positional parameter, like ? or ?1 or ?23
		int				state				= 0;

		// This should always match params.size(), but is a little easier to use
		final int[]		paramsEncountered	= { 0 };
		// Pop this into a lambda so we can re-use it for the last named parameter
		Runnable		processNamed		= () -> {
												HQLWithParamTokens.add( HQLWithParamToken.toString() );
												HQLWithParamToken.setLength( 0 );
												Key finalParamName = Key.of( paramName.toString() );
												if ( isPositional ) {
													throw new ortus.boxlang.modules.orm.errors.ORMException(
													    ortus.boxlang.modules.orm.errors.ORMErrorType.QUERY_PARAMETER,
													    "The HQL uses the named parameter [:" + finalParamName.getName()
													        + "] but the params are positional (an array).",
													    "Use a struct for named parameters, e.g. { " + finalParamName.getName() + " : value }." );
												} else {
													if ( namedParameters.containsKey( finalParamName ) ) {
														QueryParameter newParam = toParameter( namedParameters.get( finalParamName ) );
														foundNamedParams.add( finalParamName );
														params.add( newParam );
														// List params add ?1, ?2, ?3 etc. to the HQL string
														if ( newParam.isListParam() ) {
															List<Object> values = ( List<Object> ) newParam.getValue();
															newHQL.append(
															    values.stream()
															        .map( v -> "?" + ( ++this.parameterCount ) )
															        .collect( Collectors.joining( ", " ) )
															);
														} else {
															newHQL.append( "?" + ( ++this.parameterCount ) );
														}
													} else {
														throw new ortus.boxlang.modules.orm.errors.ORMException(
														    ortus.boxlang.modules.orm.errors.ORMErrorType.QUERY_PARAMETER,
														    "The HQL parameter [:" + finalParamName.getName() + "] has no value.",
														    "Pass it in the params struct, e.g. { " + finalParamName.getName() + " : value }." );
													}
												}
											};
		// Pop this into a lambda so we can re-use it for the last positional parameter
		Runnable		processPositional	= () -> {
												if ( paramsEncountered[ 0 ] > positionalParameters.size() ) {
													throw new ortus.boxlang.modules.orm.errors.ORMException(
													    ortus.boxlang.modules.orm.errors.ORMErrorType.QUERY_PARAMETER,
													    "The HQL has at least " + paramsEncountered[ 0 ] + " positional (?) parameters but only "
													        + positionalParameters.size() + " value(s) were passed.",
													    "Pass one value per ? in the params array, in order." );
												}
												HQLWithParamTokens.add( HQLWithParamToken.toString() );
												HQLWithParamToken.setLength( 0 );
												var newParam = toParameter( positionalParameters.get( paramsEncountered[ 0 ] - 1 ) );
												params.add( newParam );
												// List params add ?1, ?2, ?3 etc. to the HQL string
												if ( newParam.isListParam() ) {
													List<Object> values = ( List<Object> ) newParam.getValue();
													newHQL.append(
													    values.stream()
													        .map( v -> "?" + ( ++this.parameterCount ) )
													        .collect( Collectors.joining( ", " ) )
													);
												} else {
													newHQL.append( "?" + ( ++this.parameterCount ) );
												}
											};

		for ( int i = 0; i < HQL.length(); i++ ) {
			char c = HQL.charAt( i );

			switch ( state ) {
				// Default state, processing HQL
				case 0 : {
					if ( c == '\'' ) {
						// If we've reached a ' then we're inside a string literal
						state = 1;
					} else if ( c == '-' && i < HQL.length() - 1 && HQL.charAt( i + 1 ) == '-' ) {
						// If we've reached a -- then we're inside a single line comment
						state = 2;
					} else if ( c == '/' && i < HQL.length() - 1 && HQL.charAt( i + 1 ) == '*' ) {
						// If we've reached a /* then we're inside a multi-line comment
						state = 3;
					} else if ( c == '?' ) {
						// We've encountered a positional parameter
						paramsEncountered[ 0 ]++;
						if ( !isPositional ) {
							throw new ortus.boxlang.modules.orm.errors.ORMException( ortus.boxlang.modules.orm.errors.ORMErrorType.QUERY_PARAMETER,
							    "The HQL uses a positional parameter (?) but the params are named (a struct).",
							    "Use named parameters (:name) in the HQL, or pass an array of values." );
						}

						state = 5;
						// Do not append anything
						break;
					} else if ( c == ':' ) {
						// We've encountered a named parameter
						state = 4;
						// Do not append anything
						break;
					}
					newHQL.append( c );
					HQLWithParamToken.append( c );
					break;
				}
				// Inside a string literal
				case 1 : {
					// If we've reached the ending ' and it wasn't escaped as \' then we're done
					if ( c == '\'' && ( i == HQL.length() - 1 || HQL.charAt( i + 1 ) != '\'' ) ) {
						state = 0;
						// if we reached ' but the next char is also ' then this is just an escaped ''
						// Append them both and move on
					} else if ( c == '\'' && i < HQL.length() - 1 && HQL.charAt( i + 1 ) == '\'' ) {
						newHQL.append( c ); // Append the first single quote
						HQLWithParamToken.append( c );
						c = HQL.charAt( ++i ); // Skip the next single quote
					}
					newHQL.append( c );
					HQLWithParamToken.append( c );
					break;
				}
				// Inside a single line comment
				case 2 : {
					if ( c == '\n' || c == '\r' ) {
						state = 0;
					}
					newHQL.append( c );
					HQLWithParamToken.append( c );
					break;
				}
				// Inside a multi-line comment
				case 3 : {
					if ( c == '*' && i < HQL.length() - 1 && HQL.charAt( i + 1 ) == '/' ) {
						state = 0;
						newHQL.append( c );
						HQLWithParamToken.append( c );
						c = HQL.charAt( ++i );
					}
					newHQL.append( c );
					HQLWithParamToken.append( c );
					break;
				}
				// Inside a named parameter
				case 4 : {
					if ( ! ( Character.isLetterOrDigit( c ) || c == '_' ) ) {
						processNamed.run();
						paramName.setLength( 0 );
						// reset the state and backup to re-precess the next char again
						state = 0;
						i--;
						break;
					}
					paramName.append( c );
					break;
				}
				// Inside a numbered positional parameter, like ?1 or ?23
				case 5 : {
					if ( ! ( Character.isDigit( c ) ) ) {
						processPositional.run();
						positionName.setLength( 0 );
						// reset the state and backup to re-precess the next char again
						state = 0;
						i--;
						break;
					}
					positionName.append( c );
					break;
				}
			}
		}

		// If named param is the last thing in the query
		if ( state == 4 ) {
			processNamed.run();
		}
		// If positional param is the last thing in the query
		if ( state == 5 ) {
			processPositional.run();
		}

		HQLWithParamTokens.add( HQLWithParamToken.toString() );
		this.hql = newHQL.toString();
		// Extra named params are ignored (Hibernate never sees them), which usually means a typo in the HQL or the struct.
		if ( namedParameters != null ) {
			for ( Key given : namedParameters.keySet() ) {
				if ( !foundNamedParams.contains( given ) ) {
					// Looked up here, not in a static initializer, so loading this class never depends on the ORM service.
					( ( ORMService ) BoxRuntime.getInstance().getGlobalService( ORMKeys.ORMService ) ).getLogger().warn(
					    "ormExecuteQuery: the param [{}] is not used by the HQL and was ignored. Is there a typo? HQL: {}", given.getName(), HQL );
				}
			}
		}
		return params;
	}

	/**
	 * Run the query: an update/delete returns the affected row count; a select returns its rows, with entity facades
	 * unwrapped to their BoxLang instances.
	 *
	 * @return The row count or the list of results.
	 */
	public Object execute() {
		boolean							isUpdate	= isUpdate();
		org.hibernate.query.Query<?>	hqlQuery	= prepare( !isUpdate );
		// Lets onORMQuery report the HQL behind the statements
		ORMObserver.hintHql( this.hql );
		try {
			if ( isUpdate ) {
				return hqlQuery.executeUpdate();
			} else {
				// Hibernate returns POJO facades for entity results; unwrap each to its BoxLang instance so callers only ever
				// see IClassRunnables, also inside tuples and new map(...)/new list(...) rows. Scalars pass through untouched.
				return inLockScope( hqlQuery::list )
				    .stream()
				    .map( ortus.boxlang.modules.orm.hibernate.facade.FacadeSupport::unwrapRow )
				    .collect( java.util.stream.Collectors.toList() );
			}
		} finally {
			ORMObserver.clearHints();
		}
	}

	/**
	 * Whether this query is a bulk update or delete (HQL starting with {@code update} or {@code delete}).
	 *
	 * @return True for DML.
	 */
	public boolean isUpdate() {
		String start = this.hql.trim().toUpperCase();
		return start.startsWith( UPDATE_PREFIX ) || start.startsWith( DELETE_PREFIX );
	}

	/**
	 * Run a select as a stream (the {@code asStream} option): rows are read from the database as the stream is consumed,
	 * with entity facades unwrapped to their BoxLang instances. The stream holds an open JDBC result set until it is
	 * exhausted or closed, so consume it in the same request; Hibernate releases it when the session closes at the latest.
	 *
	 * @return A {@link java.util.stream.Stream} of entities, scalars or tuples.
	 */
	public java.util.stream.Stream<Object> stream() {
		return inLockScopeStreaming( () -> prepare( true ).getResultStream() )
		    .map( ortus.boxlang.modules.orm.hibernate.facade.FacadeSupport::unwrapRow );
	}

	/**
	 * Whether this query takes a database lock (the {@code lock} option).
	 *
	 * @return True when the query locks the rows it reads.
	 */
	public boolean isLocking() {
		return this.options.get( ORMKeys.lock ) != null && !this.options.get( ORMKeys.lock ).toString().isBlank();
	}

	/**
	 * Run part of this query's execution so that, when the query locks, Hibernate accepts the BoxLang transaction as its
	 * transaction (see {@code BoxTransactionCoordinatorBuilder}).
	 *
	 * @param work The execution step, e.g. {@code query::list}.
	 * @param <T>  Its result type.
	 *
	 * @return What the step returned.
	 */
	public <T> T inLockScope( java.util.function.Supplier<T> work ) {
		if ( !isLocking() ) {
			return work.get();
		}
		try {
			return ortus.boxlang.modules.orm.config.BoxTransactionCoordinatorBuilder.lockScope( work );
		} finally {
			// Inside the scope Hibernate believed a transaction was active, so it kept the JDBC resources for "the rest of the
			// transaction". Outside it that is no longer true: let Hibernate release them now, as after any other operation.
			if ( session instanceof org.hibernate.engine.spi.SharedSessionContractImplementor implementor && implementor.isOpen() ) {
				implementor.afterOperation( true );
			}
		}
	}

	/**
	 * Start a query stream so that, when the query locks, Hibernate accepts the BoxLang transaction as its transaction. The
	 * stream's JDBC resources are released when it is closed, as usual.
	 *
	 * @param work Starts the stream, e.g. {@code query::getResultStream}.
	 * @param <T>  The stream type.
	 *
	 * @return The stream.
	 */
	public <T> T inLockScopeStreaming( java.util.function.Supplier<T> work ) {
		return isLocking() ? ortus.boxlang.modules.orm.config.BoxTransactionCoordinatorBuilder.lockScope( work ) : work.get();
	}

	/**
	 * Apply the {@code lock} option (read, write or force) and its {@code lockTimeout} (seconds) and {@code skipLocked}
	 * settings: the rows the query returns are locked until the transaction ends.
	 *
	 * @param query   The query.
	 * @param options The query options.
	 */
	static void applyLock( org.hibernate.query.Query<?> query, IStruct options ) {
		Object mode = options.get( ORMKeys.lock );
		if ( mode == null || mode.toString().isBlank() ) {
			return;
		}
		query.setHibernateLockMode( ortus.boxlang.modules.orm.EntityLocking.mode( mode, "lock" ) );
		jakarta.persistence.Timeout timeout = ortus.boxlang.modules.orm.EntityLocking.timeout( options.get( ORMKeys.lockTimeout ),
		    BooleanCaster.cast( options.getOrDefault( ORMKeys.skipLocked, false ) ) );
		if ( timeout != null ) {
			query.setHint( org.hibernate.jpa.SpecHints.HINT_SPEC_LOCK_TIMEOUT, timeout.milliseconds() );
		}
	}

	/**
	 * Create the Hibernate query with every option applied and every parameter bound, without running it.
	 *
	 * @param readYourWrites True to flush pending ORM writes first when inside a BoxLang transaction, so a select sees
	 *                       them.
	 *
	 * @return The prepared query.
	 */
	public org.hibernate.query.Query<?> prepare( boolean readYourWrites ) {
		if ( readYourWrites ) {
			ormContext.flushForQuery( session );
		}

		// HQL names entities and properties in any case, as BoxLang does, and compares integer literals with booleans and
		// associations, as Hibernate 5 allowed.
		this.literals = ormApp.literalRewrite( this.hql );
		final org.hibernate.query.Query<?>	hqlQuery	= this.literals != null ? compile( this.literals.hql() ) : compileAsWritten();
		final HQLLiteralBinder.Rewrite		literals	= this.literals;

		if ( !ormContext.getConfig().autoManageSession ) {
			hqlQuery.setHibernateFlushMode( org.hibernate.FlushMode.MANUAL );
		}

		// Ensure the query respects the session cache to maintain entity identity
		// This prevents returning duplicate instances of entities already in the session
		hqlQuery.setCacheMode( org.hibernate.CacheMode.NORMAL );

		Integer offset = intOption( this.options, Key.offset );
		if ( offset != null ) {
			hqlQuery.setFirstResult( offset );
		}
		Integer maxResults = intOption( this.options, ORMKeys.maxResults );
		if ( maxResults != null ) {
			hqlQuery.setMaxResults( maxResults );
		}
		if ( this.options.containsKey( ORMKeys.readOnly ) ) {
			hqlQuery.setReadOnly( BooleanCaster.cast( this.options.get( ORMKeys.readOnly ) ) );
		}
		applyCacheAndTimeout( hqlQuery, this.options );
		if ( isLocking() ) {
			ortus.boxlang.modules.orm.EntityLocking.requireTransaction( ormContext, "lock" );
			applyLock( hqlQuery, this.options );
		}
		if ( this.options.get( Key.fetchSize ) != null ) {
			hqlQuery.setFetchSize( ortus.boxlang.runtime.dynamic.casters.IntegerCaster.cast( this.options.get( Key.fetchSize ) ) );
		}
		if ( this.options.get( ORMKeys.comment ) instanceof String comment && !comment.isBlank() ) {
			hqlQuery.setComment( comment );
		}
		if ( this.options.get( ORMKeys.hints ) instanceof IStruct hints ) {
			hints.forEach( ( name, value ) -> hqlQuery.setHint( name.getName(), value ) );
		}

		if ( ( this.parameters != null && !this.parameters.isEmpty() ) || literals != null ) {
			// Map each 1-based positional parameter to the entity name it targets, when it targets an association.
			// bx-orm is the ORM abstraction: Hibernate 5 let callers pass a primary key or an entity for an association
			// parameter, so we resolve those to the managed entity Hibernate 7 now requires. Non-association params are
			// left untouched.
			Map<Integer, String> entityParams = new HashMap<>();
			if ( hqlQuery instanceof org.hibernate.query.spi.SqmQuery<?> sqmQuery ) {
				// The parameter's expected type is only known after semantic analysis, on the SQM tree, not on the query's
				// pre-binding parameter metadata. A parameter compared against an association path carries that association's
				// entity domain type as its anticipated type.
				for ( org.hibernate.query.sqm.tree.expression.SqmParameter<?> sqmParam : sqmQuery.getSqmStatement().getSqmParameters() ) {
					if ( sqmParam.getPosition() != null && sqmParam.getAnticipatedType() instanceof EntityDomainType<?> entityType ) {
						entityParams.put( sqmParam.getPosition(), entityType.getHibernateEntityName() );
					}
				}
			}

			int parameterIndex = 1;
			for ( QueryParameter param : this.parameters ) {
				if ( param.isListParam() ) {
					Array	list		= ( Array ) param.getValue();
					// An association list (WHERE manufacturer IN (:ids)) records its entity target only at the list's
					// first position; resolve every expanded element against that target, not just the first element.
					int		listStart	= parameterIndex;
					for ( Object value : list ) {
						hqlQuery.setParameter( parameterIndex, resolveBindValue( listStart, value, entityParams ) );
						parameterIndex++;
					}
				} else {
					hqlQuery.setParameter( parameterIndex, resolveBindValue( parameterIndex, param.getValue(), entityParams ) );
					parameterIndex++;
				}
			}
			if ( literals != null ) {
				for ( int i = 0; i < literals.values().size(); i++ ) {
					int position = literals.firstIndex() + i;
					hqlQuery.setParameter( position, resolveBindValue( position, literals.values().get( i ), entityParams ) );
				}
			}
		}
		return hqlQuery;
	}

	/**
	 * Compile HQL in this query's session, correcting the case of entity and property names.
	 *
	 * @param hql The HQL to compile.
	 *
	 * @return The compiled query.
	 */
	private org.hibernate.query.Query<?> compile( String hql ) {
		return HQLCaseResolver.compile( ormApp, session, hql, h -> session.createQuery( h ) );
	}

	/**
	 * Compile the HQL as written; when Hibernate rejects an integer literal compared with a boolean or an association,
	 * compile it again with those literals bound as parameters and remember the rewrite in the ORM application.
	 *
	 * @return The compiled query.
	 */
	private org.hibernate.query.Query<?> compileAsWritten() {
		try {
			return compile( this.hql );
		} catch ( RuntimeException e ) {
			HQLLiteralBinder.Rewrite literals = HQLLiteralBinder.isLiteralMismatch( e ) ? HQLLiteralBinder.rewrite( this.hql ) : null;
			if ( literals == null ) {
				throw e;
			}
			org.hibernate.query.Query<?> query;
			try {
				query = compile( literals.hql() );
			} catch ( RuntimeException retry ) {
				// The rewrite did not help: report the error for the HQL as written.
				e.addSuppressed( retry );
				throw e;
			}
			ormApp.rememberLiteralRewrite( this.hql, literals );
			this.literals = literals;
			return query;
		}
	}

	/**
	 * Resolve a bind value for a positional parameter, converting association parameters from a primary key or entity
	 * instance into the managed entity Hibernate 7 expects. Non-association parameters are returned unchanged.
	 *
	 * @param position     The 1-based positional index of the parameter.
	 * @param value        The value about to be bound.
	 * @param entityParams Map of positional index to targeted entity name, for association parameters only.
	 *
	 * @return The value to bind.
	 */
	private Object resolveBindValue( int position, Object value, Map<Integer, String> entityParams ) {
		String entityName = entityParams.get( position );
		if ( entityName == null ) {
			return value;
		}
		return this.ormApp.resolveEntityReference( this.session, entityName, value );
	}

	/**
	 * Sanitize the HQL string to ensure that common strings are cast correctly
	 *
	 * @param hql
	 *
	 * @return
	 */
	private String sanitizeHQL( String hql ) {
		final String	EQUALS_FALSE	= "= false";
		final String	EQUALS_TRUE		= "= true";
		final String	CAST_TRUE		= "= cast( %s as boolean )";
		final String	TRUE			= String.format( CAST_TRUE, "true" );
		final String	FALSE			= String.format( CAST_TRUE, "false" );
		return hql.replaceAll( EQUALS_TRUE, TRUE )
		    .replaceAll( EQUALS_FALSE, FALSE );

	}

	/**
	 * Read a whole-number query option ({@code maxResults}, {@code offset}) with BoxLang's integer caster, so the result
	 * of arithmetic (a {@code BigDecimal}) or a numeric string such as a form value works, not only a Java
	 * {@code Integer}.
	 *
	 * @param options The query options.
	 * @param key     The option.
	 *
	 * @return The option as an Integer, or null when it is absent or null.
	 */
	static Integer intOption( IStruct options, Key key ) {
		Object value = options.get( key );
		return value == null ? null : IntegerCaster.cast( value );
	}

	/**
	 * Apply the {@code cacheable}, {@code cacheName} (alias {@code cacheRegion}) and {@code timeout} query options. A
	 * cache region implies {@code cacheable} unless {@code cacheable} is given explicitly. Caching only takes effect when the second-level query cache is
	 * enabled
	 * ({@code secondaryCacheEnabled}); otherwise Hibernate ignores it.
	 *
	 * @param query   The query to configure.
	 * @param options The query options struct.
	 */
	static void applyCacheAndTimeout( org.hibernate.query.Query<?> query, IStruct options ) {
		String region = null;
		if ( options.get( ORMKeys.cacheName ) instanceof String name && !name.isBlank() ) {
			region = name;
		} else if ( options.get( Key.of( "cacheRegion" ) ) instanceof String name && !name.isBlank() ) {
			region = name;
		}
		Object cacheable = options.get( ORMKeys.cacheable );
		if ( cacheable != null ) {
			query.setCacheable( BooleanCaster.cast( cacheable ) );
		} else if ( region != null ) {
			query.setCacheable( true );
		}
		if ( region != null ) {
			query.setCacheRegion( region );
		}
		if ( options.get( Key.timeout ) != null ) {
			Integer timeout = ortus.boxlang.runtime.dynamic.casters.IntegerCaster.cast( options.get( Key.timeout ) );
			if ( timeout != null && timeout > 0 ) {
				query.setTimeout( timeout.intValue() );
			}
		}
	}
}
