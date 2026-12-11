package studio.timeandtime.claimmap;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * File based configuration stored in {@code config/timesmp/timesmp.properties}.
 */
public final class ClaimMapConfig {
	public static final String FILE_NAME = "config/timesmp/timesmp.properties";

	private final Path file;
	private final Properties props = new Properties();

	public int cellSize = 500;
	public int freeCellsPerPlayer = 4;
	public int maxCellsPerPlayer = 0; // 0 = unlimited
	/** Comma separated whitelist of player names. Empty = no restriction. */
	public String players = "";
	/** Comma separated list of admin names. */
	public String admins = "";
	/** Validity of the 6 digit /link code. */
	public int linkCodeMinutes = 5;
	/** Validity of a session token. */
	public int sessionHours = 24;
	/** Display name of the currency. */
	public String currencyName = "เหรียญ";
	/** Money granted to a brand new player account, in whole eria (multiplied by 100 internally). */
	public long startingBalance = 0L;
	/** PBKDF2 work factor for in-game / web passwords. */
	public int pbkdf2Iterations = 210_000;
	/** Remote price API endpoint + access key (optional; empty by default to use local prices.json). */
	public String pricesUrl = "";
	public String pricesAccessKey = "";
	public int priceRefreshSeconds = 60;
	/** Shop percentages of the base price (integers, PHASES.md 4.2). */
	public int sellPercent = 70;
	public int buyPercent = 130;
	/** Enchantment bonus on sell / warehouse prices (rarity-weighted, style B). */
	public boolean enchantSellBonusEnabled = true;
	public int enchantSellBonusPercentPerLevel = 10;
	public int enchantSellBonusMaxPercent = 200;
	/** Items that can never be bought, sold or auctioned. */
	public String blockedItems = "bedrock,command_block,barrier";
	/** Maximum items per shop transaction (36 stacks x 64). */
	public int shopMaxQtyPerTx = 2304;
	/** Per-player, per-item daily buy quota. 0 = unlimited. */
	public int shopDailyBuyQty = 0;
	/** Warehouse shop price as a multiple of the server buy price (5 = 500%). */
	public int warehouseShopMultiplier = 5;
	/** Extra percent added to the warehouse price per unit bought (surge). */
	public int warehouseShopSurgePerUnitPercent = 2;
	/** Cap of the warehouse surge, in percent over the base price. */
	public int warehouseShopSurgeMaxPercent = 300;
	/** How often automatic price recovery/surge decay runs (minutes). */
	public int priceAdjustIntervalMinutes = 120;
	/** Maximum entries in one player's mailbox. */
	public int mailboxMaxEntries = 500;
	/** Auction house (PHASES.md 6.2). */
	public int auctionMaxActivePerPlayer = 5;
	public int auctionDefaultHours = 24;
	public int auctionMaxHours = 72;
	public int auctionFeePercent = 5;
	public int auctionMinIncrementPercent = 5;
	public int auctionAntiSnipeSeconds = 60;
	/** Days closed auction listings are kept as history before being pruned. */
	public int auctionHistoryDays = 30;
	/** Maximum simultaneous fixed-price listings per player in the player market. */
	public int marketMaxActivePerPlayer = 10;
	/** Commission taken from the seller when a player-market listing is bought (0 = no fee). */
	public int marketFeePercent = 5;
	/** Days closed player-market listings are kept as history before being pruned. */
	public int marketHistoryDays = 30;
	/** Folder (relative to the server root) containing independent world saves. */
	public String worldDirectory = "worlds";
	/** How often the worlds folder is rescanned while the server runs. */
	public int worldScanSeconds = 30;
	/** Idle time before an empty loaded world is unloaded; 0 keeps it loaded. */
	public int worldIdleUnloadSeconds = 300;
	/** Expose one short command per discovered world, e.g. /adventure. */
	public boolean worldPlayerCommands = true;
	/** Drive the lobby clock from an external web time source instead of the host clock. */
	public boolean lobbyRealTime = true;
	/** Time zone used to map the lobby clock to real-world time. */
	public String lobbyTimeZone = "UTC+7";
	/** Primary JSON time API returning {@code unixtime} (seconds since the epoch). */
	public String lobbyTimeUrl = "https://timeapi.io/api/Time/current/zone?timeZone=Asia/Bangkok";
	/** Fallback URL read through its HTTP {@code Date} header when the time API fails. */
	public String lobbyTimeFallbackUrl = "https://www.google.com";
	/** How often the external time is re-read (seconds). */
	public int lobbyTimeSyncSeconds = 60;
	/** Make the lobby weather follow the real weather at the coordinates below. */
	public boolean lobbyWeather = true;
	public double lobbyWeatherLatitude = 15.656812;
	public double lobbyWeatherLongitude = 103.588737;
	/** Weather API base URL (Open-Meteo by default; no API key needed). */
	public String lobbyWeatherUrl = "https://api.open-meteo.com/v1/forecast";
	/** How often the real weather is polled (seconds). */
	public int lobbyWeatherSyncSeconds = 600;
	/**
	 * Block the player looks at when they enter the lobby. Default is the
	 * carpet/in-item-frame house east of the spawn. The player's yaw is derived
	 * from this point and the fixed lobby spawn (0,-62,0).
	 */
	public int lobbyFacingTargetX = 18;
	public int lobbyFacingTargetY = 66;
	public int lobbyFacingTargetZ = -30;
	/** Optional explicit facing override in degrees. Empty = derive from the target above. */
	public String lobbyFacingYaw = "";
	public String lobbyFacingPitch = "";
	/**
	 * {@code /sethome} pricing. The first {@link #homeFreeCount} homes are free;
	 * each home after that costs {@code min((owned-free+1)*step, max)}.
	 */
	public int homeFreeCount = 5;
	public long homePriceStep = 1000L;
	public long homePriceMax = 10000L;
	/** Announce zone (claim cell) enter/exit on the player's action bar. */
	public boolean zoneAnnouncements = true;
	/** Periodically remove dropped items from every loaded world. */
	public boolean itemClearEnabled = true;
	public int itemClearSeconds = 600;
	public String itemClearWarnings = "60,30,10,5";
	public String itemClearMessage = "§e[ล้างไอเท็ม] อีก %s วินาที...";
	/** Show the sell / warehouse price of the held item on the action bar. */
	public boolean handPriceActionbarEnabled = true;
	/** How often (seconds) the held-item price is refreshed on the action bar. */
	public int handPriceActionbarSeconds = 1;
	/** How long (seconds) the held-item price stays visible before it hides. */
	public int handPriceActionbarShowSeconds = 3;
	/** Server-side Anti-Xray (Mode 1 = hide ores, Mode 2 = hide + fake ores). */
	public boolean antiXrayEnabled = true;
	public int antiXrayMode = 1;
	public int antiXrayMaxY = 256;
	public int antiXrayUpdateRadius = 2;
	public int antiXrayFakeDensity = 45;
	public boolean antiXrayHideChests = true;
	/** Server-side Anti-Cheat (monitor | enforce | off). */
	public boolean antiCheatEnabled = true;
	public String antiCheatMode = "enforce";
	public int antiCheatKickVl = 20;
	/** Combat tagging: leaving a fight (disconnect or any dimension change) kills the player. */
	public boolean combatTagEnabled = true;
	public int combatTagSeconds = 30;
	/** A creeper targeting a claim owner may break blocks inside that owner's claim. */
	public boolean creeperBreaksOwnClaim = true;
	/** Send resource pack push packet to connecting players automatically. */
	public boolean resourcePackAutoPush = true;
	public String resourcePackUrl = "https://github.com/TimeAndTimeStudio/Mod/releases/download/latest/resourcepack.zip";
	public String resourcePackHash = "";
	public String resourcePackPrompt = "Time SMP Resource Pack";

