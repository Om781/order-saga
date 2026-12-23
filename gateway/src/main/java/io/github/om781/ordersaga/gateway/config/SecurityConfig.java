package io.github.om781.ordersaga.gateway.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * The gateway as a backend for frontend (BFF). The browser never sees a token: it signs in through the gateway, which
 * keeps the tokens in the HTTP session and gives the browser only a session cookie ({@code SHOP_SESSION}, HttpOnly,
 * so scripts can't read it).
 *
 * <p>A cookie is sent automatically, so CSRF protection is needed again (the services, which take bearer tokens,
 * switch it off). Every POST, PUT and DELETE must echo the {@code XSRF-TOKEN} cookie in an {@code X-XSRF-TOKEN}
 * header, or in a {@code _csrf} field for the logout form. Another site can make the browser send the cookie, but it
 * can't read it, so it can't copy it into the request.
 */
@Configuration(proxyBeanMethods = false)
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ClientRegistrationRepository registrations,
            KeycloakProperties keycloak) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/", "/index.html", "/app.js", "/app.css", "/favicon.svg").permitAll()
                        .requestMatchers("/bff/me", "/error", "/actuator/health/**").permitAll()
                        .requestMatchers("/api/**").authenticated()
                        // Everything else, /internal/** included, is closed. There is no route for it either.
                        .anyRequest().denyAll())
                // The sign-in flow: /oauth2/authorization/keycloak -> Keycloak -> /login/oauth2/code/keycloak.
                .oauth2Login(login -> login.defaultSuccessUrl("/", true))
                // An API call without a session gets 401, which the page can handle. A redirect to Keycloak's login
                // page would only confuse fetch().
                .exceptionHandling(errors -> errors.defaultAuthenticationEntryPointFor(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), PathPatternRequestMatcher.pathPattern("/api/**")))
                // POST /logout ends the session here, then sends the browser to Keycloak to end the session there too.
                // Without that, the next "Sign in" would be let straight back in without a password.
                .logout(logout -> logout.logoutSuccessHandler(keycloakLogout(registrations)))
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        // The plain handler accepts the cookie's value as it is, in the header or in the logout form.
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class)
                .headers(headers -> headers.contentSecurityPolicy(csp -> csp.policyDirectives(contentSecurityPolicy(keycloak))))
                .build();
    }

    private static OidcClientInitiatedLogoutSuccessHandler keycloakLogout(ClientRegistrationRepository registrations) {
        OidcClientInitiatedLogoutSuccessHandler handler = new OidcClientInitiatedLogoutSuccessHandler(registrations);
        // Keycloak only accepts this address because the shop-bff client lists it (realm-shop.json).
        handler.setPostLogoutRedirectUri("{baseUrl}/");
        return handler;
    }

    /**
     * Scripts, styles and API calls only from the gateway itself, so injected markup can't load or send anything.
     * The logout form ends in a redirect to Keycloak, so form-action allows Keycloak's public address too.
     */
    private static String contentSecurityPolicy(KeycloakProperties keycloak) {
        return "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; "
                + "object-src 'none'; base-uri 'self'; frame-ancestors 'none'; form-action 'self' " + keycloak.publicUrl();
    }
}
