# Themis Engine

**Application Version:** `0.0.1-SNAPSHOT`  
**Runtime:** Java 21 LTS · Spring Boot `3.5.15`

Themis Engine is a backend rules, character, combat, and encounter management service for **Pathfinder First Edition (1e)**. It acts as a deterministic computational referee for character statistics, typed modifier stacking, action economy, spell slots, attack resolution, and initiative-driven encounters, exposed over an API-key-protected REST API with OpenAPI 3 documentation, PostgreSQL persistence, Redis snapshot caching, distributed rate limiting, and Prometheus observability.

---

## Implemented Capabilities & Scope Boundaries

### Implemented Today
- **Character Statistics & Modifier Stacking:** Six core attributes (`STR`, `DEX`, `CON`, `INT`, `WIS`, `CHA`), derived modifiers (`floor((score - 10) / 2)`), Armor Class (with equipped armor max-Dexterity capping), saving throws (`Fortitude`, `Reflex`, `Will`), Base Attack Bonus, and dynamic Hit Points (cumulative damage tracking so Constitution changes scale max/current HP automatically).
- **Source-Aware Stacking Engine:** Enforces Pathfinder 1e stacking rules across 16 `ModifierType`s, grouping by `(type, source.id, source.type)` so duplicate sources do not self-stack, summing stackable bonuses/penalties (`DODGE`, `UNTYPED`), and taking the highest bonus and worst penalty for non-stackable types.
- **Equipment, Weapons & Armor:** Generic `EquippableItem`s, `Weapon`s (`MELEE`, `RANGED`, `FINESSE` scaling with weapon-scoped `ATTACK_ROLL`, `BASE_ATTACK_BONUS`, and `DAMAGE_ROLL` modifiers), and `Armor` with optional `maxDexterityBonus` caps.
- **Timed Conditions & Stacking Groups:** Active status conditions with optional round durations (automatically decremented on `startTurn()` and removed at `0`) and `stackingGroup` normalization.
- **Action Economy & Spellcasting:** `STANDARD`, `MOVE`, `SWIFT`, `FREE`, and `FULL_ROUND` tracking (including `STANDARD` -> `MOVE` downgrade), plus spellcasting configuration (levels `0`–`9`), slot consumption/recovery, and dynamic Spell Save DCs.
- **Combat Attack Resolution:** `MELEE`/`RANGED`/`FINESSE` attack math, natural `20` auto-hit / natural `1` auto-miss, critical threat & confirmation rolls, multiplied critical damage, and automatic `STANDARD` action consumption.
- **Turn-Based Encounters:** `PENDING -> ACTIVE -> COMPLETED` lifecycle, `CHARACTER` / `LAIR_ACTION` / `ENVIRONMENT` combatants, hybrid manual + `1d20` initiative rolling, deterministic tie-breakers, round/turn advancement, and automatic `startTurn()` triggers.
- **Persistence, Caching & Concurrency:** PostgreSQL with Flyway migrations (`V1`–`V10`), lazy batched / entity-graph collection loading (`open-in-view: false`), deterministic immutable JSON snapshot caching in Redis (with immediate rollback eviction and versioned keys), `ETag`/`If-Match` preconditions (`412 Precondition Failed`), and automatic optimistic-lock retries (`@Retryable`, `409 Conflict` when exhausted).
- **Explainable Rules, Audit Log & Real-Time SSE:** Decomposed `Character` internal domain components (`StatBlock`, `HealthState`, `EquipmentLoadout`, `EffectCollection`, `SpellcastingCollection`), `StatBreakdown` explanation endpoints showing applied/suppressed modifiers and armor Dex caps, append-only `domain_audit_events` (`AFTER_COMMIT`), and live Server-Sent Events (`text/event-stream`).
- **Security, API Docs & Observability:** Constant-time SHA-256 `X-API-KEY` authentication supporting scoped keys (`READ`, `WRITE`, `METRICS`) and zero-downtime key rotation (`THEMIS_API_KEYS`), HTTP `Idempotency-Key` deduplication (Redis / in-memory), distributed Redis Lua rate limiting (`100` req/min per IP) with Bucket4j fallback, OpenAPI 3 / Swagger UI (`/api/v1` + paginated list endpoints), `/actuator/health` & `/actuator/prometheus`, custom Micrometer counters/timers, `X-Correlation-Id` tracing, and Logstash JSON logging (`prod` profile).

