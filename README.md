# SpongeKits

A standalone virtual and physical coin economy plugin for **Paper 1.21.11** (Java 21). SpongeKits
needs no Vault and no other economy plugin: player balances are stored in a flat YAML file, coins
can be withdrawn as tagged items and deposited back, players can spend coins in a configurable
shop, and every player kill in PvP pays the killer **+1 coin**.

## Features

- **Virtual balance** for every player, stored by UUID, with the last known player name cached so
  `/sponge bal <player>` also works for offline players who have joined before.
- **PvP kill reward**: when a player is killed by another player, the killer receives **+1 coin**
  with a chat message and an action bar confirmation.
- **Bank GUI** (`/sponge bank`): live balance display, withdraw and deposit buttons, all protected
  against item theft and duplication.
- **Player payments** (`/sponge pay <player> <amount>`): send virtual coins to an online or
  previously joined offline player in one atomic step. Amounts accept shorthand such as
  `10k`, `1.5m`, `2b` and `1t`, and comma numbers such as `1,000`.
- **Flexible number formatting**: display numbers in `SHORT` mode (`1.5K`, `250K`, `9.96B`,
  `1.2T`) or `COMMAS` mode (`1,500`, `250,000`, `9,960,000,000`), with optional per-place
  overrides for balances and the leaderboard.
- **Full config (`config.yml`)**: change every message, prefix, GUI title, item name, lore line,
  button status and number setting. MiniMessage tags, legacy `&` codes and `&#RRGGBB` hex colors
  all work. Run `/sponge reload` to apply edits without restarting the server.
- **Animated leaderboard** (`/sponge baltop`): a paginated chest menu with the richest players on
  player heads, filled in with a short pop-in animation, page arrows and sound effects.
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
  final synchronous save on shutdown.

## Download

