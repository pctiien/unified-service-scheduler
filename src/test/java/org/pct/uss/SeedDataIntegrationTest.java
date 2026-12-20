package org.pct.uss;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.pct.uss.domain.AppointmentStatus;
import org.pct.uss.repository.DealershipRepository;
import org.pct.uss.repository.ServiceBayRepository;
import org.pct.uss.repository.ServiceTypeRepository;
import org.pct.uss.repository.TechnicianQualificationRepository;
import org.pct.uss.repository.TechnicianRepository;
import org.pct.uss.support.AbstractIntegrationTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;

class SeedDataIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    DealershipRepository dealershipRepository;

    @Autowired
    ServiceTypeRepository serviceTypeRepository;

    @Autowired
    ServiceBayRepository serviceBayRepository;

    @Autowired
    TechnicianRepository technicianRepository;

    @Autowired
    TechnicianQualificationRepository technicianQualificationRepository;

    @Test
    void referenceDataIsSeeded() {
        assertThat(dealershipRepository.count()).isEqualTo(2);
        assertThat(serviceTypeRepository.count()).isEqualTo(4);
        assertThat(serviceBayRepository.count()).isEqualTo(3);
        assertThat(technicianRepository.count()).isEqualTo(3);
        assertThat(technicianQualificationRepository.count()).isEqualTo(8);
    }

    @Test
    void availabilityQueriesUseQualificationsAndDealershipScope() {
        LocalDateTime start = LocalDateTime.of(2026, 12, 21, 10, 0);
        LocalDateTime end = start.plusMinutes(90);

        List<Long> technicianIds = technicianRepository.findAvailableQualifiedTechnicianIds(
                1L, 2L, AppointmentStatus.CONFIRMED, start, end, Pageable.unpaged());
        assertThat(technicianIds).containsExactly(1L);

        List<Long> bayIds = serviceBayRepository.findAvailableServiceBayIds(
                1L, AppointmentStatus.CONFIRMED, start, end, Pageable.unpaged());
        assertThat(bayIds).containsExactly(1L, 2L);
    }
}
