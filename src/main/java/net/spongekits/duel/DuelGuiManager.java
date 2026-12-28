package net.spongekits.duel;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Builds and protects every duel menu: the 27-slot duel configuration menu,
 * the settings sub-menu and the read-only inventory preview. Clicking the CLOCK
 * item opens Paper's native dialog with the number-range match length slider.
 */
public final class DuelGuiManager implements Listener {

    public static final int CONFIG_SIZE = 27;
    public static final int CONFIG_SETTINGS_SLOT = 11;
    public static final int CONFIG_HEAD_SLOT = 13;
    public static final int CONFIG_LENGTH_SLOT = 15;
    public static final int CANCEL_SLOT = 20;
    public static final int CONFIRM_SLOT = 24;

    public static final int SETTINGS_KEEP_INVENTORY_SLOT = 11;
    public static final int SETTINGS_BUILDING_SLOT = 13;
    public static final int SETTINGS_REKIT_SLOT = 15;

    public static final int PREVIEW_SIZE = 45;
    private static final int BUTTON_WIDTH = 100;
    private static final String SLIDER_KEY = "first_to";

    private final Plugin plugin;
    private final PluginConfig config;
    private final DuelManager duelManager;

    public DuelGuiManager(Plugin plugin, PluginConfig config, DuelManager duelManager) {
        this.plugin = plugin;
        this.config = config;
        this.duelManager = duelManager;
    }

    // ------------------------------------------------------------------ holders

    /** Holder of the main duel configuration menu. */
    public static final class ConfigHolder implements InventoryHolder {
        private final UUID ownerId;
        private final UUID targetId;
        private final String targetName;
        private final DuelSettings settings;
        private Inventory inventory;

        ConfigHolder(UUID ownerId, UUID targetId, String targetName, DuelSettings settings) {
            this.ownerId = ownerId;
            this.targetId = targetId;
            this.targetName = targetName;
            this.settings = settings;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        public UUID getOwnerId() {
            return ownerId;
        }
    }

    /** Holder of the settings sub-menu. */
    public static final class SettingsHolder implements InventoryHolder {
        private final UUID ownerId;
        private final UUID targetId;
        private final String targetName;
        private final DuelSettings applied;
        private DuelSettings pending;
        private Inventory inventory;

        SettingsHolder(UUID ownerId, UUID targetId, String targetName, DuelSettings applied, DuelSettings pending) {
            this.ownerId = ownerId;
            this.targetId = targetId;
            this.targetName = targetName;
            this.applied = applied;
            this.pending = pending;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        public UUID getOwnerId() {
            return ownerId;
        }
    }

    /** Holder of the read-only 45-slot inventory preview. */
    public static final class PreviewHolder implements InventoryHolder {
        private final UUID ownerId;
        private final String targetName;
        private Inventory inventory;

        PreviewHolder(UUID ownerId, String targetName) {
            this.ownerId = ownerId;
            this.targetName = targetName;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }

        public UUID getOwnerId() {
            return ownerId;
        }
    }

    // ------------------------------------------------------------------ menus

    /** Opens the main 27-slot duel configuration menu for a target player. */
    public void openConfigGui(Player viewer, Player target, DuelSettings settings) {
        if (viewer == null || target == null || !viewer.isOnline()) {
            return;
        }
        ConfigHolder holder = new ConfigHolder(viewer.getUniqueId(), target.getUniqueId(), target.getName(), settings);
        TagResolver[] resolvers = targetResolvers(target, settings);
        Inventory inventory = Bukkit.createInventory(holder, CONFIG_SIZE,
                config.component("duels.gui.main.title", resolvers));
        holder.inventory = inventory;
        renderConfig(holder, target, resolvers);
        viewer.openInventory(inventory);
    }

    private void renderConfig(ConfigHolder holder, Player target, TagResolver[] resolvers) {
        Inventory inventory = holder.inventory;
        fill(inventory, config.string("duels.gui.main.filler-material", "BLACK_STAINED_GLASS_PANE"),
                Material.BLACK_STAINED_GLASS_PANE, config.itemComponent("duels.gui.main.filler-name", resolvers));

        inventory.setItem(CONFIG_SETTINGS_SLOT, item(
                config.string("duels.gui.main.settings.material", "PAPER"), Material.PAPER,
                "duels.gui.main.settings.name", "duels.gui.main.settings.lore", resolvers));

        inventory.setItem(CONFIG_HEAD_SLOT, headItem(target, resolvers));

        inventory.setItem(CONFIG_LENGTH_SLOT, item(
                config.string("duels.gui.main.length.material", "CLOCK"), Material.CLOCK,
                "duels.gui.main.length.name", "duels.gui.main.length.lore", resolvers));

        inventory.setItem(CANCEL_SLOT, item(Material.RED_STAINED_GLASS_PANE.name(), Material.RED_STAINED_GLASS_PANE,
                "duels.gui.main.cancel.name", "duels.gui.main.cancel.lore", resolvers));
        inventory.setItem(CONFIRM_SLOT, item(Material.LIME_STAINED_GLASS_PANE.name(), Material.LIME_STAINED_GLASS_PANE,
                "duels.gui.main.confirm.name", "duels.gui.main.confirm.lore", resolvers));
    }

