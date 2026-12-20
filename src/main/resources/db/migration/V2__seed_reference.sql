-- Reference data required by the application.
-- Stable ids are used so demo requests and tests can refer to them.

INSERT INTO dealerships (id, name) VALUES
  (1, 'Keyloop HCM'),
  (2, 'Keyloop Hanoi');

INSERT INTO service_types (id, code, name, duration_minutes) VALUES
  (1, 'OIL_CHANGE',          'Oil Change',           30),
  (2, 'BRAKE_REPAIR',        'Brake Repair',         90),
  (3, 'PERIODIC_MAINTENANCE','Periodic Maintenance', 120),
  (4, 'TIRE_ROTATION',       'Tire Rotation',        30);

INSERT INTO service_bays (id, dealership_id, name) VALUES
  (1, 1, 'Bay 1'),
  (2, 1, 'Bay 2'),
  (3, 2, 'Bay 1');

INSERT INTO technicians (id, dealership_id, full_name) VALUES
  (1, 1, 'Nguyen Van Binh'),
  (2, 1, 'Tran Thi Lan'),
  (3, 2, 'Le Van Cuong');

INSERT INTO technician_qualifications (technician_id, service_type_id) VALUES
  (1, 1), (1, 2), (1, 3), (1, 4),
  (2, 1), (2, 4),
  (3, 2), (3, 3);
