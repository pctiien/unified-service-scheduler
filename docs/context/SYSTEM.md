# SYSTEM — scenario, architecture, and invariants

> Compact design summary for AI agents. The full design document is at [`docs/system-design.md`](../system-design.md); decision rationale is in `DECISIONS.md`.

## Scenario

**Keyloop Scenario A — The Unified Service Scheduler (Ownership), backend.**

A customer requests a service appointment for a vehicle, service type, dealership, and start time. Before confirming, the backend must verify that **both a service bay and a qualified technician** are free for the **entire** service duration, then persist a confirmed appointment.

### Acceptance criteria

| Requirement | Implementation |
|---|---|
| Resource-constrained booking | `POST /api/v1/appointments` with vehicle, service type, dealership, start time |
| Real-time availability check | Candidate queries + row locks + locking-read overlap re-check inside the booking transaction |
| Confirmed appointment record | `appointments` row linking customer, vehicle, dealership, service type, technician, bay, interval |

### Assumptions / scope

- One vehicle belongs to one customer; one dealership owns bays and technicians. Booking identity is derived from the vehicle owner; there is no `userId` in the booking body. The list endpoint is a dealership schedule/admin view, not customer-scoped.
- Technician qualifications are many-to-many; a service type needs one qualification.
- Duration comes from `service_types.duration_minutes`; `end = start + duration`.
- Intervals are half-open `[start, end)`; **back-to-back bookings are allowed**.
- **Any start minute is accepted** (e.g. 10:20); no fixed slot grid.
- **Vehicle onboarding is deferred (post-MVP):** customers and vehicles are assumed pre-registered for the MVP. Booking requires an existing `vehicleId`; the add-vehicle flow will be a separate API called by the frontend before booking. The booking API contract stays unchanged.
- Times are stored in UTC; API input is ISO-8601 with offset.
- Authentication, payments, notifications, opening hours, multi-day service, rescheduling, real UI, and customer-scoped appointment listing are out of scope. Current endpoints are unauthenticated; vehicle ownership is not yet validated against a principal.

## Architecture

![Architecture](../architecture.png)

Layers (modular monolith):

```
Client / cURL / mock SPA
        │ HTTP/JSON
        ▼
REST controllers  ──►  service interfaces  ──►  service.impl  ──►  repositories  ──►  MySQL 8
                              │                      │
                              └──── domain rules ────┘
```

- **Controllers** (`api.controller`): validation, DTO mapping, OpenAPI, error handling.
- **Services**: interfaces in `service`; `@Service` + `@Transactional` in `service.impl`; controllers depend on interfaces.
- **Domain** (`domain`): JPA entities, `AppointmentStatus`, `TimeInterval` overlap rule.
- **Repositories** (`repository`): Spring Data JPA; custom JPQL for availability and pessimistic locks.
- **MySQL 8** is the system of record; InnoDB row locks provide the concurrency guarantee.
- **Flyway** owns the schema and reference/demo seed.
- **Observability**: Actuator health/prometheus, custom Micrometer metrics, profile-aware logs (readable local console, ECS JSON in prod/Docker), OpenTelemetry trace context, Grafana UI (Prometheus metrics + Tempo traces) in Docker/prod.

## Booking flow (happy path)

1. Client sends `POST /api/v1/appointments` with `vehicleId`, `serviceTypeId`, `dealershipId`, `startTime` (ISO-8601 with offset).
2. Controller validates the request and calls `BookingService.book(BookingCommand)`; the idempotency key was moved into the command from the optional header. The bean is `BookingServiceImpl`.
3. `BookingServiceImpl` delegates to the generic `IdempotencyService` with the separate `BookingIdempotencyHandler` (Strategy) and translates generic idempotency conflicts into the booking conflict exception.
4. `IdempotencyService` validates the key, computes the canonical hash, and looks for an existing result in a read-only `REQUIRES_NEW` transaction (via `IdempotencyOperationExecutor`):
   - key exists + same hash → replay with `201`, no new booking;
   - key exists + different hash → `409`;
   - no key or no existing record → proceed.
