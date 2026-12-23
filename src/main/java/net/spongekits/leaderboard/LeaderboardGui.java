package net.spongekits.leaderboard;

import com.destroystokyo.paper.profile.PlayerProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.economy.EconomyManager;
import net.spongekits.stats.StatEntry;
import net.spongekits.stats.StatType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.UUID;

/**
 * A paginated stat leaderboard chest menu for one stat and one player.
 *
 * <p>Every stat uses the same layout as the classic baltop menu. The menu uses the
 * {@link InventoryHolder} pattern: every click and drag in a view whose top inventory is held
 * by this class is cancelled by {@link LeaderboardGuiManager}. Slots 0 to 44 hold the ranked
 * player heads of the current page. The bottom row (slots 45 to 53) holds the navigation bar,
 * which is drawn immediately when a page is shown.</p>
 *
 * <p>Every text, the stat title and the number format come from {@code config.yml}. Turning a
 * page creates a new inventory so the title can show the new page placeholders. Only one
 * animation runs per menu: {@link #showPage(int, boolean)} and {@link #markClosed()} cancel
 * the previous task, and every tick checks that this menu is still the player's open menu.</p>
 */
public final class LeaderboardGui implements InventoryHolder {

    /** Menu size: 6 rows. */
    public static final int SIZE = 54;
    /** Number of ranked players per page: the top 5 rows. */
    public static final int PAGE_SIZE = 45;
    /** Previous page button, first slot of the bottom navigation row. */
    public static final int PREVIOUS_SLOT = 45;
    /** Page info item. */
    public static final int INFO_SLOT = 49;
    /** Center of the ranked area: holds the empty-state item when the leaderboard has no players. */
    public static final int EMPTY_SLOT = 22;
    /** Next page button, last slot of the bottom navigation row. */
    public static final int NEXT_SLOT = 53;

    private final Plugin plugin;
    private final Player owner;
    private final UUID ownerId;
    private final EconomyManager economy;
    private final HeadProfileCache heads;
    private final PluginConfig config;
    private final StatType stat;
    private Inventory inventory;

    private int page = 1;
    private int totalPages = 1;
    private List<StatEntry> pageEntries = List.of();
    /** Number of entries of the current page already placed by the animation. */
    private int shownEntries;
    private BukkitTask animationTask;
    private boolean closed;

