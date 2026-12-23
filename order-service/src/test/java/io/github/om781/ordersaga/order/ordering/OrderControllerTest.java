package io.github.om781.ordersaga.order.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.order.config.SecurityConfig;
import io.github.om781.ordersaga.order.inventory.InventoryUnavailableException;
import io.github.om781.ordersaga.order.ordering.OrderService.RequestedLine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

@WebMvcTest(OrderController.class)
@Import(SecurityConfig.class)
class OrderControllerTest {

    /** Carries a price, which must be ignored: the request has no field for it. */
    private static final String ONE_KEYBOARD = """
            {"lines": [{"sku": "KEYBOARD-MX", "quantity": 2, "price": 0.01}]}
            """;

    @Autowired
    MockMvcTester mvc;

    @MockitoBean
    OrderService orderService;

    @Test
    void placesAnOrderForTheCustomerInTheToken() {
        Order order = savedOrder("customer-1");
        given(orderService.place(eq("customer-1"), anyList())).willReturn(order);

        assertThat(post(ONE_KEYBOARD, customer("customer-1")))
                .hasStatus(HttpStatus.CREATED)
                .hasHeader("Location", "/api/orders/" + order.getId())
                .bodyJson()
                .hasPathSatisfying("$.total", total -> assertThat(total).asNumber().isEqualTo(178.0))
                .extractingPath("$.status").isEqualTo("PENDING");
        then(orderService).should().place("customer-1", List.of(new RequestedLine("KEYBOARD-MX", 2)));
    }

    @Test
    void onlyCustomersPlaceOrders() {
        assertThat(post(ONE_KEYBOARD, jwt().authorities(new SimpleGrantedAuthority("ROLE_ADMIN"))))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.post().uri("/api/orders").contentType(MediaType.APPLICATION_JSON).content(ONE_KEYBOARD))
                .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void rejectsEmptyOrdersAndSillyQuantities() {
        assertThat(post("{\"lines\": []}", customer("customer-1"))).hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post("{\"lines\": [{\"sku\": \"KEYBOARD-MX\", \"quantity\": 0}]}", customer("customer-1")))
                .hasStatus(HttpStatus.BAD_REQUEST);
        assertThat(post("{\"lines\": [{\"sku\": \"KEYBOARD-MX\", \"quantity\": 1000}]}", customer("customer-1")))
                .hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void unknownProductsAre422AndNamed() {
        given(orderService.place(anyString(), anyList())).willThrow(new UnknownProductException(List.of("NO-SUCH-SKU")));

        assertThat(post(ONE_KEYBOARD, customer("customer-1")))
                .hasStatus(HttpStatus.UNPROCESSABLE_CONTENT)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)
                .bodyJson().extractingPath("$.skus[0]").isEqualTo("NO-SUCH-SKU");
    }

    @Test
    void anInventoryOutageIs503WithRetryAfter() {
        given(orderService.place(anyString(), anyList())).willThrow(new InventoryUnavailableException(new RuntimeException("down")));

        assertThat(post(ONE_KEYBOARD, customer("customer-1")))
                .hasStatus(HttpStatus.SERVICE_UNAVAILABLE)
                .hasHeader("Retry-After", "5");
    }

    @Test
    void listsAndOpensOnlyTheCallersOwnOrders() {
        Order order = savedOrder("customer-1");
        given(orderService.ordersOf("customer-1")).willReturn(List.of(order));
        UUID someoneElses = UUID.randomUUID();
        given(orderService.orderOf("customer-1", someoneElses)).willThrow(new OrderNotFoundException(someoneElses));

        assertThat(mvc.get().uri("/api/orders").with(customer("customer-1")))
                .hasStatusOk()
                .bodyJson().extractingPath("$[0].id").isEqualTo(order.getId().toString());
        assertThat(mvc.get().uri("/api/orders/" + someoneElses).with(customer("customer-1")))
                .hasStatus(HttpStatus.NOT_FOUND);
    }

    private MockMvcTester.MockMvcRequestBuilder post(String body, JwtRequestPostProcessor token) {
        return mvc.post().uri("/api/orders").contentType(MediaType.APPLICATION_JSON).content(body).with(token);
    }

    private static JwtRequestPostProcessor customer(String subject) {
        return jwt().jwt(token -> token.subject(subject)).authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }

    static Order savedOrder(String customerId) {
        Order order = Order.place(customerId, List.of(new OrderLine("KEYBOARD-MX", "Mechanical keyboard", new BigDecimal("89.00"), 2)));
        ReflectionTestUtils.setField(order, "id", UUID.randomUUID());
        return order;
    }
}
