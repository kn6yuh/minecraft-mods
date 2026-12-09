package com.trioguild.gadgets;

import com.trioguild.TrioGuildMod;
import com.trioguild.core.CustomItems;
import com.trioguild.core.SafetyUtils;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.Set;

/**
 * TrioGuild Gadgets feature module: wires all 6 Mythic Relics and 6 Strict No-Death Prank Gadgets
 * into {@link TrioGuildMod} and Fabric server callbacks.
 */
public class GadgetsModule implements TrioGuildMod.FeatureModule {
	private boolean initialized = false;

	@Override
	public void onInitialize() {
		if (initialized) {
			return;
		}
		initialized = true;

		GadgetItems.registerAll();

		// Right-click in air / general item use
		UseItemCallback.EVENT.register((player, world, hand) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
				return InteractionResult.PASS;
			}
			ItemStack stack = serverPlayer.getItemInHand(hand);
			String customId = CustomItems.getCustomId(stack);
			if (customId == null) {
				return InteractionResult.PASS;
			}
			if (GadgetItems.isRelicId(customId)) {
				return RelicHandlers.handleUse(serverPlayer, hand, stack);
			}
			if (GadgetItems.isPrankId(customId)) {
				return PrankHandlers.handleUse(serverPlayer, hand, stack, null);
			}
			return InteractionResult.PASS;
		});

		// Right-click on a block: prevents placeable prank base items (TNT, Chest, Blue Ice) from ever placing blocks
		UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
				return InteractionResult.PASS;
			}
			ItemStack stack = serverPlayer.getItemInHand(hand);
			String customId = CustomItems.getCustomId(stack);
			if (customId == null || CustomItems.RELIC_VEIN_BREAKER.equals(customId)) {
				return InteractionResult.PASS;
			}
			Vec3 clickedSurface = Vec3.atBottomCenterOf(hitResult.getBlockPos().relative(hitResult.getDirection()));
			if (GadgetItems.isRelicId(customId)) {
				return RelicHandlers.handleUse(serverPlayer, hand, stack);
			}
			if (GadgetItems.isPrankId(customId)) {
				return PrankHandlers.handleUse(serverPlayer, hand, stack, clickedSurface);
			}
			return InteractionResult.PASS;
		});

		// Right-click on an entity: protects decoy/fake-TNT markers and lets pranks target clicked friends directly
		UseEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
				return InteractionResult.PASS;
			}
			Set<String> entityTags = entity.entityTags();
			// Always let Boss Gravestones and Chaos Supply Crates handle clicks first!
			if (entityTags.contains("trioguild_gravestone") || entityTags.contains("trioguild_supply_crate")) {
				return InteractionResult.PASS;
			}
			if (entityTags.contains(GadgetItems.TAG_DECOY_STAND) || entityTags.contains(GadgetItems.TAG_FAKE_TNT)) {
				return InteractionResult.CONSUME;
			}

			ItemStack stack = serverPlayer.getItemInHand(hand);
			String customId = CustomItems.getCustomId(stack);
			if (customId == null || CustomItems.RELIC_VEIN_BREAKER.equals(customId)) {
				return InteractionResult.PASS;
			}
			if (GadgetItems.isPrankId(customId)) {
				return PrankHandlers.handleUseOnEntity(serverPlayer, hand, stack, entity);
			}
			if (GadgetItems.isRelicId(customId)) {
				return RelicHandlers.handleUse(serverPlayer, hand, stack);
			}
			return InteractionResult.PASS;
		});

		// Vein-Breaker Pickaxe ore vein assist on block break
		PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
			if (world instanceof ServerLevel serverLevel && player instanceof ServerPlayer serverPlayer) {
				RelicHandlers.handleBlockBreak(serverLevel, serverPlayer, pos, state);
			}
		});

		// Ensure temporary Party Chickens drop zero items and zero XP if killed before their 20s timer
		ServerLivingEntityEvents.ALLOW_DEATH.register((entity, damageSource, damageAmount) -> {
			if (entity.entityTags().contains(GadgetItems.TAG_TEMP_CHICKEN)) {
				if (entity.level() instanceof ServerLevel serverLevel) {
					SafetyUtils.spawnParticles(serverLevel, ParticleTypes.POOF, entity.position().add(0, 0.35, 0), 6, 0.2, 0.2, 0.2, 0.04);
				}
				entity.discard();
				return false;
			}
			return true;
		});

		TrioGuildMod.LOGGER.info("TrioGuild GadgetsModule initialized (6 Relics + 6 Pranks).");
	}

	@Override
	public void onServerStarted(MinecraftServer server) {
		// Sweep any orphaned temporary entities left over if the previous session exited abruptly
		RelicHandlers.sweepOrphanedDecoys(server);
		PrankHandlers.sweepOrphanedPrankEntities(server);
	}

	@Override
	public void onServerTick(MinecraftServer server) {
		RelicHandlers.onServerTick(server);
		PrankHandlers.onServerTick(server);
	}

	@Override
	public void onServerStopping(MinecraftServer server) {
		RelicHandlers.cleanup(server);
		PrankHandlers.cleanup(server);
	}
}
