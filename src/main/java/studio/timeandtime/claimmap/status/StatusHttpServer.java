package studio.timeandtime.claimmap.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import studio.timeandtime.claimmap.AdminService;
import studio.timeandtime.claimmap.AuditLog;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.Money;
import studio.timeandtime.claimmap.TWhiteCommand;
import studio.timeandtime.claimmap.Threads;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The whole web stack: one JDK {@link HttpServer} bound directly to
 * {@code 0.0.0.0:8010}. No nginx, no Node, no proxy.
 */
public final class StatusHttpServer {
	private static final String JSON = "application/json; charset=utf-8";
	private static final String HTML = "text/html; charset=utf-8";
	private static final String TEXT = "text/plain; charset=utf-8";
	private static final String CSV = "text/csv; charset=utf-8";
	private static final String CSS = "text/css; charset=utf-8";
	private static final String JS = "application/javascript; charset=utf-8";
	private static final int MAX_REQ_PER_SECOND = 20;
	/** Longest leading label for a dashboard announcement (in-game). */
	static final int MAX_ANNOUNCE_PREFIX = 40;
	/** Longest announcement body accepted from the dashboard. */
	static final int MAX_ANNOUNCE_MESSAGE = 800;

	private final ClaimMapConfig config;
	private final StatusCollector collector;
	private final StatusHistoryStore history;
	private final MarketWebApi market;
	private final AuditLog audit;
	private volatile IpAllowList allowList;
	private final WriteAuth writeAuth;	private final IncomeReport income;
	private final PlayerLedgerReport ledger;
	private final OrdersReport orders;
	private final ModrinthUpdater modrinth;
	private final ModUpdateService modUpdate;
	private final byte[] css;
	private final byte[] js;
	private final Map<String, byte[]> pages = new HashMap<>();
	private final Map<String, long[]> rate = new ConcurrentHashMap<>();

	private HttpServer http;
	private ExecutorService executor;
	/** The socket the running dashboard actually holds, for restartIfChanged(). */
	private String appliedBind = "";
	private int appliedPort = -1;

	public StatusHttpServer(ClaimMapConfig config, StatusCollector collector, StatusHistoryStore history,
	                        MarketWebApi market, AuditLog audit) {
		this(config, collector, history, market, audit, null, null);
	}

	public StatusHttpServer(ClaimMapConfig config, StatusCollector collector, StatusHistoryStore history,
	                        MarketWebApi market, AuditLog audit, IncomeReport income) {
		this(config, collector, history, market, audit, income, null);
	}

	public StatusHttpServer(ClaimMapConfig config, StatusCollector collector, StatusHistoryStore history,
	                        MarketWebApi market, AuditLog audit, IncomeReport income, ModrinthUpdater modrinth) {
		this(config, collector, history, market, audit, income, modrinth, null);
	}

	public StatusHttpServer(ClaimMapConfig config, StatusCollector collector, StatusHistoryStore history,
	                        MarketWebApi market, AuditLog audit, IncomeReport income, ModrinthUpdater modrinth,
	                        ModUpdateService modUpdate) {
		this(config, collector, history, market, audit, income, modrinth, modUpdate, null);
	}

	public StatusHttpServer(ClaimMapConfig config, StatusCollector collector, StatusHistoryStore history,
	                        MarketWebApi market, AuditLog audit, IncomeReport income, ModrinthUpdater modrinth,
	                        ModUpdateService modUpdate, PlayerLedgerReport ledger) {
		this(config, collector, history, market, audit, income, modrinth, modUpdate, ledger, null);
	}

