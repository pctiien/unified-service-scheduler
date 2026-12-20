package org.pct.uss.repository;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.domain.model.Technician;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TechnicianRepository extends JpaRepository<Technician, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Technician t where t.id = :id")
    Optional<Technician> findForUpdate(@Param("id") Long id);

    /**
     * Active technicians at the dealership who hold a qualification for the given
     * service type and have no overlapping CONFIRMED appointment. Supports paging:
     * booking asks for one row, availability asks for all candidates.
     */
    @Query("""
            select distinct t.id
            from Technician t, TechnicianQualification tq
            where tq.technician = t
              and t.dealership.id = :dealershipId
              and t.active = true
              and tq.serviceType.id = :serviceTypeId
              and not exists (
                  select 1
                  from Appointment a
                  where a.technician = t
                    and a.status = :status
                    and a.startTime < :endTime
                    and a.endTime > :startTime
              )
            order by t.id
            """)
    List<Long> findAvailableQualifiedTechnicianIds(
            @Param("dealershipId") Long dealershipId,
            @Param("serviceTypeId") Long serviceTypeId,
            @Param("status") AppointmentStatus status,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime,
            Pageable pageable
    );
}
