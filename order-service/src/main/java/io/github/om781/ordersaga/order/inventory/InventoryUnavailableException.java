package io.github.om781.ordersaga.order.inventory;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * inventory-service couldn't be asked: it's down, too slow, answered with an error, or order-service couldn't get a
 * token for it. The customer did nothing wrong, so this is a 503 with a hint to retry, not a 4xx.
 */
public class InventoryUnavailableException extends ErrorResponseException {

    public InventoryUnavailableException(Throwable cause) {
        super(HttpStatus.SERVICE_UNAVAILABLE, ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                "Products can't be checked right now. Please try again in a few seconds."), cause);
        getHeaders().set(HttpHeaders.RETRY_AFTER, "5");
    }
}
