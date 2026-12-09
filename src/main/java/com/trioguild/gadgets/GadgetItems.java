package com.trioguild.gadgets;

import com.trioguild.core.CustomItems;
import com.trioguild.core.ModBridge;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;
import java.util.Set;

/**
 * Factory methods and metadata constants for all 6 Mythic Relics and 6 Strict No-Death Prank Gadgets.
 * Every item uses vanilla Minecraft 26.2 items + DataComponents for 100% vanilla-client compatibility.
 */
public final class GadgetItems {
	public static final String KEY_MAGNET_ACTIVE = "magnet_active";

	public static final String TAG_TEMP_CHICKEN = "trioguild_temp_chicken";
	public static final String TAG_DECOY_STAND = "trioguild_decoy_stand";
	public static final String TAG_FAKE_TNT = "trioguild_fake_tnt";

	private static final Set<String> RELIC_IDS = Set.of(
			CustomItems.RELIC_GRAPPLE_HOOK,
			CustomItems.RELIC_WIND_DASH,
			CustomItems.RELIC_VEIN_BREAKER,
			CustomItems.RELIC_LOOT_MAGNET,
			CustomItems.RELIC_DECOY_TOTEM,
			CustomItems.RELIC_GRAVITY_SLAM
	);

	private static final Set<String> PRANK_IDS = Set.of(
			CustomItems.PRANK_FAKE_CREEPER,
			CustomItems.PRANK_SWAP_ROD,
			CustomItems.PRANK_CHICKEN_EGG,
			CustomItems.PRANK_SLIPPERY_BOOTS,
			CustomItems.PRANK_FLOWER_TNT,
			CustomItems.PRANK_MYSTERY_BOX
	);

	private GadgetItems() {
	}

	/**
	 * Registers all 12 Relic and Prank item factories with {@link ModBridge}.
	 */
	public static void registerAll() {
		// 6 Mythic Relics
		ModBridge.registerItemFactory(CustomItems.RELIC_GRAPPLE_HOOK, GadgetItems::createGrappleHook);
		ModBridge.registerItemFactory(CustomItems.RELIC_WIND_DASH, GadgetItems::createWindDashFeather);
		ModBridge.registerItemFactory(CustomItems.RELIC_VEIN_BREAKER, GadgetItems::createVeinBreakerPickaxe);
		ModBridge.registerItemFactory(CustomItems.RELIC_LOOT_MAGNET, GadgetItems::createLootMagnetCharm);
		ModBridge.registerItemFactory(CustomItems.RELIC_DECOY_TOTEM, GadgetItems::createDecoyTotem);
		ModBridge.registerItemFactory(CustomItems.RELIC_GRAVITY_SLAM, GadgetItems::createGravitySlamMace);

		// 6 Strict No-Death, Build-Safe Prank Gadgets
		ModBridge.registerItemFactory(CustomItems.PRANK_FAKE_CREEPER, GadgetItems::createFakeCreeperTrap);
		ModBridge.registerItemFactory(CustomItems.PRANK_SWAP_ROD, GadgetItems::createSwapRod);
		ModBridge.registerItemFactory(CustomItems.PRANK_CHICKEN_EGG, GadgetItems::createChickenEgg);
		ModBridge.registerItemFactory(CustomItems.PRANK_SLIPPERY_BOOTS, GadgetItems::createSlipperyBootsCurse);
		ModBridge.registerItemFactory(CustomItems.PRANK_FLOWER_TNT, GadgetItems::createFlowerTnt);
		ModBridge.registerItemFactory(CustomItems.PRANK_MYSTERY_BOX, GadgetItems::createMysteryPrankBox);
	}

	public static boolean isRelicId(String customId) {
		return customId != null && RELIC_IDS.contains(customId);
	}

	public static boolean isPrankId(String customId) {
		return customId != null && PRANK_IDS.contains(customId);
	}

	public static boolean isGadgetId(String customId) {
		return isRelicId(customId) || isPrankId(customId);
	}

