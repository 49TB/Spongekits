package net.spongekits.duel;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.spongekits.config.PluginConfig;
import net.spongekits.util.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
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
 * Personal 3D results card for one finished duel, built from {@link TextDisplay}
 * entities with a {@link Display.Billboard#FIXED} billboard that is rotated to
 * face its viewer.
 *
 * <p>Every viewer gets their own entities. They are hidden by default
 * ({@code setVisibleByDefault(false)}) and shown only to that viewer with
 * {@code Player#showEntity}, so the two cards never overlap and other players
 * never see them. All spawned displays are registered in the session entity
 * tracker and removed when the screen ends, on disconnect and on plugin disable.</p>
 */
public final class DuelResultsScreen {

    /** Scoreboard tag of every display spawned by this class. */
    public static final String ENTITY_TAG = "spongekits_duel_results";

    /** Rendered height in blocks of one text line at scale 1 (10 px at 1/40 block per pixel). */
    private static final double LINE_HEIGHT = 0.25;
    /** Small offset of the text rows toward the viewer so they sit in front of the card. */
    private static final double CONTENT_DEPTH = 0.04;
    private static final double TITLE_ROW = 1.08;
    private static final double OUTCOME_ROW = 0.66;
    private static final double DETAILS_ROW = 0.22;
    private static final double DELTA_ROW = -0.10;
    private static final double RANK_CHANGE_ROW = -0.40;
    private static final double PROGRESS_ROW = -0.76;
    private static final double FOOTER_ROW = -1.10;

    private final Plugin plugin;
    private final PluginConfig config;
    private final DuelStatsService stats;
    private final DuelSession session;
    private final Runnable onFinished;
    private final List<Card> cards = new ArrayList<>();
    private BukkitTask task;
    private int elapsedTicks;
    private boolean removed;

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
     * Spawns one viewer's personal results card in front of them at eye height.
     *
     * @return {@code true} when at least one display was spawned for the viewer
     */
    public boolean addViewer(Player viewer, boolean winner, DuelStatsService.EloSide side, boolean eloApplied,
                             String opponentName, int ownScore, int opponentScore, DuelStatsService.DuelSnapshot snapshot) {
        if (viewer == null || !viewer.isOnline()) {
            return false;
        }
        Location eye = viewer.getEyeLocation();
        World world = eye.getWorld();
        if (world == null) {
            return false;
        }
        double overall = config.duelResultsScale();
        float eyeYaw = eye.getYaw();
        Vector forward = horizontalForward(eyeYaw);
        Vector center = eye.toVector().add(forward.clone().multiply(config.duelResultsDistance()));
        Vector towardViewer = forward.clone().multiply(-1.0);
        float facingYaw = normalizeYaw(eyeYaw + 180.0f);
        Card card = new Card(viewer.getUniqueId(), center, towardViewer);
        card.side = side;
        card.highlight = side.promoted();
        card.fromProgress = stats.progressAt(side.oldTierIndex(), side.oldElo());
        card.toProgress = stats.progressAt(side.newTierIndex(), side.newElo());
        RankTier nextTier = stats.nextTier(side.newTierIndex());
        card.nextRank = nextTier != null
                ? Text.parse(nextTier.display())
                : config.component("duels.results-screen.max-rank");

        List<TagResolver> base = new ArrayList<>();
        addTextResolvers(base, viewer.getName(), opponentName, side, snapshot, ownScore, opponentScore);
        card.baseResolvers = base;

        // 1. Dark rectangular backdrop card: one line of spaces scaled into a solid panel.
        int spaces = config.duelResultsBackgroundSpaces();
        double bgScaleX = config.duelResultsBackdropScaleX() * overall;
        double bgScaleY = config.duelResultsBackdropScaleY() * overall;
        double bgHeight = LINE_HEIGHT * bgScaleY;
        TextDisplay backdrop = spawn(world, center.clone().add(new Vector(0.0, -bgHeight / 2.0, 0.0)),
                facingYaw, Component.text(" ".repeat(spaces)), bgScaleX, bgScaleY, viewer, card);
        if (backdrop != null) {
            backdrop.setLineWidth(Math.max(2000, spaces * 8));
            backdrop.setBackgroundColor(Color.fromARGB(config.duelResultsBackgroundArgb()));
            backdrop.setDefaultBackground(false);
        }

        // 2. Header: MATCH RESULTS title and the VICTORY / DEFEAT outcome.
        addRow(world, card, viewer, facingYaw, overall, TITLE_ROW, textScale("title", 0.85),
                "duels.results-screen.title", base.toArray(TagResolver[]::new));
        addRow(world, card, viewer, facingYaw, overall, OUTCOME_ROW, textScale("outcome", 1.65),
                winner ? "duels.results-screen.victory" : "duels.results-screen.defeat",
                base.toArray(TagResolver[]::new));

        // 3. Player rank, current ELO and the green or red ELO delta.
        addRow(world, card, viewer, facingYaw, overall, DETAILS_ROW, textScale("details", 1.0),
                "duels.results-screen.rank-line", base.toArray(TagResolver[]::new));
        int delta = side.delta();
        String deltaKey = !eloApplied || delta == 0
                ? "duels.results-screen.delta-none"
                : (delta > 0 ? "duels.results-screen.delta-gain" : "duels.results-screen.delta-loss");
        addRow(world, card, viewer, facingYaw, overall, DELTA_ROW, textScale("details", 1.0), deltaKey,
                base.toArray(TagResolver[]::new));

        // 4. Rank change line, shown only when the player was promoted or demoted.
        if (side.promoted()) {
            addRow(world, card, viewer, facingYaw, overall, RANK_CHANGE_ROW, textScale("rank-change", 0.8),
                    "duels.results-screen.rank-up", base.toArray(TagResolver[]::new));
        } else if (side.demoted()) {
            addRow(world, card, viewer, facingYaw, overall, RANK_CHANGE_ROW, textScale("rank-change", 0.8),
                    "duels.results-screen.rank-down", base.toArray(TagResolver[]::new));
        }

        // 5. Animated progress bar between the current tier and the next tier.
        double progressScale = textScale("progress", 0.75);
        Vector progressPos = rowOrigin(center, towardViewer, PROGRESS_ROW, progressScale, overall);
        card.progressDisplay = spawn(world, progressPos, facingYaw, Component.empty(),
                progressScale * overall, progressScale * overall, viewer, card);
        updateProgress(card, card.fromProgress);

        // 6. Footer: final score and the player's duel record.
        addRow(world, card, viewer, facingYaw, overall, FOOTER_ROW, textScale("footer", 0.75),
                "duels.results-screen.footer", base.toArray(TagResolver[]::new));

        cards.add(card);
        return true;
    }

    /** Starts the progress bar animation and the facing refresh until the screen expires. */
    public void start() {
        if (removed || cards.isEmpty()) {
            remove();
            return;
        }
        int durationTicks = Math.max(1, config.duelResultsSeconds() * 20);
        int animationTicks = Math.max(1, Math.min(config.duelResultsAnimationTicks(), durationTicks));
        task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(durationTicks, animationTicks), 1L, 1L);
    }

    /** Removes every display of this screen immediately without firing the finish callback. */
    public void remove() {
        cleanup();
    }

    // ------------------------------------------------------------------ animation

    private void tick(int durationTicks, int animationTicks) {
        elapsedTicks++;
        for (Card card : cards) {
            double fraction;
            if (elapsedTicks >= animationTicks) {
                fraction = card.toProgress;
            } else {
                double t = elapsedTicks / (double) animationTicks;
                double eased = 1.0 - Math.pow(1.0 - t, 3.0);
                fraction = card.fromProgress + (card.toProgress - card.fromProgress) * eased;
            }
            updateProgress(card, fraction);
            if (elapsedTicks % 2 == 0 || elapsedTicks >= animationTicks) {
                aimCard(card, Bukkit.getPlayer(card.viewerId));
            }
        }
        if (elapsedTicks >= durationTicks) {
            finishAndNotify();
        }
    }

    private void updateProgress(Card card, double fraction) {
        if (card.progressDisplay == null || !card.progressDisplay.isValid()) {
            return;
        }
        if (!Double.isNaN(card.lastFraction) && Math.abs(fraction - card.lastFraction) < 0.0001) {
            return;
        }
        card.lastFraction = fraction;
        List<TagResolver> resolvers = new ArrayList<>(card.baseResolvers);
        resolvers.add(Placeholder.component("bar", DuelProgressBar.build(config, fraction, card.highlight)));
        resolvers.add(Placeholder.unparsed("percent", Integer.toString((int) Math.round(fraction * 100.0))));
        Component currentRank = Text.parse(card.side.newTier().display());
        resolvers.add(Placeholder.component("current_rank", currentRank));
        resolvers.add(Placeholder.component("left_rank", currentRank));
        resolvers.add(Placeholder.component("next_rank", card.nextRank));
        resolvers.add(Placeholder.component("right_rank", card.nextRank));
        card.progressDisplay.text(config.component("duels.results-screen.progress-line",
                resolvers.toArray(TagResolver[]::new)));
    }

    /** Turns every display of a card around the vertical axis so it faces its viewer. */
    private void aimCard(Card card, Player viewer) {
        if (viewer == null || !viewer.isOnline()) {
            return;
        }
        Vector direction = viewer.getEyeLocation().toVector().subtract(card.center);
        direction.setY(0.0);
        if (direction.lengthSquared() < 1.0E-8) {
            return;
        }
        Location helper = new Location(viewer.getWorld(), 0.0, 0.0, 0.0);
        helper.setDirection(direction);
        float yaw = helper.getYaw();
        for (TextDisplay display : card.displays) {
            if (display != null && display.isValid()) {
                display.setRotation(yaw, 0.0f);
            }
        }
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
            for (TextDisplay display : card.displays) {
                if (display != null && display.isValid()) {
                    display.remove();
                }
            }
        }
        cards.clear();
        session.removeResultEntities();
    }

    // ------------------------------------------------------------------ layout and spawning

    private void addRow(World world, Card card, Player viewer, float facingYaw, double overall,
                        double rowCenter, double scale, String path, TagResolver[] resolvers) {
        if (config.string(path).isBlank()) {
            return;
        }
        Component text = config.component(path, resolvers);
        Vector position = rowOrigin(card.center, card.towardViewer, rowCenter, scale, overall);
        spawn(world, position, facingYaw, text, scale * overall, scale * overall, viewer, card);
    }

    private static Vector rowOrigin(Vector center, Vector towardViewer, double rowCenter, double scale, double overall) {
        double halfHeight = LINE_HEIGHT * scale * overall / 2.0;
        return center.clone()
                .add(new Vector(0.0, rowCenter * overall - halfHeight, 0.0))
                .add(towardViewer.clone().multiply(CONTENT_DEPTH));
    }

    private TextDisplay spawn(World world, Vector position, float yaw, Component text, double scaleX, double scaleY,
                              Player viewer, Card card) {
        Location location = new Location(world, position.getX(), position.getY(), position.getZ(), yaw, 0.0f);
        TextDisplay display = world.spawn(location, TextDisplay.class, entity -> {
            entity.setPersistent(false);
            entity.setVisibleByDefault(false);
            entity.setBillboard(Display.Billboard.FIXED);
            entity.setAlignment(TextDisplay.TextAlignment.CENTER);
            entity.setLineWidth(2000);
            entity.setShadowed(false);
            entity.setSeeThrough(false);
            entity.setDefaultBackground(false);
            entity.addScoreboardTag(ENTITY_TAG);
            entity.text(text);
            entity.setTransformation(new Transformation(
                    new Vector3f(0.0f, 0.0f, 0.0f),
                    new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f),
                    new Vector3f((float) scaleX, (float) scaleY, 1.0f),
                    new AxisAngle4f(0.0f, 0.0f, 0.0f, 1.0f)));
        });
        viewer.showEntity(plugin, display);
        card.displays.add(display);
        session.trackResultEntity(display);
        return display;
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

    private double textScale(String part, double fallback) {
        double value = config.getDouble("duels.results-screen.text-scale." + part, fallback);
        return Double.isFinite(value) ? Math.max(0.1, Math.min(10.0, value)) : fallback;
    }

    private static Vector horizontalForward(float yaw) {
        double radians = Math.toRadians(yaw);
        return new Vector(-Math.sin(radians), 0.0, Math.cos(radians));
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
        private final Vector center;
        private final Vector towardViewer;
        private final List<TextDisplay> displays = new ArrayList<>();
        private List<TagResolver> baseResolvers = List.of();
        private TextDisplay progressDisplay;
        private DuelStatsService.EloSide side;
        private Component nextRank = Component.empty();
        private double fromProgress;
        private double toProgress;
        private double lastFraction = Double.NaN;
        private boolean highlight;

        private Card(UUID viewerId, Vector center, Vector towardViewer) {
            this.viewerId = viewerId;
            this.center = center;
            this.towardViewer = towardViewer;
        }
    }
}
