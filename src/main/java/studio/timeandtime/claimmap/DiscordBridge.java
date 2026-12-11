package studio.timeandtime.claimmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import studio.timeandtime.claimmap.skin.SkinAvatarRenderer;
import studio.timeandtime.claimmap.skin.SkinRestorerService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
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
	/** For files uploaded to Discord itself: only Discord's own CDN hosts. */
	private final SkinUrlGuard attachmentGuard;
	private final ScheduledExecutorService worker;
	private final ArrayBlockingQueue<ChatMessage> outbound;
	private final Map<String, Long> skinCooldowns = new ConcurrentHashMap<>();
	private final Map<String, CompletableFuture<Webhook>> webhookCache = new ConcurrentHashMap<>();
	private final Map<String, Long> avatarStamps = new ConcurrentHashMap<>();

	private volatile String state = "disabled";
	private volatile String lastError = "";
	private volatile long lastEventAt;
	private volatile boolean announcedStart;
	/** Recent Discord message ids, so gateway replays are not relayed twice. */
	private final Set<String> seenDiscordIds = new LinkedHashSet<>();
	/** Serializes Discord→webhook reposts so a burst keeps its original order. */
	private final Object repostLock = new Object();
	private CompletableFuture<Void> repostChain = CompletableFuture.completedFuture(null);

	public DiscordBridge(ClaimMapConfig config, AccountManager accounts, EconomyManager economy,
			SalesTracker sales) {
		this.config = config;
		this.accounts = accounts;
		this.economy = economy;
		this.sales = sales;
		this.rest = new DiscordRest(config.discordBotToken);
		this.gateway = new DiscordGateway(config, rest, this);
		this.skinGuard = new SkinUrlGuard(config.discordSkinMaxBytes, config.discordSkinAllowedHosts);
		this.attachmentGuard = new SkinUrlGuard(config.discordSkinMaxBytes,
				"cdn.discordapp.com,media.discordapp.net");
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

	/** A chat line that came from a player in game. */
	public record ChatMessage(String player, String text) {
	}

	/** A channel webhook bound to one player (name + skin avatar). */
	private record Webhook(String id, String token) {
	}

	public void register() {
		ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
			if (sender == null || !config.discordEnabled || !config.discordBridgeGameToDiscord) return;
			if (message == null || message.signedContent() == null) return;
			String text = message.signedContent();
			if (text.isBlank()) return;
			enqueue(new ChatMessage(sender.getScoreboardName(), text));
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
		if (announcedStart && !config.discordChatChannelId.isBlank()) {
			try {
				rest.sendMessage(config.discordChatChannelId, "🔴 **เซิร์ฟเวอร์กำลังปิด / รีสตาร์ท...**")
						.get(3, TimeUnit.SECONDS);
			} catch (Exception ignored) {
			}
		}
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

	private void enqueue(ChatMessage message) {
		if (!outbound.offer(message)) {
			outbound.poll();
			outbound.offer(message);
		}
	}

	private void pumpOutbound() {
		try {
			if (!"connected".equals(state)) return;
			ChatMessage message = outbound.poll();
			if (message == null) return;
			deliver(message);
		} catch (RuntimeException e) {
			ClaimMap.LOGGER.warn("[timesmp] Discord outbound pump failed: {}", e.getMessage());
		}
	}

	/**
	 * Mirrors one in-game chat line. With webhooks enabled each player gets
	 * their own webhook so the message appears under the player's name and
	 * skin; otherwise it falls back to an ordinary bot message.
	 */
	private void deliver(ChatMessage message) {
		if (!config.discordWebhookChat || config.discordChatChannelId.isBlank()) {
			sendAsBot(message);
			return;
		}
		ensureWebhook(message.player()).thenCompose(webhook -> {
			if (webhook == null) {
				return sendAsBot(message);
			}
			JsonObject payload = new JsonObject();
			payload.addProperty("content", message.text());
			payload.addProperty("username", webhookUsername(message.player()));
			JsonObject mentions = new JsonObject();
			mentions.add("parse", new JsonArray());
			payload.add("allowed_mentions", mentions);
			return rest.executeWebhook(webhook.id(), webhook.token(), payload);
		});
	}

	private CompletableFuture<JsonObject> sendAsBot(ChatMessage message) {
		return rest.sendMessage(config.discordChatChannelId,
				"**" + escape(message.player()) + "** › " + escape(message.text()));
	}

	/** Sends an anti-cheat or system alert to the main Discord chat channel. */
	public void sendAlert(String message) {
		if (!config.discordEnabled || !"connected".equals(state)) return;
		if (config.discordChatChannelId.isBlank() || message == null || message.isBlank()) return;
		rest.sendMessage(config.discordChatChannelId, stripLegacy(message));
	}

	/**
	 * Sends an anti-cheat alert to its dedicated channel ({@code discordAnticheatChannelId}),
	 * falling back to the main chat channel when that is unset. Anti-cheat notices do NOT go
	 * to the main chat channel, so ordinary chat stays clean.
	 */
	public void sendAnticheat(String message) {
		if (!config.discordEnabled || !"connected".equals(state)) return;
		if (message == null || message.isBlank()) return;
		String channel = config.discordAnticheatChannelId;
		if (channel == null || channel.isBlank()) channel = config.discordChatChannelId;
		if (channel == null || channel.isBlank()) return;
		rest.sendMessage(channel, stripLegacy(message));
	}

	/**
	 * Removes Minecraft legacy formatting codes ({@code §}-prefixed) so a chat
	 * string copied straight from the game reads cleanly in Discord instead of
	 * showing raw {@code §d}/§7 markers.
	 */
	private static String stripLegacy(String text) {
		if (text == null || text.indexOf('\u00a7') < 0) return text;
		StringBuilder out = new StringBuilder(text.length());
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (c == '\u00a7' && i + 1 < text.length()) {
				i++;
				continue;
			}
			out.append(c);
		}
		return out.toString();
	}

	private CompletableFuture<Webhook> ensureWebhook(String player) {
		if (player == null || player.isBlank()) return CompletableFuture.completedFuture(null);
		String key = player.toLowerCase(Locale.ROOT);
		CompletableFuture<Webhook> cached = webhookCache.get(key);
		if (cached != null && !(cached.isDone() && cached.getNow(null) == null)) return cached;
		CompletableFuture<Webhook> future = resolveWebhook(key, player);
		webhookCache.put(key, future);
		future.whenComplete((webhook, error) -> {
			if (webhook == null) webhookCache.remove(key, future);
		});
		return future;
	}

	private CompletableFuture<Webhook> resolveWebhook(String key, String player) {
		String channelId = config.discordChatChannelId;
		String wanted = webhookName(player);
		return rest.listChannelWebhooks(channelId).thenCompose(list -> {
			if (list != null) {
				for (JsonElement element : list) {
					if (!element.isJsonObject()) continue;
					JsonObject hook = element.getAsJsonObject();
					if (!wanted.equals(string(hook, "name"))) continue;
					String id = string(hook, "id");
					String token = string(hook, "token");
					if (id.isBlank() || token.isBlank()) continue;
					Webhook existing = new Webhook(id, token);
					return refreshAvatar(key, player, existing).thenApply(unused -> existing);
				}
			}
			return rest.createChannelWebhook(channelId, wanted).thenCompose(created -> {
				if (created == null) return CompletableFuture.completedFuture(null);
				String id = string(created, "id");
				String token = string(created, "token");
				if (id.isBlank() || token.isBlank()) return CompletableFuture.completedFuture(null);
				Webhook fresh = new Webhook(id, token);
				return refreshAvatar(key, player, fresh).thenApply(unused -> fresh);
			});
		}).exceptionally(error -> {
			ClaimMap.LOGGER.warn("[timesmp] Discord webhook setup for {} failed: {}", player, error.getMessage());
			return null;
		});
	}

	/**
	 * Uploads the player's local skin as the webhook avatar when it changes and
	 * completes only once Discord has accepted it, so the first mirrored message
	 * already carries the right picture.
	 */
	private CompletableFuture<JsonObject> refreshAvatar(String key, String player, Webhook webhook) {
		Path skin = SkinRestorerService.getSkinsDir().resolve(player.toLowerCase(Locale.ROOT) + ".png");
		long stamp = lastModified(skin);
		if (stamp < 0) return CompletableFuture.completedFuture(null);
		Long previous = avatarStamps.get(key);
		if (previous != null && previous == stamp) return CompletableFuture.completedFuture(null);
		String dataUri = SkinAvatarRenderer.faceDataUri(skin);
		if (dataUri == null) return CompletableFuture.completedFuture(null);
		avatarStamps.put(key, stamp);
		return rest.modifyWebhookAvatar(webhook.id(), dataUri).thenApply(result -> {
			if (result == null) {
				avatarStamps.remove(key);
				ClaimMap.LOGGER.warn("[timesmp] Discord webhook avatar for {} failed", player);
			} else {
				ClaimMap.LOGGER.info("[timesmp] Discord webhook avatar for {} -> ok", player);
			}
			return result;
		});
	}

	private static long lastModified(Path path) {
		try {
			return Files.getLastModifiedTime(path).toMillis();
		} catch (Exception e) {
			return -1L;
		}
	}

	private String webhookName(String player) {
		String prefix = config.discordWebhookNamePrefix == null ? "" : config.discordWebhookNamePrefix.trim();
		String name = prefix.isEmpty() ? player : prefix + ": " + player;
		if (name.length() > 80) name = name.substring(0, 80);
		return name;
	}

	/** The name shown on the message itself (without the channel-unique prefix). */
	private static String webhookUsername(String player) {
		String name = player == null ? "" : player.trim();
		if (name.isEmpty()) name = "Player";
		return name.length() > 80 ? name.substring(0, 80) : name;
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
		if (!announcedStart && !config.discordChatChannelId.isBlank()) {
			announcedStart = true;
			if (config.discordWebhookChat && config.discordRepostAsPlayer) {
				repostPendingMessages().whenComplete((count, err) ->
						rest.sendMessage(config.discordChatChannelId, "🟢 **เซิร์ฟเวอร์เปิดให้บริการแล้ว!**"));
			} else {
				rest.sendMessage(config.discordChatChannelId, "🟢 **เซิร์ฟเวอร์เปิดให้บริการแล้ว!**");
			}
		}
	}

	/**
	 * Retroactively converts recent unconverted user messages in the chat channel
	 * (e.g. sent while the server was offline) into player webhook messages.
	 */
	private CompletableFuture<Integer> repostPendingMessages() {
		String channel = config.discordChatChannelId;
		if (channel.isBlank()) return CompletableFuture.completedFuture(0);
		Map<String, String> links = config.discordLinksById();
		if (links.isEmpty()) return CompletableFuture.completedFuture(0);
		return rest.getChannelMessages(channel, 50).thenCompose(messages -> {
			if (messages == null || messages.isEmpty()) return CompletableFuture.completedFuture(0);
			List<JsonObject> pending = new ArrayList<>();
			// Iterate oldest -> newest so reposted messages keep chronological order.
			for (int i = messages.size() - 1; i >= 0; i--) {
				JsonElement el = messages.get(i);
				if (!el.isJsonObject()) continue;
				JsonObject msg = el.getAsJsonObject();
				if (msg.has("webhook_id")) continue;
				JsonObject author = msg.has("author") && msg.get("author").isJsonObject()
						? msg.getAsJsonObject("author") : null;
				if (author == null) continue;
				if (author.has("bot") && author.get("bot").getAsBoolean()) continue;
				if (hasNonTextContent(msg)) continue;
				String authorId = string(author, "id");
				String linked = authorId.isBlank() ? null : links.get(authorId);
				if (linked == null || linked.isBlank()) continue;
				String content = string(msg, "content");
				if (content.isBlank() || content.startsWith("/")) continue;
				String cleaned = cleanGameText(content, config.discordMessageMaxLength);
				if (cleaned.isBlank()) continue;
				pending.add(msg);
			}
			if (pending.isEmpty()) return CompletableFuture.completedFuture(0);
			CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
			for (JsonObject msg : pending) {
				String messageId = string(msg, "id");
				String authorId = string(msg.getAsJsonObject("author"), "id");
				String mcName = links.get(authorId);
				String cleaned = cleanGameText(string(msg, "content"), config.discordMessageMaxLength);
				chain = chain.thenCompose(done -> rest.deleteMessage(channel, messageId).thenCompose(deleted -> {
					if (deleted == null) return CompletableFuture.completedFuture(done);
					return ensureWebhook(mcName).thenCompose(webhook -> {
						if (webhook == null) return CompletableFuture.completedFuture(done);
						JsonObject payload = new JsonObject();
						payload.addProperty("content", cleaned);
						payload.addProperty("username", webhookUsername(mcName));
						JsonObject mentions = new JsonObject();
						mentions.add("parse", new JsonArray());
						payload.add("allowed_mentions", mentions);
						return rest.executeWebhook(webhook.id(), webhook.token(), payload)
								.thenApply(res -> res != null ? done + 1 : done);
					});
				}));
			}
			return chain.whenComplete((count, err) -> {
				if (count != null && count > 0) {
					ClaimMap.LOGGER.info("[timesmp] Retroactively converted {} pending Discord message(s)", count);
				}
			});
		}).exceptionally(err -> {
			ClaimMap.LOGGER.warn("[timesmp] Retroactive Discord message conversion failed: {}", err.getMessage());
			return 0;
		});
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
		String messageId = string(event, "id");
		if (!markSeen(messageId)) return;
		if (hasNonTextContent(event)) {
			rejectNonTextMessage(event, channel, author);
			return;
		}
		String content = string(event, "content");
		if (content.isBlank() || content.startsWith("/")) return;
		String cleaned = cleanGameText(content, config.discordMessageMaxLength);
		if (cleaned.isBlank()) return;
		// Every message is relayed, in arrival order; there is deliberately no
		// time-based drop here (it used to silently swallow messages typed
		// within a second of each other, so they were never converted/reposted).
		// Prefer the linked in-game name so players see a name they recognise.
		String authorId = string(author, "id");
		String linked = authorId.isBlank() ? null : config.discordLinksById().get(authorId);
		final String name = linked != null && !linked.isBlank() ? linked : displayName(author);
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) return;
		// Rendered exactly like a normal player chat line ("<name> message")
		// so Discord messages are indistinguishable in game.
		server.execute(() -> server.getPlayerList().broadcastSystemMessage(
				Component.translatable("chat.type.text",
						Component.literal(name), Component.literal(cleaned)), false));

		// Hide the raw Discord message and repost it through the player's own
		// webhook so the channel reads as if it were in-game chat (name+skin).
		// Needs Manage Messages; if the delete is denied the message is left
		// exactly as the user typed it, so nothing is ever lost.
		if (linked != null && !linked.isBlank() && config.discordWebhookChat && config.discordRepostAsPlayer) {
			// Serialize the delete+repost steps so a burst typed in Discord is
			// converted in the same order it was sent; earlier messages are never
			// skipped or reordered.
			repostInOrder(linked, channel, messageId, cleaned);
		}
	}

	/**
	 * Remembers a Discord message id so a gateway replay after a reconnect is
	 * not relayed to game twice. Keeps the most recent 1000 ids.
	 */
	private boolean markSeen(String messageId) {
		if (messageId == null || messageId.isBlank()) return true;
		synchronized (seenDiscordIds) {
			if (!seenDiscordIds.add(messageId)) return false;
			if (seenDiscordIds.size() > 1000) {
				java.util.Iterator<String> it = seenDiscordIds.iterator();
				if (it.hasNext()) {
					it.next();
					it.remove();
				}
			}
			return true;
		}
	}

	/** Runs one delete+repost step after the previous one, preserving order. */
	private void repostInOrder(String mcName, String channel, String messageId, String cleaned) {
		synchronized (repostLock) {
			repostChain = repostChain.exceptionally(error -> null)
					.thenCompose(ignored -> deleteAndRepost(mcName, channel, messageId, cleaned));
		}
	}

	/** Deletes the raw Discord message and reposts it through the player's webhook. */
	private CompletableFuture<Void> deleteAndRepost(String mcName, String channel, String messageId,
			String cleaned) {
		return rest.deleteMessage(channel, messageId).thenCompose(deleted -> {
			if (deleted == null) return CompletableFuture.completedFuture(null);
			return ensureWebhook(mcName).thenCompose(webhook -> {
				if (webhook == null) return CompletableFuture.completedFuture(null);
				JsonObject payload = new JsonObject();
				payload.addProperty("content", cleaned);
				payload.addProperty("username", webhookUsername(mcName));
				JsonObject mentions = new JsonObject();
				mentions.add("parse", new JsonArray());
				payload.add("allowed_mentions", mentions);
				return rest.executeWebhook(webhook.id(), webhook.token(), payload)
						.thenApply(result -> (Void) null);
			});
		});
	}

	/** True when the message carries files/images/stickers instead of plain text. */
	private static boolean hasNonTextContent(JsonObject event) {
		if (event.has("attachments") && event.get("attachments").isJsonArray()
				&& event.getAsJsonArray("attachments").size() > 0) {
			return true;
		}
		return event.has("sticker_items") && event.get("sticker_items").isJsonArray()
				&& event.getAsJsonArray("sticker_items").size() > 0;
	}

	/**
	 * The chat channel only mirrors text. Delete any image/file message (needs
	 * Manage Messages) and tell the sender that attachments are not supported.
	 * The notice is removed again after a few seconds to keep the channel clean.
	 */
	private void rejectNonTextMessage(JsonObject event, String channel, JsonObject author) {
		String messageId = string(event, "id");
		String authorId = string(author, "id");
		String who = authorId.isBlank() ? "**" + displayName(author) + "**" : "<@" + authorId + ">";
		String notice = who + " ห้องนี้รองรับเฉพาะข้อความ ไม่รองรับรูปภาพหรือไฟล์";
		rest.deleteMessage(channel, messageId).whenComplete((deleted, error) ->
				rest.sendNotice(channel, notice, authorId).thenAccept(sent -> {
					if (sent == null) return;
					String noticeId = string(sent, "id");
					if (noticeId.isBlank()) return;
					try {
						worker.schedule(() -> rest.deleteMessage(channel, noticeId),
								10, TimeUnit.SECONDS);
					} catch (RuntimeException ignored) {
						// Worker may be shutting down; leaving the notice is fine.
					}
				}));
	}

	@Override
	public void onInteractionCreate(JsonObject event) {
		lastEventAt = System.currentTimeMillis();
		if (!config.discordEnabled) return;
		int type = event.has("type") ? event.get("type").getAsInt() : -1;
		if (type == 4) {
			handleAutocomplete(event);
			return;
		}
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
		ClaimMap.LOGGER.info("[timesmp] Discord interaction '{}' guild={} channel={} eventAppId={} "
						+ "restAppId={} tokenLen={}", name, guildId, channelId,
				string(event, "application_id"), rest.applicationId(), string(event, "token").length());
		switch (name) {
			case "sb" -> handleScoreboard(event, data);
			case "time" -> handleTime(event, data);
			case "skin" -> handleSkin(event, data);
			case "m" -> handleMoney(event, data);
			case "pay" -> handlePay(event, data);
			case "order" -> handleOrders(event, data);
			case "uploadimage" -> handleUploadImage(event, data);
			case "myimages" -> handleMyImages(event);
			case "deleteimage" -> handleDeleteImage(event, data);
			case "help" -> handleHelp(event, data);
			default -> respondEphemeral(event, "ไม่รู้จักคำสั่งนี้");
		}
	}

	/**
	 * Answers a Discord autocomplete request (interaction type 4). Used by
	 * {@code /pay} so the player option lists the whitelist names, and by
	 * {@code /order id} so the id option lists open order ids.
	 */
	private void handleAutocomplete(JsonObject event) {
		JsonObject data = event.has("data") && event.get("data").isJsonObject()
				? event.getAsJsonObject("data") : new JsonObject();
		String command = string(data, "name");
		if ("order".equals(command)) {
			autocompleteOrder(event, data);
			return;
		}
		if (!"pay".equals(command)) {
			respondAutocomplete(event, new JsonArray());
			return;
		}
		String focused = focusedOptionValue(data, "player");
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) {
			respondAutocomplete(event, new JsonArray());
			return;
		}
		server.execute(() -> {
			String needle = focused == null ? "" : focused.toLowerCase(Locale.ROOT);
			JsonArray choices = new JsonArray();
			for (String name : TWhiteCommand.whitelistNames(server)) {
				if (choices.size() >= 25) break; // Discord caps autocomplete at 25
				if (!needle.isEmpty() && !name.toLowerCase(Locale.ROOT).startsWith(needle)) continue;
				JsonObject choice = new JsonObject();
				choice.addProperty("name", name);
				choice.addProperty("value", name);
				choices.add(choice);
			}
			respondAutocomplete(event, choices);
		});
	}

	/** `/order id` autocomplete: lists the ids of currently OPEN orders. */
	private void autocompleteOrder(JsonObject event, JsonObject data) {
		String focused = focusedOptionValue(data, "id");
		ClaimMap cm = ClaimMap.instance();
		OrderManager mgr = cm == null ? null : cm.orders();
		if (mgr == null || mgr.isDisabled()) {
			respondAutocomplete(event, new JsonArray());
			return;
		}
		String needle = focused == null ? "" : focused.toLowerCase(Locale.ROOT);
		JsonArray choices = new JsonArray();
		for (OrderManager.Order o : mgr.openOrders()) {
			if (choices.size() >= 25) break; // Discord caps autocomplete at 25
			if (!needle.isEmpty() && !o.id.toLowerCase(Locale.ROOT).startsWith(needle)) continue;
			String label = o.label == null || o.label.isBlank() ? o.itemId : o.label;
			String shown = o.id + " — " + label + " x" + o.count;
			if (shown.length() > 100) shown = shown.substring(0, 100);
			JsonObject choice = new JsonObject();
			choice.addProperty("name", shown);
			choice.addProperty("value", o.id);
			choices.add(choice);
		}
		respondAutocomplete(event, choices);
	}

	/** Value currently typed into the focused option, or "" when unknown. */
	private static String focusedOptionValue(JsonObject data, String optionName) {
		if (!data.has("options") || !data.get("options").isJsonArray()) return "";
		for (JsonElement element : data.getAsJsonArray("options")) {
			if (!element.isJsonObject()) continue;
			JsonObject option = element.getAsJsonObject();
			if (!optionName.equals(string(option, "name"))) continue;
			if (option.has("focused") && option.get("focused").getAsBoolean()) {
				return option.has("value") ? option.get("value").getAsString() : "";
			}
		}
		return "";
	}

	private void respondAutocomplete(JsonObject event, JsonArray choices) {
		JsonObject data = new JsonObject();
		data.add("choices", choices);
		JsonObject payload = new JsonObject();
		payload.addProperty("type", 8); // APPLICATION_COMMAND_AUTOCOMPLETE_RESULT
		payload.add("data", data);
		rest.interactionCallback(string(event, "id"), string(event, "token"), payload);
	}

	private void handleScoreboard(JsonObject event, JsonObject data) {
		int page = DiscordCommands.scoreboardPage(DiscordCommands.stringOption(data, "page"));
		int limit = Math.max(5, Math.min(25, DiscordCommands.intOption(data, "limit", 10)));
		// Replies are always ephemeral: only the player who ran the command sees them.
		defer(event, true);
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
					} else if (page == ScoreboardGui.PAGE_PLAYTIME) {
						value = studio.timeandtime.claimmap.status.PlaytimeStore.formatThai(row.value());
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
		// Ephemeral: /time output stays visible only to the asking player.
		defer(event, true);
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

	private void handleMoney(JsonObject event, JsonObject data) {
		String linked = linkedPlayer(event);
		if (linked == null || linked.isBlank()) {
			respondEphemeral(event, "บัญชีนี้ยังไม่ได้ผูกกับชื่อในเกม ให้แอดมินเพิ่มใน `discordPlayerLinks`");
			return;
		}
		defer(event, true);
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) {
			editOriginal(event, "เซิร์ฟเวอร์ยังไม่พร้อม", null);
			return;
		}
		server.execute(() -> {
			if (economy.isDisabled()) {
				editOriginal(event, "ระบบเงินถูกปิดชั่วคราว", null);
				return;
			}
			Optional<UUID> uuid = accounts.anyUuidOf(linked);
			if (uuid.isEmpty()) {
				editOriginal(event, "ไม่พบบัญชีในเกมของ **" + linked + "**", null);
				return;
			}
			editOriginal(event, "ยอดเงินของ **" + linked + "**: "
					+ Money.format(economy.balance(uuid.get())) + " " + config.currencyName, null);
		});
	}

	private void handlePay(JsonObject event, JsonObject data) {
		String linked = linkedPlayer(event);
		if (linked == null || linked.isBlank()) {
			respondEphemeral(event, "บัญชีนี้ยังไม่ได้ผูกกับชื่อในเกม ให้แอดมินเพิ่มใน `discordPlayerLinks`");
			return;
		}
		String targetName = DiscordCommands.stringOption(data, "player").trim();
		if (targetName.isBlank()) {
			respondEphemeral(event, "กรุณาระบุชื่อผู้เล่นปลายทาง");
			return;
		}
		Long amount = Money.parseOrNull(DiscordCommands.stringOption(data, "amount"));
		if (amount == null || amount < 1 || amount > EconomyManager.MAX_MONEY) {
			respondEphemeral(event, "จํานวนเงินไม่ถูกต้อง (ใส่ทศนิยมได้ 2 ตําแหน่ง เช่น 12.34)");
			return;
		}
		final String target = targetName;
		final long amountUnits = amount;
		final String userId = discordUserId(event);
		defer(event, true);
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) {
			editOriginal(event, "เซิร์ฟเวอร์ยังไม่พร้อม", null);
			return;
		}
		server.execute(() -> {
			if (economy.isDisabled()) {
				editOriginal(event, "ระบบเงินถูกปิดชั่วคราว", null);
				return;
			}
			Optional<UUID> from = accounts.anyUuidOf(linked);
			if (from.isEmpty()) {
				editOriginal(event, "ไม่พบบัญชีในเกมของ **" + linked + "**", null);
				return;
			}
			if (target.equalsIgnoreCase(linked)) {
				editOriginal(event, "โอนให้ตัวเองไม่ได้", null);
				return;
			}
			Optional<UUID> to = accounts.uuidOf(target);
			if (to.isEmpty()) {
				editOriginal(event, "ไม่พบผู้เล่นชื่อนี้ (ต้องเข้าเกมและตั้งรหัสก่อน)", null);
				return;
			}
			if (!config.isAllowed(target)) {
				editOriginal(event, "ชื่อนี้ไม่อยู่ในรายชื่อผู้เล่น", null);
				return;
			}
			economy.ensureAccount(from.get());
			TxResult result = economy.transfer(from.get(), to.get(), amountUnits, "discord-pay", "");
			String message = switch (result) {
				case OK -> "โอน " + Money.format(amountUnits) + " " + config.currencyName
						+ " ให้ **" + target + "** แล้ว (คงเหลือ "
						+ Money.format(economy.balance(from.get())) + ")";
				case INSUFFICIENT -> "ยอดเงินไม่พอ";
				case FROZEN -> "บัญชีนี้ถูกระงับการโอน";
				case NO_ACCOUNT -> "ผู้รับยังไม่เคยเข้าเกม";
				case SAME_ACCOUNT -> "โอนให้ตัวเองไม่ได้";
				case INVALID_AMOUNT -> "จํานวนเงินไม่ถูกต้อง";
				default -> "โอนเงินไม่สําเร็จ กรุณาลองใหม่";
			};
			editOriginal(event, message, null);
			auditPay(userId, linked, target, amountUnits, result == TxResult.OK);
			if (result == TxResult.OK) {
				MinecraftServer srv = ClaimMap.getServer();
				if (srv != null) {
					srv.execute(() -> {
						ServerPlayer recipient = srv.getPlayerList().getPlayer(to.get());
						if (recipient != null) {
							recipient.sendSystemMessage(Component.literal("§a[โอนเงิน] §fได้รับเงิน §e"
									+ Money.format(amountUnits) + " " + config.currencyName
									+ " §fจาก §b" + linked + " §9(Discord)"
									+ " §7(คงเหลือ §a" + Money.format(economy.balance(to.get())) + "§7)"));
						}
					});
				}
			}
		});
	}

	private void handleOrders(JsonObject event, JsonObject data) {
		ClaimMap cm = ClaimMap.instance();
		OrderManager mgr = cm == null ? null : cm.orders();
		if (mgr == null || mgr.isDisabled()) {
			respondEphemeral(event, "ระบบออเดอร์ยังไม่พร้อมใช้งาน");
			return;
		}
		String sub = DiscordCommands.subcommand(data);
		final String linked = linkedPlayer(event);
		final String requestedId = DiscordCommands.stringOption(data, "id").trim();
		defer(event, true);
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) {
			editOriginal(event, "เซิร์ฟเวอร์ยังไม่พร้อม", null);
			return;
		}
		server.execute(() -> {
			String currency = config.currencyName;
			if ("id".equals(sub)) {
				OrderManager.Order o = mgr.find(requestedId);
				if (o == null) {
					editOriginal(event, "ไม่พบออเดอร์รหัส `" + requestedId + "`", null);
					return;
				}
				editOriginal(event, renderOrders("ออเดอร์ " + o.id, List.of(o), currency), null);
				return;
			}
			if ("mine".equals(sub)) {
				if (linked == null || linked.isBlank()) {
					editOriginal(event, "บัญชีนี้ยังไม่ได้ผูกกับชื่อในเกม ให้แอดมินเพิ่มใน `discordPlayerLinks`", null);
					return;
				}
				Optional<UUID> uuid = accounts.anyUuidOf(linked);
				if (uuid.isEmpty()) {
					editOriginal(event, "ไม่พบบัญชีในเกมของ **" + linked + "**", null);
					return;
				}
				editOriginal(event, renderOrders("ออเดอร์ของ " + linked, mgr.byBuyer(uuid.get().toString()), currency), null);
				return;
			}
			editOriginal(event, renderOrders("ออเดอร์ที่เปิดอยู่", mgr.openOrders(), currency), null);
		});
	}

	/** Read-only text render of at most 10 orders for a Discord reply. */
	private static String renderOrders(String title, List<OrderManager.Order> orders, String currency) {
		StringBuilder out = new StringBuilder();
		out.append("**").append(title).append("** (").append(orders.size()).append(" ใบ)\n");
		int shown = 0;
		for (OrderManager.Order o : orders) {
			if (shown++ >= 10) {
				out.append("… และอีก ").append(orders.size() - 10).append(" ใบ\n");
				break;
			}
			out.append("• `").append(o.id).append("` **").append(o.label).append("** x").append(o.count)
					.append(" — ").append(Money.format(o.price)).append(' ').append(currency)
					.append("/ชิ้น (รวม ").append(Money.format(o.total())).append(") · ผู้ลง ").append(o.buyerName)
					.append(" · สถานะ ").append(o.status).append('\n');
		}
		if (orders.isEmpty()) out.append("_(ว่าง)_\n");
		out.append("อ่านอย่างเดียว — ลงออเดอร์/ส่งของทําในเกมด้วย `/order`");
		return out.toString();
	}

	private void handleMyImages(JsonObject event) {
		defer(event, true);
		String channelId = string(event, "channel_id");
		if (!config.discordImageChannelId.isBlank() && !config.discordImageChannelId.equals(channelId)) {
			editOriginal(event, "กรุณาใช้คำสั่ง `/myimages` ในห้อง <#" + config.discordImageChannelId + "> เท่านั้น", null);
			return;
		}
		String userId = discordUserId(event);
		String linked = userId.isBlank() ? null : config.discordLinksById().get(userId);
		if (linked == null || linked.isBlank()) {
			editOriginal(event, "บัญชี Discord ของคุณยังไม่ได้เชื่อมกับบัญชีในเกม", null);
			return;
		}
		Optional<UUID> uuidOpt = accounts.anyUuidOf(linked);
		if (uuidOpt.isEmpty()) {
			editOriginal(event, "ไม่พบบัญชีในเกมของ **" + linked + "**", null);
			return;
		}
		var store = ClaimMap.images();
		if (store == null) {
			editOriginal(event, "ระบบรูปภาพยังไม่พร้อมใช้งาน", null);
			return;
		}
		var list = store.listOwned(uuidOpt.get());
		if (list.isEmpty()) {
			editOriginal(event, "คุณยังไม่มีรูปภาพในบัญชี (ใช้ `/uploadimage` เพื่ออัปโหลด)", null);
			return;
		}
		StringBuilder sb = new StringBuilder("**รายการรูปภาพของ " + linked + " (" + list.size() + "/"
				+ studio.timeandtime.claimmap.image.ImageStore.MAX_PER_PLAYER + ")**\n");
		for (var m : list) {
			sb.append("• **#").append(m.id()).append("** — ขนาด `").append(m.tilesW()).append("×").append(m.tilesH())
					.append("` — รับในเกม: `/img get ").append(m.id()).append("` | ลบ: `/deleteimage id:").append(m.id()).append("`\n");
		}
		sb.append("\nพิมพ์ `/deleteimage id:all` เพื่อลบรูปทั้งหมด");
		String appId = rest.applicationId();
		String token = string(event, "token");
		if (appId.isBlank() || token.isBlank()) {
			editOriginal(event, sb.toString(), null);
			return;
		}
		final String contentText = sb.toString();
		worker.execute(() -> {
			try {
				var utf8 = java.nio.charset.StandardCharsets.UTF_8;
				var client = java.net.http.HttpClient.newBuilder()
						.connectTimeout(java.time.Duration.ofSeconds(15))
						.build();
				// Discord allows up to 10 embeds/files per message; send in batches of 10 so all 20 images are shown!
				int batchNum = 0;
				for (int start = 0; start < list.size(); start += 10) {
					int end = Math.min(list.size(), start + 10);
					String boundary = "----TimeSmpBoundary" + System.nanoTime();
					JsonObject payload = new JsonObject();
					if (batchNum == 0) {
						payload.addProperty("content", contentText);
					} else {
						payload.addProperty("content", "**รูปตัวอย่างเพิ่มเติม (" + (start + 1) + "–" + end + ")**");
						payload.addProperty("flags", 64); // Ephemeral follow-up
					}
					JsonArray embeds = new JsonArray();
					var attachedFiles = new java.util.ArrayList<java.util.AbstractMap.SimpleEntry<String, byte[]>>();
					for (int i = start; i < end; i++) {
						var m = list.get(i);
						java.nio.file.Path imgPath = store.imagePath(uuidOpt.get(), m.id());
						if (!java.nio.file.Files.isRegularFile(imgPath)) continue;
						byte[] bytes = java.nio.file.Files.readAllBytes(imgPath);
						String fname = "img_" + m.id() + ".png";
						attachedFiles.add(new java.util.AbstractMap.SimpleEntry<>(fname, bytes));
						JsonObject emb = new JsonObject();
						emb.addProperty("title", "รูป #" + m.id() + " (" + m.tilesW() + "×" + m.tilesH() + ")");
						emb.addProperty("description", "รับในเกม: `/img get " + m.id() + "` | ลบ: `/deleteimage id:" + m.id() + "`");
						emb.addProperty("color", 0xF5A623);
						JsonObject imgObj = new JsonObject();
						imgObj.addProperty("url", "attachment://" + fname);
						emb.add("image", imgObj);
						embeds.add(emb);
					}
					if (attachedFiles.isEmpty()) {
						if (batchNum == 0) editOriginal(event, contentText, null);
						batchNum++;
						continue;
					}
					payload.add("embeds", embeds);
					var baos = new java.io.ByteArrayOutputStream();
					baos.write(("--" + boundary + "\r\n").getBytes(utf8));
					baos.write("Content-Disposition: form-data; name=\"payload_json\"\r\n".getBytes(utf8));
					baos.write("Content-Type: application/json\r\n\r\n".getBytes(utf8));
					baos.write(payload.toString().getBytes(utf8));
					baos.write("\r\n".getBytes(utf8));
					for (int i = 0; i < attachedFiles.size(); i++) {
						var entry = attachedFiles.get(i);
						baos.write(("--" + boundary + "\r\n").getBytes(utf8));
						baos.write(("Content-Disposition: form-data; name=\"files[" + i + "]\"; filename=\"" + entry.getKey() + "\"\r\n").getBytes(utf8));
						baos.write("Content-Type: image/png\r\n\r\n".getBytes(utf8));
						baos.write(entry.getValue());
						baos.write("\r\n".getBytes(utf8));
					}
					baos.write(("--" + boundary + "--\r\n").getBytes(utf8));
					String url = batchNum == 0
							? "https://discord.com/api/v10/webhooks/" + appId + "/" + token + "/messages/@original"
							: "https://discord.com/api/v10/webhooks/" + appId + "/" + token;
					String method = batchNum == 0 ? "PATCH" : "POST";
					var req = java.net.http.HttpRequest.newBuilder()
							.uri(java.net.URI.create(url))
							.timeout(java.time.Duration.ofSeconds(25))
							.header("Content-Type", "multipart/form-data; boundary=" + boundary)
							.method(method, java.net.http.HttpRequest.BodyPublishers.ofByteArray(baos.toByteArray()))
							.build();
					var resp = client.send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
					if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
						ClaimMap.LOGGER.warn("[timesmp] Discord /myimages batch {} failed HTTP {}: {}", batchNum, resp.statusCode(), resp.body());
						if (batchNum == 0) editOriginal(event, contentText, null);
					}
					batchNum++;
				}
			} catch (Exception e) {
				ClaimMap.LOGGER.warn("[timesmp] Discord /myimages preview error: {}", e.toString());
				editOriginal(event, contentText, null);
			}
		});
	}

	private void handleDeleteImage(JsonObject event, JsonObject data) {
		defer(event, true);
		String channelId = string(event, "channel_id");
		if (!config.discordImageChannelId.isBlank() && !config.discordImageChannelId.equals(channelId)) {
			editOriginal(event, "กรุณาใช้คำสั่ง `/deleteimage` ในห้อง <#" + config.discordImageChannelId + "> เท่านั้น", null);
			return;
		}
		String userId = discordUserId(event);
		String linked = userId.isBlank() ? null : config.discordLinksById().get(userId);
		if (linked == null || linked.isBlank()) {
			editOriginal(event, "บัญชี Discord ของคุณยังไม่ได้เชื่อมกับบัญชีในเกม", null);
			return;
		}
		Optional<UUID> uuidOpt = accounts.anyUuidOf(linked);
		if (uuidOpt.isEmpty()) {
			editOriginal(event, "ไม่พบบัญชีในเกมของ **" + linked + "**", null);
			return;
		}
		var store = ClaimMap.images();
		if (store == null) {
			editOriginal(event, "ระบบรูปภาพยังไม่พร้อมใช้งาน", null);
			return;
		}
		String raw = DiscordCommands.stringOption(data, "id");
		if (raw == null || raw.isBlank()) {
			editOriginal(event, "กรุณาระบุเลขรูป เช่น `1` หรือ `all`", null);
			return;
		}
		UUID owner = uuidOpt.get();
		if (raw.trim().equalsIgnoreCase("all")) {
			var list = store.listOwned(owner);
			int removed = 0;
			for (var m : list) {
				if (store.deleteOwned(m.id(), owner)) removed++;
			}
			editOriginal(event, removed > 0
					? "ลบรูปภาพทั้งหมด **" + removed + " รูป** ออกจากบัญชีของคุณแล้ว"
					: "คุณไม่มีรูปภาพในบัญชี", null);
			return;
		}
		int id;
		try {
			id = Integer.parseInt(raw.trim().replace("#", ""));
		} catch (NumberFormatException e) {
			editOriginal(event, "เลขรูปไม่ถูกต้อง กรุณาใส่ตัวเลข เช่น `1` หรือ `all`", null);
			return;
		}
		if (store.deleteOwned(id, owner)) {
			editOriginal(event, "ลบรูป **#" + id + "** ออกจากบัญชีของคุณแล้ว", null);
		} else {
			editOriginal(event, "ไม่พบรูป **#" + id + "** ในบัญชีของคุณ (ไม่สามารถลบรูปของคนอื่นได้)", null);
		}
	}

	private void handleUploadImage(JsonObject event, JsonObject data) {
		defer(event, true); // Ephemeral: ONLY the uploader sees the response!
		String channelId = string(event, "channel_id");
		if (!config.discordImageChannelId.isBlank() && !config.discordImageChannelId.equals(channelId)) {
			editOriginal(event, "กรุณาใช้คำสั่ง `/uploadimage` ในห้อง <#" + config.discordImageChannelId + "> เท่านั้น", null);
			return;
		}
		String userId = discordUserId(event);
		String linked = userId.isBlank() ? null : config.discordLinksById().get(userId);
		if (linked == null || linked.isBlank()) {
			editOriginal(event, "บัญชี Discord ของคุณยังไม่ได้เชื่อมกับบัญชีในเกม", null);
			return;
		}
		Optional<UUID> uuidOpt = accounts.anyUuidOf(linked);
		if (uuidOpt.isEmpty()) {
			editOriginal(event, "ไม่พบบัญชีในเกมของ **" + linked + "**", null);
			return;
		}
		var store = ClaimMap.images();
		if (store == null) {
			editOriginal(event, "ระบบรูปภาพยังไม่พร้อมใช้งาน", null);
			return;
		}
		String fileId = DiscordCommands.stringOption(data, "file");
		String sizeStr = DiscordCommands.stringOption(data, "size");
		int tw = 1, th = 1;
		if (sizeStr != null && sizeStr.contains("x")) {
			String[] parts = sizeStr.split("x", 2);
			try {
				tw = Math.max(1, Math.min(4, Integer.parseInt(parts[0].trim())));
				th = Math.max(1, Math.min(4, Integer.parseInt(parts[1].trim())));
			} catch (NumberFormatException ignored) {
			}
		}
		String url = null;
		if (data.has("resolved") && data.get("resolved").isJsonObject()) {
			JsonObject res = data.getAsJsonObject("resolved");
			if (res.has("attachments") && res.get("attachments").isJsonObject()) {
				JsonObject atts = res.getAsJsonObject("attachments");
				if (fileId != null && atts.has(fileId) && atts.get(fileId).isJsonObject()) {
					url = string(atts.getAsJsonObject(fileId), "url");
				}
			}
		}
		if (url == null || url.isBlank()) {
			editOriginal(event, "ไม่พบไฟล์รูปที่แนบมา กรุณาลองใหม่", null);
			return;
		}
		final String dlUrl = url;
		final int fTw = tw, fTh = th;
		final UUID ownerUuid = uuidOpt.get();
		worker.execute(() -> {
			try {
				var client = java.net.http.HttpClient.newBuilder()
						.connectTimeout(java.time.Duration.ofSeconds(10))
						.followRedirects(java.net.http.HttpClient.Redirect.NORMAL)
						.build();
				var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(dlUrl))
						.timeout(java.time.Duration.ofSeconds(20))
						.header("User-Agent", "TimeSMP-Server/1.0")
						.GET().build();
				var resp = client.send(req, java.net.http.HttpResponse.BodyHandlers.ofByteArray());
				if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
					editOriginal(event, "ดาวน์โหลดรูปไม่สำเร็จ (HTTP " + resp.statusCode() + ")", null);
					return;
				}
				var meta = store.store(ownerUuid, linked, resp.body(), fTw, fTh);
				editOriginal(event, "✅ อัปโหลดรูปส่วนตัว **#" + meta.id() + "** (ขนาด **"
						+ meta.tilesW() + "×" + meta.tilesH() + "**) สำหรับ **" + linked + "** สำเร็จ!\n"
						+ "พิมพ์ `/img get " + meta.id() + "` ในเกมเพื่อรับ (ค่าสร้าง **10,000 " + config.currencyName + "**)\n"
						+ "_หมายเหตุ: รูปนี้ผูกกับบัญชีคุณเท่านั้น คนอื่นไม่สามารถดึงไปใช้ได้_", null);
			} catch (Exception e) {
				editOriginal(event, "อัปโหลดรูปไม่สำเร็จ: " + e.getMessage(), null);
			}
		});
	}

	private void auditPay(String discordId, String from, String to, long amount, boolean ok) {
		try {
			ClaimMap instance = ClaimMap.instance();
			if (instance == null || instance.audit() == null) return;
			instance.audit().write("discord:" + discordId, "discord.pay",
					Map.of("from", from, "to", to, "amount", Money.format(amount)), "", ok);
		} catch (RuntimeException ignored) {
			// Auditing must never break the command reply.
		}
	}

	private void handleHelp(JsonObject event, JsonObject data) {
		String query = DiscordCommands.stringOption(data, "command").trim().toLowerCase(Locale.ROOT);
		if (query.startsWith("/")) query = query.substring(1);
		int space = query.indexOf(' ');
		if (space >= 0) query = query.substring(0, space);
		if (!query.isBlank()) {
			replyHelpDetail(event, query);
			return;
		}
		respondEphemeralEmbed(event, "คู่มือคําสั่ง Time SMP", buildHelpListing(), 0x5B8CFF,
				"เห็นเฉพาะคุณ • ใช้ /help <คําสั่ง> เพื่อดูรายละเอียด");
	}

	private void replyHelpDetail(JsonObject event, String query) {
		String[] discord = discordCommandHelp(query);
		if (discord != null) {
			respondEphemeralEmbed(event, "Discord " + discord[0], discord[1], 0x5B8CFF, null);
			return;
		}
		HelpGui.CommandInfo info = HelpGui.describe(query, config);
		if (info == null) {
			respondEphemeral(event, "ไม่รู้จักคําสั่ง `" + query
					+ "` — ใช้ `/help` เพื่อดูรายการทั้งหมด");
			return;
		}
		StringBuilder body = new StringBuilder();
		body.append("**หมวด:** ").append(info.category()).append('\n');
		body.append("**รูปแบบ:**\n");
		for (String syntax : info.syntax()) {
			body.append("• `").append(syntax).append("`\n");
		}
		body.append("**คําอธิบาย:** ").append(info.description()).append('\n');
		if (info.cost() != null && !info.cost().isBlank()) {
			body.append("**ค่าใช้จ่าย:** ").append(info.cost()).append('\n');
		}
		if (info.cooldown() != null && !info.cooldown().isBlank()) {
			body.append("**คูลดาวน์:** ").append(info.cooldown()).append('\n');
		}
		if (info.example() != null && !info.example().isBlank()) {
			body.append("**ตัวอย่าง:** `").append(info.example()).append("`\n");
		}
		if (info.related() != null && !info.related().isEmpty()) {
			body.append("**ที่เกี่ยวข้อง:** ").append(String.join(", ", info.related()));
		}
		respondEphemeralEmbed(event, "ในเกม /" + query, body.toString(), 0x3DDC97, null);
	}

	/** Discord-side command cards for {@code /help <command>}. */
	private static String[] discordCommandHelp(String name) {
		return switch (name) {
			case "sb" -> new String[]{"/sb", """
					ดูกระดานคะแนน 4 หน้า
					• `page` — deaths, money, walked, sales (ค่าเริ่มต้น deaths)
					• `limit` — จํานวนอันดับ 5-25 (ค่าเริ่มต้น 10)
					ตัวอย่าง: `/sb page:money limit:10`"""};
			case "time" -> new String[]{"/time", """
					เวลาในเกมและเวลาจริงของแต่ละโลก
					• `world` — กรองชื่อโลก (เว้นว่าง = ทุกโลก)
					ตัวอย่าง: `/time world:main`"""};
			case "m" -> new String[]{"/m", "ยอดเงินในเกมของบัญชี Discord ที่ผูกไว้\n"
					+ "ถ้ายังไม่ผูก ให้แอดมินเพิ่มใน `discordPlayerLinks`"};
			case "pay" -> new String[]{"/pay", """
					โอนเงินในเกมให้ผู้เล่นคนอื่นจากบัญชีที่ผูกไว้
					• `player` — ชื่อผู้เล่นปลายทางในเกม
					• `amount` — จํานวนเงิน (ทศนิยมได้ 2 ตําแหน่ง เช่น 12.34)
					ตัวอย่าง: `/pay player:Steve amount:1000`
					ต้องผูกบัญชีก่อน (แอดมินตั้งใน `discordPlayerLinks`)"""};
			case "skin" -> new String[]{"/skin", """
					• `/skin upload <ไฟล์ PNG> [steve|alex]` — เปลี่ยนสกินด้วยการแนบไฟล์ (ไม่ต้องมีลิงก์)
					• `/skin url <ลิงก์ PNG> [steve|alex]` — เปลี่ยนสกินจากลิงก์ (ต้องมี role ที่อนุญาต)
					• `/skin whoami` — ดูชื่อในเกมที่ผูกกับบัญชีนี้"""};
			case "order" -> new String[]{"/order", """
					ดูกระดานออเดอร์ของเซิร์ฟเวอร์ (อ่านอย่างเดียว)
					• `/order list` — ออเดอร์ที่เปิดอยู่ (สูงสุด 10 ใบ)
					• `/order mine` — ออเดอร์ของบัญชีที่ผูกไว้
					• `/order id <รหัส>` — ดูออเดอร์ตามรหัส (พิมพ์แล้วกด TAB เลือกได้)
					ตัวอย่าง: `/order id or_abc123`
					ลงออเดอร์/ส่งของต้องทําในเกมด้วย `/order`"""};
			case "help" -> new String[]{"/help", "คู่มือคําสั่งทั้งหมด หรือ `/help <คําสั่ง>` เพื่อดูรายละเอียด"};
			default -> null;
		};
	}

	private String buildHelpListing() {
		StringBuilder out = new StringBuilder();
		out.append("**ระบบประมูลในเกม (`/ah`)** — แข่งราคา ไม่มีซื้อทันที\n");
		out.append("ลงประมูลฟรี • ขายได้หักค่าธรรมเนียม 5% • เจ้าของกดปิดประมูลตอนไหนก็ได้ที่ราคาสูงสุด\n\n");
		out.append("**คําสั่งใน Discord**\n");
		out.append("• `/sb [page] [limit]` — กระดานคะแนน deaths/money/walked/sales\n");
		out.append("• `/time [world]` — เวลาในเกมและเวลาจริงของแต่ละโลก\n");
		out.append("• `/m` — ยอดเงินในเกมของบัญชีที่ผูกไว้\n");
		out.append("• `/pay <ผู้เล่น> <จํานวน>` — โอนเงินในเกมให้ผู้เล่นคนอื่นจากบัญชีที่ผูกไว้\n");
		out.append("• `/order [list|mine|id <รหัส>]` — ดูกระดานออเดอร์ (อ่านอย่างเดียว)\n");
		out.append("• `/skin url <ลิงก์ PNG> [steve|alex]` — เปลี่ยนสกินจากลิงก์\n");
		out.append("• `/skin whoami` — ดูชื่อในเกมที่ผูกกับบัญชีนี้\n");
		out.append("• `/help [คําสั่ง]` — คู่มือนี้\n\n");
		out.append("**คําสั่งในเกม**\n");
		for (String name : HelpGui.names()) {
			HelpGui.CommandInfo info = HelpGui.describe(name, config);
			if (info == null) continue;
			String syntax = info.syntax().isEmpty() ? "/" + name : info.syntax().get(0);
			out.append("• `").append(syntax).append("` — ").append(info.description()).append('\n');
		}
		return out.toString();
	}

	private void respondEphemeralEmbed(JsonObject event, String title, String description, int color,
			String footer) {
		JsonObject embed = new JsonObject();
		embed.addProperty("title", title);
		embed.addProperty("description", trim(description, 4_000));
		embed.addProperty("color", color);
		if (footer != null && !footer.isBlank()) {
			JsonObject footerObject = new JsonObject();
			footerObject.addProperty("text", footer);
			embed.add("footer", footerObject);
		}
		JsonArray embeds = new JsonArray();
		embeds.add(embed);
		JsonObject data = new JsonObject();
		data.add("embeds", embeds);
		data.addProperty("flags", 64);
		JsonObject payload = new JsonObject();
		payload.addProperty("type", 4);
		payload.add("data", data);
		rest.interactionCallback(string(event, "id"), string(event, "token"), payload);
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
		boolean upload = "upload".equals(sub);
		if (!"url".equals(sub) && !upload) {
			respondEphemeral(event, "ใช้ `/skin upload` (แนบไฟล์), `/skin url` หรือ `/skin whoami`");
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
		String url;
		if (upload) {
			url = attachmentUrl(data, DiscordCommands.stringOption(data, "file"));
			if (url.isBlank()) {
				respondEphemeral(event, "ไม่พบไฟล์ที่แนบ กรุณาแนบไฟล์ PNG ในช่อง `file`");
				return;
			}
		} else {
			url = DiscordCommands.stringOption(data, "url");
			if (url.isBlank()) {
				respondEphemeral(event, "กรุณาใส่ลิงก์ PNG");
				return;
			}
		}
		final boolean fromUpload = upload;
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
			SkinUrlGuard.Result result = (fromUpload ? attachmentGuard : skinGuard).download(url);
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

	/** URL of the attachment option {@code fileId} from the interaction's resolved attachments. */
	private String attachmentUrl(JsonObject data, String fileId) {
		if (fileId == null || fileId.isBlank()) return "";
		if (!data.has("resolved") || !data.get("resolved").isJsonObject()) return "";
		JsonObject res = data.getAsJsonObject("resolved");
		if (!res.has("attachments") || !res.get("attachments").isJsonObject()) return "";
		JsonObject atts = res.getAsJsonObject("attachments");
		if (!atts.has(fileId) || !atts.get(fileId).isJsonObject()) return "";
		return string(atts.getAsJsonObject(fileId), "url");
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
		String id = string(event, "id");
		rest.interactionCallback(id, string(event, "token"), payload)
				.thenAccept(result -> ClaimMap.LOGGER.info("[timesmp] Discord defer {} -> {}",
						id, result == null ? "failed" : "ok"));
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
		String id = string(event, "id");
		rest.editOriginal(appId, string(event, "token"), payload)
				.thenAccept(result -> ClaimMap.LOGGER.info("[timesmp] Discord editOriginal {} -> {}",
						id, result == null ? "failed" : "ok"));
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
