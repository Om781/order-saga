# order-saga

Order and inventory microservices that keep their data consistent without a distributed transaction: a **choreographed saga on Apache Kafka**, published through a **transactional outbox** and handled by **idempotent consumers**. Everything is secured with **Keycloak**. The browser signs in through a gateway acting as a backend-for-frontend (authorisation code + PKCE), and services call each other with client-credentials tokens.

Spring Boot 4.2 · Java 25 · PostgreSQL · Apache Kafka · Keycloak 26 · Testcontainers · Docker Compose

> **Status: in progress.** Milestones 1 to 4 of 5 are done: both services, the saga on Kafka with a transactional outbox and idempotent consumers, the gateway with its web page, and the whole stack in one `docker compose up`. Documentation polish comes last. See [Roadmap](#roadmap).

## Architecture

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

## Run it

You need Docker.

```bash
docker compose up -d --build --wait     # builds the three services and starts everything; a few minutes the first time
```

Open **http://localhost:8090** and sign in as `alice` / `alice`:
- Order a keyboard: it shows PENDING, then CONFIRMED a moment later, when inventory-service has answered over Kafka.
- Order more monitors than the 3 in stock: REJECTED, with the reason.
- Sign out, sign in as `bob` / `bob` (an admin): add stock and see everyone's orders. Keycloak asks for the password again, because signing out ended its session too.

`scripts/smoke-test.sh` runs the same checks from the command line, through the gateway with nothing but a session cookie. CI runs it against the full stack on every push.

**Kafka down, orders still accepted:**

```bash
docker compose stop kafka            # now place an order on the page: it's accepted and stays PENDING
docker compose exec postgres psql -U postgres -d orders -c \
  "select event_type, attempts, published_at from outbox_events where published_at is null"   # waiting in the outbox
docker compose start kafka           # the backlog drains; the page shows CONFIRMED within seconds
```

**Calling the services directly,** without the gateway: `scripts/user-token.sh` signs a user in from the command line, with the same authorisation code + PKCE flow, and prints the access token.

```bash
TOKEN=$(scripts/user-token.sh alice)
curl -s -X POST localhost:8091/api/orders -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"lines": [{"sku": "KEYBOARD-MX", "quantity": 2}]}'                                # 201 PENDING
curl -s -H "Authorization: Bearer $TOKEN" "localhost:8092/internal/products?sku=KEYBOARD-MX"   # 403: people can't call the internal API
```

Also worth trying:
- An unknown SKU gives **422** and names it.
- `docker compose stop inventory-service`, then order: **503** with `Retry-After`, within the 2-second connect timeout instead of hanging.
- `docker compose --profile tools up -d kafka-ui`, then http://localhost:8088 to see the topics, messages and consumer groups.

**Developing:** start only the infrastructure with `docker compose up -d postgres keycloak kafka`, then run the three services from your IDE or with `java -jar <module>/target/<module>.jar` (JDK 25). The ports are the same.

| Port | Service |
|---|---|
| 5433 | PostgreSQL (one database and login per service) |
| 8080 | Keycloak (admin console: `admin` / `admin`) |
| 8088 | kafka-ui (optional, `tools` profile) |
| 8090 | gateway: the web page and the API, for browsers |
| 8091 | order-service |
| 8092 | inventory-service |
| 9092 | Kafka |

Demo users: `alice` / `alice` (customer) and `bob` / `bob` (admin). All secrets in this repo are dev-only.

## Tests

```bash
./mvnw verify   # unit tests, then integration tests against real PostgreSQL, Kafka and Keycloak in Docker (Testcontainers)
```

The gateway's tests include a full browserless sign-in against a real Keycloak (`TokenRelayIT`). `scripts/smoke-test.sh` checks the running stack end to end.

## Design decisions

Short records of the main choices and what they cost: [docs/adr](docs/adr).

- ADR 1: [A choreographed saga instead of a distributed transaction](docs/adr/0001-choreographed-saga.md)
- ADR 2: [The gateway as a backend for frontend: no tokens in the browser](docs/adr/0002-gateway-as-bff.md)
- ADR 3: [A transactional outbox with a polling relay](docs/adr/0003-transactional-outbox.md)
- ADR 4: [Idempotent consumers with a processed-messages table](docs/adr/0004-idempotent-consumers.md)
- ADR 5: [JSON events, the type in a header, versioned topics](docs/adr/0005-event-format.md)

The event contracts between the services are in [contracts](contracts).

## Roadmap

- [x] **M1** Foundation: Maven multi-module build, Keycloak realm, inventory-service as a resource server, CI
- [x] **M2** order-service, and its client-credentials call to inventory-service
- [x] **M3** Transactional outbox, Kafka, idempotent consumers: the saga itself
- [x] **M4** Gateway as BFF (auth code + PKCE, token relay), UI, full stack in Docker Compose
- [ ] **M5** Documentation, architecture decision records, polish

How each milestone works, step by step: [docs/walkthrough](docs/walkthrough).

## License

[MIT](LICENSE)
