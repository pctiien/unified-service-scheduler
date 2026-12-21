# AGENTS.md — AI entry point

**Read this first. Do not load the whole repository.**  
`docs/context/` is the deliberately compact context pack for AI agents. Each file is short; open only what you need for the task.

## Reading order (token-saving)

1. [`docs/context/CONTEXT.md`](docs/context/CONTEXT.md) — current state, next work, known gaps.
2. [`docs/context/SYSTEM.md`](docs/context/SYSTEM.md) — scenario, architecture, data flow, invariants.
3. [`docs/context/API.md`](docs/context/API.md) — implemented/planned endpoints and error contract.
4. [`docs/context/DATA_MODEL.md`](docs/context/DATA_MODEL.md) — tables, keys, constraints, seed data.
5. [`docs/context/DECISIONS.md`](docs/context/DECISIONS.md) — accepted decisions and rejected alternatives (read before proposing a design change).
6. [`docs/context/TESTING.md`](docs/context/TESTING.md) — test map and run commands.

Only open source files inside the area you are changing. Avoid loading the full migration SQL, full test suite, or generated `docs/architecture.png`/`docs/erd.png` unless needed.

## Project

Keyloop Technical Coding Challenge — **Scenario A: The Unified Service Scheduler**, backend implementation.

A customer books a vehicle service at a dealership. Before confirming, the backend must verify that **both a service bay and a qualified technician** are free for the whole service interval, then persist the confirmed appointment.

- **Stack:** Java 21, Spring Boot 4.2.1, Gradle 9.9.4 wrapper, MySQL 8, Flyway, Spring Data JPA, springdoc-openapi 3.3.0, OpenTelemetry.
- **Runtime:** modular monolith; stateless HTTP app; MySQL is the system of record.
- **Current stage (snapshot):** D2 and all D3 work are implemented; D4 documentation, demo script, and Docker packaging are prepared; remaining D4 work is video recording. See `CONTEXT.md`.
- **Authoritative schema:** Flyway migrations in `src/main/resources/db/migration/` — `V1__schema.sql` (base), `V2__seed_reference.sql`, `V3__seed_demo.sql`, `V4__access_pattern_indexes.sql`.
- **Scope assumption:** customers and vehicles are pre-registered master data for the MVP; booking requires an existing `vehicleId`. Vehicle onboarding is a **deferred post-MVP feature**: the frontend will call an add-vehicle API and then the existing booking API. Do not change the booking API contract for it (see `DECISIONS.md` and `CONTEXT.md` backlog).

## Build / run / test

```bash
# If ~/.gradle is not writable (sandbox), point the wrapper cache somewhere writable:
GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew clean test

# MySQL for local run
docker compose up -d mysql

# Application
GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew bootRun

# Health / OpenAPI / Swagger UI
curl http://localhost:8080/actuator/health
curl http://localhost:8080/v3/api-docs
# Swagger UI: http://localhost:8080/swagger-ui/index.html
```

Local defaults: `DB_URL=jdbc:mysql://localhost:3306/uss?...`, `DB_USER=uss`, `DB_PASSWORD=uss`. Default profile = `local` (readable console logs); `prod` profile (Docker Compose) = ECS JSON logs.
Tests use **Testcontainers MySQL 8**, not H2; Docker must be running.

## Code map

| Path | What lives there |
|---|---|
| `src/main/java/org/pct/uss/api/controller` | REST controllers |
| `src/main/java/org/pct/uss/api/dto` | Request/response DTOs |
| `src/main/java/org/pct/uss/api/error` | Error envelope + `GlobalExceptionHandler` |
| `src/main/java/org/pct/uss/service` | Service interfaces (`BookingService`, `AppointmentService`, `BookingCoreService`, `IdempotencyService`, `IdempotencyOperationExecutor`, `IdempotencyHandler`, `AvailabilityService`) + marker `IdempotentCommand` |
| `src/main/java/org/pct/uss/service/impl` | Booking/idempotency implementations (`BookingServiceImpl`, `AppointmentServiceImpl`, `BookingIdempotencyHandler`, `BookingCoreServiceImpl`, `IdempotencyServiceImpl`, `IdempotencyOperationExecutorImpl`, `AvailabilityServiceImpl`); `@Service` + `@Transactional` live here |
| `src/main/java/org/pct/uss/metrics` | Cross-cutting Micrometer metrics: `AppointmentMetrics`, AOP annotations, and `MetricsAspect` |
| `src/main/java/org/pct/uss/service/dto` | `BookingCommand` (implements `IdempotentCommand`), `BookingResult`, `AvailabilityResult`, `IdempotencyLookup<R>` |
| `src/main/java/org/pct/uss/exception` | Custom exceptions (conflict, idempotency conflict, not found, request validation) |
| `src/main/java/org/pct/uss/domain` | JPA entities, enum `AppointmentStatus`, `TimeInterval` rule |
| `src/main/java/org/pct/uss/repository` | Spring Data JPA repositories + availability/locking queries |
| `src/main/resources/db/migration` | Flyway schema and seed data |
| `src/test/java/org/pct/uss` | API integration tests, seed tests, unit tests, Testcontainers base |
| `docs/context` | Compact AI context files |
| `docs/` | Architecture/ERD diagrams, full design document, AI narrative, demo script, and compact context pack |

## Critical invariants (do not break)

