# Data model

![ERD](../erd.png)

**Authoritative DDL:** Flyway migrations are the schema source — `V1__schema.sql` (base), `V4__access_pattern_indexes.sql` (indexes).  
**Reference seed:** `V2__seed_reference.sql` — **demo seed:** `V3__seed_demo.sql`

Change schema in a new Flyway migration, then update this file (and, when present, `docs/system-design.md`). Do not treat this summary as the schema source.

## Tables

| Table | Role |
|---|---|
| `customers` | Customer/owner |
| `vehicles` | Vehicle; `vin` unique; belongs to a customer |
| `dealerships` | Service location owning bays/technicians |
| `service_types` | Service catalogue + duration in minutes |
| `service_bays` | Physical bay; one appointment at a time |
| `technicians` | Qualified person; one appointment at a time |
| `technician_qualifications` | Many-to-many technician ↔ service type |
| `appointments` | Confirmed booking; source of truth for busy intervals |
| `idempotency_keys` | Retry-safe booking lookup; key reserved/attached in the booking transaction |

## Relationships

- `customers 1—N vehicles`, `1—N appointments`
- `dealerships 1—N service_bays`, `1—N technicians`, `1—N appointments`
- `vehicles 1—N appointments`; `service_types 1—N appointments`
- `technicians 1—N appointments`; `service_bays 1—N appointments`
- `service_types N—N technicians` via `technician_qualifications`
- `appointments 1—0..1 idempotency_keys`

## Constraints and indexes

- Unique: `customers.email`, `vehicles.vin`, `service_types.code`, `service_bays(dealership_id, name)`, `technician_qualifications(technician_id, service_type_id)`, `idempotency_keys.idempotency_key`, `idempotency_keys.appointment_id`.
- Checks: `service_types.duration_minutes > 0`; `appointments.end_time > start_time`; status in `CONFIRMED`/`CANCELLED`/`COMPLETED`.
- Candidate filters: `technicians(dealership_id, active)`, `service_bays(dealership_id, active)`.
- Overlap/lock indexes include status: `appointments(technician_id, status, start_time, end_time)`, `appointments(service_bay_id, status, start_time, end_time)`.
- List/history indexes: `appointments(dealership_id, start_time, end_time)`, `appointments(vehicle_id, start_time, end_time)`, `appointments(customer_id, start_time, end_time)`.
- V4 drops the superseded narrow resource range indexes and the single-column `vehicle_id` index. FK-supporting indexes are retained (including MySQL's customer/service-type FK indexes).
- **No `appointment_slots` table** and no 15-minute grid. Arbitrary start minutes are supported. See `DECISIONS.md`.

## Rules to remember

- `appointments` stores both `customer_id` and `vehicle_id` (controlled redundancy for direct booking history).
- `end_time` is stored for fast overlap queries and the DB check.
- Only `CONFIRMED` appointments count for availability; `CANCELLED` frees the interval; `COMPLETED` is history.
- `idempotency_keys` has a client-assigned key; reservation uses native INSERT and attachment uses native UPDATE because JPA `save()` would take the merge path for an assigned PK.
- `LocalDateTime` means UTC. **Do not set `hibernate.jdbc.time_zone`** with `LocalDateTime` (it shifts values by the JVM offset).
- No `dealerships.timezone` field; it was removed because opening-hours/local-time logic is out of scope.

## Seed IDs (useful for demo/tests)

- Dealerships: `1` Keyloop HCM, `2` Keyloop Hanoi.
- Service types: `1` OIL_CHANGE 30m, `2` BRAKE_REPAIR 90m, `3` PERIODIC_MAINTENANCE 120m, `4` TIRE_ROTATION 30m.
- Bays: `1`, `2` under dealership 1; `3` under dealership 2.
- Technicians: `1` Nguyen Van Binh (dealer 1, qualified 1/2/3/4); `2` Tran Thi Lan (dealer 1, qualified 1/4); `3` Le Van Cuong (dealer 2, qualified 2/3).
- Customers: `1` Nguyen Van An; `2` Tran Thi Bich. Vehicles: `1` Camry (customer 1); `2` Civic (customer 2).
- Example valid booking: `vehicleId=1`, `serviceTypeId=2`, `dealershipId=1`.
