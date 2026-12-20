package org.pct.uss.repository;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.domain.model.ServiceBay;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ServiceBayRepository extends JpaRepository<ServiceBay, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from ServiceBay b where b.id = :id")
    Optional<ServiceBay> findForUpdate(@Param("id") Long id);

    /**
     * Active service bays at the dealership with no overlapping CONFIRMED appointment.
     * Supports paging: booking asks for one row, availability asks for all candidates.
     */
    @Query("""
            select b.id
            from ServiceBay b
            where b.dealership.id = :dealershipId
              and b.active = true
              and not exists (
                  select 1
                  from Appointment a
                  where a.serviceBay = b
                    and a.status = :status
                    and a.startTime < :endTime
                    and a.endTime > :startTime
              )
            order by b.id
            """)
    List<Long> findAvailableServiceBayIds(
            @Param("dealershipId") Long dealershipId,
            @Param("status") AppointmentStatus status,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            Pageable pageable
    );
}
