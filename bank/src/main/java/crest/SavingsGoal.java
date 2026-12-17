package crest;

import jakarta.persistence.*;
import jakarta.servlet.http.HttpSession;
import java.util.*;
import org.springframework.data.repository.CrudRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Entity
@Table(name="savings_goal")
public class SavingsGoal {
    record Goal(String label,long target) {}
    @Id UUID owner;
    @Column(length=48) String label;
    long target;
    protected SavingsGoal() {}
    SavingsGoal(UUID owner,String label,long target) {
        this.owner=owner;this.label=label;this.target=target;
    }
}

interface SavingsGoals extends CrudRepository<SavingsGoal,UUID> {}

@RestController
@RequestMapping("/api/goal")
class GoalController {
    private final Customers customers;
    private final SavingsGoals goals;
    GoalController(Customers customers,SavingsGoals goals) {
        this.customers=customers;this.goals=goals;
    }
    private UUID owner(HttpSession session) {
        var user=customers.current(session);
        if(user.admin() || user.teller()) throw new ResponseStatusException(FORBIDDEN);
        return user.account();
    }
    @GetMapping
    SavingsGoal.Goal get(HttpSession session) {
        return goals.findById(owner(session)).map(g->new SavingsGoal.Goal(g.label,g.target)).orElse(new SavingsGoal.Goal("",0));
    }
    @PostMapping
    @Transactional
    public SavingsGoal.Goal save(HttpSession session,@RequestBody SavingsGoal.Goal goal) {
        var id=owner(session);
        if(goal.label()==null || goal.label().isBlank() || goal.label().length()>48 ||
            goal.target()<100 || goal.target()>10_000_000_000L)
            throw new ResponseStatusException(BAD_REQUEST,"Check the goal name and target amount.");
        var saved=goals.save(new SavingsGoal(id,goal.label().strip(),goal.target()));
        return new SavingsGoal.Goal(saved.label,saved.target);
    }
    @PostMapping("/remove")
    void remove(HttpSession session) {
        goals.deleteById(owner(session));
    }
}
