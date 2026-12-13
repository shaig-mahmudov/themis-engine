# Configuration, Deployment, and Operations

**Last Updated:** 2026-12-13

This guide covers runtime configuration, Docker packaging, security and rate limiting, Redis snapshot caching, structured logging, and Micrometer Prometheus observability.

---

## 1. Environment Variables & Application Properties

Production defaults live in [`src/main/resources/application.yaml`](../src/main/resources/application.yaml). Local test defaults live in [`src/test/resources/application.yaml`](../src/test/resources/application.yaml).

### Mandatory Variables (No Fallback in `application.yaml`)

| Environment Variable | Property | Validation / Notes |
| --- | --- | --- |
| `SPRING_DATASOURCE_PASSWORD` | `spring.datasource.password` | Required for PostgreSQL connection. |
| `THEMIS_API_KEY` | `themis.api-key` | Optional when `THEMIS_API_KEYS` is configured; grants full `READ,WRITE,METRICS` scopes (`keyId = "default"`). `ApiKeyRegistry` throws `IllegalStateException` on startup if both `THEMIS_API_KEY` and `THEMIS_API_KEYS` are blank. |
| `THEMIS_API_KEYS` | `themis.api-keys` | Optional semicolon-separated scoped keys `<keyId>:<secretOrSha256>:<scopes>` supporting `READ`, `WRITE`, `METRICS`, pre-hashed `sha256:<64-hex>` digests, and zero-downtime key rotation. |
| `THEMIS_CORS_ALLOWED_ORIGINS` | `themis.cors.allowed-origins` | Comma-separated origins; `SecurityConfiguration` refuses to start if empty or containing `*`. |

### Optional Variables & Defaults

| Environment Variable | Property | Main Default | Test Default | Purpose |
| --- | --- | --- | --- | --- |
| `SPRING_DATASOURCE_URL` | `spring.datasource.url` | `jdbc:postgresql://localhost:5432/themis_db` | `jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1;MODE=PostgreSQL` | JDBC connection URL |
| `SPRING_DATASOURCE_USERNAME` | `spring.datasource.username` | `postgres` | `sa` | Database username |
| `SPRING_DATASOURCE_DRIVER_CLASS_NAME` | `spring.datasource.driver-class-name` | `org.postgresql.Driver` (fixed in main `application.yaml`) | `org.h2.Driver` | JDBC driver (configurable in test profile) |
| `SPRING_JPA_SHOW_SQL` | `spring.jpa.show-sql` | `false` | `false` | Log Hibernate SQL statements |
| `SPRING_CACHE_TYPE` | `spring.cache.type` | `redis` | `simple` | Spring Cache backend (`redis` or `simple`) |
| `SPRING_DATA_REDIS_HOST` | `spring.data.redis.host` | `localhost` (Spring Boot default) | `localhost` | Redis hostname |
| `SPRING_DATA_REDIS_PORT` | `spring.data.redis.port` | `6379` (Spring Boot default) | `6379` | Redis port |
| `THEMIS_RATE_LIMIT_STORE` | `themis.rate-limit.store` | `redis` | `memory` | Must be `redis` or `memory` |
| `THEMIS_TRUST_FORWARDED_HEADERS` | `themis.rate-limit.trust-forwarded-headers` | `false` | `true` | Enable `X-Forwarded-For` parsing for rate limiting |
| `THEMIS_RATE_LIMIT_TRUSTED_PROXY_HOPS` | `themis.rate-limit.trusted-proxy-hops` | `1` | `1` | Right-hand trusted proxy hop count (`>= 1`) |
| `THEMIS_RATE_LIMIT_MAX_CLIENTS` | `themis.rate-limit.max-clients` | `10000` | `256` | Max client entries retained by in-memory fallback limiter |
| `THEMIS_RATE_LIMIT_CAPACITY` | `themis.rate-limit.capacity` | `100` | `100` | Maximum requests allowed per rate-limit window per client IP |
| `THEMIS_RATE_LIMIT_REFILL_PERIOD` | `themis.rate-limit.refill-period` | `1m` | `1m` | Duration of the rate-limit window (Spring `Duration` syntax) |
| `THEMIS_IDEMPOTENCY_STORE` | `themis.idempotency.store` | `redis` | `memory` | Idempotency store backend (`redis` or `memory`) |
| `THEMIS_IDEMPOTENCY_TTL` | `themis.idempotency.ttl` | `1h` | `1h` | Retention TTL for completed `Idempotency-Key` responses |
| `THEMIS_IDEMPOTENCY_IN_PROGRESS_TTL` | `themis.idempotency.in-progress-ttl` | `30s` | `30s` | Lock TTL for in-flight `Idempotency-Key` requests |
| `THEMIS_IDEMPOTENCY_MAX_ENTRIES` | `themis.idempotency.max-entries` | `10000` | `512` | Max entries retained by `InMemoryIdempotencyBackend` |
| `THEMIS_EVENTS_SSE_TIMEOUT_MS` | `themis.events.sse-timeout-ms` | `300000` | `300000` | Idle timeout (ms) for SSE event stream connections |
| `THEMIS_EVENTS_MAX_SUBSCRIBERS` | `themis.events.max-subscribers` | `256` | `256` | Maximum concurrent SSE subscribers tracked by `CommittedEventSubscriptionRegistry` |
| `THEMIS_OPENAPI_ENABLED` | `themis.openapi.enabled`, `springdoc.*` | `true` | `true` | Exposes `/v3/api-docs` and `/swagger-ui.html` (set `false` in hardened prod) |
| `MANAGEMENT_HEALTH_REDIS_ENABLED` | `management.health.redis.enabled` | `true` (Spring Boot default) | `false` | Controls Redis health indicator |
| `SPRING_PROFILES_ACTIVE` | `spring.profiles.active` | *(none)* | *(none)* | Set to `prod` for Logstash JSON console logging |

