package org.pct.uss.repository;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.domain.model.Appointment;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AppointmentRepository extends JpaRepository<Appointment, Long> {

    @EntityGraph(attributePaths = {
            "customer", "vehicle", "dealership", "serviceType", "technician", "serviceBay"
    })
    @Query("""
            select a
            from Appointment a
            where a.dealership.id = :dealershipId
              and a.startTime < :windowEnd
              and a.endTime > :windowStart
            order by a.startTime asc, a.id asc
            """)
    List<Appointment> findOverlappingForDealershipWindow(
            @Param("dealershipId") Long dealershipId,
            @Param("windowStart") LocalDateTime windowStart,
            @Param("windowEnd") LocalDateTime windowEnd
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a
            from Appointment a
            where a.technician.id = :technicianId
              and a.status = :status
              and a.startTime < :endTime
              and a.endTime > :startTime
            """)
    List<Appointment> findOverlappingForTechnicianForUpdate(
            @Param("technicianId") Long technicianId,
            @Param("status") AppointmentStatus status,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select a
            from Appointment a
            where a.serviceBay.id = :serviceBayId
              and a.status = :status
              and a.startTime < :endTime
              and a.endTime > :startTime
            """)
    List<Appointment> findOverlappingForServiceBayForUpdate(
            @Param("serviceBayId") Long serviceBayId,
            @Param("status") AppointmentStatus status,
            @Param("startTime") LocalDateTime startTime,
            @Param("endTime") LocalDateTime endTime
    );
}
