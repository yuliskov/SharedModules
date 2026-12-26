package com.liskovsoft.sharedutils.okhttp;

import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.IOException;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.Proxy;
import java.net.Proxy.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.OkHttpClient.Builder;
import okhttp3.Request;
import okhttp3.Response;

import static org.junit.Assert.*;

import static info.guardianproject.netcipher.proxy.NetCipherURLStreamHandlerFactory.TAG;

import android.util.Log;
import com.liskovsoft.sharedutils.helpers.Helpers;

@RunWith(RobolectricTestRunner.class)
public class OkHttpManagerTest {
    /**
     * The proxy's own container, started for the test and removed after it (see Socks5ProxyContainer). Without podman or docker the
     * test is skipped.
     */
    @Rule
    public final Socks5ProxyContainer mProxy = new Socks5ProxyContainer();

    @Test
    public void testSocks5Proxy() throws InterruptedException {
        String[] testUrls = {"https://www.youtube.com", "https://www.google.com"};
        Builder builder = new Builder();
        setupProxy(builder, mProxy.getHost(), String.valueOf(mProxy.getPort()), mProxy.getUser(), mProxy.getPassword(), Type.SOCKS);
        OkHttpClient client = builder.build();

        CountDownLatch waitForRegister = new CountDownLatch(testUrls.length);
        // A fail() in a callback runs on OkHttp's thread: it fails nothing, and the wait went on forever
        List<String> failures = Collections.synchronizedList(new ArrayList<>());

        try {
            for (String url : testUrls) {
                Request request = new Request.Builder().url(url).build();
                Call call = client.newCall(request);
                call.enqueue(new Callback() {
                    @Override
                    public void onFailure(Call call, IOException e) {
                        failures.add(url + ": " + e);
                        waitForRegister.countDown();
                    }

                    @Override
                    public void onResponse(Call call, Response response) {
                        String status = response.message();
                        Log.d(TAG, status);
                        response.close();
                        waitForRegister.countDown();
                    }
                });
            }

            assertTrue("No answer through the proxy in time", waitForRegister.await(60, TimeUnit.SECONDS));
            assertTrue("Proxy not working: " + failures, failures.isEmpty());
        } finally {
            // The default authenticator is the JVM's: the other tests don't get the proxy's user
            Authenticator.setDefault(null);
        }
    }

    private static void setupProxy(Builder builder, String host, String port, String user, String password, Proxy.Type proxyType) {
        if (host == null || port == null) {
            return;
        }

        if (user != null && password != null) {
            Authenticator.setDefault(new Authenticator() {
                @Override
                protected PasswordAuthentication getPasswordAuthentication() {
                    return new PasswordAuthentication(user, password.toCharArray());
                }
            });
        }

        builder.proxy(new Proxy(proxyType, new InetSocketAddress(host, Helpers.parseInt(port))));
    }
}