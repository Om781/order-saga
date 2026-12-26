# 2. Sign the browser in through the gateway, as a backend for frontend

- **Status:** accepted
- **Date:** 2026-12-23

## Context

The web page needs the user's access token to call the services, which only accept bearer tokens. A browser app can get one itself, as a public OAuth2 client (authorisation code + PKCE in JavaScript), but then the tokens live in the browser:
- Any script running on the page can read them, so a single XSS bug or a compromised npm package leaks a working token.
- The refresh token, which lasts much longer, is exposed the same way.
- The current guidance (the IETF's *OAuth 2.0 for Browser-Based Applications*) recommends a backend for frontend for exactly this reason.

## Decision

The gateway is a **backend for frontend** (BFF) and a **confidential** OAuth2 client of Keycloak (`shop-bff`, with a client secret).

**Signing in.** The gateway runs the authorisation code flow with **PKCE (S256)**.
- The verifier stays in the gateway's session; it never reaches the browser.
- Spring Security turns PKCE on by default for the authorisation code flow. The registration still sets `requireProofKey(true)`, to make it visible, and the realm refuses sign-ins without PKCE.

**Tokens.** The access token, refresh token and ID token stay in the **HTTP session** (`HttpSessionOAuth2AuthorizedClientRepository`).
- The browser gets only the `SHOP_SESSION` cookie, which is `HttpOnly` (scripts can't read it) and `SameSite=Lax`.
- Spring Boot's default store keeps tokens in memory, keyed by user name, and never removes them. Keeping them in the session removes them on logout and never shares them between two sessions of one user.

**API calls.** The page calls `/api/**` on the gateway, from the same origin, so no CORS is needed. Each route:
- adds `Authorization: Bearer <access token>` (TokenRelay), refreshing the token first if it's about to expire
- strips the browser's `Cookie` header, so the session id never reaches a service

`/internal/**` has no route.

**CSRF.** A cookie is sent automatically, so CSRF protection is needed again.
- The `XSRF-TOKEN` cookie must be echoed in an `X-XSRF-TOKEN` header, or in a `_csrf` field for the logout form.
- Another site can make the browser send cookies, but it can't read them, so it can't copy the token.

**Logout.** `POST /logout` ends the gateway session and then sends the browser to Keycloak's end-session endpoint with `id_token_hint`, so Keycloak's own session ends too. Without that, "Sign in" would let the user straight back in without a password.

**Content-Security-Policy.**
- Scripts, styles and API calls only from the gateway itself.
- No framing.
- Forms may only post to the gateway, or go on to Keycloak.

**Docker addresses.** Keycloak has two addresses in Docker: `localhost:8080` for the browser and `keycloak:8080` for containers. The client registration is built in Java:
- the authorisation and logout endpoints use the public address
- the token and key endpoints use the internal address
- the expected issuer is the public address
- nothing is discovered at startup

## Consequences

- **No tokens in the browser:** an XSS bug can still act as the user while the page is open, but it can't steal a token to use elsewhere or later.
- **Services stay simple:** they only ever see bearer tokens, and they enforce their own role rules. The gateway checks only that the user is signed in.
- **The gateway is now stateful:** sessions live in its memory, so a restart signs everyone out. Running several gateway instances would need shared sessions (Spring Session with Redis or JDBC) or sticky sessions.
- **One more hop:** every API call goes through the gateway.
- **Local cookie quirk:** on localhost, cookies are shared between ports, so the gateway receives Keycloak's cookies and the other way round. That's harmless, and it's one more reason the routes strip cookies. In production the two would have their own domains.

## Alternatives considered

- **Tokens in the browser (a public client with PKCE in JavaScript):** simpler, with no session on the server, but it exposes tokens to every script on the page.
- **A token-mediating backend** (the backend gets the tokens and hands the access token to the page): avoids exposing the refresh token, but the access token is still readable by scripts.
- **The services validating the session themselves:** couples every service to the browser session. They're designed to accept bearer tokens from any client.
