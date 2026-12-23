package io.github.om781.ordersaga.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import io.github.om781.ordersaga.inventory.reservation.InventoryEvents.StockRejected;
import io.github.om781.ordersaga.inventory.reservation.InventoryEvents.StockReserved;
import io.github.om781.ordersaga.inventory.reservation.OrderEvents.OrderPlaced;
import io.github.om781.ordersaga.platform.messaging.EventJson;
import org.junit.jupiter.api.Test;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.json.JsonTest;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

/**
 * inventory-service's side of the event contracts in {@code contracts/}, with the application's own JSON mapper: it
 * reads {@code OrderPlaced} as the contract says, and writes its answers exactly as the contract says.
 */
@JsonTest
class EventContractTest {

    private static final UUID ORDER_ID = UUID.fromString("019b4a1e-7c00-7d3a-9a43-6f1e2b8c4d55");

    @Autowired
    JsonMapper mapper;

    @Test
    void readsOrderPlacedAsTheContractSays() throws IOException {
        OrderPlaced event = mapper.readValue(contract("order.events.v1/OrderPlaced.json"), OrderPlaced.class);

        assertThat(event).isEqualTo(new OrderPlaced(ORDER_ID,
                List.of(new OrderPlaced.Line("KEYBOARD-MX", 2), new OrderPlaced.Line("MOUSE-WL", 1)),
                Instant.parse("2026-12-23T10:15:30Z")));
    }

    @Test
    void stillReadsAnOrderWithFieldsAddedLater() throws IOException {
        String extended = contract("order.events.v1/OrderPlaced.json")
                .replaceFirst("\\{", "{\"channel\": \"web\",")
                .replace("\"quantity\": 1", "\"quantity\": 1, \"giftWrap\": true");

        assertThat(mapper.readValue(extended, OrderPlaced.class).lines()).hasSize(2);
    }

    @Test
    void writesStockReservedExactlyAsTheContractSays() throws Exception {
        StockReserved event = new StockReserved(ORDER_ID, Instant.parse("2026-12-23T10:15:31Z"));

        JSONAssert.assertEquals(contract("inventory.events.v1/StockReserved.json"), new EventJson(mapper).write(event), JSONCompareMode.STRICT);
    }

    @Test
    void writesStockRejectedExactlyAsTheContractSays() throws Exception {
        StockRejected event = new StockRejected(ORDER_ID, "Not enough stock for MONITOR-27", List.of("MONITOR-27"),
                Instant.parse("2026-12-23T10:15:31Z"));

        JSONAssert.assertEquals(contract("inventory.events.v1/StockRejected.json"), new EventJson(mapper).write(event), JSONCompareMode.STRICT);
    }

    private static String contract(String path) throws IOException {
        return new ClassPathResource("contracts/" + path).getContentAsString(StandardCharsets.UTF_8);
    }
}
