# Themis Engine API Reference

**Application Version:** `0.0.1-SNAPSHOT`  
**Last Updated:** 2026-12-13

This document describes the complete HTTP contract exposed by Themis Engine across its **38 REST endpoints** (`22` Character v1/unversioned + `3` legacy deprecated unequip routes, `1` Combat, `11` Encounter, `1` Event SSE stream) plus operational and OpenAPI routes. Canonical routes are versioned under `/api/v1/**`, with `/api/**` aliases preserved for backwards compatibility.

---

## 1. Base URL, Media Types & OpenAPI

- **Default Base URL:** `http://localhost:8080`
- **Content Type:** `application/json` for all request and response bodies.
- **OpenAPI 3 / Swagger UI:**
  - OpenAPI JSON specification: `GET /v3/api-docs`
  - Interactive Swagger UI: `GET /swagger-ui.html`
  - Configured by [`OpenApiConfiguration.java`](../src/main/java/com/themis/engine/infrastructure/config/OpenApiConfiguration.java) with the `ApiKeyAuth` (`X-API-KEY`) security scheme. Enabled by default (`THEMIS_OPENAPI_ENABLED=true`).

---

## 2. Authentication, Scopes, CORS & Rate Limiting

### Authentication (`X-API-KEY`) & Scopes
All `/api/**` endpoints and `/actuator/prometheus` require the `X-API-KEY` HTTP header, validated in [`ApiKeyAuthFilter.java`](../src/main/java/com/themis/engine/infrastructure/security/ApiKeyAuthFilter.java) against SHA-256 digests in [`ApiKeyRegistry.java`](../src/main/java/com/themis/engine/infrastructure/security/ApiKeyRegistry.java) using constant-time byte comparison (`MessageDigest.isEqual`):
- **`THEMIS_API_KEY`:** Optional legacy full-access key (`keyId = "default"`, scopes `READ,WRITE,METRICS`).
- **`THEMIS_API_KEYS`:** Semicolon-separated scoped keys (`<keyId>:<secretOrSha256>:<scopes>;...`) supporting simultaneous active keys for zero-downtime rotation and pre-hashed `sha256:<64-hex>` secrets.

| Route Pattern | Access Policy | Required Scope |
| --- | --- | --- |
| `/actuator/health`, `/actuator/health/**`, `/error` | Always public (`permitAll`) | — |
| `/v3/api-docs`, `/v3/api-docs/**`, `/swagger-ui.html`, `/swagger-ui/**` | Public when `THEMIS_OPENAPI_ENABLED=true`; authenticated when `false` | `READ` or `METRICS` (when private) |
| `GET` / `HEAD` `/api/v1/**` & `/api/**` | Requires valid `X-API-KEY` (`401` if invalid/missing, `403` if missing scope) | `READ` |
| Mutating `POST` / `PUT` / `PATCH` / `DELETE` `/api/v1/**` & `/api/**` | Requires valid `X-API-KEY` | `WRITE` |
| `/actuator/prometheus` | Requires valid `X-API-KEY` | `METRICS` |

