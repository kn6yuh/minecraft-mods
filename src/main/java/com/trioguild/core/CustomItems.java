package com.trioguild.core;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Helper utilities for creating, tagging, and inspecting server-side vanilla custom items
 * using Minecraft 26.2 {@link DataComponents}.
 */
public final class CustomItems {
	public static final String TAG_ID = "trioguild_id";

	// Hub item
	public static final String GUILD_TOME = "trioguild:guild_tome";

	// Mythic Relics
	public static final String RELIC_GRAPPLE_HOOK = "trioguild:relic_grapple_hook";
	public static final String RELIC_WIND_DASH = "trioguild:relic_wind_dash";
	public static final String RELIC_VEIN_BREAKER = "trioguild:relic_vein_breaker";
	public static final String RELIC_LOOT_MAGNET = "trioguild:relic_loot_magnet";
	public static final String RELIC_DECOY_TOTEM = "trioguild:relic_decoy_totem";
	public static final String RELIC_GRAVITY_SLAM = "trioguild:relic_gravity_slam";

	// Prank Gadgets
	public static final String PRANK_FAKE_CREEPER = "trioguild:prank_fake_creeper";
	public static final String PRANK_SWAP_ROD = "trioguild:prank_swap_rod";
	public static final String PRANK_CHICKEN_EGG = "trioguild:prank_chicken_egg";
	public static final String PRANK_SLIPPERY_BOOTS = "trioguild:prank_slippery_boots";
	public static final String PRANK_FLOWER_TNT = "trioguild:prank_flower_tnt";
	public static final String PRANK_MYSTERY_BOX = "trioguild:prank_mystery_box";

	// Boss Summon Keys
	public static final String BOSS_KEY_GOLEM = "trioguild:boss_key_golem";
	public static final String BOSS_KEY_PHANTOM = "trioguild:boss_key_phantom";
	public static final String BOSS_KEY_EMBER = "trioguild:boss_key_ember";

	private CustomItems() {
	}

