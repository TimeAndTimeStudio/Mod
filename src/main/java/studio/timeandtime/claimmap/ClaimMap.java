package studio.timeandtime.claimmap;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import studio.timeandtime.claimmap.status.PlayerActivityTracker;
import studio.timeandtime.claimmap.status.StatusCollector;
import studio.timeandtime.claimmap.status.StatusHistoryStore;
import studio.timeandtime.claimmap.status.StatusHttpServer;
import studio.timeandtime.claimmap.status.MarketWebApi;
import studio.timeandtime.claimmap.status.IncomeReport;
import studio.timeandtime.claimmap.status.ModrinthUpdater;
import studio.timeandtime.claimmap.status.ModUpdateService;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Time SMP: server-only Fabric mod that divides the world into 500x500 cells
 * which players claim and manage through the in-game GUI, and protects those
 * claimed cells (see plan.md).
 */
public class ClaimMap implements ModInitializer {
	public static final String MOD_ID = "timesmp";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
	/** Data backup cadence (PHASES.md 2.7). */
	private static final long BACKUP_INTERVAL_MS = 60L * 60_000L;

	private static ClaimMap INSTANCE;

	public static ClaimMap instance() {
		return INSTANCE;
	}

	public static MinecraftServer getServer() {
		return INSTANCE == null ? null : INSTANCE.server;
	}

	/** Login gate, used by the command mixin to decide whether a command is allowed. */
	public AuthGate authGate() {
		return authGate;
	}

	public ClaimMapConfig config() {
		return config;
	}

	public studio.timeandtime.claimmap.world.WorldManager worldManager() {
		return worldManager;
	}

	public LandPriceService landPrices() {
		return landPrices;
	}

	public RegionManager regions() {
		return regions;
	}

	public EconomyManager economy() {
		return economy;
	}

	public AccountManager accounts() {
		return accounts;
	}

	public SalesTracker salesTracker() {
		return salesTracker;
	}

	public AuditLog audit() {
		return audit;
	}

	public DiscordBridge discordBridge() {
		return discordBridge;
	}

	public AuctionManager auctions() {
		return auctions;
	}

	public OrderManager orders() {
		return orders;
	}

	public PriceService prices() {
		return prices;
	}

	public TeleportManager teleports() {
		return teleports;
	}

	public HomeManager homeManager() {
		return homeManager;
	}

	public PlayerMarket playerMarket() {
		return playerMarket;
	}

	private static volatile ClaimMapConfig staticConfig;
	private static volatile studio.timeandtime.claimmap.antixray.AntiXrayEngine staticAntiXray;
	private static volatile studio.timeandtime.claimmap.anticheat.AntiCheatManager staticAntiCheat;
	private static volatile studio.timeandtime.claimmap.status.EventJournal staticEvents;
	private static volatile studio.timeandtime.claimmap.status.PlaytimeStore staticPlaytime;
	private static volatile studio.timeandtime.claimmap.image.ImageStore staticImages;
	private static volatile LastDeathStore staticLastDeaths;
	private static volatile CombatTagManager staticCombatTag;
	private static final studio.timeandtime.claimmap.perf.DynamicDistanceManager dynamicDistance =
			new studio.timeandtime.claimmap.perf.DynamicDistanceManager();
	private static final studio.timeandtime.claimmap.perf.ClumpOptimizer clumpOptimizer =
			new studio.timeandtime.claimmap.perf.ClumpOptimizer();

	public static ClaimMapConfig activeConfig() {
		return staticConfig;
	}

	public static studio.timeandtime.claimmap.antixray.AntiXrayEngine antiXray() {
		return staticAntiXray;
	}

	public static studio.timeandtime.claimmap.anticheat.AntiCheatManager antiCheat() {
		return staticAntiCheat;
	}

	public static studio.timeandtime.claimmap.status.EventJournal events() {
		return staticEvents;
	}

	public static studio.timeandtime.claimmap.status.PlaytimeStore playtime() {
		return staticPlaytime;
	}

