package shufflingway;

import java.util.List;
import java.util.Locale;

/**
 * One selection an effect makes as it goes on the Stack ({@link ChoiceRehearsal}): the
 * {@link GameContext} primitive that asked for it, and what was chosen. Replayed to the same
 * primitive as the effect resolves ({@link GameContext#preloadStackChoices}).
 *
 * @param amounts the damage each target is dealt, for the one primitive that settles it with the
 *                choice ({@link GameContext#selectOppForwardsForTieredDamage}); {@code null} otherwise
 * @param spec    what the selection asked of its targets, when it is one a spec states; {@code null} otherwise
 * @param picks   what was chosen that is no target slot — an entry on the Stack, a card in a Damage
 *                Zone or removed from the game; empty for every selection of field and Break Zone cards
 */
public record StackChoice(String primitive, List<ForwardTarget> targets, List<Integer> amounts, TargetSpec spec,
        List<StackPick> picks) {

    public StackChoice {
        targets = List.copyOf(targets);
        amounts = amounts == null ? null : List.copyOf(amounts);
        picks   = List.copyOf(picks);
    }

    StackChoice(String primitive, List<ForwardTarget> targets, List<Integer> amounts, TargetSpec spec) {
        this(primitive, targets, amounts, spec, List.of());
    }

    private static final String OPTION_START = "menu option";

    /**
     * Marks where the selections of one declared menu option begin, when more than one option
     * chooses ({@link GameContext#beginMenuOption}): it holds none itself.
     */
    static StackChoice optionStart() {
        return new StackChoice(OPTION_START, List.of(), null, null);
    }

    boolean isOptionStart() {
        return primitive.equals(OPTION_START);
    }

    /** This selection with other targets, everything it asked of them unchanged. */
    StackChoice with(List<ForwardTarget> newTargets, List<Integer> newAmounts) {
        return new StackChoice(primitive, newTargets, newAmounts, spec, picks);
    }

    /** This selection with other {@code picks}. */
    StackChoice withPicks(List<StackPick> newPicks) {
        return new StackChoice(primitive, targets, amounts, spec, newPicks);
    }

    /** "dull" or "active" when a selection by {@code spec} asks its targets to be so, else {@code null}. */
    static String stateAsked(TargetSpec spec) {
        if (spec == null || spec.zone() != null || spec.condition() == null) return null;
        String condition = spec.condition().toLowerCase(Locale.ROOT);
        return condition.equals("dull") || condition.equals("active") ? condition : null;
    }

    /** The selection of {@code all} that made choice {@code index}, counted across them end to end; {@code null} past the last. */
    static StackChoice holding(List<StackChoice> all, int index) {
        int from = 0;
        for (StackChoice c : all) {
            if (index < from + c.targets().size()) return c;
            from += c.targets().size();
        }
        return null;
    }
}
