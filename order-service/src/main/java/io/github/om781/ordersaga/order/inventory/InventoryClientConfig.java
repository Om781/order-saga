package io.github.om781.ordersaga.order.inventory;

import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.oauth2.client.AuthorizedClientServiceOAuth2AuthorizedClientManager;
import org.springframework.security.oauth2.client.ClientCredentialsOAuth2AuthorizedClientProvider;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.client.OAuth2ClientHttpRequestInterceptor;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.RestClient;

/**
 * Builds the {@link InventoryClient}: a RestClient that authenticates as order-service itself, using the OAuth2
 * client-credentials grant against Keycloak (registration {@value #REGISTRATION_ID} in application.yml).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InventoryProperties.class)
class InventoryClientConfig {

    static final String REGISTRATION_ID = "inventory";

    /**
     * Who the token is cached for. The interceptor would otherwise use the signed-in user, and cache one
     * client-credentials token per customer, although every one of them would be the same order-service identity.
     * With a fixed principal there is one cached token, refreshed shortly before it expires.
     */
    private static final Authentication SERVICE_PRINCIPAL = new AnonymousAuthenticationToken(
            "order-service", "order-service", AuthorityUtils.createAuthorityList("ROLE_SERVICE"));

    @Bean
    InventoryClient inventoryClient(RestClient.Builder builder, ClientRegistrationRepository registrations,
            OAuth2AuthorizedClientService authorizedClients, InventoryProperties properties) {
        // Every outbound call gets timeouts, including the token request to Keycloak: a hung dependency must not
        // hold a request thread forever.
        ClientHttpRequestFactory requestFactory = ClientHttpRequestFactoryBuilder.jdk()
                .build(HttpClientSettings.defaults().withTimeouts(properties.connectTimeout(), properties.readTimeout()));

        // The "service" manager works outside an HTTP request (e.g. from a Kafka listener later), unlike the default
        // one, which needs the current servlet request.
        AuthorizedClientServiceOAuth2AuthorizedClientManager manager =
                new AuthorizedClientServiceOAuth2AuthorizedClientManager(registrations, authorizedClients);
        manager.setAuthorizedClientProvider(clientCredentials(requestFactory));

        OAuth2ClientHttpRequestInterceptor interceptor = new OAuth2ClientHttpRequestInterceptor(manager);
        interceptor.setClientRegistrationIdResolver(request -> REGISTRATION_ID);
        interceptor.setPrincipalResolver(request -> SERVICE_PRINCIPAL);
        // If inventory answers 401/403 because the token was revoked, drop it so the next call fetches a new one.
        interceptor.setAuthorizationFailureHandler(OAuth2ClientHttpRequestInterceptor.authorizationFailureHandler(authorizedClients));

        return new InventoryClient(builder
                .baseUrl(properties.baseUrl())
                .requestFactory(requestFactory)
                .requestInterceptor(interceptor)
                .build());
    }

    private static ClientCredentialsOAuth2AuthorizedClientProvider clientCredentials(ClientHttpRequestFactory requestFactory) {
        // Same converters and error handler Spring Security uses by default; only the request factory is ours.
        RestClient tokenEndpoint = RestClient.builder()
                .requestFactory(requestFactory)
                .messageConverters(List.of(new FormHttpMessageConverter(), new OAuth2AccessTokenResponseHttpMessageConverter()))
                .defaultStatusHandler(new OAuth2ErrorResponseErrorHandler())
                .build();
        RestClientClientCredentialsTokenResponseClient tokenResponseClient = new RestClientClientCredentialsTokenResponseClient();
        tokenResponseClient.setRestClient(tokenEndpoint);

        ClientCredentialsOAuth2AuthorizedClientProvider provider = new ClientCredentialsOAuth2AuthorizedClientProvider();
        provider.setAccessTokenResponseClient(tokenResponseClient);
        return provider;
    }
}