	public static studio.timeandtime.claimmap.image.ImageStore images() {
		return staticImages;
	}

	/** Last-death lookup behind {@code /d}. */
	public static LastDeathStore lastDeaths() {
		return staticLastDeaths;
	}

	/** Combat tagging (combat-log). */
	public static CombatTagManager combatTag() {
		return staticCombatTag;
	}

	/** Registers {@code /d}: reports the player's most recent death. */
	private static void registerLastDeathCommand(
			com.mojang.brigadier.CommandDispatcher<net.minecraft.commands.CommandSourceStack> dispatcher) {
		dispatcher.register(net.minecraft.commands.Commands.literal("d")
				.requires(src -> src.getPlayer() != null)
				.executes(ctx -> {
					net.minecraft.server.level.ServerPlayer player = ctx.getSource().getPlayer();
					LastDeathStore.Death d = staticLastDeaths == null ? null : staticLastDeaths.get(player.getUUID());
					if (d == null) {
						player.sendSystemMessage(net.minecraft.network.chat.Component.literal(
								"§7[Death] ยังไม่มีข้อมูลจุดตายของคุณ"));
						return 0;
					}
					StringBuilder sb = new StringBuilder();
					sb.append("§c[Death] คุณเสียชีวิตล่าสุดที่ §fX: ").append((int) Math.floor(d.x()))
							.append(", Y: ").append((int) Math.floor(d.y()))
							.append(", Z: ").append((int) Math.floor(d.z()))
							.append(" §cมิติ §f").append(d.dimLabel());
					String time = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
							.format(java.time.Instant.ofEpochMilli(d.atMs())
									.atZone(java.time.ZoneId.systemDefault()));
					sb.append(" §7• เวลา: §f").append(time);
					if (player.level().dimension().identifier().toString().equals(d.dim())) {
						long dist = Math.round(Math.sqrt(player.distanceToSqr(d.x(), d.y(), d.z())));
						sb.append(" §7• ระยะจากที่ยืน: §f").append(dist).append(" บล็อก");
					}
					player.sendSystemMessage(net.minecraft.network.chat.Component.literal(sb.toString()));
					return 1;
				}));
	}

	/** Silences vanilla 26.3's noisy "standing on air - force-sending blocks below" console spam. */
	private static void installStandingOnAirLogFilter() {
		try {
			var root = (org.apache.logging.log4j.core.Logger) org.apache.logging.log4j.LogManager.getRootLogger();
			root.addFilter(new org.apache.logging.log4j.core.filter.AbstractFilter() {
				@Override
				public Result filter(org.apache.logging.log4j.core.LogEvent event) {
					if (event != null && event.getMessage() != null) {
						String msg = event.getMessage().getFormattedMessage();
						if (msg != null && msg.contains("standing on air - force-sending blocks below")) {
							return Result.DENY;
						}
					}
					return Result.NEUTRAL;
				}
			});
		} catch (Throwable ignored) {
		}
	}

	public WarehouseShop warehouseShop() {
		return warehouseShop;
	}

	public ServerWarehouse warehouse() {
		return warehouse;
	}

	public WorldSpawnProtection spawnProtection() {
		return spawnProtection;
	}

	public studio.timeandtime.claimmap.world.EndArenaManager endArena() {
		return endArena;
	}

	public ServerSettings serverSettings() {
		return serverSettings;
	}

