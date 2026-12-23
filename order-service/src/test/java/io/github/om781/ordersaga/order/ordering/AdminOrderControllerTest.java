package io.github.om781.ordersaga.order.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.util.List;

import io.github.om781.ordersaga.order.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(AdminOrderController.class)
@Import(SecurityConfig.class)
class AdminOrderControllerTest {

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    OrderService orderService;

    @Test
    void customersCannotSeeEveryonesOrders() {
        assertThat(mvc.get().uri("/api/admin/orders").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"))))
                .hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void adminsSeeOrdersFromAllCustomers() {
        given(orderService.recentOrders()).willReturn(List.of(
                OrderControllerTest.savedOrder("customer-1"), OrderControllerTest.savedOrder("customer-2")));

        assertThat(mvc.get().uri("/api/admin/orders").with(jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .hasStatusOk()
                .bodyJson().extractingPath("$[*].customerId").asArray().containsExactly("customer-1", "customer-2");
    }
}