### Currently Out of Scope (Roadmap Backlog)
- Content catalogs (classes, feats, spells, prerequisites, monsters) and full spell-effect automation.
- Contextual AC (`touch`, `flat-footed`), combat maneuvers (`CMB`/`CMD`), damage reduction / resistances, nonlethal damage, temporary HP, and attacks of opportunity.
- User/tenant identity and OAuth2/JWT federation (API-key rotation and `READ`/`WRITE`/`METRICS` scopes are implemented).

---

## Architecture Overview

Themis Engine is structured as a **modular monolith** following **Hexagonal Architecture (Ports and Adapters)** with a strict dependency rule enforced on every build by **28 ArchUnit tests** in [`ArchitectureTest.java`](src/test/java/com/themis/engine/architecture/ArchitectureTest.java):

```text
API ──▶ Application ──▶ Domain ◀── Infrastructure
```

```mermaid
flowchart LR
    Client["API Client"] --> Filters["RateLimitFilter + ApiKeyAuthFilter"]
    Filters --> Controllers["REST Controllers & ApiMappers"]
    Controllers --> Services["Command & Query Services (@Transactional / @Retryable)"]
    Services --> Domain["Framework-Free Domain (Character, Encounter, RuleEngine)"]
    Services --> Ports["Outbound Ports (CharacterStore, EncounterStore)"]
    Ports --> Adapters["PostgreSQL Repository Adapters"]
    Adapters --> Cache["Spring Cache / Redis Snapshot Serializers"]
    Adapters --> JPA["Spring Data JPA / Hibernate (@BatchSize / @EntityGraph)"]
    JPA --> PostgreSQL[(PostgreSQL 15)]
    Flyway["Flyway V1–V10"] --> PostgreSQL
    Filters --> RedisRL[(Redis 7 Lua Rate Limiter / Bucket4j Fallback)]
```

| Package | Responsibility | Key Boundary Rules |
| --- | --- | --- |
| `com.themis.engine.api` | Feature-organized REST controllers (`character`, `combat`, `encounter`), validated request/response DTOs, `ApiMapper`s, `IfMatchHeaderParser`, `GlobalExceptionHandler` | Must not depend on `infrastructure`; request/response DTOs only reference domain enums. |
| `com.themis.engine.application` | Split `*CommandService` (`@Transactional(readOnly = false)`, `@Retryable`) and `*QueryService` (`@Transactional(readOnly = true)`), plus command `record`s | Must not depend on `api` or `infrastructure`; command and query services cannot depend on each other. |
| `com.themis.engine.domain` | Pure Java 21 aggregates (`Character`, `Encounter`), `RuleEngine`, `ModifierStack`, value objects, domain exceptions, and `CharacterStore`/`EncounterStore` ports | Depends only on `java..` and `domain..`; zero Spring or JPA annotations. |
| `com.themis.engine.infrastructure` | JPA entities/repositories, PostgreSQL repository adapters, Redis snapshot serializers, `DomainConfiguration`, `OpenApiConfiguration`, security & rate-limit filters | Implements domain ports and wires framework beans such as `RuleEngine`. |
| `db.migration` | Java-based Flyway data migration (`V6__MigrateModifierSources`) | Upgrades legacy string modifier sources to structured `ModifierSource` JSON. |

---

## Technology Stack

