package com.liskovsoft.sharedutils.okhttp;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.ProxyInfo;
import android.net.Uri;
import android.os.Build;
import android.util.Log;
import android.util.Patterns;

import androidx.annotation.RequiresApi;

import com.liskovsoft.sharedutils.okhttp.interceptors.RequestScopeInterceptor;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import okhttp3.Call;
import okhttp3.ConnectionPool;
import okhttp3.EventListener;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.internal.http.RealInterceptorChain;

/**
 * Retry one failed HTTPS tunnel on the same VPN without adding direct routes to the primary client.
 * Android 7.0 is excluded because the shared client still uses legacy certificate handling there.
 *
 * @author liaojinlong
 * @since 2027/01/01 08:34
 * @see <a href="https://developer.android.com/reference/android/net/Network#getSocketFactory()">Network-bound sockets</a>
 * @see <a href="https://github.com/square/okhttp/blob/parent-3.12.13/okhttp/src/main/java/okhttp3/internal/http/RealInterceptorChain.java">OkHttp 3.12.13 call listener</a>
 */
@RequiresApi(Build.VERSION_CODES.N_MR1)
public final class VpnProxyFallback implements Interceptor {
    /** Identifies attempts without logging request credentials. */
    private static final String TAG = "VpnProxyFallback";

    /** Startup registration for shared clients. Null by default, including on unsupported devices. */
    private static volatile VpnProxyFallback policy;

    /** Application service used to verify the VPN before and after CONNECT. */
    private final ConnectivityManager connectivityManager;

    /** Reads user consent and manual proxy settings on the calling network thread. */
    private final BooleanSupplier fallbackAllowed;

    /**
     * Retain only application-scoped dependencies, never a cached VPN endpoint.
     *
     * @param connectivityManager application network service
     * @param fallbackAllowed     thread-safe consent check
     */
    private VpnProxyFallback(ConnectivityManager connectivityManager, BooleanSupplier fallbackAllowed) {
        this.connectivityManager = connectivityManager;
        this.fallbackAllowed = fallbackAllowed;
    }

