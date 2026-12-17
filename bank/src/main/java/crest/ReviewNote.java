package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.*;
import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.repository.Repository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Entity
@Immutable
@Table(name="review_note")
public class ReviewNote {
    @Id long id;
    UUID paymentId;
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="author")
    CustomerProfile author;
    @Column(length=300) String note;
    Instant createdAt;
    protected ReviewNote() {}
}

interface ReviewNotes extends Repository<ReviewNote,Long> {
    @EntityGraph(attributePaths="author")
    List<ReviewNote> findByPaymentIdOrderByIdDesc(UUID id,Pageable page);
}

@RestController
@RequestMapping("/api/admin/alerts/{id}/notes")
class NoteController {
    record Item(long id,String author,String note,Instant date) {}
    private final Customers customers;
    private final ReviewNotes notes;
    private final JdbcTemplate db;

    NoteController(Customers customers,ReviewNotes notes,JdbcTemplate db) {
        this.customers=customers;this.notes=notes;this.db=db;
    }
    private UUID admin(HttpSession session) {
        var member=customers.current(session);
        if(!member.admin()) throw new ResponseStatusException(FORBIDDEN);
        return member.account();
    }
    @GetMapping
    List<Item> list(HttpSession session,@PathVariable UUID id,@RequestParam(defaultValue="0") int page) {
        admin(session);
        if(page<0 || page>1000000) throw new ResponseStatusException(BAD_REQUEST);
        return notes.findByPaymentIdOrderByIdDesc(id,PageRequest.of(page,20)).stream()
            .map(n->new Item(n.id,n.author.email,n.note,n.createdAt)).toList();
    }
    @PostMapping
    @Transactional
    public void add(HttpSession session,@PathVariable UUID id,@RequestParam String note) {
        UUID author=admin(session);
        if(note.strip().length()<3 || note.length()>300 || note.indexOf('\0')>=0)
            throw new ResponseStatusException(BAD_REQUEST,"Enter a note of 3–300 characters.");
        int added=db.update("""
            insert into review_note(payment_id,author,note)
            select payment_id,?,? from payment_alert where payment_id=? and reviewed is null for update
            """,author,note.strip(),id);
        if(added!=1) throw new ResponseStatusException(CONFLICT,"Alert unavailable or already reviewed.");
    }
}
