package studio.timeandtime.claimmap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * {@code /help} — a four-zone command guide with an admin row and
 * {@code /help <command>} detail cards.
 */
public final class HelpGui {
	private HelpGui() {
	}

	public record CommandInfo(
			String name,
			String category,
			List<String> syntax,
			String description,
			String cost,
			String cooldown,
			String example,
			List<String> related
	) {
	}

	private static final List<String> NAMES = List.of(
			"help", "wo", "main",
			"pay", "price", "sell", "buy", "ah", "order",
			"map", "claim", "home", "sethome", "delhome",
			"mail", "tpa", "sb", "skin",
			"worlds", "twhite", "timesmp");

	public static List<String> names() {
		return NAMES;
	}

	public static boolean hasCommand(String name) {
		return describe(name, null) != null;
	}

	private static String clean(String name) {
		if (name == null) return "";
		String out = name.trim().toLowerCase(Locale.ROOT);
		if (out.startsWith("/")) out = out.substring(1);
		int space = out.indexOf(' ');
		if (space >= 0) out = out.substring(0, space);
		return out;
	}

	/** Returns the detail card data, or {@code null} when the command is unknown. */
	public static CommandInfo describe(String rawName, ClaimMapConfig config) {
		String name = clean(rawName);
		String currency = config != null && config.currencyName != null ? config.currencyName : "Coin";
		String sethomeCost = config == null
				? "แยกชุดตามมิติ (main/nether/end)"
				: "แยกชุดตามมิติ — main ฟรีหลังแรก, nether เริ่ม "
						+ Money.format(Money.fromEria(HomeManager.HOME_COSTS_NETHER[0])) + " " + currency
						+ ", end เริ่ม " + Money.format(Money.fromEria(HomeManager.HOME_COSTS_END[0])) + " " + currency;
		return switch (name) {
			case "help" -> new CommandInfo("help", "พื้นฐาน",
					List.of("/help", "/help <คำสั่ง>"),
					"เปิดคู่มือคำสั่งทั้งหมด หรือดูรายละเอียดของคำสั่งเดียว",
					"ฟรี", "ไม่มี", "/help sethome", List.of("wo", "main"));
			case "wo" -> new CommandInfo("wo", "พื้นฐาน",
					List.of("/wo", "/wo <คำค้น>"),
					"เปิดเมนูเลือกโลกที่เปิดให้เล่น และวาร์ปไปโลกนั้น",
					"ฟรี", "ไม่มี", "/wo lobby", List.of("main"));
			case "main" -> new CommandInfo("main", "พื้นฐาน",
					List.of("/main"),
					"วาร์ปกลับโลกหลัก (main) ณ ตำแหน่งเดิมของคุณ",
					"ฟรี", "รอวาร์ป 5 วินาที", "/main", List.of("wo"));
			case "pay" -> new CommandInfo("pay", "เศรษฐกิจ",
					List.of("/pay <ชื่อผู้เล่น> <จำนวน>"),
					"โอนเงินให้ผู้เล่นคนอื่น (ใส่ทศนิยมได้ 2 ตำแหน่ง)",
					"ตามจำนวนที่โอน (ไม่มีค่าธรรมเนียม)", "ไม่มี", "/pay Steve 1000", List.of("sb"));
			case "price" -> new CommandInfo("price", "เศรษฐกิจ",
					List.of("/price"),
					"ดูราคารับซื้อของเซิร์ฟเวอร์ แยกตามหมวดหมู่ (ถือไอเท็มในมือเพื่อดูรายละเอียดทันที)",
					"ฟรี", "ไม่มี", "/price", List.of("sell"));
			case "sell" -> new CommandInfo("sell", "เศรษฐกิจ",
					List.of("/sell", "/sell hand", "/sell all"),
					"ขายไอเท็มให้เซิร์ฟเวอร์เป็นเงินเข้ากระเป๋าทันที",
					"ฟรี (ได้รับเงินตามราคารับซื้อ)", "ไม่มี", "/sell", List.of("price", "buy"));
			case "buy" -> new CommandInfo("buy", "เศรษฐกิจ",
					List.of("/buy", "/sell hand <ราคา>", "/buy cancel <รหัส>"),
					"ตลาดซื้อขายระหว่างผู้เล่นแบบราคาคงที่ ใครซื้อก่อนได้ก่อน",
					"ตามราคาที่ผู้เล่นตั้ง", "ไม่มี", "/buy", List.of("sell", "mail"));
			case "ah" -> new CommandInfo("ah", "เศรษฐกิจ",
					List.of("/ah", "/ah list", "/ah sell <ราคาเริ่ม> [ชม.]", "/ah bid <รหัส> <ราคา>",
							"/ah cell <cx,cz> <ราคาเริ่ม> [ชม.]", "/ah cancel <รหัส>"),
					"ตลาดประมูลไอเท็มและโฉนดที่ดินระหว่างผู้เล่น — แข่งราคา ไม่มีซื้อทันที",
					"ลงประมูลฟรี; ขายได้หักค่าธรรมเนียม 5%", "ไม่มี", "/ah sell 100 24",
					List.of("mail", "claim"));
			case "order" -> new CommandInfo("order", "เศรษฐกิจ",
					List.of("/order", "/order list", "/order cancel <รหัส>"),
					"ลงออเดอร์ว่าต้องการของอะไร จำนวนเท่าไร ราคาเท่าไร — ระบบกันเงินไว้ให้",
					"กันเงิน price × count ไว้จนมีคนส่งของ (ไม่โดนหักถ้าไม่มีคนส่ง)", "ไม่มี",
					"/order (ถือของในมือ)", List.of("ah", "mail", "price"));
			case "map" -> new CommandInfo("map", "ที่ดิน & บ้าน",
					List.of("/map", "/claim"),
					"เปิดแผนที่เรดาร์เพื่อดูและซื้อ/จัดการที่ดินรอบตัว",
					"ราคาที่ดินเปลี่ยนตามตลาด — ดูราคาปัจจุบันได้ที่ /map", "ไม่มี", "/map", List.of("claim"));
			case "claim" -> new CommandInfo("claim", "ที่ดิน & บ้าน",
					List.of("/claim add <ชื่อ>", "/claim remove <ชื่อ>", "/claim tf <ชื่อ>",
							"/claim at <ราคา> [ชม.]", "/claim tp <cx,cz>"),
					"ให้สิทธิ์เพื่อน โอนกรรมสิทธิ์ ประมูล หรือวาร์ปไปแปลงที่ดิน",
					"ราคาที่ดินเปลี่ยนตามตลาด; การวาร์ปฟรี", "วาร์ปที่ดินรอ 5 วินาที", "/claim tp 0,0", List.of("map"));
			case "home" -> new CommandInfo("home", "ที่ดิน & บ้าน",
					List.of("/home", "/home <ชื่อ>"),
					"เปิดเมนูบ้านหรือวาร์ปไปบ้านที่บันทึกไว้",
					"ฟรี", "รอวาร์ป 5 วินาที", "/home base", List.of("sethome", "delhome"));
			case "sethome" -> new CommandInfo("sethome", "ที่ดิน & บ้าน",
					List.of("/sethome [ชื่อ]"),
					"บันทึกตำแหน่งบ้าน ณ จุดที่ยืนอยู่ (บ้านแต่ละมิติแยกกัน)",
					sethomeCost, "ไม่มี", "/sethome base", List.of("home", "delhome"));
			case "delhome" -> new CommandInfo("delhome", "ที่ดิน & บ้าน",
					List.of("/delhome <ชื่อ>"),
					"ลบจุดเซฟบ้านที่ไม่ได้ใช้แล้ว",
					"ฟรี", "ไม่มี", "/delhome base", List.of("home"));
			case "mail" -> new CommandInfo("mail", "สังคม & เดินทาง",
					List.of("/mail"),
					"เปิดกล่องพัสดุรับไอเท็มที่ชนะประมูลหรือของที่ขายไม่ออก",
					"ฟรี", "ไม่มี", "/mail", List.of("ah", "buy"));
			case "tpa" -> new CommandInfo("tpa", "สังคม & เดินทาง",
					List.of("/tpa", "/tpa <ชื่อผู้เล่น>", "/tpa accept", "/tpa deny", "/tpa cancel"),
					"ส่งคำขอวาร์ปไปหาเพื่อน หรือตอบรับ/ปฏิเสธคำขอ",
					"ฟรี", "รอวาร์ป 5 วินาที", "/tpa Steve", List.of("main"));
			case "sb" -> new CommandInfo("sb", "สังคม & เดินทาง",
					List.of("/sb", "/sb deaths", "/sb money", "/sb walked", "/sb sales"),
					"กระดานคะแนน 4 หน้า: จำนวนการตาย, เงินคงเหลือ, ระยะเดิน, จำนวนชิ้นที่ขาย",
					"ฟรี", "ไม่มี", "/sb walked", List.of("pay"));
			case "skin" -> new CommandInfo("skin", "สังคม & เดินทาง",
					List.of("/skin url <ลิงก์ PNG> [steve|alex]", "/skin model steve|alex"),
					"เปลี่ยนสกินจากลิงก์รูป PNG (ใน Discord ใช้ /skin url ได้เช่นกัน)",
					"ฟรี", "ตามที่แอดมินตั้ง (Discord)", "/skin url https://example.com/skin.png", List.of("help"));
			case "worlds" -> new CommandInfo("worlds", "แอดมิน",
					List.of("/worlds list", "/worlds scan", "/worlds spawncheck"),
					"จัดการและตรวจสอบโลกของเซิร์ฟเวอร์ (เฉพาะแอดมิน)",
					"ฟรี", "ไม่มี", "/worlds list", List.of("wo", "main"));
			case "twhite" -> new CommandInfo("twhite", "แอดมิน",
					List.of("/twhite <ชื่อผู้เล่น>"),
					"เพิ่ม/ถอดชื่อในรายการที่อนุญาตให้เข้าเซิร์ฟเวอร์ (เฉพาะแอดมิน)",
					"ฟรี", "ไม่มี", "/twhite Steve", List.of("timesmp"));
			case "timesmp" -> new CommandInfo("timesmp", "แอดมิน",
					List.of("/timesmp reload", "/timesmp here"),
					"โหลด config ใหม่หรือดูข้อมูลแปลงที่ยืนอยู่ (เฉพาะแอดมิน)",
					"ฟรี", "ไม่มี", "/timesmp reload", List.of("worlds"));
			default -> null;
		};
	}

