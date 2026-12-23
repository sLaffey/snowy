package dev.laffey.snowy;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SnowyGlobalSnow {
	private static final int MAX_SEED_ATTEMPTS = 200;
	private static final int SEED_RECHECK_DELAY_TICKS = 40;
	private static final int MAX_SEED_RECHECKS = 10;
	private static final long URGENT_SEED_BUDGET_NANOS = 5_000_000L;
	private static final Map<ChunkKey, PendingChunk> PENDING = new LinkedHashMap<>();
	private static final Map<ChunkKey, Recheck> RECHECK = new LinkedHashMap<>();
	private static long tickCounter;
	private static long sweepCounter;

	private SnowyGlobalSnow() {
	}

	public static void init() {
		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			PENDING.clear();
			RECHECK.clear();
			tickCounter = 0L;
			sweepCounter = 0L;
			SnowySnowClock.initialize(server);
		});

		ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
			PENDING.clear();
			RECHECK.clear();
		});

		ServerChunkEvents.CHUNK_LOAD.register((level, chunk, newChunk) -> {
			SnowyConfig.Data config = SnowyConfig.get();
			if (config.enabled && config.seedLoadedChunks) {
				enqueue(level, chunk);
			}
		});

		// CHUNK_LOAD can fire while a generated chunk is still being promoted.
		// Waiting for FULL/BLOCK_TICKING gives getChunkNow() and the chunk
		// heightmaps more time to become ready; a delayed recheck catches the
		// remainder for freshly generated chunks.
		ServerChunkEvents.FULL_CHUNK_STATUS_CHANGE.register((level, chunk, oldStatus, newStatus) -> {
			SnowyConfig.Data config = SnowyConfig.get();
			if (!config.enabled || !config.seedLoadedChunks) {
				return;
			}
			if (!oldStatus.isOrAfter(FullChunkStatus.FULL) && newStatus.isOrAfter(FullChunkStatus.FULL)) {
				enqueue(level, chunk);
			} else if (!oldStatus.isOrAfter(FullChunkStatus.BLOCK_TICKING)
				&& newStatus.isOrAfter(FullChunkStatus.BLOCK_TICKING)) {
				// Block-ticking usually means a player is close enough to see
				// this chunk. Prioritize it so fast movement does not leave
				// visible chunks waiting behind a backlog of far chunks.
				enqueue(level, chunk, true);
			}
		});

		ServerChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> {
			ChunkKey key = new ChunkKey(level.dimension(), chunk.getPos().x(), chunk.getPos().z());
			PENDING.remove(key);
			RECHECK.remove(key);
		});

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			SnowyConfig.Data config = SnowyConfig.get();
			if (!config.enabled) {
				PENDING.clear();
				RECHECK.clear();
				return;
			}

			SnowySnowClock.tick(server.overworld());

			if (config.seedLoadedChunks) {
				processSeedQueue(config);
				processRechecks(config);
			} else {
				PENDING.clear();
				RECHECK.clear();
			}

			tickCounter++;
			if (config.globalSnow && tickCounter % Math.max(1, config.globalSnowIntervalTicks) == 0) {
				sweepCounter++;
				for (ServerLevel level : server.getAllLevels()) {
					SnowyPlacement.tickLoadedChunks(level, config, sweepCounter);
				}
			}
		});
	}

	private static void enqueue(ServerLevel level, LevelChunk chunk) {
		enqueue(level, chunk, false);
	}

	private static void enqueue(ServerLevel level, LevelChunk chunk, boolean urgent) {
		ChunkKey key = new ChunkKey(level.dimension(), chunk.getPos().x(), chunk.getPos().z());
		PendingChunk pending = PENDING.get(key);
		if (pending == null) {
			pending = new PendingChunk(level, chunk.getPos().x(), chunk.getPos().z());
			PENDING.put(key, pending);
		}
		if (urgent) {
			pending.urgent = true;
		}
	}

	private static void processSeedQueue(SnowyConfig.Data config) {
		int budget = Math.max(1, config.seedChunksPerTick);
		int scanned = 0;
		int scanLimit = Math.max(16, budget * 8);
		int seeded = 0;
		long urgentDeadline = System.nanoTime() + URGENT_SEED_BUDGET_NANOS;
		List<ChunkKey> keys = new ArrayList<>(PENDING.keySet());
		keys.sort((left, right) -> Boolean.compare(
			PENDING.get(right).urgent,
			PENDING.get(left).urgent
		));

		for (ChunkKey key : keys) {
			PendingChunk pending = PENDING.get(key);
			if (pending == null || tickCounter < pending.nextAttemptTick) {
				continue;
			}
			// Normal chunks stop at seedChunksPerTick. Urgent chunks (the
			// player is close enough to block-tick them) may continue a little
			// longer, but never beyond a small per-tick time budget.
			if (seeded >= budget
				&& (!pending.urgent || System.nanoTime() >= urgentDeadline)) {
				break;
			}
			if (scanned >= scanLimit && !pending.urgent) {
				break;
			}
			scanned++;

			LevelChunk chunk = pending.level.getChunkSource().getChunkNow(pending.x, pending.z);
			if (chunk == null) {
				pending.attempts++;
				pending.nextAttemptTick = tickCounter + Math.min(20, 1 + pending.attempts);
				if (pending.attempts > MAX_SEED_ATTEMPTS) {
					PENDING.remove(key);
				}
				continue;
			}

			PENDING.remove(key);
			boolean complete = SnowyPlacement.seedChunk(pending.level, chunk, config);
			seeded++;
			scheduleRecheck(
				pending.level,
				pending.x,
				pending.z,
				complete ? 1 : MAX_SEED_RECHECKS
			);
		}
	}

	private static void scheduleRecheck(ServerLevel level, int x, int z, int attemptsLeft) {
		RECHECK.put(
			new ChunkKey(level.dimension(), x, z),
			new Recheck(level, x, z, tickCounter + SEED_RECHECK_DELAY_TICKS, attemptsLeft)
		);
	}

	private static void processRechecks(SnowyConfig.Data config) {
		if (RECHECK.isEmpty()) {
			return;
		}

		Iterator<Map.Entry<ChunkKey, Recheck>> iterator = RECHECK.entrySet().iterator();
		while (iterator.hasNext()) {
			Recheck current = iterator.next().getValue();
			if (tickCounter < current.dueTick) {
				continue;
			}

			LevelChunk chunk = current.level.getChunkSource().getChunkNow(current.x, current.z);
			boolean complete = chunk != null && SnowyPlacement.seedChunk(current.level, chunk, config);
			if (complete || --current.attemptsLeft <= 0) {
				iterator.remove();
			} else {
				current.dueTick = tickCounter + SEED_RECHECK_DELAY_TICKS;
			}
		}
	}

	private record ChunkKey(ResourceKey<Level> dimension, int x, int z) {
	}

	private static final class Recheck {
		private final ServerLevel level;
		private final int x;
		private final int z;
		private long dueTick;
		private int attemptsLeft;

		private Recheck(ServerLevel level, int x, int z, long dueTick, int attemptsLeft) {
			this.level = level;
			this.x = x;
			this.z = z;
			this.dueTick = dueTick;
			this.attemptsLeft = attemptsLeft;
		}
	}

	private static final class PendingChunk {
		private final ServerLevel level;
		private final int x;
		private final int z;
		private int attempts;
		private long nextAttemptTick;
		private boolean urgent;

		private PendingChunk(ServerLevel level, int x, int z) {
			this.level = level;
			this.x = x;
			this.z = z;
		}
	}
}
