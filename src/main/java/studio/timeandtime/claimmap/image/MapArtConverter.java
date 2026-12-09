package studio.timeandtime.claimmap.image;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Converts a stored PNG into {@code tilesW x tilesH} Vanilla Minecraft Map Art
 * ({@link Items#FILLED_MAP}) tiles so both Vanilla and TML-Android clients display it.
 */
public final class MapArtConverter {
	private MapArtConverter() {
	}

	public static List<ItemStack> createMapTiles(ServerLevel level, Path pngPath, ImageStore.ImageMeta meta)
			throws IOException {
		BufferedImage src = ImageIO.read(pngPath.toFile());
		if (src == null) throw new IOException("Cannot decode PNG");

		int tw = meta.tilesW();
		int th = meta.tilesH();
		int targetW = tw * 128;
		int targetH = th * 128;

		BufferedImage scaled = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = scaled.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(src, 0, 0, targetW, targetH, null);
		g.dispose();

		List<ItemStack> stacks = new ArrayList<>(tw * th);
		for (int ty = 0; ty < th; ty++) {
			for (int tx = 0; tx < tw; tx++) {
				MapId mapId = level.getFreeMapId();
				MapItemSavedData data = MapItemSavedData.createFresh(0, 0, (byte) 0, false, false, level.dimension());
				for (int y = 0; y < 128; y++) {
					for (int x = 0; x < 128; x++) {
						int argb = scaled.getRGB(tx * 128 + x, ty * 128 + y);
						int alpha = (argb >>> 24) & 0xFF;
						byte colorId = alpha < 64 ? 0 : nearestMapColor(argb);
						data.colors[y * 128 + x] = colorId;
					}
				}
				data = data.locked();
				data.setDirty();
				level.setMapData(mapId, data);

				ItemStack map = new ItemStack(Items.FILLED_MAP);
				map.set(DataComponents.MAP_ID, mapId);
				String title = (tw == 1 && th == 1)
						? "§6[รูป #" + meta.id() + "]"
						: "§6[รูป #" + meta.id() + "] §f(" + (tx + 1) + "," + (ty + 1) + "/" + tw + "x" + th + ")";
				map.set(DataComponents.CUSTOM_NAME, Component.literal(title));
				stacks.add(map);
			}
		}
		return stacks;
	}

	private static byte nearestMapColor(int argb) {
		int r = (argb >> 16) & 0xFF;
		int g = (argb >> 8) & 0xFF;
		int b = argb & 0xFF;
		int bestId = 0;
		long bestDist = Long.MAX_VALUE;
		for (int i = 4; i < 256; i++) {
			int rgb = MapColor.getColorFromPackedId(i);
			if (rgb == 0) continue;
			int cr = (rgb >> 16) & 0xFF;
			int cg = (rgb >> 8) & 0xFF;
			int cb = rgb & 0xFF;
			long dr = r - cr, dg = g - cg, db = b - cb;
			long dist = dr * dr * 2 + dg * dg * 4 + db * db * 3;
			if (dist < bestDist) {
				bestDist = dist;
				bestId = i;
			}
		}
		return (byte) bestId;
	}
}
