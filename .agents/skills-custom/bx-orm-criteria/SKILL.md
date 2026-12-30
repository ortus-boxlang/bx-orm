---
name: bx-orm-criteria
description: "Use when working on entityCriteria(), the fluent query builder: CriteriaBuilder (recorder, path/join resolution, HQL compiler, terminals), CriteriaMethods (the BoxLang method table, aliases, named args, not*/with* prefixes), CriteriaProjections, EntityModel (metamodel paths and did-you-mean), HqlParts (where-clause nodes), SqlCapture (getSQL through a StatementInspector), SqlFormat, and HQLQuery.ofNumbered/prepare."
version: "1.0.0"
domain: bx-orm
triggers: entityCriteria, criteria, CriteriaBuilder, CriteriaMethods, CriteriaProjections, EntityModel, HqlParts, SqlCapture, SqlFormat, getSQL, peekSQL, logSQL, startSqlLog, getSqlLog, restrictions, Restrictions, subGeAll, propertyGtSome, withProjections, project, anyOf, allOf, subquery, paginate, chunk, each, pluck, with{Association}, createCriteria, cborm criteria
role: expert
scope: bx-orm
related-skills: bx-orm-bif-development, bx-orm-session-management, bx-orm-hibernate-bridge
---

# BoxLang ORM — entityCriteria()

## Shape

`entityCriteria( "Vehicle" )` returns a `CriteriaBuilder` (Java, `criteria/`). It is a **recorder**: building methods
change it and return it; terminal methods compile one HQL query, run it through `HQLQuery.ofNumbered(...).prepare(true)`
and never change the builder; `copy()` branches it.

| Class | Role |
| --- | --- |
| `CriteriaBuilder` | State (aliases, joins, where tree, projections, orders, paging, options, steps), path resolution, HQL compile, terminals, `getSQL`, `toString` |
| `CriteriaMethods` | Every BoxLang method: names and aliases, parameter names (named args), `not<Condition>` and `with<Association>` prefixes, did-you-mean for unknown methods, Java-method fallback (`getClass` for dumps) |
| `CriteriaProjections` | The `p` object of `project( ( p ) => ... )` |
| `EntityModel` | Hibernate JPA metamodel wrapper: attributes (case-insensitive), kind (basic, to-one, to-many, values, component), id name |
| `HqlParts` | Where-clause nodes: `Frag` (text, `Param`, subquery), `Group` (and/or), `Not`; `RenderContext` numbers `?1..?n` |
| `SqlCapture` | `StatementInspector` registered in `SessionFactoryBuilder`; while capturing it records the first SQL and throws `Captured`, so nothing runs |
| `SqlFormat` | Line breaks for `getSQL( format = true )` |
| `Restrictions` / `Restriction` | `c.restrictions`: stateless `IReferenceable` that records a condition call (`Restriction`) instead of adding it; replayed on the target builder via `CriteriaMethods.invoke` |

## Rules

- BoxLang reaches the builder through `IReferenceable` (`dereferenceAndInvoke`), not Java reflection. Add a method with
  `def( "name|alias", "param|alt,param2", isCondition, ( c, x, a ) -> ... )` in `CriteriaMethods`.
- Paths are resolved when the condition is added (`resolve`): case fixed from the metamodel, unknown names raise
  `orm.property.unknown` with did-you-mean. Dotted paths join: conditions inner, inside `anyOf`/`not` left
  (`optionalDepth`), order/projection left. Joins are keyed by `parentAlias.attribute` and reused. `assoc.id` uses the
  foreign key, no join.
- HQL aliases are internal (`bx_this`, `bx_jN`, `bx_sN`); user aliases map to them. In a subquery, unqualified paths
  start at the subquery entity and `this.` is the outer root.
- Values are always bound (`Param`), wrapped as `{ value : v }` so `QueryParameter` never reads a struct or entity as
  options. Association values (id or entity) are resolved by `HQLQuery`. Hibernate coerces types.
- Entity rows with a referenced to-many join (no projections, no `asDistinct()`) match the root by id in a subquery
  (`compileRootsById()`): `select bx_o from E bx_o [fetch joins, to-one sort joins] where bx_o in (select bx_this from
  E bx_this <all joins and conditions>) order by <sort on bx_o>`. Never `select distinct root`: the database would
  compare every column (fails on PostgreSQL `json`, SQL Server `text`, Oracle `CLOB`; PostgreSQL also rejects an
  `order by` on a joined column with it), and in-memory de-duplication would break `limit`/`offset` (BLMODULES-319).
  The outer query renames aliases (`bx_this` -> `bx_o`, `bx_jN` -> `bx_oN`, `toOuter()`); a sort through a collection
  is an `orm.argument` error. `asStruct()`/`asQuery()` and the memento root query (`compileColumns()`) use the same
  shape. Without a to-many condition the HQL is unchanged. `count()` uses `count(distinct root)`; fetch-only joins are
  skipped outside entity lists.
- `chunk`/`each` read in batches (keyset by id when there is no order, else offset), flush + clear after each batch.
- `getSQL` refuses when the app configured its own statement inspector.
- Events: `beforeCriteriaBuilderList/Count/Get`, `after...`, `onCriteriaBuilderAddition` (registered in `ORMService`).
- Bulk terminals `updateAll( struct )` / `deleteAll()` compile through `compileBulk`: one HQL `update`/`delete` from
  the recorded conditions; with joins, `where bx_u.<id> in (select ...)` (Hibernate wraps it in a derived table for
  MySQL). They flush first and bypass entities (no events, cascades, versions, timestamps). Paging, collections and
  composite ids with joins are `orm.argument`.
