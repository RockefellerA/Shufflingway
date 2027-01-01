package shufflingway;

import java.awt.SecondaryLoop;
import java.awt.Toolkit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.json.JSONArray;
import org.json.JSONObject;

import shufflingway.net.ActionType;
import shufflingway.net.ChoiceKind;
import shufflingway.net.GameAction;
import shufflingway.net.GameConnection;
import shufflingway.net.MatchSetup;

/**
 * The opponent seat when P2 is a human on another client.
 *
 * <p>Where {@link ComputerPlayer} computes P2's turn, this replays it: the remote client sends
 * what its player did, and this applies the same state changes to P2's side of the local board.
 * Both clients run the same engine over the same seeded decks, so the opponent's draws do not
 * have to be transmitted — drawing two cards here pulls the same two cards it did there.
 *
 * <p><b>Phase 4 scope.</b> Turn flow, card plays and combat are all replicated in both
 * directions: opening hands, phase advance, draws, end-of-turn cleanup, plays from hand, and
 * attack/block declarations with the damage that follows them.
 *
 * <p>On top of that sits the Phase 5 choice protocol: a CHOICE carries one player's answer to a
 * decision the <em>other</em> client is parked on mid-effect. Both clients resolve the same
 * ability, so each side simply waits for whichever half of the decision it does not own — see
 * {@link #awaitAnswer}. What a question asks, how each kind of player answers it and how an answer
 * is read back are described once by a {@link PlayerChoice} and routed by
 * {@link MainWindow#decide}; this class holds only the waiting and the wire format.
 *
 * <p><b>Combat priority rounds are replicated</b>: each client holds its own player's half of the
 * window and waits on {@link #awaitPriorityPass} for the other, which works because
 * {@code combatPriorityRound} is written from the local seat and so takes opposite branches on the
 * two clients. A response cast inside the window is an ordinary PLAY_CARD and crosses as one. At a
 * phase transition only the player whose turn it is has a window to walk into, so they offer it: a
 * PRIORITY_OFFER goes out ahead of the ADVANCE_PHASE, and the pass that answers it lets the phase move on.
 *
 * <p><b>Whoever puts an entry on the Stack is done with it first.</b> They may add more above it, so the other
 * player is asked only once a {@link ChoiceKind#STACK_YIELD} says they do not ({@link #yieldStack},
 * {@link #waitsForYield}); the pass that lets it resolve comes after that.
 *
 * <p><b>The opponent's actions are taken in turn.</b> The two clients reach one point in the game at
 * different times, so what arrives is kept in {@link #held} until this board has come to rest where
 * theirs was when they acted ({@link #isAtRest}). Answers are not: this client may be stopped until it has one.
 */
class RemoteOpponent implements OpponentController {

	private final MainWindow mw;
	private final GameConnection connection;
	private final MatchSetup setup;
	private boolean cancelled = false;

	RemoteOpponent(MainWindow mw, GameConnection connection, MatchSetup setup) {
		this.mw         = mw;
		this.connection = connection;
		this.setup      = setup;
	}

	MatchSetup setup() { return setup; }

	/**
	 * Stops this controller. A block that was still outstanding is answered as "no block" rather
	 * than dropped: the local combat is parked on that callback, and leaving it unanswered would
	 * strand the board mid-battle with the attacker dulled and the Attack Phase unable to end.
	 *
	 * <p>A choice being waited on is released for the same reason, and more urgently — that wait is
	 * a nested event loop holding the EDT with the board blocked, so leaving it up would freeze the
	 * client outright.
	 */
	@Override
	public void cancel() {
		cancelled = true;
		Consumer<ForwardTarget> block      = pendingBlock;
		Consumer<Integer>       partyBlock = pendingPartyBlock;
		pendingBlock      = null;
		pendingPartyBlock = null;
		earlyBlock        = null;
		held.clear();
		heldPoll.stop();
		mw.setAwaitingRemoteBlock(false);
		yieldNotice.stop();
		if (yieldDialog != null) mw.refreshOpponentWaitBlock();
		for (StackWait w : stackWaits) w.released = true;
		for (Parked p : parked) p.end();
		if (block      != null) block.accept(null);
		if (partyBlock != null) partyBlock.accept(null);
	}

	@Override
	public boolean isCpu() { return false; }

	// ── Outbound ─────────────────────────────────────────────────────────

	void send(GameAction action) {
		if (cancelled || !connection.isConnected()) return;
		connection.send(action);
	}

	// ── Inbound ──────────────────────────────────────────────────────────

	/**
	 * Applies one action from the remote player, or keeps it until this client is ready for it. Always
	 * called on the EDT.
	 *
	 * @return true if the action was consumed here
	 */
	boolean onActionReceived(GameAction action) {
		if (cancelled || mw.gameState.isP1GameOver()) return false;
		if (!takesItsTurn(action) || (held.isEmpty() && isReadyFor(action))) return apply(action);
		if (held.isEmpty()) heldSince = System.nanoTime();
		held.add(action);
		heldPoll.start();
		return true;
	}

	// ── Taking the opponent's actions in turn ────────────────────────────

	/**
	 * What the opponent has done that this client has not caught up with, in the order they did it.
	 *
	 * <p>The two clients reach one point in the game at different times: a card slides into its slot
	 * for as long as its art takes to load, a point of damage is turned over on a timer, a player reads
	 * a reveal before closing it. Everything on the wire names a card by where it stands, and what
	 * resolves first is part of the game, so an action is applied only once this board has come to
	 * rest where theirs was when they took it ({@link #isAtRest}).
	 */
	private final ArrayDeque<GameAction> held = new ArrayDeque<>();

	/**
	 * Looks again at {@link #held} while there is any. It only posts the look: applying an action can
	 * park in a nested event loop, and a Swing timer stays silent until its listener has returned.
	 */
	private final Timer heldPoll = new Timer(HELD_POLL_MS, e -> SwingUtilities.invokeLater(this::applyNextHeld));
	private static final int HELD_POLL_MS = 50;

	/**
	 * How long the first held action waits with nothing on this client left to account for it, before
	 * it is applied regardless. A board read as busy when it is not would otherwise stop the game for
	 * both players. Longer than any animation, and never run down by a player who is deciding.
	 */
	long heldLimitMs = 20_000;

	/** When the first held action was last known to have something to wait for ({@link System#nanoTime}). */
	private long heldSince;

	/**
	 * Whether {@code action} waits behind what the opponent did before it. A pass or a yield does: it says they
	 * are done, so what they did first comes first. An answer to a question never does, nor a BLOCK:
	 * this client may be stopped until it has it. Nor does the opening hand, settled before there is a
	 * board, or a goodbye.
	 */
	private static boolean takesItsTurn(GameAction action) {
		return switch (action.type()) {
			case PLAY_CARD, LB_PLAY, WARP_PLAY, PRIME, BORROWED_PLAY, ACTIVATE_ABILITY, DISCARD_HAND,
					ATTACK, ADVANCE_PHASE, PRIORITY_OFFER, DEBUG -> true;
			case CHOICE -> passKind(action) != null;
			default -> false;
		};
	}

	/** Which pass {@code action} is, a yield among them, or {@code null} for anything else. */
	private static ChoiceKind passKind(GameAction action) {
		if (action.type() != ActionType.CHOICE) return null;
		String kind = action.payload().optString("kind", "");
		return kind.equals(ChoiceKind.STACK_PASS.name())    ? ChoiceKind.STACK_PASS
			 : kind.equals(ChoiceKind.STACK_YIELD.name())   ? ChoiceKind.STACK_YIELD
			 : kind.equals(ChoiceKind.PRIORITY_PASS.name()) ? ChoiceKind.PRIORITY_PASS
			 : null;
	}

	/** Whether {@code action} moves the turn on, rather than being made inside a step of it. */
	private static boolean movesTheTurnOn(GameAction action) {
		return switch (action.type()) {
			case ATTACK, ADVANCE_PHASE, PRIORITY_OFFER -> true;
			default -> false;
		};
	}

	/**
	 * True from the opponent's ATTACK until its battle is over on this client and whatever it set
	 * off has resolved. The attacker can be done first: this side still has damage to reveal, and
	 * an ability like 25-105L Vegnagun's to resolve. Replaying their next attack over that battle
	 * let the end of the first clear the second's attacker, so no BLOCK was ever sent for it and
	 * both players were left waiting.
	 */
	private boolean battleInProgress;

	/** How many actions are being applied, one inside another's nested event loop. */
	private int applying;

	/** Everything begun on this client and not finished, whatever nested event loop it is in. */
	private int underWay() {
		return applying + mw.stepsUnderWay();
	}

	/** The wait holding the EDT, or {@code null} when none is. */
	private Parked innermostWait() {
		return parked.isEmpty() ? null : parked.get(parked.size() - 1);
	}

	/**
	 * Whether nothing is under way on this client: with a wait for their pass holding the EDT, nothing begun since it
	 * did. Never while they have a question to answer, as they act only once they have.
	 */
	private boolean isQuiet() {
		if (mw.isArriving()) return false;
		Parked wait = innermostWait();
		if (wait == null) return underWay() == 0;
		return !wait.ended && underWay() <= wait.underWay
				&& (wait.kind == ChoiceKind.STACK_PASS || wait.kind == ChoiceKind.PRIORITY_PASS);
	}

	/**
	 * Whether this client has come to rest at a point where the opponent may act: with an entry of theirs on top
	 * of the Stack that they may still add to, waiting for their pass, or with neither, the Stack empty.
	 * Inside a battle of theirs the last does not count, as they act there in priority windows alone.
	 */
	private boolean isAtRest() {
		if (!isQuiet()) return false;
		if (awaitsYield()) return true;
		Parked wait = innermostWait();
		if (wait == null) return !battleInProgress && mw.gameState.getStack().isEmpty();
		return wait.kind == ChoiceKind.STACK_PASS
				? stackWaits.get(stackWaits.size() - 1).entry == mw.gameState.peekStack()
				: mw.gameState.getStack().isEmpty();
	}

	/** Whether {@code action} comes next here: the board is at rest, and it is one they take at that point. */
	private boolean isReadyFor(GameAction action) {
		if (!isAtRest()) return false;
		ChoiceKind pass = passKind(action);
		// Above an entry of theirs they add to the Stack, or yield.
		if (awaitsYield()) return pass != null ? pass == ChoiceKind.STACK_YIELD : !movesTheTurnOn(action);
		// A yield is for an entry that is not on top here yet.
		if (pass == ChoiceKind.STACK_YIELD) return false;
		Parked wait = innermostWait();
		// With no wait, a pass is for a priority round this client is about to open, and is kept for it.
		if (wait == null) return true;
		return pass != null ? pass == wait.kind : !movesTheTurnOn(action);
	}

	/**
	 * The held action that comes next, or {@code null} while none does. That is the first — but at
	 * rest in a wait, or while they may add to the Stack, nothing on this client can go on until the
	 * opponent acts, so one that cannot come then lets the ones behind it through: it was sent ahead of its time.
	 */
	private GameAction nextHeld() {
		if (!isAtRest()) return null;
		for (GameAction action : held) {
			if (isReadyFor(action)) return action;
			if (innermostWait() == null && !awaitsYield()) return null;
		}
		return null;
	}

