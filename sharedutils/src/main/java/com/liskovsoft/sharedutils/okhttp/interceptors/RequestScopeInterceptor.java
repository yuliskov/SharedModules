package com.liskovsoft.sharedutils.okhttp.interceptors;

import androidx.annotation.NonNull;

import com.liskovsoft.sharedutils.okhttp.RequestScope;

import java.io.IOException;

import okhttp3.Call;
import okhttp3.Interceptor;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.ForwardingSource;
import okio.Okio;

/**
 * Keep calls cancellable through the body read. A task such as live chat can make
 * thousands of requests before it exits, so release each call as it finishes.
 */
public class RequestScopeInterceptor implements Interceptor {
    @NonNull
    @Override
    public Response intercept(@NonNull Chain chain) throws IOException {
        RequestScope scope = RequestScope.current();

        if (scope == null) {
            return chain.proceed(chain.request());
        }

        Call call = chain.call();
        scope.add(call);
        try {
            Response response = chain.proceed(chain.request());
            ResponseBody body = response.body();
            if (body == null || body.contentLength() == 0) {
                scope.remove(call);
                return response;
            }

            ForwardingSource source = new ForwardingSource(body.source()) {
                @Override
                public long read(Buffer sink, long byteCount) throws IOException {
                    try {
                        long read = super.read(sink, byteCount);
                        if (read == -1) {
                            scope.remove(call);
                        }
                        return read;
                    } catch (IOException e) {
                        scope.remove(call);
                        throw e;
                    }
                }

                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        scope.remove(call);
                    }
                }
            };
            return response.newBuilder()
                    .body(ResponseBody.create(body.contentType(), body.contentLength(), Okio.buffer(source)))
                    .build();
        } catch (IOException | RuntimeException e) {
            scope.remove(call);
            throw e;
        }
    }
}
