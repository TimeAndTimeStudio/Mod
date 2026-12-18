package studio.timeandtime.claimmap;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The single place the mod creates threads, so every thread that shows up in a
 * log line or a thread dump says which part of the server it belongs to.
 *
 * <p>Each thread is named {@code <prefix>-<n>}, where {@code n} counts up per
 * factory, so even a pool of several threads stays distinguishable (for example
 * {@code timesmp-status-1} and {@code timesmp-status-2}). This replaces the
 * generic JDK names ({@code ForkJoinPool.commonPool-worker-1},
 * {@code HttpClient-4-Worker-0}) that give no hint about the owner. All threads
 * are daemons, matching the previous behaviour.
 */
public final class Threads {
	private Threads() {
	}

	/** A factory naming each thread {@code "<prefix>-<n>"}; all threads are daemons. */
	public static ThreadFactory named(String prefix) {
		return new NamedFactory(prefix);
	}

	/** A cached, daemon pool whose threads are named {@code "<prefix>-<n>"}. */
	public static ExecutorService pool(String prefix) {
		return Executors.newCachedThreadPool(named(prefix));
	}

	private static final class NamedFactory implements ThreadFactory {
		private final String prefix;
		private final AtomicInteger seq = new AtomicInteger();

		NamedFactory(String prefix) {
			this.prefix = prefix;
		}

		@Override
		public Thread newThread(Runnable r) {
			Thread t = new Thread(r, prefix + "-" + seq.incrementAndGet());
			t.setDaemon(true);
			return t;
		}
	}
}
