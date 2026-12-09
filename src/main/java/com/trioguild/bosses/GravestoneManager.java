package com.trioguild.bosses;

import com.trioguild.TrioGuildMod;
import com.trioguild.core.CustomItems;
import com.trioguild.core.GuildState;
import com.trioguild.core.ModConfig;
import com.trioguild.core.SafetyUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Persistent Boss Gravestones: guarantees zero gear loss during boss fights (or all deaths if configured).
 * Captures 100% of a dying player's inventory/armor/offhand into {@link GuildState} before vanilla drops items,
 * spawns an indestructible glowing gravestone marker with a tall particle beacon, and restores items on right-click.
 */
public final class GravestoneManager {
	public static final String TAG_GRAVESTONE = "trioguild_gravestone";
	private static final String TAG_ID_PREFIX = "trioguild_grave_id:";
	private static final double BOSS_PROXIMITY_RADIUS = 128.0;
	private static final long FRIEND_UNLOCK_TICKS = 6000L; // 5 minutes

	/** Maps persisted GravestoneEntry UUID -> live marker ArmorStand UUID. */
	private static final Map<UUID, UUID> MARKER_ENTITIES = new HashMap<>();

	private GravestoneManager() {
	}

	/**
	 * Intercepts player death in {@code ServerLivingEntityEvents.ALLOW_DEATH}.
	 * Always returns {@code true} so death & respawn proceed normally, while saving & clearing inventory first.
	 */
	public static boolean onAllowDeath(LivingEntity entity, DamageSource source, float damageAmount) {
		if (!(entity instanceof ServerPlayer player)) {
			return true;
		}
		if (!(player.level() instanceof ServerLevel level)) {
			return true;
		}
		MinecraftServer server = level.getServer();
		if (server == null) {
			return true;
		}
		if (Boolean.TRUE.equals(level.getGameRules().get(GameRules.KEEP_INVENTORY))) {
			return true;
		}

		ModConfig config = TrioGuildMod.getConfig();
		boolean shouldCreate = config.gravestoneOnAllDeaths
				|| (config.gravestoneOnBossDeath
				&& (BossManager.isAnyBossActiveNear(level, player.position(), BOSS_PROXIMITY_RADIUS)
				|| BossManager.isAnyBossActive(server)));

		if (!shouldCreate) {
			return true;
		}

		Inventory inv = player.getInventory();
		List<ItemStack> capturedItems = new ArrayList<>();
		List<Integer> capturedSlots = new ArrayList<>();

		int totalSlots = inv.getContainerSize();
		for (int slot = 0; slot < totalSlots; slot++) {
			ItemStack stack = inv.getItem(slot);
			if (!stack.isEmpty()) {
				capturedItems.add(stack.copy());
				capturedSlots.add(slot);
			}
		}

		if (capturedItems.isEmpty()) {
			return true;
		}

		// Clear inventory so vanilla drops ZERO items on death.
		inv.clearContent();
		inv.setChanged();

		Vec3 gravePos = findSafeGravestonePosition(level, player.position());
		String dimId = level.dimension().identifier().toString();
		String ownerName = player.getScoreboardName();

		GuildState.GravestoneEntry entry = new GuildState.GravestoneEntry(
				UUID.randomUUID(),
				player.getUUID(),
				ownerName,
				dimId,
				gravePos.x,
				gravePos.y,
				gravePos.z,
				server.overworld().getLevelData().getGameTime(),
				capturedItems,
				capturedSlots
		);

		GuildState state = GuildState.get(server);
		state.addGravestone(entry);

		spawnOrFindMarker(level, entry);

		SafetyUtils.playSoundAt(level, gravePos, SoundEvents.BEACON_ACTIVATE, SoundSource.PLAYERS, 0.9f, 1.2f);
		SafetyUtils.spawnParticles(level, ParticleTypes.END_ROD, gravePos.add(0, 1.0, 0), 30, 0.5, 1.2, 0.5, 0.05);

		int bx = (int) Math.floor(gravePos.x);
		int by = (int) Math.floor(gravePos.y);
		int bz = (int) Math.floor(gravePos.z);
		String shortDim = shortDimensionName(dimId);

		SafetyUtils.sendPrefixedChat(
				player,
				"⚰ Don't worry! 100% of your gear (" + capturedItems.size()
						+ " stacks) is safe at X:" + bx + " Y:" + by + " Z:" + bz
						+ " (" + shortDim + "). Right-click your glowing gravestone to reclaim!",
				ChatFormatting.AQUA
		);
		SafetyUtils.broadcastPrefixed(
				server,
				"⚰ " + ownerName + "'s Boss Gravestone appeared at X:" + bx + " Y:" + by + " Z:" + bz + " (" + shortDim + ")!",
				ChatFormatting.GRAY
		);

		return true;
	}