5. `IdempotencyOperationExecutor` opens a `REQUIRES_NEW` write transaction:
   - `BookingIdempotencyHandler.reserve(...)` performs a native INSERT **before** resource locks; duplicate PK aborts the write;
   - `BookingIdempotencyHandler.perform(...)` calls the pure `BookingCoreService`: resolve IDs and duration, select candidates, lock technician then bay, re-check overlap, insert appointment; it joins the write transaction;
   - `BookingIdempotencyHandler.attach(...)` links the appointment id to the key with a native UPDATE;
   - commit.
6. Return `201` with the appointment snapshot.

## Idempotency

- Design patterns: marker `IdempotentCommand`, Strategy `IdempotencyHandler`, Template Method-style orchestration in `IdempotencyServiceImpl`.
- `IdempotentCommand` exposes the optional key; `BookingCommand` implements it as a record field. `BookingIdempotencyHandler` is the only class holding booking-specific idempotency mechanics (hash, lookup mapping, native reserve/attach); `BookingCoreServiceImpl` has no idempotency dependency.
- Optional `Idempotency-Key`; request hash is SHA-256 of the canonical string `v1|vehicleId|serviceTypeId|dealershipId|startTimeInstant`.
- Same key + same hash → replay the stored appointment (`201`, no new booking); same key + different hash → `409`.
- Transaction boundaries: `IdempotencyServiceImpl` is non-transactional; `IdempotencyOperationExecutorImpl` uses `@Transactional(readOnly = true, propagation = REQUIRES_NEW)` for lookups and `@Transactional(propagation = REQUIRES_NEW)` for reserve/perform/attach. `BookingCoreServiceImpl` joins the write transaction.
- The key is reserved inside the write transaction before resource locks, then `appointment_id` is attached after the appointment insert. Failed writes roll back the reservation.
- Concurrent same-key requests: primary-key uniqueness blocks the second write transaction; the loser rolls back, and the outer orchestrator re-reads the committed key in a fresh read transaction for replay/mismatch.
- `IdempotencyKeyRepository` uses native INSERT/UPDATE because the key has a client-assigned PK (JPA `save()` would take the merge path).

## Availability flow (additional UX endpoint)

`GET /api/v1/dealerships/{dealershipId}/availability?serviceTypeId=&startTime=`

- Resolve service duration and interval.
- Return active qualified technicians and active bays with no overlapping `CONFIRMED` appointment.
- This is an **additional user-experience endpoint**: a UI may use it to list available bays/technicians before the user submits. It is **not required for booking correctness**.
- It is a **read-only hint**; it reserves nothing. The authoritative check is the transactional check during booking, and a concurrent booking may still cause `409` on POST.
- User selection of a specific bay/technician is not part of the current booking contract; that is a future feature.

## Appointment read/list/cancel

- `GET /api/v1/appointments/{id}` reads one appointment; missing id is `404`.
- `GET /api/v1/appointments?dealershipId=&from=&to=` lists appointments for a dealership that overlap the half-open window `[from, to)`, ordered by appointment start time. All statuses are included.
- `DELETE /api/v1/appointments/{id}` changes a `CONFIRMED` appointment to `CANCELLED`; the interval is freed because overlap queries only consider `CONFIRMED`. Cancelling an already-cancelled appointment is idempotent (`204`); a `COMPLETED` appointment returns `409`.

## Concurrency and correctness

The double-booking risk is handled by **one transaction** per booking:

- Pessimistic `SELECT ... FOR UPDATE` on the technician row and then the bay row (fixed lock order to avoid lock-order deadlocks).
- A **locking read** for the overlap check, not a plain snapshot read (important under MySQL `REPEATABLE READ`).
- Overlap predicate: `a.start_time < :end AND a.end_time > :start`; only `CONFIRMED` rows count.
- Cancelled appointments free the interval by changing status to `CANCELLED`.
- MySQL has no exclusion constraint; correctness rests on the transaction/lock code and is verified by integration/concurrency tests.
- No `appointment_slots` table and no 15-minute grid; do not re-add them without reading `DECISIONS.md`.

