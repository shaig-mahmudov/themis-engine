# Development and Testing Guide

**Last Updated:** 2026-12-13

This guide explains the codebase organization, automated ArchUnit boundary checks, Flyway database migrations, local and CI test execution, and Testcontainers scaffolding.

---

## 1. Repository Layout & Layering

Themis Engine follows **Hexagonal Architecture (Ports and Adapters)** with an explicit Application layer:

```text
API ──▶ Application ──▶ Domain ◀── Infrastructure
```

```text
src/main/java/
├── com/themis/engine/
│   ├── ThemisEngineApplication.java          # Spring Boot entry point, @EnableCaching, @EnableRetry, RandomGenerator bean
│   ├── api/                                  # REST Controllers, Request/Response DTOs, ApiMappers, IfMatchHeaderParser, GlobalExceptionHandler
│   │   ├── character/
│   │   ├── combat/
│   │   ├── common/
│   │   ├── encounter/
│   │   └── event/
│   ├── application/                          # @Transactional @Retryable *CommandService, read-only *QueryService, command records
│   │   ├── character/
│   │   ├── combat/
│   │   ├── encounter/
│   │   └── event/
│   ├── domain/                               # Pure Java 21 aggregates/components, RuleEngine, ModifierStack, value objects, *Store ports
│   │   └── event/
│   └── infrastructure/                       # JPA entities/repositories, Postgres adapters, Redis serializers/config, security, OpenAPI, DomainConfiguration
│       ├── config/
│       ├── event/
│       └── security/
└── db/migration/
    └── V6__MigrateModifierSources.java       # Java-based Flyway data migration
src/main/resources/
├── application.yaml                          # Production configuration (no secret fallbacks)
├── logback-spring.xml                        # Structured JSON (prod) and console (!prod) logging
└── db/migration/                             # Forward-only SQL migrations (V1–V5, V7–V10)
```

---

## 2. ArchUnit Guardrails (28 Automated Rules)

[`ArchitectureTest.java`](../src/test/java/com/themis/engine/architecture/ArchitectureTest.java) runs as part of the standard test suite (`mvn test`) and enforces **28 rules**:

| Category | Count | Enforced Invariants |
| --- | ---: | --- |
| **Domain boundary** | 5 | Domain depends only on `java..` and `com.themis.engine.domain..`; no `@Service`; no dependencies on `api`, `application`, or `infrastructure`. |
| **Application boundary** | 11 | No dependencies on `api` or `infrastructure`; all classes in `..application..command..` must be Java `record`s and API-free; `@Service` classes in `application` must be named `*CommandService` (with class-level `@Transactional(readOnly = false)`) or `*QueryService` (with class-level `@Transactional(readOnly = true)`); command and query services cannot depend on each other. |
| **API boundary** | 5 | API cannot depend on `infrastructure`; `*Controller` classes reside in `api` with `@RestController` and cannot inject `*Store` ports; `*ApiMapper` classes reside in `api` with `@Component`; `..api..request..` and `..api..response..` DTOs must not expose non-enum domain types. |
| **Ports & Infrastructure** | 6 | `*Store` interfaces live in `domain`; `@Entity`, Spring Data `Repository`, `*RepositoryAdapter`, and `@Configuration` live in `infrastructure`; `@Service` is permitted only in `application`. |
| **Cycle protection** | 1 | Top-level package slices under `com.themis.engine.(*)..` must be free of dependency cycles. |

---

## 3. Database Schema & Flyway Migrations

Hibernate runs with `spring.jpa.hibernate.ddl-auto: validate` in both main and test configurations, verifying at startup that JPA entity mappings match the Flyway-managed schema.

