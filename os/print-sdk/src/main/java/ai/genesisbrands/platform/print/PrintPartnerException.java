package ai.genesisbrands.platform.print;

/**
 * A print partner refused or failed a call. The message is admin-facing (clients never see a
 * partner). {@code retryable} marks failures a later attempt may fix (rate limits, timeouts,
 * 5xx); a permanent failure (unsupported SKU, rejected address, bad webhook signature) is not.
 */
public class PrintPartnerException extends RuntimeException {

    private final boolean retryable;

    public PrintPartnerException(String message, boolean retryable) {
        super(message);
        this.retryable = retryable;
    }

    public PrintPartnerException(String message, boolean retryable, Throwable cause) {
        super(message, cause);
        this.retryable = retryable;
    }

    public static PrintPartnerException permanent(String message) {
        return new PrintPartnerException(message, false);
    }

    public static PrintPartnerException retryable(String message) {
        return new PrintPartnerException(message, true);
    }

    public boolean retryable() {
        return retryable;
    }
}
