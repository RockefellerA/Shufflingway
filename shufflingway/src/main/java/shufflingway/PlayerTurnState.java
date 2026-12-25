package shufflingway;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Per-player, turn-scoped rules state.
 *
 * <p>Every field here was previously a mirrored {@code p1Xxx}/{@code p2Xxx} pair on
 * {@link MainWindow}.  Holding one instance per player removes the duplication and, more
 * importantly, removes the class of bug where a value is updated or cleared for one side
 * and not the other — the reset paths now operate on a whole state object rather than on
 * several dozen individually-named fields.
 *
 * <p>Field lifetimes are unchanged by the move: some values are cleared at a turn boundary,
 * others ("next damage" shields) are consumed on use.  Nothing here resets itself; the turn
 * boundary resets remain in {@code MainWindow.onNextPhase}.  A new game replaces both objects
 * outright ({@code MainWindow.resetForNewGame}), so every field's initialiser is its start-of-game
 * value — give a new field the value a fresh game should see.
 *
 * <p>Access it through {@link MainWindow#turn(boolean)} rather than reaching for
 * {@code p1Turn}/{@code p2Turn} directly, so side-relative code reads as
 * {@code turn(isP1).cardsCastThisTurn} instead of a ternary over two fields.
 */
class PlayerTurnState {

	/** This player's Forwards cannot have their power increased this turn. */
	boolean fwdBoostSuppressedThisTurn = false;

	/**
	 * This player's Forwards cannot be chosen by EX Bursts this turn — 21-061H Ursula. One side's
	 * form of {@code MainWindow.forwardsCannotBeChosenByExBurstThisTurn}: it covers Forwards that
	 * arrive later in the turn, and every EX Burst, whoever's it is.
	 */
	boolean forwardsCannotBeChosenByExBurstThisTurn = false;

	/**
	 * Turn-scoped filter variants of {@code MainWindow.nullifyAbilityDmgSet}: a Forward on this
	 * side matching any filter takes 0 damage from Summons/abilities — this also covers Forwards
	 * that enter the field later in the turn.
	 */
	final List<Predicate<CardData>> nullifyAbilityDmgFilters = new ArrayList<>();

	/**
	 * This player's Forwards take 0 damage from Summons this turn, Forwards that enter the field later
	 * in it included; damage from any other ability is untouched. 6-125R Leviathan's third option says
	 * "by a Summon" and stops there, where its B-047 reprint says "by a Summon or an ability" and is a
	 * {@link #nullifyAbilityDmgFilters} entry.
	 */
	boolean forwardsTakeNoSummonDamage = false;

	/** Multiplier applied when any of this player's Forwards receives damage. */
	int forwardIncomingDmgMult = 1;

	/** Player-wide ability outgoing damage multiplier. */
	int abilityOutgoingDmgMult = 1;

	boolean receivedDamageThisTurn = false;

	/** Player shield: the next damage dealt to this player becomes 0. */
	boolean nextDamageZero = false;

	/**
	 * Companion to {@link #nextDamageZero} (Auron): when the player shield consumes, deal
	 * {@link #nextDamageZeroRedirectDmg} to the named Forward on the shield owner's field instead
	 * ("the next damage dealt to you becomes 0 and deal Auron 8000 damage instead").
	 */
	String nextDamageZeroRedirectName = null;
	int nextDamageZeroRedirectDmg = 0;

	boolean forwardPutToBZThisTurn = false;

	/**
	 * Cost ceiling of the next Summon this player casts from hand that 19-127L Relm's second
	 * option is watching for, or {@code 0} when nothing is armed.
	 *
	 * <p>"Your next Summon of cost 4 or less cast from your hand" — a one-shot the first matching
	 * cast consumes, so a second Summon that turn is unaffected. Cleared at both turn boundaries,
	 * because the card says "during this turn" and means the turn it was played on.
	 */
	int summonRecastArmedMaxCost = 0;

	/**
	 * The cards put into this player's Break Zone <em>from the field</em> during the current turn —
	 * what "1 Forward put in your Break Zone from the field during this turn" chooses among (Rydia
	 * 17-083C, Maenad 25-032C, Muraga Fennes 14-073R, Regis 12-122L).
	 *
	 * <p>By identity, not by name: a Break Zone routinely holds several copies of a card, and only
	 * the copy that actually left the field this turn qualifies.
	 *
	 * <p>Cleared at both turn boundaries, as everything {@link #forgetThisTurn} drops is: an EX Burst
	 * reading it (Muraga Fennes) resolves on the opponent's turn, and would otherwise be offered a
	 * Forward that broke a turn earlier.
	 */
	final Set<CardData> putToBzFromFieldThisTurn = Collections.newSetFromMap(new IdentityHashMap<>());

	/**
	 * Each card in {@link #putToBzFromFieldThisTurn} as it was when it arrived, for the readers that
	 * choose among the Break Zone's cards rather than count what happened:
	 * {@code MainWindow.inBreakZoneSincePutFromFieldThisTurn}. Cleared with it.
	 */
	final Map<CardData, CardRef> putToBzFromFieldArrivals = new IdentityHashMap<>();

	/**
	 * Whether a Character matching {@code test} has been put from the field into this player's Break
	 * Zone this turn: broken or merely put there, Forward, Backup or Monster alike. "If a Lightning
	 * Character or Category XV Character you controlled has been put from the field into the Break
	 * Zone this turn" (Nyx 23-127R), and the Job spelling of the same question (Ravus 14-094R,
	 * Barret 15-133S).
	 *
	 * <p>Read off {@link #putToBzFromFieldThisTurn}, which is kept by Break Zone owner. That is the
	 * controller the card text means except for a card under a change of control.
	 */
	boolean characterPutFromFieldToBzThisTurn(Predicate<CardData> test) {
		for (CardData c : putToBzFromFieldThisTurn) if (test.test(c)) return true;
		return false;
	}

	/**
	 * Pending "the cost required to cast your next [filter] can be paid with CP of any Element"
	 * permissions (30-037H Aerith), one per resolution, in the order granted. Read by
	 * {@code MainWindow.isAnyElementCast}; the next matching cast spends one
	 * ({@link #spendNextCastAnyElement}), and an unspent one is removed at the end of the turn by the
	 * effect that granted it.
	 */
	final List<CostReductionModifier> nextCastAnyElement = new ArrayList<>();

	/** Whether a pending any-Element permission covers casting {@code card}. */
	boolean nextCastMayPayAnyElement(CardData card) {
		for (CostReductionModifier m : nextCastAnyElement) if (m.matches(card)) return true;
		return false;
	}

	/** Spends the first pending any-Element permission {@code card} matches, as it is cast. */
	void spendNextCastAnyElement(CardData card) {
		for (int i = 0; i < nextCastAnyElement.size(); i++)
			if (nextCastAnyElement.get(i).matches(card)) { nextCastAnyElement.remove(i); return; }
	}

	/**
	 * Cards whose "you can cast [what] removed by [self]'s abilities" permission this player has
	 * already used this turn. Only a printing that caps itself at once per turn reads it (Setzer
	 * 21-031H does, Rinoa 21-038R does not), and it is keyed by the remover so that spending one
	 * card's cast leaves another's open — see {@code MainWindow.syncRfgRemovedPlayables}.
	 */
	final Set<CardData> castRemovedUsedThisTurn = Collections.newSetFromMap(new StayMap<>());

	/** Set by the opponent: this player's Forwards cannot block targets with power below their own. */
	boolean forwardCannotBlockInferiorPower = false;

	int cardsCastThisTurn = 0;
	boolean summonCastThisTurn = false;
	/**
	 * Summons this player has put on the Stack during the current turn.
	 *
	 * <p>The counted twin of {@link #summonCastThisTurn}, kept separately because the two are set at
	 * different moments: the flag is raised by each casting path before the Summon reaches the Stack,
	 * while this is incremented by {@code MainWindow.pushSummonOnStack} — the single point every cast
	 * funnels through, and the only place from which "is this the first one this turn?" can still be
	 * answered. The Fiend 20-114L asks exactly that.
	 */
	int summonsCastThisTurn = 0;
	final Set<String> castJobsThisTurn = new HashSet<>();
	final Set<String> castNamesThisTurn = new HashSet<>();
	final Map<String, Integer> castCountByNameThisTurn = new HashMap<>();

	boolean turnOpponentFwdBroken = false;

	int cardsDrawnThisTurn = 0;
	/**
	 * 《C》 this player has paid this turn, counted where every Crystal payment is made
	 * ({@code MainWindow.playerSpendCrystals}) — 20-129H Spiritus's "if you have paid 2 or more 《C》
	 * this turn".
	 */
	int crystalsPaidThisTurn = 0;
	boolean discardedByEffectThisTurn = false;
	boolean causedOpponentDiscardThisTurn = false;

	boolean formedPartyThisTurn = false;

	/**
	 * The Forwards in the party that most recently formed and attacked this turn.  Set when a party
	 * attack fires; read by party-attack auto-ability followups that act on "all Forwards in that
	 * party" (e.g. Gippal's +5000 power boost).
	 */
	List<CardData> currentPartyAttackers = new ArrayList<>();

	boolean partyAnyElementThisTurn = false;

	int forwardsLeftFieldThisTurn = 0;
	final Set<String> elementForwardsEnteredThisTurn = new HashSet<>();
	/**
	 * Every card that entered this player's field this turn, of any type — kept as cards rather
	 * than names so "a Card Name X has entered your field this turn" (21-057R Fran) matches aliases.
	 */
	final List<CardData> charactersEnteredThisTurn = new ArrayList<>();
	final Set<String> cardsTookDamageThisTurn = new HashSet<>();
	boolean forwardEnteredViaWarpThisTurn = false;
	boolean turnOpponentCharReturnedToHand = false;

	boolean nonLethalProtection = false;
	boolean dmgReductionDisabled = false;
	int globalDmgReduction = 0;

	/** Max attack declarations this player may make this turn; {@code Integer.MAX_VALUE} = unlimited. */
	int attackDeclarationLimit = Integer.MAX_VALUE;

	/** Attack declarations made by this player in the current turn (cleared at end of each turn). */
	int attackDeclarationsThisTurn = 0;

	/** Set when an ability forbids this player from searching this turn. */
	boolean cannotSearchThisTurn = false;

	/**
	 * True while this player may not cast anything for the rest of the turn — Vayne 28-117H's
	 * "during this turn, your opponent cannot cast any cards".
	 *
	 * <p>Read by {@code MainWindow.p1CastLimitReached} / {@code p2CastLimitReached}, which every
	 * cast path already consults; the sibling of {@link #cannotSearchThisTurn} in both shape and
	 * lifetime.
	 */
	boolean cannotCastThisTurn = false;

	/**
	 * True while this player may not cast Summons for the rest of the turn -- Sol (FFBE) 18-106H's
	 * "during this turn, your opponent cannot cast Summons".
	 *
	 * <p>The narrow twin of {@link #cannotCastThisTurn}, and separate from it because the two do
	 * not nest cleanly at the reading end: the total ban is answered by the cast-limit gate, which
	 * knows no card, while a type ban has to be asked about one. Read by
	 * {@code MainWindow.summonCastBlocked}, alongside the field-ability prohibition that bans
	 * Summons for both players.
	 */
	boolean cannotCastSummonsThisTurn = false;

	/**
	 * Alhanalem 18-018R: while set, any Character entering the field because of a Summon or ability
	 * belonging to <em>this player's opponent</em> is removed from the game instead of arriving.
	 *
	 * <p>Held by the player who used Alhanalem rather than by the one it bites, which is what the
	 * printed "your opponent's" makes it: a permission its controller holds over the other seat.
	 * See {@code MainWindow.fieldEntryBecomesRfg}.
	 */
	boolean oppFieldEntryBecomesRfg = false;

	/**
	 * Cards of this player's whose "for the first time in that turn" damage replacement has already
	 * been spent this turn — Edge 15-045H's "During each turn, if Edge is dealt damage by your
	 * opponent's Summons or abilities for the first time in that turn, the damage becomes 0
	 * instead."
	 *
	 * <p>Identity-based, not {@code equals}: {@link CardData} is a record, so two copies of Edge
	 * would share an entry and the second copy's shield would be spent by the first one's use.
	 *
	 * <p>Cleared at <em>every</em> turn boundary rather than only at this player's own, because
	 * "during each turn" means exactly that — the shield comes back on the opponent's turn too.
	 */
	final Set<CardData> firstOppEffectDamageZeroedThisTurn = Collections.newSetFromMap(new StayMap<>());

	/**
	 * Cards on this side whose "cancel the first auto-ability from an opponent's Forward" has
	 * already fired this turn — Bahamut (XVI) 29-115L.
	 *
	 * <p>Identity-based and cleared at every turn boundary, for the same two reasons
	 * {@link #firstOppEffectDamageZeroedThisTurn} is: two copies of the card each get their own
	 * cancel, and "during each turn" means the opponent's turn as well as this player's.
	 */
	final Set<CardData> firstOppForwardAutoCancelledThisTurn = Collections.newSetFromMap(new StayMap<>());

	/**
	 * The options each of this player's cards has taken this turn from a menu offering only the
	 * "actions that you have not selected this turn" — 30-032L Roca. Keyed on the card by identity,
	 * so two copies keep separate lists; cleared at every turn boundary, since the opponent's turn
	 * is a new turn too.
	 */
	final Map<CardData, Set<String>> menuActionsSelectedThisTurn = new StayMap<>();

	/**
	 * Drops what {@code card}'s previous stays on the field spent this turn, as it is seated again:
	 * a card that left and came back is a new card (rule 7.4), with its once-per-turn allowances
	 * whole. The rest of this class counts the player's turn, not one card's, and is left alone.
	 */
	void forgetPreviousStay(CardData card) {
		castRemovedUsedThisTurn.remove(card);
		firstOppEffectDamageZeroedThisTurn.remove(card);
		firstOppForwardAutoCancelledThisTurn.remove(card);
		menuActionsSelectedThisTurn.remove(card);
	}

	/** The state {@link #forgetPreviousStay} drops, for a Forward to keep as it primes ({@link MainWindow#stackPrimed}). */
	List<Object> stayState() {
		return List.of(castRemovedUsedThisTurn, firstOppEffectDamageZeroedThisTurn,
				firstOppForwardAutoCancelledThisTurn, menuActionsSelectedThisTurn);
	}

	/**
	 * Drops what this player did, or had done to them, "this turn". Called for both players at both
	 * turn boundaries: "this turn" ends when the turn does, whoever's turn it was, so 16-040R Mustadio's
	 * "if your opponent has discarded a card … due to your Summons or abilities" does not carry a
	 * discard into the turn after it.
	 */
	void forgetThisTurn() {
		receivedDamageThisTurn = false;
		turnOpponentFwdBroken = false;
		cardsDrawnThisTurn = 0;
		crystalsPaidThisTurn = 0;
		discardedByEffectThisTurn = false;
		causedOpponentDiscardThisTurn = false;
		formedPartyThisTurn = false;
		forwardsLeftFieldThisTurn = 0;
		forwardPutToBZThisTurn = false;
		summonRecastArmedMaxCost = 0;
		putToBzFromFieldThisTurn.clear();
		putToBzFromFieldArrivals.clear();
		castRemovedUsedThisTurn.clear();
		elementForwardsEnteredThisTurn.clear();
		charactersEnteredThisTurn.clear();
		cardsTookDamageThisTurn.clear();
		forwardEnteredViaWarpThisTurn = false;
		turnOpponentCharReturnedToHand = false;
		// "During each turn" (15-045H Edge), "that you have not selected this turn" (30-032L Roca).
		firstOppEffectDamageZeroedThisTurn.clear();
		firstOppForwardAutoCancelledThisTurn.clear();
		menuActionsSelectedThisTurn.clear();
	}

	/**
	 * Clears this player's cast tracking at a turn boundary.
	 *
	 * <p>Every "this turn" cast condition — Ace's "You can only cast up to 2 cards per turn",
	 * "if you have cast a Summon this turn", cost modifiers scaling by cards/jobs/names cast — is
	 * scoped to a single turn, and each player gets a fresh allowance on <em>every</em> turn, not
	 * just their own.  So this is called at both ends of the player's turn: when it finishes, so
	 * casts made on it do not eat into what they may cast while holding priority during the
	 * opponent's turn, and again when their next turn begins, so casts made during the opponent's
	 * turn do not eat into that turn.
	 *
	 * <p>Casting off-turn used to mean Summons only; Back Attack Characters made it routine.
	 */
	void resetCastTracking() {
		cardsCastThisTurn = 0;
		summonCastThisTurn = false;
		summonsCastThisTurn = 0;
		castJobsThisTurn.clear();
		castNamesThisTurn.clear();
		castCountByNameThisTurn.clear();
	}
}