	/**
	 * Applies the held action that comes next, if one does. The next look is posted before this one is
	 * applied, since applying it can park in a nested event loop.
	 */
	private void applyNextHeld() {
		if (cancelled || mw.gameState.isP1GameOver() || held.isEmpty()) { heldPoll.stop(); return; }
		GameAction next = nextHeld();
		if (next == null) {
			if (!heldTooLong()) return;
			next = held.peek();
			mw.logEntry("[Sync] Went ahead with the opponent's " + next.type() + " without this board coming to rest.");
		}
		unhold(next);
		if (!held.isEmpty()) SwingUtilities.invokeLater(this::applyNextHeld);
		apply(next);
	}

	/** Takes {@code action} itself off {@link #held}. */
	private void unhold(GameAction action) {
		held.removeIf(a -> a == action);
		heldSince = System.nanoTime();
		if (held.isEmpty()) heldPoll.stop();
	}

	/**
	 * Whether the first held action has waited out {@link #heldLimitMs}. The time does not run while
	 * this player has something to decide, or the opponent a question to answer.
	 */
	private boolean heldTooLong() {
		Parked wait = innermostWait();
		boolean asked = wait != null && wait.kind != ChoiceKind.STACK_PASS && wait.kind != ChoiceKind.PRIORITY_PASS;
		if (asked || mw.p1IsDeciding()) heldSince = System.nanoTime();
		return System.nanoTime() - heldSince > heldLimitMs * 1_000_000;
	}

	/** Takes the pass a wait about to begin is for, when it is here and comes next; {@code null} when not. */
	private GameAction takeHeldPass(ChoiceKind kind) {
		GameAction first = held.peek();
		if (first == null || passKind(first) != kind || mw.isArriving()) return null;
		unhold(first);
		return first;
	}

	private void onBattleOver() {
		battleInProgress = false;
		if (!held.isEmpty()) SwingUtilities.invokeLater(this::applyNextHeld);
	}

	private boolean apply(GameAction action) {
		applying++;
		try {
			return applyByType(action);
		} finally {
			applying--;
		}
	}

	private boolean applyByType(GameAction action) {
		switch (action.type()) {
			case KEEP_HAND      -> applyKeepHand(action.payload());
			case MULLIGAN       -> applyMulligan(action.payload());
			case ADVANCE_PHASE  -> applyPhaseAdvance(action.payload());
			case PLAY_CARD      -> applyPlayCard(action.payload());
			case LB_PLAY        -> applyLbPlay(action.payload());
			case WARP_PLAY      -> applyWarpPlay(action.payload());
			case PRIME          -> applyPrime(action.payload());
			case BORROWED_PLAY  -> applyBorrowedPlay(action.payload());
			case ACTIVATE_ABILITY -> applyActivateAbility(action.payload());
			case DISCARD_HAND   -> applyDiscard(action.payload());
			case ATTACK         -> applyAttack(action.payload());
			case BLOCK          -> applyBlock(action.payload());
			case CHOICE         -> applyChoice(action.payload());
			case PRIORITY_OFFER -> mw.holdPriorityForPhaseOffer();
			// Taken in turn with the opponent's plays, so it lands where they made it.
			case DEBUG          -> applyDebug(action.payload());
			// A goodbye, sent while the socket is still open. Acting on it is what turns a drop
			// into an explanation — the close that follows carries no reason at all.
			case DISCONNECT     -> mw.onOpponentDisconnected(
					action.payload().optString("reason", "they left the game"));
			default             -> { return false; }
		}
		return true;
	}

	/**
	 * A change the opponent made from their Debug menu. Applied only when this match allows
	 * debugging: a change arriving in a game whose host left it off means their board has been
	 * edited and this one has not, which is a desync.
	 */
	private void applyDebug(JSONObject payload) {
		if (!setup.debugEnabled()) {
			mw.reportDesync("opponent used the Debug menu, but debugging is off for this game");
			return;
		}
		mw.debugUtility.applyRemote(payload);
	}

	/** The opponent discarded from hand without generating CP (the end-phase trim to five). */
	private void applyDiscard(JSONObject payload) {
		// The hand limit comes after everything that triggered as the turn ended, and the discard names
		// hand positions: whatever this client still has to do of that comes first.
		if (mw.gameState.getStack().isEmpty() && !mw.isResolvingStack) mw.turnPhases().finishEndPhase();
		List<Integer> selected = new ArrayList<>(indices(payload, "indices"));
		List<CardData> hand = mw.gameState.getP2Hand();
		for (int idx : selected) {
			if (idx < 0 || idx >= hand.size()) {
				mw.reportDesync("opponent discarded hand card " + idx + ", but their hand holds "
						+ hand.size() + " cards here");
				return;
			}
		}
		selected.sort(java.util.Collections.reverseOrder());
		for (int idx : selected) mw.playerBreakFromHand(false, idx);
		// Two senders: the end-phase trim to five, and a discard paid to cast a card for free.
		mw.logEntry("[P2] Discarded " + selected.size() + " card(s)");
		mw.refreshP2HandCountLabel();
		mw.refreshP2BreakLabel();
	}

	/**
	 * The opponent played a card from hand. Their hand lives here as P2's, in the same order,
	 * so the index identifies the same card — but it is checked against the name they sent
	 * before anything is spent, because acting on the wrong card would corrupt the board
	 * silently while a rejected play is merely a reported desync.
	 */
	private void applyPlayCard(JSONObject payload) {
		int handIdx = payload.optInt("handIdx", -1);
		List<CardData> hand = mw.gameState.getP2Hand();
		if (handIdx < 0 || handIdx >= hand.size()) {
			mw.reportDesync("opponent played hand card " + handIdx + ", but their hand holds "
					+ hand.size() + " cards here");
			return;
		}
		CardData card     = hand.get(handIdx);
		String   expected = payload.optString("card", "");
		if (!card.name().equals(expected)) {
			mw.reportDesync("opponent played \"" + expected + "\" from hand slot " + handIdx
					+ ", which holds \"" + card.name() + "\" here");
			return;
		}

		Map<Integer, String> overrides = new LinkedHashMap<>();
		JSONObject rawOverrides = payload.optJSONObject("backupElements");
		if (rawOverrides != null)
			for (String key : rawOverrides.keySet())
				overrides.put(Integer.valueOf(key), rawOverrides.getString(key));

		// The caster already chose any Summon targets — replay that choice rather than making one
		// here, where "P2" is the AI branch and would pick something else entirely.
		//
		// The side flips on the way across: the two clients sit on opposite sides of the same
		// board, so what the caster recorded as their own field is this client's P2, and what they
		// recorded as their opponent's is this client's P1. Slot indices need no such adjustment —
		// both clients hold each zone in the same order.
		JSONArray rawTargets = payload.optJSONArray("summonTargets");
		List<ForwardTarget> summonTargets = new ArrayList<>();
		boolean targetsAreReplayed = rawTargets != null;
		if (rawTargets != null) {
			for (int i = 0; i < rawTargets.length(); i++) {
				JSONObject t = rawTargets.getJSONObject(i);
				summonTargets.add(new ForwardTarget(!t.getBoolean("p1"), t.getInt("idx"),
						ForwardTarget.CardZone.valueOf(t.getString("zone"))));
			}
		}

		// The break half of the payment (Sherlotta 8-053H) travels with the play and is spent
		// inside it, in the same window the caster's client spent it in.
		Map<Integer, String> breaks = new LinkedHashMap<>();
		JSONObject rawBreaks = payload.optJSONObject("backupBreaks");
		if (rawBreaks != null)
			for (String key : rawBreaks.keySet())
				breaks.put(Integer.valueOf(key), rawBreaks.getString(key));

		// An alternate cast pays with cards no index in the payload above accounts for, and arms
		// any drawback its cost buys, so it goes through the path that does both rather than
		// through the ordinary play.
		JSONObject rawAlt = payload.optJSONObject("alt");
		if (rawAlt != null) {
			AltPayment alt = decodeAltPayment(rawAlt, false);
			if (!altPaymentFits(alt, card)) return;
			if (!chosenReductionTargetsFit(card, summonTargets)) return;
			mw.executeAltPlay(false, card, handIdx, alt,
					indices(payload, "discards"), indices(payload, "backups"), breaks,
					summonTargets, targetsAreReplayed);
			return;
		}

		// The surcharge a cast paid, which takes cards out of zones no index above accounts for
		// and decides whether the arrival's "if you paid the extra cost" clause fires.
		ExtraPayment extra = null;
		JSONObject rawExtra = payload.optJSONObject("extra");
		if (rawExtra != null) {
			extra = decodeExtraPayment(rawExtra);
			if (extra == null) {
				mw.reportDesync("opponent paid an extra cost of a kind this client does not know,"
						+ " casting \"" + card.name() + "\"");
				return;
			}
			if (!extraPaymentFits(extra, card)) return;
		}

		mw.executePlay(false, card, handIdx,
				indices(payload, "discards"), indices(payload, "backups"), overrides,
				summonTargets, targetsAreReplayed, breaks, extra);
	}

	/**
	 * The opponent cast a card they had been allowed to borrow out of a Break Zone or a Removed From
	 * Game zone. Checked before anything moves: the card has to be where they say, named as they
	 * say, and castable by them here too — the permission is granted by an effect both clients
	 * resolved, so a card this client does not hold as playable means the two have parted.
	 */
	private void applyBorrowedPlay(JSONObject payload) {
		PlayableEntry.SourceZone zone;
		try {
			zone = PlayableEntry.SourceZone.valueOf(payload.optString("zone", ""));
		} catch (IllegalArgumentException e) {
			mw.reportDesync("opponent cast a borrowed card from a zone this client does not know");
			return;
		}
		MainWindow.BorrowedSource from = new MainWindow.BorrowedSource(zone,
				payload.optBoolean("own", true), payload.optInt("idx", -1));
		CardData card     = mw.borrowedCardAt(from, false);
		String   expected = payload.optString("card", "");
		if (card == null || !card.name().equals(expected)) {
			mw.reportDesync("opponent cast \"" + expected + "\" from " + zone + " position " + from.idx()
					+ ", which holds " + (card == null ? "nothing" : "\"" + card.name() + "\"") + " here");
			return;
		}
		if (!mw.bzPlayableP2.containsKey(card)) {
			mw.reportDesync("opponent cast \"" + card.name() + "\" as though they owned it, but this"
					+ " client never let them");
			return;
		}
		List<Integer> discards = indices(payload, "discards");
		List<Integer> backups  = indices(payload, "backups");
		if (!standardPaymentFits(discards, backups, card)) return;
		ExtraPayment extra = null;
		JSONObject rawExtra = payload.optJSONObject("extra");
		if (rawExtra != null) {
			extra = decodeExtraPayment(rawExtra);
			if (extra == null) {
				mw.reportDesync("opponent paid an extra cost of a kind this client does not know,"
						+ " casting \"" + card.name() + "\"");
				return;
			}
			if (!extraPaymentFits(extra, card)) return;
		}
		mw.executePlayFromBz(false, card, discards, backups,
				stringMap(payload, "backupElements"), stringMap(payload, "backupBreaks"), extra);
	}

