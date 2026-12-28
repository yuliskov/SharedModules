package com.liskovsoft.sharedutils.okhttp;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import okhttp3.Call;

/**
 * The calls one task makes on its thread (see RequestScopeInterceptor), so cancelling the task cancels them.<br/>
 * Interrupting the thread doesn't stop a call that waits on a connect: it holds the thread to the connect timeout.
 * Cancelling the call closes its socket.
 */
public final class RequestScope {
    private static final ThreadLocal<RequestScope> sCurrent = new ThreadLocal<>();
    private final List<Call> mCalls = new ArrayList<>();
    private boolean mIsCancelled;
    /**
     * Where the cancel came from (see #describeCanceller), null before it
     */
    @Nullable
    private String mCancelledBy;

    /**
     * The scope of the task running on this thread or null
     */
    @Nullable
    public static RequestScope current() {
        return sCurrent.get();
    }

    /**
     * Makes this the scope of the calls on this thread until {@link #exit}
     * @return the scope it replaces, to give back to {@link #exit}
     */
    @Nullable
    public RequestScope enter() {
        RequestScope previous = sCurrent.get();
        sCurrent.set(this);
        return previous;
    }

    public void exit(@Nullable RequestScope previous) {
        if (previous != null) {
            sCurrent.set(previous);
        } else {
            sCurrent.remove();
        }

        synchronized (this) {
            mCalls.clear();
        }
    }

    public synchronized void remove(Call call) {
        mCalls.remove(call);
    }

    /**
     * A call made after the cancel is cancelled at once
     */
    public void add(Call call) {
        synchronized (this) {
            if (!mIsCancelled) {
                mCalls.add(call);
                return;
            }
        }

        call.cancel();
    }

    /**
     * The task was cancelled (e.g. its observer disposed, see RxHelper#create): nobody waits for what it gets any more
     */
    public synchronized boolean isCancelled() {
        return mIsCancelled;
    }

    /**
     * Of a task cancelled, the app's code that cancelled it (see #describeCanceller), null for none known or not cancelled. 81BA9DPF:
     * six starts found the focused card's own prefetch "abandoned" 26-202 ms in, and nothing told what had disposed it.
     */
    @Nullable
    public synchronized String getCancelledBy() {
        return mCancelledBy;
    }

    /**
     * The first two of the app's frames past RxJava's, the JDK's and this module's own Rx and OkHttp helpers, e.g.
     * "VideoLoaderController.disposeActions < VideoLoaderController.loadFormatInfo": null when none is the app's, or a test's comes first
     */
    @Nullable
    static String describeCanceller(StackTraceElement[] stack) {
        StringBuilder result = new StringBuilder();
        int found = 0;

        for (StackTraceElement frame : stack) {
            String className = frame.getClassName();

            if (className.startsWith("java.") || className.startsWith("dalvik.") || className.startsWith("android.")
                    || className.startsWith("io.reactivex.") || className.startsWith("com.liskovsoft.sharedutils.rx.")
                    || className.startsWith(RequestScope.class.getName())) {
                continue;
            }

            String simpleName = className.substring(className.lastIndexOf('.') + 1);
            int inner = simpleName.indexOf('$');
            simpleName = inner > 0 ? simpleName.substring(0, inner) : simpleName;

            // A test's own cancel: not the app's
            if (simpleName.endsWith("Test")) {
                return null;
            }

            if (found > 0) {
                result.append(" < ");
            }

            result.append(simpleName).append('.').append(frame.getMethodName());

            if (++found == 2) {
                break;
            }
        }

        return found > 0 ? result.toString() : null;
    }

    public void cancel() {
        List<Call> calls;
        // Before the lock: what cancelled it, told by whoever waited for the task (see #getCancelledBy)
        String cancelledBy = describeCanceller(Thread.currentThread().getStackTrace());

        synchronized (this) {
            if (!mIsCancelled) {
                mCancelledBy = cancelledBy;
            }

            mIsCancelled = true;
            calls = new ArrayList<>(mCalls);
            mCalls.clear();
        }

        for (Call call : calls) {
            call.cancel();
        }
    }
}
