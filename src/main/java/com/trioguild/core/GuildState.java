package com.trioguild.core;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.trioguild.TrioGuildMod;
import net.minecraft.ChatFormatting;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Persistent world state for TrioGuild backed by Minecraft 26.2 {@link SavedData} and {@link SavedDataType}.
 * Stored under the overworld data storage so it persists cleanly across restarts and Essential Mod sessions.
 */
public class GuildState extends SavedData {
	public static final String PERSONAL_HOME_KEY = "home";

	public enum Role {
		VANGUARD("Vanguard", "[⚔ Vanguard]", ChatFormatting.RED),
		ARCHITECT("Architect", "[⚒ Architect]", ChatFormatting.GOLD),
		TRICKSTER("Trickster", "[✦ Trickster]", ChatFormatting.AQUA);

		public static final Codec<Role> CODEC = Codec.STRING.xmap(
				s -> fromString(s),
				Enum::name
		);

		private final String displayName;
		private final String badgeText;
		private final ChatFormatting color;

		Role(String displayName, String badgeText, ChatFormatting color) {
			this.displayName = displayName;
			this.badgeText = badgeText;
			this.color = color;
		}

		public String displayName() {
			return displayName;
		}

		public String badgeText() {
			return badgeText;
		}

		public ChatFormatting color() {
			return color;
		}

		public static Role fromString(String value) {
			if (value == null) {
				return VANGUARD;
			}
			try {
				return Role.valueOf(value.trim().toUpperCase(Locale.ROOT));
			} catch (IllegalArgumentException ignored) {
				return VANGUARD;
			}
		}

		@Nullable
		public static Role tryParse(String value) {
			if (value == null) {
				return null;
			}
			try {
				return Role.valueOf(value.trim().toUpperCase(Locale.ROOT));
			} catch (IllegalArgumentException ignored) {
				return null;
			}
		}
	}

	public enum BountyType {
		COMBAT,
		MINING,
		EXPLORING,
		BUILDING,
		BOSS,
		PRANK;

		public static final Codec<BountyType> CODEC = Codec.STRING.xmap(
				s -> {
					try {
						return BountyType.valueOf(s.trim().toUpperCase(Locale.ROOT));
					} catch (IllegalArgumentException ignored) {
						return COMBAT;
					}
				},
				Enum::name
		);
	}

