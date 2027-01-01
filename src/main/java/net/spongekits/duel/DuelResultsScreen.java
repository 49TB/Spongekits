package net.spongekits.duel;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.spongekits.config.PluginConfig;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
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
import java.util.Locale;
import java.util.UUID;

/**
 * Camera-locked 2D results HUD for one finished duel, or for the admin test command.
 *
 * <p>Every viewer gets a compact, flat results card built from four solid
 * {@link BlockDisplay} layers (thin outer border, opaque dark inner card, progress bar
 * track and left-anchored animated fill), one top-center {@link ItemDisplay} rank
 * badge that overlaps the top edge of the card, and transparent {@link TextDisplay}
 * labels: the bold uppercase rank title, the large ELO number with a smaller
 * baseline-aligned delta to its right, and small left/right rank labels under the
 * ends of the progress bar.</p>
 *
 * <p>With {@code duels.results-screen.lock-camera: true} (the default) the viewer is
 * switched to {@link GameMode#SPECTATOR} and locked onto an invisible, marker,
 * no-gravity {@link ArmorStand} spawned at their eye location with a fixed level
 * ({@code pitch = 0}) rotation. The card is built once at each fixed offset directly
 * in front of that anchor ({@code eye + direction * distance}, default 1.35 blocks), so
 * the vanilla spectator camera keeps the card frozen in the exact center of the screen
 * with zero mouse lag. While the camera is locked, un-spectating is cancelled by
 * {@link DuelManager}; when the screen ends the previous game mode, location and
 * spectator target are restored and the anchor is removed. With {@code lock-camera:
 * false} the card falls back to being re-positioned and re-rotated in front of the
 * viewer's eye every tick. All display entities use {@code setTeleportDuration(1)} and
 * a full-brightness override.</p>
 *
 * <p>Text uses the default Minecraft font metrics (1 font pixel = 0.025 blocks and a
 * 10 pixel line box = 0.25 blocks at scale 1) so the ELO number, the right-side delta
 * on the same baseline and the labels at the two ends of the progress bar stay aligned
 * for any rank and ELO text. When a configured text size would make a line wider or
 * taller than the card, the HUD text is scaled down as a group to fit
 * ({@code fit-text: true}); the configured {@code text-scale} values are the maximum
 * sizes and stay fully editable.</p>
 *
 * <p>Entities are hidden by default ({@code setVisibleByDefault(false)}), shown only
 * to their viewer with {@code Player#showEntity} and hidden from every other online
 * player with {@code Player#hideEntity}. Every spawned display is tagged with
 * {@link #ENTITY_TAG} and tracked by the session (when present), so it is removed
 * when the screen ends, on disconnect and on plugin disable.</p>
 */
public final class DuelResultsScreen {

    /** Scoreboard tag of every display spawned by this class. */
    public static final String ENTITY_TAG = "spongekits_duel_results";

    private static final String TEXTS = "duels.results-screen.texts";

    /** Minecraft default-font metrics: 1 font pixel = 0.025 blocks at scale 1. */
    private static final double FONT_PIXEL = 0.025;
    /** Rendered height in blocks of one text line at scale 1 (10 font pixels). */
    private static final double LINE_HEIGHT = 0.25;
    /** Bottom padding of the 10 pixel line box below the visible 7 pixel glyphs. */
    private static final double GLYPH_BOTTOM_PAD = 0.05;
    /** Height of the visible glyphs of one text line at scale 1 (7 font pixels). */
    private static final double GLYPH_HEIGHT = 0.175;

    /** Distance between two stacked layers along local +Z (toward the viewer). */
    private static final float LAYER_STEP = 0.004f;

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
     * Spawns one viewer's personal camera-locked results card and shows it only to them.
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
        card.fromProgress = stats.progressAt(side.oldTierIndex(), side.oldElo());
        card.toProgress = stats.progressAt(side.newTierIndex(), side.newElo());
        card.maxRank = config.component(TEXTS + ".max-rank");
        RankTier nextTier = stats.nextTier(side.newTierIndex());
        card.nextTier = nextTier;
        Component nextRank = nextTier != null ? Text.parse(nextTier.display()) : card.maxRank;

        List<TagResolver> base = new ArrayList<>();
        addTextResolvers(base, viewer.getName(), opponentName, side, snapshot, ownScore, opponentScore);
        base.add(Placeholder.component("current_rank", Text.parse(side.newTier().display())));
        base.add(Placeholder.unparsed("current_rank_plain", plain(Text.parse(side.newTier().display()))));
        base.add(Placeholder.component("next_rank", nextRank));
        base.add(Placeholder.unparsed("next_rank_plain", plain(nextRank)));
        String deltaKey = !eloApplied || side.delta() == 0
                ? "delta-none"
                : (side.delta() > 0 ? "delta-gain" : "delta-loss");
        Component deltaText = config.component(TEXTS + "." + deltaKey, base.toArray(TagResolver[]::new));
        base.add(Placeholder.component("delta_text", deltaText));
        card.baseResolvers = List.copyOf(base);
        card.deltaText = deltaText;
        card.hasDeltaTemplate = !config.string(TEXTS + "." + deltaKey).isBlank();

