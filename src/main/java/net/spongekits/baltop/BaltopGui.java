package net.spongekits.baltop;

import com.destroystokyo.paper.profile.PlayerProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.spongekits.economy.EconomyManager;
import net.spongekits.economy.LeaderboardEntry;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The Sponge Baltop chest menu. One instance belongs to one open menu of one player.
 *
 * <p>The menu uses the {@link InventoryHolder} pattern: every click and drag in a view whose
 * top inventory is held by this class is cancelled by {@link BaltopGuiManager}. Slots 0 to 44
 * hold the ranked player heads of the current page. The bottom row (slots 45 to 53) holds the
 * navigation bar, which is drawn immediately when a page is shown.</p>
 *
 * <pre>
 * Row 1-5: [Head #1 ] [Head #2 ] ... [Head #45]   (filled one by one by a short animation)
 * Row 6:   [Prev] [ ] [ ] [ ] [Page X / Y] [ ] [ ] [ ] [Next]
 * </pre>
 *
 * <p>Only one animation runs per menu: {@link #showPage(int)} and {@link #markClosed()} cancel
 * the previous task, and every tick checks that this menu is still the player's open menu.
 * Sounds therefore stop as soon as the player closes the menu or turns to another page.</p>
 */
public final class BaltopGui implements InventoryHolder {

    /** Menu size: 6 rows. */
    public static final int SIZE = 54;
    /** Number of ranked players per page: the top 5 rows. */
    public static final int PAGE_SIZE = 45;
    /** Previous page button, first slot of the bottom navigation row. */
    public static final int PREVIOUS_SLOT = 45;
    /** Page info item. */
    public static final int INFO_SLOT = 49;
    /** Next page button, last slot of the bottom navigation row. */
    public static final int NEXT_SLOT = 53;

    /** Heads placed per animation tick: 3 per tick fills 45 slots in 15 ticks (about 0.75 s). */
    private static final int HEADS_PER_TICK = 3;
    private static final long ANIMATION_DELAY_TICKS = 1L;
    private static final long ANIMATION_PERIOD_TICKS = 1L;
    private static final float POP_VOLUME = 0.4f;
    private static final float POP_MIN_PITCH = 0.8f;
    private static final float POP_MAX_PITCH = 1.6f;

    private static final Component TITLE =
            Text.parse("<gradient:#FFE090:#FFC326><bold>Sponge Baltop</bold></gradient>");

    private final Plugin plugin;
    private final Player owner;
    private final UUID ownerId;
    private final EconomyManager economy;
    private final HeadProfileCache heads;
    private final Inventory inventory;

    private int page = 1;
    private int totalPages = 1;
    private List<LeaderboardEntry> pageEntries = List.of();
    /** Number of entries of the current page already placed by the animation. */
    private int shownEntries;
    private BukkitTask animationTask;
    private boolean closed;

    public BaltopGui(Plugin plugin, Player owner, EconomyManager economy, HeadProfileCache heads) {
        this.plugin = plugin;
        this.owner = owner;
        this.ownerId = owner.getUniqueId();
        this.economy = economy;
        this.heads = heads;
        this.inventory = Bukkit.createInventory(this, SIZE, TITLE);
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
     * Opens this menu for its owner.
     */
    public void open() {
        owner.openInventory(inventory);
    }

    /**
     * Shows a page: redraws the bottom navigation row at once, clears the head area and starts
     * the fill animation for the page's entries. Any running animation is cancelled first, so
     * an old page can never overwrite the new one.
     */
    public void showPage(int requestedPage) {
        cancelAnimation();
        List<LeaderboardEntry> all = economy.getLeaderboard();
        totalPages = Math.max(1, (all.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        page = Math.max(1, Math.min(requestedPage, totalPages));
        int from = (page - 1) * PAGE_SIZE;
        int to = Math.min(all.size(), from + PAGE_SIZE);
        pageEntries = List.copyOf(all.subList(from, to));
        shownEntries = 0;

        for (int slot = 0; slot < PAGE_SIZE; slot++) {
            inventory.setItem(slot, null);
        }
        renderNavigationBar();
        if (!closed && !pageEntries.isEmpty()) {
            animationTask = Bukkit.getScheduler().runTaskTimer(plugin, this::animateTick,
                    ANIMATION_DELAY_TICKS, ANIMATION_PERIOD_TICKS);
        }
    }

    /**
     * Rebuilds an already shown head after its skin profile finished loading. Entries that the
     * animation has not placed yet pick up the profile when they appear.
     */
    public void refreshHead(UUID uuid) {
        if (closed) {
            return;
        }
        for (int index = 0; index < shownEntries && index < pageEntries.size(); index++) {
            LeaderboardEntry entry = pageEntries.get(index);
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

    private void renderNavigationBar() {
        ItemStack pane = createPane(Material.BLACK_STAINED_GLASS_PANE);
        for (int slot = PREVIOUS_SLOT; slot < SIZE; slot++) {
            inventory.setItem(slot, pane);
        }
        if (page > 1) {
            inventory.setItem(PREVIOUS_SLOT, createPageButton("Previous Page", page - 1));
        }
        inventory.setItem(INFO_SLOT, createPageInfo());
        if (page < totalPages) {
            inventory.setItem(NEXT_SLOT, createPageButton("Next Page", page + 1));
        }
    }

    private void animateTick() {
        if (closed || !owner.isOnline() || owner.getOpenInventory().getTopInventory().getHolder() != this) {
            cancelAnimation();
            return;
        }
        int placedThisTick = 0;
        while (placedThisTick < HEADS_PER_TICK && shownEntries < pageEntries.size()) {
            placeEntry(shownEntries);
            shownEntries++;
            placedThisTick++;
        }
        if (placedThisTick > 0) {
            // One soft pop per tick, with the pitch rising as the page fills up.
            float progress = (float) shownEntries / (float) pageEntries.size();
            float pitch = POP_MIN_PITCH + (POP_MAX_PITCH - POP_MIN_PITCH) * progress;
            owner.playSound(owner.getLocation(), Sound.ENTITY_ITEM_PICKUP, POP_VOLUME, pitch);
        }
        if (shownEntries >= pageEntries.size()) {
            cancelAnimation();
        }
    }

    private void placeEntry(int index) {
        LeaderboardEntry entry = pageEntries.get(index);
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

    private ItemStack createPageButton(String name, int targetPage) {
        ItemStack item = new ItemStack(Material.ARROW);
        item.editMeta(meta -> {
            meta.displayName(Text.parse("<!italic><bold><gradient:#FFE090:#FFC326>" + name + "</gradient></bold>"));
            meta.lore(List.of(
                    Text.parse("<!italic><#555555>| <gray>Open page <white><page></white> of <white><pages></white>.",
                            Placeholder.unparsed("page", Integer.toString(targetPage)),
                            Placeholder.unparsed("pages", Integer.toString(totalPages))),
                    Component.empty(),
                    Text.parse("<!italic><green>Click to open.</green>")));
        });
        return item;
    }

    private ItemStack createPageInfo() {
        ItemStack item = new ItemStack(Material.PAPER);
        item.editMeta(meta -> {
            meta.displayName(Text.parse("<!italic><bold><gradient:#FFE090:#FFC326>Page <page> / <pages></gradient></bold>",
                    Placeholder.unparsed("page", Integer.toString(page)),
                    Placeholder.unparsed("pages", Integer.toString(totalPages))));
            List<Component> lore = new ArrayList<>();
            if (pageEntries.isEmpty()) {
                lore.add(Text.parse("<!italic><#555555>| <gray>No ranked players yet."));
            } else {
                lore.add(Text.parse("<!italic><#555555>| <gray>Showing ranks <white><first></white> to <white><last></white>.",
                        Placeholder.unparsed("first", Integer.toString(rankOf(0))),
                        Placeholder.unparsed("last", Integer.toString(rankOf(pageEntries.size() - 1)))));
            }
            lore.add(Text.parse("<!italic><#555555>| <gray>Sorted by balance, highest first."));
            meta.lore(lore);
        });
        return item;
    }

    private ItemStack createHead(LeaderboardEntry entry, int rank) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        PlayerProfile profile = heads.profileFor(entry.uuid(), entry.name());
        head.editMeta(SkullMeta.class, meta -> {
            meta.displayName(Text.parse("<!italic><white><player> <gray>(#<rank>)",
                    Placeholder.unparsed("player", entry.name()),
                    Placeholder.unparsed("rank", Integer.toString(rank))));
            meta.lore(List.of(Text.parse("<!italic><gray>Balance: <green><balance>",
                    Placeholder.unparsed("balance", Text.amount(entry.balance())))));
            if (profile != null) {
                meta.setPlayerProfile(profile);
            }
        });
        return head;
    }
}
