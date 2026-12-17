package crest;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="payment_alert")
public class PaymentAlert {
    @Id @Column(name="payment_id") UUID paymentId;
    @OneToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="payment_id",insertable=false,updatable=false) Payment payment;
    String reason;
    @ManyToOne(fetch=FetchType.LAZY)
    @JoinColumn(name="reviewer") CustomerProfile reviewer;
    Instant reviewed;
    @Column(length=200) String resolution;
    protected PaymentAlert() {}
}
