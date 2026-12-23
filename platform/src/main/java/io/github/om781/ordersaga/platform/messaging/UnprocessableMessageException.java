package io.github.om781.ordersaga.platform.messaging;

/**
 * A message that will fail however often it is retried: unreadable JSON, a missing header, or an event that
 * contradicts what already happened. The Kafka error handler sends it straight to the dead-letter topic instead of
 * retrying it.
 */
public class UnprocessableMessageException extends RuntimeException {

    public UnprocessableMessageException(String message) {
        super(message);
    }

    public UnprocessableMessageException(String message, Throwable cause) {
        super(message, cause);
    }
}
