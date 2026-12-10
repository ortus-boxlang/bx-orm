<p align="center">
	<a href="https://bxorm.boxlang.io">
		<img src="docs/images/bxorm-wide.jpg" alt="bx-orm, the ORM for BoxLang" width="720">
	</a>
</p>

<h1 align="center">⚡︎ bx-orm</h1>

<p align="center">
	<strong>Your tables, as BoxLang classes.</strong>
	<br>
	The ORM framework for <a href="https://www.boxlang.io">BoxLang</a>, built on Hibernate ORM 7.
</p>

<p align="center">
	<a href="https://bxorm.boxlang.io">Website</a> |
	<a href="https://bxorm.ortusbooks.com/">Documentation</a> |
	<a href="https://forgebox.io/view/bx-orm">ForgeBox</a> |
	<a href="https://apidocs.ortussolutions.com/#/boxlang-modules/bx-orm/">API docs</a> |
	<a href="https://ortussolutions.atlassian.net/browse/BLMODULES">Issues</a>
</p>

<p align="center">
	<sub>Copyright Since 2023 by Ortus Solutions, Corp | <a href="https://www.ortussolutions.com">www.ortussolutions.com</a></sub>
</p>

---

## What is bx-orm?

bx-orm maps BoxLang classes to database tables and lets you work with the rows as objects. Write a class, get a table, then save, load and query it with static helpers, fluent criteria, automatic type conversion and errors that tell you how to fix the problem.

```js
// models/User.bx
@persistent
@table( "users" )
class {

    @fieldtype( "id" )
    @generator( "native" )
    property id;

    @ormtype( "string" )
    @unique
    @notNull
    property email;

    @ormtype( "timestamp" )
    @autoTimestamp( "create" )
    property createdDate;
}
```

```js
user  = User::get( 1 );
admin = User::findWhere( { email : "admin@example.com" } );
page  = User::list( { max : 20, offset : 40, sort : "email" } );

cars = entityCriteria( "Vehicle" )
    .isEq( "manufacturer.name", "Ford Motor Company" )
    .isGt( "year", 2020 )
    .order( "price" )
    .list();
```

ORM work shares BoxLang's `transaction{}`, so ORM writes and plain SQL commit or roll back together:

```js
transaction {
    entitySave( entityNew( "Purchase", { productID : "123-expensive-watch", purchaseTime : now() } ) );
    queryExecute( "UPDATE stock SET qty = qty - 1 WHERE sku = ?", [ "123-expensive-watch" ] );
}
```

## Why bx-orm?

Hibernate is a powerful engine, but it was built for static Java classes, XML mappings and typed parameters. bx-orm does all of that translation for you, so a dynamic language gets the whole engine and none of the ceremony. It is not a thin wrapper: it is a whole framework between you and Hibernate.

```mermaid
flowchart TB
    A["<b>You write</b><br/>models/User.bx · User::get( id ) · entityCriteria()<br/>ormExecuteQuery() · transaction{} · catch( 'orm.*' )<br/><i>Plain BoxLang. Nothing else.</i>"]
    B["<b>bx-orm does</b><br/>Mapping generation · Generated entity classes · Type conversion<br/>Case-insensitive HQL · Static helpers · Criteria builder<br/>Entity events · Human errors · Transactions on BoxLang's transaction{}<br/>Second-level cache on BoxCache · Boot cache · Observability"]
    C["<b>Engine: Hibernate ORM 7.4.8.Final</b><br/>The query engine, dialects and sessions"]
    D[("<b>Database: any JDBC database</b><br/>MySQL · MariaDB · PostgreSQL · SQL Server · Oracle · SQLite · and more")]
    A --> B --> C --> D
```

| Hibernate on its own | Hibernate through bx-orm |
| --- | --- |
| Java classes or XML for every entity | A BoxLang class; mappings are generated in memory |
| Values must already be the right Java type | `"42"`, dates and booleans are converted for you |
| Case-sensitive HQL names | Write HQL in any case, like the rest of BoxLang |
| Stack traces in Hibernate's terms | `orm.*` errors with your names and the fix |
| Its own transactions and its own cache | BoxLang's `transaction{}` and BoxCache |

