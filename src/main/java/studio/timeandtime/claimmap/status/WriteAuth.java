package studio.timeandtime.claimmap.status;

import com.sun.net.httpserver.HttpExchange;
import studio.timeandtime.claimmap.ClaimMapConfig;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Gates every write (POST) request to the status dashboard.
 *
 * <p>Rules (PLAN section 6):
 * <ul>
 *   <li>Writes are off unless {@code statusWebAdminToken} is set → 503.</li>
 *   <li>Token travels only in {@code X-Admin-Token} (never in the query) → 401.</li>
 *   <li>CSRF: require {@code X-Requested-With: timesmp} → 403; a present
 *       {@code Origin} must be same-origin as {@code Host} → 403.</li>
 *   <li>Only {@code POST} with {@code application/json} → 405 / 415.</li>
 *   <li>Own rate limit per IP ({@code statusWebWriteRatePerSec}, default 3/s) → 429.</li>
 * </ul>
 * The read token ({@code statusWebToken}) is intentionally independent.
 */
public final class WriteAuth {
	public static final String HEADER_TOKEN = "X-Admin-Token";
	public static final String HEADER_CSRF = "X-Requested-With";
	public static final String CSRF_VALUE = "timesmp";
	public static final int MAX_BODY_BYTES = 64 * 1024;
	private static final long RATE_WINDOW_MS = 1_000L;

	public record Decision(boolean ok, int status, String message) {
		static Decision allow() {
			return new Decision(true, 200, "");
		}

		static Decision deny(int status, String message) {
			return new Decision(false, status, message);
		}
	}

	private final ClaimMapConfig config;
	private final LongSupplier now;
	private final Map<String, long[]> rate = new ConcurrentHashMap<>();

	public WriteAuth(ClaimMapConfig config, LongSupplier now) {
		this.config = config;
		this.now = now;
	}

	public String adminToken() {
		return config.statusWebAdminToken == null ? "" : config.statusWebAdminToken.trim();
	}

	public boolean enabled() {
		return !adminToken().isEmpty();
	}

	public int rateLimitPerSecond() {
		return Math.max(1, config.statusWebWriteRatePerSec);
	}

	/** Full check without reading the request body. */
	public Decision check(HttpExchange exchange) {
		Decision headers = checkHeaders(adminToken(), exchange.getRequestMethod(),
				exchange.getRequestHeaders().getFirst(HEADER_TOKEN),
				exchange.getRequestHeaders().getFirst(HEADER_CSRF),
				exchange.getRequestHeaders().getFirst("Content-Type"),
				exchange.getRequestHeaders().getFirst("Origin"),
				exchange.getRequestHeaders().getFirst("Host"));
		if (!headers.ok()) return headers;
		if (!rateOk(clientIp(exchange))) {
			return Decision.deny(429, "too many write requests");
		}
		return Decision.allow();
	}

	/**
	 * Pure header/token/CSRF validation, separated so unit tests can exercise
	 * it without a socket.
	 */
	public static Decision checkHeaders(String configuredToken, String method, String adminTokenHeader,
	                                    String requestedWith, String contentType, String origin,
	                                    String host) {
		if (configuredToken == null || configuredToken.isBlank()) {
			return Decision.deny(503, "write disabled");
		}
		if (!"POST".equalsIgnoreCase(method)) {
			return Decision.deny(405, "method not allowed");
		}
		String ct = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
		if (!ct.startsWith("application/json")) {
			return Decision.deny(415, "content-type must be application/json");
		}
		if (adminTokenHeader == null || !constantEquals(configuredToken, adminTokenHeader)) {
			return Decision.deny(401, "unauthorized");
		}
		if (requestedWith == null || !CSRF_VALUE.equals(requestedWith)) {
			return Decision.deny(403, "missing X-Requested-With: timesmp");
		}
		if (!sameOrigin(origin, host)) {
			return Decision.deny(403, "cross-origin request rejected");
		}
		return Decision.allow();
	}

	/** A JSON body is mandatory for writes; returns null when it is too large. */
	public static String readBody(HttpExchange exchange) throws IOException {
		byte[] bytes = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
		if (bytes.length > MAX_BODY_BYTES) return null;
		return new String(bytes, StandardCharsets.UTF_8);
	}

	public static String clientIp(HttpExchange exchange) {
		try {
			if (exchange.getRemoteAddress() != null && exchange.getRemoteAddress().getAddress() != null) {
				return exchange.getRemoteAddress().getAddress().getHostAddress();
			}
		} catch (RuntimeException ignored) {
		}
		return "unknown";
	}

	private boolean rateOk(String ip) {
		long nowMs = now.getAsLong();
		if (rate.size() > 2_000) {
			long cutoff = nowMs - 60_000L;
			rate.entrySet().removeIf(e -> e.getValue()[0] < cutoff);
		}
		long[] window = rate.computeIfAbsent(ip, k -> new long[]{nowMs, 0});
		synchronized (window) {
			if (nowMs - window[0] >= RATE_WINDOW_MS) {
				window[0] = nowMs;
				window[1] = 0;
			}
			window[1]++;
			return window[1] <= rateLimitPerSecond();
		}
	}

	/** True when {@code origin} is absent or its host/port equals {@code host}. */
	static boolean sameOrigin(String origin, String host) {
		if (origin == null || origin.isBlank()) return true;
		if (host == null || host.isBlank()) return false;
		URI uri;
		try {
			uri = URI.create(origin.trim());
		} catch (RuntimeException e) {
			return false;
		}
		String originHost = uri.getHost();
		if (originHost == null) {
			// Origin: null (sandboxed/opaque) is not a same-origin request.
			return false;
		}
		if (originHost.startsWith("[") && originHost.endsWith("]")) {
			originHost = originHost.substring(1, originHost.length() - 1);
		}
		int originPort = uri.getPort() >= 0
				? uri.getPort()
				: ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);

		String h = host.trim();
		String hostName;
		int hostPort;
		if (h.startsWith("[")) {
			int close = h.indexOf(']');
			if (close < 0) return false;
			hostName = h.substring(1, close);
			hostPort = 80;
			int colon = h.indexOf(':', close);
			if (colon > 0) {
				try {
					hostPort = Integer.parseInt(h.substring(colon + 1));
				} catch (NumberFormatException e) {
					return false;
				}
			}
		} else {
			int colon = h.lastIndexOf(':');
			if (colon > 0 && h.indexOf(':') == colon) {
				hostName = h.substring(0, colon);
				try {
					hostPort = Integer.parseInt(h.substring(colon + 1));
				} catch (NumberFormatException e) {
					return false;
				}
			} else {
				hostName = h;
				hostPort = 80;
			}
		}
		return originHost.equalsIgnoreCase(hostName) && originPort == hostPort;
	}

	private static boolean constantEquals(String expected, String actual) {
		byte[] a = expected.getBytes(StandardCharsets.UTF_8);
		byte[] b = actual.getBytes(StandardCharsets.UTF_8);
		return MessageDigest.isEqual(a, b);
	}
}