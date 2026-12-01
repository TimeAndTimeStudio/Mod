package studio.timeandtime.claimmap.status;

import com.sun.management.OperatingSystemMXBean;

import java.io.BufferedReader;
import java.io.File;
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
	private static final String CPU_MODEL = readCpuModel();
	private static final String OS_NAME = readOsName();
	private static final String JAVA_VERSION = System.getProperty("java.version", "unknown");
	private static final int CORES = Runtime.getRuntime().availableProcessors();
	private static final long RAM_TOTAL_MB = readMemTotalMb();

	private final OperatingSystemMXBean osBean;
	private final Map<Long, long[]> lastProcessCpu = new HashMap<>();
	private long lastSampleNanos;
	private double processCpuPercent;
	private long rssMb;
	private List<StatusSnapshot.ProcessUsage> processes = List.of();

	private long[] lastCpuTimes;
	private double systemCpuPercent;
	private double load1;
	private double load5;
	private double load15;
	private double cpuTempC;
	private long ramUsedMb;
	private double diskUsedGb;
	private double diskTotalGb;
	private long hostUptimeSec;

	public HostMetrics() {
		OperatingSystemMXBean bean = null;
		try {
			if (ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean b) bean = b;
		} catch (Throwable ignored) {
		}
		osBean = bean;
	}

	public void sample(boolean includeProcesses) {
		sampleSystem();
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

	public String cpuModel() {
		return CPU_MODEL;
	}

	public int cores() {
		return CORES;
	}

	public String osName() {
		return OS_NAME;
	}

	public String javaVersion() {
		return JAVA_VERSION;
	}

	public double systemCpuPercent() {
		return systemCpuPercent;
	}

	public double load1() {
		return load1;
	}

	public double load5() {
		return load5;
	}

	public double load15() {
		return load15;
	}

	public double cpuTempC() {
		return cpuTempC;
	}

	public long ramUsedMb() {
		return ramUsedMb;
	}

	public long ramTotalMb() {
		return RAM_TOTAL_MB;
	}

	public double diskUsedGb() {
		return diskUsedGb;
	}

	public double diskTotalGb() {
		return diskTotalGb;
	}

	public long hostUptimeSec() {
		return hostUptimeSec;
	}

	private void sampleSystem() {
		sampleCpu();
		sampleLoad();
		sampleMem();
		sampleTemp();
		sampleDisk();
		sampleUptime();
	}

	private void sampleCpu() {
		try (BufferedReader reader = Files.newBufferedReader(Path.of("/proc/stat"))) {
			String line = reader.readLine();
			if (line == null || !line.startsWith("cpu ")) return;
			String[] parts = line.trim().split("\\s+");
			long total = 0;
			for (int i = 1; i < parts.length; i++) total += Long.parseLong(parts[i]);
			long idle = Long.parseLong(parts[4]) + (parts.length > 5 ? Long.parseLong(parts[5]) : 0);
			if (lastCpuTimes != null) {
				long deltaTotal = total - lastCpuTimes[0];
				long deltaIdle = idle - lastCpuTimes[1];
				if (deltaTotal > 0) {
					systemCpuPercent = clamp((deltaTotal - deltaIdle) * 100.0 / deltaTotal);
				}
			}
			lastCpuTimes = new long[]{total, idle};
		} catch (IOException | NumberFormatException ignored) {
		}
	}

	private void sampleLoad() {
		try {
			String[] parts = Files.readString(Path.of("/proc/loadavg")).trim().split("\\s+");
			if (parts.length >= 3) {
				load1 = round(Double.parseDouble(parts[0]));
				load5 = round(Double.parseDouble(parts[1]));
				load15 = round(Double.parseDouble(parts[2]));
			}
		} catch (IOException | NumberFormatException ignored) {
		}
	}

	private void sampleMem() {
		try {
			long totalKb = 0;
			long availableKb = 0;
			for (String line : Files.readAllLines(Path.of("/proc/meminfo"))) {
				if (line.startsWith("MemTotal:")) totalKb = firstKb(line);
				else if (line.startsWith("MemAvailable:")) availableKb = firstKb(line);
			}
			if (totalKb > 0) ramUsedMb = (totalKb - availableKb) / 1024L;
		} catch (IOException | NumberFormatException ignored) {
		}
	}

	private void sampleTemp() {
		double max = -1;
		try (DirectoryStream<Path> hwmons = Files.newDirectoryStream(Path.of("/sys/class/hwmon"))) {
			for (Path hwmon : hwmons) {
				try (DirectoryStream<Path> temps = Files.newDirectoryStream(hwmon, "temp*_input")) {
					for (Path temp : temps) {
						try {
							double value = Double.parseDouble(Files.readString(temp).trim()) / 1000.0;
							if (value > max) max = value;
						} catch (IOException | NumberFormatException ignored) {
						}
					}
				} catch (IOException ignored) {
				}
			}
		} catch (IOException ignored) {
		}
		if (max >= 0) cpuTempC = round(max);
	}

	private void sampleDisk() {
		File root = new File("/");
		long total = root.getTotalSpace();
		long usable = root.getUsableSpace();
		if (total > 0) {
			double gib = 1024.0 * 1024.0 * 1024.0;
			diskTotalGb = round(total / gib);
			diskUsedGb = round((total - usable) / gib);
		}
	}

	private void sampleUptime() {
		try {
			String[] parts = Files.readString(Path.of("/proc/uptime")).trim().split("\\s+");
			if (parts.length > 0) hostUptimeSec = (long) Double.parseDouble(parts[0]);
		} catch (IOException | NumberFormatException ignored) {
		}
	}

	private static long firstKb(String line) {
		int colon = line.indexOf(':');
		if (colon < 0) return 0;
		String rest = line.substring(colon + 1).trim();
		int space = rest.indexOf(' ');
		return Long.parseLong(space < 0 ? rest : rest.substring(0, space));
	}

	private static String readCpuModel() {
		try {
			for (String line : Files.readAllLines(Path.of("/proc/cpuinfo"))) {
				if (line.startsWith("model name")) {
					int colon = line.indexOf(':');
					if (colon >= 0) return line.substring(colon + 1).trim();
				}
			}
		} catch (IOException ignored) {
		}
		return "unknown";
	}

	private static String readOsName() {
		try {
			for (String line : Files.readAllLines(Path.of("/etc/os-release"))) {
				if (line.startsWith("PRETTY_NAME=")) {
					return line.substring("PRETTY_NAME=".length()).replace("\"", "").trim();
				}
			}
		} catch (IOException ignored) {
		}
		return System.getProperty("os.name", "unknown");
	}

	private static long readMemTotalMb() {
		try {
			for (String line : Files.readAllLines(Path.of("/proc/meminfo"))) {
				if (line.startsWith("MemTotal:")) return firstKb(line) / 1024L;
			}
		} catch (IOException | NumberFormatException ignored) {
		}
		return 0;
	}

	private static double clamp(double v) {
		return Math.max(0.0, Math.min(100.0, v));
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