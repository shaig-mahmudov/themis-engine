# Themis Engine Project Report

**Assessment date:** 2026-12-11  
**Application version:** `0.0.1-SNAPSHOT`

## Executive summary

Themis Engine is a Java 21 and Spring Boot 3.5.15 backend that models a focused subset of Pathfinder First Edition rules. Its strongest asset is a tested domain model for modifier stacking, character-derived statistics, action economy, spell slots, attacks, armor/Dexterity caps, and initiative-based encounters. The application exposes those rules through a secured REST API documented via OpenAPI 3 / Swagger UI and persists character and encounter aggregates in PostgreSQL, with Redis used as a read-through/write-through Spring cache and distributed rate-limit store.

The project is a functional, production-hardened service. Nine Flyway migrations validate and apply cleanly, `Character` collections use `LAZY + @BatchSize` fetching and `Encounter` queries use `@EntityGraph` (`open-in-view: false`), inverse-collection edits increment aggregate `@Version` columns deterministically without post-flush refresh `SELECT`s, `ETag`/`If-Match` preconditions protect concurrent writes alongside `@Retryable` optimistic-lock retries, and all API request/response modifier contracts use validated `ModifierDto` / `ModifierSourceDto` records.

The architecture follows **Hexagonal Architecture** with an explicit application layer: domain entities are free of persistence and web concerns, repository ports isolate JPA (`findFreshById` on write paths, `findById` on read paths), application services handle use-case orchestration, metrics, MDC logging, and transaction boundaries, and the API layer contains only controllers, DTOs, and mappers. ArchUnit rules (28 tests) enforce these boundaries on every build.

## Assessment scope and method

This report is based on direct inspection of:

- all main and test source files;
- Maven, Spring, Docker, logging, CI, and test configuration;
- REST controllers and DTOs;
- application command/query services and command records;
- domain aggregates, services, and rule objects;
- JPA entities, adapters, caches, and Flyway migrations;
- the README, implementation walkthrough, architecture decisions, and roadmap;
- a fresh Maven test execution on Java 21.

Repository snapshot metrics:

| Measure | Count |
| --- | ---: |
| Main Java source files | 101 |
| Test Java source files | 37 |
| REST endpoint methods | 30 |
| Flyway migrations | 9 (8 SQL, 1 Java) |
| Standalone ADRs | 5 |
| ArchUnit guardrail tests | 28 |

## Product purpose and implemented capabilities

The application acts as a deterministic rules referee and state manager for character and combat workflows. The implemented scope includes:

- six core attributes and derived modifiers;
- Armor Class, saving throws, base attack bonus, and hit points;
- Pathfinder-style typed modifier stacking, including source-aware stacking;
- generic equipment, melee/ranged/finesse weapons, armor, and Dexterity caps;
- damage, healing, consciousness, and death thresholds;
- timed conditions and condition stacking groups;
- standard, move, swift, free, and full-round action economy rules;
- spellcasting configuration, spell-slot consumption/recovery, and save DCs;
- attack resolution, natural 1/20 rules, critical threats, confirmation, and damage;
- encounter creation, participants, hybrid initiative, turn order, rounds, and turn reset;
- PostgreSQL persistence, Flyway schema management, and Redis caching;
- API-key authentication, per-IP rate limiting, health checks, and JSON logs;
- Docker packaging, Docker Compose, and GitHub Actions CI.

Not yet implemented despite appearing in the original roadmap:

- WebSocket/STOMP endpoints or real-time event publication (removed unused starter dependency until domain events are ready);
- a comprehensive Pathfinder content catalog for classes, feats, spells, prerequisites, and monsters;
- spatial/grid rules, maneuvers, attacks of opportunity, resistances, or saving-throw resolution;
- user/tenant identity, authorization roles, or API-key rotation;
- list/search endpoints with pagination.

## Technology profile

