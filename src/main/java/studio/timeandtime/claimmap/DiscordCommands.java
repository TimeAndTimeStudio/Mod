package studio.timeandtime.claimmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.List;

/** Slash-command payloads and small interaction parsing helpers. */
public final class DiscordCommands {
	private DiscordCommands() {
	}

	public static JsonArray guildCommands() {
		JsonArray commands = new JsonArray();

		JsonObject sb = new JsonObject();
		sb.addProperty("name", "sb");
		sb.addProperty("description", "ดูกระดานคะแนน Time SMP (5 หน้า)");
		JsonArray sbOptions = new JsonArray();

		JsonObject page = new JsonObject();
		page.addProperty("type", 3); // STRING
		page.addProperty("name", "page");
		page.addProperty("description", "เลือกหน้า: deaths, money, walked, sales, playtime");
		page.addProperty("required", false);
		JsonArray choices = new JsonArray();
		choices.add(choice("deaths", "จำนวนการตาย"));
		choices.add(choice("money", "เงินคงเหลือ"));
		choices.add(choice("walked", "ระยะเดิน"));
		choices.add(choice("sales", "จำนวนชิ้นที่ขาย"));
		choices.add(choice("playtime", "เวลาเล่น (ชั่วโมง)"));
		page.add("choices", choices);
		sbOptions.add(page);

		JsonObject limit = new JsonObject();
		limit.addProperty("type", 4); // INTEGER
		limit.addProperty("name", "limit");
		limit.addProperty("description", "จำนวนอันดับที่แสดง (5-25)");
		limit.addProperty("required", false);
		limit.addProperty("min_value", 5);
		limit.addProperty("max_value", 25);
		sbOptions.add(limit);

		sb.add("options", sbOptions);
		commands.add(sb);

		JsonObject time = new JsonObject();
		time.addProperty("name", "time");
		time.addProperty("description", "ดูเวลาในเกมและเวลาจริงของแต่ละโลก");
		JsonArray timeOptions = new JsonArray();
		JsonObject world = new JsonObject();
		world.addProperty("type", 3);
		world.addProperty("name", "world");
		world.addProperty("description", "ชื่อโลก (เว้นว่าง = ทุกโลก)");
		world.addProperty("required", false);
		timeOptions.add(world);
		time.add("options", timeOptions);
		commands.add(time);

		JsonObject skin = new JsonObject();
		skin.addProperty("name", "skin");
		skin.addProperty("description", "จัดการสกินของบัญชีที่ผูกไว้");
		JsonArray skinOptions = new JsonArray();

		JsonObject url = new JsonObject();
		url.addProperty("type", 1); // SUB_COMMAND
		url.addProperty("name", "url");
		url.addProperty("description", "เปลี่ยนสกินจากลิงก์ PNG (https)");
		JsonArray urlOptions = new JsonArray();
		JsonObject urlValue = new JsonObject();
		urlValue.addProperty("type", 3);
		urlValue.addProperty("name", "url");
		urlValue.addProperty("description", "ลิงก์รูป PNG ขนาด 64x64 หรือ 64x32");
		urlValue.addProperty("required", true);
		urlOptions.add(urlValue);
		JsonObject model = new JsonObject();
		model.addProperty("type", 3);
		model.addProperty("name", "model");
		model.addProperty("description", "รุ่นแขน");
		model.addProperty("required", false);
		JsonArray modelChoices = new JsonArray();
		modelChoices.add(choice("steve", "Steve (แขนปกติ)"));
		modelChoices.add(choice("alex", "Alex (แขนเรียว)"));
		model.add("choices", modelChoices);
		urlOptions.add(model);
		url.add("options", urlOptions);
		skinOptions.add(url);

		JsonObject upload = new JsonObject();
		upload.addProperty("type", 1); // SUB_COMMAND
		upload.addProperty("name", "upload");
		upload.addProperty("description", "เปลี่ยนสกินด้วยการอัปโหลดไฟล์ PNG (ไม่ต้องใช้ลิงก์)");
		JsonArray uploadOptions = new JsonArray();
		JsonObject uploadFile = new JsonObject();
		uploadFile.addProperty("type", 11); // ATTACHMENT
		uploadFile.addProperty("name", "file");
		uploadFile.addProperty("description", "ไฟล์สกิน PNG ขนาด 64x64 หรือ 64x32");
		uploadFile.addProperty("required", true);
		uploadOptions.add(uploadFile);
		JsonObject uploadModel = new JsonObject();
		uploadModel.addProperty("type", 3);
		uploadModel.addProperty("name", "model");
		uploadModel.addProperty("description", "รุ่นแขน");
		uploadModel.addProperty("required", false);
		JsonArray uploadChoices = new JsonArray();
		uploadChoices.add(choice("steve", "Steve (แขนปกติ)"));
		uploadChoices.add(choice("alex", "Alex (แขนเรียว)"));
		uploadModel.add("choices", uploadChoices);
		uploadOptions.add(uploadModel);
		upload.add("options", uploadOptions);
		skinOptions.add(upload);

		JsonObject whoami = new JsonObject();
		whoami.addProperty("type", 1);
		whoami.addProperty("name", "whoami");
		whoami.addProperty("description", "ดูว่าบัญชี Discord นี้ผูกกับชื่อในเกมอะไร");
		skinOptions.add(whoami);

		skin.add("options", skinOptions);
		commands.add(skin);

		JsonObject money = new JsonObject();
		money.addProperty("name", "m");
		money.addProperty("description", "ดูยอดเงินในเกมของบัญชีที่ผูกไว้");
		commands.add(money);

		JsonObject pay = new JsonObject();
		pay.addProperty("name", "pay");
		pay.addProperty("description", "โอนเงินในเกมให้ผู้เล่นคนอื่นจากบัญชีที่ผูกไว้");
		JsonArray payOptions = new JsonArray();
		JsonObject payPlayer = new JsonObject();
		payPlayer.addProperty("type", 3); // STRING
		payPlayer.addProperty("name", "player");
		payPlayer.addProperty("description", "ชื่อผู้เล่นปลายทางในเกม");
		payPlayer.addProperty("required", true);
		payPlayer.addProperty("autocomplete", true);
		payOptions.add(payPlayer);
		JsonObject payAmount = new JsonObject();
		payAmount.addProperty("type", 3); // STRING
		payAmount.addProperty("name", "amount");
		payAmount.addProperty("description", "จำนวนเงิน (ทศนิยมได้ 2 ตำแหน่ง เช่น 12.34)");
		payAmount.addProperty("required", true);
		payOptions.add(payAmount);
		pay.add("options", payOptions);
		commands.add(pay);

		JsonObject orders = new JsonObject();
		orders.addProperty("name", "order");
		orders.addProperty("description", "ดูกระดานออเดอร์ของเซิร์ฟเวอร์ (อ่านอย่างเดียว ลง/ส่งของต้องทําในเกม)");
		JsonArray ordersOptions = new JsonArray();
		JsonObject ordersList = new JsonObject();
		ordersList.addProperty("type", 1); // SUB_COMMAND
		ordersList.addProperty("name", "list");
		ordersList.addProperty("description", "ออเดอร์ที่เปิดอยู่ (สูงสุด 10 ใบ)");
		ordersOptions.add(ordersList);
		JsonObject ordersMine = new JsonObject();
		ordersMine.addProperty("type", 1);
		ordersMine.addProperty("name", "mine");
		ordersMine.addProperty("description", "ออเดอร์ของบัญชีที่ผูกไว้");
		ordersOptions.add(ordersMine);
		JsonObject ordersId = new JsonObject();
		ordersId.addProperty("type", 1);
		ordersId.addProperty("name", "id");
		ordersId.addProperty("description", "ดูออเดอร์ตามรหัส");
		JsonArray ordersIdOpts = new JsonArray();
		JsonObject ordersIdArg = new JsonObject();
		ordersIdArg.addProperty("type", 3); // STRING
		ordersIdArg.addProperty("name", "id");
		ordersIdArg.addProperty("description", "รหัสออเดอร์ เช่น or_xxxxx (พิมพ์แล้วกด TAB เลือกได้)");
		ordersIdArg.addProperty("required", true);
		ordersIdArg.addProperty("autocomplete", true);
		ordersIdOpts.add(ordersIdArg);
		ordersId.add("options", ordersIdOpts);
		ordersOptions.add(ordersId);
		orders.add("options", ordersOptions);
		commands.add(orders);

		JsonObject help = new JsonObject();
		help.addProperty("name", "help");
		help.addProperty("description", "คู่มือคําสั่งทั้งหมด ทั้งใน Discord และในเกม");
		JsonArray helpOptions = new JsonArray();
		JsonObject command = new JsonObject();
		command.addProperty("type", 3); // STRING
		command.addProperty("name", "command");
		command.addProperty("description", "ดูรายละเอียดของคําสั่งเดียว (เว้นว่าง = ดูทั้งหมด)");
		command.addProperty("required", false);
		helpOptions.add(command);
		help.add("options", helpOptions);
		commands.add(help);

		JsonObject uploadImg = new JsonObject();
		uploadImg.addProperty("name", "uploadimage");
		uploadImg.addProperty("description", "อัปโหลดรูปภาพส่วนตัวไปวางในเกม (เห็นเฉพาะคุณ, ค่าสร้าง 10,000 เหรียญ)");
		JsonArray imgOpts = new JsonArray();
		JsonObject fileOpt = new JsonObject();
		fileOpt.addProperty("type", 11); // ATTACHMENT
		fileOpt.addProperty("name", "file");
		fileOpt.addProperty("description", "ไฟล์รูปภาพ (PNG/JPG ไม่เกิน 5MB)");
		fileOpt.addProperty("required", true);
		imgOpts.add(fileOpt);
		JsonObject sizeOpt = new JsonObject();
		sizeOpt.addProperty("type", 3); // STRING
		sizeOpt.addProperty("name", "size");
		sizeOpt.addProperty("description", "ขนาดกรอบรูปในเกม (ค่าเริ่มต้น 1x1)");
		sizeOpt.addProperty("required", false);
		JsonArray sizeChoices = new JsonArray();
		sizeChoices.add(choice("1x1", "1×1 บล็อก (1 แผ่น)"));
		sizeChoices.add(choice("2x2", "2×2 บล็อก (4 แผ่น)"));
		sizeChoices.add(choice("3x2", "3×2 บล็อก (6 แผ่น)"));
		sizeChoices.add(choice("3x3", "3×3 บล็อก (9 แผ่น)"));
		sizeChoices.add(choice("4x3", "4×3 บล็อก (12 แผ่น)"));
		sizeChoices.add(choice("4x4", "4×4 บล็อก (16 แผ่น)"));
		sizeOpt.add("choices", sizeChoices);
		imgOpts.add(sizeOpt);
		uploadImg.add("options", imgOpts);
		commands.add(uploadImg);

		JsonObject myImages = new JsonObject();
		myImages.addProperty("name", "myimages");
		myImages.addProperty("description", "ดูรายการรูปภาพทั้งหมดในบัญชีของคุณ (เห็นเฉพาะคุณ)");
		commands.add(myImages);

		JsonObject deleteImg = new JsonObject();
		deleteImg.addProperty("name", "deleteimage");
		deleteImg.addProperty("description", "ลบรูปภาพออกจากบัญชีของคุณ (ใส่เลขรูป หรือพิมพ์ all เพื่อลบทั้งหมด)");
		JsonArray delOpts = new JsonArray();
		JsonObject idOpt = new JsonObject();
		idOpt.addProperty("type", 3); // STRING
		idOpt.addProperty("name", "id");
		idOpt.addProperty("description", "เลขรูปที่ต้องการลบ เช่น 1 หรือพิมพ์ all เพื่อลบทั้งหมด");
		idOpt.addProperty("required", true);
		delOpts.add(idOpt);
		deleteImg.add("options", delOpts);
		commands.add(deleteImg);

		return commands;
	}

