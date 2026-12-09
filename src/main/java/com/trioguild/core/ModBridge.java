package com.trioguild.core;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Zero-dependency static callback bridge allowing feature packages ({@code guild}, {@code gadgets},
 * {@code bosses}, {@code events}) to interoperate cleanly without circular imports.
 */
public final class ModBridge {
	@FunctionalInterface
	public interface BountyProgressHandler {
		void record(MinecraftServer server, GuildState.BountyType type, int amount, @Nullable ServerPlayer actor);
	}

	@FunctionalInterface
	public interface BossNearQuery {
		boolean isNear(ServerLevel level, Vec3 pos, double radius);
	}

	@FunctionalInterface
	public interface BossSpawnHandler {
		String spawn(MinecraftServer server, ServerLevel level, Vec3 pos, String bossKey);
	}

	private static final List<String> NON_MYSTERY_PRANK_IDS = List.of(
			CustomItems.PRANK_FAKE_CREEPER,
			CustomItems.PRANK_SWAP_ROD,
			CustomItems.PRANK_CHICKEN_EGG,
			CustomItems.PRANK_SLIPPERY_BOOTS,
			CustomItems.PRANK_FLOWER_TNT
	);

	private static final List<String> RELIC_IDS = List.of(
			CustomItems.RELIC_GRAPPLE_HOOK,
			CustomItems.RELIC_WIND_DASH,
			CustomItems.RELIC_VEIN_BREAKER,
			CustomItems.RELIC_LOOT_MAGNET,
			CustomItems.RELIC_DECOY_TOTEM,
			CustomItems.RELIC_GRAVITY_SLAM
	);

	private static final Map<String, Supplier<ItemStack>> ITEM_FACTORIES = new ConcurrentHashMap<>();

	private static volatile BountyProgressHandler bountyProgressHandler = (server, type, amount, actor) -> {};
	private static volatile Consumer<MinecraftServer> bountyRerollHandler = server -> {};

	private static volatile BooleanSupplier bountyFrenzyActiveQuery = () -> false;
	private static volatile IntSupplier bountyFrenzyRemainingSecondsQuery = () -> 0;
	private static volatile BiFunction<MinecraftServer, String, String> eventTriggerHandler =
			(server, eventKey) -> "World events module is not loaded.";

	private static volatile BossNearQuery bossNearQuery = (level, pos, radius) -> false;
	private static volatile Predicate<MinecraftServer> bossActiveQuery = server -> false;
	private static volatile BossSpawnHandler bossSpawnHandler =
			(server, level, pos, bossKey) -> "Bosses module is not loaded.";
	private static volatile Function<MinecraftServer, List<String>> gravestoneListHandler = server -> List.of();
	private static volatile BiFunction<MinecraftServer, ServerPlayer, Integer> gravestoneReturnHandler =
			(server, target) -> 0;

	private static volatile Consumer<ServerPlayer> openGuildHubHandler = player -> {};

	static {
		registerItemFactory(CustomItems.GUILD_TOME, CustomItems::createGuildTome);
	}

	private ModBridge() {
	}

	// === 1. Item Factories ===

	public static void registerItemFactory(String customId, Supplier<ItemStack> factory) {
		if (customId != null && !customId.isEmpty() && factory != null) {
			ITEM_FACTORIES.put(customId, factory);
		}
	}

	public static ItemStack createItemById(String customId) {
		if (customId == null || customId.isEmpty()) {
			return ItemStack.EMPTY;
		}
		Supplier<ItemStack> factory = ITEM_FACTORIES.get(customId);
		if (factory == null) {
			return ItemStack.EMPTY;
		}
		ItemStack stack = factory.get();
		return stack == null ? ItemStack.EMPTY : stack;
	}

	public static ItemStack createRandomPrankItem(RandomSource random) {
		List<String> available = new ArrayList<>();
		for (String id : NON_MYSTERY_PRANK_IDS) {
			if (ITEM_FACTORIES.containsKey(id)) {
				available.add(id);
			}
		}
		if (available.isEmpty()) {
			return ItemStack.EMPTY;
		}
		int idx = random != null ? random.nextInt(available.size()) : 0;
		return createItemById(available.get(idx));
	}

	public static ItemStack createRandomRelicItem(RandomSource random) {
		List<String> available = new ArrayList<>();
		for (String id : RELIC_IDS) {
			if (ITEM_FACTORIES.containsKey(id)) {
				available.add(id);
			}
		}
		if (available.isEmpty()) {
			return ItemStack.EMPTY;
		}
		int idx = random != null ? random.nextInt(available.size()) : 0;
		return createItemById(available.get(idx));
	}

