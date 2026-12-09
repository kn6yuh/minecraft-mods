package com.trioguild.bosses;

import com.trioguild.TrioGuildMod;
import com.trioguild.core.ModBridge;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.server.MinecraftServer;

/**
 * Feature module wiring TrioGuild's 3 Scaled Custom Bosses and Persistent Boss Gravestones.
 */
public class BossesModule implements TrioGuildMod.FeatureModule {
	@Override
	public void onInitialize() {
		// 1. Register Boss Summon Key factories
		BossItems.registerFactories();

		// 2. Register cross-module ModBridge handlers
		ModBridge.setBossNearQuery(BossManager::isAnyBossActiveNear);
		ModBridge.setBossActiveQuery(BossManager::isAnyBossActive);
		ModBridge.setBossSpawnHandler(BossManager::spawnBoss);
		ModBridge.setGravestoneListHandler(GravestoneManager::listGravestones);
		ModBridge.setGravestoneReturnHandler(GravestoneManager::returnGravestonesToPlayer);

		// 3. Wire Fabric gameplay events
		UseItemCallback.EVENT.register(BossManager::onUseItem);
		UseBlockCallback.EVENT.register(BossManager::onUseBlock);
		UseEntityCallback.EVENT.register(GravestoneManager::onUseEntity);

		ServerLivingEntityEvents.ALLOW_DAMAGE.register(BossManager::onAllowDamage);
		ServerLivingEntityEvents.ALLOW_DEATH.register(GravestoneManager::onAllowDeath);
		ServerLivingEntityEvents.AFTER_DEATH.register(BossManager::onAfterDeath);
	}

	@Override
	public void onServerStarted(MinecraftServer server) {
		BossManager.onServerStarted(server);
		GravestoneManager.onServerStarted(server);
	}

	@Override
	public void onServerStopping(MinecraftServer server) {
		BossManager.onServerStopping(server);
		GravestoneManager.onServerStopping(server);
	}

	@Override
	public void onServerTick(MinecraftServer server) {
		BossManager.tick(server);
		GravestoneManager.tick(server);
	}
}