	private static JsonObject choice(String value, String label) {
		JsonObject c = new JsonObject();
		c.addProperty("name", label);
		c.addProperty("value", value);
		return c;
	}

	public static String subcommand(JsonObject data) {
		if (data == null || !data.has("options") || !data.get("options").isJsonArray()) return "";
		for (JsonElement element : data.getAsJsonArray("options")) {
			if (!element.isJsonObject()) continue;
			JsonObject option = element.getAsJsonObject();
			if (option.has("type") && option.get("type").getAsInt() == 1) {
				return option.has("name") ? option.get("name").getAsString() : "";
			}
		}
		return "";
	}

	public static String stringOption(JsonObject data, String name) {
		JsonElement value = findOption(data, name);
		return value != null && value.isJsonPrimitive() ? value.getAsString() : "";
	}

	public static int intOption(JsonObject data, String name, int fallback) {
		JsonElement value = findOption(data, name);
		try {
			return value != null && value.isJsonPrimitive() ? value.getAsInt() : fallback;
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	public static boolean boolOption(JsonObject data, String name, boolean fallback) {
		JsonElement value = findOption(data, name);
		try {
			return value != null && value.isJsonPrimitive() ? value.getAsBoolean() : fallback;
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	private static JsonElement findOption(JsonObject data, String name) {
		if (data == null || !data.has("options") || !data.get("options").isJsonArray()) return null;
		return findOption(data.getAsJsonArray("options"), name);
	}

	private static JsonElement findOption(JsonArray options, String name) {
		for (JsonElement element : options) {
			if (!element.isJsonObject()) continue;
			JsonObject option = element.getAsJsonObject();
			String optionName = option.has("name") ? option.get("name").getAsString() : "";
			if (name.equals(optionName) && option.has("value")) return option.get("value");
			if (option.has("options") && option.get("options").isJsonArray()) {
				JsonElement nested = findOption(option.getAsJsonArray("options"), name);
				if (nested != null) return nested;
			}
		}
		return null;
	}

	/** Maps the slash choices (and a few Thai aliases) to a scoreboard page. */
	public static int scoreboardPage(String value) {
		return switch (value == null ? "" : value.toLowerCase()) {
			case "money", "bal", "balance" -> ScoreboardGui.PAGE_MONEY;
			case "walked", "walk", "distance" -> ScoreboardGui.PAGE_WALKED;
			case "sales", "sell", "sold" -> ScoreboardGui.PAGE_SALES;
			case "playtime", "time", "hours" -> ScoreboardGui.PAGE_PLAYTIME;
			default -> ScoreboardGui.PAGE_DEATHS;
		};
	}

	public static List<String> pageChoices() {
		return List.of("deaths", "money", "walked", "sales", "playtime");
	}
}
