package io.github.om781.ordersaga.inventory.catalog;

import java.util.List;

import io.github.om781.ordersaga.inventory.catalog.ProductDtos.ProductResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The catalogue, for signed-in customers and admins (see SecurityConfig). */
@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping
    public List<ProductResponse> list() {
        return productService.activeProducts().stream().map(ProductResponse::from).toList();
    }
}