	/** Read-only status dashboard served by the mod's own Java HttpServer. */
	public boolean statusWebEnabled = true;
	public String statusWebBind = "0.0.0.0";
	public int statusWebPort = 8010;
	public String statusWebToken = "";
	/** Max write requests per second per IP (reads keep the separate 20/s cap). */
	public int statusWebWriteRatePerSec = 3;
	public int statusRefreshMs = 2000;
	public int statusSnapshotMs = 1000;
	public int statusActivityAfkSeconds = 120;
	public int statusEntitySampleSeconds = 5;
	public boolean statusHostProcesses = true;
	public boolean statusHistoryEnabled = true;
	public int statusHistorySeconds = 60;
	public int statusHistoryDays = 30;
	/** Maximum sales.jsonl lines scanned per read-only sales API request. */
	public int statusSalesMaxScan = 200_000;
	/** Maximum purchases.jsonl lines scanned per read-only purchases API request. */
	public int statusPurchasesMaxScan = 200_000;
	/** Days of daily price-history files kept for the price/volume charts. */
	public int statusMarketHistoryDays = 30;
	/** Check installed mods against Modrinth from the server (the browser never calls out). */
	public boolean statusModrinthEnabled = true;
	/** Auto-refresh the Modrinth check after this many hours (the manual button always works). */
	public int statusModrinthCheckHours = 6;
	/** Also refresh lazily when the page asks after the interval has passed. */
	public boolean statusModrinthAutoCheck = true;
	/** Minecraft version filter used when asking Modrinth for the latest build. */
	public String statusModrinthGameVersion = "26.3";
	/** Mod loader filter (fabric/forge/quilt/neoforge). */
	public String statusModrinthLoader = "fabric";
	/** Per-request timeout for Modrinth calls. */
	public int statusModrinthTimeoutSeconds = 20;

	/**
	 * Dashboard "update mod" button. The server downloads
	 * {@link #statusModUpdateUrl} (an {@code https://} URL or a
	 * {@code file:/absolute/path}), verifies that it is a Time SMP Fabric jar,
	 * backs up the old jar and replaces {@code mods/timesmp.jar}. The server is
	 * not stopped; the owner restarts it when convenient to load the new build.
	 */
	public boolean statusModUpdateEnabled = true;
	public String statusModUpdateUrl = "https://github.com/TimeAndTimeStudio/Mod/releases/download/latest/timesmp.jar";
	/** Download timeout for the update source. */
	public int statusModUpdateTimeoutSeconds = 60;

	/**
	 * Periodic automatic restart. The server broadcasts a countdown and then runs
	 * {@code stop}; the generated {@code run.sh} supervisor loop starts it again,
	 * so this becomes a restart. Set {@link #autoRestartHours} to 0 to disable.
	 */
	public boolean autoRestartEnabled = true;
	public int autoRestartHours = 6;
	/** Start the chat countdown this many seconds before restart; 0 = silent. */
	public int autoRestartWarnSeconds = 60;

	/** Discord bridge (off by default: token + guild + channel must be set). */
	public boolean discordEnabled = false;
	public String discordBotToken = "";
	public String discordGuildId = "";
	public String discordChatChannelId = "";
	public String discordImageChannelId = "";
	/** Dedicated channel for the order-board embed cards; empty disables the board posts. */
	public String discordOrderChannelId = "";
	/** Dedicated channel for anti-cheat alerts; empty = fall back to {@link #discordChatChannelId}. */
	public String discordAnticheatChannelId = "";
	/** Comma separated channel ids allowed to run slash commands (empty = every channel in the guild). */
	public String discordCommandChannelIds = "";
	public boolean discordBridgeGameToDiscord = true;
	public boolean discordBridgeDiscordToGame = true;
	public int discordMessageMaxLength = 256;
	public int discordQueueCapacity = 200;
	public boolean discordStatusOnWeb = true;
	public boolean discordSkinEnabled = true;
	/** {@code discordId=playerName, discordId=playerName} — the only source of skin permissions. */
	public String discordPlayerLinks = "";
	public String discordSkinRoleIds = "";
	public int discordSkinCooldownSeconds = 30;
	public int discordSkinMaxBytes = 23_552;
	public String discordSkinAllowedHosts = "";
	/** When true, game chat is mirrored through per-player webhooks so each
	 * message shows the player's name and skin instead of the bot. */
	public boolean discordWebhookChat = true;
	/** Prefix used to name the per-player webhooks in the channel. */
	public String discordWebhookNamePrefix = "TimeSMP";
	/** When true, a linked player's Discord message is deleted and reposted
	 * through their per-player webhook so it appears under their MC name and
	 * skin. Needs the bot's Manage Messages permission; unlinked users and
	 * channels without the permission are left untouched. */
	public boolean discordRepostAsPlayer = true;

	/** Aggregate plain (no-NBT) warehouse items per itemId (option A). */
	public boolean warehouseAggregatePlain = true;
	/** Events per warehouse shard before opening the next file (no total cap). */
	public int warehouseShardMaxEntries = 100_000;
	/** Chat alerts when someone buys your listing or bids on your auction. */
	public boolean chatNotifyMarket = true;
	/** Chat alert when you are outbid on an auction. */
	public boolean chatNotifyOutbid = true;
	/** Show server-owned listing sales in the web activity feed. */
	public boolean webNotifyServerSales = true;
	/** Minimum seconds between two chat alerts for the same listing. */
	public int chatNotifyThrottleSeconds = 5;
	/** Days delivered market notices are kept (undelivered are never dropped). */
	public int marketNoticeKeepDays = 30;
	/** Estimated power draw model (there is no readable wall meter on this host). */
	public boolean statusPowerEnabled = true;
	public double statusPowerCpuTdpW = 77.0;
	public double statusPowerCpuIdleW = 12.0;
	public double statusPowerPlatformW = 22.0;
	public double statusPowerPsuEfficiency = 0.85;
	public double statusPowerPricePerKwh = 4.0;
	public String statusPowerCurrency = "THB";

	/**
	 * Parses {@code discordPlayerLinks} into {@code discordId -> playerName}.
	 * Duplicate ids or names are skipped with a warning (one id per player).
	 */
	public Map<String, String> discordLinksById() {
		Map<String, String> byId = new LinkedHashMap<>();
		Map<String, String> byName = new HashMap<>();
		if (discordPlayerLinks == null || discordPlayerLinks.isBlank()) return byId;
		for (String part : discordPlayerLinks.split(",")) {
			String entry = part.trim();
			if (entry.isEmpty()) continue;
			int eq = entry.indexOf('=');
			if (eq <= 0 || eq >= entry.length() - 1) {
				ClaimMap.LOGGER.warn("[timesmp] discordPlayerLinks: ignoring '{}' (expected discordId=playerName)", entry);
				continue;
			}
			String id = entry.substring(0, eq).trim();
			String name = entry.substring(eq + 1).trim();
			if (!id.matches("\\d{5,25}")) {
				ClaimMap.LOGGER.warn("[timesmp] discordPlayerLinks: ignoring '{}' (invalid Discord id)", entry);
				continue;
			}
			if (byId.containsKey(id)) {
				ClaimMap.LOGGER.warn("[timesmp] discordPlayerLinks: duplicate Discord id {} ignored", id);
				continue;
			}
			if (byName.containsKey(name.toLowerCase(Locale.ROOT))) {
				ClaimMap.LOGGER.warn("[timesmp] discordPlayerLinks: player {} is linked twice; keeping the first", name);
				continue;
			}
			byId.put(id, name);
			byName.put(name.toLowerCase(Locale.ROOT), id);
		}
		return byId;
	}

	/** Inverse of {@link #discordLinksById()}: {@code playerName(lowercase) -> discordId}. */
	public Map<String, String> discordLinksByName() {
		Map<String, String> out = new LinkedHashMap<>();
		for (Map.Entry<String, String> e : discordLinksById().entrySet()) {
			out.put(e.getValue().toLowerCase(Locale.ROOT), e.getKey());
		}
		return out;
	}

	public ClaimMapConfig() {
		this(resolveConfigPath());
	}

	private static Path resolveConfigPath() {
		Path configDir = FabricLoader.getInstance().getConfigDir();
		Path newPath = configDir.resolve("timesmp/timesmp.properties");
		Path legacyPath = configDir.resolve("claimmap/claimmap.properties");
		if (!Files.exists(newPath) && Files.exists(legacyPath)) {
			try {
				Path legacyDir = configDir.resolve("claimmap");
				Path newDir = configDir.resolve("timesmp");
				if (!Files.exists(newDir)) {
					Files.createDirectories(newDir);
					try (var stream = Files.list(legacyDir)) {
						for (Path f : stream.toList()) {
							if (Files.isRegularFile(f)) {
								Path dest = f.getFileName().toString().equals("claimmap.properties")
										? newDir.resolve("timesmp.properties")
										: newDir.resolve(f.getFileName());
								Files.copy(f, dest, StandardCopyOption.REPLACE_EXISTING);
							}
						}
					}
				}
				return newPath;
			} catch (Exception ignored) {
				return legacyPath;
			}
		}
		return newPath;
	}

