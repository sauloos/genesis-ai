package ai.genesisbrands.controller;

import java.util.List;
import java.util.Optional;

/**
 * What the brandName widget needs about the client's chosen direction: its name forms and the
 * descriptor options. The adopting app implements it over its own engagement model.
 */
public interface BrandNameSource {

    /** One descriptor the Copy agent proposed, with why; {@code recommended} marks its pick. */
    record Option(String text, String reason, boolean recommended) {}

    /**
     * @param descriptor the descriptor in use (the client's choice, else the recommendation), or null
     * @param chosenBy   "client" once the client chose, "recommended" for the agent's pick, else null
     * @param legalName  the registered name from account settings, or null
     * @param descriptorShown the descriptor as its own line under the name, kept whole ("Coffee Roasters"
     *                   under "One Way Coffee"); null when it only echoes the name
     * @param fullName   name and descriptor as one name in text, no word said twice ("One Way Coffee Roasters")
     * @param nameShown  the name over {@code descriptorShown} in the stacked form, without the words the
     *                   line under it starts with ("One Way" over "Coffee Roasters")
     */
    record Names(String brandName, String descriptor, String chosenBy, List<Option> options, String legalName,
                 String descriptorShown, String fullName, String nameShown) {}

    /** The active brand's names, or empty when it has no finished, chosen direction yet. */
    Optional<Names> namesFor(String clientUserId);

    /**
     * Starts setting the descriptor (already tidied) on the active brand's chosen direction; the
     * brand book and logo family are remade. Returns the job id, polled at {@code /api/client/jobs/{id}}.
     */
    String chooseDescriptor(String clientUserId, String descriptor);
}
