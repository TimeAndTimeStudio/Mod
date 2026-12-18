package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClaimMapConfigTest {

	@Test
	void loadCreatesTheNewKeysForExistingConfigs(@TempDir Path tmp) throws Exception {
		Path file = tmp.resolve("claimmap.properties");
		Files.writeString(file, "homeFreeCount=9\ncurrencyName=baht\n", StandardCharsets.UTF_8);

		ClaimMapConfig c = new ClaimMapConfig(file);
		c.load();

		// Values already in the owner's file are never overwritten.
		assertEquals(9, c.homeFreeCount);
		assertEquals("baht", c.currencyName);
		String saved = Files.readString(file, StandardCharsets.UTF_8);
		assertFalse(saved.contains("players="), saved);
		assertFalse(saved.contains("admins="), saved);
		assertTrue(saved.contains("homeFreeCount=9"), saved);
		assertTrue(saved.contains("notifySoundsEnabled="), saved);
		assertTrue(saved.contains("teleportCountdownSound="), saved);
		// Web server settings are not written any more.
		assertFalse(saved.contains("bindAddress="), saved);
		assertFalse(saved.contains("token="), saved);
		assertFalse(saved.contains("port="), saved);
	}

	@Test
	void firstStartWritesDefaults(@TempDir Path tmp) throws Exception {
		Path file = tmp.resolve("sub/claimmap.properties");
		ClaimMapConfig c = new ClaimMapConfig(file);
		c.load();

		assertEquals(5, c.homeFreeCount);
		assertTrue(Files.exists(file));
		String saved = Files.readString(file, StandardCharsets.UTF_8);
		assertTrue(saved.contains("homeFreeCount=5"), saved);
		// The removed claim system must not write its keys back.
		assertFalse(saved.contains("maxCellsPerPlayer="), saved);
		assertFalse(saved.contains("cellSize="), saved);
		assertFalse(saved.contains("players="), saved);
		assertFalse(saved.contains("admins="), saved);
	}

	@Test
	void removedAntiCheatAndAntiXrayKeysAreDroppedFromAnOwnersFile(@TempDir Path tmp) throws Exception {
		Path file = tmp.resolve("timesmp.properties");
		// A file written before both systems were removed still carries every
		// key they used. Loading must not choke on them and saving must drop
		// them, so the owner is left with a config that matches the code.
		Files.writeString(file, """
				antiFreecamEnabled=true
				antiCheatEnabled=true
				antiCheatKickVl=20
				antiCheatSignProbeKeys=key.freecam.toggle
				antiXrayEnabled=true
				antiXrayMode=1
				antiXrayFillTunnelsBudget=4096
				combatTagSeconds=45
				""", StandardCharsets.UTF_8);

		ClaimMapConfig c = new ClaimMapConfig(file);
		c.load();

		// A surviving setting still loads normally next to them.
		assertEquals(45, c.combatTagSeconds);

		String saved = Files.readString(file, StandardCharsets.UTF_8);
		assertFalse(saved.contains("antiCheat"), saved);
		assertFalse(saved.contains("antiXray"), saved);
		assertFalse(saved.contains("antiFreecam"), saved);
		assertTrue(saved.contains("combatTagSeconds=45"), saved);
	}

	@Test
	void writeRateSettingDefaultsAndRoundTrips(@TempDir Path tmp) throws Exception {
		Path file = tmp.resolve("timesmp.properties");
		ClaimMapConfig c = new ClaimMapConfig(file);
		c.load();
		assertEquals(3, c.statusWebWriteRatePerSec);

		c.statusWebWriteRatePerSec = 5;
		c.save();

		ClaimMapConfig reloaded = new ClaimMapConfig(file);
		reloaded.load();
		assertEquals(5, reloaded.statusWebWriteRatePerSec);
	}

	@Test
	void enchantBonusDefaultsAndRoundTrips(@TempDir Path tmp) throws Exception {
		Path file = tmp.resolve("timesmp.properties");
		ClaimMapConfig c = new ClaimMapConfig(file);
		c.load();
		assertTrue(c.enchantSellBonusEnabled);
		assertEquals(10, c.enchantSellBonusPercentPerLevel);
		assertEquals(200, c.enchantSellBonusMaxPercent);

		c.enchantSellBonusEnabled = false;
		c.enchantSellBonusPercentPerLevel = 25;
		c.enchantSellBonusMaxPercent = 500;
		c.save();

		ClaimMapConfig reloaded = new ClaimMapConfig(file);
		reloaded.load();
		assertFalse(reloaded.enchantSellBonusEnabled);
		assertEquals(25, reloaded.enchantSellBonusPercentPerLevel);
		assertEquals(500, reloaded.enchantSellBonusMaxPercent);
	}

	@Test
	void retiredItemClearKeysAreDroppedFromAnOwnersFile(@TempDir Path tmp) throws Exception {
		Path file = tmp.resolve("timesmp.properties");
		// The custom sweeps are gone (vanilla despawn is the only item lifetime
		// now), so a file written while they existed must not keep carrying keys
		// that no longer do anything.
		Files.writeString(file, """
				itemClearEnabled=true
				itemClearSeconds=1800
				itemClearWarnings=60,30,10,5
				itemClearMessage=bye
				itemVanishOnReturn=true
				itemClearOnShutdown=true
				combatTagSeconds=30
				""", StandardCharsets.UTF_8);

		ClaimMapConfig c = new ClaimMapConfig(file);
		c.load();

		assertEquals(30, c.combatTagSeconds);
		String saved = Files.readString(file, StandardCharsets.UTF_8);
		assertFalse(saved.contains("itemClear"), saved);
		assertFalse(saved.contains("itemVanish"), saved);
		assertTrue(saved.contains("combatTagSeconds=30"), saved);
	}

	@Test
	void discordKeysAreRetiredAndDroppedFromTheFile(@TempDir Path tmp) throws Exception {
		Path file = tmp.resolve("timesmp.properties");
		Files.writeString(file, """
				discordEnabled=true
				discordBotToken=secret-token
				discordGuildId=111111111111111111
				discordPlayerLinks=111111111111111111=Alice
				combatTagSeconds=45
				""", StandardCharsets.UTF_8);
		ClaimMapConfig c = new ClaimMapConfig(file);
		c.load();

		// The keys are gone from memory: no public field reads them any more.
		assertFalse(java.util.Arrays.stream(c.getClass().getFields())
				.anyMatch(f -> f.getName().startsWith("discord")));

		// ... and from the file on the next save.
		c.save();
		String saved = Files.readString(file, StandardCharsets.UTF_8);
		assertFalse(saved.contains("discord"), saved);
		assertFalse(saved.contains("Alice"), saved);
		assertTrue(saved.contains("combatTagSeconds=45"), saved);
	}
}
