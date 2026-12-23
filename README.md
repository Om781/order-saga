# order-saga

Order and inventory microservices that keep their data consistent without a distributed transaction: a **choreographed saga on Apache Kafka**, published through a **transactional outbox** and handled by **idempotent consumers**. Everything is secured with **Keycloak**. The browser signs in through a gateway acting as a backend-for-frontend (authorisation code + PKCE), and services call each other with client-credentials tokens.

Spring Boot 4.2 · Java 25 · PostgreSQL · Apache Kafka · Keycloak 26 · Testcontainers · Docker Compose

> **Status: in progress.** Milestones 1 to 3 of 5 are done: both services, the Keycloak realm, the client-credentials call, and the saga itself on Kafka with a transactional outbox and idempotent consumers. The gateway and UI come next. See [Roadmap](#roadmap).

## Architecture (target)

```mermaid
flowchart LR
    B[Browser] -- session cookie --> G[gateway<br/>BFF + UI :8090]
    G <-- auth code + PKCE --> K[Keycloak :8080<br/>realm: shop]
    G -- Bearer token --> O[order-service :8091]
    G -- Bearer token --> I[inventory-service :8092]
    O -- client credentials<br/>GET /internal/products --> I
    O -- OrderPlaced --> KF[(Kafka)]
    KF -- OrderPlaced --> I
    I -- StockReserved / StockRejected --> KF
    KF -- StockReserved / StockRejected --> O
    O --- DB1[(orders DB)]
    I --- DB2[(inventory DB)]
```

## Run it locally (milestone 3)

You need Docker and JDK 25.

```bash
docker compose up -d postgres keycloak kafka             # Keycloak imports the "shop" realm on start
./mvnw -q package -DskipTests
java -jar inventory-service/target/inventory-service.jar  # terminal 1
java -jar order-service/target/order-service.jar          # terminal 2
```

Sign alice in and place an order. Until the gateway arrives in milestone 4, `scripts/user-token.sh` does the sign-in from the command line, with the same authorisation code + PKCE flow:

```bash
TOKEN=$(scripts/user-token.sh alice)
order() { curl -s -X POST localhost:8091/api/orders -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" -d "$1"; echo; }

# 201 PENDING: priced by inventory-service, then decided by the saga
order '{"lines": [{"sku": "KEYBOARD-MX", "quantity": 2}, {"sku": "MOUSE-WL", "quantity": 1}]}'
# A moment later, CONFIRMED
curl -s -H "Authorization: Bearer $TOKEN" localhost:8091/api/orders; echo

# Only 3 monitors are in stock: PENDING, then REJECTED with "Not enough stock for MONITOR-27"
order '{"lines": [{"sku": "MONITOR-27", "quantity": 5}]}'
```

**Kafka down, orders still accepted:**

```bash
docker compose stop kafka
order '{"lines": [{"sku": "HUB-USBC", "quantity": 1}]}'      # 201 PENDING, at once
docker compose exec postgres psql -U postgres -d orders -c \
  "select event_type, attempts, published_at from outbox_events where published_at is null"   # waiting in the outbox
docker compose start kafka                                  # the backlog drains; the order becomes CONFIRMED
```

Also worth trying:
- An unknown SKU gives **422** and names it.
- Stop inventory-service and order again: **503** with `Retry-After`, answered at once instead of hanging.
- `scripts/user-token.sh bob` (an admin): **403** on `/api/orders`, **200** on `/api/admin/orders`.
- `docker compose --profile tools up -d kafka-ui`, then http://localhost:8088 to see the topics, messages and consumer groups.

| Port | Service |
|---|---|
| 5433 | PostgreSQL (one database and login per service) |
| 8080 | Keycloak (admin console: `admin` / `admin`) |
| 8088 | kafka-ui (optional, `tools` profile) |
| 8091 | order-service |
| 8092 | inventory-service |
| 9092 | Kafka |

Demo users: `alice` / `alice` (customer) and `bob` / `bob` (admin). All secrets in this repo are dev-only.

## Tests

```bash
./mvnw verify   # unit tests, then integration tests against real PostgreSQL, Kafka and Keycloak in Docker (Testcontainers)
```

## Design decisions

Short records of the main choices and what they cost: [docs/adr](docs/adr).

- ADR 1: [A choreographed saga instead of a distributed transaction](docs/adr/0001-choreographed-saga.md)
- ADR 3: [A transactional outbox with a polling relay](docs/adr/0003-transactional-outbox.md)
- ADR 4: [Idempotent consumers with a processed-messages table](docs/adr/0004-idempotent-consumers.md)
- ADR 5: [JSON events, the type in a header, versioned topics](docs/adr/0005-event-format.md)
- ADR 2, on the gateway, comes with milestone 4.

The event contracts between the services are in [contracts](contracts).

## Roadmap

- [x] **M1** Foundation: Maven multi-module build, Keycloak realm, inventory-service as a resource server, CI
- [x] **M2** order-service, and its client-credentials call to inventory-service
- [x] **M3** Transactional outbox, Kafka, idempotent consumers: the saga itself
- [ ] **M4** Gateway as BFF (auth code + PKCE, token relay), UI, full stack in Docker Compose
- [ ] **M5** Documentation, architecture decision records, polish

How each milestone works, step by step: [docs/walkthrough](docs/walkthrough).

## License

[MIT](LICENSE)
