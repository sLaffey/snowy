package dev.laffey.snowy.mixin;

import dev.laffey.snowy.SnowyConfig;
import dev.laffey.snowy.SnowyPlacement;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
public abstract class ServerLevelMixin {
	@Inject(method = "advanceWeatherCycle", at = @At("HEAD"), cancellable = true)
	private void snowy$freezeWeather(CallbackInfo ci) {
		SnowyConfig.Data config = SnowyConfig.get();
		if (!config.enabled) {
			return;
		}

		ServerLevel level = (ServerLevel) (Object) this;
		level.setRainLevel(1.0F);
		if (config.disableThunder) {
			level.setThunderLevel(0.0F);
		}
		ci.cancel();
	}

	@ModifyConstant(method = "tickChunk", constant = @Constant(intValue = 48, ordinal = 0))
	private int snowy$snowAccumulationSpeed(int original) {
		SnowyConfig.Data config = SnowyConfig.get();
		if (!config.enabled) {
			return original;
		}

		int speed = Math.max(1, Math.min(48, config.snowAccumulationSpeed));
		return Math.max(1, original / speed);
	}

	@Inject(method = "tickPrecipitation", at = @At("HEAD"), cancellable = true)
	private void snowy$tickPrecipitation(BlockPos pos, CallbackInfo ci) {
		SnowyConfig.Data config = SnowyConfig.get();
		if (!config.enabled) {
			return;
		}

		SnowyPlacement.tickAt((ServerLevel) (Object) this, pos, config, true);
		ci.cancel();
	}
}
