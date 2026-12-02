package studio.timeandtime.claimmap.status;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.Money;
import studio.timeandtime.claimmap.WarehouseAdminService;

/**
 * JSON handlers for the admin write endpoints ({@code POST /api/warehouse/*}).
 *
 * <p>Authentication, CSRF and rate limiting already ran in
 * {@link WriteAuth} before this class sees a request, so it only parses the
 * body, calls {@link WarehouseAdminService} (which owns the audit trail) and
 * shapes a small JSON reply.
 */
public final class WarehouseWriteApi {
	/** HTTP status plus a JSON body. */
	public record Reply(int status, String json) {
	}

	private final WarehouseAdminService service;
	private final ClaimMapConfig config;

	public WarehouseWriteApi(WarehouseAdminService service, ClaimMapConfig config) {
		this.service = service;
		this.config = config;
	}

	/** Returns {@code null} when {@code path} is not a warehouse write route. */
	public Reply handle(String path, String body, String actor, String ip) {
		switch (path) {
			case "/api/warehouse/sell":
				return sell(body, actor, ip);
			case "/api/warehouse/auction":
				return auction(body, actor, ip);
			case "/api/warehouse/cancel":
				return cancel(body, actor, ip);
			case "/api/warehouse/close":
				return close(body, actor, ip);
			default:
				return null;
		}
	}

	private Reply sell(String body, String actor, String ip) {
		JsonObject req = parse(body);
		if (req == null) return bad("JSON ไม่ถูกต้อง");
		String key = str(req, "key");
		int qty = intVal(req, "qty", 0);
		long price = money(req.get("price"));
		if (key == null || key.isBlank() || qty < 1 || price < 1) {
			return bad("ต้องมี key, qty และ price");
		}
		return reply(service.sell(key, qty, price, actor, ip));
	}

	private Reply auction(String body, String actor, String ip) {
		JsonObject req = parse(body);
		if (req == null) return bad("JSON ไม่ถูกต้อง");
		String key = str(req, "key");
		int qty = intVal(req, "qty", 0);
		long startPrice = money(req.get("startPrice"));
		int hours = intVal(req, "hours", 0);
		if (key == null || key.isBlank() || qty < 1 || startPrice < 1) {
			return bad("ต้องมี key, qty และ startPrice");
		}
		return reply(service.auction(key, qty, startPrice, hours, actor, ip));
	}

	private Reply cancel(String body, String actor, String ip) {
		JsonObject req = parse(body);
		if (req == null) return bad("JSON ไม่ถูกต้อง");
		String kind = str(req, "kind");
		String id = str(req, "id");
		if (kind == null || id == null || id.isBlank()) return bad("ต้องมี kind และ id");
		return reply(service.cancel(kind, id, actor, ip));
	}

	private Reply close(String body, String actor, String ip) {
		JsonObject req = parse(body);
		if (req == null) return bad("JSON ไม่ถูกต้อง");
		String id = str(req, "id");
		if (id == null || id.isBlank()) return bad("ต้องมี id");
		return reply(service.close(id, actor, ip));
	}

	private Reply reply(WarehouseAdminService.Outcome out) {
		JsonObject o = new JsonObject();
		o.addProperty("ok", out.ok());
		o.addProperty("message", out.message() == null ? "" : out.message());
		if (out.id() != null) o.addProperty("id", out.id());
		o.addProperty("currency", config.currencyName);
		return new Reply(out.status(), o.toString());
	}

	private static Reply bad(String message) {
		JsonObject o = new JsonObject();
		o.addProperty("ok", false);
		o.addProperty("message", message);
		return new Reply(400, o.toString());
	}

	private static JsonObject parse(String body) {
		if (body == null || body.isBlank()) return new JsonObject();
		try {
			JsonElement el = JsonParser.parseString(body);
			return el.isJsonObject() ? el.getAsJsonObject() : null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static String str(JsonObject o, String key) {
		JsonElement el = o.get(key);
		if (el == null || el.isJsonNull()) return null;
		try {
			return el.getAsString();
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static int intVal(JsonObject o, String key, int fallback) {
		JsonElement el = o.get(key);
		if (el == null || el.isJsonNull()) return fallback;
		try {
			return el.getAsInt();
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	/**
	 * Accepts either a JSON number in whole eria ({@code 12.5}) or a string
	 * ({@code "12.50"}) and returns minor units. Returns {@code -1} when the
	 * value cannot be parsed.
	 */
	private static long money(JsonElement el) {
		if (el == null || el.isJsonNull()) return -1;
		try {
			if (el.getAsJsonPrimitive().isString()) {
				Long v = Money.parseOrNull(el.getAsString());
				return v == null ? -1 : v;
			}
			return Money.fromEria(el.getAsDouble());
		} catch (RuntimeException e) {
			return -1;
		}
	}
}
