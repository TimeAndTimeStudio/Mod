package studio.timeandtime.claimmap.skin;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

/**
 * Turns a Minecraft skin PNG into a small square "face" image encoded as a
 * {@code data:image/png;base64,...} URI, suitable for an avatar shown on a
 * dashboard card.
 *
 * <p>Only the local skins under {@code config/timesmp/skins/} are used, so the
 * avatar always matches the skin the server actually shows in game.
 */
public final class SkinAvatarRenderer {
	private static final int FACE_X = 8;
	private static final int FACE_Y = 8;
	private static final int HAT_X = 40;
	private static final int HAT_Y = 8;

	private SkinAvatarRenderer() {
	}

	/**
	 * @return a data URI of the 64&times;64 face, or {@code null} when the file
	 *         is missing or not a usable skin (needs to be at least 64&times;32).
	 */
	public static String faceDataUri(Path skinFile) {
		if (skinFile == null || !Files.isRegularFile(skinFile)) return null;
		try {
			BufferedImage skin = ImageIO.read(skinFile.toFile());
			if (skin == null || skin.getWidth() < 64 || skin.getHeight() < 32) return null;
			BufferedImage face = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
			copyRegion(skin, face, FACE_X, FACE_Y);
			// The outer hat layer only exists on the full 64x64 layout; on the
			// legacy 64x32 layout the same coordinates hold unrelated pixels.
			if (skin.getHeight() >= 64) {
				overlayRegion(skin, face, HAT_X, HAT_Y);
			}
			BufferedImage scaled = scale(face, 64, 64);
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			ImageIO.write(scaled, "png", out);
			return "data:image/png;base64," + Base64.getEncoder().encodeToString(out.toByteArray());
		} catch (Exception e) {
			return null;
		}
	}

	private static void copyRegion(BufferedImage source, BufferedImage target, int sx, int sy) {
		for (int y = 0; y < 8; y++) {
			for (int x = 0; x < 8; x++) {
				target.setRGB(x, y, source.getRGB(sx + x, sy + y));
			}
		}
	}

	private static void overlayRegion(BufferedImage source, BufferedImage target, int sx, int sy) {
		for (int y = 0; y < 8; y++) {
			for (int x = 0; x < 8; x++) {
				int src = source.getRGB(sx + x, sy + y);
				int alpha = (src >>> 24) & 0xFF;
				if (alpha == 0) continue;
				if (alpha == 255) {
					target.setRGB(x, y, src);
					continue;
				}
				int dst = target.getRGB(x, y);
				double a = alpha / 255.0;
				int r = (int) Math.round(((src >> 16) & 0xFF) * a + ((dst >> 16) & 0xFF) * (1 - a));
				int g = (int) Math.round(((src >> 8) & 0xFF) * a + ((dst >> 8) & 0xFF) * (1 - a));
				int b = (int) Math.round((src & 0xFF) * a + (dst & 0xFF) * (1 - a));
				target.setRGB(x, y, (0xFF << 24) | (r << 16) | (g << 8) | b);
			}
		}
	}

	private static BufferedImage scale(BufferedImage source, int width, int height) {
		BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
		for (int y = 0; y < height; y++) {
			int sy = y * source.getHeight() / height;
			for (int x = 0; x < width; x++) {
				int sx = x * source.getWidth() / width;
				out.setRGB(x, y, source.getRGB(sx, sy));
			}
		}
		return out;
	}
}
