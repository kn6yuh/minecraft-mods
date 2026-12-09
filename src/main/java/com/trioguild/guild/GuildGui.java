package com.trioguild.guild;

import com.trioguild.TrioGuildMod;
import com.trioguild.core.CustomItems;
import com.trioguild.core.GuildState;
import com.trioguild.core.ModBridge;
import com.trioguild.core.ModConfig;
import com.trioguild.core.SafetyUtils;
import com.trioguild.core.SimpleChestGui;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Full server-side vanilla Chest GUI menu tree for TrioGuild (zero client mods required).
 * Built on {@link SimpleChestGui} with 7 screens: Main Hub, Co-op Bounties, Relic &amp; Prank Shop,
 * Guild Roles, Base Warps, Boss Altar, and Guild Progress.
 */
public final class GuildGui {
	public static final int MAX_SHARED_WARPS = 7;
	public static final int WARP_COOLDOWN_SECONDS = 10;
	private static final long WARP_COOLDOWN_TICKS = WARP_COOLDOWN_SECONDS * 20L;

	private static final Map<UUID, Long> LAST_WARP_TICK = new ConcurrentHashMap<>();

	private record ShopOffer(
			int slot,
			String customId,
			Item iconItem,
			String name,
			ChatFormatting color,
			int price,
			String categoryLabel,
			List<String> descriptionLines
	) {
	}

	private static final List<ShopOffer> SHOP_OFFERS = List.of(
			// Row 2 — Mythic Relics (Slots 10, 11, 12, 14, 15, 16)
			new ShopOffer(10, CustomItems.RELIC_GRAPPLE_HOOK, Items.FISHING_ROD, "Grapple Hook",
					ChatFormatting.AQUA, 120, "Mythic Relic (Permanent)", List.of(
					"Cast & reel in to zip toward blocks or mobs!",
					"4s cooldown • Grants 4s fall-damage immunity"
			)),
			new ShopOffer(11, CustomItems.RELIC_WIND_DASH, Items.FEATHER, "Wind Dash Feather",
					ChatFormatting.WHITE, 100, "Mythic Relic (Permanent)", List.of(
					"Right-click to surge forward on a gust of wind!",
					"5s cooldown • Grants 4s fall-damage immunity"
			)),
			new ShopOffer(12, CustomItems.RELIC_VEIN_BREAKER, Items.DIAMOND_PICKAXE, "Vein-Breaker Pickaxe",
					ChatFormatting.GOLD, 180, "Mythic Relic (Permanent)", List.of(
					"Mines whole matching ore veins (up to 16 extra blocks)!",
					"Strictly ores only — 100% safe around player builds"
			)),
			new ShopOffer(14, CustomItems.RELIC_LOOT_MAGNET, Items.AMETHYST_SHARD, "Loot Magnet Charm",
					ChatFormatting.LIGHT_PURPLE, 110, "Mythic Relic (Permanent)", List.of(
					"Right-click to toggle ON/OFF!",
					"Pulls nearby dropped items & XP within 10 blocks"
			)),
			new ShopOffer(15, CustomItems.RELIC_DECOY_TOTEM, Items.TOTEM_OF_UNDYING, "Decoy Totem",
					ChatFormatting.GREEN, 140, "Mythic Relic (Permanent)", List.of(
					"Spawns an 8s glowing decoy + 4s Invisibility & Speed II!",
					"25s cooldown • Distracts nearby hostile mobs"
			)),
			new ShopOffer(16, CustomItems.RELIC_GRAVITY_SLAM, Items.MACE, "Gravity Slam Mace",
					ChatFormatting.DARK_AQUA, 220, "Mythic Relic (Permanent)", List.of(
					"Unleashes a 6-block gravity shockwave on hostile mobs!",
					"12s cooldown • Midair bonus • 100% build-safe"
			)),

			// Row 4 — Prank Gadgets (Slots 28, 29, 30, 32, 33, 34)
			new ShopOffer(28, CustomItems.PRANK_FAKE_CREEPER, Items.GUNPOWDER, "Fake Creeper Hiss Trap",
					ChatFormatting.GREEN, 25, "Prank Gadget (Consumable • Safe)", List.of(
					"Plant an invisible hiss trap at your feet!",
					"Harmless confetti pop • 0 damage, 0 block break"
			)),
			new ShopOffer(29, CustomItems.PRANK_SWAP_ROD, Items.BLAZE_ROD, "Swap-o-Matic Rod",
					ChatFormatting.GOLD, 35, "Prank Gadget (Consumable • Safe)", List.of(
					"Safely swaps places with a friend up to 28 blocks away!",
					"Checks both spots for safety + 5s fall immunity"
			)),
			new ShopOffer(30, CustomItems.PRANK_CHICKEN_EGG, Items.EGG, "Chicken-Splosion Egg",
					ChatFormatting.YELLOW, 20, "Prank Gadget (Consumable • Safe)", List.of(
					"Unleashes 10 glowing temporary Party Chickens!",
					"Vanishes cleanly after 20s • Zero lag"
			)),
			new ShopOffer(32, CustomItems.PRANK_SLIPPERY_BOOTS, Items.BLUE_ICE, "Slippery Boots Curse",
					ChatFormatting.AQUA, 30, "Prank Gadget (Consumable • Safe)", List.of(
					"Butters a friend's boots for 10s of funny sliding!",
					"Cliff/lava-safe + grants 12s fall immunity"
			)),
			new ShopOffer(33, CustomItems.PRANK_FLOWER_TNT, Items.TNT, "Flower-Bomb TNT",
					ChatFormatting.LIGHT_PURPLE, 30, "Prank Gadget (Consumable • Safe)", List.of(
					"Hissing fake TNT that bursts into flowers!",
					"Drops 8 vanilla flowers • 0 block damage"
			)),
			new ShopOffer(34, CustomItems.PRANK_MYSTERY_BOX, Items.CHEST, "Mystery Prank Box",
					ChatFormatting.GOLD, 40, "Prank Gadget (Consumable • Safe)", List.of(
					"Gives 1 random Prank Gadget + 1 silly surprise!",
					"(+10 Coins, 8s Glow, 10s Jump Boost, or 4 Chickens)"
			)),

			// Row 5 — Boss Summon Keys (Slots 38, 40, 42)
			new ShopOffer(38, CustomItems.BOSS_KEY_GOLEM, Items.GOLD_BLOCK, "Gilded Golem Key",
					ChatFormatting.YELLOW, 80, "Tier 1 Boss Summon Key", List.of(
					"Summons The Gilded Golem on open ground!",
					"Rewards: 90 Coins, 80 Guild XP & golden loot"
			)),
			new ShopOffer(40, CustomItems.BOSS_KEY_PHANTOM, Items.PHANTOM_MEMBRANE, "Phantom Warlord Key",
					ChatFormatting.LIGHT_PURPLE, 150, "Tier 2 Boss Summon Key", List.of(
					"Summons The Phantom Warlord on open ground!",
					"Rewards: 160 Coins, 140 Guild XP & rare drops"
			)),
			new ShopOffer(42, CustomItems.BOSS_KEY_EMBER, Items.BLAZE_POWDER, "Ember Matriarch Key",
					ChatFormatting.RED, 240, "Tier 3 Boss Summon Key", List.of(
					"Summons The Ember Matriarch on open ground!",
					"Rewards: 260 Coins, 220 Guild XP & epic loot"
			))
	);

