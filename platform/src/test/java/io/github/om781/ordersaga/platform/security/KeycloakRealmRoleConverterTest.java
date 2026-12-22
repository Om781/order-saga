package io.github.om781.ordersaga.platform.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

class KeycloakRealmRoleConverterTest {

    private final KeycloakRealmRoleConverter converter = new KeycloakRealmRoleConverter();

    @Test
    void mapsRealmRolesToRoleAuthorities() {
        Jwt jwt = jwt(Map.of("realm_access", Map.of("roles", List.of("customer", "inventory-reader"))));

        assertThat(authorities(jwt)).containsExactlyInAnyOrder("ROLE_CUSTOMER", "ROLE_INVENTORY_READER");
    }

    @Test
    void keepsScopeAuthorities() {
        Jwt jwt = jwt(Map.of("scope", "openid profile", "realm_access", Map.of("roles", List.of("admin"))));

        assertThat(authorities(jwt)).containsExactlyInAnyOrder("SCOPE_openid", "SCOPE_profile", "ROLE_ADMIN");
    }

    @Test
    void returnsNoRolesWhenClaimIsMissingOrMalformed() {
        assertThat(authorities(jwt(Map.of("sub", "someone")))).isEmpty();
        assertThat(authorities(jwt(Map.of("realm_access", "not-a-map")))).isEmpty();
        assertThat(authorities(jwt(Map.of("realm_access", Map.of("roles", "admin"))))).isEmpty();
    }

    private List<String> authorities(Jwt jwt) {
        return converter.convert(jwt).stream().map(GrantedAuthority::getAuthority).toList();
    }

    private static Jwt jwt(Map<String, Object> claims) {
        return Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .claims(c -> c.putAll(claims))
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
    }
}
