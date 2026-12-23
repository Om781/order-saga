package io.github.om781.ordersaga.gateway.bff;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Who is signed in, for the page to decide what to show. The page can't ask Keycloak or read a token itself, because
 * it never has one. The roles only shape the page; the services enforce them.
 */
@RestController
public class MeController {

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Me(boolean authenticated, String username, String name, List<String> roles) {

        static final Me ANONYMOUS = new Me(false, null, null, null);
    }

    @GetMapping("/bff/me")
    public Me me(@AuthenticationPrincipal OidcUser user) {
        if (user == null) {
            return Me.ANONYMOUS;
        }
        // The realm's roles arrive in the ID token's "roles" claim (a mapper on the shop-bff client).
        List<String> roles = user.getClaimAsStringList("roles");
        return new Me(true, user.getPreferredUsername(), user.getFullName(), roles == null ? List.of() : roles);
    }
}
