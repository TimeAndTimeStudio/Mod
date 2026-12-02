package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Discord Gateway v10 client using only the JDK WebSocket. It handles
 * HELLO/heartbeat/IDENTIFY/RESUME and the two dispatch events the bridge
 * needs (MESSAGE_CREATE and INTERACTION_CREATE).
 */
public final class DiscordGateway {
	private static final Gson GSON = new Gson();
	private static final String DEFAULT_GATEWAY = "wss://gateway.discord.gg";
	private static final int INTENTS = 1 | 512 | 32768; // GUILDS | GUILD_MESSAGES | MESSAGE_CONTENT

	public interface Listener {
		void onReady(JsonObject ready);

		void onMessageCreate(JsonObject event);

		void onInteractionCreate(JsonObject event);

		void onState(String state, String detail);
	}

	public record Status(
			boolean enabled,
			boolean connected,
			String state,
			String guildId,
			String botName,
			String lastError,
			long lastEventAt
	) {
	}

	private final ClaimMapConfig config;
	private final DiscordRest rest;
	private final Listener listener;
	private final HttpClient http;
	private final ScheduledExecutorService scheduler;
	private final AtomicBoolean reconnectPending = new AtomicBoolean();
	private final StringBuilder textBuffer = new StringBuilder();

	private volatile WebSocket socket;
	private volatile boolean running;
	private volatile long seq = -1L;
	private volatile String sessionId = "";
	private volatile String resumeUrl = "";
	private volatile long heartbeatIntervalMs = 41_250L;
	private volatile boolean heartbeatAcked = true;
	private volatile ScheduledFuture<?> heartbeatTask;
	private volatile int reconnectAttempt;
	private volatile String state = "disabled";
	private volatile String lastError = "";
	private volatile String botName = "";
	private volatile String botId = "";
	private volatile long lastEventAt;

