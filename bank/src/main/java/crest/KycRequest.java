package crest;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="kyc_request")
public class KycRequest {
    @Id UUID id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="subject") CustomerProfile customer;
    String reference;
    Instant submitted;
    Boolean approved;
    @Column(length=200) String reason;
    protected KycRequest() {}
}
