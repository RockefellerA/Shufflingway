package shufflingway.net;

/**
 * What a {@link ActionType#CHOICE} answer means.
 *
 * <p>A CHOICE is one player's answer to a question the <em>other</em> client is parked on while an
 * effect resolves. Both clients run the same ability over the same board, so only the answer
 * crosses the wire — never the reasoning behind it, and never the state it produces. The kind is
 * how a waiting client tells whether the answer that just landed is the one it is holding for.
 *
 * <p>Every answer is a list of small integers; what those integers index is fixed per kind and
 * documented below. Two frames of reference are in play and the difference is load bearing. Hand
 * and slot indices are <em>shared</em> — both clients hold each zone in the same order, so index
 * <i>n</i> names the same card on both — while a field code names a <em>side</em>, and the
 * sender's own side is the receiver's opponent. Field codes are therefore always written from the
 * sender's point of view and flipped on arrival.
 *
 * <p><b>One sequence of questions.</b> A kind is identity enough only because both clients ask the
 * same questions in the same order. Answers of one kind are queued as they land and consumed
 * oldest first, so an effect may ask the same kind several times over — an activation's payment
 * asks {@link #OWN_FIELD_CARD} once per cost that dulls or removes something — provided each
 * client asks them in the same order. What the queue cannot tell apart is two questions of one
 * kind asked in a different order on the two clients, and an answer sent for a question the other
 * client never asks at all, which sits at the head of the queue for the next one.
 */
public enum ChoiceKind {

	/** The cards the sender chose to show from their own hand; indices into that hand. */
	REVEAL_HAND,

	/**
	 * The card or cards the sender picked out of their opponent's hand, which they had been shown —
	 * one out of a reveal, or several out of a whole revealed hand. Each indexes that opponent's
	 * hand — the receiver's own — because that is the hand the cards leave, not the subset they
	 * were chosen out of.
	 */
	SELECT_REVEALED,

	/**
	 * Cards the sender picked out of their own hand: the cards an action ability's "remove N cards
	 * in your hand from the game" cost takes, a discard an effect tells them to make, the card an
	 * effect lets them play or cast. Indices into that hand, which both clients hold in the same
	 * order, so nothing flips.
	 *
	 * <p>Not {@link #REVEAL_HAND}, whose cards stay in hand: the two are legal under different
	 * rules, and a payment can reveal and remove in the same activation.
	 */
	HAND_CARDS,

	/**
	 * A card the sender picked from their own field: "each player selects 1 Forward", and the
	 * effects that make a player break something of their own. Carried as {@code ForwardTarget}
	 * choice codes, which name a side and so are flipped into the receiver's frame on arrival.
	 */
	OWN_FIELD_CARD,

	/**
	 * What the sender did with the cards they looked at on top of their own deck — a
	 * {@code DeckLookDecision}, flattened. The indices address the peeked cards, which both
	 * clients take off the same seeded deck in the same order, so they need no flip.
	 */
	DECK_LOOK,

	/**
	 * Whether the sender played the single card they just revealed off the top of their own deck:
	 * {@code [1]} for played, {@code [0]} for returned to the top.
	 *
	 * <p>Its own kind rather than a one-card {@link #DECK_LOOK} because it is a yes/no and not an
	 * arrangement: what makes an answer legal here is whether the card may be played at all, which
	 * no permutation check would catch.
	 *
	 * <p>The effect that asks it asks <em>both</em> seats in turn. That stays inside the
	 * one-question-at-a-time rule because each client sends exactly one of the two — its own
	 * player's — and waits for the other.
	 */
	REVEAL_MAY_PLAY,

	/**
	 * Whether the sender took up an optional effect their card offered them — "you may remove it
	 * from the game", "you may search your deck". {@code [1]} for yes, {@code [0]} for no.
	 *
	 * <p>Timing is part of the answer, not just the outcome. Searching a deck is a public event
	 * that other abilities react to, so a player who declines must be seen not to have searched —
	 * which is why the question is put, and crosses, <em>before</em> the effect happens rather
	 * than being reconstructed from what did.
	 */
	MAY,

	/**
	 * Which card in the sender's own LB deck they picked — a position in that deck. 23-118H Ardyn's
	 * "turn 1 face down card in your LB deck face up" is the one effect that asks.
	 *
	 * <p>No flip, for the reason hand indices need none: both clients load the same LB deck in the
	 * same order at setup ({@code initializeP2LbDeck} preserves it, and it is never shuffled), so
	 * position <em>n</em> is the same card on both. The deck is the sender's own either way — one
	 * client holds it as P1's and the other as P2's, and the index means the same thing in both.
	 *
	 * <p>What the answer changes is which card is face up, which is public: the LB viewer renders
	 * spent cards face up to either player. So the choice has to cross even though the zone it
	 * indexes is otherwise hidden.
	 */
	LB_DECK_CARD,

