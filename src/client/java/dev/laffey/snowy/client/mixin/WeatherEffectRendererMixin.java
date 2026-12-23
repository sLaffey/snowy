package dev.laffey.snowy.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import dev.laffey.snowy.SnowyConfig;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.WeatherEffectRenderer;
import net.minecraft.client.renderer.state.level.WeatherRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(WeatherEffectRenderer.class)
public abstract class WeatherEffectRendererMixin {
	@ModifyExpressionValue(
		method = "extractRenderState",
		at = @At(
			value = "INVOKE",
			target = "Lnet/minecraft/client/multiplayer/ClientLevel;getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I"
		)
	)
	private int snowy$renderSnowAroundCamera(
		int original,
		@Local(argsOnly = true) ClientLevel level,
		@Local(argsOnly = true) Vec3 cameraPos,
		@Local(argsOnly = true) WeatherRenderState renderState
	) {
		SnowyConfig.Data config = SnowyConfig.get();
		if (config.enabled
			&& config.renderSnowInCeilingDimensions
			&& level.dimensionType().hasCeiling()) {
			// extRenderState uses:
			//   bottomY = max(cameraY - radius, height)
			//   topY    = max(cameraY + radius, height)
			// Returning cameraY made bottomY == cameraY, so snow was only
			// rendered at or above the player. Use a point one radius below
			// the camera so the column covers cameraY +/- radius.
			return Math.max(level.getMinY(), Mth.floor(cameraPos.y) - renderState.radius);
		}
		return original;
	}
}
