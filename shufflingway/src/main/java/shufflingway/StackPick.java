package shufflingway;

import java.util.function.Predicate;

/**
 * Something an effect chose as it went on the Stack that no {@link ForwardTarget} can name: another
 * entry on the Stack, or a card in a zone that is neither the field nor a Break Zone (a Damage Zone,
 * or removed from the game). Exactly one of {@code entry} and {@code card} is set.
 *
 * @param legal what the choice asks of {@code entry}, asked again as the effect resolves (rule
 *              11.11.2); {@code null} for a card
 */
record StackPick(StackEntry entry, Predicate<StackEntry> legal, CardRef card) {

    static StackPick of(StackEntry entry, Predicate<StackEntry> legal) { return new StackPick(entry, legal, null); }

    static StackPick of(CardRef card) { return new StackPick(null, null, card); }

    /** Whether what was chosen is still there to be acted on. */
    boolean isLive(GameState state) {
        if (card != null) return state.isCurrent(card);
        for (StackEntry e : state.getStack()) if (e == entry) return legal.test(entry);
        return false;
    }

    /** This pick with {@code now} in the place of {@code was}, the entry a redirect replaced. */
    StackPick following(StackEntry was, StackEntry now) {
        return entry == was && entry != null ? new StackPick(now, legal, null) : this;
    }

    /** What was chosen, as the log names it. */
    String label() {
        if (card != null) return card.card().name();
        return entry.source().name() + "'s " + (entry.isSummon() ? "Summon" : entry.isAutoAbility() ? "auto-ability"
                : entry.isSpecialAbility() ? "special ability" : "action ability");
    }
}