	/**
	 * Whether the sender triggered an EX Burst: the one on the card their damage just revealed, or
	 * on a card that just reached their hand. {@code [1]} for triggered, {@code [0]} for declined.
	 *
	 * <p>Separate from {@link #MAY} only to keep them apart on the wire. One reveal can offer an
	 * optional effect and then turn up an EX Burst, and two clients that disagreed about whether
	 * the reveal offered anything would otherwise read one answer as the other.
	 */
	EX_BURST,

	/**
	 * What the sender named when an ability told them to name an Element, a Job or a Category —
	 * {@code NamedThing} pairs, flattened. The indices address the game's shared vocabularies
	 * rather than anything on the board, so like hand indices they need no flip.
	 */
	NAMED,

	/**
	 * Which of a handful of options written into the card text the sender picked, as a position in
	 * that list. The list is built from the ability's own words, so both clients have it in hand
	 * before the question is asked and neither has to be sent it.
	 *
	 * <p>Also a list read off a board both clients hold: the amounts a variable "remove X
	 * counters" cost can usefully be paid with (Lenna 12-109L), built from the payer's Break Zone.
	 */
	OPTION,

	/**
	 * The result of a roll the <em>game</em> made rather than a player — "your opponent discards 1
	 * card at random". Positions in the pool being drawn from, one per card taken.
	 *
	 * <p>Not a decision, but it travels for the same reason one does. Two clients each calling
	 * {@code Math.random()} over the same hand discard different cards and neither finds out until
	 * a checksum fails several turns later. The alternative — a seeded stream both clients advance
	 * in lockstep — needs them to draw from it the same number of times forever, and never
	 * recovers once they do not; sending the outcome is self-correcting.
	 *
	 * <p>The <b>controller's client rolls</b>, which is the seat convention every other kind
	 * already follows. Which client rolls does not matter as long as both agree.
	 *
	 * <p>Each roll is taken against a pool one smaller than the last, because the card the previous
	 * one picked is gone by then. So the indices are <em>not</em> independent positions in the
	 * original hand, and validating them means walking them in order.
	 */
	RANDOM,

	/**
	 * How the sender split their opponent's Forwards into groups — Kefka 15-071H. One entry per
	 * Forward on that row, in slot order, holding the group it was put in; a row of four split
	 * two-one-one reads {@code [0, 1, 2, 0]}.
	 *
	 * <p>Positions rather than slot indices, and so no flip: the list is built from a row both
	 * clients hold in the same order, and it is the sender's opponent's row on one client and
	 * the sender's own on the other — the same card either way. What crosses is which group each
	 * card went into, and a group number means the same thing on both sides.
	 */
	DIVIDE_GROUPS,

	/**
	 * Which group the sender kept out of the ones they were shown: a single group number, as
	 * numbered by the {@link #DIVIDE_GROUPS} answer that made them.
	 *
	 * <p>Its own kind rather than a second DIVIDE_GROUPS because the two are asked back to back
	 * within one effect — but of opposite seats, so each client sends exactly one of them and
	 * waits for the other, which is what keeps one question in flight at a time.
	 */
	SELECT_GROUP,

	/**
	 * The targets the sender picked for an effect they control — "choose 1 Forward. Break it."
	 * Carried as {@code ForwardTarget} choice codes, which name a side and so are flipped into the
	 * receiver's frame on arrival.
	 *
	 * <p>Distinct from {@link #OWN_FIELD_CARD}, which is a pick the sender was made to take out of
	 * their <em>own</em> cards. This one ranges over the whole board, because most targeting does:
	 * the same sentence can point at either player's Forwards, and which side it landed on is the
	 * substance of the answer rather than a detail of it.
	 *
	 * <p>The choice is made as the effect goes on the Stack, not as it resolves, because that is
	 * when the rules fix a target — the opponent responds to an ability knowing what it is pointed
	 * at. So this crosses at push time, and both clients hold the same target on the Stack for the
	 * whole of the response window.
	 *
	 * <p>Not sent for a Summon cast from hand. That cast chooses its targets on the way to the
	 * Stack and they already travel inside its PLAY_CARD, so broadcasting them here as well would
	 * leave an answer buffered that nobody is waiting for.
	 */
	CHOSEN_TARGETS,

	/**
	 * The order the sender put their simultaneous auto abilities on the Stack in, from the one to
	 * resolve first. Each integer is a position in the batch as both clients sort it — on the
	 * source's name, the ability's text and the cards that fired it, never on the order a client
	 * happened to collect it in — so the answer is a permutation and nothing flips.
	 *
	 * <p>Crosses before any of those abilities chooses a target, because they go on the Stack in
	 * this order and choose as they go on: the {@link #CHOSEN_TARGETS} answers that follow are taken
	 * oldest first, and only an agreed order makes the oldest the right one.
	 */
	STACK_ORDER,