	/**
	 * Creates any Relic or Prank item by its exact {@code trioguild_id}.
	 */
	public static ItemStack createById(String id) {
		if (id == null || id.isEmpty()) {
			return ItemStack.EMPTY;
		}
		return switch (id) {
			case CustomItems.RELIC_GRAPPLE_HOOK -> createGrappleHook();
			case CustomItems.RELIC_WIND_DASH -> createWindDashFeather();
			case CustomItems.RELIC_VEIN_BREAKER -> createVeinBreakerPickaxe();
			case CustomItems.RELIC_LOOT_MAGNET -> createLootMagnetCharm();
			case CustomItems.RELIC_DECOY_TOTEM -> createDecoyTotem();
			case CustomItems.RELIC_GRAVITY_SLAM -> createGravitySlamMace();
			case CustomItems.PRANK_FAKE_CREEPER -> createFakeCreeperTrap();
			case CustomItems.PRANK_SWAP_ROD -> createSwapRod();
			case CustomItems.PRANK_CHICKEN_EGG -> createChickenEgg();
			case CustomItems.PRANK_SLIPPERY_BOOTS -> createSlipperyBootsCurse();
			case CustomItems.PRANK_FLOWER_TNT -> createFlowerTnt();
			case CustomItems.PRANK_MYSTERY_BOX -> createMysteryPrankBox();
			default -> ItemStack.EMPTY;
		};
	}

	// =========================================================================
	// 6 Mythic Relics
	// =========================================================================

