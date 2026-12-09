package com.trioguild.gadgets;

import com.trioguild.core.CustomItems;
import com.trioguild.core.GuildState;
import com.trioguild.core.SafetyUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime handlers for all 6 Mythic Relics (100% build-safe, per-player cooldowns with Trickster bonus).
 */
public final class RelicHandlers {
	private static final int CD_GRAPPLE_TICKS = 80;       // 4s
	private static final int CD_WIND_DASH_TICKS = 100;    // 5s
	private static final int CD_VEIN_BREAKER_TICKS = 40;  // 2s
	private static final int CD_LOOT_MAGNET_TICKS = 20;   // 1s toggle
	private static final int CD_DECOY_TOTEM_TICKS = 500;  // 25s
	private static final int CD_GRAVITY_SLAM_TICKS = 240; // 12s

	private static final double GRAPPLE_RANGE = 24.0;
	private static final double MAGNET_RADIUS = 10.0;
	private static final double DECOY_DISTRACT_RADIUS = 16.0;
	private static final int DECOY_LIFETIME_TICKS = 160;  // 8s
	private static final double GRAVITY_SLAM_RADIUS = 6.0;
	private static final int VEIN_MAX_EXTRA_BLOCKS = 16;
	private static final int VEIN_MAX_RADIUS = 5;

	private static final Map<UUID, Map<String, Long>> COOLDOWNS = new ConcurrentHashMap<>();
	private static final Map<UUID, Long> LAST_USE_TICK = new ConcurrentHashMap<>();
	private static final Set<UUID> VEIN_BREAKING_GUARD = ConcurrentHashMap.newKeySet();
	private static final Map<UUID, ActiveDecoy> ACTIVE_DECOYS = new ConcurrentHashMap<>();

	private record ActiveDecoy(
			UUID standUuid,
			UUID ownerUuid,
			ResourceKey<Level> dimension,
			long expiresTick
	) {
	}

	private enum OreFamily {
		COAL,
		IRON,
		COPPER,
		GOLD,
		REDSTONE,
		LAPIS,
		DIAMOND,
		EMERALD,
		QUARTZ,
		ANCIENT_DEBRIS
	}

	private RelicHandlers() {
	}

	// =========================================================================
	// Right-Click Entry Point
	// =========================================================================

	public static InteractionResult handleUse(ServerPlayer player, InteractionHand hand, ItemStack stack) {
		String customId = CustomItems.getCustomId(stack);
		if (customId == null || !GadgetItems.isRelicId(customId)) {
			return InteractionResult.PASS;
		}
		// Vein-Breaker Pickaxe is triggered on block break, not right-click.
		if (CustomItems.RELIC_VEIN_BREAKER.equals(customId)) {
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
			case CustomItems.RELIC_GRAPPLE_HOOK -> handleGrappleHook(player, server);
			case CustomItems.RELIC_WIND_DASH -> handleWindDash(player, server);
			case CustomItems.RELIC_LOOT_MAGNET -> handleLootMagnetToggle(player, stack, server);
			case CustomItems.RELIC_DECOY_TOTEM -> handleDecoyTotem(player, server);
			case CustomItems.RELIC_GRAVITY_SLAM -> handleGravitySlam(player, server);
			default -> InteractionResult.PASS;
		};
	}

	// =========================================================================
	// 1. Grapple Hook (relic_grapple_hook)
	// =========================================================================

