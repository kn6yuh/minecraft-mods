package com.trioguild.guild;

import com.mojang.brigadier.CommandDispatcher;
import com.trioguild.TrioGuildMod;
import com.trioguild.core.CustomItems;
import com.trioguild.core.GuildState;
import com.trioguild.core.ModBridge;
import com.trioguild.core.ModConfig;
import com.trioguild.core.SafetyUtils;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;

/**
 * Main feature module for {@code com.trioguild.guild}: wires the Guild Tome, Chest GUI Hub,
 * first-join starter kit, Co-op Bounties, Guild Roles, Base Warps, Guild XP/Levels, and {@code /guild} commands.
 */
public class GuildModule implements TrioGuildMod.FeatureModule {

	@Override
	public void onInitialize() {
		// Wire ModBridge handlers
		ModBridge.setOpenGuildHubHandler(GuildGui::openHub);
		ModBridge.setBountyProgressHandler(BountyManager::recordProgress);
		ModBridge.setBountyRerollHandler(BountyManager::rerollBounties);

		// Right-clicking the Guild Tome opens the TrioGuild Hub GUI
		UseItemCallback.EVENT.register((player, world, hand) -> {
			if (world.isClientSide() || !(player instanceof ServerPlayer serverPlayer)) {
				return InteractionResult.PASS;
			}
			ItemStack held = serverPlayer.getItemInHand(hand);
			if (CustomItems.isCustomItem(held, CustomItems.GUILD_TOME)) {
				GuildGui.openHub(serverPlayer);
				return InteractionResult.SUCCESS_SERVER;
			}
			return InteractionResult.PASS;
		});

		RoleManager.registerHooks();
		BountyManager.registerHooks();
	}

	@Override
	public void onRegisterCommands(
			CommandDispatcher<CommandSourceStack> dispatcher,
			CommandBuildContext registryAccess,
			Commands.CommandSelection environment
	) {
		GuildCommands.register(dispatcher);
	}

	@Override
	public void onServerStarted(MinecraftServer server) {
		RoleManager.ensureRoleTeams(server);
		BountyManager.ensureActiveBounties(server);
	}

	@Override
	public void onServerStopping(MinecraftServer server) {
		RoleManager.clearState();
		BountyManager.clearState();
		GuildGui.clearState();
	}

	@Override
	public void onServerTick(MinecraftServer server) {
		RoleManager.onServerTick(server);
		BountyManager.onServerTick(server);
	}

	@Override
	public void onPlayerJoin(ServerPlayer player, MinecraftServer server) {
		// Re-apply role perks & team badge on join
		RoleManager.applyRole(player, server);

		// First-join starter kit
		GuildState state = GuildState.get(server);
		if (!state.hasClaimedStarter(player.getUUID())) {
			ModConfig config = TrioGuildMod.getConfig();
			state.markStarterClaimed(player.getUUID());
			state.addCoins(player.getUUID(), config.starterCoins);
			CustomItems.giveOrDrop(player, CustomItems.createGuildTome());

			boolean gaveStarterPrank = false;
			if (config.freeStarterPrank) {
				ItemStack starterPrank = ModBridge.createItemById(CustomItems.PRANK_MYSTERY_BOX);
				if (!starterPrank.isEmpty()) {
					CustomItems.giveOrDrop(player, starterPrank);
					gaveStarterPrank = true;
				}
			}

			SafetyUtils.playSoundToPlayer(player, SoundEvents.PLAYER_LEVELUP, 0.9f, 1.1f);
			SafetyUtils.sendChat(
					player,
					Component.literal("✦ Welcome to TrioGuild, " + player.getScoreboardName() + "! ✦")
							.withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
			);
			SafetyUtils.sendChat(
					player,
					Component.literal("  Starter Gift: ")
							.withStyle(ChatFormatting.YELLOW)
							.append(Component.literal("Guild Tome").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
							.append(Component.literal(" + " + config.starterCoins + " Guild Coins").withStyle(ChatFormatting.GREEN))
							.append(Component.literal(gaveStarterPrank ? " + 1 Mystery Prank Box!" : "!").withStyle(ChatFormatting.LIGHT_PURPLE))
			);
			SafetyUtils.sendChat(
					player,
					Component.literal("  Right-click your Guild Tome (or run /guild) to view Co-op Bounties, Shop, Roles, Warps & Bosses!")
							.withStyle(ChatFormatting.AQUA)
			);
		}
	}
}
