package crest;

import jakarta.persistence.*;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

@Entity
@Immutable
@Table(name="upi_address")
public class UpiAddress {
    @Id UUID owner;
    String address;
    protected UpiAddress() {}
}
