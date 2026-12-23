package io.github.om781.ordersaga.order.ordering;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** 400 for an order that passes field validation but still makes no sense, such as the same SKU on two lines. */
public class InvalidOrderException extends ErrorResponseException {

    public InvalidOrderException(String detail) {
        super(HttpStatus.BAD_REQUEST, ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail), null);
    }
}
