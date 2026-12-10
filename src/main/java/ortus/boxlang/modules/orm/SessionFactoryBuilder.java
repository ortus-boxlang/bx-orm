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

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.hibernate.SessionFactory;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Configuration;
import org.hibernate.resource.jdbc.spi.PhysicalConnectionHandlingMode;

import ortus.boxlang.modules.orm.config.DatabaseDetection;
import ortus.boxlang.modules.orm.config.ORMConfig;
import ortus.boxlang.modules.orm.config.ORMConnectionProvider;
import ortus.boxlang.modules.orm.hibernate.BoxPersisterFactory;
import ortus.boxlang.modules.orm.hibernate.facade.EntityFacadeGenerator;
import ortus.boxlang.modules.orm.mapping.EntityRecord;
import ortus.boxlang.runtime.BoxRuntime;
import ortus.boxlang.runtime.context.IBoxContext;
import ortus.boxlang.runtime.context.IJDBCCapableContext;
import ortus.boxlang.runtime.dynamic.casters.StringCaster;
import ortus.boxlang.runtime.logging.BoxLangLogger;
import ortus.boxlang.runtime.scopes.Key;

/**
 * Configures and starts up Hibernate - specifically, configures and starts up a session factory specific to a single datasource.
 *
 * @since 1.0.0
 */
public class SessionFactoryBuilder {

	/**
	 * Runtime
	 */
	private static final BoxRuntime	runtime	= BoxRuntime.getInstance();

	/**
	 * The logger for this class. We may log warnings or errors if we encounter
	 * unsupported ORM configuration.
	 */
	private BoxLangLogger			logger;

	/**
	 * The ORM datasource name which this session factory should be tied to.
	 */
	private Key						datasourceName;

	/**
	 * The ORM configuration for this session factory.
	 */
	private ORMConfig				ormConfig;

	/**
	 * The discovered entities for this session factory.
	 */
	private List<EntityRecord>		entities;

	/**
	 * The BoxLang context for this session factory.
	 */
	private IJDBCCapableContext		context;

	/**
	 * The unique ORM application name, reported on observability events.
	 */
	private String					appName;

	/**
	 * ------------------------------------------------------------------------------------------------------------
	 * Static Helpers
	 * ------------------------------------------------------------------------------------------------------------
	 */

	/**
	 * Get a unique key for the given context/datasource combination.
	 *
	 * @param context        The BoxLang context for this session factory.
	 * @param datasourceName The ORM datasource for this session factory.
	 *
	 * @return a unique key for the given context/datasource combination.
	 */
	public static Key getUniqueName( IBoxContext context, Key datasourceName ) {
		return Key.of( ORMService.getAppNameFromContext( context ) + "_" + datasourceName.getName() );
	}

	/**
	 * ------------------------------------------------------------------------------------------------------------
	 * Constructor(s)
	 * ------------------------------------------------------------------------------------------------------------
	 */

	/**
	 * Constructor
	 *
	 * @param context        The BoxLang context for this session factory.
	 * @param datasourceName The ORM datasource for this session factory.
	 * @param ormConfig      The ORM configuration for this session factory.
	 * @param entities       The discovered entities for this session factory.
	 */
	public SessionFactoryBuilder( IJDBCCapableContext context, Key datasourceName, ORMConfig ormConfig, List<EntityRecord> entities ) {
		this( context, datasourceName, ormConfig, entities, null );
	}

	/**
	 * Constructor
	 *
	 * @param context        The BoxLang context for this session factory.
	 * @param datasourceName The ORM datasource for this session factory.
	 * @param ormConfig      The ORM configuration for this session factory.
	 * @param entities       The discovered entities for this session factory.
	 * @param appName        The unique ORM application name, reported on observability events. Falls back to the context's application name.
	 */
	public SessionFactoryBuilder( IJDBCCapableContext context, Key datasourceName, ORMConfig ormConfig, List<EntityRecord> entities, String appName ) {
		this.appName		= appName != null ? appName : ORMService.getAppNameFromContext( ( IBoxContext ) context ).getName();
		this.ormConfig		= ormConfig;
		this.context		= context;
		this.datasourceName	= datasourceName;
		this.entities		= entities;
		this.logger			= runtime.getLoggingService().getLogger( "orm" );
	}

