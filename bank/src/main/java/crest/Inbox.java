package crest;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/notifications")
@Tag(name="Notifications")
class Inbox {
    record Item(long id,String title,String message,Long paise,Instant date,boolean seen) {
        Item(Notification n) { this(n.id,n.title,n.message,n.paise,n.createdAt,n.seen); }
    }
    record Messages(List<Item> items,long unread,boolean more) {}
    record Count(long unread) {}

    private final Customers customers;
    private final NotificationRepository notifications;
    private final JdbcTemplate db;
    Inbox(Customers customers,NotificationRepository notifications,JdbcTemplate db) {
        this.customers=customers;this.notifications=notifications;this.db=db;
    }

    @GetMapping
    @Operation(summary="Read the signed-in account’s inbox, newest first")
    @Transactional(readOnly=true)
    public Messages list(HttpSession session,@RequestParam(defaultValue="0") int page) {
        if (page<0 || page>1000000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        UUID owner=customers.current(session).account();
        var rows=notifications.findByOwnerAccountOrderByIdDesc(owner,PageRequest.of(page,20));
        return new Messages(rows.stream().map(Item::new).toList(),notifications.countByOwnerAccountAndSeenFalse(owner),rows.hasNext());
    }

    @GetMapping("/count")
    Count count(HttpSession session) {
        return new Count(notifications.countByOwnerAccountAndSeenFalse(customers.current(session).account()));
    }

    @PostMapping("/{id}/read")
    @Operation(summary="Mark one notification as read, or all through the supplied ID")
    @Transactional
    public Count read(HttpSession session,@PathVariable long id,@RequestParam(defaultValue="false") boolean through) {
        UUID account=customers.current(session).account();
        db.update(through
            ? "update notification set seen=true where owner=? and id<=? and not seen"
            : "update notification set seen=true where owner=? and id=? and not seen",account,id);
        return new Count(notifications.countByOwnerAccountAndSeenFalse(account));
    }
}
