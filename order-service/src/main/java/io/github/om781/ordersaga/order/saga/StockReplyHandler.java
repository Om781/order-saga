package io.github.om781.ordersaga.order.saga;

import java.util.UUID;
import java.util.function.Consumer;

import io.github.om781.ordersaga.order.ordering.Order;
import io.github.om781.ordersaga.order.ordering.OrderRepository;
import io.github.om781.ordersaga.order.ordering.OrderStatus;
import io.github.om781.ordersaga.order.saga.InventoryEvents.StockRejected;
import io.github.om781.ordersaga.order.saga.InventoryEvents.StockReserved;
import io.github.om781.ordersaga.platform.messaging.ProcessedMessageStore;
import io.github.om781.ordersaga.platform.messaging.UnprocessableMessageException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The last step of the saga: inventory's answer decides the order.
 *
 * <p>Each answer is applied in one transaction: the dedupe mark, the status change, and the {@code @Version} check
 * on the order commit together or not at all. A redelivered answer finds its message id already marked and changes
 * nothing.
 */
@Component
public class StockReplyHandler {

    private static final Logger log = LoggerFactory.getLogger(StockReplyHandler.class);

    private final OrderRepository orders;
    private final ProcessedMessageStore processed;

    public StockReplyHandler(OrderRepository orders, ProcessedMessageStore processed) {
        this.orders = orders;
        this.processed = processed;
    }

    @Transactional
    public void stockReserved(UUID messageId, StockReserved event) {
        decide(messageId, event.orderId(), Order::confirm);
    }

    @Transactional
    public void stockRejected(UUID messageId, StockRejected event) {
        decide(messageId, event.orderId(), order -> order.reject(event.reason()));
    }

    private void decide(UUID messageId, UUID orderId, Consumer<Order> decision) {
        if (!processed.markProcessed(messageId)) {
            log.debug("Skipping message {}: already processed", messageId);
            return;
        }
        // OrderPlaced is only published after the order commits, so an answer for an unknown order can't be early: it's wrong.
        Order order = orders.findById(orderId)
                .orElseThrow(() -> new UnprocessableMessageException("Message " + messageId + " is about order " + orderId + ", which doesn't exist"));
        // A redelivery was caught above, so a second answer for one order is a different event that contradicts the first.
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new UnprocessableMessageException("Message " + messageId + " would change order " + orderId
                    + ", which is already " + order.getStatus());
        }
        decision.accept(order);
        log.info("Order {} is now {}", orderId, order.getStatus());
    }
}
