package io.github.om781.ordersaga.order.ordering;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 404, also for another customer's order. Answering 403 there would confirm that the order exists, and order ids
 * shouldn't leak, even unguessable ones.
 */
public class OrderNotFoundException extends ErrorResponseException {

    public OrderNotFoundException(UUID id) {
        super(HttpStatus.NOT_FOUND, ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "No order " + id), null);
    }
}
