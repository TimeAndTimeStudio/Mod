package studio.timeandtime.claimmap.status;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The dashboard groups threads by name. Our own {@code timesmp-*} threads must
 * map to a recognisable subsystem label instead of falling into "Other".
 */
class ThreadMetricsTest {

	@Test
	void mapsModThreadsToSubsystems() {
		assertEquals("World/Weather", ThreadMetrics.group("timesmp-realworld-net-1"));
		assertEquals("Status web", ThreadMetrics.group("timesmp-status-http-1"));
		assertEquals("Events", ThreadMetrics.group("timesmp-events-1"));
		assertEquals("Prices", ThreadMetrics.group("timesmp-prices-1"));
		assertEquals("Backup", ThreadMetrics.group("timesmp-backup-1"));
		assertEquals("Auth", ThreadMetrics.group("timesmp-auth-1"));
		assertEquals("Skins", ThreadMetrics.group("timesmp-skin-dl-1"));
		assertEquals("Mod update", ThreadMetrics.group("timesmp-modrinth-net-1"));
		assertEquals("Sales", ThreadMetrics.group("timesmp-sales-1"));
		assertEquals("Auto-restart", ThreadMetrics.group("timesmp-autorestart-1"));
	}

	@Test
	void keepsJdkThreadNamesReadable() {
		// The JDK's own pool threads keep their existing buckets ("Worker" wins
		// over the "ForkJoinPool" branch for names like commonPool-worker-1).
		assertEquals("Worker", ThreadMetrics.group("ForkJoinPool.commonPool-worker-1"));
		assertEquals("Server thread", ThreadMetrics.group("Server thread"));
		assertEquals("Netty", ThreadMetrics.group("Netty Epoll Server IO #1"));
	}
}
