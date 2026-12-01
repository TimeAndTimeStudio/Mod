package studio.timeandtime.claimmap.status;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.ClaimMapConfig;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The whole web stack: one JDK {@link HttpServer} bound directly to
 * {@code 0.0.0.0:8010}. No nginx, no Node, no proxy.
 */
public final class StatusHttpServer {
	private static final String JSON = "application/json; charset=utf-8";
	private static final String HTML = "text/html; charset=utf-8";
	private static final String TEXT = "text/plain; charset=utf-8";
	private static final String CSV = "text/csv; charset=utf-8";
	private static final int MAX_REQ_PER_SECOND = 20;

	private final ClaimMapConfig config;
	private final StatusCollector collector;
	private final StatusHistoryStore history;
	private final byte[] html;
	private final Map<String, long[]> rate = new ConcurrentHashMap<>();

	private HttpServer http;
	private ExecutorService executor;

	public StatusHttpServer(ClaimMapConfig config, StatusCollector collector, StatusHistoryStore history) {
		this.config = config;
		this.collector = collector;
		this.history = history;
		this.html = loadHtml(config.statusRefreshMs);
	}

	public void start() {
		if (!config.statusWebEnabled) {
			ClaimMap.LOGGER.info("[status] web dashboard disabled in config");
			return;
		}
		if (http != null) return;
		try {
			String bind = config.statusWebBind == null ? "" : config.statusWebBind.trim();
			InetSocketAddress address = bind.isEmpty()
					? new InetSocketAddress(config.statusWebPort)
					: new InetSocketAddress(bind, config.statusWebPort);
			http = HttpServer.create(address, 0);
			executor = Executors.newFixedThreadPool(2, r -> {
				Thread t = new Thread(r, "timesmp-status-http");
				t.setDaemon(true);
				return t;
			});
			http.setExecutor(executor);
			http.createContext("/", this::handle);
			http.start();
			ClaimMap.LOGGER.info("[status] web dashboard listening on http://{}:{}/ (Java HttpServer)",
					bind.isEmpty() ? "0.0.0.0" : bind, config.statusWebPort);
		} catch (IOException | RuntimeException e) {
			ClaimMap.LOGGER.warn("[status] Could not start web dashboard on {}:{}: {}",
					config.statusWebBind, config.statusWebPort, e.getMessage());
			stop();
		}
	}

	public void stop() {
		if (http != null) {
			try {
				http.stop(0);
			} catch (RuntimeException ignored) {
			}
			http = null;
		}
		if (executor != null) {
			executor.shutdownNow();
			executor = null;
		}
	}

	private void handle(HttpExchange exchange) throws IOException {
		try {
			if (!authorized(exchange)) {
				send(exchange, 401, TEXT, "unauthorized");
				return;
			}
			if (!rateOk(exchange)) {
				send(exchange, 429, TEXT, "too many requests");
				return;
			}
			String path = exchange.getRequestURI().getPath();
			if (path == null || path.isEmpty()) path = "/";
			switch (path) {
				case "/", "/index.html" -> send(exchange, 200, HTML, html);
				case "/api/status" -> send(exchange, 200, JSON, collector.statusJson());
				case "/api/power" -> send(exchange, 200, JSON, collector.powerJson());
				case "/api/history" -> {
					Map<String, String> query = query(exchange);
					send(exchange, 200, JSON,
							history.historyJson(safeRange(query.get("range")), parseStep(query.get("step"))));
				}
				case "/api/history.csv" -> {
					Map<String, String> query = query(exchange);
					String range = safeRange(query.get("range"));
					sendCsv(exchange, "timesmp-history-" + range + ".csv",
							history.historyCsv(range, parseStep(query.get("step"))));
				}
				case "/api/players.csv" -> sendCsv(exchange, "timesmp-players.csv",
						StatusCsv.players(collector.snapshot()));
				case "/api/worlds.csv" -> sendCsv(exchange, "timesmp-worlds.csv",
						StatusCsv.worlds(collector.snapshot()));
				case "/healthz" -> send(exchange, 200, TEXT, "ok");
				default -> send(exchange, 404, TEXT, "not found");
			}
		} catch (RuntimeException e) {
			ClaimMap.LOGGER.warn("[status] request failed: {}", e.getMessage());
			try {
				send(exchange, 500, TEXT, "server error");
			} catch (IOException ignored) {
			}
		} finally {
			exchange.close();
		}
	}

