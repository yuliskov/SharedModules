package com.liskovsoft.sharedutils.okhttp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.liskovsoft.sharedutils.okhttp.interceptors.RequestScopeInterceptor;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;

import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.ForwardingSource;
import okio.Okio;

public class RequestScopeInterceptorTest {
    private final RequestScope scope = new RequestScope();
    private RequestScope previous;
    private final Request request = new Request.Builder().url("http://localhost/").build();
    private final OkHttpClient client = new OkHttpClient.Builder()
            .addInterceptor(new RequestScopeInterceptor())
            .addInterceptor(chain -> new Response.Builder().request(chain.request())
                    .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(ResponseBody.create(null, "chat")).build())
            .build();

    @Test
    public void aFailedBodyReadReleasesTheCallBeforeClose() throws IOException {
        IOException failure = new IOException("disconnected");
        ForwardingSource source = new ForwardingSource(new Buffer().writeUtf8("c")) {
            @Override
            public long read(Buffer sink, long byteCount) throws IOException {
                long count = super.read(sink, byteCount);
                if (count == -1) {
                    throw failure;
                }
                return count;
            }
        };
        Call call = new OkHttpClient.Builder()
                .addInterceptor(new RequestScopeInterceptor())
                .addInterceptor(chain -> new Response.Builder().request(chain.request())
                        .protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(ResponseBody.create(null, -1, Okio.buffer(source))).build())
                .build().newCall(request);
        try (Response response = call.execute()) {
            assertEquals('c', response.body().source().readByte());
            try {
                response.body().source().readByte();
                fail();
            } catch (IOException expected) {
                assertSame(failure, expected);
            }
            scope.cancel();
            assertFalse(call.isCanceled());
        }
    }

    @Before
    public void enter() {
        previous = scope.enter();
    }

    @After
    public void exit() {
        scope.exit(previous);
    }

    @Test
    public void cancelOnlyReachesTheOutstandingPoll() throws IOException {
        Call consumed = client.newCall(request);
        assertEquals("chat", consumed.execute().body().string());
        Call closed = client.newCall(request);
        closed.execute().close();
        Call reading = client.newCall(request);
        try (Response response = reading.execute()) {
            assertEquals('c', response.body().source().readByte());
            scope.cancel();
            assertTrue(reading.isCanceled());
            assertFalse(consumed.isCanceled());
            assertFalse(closed.isCanceled());
        }
    }

    @Test
    public void reachingEndOfInputReleasesTheCallBeforeClose() throws IOException {
        Call call = client.newCall(request);
        try (Response response = call.execute()) {
            assertEquals("chat", response.body().source().readUtf8());
            scope.cancel();
            assertFalse(call.isCanceled());
        }
    }

    @Test
    public void failedPollIsForgottenBeforeRetry() throws IOException {
        Call failed = new OkHttpClient.Builder()
                .addInterceptor(new RequestScopeInterceptor())
                .addInterceptor(chain -> { throw new IOException("offline"); })
                .build().newCall(request);
        try {
            failed.execute();
            fail();
        } catch (IOException expected) {
            assertEquals("offline", expected.getMessage());
        }
        scope.cancel();
        assertFalse(failed.isCanceled());
    }
}
