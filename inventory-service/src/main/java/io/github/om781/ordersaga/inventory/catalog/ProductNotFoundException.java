package io.github.om781.ordersaga.inventory.catalog;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** Rendered as a 404 problem+json response by Spring MVC's built-in ProblemDetail handling. */
public class ProductNotFoundException extends ErrorResponseException {

    public ProductNotFoundException(String sku) {
        super(HttpStatus.NOT_FOUND, ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "No product with SKU " + sku), null);
    }
}
