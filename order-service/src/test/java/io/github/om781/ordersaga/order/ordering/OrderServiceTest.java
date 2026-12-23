package io.github.om781.ordersaga.order.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import io.github.om781.ordersaga.order.inventory.CatalogItem;
import io.github.om781.ordersaga.order.inventory.InventoryClient;
import io.github.om781.ordersaga.order.inventory.InventoryUnavailableException;
import io.github.om781.ordersaga.order.ordering.OrderService.RequestedLine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.AdditionalAnswers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    private static final CatalogItem KEYBOARD = new CatalogItem("KEYBOARD-MX", "Mechanical keyboard", new BigDecimal("89.00"), true);
    private static final CatalogItem MOUSE = new CatalogItem("MOUSE-WL", "Wireless mouse", new BigDecimal("29.50"), true);
    private static final CatalogItem RETIRED_MOUSE = new CatalogItem("MOUSE-WL", "Wireless mouse", new BigDecimal("29.50"), false);

    @Mock
    OrderRepository orders;

    @Mock
    InventoryClient inventory;

    @InjectMocks
    OrderService orderService;

    @Test
    void pricesTheOrderFromInventoryInASingleCall() {
        given(inventory.findProducts(anyCollection())).willReturn(List.of(KEYBOARD, MOUSE));
        given(orders.save(any(Order.class))).will(AdditionalAnswers.returnsFirstArg());

        Order order = orderService.place("customer-1", List.of(new RequestedLine("KEYBOARD-MX", 2), new RequestedLine("MOUSE-WL", 1)));

        assertThat(order.getCustomerId()).isEqualTo("customer-1");
        assertThat(order.getTotal()).isEqualByComparingTo("207.50");
        assertThat(order.getLines()).extracting(OrderLine::getProductName).containsExactly("Mechanical keyboard", "Wireless mouse");
        then(inventory).should().findProducts(Set.of("KEYBOARD-MX", "MOUSE-WL"));
    }

    @Test
    void refusesUnknownAndRetiredProductsWithoutSaving() {
        given(inventory.findProducts(anyCollection())).willReturn(List.of(KEYBOARD, RETIRED_MOUSE));

        assertThatThrownBy(() -> orderService.place("customer-1", List.of(
                new RequestedLine("NO-SUCH-SKU", 1), new RequestedLine("KEYBOARD-MX", 1), new RequestedLine("MOUSE-WL", 1))))
                .isInstanceOfSatisfying(UnknownProductException.class, e -> {
                    assertThat(e.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                    assertThat(e.getBody().getProperties()).containsEntry("skus", List.of("NO-SUCH-SKU", "MOUSE-WL"));
                });
        then(orders).should(never()).save(any());
    }

    @Test
    void refusesTheSameSkuOnTwoLinesBeforeAskingInventory() {
        assertThatThrownBy(() -> orderService.place("customer-1", List.of(
                new RequestedLine("KEYBOARD-MX", 1), new RequestedLine("KEYBOARD-MX", 2))))
                .isInstanceOf(InvalidOrderException.class);
        verifyNoInteractions(inventory, orders);
    }

    @Test
    void anInventoryOutageFailsTheOrderWithoutSaving() {
        given(inventory.findProducts(anyCollection())).willThrow(new InventoryUnavailableException(new RuntimeException("down")));

        assertThatThrownBy(() -> orderService.place("customer-1", List.of(new RequestedLine("KEYBOARD-MX", 1))))
                .isInstanceOf(InventoryUnavailableException.class);
        then(orders).should(never()).save(any());
    }

    @Test
    void anotherCustomersOrderIsNotFound() {
        UUID id = UUID.randomUUID();
        given(orders.findWithLinesByIdAndCustomerId(id, "customer-2")).willReturn(Optional.empty());

        assertThatThrownBy(() -> orderService.orderOf("customer-2", id)).isInstanceOf(OrderNotFoundException.class);
    }
}
