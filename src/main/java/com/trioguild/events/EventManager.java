package com.trioguild.events;

import com.trioguild.TrioGuildMod;
import com.trioguild.core.CustomItems;
import com.trioguild.core.GuildState;
import com.trioguild.core.ModBridge;
import com.trioguild.core.ModConfig;
import com.trioguild.core.SafetyUtils;
import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.skeleton.Skeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Manages TrioGuild's 4 Build-Safe Surprise World Events and automatic jittered scheduler:
 * <ul>
 *     <li><b>Loot Goblin Raid</b> ({@code loot_goblin})</li>
 *     <li><b>Starfall Meteor Shower</b> ({@code starfall})</li>
 *     <li><b>Chaos Supply Drop</b> ({@code supply_drop})</li>
 *     <li><b>Bounty Frenzy</b> ({@code bounty_frenzy})</li>
 * </ul>
 */
public final class EventManager {
	public static final String EVENT_LOOT_GOBLIN = "loot_goblin";
	public static final String EVENT_STARFALL = "starfall";
	public static final String EVENT_SUPPLY_DROP = "supply_drop";
	public static final String EVENT_BOUNTY_FRENZY = "bounty_frenzy";

	public static final String TAG_LOOT_GOBLIN = "trioguild_loot_goblin";
	public static final String TAG_SUPPLY_CRATE = "trioguild_supply_crate";
	public static final String TAG_EVENT_GUARD = "trioguild_event_guard";
	private static final String TAG_SAFE_FIREWORK = "trioguild_safe_firework";

	private static final List<String> ALL_EVENTS = List.of(
			EVENT_LOOT_GOBLIN,
			EVENT_STARFALL,
			EVENT_SUPPLY_DROP,
			EVENT_BOUNTY_FRENZY
	);

	private static final int MIN_INTERVAL_TICKS = 5 * 60 * 20; // 5 minutes floor
	private static final int LOOT_GOBLIN_DURATION = 90 * 20;
	private static final int SUPPLY_DROP_DURATION = 180 * 20;
	private static final int BOUNTY_FRENZY_DURATION = 300 * 20;

	private static final class FallingStar {
		final ResourceKey<Level> dimension;
		final Vec3 targetPos;
		final int totalFallTicks = 25;
		int ticksElapsed = 0;

		FallingStar(ResourceKey<Level> dimension, Vec3 targetPos) {
			this.dimension = dimension;
			this.targetPos = targetPos;
		}
	}

	private static final class StarlightCore {
		final ResourceKey<Level> dimension;
		final Vec3 pos;
		int remainingTicks = 20 * 20; // 20s glowing pickup window

		StarlightCore(ResourceKey<Level> dimension, Vec3 pos) {
			this.dimension = dimension;
			this.pos = pos;
		}
	}

	// Scheduler state
	private static int ticksUntilNextEvent = -1;
	@Nullable
	private static String lastEventKey = null;
	@Nullable
	private static String activeEventKey = null;
	private static int activeEventTicksRemaining = 0;

	// Loot Goblin state
	private static final Map<UUID, ResourceKey<Level>> ACTIVE_GOBLINS = new HashMap<>();
	private static final Map<UUID, Long> GOBLIN_HIT_COIN_COOLDOWN = new HashMap<>();

	// Starfall state
	private static int starsRemainingToSpawn = 0;
	private static int starSpawnCooldown = 0;
	private static final List<FallingStar> FALLING_STARS = new ArrayList<>();
	private static final List<StarlightCore> STARLIGHT_CORES = new ArrayList<>();

	// Chaos Supply Drop state
	@Nullable
	private static UUID supplyCrateUuid = null;
	@Nullable
	private static ResourceKey<Level> supplyCrateDimension = null;
	@Nullable
	private static Vec3 supplyCratePos = null;
	private static final Map<UUID, ResourceKey<Level>> SUPPLY_GUARDS = new HashMap<>();

	// Bounty Frenzy state
	private static volatile boolean bountyFrenzyActive = false;
	private static volatile int bountyFrenzyTicksRemaining = 0;
	@Nullable
	private static ServerBossEvent frenzyBossBar = null;

	private EventManager() {
	}

	// === Bridge Queries & Triggers ===

	public static boolean isBountyFrenzyActive() {
		return bountyFrenzyActive && bountyFrenzyTicksRemaining > 0;
	}

	public static int getBountyFrenzyRemainingSeconds() {
		if (!isBountyFrenzyActive()) {
			return 0;
		}
		return (bountyFrenzyTicksRemaining + 19) / 20;
	}

	public static String triggerEvent(MinecraftServer server, @Nullable String rawKey) {
		if (server == null) {
			return "Server is not available.";
		}
		List<ServerPlayer> players = server.getPlayerList().getPlayers();
		if (players.isEmpty()) {
			return "Cannot start a world event with 0 players online.";
		}

		String normalized = rawKey == null ? "random" : rawKey.trim().toLowerCase(Locale.ROOT);
		String chosen = switch (normalized) {
			case EVENT_LOOT_GOBLIN, "goblin", "goblins" -> EVENT_LOOT_GOBLIN;
			case EVENT_STARFALL, "meteor", "meteors", "stars" -> EVENT_STARFALL;
			case EVENT_SUPPLY_DROP, "supply", "crate", "drop" -> EVENT_SUPPLY_DROP;
			case EVENT_BOUNTY_FRENZY, "frenzy", "2x" -> EVENT_BOUNTY_FRENZY;
			case "random", "" -> pickNextRandomEvent(server.overworld().getRandom());
			default -> null;
		};

		if (chosen == null) {
			return "Unknown event '" + rawKey + "'. Use: loot_goblin, starfall, supply_drop, bounty_frenzy, or random.";
		}

		// End any currently active event cleanly before launching the newly triggered one
		if (activeEventKey != null) {
			endActiveEvent(server, false);
		}

		boolean started = startEvent(server, chosen);
		if (!started) {
			return "Could not find a safe location to start " + chosen + " right now. Try outdoors!";
		}
		scheduleNextTimer(server);
		return "Started surprise world event: " + displayName(chosen) + "!";
	}

	// === Lifecycle Hooks ===