	/**
	 * Get a unique name for this session factory.
	 *
	 * @return a unique name for this session factory, based on the application name and datasource name.
	 */
	public Key getUniqueName() {
		return SessionFactoryBuilder.getUniqueName( this.context, datasourceName );
	}

	/**
	 * Build the Hibernate session factory.
	 * <p>
	 * This method will generate entity mappings if `ormConfig.generateMappings` is true, as well as parse the ORM configuration and set up the Hibernate
	 * configuration.
	 *
	 * @return a Hibernate session factory ready for use.
	 */
	public SessionFactory build() {
		// Sadly, JAXB hardcodes the context classloader, so we have to temporarily set the context classloader to whatever classloader is used to load this
		// module's dependencies.
		ClassLoader oldClassLoader = Thread.currentThread().getContextClassLoader();
		Thread.currentThread().setContextClassLoader( ORMApp.moduleClassLoader() );

		// Make sure we clean up the classloader when we're done.
		SessionFactory	factory	= null;
		Configuration	configuration;
		try {
			configuration	= buildConfiguration();
			factory			= configuration.buildSessionFactory();
		} finally {
			Thread.currentThread().setContextClassLoader( oldClassLoader );
			// Only close the BootstrapServiceRegistry on failure. On the success path,
			// Hibernate's service registry chain (BootstrapRegistry → StandardServiceRegistry
			// → SessionFactoryServiceRegistry) remains live and is torn down transitively when
			// SessionFactory.close() is called. Closing it here on success destroys that chain
			// immediately, causing UnknownServiceException on the next openSession() call.
			if ( factory == null ) {
				ormConfig.closeBootstrapRegistry();
			}
		}

		return factory;
	}

	/**
	 * Configure the Hibernate session factory with the ORM configuration, entity mappings, etc.
	 *
	 * @return a populated Hibernate configuration object
	 */
	private Configuration buildConfiguration() {
		Configuration			configuration	= ormConfig.toHibernateConfig();
		Properties				properties		= new Properties();
		Collection<ClassLoader>	classLoaders	= new ArrayList<>();
		ClassLoader				moduleLoader	= ORMApp.moduleClassLoader();
		if ( moduleLoader != null ) {
			classLoaders.add( moduleLoader );
		}
		classLoaders.add( runtime.getClass().getClassLoader() );

		// Any configuration which needs a specific java type (such as the connection provider instance) goes here
		ORMConnectionProvider connections = new ORMConnectionProvider( this.datasourceName, this.appName, ormConfig.announceQueryParams );
		properties.put( AvailableSettings.CONNECTION_PROVIDER, connections );
		// With no dialect configured, declare the database when Hibernate cannot detect it (MariaDB through the MySQL driver).
		DatabaseDetection.apply( configuration, connections, this.logger );
		// Acquire a connection lazily per statement and release it immediately after. Each acquisition goes
		// back through ORMConnectionProvider, which is transaction-aware, so ORM writes issued inside a
		// BoxLang transaction{} ride that transaction's shared connection and are governed by BoxLang's
		// single-unit commit/rollback. Outside a transaction each statement uses a fresh pooled connection.
		properties.put( AvailableSettings.CONNECTION_HANDLING, PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_RELEASE_AFTER_STATEMENT );
		properties.put( AvailableSettings.CURRENT_SESSION_CONTEXT_CLASS, "thread" );
		properties.put( AvailableSettings.CLASSLOADERS, classLoaders );
		properties.put( AvailableSettings.GLOBALLY_QUOTED_IDENTIFIERS, StringCaster.cast( ormConfig.quoteIdentifiers ) );
		// entityCriteria().getSQL() reads the SQL of a query through this inspector without running it. It returns every
		// statement unchanged otherwise, and an inspector configured by the application wins.
		if ( configuration.getProperties().get( AvailableSettings.STATEMENT_INSPECTOR ) == null ) {
			properties.put( AvailableSettings.STATEMENT_INSPECTOR, ortus.boxlang.modules.orm.criteria.SqlCapture.INSTANCE );
		}

		Map<String, EntityRecord> entityMap = this.entities
		    .stream()
		    .collect( java.util.stream.Collectors.toMap( entity -> entity.getEntityName().toLowerCase().trim(), entity -> entity ) );

		// Generate one real POJO facade class per entity (into the module classloader Hibernate resolves against) BEFORE the
		// session factory parses the mapping XML, which references those facade FQNs via <entity class=...>.
		EntityFacadeGenerator.generate( ormConfig, entityMap.values() );

		// Route every entity persister through the BoxLang representation strategy (Hibernate 6+/7+ replacement for the
		// Hibernate 5 tuplizer). See BoxPersisterFactory for why this goes through the persister factory service.
		properties.put( "hibernate.persister.factory", new BoxPersisterFactory( entityMap, ormConfig.facadeNamespace ) );
		// The collection-cache integrator reads cacheUse/cacheName from the entity records.
		properties.put( ortus.boxlang.modules.orm.hibernate.cache.CollectionCacheIntegrator.ENTITY_RECORDS_SETTING, entityMap );

		// Collect XML mapping files and add them to the Hibernate configuration.
		// The modern mapping.xml format resolves a dynamic entity's <extends> superclass eagerly (Hibernate registers each dynamic class as its file is
		// processed and does NOT defer the lookup), so a subclass file must be added AFTER its parent's file. We therefore order the files by inheritance
		// depth (roots first).
		List<EntityRecord>	ordered		= entityMap.values()
		    .stream()
		    .sorted( java.util.Comparator.comparingInt( e -> mappingRank( e, entityMap ) ) )
		    .toList();

		// The modern mapping.xml format needs every dynamic (class-less) entity definition processed as one coherent unit: when entities live in
		// separate files, Hibernate can stub an as-yet-undefined entity referenced by an association (or a subclass), leaving it without its
		// superclass or id member and breaking inheritance/id-generation. Merge all per-entity <entity> elements (parent-first) into a single
		// <entity-mappings> document and hand Hibernate that one file.
		// Feed Hibernate the combined mapping straight from memory (no temp file): eliminates a write+read on every boot and
		// lets a manifest-loaded boot supply the mapping with zero entity-file I/O.
		String				combinedXml	= buildCombinedMappingXml( ordered );
		configuration.addInputStream( new java.io.ByteArrayInputStream( combinedXml.getBytes( java.nio.charset.StandardCharsets.UTF_8 ) ) );

		configuration.addProperties( properties );

		return configuration;
	}