	private GuildGui() {
	}

	// =========================================================================
	// A. MAIN HUB GUI (27 slots)
	// =========================================================================

	public static void openHub(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		BountyManager.ensureActiveBounties(server);
		GuildState state = GuildState.get(server);
		UUID uuid = player.getUUID();

		int coins = state.getCoins(uuid);
		GuildState.Role role = state.getRole(uuid);
		int guildLevel = state.getGuildLevel();
		int guildXp = state.getGuildXp();
		int xpNeeded = state.getXpNeededForNextLevel();
		boolean frenzy = ModBridge.isBountyFrenzyActive();
		boolean bossActive = ModBridge.isAnyBossActive(server);
		int sharedWarpCount = state.getSharedWarps().size();
		int gravestoneCount = state.getGravestonesFor(uuid).size();

		SimpleChestGui gui = SimpleChestGui.create(
				3,
				Component.literal("✦ TrioGuild Hub").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
		);

		// Slot 4: Player & Guild Summary
		List<Component> summaryLore = new ArrayList<>();
		summaryLore.add(CustomItems.plainText("Guild Coins: " + coins, ChatFormatting.GOLD));
		summaryLore.add(CustomItems.plainText(
				"Active Role: " + (role != null ? role.badgeText() : "None (Pick one!)"),
				role != null ? role.color() : ChatFormatting.GRAY
		));
		summaryLore.add(CustomItems.plainText(
				"Guild Level: " + guildLevel + " (" + guildXp + "/" + xpNeeded + " XP)",
				ChatFormatting.AQUA
		));
		summaryLore.add(CustomItems.plainText(
				"Online Guildmates: " + server.getPlayerList().getPlayers().size(),
				ChatFormatting.GREEN
		));
		if (frenzy) {
			summaryLore.add(CustomItems.plainText(
					"⚡ 2x BOUNTY FRENZY LIVE (" + ModBridge.getBountyFrenzyRemainingSeconds() + "s)!",
					ChatFormatting.YELLOW, ChatFormatting.BOLD
			));
		}
		gui.setSlot(4, CustomItems.createGuiItem(
				Items.GOLD_INGOT,
				CustomItems.plainText("✦ " + player.getScoreboardName() + "'s Guild Card", ChatFormatting.GOLD, ChatFormatting.BOLD),
				summaryLore,
				true
		));

		// Slot 10: Co-op Bounties
		List<Component> bountyLore = new ArrayList<>();
		bountyLore.add(CustomItems.plainText("Work together to complete 3 shared bounties!", ChatFormatting.GRAY));
		bountyLore.add(CustomItems.plainText("Active Bounties: " + state.getActiveBounties().size(), ChatFormatting.YELLOW));
		if (frenzy) {
			bountyLore.add(CustomItems.plainText(
					"⚡ 2x BOUNTY FRENZY ACTIVE (" + ModBridge.getBountyFrenzyRemainingSeconds() + "s)!",
					ChatFormatting.GOLD, ChatFormatting.BOLD
			));
		}
		bountyLore.add(CustomItems.plainText("Click to open Co-op Bounties", ChatFormatting.GREEN));
		gui.setSlot(10, CustomItems.createGuiItem(
				Items.WRITABLE_BOOK,
				CustomItems.plainText("📜 Co-op Bounties", ChatFormatting.YELLOW, ChatFormatting.BOLD),
				bountyLore,
				frenzy
		), GuildGui::openBounties);

		// Slot 11: Relic & Prank Shop
		gui.setSlot(11, CustomItems.createGuiItem(
				Items.EMERALD,
				CustomItems.plainText("🛒 Relic & Prank Shop", ChatFormatting.GREEN, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Spend Guild Coins on fun gear!", ChatFormatting.GRAY),
						CustomItems.plainText("• 6 Mythic Relics  • 6 Safe Pranks", ChatFormatting.AQUA),
						CustomItems.plainText("• 3 Boss Summon Keys", ChatFormatting.RED),
						CustomItems.plainText("Your Balance: " + coins + " Coins", ChatFormatting.GOLD),
						CustomItems.plainText("Click to open Shop", ChatFormatting.GREEN)
				),
				false
		), GuildGui::openShop);

		// Slot 12: Guild Roles
		gui.setSlot(12, CustomItems.createGuiItem(
				Items.SHIELD,
				CustomItems.plainText("⚔ Guild Roles", ChatFormatting.AQUA, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Pick Vanguard, Architect, or Trickster!", ChatFormatting.GRAY),
						CustomItems.plainText(
								"Current: " + (role != null ? role.badgeText() : "Unassigned"),
								role != null ? role.color() : ChatFormatting.YELLOW
						),
						CustomItems.plainText("Free switching (60s cooldown)", ChatFormatting.GRAY),
						CustomItems.plainText("Click to choose your Role", ChatFormatting.GREEN)
				),
				false
		), GuildGui::openRoles);

		// Slot 14: Base Warps
		gui.setSlot(14, CustomItems.createGuiItem(
				Items.ENDER_PEARL,
				CustomItems.plainText("🌀 Base Warps", ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Teleport safely to guild bases or home!", ChatFormatting.GRAY),
						CustomItems.plainText("Shared Warps: " + sharedWarpCount + "/" + MAX_SHARED_WARPS, ChatFormatting.AQUA),
						CustomItems.plainText(
								"Personal Home: " + (state.getPersonalHome(uuid) != null ? "Set ✔" : "Not set"),
								state.getPersonalHome(uuid) != null ? ChatFormatting.GREEN : ChatFormatting.YELLOW
						),
						CustomItems.plainText("Click to open Base Warps", ChatFormatting.GREEN)
				),
				false
		), GuildGui::openWarps);

		// Slot 15: Boss Altar
		List<Component> bossLore = new ArrayList<>();
		bossLore.add(CustomItems.plainText("Inspect 3 scaled multi-phase bosses!", ChatFormatting.GRAY));
		bossLore.add(CustomItems.plainText("100% build-safe + Boss Gravestones!", ChatFormatting.AQUA));
		if (bossActive) {
			bossLore.add(CustomItems.plainText("⚠ A Custom Boss is currently active!", ChatFormatting.RED, ChatFormatting.BOLD));
		}
		if (gravestoneCount > 0) {
			bossLore.add(CustomItems.plainText("🪦 You have " + gravestoneCount + " saved gravestone(s)!", ChatFormatting.YELLOW));
		}
		bossLore.add(CustomItems.plainText("Click to open Boss Altar", ChatFormatting.GREEN));
		gui.setSlot(15, CustomItems.createGuiItem(
				Items.NETHER_STAR,
				CustomItems.plainText("💀 Boss Altar", ChatFormatting.RED, ChatFormatting.BOLD),
				bossLore,
				bossActive
		), GuildGui::openBossAltar);

		// Slot 16: Guild Progress
		gui.setSlot(16, CustomItems.createGuiItem(
				Items.EXPERIENCE_BOTTLE,
				CustomItems.plainText("⭐ Guild Progress", ChatFormatting.GOLD, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Guild Level " + guildLevel, ChatFormatting.YELLOW, ChatFormatting.BOLD),
						CustomItems.plainText(BountyManager.formatProgressBar(guildXp, xpNeeded) + " XP", ChatFormatting.AQUA),
						CustomItems.plainText("View milestones & live guild stats", ChatFormatting.GRAY),
						CustomItems.plainText("Click to open Guild Progress", ChatFormatting.GREEN)
				),
				false
		), GuildGui::openProgress);

		gui.fillEmptyWithFiller();
		gui.open(player);
	}

