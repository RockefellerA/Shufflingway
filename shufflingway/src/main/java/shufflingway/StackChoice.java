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
 */
record StackChoice(String primitive, List<ForwardTarget> targets, List<Integer> amounts, TargetSpec spec) {

    StackChoice {
        targets = List.copyOf(targets);
        amounts = amounts == null ? null : List.copyOf(amounts);
    }

    /** This selection with other targets, everything it asked of them unchanged. */
    StackChoice with(List<ForwardTarget> newTargets, List<Integer> newAmounts) {
        return new StackChoice(primitive, newTargets, newAmounts, spec);
    }

    /** "dull" or "active" when the selection asked its targets to be so, else {@code null}. */
    String state() {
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
