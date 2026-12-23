package dev.laffey.snowy.mixin;

import dev.laffey.snowy.SnowyConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Biome.class)
public abstract class BiomeMixin {
	@Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
	private void snowy$alwaysSnow(BlockPos pos, int seaLevel, CallbackInfoReturnable<Biome.Precipitation> cir) {
		if (SnowyConfig.get().enabled) {
			cir.setReturnValue(Biome.Precipitation.SNOW);
		}
	}

	@Inject(method = "getBaseTemperature", at = @At("HEAD"), cancellable = true)
	private void snowy$coldBiomes(CallbackInfoReturnable<Float> cir) {
		SnowyConfig.Data config = SnowyConfig.get();
		if (config.enabled && config.coldAllBiomes) {
			cir.setReturnValue(-0.5F);
		}
	}
}
