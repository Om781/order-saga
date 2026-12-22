package io.github.om781.ordersaga.inventory.catalog;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

public class DuplicateProductException extends ErrorResponseException {

    public DuplicateProductException(String sku) {
        super(HttpStatus.CONFLICT, ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "A product with SKU " + sku + " already exists"), null);
    }
}