	/**
	 * Compute the inheritance depth of an entity (0 for a root/non-subclass, 1 for a direct subclass, etc.) by walking its {@code extends} chain through
	 * the entity map. Used to order mapping files parent-first for the modern {@code mapping.xml} format.
	 *
	 * @param entity    The entity record.
	 * @param entityMap Map of lower-cased entity name to EntityRecord.
	 * @param visited   Guard against cyclic {@code extends} chains.
	 *
	 * @return The inheritance depth.
	 */
	/**
	 * Compute a processing rank so mapping files are added parent-first AND every entity that participates in inheritance is processed before the
	 * standalone entities that merely reference it.
	 * <p>
	 * This matters for the modern {@code mapping.xml} format: when Hibernate processes an entity that has a to-one/collection pointing at a subclass, it
	 * eagerly resolves (and stubs) the target's {@code ClassDetails}. If the subclass has not been defined yet, the stub is created <em>without</em> its
	 * superclass link, so the subclass silently loses its inherited id/table (its {@code hasParents} becomes false). Ordering all inheritance-involved
	 * entities (hierarchy roots first, then subclasses by depth) ahead of the standalone entities avoids this.
	 *
	 * @return 0 for a hierarchy root (an entity that has subclasses), the inheritance depth (&ge;1) for a subclass, or {@link Integer#MAX_VALUE} for a
	 *         standalone entity.
	 */
	/**
	 * Merge the given (parent-first ordered) entities' modern {@code mapping.xml} files into a single {@code <entity-mappings>} document and write it to
	 * a
	 * temp file, returning that file's path. Feeding Hibernate one combined document lets it process all dynamic (class-less) entity definitions in a
	 * single coherent unit, avoiding cross-file stubbing of not-yet-defined entities.
	 *
	 * @param ordered The entities, ordered so parents/hierarchy-roots precede subclasses and standalone entities.
	 *
	 * @return Absolute path of the combined mapping file.
	 */
	private String buildCombinedMappingXml( List<EntityRecord> ordered ) {
		// Fast path: every mapping is our own in-memory output, so splice the <entity> elements as text instead of
		// parsing each document into a DOM and serializing the merged tree again.
		String spliced = spliceGeneratedMappings( ordered );
		if ( spliced != null ) {
			return spliced;
		}
		try {
			var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
			factory.setNamespaceAware( true );
			var						builder		= factory.newDocumentBuilder();
			org.w3c.dom.Document	combined	= builder.getDOMImplementation().createDocument(
			    ortus.boxlang.modules.orm.mapping.MappingXMLWriter.ORM_NAMESPACE, "entity-mappings", null );
			combined.getDocumentElement().setAttribute( "version", ortus.boxlang.modules.orm.mapping.MappingXMLWriter.ORM_VERSION );

			for ( EntityRecord entity : ordered ) {
				// Prefer the in-memory mapping (freshly generated, or supplied by a manifest) so no entity file is read;
				// fall back to the on-disk file only for the pre-generated (generateMappings=false) path.
				org.w3c.dom.Document	doc;
				String					xml	= entity.getXmlMapping();
				if ( xml != null && !xml.isEmpty() ) {
					doc = builder.parse( new org.xml.sax.InputSource( new java.io.StringReader( xml ) ) );
				} else if ( entity.getXmlFilePath() != null ) {
					doc = builder.parse( entity.getXmlFilePath().toFile() );
				} else {
					continue;
				}
				org.w3c.dom.NodeList entities = doc.getElementsByTagNameNS( ortus.boxlang.modules.orm.mapping.MappingXMLWriter.ORM_NAMESPACE,
				    "entity" );
				for ( int i = 0; i < entities.getLength(); i++ ) {
					combined.getDocumentElement().appendChild( combined.importNode( entities.item( i ), true ) );
				}
			}

			var transformer = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
			transformer.setOutputProperty( javax.xml.transform.OutputKeys.INDENT, "yes" );
			java.io.StringWriter sw = new java.io.StringWriter();
			transformer.transform( new javax.xml.transform.dom.DOMSource( combined ), new javax.xml.transform.stream.StreamResult( sw ) );
			return sw.toString();
		} catch ( Exception e ) {
			throw new ortus.boxlang.runtime.types.exceptions.BoxRuntimeException( "Failed to build combined ORM mapping.xml document", e );
		}
	}

