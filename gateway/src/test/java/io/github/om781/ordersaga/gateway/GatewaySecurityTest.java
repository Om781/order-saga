package io.github.om781.ordersaga.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;

import java.util.List;

import io.github.om781.ordersaga.gateway.config.KeycloakClientConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.OidcLoginRequestPostProcessor;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/**
 * The gateway's security rules, with a made-up Keycloak address: nothing here talks to Keycloak, because no endpoint
 * is discovered at startup. TokenRelayIT signs in against a real Keycloak.
 */
@SpringBootTest(properties = {
        "keycloak.public-url=http://keycloak.test",
        "keycloak.internal-url=http://keycloak.internal",
        "services.order-service=http://orders.internal",
        "services.inventory-service=http://inventory.internal"})
@AutoConfigureMockMvc
class GatewaySecurityTest {

    private static final String KEYCLOAK_OIDC = "http://keycloak.test/realms/shop/protocol/openid-connect";

    @Autowired
    MockMvcTester mvc;

    @Autowired
    ClientRegistrationRepository registrations;

    @Test
    void thePageIsPublicAndHandsOutTheCsrfCookieThatScriptsMustRead() {
        assertThat(mvc.get().uri("/"))
                .hasStatusOk()
                .cookies().hasCookieSatisfying("XSRF-TOKEN", cookie -> assertThat(cookie.isHttpOnly()).isFalse());
    }

    @Test
    void everyResponseCarriesAStrictContentSecurityPolicy() {
        assertThat(mvc.get().uri("/"))
                .headers().hasValue("X-Frame-Options", "DENY")
                .hasHeaderSatisfying("Content-Security-Policy", values -> assertThat(values.getFirst())
                        .contains("script-src 'self'", "connect-src 'self'", "frame-ancestors 'none'", "form-action 'self' http://keycloak.test"));
    }

    @Test
    void anApiCallWithoutASessionGets401NotARedirect() {
        assertThat(mvc.get().uri("/api/orders")).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void signingInGoesToKeycloaksPublicAddressWithPkce() {
        assertThat(mvc.get().uri("/oauth2/authorization/keycloak"))
                .hasStatus(HttpStatus.FOUND)
                .redirectedUrl().startsWith(KEYCLOAK_OIDC + "/auth?")
                .contains("client_id=shop-bff", "code_challenge=", "code_challenge_method=S256",
                        "redirect_uri=http://localhost/login/oauth2/code/keycloak");
    }

    @Test
    void anApiCallThatChangesSomethingNeedsTheCsrfHeader() {
        assertThat(mvc.post().uri("/api/orders").with(alice()).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void logoutNeedsTheCsrfToken() {
        assertThat(mvc.post().uri("/logout").with(alice())).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void logoutEndsTheKeycloakSessionToo() {
        assertThat(mvc.post().uri("/logout").with(alice()).with(csrf()))
                .hasStatus(HttpStatus.FOUND)
                .redirectedUrl().startsWith(KEYCLOAK_OIDC + "/logout?")
                .contains("id_token_hint=", "post_logout_redirect_uri=http://localhost/");
    }

    @Test
    void theInternalApiIsNeverReachableThroughTheGateway() {
        assertThat(mvc.get().uri("/internal/products?sku=KEYBOARD-MX").with(alice())).hasStatus(HttpStatus.FORBIDDEN);
    }

    @Test
    void bffMeTellsThePageWhoIsSignedIn() {
        assertThat(mvc.get().uri("/bff/me"))
                .hasStatusOk()
                .bodyJson().isStrictlyEqualTo("{\"authenticated\": false}");
        assertThat(mvc.get().uri("/bff/me").with(alice()))
                .hasStatusOk()
                .bodyJson().isStrictlyEqualTo("""
                        {"authenticated": true, "username": "alice", "name": "Alice Customer", "roles": ["customer"]}""");
    }

    private OidcLoginRequestPostProcessor alice() {
        return oidcLogin()
                .clientRegistration(registrations.findByRegistrationId(KeycloakClientConfig.REGISTRATION_ID))
                .idToken(token -> token
                        .subject("alice-id")
                        .claim("preferred_username", "alice")
                        .claim("name", "Alice Customer")
                        .claim("roles", List.of("customer")));
    }
}