	public static void open(ServerPlayer player, RegionManager regions, ClaimMapConfig config,
			EconomyManager economy, PriceService prices, ShopManager shop,
			AuctionManager auctions, MailboxManager mailbox) {
		SimpleContainer container = new SimpleContainer(54);
		String currency = config != null ? config.currencyName : "Coin";

		container.setItem(4, GuiButtons.button(
				GuiButtons.BRAND,
				Component.literal("§6§lTime SMP §e- ศูนย์ช่วยเหลือและคำสั่ง"),
				List.of(
						Component.literal("§7คู่มือคำสั่งทั้งหมด แบ่งเป็น 4 โซน + แอดมิน"),
						Component.literal("§7--------------------------------"),
						Component.literal("§fคลิกปุ่มเพื่อใช้งาน หรือพิมพ์ §e/help <คำสั่ง>"),
						Component.literal("§7ตัวอย่าง: §e/help sethome"),
						Component.literal("§7--------------------------------"),
						Component.literal("§7สกุลเงิน: §a" + currency),
						Component.literal("§eกด Esc เพื่อปิดหน้าต่าง")
				)));

		// ---- zone 1: basics ------------------------------------------------
		container.setItem(10, zoneButton(GuiButtons.HELP, "§f§lพื้นฐาน",
				List.of(
						Component.literal("§e/help §7- เปิดคู่มือนี้"),
						Component.literal("§e/help <คำสั่ง> §7- ดูรายละเอียดคำสั่ง"),
						Component.literal("§8[คลิก] ดูรายละเอียด /help"))));
		container.setItem(12, zoneButton(GuiButtons.WARP, "§b§lเลือกโลก §f(/wo)",
				List.of(
						Component.literal("§e/wo §7- เปิดเมนูเลือกโลก"),
						Component.literal("§e/wo <คำค้น> §7- ค้นหาโลก"),
						Component.literal("§8[คลิก] เปิดเมนูเลือกโลก"))));
		container.setItem(14, zoneButton(GuiButtons.WARP, "§a§lกลับโลกหลัก §f(/main)",
				List.of(
						Component.literal("§e/main §7- วาร์ปกลับโลกหลัก"),
						Component.literal("§7ค่าใช้จ่าย: §aฟรี §7| คูลดาวน์: §e5 วินาที"),
						Component.literal("§8[คลิก] ดูรายละเอียด /main"))));

		// ---- zone 2: economy ----------------------------------------------
		container.setItem(18, zoneButton(GuiButtons.COIN, "§6§lการเงิน §f(/pay)",
				List.of(
						Component.literal("§e/pay <ชื่อ> <จำนวน> §7- โอนเงิน"),
						Component.literal("§7พิมพ์ §b/pay §7เพื่อเลือกชื่อผู้รับจากรายชื่อ"),
						Component.literal("§7ตัวอย่าง: §b/pay Steve 1000"),
						Component.literal("§8[คลิก] ดูรายละเอียด /pay"))));
		container.setItem(20, zoneButton(GuiButtons.TAG, "§e§lราคากลาง §f(/price)",
				List.of(
						Component.literal("§e/price §7- ดูราคารับซื้อแยกหมวด"),
						Component.literal("§7ราคาไอเท็มในมือแสดงใต้ hotbar ~3 วิ เมื่อเปลี่ยนของ"),
						Component.literal("§8[คลิก] เปิดหน้าต่างราคา"))));
		container.setItem(22, zoneButton(GuiButtons.CART, "§a§lขายของ §f(/sell)",
				List.of(
						Component.literal("§e/sell §7- เปิดหน้าต่างขายของ"),
						Component.literal("§e/sell hand §7- ขายไอเท็มในมือ"),
						Component.literal("§7รับเงินทันทีตามราคารับซื้อ"),
						Component.literal("§8[คลิก] เปิดหน้าต่างขายของ"))));
		container.setItem(24, zoneButton(GuiButtons.CART, "§a§lตลาดผู้เล่น §f(/buy)",
				List.of(
						Component.literal("§e/buy §7- ซื้อของจากผู้เล่นคนอื่น"),
						Component.literal("§e/sell hand <ราคา> §7- ลงขายของในมือ"),
						Component.literal("§e/buy cancel <รหัส> §7- ยกเลิกการลงขาย"),
						Component.literal("§8[คลิก] เปิดตลาดผู้เล่น"))));
		container.setItem(26, zoneButton(GuiButtons.GAVEL, "§6§lประมูล §f(/ah)",
				List.of(
						Component.literal("§e/ah §7- เปิดตลาดประมูล"),
						Component.literal("§e/ah list §7- ดูรายการผ่านแชท"),
						Component.literal("§e/ah sell <ราคาเริ่ม> [ชม.] §7- ลงประมูลของในมือ"),
						Component.literal("§e/ah bid <รหัส> <ราคา> §7- เสนอราคา"),
						Component.literal("§e/ah cell <cx,cz> <ราคาเริ่ม> §7- ประมูลที่ดิน"),
						Component.literal("§e/ah cancel <รหัส> §7- ยกเลิก (ยังไม่มีผู้เสนอราคา)"),
						Component.literal("§7ขายได้หักค่าธรรมเนียม §e5%"),
						Component.literal("§8[คลิก] เปิดตลาดประมูล"))));

		// ---- zone 3: land & home ------------------------------------------
		container.setItem(28, zoneButton(GuiButtons.MAP, "§a§lที่ดิน §f(/map, /claim)",
				List.of(
						Component.literal("§e/map §7- เปิดแผนที่เรดาร์ 7x5 แปลง"),
						Component.literal("§e/claim add|remove|tf <ชื่อ> §7- จัดการสิทธิ์"),
						Component.literal("§e/claim at <ราคา> [ชม.] §7- ประมูลโฉนด"),
						Component.literal("§e/claim tp <cx,cz> §7- วาร์ปไปแปลง"),
						Component.literal("§7ราคาที่ดิน: §6ดูได้ที่ /map"),
						Component.literal("§8[คลิก] เปิดแผนที่ที่ดิน"))));
		container.setItem(30, zoneButton(GuiButtons.WARP, "§6§lบ้าน §f(/home, /sethome)",
				List.of(
						Component.literal("§e/home §7- เปิดเมนูบ้าน"),
						Component.literal("§e/home <ชื่อ> §7- วาร์ปไปบ้าน"),
						Component.literal("§e/sethome [ชื่อ] §7- บันทึกบ้าน"),
						Component.literal("§7บ้านแยกชุดตามมิติ: §fmain §7/ §fnether §7/ §fend"),
						Component.literal("§7main หลังแรก§aฟรี §7• nether เริ่ม §65,000 §7• end เริ่ม §610,000"),
						Component.literal("§8[คลิก] เปิดเมนูบ้าน"))));
		container.setItem(32, zoneButton(GuiButtons.ABANDON, "§c§lลบบ้าน §f(/delhome)",
				List.of(
						Component.literal("§e/delhome <ชื่อ> §7- ลบจุดเซฟบ้าน"),
						Component.literal("§7ค่าใช้จ่าย: §aฟรี"),
						Component.literal("§8[คลิก] ดูรายละเอียด /delhome"))));

		// ---- zone 4: social & travel --------------------------------------
		container.setItem(37, zoneButton(GuiButtons.PARCEL, "§d§lกล่องพัสดุ §f(/mail)",
				List.of(
						Component.literal("§e/mail §7- รับของที่ชนะประมูล/ขายไม่ออก"),
						Component.literal("§8[คลิก] เปิดกล่องพัสดุ"))));
		container.setItem(39, zoneButton(GuiButtons.WARP, "§c§lวาร์ปหาเพื่อน §f(/tpa)",
				List.of(
						Component.literal("§e/tpa <ชื่อ> §7- ขอวาร์ปไปหาเพื่อน"),
						Component.literal("§e/tpa accept|deny|cancel §7- ตอบรับ/ปฏิเสธ"),
						Component.literal("§7คูลดาวน์: §e5 วินาที"),
						Component.literal("§8[คลิก] เปิดเมนูวาร์ป"))));
		container.setItem(41, zoneButton(GuiButtons.TAG, "§e§lกระดานคะแนน §f(/sb)",
				List.of(
						Component.literal("§e/sb deaths §7- จำนวนการตาย"),
						Component.literal("§e/sb money §7- เงินคงเหลือ"),
						Component.literal("§e/sb walked §7- ระยะเดิน"),
						Component.literal("§e/sb sales §7- จำนวนชิ้นที่ขาย"),
						Component.literal("§8[คลิก] เปิดกระดานคะแนน"))));
		container.setItem(43, zoneButton(GuiButtons.CHAT, "§b§lสกิน §f(/skin)",
				List.of(
						Component.literal("§e/skin url <ลิงก์ PNG> §7- เปลี่ยนสกิน"),
						Component.literal("§e/skin model steve|alex §7- เลือกรุ่นแขน"),
						Component.literal("§7ใน Discord ใช้ §b/skin url §7ได้เช่นกัน"),
						Component.literal("§8[คลิก] ดูรายละเอียด /skin"))));

		// ---- admin row (only for operators) -------------------------------
		boolean admin = player.createCommandSourceStack().permissions()
				.hasPermission(Permissions.COMMANDS_ADMIN);
		if (admin) {
			container.setItem(46, zoneButton(GuiButtons.GEAR, "§4§lโลก §f(/worlds)",
					List.of(
							Component.literal("§e/worlds list §7- ดูรายชื่อโลก"),
							Component.literal("§e/worlds scan §7- สแกนโลกใหม่"),
							Component.literal("§e/worlds spawncheck §7- ตรวจจุดเกิด"),
							Component.literal("§cเฉพาะแอดมิน"),
							Component.literal("§8[คลิก] ดูรายละเอียด /worlds"))));
			container.setItem(48, zoneButton(GuiButtons.GEAR, "§4§lไวท์ลิสต์ §f(/twhite)",
					List.of(
							Component.literal("§e/twhite <ชื่อผู้เล่น> §7- เพิ่ม/ถอดไวท์ลิสต์"),
							Component.literal("§cเฉพาะแอดมิน"),
							Component.literal("§8[คลิก] ดูรายละเอียด /twhite"))));
			container.setItem(50, zoneButton(GuiButtons.GEAR, "§4§lจัดการเซิร์ฟเวอร์ §f(/timesmp)",
					List.of(
							Component.literal("§e/timesmp reload §7- โหลด config ใหม่"),
							Component.literal("§e/timesmp here §7- ดูข้อมูลแปลง"),
							Component.literal("§cเฉพาะแอดมิน"),
							Component.literal("§8[คลิก] ดูรายละเอียด /timesmp"))));
		}

		container.setItem(53, GuiButtons.button(GuiButtons.HELP,
				Component.literal("§fคำแนะนำ: ปิดเมนูด้วย §eEsc"),
				List.of(
						Component.literal("§7ทุกเมนู GUI ปิดได้ด้วย §eEsc"),
						Component.literal("§7พิมพ์ §b/help <คำสั่ง> §7เพื่อดูรายละเอียด"),
						Component.literal("§7เช่น §b/help sethome §7หรือ §b/help sb"))));

		VirtualChestMenu.open(
				player,
				Component.literal("§0คู่มือการใช้งานคำสั่ง (Help)"),
				6,
				true,
				container,
				(slotIndex, button, clickedStack, sp) -> {
					switch (slotIndex) {
						case 10 -> openDetail(sp, "help", config);
						case 12 -> runCommand(sp, "wo");
						case 14 -> openDetail(sp, "main", config);
						case 18 -> openDetail(sp, "pay", config);
						case 20 -> runCommand(sp, "price");
						case 22 -> runCommand(sp, "sell");
						case 24 -> runCommand(sp, "buy");
						case 26 -> runCommand(sp, "ah");
						case 28 -> runCommand(sp, "map");
						case 30 -> runCommand(sp, "home");
						case 32 -> openDetail(sp, "delhome", config);
						case 37 -> runCommand(sp, "mail");
						case 39 -> runCommand(sp, "tpa");
						case 41 -> {
							if (ClaimMap.instance() != null) {
								ScoreboardGui.open(sp, ClaimMap.instance().accounts(),
										ClaimMap.instance().economy(), config,
										ClaimMap.instance().salesTracker(), ScoreboardGui.PAGE_DEATHS, 0);
							}
						}
						case 43 -> openDetail(sp, "skin", config);
						case 46 -> openDetail(sp, "worlds", config);
						case 48 -> openDetail(sp, "twhite", config);
						case 50 -> openDetail(sp, "timesmp", config);
						default -> {
						}
					}
				},
				null
		);
	}

