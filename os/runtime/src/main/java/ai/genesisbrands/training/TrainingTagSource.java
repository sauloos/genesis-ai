package ai.genesisbrands.training;

import java.util.List;

/**
 * Extra tags a trainer can put on a training session, beyond the agent ids: for example the
 * product types of the print catalogue, so best practice written for "mugs" reaches every mug
 * design. Any module may contribute; the training page lists each source as its own group.
 */
public interface TrainingTagSource {

    /** One tag: {@code value} is stored on the session, {@code label} is shown, {@code group} heads the chips. */
    record TrainingTag(String value, String label, String group) {}

    List<TrainingTag> trainingTags();
}
