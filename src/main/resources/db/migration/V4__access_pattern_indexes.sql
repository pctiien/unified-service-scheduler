-- Indexes aligned with the actual access patterns in V4.
--
-- Availability queries:
--   technicians: dealership_id = ? AND active = true, then order by id
--   service_bays: dealership_id = ? AND active = true, then order by id
-- Appointment overlap checks and locking re-checks always filter:
--   resource_id = ? AND status = 'CONFIRMED' AND start_time < ? AND end_time > ?
-- List/history by vehicle or customer is ordered by start_time.
--
-- Add indexes first so FK-supporting indexes are never absent, then drop
-- the superseded narrow indexes.

ALTER TABLE technicians
    ADD INDEX idx_technicians_dealership_active (dealership_id, active);

ALTER TABLE service_bays
    ADD INDEX idx_service_bays_dealership_active (dealership_id, active);

ALTER TABLE appointments
    ADD INDEX idx_appointments_technician_status_range (technician_id, status, start_time, end_time),
    ADD INDEX idx_appointments_bay_status_range (service_bay_id, status, start_time, end_time),
    ADD INDEX idx_appointments_vehicle_time (vehicle_id, start_time, end_time),
    ADD INDEX idx_appointments_customer_time (customer_id, start_time, end_time);

ALTER TABLE technicians
    DROP INDEX idx_technicians_dealership;

ALTER TABLE appointments
    DROP INDEX idx_appointments_technician_range,
    DROP INDEX idx_appointments_bay_range,
    DROP INDEX idx_appointments_vehicle;
