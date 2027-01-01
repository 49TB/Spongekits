# SpongeKits

A standalone virtual and physical coin economy plugin for **Paper 1.21.11** (Java 21). SpongeKits
needs no Vault and no other economy plugin: player balances are stored in a flat YAML file, coins
can be withdrawn as tagged items and deposited back, players can spend coins in a configurable
shop, and every player kill in PvP pays the killer **+1 coin**. It also tracks persistent `kills`,
`deaths`, `baltop` and `playtime` stats, with an animated leaderboard GUI and a
packet-personalized 3D leaderboard hologram for every stat. A `/sponge ranks` menu shows the four
server ranks and their perks and opens the store link on click. A lag-free mine regeneration
system (`/sponge mine ...`) lets admins select cuboidal mines with a wand, fill them with weighted
block compositions, require a permission for each mine (`sponge.mine.<name>`) and reset them on a
flexible timer without TPS drops. A complete **Duel System** (`/duel ...`) adds configurable
duel menus, Paper dialog match-length sliders, clickable requests with inventory previews, a
configurable preparation phase with an on-screen countdown and own-inventory sorting, multi-arena
snapshot restoration with full non-player entity cleanup, round-based fights with Totem of Undying
support, between-round inventory clearing and refilling, persistent ELO and ranked tiers, a
zero-lag spectator-anchored 2D post-match results HUD built from BlockDisplay, ItemDisplay and
TextDisplay geometry, faster ELO gains with tighter rank tiers, `/sponge admin test
<win|lose>` to preview that HUD, `/duel stats` and Keep Inventory / ReKit inventory rules. Every player-facing text is editable in `config.yml`.
When PlaceholderAPI is installed, SpongeKits also provides `%sponge_...%` placeholders for player
stats, ranks, the top 100, mine countdowns and duel ELO, rank and duel record.

## Features

- **Virtual balance** for every player, stored by UUID, with the last known player name cached so
  `/sponge bal <player>` also works for offline players who have joined before.
- **PvP kill reward**: when a player is killed by another player, the killer receives **+1 coin**
  with a chat message and an action bar confirmation, and the kill and death are added to their
  persistent stats.
- **Persistent stats** (`kills`, `deaths`, `baltop`, `playtime`): stored per player UUID next to
  the balance. Kills count PvP kills only, deaths count every death, and playtime syncs with the
  vanilla play-time statistic on join and quit and is flushed every 60 seconds, so existing
  players keep their history. Values display as `2,324`, `1.27T`, `467.21B`, `757h`, `45m` or
  `42s`.
- **Bank GUI** (`/sponge bank`): live balance display, withdraw and deposit buttons, all protected
  against item theft and duplication.
- **Player payments** (`/sponge pay <player> <amount>`): send virtual coins to an online or
  previously joined offline player in one atomic step. Amounts accept shorthand such as
  `10k`, `1.5m`, `2b` and `1t`, and comma numbers such as `1,000`.
- **Flexible number formatting**: display numbers in `SHORT` mode (`1.5K`, `250K`, `9.96B`,
  `1.2T`) or `COMMAS` mode (`1,500`, `250,000`, `9,960,000,000`), with optional per-place
  overrides for balances and the leaderboard. The number suffixes (`K`, `M`, `B`, `T`) and
  playtime suffixes (`h`, `m`, `s`) are editable in `config.yml`.
- **Full config (`config.yml`)**: every player-facing text is editable: every message, prefix,
  help line, usage line, error reason, GUI title, item name, lore line, button status, stat theme
  color, hologram header, entry, footer and rank symbol, rank perk list, click message and number
  setting. MiniMessage tags, legacy `&` codes and `&#RRGGBB` hex colors all work. Run
  `/sponge reload` to apply edits without restarting the server.
- **Rank Info GUI** (`/sponge ranks`): a 3-row menu with the Iron, Gold, Diamond and Sponge rank
  items (materials, glint, names, perk lore and colors from `config.yml`), `/BUY` filler panes,
  and a clickable store link that opens `https://spongekits.net` in the browser.
- **Mine regeneration system** (`/sponge mine ...`): select a cuboid with the tagged Mine Wand,
  set a block composition by percentage (for example `coal_ore 99 diamond_ore 1`), set a reset
  timer (`10s`, `5m`, `1h30m`, ...), and let the mine refill itself. Weighted blocks are generated
  asynchronously and placed in configurable per-tick batches with physics off, so large mines
  never freeze the server. Players inside a mine are moved to the top before it resets. Each mine
  can require its own permission node (default `sponge.mine.<name>`), so only players with that
  node (or `sponge.admin` / `sponge.mine.*`) can break blocks there. Each mine can also override
  the reset broadcast toggle, radius and reset messages with `/sponge mine broadcast` or in
  `mines.yml`; the overrides are kept across restarts and `/sponge reload`.
- **Duel System** (`/duel ...`): a 27-slot duel menu with a Settings paper, the target's player
  head (live rank and ELO from the `DuelRankProvider` / `DuelRatingProvider` providers backed by
  persistent duel stats, plus ping), a First to N clock that opens Paper 1.21.11's native dialog
  with a 1-15 number-range slider, and CANCEL/CONFIRM glass buttons. Players send clickable duel
  requests (with `[View Their Inventory]` and `[ACCEPT]`), preview each other's 45-slot read-only
  inventory, see a live on-screen 10-second preparation countdown while they can sort their own
  inventory, fight best-of-`2N-1` rounds in a named arena (Totems of Undying pop naturally), and
  are restored to their saved original locations at the end. Between rounds and at match end
  every non-player entity inside the arena plus a 2-block margin is removed and container
  inventories are cleared before blocks are restored. Completed matches update a persistent ELO
  rating (standard Elo formula with configurable K-factor, win/loss clamps and floor; default
  wins grant +25 to +45 ELO, losses deduct -12 to -18 ELO and tiers are 100 ELO apart), duel
  wins, losses and win streaks, show each player a zero-lag spectator-anchored 2D results card
  (thin BlockDisplay border around an opaque
  dark inner card, a top-center ItemDisplay rank badge overlapping the top edge, a bold
  uppercase themed rank title, a large white ELO number with a smaller green/red delta to its
  right, a physical BlockDisplay progress bar anchored to the left and TextDisplay rank labels
  under both bar ends) with rank, ELO change and an animated progress bar toward the next
  tier, and can be checked with `/duel stats [player]`. Inventories are cleared immediately on a
  round kill, refilled at the next round (ReKit) or restored from the end-of-round snapshot, and
  `/sponge admin test <win|lose>` previews the results HUD at any time. Keep Inventory, Building
  and ReKit are enforced for every round and at match end. All duel texts live in the `duels.*`
  section of `config.yml`.
- **Permissions for LuckPerms**: every permission is declared in `plugin.yml` (`sponge.admin`,
  `sponge.use`, `sponge.bank`, `sponge.bal`, `sponge.pay`, `sponge.baltop`, `sponge.shop`,
  `sponge.ranks`, `sponge.duel` and `sponge.mine.*`), and every mine's permission node (default
  `sponge.mine.<name>`, or the custom node set with `/sponge mine permission`) is registered
  with Bukkit's permission manager while the mine exists. LuckPerms, `/lp tree` and
  `/lp user <user> permission set sponge.` tab completion show all of them.
- **Animated leaderboard GUIs** (`/sponge leaderboard <kills|deaths|baltop|playtime>`, with
  `/sponge baltop` as an alias): a paginated chest menu with ranked player heads, a short pop-in
  animation, page arrows and sound effects, themed per stat.
- **Personalized 3D leaderboard holograms** (`/sponge leaderboard hologram ...`): transparent
  `TextDisplay` holograms showing the top 10 in the stat's theme style, with a private bottom line
  (`Your Kills: 635`) rendered per viewer through per-player entity visibility, automatic refresh
  and full management commands (`summon`, `move`, `tphere`, `scale`, `remove`, `list`).
- **Configurable shop** (`/sponge shop`): a paginated chest menu with six categories (armor,
  tools and weapons, misc, potions, enchanted books and crate keys) loaded from `shop.yml`.
  Players can sort their own inventory while the shop is open. Items that do not fit are dropped
  at the player's feet and locked to the buyer for 10 seconds. A live balance item sits in the
  bottom bar of every shop menu.
- **Physical coins**: withdrawn coins are `GOLD_NUGGET` items with a custom name, lore and a hidden
  persistent data tag. Only items carrying that exact tag count as coins.
- **Anti-dupe protections**: the GUI cancels every click and drag, transactions are atomic, and
  coins cannot be turned into gold ingots or gold blocks in crafting tables or crafters, nor
  renamed or combined in anvils.
- **Safe storage**: asynchronous saves on a single background thread, atomic file replacement and a
  final synchronous save on shutdown. Holograms live in `holograms.yml`, mines in `mines.yml` and
duel arenas in `arenas.yml`; restarts and chunk reloads never duplicate or lose them.
- **PlaceholderAPI (optional)**: when PlaceholderAPI is installed, SpongeKits registers the `sponge`
  expansion for online and offline players. It provides balance, kills, deaths, KDR, playtime,
  leaderboard ranks, the top 100 of every stat and duel ELO, rank, wins, losses, streak and tier
  progress (`%sponge_duel_...%`). The plugin starts and runs normally without PlaceholderAPI.

## Download

