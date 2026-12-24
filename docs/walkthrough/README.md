# Walkthroughs

How the project works, one milestone at a time, in the order it was built. Each one explains the flow, the key classes and the tests, and ends with the questions it prepares you for.

1. [M1: Foundation and inventory-service](M1.md): the Keycloak realm, a resource server that checks issuer, audience and roles, and stock that can't be oversold.
2. [M2: order-service and the service-to-service call](M2.md): client credentials, timeouts and 503s, the Order aggregate, and sign-in tests against a real Keycloak.
3. [M3: The saga, on Kafka](M3.md): the transactional outbox, idempotent consumers, all-or-nothing reservation, and dead-letter topics.
4. [M4: The gateway, the page, and the whole stack in Docker](M4.md): the backend for frontend, PKCE, token relay, CSRF, logout, and CI against the full stack.
5. [M5: Documentation and polish](M5.md): the README, the demo, Dependabot, and version 1.0.0.

The decisions behind the design, with what each one costs, are in [../adr](../adr).