    public LeaderboardGui(Plugin plugin, Player owner, EconomyManager economy, HeadProfileCache heads,
                          PluginConfig config, StatType stat) {
        this.plugin = plugin;
        this.owner = owner;
        this.ownerId = owner.getUniqueId();
        this.economy = economy;
        this.heads = heads;
        this.config = config;
        this.stat = stat;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public Player getOwner() {
        return owner;
    }

    public UUID getOwnerId() {
        return ownerId;
    }

    public StatType getStat() {
        return stat;
    }

    public boolean isOwner(Player player) {
        return ownerId.equals(player.getUniqueId());
    }

    public int getPage() {
        return page;
    }

    public int getTotalPages() {
        return totalPages;
    }

    /**
     * Opens this menu for its owner. Call {@link #showPage(int)} first.
     */
    public void open() {
        owner.openInventory(inventory);
    }

    /**
     * Shows a page without reopening the current inventory.
     */
    public void showPage(int requestedPage) {
        showPage(requestedPage, false);
    }

    /**
     * Shows a page: loads the leaderboard, creates an inventory with the configured title for
     * the new page, draws the bottom navigation row and starts the fill animation. Any running
     * animation is cancelled first, so an old page can never overwrite the new one.
     *
     * @param requestedPage the page to show
     * @param reopen whether to open the new inventory for the owner (used when turning pages)
     */
    public void showPage(int requestedPage, boolean reopen) {
        cancelAnimation();
        List<StatEntry> all = economy.getLeaderboard(stat);
        totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(1, Math.min(requestedPage, totalPages));
        int from = (page - 1) * PAGE_SIZE;
        int to = Math.min(all.size(), from + PAGE_SIZE);
        pageEntries = List.copyOf(all.subList(from, to));
        shownEntries = 0;

        inventory = Bukkit.createInventory(this, SIZE, createTitle());
        renderNavigationBar();
        if (pageEntries.isEmpty()) {
            inventory.setItem(EMPTY_SLOT, createEmptyItem());
        }

        if (reopen && !closed && owner.isOnline()
                && owner.getOpenInventory().getTopInventory().getHolder() == this) {
            owner.openInventory(inventory);
        }
        if (!closed && !pageEntries.isEmpty()) {
            if (config.leaderboardAnimationEnabled()) {
                long ticksPerHead = config.leaderboardAnimationTicksPerHead();
                animationTask = Bukkit.getScheduler().runTaskTimer(plugin, this::animateTick,
                        ticksPerHead, ticksPerHead);
            } else {
                while (shownEntries < pageEntries.size()) {
                    placeEntry(shownEntries);
                    shownEntries++;
                }
            }
        }
    }

    /**
     * Rebuilds this menu after {@code /sponge reload}, keeping the current page.
     */
    public void reloadDisplay() {
        if (!closed && owner.isOnline() && owner.getOpenInventory().getTopInventory().getHolder() == this) {
            showPage(page, true);
        }
    }

    /**
     * Rebuilds an already shown head after its skin profile finished loading. Entries that the
     * animation has not placed yet pick up the profile when they appear.
     */
    public void refreshHead(UUID uuid) {
        if (closed || inventory == null) {
            return;
        }
        for (int index = 0; index < shownEntries && index < pageEntries.size(); index++) {
            StatEntry entry = pageEntries.get(index);
            if (entry.uuid().equals(uuid)) {
                inventory.setItem(index, createHead(entry, rankOf(index)));
            }
        }
    }

    /**
     * Cancels the running fill animation, if any.
     */
    public void cancelAnimation() {
        if (animationTask != null) {
            animationTask.cancel();
            animationTask = null;
        }
    }

    /**
     * Marks the menu as closed and stops its animation.
     */
    public void markClosed() {
        closed = true;
        cancelAnimation();
    }

    // ------------------------------------------------------------------ rendering

    private Component createTitle() {
        return config.component("leaderboard-stats." + stat.key() + ".gui-title",
                withStat(
                        Placeholder.unparsed("player", owner.getName()),
                        Placeholder.unparsed("page", Integer.toString(page)),
                        Placeholder.unparsed("max_page", Integer.toString(totalPages)),
                        Placeholder.unparsed("total_pages", Integer.toString(totalPages))));
    }

    private void renderNavigationBar() {
        ItemStack pane = createPane(Material.BLACK_STAINED_GLASS_PANE);
        for (int slot = PREVIOUS_SLOT; slot < SIZE; slot++) {
            inventory.setItem(slot, pane);
        }
        if (page > 1) {
            inventory.setItem(PREVIOUS_SLOT, createPageButton("leaderboard-gui.prev-page", page - 1));
        }
        inventory.setItem(INFO_SLOT, createPageInfo());
        if (page < totalPages) {
            inventory.setItem(NEXT_SLOT, createPageButton("leaderboard-gui.next-page", page + 1));
        }
    }

    private void animateTick() {
        if (closed || !owner.isOnline() || owner.getOpenInventory().getTopInventory().getHolder() != this) {
            cancelAnimation();
            return;
        }
        if (shownEntries >= pageEntries.size()) {
            cancelAnimation();
            return;
        }
        // Place exactly one head per animation tick (ticks-per-head is the task period).
        placeEntry(shownEntries);
        shownEntries++;
        float volume = config.leaderboardAnimationVolume();
        float startPitch = config.leaderboardAnimationStartPitch();
        float endPitch = config.leaderboardAnimationEndPitch();
        if (volume > 0.0f) {
            float progress = pageEntries.size() <= 1
                    ? 1.0f
                    : (float) (shownEntries - 1) / (float) (pageEntries.size() - 1);
            float pitch = startPitch + (endPitch - startPitch) * progress;
            owner.playSound(owner.getLocation(), config.leaderboardAnimationSound(), volume, pitch);
        }
        if (shownEntries >= pageEntries.size()) {
            cancelAnimation();
        }
    }

    private void placeEntry(int index) {
        StatEntry entry = pageEntries.get(index);
        inventory.setItem(index, createHead(entry, rankOf(index)));
    }

    private int rankOf(int index) {
        return (page - 1) * PAGE_SIZE + index + 1;
    }

    private static ItemStack createPane(Material material) {
        ItemStack pane = new ItemStack(material);
        pane.editMeta(meta -> {
            meta.displayName(Component.empty());
            meta.setHideTooltip(true);
        });
        return pane;
    }

    private ItemStack createPageButton(String path, int targetPage) {
        TagResolver[] resolvers = withStat(
                Placeholder.unparsed("player", owner.getName()),
                Placeholder.unparsed("page", Integer.toString(targetPage)),
                Placeholder.unparsed("current_page", Integer.toString(page)),
                Placeholder.unparsed("max_page", Integer.toString(totalPages)),
                Placeholder.unparsed("total_pages", Integer.toString(totalPages)));
        ItemStack item = new ItemStack(Material.ARROW);
        item.editMeta(meta -> {
            meta.displayName(config.itemComponent(path + ".name", resolvers));
            meta.lore(config.itemLore(path + ".lore", resolvers));
        });
        return item;
    }

    private ItemStack createPageInfo() {
        TagResolver[] base = withStat(
                Placeholder.unparsed("player", owner.getName()),
                Placeholder.unparsed("page", Integer.toString(page)),
                Placeholder.unparsed("max_page", Integer.toString(totalPages)),
                Placeholder.unparsed("total_pages", Integer.toString(totalPages)));
        Component rankSummary;
        if (pageEntries.isEmpty()) {
            rankSummary = config.itemComponent("leaderboard-gui.page-info.empty-rank-summary", base);
        } else {
            TagResolver[] rankResolvers = withStat(
                    Placeholder.unparsed("player", owner.getName()),
                    Placeholder.unparsed("first_rank", Integer.toString(rankOf(0))),
                    Placeholder.unparsed("last_rank", Integer.toString(rankOf(pageEntries.size() - 1))),
                    Placeholder.unparsed("page", Integer.toString(page)),
                    Placeholder.unparsed("max_page", Integer.toString(totalPages)),
                    Placeholder.unparsed("total_pages", Integer.toString(totalPages)));
            rankSummary = config.itemComponent("leaderboard-gui.page-info.rank-summary", rankResolvers);
        }
        TagResolver[] resolvers = withStat(
                Placeholder.unparsed("player", owner.getName()),
                Placeholder.unparsed("page", Integer.toString(page)),
                Placeholder.unparsed("max_page", Integer.toString(totalPages)),
                Placeholder.unparsed("total_pages", Integer.toString(totalPages)),
                Placeholder.component("rank_summary", rankSummary));

        ItemStack item = new ItemStack(Material.PAPER);
        item.editMeta(meta -> {
            meta.displayName(config.itemComponent("leaderboard-gui.page-info.name", resolvers));
            meta.lore(config.itemLore("leaderboard-gui.page-info.lore", resolvers));
        });
        return item;
    }

    private ItemStack createEmptyItem() {
        TagResolver[] resolvers = withStat(
                Placeholder.unparsed("player", owner.getName()),
                Placeholder.unparsed("page", Integer.toString(page)),
                Placeholder.unparsed("max_page", Integer.toString(totalPages)),
                Placeholder.unparsed("total_pages", Integer.toString(totalPages)));
        String materialName = config.string("leaderboard-gui.empty.material", "PAPER");
        Material material = materialName == null ? null : Material.matchMaterial(materialName.trim());
        if (material == null || !material.isItem() || material.isAir()) {
            material = Material.PAPER;
        }
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(config.itemComponent("leaderboard-gui.empty.name", resolvers));
            meta.lore(config.itemLore("leaderboard-gui.empty.lore", resolvers));
        });
        return item;
    }

    private ItemStack createHead(StatEntry entry, int rank) {
        String displayName = entry.name().isEmpty() ? config.string("leaderboard-gui.unknown-player") : entry.name();
        TagResolver[] resolvers = withStat(
                Placeholder.unparsed("player", displayName),
                Placeholder.unparsed("rank", Integer.toString(rank)),
                Placeholder.unparsed("value", config.formatStat(stat, entry.value())),
                Placeholder.unparsed("raw_value", config.rawStat(stat, entry.value())));
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        PlayerProfile profile = heads.profileFor(entry.uuid(), entry.name().isEmpty() ? null : entry.name());
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        if (meta != null) {
            meta.displayName(config.itemComponent("leaderboard-gui.head.name", resolvers));
            meta.lore(config.itemLore("leaderboard-gui.head.lore", resolvers));
            if (profile != null) {
                meta.setPlayerProfile(profile);
            }
            head.setItemMeta(meta);
        }
        return head;
    }

    private TagResolver[] withStat(TagResolver... extra) {
        TagResolver[] base = config.statResolvers(stat);
        TagResolver[] all = new TagResolver[base.length + extra.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(extra, 0, all, base.length, extra.length);
        return all;
    }
}
