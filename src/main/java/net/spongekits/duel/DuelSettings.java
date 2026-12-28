package net.spongekits.duel;

/**
 * The rules chosen in the duel configuration GUI.
 *
 * @param keepInventory whether both players get their items back after the match
 * @param building whether players may place and break blocks inside the arena
 * @param rekit whether both players are restored to their round 1 inventory every round
 * @param firstTo number of round wins needed to win the match (best of {@code 2 * firstTo - 1})
 */
public record DuelSettings(boolean keepInventory, boolean building, boolean rekit, int firstTo) {

    public DuelSettings {
        if (firstTo < 1) {
            firstTo = 1;
        }
    }

    public int bestOf() {
        return firstTo * 2 - 1;
    }

    public DuelSettings withKeepInventory(boolean value) {
        return new DuelSettings(value, building, rekit, firstTo);
    }

    public DuelSettings withBuilding(boolean value) {
        return new DuelSettings(keepInventory, value, rekit, firstTo);
    }

    public DuelSettings withRekit(boolean value) {
        return new DuelSettings(keepInventory, building, value, firstTo);
    }

    public DuelSettings withFirstTo(int value) {
        return new DuelSettings(keepInventory, building, rekit, Math.max(1, value));
    }
}
