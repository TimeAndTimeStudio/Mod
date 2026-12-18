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
	public String blockedItems = "bedrock,command_block,barrier,player_head";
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
	/**
	 * Let the server pick view/simulation distance from MSPT. When on, players
	 * get {@link #dynamicDistanceMaxView} chunks as soon as they join and the
	 * distance is stepped down only when the tick cannot keep up (and by player
	 * count: see {@code DynamicDistanceManager.capForPlayers}).
	 */
	public boolean dynamicDistanceEnabled = true;
	/** How often the distance is re-checked (seconds). */
	public int dynamicDistanceCheckSeconds = 10;
	/**
	 * View distance to open at and climb back to. It is a target, not a cap on
	 * {@code server.properties}: 12 by default, 4..32.
	 */
	public int dynamicDistanceMaxView = 12;
	/**
	 * How often the worlds folder is rescanned while the server runs. A rescan
	 * lists and validates every world folder, so on an open-world branch with a
	 * fixed world set it does not need to run often.
	 */
	public int worldScanSeconds = 300;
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
	/**
	 * How long after listing or bidding the owner is still allowed to cancel.
	 * Guards the "list it, pull it back into /mail" round trip: an auction that
	 * can be cancelled immediately is a free way to park items in the mailbox.
	 * Set to 0 to allow cancelling at any time again.
	 */
	public int marketCancelLockSeconds = 3600;
	/**
	 * Play short vanilla note-block sounds for countdowns and notifications
	 * (teleport warmup, item clear, auto-restart, protection). Vanilla sounds
	 * only — no resource-pack edits required.
	 */
	public boolean notifySoundsEnabled = true;
	/** Play a rising note-block pling on each teleport-warmup second. */
	public boolean teleportCountdownSound = true;
	/** Play a ticking note-block sound on each combat-tag countdown second. */
	public boolean combatCountdownSound = true;
	/** Show the sell / warehouse price of the held item on the action bar. */
	public boolean handPriceActionbarEnabled = true;
	/** How often (seconds) the held-item price is refreshed on the action bar. */
	public int handPriceActionbarSeconds = 1;
	/** How long (seconds) the held-item price stays visible before it hides. */
	public int handPriceActionbarShowSeconds = 3;
	/** Combat tagging: leaving a fight (disconnect or any dimension change) kills the player. */
	public boolean combatTagEnabled = true;
	/**
	 * Tag on player-vs-player damage only. Off would also tag a victim hit by a
	 * mob, lava or a fall, which turns every accident into a combat-log trap.
	 */
	public boolean combatTagPvpOnly = true;
	public int combatTagSeconds = 30;

	/**
	 * Login queue: when the world is full, keep the connection in the
	 * configuration phase and let players in by arrival order instead of
	 * turning them away (vanilla just refuses the 26th player).
	 */
	public boolean loginQueueEnabled = true;
	/** Players allowed in the world; 0 = the {@code max-players} of server.properties. */
	public int loginQueueMaxPlayers = 0;
	/** How often a waiting player's dialog is refreshed (seconds). */
	public int loginQueueNoticeSeconds = 10;
	/** Give up after this long in the queue; 0 = wait forever. */
	public int loginQueueWaitMinutes = 30;
	/**
	 * Soft cap for the silverfish an {@code Infested} effect spawns. Killing the
	 * excess would delete the player's XP, so spawns are throttled instead: full
	 * speed below {@link #silverfishSoftCap}, slowing until
	 * {@link #silverfishSoftCapHard}, refused at or above it.
	 */
	public boolean silverfishSoftCapEnabled = true;
	/** Swarm size (silverfish within {@link #silverfishSoftCapRadius}) where throttling starts. */
	public int silverfishSoftCap = 48;
	/** Swarm size where the spawn batch is refused until players collect the swarm. */
	public int silverfishSoftCapHard = 64;
	/** Half-width in blocks of the box a swarm is counted in. */
	public int silverfishSoftCapRadius = 16;
	/** Re-count a player's swarm every this many ticks; the cap never scans per hit. */
	public int silverfishSoftCapSampleTicks = 20;
	/** Average tick time (ms) at which a slow server throttles infested spawns; 0 disables. */
	public int silverfishSoftCapMspt = 45;
	/** Duel arena ({@code /duel}): challenge, random find arena, 60s winner loot window. */
	public boolean duelEnabled = true;
	public int duelReturnCountdownSeconds = 60;
	public int duelChallengeTimeoutSeconds = 120;
	/** A creeper targeting a claim owner may break blocks inside that owner's claim. */
	public boolean creeperBreaksOwnClaim = true;

	/** Send resource pack push packet to connecting players automatically. */
	public boolean resourcePackAutoPush = true;
	public String resourcePackUrl = "https://github.com/TimeAndTimeStudio/Mod/releases/download/openworld-latest/resourcepack.zip";
	public String resourcePackHash = "";
	public String resourcePackPrompt = "Time SMP Resource Pack";

	/** Read-only status dashboard served by the mod's own Java HttpServer. */
	public boolean statusWebEnabled = true;
	public String statusWebBind = "0.0.0.0";
	public int statusWebPort = 8010;
	public String statusWebToken = "";
	/**
	 * Comma-separated CIDRs allowed to reach the dashboard (empty = any). Lets the
	 * web UI stay LAN-only even when a router forwards the port from the internet.
	 */
	public String statusWebAllowCidrs = "";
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
	public String statusModUpdateUrl = "https://github.com/TimeAndTimeStudio/Mod/releases/download/openworld-latest/timesmp-openworld.jar";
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
		// Drop the removed player allowlist key; server access is gated by the
		// vanilla whitelist (white-list + enforce-whitelist + twhite.txt) only.
		props.remove("players");
		// Drop the admin allowlist key too; admin rights come from OP only.
		props.remove("admins");
		// Retired: the anti-cheat and anti-xray systems were removed outright, so
		// an owner's file loses every key they used to configure.
		for (String retired : new String[] {
				"antiCheatEnabled", "antiCheatMode", "antiCheatKickVl",
				"antiCheatFreecamEnabled", "antiCheatFreecamHoverSeconds",
				"antiCheatFreecamIdleLogSeconds", "antiCheatFreecamFrozenLookSeconds",
				"antiCheatFreecamFrozenLookVl", "antiCheatFreecamInsideVl",
				"antiCheatFreecamFalseGroundVl", "antiCheatFreecamUnloadedVl",
				"antiCheatFreecamReachEnabled", "antiCheatFreecamReachVl",
				"antiCheatFastBreakAirborneTolerance", "antiCheatVehicleEnabled",
				"antiCheatVehicleEnforce", "antiCheatVehicleMaxStep",
				"antiCheatFastPlaceEnabled", "antiCheatAimEnabled",
				"antiCheatAimGcdEnabled", "antiCheatAimSnapEnabled",
				"antiCheatSwapEnabled", "antiCheatFloodEnabled",
				"antiCheatVlPersistEnabled", "antiCheatSignProbeEnabled",
				"antiCheatSignProbeSeconds", "antiCheatSignProbeKeys",
				"antiCheatFreecamCrouchInsideTicks",
				"antiXrayEnabled", "antiXrayMode", "antiXrayMaxY",
				"antiXrayUpdateRadius", "antiXrayHideChests", "antiXrayEdgeOpaque",
				"antiXrayStrict", "antiXrayFillTunnels", "antiXrayFillTunnelsBudget",
				"antiXrayFakeDensity"}) {
			props.remove(retired);
		}
		// Retired: the Discord integration is gone from this brand, so every
		// discord* key has no reader and is dropped from an owner's file.
		for (String retired : new String[] {
				"discordEnabled", "discordBotToken", "discordGuildId",
				"discordChatChannelId", "discordOrderChannelId", "discordAuctionChannelId",
				"discordAnticheatChannelId", "discordCommandChannelIds",
				"discordBridgeGameToDiscord", "discordBridgeDiscordToGame",
				"discordMessageMaxLength", "discordQueueCapacity", "discordStatusOnWeb",
				"discordSkinEnabled", "discordPlayerLinks", "discordSkinRoleIds",
				"discordSkinCooldownSeconds", "discordSkinMaxBytes", "discordSkinAllowedHosts",
				"discordWebhookChat", "discordWebhookNamePrefix", "discordRepostAsPlayer",
				"discordChatPrivateWhenOffline", "discordChatCleanupSeconds",
				"discordOfflineHideRole", "discordImageChannelId",
				"imageMaxBytes", "imageMaxPerPlayer",
				"imageMaxTiles", "imageUploadCooldownSeconds"}) {
			props.remove(retired);
		}
		// Retired: logging in always lands in the lobby now; the world picker is
		// what moves a player on, so there is no automatic restore to configure.
		props.remove("returnToLastDimension");
		// Retired: the claim system is gone, so its settings have no reader.
		for (String retired : new String[] {
				"claimRideGuard", "claimRideSweepSeconds", "claimRideGuardMessage",
				"creeperBreaksOwnClaim", "cellSize", "freeCellsPerPlayer",
				"maxCellsPerPlayer", "claimPriceBase", "claimPriceStep", "claimAuctionFeePercent",
				"claimTpWarmupSeconds", "spawnProtectedCells", "zoneAnnouncements",
				"duelEnabled", "duelReturnCountdownSeconds", "duelChallengeTimeoutSeconds"}) {
			props.remove(retired);
		}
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
		dynamicDistanceEnabled = getBool("dynamicDistanceEnabled", dynamicDistanceEnabled);
		dynamicDistanceCheckSeconds = getInt("dynamicDistanceCheckSeconds", dynamicDistanceCheckSeconds, 5, 600);
		dynamicDistanceMaxView = getInt("dynamicDistanceMaxView", dynamicDistanceMaxView, 4, 32);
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
		marketCancelLockSeconds = getInt("marketCancelLockSeconds", marketCancelLockSeconds, 0, 604_800);
		handPriceActionbarEnabled = getBool("handPriceActionbarEnabled", handPriceActionbarEnabled);
		handPriceActionbarSeconds = getInt("handPriceActionbarSeconds", handPriceActionbarSeconds, 1, 60);
		handPriceActionbarShowSeconds = getInt("handPriceActionbarShowSeconds", handPriceActionbarShowSeconds, 1, 60);
		combatTagEnabled = getBool("combatTagEnabled", combatTagEnabled);
		combatTagPvpOnly = getBool("combatTagPvpOnly", combatTagPvpOnly);
		combatTagSeconds = getInt("combatTagSeconds", combatTagSeconds, 1, 600);
		loginQueueEnabled = getBool("loginQueueEnabled", loginQueueEnabled);
		loginQueueMaxPlayers = getInt("loginQueueMaxPlayers", loginQueueMaxPlayers, 0, 10_000);
		loginQueueNoticeSeconds = getInt("loginQueueNoticeSeconds", loginQueueNoticeSeconds, 3, 300);
		loginQueueWaitMinutes = getInt("loginQueueWaitMinutes", loginQueueWaitMinutes, 0, 10_080);
		silverfishSoftCapEnabled = getBool("silverfishSoftCapEnabled", silverfishSoftCapEnabled);
		silverfishSoftCap = getInt("silverfishSoftCap", silverfishSoftCap, 1, 2000);
		silverfishSoftCapHard = getInt("silverfishSoftCapHard", silverfishSoftCapHard, 2, 4000);
		if (silverfishSoftCapHard <= silverfishSoftCap) silverfishSoftCapHard = silverfishSoftCap + 1;
		silverfishSoftCapRadius = getInt("silverfishSoftCapRadius", silverfishSoftCapRadius, 4, 128);
		silverfishSoftCapSampleTicks = getInt("silverfishSoftCapSampleTicks", silverfishSoftCapSampleTicks, 20, 1200);
		silverfishSoftCapMspt = getInt("silverfishSoftCapMspt", silverfishSoftCapMspt, 0, 1000);
		duelEnabled = getBool("duelEnabled", duelEnabled);
		duelReturnCountdownSeconds = getInt("duelReturnCountdownSeconds", duelReturnCountdownSeconds, 5, 600);
		duelChallengeTimeoutSeconds = getInt("duelChallengeTimeoutSeconds", duelChallengeTimeoutSeconds, 10, 3600);
		notifySoundsEnabled = getBool("notifySoundsEnabled", notifySoundsEnabled);
		teleportCountdownSound = getBool("teleportCountdownSound", teleportCountdownSound);
		combatCountdownSound = getBool("combatCountdownSound", combatCountdownSound);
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
		statusWebAllowCidrs = props.getProperty("statusWebAllowCidrs", statusWebAllowCidrs).trim();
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
		// Keys retired with the anti-freecam guard rework: drop them from old
		// files so nothing keeps reading values that no longer mean anything.
		for (String dead : new String[]{"antiFreecamEnabled", "antiFreecamRadius",
				"antiFreecamResendDistance", "antiFreecamHideBuilds",
				"antiFreecamHideFluids", "antiFreecamFillAir"}) {
			if (props.remove(dead) != null) changed = true;
		}
		// Keys retired with the custom item sweeps: vanilla despawn (5 min) is
		// the only item lifetime now, so an owner's old values would be lies.
		for (String dead : new String[]{"itemClearEnabled", "itemClearSeconds",
				"itemClearWarnings", "itemClearMessage",
				"itemVanishOnReturn", "itemClearOnShutdown"}) {
			if (props.remove(dead) != null) changed = true;
		}
		// Surface the new keys in the owner's file so they can edit them.
		for (String key : new String[]{"currencyName", "startingBalance",
				"pbkdf2Iterations", "pricesUrl", "pricesAccessKey", "priceRefreshSeconds", "sellPercent",
				"buyPercent", "enchantSellBonusEnabled", "enchantSellBonusPercentPerLevel",
				"enchantSellBonusMaxPercent", "blockedItems", "shopMaxQtyPerTx", "shopDailyBuyQty", "mailboxMaxEntries",
				"warehouseShopMultiplier", "warehouseShopSurgePerUnitPercent", "warehouseShopSurgeMaxPercent",
				"priceAdjustIntervalMinutes",
				"auctionMaxActivePerPlayer", "auctionDefaultHours", "auctionMaxHours", "auctionFeePercent",
				"auctionMinIncrementPercent", "auctionAntiSnipeSeconds", "auctionHistoryDays",
				"marketMaxActivePerPlayer", "marketFeePercent", "marketHistoryDays", "worldDirectory", "worldScanSeconds", "worldIdleUnloadSeconds",
				"dynamicDistanceEnabled", "dynamicDistanceCheckSeconds", "dynamicDistanceMaxView",
				"worldPlayerCommands", "lobbyRealTime", "lobbyTimeZone", "lobbyTimeUrl", "lobbyTimeFallbackUrl",
				"lobbyTimeSyncSeconds", "lobbyWeather", "lobbyWeatherLatitude", "lobbyWeatherLongitude",
				"lobbyWeatherUrl", "lobbyWeatherSyncSeconds",
				"lobbyFacingTargetX", "lobbyFacingTargetY", "lobbyFacingTargetZ", "lobbyFacingYaw", "lobbyFacingPitch",
				"homeFreeCount", "homePriceStep", "homePriceMax",
				"resourcePackAutoPush",
				"resourcePackUrl", "resourcePackHash", "resourcePackPrompt",
				"marketCancelLockSeconds",
				"notifySoundsEnabled", "teleportCountdownSound", "combatCountdownSound",
				"handPriceActionbarEnabled", "handPriceActionbarSeconds", "handPriceActionbarShowSeconds",
				"combatTagEnabled", "combatTagPvpOnly", "combatTagSeconds",
				"loginQueueEnabled", "loginQueueMaxPlayers", "loginQueueNoticeSeconds", "loginQueueWaitMinutes",
				"silverfishSoftCapEnabled", "silverfishSoftCap", "silverfishSoftCapHard",
				"silverfishSoftCapRadius", "silverfishSoftCapSampleTicks", "silverfishSoftCapMspt",
				"statusWebEnabled", "statusWebBind", "statusWebPort", "statusWebToken",
				"statusWebWriteRatePerSec",
				"statusWebAllowCidrs",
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
				"warehouseAggregatePlain", "warehouseShardMaxEntries",
				"chatNotifyMarket", "chatNotifyOutbid", "webNotifyServerSales",
				"chatNotifyThrottleSeconds", "marketNoticeKeepDays",
				"statusPowerEnabled", "statusPowerCpuTdpW", "statusPowerCpuIdleW",
				"statusPowerPlatformW", "statusPowerPsuEfficiency",
				"statusPowerPricePerKwh", "statusPowerCurrency"}) {
			if (!props.containsKey(key)) {
				props.setProperty(key, switch (key) {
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
					case "dynamicDistanceEnabled" -> Boolean.toString(dynamicDistanceEnabled);
					case "dynamicDistanceCheckSeconds" -> Integer.toString(dynamicDistanceCheckSeconds);
					case "dynamicDistanceMaxView" -> Integer.toString(dynamicDistanceMaxView);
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
					case "marketCancelLockSeconds" -> Integer.toString(marketCancelLockSeconds);
					case "notifySoundsEnabled" -> Boolean.toString(notifySoundsEnabled);
					case "teleportCountdownSound" -> Boolean.toString(teleportCountdownSound);
					case "combatCountdownSound" -> Boolean.toString(combatCountdownSound);
					case "handPriceActionbarEnabled" -> Boolean.toString(handPriceActionbarEnabled);
					case "handPriceActionbarSeconds" -> Integer.toString(handPriceActionbarSeconds);
					case "handPriceActionbarShowSeconds" -> Integer.toString(handPriceActionbarShowSeconds);
					case "combatTagEnabled" -> Boolean.toString(combatTagEnabled);
					case "combatTagPvpOnly" -> Boolean.toString(combatTagPvpOnly);
					case "combatTagSeconds" -> Integer.toString(combatTagSeconds);
					case "loginQueueEnabled" -> Boolean.toString(loginQueueEnabled);
					case "loginQueueMaxPlayers" -> Integer.toString(loginQueueMaxPlayers);
					case "loginQueueNoticeSeconds" -> Integer.toString(loginQueueNoticeSeconds);
					case "loginQueueWaitMinutes" -> Integer.toString(loginQueueWaitMinutes);
					case "silverfishSoftCapEnabled" -> Boolean.toString(silverfishSoftCapEnabled);
					case "silverfishSoftCap" -> Integer.toString(silverfishSoftCap);
					case "silverfishSoftCapHard" -> Integer.toString(silverfishSoftCapHard);
					case "silverfishSoftCapRadius" -> Integer.toString(silverfishSoftCapRadius);
					case "silverfishSoftCapSampleTicks" -> Integer.toString(silverfishSoftCapSampleTicks);
					case "silverfishSoftCapMspt" -> Integer.toString(silverfishSoftCapMspt);
					case "resourcePackAutoPush" -> Boolean.toString(resourcePackAutoPush);
					case "resourcePackUrl" -> resourcePackUrl;
					case "resourcePackHash" -> resourcePackHash;
					case "resourcePackPrompt" -> resourcePackPrompt;
					case "statusWebEnabled" -> Boolean.toString(statusWebEnabled);
					case "statusWebBind" -> statusWebBind;
					case "statusWebPort" -> Integer.toString(statusWebPort);
					case "statusWebToken" -> statusWebToken;
					case "statusWebAllowCidrs" -> statusWebAllowCidrs;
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

	/**
	 * Set one property by its config key and re-parse so the field and the
	 * property file agree immediately. Returns {@code false} for an unknown key:
	 * the caller is a command that must tell an operator which names exist
	 * instead of silently doing nothing.
	 */
	public synchronized boolean setByKey(String key, String value) {
		if (!props.containsKey(key)) return false;
		props.setProperty(key, value);
		load();
		return true;
	}

	public synchronized void save() {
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
		props.setProperty("dynamicDistanceEnabled", Boolean.toString(dynamicDistanceEnabled));
		props.setProperty("dynamicDistanceCheckSeconds", Integer.toString(dynamicDistanceCheckSeconds));
		props.setProperty("dynamicDistanceMaxView", Integer.toString(dynamicDistanceMaxView));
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
		props.setProperty("marketCancelLockSeconds", Integer.toString(marketCancelLockSeconds));
		props.setProperty("notifySoundsEnabled", Boolean.toString(notifySoundsEnabled));
		props.setProperty("teleportCountdownSound", Boolean.toString(teleportCountdownSound));
		props.setProperty("combatCountdownSound", Boolean.toString(combatCountdownSound));
		props.setProperty("handPriceActionbarEnabled", Boolean.toString(handPriceActionbarEnabled));
		props.setProperty("handPriceActionbarSeconds", Integer.toString(handPriceActionbarSeconds));
		props.setProperty("handPriceActionbarShowSeconds", Integer.toString(handPriceActionbarShowSeconds));
		props.setProperty("combatTagEnabled", Boolean.toString(combatTagEnabled));
		props.setProperty("combatTagPvpOnly", Boolean.toString(combatTagPvpOnly));
		props.setProperty("combatTagSeconds", Integer.toString(combatTagSeconds));
		props.setProperty("silverfishSoftCapEnabled", Boolean.toString(silverfishSoftCapEnabled));
		props.setProperty("silverfishSoftCap", Integer.toString(silverfishSoftCap));
		props.setProperty("silverfishSoftCapHard", Integer.toString(silverfishSoftCapHard));
		props.setProperty("silverfishSoftCapRadius", Integer.toString(silverfishSoftCapRadius));
		props.setProperty("silverfishSoftCapSampleTicks", Integer.toString(silverfishSoftCapSampleTicks));
		props.setProperty("silverfishSoftCapMspt", Integer.toString(silverfishSoftCapMspt));
		props.setProperty("statusWebEnabled", Boolean.toString(statusWebEnabled));
		props.setProperty("statusWebBind", statusWebBind);
		props.setProperty("statusWebPort", Integer.toString(statusWebPort));
		props.setProperty("statusWebToken", statusWebToken);
		props.setProperty("statusWebAllowCidrs", statusWebAllowCidrs);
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

	static List<String> parseNames(String csv) {
		List<String> out = new ArrayList<>();
		if (csv == null) return out;
		for (String part : csv.split(",")) {
			String n = part.trim();
			if (!n.isEmpty()) out.add(n.toLowerCase(Locale.ROOT));
		}
		return out;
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
