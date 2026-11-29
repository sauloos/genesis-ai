package ai.genesisbrands.platform.print;

/**
 * Where a partner ships an order. Partners ship white-label: no partner branding reaches the
 * recipient.
 *
 * @param name       recipient name
 * @param company    company, or null
 * @param line1      first address line
 * @param line2      second address line, or null
 * @param city       city or town
 * @param region     state, county or province, or null
 * @param postalCode postal or ZIP code
 * @param country    ISO 3166-1 alpha-2 country code
 * @param email      recipient email for carrier notices, or null
 * @param phone      recipient phone (some carriers require it), or null
 */
public record ShipTo(
    String name,
    String company,
    String line1,
    String line2,
    String city,
    String region,
    String postalCode,
    String country,
    String email,
    String phone
) {}
