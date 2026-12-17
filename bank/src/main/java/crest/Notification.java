package crest;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
public class Notification {
    @Id @GeneratedValue(strategy=GenerationType.IDENTITY) Long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="owner") CustomerProfile owner;
    @Column(length=100) String title;
    @Column(columnDefinition="text") String message;
    Long paise;
    Instant createdAt;
    boolean seen;
    protected Notification() {}
}