Fixed JPA/Flyway settings in `application.yaml`:
- `spring.jpa.hibernate.ddl-auto: validate`
- `spring.jpa.open-in-view: false`
- `spring.flyway.enabled: true`
- `spring.flyway.baseline-on-migrate: true`

---

## 2. Docker & Docker Compose

### Container Image ([`Dockerfile`](../Dockerfile))
- **Build stage:** `maven:3.9.6-eclipse-temurin-21` runs `mvn dependency:go-offline -B` and `mvn package -DskipTests`, producing `target/themis-engine.jar` (`<finalName>${project.artifactId}</finalName>` in [`pom.xml`](../pom.xml)).
- **Runtime stage:** `eclipse-temurin:21-jre-alpine` creates non-root user `appuser` (`appgroup`), copies `app.jar`, exposes port `8080`, runs with container-aware heap bounds (`-XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError`), and defines:
  ```dockerfile
  HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 CMD wget --spider -q http://localhost:8080/actuator/health || exit 1
  ```

### Local Compose Stack
- [`docker-compose.yml`](../docker-compose.yml) defines `postgres-db` (`postgres:15-alpine`, bound to `127.0.0.1:5432`), `redis-cache` (`redis:7-alpine`, bound to `127.0.0.1:6379`), and `themis-engine` (waits on `service_healthy` for both dependencies).
- [`docker-compose.override.yml`](../docker-compose.override.yml) is merged automatically by `docker compose` and requires `POSTGRES_PASSWORD` and `THEMIS_API_KEY` from `.env` (template in [`.env.example`](../.env.example)), preventing accidental deployments with default credentials.
- **Commands:**
  ```bash
  cp .env.example .env
  # Edit .env with strong random values for POSTGRES_PASSWORD and THEMIS_API_KEY
  docker compose up --build
  ```

---

## 3. Security & Rate Limiting Architecture

Configured in [`SecurityConfiguration.java`](../src/main/java/com/themis/engine/infrastructure/security/SecurityConfiguration.java):
- **Session Policy:** `SessionCreationPolicy.STATELESS`, CSRF disabled (API-key authenticated REST API).
- **Filter Order & Scope:** `CorrelationIdFilter` → `RateLimitFilter` → `ApiKeyAuthFilter` → `IdempotencyFilter` → `UsernamePasswordAuthenticationFilter` / Spring Authorization. `RateLimitFilter` and `ApiKeyAuthFilter` share [`PublicEndpointMatcher.java`](../src/main/java/com/themis/engine/infrastructure/security/PublicEndpointMatcher.java) so every protected route is rate-limited, while `/actuator/health/**` and `/error` remain exempt.
- **Scoped Keys & Rotation:** [`ApiKeyRegistry.java`](../src/main/java/com/themis/engine/infrastructure/security/ApiKeyRegistry.java) hashes presented keys with SHA-256 and compares against all configured entries using `MessageDigest.isEqual` (`GET`/`HEAD /api/**` require `READ`, mutating `/api/**` require `WRITE`, `/actuator/prometheus` requires `METRICS`).
- **HTTP Idempotency (`IdempotencyFilter`):** Mutating `POST /api/**` requests carrying `Idempotency-Key` store `2xx` responses in [`RedisIdempotencyBackend.java`](../src/main/java/com/themis/engine/infrastructure/security/RedisIdempotencyBackend.java) (with [`InMemoryIdempotencyBackend.java`](../src/main/java/com/themis/engine/infrastructure/security/InMemoryIdempotencyBackend.java) fallback on Redis errors), replaying matching retries (`Idempotent-Replayed: true`) and returning `409 Conflict` on payload mismatches or concurrent in-flight duplicates.
- **Correlation IDs (`CorrelationIdFilter`):** Reads `X-Correlation-Id` (if matching `^[A-Za-z0-9._-]{1,128}$`) or generates a UUID, binds `correlationId` in SLF4J MDC, and echoes `X-Correlation-Id` on every response (including `401` and `429` rejections).
- **Client IP Resolution (`RateLimitFilter`):**
  - When `themis.rate-limit.trust-forwarded-headers=false` (default in main `application.yaml`), uses `request.getRemoteAddr()`.
  - When `true`, splits `X-Forwarded-For` and selects `hops.get(Math.max(0, hops.size() - trustedProxyHops))` from the right so client-prepended `X-Forwarded-For` headers cannot spoof the rate-limit key.