	private volatile MinecraftServer server;
	private ClaimMapConfig config;
	private ServerSettings serverSettings;
	private RegionManager regions;
	private Protection protection;
	private WorldSpawnProtection spawnProtection;
	private studio.timeandtime.claimmap.world.EndArenaManager endArena;
	private ZoneAnnouncer zoneAnnouncer;
	private LinkManager links;
	private AccountManager accounts;
	private EconomyManager economy;
	private PriceService prices;
	private MailboxManager mailbox;
	private ShopManager shop;
	private AuctionManager auctions;
	private OrderManager orders;
	private PlayerMarket playerMarket;
	private ConsignmentManager consignments;
	private PlayerItemStore playerItems;
	private AuditLog audit;
	private AdminService admin;
	private SalesTracker salesTracker;
	private DiscordBridge discordBridge;
	private PurchaseTracker purchasesTracker;
	private PriceHistoryStore priceHistory;
	private ServerWarehouse warehouse;
	private WarehouseShop warehouseShop;
	private MarketNoticeStore noticeStore;
	private MarketNotifier marketNotifier;
	private MarketNoticeDelivery noticeDelivery;
	private TeleportManager teleports;
	private HomeManager homeManager;
	private studio.timeandtime.claimmap.world.WorldManager worldManager;
	private LandPriceService landPrices;
	private GroundItemCleaner groundItemCleaner;
	private TabListManager tabListManager;
	private HeldItemPriceTicker heldPriceTicker;
	private PlayerActivityTracker statusActivity;
	private StatusHistoryStore statusHistory;
	private StatusCollector statusCollector;
	private StatusHttpServer statusHttpServer;
	private ModrinthUpdater modrinthUpdater;
	private ModUpdateService modUpdateService;
	private AutoRestartScheduler autoRestart;
	private AuthGate authGate;
	private ScheduledExecutorService backupExecutor;
	private ScheduledExecutorService priceExecutor;

