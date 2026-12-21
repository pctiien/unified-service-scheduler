# AI Collaboration Narrative

This project was developed collaboratively with an AI coding agent. The AI contributed to design exploration, implementation, review responses, documentation, and test generation. I supplied the challenge constraints, reviewed each proposal and diff, ran the tests, and remained responsible for the final design, code, and merge decisions. The agent worked on feature branches and opened pull requests; it did not push or merge to `main`.

## 1. How the collaboration was structured

I used the agent in three roles:

1. **Design partner and critic** — compare alternatives (MySQL row locks vs. a slot table vs. Redis, pessimistic vs. optimistic locking, idempotency placement, observability design), then challenge the reasoning.
2. **Implementation assistant** — write code and tests on feature branches, run the test suite, and keep documentation in sync.
3. **Reviewer** — re-check consistency between decisions, code, tests, and the context pack after each change.

The workflow was deliberately incremental:

- one feature per branch;
- the AI committed locally and opened a pull request;
- I reviewed the branch, requested changes, and merged when satisfied;
- no AI push or merge to `main`.

This was not a "one prompt, accept the output" process. Several important designs changed after review.

## 2. Design-phase decisions

The AI helped compare the four challenge scenarios and map the requirements, but I selected **Scenario A**. It proposed the initial ERD and domain model; I reviewed relationships and removed unused fields such as `dealerships.timezone`.

For correctness, the AI initially suggested a slot-allocation table as MySQL-compatible defence-in-depth. I challenged the fixed 15-minute grid and the write amplification. We removed the table and kept **pessimistic row locks on the chosen technician and bay, followed by a locking-read overlap re-check**. The design document records why this is correct under concurrent requests and why the availability join query itself is not locked.

The idempotency design was discussed in terms of retries, duplicate keys, and partial failures. The agent proposed optional client-generated keys and replay/conflict semantics. I kept the requirement that the key is optional (a normal `POST` without a key is a new booking attempt) and that an existing key is compared by a canonical request hash.

## 3. Code-phase collaboration and review feedback

### 3.1 Booking and concurrency

The AI implemented the transactional booking flow and the locking strategy. Tests use a real MySQL 8 container so that row-lock and locking-read behaviour is exercised rather than mocked. The service-level tests cover conflicts and lock order; integration tests cover the real database path.

I reviewed that the candidate query stays read-only and that only the chosen technician and bay rows are locked by primary key. The AI also implemented tests for missing resources, unavailable resources, selected resource disappearance, and overlap at re-check.

### 3.2 Idempotency architecture changed after review

The first idempotency implementation put most behavior in the outer booking service. My review changed the design:

- **Strategy + Template Method:** the command-specific idempotency details moved into a separate `BookingIdempotencyHandler` (Strategy), while `IdempotencyServiceImpl` owns the generic flow.
- **Declarative transactions:** an earlier version used a manual `TransactionTemplate`. I asked for Spring `@Transactional` with appropriate propagation. The final design has a separate `IdempotencyOperationExecutor` with `REQUIRES_NEW` boundaries, so the non-transactional orchestrator can catch a duplicate-key failure after rollback and re-read the winner.
- **Key in the command:** the idempotency key moved from a separate method parameter into `IdempotentCommand` / `BookingCommand`. This keeps the command self-contained and removes key plumbing from the generic signature.
- **Naming:** `IdempotencyTransactionService` exposed an implementation detail; it was renamed `IdempotencyOperationExecutor`. The outer booking service became `BookingServiceImpl`, and the pure booking core became `BookingCoreService`.
- **Injection:** the outer service depends on the `IdempotencyHandler` interface with an explicit bean qualifier, not on the concrete handler class.
- **Attach semantics:** `appointment_id` on the idempotency row is used to rebuild the stored `BookingResult` on replay, and the unique foreign key enforces the one-to-one relationship. The reservation and the appointment write roll back together when the write transaction fails.

### 3.3 Persistence edge cases found during implementation

The client-assigned `IdempotencyKey` primary key caused JPA `save()` to take the merge path instead of producing a duplicate-key conflict. The final implementation uses native `INSERT`/`UPDATE` statements and documents why. This was caught while writing the duplicate-key and concurrent-retry tests.

Setting `hibernate.jdbc.time_zone` caused a seven-hour shift for `LocalDateTime` values in tests. The property was removed; the application normalizes input to UTC explicitly and a regression test asserts the literal UTC values in MySQL. This decision is recorded in the context pack and design document.

