package io.github.om781.ordersaga.inventory.catalog;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** A stock adjustment that would take available stock below zero. */
public class StockConflictException extends ErrorResponseException {

    public StockConflictException(String sku, int delta) {
        super(HttpStatus.CONFLICT, ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "Adjusting " + sku + " by " + delta + " would make available stock negative"), null);
    }
}