- **Double-booking correctness:** `BookingCoreServiceImpl` runs one transaction, finds candidates, locks the technician row then the service-bay row with `SELECT ... FOR UPDATE`, re-checks overlap using a **locking read**, and only then inserts the appointment. Lock order is fixed (technician → bay); when called through idempotency it joins the `REQUIRES_NEW` write transaction.
- **Overlap predicate:** half-open `[start, end)`; `a.start_time < :end AND a.end_time > :start`. Only `CONFIRMED` appointments count. Back-to-back bookings are allowed.
- **Candidate selection is read-only:** the availability query is shared with `AvailabilityService`. Booking requests one candidate per resource (paged to 1) but the query stays read-only; only the chosen technician and service-bay rows are locked by PK, then the overlap is re-checked. Do not put `FOR UPDATE` on the join/`NOT EXISTS` candidate query; both resources use the same two-phase pattern (see `DECISIONS.md` D-020).
- **Appointment read/list/cancel:** `GET /api/v1/appointments/{id}` returns one appointment or `404`; list filters by dealership and by appointments overlapping the half-open `[from, to)` window, ordered by start time, including all statuses; `DELETE` cancels (`204`) and frees the interval. Already-cancelled is idempotent; `COMPLETED` returns `409`.
- **Identity and list scope:** booking requests intentionally have no `userId`; customer is derived from `vehicleId` (`vehicles.customer_id`). The list endpoint is a dealership schedule/admin view, not a customer-scoped "my appointments" endpoint. Do not add a trusted `userId`/`customerId` request parameter as a substitute for authentication; customer-scoped listing and ownership validation belong with future auth (see `DECISIONS.md` D-030).
- **Availability endpoint is an additional UX preview:** `GET /api/v1/dealerships/{id}/availability` is intentionally retained for UI listing of available bays/technicians. It reserves nothing and is not the source of truth; the booking transaction remains authoritative. Do not remove it solely because it is not required for correctness; user-selected resources are not yet part of `BookingRequest`.
- **Arbitrary start minutes are supported** (e.g. 10:20). There is intentionally **no** slot-allocation table and no 15-minute grid.
- **Time handling:** `LocalDateTime` represents **UTC** everywhere; API accepts `OffsetDateTime`/ISO-8601 with offset and converts to UTC. **Do not set `hibernate.jdbc.time_zone`** — with `LocalDateTime` it shifts persisted values by the JVM offset. There is a regression test asserting UTC in the DB.
- **Do not reintroduce `appointment_slots`** or Redis as a correctness mechanism; rationale is in `DECISIONS.md`.
- **Service pattern:** controllers depend on interfaces in `service`; implementations live in `service.impl`. `@Service`/`@Transactional` belong on implementations.
- **Error contract:** `{ code, message, traceId, details }`; `details` is a list of `"field: message"` strings produced from Jakarta validation messages. Do not reintroduce a custom `FieldViolation` DTO.
- **traceId:** generated server-side by OpenTelemetry tracing and placed in MDC. **Never** use a client `X-Request-Id` as `traceId`. OTLP export is disabled in the local/demo profile; tests assert a 32-hex trace id and that a client header is ignored.
- **Modern code style:** use field defaults instead of `@PrePersist`/`@PreUpdate`; use explicit null checks instead of `Objects.requireNonNull`; use Java records for DTOs and `@RequiredArgsConstructor` constructor injection. Do not use `@Data`/`@EqualsAndHashCode` on JPA entities.
- **Indexes are access-pattern driven:** V4 adds dealer/active indexes, status-aware resource overlap indexes, and vehicle/customer history indexes. Keep `SchemaIndexIntegrationTest` in sync with index changes.
- **Idempotency:** optional `Idempotency-Key`; SHA-256 of normalized IDs + UTC instant. Generic `IdempotencyServiceImpl` is a non-transactional orchestrator; `IdempotencyOperationExecutorImpl` owns `@Transactional(REQUIRES_NEW)` read/write boundaries; `BookingIdempotencyHandler` is the separate Strategy; `BookingCoreServiceImpl` is pure booking core. Same key + hash replays; different hash → `409`. Do not add `@Transactional` to `IdempotencyServiceImpl`, make booking core idempotency-aware, or use JPA `save()` for the assigned-PK idempotency row.
- **Metrics are cross-cutting:** record them with AOP (`MetricsAspect` + `@TrackBooking`/`@TrackAvailability`/`@TrackIdempotentReplay`); do not inject `AppointmentMetrics` into service/handler logic or manually time methods there.
- **Do not change the concurrency/locking strategy** without updating `DECISIONS.md` and the concurrency tests.

## Working rules (git / collaboration)

- **One feature = one new branch.** Create and checkout a new branch per feature; do not keep committing on an old feature branch.
- **Never push or merge to `main`.** `main` is updated only by the user after review.
- Commit locally; push a feature branch and open a PR only when the user asks. The user reviews before merging.
- Keep changes scoped to the requested feature; do not rewrite shared history.
- Before finishing: run `./gradlew test`; if behavior/status changed, update `docs/context/CONTEXT.md` (and the relevant context file).

## Where to look when you need more

| Need | Read |
|---|---|
| Business rules / booking flow | [`SYSTEM.md`](docs/context/SYSTEM.md), then `BookingServiceImpl` / `BookingIdempotencyHandler` / `BookingCoreServiceImpl` / `AppointmentServiceImpl` / `AvailabilityServiceImpl` |
| Schema / constraints / seed IDs | [`DATA_MODEL.md`](docs/context/DATA_MODEL.md), then Flyway migrations only if changing schema |
| Endpoints / payloads | [`API.md`](docs/context/API.md), controllers, or runtime `/v3/api-docs` |
| Why something is the way it is | [`DECISIONS.md`](docs/context/DECISIONS.md) |
| Test commands / coverage map | [`TESTING.md`](docs/context/TESTING.md) |
| Current progress / next tasks | [`CONTEXT.md`](docs/context/CONTEXT.md) |