	/**
	 * Whether a standard payment's indices address cards the opponent holds here: distinct hand
	 * slots in range, and Backup slots that hold an active Backup. Reports a desync when not, so a
	 * payment that no longer lines up is refused before it spends half of itself.
	 */
	private boolean standardPaymentFits(List<Integer> discards, List<Integer> backups, CardData card) {
		List<CardData> hand = mw.gameState.getP2Hand();
		boolean ok = new HashSet<>(discards).size() == discards.size()
				&& discards.stream().allMatch(i -> i >= 0 && i < hand.size())
				&& new HashSet<>(backups).size() == backups.size()
				&& backups.stream().allMatch(s -> s >= 0 && s < mw.p2BackupCards.length
						&& mw.p2BackupCards[s] != null && mw.p2BackupStates[s] == CardState.ACTIVE);
		if (!ok) mw.reportDesync("opponent paid for \"" + card.name() + "\" with discards " + discards
				+ " and Backups " + backups + ", which do not match their hand and Backups here");
		return ok;
	}

	/** Reads a {@code {"slot": "Element"}} object back into slot → Element; empty when absent. */
	private static Map<Integer, String> stringMap(JSONObject payload, String key) {
		Map<Integer, String> out = new LinkedHashMap<>();
		JSONObject raw = payload.optJSONObject(key);
		if (raw != null) for (String k : raw.keySet()) out.put(Integer.valueOf(k), raw.getString(k));
		return out;
	}

