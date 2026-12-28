package net.spongekits.duel;

import java.util.UUID;

/**
 * A pending duel challenge sent from one player to another. The private token is
 * part of the clickable chat commands so a click can only act on this request.
 */
public final class DuelRequest {

    private final UUID challenger;
    private final String challengerName;
    private final UUID target;
    private final String targetName;
    private final DuelSettings settings;
    private final String token;
    private final long expiresAtMillis;

    public DuelRequest(UUID challenger, String challengerName, UUID target, String targetName,
                       DuelSettings settings, String token, long expiresAtMillis) {
        this.challenger = challenger;
        this.challengerName = challengerName;
        this.target = target;
        this.targetName = targetName;
        this.settings = settings;
        this.token = token;
        this.expiresAtMillis = expiresAtMillis;
    }

    public UUID challenger() {
        return challenger;
    }

    public String challengerName() {
        return challengerName;
    }

    public UUID target() {
        return target;
    }

    public String targetName() {
        return targetName;
    }

    public DuelSettings settings() {
        return settings;
    }

    public String token() {
        return token;
    }

    public boolean isExpired(long nowMillis) {
        return nowMillis >= expiresAtMillis;
    }

    public boolean involves(UUID playerId) {
        return challenger.equals(playerId) || target.equals(playerId);
    }
}
