package io.github.om781.ordersaga.inventory.catalog;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class ProductService {

    private final ProductRepository products;

    public ProductService(ProductRepository products) {
        this.products = products;
    }

    public List<Product> activeProducts() {
        return products.findAllByActiveTrueOrderBySku();
    }

    public List<Product> productsBySku(Collection<String> skus) {
        return products.findAllBySkuInOrderBySku(skus);
    }

    @Transactional
    public Product create(String sku, String name, BigDecimal price, int initialStock) {
        if (products.existsById(sku)) {
            throw new DuplicateProductException(sku);
        }
        try {
            return products.saveAndFlush(Product.create(sku, name, price, initialStock));
        } catch (DataIntegrityViolationException e) {
            // Another request created the same SKU between our check and our INSERT; the primary key caught it.
            throw new DuplicateProductException(sku);
        }
    }

    @Transactional
    public Product update(String sku, String name, BigDecimal price, boolean active) {
        Product product = products.findById(sku).orElseThrow(() -> new ProductNotFoundException(sku));
        product.update(name, price, active);
        return product;
    }

    @Transactional
    public Product adjustStock(String sku, int delta) {
        if (products.adjustStock(sku, delta) == 0) {
            if (!products.existsById(sku)) {
                throw new ProductNotFoundException(sku);
            }
            throw new StockConflictException(sku, delta);
        }
        return products.findById(sku).orElseThrow(() -> new ProductNotFoundException(sku));
    }
}
