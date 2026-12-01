package studio.timeandtime.claimmap.status;

import com.sun.management.OperatingSystemMXBean;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Host-level numbers: the server JVM's own RSS/CPU plus the other processes on
 * the machine (java/node/...). Linux only; anything missing is reported as 0.
 *
 * <p>CPU percentages are "one core = 100%" and are calculated from
 * {@code /proc/<pid>/stat} deltas (USER_HZ is assumed to be 100 on Linux).
 */
public final class HostMetrics {
	private static final long PAGE_SIZE = 4096L;
	private static final long CLK_TCK = 100L;

	private final OperatingSystemMXBean osBean;
	private final Map<Long, long[]> lastProcessCpu = new HashMap<>();
	private long lastSampleNanos;
	private double processCpuPercent;
	private long rssMb;
	private List<StatusSnapshot.ProcessUsage> processes = List.of();

	public HostMetrics() {
		OperatingSystemMXBean bean = null;
		try {
			if (ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean b) bean = b;
		} catch (Throwable ignored) {
		}
		osBean = bean;
	}

	public void sample(boolean includeProcesses) {
		readSelfRss();
		if (osBean != null) {
			double load = osBean.getProcessCpuLoad();
			if (load >= 0) processCpuPercent = round(load * 100.0);
		}
		if (!includeProcesses) {
			processes = List.of();
			return;
		}
		long now = System.nanoTime();
		long elapsed = lastSampleNanos == 0 ? 0 : now - lastSampleNanos;
		lastSampleNanos = now;

		List<StatusSnapshot.ProcessUsage> out = new ArrayList<>();
		Map<Long, long[]> next = new HashMap<>();
		try (DirectoryStream<Path> dir = Files.newDirectoryStream(Path.of("/proc"))) {
			for (Path entry : dir) {
				String name = entry.getFileName().toString();
				if (name.isEmpty() || !isDigits(name)) continue;
				long pid;
				try {
					pid = Long.parseLong(name);
				} catch (NumberFormatException e) {
					continue;
				}
				ProcStat stat = readStat(entry.resolve("stat"));
				if (stat == null) continue;
				long jiffies = stat.utime + stat.stime;
				next.put(pid, new long[]{jiffies, now});
				double pct = 0;
				long[] prev = lastProcessCpu.get(pid);
				if (prev != null && elapsed > 0) {
					double used = (jiffies - prev[0]) * 1_000_000_000.0 / elapsed;
					pct = used * 100.0 / CLK_TCK;
					if (pct < 0) pct = 0;
				}
				long rss = stat.rssPages * PAGE_SIZE / (1024L * 1024L);
				if (pct >= 0.05 || rss >= 64) {
					out.add(new StatusSnapshot.ProcessUsage(pid, stat.name, round(pct), rss));
				}
			}
		} catch (IOException e) {
			// /proc can vanish between listing and reading; keep the previous list.
			return;
		}
		lastProcessCpu.clear();
		lastProcessCpu.putAll(next);
		out.sort(Comparator.comparingDouble(StatusSnapshot.ProcessUsage::cpuPercent).reversed()
				.thenComparing(Comparator.comparingLong(StatusSnapshot.ProcessUsage::rssMb).reversed()));
		processes = out.size() > 10 ? new ArrayList<>(out.subList(0, 10)) : out;
	}

	public double processCpuPercent() {
		return processCpuPercent;
	}

	public long rssMb() {
		return rssMb;
	}

	public List<StatusSnapshot.ProcessUsage> processes() {
		return processes;
	}

	private void readSelfRss() {
		try {
			String raw = Files.readString(Path.of("/proc/self/statm")).trim();
			String[] parts = raw.split("\\s+");
			if (parts.length >= 2) {
				rssMb = Long.parseLong(parts[1]) * PAGE_SIZE / (1024L * 1024L);
			}
		} catch (IOException | NumberFormatException ignored) {
		}
	}

	private static ProcStat readStat(Path statFile) {
		try {
			String raw = Files.readString(statFile);
			int open = raw.indexOf('(');
			int close = raw.lastIndexOf(')');
			if (open < 0 || close <= open) return null;
			String name = raw.substring(open + 1, close);
			String[] fields = raw.substring(close + 2).trim().split("\\s+");
			if (fields.length < 22) return null;
			long utime = Long.parseLong(fields[11]);
			long stime = Long.parseLong(fields[12]);
			long rssPages = Long.parseLong(fields[21]);
			return new ProcStat(name, utime, stime, rssPages);
		} catch (IOException | NumberFormatException | IndexOutOfBoundsException e) {
			return null;
		}
	}

	private static boolean isDigits(String s) {
		for (int i = 0; i < s.length(); i++) {
			if (!Character.isDigit(s.charAt(i))) return false;
		}
		return !s.isEmpty();
	}

	private static double round(double v) {
		return Math.round(v * 100.0) / 100.0;
	}

	private record ProcStat(String name, long utime, long stime, long rssPages) {
	}
}