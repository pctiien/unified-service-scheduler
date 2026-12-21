# Observability Guide — Metrics, Logs, and Trace IDs

This guide explains what observability the Unified Service Scheduler exposes, how to inspect it after starting the service with Docker or locally, and how to use the Grafana metrics + traces stack.

## 1. What is available

| Signal | Where | Status |
|---|---|---|
| Metrics | `/actuator/prometheus`, Prometheus at `:9090`, Grafana at `:3000` | Implemented; Prometheus scrapes the app |
| Health | `/actuator/health` | Implemented |
| Structured logs | `prod` profile / Docker Compose console | ECS JSON |
| Readable local logs | `local` profile (default) | Spring Boot console pattern |
| Trace context | `traceId`/`spanId` in logs and error envelope | Active |
| Trace backend | Tempo (`tempo:3200` HTTP API, `tempo:4318` OTLP) | Implemented for Docker/prod; local OTLP export disabled |
| Unified UI | Grafana at `http://localhost:3000` (`admin`/`admin`) | Metrics via Prometheus + traces via Tempo |
| `/actuator/traces` | — | Does not exist; this is not a Spring Actuator endpoint |

Metrics are **aggregated** values. A `traceId` links an individual request to its log lines; it is not a metric label. Trace labels are intentionally avoided because per-request IDs would create unbounded Prometheus cardinality.

## 2. Start the service

### Docker Compose (ECS JSON logs)

```bash
docker compose up --build
```

The app runs with `SPRING_PROFILES_ACTIVE=prod`, so Docker logs are ECS JSON and OTLP traces are exported to Tempo. Open Grafana at `http://localhost:3000` (`admin`/`admin`); Prometheus is available at `http://localhost:9090`.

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
- Metrics are stored in the app's in-memory `MeterRegistry` and reset when the process/container restarts. Docker Compose includes Prometheus, which scrapes `/actuator/prometheus` every 5 seconds and retains samples in its own volume; Grafana visualizes those samples.

### 4.2 How metrics are recorded

Metrics are cross-cutting and recorded by `MetricsAspect` AOP advice:

- `@TrackBooking` on the booking service entry point — timer + exception-to-outcome mapping.
- `@TrackAvailability` on the availability check — timer + `available` tag.
- `@TrackIdempotentReplay` on the booking handler's `onReplay` callback — replay counter.

Service and handler logic does not inject `AppointmentMetrics` or manually time methods. `AppointmentMetrics` is the thin Micrometer registry wrapper used by the aspect.

### 4.3 Latency histograms and p95

The application enables percentile histogram buckets for the relevant timers:

```yaml
management:
  metrics:
    distribution:
      percentiles-histogram:
        appointments.booking.duration: true
        appointments.availability.duration: true
        http.server.requests: true
```

Without this setting, Micrometer exposes only `_count`, `_sum`, and `_max`; `histogram_quantile` has no `_bucket` series and returns no data. With it, Prometheus exposes `appointments_booking_duration_seconds_bucket`, `appointments_availability_duration_seconds_bucket`, and `http_server_requests_seconds_bucket`.

Example Grafana queries:

```promql
histogram_quantile(0.95, sum by (le, outcome) (rate(appointments_booking_duration_seconds_bucket[5m])))
histogram_quantile(0.95, sum by (le, available) (rate(appointments_availability_duration_seconds_bucket[5m])))
histogram_quantile(0.95, sum by (le, uri) (rate(http_server_requests_seconds_bucket{uri=~"/api/.*"}[5m])))
```

Verify buckets with:

```bash
curl -s "$BASE/actuator/prometheus" \
  | grep 'appointments_booking_duration_seconds_bucket'
```

### 4.4 Check metrics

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

### 4.5 Trigger metrics with curl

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

Successful requests do not return a `traceId` in the HTTP body; inspect the corresponding log event or use Grafana/Tempo. In Docker/prod, copy the traceId from an error response and search it in Grafana Explore (Tempo) or use the Tempo/Grafana proxy API below. The local profile leaves OTLP export disabled.

## 7. Grafana UI — metrics and traces (prod/Docker)

