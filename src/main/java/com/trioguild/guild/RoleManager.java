package com.trioguild.guild;

import com.trioguild.TrioGuildMod;
import com.trioguild.core.GuildState;
import com.trioguild.core.SafetyUtils;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.TeamColor;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages Guild Roles ({@link GuildState.Role#VANGUARD}, {@link GuildState.Role#ARCHITECT},
 * {@link GuildState.Role#TRICKSTER}): 60-second switch cooldown, scoreboard team badge prefixes,
 * and balanced passive perks using clean transient attribute modifiers.
 */
public final class RoleManager {
	public static final int ROLE_SWITCH_COOLDOWN_SECONDS = 60;
	private static final long ROLE_SWITCH_COOLDOWN_TICKS = ROLE_SWITCH_COOLDOWN_SECONDS * 20L;

	private static final Identifier VANGUARD_HEALTH_MOD_ID = TrioGuildMod.id("role_health");
	private static final Identifier ARCHITECT_REACH_MOD_ID = TrioGuildMod.id("role_reach");
	private static final Identifier TRICKSTER_SPEED_MOD_ID = TrioGuildMod.id("role_speed");

	private static final String TEAM_VANGUARD = "trioguild_vanguard";
	private static final String TEAM_ARCHITECT = "trioguild_architect";
	private static final String TEAM_TRICKSTER = "trioguild_trickster";

	private static final Map<UUID, Long> LAST_SWITCH_TICK = new ConcurrentHashMap<>();
	private static final ThreadLocal<Boolean> APPLYING_VANGUARD_BONUS = ThreadLocal.withInitial(() -> false);

	private static boolean hooksRegistered = false;

	private RoleManager() {
	}

	/**
	 * Registers respawn and combat damage hooks for role passives.
	 */
	public static void registerHooks() {
		if (hooksRegistered) {
			return;
		}
		hooksRegistered = true;

		ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
			MinecraftServer server = newPlayer.level().getServer();
			if (server != null) {
				applyRole(newPlayer, server);
			}
		});

		// Vanguard passive: +10% melee damage vs hostile mobs & custom bosses (never PvP).
		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
			if (APPLYING_VANGUARD_BONUS.get() || blocked || damageTaken <= 0.0f) {
				return;
			}
			if (entity instanceof Player || !entity.isAlive()) {
				return;
			}
			if (!(entity instanceof Enemy) && !isCustomBossEntity(entity)) {
				return;
			}
			if (!(source.getEntity() instanceof ServerPlayer attacker)) {
				return;
			}
			// Only apply to direct melee attacks (direct entity == attacker)
			if (source.getDirectEntity() != attacker) {
				return;
			}
			ServerLevel level = attacker.level();
			MinecraftServer server = level.getServer();
			if (server == null) {
				return;
			}
			GuildState.Role role = GuildState.get(server).getRole(attacker.getUUID());
			if (role != GuildState.Role.VANGUARD) {
				return;
			}

			float bonus = Math.max(0.5f, damageTaken * 0.10f);
			if (entity.getHealth() > bonus + 0.5f) {
				entity.setHealth(entity.getHealth() - bonus);
			} else {
				APPLYING_VANGUARD_BONUS.set(true);
				try {
					entity.invulnerableTime = 0;
					entity.hurtServer(level, level.damageSources().playerAttack(attacker), bonus);
				} finally {
					APPLYING_VANGUARD_BONUS.set(false);
				}
			}
		});
	}

	private static boolean isCustomBossEntity(net.minecraft.world.entity.LivingEntity entity) {
		for (String tag : entity.entityTags()) {
			if (tag.startsWith("trioguild_boss")) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Ensures the three vanilla scoreboard teams exist with colored role prefixes.
	 */
	public static void ensureRoleTeams(MinecraftServer server) {
		if (server == null) {
			return;
		}
		ServerScoreboard scoreboard = server.getScoreboard();
		configureTeam(scoreboard, TEAM_VANGUARD, GuildState.Role.VANGUARD, TeamColor.RED);
		configureTeam(scoreboard, TEAM_ARCHITECT, GuildState.Role.ARCHITECT, TeamColor.GOLD);
		configureTeam(scoreboard, TEAM_TRICKSTER, GuildState.Role.TRICKSTER, TeamColor.AQUA);
	}

	private static void configureTeam(
			ServerScoreboard scoreboard,
			String teamName,
			GuildState.Role role,
			TeamColor color
	) {
		PlayerTeam team = scoreboard.getPlayerTeam(teamName);
		if (team == null) {
			team = scoreboard.addPlayerTeam(teamName);
		}
		team.setDisplayName(Component.literal(role.displayName()).withStyle(role.color()));
		team.setPlayerPrefix(Component.literal(role.badgeText() + " ").withStyle(role.color(), ChatFormatting.BOLD));
		team.setColor(Optional.of(color));
		team.setAllowFriendlyFire(true);
	}

	/**
	 * Attempts to switch a player's Guild Role, enforcing the 60-second switch cooldown.
	 *
	 * @return {@code true} if the role was changed
	 */
	public static boolean trySwitchRole(ServerPlayer player, GuildState.Role newRole) {
		MinecraftServer server = player.level().getServer();
		if (server == null || newRole == null) {
			return false;
		}

		GuildState state = GuildState.get(server);
		UUID uuid = player.getUUID();
		GuildState.Role current = state.getRole(uuid);
		if (current == newRole) {
			SafetyUtils.sendActionBar(
					player,
					"You are already a " + newRole.displayName() + "!",
					ChatFormatting.YELLOW
			);
			return false;
		}

		long now = server.getTickCount();
		if (current != null) {
			long remaining = getRemainingCooldownSeconds(player);
			if (remaining > 0) {
				SafetyUtils.playSoundToPlayer(player, SoundEvents.VILLAGER_NO, 0.8f, 1.0f);
				SafetyUtils.sendActionBar(
						player,
						"⏳ Role switch cooldown: " + remaining + "s remaining!",
						ChatFormatting.RED
				);
				SafetyUtils.sendPrefixedChat(
						player,
						"You can switch roles again in " + remaining + " seconds.",
						ChatFormatting.RED
				);
				return false;
			}
		}

		state.setRole(uuid, newRole);
		LAST_SWITCH_TICK.put(uuid, now);
		applyRole(player, server);

		SafetyUtils.playSoundToPlayer(player, SoundEvents.BEACON_ACTIVATE, 0.8f, 1.2f);
		SafetyUtils.spawnParticles(
				player.level(),
				ParticleTypes.HAPPY_VILLAGER,
				new Vec3(player.getX(), player.getY() + 1.0, player.getZ()),
				16,
				0.4,
				0.6,
				0.4,
				0.05
		);
		SafetyUtils.sendChat(
				player,
				SafetyUtils.prefix().copy()
						.append(Component.literal("Role activated: ").withStyle(ChatFormatting.GREEN))
						.append(Component.literal(newRole.badgeText()).withStyle(newRole.color(), ChatFormatting.BOLD))
						.append(Component.literal(" — " + getShortPerkSummary(newRole)).withStyle(ChatFormatting.GRAY))
		);
		SafetyUtils.sendActionBar(
				player,
				"✔ Role switched to " + newRole.badgeText(),
				newRole.color()
		);
		return true;
	}

	/**
	 * Applies or refreshes a player's current role attribute modifiers, team badge, and immediate passive effects.
	 */
	public static void applyRole(ServerPlayer player, MinecraftServer server) {
		if (player == null || server == null) {
			return;
		}
		ensureRoleTeams(server);
		GuildState.Role role = GuildState.get(server).getRole(player.getUUID());

		// Always strip old TrioGuild role modifiers first so nothing ever stacks.
		removeModifier(player, Attributes.MAX_HEALTH, VANGUARD_HEALTH_MOD_ID);
		removeModifier(player, Attributes.BLOCK_INTERACTION_RANGE, ARCHITECT_REACH_MOD_ID);
		removeModifier(player, Attributes.MOVEMENT_SPEED, TRICKSTER_SPEED_MOD_ID);

		if (role == GuildState.Role.VANGUARD) {
			addTransientModifier(
					player,
					Attributes.MAX_HEALTH,
					new AttributeModifier(VANGUARD_HEALTH_MOD_ID, 2.0, AttributeModifier.Operation.ADD_VALUE)
			);
		} else if (role == GuildState.Role.ARCHITECT) {
			addTransientModifier(
					player,
					Attributes.BLOCK_INTERACTION_RANGE,
					new AttributeModifier(ARCHITECT_REACH_MOD_ID, 1.0, AttributeModifier.Operation.ADD_VALUE)
			);
			applyArchitectHaste(player);
		} else if (role == GuildState.Role.TRICKSTER) {
			addTransientModifier(
					player,
					Attributes.MOVEMENT_SPEED,
					new AttributeModifier(TRICKSTER_SPEED_MOD_ID, 0.10, AttributeModifier.Operation.ADD_MULTIPLIED_BASE)
			);
		}

		// Clamp health if player switched off Vanguard while above new max HP.
		if (player.getHealth() > player.getMaxHealth()) {
			player.setHealth(player.getMaxHealth());
		}

		syncScoreboardTeam(player, server, role);
	}

	private static void syncScoreboardTeam(
			ServerPlayer player,
			MinecraftServer server,
			@Nullable GuildState.Role role
	) {
		ServerScoreboard scoreboard = server.getScoreboard();
		String entryName = player.getScoreboardName();
		PlayerTeam currentTeam = scoreboard.getPlayersTeam(entryName);

		if (role == null) {
			if (currentTeam != null && isRoleTeam(currentTeam.getName())) {
				scoreboard.removePlayerFromTeam(entryName, currentTeam);
			}
			return;
		}

		String targetTeamName = teamNameFor(role);
		if (currentTeam != null && currentTeam.getName().equals(targetTeamName)) {
			return;
		}
		PlayerTeam targetTeam = scoreboard.getPlayerTeam(targetTeamName);
		if (targetTeam != null) {
			scoreboard.addPlayerToTeam(entryName, targetTeam);
		}
	}

	private static boolean isRoleTeam(String teamName) {
		return TEAM_VANGUARD.equals(teamName)
				|| TEAM_ARCHITECT.equals(teamName)
				|| TEAM_TRICKSTER.equals(teamName);
	}

	private static String teamNameFor(GuildState.Role role) {
		return switch (role) {
			case VANGUARD -> TEAM_VANGUARD;
			case ARCHITECT -> TEAM_ARCHITECT;
			case TRICKSTER -> TEAM_TRICKSTER;
		};
	}

	private static void addTransientModifier(
			ServerPlayer player,
			net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
			AttributeModifier modifier
	) {
		AttributeInstance instance = player.getAttribute(attribute);
		if (instance != null) {
			instance.addOrUpdateTransientModifier(modifier);
		}
	}

	private static void removeModifier(
			ServerPlayer player,
			net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
			Identifier id
	) {
		AttributeInstance instance = player.getAttribute(attribute);
		if (instance != null && instance.hasModifier(id)) {
			instance.removeModifier(id);
		}
	}

	/**
	 * Periodic tick hook refreshing passive role effects (Architect Haste I every 4 seconds).
	 */
	public static void onServerTick(MinecraftServer server) {
		if (server.getTickCount() % 80 != 0) {
			return;
		}
		GuildState state = GuildState.get(server);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			GuildState.Role role = state.getRole(player.getUUID());
			if (role == GuildState.Role.ARCHITECT) {
				applyArchitectHaste(player);
			}
		}
	}

	private static void applyArchitectHaste(ServerPlayer player) {
		player.addEffect(new MobEffectInstance(MobEffects.HASTE, 120, 0, true, false, true));
	}

	public static long getRemainingCooldownSeconds(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return 0L;
		}
		Long lastSwitch = LAST_SWITCH_TICK.get(player.getUUID());
		if (lastSwitch == null) {
			return 0L;
		}
		long elapsed = server.getTickCount() - lastSwitch;
		if (elapsed >= ROLE_SWITCH_COOLDOWN_TICKS) {
			return 0L;
		}
		return (ROLE_SWITCH_COOLDOWN_TICKS - elapsed + 19L) / 20L;
	}

	/**
	 * Cooldown multiplier for Relics & Prank Gadgets (0.75 for Trickster, 1.0 otherwise).
	 */
	public static double getCooldownMultiplier(ServerPlayer player) {
		if (player == null) {
			return 1.0;
		}
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return 1.0;
		}
		return GuildState.get(server).getRole(player.getUUID()) == GuildState.Role.TRICKSTER ? 0.75 : 1.0;
	}

	/**
	 * Returns the role-based bonus Guild Coin multiplier for a given bounty category.
	 */
	public static double getBountyCoinMultiplier(@Nullable GuildState.Role role, GuildState.BountyType type) {
		if (role == null || type == null) {
			return 1.0;
		}
		return switch (role) {
			case VANGUARD -> (type == GuildState.BountyType.COMBAT || type == GuildState.BountyType.BOSS) ? 1.15 : 1.0;
			case ARCHITECT -> (type == GuildState.BountyType.MINING || type == GuildState.BountyType.BUILDING) ? 1.15 : 1.0;
			case TRICKSTER -> (type == GuildState.BountyType.EXPLORING || type == GuildState.BountyType.PRANK) ? 1.15 : 1.0;
		};
	}

	public static String getShortPerkSummary(GuildState.Role role) {
		return switch (role) {
			case VANGUARD -> "+1 Heart, +10% melee dmg vs mobs, +15% Combat/Boss Coins";
			case ARCHITECT -> "Haste I, +1 Block Reach, +15% Mining/Building Coins";
			case TRICKSTER -> "+10% Speed, 25% faster Relic/Prank CDs, +15% Explore/Prank Coins";
		};
	}

	public static void clearState() {
		LAST_SWITCH_TICK.clear();
	}
}