	@Override
	public void onInitialize() {
		INSTANCE = this;
		seedDefaultServerIconIfMissing();

		config = new ClaimMapConfig();
		config.load();
		serverSettings = new ServerSettings();
		worldManager = new studio.timeandtime.claimmap.world.WorldManager(config);
		regions = new RegionManager(config);
		regions.load();
		links = new LinkManager(config);
		links.load();
		accounts = new AccountManager(config);
		accounts.load();
		economy = new EconomyManager(config.dataDir(), config, System::currentTimeMillis);
		economy.load();
		authGate = new AuthGate(config, accounts, links, economy);
		seedDefaultPricesIfMissing(config.dataDir());
		prices = new PriceService(config.dataDir(), config, System::currentTimeMillis);
		prices.loadCache();
		priceHistory = new PriceHistoryStore(config.dataDir().resolve("market"), config.statusMarketHistoryDays);
		prices.attachHistoryStore(priceHistory);
		warehouse = new ServerWarehouse(config.dataDir().resolve("market"), config, System::currentTimeMillis);
		WarehouseLegacyMigration.run(config.dataDir().resolve("market"), warehouse);
		mailbox = new MailboxManager(config.mailboxFile(), System::currentTimeMillis, config.mailboxMaxEntries);
		mailbox.load();
		auctions = new AuctionManager(config.dataDir(), config, economy, mailbox, System::currentTimeMillis);
		auctions.load();
		auctions.validateEscrow();
		orders = new OrderManager(config.dataDir(), config, economy, mailbox, System::currentTimeMillis);
		orders.load();
		consignments = new ConsignmentManager(config.dataDir(), System::currentTimeMillis);
		consignments.load();
		auctions.attachConsignments(consignments);
		auctions.attachRegions(regions);
		playerItems = new PlayerItemStore(config.playerItemsDir());
		playerMarket = new PlayerMarket(config.dataDir(), config, economy, mailbox, System::currentTimeMillis);
		playerMarket.load();
		salesTracker = new SalesTracker(config.dataDir(), System::currentTimeMillis, config.statusSalesMaxScan);
		discordBridge = new DiscordBridge(config, accounts, economy, salesTracker);
		discordBridge.register();
		orders.attachBoard(new OrderBoardDiscord(config, orders));
		purchasesTracker = new PurchaseTracker(config.dataDir(), System::currentTimeMillis);
		shop = new ShopManager(config, economy, mailbox, prices, System::currentTimeMillis);
		shop.attachAuctions(auctions);
		shop.attachSalesTracker(salesTracker);
		shop.attachPurchases(purchasesTracker);
		shop.attachWarehouse(warehouse);
		shop.attachAccounts(accounts);
		audit = new AuditLog(config.dataDir(), System::currentTimeMillis);
		warehouseShop = new WarehouseShop(warehouse, prices, economy, mailbox, config,
				config.dataDir().resolve("market"), System::currentTimeMillis);
		warehouseShop.attachPurchases(purchasesTracker);
		warehouseShop.attachHistoryStore(priceHistory);
		noticeStore = new MarketNoticeStore(config.dataDir().resolve("market"), config, System::currentTimeMillis);
		noticeStore.load();
		marketNotifier = new MarketNotifier(noticeStore, config, System::currentTimeMillis);
		noticeDelivery = new MarketNoticeDelivery(noticeStore, config);
		auctions.attachNotifier(marketNotifier);
		playerMarket.attachNotifier(marketNotifier);
		orders.attachNotifier(marketNotifier);
		auctions.attachPurchases(purchasesTracker);
		playerMarket.attachPurchases(purchasesTracker);
		admin = new AdminService(config, economy, accounts, links, prices, auctions, mailbox, shop, audit,
				consignments,
				uuid -> {
					MinecraftServer s = server;
					return s != null && s.getPlayerList().getPlayer(uuid) != null;
				});
		admin.attachSalesTracker(salesTracker);
		endArena = new studio.timeandtime.claimmap.world.EndArenaManager(config.dataDir());
		endArena.load();
		protection = new Protection(regions, endArena);
		zoneAnnouncer = new ZoneAnnouncer(config, regions);
		tabListManager = new TabListManager();
		landPrices = new LandPriceService(config.dataDir().resolve("land-price.json"), regions.ownerMap().size());
		heldPriceTicker = new HeldItemPriceTicker(config, prices, shop, warehouseShop);
		staticConfig = config;
		installStandingOnAirLogFilter();
		staticAntiXray = new studio.timeandtime.claimmap.antixray.AntiXrayEngine(config);
		staticEvents = new studio.timeandtime.claimmap.status.EventJournal(
				config.dataDir().resolve("events"), 30);
		staticPlaytime = new studio.timeandtime.claimmap.status.PlaytimeStore(
				config.dataDir().resolve("playtime.json"));
		staticImages = new studio.timeandtime.claimmap.image.ImageStore(
				config.dataDir().resolve("images"));
		staticAntiCheat = new studio.timeandtime.claimmap.anticheat.AntiCheatManager(
				config, config.dataDir().resolve("anticheat"));
		staticAntiCheat.attachDiscord(discordBridge);
		staticLastDeaths = new LastDeathStore(new java.io.File("config/timesmp/lastdeath.json"));
		staticCombatTag = new CombatTagManager(config);
		net.fabricmc.fabric.api.message.v1.ServerMessageEvents.CHAT_MESSAGE.register((msg, sender, params) -> {
			if (staticEvents != null && sender != null && msg != null) {
				staticEvents.logPlayer(sender, "CHAT", msg.signedContent());
			}
		});
		net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.register((entity, src) -> {
			if (entity instanceof net.minecraft.server.level.ServerPlayer sp) {
				if (staticEvents != null) {
					staticEvents.logPlayer(sp, "DEATH", src.getLocalizedDeathMessage(sp).getString());
				}
				if (staticLastDeaths != null) {
					String dim = sp.level().dimension().identifier().toString();
					staticLastDeaths.record(sp.getUUID(), dim, HomeManager.dimensionLabel(dim),
							sp.getX(), sp.getY(), sp.getZ(), System.currentTimeMillis());
				}
				if (staticCombatTag != null) staticCombatTag.clear(sp.getUUID());
			}
		});
		net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DAMAGE.register(
				(entity, source, baseDamage, damage, blocked) -> {
					if (staticCombatTag == null || !(entity instanceof net.minecraft.server.level.ServerPlayer victim)) {
						return;
					}
					if (damage <= 0.0F || victim.isCreative() || victim.isSpectator()) return;
					net.minecraft.world.entity.Entity attacker = source == null ? null : source.getEntity();
					java.util.UUID attackerId = attacker instanceof net.minecraft.server.level.ServerPlayer ap
							? ap.getUUID() : null;
					staticCombatTag.mark(victim.getUUID(), attackerId);
				});
		net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.register((oldP, newP, alive) -> {
			if (staticEvents != null && newP != null) {
				staticEvents.logPlayer(newP, "RESPAWN", alive ? "portal" : "death");
			}
		});
		net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.AFTER.register((lvl, p, pos, state, be) -> {
			if (staticEvents != null && p instanceof net.minecraft.server.level.ServerPlayer sp && state != null) {
				staticEvents.log("player", "BLOCK_BREAK", sp.getScoreboardName(), sp.getUUID().toString(),
						lvl.dimension().toString(), pos.getX(), pos.getY(), pos.getZ(),
						state.getBlock().getDescriptionId());
			}
		});
		net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((p, lvl, hand, hit) -> {
			if (staticEvents != null && hand == net.minecraft.world.InteractionHand.MAIN_HAND
					&& p instanceof net.minecraft.server.level.ServerPlayer sp && hit != null) {
				var pos = hit.getBlockPos();
				var state = lvl.getBlockState(pos);
				var held = sp.getItemInHand(hand);
				String detail = state.getBlock().getDescriptionId()
						+ (held.isEmpty() ? "" : " item=" + ItemCodecs.idOf(held));
				staticEvents.log("player", "BLOCK_USE", sp.getScoreboardName(), sp.getUUID().toString(),
						lvl.dimension().toString(), pos.getX(), pos.getY(), pos.getZ(), detail);
			}
			return net.minecraft.world.InteractionResult.PASS;
		});
		net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register(
				(dispatcher, registryAccess, environment) -> {
					studio.timeandtime.claimmap.anticheat.AntiCheatCommands.register(dispatcher, config, staticAntiCheat);
					studio.timeandtime.claimmap.image.ImageCommands.register(dispatcher, staticImages, economy, config, mailbox);
					registerLastDeathCommand(dispatcher);
				});
		net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register(
				(handler, sender, srv) -> {
					if (handler.player != null) {
						var sb = srv.getScoreboard();
						var team = sb.getPlayerTeam("timesmp_noname");
						if (team == null) {
							team = sb.addPlayerTeam("timesmp_noname");
							team.setNameTagVisibility(net.minecraft.world.scores.Team.Visibility.NEVER);
						}
						sb.addPlayerToTeam(handler.player.getScoreboardName(), team);
						if (staticAntiCheat != null) staticAntiCheat.grantGrace(handler.player.getUUID(), 4_000L);
						if (staticEvents != null) staticEvents.logPlayer(handler.player, "JOIN", "ip=" + handler.player.getIpAddress());
					}
				});
		net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
				(handler, srv) -> {
					if (handler.player != null) {
						if (staticAntiCheat != null) staticAntiCheat.onPlayerQuit(handler.player.getUUID());
						if (staticEvents != null) staticEvents.logPlayer(handler.player, "QUIT", "disconnected");
						if (staticCombatTag != null) staticCombatTag.killIfTagged(handler.player, "ออกจากเกม");
					}
				});

