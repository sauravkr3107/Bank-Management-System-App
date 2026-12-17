package crest;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="account_activity")
public class AccountActivity {
    @Embeddable
    public record Key(UUID account,UUID id) implements java.io.Serializable {}

    @EmbeddedId Key key;
    String party;
    long paise;
    String note;
    Instant createdAt;
    protected AccountActivity() {}
}
