package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Persistent queue of market notices (someone bought your listing, bid on your
 * auction, outbid you, ...). One {@code market/notices.jsonl} line per notice.
 *
 * <p>The file is rewritten atomically on every change (there are only a few
 * thousand notices at most), so marking a notice delivered is durable and
 * idempotent across restarts. Undelivered notices are never pruned; delivered
 * ones are dropped after {@code marketNoticeKeepDays}.
 */
public final class MarketNoticeStore {
	public static final String SERVER = "server";

	private static final Gson GSON = new GsonBuilder().create();
	private static final int MAX_IN_MEMORY = 5_000;

	public static final class Notice {
		public String id;
		public long t;
		public String to;
		public String type;
		public String itemId;
		public String label;
		public int count;
		public long amount;
		public String fromName;
		public String ref;
		public boolean delivered;
	}

	private final Path file;
	private final ClaimMapConfig cfg;
	private final LongSupplier now;
	private final Object lock = new Object();
	private final List<Notice> notices = new ArrayList<>();
	private int idCounter;

	public MarketNoticeStore(Path dir, ClaimMapConfig cfg, LongSupplier now) {
		this.file = dir.resolve("notices.jsonl");
		this.cfg = cfg;
		this.now = now;
	}

	// ---- persistence --------------------------------------------------------

	public void load() {
		synchronized (lock) {
			notices.clear();
			if (!Files.exists(file)) return;
			try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				String line;
				while ((line = reader.readLine()) != null) {
					String trimmed = line.trim();
					if (trimmed.isEmpty()) continue;
					try {
						Notice n = GSON.fromJson(trimmed, Notice.class);
						if (n == null || n.id == null || n.to == null) continue;
						notices.add(n);
					} catch (RuntimeException ignored) {
						// skip one bad line, keep the rest
					}
				}
			} catch (IOException e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not read notices.jsonl: {}", e.getMessage());
			}
			pruneLocked(now.getAsLong());
			trimLocked();
		}
	}

	private void saveLocked() {
		try {
			Path parent = file.getParent();
			if (parent != null) Files.createDirectories(parent);
			StringBuilder out = new StringBuilder(256);
			for (Notice n : notices) out.append(GSON.toJson(n)).append('\n');
			Path tmp = file.resolveSibling("notices.jsonl.tmp");
			Files.writeString(tmp, out.toString(), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not save notices.jsonl: {}", e.getMessage());
		}
	}

	// ---- writes -------------------------------------------------------------

	public Notice add(String to, String type, String itemId, String label, int count,
	                  long amount, String fromName, String ref) {
		synchronized (lock) {
			long t = now.getAsLong();
			Notice n = new Notice();
			n.id = "nt_" + Long.toString(t, 36) + "_" + Integer.toString(++idCounter, 36);
			n.t = t;
			n.to = to;
			n.type = type;
			n.itemId = itemId;
			n.label = label;
			n.count = count;
			n.amount = amount;
			n.fromName = fromName;
			n.ref = ref;
			// Server notices are shown on the web, never sent as chat.
			n.delivered = SERVER.equals(to);
			notices.add(n);
			pruneLocked(t);
			trimLocked();
			saveLocked();
			return n;
		}
	}

	public void markDelivered(Collection<String> ids) {
		if (ids == null || ids.isEmpty()) return;
		synchronized (lock) {
			boolean changed = false;
			for (Notice n : notices) {
				if (!n.delivered && ids.contains(n.id)) {
					n.delivered = true;
					changed = true;
				}
			}
			if (changed) saveLocked();
		}
	}

	// ---- reads --------------------------------------------------------------

	/** Undelivered chat notices for one player uuid. */
	public List<Notice> pending(String uuid) {
		List<Notice> out = new ArrayList<>();
		synchronized (lock) {
			for (Notice n : notices) {
				if (!n.delivered && uuid.equals(n.to)) out.add(n);
			}
		}
		return out;
	}

	/** Every undelivered notice addressed to an online player (never server). */
	public List<String> undeliveredRecipients() {
		List<String> out = new ArrayList<>();
		synchronized (lock) {
			for (Notice n : notices) {
				if (!n.delivered && !SERVER.equals(n.to) && !out.contains(n.to)) out.add(n.to);
			}
		}
		return out;
	}

	/** Newest notices first, all recipients. */
	public List<Notice> recent(int limit) {
		List<Notice> out = new ArrayList<>();
		synchronized (lock) {
			for (int i = notices.size() - 1; i >= 0 && out.size() < limit; i--) {
				out.add(notices.get(i));
			}
		}
		return out;
	}

	public int size() {
		synchronized (lock) {
			return notices.size();
		}
	}

	// ---- upkeep -------------------------------------------------------------

	private void pruneLocked(long nowMs) {
		long keepMs = Math.max(1, cfg.marketNoticeKeepDays) * 86_400_000L;
		notices.removeIf(n -> n.delivered && nowMs - n.t > keepMs);
	}

	private void trimLocked() {
		while (notices.size() > MAX_IN_MEMORY) notices.remove(0);
	}
}