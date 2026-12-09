package studio.timeandtime.claimmap.image;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import studio.timeandtime.claimmap.ClaimMap;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Per-player private image store backed by {@code config/timesmp/images/}.
 * Each image is bound to {@code ownerUuid}; players can only access their own images.
 */
public final class ImageStore {
	public static final int MAX_BYTES = 5 * 1024 * 1024;
	public static final int MAX_PER_PLAYER = 20;
	public static final int MAX_DIM = 1024;
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public record ImageMeta(int id, String ownerUuid, String ownerName, int tilesW, int tilesH, long createdAt) {
	}

	private final Path dir;
	private final Path indexFile;
	/** Key = ownerUuid + ":" + id (per-player independent IDs 1..MAX_PER_PLAYER). */
	private final Map<String, ImageMeta> items = new ConcurrentHashMap<>();

	private static String key(String ownerUuid, int id) {
		return ownerUuid + ":" + id;
	}

	public ImageStore(Path dir) {
		this.dir = dir;
		this.indexFile = dir.resolve("index.json");
		load();
	}

	private synchronized void load() {
		if (!Files.exists(indexFile)) return;
		try {
			JsonObject root = JsonParser.parseString(Files.readString(indexFile, StandardCharsets.UTF_8)).getAsJsonObject();
			JsonArray arr = root.getAsJsonArray("images");
			if (arr != null) {
				for (JsonElement el : arr) {
					if (!el.isJsonObject()) continue;
					JsonObject o = el.getAsJsonObject();
					int id = o.get("id").getAsInt();
					String ownerUuid = o.get("ownerUuid").getAsString();
					items.put(key(ownerUuid, id), new ImageMeta(
							id,
							ownerUuid,
							o.get("ownerName").getAsString(),
							o.has("tilesW") ? o.get("tilesW").getAsInt() : 1,
							o.has("tilesH") ? o.get("tilesH").getAsInt() : 1,
							o.has("createdAt") ? o.get("createdAt").getAsLong() : 0L));
				}
			}
		} catch (Exception e) {
			ClaimMap.LOGGER.warn("[images] Failed to load index.json: {}", e.getMessage());
		}
	}

	private synchronized void saveIndex() {
		try {
			Files.createDirectories(dir);
			JsonObject root = new JsonObject();
			JsonArray arr = new JsonArray();
			List<ImageMeta> sorted = new ArrayList<>(items.values());
			sorted.sort(Comparator.comparingInt(ImageMeta::id));
			for (ImageMeta m : sorted) {
				JsonObject o = new JsonObject();
				o.addProperty("id", m.id());
				o.addProperty("ownerUuid", m.ownerUuid());
				o.addProperty("ownerName", m.ownerName());
				o.addProperty("tilesW", m.tilesW());
				o.addProperty("tilesH", m.tilesH());
				o.addProperty("createdAt", m.createdAt());
				arr.add(o);
			}
			root.add("images", arr);
			Path tmp = indexFile.resolveSibling("index.json.tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, indexFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[images] Failed to save index.json: {}", e.getMessage());
		}
	}

	public synchronized ImageMeta store(UUID ownerUuid, String ownerName, byte[] rawBytes, int tilesW, int tilesH)
			throws IOException {
		if (rawBytes == null || rawBytes.length == 0 || rawBytes.length > MAX_BYTES) {
			throw new IOException("ไฟล์รูปใหญ่เกิน 5 MB หรือไฟล์ว่าง");
		}
		String ownerStr = ownerUuid.toString();
		long owned = items.values().stream().filter(m -> m.ownerUuid().equals(ownerStr)).count();
		if (owned >= MAX_PER_PLAYER) {
			throw new IOException("คุณมีรูปครบโควตาแล้ว (" + MAX_PER_PLAYER + " รูป) กรุณาลบรูปเก่าด้วย /img delete <id>");
		}
		BufferedImage src = ImageIO.read(new ByteArrayInputStream(rawBytes));
		if (src == null) throw new IOException("ไฟล์ไม่ใช่รูปภาพที่รองรับ (PNG/JPG)");

		int w = src.getWidth(), h = src.getHeight();
		if (w > MAX_DIM || h > MAX_DIM) {
			double scale = Math.min((double) MAX_DIM / w, (double) MAX_DIM / h);
			int nw = Math.max(1, (int) Math.round(w * scale));
			int nh = Math.max(1, (int) Math.round(h * scale));
			BufferedImage resized = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = resized.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.drawImage(src, 0, 0, nw, nh, null);
			g.dispose();
			src = resized;
		}

		// Find lowest available per-player ID starting from 1 (reuses deleted slots)
		int id = -1;
		for (int cand = 1; cand <= MAX_PER_PLAYER; cand++) {
			if (!items.containsKey(key(ownerStr, cand))) {
				id = cand;
				break;
			}
		}
		if (id < 0) {
			throw new IOException("คุณมีรูปครบโควตาแล้ว (" + MAX_PER_PLAYER + " รูป) กรุณาลบรูปเก่าด้วย /deleteimage หรือ /img del <id>");
		}
		Files.createDirectories(dir);
		Path out = dir.resolve(ownerStr + "_" + id + ".png");
		ImageIO.write(src, "png", out.toFile());

		ImageMeta meta = new ImageMeta(id, ownerStr, ownerName,
				Math.max(1, Math.min(4, tilesW)), Math.max(1, Math.min(4, tilesH)), System.currentTimeMillis());
		items.put(key(ownerStr, id), meta);
		saveIndex();
		return meta;
	}

	public Path imagePath(UUID ownerUuid, int id) {
		if (ownerUuid != null) {
			Path perPlayer = dir.resolve(ownerUuid + "_" + id + ".png");
			if (Files.exists(perPlayer)) return perPlayer;
		}
		return dir.resolve(id + ".png");
	}

	public Path imagePath(int id) {
		return dir.resolve(id + ".png");
	}

	public ImageMeta getOwned(int id, UUID playerUuid) {
		if (playerUuid == null) return null;
		return items.get(key(playerUuid.toString(), id));
	}

	public List<ImageMeta> listOwned(UUID playerUuid) {
		if (playerUuid == null) return List.of();
		String id = playerUuid.toString();
		List<ImageMeta> out = new ArrayList<>();
		for (ImageMeta m : items.values()) {
			if (m.ownerUuid().equals(id)) out.add(m);
		}
		out.sort(Comparator.comparingInt(ImageMeta::id));
		return out;
	}

	public synchronized boolean deleteOwned(int id, UUID playerUuid) {
		ImageMeta m = getOwned(id, playerUuid);
		if (m == null) return false;
		items.remove(key(playerUuid.toString(), id));
		try {
			Files.deleteIfExists(dir.resolve(playerUuid + "_" + id + ".png"));
			Files.deleteIfExists(dir.resolve(id + ".png"));
		} catch (IOException ignored) {
		}
		saveIndex();
		return true;
	}

	public byte[] readPngBytes(int id) {
		Path p = imagePath(id);
		if (!Files.exists(p)) return null;
		try {
			return Files.readAllBytes(p);
		} catch (IOException e) {
			return null;
		}
	}
}