	/**
	 * Targets chosen out of a Break Zone as an effect resolves — "Choose 1 Forward or Backup in
	 * your Break Zone. Add it to your hand." (10-068C Cu Sith), either player's Break Zone, or a
	 * pool that mixes the opponent's field with the chooser's own Break Zone.
	 *
	 * <p>Packed like {@link #CHOSEN_TARGETS}, as {@code ForwardTarget.choiceCode()}s whose side bit
	 * flips on arrival. Its own kind because it crosses at resolution rather than when the effect
	 * goes on the Stack: a pending answer of the other kind must never be taken for this one.
	 */
	BREAK_ZONE_TARGETS,

	/**
	 * The cards a player takes from their own deck with a search — "search for 1 Card Name
	 * Alisaie or Card Name Alphinaud and add it to your hand." (5-120C Louisoix), and a Summon
	 * searched for and cast for free. Each integer is a position in the list of matching cards,
	 * which both clients build the same way from the same deck, so nothing flips.
	 */
	DECK_SEARCH,

	/**
	 * How the sender paid CP an effect asked of them as it resolved — "you may pay 《2》. When you do
	 * so, …", "your opponent may pay 《1》 to prevent it". Three shapes: empty for a declined or
	 * cancelled payment, {@code [-1]} for the Crystal alternative some of these costs offer, and
	 * otherwise {@code [n, b1…bn, h…]} — the count of Backups dulled, their slots, then the hand
	 * indices discarded for CP. Slots and hand indices are shared between clients, so nothing flips.
	 *
	 * <p>Its own kind rather than a {@link #HAND_CARDS} and an {@link #OWN_FIELD_CARD} sent back to
	 * back: the payment is legal or not as a whole — enough CP, of the Elements the cost names — and
	 * no check on either half alone could say which.
	 */
	CP_PAYMENT,

	/**
	 * How the sender paid for a card they cast from hand while an effect resolved — "cast 1 Summon
	 * from your hand, its cost reduced by N". A {@code CastPayment}, flattened: the hand indices
	 * discarded, the Backup slots dulled, and the Elements the payer chose for Backups dulled or
	 * broken, each Element a position in the fixed Element list. Empty for a cast they backed out
	 * of. All of it addresses the sender's own hand and Backup row, so nothing flips.
	 *
	 * <p>Not a PLAY_CARD, which is what an ordinary cast from hand sends: this cast happens inside a
	 * resolution both clients are running, so the far client is parked on a question, and only an
	 * answer releases it.
	 */
	CAST_PAYMENT,

	/**
	 * How the sender's blocker spreads its damage across the receiver's attacking party: attacker
	 * slot code and amount, alternating, in the order the damage lands. A slot code names no side,
	 * so nothing flips. Sent before the damage lands, and only when there is damage to spread — a
	 * party that struck first and broke the blocker takes none back.
	 */
	PARTY_DAMAGE,

	/**
	 * The sender has passed on the entry at the top of the Stack — the one its controller, the
	 * receiver, is waiting to resolve. Carries nothing.
	 *
	 * <p>Both clients hold the same Stack, so the handshake is mirrored: the controller's client
	 * waits for this, and the other client sends it when its player clicks OK in the Stack window.
	 * A response cast instead arrives as the play it is, and pushes above the entry on both
	 * clients; the pass for the entry comes only once priority returns to it.
	 *
	 * <p>Its own kind rather than a {@link #PRIORITY_PASS}, because the two are waited on in nested
	 * windows — a Summon cast inside a combat priority window is resolved, pass and all, before the
	 * combat window closes — and a stack pass taken by the combat wait would release it early.
	 */
	STACK_PASS,

	/**
	 * The sender has nothing more to add to the Stack above their own entry on top of it. Carries nothing.
	 *
	 * <p>Whoever acts holds priority first, so the receiver does not answer an entry until this has come for it. What the
	 * sender does add arrives before it, as the play it is, goes on top, and has one of its own.
	 *
	 * <p>It is sent <em>every</em> time an entry of the sender's comes to the top, again as the Stack comes back round to
	 * one it was sent for before, and also when the sender's client passed for a player with nothing to add: the
	 * receiver cannot work that out ({@link #PRIORITY_PASS}). Only a cancelled entry has none, as it resolves on both
	 * clients with nobody asked.
	 */
	STACK_YIELD,

	/**
	 * The sender has finished with a priority window. Carries nothing when they passed it. On the
	 * receiver's turn it carries a single {@code 1} when they acted in it instead: what they played has
	 * resolved and the receiver, the turn player, has priority again.
	 *
	 * <p>It is sent <em>whenever</em> the window closes, including when this client passed
	 * automatically because its player had nothing to spend priority on. That auto-pass is a local
	 * determination and the two clients do not make it the same way — {@code p1HasAnyPlay} asks
	 * what the local player could actually play, its P2 counterpart only whether a Summon is held — so a
	 * receiver deriving it instead of being told would wait for a pass that never came.
	 */
	PRIORITY_PASS
}
