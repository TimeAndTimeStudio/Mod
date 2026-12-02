package studio.timeandtime.claimmap.status;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WriteAuthTest {
	private static final String TOKEN = "s3cret-admin";

	private static WriteAuth.Decision check(String configured, String method, String token,
	                                        String requestedWith, String contentType,
	                                        String origin, String host) {
		return WriteAuth.checkHeaders(configured, method, token, requestedWith, contentType, origin, host);
	}

	@Test
	void writeIsDisabledByDefault() {
		WriteAuth.Decision d = check("", "POST", TOKEN, WriteAuth.CSRF_VALUE,
				"application/json", null, "127.0.0.1:8010");
		assertFalse(d.ok());
		assertEquals(503, d.status());
	}

	@Test
	void onlyPostJsonIsAccepted() {
		assertEquals(405, check(TOKEN, "GET", TOKEN, WriteAuth.CSRF_VALUE,
				"application/json", null, "127.0.0.1:8010").status());
		assertEquals(415, check(TOKEN, "POST", TOKEN, WriteAuth.CSRF_VALUE,
				"text/plain", null, "127.0.0.1:8010").status());
	}

	@Test
	void tokenAndCsrfAreRequired() {
		assertEquals(401, check(TOKEN, "POST", null, WriteAuth.CSRF_VALUE,
				"application/json", null, "127.0.0.1:8010").status());
		assertEquals(401, check(TOKEN, "POST", "wrong", WriteAuth.CSRF_VALUE,
				"application/json", null, "127.0.0.1:8010").status());
		assertEquals(403, check(TOKEN, "POST", TOKEN, null,
				"application/json", null, "127.0.0.1:8010").status());
		assertEquals(403, check(TOKEN, "POST", TOKEN, "xmlhttprequest",
				"application/json", null, "127.0.0.1:8010").status());
	}

	@Test
	void crossOriginIsRejected() {
		assertEquals(403, check(TOKEN, "POST", TOKEN, WriteAuth.CSRF_VALUE,
				"application/json", "http://evil.example", "127.0.0.1:8010").status());
	}

	@Test
	void sameOriginAndAbsentOriginAreAllowed() {
		assertTrue(check(TOKEN, "POST", TOKEN, WriteAuth.CSRF_VALUE,
				"application/json", "http://127.0.0.1:8010", "127.0.0.1:8010").ok());
		// curl and most CLI clients send no Origin
		assertTrue(check(TOKEN, "POST", TOKEN, WriteAuth.CSRF_VALUE,
				"application/json; charset=utf-8", null, "127.0.0.1:8010").ok());
		// default port omitted in the Host header
		assertTrue(check(TOKEN, "POST", TOKEN, WriteAuth.CSRF_VALUE,
				"application/json", "http://192.168.1.5", "192.168.1.5").ok());
	}

	@Test
	void sameOriginParsingHandlesHostHeaderForms() {
		assertTrue(WriteAuth.sameOrigin(null, "any:1"));
		assertTrue(WriteAuth.sameOrigin("https://example.com", "example.com:443"));
		assertTrue(WriteAuth.sameOrigin("http://example.com:8080", "example.com:8080"));
		assertFalse(WriteAuth.sameOrigin("http://example.com:8080", "example.com:8081"));
		assertFalse(WriteAuth.sameOrigin("http://other.com:8010", "example.com:8010"));
		assertFalse(WriteAuth.sameOrigin("null", "example.com:8010"));
		assertFalse(WriteAuth.sameOrigin("http://[::1]:8010", "127.0.0.1:8010"));
		assertTrue(WriteAuth.sameOrigin("http://[::1]:8010", "[::1]:8010"));
	}
}