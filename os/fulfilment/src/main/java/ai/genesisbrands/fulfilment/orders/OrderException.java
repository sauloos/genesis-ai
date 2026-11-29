package ai.genesisbrands.fulfilment.orders;

/** A refused order operation. The message is written for the person on screen and carries no partner detail. */
public class OrderException extends RuntimeException {

    private final int status;

    public OrderException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }

    public static OrderException notFound(String message) {
        return new OrderException(404, message);
    }

    public static OrderException conflict(String message) {
        return new OrderException(409, message);
    }

    public static OrderException invalid(String message) {
        return new OrderException(400, message);
    }
}