	public DiscordGateway(ClaimMapConfig config, DiscordRest rest, Listener listener) {
		this.config = config;
		this.rest = rest;
		this.listener = listener;
		this.http = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(10))
				.followRedirects(HttpClient.Redirect.NEVER)
				.build();
		this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "timesmp-discord-gateway");
			t.setDaemon(true);
			return t;
		});
	}

	public boolean enabled() {
		return config.discordEnabled && !config.discordBotToken.isBlank();
	}

	public void start() {
		if (!enabled()) {
			state = "disabled";
			lastError = config.discordEnabled ? "discordBotToken is empty" : "discordEnabled=false";
			return;
		}
		if (running) return;
		running = true;
		state = "connecting";
		lastError = "";
		connect(false);
	}

	public void stop() {
		running = false;
		state = "stopped";
		cancelHeartbeat();
		WebSocket ws = socket;
		socket = null;
		if (ws != null) {
			try {
				ws.sendClose(WebSocket.NORMAL_CLOSURE, "shutdown");
			} catch (RuntimeException ignored) {
				// Best effort during server shutdown.
			}
		}
		scheduler.shutdownNow();
	}

	public Status status() {
		return new Status(enabled(), running && "connected".equals(state), state,
				config.discordGuildId, botName, lastError, lastEventAt);
	}

	private void connect(boolean resume) {
		if (!running) return;
		state = resume && !sessionId.isBlank() ? "resuming" : "connecting";
		listener.onState(state, lastError);
		String base = resume && !resumeUrl.isBlank() ? resumeUrl : DEFAULT_GATEWAY;
		String url = base + "/?v=10&encoding=json";
		http.newWebSocketBuilder()
				.buildAsync(URI.create(url), new SocketListener())
				.whenComplete((ws, error) -> {
					if (error != null) {
						lastError = "connect failed: " + error.getMessage();
						listener.onState(state, lastError);
						scheduleReconnect("connect failed");
					}
				});
	}

	private void handlePayload(JsonObject payload) {
		int op = payload.has("op") ? payload.get("op").getAsInt() : -1;
		JsonObject d = payload.has("d") && payload.get("d").isJsonObject()
				? payload.getAsJsonObject("d") : new JsonObject();
		switch (op) {
			case 10 -> {
				long interval = d.has("heartbeat_interval") ? d.get("heartbeat_interval").getAsLong() : 41_250L;
				heartbeatIntervalMs = Math.max(1_000L, interval);
				startHeartbeat();
				if (!sessionId.isBlank()) {
					sendResume();
				} else {
					sendIdentify();
				}
			}
			case 11 -> heartbeatAcked = true;
			case 1 -> sendHeartbeat();
			case 7 -> scheduleReconnect("gateway requested reconnect");
			case 9 -> {
				boolean resumable = d.isJsonPrimitive() && d.getAsBoolean();
				if (!resumable) {
					sessionId = "";
					seq = -1L;
				}
				scheduleReconnect("invalid session");
			}
			case 0 -> handleDispatch(payload, d);
			default -> {
				// OP 2/3/4/5/6/8 are not sent by Discord to clients.
			}
		}
	}

	private void handleDispatch(JsonObject payload, JsonObject d) {
		if (payload.has("s") && !payload.get("s").isJsonNull()) {
			seq = payload.get("s").getAsLong();
		}
		String type = payload.has("t") && !payload.get("t").isJsonNull()
				? payload.get("t").getAsString() : "";
		lastEventAt = System.currentTimeMillis();
		switch (type) {
			case "READY" -> {
				sessionId = d.has("session_id") ? d.get("session_id").getAsString() : "";
				resumeUrl = d.has("resume_gateway_url") ? d.get("resume_gateway_url").getAsString() : "";
				if (d.has("application") && d.get("application").isJsonObject()) {
					JsonObject app = d.getAsJsonObject("application");
					if (app.has("id")) rest.setApplicationId(app.get("id").getAsString());
				}
				if (d.has("user") && d.get("user").isJsonObject()) {
					JsonObject user = d.getAsJsonObject("user");
					botName = user.has("username") ? user.get("username").getAsString() : "";
					botId = user.has("id") ? user.get("id").getAsString() : "";
				}
				state = "connected";
				lastError = "";
				reconnectAttempt = 0;
				reconnectPending.set(false);
				listener.onReady(d);
				listener.onState(state, "");
			}
			case "RESUMED" -> {
				state = "connected";
				lastError = "";
				reconnectAttempt = 0;
				reconnectPending.set(false);
				listener.onState(state, "");
			}
			case "MESSAGE_CREATE" -> listener.onMessageCreate(d);
			case "INTERACTION_CREATE" -> listener.onInteractionCreate(d);
			default -> {
				// Presence/typing/update events are ignored.
			}
		}
	}

	private void startHeartbeat() {
		cancelHeartbeat();
		heartbeatAcked = true;
		long interval = heartbeatIntervalMs;
		try {
			heartbeatTask = scheduler.scheduleAtFixedRate(() -> {
				if (!running) return;
				if (!heartbeatAcked) {
					lastError = "heartbeat ACK timeout";
					scheduleReconnect(lastError);
					return;
				}
				sendHeartbeat();
			}, interval, interval, TimeUnit.MILLISECONDS);
		} catch (RuntimeException ignored) {
			// The scheduler is shutting down.
		}
	}

	private void cancelHeartbeat() {
		ScheduledFuture<?> task = heartbeatTask;
		heartbeatTask = null;
		if (task != null) task.cancel(false);
	}

	private void sendHeartbeat() {
		heartbeatAcked = false;
		JsonObject payload = new JsonObject();
		payload.addProperty("op", 1);
		if (seq >= 0) payload.addProperty("d", seq);
		else payload.add("d", null);
		send(payload);
	}

	private void sendIdentify() {
		JsonObject d = new JsonObject();
		d.addProperty("token", config.discordBotToken);
		d.addProperty("intents", INTENTS);
		JsonObject properties = new JsonObject();
		properties.addProperty("os", "linux");
		properties.addProperty("browser", "timesmp");
		properties.addProperty("device", "timesmp");
		d.add("properties", properties);
		JsonObject payload = new JsonObject();
		payload.addProperty("op", 2);
		payload.add("d", d);
		send(payload);
	}

	private void sendResume() {
		JsonObject d = new JsonObject();
		d.addProperty("token", config.discordBotToken);
		d.addProperty("session_id", sessionId);
		if (seq >= 0) d.addProperty("seq", seq);
		else d.add("seq", null);
		JsonObject payload = new JsonObject();
		payload.addProperty("op", 6);
		payload.add("d", d);
		send(payload);
	}

	private void send(JsonObject payload) {
		WebSocket ws = socket;
		if (ws == null) return;
		try {
			ws.sendText(GSON.toJson(payload), true);
		} catch (RuntimeException e) {
			lastError = "send failed: " + e.getMessage();
		}
	}

	private void scheduleReconnect(String reason) {
		if (!running) return;
		if (!reconnectPending.compareAndSet(false, true)) return;
		lastError = reason;
		state = "reconnecting";
		listener.onState(state, reason);
		cancelHeartbeat();
		WebSocket old = socket;
		socket = null;
		if (old != null) {
			try {
				old.abort();
			} catch (RuntimeException ignored) {
				// Already closed.
			}
		}
		int attempt = Math.min(reconnectAttempt++, 6);
		long delay = Math.min(60_000L, 1_000L << attempt);
		try {
			scheduler.schedule(() -> {
				reconnectPending.set(false);
				connect(!sessionId.isBlank());
			}, delay, TimeUnit.MILLISECONDS);
		} catch (RuntimeException ignored) {
			// The scheduler is shutting down.
		}
	}

	private final class SocketListener implements WebSocket.Listener {
		@Override
		public void onOpen(WebSocket webSocket) {
			socket = webSocket;
			textBuffer.setLength(0);
			webSocket.request(1);
		}

		@Override
		public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
			textBuffer.append(data);
			if (last) {
				String text = textBuffer.toString();
				textBuffer.setLength(0);
				try {
					JsonObject payload = JsonParser.parseString(text).getAsJsonObject();
					handlePayload(payload);
				} catch (RuntimeException e) {
					lastError = "bad gateway payload: " + e.getMessage();
				}
			}
			webSocket.request(1);
			return CompletableFuture.completedFuture(null);
		}

		@Override
		public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
			socket = null;
			if (!running) return CompletableFuture.completedFuture(null);
			if (statusCode == 4004) {
				running = false;
				state = "fatal";
				lastError = "invalid bot token (close 4004)";
				listener.onState(state, lastError);
				return CompletableFuture.completedFuture(null);
			}
			if (statusCode == 4014) {
				running = false;
				state = "fatal";
				lastError = "MESSAGE_CONTENT intent is not enabled (close 4014)";
				listener.onState(state, lastError);
				return CompletableFuture.completedFuture(null);
			}
			scheduleReconnect("gateway closed " + statusCode + (reason == null || reason.isBlank() ? "" : ": " + reason));
			return CompletableFuture.completedFuture(null);
		}

		@Override
		public void onError(WebSocket webSocket, Throwable error) {
			socket = null;
			if (!running) return;
			lastError = "gateway error: " + error.getMessage();
			scheduleReconnect(lastError);
		}
	}
}
