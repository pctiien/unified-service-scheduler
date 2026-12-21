# Observability Guide — Metrics, Logs, and Trace IDs

This guide explains what observability the Unified Service Scheduler exposes, how to inspect it after starting the service with Docker or locally, and the tracing limits.

## 1. What is available

| Signal | Where | Status |
|---|---|---|
| Metrics | `/actuator/prometheus` | Implemented with Micrometer; exposed as Prometheus text |
| Health | `/actuator/health` | Implemented |
| Structured logs | `prod` profile / Docker Compose console | ECS JSON |
| Readable local logs | `local` profile (default) | Spring Boot console pattern |
| Trace context | `traceId`/`spanId` in logs and error envelope | Active |
| Trace UI | Jaeger at `http://localhost:16686` (Docker/prod) | Implemented; local profile has OTLP export disabled |
| `/actuator/traces` | — | Does not exist; this is not a Spring Actuator endpoint |

Metrics are **aggregated** values. A `traceId` links an individual request to its log lines; it is not a metric label. Trace labels are intentionally avoided because per-request IDs would create unbounded Prometheus cardinality.

## 2. Start the service

### Docker Compose (ECS JSON logs)

```bash
docker compose up --build
```

The app runs with `SPRING_PROFILES_ACTIVE=prod`, so Docker logs are ECS JSON and OTLP traces are exported to Jaeger. Open `http://localhost:16686`, choose service `uss`, and search for a trace.

### Local (readable logs)

```bash
docker compose up -d mysql
GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew bootRun
```

`local` is the default profile. To force it explicitly:

```bash
SPRING_PROFILES_ACTIVE=local ./gradlew bootRun
```

## 3. Health and Actuator endpoints

```bash
export BASE=http://localhost:8080

curl -s "$BASE/actuator/health" | jq 
curl -s "$BASE/actuator/info" | jq
curl -s "$BASE/actuator/prometheus" | head
```

Configured exposure in `application.yaml`:

```yaml
management:
  endpoints:
    web:
      exposure:
        include: health,info,prometheus
```

## 4. Metrics

### 4.1 Metric catalog

The Prometheus names below are the names exposed at `/actuator/prometheus`; Micrometer converts dots to underscores and adds `_total`/`_seconds` suffixes.

| Prometheus metric | Type | Tags | Meaning |
|---|---|---|---|
| `appointments_bookings_total` | Counter | `outcome` = `success`, `conflict`, `validation_error`, `not_found`, `error` | Booking service outcomes |
| `appointments_booking_duration_seconds_count` / `_sum` | Timer | `outcome` | Booking handling latency and count |
| `appointments_availability_requests_total` | Counter | `available` = `true` / `false` | Availability checks by result |
| `appointments_availability_duration_seconds_count` / `_sum` | Timer | `available` | Availability latency and count |
| `appointments_idempotent_replays_total` | Counter | — | Confirmed idempotent replays |
| `http_server_requests_seconds_*` | Timer (auto) | route/status/etc. | Spring HTTP server metrics |

Metric scope notes:

- `success` covers a normal booking and a replay that returns the stored appointment; `appointments_idempotent_replays_total` distinguishes replays.
- `validation_error` is recorded when the booking service throws `RequestValidationException` (for example, an invalid idempotency key). DTO validation rejected by Spring MVC before the service method is not counted in `appointments_bookings_total`.
- `availability` metrics are recorded only when the availability service returns a result; missing service type/dealership exceptions do not increment the availability counter.
- Metrics are stored in the app's in-memory `MeterRegistry`. They reset when the process/container restarts. A Prometheus server is needed to retain samples over time; this repository's Compose file does not include Prometheus.

### 4.2 How metrics are recorded

Metrics are cross-cutting and recorded by `MetricsAspect` AOP advice:

- `@TrackBooking` on the booking service entry point — timer + exception-to-outcome mapping.
- `@TrackAvailability` on the availability check — timer + `available` tag.
- `@TrackIdempotentReplay` on the booking handler's `onReplay` callback — replay counter.

