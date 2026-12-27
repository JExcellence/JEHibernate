# JEHibernate — API Reference

Detailed reference for repository operations, the query builder, caching, transactions,
dependency injection, and platform integration. For installation and a quick start, see the
[README](../README.md).

## Table of Contents

- [Repository Operations](#repository-operations)
  - [CRUD](#crud)
  - [Batch Operations](#batch-operations)
  - [Async Operations](#async-operations)
- [Session-Scoped Operations](#session-scoped-operations)
- [Query Builder](#query-builder)
  - [Filtering](#filtering)
  - [OR Conditions](#or-conditions)
  - [Sorting](#sorting)
  - [Pagination](#pagination)
  - [Projections](#projections)
  - [Fetch Joins](#fetch-joins)
  - [Streaming](#streaming)
- [Specifications](#specifications)
- [Caching](#caching)
- [Transaction Management](#transaction-management)
- [Dependency Injection](#dependency-injection)
- [Bukkit / Paper Integration](#bukkit--paper-integration)
- [Spring Boot Integration](#spring-boot-integration)
- [Logging](#logging)
- [Troubleshooting](#troubleshooting)
- [Architecture](#architecture)

---

## Repository Operations

### CRUD

```java
// Create
var player = repo.create(new PlayerData(uuid, "alice"));

// Read
Optional<PlayerData> found = repo.findById(uuid);
PlayerData player = repo.findByIdOrThrow(uuid);
PlayerData player = repo.findByIdOrCreate(uuid, () -> new PlayerData(uuid, "alice"));
List<PlayerData> all = repo.findAll();

// Save (creates if new, updates if existing)
repo.save(player);

// Update
player.setBalance(1000);
repo.update(player);

// Delete
repo.delete(uuid);
repo.deleteEntity(player);

// Read the current row again; returns a new instance, the argument is not changed
repo.refresh(player);

// Existence + Count
boolean exists = repo.exists(uuid);
long count = repo.count();
```

### Batch Operations

```java
repo.createAll(List.of(player1, player2, player3));
repo.saveAll(playerList);      // batch create + update in one call
repo.updateAll(playerList);
repo.deleteAll(List.of(uuid1, uuid2, uuid3));
repo.findAllById(List.of(uuid1, uuid2));   // in the order of the IDs, missing ones skipped
```

Each call is one transaction. ID lists of any length work; they are split to stay below the
database's parameter limit. `deleteAll` deletes directly in SQL, without cascades or lifecycle
callbacks.

### Async Operations

Every method has an async variant returning `CompletableFuture`. On Java 21+ these run on virtual threads; on Java 17 they use a cached thread pool.

```java
repo.createAsync(player).thenAccept(p -> log("Created: " + p.getId()));
repo.findByIdAsync(uuid).thenAccept(opt -> opt.ifPresent(this::greet));
repo.saveAllAsync(players).join();
```

`jeHibernate.close()` waits up to 10 seconds for operations that are still running. This only applies to
JEHibernate's own executor, not to one you passed in with `executor(...)`.

---

## Session-Scoped Operations

Without session scoping, each repository call opens and closes its own `EntityManager`. Entities are immediately detached, and lazy-loaded collections throw `LazyInitializationException`.

`withSession` keeps the EntityManager open for the entire callback:

```java
// Transactional -- lazy loading works, changes are committed
repo.withSession(session -> {
    PlayerData player = session.find(PlayerData.class, uuid).orElseThrow();
    player.getInventory().size();  // lazy collection -- works!

    player.setBalance(500);
    session.merge(player);
    return player;
});

// Read-only -- no transaction, changes to entities are not saved
repo.withReadOnly(session -> {
    PlayerData player = session.find(PlayerData.class, uuid).orElseThrow();
    return new ArrayList<>(player.getFriends());
});

// Repository-agnostic (via JEHibernate entry point)
jeHibernate.withSession(session -> {
    var player = session.find(PlayerData.class, uuid).orElseThrow();
    var warps = session.query(Warp.class).and("owner", uuid).list();
    return warps;
});
```

Queries created with `session.query(...)` return managed entities and leave the session open. Their
`*Async` methods throw `IllegalStateException`, because a session belongs to one thread.

---

## Query Builder

Build queries from field names, without SQL or JPQL. Dotted paths such as `"guild.name"` work everywhere.

### Filtering

```java
var results = repo.query()
    .and("active", true)                        // equality
    .like("username", "%alice%")                 // LIKE
    .greaterThan("balance", 100)                 // comparisons
    .lessThanOrEqual("level", 50)
    .between("createdAt", startDate, endDate)    // range
    .in("rank", List.of("VIP", "ADMIN"))         // IN clause
    .isNotNull("lastLogin")                      // null checks
    .notEqual("status", "BANNED")
    .list();
```

`.and("guild", null)` finds rows where the column is `NULL`, `.notEqual("guild", null)` the others.

### OR Conditions

```java
var results = repo.query()
    .and("active", true)
    .or("rank", "ADMIN")
    .or("rank", "MODERATOR")
    .list();
// WHERE active = true AND (rank = 'ADMIN' OR rank = 'MODERATOR')
```

### Sorting

Multiple sort fields are supported. Calls accumulate.

```java
var results = repo.query()
    .orderByDesc("balance")
    .orderBy("username")
    .list();
```

### Pagination

```java
// Simple
List<PlayerData> page1 = repo.findAll(0, 20);

// With total count
PageResult<PlayerData> page = repo.query()
    .and("active", true)
    .orderByDesc("balance")
    .getPage(0, 20);

page.content();        // List<PlayerData>
page.totalElements();  // total matching count
page.totalPages();     // total pages
page.hasNext();        // more pages?
page.hasPrevious();
page.isFirst();
page.isLast();
```

`getPage` skips the count query when the page itself shows how many rows there are, for example on the
last page. The ID is always added to the sort order; otherwise rows with equal sort values could show up
on two pages or on none.

For large tables, or to process every row, continue from the last row instead of using page numbers:

```java
Keyset position = null;
do {
    KeysetPage<PlayerData> page = repo.query()
        .and("active", true)
        .orderByDesc("balance")
        .getPageAfter(position, 500);
    page.content().forEach(this::process);
    position = page.next();          // null after the last page
} while (position != null);
```

With an index on the filter and sort columns, every page takes about the same time. Things to know:

- There is no total count and no way to jump to page N.
- The position only fits a query with the same `orderBy` calls.
- Rows with `NULL` in a sort column are left out.
- The entity needs a single-column ID.

### Projections

Read a few columns into a record or DTO. The fields are passed to the constructor in the given order.

```java
record Wealth(UUID id, String username, long balance) {}

List<Wealth> top = repo.query()
    .orderByDesc("balance").limit(10)
    .listAs(Wealth.class, "id", "username", "balance");

List<String> names = repo.query().listValues("username", String.class);
```

### Fetch Joins

Prevent N+1 queries by loading associations in the same SQL query:

```java
var results = repo.query()
    .fetch("inventory")             // INNER JOIN FETCH: only players that have one
    .fetchLeft("guild")             // LEFT JOIN FETCH: guild may be missing
    .fetchLeft("guild.members")     // nested
    .and("active", true)
    .list();
```

### Streaming

Read rows in chunks of 500 instead of all at once:

```java
// MUST use try-with-resources
try (var stream = repo.query().and("active", true).stream()) {
    stream.filter(p -> p.getBalance() > 10_000)
          .forEach(this::processRichPlayer);
}
```

The stream holds a database connection until it is closed. Some drivers still buffer the whole result:
MySQL unless the JDBC URL contains `useCursorFetch=true`, and PostgreSQL if you supplied a `DataSource`
with autocommit on (Spring Boot's default). If processing a row is slow, use `getPageAfter`.

### Async Queries

```java
repo.query().and("active", true).listAsync()
    .thenAccept(players -> log("Found " + players.size()));

repo.query().getPageAsync(0, 20)
    .thenAccept(page -> log("Total: " + page.totalElements()));
```

---

## Specifications

Reusable, composable query predicates:

```java
Specification<PlayerData> richActive = Specifications.<PlayerData>equalTo("active", true)
    .and(Specifications.greaterThan("balance", 10_000));

List<PlayerData> players = repo.findAll(richActive);
long count = repo.count(richActive);
boolean any = repo.existsBy(richActive);
Optional<PlayerData> one = repo.findOne(richActive);
```

Supports: `equalTo`, `notEqualTo`, `like`, `in`, `isNull`, `isNotNull`, `greaterThan`, `lessThan`, `greaterThanOrEqual`, `lessThanOrEqual`, `between`. Nested properties work with dot notation: `"user.address.city"`.

---

## Caching

Extend `AbstractCachedRepository` to keep entities in memory (Caffeine) and look them up by ID or by a
second unique key, for example a player name.

### How It Works

- **Reads** look in the cache first and load missing entities from the database. If several threads miss
  the same entity at once, only one query runs.
- **Writes** through the repository go to the database first, then update the cache. If a write fails, the
  entity is removed from the cache, so the next read gets the current row.
- **Key changes** take effect immediately: after a rename, the old name no longer finds the entity.
- **Expiry** varies per entry (10% by default), so entries loaded together do not all expire together.
- **Background refresh** is optional. With `refreshAfterWrite`, an entry older than that is still returned,
  while a fresh copy is loaded in the background.
- **Multi-tenancy:** each tenant has its own entries.

### Basic Setup

```java
public class PlayerRepository extends AbstractCachedRepository<PlayerData, UUID, String> {
    public PlayerRepository(ExecutorService ex, EntityManagerFactory emf, Class<PlayerData> cls) {
        super(ex, emf, cls,
            PlayerData::getUsername,   // cache key extractor
            CacheConfig.builder()
                .expiration(Duration.ofMinutes(30))
                .maxSize(5000)
                .expireAfterAccess(true)
                .build());
    }
}
```

### With Background Refresh

For high-traffic lookups where slight staleness is acceptable (player profiles, leaderboards):

```java
CacheConfig.builder()
    .expiration(Duration.ofMinutes(30))
    .refreshAfterWrite(Duration.ofMinutes(25))  // after 25 min, return the old copy and reload
    .maxSize(5000)
    .jitterPercent(10)  // expire after 27 to 33 minutes
    .build()
```

### Cache Operations

```java
// Lookups
repo.findByKey("alice");                                             // memory only
repo.findByKey("username", "alice");                                 // DB fallback
repo.getOrCreate("username", "alice", k -> new PlayerData(uuid, k)); // get or create

// Eviction
repo.evict(player);
repo.evictById(uuid);
repo.evictByKey("alice");
repo.evictAll();

// Preloading (warm cache on startup)
repo.preloadAsync();       // load all (small tables)
repo.preloadAsync(1000);   // load first 1000 (large tables)

// Monitoring
repo.logCacheStats();      // logs hit rate, misses, evictions, size
CacheStats stats = repo.getKeyCacheStats();
long size = repo.getIdCacheSize();   // cached entities
```

### What the Cache Does Not See

Changes made by another server, by plain SQL, or inside `withSession` do not reach the cache. They become
visible when the entry expires (30 minutes by default) or when you evict it. For data that several servers
write, such as balances, use a short expiry or no cache.

Cached entities are shared between callers. If you change one, save it.

---

## Transaction Management

### TransactionTemplate

```java
TransactionTemplate tx = jeHibernate.transactionTemplate();

// Transactional
PlayerData player = tx.execute(em -> {
    var p = em.find(PlayerData.class, uuid);
    p.setBalance(p.getBalance() + 100);
    return em.merge(p);
});

// Read-only (no transaction overhead)
List<PlayerData> top = tx.executeReadOnly(em ->
    em.createQuery("SELECT p FROM PlayerData p ORDER BY p.balance DESC", PlayerData.class)
      .setMaxResults(10)
      .getResultList());
```

### Optimistic Lock Retry

Runs the operation again when another transaction changed the same row. The wait doubles with every retry and is slightly randomised:

```java
// Default: 3 retries, 100ms backoff
OptimisticLockRetry.execute(() -> {
    var p = repo.findByIdOrThrow(uuid);
    p.setBalance(p.getBalance() + amount);
    return repo.save(p);
});

// Custom: 5 retries, 200ms backoff, also retry deadlocks
OptimisticLockRetry.execute(
    () -> transferBalance(from, to, amount),
    5, Duration.ofMillis(200), true
);

// Void
OptimisticLockRetry.executeVoid(() -> {
    var p = repo.findByIdOrThrow(uuid);
    p.setBalance(p.getBalance() + amount);
    repo.save(p);
});
```

"3 retries" means up to four attempts in total. Load the entity inside the operation, as shown, so that each attempt starts from the current row.

Recognises `OptimisticLockException`, `StaleObjectStateException`, `StaleStateException`, and optionally `LockAcquisitionException` (deadlocks) anywhere in the cause chain.

---

## Dependency Injection

```java
public class EconomyService {
    @Inject private PlayerRepository playerRepo;
    @Inject private WarpRepository warpRepo;

    public void transfer(UUID from, UUID to, long amount) { ... }
}

// Create with auto-injection
var service = jeHibernate.repositories().createWithInjection(EconomyService.class);

// Or inject into existing instance
var service = new EconomyService();
jeHibernate.repositories().injectInto(service);
```

---

## Bukkit / Paper Integration

### Recommended Setup (Properties File)

```
your-plugin/
  src/main/resources/
    plugin.yml
    database/
      hibernate.properties
    simplelogger.properties
```

```java
public class MyPlugin extends JavaPlugin {
    private JEHibernate jeHibernate;

    @Override
    public void onEnable() {
        saveResource("database/hibernate.properties", false);

        jeHibernate = JEHibernate.builder()
            .configuration(config -> config.fromProperties(
                PropertyLoader.load(getDataFolder(), "database", "hibernate.properties")))
            .scanPackages("com.example.myplugin")
            .build();

        var playerRepo = jeHibernate.repositories().get(PlayerRepository.class);
        playerRepo.preloadAsync();
    }

    @Override
    public void onDisable() {
        jeHibernate.close();
    }
}
```

### Main Thread Safety

Never block the Bukkit main thread with database calls. Use async methods:

```java
playerRepo.findByIdAsync(uuid).thenAccept(opt ->
    opt.ifPresent(player ->
        Bukkit.getScheduler().runTask(plugin, () ->
            player.sendMessage("Balance: " + player.getBalance())
        )
    )
);
```

### Builder API (Alternative)

```java
jeHibernate = JEHibernate.builder()
    .configuration(config -> config
        .database(DatabaseType.MYSQL)
        .url("jdbc:mysql://localhost:3306/minecraft")
        .credentials("mc", "secret")
        .ddlAuto("update")
        .connectionPool(2, 10))
    .scanPackages("com.example.myplugin")
    .build();
```

---

## Spring Boot Integration

The `jehibernate-spring-boot` starter auto-configures a `JEHibernate` bean from your application
`DataSource`. See the [README's Spring Boot quickstart](../README.md#spring-boot-starter) for the
zero-boilerplate path. To configure it programmatically instead:

```java
@Configuration
public class JEHibernateConfig {

    @Bean
    public JEHibernate jeHibernate() {
        return JEHibernate.builder()
            .configuration(config -> config
                .database(DatabaseType.POSTGRESQL)
                .url("jdbc:postgresql://localhost:5432/mydb")
                .credentials("user", "pass")
                .ddlAuto("validate")
                .connectionPool(5, 20))
            .scanPackages("com.example")
            .build();
    }

    @Bean
    public PlayerRepository playerRepository(JEHibernate jeh) {
        return jeh.repositories().get(PlayerRepository.class);
    }
}
```

Spring calls `close()` on the `JEHibernate` bean at shutdown.

Or load from a properties file:

```java
@Bean
public JEHibernate jeHibernate() {
    return JEHibernate.fromProperties("config/hibernate.properties");
}
```

---

## Logging

JEHibernate uses SLF4J. You need an implementation on your classpath.

### Bukkit / Paper (slf4j-simple)

```kotlin
implementation("org.slf4j:slf4j-simple:2.0.16")
```

Create `simplelogger.properties` in `src/main/resources/`:

```properties
org.slf4j.simpleLogger.defaultLogLevel=info
org.slf4j.simpleLogger.log.de.jexcellence.jehibernate=info
org.slf4j.simpleLogger.log.org.hibernate.SQL=warn
org.slf4j.simpleLogger.log.org.hibernate.orm.jdbc.bind=warn
org.slf4j.simpleLogger.showDateTime=true
org.slf4j.simpleLogger.dateTimeFormat=yyyy-MM-dd HH:mm:ss
org.slf4j.simpleLogger.showThreadName=true
org.slf4j.simpleLogger.showShortLogName=true
```

### Spring Boot (Logback, already included)

```xml
<logger name="de.jexcellence.jehibernate" level="INFO"/>
<logger name="org.hibernate.SQL" level="WARN"/>
```

### Slow Query Detection

Queries and repository transactions that take longer than 500 ms are logged at WARN level.

```java
QueryLogger.setSlowQueryThreshold(1000); // customize to 1 second
```

---

## Troubleshooting

### LazyInitializationException

Happens when accessing a lazy collection after the EntityManager is closed.

```java
// WRONG
var player = repo.findByIdOrThrow(uuid);
player.getInventory().size();  // LazyInitializationException

// FIX 1: session scope
repo.withSession(session -> {
    var p = session.find(PlayerData.class, uuid).orElseThrow();
    return p.getInventory().size();  // works
});

// FIX 2: fetch join
repo.query().fetch("inventory").and("id", uuid).first();
```

### OptimisticLockException

Two threads updated the same entity. Wrap in retry:

```java
OptimisticLockRetry.execute(() -> {
    var p = repo.findByIdOrThrow(uuid);
    p.setBalance(p.getBalance() + amount);
    return repo.save(p);
});
```

### Slow Queries

JEHibernate logs queries over 500 ms at WARN level (see [Slow Query Detection](#slow-query-detection)). Enable Hibernate SQL logging to see the generated SQL:

```properties
hibernate.show_sql=true
hibernate.format_sql=true
```

Common causes and fixes:

- Missing index on the filter or sort column.
- A high page number with `getPage` or `offset`: use `getPageAfter`.
- Loading whole entities to show two fields: use `listAs`.
- One query per element when looping over a lazy association: use `fetchLeft`.

### Database Not Found / Connection Refused

Check that your database driver is on the classpath and the URL, credentials, and port are correct. For H2 file mode, ensure the plugin data directory exists.

---

## Architecture

```
Repository Hierarchy (Sealed Interfaces)

Repository<T, ID>                   findById, findAll, save, delete, count
    |
CrudRepository<T, ID>              create, update, batch ops, pagination
    |
AsyncRepository<T, ID>             CompletableFuture variants of everything
    |
QueryableRepository<T, ID>         query(), findOne/findAll/count with Spec
    |
AbstractCrudRepository<T, ID>      Full implementation + session scoping
    |
AbstractCachedRepository<T, ID, K> Entity cache, lookup by ID or key
```

```
Package Structure

de.jexcellence.jehibernate
  config/         ConfigurationBuilder, DatabaseConfig, DatabaseType, PropertyLoader
  core/           JEHibernate (main entry point)
  entity/base/    BaseEntity, LongIdEntity, UuidEntity, StringIdEntity, Identifiable
  converter/      UuidConverter, InstantConverter
  exception/      TransactionException, EntityNotFoundException, ValidationException, ...
  logging/        QueryLogger
  naming/         SnakeCaseStrategy (camelCase -> snake_case)
  repository/
    base/         Repository hierarchy + AbstractCrudRepository + AbstractCachedRepository
    query/        QueryBuilder, PageResult, KeysetPage, Keyset, Specification, Specifications
    injection/    @Inject, InjectionProcessor
    manager/      RepositoryFactory, RepositoryRegistry
  scanner/        EntityScanner, RepositoryScanner
  session/        SessionContext
  transaction/    TransactionTemplate, OptimisticLockRetry
```