Testcontainers lifecycle caused intermittent stale-port failures when multiple Spring contexts were used. The integration test base now starts one singleton MySQL container for the test JVM.

### 3.4 Appointment read/list/cancel

The remaining D3 endpoints were implemented on a separate feature branch. The list endpoint uses the half-open window `[from, to)` and returns appointments that overlap it, ordered by start time. Cancellation changes the status to `CANCELLED` and is idempotent for an already-cancelled appointment; a `COMPLETED` appointment returns `409`. Tests cover the interval becoming free after cancellation and the idempotent second `DELETE`.

### 3.5 Observability, then an AOP refactor

The first observability implementation injected `AppointmentMetrics` and recorded timing/outcome logic directly in `BookingServiceImpl`, `AvailabilityServiceImpl`, and `BookingIdempotencyHandler`. I reviewed it and pointed out that metrics are cross-cutting and should not touch business logic.

The final implementation uses:

- annotations `@TrackBooking`, `@TrackAvailability`, and `@TrackIdempotentReplay`;
- `MetricsAspect`, which owns timing, exception-to-outcome mapping, and Micrometer calls;
- `AppointmentMetrics` as a thin registry wrapper used only by the aspect;
- `IdempotencyHandler.onReplay` as the replay signal required by the generic idempotency flow.

Logging remains in the service layer for now because event content is part of the application's narrative; metrics are fully AOP-driven. The `local` profile emits readable console logs, while `prod` (used by Docker Compose) emits ECS JSON.

## 4. What I verified rather than trusting

- MySQL 8 does not have PostgreSQL-style range-exclusion constraints; correctness rests on the transaction, row locks, and locking-read re-check.
- A fixed slot table would reject arbitrary start minutes such as `10:20`, which the requirements allow.
- Idempotency keys must be generated by the consumer; generating a new key per request would make retries indistinguishable.
- A locking read, not a plain snapshot read, is required for the overlap decision under MySQL `REPEATABLE READ`.
- `hibernate.jdbc.time_zone` must not be set with UTC `LocalDateTime` in this setup.
- Duplicate-key handling requires a non-transactional outer orchestrator; annotating the orchestrator itself would make the rollback/re-read flow impossible.
- Metrics must be observable through `/actuator/prometheus`; `ObservabilityIntegrationTest` verifies metric names and outcome labels after real API calls.
- In the `prod`/Docker profile, structured logs are ECS JSON and carry OpenTelemetry `traceId`/`spanId` from MDC; the `local` profile uses readable console logs. The `prod` profile exports OTLP traces to Tempo; Grafana (with Prometheus metrics and Tempo traces) is available at `http://localhost:3000` in the Docker demo.

## 5. Examples of AI proposals that were corrected

- Slot-allocation table suggested for defence-in-depth → removed after the fixed-grid and write-amplification trade-off was questioned.
- Manual `TransactionTemplate` for idempotency → replaced by declarative transaction boundaries in a separate executor.
- `BookingIdempotencyHandler` injected as a concrete class → injected as the `IdempotencyHandler` interface with a qualifier.
- Idempotency key passed as an extra service parameter → moved into `IdempotentCommand` / `BookingCommand`.
- `IdempotencyTransactionService` naming → `IdempotencyOperationExecutor` because transaction is an implementation detail.
- Metrics recorded directly in service logic → recorded by `MetricsAspect` AOP advice.
- Unit tests with method names such as `duplicateKeyReplaysStoredWinner` → renamed to Given-When-Then form and bodies sectioned with `// given`, `// when`, `// then`.

## 6. Verification and current limits

The current suite has **88 automated tests and 0 failures**. It includes unit tests, MockMvc API tests, real MySQL integration tests, a 20-thread different-request double-booking test, a two-thread same-key booking test, a duplicate-key/retry test, appointment read/list/cancel tests, and Prometheus metric assertions.

Known limits are documented in the design and context docs:

- No coverage report is generated for the challenge.
- Authentication/authorization, vehicle onboarding, user-selected resources, dashboards/alerts, deeper custom child spans, and production collector operations are future work.
- AI-generated code was reviewed and tested, but the human owner remains responsible for every decision and for the final submission.

## 7. Evidence

- [System Design Document](system-design.md)
- [README](../README.md)
- [Demo Script](demo-script.md)
- [Test map](context/TESTING.md)
- Git history and pull requests in [pctiien/unified-service-scheduler](https://github.com/pctiien/unified-service-scheduler)
