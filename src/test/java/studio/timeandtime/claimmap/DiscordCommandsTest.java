package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiscordCommandsTest {

	@Test
	void scoreboardPageAcceptsChoicesAndAliases() {
		assertEquals(ScoreboardGui.PAGE_DEATHS, DiscordCommands.scoreboardPage("deaths"));
		assertEquals(ScoreboardGui.PAGE_MONEY, DiscordCommands.scoreboardPage("money"));
		assertEquals(ScoreboardGui.PAGE_MONEY, DiscordCommands.scoreboardPage("bal"));
		assertEquals(ScoreboardGui.PAGE_WALKED, DiscordCommands.scoreboardPage("walked"));
		assertEquals(ScoreboardGui.PAGE_WALKED, DiscordCommands.scoreboardPage("distance"));
		assertEquals(ScoreboardGui.PAGE_SALES, DiscordCommands.scoreboardPage("sales"));
		assertEquals(ScoreboardGui.PAGE_SALES, DiscordCommands.scoreboardPage("sold"));
		assertEquals(ScoreboardGui.PAGE_DEATHS, DiscordCommands.scoreboardPage("unknown"));
	}

	@Test
	void guildCommandsContainTheFourPagesAndSkinSubcommands() {
		String json = DiscordCommands.guildCommands().toString();
		assertTrue(json.contains("\"name\":\"sb\""));
		assertTrue(json.contains("\"deaths\""));
		assertTrue(json.contains("\"money\""));
		assertTrue(json.contains("\"walked\""));
		assertTrue(json.contains("\"sales\""));
		assertTrue(json.contains("\"time\""));
		assertTrue(json.contains("\"skin\""));
		assertTrue(json.contains("\"whoami\""));
		assertTrue(json.contains("\"name\":\"m\""));
		assertTrue(json.contains("\"name\":\"pay\""));
		assertTrue(json.contains("\"player\""));
		assertTrue(json.contains("\"amount\""));
		assertTrue(json.contains("\"name\":\"help\""));
	}

	@Test
	void parsesLinksAndRejectsDuplicates(@TempDir Path tmp) {
		ClaimMapConfig config = new ClaimMapConfig(tmp.resolve("timesmp.properties"));
		config.discordPlayerLinks = "123456789012345678=Alice, 987654321098765432=Bob,"
				+ " 123456789012345678=Other, 555555555555555555=alice, bad-entry";
		Map<String, String> byId = config.discordLinksById();
		assertEquals(2, byId.size());
		assertEquals("Alice", byId.get("123456789012345678"));
		assertEquals("Bob", byId.get("987654321098765432"));
		assertEquals("123456789012345678", config.discordLinksByName().get("alice"));
		assertNull(byId.get("bad-entry"));
	}

	@Test
	void helpDetailCoversNewCommands(@TempDir Path tmp) {
		ClaimMapConfig config = new ClaimMapConfig(tmp.resolve("timesmp.properties"));
		assertTrue(HelpGui.hasCommand("sb"));
		assertTrue(HelpGui.hasCommand("pay"));
		assertTrue(HelpGui.describe("pay", config).syntax().contains("/pay <ชื่อผู้เล่น> <จำนวน>"));
		assertFalse(HelpGui.hasCommand("walked"));
		assertFalse(HelpGui.hasCommand("m"));
		assertFalse(HelpGui.hasCommand("bal"));
		assertTrue(HelpGui.describe("/sb", config).syntax().contains("/sb walked"));
		assertTrue(HelpGui.describe("sethome", config).cost().contains("ฟรี"));
		assertTrue(HelpGui.describe("nope", config) == null);
	}

	@Test
	void skinGuardRejectsNonHttpsAndPrivateHosts() {
		SkinUrlGuard guard = new SkinUrlGuard(23_552, "");
		assertFalse(guard.download("http://example.com/skin.png").ok());
		assertFalse(guard.download("https://127.0.0.1/skin.png").ok());
		assertFalse(guard.download("https://localhost/skin.png").ok());
		assertFalse(guard.download("not a url").ok());
	}
}
