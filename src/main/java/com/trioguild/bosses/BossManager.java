package com.trioguild.bosses;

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
import net.minecraft.core.particles.ParticleOptions;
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
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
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
import net.minecraft.world.entity.animal.golem.IronGolem;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Phantom;
import net.minecraft.world.entity.monster.Silverfish;
import net.minecraft.world.entity.monster.cubemob.MagmaCube;
import net.minecraft.world.entity.monster.skeleton.WitherSkeleton;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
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
 * Manages TrioGuild's 3 Scaled Multi-Phase Custom Bosses (100% build-safe, zero block breaking,
 * zero fire spread, scaled HP for 1–3 players, BossBars, telegraphed attacks, rewards, and refunds).
 */
public final class BossManager {
	public static final String TAG_BOSS = "trioguild_boss";
	public static final String TAG_MINION = "trioguild_boss_minion";
	private static final String TAG_SAFE_FIREWORK = "trioguild_safe_firework";

	private static final double MIN_BOSS_SPACING = 64.0;
	private static final double BOSS_BAR_RANGE = 64.0;
	private static final double ABANDON_RANGE = 96.0;
	private static final int ABANDON_TICKS = 2400; // 120 seconds

	public enum BossType {
		GOLEM(
				BossItems.BOSS_GOLEM,
				"The Gilded Golem",
				1,
				180.0,
				90,
				80,
				ChatFormatting.GOLD,
				BossEvent.BossBarColor.YELLOW,
				BossEvent.BossBarOverlay.NOTCHED_10
		),
		PHANTOM(
				BossItems.BOSS_PHANTOM,
				"The Phantom Warlord",
				2,
				260.0,
				160,
				140,
				ChatFormatting.LIGHT_PURPLE,
				BossEvent.BossBarColor.PURPLE,
				BossEvent.BossBarOverlay.NOTCHED_10
		),
		EMBER(
				BossItems.BOSS_EMBER,
				"The Ember Matriarch",
				3,
				360.0,
				260,
				220,
				ChatFormatting.RED,
				BossEvent.BossBarColor.RED,
				BossEvent.BossBarOverlay.NOTCHED_12
		);

		final String key;
		final String displayName;
		final int tier;
		final double baseHp;
		final int rewardCoins;
		final int rewardXp;
		final ChatFormatting color;
		final BossEvent.BossBarColor barColor;
		final BossEvent.BossBarOverlay barOverlay;

		BossType(
				String key,
				String displayName,
				int tier,
				double baseHp,
				int rewardCoins,
				int rewardXp,
				ChatFormatting color,
				BossEvent.BossBarColor barColor,
				BossEvent.BossBarOverlay barOverlay
		) {
			this.key = key;
			this.displayName = displayName;
			this.tier = tier;
			this.baseHp = baseHp;
			this.rewardCoins = rewardCoins;
			this.rewardXp = rewardXp;
			this.color = color;
			this.barColor = barColor;
			this.barOverlay = barOverlay;
		}

		@Nullable
		public static BossType fromKey(@Nullable String raw) {
			if (raw == null || raw.isBlank()) {
				return null;
			}
			String normalized = raw.trim().toLowerCase(Locale.ROOT);
			return switch (normalized) {
				case "golem", "gilded_golem", "tier1", "1" -> GOLEM;
				case "phantom", "phantom_warlord", "tier2", "2" -> PHANTOM;
				case "ember", "ember_matriarch", "tier3", "3" -> EMBER;
				default -> null;
			};
		}
	}

	private enum HazardKind {
		GOLEM_TREMOR,
		PHANTOM_VOID_PULSE,
		EMBER_FLAME_RING,
		EMBER_METEOR_STRIKE,
		EMBER_SUPERNOVA
	}

	private static final class TelegraphedHazard {
		final HazardKind kind;
		final Vec3 center;
		final double radius;
		final float damage;
		final int totalTicks;
		int remainingTicks;

		TelegraphedHazard(HazardKind kind, Vec3 center, double radius, float damage, int telegraphTicks) {
			this.kind = kind;
			this.center = center;
			this.radius = radius;
			this.damage = damage;
			this.totalTicks = telegraphTicks;
			this.remainingTicks = telegraphTicks;
		}
	}

	private static final class BossProjectile {
		final UUID entityUuid;
		final UUID bossUuid;
		final ResourceKey<Level> dimension;
		final float damage;
		final ParticleOptions trailParticle;
		int ticksLived = 0;

		BossProjectile(UUID entityUuid, UUID bossUuid, ResourceKey<Level> dimension, float damage, ParticleOptions trailParticle) {
			this.entityUuid = entityUuid;
			this.bossUuid = bossUuid;
			this.dimension = dimension;
			this.damage = damage;
			this.trailParticle = trailParticle;
		}
	}

	private static final class ActiveBoss {
		final UUID entityUuid;
		final BossType type;
		final ResourceKey<Level> dimension;
		final ServerBossEvent bossBar;
		@Nullable
		final UUID summonerUuid;
		final boolean refundKeyOnAbandon;
		final Set<UUID> minionUuids = new HashSet<>();
		final List<TelegraphedHazard> hazards = new ArrayList<>();

		int phase = 1;
		int primaryCooldown = 80;
		int secondaryCooldown = 120;
		int teleportCooldown = 100;
		int ticksWithoutNearbyPlayer = 0;
		Vec3 lastKnownPos;
		boolean rewardsGranted = false;

		ActiveBoss(
				UUID entityUuid,
				BossType type,
				ResourceKey<Level> dimension,
				ServerBossEvent bossBar,
				@Nullable UUID summonerUuid,
				boolean refundKeyOnAbandon,
				Vec3 initialPos
		) {
			this.entityUuid = entityUuid;
			this.type = type;
			this.dimension = dimension;
			this.bossBar = bossBar;
			this.summonerUuid = summonerUuid;
			this.refundKeyOnAbandon = refundKeyOnAbandon;
			this.lastKnownPos = initialPos;
		}
	}

	private static final Map<UUID, ActiveBoss> ACTIVE_BOSSES = new HashMap<>();
	private static final Map<UUID, BossProjectile> TRACKED_PROJECTILES = new HashMap<>();

	private BossManager() {
	}

	// === Query & Bridge Methods ===

	public static boolean isAnyBossActiveNear(ServerLevel level, Vec3 pos, double radius) {
		if (level == null || pos == null || ACTIVE_BOSSES.isEmpty()) {
			return false;
		}
		ResourceKey<Level> dim = level.dimension();
		double radiusSq = radius * radius;
		for (ActiveBoss boss : ACTIVE_BOSSES.values()) {
			if (!boss.dimension.equals(dim)) {
				continue;
			}
			Entity entity = level.getEntity(boss.entityUuid);
			Vec3 bossPos = entity != null ? entity.position() : boss.lastKnownPos;
			if (bossPos != null && bossPos.distanceToSqr(pos) <= radiusSq) {
				return true;
			}
		}
		return false;
	}

	public static boolean isAnyBossActive(MinecraftServer server) {
		return !ACTIVE_BOSSES.isEmpty();
	}

	public static boolean isCustomBoss(Entity entity) {
		return entity != null && (ACTIVE_BOSSES.containsKey(entity.getUUID()) || entity.entityTags().contains(TAG_BOSS));
	}

	public static boolean isBossMinion(Entity entity) {
		return entity != null && entity.entityTags().contains(TAG_MINION);
	}

	/**
	 * Direct spawn entry point for {@link ModBridge#spawnBoss} ({@code /guild admin boss spawn <golem|phantom|ember>}).
	 */
	public static String spawnBoss(MinecraftServer server, ServerLevel level, Vec3 pos, String bossKey) {
		BossType type = BossType.fromKey(bossKey);
		if (type == null) {
			return "Unknown boss '" + bossKey + "'. Use: golem, phantom, or ember.";
		}
		Optional<BlockPos> spawnSpot = findOpenBossSpot(level, BlockPos.containing(pos.x, pos.y, pos.z));
		if (spawnSpot.isEmpty()) {
			return "Not enough open space (need 3x3x4 clear air) to summon " + type.displayName + "!";
		}
		Vec3 finalPos = new Vec3(spawnSpot.get().getX() + 0.5, spawnSpot.get().getY(), spawnSpot.get().getZ() + 0.5);
		ActiveBoss spawned = spawnBossInternal(server, level, finalPos, type, null, false);
		if (spawned == null) {
			return "Failed to spawn " + type.displayName + ".";
		}
		return "Summoned " + type.displayName + " (Tier " + type.tier + ")!";
	}