| Area | Implementation |
| --- | --- |
| Runtime | Java 21 |
| Framework | Spring Boot 3.5.15 |
| HTTP/API | Spring MVC, Bean Validation, Spring Security, OpenAPI 3 / Swagger UI (`springdoc-openapi`) |
| Persistence | Spring Data JPA, Hibernate, PostgreSQL (`LAZY + @BatchSize` on `Character`, `@EntityGraph` on `Encounter`, `open-in-view: false`) |
| Schema management | Flyway SQL and Java migrations |
| Cache | Spring Cache with deterministic JSON snapshots in Redis (`themis:cache:v1:` key prefix, `TransactionAwareCacheDecorator` + immediate rollback eviction); `simple` cache in local default tests |
| Traffic control | Distributed Redis Lua rate limiter with local Bucket4j `InMemoryRateLimitBackend` fallback and right-hop `X-Forwarded-For` support |
| Observability | Spring Actuator (`/actuator/health` public, `/actuator/prometheus` API-key protected), Micrometer Prometheus registry, retry-safe operation metrics, Logstash JSON logs with MDC |
| Tests | JUnit 5, Spring Boot Test, MockMvc, H2 PostgreSQL mode, PostgreSQL 15 + Redis 7 CI service containers, Testcontainers scaffolding |
| Delivery | Maven Wrapper (`byte-buddy-agent` Surefire wiring), multi-stage Docker build (`target/themis-engine.jar`), Docker Compose, GitHub Actions |

## Architecture

### Runtime flow

```mermaid
flowchart LR
    Client["API client"] --> Filters["Rate limit + API key filters"]
    Filters --> Controllers["REST controllers / DTOs"]
    Controllers --> Services["Character, Combat, Encounter services"]
    Services --> Domain["Character and Encounter aggregates / RuleEngine"]
    Services --> Ports["CharacterStore / EncounterStore ports"]
    Ports --> Adapters["PostgreSQL repository adapters"]
    Adapters --> Cache["Spring Cache / Redis"]
    Adapters --> JPA["Spring Data JPA / Hibernate"]
    JPA --> PostgreSQL[(PostgreSQL)]
    Flyway["Flyway V1–V8"] --> PostgreSQL
```

### Package responsibilities

| Package | Responsibility | Assessment |
| --- | --- | --- |
| `com.themis.engine.domain` | Aggregates, value objects, rules, and outbound ports | Framework-free rules core since Phase 10; `RuleEngine` registers as a plain bean via `DomainConfiguration` and no longer carries Spring annotations |
| `com.themis.engine.application` | Use-case orchestration, commands, queries, transaction boundaries | Split per bounded context (`character`, `combat`, `encounter`) into `*CommandService`/`*QueryService` with command records; ArchUnit rules forbid imports from infrastructure |
| `com.themis.engine.api` | Controllers, request/response DTOs, validation, error mapping, API mappers | Controllers are thin delegates over application services; mappers isolate request/response DTOs from domain objects; organized into `character`, `combat`, `encounter`, `common` subpackages |
| `com.themis.engine.infrastructure` | JPA entities/repositories, adapters, Redis configuration, optimistic-lock mapping | Ports isolate persistence; repository adapters map `@Version` columns between entities and aggregates and surface conflicts as `409` |
| `com.themis.engine.infrastructure.security` | Authentication, authorization chain, and rate limiting | Mandatory CORS allowlist, right-hop `X-Forwarded-For` opt-in, distributed Redis Lua rate limiter with bounded in-memory Bucket4j fallback, public-only `/actuator/health`; suitable for controlled deployments, not a complete multi-tenant public API security model |
| `com.themis.engine.infrastructure.config` | Infrastructure bean wiring for framework-free domain services | Hosts `DomainConfiguration` that registers `RuleEngine` and similar domain services as Spring beans |
| `db.migration` | Java-based Flyway data migration | Cleanly handles the structured modifier-source transition (V6). Note: the package sits outside `com.themis.engine` by Flyway convention |

### Domain boundaries

`Character` is the primary aggregate for statistics, inventory-like effects, conditions, actions, spellcasting, and health. `Encounter` owns initiative order, round state, active participant position, and encounter lifecycle. `CombatCommandService` coordinates two character aggregates in a transaction, while `EncounterCommandService` coordinates an encounter with the active character at turn boundaries.

