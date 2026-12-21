# Testing and verification

## Commands

```bash
# All tests (Docker must be running for Testcontainers)
GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew test

# Local MySQL + app
docker compose up -d mysql
GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew bootRun

# Manual smoke
curl http://localhost:8080/actuator/health
curl http://localhost:8080/v3/api-docs
```

- If `~/.gradle` is not writable (sandbox), set `GRADLE_USER_HOME` as above. Outside a sandbox, `./gradlew test` should work directly.
- Tests use **Testcontainers MySQL 8**; Docker must be running. MySQL Compose and Testcontainers are separate.
- Local `bootRun` uses `DB_URL`/`DB_USER`/`DB_PASSWORD` defaults pointing at `localhost:3306/uss` (`uss`/`uss`).
- The default profile is `local` (readable console logs); Docker Compose sets `prod`, which enables ECS JSON logs.

## Current tests (snapshot: 88 total, 0 failures)

| Test class | Count | What it covers |
|---|---:|---|
| `AppointmentApiIntegrationTest` | 7 | GET by id, 404, list overlap/order/status, invalid window, cancel frees interval and is idempotent, unknown cancel, completed cancel |
| `BookingConcurrencyIntegrationTest` | 1 | 20 different requests for the same technician/bay interval: exactly one booking, 19 conflicts, one row |
| `BookingApiIntegrationTest` | 8 | POST happy path + UTC DB regression, back-to-back, overlapping → 409, all bays busy → 409, validation → 400, unknown vehicle → 404, availability response, server-generated traceId |
| `IdempotencyIntegrationTest` | 6 | Replay, payload mismatch, invalid key, failed-booking rollback/retry, duplicate PK, concurrent same-key |
| `ObservabilityIntegrationTest` | 1 | AOP-recorded booking/replay/availability metrics + outcome labels exposed on `/actuator/prometheus` |
| `SeedDataIntegrationTest` | 2 | Seed reference counts; availability queries respect qualifications and dealership scope |
| `SchemaIndexIntegrationTest` | 1 | V4 index migration matches access patterns; superseded indexes are gone |
| `UssApplicationTests` | 1 | Spring context loads |
| `TimeIntervalTest` | 6 | Half-open overlap, back-to-back, arbitrary minutes, invalid intervals |
| `AppointmentMetricsTest` | 3 | Booking/availability counters+timers and replay counter via `SimpleMeterRegistry` |
| `AppointmentServiceImplTest` | 8 | Read, 404, list UTC window mapping, invalid window, confirmed/cancelled idempotent cancel, completed conflict, missing cancel |
| `BookingServiceImplTest` | 4 | Outer service delegates to generic idempotency with handler, supports null key, translates conflict, propagates validation |
| `BookingIdempotencyHandlerTest` | 9 | Hash normalization/ignoring key, lookup mapping, native reserve/attach, perform delegation, null-key perform |
| `BookingCoreServiceImplTest` | 12 | Pure booking core: happy path, UTC, lookups, conflicts, lock order, page limit |
| `IdempotencyServiceImplTest` | 9 | Generic orchestration: null key, new key, replay, mismatch, duplicate-key recovery, validation |
| `IdempotencyOperationExecutorImplTest` | 4 | Find/no-key/keyed transaction boundary delegation and operation order, null-key command |
| `AvailabilityServiceImplTest` | 6 | Mockito unit tests: not-found lookups, unavailable combinations, sorted candidates, UTC/unpaged query arguments |

## Test infrastructure notes

- `AbstractIntegrationTest` starts one **singleton** MySQL 8 container in a static initializer, with `@ServiceConnection`:
  - package/class: `org.testcontainers.mysql.MySQLContainer` (Testcontainers 2.x class is **not generic**, unlike 1.x);
  - the JUnit `@Testcontainers`/`@Container` per-class lifecycle was deliberately removed: with several Spring contexts, per-class container start/stop caused intermittent stale-port connection failures. The container lives for the test JVM and Ryuk cleans it up;
  - tests share the same DB; integration tests clean `idempotency_keys` then `appointments` before/after as needed.
- `AppointmentApiIntegrationTest`, `BookingApiIntegrationTest`, and `IdempotencyIntegrationTest` clean `idempotency_keys` then `appointments` before and after each test; they use the reference/demo seed for IDs.
- `@AutoConfigureMockMvc` is from `org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc` in Boot 4.
- Direct JDBC fixture inserts use `yyyy-MM-dd HH:mm:ss` strings to avoid JDBC timezone conversion ambiguity.
- The UTC regression test reads `start_time`/`end_time` back through `JdbcTemplate` and asserts literal UTC values.
- `SchemaIndexIntegrationTest` reads `information_schema.statistics` to assert the V4 indexes and the removal of superseded ones.
- `AppointmentServiceImplTest`, `BookingServiceImplTest`, `BookingIdempotencyHandlerTest`, `BookingCoreServiceImplTest`, `IdempotencyServiceImplTest`, `IdempotencyOperationExecutorImplTest`, and `AvailabilityServiceImplTest` are **Mockito unit tests**; repository interfaces are mocked. They verify orchestration/conflict handling, not JPQL execution. Repository query behavior remains covered by `SeedDataIntegrationTest` and the API integration tests.
- `IdempotencyOperationExecutorImpl` uses declarative `@Transactional(REQUIRES_NEW)` boundaries; the unit test checks delegation order and the integration test exercises real transaction rollback/replay behavior.
- `IdempotencyIntegrationTest` uses the real MySQL container; the concurrent-same-key test calls `BookingService.book` from two threads and asserts one appointment / one key.
- Unit tests follow Given-When-Then: method names use `given..._when..._then...` and bodies use explicit `// given`, `// when`, `// then` sections; exception tests capture with `catchThrowable`.
- Observability tests use `SimpleMeterRegistry` to verify metric names/tags; `ObservabilityIntegrationTest` checks the Prometheus endpoint after a real booking, replay, availability request, and conflict. Metrics are recorded by `MetricsAspect` AOP advice; service and handler unit tests do not assert metrics.
- Logging is profile-aware: `application-local.yaml` sets a readable console pattern, `application-prod.yaml` sets `logging.structured.format.console=ecs`; both include OTel `traceId`/`spanId` from MDC. The prod profile also exports OTLP traces to Tempo (viewed in Grafana); local export remains disabled.
- Gradle `testLogging` prints each passed/skipped/failed test to the console.

## Still planned

- Structured-log output assertions (metrics are covered; log JSON shape is manually verified).

## Do not

- Do not replace MySQL Testcontainers with H2.
- Do not drop the UTC regression test, the `traceId` assertions, or the V4 index assertions.
- Do not use `hibernate.jdbc.time_zone` with `LocalDateTime` again.
- Do not treat mocked-repository service tests as proof of JPQL/locking behavior; repository query/lock semantics need integration tests.
- Do not change idempotency reservation to `save()`/`saveAndFlush()`: `IdempotencyKey` has a client-assigned PK, so JPA would take the merge path; use the native INSERT/UPDATE reserved for this case.
- Do not add `@Transactional` to `IdempotencyServiceImpl.execute` or annotate methods called bottom-up within the same bean: the outer orchestrator must stay non-transactional, and self-invocation bypasses Spring proxies. The transaction boundary belongs in `IdempotencyOperationExecutorImpl`.
