package crest;

import jakarta.persistence.*;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="beneficiary")
public class Beneficiary {
    @Embeddable
    public record Key(UUID owner,UUID payee) implements java.io.Serializable {}
    @EmbeddedId Key key;
    protected Beneficiary() {}
}
