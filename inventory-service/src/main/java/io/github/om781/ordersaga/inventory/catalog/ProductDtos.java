package io.github.om781.ordersaga.inventory.catalog;

import java.math.BigDecimal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** Request and response bodies for the product endpoints. */
public final class ProductDtos {

    private ProductDtos() {
    }

    /** What customers and admins see in the catalogue. */
    public record ProductResponse(String sku, String name, BigDecimal price, int available, boolean active) {

        static ProductResponse from(Product product) {
            return new ProductResponse(product.getSku(), product.getName(), product.getPrice(), product.getAvailable(),
                    product.isActive());
        }
    }

    /**
     * What order-service needs to price an order. Stock levels are left out on purpose: order-service doesn't need
     * them, and stock is only decided when the reservation happens.
     */
    public record InternalProductResponse(String sku, String name, BigDecimal price, boolean active) {

        static InternalProductResponse from(Product product) {
            return new InternalProductResponse(product.getSku(), product.getName(), product.getPrice(), product.isActive());
        }
    }

    public record CreateProductRequest(
            @NotBlank @Pattern(regexp = "[A-Z0-9][A-Z0-9-]{1,63}", message = "must be upper-case letters, digits and dashes") String sku,
            @NotBlank @Size(max = 200) String name,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal price,
            @PositiveOrZero int initialStock) {
    }

    public record UpdateProductRequest(
            @NotBlank @Size(max = 200) String name,
            @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal price,
            @NotNull Boolean active) {
    }

    public record StockAdjustmentRequest(@NotNull Integer delta) {
    }
}
