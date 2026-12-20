package org.pct.uss.api.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.pct.uss.api.dto.AppointmentResponse;
import org.pct.uss.api.dto.BookingRequest;
import org.pct.uss.service.AppointmentService;
import org.pct.uss.service.BookingService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/appointments")
@RequiredArgsConstructor
@Tag(name = "Appointments")
public class AppointmentController {

    private final BookingService bookingService;
    private final AppointmentService appointmentService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Book a service appointment")
    public AppointmentResponse book(
            @Valid @RequestBody BookingRequest request,
            @Parameter(description = "Optional key for safe retries; replay returns the original appointment")
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        BookingResult result = bookingService.book(new BookingCommand(
                request.vehicleId(),
                request.serviceTypeId(),
                request.dealershipId(),
                request.startTime(),
                idempotencyKey
        ));
        return AppointmentResponse.from(result);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read an appointment")
    public AppointmentResponse get(@PathVariable Long id) {
        return AppointmentResponse.from(appointmentService.get(id));
    }

    @GetMapping
    @Operation(summary = "List appointments for a dealership and time window")
    public List<AppointmentResponse> list(
            @Parameter(description = "Dealership whose appointments should be listed")
            @RequestParam Long dealershipId,
            @Parameter(description = "Inclusive start of the UTC window; appointments overlapping it are included")
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime from,
            @Parameter(description = "Exclusive end of the UTC window; must be after from")
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime to
    ) {
        return appointmentService.list(dealershipId, from, to).stream()
                .map(AppointmentResponse::from)
                .toList();
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Cancel an appointment")
    public void cancel(@PathVariable Long id) {
        appointmentService.cancel(id);
    }
}
