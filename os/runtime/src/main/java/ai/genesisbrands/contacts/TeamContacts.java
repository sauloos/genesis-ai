package ai.genesisbrands.contacts;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Team email addresses by key. The database value (set in the admin page) wins; otherwise
 * {@code genesis.team-contacts.<key>}, then the key's legacy config property. Read per use, never cached.
 */
@Service
public class TeamContacts {

    public enum Source { db, config, none }

    public record Resolved(String email, Source source) {}

    private static final Pattern EMAIL = Pattern.compile("^[^@\\s,;]+@[^@\\s,;]+\\.[^@\\s,;]+$");

    private final TeamContactRepository repo;
    private final Environment env;
    private final List<TeamContactKey> keys;

    public TeamContacts(TeamContactRepository repo, Environment env, List<TeamContactKey> keys) {
        this.repo = repo;
        this.env = env;
        this.keys = keys;
    }

    public List<TeamContactKey> keys() {
        return keys;
    }

    public Optional<TeamContactKey> keyOf(String key) {
        return keys.stream().filter(k -> k.key().equals(key)).findFirst();
    }

    /** The address for a key, or an empty string when nothing is set. */
    public String email(String key) {
        return resolve(key).email();
    }

    public Resolved resolve(String key) {
        String db = repo.findById(key).map(TeamContact::getEmail).orElse(null);
        if (db != null && !db.isBlank()) return new Resolved(db.trim(), Source.db);
        String cfg = blankToNull(env.getProperty("genesis.team-contacts." + key));
        if (cfg == null) {
            String legacy = keyOf(key).map(TeamContactKey::legacyConfigKey).orElse(null);
            if (legacy != null) cfg = blankToNull(env.getProperty(legacy));
        }
        return cfg != null ? new Resolved(cfg.trim(), Source.config) : new Resolved("", Source.none);
    }

    /** Saves the override; a blank value clears it. Throws IllegalArgumentException on a bad address or unknown key. */
    public void save(String key, String email) {
        if (keyOf(key).isEmpty()) throw new IllegalArgumentException("Unknown contact key: " + key);
        if (email == null || email.isBlank()) {
            repo.deleteById(key);
            return;
        }
        if (!isValid(email)) throw new IllegalArgumentException("Not a valid email address: " + email);
        TeamContact c = repo.findById(key).orElseGet(() -> new TeamContact(key, email));
        c.setEmail(email.trim());
        c.setUpdatedAt(Instant.now());
        repo.save(c);
    }

    /** One address, or several separated by commas (the alert mailer accepts a list). */
    static boolean isValid(String email) {
        for (String part : email.trim().split("\\s*,\\s*")) {
            if (!EMAIL.matcher(part).matches()) return false;
        }
        return true;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
