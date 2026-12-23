package dev.laffey.snowy.mixin;

import dev.laffey.snowy.SnowyConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SnowLayerBlock.class)
public abstract class SnowLayerBlockMixin {
	@Inject(method = "canSurvive", at = @At("HEAD"), cancellable = true)
	private void snowy$allowSnowOnLava(
		BlockState state,
		LevelReader level,
		BlockPos pos,
		CallbackInfoReturnable<Boolean> cir
	) {
		SnowyConfig.Data config = SnowyConfig.get();
		if (!config.enabled) {
			return;
		}

		if (level.getBlockState(pos.below()).is(Blocks.POWDER_SNOW)) {
			cir.setReturnValue(true);
			return;
		}

		if (config.snowAllSurfaces) {
			BlockState below = level.getBlockState(pos.below());
			if (!below.isAir() && below.getFluidState().isEmpty()) {
				cir.setReturnValue(true);
				return;
			}
		}

		if (config.snowOnLava
			&& level.getFluidState(pos.below()).getType() == Fluids.LAVA) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "randomTick", at = @At("HEAD"), cancellable = true)
	private void snowy$convertFullLayer(
		BlockState state,
		ServerLevel level,
		BlockPos pos,
		RandomSource random,
		CallbackInfo ci
	) {
		SnowyConfig.Data config = SnowyConfig.get();
		if (!config.enabled) {
			return;
		}

		int layers = state.getValue(SnowLayerBlock.LAYERS);
		if (config.convertFullSnow && layers >= SnowLayerBlock.MAX_HEIGHT) {
			level.setBlockAndUpdate(pos, Blocks.POWDER_SNOW.defaultBlockState());
			ci.cancel();
			return;
		}

		if (config.ignoreBlockLight) {
			// Continuous snowfall should not disappear just because a torch/lava
			// happens to be nearby.
			ci.cancel();
			return;
		}

		// Lava emits light 15, which would normally melt the snow immediately.
		if (config.snowOnLava && level.getFluidState(pos.below()).getType() == Fluids.LAVA) {
			ci.cancel();
		}
	}
}
