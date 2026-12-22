package io.github.om781.ordersaga.inventory.catalog;

import java.net.URI;

import io.github.om781.ordersaga.inventory.catalog.ProductDtos.CreateProductRequest;
import io.github.om781.ordersaga.inventory.catalog.ProductDtos.ProductResponse;
import io.github.om781.ordersaga.inventory.catalog.ProductDtos.StockAdjustmentRequest;
import io.github.om781.ordersaga.inventory.catalog.ProductDtos.UpdateProductRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Catalogue and stock management. Admin role only (see SecurityConfig). */
@RestController
@RequestMapping("/api/admin/products")
public class AdminProductController {

    private final ProductService productService;

    public AdminProductController(ProductService productService) {
        this.productService = productService;
    }

    @PostMapping
    public ResponseEntity<ProductResponse> create(@Valid @RequestBody CreateProductRequest request) {
        Product product = productService.create(request.sku(), request.name(), request.price(), request.initialStock());
        return ResponseEntity.created(URI.create("/api/admin/products/" + product.getSku()))
                .body(ProductResponse.from(product));
    }

    @PutMapping("/{sku}")
    public ProductResponse update(@PathVariable String sku, @Valid @RequestBody UpdateProductRequest request) {
        return ProductResponse.from(productService.update(sku, request.name(), request.price(), request.active()));
    }

    @PostMapping("/{sku}/stock-adjustments")
    public ProductResponse adjustStock(@PathVariable String sku, @Valid @RequestBody StockAdjustmentRequest request) {
        return ProductResponse.from(productService.adjustStock(sku, request.delta()));
    }
}