The outbound ports, `CharacterStore` and `EncounterStore`, keep JPA types out of the aggregates. Controllers use request DTOs for creation and mutations, command records for non-trivial use cases, and response DTOs for computed state. The previous exception where `EncounterController#getEncounter` read `EncounterStore` directly has been resolved: all reads now flow through `EncounterQueryService`.

## Core rule behavior

### Modifier stacking

Modifiers are grouped first by `ModifierType` and then by structured `ModifierSource`. For each source, the strongest positive and worst negative value are retained. Stackable types such as dodge and untyped sum resolved values across sources; non-stackable types apply only the strongest bonus and worst penalty across sources.

This model prevents duplicate effects from one source while supporting normally stackable categories. The structured source migration is captured in [ADR-001](ADR/ADR-001-modifier-source-representation.md).

### Character statistics and health

Attributes and derived statistics are recalculated from base values plus active modifier stacks. Maximum hit points include Constitution modifier times character level and are floored at one hit point per level. Current health is derived from maximum hit points minus persisted cumulative damage, as recorded in [ADR-003](ADR/ADR-003-hit-points-tracking-structure.md).

Armor Class uses base 10, the current Dexterity modifier, and AC modifiers. Equipped armor applies the lowest non-null maximum Dexterity cap, following [ADR-002](ADR/ADR-002-armor-class-max-dexterity-bonus-capping.md).

### Combat and encounters

Attack resolution selects Strength or Dexterity based on weapon type, applies base attack bonus, handles natural 1 and 20, confirms critical threats, and rolls damage via `RuleEngine#evaluateAttack`, after which `CombatCommandService` consumes the attacker's standard action before applying the resolved damage to the target (preventing lethal self-attacks from rolling back action consumption).

Encounters accept characters and generic combatants, combine manual and generated initiative, sort by initiative total then Dexterity modifier then combatant ID, advance turns and rounds, and start the active character's turn automatically.

## REST API inventory

All `/api/**` routes and `/actuator/prometheus` require the `X-API-KEY` header. Only `/actuator/health`, `/actuator/health/**`, and `/error` are always public, and OpenAPI routes (`/v3/api-docs`, `/swagger-ui.html`) are public when `THEMIS_OPENAPI_ENABLED=true`. See [API Reference](API_REFERENCE.md) for full request/response schemas, validation constraints, and error contracts.

### Characters: `/api/characters` (21 endpoints)

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/api/characters` | Create a character |
| GET | `/api/characters/{id}` | Read computed character state |
| DELETE | `/api/characters/{id}` | Delete a character |
| POST | `/api/characters/{id}/equip-item` | Equip a generic item |
| POST | `/api/characters/{id}/unequip-item?itemId=…` | Unequip an item by ID |
| DELETE | `/api/characters/{id}/items/{itemId}` | Unequip an item (REST resource style) |
| POST | `/api/characters/{id}/equip-weapon` | Equip a weapon |
| POST | `/api/characters/{id}/unequip-weapon?weaponId=…` | Unequip a weapon by ID |
| DELETE | `/api/characters/{id}/weapons/{weaponId}` | Unequip a weapon (REST resource style) |
| POST | `/api/characters/{id}/equip-armor` | Equip armor |
| POST | `/api/characters/{id}/unequip-armor?armorId=…` | Unequip armor by ID |
| DELETE | `/api/characters/{id}/armors/{armorId}` | Unequip armor (REST resource style) |
| POST | `/api/characters/{id}/apply-condition` | Apply a condition |
| DELETE | `/api/characters/{id}/conditions/{conditionId}` | Remove an active condition by ID |
| POST | `/api/characters/{id}/rest` | Reset actions, restore spell slots, and heal fully |
| POST | `/api/characters/{id}/damage?amount=…` | Apply damage |
| POST | `/api/characters/{id}/heal?amount=…` | Heal damage |
| POST | `/api/characters/{id}/start-turn` | Reset action state and tick conditions |
| POST | `/api/characters/{id}/consume-action?type=…` | Consume an action |
| POST | `/api/characters/{id}/spellcasting` | Configure spellcasting and slots |
| POST | `/api/characters/{id}/spellcasting/consume-slot?spellLevel=…` | Consume one spell slot |

### Combat: `/api/combat` (1 endpoint)

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/api/combat/attack` | Resolve an attack and persist both combatants |

