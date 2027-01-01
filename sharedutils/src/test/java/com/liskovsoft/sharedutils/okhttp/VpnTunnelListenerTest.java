package com.liskovsoft.sharedutils.okhttp;

import android.net.Network;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowNetwork;

import java.io.EOFException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

/**
 * Cover the per-call tunnel recovery boundary separately from SOCKS integration tests.
 *
 * @author liaojinlong
 * @since 2027/01/01 08:37
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class VpnTunnelListenerTest {
    /** Local HTTP proxy advertised by the test VPN. */
    private final InetSocketAddress address = new InetSocketAddress("127.0.0.1", 7890);

    /** Route selected for the initial connection. */
    private final Proxy proxy = new Proxy(Proxy.Type.HTTP, address);

    /** No actual socket is opened. */
    private final Call call = new OkHttpClient().newCall(
            new Request.Builder().url("https://example.invalid").build());

    /** Network visible to the listener, or null when permission to retry is withdrawn. */
    private Network activeVpn = ShadowNetwork.newInstance(160);

    /** OkHttp wraps the truncated CONNECT response in an IOException. */
    private final IOException eof = new IOException("tunnel", new EOFException());

    /** The exact EOF may recover only while the original VPN and user consent remain valid. */
    @Test
    public void requireOriginalVpnAndTunnelFailure() {
        VpnTunnelListener listener = new VpnTunnelListener(route -> activeVpn);
        listener.connectStart(call, address, proxy);
        listener.connectFailed(call, address, proxy, null, eof);
        assertSame(activeVpn, listener.verifiedNetwork(eof));
        assertNull(listener.verifiedNetwork(new IOException(eof)));
        activeVpn = ShadowNetwork.newInstance(161);
        assertNull(listener.verifiedNetwork(eof));
        activeVpn = null;
        assertNull(listener.verifiedNetwork(eof));
    }

    /** Never retry a proxy rejection, a TLS failure or a request already sent on a pooled connection. */
    @Test
    public void rejectProxyErrorsAndLaterFailures() {
        for (String reason : new String[]{"CONNECT: 403", "Failed to authenticate with proxy", "CONNECT: 502"}) {
            VpnTunnelListener listener = new VpnTunnelListener(route -> activeVpn);
            IOException failure = new IOException(reason);
            listener.connectStart(call, address, proxy);
            listener.connectFailed(call, address, proxy, null, failure);
            assertNull(listener.verifiedNetwork(failure));
        }

        VpnTunnelListener tls = new VpnTunnelListener(route -> activeVpn);
        tls.connectStart(call, address, proxy);
        tls.secureConnectStart(call);
        tls.connectFailed(call, address, proxy, null, eof);
        assertNull(tls.verifiedNetwork(eof));

        VpnTunnelListener reused = new VpnTunnelListener(route -> activeVpn);
        reused.connectionAcquired(call, null);
        reused.connectStart(call, address, proxy);
        reused.connectFailed(call, address, proxy, null, eof);
        assertNull(reused.verifiedNetwork(eof));
    }
}
