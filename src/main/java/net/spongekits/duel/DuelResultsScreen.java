package net.spongekits.duel;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Camera-locked 2D results HUD for one finished duel, or for the admin test command.
 *
 * <p>Every viewer gets a flat, solid panel built from {@link BlockDisplay} plates
 * (outer border, opaque inner background, header accent, progress bar track and
 * fill) and one {@link ItemDisplay} rank emblem. {@link TextDisplay} entities are
 * used only for the text labels and have a fully transparent background. The whole
 * panel is pinned at {@code eyeLocation + eyeDirection * distance} and every entity
 * is re-positioned and re-rotated every tick so the panel stays flat and centered
 * on the viewer's crosshair while they move and look around. All display entities
 * use {@code setTeleportDuration(1)} and a full-brightness override.</p>
 *
 * <p>Entities are hidden by default ({@code setVisibleByDefault(false)}), shown
 * only to their viewer with {@code Player#showEntity} and hidden from every other
 * online player with {@code Player#hideEntity}. Every spawned display is tagged
 * with {@link #ENTITY_TAG} and tracked by the session (when present), so it is
 * removed when the screen ends, on disconnect and on plugin disable.</p>
 */
public final class DuelResultsScreen {

    /** Scoreboard tag of every display spawned by this class. */
    public static final String ENTITY_TAG = "spongekits_duel_results";

    private static final String TEXTS = "duels.results-screen.hud.texts";

    /** Rendered height in blocks of one text line at scale 1 (10 px at 1/40 block per pixel). */
    private static final double LINE_HEIGHT = 0.25;

    /** Panel-local depth of each layer along local +Z (toward the viewer). */
    private static final float LAYER_BORDER = 0.0f;
    private static final float LAYER_PANEL = 0.004f;
    private static final float LAYER_ACCENT = 0.008f;
    private static final float LAYER_TRACK = 0.008f;
    private static final float LAYER_FILL = 0.012f;
    private static final float LAYER_EMBLEM = 0.012f;
    private static final float LAYER_TEXT = 0.016f;

    /** Maximum ticks the rank-up fill flashes before it resets to 0%. */
    private static final int MAX_FLASH_TICKS = 5;

    private final Plugin plugin;
    private final PluginConfig config;
    private final DuelStatsService stats;
    private final DuelSession session;
    private final Runnable onFinished;
    private final List<Card> cards = new ArrayList<>();
    private BukkitTask task;
    private int elapsedTicks;
    private int durationTicks;
    private int animationTicks;
    private boolean started;
    private boolean removed;

    /**
     * @param session the duel session whose entity tracker also owns the displays,
     *                or {@code null} for the admin test HUD
     */
    public DuelResultsScreen(Plugin plugin, PluginConfig config, DuelStatsService stats,
                             DuelSession session, Runnable onFinished) {
        this.plugin = plugin;
        this.config = config;
        this.stats = stats;
        this.session = session;
        this.onFinished = onFinished;
    }

    public boolean hasCards() {
        return !cards.isEmpty();
    }

    /**
     * Spawns one viewer's personal camera-locked HUD and shows it only to them.
     *
     * @return {@code true} when at least one display was spawned for the viewer
     */
    public boolean addViewer(Player viewer, boolean winner, DuelStatsService.EloSide side, boolean eloApplied,
                             String opponentName, int ownScore, int opponentScore, DuelStatsService.DuelSnapshot snapshot) {
        if (viewer == null || !viewer.isOnline() || viewer.getWorld() == null || stats == null
                || side == null || snapshot == null) {
            return false;
        }
        double overall = config.duelResultsScale();
        Card card = new Card(viewer.getUniqueId());
        card.winner = winner;
        card.side = side;
        card.promoted = side.promoted();
        card.demoted = side.demoted();
        card.fromProgress = stats.progressAt(side.oldTierIndex(), side.oldElo());
        card.toProgress = stats.progressAt(side.newTierIndex(), side.newElo());
        card.maxRank = config.component(TEXTS + ".max-rank");
        RankTier nextTier = stats.nextTier(side.newTierIndex());
        card.nextTier = nextTier;
        card.nextRank = nextTier != null ? Text.parse(nextTier.display()) : card.maxRank;

        List<TagResolver> base = new ArrayList<>();
        addTextResolvers(base, viewer.getName(), opponentName, side, snapshot, ownScore, opponentScore);
        base.add(Placeholder.component("current_rank", Text.parse(side.newTier().display())));
        base.add(Placeholder.component("next_rank", card.nextRank));
        String deltaKey = !eloApplied || side.delta() == 0
                ? "delta-none"
                : (side.delta() > 0 ? "delta-gain" : "delta-loss");
        Component deltaText = config.component(TEXTS + "." + deltaKey, base.toArray(TagResolver[]::new));
        base.add(Placeholder.component("delta_text", deltaText));
        card.baseResolvers = List.copyOf(base);

        Location at = anchor(viewer);
        World world = at.getWorld();

        // 1. Outer solid opaque border frame plate.
        float borderW = (float) (config.duelHudBorderWidth() * overall);
        float borderH = (float) (config.duelHudBorderHeight() * overall);
        float borderD = (float) config.duelHudBorderDepth();
        spawnBlock(world, at, viewer, card, config.duelHudBorderMaterial(winner),
                plate(borderW, borderH, borderD, 0.0f, 0.0f, LAYER_BORDER));

        // 2. Slightly smaller solid opaque inner background panel, layered in front.
        float panelW = (float) (config.duelHudPanelWidth() * overall);
        float panelH = (float) (config.duelHudPanelHeight() * overall);
        float panelD = (float) config.duelHudPanelDepth();
        spawnBlock(world, at, viewer, card, config.duelHudPanelMaterial(),
                plate(panelW, panelH, panelD, 0.0f, 0.0f, LAYER_PANEL));

        // 3. Sleek header accent bar near the top of the panel.
        float accentW = (float) (config.duelHudAccentWidth() * overall);
        float accentH = (float) (config.duelHudAccentHeight() * overall);
        float accentD = (float) config.duelHudAccentDepth();
        float accentY = (float) (config.duelHudAccentY() * overall);
        spawnBlock(world, at, viewer, card, config.duelHudAccentMaterial(winner),
                plate(accentW, accentH, accentD, 0.0f, accentY, LAYER_ACCENT));

        // 4. Flat rank emblem ItemDisplay beside the rank and ELO readout.
        float emblemX = (float) (config.duelHudEmblemX() * overall);
        float emblemY = (float) (config.duelHudEmblemY() * overall);
        float emblemScale = (float) (config.duelHudEmblemScale() * overall);
        Material emblemItem = side.newTier().item() == null ? Material.PAPER : side.newTier().item();
        card.emblemMaterial = emblemItem;
        card.emblem = spawnItem(world, at, viewer, card, emblemItem, emblemX, emblemY, emblemScale);

        // 5. Physical progress bar: dark track plate and a left-anchored solid fill plate.
        card.barWidth = (float) (config.duelHudBarWidth() * overall);
        card.barHeight = (float) (config.duelHudBarHeight() * overall);
        card.barDepth = (float) config.duelHudBarDepth();
        card.barY = (float) (config.duelHudBarY() * overall);
        card.fillNormal = config.duelHudFillMaterial(winner);
        card.fillHighlight = config.duelHudHighlightMaterial();
        spawnBlock(world, at, viewer, card, config.duelHudTrackMaterial(),
                plate(card.barWidth, card.barHeight, card.barDepth, 0.0f, card.barY, LAYER_TRACK));
        card.fill = spawnBlock(world, at, viewer, card, card.fillNormal,
                fillTransformation(card, card.fromProgress));
        card.lastFraction = card.fromProgress;
        card.lastFillMaterial = card.fillNormal;

        // 6. Text labels: TextDisplay is used strictly for text, with no background.
        float titleY = (float) (config.duelHudLayout("title-y", 0.40) * overall);
        float outcomeY = (float) (config.duelHudLayout("outcome-y", 0.245) * overall);
        float rankX = (float) (config.duelHudLayout("rank-x", 0.08) * overall);
        float rankY = (float) (config.duelHudLayout("rank-y", 0.045) * overall);
        float rankChangeY = (float) (config.duelHudLayout("rank-change-y", -0.07) * overall);
        float labelsY = (float) (config.duelHudLayout("labels-y", -0.285) * overall);
        float footerY = (float) (config.duelHudLayout("footer-y", -0.425) * overall);

        float titleS = (float) (config.duelHudTextScale("title", 0.36) * overall);
        float outcomeS = (float) (config.duelHudTextScale("outcome", 0.80) * overall);
        float rankS = (float) (config.duelHudTextScale("rank", 0.34) * overall);
        float rankChangeS = (float) (config.duelHudTextScale("rank-change", 0.28) * overall);
        float labelsS = (float) (config.duelHudTextScale("labels", 0.30) * overall);
        float footerS = (float) (config.duelHudTextScale("footer", 0.21) * overall);

        String titlePath = TEXTS + ".title";
        if (!config.string(titlePath).isBlank()) {
            spawnText(world, at, viewer, card, config.component(titlePath), TextDisplay.TextAlignment.CENTER,
                    0.0f, titleY, titleS, titleS);
        }
        String outcomePath = TEXTS + (winner ? ".victory" : ".defeat");
        if (!config.string(outcomePath).isBlank()) {
            spawnText(world, at, viewer, card, config.component(outcomePath), TextDisplay.TextAlignment.CENTER,
                    0.0f, outcomeY, outcomeS, outcomeS);
        }
        String rankLinePath = TEXTS + ".rank-line";
        if (!config.string(rankLinePath).isBlank()) {
            spawnText(world, at, viewer, card,
                    config.component(rankLinePath, card.baseResolvers.toArray(TagResolver[]::new)),
                    TextDisplay.TextAlignment.CENTER, rankX, rankY, rankS, rankS);
        }
        if (card.promoted || card.demoted) {
            String changePath = TEXTS + (card.promoted ? ".rank-up" : ".rank-down");
            if (!config.string(changePath).isBlank()) {
                spawnText(world, at, viewer, card,
                        config.component(changePath, card.baseResolvers.toArray(TagResolver[]::new)),
                        TextDisplay.TextAlignment.CENTER, 0.0f, rankChangeY, rankChangeS, rankChangeS);
            }
        }
        float barHalf = card.barWidth / 2.0f;
        if (!config.string(TEXTS + ".progress-left").isBlank()) {
            card.leftLabel = spawnText(world, at, viewer, card, Component.empty(),
                    TextDisplay.TextAlignment.LEFT, -barHalf, labelsY, labelsS, labelsS);
        }
        if (!config.string(TEXTS + ".progress-right").isBlank()) {
            card.rightLabel = spawnText(world, at, viewer, card, Component.empty(),
                    TextDisplay.TextAlignment.RIGHT, barHalf, labelsY, labelsS, labelsS);
        }
        String footerPath = TEXTS + ".footer";
        if (!config.string(footerPath).isBlank()) {
            spawnText(world, at, viewer, card,
                    config.component(footerPath, card.baseResolvers.toArray(TagResolver[]::new)),
                    TextDisplay.TextAlignment.CENTER, 0.0f, footerY, footerS, footerS);
        }

        // Initial bar and rank labels before the first animation tick.
        refreshLabels(card);
        cards.add(card);
        return true;
    }

    /** Starts the animation and camera tracking using the configured duration. */
    public void start() {
        start(config.duelResultsSeconds());
    }

    /** Starts the animation and camera tracking with an explicit duration in seconds. */
    public void start(int durationSeconds) {
        if (removed || cards.isEmpty()) {
            remove();
            return;
        }
        if (started) {
            return;
        }
        started = true;
        durationTicks = Math.max(1, Math.max(1, durationSeconds) * 20);
        animationTicks = Math.max(1, Math.min(config.duelResultsAnimationTicks(), durationTicks));
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    /** Removes every display of this screen immediately without firing the finish callback. */
    public void remove() {
        cleanup();
    }

    // ------------------------------------------------------------------ per-tick tracking and animation

    private void tick() {
        elapsedTicks++;
        for (Card card : cards) {
            Player viewer = Bukkit.getPlayer(card.viewerId);
            if (viewer != null && viewer.isOnline()) {
                trackViewer(card, viewer);
                animate(card, viewer);
            } else {
                // Keep the bar and labels animating even when no live player object exists.
                animate(card, null);
            }
        }
        if (elapsedTicks >= durationTicks) {
            finishAndNotify();
        }
    }

    /**
     * Pins every display of one card at {@code eye + direction * distance} and rotates it
     * with the viewer's yaw and pitch, so the panel is always flat and centered on screen.
     */
    private void trackViewer(Card card, Player viewer) {
        Location eye = viewer.getEyeLocation();
        World world = eye.getWorld();
        if (world == null) {
            return;
        }
        Vector direction = eye.getDirection();
        if (direction.lengthSquared() < 1.0E-8) {
            return;
        }
        direction.normalize();
        Vector center = eye.toVector().add(direction.multiply(config.duelResultsDistance()));
        Location location = new Location(world, center.getX(), center.getY(), center.getZ(),
                normalizeYaw(eye.getYaw() + 180.0f), -eye.getPitch());
        for (Display display : card.displays) {
            if (display != null && display.isValid()) {
                display.teleport(location);
            }
        }
    }

    private void animate(Card card, Player viewer) {
        int t = elapsedTicks;
        if (t == 1 && viewer != null) {
            if (card.winner) {
                playHudSound(viewer, "victory", 0.8f, 1.1f);
            } else {
                playHudSound(viewer, "defeat", 0.6f, 0.9f);
            }
        }
        double fraction;
        Material material;
        if (card.promoted) {
            int phase1 = Math.max(1, (int) Math.round(animationTicks * 0.6));
            int flash = 0;
            int phase2 = 0;
            if (phase1 < animationTicks) {
                flash = Math.min(MAX_FLASH_TICKS, Math.max(0, animationTicks - phase1 - 1));
                phase2 = animationTicks - phase1 - flash;
            }
            int phase2Start = phase1 + flash;
            if (t <= phase1) {
                double u = t / (double) phase1;
                fraction = lerp(card.fromProgress, 1.0, easeOut(u));
                material = card.fillNormal;
                playTickSound(card, viewer, t, phase1);
            } else if (t <= phase2Start) {
                fraction = 1.0;
                boolean flashOn = ((t - phase1) / 2) % 2 == 0;
                material = flashOn ? card.fillHighlight : card.fillNormal;
                if (!card.rankUpTriggered) {
                    card.rankUpTriggered = true;
                    if (viewer != null) {
                        playHudSound(viewer, "rank-up", 1.0f, 1.2f);
                    }
                    setEmblem(card, card.side.newTier().item());
                }
            } else if (t <= animationTicks && phase2 > 0) {
                int p = t - phase2Start;
                double u = p / (double) phase2;
                fraction = lerp(0.0, card.toProgress, easeOut(u));
                material = card.fillNormal;
                playTickSound(card, viewer, p, phase2);
            } else {
                fraction = card.toProgress;
                material = card.fillNormal;
            }
        } else {
            if (t <= animationTicks) {
                double u = t / (double) animationTicks;
                fraction = lerp(card.fromProgress, card.toProgress, easeOut(u));
                if (Math.abs(card.fromProgress - card.toProgress) > 0.0001) {
                    playTickSound(card, viewer, t, animationTicks);
                }
            } else {
                fraction = card.toProgress;
            }
            material = card.fillNormal;
        }
        refreshLabels(card);
        updateFill(card, fraction, material);
    }

    /** Updates the left and right rank labels for the current animation phase. */
    private void refreshLabels(Card card) {
        RankTier leftTier;
        RankTier rightTier;
        boolean rightMax;
        if (card.promoted && elapsedTicks <= promotionResetTick(card)) {
            leftTier = card.side.oldTier();
            rightTier = card.side.newTier();
            rightMax = false;
        } else {
            leftTier = card.side.newTier();
            rightTier = card.nextTier;
            rightMax = card.nextTier == null;
        }
        String leftKey = leftTier.id();
        String rightKey = rightMax ? "max" : rightTier.id();
        String key = leftKey + "|" + rightKey;
        if (key.equals(card.lastLabelKey)) {
            return;
        }
        card.lastLabelKey = key;
        Component leftComp = Text.parse(leftTier.display());
        Component rightComp = rightMax ? card.maxRank : Text.parse(rightTier.display());
        List<TagResolver> resolvers = new ArrayList<>(card.baseResolvers);
        resolvers.add(Placeholder.component("left_rank", leftComp));
        resolvers.add(Placeholder.component("right_rank", rightComp));
        TagResolver[] all = resolvers.toArray(TagResolver[]::new);
        if (card.leftLabel != null && card.leftLabel.isValid()) {
            card.leftLabel.text(config.component(TEXTS + ".progress-left", all));
        }
        if (card.rightLabel != null && card.rightLabel.isValid()) {
            card.rightLabel.text(config.component(TEXTS + ".progress-right", all));
        }
    }

    /** Tick up to which the old rank and the new rank are shown while filling to 100%. */
    private int promotionResetTick(Card card) {
        int phase1 = Math.max(1, (int) Math.round(animationTicks * 0.6));
        int flash = phase1 < animationTicks
                ? Math.min(MAX_FLASH_TICKS, Math.max(0, animationTicks - phase1 - 1))
                : 0;
        return phase1 + flash;
    }

    private void updateFill(Card card, double fraction, Material material) {
        if (card.fill == null || !card.fill.isValid()) {
            return;
        }
        double clamped = Double.isFinite(fraction) ? Math.max(0.0, Math.min(1.0, fraction)) : 0.0;
        boolean fractionChanged = Double.isNaN(card.lastFraction) || Math.abs(clamped - card.lastFraction) >= 0.0005;
        boolean materialChanged = card.lastFillMaterial != material;
        if (!fractionChanged && !materialChanged) {
            return;
        }
        card.lastFraction = clamped;
        card.lastFillMaterial = material;
        if (materialChanged || !card.fill.getBlock().equals(material.createBlockData())) {
            card.fill.setBlock(material.createBlockData());
        }
        card.fill.setTransformation(fillTransformation(card, clamped));
    }

    private void setEmblem(Card card, Material material) {
        if (card.emblem == null || !card.emblem.isValid() || material == null) {
            return;
        }
        if (card.emblemMaterial == material) {
            return;
        }
        card.emblemMaterial = material;
        card.emblem.setItemStack(new ItemStack(material));
    }

    private void playTickSound(Card card, Player viewer, int step, int totalSteps) {
        if (viewer == null) {
            return;
        }
        int interval = config.duelHudTickInterval();
        if (step % interval != 0) {
            return;
        }
        Sound sound = config.duelHudSound("tick");
        if (sound == null) {
            return;
        }
        double u = Math.max(0.0, Math.min(1.0, step / (double) Math.max(1, totalSteps)));
        float start = config.duelHudSoundStartPitch("tick", 0.8f);
        float end = config.duelHudSoundEndPitch("tick", 1.4f);
        float pitch = (float) (start + (end - start) * u);
        float volume = config.duelHudSoundVolume("tick", 0.35f);
        viewer.playSound(viewer.getEyeLocation(), sound, volume, pitch);
    }

    private void playHudSound(Player viewer, String section, float defaultVolume, float defaultPitch) {
        Sound sound = config.duelHudSound(section);
        if (sound == null) {
            return;
        }
        float volume = config.duelHudSoundVolume(section, defaultVolume);
        float pitch = config.duelHudSoundPitch(section, defaultPitch);
        viewer.playSound(viewer.getEyeLocation(), sound, volume, pitch);
    }

    private void finishAndNotify() {
        if (removed) {
            return;
        }
        cleanup();
        if (onFinished != null) {
            onFinished.run();
        }
    }

    private void cleanup() {
        if (removed) {
            return;
        }
        removed = true;
        if (task != null) {
            task.cancel();
            task = null;
        }
        for (Card card : cards) {
            for (Display display : card.displays) {
                if (display != null && display.isValid()) {
                    display.remove();
                }
            }
            card.displays.clear();
        }
        cards.clear();
        if (session != null) {
            session.removeResultEntities();
        }
    }

    // ------------------------------------------------------------------ spawning helpers

    private Location anchor(Player viewer) {
        Location eye = viewer.getEyeLocation();
        Vector direction = eye.getDirection();
        if (direction.lengthSquared() < 1.0E-8) {
            direction = new Vector(0.0, 0.0, 1.0);
        }
        direction.normalize();
        Vector center = eye.toVector().add(direction.multiply(config.duelResultsDistance()));
        return new Location(eye.getWorld(), center.getX(), center.getY(), center.getZ(),
                normalizeYaw(eye.getYaw() + 180.0f), -eye.getPitch());
    }

    private BlockDisplay spawnBlock(World world, Location at, Player viewer, Card card, Material material,
                                    Transformation transformation) {
        BlockDisplay display = world.spawn(at, BlockDisplay.class, entity -> {
            configureDisplay(entity);
            entity.setBlock(material.createBlockData());
            entity.setTransformation(transformation);
        });
        register(viewer, card, display);
        return display;
    }

    private ItemDisplay spawnItem(World world, Location at, Player viewer, Card card, Material material,
                                  float x, float y, float scale) {
        Transformation transformation = new Transformation(
                new Vector3f(x, y, LAYER_EMBLEM),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f),
                new Vector3f(scale, scale, 1.0f),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f));
        ItemDisplay display = world.spawn(at, ItemDisplay.class, entity -> {
            configureDisplay(entity);
            entity.setItemStack(new ItemStack(material));
            entity.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.GUI);
            entity.setTransformation(transformation);
        });
        register(viewer, card, display);
        return display;
    }

    private TextDisplay spawnText(World world, Location at, Player viewer, Card card, Component text,
                                  TextDisplay.TextAlignment alignment, float x, float y, float scaleX, float scaleY) {
        // TextDisplay pivot is the bottom center of the text, so shift it down by half a line.
        Transformation transformation = new Transformation(
                new Vector3f(x, y - (float) (LINE_HEIGHT * scaleY) / 2.0f, LAYER_TEXT),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f),
                new Vector3f(scaleX, scaleY, 1.0f),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f));
        TextDisplay display = world.spawn(at, TextDisplay.class, entity -> {
            configureDisplay(entity);
            entity.setAlignment(alignment);
            entity.setLineWidth(2000);
            entity.setShadowed(true);
            entity.setSeeThrough(false);
            entity.setDefaultBackground(false);
            entity.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            entity.setTextOpacity((byte) -1);
            entity.text(text);
            entity.setTransformation(transformation);
        });
        register(viewer, card, display);
        return display;
    }

    private void configureDisplay(Display display) {
        display.setPersistent(false);
        display.setVisibleByDefault(false);
        display.setBillboard(Display.Billboard.FIXED);
        display.setBrightness(new Display.Brightness(15, 15));
        display.setTeleportDuration(1);
        display.setShadowRadius(0.0f);
        display.addScoreboardTag(ENTITY_TAG);
    }

    private void register(Player viewer, Card card, Display display) {
        card.displays.add(display);
        viewer.showEntity(plugin, display);
        for (Player other : Bukkit.getOnlinePlayers()) {
            if (!other.getUniqueId().equals(viewer.getUniqueId())) {
                other.hideEntity(plugin, display);
            }
        }
        if (session != null) {
            session.trackResultEntity(display);
        }
    }

    /**
     * Transformation of a flat block plate centered on panel-local {@code (x, y, z)}.
     * The block display pivot is the bottom-north-west corner, so the scaled block is
     * shifted by minus half of its size on every axis to center it.
     */
    private static Transformation plate(float width, float height, float depth, float x, float y, float z) {
        return new Transformation(
                new Vector3f(x - width / 2.0f, y - height / 2.0f, z - depth / 2.0f),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f),
                new Vector3f(width, height, depth),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f));
    }

    /** Left-aligned fill plate: the left edge stays on the track's left edge while the width grows. */
    private static Transformation fillTransformation(Card card, double fraction) {
        double clamped = Double.isFinite(fraction) ? Math.max(0.0, Math.min(1.0, fraction)) : 0.0;
        float fillWidth = (float) Math.max(0.0001, card.barWidth * clamped);
        float left = -card.barWidth / 2.0f;
        float bottom = card.barY - card.barHeight / 2.0f;
        return new Transformation(
                new Vector3f(left, bottom, LAYER_FILL - card.barDepth / 2.0f),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f),
                new Vector3f(fillWidth, card.barHeight, card.barDepth),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f));
    }

    private void addTextResolvers(List<TagResolver> resolvers, String playerName, String opponentName,
                                  DuelStatsService.EloSide side, DuelStatsService.DuelSnapshot snapshot,
                                  int ownScore, int opponentScore) {
        int delta = side.delta();
        String signedDelta = delta > 0 ? "+" + delta : Integer.toString(delta);
        resolvers.add(Placeholder.unparsed("player", safe(playerName)));
        resolvers.add(Placeholder.unparsed("opponent", safe(opponentName)));
        resolvers.add(Placeholder.unparsed("rank_icon", safe(side.newTier().icon())));
        resolvers.add(Placeholder.component("rank", Text.parse(side.newTier().display())));
        resolvers.add(Placeholder.unparsed("rank_id", side.newTier().id()));
        resolvers.add(Placeholder.unparsed("old_rank_icon", safe(side.oldTier().icon())));
        resolvers.add(Placeholder.component("old_rank", Text.parse(side.oldTier().display())));
        resolvers.add(Placeholder.unparsed("new_rank_icon", safe(side.newTier().icon())));
        resolvers.add(Placeholder.component("new_rank", Text.parse(side.newTier().display())));
        resolvers.add(Placeholder.unparsed("elo", stats.formattedElo(side.newElo())));
        resolvers.add(Placeholder.unparsed("elo_raw", Integer.toString(side.newElo())));
        resolvers.add(Placeholder.unparsed("old_elo", stats.formattedElo(side.oldElo())));
        resolvers.add(Placeholder.unparsed("old_elo_raw", Integer.toString(side.oldElo())));
        resolvers.add(Placeholder.unparsed("new_elo", stats.formattedElo(side.newElo())));
        resolvers.add(Placeholder.unparsed("new_elo_raw", Integer.toString(side.newElo())));
        resolvers.add(Placeholder.unparsed("delta", signedDelta));
        resolvers.add(Placeholder.unparsed("delta_amount", Integer.toString(Math.abs(delta))));
        resolvers.add(Placeholder.unparsed("elo_change", signedDelta));
        resolvers.add(Placeholder.unparsed("wins", Integer.toString(snapshot.wins())));
        resolvers.add(Placeholder.unparsed("losses", Integer.toString(snapshot.losses())));
        resolvers.add(Placeholder.unparsed("streak", Integer.toString(snapshot.streak())));
        resolvers.add(Placeholder.unparsed("best_streak", Integer.toString(snapshot.bestStreak())));
        resolvers.add(Placeholder.unparsed("own_score", Integer.toString(ownScore)));
        resolvers.add(Placeholder.unparsed("opponent_score", Integer.toString(opponentScore)));
        resolvers.add(Placeholder.unparsed("score", ownScore + " - " + opponentScore));
    }

    private static double lerp(double from, double to, double t) {
        return from + (to - from) * t;
    }

    private static double easeOut(double t) {
        double clamped = Math.max(0.0, Math.min(1.0, t));
        return 1.0 - Math.pow(1.0 - clamped, 3.0);
    }

    private static float normalizeYaw(float yaw) {
        float value = yaw % 360.0f;
        if (value >= 180.0f) {
            value -= 360.0f;
        }
        if (value < -180.0f) {
            value += 360.0f;
        }
        return value;
    }

    private static String safe(String text) {
        return text == null ? "" : text;
    }

    private static final class Card {
        private final UUID viewerId;
        private final List<Display> displays = new ArrayList<>();
        private List<TagResolver> baseResolvers = List.of();
        private DuelStatsService.EloSide side;
        private boolean winner;
        private boolean promoted;
        private boolean demoted;
        private RankTier nextTier;
        private Component nextRank = Component.empty();
        private Component maxRank = Component.empty();
        private double fromProgress;
        private double toProgress;
        private float barWidth;
        private float barHeight;
        private float barDepth;
        private float barY;
        private Material fillNormal = Material.LIME_CONCRETE;
        private Material fillHighlight = Material.EMERALD_BLOCK;
        private Material lastFillMaterial;
        private double lastFraction = Double.NaN;
        private String lastLabelKey = "";
        private BlockDisplay fill;
        private ItemDisplay emblem;
        private Material emblemMaterial;
        private TextDisplay leftLabel;
        private TextDisplay rightLabel;
        private boolean rankUpTriggered;

        private Card(UUID viewerId) {
            this.viewerId = viewerId;
        }
    }
}
