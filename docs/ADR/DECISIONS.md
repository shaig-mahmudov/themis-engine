# Architecture Decision Records

This directory contains the architecture decisions for Themis Engine. Each decision has its own immutable record so it can evolve independently and be linked from code, reviews, and project documentation.

## Decision index

| ADR | Decision | Status |
| --- | --- | --- |
| [ADR-001](ADR-001-modifier-source-representation.md) | Modifier Source Representation | Resolved (Completed) |
| [ADR-002](ADR-002-armor-class-max-dexterity-bonus-capping.md) | Armor Class Max Dexterity Bonus Capping | Resolved (Completed) |
| [ADR-003](ADR-003-hit-points-tracking-structure.md) | Hit Points Tracking Structure | Accepted |
| [ADR-004](ADR-004-optimistic-locking-and-etag-preconditions.md) | Optimistic Locking, Retries, and ETag Preconditions | Accepted |
| [ADR-005](ADR-005-snapshot-redis-caching-and-rollback-eviction.md) | Deterministic Snapshot Redis Caching and Rollback Eviction | Accepted |
| [ADR-006](ADR-006-character-decomposition-explainable-stats-and-committed-events.md) | Character Decomposition, Explainable Stat Breakdowns, and Committed Domain Events | Accepted |

## Conventions

- ADR files use a three-digit sequence and a descriptive kebab-case name.
- Accepted decisions are not edited to hide earlier reasoning. Material changes should be recorded in a new ADR that supersedes the old one.
- Implementation status may be clarified in a record, but the original context, decision, and consequences should remain traceable.
