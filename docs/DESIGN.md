# TrioGuild — Engineering & Game Design Specification

**Mod ID:** `trioguild`  
**Package:** `com.trioguild`  
**Artifact:** `trioguild-1.0.0.jar`  
**Target Platform:** Minecraft Java Edition **26.2** (Fabric, server-side-only)  
**Target Audience:** Three 12–13 year old friends on Windows 11 PCs where one friend hosts a survival world via **Essential Mod** and the other two connect with **zero extra client mods**.

---

## 1. Architecture & Server-Side-Only Rules

### 1.1 Vanilla-Client Compatibility Invariants
Because connecting friends run **no TrioGuild client mod**, every feature MUST work purely over vanilla Minecraft 26.2 protocol:
- `fabric.mod.json` uses `"environment": "*"` so the mod loads in integrated singleplayer/Essential Mod worlds as well as dedicated servers.
- **No custom registrations** of blocks, items, entity types, sounds, particles, screen handlers, or custom S2C/C2S packets.
- **Custom items** are vanilla `ItemStack`s decorated via `com.trioguild.core.CustomItems` using Minecraft 26.2 `DataComponents` (`CUSTOM_DATA`, `CUSTOM_NAME`, `LORE`, `ENCHANTMENT_GLINT_OVERRIDE`). Every custom item carries a string tag `trioguild_id` inside `CUSTOM_DATA`.
- **GUIs** are server-side vanilla chest containers built through `com.trioguild.core.SimpleChestGui`.
- **Bosses, decoys, gravestones, and event props** are vanilla entities with custom names, equipment, attributes, tags, particle loops, and server-side tick AI.

### 1.2 Safety Invariants (Non-Negotiable)
1. **100% Build-Safe:** No Relic, Prank, Boss attack, or World Event may ever break player builds, place fire/lava/water, or trigger block-destroying explosions. (Exception: *Vein-Breaker Pickaxe* only mines natural ore veins or natural stone-tier blocks that the player explicitly mines with the pickaxe.)
2. **Strict No-Death Pranks:** Prank gadgets MUST NEVER kill a player. Pranks deal `0` lethal damage (if any damage is ever applied, clamp remaining health to `>= 2.0f` HP), validate teleport/swap destinations via `SafetyUtils.isSafeLocation(...)`, and grant temporary fall-damage immunity via `SafetyUtils` whenever launching, sliding, or swapping a player.
3. **Zero Gear Loss During Boss Fights:** If a player dies while a custom boss is active (or on any death if `config.gravestoneOnAllDeaths == true`), 100% of their inventory, armor, and offhand is captured and persisted in `GuildState` inside an indestructible glowing Boss Gravestone.

### 1.3 Module Layout & Ownership

| Package | Responsibility | Plugs Into |
| :--- | :--- | :--- |
| `com.trioguild.core` | `ModConfig`, `GuildState`, `CustomItems`, `SafetyUtils`, `SimpleChestGui` | Initialized first by `TrioGuildMod` |
| `com.trioguild.guild` | Guild Tome, Chest GUI Tree, Economy, Starter Gift, Co-op Bounties, Roles, Warps, Guild XP/Levels, `/guild` command tree | `TrioGuildMod` lifecycle & command hooks |
| `com.trioguild.gadgets` | 6 Mythic Relics + 6 Prank Gadgets (item factories, right-click/block-break/tick handlers, cooldowns, temporary entity cleanup) | `TrioGuildMod` + called by `guild` Shop |
| `com.trioguild.bosses` | 3 Custom Multi-Phase Bosses, Summon Keys, HP scaling, BossBars, Boss Gravestones | `TrioGuildMod` + called by `guild` Shop/Altar/Admin |
| `com.trioguild.events` | 4 Surprise World Events, random scheduler, Bounty Frenzy multiplier provider, `/guild admin event` hooks | `TrioGuildMod` + queried by `guild` Bounties |

### 1.4 Config Fields (`config/trioguild.json` via `core/ModConfig.java`)
- `eventIntervalMinutes` (int, default `25`): Average minutes between surprise world events (`0` disables auto-scheduling).
- `starterCoins` (int, default `50`): Starting Guild Coins granted once per player on first join.
- `gravestoneOnBossDeath` (boolean, default `true`): Save player gear in a Boss Gravestone when dying within 96 blocks of an active boss.
- `gravestoneOnAllDeaths` (boolean, default `false`): Optional parent/host toggle to enable gravestones for all survival deaths.
- `bossHpScalePerExtraPlayer` (double, default `0.55`): Multiplier added per extra player beyond 1 (`1p = 1.0x`, `2p = 1.55x`, `3p = 2.10x`).
- `prankCooldownMultiplier` (double, default `1.0`): Global multiplier for prank gadget cooldowns.
- `freeStarterPrank` (boolean, default `true`): Grants 1 free Mystery Prank Box on first join.

---

## 2. Guild Hub & Chest GUI Tree (`com.trioguild.guild`)

### 2.1 Entry Points
- **Guild Tome** (`trioguild:guild_tome`): Vanilla `Items.BOOK` with enchantment glint, gold bold title `Guild Tome`, and lore `"Right-click to open the TrioGuild Hub"`.
  - Given automatically on first join; players can recover a lost tome anytime with `/guild tome`.
  - Right-clicking while holding the Guild Tome cancels normal use and opens the **Main Hub GUI**.
- Command `/guild` opens the same **Main Hub GUI**.

