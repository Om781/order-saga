# order-saga

Order and inventory microservices that keep their data consistent without a distributed transaction: a **choreographed saga on Apache Kafka**, published through a **transactional outbox** and handled by **idempotent consumers**. Everything is secured with **Keycloak**. The browser signs in through a gateway acting as a backend-for-frontend (authorisation code + PKCE), and services call each other with client-credentials tokens.

Spring Boot 4.2 · Java 25 · PostgreSQL · Apache Kafka · Keycloak 26 · Testcontainers · Docker Compose

> **Status: in progress.** Milestone 1 of 5 is done: the inventory service, the Keycloak realm and CI. See [Roadmap](#roadmap).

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

## Run it locally (milestone 1)

You need Docker and JDK 25.

```bash
docker compose up -d postgres keycloak   # Keycloak imports the "shop" realm on start
./mvnw -q package -DskipTests
java -jar inventory-service/target/inventory-service.jar
```

Then call the internal API as order-service would, with a client-credentials token:

```bash
TOKEN=$(curl -s -u order-service:dev-only-order-service-secret \
  -d grant_type=client_credentials \
  http://localhost:8080/realms/shop/protocol/openid-connect/token | jq -r .access_token)

curl -H "Authorization: Bearer $TOKEN" "http://localhost:8092/internal/products?sku=KEYBOARD-MX&sku=MONITOR-27"  # 200
curl -H "Authorization: Bearer $TOKEN" http://localhost:8092/api/products                                         # 403: machines aren't customers
curl "http://localhost:8092/internal/products?sku=KEYBOARD-MX"                                                     # 401: no token
```

| Port | Service |
|---|---|
| 5433 | PostgreSQL (one database and login per service) |
| 8080 | Keycloak (admin console: `admin` / `admin`) |
| 8092 | inventory-service |

Demo users (used from milestone 2): `alice` / `alice` (customer) and `bob` / `bob` (admin). All secrets in this repo are dev-only.

## Tests

```bash
./mvnw verify   # unit tests, then integration tests against real PostgreSQL in Docker (Testcontainers)
```

## Roadmap

- [x] **M1** Foundation: Maven multi-module build, Keycloak realm, inventory-service as a resource server, CI
- [ ] **M2** order-service, and its client-credentials call to inventory-service
- [ ] **M3** Transactional outbox, Kafka, idempotent consumers: the saga itself
- [ ] **M4** Gateway as BFF (auth code + PKCE, token relay), UI, full stack in Docker Compose
- [ ] **M5** Documentation, architecture decision records, polish

How each milestone works, step by step: [docs/walkthrough](docs/walkthrough).

## License

[MIT](LICENSE)
