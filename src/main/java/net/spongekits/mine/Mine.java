package net.spongekits.mine;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One cuboidal mine: its region, block composition, reset timer and live reset state.
 *
 * <p>Region coordinates are inclusive. Runtime fields such as the countdown and the active
 * regeneration job are kept in memory; the saved fields are written to {@code mines.yml} by
 * {@link MineManager}.</p>
 */
public final class Mine {

    /** Hard upper limit for a mine volume, independent of the configurable limit. */
    public static final int MAX_VOLUME_LIMIT = 16_000_000;

    /** Permission that always allows mining in every mine. */
    public static final String PERMISSION_ADMIN = "sponge.admin";
    /** Wildcard permission that always allows mining in every mine. */
    public static final String PERMISSION_ALL = "sponge.mine.*";
    // Node characters; '*' is accepted so wildcard nodes such as "sponge.mine.*" are valid.
    private static final Pattern PERMISSION_PATTERN = Pattern.compile("[a-z0-9_.*-]{1,64}");

    /** One block type and its weight in percent. */
    public record BlockWeight(Material material, double percent) {
        public BlockWeight {
            if (material == null) {
                throw new IllegalArgumentException("material must not be null");
            }
            if (!Double.isFinite(percent) || percent <= 0.0) {
                throw new IllegalArgumentException("percent must be a positive number");
            }
        }

        /** Percent without trailing zeros, for example {@code 99} or {@code 0.5}. */
        public String percentText() {
            return formatPercent(percent);
        }
    }

    /** Reset announcements that a mine can override in mines.yml. */
    public enum ResetMessage {
        BROADCAST("reset-broadcast", "mines.reset-broadcast"),
        MANUAL("reset-manual", "mines.reset-manual"),
        ACTIONBAR("reset-actionbar", "mines.reset-actionbar");

        private final String key;
        private final String configPath;

        ResetMessage(String key, String configPath) {
            this.key = key;
            this.configPath = configPath;
        }

        /** Field name in mines.yml and setting name in {@code /sponge mine broadcast}. */
        public String key() {
            return key;
        }

        /** Global config.yml path used when the mine has no override. */
        public String configPath() {
            return configPath;
        }
    }

    private final String name;
    private final String worldName;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int maxX;
    private final int maxY;
    private final int maxZ;

    private volatile String permission;
    private volatile Boolean broadcastResetOverride;
    private volatile Double resetRadiusOverride;
    private volatile String resetBroadcastOverride;
    private volatile String resetManualOverride;
    private volatile String resetActionbarOverride;
    private volatile List<BlockWeight> composition = List.of();
    private volatile long timerSeconds;
    private volatile long nextResetAt;
    private volatile boolean pendingReset;
    private volatile boolean filled;
    private volatile long minedBlocks;
    private volatile MineManager.RegenJob job;
    private volatile boolean worldMissingWarned;
    private volatile boolean noBlocksWarned;

    public Mine(String name, String worldName, int x1, int y1, int z1, int x2, int y2, int z2) {
        this.name = name;
        this.worldName = worldName;
        this.permission = defaultPermission(name);
        this.minX = Math.min(x1, x2);
        this.minY = Math.min(y1, y2);
        this.minZ = Math.min(z1, z2);
        this.maxX = Math.max(x1, x2);
        this.maxY = Math.max(y1, y2);
        this.maxZ = Math.max(z1, z2);
    }

    public String name() {
        return name;
    }

    public String worldName() {
        return worldName;
    }

    public int minX() {
        return minX;
    }

    public int minY() {
        return minY;
    }

    public int minZ() {
        return minZ;
    }

    public int maxX() {
        return maxX;
    }

    public int maxY() {
        return maxY;
    }

    public int maxZ() {
        return maxZ;
    }

