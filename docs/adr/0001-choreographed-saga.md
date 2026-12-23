# 1. Keep orders and stock consistent with a choreographed saga

- **Status:** accepted
- **Date:** 2026-12-23

## Context

An order is only good if its stock is reserved. Orders live in order-service's database and stock in inventory-service's, and neither service may touch the other's database. A single ACID transaction across both isn't possible.

## Decision

Use a **saga**: a chain of local transactions, each one committed in one service and announced with an event that triggers the next step.

1. order-service saves the order as PENDING and publishes `OrderPlaced`.
2. inventory-service reserves the stock, all or nothing, and publishes `StockReserved` or `StockRejected`.
3. order-service marks the order CONFIRMED or REJECTED.

The saga is **choreographed**. Each service reacts to the other's events, and no central orchestrator tells them what to do.

A rejection needs no compensating step. inventory-service takes either all of an order's stock or none of it, inside one local transaction, so nothing is left to undo.

## Consequences

- Each service stays available on its own. An order is accepted even while inventory-service or Kafka is down, and it is decided once they're back.
- Consistency is **eventual**. For a moment an order is PENDING, and clients have to show that state (or poll for the outcome).
- The flow is spread across two services. With more steps, choreography gets hard to follow, and an orchestrator (a state machine in one place) becomes the better choice. With two participants and one decision, an orchestrator would only add a component.
- Cancellation (releasing reserved stock) and timeouts for orders stuck in PENDING would be the compensating steps. They are stretch goals.

## Alternatives considered

- **Two-phase commit (XA) across both databases:** couples the services' availability, holds locks while waiting for the slowest participant, and Kafka doesn't take part in XA transactions.
- **A synchronous call from order-service to reserve the stock:** simple, but every order would fail while inventory-service is down. The reservation and the order also couldn't be committed together: a timeout after inventory reserved would leave stock taken for an order that was never saved.
- **An orchestrated saga:** better for longer flows. See above.
