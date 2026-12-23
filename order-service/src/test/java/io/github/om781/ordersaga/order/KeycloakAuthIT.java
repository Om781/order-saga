package io.github.om781.ordersaga.order;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.ParseException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.JWTParser;
import com.sun.net.httpserver.HttpServer;
import io.github.om781.ordersaga.order.KeycloakLogin.Pkce;
import io.github.om781.ordersaga.order.inventory.InventoryClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

/**
 * Real Keycloak, real tokens: the shop realm from {@code infra/keycloak} running in a container, and order-service
 * validating whatever Keycloak issues. No mocked JWTs here, so this catches misconfigured clients, audiences, roles
 * and issuer URLs that slice tests can't.
 *
 * <p>inventory-service is replaced by a tiny HTTP server that answers the price lookup and records the bearer token
 * it receives, so the test can check which identity order-service used.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@Testcontainers
class KeycloakAuthIT {

    /** Same image and realm file as compose.yaml (keep the version in step with .env). */
    @Container
    static final GenericContainer<?> keycloak = new GenericContainer<>("quay.io/keycloak/keycloak:26.8.4")
            .withCommand("start-dev", "--import-realm")
            .withEnv("KC_HEALTH_ENABLED", "true")
            .withCopyFileToContainer(MountableFile.forClasspathResource("keycloak/realm-shop.json"),
                    "/opt/keycloak/data/import/realm-shop.json")
            .withExposedPorts(8080, 9000)
            .waitingFor(Wait.forHttp("/health/ready").forPort(9000).withStartupTimeout(Duration.ofMinutes(3)));

    static final FakeInventory inventory = FakeInventory.start();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        // Fill the same placeholders application.yml uses in Docker, so the real configuration is what's tested.
        registry.add("KEYCLOAK_PUBLIC_URL", KeycloakAuthIT::keycloakUrl);
        registry.add("KEYCLOAK_INTERNAL_URL", KeycloakAuthIT::keycloakUrl);
        registry.add("INVENTORY_URL", inventory::url);
    }

    @AfterAll
    static void stopInventory() {
        inventory.stop();
    }

    @Autowired
    MockMvcTester mvc;

    @Autowired
    InventoryClient inventoryClient;

    @Test
    void keycloakWontStartASignInWithoutPkce() {
        HttpResponse<String> response = new KeycloakLogin(realmUrl()).authorize(null);

        assertThat(response.statusCode()).isEqualTo(302);
        assertThat(KeycloakLogin.location(response)).contains("error=invalid_request").contains("code_challenge");
    }

    @Test
    void aStolenCodeIsUselessWithoutTheVerifier() {
        KeycloakLogin login = new KeycloakLogin(realmUrl());
        String code = login.signIn("alice", "alice", Pkce.generate());

        HttpResponse<String> response = login.redeem(code, Pkce.generate().verifier());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("invalid_grant");
    }

    @Test
    void aliceSignsInWithPkceAndPlacesAnOrderPricedByInventory() throws ParseException {
        String token = KeycloakLogin.userToken(realmUrl(), "alice", "alice");
        JWTClaimsSet alice = claims(token);
        assertThat(alice.getAudience()).contains("order-service");

        assertThat(mvc.post().uri("/api/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"lines": [{"sku": "KEYBOARD-MX", "quantity": 2}]}
                        """))
                .hasStatus(HttpStatus.CREATED)
                .bodyJson()
                .hasPathSatisfying("$.total", total -> assertThat(total).asNumber().isEqualTo(178.0))
                .extractingPath("$.customerId").isEqualTo(alice.getSubject());

        // inventory-service was called with order-service's own token, never with alice's.
        JWTClaimsSet service = claims(inventory.lastToken());
        assertThat(service.getStringClaim("azp")).isEqualTo("order-service");
        assertThat(service.getAudience()).contains("inventory-service").doesNotContain("order-service");
        assertThat(realmRoles(service)).contains("inventory-reader").doesNotContain("customer");

        assertThat(mvc.get().uri("/api/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .hasStatusOk()
                .bodyJson().extractingPath("$").asArray().hasSize(1);
    }

    @Test
    void anAdminIsNotACustomer() {
        String token = KeycloakLogin.userToken(realmUrl(), "bob", "bob");

        assertThat(mvc.get().uri("/api/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .hasStatus(HttpStatus.FORBIDDEN);
        assertThat(mvc.get().uri("/api/admin/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .hasStatusOk();
    }

    @Test
    void aTokenMeantForInventoryIsRejectedHere() throws ParseException {
        String machineToken = KeycloakLogin.clientCredentialsToken(realmUrl(), "order-service", "dev-only-order-service-secret");
        assertThat(claims(machineToken).getAudience()).doesNotContain("order-service");

        // 401, not 403: the token fails validation (wrong audience) before any role is looked at.
        assertThat(mvc.get().uri("/api/orders").header(HttpHeaders.AUTHORIZATION, "Bearer " + machineToken))
                .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void allUsersShareOrderServicesOneCachedToken() {
        String asAlice = callInventoryAs("alice");
        String asBob = callInventoryAs("bob");

        assertThat(asBob).isEqualTo(asAlice);
    }

    private String callInventoryAs(String user) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken(user, null, "ROLE_CUSTOMER"));
        try {
            inventoryClient.findProducts(List.of("KEYBOARD-MX"));
            return inventory.lastToken();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private static String keycloakUrl() {
        return "http://" + keycloak.getHost() + ":" + keycloak.getMappedPort(8080);
    }

    private static String realmUrl() {
        return keycloakUrl() + "/realms/shop";
    }

    private static JWTClaimsSet claims(String token) throws ParseException {
        return JWTParser.parse(token).getJWTClaimsSet();
    }

    @SuppressWarnings("unchecked")
    private static List<String> realmRoles(JWTClaimsSet claims) throws ParseException {
        return (List<String>) claims.getJSONObjectClaim("realm_access").get("roles");
    }

    /** Stands in for inventory-service: answers the price lookup and remembers the bearer token it was sent. */
    static final class FakeInventory {

        private static final byte[] CATALOGUE = """
                [{"sku": "KEYBOARD-MX", "name": "Mechanical keyboard", "price": 89.00, "active": true}]
                """.getBytes(StandardCharsets.UTF_8);

        private final HttpServer server;
        private final AtomicReference<String> lastToken = new AtomicReference<>();

        private FakeInventory(HttpServer server) {
            this.server = server;
        }

        static FakeInventory start() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
                FakeInventory inventory = new FakeInventory(server);
                server.createContext("/internal/products", exchange -> {
                    String authorization = exchange.getRequestHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                    inventory.lastToken.set(authorization == null ? null : authorization.substring("Bearer ".length()));
                    exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE);
                    exchange.sendResponseHeaders(200, CATALOGUE.length);
                    try (OutputStream body = exchange.getResponseBody()) {
                        body.write(CATALOGUE);
                    }
                });
                server.start();
                return inventory;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        String url() {
            return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
        }

        String lastToken() {
            return lastToken.get();
        }

        void stop() {
            server.stop(0);
        }
    }
}