### CORS Policy & Request Correlation
Configured in [`SecurityConfiguration.java`](../src/main/java/com/themis/engine/infrastructure/security/SecurityConfiguration.java) and [`CorrelationIdFilter.java`](../src/main/java/com/themis/engine/infrastructure/security/CorrelationIdFilter.java):
- **Allowed Origins:** Explicit non-empty allowlist from `THEMIS_CORS_ALLOWED_ORIGINS` (startup fails if blank or `*`).
- **Allowed Methods:** `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, `OPTIONS`.
- **Allowed Headers:** `Content-Type`, `X-API-KEY`, `If-Match`, `X-Correlation-Id`, `Idempotency-Key`.
- **Exposed Headers:** `ETag`, `X-RateLimit-Remaining`, `X-Correlation-Id`, `Idempotent-Replayed`, `Deprecation`.
- **Credentials:** Disabled (`allowCredentials = false`), `maxAge = 3600` seconds.
- **Request Correlation (`X-Correlation-Id`):** Every request receives a correlation ID (echoing valid client-supplied `X-Correlation-Id` values matching `^[A-Za-z0-9._-]{1,128}$` or generating a UUID otherwise), returned in the `X-Correlation-Id` response header, stored in SLF4J MDC (`correlationId`), and reused in `500 Internal Server Error` `details`.

### Rate Limiting
[`RateLimitFilter.java`](../src/main/java/com/themis/engine/infrastructure/security/RateLimitFilter.java) applies a per-client-IP limit (default **100 requests per minute**, configurable via `THEMIS_RATE_LIMIT_CAPACITY` and `THEMIS_RATE_LIMIT_REFILL_PERIOD`) across all protected routes (`/api/**`, `/actuator/prometheus`, and OpenAPI routes when `THEMIS_OPENAPI_ENABLED=false`), sharing the same public exemptions as `ApiKeyAuthFilter`:
- Every rate-limited response includes `X-RateLimit-Remaining: <remainingTokens>`.
- Exceeding the limit returns `429 Too Many Requests` with `Retry-After: <seconds>` and a JSON error body.

---

## 3. Optimistic Concurrency (`ETag` / `If-Match`), Retries & Duplicate Rules

### `ETag` and `If-Match` Preconditions
- **Responses:** Character and Encounter endpoints that return a resource body (`200 OK` or `201 Created`) emit a strong `ETag` header containing the aggregate's numeric version (e.g., `ETag: "0"`), matching the `version` field in the JSON body.
- **Conditional Mutations:** All mutating Character and Encounter endpoints (including `DELETE /api/characters/{id}` and `DELETE /api/encounters/{id}`, excluding `POST /api/characters` and `POST /api/encounters`) accept an optional `If-Match` request header parsed by [`IfMatchHeaderParser.java`](../src/main/java/com/themis/engine/api/common/IfMatchHeaderParser.java):
  - Accepted formats: `"2"`, `W/"2"`, `2`, or `*` (treated as unconditional).
  - Negative or non-numeric values return `400 Bad Request`.
  - If the header specifies a version that does not match the current database version, the request fails immediately with `412 Precondition Failed`.
- **Combat endpoint note:** `POST /api/combat/attack` does **not** emit an `ETag` header and does **not** accept `If-Match`.

### Server-Side Retries & Client Retry / Idempotency Semantics
All three application command services (`CharacterCommandService`, `CombatCommandService`, `EncounterCommandService`) use `@Retryable` for transient JPA optimistic-locking failures (`OptimisticLockingFailureException`, `ObjectOptimisticLockingFailureException`, `OptimisticLockException`):
- **Retry Policy:** Up to **3 attempts** with exponential backoff (`50ms` initial delay, `100ms` max delay, `2.0x` multiplier).
- **Deterministic Roll Replay:** `CombatCommandService` (`resolveAttack`) and `EncounterCommandService` (`startEncounter`) record generated random rolls in Spring's `RetryContext` (`ReplayingRandom`) and replay them on retry so a conflicted attack or initiative roll produces the same sequence instead of rerolling.
- **Exhausted Retries:** Returns `409 Conflict` (`"The resource was modified by another request. Reload the latest state and retry."`).

### HTTP `Idempotency-Key` Deduplication & Retry Safety
[`IdempotencyFilter.java`](../src/main/java/com/themis/engine/infrastructure/security/IdempotencyFilter.java) enforces safe retries on any `POST /api/**` or `POST /api/v1/**` mutation when the caller supplies an `Idempotency-Key` header (`1`–`128` characters matching `[A-Za-z0-9._:-]`):
- Entries are scoped by `(keyId, method, path, Idempotency-Key)` and bound to a SHA-256 fingerprint of `(method, path, query/parameters, body)`.
- **Successful `2xx` Replay:** Subsequent retries with the same `Idempotency-Key` and matching request replay the stored HTTP status, body, `ETag`, and `Content-Type` with `Idempotent-Replayed: true`.
- **Conflicts:** Reusing an active key with a different payload/query returns `409 Conflict`; concurrent duplicate requests while the original is still executing return `409 Conflict`. Non-`2xx` responses release the key so corrected requests can retry.

**Client retry safety by operation category:**

| Operation Category | Safe to Retry Automatically? | Notes |
| --- | --- | --- |
| `GET /api/v1/characters`, `GET /api/v1/characters/{id}`, `GET /api/v1/encounters`, `GET /api/v1/encounters/{id}` | Yes | Read-only. |
| Upsert-by-ID (`equip-item`, `equip-weapon`, `equip-armor`, `apply-condition`, `configureSpellcasting`) | Yes (with `If-Match` or `Idempotency-Key`) | Re-applying the same ID replaces the existing entry rather than duplicating it. |
| Removal / Deletion (`DELETE .../items\|weapons\|armors\|conditions`, `DELETE /characters/{id}`, `DELETE /encounters/{id}`) | Yes (with `If-Match` or expecting `404` on already-deleted aggregates) | Unequipping/removing a missing sub-item ID is a no-op that preserves the existing aggregate `version`/`ETag` without writing to the database; deleting a missing aggregate returns `404`. |
| State-advancing mutations (`damage`, `heal`, `consume-action`, `consume-slot`, `start-turn`, `rest`, `POST .../next-turn`, `POST /api/v1/combat/attack`) | **Yes with `Idempotency-Key`** (or `If-Match` where supported) | Supply `Idempotency-Key` on `POST` mutations so network retries replay the first `2xx` outcome without applying damage, advancing turns, or consuming actions/slots twice. |

### Duplicate ID Behavior
- **`POST /api/characters`:** Creating a character with an existing `id` returns `409 Conflict` (`ResourceAlreadyExistsException`).
- **`POST /api/encounters/{id}/participants`:** Adding a participant with a `combatantId` already present in the encounter returns `400 Bad Request` (`IllegalArgumentException`).
- **Equipment & Conditions:** Equipping an item/weapon/armor or applying a condition whose `id` already exists on the character replaces the prior entry and updates its modifiers cleanly.

---

## 4. Endpoint Inventory

### 4.1 Characters (`/api/v1/characters` and `/api/characters`) — 25 Endpoints (22 Current + 3 Legacy)

Current character endpoints live in [`CharacterController.java`](../src/main/java/com/themis/engine/api/character/CharacterController.java) (mapped under both `/api/v1/characters` and `/api/characters`). The 3 deprecated `POST /unequip-*` routes live in [`LegacyCharacterController.java`](../src/main/java/com/themis/engine/api/character/LegacyCharacterController.java) (exposed only on `/api/characters`, never `/api/v1/characters`, and emitting `Deprecation: true`). Responses return [`CharacterResponse`](../src/main/java/com/themis/engine/api/character/response/CharacterResponse.java) (plus `ETag`) unless noted otherwise.

| Method | Path | Query Params / Body | `If-Match` | Success Status | Key Error Statuses |
| --- | --- | --- | --- | --- | --- |
| `POST` | `/api/v1/characters` | Body: `CreateCharacterRequest` | No | `201 Created` | `400`, `409` (duplicate ID) |
| `GET` | `/api/v1/characters` | Query: `name` (optional, max 255), `page` (default `0`), `size` (`1`–`100`, default `20`) | No | `200 OK` (`PagedResponse<CharacterResponse>`) | `400` |
| `GET` | `/api/v1/characters/{id}` | — | No | `200 OK` | `400`, `404` |
| `GET` | `/api/v1/characters/{id}/stats/explain` | — | No | `200 OK` (`Map<StatType, StatBreakdownResponse>`) | `400`, `404` |
| `GET` | `/api/v1/characters/{id}/stats/{statType}/explain` | Query: `weaponId` (optional, max 255; supported for `ATTACK_ROLL` / `DAMAGE_ROLL`) | No | `200 OK` (`StatBreakdownResponse`) | `400`, `404` |
| `GET` | `/api/v1/characters/{id}/events` | Query: `page` (default `0`), `size` (`1`–`100`, default `20`) | No | `200 OK` (`PagedResponse<AuditEventResponse>`) | `400`, `404` |
| `DELETE` | `/api/characters/{id}` | — | Optional | `204 No Content` (no body) | `400`, `404`, `409` (active/pending encounter or lock conflict), `412` |
| `POST` | `/api/characters/{id}/equip-item` | Body: `EquipItemRequest` | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/unequip-item` *(deprecated)* | Query: `itemId` (not blank) | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `DELETE` | `/api/characters/{id}/items/{itemId}` | Path: `itemId` | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/equip-weapon` | Body: `EquipWeaponRequest` | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/unequip-weapon` *(deprecated)* | Query: `weaponId` (not blank) | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `DELETE` | `/api/characters/{id}/weapons/{weaponId}` | Path: `weaponId` | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/equip-armor` | Body: `EquipArmorRequest` | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/unequip-armor` *(deprecated)* | Query: `armorId` (not blank) | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `DELETE` | `/api/characters/{id}/armors/{armorId}` | Path: `armorId` | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/apply-condition` | Body: `ApplyConditionRequest` | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `DELETE` | `/api/characters/{id}/conditions/{conditionId}` | Path: `conditionId` | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/rest` | — | Optional | `200 OK` | `400` (if dead), `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/damage` | Query: `amount` (`>= 0`) | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/heal` | Query: `amount` (`>= 0`) | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/start-turn` | — | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/consume-action` | Query: `type` (`ActionType`) | Optional | `200 OK` | `400` (`ActionNotAvailableException` or unconscious/dead), `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/spellcasting` | Body: `ConfigureSpellcastingRequest` | Optional | `200 OK` | `400`, `404`, `409`, `412` |
| `POST` | `/api/characters/{id}/spellcasting/consume-slot` | Query: `spellLevel` (`0`–`9`) | Optional | `200 OK` | `400` (no feature / no slots / unconscious/dead), `404`, `409`, `412` |

### 4.2 Combat (`/api/v1/combat` and `/api/combat`) — 1 Endpoint

Implemented in [`CombatController.java`](../src/main/java/com/themis/engine/api/combat/CombatController.java).

| Method | Path | Body | `If-Match` | Success Status | Key Error Statuses |
| --- | --- | --- | --- | --- | --- |
| `POST` | `/api/v1/combat/attack` | `ResolveAttackRequest` (optional `encounterId`) | No (supports `Idempotency-Key`) | `200 OK` (`AttackResponse`) | `400` (validation, weapon not equipped, unconscious/dead, standard action unavailable, out-of-turn or non-active/non-member `encounterId`), `404` (attacker, target, or encounter missing), `409` |

### 4.3 Encounters (`/api/v1/encounters` and `/api/encounters`) — 11 Endpoints

Implemented in [`EncounterController.java`](../src/main/java/com/themis/engine/api/encounter/EncounterController.java). Encounter IDs are server-generated UUIDs. Responses return [`EncounterResponse`](../src/main/java/com/themis/engine/api/encounter/response/EncounterResponse.java) (plus `ETag`) unless noted otherwise.

| Method | Path | Body / Query | `If-Match` | Success Status | Key Error Statuses |
| --- | --- | --- | --- | --- | --- |
| `POST` | `/api/v1/encounters` | Body: `CreateEncounterRequest` | No | `201 Created` | `400` |
| `GET` | `/api/v1/encounters` | Query: `status` (optional `EncounterStatus`), `page` (default `0`), `size` (`1`–`100`, default `20`) | No | `200 OK` (`PagedResponse<EncounterResponse>`) | `400` |
| `GET` | `/api/v1/encounters/{id}` | — | No | `200 OK` | `400`, `404` |
| `GET` | `/api/v1/encounters/{id}/events` | Query: `page` (default `0`), `size` (`1`–`100`, default `20`) | No | `200 OK` (`PagedResponse<AuditEventResponse>`) | `400`, `404` |
| `GET` | `/api/v1/encounters/{id}/stream` | `Accept: text/event-stream` | No | `200 OK` (`SseEmitter` streaming `AuditEventResponse` after commit) | `400`, `404`, `409` (subscriber limit) |
| `DELETE` | `/api/encounters/{id}` | — | Optional | `204 No Content` (no body) | `400`, `404`, `409`, `412` |
| `POST` | `/api/encounters/{id}/participants` | `AddParticipantRequest` | Optional | `200 OK` | `400` (not `PENDING`, duplicate `combatantId`, missing non-character `name`), `404` (encounter or `CHARACTER` missing), `409`, `412` |
| `DELETE` | `/api/encounters/{id}/participants/{combatantId}` | — | Optional | `200 OK` | `400` (`COMPLETED` encounter), `404` (encounter or participant missing), `409`, `412` (removing the final participant from an `ACTIVE` encounter auto-completes it to `COMPLETED`) |
| `POST` | `/api/encounters/{id}/start` | Optional `StartEncounterRequest` | Optional | `200 OK` | `400` (not `PENDING`, empty participants, invalid manual roll), `404`, `409`, `412` |
| `POST` | `/api/encounters/{id}/next-turn` | — | Optional | `200 OK` | `400` (not `ACTIVE`), `404`, `409`, `412` |
| `POST` | `/api/encounters/{id}/end` | — | Optional | `200 OK` | `400` (already `COMPLETED`), `404`, `409`, `412` |

### 4.4 Real-Time Committed Event Stream (`/api/v1/events` and `/api/events`) — 1 Endpoint

Implemented in [`EventStreamController.java`](../src/main/java/com/themis/engine/api/event/EventStreamController.java).

| Method | Path | Query Params | `If-Match` | Success Status | Key Error Statuses |
| --- | --- | --- | --- | --- | --- |
| `GET` | `/api/v1/events/stream` | Query: `encounterId` (optional), `characterId` (optional) | No | `200 OK` (`text/event-stream`, initial `connected` frame followed by committed `AuditEventResponse` frames) | `400`, `409` (subscriber limit) |

---

## 5. Request & Response Contracts

### Shared Modifier Schema (`ModifierDto` & `ModifierSourceDto`)

All equipment, weapon, armor, and condition `modifiers` maps use `Map<StatType, List<ModifierDto>>`.

```json
{
  "ARMOR_CLASS": [
    {
      "value": 2,
      "type": "DEFLECTION",
      "source": {
        "id": "ring-prot-2",
        "name": "Ring of Protection +2",
        "type": "ITEM"
      }
    }
  ]
}
```

Constraints:
- `ModifierDto`: `value` (`int`, `-1000`–`1000`), `type` (`@NotNull ModifierType`), `source` (`@NotNull @Valid ModifierSourceDto`).
- `ModifierSourceDto`: `id` (`@NotBlank @Size(max = 255)`), `name` (`@NotBlank @Size(max = 255)`), `type` (`@NotNull SourceType`).

### Character Requests

#### `CreateCharacterRequest`
```json
{
  "id": "valeros-1",
  "name": "Valeros",
  "level": 3,
  "baseStr": 16,
  "baseDex": 14,
  "baseCon": 14,
  "baseInt": 10,
  "baseWis": 10,
  "baseCha": 10,
  "baseHitPoints": 24,
  "baseAttackBonus": 3,
  "baseFortitude": 3,
  "baseReflex": 1,
  "baseWill": 1
}
```
Validation: `id`, `name` `@NotBlank @Size(max = 255)`; `level` `1`–`40`; `baseStr`–`baseCha` `1`–`100`; `baseHitPoints` `1`–`10000`; `baseAttackBonus`, `baseFortitude`, `baseReflex`, `baseWill` `0`–`100`.

#### `EquipItemRequest`
```json
{
  "id": "belt-str-2",
  "name": "Belt of Giant Strength +2",
  "modifiers": {
    "STRENGTH": [
      {
        "value": 2,
        "type": "ENHANCEMENT",
        "source": { "id": "belt-str-2", "name": "Belt of Giant Strength +2", "type": "ITEM" }
      }
    ]
  }
}
```
Validation: `id`, `name` `@NotBlank @Size(max = 255)`; `modifiers` map (`max = 32` entries, each list `max = 64`) validates non-null `StatType`, non-null list, and non-null `@Valid ModifierDto` elements (top-level `modifiers` map may be null or empty).

#### `EquipWeaponRequest`
```json
{
  "id": "longsword-1",
  "name": "Flaming Longsword +1",
  "type": "MELEE",
  "modifiers": {
    "ATTACK_ROLL": [
      {
        "value": 1,
        "type": "ENHANCEMENT",
        "source": { "id": "longsword-1", "name": "Flaming Longsword +1", "type": "ITEM" }
      }
    ],
    "DAMAGE_ROLL": [
      {
        "value": 1,
        "type": "ENHANCEMENT",
        "source": { "id": "longsword-1", "name": "Flaming Longsword +1", "type": "ITEM" }
      }
    ]
  },
  "damageRoll": "1d8",
  "criticalThreatMin": 19,
  "criticalMultiplier": 2
}
```
Validation: `id`, `name` `@NotBlank @Size(max = 255)`; `type` `@NotNull WeaponType` (`MELEE`, `RANGED`, `FINESSE`); `modifiers` (`max = 32` stats, `max = 64` per stat); `damageRoll` `@NotBlank @Size(max = 50)` matching `^\s*(?:[1-9]\d*)?\s*d\s*[1-9]\d*(?:\s*[+-]\s*\d+)?\s*$` (domain limits: `1`–`100` dice, `1`–`1000` sides, `|modifier| <= 10000`); `criticalThreatMin` `15`–`20`; `criticalMultiplier` `2`–`10`.

#### `EquipArmorRequest`
```json
{
  "id": "chain-shirt",
  "name": "Chain Shirt",
  "modifiers": {
    "ARMOR_CLASS": [
      {
        "value": 4,
        "type": "ARMOR",
        "source": { "id": "chain-shirt", "name": "Chain Shirt", "type": "ITEM" }
      }
    ]
  },
  "maxDexterityBonus": 4
}
```
Validation: `id`, `name` `@NotBlank @Size(max = 255)`; `modifiers` (`max = 32` stats, `max = 64` per stat); `maxDexterityBonus` nullable (`0`–`100` when provided).

#### `ApplyConditionRequest`
```json
{
  "id": "shaken-1",
  "name": "Shaken",
  "modifiers": {
    "ATTACK_ROLL": [
      {
        "value": -2,
        "type": "UNTYPED",
        "source": { "id": "shaken-1", "name": "Shaken", "type": "CONDITION" }
      }
    ]
  },
  "durationRounds": 3,
  "stackingGroup": "fear"
}
```
Validation: `id`, `name` `@NotBlank @Size(max = 255)`; `modifiers` (`max = 32` stats, `max = 64` per stat); `durationRounds` nullable (`1`–`10000` when provided); `stackingGroup` optional (`max = 255`). Note: the domain `Condition` record normalizes modifier sources to `SourceType.CONDITION` using `stackingGroup` (if non-blank) or `id`/`name`.

#### `ConfigureSpellcastingRequest`
```json
{
  "casterLevel": 5,
  "castingAttribute": "INTELLIGENCE",
  "maxSlots": [4, 3, 2, 1, 0, 0, 0, 0, 0, 0]
}
```
Validation: `casterLevel` `1`–`40`; `castingAttribute` `@NotBlank @Size(max = 50)` (parsed case-insensitively to a core ability `StatType`); `maxSlots` `@NotNull @Size(min = 10, max = 10)` with non-null entries `0`–`100` (levels `0` through `9`).

### Character Response (`CharacterResponse`)

```json
{
  "id": "valeros-1",
  "name": "Valeros",
  "level": 3,
  "version": 1,
  "attributes": {
    "STRENGTH": { "score": 16, "modifier": 3 },
    "DEXTERITY": { "score": 14, "modifier": 2 },
    "CONSTITUTION": { "score": 14, "modifier": 2 },
    "INTELLIGENCE": { "score": 10, "modifier": 0 },
    "WISDOM": { "score": 10, "modifier": 0 },
    "CHARISMA": { "score": 10, "modifier": 0 }
  },
  "armorClass": 16,
  "baseAttackBonus": 3,
  "maxHitPoints": 30,
  "currentHitPoints": 30,
  "currentDamage": 0,
  "fortitudeSave": 5,
  "reflexSave": 3,
  "willSave": 1,
  "equippedItems": [],
  "equippedWeapons": [],
  "equippedArmors": [],
  "activeConditions": [],
  "spellcasting": null,
  "turnState": {
    "standardUsed": false,
    "moveUsed": false,
    "swiftUsed": false
  },
  "isConscious": true,
  "isDead": false
}
```
When `spellcasting` is configured, it contains `{ "casterLevel": 5, "castingAttribute": "INTELLIGENCE", "maxSlots": [...], "remainingSlots": [...], "spellSaveDcs": [...] }` (length-10 arrays indexed `0`–`9`).

### Combat Request & Response

#### `ResolveAttackRequest`
```json
{
  "attackerId": "valeros-1",
  "targetId": "goblin-1",
  "weaponId": "longsword-1",
  "d20Roll": 19,
  "encounterId": "550e8400-e29b-41d4-a716-446655440000"
}
```
Validation: `attackerId`, `targetId`, `weaponId` `@NotBlank @Size(max = 255)`; `d20Roll` optional (`1`–`20`; when omitted, the server rolls `1d20` using `RandomGenerator`); `encounterId` optional (non-blank if present, max `255`; when supplied, verifies the encounter is `ACTIVE`, both combatants are `CHARACTER` participants, and `attackerId` is the active turn participant). Combat persistence saves combatants in canonical ID order and retries transient optimistic/pessimistic lock conflicts (`409 Conflict` if exhausted).

#### `AttackResponse`
```json
{
  "isHit": true,
  "isCritical": false,
  "attackRoll": 26,
  "confirmationRoll": 15,
  "damageDealt": 8,
  "description": "Valeros hit Goblin with a roll of 19 (total 26 vs AC 15) for 8 damage."
}
```

### Encounter Requests & Response

#### `CreateEncounterRequest`
```json
{
  "name": "Goblin Ambush"
}
```

#### `AddParticipantRequest`
```json
{
  "combatantId": "valeros-1",
  "combatantType": "CHARACTER",
  "name": "Ignored for CHARACTER",
  "dexterityModifier": null
}
```
- For `CHARACTER`: `name` and `dexterityModifier` are looked up from `CharacterStore` (missing character returns `404`).
- For `LAIR_ACTION` or `ENVIRONMENT`: `name` must be non-blank (`400` otherwise); `dexterityModifier` defaults to `0` if `null`.

#### `StartEncounterRequest` (Body Optional)
```json
{
  "manualRolls": {
    "valeros-1": 18,
    "lair-trap": 10
  }
}
```
Validation: map size `max = 256`, map keys `@NotBlank @Size(max = 255)`, values `@NotNull @Min(1) @Max(20)`. Participants omitted from `manualRolls` roll `1d20` automatically.

#### `EncounterResponse`
```json
{
  "id": "550e8400-e29b-41d4-a716-446655440000",
  "version": 2,
  "name": "Goblin Ambush",
  "status": "ACTIVE",
  "currentRound": 1,
  "activeParticipantIndex": 0,
  "participants": [
    {
      "combatantId": "valeros-1",
      "combatantType": "CHARACTER",
      "name": "Valeros",
      "initiativeRoll": 18,
      "initiativeTotal": 20,
      "dexterityModifier": 2
    }
  ],
  "activeParticipant": {
    "combatantId": "valeros-1",
    "combatantType": "CHARACTER",
    "name": "Valeros",
    "initiativeRoll": 18,
    "initiativeTotal": 20,
    "dexterityModifier": 2
  }
}
```

---

## 6. Domain Enum Reference

| Enum | Values |
| --- | --- |
| `StatType` | `STRENGTH`, `DEXTERITY`, `CONSTITUTION`, `INTELLIGENCE`, `WISDOM`, `CHARISMA`, `FORTITUDE`, `REFLEX`, `WILL`, `ARMOR_CLASS`, `BASE_ATTACK_BONUS`, `ATTACK_ROLL`, `DAMAGE_ROLL`, `HIT_POINTS` |
| `ModifierType` | **Stackable:** `DODGE`, `UNTYPED`<br>**Non-stackable:** `ARMOR`, `SHIELD`, `DEXTERITY`, `SIZE`, `NATURAL_ARMOR`, `DEFLECTION`, `ENHANCEMENT`, `MORALE`, `LUCK`, `SACRED`, `PROFANE`, `INSIGHT`, `RESISTANCE`, `ALCHEMICAL` |
| `SourceType` | `ITEM`, `SPELL`, `CONDITION`, `FEAT`, `RACIAL`, `TRAIT`, `GENERIC` |
| `WeaponType` | `MELEE`, `RANGED`, `FINESSE` |
| `ActionType` | `STANDARD`, `MOVE`, `SWIFT`, `FREE`, `FULL_ROUND` |
| `CombatantType` | `CHARACTER`, `LAIR_ACTION`, `ENVIRONMENT` |
| `EncounterStatus` | `PENDING`, `ACTIVE`, `COMPLETED` |
| `SuppressionReason` | `ZERO_VALUE`, `SAME_SOURCE_DOES_NOT_STACK`, `NON_STACKING_TYPE_SUPERSEDED` |
| `DomainEventType` | `CHARACTER_DAMAGED`, `CHARACTER_HEALED`, `CHARACTER_RESTED`, `CONDITION_APPLIED`, `CONDITION_EXPIRED`, `ATTACK_RESOLVED`, `ENCOUNTER_STARTED`, `TURN_ADVANCED`, `ENCOUNTER_COMPLETED` |

---

## 7. Error Response Contract

All REST errors from [`GlobalExceptionHandler.java`](../src/main/java/com/themis/engine/api/common/error/GlobalExceptionHandler.java) and security filters use the same structured JSON schema ([`ErrorResponse.java`](../src/main/java/com/themis/engine/api/common/error/ErrorResponse.java)):

```json
{
  "timestamp": "2026-12-11T00:15:00.123456",
  "status": 400,
  "error": "Validation Failed",
  "message": "Input validation failed for request body",
  "details": [
    "baseStr: Base Strength must be at least 1"
  ],
  "fieldErrors": {
    "baseStr": "Base Strength must be at least 1"
  }
}
```

| HTTP Status | Trigger Conditions | Notes |
| --- | --- | --- |
| `400 Bad Request` | Bean validation (`MethodArgumentNotValidException`, `HandlerMethodValidationException`, `ConstraintViolationException`), malformed JSON, missing/mistyped query params, malformed `If-Match`, `ActionNotAvailableException`, `IllegalArgumentException`, `IllegalStateException` | Populates `fieldErrors` for validation/parameter errors; `ActionNotAvailableException` sets `error = "Action Not Available"` and `details = ["actionType=..."]`. |
| `401 Unauthorized` | Missing or invalid `X-API-KEY` header | Returned by `ApiKeyAuthFilter`. |
| `403 Forbidden` | Valid `X-API-KEY` lacks required scope (`READ`, `WRITE`, or `METRICS`) | Returned by `SecurityConfiguration` `accessDeniedHandler`. |
| `404 Not Found` | `ResourceNotFoundException` or missing aggregate (`Optional.empty()`) | Note: `GET`/`DELETE` and `CharacterController` empty `Optional`s return `404` with empty body; `ResourceNotFoundException` (combat/encounter commands) returns `ErrorResponse`. |
| `409 Conflict` | `ResourceAlreadyExistsException`, `ResourceConflictException` (e.g., deleting a character in a pending/active encounter), `DataIntegrityViolationException`, exhausted optimistic-lock retries (`OptimisticLockingFailureException`, `ObjectOptimisticLockingFailureException`, `OptimisticLockException`) | — |
| `412 Precondition Failed` | `PreconditionFailedException` (`If-Match` version does not match current aggregate version) | Message includes expected vs. actual version. |
| `429 Too Many Requests` | Client IP exceeds configured rate limit (default `100` requests/minute) on protected routes | Includes `Retry-After` and `X-RateLimit-Remaining: 0` headers. |
| `500 Internal Server Error` | Unhandled server exception | Logs full stack trace with the active `correlationId` (`X-Correlation-Id`); returns sanitized message and `details: ["correlationId=<id>"]`. |