### 2.2 GUI Navigation Tree

```
Main Hub (27 slots)
├── Slot 10 → Co-op Bounties GUI (27 slots)
├── Slot 11 → Relic & Prank Shop GUI (54 slots)
├── Slot 12 → Guild Roles GUI (27 slots)
├── Slot 14 → Base Warps GUI (27 slots)
├── Slot 15 → Boss Altar GUI (27 slots)
└── Slot 16 → Guild Progress GUI (27 slots)
```

All empty border slots use `GRAY_STAINED_GLASS_PANE` (named `" "`) so menus look crisp and uncluttered. Every sub-menu includes a **Back to Hub** button (`ARROW`, slot 22 in 27-slot menus or slot 49 in 54-slot menus).

#### A. Main Hub GUI (27 slots — Title: `✦ TrioGuild Hub`)
- **Slot 4** (`GOLD_INGOT`): Player summary — Guild Coins balance, active Role badge, Guild Level & XP.
- **Slot 10** (`WRITABLE_BOOK`): **Co-op Bounties** — shows count of active bounties + Bounty Frenzy badge if 2x is live.
- **Slot 11** (`EMERALD`): **Relic & Prank Shop** — spend Guild Coins on Relics, Pranks, and Boss Keys.
- **Slot 12** (`SHIELD`): **Guild Roles** — pick/switch between Vanguard, Architect, and Trickster.
- **Slot 14** (`ENDER_PEARL`): **Base Warps** — teleport to shared guild warps or your personal home.
- **Slot 15** (`NETHER_STAR`): **Boss Altar** — inspect the 3 custom bosses, buy/use summon keys, and locate your Boss Gravestone.
- **Slot 16** (`EXPERIENCE_BOTTLE`): **Guild Progress** — view Guild Level, milestones, and trio stats.

