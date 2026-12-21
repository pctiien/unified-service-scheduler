# Unified Service Scheduler

Backend implementation of **Keyloop Technical Challenge — Scenario A: The Unified Service Scheduler (Ownership)**.

A customer requests a service appointment for a vehicle, service type, dealership, and start time. Before confirming, the service verifies that **both a service bay and a qualified technician** are free for the entire service duration, then persists the confirmed appointment. Concurrent requests cannot double-book a technician or bay.

## Features

- **Transactional booking** with pessimistic row locks and a locking-read overlap re-check.
- **Real-time availability preview** for qualified technicians and free service bays.
- **Idempotent booking** with an optional client-generated `Idempotency-Key`.
- **Appointment read/list/cancel** APIs; cancellation frees the interval.
- **Observability**: Micrometer metrics recorded by AOP, profile-aware logs (readable console locally; ECS JSON in prod/Docker), Actuator health, OpenTelemetry trace IDs, and Grafana UI with Prometheus metrics and Tempo traces in Docker.
- **MySQL 8 + Flyway** schema, reference data, and demo seed.
- **88 automated tests** against a real MySQL 8 Testcontainer.

## Architecture

![System architecture](docs/architecture.png)

The service is a layered modular monolith: Spring MVC controllers → application services → domain rules/repositories → MySQL 8. MySQL is the system of record and the coordination point for concurrency. See the [System Design Document](docs/system-design.md) for the full design and trade-offs, and [ERD](docs/erd.png) for the data model.

### Key design points

- **No double-booking:** the booking transaction selects read-only candidates, locks the selected technician then the selected bay (`SELECT ... FOR UPDATE`, fixed order), re-checks overlap with a locking read, and only then inserts the appointment.
- **Intervals are half-open** `[start, end)`: back-to-back bookings are allowed, and any start minute (for example `10:20`) is valid.
- **Idempotency:** a key with the same request hash replays the original appointment (`201`); the same key with a different payload returns `409`. Idempotency rows are written with native SQL because the key is a client-assigned primary key.
- **Cancellation is status-based:** `CANCELLED` rows no longer participate in overlap checks, so the interval is immediately free; the history row is retained.
- **Availability is a preview, not a reservation:** it is read-only and may become stale; the booking transaction remains authoritative.
- **No slot-allocation table and no Redis as a correctness source:** correctness comes from the database transaction and locks.

## Tech stack

Java 21 · Spring Boot 4.2.1 · Spring Web MVC · Spring Data JPA · Spring AOP · MySQL 8 · Flyway · springdoc-openapi 3.3.0 · Micrometer/Actuator · OpenTelemetry · Gradle 9.9.4 · JUnit 5/AssertJ/Mockito · Testcontainers 2.x · Docker Compose.

## Quick start

### Prerequisites

- Java 21
- Docker (for MySQL and integration tests)

### Option 1 — full stack with Docker Compose

```bash
docker compose up --build
```

This starts MySQL 8 and the application. The app runs with the `prod` Spring profile, so Docker logs are ECS JSON. MySQL has a healthcheck; the app waits for it and exposes:

- API: `http://localhost:8080/api/v1`
- Swagger UI: `http://localhost:8080/swagger-ui.html`
- OpenAPI: `http://localhost:8080/v3/api-docs`
- Health: `http://localhost:8080/actuator/health`
- Prometheus metrics endpoint: `http://localhost:8080/actuator/prometheus`
- Prometheus UI: `http://localhost:9090`
- Grafana UI: `http://localhost:3000` (`admin` / `admin`) — metrics + traces
- Tempo traces are queried by Grafana (internal OTLP receiver at `tempo:4318`)

Stop and remove the demo database volume:

```bash
docker compose down -v
```

### Option 2 — local Gradle run against Compose MySQL

```bash
docker compose up -d mysql
GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew bootRun
```

The default Spring profile is `local` (readable console logs); Docker Compose overrides it with `prod` (ECS JSON). Local defaults are `DB_URL=jdbc:mysql://localhost:3306/uss?...`, `DB_USER=uss`, `DB_PASSWORD=uss`; override them with environment variables if needed.

### Tests

```bash
GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew test
```

Tests use Testcontainers MySQL 8, not H2; Docker must be running. `GRADLE_USER_HOME` can be omitted if `~/.gradle` is writable.

## API

Base URL: `http://localhost:8080`

| Method | Path | Purpose |
|---|---|---|
| `POST` | `/api/v1/appointments` | Create a booking; optional `Idempotency-Key` header |
| `GET` | `/api/v1/appointments/{id}` | Read one appointment |
| `GET` | `/api/v1/appointments?dealershipId=&from=&to=` | List appointments for a dealership overlapping `[from, to)` |
| `DELETE` | `/api/v1/appointments/{id}` | Cancel (`204`; idempotent) |
| `GET` | `/api/v1/dealerships/{dealershipId}/availability?serviceTypeId=&startTime=` | Read-only availability preview |

Import the [Postman collection](docs/postman/unified-service-scheduler.postman_collection.json) to exercise availability, booking, idempotent replay/conflict, read/list/cancel, and Actuator endpoints.

Request times use ISO-8601 with an offset; responses use UTC `Instant` strings. Error responses use:

```json
{
  "code": "VALIDATION_ERROR",
  "message": "Request validation failed",
  "traceId": "6f7d8c9a1b2c3d4e5f6a7b8c9d0e1f20",
  "details": ["vehicleId: must not be null"]
}
```

### Demo data

`V2__seed_reference.sql` and `V3__seed_demo.sql` provide stable IDs:

- Dealership `1` — Keyloop HCM, with technician `1` qualified for service types 1–4 and bays `1`, `2`.
- Dealership `2` — Keyloop Hanoi, with technician `3` and bay `3`.
- Vehicles `1` (Toyota Camry) and `2` (Honda Civic).
- Service type `2` — Brake Repair, 90 minutes.

### cURL examples

```bash
BASE=http://localhost:8080

# 1. Availability preview
curl -sG "$BASE/api/v1/dealerships/1/availability" \
  --data-urlencode serviceTypeId=2 \
  --data-urlencode startTime=2026-12-21T10:20:00+07:00

# 2. Book an appointment (fresh key)
KEY=demo-$(date +%s)
curl -s -i -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T10:20:00+07:00"}'

# 3. Replay the same key + payload: same appointment, no new row
curl -s -i -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T10:20:00+07:00"}'

# 4. Same key + different payload: 409
curl -s -i -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T11:00:00+07:00"}'

# 5. Read and list (replace APPT_ID with the returned id)
curl -s "$BASE/api/v1/appointments/APPT_ID"
curl -sG "$BASE/api/v1/appointments" \
  --data-urlencode dealershipId=1 \
  --data-urlencode from=2026-12-21T11:00:00+07:00 \
  --data-urlencode to=2026-12-21T12:30:00+07:00

# 6. Cancel and verify the interval is free
curl -s -i -X DELETE "$BASE/api/v1/appointments/APPT_ID"
curl -sG "$BASE/api/v1/dealerships/1/availability" \
  --data-urlencode serviceTypeId=2 \
  --data-urlencode startTime=2026-12-21T10:20:00+07:00
```

`DELETE` returns `204` for both a `CONFIRMED` and an already-`CANCELLED` appointment. Cancelling a `COMPLETED` appointment returns `409`. Unknown IDs return `404`.

## Testing

- **88 tests, 0 failures**; full command is above.
- Gradle's `testLogging` prints each passed/skipped/failed test to the console.
- Domain unit tests cover half-open overlap and arbitrary-minute handling.
- Service unit tests use Mockito and Given-When-Then naming/sections.
- Integration tests use MySQL 8 via Testcontainers, including transaction/locking paths, idempotency replay/race behavior, appointment read/list/cancel, and Prometheus metric exposure.
- Concurrency evidence includes a 20-thread different-request double-booking test (exactly one booking commits) and a two-thread same-key idempotency test.

See [Testing and verification](docs/context/TESTING.md) and the scripts under `src/test` for the exact cases.

## Observability

See the [Observability Guide](docs/observability.md) for metric catalog, curl checks, log correlation, and trace-ID troubleshooting.

- **Metrics:** `appointments.bookings` (outcome tag), `appointments.booking.duration`, `appointments.availability.requests`, `appointments.availability.duration`, and `appointments.idempotent.replays`. Metrics are recorded by `MetricsAspect` AOP advice around annotated service/handler methods, not by business logic.
- **Logs by profile:** the default profile is `local` (readable console pattern with `traceId`/`spanId`); `prod` (used by Docker Compose) uses ECS JSON. Events include booking success/conflict/validation, availability checks, idempotent replay, and cancellation; no PII or raw request bodies.
- **Health/Actuator:** `/actuator/health`, `/actuator/info`, `/actuator/prometheus`.
- **Tracing:** OpenTelemetry trace context is active. The `prod`/Docker profile exports OTLP traces to Tempo, viewed in Grafana (`http://localhost:3000`); the `local` profile leaves export disabled.

## Project structure

```text
src/main/java/org/pct/uss
├── api/controller        REST controllers
├── api/dto               request/response DTOs
├── api/error             error envelope + global exception handler
├── domain                JPA entities, AppointmentStatus, TimeInterval
├── metrics               Micrometer metrics, AOP annotations, MetricsAspect
├── repository            Spring Data JPA repositories and locking/overlap queries
├── service               service interfaces + IdempotentCommand
├── service/dto           BookingCommand, BookingResult, AvailabilityResult, IdempotencyLookup
└── service/impl          booking, appointment, availability, idempotency services
src/main/resources/db/migration   Flyway schema, seed, and access-pattern indexes
src/test/java/org/pct/uss         unit, integration, and API tests
infra/                            Tempo, Prometheus, and Grafana provisioning
docs/context                      compact AI/engineering context pack
docs/                            architecture, ERD, design document, demo script
```

## Design decisions and limits

The [System Design Document](docs/system-design.md) records the full rationale, including:

- why MySQL row locks + locking-read re-check replace an exclusion constraint;
- why no slot-allocation table or Redis correctness lock is used;
- why `Idempotency-Key` is client-generated and stored with native SQL;
- why cancellation keeps a status row rather than deleting history;
- traded-off production concerns: vehicle onboarding, user-selected resources, production alerting, and production observability operations.

Customers and vehicles are pre-registered master data for this MVP; vehicle onboarding is a deferred post-MVP API. Authentication/authorization is out of scope for the challenge.

## AI Collaboration Narrative

This implementation was developed with an AI coding agent as a design partner, implementation assistant, and reviewer. Design decisions, code review, and merge decisions remained with the human owner. The full narrative — including the prompts/feedback that changed the idempotency design, the AOP metrics refactor, and examples of AI proposals that were corrected — is in [AI Collaboration Narrative](docs/ai-collaboration.md).

## Documentation

- [System Design Document](docs/system-design.md)
- [AI Collaboration Narrative](docs/ai-collaboration.md)
- [Demo Script](docs/demo-script.md)
- [Observability Guide](docs/observability.md)
- [Postman collection](docs/postman/unified-service-scheduler.postman_collection.json)
- [Architecture diagram](docs/architecture.png)
- [ERD](docs/erd.png)
- [API decision notes](docs/context/API.md)
- [Compact context pack](docs/context/CONTEXT.md) — for AI agents and maintainers
