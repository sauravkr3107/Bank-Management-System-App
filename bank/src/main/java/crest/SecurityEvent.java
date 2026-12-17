package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.*;
import org.hibernate.annotations.Immutable;
import org.springframework.data.repository.Repository;
import org.springframework.web.bind.annotation.*;

@Entity
@Immutable
@Table(name="security_event")
public class SecurityEvent {
    @Id long id;
    UUID owner;
    @Column(length=64) String action;
    Instant createdAt;
    protected SecurityEvent() {}
}

interface SecurityEvents extends Repository<SecurityEvent,Long> {
    List<SecurityEvent> findTop20ByOwnerOrderByIdDesc(UUID owner);
}

@RestController
class SecurityHistory {
    record Item(String action,Instant date) {}
    private final SecurityEvents events;
    private final Customers customers;
    SecurityHistory(SecurityEvents events,Customers customers) {
        this.events=events;
        this.customers=customers;
    }

    @GetMapping("/api/sessions/history")
    List<Item> history(HttpSession session) {
        var account=customers.current(session).account();
        return events.findTop20ByOwnerOrderByIdDesc(account).stream()
            .map(e->new Item(e.action,e.createdAt)).toList();
    }
}
