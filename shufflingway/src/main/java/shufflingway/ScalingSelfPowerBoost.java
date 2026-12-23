package shufflingway;

/**
 * A passive self-targeting power boost whose magnitude scales with a counted game state.
 *
 * <p>Active while the owning card is on the field; the bonus is recomputed on each query as
 * {@link #perUnit} multiplied by {@code floor(count / groupSize)}, where {@code count} is
 * derived from {@link #source} and {@code groupSize} is 1 for "for each" patterns and N for
 * "for every N" patterns.
 *
 * <p>{@link #sameJobAsSelf} is the one filter that cannot be resolved from card text alone: the
 * Job it compares against is whatever the source card has on the field right now, which a
 * "name 1 Job" effect can add to (Bartz 18-047H). The counting code resolves it.
 */
public record ScalingSelfPowerBoost(
        Source source,
        int    perUnit,
        String jobFilter,      // pipe-separated; null if unused
        String categoryFilter, // null if unused
        String cardNameFilter, // pipe-separated; null if unused
        String elementFilter,  // include-only element (e.g., "Earth"); null if unused
        String excludeElement, // exclude this element (e.g., "Fire"); null if unused
        boolean requireActive, // count only active (non-dull) characters
        int    groupSize,      // 1 for "for each", N for "for every N"
        boolean sameJobAsSelf, // count only cards sharing a Job with the source card
        boolean excludesSelf   // "other than [Self]": the source card itself does not count
) {
    /** Convenience constructor for sources that do not filter at all (groupSize = 1). */
    public ScalingSelfPowerBoost(Source source, int perUnit) {
        this(source, perUnit, null, null, null, null, null, false, 1, false, false);
    }

    /** Convenience constructor with all filter fields but groupSize = 1. */
    public ScalingSelfPowerBoost(Source source, int perUnit,
            String jobFilter, String categoryFilter, String cardNameFilter,
            String elementFilter, String excludeElement, boolean requireActive) {
        this(source, perUnit, jobFilter, categoryFilter, cardNameFilter,
                elementFilter, excludeElement, requireActive, 1, false, false);
    }

    /** Compatibility constructor preserving the prior 9-arg canonical form; defaults {@code sameJobAsSelf} to false. */
    public ScalingSelfPowerBoost(Source source, int perUnit,
            String jobFilter, String categoryFilter, String cardNameFilter,
            String elementFilter, String excludeElement, boolean requireActive, int groupSize) {
        this(source, perUnit, jobFilter, categoryFilter, cardNameFilter,
                elementFilter, excludeElement, requireActive, groupSize, false, false);
    }

    public enum Source {
        /** Number of Forwards the opponent currently controls. */
        OPPONENT_FORWARDS,
        /** Number of Backups the opponent currently controls. */
        OPPONENT_BACKUPS,
        /**
         * Number of <em>dull</em> Characters the opponent currently controls — Forwards, Backups
         * and Monsters alike (Squall 2-038H).
         *
         * <p>Kept apart from {@link #requireActive}, which is the same question asked the other way
         * round and only of the controller's own side. The two never meet on one printing, and
         * folding them into one tri-state field would have made every existing caller pass a value
         * for a state its text does not mention.
         */
        OPPONENT_DULL_CHARACTERS,
        /**
         * Number of Characters the controller controls. {@link #excludesSelf} says whether the
         * source card is one of them: "For each Job Manikin you control" (13-003C Imaginary Soldier)
         * counts itself, and "other than [Self]" leaves out that card alone, not its namesakes
         * (6-105C Dragoon). Honors {@link #requireActive}, {@link #elementFilter}, {@link #excludeElement}, and the
         * job/category/cardName filters (as an OR disjunction across the non-null filters).
         */
        CHARACTERS_YOU_CONTROL,
        /**
         * Number of Forwards the controller controls, a card acting as one included, that satisfy
         * the disjunction of {@link #jobFilter}, {@link #categoryFilter}, and {@link #cardNameFilter},
         * the inclusive {@link #elementFilter}, the {@link #excludeElement} exclusion, and
         * {@link #requireActive}, less the source card when {@link #excludesSelf}.
         */
        FORWARDS_YOU_CONTROL,
        /** Number of Backups the controller controls, honoring all filter fields. */
        BACKUPS_YOU_CONTROL,
        /** Number of Monsters the controller controls, honoring all filter fields. */
        MONSTERS_YOU_CONTROL,
        /** Number of damage points the controller has received (size of their damage zone). */
        DAMAGE_RECEIVED,
        /**
         * Number of cards whose name matches {@link #cardNameFilter} in the controller's Break Zone.
         * The {@link #cardNameFilter} field holds the card name to count.
         */
        CARD_NAME_IN_BREAK_ZONE,
        /**
         * Number of Summons in the controller's Break Zone.
         * Typically paired with {@link #groupSize} &gt; 1 for "for every N Summons" patterns.
         */
        SUMMONS_IN_BREAK_ZONE,
        /** Number of cards currently in the controller's hand. */
        CARDS_IN_HAND,
        /**
         * Number of counters placed on the source card itself, named by {@link #cardNameFilter}
         * (e.g. "EXP" for "For each EXP Counter placed on Palom, Palom gains +1000 power.").
         */
        COUNTERS_ON_SELF,
        /**
         * Number of cards the source card has removed from the game with its own ability and not yet
         * retrieved — "Cloud of Darkness gains +1000 power for each card removed by Cloud of
         * Darkness' ability." (10-140S, B-012).
         */
        CARDS_REMOVED_BY_OWN_ABILITY
    }
}
