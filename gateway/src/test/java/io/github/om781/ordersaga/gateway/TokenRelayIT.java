package io.github.om781.ordersaga.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * The BFF end to end, with a real Keycloak and the gateway on a real port: sign in as a browser would, call the API
 * through the gateway, and check what reached the service behind it. The service is a tiny HTTP server that records
 * each request.
 *
 * <p>Keycloak only redirects to addresses its client lists, so the test picks the gateway's port first and adds that
 * address to its copy of the realm.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@Testcontainers
class TokenRelayIT {

    static final int PORT = freePort();
    static final String GATEWAY = "http://localhost:" + PORT;

    /** Same image and realm as compose.yaml (keep the version in step with .env). */
    @Container
    static final GenericContainer<?> keycloak = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.4")
            .withCommand("start-dev", "--import-realm")
            .withEnv("KC_HEALTH_ENABLED", "true")
            .withCopyToContainer(Transferable.of(realmForThisTest()), "/opt/keycloak/data/import/realm-shop.json")
            .withExposedPorts(8080, 9000)
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000).withStartupTimeout(Duration.ofMinutes(3)));

    static final FakeService service = FakeService.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> PORT);
        registry.add("KEYCLOAK_PUBLIC_URL", TokenRelayIT::keycloakUrl);
        registry.add("KEYCLOAK_INTERNAL_URL", TokenRelayIT::keycloakUrl);
        registry.add("ORDER_SERVICE_URL", service::url);
        registry.add("INVENTORY_SERVICE_URL", service::url);
    }

    @AfterAll
    static void stopService() {
        service.stop();
    }

    @Test
    void theSessionCookieIsHiddenFromScriptsAndOtherSites() {
        HttpResponse<String> response = new Browser().get(GATEWAY + "/oauth2/authorization/keycloak");

        assertThat(response.headers().allValues(HttpHeaders.SET_COOKIE))
                .anySatisfy(cookie -> assertThat(cookie).startsWith("SHOP_SESSION=").contains("HttpOnly", "SameSite=Lax"));
    }

    @Test
    void theServiceGetsTheUsersTokenAndNeverTheBrowsersCookies() throws ParseException {
        Browser browser = new Browser();
        browser.signIn(GATEWAY, "alice", "alice");

        HttpResponse<String> response = browser.get(GATEWAY + "/api/orders");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("[]");
        Headers received = service.lastRequest();
        assertThat(received.getFirst("Cookie")).as("session and CSRF cookies").isNull();
        assertThat(received.getFirst("Authorization")).startsWith("Bearer ");
        JWTClaimsSet token = claims(received);
        assertThat(token.getStringClaim("preferred_username")).isEqualTo("alice");
        assertThat(token.getAudience()).contains("order-service", "inventory-service");
    }

    @Test
    void anExpiringTokenIsRefreshedBeforeItIsRelayed() throws ParseException {
        // Tokens in this test's realm last 30 seconds, less than the 60-second margin the gateway keeps, so every
        // relay counts as "about to expire" and refreshes first. Without the refresh, both calls would carry the
        // token from the sign-in.
        Browser browser = new Browser();
        browser.signIn(GATEWAY, "alice", "alice");

        browser.get(GATEWAY + "/api/products");
        Headers first = service.lastRequest();
        browser.get(GATEWAY + "/api/products");
        Headers second = service.lastRequest();

        assertThat(second.getFirst("Authorization")).isNotEqualTo(first.getFirst("Authorization"));
        assertThat(claims(second).getSubject()).isEqualTo(claims(first).getSubject());
    }

    @Test
    void signingOutEndsTheKeycloakSessionToo() {
        Browser browser = new Browser();
        browser.signIn(GATEWAY, "alice", "alice");
        // While Keycloak's session lasts, signing in again needs no password: Keycloak sends the code straight back.
        HttpResponse<String> silently = browser.get(Browser.location(browser.get(GATEWAY + "/oauth2/authorization/keycloak")));
        assertThat(Browser.location(silently)).startsWith(GATEWAY + "/login/oauth2/code/keycloak?");

        HttpResponse<String> toKeycloak = browser.post(GATEWAY + "/logout", Map.of("_csrf", browser.cookie("XSRF-TOKEN")));
        assertThat(Browser.location(toKeycloak)).startsWith(keycloakUrl() + "/realms/shop/protocol/openid-connect/logout?");
        HttpResponse<String> backHome = browser.get(Browser.location(toKeycloak));
        assertThat(Browser.location(backHome)).isEqualTo(GATEWAY + "/");

        assertThat(browser.get(GATEWAY + "/api/orders").statusCode()).as("gateway session gone").isEqualTo(401);
        HttpResponse<String> signInAgain = browser.get(Browser.location(browser.get(GATEWAY + "/oauth2/authorization/keycloak")));
        assertThat(Browser.loginFormAction(signInAgain)).as("Keycloak asks for the password again").isNotBlank();
    }

    private static JWTClaimsSet claims(Headers request) throws ParseException {
        return JWTParser.parse(request.getFirst("Authorization").substring("Bearer ".length())).getJWTClaimsSet();
    }

    private static String keycloakUrl() {
        return "http://" + keycloak.getHost() + ":" + keycloak.getMappedPort(8080);
    }

    /** The shared realm, with this test's gateway address allowed, and 30-second tokens for the refresh test. */
    private static String realmForThisTest() {
        try {
            String realm = new ClassPathResource("keycloak/realm-shop.json").getContentAsString(StandardCharsets.UTF_8);
            return realm.replace("http://localhost:8090", GATEWAY).replace("\"accessTokenLifespan\": 300", "\"accessTokenLifespan\": 30");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Stands in for order-service and inventory-service: answers {@code []} and remembers the request headers. */
    static final class FakeService {

        private final HttpServer server;
        private final AtomicReference<Headers> lastRequest = new AtomicReference<>();

        private FakeService(HttpServer server) {
            this.server = server;
        }

        static FakeService start() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
                FakeService service = new FakeService(server);
                server.createContext("/api", exchange -> {
                    service.lastRequest.set(exchange.getRequestHeaders());
                    byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream out = exchange.getResponseBody()) {
                        out.write(body);
                    }
                });
                server.start();
                return service;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        String url() {
            return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        }

        Headers lastRequest() {
            return lastRequest.get();
        }

        void stop() {
            server.stop(0);
        }
    }
}
