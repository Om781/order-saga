package io.github.om781.ordersaga.gateway;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Just enough of a browser for tests. It keeps cookies the way a browser does on localhost: shared across ports, so
 * Keycloak's and the gateway's cookies live side by side, and Secure cookies are sent over plain http (Java's
 * CookieManager wouldn't, and Keycloak marks its sign-in cookie Secure). Redirects are left to the test, so each step
 * can be checked.
 */
final class Browser {

    private static final Pattern LOGIN_FORM_ACTION = Pattern.compile("action=\"([^\"]*login-actions/authenticate[^\"]*)\"");

    private final Map<String, String> cookies = new LinkedHashMap<>();
    private final HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build();

    HttpResponse<String> get(String url) {
        return send(HttpRequest.newBuilder(URI.create(url)).GET());
    }

    HttpResponse<String> post(String url, Map<String, String> form) {
        return send(HttpRequest.newBuilder(URI.create(url))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form(form))));
    }

    HttpResponse<String> send(HttpRequest.Builder request) {
        if (!cookies.isEmpty()) {
            request.header("Cookie", cookies.entrySet().stream().map(c -> c.getKey() + "=" + c.getValue()).collect(Collectors.joining("; ")));
        }
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            for (String header : response.headers().allValues("Set-Cookie")) {
                for (HttpCookie cookie : HttpCookie.parse(header)) {
                    if (cookie.getMaxAge() == 0 || cookie.getValue().isEmpty()) {
                        cookies.remove(cookie.getName());
                    } else {
                        cookies.put(cookie.getName(), cookie.getValue());
                    }
                }
            }
            return response;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * Signs in through the gateway, as a person clicking "Sign in" would: the gateway sends the browser to Keycloak,
     * Keycloak shows its login page, and after the password it sends the browser back to the gateway with a code.
     */
    void signIn(String gateway, String username, String password) {
        HttpResponse<String> toKeycloak = get(gateway + "/oauth2/authorization/keycloak");
        HttpResponse<String> loginPage = get(location(toKeycloak));
        HttpResponse<String> backToGateway = post(loginFormAction(loginPage), Map.of("username", username, "password", password));
        if (backToGateway.statusCode() != 302) {
            throw new IllegalStateException("Keycloak didn't accept the sign-in for " + username + ": HTTP " + backToGateway.statusCode());
        }
        HttpResponse<String> signedIn = get(location(backToGateway));
        if (signedIn.statusCode() != 302 || !location(signedIn).equals(gateway + "/")) {
            throw new IllegalStateException("Sign-in failed for " + username + ": HTTP " + signedIn.statusCode() + " " + location(signedIn));
        }
        get(gateway + "/"); // the page load that picks up a fresh XSRF-TOKEN cookie, as the real page would
    }

    String cookie(String name) {
        String value = cookies.get(name);
        if (value == null) {
            throw new IllegalStateException("No " + name + " cookie");
        }
        return value;
    }

    /** Where a redirect points, made absolute the way a browser does (Tomcat sends relative redirects such as "/"). */
    static String location(HttpResponse<?> response) {
        return response.headers().firstValue("Location")
                .map(location -> response.request().uri().resolve(location).toString())
                .orElse("");
    }

    static String loginFormAction(HttpResponse<String> page) {
        Matcher action = LOGIN_FORM_ACTION.matcher(page.body());
        if (page.statusCode() != 200 || !action.find()) {
            throw new IllegalStateException("Expected Keycloak's login page, got HTTP " + page.statusCode());
        }
        return action.group(1).replace("&amp;", "&");
    }

    private static String form(Map<String, String> params) {
        return params.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(e.getValue(), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
    }
}
