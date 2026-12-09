---
name: bx-orm-configuration
description: "Use when working with ORM configuration: ORMConfig properties (generateMappings, autoManageSession, cacheConfig, naming strategy, DDL actions), ORMConnectionProvider (BoxLang datasource → Hibernate ConnectionProvider bridge), naming strategies (MacroCaseNamingStrategy, BoxLangClassNamingStrategy), BootstrapServiceRegistry lifecycle, Hibernate AvailableSettings wiring, and ORMKeys constant definitions."
version: "1.0.0"
domain: bx-orm
triggers: ORMConfig, ORM configuration, orm settings, hibernate configuration, connection provider, naming strategy, MacroCase, BoxLangClassNamingStrategy, ORMConnectionProvider, BootstrapServiceRegistry, AvailableSettings, ddl auto, hibernate properties, ORMKeys
role: expert
scope: bx-orm
related-skills: bx-orm-session-management, bx-orm-entity-mapping, bx-orm-cache-integration, bx-orm-transactions
---

# BoxLang ORM — Configuration

## Overview

The configuration layer translates BoxLang ORM settings (defined in `Application.bx` or `boxlang.json`) into Hibernate's `Configuration` and property system. It provides a custom connection provider that bridges BoxLang datasources to Hibernate, configurable naming strategies, and comprehensive ORM settings management.

## Configuration Flow

```mermaid
flowchart LR
    A["Application.bx<br/>this.ormSettings = {}"] --> B["ORMConfig<br/>(parses & validates)"]
    B --> C["toHibernateConfig()<br/>→ Configuration"]
    C --> D["toHibernateProperties()<br/>→ Properties"]
    D --> E["SessionFactoryBuilder<br/>build()"]
    E --> F["Hibernate<br/>SessionFactory"]
```

## Key Classes

| Class | Package | Responsibility |
| --- | --- | --- |
| `ORMConfig` | `ortus.boxlang.modules.orm.config` | Configuration manager, normalizer, validator; converts BoxLang settings to Hibernate props |
| `ORMConnectionProvider` | `ortus.boxlang.modules.orm.config` | Hibernate `ConnectionProvider` backed by BoxLang's `ConnectionManager` |
| `ORMKeys` | `ortus.boxlang.modules.orm.config` | Central constants: config keys, interception points, ORM metadata keys |
| `MacroCaseNamingStrategy` | `ortus.boxlang.modules.orm.config.naming` | `MACRO_CASE` physical naming strategy |
| `BoxLangClassNamingStrategy` | `ortus.boxlang.modules.orm.config.naming` | BoxLang naming conventions strategy |

## ORMConfig — Configuration Hub

### Property Categories

| Category | Properties | Default |
| --- | --- | --- |
| **Mapping** | `generateMappings`, `autoGenMap` (deprecated) | `true` |
| **Session** | `autoManageSession` | `false` |
| **Cache** | `secondaryCacheEnabled`, `cacheProvider`, `cacheConfig` (parsed into `cacheRegions` / `cacheConfigFile`) | off, `BoxCacheProvider` |
| **Schema** | `dialect`, `schema`, `catalog`, `ddl` (none/update/create/create-drop/validate) | auto-detect |
| **Naming** | `namingStrategy`, `tablePrefix` | `MacroCaseNamingStrategy` |
| **Paths** | `entityPaths`, `sqlScript` (runs only when `dbcreate` creates the tables; resolved like `expandPath()`) | `[ "/models" ]` |
| **Logging** | `logSQL`, `logSQLFormat`, `logSQLParameters`, `logLevel` | `false` |
| **Entity Defaults** | `useDBForMapping`, `eventHandler`, `datasource` | — |
| **Entity classes** | `staticMethods` (static helper methods such as `User::get( 1 )`, see `statics/StaticEntityMethods`) | `true` |

### Compatibility-only settings

- `proxyLazyLoading` is parsed but has no effect (a lazy to-one is always a proxy); setting it logs a one-time warning
  (`PROXY_LAZY_LOADING_WARNED`).
