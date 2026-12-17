package crest;

import jakarta.persistence.*;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="virtual_card")
public class VirtualCard {
    @Id UUID owner;
    String suffix;
    boolean frozen;
    long dailyLimit;
    protected VirtualCard() {}
}
