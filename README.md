# order-saga

Order and inventory microservices that keep their data consistent without a distributed transaction: a **choreographed saga on Apache Kafka**, published through a **transactional outbox** and handled by **idempotent consumers**. Everything is secured with **Keycloak**. The browser signs in through a gateway acting as a backend-for-frontend (authorisation code + PKCE), and services call each other with client-credentials tokens.

Spring Boot 4.2 · Java 25 · PostgreSQL · Apache Kafka · Keycloak 26 · Testcontainers · Docker Compose

> **Status: in progress.** Milestones 1 and 2 of 5 are done: inventory-service, order-service and its client-credentials call to inventory, the Keycloak realm and CI. Orders stay PENDING until the saga arrives in milestone 3. See [Roadmap](#roadmap).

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

## Run it locally (milestone 2)

You need Docker and JDK 25.

```bash
docker compose up -d postgres keycloak                   # Keycloak imports the "shop" realm on start
./mvnw -q package -DskipTests
java -jar inventory-service/target/inventory-service.jar  # terminal 1
java -jar order-service/target/order-service.jar          # terminal 2
```

Sign alice in and place an order. Until the gateway arrives in milestone 4, `scripts/user-token.sh` does the sign-in from the command line, with the same authorisation code + PKCE flow:

```bash
TOKEN=$(scripts/user-token.sh alice)

# 201: priced by inventory-service, which order-service calls with its own client-credentials token
curl -i -X POST localhost:8091/api/orders -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"lines": [{"sku": "KEYBOARD-MX", "quantity": 2}, {"sku": "MOUSE-WL", "quantity": 1}]}'

curl -H "Authorization: Bearer $TOKEN" localhost:8091/api/orders                               # 200: alice's orders
curl -H "Authorization: Bearer $TOKEN" "localhost:8092/internal/products?sku=KEYBOARD-MX"       # 403: people can't call the internal API
```

Also worth trying:
- An unknown SKU gives **422** and names it.
- Stop inventory-service and order again: **503** with `Retry-After`, answered at once instead of hanging.
- `scripts/user-token.sh bob` (an admin): **403** on `/api/orders`, **200** on `/api/admin/orders`.

| Port | Service |
|---|---|
| 5433 | PostgreSQL (one database and login per service) |
| 8080 | Keycloak (admin console: `admin` / `admin`) |
| 8091 | order-service |
| 8092 | inventory-service |

Demo users: `alice` / `alice` (customer) and `bob` / `bob` (admin). All secrets in this repo are dev-only.

## Tests

```bash
./mvnw verify   # unit tests, then integration tests against real PostgreSQL and Keycloak in Docker (Testcontainers)
```

## Roadmap

- [x] **M1** Foundation: Maven multi-module build, Keycloak realm, inventory-service as a resource server, CI
- [x] **M2** order-service, and its client-credentials call to inventory-service
- [ ] **M3** Transactional outbox, Kafka, idempotent consumers: the saga itself
- [ ] **M4** Gateway as BFF (auth code + PKCE, token relay), UI, full stack in Docker Compose
- [ ] **M5** Documentation, architecture decision records, polish

How each milestone works, step by step: [docs/walkthrough](docs/walkthrough).

## License

[MIT](LICENSE)
