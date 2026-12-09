package com.trioguild.core;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Reusable server-side vanilla Chest GUI helper requiring zero client mods or external GUI libraries.
 * Wraps {@link ChestMenu} + {@link SimpleContainer}, blocks all item theft/movement,
 * and dispatches clicks to per-slot callbacks.
 */
public class SimpleChestGui {
	@FunctionalInterface
	public interface ClickHandler {
		void onClick(ServerPlayer player, int slot, int button, ContainerInput input, SimpleChestGui gui);
	}

	private final int rows;
	private final int size;
	private final Component title;
	private final SimpleContainer container;
	private final Map<Integer, ClickHandler> handlers = new HashMap<>();
	private ServerPlayer currentViewer;
	private GuiMenu activeMenu;

	private SimpleChestGui(int rows, Component title) {
		if (rows < 1 || rows > 6) {
			throw new IllegalArgumentException("Chest GUI rows must be between 1 and 6, got: " + rows);
		}
		this.rows = rows;
		this.size = rows * 9;
		this.title = title;
		this.container = new SimpleContainer(this.size);
	}

	public static SimpleChestGui create(int rows, Component title) {
		return new SimpleChestGui(rows, title);
	}

	public static SimpleChestGui create(int rows, String title) {
		return new SimpleChestGui(rows, Component.literal(title));
	}

	public int getRows() {
		return rows;
	}

	public int getSize() {
		return size;
	}

	public SimpleChestGui setSlot(int slot, ItemStack icon) {
		return setSlot(slot, icon, (ClickHandler) null);
	}

	public SimpleChestGui setSlot(int slot, ItemStack icon, Consumer<ServerPlayer> onClick) {
		return setSlot(slot, icon, onClick == null ? null : (player, s, button, input, gui) -> onClick.accept(player));
	}

	public SimpleChestGui setSlot(int slot, ItemStack icon, ClickHandler onClick) {
		if (slot < 0 || slot >= size) {
			throw new IndexOutOfBoundsException("Slot " + slot + " out of bounds for size " + size);
		}
		container.setItem(slot, icon == null ? ItemStack.EMPTY : icon.copy());
		if (onClick != null) {
			handlers.put(slot, onClick);
		} else {
			handlers.remove(slot);
		}
		return this;
	}

	public SimpleChestGui clearSlot(int slot) {
		if (slot >= 0 && slot < size) {
			container.setItem(slot, ItemStack.EMPTY);
			handlers.remove(slot);
		}
		return this;
	}

	public SimpleChestGui fillEmpty(ItemStack filler) {
		for (int i = 0; i < size; i++) {
			if (container.getItem(i).isEmpty()) {
				container.setItem(i, filler.copy());
			}
		}
		return this;
	}

	public SimpleChestGui fillEmptyWithFiller() {
		return fillEmpty(CustomItems.createFillerPane());
	}

	public SimpleChestGui fillBorder(ItemStack borderItem) {
		for (int i = 0; i < size; i++) {
			int row = i / 9;
			int col = i % 9;
			if (row == 0 || row == rows - 1 || col == 0 || col == 8) {
				if (container.getItem(i).isEmpty()) {
					container.setItem(i, borderItem.copy());
				}
			}
		}
		return this;
	}

	public SimpleChestGui setBackButton(int slot, Consumer<ServerPlayer> onBack) {
		ItemStack arrow = CustomItems.createGuiItem(
				Items.ARROW,
				CustomItems.plainText("← Back to Guild Hub", ChatFormatting.YELLOW, ChatFormatting.BOLD),
				List.of(CustomItems.plainText("Click to return to the main menu", ChatFormatting.GRAY)),
				false
		);
		return setSlot(slot, arrow, onBack);
	}

	/**
	 * Opens this GUI for the given player.
	 */
	public void open(ServerPlayer player) {
		this.currentViewer = player;
		MenuType<ChestMenu> menuType = menuTypeForRows(rows);
		player.openMenu(new SimpleMenuProvider(
				(syncId, playerInventory, p) -> {
					this.activeMenu = new GuiMenu(menuType, syncId, playerInventory, container, rows, this);
					return this.activeMenu;
				},
				title
		));
	}

	/**
	 * Pushes any slot item changes live to the currently open viewer without reopening the screen.
	 */
	public void refresh() {
		if (activeMenu != null) {
			activeMenu.broadcastFullState();
		}
	}

	public void close(ServerPlayer player) {
		if (player != null) {
			player.closeContainer();
		}
	}

	public ServerPlayer getCurrentViewer() {
		return currentViewer;
	}

	private void handleSlotClick(ServerPlayer player, int slotId, int button, ContainerInput input) {
		ClickHandler handler = handlers.get(slotId);
		if (handler != null) {
			SafetyUtils.playSoundToPlayer(player, SoundEvents.UI_BUTTON_CLICK.value(), 0.5f, 1.15f);
			handler.onClick(player, slotId, button, input, this);
		}
	}

	private static MenuType<ChestMenu> menuTypeForRows(int rows) {
		return switch (rows) {
			case 1 -> MenuType.GENERIC_9x1;
			case 2 -> MenuType.GENERIC_9x2;
			case 3 -> MenuType.GENERIC_9x3;
			case 4 -> MenuType.GENERIC_9x4;
			case 5 -> MenuType.GENERIC_9x5;
			case 6 -> MenuType.GENERIC_9x6;
			default -> throw new IllegalArgumentException("Unsupported row count: " + rows);
		};
	}

	private static final class GuiMenu extends ChestMenu {
		private final SimpleChestGui gui;

		private GuiMenu(
				MenuType<?> type,
				int syncId,
				Inventory playerInventory,
				Container container,
				int rows,
				SimpleChestGui gui
		) {
			super(type, syncId, playerInventory, container, rows);
			this.gui = gui;
		}

		@Override
		public boolean stillValid(Player player) {
			return true;
		}

		@Override
		public ItemStack quickMoveStack(Player player, int index) {
			return ItemStack.EMPTY;
		}

		@Override
		public void clicked(int slotId, int button, ContainerInput input, Player player) {
			// Prevent picking up or moving any items in the GUI or player inventory while GUI is open
			if (!(player instanceof ServerPlayer serverPlayer)) {
				return;
			}
			this.setCarried(ItemStack.EMPTY);
			if (slotId >= 0 && slotId < gui.size) {
				if (input == ContainerInput.PICKUP || input == ContainerInput.QUICK_MOVE) {
					gui.handleSlotClick(serverPlayer, slotId, button, input);
				}
			}
			// Re-sync full container & cursor state so the vanilla client never shows ghost items
			this.sendAllDataToRemote();
		}

		@Override
		public void removed(Player player) {
			super.removed(player);
			if (gui.activeMenu == this) {
				gui.activeMenu = null;
			}
		}
	}
}
