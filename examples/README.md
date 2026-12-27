# Examples

Three projects you can run and copy from. They are built and tested together with the library, so they
match the code on this branch. All of them use H2 and need no database server.

| Project | Shows | Run it |
|---|---|---|
| [`standalone-demo`](standalone-demo) | One small program per topic, see below | `./gradlew :standalone-demo:run` |
| [`spigot-plugin-demo`](spigot-plugin-demo) | Paper plugin with balances and warps: config file, async commands, safe transfers | `./gradlew :spigot-plugin-demo:shadowJar` |
| [`spring-boot-demo`](spring-boot-demo) | Spring Boot starter with a Flyway migration, a service and a repository test | `./gradlew :spring-boot-demo:run` |

Run the commands from the repository root.

## Standalone programs

Pick one with `-Pexample`, for example `./gradlew :standalone-demo:run -Pexample=queries.QueryExample`.

| `-Pexample` | Topic |
|---|---|
| `quickstart.QuickStart` | Connect, create, read, update, delete, async calls |
| `queries.QueryExample` | Filters, specifications, paging, `getPageAfter`, `listAs`, fetch joins |
| `queries.TransactionExample` | Several steps in one transaction, lazy loading, concurrent updates |
| `cache.CacheExample` | Lookups from memory by ID or a second key |
| `tenancy.TenancyExample` | Separate data per tenant in one table |
| `audit.AuditExample` | Change history and restoring an old state |

## Plugin jar

`shadowJar` writes `examples/spigot-plugin-demo/build/libs/DemoPlugin-<version>.jar`. JEHibernate only finds
entities and repositories in the jar it is part of, so bundle it into your plugin as the demo does. Add the
driver of the database you use; the demo contains H2.

## Using an example in your own project

Replace the `project(":...")` dependencies with the published ones:

```kotlin
implementation("de.jexcellence.hibernate:jehibernate-core:4.3.0")          // standalone
implementation("de.jexcellence.hibernate:jehibernate-plugin:4.3.0")        // Paper plugin
implementation("de.jexcellence.hibernate:jehibernate-spring-boot:4.3.0")   // Spring Boot
testImplementation("de.jexcellence.hibernate:jehibernate-testing:4.3.0")   // @JEHibernateTest
```
