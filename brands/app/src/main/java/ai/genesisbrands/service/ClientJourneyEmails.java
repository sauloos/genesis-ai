package ai.genesisbrands.service;

import ai.genesisbrands.service.mail.EmailLayout;
import ai.genesisbrands.service.mail.EmailLayout.Content;
import ai.genesisbrands.service.mail.EmailLayout.Rendered;

import java.util.List;
import java.util.Map;

/**
 * The client journey emails, as copy plus the shared {@link EmailLayout}. Pure: no mail, no I/O.
 * Always three directions; the strategy document is internal and is never mentioned.
 */
final class ClientJourneyEmails {

    static final String BRAND = "Genesis Brands";

    private ClientJourneyEmails() {}

    static Rendered journeyStarted(String name, String progressUrl) {
        return EmailLayout.render(new Content(BRAND, "We're making your brand",
            "Three directions are on the way. You don't need to keep the page open.",
            EmailLayout.greeting(name),
            List.of("Thank you for your answers. We are now working out what your business stands for and shaping "
                    + "three directions: Anchored, Evolved and Disruptive. Most brands take about 30 minutes.",
                "You don't need to keep the page open. We will email you when they are ready."),
            null, null, "Watch progress", progressUrl, null));
    }

    /** {@code tagline} and {@code taglineDirection} may be null. */
    static Rendered directionsReady(String name, String tagline, String taglineDirection, String chooseUrl) {
        return EmailLayout.render(new Content(BRAND, "Your three directions are ready",
            "Anchored, Evolved and Disruptive are ready to look through.",
            EmailLayout.greeting(name),
            List.of("Anchored, Evolved and Disruptive are ready to look through and compare. "
                + "They are previews: choose one and a package to keep it."),
            blankToNull(tagline), blankToNull(tagline) == null ? null : label(taglineDirection),
            "See your directions", chooseUrl, null));
    }

    static Rendered takingLonger(String name, String progressUrl) {
        return EmailLayout.render(new Content(BRAND, "Your brand is taking a little longer",
            "Nothing is lost. We will email you the moment your directions are ready.",
            EmailLayout.greeting(name),
            List.of("Your directions are taking longer than usual. We are checking on it. "
                    + "Your answers are saved and nothing is lost.",
                "We will email you the moment they are ready."),
            null, null, "See progress", progressUrl, null));
    }

    /** {@code contactUrl} is a mailto: link; replying to the email reaches the team too. */
    static Rendered problem(String name, String contactUrl) {
        return EmailLayout.render(new Content(BRAND, "We are finishing your brand by hand",
            "A person on our team is finishing it. You don't need to do anything.",
            EmailLayout.greeting(name),
            List.of("Part of your brand did not come out right, even after a second try. A person on our team "
                    + "will finish it by hand and email you as soon as your three directions are ready. "
                    + "Your answers and the other work are saved.",
                "You don't need to do anything. If you want to talk to us, reply to this email."),
            null, null, "Contact us", contactUrl, null));
    }

    /** Picks the suggested direction's tagline: Evolved if it has one, else the first with a tagline. */
    static Map.Entry<String, String> pickTagline(Map<String, String> taglineByDirection) {
        String evolved = taglineByDirection.get("EVOLVED");
        if (evolved != null && !evolved.isBlank()) return Map.entry("EVOLVED", evolved);
        for (Map.Entry<String, String> e : taglineByDirection.entrySet()) {
            if (e.getValue() != null && !e.getValue().isBlank()) return e;
        }
        return null;
    }

    private static String label(String direction) {
        if (direction == null || direction.isBlank()) return null;
        String d = direction.trim().toLowerCase();
        return Character.toUpperCase(d.charAt(0)) + d.substring(1);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
