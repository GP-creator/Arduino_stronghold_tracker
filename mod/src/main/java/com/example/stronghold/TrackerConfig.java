package com.example.stronghold;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static com.example.stronghold.StrongholdTrackerMod.LOGGER;

/**
 * Mod config, stored at {@code config/stronghold_tracker.json} (Fabric's standard config dir).
 * Created with defaults on first run.
 */
public class TrackerConfig {

	/** Serial port the Arduino is on. */
	public String serialPort = "COM5";

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public static TrackerConfig load() {
		Path path = FabricLoader.getInstance().getConfigDir().resolve("stronghold_tracker.json");

		if (Files.exists(path)) {
			try {
				TrackerConfig cfg = GSON.fromJson(Files.readString(path), TrackerConfig.class);
				if (cfg == null) {
					cfg = new TrackerConfig();
				}
				if (cfg.serialPort == null || cfg.serialPort.isBlank()) {
					cfg.serialPort = "COM5";
				}
				LOGGER.info("loaded config from {}: serialPort={}", path, cfg.serialPort);
				return cfg;
			} catch (Exception e) {
				LOGGER.warn("failed to read config {}; using defaults", path, e);
				return new TrackerConfig();
			}
		}

		// First run: write defaults so the file is there to edit.
		TrackerConfig cfg = new TrackerConfig();
		try {
			Files.createDirectories(path.getParent());
			Files.writeString(path, GSON.toJson(cfg));
			LOGGER.info("wrote default config to {}", path);
		} catch (IOException e) {
			LOGGER.warn("failed to write default config {}", path, e);
		}
		return cfg;
	}
}
