# 3. Publish events through a transactional outbox with a polling relay

- **Status:** accepted
- **Date:** 2026-12-23

## Context

Each step of the saga changes the database and then has to tell Kafka. These are two separate systems:

- Commit, then send: a crash or a Kafka outage between the two loses the event, and the saga stops.
- Send, then commit: if the commit fails, the event announces a change that never happened.

## Decision

Write the event to an `outbox_events` table, **in the same database transaction** as the change. A relay publishes the table to Kafka afterwards.

- **Writer:** `OutboxWriter.append` refuses to run outside a transaction.
- **Relay:** `OutboxRelay` runs every 500 ms in each service:
  - It reads up to 100 unpublished events in id order.
  - It sends each one with its order id as the key and `message-id` and `event-type` headers.
  - It waits for Kafka's acknowledgement, then sets `published_at`.
- **One relay at a time:** a PostgreSQL advisory lock (`pg_try_advisory_xact_lock`) lets only one instance relay. Another instance skips the run.
- **Ordering:** events of one order go out strictly one after another. If one fails, the later events with its key wait, so they can't overtake it.
- **Kafka down:** the producer gives up after 2 to 5 seconds (`max.block.ms`, `delivery.timeout.ms`). The attempt is counted, and the events wait for the next run.
- **Purge:** an hourly job deletes published events older than 7 days.

## Consequences

- An event is published if, and only if, its change committed. Orders are accepted while Kafka is down, and the backlog drains when it returns.
- Delivery is **at least once**. A crash after Kafka's acknowledgement but before the commit sends the event again, with the same message id. Consumers must be idempotent ([ADR 4](0004-idempotent-consumers.md)).
- An event normally reaches Kafka within about half a second.
- A single relay limits throughput to one instance's sending speed: hundreds of events a second here, which is plenty. If more were needed, the outbox could be split by key hash, with one relay per slice.
- The relay polls the table all the time; the partial index on unpublished rows keeps each poll cheap.

## Alternatives considered

- **Change data capture (Debezium) on the outbox table:** no polling and lower latency, but it means running Kafka Connect and Debezium and configuring logical replication. Worth it at scale, but too much for this project.
- **Kafka transactions:** they make writes to Kafka atomic with each other, not with a PostgreSQL commit.
- **`SKIP LOCKED` with several relays at once:** more throughput, but two relays could each take one event of the same order and publish them out of order.
- **Spring's `@TransactionalEventListener(AFTER_COMMIT)` sending to Kafka:** runs after the commit, so a crash or Kafka outage at that moment still loses the event.