| Component | Technology / Version | Purpose |
| --- | --- | --- |
| **Language** | Java 21 LTS | Records, switch expressions, `RandomGenerator`, `Math.clamp` |
| **Framework** | Spring Boot `3.5.15` | Web MVC, Validation, Security, Data JPA, Data Redis, Actuator, AOP |
| **Database & Migrations** | PostgreSQL `15-alpine` · Flyway (`V1`–`V10`) | System of record with `ddl-auto: validate` and `open-in-view: false` |
| **Caching & Rate Limiting** | Redis `7-alpine` · Bucket4j `8.19.0` | Transaction-aware JSON snapshot cache + Lua fixed-window rate limiter with local Bucket4j fallback |
| **Resilience** | Spring Retry (`spring-retry`) | 3-attempt optimistic-lock backoff (`50ms`–`100ms`, `2.0x`) + deterministic combat roll replay |
| **API Documentation** | `springdoc-openapi-starter-webmvc-ui` `2.8.5` | OpenAPI 3 spec (`/v3/api-docs`) and Swagger UI (`/swagger-ui.html`) |
| **Observability** | Micrometer Prometheus · `logstash-logback-encoder` `8.0` | `/actuator/prometheus` custom metrics + `prod` JSON console logs with MDC |
| **Testing & Guardrails** | JUnit 5 · Mockito · H2 · Testcontainers · ArchUnit `1.4.2` | Unit, MockMvc, Flyway/JPA, live PostgreSQL/Redis, and 28 architectural rules |
| **Packaging & CI** | Docker (`eclipse-temurin:21-jre-alpine`) · GitHub Actions | Multi-stage non-root container with `HEALTHCHECK` + CI against PostgreSQL 15 & Redis 7 |

---

## Quickstart

### Option A: Docker Compose (Recommended)

[`docker-compose.override.yml`](docker-compose.override.yml) is loaded automatically by `docker compose` and requires `POSTGRES_PASSWORD` and `THEMIS_API_KEY` to be defined in `.env`.

1. Copy `.env.example` to `.env` and set non-placeholder secrets:

   ```bash
   cp .env.example .env
   ```

   ```powershell
   Copy-Item .env.example .env
   ```

2. Build and start PostgreSQL 15, Redis 7, and Themis Engine:

   ```bash
   docker compose up --build
   ```

3. Verify the service is healthy and inspect Swagger UI:
   - Health check (public): `http://localhost:8080/actuator/health`
   - Swagger UI (public when `THEMIS_OPENAPI_ENABLED=true`): `http://localhost:8080/swagger-ui.html`
   - OpenAPI JSON: `http://localhost:8080/v3/api-docs`

> To boot standalone with local dev defaults (`password` / `default-dev-key`) without `.env`, run `docker compose -f docker-compose.yml up --build`.

### Option B: Local Maven Run

Prerequisites: **Java 21**, a running **PostgreSQL 15** database (`themis_db`), and **Redis 7** (or set `SPRING_CACHE_TYPE=simple` and `THEMIS_RATE_LIMIT_STORE=memory` to run without Redis).

Set the required environment variables (no fallback defaults exist in [`application.yaml`](src/main/resources/application.yaml)):

```powershell
$env:SPRING_DATASOURCE_PASSWORD = "your-postgres-password"
$env:THEMIS_API_KEY = "your-api-key"
$env:THEMIS_CORS_ALLOWED_ORIGINS = "http://localhost:3000"
.\mvnw.cmd spring-boot:run
```

```bash
export SPRING_DATASOURCE_PASSWORD="your-postgres-password"
export THEMIS_API_KEY="your-api-key"
export THEMIS_CORS_ALLOWED_ORIGINS="http://localhost:3000"
./mvnw spring-boot:run
```

### Quick API Smoke Test

All `/api/**` endpoints and `/actuator/prometheus` require the `X-API-KEY` header.

