package studio.timeandtime.claimmap.image;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.EconomyManager;
import studio.timeandtime.claimmap.ItemCodecs;
import studio.timeandtime.claimmap.MailboxManager;
import studio.timeandtime.claimmap.Money;
import studio.timeandtime.claimmap.TxResult;

import java.util.List;

/**
 * {@code /img} commands: strictly private per linked player account;
 * costs 10,000 coins per image redeemed.
 */
public final class ImageCommands {
	public static final long IMAGE_PRICE_ERIA = 10_000L;

	private ImageCommands() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
			ImageStore store, EconomyManager economy, ClaimMapConfig config, MailboxManager mailbox) {
		dispatcher.register(Commands.literal("img")
				.requires(src -> src.getPlayer() != null)
				.executes(ctx -> listOwned(ctx.getSource(), store, config))
				.then(Commands.literal("list").executes(ctx -> listOwned(ctx.getSource(), store, config)))
				.then(Commands.literal("get")
						.then(Commands.argument("id", IntegerArgumentType.integer(1))
								.executes(ctx -> getOwned(ctx.getSource(), store, economy, config, mailbox,
										IntegerArgumentType.getInteger(ctx, "id")))))
				.then(Commands.literal("delete")
						.then(Commands.argument("id", IntegerArgumentType.integer(1))
								.executes(ctx -> deleteOwned(ctx.getSource(), store,
										IntegerArgumentType.getInteger(ctx, "id")))))
				.then(Commands.literal("del")
						.then(Commands.argument("id", IntegerArgumentType.integer(1))
								.executes(ctx -> deleteOwned(ctx.getSource(), store,
										IntegerArgumentType.getInteger(ctx, "id")))))
				.then(Commands.literal("clear")
						.executes(ctx -> clearOwned(ctx.getSource(), store))));
	}

	private static int listOwned(CommandSourceStack src, ImageStore store, ClaimMapConfig config) {
		ServerPlayer p = src.getPlayer();
		if (p == null || store == null) return 0;
		List<ImageStore.ImageMeta> list = store.listOwned(p.getUUID());
		if (list.isEmpty()) {
			p.sendSystemMessage(Component.literal("§7คุณยังไม่มีรูปที่อัปโหลด — ใช้คำสั่ง §b/uploadimage §7บน Discord เพื่ออัปโหลด"));
			return 1;
		}
		String cur = config != null ? config.currencyName : "เหรียญ";
		StringBuilder sb = new StringBuilder("§6[รูปภาพของคุณ (" + list.size() + "/" + ImageStore.MAX_PER_PLAYER + ")] §7(ค่าสร้าง 10,000 " + cur + "/รูป)");
		for (ImageStore.ImageMeta m : list) {
			sb.append("\n§e#").append(m.id()).append(" §fขนาด ").append(m.tilesW()).append("×").append(m.tilesH())
					.append(" §7— รับรูป: §a/img get ").append(m.id())
					.append(" §7| ลบ: §c/img del ").append(m.id());
		}
		sb.append("\n§7(ลบทั้งหมด: §c/img clear§7)");
		p.sendSystemMessage(Component.literal(sb.toString()));
		return 1;
	}

	private static int getOwned(CommandSourceStack src, ImageStore store, EconomyManager economy,
			ClaimMapConfig config, MailboxManager mailbox, int id) {
		ServerPlayer p = src.getPlayer();
		if (p == null || store == null) return 0;
		ImageStore.ImageMeta meta = store.getOwned(id, p.getUUID());
		if (meta == null) {
			p.sendSystemMessage(Component.literal("§cไม่พบรูป #" + id + " ในบัญชีของคุณ (ไม่สามารถดึงรูปของคนอื่นได้)"));
			return 0;
		}
		long costUnits = Money.fromEria(IMAGE_PRICE_ERIA);
		String cur = config != null ? config.currencyName : "เหรียญ";
		economy.ensureAccount(p.getUUID());
		TxResult tx = economy.withdraw(p.getUUID(), costUnits, "image.create", "img_" + id);
		if (tx != TxResult.OK) {
			p.sendSystemMessage(Component.literal("§cยอดเงินไม่พอ (ต้องใช้ §e10,000 " + cur + "§c ต่อรูป)"));
			return 0;
		}
		try {
			List<ItemStack> tiles = MapArtConverter.createMapTiles(p.level(), store.imagePath(p.getUUID(), id), meta);
			if (mailbox == null) {
				economy.deposit(p.getUUID(), costUnits, "image.refund", "img_refund_" + id);
				p.sendSystemMessage(Component.literal("§cระบบกล่องพัสดุ (/mail) ยังไม่พร้อมใช้งาน (คืนเงินแล้ว)"));
				return 0;
			}
			int mailed = 0;
			int tileIdx = 0;
			long now = System.currentTimeMillis();
			for (ItemStack s : tiles) {
				tileIdx++;
				String itemJson = ItemCodecs.encode(s, p.level().registryAccess());
				String mailId = "mb_img_" + id + "_" + now + "_" + tileIdx;
				String label = "รูป #" + id + " (แผ่น " + tileIdx + "/" + tiles.size() + ")";
				if (mailbox.add(p.getUUID(), new MailboxManager.MailEntry(
						mailId, itemJson, "minecraft:filled_map", s.getCount(), label, "image:" + id, now))) {
					mailed++;
				}
			}
			if (mailed == 0) {
				economy.deposit(p.getUUID(), costUnits, "image.refund", "img_refund_" + id);
				p.sendSystemMessage(Component.literal("§cกล่องพัสดุ (/mail) เต็ม ไม่สามารถส่งรูปได้ (คืนเงินแล้ว)"));
				return 0;
			}
			p.sendSystemMessage(Component.literal("§a[รูปภาพ] §fสร้างรูป §e#" + id + " (" + meta.tilesW() + "×" + meta.tilesH()
					+ ") §fแล้ว หักเงิน §610,000 " + cur + " §e— ส่งเข้ากล่องพัสดุ /mail จำนวน " + mailed + " แผ่นแล้ว"));
			return 1;
		} catch (Exception e) {
			economy.deposit(p.getUUID(), costUnits, "image.refund", "img_refund_" + id);
			p.sendSystemMessage(Component.literal("§cสร้างรูปไม่สำเร็จ (คืนเงินแล้ว): " + e.getMessage()));
			return 0;
		}
	}

	private static int deleteOwned(CommandSourceStack src, ImageStore store, int id) {
		ServerPlayer p = src.getPlayer();
		if (p == null || store == null) return 0;
		if (store.deleteOwned(id, p.getUUID())) {
			p.sendSystemMessage(Component.literal("§aลบรูป #" + id + " ออกจากบัญชีของคุณแล้ว"));
			return 1;
		}
		p.sendSystemMessage(Component.literal("§cไม่พบรูป #" + id + " ในบัญชีของคุณ"));
		return 0;
	}

	private static int clearOwned(CommandSourceStack src, ImageStore store) {
		ServerPlayer p = src.getPlayer();
		if (p == null || store == null) return 0;
		List<ImageStore.ImageMeta> list = store.listOwned(p.getUUID());
		if (list.isEmpty()) {
			p.sendSystemMessage(Component.literal("§7คุณไม่มีรูปภาพในบัญชี"));
			return 1;
		}
		int removed = 0;
		for (ImageStore.ImageMeta m : list) {
			if (store.deleteOwned(m.id(), p.getUUID())) removed++;
		}
		p.sendSystemMessage(Component.literal("§aลบรูปทั้งหมด §e" + removed + " §aรูปออกจากบัญชีของคุณแล้ว"));
		return 1;
	}
}