Service and handler logic does not inject `AppointmentMetrics` or manually time methods. `AppointmentMetrics` is the thin Micrometer registry wrapper used by the aspect.

### 4.3 Check metrics

```bash
curl -s "$BASE/actuator/prometheus" \
  | grep -E '^appointments_|^http_server_requests'
```

Example lines:

```text
appointments_bookings_total{outcome="success"} 1.0
appointments_booking_duration_seconds_count{outcome="success"} 1.0
appointments_availability_requests_total{available="true"} 1.0
appointments_idempotent_replays_total 1.0
```

Counters/timers for an outcome do not exist until that event has happened at least once.

### 4.4 Trigger metrics with curl

Use a fresh start time/key per run if you want clean counts:

```bash
START="2027-01-15T10:20:00+07:00"
KEY="metrics-demo-$(date +%s)"

# 1. Availability -> appointments_availability_requests_total
curl -sG "$BASE/api/v1/dealerships/1/availability" \
  --data-urlencode serviceTypeId=2 \
  --data-urlencode startTime="$START"

# 2. Booking -> outcome=success
curl -s -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2027-01-15T10:20:00+07:00"}'

# 3. Replay same key + payload -> replay counter + outcome=success
curl -s -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2027-01-15T10:20:00+07:00"}'

# 4. Same key + different payload -> 409 -> outcome=conflict
curl -s -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2027-01-15T11:00:00+07:00"}'

# 5. Inspect the results
curl -s "$BASE/actuator/prometheus" \
  | grep -E '^appointments_|^http_server_requests'
```

For a `validation_error` example, use an idempotency key longer than 64 characters; the service throws `RequestValidationException` and the aspect records it.

## 5. Logs

### 5.1 Profile behavior

| Profile | Who uses it | Format |
|---|---|---|
| `local` (default) | Local `bootRun`, tests | Readable console pattern with `[traceId,spanId]` |
| `prod` | Docker Compose app | ECS JSON |

The `prod` profile sets:

```yaml
logging:
  structured:
    format:
      console: ecs
    ecs:
      service:
        name: uss
```

Logs never include customer names, emails, phones, raw request bodies, or raw idempotency values beyond the key field in the replay event.

### 5.2 Key event messages

The service logs events such as:

- `booking_succeeded` (INFO)
- `booking_conflict`, `booking_validation_error`, `booking_not_found` (WARN)
- `booking_error` (ERROR, with exception)
- `availability_checked` (INFO)
- `idempotent_replay` (INFO)
- `appointment_cancelled`, `appointment_cancel_noop` (INFO)

### 5.3 Example ECS JSON

Docker logs look like:

```json
{
  "@timestamp": "2026-12-21T09:41:08.512327338Z",
  "log": { "level": "INFO" },
  "service": { "name": "uss", "version": "0.0.1-SNAPSHOT" },
  "message": "Started UssApplication in 8.445 seconds",
  "traceId": "2b460cec8b1c29220acf471dbeaba915",
  "spanId": "f6ceb8327b845774",
  "ecs": { "version": "8.11" }
}
```

`traceId`/`spanId` are present when the log is emitted within an instrumented request; startup/shutdown logs have no request trace and may omit them.

### 5.4 View logs

```bash
# Docker (ECS JSON)
docker compose logs -f app

# Local run: logs are printed directly to the terminal
```

## 6. Trace IDs

### 6.1 Where they come from

- Spring Boot's OpenTelemetry tracing starter creates a trace at the HTTP entry point.
- `traceId` and `spanId` are put in MDC and therefore appear in logs.
- Error responses include the 32-hex `traceId` in the error envelope.
- A client `X-Request-Id` is ignored; it is not trusted as the trace ID.

### 6.2 Get the traceId of a failed request

