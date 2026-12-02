package ai.genesisbrands.contacts;

/**
 * Extension point: a module declares a team email address an admin can set at runtime.
 * Known keys come from these beans, never from a hardcoded list.
 */
public interface TeamContactKey {

    String key();

    String label();

    String description();

    /** An older config property read as the fallback when neither the database nor genesis.team-contacts.&lt;key&gt; is set. */
    default String legacyConfigKey() {
        return null;
    }
}
