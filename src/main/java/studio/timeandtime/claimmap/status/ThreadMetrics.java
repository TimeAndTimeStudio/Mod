package studio.timeandtime.claimmap.status;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Samples per-thread CPU usage every few seconds and groups threads by role.
 * Percentages are "one core = 100%" so they can exceed 100 when the JVM uses
 * several threads (worldgen, GC, netty).
 */
public final class ThreadMetrics {
	private final ThreadMXBean bean = ManagementFactory.getThreadMXBean();
	private final Map<Long, Long> lastCpu = new HashMap<>();
	private long lastSampleNanos;
	private List<StatusSnapshot.ThreadLoad> last = List.of();

	public List<StatusSnapshot.ThreadLoad> sample() {
		if (!bean.isThreadCpuTimeSupported()) return last;
		if (!bean.isThreadCpuTimeEnabled()) {
			try {
				bean.setThreadCpuTimeEnabled(true);
			} catch (RuntimeException e) {
				return last;
			}
		}
		long now = System.nanoTime();
		long elapsed = lastSampleNanos == 0 ? 0 : now - lastSampleNanos;
		long[] ids = bean.getAllThreadIds();
		ThreadInfo[] infos = bean.getThreadInfo(ids);
		Map<String, Double> sums = new HashMap<>();
		Map<String, String> states = new HashMap<>();
		Map<Long, Long> next = new HashMap<>();

		for (int i = 0; i < ids.length; i++) {
			long cpu = bean.getThreadCpuTime(ids[i]);
			if (cpu < 0) continue;
			next.put(ids[i], cpu);
			Long prev = lastCpu.get(ids[i]);
			if (prev == null || elapsed <= 0) continue;
			double pct = (cpu - prev) * 100.0 / elapsed;
			if (pct < 0) pct = 0;
			ThreadInfo info = infos[i];
			String threadName = info == null ? "" : info.getThreadName();
			String group = group(threadName);
			sums.merge(group, pct, Double::sum);
			if (info != null && info.getThreadState() != null) {
				states.put(group, info.getThreadState().name());
			}
		}
		lastCpu.clear();
		lastCpu.putAll(next);
		lastSampleNanos = now;

		List<StatusSnapshot.ThreadLoad> out = new ArrayList<>();
		for (Map.Entry<String, Double> e : sums.entrySet()) {
			out.add(new StatusSnapshot.ThreadLoad(e.getKey(), round(e.getValue()),
					states.getOrDefault(e.getKey(), "-")));
		}
		out.sort(Comparator.comparingDouble(StatusSnapshot.ThreadLoad::cpuPercent).reversed());
		last = out.size() > 12 ? new ArrayList<>(out.subList(0, 12)) : out;
		return last;
	}

	public List<StatusSnapshot.ThreadLoad> last() {
		return last;
	}

	private static String group(String name) {
		String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
		if (n.contains("server thread")) return "Server thread";
		if (n.contains("netty")) return "Netty";
		if (n.contains("c2me") || n.contains("chunk") || n.contains("worldgen")) return "Chunk/worldgen";
		if (n.contains("worker")) return "Worker";
		if (n.contains("forkjoin")) return "ForkJoinPool";
		if (n.contains("gc") || n.contains("g1") || n.contains("zgc") || n.contains("shenandoah")) return "GC";
		if (n.contains("pool-")) return "pool";
		if (n.contains("reference") || n.contains("finalizer") || n.contains("common-cleaner")) {
			return "JVM housekeeping";
		}
		return "Other";
	}

	private static double round(double v) {
		return Math.round(v * 100.0) / 100.0;
	}
}