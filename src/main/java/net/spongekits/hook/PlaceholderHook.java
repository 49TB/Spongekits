package net.spongekits.hook;

/**
 * Small bridge around the optional PlaceholderAPI integration.
 *
 * <p>SpongeKits only creates an implementation when PlaceholderAPI is installed and enabled, so
 * the plugin starts and runs normally without PlaceholderAPI.</p>
 */
public interface PlaceholderHook {

    /**
     * Registers the SpongeKits expansion with PlaceholderAPI. Safe to call again, for example
     * after {@code /papi reload} or during {@code /sponge reload}.
     */
    void register();

    /**
     * Removes the SpongeKits expansion from PlaceholderAPI, for example when the plugin is
     * disabled.
     */
    void unregister();
}
