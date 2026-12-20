package org.pct.uss.domain.model;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "technician_qualifications")
@Getter
@Setter
@NoArgsConstructor
public class TechnicianQualification {

    @EmbeddedId
    private TechnicianQualificationId id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId("technicianId")
    @JoinColumn(name = "technician_id", nullable = false)
    private Technician technician;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId("serviceTypeId")
    @JoinColumn(name = "service_type_id", nullable = false)
    private ServiceType serviceType;

    public TechnicianQualification(Technician technician, ServiceType serviceType) {
        this.id = new TechnicianQualificationId(technician.getId(), serviceType.getId());
        this.technician = technician;
        this.serviceType = serviceType;
    }
}
