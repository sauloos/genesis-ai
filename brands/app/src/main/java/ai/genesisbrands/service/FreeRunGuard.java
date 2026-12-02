package ai.genesisbrands.service;

import ai.genesisbrands.model.ClientGrant;
import ai.genesisbrands.model.Engagement;
import ai.genesisbrands.model.FreeRunLog;
import ai.genesisbrands.repository.ClientGrantRepository;
import ai.genesisbrands.repository.EngagementRepository;
import ai.genesisbrands.repository.FreeRunLogRepository;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Keeps the free get-started run from being farmed. A "free run" is one started by a client with no
 * paid package: at most one per account (a failed run does not count), and at most a few new ones
 * per day from one network address. A refusal is a 429 with a plain customer message, never a
 * stack trace. Clients who have bought a package or plan are not limited here.
 */
@Service
public class FreeRunGuard {

    static final String ACCOUNT_MESSAGE =
        "You have already used your free brand preview. Choose a package to keep going, or sign in to the account that created it.";
    static final String IP_MESSAGE =
        "We have seen a lot of new brand previews from your network today. Please try again tomorrow, or sign in to continue with an existing account.";

    private final EngagementRepository engagements;
    private final ClientGrantRepository grants;
    private final FreeRunLogRepository log;
    private final boolean enabled;
    private final int perAccount;
    private final int perIpPerDay;

    public FreeRunGuard(EngagementRepository engagements, ClientGrantRepository grants, FreeRunLogRepository log,
                        @Value("${genesis.free-run.enabled:true}") boolean enabled,
                        @Value("${genesis.free-run.per-account:1}") int perAccount,
                        @Value("${genesis.free-run.per-ip-per-day:3}") int perIpPerDay) {
        this.engagements = engagements;
        this.grants = grants;
        this.log = log;
        this.enabled = enabled;
        this.perAccount = perAccount;
        this.perIpPerDay = perIpPerDay;
    }

    /** Checks the current HTTP request's client; records the run when it is allowed. */
    public void checkAndRecord(String clientUserId) {
        check(clientUserId, currentIp());
    }

    /** Throws a 429 {@link ResponseStatusException} when a free run is not allowed; otherwise records it. */
    public void check(String clientUserId, String ip) {
        if (!enabled) return;
        if (clientUserId != null && hasPaidPackage(clientUserId)) return;
        if (clientUserId != null && perAccount > 0) {
            long used = engagements.findAllByClientUserIdOrderByCreatedAtDesc(clientUserId).stream()
                .filter(e -> e.getSource() == Engagement.Source.CLIENT)
                .filter(e -> e.getStatus() != Engagement.Status.FAILED)
                .count();
            if (used >= perAccount) throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, ACCOUNT_MESSAGE);
        }
        if (ip != null && perIpPerDay > 0
            && log.countByIpAndCreatedAtAfter(ip, Instant.now().minus(Duration.ofHours(24))) >= perIpPerDay) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, IP_MESSAGE);
        }
        FreeRunLog row = new FreeRunLog();
        row.setId(UUID.randomUUID().toString());
        row.setClientUserId(clientUserId);
        row.setIp(ip);
        log.save(row);
    }

    /** True when the client holds a live package or plan grant, or has a paid engagement. */
    public boolean hasPaidPackage(String clientUserId) {
        Instant now = Instant.now();
        boolean grant = java.util.stream.Stream.of("package.", "plan.")
            .flatMap(p -> grants.findAllByClientUserIdAndGrantKeyStartingWith(clientUserId, p).stream())
            .anyMatch(g -> g.getExpiresAt() == null || g.getExpiresAt().isAfter(now));
        if (grant) return true;
        List<Engagement> mine = engagements.findAllByClientUserIdOrderByCreatedAtDesc(clientUserId);
        return mine.stream().anyMatch(e -> e.getPaymentStatus() == Engagement.PaymentStatus.PAID);
    }

    /** Same convention as ClientAuthController: first X-Forwarded-For entry, else the remote address. */
    static String ipOf(HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        if (fwd != null && !fwd.isBlank()) return fwd.split(",")[0].trim();
        return req.getRemoteAddr();
    }

    private static String currentIp() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes sra) return ipOf(sra.getRequest());
        return null;
    }
}
