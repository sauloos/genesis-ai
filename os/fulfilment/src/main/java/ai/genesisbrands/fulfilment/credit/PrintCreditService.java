package ai.genesisbrands.fulfilment.credit;

import ai.genesisbrands.fulfilment.ClientEntitlementCodes;
import ai.genesisbrands.fulfilment.PrintCreditEntry;
import ai.genesisbrands.fulfilment.PrintCreditEntryRepository;
import ai.genesisbrands.fulfilment.StarterKit;
import ai.genesisbrands.fulfilment.StarterKitRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A client's print credit: granted by {@link StarterKit}s whose codes the client holds (through
 * the tenant's {@link ClientEntitlementCodes}), spent on print orders, given back when an order is
 * cancelled. Grants are made lazily whenever the balance is read, so a monthly grant needs no
 * scheduler: the first read in a month while the code is active makes that month's grant.
 * Spending draws on the grant that expires first.
 */
@Service
public class PrintCreditService {

    private static final Logger log = LoggerFactory.getLogger(PrintCreditService.class);
    private static final TypeReference<List<String>> STRINGS = new TypeReference<>() {};

    /** A balance in one currency, and when the soonest part of it expires (null = never). */
    public record Balance(BigDecimal amount, String currency, Instant nextExpiry) {
        public boolean isZero() { return amount.signum() <= 0; }
    }

    private final PrintCreditEntryRepository entries;
    private final StarterKitRepository kits;
    private final ObjectProvider<ClientEntitlementCodes> codes;
    private final ObjectMapper json = new ObjectMapper();

    public PrintCreditService(PrintCreditEntryRepository entries, StarterKitRepository kits,
                              ObjectProvider<ClientEntitlementCodes> codes) {
        this.entries = entries;
        this.kits = kits;
        this.codes = codes;
    }

    /** Makes any grant the client is due now (idempotent). Never throws. */
    public void ensureGrants(String clientRef) {
        if (clientRef == null || clientRef.isBlank()) return;
        ClientEntitlementCodes port = codes.getIfAvailable();
        if (port == null) return;
        List<String> held;
        try {
            held = port.activeCodes(clientRef);
        } catch (RuntimeException e) {
            log.warn("Could not read a client's codes for print credit: {}", e.getMessage());
            return;
        }
        if (held == null || held.isEmpty()) return;
        Instant now = Instant.now();
        for (StarterKit kit : kits.findByActiveTrue()) {
            BigDecimal amount = kit.getPrintCreditAmount();
            if (amount == null || amount.signum() <= 0) continue;
            if (strings(kit.getPackageCodesJson()).stream().noneMatch(held::contains)) continue;
            boolean monthly = StarterKit.CADENCE_MONTHLY.equalsIgnoreCase(kit.getPrintCreditCadence());
            YearMonth month = YearMonth.now(ZoneOffset.UTC);
            String key = kit.getId() + ":" + (monthly ? month.toString() : "once");
            if (entries.existsByClientRefAndSourceKey(clientRef, key)) continue;
            PrintCreditEntry g = new PrintCreditEntry();
            g.setClientRef(clientRef);
            g.setKind(PrintCreditEntry.GRANT);
            g.setAmount(amount.setScale(2, RoundingMode.HALF_UP));
            g.setCurrency(currencyOf(kit));
            g.setSourceKey(key);
            g.setNote(trim(kit.getName() + (monthly ? " · " + month : ""), 200));
            g.setExpiresAt(expiry(kit, monthly, month, now));
            try {
                entries.saveAndFlush(g);
            } catch (DataIntegrityViolationException race) {
                // another request made the same grant
            }
        }
    }

    /**
     * An admin's one-off grant (comp, test order, goodwill). Spent like any kit grant, soonest
     * expiry first; {@code expiresInMonths} of 0 or null never expires.
     */
    public PrintCreditEntry grantByAdmin(String clientRef, BigDecimal amount, String currency, String note,
                                         Integer expiresInMonths) {
        if (clientRef == null || clientRef.isBlank()) throw new IllegalArgumentException("Name the client.");
        if (amount == null || amount.signum() <= 0) throw new IllegalArgumentException("The amount must be above zero.");
        if (amount.compareTo(new BigDecimal("5000")) > 0) throw new IllegalArgumentException("At most 5000 in one grant.");
        PrintCreditEntry g = new PrintCreditEntry();
        g.setClientRef(clientRef.trim());
        g.setKind(PrintCreditEntry.GRANT);
        g.setAmount(amount.setScale(2, RoundingMode.HALF_UP));
        g.setCurrency(norm(currency));
        g.setSourceKey("admin:" + java.util.UUID.randomUUID());
        g.setNote(trim(note == null || note.isBlank() ? "Print credit from Genesis" : note.trim(), 200));
        int months = expiresInMonths == null ? 0 : expiresInMonths;
        g.setExpiresAt(months <= 0 ? null : ZonedDateTime.now(ZoneOffset.UTC).plusMonths(months).toInstant());
        return entries.saveAndFlush(g);
    }

    /** When a grant made now stops counting, or null when it never expires. */
    static Instant expiry(StarterKit kit, boolean monthly, YearMonth month, Instant now) {
        int months = kit.getPrintCreditExpiresMonths() == null ? 0 : kit.getPrintCreditExpiresMonths();
        if (months <= 0) return null;
        if (monthly) return month.plusMonths(months).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        return ZonedDateTime.ofInstant(now, ZoneOffset.UTC).plusMonths(months).toInstant();
    }

