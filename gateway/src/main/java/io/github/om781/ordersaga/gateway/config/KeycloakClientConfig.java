package io.github.om781.ordersaga.gateway.config;

import java.util.Map;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientProviderBuilder;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;

/**
 * The gateway as an OAuth2 client of Keycloak: how it signs users in, and where it keeps and refreshes their tokens.
 */
@Configuration(proxyBeanMethods = false)
public class KeycloakClientConfig {

    public static final String REGISTRATION_ID = "keycloak";

    private static final String OIDC = "/protocol/openid-connect";

    /**
     * Built in Java rather than from {@code spring.security.oauth2.client.*} properties, for two reasons:
     * <ul>
     *   <li>No discovery at startup. Keycloak's discovery document is fetched from the issuer URL, which is
     *       localhost:8080 and unreachable from inside a container. Each endpoint is set here instead, public or
     *       internal as needed.</li>
     *   <li>The logout endpoint. Properties have no place for it, and logging out of Keycloak needs it.</li>
     * </ul>
     */
    @Bean
    ClientRegistrationRepository clientRegistrationRepository(KeycloakProperties keycloak) {
        String publicRealm = keycloak.publicRealmUrl();
        String internalRealm = keycloak.internalRealmUrl();
        ClientRegistration registration = ClientRegistration.withRegistrationId(REGISTRATION_ID)
                .clientId(keycloak.clientId())
                .clientSecret(keycloak.clientSecret())
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                .scope("openid", "profile")
                // PKCE (S256), although this client also has a secret. Spring Security turns it on by default for the
                // authorization code flow; setting it here makes that visible. The realm refuses sign-ins without it.
                .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
                // The browser is sent here, so it's the public address ...
                .authorizationUri(publicRealm + OIDC + "/auth")
                .providerConfigurationMetadata(Map.of("end_session_endpoint", publicRealm + OIDC + "/logout"))
                // ... while the gateway calls these itself, over the internal network.
                .tokenUri(internalRealm + OIDC + "/token")
                .jwkSetUri(internalRealm + OIDC + "/certs")
                // The ID token's "iss" claim must match. It's always the public address (KC_HOSTNAME in compose.yaml).
                .issuerUri(publicRealm)
                .userNameAttributeName("preferred_username")
                .build();
        return new InMemoryClientRegistrationRepository(registration);
    }

    /**
     * Tokens live in the HTTP session, so they disappear with it on logout or expiry, and two sessions of the same
     * user never share tokens. Spring Boot's default would keep them in memory, keyed by user name, and never remove
     * them.
     */
    @Bean
    OAuth2AuthorizedClientRepository authorizedClientRepository() {
        return new HttpSessionOAuth2AuthorizedClientRepository();
    }

    /**
     * What the TokenRelay filter asks for the user's access token. When the token is about to expire, it uses the
     * refresh token to get a new one first, so the services never see an expired token.
     */
    @Bean
    OAuth2AuthorizedClientManager authorizedClientManager(ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientRepository authorizedClients) {
        DefaultOAuth2AuthorizedClientManager manager = new DefaultOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(OAuth2AuthorizedClientProviderBuilder.builder().authorizationCode().refreshToken().build());
        return manager;
    }
}