    private ItemStack headItem(Player target, TagResolver[] resolvers) {
        ItemStack stack = new ItemStack(Material.PLAYER_HEAD);
        ItemMeta meta = stack.getItemMeta();
        if (meta instanceof SkullMeta skull) {
            skull.setOwningPlayer(target);
            applyItemText(skull, "duels.gui.main.head.name", "duels.gui.main.head.lore", resolvers);
        }
        stack.setItemMeta(meta);
        return stack;
    }

    /** Opens the settings sub-menu with the applied and the edited rule set. */
    public void openSettingsGui(Player viewer, Player target, DuelSettings applied, DuelSettings pending) {
        if (viewer == null || target == null || !viewer.isOnline()) {
            return;
        }
        SettingsHolder holder = new SettingsHolder(viewer.getUniqueId(), target.getUniqueId(), target.getName(), applied, pending);
        TagResolver[] resolvers = targetResolvers(target, pending);
        Inventory inventory = Bukkit.createInventory(holder, CONFIG_SIZE,
                config.component("duels.gui.settings.title", resolvers));
        holder.inventory = inventory;
        renderSettings(holder, target, resolvers);
        viewer.openInventory(inventory);
    }

    private void renderSettings(SettingsHolder holder, Player target, TagResolver[] base) {
        Inventory inventory = holder.inventory;
        DuelSettings pending = holder.pending;
        fill(inventory, config.string("duels.gui.settings.filler-material", "BLACK_STAINED_GLASS_PANE"),
                Material.BLACK_STAINED_GLASS_PANE, config.itemComponent("duels.gui.settings.filler-name", base));

        inventory.setItem(SETTINGS_KEEP_INVENTORY_SLOT, item(
                config.string("duels.gui.settings.keep-inventory.material", "CHEST"), Material.CHEST,
                "duels.gui.settings.keep-inventory.name", "duels.gui.settings.keep-inventory.lore",
                withValue(base, pending.keepInventory())));
        inventory.setItem(SETTINGS_BUILDING_SLOT, item(
                config.string("duels.gui.settings.building.material", "BRICKS"), Material.BRICKS,
                "duels.gui.settings.building.name", "duels.gui.settings.building.lore",
                withValue(base, pending.building())));
        inventory.setItem(SETTINGS_REKIT_SLOT, item(
                config.string("duels.gui.settings.rekit.material", "IRON_SWORD"), Material.IRON_SWORD,
                "duels.gui.settings.rekit.name", "duels.gui.settings.rekit.lore",
                withValue(base, pending.rekit())));

        inventory.setItem(CANCEL_SLOT, item(Material.RED_STAINED_GLASS_PANE.name(), Material.RED_STAINED_GLASS_PANE,
                "duels.gui.settings.cancel.name", "duels.gui.settings.cancel.lore", base));
        inventory.setItem(CONFIRM_SLOT, item(Material.LIME_STAINED_GLASS_PANE.name(), Material.LIME_STAINED_GLASS_PANE,
                "duels.gui.settings.confirm.name", "duels.gui.settings.confirm.lore", base));
    }