	/** Test/seeded constructor: does not touch FabricLoader. */
	ClaimMapConfig(Path file) {
		this.file = file;
	}

	public void load() {
		// Back up existing data before the first write of an upgraded install.
		DataMigration.backupBeforeUpgrade(file.getParent());
		if (Files.exists(file)) {
			try (InputStream in = Files.newInputStream(file)) {
				props.load(in);
			} catch (IOException e) {
				ClaimMap.LOGGER.error("[timesmp] Could not read config", e);
			}
		}
		// Drop the deprecated common-area key (the feature was removed).
		props.remove("spawnProtectedCells");
		// Drop the removed auction listing-fee key (the feature was removed).
		props.remove("auctionListFeePercent");
		players = props.getProperty("players", players).trim();
		admins = props.getProperty("admins", admins).trim();
		cellSize = getInt("cellSize", cellSize, 16, 10000);
		freeCellsPerPlayer = getInt("freeCellsPerPlayer", freeCellsPerPlayer, 0, 100000);
		maxCellsPerPlayer = getInt("maxCellsPerPlayer", maxCellsPerPlayer, 0, 100000);
		linkCodeMinutes = getInt("linkCodeMinutes", linkCodeMinutes, 1, 1440);
		sessionHours = getInt("sessionHours", sessionHours, 1, 8760);
		currencyName = props.getProperty("currencyName", currencyName).trim();
		if (currencyName.isEmpty()) currencyName = "เหรียญ";
		startingBalance = getLong("startingBalance", startingBalance, 0L, 1_000_000_000_000_000L);
		pbkdf2Iterations = getInt("pbkdf2Iterations", pbkdf2Iterations, 10_000, 2_000_000);
		pricesUrl = props.getProperty("pricesUrl", pricesUrl).trim();
		pricesAccessKey = props.getProperty("pricesAccessKey", pricesAccessKey).trim();
		priceRefreshSeconds = getInt("priceRefreshSeconds", priceRefreshSeconds, 5, 86_400);
		blockedItems = props.getProperty("blockedItems", blockedItems).trim();
		shopMaxQtyPerTx = getInt("shopMaxQtyPerTx", shopMaxQtyPerTx, 1, 1_000_000);
		shopDailyBuyQty = getInt("shopDailyBuyQty", shopDailyBuyQty, 0, 1_000_000);
		warehouseShopMultiplier = getInt("warehouseShopMultiplier", warehouseShopMultiplier, 2, 20);
		warehouseShopSurgePerUnitPercent = getInt("warehouseShopSurgePerUnitPercent",
				warehouseShopSurgePerUnitPercent, 0, 50);
		warehouseShopSurgeMaxPercent = getInt("warehouseShopSurgeMaxPercent", warehouseShopSurgeMaxPercent, 0, 2_000);
		priceAdjustIntervalMinutes = getInt("priceAdjustIntervalMinutes", priceAdjustIntervalMinutes, 1, 10_080);
		mailboxMaxEntries = getInt("mailboxMaxEntries", mailboxMaxEntries, 1, 100_000);
		auctionMaxActivePerPlayer = getInt("auctionMaxActivePerPlayer", auctionMaxActivePerPlayer, 1, 1000);
		auctionDefaultHours = getInt("auctionDefaultHours", auctionDefaultHours, 1, 720);
		auctionMaxHours = getInt("auctionMaxHours", auctionMaxHours, 1, 720);
		if (auctionDefaultHours > auctionMaxHours) auctionDefaultHours = auctionMaxHours;
		auctionFeePercent = getInt("auctionFeePercent", auctionFeePercent, 0, 100);
		auctionMinIncrementPercent = getInt("auctionMinIncrementPercent", auctionMinIncrementPercent, 1, 1000);
		auctionAntiSnipeSeconds = getInt("auctionAntiSnipeSeconds", auctionAntiSnipeSeconds, 0, 3600);
		auctionHistoryDays = getInt("auctionHistoryDays", auctionHistoryDays, 1, 365);
		marketMaxActivePerPlayer = getInt("marketMaxActivePerPlayer", marketMaxActivePerPlayer, 1, 1000);
		marketFeePercent = getInt("marketFeePercent", marketFeePercent, 0, 100);
		marketHistoryDays = getInt("marketHistoryDays", marketHistoryDays, 1, 365);
		worldDirectory = props.getProperty("worldDirectory", worldDirectory).trim();
		if (worldDirectory.isEmpty()) worldDirectory = "worlds";
		worldScanSeconds = getInt("worldScanSeconds", worldScanSeconds, 5, 86_400);
		worldIdleUnloadSeconds = getInt("worldIdleUnloadSeconds", worldIdleUnloadSeconds, 0, 86_400);
		worldPlayerCommands = getBool("worldPlayerCommands", worldPlayerCommands);
		lobbyRealTime = getBool("lobbyRealTime", lobbyRealTime);
		lobbyTimeZone = props.getProperty("lobbyTimeZone", lobbyTimeZone).trim();
		if (lobbyTimeZone.isEmpty()) lobbyTimeZone = "UTC+7";
		lobbyTimeUrl = props.getProperty("lobbyTimeUrl", lobbyTimeUrl).trim();
		lobbyTimeFallbackUrl = props.getProperty("lobbyTimeFallbackUrl", lobbyTimeFallbackUrl).trim();
		lobbyTimeSyncSeconds = getInt("lobbyTimeSyncSeconds", lobbyTimeSyncSeconds, 30, 86_400);
		lobbyWeather = getBool("lobbyWeather", lobbyWeather);
		lobbyWeatherLatitude = getDouble("lobbyWeatherLatitude", lobbyWeatherLatitude, -90.0, 90.0);
		lobbyWeatherLongitude = getDouble("lobbyWeatherLongitude", lobbyWeatherLongitude, -180.0, 180.0);
		lobbyWeatherUrl = props.getProperty("lobbyWeatherUrl", lobbyWeatherUrl).trim();
		if (lobbyWeatherUrl.isEmpty()) lobbyWeatherUrl = "https://api.open-meteo.com/v1/forecast";
		lobbyWeatherSyncSeconds = getInt("lobbyWeatherSyncSeconds", lobbyWeatherSyncSeconds, 60, 86_400);
		lobbyFacingTargetX = getInt("lobbyFacingTargetX", lobbyFacingTargetX, -30_000_000, 30_000_000);
		lobbyFacingTargetY = getInt("lobbyFacingTargetY", lobbyFacingTargetY, -2048, 2048);
		lobbyFacingTargetZ = getInt("lobbyFacingTargetZ", lobbyFacingTargetZ, -30_000_000, 30_000_000);
		lobbyFacingYaw = props.getProperty("lobbyFacingYaw", lobbyFacingYaw).trim();
		lobbyFacingPitch = props.getProperty("lobbyFacingPitch", lobbyFacingPitch).trim();
		homeFreeCount = getInt("homeFreeCount", homeFreeCount, 0, 1000);
		homePriceStep = getLong("homePriceStep", homePriceStep, 0L, 1_000_000_000_000L);
		homePriceMax = getLong("homePriceMax", homePriceMax, 0L, 1_000_000_000_000L);
		zoneAnnouncements = getBool("zoneAnnouncements", zoneAnnouncements);
		itemClearEnabled = getBool("itemClearEnabled", itemClearEnabled);
		itemClearSeconds = getInt("itemClearSeconds", itemClearSeconds, 10, 86_400);
		handPriceActionbarEnabled = getBool("handPriceActionbarEnabled", handPriceActionbarEnabled);
		handPriceActionbarSeconds = getInt("handPriceActionbarSeconds", handPriceActionbarSeconds, 1, 60);
		handPriceActionbarShowSeconds = getInt("handPriceActionbarShowSeconds", handPriceActionbarShowSeconds, 1, 60);
		antiXrayEnabled = getBool("antiXrayEnabled", antiXrayEnabled);
		antiXrayMode = getInt("antiXrayMode", antiXrayMode, 0, 2);
		antiXrayMaxY = getInt("antiXrayMaxY", antiXrayMaxY, -64, 320);
		antiXrayUpdateRadius = getInt("antiXrayUpdateRadius", antiXrayUpdateRadius, 1, 3);
		antiXrayFakeDensity = getInt("antiXrayFakeDensity", antiXrayFakeDensity, 5, 80);
		antiXrayHideChests = getBool("antiXrayHideChests", antiXrayHideChests);
		antiCheatEnabled = getBool("antiCheatEnabled", antiCheatEnabled);
		antiCheatMode = props.getProperty("antiCheatMode", antiCheatMode).trim();
		antiCheatKickVl = getInt("antiCheatKickVl", antiCheatKickVl, 5, 200);
		combatTagEnabled = getBool("combatTagEnabled", combatTagEnabled);
		combatTagSeconds = getInt("combatTagSeconds", combatTagSeconds, 1, 600);
		itemClearWarnings = props.getProperty("itemClearWarnings", itemClearWarnings).trim();
		itemClearMessage = props.getProperty("itemClearMessage", itemClearMessage);
		if (itemClearMessage == null || itemClearMessage.isBlank()) {
			itemClearMessage = "§e[ล้างไอเท็ม] อีก %s วินาที...";
		}
		creeperBreaksOwnClaim = getBool("creeperBreaksOwnClaim", creeperBreaksOwnClaim);
		resourcePackAutoPush = getBool("resourcePackAutoPush", resourcePackAutoPush);
		resourcePackUrl = props.getProperty("resourcePackUrl", resourcePackUrl).trim();
		resourcePackHash = props.getProperty("resourcePackHash", resourcePackHash).trim();
		resourcePackPrompt = props.getProperty("resourcePackPrompt", resourcePackPrompt).trim();
		if (resourcePackPrompt.equals("Time SMP Thai Font Fix & Custom UI")) {
			resourcePackPrompt = "Time SMP Resource Pack";
		}

		statusWebEnabled = getBool("statusWebEnabled", statusWebEnabled);
		statusWebBind = props.getProperty("statusWebBind", statusWebBind).trim();
		if (statusWebBind.isEmpty()) statusWebBind = "0.0.0.0";
		statusWebPort = getInt("statusWebPort", statusWebPort, 1, 65_535);
		statusWebToken = props.getProperty("statusWebToken", statusWebToken).trim();
		statusWebWriteRatePerSec = getInt("statusWebWriteRatePerSec", statusWebWriteRatePerSec, 1, 100);
		statusRefreshMs = getInt("statusRefreshMs", statusRefreshMs, 500, 60_000);
		statusSnapshotMs = getInt("statusSnapshotMs", statusSnapshotMs, 250, 60_000);
		statusActivityAfkSeconds = getInt("statusActivityAfkSeconds", statusActivityAfkSeconds, 10, 86_400);
		statusEntitySampleSeconds = getInt("statusEntitySampleSeconds", statusEntitySampleSeconds, 1, 3_600);
		statusHostProcesses = getBool("statusHostProcesses", statusHostProcesses);
		statusHistoryEnabled = getBool("statusHistoryEnabled", statusHistoryEnabled);
		statusHistorySeconds = getInt("statusHistorySeconds", statusHistorySeconds, 10, 3_600);
		statusHistoryDays = getInt("statusHistoryDays", statusHistoryDays, 1, 365);
		statusSalesMaxScan = getInt("statusSalesMaxScan", statusSalesMaxScan, 100, 1_000_000);
		statusPurchasesMaxScan = getInt("statusPurchasesMaxScan", statusPurchasesMaxScan, 100, 1_000_000);
		statusMarketHistoryDays = getInt("statusMarketHistoryDays", statusMarketHistoryDays, 1, 365);
		statusModrinthEnabled = getBool("statusModrinthEnabled", statusModrinthEnabled);
		statusModrinthCheckHours = getInt("statusModrinthCheckHours", statusModrinthCheckHours, 1, 168);
		statusModrinthAutoCheck = getBool("statusModrinthAutoCheck", statusModrinthAutoCheck);
		statusModrinthGameVersion = props.getProperty("statusModrinthGameVersion", statusModrinthGameVersion).trim();
		if (statusModrinthGameVersion.isEmpty()) statusModrinthGameVersion = "26.3";
		statusModrinthLoader = props.getProperty("statusModrinthLoader", statusModrinthLoader).trim();
		if (statusModrinthLoader.isEmpty()) statusModrinthLoader = "fabric";
		statusModrinthTimeoutSeconds = getInt("statusModrinthTimeoutSeconds", statusModrinthTimeoutSeconds, 3, 120);
		statusModUpdateEnabled = getBool("statusModUpdateEnabled", statusModUpdateEnabled);
		statusModUpdateUrl = props.getProperty("statusModUpdateUrl", statusModUpdateUrl).trim();
		statusModUpdateTimeoutSeconds = getInt("statusModUpdateTimeoutSeconds", statusModUpdateTimeoutSeconds, 10, 600);
		autoRestartEnabled = getBool("autoRestartEnabled", autoRestartEnabled);
		autoRestartHours = getInt("autoRestartHours", autoRestartHours, 0, 168);
		autoRestartWarnSeconds = getInt("autoRestartWarnSeconds", autoRestartWarnSeconds, 0, 600);
		discordEnabled = getBool("discordEnabled", discordEnabled);
		discordBotToken = props.getProperty("discordBotToken", discordBotToken).trim();
		discordGuildId = props.getProperty("discordGuildId", discordGuildId).trim();
		discordChatChannelId = props.getProperty("discordChatChannelId", discordChatChannelId).trim();
		discordImageChannelId = props.getProperty("discordImageChannelId", discordImageChannelId).trim();
		discordOrderChannelId = props.getProperty("discordOrderChannelId", discordOrderChannelId).trim();
		discordAnticheatChannelId = props.getProperty("discordAnticheatChannelId", discordAnticheatChannelId).trim();
		discordCommandChannelIds = props.getProperty("discordCommandChannelIds", discordCommandChannelIds).trim();
		discordBridgeGameToDiscord = getBool("discordBridgeGameToDiscord", discordBridgeGameToDiscord);
		discordBridgeDiscordToGame = getBool("discordBridgeDiscordToGame", discordBridgeDiscordToGame);
		discordMessageMaxLength = getInt("discordMessageMaxLength", discordMessageMaxLength, 1, 1_800);
		discordQueueCapacity = getInt("discordQueueCapacity", discordQueueCapacity, 1, 10_000);
		discordStatusOnWeb = getBool("discordStatusOnWeb", discordStatusOnWeb);
		discordSkinEnabled = getBool("discordSkinEnabled", discordSkinEnabled);
		discordPlayerLinks = props.getProperty("discordPlayerLinks", discordPlayerLinks).trim();
		discordSkinRoleIds = props.getProperty("discordSkinRoleIds", discordSkinRoleIds).trim();
		discordSkinCooldownSeconds = getInt("discordSkinCooldownSeconds", discordSkinCooldownSeconds, 0, 86_400);
		discordSkinMaxBytes = getInt("discordSkinMaxBytes", discordSkinMaxBytes, 1_024, 1_048_576);
		discordSkinAllowedHosts = props.getProperty("discordSkinAllowedHosts", discordSkinAllowedHosts).trim();
		discordWebhookChat = getBool("discordWebhookChat", discordWebhookChat);
		discordWebhookNamePrefix = props.getProperty("discordWebhookNamePrefix", discordWebhookNamePrefix).trim();
		discordRepostAsPlayer = getBool("discordRepostAsPlayer", discordRepostAsPlayer);
		warehouseAggregatePlain = getBool("warehouseAggregatePlain", warehouseAggregatePlain);
		warehouseShardMaxEntries = getInt("warehouseShardMaxEntries", warehouseShardMaxEntries, 1_000, 10_000_000);
		chatNotifyMarket = getBool("chatNotifyMarket", chatNotifyMarket);
		chatNotifyOutbid = getBool("chatNotifyOutbid", chatNotifyOutbid);
		webNotifyServerSales = getBool("webNotifyServerSales", webNotifyServerSales);
		chatNotifyThrottleSeconds = getInt("chatNotifyThrottleSeconds", chatNotifyThrottleSeconds, 0, 3_600);
		marketNoticeKeepDays = getInt("marketNoticeKeepDays", marketNoticeKeepDays, 1, 365);
		statusPowerEnabled = getBool("statusPowerEnabled", statusPowerEnabled);
		statusPowerCpuTdpW = getDouble("statusPowerCpuTdpW", statusPowerCpuTdpW, 1.0, 2_000.0);
		statusPowerCpuIdleW = getDouble("statusPowerCpuIdleW", statusPowerCpuIdleW, 0.0, 1_000.0);
		statusPowerPlatformW = getDouble("statusPowerPlatformW", statusPowerPlatformW, 0.0, 2_000.0);
		statusPowerPsuEfficiency = getDouble("statusPowerPsuEfficiency", statusPowerPsuEfficiency, 0.3, 1.0);
		if (statusPowerCpuIdleW > statusPowerCpuTdpW) statusPowerCpuIdleW = statusPowerCpuTdpW;
		statusPowerPricePerKwh = getDouble("statusPowerPricePerKwh", statusPowerPricePerKwh, 0.0, 1_000.0);
		statusPowerCurrency = props.getProperty("statusPowerCurrency", statusPowerCurrency).trim();
		if (statusPowerCurrency.isEmpty()) statusPowerCurrency = "THB";

		int sell = getInt("sellPercent", sellPercent, 1, 100);
		int buy = getInt("buyPercent", buyPercent, 100, 100_000);
		if (!PriceMath.validPercents(sell, buy)) {
			ClaimMap.LOGGER.warn("[timesmp] sellPercent={} buyPercent={} is invalid (need 1<=sell<=100, buy>=100, sell<buy); "
					+ "falling back to 70/130", sell, buy);
			sell = 70;
			buy = 130;
		}
		sellPercent = sell;
		buyPercent = buy;
		enchantSellBonusEnabled = getBool("enchantSellBonusEnabled", enchantSellBonusEnabled);
		enchantSellBonusPercentPerLevel = getInt("enchantSellBonusPercentPerLevel",
				enchantSellBonusPercentPerLevel, 0, 1_000);
		enchantSellBonusMaxPercent = getInt("enchantSellBonusMaxPercent",
				enchantSellBonusMaxPercent, 0, 1_000_000);

		boolean changed = false;
		// Surface the new keys in the owner's file so they can edit them.
		for (String key : new String[]{"players", "admins", "currencyName", "startingBalance",
				"pbkdf2Iterations", "pricesUrl", "pricesAccessKey", "priceRefreshSeconds", "sellPercent",
				"buyPercent", "enchantSellBonusEnabled", "enchantSellBonusPercentPerLevel",
				"enchantSellBonusMaxPercent", "blockedItems", "shopMaxQtyPerTx", "shopDailyBuyQty", "mailboxMaxEntries",
				"warehouseShopMultiplier", "warehouseShopSurgePerUnitPercent", "warehouseShopSurgeMaxPercent",
				"priceAdjustIntervalMinutes",
				"auctionMaxActivePerPlayer", "auctionDefaultHours", "auctionMaxHours", "auctionFeePercent",
				"auctionMinIncrementPercent", "auctionAntiSnipeSeconds", "auctionHistoryDays",
				"marketMaxActivePerPlayer", "marketFeePercent", "marketHistoryDays", "worldDirectory", "worldScanSeconds", "worldIdleUnloadSeconds",
				"worldPlayerCommands", "lobbyRealTime", "lobbyTimeZone", "lobbyTimeUrl", "lobbyTimeFallbackUrl",
				"lobbyTimeSyncSeconds", "lobbyWeather", "lobbyWeatherLatitude", "lobbyWeatherLongitude",
				"lobbyWeatherUrl", "lobbyWeatherSyncSeconds",
				"lobbyFacingTargetX", "lobbyFacingTargetY", "lobbyFacingTargetZ", "lobbyFacingYaw", "lobbyFacingPitch",
				"homeFreeCount", "homePriceStep", "homePriceMax",
				"zoneAnnouncements", "resourcePackAutoPush",
				"resourcePackUrl", "resourcePackHash", "resourcePackPrompt",
				"itemClearEnabled", "itemClearSeconds", "itemClearWarnings", "itemClearMessage",
				"handPriceActionbarEnabled", "handPriceActionbarSeconds", "handPriceActionbarShowSeconds",
				"antiXrayEnabled", "antiXrayMode", "antiXrayMaxY", "antiXrayUpdateRadius", "antiXrayFakeDensity",
				"antiXrayHideChests", "antiCheatEnabled", "antiCheatMode", "antiCheatKickVl",
				"combatTagEnabled", "combatTagSeconds",
				"creeperBreaksOwnClaim",
				"statusWebEnabled", "statusWebBind", "statusWebPort", "statusWebToken",
				"statusWebWriteRatePerSec",
				"statusRefreshMs", "statusSnapshotMs", "statusActivityAfkSeconds",
				"statusEntitySampleSeconds", "statusHostProcesses",
				"statusHistoryEnabled", "statusHistorySeconds", "statusHistoryDays",
				"statusSalesMaxScan",
				"statusPurchasesMaxScan",
				"statusMarketHistoryDays",
				"statusModrinthEnabled", "statusModrinthCheckHours", "statusModrinthAutoCheck",
				"statusModrinthGameVersion", "statusModrinthLoader", "statusModrinthTimeoutSeconds",
				"statusModUpdateEnabled", "statusModUpdateUrl",
				"statusModUpdateTimeoutSeconds",
				"autoRestartEnabled", "autoRestartHours", "autoRestartWarnSeconds",
				"discordOrderChannelId",
				"warehouseAggregatePlain", "warehouseShardMaxEntries",
				"chatNotifyMarket", "chatNotifyOutbid", "webNotifyServerSales",
				"chatNotifyThrottleSeconds", "marketNoticeKeepDays",
				"statusPowerEnabled", "statusPowerCpuTdpW", "statusPowerCpuIdleW",
				"statusPowerPlatformW", "statusPowerPsuEfficiency",
				"statusPowerPricePerKwh", "statusPowerCurrency"}) {
			if (!props.containsKey(key)) {
				props.setProperty(key, switch (key) {
					case "players" -> players;
					case "admins" -> admins;
					case "currencyName" -> currencyName;
					case "startingBalance" -> Long.toString(startingBalance);
					case "pbkdf2Iterations" -> Integer.toString(pbkdf2Iterations);
					case "pricesUrl" -> pricesUrl;
					case "pricesAccessKey" -> pricesAccessKey;
					case "priceRefreshSeconds" -> Integer.toString(priceRefreshSeconds);
					case "sellPercent" -> Integer.toString(sellPercent);
					case "buyPercent" -> Integer.toString(buyPercent);
					case "enchantSellBonusEnabled" -> Boolean.toString(enchantSellBonusEnabled);
					case "enchantSellBonusPercentPerLevel" -> Integer.toString(enchantSellBonusPercentPerLevel);
					case "enchantSellBonusMaxPercent" -> Integer.toString(enchantSellBonusMaxPercent);
					case "blockedItems" -> blockedItems;
					case "shopMaxQtyPerTx" -> Integer.toString(shopMaxQtyPerTx);
					case "shopDailyBuyQty" -> Integer.toString(shopDailyBuyQty);
					case "warehouseShopMultiplier" -> Integer.toString(warehouseShopMultiplier);
					case "warehouseShopSurgePerUnitPercent" -> Integer.toString(warehouseShopSurgePerUnitPercent);
					case "warehouseShopSurgeMaxPercent" -> Integer.toString(warehouseShopSurgeMaxPercent);
					case "priceAdjustIntervalMinutes" -> Integer.toString(priceAdjustIntervalMinutes);
					case "mailboxMaxEntries" -> Integer.toString(mailboxMaxEntries);
					case "auctionMaxActivePerPlayer" -> Integer.toString(auctionMaxActivePerPlayer);
					case "auctionDefaultHours" -> Integer.toString(auctionDefaultHours);
					case "auctionMaxHours" -> Integer.toString(auctionMaxHours);
					case "auctionFeePercent" -> Integer.toString(auctionFeePercent);
					case "auctionMinIncrementPercent" -> Integer.toString(auctionMinIncrementPercent);
					case "auctionAntiSnipeSeconds" -> Integer.toString(auctionAntiSnipeSeconds);
					case "auctionHistoryDays" -> Integer.toString(auctionHistoryDays);
					case "marketMaxActivePerPlayer" -> Integer.toString(marketMaxActivePerPlayer);
					case "marketFeePercent" -> Integer.toString(marketFeePercent);
					case "marketHistoryDays" -> Integer.toString(marketHistoryDays);
					case "worldDirectory" -> worldDirectory;
					case "worldScanSeconds" -> Integer.toString(worldScanSeconds);
					case "worldIdleUnloadSeconds" -> Integer.toString(worldIdleUnloadSeconds);
					case "worldPlayerCommands" -> Boolean.toString(worldPlayerCommands);
					case "lobbyRealTime" -> Boolean.toString(lobbyRealTime);
					case "lobbyTimeZone" -> lobbyTimeZone;
					case "lobbyTimeUrl" -> lobbyTimeUrl;
					case "lobbyTimeFallbackUrl" -> lobbyTimeFallbackUrl;
					case "lobbyTimeSyncSeconds" -> Integer.toString(lobbyTimeSyncSeconds);
					case "lobbyWeather" -> Boolean.toString(lobbyWeather);
					case "lobbyWeatherLatitude" -> Double.toString(lobbyWeatherLatitude);
					case "lobbyWeatherLongitude" -> Double.toString(lobbyWeatherLongitude);
					case "lobbyWeatherUrl" -> lobbyWeatherUrl;
					case "lobbyWeatherSyncSeconds" -> Integer.toString(lobbyWeatherSyncSeconds);
					case "lobbyFacingTargetX" -> Integer.toString(lobbyFacingTargetX);
					case "lobbyFacingTargetY" -> Integer.toString(lobbyFacingTargetY);
					case "lobbyFacingTargetZ" -> Integer.toString(lobbyFacingTargetZ);
					case "lobbyFacingYaw" -> lobbyFacingYaw;
					case "lobbyFacingPitch" -> lobbyFacingPitch;
					case "homeFreeCount" -> Integer.toString(homeFreeCount);
					case "homePriceStep" -> Long.toString(homePriceStep);
					case "homePriceMax" -> Long.toString(homePriceMax);
					case "zoneAnnouncements" -> Boolean.toString(zoneAnnouncements);
					case "itemClearEnabled" -> Boolean.toString(itemClearEnabled);
					case "itemClearSeconds" -> Integer.toString(itemClearSeconds);
					case "itemClearWarnings" -> itemClearWarnings;
					case "itemClearMessage" -> itemClearMessage;
					case "handPriceActionbarEnabled" -> Boolean.toString(handPriceActionbarEnabled);
					case "handPriceActionbarSeconds" -> Integer.toString(handPriceActionbarSeconds);
					case "handPriceActionbarShowSeconds" -> Integer.toString(handPriceActionbarShowSeconds);
					case "antiXrayEnabled" -> Boolean.toString(antiXrayEnabled);
					case "antiXrayMode" -> Integer.toString(antiXrayMode);
					case "antiXrayMaxY" -> Integer.toString(antiXrayMaxY);
					case "antiXrayUpdateRadius" -> Integer.toString(antiXrayUpdateRadius);
					case "antiXrayFakeDensity" -> Integer.toString(antiXrayFakeDensity);
					case "antiXrayHideChests" -> Boolean.toString(antiXrayHideChests);
					case "antiCheatEnabled" -> Boolean.toString(antiCheatEnabled);
					case "antiCheatMode" -> antiCheatMode;
					case "antiCheatKickVl" -> Integer.toString(antiCheatKickVl);
					case "combatTagEnabled" -> Boolean.toString(combatTagEnabled);
					case "combatTagSeconds" -> Integer.toString(combatTagSeconds);
					case "creeperBreaksOwnClaim" -> Boolean.toString(creeperBreaksOwnClaim);
					case "resourcePackAutoPush" -> Boolean.toString(resourcePackAutoPush);
					case "resourcePackUrl" -> resourcePackUrl;
					case "resourcePackHash" -> resourcePackHash;
					case "resourcePackPrompt" -> resourcePackPrompt;
					case "statusWebEnabled" -> Boolean.toString(statusWebEnabled);
					case "statusWebBind" -> statusWebBind;
					case "statusWebPort" -> Integer.toString(statusWebPort);
					case "statusWebToken" -> statusWebToken;
					case "statusWebWriteRatePerSec" -> Integer.toString(statusWebWriteRatePerSec);
					case "statusRefreshMs" -> Integer.toString(statusRefreshMs);
					case "statusSnapshotMs" -> Integer.toString(statusSnapshotMs);
					case "statusActivityAfkSeconds" -> Integer.toString(statusActivityAfkSeconds);
					case "statusEntitySampleSeconds" -> Integer.toString(statusEntitySampleSeconds);
					case "statusHostProcesses" -> Boolean.toString(statusHostProcesses);
					case "statusHistoryEnabled" -> Boolean.toString(statusHistoryEnabled);
					case "statusHistorySeconds" -> Integer.toString(statusHistorySeconds);
					case "statusHistoryDays" -> Integer.toString(statusHistoryDays);
					case "statusSalesMaxScan" -> Integer.toString(statusSalesMaxScan);
					case "statusPurchasesMaxScan" -> Integer.toString(statusPurchasesMaxScan);
					case "statusMarketHistoryDays" -> Integer.toString(statusMarketHistoryDays);
					case "statusModrinthEnabled" -> Boolean.toString(statusModrinthEnabled);
					case "statusModrinthCheckHours" -> Integer.toString(statusModrinthCheckHours);
					case "statusModrinthAutoCheck" -> Boolean.toString(statusModrinthAutoCheck);
					case "statusModrinthGameVersion" -> statusModrinthGameVersion;
					case "statusModrinthLoader" -> statusModrinthLoader;
					case "statusModrinthTimeoutSeconds" -> Integer.toString(statusModrinthTimeoutSeconds);
					case "statusModUpdateEnabled" -> Boolean.toString(statusModUpdateEnabled);
					case "statusModUpdateUrl" -> statusModUpdateUrl;
					case "statusModUpdateTimeoutSeconds" -> Integer.toString(statusModUpdateTimeoutSeconds);
					case "autoRestartEnabled" -> Boolean.toString(autoRestartEnabled);
					case "autoRestartHours" -> Integer.toString(autoRestartHours);
					case "autoRestartWarnSeconds" -> Integer.toString(autoRestartWarnSeconds);
					case "discordOrderChannelId" -> discordOrderChannelId;
					case "warehouseAggregatePlain" -> Boolean.toString(warehouseAggregatePlain);
					case "warehouseShardMaxEntries" -> Integer.toString(warehouseShardMaxEntries);
					case "chatNotifyMarket" -> Boolean.toString(chatNotifyMarket);
					case "chatNotifyOutbid" -> Boolean.toString(chatNotifyOutbid);
					case "webNotifyServerSales" -> Boolean.toString(webNotifyServerSales);
					case "chatNotifyThrottleSeconds" -> Integer.toString(chatNotifyThrottleSeconds);
					case "marketNoticeKeepDays" -> Integer.toString(marketNoticeKeepDays);
					case "statusPowerEnabled" -> Boolean.toString(statusPowerEnabled);
					case "statusPowerCpuTdpW" -> Double.toString(statusPowerCpuTdpW);
					case "statusPowerCpuIdleW" -> Double.toString(statusPowerCpuIdleW);
					case "statusPowerPlatformW" -> Double.toString(statusPowerPlatformW);
					case "statusPowerPsuEfficiency" -> Double.toString(statusPowerPsuEfficiency);
					case "statusPowerPricePerKwh" -> Double.toString(statusPowerPricePerKwh);
					case "statusPowerCurrency" -> statusPowerCurrency;
					default -> throw new IllegalStateException("unhandled config key " + key);
				});
				changed = true;
			}
		}
		if (changed) save();
	}

