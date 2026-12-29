# Network Application Commands (Phase 2, opt-in)

Engine-neutral application command lane for authoritative net-mode host. Distinct from director `effect` commands and from movement/input ACK.

## Scope

- Public net-mode only. No mandatory ECS/ModeHost, no private game/quest code, no generic eval.
- Wire/JSON/client contract remains the Phase 1 shape (`applicationCommandRequest` / `applicationCommandResult`).
- Default host (no handler): returns `UNAVAILABLE` / `NO_HANDLER` for normal and spectator requests (no mutation, no payload echo).

## Registration

- `NetworkHost.registerApplicationCommandHandler(rules, handler)` registers once before clients/queued work.
- Rules are an immutable defensive copy: `commandType -> ApplicationCommandScope`.
- `commandType` validated by the same bounded canonical rules as wire; reserved names rejected (`effect`, `admin`, `director`).
- Scopes:
  - `CURRENT_POCKET_STEP`: commits only on an effective scheduled pocket step (not paused, not off-cadence, not quarantined).
  - `CAMPAIGN_GLOBAL`: independent of pocket pause/off-cadence, but still bound to authoritative location/policy generation.

## Admission (poll/receive path)

- Existing per-connection monotonic `requestId` + separate rate bound unchanged.
- Requires ready bound non-spectator session identity (never client-supplied actor). Spectator => `UNAVAILABLE/NO_HANDLER` (no location/body use).
- Validates client `pocketId`/`pocketGeneration` precondition against authoritative location at admission for both scopes.
- Captures authoritative location + policy generation + bound connection identity.
- Bounded queue: max 128 total, max 1 in-flight per actual connection; overflow/duplicate in-flight rejected explicitly (no mutation).
- Disconnected/closed pending entries are removed; no replay after reconnect.

## Execution (tick boundary)

- Processed only after effective world steps succeed, `hostTickCounter` incremented, and journal committed; before snapshots.
- Stable order: `playerId`, then `requestId`.
- Rechecks before prepare/commit: connection still active/non-spectator, same authoritative location/policy generation (rejects A->B->A stale), handler still valid, scope constraints satisfied.
- Stale location/policy => `STALE_LOCATION` (no detail). Other rejects use generic codes.

## Handler contract

- `prepare(context)` runs on owner tick thread only. Context is immutable (bound playerId, canonical pocketId, location/policy generation, scope, committed host tick, local tick, commandId/type/payload). No mutable host/world reference.
- Prepare must not mutate app/host/world state. Decision: `Rejected(outcomeCode,payload?)` or `Accepted(outcomeCode,payload?,commit)`.
- Outcome is validated by existing NetJson/result validation bounds before commit.
- Prepare+commit run under host `runtimeCallbackInProgress` guard (host lifecycle reentry denied) with `finally` clear.
- `commit()` is app-owned and must be atomic/all-or-nothing for its own state. Engine cannot guarantee rollback of malicious app code.
- On exception/invalid output/commit failure: generic unavailable/rejected, handler quarantined fail-closed (future calls stop), healthy movement/pockets continue. No raw payload/error in logs/result.

## Checkpoint / lifecycle

- Host checkpoint capture rejects when application handler is attached/quarantined or pending commands exist (no silent omission). Explicit persistence adapter is future work.
- Host close clears pending commands and handler state.

## Limits

- No actual persisted dedup/idempotency claim (app-owned idempotency/revisions only).
- No quest/gameplay implementation in engine.

## Wire compatibility and application receipts

The request remains opt-in: a positive increasing per-connection requestId below Long.MAX_VALUE; stable ASCII commandId (1–96 characters); lowercase commandType (1–64), with effect/admin/director namespaces reserved; canonical pocketId and generation as a precondition; opaque UTF-8 payload capped at 2048 bytes. No client-supplied actor or privilege. The host registration accepts 1–128 canonical rules, copied before any accepted or processed client. Only one application request per connection may be in flight.

Results correlate requestId + commandId and current connection epoch. ACCEPTED includes actual committedHostTick only after a successful app commit. REJECTED may carry bounded app result. UNAVAILABLE and STALE_LOCATION never carry a body or committed tick. A result is distinct from a movement ACK. The new wire lane keeps Phase 1 strict validation (unknown/duplicate fields, trailing JSON, invalid integers, malformed identifiers, oversized UTF-8 and unpaired surrogates) while preserving legacy messages. Reconnect clears the pending transport correlation. If a disconnect occurs after an application commit but before the result arrives, app code must use its own command ID/revision/idempotency logic; there is no persisted exactly-once receipt yet.
