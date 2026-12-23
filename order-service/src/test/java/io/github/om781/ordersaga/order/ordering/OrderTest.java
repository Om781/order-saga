package io.github.om781.ordersaga.order.ordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

class OrderTest {

    private static final OrderLine TWO_KEYBOARDS = new OrderLine("KEYBOARD-MX", "Mechanical keyboard", new BigDecimal("89.00"), 2);
    private static final OrderLine ONE_MOUSE = new OrderLine("MOUSE-WL", "Wireless mouse", new BigDecimal("29.50"), 1);

    @Test
    void aNewOrderIsPendingAndTotalsItsLines() {
        Order order = Order.place("customer-1", List.of(TWO_KEYBOARDS, ONE_MOUSE));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING);
        assertThat(order.getTotal()).isEqualByComparingTo("207.50");
        assertThat(order.getLines()).extracting(OrderLine::getSku).containsExactly("KEYBOARD-MX", "MOUSE-WL");
    }

    @Test
    void needsAtLeastOneLineWithAPositiveQuantity() {
        assertThatIllegalArgumentException().isThrownBy(() -> Order.place("customer-1", List.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> new OrderLine("MOUSE-WL", "Wireless mouse", BigDecimal.TEN, 0));
    }

    @Test
    void aPendingOrderCanBeConfirmed() {
        Order order = Order.place("customer-1", List.of(ONE_MOUSE));

        order.confirm();

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
    }

    @Test
    void aPendingOrderCanBeRejectedWithAReason() {
        Order order = Order.place("customer-1", List.of(ONE_MOUSE));

        order.reject("Not enough stock for MOUSE-WL");

        assertThat(order.getStatus()).isEqualTo(OrderStatus.REJECTED);
        assertThat(order.getRejectionReason()).isEqualTo("Not enough stock for MOUSE-WL");
    }

    @Test
    void aLongRejectionReasonIsShortenedToFitItsColumn() {
        Order order = Order.place("customer-1", List.of(ONE_MOUSE));

        order.reject("Not enough stock for " + "MONITOR-27, ".repeat(50));

        assertThat(order.getRejectionReason()).hasSize(200).startsWith("Not enough stock for MONITOR-27").endsWith("...");
    }

    @Test
    void aDecidedOrderNeverChangesAgain() {
        Order confirmed = Order.place("customer-1", List.of(ONE_MOUSE));
        confirmed.confirm();
        Order rejected = Order.place("customer-1", List.of(ONE_MOUSE));
        rejected.reject("Not enough stock");

        assertThatIllegalStateException().isThrownBy(() -> confirmed.reject("too late"));
        assertThatIllegalStateException().isThrownBy(confirmed::confirm);
        assertThatIllegalStateException().isThrownBy(rejected::confirm);
    }
}
