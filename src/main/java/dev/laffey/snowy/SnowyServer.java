package dev.laffey.snowy;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.world.level.gamerules.GameRules;

public final class SnowyServer {
	private SnowyServer() {
	}

	public static void init() {
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			SnowyConfig.Data config = SnowyConfig.get();
			if (config.enabled && config.forceMaxSnowHeight) {
				server.getGameRules().set(GameRules.MAX_SNOW_ACCUMULATION_HEIGHT, 8, server);
				Snowy.LOGGER.info("Set maxSnowAccumulationHeight to 8");
			}
		});
	}
}