	/**
	 * Whether {@code extra} addresses cards this client holds on the opponent's board, reporting a
	 * desync and answering {@code false} when it does not.
	 *
	 * <p>Checked against the zones as they stand now, which is when the payment was chosen on the
	 * casting client too — the play has not started spending yet. The Crystal count is left to
	 * {@code executePlay}, which already treats a surcharge that has become unaffordable as simply
	 * unpaid rather than as a reason to refuse the play.
	 */
	private boolean extraPaymentFits(ExtraPayment extra, CardData card) {
		ExtraCost printed = card.extraCost();
		if (printed == null || printed.type() != extra.type()) {
			mw.reportDesync("opponent paid a " + extra.type() + " extra cost casting \""
					+ card.name() + "\", which prints "
					+ (printed == null ? "no extra cost" : printed.type()) + " here");
			return false;
		}
		int bzSize = mw.gameState.getP2BreakZone().size();
		for (int idx : extra.bzRemovals()) {
			if (idx < 0 || idx >= bzSize) {
				mw.reportDesync("opponent removed Break Zone card " + idx + " as an extra cost for \""
						+ card.name() + "\", but their Break Zone holds " + bzSize + " here");
				return false;
			}
		}
		int handSize = mw.gameState.getP2Hand().size();
		for (int idx : extra.handDiscards()) {
			if (idx < 0 || idx >= handSize) {
				mw.reportDesync("opponent discarded hand card " + idx + " as an extra cost for \""
						+ card.name() + "\", but their hand holds " + handSize + " here");
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether {@code alt} addresses cards this client actually holds on the opponent's board,
	 * reporting a desync and answering {@code false} when it does not.
	 *
	 * <p>Checked before anything is spent, for the reason the hand index above is: acting on a
	 * payment that has drifted corrupts the board silently, while refusing it is a desync the
	 * player is told about. The Crystal count is not checked here — {@code playerSpendCrystals}
	 * floors at zero, and a Crystal total that has drifted is worth reporting through the state
	 * checksum rather than blocking a play over.
	 */
	/**
	 * Whether a discount bought by what the Summon chooses (20-081H Fenrir) chose what it paid for:
	 * a Forward within the discount's cost ceiling. The payment itself names nothing to check — the
	 * choice is the whole price — so the targets that travelled with the play are checked instead.
	 */
	private boolean chosenReductionTargetsFit(CardData card, List<ForwardTarget> targets) {
		CardData.AltChosenTargetReduction r = card.altChosenTargetReduction();
		if (r == null) return true;
		boolean fits = !targets.isEmpty() && targets.stream().allMatch(t ->
				t.zone() == ForwardTarget.CardZone.FORWARD && mw.autoAbilityTriggers.fieldCardData(t) != null
						&& mw.fieldTargetCost(t) <= r.maxTargetCost());
		if (!fits)
			mw.reportDesync("opponent cast \"" + card.name() + "\" at its discount, but chose "
					+ targets + " rather than a Forward of cost " + r.maxTargetCost() + " or less");
		return fits;
	}

	private boolean altPaymentFits(AltPayment alt, CardData card) {
		for (ForwardTarget t : alt.dulled()) {
			boolean ok = switch (t.zone()) {
				case FORWARD -> t.idx() >= 0 && t.idx() < mw.p2ForwardCards.size();
				case BACKUP  -> t.idx() >= 0 && t.idx() < mw.p2BackupCards.length
						&& mw.p2BackupCards[t.idx()] != null;
				case MONSTER -> t.idx() >= 0 && t.idx() < mw.p2MonsterCards.size();
				case BREAK_ZONE -> false;
			};
			if (!ok) {
				mw.reportDesync("opponent dulled " + t.zone() + " " + t.idx() + " to cast \"" + card.name()
						+ "\", but no such card is there here");
				return false;
			}
		}
		for (int slot : alt.removeBackups()) {
			if (slot < 0 || slot >= mw.p2BackupCards.length || mw.p2BackupCards[slot] == null) {
				mw.reportDesync("opponent removed Backup " + slot + " to cast \"" + card.name()
						+ "\", but that slot is empty here");
				return false;
			}
		}
		for (ForwardTarget t : alt.putToBz()) {
			boolean ok = switch (t.zone()) {
				case FORWARD -> t.idx() >= 0 && t.idx() < mw.p2ForwardCards.size();
				case MONSTER -> t.idx() >= 0 && t.idx() < mw.p2MonsterCards.size();
				case BACKUP  -> t.idx() >= 0 && t.idx() < mw.p2BackupCards.length
						&& mw.p2BackupCards[t.idx()] != null;
				case BREAK_ZONE -> false;
			};
			if (!ok) {
				mw.reportDesync("opponent put " + t.zone() + " " + t.idx()
						+ " into the Break Zone to cast \"" + card.name()
						+ "\", but no such card is there here");
				return false;
			}
		}
		int bzSize = mw.gameState.getP2BreakZone().size();
		for (int idx : alt.bzRemovals()) {
			if (idx < 0 || idx >= bzSize) {
				mw.reportDesync("opponent removed Break Zone card " + idx + " to cast \""
						+ card.name() + "\", but their Break Zone holds " + bzSize + " here");
				return false;
			}
		}
		return true;
	}

	/**
	 * The opponent played a card from hand into their Warp zone. Their hand lives here as P2's in
	 * the same order, so the index identifies the same card — checked against the name they sent
	 * before anything is spent, the same guard a cast from hand gets and for the same reason.
	 *
	 * <p>Nothing reaches the field here. The card sits in their Warp zone under its counters, and
	 * this client ticks those down on its own at the start of each of their Main Phase 1s, which
	 * is how it arrives on both boards at the same count without an action for the arrival.
	 */
	private void applyWarpPlay(JSONObject payload) {
		int handIdx = payload.optInt("handIdx", -1);
		List<CardData> hand = mw.gameState.getP2Hand();
		if (handIdx < 0 || handIdx >= hand.size()) {
			mw.reportDesync("opponent Warped hand card " + handIdx + ", but their hand holds "
					+ hand.size() + " cards here");
			return;
		}
		CardData card     = hand.get(handIdx);
		String   expected = payload.optString("card", "");
		if (!card.name().equals(expected)) {
			mw.reportDesync("opponent Warped \"" + expected + "\" from hand slot " + handIdx
					+ ", which holds \"" + card.name() + "\" here");
			return;
		}
		if (card.warpValue() <= 0) {
			mw.reportDesync("opponent Warped \"" + card.name() + "\", which prints no Warp here");
			return;
		}

		Map<Integer, String> overrides = new LinkedHashMap<>();
		JSONObject rawOverrides = payload.optJSONObject("backupElements");
		if (rawOverrides != null)
			for (String key : rawOverrides.keySet())
				overrides.put(Integer.valueOf(key), rawOverrides.getString(key));

		Map<Integer, String> breaks = new LinkedHashMap<>();
		JSONObject rawBreaks = payload.optJSONObject("backupBreaks");
		if (rawBreaks != null)
			for (String key : rawBreaks.keySet())
				breaks.put(Integer.valueOf(key), rawBreaks.getString(key));

		mw.executeWarpPlay(false, card, handIdx,
				indices(payload, "discards"), indices(payload, "backups"), overrides, breaks);
	}

	/**
	 * The opponent primed one of their Forwards. Everything is checked against this board before
	 * anything is spent: the primer in the slot, that it is not already primed, the card taken
	 * from the deck, and that the new deck order is a rearrangement of exactly what is left.
	 */
	private void applyPrime(JSONObject payload) {
		int slot = payload.optInt("slot", -1);
		if (slot < 0 || slot >= mw.p2ForwardCards.size()) {
			mw.reportDesync("opponent primed Forward " + slot + ", but they hold "
					+ mw.p2ForwardCards.size() + " Forwards here");
			return;
		}
		CardData primer = mw.p2ForwardCards.get(slot);
		String expected = payload.optString("card", "");
		if (!primer.name().equals(expected)) {
			mw.reportDesync("opponent primed \"" + expected + "\" in Forward slot " + slot
					+ ", which holds \"" + primer.name() + "\" here");
			return;
		}
		if (primer.primingTarget() == null || mw.isPrimedForward(false, slot)) {
			mw.reportDesync("opponent primed \"" + primer.name() + "\", which cannot be primed here");
			return;
		}

		List<CardData> before = new ArrayList<>(mw.gameState.getP2MainDeck());
		int found = payload.optInt("found", -1);
		CardData chosen = null;
		if (found >= 0) {
			if (found >= before.size()) {
				mw.reportDesync("opponent primed with deck card " + found + ", but their deck holds "
						+ before.size() + " cards here");
				return;
			}
			chosen = before.get(found);
			if (!chosen.name().equals(payload.optString("chosen", ""))
					|| !chosen.name().equalsIgnoreCase(primer.primingTarget())) {
				mw.reportDesync("opponent primed \"" + primer.name() + "\" with \""
						+ payload.optString("chosen", "") + "\", which is \"" + chosen.name()
						+ "\" in that deck position here");
				return;
			}
		}
		List<Integer> order = indices(payload, "deck");
		int expectedSize = before.size() - (chosen != null ? 1 : 0);
		java.util.Set<Integer> seen = new java.util.HashSet<>();
		boolean orderOk = order.size() == expectedSize;
		for (int i : order) orderOk &= i >= 0 && i < before.size() && i != found && seen.add(i);
		if (!orderOk) {
			mw.reportDesync("opponent's deck after Priming does not match the " + expectedSize
					+ " cards left in it here");
			return;
		}
		List<CardData> newOrder = new ArrayList<>(order.size());
		for (int i : order) newOrder.add(before.get(i));

		mw.priming.executeRemotePriming(primer, slot, indices(payload, "discards"),
				indices(payload, "backups"), stringMap(payload, "backupBreaks"), chosen, newOrder);
	}

	/**
	 * The opponent played a card out of their LB deck. That deck lives here as P2's, in the order
	 * both clients loaded at setup and never shuffle, so the index identifies the same card — and
	 * it is checked against the name they sent before anything is spent, the same guard a cast from
	 * hand gets and for the same reason.
	 *
	 * <p>Every index is checked for being face down here too. A payment naming a card this client
	 * already holds face up means the two LIMIT counters have drifted apart, which is worth
	 * reporting as a desync rather than papering over by spending it twice.
	 */
	private void applyLbPlay(JSONObject payload) {
		List<CardData> lbDeck = mw.gameState.getP2LbDeck();
		int lbIdx = payload.optInt("lbIdx", -1);
		if (lbIdx < 0 || lbIdx >= lbDeck.size()) {
			mw.reportDesync("opponent played LB card " + lbIdx + ", but their LB deck holds "
					+ lbDeck.size() + " cards here");
			return;
		}
		CardData card     = lbDeck.get(lbIdx);
		String   expected = payload.optString("card", "");
		if (!card.name().equals(expected)) {
			mw.reportDesync("opponent played \"" + expected + "\" from LB slot " + lbIdx
					+ ", which holds \"" + card.name() + "\" here");
			return;
		}
		if (mw.p2SpentLbIndices.contains(lbIdx)) {
			mw.reportDesync("opponent played LB card " + lbIdx
					+ ", which is already face up on this client");
			return;
		}

		Set<Integer> payment = new LinkedHashSet<>(indices(payload, "payment"));
		for (int idx : payment) {
			if (idx < 0 || idx >= lbDeck.size()) {
				mw.reportDesync("opponent paid with LB card " + idx + ", but their LB deck holds "
						+ lbDeck.size() + " cards here");
				return;
			}
			if (idx == lbIdx || mw.p2SpentLbIndices.contains(idx)) {
				mw.reportDesync("opponent paid with LB card " + idx
						+ ", which is not face down on this client");
				return;
			}
		}

		Map<Integer, String> breaks = new LinkedHashMap<>();
		JSONObject rawBreaks = payload.optJSONObject("backupBreaks");
		if (rawBreaks != null)
			for (String key : rawBreaks.keySet())
				breaks.put(Integer.valueOf(key), rawBreaks.getString(key));

		mw.logEntry("[P2] Cast LB \"" + card.name() + "\"");
		mw.executeLbPlay(false, card, lbIdx, payment,
				indices(payload, "discards"), indices(payload, "backups"), breaks);
	}

	/**
	 * The opponent declared an attack. What they attacked with is on their own side of their board
	 * and on P2's side of this one, so the side flips while the slot indices do not — the same
	 * convention a replayed Summon target follows.
	 *
	 * <p>The declaration is replayed rather than trusted: this drives the identical
	 * {@code MainWindow} entry point the AI uses, so the attacker dulls, its attack triggers fire,
	 * and the local player is put into block declaration by the same code either opponent reaches.
	 * Only the choice crosses the wire; the rules stay on both clients.
	 */
	private void applyAttack(JSONObject payload) {
		List<Integer> indices = indices(payload, "indices");
		if (indices.isEmpty()) {
			mw.reportDesync("opponent declared an attack with no attackers");
			return;
		}
		ForwardTarget.CardZone zone;
		try {
			zone = ForwardTarget.CardZone.valueOf(payload.optString("zone", ""));
		} catch (IllegalArgumentException e) {
			mw.reportDesync("opponent attacked from an unknown zone \"" + payload.optString("zone", "") + "\"");
			return;
		}
		// A party always travels under FORWARD, as slot codes; see attackAction.
		if (indices.size() > 1 && zone != ForwardTarget.CardZone.FORWARD) {
			mw.reportDesync("opponent declared a party attack from " + zone + ", which cannot form a party");
			return;
		}
		for (int idx : indices) {
			if (mw.remoteAttackerAt(zone, idx) == null) {
				mw.reportDesync("opponent attacked with " + zone + " slot " + idx
						+ ", which holds nothing on this client");
				return;
			}
		}

		int expectedPower = payload.optInt("power", -1);
		int localPower    = mw.remoteAttackPower(zone, indices);
		if (expectedPower >= 0 && expectedPower != localPower)
			mw.reportDesync("opponent's attacker has power " + expectedPower + " there and "
					+ localPower + " here");

		battleInProgress = true;
		mw.replayRemoteAttack(zone, indices, this::onBattleOver);
	}

	/**
	 * The opponent answered the attack this client is holding. Their blocker sits on their own
	 * side there and on P2's here — the same flip {@link #applyAttack} makes — so the target is
	 * rebuilt against the local board before the parked callback resumes the combat that was
	 * waiting on it.
	 *
	 * <p>It can arrive before this client's block step has opened, and is then kept in
	 * {@link #earlyBlock} for it.
	 */
	private void applyBlock(JSONObject payload) {
		if (pendingBlock == null && pendingPartyBlock == null && earlyBlock == null
				&& mw.p1AttackAwaitsBlockStep()) {
			earlyBlock = payload;
			return;
		}
		mw.setAwaitingRemoteBlock(false);
		boolean blocked = payload.optBoolean("blocked", false);

		if (pendingPartyBlock != null) {
			Consumer<Integer> resume = pendingPartyBlock;
			pendingPartyBlock = null;
			ForwardTarget blocker = blocked ? blockerOf(payload) : null;
			// A party's blocker is handed back as a slot code: it may be a Monster or Backup.
			resume.accept(blocker == null ? null : (Integer) blocker.slotCode());
			return;
		}

		if (pendingBlock == null) {
			mw.reportDesync("opponent declared a block with no attack waiting for one");
			return;
		}
		Consumer<ForwardTarget> resume = pendingBlock;
		pendingBlock = null;
		if (!blocked) { resume.accept(null); return; }
		resume.accept(blockerOf(payload));
	}

	/**
	 * The blocker a BLOCK names, on this client's P2 side, or {@code null} — with the desync
	 * reported — when the zone is unknown or the slot holds nothing here.
	 */
	private ForwardTarget blockerOf(JSONObject payload) {
		ForwardTarget.CardZone zone;
		try {
			zone = ForwardTarget.CardZone.valueOf(payload.optString("zone", ""));
		} catch (IllegalArgumentException e) {
			mw.reportDesync("opponent blocked from an unknown zone \"" + payload.optString("zone", "") + "\"");
			return null;
		}
		int idx = payload.optInt("idx", -1);
		ForwardTarget blocker = new ForwardTarget(false, idx, zone);
		if (mw.fieldCardDataOrNull(blocker) == null) {
			mw.reportDesync("opponent blocked with " + zone + " slot " + idx
					+ ", which holds nothing on their field here");
			return null;
		}
		return blocker;
	}

	// ── Two-sided card choices ───────────────────────────────────────────

	/**
	 * Answers that have arrived, queued by kind in arrival order and removed as they are consumed.
	 * A queue rather than one slot because one effect can ask a kind more than once, and the sender
	 * may answer the second before this client has taken the first: a later answer overwriting an
	 * earlier one would silently drop it.
	 */
	private final Map<ChoiceKind, ArrayDeque<List<Integer>>> deliveredChoices = new EnumMap<>(ChoiceKind.class);

	/**
	 * One wait holding the EDT for the opponent: the kind of answer that ends it, the dialog saying
	 * so, and the secondary loop that keeps the event queue pumping meanwhile.
	 */
	private static final class Parked {
		final ChoiceKind    kind;
		final JDialog       dialog;
		final SecondaryLoop loop = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
		/** What was under way as the wait began, beneath it: none of that can finish before the wait does. */
		int                 underWay;
		boolean             ended;
		Parked(ChoiceKind kind, JDialog dialog) { this.kind = kind; this.dialog = dialog; }

		void end() {
			ended = true;
			loop.exit();
			dialog.setVisible(false);
		}
	}

	/** The waits holding the EDT, innermost last. */
	private final List<Parked> parked = new ArrayList<>();

	/** The opponent answered a choice. Buffered by kind, then the waiter — if any — is released. */
	private void applyChoice(JSONObject payload) {
		String raw = payload.optString("kind", "");
		ChoiceKind kind;
		try {
			kind = ChoiceKind.valueOf(raw);
		} catch (IllegalArgumentException e) {
			mw.reportDesync("opponent sent a choice of unknown kind \"" + raw + "\"");
			return;
		}
		if (kind == ChoiceKind.STACK_YIELD) { applyYield(); return; }
		deliveredChoices.computeIfAbsent(kind, k -> new ArrayDeque<>()).addLast(indices(payload, "indices"));
		Parked innermost = parked.isEmpty() ? null : parked.get(parked.size() - 1);
		if (innermost != null && innermost.kind == kind) innermost.end();
	}

	/** The oldest undelivered answer of {@code kind}, removed, or {@code null} when none is queued. */
	private List<Integer> takeDelivered(ChoiceKind kind) {
		ArrayDeque<List<Integer>> queue = deliveredChoices.get(kind);
		return queue == null ? null : queue.pollFirst();
	}

	/**
	 * Blocks this client until the opponent answers with a CHOICE of {@code kind}, and returns the
	 * card indices they sent — empty if the answer never came.
	 *
	 * <p>Unlike a block, which parks a callback and returns, an effect mid-resolution has nowhere
	 * to park: {@code GameContext} methods run to completion, and the rules that follow the choice
	 * are the statements after the call.  So this waits in place, in a nested event loop that keeps
	 * delivering inbound actions — including the one that ends it (see {@link #parkUntilAnswered}).
	 *
	 * <p>The answer can also arrive <em>before</em> anyone waits, the sender firing as soon as
	 * their own dialog closes.  {@link #deliveredChoices} is checked first for that reason; racing
	 * the two would hang the client that lost.
	 *
	 * <p><b>Limitation.</b> Answers are keyed by kind alone, not by which decision they belong to,
	 * and taken oldest first. Both clients ask the same questions in the same order, so the head of
	 * a kind's queue is always the answer to the question being asked; a stale entry can only
	 * survive if one client abandoned an effect the other completed.  That is already a reported
	 * desync by the time it happens.  A sequence number would not help: the clients would have to
	 * agree on it, and the case that breaks the keying is exactly the case that would break the
	 * counter.
	 */
	private List<Integer> awaitChoice(ChoiceKind kind, String prompt) {
		if (cancelled) return List.of();
		List<Integer> already = takeDelivered(kind);
		if (already != null) return already;
		parkUntilAnswered(new Parked(kind, mw.buildWaitingForOpponentDialog(prompt)));
		List<Integer> answer = takeDelivered(kind);
		return answer != null ? answer : List.of();
	}

	/**
	 * Holds the EDT in {@code wait}'s secondary loop until an answer of its kind arrives or the wait
	 * is ended some other way.
	 *
	 * <p><b>Not a modal dialog, and that is the point.</b> A response the opponent makes arrives
	 * inside the wait and hands this player priority on it, with a Stack window to answer and a board
	 * to answer from. A modal dialog blocks both — the window is the frame's, not the dialog's — and
	 * the two clients then wait on each other for good. So the dialog only says what is awaited, and
	 * {@link MainWindow#refreshOpponentWaitBlock} does the blocking a modal did, standing it down
	 * whenever this player has a decision of their own open inside the wait.
	 *
	 * <p>Waits nest: an inbound action inside one starts another, and the inner one returns first.
	 * An answer the outer wait wants may land while the inner one held the field, which ended
	 * nothing; it is checked for on the way out, so the outer wait ends as soon as control returns
	 * to it. The inner one's own answer, still to be taken, is not that one.
	 */
	private void parkUntilAnswered(Parked wait) {
		// A loop told to exit before it is entered blocks anyway, so an ended wait never enters.
		if (cancelled || wait.ended || hasDelivered(wait.kind)) return;
		wait.underWay = underWay();
		parked.add(wait);
		mw.refreshOpponentWaitBlock();
		if (!held.isEmpty()) SwingUtilities.invokeLater(this::applyNextHeld);
		try {
			wait.loop.enter();
		} finally {
			parked.remove(wait);
			wait.dialog.dispose();
			for (Parked outer : parked)
				if (cancelled || delivered(outer.kind) > (outer.kind == wait.kind ? 1 : 0)) outer.end();
			mw.refreshOpponentWaitBlock();
			if (!held.isEmpty()) SwingUtilities.invokeLater(this::applyNextHeld);
		}
	}

	/** Whether a wait for the opponent is holding the EDT. */
	boolean isParked() {
		return !parked.isEmpty();
	}

	/**
	 * Shows the innermost wait's dialog when {@code show}, and hides every one otherwise — outer
	 * waits are stood behind the inner one, which says what is awaited right now. With none holding the
	 * EDT, what is awaited is the opponent's yield.
	 */
	void showWaitDialog(boolean show) {
		for (int i = 0; i < parked.size(); i++) {
			Parked p = parked.get(i);
			p.dialog.setVisible(show && !p.ended && i == parked.size() - 1);
		}
		boolean theyMayAdd = show && parked.isEmpty() && awaitsYield();
		if (!theyMayAdd && yieldDialog != null) {
			yieldDialog.dispose();
			yieldDialog = null;
		} else if (theyMayAdd && yieldDialog == null) {
			yieldDialog = mw.buildWaitingForOpponentDialog("Your opponent may add to the Stack above "
					+ mw.gameState.peekStack().source().name() + "...");
			yieldDialog.setVisible(true);
		}
	}

	/** Whether an answer of {@code kind} is queued and not yet taken. */
	private boolean hasDelivered(ChoiceKind kind) {
		return delivered(kind) > 0;
	}

	/** How many answers of {@code kind} are queued and not yet taken. */
	private int delivered(ChoiceKind kind) {
		ArrayDeque<List<Integer>> queue = deliveredChoices.get(kind);
		return queue == null ? 0 : queue.size();
	}

	/** The Stack entries this client is waiting on a pass for, innermost last. */
	private final List<StackWait> stackWaits = new ArrayList<>();

	/** One wait for the opponent's pass on {@code entry}; {@code released} when it ended without one. */
	private static final class StackWait {
		StackEntry   entry;
		final Parked parked;
		boolean      released;
		StackWait(StackEntry entry, Parked parked) { this.entry = entry; this.parked = parked; }
	}

	/**
	 * Waits for the opponent to pass on {@code entry}, this player's own entry at the top of the
	 * Stack, and returns the entry they passed on: this one, or the copy that stands in its place since a
	 * response redirected it ({@link #stackEntryReplaced}). {@code null} when the wait was released instead — the
	 * entry left the Stack some other way while it was open (see {@link #releaseStackWait}) — or the
	 * game ended under it.
	 *
	 * <p>A response the opponent casts meanwhile arrives inside this wait, as the play it is, and is
	 * pushed, windowed and resolved from here. Priority then returns to {@code entry}, and it is the
	 * pass for it that ends the wait.
	 */
	StackEntry awaitStackPass(StackEntry entry) {
		if (cancelled) return null;
		if (takeDelivered(ChoiceKind.STACK_PASS) != null || takeHeldPass(ChoiceKind.STACK_PASS) != null) return entry;
		StackWait wait = new StackWait(entry, new Parked(ChoiceKind.STACK_PASS,
				mw.buildWaitingForOpponentDialog(
						"Waiting for your opponent to respond to " + entry.source().name() + "...")));
		stackWaits.add(wait);
		try {
			parkUntilAnswered(wait.parked);
		} finally {
			stackWaits.remove(wait);
		}
		if (wait.released || cancelled) return null;
		return takeDelivered(ChoiceKind.STACK_PASS) != null ? wait.entry : null;
	}

	// ── Adding to the Stack before the other player answers ──────────────

	/*
	 * Each of these is a GameState.stackTopSerial: what it says holds for the entry that was on top then, until
	 * another comes to the top. So nothing has to be taken back as entries come and go.
	 */
	/** Where this player last had nothing more to add above an entry of their own. */
	private int doneAddingAt   = -1;
	/** Where the opponent was last told so. */
	private int yieldSentAt    = -1;
	/** Where this client last began to wait for the opponent's word on an entry of theirs. */
	private int yieldAwaitedAt = -1;
	/** Where that word last came. */
	private int yieldTakenAt   = -1;
	/** Where the wait for it has gone on long enough to show. */
	private int yieldNoticeAt  = -1;

	/** When this client last had a reason not to send a yield that is due ({@link System#nanoTime}). */
	private long yieldDueSince;

	/** Notes that this player adds nothing more above their own entry on top of the Stack. */
	void noteDoneAdding() {
		doneAddingAt  = mw.gameState.stackTopSerial();
		yieldDueSince = System.nanoTime();
	}

	/** Whether {@link #noteDoneAdding} holds for the entry on top of the Stack. */
	boolean isDoneAdding() {
		return doneAddingAt == mw.gameState.stackTopSerial();
	}

	/**
	 * Tells the opponent that nothing more is added above this player's own entry on top of the Stack, unless they have
	 * been told already. {@code false} while something is under way here that could still put an entry above it, or is
	 * part of a play they have not been sent: they are to be told once that is over.
	 */
	boolean yieldStack() {
		if (!isQuiet() || mw.isP1Answering()) {
			Parked wait = innermostWait();
			boolean asked = wait != null && wait.kind != ChoiceKind.STACK_PASS && wait.kind != ChoiceKind.PRIORITY_PASS;
			if (asked || mw.p1IsDeciding()) yieldDueSince = System.nanoTime();
			// As with an action held for too long: a board read as busy when it is not must not stop the game.
			if (System.nanoTime() - yieldDueSince <= heldLimitMs * 1_000_000) return false;
			mw.logEntry("[Sync] Went ahead on the Stack without this board coming to rest.");
		}
		int top = mw.gameState.stackTopSerial();
		if (yieldSentAt != top) {
			yieldSentAt = top;
			send(choiceAction(ChoiceKind.STACK_YIELD, List.of()));
		}
		return true;
	}

	/**
	 * Whether this player is not to be asked about the opponent's entry on top of the Stack yet, as they may still add
	 * above it. What they add arrives as the play it is, and their yield asks for the window again ({@link #applyYield}).
	 *
	 * <p>Nothing holds the EDT for it, unlike for a pass: no code is waiting to go on once it has come.
	 */
	boolean waitsForYield() {
		if (mw.gameState.isP1GameOver()) return true;   // nobody is left to answer
		if (cancelled) return false;
		int top = mw.gameState.stackTopSerial();
		if (yieldTakenAt == top) return false;
		if (yieldAwaitedAt != top) {
			yieldAwaitedAt = top;
			yieldNotice.restart();
			mw.refreshOpponentWaitBlock();
			if (!held.isEmpty()) SwingUtilities.invokeLater(this::applyNextHeld);
		}
		return true;
	}

	/** Whether the opponent has still to yield on the entry on top of the Stack, and this client is waiting for it. */
	private boolean awaitsYield() {
		int top = mw.gameState.stackTopSerial();
		if (cancelled || mw.gameState.isP1GameOver() || yieldAwaitedAt != top || yieldTakenAt == top) return false;
		StackEntry entry = mw.gameState.peekStack();
		return entry != null && !entry.isP1();
	}

	/**
	 * Whether {@link #awaitsYield} has held for long enough to tell this player. Most yields come at once, from a
	 * player with nothing to add, and the notice would only flash.
	 */
	boolean showsYieldWait() {
		return awaitsYield() && yieldNoticeAt == yieldAwaitedAt;
	}

	private final Timer yieldNotice = new Timer(YIELD_NOTICE_MS, e -> showYieldNotice());
	{ yieldNotice.setRepeats(false); }
	private static final int YIELD_NOTICE_MS = 500;

	private void showYieldNotice() {
		yieldNoticeAt = yieldAwaitedAt;
		mw.refreshOpponentWaitBlock();
	}

	/** What says so, while it is up. */
	private JDialog yieldDialog;

	/** The opponent adds nothing more above their entry, and this player is asked about it. */
	private void applyYield() {
		if (!awaitsYield()) return;
		yieldTakenAt = yieldAwaitedAt;
		mw.showStackWindow();
		mw.refreshOpponentWaitBlock();
	}

	/** Whether a pass on {@code entry} is already being waited for. */
	boolean isAwaitingStackPass(StackEntry entry) {
		for (StackWait w : stackWaits) if (w.entry == entry) return true;
		return false;
	}

	/** Moves any wait for a pass on {@code entry} to {@code updated}, which has taken its place on the Stack. */
	void stackEntryReplaced(StackEntry entry, StackEntry updated) {
		for (StackWait w : stackWaits) if (w.entry == entry) w.entry = updated;
	}

	/**
	 * Ends any wait for a pass on {@code entry}, which has just left the Stack without one: resolved
	 * from inside a nested flow, or cancelled — a cancelled entry resolves on both clients with no
	 * window, so no pass for it is ever coming.
	 */
	void releaseStackWait(StackEntry entry) {
		for (StackWait w : stackWaits) {
			if (w.entry != entry) continue;
			w.released = true;
			w.parked.end();
		}
		if (yieldDialog != null) mw.refreshOpponentWaitBlock();
	}

	/**
	 * Waits for the remote player's answer to {@code choice} and returns it in this client's frame
	 * of reference, or nothing when it never came or cannot be acted on.
	 *
	 * <p>Two things happen to an answer between the wire and the caller, in this order. Each element
	 * is rewritten by {@link PlayerChoice#fromWire} — a field code names a side, and the sender's
	 * own side is this client's opponent — and then the answer is checked for legality, as a whole,
	 * against the board as this client holds it. The check is what stops a disagreement becoming a
	 * corrupted board: an answer this client cannot make sense of is reported as the desync it is,
	 * and the effect declines rather than acting on the nearest plausible card.
	 *
	 * <p>The whole answer is dropped when any part of it is illegal. A partly-applied effect would
	 * leave the two clients further apart than one that did nothing.
	 */
	List<Integer> awaitAnswer(PlayerChoice choice) {
		List<Integer> answer = awaitChoice(choice.kind(), choice.waitPrompt());
		// A stopped controller answers with nothing. That is the game ending, not the two boards
		// disagreeing, and a question that demands an exact count would otherwise report it as one.
		if (cancelled) return List.of();
		List<Integer> local  = new ArrayList<>(answer.size());
		for (int raw : answer) local.add(choice.fromWire().applyAsInt(raw));
		if (!choice.legal().test(local)) {
			mw.reportDesync("opponent answered " + choice.kind() + " with " + answer + ", but "
					+ choice.legalityNote());
			return List.of();
		}
		return local;
	}

	/** Builds a CHOICE carrying one player's answer to a decision the opponent is parked on. */
	static GameAction choiceAction(ChoiceKind kind, List<Integer> indices) {
		return GameAction.of(ActionType.CHOICE, new JSONObject()
				.put("kind", kind.name())
				.put("indices", new JSONArray(indices)));
	}

	/** Builds the CHOICE carrying how the local player's blocker spreads its damage across a party. */
	static GameAction partyDamageAction(Map<Integer, Integer> spread) {
		List<Integer> flat = new ArrayList<>(spread.size() * 2);
		spread.forEach((attacker, amount) -> { flat.add(attacker); flat.add(amount); });
		return choiceAction(ChoiceKind.PARTY_DAMAGE, flat);
	}

	/** Reads {@link #partyDamageAction}'s answer back: attacker slot code → damage, in the order sent. */
	static Map<Integer, Integer> damageSpread(List<Integer> flat) {
		Map<Integer, Integer> out = new LinkedHashMap<>();
		for (int i = 0; i + 1 < flat.size(); i += 2) out.put(flat.get(i), flat.get(i + 1));
		return out;
	}

	/** Whether {@code flat} spreads no more than {@code blockerPower} over members of {@code party}, each named once. */
	private static boolean isLegalSpread(List<Integer> flat, List<Integer> party, int blockerPower) {
		Map<Integer, Integer> spread = damageSpread(flat);
		return flat.size() == spread.size() * 2
				&& party.containsAll(spread.keySet())
				&& spread.values().stream().allMatch(amount -> amount >= 0)
				&& spread.values().stream().mapToLong(Integer::longValue).sum() <= blockerPower;
	}

	/** The opponent settled on an opening hand order; mirror it so hand indices line up. */
	private void applyKeepHand(JSONObject payload) {
		if (!mw.gameState.reorderP2Hand(indices(payload, "order"))) {
			mw.reportDesync("opponent's opening hand order did not match the hand we dealt them");
			return;
		}
		mw.refreshP2HandCountLabel();
		mw.logEntry("[P2] Keeps their hand.");
		mw.noteRemoteHandKept();
	}

	/** The opponent mulliganed: put those cards on the bottom of their deck and redraw. */
	private void applyMulligan(JSONObject payload) {
		if (!mw.gameState.mulliganP2(indices(payload, "bottomOrder"))) {
			mw.reportDesync("opponent's mulligan order did not match the hand we dealt them");
			return;
		}
		mw.refreshP2DeckLabel();
		mw.refreshP2HandCountLabel();
		mw.logEntry("[P2] Takes a mulligan.");
	}

	/**
	 * The opponent's phase advanced. Applying the same transition locally lands on the mirrored
	 * state — same phase and turn, with the players swapped — so a disagreement afterwards is a
	 * desync and is reported as one.
	 */
	private void applyPhaseAdvance(JSONObject payload) {
		String  expectedPhase = payload.optString("phase", "");
		int     expectedTurn  = payload.optInt("turn", -1);
		boolean extraTurn     = payload.optBoolean("extraTurn", false);
		if (mw.gameState.getCurrentPhase() == null) {
			mw.reportDesync("opponent advanced a phase before this client's game had begun");
			return;
		}
		mw.turnPhases().finishEndPhase();

		// An extra turn wraps END to ACTIVE without handing the turn over, so it takes the
		// matching transition here — otherwise this client would think the turn had come back.
		GameState.GamePhase entered = extraTurn
				? mw.gameState.advancePhaseExtraTurn()
				: mw.gameState.advancePhase();
		mw.refreshPhaseTracker();
		if (extraTurn) mw.beginExtraTurn(false);

		if (!entered.name().equals(expectedPhase) || mw.gameState.getTurnNumber() != expectedTurn) {
			mw.reportDesync("phase drift — opponent is in " + expectedPhase + " on turn "
					+ expectedTurn + ", this client reached " + entered.name() + " on turn "
					+ mw.gameState.getTurnNumber());
			return;
		}

		if (mw.gameState.getCurrentPlayer() == GameState.Player.P1) {
			// END wrapped to ACTIVE, so the turn has come back to the local player.
			mw.turnPhases().runP1TurnStart();
		} else {
			enterOpponentPhase(entered);
		}
	}

	/**
	 * Runs the mechanical work for a phase the opponent has just entered. One they sit out (16-037R Babus,
	 * 6-127L Hraesvelgr) is spent here too and does nothing on this client either: their own turn flow asks
	 * at the same point, ahead of the phase's Warp counters and its triggers.
	 */
	private void enterOpponentPhase(GameState.GamePhase phase) {
		switch (phase) {
			case ACTIVE -> mw.turnPhases().runP2ActivePhase();

			case DRAW -> {
				int drawCount = mw.gameState.getTurnNumber() == 1 ? 1 : 2;
				List<CardData> drawn = mw.turnPhases().runP2DrawPhase(drawCount);
				mw.logEntry("[P2] Draw Phase — Drew " + drawn.size() + " card(s)");
				if (drawn.size() < drawCount) mw.playerLoses(false, "P2 milled out — You Win!");
			}

			case MAIN_1 -> {
				mw.logEntry("[P2] Main Phase 1");
				boolean settled = mw.isBoardSettled();
				if (skipsPhase(phase)) {
					mw.sendTurnStartChecksum(settled);
					return;
				}
				mw.processWarpCounters(false);
				mw.sendTurnStartChecksum(settled);
				mw.firePendingMainPhase1(false);
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(false);
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1EachTurn();
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfOppMainPhase1(true);
			}

			case ATTACK -> {
				mw.logEntry("[P2] Attack Phase");
				if (skipsPhase(phase)) return;
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhaseEachTurn(false);
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfOppAttackPhase(false);
				mw.refreshAllP2ForwardSlots();
			}

			case MAIN_2 -> {
				mw.logEntry("[P2] Main Phase 2");
				mw.refreshCombatGlows();   // attack phase over — the exhausted mark comes off
				if (skipsPhase(phase)) return;
				mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase2(false);
			}

			case END -> {
				mw.logEntry("[P2] End Phase");
				mw.turnPhases().runEndPhase(false, () -> mw.p2Turn.resetCastTracking());
			}
		}
	}

	/** Whether the opponent sits out {@code phase}, which they have just entered, spending the mark if so. */
	private boolean skipsPhase(GameState.GamePhase phase) {
		if (!mw.consumePhaseSkip(false, phase)) return false;
		mw.logEntry("[P2] " + phase.displayName + " skipped");
		return true;
	}

	private static List<Integer> indices(JSONObject payload, String key) {
		JSONArray arr = payload.optJSONArray(key);
		if (arr == null) return List.of();
		List<Integer> out = new ArrayList<>(arr.length());
		for (int i = 0; i < arr.length(); i++) out.add(arr.getInt(i));
		return out;
	}

	// ── OpponentController: decision requests ────────────────────────────

	@Override
	public void runTurn() {
		if (cancelled) return;
		// The local client already advanced into the opponent's Active Phase; run its mechanical
		// half so their board activates here too, then wait for them to drive the rest.
		mw.turnPhases().runP2ActivePhase();
		mw.logEntry("[P2] Begins their turn.");
	}

	/**
	 * The block answer the local attack is waiting on, or {@code null} when no attack is pending.
	 *
	 * <p>These are the one place this class holds a continuation. Every other inbound action is
	 * self-contained — it says what happened and this applies it — but a block is the second half
	 * of a question the local board asked, and the combat that follows it cannot proceed until the
	 * answer lands. The request methods park the callback here; {@link #applyBlock} runs it.
	 */
	private Consumer<ForwardTarget> pendingBlock;
	private Consumer<Integer>       pendingPartyBlock;

	/**
	 * A BLOCK that arrived while the attack it answers was still in its declaration's priority round
	 * here, or {@code null}. The defender passes and, with nothing to block with, declines in the
	 * same instant, while this client opens its block step only once its own board has settled — a
	 * poll, an animation or an open dialog later. Kept unread until then, so that the blocker's slot
	 * is looked up on the board it was chosen from.
	 */
	private JSONObject earlyBlock;

	/** Answers the block request just parked with a BLOCK that arrived before it, if one did. */
	private boolean answeredByEarlyBlock() {
		if (earlyBlock == null) return false;
		JSONObject payload = earlyBlock;
		earlyBlock = null;
		applyBlock(payload);
		return true;
	}

	/**
	 * The local attack ended with no block step, as nothing is left attacking. A BLOCK already here
	 * for it means the opponent's board still has an attacker.
	 */
	void onBlockStepSkipped() {
		if (earlyBlock == null) return;
		earlyBlock = null;
		mw.reportDesync("opponent declared a block, but no attacker remains on this client");
	}

	@Override
	public void requestBlocker(int effectiveAttackerPower, ForwardTarget attacker, boolean forcedBlock,
	                           Consumer<ForwardTarget> onChosen) {
		if (cancelled) { onChosen.accept(null); return; }
		pendingBlock = onChosen;
		if (answeredByEarlyBlock()) return;
		mw.logEntry("Waiting for the opponent to declare a blocker...");
		mw.setAwaitingRemoteBlock(true);
	}

	@Override
	public void requestPartyBlocker(List<Integer> attackerIndices, int combinedPower,
	                                boolean forcedBlock, Consumer<Integer> onChosen) {
		// forcedBlock is not sent: the blocking client evaluates the compulsion off its own board,
		// the same way it does for a single attacker.
		if (cancelled) { onChosen.accept(null); return; }
		pendingPartyBlock = onChosen;
		if (answeredByEarlyBlock()) return;
		mw.logEntry("Waiting for the opponent to declare a blocker...");
		mw.setAwaitingRemoteBlock(true);
	}

	/**
	 * The blocker's damage spread across the party, which the remote player chooses as the damage is
	 * dealt. It cannot ride in on the BLOCK: a priority round separates the two, and this client
	 * passes in it only once it has the BLOCK. Both clients work out alike whether there is damage
	 * to spread at all, so this is asked exactly when the far client sends an answer.
	 */
	@Override
	public void requestPartyBlockerDamage(List<Integer> attackerIndices, int blockerPower,
	                                      Consumer<Map<Integer, Integer>> onAssigned) {
		List<Integer> answer = awaitAnswer(PlayerChoice.by(false, ChoiceKind.PARTY_DAMAGE)
				.prompting("Waiting for your opponent to assign their blocker's damage...")
				.legalWhen(flat -> isLegalSpread(flat, attackerIndices, blockerPower),
						"the blocker has " + blockerPower + " to spread across " + attackerIndices + " here"));
		onAssigned.accept(damageSpread(answer));
	}

	@Override
	public void holdPriority(PriorityWindow window, Runnable onPass, Runnable onActed) {
		// Nothing to solicit: a remote player acts inside their own priority window on their own
		// client (MainWindow.opponentPriority waits for it there). This hook exists for the AI,
		// which has no window of its own to act in.
		onPass.run();
	}

	/** What a {@link ChoiceKind#PRIORITY_PASS} carries when its sender acted in the window instead of passing. */
	static final List<Integer> ACTED = List.of(1);

	/**
	 * Blocks until the opponent is done with the priority window they are holding. {@code true} when they
	 * passed; {@code false} when they acted in it, on this player's turn, and this player has priority again.
	 *
	 * <p>Waits in the same loop as any other answer, so inbound actions keep being delivered
	 * while it holds — a Summon cast in response arrives and is applied here before the pass that
	 * releases this wait.
	 */
	boolean awaitPriorityPass() {
		GameAction held = hasDelivered(ChoiceKind.PRIORITY_PASS) ? null : takeHeldPass(ChoiceKind.PRIORITY_PASS);
		return !ACTED.equals(held != null ? indices(held.payload(), "indices")
				: awaitChoice(ChoiceKind.PRIORITY_PASS, "Waiting for your opponent to respond..."));
	}

	/**
	 * Builds a PLAY_CARD for a card the local player is playing.
	 *
	 * <p>Everything travels as an index — hand slot, discard slots, backup slots — because both
	 * clients hold these zones in the same order. The card name rides along only so the
	 * receiver can check the indices still line up before acting on them.
	 */
	static GameAction playCardAction(CardData card, int handIdx, List<Integer> discards,
	                                 List<Integer> backupDulls, Map<Integer, String> backupElements,
	                                 List<ForwardTarget> summonTargets,
	                                 Map<Integer, String> backupBreaks) {
		return playCardAction(card, handIdx, discards, backupDulls, backupElements, summonTargets,
				backupBreaks, null);
	}

	static GameAction playCardAction(CardData card, int handIdx, List<Integer> discards,
	                                 List<Integer> backupDulls, Map<Integer, String> backupElements,
	                                 List<ForwardTarget> summonTargets,
	                                 Map<Integer, String> backupBreaks, AltPayment alt) {
		return playCardAction(card, handIdx, discards, backupDulls, backupElements, summonTargets,
				backupBreaks, alt, null);
	}

	/**
	 * @param alt   what was handed over for an alternate cast, or {@code null} for an ordinary one.
	 *              Its presence is the signal, not its contents: Golbez 17-140S hands nothing over
	 *              and still needs the receiver to know his discount was taken, because that is
	 *              what arms the drawback paying for it.
	 * @param extra what was paid for the card's optional surcharge, or {@code null} when none was.
	 *              A surcharge and an alternate cost are separate offers on separate menu items,
	 *              so at most one of these is ever present — but they are separate fields rather
	 *              than one, because neither is a kind of the other.
	 */
	static GameAction playCardAction(CardData card, int handIdx, List<Integer> discards,
	                                 List<Integer> backupDulls, Map<Integer, String> backupElements,
	                                 List<ForwardTarget> summonTargets,
	                                 Map<Integer, String> backupBreaks, AltPayment alt,
	                                 ExtraPayment extra) {
		JSONObject overrides = new JSONObject();
		backupElements.forEach((slot, element) -> overrides.put(String.valueOf(slot), element));
		// Backups broken for CP as part of this payment (Sherlotta 8-053H). Its own object rather
		// than more entries in backupElements: the same slot can be dulled and broken in one
		// payment, so the two cannot share a key space.
		JSONObject breaks = new JSONObject();
		if (backupBreaks != null)
			backupBreaks.forEach((slot, element) -> breaks.put(String.valueOf(slot), element));
		JSONArray targets = new JSONArray();
		if (summonTargets != null) {
			for (ForwardTarget t : summonTargets) {
				targets.put(new JSONObject()
						.put("p1", t.isP1())
						.put("idx", t.idx())
						.put("zone", t.zone().name()));
			}
		}
		JSONObject payload = new JSONObject()
				.put("handIdx", handIdx)
				.put("card", card.name())
				.put("discards", new JSONArray(discards))
				.put("backups", new JSONArray(backupDulls))
				.put("backupElements", overrides)
				.put("backupBreaks", breaks)
				// A cast Summon chooses its targets before the opponent may respond, so the choice
				// belongs to the caster and travels with the play. Always present, so the receiver
				// can tell "chose nothing" from an older client that never chose at all.
				.put("summonTargets", targets);
		// Absent on an ordinary cast, so its mere presence says "this was an alternate cast" and
		// an empty object stays meaningful.
		if (alt != null) payload.put("alt", encodeAltPayment(alt));
		if (extra != null) payload.put("extra", encodeExtraPayment(extra));
		return GameAction.of(ActionType.PLAY_CARD, payload);
	}

	/**
	 * Builds a BORROWED_PLAY for a card the local player is casting out of a Break Zone or a
	 * Removed From Game zone. Locations and payment are indices, for the reason PLAY_CARD's are;
	 * {@code from} is written from the sender's seat, so "own" means the sender's zone.
	 */
	static GameAction borrowedPlayAction(CardData card, MainWindow.BorrowedSource from,
	                                     List<Integer> discards, List<Integer> backupDulls,
	                                     Map<Integer, String> backupElements,
	                                     Map<Integer, String> backupBreaks, ExtraPayment extra) {
		JSONObject overrides = new JSONObject();
		backupElements.forEach((slot, element) -> overrides.put(String.valueOf(slot), element));
		JSONObject breaks = new JSONObject();
		if (backupBreaks != null)
			backupBreaks.forEach((slot, element) -> breaks.put(String.valueOf(slot), element));
		JSONObject payload = new JSONObject()
				.put("zone", from.zone().name())
				.put("own", from.own())
				.put("idx", from.idx())
				.put("card", card.name())
				.put("discards", new JSONArray(discards))
				.put("backups", new JSONArray(backupDulls))
				.put("backupElements", overrides)
				.put("backupBreaks", breaks);
		if (extra != null) payload.put("extra", encodeExtraPayment(extra));
		return GameAction.of(ActionType.BORROWED_PLAY, payload);
	}

	/**
	 * Packs an optional surcharge's payment for the wire.
	 *
	 * <p>The CP half needs nothing here: a fixed or 《X》 amount is charged through the ordinary
	 * payment dialog, so the Backups and discards covering it are already in the payload above.
	 * What travels is the size of the surcharge and the cards it took out of zones the payload
	 * does not otherwise touch.
	 */
	private static JSONObject encodeExtraPayment(ExtraPayment extra) {
		return new JSONObject()
				.put("type", extra.type().name())
				.put("crystals", extra.crystals())
				.put("x", extra.xValue())
				.put("bzRemovals", new JSONArray(extra.bzRemovals()))
				.put("handDiscards", new JSONArray(extra.handDiscards()));
	}

	/** Unpacks {@link #encodeExtraPayment}, or {@code null} when the type is one this build lacks. */
	private static ExtraPayment decodeExtraPayment(JSONObject extra) {
		ExtraCost.Type type;
		try {
			type = ExtraCost.Type.valueOf(extra.optString("type", ""));
		} catch (IllegalArgumentException e) {
			return null;
		}
		return new ExtraPayment(type, extra.optInt("crystals", 0), extra.optInt("x", 0),
				jsonInts(extra, "bzRemovals"), jsonInts(extra, "handDiscards"));
	}

	/**
	 * Packs an alternate cast's payment for the wire.
	 *
	 * <p>Every index addresses the payer's own zones and so crosses unchanged, the same as the
	 * hand and Backup indices beside it. The dulled and put-into-Break-Zone cards travel as zone
	 * and slot without a side: a card handed over as a cost is always one its own controller had,
	 * so the receiver reads them against the board it holds that player on.
	 */
	private static JSONObject encodeAltPayment(AltPayment alt) {
		return new JSONObject()
				.put("crystals", alt.crystals())
				.put("dull", encodeZoneSlots(alt.dulled()))
				.put("removeBackups", new JSONArray(alt.removeBackups()))
				.put("putToBz", encodeZoneSlots(alt.putToBz()))
				.put("bzRemovals", new JSONArray(alt.bzRemovals()));
	}

	/** {@code targets} as {@code [{ "idx": n, "zone": "FORWARD" }, ...]}, with no side. */
	private static JSONArray encodeZoneSlots(List<ForwardTarget> targets) {
		JSONArray out = new JSONArray();
		for (ForwardTarget t : targets)
			out.put(new JSONObject().put("idx", t.idx()).put("zone", t.zone().name()));
		return out;
	}

	/** Unpacks {@link #encodeAltPayment} against {@code isP1}'s side of this client's board. */
	private static AltPayment decodeAltPayment(JSONObject alt, boolean isP1) {
		return new AltPayment(alt.optInt("crystals", 0),
				decodeZoneSlots(alt, "dull", isP1), jsonInts(alt, "removeBackups"),
				decodeZoneSlots(alt, "putToBz", isP1), jsonInts(alt, "bzRemovals"));
	}

	/** {@link #encodeZoneSlots}'s array under {@code key}, on {@code isP1}'s side; empty when absent. */
	private static List<ForwardTarget> decodeZoneSlots(JSONObject payload, String key, boolean isP1) {
		JSONArray raw = payload.optJSONArray(key);
		if (raw == null) return List.of();
		List<ForwardTarget> out = new ArrayList<>(raw.length());
		for (int i = 0; i < raw.length(); i++) {
			JSONObject t = raw.getJSONObject(i);
			out.add(new ForwardTarget(isP1, t.getInt("idx"), ForwardTarget.CardZone.valueOf(t.getString("zone"))));
		}
		return out;
	}

	/** The integers in {@code payload}'s {@code key} array, or an empty list when it is absent. */
	private static List<Integer> jsonInts(JSONObject payload, String key) {
		JSONArray raw = payload.optJSONArray(key);
		if (raw == null) return List.of();
		List<Integer> out = new ArrayList<>(raw.length());
		for (int i = 0; i < raw.length(); i++) out.add(raw.getInt(i));
		return out;
	}

	/**
	 * Builds an LB_PLAY for a card the local player is playing out of their LB deck.
	 *
	 * <p>Everything travels as an index, as it does for a cast from hand — but the LB deck is
	 * indexed twice over here, once for the card played and once for each card turned face up to
	 * pay for it. Both address the sender's own LB deck, which this client holds as P1's and the
	 * receiver as P2's in the same order, so neither flips.
	 *
	 * <p>The payment set is ordered before it is sent. It arrives as a {@code Set}, whose iteration
	 * order is its own business, and a payload that lists the same payment differently on two runs
	 * is a checksum that fails for no reason.
	 */
	static GameAction lbPlayAction(CardData card, int lbIdx, Set<Integer> paymentIndices,
	                               List<Integer> discards, List<Integer> backupDulls,
	                               Map<Integer, String> backupBreaks) {
		JSONObject breaks = new JSONObject();
		if (backupBreaks != null)
			backupBreaks.forEach((slot, element) -> breaks.put(String.valueOf(slot), element));
		List<Integer> payment = new ArrayList<>(paymentIndices);
		Collections.sort(payment);
		return GameAction.of(ActionType.LB_PLAY, new JSONObject()
				.put("lbIdx", lbIdx)
				.put("card", card.name())
				.put("payment", new JSONArray(payment))
				.put("discards", new JSONArray(discards))
				.put("backups", new JSONArray(backupDulls))
				.put("backupBreaks", breaks));
	}

	/**
	 * Builds an ACTIVATE_ABILITY for an action ability the local player just used.
	 *
	 * <p>{@code at} locates the source as the sender sees it: a zone and a position in it, whether
	 * that zone is the sender's opponent's — the "each player can use this ability" case, since
	 * what the sender holds as their own the receiver holds as their opponent's — and whether it is
	 * the top of a primed stack. The ability travels as its position in the card's
	 * {@code abilityCatalogue}, which both clients build from state they hold alike, with its text
	 * alongside as a check.
	 */
	static GameAction activateAbilityAction(CardData source, AbilitySource at, int abilityIdx,
	                                        ActionAbility ability, AbilityPayment payment) {
		JSONArray bzTargets = new JSONArray();
		for (ForwardTarget t : payment.bzTargets())
			bzTargets.put(new JSONObject().put("idx", t.idx()).put("zone", t.zone().name()));
		JSONObject breaks = new JSONObject();
		payment.backupBreaks().forEach((slot, element) -> breaks.put(String.valueOf(slot), element));
		JSONArray discardCosts = new JSONArray();
		for (List<Integer> pick : payment.discardCostPicks()) discardCosts.put(new JSONArray(pick));
		return GameAction.of(ActionType.ACTIVATE_ABILITY, new JSONObject()
				.put("zone", at.zone().name())
				.put("idx", at.idx())
				.put("opponentsCard", !at.ownerIsP1())
				.put("card", source.name())
				.put("ability", abilityIdx)
				.put("abilityText", ability.effectText())
				.put("discards", new JSONArray(payment.discards()))
				.put("backups", new JSONArray(payment.backupDulls()))
				.put("bzTargets", bzTargets)
				.put("x", payment.xValue())
				.put("sCost", payment.sCostHandIdx())
				.put("backupBreaks", breaks)
				.put("discardCosts", discardCosts)
				.put("counterWaiver", payment.counterWaiver()));
	}

	/**
	 * The opponent activated an action ability. The card it came off is at the same position here,
	 * and the ability is the same position in the same catalogue — both checked against the name
	 * and text they sent before anything is spent, the same guard a cast from hand gets and for
	 * the same reason.
	 */
	private void applyActivateAbility(JSONObject payload) {
		AbilitySource.Zone zone;
		try {
			zone = AbilitySource.Zone.valueOf(payload.optString("zone", ""));
		} catch (IllegalArgumentException e) {
			mw.reportDesync("opponent used an ability from a zone this client does not know");
			return;
		}
		// Written from their seat: their opponent's card is this player's own.
		AbilitySource at = new AbilitySource(zone, payload.optInt("idx", -1),
				!payload.optBoolean("opponentsCard", false)).flipped();
		CardData source = mw.abilitySourceCard(at);
		String expected = payload.optString("card", "");
		if (source == null || !source.name().equals(expected)) {
			mw.reportDesync("opponent used an ability of \"" + expected + "\" in "
					+ (at.ownerIsP1() ? "your " : "their ") + zone
					+ " slot " + at.idx() + ", which holds "
					+ (source == null ? "nothing" : "\"" + source.name() + "\"") + " here");
			return;
		}
		int abilityIdx = payload.optInt("ability", -1);
		List<ActionAbility> abilities = mw.autoAbilityTriggers.abilityCatalogue(source, at.ownerIsP1());
		if (abilityIdx < 0 || abilityIdx >= abilities.size()) {
			mw.reportDesync("opponent used ability " + abilityIdx + " of \"" + source.name()
					+ "\", which offers " + abilities.size() + " here");
			return;
		}
		String expectedText = payload.optString("abilityText", "");
		if (!abilities.get(abilityIdx).effectText().equals(expectedText)) {
			mw.reportDesync("opponent used \"" + source.name() + "\"'s ability \"" + expectedText
					+ "\", but its ability " + abilityIdx + " here is \""
					+ abilities.get(abilityIdx).effectText() + "\"");
			return;
		}

		List<ForwardTarget> bzTargets = new ArrayList<>();
		JSONArray rawBz = payload.optJSONArray("bzTargets");
		if (rawBz != null) {
			for (int i = 0; i < rawBz.length(); i++) {
				JSONObject t = rawBz.getJSONObject(i);
				bzTargets.add(new ForwardTarget(false, t.getInt("idx"),
						ForwardTarget.CardZone.valueOf(t.getString("zone"))));
			}
		}
		Map<Integer, String> breaks = new LinkedHashMap<>();
		JSONObject rawBreaks = payload.optJSONObject("backupBreaks");
		if (rawBreaks != null)
			for (String key : rawBreaks.keySet())
				breaks.put(Integer.valueOf(key), rawBreaks.getString(key));

		List<List<Integer>> discardCosts = new ArrayList<>();
		JSONArray rawDiscardCosts = payload.optJSONArray("discardCosts");
		if (rawDiscardCosts != null)
			for (int i = 0; i < rawDiscardCosts.length(); i++) {
				JSONArray pick = rawDiscardCosts.getJSONArray(i);
				List<Integer> slots = new ArrayList<>(pick.length());
				for (int j = 0; j < pick.length(); j++) slots.add(pick.getInt(j));
				discardCosts.add(slots);
			}

		mw.autoAbilityTriggers.executeRemoteAbilityActivation(abilities.get(abilityIdx), source, at,
				new AbilityPayment(indices(payload, "discards"), indices(payload, "backups"),
						bzTargets, payload.optInt("x", 0), payload.optInt("sCost", -1), breaks,
						discardCosts, payload.optBoolean("counterWaiver", false)));
	}

	/**
	 * Builds a WARP_PLAY for a card the local player is playing from hand into their Warp zone.
	 *
	 * <p>The same payment shape a cast from hand carries, and for the same reasons — every index
	 * addresses a zone both clients hold in the same order. What it leaves out is the arrival:
	 * a Warp play puts no card on the field, and the counters that eventually bring it there are
	 * ticked independently by both clients off a phase transition they already agree on.
	 */
	static GameAction warpPlayAction(CardData card, int handIdx, List<Integer> discards,
	                                 List<Integer> backupDulls, Map<Integer, String> backupElements,
	                                 Map<Integer, String> backupBreaks) {
		JSONObject overrides = new JSONObject();
		if (backupElements != null)
			backupElements.forEach((slot, element) -> overrides.put(String.valueOf(slot), element));
		JSONObject breaks = new JSONObject();
		if (backupBreaks != null)
			backupBreaks.forEach((slot, element) -> breaks.put(String.valueOf(slot), element));
		return GameAction.of(ActionType.WARP_PLAY, new JSONObject()
				.put("handIdx", handIdx)
				.put("card", card.name())
				.put("discards", new JSONArray(discards))
				.put("backups", new JSONArray(backupDulls))
				.put("backupElements", overrides)
				.put("backupBreaks", breaks));
	}

	/**
	 * Builds a PRIME for a Priming the local player has just settled.
	 *
	 * <p>{@code deckBefore} and {@code deckAfter} are the main deck either side of the search and
	 * shuffle. The card that left is found by identity — two copies of a printing are
	 * different cards — and the new order is written as positions in the old one.
	 */
	static GameAction primeAction(CardData primer, int slot, List<Integer> discards,
	                              List<Integer> backupDulls, Map<Integer, String> backupBreaks,
	                              List<CardData> deckBefore, List<CardData> deckAfter) {
		java.util.IdentityHashMap<CardData, Integer> position = new java.util.IdentityHashMap<>();
		for (int i = 0; i < deckBefore.size(); i++) position.put(deckBefore.get(i), i);
		JSONArray order = new JSONArray();
		java.util.Set<Integer> kept = new java.util.HashSet<>();
		for (CardData c : deckAfter) { int i = position.get(c); order.put(i); kept.add(i); }
		int found = -1;
		for (int i = 0; i < deckBefore.size(); i++) if (!kept.contains(i)) { found = i; break; }
		JSONObject breaks = new JSONObject();
		backupBreaks.forEach((broken, element) -> breaks.put(String.valueOf(broken), element));
		JSONObject payload = new JSONObject()
				.put("slot", slot)
				.put("card", primer.name())
				.put("discards", new JSONArray(discards))
				.put("backups", new JSONArray(backupDulls))
				.put("backupBreaks", breaks)
				.put("found", found)
				.put("deck", order);
		if (found >= 0) payload.put("chosen", deckBefore.get(found).name());
		return GameAction.of(ActionType.PRIME, payload);
	}

	/**
	 * Builds an ATTACK for a declaration the local player has just made.
	 *
	 * <p>{@code indices} are slots on the sender's own field, which is the receiver's P2 side; more
	 * than one is a party. Under FORWARD they are slot codes ({@link ForwardTarget#slotCode()}), so a
	 * party can carry Monsters and Backups acting as Forwards, while a Forward's code is just its
	 * index. {@code power} is the sender's effective total and is sent only so the
	 * receiver can cross-check it — it never overrides the receiver's own calculation, because a
	 * disagreement is a desync to report rather than a number to adopt.
	 */
	static GameAction attackAction(ForwardTarget.CardZone zone, List<Integer> indices, int power) {
		return GameAction.of(ActionType.ATTACK, new JSONObject()
				.put("zone", zone.name())
				.put("indices", new JSONArray(indices))
				.put("power", power));
	}

	/**
	 * Builds a BLOCK answering the opponent's attack, sent as the block is declared. A {@code null}
	 * zone declines the block. A party's blocker spreads its damage later, by
	 * {@link #partyDamageAction}.
	 */
	static GameAction blockAction(ForwardTarget.CardZone zone, int idx) {
		JSONObject payload = new JSONObject().put("blocked", zone != null);
		if (zone != null) payload.put("zone", zone.name()).put("idx", idx);
		return GameAction.of(ActionType.BLOCK, payload);
	}

	/** Builds a DISCARD_HAND for hand cards the local player is discarding without payment. */
	static GameAction discardAction(List<Integer> indices) {
		return GameAction.of(ActionType.DISCARD_HAND, new JSONObject()
				.put("indices", new JSONArray(indices)));
	}

	/** Builds an ADVANCE_PHASE for a phase the local player has just entered. */
	static GameAction phaseAdvanceAction(GameState.GamePhase phase, int turn, boolean extraTurn) {
		return GameAction.of(ActionType.ADVANCE_PHASE, new JSONObject()
				.put("phase", phase.name())
				.put("turn", turn)
				.put("extraTurn", extraTurn));
	}
}