	public static ItemStack createGrappleHook() {
		return CustomItems.createCustomItem(
				Items.FISHING_ROD,
				CustomItems.RELIC_GRAPPLE_HOOK,
				CustomItems.plainText("🪝 Grapple Hook", ChatFormatting.AQUA, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to zip toward any target up to 24 blocks!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Smooth launch arc with 5s fall-damage immunity.", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 4s (3s for Trickster)", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ 100% Build-Safe Mythic Relic", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createWindDashFeather() {
		return CustomItems.createCustomItem(
				Items.FEATHER,
				CustomItems.RELIC_WIND_DASH,
				CustomItems.plainText("🪶 Wind Dash Feather", ChatFormatting.WHITE, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to surge forward on a gust of wind!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: 20% chance for a silly cluck + confetti pop!", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 5s (3.8s for Trickster) • 5s fall immunity", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ 100% Build-Safe Mythic Relic", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createVeinBreakerPickaxe() {
		return CustomItems.createCustomItem(
				Items.DIAMOND_PICKAXE,
				CustomItems.RELIC_VEIN_BREAKER,
				CustomItems.plainText("⛏ Vein-Breaker Pickaxe", ChatFormatting.GOLD, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Mine any ore to shatter up to 16 connected matching ores!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Strictly ores only — never harms player builds.", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 2s (1.5s for Trickster)", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ 100% Build-Safe Mythic Relic", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createLootMagnetCharm() {
		ItemStack stack = CustomItems.createCustomItem(
				Items.AMETHYST_SHARD,
				CustomItems.RELIC_LOOT_MAGNET,
				CustomItems.plainText("🧲 Loot Magnet Charm", ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD),
				List.of(),
				true
		);
		CustomItems.setCustomBoolean(stack, KEY_MAGNET_ACTIVE, true);
		updateMagnetVisuals(stack, true);
		return stack;
	}

	/**
	 * Updates the lore status badge and enchantment glint on a Loot Magnet Charm.
	 */
	public static void updateMagnetVisuals(ItemStack stack, boolean active) {
		if (stack == null || stack.isEmpty()) {
			return;
		}
		CustomItems.setCustomBoolean(stack, KEY_MAGNET_ACTIVE, active);
		CustomItems.setGlint(stack, active);
		Component statusLine = active
				? CustomItems.plainText("Status: ON ✔ (Right-click to toggle)", ChatFormatting.GREEN, ChatFormatting.BOLD)
				: CustomItems.plainText("Status: OFF ✖ (Right-click to toggle)", ChatFormatting.RED, ChatFormatting.BOLD);
		CustomItems.setLore(stack, List.of(
				statusLine,
				CustomItems.plainText("Pulls dropped items & XP within 10 blocks while carried!", ChatFormatting.YELLOW),
				CustomItems.plainText("Quirk: Works from inventory, hotbar, or offhand.", ChatFormatting.GRAY),
				CustomItems.plainText("Cooldown: 1s toggle", ChatFormatting.DARK_AQUA),
				CustomItems.plainText("✔ 100% Build-Safe Mythic Relic", ChatFormatting.GREEN)
		));
	}

	public static ItemStack createDecoyTotem() {
		return CustomItems.createCustomItem(
				Items.TOTEM_OF_UNDYING,
				CustomItems.RELIC_DECOY_TOTEM,
				CustomItems.plainText("🛡 Decoy Totem", ChatFormatting.YELLOW, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to drop a glowing decoy & vanish in smoke!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Grants 4s Invisibility + Speed II; fools mobs for 8s.", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 25s (18.8s for Trickster)", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ 100% Build-Safe Mythic Relic", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createGravitySlamMace() {
		return CustomItems.createCustomItem(
				Items.MACE,
				CustomItems.RELIC_GRAVITY_SLAM,
				CustomItems.plainText("💥 Gravity Slam Mace", ChatFormatting.DARK_PURPLE, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to unleash a 6-block gravity shockwave!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Launches hostile mobs only (bonus power midair!).", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 12s (9s for Trickster) • Zero block breaking", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ 100% Build-Safe Mythic Relic", ChatFormatting.GREEN)
				),
				true
		);
	}

	// =========================================================================
	// 6 Strict No-Death, Build-Safe Prank Gadgets
	// =========================================================================

	public static ItemStack createFakeCreeperTrap() {
		return CustomItems.createCustomItem(
				Items.GUNPOWDER,
				CustomItems.PRANK_FAKE_CREEPER,
				CustomItems.plainText("💣 Fake Creeper Hiss Trap", ChatFormatting.GREEN, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to plant a 5-min trap (Sneak+Click near friend!).", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Hisses 1.5s then confetti-pops with ZERO damage!", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 15s • Consumable", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ Strict No-Death & 100% Build-Safe Prank", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createSwapRod() {
		return CustomItems.createCustomItem(
				Items.BLAZE_ROD,
				CustomItems.PRANK_SWAP_ROD,
				CustomItems.plainText("🔄 Swap-o-Matic Rod", ChatFormatting.GOLD, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to swap spots with a friend within 28 blocks!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Blocks unsafe lava/void swaps & grants fall immunity.", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 30s • Consumable", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ Strict No-Death & 100% Build-Safe Prank", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createChickenEgg() {
		return CustomItems.createCustomItem(
				Items.EGG,
				CustomItems.PRANK_CHICKEN_EGG,
				CustomItems.plainText("🐔 Chicken-Splosion Egg", ChatFormatting.YELLOW, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to burst 10 glowing Party Chickens at target!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Vanishes cleanly in 20s with zero lag & zero drops.", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 20s • Consumable", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ Strict No-Death & 100% Build-Safe Prank", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createSlipperyBootsCurse() {
		return CustomItems.createCustomItem(
				Items.BLUE_ICE,
				CustomItems.PRANK_SLIPPERY_BOOTS,
				CustomItems.plainText("🧊 Slippery Boots Curse", ChatFormatting.AQUA, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to butter a friend's boots for 10s (18 blocks)!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Icy slides, Speed II & mini-hops with cliff safety!", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 25s • Consumable", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ Strict No-Death & 100% Build-Safe Prank", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createFlowerTnt() {
		return CustomItems.createCustomItem(
				Items.TNT,
				CustomItems.PRANK_FLOWER_TNT,
				CustomItems.plainText("🌸 Flower-Bomb TNT", ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to drop a harmless 3s fake TNT countdown!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Erupts in confetti, a gentle hop & free flowers!", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 20s • Consumable", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ Strict No-Death & 100% Build-Safe Prank", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createMysteryPrankBox() {
		return CustomItems.createCustomItem(
				Items.CHEST,
				CustomItems.PRANK_MYSTERY_BOX,
				CustomItems.plainText("🎁 Mystery Prank Box", ChatFormatting.GOLD, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Right-click to unbox a random Prank Gadget + silly surprise!", ChatFormatting.YELLOW),
						CustomItems.plainText("Quirk: Rainbow glow, Jump Boost, chickens, or +10 Coins!", ChatFormatting.GRAY),
						CustomItems.plainText("Cooldown: 10s • Consumable", ChatFormatting.DARK_AQUA),
						CustomItems.plainText("✔ Strict No-Death & 100% Build-Safe Prank", ChatFormatting.GREEN)
				),
				true
		);
	}
}
