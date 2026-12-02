package studio.timeandtime.claimmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import studio.timeandtime.claimmap.skin.SkinRestorerService;

import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Two-way Discord bridge: game chat to a channel, channel messages into game
 * chat, plus the {@code /sb}, {@code /time} and {@code /skin} slash commands.
 *
 * <p>All game access is marshalled onto the server thread. The gateway and
 * REST calls run on daemon threads so a slow Discord API never stalls a tick.
 */
public final class DiscordBridge implements DiscordGateway.Listener {
	private static final DateTimeFormatter REAL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss xxx");
	private static final DateTimeFormatter SHORT_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

	private final ClaimMapConfig config;
	private final AccountManager accounts;
	private final EconomyManager economy;
	private final SalesTracker sales;
	private final DiscordRest rest;
	private final DiscordGateway gateway;
	private final SkinUrlGuard skinGuard;
	private final ScheduledExecutorService worker;
	private final ArrayBlockingQueue<String> outbound;
	private final Map<String, Long> skinCooldowns = new ConcurrentHashMap<>();

	private volatile String state = "disabled";
	private volatile String lastError = "";
	private volatile long lastEventAt;
	private volatile long lastDiscordToGameAt;

	public DiscordBridge(ClaimMapConfig config, AccountManager accounts, EconomyManager economy,
			SalesTracker sales) {
		this.config = config;
		this.accounts = accounts;
		this.economy = economy;
		this.sales = sales;
		this.rest = new DiscordRest(config.discordBotToken);
		this.gateway = new DiscordGateway(config, rest, this);
		this.skinGuard = new SkinUrlGuard(config.discordSkinMaxBytes, config.discordSkinAllowedHosts);
		this.outbound = new ArrayBlockingQueue<>(Math.max(1, config.discordQueueCapacity));
		this.worker = Executors.newScheduledThreadPool(2, r -> {
			Thread t = new Thread(r, "timesmp-discord");
			t.setDaemon(true);
			return t;
		});
	}

	public record Status(
			boolean enabled,
			boolean connected,
			String state,
			String guildId,
			String botName,
			String lastError,
			long lastEventAt,
			boolean gameToDiscord,
			boolean discordToGame,
			int linkedPlayers
	) {
	}