### Encounters: `/api/encounters` (8 endpoints)

| Method | Path | Purpose |
| --- | --- | --- |
| POST | `/api/encounters` | Create an encounter |
| GET | `/api/encounters/{id}` | Read encounter state |
| DELETE | `/api/encounters/{id}` | Delete an encounter |
| POST | `/api/encounters/{id}/participants` | Add a participant |
| DELETE | `/api/encounters/{id}/participants/{combatantId}` | Remove a participant |
| POST | `/api/encounters/{id}/start` | Roll/accept initiative and start |
| POST | `/api/encounters/{id}/next-turn` | Advance active participant/round |
| POST | `/api/encounters/{id}/end` | End an encounter |

The API provides `ETag` response headers and optional `If-Match` preconditions (`412 Precondition Failed`) on Character and Encounter mutations, symmetric `DELETE` endpoints, OpenAPI 3 documentation (`/v3/api-docs`, `/swagger-ui.html`), and `400`/`401`/`404`/`409`/`412`/`429`/`500` error contracts. Deleting a character participating in a `PENDING` or `ACTIVE` encounter returns `409 Conflict`. List/search pagination and HTTP idempotency keys remain future API backlog items. Character IDs come from callers, while encounter IDs are generated by the server.

## Persistence and cache design

The relational model has aggregate tables for characters and encounters plus child tables for items, conditions, weapons, armor, and encounter participants. Child rows use composite keys and cascade deletion. Complex modifier maps are stored as JSON text rather than normalized tables; this keeps reconstruction flexible but prevents efficient SQL querying and pushes schema compatibility into application migrations.

Flyway history:

| Version | Change |
| --- | --- |
| V1 | Character, item, and condition schema |
| V2 | Equipped weapons |
| V3 | Weapon type |
| V4 | Turn-state and timed-condition fields |
| V5 | Encounters and ordered participants |
| V6 | Java migration from string modifier sources to structured sources |
| V7 | Equipped armor |
| V8 | Optimistic-lock `version` columns on `characters` and `encounters` |
| V9 | Lookup indexes on `encounter_participants(combatant_id, combatant_type)` and `encounters(status)` |

Repository adapters use `@Cacheable` on reads (`findById`) and `@CachePut` / `@CacheEvict` on saves/deletes, while write-path commands load authoritative state via `findFreshById` and unwrap `TransactionAwareCacheDecorator` on optimistic-lock failures so evictions execute immediately even on rollback. Cache values use deterministic immutable snapshot records (`CharacterCacheSerializer`, `EncounterCacheSerializer`) with no permissive polymorphic typing. PostgreSQL remains the system of record.

## Security and operational posture

Implemented safeguards include stateless security, API-key validation for `/api/**` and `/actuator/prometheus` (only `/actuator/health` and `/error` are always public, with OpenAPI toggled via `THEMIS_OPENAPI_ENABLED`), request validation via `ModifierDto`/`ModifierSourceDto`, consistent business-error responses (`400`, `401`, `404`, `409`, `412`, `429`, `500` with correlation ID), a non-root runtime container user with `HEALTHCHECK`, JSON logs with MDC, and distributed Redis rate limiting with right-hop `X-Forwarded-For` support.

Remaining production considerations:

1. Ensure strong non-default `THEMIS_API_KEY` and `SPRING_DATASOURCE_PASSWORD` values are supplied in production (`.env.example` and `docker-compose.override.yml` enforce explicit values).
2. Add user/tenant authentication and API-key rotation if multi-tenant access control is introduced.
3. Add explicit idempotency keys for non-idempotent retried HTTP requests at the edge.

The Docker image uses a two-stage build (`target/themis-engine.jar`), a non-root Alpine JRE, and a container `HEALTHCHECK`. Compose waits for PostgreSQL and Redis health and boots standalone cleanly with explicit CORS/rate-limit settings.

## Test and quality assessment