	public StatusHttpServer(ClaimMapConfig config, StatusCollector collector, StatusHistoryStore history,
	                        MarketWebApi market, AuditLog audit, IncomeReport income, ModrinthUpdater modrinth,
	                        ModUpdateService modUpdate, PlayerLedgerReport ledger, OrdersReport orders) {
		this.config = config;
		this.collector = collector;
		this.history = history;
		this.market = market;
		this.audit = audit;
		this.income = income;
		this.ledger = ledger;
		this.orders = orders;
		this.modrinth = modrinth;
		this.modUpdate = modUpdate;
		this.writeAuth = new WriteAuth(config, System::currentTimeMillis);
		this.allowList = IpAllowList.parse(config.statusWebAllowCidrs);
		this.css = loadAsset("app.css", 0);
		this.js = loadAsset("app.js", config.statusRefreshMs);
		pages.put("index", loadAsset("index.html", 0));
		pages.put("economy", loadAsset("economy.html", 0));
		pages.put("fees", loadAsset("fees.html", 0));
		pages.put("market", loadAsset("market.html", 0));
		pages.put("orders", loadAsset("orders.html", 0));
		pages.put("feed", loadAsset("feed.html", 0));
		pages.put("integrations", loadAsset("integrations.html", 0));
		pages.put("about", loadAsset("about.html", 0));
		pages.put("admin", loadAsset("admin.html", 0));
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
			executor = Executors.newFixedThreadPool(2, Threads.named("timesmp-status-http"));
			http.setExecutor(executor);
			http.createContext("/", this::handle);
			http.start();
			appliedBind = bind;
			appliedPort = config.statusWebPort;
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

	/**
	 * Re-reads the allow list and, when the bind address, port or enabled flag
	 * changed, moves the dashboard to the new socket. {@code /timesmp reload}
	 * only reloads the config object, so without this the operator edits
	 * {@code statusWebPort} and sees no change until a full restart.
	 */
	public void restartIfChanged() {
		String bind = config.statusWebBind == null ? "" : config.statusWebBind.trim();
		boolean sameSocket = http != null
				&& bind.equals(appliedBind)
				&& config.statusWebPort == appliedPort;
		allowList = IpAllowList.parse(config.statusWebAllowCidrs);
		if (!config.statusWebEnabled) {
			if (http != null) {
				ClaimMap.LOGGER.info("[status] web dashboard disabled in config, closing it");
				stop();
			}
			return;
		}
		if (sameSocket) return;
		if (http != null) {
			ClaimMap.LOGGER.info("[status] web dashboard moving from {}:{} to {}:{}",
					appliedBind.isEmpty() ? "0.0.0.0" : appliedBind, appliedPort,
					bind.isEmpty() ? "0.0.0.0" : bind, config.statusWebPort);
			stop();
		}
		start();
	}

	private void handle(HttpExchange exchange) throws IOException {
		try {
			String path = exchange.getRequestURI().getPath();
			if (path == null || path.isEmpty()) path = "/";
			String method = exchange.getRequestMethod();
			boolean get = "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method);

			// Keep the dashboard on the LAN: with a non-empty allow list an address
			// outside it is refused even if the router forwards the port inward.
			if (!allowList.allows(remoteIp(exchange))) {
				send(exchange, 403, TEXT, "forbidden");
				return;
			}

			// Read-only APIs never accept writes; answers 405 before auth so a
			// misconfigured token can never turn them into write endpoints.
			if (!get && isReadApi(path)) {
				send(exchange, 405, TEXT, "method not allowed");
				return;
			}
			if ("POST".equalsIgnoreCase(method)) {
				handleWrite(exchange, path);
				return;
			}
			if (!get) {
				send(exchange, 405, TEXT, "method not allowed");
				return;
			}

			// Shared static assets carry no secrets, so they must load even when
			// the dashboard itself requires a token: a browser <link>/<script>
			// request cannot append ?token=... on its own.
			if ("/app.css".equals(path)) {
				send(exchange, 200, CSS, css);
				return;
			}
			if ("/app.js".equals(path)) {
				send(exchange, 200, JS, js);
				return;
			}

			if (!authorized(exchange)) {
				send(exchange, 401, TEXT, "unauthorized");
				return;
			}
			if (!rateOk(exchange)) {
				send(exchange, 429, TEXT, "too many requests");
				return;
			}

			switch (path) {
				case "/", "/index.html", "/status.html" ->
						send(exchange, 200, HTML, page("index"));
				case "/economy", "/economy.html" -> send(exchange, 200, HTML, page("economy"));
				case "/fees", "/fees.html" -> send(exchange, 200, HTML, page("fees"));
				case "/market", "/market.html" -> send(exchange, 200, HTML, page("market"));
				case "/orders", "/orders.html" -> send(exchange, 200, HTML, page("orders"));
				case "/feed", "/feed.html", "/chat" -> send(exchange, 200, HTML, page("feed"));
				case "/integrations", "/integrations.html" -> send(exchange, 200, HTML, page("integrations"));
				case "/about", "/about.html" -> send(exchange, 200, HTML, page("about"));
				case "/admin", "/admin.html" -> send(exchange, 200, HTML, page("admin"));
				case "/api/admin/whitelist" -> send(exchange, 200, JSON, adminWhitelistJson());
				case "/api/admin/prices" -> send(exchange, 200, JSON, adminPricesJson());
				case "/api/admin/economy" -> send(exchange, 200, JSON, adminEconomyJson());
				case "/api/status" -> send(exchange, 200, JSON, collector.statusJson());
				case "/api/weather" -> {
					var inst = ClaimMap.instance();
					var wm = inst != null ? inst.worldManager() : null;
					if (wm == null || wm.realWorld() == null) {
						send(exchange, 503, TEXT, "weather api disabled");
						break;
					}
					send(exchange, 200, JSON, wm.realWorld().weatherJson(query(exchange).get("range")));
				}
				case "/api/weather.csv" -> {
					var inst = ClaimMap.instance();
					var wm = inst != null ? inst.worldManager() : null;
					if (wm == null || wm.realWorld() == null) {
						send(exchange, 503, TEXT, "weather api disabled");
						break;
					}
					sendCsv(exchange, "timesmp-weather-30d.csv", wm.realWorld().weatherCsv());
				}
				case "/api/power" -> send(exchange, 200, JSON, collector.powerJson());
				case "/api/energy.csv" -> sendCsv(exchange, "timesmp-energy.csv", collector.energyCsv());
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
				case "/api/distance" -> {
					Map<String, String> query = query(exchange);
					send(exchange, 200, JSON,
							history.distanceJson(safeRange(query.get("range")), parseStep(query.get("step"))));
				}
				case "/api/distance.csv" -> {
					Map<String, String> query = query(exchange);
					String range = safeRange(query.get("range"));
					sendCsv(exchange, "timesmp-distance-" + range + ".csv",
							history.distanceCsv(range, parseStep(query.get("step"))));
				}
				case "/api/players-history.csv" -> {
					Map<String, String> query = query(exchange);
					String range = safeRange(query.get("range"));
					sendCsv(exchange, "timesmp-players-history-" + range + ".csv",
							history.playersCsv(range, parseStep(query.get("step"))));
				}
				case "/api/resources-history.csv" -> {
					Map<String, String> query = query(exchange);
					String range = safeRange(query.get("range"));
					sendCsv(exchange, "timesmp-resources-history-" + range + ".csv",
							history.resourcesCsv(range, parseStep(query.get("step"))));
				}
				case "/api/players.csv" -> sendCsv(exchange, "timesmp-players.csv",
						StatusCsv.players(collector.snapshot()));
				case "/api/sales" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "sales api disabled");
						break;
					}
					send(exchange, 200, JSON, market.salesJson(query(exchange)));
				}
				case "/api/sales/items" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "sales api disabled");
						break;
					}
					send(exchange, 200, JSON, market.itemsJson(query(exchange)));
				}
				case "/api/sales/history" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "sales api disabled");
						break;
					}
					send(exchange, 200, JSON, market.salesHistoryJson(query(exchange)));
				}
				case "/api/sales/history.csv" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "sales api disabled");
						break;
					}
					Map<String, String> query = query(exchange);
					sendCsv(exchange, "timesmp-price-history-" + safeSalesRange(query.get("range")) + ".csv",
							market.salesHistoryCsv(query));
				}
				case "/api/sales.csv" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "sales api disabled");
						break;
					}
					Map<String, String> query = query(exchange);
					sendCsv(exchange, "timesmp-sales-" + safeSalesRange(query.get("range")) + ".csv",
							market.salesCsv(query));
				}
				case "/api/worlds.csv" -> sendCsv(exchange, "timesmp-worlds.csv",
						StatusCsv.worlds(collector.snapshot()));
				case "/api/warehouse" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "warehouse api disabled");
						break;
					}
					send(exchange, 200, JSON, market.warehouseJson(query(exchange)));
				}
				case "/api/warehouse.csv" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "warehouse api disabled");
						break;
					}
					sendCsv(exchange, "timesmp-warehouse.csv", market.warehouseCsv(query(exchange)));
				}
				case "/api/market/activity" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "market api disabled");
						break;
					}
					send(exchange, 200, JSON, market.activityJson(query(exchange)));
				}
				case "/api/income" -> {
					if (income == null) {
						send(exchange, 503, TEXT, "income api disabled");
						break;
					}
					send(exchange, 200, JSON, income.json(query(exchange).get("range")));
				}
				case "/api/income.csv" -> {
					if (income == null) {
						send(exchange, 503, TEXT, "income api disabled");
						break;
					}
					Map<String, String> query = query(exchange);
					sendCsv(exchange, "timesmp-income-" + safeSalesRange(query.get("range")) + ".csv",
							income.csv(query.get("range")));
				}
				case "/api/fees" -> {
					if (income == null) {
						send(exchange, 503, TEXT, "fee api disabled");
						break;
					}
					send(exchange, 200, JSON, income.feesJson(query(exchange).get("range")));
				}
				case "/api/fees.csv" -> {
					if (income == null) {
						send(exchange, 503, TEXT, "fee api disabled");
						break;
					}
					Map<String, String> query = query(exchange);
					sendCsv(exchange, "timesmp-fees-" + safeSalesRange(query.get("range")) + ".csv",
							income.feesCsv(query.get("range")));
				}
				case "/api/ledger" -> {
					if (ledger == null) {
						send(exchange, 503, TEXT, "ledger api disabled");
						break;
					}
					send(exchange, 200, JSON, ledger.json(query(exchange)));
				}
				case "/api/ledger.csv" -> {
					if (ledger == null) {
						send(exchange, 503, TEXT, "ledger api disabled");
						break;
					}
					Map<String, String> query = query(exchange);
					sendCsv(exchange, "timesmp-ledger-" + safeSalesRange(query.get("range")) + ".csv",
							ledger.csv(query));
				}
				case "/api/pregen" -> send(exchange, 200, JSON,
						studio.timeandtime.claimmap.world.PregenManager.instance().statusJson());
				case "/api/events" -> {
					var ev = studio.timeandtime.claimmap.ClaimMap.events();
					if (ev == null) { send(exchange, 503, TEXT, "events api disabled"); break; }
					Map<String, String> q = query(exchange);
					send(exchange, 200, JSON, ev.toJson(intParam(q.get("limit"), 200, 1, 5000),
							q.get("cat"), q.get("player"), q.get("event")));
				}
				case "/api/feed" -> {
					var feed = studio.timeandtime.claimmap.ClaimMap.feed();
					if (feed == null) { send(exchange, 503, TEXT, "feed api disabled"); break; }
					Map<String, String> q = query(exchange);
					send(exchange, 200, JSON, feed.toJson(intParam(q.get("limit"), 100, 1, 1000), q.get("kind")));
				}
				case "/api/events.csv" -> {
					var ev = studio.timeandtime.claimmap.ClaimMap.events();
					if (ev == null) { send(exchange, 503, TEXT, "events api disabled"); break; }
					Map<String, String> q = query(exchange);
					sendCsv(exchange, "timesmp-events.csv", ev.toCsv(5000, q.get("cat"), q.get("player")));
				}
				case "/api/playtime" -> {
					var pt = studio.timeandtime.claimmap.ClaimMap.playtime();
					if (pt == null) { send(exchange, 503, TEXT, "playtime api disabled"); break; }
					send(exchange, 200, JSON, pt.toJson());
				}
				case "/api/playtime.csv" -> {
					var pt = studio.timeandtime.claimmap.ClaimMap.playtime();
					if (pt == null) { send(exchange, 503, TEXT, "playtime api disabled"); break; }
					sendCsv(exchange, "timesmp-playtime.csv", pt.toCsv());
				}
				case "/api/mods/updates" -> {
					if (modrinth == null) {
						send(exchange, 503, TEXT, "modrinth api disabled");
						break;
					}
					Map<String, String> query = query(exchange);
					boolean refresh = "1".equals(query.get("refresh")) || "true".equalsIgnoreCase(query.get("refresh"));
					send(exchange, 200, JSON, modrinth.json(refresh));
				}
				case "/api/purchases" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "purchases api disabled");
						break;
					}
					send(exchange, 200, JSON, market.purchasesJson(query(exchange)));
				}
				case "/api/purchases/items" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "purchases api disabled");
						break;
					}
					send(exchange, 200, JSON, market.purchasesItemsJson(query(exchange)));
				}
				case "/api/purchases.csv" -> {
					if (market == null) {
						send(exchange, 503, TEXT, "purchases api disabled");
						break;
					}
					Map<String, String> query = query(exchange);
					sendCsv(exchange, "timesmp-purchases-" + safeSalesRange(query.get("range")) + ".csv",
							market.purchasesCsv(query));
				}
				case "/api/orders" -> {
					if (orders == null) {
						send(exchange, 503, TEXT, "orders api disabled");
						break;
					}
					send(exchange, 200, JSON, orders.json(query(exchange)));
				}
				case "/api/orders.csv" -> {
					if (orders == null) {
						send(exchange, 503, TEXT, "orders api disabled");
						break;
					}
					sendCsv(exchange, "timesmp-orders.csv", orders.csv(query(exchange)));
				}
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

	private void handleWrite(HttpExchange exchange, String path) throws IOException {
		String ip = WriteAuth.clientIp(exchange);
		String action = writeAction(path);
		WriteAuth.Decision decision = writeAuth.check(exchange);
		if (!decision.ok()) {
			// Do not let a rate-limit flood grow audit.jsonl; 429s are still counted
			// in memory by the limiter itself.
			if (decision.status() != 429) {
				auditWrite(action, path, ip, false, decision.message());
			}
			send(exchange, decision.status(), TEXT, decision.message());
			return;
		}
		String body;
		try {
			body = WriteAuth.readBody(exchange);
		} catch (IOException e) {
			body = null;
		}
		if (body == null) {
			auditWrite(action, path, ip, false, "body too large");
			send(exchange, 413, TEXT, "request body too large");
			return;
		}
		String actor = "web:" + ip;
		switch (path) {
			case "/api/admin/ping" -> {
				auditWrite(action, path, ip, true, null);
				send(exchange, 200, JSON, "{\"ok\":true,\"actor\":\"" + jsonEscape(actor)
						+ "\",\"at\":" + System.currentTimeMillis() + "}");
			}
			case "/api/mods/update" -> {
				ModUpdateService service = modUpdate;
				if (service == null) {
					auditWrite(action, path, ip, false, "mod updater disabled");
					send(exchange, 503, JSON, "{\"ok\":false,\"message\":\"mod updater disabled\"}");
					break;
				}
				ModUpdateService.Reply reply = service.handle(body);
				boolean ok = reply.status() / 100 == 2;
				auditWrite(action, path, ip, ok, ok ? null : "mod update failed");
				send(exchange, reply.status(), JSON, reply.json());
				break;
			}
			case "/api/admin/whitelist/add" -> {
				String name = stringField(body, "name");
				if (name.isBlank()) {
					auditWrite(action, path, ip, false, "missing name");
					send(exchange, 400, JSON, "{\"ok\":false,\"message\":\"missing name\"}");
					break;
				}
				TWhiteCommand.WebResult r = onServer(() -> {
					MinecraftServer srv = ClaimMap.getServer();
					return TWhiteCommand.addName(srv, name);
				});
				boolean ok = r != null && r.ok();
				auditWrite(action, path, ip, ok, ok ? null : (r == null ? "server unavailable" : r.message()));
				send(exchange, ok ? 200 : 409, JSON,
						"{\"ok\":" + ok + ",\"message\":\"" + jsonEscape(r == null
								? "เซิร์ฟเวอร์ยังไม่พร้อม" : r.message()) + "\"}");
			}
			case "/api/admin/whitelist/remove" -> {
				String name = stringField(body, "name");
				if (name.isBlank()) {
					auditWrite(action, path, ip, false, "missing name");
					send(exchange, 400, JSON, "{\"ok\":false,\"message\":\"missing name\"}");
					break;
				}
				TWhiteCommand.WebResult r = onServer(() -> {
					MinecraftServer srv = ClaimMap.getServer();
					return TWhiteCommand.removeName(srv, name);
				});
				boolean ok = r != null && r.ok();
				auditWrite(action, path, ip, ok, ok ? null : (r == null ? "server unavailable" : r.message()));
				send(exchange, ok ? 200 : 409, JSON,
						"{\"ok\":" + ok + ",\"message\":\"" + jsonEscape(r == null
								? "เซิร์ฟเวอร์ยังไม่พร้อม" : r.message()) + "\"}");
			}
			case "/api/admin/announce" -> {
				String prefix = stringField(body, "prefix");
				String message = stringField(body, "message");
				if (message.isBlank()) {
					auditWrite(action, path, ip, false, "missing message");
					send(exchange, 400, JSON, "{\"ok\":false,\"message\":\"กรอกข้อความก่อน\"}");
					break;
				}
				if (prefix.length() > MAX_ANNOUNCE_PREFIX) {
					prefix = prefix.substring(0, MAX_ANNOUNCE_PREFIX);
				}
				if (message.length() > MAX_ANNOUNCE_MESSAGE) {
					message = message.substring(0, MAX_ANNOUNCE_MESSAGE);
				}
				prefix = stripLeadingIcons(prefix);
				final String fPrefix = prefix;
				final String fMessage = message;

				// 1) In game: broadcast to every online player on the server thread.
				MinecraftServer srv = ClaimMap.getServer();
				boolean inGame = srv != null;
				if (inGame) {
					srv.execute(() -> srv.getPlayerList()
							.broadcastSystemMessage(announceComponent(fPrefix, fMessage), false));
				}

				// 2) Journal it as a chat line so the dashboard "แชท & ประกาศ"
				// page keeps the same history as normal in-game chat.
				var journal = ClaimMap.events();
				if (journal != null) {
					journal.log("player", "CHAT", fPrefix.isBlank() ? "ประกาศ" : fPrefix,
							null, null, null, null, null, fMessage);
				}

				auditWrite(action, path, ip, inGame, inGame ? null : "server unavailable");
				send(exchange, inGame ? 200 : 503, JSON, "{\"ok\":" + inGame
						+ ",\"inGame\":" + inGame
						+ ",\"message\":\"" + jsonEscape(inGame ? "ส่งในเกมแล้ว"
								: "ส่งไม่ได้: เซิร์ฟเวอร์เกมไม่พร้อม") + "\"}");
			}
			case "/api/admin/money/give", "/api/admin/money/take" -> {
				// Money moves only through the in-game /eco command (OP permission),
				// which writes its own audit line; the web has no write path to it.
				auditWrite(action, path, ip, false, "money writes are in-game only");
				send(exchange, 405, JSON,
						"{\"ok\":false,\"message\":\"เพิ่ม/ลดเงินทำได้ในเกมด้วยคำสั่ง /eco เท่านั้น\"}");
			}
			default -> {
				auditWrite(action, path, ip, false, "unknown write route");
				send(exchange, 404, TEXT, "not found");
			}
		}
	}

	private void auditWrite(String action, String path, String ip, boolean ok, String reason) {
		AuditLog log = audit;
		if (log == null) return;
		Map<String, Object> details = new HashMap<>();
		details.put("path", path);
		if (reason != null) details.put("reason", reason);
		log.write("web:" + ip, action, details, ip, ok);
	}

	/** Lists the effective whitelist (server whitelist + twhite.txt) for the admin page. */
	private String adminWhitelistJson() {
		MinecraftServer srv = ClaimMap.getServer();
		JsonObject out = new JsonObject();
		out.addProperty("live", srv != null);
		List<String> names = srv == null ? new ArrayList<>() : TWhiteCommand.whitelistNames(srv);
		names.sort(String.CASE_INSENSITIVE_ORDER);
		JsonArray arr = new JsonArray();
		for (String name : names) arr.add(name);
		out.add("names", arr);
		return out.toString();
	}

	/**
	 * Balances and totals for the admin dashboard's money section. Read-only, so
	 * it writes no audit line; the server thread is never involved.
	 */
	private String adminEconomyJson() {
		ClaimMap instance = ClaimMap.instance();
		AdminService svc = instance == null ? null : instance.adminService();
		if (svc == null) {
			return "{\"ok\":false,\"live\":false,\"message\":\"เซิร์ฟเวอร์ยังไม่พร้อม\"}";
		}
		JsonObject out = svc.overview();
		out.addProperty("ok", true);
		out.addProperty("live", true);
		return out.toString();
	}

	/**
	 * Price-table status for the admin dashboard: the active buy/sell rates and
	 * when the table was last (re)loaded. {@code stale} is only meaningful for a
	 * remotely refreshed table; a local {@code prices.json} is static.
	 */
	private String adminPricesJson() {
		var inst = ClaimMap.instance();
		var prices = inst == null ? null : inst.prices();
		JsonObject out = new JsonObject();
		out.addProperty("currency", config == null ? "เหรียญ" : config.currencyName);
		out.addProperty("sellPercent", config == null ? 70 : config.sellPercent);
		out.addProperty("buyPercent", config == null ? 130 : config.buyPercent);
		out.addProperty("items", prices == null ? 0 : prices.snapshot().size());
		out.addProperty("updatedAt", prices == null ? 0L : prices.updatedAt());
		out.addProperty("lastSuccessMs", prices == null ? 0L : prices.lastSuccessMs());
		out.addProperty("stale", prices == null || prices.staleForApi());
		out.addProperty("remoteRefresh", config != null
				&& !config.pricesUrl.isBlank() && !config.pricesAccessKey.isBlank());
		out.addProperty("serverTime", System.currentTimeMillis());
		return out.toString();
	}

	/** Reads a trimmed string field from a JSON body, or {@code ""} when absent/invalid. */
	private static String stringField(String body, String name) {
		if (body == null || body.isBlank()) return "";
		try {
			JsonObject obj = JsonParser.parseString(body).getAsJsonObject();
			if (!obj.has(name) || obj.get(name).isJsonNull()) return "";
			return obj.get(name).getAsString().trim();
		} catch (RuntimeException e) {
			return "";
		}
	}

	/** Plain-text form of an announcement ({@code [prefix] message}); used for tests. */
	static String announcementText(String prefix, String message) {
		String p = stripLeadingIcons(prefix);
		String m = message == null ? "" : message.trim();
		if (p.isEmpty()) return m;
		return m.isEmpty() ? "[" + p + "]" : "[" + p + "] " + m;
	}

	/**
	 * Drops a leading emoji/icon run from an announcement label so the notice
	 * reads as plain text (e.g. {@code "📢 ประกาศ"} → {@code "ประกาศ"}). ASCII and
	 * Thai text, including opening punctuation, is left untouched.
	 */
	static String stripLeadingIcons(String label) {
		if (label == null) return "";
		String s = label.strip();
		int i = 0;
		while (i < s.length()) {
			int cp = s.codePointAt(i);
			if (!isIcon(cp) && !Character.isWhitespace(cp)) break;
			i += Character.charCount(cp);
		}
		return s.substring(i).strip();
	}

	/** True for the emoji/symbol code points used as leading icons on a label. */
	private static boolean isIcon(int cp) {
		if (cp == 0x200D) return true;                        // zero-width joiner
		if (cp == 0x2139) return true;                        // ℹ (classified as a letter by Java)
		if (cp >= 0xFE00 && cp <= 0xFE0F) return true;        // variation selectors
		if (cp >= 0x1F000 && cp <= 0x1FAFF) return true;      // emoji / pictographs
		if (cp >= 0x2600 && cp <= 0x27BF) return true;        // misc symbols & dingbats
		if (cp >= 0x2B00 && cp <= 0x2BFF) return true;        // arrows/stars
		if (cp >= 0x2190 && cp <= 0x21FF) return true;        // arrows
		return Character.getType(cp) == Character.OTHER_SYMBOL; // ⚠ ℹ (U+2139) …
	}

	/**
	 * The in-game line for an announcement: an aqua bracketed label (when given)
	 * followed by the message body, or just the body when there is no label.
	 */
	private static Component announceComponent(String prefix, String message) {
		String p = stripLeadingIcons(prefix);
		if (p.isEmpty()) return Component.literal(message == null ? "" : message);
		return Component.literal("§b[" + p + "]§r " + (message == null ? "" : message));
	}

	/**
	 * Runs {@code task} on the Minecraft server thread and waits (up to 5s) for
	 * its result, so whitelist mutations never race the main thread. Returns
	 * {@code null} when the server is unavailable or the task times out/fails;
	 * callers treat that as a server-not-ready error.
	 */
	private static <T> T onServer(Supplier<T> task) {
		MinecraftServer srv = ClaimMap.getServer();
		if (srv == null) return null;
		if (srv.isSameThread()) {
			try {
				return task.get();
			} catch (RuntimeException e) {
				return null;
			}
		}
		CompletableFuture<T> future = new CompletableFuture<>();
		srv.execute(() -> {
			try {
				future.complete(task.get());
			} catch (Throwable t) {
				future.completeExceptionally(t);
			}
		});
		try {
			return future.get(5, TimeUnit.SECONDS);
		} catch (Exception e) {
			return null;
		}
	}

	private static boolean isReadApi(String path) {
		return path.startsWith("/api/sales")
				|| path.startsWith("/api/income")
				|| path.startsWith("/api/ledger")
				|| path.equals("/api/fees") || path.equals("/api/fees.csv")
				|| path.equals("/api/pregen")
				|| path.equals("/api/events") || path.equals("/api/events.csv")
				|| path.equals("/api/playtime") || path.equals("/api/playtime.csv")
				|| path.startsWith("/api/purchases")
				|| path.startsWith("/api/market/activity")
				|| path.equals("/api/mods/updates")
				|| path.equals("/api/weather") || path.equals("/api/weather.csv")
				|| path.equals("/api/warehouse") || path.equals("/api/warehouse.csv")
				|| path.equals("/api/orders") || path.equals("/api/orders.csv")
				|| path.equals("/api/feed");
	}

	private static String writeAction(String path) {
		if ("/api/admin/ping".equals(path)) return "web.ping";
		if ("/api/mods/update".equals(path)) return "web.mods.update";
		if ("/api/admin/whitelist/add".equals(path)) return "web.whitelist.add";
		if ("/api/admin/whitelist/remove".equals(path)) return "web.whitelist.remove";
		if ("/api/admin/announce".equals(path)) return "web.announce";
		String clean = path.replaceAll("[^A-Za-z0-9/_-]", "");
		if (clean.startsWith("/")) clean = clean.substring(1);
		return "web." + (clean.isEmpty() ? "unknown" : clean.replace('/', '.'));
	}

	private static String jsonEscape(String value) {
		return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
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
			case "1h", "6h", "24h", "7d", "30d" -> raw;
			default -> "24h";
		};
	}

	private static String safeSalesRange(String raw) {
		if (raw == null) return "24h";
		return switch (raw) {
			case "1h", "6h", "24h", "7d", "30d", "all" -> raw;
			default -> "24h";
		};
	}

	private void sendCsv(HttpExchange exchange, String filename, String body) throws IOException {
		exchange.getResponseHeaders().set("Content-Disposition",
				"attachment; filename=\"" + filename + "\"");
		send(exchange, 200, CSV, body);
	}

	/** Parses a bounded integer query parameter, falling back to {@code def}. */
	private static int intParam(String raw, int def, int min, int max) {
		if (raw == null || raw.isBlank()) return def;
		try {
			return Math.max(min, Math.min(max, Integer.parseInt(raw.trim())));
		} catch (NumberFormatException e) {
			return def;
		}
	}

	/** Client IP as plain text, normalised off any IPv6 mapping; never the port. */
	private static String remoteIp(HttpExchange exchange) {
		try {
			var addr = exchange.getRemoteAddress();
			if (addr != null && addr.getAddress() != null) {
				String ip = addr.getAddress().getHostAddress();
				if (ip.startsWith("::ffff:")) ip = ip.substring("::ffff:".length());
				int pct = ip.indexOf('%');
				if (pct > 0) ip = ip.substring(0, pct);
				return ip;
			}
		} catch (RuntimeException ignored) {
		}
		return "unknown";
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

	private void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
		send(exchange, status, contentType, body.getBytes(StandardCharsets.UTF_8));
	}

	private void send(HttpExchange exchange, int status, String contentType, byte[] body) throws IOException {
		Headers headers = exchange.getResponseHeaders();
		headers.set("Content-Type", contentType);
		headers.set("Cache-Control", "no-store");
		headers.set("X-Content-Type-Options", "nosniff");
		headers.set("Referrer-Policy", "no-referrer");
		headers.set("X-Frame-Options", "DENY");
		headers.set("Permissions-Policy", "geolocation=(), microphone=(), camera=(), payment=()");
		headers.set("Content-Security-Policy",
				"default-src 'none'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; "
						+ "connect-src 'self'; img-src 'self' data:; base-uri 'none'; form-action 'none'; "
						+ "frame-ancestors 'none'");
		exchange.sendResponseHeaders(status, body.length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(body);
		}
	}

	private byte[] page(String name) {
		byte[] body = pages.get(name);
		return body != null ? body : MISSING_PAGE;
	}

	private static final byte[] MISSING_PAGE = ("<!doctype html><html><body><h1>Time SMP</h1>"
			+ "<p>This page is missing from the mod jar.</p></body></html>")
			.getBytes(StandardCharsets.UTF_8);

	private static byte[] loadAsset(String name, int refreshMs) {
		try (InputStream in = StatusHttpServer.class.getResourceAsStream("/web/" + name)) {
			if (in != null) {
				String body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
				if (refreshMs > 0) {
					body = body.replace("__REFRESH_MS__", Integer.toString(Math.max(500, refreshMs)));
				}
				return body.getBytes(StandardCharsets.UTF_8);
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not read /web/{}: {}", name, e.getMessage());
		}
		return ("/* " + name + " is missing from the mod jar */").getBytes(StandardCharsets.UTF_8);
	}
}