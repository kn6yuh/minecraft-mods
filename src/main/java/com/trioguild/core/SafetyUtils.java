package com.trioguild.core;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared safety invariants (strict no-death pranks, temporary fall-damage immunity,
 * safe teleport validation, Essential Mod host permission check) plus chat/actionbar/sound/particle helpers.
 */
public final class SafetyUtils {
	public static final String TAG_SAFE_FIREWORK = "trioguild_safe_firework";

	private static final Map<UUID, Long> FALL_IMMUNITY_UNTIL_TICK = new ConcurrentHashMap<>();
	private static final double MAX_SAFE_HORIZONTAL_SPEED = 2.0;
	private static final double MAX_SAFE_VERTICAL_SPEED = 1.4;
	private static final float MIN_NON_LETHAL_HEALTH = 2.0f;

	private static boolean hooksRegistered = false;

	private SafetyUtils() {
	}

	/**
	 * Registers server lifecycle, tick, and damage hooks for fall-damage immunity.
	 * Called once from {@link com.trioguild.TrioGuildMod#onInitialize()}.
	 */
	public static void registerHooks() {
		if (hooksRegistered) {
			return;
		}
		hooksRegistered = true;

		ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
			if (source.getDirectEntity() instanceof FireworkRocketEntity fw
					&& fw.entityTags().contains(TAG_SAFE_FIREWORK)) {
				return false;
			}
			if (source.getEntity() instanceof FireworkRocketEntity fw
					&& fw.entityTags().contains(TAG_SAFE_FIREWORK)) {
				return false;
			}
			if (entity instanceof ServerPlayer player) {
				if ((source.is(DamageTypeTags.IS_FALL) || source.is(DamageTypes.FALL)) && hasFallImmunity(player)) {
					player.resetFallDistance();
					return false;
				}
			}
			return true;
		});

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (FALL_IMMUNITY_UNTIL_TICK.isEmpty()) {
				return;
			}
			long now = server.getTickCount();
			Iterator<Map.Entry<UUID, Long>> it = FALL_IMMUNITY_UNTIL_TICK.entrySet().iterator();
			while (it.hasNext()) {
				Map.Entry<UUID, Long> entry = it.next();
				if (now > entry.getValue()) {
					it.remove();
					continue;
				}
				ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
				if (player != null) {
					player.resetFallDistance();
				}
			}
		});

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> FALL_IMMUNITY_UNTIL_TICK.clear());
	}

	// === Fall Immunity ===

	public static void grantFallImmunity(ServerPlayer player, int ticks) {
		if (player == null || ticks <= 0) {
			return;
		}
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		long expiresAt = server.getTickCount() + (long) ticks;
		FALL_IMMUNITY_UNTIL_TICK.merge(player.getUUID(), expiresAt, Math::max);
		player.resetFallDistance();
	}

	public static boolean hasFallImmunity(ServerPlayer player) {
		if (player == null) {
			return false;
		}
		Long until = FALL_IMMUNITY_UNTIL_TICK.get(player.getUUID());
		if (until == null) {
			return false;
		}
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return false;
		}
		if (server.getTickCount() <= until) {
			return true;
		}
		FALL_IMMUNITY_UNTIL_TICK.remove(player.getUUID());
		return false;
	}

	// === Safe Non-Lethal Knockback & Damage ===

	/**
	 * Applies a clamped, safe velocity vector to a player and grants fall-damage immunity.
	 * Sets {@code player.hurtMarked = true} so the vanilla client receives the velocity update.
	 */
	public static void applySafeVelocity(ServerPlayer player, Vec3 velocity, int fallImmunityTicks) {
		if (player == null || velocity == null) {
			return;
		}
		double vx = clamp(velocity.x, -MAX_SAFE_HORIZONTAL_SPEED, MAX_SAFE_HORIZONTAL_SPEED);
		double vy = clamp(velocity.y, -MAX_SAFE_VERTICAL_SPEED, MAX_SAFE_VERTICAL_SPEED);
		double vz = clamp(velocity.z, -MAX_SAFE_HORIZONTAL_SPEED, MAX_SAFE_HORIZONTAL_SPEED);

		grantFallImmunity(player, Math.max(fallImmunityTicks, 60));
		player.setDeltaMovement(vx, vy, vz);
		player.hurtMarked = true;
	}

	public static void applySafeKnockback(ServerPlayer player, double dx, double dy, double dz, int fallImmunityTicks) {
		applySafeVelocity(player, new Vec3(dx, dy, dz), fallImmunityTicks);
	}

	/**
	 * Strictly non-lethal damage helper for pranks: clamps remaining HP to at least 2.0 (1 full heart).
	 */
	public static void applyNonLethalDamage(ServerPlayer player, float amount) {
		if (player == null || amount <= 0.0f) {
			return;
		}
		float current = player.getHealth();
		if (current <= MIN_NON_LETHAL_HEALTH) {
			return;
		}
		float next = Math.max(MIN_NON_LETHAL_HEALTH, current - amount);
		player.setHealth(next);
	}

	// === Safe Location & Teleportation ===

	public static boolean isHazardousBlock(BlockState state) {
		if (state.isAir()) {
			return false;
		}
		FluidState fluid = state.getFluidState();
		if (fluid.is(FluidTags.LAVA)) {
			return true;
		}
		Block block = state.getBlock();
		return block == Blocks.LAVA
				|| block == Blocks.FIRE
				|| block == Blocks.SOUL_FIRE
				|| block == Blocks.CACTUS
				|| block == Blocks.MAGMA_BLOCK
				|| block == Blocks.POWDER_SNOW
				|| block == Blocks.WITHER_ROSE
				|| block == Blocks.SWEET_BERRY_BUSH
				|| block == Blocks.CAMPFIRE
				|| block == Blocks.SOUL_CAMPFIRE
				|| block == Blocks.LAVA_CAULDRON
				|| block == Blocks.POWDER_SNOW_CAULDRON
				|| block == Blocks.POINTED_DRIPSTONE;
	}

	/**
	 * Validates that a player standing at {@code feetPos} will not suffocate, burn, hit hazards, or fall into void/lava.
	 */
	public static boolean isSafeLocation(ServerLevel level, BlockPos feetPos) {
		if (level == null || feetPos == null) {
			return false;
		}
		if (feetPos.getY() <= level.getMinY() + 1 || feetPos.getY() >= level.getMaxY() - 2) {
			return false;
		}

		BlockState feetState = level.getBlockState(feetPos);
		BlockState headState = level.getBlockState(feetPos.above());
		if (!feetState.getCollisionShape(level, feetPos).isEmpty()
				|| !headState.getCollisionShape(level, feetPos.above()).isEmpty()) {
			return false;
		}
		if (isHazardousBlock(feetState) || isHazardousBlock(headState)) {
			return false;
		}

		// Require solid non-hazardous ground within 3 blocks below feet (never void or lava)
		for (int dy = 1; dy <= 3; dy++) {
			BlockPos belowPos = feetPos.below(dy);
			BlockState belowState = level.getBlockState(belowPos);
			if (isHazardousBlock(belowState)) {
				return false;
			}
			if (!belowState.getCollisionShape(level, belowPos).isEmpty()) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Searches near {@code origin} for a safe standing position.
	 */
	public static Optional<BlockPos> findSafeLocationNear(
			ServerLevel level,
			BlockPos origin,
			int horizontalRadius,
			int verticalRange
	) {
		if (isSafeLocation(level, origin)) {
			return Optional.of(origin);
		}
		for (int r = 0; r <= horizontalRadius; r++) {
			for (int dy = 0; dy <= verticalRange; dy++) {
				int[] yOffsets = dy == 0 ? new int[]{0} : new int[]{dy, -dy};
				for (int yOff : yOffsets) {
					for (int dx = -r; dx <= r; dx++) {
						for (int dz = -r; dz <= r; dz++) {
							if (Math.abs(dx) != r && Math.abs(dz) != r) {
								continue;
							}
							BlockPos candidate = origin.offset(dx, yOff, dz);
							if (isSafeLocation(level, candidate)) {
								return Optional.of(candidate);
							}
						}
					}
				}
			}
		}
		return Optional.empty();
	}

	/**
	 * Safely teleports a player after validating destination safety (with small nearby fallback search).
	 */
	public static boolean safeTeleport(
			ServerPlayer player,
			ServerLevel targetLevel,
			double x,
			double y,
			double z,
			float yaw,
			float pitch,
			int fallImmunityTicks
	) {
		BlockPos requested = BlockPos.containing(x, y, z);
		double destX = x;
		double destY = y;
		double destZ = z;

		if (!isSafeLocation(targetLevel, requested)) {
			Optional<BlockPos> fallback = findSafeLocationNear(targetLevel, requested, 3, 4);
			if (fallback.isEmpty()) {
				return false;
			}
			BlockPos safe = fallback.get();
			destX = safe.getX() + 0.5;
			destY = safe.getY();
			destZ = safe.getZ() + 0.5;
		}

		grantFallImmunity(player, Math.max(fallImmunityTicks, 60));
		player.teleportTo(targetLevel, destX, destY, destZ, Set.of(), yaw, pitch, false);
		playSoundAt(targetLevel, new Vec3(destX, destY, destZ), SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.9f, 1.0f);
		spawnParticles(targetLevel, ParticleTypes.PORTAL, new Vec3(destX, destY + 1.0, destZ), 24, 0.4, 0.7, 0.4, 0.1);
		return true;
	}

	// === Essential Mod Host / Admin Check ===

	/**
	 * Returns true if the command source has Gamemaster/Admin permission OR is the singleplayer/Essential Mod host.
	 */
	public static boolean isHostOrAdmin(CommandSourceStack source) {
		if (source == null) {
			return false;
		}
		if (source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)) {
			return true;
		}
		ServerPlayer player = source.getPlayer();
		return player != null && source.getServer().isSingleplayerOwner(player.nameAndId());
	}

	// === Chat, Actionbar, Sound, Particle Helpers ===

	public static Component prefix() {
		return Component.literal("[TrioGuild] ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD);
	}

	public static void sendChat(ServerPlayer player, Component message) {
		if (player != null && message != null) {
			player.sendSystemMessage(message, false);
		}
	}

	public static void sendPrefixedChat(ServerPlayer player, String text, ChatFormatting color) {
		if (player != null) {
			player.sendSystemMessage(
					prefix().copy().append(Component.literal(text).withStyle(color)),
					false
			);
		}
	}

	public static void broadcast(MinecraftServer server, Component message) {
		if (server != null && message != null) {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				player.sendSystemMessage(message, false);
			}
		}
	}

	public static void broadcastPrefixed(MinecraftServer server, String text, ChatFormatting color) {
		broadcast(server, prefix().copy().append(Component.literal(text).withStyle(color)));
	}

	public static void sendActionBar(ServerPlayer player, Component message) {
		if (player != null && message != null) {
			player.sendSystemMessage(message, true);
		}
	}

	public static void sendActionBar(ServerPlayer player, String text, ChatFormatting color) {
		sendActionBar(player, Component.literal(text).withStyle(color));
	}

	/**
	 * Plays a sound privately to a single player via vanilla sound packet.
	 */
	public static void playSoundToPlayer(ServerPlayer player, SoundEvent sound, float volume, float pitch) {
		if (player == null || sound == null) {
			return;
		}
		player.connection.send(new ClientboundSoundPacket(
				BuiltInRegistries.SOUND_EVENT.wrapAsHolder(sound),
				SoundSource.PLAYERS,
				player.getX(),
				player.getY(),
				player.getZ(),
				volume,
				pitch,
				player.level().getRandom().nextLong()
		));
	}

	public static void playSoundAt(
			ServerLevel level,
			Vec3 pos,
			SoundEvent sound,
			SoundSource source,
			float volume,
			float pitch
	) {
		if (level == null || pos == null || sound == null) {
			return;
		}
		level.playSound(null, pos.x, pos.y, pos.z, sound, source, volume, pitch);
	}

	public static <T extends ParticleOptions> void spawnParticles(
			ServerLevel level,
			T particle,
			Vec3 pos,
			int count,
			double dx,
			double dy,
			double dz,
			double speed
	) {
		if (level == null || particle == null || pos == null) {
			return;
		}
		level.sendParticles(particle, pos.x, pos.y, pos.z, count, dx, dy, dz, speed);
	}

	private static double clamp(double value, double min, double max) {
		return Math.max(min, Math.min(max, value));
	}
}
