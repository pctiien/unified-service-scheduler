package org.pct.uss.repository;

import java.util.Optional;
import org.pct.uss.domain.model.ServiceType;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ServiceTypeRepository extends JpaRepository<ServiceType, Long> {

    Optional<ServiceType> findByCode(String code);
}
