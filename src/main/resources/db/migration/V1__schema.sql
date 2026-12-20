-- Keyloop Scenario A — Unified Service Scheduler
-- Core schema. All DATETIME(6) values are stored in UTC.

CREATE TABLE customers (
  id         BIGINT       NOT NULL AUTO_INCREMENT,
  full_name  VARCHAR(150) NOT NULL,
  email      VARCHAR(150) NOT NULL,
  phone      VARCHAR(30)  NULL,
  created_at DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_customers_email (email)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE dealerships (
  id         BIGINT       NOT NULL AUTO_INCREMENT,
  name       VARCHAR(150) NOT NULL,
  created_at DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE vehicles (
  id          BIGINT      NOT NULL AUTO_INCREMENT,
  customer_id BIGINT      NOT NULL,
  vin         CHAR(17)    NOT NULL,
  make        VARCHAR(64) NOT NULL,
  model       VARCHAR(64) NOT NULL,
  model_year  SMALLINT    NOT NULL,
  created_at  DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_vehicles_vin (vin),
  KEY idx_vehicles_customer (customer_id),
  CONSTRAINT fk_vehicles_customer FOREIGN KEY (customer_id) REFERENCES customers (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE service_types (
  id               BIGINT       NOT NULL AUTO_INCREMENT,
  code             VARCHAR(32)  NOT NULL,
  name             VARCHAR(150) NOT NULL,
  duration_minutes INT          NOT NULL,
  created_at       DATETIME(6)  NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  UNIQUE KEY uq_service_types_code (code),
  CONSTRAINT chk_service_types_duration CHECK (duration_minutes > 0)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE service_bays (
  id            BIGINT      NOT NULL AUTO_INCREMENT,
  dealership_id BIGINT      NOT NULL,
  name          VARCHAR(64) NOT NULL,
  active        BOOLEAN     NOT NULL DEFAULT TRUE,
  PRIMARY KEY (id),
  UNIQUE KEY uq_service_bays_dealership_name (dealership_id, name),
  CONSTRAINT fk_service_bays_dealership FOREIGN KEY (dealership_id) REFERENCES dealerships (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE technicians (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  dealership_id BIGINT       NOT NULL,
  full_name     VARCHAR(150) NOT NULL,
  active        BOOLEAN      NOT NULL DEFAULT TRUE,
  PRIMARY KEY (id),
  KEY idx_technicians_dealership (dealership_id),
  CONSTRAINT fk_technicians_dealership FOREIGN KEY (dealership_id) REFERENCES dealerships (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE technician_qualifications (
  technician_id   BIGINT NOT NULL,
  service_type_id BIGINT NOT NULL,
  PRIMARY KEY (technician_id, service_type_id),
  KEY idx_qualifications_service_type (service_type_id),
  CONSTRAINT fk_qualifications_technician FOREIGN KEY (technician_id) REFERENCES technicians (id),
  CONSTRAINT fk_qualifications_service_type FOREIGN KEY (service_type_id) REFERENCES service_types (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE appointments (
  id              BIGINT      NOT NULL AUTO_INCREMENT,
  customer_id     BIGINT      NOT NULL,
  vehicle_id      BIGINT      NOT NULL,
  dealership_id   BIGINT      NOT NULL,
  service_type_id BIGINT      NOT NULL,
  technician_id   BIGINT      NOT NULL,
  service_bay_id  BIGINT      NOT NULL,
  start_time      DATETIME(6) NOT NULL,
  end_time        DATETIME(6) NOT NULL,
  status          VARCHAR(16) NOT NULL DEFAULT 'CONFIRMED',
  created_at      DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  updated_at      DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
  PRIMARY KEY (id),
  KEY idx_appointments_technician_range (technician_id, start_time, end_time),
  KEY idx_appointments_bay_range (service_bay_id, start_time, end_time),
  KEY idx_appointments_dealership_range (dealership_id, start_time, end_time),
  KEY idx_appointments_vehicle (vehicle_id),
  CONSTRAINT fk_appointments_customer FOREIGN KEY (customer_id) REFERENCES customers (id),
  CONSTRAINT fk_appointments_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
  CONSTRAINT fk_appointments_dealership FOREIGN KEY (dealership_id) REFERENCES dealerships (id),
  CONSTRAINT fk_appointments_service_type FOREIGN KEY (service_type_id) REFERENCES service_types (id),
  CONSTRAINT fk_appointments_technician FOREIGN KEY (technician_id) REFERENCES technicians (id),
  CONSTRAINT fk_appointments_service_bay FOREIGN KEY (service_bay_id) REFERENCES service_bays (id),
  CONSTRAINT chk_appointments_time CHECK (end_time > start_time),
  CONSTRAINT chk_appointments_status CHECK (status IN ('CONFIRMED', 'CANCELLED', 'COMPLETED'))
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

CREATE TABLE idempotency_keys (
  idempotency_key VARCHAR(64) NOT NULL,
  request_hash    CHAR(64)    NOT NULL,
  appointment_id  BIGINT      NULL,
  created_at      DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  PRIMARY KEY (idempotency_key),
  UNIQUE KEY uq_idempotency_appointment (appointment_id),
  CONSTRAINT fk_idempotency_appointment FOREIGN KEY (appointment_id) REFERENCES appointments (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;
