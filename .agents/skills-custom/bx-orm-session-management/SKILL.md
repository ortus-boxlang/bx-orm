---
name: bx-orm-session-management
description: "Use when working with ORM session lifecycle: ORMService (global service), ORMApp (application-scoped ORM state), ORMContext (request/thread-scoped session tracking), SessionFactoryBuilder (Hibernate session factory per datasource), HQLQuery (HQL execution), session open/close, flush, eviction, context attachments, BoxRuntime service registration, and shutdown listeners."
version: "1.0.0"
domain: bx-orm
triggers: ORMService, ORMApp, ORMContext, SessionFactoryBuilder, HQLQuery, hibernate session, session factory, orm session, session lifecycle, flush, evict, clear session, close session, getSession, datasource binding, context attachment
role: expert
scope: bx-orm
related-skills: bx-orm-hibernate-bridge, bx-orm-configuration, bx-orm-event-system, bx-orm-transactions
---

# BoxLang ORM — Session Management

## Overview

The session management layer controls the lifecycle of Hibernate `Session` and `SessionFactory` objects within the BoxLang runtime. It ensures correct session scoping (application, request, thread), proper shutdown, and datasource-aware session resolution.

## Architecture

```mermaid
flowchart TB
    subgraph "Application Scope"
        A["ORMService<br/>(BaseService)"] --> B["ormApps: Map&lt;Key, ORMApp&gt;"]
        B --> C["ORMApp"]
    end
    subgraph "ORMApp (per application)"
        C --> D["sessionFactories: Map&lt;Key, SessionFactory&gt;"]
        C --> E["datasources: List&lt;DataSource&gt;"]
        C --> F["entityRecords: List&lt;EntityRecord&gt;"]
        C --> G["ormConfig: ORMConfig"]
        D --> H["SessionFactoryBuilder<br/>(per datasource)"]
    end
    subgraph "Request/Thread Scope"
        I["ORMContext<br/>(context attachment)"] --> J["sessions: Map&lt;Key, Session&gt;"]
        I --> K["config: ORMConfig"]
        J --> L["HQLQuery"]
    end
```

## Key Classes

| Class | Scope | Responsibility |
| --- | --- | --- |
| `ORMService` | Global (BoxRuntime service) | Entry point; manages `ORMApp` map; provides static helpers |
| `ORMApp` | Application | Holds session factories, datasources, config for one BoxLang app |
| `ORMContext` | Request / Thread | Manages Hibernate sessions for the lifetime of a context |
| `SessionFactoryBuilder` | Startup | Configures and builds a Hibernate `SessionFactory` per datasource |
| `HQLQuery` | Request | Wraps HQL query execution with parameter binding |

## ORMService — Global Service Layer

`ORMService` extends `BaseService` and is registered with the BoxLang runtime as a global service:

```java
public class ORMService extends BaseService {
    // The BoxLang runtime gets the ORM service via:
    // runtime.getGlobalService( ORMKeys.ORMService )

    private Map<Key, ORMApp> ormApps = new ConcurrentHashMap<>();

    // Interception points that the ORM service announces
    private static final Key[] ORM_INTERCEPTION_POINTS = List.of(
        ORMKeys.preORMLoad,
        ORMKeys.postORMLoad,
        ORMKeys.preORMSave,
        ORMKeys.postORMSave,
        // ... etc
    );
}
```

### Static Helper Methods

```java
// Get entity name from a compiled BoxLang class
public static String getEntityName( IClassRunnable entity ) {
    return entity.getMetaData()
        .getAsStruct( Key.annotations )
        .getAsString( ORMKeys.entityName );
}

// Get entity identifier from a BoxLang entity instance
public static Object getEntityIdentifier( IClassRunnable entity ) {
    return entity.getVariablesScope().get( ORMKeys.entityIdentifier );
}

// Set entity identifier on a BoxLang entity instance
public static void setEntityIdentifier( IClassRunnable entity, Object id ) {
    entity.getVariablesScope().put( ORMKeys.entityIdentifier, id );
}

// Get simple class name from FQN
public static String getClassNameFromFQN( String fqn ) {
    String[] parts = fqn.split( "\\." );
    return parts[ parts.length - 1 ];
}
```

### ORM Application Names

Each BoxLang application gets a unique ORM app name. This name is an MD5 hash of the application name and datasource configuration, ensuring unique session factory names across applications:

```java
public static Key getORMAppName( IBoxContext context ) {
    String appName = context.getApplicationName();
    String hash = EncryptionUtil.hash( appName + datasourceConfig );
    return Key.of( hash );
}
```

## ORMApp — Application-Scoped State

`ORMApp` persists for the lifetime of a BoxLang application and manages:

