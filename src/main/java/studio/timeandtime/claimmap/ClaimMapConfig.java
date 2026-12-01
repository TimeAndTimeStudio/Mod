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
import java.util.List;
import java.util.Locale;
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
	/** Items that can never be bought, sold or auctioned. */
	public String blockedItems = "bedrock,command_block,barrier";
	/** Maximum items per shop transaction (36 stacks x 64). */
	public int shopMaxQtyPerTx = 2304;
	/** Per-player, per-item daily buy quota. 0 = unlimited. */
	public int shopDailyBuyQty = 0;
	/** Maximum entries in one player's mailbox. */
	public int mailboxMaxEntries = 500;
	/** Auction house (PHASES.md 6.2). */
	public int auctionMaxActivePerPlayer = 5;
	public int auctionDefaultHours = 24;
	public int auctionMaxHours = 72;
	public int auctionFeePercent = 5;
	public int auctionListFeePercent = 0;
	public int auctionMinIncrementPercent = 5;
	public int auctionAntiSnipeSeconds = 60;
	/** Maximum simultaneous fixed-price listings per player in the player market. */
	public int marketMaxActivePerPlayer = 10;
	/** Folder (relative to the server root) containing independent world saves. */
	public String worldDirectory = "worlds";
	/** How often the worlds folder is rescanned while the server runs. */
	public int worldScanSeconds = 30;
	/** Idle time before an empty loaded world is unloaded; 0 keeps it loaded. */
	public int worldIdleUnloadSeconds = 0;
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
	public int lobbyFacingTargetY = -62;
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
	public int statusRefreshMs = 2000;
	public int statusSnapshotMs = 1000;
	public int statusActivityAfkSeconds = 120;
	public int statusEntitySampleSeconds = 5;
	public boolean statusHostProcesses = true;
	public boolean statusHistoryEnabled = true;
	public int statusHistorySeconds = 60;
	public int statusHistoryDays = 7;
	/** Estimated power draw model (there is no readable wall meter on this host). */
	public boolean statusPowerEnabled = true;
	public double statusPowerCpuTdpW = 77.0;
	public double statusPowerCpuIdleW = 12.0;
	public double statusPowerPlatformW = 22.0;
	public double statusPowerPsuEfficiency = 0.85;
	public double statusPowerPricePerKwh = 4.0;
	public String statusPowerCurrency = "THB";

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
		mailboxMaxEntries = getInt("mailboxMaxEntries", mailboxMaxEntries, 1, 100_000);
		auctionMaxActivePerPlayer = getInt("auctionMaxActivePerPlayer", auctionMaxActivePerPlayer, 1, 1000);
		auctionDefaultHours = getInt("auctionDefaultHours", auctionDefaultHours, 1, 720);
		auctionMaxHours = getInt("auctionMaxHours", auctionMaxHours, 1, 720);
		if (auctionDefaultHours > auctionMaxHours) auctionDefaultHours = auctionMaxHours;
		auctionFeePercent = getInt("auctionFeePercent", auctionFeePercent, 0, 100);
		auctionListFeePercent = getInt("auctionListFeePercent", auctionListFeePercent, 0, 100);
		auctionMinIncrementPercent = getInt("auctionMinIncrementPercent", auctionMinIncrementPercent, 1, 1000);
		auctionAntiSnipeSeconds = getInt("auctionAntiSnipeSeconds", auctionAntiSnipeSeconds, 0, 3600);
		marketMaxActivePerPlayer = getInt("marketMaxActivePerPlayer", marketMaxActivePerPlayer, 1, 1000);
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
		statusRefreshMs = getInt("statusRefreshMs", statusRefreshMs, 500, 60_000);
		statusSnapshotMs = getInt("statusSnapshotMs", statusSnapshotMs, 250, 60_000);
		statusActivityAfkSeconds = getInt("statusActivityAfkSeconds", statusActivityAfkSeconds, 10, 86_400);
		statusEntitySampleSeconds = getInt("statusEntitySampleSeconds", statusEntitySampleSeconds, 1, 3_600);
		statusHostProcesses = getBool("statusHostProcesses", statusHostProcesses);
		statusHistoryEnabled = getBool("statusHistoryEnabled", statusHistoryEnabled);
		statusHistorySeconds = getInt("statusHistorySeconds", statusHistorySeconds, 10, 3_600);
		statusHistoryDays = getInt("statusHistoryDays", statusHistoryDays, 1, 365);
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

		boolean changed = false;
		// Surface the new keys in the owner's file so they can edit them.
		for (String key : new String[]{"players", "admins", "currencyName", "startingBalance",
				"pbkdf2Iterations", "pricesUrl", "pricesAccessKey", "priceRefreshSeconds", "sellPercent",
				"buyPercent", "blockedItems", "shopMaxQtyPerTx", "shopDailyBuyQty", "mailboxMaxEntries",
				"auctionMaxActivePerPlayer", "auctionDefaultHours", "auctionMaxHours", "auctionFeePercent",
				"auctionListFeePercent", "auctionMinIncrementPercent", "auctionAntiSnipeSeconds",
				"marketMaxActivePerPlayer", "worldDirectory", "worldScanSeconds", "worldIdleUnloadSeconds",
				"worldPlayerCommands", "lobbyRealTime", "lobbyTimeZone", "lobbyTimeUrl", "lobbyTimeFallbackUrl",
				"lobbyTimeSyncSeconds", "lobbyWeather", "lobbyWeatherLatitude", "lobbyWeatherLongitude",
				"lobbyWeatherUrl", "lobbyWeatherSyncSeconds",
				"lobbyFacingTargetX", "lobbyFacingTargetY", "lobbyFacingTargetZ", "lobbyFacingYaw", "lobbyFacingPitch",
				"homeFreeCount", "homePriceStep", "homePriceMax",
				"zoneAnnouncements", "resourcePackAutoPush",
				"resourcePackUrl", "resourcePackHash", "resourcePackPrompt",
				"itemClearEnabled", "itemClearSeconds", "itemClearWarnings", "itemClearMessage",
				"creeperBreaksOwnClaim",
				"statusWebEnabled", "statusWebBind", "statusWebPort", "statusWebToken",
				"statusRefreshMs", "statusSnapshotMs", "statusActivityAfkSeconds",
				"statusEntitySampleSeconds", "statusHostProcesses",
				"statusHistoryEnabled", "statusHistorySeconds", "statusHistoryDays",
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
					case "blockedItems" -> blockedItems;
					case "shopMaxQtyPerTx" -> Integer.toString(shopMaxQtyPerTx);
					case "shopDailyBuyQty" -> Integer.toString(shopDailyBuyQty);
					case "mailboxMaxEntries" -> Integer.toString(mailboxMaxEntries);
					case "auctionMaxActivePerPlayer" -> Integer.toString(auctionMaxActivePerPlayer);
					case "auctionDefaultHours" -> Integer.toString(auctionDefaultHours);
					case "auctionMaxHours" -> Integer.toString(auctionMaxHours);
					case "auctionFeePercent" -> Integer.toString(auctionFeePercent);
					case "auctionListFeePercent" -> Integer.toString(auctionListFeePercent);
					case "auctionMinIncrementPercent" -> Integer.toString(auctionMinIncrementPercent);
					case "auctionAntiSnipeSeconds" -> Integer.toString(auctionAntiSnipeSeconds);
					case "marketMaxActivePerPlayer" -> Integer.toString(marketMaxActivePerPlayer);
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
					case "creeperBreaksOwnClaim" -> Boolean.toString(creeperBreaksOwnClaim);
					case "resourcePackAutoPush" -> Boolean.toString(resourcePackAutoPush);
					case "resourcePackUrl" -> resourcePackUrl;
					case "resourcePackHash" -> resourcePackHash;
					case "resourcePackPrompt" -> resourcePackPrompt;
					case "statusWebEnabled" -> Boolean.toString(statusWebEnabled);
					case "statusWebBind" -> statusWebBind;
					case "statusWebPort" -> Integer.toString(statusWebPort);
					case "statusWebToken" -> statusWebToken;
					case "statusRefreshMs" -> Integer.toString(statusRefreshMs);
					case "statusSnapshotMs" -> Integer.toString(statusSnapshotMs);
					case "statusActivityAfkSeconds" -> Integer.toString(statusActivityAfkSeconds);
					case "statusEntitySampleSeconds" -> Integer.toString(statusEntitySampleSeconds);
					case "statusHostProcesses" -> Boolean.toString(statusHostProcesses);
					case "statusHistoryEnabled" -> Boolean.toString(statusHistoryEnabled);
					case "statusHistorySeconds" -> Integer.toString(statusHistorySeconds);
					case "statusHistoryDays" -> Integer.toString(statusHistoryDays);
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
		props.setProperty("blockedItems", blockedItems);
		props.setProperty("shopMaxQtyPerTx", Integer.toString(shopMaxQtyPerTx));
		props.setProperty("shopDailyBuyQty", Integer.toString(shopDailyBuyQty));
		props.setProperty("mailboxMaxEntries", Integer.toString(mailboxMaxEntries));
		props.setProperty("auctionMaxActivePerPlayer", Integer.toString(auctionMaxActivePerPlayer));
		props.setProperty("auctionDefaultHours", Integer.toString(auctionDefaultHours));
		props.setProperty("auctionMaxHours", Integer.toString(auctionMaxHours));
		props.setProperty("auctionFeePercent", Integer.toString(auctionFeePercent));
		props.setProperty("auctionListFeePercent", Integer.toString(auctionListFeePercent));
		props.setProperty("auctionMinIncrementPercent", Integer.toString(auctionMinIncrementPercent));
		props.setProperty("auctionAntiSnipeSeconds", Integer.toString(auctionAntiSnipeSeconds));
		props.setProperty("marketMaxActivePerPlayer", Integer.toString(marketMaxActivePerPlayer));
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
		props.setProperty("creeperBreaksOwnClaim", Boolean.toString(creeperBreaksOwnClaim));
		props.setProperty("statusWebEnabled", Boolean.toString(statusWebEnabled));
		props.setProperty("statusWebBind", statusWebBind);
		props.setProperty("statusWebPort", Integer.toString(statusWebPort));
		props.setProperty("statusWebToken", statusWebToken);
		props.setProperty("statusRefreshMs", Integer.toString(statusRefreshMs));
		props.setProperty("statusSnapshotMs", Integer.toString(statusSnapshotMs));
		props.setProperty("statusActivityAfkSeconds", Integer.toString(statusActivityAfkSeconds));
		props.setProperty("statusEntitySampleSeconds", Integer.toString(statusEntitySampleSeconds));
		props.setProperty("statusHostProcesses", Boolean.toString(statusHostProcesses));
		props.setProperty("statusHistoryEnabled", Boolean.toString(statusHistoryEnabled));
		props.setProperty("statusHistorySeconds", Integer.toString(statusHistorySeconds));
		props.setProperty("statusHistoryDays", Integer.toString(statusHistoryDays));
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
