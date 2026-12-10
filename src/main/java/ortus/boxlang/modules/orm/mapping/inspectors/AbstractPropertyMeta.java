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
package ortus.boxlang.modules.orm.mapping.inspectors;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import ortus.boxlang.modules.orm.ORMApp;
import ortus.boxlang.modules.orm.config.ORMKeys;
import ortus.boxlang.runtime.BoxRuntime;
import ortus.boxlang.runtime.dynamic.casters.StringCaster;
import ortus.boxlang.runtime.logging.BoxLangLogger;
import ortus.boxlang.runtime.scopes.Key;
import ortus.boxlang.runtime.types.IStruct;
import ortus.boxlang.runtime.types.Struct;
import ortus.boxlang.runtime.types.exceptions.BoxRuntimeException;

/**
 * Abstract base class for property metadata in the ORM framework.
 * Provides common functionality for parsing property metadata annotations.
 *
 * <p>
 * This class is responsible for parsing and storing metadata related to properties
 * such as column definitions, generator configurations, and associations.
 * </p>
 *
 * <p>
 * Subclasses must implement methods to parse specific types of annotations.
 * </p>
 */
public abstract class AbstractPropertyMeta implements IPropertyMeta {

	/**
	 * Runtime
	 */
	private static final BoxRuntime		runtime					= BoxRuntime.getInstance();

	private static final String			ANY_TYPE				= "any";
	private static final String			STRING_TYPE				= "string";
	private static final Set<String>	NORMALIZED_GENERATORS	= Set.of(
	    "assigned",
	    "foreign",
	    "guid",
	    "identity",
	    "increment",
	    "native",
	    "select",
	    "sequence",
	    "sequence-identity",
	    "uuid2",
	    "uuid",
	    "uuid7"
	);
	private static final Set<String>	INTEGER_GENERATORS		= Set.of(
	    "identity",
	    "increment",
	    "native"
	);

	/**
	 * The logger for the ORM application.
	 */
	protected BoxLangLogger				logger;

	protected IStruct					meta;
	protected IEntityMeta				definingEntity;
	protected IStruct					annotations;

	/**
	 * Parent entity name, for logging purposes
	 */
	protected String					entityName;
	protected String					name;
	protected boolean					isImmutable				= false;
	protected boolean					isOptimisticLock		= true;
	protected String					lazy;
	protected String					formula;
	protected String					sqlType;
	protected String					ormType;
	protected IStruct					generator;
	protected IStruct					column;
	protected IStruct					association;
	protected String					unsavedValue;

	protected FIELDTYPE					fieldType;

	protected IStruct					cache					= Struct.EMPTY;

	public AbstractPropertyMeta( String entityName, IStruct meta, IEntityMeta definingEntity ) {
		this.logger			= runtime.getLoggingService().getLogger( "orm" );
		this.entityName		= entityName;
		this.meta			= meta;
		this.definingEntity	= definingEntity;
		this.annotations	= this.meta.getAsStruct( Key.annotations );
		// a switch written without a value (@unique, @notNull, @inverse) means true
		AnnotationFlags.normalize( this.annotations, AnnotationFlags.PROPERTY_FLAGS );
		this.name = this.meta.getAsString( Key._NAME );

		if ( annotations.containsKey( Key.sqltype ) ) {
			this.sqlType = annotations.getAsString( Key.sqltype );
			if ( this.sqlType == null || this.sqlType.isBlank() ) {
				logger.trace( "Annotation `sqltype` is blank for property '{}' on entity '{}'. Defaulting to 'varchar'.", this.name, this.entityName );
				this.sqlType = "varchar";
				annotations.put( Key.sqltype, this.sqlType );
			}
		}

		// `unsavedValue`: the id (or version) value that marks a new, unsaved entity, written as Hibernate's <unsaved-value>
		if ( annotations.containsKey( ORMKeys.unsavedValue ) && annotations.get( ORMKeys.unsavedValue ) != null ) {
			String unsaved = StringCaster.cast( annotations.get( ORMKeys.unsavedValue ) );
			this.unsavedValue = unsaved.isBlank() ? null : unsaved.trim();
		}

		this.column			= parseColumnAnnotations( this.annotations );
		this.generator		= parseGeneratorAnnotations( this.annotations );
		this.association	= parseAssociation( this.annotations );

		if ( !this.generator.isEmpty() && this.generator.containsKey( Key._CLASS ) ) {
			String normalizedClass = normalizeGeneratorClass( this.generator.getAsString( Key._CLASS ) );
			this.generator.put( Key._CLASS, normalizedClass );
			if ( INTEGER_GENERATORS.contains( normalizedClass ) ) {
				this.annotations.putIfAbsent( ORMKeys.ORMType, "integer" );
			}
		}

		String annotationType = this.annotations.getAsString( Key.type );
		if ( ANY_TYPE.equals( annotationType ) ) {
			annotationType = STRING_TYPE;
		}
		this.annotations.putIfAbsent( ORMKeys.ORMType, annotationType );
		this.ormType = annotations.getAsString( ORMKeys.ORMType );
		if ( this.ormType == null || this.ormType.isBlank() ) {
			logger.trace( "Annotation `ormtype` is blank for property '{}' on entity '{}'. Defaulting to 'string'.", this.name, this.entityName );
			this.ormType = STRING_TYPE;
		}

	}

	/**
	 * Get the entity metadata for the entity which contains this property.
	 */
	public IEntityMeta getDefiningEntity() {
		return this.definingEntity;
	}