    /** The client's spendable credit in {@code currency}, after making any grant due. */
    public Balance balance(String clientRef, String currency) {
        ensureGrants(clientRef);
        String cur = norm(currency);
        BigDecimal total = BigDecimal.ZERO;
        Instant next = null;
        for (Open o : open(clientRef, cur)) {
            total = total.add(o.left);
            if (o.grant.getExpiresAt() != null && (next == null || o.grant.getExpiresAt().isBefore(next))) {
                next = o.grant.getExpiresAt();
            }
        }
        return new Balance(total.setScale(2, RoundingMode.HALF_UP), cur, next);
    }

    /** Every currency the client has credit in (usually one), after making any grant due. */
    public List<Balance> balances(String clientRef) {
        ensureGrants(clientRef);
        List<Balance> out = new ArrayList<>();
        entries.findByClientRef(clientRef).stream().map(PrintCreditEntry::getCurrency).distinct().sorted()
            .forEach(c -> {
                Balance b = balance0(clientRef, c);
                if (!b.isZero()) out.add(b);
            });
        return out;
    }

    private Balance balance0(String clientRef, String cur) {
        BigDecimal total = BigDecimal.ZERO;
        Instant next = null;
        for (Open o : open(clientRef, cur)) {
            total = total.add(o.left);
            if (o.grant.getExpiresAt() != null && (next == null || o.grant.getExpiresAt().isBefore(next))) next = o.grant.getExpiresAt();
        }
        return new Balance(total.setScale(2, RoundingMode.HALF_UP), cur, next);
    }

    /**
     * Spends up to {@code max} of the client's credit in {@code currency} on an order, soonest
     * expiry first. Returns what was spent (0 when there is none).
     */
    public synchronized BigDecimal spend(String clientRef, String currency, BigDecimal max, String orderId) {
        if (max == null || max.signum() <= 0) return BigDecimal.ZERO;
        ensureGrants(clientRef);
        BigDecimal need = max.setScale(2, RoundingMode.HALF_UP);
        BigDecimal spent = BigDecimal.ZERO;
        for (Open o : open(clientRef, norm(currency))) {
            if (need.signum() <= 0) break;
            BigDecimal take = o.left.min(need);
            if (take.signum() <= 0) continue;
            PrintCreditEntry s = new PrintCreditEntry();
            s.setClientRef(clientRef);
            s.setKind(PrintCreditEntry.SPEND);
            s.setAmount(take);
            s.setCurrency(o.grant.getCurrency());
            s.setGrantId(o.grant.getId());
            s.setOrderId(orderId);
            s.setNote("Print order " + orderId);
            entries.save(s);
            need = need.subtract(take);
            spent = spent.add(take);
        }
        return spent;
    }

    /** Gives back everything an order spent (once). Returns the amount given back. */
    public synchronized BigDecimal giveBack(String orderId) {
        if (orderId == null) return BigDecimal.ZERO;
        List<PrintCreditEntry> rows = entries.findByOrderId(orderId);
        if (rows.stream().anyMatch(r -> PrintCreditEntry.RETURN.equals(r.getKind()))) return BigDecimal.ZERO;
        BigDecimal back = BigDecimal.ZERO;
        for (PrintCreditEntry s : rows) {
            if (!PrintCreditEntry.SPEND.equals(s.getKind())) continue;
            PrintCreditEntry r = new PrintCreditEntry();
            r.setClientRef(s.getClientRef());
            r.setKind(PrintCreditEntry.RETURN);
            r.setAmount(s.getAmount());
            r.setCurrency(s.getCurrency());
            r.setGrantId(s.getGrantId());
            r.setOrderId(orderId);
            r.setNote("Cancelled print order " + orderId);
            entries.save(r);
            back = back.add(s.getAmount());
        }
        return back;
    }

    private record Open(PrintCreditEntry grant, BigDecimal left) {}

    /** Unexpired grants in a currency with something left, soonest expiry first. */
    private List<Open> open(String clientRef, String currency) {
        List<PrintCreditEntry> all = entries.findByClientRef(clientRef);
        Map<String, BigDecimal> used = new HashMap<>();
        for (PrintCreditEntry e : all) {
            if (e.getGrantId() == null) continue;
            BigDecimal delta = PrintCreditEntry.SPEND.equals(e.getKind()) ? e.getAmount()
                : PrintCreditEntry.RETURN.equals(e.getKind()) ? e.getAmount().negate() : BigDecimal.ZERO;
            used.merge(e.getGrantId(), delta, BigDecimal::add);
        }
        Instant now = Instant.now();
        List<Open> out = new ArrayList<>();
        for (PrintCreditEntry g : all) {
            if (!PrintCreditEntry.GRANT.equals(g.getKind()) || !currency.equalsIgnoreCase(g.getCurrency())) continue;
            if (g.getExpiresAt() != null && !g.getExpiresAt().isAfter(now)) continue;
            BigDecimal left = g.getAmount().subtract(used.getOrDefault(g.getId(), BigDecimal.ZERO));
            if (left.signum() > 0) out.add(new Open(g, left));
        }
        out.sort(Comparator.comparing((Open o) -> o.grant.getExpiresAt() == null ? Instant.MAX : o.grant.getExpiresAt())
            .thenComparing(o -> o.grant.getCreatedAt()));
        return out;
    }

    private static String currencyOf(StarterKit kit) {
        String c = kit.getPrintCreditCurrency();
        return c == null || c.isBlank() ? "USD" : norm(c);
    }

    private static String norm(String currency) {
        return currency == null ? "USD" : currency.trim().toUpperCase(Locale.ROOT);
    }

    private static String trim(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }

    private List<String> strings(String text) {
        if (text == null || text.isBlank()) return List.of();
        try {
            return json.readValue(text, STRINGS);
        } catch (Exception e) {
            return List.of();
        }
    }
}