	/**
	 * Handles right-clicking a gravestone ArmorStand marker to reclaim stored gear.
	 */
	public static InteractionResult onUseEntity(
			Player player,
			Level world,
			InteractionHand hand,
			Entity entity,
			@Nullable EntityHitResult hitResult
	) {
		if (!(entity instanceof ArmorStand stand) || !stand.entityTags().contains(TAG_GRAVESTONE)) {
			return InteractionResult.PASS;
		}
		if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
			return InteractionResult.SUCCESS;
		}
		// Prevent offhand double-firing and never allow vanilla to pull items off the marker stand.
		if (hand != InteractionHand.MAIN_HAND) {
			return InteractionResult.SUCCESS;
		}

		MinecraftServer server = ((ServerLevel) world).getServer();
		if (server == null) {
			return InteractionResult.SUCCESS;
		}

		UUID gravestoneId = extractGravestoneId(stand);
		GuildState state = GuildState.get(server);
		GuildState.GravestoneEntry entry = gravestoneId != null ? state.getGravestone(gravestoneId) : null;

		if (entry == null) {
			// Orphaned marker from an already-reclaimed gravestone
			stand.discard();
			return InteractionResult.SUCCESS;
		}

		boolean isOwner = serverPlayer.getUUID().equals(entry.getOwnerUuid());
		boolean isAdmin = SafetyUtils.isHostOrAdmin(serverPlayer.createCommandSourceStack());
		long nowGameTime = server.overworld().getLevelData().getGameTime();
		long elapsedTicks = Math.max(0L, nowGameTime - entry.getCreatedTick());
		boolean unlockedForFriends = elapsedTicks >= FRIEND_UNLOCK_TICKS;

		if (!isOwner && !isAdmin && !unlockedForFriends) {
			long remainingSec = Math.max(1L, (FRIEND_UNLOCK_TICKS - elapsedTicks + 19L) / 20L);
			SafetyUtils.sendActionBar(
					serverPlayer,
					"⚰ This is " + entry.getOwnerName() + "'s Gravestone! Teammates can help in " + remainingSec + "s.",
					ChatFormatting.YELLOW
			);
			SafetyUtils.playSoundToPlayer(serverPlayer, SoundEvents.VILLAGER_NO, 0.8f, 1.0f);
			return InteractionResult.SUCCESS;
		}

