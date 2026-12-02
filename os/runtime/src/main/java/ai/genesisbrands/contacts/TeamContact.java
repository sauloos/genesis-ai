package ai.genesisbrands.contacts;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** An admin-set team email address; overrides the config fallback for its key. */
@Entity
@Table(name = "team_contact")
@Data
@NoArgsConstructor
public class TeamContact {

    @Id
    @Column(name = "contact_key", length = 64)
    private String key;

    @Column(nullable = false, length = 500)
    private String email;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public TeamContact(String key, String email) {
        this.key = key;
        this.email = email;
    }
}
