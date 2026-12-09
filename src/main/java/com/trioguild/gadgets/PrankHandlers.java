package com.trioguild.gadgets;

import com.trioguild.TrioGuildMod;
import com.trioguild.core.CustomItems;
import com.trioguild.core.GuildState;
import com.trioguild.core.ModBridge;
import com.trioguild.core.SafetyUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.chicken.Chicken;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Runtime handlers for all 6 Strict No-Death, 100% Build-Safe Prank Gadgets.
 *
 * <p>Absolute Safety Invariants:
 * <ul>
 *   <li>ZERO block breaking, placing, or fire grief.</li>
 *   <li>ZERO item loss or inventory modification of targets.</li>
 *   <li>NEVER lethal (0 damage; fall immunity granted before any hop, swap, launch, or slide).</li>
 *   <li>All destinations & slide steps validated with {@link SafetyUtils#isSafeLocation}.</li>
 * </ul>
 */
public final class PrankHandlers {
	private static final int CD_FAKE_CREEPER_TICKS = 300;    // 15s
	private static final int CD_SWAP_ROD_TICKS = 600;        // 30s
	private static final int CD_CHICKEN_EGG_TICKS = 400;     // 20s
	private static final int CD_SLIPPERY_BOOTS_TICKS = 500;  // 25s
	private static final int CD_FLOWER_TNT_TICKS = 400;      // 20s
	private static final int CD_MYSTERY_BOX_TICKS = 200;     // 10s

	private static final int CREEPER_TRAP_LIFETIME_TICKS = 6000; // 5 minutes
	private static final int CREEPER_HISS_DELAY_TICKS = 30;      // 1.5s suspense
	private static final double CREEPER_TRAP_TRIGGER_RADIUS = 3.0;
	private static final int MAX_CREEPER_TRAPS_PER_PLAYER = 3;

	private static final double SWAP_RANGE = 28.0;
	private static final double SLIPPERY_RANGE = 18.0;
	private static final int SLIPPERY_DURATION_TICKS = 200;      // 10s

	private static final int CHICKEN_COUNT = 10;
	private static final int CHICKEN_LIFETIME_TICKS = 400;       // 20s

	private static final int FLOWER_TNT_FUSE_TICKS = 60;         // 3s
	private static final double FLOWER_TNT_POP_RADIUS = 5.0;

	private static final Item[] DECORATIVE_FLOWERS = {
			Items.POPPY,
			Items.DANDELION,
			Items.PINK_TULIP,
			Items.CORNFLOWER,
			Items.ALLIUM,
			Items.OXEYE_DAISY
	};

	private static final Map<UUID, Map<String, Long>> COOLDOWNS = new ConcurrentHashMap<>();
	private static final Map<UUID, Long> LAST_USE_TICK = new ConcurrentHashMap<>();

	private static final List<CreeperTrap> PROXIMITY_TRAPS = new CopyOnWriteArrayList<>();
	private static final List<PendingCreeperPop> PENDING_CREEPER_POPS = new CopyOnWriteArrayList<>();
	private static final Map<UUID, TempChicken> TEMP_CHICKENS = new ConcurrentHashMap<>();
	private static final Map<UUID, SlipperyCurse> SLIPPERY_CURSES = new ConcurrentHashMap<>();
	private static final Map<UUID, ActiveFlowerTnt> ACTIVE_FLOWER_TNTS = new ConcurrentHashMap<>();

	private record CreeperTrap(
			UUID trapId,
			UUID placerUuid,
			String placerName,
			ResourceKey<Level> dimension,
			Vec3 pos,
			long expiresTick
	) {
	}

	private record PendingCreeperPop(
			UUID victimUuid,
			String placerName,
			long popTick
	) {
	}

	private record TempChicken(
			UUID entityUuid,
			ResourceKey<Level> dimension,
			long expiresTick
	) {
	}

	private record SlipperyCurse(
			UUID victimUuid,
			long expiresTick
	) {
	}

	private record ActiveFlowerTnt(
			UUID standUuid,
			String placerName,
			ResourceKey<Level> dimension,
			Vec3 pos,
			long spawnTick,
			long detonateTick
	) {
	}

	private PrankHandlers() {
	}

	// =========================================================================
	// Entry Points
	// =========================================================================

	public static InteractionResult handleUse(
			ServerPlayer player,
			InteractionHand hand,
			ItemStack stack,
			@Nullable Vec3 clickedPos
	) {
		return dispatchUse(player, hand, stack, null, clickedPos);
	}

	public static InteractionResult handleUseOnEntity(
			ServerPlayer player,
			InteractionHand hand,
			ItemStack stack,
			Entity targetEntity
	) {
		return dispatchUse(player, hand, stack, targetEntity, targetEntity != null ? targetEntity.position() : null);
	}

	private static InteractionResult dispatchUse(
			ServerPlayer player,
			InteractionHand hand,
			ItemStack stack,
			@Nullable Entity directTarget,
			@Nullable Vec3 clickedPos
	) {
		String customId = CustomItems.getCustomId(stack);
		if (customId == null || !GadgetItems.isPrankId(customId)) {
			return InteractionResult.PASS;
		}

		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return InteractionResult.PASS;
		}
		long now = server.getTickCount();
		Long lastTick = LAST_USE_TICK.get(player.getUUID());
		if (lastTick != null && lastTick == now) {
			return InteractionResult.SUCCESS;
		}
		LAST_USE_TICK.put(player.getUUID(), now);

		return switch (customId) {
			case CustomItems.PRANK_FAKE_CREEPER -> handleFakeCreeper(player, stack, server, directTarget, clickedPos);
			case CustomItems.PRANK_SWAP_ROD -> handleSwapRod(player, stack, server, directTarget);
			case CustomItems.PRANK_CHICKEN_EGG -> handleChickenEgg(player, stack, server, directTarget, clickedPos);
			case CustomItems.PRANK_SLIPPERY_BOOTS -> handleSlipperyBoots(player, stack, server, directTarget);
			case CustomItems.PRANK_FLOWER_TNT -> handleFlowerTnt(player, stack, server, clickedPos);
			case CustomItems.PRANK_MYSTERY_BOX -> handleMysteryBox(player, stack, server);
			default -> InteractionResult.PASS;
		};
	}

	// =========================================================================
	// 1. Fake Creeper Hiss Trap (prank_fake_creeper)
	// =========================================================================

	private static InteractionResult handleFakeCreeper(
			ServerPlayer player,
			ItemStack stack,
			MinecraftServer server,
			@Nullable Entity directTarget,
			@Nullable Vec3 clickedPos
	) {
		if (isOnCooldown(player, server, CustomItems.PRANK_FAKE_CREEPER)) {
			return InteractionResult.SUCCESS;
		}

		ServerLevel level = player.level();
		long now = server.getTickCount();

		// Sneak+Right-Click near a friend (or clicking directly on a friend) triggers an instant 1.5s hiss!
		ServerPlayer instantVictim = null;
		if (directTarget instanceof ServerPlayer targetPlayer && !targetPlayer.getUUID().equals(player.getUUID())
				&& targetPlayer.isAlive() && !targetPlayer.isSpectator()) {
			instantVictim = targetPlayer;
		} else if (player.isShiftKeyDown()) {
			instantVictim = findTargetPlayer(player, 12.0);
		}

		if (instantVictim != null) {
			startCreeperHiss(instantVictim, player.getScoreboardName(), now);
			SafetyUtils.sendActionBar(
					player,
					"💣 *Tsssss...* Fake Creeper triggered behind " + instantVictim.getScoreboardName() + "!",
					ChatFormatting.GREEN
			);
			finishPrankUse(player, stack, server, CustomItems.PRANK_FAKE_CREEPER, CD_FAKE_CREEPER_TICKS);
			return InteractionResult.SUCCESS;
		}

		// Otherwise plant an invisible proximity trap (max 3 per player, 5-minute expiry)
		enforceMaxTrapsForPlacer(player.getUUID());
		Vec3 trapPos = clickedPos != null && clickedPos.distanceToSqr(player.position()) <= 36.0
				? clickedPos
				: player.position();

		PROXIMITY_TRAPS.add(new CreeperTrap(
				UUID.randomUUID(),
				player.getUUID(),
				player.getScoreboardName(),
				level.dimension(),
				trapPos,
				now + CREEPER_TRAP_LIFETIME_TICKS
		));

		SafetyUtils.spawnParticles(level, ParticleTypes.SMOKE, trapPos.add(0, 0.25, 0), 6, 0.2, 0.1, 0.2, 0.01);
		SafetyUtils.playSoundToPlayer(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.65f, 1.3f);
		SafetyUtils.sendActionBar(
				player,
				"💣 Invisible Fake Creeper trap armed! (5 min, triggers within 3 blocks)",
				ChatFormatting.GREEN
		);

		finishPrankUse(player, stack, server, CustomItems.PRANK_FAKE_CREEPER, CD_FAKE_CREEPER_TICKS);
		return InteractionResult.SUCCESS;
	}

	private static void enforceMaxTrapsForPlacer(UUID placerUuid) {
		List<CreeperTrap> owned = new ArrayList<>();
		for (CreeperTrap trap : PROXIMITY_TRAPS) {
			if (trap.placerUuid().equals(placerUuid)) {
				owned.add(trap);
			}
		}
		while (owned.size() >= MAX_CREEPER_TRAPS_PER_PLAYER) {
			CreeperTrap oldest = owned.remove(0);
			PROXIMITY_TRAPS.remove(oldest);
		}
	}

	private static void startCreeperHiss(ServerPlayer victim, String placerName, long now) {
		ServerLevel level = victim.level();
		Vec3 behind = victim.position().subtract(victim.getLookAngle().normalize().scale(1.4)).add(0, 0.8, 0);
		SafetyUtils.playSoundAt(level, behind, SoundEvents.CREEPER_PRIMED, SoundSource.HOSTILE, 1.0f, 1.0f);
		SafetyUtils.spawnParticles(level, ParticleTypes.SMOKE, behind, 8, 0.25, 0.3, 0.25, 0.02);
		PENDING_CREEPER_POPS.add(new PendingCreeperPop(victim.getUUID(), placerName, now + CREEPER_HISS_DELAY_TICKS));
	}

	private static void tickCreeperTraps(MinecraftServer server, long now) {
		if (!PROXIMITY_TRAPS.isEmpty() && now % 4 == 0) {
			double triggerDistSqr = CREEPER_TRAP_TRIGGER_RADIUS * CREEPER_TRAP_TRIGGER_RADIUS;
			Iterator<CreeperTrap> it = PROXIMITY_TRAPS.iterator();
			while (it.hasNext()) {
				CreeperTrap trap = it.next();
				if (now >= trap.expiresTick()) {
					PROXIMITY_TRAPS.remove(trap);
					continue;
				}
				ServerLevel level = server.getLevel(trap.dimension());
				if (level == null) {
					PROXIMITY_TRAPS.remove(trap);
					continue;
				}
				for (ServerPlayer candidate : level.players()) {
					if (!candidate.isAlive() || candidate.isSpectator()) {
						continue;
					}
					if (candidate.getUUID().equals(trap.placerUuid())) {
						continue;
					}
					if (candidate.position().distanceToSqr(trap.pos()) <= triggerDistSqr) {
						PROXIMITY_TRAPS.remove(trap);
						startCreeperHiss(candidate, trap.placerName(), now);
						break;
					}
				}
			}
		}

		if (!PENDING_CREEPER_POPS.isEmpty()) {
			for (PendingCreeperPop pending : PENDING_CREEPER_POPS) {
				if (now < pending.popTick()) {
					continue;
				}
				PENDING_CREEPER_POPS.remove(pending);
				ServerPlayer victim = server.getPlayerList().getPlayer(pending.victimUuid());
				if (victim == null || !victim.isAlive() || victim.isSpectator()) {
					continue;
				}

				ServerLevel level = victim.level();
				Vec3 pos = victim.position().add(0, 0.8, 0);

				// 100% harmless confetti explosion: 0 damage, 0 block breaking, guaranteed fall immunity!
				SafetyUtils.playSoundAt(level, pos, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.9f, 1.05f);
				SafetyUtils.playSoundAt(level, pos, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 0.85f, 1.2f);
				SafetyUtils.spawnParticles(level, ParticleTypes.EXPLOSION_EMITTER, pos, 1, 0.0, 0.0, 0.0, 0.0);
				SafetyUtils.spawnParticles(level, ParticleTypes.FIREWORK, pos, 28, 0.6, 0.6, 0.6, 0.18);
				SafetyUtils.spawnParticles(level, ParticleTypes.HEART, pos.add(0, 0.4, 0), 14, 0.6, 0.5, 0.6, 0.05);

				SafetyUtils.applySafeVelocity(victim, new Vec3(0.0, 0.45, 0.0), 80);
				SafetyUtils.sendActionBar(victim, "💥 GOTCHA! It was a Fake Creeper!", ChatFormatting.YELLOW);
				SafetyUtils.broadcastPrefixed(
						server,
						"💥 GOTCHA! " + pending.placerName() + " tricked " + victim.getScoreboardName() + " with a Fake Creeper!",
						ChatFormatting.GREEN
				);
			}
		}
	}

	// =========================================================================
	// 2. Swap-o-Matic Rod (prank_swap_rod)
	// =========================================================================

	private static InteractionResult handleSwapRod(
			ServerPlayer player,
			ItemStack stack,
			MinecraftServer server,
			@Nullable Entity directTarget
	) {
		if (isOnCooldown(player, server, CustomItems.PRANK_SWAP_ROD)) {
			return InteractionResult.SUCCESS;
		}

		ServerPlayer target = null;
		if (directTarget instanceof ServerPlayer targetPlayer && !targetPlayer.getUUID().equals(player.getUUID())
				&& targetPlayer.isAlive() && !targetPlayer.isSpectator()) {
			target = targetPlayer;
		} else {
			target = findTargetPlayer(player, SWAP_RANGE);
		}

		if (target == null) {
			SafetyUtils.sendActionBar(player, "🔄 No friend within 28 blocks to swap with!", ChatFormatting.YELLOW);
			SafetyUtils.playSoundToPlayer(player, SoundEvents.VILLAGER_NO, 0.6f, 1.1f);
			return InteractionResult.SUCCESS;
		}

		ServerLevel level = player.level();
		if (target.level() != level) {
			SafetyUtils.sendActionBar(player, "🔄 Your friend must be in the same dimension to swap!", ChatFormatting.YELLOW);
			return InteractionResult.SUCCESS;
		}

		Vec3 posA = player.position();
		Vec3 posB = target.position();
		BlockPos blockA = BlockPos.containing(posA.x, posA.y, posA.z);
		BlockPos blockB = BlockPos.containing(posB.x, posB.y, posB.z);

		// Strict No-Death invariant: BOTH spots must be verified safe!
		if (!SafetyUtils.isSafeLocation(level, blockA) || !SafetyUtils.isSafeLocation(level, blockB)) {
			SafetyUtils.sendActionBar(
					player,
					"🛡 Swap blocked — one spot isn't safe (lava/void/hazard protection)!",
					ChatFormatting.RED
			);
			SafetyUtils.playSoundToPlayer(player, SoundEvents.VILLAGER_NO, 0.7f, 1.0f);
			return InteractionResult.SUCCESS;
		}

		float yawA = player.getYRot();
		float pitchA = player.getXRot();
		float yawB = target.getYRot();
		float pitchB = target.getXRot();

		// Grant 5s fall immunity to BOTH players before teleporting
		SafetyUtils.grantFallImmunity(player, 100);
		SafetyUtils.grantFallImmunity(target, 100);

		player.teleportTo(level, posB.x, posB.y, posB.z, Set.of(), yawB, pitchB, false);
		target.teleportTo(level, posA.x, posA.y, posA.z, Set.of(), yawA, pitchA, false);

		SafetyUtils.playSoundAt(level, posA, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.95f, 1.1f);
		SafetyUtils.playSoundAt(level, posB, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.95f, 1.1f);
		SafetyUtils.spawnParticles(level, ParticleTypes.PORTAL, posA.add(0, 1.0, 0), 34, 0.45, 0.75, 0.45, 0.15);
		SafetyUtils.spawnParticles(level, ParticleTypes.PORTAL, posB.add(0, 1.0, 0), 34, 0.45, 0.75, 0.45, 0.15);

		SafetyUtils.sendActionBar(player, "🔄 SWAPPED places with " + target.getScoreboardName() + "!", ChatFormatting.GOLD);
		SafetyUtils.sendActionBar(target, "🔄 SWAPPED places with " + player.getScoreboardName() + "!", ChatFormatting.GOLD);
		SafetyUtils.broadcastPrefixed(
				server,
				"🔄 SWAPPED! " + player.getScoreboardName() + " and " + target.getScoreboardName() + " mysteriously traded shoes!",
				ChatFormatting.GOLD
		);

		finishPrankUse(player, stack, server, CustomItems.PRANK_SWAP_ROD, CD_SWAP_ROD_TICKS);
		return InteractionResult.SUCCESS;
	}

	// =========================================================================
	// 3. Chicken-Splosion Egg (prank_chicken_egg)
	// =========================================================================

	private static InteractionResult handleChickenEgg(
			ServerPlayer player,
			ItemStack stack,
			MinecraftServer server,
			@Nullable Entity directTarget,
			@Nullable Vec3 clickedPos
	) {
		if (isOnCooldown(player, server, CustomItems.PRANK_CHICKEN_EGG)) {
			return InteractionResult.SUCCESS;
		}

		ServerLevel level = player.level();
		Vec3 spawnCenter = resolveAimLocation(player, directTarget, clickedPos, 20.0);

		int spawned = spawnPartyChickens(level, server, spawnCenter, CHICKEN_COUNT);
		if (spawned <= 0) {
			SafetyUtils.sendActionBar(player, "🐔 Could not find room for Party Chickens here!", ChatFormatting.YELLOW);
			return InteractionResult.SUCCESS;
		}

		SafetyUtils.spawnParticles(level, ParticleTypes.FIREWORK, spawnCenter.add(0, 0.8, 0), 26, 0.7, 0.6, 0.7, 0.16);
		SafetyUtils.spawnParticles(level, ParticleTypes.HEART, spawnCenter.add(0, 1.0, 0), 14, 0.6, 0.5, 0.6, 0.05);
		SafetyUtils.spawnParticles(level, ParticleTypes.CLOUD, spawnCenter.add(0, 0.5, 0), 18, 0.6, 0.4, 0.6, 0.08);

		SafetyUtils.playSoundAt(level, spawnCenter, SoundEvents.CHICKEN_AMBIENT_BABY.value(), SoundSource.NEUTRAL, 1.0f, 0.9f);
		SafetyUtils.playSoundAt(level, spawnCenter, SoundEvents.CHICKEN_AMBIENT_BABY.value(), SoundSource.NEUTRAL, 1.0f, 1.25f);
		SafetyUtils.playSoundAt(level, spawnCenter, SoundEvents.CHICKEN_EGG, SoundSource.NEUTRAL, 0.9f, 1.0f);
		SafetyUtils.playSoundAt(level, spawnCenter, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 0.7f, 1.3f);

		SafetyUtils.sendActionBar(player, "🐔 BAWK! Unleashed " + spawned + " Party Chickens (20s)!", ChatFormatting.YELLOW);
		SafetyUtils.broadcastPrefixed(
				server,
				"🐔 BAWK! " + player.getScoreboardName() + " triggered a Chicken-Splosion!",
				ChatFormatting.YELLOW
		);

		finishPrankUse(player, stack, server, CustomItems.PRANK_CHICKEN_EGG, CD_CHICKEN_EGG_TICKS);
		return InteractionResult.SUCCESS;
	}

	/**
	 * Spawns {@code count} harmless glowing temporary chickens that vanish cleanly after 20 seconds with zero drops.
	 */
	public static int spawnPartyChickens(ServerLevel level, MinecraftServer server, Vec3 center, int count) {
		RandomSource random = level.getRandom();
		long expiresTick = server.getTickCount() + CHICKEN_LIFETIME_TICKS;
		int spawned = 0;

		for (int i = 0; i < count; i++) {
			Chicken chicken = EntityTypes.CHICKEN.create(level, EntitySpawnReason.TRIGGERED);
			if (chicken == null) {
				continue;
			}
			double ox = (random.nextDouble() - 0.5) * 1.4;
			double oz = (random.nextDouble() - 0.5) * 1.4;
			chicken.setPos(center.x + ox, center.y + 0.35, center.z + oz);
			chicken.setGlowingTag(true);
			chicken.setCustomName(CustomItems.plainText("🐔 Party Clucker", ChatFormatting.YELLOW, ChatFormatting.BOLD));
			chicken.setCustomNameVisible(true);
			chicken.addTag(GadgetItems.TAG_TEMP_CHICKEN);
			chicken.eggTime = Integer.MAX_VALUE / 2;
			chicken.setAge(6000); // Cannot breed during its 20s party

			double vx = (random.nextDouble() - 0.5) * 0.45;
			double vy = 0.25 + random.nextDouble() * 0.25;
			double vz = (random.nextDouble() - 0.5) * 0.45;
			chicken.setDeltaMovement(vx, vy, vz);

			if (level.addFreshEntity(chicken)) {
				TEMP_CHICKENS.put(chicken.getUUID(), new TempChicken(chicken.getUUID(), level.dimension(), expiresTick));
				spawned++;
			}
		}
		return spawned;
	}

	private static void tickTempChickens(MinecraftServer server, long now) {
		if (TEMP_CHICKENS.isEmpty()) {
			return;
		}
		Iterator<Map.Entry<UUID, TempChicken>> it = TEMP_CHICKENS.entrySet().iterator();
		while (it.hasNext()) {
			TempChicken entry = it.next().getValue();
			ServerLevel level = server.getLevel(entry.dimension());
			if (level == null) {
				it.remove();
				continue;
			}
			Entity entity = level.getEntity(entry.entityUuid());
			if (entity == null || entity.isRemoved()) {
				it.remove();
				continue;
			}
			if (now >= entry.expiresTick()) {
				SafetyUtils.spawnParticles(level, ParticleTypes.POOF, entity.position().add(0, 0.35, 0), 6, 0.2, 0.2, 0.2, 0.04);
				entity.discard();
				it.remove();
			}
		}
	}

	// =========================================================================
	// 4. Slippery Boots Curse (prank_slippery_boots)
	// =========================================================================

	private static InteractionResult handleSlipperyBoots(
			ServerPlayer player,
			ItemStack stack,
			MinecraftServer server,
			@Nullable Entity directTarget
	) {
		if (isOnCooldown(player, server, CustomItems.PRANK_SLIPPERY_BOOTS)) {
			return InteractionResult.SUCCESS;
		}

		ServerPlayer target = null;
		if (directTarget instanceof ServerPlayer targetPlayer && !targetPlayer.getUUID().equals(player.getUUID())
				&& targetPlayer.isAlive() && !targetPlayer.isSpectator()) {
			target = targetPlayer;
		} else {
			target = findTargetPlayer(player, SLIPPERY_RANGE);
		}
		// Allow targeting self when solo (great for testing or silly self-skating!)
		boolean selfTarget = false;
		if (target == null) {
			target = player;
			selfTarget = true;
		}

		long expiresTick = server.getTickCount() + SLIPPERY_DURATION_TICKS;
		SLIPPERY_CURSES.put(target.getUUID(), new SlipperyCurse(target.getUUID(), expiresTick));

		// Speed II + guaranteed fall immunity for the whole duration + buffer
		target.addEffect(new MobEffectInstance(MobEffects.SPEED, SLIPPERY_DURATION_TICKS, 1, false, true, true));
		SafetyUtils.grantFallImmunity(target, SLIPPERY_DURATION_TICKS + 60);

		ServerLevel targetLevel = target.level();
		SafetyUtils.spawnParticles(targetLevel, ParticleTypes.SNOWFLAKE, target.position().add(0, 0.4, 0), 24, 0.5, 0.4, 0.5, 0.06);
		SafetyUtils.playSoundAt(targetLevel, target.position(), SoundEvents.GLASS_STEP, SoundSource.PLAYERS, 0.9f, 1.4f);
		SafetyUtils.playSoundAt(targetLevel, target.position(), SoundEvents.SNOW_STEP, SoundSource.PLAYERS, 0.9f, 1.2f);

		if (selfTarget) {
			SafetyUtils.sendActionBar(player, "🧊 Oops! You buttered your own boots for 10s!", ChatFormatting.AQUA);
		} else {
			SafetyUtils.sendActionBar(player, "🧊 Buttered " + target.getScoreboardName() + "'s boots for 10s!", ChatFormatting.AQUA);
			SafetyUtils.sendActionBar(target, "🧊 " + player.getScoreboardName() + " buttered your boots! (10s)", ChatFormatting.AQUA);
			SafetyUtils.broadcastPrefixed(
					server,
					"🧊 WHOA! " + player.getScoreboardName() + " cursed " + target.getScoreboardName() + " with Slippery Boots!",
					ChatFormatting.AQUA
			);
		}

		finishPrankUse(player, stack, server, CustomItems.PRANK_SLIPPERY_BOOTS, CD_SLIPPERY_BOOTS_TICKS);
		return InteractionResult.SUCCESS;
	}

	private static void tickSlipperyCurses(MinecraftServer server, long now) {
		if (SLIPPERY_CURSES.isEmpty() || now % 4 != 0) {
			return;
		}
		Iterator<Map.Entry<UUID, SlipperyCurse>> it = SLIPPERY_CURSES.entrySet().iterator();
		while (it.hasNext()) {
			SlipperyCurse curse = it.next().getValue();
			if (now >= curse.expiresTick()) {
				it.remove();
				continue;
			}
			ServerPlayer victim = server.getPlayerList().getPlayer(curse.victimUuid());
			if (victim == null || !victim.isAlive() || victim.isSpectator()) {
				it.remove();
				continue;
			}

			ServerLevel level = victim.level();
			SafetyUtils.grantFallImmunity(victim, 60);
			SafetyUtils.spawnParticles(level, ParticleTypes.SNOWFLAKE, victim.position().add(0, 0.15, 0), 6, 0.3, 0.08, 0.3, 0.02);

			if (!victim.onGround() || victim.isInWater()) {
				continue;
			}

			Vec3 currentVel = victim.getDeltaMovement();
			Vec3 horizDir = new Vec3(currentVel.x, 0.0, currentVel.z);
			if (horizDir.lengthSqr() > 0.0025) {
				horizDir = horizDir.normalize();
			} else {
				Vec3 look = victim.getLookAngle();
				horizDir = new Vec3(look.x, 0.0, look.z);
				if (horizDir.lengthSqr() > 0.001) {
					horizDir = horizDir.normalize();
				} else {
					continue;
				}
			}

			// Cliff & hazard safety: only glide forward if 1.5 and 2.3 blocks ahead are safe!
			Vec3 step1 = victim.position().add(horizDir.scale(1.4));
			Vec3 step2 = victim.position().add(horizDir.scale(2.3));
			BlockPos pos1 = BlockPos.containing(step1.x, step1.y, step1.z);
			BlockPos pos2 = BlockPos.containing(step2.x, step2.y, step2.z);
			if (!SafetyUtils.isSafeLocation(level, pos1) || !SafetyUtils.isSafeLocation(level, pos2)) {
				continue;
			}

			double newVx = clamp(currentVel.x + horizDir.x * 0.15, -0.55, 0.55);
			double newVz = clamp(currentVel.z + horizDir.z * 0.15, -0.55, 0.55);
			double newVy = currentVel.y;

			// Playful mini-hop every ~20 ticks
			if (now % 20 == 0) {
				newVy = Math.max(newVy, 0.28);
				SafetyUtils.playSoundAt(level, victim.position(), SoundEvents.SLIME_JUMP, SoundSource.PLAYERS, 0.35f, 1.5f);
			} else if (now % 12 == 0) {
				SafetyUtils.playSoundAt(level, victim.position(), SoundEvents.GLASS_STEP, SoundSource.PLAYERS, 0.45f, 1.35f);
			}

			SafetyUtils.applySafeVelocity(victim, new Vec3(newVx, newVy, newVz), 80);
		}
	}

	// =========================================================================
	// 5. Flower-Bomb TNT (prank_flower_tnt)
	// =========================================================================

	private static InteractionResult handleFlowerTnt(
			ServerPlayer player,
			ItemStack stack,
			MinecraftServer server,
			@Nullable Vec3 clickedPos
	) {
		if (isOnCooldown(player, server, CustomItems.PRANK_FLOWER_TNT)) {
			return InteractionResult.SUCCESS;
		}

		ServerLevel level = player.level();
		Vec3 spawnPos;
		if (clickedPos != null && clickedPos.distanceToSqr(player.position()) <= 36.0) {
			spawnPos = clickedPos;
		} else {
			Vec3 ahead = player.position().add(player.getLookAngle().multiply(1.8, 0.0, 1.8));
			spawnPos = new Vec3(ahead.x, player.getY(), ahead.z);
		}

		// Spawn harmless fake TNT marker ArmorStand (ZERO block edits!)
		ArmorStand marker = new ArmorStand(level, spawnPos.x, spawnPos.y - 1.15, spawnPos.z);
		marker.setInvisible(true);
		marker.setInvulnerable(true);
		marker.setNoGravity(true);
		marker.setGlowingTag(true);
		marker.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.TNT));
		marker.setCustomName(CustomItems.plainText("💣 TNT (3...)", ChatFormatting.RED, ChatFormatting.BOLD));
		marker.setCustomNameVisible(true);
		marker.addTag(GadgetItems.TAG_FAKE_TNT);

		level.addFreshEntity(marker);

		long now = server.getTickCount();
		ACTIVE_FLOWER_TNTS.put(marker.getUUID(), new ActiveFlowerTnt(
				marker.getUUID(),
				player.getScoreboardName(),
				level.dimension(),
				spawnPos,
				now,
				now + FLOWER_TNT_FUSE_TICKS
		));

		SafetyUtils.playSoundAt(level, spawnPos, SoundEvents.TNT_PRIMED, SoundSource.BLOCKS, 1.0f, 1.0f);
		SafetyUtils.spawnParticles(level, ParticleTypes.SMOKE, spawnPos.add(0, 0.6, 0), 12, 0.25, 0.25, 0.25, 0.03);
		SafetyUtils.sendActionBar(player, "🌸 Flower-Bomb TNT lit! (3s countdown — 100% build-safe!)", ChatFormatting.LIGHT_PURPLE);

		finishPrankUse(player, stack, server, CustomItems.PRANK_FLOWER_TNT, CD_FLOWER_TNT_TICKS);
		return InteractionResult.SUCCESS;
	}

	private static void tickFlowerTnts(MinecraftServer server, long now) {
		if (ACTIVE_FLOWER_TNTS.isEmpty()) {
			return;
		}
		Iterator<Map.Entry<UUID, ActiveFlowerTnt>> it = ACTIVE_FLOWER_TNTS.entrySet().iterator();
		while (it.hasNext()) {
			ActiveFlowerTnt entry = it.next().getValue();
			ServerLevel level = server.getLevel(entry.dimension());
			if (level == null) {
				it.remove();
				continue;
			}
			Entity entity = level.getEntity(entry.standUuid());
			if (!(entity instanceof ArmorStand marker) || marker.isRemoved()) {
				it.remove();
				continue;
			}

			long remaining = entry.detonateTick() - now;
			if (remaining > 0) {
				if (remaining == 40) {
					marker.setCustomName(CustomItems.plainText("💣 TNT (2...)", ChatFormatting.GOLD, ChatFormatting.BOLD));
					SafetyUtils.playSoundAt(level, entry.pos(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.7f, 1.2f);
				} else if (remaining == 20) {
					marker.setCustomName(CustomItems.plainText("💣 TNT (1!)", ChatFormatting.YELLOW, ChatFormatting.BOLD));
					SafetyUtils.playSoundAt(level, entry.pos(), SoundEvents.UI_BUTTON_CLICK.value(), SoundSource.BLOCKS, 0.8f, 1.5f);
				}
				if (now % 5 == 0) {
					SafetyUtils.spawnParticles(level, ParticleTypes.SMOKE, entry.pos().add(0, 0.8, 0), 5, 0.15, 0.2, 0.15, 0.02);
					SafetyUtils.spawnParticles(level, ParticleTypes.FLAME, entry.pos().add(0, 0.9, 0), 2, 0.1, 0.1, 0.1, 0.01);
				}
				continue;
			}

			// Detonate harmlessly: ZERO block damage, ZERO explosion damage!
			marker.discard();
			it.remove();

			Vec3 boomPos = entry.pos().add(0, 0.6, 0);
			SafetyUtils.playSoundAt(level, boomPos, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.85f, 1.2f);
			SafetyUtils.playSoundAt(level, boomPos, SoundEvents.FIREWORK_ROCKET_BLAST, SoundSource.PLAYERS, 1.0f, 1.1f);
			SafetyUtils.playSoundAt(level, boomPos, SoundEvents.FIREWORK_ROCKET_TWINKLE, SoundSource.PLAYERS, 0.85f, 1.25f);

			SafetyUtils.spawnParticles(level, ParticleTypes.CHERRY_LEAVES, boomPos, 42, 1.2, 0.9, 1.2, 0.08);
			SafetyUtils.spawnParticles(level, ParticleTypes.HAPPY_VILLAGER, boomPos, 35, 1.3, 0.8, 1.3, 0.1);
			SafetyUtils.spawnParticles(level, ParticleTypes.HEART, boomPos.add(0, 0.4, 0), 20, 1.0, 0.7, 1.0, 0.05);
			SafetyUtils.spawnParticles(level, ParticleTypes.FIREWORK, boomPos, 30, 0.9, 0.8, 0.9, 0.2);

			// Harmless knockback pop to nearby players with 6s fall immunity
			double popRadiusSqr = FLOWER_TNT_POP_RADIUS * FLOWER_TNT_POP_RADIUS;
			for (ServerPlayer nearby : level.players()) {
				if (!nearby.isAlive() || nearby.isSpectator()) {
					continue;
				}
				if (nearby.position().distanceToSqr(entry.pos()) <= popRadiusSqr) {
					Vec3 away = nearby.position().subtract(entry.pos());
					Vec3 horiz = new Vec3(away.x, 0.0, away.z);
					horiz = horiz.lengthSqr() > 0.01 ? horiz.normalize().scale(0.4) : Vec3.ZERO;
					SafetyUtils.applySafeVelocity(nearby, new Vec3(horiz.x, 0.58, horiz.z), 120);
					SafetyUtils.sendActionBar(nearby, "🌸 BOOM! You got showered in flowers!", ChatFormatting.LIGHT_PURPLE);
				}
			}

			// Scatter 8 harmless decorative flower items as a cheerful gift
			RandomSource random = level.getRandom();
			for (int i = 0; i < 8; i++) {
				Item flower = DECORATIVE_FLOWERS[random.nextInt(DECORATIVE_FLOWERS.length)];
				ItemEntity drop = new ItemEntity(level, boomPos.x, boomPos.y, boomPos.z, new ItemStack(flower));
				drop.setDeltaMovement(
						(random.nextDouble() - 0.5) * 0.42,
						0.32 + random.nextDouble() * 0.22,
						(random.nextDouble() - 0.5) * 0.42
				);
				drop.setPickUpDelay(15);
				level.addFreshEntity(drop);
			}

			SafetyUtils.broadcastPrefixed(
					server,
					"🌸 BOOM! " + entry.placerName() + "'s Flower-Bomb TNT erupted in petals!",
					ChatFormatting.LIGHT_PURPLE
			);
		}
	}

	// =========================================================================
	// 6. Mystery Prank Box (prank_mystery_box)
	// =========================================================================

	private static InteractionResult handleMysteryBox(
			ServerPlayer player,
			ItemStack stack,
			MinecraftServer server
	) {
		if (isOnCooldown(player, server, CustomItems.PRANK_MYSTERY_BOX)) {
			return InteractionResult.SUCCESS;
		}

		ServerLevel level = player.level();
		RandomSource random = level.getRandom();
		Vec3 pos = player.position().add(0, 1.0, 0);

		// Consume box first so giveOrDrop can reuse the freed slot if inventory was full
		finishPrankUse(player, stack, server, CustomItems.PRANK_MYSTERY_BOX, CD_MYSTERY_BOX_TICKS);

		// Celebratory fanfare + confetti
		SafetyUtils.playSoundAt(level, pos, SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 0.85f, 1.2f);
		SafetyUtils.playSoundAt(level, pos, SoundEvents.FIREWORK_ROCKET_TWINKLE, SoundSource.PLAYERS, 0.8f, 1.25f);
		SafetyUtils.spawnParticles(level, ParticleTypes.FIREWORK, pos, 28, 0.6, 0.7, 0.6, 0.16);
		SafetyUtils.spawnParticles(level, ParticleTypes.TOTEM_OF_UNDYING, pos, 18, 0.5, 0.6, 0.5, 0.14);
		SafetyUtils.spawnParticles(level, ParticleTypes.NOTE, pos.add(0, 0.5, 0), 8, 0.5, 0.3, 0.5, 0.5);

		// Always award 1 random Prank Gadget via ModBridge
		ItemStack prankGift = ModBridge.createRandomPrankItem(random);
		if (prankGift.isEmpty()) {
			prankGift = GadgetItems.createFlowerTnt();
		}
		CustomItems.giveOrDrop(player, prankGift);

		// Plus 1 random harmless silly surprise!
		int roll = random.nextInt(4);
		switch (roll) {
			case 0 -> {
				GuildState.get(server).addCoins(player.getUUID(), 10);
				SafetyUtils.playSoundToPlayer(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.9f, 1.35f);
				SafetyUtils.sendPrefixedChat(
						player,
						"🎁 Mystery Prank Box! You unboxed a prank gadget + 10 bonus Guild Coins!",
						ChatFormatting.GOLD
				);
			}
			case 1 -> {
				player.addEffect(new MobEffectInstance(MobEffects.GLOWING, 160, 0, false, true, true));
				SafetyUtils.playSoundAt(level, pos, SoundEvents.NOTE_BLOCK_PLING.value(), SoundSource.PLAYERS, 0.9f, 1.5f);
				SafetyUtils.spawnParticles(level, ParticleTypes.HEART, pos.add(0, 0.4, 0), 14, 0.6, 0.5, 0.6, 0.04);
				SafetyUtils.sendPrefixedChat(
						player,
						"🎁 Mystery Prank Box! You unboxed a prank gadget + Rainbow Sparkle Glow (8s)!",
						ChatFormatting.LIGHT_PURPLE
				);
			}
			case 2 -> {
				player.addEffect(new MobEffectInstance(MobEffects.JUMP_BOOST, 200, 2, false, true, true));
				SafetyUtils.applySafeVelocity(player, new Vec3(0.0, 0.55, 0.0), 220);
				SafetyUtils.playSoundAt(level, pos, SoundEvents.SLIME_JUMP, SoundSource.PLAYERS, 0.85f, 1.1f);
				SafetyUtils.sendPrefixedChat(
						player,
						"🎁 Mystery Prank Box! You unboxed a prank gadget + Super Boing Jump Boost (10s)!",
						ChatFormatting.GREEN
				);
			}
			default -> {
				spawnPartyChickens(level, server, player.position(), 4);
				SafetyUtils.playSoundAt(level, pos, SoundEvents.CHICKEN_AMBIENT_BABY.value(), SoundSource.NEUTRAL, 1.0f, 1.1f);
				SafetyUtils.sendPrefixedChat(
						player,
						"🎁 Mystery Prank Box! You unboxed a prank gadget + a Surprise Mini Chicken Party!",
						ChatFormatting.YELLOW
				);
				SafetyUtils.broadcastPrefixed(
						server,
						"🎁 " + player.getScoreboardName() + "'s Mystery Prank Box popped open a mini chicken party!",
						ChatFormatting.YELLOW
				);
			}
		}

		SafetyUtils.sendActionBar(player, "🎁 Mystery Prank Box opened!", ChatFormatting.GOLD);
		return InteractionResult.SUCCESS;
	}

	// =========================================================================
	// Tick & Cleanup
	// =========================================================================

	public static void onServerTick(MinecraftServer server) {
		long now = server.getTickCount();
		tickCreeperTraps(server, now);
		tickTempChickens(server, now);
		tickSlipperyCurses(server, now);
		tickFlowerTnts(server, now);
	}

	public static void cleanup(MinecraftServer server) {
		if (server != null) {
			for (TempChicken entry : TEMP_CHICKENS.values()) {
				ServerLevel level = server.getLevel(entry.dimension());
				if (level != null) {
					Entity entity = level.getEntity(entry.entityUuid());
					if (entity != null && !entity.isRemoved()) {
						entity.discard();
					}
				}
			}
			for (ActiveFlowerTnt entry : ACTIVE_FLOWER_TNTS.values()) {
				ServerLevel level = server.getLevel(entry.dimension());
				if (level != null) {
					Entity entity = level.getEntity(entry.standUuid());
					if (entity != null && !entity.isRemoved()) {
						entity.discard();
					}
				}
			}
			sweepOrphanedPrankEntities(server);
		}
		PROXIMITY_TRAPS.clear();
		PENDING_CREEPER_POPS.clear();
		TEMP_CHICKENS.clear();
		SLIPPERY_CURSES.clear();
		ACTIVE_FLOWER_TNTS.clear();
		COOLDOWNS.clear();
		LAST_USE_TICK.clear();
	}

	public static void sweepOrphanedPrankEntities(MinecraftServer server) {
		if (server == null) {
			return;
		}
		for (ServerLevel level : server.getAllLevels()) {
			for (Entity entity : level.getAllEntities()) {
				Set<String> tags = entity.entityTags();
				if ((tags.contains(GadgetItems.TAG_TEMP_CHICKEN) || tags.contains(GadgetItems.TAG_FAKE_TNT))
						&& !entity.isRemoved()) {
					entity.discard();
				}
			}
		}
	}

	// =========================================================================
	// Target Search, Aiming, Consumption & Cooldown Helpers
	// =========================================================================

	/**
	 * Prefers a friend inside the player's look cone (within ~30 degrees), otherwise falls back to the
	 * nearest alive non-spectator other player in the same dimension within {@code maxRange}.
	 */
	@Nullable
	private static ServerPlayer findTargetPlayer(ServerPlayer caster, double maxRange) {
		ServerLevel level = caster.level();
		Vec3 eye = caster.getEyePosition();
		Vec3 look = caster.getLookAngle().normalize();
		double maxDistSqr = maxRange * maxRange;

		ServerPlayer bestLookedAt = null;
		double bestDot = 0.85; // ~31 degree generous cone

		ServerPlayer nearest = null;
		double nearestDistSqr = Double.MAX_VALUE;

		for (ServerPlayer candidate : level.players()) {
			if (candidate.getUUID().equals(caster.getUUID()) || !candidate.isAlive() || candidate.isSpectator()) {
				continue;
			}
			double distSqr = caster.position().distanceToSqr(candidate.position());
			if (distSqr > maxDistSqr) {
				continue;
			}
			if (distSqr < nearestDistSqr) {
				nearestDistSqr = distSqr;
				nearest = candidate;
			}

			Vec3 toCandidate = candidate.getEyePosition().subtract(eye);
			if (toCandidate.lengthSqr() > 0.001) {
				double dot = look.dot(toCandidate.normalize());
				if (dot > bestDot) {
					bestDot = dot;
					bestLookedAt = candidate;
				}
			}
		}

		return bestLookedAt != null ? bestLookedAt : nearest;
	}

	private static Vec3 resolveAimLocation(
			ServerPlayer player,
			@Nullable Entity directTarget,
			@Nullable Vec3 clickedPos,
			double maxRange
	) {
		if (directTarget != null) {
			return directTarget.position();
		}
		if (clickedPos != null) {
			return clickedPos;
		}
		ServerLevel level = player.level();
		Vec3 eye = player.getEyePosition();
		Vec3 look = player.getLookAngle().normalize();
		Vec3 end = eye.add(look.scale(maxRange));

		// Check if aiming directly near another player first
		ServerPlayer aimedFriend = findTargetPlayer(player, maxRange);
		if (aimedFriend != null) {
			Vec3 toFriend = aimedFriend.getEyePosition().subtract(eye);
			if (toFriend.lengthSqr() > 0.001 && look.dot(toFriend.normalize()) > 0.90) {
				return aimedFriend.position();
			}
		}

		BlockHitResult hit = level.clip(new ClipContext(
				eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player
		));
		if (hit.getType() == HitResult.Type.BLOCK) {
			BlockPos above = hit.getBlockPos().relative(hit.getDirection());
			return Vec3.atBottomCenterOf(above);
		}

		// Fallback: safe spot 8 blocks ahead, or player's feet
		Vec3 fallbackPoint = eye.add(look.scale(8.0));
		Optional<BlockPos> safe = SafetyUtils.findSafeLocationNear(
				level, BlockPos.containing(fallbackPoint.x, fallbackPoint.y, fallbackPoint.z), 3, 5
		);
		return safe.map(Vec3::atBottomCenterOf).orElse(player.position());
	}

	private static void finishPrankUse(
			ServerPlayer player,
			ItemStack stack,
			MinecraftServer server,
			String itemId,
			int baseCooldownTicks
	) {
		if (!player.isCreative()) {
			stack.shrink(1);
		}
		setCooldown(player, server, itemId, baseCooldownTicks);
		ModBridge.recordBountyProgress(server, GuildState.BountyType.PRANK, 1, player);
	}

	private static boolean isOnCooldown(ServerPlayer player, MinecraftServer server, String itemId) {
		Map<String, Long> playerCds = COOLDOWNS.get(player.getUUID());
		if (playerCds == null) {
			return false;
		}
		Long readyTick = playerCds.get(itemId);
		if (readyTick == null) {
			return false;
		}
		long remaining = readyTick - server.getTickCount();
		if (remaining <= 0) {
			playerCds.remove(itemId);
			return false;
		}
		double seconds = remaining / 20.0;
		SafetyUtils.sendActionBar(
				player,
				"⏳ Prank cooldown: " + String.format(Locale.ROOT, "%.1fs", seconds),
				ChatFormatting.YELLOW
		);
		SafetyUtils.playSoundToPlayer(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, 0.7f);
		return true;
	}

	private static void setCooldown(ServerPlayer player, MinecraftServer server, String itemId, int baseTicks) {
		double multiplier = TrioGuildMod.getConfig().prankCooldownMultiplier;
		GuildState.Role role = GuildState.get(server).getRole(player.getUUID());
		if (role == GuildState.Role.TRICKSTER) {
			multiplier *= 0.75;
		}
		int adjusted = Math.max(10, (int) Math.round(baseTicks * multiplier));
		long readyTick = server.getTickCount() + (long) adjusted;
		COOLDOWNS.computeIfAbsent(player.getUUID(), ignored -> new ConcurrentHashMap<>())
				.put(itemId, readyTick);
	}

	private static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}
}
