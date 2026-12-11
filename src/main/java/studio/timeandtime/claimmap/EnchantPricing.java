package studio.timeandtime.claimmap;

import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a stack's enchantments into the sell / warehouse price bonus (the plan's
 * rarity-weighted "style B"). The arithmetic is pure and lives in
 * {@link PriceMath}; this class is only the glue to the item components, so a
 * test can cover the math without a live registry.
 *
 * <p>{@link EnchantmentHelper#getEnchantmentsForCrafting} reads
 * {@code DataComponents.ENCHANTMENTS} for gear and, for an enchanted book,
 * {@code DataComponents.STORED_ENCHANTMENTS}, so books are valued too.
 */
public final class EnchantPricing {
	private EnchantPricing() {
	}

	/**
	 * One {@link PriceMath.EnchantLevel} per enchantment on {@code stack}: its
	 * anvil cost (the rarity weight) and level. An enchantment whose anvil cost is
	 * not set falls back to {@code max(1, 10 / weight)}, so common ones stay cheap
	 * and rare ones stay valuable.
	 */
	public static List<PriceMath.EnchantLevel> levelsOf(ItemStack stack) {
		if (stack == null || stack.isEmpty()) return List.of();
		var enchantments = EnchantmentHelper.getEnchantmentsForCrafting(stack);
		if (enchantments == null || enchantments.isEmpty()) return List.of();
		List<PriceMath.EnchantLevel> levels = new ArrayList<>(enchantments.size());
		for (var entry : enchantments.entrySet()) {
			int level = entry.getIntValue();
			if (level <= 0) continue;
			Holder<Enchantment> holder = entry.getKey();
			if (holder == null || !holder.isBound()) continue;
			Enchantment enchantment = holder.value();
			int anvilCost = enchantment.getAnvilCost();
			if (anvilCost <= 0) {
				int weight = enchantment.getWeight();
				anvilCost = weight > 0 ? Math.max(1, 10 / weight) : 1;
			}
			levels.add(new PriceMath.EnchantLevel(anvilCost, level));
		}
		return levels;
	}

	/** The bonus percent {@code stack} adds under the config (0 when disabled). */
	public static int bonusPercent(ItemStack stack, ClaimMapConfig config) {
		if (config == null || !config.enchantSellBonusEnabled) return 0;
		return PriceMath.enchantBonusPercent(PriceMath.enchantPoints(levelsOf(stack)),
				config.enchantSellBonusPercentPerLevel, config.enchantSellBonusMaxPercent);
	}

	/** The bonus percent a warehouse row's stored item adds, after decoding its JSON. */
	public static int bonusPercent(ServerWarehouse.Row row, RegistryAccess access, ClaimMapConfig config) {
		if (row == null || config == null || !config.enchantSellBonusEnabled) return 0;
		if (row.itemJson() == null || row.itemJson().isBlank() || access == null) return 0;
		var decoded = ItemCodecs.decode(
				ServerWarehouse.deliveryJson(row.itemId(), row.itemJson()), access);
		return decoded.map(stack -> bonusPercent(stack, config)).orElse(0);
	}
}