## Features

* **Static helpers:** every entity is its own repository, with `User::get()`, `findWhere()`, `count()`, `list()` and more. No service objects, no base class.
* **Criteria queries:** `entityCriteria()` builds a query one method at a time, with automatic joins, subqueries, projections, paging and bulk statements. Values are always bound as parameters.
* **HQL that forgives you:** entity and property names are case-insensitive, like the rest of BoxLang.
* **Entities as structs and queries** for JSON APIs, reports, grids and exports.
* **Entity events** such as `preInsert()`, `postUpdate()` and `postCommit()`, with the power to veto a write.
* **Soft delete, automatic timestamps, locking and read-only loads.**
* **Second-level cache on BoxCache:** every cache region is a BoxLang cache.
* **Boot cache:** production starts without parsing a single entity.
* **Observability:** `onORMQuery`, `onORMFlush` and `onORMException` events, Hibernate statistics, and `ormDiagnostics()`. See [ORM Observability Events](docs/observability-events.md).
* **Every database Hibernate supports,** from MySQL, MariaDB and PostgreSQL to SQL Server, Oracle, Derby, H2 and SQLite.

## Installing

bx-orm needs BoxLang 1.18.0 or later and Java 21 or later, plus a JDBC driver module for your database (for example `bx-mysql`, `bx-postgresql` or `bx-derby`).

```bash
# CommandBox
box install bx-orm

# BoxLang runtime or MiniServer, outside CommandBox
bx-module install bx-orm
```

Pin a version when you need one, for example `box install bx-orm@2.0.0`. The [releases page](https://github.com/ortus-boxlang/bx-orm/releases) lists every version.

## Learn more

* [Quick Start](https://bxorm.ortusbooks.com/bxorm-2.x/getting-started/quick-start): from an empty app to your first entity.
* [Learn bx-orm, the free course](https://bxorm.boxlang.io/course/): one lesson at a time.
* [Upgrading from 1.x](https://bxorm.ortusbooks.com/bxorm-2.x/release-history/upgrading-to-2.0.0): the checklist to move a bx-orm 1.x application.
* [Release history](https://bxorm.ortusbooks.com/bxorm-2.x/release-history): what's new in every version.
* [Coming from ACF or Lucee?](https://bxorm.ortusbooks.com/bxorm-2.x/getting-started/migration-from-cfml): bring the ORM code you already have.

## Development

* **Branches:** send pull requests to `development`.
* **Requirements:** Java 21 and BoxLang 1.18.0. `./gradlew installModuleDependencies` downloads the BoxLang runtime jar and the `bx-mysql` module the tests use.
* **Database:** `docker-compose up -d mysql` starts the MySQL instance the test suite uses. Derby and SQLite tests are embedded.
* **Build and test:** `./gradlew build` (or `./gradlew test --tests '<pattern>'`). Run `./gradlew spotlessApply` before committing.
* **Architecture and design:** see [DEVELOPER.md](DEVELOPER.md) and the skills in `.agents/skills-custom/`.
* **Contributing:** read [CONTRIBUTING.md](CONTRIBUTING.md), and report issues in [Jira](https://ortussolutions.atlassian.net/browse/BLMODULES).

## Skills

This project includes AI agent skills in `.agents/skills/` to assist with development. To install them for use by your agents:

```bash
npx skills experimental_install
```

## Ortus Sponsors

BoxLang is a professional open-source project and it is completely funded by the [community](https://patreon.com/ortussolutions) and [Ortus Solutions, Corp](https://www.ortussolutions.com).  Ortus Patreons get many benefits like a cfcasts account, a FORGEBOX Pro account and so much more.  If you are interested in becoming a sponsor, please visit our patronage page: [https://patreon.com/ortussolutions](https://patreon.com/ortussolutions)

### THE DAILY BREAD

 > "I am the way, and the truth, and the life; no one comes to the Father, but by me (JESUS)" Jn 14:1-12
