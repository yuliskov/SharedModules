package com.liskovsoft.sharedutils.okhttp;

import android.net.Network;
import android.os.Build;

import androidx.annotation.RequiresApi;

import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.Objects;
import java.util.function.Function;

import okhttp3.Call;
import okhttp3.Connection;
import okhttp3.EventListener;
import okhttp3.Protocol;

/**
 * Track one synchronous OkHttp connection sequence per call. Never share state across calls.
 * An acquired connection, TLS handshake or second attempt permanently disqualifies this call.
 *
 * @author liaojinlong
 * @since 2027/01/01 08:35
 * @see <a href="https://github.com/square/okhttp/blob/parent-3.12.13/okhttp/src/main/java/okhttp3/internal/connection/RealConnection.java">OkHttp 3.12.13 tunnel and TLS event order</a>
 */
@RequiresApi(Build.VERSION_CODES.N_MR1)
final class VpnTunnelListener extends EventListener {
    /** Resolves an eligible local proxy to its active VPN at both ends of the failed connection. */
    private final Function<Proxy, Network> vpnLookup;

    /** First route only. A redirect or subsequent attempt must not replay the original request. */
    private Proxy firstProxy;

    /** VPN that owned the first route before any tunnel bytes were sent. */
    private Network initialNetwork;

    /** Set permanently after the first connect opportunity has passed. */
    private boolean disqualified;

    /** Exact connection failure, used to exclude unrelated downstream errors. */
    private IOException tunnelFailure;

    /**
     * @param vpnLookup current network and consent check for an actual proxy route
     */
    VpnTunnelListener(Function<Proxy, Network> vpnLookup) {
        this.vpnLookup = vpnLookup;
    }

    /** {@inheritDoc} */
    @Override
    public void connectStart(Call call, InetSocketAddress address, Proxy proxy) {
        if (disqualified || Objects.nonNull(firstProxy) || !call.request().isHttps()) {
            disqualified = true;
            return;
        }
        firstProxy = proxy;
        initialNetwork = vpnLookup.apply(proxy);
    }

    /** {@inheritDoc} */
    @Override
    public void secureConnectStart(Call call) {
        disqualified = true;
    }

    /** {@inheritDoc} */
    @Override
    public void connectionAcquired(Call call, Connection connection) {
        disqualified = true;
    }

    /** {@inheritDoc} */
    @Override
    public void connectFailed(Call call, InetSocketAddress address, Proxy proxy,
                              Protocol protocol, IOException failure) {
        if (!disqualified
                && Objects.nonNull(initialNetwork)
                && proxy.equals(firstProxy)
                && failure.getCause() instanceof EOFException) {
            tunnelFailure = failure;
        }
    }

    /**
     * @param failure final error returned to the application interceptor
     * @return original VPN only if the same tunnel failed and the route still matches
     */
    Network verifiedNetwork(IOException failure) {
        if (disqualified || failure != tunnelFailure || Objects.isNull(initialNetwork)) {
            return null;
        }
        return initialNetwork.equals(vpnLookup.apply(firstProxy)) ? initialNetwork : null;
    }
}