| Migration | Type | Description |
| --- | --- | --- |
| [`V1__init_schema.sql`](../src/main/resources/db/migration/V1__init_schema.sql) | SQL | Initial `characters`, `character_equipped_items`, and `character_active_conditions` tables |
| [`V2__add_weapons.sql`](../src/main/resources/db/migration/V2__add_weapons.sql) | SQL | Adds `character_equipped_weapons` table |
| [`V3__add_weapon_type.sql`](../src/main/resources/db/migration/V3__add_weapon_type.sql) | SQL | Adds `type` column (default `'MELEE'`) to `character_equipped_weapons` |
| [`V4__add_turn_state_and_conditions.sql`](../src/main/resources/db/migration/V4__add_turn_state_and_conditions.sql) | SQL | Adds `standard_used`, `move_used`, `swift_used` to `characters` and `duration_rounds`, `stacking_group` to `character_active_conditions` |
| [`V5__create_encounter_tables.sql`](../src/main/resources/db/migration/V5__create_encounter_tables.sql) | SQL | Adds `encounters` and `encounter_participants` (with `sort_order`) |
| [`V6__MigrateModifierSources.java`](../src/main/java/db/migration/V6__MigrateModifierSources.java) | Java | Migrates legacy string modifier sources in `modifiers_json` to structured `ModifierSource` JSON objects |
| [`V7__add_armor.sql`](../src/main/resources/db/migration/V7__add_armor.sql) | SQL | Adds `character_equipped_armors` table with `max_dexterity_bonus` |
| [`V8__add_optimistic_lock_versions.sql`](../src/main/resources/db/migration/V8__add_optimistic_lock_versions.sql) | SQL | Adds `version BIGINT NOT NULL DEFAULT 0` to `characters` and `encounters` |
| [`V9__add_encounter_lookup_indexes.sql`](../src/main/resources/db/migration/V9__add_encounter_lookup_indexes.sql) | SQL | Adds lookup indexes on `encounter_participants(combatant_id, combatant_type)` and `encounters(status)` |
| [`V10__create_domain_audit_events.sql`](../src/main/resources/db/migration/V10__create_domain_audit_events.sql) | SQL | Adds append-only `domain_audit_events` table and `(encounter_id, occurred_at)`, `(character_id, occurred_at)`, `(target_character_id, occurred_at)` indexes |

**Adding migrations:** Always add forward-only `V<N>__description.sql` scripts under `src/main/resources/db/migration/` (or Java `BaseJavaMigration` classes in `db.migration`). Keep SQL compatible with both PostgreSQL 15 and H2 `MODE=PostgreSQL` used by default local tests.

---

## 4. Test Suite & Execution

### Overview of Test Infrastructure
- **Shared Spring Context ([`IntegrationTest.java`](../src/test/java/com/themis/engine/IntegrationTest.java)):** Integration test classes use `@IntegrationTest` (`@SpringBootTest` + `@AutoConfigureMockMvc`) so tests share one cached Spring `ApplicationContext`.
- **Database Reset ([`FlywayDatabaseResetExtension.java`](../src/test/java/com/themis/engine/FlywayDatabaseResetExtension.java)):** Non-transactional integration tests annotated with `@IntegrationTest.ResetDatabase` run `Flyway.clean()` + `Flyway.migrate()` before each test method.
- **Java 21 Agent Configuration ([`pom.xml`](../pom.xml)):** `maven-dependency-plugin` resolves `byte-buddy-agent` during `initialize` and passes `-javaagent:${net.bytebuddy:byte-buddy-agent:jar}` to `maven-surefire-plugin` for Mockito on Java 21.
- **Test Inventory:** `42` test Java files (`36` JUnit test classes) totaling `250` tests across unit, MockMvc, domain decomposition/explainability, application service, Flyway/JPA, optimistic locking/retry, security/rate-limit, scoped API-key auth, HTTP idempotency backend/filter, `AFTER_COMMIT` domain events & SSE streaming, observability, cache serialization/eviction, live Redis integration, and ArchUnit rules.

### Running the Default Local Suite (H2 PostgreSQL Mode)

Uses [`src/test/resources/application.yaml`](../src/test/resources/application.yaml) (`H2` in `MODE=PostgreSQL`, `simple` cache, `memory` rate limit, Redis health check disabled):

