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
| Service unit tests (Mockito, repositories mocked) | Done — 52 tests |
| Error envelope + Jakarta validation messages | Done |
| OpenTelemetry trace context + `traceId` in error envelope | Done; OTLP traces exported to Tempo and viewed in Grafana in prod/Docker (disabled in local) |
| Idempotency behaviour | Done — optional `Idempotency-Key`; replay/mismatch/concurrent same-key |
| `GET /api/v1/appointments/{id}`, list by dealership/window, `DELETE` cancel | Done — read/list/cancel with idempotent cancel |
| Custom metrics + profile-aware logs | Done — AOP-recorded Micrometer metrics; readable local console, ECS JSON in prod/Docker |
| Indexes aligned to access patterns (V4 migration) | Done — verified by `SchemaIndexIntegrationTest` |
| README + full design doc in repo + AI narrative | Done — README, `docs/system-design.md`, AI narrative, demo script |
| Docker app image / video | Docker app + Compose service done; video recording pending (script ready) |
| AI context pack (`AGENTS.md` + `docs/context/`) | Added (PR #3 merged into the D2 branch) |

At the snapshot, D2 and all D3 work (idempotency, appointment read/list/cancel, observability) are implemented. D4 documentation and Docker packaging are prepared; remaining D4 work is video recording. Never push/merge to `main`; the user merges PRs after review.

## What is already implemented

- `POST /api/v1/appointments` — transactional booking with pessimistic row locks and locking-read overlap re-check.
- Idempotency: optional `Idempotency-Key`; SHA-256 request hash; same key + same hash replays; different hash → `409`. Generic `IdempotencyService` orchestrates, `BookingIdempotencyHandler` is a separate Strategy, `IdempotencyOperationExecutor` owns `@Transactional(REQUIRES_NEW)` boundaries, and the pure booking core joins the write transaction.
- `GET /api/v1/appointments/{id}` — read one appointment; `404` when missing.
- `GET /api/v1/appointments?dealershipId=&from=&to=` — appointments for a dealership that overlap the half-open `[from, to)` window, ordered by start time; all statuses are included.
- `DELETE /api/v1/appointments/{id}` — cancel (`204`); marked `CANCELLED` and frees the interval. Cancelling an already-cancelled appointment is idempotent (`204`); completed appointments return `409`.
- `GET /api/v1/dealerships/{dealershipId}/availability` — additional read-only UX endpoint for listing available candidates; not required for booking correctness.
- Service layer: interfaces in `org.pct.uss.service`, implementations in `service.impl`; controllers depend on interfaces.
- Service unit tests use Mockito and mock repository interfaces (`AppointmentServiceImplTest`, `BookingServiceImplTest`, `BookingIdempotencyHandlerTest`, `BookingCoreServiceImplTest`, `IdempotencyServiceImplTest`, `IdempotencyOperationExecutorImplTest`, `AvailabilityServiceImplTest`); repository query behavior remains covered by integration tests.
- Error envelope `{code, message, traceId, details}`; `details` is a list of `"field: message"` strings from Jakarta validation.
- Observability: AOP aspects record custom Micrometer counters/timers (booking outcomes, booking duration, availability requests/duration, idempotent replays); the `local` profile uses readable console logs, while `prod` (Docker Compose) uses ECS JSON and exports OTLP traces to Tempo, viewed through Grafana at `http://localhost:3000`; both include OTel `traceId`/`spanId` via MDC; Prometheus scrapes `/actuator/prometheus` and Grafana includes a metrics dashboard.
- `spring-boot-starter-opentelemetry` generates `traceId`/`spanId`; a client `X-Request-Id` is ignored. OTLP export is disabled locally and enabled for `prod`/Docker with Tempo; Grafana visualizes Prometheus metrics and Tempo traces.
- `V4__access_pattern_indexes.sql` aligns indexes with availability, overlap-locking and history access patterns; `SchemaIndexIntegrationTest` guards it.
- Time handling: `LocalDateTime` is UTC; do **not** set `hibernate.jdbc.time_zone` (it shifts values with `LocalDateTime`). A regression test asserts the DB value.
- Tests: **88 passing** at snapshot (23 API integration, 2 seed, 1 schema/index, 1 context, 6 domain unit, 3 metrics unit, 52 service unit).

## Additional UX endpoints

- `GET /api/v1/dealerships/{dealershipId}/availability` is intentionally retained as an **additional user-experience endpoint** so a UI can list available technicians/service bays before the user submits. It is not part of the authoritative booking path; `POST /api/v1/appointments` remains the source of truth. Do not remove it solely because it is not required for correctness.

## Next steps (planned)

1. **D4 — remaining deliverable** (next)
   - Record the demo video using [demo-script.md](../demo-script.md).
   - README, full design document, AI narrative, demo script, Dockerfile, and Compose app service are prepared.

## Deferred backlog (post-MVP)

- **Vehicle onboarding / add-vehicle feature** — separate API for a user to add their vehicle, then the frontend calls the existing booking API. Do **not** change the booking API contract. Deferred until the MVP is complete (see `DECISIONS.md` D-019).
- **User-selected service bay/technician** — if the UI wants the user to click/select a specific bay (or technician) from the availability list, extend `BookingRequest` with optional resource IDs and validate/lock/re-check them server-side. Not in the MVP.
- **Authentication + customer-scoped appointment listing** — current booking has no `userId` (customer is derived from `vehicleId`), and `GET /api/v1/appointments` is a dealership schedule/admin view. A customer "my appointments" endpoint and ownership checks require authentication (OAuth2/JWT + principal-derived `customerId`); deferred.

## Known gaps / hazards

- Idempotency uses client-assigned keys with native INSERT/UPDATE; changing the PK/constraints requires a migration and docs update.
- Integration tests use Testcontainers MySQL 8; Docker must be running. Local `GRADLE_USER_HOME` may need to be set outside `~/.gradle` in sandboxes.
- A demo appointment inserted during manual verification should be cleaned from the Compose MySQL volume before demos.
- The demo video is not recorded yet; the script is ready.
- Booking requires an existing `vehicleId`. Vehicle onboarding (add-vehicle flow) is deferred post-MVP: frontend will call an add-vehicle API and then the existing booking API; the booking API contract stays unchanged. See `DECISIONS.md` D-019.
- The booking request intentionally has no `userId`; customer identity comes from `vehicles.customer_id`. The list endpoint is dealership-scoped, not customer-scoped, and is unauthenticated; customer self-service requires auth. See `DECISIONS.md` D-030.

## Do not re-open without new evidence

See `DECISIONS.md`. Important ones: no `appointment_slots`, no Redis as correctness source, no client-supplied `traceId`, no `hibernate.jdbc.time_zone` with `LocalDateTime`, service interface + impl pattern, no custom `FieldViolation` DTO.
