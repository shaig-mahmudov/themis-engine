# ADR-005: Deterministic Snapshot Redis Caching and Rollback Eviction

## Status

Accepted

## Context

Earlier iterations serialized `Character` domain objects into Redis using `JdkSerializationRedisSerializer` and later generic Jackson polymorphic typing. Both approaches introduced fragility:

1. Serializing mutable domain aggregates directly with permissive type metadata risks deserialization vulnerabilities (`LaissezFaireSubtypeValidator`) and accidentally treats computed getters as fields.
2. Command services that read from a cached `@Cacheable` method can act on stale aggregate state under concurrent writes or trigger false version conflicts.
3. When a Spring-managed `@Transactional` write fails (for example, on an optimistic-lock conflict) and rolls back, a `transactionAware()` Redis cache does not discard stale entries written by another node unless evicted immediately outside the rolled-back transaction buffer.
4. Eager `@OneToMany` collection fetching on `CharacterEntity` risked `MultipleBagFetchException` and Cartesian product queries.

## Decision

1. **Immutable Snapshot Serializers:** Serialize `Character` and `Encounter` cache entries in Redis using explicit, flat snapshot records (`CharacterCacheSnapshot` inside `CharacterCacheSerializer`, `EncounterCacheSnapshot` inside `EncounterCacheSerializer`) with no Jackson/Redis annotations on domain types and no permissive polymorphic type validator.
2. **Transaction-Aware Cache Manager:** Configure `RedisCacheManager` (`RedisConfiguration`) with `.transactionAware()`, `60`-minute TTL, versioned key prefix `themis:cache:v1:<cacheName>:`, and `disableCachingNullValues()` for the `characters` and `encounters` caches.
3. **Read vs. Authoritative Write Paths:** Expose separate port methods on `CharacterStore` and `EncounterStore`:
   - `findById(id)` is `@Cacheable` and used by `*QueryService` read endpoints.
   - `findFreshById(id)` bypasses the cache and loads authoritative database state inside the transaction for `*CommandService` write paths.
4. **Immediate Rollback Eviction:** On `OptimisticLockingFailureException` or `OptimisticLockException` in `save(...)`, repository adapters unwrap `TransactionAwareCacheDecorator` to call `getTargetCache().evict(id)` immediately so cache invalidation executes even when the Spring transaction rolls back.
5. **Lazy Batched & Entity-Graph Collection Fetching:** Configure `FetchType.LAZY` with `@BatchSize(size = 32)` on `CharacterEntity` child collections (and `@EntityGraph(attributePaths = "participants")` on `EncounterJpaRepository.findById`) alongside `spring.jpa.open-in-view: false`.

## Consequences

### Positive

- Domain aggregates remain free of Jackson and Redis serialization annotations.
- Eliminates polymorphic deserialization risks and computed-getter serialization drift.
- Write paths always mutate authoritative PostgreSQL state, and optimistic-lock rollbacks never leave stale entries pinned in Redis.
- Avoids Hibernate Cartesian products while keeping all aggregate data loaded within the service transaction.

### Negative

- Adding new persisted fields to `Character` or `Encounter` requires updating the corresponding cache snapshot record and serializer.
- Cache entries from earlier schema versions must be flushed or allowed to expire after incompatible snapshot changes.

## Implementation

Implemented by [`RedisConfiguration`](../../src/main/java/com/themis/engine/infrastructure/RedisConfiguration.java), [`CharacterCacheSerializer`](../../src/main/java/com/themis/engine/infrastructure/CharacterCacheSerializer.java), [`EncounterCacheSerializer`](../../src/main/java/com/themis/engine/infrastructure/EncounterCacheSerializer.java), [`PostgresCharacterRepositoryAdapter`](../../src/main/java/com/themis/engine/infrastructure/PostgresCharacterRepositoryAdapter.java), [`PostgresEncounterRepositoryAdapter`](../../src/main/java/com/themis/engine/infrastructure/PostgresEncounterRepositoryAdapter.java), [`CharacterEntity`](../../src/main/java/com/themis/engine/infrastructure/CharacterEntity.java), and [`EncounterEntity`](../../src/main/java/com/themis/engine/infrastructure/EncounterEntity.java), verified by `RedisCacheSerializationTest`, `TransactionAwareCacheEvictionTest`, and `RedisIntegrationTest`.