- `sqlScript` and a `cacheConfig` path go through `resolveAppPath()`: used as written when the file exists, else expanded
  like `expandPath()`, else kept as written. `createsSchema( dbcreate )` decides whether `hbm2ddl.import_files` is set.

### Configuration Parsing

```java
public class ORMConfig {
    // Core settings with defaults
    public boolean  generateMappings      = true;
    public boolean  autoManageSession     = false;
    public String   cacheProvider         = "BoxCacheProvider";
    public String              cacheConfigFile;                              // resolved cacheConfig path, else null
    public CacheRegionSettings cacheRegions = CacheRegionSettings.EMPTY;     // BoxCache properties per region (see bx-orm-cache-integration)
    public String   dialect;
    public String   ddl                   = "none";
    public String   namingStrategy        = "MacroCaseNamingStrategy";
    public String   tablePrefix;
    public String   schema;
    public String   catalog;
    public boolean  logSQL                = false;
    public boolean  logSQLFormat          = false;
    public boolean  logSQLParameters      = false;
    public String   logLevel              = "WARN";
    public List<String> entityPaths       = List.of( "/models" );
    public String   eventHandler;
    public boolean  saveMapping           = true;
    // ... etc
}
```

### Converting to Hibernate Properties

```java
public Properties toHibernateProperties() {
    Properties props = new Properties();

    props.setProperty( AvailableSettings.DIALECT, resolveDialect() );
    props.setProperty( AvailableSettings.HBM2DDL_AUTO, ddl );
    props.setProperty( AvailableSettings.SHOW_SQL, String.valueOf( logSQL ) );
    props.setProperty( AvailableSettings.FORMAT_SQL, String.valueOf( logSQLFormat ) );
    props.setProperty( AvailableSettings.USE_SQL_COMMENTS, String.valueOf( logSQLParameters ) );
    props.setProperty( AvailableSettings.CURRENT_SESSION_CONTEXT_CLASS, "managed" );

    // Cache configuration
    if ( cacheProvider != null ) {
        props.setProperty( AvailableSettings.CACHE_REGION_FACTORY,
            "org.hibernate.cache.jcache.JCacheRegionFactory" );
        props.setProperty( "hibernate.javax.cache.provider",
            BoxHibernateCachingProvider.class.getName() );
    }

    // Default schema/catalog
    if ( schema != null ) props.setProperty( AvailableSettings.DEFAULT_SCHEMA, schema );
    if ( catalog != null ) props.setProperty( AvailableSettings.DEFAULT_CATALOG, catalog );

    return props;
}
```

### Naming Strategy Resolution

```java
public PhysicalNamingStrategy resolveNamingStrategy() {
    switch ( namingStrategy ) {
        case "MacroCaseNamingStrategy":
            return new MacroCaseNamingStrategy();
        case "BoxLangClassNamingStrategy":
            return new BoxLangClassNamingStrategy();
        default:
            // Try to load a custom class
            IClassRunnable strategyClass = CLASS_LOCATOR
                .loadClass( namingStrategy )
                .invokeConstructor()
                .getTarget();
            return new DynamicNamingStrategy( strategyClass );
    }
}
```

## Boot Cache Settings (`ormManifest`)

| Setting | Values | Effect |
| --- | --- | --- |
| `ormManifest` | `off` (default), `auto`, `trust` | `auto` boots normally and writes `.bxorm/` (manifest + `facades-{app}.jar`); `trust` boots from it with no discovery or parsing and fails closed when it is missing or stale. |
| `ormManifestLocation` | path | Moves the folder holding `.bxorm/` (relative to the app root, or absolute). |

- Build the cache without a server for Docker/CI: `boxlang --bx-config <server boxlang.json> module:orm generate`
  (`ManifestGenerator`). It loads the Application class without starting it, so `ORMConfig` is built from the same
  `this.ormSettings` the server uses.