	/**
	 * Merge the entities' in-memory mappings into one {@code <entity-mappings>} document by text, when every mapping is in
	 * the shape {@link ortus.boxlang.modules.orm.mapping.MappingXMLWriter} writes: an {@code <entity-mappings>} root in the
	 * default ORM namespace, with no prefixed namespaces, holding only {@code <entity>} elements. The result is the same
	 * document the DOM merge builds, without parsing and re-serializing every mapping on each boot.
	 *
	 * @param ordered The entities, parents and hierarchy roots first.
	 *
	 * @return The combined mapping, or null when a mapping is on disk or in another shape (the caller then uses the DOM merge).
	 */
	static String spliceGeneratedMappings( List<EntityRecord> ordered ) {
		String			ns			= ortus.boxlang.modules.orm.mapping.MappingXMLWriter.ORM_NAMESPACE;
		String			rootOpen	= "<entity-mappings";
		String			rootClose	= "</entity-mappings>";
		StringBuilder	combined	= new StringBuilder( 64 * 1024 );
		combined.append( "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<entity-mappings xmlns=\"" ).append( ns )
		    .append( "\" version=\"" ).append( ortus.boxlang.modules.orm.mapping.MappingXMLWriter.ORM_VERSION ).append( "\">\n" );
		for ( EntityRecord entity : ordered ) {
			String xml = entity.getXmlMapping();
			if ( xml == null || xml.isEmpty() ) {
				if ( entity.getXmlFilePath() != null ) {
					return null;
				}
				continue;
			}
			int	start	= xml.indexOf( rootOpen );
			int	open	= start < 0 ? -1 : xml.indexOf( '>', start );
			int	end		= xml.lastIndexOf( rootClose );
			if ( open < 0 || end < open || xml.contains( "xmlns:" ) ) {
				return null;
			}
			String rootTag = xml.substring( start, open );
			if ( !rootTag.contains( "xmlns=\"" + ns + "\"" ) || rootTag.endsWith( "/" ) ) {
				return null;
			}
			String	body		= xml.substring( open + 1, end );
			// Only <entity> elements (and whitespace or comments) may sit under the root, as in the DOM merge
			String	stripped	= body.replaceAll( "(?s)<!--.*?-->", "" ).trim();
			if ( !stripped.isEmpty() && !stripped.startsWith( "<entity " ) && !stripped.startsWith( "<entity>" ) ) {
				return null;
			}
			combined.append( body ).append( '\n' );
		}
		return combined.append( rootClose ).append( '\n' ).toString();
	}