```bash
curl -s -X POST "$BASE/api/v1/appointments" \
  -H 'Content-Type: application/json' \
  -H "Idempotency-Key: $KEY" \
  -d '{"vehicleId":1,"serviceTypeId":2,"dealershipId":1,"startTime":"2027-01-15T11:00:00+07:00"}' \
  | tee /tmp/conflict.json

python3 -c 'import json; print(json.load(open("/tmp/conflict.json"))["traceId"])'
# or, if jq is installed:
# jq -r .traceId /tmp/conflict.json
```

### 6.3 Find the request in logs

Docker:

```bash
TRACE_ID=$(python3 -c 'import json; print(json.load(open("/tmp/conflict.json"))["traceId"])')
docker compose logs app | grep "$TRACE_ID"
```

Local run: copy the `traceId` from the error response, then grep the terminal output or redirect the app output to a file:

```bash
GRADLE_USER_HOME=/tmp/gradle-user-home ./gradlew bootRun > /tmp/uss.log 2>&1
# in another terminal, after triggering the request:
grep "<trace-id>" /tmp/uss.log
```

Successful requests do not return a `traceId` in the HTTP body; inspect the corresponding log event or use Jaeger. In Docker/prod, copy the traceId from an error response and search it in `http://localhost:16686` (or use the trace API below). The local profile leaves OTLP export disabled.

## 7. Jaeger tracing UI (prod/Docker)

Docker Compose runs `jaegertracing/all-in-one:1.65.0` with the OTLP receiver enabled. The `prod` profile exports OTLP HTTP traces to it:

```yaml
management:
  tracing:
    export:
      otlp:
        enabled: true
  opentelemetry:
    tracing:
      export:
        otlp:
          endpoint: http://jaeger:4318/v1/traces
```

Open the UI at `http://localhost:16686`, select service `uss`, and inspect the trace. You can also query the Jaeger API:

```bash
curl -s http://localhost:16686/api/services
curl -s 'http://localhost:16686/api/traces?service=uss&limit=5'
```

The current trace depth is the **HTTP server span** for each request. The logs and error envelope carry the same `traceId`/`spanId`; custom child spans for idempotency/booking phases are not added yet.

The `local` profile keeps OTLP export disabled, so local `bootRun` does not send traces to Jaeger. Metrics/log OTLP export remains disabled; metrics use `/actuator/prometheus` and logs use the profile console format.

## 8. Quick reference

```bash
# Health
curl -s http://localhost:8080/actuator/health

# Metrics
curl -s http://localhost:8080/actuator/prometheus \
  | grep -E '^appointments_|^http_server_requests'

# Docker structured logs
docker compose logs --tail=50 app

# Jaeger UI / trace API
curl -s http://localhost:16686/api/services
```

## 9. Troubleshooting

| Symptom | Likely cause | Action |
|---|---|---|
| `appointments_*` missing | No corresponding event yet, or app was restarted | Trigger the endpoint, then query `/actuator/prometheus` again |
| Metrics reset to zero | In-memory `MeterRegistry`; process restarted | Use Prometheus scraping for history |
| Docker logs are JSON | Expected: `prod` profile | Use `docker compose logs` or parse with a JSON tool; use local `bootRun` for text logs |
| Local logs are JSON | `SPRING_PROFILES_ACTIVE=prod` is set | Unset it or set `SPRING_PROFILES_ACTIVE=local` |
| No trace in Jaeger | Local profile uses no OTLP export, or the app/Jaeger was still starting | Use Docker/prod, check `docker compose ps`, wait a few seconds, then query the Jaeger API |
| Error response has traceId but log grep returns nothing | Request log may be in a different container/process or already rotated | Check `docker compose logs app` and the correct request time; startup logs have no traceId |

## 10. Related documents

- [README](../README.md)
- [System Design Document](system-design.md)
- [Demo Script](demo-script.md)
- [Testing and verification](context/TESTING.md)
- [Architecture diagram](architecture.png)
