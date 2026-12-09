package com.trioguild.events;

import com.trioguild.TrioGuildMod;
import com.trioguild.core.ModBridge;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Feature module wiring TrioGuild's 4 Build-Safe Surprise World Events and automatic scheduler.
 */
public class EventsModule implements TrioGuildMod.FeatureModule {
	@Override
	public void onInitialize() {
		// 1. Register cross-module ModBridge handlers
		ModBridge.setBountyFrenzyQuery(
				EventManager::isBountyFrenzyActive,
				EventManager::getBountyFrenzyRemainingSeconds
		);
		ModBridge.setEventTriggerHandler(EventManager::triggerEvent);

		// 2. Wire Fabric gameplay events
		UseEntityCallback.EVENT.register(EventManager::onUseEntity);
		ServerLivingEntityEvents.ALLOW_DAMAGE.register(EventManager::onAllowDamage);
		ServerLivingEntityEvents.AFTER_DEATH.register(EventManager::onAfterDeath);
	}

	@Override
	public void onServerStarted(MinecraftServer server) {
		EventManager.onServerStarted(server);
	}

	@Override
	public void onServerStopping(MinecraftServer server) {
		EventManager.onServerStopping(server);
	}

	@Override
	public void onServerTick(MinecraftServer server) {
		EventManager.tick(server);
	}

	@Override
	public void onPlayerJoin(ServerPlayer player, MinecraftServer server) {
		EventManager.onPlayerJoin(player, server);
	}
}