- Function paths: `resolve()` hands `name( args )` to `resolveFunction()`; arguments are paths, nested functions,
  numbers, `'strings'` or `x as Type`, anything else `orm.argument`. `sqlFunctions` names work the same way.
- `defaultSort` applies in `compile()` (and `compileColumns()`) when there is no `order()` and no projection.
- `asStruct( includes, options )` sets a `MementoSpec`; `list`/`get`/`first`/`paginate` then go through
  `MementoProjection` (root query from `copy()` + `compileColumns()`, one extra query per to-many, rows grouped by parent
  id). A plain property with a hand-written getter (not a `GeneratedGetter`) is read by copying the row's plain values
  into a scratch instance and calling the getter. `each`/`chunk` refuse it. Plain `asStruct()` rows get ISO 8601 dates.
- `c.restrictions.<condition>( ... )` is allowed only when `CriteriaMethods.isRestriction()` (condition, `not...` form, or
  `or`/`and`/`not` and aliases); it returns a `Restriction`. `CriteriaBuilder.call()` replays a `Restriction` like a
  closure, so `or`/`and`/`not`/`add( restrictions... )` accept both. Misspellings get did-you-mean via
  `suggestCondition()`.
- Join conditions: `joinTo( assoc, alias, kind, withClause )` evaluates the restriction/closure into `Join.with` (a
  `Group`, pushed on `groups` while it runs) and `renderFrom` writes it as `join ... on <cond>`. It may use the new
  alias, but a path that creates another join is `orm.argument` (an `on` clause cannot see later joins). `copy()`
  copies and retargets `with`.
- `singleRow` (on `createAlias`/`joinTo`/`innerJoin`/...): `Join.singleRow` lets `needSortJoin()` sort through a
  collection. The outer query re-applies only the `on` clause, not `where` conditions. Each such join gets a
  `SingleRowCheck` on `Compiled` (`group by` root ids `having count(*) > 1` over every matching root), run by `run()`
  and the stream path before the query; a hit is `orm.argument`. `getHQL()`/`getSQL()` do not run it.
- `resultTransformer( name )` maps cborm's Hibernate 5 constants (`c.DISTINCT_ROOT_ENTITY` etc. are strings from
  `dereference`): `DISTINCT_ROOT_ENTITY` sets `distinctRoots` (repeats dropped in `shapeRows` by identity, no SQL
  `distinct`), `ROOT_ENTITY` entities, `ALIAS_TO_ENTITY_MAP` structs, `PROJECTION` no-op.
- `sql()` and `sqlProjection` go through `nativeSql()`: `?`, `{alias}.col`, `{prop}`, and the Hibernate 5 aliases
  `this_.col` / `<alias><n>_.col` (`legacyAliasColumn()`, alias cut to 10 chars, `n` = creation index). Unknown aliases
  and quoted text are left as written. `sqlProjection` takes no `?`.
- cborm 5 parity: `count()` clears `projections`, `shape` and `memento` after running; `whereStruct()` turns a
  `List`/array value into `in`; subclass ids come from `EntityInspector.idProperties()`.
- `order()` falls back to a projection alias (`projectionAlias()`) when the name is not a property; properties win.
- `EntityModel.find()` falls back to attributes declared only by subclass entities (`subtypeAttributes()`); HQL resolves
  them on the subtype (Hibernate's implicit treat).
- A name declared by several subtypes (`EntityModel.subtypesDeclaring()` > 1) resolves to
  `coalesce(treat(x as A).p, treat(x as B).p)` (`subtypeCoalesce()`); Hibernate 7 refuses the implicit path. Different
  types, an association, or a path continuing through it: `orm.property.ambiguous`.
- `class` / `alias.class` / `assoc.class` (when no real `class` property exists) compares `type(alias)` with entity
  names written into the HQL (`classPath()`, `compareClass()`); values are entity names or discriminator values
  (`hierarchyEntityNames()` + the persister's discriminator), an unknown value matches no row (Hibernate 5 behavior).
- Quantified subqueries (`sub{Eq,Gt,Ge,Lt,Le}{All,Some}`, `property...`; cborm has `EqAll` but no `EqSome`) reuse
  `valueVsSubquery()` / `compare()` with operators like `>= all`.
- SQL log: `logSQL( label = "Criteria", executable, format )` appends `{ type, sql }` and writes the ORM log;
  `startSqlLog( executable = false, format = false )` sets the flag and later defaults (true/true before it);
  `stopSqlLog()`, `canLogSql()` / `getSqlLoggerActive()`, `getSqlLog()` (a copy). Nothing auto-logs. `copy()` copies
  the log.
- `lock( mode, { timeout, skipLocked } )` stores `lock` / `lockTimeout` / `skipLocked` options. They apply only to
  `Compiled.lockable()` runs (row selects, not counts or aggregates); `HQLQuery.prepare` applies them and requires
  `transaction{}`, and `HQLQuery.inLockScope` lets the query pass Hibernate's transaction check (see the
  `bx-orm-transactions` skill).

## Tests

`src/test/java/ortus/boxlang/modules/orm/criteria/` (live, MySQL/MariaDB): Conditions, Joins, Shape, Terminals,
Subquery (incl. quantified), Restrictions, Developer (incl. SQL log), Bulk (updateAll, deleteAll, lock), Functions; `bifs/EntityLoadAsStructTest` covers `asStruct( includes )`. Shared helpers in `CriteriaTestSupport`.
