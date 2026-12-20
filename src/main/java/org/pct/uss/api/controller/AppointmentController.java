package org.pct.uss.api.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.pct.uss.api.dto.AppointmentResponse;
import org.pct.uss.api.dto.BookingRequest;
import org.pct.uss.service.BookingService;
import org.pct.uss.service.dto.BookingCommand;
import org.pct.uss.service.dto.BookingResult;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/appointments")
@RequiredArgsConstructor
@Tag(name = "Appointments")
public class AppointmentController {

    private final BookingService bookingService;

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
}