## Observability

Operational commands and curl checks are in [docs/observability.md](../observability.md).

- **Metrics**: AOP (`MetricsAspect`) records booking outcomes + duration, availability requests + duration, and idempotent replay count around `@TrackBooking` / `@TrackAvailability` / `@TrackIdempotentReplay` methods. `AppointmentMetrics` is the thin registry wrapper; `IdempotencyHandler.onReplay` is the replay signal. Tags are low-cardinality (`outcome`, `available`). `/actuator/prometheus` exposes the metrics.
- **Logging profiles**: `local` uses a readable console pattern with `traceId`/`spanId`; `prod` (used by Docker Compose) uses Spring Boot ECS JSON (`logging.structured.format.console=ecs`). OTel `traceId`/`spanId` are included from MDC. Key events include booking success/conflict/validation, availability checks, idempotent replay, and cancellation.
- **Tracing/export**: OpenTelemetry trace context is active; the `prod` profile exports OTLP traces to Tempo, viewed through Grafana (`http://localhost:3000`) in Docker Compose. Prometheus scrapes `/actuator/prometheus`; Grafana provides a metrics dashboard. The `local` profile leaves trace export disabled. Current trace depth is the HTTP server span.
- **Health**: `/actuator/health` includes DB health; no customer PII or raw request bodies are logged.

## Time handling

- `LocalDateTime` fields are **UTC** values.
- API request/response uses `OffsetDateTime`/`Instant` at the boundary.
- **Do not set `hibernate.jdbc.time_zone`**. With `LocalDateTime`, that property shifted persisted values by the JVM offset; the fix and regression test are in `CONTEXT.md` / `TESTING.md`.
- JDBC URL uses `serverTimezone=UTC`; all timestamps are normalized in the application.

## Indexing

- V4 migration aligns indexes to access patterns: `technicians`/`service_bays` by `(dealership_id, active)`, resource overlap by `(resource_id, status, start_time, end_time)`, and vehicle/customer history by `(id, start_time, end_time)`.
- Dealership list uses `(dealership_id, start_time, end_time)`.
- `SchemaIndexIntegrationTest` asserts the new indexes and removal of superseded ones. Do not add/remove indexes without re-checking the access patterns.

## Technology choices (short)

| Choice | Why |
|---|---|
| Java 21 + Spring Boot 4.2.1 | Modern LTS Java + mature Spring ecosystem; project scaffold uses Boot 4 |
| Gradle wrapper 9.9.4 | Reproducible builds; Boot 4 uses the Gradle plugin |
| MySQL 8 | ACID + InnoDB row locks; chosen database; no exclusion constraint (documented trade-off) |
| Spring Data JPA + Flyway | Entity mapping + explicit, versioned schema |
| springdoc-openapi 3.3.0 | OpenAPI contract for the mocked client |
| Testcontainers 2.x | Real MySQL in integration tests (not H2) |
| OpenTelemetry | Server-generated trace/span IDs and W3C propagation |
| Docker Compose | Local MySQL/demo environment |

Boot 4 notes: use `spring-boot-starter-webmvc` (not deprecated `starter-web`); Jackson 3 is default; Testcontainers 2.x uses `testcontainers-mysql` and `testcontainers-junit-jupiter`.

## Observability

Operational commands and curl checks are in [docs/observability.md](../observability.md).

- OTel trace context creates `traceId`/`spanId`; they are in MDC and used for logs/error envelope.
- OTLP export is disabled locally; Docker/prod exports traces to Tempo, visualized with Prometheus metrics in Grafana.
- Actuator exposes `health`, `info`, `prometheus`.
- Custom metrics and profile-aware structured logging are implemented.

## Out of scope

Auth/authz, payments, notifications, opening hours, rescheduling, multi-day service, a real frontend, and production collector/deployment tuning.
