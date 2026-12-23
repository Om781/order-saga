# 5. Event format: JSON, the type in a header, one versioned topic per producer

- **Status:** accepted
- **Date:** 2026-12-23

## Context

Two services built and deployed separately have to agree on what their events look like. They must also be able to change those events later without upgrading both at once.

## Decision

- **Topics:** one per producing service's stream of events, with the version in the name: `order.events.v1` and `inventory.events.v1`. Each has 3 partitions. The broker doesn't create topics on first use; each service declares the topics it uses, and the main topics are declared by both, so the start order doesn't matter.
- **Key:** the order id. All events of one order go to the same partition, so they are read in order.
- **Value:** JSON, written with Spring Boot's Jackson mapper.
- **Headers:**
  - `event-type`, for example `OrderPlaced`. Consumers choose their payload type from it, so no Java class names travel between services.
  - `message-id`, for deduplication ([ADR 4](0004-idempotent-consumers.md)).
- **No shared library:** each service has its own Java records for the events, both its own and the other service's.
- **Contracts:** example payloads in `contracts/`. Each service's `EventContractTest` checks that it writes exactly those and can read them.
- **Tolerant readers:** consumers ignore fields and event types they don't know.

## Consequences

- **Safe changes:** adding an optional field or a new event type. Older consumers keep working.
- **Breaking changes:** renaming or removing a field, or changing its meaning. These need a new event type, or a `v2` topic that runs alongside `v1` until every consumer has moved.
- **No registry:** JSON without a schema registry is easy to read on the topic (kafka-ui shows it as is), but nothing on the broker enforces the shape. The contract tests are the check, and they run in each service's build.
- **Small events:** they carry only what the consumer needs. `OrderPlaced` has the order id, SKUs and quantities, but no prices and no customer id.

## Alternatives considered

- **Avro or Protobuf with a schema registry:** compatibility is enforced on the broker and messages are smaller, but it means one more service to run and code generation in both builds. It's the better choice with many teams and many consumers.
- **One topic per event type:** consumers would have to subscribe to several topics, and the events of one order could no longer be kept in order across them.
- **A shared events library:** every change to it would mean upgrading both services in lockstep, which is the coupling separate services are meant to avoid.
