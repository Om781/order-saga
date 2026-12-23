# 4. Make consumers idempotent with a processed-messages table

- **Status:** accepted
- **Date:** 2026-12-23

## Context

Messages can arrive more than once:
- The outbox relay may publish an event twice ([ADR 3](0003-transactional-outbox.md)).
- A consumer may process a message and crash before committing its offset.
- During a consumer group rebalance, two consumers can briefly handle the same message.

Processing `OrderPlaced` twice would reserve the stock twice.

## Decision

Every event has a `message-id` header, unique per event and the same on every redelivery. Each consumer handles a message in **one database transaction**:

1. `INSERT INTO processed_messages (message_id) ... ON CONFLICT DO NOTHING`. Zero rows inserted means a duplicate, so stop.
2. Apply the change: reserve the stock, or confirm or reject the order.
3. Write the reply event, if any, to the outbox.

Kafka offsets are committed after the transaction.

## Consequences

- **Effectively once:** at-least-once delivery plus this dedupe.
- **Rollback:** if the change fails, the mark rolls back with it, and the redelivered message is processed again.
- **Concurrent duplicates:** two copies processed at the same moment are safe. The second insert waits on the primary key until the first transaction ends, then counts as a duplicate.
- **Retention:** ids are kept for 14 days, longer than Kafka keeps messages (7 days by default), so any redelivery still finds its id. An hourly job deletes older ones.
- **Contradictions:** a second answer for an order that is already decided has a *different* message id, so it isn't a duplicate. order-service treats it as unprocessable and sends it to the dead-letter topic.

## Failures

- A failing message is retried in place four times, after 0.5, 1, 2 and 4 seconds, then moved to `<topic>.dlt`. Retries are blocking on purpose: retry topics would let later events of the same order overtake it.
- Messages that can't succeed skip the retries: unreadable JSON, missing headers, or an event that breaks the contract (`UnprocessableMessageException`).

## Alternatives considered

- **Naturally idempotent operations only**, for example "set status to CONFIRMED": doesn't work for "take 2 units of stock".
- **Dedupe by business key**, for example "one reservation per order id": works for this one handler, but every new handler would need its own rule. The message-id table works for all of them.
- **Kafka's exactly-once (transactions plus `read_committed`):** covers Kafka-to-Kafka processing, not the PostgreSQL writes in between.