- **Direct jar (recommended):** open the [latest release](https://github.com/49TB/Spongekits/releases/latest)
  and download `SpongeKits-1.0.0.jar`. The release asset is the plain jar file, not a zip archive.
- **Actions artifact:** every push to `main` also uploads the jar as the `SpongeKits` artifact on
  the workflow run. GitHub always wraps artifacts in a `.zip`, and some browsers or antivirus
  tools flag that zip. If that happens, use the release asset instead.

## Requirements

- Paper **1.21.11** (also works on forks that provide the same API)
- Java **21**

## Commands

| Command | Description | Permission |
| --- | --- | --- |
| `/sponge` | Shows the help page. | `sponge.use` or `sponge.admin` |
| `/sponge bank` | Opens the Sponge Bank menu. | `sponge.use` |
| `/sponge bal` | Shows your own coin balance. | `sponge.use` |
| `/sponge bal <player>` | Shows another player's balance (online or previously joined offline players). | `sponge.use` |
| `/sponge pay <player> <amount>` | Sends virtual coins to another player. | `sponge.use` |
| `/sponge baltop` | Opens the animated leaderboard menu. | `sponge.use` |
| `/sponge shop` | Opens the Sponge shop menu. | `sponge.use` |
| `/sponge give <player> <amount>` | Adds coins to a player's balance (admin helper). | `sponge.admin` |
| `/sponge set <player> <amount>` | Sets a player's balance exactly (admin helper). `0` is allowed. | `sponge.admin` |
| `/sponge reload` | Reloads `config.yml` and `shop.yml` live without a restart. | `sponge.admin` |

Amount arguments accept plain numbers (`1000`), comma numbers (`1,000`), and case-insensitive
suffixes: `k` = thousand, `m` = million, `b` = billion, `t` = trillion (`10k`, `1.5m`, `2b`,
`9.96b`, `1t`). Negative numbers, `NaN`, `Infinity`, overflow and non-zero values under 1 coin
(such as `0.5`) are rejected. Fractional remainders are truncated.

Tab completion suggests subcommands, known player names and amount examples (`100`, `1k`,
`10k`, `100k`, `1m`) according to the sender's permissions.

### Permissions

| Permission | Default | Description |
| --- | --- | --- |
| `sponge.use` | Everyone | Use `/sponge bank`, `/sponge bal`, `/sponge pay`, `/sponge baltop` and `/sponge shop`. |
| `sponge.admin` | Operators | Use `/sponge give`, `/sponge set` and `/sponge reload`. Includes `sponge.use`. |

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

## Baltop GUI

Run `/sponge baltop` to open a 6-row (54-slot) leaderboard menu:

```
Row 1-5: [Head #1 ] [Head #2 ] ... [Head #45]
Row 6:   [Prev] [ ] [ ] [ ] [Page X / Y] [ ] [ ] [ ] [Next]
```

- **Ranked heads (slots 0-44):** the top 45 players per page, sorted from the highest balance to
  the lowest. Page 1 shows ranks `#1` to `#45`, page 2 shows `#46` to `#90`, and so on. Each head
  shows `<PlayerName> (#<Rank>)` and a lore line `Balance: <formatted balance>` using the
  configured number format (default `SHORT`, for example `1.5K`; switch to `COMMAS` for `1,500`).
- **Fill animation:** heads pop in 3 at a time, one tick apart, so a full page fills in about
  0.75 seconds. Each tick plays a soft item-pickup sound whose pitch rises from `0.8` to `1.6` as
  the page fills up. The animation task is cancelled immediately when the menu closes or the page
  changes, so sounds never continue after the menu is closed.
- **Navigation bar (slots 45-53, drawn at once):** slot 45 is a **Previous Page** arrow when
  `page > 1`, slot 49 is the **Page X / Y** info item, and slot 53 is a **Next Page** arrow when
  more ranked players exist. Turning a page plays the book page-turn sound and starts the fill
  animation for the new page.
- **Skins without lag:** online players use their current profile. For offline players a profile
  is created with `Bukkit.createProfile(uuid, name)` and updated asynchronously with `.update()`, then
  cached, so opening the menu never blocks the server thread. A head is redrawn as soon as its
  profile finishes loading.
- **Caching:** the sorted leaderboard is cached for 7 seconds and rebuilt after any balance or
  name change, so repeated or spammed `/sponge baltop` commands stay cheap.
- **Protection:** like the bank, the menu uses its own `InventoryHolder`; every click and drag is
  cancelled. Only a plain left or right click on an available page arrow turns the page.
- Zero balances are included: every player who has joined the server has an account and appears
  on the leaderboard, ranked below players with coins.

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
user-facing text and number setting:

- **General and economy messages:** `prefix`, `no-permission`, `player-only`, `player-not-found`,
  `invalid-amount`, `not-enough-coins`, `cannot-pay-self`, `reload-success`, `kill-reward`,
  `bal-self`, `bal-other`, `pay-sent`, `pay-received`, `admin-give`, `admin-set`, plus the help page
  and command usage strings.
- **Physical coin:** `coin-item.name` and `coin-item.lore`.
- **Bank GUI:** title, balance item, all eight withdraw/deposit button names and lore lines, button
  status texts and action bar messages.
- **Baltop GUI:** title, player head name and lore, previous/next page buttons, page info item and
  summary lines, and the fallback name for accounts without a known player name.
- **Shop GUI and messages:** `shop-gui` titles, category extra lore, item price and action lore,
  balance item, page arrows and back button; top-level `shop-purchased`, `shop-not-enough-coins`,
  `shop-inventory-full-dropped` and `shop-purchase-failed` messages.
- **Number format:** `number-format.mode` (`SHORT` or `COMMAS`), `number-format.short-decimals`
  (0-4, trailing zeros are always removed), `number-format.balance-mode` and
  `number-format.baltop-mode` (each `DEFAULT`, `SHORT` or `COMMAS`).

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

Edit either file, then run `/sponge reload` in game or from the console (requires `sponge.admin`).
Changes apply immediately to messages, new items, open bank menus, open leaderboard menus and open
shop menus. If either file has a YAML error, the reload fails with a clear message and the
previous settings stay active; the error is written to the server console.

## Storage

Balances are stored in `plugins/SpongeKits/balances.yml`:

```yaml
version: 1
players:
  <uuid>:
    name: Steve
    balance: 42
```

- Balances are `long` values, default `0`, with a maximum of `1,000,000,000,000,000` coins.
- Player names are cached in the same file, which enables offline `/sponge bal <player>` lookups
  and tab completion; a joining player's name and balance are recorded automatically.
- Every change queues an asynchronous save on one background thread; changes made in quick
  succession are merged into the next save, and saves never overlap.
- Each save writes a temporary file and then moves it over `balances.yml` (atomic where the file
  system supports it), so a crash cannot leave a half-written file.
- On shutdown the plugin waits for pending saves and writes a final snapshot synchronously.
- A file that cannot be read is moved aside as `balances.yml.corrupt-<timestamp>` instead of being
  overwritten.

## Building

```bash
mvn -B -ntp clean package
```

The plugin jar is written to `target/SpongeKits-1.0.0.jar`. Copy it into the server's `plugins/`
folder and restart the server. The build uses `-Xlint:all` and compiles without warnings.

## GitHub Actions

`.github/workflows/build.yml` runs on every push to `main` (and can be started manually from the
Actions tab):

1. Checks out the repository and sets up Java 21 (Temurin) with Maven caching.
2. Builds the plugin with `mvn -B -ntp clean package`.
3. Uploads `target/SpongeKits-*.jar` as a workflow artifact named **SpongeKits**.
4. Publishes the jar as a release asset on the rolling **latest** release
   (`https://github.com/49TB/Spongekits/releases/latest`), so the plugin can be downloaded as a
   plain `.jar` without the artifact zip.
