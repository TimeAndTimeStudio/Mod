package studio.timeandtime.claimmap.skin;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkinAvatarRendererTest {

	@Test
	void rendersFaceFromFullSkin(@TempDir Path tmp) throws Exception {
		Path skin = tmp.resolve("steve.png");
		BufferedImage image = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
		for (int y = 8; y < 16; y++) {
			for (int x = 8; x < 16; x++) {
				image.setRGB(x, y, 0xFF00FF00);
			}
		}
		ImageIO.write(image, "png", skin.toFile());
		String uri = SkinAvatarRenderer.faceDataUri(skin);
		assertNotNull(uri);
		assertTrue(uri.startsWith("data:image/png;base64,"));
	}

	@Test
	void rejectsImageSmallerThanASkin(@TempDir Path tmp) throws Exception {
		Path skin = tmp.resolve("tiny.png");
		ImageIO.write(new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), "png", skin.toFile());
		assertNull(SkinAvatarRenderer.faceDataUri(skin));
	}

	@Test
	void missingFileReturnsNull() {
		assertNull(SkinAvatarRenderer.faceDataUri(Path.of("/nonexistent/timesmp-skin.png")));
	}
}
