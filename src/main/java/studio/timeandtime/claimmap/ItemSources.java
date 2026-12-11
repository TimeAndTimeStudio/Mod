package studio.timeandtime.claimmap;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Locates the item stacks a player carries and can sell: their own inventory
 * and their ender chest. Items stored in containers around the world are not
 * listed — selling is from what the player carries only.
 *
 * <p>{@code ref} values are opaque to the browser and re-resolved on the server
 * thread, so a stale ref can never move an item the player no longer holds.
 *
 * <p>A {@link Context} lets the same code run for an online player (live
 * inventory) and for an offline player (inventory loaded from the saved player
 * data).
 */
public final class ItemSources {
	private static final int MAX_ENTRIES = 1000;

	/**
	 * One sellable stack. {@code ref} is what the server re-resolves; the
	 * slot/coordinate fields are for the player-item JSON cache and the web UI.
	 */
	public record Entry(String ref, String area, String itemId, String label, int count,
			String container, int slot, String dimension, Integer x, Integer y, Integer z) {
	}

	/** Everything needed to list the item stacks one player carries. */
	public record Context(UUID uuid, ServerLevel level, Container inventory, Container ender, BlockPos near) {
		public static Context online(ServerPlayer player) {
			return new Context(player.getUUID(), player.level(), player.getInventory(),
					player.getEnderChestInventory(), player.blockPosition());
		}
	}

	private ItemSources() {
	}

	/** Scans only the player's inventory and ender chest (cheap tick refresh). */
	public static List<Entry> listCarried(ServerPlayer player) {
		if (player == null) return List.of();
		return listCarried(Context.online(player));
	}

	public static List<Entry> listCarried(Context ctx) {
		List<Entry> out = new ArrayList<>();
		if (ctx == null || ctx.level() == null) return out;
		addCarried(out, ctx, Collections.newSetFromMap(new IdentityHashMap<>()));
		return out;
	}

	private static void addCarried(List<Entry> out, Context ctx, Set<Container> seen) {
		String dim = ctx.level().dimension().identifier().toString();
		Integer px = ctx.near() == null ? null : ctx.near().getX();
		Integer py = ctx.near() == null ? null : ctx.near().getY();
		Integer pz = ctx.near() == null ? null : ctx.near().getZ();

		Container inv = ctx.inventory();
		if (inv != null) {
			seen.add(inv);
			for (int i = 0; i < inv.getContainerSize() && out.size() < MAX_ENTRIES; i++) {
				addEntry(out, "inv|" + i, areaForInventorySlot(i), "inventory", i, dim, px, py, pz,
						inv.getItem(i));
			}
		}

		Container ender = ctx.ender();
		if (ender != null && seen.add(ender)) {
			for (int i = 0; i < ender.getContainerSize() && out.size() < MAX_ENTRIES; i++) {
				addEntry(out, "ender|" + i, "Ender Chest", "ender_chest", i, dim, px, py, pz,
						ender.getItem(i));
			}
		}
	}

	private static void addEntry(List<Entry> out, String ref, String area, String container, int slot,
			String dimension, Integer x, Integer y, Integer z, ItemStack stack) {
		if (stack == null || stack.isEmpty()) return;
		ItemCodecs.ItemView view = ItemCodecs.view(stack);
		out.add(new Entry(ref, area, view.itemId(), view.label(), view.count(),
				container, slot, dimension, x, y, z));
	}

	private static String areaForInventorySlot(int slot) {
		if (slot >= 36 && slot <= 39) return "ชุดเกราะ";
		if (slot == 40) return "มือรอง";
		return "กระเป๋า";
	}
}
