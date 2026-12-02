package studio.timeandtime.claimmap;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Restarts the server automatically on a fixed interval (default every 6 hours).
 *
 * <p>This scheduler only asks the running server to execute {@code stop}; it does
 * not relaunch the JVM. The generated {@code run.sh} wraps the JVM in a
 * supervisor loop that starts it again whenever it exits (unless the file
 * {@code .timesmp-no-restart} exists), so a scheduled stop becomes a restart.
 * Players see a chat countdown before the restart.
 */
public final class AutoRestartScheduler {
	private static final Logger LOGGER = LoggerFactory.getLogger("timesmp");
	/** Countdown thresholds (seconds). Only those <= autoRestartWarnSeconds are used. */
	private static final long[] WARN_STEPS = {300, 180, 60, 30, 10, 5, 4, 3, 2, 1};

	private final ClaimMapConfig config;
	private final Supplier<MinecraftServer> server;
	private final Set<Long> warned = ConcurrentHashMap.newKeySet();
	private ScheduledExecutorService executor;
	private long nextRestartAt;
	private volatile boolean stopping;

	public AutoRestartScheduler(ClaimMapConfig config, Supplier<MinecraftServer> server) {
		this.config = config;
		this.server = server;
	}

	/** Called from {@code SERVER_STARTED}; starts a fresh interval. */
	public void start() {
		shutdown();
		if (!config.autoRestartEnabled || config.autoRestartHours <= 0) {
			LOGGER.info("[timesmp] Auto-restart disabled");
			return;
		}
		nextRestartAt = System.currentTimeMillis() + config.autoRestartHours * 3_600_000L;
		warned.clear();
		stopping = false;
		executor = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "timesmp-autorestart");
			t.setDaemon(true);
			return t;
		});
		executor.scheduleAtFixedRate(this::tick, 1, 1, TimeUnit.SECONDS);
		LOGGER.info("[timesmp] Auto-restart every {}h (warn {}s before)",
				config.autoRestartHours, config.autoRestartWarnSeconds);
	}

	/** Called from {@code SERVER_STOPPING}. */
	public void shutdown() {
		ScheduledExecutorService ex = executor;
		executor = null;
		if (ex != null) ex.shutdownNow();
	}

	private void tick() {
		if (stopping) return;
		MinecraftServer s = server.get();
		if (s == null) return;
		long remainingSec = (nextRestartAt - System.currentTimeMillis() + 999) / 1000;
		long warnSeconds = Math.max(0, config.autoRestartWarnSeconds);
		if (warnSeconds > 0) {
			for (long step : WARN_STEPS) {
				if (step <= warnSeconds && remainingSec <= step && warned.add(step)) {
					broadcast(s, step);
				}
			}
		}
		if (remainingSec <= 0) {
			stopping = true;
			LOGGER.info("[timesmp] Auto-restart: stopping server for the scheduled restart");
			s.execute(() -> {
				try {
					s.getCommands().performPrefixedCommand(s.createCommandSourceStack(), "stop");
				} catch (Throwable t) {
					LOGGER.warn("[timesmp] Auto-restart stop failed, halting: {}", t.getMessage());
					s.halt(false);
				}
			});
		}
	}

	private void broadcast(MinecraftServer s, long seconds) {
		String when;
		if (seconds >= 60 && seconds % 60 == 0) {
			when = (seconds / 60) + " นาที";
		} else {
			when = seconds + " วินาที";
		}
		String msg = "§e[Time SMP] §fเซิร์ฟเวอร์จะรีสตาร์ทอัตโนมัติใน §e" + when;
		s.execute(() -> s.getPlayerList().broadcastSystemMessage(Component.literal(msg), false));
	}
}