	/**
	 * Parse the column annotations. If property is not a basic column, returns an empty struct.
	 *
	 * @param annotations All property metadata annotations.
	 *
	 * @return Struct containing column meta:
	 *         <code>
	 * {
	 * 	name: "email",
	 * 	unique: true,
	 * 	nullable: false,
	 * 	length: 255,
	 * 	precision: 0,
	 * 	scale: 0,
	 * 	insertable: true,
	 * 	updatable: true,
	 * 	...
	 * }
	 * </code>
	 */
	protected abstract IStruct parseColumnAnnotations( IStruct annotations );

	/**
	 * Parse the generator annotations. If property is not generated, returns an empty struct.
	 *
	 * @param annotations All property metadata annotations.
	 *
	 * @return Struct containing generator meta:
	 *         <code>
	 * {
	 * 	class: "increment",
	 * 	selectKey: "foo",
	 * 	generated: "insert",
	 * 	sequence: "bar",
	 * 	params : { ... }
	 * }
	 * </code>
	 */
	protected abstract IStruct parseGeneratorAnnotations( IStruct annotations );

	/**
	 * Parse the association annotations. If property is not an association, (one-to-one, one-to-many, many-to-one, many-to-many) an empty struct is
	 * returned.
	 *
	 * @param annotations All property metadata annotations.
	 *
	 * @return Struct containing parsed and normalized association meta:
	 *         <code>
	 * {
	 * 	type: "one-to-one",
	 * 	unique: true,
	 * 	lazy: "proxy",
	 * 	fetch: "join",
	 * ...
	 * }
	 * </code>
	 */
	protected abstract IStruct parseAssociation( IStruct annotations );

	/**
	 * Get ALL annotations for this property.
	 */
	public IStruct getAnnotations() {
		return this.annotations;
	}

	/**
	 * Is this property immutable?
	 */
	public boolean isImmutable() {
		return this.isImmutable;
	}

	/**
	 * Is optimistic lock enabled on this property?
	 */
	public boolean isOptimisticLock() {
		return this.isOptimisticLock;
	}

	/**
	 * Get the property's `lazy` annotation value.
	 */
	public String getLazy() {
		return this.lazy;
	}

	/**
	 * Get the property name.
	 */
	public String getName() {
		return this.name;
	}

	/**
	 * Get this property's `formula` annotation value.
	 */
	public String getFormula() {
		return this.formula;
	}

	/**
	 * Get the unsaved value for this property: the {@code unsavedValue} annotation, or null when it is not set.
	 * <p>
	 * Hibernate compares an entity's id against it to tell a new entity from a detached one: {@code null}, {@code any},
	 * {@code none}, {@code undefined} or a literal id value.
	 */
	public String getUnsavedValue() {
		return this.unsavedValue;
	}

	/**
	 * Get a struct of column metadata for this property.
	 */
	public IStruct getColumn() {
		return this.column;
	}

	/**
	 * Get a struct of generator metadata for this property.
	 */
	public IStruct getGenerator() {
		return this.generator;
	}

	/**
	 * Check if this property's fieldtype indicates an association - i.e. one-to-one, one-to-many, etc.
	 */
	public boolean isAssociationType() {
		return this.fieldType.isAssociationType();
	}

	@Override
	public boolean isCollectionType() {
		return this.fieldType.isCollectionType();
	}

	/**
	 * Get the association metadata for this property.
	 */
	public IStruct getAssociation() {
		return this.association;
	}

	/**
	 * Get the field type for this property.
	 */
	public FIELDTYPE getFieldType() {
		return this.fieldType;
	}

	/**
	 * Set the field type for this property.
	 */
	public IPropertyMeta setFieldType( FIELDTYPE fieldType ) {
		this.fieldType = fieldType;
		return this;
	}

	/**
	 * Get the ORM type for this property (string, integer, etc).
	 */
	public String getORMType() {
		return this.ormType;
	}

	/**
	 * Get the SQL type for this property (varchar, integer, etc).
	 */
	public String getSqlType() {
		return this.sqlType;
	}

	/**
	 * Gets the cache configuration of the property.
	 *
	 * @return the cache configuration of the property.
	 */
	public IStruct getCache() {
		return this.cache;
	}

	protected String normalizeGeneratorClass( String generatorClass ) {
		if ( generatorClass == null ) {
			return null;
		}

		String normalizedGenerator = generatorClass.trim().toLowerCase();
		if ( NORMALIZED_GENERATORS.contains( normalizedGenerator ) ) {
			return normalizedGenerator;
		}

		// Not a built-in generator – treat as a fully-qualified Java class name and verify it exists.
		String				className		= generatorClass.trim();
		List<ClassLoader>	classLoaders	= new ArrayList<>();

		// Include the ORM module classloader so custom generators packaged in modules are resolved.
		try {
			ClassLoader ormLoader = ORMApp.moduleClassLoader();
			if ( ormLoader != null ) {
				classLoaders.add( ormLoader );
			}
		} catch ( Exception ignored ) {
			// Module may not be registered during unit tests; fall through to other loaders.
		}
		classLoaders.add( runtime.getClass().getClassLoader() );
		classLoaders.add( Thread.currentThread().getContextClassLoader() );

		for ( ClassLoader classLoader : classLoaders ) {
			if ( classLoader == null ) {
				continue;
			}
			try {
				classLoader.loadClass( className );
				return className;
			} catch ( ClassNotFoundException ignored ) {
				// try next loader
			}
		}

		String validGenerators = NORMALIZED_GENERATORS.stream()
		    .sorted()
		    .collect( Collectors.joining( ", " ) );
		throw new BoxRuntimeException(
		    "Invalid ORM generator '" + generatorClass + "' on property '" + this.name + "' of entity '" + this.entityName + "'. "
		        + "Built-in generators are: " + validGenerators + ". "
		        + "If you intended to use a custom generator, ensure the fully-qualified class name is on the classpath."
		);
	}
}