    /** Total number of blocks in the region, clamped to {@link Integer#MAX_VALUE} on overflow. */
    public int volume() {
        long dx = (long) maxX - minX + 1L;
        long dy = (long) maxY - minY + 1L;
        long dz = (long) maxZ - minZ + 1L;
        try {
            long volume = Math.multiplyExact(Math.multiplyExact(dx, dy), dz);
            return volume > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) volume;
        } catch (ArithmeticException e) {
            return Integer.MAX_VALUE;
        }
    }

    // ------------------------------------------------------------------ permission

    /** Required permission node, or an empty string when every player may mine here. */
    public String permission() {
        return permission;
    }

    /**
     * Sets the required permission after normalizing it. Returns {@code false} and keeps the
     * old node when the input is not a valid node.
     */
    public boolean setPermission(String input) {
        String node = normalizePermission(input);
        if (node == null) {
            return false;
        }
        this.permission = node;
        return true;
    }

    /** Permission text for messages and the mine list, with a fallback when no permission is required. */
    public String permissionText(String noPermissionFallback) {
        String node = permission;
        return node.isEmpty() ? noPermissionFallback : node;
    }

    /** True when the player may break blocks in this mine. */
    public boolean canMine(Player player) {
        String node = permission;
        if (node.isEmpty()) {
            return true;
        }
        return player != null && (player.hasPermission(PERMISSION_ADMIN)
                || player.hasPermission(PERMISSION_ALL)
                || player.hasPermission(node));
    }

    /** Default permission node of a mine: {@code sponge.mine.<name>}. */
    public static String defaultPermission(String name) {
        return "sponge.mine." + name;
    }

    /**
     * Normalizes a permission node (trimmed and lowercase). Returns an empty string for
     * {@code none} (no permission required), or {@code null} when the input is not a valid node.
     */
    public static String normalizePermission(String input) {
        if (input == null) {
            return null;
        }
        String node = input.trim().toLowerCase(Locale.ROOT);
        if (node.isEmpty() || node.equals("none")) {
            return "";
        }
        return PERMISSION_PATTERN.matcher(node).matches() ? node : null;
    }

    // ------------------------------------------------------------------ broadcast overrides

    /** True/false override for {@code mines.broadcast-reset}, or {@code null} to use config.yml. */
    public Boolean broadcastResetOverride() {
        return broadcastResetOverride;
    }

    public void setBroadcastResetOverride(Boolean value) {
        this.broadcastResetOverride = value;
    }

    /** Radius override in blocks for {@code mines.reset-radius}, or {@code null} to use config.yml. */
    public Double resetRadiusOverride() {
        return resetRadiusOverride;
    }

    /**
     * Stores a normalized radius override: {@code 0} sends the broadcast globally, a positive
     * value is at least 1 block. {@code null} or a non-finite value clears the override.
     */
    public void setResetRadiusOverride(Double radius) {
        if (radius == null || !Double.isFinite(radius)) {
            this.resetRadiusOverride = null;
        } else if (radius <= 0.0) {
            this.resetRadiusOverride = 0.0;
        } else {
            this.resetRadiusOverride = Math.max(1.0, radius);
        }
    }

    /** Sets or clears the override of one reset message. {@code null} restores the config.yml text. */
    public void setResetMessageOverride(ResetMessage message, String text) {
        switch (message) {
            case BROADCAST -> resetBroadcastOverride = text;
            case MANUAL -> resetManualOverride = text;
            case ACTIONBAR -> resetActionbarOverride = text;
        }
    }

    /** Returns the override of one reset message, or {@code null} when the config.yml text is used. */
    public String resetMessageOverride(ResetMessage message) {
        return switch (message) {
            case BROADCAST -> resetBroadcastOverride;
            case MANUAL -> resetManualOverride;
            case ACTIONBAR -> resetActionbarOverride;
        };
    }

    public void clearBroadcastOverrides() {
        broadcastResetOverride = null;
        resetRadiusOverride = null;
        resetBroadcastOverride = null;
        resetManualOverride = null;
        resetActionbarOverride = null;
    }

    /** Checks whether a block position lies inside this mine in the given world. */
    public boolean contains(World world, int x, int y, int z) {
        return world != null && worldName.equals(world.getName())
                && x >= minX && x <= maxX
                && y >= minY && y <= maxY
                && z >= minZ && z <= maxZ;
    }

    /** Checks whether a location lies inside this mine. */
    public boolean contains(Location location) {
        return location != null && contains(location.getWorld(),
                location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    // ------------------------------------------------------------------ composition

    public List<BlockWeight> composition() {
        return composition;
    }

    public void setComposition(List<BlockWeight> blocks) {
        this.composition = List.copyOf(blocks);
        this.noBlocksWarned = false;
    }

    /** Composition text such as {@code COAL_ORE 99%, DIAMOND_ORE 1%}, or the fallback when empty. */
    public String compositionText(String emptyFallback) {
        List<BlockWeight> blocks = composition;
        if (blocks.isEmpty()) {
            return emptyFallback;
        }
        StringBuilder out = new StringBuilder();
        for (BlockWeight block : blocks) {
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(block.material().name()).append(' ').append(block.percentText()).append('%');
        }
        return out.toString();
    }

    public static String formatPercent(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    // ------------------------------------------------------------------ timer

    public long timerSeconds() {
        return timerSeconds;
    }

    public void setTimerSeconds(long seconds) {
        this.timerSeconds = seconds;
    }

    /** Epoch milliseconds of the next automatic reset, or 0 when no timer is set. */
    public long nextResetAt() {
        return nextResetAt;
    }

    public void setNextResetAt(long epochMillis) {
        this.nextResetAt = epochMillis;
    }

    /** True while a reset was started or interrupted and still needs to finish. */
    public boolean pendingReset() {
        return pendingReset;
    }

    public void setPendingReset(boolean pending) {
        this.pendingReset = pending;
    }

    public boolean isFilled() {
        return filled;
    }

    public void setFilled(boolean filled) {
        this.filled = filled;
    }

    public boolean isWorldMissingWarned() {
        return worldMissingWarned;
    }

    public void setWorldMissingWarned(boolean warned) {
        this.worldMissingWarned = warned;
    }

    public boolean isNoBlocksWarned() {
        return noBlocksWarned;
    }

    public void setNoBlocksWarned(boolean warned) {
        this.noBlocksWarned = warned;
    }

    // ------------------------------------------------------------------ reset state

    MineManager.RegenJob job() {
        return job;
    }

    void setJob(MineManager.RegenJob job) {
        this.job = job;
    }

    /** Clears mining progress when a new reset starts. */
    void markResetStarted() {
        filled = false;
        minedBlocks = 0L;
    }

    /** Marks the mine as completely filled after a reset finishes. */
    void markFilled() {
        filled = true;
        minedBlocks = 0L;
    }

    /** Counts one block that a player or an explosion removed from this mine. */
    void recordMinedBlock() {
        if (job != null || !filled) {
            return;
        }
        long limit = volume();
        if (minedBlocks < limit) {
            minedBlocks = minedBlocks + 1L;
        }
    }

    /**
     * Percentage of the mine that is currently filled, from 0 to 100. While a reset is
     * running this is the share of blocks already placed. Afterwards it starts at 100 and
     * drops as players mine blocks, until the next reset starts again.
     */
    public int percentFilled() {
        int volume = volume();
        if (volume <= 0) {
            return 0;
        }
        MineManager.RegenJob current = job;
        if (current != null) {
            int percent = (int) Math.floor(current.placedBlocks() * 100.0 / volume);
            return Math.max(0, Math.min(100, percent));
        }
        if (!filled) {
            return 0;
        }
        long mined = Math.min(minedBlocks, volume);
        long remaining = volume - mined;
        return (int) Math.max(0L, Math.min(100L, Math.round(remaining * 100.0 / volume)));
    }
}
