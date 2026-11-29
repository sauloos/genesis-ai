package ai.genesisbrands.platform;

/**
 * How an agent's output is stored, declared per agent through {@link CoreAgent#outputMode()}.
 * <ul>
 *   <li>{@link #SLOT}: one canonical output per (engagement, direction, agent), overwritten in
 *       place. The brand specialists (Copy, Visual Identity, Logo, Playbook, Brand Book) are
 *       SLOT agents and are cascade-coupled.</li>
 *   <li>{@link #CREATE}: every invocation appends a new asset instance (a generated document, a
 *       business card, a flyer, ...). A CREATE agent may read SLOT output as brief context but is
 *       never cascade-coupled to it.</li>
 * </ul>
 */
public enum OutputMode {
    SLOT,
    CREATE
}
