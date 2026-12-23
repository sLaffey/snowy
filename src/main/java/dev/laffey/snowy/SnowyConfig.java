package dev.laffey.snowy;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;

public final class SnowyConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("snowy.json");
	private static Data data = new Data();

	private SnowyConfig() {
	}

	public static void load() {
		if (Files.isRegularFile(PATH)) {
			try (Reader reader = Files.newBufferedReader(PATH)) {
				Data loaded = GSON.fromJson(reader, Data.class);
				if (loaded != null) {
					data = loaded;
				}
			} catch (IOException | JsonParseException exception) {
				Snowy.LOGGER.warn("Failed to read {}, using defaults", PATH, exception);
				data = new Data();
			}
		}

		upgrade(data);
		save();
	}

	private static void upgrade(Data config) {
		if (config.configVersion < 3) {
			config.coldAllBiomes = true;
			config.snowOnLava = true;
			config.ignoreBlockLight = true;
			config.snowAllSurfaces = true;
			config.globalSnow = true;
			config.seedLoadedChunks = true;
			config.globalCatchUp = true;
			config.globalCatchUpMaxLayers = 0;
			config.globalSnowIntervalTicks = 20;
			config.globalSnowColumnsPerChunk = 2;
			config.seedChunksPerTick = 1;
			config.configVersion = 3;
		}
		if (config.configVersion < 4) {
			if (config.globalSnowColumnsPerChunk == 2) {
				config.globalSnowColumnsPerChunk = 8;
			}
			config.configVersion = 4;
		}
		if (config.configVersion < 5) {
			// Periodic global snowfall is an optional accelerator. Leave it
			// off by default so loaded chunks follow the vanilla one-layer
			// random precipitation process.
			config.globalSnow = false;
			if (config.globalSnowColumnsPerChunk == 8) {
				config.globalSnowColumnsPerChunk = 2;
			}
			config.configVersion = 5;
		}
	}

	public static void save() {
		try {
			Files.createDirectories(PATH.getParent());
			try (Writer writer = Files.newBufferedWriter(PATH)) {
				GSON.toJson(data, writer);
			}
		} catch (IOException exception) {
			Snowy.LOGGER.warn("Failed to write {}", PATH, exception);
		}
	}

	public static Data get() {
		return data;
	}

	public static final class Data {
		public int configVersion = 5;
		public boolean enabled = true;
		public boolean convertFullSnow = true;
		public boolean forceMaxSnowHeight = true;
		public boolean snowInCeilingDimensions = true;
		public boolean renderSnowInCeilingDimensions = true;
		public boolean coldAllBiomes = true;
		public boolean snowOnLava = true;
		public boolean ignoreBlockLight = true;
		public boolean snowAllSurfaces = true;
		public boolean globalSnow = false;
		public boolean seedLoadedChunks = true;
		public boolean globalCatchUp = true;
		public int globalCatchUpMaxLayers = 0;
		public int globalSnowIntervalTicks = 20;
		public int globalSnowColumnsPerChunk = 2;
		public int seedChunksPerTick = 1;
		public int snowAccumulationSpeed = 3;
		public int ceilingSearchRadius = 128;
		public boolean disableThunder = true;
	}
}
