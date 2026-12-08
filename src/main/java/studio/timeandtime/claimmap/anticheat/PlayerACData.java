package studio.timeandtime.claimmap.anticheat;

import net.minecraft.core.BlockPos;

/** Per-player runtime state for anti-cheat checks and VL decay. */
public final class PlayerACData {
	public int vl;
	public long lastViolationMs;
	public long lastDecayMs;
	public long lastAlertMs;

	// Movement state
	public String lastDimension;
	public String safeDimension;
	public boolean hasLastPos;
	public double lastX;
	public double lastY;
	public double lastZ;
	public double safeX;
	public double safeY;
	public double safeZ;
	public boolean hasSafePos;
	public int airTicks;
	public long graceUntilMs;

	// Timer check (rolling 2s window)
	public long moveWindowStartMs;
	public int movePacketsInWindow;
	public boolean timerFlaggedThisWindow;
	public int speedStreak;
	public int hoverStreak;

	// Combat state
	public long clickWindowStartMs;
	public int clicksInWindow;
	public long lastAttackTick;
	public int lastTargetEntityId = -1;

	// World / mining state
	public long breakStartMs;
	public BlockPos breakStartPos;
	public long lastBreakTick;
	public int breaksThisTick;
	public long miningWindowStartMs;
	public int rareOresMined;
	public int stoneMined;
	public long lastMiningAlertMs;

	public void grantGrace(long nowMs, long durationMs) {
		long until = nowMs + durationMs;
		if (until > graceUntilMs) graceUntilMs = until;
		airTicks = 0;
	}

	public boolean inGrace(long nowMs) {
		return nowMs < graceUntilMs;
	}
}