```java
public class ORMApp {
    private BoxLangLogger              logger;
    private Map<Key, SessionFactory>   sessionFactories;  // Keyed by datasource name
    private List<DataSource>           datasources;
    private List<EntityRecord>         entityRecords;
    private ORMConfig                  ormConfig;
    private Key                        appName;
}
```

### Startup Sequence

1. `ORMService.startupORMApplication( context )` is called on application start.
2. An `ORMApp` is created (or retrieved if already exists).
3. `MappingGenerator` discovers entities.
4. For each datasource, a `SessionFactoryBuilder` builds a Hibernate `SessionFactory`.
5. Session factories are stored in `sessionFactories` map, keyed by datasource name.

### Session Factory Retrieval

```java
public SessionFactory getSessionFactory( Key datasource ) {
    return sessionFactories.get( datasource );
}

// Convenience: get session factory for default datasource
public SessionFactory getDefaultSessionFactory() {
    return sessionFactories.get( datasources.get( 0 ).getName() );
}
```

### Shutdown

```java
public void shutdown() {
    // Close all session factories
    sessionFactories.values().forEach( SessionFactory::close );
    sessionFactories.clear();
    entityRecords.clear();
}
```

## ORMContext — Request/Thread-Scoped State

`ORMContext` is transient — it exists for the lifetime of a BoxLang request or thread. It's stored as a **context attachment** on `IBoxContext`:

```java
public class ORMContext {
    // Sessions opened during this context, keyed by datasource
    private Map<Key, Session> sessions = new ConcurrentHashMap<>();
    private ORMConfig         config;
}
```

### Context Attachment

```java
// Get (or create) the ORM context for the current request/thread
public static ORMContext getForContext( IJDBCCapableContext context ) {
    if ( !context.hasAttachment( ORMKeys.ORMContext ) ) {
        ORMContext ormContext = new ORMContext( config );
        context.setAttachment( ORMKeys.ORMContext, ormContext );
    }
    return context.getAttachment( ORMKeys.ORMContext );
}
```

### Session Retrieval

```java
public Session getSession( Key datasource ) {
    return sessions.computeIfAbsent( datasource, ds -> {
        SessionFactory factory = ormApp.getSessionFactory( ds );
        Session session = factory.openSession();
        if ( !config.autoManageSession ) {
            session.setHibernateFlushMode( FlushMode.MANUAL );  // only explicit flush() writes
        }
        return session;
    } );
}
```

### flushForQuery — in-transaction read-your-writes

Because the ORM runs no Hibernate transaction (it rides the BoxLang transaction connection),
Hibernate suppresses auto-flush-before-query. `ORMContext.flushForQuery(session)` flushes when a
BoxLang transaction is active so an in-transaction ORM query sees its own pending writes. It is
called by the query choke points (`ORMApp.loadEntitiesByFilter`, `HQLQuery.execute`). See the
**`bx-orm-transactions`** skill for the whole transaction design.

```java
public void flushForQuery( Session session ) {
    if ( session != null && session.isOpen() && getConnectionManager().isInTransaction() ) {
        session.flush();
    }
}
```

### Shutdown Listener

The ORM registers a shutdown listener that fires when a context is destroyed:

```java
private static Consumer<IBoxContext> shutdownListener = ctx -> {
    if ( !ctx.hasAttachment( ORMKeys.ORMContext ) ) return;

    ORMContext ormRequestContext = ctx.getAttachment( ORMKeys.ORMContext );
    // Close all sessions in this context
    ormRequestContext.getSessions().forEach( ( ds, session ) -> {
        if ( session.isOpen() ) {
            session.close();
        }
    } );
    ormRequestContext.getSessions().clear();
};
```

### Thread Safety Scenario

```java
// Example: parallel entity creation creates N+1 sessions
entityNew( "MyEntity" );  // Request context → 1 session

items.each( item -> {
    entityNew( "MyEntity" );  // Thread context → N sessions
}, true );  // parallel execution

// Each thread's ORMContext is auto-shutdown on thread completion.
// The request's ORMContext is shutdown at request end.
```

## SessionFactoryBuilder

Configures and builds a Hibernate `SessionFactory` for a single datasource:

```java
public class SessionFactoryBuilder {
    private Key                datasourceName;
    private ORMConfig          ormConfig;
    private List<EntityRecord> entities;
    private IJDBCCapableContext context;

    public SessionFactory build() {
        Configuration configuration = new Configuration();

        // 1. Set Hibernate properties from ORMConfig
        configuration.setProperties( ormConfig.toHibernateProperties() );

        // 2. Register the BoxLang representation strategy via the pluggable persister factory
        //    (Hibernate 6+ removed the tuplizer; see the bx-orm-hibernate-bridge skill).
        configuration.getProperties().put( "hibernate.persister.factory", new BoxPersisterFactory( entityMap, ormConfig.facadeNamespace ) );
        configuration.setInterceptor( new ORMInterceptor() );

        // 3. Set connection provider (BoxLang datasource → JDBC) — transaction-aware, see bx-orm-transactions
        configuration.getProperties().put(
            AvailableSettings.CONNECTION_PROVIDER,
            new ORMConnectionProvider( datasourceName )
        );
        // 3b. Acquire/release a connection PER STATEMENT so each statement rides the current
        //     BoxLang transaction connection (or a fresh pooled one). See bx-orm-transactions.
        configuration.getProperties().put(
            AvailableSettings.CONNECTION_HANDLING,
            PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_RELEASE_AFTER_STATEMENT
        );

        // 4. Generate and add entity mappings
        for ( EntityRecord entity : entities ) {
            String xml = generateMapping( entity );
            configuration.addXML( xml );
        }

        // 5. Build the session factory
        return configuration.buildSessionFactory();
    }
}
```

### BootstrapServiceRegistry Management

The `BootstrapServiceRegistry` must remain open on success but closed on failure:

```java
try {
    SessionFactory sf = configuration.buildSessionFactory();
    // SUCCESS: don't close bootstrapRegistry — it's closed transitively via sf.close()
    return sf;
} catch ( Exception e ) {
    // FAILURE: close the registry to avoid resource leaks
    if ( bootstrapRegistry != null ) {
        bootstrapRegistry.close();
    }
    throw e;
}
```

## HQLQuery — HQL Execution

Wraps HQL query execution against the ORM session:

```java
public class HQLQuery {
    private Key              datasource;
    private Session          session;
    private ORMApp           ormApp;
    private IBoxContext      context;
    private ORMContext       ormContext;
    private List<QueryParameter> parameters;

    public HQLQuery( String hql, IBoxContext context, Key datasource ) {
        this.context = context;
        this.datasource = datasource;
        this.ormApp = ormService.getORMAppByContext( context );
        this.ormContext = ORMContext.getForContext( context );
        this.session = ormContext.getSession( datasource );
    }

    public Object execute() {
        org.hibernate.Query query = session.createQuery( hql );
        bindParameters( query );
        return query.list();
    }
}
```

How `prepare()` compiles user HQL (`ormExecuteQuery`, `dbtype="hql"`), in order:

1. Named and positional params are rewritten to `?1..?n` (`this.hql`).
2. `HQLCaseResolver.compile` corrects the case of entity and property names when Hibernate cannot resolve them (cached in `ORMApp.correctedHQL`).
3. If Hibernate rejects an integer literal compared with a boolean or an association ("Cannot compare left expression of type 'X' with right expression of type 'java.lang.Integer'"), `HQLLiteralBinder` replaces the literals compared with `=`, `<>` or `!=` by `?n+1..` and compiles again; the rewrite is cached in `ORMApp.literalRewrites` and its values are bound after the user params, through `resolveBindValue` (so an id becomes the related entity). Valid HQL is never rewritten.

Query options: `maxResults` / `offset` go through `HQLQuery.intOption` (`IntegerCaster`) in `HQLQuery.prepare()` and `ORMApp.applyFilterOptions()`, so BoxLang numbers (`9*1`) and numeric strings work.

Filter-built HQL (`entityLoad` with a filter struct or sort order, `entityLoadByExample`) maps BoxLang property names to Hibernate attribute names with `ORMApp.attributeName` (exact match first, then ignoring case; the names are read from the metamodel once per entity and cached in `ORMApp`): the facade's attribute for `BlogName` is `blogName`.

## File Locations

```
src/main/java/ortus/boxlang/modules/orm/
├── ORMService.java             # Global service; ORMApp map; static helpers
├── ORMApp.java                 # Application-scoped state
├── ORMContext.java             # Request/thread-scoped session tracker
├── SessionFactoryBuilder.java  # Hibernate SessionFactory construction
└── HQLQuery.java               # HQL query wrapper
```

## Best Practices

1. **`ORMContext` is always attached to a context** — never hold a reference to `ORMContext` beyond the lifetime of its owning `IBoxContext`.
2. **Sessions are lazily created** — `getSession(datasource)` creates on first access; don't eagerly open sessions.
3. **Close sessions in reverse order** — if manual close is needed, close most-recently-opened first.
4. **The shutdown listener is registered once** — via `BoxRuntime` context lifecycle hooks; don't re-register.
5. **`BootstrapServiceRegistry` lifecycle is subtle** — close only on the failure path; on success, it lives as long as the `SessionFactory`.
6. **HQLQuery always goes through ORMContext** — never bypass the context to get a session directly.
