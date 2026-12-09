package com.trioguild.guild;

import com.trioguild.core.CustomItems;
import com.trioguild.core.GuildState;
import com.trioguild.core.ModBridge;
import com.trioguild.core.SafetyUtils;
import it.unimi.dsi.fastutil.ints.IntList;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityCombatEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages the TrioGuild collaborative Co-op Bounties (16 templates across 6 categories,
 * always keeping 3 active bounties), Guild XP level-ups, and celebratory rewards.
 */
public final class BountyManager {
	public static final int ACTIVE_BOUNTY_SLOTS = 3;
	public static final int REROLL_COST_COINS = 25;
	private static final long FREE_REROLL_COOLDOWN_TICKS = 10L * 60L * 20L; // 10 minutes

	public record BountyTemplate(
			String id,
			GuildState.BountyType type,
			String title,
			String description,
			int targetCount,
			int rewardCoins,
			int rewardXp
	) {
		public GuildState.BountyEntry toEntry() {
			return new GuildState.BountyEntry(
					id,
					type,
					title,
					description,
					targetCount,
					0,
					rewardCoins,
					rewardXp,
					false
			);
		}
	}

	private record LastPosition(ResourceKey<Level> dimension, Vec3 pos) {
	}

	private record PendingPlacement(
			UUID playerUuid,
			ResourceKey<Level> dimension,
			BlockPos targetPos,
			Block expectedBlock,
			boolean isLightBlock
	) {
	}

	public static final List<BountyTemplate> TEMPLATES = List.of(
			// COMBAT
			new BountyTemplate("combat_hostiles", GuildState.BountyType.COMBAT, "Night Watch",
					"Defeat any hostile mobs", 15, 35, 30),
			new BountyTemplate("combat_skeletons", GuildState.BountyType.COMBAT, "Bone Rattlers",
					"Defeat Skeletons, Strays, or Bogged", 8, 40, 35),
			new BountyTemplate("combat_creepers", GuildState.BountyType.COMBAT, "Creeper Patrol",
					"Defeat Creepers", 5, 45, 40),
			new BountyTemplate("combat_spiders", GuildState.BountyType.COMBAT, "Web Sweepers",
					"Defeat Spiders or Cave Spiders", 8, 35, 30),
			new BountyTemplate("combat_zombies", GuildState.BountyType.COMBAT, "Zombie Cleanup",
					"Defeat Zombies, Husks, or Drowned", 10, 35, 30),

			// MINING
			new BountyTemplate("mine_stone", GuildState.BountyType.MINING, "Tunnel Crew",
					"Mine Stone, Deepslate, or Cobblestone", 50, 30, 25),
			new BountyTemplate("mine_ores", GuildState.BountyType.MINING, "Ore Rush",
					"Mine any Ore block", 14, 45, 40),
			new BountyTemplate("mine_coal", GuildState.BountyType.MINING, "Fuel Depot",
					"Mine Coal Ore", 16, 35, 30),

			// EXPLORING
			new BountyTemplate("explore_walk", GuildState.BountyType.EXPLORING, "Trailblazers",
					"Travel blocks across the world", 600, 35, 30),
			new BountyTemplate("explore_high", GuildState.BountyType.EXPLORING, "Cloud Climbers",
					"Reach high altitude (Y >= 115)", 3, 35, 30),
			new BountyTemplate("explore_biomes", GuildState.BountyType.EXPLORING, "World Tour",
					"Discover different biomes across the trio", 3, 40, 35),

			// BUILDING
			new BountyTemplate("build_place", GuildState.BountyType.BUILDING, "Master Builders",
					"Place blocks while building", 64, 35, 30),
			new BountyTemplate("build_logs", GuildState.BountyType.BUILDING, "Timber Squad",
					"Chop any Log blocks", 32, 35, 30),
			new BountyTemplate("build_craft", GuildState.BountyType.BUILDING, "Workshop Hustle",
					"Place torches/lanterns/campfires or harvest crops", 20, 35, 30),

			// BOSS & PRANK
			new BountyTemplate("boss_any", GuildState.BountyType.BOSS, "Guild Bounty: Boss Hunt",
					"Summon and defeat any TrioGuild Custom Boss", 1, 75, 70),
			new BountyTemplate("prank_friends", GuildState.BountyType.PRANK, "Mischief Managed",
					"Trigger any Prank Gadget (harmlessly!)", 2, 35, 30)
	);

