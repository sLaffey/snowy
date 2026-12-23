package dev.laffey.snowy.mixin;

import dev.laffey.snowy.SnowyConfig;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public abstract class LevelMixin {
	@Inject(method = "canHaveWeather", at = @At("HEAD"), cancellable = true)
	private void snowy$allowWeatherEverywhere(CallbackInfoReturnable<Boolean> cir) {
		if (SnowyConfig.get().enabled) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
	private void snowy$alwaysRainOnServer(float partialTicks, CallbackInfoReturnable<Float> cir) {
		Level level = (Level) (Object) this;
		if (SnowyConfig.get().enabled && !level.isClientSide()) {
			cir.setReturnValue(1.0F);
		}
	}
}
