package com.trioguild.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.trioguild.TrioGuildMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * JSON configuration loaded/saved at {@code config/trioguild.json}.
 */
public class ModConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final String FILE_NAME = "trioguild.json";
	private static ModConfig instance;

	/** Average minutes between surprise world events (0 disables auto-scheduling). */
	public int eventIntervalMinutes = 25;

	/** Starting Guild Coins granted once per player on first join. */
	public int starterCoins = 50;

	/** Save player gear in a Boss Gravestone when dying near an active custom boss. */
	public boolean gravestoneOnBossDeath = true;

	/** Optional host toggle: save player gear in a gravestone on ALL survival deaths. */
	public boolean gravestoneOnAllDeaths = false;

	/** Boss HP multiplier added per extra player beyond 1 (1p=1.0x, 2p=1.55x, 3p=2.10x). */
	public double bossHpScalePerExtraPlayer = 0.55;

	/** Global multiplier applied to prank gadget cooldowns. */
	public double prankCooldownMultiplier = 1.0;

	/** Grants 1 free Mystery Prank Box to each player on first join. */
	public boolean freeStarterPrank = true;

	public static Path getConfigPath() {
		return FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
	}

	public static ModConfig get() {
		if (instance == null) {
			instance = load();
		}
		return instance;
	}

	public static ModConfig load() {
		Path path = getConfigPath();
		ModConfig loaded = null;
		if (Files.exists(path)) {
			try {
				String json = Files.readString(path, StandardCharsets.UTF_8);
				loaded = GSON.fromJson(json, ModConfig.class);
			} catch (Exception e) {
				TrioGuildMod.LOGGER.error("Failed to read {}; using defaults", path, e);
			}
		}
		if (loaded == null) {
			loaded = new ModConfig();
		}
		loaded.sanitize();
		instance = loaded;
		loaded.save();
		return loaded;
	}

	public void sanitize() {
		if (eventIntervalMinutes < 0) {
			eventIntervalMinutes = 0;
		}
		if (starterCoins < 0) {
			starterCoins = 0;
		}
		if (Double.isNaN(bossHpScalePerExtraPlayer) || bossHpScalePerExtraPlayer < 0.0) {
			bossHpScalePerExtraPlayer = 0.55;
		}
		if (Double.isNaN(prankCooldownMultiplier) || prankCooldownMultiplier < 0.1) {
			prankCooldownMultiplier = 0.1;
		}
	}

	public void save() {
		sanitize();
		Path path = getConfigPath();
		try {
			Files.createDirectories(path.getParent());
			Files.writeString(path, GSON.toJson(this) + System.lineSeparator(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			TrioGuildMod.LOGGER.error("Failed to save {}", path, e);
		}
	}
}