	/**
	 * The position of an entity in the order its mapping files are processed: parents before their subclasses.
	 *
	 * @param entity    The entity record.
	 * @param entityMap Every entity of the session factory, keyed by lower-cased entity name.
	 *
	 * @return The inheritance depth for a subclass, 0 for a root entity that has subclasses, and {@link Integer#MAX_VALUE} for an entity
	 *         outside any hierarchy, which is processed last.
	 */
	private static int mappingRank( EntityRecord entity, Map<String, EntityRecord> entityMap ) {
		var meta = entity.getEntityMeta();
		if ( meta != null && meta.isSubclass() ) {
			return inheritanceDepth( entity, entityMap, new java.util.HashSet<>() );
		}
		// A root entity that is extended by at least one subclass must be processed before the rest.
		String name = entity.getEntityName();
		if ( name != null ) {
			boolean hasChildren = entityMap.values().stream().anyMatch( candidate -> {
				var cm = candidate.getEntityMeta();
				if ( cm == null || !cm.isSubclass() ) {
					return false;
				}
				var pm = cm.getParentMeta();
				if ( pm == null || pm.isEmpty() ) {
					return false;
				}
				var		pa			= pm.getAsStruct( ortus.boxlang.runtime.scopes.Key.annotations );
				String	parentName	= pa != null ? pa.getAsString( ortus.boxlang.modules.orm.config.ORMKeys.entityName ) : null;
				if ( parentName == null || parentName.isBlank() ) {
					parentName = pm.getAsString( ortus.boxlang.runtime.scopes.Key.simpleName );
				}
				return parentName != null && parentName.equalsIgnoreCase( name );
			} );
			if ( hasChildren ) {
				return 0;
			}
		}
		return Integer.MAX_VALUE;
	}

	/**
	 * The depth of an entity in its inheritance hierarchy: 0 for a root entity, 1 for its direct subclasses, and so on.
	 * Used to order mapping files and facade generation parents-first.
	 *
	 * @param entity    The entity record.
	 * @param entityMap Every entity of the session factory, keyed by lower-cased entity name.
	 * @param visited   The entity names already walked (guards against cycles).
	 *
	 * @return The inheritance depth.
	 */
	public static int inheritanceDepth( EntityRecord entity, Map<String, EntityRecord> entityMap, java.util.Set<String> visited ) {
		var meta = entity.getEntityMeta();
		if ( meta == null || !meta.isSubclass() ) {
			return 0;
		}
		var parentMeta = meta.getParentMeta();
		if ( parentMeta == null || parentMeta.isEmpty() ) {
			return 0;
		}
		var		parentAnnotations	= parentMeta.getAsStruct( ortus.boxlang.runtime.scopes.Key.annotations );
		String	parentName			= parentAnnotations != null
		    ? parentAnnotations.getAsString( ortus.boxlang.modules.orm.config.ORMKeys.entityName )
		    : null;
		if ( parentName == null || parentName.isBlank() ) {
			parentName = parentMeta.getAsString( ortus.boxlang.runtime.scopes.Key.simpleName );
		}
		if ( parentName == null || parentName.isBlank() || !visited.add( parentName.toLowerCase().trim() ) ) {
			return 0;
		}
		EntityRecord parent = entityMap.get( parentName.toLowerCase().trim() );
		if ( parent == null ) {
			return 1;
		}
		return 1 + inheritanceDepth( parent, entityMap, visited );
	}
}