	// =========================================================================
	// B. CO-OP BOUNTIES GUI (27 slots)
	// =========================================================================

	public static void openBounties(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		BountyManager.ensureActiveBounties(server);
		GuildState state = GuildState.get(server);
		GuildState.Role role = state.getRole(player.getUUID());
		boolean frenzy = ModBridge.isBountyFrenzyActive();
		int frenzySec = ModBridge.getBountyFrenzyRemainingSeconds();
		int multiplier = frenzy ? 2 : 1;

		SimpleChestGui gui = SimpleChestGui.create(
				3,
				Component.literal("📜 Co-op Bounties").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD)
		);

		// Slot 4: Bounty Frenzy / Status Header
		if (frenzy) {
			gui.setSlot(4, CustomItems.createGuiItem(
					Items.BLAZE_POWDER,
					CustomItems.plainText("⚡ 2x BOUNTY FRENZY LIVE!", ChatFormatting.GOLD, ChatFormatting.BOLD),
					List.of(
							CustomItems.plainText("All bounties award DOUBLE Coins & Guild XP!", ChatFormatting.YELLOW),
							CustomItems.plainText("Time remaining: " + frenzySec + "s", ChatFormatting.AQUA)
					),
					true
			));
		} else {
			gui.setSlot(4, CustomItems.createGuiItem(
					Items.GOLD_INGOT,
					CustomItems.plainText("📜 Shared Trio Bounties", ChatFormatting.GOLD, ChatFormatting.BOLD),
					List.of(
							CustomItems.plainText("Every guildmate's progress counts together!", ChatFormatting.GRAY),
							CustomItems.plainText("All online players earn rewards on completion.", ChatFormatting.GREEN),
							CustomItems.plainText("Your Wallet: " + state.getCoins(player.getUUID()) + " Coins", ChatFormatting.YELLOW)
					),
					false
			));
		}

		// Slots 11, 13, 15: The 3 active shared bounties
		int[] slots = {11, 13, 15};
		List<GuildState.BountyEntry> bounties = state.getActiveBounties();
		for (int i = 0; i < slots.length && i < bounties.size(); i++) {
			GuildState.BountyEntry entry = bounties.get(i);
			int displayCoins = entry.getRewardCoins() * multiplier;
			int displayXp = entry.getRewardXp() * multiplier;
			boolean roleBonus = RoleManager.getBountyCoinMultiplier(role, entry.getType()) > 1.0;

			List<Component> lore = new ArrayList<>();
			lore.add(CustomItems.plainText("Category: " + formatBountyType(entry.getType()), ChatFormatting.DARK_AQUA));
			lore.add(CustomItems.plainText(entry.getDescription(), ChatFormatting.WHITE));
			lore.add(CustomItems.plainText(
					BountyManager.formatProgressBar(entry.getProgress(), entry.getTargetCount()),
					ChatFormatting.GREEN, ChatFormatting.BOLD
			));
			lore.add(CustomItems.plainText(
					"Reward: +" + displayCoins + " Coins & +" + displayXp + " Guild XP"
							+ (frenzy ? " (⚡ 2x FRENZY!)" : ""),
					ChatFormatting.GOLD
			));
			if (roleBonus && role != null) {
				lore.add(CustomItems.plainText(
						"✦ " + role.displayName() + " Bonus: +15% extra Coins!",
						role.color()
				));
			}

			gui.setSlot(slots[i], CustomItems.createGuiItem(
					iconForBountyType(entry.getType()),
					CustomItems.plainText(entry.getTitle(), ChatFormatting.YELLOW, ChatFormatting.BOLD),
					lore,
					frenzy
			));
		}