	public static void onServerStarted(MinecraftServer server) {
		resetAllRuntimeState(server);
		scheduleNextTimer(server);
	}

	public static void onServerStopping(MinecraftServer server) {
		resetAllRuntimeState(server);
	}

	public static void onPlayerJoin(ServerPlayer player, MinecraftServer server) {
		if (isBountyFrenzyActive() && frenzyBossBar != null) {
			frenzyBossBar.addPlayer(player);
		}
	}

	// === Main Tick ===

	public static void tick(MinecraftServer server) {
		// Tick active starlight cores even briefly after starfall spawns finish
		tickStarlightCores(server);

		if (activeEventKey != null) {
			tickActiveEvent(server);
			return;
		}

		// Automatic surprise event scheduler
		ModConfig config = TrioGuildMod.getConfig();
		if (config.eventIntervalMinutes <= 0) {
			return;
		}
		if (server.getPlayerList().getPlayers().isEmpty()) {
			return;
		}
		if (ModBridge.isAnyBossActive(server)) {
			return;
		}

		if (ticksUntilNextEvent < 0) {
			scheduleNextTimer(server);
		}
		ticksUntilNextEvent--;
		if (ticksUntilNextEvent <= 0) {
			String nextEvent = pickNextRandomEvent(server.overworld().getRandom());
			if (!startEvent(server, nextEvent)) {
				// Retry in 60s if players were all in tight caves/unsafe spots
				ticksUntilNextEvent = 60 * 20;
			} else {
				scheduleNextTimer(server);
			}
		}
	}

	private static boolean startEvent(MinecraftServer server, String eventKey) {
		lastEventKey = eventKey;
		return switch (eventKey) {
			case EVENT_LOOT_GOBLIN -> startLootGoblinRaid(server);
			case EVENT_STARFALL -> startStarfall(server);
			case EVENT_SUPPLY_DROP -> startSupplyDrop(server);
			case EVENT_BOUNTY_FRENZY -> startBountyFrenzy(server);
			default -> false;
		};
	}

	private static void tickActiveEvent(MinecraftServer server) {
		if (activeEventKey == null) {
			return;
		}
		activeEventTicksRemaining--;

		switch (activeEventKey) {
			case EVENT_LOOT_GOBLIN -> tickLootGoblinRaid(server);
			case EVENT_STARFALL -> tickStarfall(server);
			case EVENT_SUPPLY_DROP -> tickSupplyDrop(server);
			case EVENT_BOUNTY_FRENZY -> tickBountyFrenzy(server);
			default -> endActiveEvent(server, false);
		}
	}

	private static void endActiveEvent(MinecraftServer server, boolean announceTimeout) {
		String ending = activeEventKey;
		activeEventKey = null;
		activeEventTicksRemaining = 0;

		if (ending == null) {
			return;
		}

		switch (ending) {
			case EVENT_LOOT_GOBLIN -> {
				int remaining = discardTrackedEntities(server, ACTIVE_GOBLINS);
				GOBLIN_HIT_COIN_COOLDOWN.clear();
				if (announceTimeout && remaining > 0) {
					SafetyUtils.broadcastPrefixed(
							server,
							"💨 The remaining Loot Goblins vanished into thin air with their gold!",
							ChatFormatting.GRAY
					);
				}
			}
			case EVENT_STARFALL -> {
				starsRemainingToSpawn = 0;
				FALLING_STARS.clear();
				if (announceTimeout) {
					SafetyUtils.broadcastPrefixed(
							server,
							"✨ The Starfall Meteor Shower fades — grab any glowing Starlight bundles!",
							ChatFormatting.AQUA
					);
				}
			}
			case EVENT_SUPPLY_DROP -> {
				boolean hadCrate = supplyCrateUuid != null;
				discardSupplyCrateAndGuards(server);
				if (announceTimeout && hadCrate) {
					SafetyUtils.broadcastPrefixed(
							server,
							"📦 The unclaimed Chaos Supply Crate beamed back up into the sky!",
							ChatFormatting.GRAY
					);
				}
			}
			case EVENT_BOUNTY_FRENZY -> {
				bountyFrenzyActive = false;
				bountyFrenzyTicksRemaining = 0;
				if (frenzyBossBar != null) {
					frenzyBossBar.removeAllPlayers();
					frenzyBossBar = null;
				}
				if (announceTimeout) {
					SafetyUtils.broadcastPrefixed(
							server,
							"⚡ Bounty Frenzy has ended! Great teamwork, TrioGuild!",
							ChatFormatting.GOLD
					);
				}
			}
		}
	}

	// =========================================================================
	// EVENT 1: LOOT GOBLIN RAID
	// =========================================================================

