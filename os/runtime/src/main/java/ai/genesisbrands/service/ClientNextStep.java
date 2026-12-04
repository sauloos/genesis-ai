package ai.genesisbrands.service;

/**
 * One suggested next action for a client, in a shape the generic nextSteps widget can show.
 *
 * @param id       provider-unique id
 * @param priority higher shows first
 * @param ctaLabel button label, null for a step with no action
 * @param ctaUrl   where the button goes, null for no action
 * @param kind     free label such as {@code decision} or {@code brand}, for styling and analytics
 * @param tag      short eyebrow saying why it is worth doing ("Free in your kit"), or null
 * @param value    what the client gets for free or already has ("Already paid for"), or null
 * @param ctaTopic a page bus topic the button emits first (e.g. {@code consultant.open}); when a
 *                 widget on the page handles it the link is not followed, else {@code ctaUrl} is
 */
public record ClientNextStep(String id, String title, String body, int priority, String ctaLabel, String ctaUrl,
                             String kind, String tag, String value, String ctaTopic) {

    public ClientNextStep(String id, String title, String body, int priority, String ctaLabel, String ctaUrl, String kind) {
        this(id, title, body, priority, ctaLabel, ctaUrl, kind, null, null, null);
    }
}