```bash
# 1. Create a character (returns version 0 and ETag: "0")
curl -s -X POST http://localhost:8080/api/characters \
  -H "Content-Type: application/json" \
  -H "X-API-KEY: $THEMIS_API_KEY" \
  -d '{
    "id": "valeros",
    "name": "Valeros",
    "level": 1,
    "baseStr": 16, "baseDex": 14, "baseCon": 14,
    "baseInt": 10, "baseWis": 10, "baseCha": 10,
    "baseHitPoints": 10, "baseAttackBonus": 1,
    "baseFortitude": 2, "baseReflex": 0, "baseWill": 0
  }'

# 2. Equip a weapon with optimistic concurrency precondition (If-Match)
curl -s -X POST http://localhost:8080/api/characters/valeros/equip-weapon \
  -H "Content-Type: application/json" \
  -H "X-API-KEY: $THEMIS_API_KEY" \
  -H 'If-Match: "0"' \
  -d '{
    "id": "longsword-1",
    "name": "Masterwork Longsword",
    "type": "MELEE",
    "modifiers": {
      "ATTACK_ROLL": [
        { "value": 1, "type": "ENHANCEMENT", "source": { "id": "longsword-1", "name": "Masterwork Longsword", "type": "ITEM" } }
      ]
    },
    "damageRoll": "1d8",
    "criticalThreatMin": 19,
    "criticalMultiplier": 2
  }'

# 3. Resolve an attack (uses Valeros's standard action)
curl -s -X POST http://localhost:8080/api/combat/attack \
  -H "Content-Type: application/json" \
  -H "X-API-KEY: $THEMIS_API_KEY" \
  -d '{ "attackerId": "valeros", "targetId": "valeros", "weaponId": "longsword-1", "d20Roll": 15 }'

# 4. Scrape Prometheus metrics (requires X-API-KEY)
curl -s http://localhost:8080/actuator/prometheus -H "X-API-KEY: $THEMIS_API_KEY"
```

---

## Running Tests

### Default Local Suite (H2 PostgreSQL Mode)

Uses [`src/test/resources/application.yaml`](src/test/resources/application.yaml) (`H2` in `MODE=PostgreSQL`, `simple` cache, `memory` rate limiter):

```bash
./mvnw -B test
```

```powershell
.\mvnw.cmd -B test
```

### Opt-In Testcontainers Suite (Local Docker PostgreSQL 15 + Redis 7)

Activates [`TestcontainersProfileConfiguration`](src/test/java/com/themis/engine/TestcontainersProfileConfiguration.java) and [`application-testcontainers.yaml`](src/test/resources/application-testcontainers.yaml) when Docker is available:

```bash
./mvnw -B test -Ptestcontainers
```

```powershell
.\mvnw.cmd -B test -Ptestcontainers
```

### Live PostgreSQL 15 + Redis 7 Integration Suite

[`RedisIntegrationTest`](src/test/java/com/themis/engine/infrastructure/RedisIntegrationTest.java) is enabled when `SPRING_CACHE_TYPE=redis` and runs in [GitHub Actions CI](.github/workflows/build.yml) against live PostgreSQL 15 and Redis 7 service containers:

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

For full details on test profiles, Testcontainers scaffolding, and ArchUnit guardrails, see [Development and Testing Guide](docs/DEVELOPMENT_AND_TESTING.md).

---

## Documentation

| Document | Description |
| --- | --- |
| [API Reference](docs/API_REFERENCE.md) | Complete reference for all 38 REST endpoints (`/api/v1` + legacy routes), stat explanations, audit log/SSE streams, pagination, `Idempotency-Key`, DTO schemas, `ETag`/`If-Match`, and error contracts. |
| [Rules Engine Guide](docs/RULES_ENGINE.md) | Domain mechanics for attributes, modifier stacking, explainable `StatBreakdown`s, armor Dex caps, HP/death, weapon scoping, timed conditions, action economy, multi-progression spellcasting, combat, and encounters. |
| [Configuration & Operations](docs/CONFIGURATION_AND_OPERATIONS.md) | Environment variables, security/CORS, Redis Lua rate limiting, Redis snapshot caching, SSE event limits, Docker, logging/MDC, and Micrometer Prometheus metrics. |
| [Development & Testing](docs/DEVELOPMENT_AND_TESTING.md) | Package layout, all 28 ArchUnit rules, Flyway migration history (`V1`–`V10`), test suites, Testcontainers, and CI pipeline. |
| [Architecture Decision Records](docs/ADR/DECISIONS.md) | Index of durable architecture decisions (`ADR-001` through `ADR-006`). |
| [Project Report](docs/PROJECT_REPORT.md) | Technical maturity assessment, snapshot metrics, security posture, and backlog priorities. |
| [Architecture & Logic Roadmap](docs/ARCHITECTURE_AND_LOGIC_ROADMAP.md) | Phased delivery roadmap tracking completed milestones and remaining work. |
| [Implementation Walkthrough](Walkthrough.md) | Chronological phase-by-phase implementation history (Phases 1–13) and verification results. |