- **Distributed Rate Limiter & Fallback:**
  - [`RedisRateLimitBackend.java`](../src/main/java/com/themis/engine/infrastructure/security/RedisRateLimitBackend.java) executes an atomic Redis Lua script (`INCR` + `PEXPIRE` on `themis:ratelimit:<clientKey>`) enforcing `themis.rate-limit.capacity` requests per `themis.rate-limit.refill-period` window (default `100` / `60000ms`).
  - If Redis throws a `DataAccessException` or returns an unexpected result, it logs a warning and falls back to [`InMemoryRateLimitBackend.java`](../src/main/java/com/themis/engine/infrastructure/security/InMemoryRateLimitBackend.java) (Bucket4j lock-free fast path, bounded to `max-clients` with expired-first and oldest-seen eviction).

---

## 4. Persistence & Redis Cache Behavior

### PostgreSQL & Hibernate Loading
- [`CharacterEntity.java`](../src/main/java/com/themis/engine/infrastructure/CharacterEntity.java) maps its four child collections with `FetchType.LAZY` and `@BatchSize(size = 32)` inside service transactions (`open-in-view: false`) to prevent Cartesian products, while [`EncounterJpaRepository.java`](../src/main/java/com/themis/engine/infrastructure/EncounterJpaRepository.java) loads `EncounterEntity` + ordered `participants` in a single query via `@EntityGraph(attributePaths = "participants")`.
- Because child collection mutations (`@OneToMany` inverse side) do not dirty parent table columns, [`PostgresCharacterRepositoryAdapter.java`](../src/main/java/com/themis/engine/infrastructure/PostgresCharacterRepositoryAdapter.java) and [`PostgresEncounterRepositoryAdapter.java`](../src/main/java/com/themis/engine/infrastructure/PostgresEncounterRepositoryAdapter.java) call `saveAndFlush`, explicitly run `incrementVersion(...)` if the version did not advance, map the initialized in-memory entity to domain (`restoreVersion(nextVersion)`), and call `entityManager.detach(savedEntity)`—avoiding redundant post-flush `refresh` `SELECT` queries.

### Redis Snapshot Cache
- [`RedisConfiguration.java`](../src/main/java/com/themis/engine/infrastructure/RedisConfiguration.java) activates only when `spring.cache.type=redis`.
- Uses `RedisCacheManager.builder(...).transactionAware()`, a `60`-minute TTL, `disableCachingNullValues()`, versioned key prefix `themis:cache:v1:<cacheName>:`, and two dedicated caches: `characters` and `encounters`.
- Serializes via immutable snapshot records in [`CharacterCacheSerializer.java`](../src/main/java/com/themis/engine/infrastructure/CharacterCacheSerializer.java) and [`EncounterCacheSerializer.java`](../src/main/java/com/themis/engine/infrastructure/EncounterCacheSerializer.java) (avoiding JDK serialization and permissive Jackson polymorphic typing).
- **Read vs. Write Paths:** Query services read via `findById` (`@Cacheable`); command services load authoritative state via `findFreshById` (no `@Cacheable`). Successful writes update the cache via `@CachePut` and deletes evict via `@CacheEvict`.
- **Rollback Eviction & Degradation:** On `OptimisticLockingFailureException` or `OptimisticLockException`, repository adapters unwrap `TransactionAwareCacheDecorator` to call `targetCache.evictIfPresent(...)` immediately (catching and logging any cache outage so the lock exception is never masked). For Spring Cache annotations (`@Cacheable`, `@CachePut`, `@CacheEvict`), [`CacheResilienceConfiguration.java`](../src/main/java/com/themis/engine/infrastructure/CacheResilienceConfiguration.java) registers [`ResilientCacheErrorHandler.java`](../src/main/java/com/themis/engine/infrastructure/ResilientCacheErrorHandler.java), which logs warnings, increments `themis.cache.error.count`, and suppresses cache exceptions so reads and writes fall back transparently to PostgreSQL. PostgreSQL remains the system of record; in environments without Redis, set `SPRING_CACHE_TYPE=simple` and `THEMIS_RATE_LIMIT_STORE=memory`.

