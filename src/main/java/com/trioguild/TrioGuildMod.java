package com.trioguild;

import com.mojang.brigadier.CommandDispatcher;
import com.trioguild.core.GuildState;
import com.trioguild.core.ModConfig;
import com.trioguild.core.SafetyUtils;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Main Fabric entrypoint for TrioGuild (server-side-only mod for Minecraft 26.2).
 * Feature modules ({@code guild}, {@code gadgets}, {@code bosses}, {@code events})
 * implement {@link FeatureModule} and plug into {@link #registerFeatureModules()}.
 */
public class TrioGuildMod implements ModInitializer {
	public static final String MOD_ID = "trioguild";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static final List<FeatureModule> MODULES = new ArrayList<>();
	private static ModConfig config;

	/**
	 * Lifecycle hook interface implemented by feature packages ({@code guild}, {@code gadgets},
	 * {@code bosses}, {@code events}) to integrate cleanly with {@link TrioGuildMod}.
	 */
	public interface FeatureModule {
		default void onInitialize() {
		}

		default void onRegisterCommands(
				CommandDispatcher<CommandSourceStack> dispatcher,
				CommandBuildContext registryAccess,
				Commands.CommandSelection environment
		) {
		}

		default void onServerStarted(MinecraftServer server) {
		}

		default void onServerStopping(MinecraftServer server) {
		}

		default void onServerTick(MinecraftServer server) {
		}

		default void onPlayerJoin(ServerPlayer player, MinecraftServer server) {
		}
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}

	public static ModConfig getConfig() {
		if (config == null) {
			config = ModConfig.get();
		}
		return config;
	}

	public static void registerModule(FeatureModule module) {
		if (module != null && !MODULES.contains(module)) {
			MODULES.add(module);
		}
	}

	@Override
	public void onInitialize() {
		config = ModConfig.load();
		SafetyUtils.registerHooks();

		// Register feature modules before wiring shared lifecycle hooks.
		registerFeatureModules();

		for (FeatureModule module : MODULES) {
			module.onInitialize();
		}

		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			for (FeatureModule module : MODULES) {
				module.onRegisterCommands(dispatcher, registryAccess, environment);
			}
		});

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			// Eagerly load GuildState so persistent data is ready immediately on startup.
			GuildState.get(server);
			for (FeatureModule module : MODULES) {
				module.onServerStarted(server);
			}
			LOGGER.info("TrioGuild ready ({} feature modules loaded).", MODULES.size());
		});

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			for (FeatureModule module : MODULES) {
				module.onServerStopping(server);
			}
		});

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			for (FeatureModule module : MODULES) {
				module.onServerTick(server);
			}
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			ServerPlayer player = handler.getPlayer();
			for (FeatureModule module : MODULES) {
				module.onPlayerJoin(player, server);
			}
		});

		LOGGER.info("TrioGuild {} initialized (server-side-only, Minecraft 26.2).", MOD_ID);
	}

	/**
	 * Extension hook point where feature modules ({@code gadgets}, {@code bosses},
	 * {@code events}, {@code guild}) are registered.
	 */
	private static void registerFeatureModules() {
		registerModule(new com.trioguild.gadgets.GadgetsModule());
		registerModule(new com.trioguild.bosses.BossesModule());
		registerModule(new com.trioguild.events.EventsModule());
		registerModule(new com.trioguild.guild.GuildModule());
	}
}