- The settings fingerprint a `trust` boot checks covers dialect, datasource, naming strategy, application name,
  `dbcreate`, `quoteIdentifiers` and `entityPaths` (`ManifestService.configFingerprint`). Adding a setting that changes
  the generated mappings means adding it there too.
- Entity sources are recorded as BoxLang paths under their entity roots (`MappingGenerator.resolveEntityRoots`), never
  machine paths, so a cache built in one place verifies wherever it is deployed.
- An app must see the same entity in every mode. Discovery normalizes annotations in the class's own metadata structs
  (`entityName`, `table`, default `fieldtype`/`ormType`, ...), and code reads them back (ColdBox's `ObjectPopulator`
  resolves relationships by `entityName`). A `trust` boot replays the manifest's normalized metadata onto each entity
  class (`EntityMetadataPublisher`), so a new normalization in the inspectors is published in `trust` mode with no extra
  work. `ManifestLifecycleBootTest` compares `getClassMetadata()` after an `auto` and a `trust` boot (sources touched in
  between so BoxLang recompiles the classes).

## ORMConnectionProvider — Datasource Bridge

Bridges BoxLang's `ConnectionManager` / `DataSource` system to Hibernate's `ConnectionProvider`
interface. It is **transaction-aware**: inside a BoxLang `transaction{}` it hands Hibernate the
transaction's shared connection so ORM writes ride the BoxLang transaction. **For the full
transaction design, see the `bx-orm-transactions` skill.**

```java
public class ORMConnectionProvider implements ConnectionProvider {
    private Key           datasourceName;
    private BoxLangLogger logger;

    @Override
    public Connection getConnection() throws SQLException {
        ConnectionManager cm = getConnectionManager();       // RequestBoxContext → IJDBCCapableContext
        DataSource        ds = resolveDatasource( cm );
        // Transaction-aware: the transaction's shared connection inside a transaction{}, else a fresh pooled one.
        return cm.getBoxConnection( ds );
    }

    @Override
    public void closeConnection( Connection conn ) throws SQLException {
        // BoxLang owns the transaction connection (commit/rollback/close). Skip closing it here.
        if ( isActiveTransactionConnection( conn ) ) {
            return;
        }
        conn.close();  // fresh pooled connection → back to the pool
    }

    @Override
    public boolean supportsAggressiveRelease() {
        // Required so Hibernate honors DELAYED_ACQUISITION_AND_RELEASE_AFTER_STATEMENT (per-statement
        // acquire/release), which is what lets each statement ride the current transaction connection.
        return true;
    }
}
```

`SessionFactoryBuilder` pairs this with
`CONNECTION_HANDLING = PhysicalConnectionHandlingMode.DELAYED_ACQUISITION_AND_RELEASE_AFTER_STATEMENT`
so the session never holds a single connection for its lifetime.

**Important**: The `ORMConnectionProvider` is built once per datasource at ORM startup and registered with Hibernate via:

```java
configuration.setProperty(
    AvailableSettings.CONNECTION_PROVIDER,
    ORMConnectionProvider.class.getName()
);
```

## Naming Strategies

### MacroCaseNamingStrategy

Converts camelCase to MACRO_CASE:

| Input | Output |
| --- | --- |
| `authors` | `AUTHORS` |
| `bookAuthors` | `BOOK_AUTHORS` |
| `authorContact` | `AUTHOR_CONTACT` |

```java
public class MacroCaseNamingStrategy implements PhysicalNamingStrategy {
    @Override
    public Identifier toPhysicalTableName( Identifier logicalName, JdbcEnvironment env ) {
        return toMacroCase( logicalName );
    }
    // Also applies to catalog, schema, sequence, and column names
}
```

### BoxLangClassNamingStrategy

Applies BoxLang naming conventions (plug-in point; currently delegates to `MacroCaseNamingStrategy` with additional BoxLang-specific transforms).

## ORMKeys — Central Constants

