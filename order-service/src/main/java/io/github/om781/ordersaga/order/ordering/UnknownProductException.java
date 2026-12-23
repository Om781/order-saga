package io.github.om781.ordersaga.order.ordering;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * 422: the request is well-formed, but some of its products don't exist or are no longer sold. The SKUs are listed
 * in a {@code skus} field, so a client can point at the exact lines.
 */
public class UnknownProductException extends ErrorResponseException {

    public UnknownProductException(List<String> skus) {
        super(HttpStatus.UNPROCESSABLE_CONTENT, problem(skus), null);
    }

    private static ProblemDetail problem(List<String> skus) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT,
                "These products don't exist or are no longer sold: " + String.join(", ", skus));
        problem.setProperty("skus", skus);
        return problem;
    }
}