	public record WarpLocation(String dimension, double x, double y, double z, float yaw, float pitch) {
		public static final Codec<WarpLocation> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.STRING.fieldOf("dimension").forGetter(WarpLocation::dimension),
				Codec.DOUBLE.fieldOf("x").forGetter(WarpLocation::x),
				Codec.DOUBLE.fieldOf("y").forGetter(WarpLocation::y),
				Codec.DOUBLE.fieldOf("z").forGetter(WarpLocation::z),
				Codec.FLOAT.optionalFieldOf("yaw", 0.0f).forGetter(WarpLocation::yaw),
				Codec.FLOAT.optionalFieldOf("pitch", 0.0f).forGetter(WarpLocation::pitch)
		).apply(instance, WarpLocation::new));

		public static WarpLocation fromPlayer(ServerPlayer player) {
			return new WarpLocation(
					player.level().dimension().identifier().toString(),
					player.getX(),
					player.getY(),
					player.getZ(),
					player.getYRot(),
					player.getXRot()
			);
		}

		public ResourceKey<Level> dimensionKey() {
			Identifier parsed = Identifier.tryParse(dimension);
			if (parsed == null) {
				return Level.OVERWORLD;
			}
			return ResourceKey.create(Registries.DIMENSION, parsed);
		}
	}

	public static class BountyEntry {
		public static final Codec<BountyEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				Codec.STRING.fieldOf("id").forGetter(BountyEntry::getId),
				BountyType.CODEC.fieldOf("type").forGetter(BountyEntry::getType),
				Codec.STRING.fieldOf("title").forGetter(BountyEntry::getTitle),
				Codec.STRING.optionalFieldOf("description", "").forGetter(BountyEntry::getDescription),
				Codec.INT.fieldOf("targetCount").forGetter(BountyEntry::getTargetCount),
				Codec.INT.optionalFieldOf("progress", 0).forGetter(BountyEntry::getProgress),
				Codec.INT.fieldOf("rewardCoins").forGetter(BountyEntry::getRewardCoins),
				Codec.INT.fieldOf("rewardXp").forGetter(BountyEntry::getRewardXp),
				Codec.BOOL.optionalFieldOf("completed", false).forGetter(BountyEntry::isCompleted)
		).apply(instance, BountyEntry::new));

		private String id;
		private BountyType type;
		private String title;
		private String description;
		private int targetCount;
		private int progress;
		private int rewardCoins;
		private int rewardXp;
		private boolean completed;

		public BountyEntry(
				String id,
				BountyType type,
				String title,
				String description,
				int targetCount,
				int progress,
				int rewardCoins,
				int rewardXp,
				boolean completed
		) {
			this.id = id;
			this.type = type;
			this.title = title;
			this.description = description == null ? "" : description;
			this.targetCount = Math.max(1, targetCount);
			this.progress = Math.max(0, progress);
			this.rewardCoins = Math.max(0, rewardCoins);
			this.rewardXp = Math.max(0, rewardXp);
			this.completed = completed;
		}

		public BountyEntry(String id, BountyType type, String title, int targetCount, int rewardCoins, int rewardXp) {
			this(id, type, title, "", targetCount, 0, rewardCoins, rewardXp, false);
		}

		public String getId() {
			return id;
		}

		public BountyType getType() {
			return type;
		}

		public String getTitle() {
			return title;
		}

		public String getDescription() {
			return description;
		}

		public int getTargetCount() {
			return targetCount;
		}

		public int getProgress() {
			return progress;
		}

		public void setProgress(int progress) {
			this.progress = Math.max(0, Math.min(progress, targetCount));
		}

		public int getRewardCoins() {
			return rewardCoins;
		}

		public int getRewardXp() {
			return rewardXp;
		}

		public boolean isCompleted() {
			return completed;
		}

		public void setCompleted(boolean completed) {
			this.completed = completed;
		}
	}

	public static class GravestoneEntry {
		public static final Codec<GravestoneEntry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
				UUIDUtil.STRING_CODEC.fieldOf("id").forGetter(GravestoneEntry::getId),
				UUIDUtil.STRING_CODEC.fieldOf("ownerUuid").forGetter(GravestoneEntry::getOwnerUuid),
				Codec.STRING.fieldOf("ownerName").forGetter(GravestoneEntry::getOwnerName),
				Codec.STRING.fieldOf("dimension").forGetter(GravestoneEntry::getDimension),
				Codec.DOUBLE.fieldOf("x").forGetter(GravestoneEntry::getX),
				Codec.DOUBLE.fieldOf("y").forGetter(GravestoneEntry::getY),
				Codec.DOUBLE.fieldOf("z").forGetter(GravestoneEntry::getZ),
				Codec.LONG.fieldOf("createdTick").forGetter(GravestoneEntry::getCreatedTick),
				ItemStack.CODEC.listOf().optionalFieldOf("items", List.of()).forGetter(GravestoneEntry::getItems),
				Codec.INT.listOf().optionalFieldOf("slots", List.of()).forGetter(GravestoneEntry::getSlots)
		).apply(instance, GravestoneEntry::new));

		private final UUID id;
		private final UUID ownerUuid;
		private final String ownerName;
		private final String dimension;
		private final double x;
		private final double y;
		private final double z;
		private final long createdTick;
		private final List<ItemStack> items;
		private final List<Integer> slots;

		public GravestoneEntry(
				UUID id,
				UUID ownerUuid,
				String ownerName,
				String dimension,
				double x,
				double y,
				double z,
				long createdTick,
				List<ItemStack> items,
				List<Integer> slots
		) {
			this.id = Objects.requireNonNull(id);
			this.ownerUuid = Objects.requireNonNull(ownerUuid);
			this.ownerName = ownerName == null ? "Player" : ownerName;
			this.dimension = dimension == null ? Level.OVERWORLD.identifier().toString() : dimension;
			this.x = x;
			this.y = y;
			this.z = z;
			this.createdTick = createdTick;
			List<ItemStack> safeItems = new ArrayList<>();
			List<Integer> safeSlots = new ArrayList<>();
			boolean hasMatchingSlots = slots != null && items != null && slots.size() == items.size();
			if (items != null) {
				for (int i = 0; i < items.size(); i++) {
					ItemStack stack = items.get(i);
					if (stack != null && !stack.isEmpty()) {
						safeItems.add(stack.copy());
						if (hasMatchingSlots) {
							safeSlots.add(slots.get(i));
						}
					}
				}
			}
			this.items = safeItems;
			this.slots = safeSlots;
		}

		public GravestoneEntry(
				UUID ownerUuid,
				String ownerName,
				String dimension,
				double x,
				double y,
				double z,
				long createdTick,
				List<ItemStack> items
		) {
			this(UUID.randomUUID(), ownerUuid, ownerName, dimension, x, y, z, createdTick, items, List.of());
		}

		public UUID getId() {
			return id;
		}

		public UUID getOwnerUuid() {
			return ownerUuid;
		}

		public String getOwnerName() {
			return ownerName;
		}

		public String getDimension() {
			return dimension;
		}

		public ResourceKey<Level> dimensionKey() {
			Identifier parsed = Identifier.tryParse(dimension);
			if (parsed == null) {
				return Level.OVERWORLD;
			}
			return ResourceKey.create(Registries.DIMENSION, parsed);
		}

		public double getX() {
			return x;
		}

		public double getY() {
			return y;
		}

		public double getZ() {
			return z;
		}

		public long getCreatedTick() {
			return createdTick;
		}

		public List<ItemStack> getItems() {
			return items;
		}

		public List<Integer> getSlots() {
			return slots;
		}
	}

	private final Map<UUID, Integer> wallets = new HashMap<>();
	private final Set<UUID> starterClaimed = new HashSet<>();
	private final Map<UUID, Role> playerRoles = new HashMap<>();
	private int guildXp = 0;
	private int guildLevel = 1;
	private final Map<String, WarpLocation> sharedWarps = new LinkedHashMap<>();
	private final Map<UUID, Map<String, WarpLocation>> personalWarps = new HashMap<>();
	private final List<BountyEntry> activeBounties = new ArrayList<>();
	private final List<GravestoneEntry> gravestones = new ArrayList<>();

	public static final Codec<GuildState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.INT)
					.optionalFieldOf("wallets", Map.of())
					.forGetter(s -> s.wallets),
			UUIDUtil.STRING_CODEC.listOf()
					.optionalFieldOf("starterClaimed", List.of())
					.forGetter(s -> new ArrayList<>(s.starterClaimed)),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Role.CODEC)
					.optionalFieldOf("playerRoles", Map.of())
					.forGetter(s -> s.playerRoles),
			Codec.INT.optionalFieldOf("guildXp", 0)
					.forGetter(s -> s.guildXp),
			Codec.INT.optionalFieldOf("guildLevel", 1)
					.forGetter(s -> s.guildLevel),
			Codec.unboundedMap(Codec.STRING, WarpLocation.CODEC)
					.optionalFieldOf("sharedWarps", Map.of())
					.forGetter(s -> s.sharedWarps),
			Codec.unboundedMap(UUIDUtil.STRING_CODEC, Codec.unboundedMap(Codec.STRING, WarpLocation.CODEC))
					.optionalFieldOf("personalWarps", Map.of())
					.forGetter(s -> s.personalWarps),
			BountyEntry.CODEC.listOf()
					.optionalFieldOf("activeBounties", List.of())
					.forGetter(s -> s.activeBounties),
			GravestoneEntry.CODEC.listOf()
					.optionalFieldOf("gravestones", List.of())
					.forGetter(s -> s.gravestones)
	).apply(instance, GuildState::new));

	public static final SavedDataType<GuildState> TYPE = new SavedDataType<>(
			TrioGuildMod.id("guild_state"),
			GuildState::new,
			CODEC,
			null
	);

	public GuildState() {
	}

	private GuildState(
			Map<UUID, Integer> wallets,
			List<UUID> starterClaimed,
			Map<UUID, Role> playerRoles,
			int guildXp,
			int guildLevel,
			Map<String, WarpLocation> sharedWarps,
			Map<UUID, Map<String, WarpLocation>> personalWarps,
			List<BountyEntry> activeBounties,
			List<GravestoneEntry> gravestones
	) {
		this.wallets.putAll(wallets);
		this.starterClaimed.addAll(starterClaimed);
		this.playerRoles.putAll(playerRoles);
		this.guildXp = Math.max(0, guildXp);
		this.guildLevel = Math.max(1, guildLevel);
		this.sharedWarps.putAll(sharedWarps);
		for (Map.Entry<UUID, Map<String, WarpLocation>> entry : personalWarps.entrySet()) {
			this.personalWarps.put(entry.getKey(), new LinkedHashMap<>(entry.getValue()));
		}
		this.activeBounties.addAll(activeBounties);
		this.gravestones.addAll(gravestones);
	}

	public static GuildState get(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(TYPE);
	}

	// === Wallets ===

	public int getCoins(UUID playerId) {
		return wallets.getOrDefault(playerId, 0);
	}

	public void setCoins(UUID playerId, int amount) {
		wallets.put(playerId, Math.max(0, amount));
		setDirty();
	}

	public int addCoins(UUID playerId, int delta) {
		int updated = Math.max(0, getCoins(playerId) + delta);
		wallets.put(playerId, updated);
		setDirty();
		return updated;
	}

	public boolean spendCoins(UUID playerId, int cost) {
		if (cost <= 0) {
			return true;
		}
		int current = getCoins(playerId);
		if (current < cost) {
			return false;
		}
		wallets.put(playerId, current - cost);
		setDirty();
		return true;
	}

	public Map<UUID, Integer> getWalletsView() {
		return Collections.unmodifiableMap(wallets);
	}

	// === Starter Gift ===

	public boolean hasClaimedStarter(UUID playerId) {
		return starterClaimed.contains(playerId);
	}

	public void markStarterClaimed(UUID playerId) {
		if (starterClaimed.add(playerId)) {
			setDirty();
		}
	}

	// === Roles ===

	@Nullable
	public Role getRole(UUID playerId) {
		return playerRoles.get(playerId);
	}

	public void setRole(UUID playerId, Role role) {
		playerRoles.put(playerId, Objects.requireNonNull(role));
		setDirty();
	}

	// === Guild XP & Levels ===

	public int getGuildXp() {
		return guildXp;
	}

	public int getGuildLevel() {
		return guildLevel;
	}

	public int getXpNeededForNextLevel() {
		return xpNeededForLevel(guildLevel);
	}

	public static int xpNeededForLevel(int level) {
		return 100 + Math.max(0, level - 1) * 75;
	}

	/**
	 * Adds Guild XP and processes any level-ups.
	 *
	 * @return number of levels gained from this XP addition
	 */
	public int addGuildXp(int amount) {
		if (amount <= 0) {
			return 0;
		}
		guildXp += amount;
		int levelsGained = 0;
		while (guildXp >= getXpNeededForNextLevel()) {
			guildXp -= getXpNeededForNextLevel();
			guildLevel++;
			levelsGained++;
		}
		setDirty();
		return levelsGained;
	}

	// === Warps ===

	public Map<String, WarpLocation> getSharedWarps() {
		return Collections.unmodifiableMap(sharedWarps);
	}

	@Nullable
	public WarpLocation getSharedWarp(String name) {
		return sharedWarps.get(normalizeWarpName(name));
	}

	public void setSharedWarp(String name, WarpLocation location) {
		sharedWarps.put(normalizeWarpName(name), Objects.requireNonNull(location));
		setDirty();
	}

	public boolean removeSharedWarp(String name) {
		boolean removed = sharedWarps.remove(normalizeWarpName(name)) != null;
		if (removed) {
			setDirty();
		}
		return removed;
	}

	public Map<String, WarpLocation> getPersonalWarps(UUID playerId) {
		Map<String, WarpLocation> map = personalWarps.get(playerId);
		return map == null ? Map.of() : Collections.unmodifiableMap(map);
	}

	@Nullable
	public WarpLocation getPersonalWarp(UUID playerId, String name) {
		Map<String, WarpLocation> map = personalWarps.get(playerId);
		return map == null ? null : map.get(normalizeWarpName(name));
	}

	public void setPersonalWarp(UUID playerId, String name, WarpLocation location) {
		personalWarps.computeIfAbsent(playerId, ignored -> new LinkedHashMap<>())
				.put(normalizeWarpName(name), Objects.requireNonNull(location));
		setDirty();
	}

	public boolean removePersonalWarp(UUID playerId, String name) {
		Map<String, WarpLocation> map = personalWarps.get(playerId);
		if (map == null) {
			return false;
		}
		boolean removed = map.remove(normalizeWarpName(name)) != null;
		if (removed) {
			setDirty();
		}
		return removed;
	}

	@Nullable
	public WarpLocation getPersonalHome(UUID playerId) {
		return getPersonalWarp(playerId, PERSONAL_HOME_KEY);
	}

	public void setPersonalHome(UUID playerId, WarpLocation location) {
		setPersonalWarp(playerId, PERSONAL_HOME_KEY, location);
	}

	private static String normalizeWarpName(String name) {
		return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
	}

	// === Bounties ===

	public List<BountyEntry> getActiveBounties() {
		return activeBounties;
	}

	public void setActiveBounties(List<BountyEntry> entries) {
		activeBounties.clear();
		if (entries != null) {
			activeBounties.addAll(entries);
		}
		setDirty();
	}

	// === Gravestones ===

	public List<GravestoneEntry> getGravestones() {
		return Collections.unmodifiableList(gravestones);
	}

	public List<GravestoneEntry> getGravestonesFor(UUID ownerUuid) {
		List<GravestoneEntry> result = new ArrayList<>();
		for (GravestoneEntry entry : gravestones) {
			if (entry.getOwnerUuid().equals(ownerUuid)) {
				result.add(entry);
			}
		}
		return result;
	}

	@Nullable
	public GravestoneEntry getGravestone(UUID gravestoneId) {
		for (GravestoneEntry entry : gravestones) {
			if (entry.getId().equals(gravestoneId)) {
				return entry;
			}
		}
		return null;
	}

	public void addGravestone(GravestoneEntry entry) {
		gravestones.add(Objects.requireNonNull(entry));
		setDirty();
	}

	public boolean removeGravestone(UUID gravestoneId) {
		boolean removed = gravestones.removeIf(g -> g.getId().equals(gravestoneId));
		if (removed) {
			setDirty();
		}
		return removed;
	}
}