	/** One-card detail page used by {@code /help <command>} and the buttons. */
	public static void openDetail(ServerPlayer player, String command, ClaimMapConfig config) {
		CommandInfo info = describe(command, config);
		if (info == null) {
			player.sendSystemMessage(Component.literal(
					"§cไม่พบคำสั่ง §e/" + clean(command) + "§c — พิมพ์ §e/help §cเพื่อดูรายการทั้งหมด"));
			return;
		}
		String currency = config != null && config.currencyName != null ? config.currencyName : "Coin";
		SimpleContainer container = new SimpleContainer(54);

		List<Component> lore = new ArrayList<>();
		lore.add(Component.literal("§7หมวด: §f" + info.category()));
		lore.add(Component.literal("§7--------------------------------"));
		lore.add(Component.literal("§f" + info.description()));
		lore.add(Component.literal("§7--------------------------------"));
		lore.add(Component.literal("§eรูปแบบคำสั่ง:"));
		for (String syntax : info.syntax()) {
			lore.add(Component.literal("§b" + syntax));
		}
		lore.add(Component.literal("§7--------------------------------"));
		lore.add(Component.literal("§eค่าใช้จ่าย: §a" + info.cost()));
		lore.add(Component.literal("§eคูลดาวน์: §a" + info.cooldown()));
		lore.add(Component.literal("§eตัวอย่าง: §b" + info.example()));
		lore.add(Component.literal("§eคำสั่งที่เกี่ยวข้อง: §b/"
				+ String.join("§7, §b/", info.related())));
		lore.add(Component.literal("§7--------------------------------"));
		lore.add(Component.literal("§7สกุลเงิน: §a" + currency));
		lore.add(Component.literal("§7(ไม่แสดงพิกัดใด ๆ)"));

		ItemStack card = GuiButtons.button(GuiButtons.HELP,
				Component.literal("§6§l/" + info.name() + " §f- " + info.category()), lore);
		container.setItem(22, card);

		container.setItem(49, GuiButtons.button(GuiButtons.BACK,
				Component.literal("§e§l← กลับหน้าคู่มือ"),
				List.of(Component.literal("§7กลับไปหน้ารวมทุกโซน"),
						Component.literal("§8[คลิก] เปิด /help"))));

		VirtualChestMenu.open(
				player,
				Component.literal("§0รายละเอียดคำสั่ง /" + info.name()),
				6,
				true,
				container,
				(slotIndex, button, clickedStack, sp) -> {
					if (slotIndex == 49) {
						runCommand(sp, "help");
					}
				},
				null
		);
	}

