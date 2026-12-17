package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.*;
import org.hibernate.annotations.Immutable;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@Transactional(readOnly=true)
class ProductHistory {
    record Item(UUID id,String label,long paise,Instant date) {}
    private final EntityManager em;
    private final Customers customers;

    ProductHistory(EntityManager em,Customers customers) {
        this.em=em;
        this.customers=customers;
    }

    private UUID customer(HttpSession session) {
        var member=customers.current(session);
        if(member.admin() || member.teller()) throw new ResponseStatusException(FORBIDDEN);
        return member.account();
    }

    @GetMapping("/api/loans/{id}/history")
    public List<Item> loan(HttpSession session,@PathVariable UUID id) {
        var owner=customer(session);
        var loan=em.find(PersonalLoan.class,id);
        if(loan==null || !owner.equals(loan.borrower)) throw new ResponseStatusException(NOT_FOUND);
        return loan.entries.stream().map(e->new Item(e.id,e.installment==0?"Disbursement":"EMI "+e.installment,
            e.paise,e.createdAt)).toList();
    }

    @GetMapping("/api/deposits/{id}/history")
    public List<Item> deposit(HttpSession session,@PathVariable UUID id) {
        var owner=customer(session);
        var plan=em.find(SavingsPlan.class,id);
        if(plan==null || !owner.equals(plan.owner)) throw new ResponseStatusException(NOT_FOUND);
        return plan.entries.stream().map(e->new Item(e.id,e.installment==0?"Closure":"Contribution "+e.installment,
            e.paise,e.createdAt)).toList();
    }
}

@MappedSuperclass
abstract class ProductEntry {
    @Id UUID id;
    int installment;
    long paise;
    Instant createdAt;
}

@Entity @Immutable @Table(name="loan")
class PersonalLoan {
    @Id UUID id;
    UUID borrower;
    @OneToMany(mappedBy="loan") @OrderBy("installment ASC")
    List<LoanEntry> entries;
    protected PersonalLoan() {}
}

@Entity @Immutable @Table(name="loan_entry")
class LoanEntry extends ProductEntry {
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="loan_id")
    PersonalLoan loan;
    protected LoanEntry() {}
}

@Entity @Immutable @Table(name="savings_plan")
class SavingsPlan {
    @Id UUID id;
    UUID owner;
    @OneToMany(mappedBy="plan") @OrderBy("createdAt ASC, installment ASC")
    List<SavingsEntry> entries;
    protected SavingsPlan() {}
}

@Entity @Immutable @Table(name="savings_entry")
class SavingsEntry extends ProductEntry {
    @ManyToOne(fetch=FetchType.LAZY,optional=false) @JoinColumn(name="plan")
    SavingsPlan plan;
    protected SavingsEntry() {}
}