        card.hasTitle = !config.string(TEXTS + ".rank-title").isBlank();
        card.hasElo = !config.string(TEXTS + ".elo").isBlank();
        card.hasLeftLabel = !config.string(TEXTS + ".progress-left").isBlank();
        card.hasRightLabel = !config.string(TEXTS + ".progress-right").isBlank();
        card.titleOld = card.hasTitle ? titleComponent(card, side.oldTier()) : Component.empty();
        card.titleNew = card.hasTitle ? titleComponent(card, side.newTier()) : Component.empty();
        card.eloText = card.hasElo
                ? config.component(TEXTS + ".elo", card.baseResolvers.toArray(TagResolver[]::new))
                : Component.empty();

        LabelSet initialLabels = card.promoted
                ? labelSet(card, side.oldTier(), side.newTier(), false)
                : labelSet(card, side.newTier(), nextTier, nextTier == null);
        LabelSet finalLabels = card.promoted
                ? labelSet(card, side.newTier(), nextTier, nextTier == null)
                : initialLabels;

        // ---- geometry and text sizes (all distances and sizes scale with the overall multiplier)
        double panelW = config.duelHudPanelWidth() * overall;
        double panelH = config.duelHudPanelHeight() * overall;
        double borderW = config.duelHudBorderWidth() * overall;
        double borderH = config.duelHudBorderHeight() * overall;
        float borderD = (float) config.duelHudBorderDepth();
        float backdropD = (float) config.duelHudBackdropDepth();
        float barD = (float) config.duelHudBarDepth();
        double iconScale = config.duelHudIconScale() * overall;
        double iconX = config.duelHudIconX() * overall;
        double iconY = config.duelHudIconY() * overall;
        double barW = config.duelHudBarWidth() * overall;
        double barH = config.duelHudBarHeight() * overall;
        double barY = config.duelHudBarY() * overall;
        double labelsY = config.duelHudLabelsY() * overall;
        double eloBarGap = config.duelHudEloBarGap() * overall;
        double rankEloGap = config.duelHudRankEloGap() * overall;
        double deltaGap = config.duelHudDeltaGap() * overall;
        double labelGap = config.duelHudLabelGap() * overall;
        double textPadding = config.duelHudTextPadding() * overall;
        double iconGap = config.duelHudIconGap() * overall;

        double sTitle = config.duelHudTextScale("rank-title", 1.15) * overall;
        double sElo = config.duelHudTextScale("elo", 1.75) * overall;
        double sDelta = config.duelHudTextScale("delta", 0.95) * overall;
        double sLabels = config.duelHudTextScale("labels", 0.62) * overall;

        int titlePx = card.promoted
                ? Math.max(textWidthPx(card.titleOld), textWidthPx(card.titleNew))
                : textWidthPx(card.titleNew);
        int eloPx = textWidthPx(card.eloText);
        int deltaPx = card.hasDeltaTemplate ? textWidthPx(card.deltaText) : 0;
        boolean showTitle = card.hasTitle;
        boolean showElo = card.hasElo;
        boolean showDelta = card.hasDeltaTemplate && deltaPx > 0;
        boolean titleInStack = showTitle && titlePx > 0;
        boolean eloInStack = showElo && eloPx > 0;

        // ---- fit text to the card: the configured scales are maximum sizes
        double textWidth = Math.max(0.05, panelW - 2.0 * textPadding);
        double fit = 1.0;
        if (config.duelHudFitText()) {
            double rowPx = eloPx * sElo + deltaPx * sDelta;
            if (rowPx > 0.0) {
                double rowWidth = rowPx * FONT_PIXEL + (eloPx > 0 && deltaPx > 0 ? deltaGap : 0.0);
                if (rowWidth > textWidth) {
                    fit = Math.min(fit, textWidth / rowWidth);
                }
            }
            for (LabelSet labels : List.of(initialLabels, finalLabels)) {
                double lw = textWidthPx(labels.left()) * sLabels * FONT_PIXEL;
                double rw = textWidthPx(labels.right()) * sLabels * FONT_PIXEL;
                double need = lw + rw + (lw > 0.0 && rw > 0.0 ? labelGap : 0.0);
                if (need > barW) {
                    fit = Math.min(fit, barW / need);
                }
            }
            double needed = (titleInStack ? GLYPH_HEIGHT * sTitle : 0.0)
                    + (eloInStack ? GLYPH_HEIGHT * sElo : 0.0);
            if (needed > 0.0) {
                double iconBottom = iconY - iconScale * 0.5;
                double barTop = barY + barH * 0.5;
                double available = iconBottom - barTop - iconGap - eloBarGap
                        - (titleInStack && eloInStack ? rankEloGap : 0.0);
                if (needed > Math.max(0.0, available)) {
                    fit = Math.min(fit, Math.max(0.0, available) / needed);
                }
            }
            fit = Math.max(0.1, Math.min(1.0, fit));
        }
        sTitle *= fit;
        sElo *= fit;
        sDelta *= fit;
        sLabels *= fit;
        if (config.duelHudFitText() && titleInStack) {
            double titleWidth = titlePx * sTitle * FONT_PIXEL;
            if (titleWidth > textWidth) {
                sTitle *= textWidth / titleWidth;
            }
        }

