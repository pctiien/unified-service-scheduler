# Keyloop Technical Challenge — System Design Document

**Scenario A — The Unified Service Scheduler (Ownership)**  
**Service layer implemented: Backend**

| Item | Value |
|---|---|
| Author | Phan Công Tiên |
| Role | Software Engineer (Backend) |
| Status | Implemented — D1–D3 complete, 88 automated tests |
| Date | 2026-12-21 |
| Repository | [github.com/pctiien/unified-service-scheduler](https://github.com/pctiien/unified-service-scheduler) |
| Video walkthrough | See [demo script](demo-script.md); recording to be added |
| API contract | Runtime OpenAPI `/v3/api-docs`; Swagger UI `/swagger-ui.html` |

**Executive summary.** The Unified Service Scheduler lets a customer request a service appointment for a specific vehicle, service type, dealership, and desired time. Before confirming, the backend must prove that **both a service bay and a qualified technician are free for the entire service duration**, then persist a confirmed appointment linking customer, vehicle, technician, bay, and service type. The implementation is a small **Spring Boot 4 / Java 21** modular monolith backed by **MySQL 8**. The central difficulty is a double-booking race under concurrent requests; it is addressed with a short database transaction using **pessimistic row locks** on the chosen technician and bay, followed by a **locking-read overlap re-check** before insert. Client retries are made safe with **idempotency keys**.

**Quick facts**

| Topic | Decision |
|---|---|
| Architecture | Modular monolith; layered controller → application service → domain → repository |
| Stack | Java 21, Spring Boot 4.2.1, Spring Web MVC, Spring Data JPA, MySQL 8, Flyway, springdoc-openapi 3.x |
| Build | Gradle 9.9.4 (wrapper) |
| Concurrency | Pessimistic `SELECT ... FOR UPDATE` on technician and bay rows + locking-read overlap re-check in one transaction |
| Idempotency | Consumer-generated `Idempotency-Key` stored in `idempotency_keys` |
| Time | UTC `DATETIME(6)`; ISO-8601 input with offset; arbitrary start minute (e.g. 10:20) |
| Observability | Profile-aware logs (readable local console; ECS JSON in prod/Docker) + custom Micrometer metrics + Actuator health; OpenTelemetry trace context with Grafana UI (Prometheus metrics + Tempo traces) in Docker/prod (OTLP export disabled locally) |
| GenAI / AI | Design and implementation partner; decisions verified and owned by the candidate (Section 6 and [AI Collaboration Narrative](ai-collaboration.md)) |

**Contents — six sections (one per required deliverable)**

1. [Architecture](#1-architecture) — diagram, scope, deployment, decisions, risks
2. [Component Responsibilities](#2-component-responsibilities) — roles, API, services, cross-cutting concerns
3. [Data Flow](#3-data-flow) — data model (ERD + data dictionary), booking, availability, idempotency, cancellation, concurrency
4. [Technology Choices and Justifications](#4-technology-choices-and-justifications)
5. [Observability Strategy](#5-observability-strategy) — logging, metrics, health, tracing
6. [AI Collaboration (Design and Implementation)](#6-ai-collaboration-design-and-implementation)

---

## 1. Architecture

### 1.1 Scope, acceptance criteria, and assumptions

**Acceptance criteria mapping**

| Keyloop requirement | How this design satisfies it |
|---|---|
| **Resource Constrained Booking** — request an appointment for a vehicle, service type, dealership, and desired time | `POST /api/v1/appointments` accepts `vehicleId`, `serviceTypeId`, `dealershipId`, `startTime` |
| **Real-Time Availability Check** — check both a service bay and a qualified technician for the entire service duration before confirming | Availability queries run inside the booking transaction; the chosen technician and bay rows are locked; overlap is re-checked with a locking read before insert |
| **Confirmed Appointment Record** — persist an appointment associating customer, vehicle, technician, and service bay | `appointments` row stores customer, vehicle, dealership, service type, technician, bay, start/end time, and status |

**Assumptions**

- A dealership is a single service location with service bays and technicians.
- A vehicle belongs to one customer; a customer may own many vehicles.
- Booking identity is derived from the vehicle owner: `BookingRequest` has no `userId`; the server resolves `vehicleId -> customer`. Authenticated ownership validation is deferred with authentication.
- **Onboarding assumption:** customers and vehicles are pre-registered master data for the MVP. The booking API accepts an existing `vehicleId`; vehicle onboarding is a deferred post-MVP feature. Planned flow: the frontend calls an add-vehicle API, then the existing booking API; the booking API contract stays unchanged.
- A technician may hold multiple qualifications; a service type requires one qualification.
- Service duration comes from `service_types.duration_minutes`; `end_time = start_time + duration`.
- Intervals are half-open `[start, end)`: a booking ending exactly when the next begins is allowed.
- Times are stored in UTC in `DATETIME(6)`; API input is ISO-8601 and may carry an offset.
- Any start minute is accepted (e.g. 10:20); no fixed slot grid is imposed.
- Cancelling sets `appointments.status = 'CANCELLED'`, which frees the interval.
- Authentication and authorization are out of scope; current endpoints are unauthenticated. The list endpoint is a dealership schedule view, not customer-scoped; customer-specific listing requires an authenticated principal and is deferred.
- `Idempotency-Key` is optional; when absent, each `POST` is a new booking attempt.

**Out of scope**

- Payments, invoicing, notifications.
- Opening hours / local-time calendars.
- Multi-day service, partial-day service, rescheduling (reschedule = cancel + new booking).
- Bay equipment capabilities beyond "bay is free".
- Authentication/authorization, rate limiting, API keys.
- A real UI (the frontend is mocked/stubbed with OpenAPI + cURL test harness).

**Non-functional goals**

| Goal | Approach |
|---|---|
| Correctness under concurrency | Transaction + row locks + locking-read overlap check + targeted concurrency tests |
| Low-latency availability reads/writes | Indexed overlap queries on `appointments` |
| Maintainability | Clear layering, small application services, error contract, Flyway migrations |
| Observability | Profile-aware logs (local console text, prod ECS JSON), custom Micrometer metrics, Actuator health, OpenTelemetry trace context, Grafana UI (Prometheus metrics + Tempo traces) in Docker/prod; collector export disabled locally |
| Scalability | Stateless HTTP app; horizontal scaling; database as the consistency bottleneck |
| Reliability | Idempotent retries, explicit 409/400 semantics, short transactions; no automatic server retry loop |

### 1.2 Architecture diagram

![System architecture](architecture.png)

*(Vector: `architecture.svg`; source: `architecture.dot`.)*

The system is a layered modular monolith. Requests arrive from a client over HTTP/JSON and enter the REST controller layer. Controllers validate the request and delegate to application services, which own transaction boundaries and business orchestration. The domain layer contains entities and rules (overlap, qualification matching). The repository layer talks to MySQL via Spring Data JPA and native SQL where needed. MySQL is the single system of record and the coordination point for concurrency (InnoDB row locks). Observability concerns (metrics/logs/health) are cross-cutting, and Flyway manages schema/seed migrations.

### 1.3 Deployment view (local/demo)

```
Docker Compose
├── mysql:8 (data volume + healthcheck)
├── tempo (OTLP trace receiver/storage)
├── prometheus (scrapes app:8080/actuator/prometheus)
├── grafana (UI :3000, Prometheus + Tempo datasources)
└── app (Java 21, Spring Boot 4) -- JDBC --> mysql
       ├── /api/v1/**
       ├── /actuator/health, /actuator/info, /actuator/prometheus
       ├── /swagger-ui, /v3/api-docs
       └── OTLP traces --> tempo:4318
```

- The application is **stateless**; multiple instances can run behind a load balancer. Correctness is enforced in the shared database.
- Flyway runs at startup; migrations are versioned and safe to re-run on restart.
- The app is packaged as a container image and runs with the `prod` profile in Compose (ECS JSON logs); the mock frontend is OpenAPI/cURL rather than a deployed UI.
- Local demo runs both services from [`docker-compose.yml`](../docker-compose.yml): MySQL has a healthcheck, the app image is built from [`Dockerfile`](../Dockerfile) and waits for the database; the app healthcheck calls `/actuator/health`. The app is also runnable with `./gradlew bootRun` against the Compose MySQL service; its default profile is `local` (readable console logs).

### 1.4 Architectural decisions and rationale

| Decision | Rationale |
|---|---|
| **Modular monolith** | The domain is compact; transactional consistency between availability check and appointment insert is simplest with one database transaction. Microservices would add network failure modes, distributed locking, and deployment overhead without adding value here. |
| **Single MySQL database** | ACID transaction is the strongest guarantee for "no double-booking"; row locks are simple to reason about and test. |
| **Synchronous booking path** | The user expects a confirm/reject answer for the requested time. A queue/event flow would complicate correctness and the demo without helping requirements. |
| **No separate lock service** | Correctness is tied to the appointment insert; keeping the lock and the insert in the same transaction avoids dual-write/consistency problems (see §3.8). |
| **Stateless app, stateful DB coordination** | Horizontal scale is easy for reads/requests; the DB remains the consistent source of truth. |
| **API-first contract** | springdoc-openapi generates a concrete contract for the stubbed frontend and for reviewers/tests. |
| **Future split-ready layering** | Layers are separated so an availability/scheduler service could be extracted later without changing the public API. |

### 1.5 Scalability, performance, and reliability

- **Stateless horizontal scaling:** multiple app instances can serve requests; no in-memory session or local lock is required for correctness.
- **Contention scope:** locks are per technician/bay row, so concurrent bookings for different resources do not serialize globally.
- **Indexes:** candidate filters use `technicians(dealership_id, active)` and `service_bays(dealership_id, active)`; availability/lock overlap queries use status-aware `appointments(technician_id, status, start_time, end_time)` / `appointments(service_bay_id, status, start_time, end_time)`; lists use dealership/vehicle/customer time indexes (V4 migration).
- **Short transactions:** validation and candidate lookup precede locking; transactions are kept small to minimize lock hold time.
- **Read path optimization:** the availability endpoint is an additional read-only UX preview; list queries use bounded time windows. A future Redis/cache tier could reduce read load but must not be the correctness source.
- **Future scale-out:** read replicas for reporting, time partitioning of `appointments`, and asynchronous confirmation/notification are possible later; out of scope now.
- **Reliability:** idempotent retries, explicit conflict status, bounded retry on deadlock. Backups/point-in-time recovery are deployment responsibilities.
- **Benchmarks:** not measured in this challenge; no performance claims are made.

### 1.6 Risks and open questions

| Risk / question | Impact | Mitigation / next step |
|---|---|---|
| MySQL lacks a DB-level range-exclusion constraint | Correctness depends on application-level locking | Keep transaction + locking read; targeted concurrency tests and code review; document Postgres alternative |
| Lock contention under high load | Booking latency, timeouts | Short transactions, indexed queries, lock only chosen resources; no automatic retry loop; benchmark as future work |
| Availability read may be stale | Client sees availability but booking returns 409 | Client must refresh on 409; the mock UI/harness demonstrates this |
| AI-generated code quality | Bugs / hidden assumptions | Review each part, tests, no blind acceptance |
| Scope/time (3–4 days) | Incomplete deliverables | Prioritize design doc, core backend, tests, README, video |
| Idempotency key table growth | Storage over time | Retention/cleanup policy is a production concern; not implemented in the challenge |
| Authentication not in scope | Not production-ready security | Documented as future work (OAuth2/JWT) |

**Resolved questions:**
- Cancelling an already-cancelled appointment returns `204` (idempotent); a `COMPLETED` appointment returns `409`.
- OpenTelemetry export is disabled in the local/demo profile; a production deployment can configure an OTLP collector.
- Seed data is final for the demo: `V2__seed_reference.sql` and `V3__seed_demo.sql`.
- The API contract is generated at runtime: `/v3/api-docs` and `/swagger-ui.html`; README/demo script contain the cURL harness.

---

## 2. Component Responsibilities

### 2.1 Domain terminology

| Term | Meaning |
|---|---|
| **ServiceBay** | A physical bay in a dealership workshop where one vehicle is serviced at a time |
| **Technician** | A person who performs services; must be qualified for the service type |
| **Qualification** | A technician ↔ service-type permission (many-to-many) |
| **Appointment** | A confirmed booking linking customer, vehicle, dealership, service type, technician, bay, and interval |
| **Overlap** | Two half-open intervals `[s1,e1)` and `[s2,e2)` overlap when `s1 < e2 && s2 < e1` |
| **Idempotency-Key** | Consumer-generated key that makes a retried request return the original result instead of creating a duplicate |

### 2.2 Component overview

| Component | Responsibility |
|---|---|
| **Client / Consumer** | Sends HTTP/JSON requests (cURL, OpenAPI console, mock UI). Generates and reuses an `Idempotency-Key` for retries. |
| **REST Controllers** | Expose the API, validate request shape (`jakarta.validation`), map HTTP status codes, publish OpenAPI via `springdoc`. Thin; delegate to application services. |
| **Application Services** | Own use-case orchestration and transaction boundaries. `BookingService`, `AppointmentService`, `BookingCoreService`, `AvailabilityService`, `IdempotencyService`, `IdempotencyOperationExecutor` (details in §2.4). |
| **Domain layer** | Entities and rules: half-open interval overlap, qualification matching, appointment status. Unit-testable without Spring. |
| **Repository layer** | Spring Data JPA repositories plus native/JPQL queries for overlap, availability candidates, and locking reads. |
| **MySQL 8** | System of record for appointments, resources, customers, vehicles, service types, and idempotency keys. InnoDB row locks implement concurrency control. Schema/ERD and the field-level data dictionary are in §3.1–§3.2. |
| **Flyway** | Versioned schema migrations and seed data (`V1__schema.sql`, `V2__seed_reference.sql`, `V3__seed_demo.sql`, `V4__access_pattern_indexes.sql`). |
| **Observability components** | Actuator health/info/prometheus, custom Micrometer metrics; profile-aware logging (readable console locally, ECS JSON in prod/Docker); OpenTelemetry trace context generating `traceId`/`spanId` for logs and the error envelope; Grafana UI (Prometheus metrics + Tempo traces) in Docker/prod (OTLP export disabled locally); details in Section 5. |
| **Docker Compose** | Local runnable environment: MySQL 8 + application container with health checks. |

### 2.3 REST API surface (controller contract)

| Method | Path | Purpose | Success | Errors |
|---|---|---|---|---|
| `POST` | `/api/v1/appointments` | Create a booking | `201` appointment | `400`, `409` |
| `GET` | `/api/v1/appointments/{id}` | Read an appointment | `200` | `404` |
| `GET` | `/api/v1/appointments?dealershipId=&from=&to=` | List appointments for a dealership overlapping the half-open window | `200` list | `400` |
| `DELETE` | `/api/v1/appointments/{id}` | Cancel an appointment | `204` | `404`; `409` if `COMPLETED` |
| `GET` | `/api/v1/dealerships/{dealershipId}/availability?serviceTypeId=&startTime=` | Additional read-only UX preview (not authoritative) | `200` availability payload | `400`, `404` |

**Example request**

```http
POST /api/v1/appointments
Content-Type: application/json
Idempotency-Key: 8f1c2a9e-6b7d-4e3a-9f0a-1c2d3e4f5a6b

{
  "vehicleId": 1,
  "serviceTypeId": 1,
  "dealershipId": 1,
  "startTime": "2026-12-21T10:20:00+07:00"
}
```

**Error envelope**

```json
{
  "code": "APPOINTMENT_CONFLICT",
  "message": "Technician or service bay is no longer available for the requested interval",
  "traceId": "6f7d8c9a1b2c3d4e5f6a7b8c9d0e1f20",
  "details": []
}
```

The availability endpoint is an **additional user-experience endpoint** (read-only preview); a UI may use it to list available bays/technicians before the user submits. It does not reserve anything. The authoritative check happens in the booking transaction; a client receiving `409` may re-query the preview. User-selected `serviceBayId`/`technicianId` are not in the current booking contract. Authentication is out of scope; the production API would sit behind the dealership identity system (OAuth2/JWT, RBAC).

**Identity and list scope.** `POST /api/v1/appointments` does not accept `userId`; the customer is derived from `vehicleId` and returned as `customerId`. This avoids trusting client-supplied identity, but the current unauthenticated API does not validate ownership against a principal. `GET /api/v1/appointments?dealershipId=&from=&to=` is a dealership schedule/admin view and is not customer-scoped; there is no `customerId` filter. A secure customer view needs authentication and a separate customer-scoped endpoint (for example `GET /api/v1/appointments/me`).

### 2.4 Application services

Services are exposed as **interfaces** in `org.pct.uss.service` and implemented in `org.pct.uss.service.impl`; controllers inject the interfaces, keeping the web layer decoupled from implementations.

| Service | Responsibilities |
|---|---|
| **BookingService** | Outer booking use-case interface; implemented by `BookingServiceImpl`, which delegates to the generic `IdempotencyService` with `BookingIdempotencyHandler`, translates generic idempotency conflicts, records booking metrics, and emits structured event logs. |
| **AppointmentService** | Read/list/cancel use cases: get by id, dealership schedule list + overlapping window, and idempotent cancellation. It does not reserve resources; `CANCELLED` frees the interval. |
| **BookingCoreService** | Pure transactional booking core: resolve IDs/duration, select candidates, acquire locks, re-check overlap, insert the appointment. No idempotency dependency; joins the outer write transaction. |
| **BookingIdempotencyHandler** | Booking-specific Strategy: request hash, lookup mapping, native reserve/attach, `perform` calling `BookingCoreService`, and the `onReplay` signal observed by the replay metrics aspect. |
| **AvailabilityService** | Handles the additional read-only UX availability endpoint: find active qualified technicians and active bays at the dealership with no overlapping `CONFIRMED` appointment for the interval. Returns candidate lists. Does not lock or reserve; not part of booking correctness. |
| **IdempotencyService** | Non-transactional generic Template Method orchestrator: validate key, hash, lookup/replay/conflict, execute write, duplicate-key re-read. |
| **IdempotencyOperationExecutor** | Operation executor for the Template Method: `@Transactional(REQUIRES_NEW)` for read-only lookup and write reserve/perform/attach. |
| **IdempotencyHandler** | Strategy interface for command-specific idempotency details (`requestHash`, `find`, `reserve`, `attach`, `perform`, optional `onReplay` telemetry hook). |
| **Domain rules** | Pure logic for interval overlap (`s1 < e2 && s2 < e1`), qualification matching, status transitions. Kept testable without Spring. |
| **Global exception handler** | Converts validation, not-found, conflict, and unexpected exceptions into the standard error envelope with `traceId`. |
| **Repositories** | `AppointmentRepository`, `TechnicianRepository`, `ServiceBayRepository`, `ServiceTypeRepository`, `IdempotencyKeyRepository`, etc.; overlap, list, and pessimistic-lock queries. |
| **AppointmentMetrics** | Thin Micrometer registry wrapper for booking outcomes, booking duration, availability, and idempotent replays. |
| **MetricsAspect** | AOP advice (`@TrackBooking`, `@TrackAvailability`, `@TrackIdempotentReplay`) that owns timing, outcome mapping, and metric calls. Service/handler logic has no metrics dependency. |

### 2.5 Cross-cutting responsibilities: validation, errors, security

- **Validation:** DTO validation (`jakarta.validation`), length/format checks, unknown-ID checks; invalid input returns `400` before locks are acquired.
- **Error handling:** consistent envelope with code, message, traceId, details; `400` validation, `404` not found, `409` conflict/idempotency mismatch.
- **SQL injection:** parameterized JPA/native queries only; no string concatenation of user input.
- **Secrets:** DB credentials via environment variables / Docker secrets; nothing committed.
- **Least privilege:** production DB user has only required schema privileges.
- **PII:** not logged; only IDs and outcomes.
- **Transport:** HTTPS terminated at the ingress/load balancer in production (out of scope locally).
- **Authentication/authorization:** out of scope; future OAuth2/JWT + RBAC. The current API is unauthenticated; customer identity is derived from the vehicle, but ownership must be validated against an authenticated principal in production. Dealership listing is not a customer-scoped view.

---

## 3. Data Flow

### 3.1 Data model and ERD

![Database ERD](erd.png)

*(Vector: `erd.svg`.)*

The data model is the foundation of the flows in this section. The central transactional table is `appointments`; it records the confirmed booking and is the source of truth for busy intervals.

**Core relationships**

- `customers 1—N vehicles`: a customer owns many vehicles; `vehicles.vin` is unique.
- `customers / vehicles 1—N appointments`: every appointment links exactly one customer and one vehicle.
- `dealerships 1—N service_bays`, `1—N technicians`, `1—N appointments`.
- `service_types 1—N appointments`; `service_types N—N technicians` via `technician_qualifications`.
- `appointments N—1` each of `customers`, `vehicles`, `dealerships`, `service_types`, `technicians`, `service_bays`.
- `appointments 1—0..1 idempotency_keys`: at most one idempotency record per appointment.

**Table roles**

| Table | Role |
|---|---|
| `customers` | Owner of vehicles and booker of appointments |
| `vehicles` | Vehicle being serviced; `vin` unique |
| `dealerships` | Service location owning bays and technicians |
| `service_types` | Reference catalogue of services and durations |
| `service_bays` | Physical resource; one appointment at a time |
| `technicians` | Qualified human resource; one appointment at a time |
| `technician_qualifications` | Many-to-many technician ↔ service type |
| `appointments` | Confirmed booking and the source of truth for busy intervals |
| `idempotency_keys` | Retry-safe result of a booking request |

**Key constraints / indexes**

- `vehicles.vin` unique; `service_bays(dealership_id, name)` unique; `technician_qualifications` composite PK.
- `appointments`: `CHECK(end_time > start_time)`, `CHECK(status IN ('CONFIRMED','CANCELLED','COMPLETED'))`.
- Candidate indexes: `technicians(dealership_id, active)`, `service_bays(dealership_id, active)`.
- Overlap/lock indexes (status-aware): `appointments(technician_id, status, start_time, end_time)`, `appointments(service_bay_id, status, start_time, end_time)`.
- List indexes: `appointments(dealership_id, start_time, end_time)`, `appointments(vehicle_id, start_time, end_time)`, `appointments(customer_id, start_time, end_time)`. These are added by `V4__access_pattern_indexes.sql`; the old narrow resource/vehicle indexes are removed.
- `idempotency_keys`: PK `idempotency_key`; unique `appointment_id`.
- `service_types`: `CHECK(duration_minutes > 0)`.

**Key access paths (index-aware)**

| Access path | Query condition | Index used |
|---|---|---|
| Availability — technicians | join qualifications + `NOT EXISTS` appointment overlap | `technicians(dealership_id, active)`; `technician_qualifications(service_type_id)`; `appointments(technician_id, status, start_time, end_time)` |
| Availability — bays | `NOT EXISTS` appointment overlap | `service_bays(dealership_id, active)`; `appointments(service_bay_id, status, start_time, end_time)` |
| Booking lock / re-check | lock technician and bay by PK, then locking overlap query | PKs + the two status-aware resource indexes above |
| Idempotency lookup | `idempotency_key = ?` | PK |
| Appointment read / list | by id, by dealership + start range, or vehicle/customer history | PK; `appointments(dealership_id, start_time, end_time)`; `appointments(vehicle_id, start_time, end_time)`; `appointments(customer_id, start_time, end_time)` |
| Cancellation | update status by PK | PK |
| Reference / catalogue reads | service types by id/code; bays/technicians by dealership | PK; unique `service_types.code`; `technicians/service_bays(dealership_id, active)` |

**Design notes**

- `end_time` is stored (even though derivable from `start_time + duration`) for fast overlap predicates, indexing, and a DB `CHECK`.
- `appointments` stores both `customer_id` and `vehicle_id`; this is controlled redundancy for direct "who booked" reads.
- **No slot-allocation table**; see §3.8 for the trade-off analysis.
- Full DDL lives in Flyway migrations under `src/main/resources/db/migration/`; no additional tables are required for the stated requirements.
- MySQL has no range-exclusion constraint; correctness is enforced by the transaction and locks described in §3.7.

### 3.2 Data dictionary

**Conventions**

- `BIGINT` PK = auto-increment surrogate key.
- `DATETIME(6)` stores **UTC** (MySQL does not store timezone in the value).
- `NOT NULL` by default; rows marked `NULL` allow null.
- `PK` = primary key; `FK` = foreign key; `UNIQUE` = uniqueness constraint.

**`customers`** — one row per customer who owns vehicles and books appointments.

| Field | Type | Meaning |
|---|---|---|
| `id` | BIGINT PK | Internal customer id |
| `full_name` | VARCHAR(150) | Customer display name |
| `email` | VARCHAR(150) UNIQUE | Contact/identifier email; unique |
| `phone` | VARCHAR(30) NULL | Phone number |
| `created_at` | DATETIME(6) | Record creation time (audit) |

**`dealerships`** — one row per dealership/service location.

| Field | Type | Meaning |
|---|---|---|
| `id` | BIGINT PK | Dealership id |
| `name` | VARCHAR(150) | Dealership name |
| `created_at` | DATETIME(6) | Record creation time |

**`vehicles`** — one row per vehicle owned by a customer.

| Field | Type | Meaning |
|---|---|---|
| `id` | BIGINT PK | Vehicle id |
| `customer_id` | BIGINT FK → `customers` | Owner |
| `vin` | CHAR(17) UNIQUE | Vehicle Identification Number (17 characters, unique) |
| `make` | VARCHAR(64) | Manufacturer (Toyota, Honda, …) |
| `model` | VARCHAR(64) | Model (Camry, Civic, …) |
| `model_year` | SMALLINT | Model year |
| `created_at` | DATETIME(6) | Record creation time |

**`service_types`** — one row per service catalogue item and its duration.

| Field | Type | Meaning |
|---|---|---|
| `id` | BIGINT PK | Service type id |
| `code` | VARCHAR(32) UNIQUE | Stable code (e.g. `OIL_CHANGE`, `BRAKE_REPAIR`) |
| `name` | VARCHAR(150) | Display name |
| `duration_minutes` | INT | Service duration in minutes; must be > 0 |
| `created_at` | DATETIME(6) | Record creation time |

**`service_bays`** — one row per physical service bay in a dealership.

| Field | Type | Meaning |
|---|---|---|
| `id` | BIGINT PK | Bay id |
| `dealership_id` | BIGINT FK → `dealerships` | Dealership that owns the bay |
| `name` | VARCHAR(64) | Bay label; unique within a dealership |
| `active` | BOOLEAN | `true` = usable; `false` = not selectable for booking |

**`technicians`** — one row per technician employed at a dealership.

| Field | Type | Meaning |
|---|---|---|
| `id` | BIGINT PK | Technician id |
| `dealership_id` | BIGINT FK → `dealerships` | Employing dealership |
| `full_name` | VARCHAR(150) | Technician name |
| `active` | BOOLEAN | `true` = currently available for scheduling |

**`technician_qualifications`** — bridge: which service types a technician is qualified for.

| Field | Type | Meaning |
|---|---|---|
| `technician_id` | BIGINT PK, FK → `technicians` | Technician |
| `service_type_id` | BIGINT PK, FK → `service_types` | Service type the technician may perform |
| — | PK(`technician_id`, `service_type_id`) | Each technician–service pair exists once |

**`appointments`** — one row per confirmed booking; source of truth for busy intervals.

| Field | Type | Meaning |
|---|---|---|
| `id` | BIGINT PK | Appointment id |
| `customer_id` | BIGINT FK → `customers` | Customer who booked |
| `vehicle_id` | BIGINT FK → `vehicles` | Vehicle being serviced |
| `dealership_id` | BIGINT FK → `dealerships` | Dealership hosting the appointment |
| `service_type_id` | BIGINT FK → `service_types` | Requested service (determines duration) |
| `technician_id` | BIGINT FK → `technicians` | Assigned technician (must be qualified) |
| `service_bay_id` | BIGINT FK → `service_bays` | Assigned bay |
| `start_time` | DATETIME(6) | Start time (UTC) |
| `end_time` | DATETIME(6) | End time = `start_time + duration`; stored for overlap queries |
| `status` | VARCHAR(16) | `CONFIRMED` / `CANCELLED` / `COMPLETED`; only `CONFIRMED` counts for overlap |
| `created_at` | DATETIME(6) | Record creation time |
| `updated_at` | DATETIME(6) | Last update time (updated automatically on UPDATE) |

**`idempotency_keys`** — one row per booking request that supplied an `Idempotency-Key`.

| Field | Type | Meaning |
|---|---|---|
| `idempotency_key` | VARCHAR(64) PK | Client-supplied value from the `Idempotency-Key` header |
| `request_hash` | CHAR(64) | SHA-256 of the canonicalized request; detects the same key with a different payload |
| `appointment_id` | BIGINT FK → `appointments` | Appointment created for this request |
| `created_at` | DATETIME(6) | Time the key was recorded |

**Interpretation notes**

- Appointment status: `CONFIRMED` holds the interval; `CANCELLED` frees it; `COMPLETED` is kept for history.
- `idempotency_keys` is written only after a successful booking; a failed attempt does not block a corrected retry.
- The `appointments` table stores both `customer_id` and `vehicle_id` as controlled redundancy (the vehicle already points to its owner).
- The schema intentionally has no `appointment_slots` table (see §3.8).


### 3.3 Booking flow (happy path)

1. Client sends `POST /api/v1/appointments` with a JSON body and optional `Idempotency-Key`.
2. Controller validates the request, packs the optional `Idempotency-Key` into `BookingCommand`, and delegates to `BookingService`; the bean is `BookingServiceImpl`.
3. `BookingServiceImpl` delegates to the generic `IdempotencyService` with the separate `BookingIdempotencyHandler` (Strategy).
4. `IdempotencyService` validates the key, computes the request hash, and checks for an existing key in a read-only `REQUIRES_NEW` transaction:
   - key exists + matching request hash → return the previously created appointment, **do not book again**;
   - key exists + different request hash → `409`;
   - key absent or no header → lead to the transactional write.
5. `IdempotencyOperationExecutor` opens a `REQUIRES_NEW` write transaction.
6. If a key is present, `BookingIdempotencyHandler.reserve(...)` reserves the `idempotency_keys` row **before resource locks** with native INSERT. A duplicate key aborts this transaction; the outer orchestrator then re-reads the winner.
7. `BookingIdempotencyHandler.perform(...)` calls the pure `BookingCoreService` (joining the write transaction): resolve `ServiceType` → `duration_minutes`, vehicle, dealership, compute `end = start + duration`, and reject invalid/unknown IDs. The customer is taken from `vehicle.customer`; the request has no `userId`.
8. Availability selection: query qualified, active technicians and active bays at the dealership with no overlapping `CONFIRMED` appointment for `[start, end)`.
9. Lock the chosen technician row, then the chosen bay row (`SELECT ... FOR UPDATE` in a fixed order — technician before bay).
10. Re-check overlap with a **locking read** (`FOR UPDATE`) for both resources; if either is now busy, roll back and return `409`. There is no automatic server retry loop; a client may retry with the same `Idempotency-Key`.
11. Insert the `appointments` row (status `CONFIRMED`).
12. `BookingIdempotencyHandler.attach(...)` links `appointment_id` via native UPDATE in the **same transaction**.
13. Commit; return `201 Created` (or replay the existing appointment).

```
Consumer                 Controller            BookingService                 MySQL
   |  POST /appointments      |                        |                          |
   |------------------------->|                        |                          |
   |                          | validate               |                          |
   |                          |----------------------->|                          |
   |                          |                        | idempotency lookup       |
   |                          |                        |------------------------->|
   |                          |                        | BEGIN write tx           |
   |                          |                        | reserve key (if present) |
   |                          |                        |------------------------->|
   |                          |                        | find free tech + bay     |
   |                          |                        |------------------------->|
   |                          |                        | lock tech / bay (FOR UPDATE)
   |                          |                        | re-check overlap         |
   |                          |                        |------------------------->|
   |                          |                        | INSERT appointment       |
   |                          |                        | attach key (if present)  |
   |                          |                        | COMMIT                   |
   |  201 Created             |                        |                          |
   |<-------------------------|                        |                          |
```

**Failure paths:** invalid payload → `400`; resource conflict / concurrent booking → `409`; unknown appointment → `404`.

### 3.4 Availability query flow (additional UX endpoint)

`GET /api/v1/dealerships/{dealershipId}/availability?serviceTypeId=...&startTime=...`

1. Controller validates query parameters.
2. `AvailabilityService` resolves the service type's duration and computes `[start, end)`.
3. Queries candidate technicians (active at dealership, qualified for service type, no overlapping `CONFIRMED` appointment).
4. Queries candidate bays (active at dealership, no overlapping `CONFIRMED` appointment).
5. Returns `{ available, requiredDurationMinutes, availableTechnicians[], availableServiceBays[] }`.

This endpoint is an **additional read-only UX preview** so a UI can list available bays/technicians before the user submits. It is not required for booking correctness and does not reserve a resource; a concurrent booking may win before the client posts. The authoritative check is the locking/re-check inside the booking transaction. User-selected bay/technician would require a future `BookingRequest` contract extension.

### 3.5 Idempotent retry flow

- The consumer (browser SPA, mobile app, upstream service, or cURL harness) creates a UUID once per logical booking attempt and sends it in the `Idempotency-Key` header.
- On network timeout, the consumer retries the **same** request with the **same** key.
- The non-transactional `IdempotencyServiceImpl` pre-checks the key and request hash; an existing matching key replays the stored appointment (`201`), while a different hash returns `409`.
- `IdempotencyOperationExecutorImpl` owns the `@Transactional(REQUIRES_NEW)` write boundary. Inside it, `BookingIdempotencyHandler` reserves the key before resource locks with a native INSERT, calls the pure `BookingCoreService`, then attaches `appointment_id` with a native UPDATE. Failed writes roll back the reservation.
- A JPA `save()` cannot be used for this row: `IdempotencyKey` has a client-assigned primary key, so Spring Data would take the merge path instead of surfacing the duplicate-key conflict.
- Concurrent same-key requests: primary-key uniqueness blocks the second insert; the loser's write transaction rolls back, and `IdempotencyServiceImpl` re-reads the committed winner in a fresh read transaction for replay or payload-mismatch `409`.

### 3.6 Appointment read, list, and cancellation flows

- `GET /api/v1/appointments/{id}` returns one appointment or `404`.
- `GET /api/v1/appointments?dealershipId=&from=&to=` returns dealership schedule appointments that overlap the half-open window `[from, to)`, ordered by start time; all statuses are included. The window must satisfy `from < to`; an unknown dealership yields an empty list. This is not a customer-scoped view: there is no customer filter and no authentication; a customer "my appointments" endpoint is deferred.
- `DELETE /api/v1/appointments/{id}` sets `status = 'CANCELLED'` and returns `204`. Because availability queries only consider `CONFIRMED` appointments, the interval becomes free again. No separate reservation table exists to clean up. Cancelling an already-cancelled appointment is idempotent (`204`); a `COMPLETED` appointment returns `409`; unknown id returns `404`.

### 3.7 Concurrency and correctness

**The double-booking problem.** A naive "check availability → insert" allows two requests to both read "free" and both insert, producing overlapping appointments.

**Chosen strategy**

- **Transaction boundary:** the whole "select candidate → lock → re-check → insert" sequence runs in one database transaction.
- **Candidate selection is read-only:** availability and booking share the same read-only candidate query (qualifications + `NOT EXISTS` overlap). Booking pages it to one candidate per resource, then locks only the chosen rows by primary key; we deliberately do not put `FOR UPDATE` on the join/`NOT EXISTS` query or use `LIMIT 1 FOR UPDATE`, which would widen the lock footprint and duplicate the availability logic.
- **Locking:** lock the chosen technician row, then the chosen bay row with `SELECT ... FOR UPDATE`. Every booking using the same resource acquires the same row lock, serializing competing bookings for that resource.
- **Fixed lock order:** technician before bay, avoiding lock-order deadlocks between the two resources.
- **Re-check with a locking read:** after acquiring locks, re-query overlapping `CONFIRMED` appointments with `FOR UPDATE`. A plain snapshot read under `REPEATABLE READ` may not see a booking just committed by the transaction we waited for; a locking read reads the latest committed data.
- **Overlap predicate:** `a.start_time < :end AND a.end_time > :start` (half-open intervals; back-to-back allowed).
- **No automatic retry:** if the re-check finds a conflict, the transaction rolls back and the API returns `409`. The client may retry with the same `Idempotency-Key`; no server-side retry loop is used.

**Arbitrary times.** No 15-minute grid is required; `10:20` is a valid start time.

**Transaction isolation notes.** MySQL InnoDB runs with its default `REPEATABLE READ` isolation. The critical overlap decision is a locking read, which observes the latest committed rows rather than a stale snapshot; Hibernate's `hibernate.jdbc.time_zone` is intentionally not set because the entities use UTC `LocalDateTime`.

### 3.8 Alternatives considered and rejected

| Alternative | Why not chosen |
|---|---|
| **PostgreSQL exclusion constraint** (`EXCLUDE USING gist (tstzrange(...) WITH &&)`) | Would enforce ranges at DB level elegantly, but the chosen database is MySQL; not available. Documented as the natural upgrade path. |
| **Slot-allocation bucket table** | Considered as a MySQL-compatible DB-level guard: split each appointment into 15-minute buckets with `UNIQUE(technician_id, slot_start)` / `UNIQUE(service_bay_id, slot_start)`. Rejected: imposes a fixed 15-minute grid (10:20 would be invalid), adds N rows per appointment and more code; correctness is already achieved by locks. |
| **Redis distributed lock** | Not a durable system of record; lock expiry, failover, eviction, and dual-write ordering create failure modes. Redis could be a future **cache** for availability reads, not the correctness mechanism. |
| **Check-then-insert without locks** | Racy under concurrency; rejected. |

**Trade-off accepted:** MySQL has no DB-level range-exclusion constraint, so correctness depends on the application using the transaction and locks correctly. This will be demonstrated by concurrency tests (§3.10) and careful review.

### 3.9 Error handling and status semantics

- `400` — validation failure, malformed time, missing/invalid list window, or invalid idempotency key.
- `404` — unknown appointment, dealership, vehicle, or service type (depending on the endpoint).
- `409` — resource conflict (no available technician/bay, or a concurrent booking won), idempotency-key payload mismatch, or cancelling a `COMPLETED` appointment.
- `204` — successful cancellation, including idempotent cancellation of an already-cancelled appointment.
- All errors use the consistent envelope in §2.3 and include `traceId`.

### 3.10 Verification of the data flow

| Test level | What it validates |
|---|---|
| **Unit tests** | Half-open overlap predicate (back-to-back, arbitrary minutes such as 10:20), duration calculation, qualification matching, status rules, idempotency request hashing |
| **Integration tests (Testcontainers MySQL)** | Repository queries, Flyway migrations, booking happy path, bay busy → 409, technician busy → 409, unqualified technician excluded, read/list/cancel endpoints, cancellation frees the interval, cancellation of completed → 409, idempotent retry returns same appointment, idempotency mismatch → 409, back-to-back appointments allowed, Prometheus metrics exposure |
| **Concurrency tests** | 20-thread different-request booking for the same technician/bay interval: exactly one succeeds, the other 19 conflict, and one appointment exists. A two-thread same-key idempotency test creates one appointment and one idempotency record. Sequential overlapping requests return 409. |
| **Web/API tests (MockMvc)** | Request validation, status codes, error envelope, `Idempotency-Key` handling, list window semantics, API contract shape |
| **Manual** | cURL harness / OpenAPI UI for the demo video; structured ECS logs and Prometheus metrics inspected locally |

- Current suite: **88 tests, 0 failures** (23 API/integration, 2 seed, 1 schema/index, 1 context, 6 domain unit, 3 metrics unit, 52 service unit).
- Coverage report: not generated for this challenge; tests focus on business rules, orchestration, and the real MySQL transaction/locking path.
- Concurrency evidence: [BookingConcurrencyIntegrationTest](../src/test/java/org/pct/uss/BookingConcurrencyIntegrationTest.java) (20 different requests, same interval) and [IdempotencyIntegrationTest](../src/test/java/org/pct/uss/IdempotencyIntegrationTest.java) (same-key race); race and locking behavior are also documented in §3.7.

---

## 4. Technology Choices and Justifications

### 4.1 Core stack

| Technology | Role | Why chosen |
|---|---|---|
| **Java 21 (LTS)** | Language/runtime | Modern long-term-support Java; strong typing and maintainability; aligns with a Java/Spring backend role |
| **Spring Boot 4.2.1** | Application framework | Mature ecosystem for REST, DI, validation, Actuator, testing; conventional structure; easy Docker packaging |
| **Spring Web (MVC)** | REST layer | Standard request mapping, JSON via Jackson, bean validation, predictable exception handling |
| **Spring Data JPA / Hibernate** | Persistence | Entity mapping and repository abstraction; `@Lock(PESSIMISTIC_WRITE)` / `FOR UPDATE` support; native SQL available where tuning is needed |
| **MySQL 8** | System of record | ACID transactions and InnoDB row locks; familiar operational profile; Docker image. Trade-off: no exclusion constraints |
| **Flyway** | Schema migrations & seed | Versioned, repeatable schema evolution; reference/demo data as migrations; same migrations run in tests |
| **springdoc-openapi 3.x** | API contract | Generates OpenAPI 3 spec and Swagger UI from code; version 3.3.0 targets Spring Boot 4.2.x |
| **Micrometer + Spring Boot Actuator + OpenTelemetry + Prometheus + Tempo + Grafana** | Observability | Metrics, health, info, Prometheus scraping; OTel trace context generates `traceId`/`spanId`; Docker/prod exports OTLP traces to Tempo; Grafana provides metrics + traces UI |
| **JUnit 5 + AssertJ + Mockito** | Test framework | Standard Java testing stack; expressive assertions; Mockito for unit-level collaboration tests |
| **Testcontainers 2.x (MySQL)** | Integration tests | Real MySQL 8 in tests (not H2), exercising InnoDB locking behaviour; modules `testcontainers-mysql` + `testcontainers-junit-jupiter` |
| **Gradle 9.9.4 (wrapper)** | Build/dependency management | Reproducible build via wrapper; first-class Spring Boot Gradle plugin; CI-friendly |
| **Docker + Docker Compose** | Local run/demo | One-command local environment (MySQL + app); health checks; easy video demo |
| **Jackson** | JSON | Default Spring Boot JSON binding with validation-friendly DTOs |

**Spring Boot 4 version notes (verified against the scaffold):**
- Use `spring-boot-starter-webmvc`; the older `spring-boot-starter-web` starter is deprecated in Boot 4.
- Spring Boot 4 uses **Jackson 3** (`tools.jackson.*`) rather than Jackson 2.
- Testcontainers 2.x uses `org.testcontainers:testcontainers-mysql` and `org.testcontainers:testcontainers-junit-jupiter`; the old `org.testcontainers:mysql` coordinates belong to Testcontainers 1.x.
- `springdoc-openapi-starter-webmvc-ui:3.3.0` targets Spring Boot 4.2.x; `spring-boot-starter-test` is already brought in by the project's `spring-boot-starter-data-jpa-test`.

### 4.2 Database and persistence design choices

- **MySQL 8 over Postgres** for the challenge: chosen database; InnoDB row locks and ACID transactions provide the required guarantees. The missing exclusion-constraint feature is acknowledged and mitigated by application-level locking.
- **Relational schema:** normalized for resources/customers/vehicles; `appointments` is the central transactional table; `technician_qualifications` is a many-to-many bridge.
- **UTC `DATETIME(6)`:** avoids timezone ambiguity; input offsets are converted once at the boundary. The dealership timezone is intentionally not stored until opening-hours logic needs it.
- **Derived `end_time` stored:** enables indexed overlap queries and a DB check.
- **JPA + targeted native SQL:** JPA for CRUD/entity mapping; native/JPQL queries for overlap and locking hints to keep SQL explicit and reviewable.
- **Flyway:** schema and reference data are versioned; seeding is required for service types and demo resources.
- **No Redis for correctness:** Redis is a useful cache/soft-lock technology for a larger system, but the database transaction is the source of truth. See §3.8.

### 4.3 Build, test, and delivery tooling

- Gradle wrapper for reproducible builds (`./gradlew`), Spring Boot Gradle plugin.
- JUnit 5 + AssertJ + Mockito for unit tests; MockMvc for web layer.
- Testcontainers for a real MySQL 8 in integration tests.
- Docker Compose for local run and demo.
- springdoc for OpenAPI; a cURL harness in the README for the mocked frontend.
- Commands: `GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew test` (Testcontainers requires Docker), or `docker compose up --build` for the full local demo.
- CI is not configured for this challenge; changes were reviewed through feature branches and pull requests. No coverage report is produced.

### 4.4 Alternatives considered

| Alternative | Assessment |
|---|---|
| **PostgreSQL** | Best fit for a DB-level range exclusion constraint, but MySQL is the selected stack; documented as future option |
| **Redis as the lock / source of truth** | Not durable enough for a booking invariant; useful only as future cache/soft-lock |
| **H2 for tests** | Rejected; would not exercise InnoDB locking semantics |
| **Microservices** | Overkill for scope; adds distributed consistency complexity |
| **Slot-allocation table** | Rejected due to fixed-grid restriction and write amplification (see §3.8) |
| **NoSQL document store** | Relational relationships (customer/vehicle/technician/bay/qualification) and ACID transactions fit better |

**Security and privacy choices** (also summarized in §2.5): parameterized queries, DTO validation, secrets via environment, no PII in logs, least-privilege DB user; authentication out of scope for the challenge.

---

## 5. Observability Strategy

> Operational commands, metric catalog, curl checks, and trace-ID correlation are in the [Observability Guide](observability.md).

### 5.1 Logging

- **Profile-aware console logs:** the `local` profile uses a readable pattern with `traceId`/`spanId`; the `prod` profile (used by Docker Compose) enables Spring Boot ECS JSON via `logging.structured.format.console=ecs`. ECS output is one JSON object per line with timestamp, log level, logger, service name, message, and MDC fields.
- MDC carries `traceId`/`spanId` through the request; they are populated by OpenTelemetry tracing, not from a client-supplied header.
- Event messages use key-value fields (for example `booking_succeeded appointmentId=... dealershipId=...`, `idempotent_replay key=...`, `appointment_cancelled appointmentId=...`). No customer PII (name/email/phone) or raw request bodies are logged; IDs and outcomes are sufficient.
- Key events: booking success/conflict/validation error, availability check, idempotent replay, cancellation, and cancellation no-op for an already-cancelled appointment.
- Log levels: INFO for successful operations/replays; WARN for conflicts, validation failures, and not-found cases; ERROR for unexpected failures.

### 5.2 Metrics (Micrometer, `/actuator/prometheus`)

| Metric | Type | Tags / purpose |
|---|---|---|
| `appointments.bookings` | Counter | `outcome` = `success` / `conflict` / `validation_error` / `not_found` / `error` |
| `appointments.booking.duration` | Timer | booking handling latency, tagged by `outcome` |
| `appointments.availability.requests` | Counter | availability query volume, tagged by `available` |
| `appointments.availability.duration` | Timer | availability query latency, tagged by `available` |
| `appointments.idempotent.replays` | Counter | idempotent replays (recorded through `IdempotencyHandler.onReplay`) |
| `http.server.requests` | Auto (Spring) | HTTP latency/errors by route |

Metrics are recorded by `MetricsAspect` AOP advice; service and handler logic has no direct metrics dependency. Prometheus exposes the names with `_total` suffixes for counters and `_seconds` for timers; `ObservabilityIntegrationTest` asserts the endpoints, metric names, and outcome labels.

### 5.3 Health and readiness

- `/actuator/health` — DB connectivity and application health.
- `/actuator/info` — build/version information.
- `/actuator/prometheus` — scraping endpoint.
- Docker Compose: MySQL has a healthcheck and the app waits for it; the app healthcheck calls `/actuator/health`.

### 5.4 Tracing

- **Trace generation:** Spring Boot's OpenTelemetry tracing starter generates `traceId`/`spanId` at the server entry point. These IDs are placed in MDC and used for log correlation and the error envelope.
- **Not client-supplied:** the backend does not use a client `X-Request-Id` as `traceId`. A browser/mobile client may send a `traceparent` only if it is itself instrumented; otherwise the server creates the trace. A client correlation id is a separate concern and is not trusted as a trace id.
- **Propagation:** W3C `traceparent` context is propagated to downstream services, so a distributed call chain shares one trace.
- **Export:** the `prod`/Docker profile exports OTLP traces to Tempo (`http://tempo:4318/v1/traces`); the local profile keeps tracing export disabled. Prometheus scrapes `/actuator/prometheus`; Grafana visualizes metrics and traces. Log OTLP export is disabled. Sampling is set to 1.0 for the demo.
- Grafana is available at `http://localhost:3000` in the Docker demo (Prometheus and Tempo data sources provisioned). Current trace depth is the HTTP server span; custom child spans for internal phases are future work.

### 5.5 Dashboards and alerts (production readiness)

- Suggested dashboards: booking outcome rate, conflict rate, p95/p99 booking latency, availability latency, DB connection pool usage.
- Suggested alerts: spike in `conflict` outcomes (contention or bug), `5xx` rate, DB connection exhaustion.
- Not implemented in the challenge; documented for production readiness.

### 5.6 Implementation status

| Concern | Status |
|---|---|
| Structured JSON logs | Implemented in `prod` profile (Docker); `local` profile uses readable console logs; `traceId`/`spanId` from MDC |
| Micrometer metrics | Implemented — custom booking/availability/replay metrics; Prometheus endpoint tested |
| Actuator health/prometheus | Implemented and covered by integration/manual checks |
| Tracing | OpenTelemetry trace context active; OTLP exports to Tempo and Grafana/dashboard UI in Docker/prod; local export disabled |
| Dashboards/alerts | Documented only (future) |

---

## 6. AI Collaboration (Design and Implementation)

### 6.1 Strategy

I used the AI coding agent as a **design partner, implementation assistant, and reviewer**, not as the decision-maker. I supplied the challenge, fixed constraints (Java 21 / Spring Boot 4 / MySQL 8, backend-only, short delivery window), and reviewed each proposed change. The agent worked on feature branches, ran tests, and opened pull requests; I reviewed and merged them. The final design and decisions remain my responsibility.

### 6.2 Design-phase collaboration log

| Step | AI contribution | My verification / decision |
|---|---|---|
| Scenario selection | Summarized the scenarios; compared backend depth, fit with my strengths, demo clarity, and verification story | I selected **Scenario A** because the resource-constrained booking problem gives the strongest concurrency/design story |
| Data model | Proposed an initial ERD and domain model | I reviewed relationships and fields; removed unused `dealerships.timezone`; confirmed UTC and half-open assumptions |
| Concurrency options | Proposed pessimistic locking and a slot-allocation table as a MySQL-compatible defence-in-depth | I challenged complexity and the 15-minute alignment constraint; we removed the slot table and kept pessimistic locks + locking-read recheck |
| Alternative comparison | Explained why Redis is not a durable source of truth and why MySQL lacks exclusion constraints | I accepted the reasoning; documented trade-offs and the future Postgres path |
| Diagrams & docs | Generated ERD and architecture diagrams; drafted the design document and working notes | I reviewed each diagram, corrected the schema, and edited the decisions and wording |

### 6.3 Code-phase collaboration log

| Area | AI contribution | Review / verification |
|---|---|---|
| Booking core | Implemented the transactional booking flow, lock order, and overlap re-check; added unit and integration tests | Reviewed the transaction boundary and lock order; tests exercise real MySQL locking and the existing service-level conflicts |
| Idempotency | Proposed optional key support, then refactored through several review rounds | Review changed the design: separate `BookingIdempotencyHandler`, generic Template Method, key moved into `IdempotentCommand`, declarative transaction boundaries, and improved naming |
| Persistence edge cases | Implemented idempotency storage and tests | JPA `save()` was rejected for the client-assigned key because it takes the merge path; native INSERT/UPDATE is used instead |
| Time handling | Implemented UTC conversion and regression tests | Confirmed that setting `hibernate.jdbc.time_zone` shifts `LocalDateTime` values in this setup; it is intentionally not set |
| Observability | Implemented Micrometer metrics, profile-aware logging (local console text, prod ECS JSON), and tests; later moved metric recording from service logic to AOP at review request | Verified metric names/outcome labels through `/actuator/prometheus`, and confirmed `traceId`/`spanId` in structured logs |
| Tests and review | Added tests and reformatted unit tests to Given-When-Then naming/sections | Rejected tests that only mocked repository behavior as proof of locking; retained integration and concurrency coverage |

### 6.4 Examples of AI over-reach corrected

- The first design retained a slot-allocation table "for defence-in-depth"; after questioning the alignment restriction and write amplification, it was removed.
- The initial `dealerships` table included `timezone` with no current use; it was removed and recorded as a future addition when opening hours are introduced.
- The initial idempotency orchestration used `TransactionTemplate` manually; the final design uses a separate operation executor with declarative `@Transactional(REQUIRES_NEW)` boundaries.
- The outer service initially injected a concrete `BookingIdempotencyHandler`; it now depends on the `IdempotencyHandler` interface with an explicit qualifier.
- The class name `IdempotencyTransactionService` exposed an implementation detail; it was renamed to `IdempotencyOperationExecutor` so the abstraction names the operation execution role.
- Unit tests were reformatted to `given..._when..._then...` method names and explicit Given-When-Then sections; exception tests use `catchThrowable`.
- Metrics recording was initially implemented directly inside booking/availability/handler logic; after review it was moved to AOP aspects so timing and outcome mapping no longer leak into business logic.

### 6.5 Ownership and limitations

- AI-generated content was reviewed, tested, and treated as a draft; I remain responsible for every decision and for the final code.
- The agent did not push or merge to `main`; feature branches were reviewed through pull requests.
- The codebase includes explicit trade-offs (MySQL row locks instead of exclusion constraints, no slot table, no distributed cache) and known future work (vehicle onboarding, user-selected resources, dashboards/alerts, deeper child spans/production collector operations).
- A full, chronological narrative with more examples is in [AI Collaboration Narrative](ai-collaboration.md).

### 6.6 Evidence and reproduction

- Repository: [github.com/pctiien/unified-service-scheduler](https://github.com/pctiien/unified-service-scheduler)
- Quick start, API examples, demo commands, and test instructions: [README](../README.md)
- Test evidence: 88 automated tests, 0 failures; see [Testing and verification](context/TESTING.md)
- Demo walkthrough: [demo-script.md](demo-script.md)