	/**
	 * Tags an {@link ItemStack} with a {@code trioguild_id} inside {@link DataComponents#CUSTOM_DATA}.
	 */
	public static ItemStack tagItem(ItemStack stack, String id) {
		if (stack.isEmpty() || id == null || id.isEmpty()) {
			return stack;
		}
		CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(TAG_ID, id));
		return stack;
	}

	/**
	 * Returns the {@code trioguild_id} tag from an item stack, or {@code null} if not tagged.
	 */
	@Nullable
	public static String getCustomId(ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return null;
		}
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null || data.isEmpty()) {
			return null;
		}
		CompoundTag tag = data.copyTag();
		String id = tag.getStringOr(TAG_ID, "");
		return id.isEmpty() ? null : id;
	}

	public static boolean hasCustomId(ItemStack stack) {
		return getCustomId(stack) != null;
	}

	public static boolean isCustomItem(ItemStack stack, String id) {
		if (id == null || stack == null || stack.isEmpty()) {
			return false;
		}
		return id.equals(getCustomId(stack));
	}

	public static void setCustomBoolean(ItemStack stack, String key, boolean value) {
		if (!stack.isEmpty()) {
			CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putBoolean(key, value));
		}
	}

	public static boolean getCustomBoolean(ItemStack stack, String key, boolean defaultValue) {
		if (stack == null || stack.isEmpty()) {
			return defaultValue;
		}
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null || data.isEmpty()) {
			return defaultValue;
		}
		return data.copyTag().getBooleanOr(key, defaultValue);
	}

	public static void setCustomInt(ItemStack stack, String key, int value) {
		if (!stack.isEmpty()) {
			CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putInt(key, value));
		}
	}

	public static int getCustomInt(ItemStack stack, String key, int defaultValue) {
		if (stack == null || stack.isEmpty()) {
			return defaultValue;
		}
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null || data.isEmpty()) {
			return defaultValue;
		}
		return data.copyTag().getIntOr(key, defaultValue);
	}

	public static void setCustomString(ItemStack stack, String key, String value) {
		if (!stack.isEmpty()) {
			CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(key, value));
		}
	}

	public static String getCustomString(ItemStack stack, String key, String defaultValue) {
		if (stack == null || stack.isEmpty()) {
			return defaultValue;
		}
		CustomData data = stack.get(DataComponents.CUSTOM_DATA);
		if (data == null || data.isEmpty()) {
			return defaultValue;
		}
		return data.copyTag().getStringOr(key, defaultValue);
	}

	/**
	 * Creates a non-italic styled component (useful for item names and lore in vanilla GUIs).
	 */
	public static MutableComponent plainText(String text, ChatFormatting... formatting) {
		MutableComponent component = Component.literal(text).withStyle(style -> style.withItalic(false));
		if (formatting != null && formatting.length > 0) {
			component.withStyle(formatting);
		}
		return component;
	}

	public static ItemStack setName(ItemStack stack, Component name) {
		MutableComponent clean = name.copy().withStyle(style -> style.getColor() != null || style.isItalic() ? style : style.withItalic(false));
		if (!name.getStyle().isItalic()) {
			clean = name.copy().withStyle(style -> style.withItalic(false));
		}
		stack.set(DataComponents.CUSTOM_NAME, clean);
		return stack;
	}

	public static ItemStack setLore(ItemStack stack, List<Component> lines) {
		List<Component> cleaned = new ArrayList<>(lines.size());
		for (Component line : lines) {
			cleaned.add(line.copy().withStyle(style -> style.withItalic(false)));
		}
		stack.set(DataComponents.LORE, new ItemLore(cleaned));
		return stack;
	}

	public static ItemStack setGlint(ItemStack stack, boolean glint) {
		stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, glint);
		return stack;
	}

	public static ItemStack createCustomItem(
			Item baseItem,
			String customId,
			Component displayName,
			List<Component> lore,
			boolean glint
	) {
		ItemStack stack = new ItemStack(baseItem);
		tagItem(stack, customId);
		setName(stack, displayName);
		if (lore != null && !lore.isEmpty()) {
			setLore(stack, lore);
		}
		if (glint) {
			setGlint(stack, true);
		}
		return stack;
	}

	public static ItemStack createGuiItem(
			Item baseItem,
			Component displayName,
			List<Component> lore,
			boolean glint
	) {
		ItemStack stack = new ItemStack(baseItem);
		setName(stack, displayName);
		if (lore != null && !lore.isEmpty()) {
			setLore(stack, lore);
		}
		if (glint) {
			setGlint(stack, true);
		}
		return stack;
	}

	public static ItemStack createFillerPane() {
		ItemStack pane = new ItemStack(Items.STAINED_GLASS_PANE.gray());
		setName(pane, Component.literal(" "));
		return pane;
	}

	/**
	 * Creates the starter Guild Tome that opens the TrioGuild Hub GUI on right-click.
	 */
	public static ItemStack createGuildTome() {
		return createCustomItem(
				Items.BOOK,
				GUILD_TOME,
				plainText("✦ Guild Tome", ChatFormatting.GOLD, ChatFormatting.BOLD),
				List.of(
						plainText("Right-click to open the TrioGuild Hub", ChatFormatting.YELLOW),
						plainText("Bounties • Shop • Roles • Warps • Bosses", ChatFormatting.GRAY)
				),
				true
		);
	}

	/**
	 * Safely gives an item to a player, or drops it at their feet with zero pickup delay if inventory is full.
	 */
	public static void giveOrDrop(ServerPlayer player, ItemStack stack) {
		if (stack == null || stack.isEmpty()) {
			return;
		}
		ItemStack toGive = stack.copy();
		boolean added = player.getInventory().add(toGive);
		if (!added && !toGive.isEmpty()) {
			ItemEntity dropped = player.drop(toGive, false);
			if (dropped != null) {
				dropped.setNoPickUpDelay();
				dropped.setTarget(player.getUUID());
			}
		}
	}
}