        // ---- vertical layout: bottom-up stack above the progress bar, top-center icon
        double barTop = barY + barH * 0.5;
        double eloBoxBottom = 0.0;
        double eloGlyphTop = barTop + eloBarGap;
        if (showElo) {
            eloBoxBottom = barTop + eloBarGap - GLYPH_BOTTOM_PAD * sElo;
            eloGlyphTop = eloBoxBottom + (GLYPH_BOTTOM_PAD + GLYPH_HEIGHT) * sElo;
        }
        double titleStackBase = (showElo ? eloGlyphTop : barTop + eloBarGap) + rankEloGap;
        double titleBoxBottom = showTitle ? titleStackBase - GLYPH_BOTTOM_PAD * sTitle : titleStackBase;
        double deltaBoxBottom = eloBoxBottom + GLYPH_BOTTOM_PAD * (sElo - sDelta);
        double labelsBoxBottom = labelsY - 0.5 * LINE_HEIGHT * sLabels;

        // ---- horizontal ELO row: ELO number and smaller delta centered as one group
        double eloWidth = eloPx * sElo * FONT_PIXEL;
        double deltaWidth = deltaPx * sDelta * FONT_PIXEL;
        double rowGap = eloPx > 0 && deltaPx > 0 ? deltaGap : 0.0;
        double rowWidth = eloWidth + rowGap + deltaWidth;
        double rowLeft = -rowWidth / 2.0;
        double eloX = rowLeft + eloWidth / 2.0;
        double deltaX = rowLeft + eloWidth + rowGap + deltaWidth / 2.0;

        // ---- layer depths: every element sits in front of the previous one by LAYER_STEP
        float zBorder = 0.0f;
        float zPanel = zBorder + borderD / 2.0f + LAYER_STEP - backdropD / 2.0f;
        float panelFront = zPanel + backdropD / 2.0f;
        float zTrack = panelFront + LAYER_STEP - barD / 2.0f;
        float trackFront = zTrack + barD / 2.0f;
        float zFill = trackFront + LAYER_STEP - barD / 2.0f;
        float fillFront = zFill + barD / 2.0f;
        float zIcon = panelFront + LAYER_STEP;
        float zTitle = zIcon + LAYER_STEP;
        float zElo = zTitle + LAYER_STEP;
        float zLabels = Math.max(zElo + LAYER_STEP, fillFront + LAYER_STEP);

        card.barWidth = (float) barW;
        card.barHeight = (float) barH;
        card.barDepth = barD;
        card.barY = (float) barY;
        card.fillZ = zFill;
        card.fillNormal = config.duelHudFillMaterial();
        card.fillHighlight = config.duelHudHighlightMaterial();
        card.labelScale = (float) sLabels;
        card.labelsBoxBottom = (float) labelsBoxBottom;
        card.labelsZ = zLabels;

        ArmorStand cameraAnchor = config.duelResultsLockCamera() ? spawnCameraAnchor(viewer) : null;
        Location at = cameraAnchor != null ? anchor(cameraAnchor) : anchor(viewer);
        World world = at.getWorld();

        // 1. Thin solid outer border frame, 2. slightly inset solid dark inner card.
        spawnBlock(world, at, viewer, card, config.duelHudBorderMaterial(),
                plate((float) borderW, (float) borderH, borderD, 0.0f, 0.0f, zBorder));
        spawnBlock(world, at, viewer, card, config.duelHudBackdropMaterial(),
                plate((float) panelW, (float) panelH, backdropD, 0.0f, 0.0f, zPanel));

        // 3. Top-center rank icon, centered on the top edge so it overlaps halfway above the border.
        RankTier initialTitleTier = card.promoted ? side.oldTier() : side.newTier();
        card.emblemMaterial = emblemMaterial(initialTitleTier);
        card.emblem = spawnItem(world, at, viewer, card, card.emblemMaterial,
                (float) iconX, (float) iconY, zIcon, (float) iconScale);

