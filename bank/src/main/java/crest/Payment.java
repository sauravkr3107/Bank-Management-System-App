package crest;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="payment")
public class Payment {
    @Id UUID id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="sender") CustomerProfile sender;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="recipient") CustomerProfile recipient;
    @Column(name="cents") long paise;
    String operation;
    Instant createdAt;
    protected Payment() {}
}
