package io.github.om781.ordersaga.inventory.catalog;

import java.util.List;

import io.github.om781.ordersaga.inventory.catalog.ProductDtos.InternalProductResponse;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service lookup used by order-service to price an order: {@code GET /internal/products?sku=A&sku=B}.
 *
 * <p>Only callers with the {@code inventory-reader} role get in, which in practice means order-service's own
 * client-credentials token. The gateway never routes {@code /internal/**}, so browsers can't reach it.
 * Unknown SKUs are simply missing from the response.
 */
@RestController
@RequestMapping("/internal/products")
public class InternalProductController {

    private final ProductService productService;

    public InternalProductController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping
    public List<InternalProductResponse> lookup(@RequestParam("sku") @NotEmpty @Size(max = 100) List<String> skus) {
        return productService.productsBySku(skus).stream().map(InternalProductResponse::from).toList();
    }
}