    /** Opens the read-only 45-slot preview of the target's inventory. */
    public void openPreview(Player viewer, Player target) {
        if (viewer == null || target == null || !viewer.isOnline()) {
            return;
        }
        PreviewHolder holder = new PreviewHolder(viewer.getUniqueId(), target.getName());
        TagResolver[] resolvers = {
                Placeholder.unparsed("player", target.getName()),
                Placeholder.unparsed("target", target.getName())
        };
        Inventory inventory = Bukkit.createInventory(holder, PREVIEW_SIZE,
                config.component("duels.gui.preview.title", resolvers));
        holder.inventory = inventory;
        fill(inventory, config.string("duels.gui.preview.filler-material", "GRAY_STAINED_GLASS_PANE"),
                Material.GRAY_STAINED_GLASS_PANE, config.itemComponent("duels.gui.preview.filler-name", resolvers));

        ItemStack[] contents = target.getInventory().getContents();
        // Bottom row: helmet, chestplate, leggings, boots, offhand.
        place(inventory, 36, contents, 39);
        place(inventory, 37, contents, 38);
        place(inventory, 38, contents, 37);
        place(inventory, 39, contents, 36);
        place(inventory, 40, contents, 40);
        // Second row from the bottom: hotbar slots 0 to 8.
        for (int hotbar = 0; hotbar < 9; hotbar++) {
            place(inventory, 27 + hotbar, contents, hotbar);
        }
        // Upper three rows: main storage slots 9 to 35.
        for (int slot = 9; slot < contents.length && slot <= 35; slot++) {
            place(inventory, slot - 9, contents, slot);
        }
        viewer.openInventory(inventory);
    }

    private void place(Inventory inventory, int inventorySlot, ItemStack[] contents, int sourceSlot) {
        if (sourceSlot < 0 || sourceSlot >= contents.length) {
            return;
        }
        ItemStack stack = contents[sourceSlot];
        if (stack == null || stack.getType().isAir() || stack.getAmount() <= 0) {
            return;
        }
        inventory.setItem(inventorySlot, stack.clone());
    }

    // ------------------------------------------------------------------ match length dialog

    /** Opens Paper's native dialog with the 1-15 number-range slider. */
    public void openMatchLengthDialog(Player viewer, Player target, DuelSettings settings) {
        if (viewer == null || target == null || !viewer.isOnline()) {
            return;
        }
        try {
            Dialog dialog = createMatchLengthDialog(target, settings);
            viewer.showDialog(dialog);
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Could not open the match length dialog: " + e.getMessage());
            openConfigGui(viewer, target, settings);
        }
    }

    /** Builds the Paper dialog with the configured slider bounds, default and texts. */
    private Dialog createMatchLengthDialog(Player target, DuelSettings settings) {
        int min = config.duelMinFirstTo();
        int max = config.duelMaxFirstTo();
        int current = Math.max(min, Math.min(max, settings.firstTo()));
        DuelSettings shown = settings.withFirstTo(current);
        TagResolver[] resolvers = targetResolvers(target, shown);
        UUID targetId = target.getUniqueId();
        String targetName = target.getName();

        List<DialogBody> body = new ArrayList<>();
            for (String line : config.stringList("duels.dialog.body")) {
                body.add(DialogBody.plainMessage(Text.parse(line, resolvers)));
            }
            int width = Math.max(1, Math.min(1024, config.getInt("duels.dialog.slider-width", 300)));
            String labelFormat = config.string("duels.dialog.slider-label-format", "%s: %s");
            if (labelFormat.isBlank()) {
                labelFormat = "%s: %s";
            }
            DialogInput slider = DialogInput.numberRange(SLIDER_KEY,
                            config.itemComponent("duels.dialog.slider-label", resolvers),
                            (float) min, (float) max)
                    .step(1.0f)
                    .initial((float) current)
                    .width(width)
                    .labelFormat(labelFormat)
                    .build();
            DialogBase base = DialogBase.builder(config.component("duels.dialog.title", resolvers))
                    .body(body)
                    .inputs(List.of(slider))
                    .canCloseWithEscape(true)
                    .pause(false)
                    .build();

            ClickCallback.Options options = ClickCallback.Options.builder()
                    .uses(1)
                    .lifetime(Duration.ofMinutes(10))
                    .build();
            ActionButton confirm = ActionButton.builder(config.component("duels.dialog.confirm-button", resolvers))
                    .tooltip(config.component("duels.dialog.confirm-hover", resolvers))
                    .width(BUTTON_WIDTH)
                    .action(DialogAction.customClick((response, audience) -> {
                        Float value = response == null ? null : response.getFloat(SLIDER_KEY);
                        int chosen = value == null ? current : Math.max(min, Math.min(max, Math.round(value)));
                        reopenAfterDialog(audience, targetId, targetName, settings.withFirstTo(chosen));
                    }, options))
                    .build();
            ActionButton cancel = ActionButton.builder(config.component("duels.dialog.cancel-button", resolvers))
                    .tooltip(config.component("duels.dialog.cancel-hover", resolvers))
                    .width(BUTTON_WIDTH)
                    .action(DialogAction.customClick((response, audience) ->
                            reopenAfterDialog(audience, targetId, targetName, settings), options))
                    .build();

        return Dialog.create(factory -> factory.empty()
                .base(base)
                .type(DialogType.confirmation(confirm, cancel)));
    }

