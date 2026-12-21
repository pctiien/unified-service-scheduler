# Demo Script and Video Outline

Target length: **5–10 minutes**. The script assumes the Compose stack is running and uses the seed data (`vehicleId=1`, `serviceTypeId=2` = Brake Repair / 90 minutes, `dealershipId=1`, technician `1`, bays `1` and `2`).

## Preparation

```bash
docker compose up --build
# wait for the app healthcheck
curl -s http://localhost:8080/actuator/health
```

Set a shell variable:

```bash
export BASE=http://localhost:8080
```

If `jq` is installed, use it to capture the booking id; otherwise read it from the response and set `APPT_ID` manually.

## 1. Introduction (0:00–0:45)

Show the README and say:

> This is a backend implementation of Keyloop Scenario A: a customer books a service appointment only if both a qualified technician and a service bay are free for the full service interval. The main challenge is preventing double-booking under concurrent requests.

Show the [System Design Document](system-design.md) and the architecture diagram.

## 2. Architecture and correctness (0:45–2:00)

Walk through:

- controller → application service → repository → MySQL;
- read-only candidate selection;
- technician and bay rows locked in a fixed order (`SELECT ... FOR UPDATE`);
- locking-read overlap re-check before the appointment insert;
- half-open intervals `[start, end)` and arbitrary start minutes.

Key sentence:

> Correctness is enforced in one database transaction; no slot table or Redis lock is used as the source of truth.

## 3. Health and API contract (2:00–2:30)

```bash
curl -s "$BASE/actuator/health"
curl -s "$BASE/v3/api-docs" | head -c 300
```

Open Swagger UI: `http://localhost:8080/swagger-ui.html`.

## 4. Availability preview (2:30–3:15)

```bash
curl -sG "$BASE/api/v1/dealerships/1/availability" \
  --data-urlencode serviceTypeId=2 \
  --data-urlencode startTime=2026-12-21T10:20:00+07:00
```

Explain that this is a read-only preview: it lists candidate technicians and bays but does not reserve anything.

## 5. Booking and idempotency (3:15–5:30)

Generate a key and book:

```bash
export KEY=demo-$(date +%s)

curl -s -i -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T10:20:00+07:00"}'
```

Repeat the exact request:

```bash
curl -s -i -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T10:20:00+07:00"}'
```

Point out:

- both return `201`;
- the appointment id is the same;
- only one appointment row exists.

Change the payload with the same key:

```bash
curl -s -i -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T11:00:00+07:00"}'
```

Expected: `409 APPOINTMENT_CONFLICT` because the key is already associated with a different payload.

If you want to show a fresh overlapping booking:

```bash
curl -s -i -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2026-12-21T10:30:00+07:00"}'
```

Expected: `409`; no second appointment is inserted.

## 6. Read, list, and cancel (5:30–7:00)

Read the appointment (replace `APPT_ID` with the id from the booking response):

```bash
curl -s "$BASE/api/v1/appointments/$APPT_ID"
```

List by dealership and window:

```bash
curl -sG "$BASE/api/v1/appointments" \
  --data-urlencode dealershipId=1 \
  --data-urlencode from=2026-12-21T11:00:00+07:00 \
  --data-urlencode to=2026-12-21T12:30:00+07:00
```

The booking starts at `10:20` and overlaps the window, so it is included. Results are ordered by start time and include all statuses.

Cancel:

```bash
curl -s -i -X DELETE "$BASE/api/v1/appointments/$APPT_ID"
```

Expected: `204`. Repeat the same `DELETE`; it is idempotent and still returns `204`.

Show that the interval is free again:

```bash
curl -sG "$BASE/api/v1/dealerships/1/availability" \
  --data-urlencode serviceTypeId=2 \
  --data-urlencode startTime=2026-12-21T10:20:00+07:00
```

## 7. Observability — metrics, logs, Grafana (7:00–8:00)

Show metrics:

```bash
curl -s "$BASE/actuator/prometheus" | grep -E 'appointments_(bookings|booking_duration|availability|idempotent)'
```

Show structured logs (when using Compose):

```bash
docker compose logs --tail=20 app
```

Open Grafana (metrics + traces):

```bash
# Grafana: http://localhost:3000  (admin / admin)
# Dashboard: Unified Service Scheduler
# Prometheus UI: http://localhost:9090
# Trace: Grafana -> Explore -> Tempo -> service "uss"
```

Optionally copy the `traceId` from an error response (section 5) and search it in Grafana Explore (Tempo).

Point out:

- ECS JSON logs in Docker/prod;
- `traceId` and `spanId` from OpenTelemetry/MDC;
- OTLP traces are exported to Tempo and visualized in Grafana by the `prod` profile; Prometheus scrapes the app metrics; current trace depth is the HTTP server span;
- metrics are recorded by `MetricsAspect` AOP advice around `@TrackBooking`, `@TrackAvailability`, and `@TrackIdempotentReplay` methods;
- no PII or raw request bodies.

## 8. Tests and closing (8:00–9:00)

```bash
GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew test
```

Mention:

- 88 tests, 0 failures;
- Testcontainers MySQL 8, not H2;
- 20-thread different-request double-booking test, same-key concurrency test, duplicate-key/retry test, locking/re-check tests, read/list/cancel tests, and Prometheus metric assertions;
- AI-assisted design and implementation, reviewed through feature branches and pull requests; the design doc and AI narrative record the corrections and trade-offs.

Close on the main guarantee:

> A booking is confirmed only inside a transaction that locks the chosen technician and bay, re-checks overlap with a locking read, and commits the appointment; retries are idempotent and the whole flow is observable.

## Cleanup

```bash
docker compose down -v
```

Only do this after the demo; it removes the local demo database volume.