	// === Summon Key Interaction Hooks ===

	public static InteractionResult onUseItem(Player player, Level world, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);
		String customId = CustomItems.getCustomId(stack);
		String bossKey = BossItems.bossKeyFromItemId(customId);
		if (bossKey == null) {
			return InteractionResult.PASS;
		}
		if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
			return InteractionResult.SUCCESS;
		}
		Vec3 targetPos = player.position().add(player.getLookAngle().multiply(4.0, 0.0, 4.0));
		return trySummonWithKey(serverPlayer, (ServerLevel) world, stack, bossKey, targetPos);
	}

	/**
	 * Prevents right-clicking a block with a Boss Summon Key (like {@code GOLD_BLOCK}) from placing it,
	 * and instead summons the boss near the clicked spot.
	 */
	public static InteractionResult onUseBlock(Player player, Level world, InteractionHand hand, BlockHitResult hitResult) {
		ItemStack stack = player.getItemInHand(hand);
		String customId = CustomItems.getCustomId(stack);
		String bossKey = BossItems.bossKeyFromItemId(customId);
		if (bossKey == null) {
			return InteractionResult.PASS;
		}
		if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
			return InteractionResult.SUCCESS;
		}
		BlockPos clicked = hitResult.getBlockPos().relative(hitResult.getDirection());
		Vec3 targetPos = new Vec3(clicked.getX() + 0.5, clicked.getY(), clicked.getZ() + 0.5);
		return trySummonWithKey(serverPlayer, (ServerLevel) world, stack, bossKey, targetPos);
	}

	private static InteractionResult trySummonWithKey(
			ServerPlayer player,
			ServerLevel level,
			ItemStack keyStack,
			String bossKey,
			Vec3 requestedPos
	) {
		BossType type = BossType.fromKey(bossKey);
		if (type == null) {
			return InteractionResult.PASS;
		}
		MinecraftServer server = level.getServer();
		if (server == null) {
			return InteractionResult.PASS;
		}

		if (isAnyBossActiveNear(level, player.position(), MIN_BOSS_SPACING)) {
			SafetyUtils.sendActionBar(player, "⚠ A TrioGuild Boss is already active nearby!", ChatFormatting.RED);
			SafetyUtils.playSoundToPlayer(player, SoundEvents.VILLAGER_NO, 0.9f, 1.0f);
			return InteractionResult.FAIL;
		}

		BlockPos origin = BlockPos.containing(requestedPos.x, requestedPos.y, requestedPos.z);
		Optional<BlockPos> openSpot = findOpenBossSpot(level, origin);
		if (openSpot.isEmpty()) {
			openSpot = findOpenBossSpot(level, player.blockPosition());
		}
		if (openSpot.isEmpty()) {
			SafetyUtils.sendPrefixedChat(
					player,
					"⚠ Need more open outdoor space (3×3×4 clear area) to summon " + type.displayName + "!",
					ChatFormatting.RED
			);
			SafetyUtils.playSoundToPlayer(player, SoundEvents.VILLAGER_NO, 0.9f, 1.0f);
			return InteractionResult.FAIL;
		}

		Vec3 spawnPos = new Vec3(openSpot.get().getX() + 0.5, openSpot.get().getY(), openSpot.get().getZ() + 0.5);
		ActiveBoss boss = spawnBossInternal(server, level, spawnPos, type, player.getUUID(), true);
		if (boss == null) {
			SafetyUtils.sendPrefixedChat(player, "Could not summon boss here. Try an open spot nearby!", ChatFormatting.RED);
			return InteractionResult.FAIL;
		}

		if (!player.isCreative()) {
			keyStack.shrink(1);
		}
		return InteractionResult.SUCCESS;
	}

	@Nullable
	private static ActiveBoss spawnBossInternal(
			MinecraftServer server,
			ServerLevel level,
			Vec3 spawnPos,
			BossType type,
			@Nullable UUID summonerUuid,
			boolean refundOnAbandon
	) {
		int nearbyPlayers = countPlayersNear(level, spawnPos, 48.0);
		int scaledPlayerCount = Math.max(1, Math.min(3, nearbyPlayers));
		ModConfig config = TrioGuildMod.getConfig();
		double hpMultiplier = 1.0 + Math.max(0, scaledPlayerCount - 1) * config.bossHpScalePerExtraPlayer;
		double scaledHp = Math.round(type.baseHp * hpMultiplier);

		Mob bossEntity = createBossEntity(level, spawnPos, type, scaledHp);
		if (bossEntity == null) {
			return null;
		}

		level.addFreshEntity(bossEntity);

		Component barTitle = Component.literal("✦ " + type.displayName + " [Tier " + type.tier + "]")
				.withStyle(type.color, ChatFormatting.BOLD);
		ServerBossEvent bossBar = new ServerBossEvent(
				UUID.randomUUID(),
				barTitle,
				type.barColor,
				type.barOverlay
		);
		bossBar.setProgress(1.0f);

		ActiveBoss active = new ActiveBoss(
				bossEntity.getUUID(),
				type,
				level.dimension(),
				bossBar,
				summonerUuid,
				refundOnAbandon,
				spawnPos
		);
		ACTIVE_BOSSES.put(bossEntity.getUUID(), active);

		updateBossBarViewers(level, active, bossEntity);

		// Dramatic summon sound & particles (100% build-safe)
		SafetyUtils.playSoundAt(level, spawnPos, SoundEvents.LIGHTNING_BOLT_THUNDER, SoundSource.HOSTILE, 1.3f, 0.9f);
		SafetyUtils.playSoundAt(level, spawnPos, SoundEvents.WARDEN_ROAR, SoundSource.HOSTILE, 1.0f, 1.1f);
		SafetyUtils.spawnParticles(level, ParticleTypes.EXPLOSION_EMITTER, spawnPos.add(0, 1.2, 0), 2, 0.5, 0.5, 0.5, 0.0);
		spawnParticleRing(level, ParticleTypes.END_ROD, spawnPos.add(0, 0.4, 0), 3.2, 32);

		SafetyUtils.broadcastPrefixed(
				server,
				"⚔ " + type.displayName + " (Tier " + type.tier + ", " + (int) scaledHp + " HP for "
						+ scaledPlayerCount + "p) has been summoned! Boss Gravestones are active!",
				type.color
		);

		return active;
	}

	@Nullable
	private static Mob createBossEntity(ServerLevel level, Vec3 pos, BossType type, double scaledHp) {
		return switch (type) {
			case GOLEM -> createGildedGolem(level, pos, scaledHp);
			case PHANTOM -> createPhantomWarlord(level, pos, scaledHp);
			case EMBER -> createEmberMatriarch(level, pos, scaledHp);
		};
	}

	@Nullable
	private static Mob createGildedGolem(ServerLevel level, Vec3 pos, double scaledHp) {
		IronGolem golem = EntityTypes.IRON_GOLEM.create(level, EntitySpawnReason.EVENT);
		if (golem == null) {
			return null;
		}
		golem.snapTo(pos.x, pos.y, pos.z, 0.0f, 0.0f);
		golem.setPlayerCreated(false);
		golem.setPersistenceRequired();
		setAttr(golem, Attributes.MAX_HEALTH, scaledHp);
		setAttr(golem, Attributes.MOVEMENT_SPEED, 0.30);
		setAttr(golem, Attributes.KNOCKBACK_RESISTANCE, 0.85);
		setAttr(golem, Attributes.ATTACK_DAMAGE, 7.0);
		setAttr(golem, Attributes.SCALE, 1.22);
		setAttr(golem, Attributes.FOLLOW_RANGE, 48.0);
		golem.setHealth((float) scaledHp);
		golem.setCustomName(Component.literal("✦ The Gilded Golem [Tier 1]").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
		golem.setCustomNameVisible(true);
		golem.setGlowingTag(true);
		golem.addTag(TAG_BOSS);
		golem.addTag("trioguild_boss_golem");
		return golem;
	}

	@Nullable
	private static Mob createPhantomWarlord(ServerLevel level, Vec3 pos, double scaledHp) {
		WitherSkeleton warlord = EntityTypes.WITHER_SKELETON.create(level, EntitySpawnReason.EVENT);
		if (warlord == null) {
			return null;
		}
		warlord.snapTo(pos.x, pos.y, pos.z, 0.0f, 0.0f);
		warlord.setPersistenceRequired();
		setAttr(warlord, Attributes.MAX_HEALTH, scaledHp);
		setAttr(warlord, Attributes.MOVEMENT_SPEED, 0.30);
		setAttr(warlord, Attributes.KNOCKBACK_RESISTANCE, 0.70);
		setAttr(warlord, Attributes.ATTACK_DAMAGE, 7.5);
		setAttr(warlord, Attributes.SCALE, 1.20);
		setAttr(warlord, Attributes.FOLLOW_RANGE, 52.0);
		warlord.setHealth((float) scaledHp);

		// Enchanted purple warlord gear (0% drop chance)
		ItemStack sword = CustomItems.setGlint(new ItemStack(Items.DIAMOND_SWORD), true);
		ItemStack helm = CustomItems.setGlint(new ItemStack(Items.NETHERITE_HELMET), true);
		ItemStack chest = dyedArmor(Items.LEATHER_CHESTPLATE, 0x6A1B9A);
		ItemStack legs = dyedArmor(Items.LEATHER_LEGGINGS, 0x4A148C);
		ItemStack boots = dyedArmor(Items.LEATHER_BOOTS, 0x311B92);
		equipNoDrop(warlord, EquipmentSlot.MAINHAND, sword);
		equipNoDrop(warlord, EquipmentSlot.HEAD, helm);
		equipNoDrop(warlord, EquipmentSlot.CHEST, chest);
		equipNoDrop(warlord, EquipmentSlot.LEGS, legs);
		equipNoDrop(warlord, EquipmentSlot.FEET, boots);

		warlord.setCustomName(Component.literal("✦ The Phantom Warlord [Tier 2]").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
		warlord.setCustomNameVisible(true);
		warlord.setGlowingTag(true);
		warlord.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 20 * 600, 0, false, false));
		warlord.addTag(TAG_BOSS);
		warlord.addTag("trioguild_boss_phantom");
		return warlord;
	}

	@Nullable
	private static Mob createEmberMatriarch(ServerLevel level, Vec3 pos, double scaledHp) {
		WitherSkeleton matriarch = EntityTypes.WITHER_SKELETON.create(level, EntitySpawnReason.EVENT);
		if (matriarch == null) {
			return null;
		}
		matriarch.snapTo(pos.x, pos.y, pos.z, 0.0f, 0.0f);
		matriarch.setPersistenceRequired();
		setAttr(matriarch, Attributes.MAX_HEALTH, scaledHp);
		setAttr(matriarch, Attributes.MOVEMENT_SPEED, 0.29);
		setAttr(matriarch, Attributes.KNOCKBACK_RESISTANCE, 0.90);
		setAttr(matriarch, Attributes.ATTACK_DAMAGE, 8.5);
		setAttr(matriarch, Attributes.SCALE, 1.38);
		setAttr(matriarch, Attributes.FOLLOW_RANGE, 56.0);
		matriarch.setHealth((float) scaledHp);

		equipNoDrop(matriarch, EquipmentSlot.MAINHAND, CustomItems.setGlint(new ItemStack(Items.NETHERITE_SWORD), true));
		equipNoDrop(matriarch, EquipmentSlot.OFFHAND, CustomItems.setGlint(new ItemStack(Items.BLAZE_ROD), true));
		equipNoDrop(matriarch, EquipmentSlot.HEAD, CustomItems.setGlint(new ItemStack(Items.GOLDEN_HELMET), true));
		equipNoDrop(matriarch, EquipmentSlot.CHEST, CustomItems.setGlint(new ItemStack(Items.NETHERITE_CHESTPLATE), true));
		equipNoDrop(matriarch, EquipmentSlot.LEGS, CustomItems.setGlint(new ItemStack(Items.NETHERITE_LEGGINGS), true));
		equipNoDrop(matriarch, EquipmentSlot.FEET, CustomItems.setGlint(new ItemStack(Items.NETHERITE_BOOTS), true));

		matriarch.setCustomName(Component.literal("✦ The Ember Matriarch [Tier 3]").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
		matriarch.setCustomNameVisible(true);
		matriarch.setGlowingTag(true);
		matriarch.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 20 * 600, 0, false, false));
		matriarch.addTag(TAG_BOSS);
		matriarch.addTag("trioguild_boss_ember");
		return matriarch;
	}

	// === Damage & Death Event Hooks ===

	public static boolean onAllowDamage(LivingEntity entity, DamageSource source, float amount) {
		if (isBossMinion(entity) && source.getEntity() != null && isCustomBoss(source.getEntity())) {
			return false;
		}
		if (!isCustomBoss(entity)) {
			return true;
		}
		// Prevent environmental cheesing (drowning, fall, wall suffocation, cramming, fire/daylight)
		if (source.is(DamageTypeTags.IS_FALL)
				|| source.is(DamageTypeTags.IS_DROWNING)
				|| source.is(DamageTypes.IN_WALL)
				|| source.is(DamageTypes.CRAMMING)
				|| source.is(DamageTypeTags.IS_FIRE)) {
			return false;
		}
		return true;
	}

	public static void onAfterDeath(LivingEntity entity, DamageSource source) {
		ActiveBoss active = ACTIVE_BOSSES.remove(entity.getUUID());
		if (active == null) {
			return;
		}
		if (!(entity.level() instanceof ServerLevel level)) {
			active.bossBar.removeAllPlayers();
			return;
		}
		MinecraftServer server = level.getServer();
		if (server == null) {
			active.bossBar.removeAllPlayers();
			return;
		}

		ServerPlayer killer = null;
		if (source.getEntity() instanceof ServerPlayer sp) {
			killer = sp;
		} else if (entity.getKillCredit() instanceof ServerPlayer sp) {
			killer = sp;
		}

		handleBossDefeat(server, level, active, entity.position(), killer);
	}

	// === Main Tick Loop ===

	public static void tick(MinecraftServer server) {
		tickProjectiles(server);

		if (ACTIVE_BOSSES.isEmpty()) {
			return;
		}

		Iterator<Map.Entry<UUID, ActiveBoss>> it = ACTIVE_BOSSES.entrySet().iterator();
		while (it.hasNext()) {
			ActiveBoss boss = it.next().getValue();
			ServerLevel level = server.getLevel(boss.dimension);
			if (level == null) {
				boss.bossBar.removeAllPlayers();
				it.remove();
				continue;
			}

			Entity rawEntity = level.getEntity(boss.entityUuid);
			if (!(rawEntity instanceof Mob mob) || !mob.isAlive() || mob.isRemoved()) {
				// Clean up if boss died or vanished without AFTER_DEATH
				cleanupMinions(level, boss);
				boss.bossBar.removeAllPlayers();
				it.remove();
				continue;
			}

			boss.lastKnownPos = mob.position();
			float hpFraction = Math.max(0.0f, Math.min(1.0f, mob.getHealth() / Math.max(1.0f, mob.getMaxHealth())));
			boss.bossBar.setProgress(hpFraction);

			if (server.getTickCount() % 10 == 0) {
				updateBossBarViewers(level, boss, mob);
			}

			// Find active combat targets (non-spectator/creative or all survival players nearby)
			List<ServerPlayer> nearbyPlayers = getTargetPlayersNear(level, mob.position(), 48.0);
			List<ServerPlayer> anyWithinAbandon = getAllPlayersNear(level, mob.position(), ABANDON_RANGE);

			if (anyWithinAbandon.isEmpty()) {
				boss.ticksWithoutNearbyPlayer++;
				if (boss.ticksWithoutNearbyPlayer >= ABANDON_TICKS) {
					abandonAndRefund(server, level, boss, mob);
					it.remove();
					continue;
				}
			} else {
				boss.ticksWithoutNearbyPlayer = 0;
			}

			// Keep boss focused on nearest valid player target (never distracted by other mobs/minions)
			ServerPlayer nearestTarget = findNearestPlayer(mob.position(), nearbyPlayers);
			if (nearestTarget != null && (!(mob.getTarget() instanceof ServerPlayer) || !mob.getTarget().isAlive())) {
				mob.setTarget(nearestTarget);
			}

			// Keep Phantom Warlord's Spectral Phantom minions altitude-tethered so they stay fun to fight
			if (boss.type == BossType.PHANTOM && !boss.minionUuids.isEmpty() && nearestTarget != null) {
				tetherFlyingMinions(level, boss, nearestTarget);
			}

			// Ambient aura particles
			if (server.getTickCount() % 5 == 0) {
				emitBossAura(level, mob, boss.type, boss.phase);
			}

			// Check phase transitions
			checkPhaseTransitions(server, level, boss, mob, hpFraction);

			// Tick active telegraphed attacks
			tickHazards(level, boss, mob);

			// Run boss-specific abilities when players are engaging
			if (nearestTarget != null) {
				tickBossAbilities(level, boss, mob, nearbyPlayers, nearestTarget);
			}
		}
	}

	private static void checkPhaseTransitions(
			MinecraftServer server,
			ServerLevel level,
			ActiveBoss boss,
			Mob mob,
			float hpFraction
	) {
		switch (boss.type) {
			case GOLEM -> {
				if (boss.phase == 1 && hpFraction <= 0.50f) {
					boss.phase = 2;
					boss.bossBar.setColor(BossEvent.BossBarColor.RED);
					boss.bossBar.setName(Component.literal("✦ The Gilded Golem — GILDED FURY!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
					mob.addEffect(new MobEffectInstance(MobEffects.SPEED, 20 * 20, 0, false, true));
					mob.addEffect(new MobEffectInstance(MobEffects.RESISTANCE, 20 * 8, 0, false, true));
					SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.IRON_GOLEM_REPAIR, SoundSource.HOSTILE, 1.3f, 0.85f);
					spawnParticleRing(level, ParticleTypes.WAX_ON, mob.position().add(0, 1.0, 0), 4.0, 36);
					summonGolemMinions(level, boss, mob, 3);
					SafetyUtils.broadcastPrefixed(server, "⚡ The Gilded Golem enters GILDED FURY and summons Constructs!", ChatFormatting.GOLD);
				}
			}
			case PHANTOM -> {
				if (boss.phase == 1 && hpFraction <= 0.60f) {
					boss.phase = 2;
					boss.bossBar.setColor(BossEvent.BossBarColor.PINK);
					boss.bossBar.setName(Component.literal("✦ Phantom Warlord — SPECTRAL STORM!").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD));
					SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.EVOKER_PREPARE_SUMMON, SoundSource.HOSTILE, 1.2f, 0.9f);
					spawnParticleRing(level, ParticleTypes.PORTAL, mob.position().add(0, 1.0, 0), 4.5, 40);
					summonPhantomMinions(level, boss, mob, 3);
					SafetyUtils.broadcastPrefixed(server, "👻 The Phantom Warlord unleashes a SPECTRAL STORM!", ChatFormatting.LIGHT_PURPLE);
				} else if (boss.phase == 2 && hpFraction <= 0.25f) {
					boss.phase = 3;
					boss.bossBar.setColor(BossEvent.BossBarColor.WHITE);
					boss.bossBar.setName(Component.literal("✦ Phantom Warlord — ENRAGED!").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
					mob.addEffect(new MobEffectInstance(MobEffects.SPEED, 20 * 30, 0, false, true));
					SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.ENDERMAN_SCREAM, SoundSource.HOSTILE, 1.1f, 0.8f);
					SafetyUtils.broadcastPrefixed(server, "⚡ The Phantom Warlord is ENRAGED and blinking across the arena!", ChatFormatting.AQUA);
				}
			}
			case EMBER -> {
				if (boss.phase == 1 && hpFraction <= 0.60f) {
					boss.phase = 2;
					boss.bossBar.setColor(BossEvent.BossBarColor.YELLOW);
					boss.bossBar.setName(Component.literal("✦ Ember Matriarch — MAGMA SURGE!").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
					SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.BLAZE_AMBIENT, SoundSource.HOSTILE, 1.4f, 0.7f);
					spawnParticleRing(level, ParticleTypes.FLAME, mob.position().add(0, 1.0, 0), 5.0, 44);
					summonEmberMinions(level, boss, mob, 3);
					SafetyUtils.broadcastPrefixed(server, "🔥 The Ember Matriarch triggers MAGMA SURGE and calls Cinder Sprites!", ChatFormatting.GOLD);
				} else if (boss.phase == 2 && hpFraction <= 0.30f) {
					boss.phase = 3;
					boss.bossBar.setColor(BossEvent.BossBarColor.RED);
					boss.bossBar.setName(Component.literal("✦ Ember Matriarch — SUPERNOVA FINALE!").withStyle(ChatFormatting.RED, ChatFormatting.BOLD));
					mob.addEffect(new MobEffectInstance(MobEffects.SPEED, 20 * 30, 0, false, true));
					SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.WARDEN_ROAR, SoundSource.HOSTILE, 1.2f, 1.2f);
					SafetyUtils.broadcastPrefixed(server, "☄ The Ember Matriarch begins her SUPERNOVA FINALE! Watch the warning rings!", ChatFormatting.RED);
				}
			}
		}
	}

	private static void tickBossAbilities(
			ServerLevel level,
			ActiveBoss boss,
			Mob mob,
			List<ServerPlayer> players,
			ServerPlayer nearest
	) {
		boss.primaryCooldown--;
		boss.secondaryCooldown--;
		boss.teleportCooldown--;

		switch (boss.type) {
			case GOLEM -> {
				if (boss.primaryCooldown <= 0) {
					double radius = boss.phase >= 2 ? 6.0 : 5.2;
					float damage = boss.phase >= 2 ? 6.0f : 5.0f;
					boss.hazards.add(new TelegraphedHazard(HazardKind.GOLEM_TREMOR, mob.position(), radius, damage, 32));
					SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.BELL_BLOCK, SoundSource.HOSTILE, 1.3f, 0.8f);
					boss.primaryCooldown = boss.phase >= 2 ? 130 : 160;
				}
				if (boss.phase >= 2 && boss.secondaryCooldown <= 0) {
					fireProjectileVolley(level, mob, nearest, 3, 4.0f, ParticleTypes.WAX_ON, Items.GOLD_INGOT);
					SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.IRON_GOLEM_ATTACK, SoundSource.HOSTILE, 1.0f, 1.2f);
					boss.secondaryCooldown = 140;
				}
			}
			case PHANTOM -> {
				if (boss.primaryCooldown <= 0) {
					if (boss.phase == 1) {
						fireProjectileVolley(level, mob, nearest, 2, 5.0f, ParticleTypes.WITCH, Items.PHANTOM_MEMBRANE);
						// Quick Shadow Dash toward target
						Vec3 dashDir = nearest.position().subtract(mob.position()).normalize();
						mob.setDeltaMovement(dashDir.x * 0.9, 0.25, dashDir.z * 0.9);
						SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.PHANTOM_SWOOP, SoundSource.HOSTILE, 1.2f, 0.9f);
						SafetyUtils.spawnParticles(level, ParticleTypes.PORTAL, mob.position().add(0, 1.0, 0), 20, 0.4, 0.6, 0.4, 0.15);
						boss.primaryCooldown = 110;
					} else {
						// Void Pulse centered near a player
						ServerPlayer chosen = players.get(level.getRandom().nextInt(players.size()));
						boss.hazards.add(new TelegraphedHazard(HazardKind.PHANTOM_VOID_PULSE, chosen.position(), 5.5, 6.0f, 34));
						SafetyUtils.playSoundAt(level, chosen.position(), SoundEvents.EVOKER_CAST_SPELL, SoundSource.HOSTILE, 1.1f, 0.85f);
						boss.primaryCooldown = boss.phase >= 3 ? 95 : 150;
					}
				}
				if (boss.phase >= 2 && boss.secondaryCooldown <= 0) {
					fireProjectileVolley(level, mob, nearest, 3, 5.5f, ParticleTypes.WITCH, Items.ENDER_PEARL);
					SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.PHANTOM_BITE, SoundSource.HOSTILE, 1.0f, 1.1f);
					boss.secondaryCooldown = boss.phase >= 3 ? 90 : 135;
				}
				if (boss.phase >= 3 && boss.teleportCooldown <= 0) {
					performSafeArenaTeleport(level, mob, nearest);
					boss.teleportCooldown = 120;
				}
			}
			case EMBER -> {
				if (boss.primaryCooldown <= 0) {
					if (boss.phase >= 3) {
						// Supernova Charge: 2.0s (40 tick) clear telegraph -> radial build-safe blast
						boss.hazards.add(new TelegraphedHazard(HazardKind.EMBER_SUPERNOVA, mob.position(), 7.5, 8.0f, 40));
						SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.WARDEN_SONIC_CHARGE, SoundSource.HOSTILE, 1.3f, 1.1f);
						for (ServerPlayer sp : players) {
							SafetyUtils.sendActionBar(sp, "☄ SUPERNOVA CHARGING! Back up or dash away!", ChatFormatting.RED);
						}
						boss.primaryCooldown = 150;
					} else {
						// Flame Ring AoE wave (ZERO fire placed)
						boss.hazards.add(new TelegraphedHazard(HazardKind.EMBER_FLAME_RING, mob.position(), 5.5, 6.5f, 32));
						SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.BLAZE_SHOOT, SoundSource.HOSTILE, 1.2f, 0.8f);
						boss.primaryCooldown = 145;
					}
				}
				if (boss.phase >= 2 && boss.secondaryCooldown <= 0) {
					// Ember Barrage: 3 build-safe fiery target zones near players
					RandomSource rand = level.getRandom();
					for (int i = 0; i < 3; i++) {
						ServerPlayer target = players.get(rand.nextInt(players.size()));
						double ox = (rand.nextDouble() - 0.5) * 6.0;
						double oz = (rand.nextDouble() - 0.5) * 6.0;
						Vec3 impactPos = target.position().add(ox, 0.0, oz);
						boss.hazards.add(new TelegraphedHazard(HazardKind.EMBER_METEOR_STRIKE, impactPos, 2.7, 6.5f, 32));
					}
					SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.BLAZE_SHOOT, SoundSource.HOSTILE, 1.2f, 1.2f);
					boss.secondaryCooldown = 165;
				}
			}
		}
	}

	private static void tickHazards(ServerLevel level, ActiveBoss boss, Mob mob) {
		if (boss.hazards.isEmpty()) {
			return;
		}
		Iterator<TelegraphedHazard> it = boss.hazards.iterator();
		while (it.hasNext()) {
			TelegraphedHazard hazard = it.next();
			hazard.remainingTicks--;

			// Keep self-centered hazards anchored to boss while charging
			Vec3 center = switch (hazard.kind) {
				case GOLEM_TREMOR, EMBER_FLAME_RING, EMBER_SUPERNOVA -> mob.position();
				case PHANTOM_VOID_PULSE, EMBER_METEOR_STRIKE -> hazard.center;
			};

			if (hazard.remainingTicks > 0) {
				if (hazard.remainingTicks % 4 == 0) {
					double progress = 1.0 - (double) hazard.remainingTicks / Math.max(1, hazard.totalTicks);
					double ringR = Math.max(0.8, hazard.radius * (0.45 + 0.55 * progress));
					ParticleOptions p = switch (hazard.kind) {
						case GOLEM_TREMOR -> ParticleTypes.WAX_ON;
						case PHANTOM_VOID_PULSE -> ParticleTypes.PORTAL;
						case EMBER_FLAME_RING, EMBER_METEOR_STRIKE -> ParticleTypes.FLAME;
						case EMBER_SUPERNOVA -> ParticleTypes.SOUL_FIRE_FLAME;
					};
					spawnParticleRing(level, p, center.add(0, 0.25, 0), ringR, 22);
				}
				continue;
			}

			// Detonate build-safe hazard!
			detonateHazard(level, mob, hazard, center);
			it.remove();
		}
	}

	private static void detonateHazard(ServerLevel level, Mob mob, TelegraphedHazard hazard, Vec3 center) {
		List<ServerPlayer> victims = getTargetPlayersNear(level, center, hazard.radius);
		switch (hazard.kind) {
			case GOLEM_TREMOR -> {
				SafetyUtils.playSoundAt(level, center, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 1.0f, 0.85f);
				spawnParticleRing(level, ParticleTypes.CLOUD, center.add(0, 0.4, 0), hazard.radius, 36);
				SafetyUtils.spawnParticles(level, ParticleTypes.CRIT, center.add(0, 0.8, 0), 28, 2.0, 0.5, 2.0, 0.2);
				for (ServerPlayer player : victims) {
					player.hurtServer(level, level.damageSources().mobAttack(mob), hazard.damage);
					Vec3 push = player.position().subtract(center);
					Vec3 horiz = new Vec3(push.x, 0, push.z);
					horiz = horiz.lengthSqr() > 0.001 ? horiz.normalize().scale(0.85) : new Vec3(0.4, 0, 0);
					SafetyUtils.applySafeVelocity(player, new Vec3(horiz.x, 0.65, horiz.z), 80);
				}
			}
			case PHANTOM_VOID_PULSE -> {
				SafetyUtils.playSoundAt(level, center, SoundEvents.BREEZE_WIND_CHARGE_BURST.value(), SoundSource.HOSTILE, 1.1f, 0.7f);
				spawnParticleRing(level, ParticleTypes.WITCH, center.add(0, 0.6, 0), hazard.radius, 34);
				SafetyUtils.spawnParticles(level, ParticleTypes.REVERSE_PORTAL, center.add(0, 1.0, 0), 30, 1.5, 0.8, 1.5, 0.15);
				for (ServerPlayer player : victims) {
					Vec3 pull = center.subtract(player.position());
					Vec3 horiz = new Vec3(pull.x, 0, pull.z);
					if (horiz.lengthSqr() > 0.01) {
						horiz = horiz.normalize().scale(0.45);
					}
					SafetyUtils.applySafeVelocity(player, new Vec3(horiz.x, 0.3, horiz.z), 60);
					player.hurtServer(level, level.damageSources().mobAttack(mob), hazard.damage);
				}
			}
			case EMBER_FLAME_RING -> {
				SafetyUtils.playSoundAt(level, center, SoundEvents.BLAZE_SHOOT, SoundSource.HOSTILE, 1.2f, 0.65f);
				spawnParticleRing(level, ParticleTypes.FLAME, center.add(0, 0.5, 0), hazard.radius, 40);
				spawnParticleRing(level, ParticleTypes.SMOKE, center.add(0, 0.8, 0), hazard.radius * 0.7, 24);
				for (ServerPlayer player : victims) {
					player.hurtServer(level, level.damageSources().mobAttack(mob), hazard.damage);
					Vec3 push = player.position().subtract(center);
					Vec3 horiz = new Vec3(push.x, 0, push.z);
					horiz = horiz.lengthSqr() > 0.001 ? horiz.normalize().scale(0.65) : new Vec3(0.3, 0, 0);
					SafetyUtils.applySafeVelocity(player, new Vec3(horiz.x, 0.35, horiz.z), 60);
				}
			}
			case EMBER_METEOR_STRIKE -> {
				SafetyUtils.playSoundAt(level, center, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 0.8f, 1.2f);
				SafetyUtils.spawnParticles(level, ParticleTypes.FLAME, center.add(0, 0.6, 0), 26, 0.9, 0.6, 0.9, 0.12);
				SafetyUtils.spawnParticles(level, ParticleTypes.EXPLOSION, center.add(0, 0.5, 0), 4, 0.6, 0.4, 0.6, 0.0);
				for (ServerPlayer player : victims) {
					player.hurtServer(level, level.damageSources().mobAttack(mob), hazard.damage);
				}
			}
			case EMBER_SUPERNOVA -> {
				SafetyUtils.playSoundAt(level, center, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.HOSTILE, 1.4f, 0.7f);
				SafetyUtils.spawnParticles(level, ParticleTypes.EXPLOSION_EMITTER, center.add(0, 1.2, 0), 3, 1.2, 0.6, 1.2, 0.0);
				spawnParticleRing(level, ParticleTypes.FLAME, center.add(0, 0.6, 0), hazard.radius, 52);
				spawnParticleRing(level, ParticleTypes.SOUL_FIRE_FLAME, center.add(0, 1.2, 0), hazard.radius * 0.65, 36);
				for (ServerPlayer player : victims) {
					player.hurtServer(level, level.damageSources().mobAttack(mob), hazard.damage);
					Vec3 push = player.position().subtract(center);
					Vec3 horiz = new Vec3(push.x, 0, push.z);
					horiz = horiz.lengthSqr() > 0.001 ? horiz.normalize().scale(1.1) : new Vec3(0.5, 0, 0);
					SafetyUtils.applySafeVelocity(player, new Vec3(horiz.x, 0.75, horiz.z), 80);
				}
			}
		}
	}

	private static void fireProjectileVolley(
			ServerLevel level,
			Mob mob,
			ServerPlayer target,
			int count,
			float damage,
			ParticleOptions trail,
			net.minecraft.world.item.Item visualItem
	) {
		Vec3 origin = mob.getEyePosition();
		Vec3 baseDir = target.getEyePosition().subtract(origin).normalize();
		RandomSource rand = level.getRandom();
		for (int i = 0; i < count; i++) {
			Snowball proj = new Snowball(level, mob, new ItemStack(visualItem));
			proj.setPos(origin.x, origin.y, origin.z);
			double spreadX = (i == 0 ? 0.0 : (rand.nextDouble() - 0.5) * 0.25);
			double spreadY = (rand.nextDouble() - 0.5) * 0.08;
			double spreadZ = (i == 0 ? 0.0 : (rand.nextDouble() - 0.5) * 0.25);
			proj.shoot(baseDir.x + spreadX, baseDir.y + spreadY, baseDir.z + spreadZ, 1.15f, 2.0f);
			proj.setGlowingTag(true);
			level.addFreshEntity(proj);
			TRACKED_PROJECTILES.put(
					proj.getUUID(),
					new BossProjectile(proj.getUUID(), mob.getUUID(), level.dimension(), damage, trail)
			);
		}
	}

	private static void tickProjectiles(MinecraftServer server) {
		if (TRACKED_PROJECTILES.isEmpty()) {
			return;
		}
		Iterator<Map.Entry<UUID, BossProjectile>> it = TRACKED_PROJECTILES.entrySet().iterator();
		while (it.hasNext()) {
			BossProjectile bp = it.next().getValue();
			bp.ticksLived++;
			ServerLevel level = server.getLevel(bp.dimension);
			if (level == null || bp.ticksLived > 100) {
				it.remove();
				continue;
			}
			Entity entity = level.getEntity(bp.entityUuid);
			if (entity == null || !entity.isAlive() || entity.isRemoved()) {
				it.remove();
				continue;
			}
			SafetyUtils.spawnParticles(level, bp.trailParticle, entity.position(), 2, 0.08, 0.08, 0.08, 0.01);
			List<ServerPlayer> hit = getTargetPlayersNear(level, entity.position(), 1.35);
			if (!hit.isEmpty()) {
				ServerPlayer victim = hit.get(0);
				Entity bossEntity = level.getEntity(bp.bossUuid);
				DamageSource ds = bossEntity instanceof LivingEntity le
						? level.damageSources().mobProjectile(entity, le)
						: level.damageSources().magic();
				victim.hurtServer(level, ds, bp.damage);
				SafetyUtils.spawnParticles(level, bp.trailParticle, victim.position().add(0, 1.0, 0), 12, 0.3, 0.4, 0.3, 0.08);
				entity.discard();
				it.remove();
			}
		}
	}

	private static void performSafeArenaTeleport(ServerLevel level, Mob mob, ServerPlayer target) {
		RandomSource rand = level.getRandom();
		double angle = rand.nextDouble() * Math.PI * 2.0;
		double dist = 6.0 + rand.nextDouble() * 5.0;
		BlockPos desired = BlockPos.containing(
				target.getX() + Math.cos(angle) * dist,
				target.getY(),
				target.getZ() + Math.sin(angle) * dist
		);
		Optional<BlockPos> safe = SafetyUtils.findSafeLocationNear(level, desired, 4, 4);
		if (safe.isEmpty()) {
			return;
		}
		Vec3 oldPos = mob.position();
		BlockPos dest = safe.get();
		SafetyUtils.spawnParticles(level, ParticleTypes.PORTAL, oldPos.add(0, 1.0, 0), 24, 0.4, 0.8, 0.4, 0.15);
		mob.snapTo(dest.getX() + 0.5, dest.getY(), dest.getZ() + 0.5, mob.getYRot(), mob.getXRot());
		SafetyUtils.playSoundAt(level, mob.position(), SoundEvents.ENDERMAN_TELEPORT, SoundSource.HOSTILE, 1.1f, 0.9f);
		SafetyUtils.spawnParticles(level, ParticleTypes.PORTAL, mob.position().add(0, 1.0, 0), 24, 0.4, 0.8, 0.4, 0.15);
	}

	// === Minion Summoning & Cleanup ===

	private static void summonGolemMinions(ServerLevel level, ActiveBoss boss, Mob mob, int count) {
		pruneDeadMinions(level, boss);
		int toSpawn = Math.max(0, Math.min(count, 4 - boss.minionUuids.size()));
		RandomSource rand = level.getRandom();
		for (int i = 0; i < toSpawn; i++) {
			Silverfish minion = EntityTypes.SILVERFISH.create(level, EntitySpawnReason.MOB_SUMMONED);
			if (minion == null) {
				continue;
			}
			double ox = (rand.nextDouble() - 0.5) * 4.0;
			double oz = (rand.nextDouble() - 0.5) * 4.0;
			minion.snapTo(mob.getX() + ox, mob.getY() + 0.2, mob.getZ() + oz, 0.0f, 0.0f);
			setAttr(minion, Attributes.MAX_HEALTH, 18.0);
			minion.setHealth(18.0f);
			minion.setCustomName(Component.literal("Gilded Construct").withStyle(ChatFormatting.YELLOW));
			minion.setCustomNameVisible(true);
			minion.setGlowingTag(true);
			// Strip block-infesting & block-breaking Silverfish AI goals so minions are 100% build-safe
			minion.removeAllGoals(g -> g.getClass().getSimpleName().contains("Silverfish"));
			minion.addTag(TAG_MINION);
			level.addFreshEntity(minion);
			boss.minionUuids.add(minion.getUUID());
		}
	}

	private static void summonPhantomMinions(ServerLevel level, ActiveBoss boss, Mob mob, int count) {
		pruneDeadMinions(level, boss);
		int toSpawn = Math.max(0, Math.min(count, 4 - boss.minionUuids.size()));
		RandomSource rand = level.getRandom();
		for (int i = 0; i < toSpawn; i++) {
			Phantom minion = EntityTypes.PHANTOM.create(level, EntitySpawnReason.MOB_SUMMONED);
			if (minion == null) {
				continue;
			}
			double ox = (rand.nextDouble() - 0.5) * 5.0;
			double oz = (rand.nextDouble() - 0.5) * 5.0;
			minion.snapTo(mob.getX() + ox, mob.getY() + 3.0, mob.getZ() + oz, 0.0f, 0.0f);
			minion.setPhantomSize(1);
			setAttr(minion, Attributes.MAX_HEALTH, 20.0);
			minion.setHealth(20.0f);
			minion.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, 20 * 300, 0, false, false));
			minion.setCustomName(Component.literal("Spectral Phantom").withStyle(ChatFormatting.LIGHT_PURPLE));
			minion.setCustomNameVisible(true);
			minion.setGlowingTag(true);
			minion.addTag(TAG_MINION);
			level.addFreshEntity(minion);
			boss.minionUuids.add(minion.getUUID());
		}
	}

	private static void summonEmberMinions(ServerLevel level, ActiveBoss boss, Mob mob, int count) {
		pruneDeadMinions(level, boss);
		int toSpawn = Math.max(0, Math.min(count, 4 - boss.minionUuids.size()));
		RandomSource rand = level.getRandom();
		for (int i = 0; i < toSpawn; i++) {
			MagmaCube minion = EntityTypes.MAGMA_CUBE.create(level, EntitySpawnReason.MOB_SUMMONED);
			if (minion == null) {
				continue;
			}
			double ox = (rand.nextDouble() - 0.5) * 4.5;
			double oz = (rand.nextDouble() - 0.5) * 4.5;
			minion.snapTo(mob.getX() + ox, mob.getY() + 0.5, mob.getZ() + oz, 0.0f, 0.0f);
			minion.setSize(2, true);
			setAttr(minion, Attributes.MAX_HEALTH, 24.0);
			minion.setHealth(24.0f);
			minion.setCustomName(Component.literal("Cinder Sprite").withStyle(ChatFormatting.GOLD));
			minion.setCustomNameVisible(true);
			minion.setGlowingTag(true);
			minion.addTag(TAG_MINION);
			level.addFreshEntity(minion);
			boss.minionUuids.add(minion.getUUID());
		}
	}

	private static void tetherFlyingMinions(ServerLevel level, ActiveBoss boss, ServerPlayer target) {
		double minY = target.getY() + 1.8;
		double maxY = target.getY() + 5.5;
		for (UUID id : boss.minionUuids) {
			Entity entity = level.getEntity(id);
			if (entity instanceof Phantom phantom && phantom.isAlive()) {
				if (phantom.getY() > maxY) {
					Vec3 vel = phantom.getDeltaMovement();
					phantom.setDeltaMovement(vel.x, -0.25, vel.z);
				} else if (phantom.getY() < minY) {
					Vec3 vel = phantom.getDeltaMovement();
					phantom.setDeltaMovement(vel.x, 0.15, vel.z);
				}
			}
		}
	}

	private static void pruneDeadMinions(ServerLevel level, ActiveBoss boss) {
		boss.minionUuids.removeIf(uuid -> {
			Entity e = level.getEntity(uuid);
			return e == null || !e.isAlive() || e.isRemoved();
		});
	}

	private static void cleanupMinions(ServerLevel level, ActiveBoss boss) {
		for (UUID uuid : boss.minionUuids) {
			Entity e = level.getEntity(uuid);
			if (e != null && !e.isRemoved()) {
				SafetyUtils.spawnParticles(level, ParticleTypes.POOF, e.position().add(0, 0.5, 0), 8, 0.25, 0.25, 0.25, 0.04);
				e.discard();
			}
		}
		boss.minionUuids.clear();
	}

	// === Defeat Rewards & Abandon Refund ===

	private static void handleBossDefeat(
			MinecraftServer server,
			ServerLevel level,
			ActiveBoss boss,
			Vec3 deathPos,
			@Nullable ServerPlayer killer
	) {
		if (boss.rewardsGranted) {
			return;
		}
		boss.rewardsGranted = true;

		boss.bossBar.removeAllPlayers();
		cleanupMinions(level, boss);

		// Determine recipients (all players within 64 blocks, or all online players if somehow none within 64)
		List<ServerPlayer> participants = getAllPlayersNear(level, deathPos, 64.0);
		if (participants.isEmpty()) {
			participants = new ArrayList<>(server.getPlayerList().getPlayers());
		}

		GuildState state = GuildState.get(server);
		for (ServerPlayer player : participants) {
			int coins = boss.type.rewardCoins;
			if (state.getRole(player.getUUID()) == GuildState.Role.VANGUARD) {
				coins = (int) Math.round(coins * 1.15);
			}
			state.addCoins(player.getUUID(), coins);
			SafetyUtils.playSoundToPlayer(player, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 0.9f, 1.0f);
			SafetyUtils.sendPrefixedChat(
					player,
					"🏆 Defeated " + boss.type.displayName + "! +" + coins + " Guild Coins & +"
							+ boss.type.rewardXp + " Guild XP!",
					ChatFormatting.GREEN
			);
		}

		int levelsGained = state.addGuildXp(boss.type.rewardXp);
		if (levelsGained > 0) {
			celebrateGuildLevelUp(server, state, levelsGained);
		}

		// Record co-op BOSS bounty progress
		ModBridge.recordBountyProgress(server, GuildState.BountyType.BOSS, 1, killer);

		// Drop celebration loot + particles + fireworks
		dropBossLoot(level, deathPos, boss.type);
		SafetyUtils.playSoundAt(level, deathPos, SoundEvents.PLAYER_LEVELUP, SoundSource.PLAYERS, 1.3f, 1.0f);
		SafetyUtils.spawnParticles(level, ParticleTypes.TOTEM_OF_UNDYING, deathPos.add(0, 1.2, 0), 50, 1.0, 1.2, 1.0, 0.25);
		spawnCelebrationFirework(level, deathPos.add(0, 1.5, 0), boss.type);

		if (boss.type == BossType.EMBER) {
			SafetyUtils.broadcastPrefixed(
					server,
					"🏆 GUILD CHAMPIONS! The Ember Matriarch has been vanquished! Legendary loot awaits!",
					ChatFormatting.GOLD
			);
			for (ServerPlayer sp : participants) {
				if (sp.level() instanceof ServerLevel spLevel) {
					spawnCelebrationFirework(spLevel, sp.position().add(0, 2.0, 0), BossType.EMBER);
				}
			}
		} else {
			SafetyUtils.broadcastPrefixed(
					server,
					"🏆 Victory! " + boss.type.displayName + " has been defeated!",
					boss.type.color
			);
		}
	}

	private static void dropBossLoot(ServerLevel level, Vec3 pos, BossType type) {
		RandomSource rand = level.getRandom();
		switch (type) {
			case GOLEM -> {
				spawnLootItem(level, pos, new ItemStack(Items.GOLD_BLOCK, 2 + rand.nextInt(2)));
				spawnLootItem(level, pos, new ItemStack(Items.DIAMOND, 4 + rand.nextInt(3)));
				spawnLootItem(level, pos, new ItemStack(Items.GOLDEN_CARROT, 16));
				spawnLootItem(level, pos, ModBridge.createItemById(CustomItems.PRANK_MYSTERY_BOX));
				spawnLootItem(level, pos, ModBridge.createRandomPrankItem(rand));
			}
			case PHANTOM -> {
				spawnLootItem(level, pos, new ItemStack(Items.DIAMOND, 6 + rand.nextInt(5)));
				spawnLootItem(level, pos, new ItemStack(Items.ENDER_PEARL, 3));
				spawnLootItem(level, pos, new ItemStack(Items.FIREWORK_ROCKET, 16));
				spawnLootItem(level, pos, createUsefulEnchantedBook(level, rand));
				// 50% random Relic, 50% Mystery Prank Box + random Prank
				ItemStack special = rand.nextBoolean()
						? ModBridge.createRandomRelicItem(rand)
						: ModBridge.createItemById(CustomItems.PRANK_MYSTERY_BOX);
				if (special.isEmpty()) {
					special = ModBridge.createRandomPrankItem(rand);
				}
				spawnLootItem(level, pos, special);
			}
			case EMBER -> {
				spawnLootItem(level, pos, new ItemStack(Items.NETHERITE_SCRAP, 2));
				spawnLootItem(level, pos, new ItemStack(Items.DIAMOND, 10 + rand.nextInt(5)));
				spawnLootItem(level, pos, new ItemStack(Items.TOTEM_OF_UNDYING, 1));
				spawnLootItem(level, pos, new ItemStack(Items.GOLDEN_APPLE, 2));
				// Guaranteed random Relic + Mystery Prank Box!
				spawnLootItem(level, pos, ModBridge.createRandomRelicItem(rand));
				spawnLootItem(level, pos, ModBridge.createItemById(CustomItems.PRANK_MYSTERY_BOX));
			}
		}
	}

	private static void abandonAndRefund(MinecraftServer server, ServerLevel level, ActiveBoss boss, Mob mob) {
		cleanupMinions(level, boss);
		boss.bossBar.removeAllPlayers();
		SafetyUtils.spawnParticles(level, ParticleTypes.POOF, mob.position().add(0, 1.0, 0), 25, 0.8, 1.0, 0.8, 0.05);
		mob.discard();

		if (boss.refundKeyOnAbandon && boss.summonerUuid != null) {
			ServerPlayer summoner = server.getPlayerList().getPlayer(boss.summonerUuid);
			ItemStack key = BossItems.createKeyById(boss.type.key);
			if (summoner != null && !key.isEmpty()) {
				CustomItems.giveOrDrop(summoner, key);
				SafetyUtils.sendPrefixedChat(
						summoner,
						"💨 " + boss.type.displayName + " retreated since nobody was nearby. Your Summon Key has been refunded!",
						ChatFormatting.YELLOW
				);
			}
		}
		SafetyUtils.broadcastPrefixed(
				server,
				"💨 " + boss.type.displayName + " vanished into the mists after being left alone.",
				ChatFormatting.GRAY
		);
	}

	public static void onServerStarted(MinecraftServer server) {
		ACTIVE_BOSSES.clear();
		TRACKED_PROJECTILES.clear();
	}

	public static void onServerStopping(MinecraftServer server) {
		for (ActiveBoss boss : ACTIVE_BOSSES.values()) {
			boss.bossBar.removeAllPlayers();
			ServerLevel level = server.getLevel(boss.dimension);
			if (level != null) {
				cleanupMinions(level, boss);
				Entity entity = level.getEntity(boss.entityUuid);
				if (entity != null && !entity.isRemoved()) {
					entity.discard();
				}
			}
		}
		ACTIVE_BOSSES.clear();
		TRACKED_PROJECTILES.clear();
	}

	// === Visual & Helper Utilities ===

	private static void emitBossAura(ServerLevel level, Mob mob, BossType type, int phase) {
		Vec3 center = mob.position().add(0.0, 1.0, 0.0);
		switch (type) {
			case GOLEM -> {
				SafetyUtils.spawnParticles(level, ParticleTypes.WAX_ON, center, 4 + phase * 2, 0.6, 0.9, 0.6, 0.02);
				if (phase >= 2) {
					SafetyUtils.spawnParticles(level, ParticleTypes.FLAME, center, 3, 0.5, 0.8, 0.5, 0.02);
				}
			}
			case PHANTOM -> {
				SafetyUtils.spawnParticles(level, ParticleTypes.PORTAL, center, 6 + phase * 2, 0.5, 0.9, 0.5, 0.08);
				SafetyUtils.spawnParticles(level, ParticleTypes.WITCH, center, 3, 0.5, 0.7, 0.5, 0.02);
			}
			case EMBER -> {
				SafetyUtils.spawnParticles(level, ParticleTypes.FLAME, center, 6 + phase * 2, 0.6, 1.0, 0.6, 0.03);
				SafetyUtils.spawnParticles(level, ParticleTypes.SOUL_FIRE_FLAME, center, 3, 0.5, 0.9, 0.5, 0.02);
			}
		}
	}

	private static void updateBossBarViewers(ServerLevel level, ActiveBoss boss, Mob mob) {
		Set<ServerPlayer> desired = new HashSet<>(getAllPlayersNear(level, mob.position(), BOSS_BAR_RANGE));
		List<ServerPlayer> current = new ArrayList<>(boss.bossBar.getPlayers());
		for (ServerPlayer existing : current) {
			if (!desired.contains(existing)) {
				boss.bossBar.removePlayer(existing);
			}
		}
		for (ServerPlayer sp : desired) {
			if (!boss.bossBar.getPlayers().contains(sp)) {
				boss.bossBar.addPlayer(sp);
			}
		}
	}

	private static void celebrateGuildLevelUp(MinecraftServer server, GuildState state, int levelsGained) {
		int newLevel = state.getGuildLevel();
		int startLevel = newLevel - levelsGained + 1;
		for (int level = startLevel; level <= newLevel; level++) {
			int bonusCoins = getLevelUpCoinBonus(level);
			String milestoneTitle = getMilestoneTitle(level);
			for (ServerPlayer sp : server.getPlayerList().getPlayers()) {
				state.addCoins(sp.getUUID(), bonusCoins);
				SafetyUtils.playSoundToPlayer(sp, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f, 1.1f);
				if (sp.level() instanceof ServerLevel spLevel) {
					spawnCelebrationFirework(spLevel, sp.position().add(0, 2.0, 0), BossType.GOLEM);
				}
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

	private static int getLevelUpCoinBonus(int level) {
		return switch (level) {
			case 2 -> 25;
			case 4 -> 35;
			case 6 -> 50;
			default -> 25;
		};
	}

	@Nullable
	private static String getMilestoneTitle(int level) {
		return switch (level) {
			case 2 -> "🌟 Rising Trio";
			case 4 -> "⚡ Prank Masters";
			case 6 -> "🛡 Boss Slayers";
			default -> null;
		};
	}

	private static ItemStack createUsefulEnchantedBook(ServerLevel level, RandomSource rand) {
		ItemStack book = new ItemStack(Items.ENCHANTED_BOOK);
		try {
			Registry<Enchantment> registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
			int roll = rand.nextInt(3);
			ResourceKey<Enchantment> key = switch (roll) {
				case 0 -> Enchantments.UNBREAKING;
				case 1 -> Enchantments.FEATHER_FALLING;
				default -> Enchantments.MENDING;
			};
			int enchantLevel = switch (roll) {
				case 0 -> 3;
				case 1 -> 4;
				default -> 1;
			};
			Optional<Holder.Reference<Enchantment>> holder = registry.get(key);
			if (holder.isPresent()) {
				ItemEnchantments.Mutable mutable = new ItemEnchantments.Mutable(ItemEnchantments.EMPTY);
				mutable.set(holder.get(), enchantLevel);
				book.set(DataComponents.STORED_ENCHANTMENTS, mutable.toImmutable());
			}
		} catch (Exception e) {
			TrioGuildMod.LOGGER.warn("Could not build enchanted book reward", e);
		}
		return book;
	}

	private static void spawnCelebrationFirework(ServerLevel level, Vec3 pos, BossType type) {
		int rgb = switch (type) {
			case GOLEM -> 0xFFD700;
			case PHANTOM -> 0xB388FF;
			case EMBER -> 0xFF5722;
		};
		ItemStack rocketStack = new ItemStack(Items.FIREWORK_ROCKET);
		FireworkExplosion explosion = new FireworkExplosion(
				FireworkExplosion.Shape.STAR,
				IntList.of(rgb, 0xFFFFFF),
				IntList.of(0xFFD54F),
				true,
				true
		);
		rocketStack.set(DataComponents.FIREWORKS, new Fireworks(1, List.of(explosion)));
		FireworkRocketEntity rocket = new FireworkRocketEntity(level, pos.x, pos.y, pos.z, rocketStack);
		rocket.addTag(TAG_SAFE_FIREWORK);
		level.addFreshEntity(rocket);
	}

	private static void spawnLootItem(ServerLevel level, Vec3 pos, ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return;
		}
		RandomSource rand = level.getRandom();
		double vx = (rand.nextDouble() - 0.5) * 0.25;
		double vz = (rand.nextDouble() - 0.5) * 0.25;
		ItemEntity item = new ItemEntity(level, pos.x, pos.y + 0.6, pos.z, stack.copy(), vx, 0.35, vz);
		item.setNoPickUpDelay();
		item.setGlowingTag(true);
		level.addFreshEntity(item);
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

	private static Optional<BlockPos> findOpenBossSpot(ServerLevel level, BlockPos origin) {
		Optional<BlockPos> safe = SafetyUtils.findSafeLocationNear(level, origin, 5, 4);
		if (safe.isPresent() && hasClearance(level, safe.get())) {
			return safe;
		}
		// Fallback scan slightly wider for a 3x3x4 clear arena spot
		for (int r = 1; r <= 7; r++) {
			for (int dx = -r; dx <= r; dx += 2) {
				for (int dz = -r; dz <= r; dz += 2) {
					BlockPos candidate = origin.offset(dx, 0, dz);
					Optional<BlockPos> found = SafetyUtils.findSafeLocationNear(level, candidate, 1, 4);
					if (found.isPresent() && hasClearance(level, found.get())) {
						return found;
					}
				}
			}
		}
		return Optional.empty();
	}

	private static boolean hasClearance(ServerLevel level, BlockPos base) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				for (int dy = 0; dy <= 3; dy++) {
					BlockPos check = base.offset(dx, dy, dz);
					if (!level.getBlockState(check).getCollisionShape(level, check).isEmpty()) {
						return false;
					}
				}
			}
		}
		return true;
	}

	private static int countPlayersNear(ServerLevel level, Vec3 pos, double radius) {
		return getAllPlayersNear(level, pos, radius).size();
	}

	private static List<ServerPlayer> getAllPlayersNear(ServerLevel level, Vec3 pos, double radius) {
		double radiusSq = radius * radius;
		List<ServerPlayer> list = new ArrayList<>();
		for (ServerPlayer sp : level.players()) {
			if (!sp.isSpectator() && sp.isAlive() && sp.position().distanceToSqr(pos) <= radiusSq) {
				list.add(sp);
			}
		}
		return list;
	}

	private static List<ServerPlayer> getTargetPlayersNear(ServerLevel level, Vec3 pos, double radius) {
		double radiusSq = radius * radius;
		List<ServerPlayer> list = new ArrayList<>();
		for (ServerPlayer sp : level.players()) {
			if (!sp.isSpectator() && !sp.isCreative() && sp.isAlive() && sp.position().distanceToSqr(pos) <= radiusSq) {
				list.add(sp);
			}
		}
		return list;
	}

	@Nullable
	private static ServerPlayer findNearestPlayer(Vec3 pos, List<ServerPlayer> players) {
		ServerPlayer best = null;
		double bestDist = Double.MAX_VALUE;
		for (ServerPlayer sp : players) {
			double d = sp.position().distanceToSqr(pos);
			if (d < bestDist) {
				bestDist = d;
				best = sp;
			}
		}
		return best;
	}

	private static void spawnParticleRing(ServerLevel level, ParticleOptions particle, Vec3 center, double radius, int points) {
		for (int i = 0; i < points; i++) {
			double angle = (Math.PI * 2.0 * i) / points;
			double px = center.x + Math.cos(angle) * radius;
			double pz = center.z + Math.sin(angle) * radius;
			SafetyUtils.spawnParticles(level, particle, new Vec3(px, center.y, pz), 1, 0.04, 0.04, 0.04, 0.01);
		}
	}
}