	private static final Set<Block> STONE_TIER_BLOCKS = Set.of(
			Blocks.STONE,
			Blocks.DEEPSLATE,
			Blocks.COBBLESTONE,
			Blocks.COBBLED_DEEPSLATE
	);

	private static final Set<Block> COAL_ORE_BLOCKS = Set.of(
			Blocks.COAL_ORE,
			Blocks.DEEPSLATE_COAL_ORE
	);

	private static final Set<Block> ALL_ORE_BLOCKS = Set.of(
			Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE,
			Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
			Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
			Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, Blocks.NETHER_GOLD_ORE,
			Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
			Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
			Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
			Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
			Blocks.NETHER_QUARTZ_ORE, Blocks.ANCIENT_DEBRIS
	);

	private static final Set<Block> LIGHT_BLOCKS = Set.of(
			Blocks.TORCH, Blocks.WALL_TORCH,
			Blocks.SOUL_TORCH,
			Blocks.LANTERN, Blocks.SOUL_LANTERN,
			Blocks.CAMPFIRE, Blocks.SOUL_CAMPFIRE
	);

	private static final Map<UUID, LastPosition> LAST_POSITIONS = new HashMap<>();
	private static final Map<UUID, Double> WALK_ACCUMULATOR = new HashMap<>();
	private static final Map<UUID, Long> LAST_ALTITUDE_CREDIT_TICK = new HashMap<>();
	private static final Set<String> DISCOVERED_BIOMES = ConcurrentHashMap.newKeySet();
	private static final Queue<PendingPlacement> PENDING_PLACEMENTS = new ArrayDeque<>();

	private static long lastFreeRerollTick = -FREE_REROLL_COOLDOWN_TICKS;
	private static boolean hooksRegistered = false;

	private BountyManager() {
	}