        // 4. Rank title, 5. ELO number and right-side baseline-aligned delta.
        if (showTitle) {
            card.titleLabel = spawnText(world, at, viewer, card,
                    card.promoted ? card.titleOld : card.titleNew,
                    TextDisplay.TextAlignment.CENTER, 0.0f, (float) titleBoxBottom, zTitle, (float) sTitle);
        }
        if (showElo) {
            spawnText(world, at, viewer, card, card.eloText,
                    TextDisplay.TextAlignment.CENTER, (float) eloX, (float) eloBoxBottom, zElo, (float) sElo);
        }
        if (showDelta) {
            spawnText(world, at, viewer, card, card.deltaText,
                    TextDisplay.TextAlignment.CENTER, (float) deltaX, (float) deltaBoxBottom, zElo, (float) sDelta);
        }

        // 6. Progress bar: solid dark track and a left-anchored solid fill plate.
        spawnBlock(world, at, viewer, card, config.duelHudTrackMaterial(),
                plate(card.barWidth, card.barHeight, card.barDepth, 0.0f, card.barY, zTrack));
        card.fill = spawnBlock(world, at, viewer, card, card.fillNormal,
                fillTransformation(card, card.fromProgress));
        card.lastFraction = card.fromProgress;
        card.lastFillMaterial = card.fillNormal;

        // 7. Bottom-left and bottom-right rank labels under the ends of the progress bar.
        if (card.hasLeftLabel) {
            card.leftLabel = spawnText(world, at, viewer, card, initialLabels.left(),
                    TextDisplay.TextAlignment.LEFT, (float) labelX(card, initialLabels.left(), true),
                    (float) labelsBoxBottom, zLabels, (float) sLabels);
        }
        if (card.hasRightLabel) {
            card.rightLabel = spawnText(world, at, viewer, card, initialLabels.right(),
                    TextDisplay.TextAlignment.RIGHT, (float) labelX(card, initialLabels.right(), false),
                    (float) labelsBoxBottom, zLabels, (float) sLabels);
        }

        if (card.displays.isEmpty()) {
            if (cameraAnchor != null && cameraAnchor.isValid()) {
                cameraAnchor.remove();
            }
            return false;
        }
        card.viewer = viewer;
        // Track the card before locking the camera, so cleanup can always release the viewer.
        cards.add(card);
        try {
            if (cameraAnchor != null && !lockCamera(card, viewer, cameraAnchor)) {
                if (cameraAnchor.isValid()) {
                    cameraAnchor.remove();
                }
            }
            refreshTitle(card);
            refreshLabels(card);
            return true;
        } catch (RuntimeException e) {
            cards.remove(card);
            releaseCamera(card);
            for (Display display : card.displays) {
                if (display != null && display.isValid()) {
                    display.remove();
                }
            }
            card.displays.clear();
            card.viewer = null;
            if (cameraAnchor != null && cameraAnchor.isValid()) {
                cameraAnchor.remove();
            }
            return false;
        }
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

