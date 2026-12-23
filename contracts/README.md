# Event contracts

What travels on Kafka between the services: one folder per topic, one example payload per event type.

| Topic | Producer | Consumer | Events |
|---|---|---|---|
| `order.events.v1` | order-service | inventory-service | `OrderPlaced` |
| `inventory.events.v1` | inventory-service | order-service | `StockReserved`, `StockRejected` |

Every record has:
- **Key:** the order id, so all events of one order go to the same partition and are read in order.
- **`message-id` header:** a UUID, unique per event and the same on every redelivery. Consumers use it to drop duplicates.
- **`event-type` header:** the file name here, such as `OrderPlaced`. Consumers choose their payload type from it.
- **Value:** the JSON payload.

The services share no code. Each one has its own Java types for these events, so `EventContractTest` in each service checks its types against these files:
- The producer writes exactly this JSON. No field is missing, renamed or extra.
- The consumer reads this JSON, and still reads it with a field added that it doesn't know.

## Changing a contract

- **Safe:** adding an optional field, or adding an event type. Consumers ignore fields and event types they don't know, so older consumers keep working.
- **Breaking:** renaming or removing a field, or changing its type or meaning. Publish a new event type, or move to a new topic version (`order.events.v2`) and run both until every consumer has moved.

The failed messages of each consumed topic go to `<topic>.dlt`, for example `order.events.v1.dlt`.