	private static boolean startLootGoblinRaid(MinecraftServer server) {
		List<ServerPlayer> players = getActiveSurvivalPlayers(server);
		if (players.isEmpty()) {
			return false;
		}

		ACTIVE_GOBLINS.clear();
		GOBLIN_HIT_COIN_COOLDOWN.clear();

		int spawned = 0;
		for (int i = 0; i < 3; i++) {
			ServerPlayer anchor = players.get(i % players.size());
			if (!(anchor.level() instanceof ServerLevel level)) {
				continue;
			}
			Optional<BlockPos> spot = findSafeSurfaceNear(level, anchor.blockPosition(), 12, 22);
			if (spot.isEmpty()) {
				spot = SafetyUtils.findSafeLocationNear(level, anchor.blockPosition(), 12, 6);
			}
			if (spot.isEmpty()) {
				continue;
			}

			Zombie goblin = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.EVENT);
			if (goblin == null) {
				continue;
			}
			BlockPos pos = spot.get();
			goblin.snapTo(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, level.getRandom().nextFloat() * 360.0f, 0.0f);
			goblin.setBaby(true);
			goblin.setPersistenceRequired();
			setAttr(goblin, Attributes.MAX_HEALTH, 26.0);
			setAttr(goblin, Attributes.MOVEMENT_SPEED, 0.36);
			setAttr(goblin, Attributes.ATTACK_DAMAGE, 1.5);
			goblin.setHealth(26.0f);

			equipNoDrop(goblin, EquipmentSlot.HEAD, dyedArmor(Items.LEATHER_HELMET, 0x2E7D32));
			equipNoDrop(goblin, EquipmentSlot.CHEST, dyedArmor(Items.LEATHER_CHESTPLATE, 0x388E3C));
			equipNoDrop(goblin, EquipmentSlot.LEGS, dyedArmor(Items.LEATHER_LEGGINGS, 0x43A047));
			equipNoDrop(goblin, EquipmentSlot.FEET, dyedArmor(Items.LEATHER_BOOTS, 0xFFD700));
			equipNoDrop(goblin, EquipmentSlot.MAINHAND, CustomItems.setGlint(new ItemStack(Items.GOLD_INGOT), true));

			goblin.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, LOOT_GOBLIN_DURATION + 200, 0, false, false));
			goblin.setGlowingTag(true);
			goblin.setCustomName(Component.literal("💰 Loot Goblin").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
			goblin.setCustomNameVisible(true);
			goblin.addTag(TAG_LOOT_GOBLIN);

			level.addFreshEntity(goblin);
			ACTIVE_GOBLINS.put(goblin.getUUID(), level.dimension());
			SafetyUtils.spawnParticles(level, ParticleTypes.HAPPY_VILLAGER, goblin.position().add(0, 0.6, 0), 16, 0.4, 0.4, 0.4, 0.08);
			spawned++;
		}

		if (spawned == 0) {
			return false;
		}

		activeEventKey = EVENT_LOOT_GOBLIN;
		activeEventTicksRemaining = LOOT_GOBLIN_DURATION;

		SafetyUtils.broadcastPrefixed(
				server,
				"💰 LOOT GOBLIN RAID! " + spawned + " glowing Loot Goblins spotted nearby! Hit them to pop Guild Coins and catch them within 90s!",
				ChatFormatting.GREEN
		);
		playGlobalSound(server, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f, 1.3f);
		return true;
	}

	private static void tickLootGoblinRaid(MinecraftServer server) {
		if (activeEventTicksRemaining <= 0) {
			endActiveEvent(server, true);
			return;
		}

		int tick = server.getTickCount();
		Iterator<Map.Entry<UUID, ResourceKey<Level>>> it = ACTIVE_GOBLINS.entrySet().iterator();
		while (it.hasNext()) {
			Map.Entry<UUID, ResourceKey<Level>> entry = it.next();
			ServerLevel level = server.getLevel(entry.getValue());
			if (level == null) {
				it.remove();
				continue;
			}
			Entity entity = level.getEntity(entry.getKey());
			if (!(entity instanceof Zombie goblin) || !goblin.isAlive() || goblin.isRemoved()) {
				it.remove();
				continue;
			}

			if (tick % 6 == 0) {
				SafetyUtils.spawnParticles(level, ParticleTypes.HAPPY_VILLAGER, goblin.position().add(0, 0.5, 0), 2, 0.2, 0.2, 0.2, 0.02);
				SafetyUtils.spawnParticles(level, ParticleTypes.WAX_ON, goblin.position().add(0, 0.4, 0), 1, 0.2, 0.2, 0.2, 0.01);
			}

			// Playfully scamper away from the nearest player so it feels like a treasure chase!
			if (tick % 15 == 0) {
				ServerPlayer nearest = findNearestPlayerInLevel(level, goblin.position(), 14.0);
				if (nearest != null) {
					Vec3 away = goblin.position().subtract(nearest.position());
					Vec3 horiz = new Vec3(away.x, 0.0, away.z);
					if (horiz.lengthSqr() > 0.01) {
						RandomSource rand = level.getRandom();
						Vec3 weave = horiz.normalize().scale(7.0)
								.add((rand.nextDouble() - 0.5) * 4.0, 0.0, (rand.nextDouble() - 0.5) * 4.0);
						goblin.getNavigation().moveTo(
								goblin.getX() + weave.x,
								goblin.getY(),
								goblin.getZ() + weave.z,
								1.35
						);
					}
				}
			}
		}

		if (ACTIVE_GOBLINS.isEmpty()) {
			SafetyUtils.broadcastPrefixed(
					server,
					"🎉 All Loot Goblins caught! Awesome treasure hunt, TrioGuild!",
					ChatFormatting.GOLD
			);
			endActiveEvent(server, false);
		}
	}

	// =========================================================================
	// EVENT 2: STARFALL METEOR SHOWER
	// =========================================================================

	private static boolean startStarfall(MinecraftServer server) {
		List<ServerPlayer> players = getActiveSurvivalPlayers(server);
		if (players.isEmpty()) {
			return false;
		}
		FALLING_STARS.clear();
		starsRemainingToSpawn = 6;
		starSpawnCooldown = 15; // First star drops quickly for immediate excitement
		activeEventKey = EVENT_STARFALL;
		activeEventTicksRemaining = 45 * 20;

		SafetyUtils.broadcastPrefixed(
				server,
				"🌠 STARFALL METEOR SHOWER! 6 build-safe glowing stars are falling from the sky — race to collect the loot & Guild Coins!",
				ChatFormatting.AQUA
		);
		playGlobalSound(server, SoundEvents.AMETHYST_BLOCK_CHIME, 1.0f, 1.2f);
		return true;
	}

	private static void tickStarfall(MinecraftServer server) {
		// Spawn next falling star every ~5 seconds (100 ticks)
		if (starsRemainingToSpawn > 0) {
			starSpawnCooldown--;
			if (starSpawnCooldown <= 0) {
				spawnOneFallingStar(server);
				starsRemainingToSpawn--;
				starSpawnCooldown = 100;
			}
		}

		// Animate active falling streaks
		Iterator<FallingStar> it = FALLING_STARS.iterator();
		while (it.hasNext()) {
			FallingStar star = it.next();
			star.ticksElapsed++;
			ServerLevel level = server.getLevel(star.dimension);
			if (level == null) {
				it.remove();
				continue;
			}
			double progress = Math.min(1.0, (double) star.ticksElapsed / star.totalFallTicks);
			double y = star.targetPos.y + 24.0 * (1.0 - progress);
			double slantX = star.targetPos.x + 8.0 * (1.0 - progress);
			double slantZ = star.targetPos.z - 6.0 * (1.0 - progress);
			Vec3 currentPos = new Vec3(slantX, y, slantZ);

			SafetyUtils.spawnParticles(level, ParticleTypes.FIREWORK, currentPos, 5, 0.15, 0.15, 0.15, 0.03);
			SafetyUtils.spawnParticles(level, ParticleTypes.END_ROD, currentPos, 3, 0.1, 0.1, 0.1, 0.02);

			if (star.ticksElapsed >= star.totalFallTicks) {
				landFallingStar(level, star.targetPos);
				it.remove();
			}
		}

		if ((starsRemainingToSpawn <= 0 && FALLING_STARS.isEmpty()) || activeEventTicksRemaining <= 0) {
			endActiveEvent(server, true);
		}
	}

	private static void spawnOneFallingStar(MinecraftServer server) {
		List<ServerPlayer> players = getActiveSurvivalPlayers(server);
		if (players.isEmpty()) {
			return;
		}
		RandomSource rand = server.overworld().getRandom();
		ServerPlayer anchor = players.get(rand.nextInt(players.size()));
		if (!(anchor.level() instanceof ServerLevel level)) {
			return;
		}
		Optional<BlockPos> landing = findSafeSurfaceNear(level, anchor.blockPosition(), 14, 30);
		if (landing.isEmpty()) {
			landing = SafetyUtils.findSafeLocationNear(level, anchor.blockPosition(), 10, 6);
		}
		if (landing.isEmpty()) {
			return;
		}
		Vec3 targetPos = new Vec3(landing.get().getX() + 0.5, landing.get().getY(), landing.get().getZ() + 0.5);
		FALLING_STARS.add(new FallingStar(level.dimension(), targetPos));
		SafetyUtils.playSoundAt(level, targetPos.add(0, 12, 0), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.AMBIENT, 1.2f, 1.3f);
	}

	private static void landFallingStar(ServerLevel level, Vec3 pos) {
		// 100% build-safe impact burst
		SafetyUtils.playSoundAt(level, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.AMBIENT, 1.3f, 1.1f);
		SafetyUtils.playSoundAt(level, pos, SoundEvents.FIREWORK_ROCKET_TWINKLE, SoundSource.AMBIENT, 1.0f, 1.2f);
		SafetyUtils.spawnParticles(level, ParticleTypes.FIREWORK, pos.add(0, 0.8, 0), 30, 0.7, 0.7, 0.7, 0.18);
		SafetyUtils.spawnParticles(level, ParticleTypes.END_ROD, pos.add(0, 1.0, 0), 20, 0.5, 1.2, 0.5, 0.06);
		SafetyUtils.spawnParticles(level, ParticleTypes.FLAME, pos.add(0, 0.5, 0), 12, 0.6, 0.3, 0.6, 0.05);

		RandomSource rand = level.getRandom();
		spawnLootItem(level, pos, new ItemStack(Items.AMETHYST_SHARD, 2 + rand.nextInt(3)));
		spawnLootItem(level, pos, new ItemStack(Items.EXPERIENCE_BOTTLE, 3 + rand.nextInt(3)));
		if (rand.nextFloat() < 0.55f) {
			spawnLootItem(level, pos, new ItemStack(Items.DIAMOND, 1 + rand.nextInt(2)));
		} else {
			spawnLootItem(level, pos, new ItemStack(Items.GOLD_INGOT, 3 + rand.nextInt(3)));
		}
		if (rand.nextFloat() < 0.35f) {
			spawnLootItem(level, pos, ModBridge.createItemById(CustomItems.PRANK_MYSTERY_BOX));
		}

		STARLIGHT_CORES.add(new StarlightCore(level.dimension(), pos));
	}

	private static void tickStarlightCores(MinecraftServer server) {
		if (STARLIGHT_CORES.isEmpty()) {
			return;
		}
		int tick = server.getTickCount();
		Iterator<StarlightCore> it = STARLIGHT_CORES.iterator();
		while (it.hasNext()) {
			StarlightCore core = it.next();
			core.remainingTicks--;
			ServerLevel level = server.getLevel(core.dimension);
			if (level == null || core.remainingTicks <= 0) {
				it.remove();
				continue;
			}
			if (tick % 8 == 0) {
				for (double y = 0.5; y <= 6.5; y += 1.5) {
					SafetyUtils.spawnParticles(level, ParticleTypes.END_ROD, core.pos.add(0, y, 0), 1, 0.1, 0.1, 0.1, 0.01);
				}
			}
			// Auto-collect starlight Guild Coins when any player runs within 3 blocks
			ServerPlayer collector = findNearestPlayerInLevel(level, core.pos, 3.0);
			if (collector != null) {
				GuildState state = GuildState.get(server);
				int coins = applyTricksterEventBonus(state, collector.getUUID(), 15);
				state.addCoins(collector.getUUID(), coins);
				SafetyUtils.playSoundToPlayer(collector, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.0f, 1.35f);
				SafetyUtils.sendActionBar(collector, "⭐ Collected Starlight Core! +" + coins + " Guild Coins!", ChatFormatting.AQUA);
				SafetyUtils.spawnParticles(level, ParticleTypes.FIREWORK, core.pos.add(0, 1.0, 0), 16, 0.4, 0.4, 0.4, 0.1);
				it.remove();
			}
		}
	}

	// =========================================================================
	// EVENT 3: CHAOS SUPPLY DROP
	// =========================================================================

	private static boolean startSupplyDrop(MinecraftServer server) {
		List<ServerPlayer> players = getActiveSurvivalPlayers(server);
		if (players.isEmpty()) {
			return false;
		}
		RandomSource rand = server.overworld().getRandom();
		ServerPlayer anchor = players.get(rand.nextInt(players.size()));
		if (!(anchor.level() instanceof ServerLevel level)) {
			return false;
		}

		Optional<BlockPos> dropSpot = findSafeSurfaceNear(level, anchor.blockPosition(), 25, 45);
		if (dropSpot.isEmpty()) {
			dropSpot = SafetyUtils.findSafeLocationNear(level, anchor.blockPosition(), 16, 6);
		}
		if (dropSpot.isEmpty()) {
			return false;
		}

		BlockPos pos = dropSpot.get();
		Vec3 cratePos = new Vec3(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);

		ArmorStand crate = EntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.EVENT);
		if (crate == null) {
			return false;
		}
		crate.snapTo(cratePos.x, cratePos.y, cratePos.z, 0.0f, 0.0f);
		crate.setInvisible(true);
		crate.setInvulnerable(true);
		crate.setNoGravity(true);
		crate.setNoBasePlate(true);
		crate.setGlowingTag(true);
		crate.setSilent(true);
		crate.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.CHEST));
		crate.setCustomName(Component.literal("📦 Chaos Supply Crate (Right-Click)").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
		crate.setCustomNameVisible(true);
		crate.addTag(TAG_SUPPLY_CRATE);

		level.addFreshEntity(crate);
		supplyCrateUuid = crate.getUUID();
		supplyCrateDimension = level.dimension();
		supplyCratePos = cratePos;
		SUPPLY_GUARDS.clear();

		// Spawn 3 Supply Guards around the crate
		for (int i = 0; i < 3; i++) {
			double angle = (Math.PI * 2.0 * i) / 3.0;
			BlockPos desired = BlockPos.containing(
					cratePos.x + Math.cos(angle) * 3.5,
					cratePos.y,
					cratePos.z + Math.sin(angle) * 3.5
			);
			Optional<BlockPos> guardSpot = SafetyUtils.findSafeLocationNear(level, desired, 3, 3);
			BlockPos gPos = guardSpot.orElse(pos);
			Mob guard = (i % 2 == 0)
					? EntityTypes.SKELETON.create(level, EntitySpawnReason.EVENT)
					: EntityTypes.ZOMBIE.create(level, EntitySpawnReason.EVENT);
			if (guard == null) {
				continue;
			}
			guard.snapTo(gPos.getX() + 0.5, gPos.getY(), gPos.getZ() + 0.5, 0.0f, 0.0f);
			guard.setPersistenceRequired();
			setAttr(guard, Attributes.MAX_HEALTH, 22.0);
			guard.setHealth(22.0f);
			equipNoDrop(guard, EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
			if (guard instanceof Zombie) {
				equipNoDrop(guard, EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_SWORD));
			}
			guard.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, SUPPLY_DROP_DURATION + 200, 0, false, false));
			guard.setCustomName(Component.literal("Supply Guard").withStyle(ChatFormatting.YELLOW));
			guard.setCustomNameVisible(true);
			guard.addTag(TAG_EVENT_GUARD);
			level.addFreshEntity(guard);
			SUPPLY_GUARDS.put(guard.getUUID(), level.dimension());
		}

		activeEventKey = EVENT_SUPPLY_DROP;
		activeEventTicksRemaining = SUPPLY_DROP_DURATION;

		SafetyUtils.playSoundAt(level, cratePos, SoundEvents.BEACON_ACTIVATE, SoundSource.AMBIENT, 1.3f, 1.1f);
		SafetyUtils.broadcastPrefixed(
				server,
				"📦 CHAOS SUPPLY DROP landed at X:" + pos.getX() + " Y:" + pos.getY() + " Z:" + pos.getZ()
						+ " (" + shortDimensionName(level.dimension().identifier().toString())
						+ ")! Watch out for 3 Supply Guards — right-click the glowing crate to claim!",
				ChatFormatting.GOLD
		);
		return true;
	}

	private static void tickSupplyDrop(MinecraftServer server) {
		if (activeEventTicksRemaining <= 0 || supplyCrateUuid == null || supplyCrateDimension == null || supplyCratePos == null) {
			endActiveEvent(server, true);
			return;
		}
		ServerLevel level = server.getLevel(supplyCrateDimension);
		if (level == null) {
			endActiveEvent(server, false);
			return;
		}
		if (server.getTickCount() % 10 == 0 && level.isLoaded(BlockPos.containing(supplyCratePos))) {
			for (double y = 0.8; y <= 14.0; y += 1.6) {
				SafetyUtils.spawnParticles(level, ParticleTypes.END_ROD, supplyCratePos.add(0, y, 0), 1, 0.1, 0.15, 0.1, 0.01);
			}
			SafetyUtils.spawnParticles(level, ParticleTypes.ELECTRIC_SPARK, supplyCratePos.add(0, 1.2, 0), 4, 0.35, 0.35, 0.35, 0.04);
		}
	}

	private static void claimSupplyDrop(MinecraftServer server, ServerLevel level, ServerPlayer claimer, ArmorStand crate) {
		Vec3 pos = crate.position();
		discardSupplyCrateAndGuards(server);
		activeEventKey = null;
		activeEventTicksRemaining = 0;

		GuildState state = GuildState.get(server);
		RandomSource rand = level.getRandom();

		for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
			int coins = applyTricksterEventBonus(state, sp.getUUID(), 30);
			state.addCoins(sp.getUUID(), coins);
			ItemStack prank = ModBridge.createRandomPrankItem(rand);
			if (!prank.isEmpty()) {
				CustomItems.giveOrDrop(sp, prank);
			}
			SafetyUtils.playSoundToPlayer(sp, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.1f);
		}

		// Bonus 25% chance for the claimer to score a Mythic Relic!
		if (rand.nextFloat() < 0.25f) {
			ItemStack relic = ModBridge.createRandomRelicItem(rand);
			if (!relic.isEmpty()) {
				CustomItems.giveOrDrop(claimer, relic);
				SafetyUtils.sendPrefixedChat(claimer, "✨ LUCKY CRATE! You pulled a bonus Mythic Relic!", ChatFormatting.LIGHT_PURPLE);
			}
		}

		// Shared loot shower at crate spot
		spawnLootItem(level, pos, new ItemStack(Items.ENDER_PEARL, 3));
		spawnLootItem(level, pos, new ItemStack(Items.FIREWORK_ROCKET, 16));
		spawnLootItem(level, pos, new ItemStack(Items.GOLDEN_APPLE, 2));
		spawnLootItem(level, pos, createSupplyEnchantedBook(level, rand));
		spawnEventFirework(level, pos.add(0, 1.5, 0), 0xFFD700);

		SafetyUtils.playSoundAt(level, pos, SoundEvents.CHEST_OPEN, SoundSource.PLAYERS, 1.2f, 1.0f);
		SafetyUtils.spawnParticles(level, ParticleTypes.TOTEM_OF_UNDYING, pos.add(0, 1.0, 0), 40, 0.8, 0.9, 0.8, 0.2);

		SafetyUtils.broadcastPrefixed(
				server,
				"📦 " + claimer.getScoreboardName() + " claimed the Chaos Supply Drop! Everyone received +30 Guild Coins & a Prank Gadget!",
				ChatFormatting.GOLD
		);
	}

	private static void discardSupplyCrateAndGuards(MinecraftServer server) {
		if (supplyCrateUuid != null && supplyCrateDimension != null) {
			ServerLevel level = server.getLevel(supplyCrateDimension);
			if (level != null) {
				Entity crate = level.getEntity(supplyCrateUuid);
				if (crate != null && !crate.isRemoved()) {
					SafetyUtils.spawnParticles(level, ParticleTypes.POOF, crate.position().add(0, 0.8, 0), 15, 0.4, 0.4, 0.4, 0.05);
					crate.discard();
				}
			}
		}
		supplyCrateUuid = null;
		supplyCrateDimension = null;
		supplyCratePos = null;
		discardTrackedEntities(server, SUPPLY_GUARDS);
	}

	// =========================================================================
	// EVENT 4: BOUNTY FRENZY
	// =========================================================================

	private static boolean startBountyFrenzy(MinecraftServer server) {
		activeEventKey = EVENT_BOUNTY_FRENZY;
		activeEventTicksRemaining = BOUNTY_FRENZY_DURATION;
		bountyFrenzyActive = true;
		bountyFrenzyTicksRemaining = BOUNTY_FRENZY_DURATION;

		if (frenzyBossBar != null) {
			frenzyBossBar.removeAllPlayers();
		}
		frenzyBossBar = new ServerBossEvent(
				UUID.randomUUID(),
				formatFrenzyBarTitle(BOUNTY_FRENZY_DURATION),
				BossEvent.BossBarColor.YELLOW,
				BossEvent.BossBarOverlay.NOTCHED_10
		);
		frenzyBossBar.setProgress(1.0f);
		for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
			frenzyBossBar.addPlayer(sp);
		}

		SafetyUtils.broadcastPrefixed(
				server,
				"⚡ BOUNTY FRENZY! 2x Guild Coins & XP on all Co-op Bounties + bonus +3 Coins per hostile mob kill for 5 minutes!",
				ChatFormatting.GOLD
		);
		playGlobalSound(server, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.15f);
		return true;
	}

	private static void tickBountyFrenzy(MinecraftServer server) {
		bountyFrenzyTicksRemaining = Math.max(0, activeEventTicksRemaining);
		if (bountyFrenzyTicksRemaining <= 0) {
			endActiveEvent(server, true);
			return;
		}
		if (frenzyBossBar != null && server.getTickCount() % 20 == 0) {
			frenzyBossBar.setProgress((float) bountyFrenzyTicksRemaining / (float) BOUNTY_FRENZY_DURATION);
			frenzyBossBar.setName(formatFrenzyBarTitle(bountyFrenzyTicksRemaining));
			// Ensure all online players see the frenzy bar
			Set<ServerPlayer> online = new HashSet<>(server.getPlayerList().getPlayers());
			for (ServerPlayer sp : online) {
				if (!frenzyBossBar.getPlayers().contains(sp)) {
					frenzyBossBar.addPlayer(sp);
				}
			}
		}
	}

	private static Component formatFrenzyBarTitle(int remainingTicks) {
		int sec = Math.max(0, (remainingTicks + 19) / 20);
		int mins = sec / 60;
		int remSec = sec % 60;
		String time = mins + ":" + (remSec < 10 ? "0" : "") + remSec;
		return Component.literal("⚡ BOUNTY FRENZY — 2x Guild Coins! (" + time + ")")
				.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
	}

	// =========================================================================
	// FABRIC EVENT HOOKS (Crate Click, Goblin Hit/Kill, Frenzy Mob Kills)
	// =========================================================================

	public static InteractionResult onUseEntity(
			Player player,
			Level world,
			InteractionHand hand,
			Entity entity,
			@Nullable EntityHitResult hitResult
	) {
		if (!(entity instanceof ArmorStand stand) || !stand.entityTags().contains(TAG_SUPPLY_CRATE)) {
			return InteractionResult.PASS;
		}
		if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
			return InteractionResult.SUCCESS;
		}
		if (hand != InteractionHand.MAIN_HAND) {
			return InteractionResult.SUCCESS;
		}
		ServerLevel level = (ServerLevel) world;
		MinecraftServer server = level.getServer();
		if (server == null) {
			return InteractionResult.SUCCESS;
		}
		if (supplyCrateUuid != null && stand.getUUID().equals(supplyCrateUuid)) {
			claimSupplyDrop(server, level, serverPlayer, stand);
		} else {
			stand.discard();
		}
		return InteractionResult.SUCCESS;
	}

	public static boolean onAllowDamage(LivingEntity entity, DamageSource source, float amount) {
		if (!entity.entityTags().contains(TAG_LOOT_GOBLIN)) {
			return true;
		}
		if (!(entity.level() instanceof ServerLevel level)) {
			return true;
		}
		MinecraftServer server = level.getServer();
		if (server == null) {
			return true;
		}
		if (source.getEntity() instanceof ServerPlayer attacker) {
			long now = server.getTickCount();
			long lastHit = GOBLIN_HIT_COIN_COOLDOWN.getOrDefault(entity.getUUID(), -100L);
			if (now - lastHit >= 10L) {
				GOBLIN_HIT_COIN_COOLDOWN.put(entity.getUUID(), now);
				int bonus = 2 + level.getRandom().nextInt(3); // 2-4 coins per hit
				GuildState.get(server).addCoins(attacker.getUUID(), bonus);
				SafetyUtils.playSoundToPlayer(attacker, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.7f, 1.5f);
				SafetyUtils.sendActionBar(attacker, "💰 +" + bonus + " Guild Coins popped from Loot Goblin!", ChatFormatting.GOLD);
				SafetyUtils.spawnParticles(level, ParticleTypes.WAX_ON, entity.position().add(0, 0.7, 0), 8, 0.3, 0.3, 0.3, 0.08);
			}
		}
		return true;
	}

	public static void onAfterDeath(LivingEntity entity, DamageSource source) {
		if (!(entity.level() instanceof ServerLevel level)) {
			return;
		}
		MinecraftServer server = level.getServer();
		if (server == null) {
			return;
		}
		ServerPlayer killer = null;
		if (source.getEntity() instanceof ServerPlayer sp) {
			killer = sp;
		} else if (entity.getKillCredit() instanceof ServerPlayer sp) {
			killer = sp;
		}

		// 1. Loot Goblin jackpot
		if (entity.entityTags().contains(TAG_LOOT_GOBLIN)) {
			ACTIVE_GOBLINS.remove(entity.getUUID());
			GOBLIN_HIT_COIN_COOLDOWN.remove(entity.getUUID());
			handleLootGoblinDeath(server, level, entity.position(), killer);
			return;
		}

		// 2. Bounty Frenzy bonus +3 Guild Coins on normal hostile kills
		if (isBountyFrenzyActive()
				&& killer != null
				&& entity instanceof Enemy
				&& !entity.entityTags().contains("trioguild_boss")
				&& !entity.entityTags().contains("trioguild_boss_minion")) {
			GuildState.get(server).addCoins(killer.getUUID(), 3);
			SafetyUtils.sendActionBar(killer, "⚡ Frenzy Bonus: +3 Guild Coins!", ChatFormatting.YELLOW);
			SafetyUtils.playSoundToPlayer(killer, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.5f, 1.4f);
		}
	}

	private static void handleLootGoblinDeath(
			MinecraftServer server,
			ServerLevel level,
			Vec3 pos,
			@Nullable ServerPlayer killer
	) {
		GuildState state = GuildState.get(server);
		for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
			int base = (killer != null && sp.getUUID().equals(killer.getUUID())) ? 30 : 15;
			int payout = applyTricksterEventBonus(state, sp.getUUID(), base);
			state.addCoins(sp.getUUID(), payout);
			SafetyUtils.playSoundToPlayer(sp, SoundEvents.PLAYER_LEVELUP, 0.8f, 1.3f);
		}

		RandomSource rand = level.getRandom();
		spawnLootItem(level, pos, new ItemStack(Items.EMERALD, 3 + rand.nextInt(4)));
		spawnLootItem(level, pos, new ItemStack(Items.GOLD_INGOT, 4 + rand.nextInt(5)));
		spawnLootItem(level, pos, new ItemStack(Items.DIAMOND, 1 + rand.nextInt(2)));
		spawnLootItem(level, pos, new ItemStack(Items.GOLDEN_CARROT, 8));
		// Mystery Prank Box or random Prank Gadget jackpot!
		ItemStack bonus = rand.nextBoolean()
				? ModBridge.createItemById(CustomItems.PRANK_MYSTERY_BOX)
				: ModBridge.createRandomPrankItem(rand);
		if (!bonus.isEmpty()) {
			spawnLootItem(level, pos, bonus);
		}

		SafetyUtils.spawnParticles(level, ParticleTypes.TOTEM_OF_UNDYING, pos.add(0, 0.8, 0), 25, 0.5, 0.6, 0.5, 0.15);
		String who = killer != null ? killer.getScoreboardName() : "The Guild";
		SafetyUtils.broadcastPrefixed(
				server,
				"💰 " + who + " caught a Loot Goblin! (+30 Coins killer, +15 Coins teammates + shiny loot!)",
				ChatFormatting.GREEN
		);
	}

	// =========================================================================
	// HELPERS
	// =========================================================================

	private static void resetAllRuntimeState(MinecraftServer server) {
		discardTrackedEntities(server, ACTIVE_GOBLINS);
		GOBLIN_HIT_COIN_COOLDOWN.clear();
		discardSupplyCrateAndGuards(server);

		if (frenzyBossBar != null) {
			frenzyBossBar.removeAllPlayers();
			frenzyBossBar = null;
		}
		bountyFrenzyActive = false;
		bountyFrenzyTicksRemaining = 0;

		FALLING_STARS.clear();
		STARLIGHT_CORES.clear();
		starsRemainingToSpawn = 0;
		starSpawnCooldown = 0;

		activeEventKey = null;
		activeEventTicksRemaining = 0;
	}

	private static void scheduleNextTimer(MinecraftServer server) {
		int intervalMinutes = TrioGuildMod.getConfig().eventIntervalMinutes;
		if (intervalMinutes <= 0) {
			ticksUntilNextEvent = -1;
			return;
		}
		int baseTicks = intervalMinutes * 60 * 20;
		double jitterFactor = 0.80 + server.overworld().getRandom().nextDouble() * 0.40; // ±20%
		ticksUntilNextEvent = Math.max(MIN_INTERVAL_TICKS, (int) Math.round(baseTicks * jitterFactor));
	}

	private static String pickNextRandomEvent(RandomSource rand) {
		List<String> pool = new ArrayList<>();
		for (String key : ALL_EVENTS) {
			if (!key.equals(lastEventKey)) {
				pool.add(key);
			}
		}
		if (pool.isEmpty()) {
			pool.addAll(ALL_EVENTS);
		}
		return pool.get(rand.nextInt(pool.size()));
	}

	private static int discardTrackedEntities(MinecraftServer server, Map<UUID, ResourceKey<Level>> tracked) {
		int discarded = 0;
		for (Map.Entry<UUID, ResourceKey<Level>> entry : tracked.entrySet()) {
			ServerLevel level = server.getLevel(entry.getValue());
			if (level == null) {
				continue;
			}
			Entity entity = level.getEntity(entry.getKey());
			if (entity != null && !entity.isRemoved()) {
				SafetyUtils.spawnParticles(level, ParticleTypes.POOF, entity.position().add(0, 0.5, 0), 10, 0.3, 0.3, 0.3, 0.05);
				entity.discard();
				discarded++;
			}
		}
		tracked.clear();
		return discarded;
	}

	private static Optional<BlockPos> findSafeSurfaceNear(ServerLevel level, BlockPos center, int minRadius, int maxRadius) {
		RandomSource rand = level.getRandom();
		for (int attempt = 0; attempt < 16; attempt++) {
			double angle = rand.nextDouble() * Math.PI * 2.0;
			double dist = minRadius + rand.nextDouble() * Math.max(1, maxRadius - minRadius);
			int x = center.getX() + (int) Math.round(Math.cos(angle) * dist);
			int z = center.getZ() + (int) Math.round(Math.sin(angle) * dist);
			BlockPos probe = new BlockPos(x, center.getY(), z);
			if (!level.isLoaded(probe)) {
				continue;
			}
			int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			BlockPos surfacePos = new BlockPos(x, surfaceY, z);
			if (SafetyUtils.isSafeLocation(level, surfacePos)) {
				return Optional.of(surfacePos);
			}
			Optional<BlockPos> fallback = SafetyUtils.findSafeLocationNear(level, new BlockPos(x, center.getY(), z), 2, 6);
			if (fallback.isPresent()) {
				return fallback;
			}
		}
		return Optional.empty();
	}

	private static List<ServerPlayer> getActiveSurvivalPlayers(MinecraftServer server) {
		List<ServerPlayer> list = new ArrayList<>();
		for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
			if (!sp.isSpectator() && sp.isAlive()) {
				list.add(sp);
			}
		}
		return list;
	}

	@Nullable
	private static ServerPlayer findNearestPlayerInLevel(ServerLevel level, Vec3 pos, double radius) {
		double radiusSq = radius * radius;
		ServerPlayer best = null;
		double bestDist = Double.MAX_VALUE;
		for (ServerPlayer sp : level.players()) {
			if (!sp.isSpectator() && sp.isAlive()) {
				double d = sp.position().distanceToSqr(pos);
				if (d <= radiusSq && d < bestDist) {
					bestDist = d;
					best = sp;
				}
			}
		}
		return best;
	}

	private static int applyTricksterEventBonus(GuildState state, UUID playerUuid, int baseCoins) {
		if (state.getRole(playerUuid) == GuildState.Role.TRICKSTER) {
			return (int) Math.round(baseCoins * 1.15);
		}
		return baseCoins;
	}

	private static void playGlobalSound(MinecraftServer server, net.minecraft.sounds.SoundEvent sound, float vol, float pitch) {
		for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
			SafetyUtils.playSoundToPlayer(sp, sound, vol, pitch);
		}
	}

	private static void spawnLootItem(ServerLevel level, Vec3 pos, ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return;
		}
		RandomSource rand = level.getRandom();
		double vx = (rand.nextDouble() - 0.5) * 0.22;
		double vz = (rand.nextDouble() - 0.5) * 0.22;
		ItemEntity item = new ItemEntity(level, pos.x, pos.y + 0.5, pos.z, stack.copy(), vx, 0.32, vz);
		item.setNoPickUpDelay();
		item.setGlowingTag(true);
		level.addFreshEntity(item);
	}

	private static void spawnEventFirework(ServerLevel level, Vec3 pos, int rgb) {
		ItemStack rocketStack = new ItemStack(Items.FIREWORK_ROCKET);
		FireworkExplosion explosion = new FireworkExplosion(
				FireworkExplosion.Shape.BURST,
				IntList.of(rgb, 0xFFFFFF),
				IntList.of(0x64FFDA),
				true,
				true
		);
		rocketStack.set(DataComponents.FIREWORKS, new Fireworks(1, List.of(explosion)));
		FireworkRocketEntity rocket = new FireworkRocketEntity(level, pos.x, pos.y, pos.z, rocketStack);
		rocket.addTag(TAG_SAFE_FIREWORK);
		level.addFreshEntity(rocket);
	}

	private static ItemStack createSupplyEnchantedBook(ServerLevel level, RandomSource rand) {
		ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
		try {
			Registry<Enchantment> registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
			int roll = rand.nextInt(3);
			ResourceKey<Enchantment> key = switch (roll) {
				case 0 -> Enchantments.UNBREAKING;
				case 1 -> Enchantments.EFFICIENCY;
				default -> Enchantments.FEATHER_FALLING;
			};
			int lvl = switch (roll) {
				case 0 -> 3;
				case 1 -> 4;
				default -> 4;
			};
			Optional<Holder.Reference<Enchantment>> holder = registry.get(key);
			if (holder.isPresent()) {
				ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
				mutable.set(holder.get(), lvl);
				book.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
			}
		} catch (Exception e) {
			TrioGuildMod.LOGGER.warn("Could not build supply drop enchanted book", e);
		}
		return book;
	}

	private static ItemStack dyedArmor(net.minecraft.world.item.Item item, int rgb) {
		ItemStack stack = new ItemStack(item);
		stack.set(DataComponents.DYED_COLOR, new DyedItemColor(rgb));
		CustomItems.setGlint(stack, true);
		return stack;
	}

	private static void equipNoDrop(Mob mob, EquipmentSlot slot, ItemStack stack) {
		mob.setItemSlot(slot, stack);
		mob.setDropChance(slot, 0.0f);
	}

	private static void setAttr(Mob mob, Holder<Attribute> attribute, double value) {
		AttributeInstance inst = mob.getAttribute(attribute);
		if (inst != null) {
			inst.setBaseValue(value);
		}
	}

	private static String displayName(String eventKey) {
		return switch (eventKey) {
			case EVENT_LOOT_GOBLIN -> "Loot Goblin Raid";
			case EVENT_STARFALL -> "Starfall Meteor Shower";
			case EVENT_SUPPLY_DROP -> "Chaos Supply Drop";
			case EVENT_BOUNTY_FRENZY -> "Bounty Frenzy (2x Coins)";
			default -> eventKey;
		};
	}

	private static String shortDimensionName(String dimId) {
		int idx = dimId.indexOf(':');
		return idx >= 0 ? dimId.substring(idx + 1) : dimId;
	}
}
