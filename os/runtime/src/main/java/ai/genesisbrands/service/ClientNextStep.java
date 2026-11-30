package ai.genesisbrands.service;

/**
 * One suggested next action for a client, in a shape the generic nextSteps widget can show.
 *
 * @param id       provider-unique id
 * @param priority higher shows first
 * @param ctaLabel button label, null for a step with no action
 * @param ctaUrl   where the button goes, null for no action
 * @param kind     free label such as {@code decision} or {@code brand}, for styling and analytics
 */
public record ClientNextStep(String id, String title, String body, int priority, String ctaLabel, String ctaUrl, String kind) {}
