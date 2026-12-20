package org.pct.uss.repository;

import org.pct.uss.domain.model.TechnicianQualification;
import org.pct.uss.domain.model.TechnicianQualificationId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TechnicianQualificationRepository
        extends JpaRepository<TechnicianQualification, TechnicianQualificationId> {
}
