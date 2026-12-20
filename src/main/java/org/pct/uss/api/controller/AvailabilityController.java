package org.pct.uss.api.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.pct.uss.api.dto.AvailabilityResponse;
import org.pct.uss.service.dto.AvailabilityResult;
import org.pct.uss.service.AvailabilityService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/dealerships")
@RequiredArgsConstructor
@Tag(name = "Availability")
public class AvailabilityController {

    private final AvailabilityService availabilityService;

    @GetMapping("/{dealershipId}/availability")
    @Operation(summary = "Check available technicians and service bays")
    public AvailabilityResponse checkAvailability(
            @PathVariable Long dealershipId,
            @RequestParam Long serviceTypeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) OffsetDateTime startTime
    ) {
        AvailabilityResult result = availabilityService.check(dealershipId, serviceTypeId, startTime);
        return AvailabilityResponse.from(result);
    }
}
