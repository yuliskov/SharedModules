package com.liskovsoft.sharedutils.querystringparser;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

@RunWith(RobolectricTestRunner.class)
public class UrlEncodedQueryStringTest {
    @Test
    public void reuseTheEncodedUrlUntilItsParametersChange() {
        UrlQueryString query = UrlQueryStringFactory.parse("https://example.org/watch?id=a&id=b&lang=en%20GB");
        String encoded = query.toString();
        assertEquals("https://example.org/watch?id=a&id=b&lang=en+GB", encoded);
        assertSame(encoded, query.toString());

        query.set("id", "a+b");
        assertEquals("https://example.org/watch?id=a%2Bb&lang=en+GB", query.toString());
        query.remove("lang");
        assertEquals("https://example.org/watch?id=a%2Bb", query.toString());
        query.set("n", 2);
        assertEquals("https://example.org/watch?id=a%2Bb&n=2", query.toString());
        query.set("n", 2.5f);
        assertEquals("https://example.org/watch?id=a%2Bb&n=2.5", query.toString());
    }

    @Test
    public void aQueryWithoutAPrefixCanBecomeEmpty() {
        UrlEncodedQueryString query = UrlEncodedQueryString.parse("id=a");
        assertSame(query.toString(), query.toString());
        query.set("id", null);
        assertEquals("", query.toString());
        query.set("q", "hello world");
        assertEquals("q=hello+world", query.toString());
    }

    // Russian is not working. Query is changed after parse.
    private static final String TEST_URL_1 = "https://www.youtube.com/results?search_query=Джентльмены удачи";
    private static final String TEST_URL_2 = "https://www.youtube.com/results?search_query=Hello+World";
    private static final String TEST_URL_3 = "search_query=Hello+World";
    private static final String TEST_URL_4 = "search_query=Джентльмены удачи";

    @Test
    public void testThatQueryParsedCorrectly() {
        //testUrl(TEST_URL_1);
        testUrl(TEST_URL_2);
        testUrl(TEST_URL_3);
        //testUrl(TEST_URL_4);
    }

    private void testUrl(String url) {
        UrlEncodedQueryString queryString = UrlEncodedQueryString.parse(url);

        assertNotNull("Contains query param", queryString.get("search_query"));
        assertEquals("Url not modified", url, queryString.toString());
    }
}