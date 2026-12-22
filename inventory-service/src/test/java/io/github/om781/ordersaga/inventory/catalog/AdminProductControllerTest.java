package io.github.om781.ordersaga.inventory.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;

import io.github.om781.ordersaga.inventory.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(AdminProductController.class)
@Import(SecurityConfig.class)
class AdminProductControllerTest {

    private static final String NEW_PRODUCT = """
            {"sku": "DESK-LAMP", "name": "Desk lamp", "price": 24.90, "initialStock": 10}
            """;

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    ProductService productService;

    @Test
    void customersCannotManageProducts() {
        assertThat(post("/api/admin/products", NEW_PRODUCT, role("CUSTOMER"))).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void adminCreatesAProduct() {
        given(productService.create(anyString(), anyString(), any(), anyInt()))
                .willReturn(Product.create("DESK-LAMP", "Desk lamp", new BigDecimal("24.90"), 10));

        assertThat(post("/api/admin/products", NEW_PRODUCT, role("ADMIN")))
                .hasStatus(HttpStatus.CREATED)
                .hasHeader("Location", "/api/admin/products/DESK-LAMP")
                .bodyJson().extractingPath("$.available").isEqualTo(10);
    }

    @Test
    void rejectsAnInvalidProduct() {
        String invalid = """
                {"sku": "lower case", "name": "", "price": -1, "initialStock": -5}
                """;

        assertThat(post("/api/admin/products", invalid, role("ADMIN"))).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void reportsADuplicateSkuAsConflict() {
        given(productService.create(anyString(), anyString(), any(), anyInt()))
                .willThrow(new DuplicateProductException("DESK-LAMP"));

        assertThat(post("/api/admin/products", NEW_PRODUCT, role("ADMIN")))
                .hasStatus(HttpStatus.CONFLICT)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void reportsANegativeStockAdjustmentAsConflict() {
        given(productService.adjustStock("MONITOR-27", -10)).willThrow(new StockConflictException("MONITOR-27", -10));

        assertThat(post("/api/admin/products/MONITOR-27/stock-adjustments", "{\"delta\": -10}", role("ADMIN")))
                .hasStatus(HttpStatus.CONFLICT);
    }

    private MockMvcTester.MockMvcRequestBuilder post(String uri, String body, JwtRequestPostProcessor token) {
        return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(body).with(token);
    }

    private static JwtRequestPostProcessor role(String role) {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
    }
}
