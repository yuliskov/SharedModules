package com.liskovsoft.sharedutils.querystringparser;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.liskovsoft.sharedutils.helpers.Helpers;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.regex.Pattern;

public class UrlEncodedQueryString implements UrlQueryString {
    private static final Pattern VALIDATION_PATTERN = Pattern.compile("[^\\/?&]+=[^\\/&]+");
    @Nullable
    private String mQueryPrefix;
    @Nullable
    private UrlEncodedQueryStringBase mQueryString;
    private String mUrl;
    @Nullable
    private String mEncodedUrl;

    private UrlEncodedQueryString(String url) {
        if (url == null) {
            return;
        }

        mUrl = url;

        if (Helpers.isValidUrl(url)) {
            URI parsedUrl = getURI(url);
            if (parsedUrl != null) {
                mQueryPrefix = String.format("%s://%s%s", parsedUrl.getScheme(), parsedUrl.getHost(), parsedUrl.getPath());
                mQueryString = UrlEncodedQueryStringBase.parse(parsedUrl);
            }
        } else { // Only query
            mQueryString = UrlEncodedQueryStringBase.parse(url);
        }
    }

    @Nullable
    private URI getURI(String url) {
        if (url == null) {
            return null;
        }

        try {
            // Fix illegal character exception. E.g.
            // https://www.youtube.com/results?search_query=Джентльмены удачи
            // https://www.youtube.com/results?search_query=|FR|+Mrs.+Doubtfire
            // https://youtu.be/wTw-jreMgCk\ (last char isn't valid)
            // https://m.youtube.com/watch?v=JsY3_Va6uqI&feature=emb_title###&Urj7svfj=&Rkj2f3jk=&Czj1i9k6= (# isn't valid)
            return new URI(url.length() > 100 ? // OOM fix: don't replace long string
                    url : url
                      .replace(" ", "+")
                      .replace("|", "%7C")
                      .replace("\\", "/")
                      .replace("#", "")
            );
        } catch (URISyntaxException e) {
            //throw new RuntimeException(e);
        }

        return null;
    }

    public static UrlEncodedQueryString parse(String url) {
        return new UrlEncodedQueryString(url);
    }

    @Override
    public synchronized void remove(String key) {
        if (mQueryString != null) {
            mQueryString.remove(key);
            mEncodedUrl = null;
        }
    }

    @Override
    public String get(String key) {
        return mQueryString != null ? mQueryString.get(key) : null;
    }

    @Override
    public float getFloat(String key) {
        String val = get(key);
        return val != null ? Float.parseFloat(val) : 0;
    }

    @Override
    public synchronized void set(String key, String value) {
        if (mQueryString != null) {
            mQueryString.set(key, value);
            mEncodedUrl = null;
        }
    }

    @Override
    public void set(String key, float value) {
        set(key, String.valueOf(value));
    }

    @Override
    public void set(String key, int value) {
        set(key, String.valueOf(value));
    }

    @NonNull
    @Override
    public synchronized String toString() {
        if (mQueryString == null) {
            return mUrl != null ? mUrl : "";
        }

        if (mEncodedUrl == null) {
            mEncodedUrl = mQueryPrefix != null ? mQueryPrefix + "?" + mQueryString : mQueryString.toString();
        }
        return mEncodedUrl;
    }

    /**
     * Check query string
     */
    @Override
    public boolean isValid() {
        if (mUrl == null) {
            return false;
        }

        return Helpers.matchAll(mUrl, VALIDATION_PATTERN);
    }

    @Override
    public boolean isEmpty() {
        return mUrl == null || mUrl.isEmpty();
    }

    @Override
    public boolean contains(String key) {
        return mQueryString != null && mQueryString.contains(key);
    }
}
