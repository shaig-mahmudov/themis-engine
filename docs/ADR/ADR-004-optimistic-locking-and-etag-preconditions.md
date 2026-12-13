# ADR-004: Optimistic Locking, Retries, and ETag Preconditions

## Status

Accepted

## Context

Themis Engine manages mutable `Character` and `Encounter` aggregates across concurrent HTTP requests (for example, combat attacks modifying two characters simultaneously or clients advancing turns and equipping gear). Without concurrency control:

1. Concurrent read-modify-write transactions can silently overwrite each other (lost updates).
2. Mutations to inverse `@OneToMany` child collections (items, weapons, armors, conditions, encounter participants) do not dirty columns on the parent `characters` or `encounters` tables, so JPA `@Version` does not automatically increment on child-only edits.
3. HTTP clients need a standard mechanism to detect stale local state before applying mutations.

## Decision

Implement end-to-end optimistic concurrency control across persistence, application services, and HTTP contracts:

1. **Aggregate Versioning:** Add `version BIGINT NOT NULL DEFAULT 0` to `characters` and `encounters` (`V8__add_optimistic_lock_versions.sql`) mapped to JPA `@Version` fields on `CharacterEntity` and `EncounterEntity`, propagated to/from domain aggregates (`restoreVersion` / `getVersion`).
2. **Deterministic Parent Version Increment:** In `PostgresCharacterRepositoryAdapter.save` and `PostgresEncounterRepositoryAdapter.save`, call `saveAndFlush` and, if an update left the parent `version` unchanged (such as child-collection-only edits), execute an explicit conditional `incrementVersion(id, version)` query (throwing `ObjectOptimisticLockingFailureException` if `0` rows match), map the already-loaded entity to domain (`restoreVersion(version + 1)`), and call `entityManager.detach(savedEntity)` so Hibernate's L1 cache stays consistent without post-flush `refresh` `SELECT`s.
3. **HTTP `ETag` and `If-Match` Preconditions:** Emit strong `ETag: "<version>"` headers on Character and Encounter responses and accept optional `If-Match` headers on mutating Character and Encounter endpoints (`IfMatchHeaderParser`). Mismatched versions throw `PreconditionFailedException` mapped to `412 Precondition Failed`.
4. **Application-Layer Retries & Deterministic Combat Replay:** Annotate `CharacterCommandService`, `CombatCommandService`, and `EncounterCommandService` with `@Retryable` (up to `3` attempts, `50ms`–`100ms`, `2.0x` exponential backoff) for optimistic-lock exceptions. `CombatCommandService` records generated random rolls in the Spring `RetryContext` (`ReplayingRandom`) and replays them across retries so attack outcomes remain deterministic. Exhausted retries map to `409 Conflict` in `GlobalExceptionHandler`.

## Consequences

### Positive

- Prevents silent lost updates across both parent-column and child-collection mutations.
- Allows API clients to enforce strict compare-and-swap semantics via `If-Match` while transparently resolving short-lived contention server-side.
- Keeps combat roll outcomes deterministic even when a transaction retries due to concurrency.

### Negative

- Adds version propagation and explicit `incrementVersion` checks to repository adapters.
- `POST /api/combat/attack` does not currently expose `ETag` or `If-Match` headers, and non-idempotent HTTP retries still require edge idempotency keys in future work.

## Implementation

Implemented by [`V8__add_optimistic_lock_versions.sql`](../../src/main/resources/db/migration/V8__add_optimistic_lock_versions.sql), [`CharacterEntity`](../../src/main/java/com/themis/engine/infrastructure/CharacterEntity.java), [`EncounterEntity`](../../src/main/java/com/themis/engine/infrastructure/EncounterEntity.java), [`PostgresCharacterRepositoryAdapter`](../../src/main/java/com/themis/engine/infrastructure/PostgresCharacterRepositoryAdapter.java), [`PostgresEncounterRepositoryAdapter`](../../src/main/java/com/themis/engine/infrastructure/PostgresEncounterRepositoryAdapter.java), [`IfMatchHeaderParser`](../../src/main/java/com/themis/engine/api/common/IfMatchHeaderParser.java), [`GlobalExceptionHandler`](../../src/main/java/com/themis/engine/api/common/error/GlobalExceptionHandler.java), [`CharacterCommandService`](../../src/main/java/com/themis/engine/application/character/CharacterCommandService.java), [`CombatCommandService`](../../src/main/java/com/themis/engine/application/combat/CombatCommandService.java), and [`EncounterCommandService`](../../src/main/java/com/themis/engine/application/encounter/EncounterCommandService.java), verified by `OptimisticLockingIntegrationTest`, `OptimisticLockingRetryIntegrationTest`, and `CombatCommandServiceRetryTest`.
