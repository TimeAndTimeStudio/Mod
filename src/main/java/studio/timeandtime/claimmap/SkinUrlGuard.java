package studio.timeandtime.claimmap;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;

/**
 * Downloads and validates a skin URL before it is written to disk.
 *
 * <p>Only {@code https://} is accepted, private/loopback/link-local hosts are
 * rejected (SSRF guard), redirects are capped at 3 and re-validated, and the
 * body must be a PNG with 64x64 or 64x32 dimensions within the byte limit.
 */
public final class SkinUrlGuard {
	private static final int MAX_REDIRECTS = 3;

	public record Result(boolean ok, byte[] png, String error, int width, int height) {
		public static Result error(String message) {
			return new Result(false, null, message, 0, 0);
		}
	}

	private final HttpClient http;
	private final int maxBytes;
	private final String allowedHosts;

	public SkinUrlGuard(int maxBytes, String allowedHosts) {
		this.maxBytes = Math.max(1_024, maxBytes);
		this.allowedHosts = allowedHosts == null ? "" : allowedHosts.trim();
		this.http = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(5))
				.followRedirects(HttpClient.Redirect.NEVER)
				.build();
	}

	public Result download(String rawUrl) {
		URI uri;
		try {
			uri = URI.create(rawUrl == null ? "" : rawUrl.trim());
		} catch (RuntimeException e) {
			return Result.error("ลิงก์ไม่ถูกต้อง");
		}
		for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
			Result checked = checkUri(uri);
			if (checked != null) return checked;
			try {
				HttpRequest request = HttpRequest.newBuilder(uri)
						.timeout(Duration.ofSeconds(15))
						.header("User-Agent", "TimeSMP-Server/1.0 (skin)")
						.header("Accept", "image/png,image/*;q=0.8")
						.GET()
						.build();
				HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
				int status = response.statusCode();
				if (status >= 300 && status < 400) {
					String location = response.headers().firstValue("location").orElse("");
					try (InputStream ignored = response.body()) {
						// Drain the redirect body.
					}
					if (location.isBlank()) return Result.error("ปลายทางเปลี่ยนเส้นทางแต่ไม่มี Location");
					uri = uri.resolve(location);
					continue;
				}
				if (status != 200) {
					try (InputStream ignored = response.body()) {
						// Drain the error body.
					}
					return Result.error("ดาวน์โหลดไม่สำเร็จ (HTTP " + status + ")");
				}
				String contentType = response.headers().firstValue("content-type").orElse("");
				if (!contentType.isBlank() && !contentType.toLowerCase(Locale.ROOT).contains("image/png")) {
					try (InputStream ignored = response.body()) {
						// Drain the rejected body.
					}
					return Result.error("ไฟล์ไม่ใช่ PNG (Content-Type: " + contentType + ")");
				}
				byte[] bytes;
				try (InputStream in = response.body()) {
					bytes = in.readNBytes(maxBytes + 1);
				}
				if (bytes.length > maxBytes) {
					return Result.error("ไฟล์ใหญ่เกิน " + (maxBytes / 1024) + " KB");
				}
				return validatePng(bytes);
			} catch (IOException | InterruptedException e) {
				if (e instanceof InterruptedException) Thread.currentThread().interrupt();
				return Result.error("ดาวน์โหลดไม่สำเร็จ: " + e.getMessage());
			} catch (RuntimeException e) {
				return Result.error("ลิงก์ไม่ถูกต้อง: " + e.getMessage());
			}
		}
		return Result.error("เปลี่ยนเส้นทางเกิน " + MAX_REDIRECTS + " ครั้ง");
	}

	/** Returns an error result when the URI is unsafe, or {@code null} when it is fine. */
	private Result checkUri(URI uri) {
		if (uri == null) return Result.error("ลิงก์ไม่ถูกต้อง");
		if (!"https".equalsIgnoreCase(uri.getScheme())) {
			return Result.error("รับเฉพาะลิงก์ https:// เท่านั้น");
		}
		String host = uri.getHost();
		if (host == null || host.isBlank()) return Result.error("ลิงก์ไม่มีชื่อเซิร์ฟเวอร์");
		if (!hostAllowed(host)) return Result.error("ไม่อนุญาตให้ใช้ host นี้");
		try {
			InetAddress[] addresses = InetAddress.getAllByName(host);
			if (addresses.length == 0) return Result.error("หา host ไม่พบ");
			for (InetAddress address : addresses) {
				if (address.isAnyLocalAddress() || address.isLoopbackAddress()
						|| address.isLinkLocalAddress() || address.isSiteLocalAddress()
						|| address.isMulticastAddress() || isUniqueLocalV6(address)) {
					return Result.error("ไม่อนุญาตให้ดึงไฟล์จากเครื่องภายใน/LAN");
				}
			}
		} catch (IOException e) {
			return Result.error("หา host ไม่พบ: " + e.getMessage());
		}
		return null;
	}

	private boolean hostAllowed(String host) {
		if (allowedHosts.isBlank()) return true;
		String lower = host.toLowerCase(Locale.ROOT);
		for (String allowed : allowedHosts.split(",")) {
			String value = allowed.trim().toLowerCase(Locale.ROOT);
			if (value.isEmpty()) continue;
			if (lower.equals(value) || lower.endsWith("." + value)) return true;
		}
		return false;
	}

	private static boolean isUniqueLocalV6(InetAddress address) {
		byte[] bytes = address.getAddress();
		return bytes.length == 16 && (bytes[0] & 0xFE) == 0xFC;
	}

	private static Result validatePng(byte[] bytes) {
		if (bytes == null || bytes.length < 24) return Result.error("ไฟล์ PNG เสียหาย/สั้นเกินไป");
		if ((bytes[0] & 0xFF) != 0x89 || bytes[1] != 'P' || bytes[2] != 'N' || bytes[3] != 'G') {
			return Result.error("ไฟล์ไม่ใช่ PNG");
		}
		if (bytes[12] != 'I' || bytes[13] != 'H' || bytes[14] != 'D' || bytes[15] != 'R') {
			return Result.error("ไฟล์ PNG ไม่มีส่วนหัว IHDR");
		}
		int width = readInt(bytes, 16);
		int height = readInt(bytes, 20);
		boolean validSize = (width == 64 && height == 64) || (width == 64 && height == 32);
		if (!validSize) {
			return Result.error("ขนาดภาพต้องเป็น 64x64 หรือ 64x32 (พบ " + width + "x" + height + ")");
		}
		return new Result(true, bytes, "", width, height);
	}

	private static int readInt(byte[] bytes, int offset) {
		return ((bytes[offset] & 0xFF) << 24)
				| ((bytes[offset + 1] & 0xFF) << 16)
				| ((bytes[offset + 2] & 0xFF) << 8)
				| (bytes[offset + 3] & 0xFF);
	}
}
