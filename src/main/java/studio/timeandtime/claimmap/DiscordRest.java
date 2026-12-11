package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

/**
 * Minimal Discord REST client built on the JDK {@link HttpClient}. Only the
 * endpoints the bridge needs are implemented: send message, register guild
 * commands, acknowledge an interaction and edit the deferred reply.
 */
public final class DiscordRest {
	private static final String API = "https://discord.com/api/v10";
	private static final Gson GSON = new Gson();

	private final HttpClient http;
	private final String token;

	public DiscordRest(String token) {
		this.token = token == null ? "" : token.trim();
		this.http = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(10))
				.followRedirects(HttpClient.Redirect.NEVER)
				.build();
	}

	public boolean configured() {
		return !token.isBlank();
	}

	public CompletableFuture<JsonObject> getSelf() {
		return request("GET", "/users/@me", null);
	}

	/** Sends a plain channel message; mentions are always disabled. */
	public CompletableFuture<JsonObject> sendMessage(String channelId, String content) {
		if (channelId == null || channelId.isBlank() || content == null || content.isBlank()) {
			return CompletableFuture.completedFuture(null);
		}
		JsonObject body = new JsonObject();
		body.addProperty("content", content);
		JsonObject mentions = new JsonObject();
		mentions.add("parse", new JsonArray());
		body.add("allowed_mentions", mentions);
		return request("POST", "/channels/" + channelId + "/messages", body);
	}

	/** Posts a raw message payload (typically an embed card) to a channel. */
	public CompletableFuture<JsonObject> postMessage(String channelId, JsonObject body) {
		if (channelId == null || channelId.isBlank() || body == null) {
			return CompletableFuture.completedFuture(null);
		}
		return request("POST", "/channels/" + channelId + "/messages", body);
	}

	/** Edits a previously posted channel message; returns {@code null} when it no longer exists. */
	public CompletableFuture<JsonObject> editMessage(String channelId, String messageId, JsonObject body) {
		if (channelId == null || channelId.isBlank() || messageId == null || messageId.isBlank() || body == null) {
			return CompletableFuture.completedFuture(null);
		}
		return request("PATCH", "/channels/" + channelId + "/messages/" + messageId, body);
	}

	/** Sends a short moderation notice that may ping one specific user. */
	public CompletableFuture<JsonObject> sendNotice(String channelId, String content, String mentionUserId) {
		if (channelId == null || channelId.isBlank() || content == null || content.isBlank()) {
			return CompletableFuture.completedFuture(null);
		}
		JsonObject body = new JsonObject();
		body.addProperty("content", content);
		JsonObject mentions = new JsonObject();
		mentions.add("parse", new JsonArray());
		if (mentionUserId != null && !mentionUserId.isBlank()) {
			JsonArray users = new JsonArray();
			users.add(mentionUserId);
			mentions.add("users", users);
		}
		body.add("allowed_mentions", mentions);
		return request("POST", "/channels/" + channelId + "/messages", body);
	}

	/** Deletes a channel message; needs Manage Messages (returns {@code null} when denied). */
	public CompletableFuture<JsonObject> deleteMessage(String channelId, String messageId) {
		if (channelId == null || channelId.isBlank() || messageId == null || messageId.isBlank()) {
			return CompletableFuture.completedFuture(null);
		}
		return request("DELETE", "/channels/" + channelId + "/messages/" + messageId, null);
	}

	/** Fetches up to {@code limit} (1..100) recent messages in a channel (newest first). */
	public CompletableFuture<JsonArray> getChannelMessages(String channelId, int limit) {
		if (channelId == null || channelId.isBlank()) return CompletableFuture.completedFuture(null);
		int clamped = Math.max(1, Math.min(100, limit));
		return request("GET", "/channels/" + channelId + "/messages?limit=" + clamped, null).thenApply(result -> {
			if (result == null) return null;
			if (result.has("raw")) {
				try {
					return JsonParser.parseString(result.get("raw").getAsString()).getAsJsonArray();
				} catch (RuntimeException e) {
					return null;
				}
			}
			return null;
		});
	}

	/** Guild-scoped command registration is immediate (no 1-hour global cache). */
	public CompletableFuture<JsonObject> registerGuildCommands(String guildId, JsonArray commands) {
		return request("PUT", "/applications/{app}/guilds/" + guildId + "/commands", commands);
	}

	public CompletableFuture<JsonObject> interactionCallback(String interactionId, String interactionToken,
			JsonObject payload) {
		return request("POST", "/interactions/" + interactionId + "/" + interactionToken + "/callback", payload);
	}

	public CompletableFuture<JsonObject> editOriginal(String applicationId, String interactionToken,
			JsonObject payload) {
		return request("PATCH", "/webhooks/" + applicationId + "/" + interactionToken + "/messages/@original",
				payload);
	}

	/** Lists the webhooks of a channel; {@code null} when the call fails. */
	public CompletableFuture<JsonArray> listChannelWebhooks(String channelId) {
		return request("GET", "/channels/" + channelId + "/webhooks", null).thenApply(result -> {
			if (result == null) return null;
			if (result.has("raw")) {
				try {
					return JsonParser.parseString(result.get("raw").getAsString()).getAsJsonArray();
				} catch (RuntimeException e) {
					return null;
				}
			}
			return null;
		});
	}

	/** Creates a channel webhook owned by the bot. */
	public CompletableFuture<JsonObject> createChannelWebhook(String channelId, String name) {
		JsonObject body = new JsonObject();
		body.addProperty("name", name);
		return request("POST", "/channels/" + channelId + "/webhooks", body);
	}

	/** Sets a webhook's default avatar from a {@code data:image/png;base64,...} URI. */
	public CompletableFuture<JsonObject> modifyWebhookAvatar(String webhookId, String dataUri) {
		JsonObject body = new JsonObject();
		body.addProperty("avatar", dataUri);
		return request("PATCH", "/webhooks/" + webhookId, body);
	}

	/** Executes a webhook; the token in the path is the only credential needed. */
	public CompletableFuture<JsonObject> executeWebhook(String webhookId, String webhookToken, JsonObject payload) {
		return request("POST", "/webhooks/" + webhookId + "/" + webhookToken, payload, false);
	}

	private CompletableFuture<JsonObject> request(String method, String path, Object body) {
		return request(method, path, body, true);
	}

	private CompletableFuture<JsonObject> request(String method, String path, Object body, boolean auth) {
		if (!configured()) return CompletableFuture.completedFuture(null);
		String resolved = path;
		if (path.startsWith("/applications/{app}/")) {
			resolved = path.replace("{app}", applicationId());
		}
		final String target = resolved;
		HttpRequest.Builder builder = HttpRequest.newBuilder()
				.uri(URI.create(API + target))
				.timeout(Duration.ofSeconds(20))
				.header("User-Agent", "TimeSMP-Server/1.0")
				.header("Content-Type", "application/json");
		if (auth) builder.header("Authorization", "Bot " + token);
		String json = body == null ? "" : GSON.toJson(body);
		builder.method(method, body == null
				? HttpRequest.BodyPublishers.noBody()
				: HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8));
		return http.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
				.thenApply(response -> {
					int status = response.statusCode();
					String text = response.body();
					if (status >= 200 && status < 300) {
						if (text == null || text.isBlank()) return new JsonObject();
						try {
							return JsonParser.parseString(text).getAsJsonObject();
						} catch (RuntimeException e) {
							JsonObject wrapped = new JsonObject();
							wrapped.addProperty("raw", text);
							return wrapped;
						}
					}
					ClaimMap.LOGGER.warn("[timesmp] Discord REST {} {} -> HTTP {}: {}",
							method, target, status, abbreviate(text));
					return null;
				})
				.exceptionally(error -> {
					ClaimMap.LOGGER.warn("[timesmp] Discord REST {} {} failed: {}", method, target,
							error.getMessage());
					return null;
				});
	}

	private String applicationId = "";

	/** Set from the Gateway READY payload before commands are registered. */
	public void setApplicationId(String id) {
		if (id != null && !id.isBlank()) this.applicationId = id;
	}

	public String applicationId() {
		return applicationId;
	}

	private static String abbreviate(String text) {
		if (text == null) return "";
		return text.length() <= 300 ? text : text.substring(0, 300) + "...";
	}
}