	public void register() {
		ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
			if (sender == null || !config.discordEnabled || !config.discordBridgeGameToDiscord) return;
			if (message == null || message.signedContent() == null) return;
			String text = message.signedContent();
			if (text.isBlank()) return;
			String name = sender.getScoreboardName();
			enqueue("**" + escape(name) + "** › " + escape(text));
		});
	}

	public void start() {
		if (!config.discordEnabled || config.discordBotToken.isBlank()) {
			state = "disabled";
			lastError = config.discordEnabled ? "discordBotToken is empty" : "discordEnabled=false";
			ClaimMap.LOGGER.info("[timesmp] Discord bridge disabled ({})", lastError);
			return;
		}
		if (config.discordGuildId.isBlank()) {
			state = "disabled";
			lastError = "discordGuildId is empty";
			ClaimMap.LOGGER.warn("[timesmp] Discord bridge disabled: discordGuildId is empty");
			return;
		}
		gateway.start();
		// Discord's per-channel budget is about 5 messages / 5 s; one per
		// second keeps the bridge comfortably below it.
		worker.scheduleAtFixedRate(this::pumpOutbound, 1_000, 1_000, TimeUnit.MILLISECONDS);
		ClaimMap.LOGGER.info("[timesmp] Discord bridge starting (guild {})", config.discordGuildId);
	}

	public void stop() {
		gateway.stop();
		worker.shutdownNow();
	}

	public Status status() {
		DiscordGateway.Status gatewayStatus = gateway.status();
		return new Status(gatewayStatus.enabled(), gatewayStatus.connected(), state,
				config.discordGuildId, gatewayStatus.botName(), lastError,
				lastEventAt, config.discordBridgeGameToDiscord, config.discordBridgeDiscordToGame,
				config.discordLinksById().size());
	}

	private void enqueue(String message) {
		if (!outbound.offer(message)) {
			outbound.poll();
			outbound.offer(message);
		}
	}

	private void pumpOutbound() {
		try {
			if (!"connected".equals(state)) return;
			String message = outbound.poll();
			if (message == null) return;
			rest.sendMessage(config.discordChatChannelId, message);
		} catch (RuntimeException e) {
			ClaimMap.LOGGER.warn("[timesmp] Discord outbound pump failed: {}", e.getMessage());
		}
	}

	@Override
	public void onReady(JsonObject ready) {
		lastEventAt = System.currentTimeMillis();
		state = "connected";
		lastError = "";
		String appId = rest.applicationId();
		ClaimMap.LOGGER.info("[timesmp] Discord ready as {} (app {})", gateway.status().botName(), appId);
		if (!config.discordGuildId.isBlank()) {
			rest.registerGuildCommands(config.discordGuildId, DiscordCommands.guildCommands())
					.thenAccept(result -> {
						if (result == null) {
							lastError = "register commands failed";
							ClaimMap.LOGGER.warn("[timesmp] Discord slash command registration failed");
						} else {
							ClaimMap.LOGGER.info("[timesmp] Discord slash commands registered");
						}
					});
		}
	}

	@Override
	public void onState(String state, String detail) {
		this.state = state;
		if (detail != null && !detail.isBlank()) this.lastError = detail;
		lastEventAt = System.currentTimeMillis();
	}

	@Override
	public void onMessageCreate(JsonObject event) {
		if (!config.discordEnabled || !config.discordBridgeDiscordToGame) return;
		lastEventAt = System.currentTimeMillis();
		String channel = string(event, "channel_id");
		if (!config.discordChatChannelId.isBlank() && !config.discordChatChannelId.equals(channel)) return;
		if (event.has("webhook_id")) return;
		JsonObject author = event.has("author") && event.get("author").isJsonObject()
				? event.getAsJsonObject("author") : null;
		if (author == null) return;
		if (author.has("bot") && author.get("bot").getAsBoolean()) return;
		String content = string(event, "content");
		if (content.isBlank() || content.startsWith("/")) return;
		String cleaned = cleanGameText(content, config.discordMessageMaxLength);
		if (cleaned.isBlank()) return;
		long now = System.currentTimeMillis();
		synchronized (this) {
			if (now - lastDiscordToGameAt < 1_000L) return;
			lastDiscordToGameAt = now;
		}
		String name = displayName(author);
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) return;
		server.execute(() -> server.getPlayerList().broadcastSystemMessage(
				Component.literal("§9[Discord] §f" + name + "§7: §f" + cleaned), false));
	}

	@Override
	public void onInteractionCreate(JsonObject event) {
		lastEventAt = System.currentTimeMillis();
		if (!config.discordEnabled) return;
		int type = event.has("type") ? event.get("type").getAsInt() : -1;
		if (type != 2) return;
		String guildId = string(event, "guild_id");
		if (config.discordGuildId.isBlank() || !config.discordGuildId.equals(guildId)) {
			respondEphemeral(event, "คำสั่งนี้ใช้ได้เฉพาะในเซิร์ฟเวอร์ Discord ที่กำหนด");
			return;
		}
		String channelId = string(event, "channel_id");
		if (!commandChannelAllowed(channelId)) {
			respondEphemeral(event, "ห้องนี้ไม่ได้รับอนุญาตให้ใช้คำสั่ง");
			return;
		}
		JsonObject data = event.has("data") && event.get("data").isJsonObject()
				? event.getAsJsonObject("data") : new JsonObject();
		String name = string(data, "name");
		switch (name) {
			case "sb" -> handleScoreboard(event, data);
			case "time" -> handleTime(event, data);
			case "skin" -> handleSkin(event, data);
			default -> respondEphemeral(event, "ไม่รู้จักคำสั่งนี้");
		}
	}

	private void handleScoreboard(JsonObject event, JsonObject data) {
		int page = DiscordCommands.scoreboardPage(DiscordCommands.stringOption(data, "page"));
		int limit = Math.max(5, Math.min(25, DiscordCommands.intOption(data, "limit", 10)));
		boolean hidden = DiscordCommands.boolOption(data, "hidden", false);
		defer(event, hidden);
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) {
			editOriginal(event, "เซิร์ฟเวอร์ยังไม่พร้อม", null);
			return;
		}
		server.execute(() -> {
			List<ScoreboardGui.Entry> rows = ScoreboardGui.ranking(accounts, economy, config, sales,
					page, limit);
			String currency = config.currencyName;
			StringBuilder description = new StringBuilder();
			if (rows.isEmpty()) {
				description.append("ยังไม่มีข้อมูลผู้เล่น");
			} else {
				for (int i = 0; i < rows.size(); i++) {
					ScoreboardGui.Entry row = rows.get(i);
					String value;
					if (page == ScoreboardGui.PAGE_SALES) {
						value = row.value() + " ชิ้น (" + Money.format(row.coins()) + " " + currency + ")";
					} else {
						value = ScoreboardGui.valueText(page, row, currency);
					}
					description.append('#').append(i + 1).append(" **").append(row.name())
							.append("** — ").append(value).append('\n');
				}
			}
			JsonObject embed = new JsonObject();
			embed.addProperty("title", "กระดานคะแนน: " + ScoreboardGui.pageName(page));
			embed.addProperty("description", trim(description.toString(), 4_000));
			embed.addProperty("color", pageColor(page));
			JsonObject footer = new JsonObject();
			footer.addProperty("text", "Time SMP • อัปเดต " + ZonedDateTime.now().format(SHORT_TIME));
			embed.add("footer", footer);
			JsonArray embeds = new JsonArray();
			embeds.add(embed);
			editOriginal(event, "", embeds);
		});
	}

	private void handleTime(JsonObject event, JsonObject data) {
		String filter = DiscordCommands.stringOption(data, "world").trim().toLowerCase(Locale.ROOT);
		defer(event, false);
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) {
			editOriginal(event, "เซิร์ฟเวอร์ยังไม่พร้อม", null);
			return;
		}
		server.execute(() -> {
			ZonedDateTime now = ZonedDateTime.now();
			StringBuilder description = new StringBuilder();
			int matched = 0;
			for (ServerLevel level : server.getAllLevels()) {
				String id = level.dimension().identifier().toString();
				String path = level.dimension().identifier().getPath();
				if (!filter.isEmpty() && !id.toLowerCase(Locale.ROOT).contains(filter)
						&& !path.toLowerCase(Locale.ROOT).contains(filter)) {
					continue;
				}
				matched++;
				long dayTime = level.getDefaultClockTime();
				long day = dayTime / 24_000L;
				long timeOfDay = ((dayTime % 24_000L) + 24_000L) % 24_000L;
				long hour = (timeOfDay / 1_000L + 6L) % 24L;
				long minute = (timeOfDay % 1_000L) * 60L / 1_000L;
				String phase = timeOfDay < 12_000L ? "กลางวัน" : "กลางคืน";
				description.append("**").append(path).append("**\n")
						.append("เวลาในเกม: ").append(String.format(Locale.ROOT, "%02d:%02d", hour, minute))
						.append(" (วันที่ ").append(day).append(", ").append(phase).append(")\n")
						.append("เวลาจริง: ").append(now.format(REAL_TIME)).append('\n')
						.append("ผู้เล่น: ").append(level.players().size()).append("\n\n");
			}
			if (matched == 0) {
				editOriginal(event, "ไม่พบโลกที่ตรงกับ `" + filter + "`", null);
				return;
			}
			JsonObject embed = new JsonObject();
			embed.addProperty("title", "เวลาในแต่ละโลก");
			embed.addProperty("description", trim(description.toString(), 4_000));
			embed.addProperty("color", 0x3498DB);
			JsonObject footer = new JsonObject();
			footer.addProperty("text", "ไม่แสดงพิกัดหรือจุดเกิด");
			embed.add("footer", footer);
			JsonArray embeds = new JsonArray();
			embeds.add(embed);
			editOriginal(event, "", embeds);
		});
	}

	private void handleSkin(JsonObject event, JsonObject data) {
		if (!config.discordSkinEnabled) {
			respondEphemeral(event, "คำสั่งเปลี่ยนสกินถูกปิดอยู่");
			return;
		}
		String sub = DiscordCommands.subcommand(data);
		if ("whoami".equals(sub)) {
			String linked = linkedPlayer(event);
			respondEphemeral(event, linked == null || linked.isBlank()
					? "บัญชีนี้ยังไม่ได้ผูกกับชื่อในเกม ให้แอดมินเพิ่มใน `discordPlayerLinks`"
					: "บัญชีนี้ผูกกับชื่อในเกม: **" + linked + "**");
			return;
		}
		if (!"url".equals(sub)) {
			respondEphemeral(event, "ใช้ `/skin url` หรือ `/skin whoami`");
			return;
		}
		if (!roleAllowed(event)) {
			respondEphemeral(event, "คุณไม่มี role ที่อนุญาตให้เปลี่ยนสกิน");
			return;
		}
		String linked = linkedPlayer(event);
		if (linked == null || linked.isBlank()) {
			respondEphemeral(event, "บัญชีนี้ยังไม่ได้ผูกกับชื่อในเกม ให้แอดมินเพิ่มใน `discordPlayerLinks`");
			return;
		}
		String url = DiscordCommands.stringOption(data, "url");
		if (url.isBlank()) {
			respondEphemeral(event, "กรุณาใส่ลิงก์ PNG");
			return;
		}
		String model = DiscordCommands.stringOption(data, "model");
		boolean slim = model.isBlank()
				? SkinRestorerService.isSlim(linked)
				: "alex".equalsIgnoreCase(model);
		String userId = discordUserId(event);
		long now = System.currentTimeMillis();
		long cooldownMs = Math.max(0, config.discordSkinCooldownSeconds) * 1_000L;
		Long last = skinCooldowns.get(userId);
		if (last != null && now - last < cooldownMs) {
			long wait = Math.max(1L, (cooldownMs - (now - last)) / 1_000L);
			respondEphemeral(event, "กรุณารออีก " + wait + " วินาทีก่อนเปลี่ยนสกินอีกครั้ง");
			return;
		}
		skinCooldowns.put(userId, now);
		defer(event, true);
		worker.execute(() -> {
			SkinUrlGuard.Result result = skinGuard.download(url);
			if (!result.ok()) {
				audit(userId, linked, slim, false);
				editOriginal(event, "เปลี่ยนสกินไม่สำเร็จ: " + result.error(), null);
				return;
			}
			MinecraftServer server = ClaimMap.getServer();
			if (server == null) {
				editOriginal(event, "เซิร์ฟเวอร์ยังไม่พร้อม", null);
				return;
			}
			server.execute(() -> {
				boolean applied = SkinRestorerService.applySkinBytes(linked, result.png(), slim);
				audit(userId, linked, slim, applied);
				if (applied) {
					editOriginal(event, "เปลี่ยนสกินของ **" + linked + "** สำเร็จ ("
							+ (slim ? "Alex" : "Steve") + "). "
							+ "ถ้าผู้เล่นออฟไลน์ จะมีผลตอนล็อกอินครั้งถัดไป", null);
				} else {
					editOriginal(event, "บันทึกสกินไม่สำเร็จ (ไฟล์อาจเสียหาย)", null);
				}
			});
		});
	}

	private void audit(String discordId, String player, boolean slim, boolean ok) {
		try {
			ClaimMap instance = ClaimMap.instance();
			if (instance == null || instance.audit() == null) return;
			instance.audit().write("discord:" + discordId, "discord.skin",
					Map.of("player", player, "model", slim ? "alex" : "steve", "ok", ok), "", ok);
		} catch (RuntimeException ignored) {
			// Auditing must never break the command reply.
		}
	}

	private String linkedPlayer(JsonObject event) {
		String userId = discordUserId(event);
		if (userId.isBlank()) return null;
		return config.discordLinksById().get(userId);
	}

	private String discordUserId(JsonObject event) {
		if (event.has("member") && event.get("member").isJsonObject()) {
			JsonObject member = event.getAsJsonObject("member");
			if (member.has("user") && member.get("user").isJsonObject()) {
				return string(member.getAsJsonObject("user"), "id");
			}
		}
		if (event.has("user") && event.get("user").isJsonObject()) {
			return string(event.getAsJsonObject("user"), "id");
		}
		return "";
	}

	private boolean roleAllowed(JsonObject event) {
		if (config.discordSkinRoleIds == null || config.discordSkinRoleIds.isBlank()) return true;
		Set<String> allowed = new LinkedHashSet<>();
		for (String part : config.discordSkinRoleIds.split(",")) {
			String value = part.trim();
			if (!value.isEmpty()) allowed.add(value);
		}
		if (allowed.isEmpty()) return true;
		if (!event.has("member") || !event.get("member").isJsonObject()) return false;
		JsonObject member = event.getAsJsonObject("member");
		if (!member.has("roles") || !member.get("roles").isJsonArray()) return false;
		for (JsonElement role : member.getAsJsonArray("roles")) {
			if (role.isJsonPrimitive() && allowed.contains(role.getAsString())) return true;
		}
		return false;
	}

	private boolean commandChannelAllowed(String channelId) {
		if (config.discordCommandChannelIds == null || config.discordCommandChannelIds.isBlank()) return true;
		for (String part : config.discordCommandChannelIds.split(",")) {
			if (part.trim().equals(channelId)) return true;
		}
		return false;
	}

	private void defer(JsonObject event, boolean hidden) {
		JsonObject data = new JsonObject();
		if (hidden) data.addProperty("flags", 64);
		JsonObject payload = new JsonObject();
		payload.addProperty("type", 5);
		payload.add("data", data);
		rest.interactionCallback(string(event, "id"), string(event, "token"), payload);
	}

	private void respondEphemeral(JsonObject event, String content) {
		JsonObject data = new JsonObject();
		data.addProperty("content", content);
		data.addProperty("flags", 64);
		JsonObject payload = new JsonObject();
		payload.addProperty("type", 4);
		payload.add("data", data);
		rest.interactionCallback(string(event, "id"), string(event, "token"), payload);
	}

	private void editOriginal(JsonObject event, String content, JsonArray embeds) {
		String appId = rest.applicationId();
		if (appId.isBlank()) return;
		JsonObject payload = new JsonObject();
		if (content != null && !content.isBlank()) payload.addProperty("content", content);
		if (embeds != null) payload.add("embeds", embeds);
		rest.editOriginal(appId, string(event, "token"), payload);
	}

	private static String displayName(JsonObject author) {
		String name = string(author, "global_name");
		if (name.isBlank()) name = string(author, "username");
		if (name.isBlank()) name = "Discord";
		return name.length() > 32 ? name.substring(0, 32) : name;
	}

	private static String cleanGameText(String text, int maxLength) {
		StringBuilder out = new StringBuilder(text.length());
		for (int i = 0; i < text.length() && out.length() < maxLength; i++) {
			char c = text.charAt(i);
			if (c == '\n' || c == '\r' || c == '\t') {
				out.append(' ');
			} else if (!Character.isISOControl(c)) {
				out.append(c);
			}
		}
		return out.toString().trim();
	}

	private static String escape(String text) {
		StringBuilder out = new StringBuilder(text.length() + 8);
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '*' || c == '_' || c == '~' || c == '`' || c == '|' || c == '>' || c == '\\') {
				out.append('\\');
			}
			out.append(c == '\n' || c == '\r' ? ' ' : c);
		}
		return out.toString();
	}

	private static String trim(String text, int max) {
		if (text == null) return "";
		return text.length() <= max ? text : text.substring(0, max - 1) + "…";
	}

	private static int pageColor(int page) {
		return switch (page) {
			case ScoreboardGui.PAGE_MONEY -> 0xF1C40F;
			case ScoreboardGui.PAGE_WALKED -> 0x3498DB;
			case ScoreboardGui.PAGE_SALES -> 0x9B59B6;
			default -> 0xE74C3C;
		};
	}

	private static String string(JsonObject object, String key) {
		if (object == null || !object.has(key) || object.get(key).isJsonNull()) return "";
		try {
			return object.get(key).getAsString();
		} catch (RuntimeException e) {
			return "";
		}
	}
}