	private static InteractionResult handleGrappleHook(ServerPlayer player, MinecraftServer server) {
		if (isOnCooldown(player, server, CustomItems.RELIC_GRAPPLE_HOOK, true)) {
			return InteractionResult.SUCCESS;
		}

		ServerLevel level = player.level();
		Vec3 eye = player.getEyePosition();
		Vec3 look = player.getLookAngle().normalize();
		Vec3 end = eye.add(look.scale(GRAPPLE_RANGE));

		BlockHitResult blockHit = level.clip(new ClipContext(
				eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player
		));

		Vec3 target = blockHit.getType() == HitResult.Type.BLOCK ? blockHit.getLocation() : null;
		double bestDistSqr = target != null ? eye.distanceToSqr(target) : (GRAPPLE_RANGE * GRAPPLE_RANGE);

		// Also allow grappling onto a living entity along the ray
		AABB searchBox = new AABB(eye, end).inflate(1.25);
		for (LivingEntity candidate : level.getEntitiesOfClass(LivingEntity.class, searchBox)) {
			if (candidate == player || !candidate.isAlive() || candidate.isSpectator()) {
				continue;
			}
			Optional<Vec3> hit = candidate.getBoundingBox().inflate(0.45).clip(eye, end);
			if (hit.isPresent()) {
				double distSqr = eye.distanceToSqr(hit.get());
				if (distSqr < bestDistSqr) {
					bestDistSqr = distSqr;
					target = hit.get();
				}
			}
		}

		if (target == null) {
			SafetyUtils.sendActionBar(player, "🪝 Aim at a solid block or mob within 24 blocks to grapple!", ChatFormatting.YELLOW);
			SafetyUtils.playSoundToPlayer(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.45f, 0.7f);
			return InteractionResult.SUCCESS;
		}

		Vec3 delta = target.subtract(player.position());
		double distance = delta.length();
		if (distance < 0.5) {
			return InteractionResult.SUCCESS;
		}

		Vec3 dir = delta.scale(1.0 / distance);
		double speed = Math.min(1.65, Math.max(0.85, distance * 0.11 + 0.55));
		double vx = dir.x * speed;
		double vz = dir.z * speed;
		double vy = Math.max(0.42, Math.min(1.12, dir.y * speed + 0.34));

		SafetyUtils.applySafeVelocity(player, new Vec3(vx, vy, vz), 100);
		spawnParticleLine(level, eye.add(0, -0.15, 0), target);

		SafetyUtils.playSoundAt(level, player.position(), SoundEvents.FISHING_BOBBER_RETRIEVE, SoundSource.PLAYERS, 0.9f, 1.15f);
		SafetyUtils.playSoundAt(level, player.position(), SoundEvents.ARMOR_EQUIP_CHAIN.value(), SoundSource.PLAYERS, 0.7f, 1.35f);
		SafetyUtils.sendActionBar(player, "🪝 Grappled!", ChatFormatting.AQUA);

		setCooldown(player, server, CustomItems.RELIC_GRAPPLE_HOOK, CD_GRAPPLE_TICKS);
		return InteractionResult.SUCCESS;
	}

	private static void spawnParticleLine(ServerLevel level, Vec3 from, Vec3 to) {
		Vec3 diff = to.subtract(from);
		double length = diff.length();
		int steps = Math.min(36, Math.max(6, (int) (length / 0.65)));
		for (int i = 1; i <= steps; i++) {
			double t = (double) i / steps;
			Vec3 point = from.add(diff.scale(t));
			SafetyUtils.spawnParticles(level, ParticleTypes.CRIT, point, 1, 0.02, 0.02, 0.02, 0.0);
			if (i % 3 == 0) {
				SafetyUtils.spawnParticles(level, ParticleTypes.CLOUD, point, 1, 0.05, 0.05, 0.05, 0.01);
			}
		}
		SafetyUtils.spawnParticles(level, ParticleTypes.CLOUD, to, 8, 0.2, 0.2, 0.2, 0.05);
	}

	// =========================================================================
	// 2. Wind Dash Feather (relic_wind_dash)
	// =========================================================================

