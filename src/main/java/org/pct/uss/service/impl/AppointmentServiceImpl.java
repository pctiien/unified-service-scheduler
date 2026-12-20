package org.pct.uss.service.impl;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.domain.model.Appointment;
import org.pct.uss.exception.AppointmentConflictException;
import org.pct.uss.exception.RequestValidationException;
import org.pct.uss.exception.ResourceNotFoundException;
import org.pct.uss.repository.AppointmentRepository;
import org.pct.uss.service.AppointmentService;
import org.pct.uss.service.dto.BookingResult;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class AppointmentServiceImpl implements AppointmentService {

    private final AppointmentRepository appointmentRepository;

    @Override
    @Transactional(readOnly = true)
    public BookingResult get(Long id) {
        return appointmentRepository.findById(id)
                .map(BookingResult::from)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found: " + id));
    }

    @Override
    @Transactional(readOnly = true)
    public List<BookingResult> list(Long dealershipId, OffsetDateTime from, OffsetDateTime to) {
        if (from == null || to == null) {
            throw new RequestValidationException("from and to are required");
        }
        if (!from.isBefore(to)) {
            throw new RequestValidationException("from must be before to");
        }

        // Convert the API's half-open [from, to) window to UTC. The query includes any
        // appointment that overlaps the window, not only ones starting inside it.
        LocalDateTime windowStart = from.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();
        LocalDateTime windowEnd = to.withOffsetSameInstant(ZoneOffset.UTC).toLocalDateTime();

        return appointmentRepository.findOverlappingForDealershipWindow(
                        dealershipId, windowStart, windowEnd)
                .stream()
                .map(BookingResult::from)
                .toList();
    }

    @Override
    @Transactional
    public void cancel(Long id) {
        Appointment appointment = appointmentRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found: " + id));

        if (appointment.getStatus() == AppointmentStatus.COMPLETED) {
            throw new AppointmentConflictException("Completed appointment cannot be cancelled");
        }
        if (appointment.getStatus() == AppointmentStatus.CANCELLED) {
            // DELETE is idempotent: a retry succeeds and leaves the stored status unchanged.
            log.info("appointment_cancel_noop appointmentId={}", id);
            return;
        }

        // Only CONFIRMED appointments hold their interval. Changing the status makes the
        // overlap queries stop seeing this row, so the interval is immediately free.
        appointment.setStatus(AppointmentStatus.CANCELLED);
        log.info("appointment_cancelled appointmentId={}", id);
    }
}
