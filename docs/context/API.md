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
- There is deliberately no `userId` in the request. The server resolves the customer from the vehicle (`vehicles.customer_id`) and returns `customerId`; with authentication, it must also verify that the vehicle belongs to the authenticated principal. Client-supplied identity would be spoofable and could disagree with vehicle ownership.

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

### 3. Read an appointment

`GET /api/v1/appointments/{id}`

- Success `200`: same representation as the booking response.
- Unknown id → `404 NOT_FOUND`.

### 4. List appointments

`GET /api/v1/appointments?dealershipId=1&from=2026-12-21T11:00:00%2B07:00&to=2026-12-21T12:30:00%2B07:00`

- All three params are required.
- `from` / `to` are ISO-8601 with offset; the service converts them to UTC for storage/querying.
- The window is half-open `[from, to)`; an appointment is returned if it overlaps the window.
- Results are ordered by `startTime`, then id, and include all statuses.
- Invalid window (`from >= to`) → `400 VALIDATION_ERROR`.
- Unknown dealership simply returns an empty list.
- **Scope:** this is a dealership schedule/admin view, not a customer "my appointments" endpoint. There is no `customerId`/`userId` filter. Authentication and a customer-scoped listing endpoint (for example `/api/v1/appointments/me` with the customer derived from the authenticated principal) are out of scope for this challenge.

### 5. Cancel an appointment

`DELETE /api/v1/appointments/{id}`

- Success `204` with no body.
- Sets `status = CANCELLED`; because only `CONFIRMED` appointments count for overlap, the interval is immediately free.
- Cancelling an already-cancelled appointment is idempotent (`204`).
- A `COMPLETED` appointment cannot be cancelled → `409 APPOINTMENT_CONFLICT`.
- Unknown id → `404 NOT_FOUND`.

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

Authentication/authorization is out of scope for the challenge. The current API is unauthenticated: do not treat the dealership list scope or vehicle ownership as a security boundary. A production API should authenticate users, derive `customerId` from the principal, validate vehicle ownership on booking, and expose a customer-scoped list alongside the dealership/admin view.

Customer/vehicle onboarding is deferred post-MVP and planned as a separate feature (add-vehicle API → booking API); the current booking API contract assumes those records already exist.
