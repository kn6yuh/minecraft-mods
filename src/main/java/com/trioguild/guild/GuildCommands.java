package com.trioguild.guild;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.trioguild.TrioGuildMod;
import com.trioguild.core.CustomItems;
import com.trioguild.core.GuildState;
import com.trioguild.core.ModBridge;
import com.trioguild.core.ModConfig;
import com.trioguild.core.SafetyUtils;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Registers the full {@code /guild} Brigadier command tree for players and Essential Mod hosts/admins.
 */
public final class GuildCommands {
	private static final Pattern WARP_NAME_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,20}$");

	private static final SuggestionProvider<CommandSourceStack> SHARED_WARP_SUGGESTIONS = (context, builder) -> {
		MinecraftServer server = context.getSource().getServer();
		return SharedSuggestionProvider.suggest(GuildState.get(server).getSharedWarps().keySet(), builder);
	};

	private static final SuggestionProvider<CommandSourceStack> ROLE_SUGGESTIONS = (context, builder) ->
			SharedSuggestionProvider.suggest(List.of("vanguard", "architect", "trickster"), builder);

	private static final SuggestionProvider<CommandSourceStack> EVENT_SUGGESTIONS = (context, builder) ->
			SharedSuggestionProvider.suggest(List.of("loot_goblin", "starfall", "supply_drop", "bounty_frenzy", "random"), builder);

	private static final SuggestionProvider<CommandSourceStack> BOSS_SUGGESTIONS = (context, builder) ->
			SharedSuggestionProvider.suggest(List.of("golem", "phantom", "ember"), builder);

	private GuildCommands() {
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("guild")
				// /guild -> open Main Hub GUI
				.executes(ctx -> {
					ServerPlayer player = ctx.getSource().getPlayerOrException();
					GuildGui.openHub(player);
					return 1;
				})

				// /guild tome -> recover a fresh Guild Tome
				.then(Commands.literal("tome")
						.executes(ctx -> {
							ServerPlayer player = ctx.getSource().getPlayerOrException();
							CustomItems.giveOrDrop(player, CustomItems.createGuildTome());
							SafetyUtils.playSoundToPlayer(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
							SafetyUtils.sendPrefixedChat(player, "✦ Given a fresh Guild Tome! Right-click it to open the Hub.", ChatFormatting.GOLD);
							return 1;
						}))

				// /guild warp <name>
				.then(Commands.literal("warp")
						.then(Commands.argument("name", StringArgumentType.word())
								.suggests(SHARED_WARP_SUGGESTIONS)
								.executes(ctx -> {
									ServerPlayer player = ctx.getSource().getPlayerOrException();
									String name = StringArgumentType.getString(ctx, "name");
									GuildState state = GuildState.get(ctx.getSource().getServer());
									GuildState.WarpLocation warp = state.getSharedWarp(name);
									if (warp == null) {
										SafetyUtils.sendPrefixedChat(player, "No shared warp named '" + name + "' exists.", ChatFormatting.RED);
										return 0;
									}
									return GuildGui.teleportToWarp(player, name, warp) ? 1 : 0;
								})))

				// /guild setwarp <name>
				.then(Commands.literal("setwarp")
						.then(Commands.argument("name", StringArgumentType.word())
								.executes(ctx -> {
									ServerPlayer player = ctx.getSource().getPlayerOrException();
									String rawName = StringArgumentType.getString(ctx, "name").trim();
									if (!WARP_NAME_PATTERN.matcher(rawName).matches()) {
										SafetyUtils.sendPrefixedChat(
												player,
												"Warp name must be 1–20 letters, numbers, underscores, or hyphens.",
												ChatFormatting.RED
										);
										return 0;
									}
									GuildState state = GuildState.get(ctx.getSource().getServer());
									boolean exists = state.getSharedWarp(rawName) != null;
									if (!exists && state.getSharedWarps().size() >= GuildGui.MAX_SHARED_WARPS) {
										SafetyUtils.sendPrefixedChat(
												player,
												"Shared warp limit reached (" + GuildGui.MAX_SHARED_WARPS + "). Remove one with /guild delwarp <name> first!",
												ChatFormatting.RED
										);
										return 0;
									}
									String normalized = rawName.toLowerCase(Locale.ROOT);
									state.setSharedWarp(normalized, GuildState.WarpLocation.fromPlayer(player));
									SafetyUtils.playSoundToPlayer(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
									SafetyUtils.broadcastPrefixed(
											ctx.getSource().getServer(),
											"🌀 " + player.getScoreboardName() + " saved shared guild warp '" + normalized + "'!",
											ChatFormatting.LIGHT_PURPLE
									);
									return 1;
								})))

				// /guild delwarp <name>
				.then(Commands.literal("delwarp")
						.then(Commands.argument("name", StringArgumentType.word())
								.suggests(SHARED_WARP_SUGGESTIONS)
								.executes(ctx -> {
									ServerPlayer player = ctx.getSource().getPlayerOrException();
									String name = StringArgumentType.getString(ctx, "name");
									GuildState state = GuildState.get(ctx.getSource().getServer());
									if (!state.removeSharedWarp(name)) {
										SafetyUtils.sendPrefixedChat(player, "No shared warp named '" + name + "' found.", ChatFormatting.RED);
										return 0;
									}
									SafetyUtils.broadcastPrefixed(
											ctx.getSource().getServer(),
											"Shared guild warp '" + name.toLowerCase(Locale.ROOT) + "' was removed by " + player.getScoreboardName() + ".",
											ChatFormatting.YELLOW
									);
									return 1;
								})))

				// /guild home
				.then(Commands.literal("home")
						.executes(ctx -> {
							ServerPlayer player = ctx.getSource().getPlayerOrException();
							GuildState.WarpLocation home = GuildState.get(ctx.getSource().getServer()).getPersonalHome(player.getUUID());
							if (home == null) {
								SafetyUtils.sendPrefixedChat(player, "You haven't set a Personal Home yet! Use /guild sethome.", ChatFormatting.YELLOW);
								return 0;
							}
							return GuildGui.teleportToWarp(player, "Personal Home", home) ? 1 : 0;
						}))

				// /guild sethome
				.then(Commands.literal("sethome")
						.executes(ctx -> {
							ServerPlayer player = ctx.getSource().getPlayerOrException();
							GuildState.get(ctx.getSource().getServer()).setPersonalHome(
									player.getUUID(),
									GuildState.WarpLocation.fromPlayer(player)
							);
							SafetyUtils.playSoundToPlayer(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
							SafetyUtils.sendPrefixedChat(player, "🏠 Personal Home saved at your current location!", ChatFormatting.GREEN);
							return 1;
						}))

				// /guild role [vanguard|architect|trickster]
				.then(Commands.literal("role")
						.executes(ctx -> {
							ServerPlayer player = ctx.getSource().getPlayerOrException();
							GuildGui.openRoles(player);
							return 1;
						})
						.then(Commands.argument("roleName", StringArgumentType.word())
								.suggests(ROLE_SUGGESTIONS)
								.executes(ctx -> {
									ServerPlayer player = ctx.getSource().getPlayerOrException();
									String roleArg = StringArgumentType.getString(ctx, "roleName");
									GuildState.Role parsed = GuildState.Role.tryParse(roleArg);
									if (parsed == null) {
										SafetyUtils.sendPrefixedChat(
												player,
												"Unknown role '" + roleArg + "'. Choose: vanguard, architect, or trickster.",
												ChatFormatting.RED
										);
										return 0;
									}
									return RoleManager.trySwitchRole(player, parsed) ? 1 : 0;
								})))

				// /guild admin ... (Essential Mod host OR Gamemaster permission)
				.then(Commands.literal("admin")
						.requires(SafetyUtils::isHostOrAdmin)

						// /guild admin event <loot_goblin|starfall|supply_drop|bounty_frenzy|random>
						.then(Commands.literal("event")
								.then(Commands.argument("type", StringArgumentType.word())
										.suggests(EVENT_SUGGESTIONS)
										.executes(ctx -> {
											String eventType = StringArgumentType.getString(ctx, "type").toLowerCase(Locale.ROOT);
											String result = ModBridge.triggerWorldEvent(ctx.getSource().getServer(), eventType);
											ctx.getSource().sendSuccess(
													() -> SafetyUtils.prefix().copy().append(Component.literal(result).withStyle(ChatFormatting.AQUA)),
													false
											);
											return 1;
										})))

						// /guild admin coins <player> <add|set> <amount>
						.then(Commands.literal("coins")
								.then(Commands.argument("player", EntityArgument.player())
										.then(Commands.literal("add")
												.then(Commands.argument("amount", IntegerArgumentType.integer())
														.executes(ctx -> {
															ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
															int delta = IntegerArgumentType.getInteger(ctx, "amount");
															int updated = GuildState.get(ctx.getSource().getServer()).addCoins(target.getUUID(), delta);
															ctx.getSource().sendSuccess(
																	() -> SafetyUtils.prefix().copy().append(Component.literal(
																			"Updated " + target.getScoreboardName() + "'s Guild Coins (" + (delta >= 0 ? "+" : "") + delta + " -> " + updated + ")."
																	).withStyle(ChatFormatting.GOLD)),
																	false
															);
															SafetyUtils.sendPrefixedChat(
																	target,
																	"Your Guild Coins balance is now " + updated + "!",
																	ChatFormatting.GOLD
															);
															return 1;
														})))
										.then(Commands.literal("set")
												.then(Commands.argument("amount", IntegerArgumentType.integer(0))
														.executes(ctx -> {
															ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
															int amount = IntegerArgumentType.getInteger(ctx, "amount");
															GuildState.get(ctx.getSource().getServer()).setCoins(target.getUUID(), amount);
															ctx.getSource().sendSuccess(
																	() -> SafetyUtils.prefix().copy().append(Component.literal(
																			"Set " + target.getScoreboardName() + "'s Guild Coins to " + amount + "."
																	).withStyle(ChatFormatting.GOLD)),
																	false
															);
															SafetyUtils.sendPrefixedChat(
																	target,
																	"Your Guild Coins balance was set to " + amount + ".",
																	ChatFormatting.GOLD
															);
															return 1;
														})))))

						// /guild admin boss <golem|phantom|ember>  AND  /guild admin boss spawn <golem|phantom|ember>
						.then(Commands.literal("boss")
								.then(Commands.literal("spawn")
										.then(Commands.argument("bossType", StringArgumentType.word())
												.suggests(BOSS_SUGGESTIONS)
												.executes(ctx -> {
													CommandSourceStack source = ctx.getSource();
													String bossType = StringArgumentType.getString(ctx, "bossType").toLowerCase(Locale.ROOT);
													Vec3 pos = source.getPosition();
													String result = ModBridge.spawnBoss(source.getServer(), source.getLevel(), pos, bossType);
													source.sendSuccess(
															() -> SafetyUtils.prefix().copy().append(Component.literal(result).withStyle(ChatFormatting.RED)),
															false
													);
													return 1;
												})))
								.then(Commands.argument("bossType", StringArgumentType.word())
										.suggests(BOSS_SUGGESTIONS)
										.executes(ctx -> {
											ServerPlayer player = ctx.getSource().getPlayerOrException();
											String bossType = StringArgumentType.getString(ctx, "bossType").toLowerCase(Locale.ROOT);
											String keyId = resolveBossKeyId(bossType);
											if (keyId == null) {
												ctx.getSource().sendFailure(Component.literal("Unknown boss '" + bossType + "'. Use: golem, phantom, or ember."));
												return 0;
											}
											ItemStack key = ModBridge.createItemById(keyId);
											if (key.isEmpty()) {
												ctx.getSource().sendFailure(Component.literal("Bosses module is not loaded; cannot create key."));
												return 0;
											}
											CustomItems.giveOrDrop(player, key);
											SafetyUtils.playSoundToPlayer(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.9f, 1.2f);
											ctx.getSource().sendSuccess(
													() -> SafetyUtils.prefix().copy().append(Component.literal(
															"Given Boss Summon Key (" + bossType + ") to " + player.getScoreboardName() + "."
													).withStyle(ChatFormatting.GOLD)),
													false
											);
											return 1;
										})))

						// /guild admin reroll
						.then(Commands.literal("reroll")
								.executes(ctx -> {
									ModBridge.rerollBounties(ctx.getSource().getServer());
									ctx.getSource().sendSuccess(
											() -> SafetyUtils.prefix().copy().append(Component.literal("Rerolled all 3 Co-op Bounties for free!").withStyle(ChatFormatting.GREEN)),
											false
									);
									return 1;
								}))

						// /guild admin gravestone list | return <player>
						.then(Commands.literal("gravestone")
								.then(Commands.literal("list")
										.executes(ctx -> {
											List<String> lines = ModBridge.listGravestones(ctx.getSource().getServer());
											if (lines.isEmpty()) {
												ctx.getSource().sendSuccess(
														() -> SafetyUtils.prefix().copy().append(Component.literal("No active Boss Gravestones.").withStyle(ChatFormatting.GRAY)),
														false
												);
												return 1;
											}
											ctx.getSource().sendSuccess(
													() -> SafetyUtils.prefix().copy().append(Component.literal("Active Gravestones (" + lines.size() + "):").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)),
													false
											);
											for (String line : lines) {
												ctx.getSource().sendSuccess(
														() -> Component.literal(" • " + line).withStyle(ChatFormatting.YELLOW),
														false
												);
											}
											return 1;
										}))
								.then(Commands.literal("return")
										.then(Commands.argument("player", EntityArgument.player())
												.executes(ctx -> {
													ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
													int restored = ModBridge.returnGravestonesToPlayer(ctx.getSource().getServer(), target);
													if (restored <= 0) {
														ctx.getSource().sendSuccess(
																() -> SafetyUtils.prefix().copy().append(Component.literal(
																		target.getScoreboardName() + " has no active gravestones to return."
																).withStyle(ChatFormatting.YELLOW)),
																false
														);
														return 0;
													}
													ctx.getSource().sendSuccess(
															() -> SafetyUtils.prefix().copy().append(Component.literal(
																	"Returned " + restored + " gravestone(s) directly to " + target.getScoreboardName() + "!"
															).withStyle(ChatFormatting.GREEN)),
															false
													);
													return 1;
												}))))

						// /guild admin config <key> <value>
						.then(Commands.literal("config")
								.then(Commands.literal("eventIntervalMinutes")
										.then(Commands.argument("value", IntegerArgumentType.integer(0, 240))
												.executes(ctx -> {
													int val = IntegerArgumentType.getInteger(ctx, "value");
													ModConfig cfg = TrioGuildMod.getConfig();
													cfg.eventIntervalMinutes = val;
													cfg.save();
													ctx.getSource().sendSuccess(
															() -> SafetyUtils.prefix().copy().append(Component.literal(
																	"Saved config: eventIntervalMinutes = " + cfg.eventIntervalMinutes
															).withStyle(ChatFormatting.GREEN)),
															false
													);
													return 1;
												})))
								.then(Commands.literal("gravestoneOnBossDeath")
										.then(Commands.argument("value", BoolArgumentType.bool())
												.executes(ctx -> {
													boolean val = BoolArgumentType.getBool(ctx, "value");
													ModConfig cfg = TrioGuildMod.getConfig();
													cfg.gravestoneOnBossDeath = val;
													cfg.save();
													ctx.getSource().sendSuccess(
															() -> SafetyUtils.prefix().copy().append(Component.literal(
																	"Saved config: gravestoneOnBossDeath = " + cfg.gravestoneOnBossDeath
															).withStyle(ChatFormatting.GREEN)),
															false
													);
													return 1;
												})))
								.then(Commands.literal("gravestoneOnAllDeaths")
										.then(Commands.argument("value", BoolArgumentType.bool())
												.executes(ctx -> {
													boolean val = BoolArgumentType.getBool(ctx, "value");
													ModConfig cfg = TrioGuildMod.getConfig();
													cfg.gravestoneOnAllDeaths = val;
													cfg.save();
													ctx.getSource().sendSuccess(
															() -> SafetyUtils.prefix().copy().append(Component.literal(
																	"Saved config: gravestoneOnAllDeaths = " + cfg.gravestoneOnAllDeaths
															).withStyle(ChatFormatting.GREEN)),
															false
													);
													return 1;
												})))
								.then(Commands.literal("bossHpScalePerExtraPlayer")
										.then(Commands.argument("value", DoubleArgumentType.doubleArg(0.0, 5.0))
												.executes(ctx -> {
													double val = DoubleArgumentType.getDouble(ctx, "value");
													ModConfig cfg = TrioGuildMod.getConfig();
													cfg.bossHpScalePerExtraPlayer = val;
													cfg.save();
													ctx.getSource().sendSuccess(
															() -> SafetyUtils.prefix().copy().append(Component.literal(
																	"Saved config: bossHpScalePerExtraPlayer = " + cfg.bossHpScalePerExtraPlayer
															).withStyle(ChatFormatting.GREEN)),
															false
													);
													return 1;
												})))
								.then(Commands.literal("prankCooldownMultiplier")
										.then(Commands.argument("value", DoubleArgumentType.doubleArg(0.1, 10.0))
												.executes(ctx -> {
													double val = DoubleArgumentType.getDouble(ctx, "value");
													ModConfig cfg = TrioGuildMod.getConfig();
													cfg.prankCooldownMultiplier = val;
													cfg.save();
													ctx.getSource().sendSuccess(
															() -> SafetyUtils.prefix().copy().append(Component.literal(
																	"Saved config: prankCooldownMultiplier = " + cfg.prankCooldownMultiplier
															).withStyle(ChatFormatting.GREEN)),
															false
													);
													return 1;
												}))))
				)
		);
	}

	private static String resolveBossKeyId(String bossType) {
		return switch (bossType) {
			case "golem", "gilded_golem" -> CustomItems.BOSS_KEY_GOLEM;
			case "phantom", "phantom_warlord" -> CustomItems.BOSS_KEY_PHANTOM;
			case "ember", "ember_matriarch" -> CustomItems.BOSS_KEY_EMBER;
			default -> null;
		};
	}
}