	// === 2. Bounties ===

	public static void setBountyProgressHandler(BountyProgressHandler handler) {
		bountyProgressHandler = handler != null ? handler : (server, type, amount, actor) -> {};
	}

	public static void recordBountyProgress(
			MinecraftServer server,
			GuildState.BountyType type,
			int amount,
			@Nullable ServerPlayer actor
	) {
		if (server != null && type != null && amount > 0) {
			bountyProgressHandler.record(server, type, amount, actor);
		}
	}

	public static void setBountyRerollHandler(Consumer<MinecraftServer> handler) {
		bountyRerollHandler = handler != null ? handler : server -> {};
	}

	public static void rerollBounties(MinecraftServer server) {
		if (server != null) {
			bountyRerollHandler.accept(server);
		}
	}

	// === 3. World Events ===

	public static void setBountyFrenzyQuery(BooleanSupplier active, IntSupplier remainingSeconds) {
		bountyFrenzyActiveQuery = active != null ? active : () -> false;
		bountyFrenzyRemainingSecondsQuery = remainingSeconds != null ? remainingSeconds : () -> 0;
	}

	public static boolean isBountyFrenzyActive() {
		return bountyFrenzyActiveQuery.getAsBoolean();
	}

	public static int getBountyFrenzyRemainingSeconds() {
		return Math.max(0, bountyFrenzyRemainingSecondsQuery.getAsInt());
	}

	public static void setEventTriggerHandler(BiFunction<MinecraftServer, String, String> handler) {
		eventTriggerHandler = handler != null ? handler : (server, key) -> "World events module is not loaded.";
	}

	public static String triggerWorldEvent(MinecraftServer server, String eventKey) {
		if (server == null) {
			return "Server unavailable.";
		}
		return eventTriggerHandler.apply(server, eventKey);
	}

	// === 4. Bosses & Gravestones ===

	public static void setBossNearQuery(BossNearQuery query) {
		bossNearQuery = query != null ? query : (level, pos, radius) -> false;
	}

	public static boolean isAnyBossActiveNear(ServerLevel level, Vec3 pos, double radius) {
		if (level == null || pos == null || radius <= 0.0) {
			return false;
		}
		return bossNearQuery.isNear(level, pos, radius);
	}

	public static void setBossActiveQuery(Predicate<MinecraftServer> query) {
		bossActiveQuery = query != null ? query : server -> false;
	}

	public static boolean isAnyBossActive(MinecraftServer server) {
		return server != null && bossActiveQuery.test(server);
	}

	public static void setBossSpawnHandler(BossSpawnHandler handler) {
		bossSpawnHandler = handler != null ? handler : (server, level, pos, key) -> "Bosses module is not loaded.";
	}

	public static String spawnBoss(MinecraftServer server, ServerLevel level, Vec3 pos, String bossKey) {
		if (server == null || level == null || pos == null) {
			return "Invalid boss spawn context.";
		}
		return bossSpawnHandler.spawn(server, level, pos, bossKey);
	}

	public static void setGravestoneListHandler(Function<MinecraftServer, List<String>> handler) {
		gravestoneListHandler = handler != null ? handler : server -> List.of();
	}

	public static List<String> listGravestones(MinecraftServer server) {
		if (server == null) {
			return List.of();
		}
		List<String> list = gravestoneListHandler.apply(server);
		return list == null ? List.of() : list;
	}

	public static void setGravestoneReturnHandler(BiFunction<MinecraftServer, ServerPlayer, Integer> handler) {
		gravestoneReturnHandler = handler != null ? handler : (server, target) -> 0;
	}

	public static int returnGravestonesToPlayer(MinecraftServer server, ServerPlayer target) {
		if (server == null || target == null) {
			return 0;
		}
		Integer restored = gravestoneReturnHandler.apply(server, target);
		return restored == null ? 0 : restored;
	}

	// === 5. Guild Hub GUI ===

	public static void setOpenGuildHubHandler(Consumer<ServerPlayer> handler) {
		openGuildHubHandler = handler != null ? handler : player -> {};
	}

	public static void openGuildHub(ServerPlayer player) {
		if (player != null) {
			openGuildHubHandler.accept(player);
		}
	}
}