```bash
./mvnw -B test
```

```powershell
.\mvnw.cmd -B test
```

In this default mode:
- `246` tests execute and pass (`28` ArchUnit rules + unit + MockMvc + JPA/Flyway + retry + observability + rate-limit + scoped auth + idempotency + committed events/SSE tests).
- `4` tests are environment-guarded and skipped locally:
  - `3` tests in [`RedisIntegrationTest.java`](../src/test/java/com/themis/engine/infrastructure/RedisIntegrationTest.java) (guarded by `@EnabledIfEnvironmentVariable(named = "SPRING_CACHE_TYPE", matches = "redis")`).
  - `1` test in [`ThemisEngineApplicationTests.java`](../src/test/java/com/themis/engine/ThemisEngineApplicationTests.java) (`@Disabled("Requires Docker environment for Testcontainers")`).

### Opt-In Local Testcontainers Suite (Docker PostgreSQL 15 + Redis 7)

Activates [`TestcontainersProfileConfiguration.java`](../src/test/java/com/themis/engine/TestcontainersProfileConfiguration.java) and [`application-testcontainers.yaml`](../src/test/resources/application-testcontainers.yaml) when Docker is running:

```bash
./mvnw -B test -Ptestcontainers
```

```powershell
.\mvnw.cmd -B test -Ptestcontainers
```

### Running the Live PostgreSQL 15 + Redis 7 Suite

Start PostgreSQL 15 (`themis_db`) and Redis 7 (for example via Docker or local services), then run `RedisIntegrationTest`:

```bash
SPRING_DATASOURCE_URL=jdbc:postgresql://localhost:5432/themis_db \
SPRING_DATASOURCE_USERNAME=postgres \
SPRING_DATASOURCE_PASSWORD=test-password \
SPRING_DATASOURCE_DRIVER_CLASS_NAME=org.postgresql.Driver \
SPRING_CACHE_TYPE=redis \
THEMIS_RATE_LIMIT_STORE=redis \
MANAGEMENT_HEALTH_REDIS_ENABLED=true \
THEMIS_API_KEY=default-dev-key \
THEMIS_CORS_ALLOWED_ORIGINS=http://localhost:3000 \
THEMIS_TRUST_FORWARDED_HEADERS=true \
./mvnw -B test -Dtest=RedisIntegrationTest
```

### Testcontainers Scaffolding
[`TestcontainersConfiguration.java`](../src/test/java/com/themis/engine/TestcontainersConfiguration.java) defines reusable singleton `postgres:15-alpine` and `redis:7-alpine` containers wired via Spring Boot `@ServiceConnection` (and verified by [`TestcontainersConfigurationTest.java`](../src/test/java/com/themis/engine/TestcontainersConfigurationTest.java)).

---

## 5. CI Pipeline ([`.github/workflows/build.yml`](../.github/workflows/build.yml))

On every push or pull request to `main`, GitHub Actions runs on `ubuntu-latest` with Temurin JDK 21 and live `postgres:15-alpine` + `redis:7-alpine` service containers:

1. **Verifies containers** with `pg_isready` and `redis-cli ping`.
2. **Full test run against PostgreSQL 15:** `./mvnw -B clean test` with `SPRING_DATASOURCE_DRIVER_CLASS_NAME=org.postgresql.Driver`, `SPRING_CACHE_TYPE=simple`, `THEMIS_RATE_LIMIT_STORE=memory`, and `THEMIS_IDEMPOTENCY_STORE=memory`.
3. **Live Redis + PostgreSQL integration run:** `./mvnw -B test -Dtest=RedisIntegrationTest` with `SPRING_CACHE_TYPE=redis`, `THEMIS_RATE_LIMIT_STORE=redis`, `THEMIS_IDEMPOTENCY_STORE=redis`, and `MANAGEMENT_HEALTH_REDIS_ENABLED=true`.
4. **Uploads Surefire reports** (`target/surefire-reports/`) as workflow artifacts on failure.
