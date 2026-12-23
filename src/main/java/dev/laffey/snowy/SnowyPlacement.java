package dev.laffey.snowy;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;

public final class SnowyPlacement {
	private SnowyPlacement() {
	}

	/**
	 * Handles a single random precipitation event. With global catch-up enabled
	 * the column is filled all the way to the global target, so natural random
	 * events cannot create column-to-column height drift.
	 */
	public static void tickAt(ServerLevel level, BlockPos pos, SnowyConfig.Data config, boolean playerAnchored) {
		BlockPos topPos = playerAnchored
			? findTopNearPlayer(level, pos, config)
			: findTopInColumn(level, pos, config);
		applySnow(level, topPos, config);
	}

	public static boolean seedChunk(ServerLevel level, LevelChunk chunk, SnowyConfig.Data config) {
		int minX = chunk.getPos().getMinBlockX();
		int minZ = chunk.getPos().getMinBlockZ();
		int maxHeight = level.getGameRules().get(GameRules.MAX_SNOW_ACCUMULATION_HEIGHT);
		boolean complete = true;

		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				BlockPos pos = new BlockPos(minX + x, level.getMinY(), minZ + z);
				BlockPos topPos = findTopInColumn(level, pos, config);

				BlockPos belowPos = topPos.below();
				Biome biome = level.getBiome(topPos).value();
				if (biome.shouldFreeze(level, belowPos)) {
					level.setBlock(belowPos, Blocks.ICE.defaultBlockState(), Block.UPDATE_CLIENTS);
				}

				if (maxHeight <= 0) {
					continue;
				}

				int target = config.globalCatchUp
					? SnowySnowClock.seedTargetLayers(level, pos.getX(), pos.getZ(), config)
					: 1;
				if (target <= 0) {
					continue;
				}

				int existing = countSnowLayers(level, topPos);
				if (existing < target) {
					int placed = addSnow(level, topPos, target - existing, maxHeight, config);
					if (existing + placed < target) {
						complete = false;
					}
				}
			}
		}
		return complete;
	}

	public static void tickLoadedChunks(ServerLevel level, SnowyConfig.Data config, long sweep) {
		int columns = Math.max(1, Math.min(16, config.globalSnowColumnsPerChunk));
		int start = Math.floorMod((int) (sweep * columns), 256);

		level.getChunkSource().chunkMap.forEachReadyToSendChunk(chunk -> {
			int minX = chunk.getPos().getMinBlockX();
			int minZ = chunk.getPos().getMinBlockZ();
			for (int i = 0; i < columns; i++) {
				int index = (start + i) & 255;
				BlockPos pos = new BlockPos(
					minX + (index & 15),
					level.getMinY(),
					minZ + (index >> 4)
				);
				tickAt(level, pos, config, false);
			}
		});
	}

	private static void applySnow(ServerLevel level, BlockPos topPos, SnowyConfig.Data config) {
		BlockPos belowPos = topPos.below();
		Biome biome = level.getBiome(topPos).value();

		if (biome.shouldFreeze(level, belowPos)) {
			level.setBlockAndUpdate(belowPos, Blocks.ICE.defaultBlockState());
		}

		if (level.isRaining()) {
			int maxHeight = level.getGameRules().get(GameRules.MAX_SNOW_ACCUMULATION_HEIGHT);
			if (maxHeight > 0) {
				boolean capped = config.globalCatchUp && config.globalCatchUpMaxLayers > 0;
				if (!capped || countSnowLayers(level, topPos) < config.globalCatchUpMaxLayers) {
					addSnow(level, topPos, 1, maxHeight, config);
				}
			}
		}

		Biome.Precipitation precipitation = biome.getPrecipitationAt(belowPos, level.getSeaLevel());
		if (precipitation != Biome.Precipitation.NONE) {
			BlockState belowState = level.getBlockState(belowPos);
			belowState.getBlock().handlePrecipitation(belowState, level, belowPos, precipitation);
		}
	}

	private static int addSnow(
		ServerLevel level,
		BlockPos topPos,
		int amount,
		int maxHeight,
		SnowyConfig.Data config
	) {
		int cap = Math.max(1, Math.min(SnowLayerBlock.MAX_HEIGHT, maxHeight));
		int remaining = amount;
		int placed = 0;
		BlockPos cursor = topPos;

		while (remaining > 0 && cursor.getY() < level.getMaxY()) {
			BlockState state = level.getBlockState(cursor);

			if (state.is(Blocks.POWDER_SNOW)) {
				cursor = cursor.above();
				continue;
			}

			if (state.is(Blocks.SNOW)) {
				int layers = state.getValue(SnowLayerBlock.LAYERS);
				if (layers >= SnowLayerBlock.MAX_HEIGHT) {
					cursor = cursor.above();
					continue;
				}

				int add = Math.min(cap - layers, remaining);
				if (add <= 0) {
					cursor = cursor.above();
					continue;
				}

				int newLayers = layers + add;
				BlockState newState = state.setValue(SnowLayerBlock.LAYERS, newLayers);
				Block.pushEntitiesUp(state, newState, level, cursor);

				if (config.convertFullSnow && newLayers >= SnowLayerBlock.MAX_HEIGHT) {
					level.setBlockAndUpdate(cursor, Blocks.POWDER_SNOW.defaultBlockState());
				} else {
					level.setBlockAndUpdate(cursor, newState);
				}

				remaining -= add;
				placed += add;
				cursor = cursor.above();
				continue;
			}

			if (state.isAir()) {
				if (config.convertFullSnow && cap >= SnowLayerBlock.MAX_HEIGHT
					&& remaining >= SnowLayerBlock.MAX_HEIGHT) {
					if (!canPlacePowder(level, cursor, config)) {
						return placed;
					}
					level.setBlock(cursor, Blocks.POWDER_SNOW.defaultBlockState(), Block.UPDATE_CLIENTS);
					remaining -= SnowLayerBlock.MAX_HEIGHT;
					placed += SnowLayerBlock.MAX_HEIGHT;
				} else {
					if (!canSnowAt(level, cursor, config)) {
						return placed;
					}
					int placedLayers = Math.min(cap, remaining);
					BlockState snow = Blocks.SNOW.defaultBlockState()
						.setValue(SnowLayerBlock.LAYERS, placedLayers);
					level.setBlock(cursor, snow, Block.UPDATE_CLIENTS);
					remaining -= placedLayers;
					placed += placedLayers;
				}
				cursor = cursor.above();
				continue;
			}

			return placed;
		}
		return placed;
	}

	private static int countSnowLayers(ServerLevel level, BlockPos topPos) {
		BlockPos cursor = topPos;
		BlockState state = level.getBlockState(cursor);
		if (!(state.is(Blocks.SNOW) || state.is(Blocks.POWDER_SNOW))) {
			cursor = cursor.below();
		}

		int layers = 0;
		while (cursor.getY() >= level.getMinY()) {
			state = level.getBlockState(cursor);
			if (state.is(Blocks.SNOW)) {
				layers += state.getValue(SnowLayerBlock.LAYERS);
			} else if (state.is(Blocks.POWDER_SNOW)) {
				layers += SnowLayerBlock.MAX_HEIGHT;
			} else {
				break;
			}
			cursor = cursor.below();
		}
		return layers;
	}

	private static boolean canPlacePowder(ServerLevel level, BlockPos pos, SnowyConfig.Data config) {
		return level.getBlockState(pos).isAir();
	}

	private static boolean isNonSolidNonFluid(ServerLevel level, BlockPos pos, BlockState state) {
		return state.getFluidState().isEmpty()
			&& state.getCollisionShape(level, pos).isEmpty();
	}

	private static BlockPos findTopNearPlayer(ServerLevel level, BlockPos pos, SnowyConfig.Data config) {
		BlockPos original = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos);
		if (!config.snowInCeilingDimensions || !level.dimensionType().hasCeiling()) {
			BlockPos top = resolveTop(level, original, config);
			if (isSnowTarget(level, top)) {
				return top;
			}
			BlockPos scanned = scanDown(level, pos, config);
			return scanned != null ? scanned : top;
		}

		Player player = level.getNearestPlayer(
			pos.getX(), pos.getY(), pos.getZ(),
			config.ceilingSearchRadius, false
		);
		if (player == null) {
			return findTopInColumn(level, pos, config);
		}

		int startY = Math.min(player.blockPosition().getY() + 8, scanStartY(level));
		for (int y = startY; y >= level.getMinY(); y--) {
			BlockPos candidate = pos.atY(y);
			BlockState state = level.getBlockState(candidate);

			if (state.is(Blocks.SNOW) || state.is(Blocks.POWDER_SNOW)) {
				return snowTarget(level, candidate);
			}
			if (canBeSnowSurface(level, candidate, state, config)) {
				BlockPos top = resolveTop(level, candidate, config);
				if (isSnowTarget(level, top)) {
					return top;
				}
			}
		}

		return resolveTop(level, original, config);
	}

	private static BlockPos findTopInColumn(ServerLevel level, BlockPos pos, SnowyConfig.Data config) {
		BlockPos original = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, pos);
		if (!level.dimensionType().hasCeiling()) {
			BlockPos top = resolveTop(level, original, config);
			if (isSnowTarget(level, top)) {
				return top;
			}
			// A newly generated chunk can briefly have a stale/incomplete
			// heightmap. Fall back to a downward scan so no column is skipped.
			BlockPos scanned = scanDown(level, pos, config);
			return scanned != null ? scanned : top;
		}

		BlockPos scanned = scanDown(level, pos, config);
		return scanned != null ? scanned : resolveTop(level, original, config);
	}

	private static int scanStartY(ServerLevel level) {
		if (level.dimensionType().hasCeiling()) {
			// Do not place snow on the bedrock roof. logicalHeight() for the
			// Nether is 128, so this starts just below the roof at y=126.
			return Math.min(
				level.getMinY() + level.dimensionType().logicalHeight() - 2,
				level.getMaxY() - 1
			);
		}
		return level.getMaxY() - 2;
	}

	private static BlockPos scanDown(ServerLevel level, BlockPos pos, SnowyConfig.Data config) {
		int startY = scanStartY(level);

		for (int y = startY; y >= level.getMinY(); y--) {
			BlockPos candidate = pos.atY(y);
			BlockState state = level.getBlockState(candidate);

			if (state.is(Blocks.SNOW) || state.is(Blocks.POWDER_SNOW)) {
				return snowTarget(level, candidate);
			}
			if (canBeSnowSurface(level, candidate, state, config)) {
				BlockPos top = resolveTop(level, candidate, config);
				if (isSnowTarget(level, top)) {
					return top;
				}
			}
		}
		return null;
	}

	private static boolean isSnowTarget(ServerLevel level, BlockPos pos) {
		BlockState state = level.getBlockState(pos);
		return state.isAir() || state.is(Blocks.SNOW) || state.is(Blocks.POWDER_SNOW);
	}

	private static boolean canBeSnowSurface(ServerLevel level, BlockPos pos, BlockState state, SnowyConfig.Data config) {
		if (state.isAir()) {
			BlockState below = level.getBlockState(pos.below());
			if (below.is(Blocks.SNOW) || below.is(Blocks.POWDER_SNOW)) {
				// Downward scans will reach the snow column itself and use
				// snowTarget(). Treating this air block as a new surface would
				// create one extra snow layer above the existing column.
				return false;
			}
		}
		if (!(state.isAir() || isReplaceableNonFluid(state)
			|| (config.snowAllSurfaces && isNonSolidNonFluid(level, pos, state)))) {
			return false;
		}
		return Blocks.SNOW.defaultBlockState().canSurvive(level, pos);
	}

	private static BlockPos resolveTop(ServerLevel level, BlockPos base, SnowyConfig.Data config) {
		BlockState state = level.getBlockState(base);
		if (state.is(Blocks.SNOW) || state.is(Blocks.POWDER_SNOW)) {
			return snowTarget(level, base);
		}
		if (state.isAir()) {
			return base;
		}

		// Preserve flowers/grass/torches/etc. and put snow on top of them.
		if (config.snowAllSurfaces
			&& (isReplaceableNonFluid(state) || isNonSolidNonFluid(level, base, state))) {
			BlockPos cursor = base.above();
			while (cursor.getY() < level.getMaxY()) {
				BlockState above = level.getBlockState(cursor);
				if (above.is(Blocks.SNOW) || above.is(Blocks.POWDER_SNOW)) {
					return snowTarget(level, cursor);
				}
				if (above.isAir()) {
					return cursor;
				}
				if (!(isReplaceableNonFluid(above) || isNonSolidNonFluid(level, cursor, above))) {
					return cursor;
				}
				cursor = cursor.above();
			}
			return cursor;
		}

		return base;
	}

	/**
	 * Starting from an existing snow/powder position, returns the position that
	 * should receive the next layer: the top partial snow block, or the air
	 * block above a complete snow/powder column.
	 */
	private static BlockPos snowTarget(ServerLevel level, BlockPos start) {
		BlockPos cursor = start;
		while (cursor.getY() < level.getMaxY()) {
			BlockState state = level.getBlockState(cursor);
			if (state.is(Blocks.SNOW)) {
				if (state.getValue(SnowLayerBlock.LAYERS) < SnowLayerBlock.MAX_HEIGHT) {
					return cursor;
				}
			} else if (!state.is(Blocks.POWDER_SNOW)) {
				return cursor;
			}
			cursor = cursor.above();
		}
		return cursor;
	}

	private static boolean canSnowAt(ServerLevel level, BlockPos pos, SnowyConfig.Data config) {
		BlockState state = level.getBlockState(pos);
		if (!(state.isAir() || state.is(Blocks.SNOW))) {
			return false;
		}
		if (!Blocks.SNOW.defaultBlockState().canSurvive(level, pos)) {
			return false;
		}
		if (config.ignoreBlockLight) {
			return true;
		}
		if (level.getBrightness(LightLayer.BLOCK, pos) < 10) {
			return true;
		}

		for (int i = 1; i <= SnowLayerBlock.MAX_HEIGHT * 2; i++) {
			BlockState below = level.getBlockState(pos.below(i));
			if (below.is(Blocks.SNOW) || below.is(Blocks.POWDER_SNOW)) {
				continue;
			}
			return level.getFluidState(pos.below(i)).getType() == Fluids.LAVA;
		}
		return false;
	}

	private static boolean isReplaceableNonFluid(BlockState state) {
		return state.canBeReplaced() && state.getFluidState().isEmpty();
	}
}
