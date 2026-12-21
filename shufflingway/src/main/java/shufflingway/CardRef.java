package shufflingway;

/**
 * One incarnation of a card: {@code card} as it was when the reference was taken. A card that moves
 * to another zone is a new card there (rule 7.4). It is still the same {@link CardData} — the card's
 * identity for ownership, per-card state, the board and the wire — but no longer the object an
 * ability that chose it, or that came from it, refers to. {@link GameState#isCurrent} tells the two
 * apart: a reference taken before the move no longer resolves.
 *
 * <p>Taken by {@link GameState#refTo}. {@code incarnation} is the card's
 * {@link GameState#incarnationOf} at that moment.
 */
record CardRef(CardData card, int incarnation) {}