		restoreEntryToPlayer(server, entry, serverPlayer, stand);
		return InteractionResult.SUCCESS;
	}

	/**
	 * Called on server startup to re-spawn markers for any persisted gravestones in loaded chunks.
	 */
	public static void onServerStarted(MinecraftServer server) {
		MARKER_ENTITIES.clear();
		reconcileMarkers(server, false);
	}

	/**
	 * Called on server stopping to clear runtime entity cache (persisted data stays safe in {@link GuildState}).
	 */
	public static void onServerStopping(MinecraftServer server) {
		MARKER_ENTITIES.clear();
	}

	/**
	 * Periodic tick: every 10 ticks emits a tall glowing particle beacon above every loaded gravestone
	 * and ensures its marker ArmorStand is present (surviving chunk unloads and restarts).
	 */
	public static void tick(MinecraftServer server) {
		if (server.getTickCount() % 10 != 0) {
			return;
		}
		reconcileMarkers(server, true);
	}

	private static void reconcileMarkers(MinecraftServer server, boolean emitBeacon) {
		GuildState state = GuildState.get(server);
		List<GuildState.GravestoneEntry> entries = state.getGravestones();
		if (entries.isEmpty()) {
			return;
		}

		for (GuildState.GravestoneEntry entry : entries) {
			ServerLevel level = server.getLevel(entry.dimensionKey());
			if (level == null) {
				continue;
			}
			BlockPos blockPos = BlockPos.containing(entry.getX(), entry.getY(), entry.getZ());
			if (!level.isLoaded(blockPos)) {
				continue;
			}

			ArmorStand marker = ensureMarkerAlive(level, entry);
			if (emitBeacon && marker != null) {
				Vec3 base = new Vec3(entry.getX(), entry.getY(), entry.getZ());
				for (double yOff = 0.5; yOff <= 12.0; yOff += 1.5) {
					SafetyUtils.spawnParticles(
							level,
							ParticleTypes.END_ROD,
							base.add(0.0, yOff, 0.0),
							1,
							0.08,
							0.15,
							0.08,
							0.01
					);
				}
				SafetyUtils.spawnParticles(
						level,
						ParticleTypes.SOUL_FIRE_FLAME,
						base.add(0.0, 1.3, 0.0),
						3,
						0.25,
						0.25,
						0.25,
						0.02
				);
			}
		}
	}

	@Nullable
	private static ArmorStand ensureMarkerAlive(ServerLevel level, GuildState.GravestoneEntry entry) {
		UUID knownUuid = MARKER_ENTITIES.get(entry.getId());
		if (knownUuid != null) {
			Entity existing = level.getEntity(knownUuid);
			if (existing instanceof ArmorStand stand && existing.isAlive() && !existing.isRemoved()) {
				return stand;
			}
		}
		return spawnOrFindMarker(level, entry);
	}

	@Nullable
	private static ArmorStand spawnOrFindMarker(ServerLevel level, GuildState.GravestoneEntry entry) {
		String idTag = TAG_ID_PREFIX + entry.getId();
		AABB searchBox = new AABB(
				entry.getX() - 3.0, entry.getY() - 3.0, entry.getZ() - 3.0,
				entry.getX() + 3.0, entry.getY() + 3.0, entry.getZ() + 3.0
		);
		List<ArmorStand> nearby = level.getEntitiesOfClass(
				ArmorStand.class,
				searchBox,
				stand -> stand.isAlive() && stand.entityTags().contains(idTag)
		);
		if (!nearby.isEmpty()) {
			ArmorStand found = nearby.get(0);
			// Clean up any accidental duplicates
			for (int i = 1; i < nearby.size(); i++) {
				nearby.get(i).discard();
			}
			MARKER_ENTITIES.put(entry.getId(), found.getUUID());
			return found;
		}

		ArmorStand stand = EntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.EVENT);
		if (stand == null) {
			return null;
		}
		stand.snapTo(entry.getX(), entry.getY(), entry.getZ(), 0.0f, 0.0f);
		stand.setInvisible(true);
		stand.setInvulnerable(true);
		stand.setNoGravity(true);
		stand.setNoBasePlate(true);
		stand.setGlowingTag(true);
		stand.setSilent(true);
		stand.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.SOUL_LANTERN));
		stand.setCustomName(
				Component.literal("⚰ " + entry.getOwnerName() + "'s Gravestone (Right-Click)")
						.withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
		);
		stand.setCustomNameVisible(true);
		stand.addTag(TAG_GRAVESTONE);
		stand.addTag(idTag);

		level.addFreshEntity(stand);
		MARKER_ENTITIES.put(entry.getId(), stand.getUUID());
		return stand;
	}

	private static void restoreEntryToPlayer(
			MinecraftServer server,
			GuildState.GravestoneEntry entry,
			ServerPlayer recipient,
			@Nullable ArmorStand clickedMarker
	) {
		Inventory inv = recipient.getInventory();
		List<ItemStack> items = entry.getItems();
		List<Integer> slots = entry.getSlots();
		boolean hasSlots = slots.size() == items.size();

		for (int i = 0; i < items.size(); i++) {
			ItemStack stack = items.get(i).copy();
			if (stack.isEmpty()) {
				continue;
			}
			boolean placedInOriginalSlot = false;
			if (hasSlots) {
				int originalSlot = slots.get(i);
				if (originalSlot >= 0 && originalSlot < inv.getContainerSize() && inv.getItem(originalSlot).isEmpty()) {
					inv.setItem(originalSlot, stack);
					placedInOriginalSlot = true;
				}
			}
			if (!placedInOriginalSlot) {
				CustomItems.giveOrDrop(recipient, stack);
			}
		}
		inv.setChanged();

		// Remove marker entity if present
		if (clickedMarker != null && !clickedMarker.isRemoved()) {
			clickedMarker.discard();
		} else {
			discardMarkerForEntry(server, entry);
		}
		MARKER_ENTITIES.remove(entry.getId());

		GuildState.get(server).removeGravestone(entry.getId());

		ServerLevel recipientLevel = (ServerLevel) recipient.level();
		SafetyUtils.playSoundToPlayer(recipient, SoundEvents.PLAYER_LEVELUP, 1.0f, 1.15f);
		SafetyUtils.spawnParticles(
				recipientLevel,
				ParticleTypes.TOTEM_OF_UNDYING,
				recipient.position().add(0.0, 1.0, 0.0),
				25,
				0.5,
				0.8,
				0.5,
				0.15
		);
		SafetyUtils.sendPrefixedChat(
				recipient,
				"✨ Reclaimed " + items.size() + " item stacks from " + entry.getOwnerName() + "'s Gravestone!",
				ChatFormatting.GREEN
		);
	}

	private static void discardMarkerForEntry(MinecraftServer server, GuildState.GravestoneEntry entry) {
		ServerLevel level = server.getLevel(entry.dimensionKey());
		if (level == null) {
			return;
		}
		UUID markerUuid = MARKER_ENTITIES.get(entry.getId());
		if (markerUuid != null) {
			Entity existing = level.getEntity(markerUuid);
			if (existing != null) {
				existing.discard();
			}
		}
		BlockPos blockPos = BlockPos.containing(entry.getX(), entry.getY(), entry.getZ());
		if (level.isLoaded(blockPos)) {
			String idTag = TAG_ID_PREFIX + entry.getId();
			AABB box = new AABB(
					entry.getX() - 4.0, entry.getY() - 4.0, entry.getZ() - 4.0,
					entry.getX() + 4.0, entry.getY() + 4.0, entry.getZ() + 4.0
			);
			for (ArmorStand stand : level.getEntitiesOfClass(ArmorStand.class, box, s -> s.entityTags().contains(idTag))) {
				stand.discard();
			}
		}
	}

	/**
	 * Formats all active gravestones for {@code /guild admin gravestone list}.
	 */
	public static List<String> listGravestones(MinecraftServer server) {
		GuildState state = GuildState.get(server);
		List<GuildState.GravestoneEntry> entries = state.getGravestones();
		List<String> lines = new ArrayList<>(entries.size());
		for (GuildState.GravestoneEntry entry : entries) {
			int x = (int) Math.floor(entry.getX());
			int y = (int) Math.floor(entry.getY());
			int z = (int) Math.floor(entry.getZ());
			String dim = shortDimensionName(entry.getDimension());
			lines.add(entry.getOwnerName() + " @ X:" + x + " Y:" + y + " Z:" + z
					+ " (" + dim + ") — " + entry.getItems().size() + " stacks");
		}
		return lines;
	}

	/**
	 * Remotely returns all active gravestones belonging to {@code target} for {@code /guild admin gravestone return <player>}.
	 *
	 * @return number of gravestones restored
	 */
	public static int returnGravestonesToPlayer(MinecraftServer server, ServerPlayer target) {
		GuildState state = GuildState.get(server);
		List<GuildState.GravestoneEntry> owned = state.getGravestonesFor(target.getUUID());
		if (owned.isEmpty()) {
			return 0;
		}
		int count = 0;
		for (GuildState.GravestoneEntry entry : owned) {
			restoreEntryToPlayer(server, entry, target, null);
			count++;
		}
		return count;
	}

	private static Vec3 findSafeGravestonePosition(ServerLevel level, Vec3 deathPos) {
		int clampedY = Math.max(level.getMinY() + 2, Math.min(level.getMaxY() - 4, (int) Math.floor(deathPos.y)));
		BlockPos origin = BlockPos.containing(deathPos.x, clampedY, deathPos.z);

		Optional<BlockPos> safe = SafetyUtils.findSafeLocationNear(level, origin, 4, 8);
		if (safe.isPresent()) {
			BlockPos pos = safe.get();
			return new Vec3(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
		}

		// Fallback: move upward out of lava or solid blocks so the gravestone is always reachable
		BlockPos cursor = origin;
		for (int i = 0; i < 24 && cursor.getY() < level.getMaxY() - 3; i++) {
			if (!SafetyUtils.isHazardousBlock(level.getBlockState(cursor))
					&& level.getBlockState(cursor).getCollisionShape(level, cursor).isEmpty()) {
				return new Vec3(cursor.getX() + 0.5, cursor.getY(), cursor.getZ() + 0.5);
			}
			cursor = cursor.above();
		}
		return new Vec3(origin.getX() + 0.5, clampedY, origin.getZ() + 0.5);
	}

	@Nullable
	private static UUID extractGravestoneId(ArmorStand stand) {
		for (String tag : stand.entityTags()) {
			if (tag.startsWith(TAG_ID_PREFIX)) {
				String raw = tag.substring(TAG_ID_PREFIX.length());
				try {
					return UUID.fromString(raw);
				} catch (IllegalArgumentException ignored) {
					return null;
				}
			}
		}
		return null;
	}

	private static String shortDimensionName(String dimId) {
		if (dimId == null) {
			return "overworld";
		}
		int idx = dimId.indexOf(':');
		return idx >= 0 ? dimId.substring(idx + 1) : dimId;
	}
}
