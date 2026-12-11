package studio.timeandtime.claimmap.status;

import studio.timeandtime.claimmap.ClaimMapConfig;

/**
 * Rough wall-power estimate. This host has no readable wall meter (RAPL
 * {@code energy_uj} is root-only and there is no PSU sensor), so we model the
 * CPU from its measured utilisation and add a fixed platform overhead.
 *
 * <pre>
 * load  = systemCpuPercent / 100
 * cpuW  = idle + (tdp - idle) * load
 * wallW = (cpuW + platformW) / psuEfficiency
 * </pre>
 */
public final class PowerModel {
	private final boolean enabled;
	private final double cpuTdpW;
	private final double cpuIdleW;
	private final double platformW;
	private final double psuEfficiency;
	private final double pricePerKwh;
	private final String currency;

	public PowerModel(ClaimMapConfig config) {
		this.enabled = config.statusPowerEnabled;
		this.cpuTdpW = Math.max(1.0, config.statusPowerCpuTdpW);
		this.cpuIdleW = Math.max(0.0, Math.min(config.statusPowerCpuIdleW, cpuTdpW));
		this.platformW = Math.max(0.0, config.statusPowerPlatformW);
		this.psuEfficiency = Math.max(0.3, Math.min(1.0, config.statusPowerPsuEfficiency));
		this.pricePerKwh = Math.max(0.0, config.statusPowerPricePerKwh);
		this.currency = config.statusPowerCurrency == null || config.statusPowerCurrency.isBlank()
				? "THB" : config.statusPowerCurrency.trim();
	}

	public StatusSnapshot.PowerInfo estimate(double systemCpuPercent, double tps, double mspt) {
		if (!enabled) {
			return new StatusSnapshot.PowerInfo(0, 0, 0, psuEfficiency, "Disabled", pricePerKwh, currency);
		}
		double load = Math.max(0.0, Math.min(1.0, systemCpuPercent / 100.0));
		double cpuW = cpuIdleW + (cpuTdpW - cpuIdleW) * load;
		double wallW = (cpuW + platformW) / psuEfficiency;
		return new StatusSnapshot.PowerInfo(
				round2(wallW), round2(cpuW), round2(platformW), round2(psuEfficiency),
				classify(load, tps, mspt), round2(pricePerKwh), currency);
	}

	/**
	 * The wall-power formula, shared so the out-of-process sampler can mirror it
	 * exactly:
	 * <pre>wallW = (idle + (tdp - idle) * cpuPercent/100 + platformW) / psuEfficiency</pre>
	 */
	public static double wallWatts(double systemCpuPercent, double cpuTdpW, double cpuIdleW,
								   double platformW, double psuEfficiency) {
		double load = Math.max(0.0, Math.min(1.0, systemCpuPercent / 100.0));
		double cpuW = cpuIdleW + (cpuTdpW - cpuIdleW) * load;
		double eff = Math.max(0.3, Math.min(1.0, psuEfficiency));
		return (cpuW + platformW) / eff;
	}

	public boolean enabled() {
		return enabled;
	}

	public double pricePerKwh() {
		return pricePerKwh;
	}

	public String currency() {
		return currency;
	}

	/** Coarse "heavy / light" label shown on the dashboard. */
	public static String classify(double load, double tps, double mspt) {
		if (tps > 0 && (tps < 15.0 || mspt > 45.0)) return "Overloaded";
		if (load >= 0.85 || (tps > 0 && tps < 18.0) || mspt > 30.0) return "Heavy";
		if (load >= 0.60) return "Busy";
		if (load >= 0.30) return "Normal";
		if (load >= 0.10 || (tps > 0 && tps < 19.9)) return "Light";
		return "Idle";
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}
}