	/**
	 * Registers lightweight Fabric event hooks for Combat, Mining, and Building bounties.
	 */
	public static void registerHooks() {
		if (hooksRegistered) {
			return;
		}
		hooksRegistered = true;

		// Combat bounties
		ServerEntityCombatEvents.AFTER_KILLED_OTHER_ENTITY.register((world, entity, killedEntity, damageSource) -> {
			if (!(entity instanceof ServerPlayer killer)) {
				return;
			}
			MinecraftServer server = world.getServer();
			if (server == null) {
				return;
			}
			handleMobKill(server, killer, killedEntity);
		});

		// Mining, woodcutting, and crop harvesting bounties
		PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
				return;
			}
			MinecraftServer server = serverPlayer.level().getServer();
			if (server == null) {
				return;
			}
			handleBlockBreak(server, serverPlayer, state);
		});

		// Building block placement bounties (verified on next server tick so failed clicks never count)
		UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer) || serverPlayer.isSpectator()) {
				return InteractionResult.PASS;
			}
			ItemStack stack = serverPlayer.getItemInHand(hand);
			if (stack.isEmpty() || CustomItems.hasCustomId(stack)) {
				return InteractionResult.PASS;
			}
			if (!(stack.getItem() instanceof BlockItem blockItem)) {
				return InteractionResult.PASS;
			}
			Block block = blockItem.getBlock();
			BlockPos targetPos = hitResult.getBlockPos().relative(hitResult.getDirection());
			if (world.getBlockState(targetPos).isAir() || world.getBlockState(targetPos).canBeReplaced()) {
				if (PENDING_PLACEMENTS.size() < 64) {
					PENDING_PLACEMENTS.add(new PendingPlacement(
							serverPlayer.getUUID(),
							world.dimension(),
							targetPos.immutable(),
							block,
							isLightBlock(block)
					));
				}
			}
			return InteractionResult.PASS;
		});
	}

	private static boolean isLightBlock(Block block) {
		return LIGHT_BLOCKS.contains(block);
	}

	private static void handleMobKill(MinecraftServer server, ServerPlayer killer, LivingEntity killed) {
		if (killed instanceof Player) {
			return;
		}
		if (killed instanceof Enemy) {
			advanceById(server, "combat_hostiles", 1, killer);
		}
		EntityType<?> type = killed.getType();
		if (type == EntityTypes.SKELETON || type == EntityTypes.STRAY || type == EntityTypes.BOGGED) {
			advanceById(server, "combat_skeletons", 1, killer);
		} else if (type == EntityTypes.CREEPER) {
			advanceById(server, "combat_creepers", 1, killer);
		} else if (type == EntityTypes.SPIDER || type == EntityTypes.CAVE_SPIDER) {
			advanceById(server, "combat_spiders", 1, killer);
		} else if (type == EntityTypes.ZOMBIE || type == EntityTypes.HUSK || type == EntityTypes.DROWNED) {
			advanceById(server, "combat_zombies", 1, killer);
		}
	}

	private static void handleBlockBreak(MinecraftServer server, ServerPlayer player, BlockState state) {
		Block block = state.getBlock();
		if (STONE_TIER_BLOCKS.contains(block)) {
			advanceById(server, "mine_stone", 1, player);
		}
		if (ALL_ORE_BLOCKS.contains(block)) {
			advanceById(server, "mine_ores", 1, player);
		}
		if (COAL_ORE_BLOCKS.contains(block)) {
			advanceById(server, "mine_coal", 1, player);
		}
		if (state.is(BlockTags.LOGS)) {
			advanceById(server, "build_logs", 1, player);
		}
		if (state.is(BlockTags.CROPS)) {
			advanceById(server, "build_craft", 1, player);
		}
	}

	/**
	 * Server tick handler: verifies pending block placements and ticks exploration bounties every 20 ticks.
	 */
	public static void onServerTick(MinecraftServer server) {
		// 1. Verify deferred block placements
		while (!PENDING_PLACEMENTS.isEmpty()) {
			PendingPlacement pending = PENDING_PLACEMENTS.poll();
			ServerLevel level = server.getLevel(pending.dimension());
			if (level == null) {
				continue;
			}
			BlockState placed = level.getBlockState(pending.targetPos());
			if (!placed.isAir() && (placed.getBlock() == pending.expectedBlock() || pending.isLightBlock())) {
				ServerPlayer actor = server.getPlayerList().getPlayer(pending.playerUuid());
				advanceById(server, "build_place", 1, actor);
				if (pending.isLightBlock() || isLightBlock(placed.getBlock()) || placed.is(BlockTags.CAMPFIRES)) {
					advanceById(server, "build_craft", 1, actor);
				}
			}
		}

		// 2. Exploration bounties every 20 ticks (1 second)
		if (server.getTickCount() % 20 != 0) {
			return;
		}
		ensureActiveBounties(server);

		GuildState state = GuildState.get(server);
		boolean trackWalk = hasActiveBountyId(state, "explore_walk");
		boolean trackHigh = hasActiveBountyId(state, "explore_high");
		boolean trackBiomes = hasActiveBountyId(state, "explore_biomes");

		long now = server.getTickCount();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (player.isSpectator()) {
				continue;
			}
			UUID uuid = player.getUUID();
			ResourceKey<Level> dim = player.level().dimension();
			Vec3 currentPos = new Vec3(player.getX(), player.getY(), player.getZ());

			// Walk / Travel distance
			LastPosition prev = LAST_POSITIONS.put(uuid, new LastPosition(dim, currentPos));
			if (trackWalk && prev != null && prev.dimension().equals(dim)) {
				double dist = prev.pos().distanceTo(currentPos);
				// Ignore tiny jitter and ignore warps/teleports (>40 blocks/sec)
				if (dist > 0.4 && dist < 40.0) {
					double total = WALK_ACCUMULATOR.getOrDefault(uuid, 0.0) + dist;
					int wholeBlocks = (int) total;
					if (wholeBlocks >= 1) {
						WALK_ACCUMULATOR.put(uuid, total - wholeBlocks);
						advanceById(server, "explore_walk", wholeBlocks, player);
					} else {
						WALK_ACCUMULATOR.put(uuid, total);
					}
				}
			}

			// Altitude >= 115 (1 credit per player every 10 seconds while high so solo/duo/trio can all finish)
			if (trackHigh && player.getY() >= 115.0) {
				long lastCredit = LAST_ALTITUDE_CREDIT_TICK.getOrDefault(uuid, -200L);
				if (now - lastCredit >= 200L) {
					LAST_ALTITUDE_CREDIT_TICK.put(uuid, now);
					advanceById(server, "explore_high", 1, player);
				}
			}

			// World Tour: unique biomes discovered across the trio
			if (trackBiomes) {
				Optional<String> biomeId = player.level()
						.getBiome(player.blockPosition())
						.unwrapKey()
						.map(key -> key.identifier().toString());
				if (biomeId.isPresent() && DISCOVERED_BIOMES.add(biomeId.get())) {
					advanceById(server, "explore_biomes", 1, player);
				}
			}
		}
	}

	/**
	 * Ensures exactly {@link #ACTIVE_BOUNTY_SLOTS} active non-completed bounties exist in {@link GuildState}.
	 */
	public static void ensureActiveBounties(MinecraftServer server) {
		if (server == null) {
			return;
		}
		GuildState state = GuildState.get(server);
		List<GuildState.BountyEntry> active = state.getActiveBounties();
		boolean changed = active.removeIf(GuildState.BountyEntry::isCompleted);

		while (active.size() > ACTIVE_BOUNTY_SLOTS) {
			active.remove(active.size() - 1);
			changed = true;
		}

		while (active.size() < ACTIVE_BOUNTY_SLOTS) {
			BountyTemplate next = pickFreshTemplate(server, active, Set.of());
			active.add(next.toEntry());
			changed = true;
		}

		if (changed) {
			state.setDirty();
		}
	}

	/**
	 * Replaces all 3 active bounties with fresh non-duplicate templates.
	 */
	public static void rerollBounties(MinecraftServer server) {
		if (server == null) {
			return;
		}
		GuildState state = GuildState.get(server);
		Set<String> oldIds = new HashSet<>();
		for (GuildState.BountyEntry entry : state.getActiveBounties()) {
			oldIds.add(entry.getId());
		}

		List<GuildState.BountyEntry> fresh = new ArrayList<>(ACTIVE_BOUNTY_SLOTS);
		for (int i = 0; i < ACTIVE_BOUNTY_SLOTS; i++) {
			BountyTemplate picked = pickFreshTemplate(server, fresh, oldIds);
			fresh.add(picked.toEntry());
		}
		DISCOVERED_BIOMES.clear();
		LAST_ALTITUDE_CREDIT_TICK.clear();
		state.setActiveBounties(fresh);

		SafetyUtils.broadcastPrefixed(
				server,
				"📜 Co-op Bounties have been rerolled! Open your Guild Tome to view the 3 new bounties.",
				ChatFormatting.AQUA
		);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			SafetyUtils.playSoundToPlayer(player, SoundEvents.AMETHYST_BLOCK_CHIME, 0.8f, 1.1f);
		}
	}

	public static boolean isFreeRerollAvailable(MinecraftServer server) {
		if (server == null) {
			return false;
		}
		return (server.getTickCount() - lastFreeRerollTick) >= FREE_REROLL_COOLDOWN_TICKS;
	}

	public static long getFreeRerollCooldownSeconds(MinecraftServer server) {
		if (server == null) {
			return 0L;
		}
		long elapsed = server.getTickCount() - lastFreeRerollTick;
		if (elapsed >= FREE_REROLL_COOLDOWN_TICKS) {
			return 0L;
		}
		return (FREE_REROLL_COOLDOWN_TICKS - elapsed + 19L) / 20L;
	}

	public static void markFreeRerollUsed(MinecraftServer server) {
		if (server != null) {
			lastFreeRerollTick = server.getTickCount();
		}
	}

	/**
	 * Cross-module bridge entry point ({@link ModBridge#recordBountyProgress}).
	 * Increments any active bounty matching {@code type}.
	 */
	public static void recordProgress(
			MinecraftServer server,
			GuildState.BountyType type,
			int amount,
			@Nullable ServerPlayer actor
	) {
		if (server == null || type == null || amount <= 0) {
			return;
		}
		ensureActiveBounties(server);
		GuildState state = GuildState.get(server);
		List<GuildState.BountyEntry> snapshot = new ArrayList<>(state.getActiveBounties());
		for (GuildState.BountyEntry entry : snapshot) {
			if (!entry.isCompleted() && entry.getType() == type) {
				advanceEntry(server, state, entry, amount, actor);
			}
		}
	}

	/**
	 * Increments a specific active bounty by its template ID.
	 */
	public static void advanceById(
			MinecraftServer server,
			String bountyId,
			int amount,
			@Nullable ServerPlayer actor
	) {
		if (server == null || bountyId == null || amount <= 0) {
			return;
		}
		GuildState state = GuildState.get(server);
		List<GuildState.BountyEntry> snapshot = new ArrayList<>(state.getActiveBounties());
		for (GuildState.BountyEntry entry : snapshot) {
			if (!entry.isCompleted() && bountyId.equals(entry.getId())) {
				advanceEntry(server, state, entry, amount, actor);
			}
		}
	}

	private static void advanceEntry(
			MinecraftServer server,
			GuildState state,
			GuildState.BountyEntry entry,
			int amount,
			@Nullable ServerPlayer actor
	) {
		int oldProgress = entry.getProgress();
		int target = entry.getTargetCount();
		int newProgress = Math.min(target, oldProgress + amount);
		if (newProgress == oldProgress) {
			return;
		}

		entry.setProgress(newProgress);
		state.setDirty();

		if (newProgress >= target) {
			completeBounty(server, state, entry);
			return;
		}

		// Show subtle actionbar milestone update every ~25% (or every step when target <= 5)
		int oldQuarter = (oldProgress * 4) / target;
		int newQuarter = (newProgress * 4) / target;
		if (target <= 5 || newQuarter > oldQuarter) {
			Component progressBar = Component.literal("📜 " + entry.getTitle() + ": ")
					.withStyle(ChatFormatting.YELLOW)
					.append(Component.literal(newProgress + "/" + target).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD));
			if (actor != null) {
				SafetyUtils.sendActionBar(actor, progressBar);
			} else {
				for (ServerPlayer player : server.getPlayerList().getPlayers()) {
					SafetyUtils.sendActionBar(player, progressBar);
				}
			}
		}
	}

	private static void completeBounty(MinecraftServer server, GuildState state, GuildState.BountyEntry completed) {
		completed.setCompleted(true);
		boolean frenzy = ModBridge.isBountyFrenzyActive();
		int multiplier = frenzy ? 2 : 1;

		int baseCoins = completed.getRewardCoins() * multiplier;
		int xpGain = completed.getRewardXp() * multiplier;

		List<ServerPlayer> online = server.getPlayerList().getPlayers();
		for (ServerPlayer player : online) {
			GuildState.Role role = state.getRole(player.getUUID());
			double roleMult = RoleManager.getBountyCoinMultiplier(role, completed.getType());
			int playerCoins = (int) Math.round(baseCoins * roleMult);
			state.addCoins(player.getUUID(), playerCoins);

			SafetyUtils.playSoundToPlayer(
					player,
					frenzy ? SoundEvents.UI_TOAST_CHALLENGE_COMPLETE : SoundEvents.EXPERIENCE_ORB_PICKUP,
					0.9f,
					frenzy ? 1.0f : 1.25f
			);

			String bonusNote = roleMult > 1.0 ? " (includes +15% Role Bonus!)" : "";
			SafetyUtils.sendActionBar(
					player,
					"✔ Bounty Complete! +" + playerCoins + " Coins" + bonusNote,
					ChatFormatting.GOLD
			);
			if (frenzy) {
				spawnCelebrationFirework(player);
			}
		}

		String frenzyTag = frenzy ? " ⚡ [2x BOUNTY FRENZY!]" : "";
		SafetyUtils.broadcast(
				server,
				SafetyUtils.prefix().copy()
						.append(Component.literal("📜 Co-op Bounty Complete: ").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
						.append(Component.literal(completed.getTitle()).withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
						.append(Component.literal(" — +" + baseCoins + " Coins & +" + xpGain + " Guild XP!" + frenzyTag)
								.withStyle(ChatFormatting.GOLD))
		);

		// Reset biome/altitude helper state if one of those completed
		if ("explore_biomes".equals(completed.getId())) {
			DISCOVERED_BIOMES.clear();
		} else if ("explore_high".equals(completed.getId())) {
			LAST_ALTITUDE_CREDIT_TICK.clear();
		}

		// Replace completed bounty immediately with a fresh non-duplicate template
		List<GuildState.BountyEntry> active = state.getActiveBounties();
		int idx = active.indexOf(completed);
		Set<String> avoid = Set.of(completed.getId());
		BountyTemplate replacement = pickFreshTemplate(server, active, avoid);
		if (idx >= 0) {
			active.set(idx, replacement.toEntry());
		} else {
			active.remove(completed);
			active.add(replacement.toEntry());
		}
		state.setDirty();

		// Award Guild XP (and process any Guild Level-Ups)
		awardGuildXp(server, xpGain);
	}

	/**
	 * Adds Guild XP and broadcasts celebratory milestones + bonus coins on any level-up.
	 */
	public static void awardGuildXp(MinecraftServer server, int xpAmount) {
		if (server == null || xpAmount <= 0) {
			return;
		}
		GuildState state = GuildState.get(server);
		int previousLevel = state.getGuildLevel();
		int levelsGained = state.addGuildXp(xpAmount);
		if (levelsGained <= 0) {
			return;
		}

		for (int level = previousLevel + 1; level <= state.getGuildLevel(); level++) {
			int bonusCoins = getLevelUpCoinBonus(level);
			String milestoneTitle = getMilestoneTitle(level);

			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				state.addCoins(player.getUUID(), bonusCoins);
				SafetyUtils.playSoundToPlayer(player, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.0f);
				spawnCelebrationFirework(player);
			}

			String milestoneSuffix = milestoneTitle != null ? " Unlocked: " + milestoneTitle + "!" : "";
			SafetyUtils.broadcast(
					server,
					SafetyUtils.prefix().copy()
							.append(Component.literal("⭐ GUILD LEVEL UP! ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
							.append(Component.literal("Your guild reached Level " + level + "!")
									.withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
							.append(Component.literal(milestoneSuffix + " Everyone earned +" + bonusCoins + " bonus Guild Coins!")
									.withStyle(ChatFormatting.GREEN))
			);
		}
	}

	public static int getLevelUpCoinBonus(int level) {
		return switch (level) {
			case 2 -> 25;
			case 4 -> 35;
			case 6 -> 50;
			default -> 25;
		};
	}

	@Nullable
	public static String getMilestoneTitle(int level) {
		return switch (level) {
			case 2 -> "🌟 Rising Trio";
			case 4 -> "⚡ Prank Masters";
			case 6 -> "🛡 Boss Slayers";
			default -> null;
		};
	}

	/**
	 * Launches a harmless celebratory firework rocket above a player.
	 */
	public static void spawnCelebrationFirework(ServerPlayer player) {
		if (player == null) {
			return;
		}
		ServerLevel level = player.level();
		ItemStack rocket = new ItemStack(Items.FIREWORK_ROCKET);
		FireworkExplosion explosion = new FireworkExplosion(
				FireworkExplosion.Shape.STAR,
				IntList.of(0xFFD700, 0x55FFFF, 0xFF55FF),
				IntList.of(0xFFFFFF),
				true,
				true
		);
		rocket.set(DataComponents.FIREWORKS, new Fireworks(1, List.of(explosion)));

		FireworkRocketEntity entity = new FireworkRocketEntity(
				level,
				player.getX(),
				player.getY() + 1.8,
				player.getZ(),
				rocket
		);
		entity.addTag("trioguild_safe_firework");
		level.addFreshEntity(entity);
		SafetyUtils.spawnParticles(
				level,
				ParticleTypes.FIREWORK,
				new Vec3(player.getX(), player.getY() + 1.5, player.getZ()),
				12,
				0.4,
				0.4,
				0.4,
				0.08
		);
	}

	private static boolean hasActiveBountyId(GuildState state, String id) {
		for (GuildState.BountyEntry entry : state.getActiveBounties()) {
			if (!entry.isCompleted() && id.equals(entry.getId())) {
				return true;
			}
		}
		return false;
	}

	private static BountyTemplate pickFreshTemplate(
			MinecraftServer server,
			List<GuildState.BountyEntry> currentActive,
			Set<String> avoidIds
	) {
		Set<String> activeIds = new HashSet<>();
		Set<GuildState.BountyType> activeTypes = new HashSet<>();
		for (GuildState.BountyEntry entry : currentActive) {
			if (!entry.isCompleted()) {
				activeIds.add(entry.getId());
				activeTypes.add(entry.getType());
			}
		}

		// Prefer templates that are neither active, avoided, nor duplicating an active category
		List<BountyTemplate> preferred = new ArrayList<>();
		List<BountyTemplate> fallback = new ArrayList<>();
		for (BountyTemplate template : TEMPLATES) {
			if (activeIds.contains(template.id())) {
				continue;
			}
			fallback.add(template);
			if (!avoidIds.contains(template.id()) && !activeTypes.contains(template.type())) {
				preferred.add(template);
			}
		}

		List<BountyTemplate> pool = !preferred.isEmpty() ? preferred : (!fallback.isEmpty() ? fallback : TEMPLATES);
		int index = server.overworld().getRandom().nextInt(pool.size());
		return pool.get(index);
	}

	/**
	 * Builds a visual 10-segment progress bar string such as {@code [█████░░░░░] 5/10}.
	 */
	public static String formatProgressBar(int progress, int target) {
		int safeTarget = Math.max(1, target);
		int filled = Math.min(10, Math.max(0, (progress * 10) / safeTarget));
		StringBuilder sb = new StringBuilder("[");
		for (int i = 0; i < 10; i++) {
			sb.append(i < filled ? '█' : '░');
		}
		sb.append("] ").append(progress).append('/').append(safeTarget);
		return sb.toString();
	}

	public static List<BountyTemplate> getTemplates() {
		return Collections.unmodifiableList(TEMPLATES);
	}

	public static void clearState() {
		LAST_POSITIONS.clear();
		WALK_ACCUMULATOR.clear();
		LAST_ALTITUDE_CREDIT_TICK.clear();
		DISCOVERED_BIOMES.clear();
		PENDING_PLACEMENTS.clear();
		lastFreeRerollTick = -FREE_REROLL_COOLDOWN_TICKS;
	}
}