		net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(srv -> {
			studio.timeandtime.claimmap.world.PregenManager.instance().tick(srv);
			if (teleports != null) teleports.tick(srv);
			if (zoneAnnouncer != null) zoneAnnouncer.tick(srv);
			if (tabListManager != null) tabListManager.tick(srv);
			if (worldManager != null) worldManager.tick();
			if (groundItemCleaner != null) groundItemCleaner.tick(srv);
			if (heldPriceTicker != null) heldPriceTicker.tick(srv);
			if (orders != null) orders.closeExpired(System.currentTimeMillis());
			if (staticAntiCheat != null) staticAntiCheat.tick(srv);
			if (staticCombatTag != null) staticCombatTag.tick(srv);
			if (staticPlaytime != null) staticPlaytime.tick(srv);
			dynamicDistance.tick(srv);
			clumpOptimizer.tick(srv);
			// Keep the per-player item JSON warm when items are used or picked up.
			// Every 5 seconds, only carried stacks are re-read; container rows stay
			// until the next full item scan.
			if (srv.getTickCount() % 100 == 0) {
				for (net.minecraft.server.level.ServerPlayer p : srv.getPlayerList().getPlayers()) {
					try {
						playerItems.mergeCarried(p.getUUID(), p.getGameProfile().name(),
								ItemSources.listCarried(p));
					} catch (RuntimeException e) {
						LOGGER.warn("[timesmp] Could not refresh item cache for {}: {}",
								p.getGameProfile().name(), e.getMessage());
					}
				}
			}
		});

		backupExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "claimmap-backup");
			t.setDaemon(true);
			return t;
		});
		economy.startBackups(backupExecutor, BACKUP_INTERVAL_MS);
		priceExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "claimmap-prices");
			t.setDaemon(true);
			return t;
		});
		prices.start(priceExecutor);
		priceExecutor.scheduleWithFixedDelay(() -> {
			try {
				warehouseShop.applyAllDecay();
			} catch (Throwable t) {
				LOGGER.warn("[timesmp] Warehouse shop decay tick failed: {}", t.toString());
			}
		}, 30, 30, java.util.concurrent.TimeUnit.SECONDS);

		teleports = new TeleportManager();
		homeManager = new HomeManager(config.dataDir().resolve("homes.json"));
		homeManager.load();
		worldManager.attachTeleports(teleports);

		new ClaimCommands(regions, links, accounts, config, economy, authGate, shop, mailbox, auctions, prices,
				admin, teleports, homeManager, worldManager, playerMarket, salesTracker, orders).register();
		new AuctionTicker(auctions, playerMarket, noticeDelivery).register();
		noticeDelivery.register();
		protection.register();
		new PortalGate(worldManager).register();
		spawnProtection = new WorldSpawnProtection(config.dataDir());
		spawnProtection.register();
		groundItemCleaner = new GroundItemCleaner(config);
		authGate.registerHooks();

		statusActivity = new PlayerActivityTracker(config);
		statusActivity.register();
		statusHistory = new StatusHistoryStore(config.dataDir().resolve("status"),
				config.statusHistoryDays, config.statusHistorySeconds);
		statusCollector = new StatusCollector(config, regions, statusActivity, statusHistory);
		statusCollector.register();
		modrinthUpdater = new ModrinthUpdater(
				net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("mods"),
				config.dataDir().resolve("status"), config,
				config.statusModrinthGameVersion, config.statusModrinthLoader);
		modUpdateService = new ModUpdateService(config,
				net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("mods"));
		autoRestart = new AutoRestartScheduler(config, () -> this.server);
		statusHttpServer = new StatusHttpServer(config, statusCollector, statusHistory,
				new MarketWebApi(config, salesTracker, priceHistory, warehouse, warehouseShop, noticeStore, purchasesTracker), audit,
				new IncomeReport(config.dataDir(), config, System::currentTimeMillis, economy::systemNet),
				modrinthUpdater, modUpdateService,
				new studio.timeandtime.claimmap.status.PlayerLedgerReport(
						config.dataDir(), config, System::currentTimeMillis,
						u -> accounts.nameOf(u).orElse(null)),
				new studio.timeandtime.claimmap.status.OrdersReport(orders, config, System::currentTimeMillis));

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			this.server = server;
			seedDefaultServerIconIfMissing();
			try {
				server.getGameRules().set(net.minecraft.world.level.gamerules.GameRules.LOCATOR_BAR, false, server);
			} catch (Throwable t) {
				LOGGER.debug("[timesmp] Could not disable LOCATOR_BAR: {}", t.getMessage());
			}
			worldManager.start(server);
			// Load shutdown-only classes now: if the jar is replaced while the server runs (hot
			// update), loading them lazily at shutdown fails with "Failed to load class file".
			try {
				Class.forName("studio.timeandtime.claimmap.world.WorldBackupManager");
			} catch (Throwable t) {
				LOGGER.debug("[timesmp] Could not preload WorldBackupManager: {}", t.toString());
			}
			ItemRegistryAdapter.init(server);
			if (staticAntiXray != null) staticAntiXray.initPalette();
			if (staticAntiCheat != null) staticAntiCheat.store().pruneOld();
			if (staticEvents != null) {
				staticEvents.pruneOld();
				staticEvents.log("system", "SERVER_START", null, null, null, null, null, null, "started");
			}
			auctions.closeExpired(System.currentTimeMillis());
			if (statusCollector != null) statusCollector.attach(server);
			if (statusHttpServer != null) statusHttpServer.start();
			if (autoRestart != null) autoRestart.start();
			if (discordBridge != null) discordBridge.start();
			LOGGER.info("[timesmp] Started (in-game GUI only; see config/timesmp/timesmp.properties)");
		});

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			if (staticEvents != null) {
				staticEvents.log("system", "SERVER_STOP", null, null, null, null, null, null, "stopping");
				staticEvents.shutdown();
			}
			if (staticPlaytime != null) staticPlaytime.save();
			if (autoRestart != null) autoRestart.shutdown();
			if (discordBridge != null) discordBridge.stop();
			if (statusHttpServer != null) statusHttpServer.stop();
			if (modrinthUpdater != null) modrinthUpdater.shutdown();
			if (statusCollector != null) statusCollector.shutdown();
			if (endArena != null) {
				net.minecraft.server.level.ServerLevel endLevel = server.getLevel(net.minecraft.world.level.Level.END);
				endArena.cleanupPlacedBlocks(endLevel);
			}
			if (homeManager != null) homeManager.save();
			if (worldManager != null) worldManager.shutdown();
			regions.save();
			economy.backupNow();
			prices.stop();
			if (backupExecutor != null) backupExecutor.shutdownNow();
			if (priceExecutor != null) priceExecutor.shutdownNow();

			// Automated world backup before complete shutdown
			try {
				studio.timeandtime.claimmap.world.WorldBackupManager.performBackup(server, serverSettings);
			} catch (Exception e) {
				LOGGER.error("[timesmp] Error during world backup on shutdown", e);
			}

			this.server = null;
		});
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			if (worldManager != null) worldManager.closeStorage();
		});
	}

	private static void seedDefaultPricesIfMissing(java.nio.file.Path dir) {
		java.nio.file.Path pricesJson = dir.resolve("prices.json");
		java.nio.file.Path cacheJson = dir.resolve("prices-cache.json");
		if (java.nio.file.Files.exists(pricesJson)) return;
		try (var in = ClaimMap.class.getResourceAsStream("/default-prices.json")) {
			if (in != null) {
				java.nio.file.Files.createDirectories(dir);
				byte[] bytes = in.readAllBytes();
				java.nio.file.Files.write(pricesJson, bytes);
				java.nio.file.Files.write(cacheJson, bytes);
				LOGGER.info("[timesmp] Seeded initial prices.json and prices-cache.json from default-prices.json");
			}
		} catch (Exception e) {
			LOGGER.warn("[timesmp] Could not seed default-prices.json: {}", e.getMessage());
		}
	}

	private static void seedDefaultServerIconIfMissing() {
		try {
			java.nio.file.Path iconFile = net.fabricmc.loader.api.FabricLoader.getInstance()
					.getGameDir().resolve("server-icon.png");
			if (java.nio.file.Files.exists(iconFile)) return;
			try (var in = ClaimMap.class.getResourceAsStream("/server-icon.png")) {
				if (in != null) {
					java.nio.file.Files.copy(in, iconFile);
					LOGGER.info("[timesmp] Seeded default server-icon.png for server list");
				} else {
					LOGGER.warn("[timesmp] Could not find /server-icon.png in mod resources");
				}
			}
		} catch (Exception e) {
			LOGGER.warn("[timesmp] Could not seed default server-icon.png: {}", e.getMessage());
		}
	}
}
