# API — implemented and planned

Base URL locally: `http://localhost:8080`  
Interactive contract: `/v3/api-docs` and `/swagger-ui/index.html` (springdoc-openapi).

## Implemented now

### 1. Create appointment

`POST /api/v1/appointments`

Request body:

```json
{
  "vehicleId": 1,
  "serviceTypeId": 2,
  "dealershipId": 1,
  "startTime": "2026-12-21T10:20:00+07:00"
}
```

Optional header:

```http
Idempotency-Key: 8f1c2a9e-6b7d-4e3a-9f0a-1c2d3e4f5a6b
```

- Same key + same payload replays the original appointment (`201`) and does not create another.
- Same key + different payload → `409 APPOINTMENT_CONFLICT`.
- Blank or over-64-character key → `400 VALIDATION_ERROR`.
- Without the header, every POST is a new booking attempt.

Success `201`:

```json
{
  "id": 1,
  "customerId": 1,
  "vehicleId": 1,
  "dealershipId": 1,
  "serviceTypeId": 2,
  "technicianId": 1,
  "serviceBayId": 1,
  "startTime": "2026-12-21T03:20:00Z",
  "endTime": "2026-12-21T04:50:00Z",
  "status": "CONFIRMED"
}
```

- Times in requests are ISO-8601 with offset; responses use UTC `Instant` strings.
- `409` `APPOINTMENT_CONFLICT` when no qualified technician / bay is available, the re-check finds a conflict, or an idempotency key is reused with a different payload.
- `400` `VALIDATION_ERROR` for missing/invalid fields.
- `404` `NOT_FOUND` for unknown vehicle/service type/dealership IDs.
- `vehicleId` must reference an existing vehicle. Vehicle onboarding is a deferred post-MVP feature: the frontend will call an add-vehicle API and then this booking API; the booking request contract will not change.

### 2. Check availability (additional UX endpoint)

`GET /api/v1/dealerships/{dealershipId}/availability?serviceTypeId=2&startTime=2026-12-21T10:20:00%2B07:00`

Response `200`:

```json
{
  "available": true,
  "requiredDurationMinutes": 90,
  "availableTechnicians": [
    { "id": 1, "fullName": "Nguyen Van Binh" }
  ],
  "availableServiceBays": [
    { "id": 1, "name": "Bay 1" },
    { "id": 2, "name": "Bay 2" }
  ]
}
```

This is an **additional user-experience endpoint**: clients may use it to show/list available technicians and service bays before the user submits. It is a read-only hint; it does not reserve, and a concurrent booking may still win and cause `409` on POST. The booking transaction is the source of truth. User-selected `serviceBayId`/`technicianId` are not part of the booking request yet.

## Error envelope

```json
{
  "code": "VALIDATION_ERROR",
  "message": "Request validation failed",
  "traceId": "6f7d8c9a1b2c3d4e5f6a7b8c9d0e1f20",
  "details": [
    "vehicleId: must not be null"
  ]
}
```

- `details` is a list of `"field: message"` strings from Jakarta Bean Validation.
- `traceId` is the OpenTelemetry trace id (32 hex chars) generated server-side.
- No client `X-Request-Id` is used as a trace id.

## Planned endpoints (not yet implemented)

| Method | Path | Purpose |
|---|---|---|
| `GET` | `/api/v1/appointments/{id}` | Read a booked appointment |
| `GET` | `/api/v1/appointments?dealershipId=&from=&to=` | List by dealership/time window |
| `DELETE` | `/api/v1/appointments/{id}` | Cancel (status `CANCELLED`) |

Also planned: read/cancel service methods and tests.

Authentication/authorization is out of scope for the challenge.

Customer/vehicle onboarding is deferred post-MVP and planned as a separate feature (add-vehicle API → booking API); the current booking API contract assumes those records already exist.
