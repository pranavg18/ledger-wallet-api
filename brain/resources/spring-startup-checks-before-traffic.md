---
type: research
created: 2026-11-30
author: pranavg18
tags: [spring, spring-boot, startup, flyway, security]
requirements: [FR-4.6, NFR-SEC-3]
sources: [https://docs.spring.io/spring-framework/docs/7.0.10/javadoc-api/org/springframework/beans/factory/SmartInitializingSingleton.html, https://docs.spring.io/spring-framework/docs/7.0.10/javadoc-api/org/springframework/context/support/AbstractApplicationContext.html, https://docs.spring.io/spring-framework/docs/7.0.10/javadoc-api/org/springframework/context/SmartLifecycle.html, https://docs.spring.io/spring-boot/4.1/reference/features/spring-application.html, https://docs.spring.io/spring-boot/4.1/how-to/data-initialization.html]
---

# Running a startup check before a Spring Boot app takes requests

**TL;DR:** A context refresh first creates every eager singleton, then starts the lifecycle beans.
A `SmartInitializingSingleton` runs between the two: after Flyway's initializer has migrated, and
in our app before Tomcat opens its port. An exception there aborts the refresh, so the
application never serves a request. `ApplicationRunner` runs later, once the app has started, so
it's too late to be a gate.

## My takeaway

FR-4.6 says the service must refuse to start with the wrong `LEDGER_HMAC_KEY`. "Refuse to start"
has to mean that it never accepts a request, not that it crashes a moment after it began
listening. The question was where in Spring's startup a check can read the migrated database and
still stop the server from opening its port.

## Key ideas

- **The refresh, in order:**
  - `finishBeanFactoryInitialization` initializes all remaining singletons;
  - `finishRefresh` then invokes the `LifecycleProcessor`'s `onRefresh` and publishes
    `ContextRefreshedEvent`.

  If the refresh fails, the singletons created so far are destroyed.
- **`SmartInitializingSingleton.afterSingletonsInstantiated()`** is called at the end of the
  singleton pre-instantiation phase, when every regular singleton is guaranteed to exist. It isn't
  called for singletons created lazily later, nor for other scopes. The Javadoc presents it as an
  alternative to listening for `ContextRefreshedEvent`, and recommends `Lifecycle` for anything
  asynchronous.
- **`SmartLifecycle`** beans with auto-startup are started when the context is refreshed, lowest
  phase first.
- **Flyway at startup:** Spring Boot calls `Flyway.migrate()` while the context starts. Beans of
  types that depend on the database, including `JdbcClient`, `JdbcOperations` and
  `NamedParameterJdbcOperations`, are made to wait until Flyway has run.
- **Boot's later events:** `ApplicationStartedEvent` is sent after the refresh, before any
  `ApplicationRunner` or `CommandLineRunner`. `ApplicationReadyEvent` is sent after the runners.
  The readiness state switches to accepting traffic only at the very end.

## Details: what our own logs show

These pages don't name the exact refresh step at which Boot's embedded Tomcat starts listening.
Our test logs do (`./mvnw verify` on
[#128](https://github.com/pranavg18/ledger-wallet-api/pull/128)). Every context logs:
1. `Tomcat initialized with port 0`;
2. then our check's `LEDGER_HMAC_KEY matches the key this ledger was created with`;
3. then `Tomcat started on port …`.

The restart with a wrong key logs `Tomcat initialized`, then `Exception encountered during context
initialization - cancelling refresh attempt` and `Application run failed`, and never `Tomcat
started`. So the server is created before the singletons finish, but its port opens only in
`finishRefresh`, after our check.

## Implications for our project

- **FR-4.6:** `HmacKeyCheckConfiguration` registers the key check as a `SmartInitializingSingleton`
  bean (#128). By the time it runs, every singleton, Flyway's initializer included, has been
  created, so the schema is migrated. It runs before Tomcat listens. There is deliberately no
  property to turn it off.
- **Not a runner, not a ready-listener.** An `ApplicationRunner`, `CommandLineRunner` or
  `ApplicationReadyEvent` listener runs once the web server is already up, so a wrong key would be
  caught only after the port opened.
- **`InitializingBean` is per bean.** It runs as soon as that one bean is built. Aprajita's
  `SystemAccountInitializer` (#101) can use it safely because its `WalletRepository` is built on
  `JdbcClient`, which Boot makes wait for Flyway. The key check doesn't need to reason about that, because every singleton
  already exists when it runs.
- **Errors stay safe (NFR-SEC-3).** The refusal propagates out of `SpringApplication.run` as the
  verifier's own `IllegalStateException`, unwrapped, and its message names the setting but never
  the key. `HmacKeyCheckIT` asserts both by restarting the whole application.
- **Every test context runs it.** Each test context stores `hmac_key_check` for its key when it
  starts, and the row is append-only. That's why `HmacKeyCheckStartupRaceIT` races on its own row
  name instead.

## Related

- [[tamper-evident-logs-hash-chains]]: what the key protects, and why a wrong key must stop startup
- [[hmac-sha256-in-java-jca]]: the HMAC the key check stores
- [[flyway-migrations-append-only-triggers]]: the migration that has to run first
- [[spring-transaction-management]]: why the check runs outside any transaction
- [[ledger-domain]]
