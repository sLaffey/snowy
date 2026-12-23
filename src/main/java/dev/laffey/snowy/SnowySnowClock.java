package dev.laffey.snowy;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * Advances and exposes the global snow age.
 *
 * <p>The age is persisted in the overworld's saved data. Integrating the age
 * every server tick means that changing {@code randomTickSpeed} or
 * {@code snowAccumulationSpeed} only changes future accumulation, instead of
 * retroactively changing the target height of every already loaded column.</p>
 */
public final class SnowySnowClock {
	private static SnowySnowAge data;

	private SnowySnowClock() {
	}

	public static void initialize(MinecraftServer server) {
		SnowySnowAge loaded = server.overworld().getDataStorage().computeIfAbsent(SnowySnowAge.TYPE);
		data = loaded;
		if (loaded.getAge() < 0.0D) {
			double legacyAge = legacyAge(server, SnowyConfig.get());
			loaded.setAge(legacyAge);
			Snowy.LOGGER.info("Initialized global snow age at {} layers", legacyAge);
		} else {
			Snowy.LOGGER.info("Global snow age is {} layers", loaded.getAge());
		}
	}

	public static void tick(ServerLevel overworld) {
		SnowyConfig.Data config = SnowyConfig.get();
		if (!config.enabled || data == null) {
			return;
		}

		int tickSpeed = Math.max(0, overworld.getGameRules().get(GameRules.RANDOM_TICK_SPEED));
		double speed = Math.max(1, Math.min(48, config.snowAccumulationSpeed));
		double layersPerTick = (double) tickSpeed * speed / (48.0D * 256.0D);
		data.setAge(data.getAge() + layersPerTick);
	}

	public static double currentAge() {
		return data == null ? 0.0D : data.getAge();
	}

	/**
	 * Computes the snow depth a freshly loaded column should have.
	 *
	 * <p>Loaded chunks accumulate snow through the normal random precipitation
	 * process, so a column that has been loaded for {@code age} units of snow
	 * time has a Poisson(age) number of layers (before the optional cap). For
	 * a newly loaded column we reproduce the same distribution with a
	 * deterministic per-column random source, so new chunks show the same
	 * patchy height variation as chunks that were loaded all along.</p>
	 */
	public static int seedTargetLayers(ServerLevel level, int x, int z, SnowyConfig.Data config) {
		if (data == null) {
			return 0;
		}

		double age = Math.max(0.0D, data.getAge());
		if (age <= 0.0D) {
			return 0;
		}

		long worldLayers = (long) (level.getMaxY() - level.getMinY()) * SnowLayerBlock.MAX_HEIGHT;
		int cap = (int) Math.min(worldLayers, Integer.MAX_VALUE);
		if (config.globalCatchUpMaxLayers > 0) {
			cap = Math.min(cap, config.globalCatchUpMaxLayers);
		}
		if (cap <= 0) {
			return 0;
		}

		RandomSource random = RandomSource.create(columnSeed(level, x, z));
		if (age < 256.0D) {
			// Exact Poisson process: exponential inter-arrival times.
			double time = 0.0D;
			int count = 0;
			while (count < cap) {
				double u = random.nextDouble();
				time += -Math.log(1.0D - u);
				if (time > age) {
					break;
				}
				count++;
			}
			return count;
		}

		// Normal approximation for very large ages, avoiding an O(age) loop
		// for every column of every newly loaded chunk.
		double gaussian = random.nextGaussian();
		long sampled = Math.round(age + gaussian * Math.sqrt(age));
		if (sampled <= 0L) {
			return 0;
		}
		return (int) Math.min(sampled, cap);
	}

	private static long columnSeed(ServerLevel level, int x, int z) {
		long seed = level.getSeed()
			^ ((long) x * 0x9E3779B97F4A7C15L)
			^ ((long) z * 0xC2B2AE3D27D4EB4FL)
			^ 0x5DEECE66DL;
		seed ^= seed >>> 33;
		seed *= 0xFF51AFD7ED558CCDL;
		seed ^= seed >>> 33;
		seed *= 0xC4CEB9FE1A85EC53L;
		seed ^= seed >>> 33;
		return seed;
	}

	private static double legacyAge(MinecraftServer server, SnowyConfig.Data config) {
		long gameTime = Math.max(0L, server.overworld().getGameTime());
		int tickSpeed = Math.max(0, server.overworld().getGameRules().get(GameRules.RANDOM_TICK_SPEED));
		double speed = Math.max(1, Math.min(48, config.snowAccumulationSpeed));
		return (double) gameTime * tickSpeed * speed / (48.0D * 256.0D);
	}
}