	/**
	 * Reloads the editable values from disk. Always returns true: configuration
	 * no longer contains values that are fixed until a restart.
	 */
	public boolean reload() {
		load();
		save();
		return true;
	}

	public void save() {
		props.setProperty("players", players);
		props.setProperty("admins", admins);
		props.setProperty("cellSize", Integer.toString(cellSize));
		props.setProperty("freeCellsPerPlayer", Integer.toString(freeCellsPerPlayer));
		props.setProperty("maxCellsPerPlayer", Integer.toString(maxCellsPerPlayer));
		props.setProperty("linkCodeMinutes", Integer.toString(linkCodeMinutes));
		props.setProperty("sessionHours", Integer.toString(sessionHours));
		props.setProperty("currencyName", currencyName);
		props.setProperty("startingBalance", Long.toString(startingBalance));
		props.setProperty("pbkdf2Iterations", Integer.toString(pbkdf2Iterations));
		props.setProperty("pricesUrl", pricesUrl);
		props.setProperty("pricesAccessKey", pricesAccessKey);
		props.setProperty("priceRefreshSeconds", Integer.toString(priceRefreshSeconds));
		props.setProperty("sellPercent", Integer.toString(sellPercent));
		props.setProperty("buyPercent", Integer.toString(buyPercent));
		props.setProperty("enchantSellBonusEnabled", Boolean.toString(enchantSellBonusEnabled));
		props.setProperty("enchantSellBonusPercentPerLevel", Integer.toString(enchantSellBonusPercentPerLevel));
		props.setProperty("enchantSellBonusMaxPercent", Integer.toString(enchantSellBonusMaxPercent));
		props.setProperty("blockedItems", blockedItems);
		props.setProperty("shopMaxQtyPerTx", Integer.toString(shopMaxQtyPerTx));
		props.setProperty("shopDailyBuyQty", Integer.toString(shopDailyBuyQty));
		props.setProperty("warehouseShopMultiplier", Integer.toString(warehouseShopMultiplier));
		props.setProperty("warehouseShopSurgePerUnitPercent", Integer.toString(warehouseShopSurgePerUnitPercent));
		props.setProperty("warehouseShopSurgeMaxPercent", Integer.toString(warehouseShopSurgeMaxPercent));
		props.setProperty("priceAdjustIntervalMinutes", Integer.toString(priceAdjustIntervalMinutes));
		props.setProperty("mailboxMaxEntries", Integer.toString(mailboxMaxEntries));
		props.setProperty("auctionMaxActivePerPlayer", Integer.toString(auctionMaxActivePerPlayer));
		props.setProperty("auctionDefaultHours", Integer.toString(auctionDefaultHours));
		props.setProperty("auctionMaxHours", Integer.toString(auctionMaxHours));
		props.setProperty("auctionFeePercent", Integer.toString(auctionFeePercent));
		props.setProperty("auctionMinIncrementPercent", Integer.toString(auctionMinIncrementPercent));
		props.setProperty("auctionAntiSnipeSeconds", Integer.toString(auctionAntiSnipeSeconds));
		props.setProperty("auctionHistoryDays", Integer.toString(auctionHistoryDays));
		props.setProperty("marketMaxActivePerPlayer", Integer.toString(marketMaxActivePerPlayer));
		props.setProperty("marketFeePercent", Integer.toString(marketFeePercent));
		props.setProperty("marketHistoryDays", Integer.toString(marketHistoryDays));
		props.setProperty("worldDirectory", worldDirectory);
		props.setProperty("worldScanSeconds", Integer.toString(worldScanSeconds));
		props.setProperty("worldIdleUnloadSeconds", Integer.toString(worldIdleUnloadSeconds));
		props.setProperty("worldPlayerCommands", Boolean.toString(worldPlayerCommands));
		props.setProperty("lobbyRealTime", Boolean.toString(lobbyRealTime));
		props.setProperty("lobbyTimeZone", lobbyTimeZone);
		props.setProperty("lobbyTimeUrl", lobbyTimeUrl);
		props.setProperty("lobbyTimeFallbackUrl", lobbyTimeFallbackUrl);
		props.setProperty("lobbyTimeSyncSeconds", Integer.toString(lobbyTimeSyncSeconds));
		props.setProperty("lobbyWeather", Boolean.toString(lobbyWeather));
		props.setProperty("lobbyWeatherLatitude", Double.toString(lobbyWeatherLatitude));
		props.setProperty("lobbyWeatherLongitude", Double.toString(lobbyWeatherLongitude));
		props.setProperty("lobbyWeatherUrl", lobbyWeatherUrl);
		props.setProperty("lobbyWeatherSyncSeconds", Integer.toString(lobbyWeatherSyncSeconds));
		props.setProperty("lobbyFacingTargetX", Integer.toString(lobbyFacingTargetX));
		props.setProperty("lobbyFacingTargetY", Integer.toString(lobbyFacingTargetY));
		props.setProperty("lobbyFacingTargetZ", Integer.toString(lobbyFacingTargetZ));
		props.setProperty("lobbyFacingYaw", lobbyFacingYaw);
		props.setProperty("lobbyFacingPitch", lobbyFacingPitch);
		props.setProperty("homeFreeCount", Integer.toString(homeFreeCount));
		props.setProperty("homePriceStep", Long.toString(homePriceStep));
		props.setProperty("homePriceMax", Long.toString(homePriceMax));
		props.setProperty("zoneAnnouncements", Boolean.toString(zoneAnnouncements));
		props.setProperty("itemClearEnabled", Boolean.toString(itemClearEnabled));
		props.setProperty("itemClearSeconds", Integer.toString(itemClearSeconds));
		props.setProperty("itemClearWarnings", itemClearWarnings);
		props.setProperty("itemClearMessage", itemClearMessage);
		props.setProperty("handPriceActionbarEnabled", Boolean.toString(handPriceActionbarEnabled));
		props.setProperty("handPriceActionbarSeconds", Integer.toString(handPriceActionbarSeconds));
		props.setProperty("handPriceActionbarShowSeconds", Integer.toString(handPriceActionbarShowSeconds));
		props.setProperty("antiXrayEnabled", Boolean.toString(antiXrayEnabled));
		props.setProperty("antiXrayMode", Integer.toString(antiXrayMode));
		props.setProperty("antiXrayMaxY", Integer.toString(antiXrayMaxY));
		props.setProperty("antiXrayUpdateRadius", Integer.toString(antiXrayUpdateRadius));
		props.setProperty("antiXrayFakeDensity", Integer.toString(antiXrayFakeDensity));
		props.setProperty("antiXrayHideChests", Boolean.toString(antiXrayHideChests));
		props.setProperty("antiCheatEnabled", Boolean.toString(antiCheatEnabled));
		props.setProperty("antiCheatMode", antiCheatMode);
		props.setProperty("antiCheatKickVl", Integer.toString(antiCheatKickVl));
		props.setProperty("combatTagEnabled", Boolean.toString(combatTagEnabled));
		props.setProperty("combatTagSeconds", Integer.toString(combatTagSeconds));
		props.setProperty("creeperBreaksOwnClaim", Boolean.toString(creeperBreaksOwnClaim));
		props.setProperty("statusWebEnabled", Boolean.toString(statusWebEnabled));
		props.setProperty("statusWebBind", statusWebBind);
		props.setProperty("statusWebPort", Integer.toString(statusWebPort));
		props.setProperty("statusWebToken", statusWebToken);
		props.setProperty("statusWebWriteRatePerSec", Integer.toString(statusWebWriteRatePerSec));
		props.setProperty("statusRefreshMs", Integer.toString(statusRefreshMs));
		props.setProperty("statusSnapshotMs", Integer.toString(statusSnapshotMs));
		props.setProperty("statusActivityAfkSeconds", Integer.toString(statusActivityAfkSeconds));
		props.setProperty("statusEntitySampleSeconds", Integer.toString(statusEntitySampleSeconds));
		props.setProperty("statusHostProcesses", Boolean.toString(statusHostProcesses));
		props.setProperty("statusHistoryEnabled", Boolean.toString(statusHistoryEnabled));
		props.setProperty("statusHistorySeconds", Integer.toString(statusHistorySeconds));
		props.setProperty("statusHistoryDays", Integer.toString(statusHistoryDays));
		props.setProperty("statusSalesMaxScan", Integer.toString(statusSalesMaxScan));
		props.setProperty("statusPurchasesMaxScan", Integer.toString(statusPurchasesMaxScan));
		props.setProperty("statusMarketHistoryDays", Integer.toString(statusMarketHistoryDays));
		props.setProperty("statusModrinthEnabled", Boolean.toString(statusModrinthEnabled));
		props.setProperty("statusModrinthCheckHours", Integer.toString(statusModrinthCheckHours));
		props.setProperty("statusModrinthAutoCheck", Boolean.toString(statusModrinthAutoCheck));
		props.setProperty("statusModrinthGameVersion", statusModrinthGameVersion);
		props.setProperty("statusModrinthLoader", statusModrinthLoader);
		props.setProperty("statusModrinthTimeoutSeconds", Integer.toString(statusModrinthTimeoutSeconds));
		props.setProperty("statusModUpdateEnabled", Boolean.toString(statusModUpdateEnabled));
		props.setProperty("statusModUpdateUrl", statusModUpdateUrl);
		props.setProperty("statusModUpdateTimeoutSeconds", Integer.toString(statusModUpdateTimeoutSeconds));
		props.setProperty("autoRestartEnabled", Boolean.toString(autoRestartEnabled));
		props.setProperty("autoRestartHours", Integer.toString(autoRestartHours));
		props.setProperty("autoRestartWarnSeconds", Integer.toString(autoRestartWarnSeconds));
		props.setProperty("discordEnabled", Boolean.toString(discordEnabled));
		props.setProperty("discordBotToken", discordBotToken);
		props.setProperty("discordGuildId", discordGuildId);
		props.setProperty("discordChatChannelId", discordChatChannelId);
		props.setProperty("discordImageChannelId", discordImageChannelId);
		props.setProperty("discordOrderChannelId", discordOrderChannelId);
		props.setProperty("discordAnticheatChannelId", discordAnticheatChannelId);
		props.setProperty("discordCommandChannelIds", discordCommandChannelIds);
		props.setProperty("discordBridgeGameToDiscord", Boolean.toString(discordBridgeGameToDiscord));
		props.setProperty("discordBridgeDiscordToGame", Boolean.toString(discordBridgeDiscordToGame));
		props.setProperty("discordMessageMaxLength", Integer.toString(discordMessageMaxLength));
		props.setProperty("discordQueueCapacity", Integer.toString(discordQueueCapacity));
		props.setProperty("discordStatusOnWeb", Boolean.toString(discordStatusOnWeb));
		props.setProperty("discordSkinEnabled", Boolean.toString(discordSkinEnabled));
		props.setProperty("discordPlayerLinks", discordPlayerLinks);
		props.setProperty("discordSkinRoleIds", discordSkinRoleIds);
		props.setProperty("discordSkinCooldownSeconds", Integer.toString(discordSkinCooldownSeconds));
		props.setProperty("discordSkinMaxBytes", Integer.toString(discordSkinMaxBytes));
		props.setProperty("discordSkinAllowedHosts", discordSkinAllowedHosts);
		props.setProperty("discordWebhookChat", Boolean.toString(discordWebhookChat));
		props.setProperty("discordWebhookNamePrefix", discordWebhookNamePrefix);
		props.setProperty("discordRepostAsPlayer", Boolean.toString(discordRepostAsPlayer));
		props.setProperty("warehouseAggregatePlain", Boolean.toString(warehouseAggregatePlain));
		props.setProperty("warehouseShardMaxEntries", Integer.toString(warehouseShardMaxEntries));
		props.setProperty("chatNotifyMarket", Boolean.toString(chatNotifyMarket));
		props.setProperty("chatNotifyOutbid", Boolean.toString(chatNotifyOutbid));
		props.setProperty("webNotifyServerSales", Boolean.toString(webNotifyServerSales));
		props.setProperty("chatNotifyThrottleSeconds", Integer.toString(chatNotifyThrottleSeconds));
		props.setProperty("marketNoticeKeepDays", Integer.toString(marketNoticeKeepDays));
		props.setProperty("statusPowerEnabled", Boolean.toString(statusPowerEnabled));
		props.setProperty("statusPowerCpuTdpW", Double.toString(statusPowerCpuTdpW));
		props.setProperty("statusPowerCpuIdleW", Double.toString(statusPowerCpuIdleW));
		props.setProperty("statusPowerPlatformW", Double.toString(statusPowerPlatformW));
		props.setProperty("statusPowerPsuEfficiency", Double.toString(statusPowerPsuEfficiency));
		props.setProperty("statusPowerPricePerKwh", Double.toString(statusPowerPricePerKwh));
		props.setProperty("statusPowerCurrency", statusPowerCurrency);
		try {
			Path parent = file.getParent();
			if (parent != null) Files.createDirectories(parent);
			try (OutputStream out = Files.newOutputStream(file)) {
				props.store(out, "Time SMP configuration. Restart the server after editing.");
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.error("[timesmp] Could not write config", e);
		}
	}

	/** True when {@code name} is listed in {@code admins} (case-insensitive, trimmed). */
	public boolean isAdmin(String name) {
		return containsName(admins, name);
	}

	/**
	 * True when {@code name} may use the server: admins always pass, an empty
	 * {@code players} list means "no restriction", otherwise the name must be listed.
	 */
	public boolean isAllowed(String name) {
		if (name == null || name.isBlank()) return false;
		if (isAdmin(name)) return true;
		if (parseNames(players).isEmpty()) return true;
		return containsName(players, name);
	}

	static List<String> parseNames(String csv) {
		List<String> out = new ArrayList<>();
		if (csv == null) return out;
		for (String part : csv.split(",")) {
			String n = part.trim();
			if (!n.isEmpty()) out.add(n.toLowerCase(Locale.ROOT));
		}
		return out;
	}

	private static boolean containsName(String csv, String name) {
		if (name == null || name.isBlank()) return false;
		String needle = name.trim().toLowerCase(Locale.ROOT);
		for (String n : parseNames(csv)) {
			if (n.equals(needle)) return true;
		}
		return false;
	}

	public Path regionsFile() {
		return dir().resolve("regions.json");
	}

	public Path sessionsFile() {
		return dir().resolve("sessions.json");
	}

	public Path accountsFile() {
		return dir().resolve("accounts.json");
	}

	/** Directory that holds every data file ({@code config/timesmp}). */
	public Path dataDir() {
		return dir();
	}

	public Path mailboxFile() {
		return dir().resolve("mailbox.json");
	}

	public Path shopUsageFile() {
		return dir().resolve("shop-usage.json");
	}

	public Path auctionsFile() {
		return dir().resolve("auctions.json");
	}

	/** Directory holding one item-cache JSON file per player UUID. */
	public Path playerItemsDir() {
		return dir().resolve("player-items");
	}

	private Path dir() {
		return file.getParent();
	}

	private int getInt(String key, int def, int min, int max) {
		int v = def;
		try {
			v = Integer.parseInt(props.getProperty(key, Integer.toString(def)).trim());
		} catch (NumberFormatException ignored) {
		}
		return Math.max(min, Math.min(max, v));
	}

	private boolean getBool(String key, boolean def) {
		String raw = props.getProperty(key);
		if (raw == null) return def;
		raw = raw.trim();
		if (raw.equalsIgnoreCase("true") || raw.equalsIgnoreCase("yes") || raw.equals("1")) return true;
		if (raw.equalsIgnoreCase("false") || raw.equalsIgnoreCase("no") || raw.equals("0")) return false;
		return def;
	}

	private long getLong(String key, long def, long min, long max) {
		long v = def;
		try {
			v = Long.parseLong(props.getProperty(key, Long.toString(def)).trim());
		} catch (NumberFormatException ignored) {
		}
		return Math.max(min, Math.min(max, v));
	}

	private double getDouble(String key, double def, double min, double max) {
		double v = def;
		try {
			v = Double.parseDouble(props.getProperty(key, Double.toString(def)).trim());
		} catch (NumberFormatException ignored) {
		}
		return Math.max(min, Math.min(max, v));
	}

	public static String randomHex(int bytes) {
		byte[] b = new byte[bytes];
		SecureRandom rnd = new SecureRandom();
		rnd.nextBytes(b);
		StringBuilder sb = new StringBuilder();
		for (byte x : b) {
			sb.append(String.format("%02x", x));
		}
		return sb.toString();
	}
}