- **Direct jar (recommended):** open the [v2.2.2 release](https://github.com/49TB/Spongekits/releases/tag/v2.2.2)
  and download `SpongeKits-2.2.2.jar`. The release asset is the plain jar file, not a zip archive.
- **Actions artifact:** every push to `main` also uploads the jar as the `SpongeKits` artifact on
  the workflow run. GitHub always wraps artifacts in a `.zip`, and some browsers or antivirus
  tools flag that zip. If that happens, use the release asset instead.

## Requirements

- Paper **1.21.11** (also works on forks that provide the same API)
- Java **21**
- Optional: PlaceholderAPI **2.11.6** for `%sponge_...%` placeholders (`softdepend`; not needed for
  any other feature)

## Commands

| Command | Description | Permission |
| --- | --- | --- |
| `/sponge` | Shows the help page. | `sponge.use` or `sponge.admin` |
| `/sponge bank` | Opens the Sponge Bank menu. | `sponge.bank` |
| `/sponge bal` | Shows your own coin balance. | `sponge.bal` |
| `/sponge bal <player>` | Shows another player's balance (online or previously joined offline players). | `sponge.bal` |
| `/sponge pay <player> <amount>` | Sends virtual coins to another player. | `sponge.pay` |
| `/sponge baltop` | Alias for `/sponge leaderboard baltop`. | `sponge.baltop` |
| `/sponge leaderboard <kills\|deaths\|baltop\|playtime>` | Opens the animated leaderboard menu for a stat. | `sponge.baltop` |
| `/sponge ranks` | Opens the Rank Info menu with the four rank items and the store link. | `sponge.ranks` |
| `/sponge leaderboard hologram summon <stat> [id]` | Summons a hologram at your position (`<stat>_1`, `<stat>_2`, ... when no ID is given). | `sponge.admin` |
| `/sponge leaderboard hologram move <id> [x y z]` | Moves a hologram to your position, or to coordinates (`~` offsets are relative to you). | `sponge.admin` |
| `/sponge leaderboard hologram tphere <id>` | Moves a hologram to your current position. | `sponge.admin` |
| `/sponge leaderboard hologram scale <id> <size>` | Sets the hologram scale (`0.2` to `5.0` by default). | `sponge.admin` |
| `/sponge leaderboard hologram remove <id>` | Removes a hologram from the world and from `holograms.yml`. | `sponge.admin` |
| `/sponge leaderboard hologram list` | Lists all holograms with clickable `[Teleport]`, `[Move Here]` and `[Remove]` buttons. | `sponge.admin` |
| `/sponge shop` | Opens the Sponge shop menu. | `sponge.shop` |
| `/sponge mine wand` | Gives you the `WOODEN_HOE` Mine Wand tagged `sponge_mine_wand`. Left-click sets position 1, right-click sets position 2. | `sponge.admin` |
| `/sponge mine create <name>` | Saves the selected cuboid as a new mine in `mines.yml`. | `sponge.admin` |
| `/sponge mine set <name> <block> <percent> ...` | Sets the block composition (percentages must add up to 100) and starts the initial fill. | `sponge.admin` |
| `/sponge mine timer <name> <time>` | Sets the reset interval (`30s`, `5m`, `1h30m`, ...) and restarts the countdown. | `sponge.admin` |
| `/sponge mine reset <name>` | Smoothly regenerates the mine now and restarts its countdown. | `sponge.admin` |
| `/sponge mine permission <name> [permission\|none]` | Shows or changes the permission required to mine in a mine (`none` lets everyone mine there). | `sponge.admin` |
| `/sponge mine broadcast <name> [broadcast-reset\|reset-radius\|reset-broadcast\|reset-manual\|reset-actionbar] [value\|inherit]` | Shows or changes a mine's `broadcast-reset`, `reset-radius` and reset message overrides (`inherit` removes one override). | `sponge.admin` |
| `/sponge mine broadcast <name> reset` | Removes every broadcast override of the mine. | `sponge.admin` |
| `/sponge mine delete <name>` | Stops the timer and deletes the mine (`remove` is an alias). | `sponge.admin` |
| `/sponge mine list` | Lists every mine with world, blocks, interval, countdown, fill and required permission. | `sponge.admin` |
| `/sponge give <player> <amount>` | Adds coins to a player's balance (admin helper). | `sponge.admin` |
| `/sponge set <player> <amount>` | Sets a player's balance exactly (admin helper). `0` is allowed. | `sponge.admin` |
| `/duel <player>` | Opens the 27-slot duel configuration menu for an online player. | `sponge.duel` |
| `/duel accept <challenger> [token]` | Accepts a pending duel request (the clickable `[ACCEPT]` button includes the private token). | `sponge.duel` |
| `/duel cancel [token]` | Cancels your active duel preparation (also a clickable button). | `sponge.duel` |
| `/duel preview <player> [token]` | Opens the read-only 45-slot inventory preview of an active request partner or duel opponent. | `sponge.duel` |
| `/duel stats [player]` | Shows your own or another known player's rank, ELO, tier progress, wins, losses, win streak and best streak. | `sponge.duel` |
| `/duel admin setpos1 [arena]` | Sets arena region position 1 at your target block (or your position); default arena `default`. | `sponge.admin` |
| `/duel admin setpos2 [arena]` | Sets arena region position 2 at your target block (or your position). | `sponge.admin` |
| `/duel admin setspawn1 [arena]` | Sets arena spawn 1 at your position, including yaw and pitch. | `sponge.admin` |
| `/duel admin setspawn2 [arena]` | Sets arena spawn 2 at your position, including yaw and pitch. | `sponge.admin` |
| `/duel admin info [arena]` | Shows the arena region, spawns, volume and validation status. | `sponge.admin` |
| `/duel admin reload` | Reloads `arenas.yml`. | `sponge.admin` |
| `/duel admin test <win|lose>` | Previews the camera-locked 2D results HUD with your real rank and a simulated `+32` (win) or `-15` (lose) ELO change. Saved stats are not changed. | `sponge.admin` |
| `/sponge admin test <win|lose>` | Same camera-locked results HUD preview under `/sponge admin`. | `sponge.admin` |
| `/sponge duel <setpos1\|setpos2\|setspawn1\|setspawn2\|info\|reload\|test> [arena]` | Same duel arena admin commands under `/sponge`. | `sponge.admin` |
| `/sponge reload` | Reloads `config.yml`, `shop.yml`, `holograms.yml`, `mines.yml` and `arenas.yml` live without a restart. | `sponge.admin` |

Amount arguments accept plain numbers (`1000`), comma numbers (`1,000`), and case-insensitive
suffixes: `k` = thousand, `m` = million, `b` = billion, `t` = trillion (`10k`, `1.5m`, `2b`,
`9.96b`, `1t`). Negative numbers, `NaN`, `Infinity`, overflow and non-zero values under 1 coin
(such as `0.5`) are rejected. Fractional remainders are truncated.

Tab completion suggests subcommands, known player names, amount examples (`100`, `1k`, `10k`,
`100k`, `1m`), the four leaderboard stats, hologram actions, existing hologram IDs, mine
subcommands, existing mine names, placeable block names (for example `coal_ore`, `diamond_ore`,
`stone` plus aliases such as `coal` and `diamond`), percentage examples, common time formats
(`30s`, `5m`, `10m`, `1h`, ...), mine permission nodes (`none`, the mine's current node and
`sponge.mine.<name>`), and broadcast settings with `true`/`false`/`inherit` or radius examples
according to the sender's permissions.

### Permissions

All static permissions are declared in `plugin.yml`, so LuckPerms, `/lp tree` and
`/lp user <user> permission set sponge.` tab completion find them right away.
Each loaded mine also registers its own permission node with Bukkit's `PluginManager`, so
individual mine nodes such as `sponge.mine.coalmine` appear in the same places.

| Permission | Default | Description |
| --- | --- | --- |
| `sponge.admin` | Operators (`op`) | Full admin access to all Sponge commands: `/sponge give`, `/sponge set`, `/sponge reload`, `/sponge leaderboard hologram`, `/sponge mine`, `/sponge duel`, `/sponge admin test <win|lose>` and `/sponge duel` (also `/duel admin ...`, including `/duel admin test <win|lose>`). Includes `sponge.use`. Also allows mining in every mine. |
| `sponge.use` | Everyone (`true`) | Access to basic Sponge commands. Includes `sponge.bank`, `sponge.bal`, `sponge.pay`, `sponge.baltop`, `sponge.shop` and `sponge.ranks`. |
| `sponge.bank` | Everyone (`true`) | Access to `/sponge bank`. |
| `sponge.bal` | Everyone (`true`) | Access to `/sponge bal`. |
| `sponge.pay` | Everyone (`true`) | Access to `/sponge pay`. |
| `sponge.baltop` | Everyone (`true`) | Access to `/sponge baltop` and `/sponge leaderboard`. |
| `sponge.shop` | Everyone (`true`) | Access to `/sponge shop`. |
| `sponge.ranks` | Everyone (`true`) | Access to `/sponge ranks`. |
| `sponge.duel` | Everyone (`true`) | Access to `/duel <player>`, `/duel accept`, `/duel cancel`, `/duel preview` and `/duel stats`. Admin arena setup uses `sponge.admin`. |
| `sponge.mine.*` | Operators (`op`) | Access to mine in all Sponge mines. |
| `sponge.mine.<name>` | Not set (`false`) | Break blocks inside mine `<name>` (for example `sponge.mine.default` or `sponge.mine.vip`). Registered at runtime for every loaded mine. |

Each mine's node is registered as
`Permission(node, "Allows mining in mine <name>", PermissionDefault.FALSE)` and attached as a
child of `sponge.mine.*`. The node is registered when the plugin starts and on `/sponge reload`,
and immediately when `/sponge mine create` or `/sponge mine permission` runs. It is removed with
`/sponge mine delete` or when the mine changes to another node, unless another mine still uses
it. Nodes declared in `plugin.yml` or registered by other plugins are never removed. Wildcard
nodes that contain `*` (such as `sponge.mine.*`) are grants instead of single mine nodes; they
stay declared in `plugin.yml` and are not registered per mine. Grant
`sponge.mine.<name>=true` (or a custom node) with your permission plugin to let a player mine
there; `sponge.admin` and `sponge.mine.*` always allow mining in every mine.

## Bank GUI

Run `/sponge bank` to open a chest-style menu:

```
Row 1:  [ ] [ ] [ ] [ ] [Balance] [ ] [ ] [ ] [ ]
Row 2:  [W1] [W10] [W64] [WMax] [ | ] [D1] [D10] [D64] [DMax]
Row 3:  [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ] [ ]
```

- **Balance item** (Nether Star): shows your virtual balance and how many physical coins you are
  carrying. It refreshes after every click and on a short timer, so kill rewards and picked-up
  coins show up without reopening the menu.
- **Withdraw 1 / 10 / 64 / Max**: deducts virtual coins and gives you tagged physical coin items.
  **Withdraw Max** gives out as many coins as both your balance and your free inventory space
  allow; nothing is ever dropped on the ground or voided. Only the 36 storage slots are used, and
  existing coin stacks are topped up first.
- **Deposit 1 / 10 / 64 / Max**: counts valid tagged coins in your inventory (including the
  offhand), removes them and credits your virtual balance. **Deposit Max** deposits every valid
  coin you carry; items that only look like coins are ignored and left untouched.
- Button tooltips show the current outcome (green when an action is possible, red with the reason
  when it is not), and every action is confirmed through the action bar.

## Pay

`/sponge pay <player> <amount>` sends virtual coins to another player:

- Only players can use it, and the target can be any online player or any player who has joined
  the server before (the same lookup as `/sponge bal <player>`).
- Paying yourself, unknown players, invalid amounts (including `NaN`, `Infinity`, overflow,
  zero, negatives and sub-1 decimals like `0.5`), and amounts above your balance are rejected
  with a clear message.
- The coins leave your balance and reach the target's balance in one atomic step, and both sides
  are saved asynchronously. The sender always gets a confirmation with the new balance; an online
  target also gets a message about the coins they received.

## Stats

SpongeKits tracks four stats per player UUID in `balances.yml`, next to the balance:

- **baltop:** the virtual coin balance, shown with the configured number format (`SHORT`: `1.27T`,
  `467.21B`; or `COMMAS`).
- **kills:** PvP kills, shown with commas (`2,324`). A kill counts only when another player lands
  it (`killer != null` and `killer != victim`); mob kills, suicides and environmental deaths add
  no kill.
- **deaths:** every death of the player, shown with commas (`412`), including PvP, mob and
  environmental deaths.
- **playtime:** active playtime in seconds, shown as `757h` for an hour or more, `45m` below an
  hour and `42s` below a minute (the `h`, `m` and `s` suffixes come from `suffixes.playtime` in
  `config.yml`). On join the stored value is raised to the vanilla play-time
  statistic (`Statistic.PLAY_ONE_MINUTE`) when that is higher, so players who played before stat
  tracking keep their history. Live values follow the session's vanilla tick baseline; playtime
  is flushed every 60 seconds while online, on quit and on shutdown, so no ticks are lost.

Every player who has joined has an account and a stat entry, including zero values. Accounts from
older versions (`version: 1` in `balances.yml`) load with zero kills, deaths and playtime and are
saved as version 2 on the next save.

## Leaderboard GUIs

Run `/sponge leaderboard <kills|deaths|baltop|playtime>` to open a 6-row (54-slot) leaderboard
menu; `/sponge baltop` is an alias for `/sponge leaderboard baltop`.

```
Row 1-5: [Head #1 ] [Head #2 ] ... [Head #45]
Row 6:   [Prev] [ ] [ ] [ ] [Page X / Y] [ ] [ ] [ ] [Next]
```

Default titles and theme colors (all set in `leaderboard-stats` and `leaderboard-gui`):

| Stat | GUI title | Theme |
| --- | --- | --- |
| `baltop` | `<green>Top Balance` | green |
| `kills` | `<red>Top Player Kills` | red |
| `deaths` | `<dark_red>Top Deaths` | dark red |
| `playtime` | `<aqua>Top Playtime` | aqua |

Every `gui-title` supports `{page}`, `{max_page}`, `{total_pages}`, `{player}`, `{stat}`,
`{stat_label}`, `{your_label}` and `{stat_color}`, so for example `<green>Top Balance {page}/{max_page}`
works.

- **Ranked heads (slots 0-44):** the top 45 players per page, sorted from the highest value to the
  lowest; equal values are sorted by name. Page 1 shows ranks `#1` to `#45`, page 2 shows `#46` to
  `#90`, and so on. Each head shows `<white><PlayerName> <gray>(#<Rank>)` and a lore line
  `<gray><StatLabel>: <StatColor><FormattedValue>`, for example `Kills: 2,324` or `Playtime: 757h`.
- **Fill animation:** heads fade in one at a time, one head every
  `leaderboard-gui.animation.ticks-per-head` ticks (default `2`, so one head every 0.1 seconds and
  about 4.5 seconds for a full 45-head page). Each head plays `leaderboard-gui.animation.sound`
  (default `ENTITY_ITEM_PICKUP` or a sound key such as `entity.item.pickup`) at `volume` `0.35`,
  with the pitch rising from `start-pitch` `0.8` for the first head to `end-pitch` `1.6` for the
  last head. Set `enabled: false` to show every head at once without a sound. `ticks-per-head` is
  clamped to 1-200, volume to 0.0-1.0 and both pitches to 0.5-2.0; an unknown sound name falls
  back to `ENTITY_ITEM_PICKUP` with a console warning. The animation task is cancelled immediately
  when the menu closes or the page changes, so sounds never continue after the menu is closed.
- **Navigation bar (slots 45-53, drawn at once):** slot 45 is a **Previous Page** arrow when
  `page > 1`, slot 49 is the **Page X / Y** info item, and slot 53 is a **Next Page** arrow when
  more ranked players exist. The info item also shows `Showing ranks <first> to <last>.` and
  `Sorted by <StatLabel>, highest first.` Turning a page plays the book page-turn sound and starts
  the fill animation for the new page.
- **Skins without lag:** online players use their current profile. For offline players a profile
  is created with `Bukkit.createProfile(uuid, name)` and updated asynchronously with `.update()`,
  then cached, so opening the menu never blocks the server thread. A head is redrawn as soon as
  its profile finishes loading.
- **Caching:** a sorted leaderboard is cached for 7 seconds (1 second for playtime) and rebuilt
  after any stat change, so repeated or spammed leaderboard commands stay cheap.
- **Protection:** like the bank, each menu uses its own `InventoryHolder`; every click and drag is
  cancelled. Only a plain left or right click on an available page arrow turns the page.
- **Empty fallback:** every player who joins has an account, so a page normally always has at
  least one entry. As a safety fallback, if a leaderboard page ever has no ranked players, the
  center of the top area (slot 22) shows the `leaderboard-gui.empty` item (default: `PAPER`
  named `No data`), and the page info uses `leaderboard-gui.page-info.empty-rank-summary`.
- **All text editable:** the title (per stat), head name and lore (`{player}`, `{rank}`,
  `{value}`, `{raw_value}`, `{stat}`, `{stat_label}`, `{stat_color}`), `Next Page`, `Previous
  Page`, the page info item and its rank summary lines all come from `leaderboard-gui` and
  `leaderboard-stats` in `config.yml`, and `/sponge reload` rebuilds open menus with the new
  texts.
- Zero values are included: every player who has joined the server has an account and appears on
  every leaderboard, ranked below players with higher values.

## Leaderboard Holograms

Admins (`sponge.admin`) can place 3D leaderboard boards with
`/sponge leaderboard hologram summon <stat> [id]`. With the default config a hologram looks like
this (Alice is viewing it):

```
Top Balance
LEADERBOARD

① RichOne | 1.27T
② MidTwo | 467.21B
...
⑩ ---

Your Money: 5
```

- **Rendering:** every hologram is a transparent `TextDisplay` with no background box (background
  alpha `0`), a drop shadow, alignment `center` and line width `200` pixels. By default text uses
  billboard mode `VERTICAL` (turns left and right to face the viewer and stays upright); `CENTER`,
  `FIXED` and `HORIZONTAL` are also available. The configured scale is applied with the display's
  transformation.
- **Header:** line 1 is the bold stat title (`leaderboard-stats.<stat>.hologram-title`), line 2 is
  the subtitle (`<white>LEADERBOARD`), line 3 is blank. Every title, color, rank symbol, line
  format and the `Your ...` text can be changed in `config.yml`.
- **Top entries:** up to 10 ranked players (`leaderboard-hologram.top-entries`), each line built
  from `entry-format` with circled rank symbols `①` to `⑩` in the stat's theme color, the player
  name in white and the value in the theme color. Ranks without a player use `empty-entry-format`
  (`---`).
- **Personal bottom line:** after a blank spacer line, `your-line-format` shows the viewer's own
  stat (`Your Money: 5`, `Your Kills: 635`, `Your Playtime: 266h`, `Your Deaths: 12`).
  `leaderboard-stats.<stat>.your-label` sets the per-stat word for `{your_label}`, and
  `leaderboard-stats.<stat>.hologram-your-line` is an optional full footer format for one stat
  (empty by default, which uses the shared `your-line-format`). Both apply live on `/sponge reload`.
- **One hologram, many views:** for every online viewer in the hologram's world the plugin spawns
  a private, non-persistent `TextDisplay` at the hologram location. It is hidden from everyone by
  default (`setVisibleByDefault(false)`) and shown only to its viewer with `Player#showEntity`, so
  all players in front of the same hologram read the same top list with their own personal bottom
  line. Displays carry the persistent data tags `spongekits:leaderboard_hologram_id` and
  `spongekits:leaderboard_hologram_viewer`.
- **Automatic refresh:** text is rebuilt every `update-interval-seconds` (default `5`, range
  1-300) and on `/sponge reload`. A refresh also restores missing displays and re-syncs viewers.
- **Chunk handling and restarts:** `holograms.yml` is the single source of truth. A viewer's
  display exists only while the viewer is online in the hologram's world and the hologram's chunk
  is loaded. When the chunk unloads, the views are dropped so the chunk can unload normally; when
  it loads again, or when a player joins or teleports in, exactly one view per viewer is spawned.
  Leftover displays are removed on startup and non-persistent displays never survive a restart, so
  restarts and chunk reloads never duplicate or lose a hologram.
- **Summon:** `/sponge leaderboard hologram summon <stat> [id]` places the hologram at the admin's
  exact position with pitch `0` and the yaw snapped to the nearest 45 degrees so the text faces
  the admin, at scale `1.0`. Without an ID it uses `<stat>_1`, `<stat>_2`, ... (the first free
  number). IDs are 1 to 32 letters, numbers, underscores or dashes (`[a-z0-9_-]`) and are stored
  in lowercase.
- **Move:** `/sponge leaderboard hologram move <id>` and `tphere <id>` move the hologram to your
  exact position and turn it to face you. `move <id> <x> <y> <z>` moves it within its current
  world; coordinates starting with `~` are offsets from your position (the console must use
  absolute numbers).
- **Scale:** `/sponge leaderboard hologram scale <id> <size>` sets the scale from `0.2` to `5.0`
  (configurable with `min-scale` and `max-scale`) and updates the live display immediately.
- **Remove:** `/sponge leaderboard hologram remove <id>` deletes the live displays and the
  `holograms.yml` entry.
- **List:** `/sponge leaderboard hologram list` shows a header and one line per hologram with ID,
  stat, world, coordinates, scale, and clickable `[Teleport]`, `[Move Here]` and `[Remove]`
  buttons. `[Teleport]` runs the hidden `teleport <id>` command, which teleports you to the
  hologram and reports when its world is not loaded; `[Move Here]` runs `tphere <id>`;
  `[Remove]` runs `remove <id>`. Button labels and hover lines are configurable.
- **Reload:** `/sponge reload` re-reads `config.yml` and `holograms.yml` and rebuilds every
  display. If `holograms.yml` cannot be read, the reload reports failure and the previously loaded
  holograms stay active in memory.

## PlaceholderAPI

[PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/) is an optional
soft-dependency. Install `PlaceholderAPI.jar` in the server's `plugins/` folder, start the server
and SpongeKits registers its expansion automatically. Without PlaceholderAPI the plugin enables
and works normally. SpongeKits is compiled against PlaceholderAPI `2.11.6` (`compileOnly`); the jar
does not bundle PlaceholderAPI.

- **Identifier:** `sponge` (for example `%sponge_bal%`).
- **Persistent:** the expansion uses `persist() = true`, so `/papi reload` never unregisters it.
  `/sponge reload` checks the expansion again and registers it again if needed, and picks up new
  `config.yml` fallback texts immediately.
- **Online and offline players:** every placeholder works for `Player` and `OfflinePlayer`
  requests. Offline players are looked up by UUID in `balances.yml`; a player without an account
  gets zero values and the unranked rank text.

### Player placeholders

| Placeholder | Example | Description |
| --- | --- | --- |
| `%sponge_bal%` | `23.4B` or `1,250` | Balance in the configured display format (`number-format.balance-mode`). |
| `%sponge_bal_short%` | `23.4B` | Balance forced into compact `SHORT` format with `short-decimals`. |
| `%sponge_bal_commas%` | `23,400,000,000` | Balance forced to thousands separators. |
| `%sponge_bal_raw%` | `23400000000` | Exact balance number without separators. |
| `%sponge_kills%` | `2,324` | PvP kills with commas. |
| `%sponge_kills_raw%` | `2324` | Raw kill count. |
| `%sponge_deaths%` | `412` | Deaths with commas. |
| `%sponge_deaths_raw%` | `412` | Raw death count. |
| `%sponge_kdr%` | `5.64` | Kills divided by deaths, rounded to 2 decimals. |
| `%sponge_playtime%` | `266h`, `45m`, `42s` | Formatted playtime (hours, minutes or seconds). |
| `%sponge_playtime_hours%` | `266` | Total playtime in whole hours. |
| `%sponge_playtime_seconds%` | `957600` | Total playtime in raw seconds. |

`%sponge_kdr%` never divides by zero: with `0` deaths every kill counts as one point, so `5` kills
and `0` deaths give `5.00`, and `0` kills with `0` deaths give `0.00`. `kills`, `deaths` and
playtime include live values while the player is online.

### Duel placeholders

Duel placeholders work for online and offline players. A player without stored duel data gets
the configured starting ELO (`1000` by default), the tier for that ELO and zero wins, losses and
streaks.

| Placeholder | Example | Description |
| --- | --- | --- |
| `%sponge_duel_elo%` | `1031` | Raw ELO number. |
| `%sponge_duel_elo_formatted%` | `1,031` | ELO with thousands separators. |
| `%sponge_duel_rank%` | `<gray>Silver` | Rank tier display text with its configured MiniMessage formatting (for chat/scoreboard parsers that read MiniMessage). |
| `%sponge_duel_rank_plain%` | `Silver` | Rank tier name without formatting. |
| `%sponge_duel_rank_id%` | `silver` | Rank tier config id. |
| `%sponge_duel_wins%` | `12` | Duel wins. |
| `%sponge_duel_losses%` | `7` | Duel losses. |
| `%sponge_duel_streak%` | `3` | Current win streak. |
| `%sponge_duel_best_streak%` | `9` | Best win streak. |
| `%sponge_duel_percent%` | `16` | Progress from the current tier minimum toward the next tier minimum (`0` to `100`). |

Unknown duel placeholder names are left unchanged by PlaceholderAPI, like every other unknown
`%sponge_...%` placeholder.

### Rank placeholders

| Placeholder | Description |
| --- | --- |
| `%sponge_rank_baltop%` | Player's rank on the balance leaderboard. |
| `%sponge_rank_kills%` | Player's rank on the kills leaderboard. |
| `%sponge_rank_deaths%` | Player's rank on the deaths leaderboard. |
| `%sponge_rank_playtime%` | Player's rank on the playtime leaderboard. |

Ranks start at `1`. A player with an account always has a rank (zero values are ranked last). A
player without an account, or a request without a player, returns `placeholders.unranked`
(default `-`). Ranks use the same cached leaderboard as the GUIs, so scoreboard lookups are cheap.

### Top leaderboard placeholders

`<stat>` is `baltop`, `kills`, `deaths` or `playtime`; `<rank>` is `1` to `100`:

| Placeholder | Example | Description |
| --- | --- | --- |
| `%sponge_top_<stat>_<rank>_name%` | `%sponge_top_baltop_1_name%` -> `LetsHugo` | Name of the player at that rank. |
| `%sponge_top_<stat>_<rank>_value%` | `%sponge_top_kills_1_value%` -> `2,324` | Formatted stat value at that rank. |
| `%sponge_top_<stat>_<rank>_raw%` | `%sponge_top_kills_1_raw%` -> `2324` | Exact stat value at that rank. |

Values use the same formatting as the GUIs and holograms: `baltop` follows
`number-format.baltop-mode`, `kills` and `deaths` use commas, and `playtime` uses the configured
hour, minute or second suffix (`suffixes.playtime`, default `h`, `m`, `s`). `SHORT` number
suffixes come from `suffixes.number` (default `K`, `M`, `B`, `T`). `_raw` values are plain numbers
(`bal`, `kills`, `deaths` or seconds) without separators. Placeholders are case-insensitive.

When a rank is empty the fallbacks from `config.yml` are used: `placeholders.empty-name`
(default `---`) for `_name`, `placeholders.empty-value` (default `---`) for `_value`, and `0` for
`_raw`. Ranks outside `1` to `100`, unknown stats and unknown placeholder names are left
unchanged by PlaceholderAPI.

### Mine placeholders

`<name>` is the lowercase mine name from `/sponge mine create`. Names may contain underscores:
the field is read from the last underscore, so `%sponge_mine_coal_mine_time%` uses the mine
`coal_mine`. Mine placeholders are server-wide and do not depend on the player.

| Placeholder | Example | Description |
| --- | --- | --- |
| `%sponge_mine_<name>_time%` | `04:59` or `1h 12m 30s` | Formatted remaining countdown until the next reset. |
| `%sponge_mine_<name>_seconds%` | `299` | Raw remaining seconds until the next reset (rounded up). |
| `%sponge_mine_<name>_interval%` | `5m` or `1h 30m` | Formatted total reset interval. |
| `%sponge_mine_<name>_percent%` | `99` | Percentage of the mine that is still filled (`0` to `100`). |

- **Formats:** `mines.formats.countdown` (`CLOCK` default: `04:59`, `1:12:30`; or `UNITS`:
  `4m 59s`, `1h 12m 30s`) controls `_time%` and every `{time}` message placeholder.
  `mines.formats.interval` (`UNITS` default: `5m`, `1h 30m`; or `CLOCK`: `05:00`, `1:30:00`)
  controls `_interval%` and every `{interval}` message placeholder. Unit suffixes come from
  `mines.formats.units` (default `d`, `h`, `m`, `s`).
- **No timer:** when a mine has no timer, `_time%` and `_interval%` return
  `mines.placeholders.no-timer` (default `--:--`) and `_seconds%` returns `0`.
- **`_percent%`:** shows how full the mine currently is: `100` right after a reset, dropping as
  players or explosions remove blocks (player block breaks and explosions are counted), rising
  again while a reset places blocks, and `0` for a mine that has no blocks set yet. It is a plain
  number from `0` to `100`, so scoreboards can add their own `%`.
- **Unknown mines:** an unknown mine name (or unknown field) is left unchanged by PlaceholderAPI,
  like every other unknown `%sponge_...%` placeholder.
- `/sponge reload` picks up changed formats and mine timers immediately.

## Physical Coin Item

Withdrawn coins are `GOLD_NUGGET` items. Their name and lore come from `coin-item.name` and
`coin-item.lore` in `config.yml`. The defaults are (no italics, legacy hex colors):

- **Display name:** `ᴄᴏɪɴ` with a gradient from `#FFE090` to `#FFC326`
  (`&#FFE090ᴄ&#FFD66Dᴏ&#FFCD49ɪ&#FFC326ɴ`)
- **Lore line 1:** `| ᴄᴜʀʀᴇɴᴄʏ` in dark gray
- **Lore line 2:** `| 1x ᴄᴏɪɴ` in dark gray, with `1x ᴄᴏɪɴ` in the same gradient
  (`&#FFE0901&#FFDB7Ex &#FFD25Bᴄ&#FFCD49ᴏ&#FFC838ɪ&#FFC326ɴ`)

Every coin also carries a hidden persistent data tag, `spongekits:sponge_coin = 1`. **Only that tag
decides whether an item is a valid coin.** A gold nugget with a copied name and lore (for example
from `/give` or another tool) has no tag and is rejected by the bank.

## Shop GUI

Run `/sponge shop` to open the 4-row main category menu. Six categories sit in a centered grid
with a balance item in the bottom bar: **Armor**, **Tools & Weapons**, **Misc**, **Potions**,
**Enchanted Books** and **Crate Keys**. If you add more than six categories to `shop.yml`, the
main menu shows previous and next page arrows.

Each category opens a 6-row (54-slot) menu:

```
Row 1-5: [Item 1] [Item 2] ... [Item 45]
Row 6:   [Prev] [ ] [ ] [Back] [Balance] [ ] [ ] [ ] [Next]
```

- **Slots 0-44:** shop offers for the current page. Extra offers go onto more pages.
- **Slot 45 (Previous Page):** shown when `page > 1`.
- **Slot 48 (Back to Categories):** returns to the main category menu.
- **Slot 49 (Your Balance):** sunflower showing your current coins. It updates after every
  purchase and on a short timer.
- **Slot 53 (Next Page):** shown when more offers are on the next page.
- **Buying:** left-click or right-click an offer. The plugin checks your balance, takes the coins
  in one atomic step and gives you the item with its configured name, lore, enchantments or potion
  type. Crate key offers run their console command as the console sender with `%playername%`
  replaced by your exact username, and do not give the display icon.
- **Full inventory:** if the bought items do not fit, the leftovers are dropped at your feet.
  Each dropped item is locked to you for **10 seconds**; after that, anyone can pick it up.
- **Player inventory sorting:** while the shop is open, you can click, swap and drag items inside
  your own bottom inventory. Shift-clicks, collect-to-cursor and any drag or click that touches the
  top shop menu are blocked, so your items can never enter shop slots and shop icons can never be
  taken out.
- **Default contents:** maxed diamond and netherite armor and tools, Infinity Flame and Punch
  bows, misc utility items (including the Force Field conduit), 10 drinkable and 10 splash
  potions, all max-level enchanted books sorted by gear type (armor, sword and melee, bow and
  crossbow, mace and trident, tool and universal), and three crate keys.

## Rank Info GUI

Run `/sponge ranks` to open a 3-row (27-slot) menu titled `RANK INFO:` (gold). The layout is:

```
Row 1: [BUY] [BUY] [BUY] [BUY] [BUY]     [BUY] [BUY]     [BUY] [BUY]
Row 2: [BUY] [IRON] [BUY] [GOLD] [BUY]  [DIAMOND] [BUY] [SPONGE] [BUY]
Row 3: [BUY] [BUY] [BUY] [BUY] [BUY]    [BUY] [BUY]     [BUY] [BUY]
```

- **Rank items:** slot `10` is **Iron Rank** (`IRON_INGOT`, white `IRON RANK`), slot `12` is
  **Gold Rank** (`GOLD_INGOT`, gold `GOLD RANK`), slot `14` is **Diamond Rank** (`DIAMOND`,
  aqua `DIAMOND RANK`) and slot `16` is **Sponge Rank** (`SPONGE`, gold gradient
  `ѕᴘᴏɴɢᴇ ʀᴀɴᴋ`). All four use the enchantment glint through Paper's
  `ItemMeta#setEnchantmentGlintOverride(true)` with no enchantment tooltip lines, and no italic
  item text.
- **Perk lore:** every rank item has a gold `PERKS:` header, a blank line and one
  `<white>- <gold><perk>` line per perk: Iron has `AUTOPICKUP`, `/ENDERCHEST` and `/HAT`; Gold
  adds `/ANVIL` and `/WORKBENCH`; Diamond adds `/SMITHINGTABLE`, `/FEED` and `/PLOT TRUST`;
  Sponge adds `/REPAIR`, `/REPAIR ALL`, `/REPAIR ARMOR`, `/KITTYCANNON` and `/PLAYERPARTICLE`.
- **Filler panes:** every other slot holds a `BLACK_STAINED_GLASS_PANE` named `/BUY` (gold, no
  italic).
- **Click action:** clicking any of the four rank items or a `/BUY` pane cancels the click, closes
  the menu, plays the `UI_BUTTON_CLICK` sound and sends a configurable chat message. The message
  has a `ClickEvent.openUrl` action that opens `ranks-gui.store-url`
  (`https://spongekits.net` by default) in the browser and a `HoverEvent.showText` tooltip. Each
  rank item can override the URL with its own `url` value.
- **Protection:** the menu uses its own `InventoryHolder`; every click, shift-click and drag is
  cancelled, so items can never be taken out.
- **All text and items editable:** `ranks-gui` in `config.yml` controls the title, `store-url`,
  `click-message`, `click-message-hover`, the filler `material`, `name` and `lore`, and for each
  of `iron`, `gold`, `diamond` and `sponge` the `slot`, `material`, `glint`, `name`, `lore` and
  optional `url`. The title accepts MiniMessage (`<gold>`, `<gradient>`) and legacy colors
  (`&#RRGGBB`, `&6`). After `/sponge reload`, the title, filler pane and all four rank items are
  read fresh from `config.yml` every time the menu opens, so edits apply the next time
  `/sponge ranks` runs; an open menu is also rebuilt during the reload.

## Mine Regeneration

Admins (`sponge.admin`) can create self-refilling mines under `/sponge mine`.

### 1. Select the mine with the wand

Run `/sponge mine wand` to receive a `WOODEN_HOE` named **Mine Wand** (material, name and lore
come from `mines.wand` in `config.yml`). The item carries the persistent data tag
`sponge_mine_wand`; a normal wooden hoe never selects blocks.

- **Left-click a block** with the wand to set **position 1**. The block is not broken.
- **Right-click a block** with the wand to set **position 2**. Only the main-hand event is
  handled, so one click never selects twice.
- Each click sends a message with the block coordinates, the world and, once both corners are
  set in the same world, the selected volume in blocks.

### 2. Create and fill the mine

```
/sponge mine create coalmine
/sponge mine set coalmine coal_ore 99 diamond_ore 1
/sponge mine timer coalmine 5m
```

- `/sponge mine create <name>` saves the cuboid (`minX, minY, minZ` to `maxX, maxY, maxZ` plus the
  world) to `mines.yml`. Names are 1-32 characters (`a-z`, `0-9`, `_`, `-`) and are stored in
  lowercase. Both corners must be selected in the same world, the name must be new and the volume
  must not exceed `mines.settings.max-volume` (default `1,000,000` blocks). The new mine's
  permission node (`sponge.mine.<name>`) is registered with Bukkit right away, so permission
  plugins such as LuckPerms list it immediately.
- `/sponge mine set <name> <block1> <percent1> [<block2> <percent2> ...]` validates every block
  with `Material.matchMaterial` and requires a real placeable block (`isBlock()` plus an item
  form), so items such as `diamond` or liquids such as `water` are rejected. Convenience aliases
  map `coal`, `diamond`, `iron`, `gold`, `redstone`, `lapis`, `emerald`, `copper` and `quartz` to
  their ore blocks; exact names such as `COAL_ORE`, `DEEPSLATE_DIAMOND_ORE` or `STONE` work too.
  Percentages must be positive numbers and must add up to exactly `100`; decimals such as `99.5`
  and `0.5` are supported. Duplicate block entries are merged. The composition is saved and the
  initial fill starts immediately.
- `/sponge mine timer <name> <time>` sets the reset interval. Times are case-insensitive and use
  `w` (weeks), `d` (days), `h` (hours), `m` (minutes) and `s` (seconds), for example `10s`, `5m`,
  `10m`, `1h`, `1h30m` or `1m30s`; a plain number is read as seconds. The duration must be greater
  than zero (maximum 10 years), and the countdown restarts immediately.
- `/sponge mine reset <name>` starts a reset right away and restarts the countdown.
- `/sponge mine delete <name>` (alias `/sponge mine remove <name>`) stops the timer, cancels a
  running fill and removes the mine from `mines.yml`. Blocks in the world stay as they are.
- `/sponge mine list` lists every mine sorted by name with its world, block composition, reset
  interval, current countdown, fill percentage and required permission.

### 3. Per-mine permissions

Every mine can require a permission node before players may break blocks inside it:

- New mines store `permission: sponge.mine.<name>` in `mines.yml` when `/sponge mine create <name>`
  runs (mine `default` -> `sponge.mine.default`, mine `vip` -> `sponge.mine.vip`). You can edit
  that field in `mines.yml` or change it in game with the command below.
- `/sponge mine permission <name>` shows the node a mine currently requires.
- `/sponge mine permission <name> <permission|none>` sets a new node (`none` removes the
  requirement, so every player can mine there). Input is stored lowercase and may contain
  letters, numbers, `.`, `_`, `-` and `*` (1-64 characters). The change is saved to `mines.yml`
  and confirmed with the `mines.permission-updated` message. The old node is unregistered from
  Bukkit when no other mine uses it, and the new node is registered right away.
- `/sponge mine list` shows the required permission of every mine (the `mines.permission.none-text`
  text, default `none`, when no permission is required).

When a player tries to break a block inside a mine and lacks its permission, `BlockBreakEvent` is
cancelled at the lowest priority, so the block stays intact. The player receives the configured
`mines.no-permission` message with `{mine}` and `{permission}` placeholders (default:
`You do not have permission to mine in {mine}!`). To keep chat quiet when a player keeps holding
left-click, the same player is messaged at most once per `mines.permission.message-cooldown`
seconds (default `3`; `0` sends the message on every attempt). Denied breaks are not counted as
mined blocks, so the `_percent%` placeholder stays correct.

Players with `sponge.admin` or `sponge.mine.*` can always mine in every mine. `sponge.mine.*` is
declared in `plugin.yml` with `default: op`, while every mine's own node is registered with
Bukkit's `PluginManager` while the mine exists: it has the description
`Allows mining in mine <name>`, `PermissionDefault.FALSE` and is a child of `sponge.mine.*`. That
includes custom nodes set with `/sponge mine permission`, so LuckPerms, `/lp tree` and
`/lp user <user> permission set sponge.` tab completion list every loaded mine's node. A
dynamically registered node is removed with `/sponge mine delete` or when the mine changes to
another node, unless another mine still uses it; nodes declared in `plugin.yml` are never
removed. Nodes that contain `*` are wildcard grants and are not registered per mine. In
particular `sponge.mine.default` is intentionally not set to `default: true`, so
your permission plugin (for example LuckPerms) controls who may mine. Grant
`sponge.mine.default=true` to your default group to let players use the `default` mine, or leave
it unset so players without it are blocked. On a server without a permission plugin, operators
can mine everywhere through `sponge.admin`; other players need a permission plugin (for example
LuckPerms) to grant them a node. The dynamically registered nodes are active in memory only and
are created again from `mines.yml` on every startup and `/sponge reload`.

Upgrading from 1.7.1 or older: on startup and on `/sponge reload`, values from the old `mine`
section (plus `mine-no-permission`, `mine-permission-updated` and `usage-text.mine`) are moved
automatically to the new `mines` section and the old keys are removed. Custom values are kept,
new keys such as `mines.reset-radius`, `mines.help` and `mines.list-no-blocks` are added with
their defaults, and the renamed message paths are migrated (`mine.messages.selection-missing` ->
`mines.no-selection`, `mine.messages.selection-world-mismatch` -> `mines.different-worlds`,
`mine.messages.invalid-material` -> `mines.invalid-block`, `mine.messages.invalid-percent` ->
`mines.invalid-percentage`, `mine.messages.composition-set` -> `mines.blocks-set`,
`mine.messages.reset-started` -> `mines.reset-manual`, `mine.reset.broadcast` ->
`mines.reset-broadcast`, `mine.reset.actionbar` -> `mines.reset-actionbar`,
`mine.settings.broadcast-enabled` -> `mines.broadcast-reset`, `mine.messages.list.header` ->
`mines.list-header`, `mine.messages.list.entry` -> `mines.list-entry`, `mine.messages.list.empty`
-> `mines.list-empty` and `mine.messages.list.no-blocks` -> `mines.list-no-blocks`). If you
upgrade from 1.7.0 or older, the migrated `mines.list-entry` text has no `{permission}` yet; add
it if you want the permission shown in `/sponge mine list` (1.7.1 configs already include it).
`mines.help` replaces the old `usage-text.mine` line;
all other `usage-text.mine-*` strings and `help.mine` stay in use.

### 4. Per-mine broadcast controls

Each mine can override the global reset announcement settings from `config.yml`:

- `broadcast-reset`: `true` or `false` sends or suppresses the reset broadcast for this mine.
- `reset-radius`: `0` broadcasts to every online player, a positive number of blocks only to
  players inside or within that many blocks of the mine (positive values are at least `1`).
- `reset-broadcast`, `reset-manual` and `reset-actionbar`: custom message text for this mine.
  They support the same placeholders as the global `mines.*` messages.

Fields that are missing from `mines.yml` use the global `mines.broadcast-reset`,
`mines.reset-radius`, `mines.reset-broadcast`, `mines.reset-manual` and `mines.reset-actionbar`
values from `config.yml`.

Use `/sponge mine broadcast` to view and change the overrides:

```
/sponge mine broadcast coalmine
/sponge mine broadcast coalmine broadcast-reset false
/sponge mine broadcast coalmine reset-radius 64
/sponge mine broadcast coalmine reset-broadcast <yellow>Mine {mine} is regenerating.</yellow>
/sponge mine broadcast coalmine reset-manual Mine {mine} is resetting {blocks} blocks.
/sponge mine broadcast coalmine reset-actionbar <green>Mine {mine} is filling now.</green>
/sponge mine broadcast coalmine broadcast-reset inherit
/sponge mine broadcast coalmine reset
```

- `/sponge mine broadcast <name>` shows the effective value of all five settings and whether each
  value is a mine override or the config default.
- `inherit` removes one override, so the mine uses the `config.yml` value again.
- `reset` removes every override of the mine.
- A message override replaces the whole text; MiniMessage tags and all mine placeholders work.
- A blank message in `mines.yml` (for example `reset-broadcast: ""`) silences that message for
  the mine. The command cannot set a blank message; use `inherit` to restore the config text.
- Overrides are saved in `mines.yml` immediately and survive restarts, `/sponge reload` and crashes.
  `/sponge reload` also re-reads `mines.yml`, so manual edits take effect without a restart.

### 5. Lag-free regeneration

- **Asynchronous block palette:** when a reset starts, the weighted random block list is built on
  an async worker from a cumulative weight table (one `BlockData` per configured block is created
  on the main thread first), so the server thread never waits for random generation.
- **Tick-batched placement:** blocks are written on the main thread in batches of
  `mines.settings.blocks-per-tick` per tick (default `4000`; `2,500`-`5,000` is smooth) using
  `Block#setBlockData(data, false)` with physics disabled, so sand, gravel, water and neighbours
  do not cascade. A 50,000-block mine therefore takes about 13 ticks instead of one long freeze.
- **Top layer first:** blocks are placed from `maxY` down to `minY`, so players moved to the top
  get a floor again immediately. Players who walk back into the mine while it is still filling
  are moved out again on the next batch.
- **Safe player teleport:** before any block is placed, every player inside the mine bounds
  (`minX..maxX`, `minY..maxY`, `minZ..maxZ` in the mine's world) is teleported to `maxY + 1`,
  keeping their `X`, `Z`, yaw and pitch. If `maxY + 1` is blocked, the first passable spot above
  it is used instead. Moved players receive the configured action bar.
- **Reset broadcast:** when a reset starts, the mine's effective `reset-broadcast` goes to every
  online player (`reset-radius: 0`), only to players inside or within `reset-radius` blocks of
  the mine (any positive radius, for example `64`), or to nobody when `broadcast-reset: false`.
  The global values come from `mines.broadcast-reset`, `mines.reset-radius` and
  `mines.reset-broadcast`; each mine can override them and the `reset-manual` and
  `reset-actionbar` texts (see [Per-mine broadcast controls](#4-per-mine-broadcast-controls)).
  The admin who runs `/sponge mine reset <name>` receives the effective `reset-manual` with the
  same placeholders. All reset messages support `{mine}` and the other mine placeholders
  (`{world}`, `{blocks}`, `{volume}`, `{players}`, `{time}`, `{interval}`, ...).
- **Running multiple resets:** each mine has at most one active fill. If a timer fires while its
  fill is still running, the running fill finishes first and the next countdown starts from its
  completion. A manual reset or `/sponge mine set` replaces a running fill; `/sponge mine timer`
  only changes the interval and restarts the countdown while the running fill continues, and the
  next reset uses the new interval.

### 6. Persistence and countdowns

Mines, block percentages, timer durations, the absolute time of the next reset, a pending reset
flag, each mine's permission node and its optional broadcast overrides are stored in
`plugins/SpongeKits/mines.yml`. Timers resume after a server restart, `/sponge reload` or a crash:
a countdown continues from where it was, an overdue mine resets as soon as the server is up, and
a fill that was interrupted by a shutdown or reload starts again. Timers do not tick while the
server is offline, so a mine whose reset time passed while the server was offline resets right
after startup.

### 7. Placeholders and configuration

The optional PlaceholderAPI expansion adds `%sponge_mine_<name>_time%`,
`%sponge_mine_<name>_seconds%`, `%sponge_mine_<name>_interval%` and
`%sponge_mine_<name>_percent%` (see [Mine placeholders](#mine-placeholders)). All mine texts are
in the `mines` section of `config.yml` (`wand`, `settings`, `broadcast-reset`, `reset-radius`,
`reset-broadcast`, `reset-manual`, `reset-actionbar`, `permission`, `formats`, `placeholders`,
every command message such as `wand-given`, `pos1-set`, `pos2-set`, `created`, `already-exists`,
`not-found`, `no-selection`, `different-worlds`, `invalid-block`, `invalid-percentage`,
`blocks-set`, `invalid-time`, `timer-set`, `deleted`, `permission-updated`, `no-permission`;
`broadcast-info-header`, `broadcast-info-line`, `broadcast-source-override`,
`broadcast-source-default`, `broadcast-updated`, `broadcast-inherited`, `broadcast-cleared`,
`invalid-boolean`, `invalid-radius`; `list-header`, `list-entry`, `list-empty`, `list-no-blocks`;
and the `help` lines plus `help-broadcast`; `usage-text.mine-*` and `help.mine` remain for
subcommand usage errors and the main `/sponge` help page). The configured prefix is added to
chat messages, but not to `mines.help`, `mines.help-broadcast`, the `mines.broadcast-info-*`
lines or the `mines.list-*` lines. Per-mine overrides are stored in `mines.yml`, not
`config.yml`.
Changes apply after `/sponge reload`; a reload also re-reads `mines.yml`, so edits to mine
regions, blocks or timers take effect without a restart. If `mines.yml` has a YAML error, the
reload reports failure and the previous mines stay active.

## Duel System

### Duel menu and match length dialog

Run `/duel <player>` to open the 27-slot duel configuration menu for an online player:

- **Slot 11 (`PAPER` – Settings):** shows `Keep Inventory: TRUE/FALSE`, `Building: TRUE/FALSE`
  and `ReKit: TRUE/FALSE`. Clicking it opens the settings sub-menu with the three toggles in
  slots 11, 13 and 15 and `CANCEL` (red glass, slot 20, discard changes) and `CONFIRM` (lime glass,
  slot 24, apply changes). Both return to the duel menu.
- **Slot 13 (`PLAYER_HEAD`):** the target's skin with `Rank: [<rank>]`, `ELO: [<elo>]` and
  `Ping: <ping>ms`. Rank and ELO come from the configured ranked tiers and the target's
  persistent duel stats through the `DuelRankProvider` and `DuelRatingProvider` interfaces, so
  they always show the real live values.
- **Slot 15 (`CLOCK`):** shows `First to <N>` and `Best of <2N - 1>`. Clicking it opens Paper
  1.21.11's native `Dialog` with a number-range slider from `1` to `15` (step `1`, default the
  current `N`) and `CONFIRM` / `CANCEL` buttons. `CONFIRM` saves the selected value and reopens the
  duel menu with every toggle preserved; `CANCEL` keeps the old value.
- **Slots 20 and 24:** `CANCEL` (red glass, closes the menu) and `CONFIRM` (lime glass, sends the
  duel request).

Default rules, timing, blocked commands and every title, item name, lore line, button and hover
text are in the `duels` section of `config.yml`.

### Requests and inventory preview

- Sending a request checks anti-spam rules: one pending outgoing request per challenger, a
  configurable cooldown per challenger/target pair, a 60-second expiry, no requests while either
  player is in a duel, and at least one valid free arena.
- The target receives a clickable message with `[View Their Inventory]` and `[ACCEPT]`. Click
  commands carry a private random token (`/duel preview <challenger> <token>` and
  `/duel accept <challenger> <token>`). Accepting is only possible for the request target and an
  optional typed token must match the request token.
- Request, preparation and round messages include the other player's live rank and ELO through
  the `{rank}`, `{rank_icon}`, `{elo}` and `{elo_raw}` placeholders (for example
  `{rank_icon} {rank} ({elo} ELO)`).
- The preview is a read-only 45-slot menu. Bottom row (slots 36-44): helmet, chestplate, leggings,
  boots and offhand. Second row from the bottom (slots 27-35): hotbar 0-8. Upper rows (slots 0-26):
  main storage 9-35. Every click and drag is cancelled.
- `/duel preview <player>` only works for a pending request partner or a duel opponent. Pending
  requests expire automatically and are removed when a player disconnects.

### Preparation lock, countdown and combat

- After acceptance both players get a **FINAL PREPARATION** message with clickable
  `[View Their Inventory]` and `[CANCEL]` buttons. Preparation lasts
  `duels.settings.preparation-seconds` seconds (default `10`; an existing v2.0.0 config that
  still stores the old default `30` is updated to `10` once on upgrade) and an action bar counts
  down every second (`duels.messages.preparation-actionbar`).
- During preparation players may click, drag, hotbar-swap and sort items inside their own player
  inventory (hotbar, main storage and 2x2 crafting grid). Dropping items, pickups, eating,
  opening external containers (chests, crafting tables, anvils, shulkers, ...), clicking outside
  the inventory window and `/shop`, `/ec`, `/enderchest`, `/vault`, `/pv`, `/sponge shop`,
  `/sponge bank` and their aliases stay blocked. The command list is configurable in
  `duels.settings.blocked-commands`.
- When preparation ends the arena cuboid is snapshotted, both inventories are saved as cloned
  `initialSnapshot` and `roundStartSnapshot` arrays, and player 1 is teleported to `spawn1` and
  player 2 to `spawn2`.
- A 5-second title countdown (`5`, `4`, `3`, `2`, `1`, then `FIGHT!`) locks each player's position
  to their spawn while keeping head rotation, eating, drinking and charging bows or crossbows.
- During combat, lethal damage is intercepted at `EventPriority.HIGHEST` (`ignoreCancelled =
  true`). When the dying player holds a `TOTEM_OF_UNDYING` in the main hand or off hand and the
  damage is not void, `/kill` or suicide, the event is left untouched so vanilla Paper pops the
  totem (sound, animation, Regeneration, Absorption and Fire Resistance) and the round continues.
  Only a lethal hit without a held totem ends the round; `PlayerDeathEvent` remains a fallback
  that clears drops, keeps the inventory and hides the death message.
- `Building: OFF` blocks block placing, breaking, buckets, block interactions and arena block
  explosions for both players; `Building: ON` allows building strictly inside the arena region
  during the fight. Participants can never build outside the arena.
- Non-participants cannot walk, teleport or ender pearl into a locked arena, cannot break, place,
  use or explode blocks inside it, and cannot hurt or be hurt by participants.

### Round flow, restoration and inventory rules

- When a round ends, both players' inventories (main storage, hotbar, armor, offhand and
  cursor) are cleared immediately at the start of the 3-second intermission so neither player
  holds items during the pause. Health, food, fire, air and potion effects are reset, both
  players become temporarily invulnerable for the pause, and the round result and score are
  shown. Right before the clear, each player's inventory is saved as `endOfRoundSnapshot`.
- When the next round starts, both players are teleported back to their arena spawns and their
  inventories are refilled: with **ReKit: ON** each player receives a clone of their
  `initialSnapshot`; with **ReKit: OFF** each player gets their saved `endOfRoundSnapshot` back,
  so remaining items and durability carry over cleanly. Drops and pickups stay blocked during the
  intermission. A player who disconnects during the intermission forfeits the match, and with
  **Keep Inventory: OFF** the loser's saved `endOfRoundSnapshot` is dropped at their spawn.
- **Arena restoration** happens between rounds and at match end. During the restore, every
  non-player `Entity` inside the arena cuboid plus a 2-block margin is removed: all
  minecart variants (including chest and hopper minecarts, whose inventories are cleared first),
  boats and chest boats, armor stands, display entities, dropped items, arrows, spectral arrows,
  tridents, end crystals, primed TNT, thrown potions, area effect clouds, experience orbs,
  falling blocks and any other non-player entity. The scan runs in several passes so item drops
  created by removing a container entity are removed too. Results-screen displays tagged
  `spongekits_duel_results` are kept until their own timer removes them.
- Every block where the current `BlockData` differs from the snapshot is set back with
  `applyPhysics = false` (in batches of `duels.settings.restore-blocks-per-tick` blocks per
  tick). Before a container block (chest, trapped chest, barrel, hopper, dropper, dispenser,
  furnace, blast furnace, smoker, brewing stand, crafter, chiseled bookshelf or any shulker box)
  is restored, its inventory is cleared, so items stored in a newly placed container can never
  drop onto the floor and duplicate. Containers, signs and other block entities are restored
  from detached `BlockState` copies, so chest contents and sign text come back too.
- The inventory rules at the end of each round and match:

| Keep Inventory | ReKit | Between rounds | Winner at match end | Loser at match end |
| --- | --- | --- | --- | --- |
| ON | ON | Inventories cleared at round kill, then both refilled from `initialSnapshot` at the next round | Restored to `initialSnapshot` | Restored to `initialSnapshot` |
| ON | OFF | Inventories cleared at round kill, then both restored from `endOfRoundSnapshot` at the next round | Keeps final inventory | Keeps final inventory |
| OFF | ON | Inventories cleared at round kill, then both refilled from `initialSnapshot` at the next round | Restored to `initialSnapshot` | Inventory cleared; `initialSnapshot` items dropped at the arena death location (or spawn if disconnected) |
| OFF | OFF | Inventories cleared at round kill, then both restored from `endOfRoundSnapshot` at the next round | Keeps final inventory | Inventory cleared; remaining items dropped at the arena death location (or spawn if disconnected) |

- The last round applies ELO and duel stats exactly once, shows green `YOU WON` and red
  `YOU LOST` titles and a personal camera-locked 2D results HUD, followed by the 3-second victory
  delay, the final arena reset, the results-screen duration (default 5 seconds) and the inventory
  rules above. Every results-HUD display is removed before both players are teleported back to
  the locations saved when the request was accepted. A forfeit applies ELO and stats too, but
  skips the results HUD and teleports home immediately.
- **Disconnects:** leaving during preparation cancels the session safely and unlocks the other
  player; leaving during the countdown, fight or round pause forfeits the match to the remaining
  player (arena restored, Keep Inventory drop applied, including the saved `endOfRoundSnapshot`
  when leaving during the intermission, winner returned home); leaving during the victory delay
  finishes the cleanup immediately. Disconnected players are returned to their
  saved location on their next join. When the plugin disables (`onDisable`), every running duel is
  cleaned up, its arena restored, and both players are unlocked and teleported back.
- **Multi-arena:** every arena name is a separate slot (`default` is preferred, then alphabetical
  order). A running duel locks its arena until the match ends or is cancelled, so a second duel
  automatically uses the next free valid arena.

### ELO, ranked tiers and `/duel stats`

Every completed duel (a finished match or a forfeit; never a cancelled preparation) updates both
players' persistent competitive stats, stored per UUID in `balances.yml`: `elo` (default
`duels.elo.starting-elo`, `1000`), `duel-wins`, `duel-losses`, `duel-win-streak` and
`duel-best-win-streak`. The rating uses the standard Elo formula from `duels.elo`:

- `expectedWinner = 1 / (1 + 10^((loserElo - winnerElo) / 400))`
- `raw = round(k-factor * (1 - expectedWinner))` (`k-factor` default `64`)
- `eloGain = clamp(raw, min-win-gain, max-win-gain)` (`min-win-gain` default `25`,
  `max-win-gain` default `45`, so every win grants `+25` to `+45` ELO)
- `eloLoss = clamp(raw, min-loss, max-loss)` (`min-loss` default `12`, `max-loss` default `18`,
  so every loss deducts `-12` to `-18` ELO), capped at `loserElo - min-elo` (`min-elo` default
  `0`, so a loss never drops a player below the floor and a player at the floor loses `0` ELO)
- `require-keep-inventory: false` (default) awards and deducts ELO for every completed duel; set
  it to `true` to change ELO and the duel record only when Keep Inventory is ON.

Ranked tiers live in `duels.ranks.tiers.<id>` and are sorted by `min-elo` when loaded. Each tier
has `min-elo`, a MiniMessage `display` name, an `icon` text glyph shown in messages and
`/duel stats`, and an `item` material shown as the rank emblem (`ItemDisplay`) on the results
HUD. The bundled tiers are Bronze (`0`, `COPPER_INGOT`), Silver (`1050`, `IRON_INGOT`), Gold
(`1150`, `GOLD_INGOT`), Platinum (`1250`, `NETHERITE_INGOT`), Diamond (`1350`, `DIAMOND`),
Master (`1450`, `NETHER_STAR`) and Sponge Champion (`1600`, `SPONGE`). The tiers are 100 ELO
apart from Silver to Master, so with the faster `+25` to `+45` ELO wins a player ranks up
about every 3 wins. A player's rank is the tier with the highest
`min-elo` that is not above their ELO; crossing into another tier is detected as a promotion or
demotion. Add, remove or rename tiers freely in `config.yml`.

`/duel stats [player]` (also available to the console as `/duel stats <player>`) shows the
player's rank icon and name, ELO, wins, losses, current win streak, best win streak and a
progress bar toward the next tier, all built from `duels.stats` in `config.yml`. Without a name
it shows your own stats; names are looked up in the stored player data so offline players who
joined before work too.

### Camera-locked 2D results card

When a match ends (or an admin runs `/sponge admin test <win|lose>` or `/duel admin test
<win|lose>`), each viewer gets a compact, flat 2D results card built from `BlockDisplay`,
`ItemDisplay` and `TextDisplay` entities directly in front of their camera:

- **Zero-lag camera lock:** with `duels.results-screen.lock-camera: true` (the default) the
  viewer is switched to `SPECTATOR` mode and locked onto an invisible, marker, no-gravity
  `ArmorStand` spawned at their eye location with their yaw and a fixed level pitch (`0`). The
  vanilla spectator camera keeps the card frozen in the exact center of the screen with zero
  mouse lag. While the screen is active, `PlayerStopSpectatingEntityEvent` is cancelled so
  pressing Shift cannot unlock the camera early. The whole card is spawned once at fixed
  offsets directly in front of that anchor (`eye + direction * distance`, default
  `duels.results-screen.distance: 1.35`). When the screen ends, the previous game mode, exact
  location and spectator target are restored and the anchor is removed. With `lock-camera:
  false` the card is instead re-positioned and re-rotated in front of the viewer's eye every
  tick (`eyeLocation + eyeDirection * distance`, matching the viewer's yaw and pitch). Every
  display uses `setTeleportDuration(1)` for smooth client interpolation and
  `Display.Brightness(15, 15)` so colors stay fully lit.
- **Viewer isolation:** displays are non-persistent, hidden by default
  (`setVisibleByDefault(false)`), shown only to their viewer with `Player#showEntity` and hidden
  from every other online player with `Player#hideEntity`. All displays carry the scoreboard
  tag `spongekits_duel_results` and are tracked by the session (and the test HUD manager), so
  they never overlap for other players and are removed on finish, disconnect and plugin disable.
- **Card layers (BlockDisplay, back to front, each layer `+0.004` toward the viewer):**
  1. A thin solid outer border frame, `1.32 x 0.66 x 0.01`, default `GRAY_CONCRETE`
     (`duels.results-screen.border-material`).
  2. A slightly inset solid dark inner card, `1.29 x 0.63 x 0.01`, default `BLACK_CONCRETE`
     (`duels.results-screen.backdrop-material`). The `0.015` rim around the inner card shows the
     thin border.
- **Rank badge (ItemDisplay):** a flat `ItemDisplayTransform.GUI` item showing the tier's
  `duels.ranks.tiers.<id>.item`, centered on the top edge of the card (`icon-x: 0.0`,
  `icon-y: 0.315`, `icon-scale: 0.34`), so it overlaps halfway above the top border like the
  reference card.
- **Rank title (TextDisplay):** centered below the badge inside the card in bold uppercase in
  the rank's theme color (default format `<bold>{rank_upper}</bold>` turns the tier's `display`
  name into uppercase while keeping its color or gradient).
- **ELO readout (TextDisplay):** a large white bold ELO number in the center of the card
  (`text-scale.elo: 1.75`) and a smaller delta (`text-scale.delta: 0.95`) immediately to its
  right on the same text baseline, bright green for a win and bright red for a loss
  (`texts.delta-gain`, `texts.delta-loss`, `texts.delta-none`). Both are centered horizontally
  as one row; text is measured with the default Minecraft font metrics, so the delta sits right
  next to the number for any ELO width.
- **Physical progress bar (BlockDisplay):** a solid dark track (`1.06 x 0.042 x 0.01`, default
  `GRAY_CONCRETE`, `bar-track-material`) and a bright fill (`bar-fill-material`, default
  `YELLOW_CONCRETE`) anchored to the left edge of the track. The fill's `Transformation` scale
  and translation are updated each tick with an ease-out curve over `animation-ticks`
  (default `30` = 1.5 seconds) from the old ELO progress to the new one. On a rank-up the fill
  goes to `100%`, flashes with `bar-highlight-material` (`GOLD_BLOCK`) and the
  `ENTITY_PLAYER_LEVELUP` chime, resets to `0%` and fills to the new rank's progress; the rank
  title, badge and both labels switch from the old rank to the new rank at the reset.
- **Rank labels (TextDisplay):** small light-gray labels under the two ends of the bar
  (`text-scale.labels: 0.62`): the current rank aligned with the left end and the next rank
  aligned with the right end (`texts.progress-left`, `texts.progress-right`, and `texts.max-rank`
  default `Max Rank` at the top tier). Each label is measured and shifted so its text edge lines
  up exactly with the bar end.
- **Transparent text:** every `TextDisplay` has a fully transparent background
  (`Color.fromARGB(0, 0, 0, 0)`), `shadow = true`, `FIXED` billboard and sits in front of its
  plate layer. There is no separate title, victory/defeat banner, accent bar or footer.
- **Text fitting:** a text line is `0.25` blocks tall and one font pixel is `0.025` blocks at
  scale 1, so the configured `text-scale` values are maximum sizes. When the ELO row, the rank
  title or the two labels would be wider than the card, the HUD text shrinks as a group to fit
  (`fit-text: true` by default; set it to `false` to always use the exact scales). A long rank
  name shrinks only the title.
- **Sounds:** subtle rising `BLOCK_NOTE_BLOCK_HAT` ticks while the bar fills and
  `ENTITY_PLAYER_LEVELUP` on victory and on a rank-up (all configurable under
  `duels.results-screen.sounds`; set `sound: ""` to turn one off).
- **Lifecycle:** the HUD stays visible for `duration-seconds` (default `5`; `0` turns it off),
  then the camera lock is released (previous game mode, location and spectator target
  restored), all displays and the anchor are removed cleanly and the match finishes
  (teleporting both players home once the arena restore and the HUD timer are both done).
  Displays and the anchor are also removed and the viewer restored before the teleport home, on
  forfeit, cancellation, disconnect and plugin disable; leftover tagged displays from a crash
  are deleted on startup. Every material, size, distance, gap, text scale, sound and text
  format is configurable in the flat `duels.results-screen` section of `config.yml`.
- **Admin preview:** `/sponge admin test <win|lose>` (also `/duel admin test <win|lose>`) shows
  the exact HUD to the executing admin with their real current rank and ELO and a simulated
  `+32` (`win`) or `-15` (`lose`) ELO change. It never changes saved stats, replaces a previous
  preview of the same admin and is fully tab-completed. A preview is removed when the admin
  starts a duel or quits, and the command is unavailable while the admin is in a duel. The text
  progress bar under `duels.results-screen.progress-bar` is still used by `/duel stats`.

### Arena setup

The bundled `plugins/SpongeKits/arenas.yml` holds every arena (region corners and spawns with
world, coordinates, yaw and pitch). Set up an arena in game as an admin:

1. `/duel admin setpos1 [arena]` and `/duel admin setpos2 [arena]` — the block you are looking at
   (up to 6 blocks away) is used, or your current block when you look at air. No arena argument
   uses `default`.
2. `/duel admin setspawn1 [arena]` and `/duel admin setspawn2 [arena]` — your exact position
   including yaw and pitch. Spawns must be inside the region.
3. `/duel admin info [arena]` — shows the region, volume, both spawns and a validation status with
   the exact reasons for an invalid arena (missing positions, different worlds, unloaded world,
   spawns outside the region).
4. `/duel admin reload` — reloads `arenas.yml` (also done by `/sponge reload`).
5. `/duel admin test <win|lose>` or `/sponge admin test <win|lose>` — previews the
   camera-locked results HUD in front of you without starting a duel.

The same subcommands are available as `/sponge duel ...`. Arena names use 1 to 32 lowercase
letters, numbers, underscores or hyphens.

## Anti-Dupe and Protections

- **Click protection:** while a bank menu is open, every `InventoryClickEvent` and
  `InventoryDragEvent` is cancelled, including top-inventory clicks, shift-clicks, number-key
  swaps, double-clicks, drop keys, drags and any click in the player's own inventory. Only a normal
  left or right click on a button runs its action; the menu never lets items move in or out.
- **Shop protection:** while a shop menu is open, every click and drag in the top shop menu is
  cancelled. Shift-clicks and collect-to-cursor in the player's own inventory are cancelled too,
  and a drag that touches the shop is cancelled as a whole. Normal clicks, hotbar swaps and drags
  inside the player's own bottom inventory are allowed for sorting. Dropped shop leftovers carry
  a hidden owner tag and expiration tag; for 10 seconds only the buyer can pick them up.
- **Isolated menus:** each menu is a private inventory owned by a dedicated `InventoryHolder`, so
  no other container or player can reach it.
- **Atomic transactions:** withdraw checks the balance and the exact free space before deducting
  coins, then hands out the items (anything that unexpectedly does not fit is refunded). Deposit
  removes the precise number of physical coins first and then credits the balance; if crediting
  fails, the coins are returned.
- **Crafting:** `PrepareItemCraftEvent` removes the result of gold ingot or gold block recipes when
  any crafting grid slot holds a coin.
- **Crafters:** `CrafterCraftEvent` cancels automated crafting of gold ingots or gold blocks when a
  coin is in the crafter.
- **Anvils:** `PrepareAnvilEvent` removes the result whenever either input slot holds a coin, which
  covers renaming, combining and using a coin as the rename payment.

## Configuration

On first start the plugin creates `plugins/SpongeKits/config.yml`, a commented file with every
user-facing text and number setting. When you update SpongeKits, any keys that are new in the
bundled `config.yml` (for example a new `ranks-gui` or `mines` section) are added to your existing
`plugins/SpongeKits/config.yml` automatically on startup and on `/sponge reload`. Existing values,
customized messages and comments are kept, and the console logs how many keys were added.

The file contains:

- **General and economy messages:** `prefix`, `no-permission`, `player-only`, `player-not-found`,
  `invalid-amount`, `not-enough-coins`, `cannot-pay-self`, `reload-success`, `kill-reward`,
  `bal-self`, `bal-other`, `pay-sent`, `pay-received`, `admin-give`, `admin-set`, plus the help page
  and command usage strings.
- **Physical coin:** `coin-item.name` and `coin-item.lore`.
- **Bank GUI:** title, balance item, all eight withdraw/deposit button names and lore lines, button
  status texts and action bar messages.
- **Leaderboard stats:** `leaderboard-stats.<stat>` for `baltop`, `kills`, `deaths` and
  `playtime` (`color`, `label`, `your-label`, `gui-title`, `hologram-title` and the optional
  per-stat footer override `hologram-your-line`).
- **Leaderboard GUIs:** `leaderboard-gui` (`animation.enabled`, `animation.ticks-per-head`,
  `animation.sound`, `animation.volume`, `animation.start-pitch`, `animation.end-pitch`; unknown
  player name, empty-state item material, name and lore, head name and lore, previous/next page
  buttons, page info item, rank summary lines and empty page text).
- **Leaderboard holograms:** `leaderboard-hologram` (`update-interval-seconds`, `billboard`,
  `shadow`, `see-through`, `line-width`, `top-entries`, `min-scale`, `max-scale`, `subtitle`,
  `entry-format`, `empty-entry-format`, `your-line-format`, `rank-symbols`, management `messages`
  and the `list` header, entry line, empty text and clickable button text/hover lines, plus the
  optional per-stat `hologram-your-line` under `leaderboard-stats`).
- **Shop GUI and messages:** `shop-gui` titles, category extra lore, item price and action lore,
  balance item, page arrows and back button; top-level `shop-purchased`, `shop-not-enough-coins`,
  `shop-inventory-full-dropped` and `shop-purchase-failed` messages.
- **Rank GUI:** `ranks-gui` (title, `store-url`, click message and hover text, filler material,
  name and lore, and the `iron`, `gold`, `diamond` and `sponge` items with `slot`, `material`,
  `glint`, `name`, `lore` and optional `url`).
- **Mines:** `mines` (`wand.material`, `wand.name`, `wand.lore`; `settings.blocks-per-tick`,
  `max-volume`, `teleport-players`; `broadcast-reset`, `reset-radius`, `reset-broadcast`,
  `reset-manual`, `reset-actionbar`; `broadcast-info-header`, `broadcast-info-line`,
  `broadcast-source-override`, `broadcast-source-default`, `broadcast-updated`,
  `broadcast-inherited`, `broadcast-cleared`, `invalid-boolean`, `invalid-radius`;
  `permission.message-cooldown` and `permission.none-text`;
  `formats.countdown`, `interval` and `units.days/hours/minutes/seconds`;
  `placeholders.no-timer`; `wand-given`, `pos1-set`, `pos1-set-first`, `pos2-set`,
  `pos2-set-first`, `no-selection`, `different-worlds`, `invalid-name`, `already-exists`,
  `not-found`, `volume-too-large`, `created`, `invalid-block`, `invalid-percentage`,
  `percent-sum`, `blocks-set`, `invalid-time`, `timer-set`, `no-composition`, `world-missing`,
  `permission-info`, `permission-updated`, `invalid-permission`, `no-permission`, `deleted`;
  `list-header`, `list-entry`, `list-empty`, `list-no-blocks`; the `help` lines and
  `help-broadcast`; `usage-text.mine-*` and `help.mine` for subcommand usage errors and the main
  `/sponge` help page). Every player-facing text is in `config.yml`; `/sponge reload` re-reads it
  live. Per-mine overrides live in `mines.yml`.
- **Duel System:** `duels` (`settings` timings such as `preparation-seconds`, `restore-blocks-per-tick`,
  slider bounds, `blocked-commands` and default rules; `values.true`/`false`; `titles` fade/stay
  times; `elo` starting ELO, K-factor, `min-win-gain`, `max-win-gain`, `min-loss`, `max-loss`,
  minimum ELO and `require-keep-inventory`; `ranks.tiers` with `min-elo`, `display`, `icon` and
  `item` per tier (default tiers are 100 ELO apart from Silver to Master); `stats` lines for
  `/duel stats`; `results-screen` duration, `lock-camera`, `distance`, animation ticks, `scale`,
  `panel-width`,
  `panel-height`, `border-width`, `border-height`, `border-material`, `backdrop-material`,
  `icon-scale`, `bar-width`, `bar-height`, `bar-y`, `bar-track-material`, `bar-fill-material`,
  `bar-highlight-material`, `labels-y`, gaps, `text-padding`, `fit-text`, `text-scale`
  (rank-title, elo, delta, labels), `sounds` (tick/victory/rank-up/defeat) and `texts`
  (rank-title, elo, delta-gain, delta-loss, delta-none, progress-left, progress-right,
  max-rank); `results-screen.progress-bar` text bar characters/styles for `/duel stats`;
  `dialog` title, body, slider label/format/width and confirm/cancel buttons and hovers;
  `gui.main`, `gui.settings` and `gui.preview` titles, filler items, item materials, names and
  lore lines; `buttons.view`/`accept`/`cancel` labels and hovers; `messages` for preparation
  action bar, requests, preparation, countdown, fight, round and match titles/messages and
  errors; `help`; and `admin` help lines, `test-opponent`, `test-usage`/`test-win`/`test-lose`/
  `test-unavailable`, set/info/reload messages, coordinate formats, status texts and validation
  reasons).
- **Invalid amount reasons:** `invalid-amount-reasons` fills the `{reason}` placeholder of the
  `invalid-amount` message (`missing`, `empty`, `unknown_suffix`, `invalid_number`, `negative`,
  `too_large`, `too_small`, `out_of_range`, `invalid`).
- **PlaceholderAPI fallbacks:** `placeholders.empty-name` (default `---`), `placeholders.empty-value`
  (default `---`) and `placeholders.unranked` (default `-`).
- **Number format:** `number-format.mode` (`SHORT` or `COMMAS`), `number-format.short-decimals`
  (0-4, trailing zeros are always removed), `number-format.balance-mode` and
  `number-format.baltop-mode` (each `DEFAULT`, `SHORT` or `COMMAS`). `baltop-mode` applies to
  `/sponge baltop`, the baltop leaderboard GUI and baltop holograms. Kills and deaths are always
  shown with commas, and playtime uses the configured suffixes. `suffixes.number` sets the
  `SHORT` suffixes (default `K`, `M`, `B`, `T`) and `suffixes.playtime` sets the playtime unit
  suffixes (default `h`, `m`, `s`); they apply to GUIs, holograms and placeholders, while command
  input still accepts `k`, `m`, `b` and `t`.

Colors can be written as MiniMessage (`<#FFE090>`, `<gradient:#FFE090:#FFC326>`, `<bold>`), legacy
codes (`&a`, `&l`, `&8`) or legacy hex (`&#RRGGBB`); both styles can be mixed in one string.
Placeholders use braces, for example `{player}`, `{amount}`, `{balance}`, `{raw_amount}`,
`{raw_balance}`, `{unit}`, `{unit_title}`, `{status}`, `{rank}`, `{page}` and `{max_page}`.
`{raw_*}` values are exact numbers with commas, independent of the display mode.

Shop categories, items, prices, display names, lore, enchantments, potion types and console
commands live in `plugins/SpongeKits/shop.yml`, a second commented file created on first start.
Each category has an icon, display name, lore and a list of items; each item has a material,
optional amount, price, display name, lore, optional enchantments, optional potion type or
optional console commands. Offers with an amount larger than one stack, such as 4 TNT
minecarts, are delivered as several stacks that add up to the configured amount. `shop.yml` is loaded and validated when the plugin starts, and invalid
entries are skipped with a warning in the server console.

Edit the files, then run `/sponge reload` in game or from the console (requires `sponge.admin`).
Missing default keys are added to `config.yml` during the reload, and existing values and
comments are kept. A v2.1.0 or v2.2.0 `config.yml` is moved to the v2.2.1 results-card layout
once: customized `sounds`, delta styles (`delta-gain`, `delta-loss`, `delta-none`),
`progress-left`, `progress-right`, `max-rank` and a custom `distance` are kept, the old
`duels.results-screen.hud` shape and the obsolete `title`, `victory`, `defeat`, `rank-line`,
`rank-up`, `rank-down`, `footer`, `backdrop`, `text-scale` and `progress-line` keys are removed,
the old default distances (`3.0` in v2.1.0 and `2.2` in v2.2.0) become `1.35`, and the new flat
geometry, material, text-scale and text-format keys are added with the bundled defaults. Old
default texts whose format changed (`{delta} ELO`, `0`, `MAX`, `{left_rank}`, `{right_rank}`) are
updated to the new defaults, while custom values are kept. A v2.2.1 or older `config.yml` is
moved to the faster v2.2.2 ELO defaults once: the old default `k-factor: 32` becomes `64`,
old default tier minimums (`1000`, `1200`, `1400`, `1600`, `1900`, `2200`) become `1050`,
`1150`, `1250`, `1350`, `1450`, `1600`, and the new `min-win-gain`, `max-win-gain`,
`min-loss`, `max-loss` and `lock-camera` keys are added with the bundled defaults. A custom
K-factor or custom tier minimum is kept.
Changes apply immediately to messages, new items, open bank menus, open
leaderboard menus, open Rank Info menus, open shop menus, holograms, mines and duel arenas
(`config.yml`, `holograms.yml`, `mines.yml` and `arenas.yml` are read again and every display is
rebuilt; mine timers and countdown formats update immediately). If `config.yml`, `shop.yml`,
`holograms.yml`, `mines.yml` or `arenas.yml` has a YAML error, the reload fails with a clear
message and the previous settings stay active; the error is written to the server console.

## Storage

Balances, stats and duel ratings are stored in `plugins/SpongeKits/balances.yml`:

```yaml
version: 3
players:
  <uuid>:
    name: Steve
    balance: 42
    kills: 7
    deaths: 3
    playtime-seconds: 3600
    elo: 1031
    duel-wins: 2
    duel-losses: 1
    duel-win-streak: 1
    duel-best-win-streak: 2
```

- Balances are `long` values, default `0`, with a maximum of `1,000,000,000,000,000` coins. Kills,
  deaths and playtime are `long` values, default `0`. `elo` defaults to `duels.elo.starting-elo`
  (`1000`), and `duel-wins`, `duel-losses`, `duel-win-streak` and `duel-best-win-streak` default
  to `0`.
- Files from older versions (`version: 1` or `version: 2`) load cleanly: missing fields use
  their defaults (kills, deaths and playtime start at `0`; ELO starts at `starting-elo` and the
  duel record at `0`), and the next save writes all fields as `version: 3`.
- Player names are cached in the same file, which enables offline `/sponge bal <player>` lookups
  and tab completion; a joining player's name is recorded automatically.
- Every change queues an asynchronous save on one background thread; changes made in quick
  succession are merged into the next save, and saves never overlap. Playtime is flushed every 60
  seconds, on quit and on shutdown, so at most 60 seconds of playtime can be lost on a crash.
- Each save writes a temporary file and then moves it over `balances.yml` (atomic where the file
  system supports it), so a crash cannot leave a half-written file.
- On shutdown the plugin waits for pending saves and writes a final snapshot synchronously.
- A file that cannot be read is moved aside as `balances.yml.corrupt-<timestamp>` instead of being
  overwritten.

Placed leaderboard holograms are stored in `plugins/SpongeKits/holograms.yml`:

```yaml
version: 1
holograms:
  kills_1:
    stat: kills
    world: world
    x: 2000.0
    y: -60.0
    z: 2000.0
    yaw: -90.0
    pitch: 0.0
    scale: 1.25
```

- `holograms.yml` is the single source of truth for placed holograms and is written as soon as a
  hologram is summoned, moved, scaled or removed (temporary file plus atomic replace, like
  `balances.yml`).
- Each hologram stores its ID, stat (`kills`, `deaths`, `baltop` or `playtime`), world name,
  coordinates, yaw, pitch and scale. Entries with an unknown stat, invalid ID or bad coordinates
  are skipped with a warning in the server console.
- A file that cannot be read on startup is moved aside as `holograms.yml.corrupt-<timestamp>` and
  the server starts with no holograms. During `/sponge reload`, an unreadable file leaves the
  previously loaded holograms active. A file with a newer format version loads with a console
  warning.

Mines and their timers are stored in `plugins/SpongeKits/mines.yml`:

```yaml
version: 1
mines:
  coalmine:
    world: world
    permission: sponge.mine.coalmine
    broadcast-reset: false
    reset-radius: 64
    reset-broadcast: "<yellow>Mine {mine} is regenerating.</yellow>"
    reset-manual: "<green>Mine {mine} is resetting {blocks} blocks.</green>"
    reset-actionbar: "<green>Mine {mine} is filling now.</green>"
    min-x: 200
    min-y: 120
    min-z: 200
    max-x: 209
    max-y: 124
    max-z: 209
    timer-seconds: 300
    next-reset-at: 1798055502127
    pending-reset: false
    blocks:
    - material: COAL_ORE
      percent: 99.0
    - material: DIAMOND_ORE
      percent: 1.0
```

- `mines.yml` is written on every change (create, set, timer, reset start, reset completion,
  broadcast override change and delete) and on shutdown, again using a temporary file and atomic
  replace.
- `timer-seconds` is the reset interval (`0` means no timer) and `next-reset-at` is the epoch
  milliseconds of the next automatic reset. On startup, after `/sponge reload` and after a crash,
  the countdown continues from `next-reset-at`; when that time has already passed, the mine
  resets as soon as its world is available.
- `pending-reset` is `true` while a fill is running or was interrupted. An interrupted fill
  starts again at the next startup or reload and is saved as `false` once all blocks are placed.
- `permission` is the node required to break blocks inside the mine (new mines get
  `sponge.mine.<name>`). An empty value or `none` means every player can mine there. Mines from
  older versions without this field get `sponge.mine.<name>` and are saved with the field on
  startup; an invalid value falls back to the default node with a console warning. The node is
  registered with Bukkit's `PluginManager` while at least one mine uses it, so permission
  plugins such as LuckPerms show it in `/lp tree` and tab completion.
- `broadcast-reset`, `reset-radius`, `reset-broadcast`, `reset-manual` and `reset-actionbar` are
  optional per-mine overrides. Fields that are absent use the global `mines.*` values from
  `config.yml`; `/sponge mine broadcast <name> reset` removes all five fields. Invalid override
  values are skipped with a console warning and the config.yml value is used instead.
- Entries with a bad name, missing coordinates, a volume above the hard limit or unknown blocks
  are skipped with a warning in the server console; percentages that do not add up to 100 are
  still used as relative weights. A corrupt file on startup is moved aside as
  `mines.yml.corrupt-<timestamp>` and the server starts with no mines; during `/sponge reload` an
  unreadable file is moved aside the same way and the previously loaded mines stay active (they
  are written back to `mines.yml` on the next change or shutdown).

Duel arenas are stored in `plugins/SpongeKits/arenas.yml`:

```yaml
arenas:
  default:
    pos1:
      world: world
      x: 100
      y: 64
      z: 100
    pos2:
      world: world
      x: 124
      y: 80
      z: 124
    spawn1:
      world: world
      x: 103.5
      y: 65.0
      z: 112.5
      yaw: 90.0
      pitch: 0.0
    spawn2:
      world: world
      x: 120.5
      y: 65.0
      z: 112.5
      yaw: -90.0
      pitch: 0.0
```

- `arenas.yml` is created from the bundled default on first start and saved on every
  `/duel admin setpos1|setpos2|setspawn1|setspawn2` change. `/duel admin reload` and
  `/sponge reload` read it again; arena locks of running duels stay active during a reload.
- Each arena needs both region corners in the same loaded world and two spawns inside that
  region. Invalid or incomplete arenas are skipped when a duel looks for a free arena and are
  reported with their exact reasons by `/duel admin info [arena]`.
- A corrupt `arenas.yml` on reload reports failure and keeps the previously loaded arenas.

## Building

```bash
mvn -B -ntp clean package
```

The plugin jar is written to `target/SpongeKits-2.2.2.jar`. Copy it into the server's `plugins/`
folder and restart the server. The build uses `-Xlint:all` and compiles without warnings.
PlaceholderAPI `2.11.6` is a `provided` (compile-only) dependency, so it is not downloaded or
bundled at runtime; install it on the server only if you want to use `%sponge_...%` placeholders.

## GitHub Actions

`.github/workflows/build.yml` runs on every push to `main` (and can be started manually from the
Actions tab):

1. Checks out the repository and sets up Java 21 (Temurin) with Maven caching.
2. Builds the plugin with `mvn -B -ntp clean package`.
3. Reads the version from `pom.xml` (`2.2.2`).
4. Uploads `target/SpongeKits-*.jar` as a workflow artifact named **SpongeKits**.
5. Publishes the jar on a versioned release tagged `v<version>` (for example **v2.2.2**,
   `https://github.com/49TB/Spongekits/releases/tag/v2.2.2`) and marks it as the latest release,
   so the plugin can be downloaded as a plain `.jar` without the artifact zip. Older releases such
   as the previous `latest` build stay online unchanged.