```java
public class ORMKeys {
    // Service & context keys
    public static final Key ORMService     = Key.of( "ORMService" );
    public static final Key ORMContext     = Key.of( "ORMContext" );

    // Entity metadata keys
    public static final Key entityName          = Key.of( "entityname" );
    public static final Key table               = Key.of( "table" );
    public static final Key schema              = Key.of( "schema" );
    public static final Key catalog             = Key.of( "catalog" );
    public static final Key readOnly            = Key.of( "readonly" );
    public static final Key batchsize           = Key.of( "batchsize" );
    public static final Key cacheUse            = Key.of( "cacheuse" );
    public static final Key cacheName           = Key.of( "cachename" );
    public static final Key discriminatorColumn = Key.of( "discriminatorColumn" );
    public static final Key discriminatorValue  = Key.of( "discriminatorValue" );
    public static final Key fieldType           = Key.of( "fieldtype" );
    public static final Key persistent          = Key.of( "persistent" );
    public static final Key datasource          = Key.of( "datasource" );

    // Interception points
    public static final Key preORMLoad   = Key.of( "preORMLoad" );
    public static final Key postORMLoad  = Key.of( "postORMLoad" );
    public static final Key preORMSave   = Key.of( "preORMSave" );
    public static final Key postORMSave  = Key.of( "postORMSave" );
    public static final Key preORMDelete = Key.of( "preORMDelete" );
    public static final Key postORMDelete = Key.of( "postORMDelete" );
    // ... and more
}
```

**Always use `ORMKeys` constants** rather than string literals when accessing ORM metadata, context attachments, or interception points.

## File Locations

```
src/main/java/ortus/boxlang/modules/orm/config/
├── ORMConfig.java                 # Configuration manager
├── ORMConnectionProvider.java     # Hibernate ConnectionProvider bridge
├── ORMKeys.java                   # Central constants
├── EventListener.java             # Hibernate Integrator (covered in event-system skill)
└── naming/
    ├── MacroCaseNamingStrategy.java
    └── BoxLangClassNamingStrategy.java
```

## Best Practices

1. **Use `ORMKeys` constants exclusively** — never use string literals for ORM metadata keys; it prevents typos and makes refactoring safe.
2. **`Dialect` auto-detection is preferred** — with no `dialect`, Hibernate detects it from the connection's JDBC metadata. Before boot, `config/DatabaseDetection` (called from `SessionFactoryBuilder.buildConfiguration()`) checks the connection once: when the MySQL driver reports a MariaDB server, or `DatabaseMetaData.getSQLKeywords()` fails (MySQL Connector/J on MariaDB reads a MySQL-only column), it sets `jakarta.persistence.database-product-name`, the version settings and `hibernate.boot.allow_jdbc_metadata_access=disallow`, so Hibernate picks the dialect from those. Every other database is left to Hibernate. Only set `dialect` explicitly when auto-detection fails.
3. **`ddl` values mirror Hibernate's `hbm2ddl.auto`** — `none`, `update`, `create`, `create-drop`, `validate`. Use `update` in development and `validate` in production.
4. **Connection provider is singleton per datasource** — it's created once and reused for all sessions on that datasource; don't hold per-session state.
5. **`cacheProvider` defaults to `BoxCacheProvider`** — this uses BoxLang's internal cache service; custom providers must implement `ICacheProvider`.
6. **BootstrapServiceRegistry must be closed on failure** — but not on success; see Session Management skill for details.
7. **`sqlFunctions`** is parsed by `config/SqlFunctions` and registered with `Configuration.registerFunctionContributor()`;
   `ormGetSQLFunctions()` and `ormDiagnostics()` read it from the booted app's `ORMConfig`.
8. **`useDBForMapping`** (default false) runs `mapping/DatabaseMappingInspector` at mapping time: ormtypes and missing ids
   from JDBC metadata, no foreign keys.
9. **`hibernate.transaction.coordinator_class`** is set to a per-config `BoxTransactionCoordinatorBuilder` (see the
   transactions skill) before `hibernateProperties` are applied, so an app can still choose JTA.
