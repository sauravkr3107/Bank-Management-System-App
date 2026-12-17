package crest;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Entity
@Table(name="expense_group")
public class ExpenseGroup {
    @Id UUID id;
    UUID owner;
    @Column(length=48) String title;
    int revision;
    protected ExpenseGroup() {}
}

@Entity
@Table(name="group_person")
class GroupPerson {
    @Id UUID id;
    UUID book;
    int slot;
    @Column(length=32) String label;
    protected GroupPerson() {}
}

@Entity
@Table(name="group_entry")
class GroupEntry {
    @Id UUID id;
    UUID book;
    int positionNo;
    Instant createdAt;
    boolean undone;
    protected GroupEntry() {}
}

@Entity
@Table(name="shared_cost")
class SharedCost {
    @Id UUID id;
    @Column(length=48) String label;
    int payer;
    long amount;
    protected SharedCost() {}
}

@Entity
@Table(name="cost_share")
class CostShare {
    @Id UUID id;
    UUID costId;
    int slot,weight;
    long amount;
    protected CostShare() {}
}

@Entity
@Table(name="group_repayment")
class GroupRepayment {
    @Id UUID id;
    int debtor,creditor;
    long amount;
    protected GroupRepayment() {}
}

@Service
class GroupStore {
    record Summary(UUID id,String title) {}
    record Line(UUID id,Instant created,String label,int payer,Integer recipient,long amount,long[] shares,boolean undone) {}
    record Book(String title,int revision,List<String> people,long[] balances,List<Line> lines) {}
    private final EntityManager em;
    GroupStore(EntityManager em) { this.em=em; }