    private void reopenAfterDialog(Audience audience, UUID targetId, String targetName, DuelSettings settings) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!(audience instanceof Player player) || !player.isOnline()) {
                return;
            }
            Player target = Bukkit.getPlayer(targetId);
            if (target == null || !target.isOnline()) {
                config.send(player, "duels.messages.player-not-found",
                        Placeholder.unparsed("player", targetName));
                return;
            }
            int min = config.duelMinFirstTo();
            int max = config.duelMaxFirstTo();
            DuelSettings clamped = settings.withFirstTo(Math.max(min, Math.min(max, settings.firstTo())));
            openConfigGui(player, target, clamped);
        });
    }

    // ------------------------------------------------------------------ inventory clicks

    /**
     * Cancels every click in a duel menu, including clicks in the player's own
     * inventory, shift-clicks, number-key swaps and clicks outside the window.
     * Only a plain left or right click on a top-menu button runs an action.
     */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        InventoryView view = event.getView();
        InventoryHolder holder = view.getTopInventory().getHolder();
        boolean duelMenu = holder instanceof ConfigHolder || holder instanceof SettingsHolder || holder instanceof PreviewHolder;
        if (!duelMenu) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() != view.getTopInventory()) {
            return;
        }
        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            return;
        }
        int slot = event.getRawSlot();
        if (holder instanceof ConfigHolder configHolder) {
            handleConfigClick(configHolder, player, slot);
        } else if (holder instanceof SettingsHolder settingsHolder) {
            handleSettingsClick(settingsHolder, player, slot);
        }
        // PreviewHolder: every click stays cancelled, the preview is read-only.
    }

    private void handleConfigClick(ConfigHolder holder, Player player, int slot) {
        if (!holder.getOwnerId().equals(player.getUniqueId())) {
            return;
        }
        Player target = Bukkit.getPlayer(holder.targetId);
        if (slot == CANCEL_SLOT) {
            player.closeInventory();
            return;
        }
        if (slot == CONFIG_SETTINGS_SLOT || slot == CONFIG_LENGTH_SLOT || slot == CONFIRM_SLOT) {
            if (target == null || !target.isOnline()) {
                config.send(player, "duels.messages.player-not-found",
                        Placeholder.unparsed("player", holder.targetName));
                player.closeInventory();
                return;
            }
        }
        switch (slot) {
            case CONFIG_SETTINGS_SLOT -> openSettingsGui(player, target, holder.settings, holder.settings);
            case CONFIG_LENGTH_SLOT -> openMatchLengthDialog(player, target, holder.settings);
            case CONFIRM_SLOT -> {
                if (duelManager.requestDuel(player, target, holder.settings)) {
                    player.closeInventory();
                }
            }
            default -> {
                // Decorative slot (for example the player head) or filler: no action.
            }
        }
    }

    private void handleSettingsClick(SettingsHolder holder, Player player, int slot) {
        if (!holder.getOwnerId().equals(player.getUniqueId())) {
            return;
        }
        Player target = Bukkit.getPlayer(holder.targetId);
        if (slot == SETTINGS_KEEP_INVENTORY_SLOT || slot == SETTINGS_BUILDING_SLOT || slot == SETTINGS_REKIT_SLOT
                || slot == CANCEL_SLOT || slot == CONFIRM_SLOT) {
            if (target == null || !target.isOnline()) {
                config.send(player, "duels.messages.player-not-found",
                        Placeholder.unparsed("player", holder.targetName));
                player.closeInventory();
                return;
            }
        }
        switch (slot) {
            case SETTINGS_KEEP_INVENTORY_SLOT -> {
                holder.pending = holder.pending.withKeepInventory(!holder.pending.keepInventory());
                renderSettings(holder, target, targetResolvers(target, holder.pending));
            }
            case SETTINGS_BUILDING_SLOT -> {
                holder.pending = holder.pending.withBuilding(!holder.pending.building());
                renderSettings(holder, target, targetResolvers(target, holder.pending));
            }
            case SETTINGS_REKIT_SLOT -> {
                holder.pending = holder.pending.withRekit(!holder.pending.rekit());
                renderSettings(holder, target, targetResolvers(target, holder.pending));
            }
            case CANCEL_SLOT -> openConfigGui(player, target, holder.applied);
            case CONFIRM_SLOT -> openConfigGui(player, target, holder.pending);
            default -> {
                // Filler or decorative slot: no action.
            }
        }
    }

    /** Cancels every drag while a duel menu is open. */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        InventoryHolder holder = event.getView().getTopInventory().getHolder();
        if (holder instanceof ConfigHolder || holder instanceof SettingsHolder || holder instanceof PreviewHolder) {
            event.setCancelled(true);
        }
    }

    // ------------------------------------------------------------------ item helpers

    private void fill(Inventory inventory, String rawMaterial, Material fallback, Component name) {
        Material material = parseMaterial(rawMaterial, fallback);
        ItemStack filler = new ItemStack(material);
        ItemMeta meta = filler.getItemMeta();
        if (meta != null) {
            meta.displayName(name);
            filler.setItemMeta(meta);
        }
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            inventory.setItem(slot, filler.clone());
        }
    }

    private ItemStack item(String rawMaterial, Material fallback, String namePath, String lorePath, TagResolver[] resolvers) {
        Material material = parseMaterial(rawMaterial, fallback);
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            applyItemText(meta, namePath, lorePath, resolvers);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void applyItemText(ItemMeta meta, String namePath, String lorePath, TagResolver[] resolvers) {
        meta.displayName(config.itemComponent(namePath, resolvers));
        List<Component> lore = config.itemLore(lorePath, resolvers);
        if (!lore.isEmpty()) {
            meta.lore(lore);
        }
    }

    private static Material parseMaterial(String raw, Material fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        Material material = Material.matchMaterial(raw.trim());
        return material == null || !material.isItem() ? fallback : material;
    }

    // ------------------------------------------------------------------ placeholders

    private TagResolver[] targetResolvers(Player target, DuelSettings settings) {
        List<TagResolver> resolvers = new ArrayList<>();
        String name = target != null ? target.getName() : "";
        resolvers.add(Placeholder.unparsed("player", name));
        resolvers.add(Placeholder.unparsed("target", name));
        resolvers.add(Placeholder.unparsed("opponent", name));
        UUID targetId = target != null ? target.getUniqueId() : null;
        int elo = targetId != null ? duelManager.ratingProvider().elo(targetId) : DuelRatingProvider.DEFAULT_ELO;
        String rankText = targetId != null ? duelManager.rankProvider().rank(targetId) : DuelRankProvider.DEFAULT_RANK;
        String rankIcon = "";
        int wins = 0;
        int losses = 0;
        int streak = 0;
        int bestStreak = 0;
        DuelStatsService stats = duelManager.statsService();
        if (stats != null) {
            DuelStatsService.DuelSnapshot snapshot = stats.snapshot(targetId, name);
            elo = snapshot.elo();
            rankText = snapshot.tier().display();
            rankIcon = snapshot.tier().icon();
            wins = snapshot.wins();
            losses = snapshot.losses();
            streak = snapshot.streak();
            bestStreak = snapshot.bestStreak();
        }
        resolvers.add(Placeholder.component("rank", Text.parse(rankText == null ? "" : rankText)));
        resolvers.add(Placeholder.unparsed("rank_icon", rankIcon == null ? "" : rankIcon));
        resolvers.add(Placeholder.unparsed("elo", config.raw(elo)));
        resolvers.add(Placeholder.unparsed("elo_raw", Integer.toString(elo)));
        resolvers.add(Placeholder.unparsed("wins", Integer.toString(wins)));
        resolvers.add(Placeholder.unparsed("losses", Integer.toString(losses)));
        resolvers.add(Placeholder.unparsed("streak", Integer.toString(streak)));
        resolvers.add(Placeholder.unparsed("best_streak", Integer.toString(bestStreak)));
        resolvers.add(Placeholder.unparsed("ping", Integer.toString(
                target != null && target.isOnline() ? target.getPing() : 0)));
        addSettingsResolvers(resolvers, settings);
        return resolvers.toArray(TagResolver[]::new);
    }

    private void addSettingsResolvers(List<TagResolver> resolvers, DuelSettings settings) {
        resolvers.add(Placeholder.unparsed("first_to", Integer.toString(settings.firstTo())));
        resolvers.add(Placeholder.unparsed("best_of", Integer.toString(settings.bestOf())));
        resolvers.add(Placeholder.unparsed("keep_inventory", config.duelBoolText(settings.keepInventory())));
        resolvers.add(Placeholder.unparsed("building", config.duelBoolText(settings.building())));
        resolvers.add(Placeholder.unparsed("rekit", config.duelBoolText(settings.rekit())));
    }

    private TagResolver[] withValue(TagResolver[] base, boolean value) {
        TagResolver[] all = new TagResolver[base.length + 1];
        System.arraycopy(base, 0, all, 0, base.length);
        all[base.length] = Placeholder.unparsed("value", config.duelBoolText(value));
        return all;
    }
}
