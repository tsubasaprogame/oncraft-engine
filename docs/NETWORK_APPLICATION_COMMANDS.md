# Application command transport (phase 1)

This engine-neutral, opt-in lane is separate from movement `InputFrame` and administrative director `effect` commands. It provides transport and correlation only. `NetworkHost` currently has **no application handler**, and replies `UNAVAILABLE / NO_HANDLER` to explicit ready-session requests without changing any world, quest, inventory, clock or checkpoint. A spectator gets the same unavailable result; no location metadata or request body is returned. Legacy sessions send no new messages unless an application asks for them. A legacy server may reject an unsupported new type; callers must opt in only with a compatible peer.

## Wire contract

`ApplicationCommandRequest` (`applicationCommandRequest`):

- `requestId`: positive, strictly increasing per connection, below `Long.MAX_VALUE`.
- `commandId`: stable ASCII idempotency key (1–96 characters). Different from transport sequence and request correlation. Reusing an id across reconnects has **no persisted exactly-once guarantee in phase 1**.
- `commandType`: lowercase ASCII identifier, maximum 64 characters. `effect`, `admin`, and `director` namespaces are reserved. No execution of arbitrary code or names.
- `pocketId`, `pocketGeneration`: client-supplied precondition, obtainable from an accepted `CURRENT_POCKET` event page. Neither is permission or authority. Phase 1 has no command mutation and does not resolve a stale precondition; phase 2 will validate against the server-owned location and policy generation at admission and again before commit.
- `payload`: application-owned opaque UTF-8 string, at most 2 KiB. No new actor/player ID, privilege, or scope field. The transport does not parse the application's schema.

`ApplicationCommandResult` carries the same `requestId` and `commandId`, status `ACCEPTED`, `REJECTED`, `UNAVAILABLE` or `STALE_LOCATION`, a bounded `outcomeCode`, optional application result payload, and a `committedHostTick` only for `ACCEPTED`. `UNAVAILABLE` and `STALE_LOCATION` have neither a body nor committed tick. A result is a domain outcome, not the movement transport acknowledgement. Only a future actual commit may return `ACCEPTED`.

New message types reject unknown fields, duplicate JSON keys, trailing JSON, invalid integer types, malformed identifiers, oversized UTF-8 or unpaired surrogates. Legacy JSON rules and canonical bytes remain unchanged. Session direction and completed Ready handshake are required; the new lane verifies the hello/welcome peer id against the established envelope and the server binds the caller to its connection. This is not a replacement for authentication or TLS. No credentials or raw application body are included in the unavailable response.

`NetworkClient.sendApplicationCommand(...)` is explicit, at most one pending request per connection epoch. The response must match both ids and the connection epoch; mismatches fail closed. Pending state is cleared on disconnect and request numbering restarts on reconnection. The host bounds each connection's application command rate independently; flooding does not close healthy peers. The current default handler does not queue or execute commands.

## Next phase: application-owned authority

Register a typed, allowlisted command handler with an explicit scope/policy, not a generic string evaluator. The bound host identity scopes each player; capture location and policy generations and reject stale queued work before execution. Use deterministic committed-tick ordering, validate the entire domain operation before mutation, cap queued work and results, and send results only to the requesting connection. Application-level revisions and persisted command receipts are application-owned, including group quest boards (`GroupActivity`, `QuestSession`) and shared campaign state. Capture quiescent runtime and dedup state through the existing optional checkpoint boundary. Do not mix application commands with director effects or make ECS mandatory. No handler, mutation or persistent idempotency is implemented by this phase.