    static String label(String value,int max) {
        if(value==null || value.isBlank() || value.length()>max || value.chars().anyMatch(Character::isISOControl))
            throw new ResponseStatusException(BAD_REQUEST,"Enter valid names and descriptions.");
        return value.strip();
    }
    List<Summary> list(UUID owner) {
        return em.createQuery("from ExpenseGroup where owner=:owner order by title",ExpenseGroup.class)
            .setParameter("owner",owner).getResultList().stream().map(g->new Summary(g.id,g.title)).toList();
    }
    @Transactional
    public UUID create(UUID owner,String title,List<String> people) {
        if(people==null || people.size()<2 || people.size()>12) throw new ResponseStatusException(BAD_REQUEST,"Add 2–12 people.");
        var g=new ExpenseGroup();
        g.id=UUID.randomUUID();g.owner=owner;g.title=label(title,48);
        em.createNativeQuery("select account from customer where account=? for update").setParameter(1,owner).getSingleResult();
        var groups=list(owner);
        if(groups.size()>=20 || groups.stream().anyMatch(s->s.title.equalsIgnoreCase(g.title)))
            throw new ResponseStatusException(CONFLICT,"Use a unique group name. You can keep up to 20 groups.");
        em.persist(g);
        var names=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for(int i=0;i<people.size();i++) {
            var person=new GroupPerson();
            person.id=UUID.randomUUID();person.book=g.id;person.slot=i;person.label=label(people.get(i),32);
            if(!names.add(person.label)) throw new ResponseStatusException(BAD_REQUEST,"Use distinct names for each person.");
            em.persist(person);
        }
        return g.id;
    }
    private ExpenseGroup group(UUID owner,UUID id,Integer expected) {
        var group=em.find(ExpenseGroup.class,id,expected==null?LockModeType.NONE:LockModeType.PESSIMISTIC_WRITE);
        if(group==null || !owner.equals(group.owner)) throw new ResponseStatusException(NOT_FOUND);
        if(expected!=null && expected!=group.revision)
            throw new ResponseStatusException(CONFLICT,"Group changed. Refresh before continuing.");
        return group;
    }
    private List<String> names(UUID id) {
        return em.createQuery("select label from GroupPerson where book=:id order by slot",String.class)
            .setParameter("id",id).getResultList();
    }
    @Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Book read(UUID owner,UUID id) {
        return snapshot(group(owner,id,null));
    }
    private Book snapshot(ExpenseGroup group) {
        var people=names(group.id);
        long[] balances=new long[people.size()];
        var lines=new ArrayList<Line>();
        var shares=new HashMap<UUID,long[]>();
        for(var share:em.createQuery("""
                select s from CostShare s join GroupEntry e on e.id=s.costId where e.book=:id
                """,CostShare.class).setParameter("id",group.id).getResultList())
            shares.computeIfAbsent(share.costId,k->new long[people.size()])[share.slot]=share.amount;
        var entries=em.createQuery("""
            select e,c,r from GroupEntry e left join SharedCost c on c.id=e.id
            left join GroupRepayment r on r.id=e.id where e.book=:id order by e.positionNo desc
            """,Object[].class).setParameter("id",group.id).getResultList();
        for(var row:entries) {
            var e=(GroupEntry)row[0];
            if(row[1] instanceof SharedCost c) {
                long[] parts=shares.get(e.id);
                if(!e.undone) {
                    balances[c.payer]+=c.amount;
                    for(int i=0;i<parts.length;i++) balances[i]-=parts[i];
                }
                lines.add(new Line(e.id,e.createdAt,c.label,c.payer,null,c.amount,parts,e.undone));
            } else {
                var r=(GroupRepayment)row[2];
                if(!e.undone) {
                    balances[r.debtor]+=r.amount;
                    balances[r.creditor]-=r.amount;
                }
                lines.add(new Line(e.id,e.createdAt,"Repayment",r.debtor,r.creditor,r.amount,null,e.undone));
            }
        }
        return new Book(group.title,group.revision,people,balances,lines);
    }
    private UUID append(ExpenseGroup group) {
        if(group.revision>=1000) throw new ResponseStatusException(CONFLICT,"Start a new group after 1,000 changes.");
        var e=new GroupEntry();
        e.id=UUID.randomUUID();e.book=group.id;e.positionNo=++group.revision;e.createdAt=Instant.now();
        em.persist(e);
        return e.id;
    }
    @Transactional
    public void expense(UUID owner,UUID id,GroupController.Cost input,long[] parts) {
        var g=group(owner,id,input.revision());
        if(parts.length!=names(id).size()) throw new ResponseStatusException(BAD_REQUEST);
        var cost=new SharedCost();
        cost.id=append(g);cost.label=label(input.label(),48);cost.payer=input.payer();cost.amount=input.amount();
        em.persist(cost);
        for(int i=0;i<parts.length;i++) {
            var share=new CostShare();
            share.id=UUID.randomUUID();share.costId=cost.id;share.slot=i;
            share.weight=input.weights()[i];share.amount=parts[i];
            em.persist(share);
        }
    }
    @Transactional
    public void repay(UUID owner,UUID id,int revision,GroupController.Step step) {
        var g=group(owner,id,revision);
        var balances=snapshot(g).balances;
        int from=step.debtor(),to=step.creditor();
        if(from<0 || to<0 || from>=balances.length || to>=balances.length || step.amount()<1 ||
            step.amount()>Math.min(-balances[from],balances[to])) throw new ResponseStatusException(BAD_REQUEST);
        var r=new GroupRepayment();
        r.id=append(g);r.debtor=from;r.creditor=to;r.amount=step.amount();
        em.persist(r);
    }
    @Transactional
    public void undo(UUID owner,UUID id,int revision) {
        var g=group(owner,id,revision);
        var latest=em.createQuery("from GroupEntry where book=:id and undone=false order by positionNo desc",GroupEntry.class)
            .setParameter("id",id).setMaxResults(1).getResultStream().findFirst()
            .orElseThrow(()->new ResponseStatusException(CONFLICT,"Nothing left to undo."));
        latest.undone=true;
        g.revision++;
    }
    @Transactional
    public void remove(UUID owner,UUID id,int revision) { em.remove(group(owner,id,revision)); }
}