---

## 5. Observability: Logging, Actuator & Prometheus Metrics

### Structured Logging ([`logback-spring.xml`](../src/main/resources/logback-spring.xml))
- **`prod` profile:** Uses `LoggingEventCompositeJsonEncoder` (UTC timestamps) emitting JSON fields: `severity`, `service` (`themis-engine`), `correlationId`, `encounterId`, `characterId`, `pid`, `thread`, `class`, `message`, `stack_trace` (`%exception{10}`), plus remaining MDC keys (e.g., `targetId`, `weaponId`).
- **Non-`prod` profiles:** Human-readable pattern including `[correlationId=... encounterId=... characterId=...]`.
- **MDC Scopes:** `CorrelationIdFilter` populates `correlationId` for every HTTP request, and command services automatically populate and restore `characterId`, `targetId`, `weaponId`, and `encounterId` around each operation.

### Actuator Endpoints
- `management.endpoints.web.exposure.include: health,prometheus`
- `management.endpoint.health.show-details: never`
- `management.metrics.tags.application: themis-engine`
- `/actuator/health` is public; `/actuator/prometheus` requires `X-API-KEY`.

### Custom Micrometer Metrics

| Metric Name | Type | Tags | Notes |
| --- | --- | --- | --- |
| `themis.character.operation.count` | Counter | `operation`, `outcome` (`success`, `not_found`, `conflict`, `error`) | Recorded once per command invocation (terminal retry attempt). |
| `themis.character.operation.time` | Timer | `operation`, `outcome` | Measures total execution time of the terminal attempt. |
| `themis.combat.attack.count` | Counter | `outcome` (`hit`, `miss`, `critical`, `action_unavailable`, `conflict`, `error`) | Recorded once per `resolveAttack` call (terminal attempt). |
| `themis.combat.attack.time` | Timer | `outcome` | Measures attack resolution + persistence duration. |
| `themis.encounter.created.count` | Counter | *(none)* | Incremented on successful `createEncounter`. |
| `themis.encounter.started.count` | Counter | *(none)* | Incremented on successful `startEncounter`. |
| `themis.encounter.completed.count` | Counter | *(none)* | Incremented on successful `endEncounter`. |
| `themis.encounter.turn.advanced.count` | Counter | *(none)* | Incremented on successful `nextTurn`. |
| `themis.encounter.operation.time` | Timer | `operation` (`create`, `add_participant`, `remove_participant`, `start`, `next_turn`, `end`, `delete`), `outcome` (`success`, `not_found`, `conflict`, `error`) | Recorded once per terminal encounter command attempt. |
| `themis.optimistic_lock.retry.count` | Counter | `service` (`character`, `combat`, `encounter`), `operation` | Incremented on each optimistic-lock retry before the final attempt. |
| `themis.cache.error.count` | Counter | `cache`, `operation` (`get`, `put`, `evict`, `clear`) | Incremented by `ResilientCacheErrorHandler` when a cache operation fails and falls back to PostgreSQL. |
| `themis.events.published.count` | Counter | `type` (`DomainEventType`) | Incremented when [`CommittedDomainEventProjectionListener`](../src/main/java/com/themis/engine/infrastructure/event/CommittedDomainEventProjectionListener.java) appends a committed domain event to `domain_audit_events`. |
| `themis.events.audit.error.count` | Counter | `type` (`DomainEventType`) | Incremented if persisting a post-commit audit event fails. |

When a transient optimistic-lock conflict triggers a retry (`attempt < MAX_RETRY_ATTEMPTS`), intermediate attempts increment `themis.optimistic_lock.retry.count` and suppress final operation counters/timers so retries do not double-count business operations.
