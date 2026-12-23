package dev.laffey.snowy.client;

import net.fabricmc.api.ClientModInitializer;

public class SnowyClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		// Client-side snow rendering hooks live in WeatherEffectRendererMixin.
	}
}
