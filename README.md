# order-saga

[![CI](https://github.com/Om781/order-saga/actions/workflows/ci.yml/badge.svg)](https://github.com/Om781/order-saga/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
![Java 25](https://img.shields.io/badge/Java-25-orange)
![Spring Boot 4.2](https://img.shields.io/badge/Spring%20Boot-4.2-6db33f)

An order service and an inventory service that keep their data consistent without a distributed transaction:
- **The saga:** when a customer orders, the two services agree over Apache Kafka in a **choreographed saga**.
- **Reliable events:** every event goes out through a **transactional outbox**, and **idempotent consumers** make redelivered messages harmless.
- **Keycloak** secures it all. The browser signs in through a gateway acting as a **backend for frontend** (authorisation code + PKCE, with no tokens in the browser). The services call each other with **client-credentials** tokens.

Spring Boot 4.2 · Java 25 · PostgreSQL · Apache Kafka · Keycloak 26 · Spring Cloud Gateway · Testcontainers · Docker Compose · GitHub Actions

![The shop page: alice's order goes from PENDING to CONFIRMED, a second one is REJECTED for lack of stock, and bob, an admin, restocks](docs/images/demo.gif)

<sub>Recorded from the running stack. alice signs in on Keycloak's page, and the saga confirms her first order and rejects her second for lack of stock. bob, an admin, has to type his password again after her logout, then restocks.</sub>

## What it shows

- **No lost or phantom events.** An order and its `OrderPlaced` event are saved in one database transaction, and a relay publishes the event afterwards. Orders are still accepted while Kafka is down, and the backlog drains once it's back.
- **Safe redelivery.** Kafka delivers at least once. Each consumer records the message id in the same transaction as its change, so a duplicate changes nothing.
- **Events stay in order.** Events are keyed by order id, and the relay never publishes an order's event ahead of an earlier one that failed.
- **Stock that never goes negative,** even under concurrent orders:
  - one conditional `UPDATE` per line
  - all or nothing per order
  - products always locked in the same order, so two orders can't deadlock
- **Failures handled on purpose:**
  - Retries with back-off, then a dead-letter topic. Unreadable messages go straight there.
  - If inventory-service is down, placing an order gets a fast 503 instead of a hung request.
- **OAuth2 done properly:**
  - authorisation code with PKCE for people
  - client credentials between services
  - audience checks, so a token for one service is useless at another
  - roles from Keycloak
  - logout that ends the Keycloak session too
- **Tests against the real thing.** 110 tests. 47 of them run PostgreSQL, Kafka or Keycloak in Docker with Testcontainers, and CI also starts the whole stack and drives it through the gateway.

## Architecture

```mermaid
flowchart LR
    B[Browser] -- session cookie --> G["gateway :8090<br/>BFF + web page"]
    G <-- "auth code + PKCE" --> K["Keycloak :8080<br/>realm: shop"]
    G -- Bearer token --> O[order-service :8091]
    G -- Bearer token --> I[inventory-service :8092]
    O -- "client credentials<br/>GET /internal/products" --> I
    O <-- events --> KF[(Kafka)]
    KF <-- events --> I
    O --- DB1[(orders DB)]
    I --- DB2[(inventory DB)]
```

- **Events:** order-service publishes `OrderPlaced` on `order.events.v1`. inventory-service answers `StockReserved` or `StockRejected` on `inventory.events.v1`.
- **Databases:** each service owns its own. There's one PostgreSQL server, with a separate database and login per service.
- **Shared code:** the `platform` module holds the plumbing (outbox, deduplication, Kafka error handling, Keycloak role mapping) and no domain code.

### The saga

```mermaid
sequenceDiagram
    autonumber
    actor C as alice (through the gateway)
    participant O as order-service
    participant K as Kafka
    participant I as inventory-service

    C->>O: POST /api/orders
    O->>I: GET /internal/products (client credentials): prices, known products
    O->>O: one transaction: order PENDING + OrderPlaced in the outbox
    O-->>C: 201 PENDING
    O->>K: outbox relay publishes OrderPlaced (key = order id)
    K->>I: OrderPlaced
    I->>I: one transaction: message id recorded, every line reserved or none,<br/>StockReserved or StockRejected in the outbox
    I->>K: outbox relay publishes the answer
    K->>O: StockReserved / StockRejected
    O->>O: one transaction: message id recorded, order CONFIRMED / REJECTED
    C->>O: GET /api/orders/{id} (the page polls)
    O-->>C: CONFIRMED, or REJECTED with the reason
```

- **Local transactions only:** steps 3, 7 and 10 are each one transaction inside one service. None spans services.
- **Kafka down** at step 5 or 8: the event waits in the outbox until Kafka is back.
- **Delivered twice:** the recorded message id makes the second delivery a no-op.

### Signing in

```mermaid
sequenceDiagram
    participant B as Browser
    participant G as gateway
    participant K as Keycloak
    participant S as order-service

    B->>G: Sign in
    G-->>B: redirect to Keycloak (state, PKCE challenge)
    B->>K: username and password
    K-->>B: redirect back with a one-time code
    B->>G: the code
    G->>K: code + client secret + PKCE verifier
    K-->>G: access, refresh and ID tokens, kept in the server-side session
    G-->>B: SHOP_SESSION cookie (HttpOnly, SameSite=Lax)
    B->>G: POST /api/orders (cookie + X-XSRF-TOKEN header)
    G->>S: the same request with "Authorization: Bearer", without the cookies
```

- **No token in the page,** so an XSS bug can't steal one.
- **Refresh:** the gateway renews the access token before it expires.
- **CSRF:** every change needs the CSRF header.
- **Logout** also ends the Keycloak session.

## Run it

You need Docker. The stack uses about 3 GB of memory, so give Docker at least 4 GB.

```bash
docker compose up -d --build --wait     # builds the three services and starts everything; a few minutes the first time
```

Open **http://localhost:8090** and sign in as `alice` / `alice`:
1. **Order a keyboard.** It shows PENDING, then CONFIRMED a moment later, once inventory-service has answered over Kafka.
2. **Order more monitors than the 3 in stock.** It's REJECTED, with the reason.
3. **Sign out, then sign in as `bob` / `bob`,** an admin. Keycloak asks for the password again, because signing out ended its session too. bob can add stock and see everyone's orders.

`scripts/smoke-test.sh` runs the same checks from the command line, through the gateway with nothing but a session cookie. CI runs it against the full stack on every push.

### Break things

**Kafka down, orders still accepted:**

```bash
docker compose stop kafka            # now place an order on the page: it's accepted and stays PENDING
docker compose exec postgres psql -U postgres -d orders -c \
  "select event_type, attempts, published_at from outbox_events where published_at is null"   # waiting in the outbox
docker compose start kafka           # the backlog drains; the page shows CONFIRMED within seconds
```

**Inventory down:** after `docker compose stop inventory-service`, placing an order gets **503** with `Retry-After` within the 2-second connect timeout, instead of hanging.

**Look inside Kafka:** `docker compose --profile tools up -d kafka-ui` starts kafka-ui. At http://localhost:8088 it shows the topics, the messages with their headers, and the consumer groups.

### Call the services directly

`scripts/user-token.sh` signs a user in from the command line, with the same authorisation code + PKCE flow, and prints the access token:

```bash
TOKEN=$(scripts/user-token.sh alice)
curl -s -X POST localhost:8091/api/orders -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"lines": [{"sku": "KEYBOARD-MX", "quantity": 2}]}'                                # 201 PENDING
curl -s -H "Authorization: Bearer $TOKEN" "localhost:8092/internal/products?sku=KEYBOARD-MX"   # 403: people can't call the internal API
```

An unknown SKU gives **422** and names it.

### Develop

Start only the infrastructure with `docker compose up -d postgres keycloak kafka`. Then run the three services from your IDE, or with `java -jar <module>/target/<module>.jar` (JDK 25). The ports are the same.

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

## Where to look

| What | Where |
|---|---|
| Saving an event in the business transaction | [`OutboxWriter`](platform/src/main/java/io/github/om781/ordersaga/platform/messaging/OutboxWriter.java), used by [`OrderService`](order-service/src/main/java/io/github/om781/ordersaga/order/ordering/OrderService.java) |
| Publishing it: one relay at a time, order kept per key, at least once | [`OutboxRelay`](platform/src/main/java/io/github/om781/ordersaga/platform/messaging/OutboxRelay.java) |
| Ignoring duplicates | [`ProcessedMessageStore`](platform/src/main/java/io/github/om781/ordersaga/platform/messaging/ProcessedMessageStore.java) |
| Retries and the dead-letter topic | [`MessagingConfiguration`](platform/src/main/java/io/github/om781/ordersaga/platform/messaging/MessagingConfiguration.java) |
| Reserving stock: all or nothing, no deadlocks | [`OrderPlacedHandler`](inventory-service/src/main/java/io/github/om781/ordersaga/inventory/reservation/OrderPlacedHandler.java), [`ProductRepository`](inventory-service/src/main/java/io/github/om781/ordersaga/inventory/catalog/ProductRepository.java) |
| Confirming or rejecting the order | [`StockReplyHandler`](order-service/src/main/java/io/github/om781/ordersaga/order/saga/StockReplyHandler.java), [`Order`](order-service/src/main/java/io/github/om781/ordersaga/order/ordering/Order.java) |
| Service-to-service call: client credentials, timeouts, 422/503 | [`InventoryClientConfig`](order-service/src/main/java/io/github/om781/ordersaga/order/inventory/InventoryClientConfig.java), [`InventoryClient`](order-service/src/main/java/io/github/om781/ordersaga/order/inventory/InventoryClient.java) |
| Resource server: issuer, audience, roles | [`SecurityConfig`](inventory-service/src/main/java/io/github/om781/ordersaga/inventory/config/SecurityConfig.java), [`KeycloakRealmRoleConverter`](platform/src/main/java/io/github/om781/ordersaga/platform/security/KeycloakRealmRoleConverter.java) |
| Gateway: sign-in with PKCE, token storage and refresh | [`KeycloakClientConfig`](gateway/src/main/java/io/github/om781/ordersaga/gateway/config/KeycloakClientConfig.java) |
| Gateway: CSRF, Content-Security-Policy, logout | [`SecurityConfig`](gateway/src/main/java/io/github/om781/ordersaga/gateway/config/SecurityConfig.java) |
| Gateway: token relay, cookies stripped | [`RoutesConfig`](gateway/src/main/java/io/github/om781/ordersaga/gateway/routes/RoutesConfig.java) |
| Keycloak: clients, roles, audiences, PKCE required | [`realm-shop.json`](infra/keycloak/realm-shop.json) |
| The events between the services | [`contracts/`](contracts) |

## Tests

```bash
./mvnw verify   # unit tests, then integration tests against real PostgreSQL, Kafka and Keycloak in Docker (Testcontainers)
```

**Unit:** the order's state changes and totals ([`OrderTest`](order-service/src/test/java/io/github/om781/ordersaga/order/ordering/OrderTest.java)), and Keycloak roles becoming authorities.

**Web slices, with mocked JWTs:** the endpoints' roles, validation and error responses.

**Integration, with Testcontainers:**
- [`StockReservationIT`](inventory-service/src/test/java/io/github/om781/ordersaga/inventory/catalog/StockReservationIT.java): 20 buyers compete for 5 units, and exactly 5 succeed. An admin's product edit can't undo a reservation committed while the edit was open.
- [`OutboxRelayIT`](platform/src/test/java/io/github/om781/ordersaga/platform/messaging/OutboxRelayIT.java): events wait while Kafka is unreachable. A failed event holds back its order's later events, but no others.
- [`OrderPlacedHandlerIT`](inventory-service/src/test/java/io/github/om781/ordersaga/inventory/reservation/OrderPlacedHandlerIT.java): a redelivered order takes its stock only once, and competing orders neither oversell nor deadlock.

**Security, against a real Keycloak:**
- [`KeycloakAuthIT`](order-service/src/test/java/io/github/om781/ordersaga/order/KeycloakAuthIT.java):
  - Keycloak refuses a sign-in without PKCE.
  - A stolen code is useless without the verifier.
  - order-service rejects a token meant for inventory-service.
- [`TokenRelayIT`](gateway/src/test/java/io/github/om781/ordersaga/gateway/TokenRelayIT.java):
  - The service gets the user's token and never the browser's cookies.
  - Tokens are refreshed before they expire.
  - Logout ends the Keycloak session.

**Contract:** both services check their events against the shared [`contracts/`](contracts) examples, both the events they send and the ones they read.

**End to end:** [`scripts/smoke-test.sh`](scripts/smoke-test.sh) runs against the whole stack in Docker Compose, in CI.

Some of the key tests were checked by breaking the code on purpose and watching exactly that test fail. The [walkthroughs](docs/walkthrough) say which.

## Design decisions

Short records of the main choices and what they cost:

- ADR 1: [A choreographed saga instead of a distributed transaction](docs/adr/0001-choreographed-saga.md)
- ADR 2: [The gateway as a backend for frontend: no tokens in the browser](docs/adr/0002-gateway-as-bff.md)
- ADR 3: [A transactional outbox with a polling relay](docs/adr/0003-transactional-outbox.md)
- ADR 4: [Idempotent consumers with a processed-messages table](docs/adr/0004-idempotent-consumers.md)
- ADR 5: [JSON events, the type in a header, versioned topics](docs/adr/0005-event-format.md)

It was built in five milestones, each with a walkthrough of how it works: [docs/walkthrough](docs/walkthrough).

## What production would add

This is a demo, with these deliberate gaps:
- **Sessions:** the gateway keeps them in memory, so a restart signs everyone out and it can't run as two instances. Spring Session with Redis or JDBC would fix both.
- **HTTPS:** everything is plain HTTP. Behind TLS, the session cookie would also be `Secure`.
- **Logout:** there's no back-channel logout, so a session ended in Keycloak's admin console stays valid at the gateway until it expires.
- **Stuck orders:** nothing times out or cancels an order whose answer never arrives. A scheduled check could reject orders left PENDING too long.
- **Outbox scale:** one relay at a time keeps each order's events in order, and is plenty at this scale. For much higher volume, change data capture (Debezium) would read the outbox from PostgreSQL's log instead.
- **Event schemas:** plain JSON with contract tests suits two services. With more teams, Avro or Protobuf and a schema registry would enforce compatibility.
- **Observability:** there are health endpoints but no metrics or tracing. Next would be Micrometer metrics (outbox lag, dead letters) and OpenTelemetry traces carried through the Kafka headers.
- **Errors:** the gateway answers 500 instead of 502 or 503 when a service is down.
- **Secrets:** the dev-only secrets live in the repo; production would use a secret manager.

## Troubleshooting

<details>
<summary><code>docker compose up --wait</code> fails, or a service stays unhealthy</summary>

Check `docker compose ps`, then `docker compose logs <service>`. Common causes:
- **A port is already taken.** Stop whatever uses it (see the ports table), or change the left-hand port in `compose.yaml`.
- **Docker is short of memory.** The stack needs about 3 GB.
- **The first build is still downloading dependencies.** Run the command again; later builds are cached.
</details>

<details>
<summary>An order stays PENDING</summary>

The saga needs Kafka:
1. Check it's running with `docker compose ps kafka`.
2. Query the outbox (see "Break things" above). Unpublished events with a growing `attempts` count mean the relay can't reach Kafka.
3. Once Kafka is back, they go out within seconds.
</details>

<details>
<summary>Changes to <code>infra/keycloak/realm-shop.json</code> don't show up</summary>

Keycloak imports the realm only when it doesn't exist yet. Recreate the container with `docker compose up -d --force-recreate keycloak`. Keycloak keeps its data inside the container, so this starts from the file again.
</details>

<details>
<summary>Sign-in fails with "Invalid parameter: redirect_uri"</summary>

The realm only accepts the gateway at `http://localhost:8090`. If you run it on another host or port, add that address to `redirectUris` and `post.logout.redirect.uris` for `shop-bff` in the realm file.
</details>

<details>
<summary>Tests fail with "Could not find a valid Docker environment"</summary>

The integration tests start containers with Testcontainers, so Docker must be running. `./mvnw test` runs only the unit and web-slice tests, which don't need Docker.
</details>

<details>
<summary>Windows</summary>

- **Shell:** run the scripts in Git Bash or WSL.
- **`\r` errors:** the repo's `.gitattributes` keeps shell scripts and `mvnw` with LF line endings. If you see these errors, re-clone instead of copying the files.
- **Paths in Git Bash:** prefix `docker compose exec` commands that contain paths with `MSYS_NO_PATHCONV=1`, so Git Bash doesn't rewrite the paths.
</details>

## License

[MIT](LICENSE)
