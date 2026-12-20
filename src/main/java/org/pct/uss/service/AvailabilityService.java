package org.pct.uss.service;

import java.time.OffsetDateTime;
import org.pct.uss.service.dto.AvailabilityResult;

public interface AvailabilityService {

    AvailabilityResult check(Long dealershipId, Long serviceTypeId, OffsetDateTime startTime);
}
