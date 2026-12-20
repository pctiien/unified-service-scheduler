package org.pct.uss.repository;

import org.pct.uss.domain.model.IdempotencyKey;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface IdempotencyKeyRepository extends JpaRepository<IdempotencyKey, String> {

    /**
     * Reserves a key with a native INSERT inside the caller's idempotency write transaction.
     * Native SQL is required because the key is a client-assigned primary key: JPA
     * {@code save()} would treat a new entity as detached and take the merge path, hiding
     * the duplicate-key conflict used for concurrent-request serialization.
     */
    @Modifying
    @Query(value = """
            INSERT INTO idempotency_keys (idempotency_key, request_hash)
            VALUES (:idempotencyKey, :requestHash)
            """, nativeQuery = true)
    void insertReservation(
            @Param("idempotencyKey") String idempotencyKey,
            @Param("requestHash") String requestHash
    );

    /**
     * Links the reserved key to the appointment id in the same write transaction.
     */
    @Modifying
    @Query(value = """
            UPDATE idempotency_keys
            SET appointment_id = :appointmentId
            WHERE idempotency_key = :idempotencyKey
            """, nativeQuery = true)
    void attachAppointment(
            @Param("idempotencyKey") String idempotencyKey,
            @Param("appointmentId") Long appointmentId
    );
}
