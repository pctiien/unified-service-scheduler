# CONTEXT — current state and next work

> **Snapshot:** 2026-12-21. Verify `git log --oneline -8` and open PRs before relying on this file.
> This file is the fastest way to understand what exists and what is still missing.

## Status at a glance

| Area | Status |
|---|---|
| Gradle / Spring Boot / MySQL / Flyway wiring | Done |
| Schema + reference/demo seed | Done |
| Domain entities + repositories + availability/locking queries | Done |
| `POST /api/v1/appointments` | Done |
| `GET /api/v1/dealerships/{id}/availability` | Done — additional UX preview; not source of truth |
| Service interfaces + implementations | Done |
| Service unit tests (Mockito, repositories mocked) | Done — 39 tests |
| Error envelope + Jakarta validation messages | Done |
| OpenTelemetry trace context + `traceId` in error envelope | Done (OTLP export disabled locally) |
| Idempotency behaviour | Done — optional `Idempotency-Key`; replay/mismatch/concurrent same-key |
| `GET /appointments/{id}`, list, `DELETE` cancel | **Not yet** |
| Custom metrics + structured JSON logs | **Not yet** (tracing IDs already active) |
| Indexes aligned to access patterns (V4 migration) | Done — verified by `SchemaIndexIntegrationTest` |
| README + full design doc in repo + AI narrative | **Not yet** (D4) |
| Docker app image / video | **Not yet** |
| AI context pack (`AGENTS.md` + `docs/context/`) | Added (PR #3 merged into the D2 branch) |

At the snapshot, D2 and the service unit tests are merged into `main`; D3 idempotency is implemented. Remaining D3 work: read/list/cancel endpoints and observability. Never push/merge to `main`; the user merges PRs after review.

## What is already implemented

- `POST /api/v1/appointments` — transactional booking with pessimistic row locks and locking-read overlap re-check.
- Idempotency: optional `Idempotency-Key`; SHA-256 request hash; same key + same hash replays; different hash → `409`. Generic `IdempotencyService` orchestrates, `BookingIdempotencyHandler` is a separate Strategy, `IdempotencyTransactionService` owns `@Transactional(REQUIRES_NEW)` boundaries, and the pure booking core joins the write transaction.
- `GET /api/v1/dealerships/{dealershipId}/availability` — additional read-only UX endpoint for listing available candidates; not required for booking correctness.
- Service layer: interfaces in `org.pct.uss.service`, implementations in `service.impl`; controllers depend on interfaces.
- Service unit tests use Mockito and mock repository interfaces (`BookingIdempotencyServiceTest`, `BookingIdempotencyHandlerTest`, `BookingTransactionServiceImplTest`, `IdempotencyServiceImplTest`, `IdempotencyTransactionServiceImplTest`, `AvailabilityServiceImplTest`); repository query behavior remains covered by integration tests.
- Error envelope `{code, message, traceId, details}`; `details` is a list of `"field: message"` strings from Jakarta validation.
- `spring-boot-starter-opentelemetry` generates `traceId`/`spanId`; a client `X-Request-Id` is ignored. OTLP export is disabled locally.
- `V4__access_pattern_indexes.sql` aligns indexes with availability, overlap-locking and history access patterns; `SchemaIndexIntegrationTest` guards it.
- Time handling: `LocalDateTime` is UTC; do **not** set `hibernate.jdbc.time_zone` (it shifts values with `LocalDateTime`). A regression test asserts the DB value.
- Tests: **63 passing** at snapshot (14 API integration, 2 seed, 1 schema/index, 1 context, 6 domain unit, 39 service unit).

## Additional UX endpoints

- `GET /api/v1/dealerships/{dealershipId}/availability` is intentionally retained as an **additional user-experience endpoint** so a UI can list available technicians/service bays before the user submits. It is not part of the authoritative booking path; `POST /api/v1/appointments` remains the source of truth. Do not remove it solely because it is not required for correctness.

## Next steps (planned)

1. **D3 — remaining endpoints**
   - `GET /api/v1/appointments/{id}`
   - `GET /api/v1/appointments?dealershipId=&from=&to=`
   - `DELETE /api/v1/appointments/{id}` (status `CANCELLED`; frees the interval)
   - Service methods + tests.
2. **D3 — observability**
   - Custom counters/timers (booking outcomes, availability, replays) via `MeterRegistry`.
   - Structured JSON logging; include OTel `traceId`/`spanId` (already in MDC).
   - Keep OTLP export configurable/off for local demo.
3. **D4 — deliverables**
   - README + `AI Collaboration Narrative` (required by the challenge).
   - Place the full design document at `docs/system-design.md` (current compact summary is `SYSTEM.md`).
   - Dockerfile / Compose app service if time permits; demo script; video.

## Deferred backlog (post-MVP)

- **Vehicle onboarding / add-vehicle feature** — separate API for a user to add their vehicle, then the frontend calls the existing booking API. Do **not** change the booking API contract. Deferred until the MVP is complete (see `DECISIONS.md` D-019).
- **User-selected service bay/technician** — if the UI wants the user to click/select a specific bay (or technician) from the availability list, extend `BookingRequest` with optional resource IDs and validate/lock/re-check them server-side. Not in the MVP.

## Known gaps / hazards

- Read/list/cancel endpoints are not implemented, even though the API design mentions them.
- Idempotency uses client-assigned keys with native INSERT/UPDATE; changing the PK/constraints requires a migration and docs update.
- A separate double-booking concurrency test (two different requests on the same interval) is still planned.
- OTel trace/metrics/log export is disabled in the local profile because there is no collector.
- Integration tests use Testcontainers MySQL 8; Docker must be running. Local `GRADLE_USER_HOME` may need to be set outside `~/.gradle` in sandboxes.
- A demo appointment inserted during manual verification should be cleaned from the Compose MySQL volume before demos.
- `docs/system-design.md` is not in the repo yet; see `SYSTEM.md` for the compact design summary.
- Booking requires an existing `vehicleId`. Vehicle onboarding (add-vehicle flow) is deferred post-MVP: frontend will call an add-vehicle API and then the existing booking API; the booking API contract stays unchanged. See `DECISIONS.md` D-019.

## Do not re-open without new evidence

See `DECISIONS.md`. Important ones: no `appointment_slots`, no Redis as correctness source, no client-supplied `traceId`, no `hibernate.jdbc.time_zone` with `LocalDateTime`, service interface + impl pattern, no custom `FieldViolation` DTO.