		// Slot 20: Reroll Bounties button (free once per 10 min OR 25 Coins)
		boolean freeReady = BountyManager.isFreeRerollAvailable(server);
		long freeCd = BountyManager.getFreeRerollCooldownSeconds(server);
		List<Component> rerollLore = new ArrayList<>();
		rerollLore.add(CustomItems.plainText("Replaces all 3 active bounties with fresh ones.", ChatFormatting.GRAY));
		if (freeReady) {
			rerollLore.add(CustomItems.plainText("Cost: FREE (10-min free reroll ready!)", ChatFormatting.GREEN, ChatFormatting.BOLD));
		} else {
			rerollLore.add(CustomItems.plainText("Cost: " + BountyManager.REROLL_COST_COINS + " Guild Coins", ChatFormatting.GOLD));
			rerollLore.add(CustomItems.plainText("Next free reroll in: " + formatMinutesSeconds(freeCd), ChatFormatting.DARK_GRAY));
		}
		rerollLore.add(CustomItems.plainText("Click to reroll all bounties", ChatFormatting.YELLOW));

		gui.setSlot(20, CustomItems.createGuiItem(
				Items.CLOCK,
				CustomItems.plainText("🔄 Reroll Bounties", ChatFormatting.AQUA, ChatFormatting.BOLD),
				rerollLore,
				freeReady
		), p -> {
			if (BountyManager.isFreeRerollAvailable(server)) {
				BountyManager.markFreeRerollUsed(server);
				BountyManager.rerollBounties(server);
				openBounties(p);
				return;
			}
			GuildState gs = GuildState.get(server);
			if (!gs.spendCoins(p.getUUID(), BountyManager.REROLL_COST_COINS)) {
				SafetyUtils.playSoundToPlayer(p, SoundEvents.VILLAGER_NO, 0.8f, 1.0f);
				SafetyUtils.sendActionBar(
						p,
						"Need " + BountyManager.REROLL_COST_COINS + " Guild Coins to reroll (you have " + gs.getCoins(p.getUUID()) + ")!",
						ChatFormatting.RED
				);
				return;
			}
			BountyManager.rerollBounties(server);
			openBounties(p);
		});