    /**
     * Register the policy before the first shared client is built. No JVM proxy settings are changed.
     *
     * @param context         application context
     * @param fallbackAllowed true only while enabled and no manual proxy is configured
     */
    public static void enableVpnProxyFallback(Context context, BooleanSupplier fallbackAllowed) {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_NETWORK_STATE)
                == PackageManager.PERMISSION_GRANTED) {
            ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
            if (Objects.nonNull(manager)) {
                policy = new VpnProxyFallback(manager, fallbackAllowed);
            }
        }
    }

    /**
     * Install the recovery interceptor after request preparation. Derived clients must insert any
     * header or query changes before this interceptor so recovery preserves the prepared request.
     *
     * @param builder fresh shared client builder with the default event listener
     */
    static void configureVpnProxyFallback(OkHttpClient.Builder builder) {
        VpnProxyFallback current = policy;
        if (Objects.nonNull(current)) {
            builder.eventListenerFactory(call -> new VpnTunnelListener(current::findMatchingVpn));
            builder.addInterceptor(current);
        }
    }

    /**
     * Match the actual proxy selected by OkHttp against the current VPN, excluding PAC and manual proxies.
     *
     * @param proxy route being connected
     * @return matching network or null if the endpoint cannot be verified
     */
    private Network findMatchingVpn(Proxy proxy) {
        if (proxy.type() != Proxy.Type.HTTP || !fallbackAllowed.getAsBoolean()) {
            return null;
        }

        InetSocketAddress address = (InetSocketAddress) proxy.address();
        String host = address.getHostString();
        if (!host.startsWith("127.") || !Patterns.IP_ADDRESS.matcher(host).matches()) {
            return null;
        }

        Network network = connectivityManager.getActiveNetwork();
        if (Objects.isNull(network)) {
            return null;
        }

        NetworkCapabilities capabilities = connectivityManager.getNetworkCapabilities(network);
        if (Objects.isNull(capabilities) || !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return null;
        }

        LinkProperties properties = connectivityManager.getLinkProperties(network);
        ProxyInfo endpoint = Objects.isNull(properties) ? null : properties.getHttpProxy();
        if (Objects.nonNull(endpoint)
                && Uri.EMPTY.equals(endpoint.getPacFileUrl())
                && host.equals(endpoint.getHost())
                && address.getPort() == endpoint.getPort()) {
            return network;
        }
        return null;
    }

    /**
     * Only retry a confirmed pre-TLS tunnel EOF before the first request was sent.
     * Unsupported chains, cancellation and VPN changes preserve the original failure.
     *
     * @param chain shared client application chain
     * @return original response or the response from one VPN-bound call
     * @throws IOException if the primary call fails without safe recovery or the retry fails
     */
    @Override
    public Response intercept(Chain chain) throws IOException {
        Request request = chain.request();
        try {
            return chain.proceed(request);
        } catch (IOException failure) {
            // A separate call cannot inherit the remaining budget of a caller-imposed deadline.
            if (!(chain instanceof RealInterceptorChain)
                    || !request.isHttps()
                    || chain.call().isCanceled()
                    || chain.call().timeout().hasDeadline()
                    || chain.call().timeout().timeoutNanos() > 0) {
                throw failure;
            }

            EventListener listener = ((RealInterceptorChain) chain).eventListener();
            if (!(listener instanceof VpnTunnelListener)) {
                throw failure;
            }

            Network network = ((VpnTunnelListener) listener).verifiedNetwork(failure);
            if (Objects.isNull(network)) {
                throw failure;
            }

            String detail = request.method() + " " + request.url().host() + " vpn=" + network;
            Log.w(TAG, "CONNECT EOF, retrying once on " + detail, failure);
            try {
                Response response = retryThroughVpn(chain, network);
                Log.i(TAG, "VPN retry status=" + response.code() + " " + detail);
                return response;
            } catch (IOException retryFailure) {
                retryFailure.addSuppressed(failure);
                Log.e(TAG, "VPN retry failed " + detail, retryFailure);
                throw retryFailure;
            }
        }
    }

    /**
     * Keep DNS and sockets on the verified network. A disconnected network fails closed.
     * Disable redirects, automatic retries and idle pooling so later requests use normal proxy selection.
     *
     * @param chain   chain containing the prepared request and effective timeouts
     * @param network VPN verified for this tunnel
     * @return response owned by the original caller
     * @throws IOException on cancellation or failure of the bound call
     */
    private Response retryThroughVpn(Chain chain, Network network) throws IOException {
        OkHttpClient client = new OkHttpClient.Builder()
                .proxy(Proxy.NO_PROXY)
                .socketFactory(network.getSocketFactory())
                .dns(host -> Arrays.asList(network.getAllByName(host)))
                .connectionPool(new ConnectionPool(0, 1, TimeUnit.SECONDS))
                .connectTimeout(chain.connectTimeoutMillis(), TimeUnit.MILLISECONDS)
                .readTimeout(chain.readTimeoutMillis(), TimeUnit.MILLISECONDS)
                .writeTimeout(chain.writeTimeoutMillis(), TimeUnit.MILLISECONDS)
                .retryOnConnectionFailure(false)
                .followRedirects(false)
                .addInterceptor(new RequestScopeInterceptor())
                .build();
        Request request = chain.request().newBuilder().removeHeader("Proxy-Authorization").build();

        Call retry = client.newCall(request);
        if (!fallbackAllowed.getAsBoolean()
                || chain.call().isCanceled()
                || !network.equals(connectivityManager.getActiveNetwork())) {
            throw new IOException("VPN retry canceled before connection");
        }

        Response response = retry.execute();
        if (chain.call().isCanceled()) {
            response.close();
            throw new IOException("Original call canceled during VPN retry");
        }
        return response;
    }
}
