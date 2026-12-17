package crest;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.*;
import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.repository.Repository;

@Entity
@Immutable
@Table(name="account_event")
public class AccountEvent {
    @Id long id;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="actor") CustomerProfile actor;
    @ManyToOne(fetch=FetchType.LAZY,optional=false)
    @JoinColumn(name="subject") CustomerProfile subject;
    boolean suspended;
    @Column(length=250) String reason;
    Instant createdAt;
    protected AccountEvent() {}
}

interface AccountEvents extends Repository<AccountEvent,Long> {
    @EntityGraph(attributePaths={"actor","subject"})
    List<AccountEvent> findBySubjectAccountOrderByIdDesc(UUID account,Pageable page);
}