	private boolean authorized(HttpExchange exchange) {
		String token = config.statusWebToken == null ? "" : config.statusWebToken.trim();
		if (token.isEmpty()) return true;
		String header = exchange.getRequestHeaders().getFirst("X-Status-Token");
		if (token.equals(header)) return true;
		String query = exchange.getRequestURI().getQuery();
		if (query != null) {
			for (String part : query.split("&")) {
				int eq = part.indexOf('=');
				if (eq <= 0) continue;
				if (!part.substring(0, eq).equals("token")) continue;
				try {
					return token.equals(URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
				} catch (RuntimeException ignored) {
					return false;
				}
			}
		}
		return false;
	}

	private boolean rateOk(HttpExchange exchange) {
		String ip = "unknown";
		try {
			if (exchange.getRemoteAddress() != null && exchange.getRemoteAddress().getAddress() != null) {
				ip = exchange.getRemoteAddress().getAddress().getHostAddress();
			}
		} catch (RuntimeException ignored) {
		}
		long now = System.currentTimeMillis();
		if (rate.size() > 2_000) {
			long cutoff = now - 60_000L;
			rate.entrySet().removeIf(e -> e.getValue()[0] < cutoff);
		}
		long[] window = rate.computeIfAbsent(ip, k -> new long[]{now, 0});
		synchronized (window) {
			if (now - window[0] >= 1_000L) {
				window[0] = now;
				window[1] = 0;
			}
			window[1]++;
			return window[1] <= MAX_REQ_PER_SECOND;
		}
	}

	private static Integer parseStep(String raw) {
		if (raw == null || raw.isBlank()) return null;
		try {
			return Integer.parseInt(raw.trim());
		} catch (NumberFormatException e) {
			return null;
		}
	}

	/** Only the ranges the history store knows about are valid (also used in filenames). */
	private static String safeRange(String raw) {
		if (raw == null) return "24h";
		return switch (raw) {
			case "1h", "6h", "24h", "7d" -> raw;
			default -> "24h";
		};
	}

	private static void sendCsv(HttpExchange exchange, String filename, String body) throws IOException {
		exchange.getResponseHeaders().set("Content-Disposition",
				"attachment; filename=\"" + filename + "\"");
		send(exchange, 200, CSV, body);
	}

	private static Map<String, String> query(HttpExchange exchange) {
		Map<String, String> out = new HashMap<>();
		String raw = exchange.getRequestURI().getQuery();
		if (raw == null || raw.isEmpty()) return out;
		for (String part : raw.split("&")) {
			int eq = part.indexOf('=');
			if (eq <= 0) continue;
			try {
				out.put(URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8),
						URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8));
			} catch (RuntimeException ignored) {
			}
		}
		return out;
	}

	private static void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
		send(exchange, status, contentType, body.getBytes(StandardCharsets.UTF_8));
	}

	private static void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
		Headers headers = exchange.getResponseHeaders();
		headers.set("Content-Type", contentType);
		headers.set("Cache-Control", "no-store");
		headers.set("X-Content-Type-Options", "nosniff");
		headers.set("Referrer-Policy", "no-referrer");
		headers.set("Content-Security-Policy",
				"default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; "
						+ "connect-src 'self'; img-src data:; base-uri 'none'; form-action 'none'");
		exchange.sendResponseHeaders(status, body.length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(body);
		}
	}

	private static byte[] loadHtml(int refreshMs) {
		try (InputStream in = StatusHttpServer.class.getResourceAsStream("/web/status.html")) {
			if (in != null) {
				String html = new String(in.readAllBytes(), StandardCharsets.UTF_8);
				html = html.replace("__REFRESH_MS__", Integer.toString(Math.max(500, refreshMs)));
				return html.getBytes(StandardCharsets.UTF_8);
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not read /web/status.html: {}", e.getMessage());
		}
		return "<!doctype html><html><body><h1>Time SMP</h1>"
				.concat("<p>status.html is missing from the mod jar.</p></body></html>")
				.getBytes(StandardCharsets.UTF_8);
	}
}