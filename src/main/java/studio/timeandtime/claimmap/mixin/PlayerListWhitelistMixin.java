package studio.timeandtime.claimmap.mixin;

import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import net.minecraft.server.players.UserWhiteList;
import net.minecraft.server.players.UserWhiteListEntry;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.io.File;
import java.util.Scanner;

@Mixin(PlayerList.class)
public abstract class PlayerListWhitelistMixin {

	@Shadow
	@Final
	private UserWhiteList whitelist;

	@Inject(method = "isWhiteListed", at = @At("HEAD"), cancellable = true)
	private void claimmap$checkTWhiteList(NameAndId nameAndId, CallbackInfoReturnable<Boolean> cir) {
		if (nameAndId == null || nameAndId.name() == null) return;

		String incomingName = nameAndId.name();

		// Names are case-sensitive: Steve != steve. An exact match in the server
		// whitelist or in config/timesmp/twhite.txt is allowed; anything else is
		// denied (we fully override vanilla's case-insensitive lookup).
		for (UserWhiteListEntry entry : this.whitelist.getEntries()) {
			NameAndId user = entry.getUser();
			if (user != null && user.name() != null) {
				if (user.name().equals(incomingName)) {
					cir.setReturnValue(true);
					return;
				}
			}
		}

		// Also check config/timesmp/twhite.txt directly (exact casing only)
		File file = new File("config/timesmp/twhite.txt");
		if (file.exists()) {
			try (Scanner scanner = new Scanner(file)) {
				while (scanner.hasNextLine()) {
					String line = scanner.nextLine().trim();
					if (!line.isEmpty() && line.equals(incomingName)) {
						cir.setReturnValue(true);
						return;
					}
				}
			} catch (Exception ignored) {}
		}

		// No exact match: deny (case-sensitive enforcement).
		cir.setReturnValue(false);
	}
}
