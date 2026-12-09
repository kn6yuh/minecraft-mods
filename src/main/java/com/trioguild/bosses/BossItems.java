package com.trioguild.bosses;

import com.trioguild.core.CustomItems;
import com.trioguild.core.ModBridge;
import net.minecraft.ChatFormatting;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * Factory and helper utilities for TrioGuild's 3 Boss Summon Keys.
 */
public final class BossItems {
	public static final String BOSS_GOLEM = "golem";
	public static final String BOSS_PHANTOM = "phantom";
	public static final String BOSS_EMBER = "ember";

	private BossItems() {
	}

	/**
	 * Registers all 3 Boss Summon Key item factories in {@link ModBridge}.
	 */
	public static void registerFactories() {
		ModBridge.registerItemFactory(CustomItems.BOSS_KEY_GOLEM, BossItems::createGolemKey);
		ModBridge.registerItemFactory(CustomItems.BOSS_KEY_PHANTOM, BossItems::createPhantomKey);
		ModBridge.registerItemFactory(CustomItems.BOSS_KEY_EMBER, BossItems::createEmberKey);
	}

	public static ItemStack createGolemKey() {
		return CustomItems.createCustomItem(
				Items.GOLD_BLOCK,
				CustomItems.BOSS_KEY_GOLEM,
				CustomItems.plainText("✦ Gilded Golem Summon Key", ChatFormatting.GOLD, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Tier 1 Boss • Base HP: 180 (Scales 1–3p)", ChatFormatting.YELLOW),
						CustomItems.plainText("Right-click on open ground to summon!", ChatFormatting.WHITE),
						CustomItems.plainText("Tip: Jump or dash away from golden stomp rings.", ChatFormatting.GRAY),
						CustomItems.plainText("100% Build-Safe • Boss Gravestones Active", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createPhantomKey() {
		return CustomItems.createCustomItem(
				Items.PHANTOM_MEMBRANE,
				CustomItems.BOSS_KEY_PHANTOM,
				CustomItems.plainText("✦ Phantom Warlord Summon Key", ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Tier 2 Boss • Base HP: 260 (Scales 1–3p)", ChatFormatting.AQUA),
						CustomItems.plainText("Right-click on open ground to summon!", ChatFormatting.WHITE),
						CustomItems.plainText("Tip: Watch for Spectral summons & Void Pulses.", ChatFormatting.GRAY),
						CustomItems.plainText("100% Build-Safe • Boss Gravestones Active", ChatFormatting.GREEN)
				),
				true
		);
	}

	public static ItemStack createEmberKey() {
		return CustomItems.createCustomItem(
				Items.BLAZE_POWDER,
				CustomItems.BOSS_KEY_EMBER,
				CustomItems.plainText("✦ Ember Matriarch Summon Key", ChatFormatting.RED, ChatFormatting.BOLD),
				List.of(
						CustomItems.plainText("Tier 3 Boss • Base HP: 360 (Scales 1–3p)", ChatFormatting.GOLD),
						CustomItems.plainText("Right-click on open ground to summon!", ChatFormatting.WHITE),
						CustomItems.plainText("Tip: Dodge Supernova warnings! Guaranteed Relic drop.", ChatFormatting.GRAY),
						CustomItems.plainText("100% Build-Safe • Boss Gravestones Active", ChatFormatting.GREEN)
				),
				true
		);
	}

	/**
	 * Instantiates a Boss Summon Key by exact {@code trioguild_id} or short boss key ({@code golem}, {@code phantom}, {@code ember}).
	 */
	public static ItemStack createKeyById(@Nullable String id) {
		if (id == null || id.isEmpty()) {
			return ItemStack.EMPTY;
		}
		String normalized = id.trim().toLowerCase(Locale.ROOT);
		return switch (normalized) {
			case CustomItems.BOSS_KEY_GOLEM, BOSS_GOLEM -> createGolemKey();
			case CustomItems.BOSS_KEY_PHANTOM, BOSS_PHANTOM -> createPhantomKey();
			case CustomItems.BOSS_KEY_EMBER, BOSS_EMBER -> createEmberKey();
			default -> ItemStack.EMPTY;
		};
	}

	/**
	 * Maps a custom item ID ({@code trioguild:boss_key_*}) to its boss key ({@code golem}, {@code phantom}, {@code ember}).
	 */
	@Nullable
	public static String bossKeyFromItemId(@Nullable String customId) {
		if (customId == null) {
			return null;
		}
		return switch (customId) {
			case CustomItems.BOSS_KEY_GOLEM -> BOSS_GOLEM;
			case CustomItems.BOSS_KEY_PHANTOM -> BOSS_PHANTOM;
			case CustomItems.BOSS_KEY_EMBER -> BOSS_EMBER;
			default -> null;
		};
	}

	@Nullable
	public static String itemIdFromBossKey(@Nullable String bossKey) {
		if (bossKey == null) {
			return null;
		}
		return switch (bossKey.trim().toLowerCase(Locale.ROOT)) {
			case BOSS_GOLEM -> CustomItems.BOSS_KEY_GOLEM;
			case BOSS_PHANTOM -> CustomItems.BOSS_KEY_PHANTOM;
			case BOSS_EMBER -> CustomItems.BOSS_KEY_EMBER;
			default -> null;
		};
	}
}