	/** Console/chat fallback for {@code /help <command>}. */
	public static List<Component> textHelp(String command, ClaimMapConfig config) {
		CommandInfo info = describe(command, config);
		if (info == null) {
			return List.of(Component.literal("§cไม่พบคำสั่ง §e/" + clean(command)
					+ "§c — พิมพ์ §e/help §cเพื่อดูรายการทั้งหมด"));
		}
		List<Component> out = new ArrayList<>();
		out.add(Component.literal("§6=== /" + info.name() + " (" + info.category() + ") ==="));
		out.add(Component.literal("§f" + info.description()));
		out.add(Component.literal("§eรูปแบบ:"));
		for (String syntax : info.syntax()) out.add(Component.literal("§b" + syntax));
		out.add(Component.literal("§eค่าใช้จ่าย: §a" + info.cost()));
		out.add(Component.literal("§eคูลดาวน์: §a" + info.cooldown()));
		out.add(Component.literal("§eตัวอย่าง: §b" + info.example()));
		out.add(Component.literal("§eเกี่ยวข้อง: §b/" + String.join("§7, §b/", info.related())));
		return out;
	}

	private static ItemStack zoneButton(String icon, String title, List<Component> lore) {
		return GuiButtons.button(icon, Component.literal(title), lore);
	}

	private static void runCommand(ServerPlayer player, String command) {
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) return;
		server.getCommands().performPrefixedCommand(player.createCommandSourceStack(), command);
	}
}
