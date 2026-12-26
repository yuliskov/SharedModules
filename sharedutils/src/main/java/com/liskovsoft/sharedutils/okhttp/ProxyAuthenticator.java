package com.liskovsoft.sharedutils.okhttp;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import okhttp3.Authenticator;
import okhttp3.Credentials;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.Route;

/**
 * The login of the app's HTTP proxy, set in its system properties (http.proxyUser and http.proxyPassword, https.* for an HTTPS
 * request, see the app's ProxyManager). OkHttp doesn't ask java.net.Authenticator for an HTTP proxy's login, so a proxy that asked
 * for one (HTTP 407) got none, and nothing loaded through it. SOCKS logs in through the JDK's socket, which does ask.<br/>
 * Read at each challenge, as the proxy itself is (OkHttp's default ProxySelector reads the system properties at each connection): a
 * login changed in the settings applies at once, and one removed isn't sent.<br/>
 * Sent once a request: a login the proxy refuses fails the request ("Failed to authenticate with proxy" for an HTTPS request's
 * tunnel, HTTP 407 for an HTTP one) rather than being sent again till OkHttp gives up.
 */
public final class ProxyAuthenticator implements Authenticator {
    public static final ProxyAuthenticator INSTANCE = new ProxyAuthenticator();
    private static final String PROXY_AUTHORIZATION = "Proxy-Authorization";

    private ProxyAuthenticator() {
    }

    /**
     * Also asked before an HTTPS request's tunnel opens, with a challenge of OkHttp's own (Proxy-Authenticate: OkHttp-Preemptive):
     * the CONNECT carries the login from the start.
     */
    @Nullable
    @Override
    public Request authenticate(@Nullable Route route, @NonNull Response response) {
        Request request = response.request();

        // Sent with a login already, and refused: another try would be refused the same way
        if (request.header(PROXY_AUTHORIZATION) != null) {
            return null;
        }

        String prefix = request.url().isHttps() ? "https" : "http";
        String user = System.getProperty(prefix + ".proxyUser");
        String password = System.getProperty(prefix + ".proxyPassword");

        if (user == null || user.isEmpty() || password == null) {
            return null;
        }

        return request.newBuilder()
                .header(PROXY_AUTHORIZATION, Credentials.basic(user, password))
                .build();
    }
}