The suite covers domain rules, application command/query services, controller behavior, `ETag`/`If-Match` preconditions, API mapper validation, security and rate-limit filters, optimistic-locking concurrency retries, JPA adapter round trips with cache eviction, live Redis 7 + PostgreSQL 15 integration (in CI), and 28 ArchUnit boundary rules. Flyway validates all eight migrations.

## Risks and improvement priorities

### Remaining product/API backlog

- Add list/search endpoints with pagination.
- Add idempotency keys for mutating commands at the HTTP boundary.
- Separate authentication identities and authorization scopes if multiple clients/users are planned.
- Publish domain events for character/encounter changes before adding real-time WebSocket/SSE delivery.
- Expand Pathfinder rules coverage incrementally (contextual AC, maneuvers, resistances, multiclass spellcasting) behind ADRs.

## Documentation accuracy

This report reflects the current `main` codebase after P1/P2/P3 hardening (refreshed `2026-12-11`). Supporting documentation includes:

- [README](../README.md) — current architecture, quickstart, capabilities, and documentation index
- [API Reference](API_REFERENCE.md) — full HTTP endpoint inventory (30 endpoints), DTO schemas, validation, `ETag`/`If-Match`, retry semantics, and error contracts
- [Rules Engine Guide](RULES_ENGINE.md) — implemented Pathfinder 1e domain mechanics and scope boundaries
- [Configuration & Operations](CONFIGURATION_AND_OPERATIONS.md) — environment variables, Docker Compose, security, Redis caching/rate limiting, logging, and Prometheus metrics
- [Development & Testing](DEVELOPMENT_AND_TESTING.md) — layer structure, 28 ArchUnit rules, Flyway `V1`–`V8`, local/CI test execution
- [Implementation Walkthrough](../Walkthrough.md) — chronological history across Phases 1–13
- [ADR Index](ADR/DECISIONS.md) — durable architecture decisions (`ADR-001` through `ADR-005`)
- [Architecture & Logic Roadmap](ARCHITECTURE_AND_LOGIC_ROADMAP.md) — phased future delivery plan

## Recommended delivery sequence

1. **Make local verification production-representative:** CI runs against PostgreSQL 15 and Redis 7 containers, while local `mvnw test` defaults to H2 and `simple` cache; optionally add a local PostgreSQL Maven profile or enable Testcontainers by default where Docker is available.
2. **Complete edge API ergonomics:** Add HTTP idempotency keys for non-idempotent retried mutations (`POST /api/combat/attack`, `damage`, `next-turn`), list/search endpoints with pagination, and explicit API versioning policy.
3. **Add real-time delivery deliberately:** Introduce committed domain events first, then WebSocket/SSE projections.
4. **Multi-tenant / role auth (if required):** Separate authentication identities, authorization scopes, and API-key rotation when serving untrusted or multi-tenant clients.
5. **Expand Pathfinder scope:** Add contextual AC, combat maneuvers, resistances/DR, and multiclass spellcasting behind tests and new ADRs.

## Build and run notes

Prerequisites are Java 21 plus either Docker or local PostgreSQL 15 and Redis 7.

```powershell
# Verify locally (H2 PostgreSQL mode)
.\mvnw.cmd -B test

# Start the complete local stack (requires .env copied from .env.example)
Copy-Item .env.example .env
docker compose up --build
```

The application listens on port `8080`; PostgreSQL and Redis default to `5432` and `6379`. All `/api/**` and `/actuator/prometheus` requests require `X-API-KEY`. [`docker-compose.override.yml`](../docker-compose.override.yml) enforces explicit `POSTGRES_PASSWORD` and `THEMIS_API_KEY` values in `.env`.

## Conclusion

Themis Engine has a credible, tested core with strict separation between HTTP contracts, application orchestration, framework-free domain rules, and persistence/cache adapters. Aggregates are versioned and conflict-safe (`@Version`, `ETag`/`If-Match`, `@Retryable`), Redis caching uses deterministic immutable snapshots with immediate rollback eviction and resilient fallback, OpenAPI 3 and Prometheus observability are in place, and 28 ArchUnit guardrails enforce architectural boundaries on every build. The next high-value milestones are HTTP idempotency keys, list/search pagination, domain events before real-time delivery, and incremental Pathfinder rule expansion.