	private static InteractionResult handleWindDash(ServerPlayer player, MinecraftServer server) {
		if (isOnCooldown(player, server, CustomItems.RELIC_WIND_DASH, true)) {
			return InteractionResult.SUCCESS;
		}

		ServerLevel level = player.level();
		Vec3 look = player.getLookAngle().normalize();
		double vx = look.x * 1.48;
		double vz = look.z * 1.48;
		double vy = Math.max(0.42, look.y * 1.15 + 0.26);

		SafetyUtils.applySafeVelocity(player, new Vec3(vx, vy, vz), 100);

		Vec3 pos = player.position().add(0, 0.8, 0);
		SafetyUtils.spawnParticles(level, ParticleTypes.CLOUD, pos, 18, 0.35, 0.25, 0.35, 0.12);
		SafetyUtils.spawnParticles(level, ParticleTypes.GUST, pos, 2, 0.15, 0.15, 0.15, 0.05);
		SafetyUtils.spawnParticles(level, ParticleTypes.SWEEP_ATTACK, pos.add(look.scale(1.1)), 1, 0.0, 0.0, 0.0, 0.0);

		SafetyUtils.playSoundAt(level, pos, SoundEvents.BREEZE_JUMP, SoundSource.PLAYERS, 0.9f, 1.15f);
		SafetyUtils.playSoundAt(level, pos, SoundEvents.WIND_CHARGE_BURST.value(), SoundSource.PLAYERS, 0.55f, 1.35f);

		// Fun quirk: 20% chance of a silly chicken cluck + confetti pop!
		if (level.getRandom().nextFloat() < 0.20f) {
			SafetyUtils.playSoundAt(level, pos, SoundEvents.CHICKEN_AMBIENT_BABY.value(), SoundSource.PLAYERS, 1.0f, 1.05f);
			SafetyUtils.playSoundAt(level, pos, SoundEvents.FIREWORK_ROCKET_TWINKLE, SoundSource.PLAYERS, 0.65f, 1.3f);
			SafetyUtils.spawnParticles(level, ParticleTypes.FIREWORK, pos, 16, 0.4, 0.4, 0.4, 0.15);
			SafetyUtils.spawnParticles(level, ParticleTypes.HEART, pos.add(0, 0.4, 0), 6, 0.4, 0.3, 0.4, 0.04);
			SafetyUtils.sendActionBar(player, "🪶 *Bawk!* Turbo Chicken Wind Dash!", ChatFormatting.YELLOW);
		} else {
			SafetyUtils.sendActionBar(player, "💨 Wind Dash!", ChatFormatting.AQUA);
		}

		setCooldown(player, server, CustomItems.RELIC_WIND_DASH, CD_WIND_DASH_TICKS);
		return InteractionResult.SUCCESS;
	}

	// =========================================================================
	// 3. Vein-Breaker Pickaxe (relic_vein_breaker)
	// =========================================================================

	public static void handleBlockBreak(ServerLevel level, ServerPlayer player, BlockPos originPos, BlockState originState) {
		ItemStack tool = player.getMainHandItem();
		if (!CustomItems.isCustomItem(tool, CustomItems.RELIC_VEIN_BREAKER)) {
			return;
		}
		if (!VEIN_BREAKING_GUARD.add(player.getUUID())) {
			return;
		}

		try {
			OreFamily family = getOreFamily(originState.getBlock());
			// Strictly ores only: NEVER break non-ore base blocks!
			if (family == null) {
				return;
			}

			MinecraftServer server = level.getServer();
			if (server == null) {
				return;
			}
			if (isOnCooldown(player, server, CustomItems.RELIC_VEIN_BREAKER, false)) {
				return;
			}

			Queue<BlockPos> queue = new ArrayDeque<>();
			Set<BlockPos> visited = new HashSet<>();
			visited.add(originPos);
			enqueueNeighbors(queue, visited, originPos, originPos);

			int broken = 0;
			boolean lowDurabilityStopped = false;

			while (!queue.isEmpty() && broken < VEIN_MAX_EXTRA_BLOCKS) {
				BlockPos candidate = queue.poll();
				BlockState candidateState = level.getBlockState(candidate);
				if (getOreFamily(candidateState.getBlock()) != family) {
					continue;
				}

				// Protect the pickaxe from shattering mid-vein if down to its final durability point
				if (!player.isCreative() && tool.isDamageableItem()
						&& tool.getDamageValue() >= tool.getMaxDamage() - 1) {
					lowDurabilityStopped = true;
					break;
				}

				Block.dropResources(candidateState, level, candidate, level.getBlockEntity(candidate), player, tool);
				level.removeBlock(candidate, false);
				if (!player.isCreative()) {
					tool.hurtAndBreak(1, level, player, item -> {});
				}

				SafetyUtils.spawnParticles(
						level,
						ParticleTypes.END_ROD,
						Vec3.atCenterOf(candidate),
						4, 0.25, 0.25, 0.25, 0.03
				);

				broken++;
				enqueueNeighbors(queue, visited, candidate, originPos);
			}

			if (broken > 0) {
				setCooldown(player, server, CustomItems.RELIC_VEIN_BREAKER, CD_VEIN_BREAKER_TICKS);
				SafetyUtils.playSoundAt(
						level,
						Vec3.atCenterOf(originPos),
						SoundEvents.AMETHYST_BLOCK_CHIME,
						SoundSource.PLAYERS,
						0.85f,
						1.25f
				);
				if (lowDurabilityStopped) {
					SafetyUtils.sendActionBar(
							player,
							"⛏ Vein-Breaker mined +" + broken + " ores (stopped to save low durability!)",
							ChatFormatting.YELLOW
					);
				} else {
					SafetyUtils.sendActionBar(
							player,
							"⛏ Vein-Breaker shattered +" + broken + " connected ores!",
							ChatFormatting.GOLD
					);
				}
			}
		} finally {
			VEIN_BREAKING_GUARD.remove(player.getUUID());
		}
	}

