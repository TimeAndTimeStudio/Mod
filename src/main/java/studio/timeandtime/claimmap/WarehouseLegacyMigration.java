package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * One-time cleanup for servers that still have {@code server-listings.json}
 * from the removed admin server-market. Active listings had reserved units from
 * the warehouse (a {@code RESERVE} event with the listing id as ref); without
 * this migration those units would stay deducted forever.
 *
 * <p>The file is renamed afterwards so the migration runs only once. Existing
 * server auctions are left alone: {@code AuctionManager} still settles them.
 */
public final class WarehouseLegacyMigration {
	private static final Gson GSON = new GsonBuilder().create();

	private WarehouseLegacyMigration() {
	}

	public static void run(Path marketDir, ServerWarehouse warehouse) {
		if (marketDir == null || warehouse == null) return;
		Path file = marketDir.resolve("server-listings.json");
		if (!Files.exists(file)) return;
		int restored = 0;
		try {
			JsonObject root = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonObject.class);
			JsonArray listings = root == null ? null : root.getAsJsonArray("listings");
			if (listings != null) {
				for (JsonElement el : listings) {
					if (el == null || !el.isJsonObject()) continue;
					JsonObject l = el.getAsJsonObject();
					String status = l.has("status") ? l.get("status").getAsString() : "";
					String id = l.has("id") ? l.get("id").getAsString() : "";
					if (!"ACTIVE".equals(status) || id.isBlank()) continue;
					warehouse.release(id);
					restored++;
				}
			}
		} catch (Exception e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not read old server-listings.json ({}); "
					+ "reserved warehouse units may need a manual check", e.getMessage());
		}
		try {
			Files.move(file, file.resolveSibling(file.getFileName() + ".removed-" + System.currentTimeMillis()),
					StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not rename old server-listings.json: {}", e.getMessage());
		}
		if (restored > 0) {
			ClaimMap.LOGGER.info("[timesmp] Released stock reserved by {} old server listing(s)", restored);
		}
	}
}
