# ADR-006: Character Decomposition, Explainable Stat Breakdowns, and Committed Domain Events

**Status:** Accepted  
**Date:** 2026-12-13  

## Context

Three strategic improvements were queued in Phase 3 and Phase 6 of the architecture roadmap (`P3`):
1. `Character` had grown past 640 lines by combining ability scores, Armor Class, health/death state, equipment collections, condition lifecycles, turn actions, and single-progression spellcasting inside one class.
2. Clients consuming derived stats (AC, saves, HP, weapon attack/damage bonuses) received only final integers with no visibility into applied modifiers, suppressed duplicates/ties, or armor Dexterity cap adjustments.
3. Consumers needed an append-only combat/lifecycle audit log and real-time push updates (`text/event-stream`), without coupling domain transactions to SSE socket I/O or emitting uncommitted state on rollbacks/retries.

## Decision

1. **Internal Aggregate Decomposition Behind `Character`:**
   - Extract focused, pure-Java internal components in `com.themis.engine.domain`: `StatBlock`, `HealthState`, `EquipmentLoadout`, `EffectCollection`, and `SpellcastingCollection` (alongside `TurnState`).
   - `Character` remains the sole aggregate root and persistence/cache boundary, delegating invariants and calculations to its internal components while preserving existing public signatures, persistence entities, and Redis cache snapshot schemas (`CharacterCacheSnapshot`).
   - `SpellcastingCollection` adds keyed multi-progression storage while keeping the primary `"default"` progression backward-compatible.

2. **Single-Source-of-Truth Explainable `ModifierStack` Evaluation:**
   - Add `ModifierStack.evaluate()` returning `ModifierStackEvaluation` (`total`, `appliedModifiers`, `suppressedModifiers` classified with `SuppressionReason`: `ZERO_VALUE`, `SAME_SOURCE_DOES_NOT_STACK`, `NON_STACKING_TYPE_SUPERSEDED`).
   - `ModifierStack.getTotal()` delegates to `evaluate().total()` so numeric totals and explanations can never diverge.
   - `StatBlock.explainStat(...)` produces `StatBreakdown` snapshots exposed over `GET /api/v1/characters/{id}/stats/explain` and `GET /api/v1/characters/{id}/stats/{statType}/explain`.

3. **Transactional `AFTER_COMMIT` Domain Events, Append-Only Audit Log, and SSE:**
   - Define sealed immutable domain events under `com.themis.engine.domain.event` and outbound ports `DomainEventPublisher` and `DomainEventStore`.
   - Command services publish domain events inside their write transactions after `store.save(...)`.
   - `CommittedDomainEventProjectionListener` listens exclusively at `TransactionPhase.AFTER_COMMIT` (`fallbackExecution = false`), persists `AuditEventRecord` entries to Flyway `V10` table `domain_audit_events` inside an independent `REQUIRES_NEW` transaction, and fans out committed projections to `CommittedEventSubscriptionRegistry` backing SSE endpoints (`GET /api/v1/events/stream`, `GET /api/v1/encounters/{id}/stream`).
   - Rolled-back transactions and optimistic-lock retry attempts never emit audit records or SSE frames.

## Consequences

- `Character` shrinks from ~649 lines to a ~320-line aggregate coordinator while supporting multi-progression spellcasting and rich stat explainability without database or Redis schema breaking changes.
- All 28 ArchUnit hexagonal boundary rules remain satisfied (`domain` imports only `java..` and `domain..`; `@Service` remains restricted to `*CommandService` / `*QueryService`).
- Real-time clients receive reliable post-commit projections over authenticated SSE (`READ` scope) and can catch up deterministically using paginated audit history (`/api/v1/encounters/{id}/events`, `/api/v1/characters/{id}/events`).
