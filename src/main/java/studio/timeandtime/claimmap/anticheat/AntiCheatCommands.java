package studio.timeandtime.claimmap.anticheat;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import studio.timeandtime.claimmap.ClaimMapConfig;

/** OP-only {@code /ac} commands for Anti-Cheat & Anti-Xray management. */
public final class AntiCheatCommands {
	private AntiCheatCommands() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher,
			ClaimMapConfig config, AntiCheatManager ac) {
		dispatcher.register(Commands.literal("ac")
				.requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_OWNER))
				.then(Commands.literal("status").executes(ctx -> {
					ctx.getSource().sendSuccess(() -> Component.literal(
							"§6[Anti-Cheat] §fmode=§e" + config.antiCheatMode
									+ " §fkickVL=§e" + config.antiCheatKickVl
									+ " §7| §6[Anti-Xray] §fenabled=§e" + config.antiXrayEnabled
									+ " §fmode=§e" + config.antiXrayMode
									+ " §fmaxY=§e" + config.antiXrayMaxY), false);
					return 1;
				}))
				.then(Commands.literal("mode")
						.then(Commands.argument("mode", StringArgumentType.word())
								.executes(ctx -> {
									String m = StringArgumentType.getString(ctx, "mode").toLowerCase();
									if (!m.equals("enforce") && !m.equals("monitor") && !m.equals("off")) {
										ctx.getSource().sendFailure(Component.literal("§cใช้ได้เฉพาะ enforce | monitor | off"));
										return 0;
									}
									config.antiCheatMode = m;
									config.save();
									ctx.getSource().sendSuccess(() -> Component.literal("§a[Anti-Cheat] เปลี่ยนโหมดเป็น §e" + m), true);
									return 1;
								})))
				.then(Commands.literal("xray")
						.then(Commands.argument("mode", IntegerArgumentType.integer(0, 2))
								.executes(ctx -> {
									int m = IntegerArgumentType.getInteger(ctx, "mode");
									config.antiXrayMode = m;
									config.antiXrayEnabled = m > 0;
									config.save();
									ctx.getSource().sendSuccess(() -> Component.literal("§a[Anti-Xray] เปลี่ยนโหมดเป็น §e" + m), true);
									return 1;
								})))
				.then(Commands.literal("vl")
						.then(Commands.argument("player", EntityArgument.player())
								.executes(ctx -> {
									ServerPlayer p = EntityArgument.getPlayer(ctx, "player");
									int vl = ac.vlOf(p.getUUID());
									ctx.getSource().sendSuccess(() -> Component.literal(
											"§6[Anti-Cheat] §f" + p.getScoreboardName() + " §7VL = §e" + vl), false);
									return 1;
								})))
				.then(Commands.literal("clear")
						.then(Commands.argument("player", EntityArgument.player())
								.executes(ctx -> {
									ServerPlayer p = EntityArgument.getPlayer(ctx, "player");
									ac.clearVl(p.getUUID());
									ctx.getSource().sendSuccess(() -> Component.literal(
											"§a[Anti-Cheat] ล้าง VL ของ §f" + p.getScoreboardName() + " §aแล้ว"), true);
									return 1;
								}))));
	}
}