Docker Compose runs three observability services:

| Service | Image | Purpose |
|---|---|---|
| `prometheus` | `prom/prometheus:v3.4.0` | Scrapes `app:8080/actuator/prometheus`; UI at `http://localhost:9090` |
| `tempo` | `grafana/tempo:2.7.0` | OTLP trace receiver/storage; Grafana data source at `http://tempo:3200` |
| `grafana` | `grafana/grafana:12.0.0` | Metrics + traces UI at `http://localhost:3000` (`admin` / `admin`) |

The `prod` profile exports OTLP HTTP traces to Tempo:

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
          endpoint: http://tempo:4318/v1/traces
```

Grafana provisioning (mounted from `infra/grafana/provisioning`) configures Prometheus and Tempo as data sources and loads the `Unified Service Scheduler` dashboard (`infra/grafana/dashboards/uss-overview.json`).

### View metrics

1. Open `http://localhost:3000` and log in as `admin` / `admin`.
2. Open the `Unified Service Scheduler` dashboard, or use **Explore → Prometheus**.
3. Example queries:
   ```promql
   sum by (outcome) (appointments_bookings_total)
   sum by (available) (appointments_availability_requests_total)
   appointments_idempotent_replays_total
   ```

Prometheus API checks:

```bash
curl -s http://localhost:9090/api/v1/targets
curl -s 'http://localhost:9090/api/v1/query?query=appointments_bookings_total'
```

### View traces

1. Open Grafana → **Explore** → select **Tempo**.
2. Search service `uss` (or paste a traceId from an error response).
3. Inspect the HTTP server span and its tags.

Tempo is queried through Grafana; the proxy API can be used from the host as well:

```bash
curl -u admin:admin \
  'http://localhost:3000/api/datasources/proxy/uid/tempo/api/search?q=%7B%7D&limit=5'
```

The current trace depth is the **HTTP server span** for each request. The logs and error envelope carry the same `traceId`/`spanId`; custom child spans for idempotency/booking phases are not added yet.

The `local` profile keeps OTLP export disabled, so local `bootRun` does not send traces to Tempo. Metrics/log OTLP export remains disabled; metrics use `/actuator/prometheus` (and Prometheus in Docker), logs use the profile console format.

## 8. Quick reference

```bash
# Health
curl -s http://localhost:8080/actuator/health

# Metrics
curl -s http://localhost:8080/actuator/prometheus \
  | grep -E '^appointments_|^http_server_requests'

# Docker structured logs
docker compose logs --tail=50 app

# Grafana / Prometheus / Tempo checks
curl -s -u admin:admin http://localhost:3000/api/datasources
curl -s http://localhost:9090/api/v1/targets
curl -s -u admin:admin 'http://localhost:3000/api/datasources/proxy/uid/tempo/api/search?q=%7B%7D&limit=5'
```

## 9. Troubleshooting

| Symptom | Likely cause | Action |
|---|---|---|
| `appointments_*` missing | No corresponding event yet, or app was restarted | Trigger the endpoint, then query `/actuator/prometheus` again |
| Metrics reset to zero | In-memory `MeterRegistry`; process restarted | Use Prometheus scraping for history |
| Docker logs are JSON | Expected: `prod` profile | Use `docker compose logs` or parse with a JSON tool; use local `bootRun` for text logs |
| Local logs are JSON | `SPRING_PROFILES_ACTIVE=prod` is set | Unset it or set `SPRING_PROFILES_ACTIVE=local` |
| No trace in Grafana/Tempo | Local profile uses no OTLP export, or Grafana/Tempo was still starting | Use Docker/prod, check `docker compose ps`, wait a few seconds, then validate the Tempo data source and scrape target |
| Error response has traceId but log grep returns nothing | Request log may be in a different container/process or already rotated | Check `docker compose logs app` and the correct request time; startup logs have no traceId |

## 10. Related documents

- [README](../README.md)
- [System Design Document](system-design.md)
- [Demo Script](demo-script.md)
- [Testing and verification](context/TESTING.md)
- [Architecture diagram](architecture.png)
