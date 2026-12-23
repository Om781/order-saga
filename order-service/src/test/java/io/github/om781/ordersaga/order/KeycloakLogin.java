package io.github.om781.ordersaga.order;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.boot.json.JsonParserFactory;

/**
 * Gets real tokens from Keycloak in tests.
 *
 * <p>For people it runs the authorisation code flow with PKCE, as the gateway will in milestone 4, but without a
 * browser: it opens the login page, posts the form, and catches Keycloak's redirect back to the gateway, which
 * carries the authorisation code. For services it uses the client-credentials grant.
 */
final class KeycloakLogin {

    static final String BFF_CLIENT_ID = "shop-bff";
    static final String BFF_CLIENT_SECRET = "dev-only-bff-secret";
    static final String REDIRECT_URI = "http://localhost:8090/login/oauth2/code/keycloak";

    private static final Pattern LOGIN_FORM_ACTION = Pattern.compile("action=\"([^\"]*login-actions/authenticate[^\"]*)\"");
    private static final Base64.Encoder BASE64URL = Base64.getUrlEncoder().withoutPadding();

    private final String realmUrl;
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();
    private final List<String> cookies = new ArrayList<>();

    KeycloakLogin(String realmUrl) {
        this.realmUrl = realmUrl;
    }

    /** A fresh PKCE code verifier and its S256 challenge (RFC 7636). */
    record Pkce(String verifier, String challenge) {

        static Pkce generate() {
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            String verifier = BASE64URL.encodeToString(random);
            try {
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
                return new Pkce(verifier, BASE64URL.encodeToString(hash));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** A user's access token, after a complete PKCE sign-in. */
    static String userToken(String realmUrl, String username, String password) {
        KeycloakLogin login = new KeycloakLogin(realmUrl);
        Pkce pkce = Pkce.generate();
        HttpResponse<String> tokens = login.redeem(login.signIn(username, password, pkce), pkce.verifier());
        if (tokens.statusCode() != 200) {
            throw new IllegalStateException("Token request failed: HTTP " + tokens.statusCode() + " " + tokens.body());
        }
        return accessToken(tokens);
    }

    /** A service's access token from the client-credentials grant. */
    static String clientCredentialsToken(String realmUrl, String clientId, String clientSecret) {
        HttpResponse<String> tokens = new KeycloakLogin(realmUrl).tokenRequest(clientId, clientSecret, Map.of("grant_type", "client_credentials"));
        return accessToken(tokens);
    }

    /** Step 1: the browser is sent to Keycloak's authorisation endpoint. Pass {@code null} to leave PKCE out. */
    HttpResponse<String> authorize(Pkce pkce) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("client_id", BFF_CLIENT_ID);
        params.put("response_type", "code");
        params.put("scope", "openid");
        params.put("redirect_uri", REDIRECT_URI);
        params.put("state", "test-state");
        if (pkce != null) {
            params.put("code_challenge", pkce.challenge());
            params.put("code_challenge_method", "S256");
        }
        return send(HttpRequest.newBuilder(URI.create(realmUrl + "/protocol/openid-connect/auth?" + form(params))).GET());
    }

    /** Steps 1 and 2: open the login page, submit the form, and return the code from the redirect to the gateway. */
    String signIn(String username, String password, Pkce pkce) {
        HttpResponse<String> loginPage = authorize(pkce);
        Matcher action = LOGIN_FORM_ACTION.matcher(loginPage.body());
        if (loginPage.statusCode() != 200 || !action.find()) {
            throw new IllegalStateException("Expected Keycloak's login page, got HTTP " + loginPage.statusCode());
        }
        URI formUrl = URI.create(action.group(1).replace("&amp;", "&"));

        HttpResponse<String> afterLogin = send(HttpRequest.newBuilder(formUrl)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(Map.of("username", username, "password", password)))));
        String location = location(afterLogin);
        if (afterLogin.statusCode() != 302 || !location.startsWith(REDIRECT_URI)) {
            throw new IllegalStateException("Sign-in failed for " + username + ": HTTP " + afterLogin.statusCode());
        }
        return queryParam(location, "code");
    }

    /** Step 3: the gateway redeems the code with its client secret and the PKCE verifier only it knows. */
    HttpResponse<String> redeem(String code, String verifier) {
        return tokenRequest(BFF_CLIENT_ID, BFF_CLIENT_SECRET, Map.of(
                "grant_type", "authorization_code",
                "code", code,
                "redirect_uri", REDIRECT_URI,
                "code_verifier", verifier));
    }

    static String location(HttpResponse<?> response) {
        return response.headers().firstValue("Location").orElse("");
    }

    private HttpResponse<String> tokenRequest(String clientId, String clientSecret, Map<String, String> params) {
        String basic = Base64.getEncoder().encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
        return send(HttpRequest.newBuilder(URI.create(realmUrl + "/protocol/openid-connect/token"))
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(params))));
    }

    /** Sends the request with the cookies Keycloak set so far, like a browser, and keeps any new ones. */
    private HttpResponse<String> send(HttpRequest.Builder request) {
        if (!cookies.isEmpty()) {
            request.header("Cookie", String.join("; ", cookies));
        }
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            response.headers().allValues("Set-Cookie").forEach(cookie -> cookies.add(cookie.split(";", 2)[0]));
            return response;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String accessToken(HttpResponse<String> tokenResponse) {
        return (String) JsonParserFactory.getJsonParser().parseMap(tokenResponse.body()).get("access_token");
    }

    private static String form(Map<String, String> params) {
        return params.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }

    private static String queryParam(String uri, String name) {
        String query = URI.create(uri).getRawQuery();
        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);
            if (parts[0].equals(name)) {
                return URLDecoder.decode(parts[1], StandardCharsets.UTF_8);
            }
        }
        throw new IllegalStateException("No " + name + " in " + uri);
    }
}
