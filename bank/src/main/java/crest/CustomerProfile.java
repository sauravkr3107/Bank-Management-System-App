package crest;

import jakarta.persistence.*;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="customer")
public class CustomerProfile {
    @Id UUID account;
    @Column(name="display_name",length=64) String name;
    @Column(length=254) String email;
    protected CustomerProfile() {}
}