    /** True while this screen holds the camera of the given viewer in spectator mode. */
    public boolean isCameraLocked(UUID viewerId) {
        if (viewerId == null) {
            return false;
        }
        for (Card card : cards) {
            if (card.cameraLocked && card.viewerId.equals(viewerId)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ per-tick tracking and animation

    private void tick() {
        elapsedTicks++;
        for (Card card : cards) {
            Player viewer = Bukkit.getPlayer(card.viewerId);
            if (viewer != null && viewer.isOnline()) {
                trackOrLock(card, viewer);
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
     * Keeps a locked viewer in spectator mode on the camera anchor, or positions the
     * card in front of the viewer's eye every tick when the camera is not locked.
     */
    private void trackOrLock(Card card, Player viewer) {
        if (card.cameraLocked) {
            ArmorStand anchor = card.anchor;
            if (anchor == null || !anchor.isValid()) {
                releaseCamera(card);
                trackViewer(card, viewer);
                return;
            }
            try {
                if (viewer.getGameMode() != GameMode.SPECTATOR) {
                    viewer.setGameMode(GameMode.SPECTATOR);
                }
                if (viewer.getSpectatorTarget() != anchor) {
                    viewer.setSpectatorTarget(anchor);
                }
                if (viewer.getGameMode() == GameMode.SPECTATOR && viewer.getSpectatorTarget() == anchor) {
                    return;
                }
            } catch (RuntimeException ignored) {
                // Fall back to per-tick card tracking below.
            }
            releaseCamera(card);
        }
        trackViewer(card, viewer);
    }

    /**
     * Pins every display of one card at {@code eye + direction * distance} and rotates it
     * with the viewer's yaw and pitch, so the card is always flat and centered on screen.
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
            if (t >= phase1 && !card.rankUpTriggered) {
                card.rankUpTriggered = true;
                if (viewer != null) {
                    playHudSound(viewer, "rank-up", 1.0f, 1.2f);
                }
            }
            if (t <= phase1) {
                double u = t / (double) phase1;
                fraction = lerp(card.fromProgress, 1.0, easeOut(u));
                material = card.fillNormal;
                playTickSound(viewer, t, phase1);
            } else if (t <= phase2Start && flash > 0) {
                fraction = 1.0;
                boolean flashOn = ((t - phase1) / 2) % 2 == 0;
                material = flashOn ? card.fillHighlight : card.fillNormal;
            } else if (t <= animationTicks && phase2 > 0) {
                int p = t - phase2Start - 1;
                double u = phase2 <= 1 ? 0.0 : p / (double) (phase2 - 1);
                fraction = lerp(0.0, card.toProgress, easeOut(u));
                material = card.fillNormal;
                if (p > 0) {
                    playTickSound(viewer, p, phase2 - 1);
                }
            } else {
                fraction = card.toProgress;
                material = card.fillNormal;
            }
        } else {
            if (t <= animationTicks) {
                double u = t / (double) animationTicks;
                fraction = lerp(card.fromProgress, card.toProgress, easeOut(u));
                if (Math.abs(card.fromProgress - card.toProgress) > 0.0001) {
                    playTickSound(viewer, t, animationTicks);
                }
            } else {
                fraction = card.toProgress;
            }
            material = card.fillNormal;
        }
        refreshTitle(card);
        refreshLabels(card);
        updateFill(card, fraction, material);
    }

    /** Tick up to which the old rank, old icon and old/new labels stay while filling to 100%. */
    private int promotionResetTick(Card card) {
        int phase1 = Math.max(1, (int) Math.round(animationTicks * 0.6));
        int flash = phase1 < animationTicks
                ? Math.min(MAX_FLASH_TICKS, Math.max(0, animationTicks - phase1 - 1))
                : 0;
        return phase1 + flash;
    }

    /** Rank whose title and emblem are shown: the old rank during a rank-up fill, else the new rank. */
    private RankTier currentTitleTier(Card card) {
        if (card.promoted && elapsedTicks <= promotionResetTick(card)) {
            return card.side.oldTier();
        }
        return card.side.newTier();
    }

    /** Updates the rank title and the top-center rank icon when the shown tier changes. */
    private void refreshTitle(Card card) {
        RankTier tier = currentTitleTier(card);
        String key = tier.id();
        if (key.equals(card.lastTitleKey)) {
            return;
        }
        card.lastTitleKey = key;
        if (card.titleLabel != null && card.titleLabel.isValid()) {
            boolean old = card.side.oldTier().id().equals(key);
            card.titleLabel.text(old ? card.titleOld : card.titleNew);
        }
        Material material = emblemMaterial(tier);
        if (card.emblem != null && card.emblem.isValid() && card.emblemMaterial != material) {
            card.emblemMaterial = material;
            card.emblem.setItemStack(new ItemStack(material));
        }
    }

    /** Updates the left and right rank labels and their end-aligned positions when they change. */
    private void refreshLabels(Card card) {
        boolean promoting = card.promoted && elapsedTicks <= promotionResetTick(card);
        RankTier leftTier = promoting ? card.side.oldTier() : card.side.newTier();
        RankTier rightTier = promoting ? card.side.newTier() : card.nextTier;
        boolean rightMax = !promoting && card.nextTier == null;
        String key = leftTier.id() + "|" + (rightMax ? "max" : rightTier.id());
        if (key.equals(card.lastLabelKey)) {
            return;
        }
        card.lastLabelKey = key;
        LabelSet labels = labelSet(card, leftTier, rightTier, rightMax);
        if (card.leftLabel != null && card.leftLabel.isValid()) {
            card.leftLabel.text(labels.left());
            card.leftLabel.setTransformation(textTransformation(
                    (float) labelX(card, labels.left(), true), card.labelsBoxBottom, card.labelsZ, card.labelScale));
        }
        if (card.rightLabel != null && card.rightLabel.isValid()) {
            card.rightLabel.text(labels.right());
            card.rightLabel.setTransformation(textTransformation(
                    (float) labelX(card, labels.right(), false), card.labelsBoxBottom, card.labelsZ, card.labelScale));
        }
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

    private void playTickSound(Player viewer, int step, int totalSteps) {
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
            releaseCamera(card);
            for (Display display : card.displays) {
                if (display != null && display.isValid()) {
                    display.remove();
                }
            }
            card.displays.clear();
            card.viewer = null;
        }
        cards.clear();
        if (session != null) {
            session.removeResultEntities();
        }
    }

    // ------------------------------------------------------------------ text templates

    private Component titleComponent(Card card, RankTier tier) {
        List<TagResolver> resolvers = new ArrayList<>(card.baseResolvers);
        Component upper = uppercase(Text.parse(tier.display()));
        resolvers.add(Placeholder.component("rank_upper", upper));
        resolvers.add(Placeholder.unparsed("rank_upper_plain", plain(upper)));
        return config.component(TEXTS + ".rank-title", resolvers.toArray(TagResolver[]::new));
    }

    private LabelSet labelSet(Card card, RankTier leftTier, RankTier rightTier, boolean rightMax) {
        Component leftStyled = Text.parse(leftTier.display());
        Component rightStyled = rightMax ? card.maxRank : Text.parse(rightTier.display());
        List<TagResolver> resolvers = new ArrayList<>(card.baseResolvers);
        resolvers.add(Placeholder.component("left_rank", leftStyled));
        resolvers.add(Placeholder.unparsed("left_rank_plain", plain(leftStyled)));
        resolvers.add(Placeholder.component("right_rank", rightStyled));
        resolvers.add(Placeholder.unparsed("right_rank_plain", plain(rightStyled)));
        TagResolver[] all = resolvers.toArray(TagResolver[]::new);
        return new LabelSet(
                card.hasLeftLabel ? config.component(TEXTS + ".progress-left", all) : Component.empty(),
                card.hasRightLabel ? config.component(TEXTS + ".progress-right", all) : Component.empty());
    }

    private void addTextResolvers(List<TagResolver> resolvers, String playerName, String opponentName,
                                  DuelStatsService.EloSide side, DuelStatsService.DuelSnapshot snapshot,
                                  int ownScore, int opponentScore) {
        int delta = side.delta();
        String signedDelta = delta > 0 ? "+" + delta : Integer.toString(delta);
        Component rankNew = Text.parse(side.newTier().display());
        Component rankOld = Text.parse(side.oldTier().display());
        resolvers.add(Placeholder.unparsed("player", safe(playerName)));
        resolvers.add(Placeholder.unparsed("opponent", safe(opponentName)));
        resolvers.add(Placeholder.unparsed("rank_icon", safe(side.newTier().icon())));
        resolvers.add(Placeholder.component("rank", rankNew));
        resolvers.add(Placeholder.unparsed("rank_plain", plain(rankNew)));
        resolvers.add(Placeholder.unparsed("rank_id", side.newTier().id()));
        resolvers.add(Placeholder.unparsed("old_rank_icon", safe(side.oldTier().icon())));
        resolvers.add(Placeholder.component("old_rank", rankOld));
        resolvers.add(Placeholder.unparsed("old_rank_plain", plain(rankOld)));
        resolvers.add(Placeholder.unparsed("new_rank_icon", safe(side.newTier().icon())));
        resolvers.add(Placeholder.component("new_rank", rankNew));
        resolvers.add(Placeholder.unparsed("new_rank_plain", plain(rankNew)));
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

    // ------------------------------------------------------------------ spawning helpers

    private Location anchor(Player viewer) {
        return cardLocation(viewer.getEyeLocation());
    }

    /** Fixed card location in front of the leveled camera anchor, facing back at its eye. */
    private Location anchor(ArmorStand cameraAnchor) {
        return cardLocation(cameraAnchor.getEyeLocation());
    }

    private Location cardLocation(Location eye) {
        Vector direction = eye.getDirection();
        if (direction.lengthSquared() < 1.0E-8) {
            direction = new Vector(0.0, 0.0, 1.0);
        }
        direction.normalize();
        Vector center = eye.toVector().add(direction.multiply(config.duelResultsDistance()));
        return new Location(eye.getWorld(), center.getX(), center.getY(), center.getZ(),
                normalizeYaw(eye.getYaw() + 180.0f), -eye.getPitch());
    }

    /**
     * Spawns the invisible, marker, no-gravity armor stand that becomes the spectator
     * camera. It is placed at the viewer's eye with the viewer's yaw and a level pitch.
     */
    private ArmorStand spawnCameraAnchor(Player viewer) {
        Location eye = viewer.getEyeLocation();
        World world = eye.getWorld();
        if (world == null) {
            return null;
        }
        float yaw = normalizeYaw(eye.getYaw());
        try {
            ArmorStand anchor = world.spawn(eye, ArmorStand.class, entity -> {
                entity.setPersistent(false);
                entity.setVisibleByDefault(false);
                entity.setMarker(true);
                entity.setInvisible(true);
                entity.setGravity(false);
                entity.setInvulnerable(true);
                entity.setSilent(true);
                entity.setCollidable(false);
                entity.setCanPickupItems(false);
                entity.setBasePlate(false);
                entity.setArms(false);
                entity.setRotation(yaw, 0.0f);
                entity.addScoreboardTag(ENTITY_TAG);
            });
            if (anchor != null) {
                anchor.setRotation(yaw, 0.0f);
            }
            return anchor;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Locks the viewer's camera onto the anchor in spectator mode. Saves the previous game
     * mode, location and spectator target so {@link #releaseCamera(Card)} can restore them.
     */
    private boolean lockCamera(Card card, Player viewer, ArmorStand anchor) {
        card.previousGameMode = viewer.getGameMode();
        card.previousLocation = viewer.getLocation().clone();
        Entity previousTarget = viewer.getSpectatorTarget();
        card.previousSpectatorTarget = previousTarget == null ? null : previousTarget.getUniqueId();
        try {
            viewer.showEntity(plugin, anchor);
            for (Player other : Bukkit.getOnlinePlayers()) {
                if (!other.getUniqueId().equals(viewer.getUniqueId())) {
                    other.hideEntity(plugin, anchor);
                }
            }
            if (session != null) {
                session.trackResultEntity(anchor);
            }
            if (viewer.getGameMode() != GameMode.SPECTATOR) {
                viewer.setGameMode(GameMode.SPECTATOR);
            }
            if (viewer.getSpectatorTarget() != anchor) {
                viewer.setSpectatorTarget(anchor);
            }
            if (viewer.getGameMode() == GameMode.SPECTATOR && viewer.getSpectatorTarget() == anchor) {
                card.anchor = anchor;
                card.cameraLocked = true;
                return true;
            }
            restoreCamera(card, viewer);
            return false;
        } catch (RuntimeException e) {
            restoreCamera(card, viewer);
            return false;
        }
    }

    /** Restores the game mode, location and spectator target saved when the camera was locked. */
    private void restoreCamera(Card card, Player viewer) {
        try {
            if (viewer.getSpectatorTarget() != null) {
                viewer.setSpectatorTarget(null);
            }
        } catch (RuntimeException ignored) {
            // The viewer may already be leaving the server.
        }
        try {
            if (viewer.getGameMode() != card.previousGameMode) {
                viewer.setGameMode(card.previousGameMode);
            }
        } catch (RuntimeException ignored) {
            // The viewer may already be leaving the server.
        }
        try {
            if (card.previousLocation != null && card.previousLocation.getWorld() != null) {
                viewer.teleport(card.previousLocation);
            }
        } catch (RuntimeException ignored) {
            // The viewer may already be leaving the server.
        }
        if (card.previousSpectatorTarget != null) {
            try {
                Entity previous = Bukkit.getEntity(card.previousSpectatorTarget);
                if (previous != null && previous.isValid()) {
                    viewer.setSpectatorTarget(previous);
                }
            } catch (RuntimeException ignored) {
                // The previous spectator target is gone.
            }
        }
    }

    /** Releases the camera lock (if any), restores the viewer and removes the anchor. */
    private void releaseCamera(Card card) {
        ArmorStand anchor = card.anchor;
        boolean locked = card.cameraLocked;
        card.cameraLocked = false;
        card.anchor = null;
        if (locked) {
            Player viewer = Bukkit.getPlayer(card.viewerId);
            if (viewer == null) {
                viewer = card.viewer;
            }
            if (viewer != null) {
                restoreCamera(card, viewer);
            }
        }
        if (anchor != null && anchor.isValid()) {
            anchor.remove();
        }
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
                                  float x, float y, float z, float scale) {
        Transformation transformation = new Transformation(
                new Vector3f(x, y, z),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f),
                new Vector3f(scale, scale, scale),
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
                                  TextDisplay.TextAlignment alignment, float x, float boxBottomY, float z, float scale) {
        Transformation transformation = textTransformation(x, boxBottomY, z, scale);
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
        if (display == null) {
            return;
        }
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
     * TextDisplay pivot is the bottom center of the text block, so the translation is
     * the requested box bottom and the block grows upward from there.
     */
    private static Transformation textTransformation(float x, float boxBottomY, float z, float scale) {
        return new Transformation(
                new Vector3f(x, boxBottomY, z),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f),
                new Vector3f(scale, scale, 1.0f),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f));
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
                new Vector3f(left, bottom, card.fillZ - card.barDepth / 2.0f),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f),
                new Vector3f(fillWidth, card.barHeight, card.barDepth),
                new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f));
    }

    /** Horizontal pivot of a label so its left or right edge lines up with a bar end. */
    private static double labelX(Card card, Component text, boolean left) {
        double width = textWidthPx(text) * card.labelScale * FONT_PIXEL;
        double half = card.barWidth / 2.0;
        return left ? -half + width / 2.0 : half - width / 2.0;
    }

    private static Material emblemMaterial(RankTier tier) {
        return tier == null || tier.item() == null ? Material.PAPER : tier.item();
    }

    // ------------------------------------------------------------------ text measuring helpers

    private static String plain(Component component) {
        return component == null ? "" : PlainTextComponentSerializer.plainText().serialize(component);
    }

    /** Width of the plain text of a component in default-font pixels, including bold glyphs. */
    private static int textWidthPx(Component component) {
        if (component == null) {
            return 0;
        }
        int[] width = {0};
        collectWidth(component, false, width);
        return width[0];
    }

    private static void collectWidth(Component component, boolean parentBold, int[] width) {
        boolean bold = parentBold;
        TextDecoration.State state = component.decoration(TextDecoration.BOLD);
        if (state != TextDecoration.State.NOT_SET) {
            bold = state == TextDecoration.State.TRUE;
        }
        if (component instanceof TextComponent text) {
            String content = text.content();
            for (int i = 0; i < content.length(); ) {
                int codePoint = content.codePointAt(i);
                i += Character.charCount(codePoint);
                width[0] += glyphAdvance(codePoint, bold);
            }
        }
        for (Component child : component.children()) {
            collectWidth(child, bold, width);
        }
    }

    /** Advance width of one glyph in pixels including the 1 px spacing of the default font. */
    private static int glyphAdvance(int codePoint, boolean bold) {
        int advance;
        if (codePoint == ' ') {
            advance = 4;
        } else if (codePoint == '!' || codePoint == '\'' || codePoint == ',' || codePoint == '.'
                || codePoint == ':' || codePoint == ';' || codePoint == 'i' || codePoint == '|') {
            advance = 2;
        } else if (codePoint == '`' || codePoint == 'l') {
            advance = 3;
        } else if (codePoint == '"' || codePoint == '(' || codePoint == ')' || codePoint == '*'
                || codePoint == 'I' || codePoint == '[' || codePoint == ']' || codePoint == 't'
                || codePoint == '{' || codePoint == '}') {
            advance = 4;
        } else if (codePoint == '<' || codePoint == '>' || codePoint == 'f' || codePoint == 'k') {
            advance = 5;
        } else if (codePoint == '@' || codePoint == '~') {
            advance = 7;
        } else if (codePoint > 0x7F) {
            advance = 9;
        } else {
            advance = 6;
        }
        return advance + (bold ? 1 : 0);
    }

    /** Uppercases every text part of a component while keeping its colors and decorations. */
    private static Component uppercase(Component component) {
        if (component instanceof TextComponent text) {
            TextComponent.Builder builder = Component.text()
                    .content(text.content().toUpperCase(Locale.ROOT))
                    .style(text.style());
            for (Component child : text.children()) {
                builder.append(uppercase(child));
            }
            return builder.build();
        }
        if (component.children().isEmpty()) {
            return component;
        }
        List<Component> children = new ArrayList<>(component.children().size());
        for (Component child : component.children()) {
            children.add(uppercase(child));
        }
        return Component.empty().style(component.style()).append(children);
    }

    // ------------------------------------------------------------------ math helpers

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

    private record LabelSet(Component left, Component right) {
    }

    private static final class Card {
        private final UUID viewerId;
        private final List<Display> displays = new ArrayList<>();
        private Player viewer;
        private boolean cameraLocked;
        private ArmorStand anchor;
        private GameMode previousGameMode = GameMode.SURVIVAL;
        private Location previousLocation;
        private UUID previousSpectatorTarget;
        private List<TagResolver> baseResolvers = List.of();
        private DuelStatsService.EloSide side;
        private boolean winner;
        private boolean promoted;
        private RankTier nextTier;
        private Component maxRank = Component.empty();
        private Component titleOld = Component.empty();
        private Component titleNew = Component.empty();
        private Component eloText = Component.empty();
        private Component deltaText = Component.empty();
        private boolean hasTitle;
        private boolean hasElo;
        private boolean hasDeltaTemplate;
        private boolean hasLeftLabel;
        private boolean hasRightLabel;
        private double fromProgress;
        private double toProgress;
        private float barWidth;
        private float barHeight;
        private float barDepth;
        private float barY;
        private float fillZ;
        private Material fillNormal = Material.YELLOW_CONCRETE;
        private Material fillHighlight = Material.GOLD_BLOCK;
        private Material lastFillMaterial;
        private double lastFraction = Double.NaN;
        private float labelScale;
        private float labelsBoxBottom;
        private float labelsZ;
        private String lastTitleKey = "";
        private String lastLabelKey = "";
        private BlockDisplay fill;
        private ItemDisplay emblem;
        private Material emblemMaterial;
        private TextDisplay titleLabel;
        private TextDisplay leftLabel;
        private TextDisplay rightLabel;
        private boolean rankUpTriggered;

        private Card(UUID viewerId) {
            this.viewerId = viewerId;
        }
    }
}