		gui.setBackButton(22, GuildGui::openHub);
		gui.fillEmptyWithFiller();
		gui.open(player);
	}

	// =========================================================================
	// C. RELIC & PRANK SHOP GUI (54 slots)
	// =========================================================================

	public static void openShop(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		GuildState state = GuildState.get(server);
		int coins = state.getCoins(player.getUUID());
		GuildState.Role role = state.getRole(player.getUUID());

		SimpleChestGui gui = SimpleChestGui.create(
				6,
				Component.literal("🛒 Relic & Prank Shop").withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD)
		);

		// Slot 4: Wallet Display
		List<Component> walletLore = new ArrayList<>();
		walletLore.add(CustomItems.plainText("Balance: " + coins + " Guild Coins", ChatFormatting.GOLD, ChatFormatting.BOLD));
		if (role == GuildState.Role.TRICKSTER) {
			walletLore.add(CustomItems.plainText("✦ Trickster Perk: 25% shorter Relic & Prank CDs!", ChatFormatting.AQUA));
		}
		walletLore.add(CustomItems.plainText("Row 2: Mythic Relics  •  Row 4: Safe Pranks", ChatFormatting.GRAY));
		walletLore.add(CustomItems.plainText("Row 5: Boss Summon Keys", ChatFormatting.RED));
		gui.setSlot(4, CustomItems.createGuiItem(
				Items.GOLD_INGOT,
				CustomItems.plainText("💰 Your Guild Wallet", ChatFormatting.GOLD, ChatFormatting.BOLD),
				walletLore,
				true
		));

		// Populate all 15 shop items (6 Relics, 6 Pranks, 3 Boss Keys)
		for (ShopOffer offer : SHOP_OFFERS) {
			boolean canAfford = coins >= offer.price();
			List<Component> lore = new ArrayList<>();
			lore.add(CustomItems.plainText(offer.categoryLabel(), ChatFormatting.DARK_AQUA));
			for (String line : offer.descriptionLines()) {
				lore.add(CustomItems.plainText(line, ChatFormatting.GRAY));
			}
			lore.add(CustomItems.plainText(
					"Price: " + offer.price() + " Guild Coins",
					canAfford ? ChatFormatting.GOLD : ChatFormatting.RED,
					ChatFormatting.BOLD
			));
			lore.add(CustomItems.plainText(
					canAfford ? "✔ Click to purchase!" : "✘ Need " + (offer.price() - coins) + " more Coins",
					canAfford ? ChatFormatting.GREEN : ChatFormatting.RED
			));

			gui.setSlot(offer.slot(), CustomItems.createGuiItem(
					offer.iconItem(),
					CustomItems.plainText(offer.name(), offer.color(), ChatFormatting.BOLD),
					lore,
					canAfford
			), p -> {
				if (purchaseShopItem(p, offer.customId(), offer.name(), offer.price())) {
					openShop(p);
				}
			});
		}

		gui.setBackButton(49, GuildGui::openHub);
		gui.fillEmptyWithFiller();
		gui.open(player);
	}

	/**
	 * Purchases an item by custom ID from {@link ModBridge#createItemById(String)}, deducting Guild Coins
	 * and delivering via {@link CustomItems#giveOrDrop(ServerPlayer, ItemStack)}.
	 */
	public static boolean purchaseShopItem(ServerPlayer player, String customId, String displayName, int price) {
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return false;
		}
		ItemStack item = ModBridge.createItemById(customId);
		if (item.isEmpty()) {
			SafetyUtils.playSoundToPlayer(player, SoundEvents.VILLAGER_NO, 0.8f, 1.0f);
			SafetyUtils.sendPrefixedChat(player, "That item is currently unavailable (module not loaded).", ChatFormatting.RED);
			return false;
		}

		GuildState state = GuildState.get(server);
		UUID uuid = player.getUUID();
		int balance = state.getCoins(uuid);
		if (balance < price) {
			SafetyUtils.playSoundToPlayer(player, SoundEvents.VILLAGER_NO, 0.8f, 1.0f);
			SafetyUtils.sendActionBar(
					player,
					"✘ Not enough Guild Coins! Need " + price + " (you have " + balance + ").",
					ChatFormatting.RED
			);
			return false;
		}

		state.spendCoins(uuid, price);
		CustomItems.giveOrDrop(player, item);
		int remaining = state.getCoins(uuid);

		SafetyUtils.playSoundToPlayer(player, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.9f, 1.25f);
		SafetyUtils.sendActionBar(
				player,
				"✔ Purchased " + displayName + "! (" + remaining + " Coins left)",
				ChatFormatting.GREEN
		);
		SafetyUtils.sendPrefixedChat(
				player,
				"Purchased " + displayName + " for " + price + " Guild Coins! Remaining balance: " + remaining + ".",
				ChatFormatting.GREEN
		);
		return true;
	}

	// =========================================================================
	// D. GUILD ROLES GUI (27 slots)
	// =========================================================================

	public static void openRoles(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		GuildState state = GuildState.get(server);
		GuildState.Role active = state.getRole(player.getUUID());
		long cooldown = RoleManager.getRemainingCooldownSeconds(player);

		SimpleChestGui gui = SimpleChestGui.create(
				3,
				Component.literal("⚔ Choose Your Role").withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD)
		);

		// Slot 4: Cooldown / Info
		gui.setSlot(4, CustomItems.createGuiItem(
				Items.CLOCK,
				CustomItems.plainText("Role Switch Status", ChatFormatting.YELLOW, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText(
								"Current Role: " + (active != null ? active.badgeText() : "None"),
								active != null ? active.color() : ChatFormatting.GRAY
						),
						CustomItems.plainText(
								cooldown > 0 ? "⏳ Cooldown: " + cooldown + "s remaining" : "✔ Ready to switch for FREE!",
								cooldown > 0 ? ChatFormatting.RED : ChatFormatting.GREEN
						)
				),
				false
		));

		// Slot 11: Vanguard
		gui.setSlot(11, buildRoleCard(
				Items.DIAMOND_SWORD,
				GuildState.Role.VANGUARD,
				active == GuildState.Role.VANGUARD,
				List.of(
						"• +2.0 Max Health (+1 extra Heart)",
						"• +10% melee damage vs hostile mobs & bosses",
						"• +15% bonus Coins from Combat & Boss bounties"
				)
		), p -> {
			if (RoleManager.trySwitchRole(p, GuildState.Role.VANGUARD)) {
				openRoles(p);
			}
		});

		// Slot 13: Architect
		gui.setSlot(13, buildRoleCard(
				Items.GOLDEN_PICKAXE,
				GuildState.Role.ARCHITECT,
				active == GuildState.Role.ARCHITECT,
				List.of(
						"• Passive Haste I for smooth mining & building",
						"• +1.0 Block interaction reach",
						"• +15% bonus Coins from Mining & Building bounties"
				)
		), p -> {
			if (RoleManager.trySwitchRole(p, GuildState.Role.ARCHITECT)) {
				openRoles(p);
			}
		});

		// Slot 15: Trickster
		gui.setSlot(15, buildRoleCard(
				Items.FEATHER,
				GuildState.Role.TRICKSTER,
				active == GuildState.Role.TRICKSTER,
				List.of(
						"• +10% Movement Speed boost",
						"• 25% shorter cooldowns on all Relics & Pranks",
						"• +15% bonus Coins from Exploring & Prank bounties"
				)
		), p -> {
			if (RoleManager.trySwitchRole(p, GuildState.Role.TRICKSTER)) {
				openRoles(p);
			}
		});

		gui.setBackButton(22, GuildGui::openHub);
		gui.fillEmptyWithFiller();
		gui.open(player);
	}

	private static ItemStack buildRoleCard(Item icon, GuildState.Role role, boolean isActive, List<String> perks) {
		List<Component> lore = new ArrayList<>();
		lore.add(CustomItems.plainText("Chat Badge: " + role.badgeText(), role.color()));
		for (String perk : perks) {
			lore.add(CustomItems.plainText(perk, ChatFormatting.GRAY));
		}
		if (isActive) {
			lore.add(CustomItems.plainText("✔ ACTIVE ROLE", ChatFormatting.GREEN, ChatFormatting.BOLD));
		} else {
			lore.add(CustomItems.plainText("Click to activate this Role (Free)", ChatFormatting.YELLOW));
		}
		return CustomItems.createGuiItem(
				icon,
				CustomItems.plainText(role.badgeText(), role.color(), ChatFormatting.BOLD),
				lore,
				isActive
		);
	}

	// =========================================================================
	// E. BASE WARPS GUI (27 slots)
	// =========================================================================

	public static void openWarps(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		GuildState state = GuildState.get(server);
		Map<String, GuildState.WarpLocation> sharedWarps = state.getSharedWarps();
		GuildState.WarpLocation personalHome = state.getPersonalHome(player.getUUID());

		SimpleChestGui gui = SimpleChestGui.create(
				3,
				Component.literal("🌀 Base Warps").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
		);

		// Slots 10..16: up to 7 shared guild warps
		int slot = 10;
		for (Map.Entry<String, GuildState.WarpLocation> entry : sharedWarps.entrySet()) {
			if (slot > 16) {
				break;
			}
			String warpName = entry.getKey();
			GuildState.WarpLocation loc = entry.getValue();
			Item icon = iconForDimension(loc.dimension());
			List<Component> lore = List.of(
					CustomItems.plainText("Dimension: " + formatDimensionName(loc.dimension()), ChatFormatting.AQUA),
					CustomItems.plainText(
							String.format("Coords: X: %d  Y: %d  Z: %d", (int) Math.floor(loc.x()), (int) Math.floor(loc.y()), (int) Math.floor(loc.z())),
							ChatFormatting.GRAY
					),
					CustomItems.plainText("Click to teleport safely!", ChatFormatting.GREEN)
			);
			gui.setSlot(slot, CustomItems.createGuiItem(
					icon,
					CustomItems.plainText("🌀 " + warpName, ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD),
					lore,
					false
			), p -> {
				p.closeContainer();
				teleportToWarp(p, warpName, loc);
			});
			slot++;
		}

		// Slot 20: Personal Home (Left-click teleport, Shift-click or Right-click set home)
		List<Component> homeLore = new ArrayList<>();
		if (personalHome != null) {
			homeLore.add(CustomItems.plainText("Dimension: " + formatDimensionName(personalHome.dimension()), ChatFormatting.AQUA));
			homeLore.add(CustomItems.plainText(
					String.format("Coords: X: %d  Y: %d  Z: %d",
							(int) Math.floor(personalHome.x()),
							(int) Math.floor(personalHome.y()),
							(int) Math.floor(personalHome.z())),
					ChatFormatting.GRAY
			));
			homeLore.add(CustomItems.plainText("Left-click: Teleport to Personal Home", ChatFormatting.GREEN));
		} else {
			homeLore.add(CustomItems.plainText("Not set yet!", ChatFormatting.YELLOW));
		}
		homeLore.add(CustomItems.plainText("Shift-click (or Right-click): Set Home here", ChatFormatting.GOLD));

		gui.setSlot(20, CustomItems.createGuiItem(
				Items.BED.red(),
				CustomItems.plainText("🏠 Personal Home", ChatFormatting.RED, ChatFormatting.BOLD),
				homeLore,
				personalHome != null
		), (p, clickedSlot, button, input, g) -> {
			if (input == ContainerInput.QUICK_MOVE || button == 1) {
				GuildState.WarpLocation newHome = GuildState.WarpLocation.fromPlayer(p);
				GuildState.get(server).setPersonalHome(p.getUUID(), newHome);
				SafetyUtils.playSoundToPlayer(p, SoundEvents.EXPERIENCE_ORB_PICKUP, 0.8f, 1.2f);
				SafetyUtils.sendPrefixedChat(p, "🏠 Personal Home saved at your current location!", ChatFormatting.GREEN);
				openWarps(p);
				return;
			}
			GuildState.WarpLocation currentHome = GuildState.get(server).getPersonalHome(p.getUUID());
			if (currentHome == null) {
				SafetyUtils.playSoundToPlayer(p, SoundEvents.VILLAGER_NO, 0.8f, 1.0f);
				SafetyUtils.sendActionBar(p, "Shift-click the bed or run /guild sethome first!", ChatFormatting.YELLOW);
				return;
			}
			p.closeContainer();
			teleportToWarp(p, "Personal Home", currentHome);
		});

		// Slot 24: Warp commands help sign
		gui.setSlot(24, CustomItems.createGuiItem(
				Items.OAK_SIGN,
				CustomItems.plainText("Warp Commands", ChatFormatting.YELLOW, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("/guild setwarp <name> — Save shared warp", ChatFormatting.AQUA),
						CustomItems.plainText("/guild delwarp <name> — Delete shared warp", ChatFormatting.GRAY),
						CustomItems.plainText("/guild warp <name> — Quick teleport", ChatFormatting.GRAY),
						CustomItems.plainText("/guild sethome  •  /guild home", ChatFormatting.GREEN),
						CustomItems.plainText("Max " + MAX_SHARED_WARPS + " shared warps • 10s cooldown", ChatFormatting.DARK_GRAY)
				),
				false
		));

		gui.setBackButton(22, GuildGui::openHub);
		gui.fillEmptyWithFiller();
		gui.open(player);
	}

	/**
	 * Safely teleports a player to a {@link GuildState.WarpLocation} with a 10-second cooldown
	 * and destination safety verification via {@link SafetyUtils#safeTeleport}.
	 */
	public static boolean teleportToWarp(ServerPlayer player, String label, GuildState.WarpLocation warp) {
		MinecraftServer server = player.level().getServer();
		if (server == null || warp == null) {
			return false;
		}
		UUID uuid = player.getUUID();
		long now = server.getTickCount();
		Long last = LAST_WARP_TICK.get(uuid);
		if (last != null && (now - last) < WARP_COOLDOWN_TICKS) {
			long rem = (WARP_COOLDOWN_TICKS - (now - last) + 19L) / 20L;
			SafetyUtils.playSoundToPlayer(player, SoundEvents.VILLAGER_NO, 0.8f, 1.0f);
			SafetyUtils.sendActionBar(player, "⏳ Warp cooldown: " + rem + "s remaining!", ChatFormatting.RED);
			return false;
		}

		ServerLevel targetLevel = server.getLevel(warp.dimensionKey());
		if (targetLevel == null) {
			SafetyUtils.sendPrefixedChat(player, "Warp dimension is not available!", ChatFormatting.RED);
			return false;
		}

		boolean ok = SafetyUtils.safeTeleport(
				player,
				targetLevel,
				warp.x(),
				warp.y(),
				warp.z(),
				warp.yaw(),
				warp.pitch(),
				60
		);
		if (!ok) {
			SafetyUtils.playSoundToPlayer(player, SoundEvents.VILLAGER_NO, 0.8f, 1.0f);
			SafetyUtils.sendPrefixedChat(
					player,
					"Warp '" + label + "' is currently blocked or unsafe! Clear the area or reset the warp.",
					ChatFormatting.RED
			);
			return false;
		}

		LAST_WARP_TICK.put(uuid, now);
		SafetyUtils.sendActionBar(player, "🌀 Warped to " + label + "!", ChatFormatting.LIGHT_PURPLE);
		return true;
	}

	// =========================================================================
	// F. BOSS ALTAR GUI (27 slots)
	// =========================================================================

	public static void openBossAltar(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		GuildState state = GuildState.get(server);
		ModConfig config = TrioGuildMod.getConfig();
		int playerCount = Math.max(1, Math.min(3, server.getPlayerList().getPlayers().size()));
		double scale = 1.0 + (playerCount - 1) * config.bossHpScalePerExtraPlayer;
		boolean anyBossActive = ModBridge.isAnyBossActive(server);

		SimpleChestGui gui = SimpleChestGui.create(
				3,
				Component.literal("💀 Boss Altar").withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
		);

		// Slot 4: Boss Scaling & Status Info
		gui.setSlot(4, CustomItems.createGuiItem(
				Items.NETHER_STAR,
				CustomItems.plainText("💀 TrioGuild Boss Arena Info", ChatFormatting.RED, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText(
								"Status: " + (anyBossActive ? "⚠ Boss Battle In Progress!" : "Ready to Summon"),
								anyBossActive ? ChatFormatting.RED : ChatFormatting.GREEN
						),
						CustomItems.plainText(
								String.format("Online Scaling (%dp): %.2fx Boss HP", playerCount, scale),
								ChatFormatting.AQUA
						),
						CustomItems.plainText("100% Build-Safe • Zero block griefing!", ChatFormatting.YELLOW),
						CustomItems.plainText("Right-click a Summon Key outdoors to fight!", ChatFormatting.GRAY)
				),
				anyBossActive
		));

		// Slot 11: Tier 1 — The Gilded Golem
		addBossCard(
				gui, player, 11,
				Items.GOLD_BLOCK,
				"Tier 1 — The Gilded Golem",
				ChatFormatting.YELLOW,
				CustomItems.BOSS_KEY_GOLEM,
				"Gilded Golem Key",
				80,
				Math.round(180 * scale),
				List.of(
						"2 Phases: Seismic Stomp & Gilded Overdrive",
						"Rewards: 90 Coins, 80 Guild XP, Gold, Diamonds & Prank"
				)
		);

		// Slot 13: Tier 2 — The Phantom Warlord
		addBossCard(
				gui, player, 13,
				Items.PHANTOM_MEMBRANE,
				"Tier 2 — The Phantom Warlord",
				ChatFormatting.LIGHT_PURPLE,
				CustomItems.BOSS_KEY_PHANTOM,
				"Phantom Warlord Key",
				150,
				Math.round(260 * scale),
				List.of(
						"3 Phases: Shadow Bolts, Spectral Phantoms & Teleports",
						"Rewards: 160 Coins, 140 Guild XP, Mystery Box & Book"
				)
		);

		// Slot 15: Tier 3 — The Ember Matriarch
		addBossCard(
				gui, player, 15,
				Items.BLAZE_POWDER,
				"Tier 3 — The Ember Matriarch",
				ChatFormatting.RED,
				CustomItems.BOSS_KEY_EMBER,
				"Ember Matriarch Key",
				240,
				Math.round(360 * scale),
				List.of(
						"3 Phases: Flame Rings, Ember Barrage & Supernova Finale",
						"Rewards: 260 Coins, 220 Guild XP, Relic, Totem & Scrap"
				)
		);

		// Slot 20: Boss Gravestone Info & Locator
		List<GuildState.GravestoneEntry> myStones = state.getGravestonesFor(player.getUUID());
		List<Component> stoneLore = new ArrayList<>();
		stoneLore.add(CustomItems.plainText("If you fall during a boss fight, 100% of", ChatFormatting.GRAY));
		stoneLore.add(CustomItems.plainText("your gear is safely saved in a glowing", ChatFormatting.GRAY));
		stoneLore.add(CustomItems.plainText("Boss Gravestone — right-click it to reclaim!", ChatFormatting.AQUA));
		if (myStones.isEmpty()) {
			stoneLore.add(CustomItems.plainText("Active Gravestones: None ✔", ChatFormatting.GREEN));
		} else {
			stoneLore.add(CustomItems.plainText("Active Gravestones (" + myStones.size() + "):", ChatFormatting.YELLOW, ChatFormatting.BOLD));
			for (int i = 0; i < Math.min(3, myStones.size()); i++) {
				GuildState.GravestoneEntry g = myStones.get(i);
				stoneLore.add(CustomItems.plainText(
						String.format("🪦 X:%d Y:%d Z:%d (%s) [%d items]",
								(int) Math.floor(g.getX()),
								(int) Math.floor(g.getY()),
								(int) Math.floor(g.getZ()),
								formatDimensionName(g.getDimension()),
								g.getItems().size()),
						ChatFormatting.GOLD
				));
			}
		}
		gui.setSlot(20, CustomItems.createGuiItem(
				Items.SOUL_LANTERN,
				CustomItems.plainText("🪦 Boss Gravestones", ChatFormatting.AQUA, ChatFormatting.BOLD),
				stoneLore,
				!myStones.isEmpty()
		));

		gui.setBackButton(22, GuildGui::openHub);
		gui.fillEmptyWithFiller();
		gui.open(player);
	}

	private static void addBossCard(
			SimpleChestGui gui,
			ServerPlayer player,
			int slot,
			Item icon,
			String title,
			ChatFormatting color,
			String keyCustomId,
			String keyDisplayName,
			int keyPrice,
			long scaledHp,
			List<String> extraLines
	) {
		boolean carriesKey = hasCustomItemInInventory(player, keyCustomId);
		List<Component> lore = new ArrayList<>();
		lore.add(CustomItems.plainText("Scaled HP (current trio): " + scaledHp + " HP", ChatFormatting.RED));
		for (String line : extraLines) {
			lore.add(CustomItems.plainText(line, ChatFormatting.GRAY));
		}
		if (carriesKey) {
			lore.add(CustomItems.plainText("✔ You carry a " + keyDisplayName + "!", ChatFormatting.GREEN, ChatFormatting.BOLD));
			lore.add(CustomItems.plainText("Right-click the key on open ground outdoors!", ChatFormatting.YELLOW));
		} else {
			lore.add(CustomItems.plainText("Key Cost: " + keyPrice + " Guild Coins", ChatFormatting.GOLD));
			lore.add(CustomItems.plainText("Click to quick-buy Summon Key", ChatFormatting.GREEN));
		}

		gui.setSlot(slot, CustomItems.createGuiItem(
				icon,
				CustomItems.plainText(title, color, ChatFormatting.BOLD),
				lore,
				carriesKey
		), p -> {
			if (hasCustomItemInInventory(p, keyCustomId)) {
				p.closeContainer();
				SafetyUtils.playSoundToPlayer(p, SoundEvents.AMETHYST_BLOCK_CHIME, 0.8f, 1.1f);
				SafetyUtils.sendPrefixedChat(
						p,
						"Hold your " + keyDisplayName + " and right-click on open ground outdoors to summon!",
						ChatFormatting.YELLOW
				);
			} else if (purchaseShopItem(p, keyCustomId, keyDisplayName, keyPrice)) {
				openBossAltar(p);
			}
		});
	}

	private static boolean hasCustomItemInInventory(ServerPlayer player, String customId) {
		Inventory inv = player.getInventory();
		int size = inv.getContainerSize();
		for (int i = 0; i < size; i++) {
			if (CustomItems.isCustomItem(inv.getItem(i), customId)) {
				return true;
			}
		}
		return false;
	}

	// =========================================================================
	// G. GUILD PROGRESS GUI (27 slots)
	// =========================================================================

	public static void openProgress(ServerPlayer player) {
		MinecraftServer server = player.level().getServer();
		if (server == null) {
			return;
		}
		GuildState state = GuildState.get(server);
		UUID uuid = player.getUUID();
		int level = state.getGuildLevel();
		int xp = state.getGuildXp();
		int xpNeeded = state.getXpNeededForNextLevel();
		GuildState.Role role = state.getRole(uuid);
		boolean frenzy = ModBridge.isBountyFrenzyActive();
		boolean bossActive = ModBridge.isAnyBossActive(server);

		SimpleChestGui gui = SimpleChestGui.create(
				3,
				Component.literal("⭐ Guild Progress").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
		);

		// Slot 11: Guild Milestones
		gui.setSlot(11, CustomItems.createGuiItem(
				Items.BOOK,
				CustomItems.plainText("🏆 Guild Milestones", ChatFormatting.YELLOW, ChatFormatting.BOLD),
				List.of(
						milestoneLine(level, 2, "🌟 Rising Trio (+25 Coins each)"),
						milestoneLine(level, 4, "⚡ Prank Masters (+35 Coins each)"),
						milestoneLine(level, 6, "🛡 Boss Slayers (+50 Coins each)"),
						CustomItems.plainText("Every level-up grants fireworks & Coins!", ChatFormatting.GRAY)
				),
				level >= 2
		));

		// Slot 13: Guild Level & Live Status
		List<Component> levelLore = new ArrayList<>();
		levelLore.add(CustomItems.plainText("Guild Level: " + level, ChatFormatting.GOLD, ChatFormatting.BOLD));
		levelLore.add(CustomItems.plainText(BountyManager.formatProgressBar(xp, xpNeeded) + " XP", ChatFormatting.AQUA));
		levelLore.add(CustomItems.plainText(
				"Next Level Bonus: +" + BountyManager.getLevelUpCoinBonus(level + 1) + " Coins each",
				ChatFormatting.GREEN
		));
		levelLore.add(CustomItems.plainText(
				"Active Boss: " + (bossActive ? "⚠ YES!" : "None"),
				bossActive ? ChatFormatting.RED : ChatFormatting.GRAY
		));
		levelLore.add(CustomItems.plainText(
				"Bounty Frenzy: " + (frenzy ? "⚡ 2x LIVE (" + ModBridge.getBountyFrenzyRemainingSeconds() + "s)" : "Inactive"),
				frenzy ? ChatFormatting.YELLOW : ChatFormatting.GRAY
		));
		gui.setSlot(13, CustomItems.createGuiItem(
				Items.NETHER_STAR,
				CustomItems.plainText("⭐ TrioGuild Level " + level, ChatFormatting.GOLD, ChatFormatting.BOLD),
				levelLore,
				true
		));

		// Slot 15: Personal Profile & Trio Stats
		List<Component> profileLore = new ArrayList<>();
		profileLore.add(CustomItems.plainText("Wallet: " + state.getCoins(uuid) + " Guild Coins", ChatFormatting.GOLD));
		profileLore.add(CustomItems.plainText(
				"Role: " + (role != null ? role.badgeText() : "Unassigned"),
				role != null ? role.color() : ChatFormatting.GRAY
		));
		if (role != null) {
			profileLore.add(CustomItems.plainText(RoleManager.getShortPerkSummary(role), ChatFormatting.AQUA));
		}
		profileLore.add(CustomItems.plainText(
				"Shared Warps: " + state.getSharedWarps().size() + "/" + MAX_SHARED_WARPS,
				ChatFormatting.LIGHT_PURPLE
		));
		profileLore.add(CustomItems.plainText(
				"Saved Gravestones: " + state.getGravestonesFor(uuid).size(),
				ChatFormatting.YELLOW
		));
		gui.setSlot(15, CustomItems.createGuiItem(
				Items.DIAMOND,
				CustomItems.plainText("💎 " + player.getScoreboardName() + "'s Stats", ChatFormatting.AQUA, ChatFormatting.BOLD),
				profileLore,
				false
		));

		gui.setBackButton(22, GuildGui::openHub);
		gui.fillEmptyWithFiller();
		gui.open(player);
	}

	private static Component milestoneLine(int currentLevel, int reqLevel, String label) {
		if (currentLevel >= reqLevel) {
			return CustomItems.plainText("✔ Lv." + reqLevel + " — " + label, ChatFormatting.GREEN);
		}
		return CustomItems.plainText("🔒 Lv." + reqLevel + " — " + label, ChatFormatting.GRAY);
	}

	// =========================================================================
	// Helpers
	// =========================================================================

	private static Item iconForBountyType(GuildState.BountyType type) {
		return switch (type) {
			case COMBAT -> Items.DIAMOND_SWORD;
			case MINING -> Items.DIAMOND_PICKAXE;
			case EXPLORING -> Items.COMPASS;
			case BUILDING -> Items.OAK_PLANKS;
			case BOSS -> Items.NETHER_STAR;
			case PRANK -> Items.TNT;
		};
	}

	private static String formatBountyType(GuildState.BountyType type) {
		return switch (type) {
			case COMBAT -> "Combat";
			case MINING -> "Mining";
			case EXPLORING -> "Exploring";
			case BUILDING -> "Building";
			case BOSS -> "Boss Hunt";
			case PRANK -> "Prank";
		};
	}

	private static Item iconForDimension(@Nullable String dimId) {
		if (dimId == null) {
			return Items.COMPASS;
		}
		return switch (dimId) {
			case "minecraft:overworld" -> Items.GRASS_BLOCK;
			case "minecraft:the_nether" -> Items.NETHERRACK;
			case "minecraft:the_end" -> Items.END_STONE;
			default -> Items.COMPASS;
		};
	}

	public static String formatDimensionName(@Nullable String dimId) {
		if (dimId == null) {
			return "Overworld";
		}
		return switch (dimId) {
			case "minecraft:overworld" -> "Overworld";
			case "minecraft:the_nether" -> "The Nether";
			case "minecraft:the_end" -> "The End";
			default -> dimId;
		};
	}

	private static String formatMinutesSeconds(long totalSeconds) {
		long mins = totalSeconds / 60;
		long secs = totalSeconds % 60;
		if (mins > 0) {
			return mins + "m " + secs + "s";
		}
		return secs + "s";
	}

	public static void clearState() {
		LAST_WARP_TICK.clear();
	}
}
