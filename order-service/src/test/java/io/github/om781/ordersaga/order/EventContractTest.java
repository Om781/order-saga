package io.github.om781.ordersaga.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.order.ordering.OrderEvents.OrderPlaced;
import io.github.om781.ordersaga.order.saga.InventoryEvents.StockRejected;
import io.github.om781.ordersaga.order.saga.InventoryEvents.StockReserved;
import io.github.om781.ordersaga.platform.messaging.EventJson;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/**
 * order-service's side of the event contracts in {@code contracts/}, with the application's own JSON mapper: it
 * writes {@code OrderPlaced} exactly as the contract says, and reads inventory's answers as the contract says.
 */
@JsonTest
class EventContractTest {

    private static final UUID ORDER_ID = UUID.fromString("019b4a1e-7c00-7d3a-9a43-6f1e2b8c4d55");

    @Autowired
    JsonMapper mapper;

    @Test
    void writesOrderPlacedExactlyAsTheContractSays() throws Exception {
        OrderPlaced event = new OrderPlaced(ORDER_ID,
                List.of(new OrderPlaced.Line("KEYBOARD-MX", 2), new OrderPlaced.Line("MOUSE-WL", 1)),
                Instant.parse("2026-12-23T10:15:30Z"));

        // STRICT: no field missing, renamed or extra.
        JSONAssert.assertEquals(contract("order.events.v1/OrderPlaced.json"), new EventJson(mapper).write(event), JSONCompareMode.STRICT);
    }

    @Test
    void readsStockReservedAsTheContractSays() throws IOException {
        StockReserved event = mapper.readValue(contract("inventory.events.v1/StockReserved.json"), StockReserved.class);

        assertThat(event).isEqualTo(new StockReserved(ORDER_ID, Instant.parse("2026-12-23T10:15:31Z")));
    }

    @Test
    void readsStockRejectedAsTheContractSays() throws IOException {
        StockRejected event = mapper.readValue(contract("inventory.events.v1/StockRejected.json"), StockRejected.class);

        assertThat(event).isEqualTo(new StockRejected(ORDER_ID, "Not enough stock for MONITOR-27", List.of("MONITOR-27"),
                Instant.parse("2026-12-23T10:15:31Z")));
    }

    @Test
    void stillReadsAnAnswerWithAFieldAddedLater() throws IOException {
        String extended = contract("inventory.events.v1/StockRejected.json").replaceFirst("\\{", "{\"warehouse\": \"north\",");

        assertThat(mapper.readValue(extended, StockRejected.class).orderId()).isEqualTo(ORDER_ID);
    }

    private static String contract(String path) throws IOException {
        return new ClassPathResource("contracts/" + path).getContentAsString(StandardCharsets.UTF_8);
    }
}