	private static void enqueueNeighbors(Queue<BlockPos> queue, Set<BlockPos> visited, BlockPos current, BlockPos origin) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dy = -1; dy <= 1; dy++) {
				for (int dz = -1; dz <= 1; dz++) {
					if (dx == 0 && dy == 0 && dz == 0) {
						continue;
					}
					BlockPos next = current.offset(dx, dy, dz);
					if (Math.abs(next.getX() - origin.getX()) > VEIN_MAX_RADIUS
							|| Math.abs(next.getY() - origin.getY()) > VEIN_MAX_RADIUS
							|| Math.abs(next.getZ() - origin.getZ()) > VEIN_MAX_RADIUS) {
						continue;
					}
					if (visited.add(next)) {
						queue.add(next);
					}
				}
			}
		}
	}

	@Nullable
	private static OreFamily getOreFamily(Block block) {
		if (block == Blocks.COAL_ORE || block == Blocks.DEEPSLATE_COAL_ORE) {
			return OreFamily.COAL;
		}
		if (block == Blocks.IRON_ORE || block == Blocks.DEEPSLATE_IRON_ORE) {
			return OreFamily.IRON;
		}
		if (block == Blocks.COPPER_ORE || block == Blocks.DEEPSLATE_COPPER_ORE) {
			return OreFamily.COPPER;
		}
		if (block == Blocks.GOLD_ORE || block == Blocks.DEEPSLATE_GOLD_ORE || block == Blocks.NETHER_GOLD_ORE) {
			return OreFamily.GOLD;
		}
		if (block == Blocks.REDSTONE_ORE || block == Blocks.DEEPSLATE_REDSTONE_ORE) {
			return OreFamily.REDSTONE;
		}
		if (block == Blocks.LAPIS_ORE || block == Blocks.DEEPSLATE_LAPIS_ORE) {
			return OreFamily.LAPIS;
		}
		if (block == Blocks.DIAMOND_ORE || block == Blocks.DEEPSLATE_DIAMOND_ORE) {
			return OreFamily.DIAMOND;
		}
		if (block == Blocks.EMERALD_ORE || block == Blocks.DEEPSLATE_EMERALD_ORE) {
			return OreFamily.EMERALD;
		}
		if (block == Blocks.NETHER_QUARTZ_ORE) {
			return OreFamily.QUARTZ;
		}
		if (block == Blocks.ANCIENT_DEBRIS) {
			return OreFamily.ANCIENT_DEBRIS;
		}
		return null;
	}

	// =========================================================================
	// 4. Loot Magnet Charm (relic_loot_magnet)
	// =========================================================================

	private static InteractionResult handleLootMagnetToggle(ServerPlayer player, ItemStack stack, MinecraftServer server) {
		if (isOnCooldown(player, server, CustomItems.RELIC_LOOT_MAGNET, true)) {
			return InteractionResult.SUCCESS;
		}

		boolean currentlyActive = CustomItems.getCustomBoolean(stack, GadgetItems.KEY_MAGNET_ACTIVE, true);
		boolean nextState = !currentlyActive;
		GadgetItems.updateMagnetVisuals(stack, nextState);

		SafetyUtils.playSoundToPlayer(
				player,
				SoundEvents.AMETHYST_BLOCK_CHIME,
				0.85f,
				nextState ? 1.35f : 0.75f
		);
		if (nextState) {
			SafetyUtils.spawnParticles(player.level(), ParticleTypes.ENCHANT, player.position().add(0, 1.0, 0), 14, 0.4, 0.5, 0.4, 0.15);
			SafetyUtils.sendActionBar(player, "🧲 Loot Magnet: ON ✔ (Pulling items & XP within 10 blocks)", ChatFormatting.GREEN);
		} else {
			SafetyUtils.sendActionBar(player, "🧲 Loot Magnet: OFF ✖", ChatFormatting.RED);
		}

		setCooldown(player, server, CustomItems.RELIC_LOOT_MAGNET, CD_LOOT_MAGNET_TICKS);
		return InteractionResult.SUCCESS;
	}

	private static void tickLootMagnets(MinecraftServer server, int tickCount) {
		if (tickCount % 4 != 0) {
			return;
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (!player.isAlive() || player.isSpectator()) {
				continue;
			}
			if (!hasActiveLootMagnet(player)) {
				continue;
			}

			ServerLevel level = player.level();
			Vec3 target = player.position().add(0.0, 0.85, 0.0);
			AABB box = AABB.ofSize(target, MAGNET_RADIUS * 2.0, MAGNET_RADIUS * 2.0, MAGNET_RADIUS * 2.0);
			double maxDistSqr = MAGNET_RADIUS * MAGNET_RADIUS;
			int sparkleBudget = 4;

			List<ItemEntity> items = level.getEntitiesOfClass(ItemEntity.class, box);
			for (ItemEntity item : items) {
				if (!item.isAlive() || item.isRemoved() || item.hasPickUpDelay()) {
					continue;
				}
				double distSqr = item.position().distanceToSqr(target);
				if (distSqr > maxDistSqr || distSqr < 0.16) {
					continue;
				}
				Vec3 pull = target.subtract(item.position()).normalize().scale(0.32);
				item.setDeltaMovement(item.getDeltaMovement().scale(0.55).add(pull));
				item.hurtMarked = true;
				if (sparkleBudget > 0 && tickCount % 12 == 0) {
					SafetyUtils.spawnParticles(level, ParticleTypes.ENCHANT, item.position().add(0, 0.25, 0), 2, 0.1, 0.1, 0.1, 0.05);
					sparkleBudget--;
				}
			}

			List<ExperienceOrb> orbs = level.getEntitiesOfClass(ExperienceOrb.class, box);
			for (ExperienceOrb orb : orbs) {
				if (!orb.isAlive() || orb.isRemoved()) {
					continue;
				}
				double distSqr = orb.position().distanceToSqr(target);
				if (distSqr > maxDistSqr || distSqr < 0.16) {
					continue;
				}
				Vec3 pull = target.subtract(orb.position()).normalize().scale(0.34);
				orb.setDeltaMovement(orb.getDeltaMovement().scale(0.55).add(pull));
				orb.hurtMarked = true;
			}
		}
	}

	private static boolean hasActiveLootMagnet(ServerPlayer player) {
		Inventory inv = player.getInventory();
		int size = inv.getContainerSize();
		for (int i = 0; i < size; i++) {
			ItemStack stack = inv.getItem(i);
			if (CustomItems.isCustomItem(stack, CustomItems.RELIC_LOOT_MAGNET)
					&& CustomItems.getCustomBoolean(stack, GadgetItems.KEY_MAGNET_ACTIVE, true)) {
				return true;
			}
		}
		return false;
	}

	// =========================================================================
	// 5. Decoy Totem (relic_decoy_totem)
	// =========================================================================

	private static InteractionResult handleDecoyTotem(ServerPlayer player, MinecraftServer server) {
		if (isOnCooldown(player, server, CustomItems.RELIC_DECOY_TOTEM, true)) {
			return InteractionResult.SUCCESS;
		}

		ServerLevel level = player.level();
		Vec3 pos = player.position();

		ArmorStand decoy = new ArmorStand(level, pos.x, pos.y, pos.z);
		decoy.setYRot(player.getYRot());
		decoy.setYBodyRot(player.getYRot());
		decoy.setYHeadRot(player.getYRot());
		decoy.setInvulnerable(true);
		decoy.setGlowingTag(true);
		decoy.setShowArms(true);
		decoy.setNoBasePlate(true);
		decoy.setCustomName(CustomItems.plainText("✦ " + player.getScoreboardName() + "'s Decoy", ChatFormatting.AQUA, ChatFormatting.BOLD));
		decoy.setCustomNameVisible(true);
		decoy.addTag(GadgetItems.TAG_DECOY_STAND);

		// Dress decoy in glowing cyan armor + festive jack-o-lantern head
		decoy.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.JACK_O_LANTERN));
		decoy.setItemSlot(EquipmentSlot.CHEST, createDyedLeather(Items.LEATHER_CHESTPLATE, 0x00D4E0));
		decoy.setItemSlot(EquipmentSlot.LEGS, createDyedLeather(Items.LEATHER_LEGGINGS, 0x00A8C6));
		decoy.setItemSlot(EquipmentSlot.FEET, createDyedLeather(Items.LEATHER_BOOTS, 0x0082A8));

		level.addFreshEntity(decoy);

		// Grant 4s Invisibility + Speed II to the player
		player.addEffect(new MobEffectInstance(MobEffects.INVISIBILITY, 80, 0, false, false, true));
		player.addEffect(new MobEffectInstance(MobEffects.SPEED, 80, 1, false, true, true));

		// Smoke & totem burst
		SafetyUtils.spawnParticles(level, ParticleTypes.POOF, pos.add(0, 1.0, 0), 26, 0.45, 0.65, 0.45, 0.08);
		SafetyUtils.spawnParticles(level, ParticleTypes.LARGE_SMOKE, pos.add(0, 0.8, 0), 16, 0.4, 0.4, 0.4, 0.05);
		SafetyUtils.spawnParticles(level, ParticleTypes.TOTEM_OF_UNDYING, pos.add(0, 1.1, 0), 20, 0.4, 0.6, 0.4, 0.15);
		SafetyUtils.playSoundAt(level, pos, SoundEvents.TOTEM_USE, SoundSource.PLAYERS, 0.55f, 1.35f);

		// Immediately distract hostile mobs within 16 blocks
		int distracted = distractHostilesToward(level, decoy, player.getUUID());

		long expiresTick = server.getTickCount() + DECOY_LIFETIME_TICKS;
		ACTIVE_DECOYS.put(decoy.getUUID(), new ActiveDecoy(decoy.getUUID(), player.getUUID(), level.dimension(), expiresTick));

		String msg = distracted > 0
				? "🛡 Decoy deployed! Fooled " + distracted + " hostile mob(s) for 8s!"
				: "🛡 Decoy deployed! Vanished in smoke for 4s!";
		SafetyUtils.sendActionBar(player, msg, ChatFormatting.YELLOW);

		setCooldown(player, server, CustomItems.RELIC_DECOY_TOTEM, CD_DECOY_TOTEM_TICKS);
		return InteractionResult.SUCCESS;
	}

	private static ItemStack createDyedLeather(net.minecraft.world.item.Item leatherItem, int rgb) {
		ItemStack stack = new ItemStack(leatherItem);
		stack.set(DataComponents.DYED_COLOR, new DyedItemColor(rgb));
		return stack;
	}

	private static boolean isHostileOrBoss(LivingEntity entity) {
		if (entity instanceof Enemy) {
			return true;
		}
		Set<String> tags = entity.entityTags();
		return tags.contains("trioguild_boss") || tags.contains("trioguild_boss_minion");
	}

	private static int distractHostilesToward(ServerLevel level, ArmorStand decoy, UUID ownerUuid) {
		AABB box = AABB.ofSize(decoy.position(), DECOY_DISTRACT_RADIUS * 2.0, 12.0, DECOY_DISTRACT_RADIUS * 2.0);
		int count = 0;
		for (Mob mob : level.getEntitiesOfClass(Mob.class, box)) {
			if (!isHostileOrBoss(mob) || !mob.isAlive() || mob.isRemoved()) {
				continue;
			}
			LivingEntity currentTarget = mob.getTarget();
			if (currentTarget == null || currentTarget.getUUID().equals(ownerUuid)) {
				mob.setTarget(decoy);
				mob.getNavigation().moveTo(decoy, 1.15);
				count++;
			}
		}
		return count;
	}

	private static void tickDecoys(MinecraftServer server, int tickCount) {
		if (ACTIVE_DECOYS.isEmpty()) {
			return;
		}
		Iterator<Map.Entry<UUID, ActiveDecoy>> it = ACTIVE_DECOYS.entrySet().iterator();
		while (it.hasNext()) {
			ActiveDecoy entry = it.next().getValue();
			ServerLevel level = server.getLevel(entry.dimension());
			if (level == null) {
				it.remove();
				continue;
			}
			Entity entity = level.getEntity(entry.standUuid());
			if (!(entity instanceof ArmorStand decoy) || decoy.isRemoved()) {
				it.remove();
				continue;
			}

			if (tickCount >= entry.expiresTick()) {
				Vec3 pos = decoy.position().add(0, 1.0, 0);
				SafetyUtils.spawnParticles(level, ParticleTypes.POOF, pos, 22, 0.4, 0.6, 0.4, 0.08);
				SafetyUtils.spawnParticles(level, ParticleTypes.ENCHANT, pos, 16, 0.4, 0.5, 0.4, 0.12);
				SafetyUtils.playSoundAt(level, pos, SoundEvents.PUFFER_FISH_BLOW_OUT, SoundSource.PLAYERS, 0.7f, 1.3f);
				decoy.discard();
				it.remove();
				continue;
			}

			if (tickCount % 10 == 0) {
				distractHostilesToward(level, decoy, entry.ownerUuid());
				SafetyUtils.spawnParticles(level, ParticleTypes.ENCHANT, decoy.position().add(0, 1.2, 0), 5, 0.3, 0.4, 0.3, 0.05);
			}
		}
	}

	// =========================================================================
	// 6. Gravity Slam Mace (relic_gravity_slam)
	// =========================================================================

	private static InteractionResult handleGravitySlam(ServerPlayer player, MinecraftServer server) {
		if (isOnCooldown(player, server, CustomItems.RELIC_GRAVITY_SLAM, true)) {
			return InteractionResult.SUCCESS;
		}

		ServerLevel level = player.level();
		Vec3 center = player.position();
		boolean airborneBonus = !player.onGround();
		float damage = airborneBonus ? 13.0f : 9.0f;

		// Grant 4s fall-damage immunity so midair slams are always safe
		SafetyUtils.grantFallImmunity(player, 80);

		AABB box = AABB.ofSize(center, GRAVITY_SLAM_RADIUS * 2.0, 8.0, GRAVITY_SLAM_RADIUS * 2.0);
		double maxDistSqr = GRAVITY_SLAM_RADIUS * GRAVITY_SLAM_RADIUS;
		int hitCount = 0;

		for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, box)) {
			// Strictly hostile mobs & TrioGuild custom bosses/minions only: never players, tamed pets, or gadget markers!
			if (!isHostileOrBoss(target) || target instanceof ServerPlayer) {
				continue;
			}
			if (target instanceof TamableAnimal tame && tame.isTame()) {
				continue;
			}
			if (!target.isAlive() || target.isRemoved()) {
				continue;
			}
			Set<String> tags = target.entityTags();
			if (tags.contains(GadgetItems.TAG_DECOY_STAND) || tags.contains(GadgetItems.TAG_FAKE_TNT)) {
				continue;
			}
			if (target.position().distanceToSqr(center) > maxDistSqr) {
				continue;
			}

			target.hurtServer(level, player.damageSources().playerAttack(player), damage);

			Vec3 away = target.position().subtract(center);
			Vec3 horizontal = new Vec3(away.x, 0.0, away.z);
			if (horizontal.lengthSqr() > 0.001) {
				horizontal = horizontal.normalize().scale(0.65);
			} else {
				horizontal = Vec3.ZERO;
			}
			target.setDeltaMovement(horizontal.x, airborneBonus ? 0.85 : 0.72, horizontal.z);
			target.hurtMarked = true;

			SafetyUtils.spawnParticles(level, ParticleTypes.CRIT, target.position().add(0, 1.0, 0), 8, 0.25, 0.3, 0.25, 0.12);
			hitCount++;
		}

		// Expanding build-safe shockwave particle rings (ZERO block damage!)
		SafetyUtils.spawnParticles(level, ParticleTypes.GUST_EMITTER_SMALL, center.add(0, 0.4, 0), 1, 0.0, 0.0, 0.0, 0.0);
		double[] ringRadii = {2.0, 4.0, 6.0};
		for (double r : ringRadii) {
			int points = (int) (r * 7);
			for (int i = 0; i < points; i++) {
				double angle = (2.0 * Math.PI * i) / points;
				Vec3 ringPos = new Vec3(center.x + Math.cos(angle) * r, center.y + 0.25, center.z + Math.sin(angle) * r);
				SafetyUtils.spawnParticles(level, ParticleTypes.CLOUD, ringPos, 1, 0.04, 0.05, 0.04, 0.02);
				if (i % 2 == 0) {
					SafetyUtils.spawnParticles(level, ParticleTypes.CRIT, ringPos.add(0, 0.15, 0), 1, 0.03, 0.05, 0.03, 0.05);
				}
			}
		}

		SafetyUtils.playSoundAt(level, center, SoundEvents.MACE_SMASH_GROUND_HEAVY, SoundSource.PLAYERS, 1.0f, airborneBonus ? 0.9f : 1.05f);
		SafetyUtils.playSoundAt(level, center, SoundEvents.GENERIC_EXPLODE.value(), SoundSource.PLAYERS, 0.65f, 1.15f);

		String msg = hitCount > 0
				? "💥 Gravity Slam" + (airborneBonus ? " (AIR BONUS!)" : "") + " launched " + hitCount + " hostile(s)!"
				: "💥 Gravity Slam shockwave!";
		SafetyUtils.sendActionBar(player, msg, ChatFormatting.LIGHT_PURPLE);

		setCooldown(player, server, CustomItems.RELIC_GRAVITY_SLAM, CD_GRAVITY_SLAM_TICKS);
		return InteractionResult.SUCCESS;
	}

	// =========================================================================
	// Tick & Cleanup
	// =========================================================================

	public static void onServerTick(MinecraftServer server) {
		int tickCount = server.getTickCount();
		tickLootMagnets(server, tickCount);
		tickDecoys(server, tickCount);
	}

	public static void cleanup(MinecraftServer server) {
		if (server != null) {
			for (ActiveDecoy entry : ACTIVE_DECOYS.values()) {
				ServerLevel level = server.getLevel(entry.dimension());
				if (level != null) {
					Entity entity = level.getEntity(entry.standUuid());
					if (entity != null && !entity.isRemoved()) {
						entity.discard();
					}
				}
			}
			sweepOrphanedDecoys(server);
		}
		ACTIVE_DECOYS.clear();
		COOLDOWNS.clear();
		LAST_USE_TICK.clear();
		VEIN_BREAKING_GUARD.clear();
	}

	public static void sweepOrphanedDecoys(MinecraftServer server) {
		if (server == null) {
			return;
		}
		for (ServerLevel level : server.getAllLevels()) {
			for (Entity entity : level.getAllEntities()) {
				if (entity.entityTags().contains(GadgetItems.TAG_DECOY_STAND) && !entity.isRemoved()) {
					entity.discard();
				}
			}
		}
	}

	// =========================================================================
	// Cooldown Helpers (25% faster for TRICKSTER role)
	// =========================================================================

	private static boolean isOnCooldown(ServerPlayer player, MinecraftServer server, String itemId, boolean notify) {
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
		if (notify) {
			double seconds = remaining / 20.0;
			SafetyUtils.sendActionBar(
					player,
					"⏳ Cooldown: " + String.format(Locale.ROOT, "%.1fs", seconds),
					ChatFormatting.YELLOW
			);
			SafetyUtils.playSoundToPlayer(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.4f, 0.7f);
		}
		return true;
	}

	private static void setCooldown(ServerPlayer player, MinecraftServer server, String itemId, int baseTicks) {
		int adjusted = baseTicks;
		GuildState.Role role = GuildState.get(server).getRole(player.getUUID());
		if (role == GuildState.Role.TRICKSTER) {
			adjusted = Math.max(10, (int) Math.round(baseTicks * 0.75));
		}
		long readyTick = server.getTickCount() + (long) adjusted;
		COOLDOWNS.computeIfAbsent(player.getUUID(), ignored -> new ConcurrentHashMap<>())
				.put(itemId, readyTick);
	}
}