#### B. Co-op Bounties GUI (27 slots — Title: `📜 Co-op Bounties`)
- **Slots 11, 13, 15**: The 3 active shared bounties. Each displays category icon, title, objective description, visual 10-block progress bar (`[█████░░░░░] 5/10`), and Coin + Guild XP reward (doubled with `⚡ 2x FRENZY!` indicator during Bounty Frenzy).
- **Slot 20** (`CLOCK`): **Reroll Bounties** — costs **25 Guild Coins** (from clicking player's wallet); replaces all 3 uncompleted bounties with fresh non-duplicate templates.
- **Slot 22** (`ARROW`): Back to Main Hub.

#### C. Relic & Prank Shop GUI (54 slots — Title: `🛒 Relic & Prank Shop`)
- **Slot 4** (`GOLD_INGOT`): Current player's Guild Coins balance.
- **Row 2 — Mythic Relics** (Slots `10, 11, 12, 14, 15, 16`): Grapple Hook, Wind Dash Feather, Vein-Breaker Pickaxe, Loot Magnet Charm, Decoy Totem, Gravity Slam Mace.
- **Row 4 — Prank Gadgets** (Slots `28, 29, 30, 32, 33, 34`): Fake Creeper Hiss Trap, Swap-o-Matic Rod, Chicken-Splosion Egg, Slippery Boots Curse, Flower-Bomb TNT, Mystery Prank Box.
- **Row 5 — Boss Summon Keys** (Slots `38, 40, 42`): Gilded Golem Key (Tier 1), Phantom Warlord Key (Tier 2), Ember Matriarch Key (Tier 3).
- **Slot 49** (`ARROW`): Back to Main Hub.
- **Purchase Flow**: Check `wallet >= price`. If insufficient, play `ENTITY_VILLAGER_NO` and send red actionbar message. On success: deduct coins, grant item (`player.getInventory().add(stack)` or drop safely at player's feet if full), play `ENTITY_EXPERIENCE_ORB_PICKUP`, send confirmation chat/actionbar, and refresh balance slot.

#### D. Guild Roles GUI (27 slots — Title: `⚔ Choose Your Role`)
Players can switch roles for **free** with a **60-second cooldown** to prevent mid-combat perk toggling. Selected role item has enchantment glint and `"✔ ACTIVE ROLE"` lore.

| Slot | Role (`GuildState.Role`) | Icon | Chat Badge | Balanced Passive Perks |
| :--- | :--- | :--- | :--- | :--- |
| 11 | `VANGUARD` | `DIAMOND_SWORD` | `[⚔ Vanguard]` (Red) | **+2.0 Max Health** (+1 heart via transient attribute modifier); **+10% melee damage** vs hostile mobs & custom bosses (never PvP); **+15% bonus Coins** from combat/boss bounties. |
| 13 | `ARCHITECT` | `GOLDEN_PICKAXE` | `[⚒ Architect]` (Gold) | **Haste I** passive (refreshed cleanly every 4s for 6s duration, ambient/no intrusive particles); **+1.0 block interaction reach** attribute modifier; **+15% bonus Coins** from mining/building bounties. |
| 15 | `TRICKSTER` | `FEATHER` | `[✦ Trickster]` (Aqua) | **+10% movement speed** attribute modifier (cleanly removed on switch); **25% shorter cooldowns** on all Relics & Pranks; **+15% bonus Coins** from exploring bounties & world events. |

*Implementation note:* Always use a fixed `ResourceLocation` / `Identifier` (e.g. `trioguild:role_health`, `trioguild:role_reach`, `trioguild:role_speed`) for attribute modifiers so switching roles or rejoining cleanly removes old modifiers and never stacks them!

#### E. Base Warps GUI (27 slots — Title: `🌀 Base Warps`)
- **Slots 10–16**: Up to **7 shared Guild Warps** (`COMPASS` or dimension-themed icon: Grass Block = Overworld, Netherrack = Nether, End Stone = End). Displays warp name, coordinates, and dimension. Left-click teleports safely via `SafetyUtils` (checks destination safety, grants 3s fall immunity, 10s warp cooldown, plays `ENTITY_ENDERMAN_TELEPORT` + `PORTAL` particles).
- **Slot 20** (`RED_BED`): **Personal Home** — Left-click teleports to player's personal home warp; Shift-left-click sets current location as Personal Home.
- **Slot 24** (`OAK_SIGN`): Hint item explaining `/guild setwarp <name>` and `/guild delwarp <name>`.
- **Slot 22** (`ARROW`): Back to Main Hub.

#### F. Boss Altar GUI (27 slots — Title: `💀 Boss Altar`)
- **Slots 11, 13, 15**: Cards for **The Gilded Golem** (Tier 1), **The Phantom Warlord** (Tier 2), and **The Ember Matriarch** (Tier 3). Shows scaled HP preview for current online player count, key cost, top rewards, and status.
  - Clicking when holding/carrying the matching Summon Key summons the boss nearby (if area is safe) or tells the player to right-click the key outdoors.
  - Clicking without the key offers a quick-buy if the player has enough coins!
- **Slot 20** (`SOUL_LANTERN`): **My Boss Gravestone** — Shows `"No active gravestone"` or exact coordinates + dimension of the player's currently saved gravestone!
- **Slot 22** (`ARROW`): Back to Main Hub.

#### G. Guild Progress GUI (27 slots — Title: `⭐ Guild Progress`)
- **Slot 13** (`NETHER_STAR`): Shows **Guild Level**, XP progress bar toward next level (`xpNeeded(level) = 100 + (level - 1) * 75`), and next level-up reward.
- **Slots 11 & 15** (`BOOK` / `DIAMOND`): Displays unlocked Guild Milestones:
  - Level 2: `🌟 Rising Trio` title + **+25 Coins** to all online players
  - Level 4: `⚡ Prank Masters` + **+35 Coins** to all online players
  - Level 6: `🛡️ Boss Slayers` + **+50 Coins** to all online players
  - Every level-up broadcasts a celebratory message, plays `UI_TOAST_CHALLENGE_COMPLETE`, launches a harmless firework above online players, and awards `25` bonus Guild Coins to each online player.

---

## 3. Economy & Co-op Bounties (`com.trioguild.guild`)

### 3.1 First-Join Starter Gift
When a player joins (`ServerPlayConnectionEvents.JOIN`) and `!state.starterClaimed.contains(uuid)`:
1. Mark `starterClaimed.add(uuid)` and mark `GuildState` dirty.
2. Add `config.starterCoins` (default `50`) to their wallet.
3. Give **Guild Tome** (`trioguild:guild_tome`).
4. If `config.freeStarterPrank == true`, give 1 **Mystery Prank Box** (`trioguild:prank_mystery_box`).
5. Play `ENTITY_PLAYER_LEVELUP` and send a warm 3-line welcome banner explaining how to open the Guild Tome.

### 3.2 Co-op Bounty Mechanics
- The server maintains **3 active shared bounties** in `GuildState.activeBounties`.
- **Collaborative Progress:** Any player's qualifying action increments the shared `progress` counter. Every ~25% progress milestone shows a subtle actionbar update (`📜 Ore Rush: 6/12`).
- **Completion:** When `progress >= targetCount`:
  - Check `EventManager.isBountyFrenzyActive()` -> multiplier `2` if active, else `1`.
  - Award `rewardCoins * multiplier` (plus `+15%` role bonus if matching role category) to **every online player**.
  - Add `rewardXp * multiplier` to `GuildState.guildXp` (triggering level-ups as needed).
  - Broadcast completion banner + chime, then immediately roll a replacement template not currently active.

### 3.3 Co-op Bounty Templates (15 Templates)

| ID | Category (`BountyType`) | Title | Objective | Target | Base Coins | Base XP |
| :--- | :--- | :--- | :--- | :---: | :---: | :---: |
| `combat_hostiles` | `COMBAT` | Night Watch | Defeat any hostile mobs | 15 | 35 | 30 |
| `combat_skeletons` | `COMBAT` | Bone Rattlers | Defeat Skeletons or Strays | 8 | 40 | 35 |
| `combat_creepers` | `COMBAT` | Creeper Patrol | Defeat Creepers | 5 | 45 | 40 |
| `combat_spiders` | `COMBAT` | Web Sweepers | Defeat Spiders or Cave Spiders | 8 | 35 | 30 |
| `mine_stone` | `MINING` | Tunnel Crew | Mine Stone, Deepslate, or Cobblestone | 50 | 30 | 25 |
| `mine_ores` | `MINING` | Ore Rush | Mine any Ore block (Coal/Iron/Copper/Gold/Redstone/Lapis/Diamond/Emerald) | 14 | 45 | 40 |
| `mine_coal` | `MINING` | Fuel Depot | Mine Coal Ore | 16 | 35 | 30 |
| `explore_walk` | `EXPLORING` | Trailblazers | Travel blocks across the world (tracked every 20 ticks via distance delta) | 600 | 35 | 30 |
| `explore_high` | `EXPLORING` | Cloud Climbers | Reach altitude Y ≥ 115 (counts 1 per player, or stay high 10s ticks) | 3 | 35 | 30 |
| `explore_biomes` | `EXPLORING` | World Tour | Discover/enter different biomes across the trio | 3 | 40 | 35 |
| `build_place` | `BUILDING` | Master Builders | Place blocks while building | 64 | 35 | 30 |
| `build_logs` | `BUILDING` | Timber Squad | Chop any Log blocks | 32 | 35 | 30 |
| `build_craft` | `BUILDING` | Workshop Hustle | Place torches/lanterns/campfires or harvest crops (farm & light up base) | 20 | 35 | 30 |
| `boss_any` | `BOSS` | Guild Bounty: Boss Hunt | Summon and defeat any TrioGuild Custom Boss | 1 | 75 | 70 |
| `prank_friends` | `PRANK` | Mischief Managed | Trigger any Prank Gadget (harmlessly!) | 2 | 35 | 30 |

*Implementation tip:* Keep listeners lightweight — hook Fabric `PlayerBlockBreakEvents.AFTER`, `ServerLivingEntityEvents.AFTER_DEATH`, `UseBlockCallback` (block placement), and a 20-tick server ticker for exploration distance/altitude/biome checks.

---

## 4. Mythic Relics (`com.trioguild.gadgets`)

All 6 Relics are permanent reusable tools/charms purchased in the Relic & Prank Shop. Cooldowns are tracked per `(UUID, itemId)` and reduced by **25%** for the `TRICKSTER` role. While on cooldown, right-clicking shows an actionbar countdown (`⏳ Cooldown: 3.4s`) and plays a soft click.

| # | Name | Custom ID (`trioguild_id`) | Base Vanilla Item | Price | Cooldown | Mechanics & Build-Safety |
| :-: | :--- | :--- | :--- | :---: | :---: | :--- |
| 1 | **Grapple Hook** | `trioguild:relic_grapple_hook` | `FISHING_ROD` (Unbreaking III) | 120 | 4s | Casting attaches the bobber normally; right-clicking to reel in when bobber is within 1.5 blocks of a solid surface or entity launches the player smoothly along the vector toward the bobber (`speed ~ 1.45`, clamped max vertical `1.1`), plays `ENTITY_FISHING_BOBBER_RETRIEVE` + `ITEM_ARMOR_EQUIP_CHAIN`, spawns `CRIT`/`CLOUD` trail, and grants **4s fall-damage immunity** via `SafetyUtils`. |
| 2 | **Wind Dash Feather** | `trioguild:relic_wind_dash` | `FEATHER` (glint) | 100 | 5s | Right-click propels the player forward along their look vector (`scale 1.45`, minimum `vy = 0.42`), plays `ENTITY_BREEZE_JUMP` / `ENTITY_ENDER_DRAGON_FLAP`, spawns a burst of `CLOUD` + `SWEEP_ATTACK` particles, and grants **4s fall-damage immunity** via `SafetyUtils`. |
| 3 | **Vein-Breaker Pickaxe** | `trioguild:relic_vein_breaker` | `DIAMOND_PICKAXE` (Efficiency III, Unbreaking III, glint) | 180 | 2s (vein burst) | **Ore Vein Assist:** Mining any ore block runs a BFS (max **12** extra connected blocks of the same ore family within 4-block radius), breaks them with standard tool drops & XP, and emits `END_ROD` sparkles. **Safe 3×3 Tunneling:** Sneak-mining natural stone-tier blocks (`stone`, `deepslate`, `netherrack`, `tuff`, `granite`, `diorite`, `andesite`, `sandstone`) breaks up to a 3×3 plane perpendicular to the player's facing axis — strictly whitelisted to those natural blocks so player builds, chests, wood, glass, and beds can **never** be accidentally broken. |
| 4 | **Loot Magnet Charm** | `trioguild:relic_loot_magnet` | `AMETHYST_SHARD` (glint when ON) | 110 | 1s toggle | Right-click toggles `magnet_active` boolean in `CUSTOM_DATA` (`ON`/`OFF`, plays `BLOCK_AMETHYST_BLOCK_CHIME`, updates lore/glint). Every **5 ticks**, while carried anywhere in inventory/offhand and `ON`, gently pulls nearby `ItemEntity` and `ExperienceOrb` within **8.0 blocks** toward the player (`velocity += dir * 0.25`) with subtle `ENCHANT` sparkles. |
| 5 | **Decoy Totem** | `trioguild:relic_decoy_totem` | `TOTEM_OF_UNDYING` (glint) | 140 | 25s | Right-click spawns an invulnerable glowing `ArmorStand` decoy at the player's position (named `✦ <Player> Decoy`, wearing cyan dyed leather armor + player head/jack-o-lantern look), grants the user **Invisibility (5s)** and **Speed II (5s)**, and retargets hostile `Mob` entities within 12 blocks toward the decoy (or nudges them toward it) for **8 seconds**. After 8s, the decoy vanishes cleanly in a puff of `POOF` + `ENCHANT` particles. |
| 6 | **Gravity Slam Mace** | `trioguild:relic_gravity_slam` | `MACE` (Unbreaking III, glint) | 220 | 12s | Right-click launches the player skyward (`vy = 0.95`), grants **6s fall-damage immunity**, and arms a `slamArmed` flag. Upon touching the ground (or sneaking midair), triggers a **100% build-safe shockwave** (radius **5.5 blocks**): deals `8.0` to `15.0` damage (scaled by air time) to **hostile mobs only** (never players or tamed pets!), pops mobs upward (`vy = 0.65`), plays `ITEM_MACE_SMASH_GROUND_HEAVY` + `ENTITY_GENERIC_EXPLODE`, and spawns an expanding ring of `CLOUD` + `CRIT` particles. Zero block damage. |

---

## 5. Strict No-Death, Build-Safe Prank Gadgets (`com.trioguild.gadgets`)

All 6 Pranks are **consumable** (1 item consumed per successful use; not consumed if no valid target is found). Cooldowns scale with `config.prankCooldownMultiplier` (and `0.75x` for `TRICKSTER`).

**Mandatory Safety Checklist for Every Prank:**
- Never break, replace, or ignite blocks.
- Never destroy, drop, or modify target players' items.
- Never deal lethal damage (always `0` damage, or clamp health `>= 2.0f`).
- Always apply `SafetyUtils.grantFallImmunity(player, ticks)` before any launch, bounce, swap, or slide.
- Always check `SafetyUtils.isSafeLocation(level, pos)` before moving/swapping/nudging a player (rejects lava, fire, void, cactus, magma, powder snow, or suffocating blocks).

| # | Name | Custom ID (`trioguild_id`) | Base Vanilla Item | Price | Base CD | Mechanics & Cleanup |
| :-: | :--- | :--- | :--- | :---: | :---: | :--- |
| 1 | **Fake Creeper Hiss Trap** | `trioguild:prank_fake_creeper` | `GUNPOWDER` (glint) | 25 | 15s | Right-click plants an invisible server-tracked trap at the player's feet (max 3 active per player; expires after 5 min). When another player steps within `2.5` blocks: plays `ENTITY_CREEPER_PRIMED` hiss directly behind them, waits **24 ticks (1.2s)**, then unleashes a harmless fake explosion (`ENTITY_GENERIC_EXPLODE` + `EXPLOSION_EMITTER` + `HEART`/`FIREWORK` confetti + gentle hop `vy=0.45` with 4s fall immunity) and announces `"💥 GOTCHA! <placer> tricked <target> with a Fake Creeper!"`. Zero damage, zero block damage. |
| 2 | **Swap-o-Matic Rod** | `trioguild:prank_swap_rod` | `BLAZE_ROD` (glint) | 35 | 30s | Right-click finds the closest other player within `24` blocks inside a generous 25° look cone. Validates BOTH positions via `SafetyUtils.isSafeLocation(...)` (aborts without consuming if unsafe or no target). Swaps both players' coordinates & facing, grants **5s fall immunity** to both, plays `ENTITY_ENDERMAN_TELEPORT`, bursts `PORTAL` particles, and shows `"🔄 SWAPPED with <name>!"`. |
| 3 | **Chicken-Splosion Egg** | `trioguild:prank_chicken_egg` | `EGG` (glint) | 20 | 20s | Right-click launches a burst toward aimed location/friend (up to 18 blocks away; raycast to hit block or player). Spawns **8 glowing party Chickens** named `"Party Clucker"` tagged with `trioguild_temp_chicken` (cannot breed, drop zero items/XP on death) + `CLOUD`/`HEART` particles + cluck chorus. Server ticker tracks spawn tick and cleanly discards all surviving tagged chickens after **20 seconds (400 ticks)** with `POOF` particles (also cleaned up on server stop/startup so zero entity buildup). |
| 4 | **Slippery Boots Curse** | `trioguild:prank_slippery_boots` | `BLUE_ICE` (glint) | 30 | 25s | Right-click targets nearest friend in look cone within `16` blocks (if none, doesn't consume). Applies **10 seconds (200 ticks)** of comedic "buttered boots": every 4 ticks while on ground and moving, gently adds extra forward glide velocity (`+0.14` horizontal, clamped speed) **only if the block 2 steps ahead is safe** (won't push off cliffs or into lava!), spawns `SNOWFLAKE` underfoot, plays `BLOCK_GLASS_STEP`, grants **12s fall immunity**, and shows `"🧊 <placer> buttered your boots!"`. |
| 5 | **Flower-Bomb TNT** | `trioguild:prank_flower_tnt` | `TNT` (glint) | 30 | 20s | Right-click places an invulnerable glowing fake TNT marker (`ArmorStand` holding/wearing `TNT`, zero block edits!) that hisses (`ENTITY_TNT_PRIMED`) with `SMOKE` particles for **50 ticks (2.5s)**. Detonates harmlessly: plays `ENTITY_GENERIC_EXPLODE`, bursts `CHERRY_LEAVES` + `HEART` + `HAPPY_VILLAGER` particles, pops nearby players gently upward (`vy = 0.6`, **6s fall immunity**), and showers **10 pickupable vanilla flowers** (poppies, dandelions, pink tulips, cornflowers, alliums) as a funny gift! |
| 6 | **Mystery Prank Box** | `trioguild:prank_mystery_box` | `CHEST` (glint) | 40 | 10s | Right-click plays a sparkle chime and rolls a surprise outcome: **70%** gives 2 random Prank Gadgets (#1–#5); **15% Jackpot** gives 1 random Prank Gadget + **35 bonus Guild Coins**; **15% Backfire Comedy** harmlessly launches the opener (`vy = 0.7`, 5s fall immunity) in a shower of confetti, spawns 4 temporary 20s Party Chickens, STILL gives them 1 free Flower-Bomb TNT, and broadcasts `"🎁 <player>'s Mystery Prank Box backfired into a chicken party!"`. |

---

## 6. Scaled Multi-Phase Custom Bosses & Boss Gravestones (`com.trioguild.bosses`)

### 6.1 Summoning, Scaling & Fairness
- **Summon Keys** are purchased from the Relic & Prank Shop (or Boss Altar GUI) and tagged `trioguild:boss_key_*`.
- Right-clicking a Summon Key on open ground checks:
  1. No other custom boss is currently active within `64` blocks.
  2. At least a `3×3×4` air clearance above the clicked block so the boss doesn't suffocate inside a house or tunnel.
- **1–3 Player Scaling:** Count players within `48` blocks of summon (`playerCount = clamp(count, 1, 3)`):
  - `scaledHp = Math.round(baseHp * (1.0 + (playerCount - 1) * config.bossHpScalePerExtraPlayer))`
  - With default `0.55`: **1 player = 1.00×**, **2 players = 1.55×**, **3 players = 2.10×**.
- **BossBar:** Each boss owns a `ServerBossEvent` visible to all players within `64` blocks, dynamically updating title and color when transitioning phases.
- **Anti-Frustration Refund:** If all players leave >`96` blocks away for `120` consecutive seconds, the boss and its minions despawn cleanly and the Summon Key is refunded to the summoner's inventory (or wallet equivalent) with a friendly message.
- **100% Build-Safe:** Zero block breaking, zero fire placement, zero terrain modification.

### 6.2 The 3 Custom Bosses

#### Boss 1: The Gilded Golem (Tier 1)
- **Summon Key:** `trioguild:boss_key_golem` (`GOLD_BLOCK`, glint) — **80 Coins**
- **Base Entity:** `IronGolem` (`MAX_HEALTH` scaled, `MOVEMENT_SPEED = 0.30`, `KNOCKBACK_RESISTANCE = 0.85`, tagged `trioguild_boss_golem`, immune to drowning/fall/suffocation). Emits golden `WAX_ON` / `FLAME` sparkles.
- **HP:** Base `180` (2p: `279`, 3p: `378`). BossBar: Yellow → Orange.
- **Phase 1 (100%–50% HP):**
  - Standard heavy melee swings (capped at `7.0` dmg).
  - *Seismic Stomp* (every 8s): 1.8s telegraph ring of gold particles + `BLOCK_BELL_USE`, then build-safe 5-block shockwave (`5.0` dmg + upward knockback + 3s fall immunity).
- **Phase 2 (<50% HP — "Gilded Overdrive"):**
  - Gains Glowing aura + slight speed boost; plays `ENTITY_IRON_GOLEM_REPAIR`.
  - Summons **2 Gilded Constructs** (small golden-helmet `Baby Zombie` or `Silverfish`, `18 HP`, max 4 active; cleaned up on boss death).
  - *Coin Barrage* (every 7s): Launches 3 golden-trailed snowballs toward nearby players (`4.0` dmg each, dodgeable).
- **Rewards (per participating player within 64 blocks):**
  - **90 Guild Coins** + **80 Guild XP**
  - Loot burst: 2–3 Gold Blocks, 4–6 Diamonds, 16 Golden Carrots, 1 random Prank Gadget.

#### Boss 2: The Phantom Warlord (Tier 2)
- **Summon Key:** `trioguild:boss_key_phantom` (`PHANTOM_MEMBRANE`, glint) — **150 Coins**
- **Base Entity:** `Phantom` (`Size = 4`, immune to daylight burn, glowing cyan/purple particles, tagged `trioguild_boss_phantom`).
- **Altitude Tether (Fun-First Guarantee):** Every tick, clamp the boss's Y coordinate to stay within `2.0` to `7.5` blocks above the nearest player's Y so it NEVER flies out of reach! Every `9` seconds, it performs a telegraphed *Shadow Dive* and hovers low (`1.5–2.5` blocks off the ground) for **4 seconds** ("Vulnerable Window" with bright cyan sparkles) so melee players can land combos easily.
- **HP:** Base `260` (2p: `403`, 3p: `546`). BossBar: Purple → Pink.
- **Phase 1 (100%–55% HP):**
  - Tethered aerial circles + *Shadow Dive* melee windows + *Spectral Bolts* (slow-moving glowing projectiles, `5.5` dmg).
- **Phase 2 (<55% HP — "Spectral Storm"):**
  - Summons **2 Phantom Echoes** (small `20 HP` Phantoms, also altitude-tethered, despawn on boss death).
  - *Twilight Vortex* (every 10s): Telegraphs a 2s purple particle circle around a player, then gently pulls players within 6 blocks toward center (`0.35` pull) followed by a dodgeable `6.0` dmg burst.
- **Rewards (per participating player):**
  - **160 Guild Coins** + **140 Guild XP**
  - Loot burst: 6–10 Diamonds, 3 Ender Pearls, 16 Firework Rockets, 1 Mystery Prank Box, and 1 useful Enchanted Book (Unbreaking III / Feather Falling IV / Mending).

#### Boss 3: The Ember Matriarch (Tier 3)
- **Summon Key:** `trioguild:boss_key_ember` (`BLAZE_POWDER`, glint) — **240 Coins**
- **Base Entity:** `WitherSkeleton` scaled up via `Attributes.SCALE = 1.35` (wearing Netherite/Gold armor + glowing `BLAZE_ROD`/`NETHERITE_SWORD`, Fire Resistance, fiery `FLAME` + `SOUL_FIRE_FLAME` halo, tagged `trioguild_boss_ember`).
- **HP:** Base `360` (2p: `558`, 3p: `756`). BossBar: Red → Yellow/Red.
- **Phase 1 (100%–65% HP):**
  - Heavy melee + *Ember Ring* (every 8s: 1.8s warning ring of flame particles, then 5-block heat wave dealing `6.5` dmg, ZERO fire blocks placed).
- **Phase 2 (65%–30% HP — "Magma Surge"):**
  - Summons **2 Cinder Sprites** (Size-2 `MagmaCube`, `24 HP`, despawn on boss death).
  - *Meteor Lob* (every 9s): Marks 3 glowing red target rings near players; after **1.6s**, fiery particle meteors strike those spots (`7.0` dmg within 2.5 blocks, ZERO block breaking, ZERO fire).
- **Phase 3 (<30% HP — "Supernova Finale"):**
  - Glowing aura + Speed I; unleashes expanding *Flame Nova* rings every `7s` (players can jump over or dash outside the ring using Wind Dash Feather!).
- **Rewards (per participating player):**
  - **260 Guild Coins** + **220 Guild XP**
  - Loot burst: 2 Ancient Debris / Netherite Scrap, 10–14 Diamonds, 1 Totem of Undying, 2 Golden Apples, celebratory fireworks, and a server-wide `🏆 GUILD CHAMPIONS!` announcement!

### 6.3 Boss Gravestones (`GravestoneManager` + `GuildState.gravestones`)
- **Activation Rule:** Triggers on player death if `(config.gravestoneOnBossDeath && isBossActiveWithin(96))` OR `config.gravestoneOnAllDeaths`.
- **Death Capture (Zero Loss):**
  1. Intercept death before vanilla item drop scattering (or immediately capture & clear inventory on death event when `player.getInventory()` is still intact).
  2. Copy every non-empty `ItemStack` from main inventory (`0..35`), armor (`36..39`), and offhand (`40`), preserving slot index where possible (or ordered list in `GuildState.GravestoneEntry`). Clear the player's inventory so vanilla drops **zero** items on the ground.
  3. Compute a safe gravestone position `(x, y, z)` near the death spot (clamped above world minimum Y and moved up out of lava/void if needed).
  4. Save `GravestoneEntry` to `GuildState` and mark dirty immediately so a crash/quit cannot lose items.
  5. Spawn a glowing invulnerable marker `ArmorStand` (`NoGravity=true`, `Invulnerable=true`, `Invisible=true`, wearing `SOUL_LANTERN` on head, custom name `"🪦 <Player>'s Gravestone — Right-Click"`).
  6. Broadcast coordinates to the player: `"🪦 Don't worry! 100% of your gear is safe at X:<x> Y:<y> Z:<z> (<dim>). Right-click the glowing gravestone to reclaim!"`
- **Beacon & Reclaim:**
  - Every `10` ticks, spawn a tall vertical beam (`12` blocks high) of `END_ROD` and `SOUL_FIRE_FLAME` particles above every active gravestone in loaded chunks.
  - When the **owner** right-clicks the gravestone entity (or uses `/guild admin gravestone return <player>`):
    - Restore items into player's inventory (preferring empty armor/offhand slots for matching gear, then main inventory; any overflow only if player refilled inventory is safely dropped directly at their feet with pickup delay `0`).
    - Play `ENTITY_PLAYER_LEVELUP`, remove marker entity, remove `GravestoneEntry` from `GuildState`, and confirm `"✨ All your gear has been restored!"`.
  - **Restart Safety:** On `ServerLifecycleEvents.SERVER_STARTED` (and periodically for loaded chunks), ensure every persisted `GravestoneEntry` has a live marker entity (re-spawning it if missing).

---

## 7. Build-Safe Surprise World Events (`com.trioguild.events`)

### 7.1 Scheduler
- Runs on `ServerTickEvents.END_SERVER_TICK`.
- Only counts down when `config.eventIntervalMinutes > 0`, at least 1 player is online, and no other event or custom boss is active.
- Picks next trigger time at `config.eventIntervalMinutes ± 3` minutes (minimum 5 min), rotating randomly without repeating the exact same event twice in a row.
- Host can trigger any event immediately via `/guild admin event <type>`.

### 7.2 The 4 World Events

| ID | Name | Duration | Gameplay & Rewards |
| :--- | :--- | :---: | :--- |
| `loot_goblin` | **Loot Goblin Raid** | 90s | Announces `"💰 A Loot Goblin Raid has begun!"` and spawns **3 glowing Loot Goblins** (fast green-armored `Baby Zombie`s named `"💰 Loot Goblin"`, `26 HP`, low `1.0` attack dmg, playfully flee/weave with emerald particle trails) 12–22 blocks from online players on safe surface blocks. Each defeated goblin awards **30 Guild Coins** to the killer + **15 Guild Coins** to every other online player, plus shiny vanilla drops (Emeralds, Iron/Gold/Diamonds, Golden Carrots) and a 35% chance for a random Prank Gadget. Remaining goblins poof away cleanly after 90s. |
| `starfall` | **Starfall Meteor Shower** | 60s | Announces `"🌠 A Starfall Meteor Shower is lighting up the sky!"`. Every `8–10` seconds (6–7 meteors total), a streak of `FIREWORK` + `END_ROD` particles arcs down to a safe open surface block 15–35 blocks from a player (ZERO block damage!). Landing triggers a chime, firework burst, and drops a glowing **Starfall Bundle** (15 Guild Coins to whoever picks up / triggers + Diamonds/Amethyst/Iron/XP bottles) highlighted by a 20s sparkle column. |
| `supply_drop` | **Chaos Supply Drop** | 180s | Announces `"📦 A Chaos Supply Drop landed at X:<x> Y:<y> Z:<z>!"` 30–60 blocks from the group's average position on a safe surface block. Spawns an invulnerable glowing `ArmorStand` wearing a `CHEST` with a tall `END_ROD` beam (zero block overwrite!). First player to right-click claims it for the **whole trio**: fireworks + **30 Guild Coins** to every online player + **1 random Prank Gadget** to each player + shared chest loot shower (Ender Pearls, Fireworks, Golden Apples, Enchanted Book). Despawns cleanly after 180s if unclaimed. |
| `bounty_frenzy` | **Bounty Frenzy** | 300s (5m) | Announces `"⚡ BOUNTY FRENZY! All Co-op Bounties award 2x Guild Coins & XP for 5 minutes!"` and displays a golden countdown `ServerBossEvent` (`BossBar`) to all players. While active, `EventManager.isBountyFrenzyActive()` returns `true` so `guild` doubles all bounty coin & XP payouts and fires celebratory fireworks on every bounty completion! |

---

## 8. Commands (`com.trioguild.guild`)

### 8.1 Player Commands (Available to All 3 Friends)
- `/guild` — Opens the **Main Hub GUI**.
- `/guild tome` — Gives you a fresh **Guild Tome** (prevents getting stuck if you misplaced yours).
- `/guild warp <name>` — Teleports to a shared guild warp (tab-completes existing warp names).
- `/guild setwarp <name>` — Saves a shared guild warp at your current position (max 7 shared warps, alphanumeric/underscore names).
- `/guild delwarp <name>` — Removes a shared guild warp.
- `/guild home` — Teleports to your Personal Home warp.
- `/guild sethome` — Sets your Personal Home warp at your current position.
- `/guild role [vanguard|architect|trickster]` — Opens the Roles GUI, or switches directly to the named role (respects 60s cooldown).

### 8.2 Host / Admin Commands (`/guild admin ...`)
**Host Permission Rule (Crucial for Essential Mod!):** Allow execution if `source.hasPermission(2)` **OR** `(source.getPlayer() != null && source.getServer().isSingleplayerOwner(source.getPlayer().getGameProfile()))`. That way, the kid hosting the world in Essential Mod can ALWAYS run `/guild admin` commands even if "Allow Cheats" was off when creating the world!

- `/guild admin event <loot_goblin|starfall|supply_drop|bounty_frenzy|random>` — Trigger a surprise world event immediately.
- `/guild admin coins <player> <add|set> <amount>` — Add or set a player's Guild Coins.
- `/guild admin boss <golem|phantom|ember>` — Gives the executor that boss's Summon Key (or spawns the boss directly with `/guild admin boss spawn <golem|phantom|ember>`).
- `/guild admin reroll` — Immediately rerolls all 3 Co-op Bounties for free.
- `/guild admin gravestone list` — Lists all active gravestones with owner & coordinates.
- `/guild admin gravestone return <player>` — Remotely returns a player's saved gravestone gear directly to their inventory.
- `/guild admin config <eventIntervalMinutes|gravestoneOnAllDeaths|prankCooldownMultiplier> <value>` — Live-updates and saves `config/trioguild.json`.

---

## 9. Cross-Module Integration Contract

Feature workers MUST use these exact IDs so Shop, Altar, Bounties, Gadgets, Bosses, and Events interoperate seamlessly:

| Category | Exact `trioguild_id` Constants |
| :--- | :--- |
| Hub Item | `trioguild:guild_tome` |
| Mythic Relics | `trioguild:relic_grapple_hook`, `trioguild:relic_wind_dash`, `trioguild:relic_vein_breaker`, `trioguild:relic_loot_magnet`, `trioguild:relic_decoy_totem`, `trioguild:relic_gravity_slam` |
| Prank Gadgets | `trioguild:prank_fake_creeper`, `trioguild:prank_swap_rod`, `trioguild:prank_chicken_egg`, `trioguild:prank_slippery_boots`, `trioguild:prank_flower_tnt`, `trioguild:prank_mystery_box` |
| Boss Summon Keys | `trioguild:boss_key_golem`, `trioguild:boss_key_phantom`, `trioguild:boss_key_ember` |

### Shared Callback Bridges
- `BountyManager.recordProgress(MinecraftServer server, BountyType type, int amount, @Nullable ServerPlayer actor)` — Called by `guild` listeners, `bosses` (on boss defeat -> `BountyType.BOSS`), and `gadgets` (on prank trigger -> `BountyType.PRANK`).
- `EventManager.isBountyFrenzyActive()` — Queried by `BountyManager` and the Co-op Bounties GUI.
- `BossManager.isAnyBossActiveNear(ServerLevel level, Vec3 pos, double radius)` — Queried by `GravestoneManager` and `EventManager`.
- `GadgetItems.createById(String id)` / `BossItems.createKeyById(String id)` — Called by the Shop GUI and Mystery Prank Box / Boss / Event loot tables to instantiate properly tagged items.
