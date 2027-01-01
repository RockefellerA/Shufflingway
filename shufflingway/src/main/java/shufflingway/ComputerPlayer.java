package shufflingway;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import javax.swing.Timer;

import shufflingway.ActionResolverChoose.PickCondition;
import shufflingway.GameContext.AiOwnPick;
import shufflingway.dialog.StackOrderingDialog;

/**
 * AI controller for Player 2 (the computer opponent).
 * Package-private; instantiated by {@link MainWindow} via {@code new ComputerPlayer(this)}.
 *
 * <p>Implements {@link OpponentController}, the seam a networked opponent will also sit behind.
 * The {@code request…} methods answer synchronously — see {@link #requestBlocker}.
 */
class ComputerPlayer implements OpponentController {

	final MainWindow mw;

	ComputerPlayer(MainWindow mw) {
		this.mw = mw;
	}

	private static final int PAUSE_MS = 500;

	/** How long {@link #step} waits before each move; tests shorten it. */
	int pauseMs = PAUSE_MS;

	/**
	 * Debug setting: whether the CPU logs why it plays as it does — why a trick is played, an
	 * attacker held back, an offer declined — beside what it plays. Off, the log records only what a
	 * player across the table would see. Toggled from the Debug menu, which remembers it
	 * ({@link AppSettings#isDebugCpuReasoning}); on only while debug mode is.
	 */
	static volatile boolean showsReasoning = AppSettings.isDebugEnabled() && AppSettings.isDebugCpuReasoning();

	/** {@code why} while {@link #showsReasoning}, else {@code ""}: the explaining half of a log line. */
	static String reasoning(String why) {
		return showsReasoning ? why : "";
	}

	/** Logs {@code line}, which only explains a play, while {@link #showsReasoning}. */
	private void explain(String line) {
		if (showsReasoning) mw.logEntry(line);
	}

	/**
	 * Hand size at which P2 spends its main phase playing cards rather than activating abilities.
	 *
	 * <p>Five is the end-phase hand limit: from here up, a card held past the end of the turn is a
	 * card discarded, so the board is where it is worth more than any ability effect the same CP
	 * would buy.
	 */
	private static final int HAND_PLAY_PREFERRED_AT = 5;

	/**
	 * How many LB cards P2 will play in one turn. A placeholder, and deliberately a cheap one.
	 *
	 * <p>P2 looks at its LB deck first and unconditionally, so with no cap it plays LB cards until
	 * it can no longer raise the CP — dulling every Backup and emptying its hand into a row of
	 * them before considering anything it drew. That is not a judgement it is making; it is the
	 * absence of one, and it only became visible when the LB path started producing plays at all.
	 *
	 * <p>One per turn is a stopgap that keeps the rest of the turn intact, not a strategy. A real
	 * heuristic would weigh an LB card against what the same Backups and discards would buy from
	 * hand, and against holding the LB deck for a turn when the board actually needs it — neither
	 * of which this asks. The cap is not a rule: the human is not limited, and nothing in
	 * {@link PlayerTurnState} records it, because it belongs to this planner rather than to the
	 * game.
	 */
	private static final int MAX_LB_PLAYS_PER_TURN = 1;

	/** LB cards played so far this turn; cleared by {@link #resetTurnAllowances()}. */
	int lbPlaysThisTurn = 0;

	private boolean cancelled = false;

	/** Permanently stops this ComputerPlayer; all pending and future steps become no-ops. */
	@Override
	public void cancel() { cancelled = true; }

	@Override
	public boolean isCpu() { return true; }

	/**
	 * Schedules {@code r} to run after {@link #PAUSE_MS} ms on the EDT, but waits for the board to
	 * settle first — an empty stack, nothing mid-resolution, and no card still arriving on the
	 * field (see {@link MainWindow#isBoardSettled}).
	 */
	void step(Runnable r) {
		Timer t = new Timer(pauseMs, e -> {
			if (cancelled) return;
			if (mw.gameState.isP1GameOver()) return;
			if (!mw.isBoardSettled()) { step(r); return; }
			r.run();
		});
		t.setRepeats(false);
		t.start();
	}

	/**
	 * Clears the allowances this planner gives itself for one turn — currently just the LB play
	 * count. One controller lasts the whole game, so these are cleared here rather than by a fresh
	 * instance, and both Main Phases share {@code doMainPhase}, so an allowance spans the turn
	 * rather than the phase.
	 *
	 * <p>Separate from {@link #runTurn()} so it can be read, and asserted on, without starting a
	 * turn's worth of scheduled work.
	 */
	void resetTurnAllowances() {
		lbPlaysThisTurn = 0;
	}

	/** Entry point: called when P2's ACTIVE phase begins. */
	@Override
	public void runTurn() {
		resetTurnAllowances();
		step(this::doActivePhase);
	}

	// ── Active Phase ─────────────────────────────────────────────────────

	private void doActivePhase() {
		mw.turnPhases().runP2ActivePhase();
		mw.gameState.advancePhase(); // ACTIVE → DRAW
		mw.refreshPhaseTracker();
		step(this::doDrawPhase);
	}

	// ── Draw Phase ───────────────────────────────────────────────────────

	private void doDrawPhase() {
		int drawCount = mw.gameState.getTurnNumber() == 1 ? 1 : 2;
		List<CardData> drawn = mw.turnPhases().runP2DrawPhase(drawCount);
		if (drawn.size() < drawCount && mw.playerLoses(false, "P2 milled out — You Win!")) return;
		mw.logEntry("[P2] Draw Phase — Drew " + drawn.size() + " card(s) (hand: " + mw.gameState.getP2Hand().size() + ")");
		mw.gameState.advancePhase(); // DRAW → MAIN_1
		mw.refreshPhaseTracker();
		mw.logEntry("[P2] Main Phase 1");
		// Asked before the phase's own triggers, because a phase that is skipped is not a phase
		// that began. The AI's half of the check the button-driven flow makes (16-037R Babus).
		if (mw.consumePhaseSkip(false, GameState.GamePhase.MAIN_1)) {
			mw.logEntry("[P2] Main Phase 1 skipped");
			step(this::enterP2AttackPhase);
			return;
		}
		mw.processWarpCounters(false);
		mw.firePendingMainPhase1(false);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(false);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1EachTurn();
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfOppMainPhase1(true);
		step(() -> doMainPhase(this::enterP2AttackPhase));
	}

	/**
	 * MAIN_1 → ATTACK for P2, and everything that follows from it.
	 *
	 * <p>Named rather than inlined as it once was, because two callers reach it now: the ordinary
	 * end of Main Phase 1, and a Main Phase 1 the opponent has taken away (16-037R Babus), which
	 * has to arrive here without having played the phase it skipped.
	 */
	void enterP2AttackPhase() {
		mw.gameState.advancePhase(); // MAIN_1 → ATTACK
		mw.refreshPhaseTracker();
		// Before the phase's own triggers, for the reason given at the Main Phase 1 check above
		// (6-127L Hraesvelgr).
		if (mw.consumePhaseSkip(false, GameState.GamePhase.ATTACK)) {
			mw.logEntry("[P2] Attack Phase skipped");
			enterP2MainPhase2();
			return;
		}
		mw.logEntry("[P2] Attack Phase");
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhaseEachTurn(false);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfOppAttackPhase(false);
		mw.refreshAllP2ForwardSlots();
		// Whether there is anything to attack with is asked once those have resolved: one of them may
		// play a Forward, ready one or give one Haste.
		mw.runWhenBoardSettled(() -> {
			if (cancelled || mw.gameState.isP1GameOver()) return;
			if (p2AttackSlots().isEmpty()) {
				mw.logEntry("[P2] No attackers available — skipping to Main Phase 2");
				enterP2MainPhase2();
				return;
			}
			// Attack Preparation: P2 (turn player) has acted, so P1 holds priority before P2
			// may declare an attacker.
			mw.offerP1AttackPrepPriority(() -> step(() -> doAttackPhase(this::enterP2MainPhase2)));
		});
	}

	/**
	 * ATTACK → MAIN_2 for P2. One copy of what the two attack outcomes each used to spell out, so
	 * the skip check added for 16-037R Babus is made once and cannot drift between them.
	 */
	private void enterP2MainPhase2() {
		mw.gameState.advancePhase(); // ATTACK → MAIN_2
		mw.refreshPhaseTracker();
		mw.refreshCombatGlows();   // attack phase over — the exhausted mark comes off
		mw.logEntry("[P2] Main Phase 2");
		if (mw.consumePhaseSkip(false, GameState.GamePhase.MAIN_2)) {
			mw.logEntry("[P2] Main Phase 2 skipped");
			step(this::doEndPhase);
			return;
		}
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase2(false);
		step(() -> doMainPhase(this::doEndPhase));
	}

	// ── Main Phase (shared for Main 1 and Main 2) ────────────────────────

	/** Plays P2's Main Phase out and runs {@code onDone} as it ends. Package-private for tests. */
	void doMainPhase(Runnable onDone) {
		if (mw.gameState.isP1GameOver()) return;

		// Two plays that go together, the second to break what the first had cancel it: nothing comes between them.
		if (followThrough() || openForLethal()) { step(() -> doMainPhase(onDone)); return; }

		// Try LB plays first
		// One implementation of the LB play, shared with the human's dialog and with a networked
		// opponent's replay. This block used to be a third copy of it, keeping its own payment
		// record by hand and drifting: it never set lastCastPaymentDistinctElements, so a "CP of N
		// or more different Elements" gate read whatever the previous cast had left there.
		P2LbPlan lbPlan = findLbPlayPlan();
		if (lbPlan != null) {
			execute(lbPlan);
			step(() -> doMainPhase(onDone));
			return;
		}

		// Sync any "cast Forwards from BZ" field ability entries before attempting BZ plays.
		mw.syncBzForwardPlayables(false);

		// Try casting a Break-Zone-playable Summon (registered by a "Choose 1 [Element] Summon
		// in your Break Zone" effect) before normal hand plays — the discount makes it
		// strictly better value than discarding-for-CP from a fresh hand cast.
		if (tryP2BzPlay()) { step(() -> doMainPhase(onDone)); return; }

		// Topping a Forward takes no card out of the hand; what it takes off P1's side comes before the casts.
		if (primeIfWorthIt()) { step(() -> doMainPhase(onDone)); return; }

		// A card that plays itself out of the hand for less than casting it comes before either.
		if (tryP2HandAbility(HandUse::playsItself)) { step(() -> doMainPhase(onDone)); return; }

		// With a full hand, a card on the board beats anything an ability would buy: the hand is
		// about to cost cards at the end-phase limit of five, and the CP an ability spends is CP
		// the play needed. So while P2 holds five or more and has something it can cast, the
		// ability sweep is skipped and the play is made instead.
		//
		// Conditional on a play actually being available. A hand of five unaffordable cards is not
		// a reason to do nothing at all, and skipping the sweep outright would leave P2 passing
		// with abilities it could have used.
		P2Plan fullHandPlay = p2PrefersHandPlayOverAbilities() ? findPlayPlan() : null;
		if (fullHandPlay != null) {
			executeP2HandPlay(fullHandPlay);
			step(() -> doMainPhase(onDone));
			return;
		}

		// Try action abilities before committing to a hand play or passing. The resume is built
		// from onDone, not from the continuation below: an activation restarts the main phase, and
		// it has to restart carrying the callback that ends it.
		tryP2ActionAbilities(() -> {
			P2Plan plan = findPlayPlan();
			// Nothing in hand can be cast without breaking a Backup for the CP: a card from elsewhere is a
			// better use of one, since it does not leave the hand a card shorter.
			if ((plan == null || !plan.breaks().isEmpty()) && castFromElsewhereBreakingABackup()) {
				step(() -> doMainPhase(onDone));
				return;
			}
			if (plan == null) {
				if (tryP2HandAbility(HandUse::replacesItself)) { step(() -> doMainPhase(onDone)); return; }
				// Main Phase 2 is over but for this: a readying kept all turn readies a blocker.
				if (mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2 && readyABlockerAsTurnEnds()) {
					step(() -> doMainPhase(onDone));
					return;
				}
				// P2 has no more plays — pass priority to P1, and go on with the phase should P1 act
				mw.p2AutoPass(() -> mw.offerP1MainPhasePriority(onDone, () -> doMainPhase(onDone)));
				return;
			}
			executeP2HandPlay(plan);
			step(() -> doMainPhase(onDone));
		}, () -> doMainPhase(onDone));
	}

	/** What {@code payment} hands over, for the log: "putting 1 of its cards into the Break Zone". */
	private static String handingOver(AltPayment payment) {
		List<String> parts = new ArrayList<>();
		if (payment.crystals() > 0) parts.add("paying " + "《C》".repeat(payment.crystals()));
		if (!payment.dulled().isEmpty()) parts.add("dulling " + payment.dulled().size() + " of its cards");
		if (!payment.putToBz().isEmpty())
			parts.add("putting " + payment.putToBz().size() + " of its cards into the Break Zone");
		if (!payment.removeBackups().isEmpty())
			parts.add("removing " + payment.removeBackups().size() + " of its Backups from the game");
		if (!payment.bzRemovals().isEmpty())
			parts.add("removing " + payment.bzRemovals().size() + " cards in its Break Zone from the game");
		return parts.isEmpty() ? "paying its other cost" : String.join(" and ", parts);
	}

	/** Executes a planned P2 hand-cast: dulls backups, discards for CP, pays cost, plays the card. */
	private void executeP2HandPlay(P2Plan plan) {
		if (plan.discardCast()) {
			// The same payment P1's menu item makes: the discards first, then a cast with no CP.
			CardData card = mw.gameState.getP2Hand().get(plan.cardIdx());
			mw.discardThenCastFree(false, card, plan.cardIdx(), plan.discardIndices());
			return;
		}
		if (plan.altPayment() != null) {
			// MainWindow.executeAltPlay hands the cards over, pays what CP is left and plays the
			// card — the same code a networked opponent's alternate cast replays through.
			CardData card = mw.gameState.getP2Hand().get(plan.cardIdx());
			mw.logEntry("[P2] Plays " + card.name() + " by " + handingOver(plan.altPayment())
					+ (plan.reducedCost() > 0 ? " (cost " + plan.reducedCost() + ")" : ""));
			mw.executeAltPlay(false, card, plan.cardIdx(), plan.altPayment(), plan.discardIndices(), plan.dullBackups(),
					Map.of(), null, false);
			return;
		}
		if (plan.warp()) {
			// executeWarpPlay pays the Warp cost itself — it dulls and discards, banks the CP and
			// clears it — so the ordinary payment step is skipped, and it takes the unadjusted hand
			// index because it shifts that index past its own discards.
			mw.executeWarpPlay(false, mw.gameState.getP2Hand().get(plan.cardIdx()), plan.cardIdx(),
					plan.discardIndices(), plan.dullBackups(), plan.backupElements(), plan.breaks());
			return;
		}
		if (plan.paysBesidesCp()) {
			// MainWindow.executePlay charges the extra cost and breaks Backups for CP, for either player.
			aimedAt(plan.aim(), () -> mw.executePlay(false, mw.gameState.getP2Hand().get(plan.cardIdx()), plan.cardIdx(),
					plan.discardIndices(), plan.dullBackups(), Map.of(), null, false, plan.breaks(), plan.extra()));
			return;
		}
		// What the payment produces, read before the discards leave the hand: the Element of CP
		// each dull and discard contributes, and the Element of the card that contributed it. The
		// same two records executePlay writes for a human cast — 6-074C Cactuar counts the first.
		// The plan's Element is the pool bucket the CP is deposited into, not always the CP made:
		// an off-colour source is booked to the card's own Element, and a generic one can be left
		// blank. Where the source cannot produce the booked Element, it paid its own.
		CardData casting = mw.gameState.getP2Hand().get(plan.cardIdx());
		Set<String> paidCp   = new LinkedHashSet<>();
		Set<String> paidFrom = new LinkedHashSet<>();
		for (int bi : plan.dullBackups()) {
			CardData bk  = mw.p2BackupCards[bi];
			String booked = plan.backupElements().get(bi);
			paidCp.add(booked != null && !booked.isEmpty() && p2BackupProduces(bk, booked, casting)
					? booked : bk.elements()[0]);
			paidFrom.add(bk.elements()[0]);
		}
		for (int di : plan.discardIndices()) {
			CardData d   = mw.gameState.getP2Hand().get(di);
			String booked = plan.discardElements().get(di);
			paidCp.add(booked != null && !booked.isEmpty() && d.containsElement(booked)
					? booked : d.elements()[0]);
			paidFrom.add(d.elements()[0]);
		}
		paidCp.removeIf(e -> e == null || e.isEmpty());
		paidFrom.removeIf(e -> e == null || e.isEmpty());
		List<CardData> dulledForCp    = plan.dullBackups().stream().map(bi -> mw.p2BackupCards[bi]).toList();
		List<CardData> discardedForCp = plan.discardIndices().stream().sorted()
				.map(di -> mw.gameState.getP2Hand().get(di)).toList();

		mw.payP2CostViaBackupsAndDiscards(
				plan.dullBackups(),    plan.backupElements(),
				plan.discardIndices(), plan.discardElements());

		// Adjust source-card hand index for cards removed during discard
		int adjustedIdx = plan.cardIdx();
		for (int di : plan.discardIndices()) if (di < plan.cardIdx()) adjustedIdx--;

		Point handOrigin = mw.handCardOrigin(false, adjustedIdx);
		CardData toPlay = mw.gameState.removeP2FromHand(adjustedIdx);
		mw.refreshP2HandCountLabel();
		if (toPlay == null) return;
		mw.armSummonRecastIfWatched(toPlay, false);
		mw.activeCostReductions(false).removeIf(m -> m.consumeOnUse() && m.matches(toPlay));
		mw.p2Turn.spendNextCastAnyElement(toPlay);

		String[] elems = toPlay.elements();
		boolean freeCast = plan.reducedCost() <= 0;
		if (!freeCast) {
			// The planned cost, not the printed one: the plan raised only what the reductions left.
			int remaining = plan.reducedCost();
			if (elems.length > 1) {
				for (String e : elems) { mw.gameState.spendP2Cp(e, 1); remaining--; }
			}
			for (String e : elems) {
				if (remaining <= 0) break;
				int avail = mw.gameState.getP2CpForElement(e);
				int toSpend = Math.min(remaining, avail);
				if (toSpend > 0) { mw.gameState.spendP2Cp(e, toSpend); remaining -= toSpend; }
			}
			for (String e : elems) mw.gameState.clearP2Cp(e);
		}

		mw.lastCastPaymentElements.clear();
		mw.lastCastActualPaymentElements.clear();
		if (!freeCast && !paidCp.isEmpty()) {
			mw.lastCastPaymentElements.addAll(paidCp);
			mw.lastCastActualPaymentElements.addAll(paidFrom);
		} else if (!freeCast) {
			// Paid wholly out of CP already in the pool, which records no source: the card's own
			// Elements are the most that payment can be said to have included.
			for (String e : elems) if (!e.isEmpty()) { mw.lastCastPaymentElements.add(e); mw.lastCastActualPaymentElements.add(e); }
		}
		mw.lastCastPaymentDistinctElements = mw.lastCastPaymentElements.size();
		mw.lastCastPaymentCard = toPlay;
		// Which cards paid, as executePlay records them: 13-120H Doga counts the Summons discarded.
		mw.lastCastPaymentBackups.clear();
		mw.lastCastPaymentBackups.addAll(dulledForCp);
		mw.lastCastWasPaidByBackupsOnly    = discardedForCp.isEmpty() && !dulledForCp.isEmpty();
		mw.lastCastPaymentDiscardCount     = discardedForCp.size();
		mw.lastCastPaymentDiscardTotalCost = discardedForCp.stream().mapToInt(CardData::cost).sum();
		mw.lastCastPaymentDiscards.clear();
		mw.lastCastPaymentDiscards.addAll(discardedForCp);

		mw.logEntry("[P2] Plays " + toPlay.name()
				+ (freeCast && mw.p2DoublecastFreeSummons ? " (free — Doublecast)"
						: plan.reducedCost() < toPlay.cost() ? " (cost " + plan.reducedCost() + ")" : ""));
		mw.lastCardWasCast = true;
		mw.noteCardCast(toPlay, false);
		// Read ahead of the note, which counts this Summon as the last one cast.
		boolean doublecast = mw.costs.doublecastsFree(toPlay, false);
		if (toPlay.isSummon()) { mw.p2Turn.summonCastThisTurn = true; mw.noteDoublecastSummonCast(false, toPlay); }
		if (toPlay.isForward())      mw.placeFromHandWithAnim(toPlay, false, handOrigin, () -> mw.placeP2CardInForwardZone(toPlay));
		else if (toPlay.isBackup())  mw.placeFromHandWithAnim(toPlay, false, handOrigin, () -> mw.placeP2CardInFirstBackupSlot(toPlay));
		else if (toPlay.isMonster()) mw.placeFromHandWithAnim(toPlay, false, handOrigin, () -> mw.placeP2CardInMonsterZone(toPlay));
		else if (doublecast)         mw.showFreeSummonOnStack(toPlay, false);
		else if (toPlay.isSummon())  mw.showSummonOnStack(toPlay, false);
		mw.lastCardWasCast = false;
	}

	/** Makes {@code play} with the choices of its card made at {@code aim}, unless that is {@code null} or they are aimed already. */
	void aimedAt(CardData aim, Runnable play) {
		boolean aims = aim != null && mw.aiAimedTarget == null;
		if (aims) mw.aiAimedTarget = aim;
		try {
			play.run();
		} finally {
			if (aims) mw.aiAimedTarget = null;
		}
	}

	// ── Attack Phase ─────────────────────────────────────────────────────

	/** Declares P2's next attack, or runs {@code onDone} when it makes none. Package-private for tests. */
	void doAttackPhase(Runnable onDone) {
		if (mw.gameState.isP1GameOver()) return;
		if (mw.attackDeclarationsExhausted(false)) {
			mw.logEntry("[P2] Attack declaration limit reached — ending attack phase.");
			onDone.run();
			return;
		}
		mw.pendingP2AttackerIsMonster = false;
		mw.pendingP2AttackerIsBackup  = false;
		mw.pendingP2AttackerPower     = 0;

		// Allow P2 to use Main-Phase-compatible abilities during the attack-preparation window
		// (attackSubStep == 0) before declaring any attacker.
		if (mw.attackSubStep == 0) {
			Runnable declareAttack = () -> doAttackPhaseInner(onDone);
			tryP2ActionAbilities(declareAttack, () -> doMainPhase(declareAttack));
			return;
		}
		doAttackPhaseInner(onDone);
	}

	/**
	 * Has a Forward of P2's leave the game and come straight back where that is worth it ({@link #worthComingBack}),
	 * as one that has attacked may to clear the way for the next attack, and returns whether one did.
	 */
	private boolean comeStraightBack(Runnable resume) {
		return useOwnAbility((ability, card) -> AbilityTiming.comesStraightBack(ability.effectText(), card.name()) != null, resume);
	}

	private void doAttackPhaseInner(Runnable onDone) {
		if (mw.gameState.isP1GameOver()) return;
		Runnable next = () -> { if (!mw.gameState.isP1GameOver()) step(() -> doAttackPhase(onDone)); };

		// Lethal first. When P1 cannot block every attack it would need to, an attack that loses its
		// battle still wears a blocker down for the next one, so nothing below holds it back.
		ForwardTarget lethal = lethalOpener();
		if (lethal != null) {
			explain("[P2] Goes for lethal: you cannot block every attack");
			declareAttack(lethal, null, next);
			return;
		}

		if (comeStraightBack(() -> doAttackPhase(onDone))) return;

		// Why each Character that could attack is not, logged once, as the phase ends: the loop is
		// re-entered after every attack, and asks again of the board that attack left.
		List<String> heldBack = new ArrayList<>();
		List<Integer> outmatched = new ArrayList<>();
		for (ForwardTarget slot : p2AttackSlots()) {
			CardData card = attackingCard(slot);
			AttackCall call = weighAttack(slot, card);
			if (call.hold() != null) {
				heldBack.add(call.hold());
				outmatched.add(slot.slotCode());
				continue;
			}
			String guard = p2MustAttackWith(mw.autoAbilityTriggers.fieldCardData(slot), card) ? null : keptToBlock(List.of(slot));
			if (guard != null) { heldBack.add(card.name() + ": " + guard); continue; }
			declareAttack(slot, call.aim(), next);
			return;
		}
		List<Integer> party = partyOf(outmatched);
		if (party != null) {
			mw.p2Turn.attackDeclarationsThisTurn++;
			mw.declareP2PartyAttack(party, next);
			return;
		}
		for (String hold : heldBack) explain("[P2] Holds back " + hold);
		onDone.run();
	}

	/** P2's Characters that may attack now, in the order it weighs them: Forwards, then Monsters and Backups acting as Forwards. */
	List<ForwardTarget> p2AttackSlots() {
		List<ForwardTarget> out = new ArrayList<>();
		for (int i = 0; i < mw.p2ForwardStates.size(); i++)
			if (p2ForwardCanAttack(i)) out.add(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
		for (int i = 0; i < mw.p2MonsterStates.size(); i++)
			if (mw.p2MonsterCanAttackAsForward(i)) out.add(new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER));
		for (int i = 0; i < mw.p2BackupCards.length; i++)
			if (mw.p2BackupCanAttackAsForward(i)) out.add(new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP));
		return out;
	}

	/** The card P2 attacks with from {@code slot}. */
	private CardData attackingCard(ForwardTarget slot) { return mw.autoAbilityTriggers.fieldCardData(slot); }

	/**
	 * Declares P2's Character at {@code slot} as a lone attacker, its attack triggers aimed at
	 * {@code aim} when one is set ({@link MainWindow#aiAimedTarget}), and hands P1 the block; {@code next}
	 * runs once the battle is over.
	 */
	void declareAttack(ForwardTarget slot, CardData aim, Runnable next) {
		int i = slot.idx();
		CardData attacker = attackingCard(slot);
		mw.p2Turn.attackDeclarationsThisTurn++;
		switch (slot.zone()) {
			case MONSTER -> {
				int power = mw.p2MonsterForwardPower(i);
				if (!mw.effectiveMonsterHasTrait(false, i, CardData.Trait.BRAVE)) {
					mw.p2MonsterStates.set(i, CardState.DULL);
					mw.animateDullP2Monster(i);
				}
				fireAttackTriggers(attacker, aim);
				mw.pendingP2AttackerIsMonster = true;
				mw.pendingP2AttackerPower     = power;
			}
			case BACKUP -> {
				int power = mw.p2BackupForwardPower(i);
				if (!mw.effectiveBackupHasTrait(false, i, CardData.Trait.BRAVE)) {
					mw.p2BackupStates[i] = CardState.DULL;
					mw.animateDullP2Backup(i, true);
				}
				fireAttackTriggers(attacker, aim);
				mw.pendingP2AttackerIsBackup = true;
				mw.pendingP2AttackerPower    = power;
			}
			default -> {
				CardState before = mw.p2ForwardStates.get(i);
				if (!mw.effectiveP2HasTrait(i, CardData.Trait.BRAVE)) {
					mw.p2ForwardStates.set(i, CardState.DULL);
					mw.animateDullP2Forward(i, null);
					if (before == CardState.ACTIVE)
						mw.autoAbilityTriggers.triggerAutoAbilitiesForBecomesDull(mw.p2ForwardCards.get(i), false);
				}
				fireAttackTriggers(attacker, aim);
			}
		}
		mw.initP1BlockDeclaration(attacker, i, next);
	}

	private void fireAttackTriggers(CardData attacker, CardData aim) {
		mw.recordAttackDeclared(attacker);
		if (aim != null) mw.aiAimedTarget = aim;
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(attacker, false);
	}

	/**
	 * Whether P2 attacks with one of its Characters alone: {@code hold}, why not, or {@code null} to
	 * attack; and {@code aim}, the P1 Forward its attack trigger is to be aimed at, or {@code null}.
	 */
	record AttackCall(String hold, CardData aim) {
		static final AttackCall GO = new AttackCall(null, null);
	}

	/**
	 * Whether P2 should attack with its Character at {@code slot} ({@code card}, the card it attacks
	 * as) — HANDOFF-cpu-backlog.md item 6. Each block P1 could make ({@link MainWindow#p1BlockersAgainst})
	 * is fought out ({@link #holdReason}); one that goes wrong holds the attacker back, unless one of
	 * its attack triggers can be aimed to take that blocker out of the way first — a removal or a
	 * "cannot block" on a P1 Forward its choice reaches — and nothing else goes wrong then. Failing
	 * that, a Forward the trigger is sure to break ({@link #surelyBreaks}), a blocker or not, counts
	 * towards what the attack may lose: it goes ahead when no block takes the dearer cards from P2 in all.
	 * A Character that must attack ({@link #p2MustAttackWith}) attacks whatever it meets.
	 */
	AttackCall weighAttack(ForwardTarget slot, CardData card) {
		if (p2MustAttackWith(mw.autoAbilityTriggers.fieldCardData(slot), card)) return AttackCall.GO;
		weighingAttack = true;
		try {
			Fighter mine = attackingFighter(slot, card);
			List<ForwardTarget> blockers = mw.p1BlockersAgainst(slot);
			String hold = holdReason(slot, card, mine, blockers, null, null, 0);
			if (hold == null) return AttackCall.GO;
			List<AutoAbilityTriggers.TriggeredEffect> triggers = mw.autoAbilityTriggers.attackEffects(card, false);
			for (AutoAbilityTriggers.TriggeredEffect te : triggers) {
				String does = asTheBoardStands(te.effectText(), te.source());
				Removal hit = Removal.of(does);
				if (hit == null && !Removal.deniesBlock(does)) continue;
				for (ForwardTarget b : blockers) {
					if (!choiceReaches(does, te.source(), b, false)) continue;
					boolean leaves = stepsOut(b);
					if (leaves && actsOnReturn(b)) continue;
					if (holdReason(slot, card, mine, blockers, b, leaves ? null : hit, 0) == null)
						return new AttackCall(null, mw.autoAbilityTriggers.fieldCardData(b));
				}
			}
			for (AutoAbilityTriggers.TriggeredEffect te : triggers) {
				String does = asTheBoardStands(te.effectText(), te.source());
				Removal hit = Removal.of(does);
				if (hit == null) continue;
				List<ForwardTarget> dearestFirst = new ArrayList<>(p1Combatants());
				dearestFirst.sort(Comparator.comparingInt(this::costOf).reversed());
				for (ForwardTarget t : dearestFirst)
					if (choiceReaches(does, te.source(), t, false)
							&& holdReason(slot, card, mine, blockers, t, hit, costOf(t)) == null && surelyBreaks(te, hit, t))
						return new AttackCall(null, mw.autoAbilityTriggers.fieldCardData(t));
			}
			return new AttackCall(hold, null);
		} finally {
			weighingAttack = false;
		}
	}

	/** "Choose 1 …. If &lt;a state of the board&gt;, &lt;what it does&gt;." — not "If it …" or "If its …", which ask about the chosen card. */
	private static final Pattern CHOOSES_THEN_ASKS = Pattern.compile(
			"(?is)^(?<choice>choose\\s+1\\s+[^.]*\\.\\s+)If\\s+(?!its?\\b)(?<cond>[^.,]+),\\s+(?<then>.+)$");

	/**
	 * {@code text}, an effect of P2's {@code source}, with the condition on what it does to its choice settled as the
	 * board stands — "choose 1 Forward opponent controls. If you control 4 or more Category XIV Characters, break it."
	 * (30-130S Estinien): without the condition when it is met, empty when it is not, and as printed when there is none
	 * or it is one {@link ActionResolverChoose#boardStateCondition} does not read.
	 */
	private String asTheBoardStands(String text, CardData source) {
		Matcher m = CHOOSES_THEN_ASKS.matcher(text.trim());
		if (!m.matches()) return text;
		DamageInsteadCondition cond = ActionResolverChoose.boardStateCondition(m.group("cond"), source);
		if (cond == null) return text;
		return ActionResolver.insteadConditionMet(new GameContextImpl(mw, false, false), cond) ? m.group("choice") + m.group("then") : "";
	}

	/** A play that keeps the Forward it is for from being broken, or takes it off the field first: "cannot be broken", a return to hand, out of the game. */
	private static final Pattern SAVES_FROM_A_BREAK = Pattern.compile("(?i)\\bcannot\\s+be\\s+(?:broken|chosen)\\b"
			+ "|\\breturn\\s+(?:it|them)\\s+to\\b|\\bremove\\s+(?:it|them)\\s+from\\s+the\\s+game\\b");

	/** The same on the card that makes the play: "Remove Shiva, Lady of Frost from the game. Then, play …" (14-036L). */
	private static final Pattern SAVES_ITSELF_FROM_A_BREAK = Pattern.compile("(?i)\\bcannot\\s+be\\s+(?:broken|chosen)\\b"
			+ "|^(?:return|remove)\\s+(?!it\\b|them\\b|\\d)[^.]+?\\s+(?:to\\s+(?:its|your)\\b|from\\s+the\\s+game\\b)");

	/**
	 * Whether {@code hit}, what P2's attack trigger {@code te} does, is sure to break P1's Forward at {@code t}, as far as
	 * P2 can see: it breaks it as the board stands, nothing of P1's answers its being chosen, and no play P1 is known to
	 * have ({@link #forEachKnownP1Play}) saves it or cancels the trigger. A shield against damage saves it from damage only.
	 */
	private boolean surelyBreaks(AutoAbilityTriggers.TriggeredEffect te, Removal hit, ForwardTarget t) {
		CardData card = mw.autoAbilityTriggers.fieldCardData(t);
		if (card == null || stepsOut(t) || !removalBreaks(hit, t, 0) || answersBeingChosen(card)) return false;
		boolean[] saved = { false };
		forEachKnownP1Play((what, text, source, special, spendsItself) -> {
			if (saved[0] || text == null || spendsItself && source == card) return;
			if (source == card && SAVES_ITSELF_FROM_A_BREAK.matcher(text).find()) { saved[0] = true; return; }
			boolean saves = SAVES_FROM_A_BREAK.matcher(text).find()
					|| hit.kind() != Removal.Kind.BREAK && SAVES_FROM_DAMAGE.matcher(text).find();
			saved[0] = saves && (ALL_YOUR_FORWARDS.matcher(text).find() || choiceReaches(text, source, t, special, true));
		});
		if (saved[0]) return false;
		AutoAbility trigger = mw.effectiveAutoAbilities(te.source()).stream()
				.filter(a -> a.effectText().equals(te.effectText())).findFirst().orElse(null);
		return trigger == null || !p1CouldCancel(new StackEntry(te.source(), null, trigger, false, 0, false, List.of(t),
				false, false, 0, 0));
	}

	/**
	 * Why one of {@code blockers} makes attacking with P2's {@code card} at {@code slot} a mistake, or
	 * {@code null} when none does. Each block is fought with both sides' foreseeable plays
	 * ({@link #foreseenBattle}) and goes wrong when it breaks the attacker and the blocker survives, or
	 * it is a trade that costs P2 the dearer card. Where another card takes a Forward's damage
	 * ({@link #takerOf}), that is the card broken or traded ({@link #atStake}) — the attacker itself, for
	 * a blocker whose damage comes back on it (22-037R Alexander).
	 *
	 * <p>The blocker as it would fight: raised by its own "When … blocks" boost, and hit by the
	 * attacker's "When … is blocked" damage to the blocking Forward — gone, if that breaks it. When
	 * {@code aimed} is set, the attack trigger has reached that one before blocks: it cannot block
	 * when {@code hit} is {@code null} (dulled, "cannot block", or out of the game), and otherwise blocks as {@code hit}
	 * leaves it. {@code taken} is the cost of what the attack takes from P1 whatever the block, set against what P2 loses.
	 */
	private String holdReason(ForwardTarget slot, CardData card, Fighter mine, List<ForwardTarget> blockers,
			ForwardTarget aimed, Removal hit, int taken) {
		List<Removal> onBlocker = new ArrayList<>();
		for (String e : mw.autoAbilityTriggers.isBlockedEffects(card)) {
			Removal r = Removal.ofBlocker(e);
			if (r != null) onBlocker.add(r);
		}
		for (ForwardTarget b : blockers) {
			CardData blocker = mw.autoAbilityTriggers.fieldCardData(b);
			Fighter ours = facing(mine, slot, b), theirs = fighterAt(b, slot);
			if (b.equals(aimed)) {
				if (hit == null) continue;
				Fighter[] left = weakened(theirs, ours, hit);
				theirs = left[0];
				ours   = left[1];
				if (theirs.gone()) continue;
			}
			theirs = withBlockTriggers(theirs, blocker);
			for (Removal r : onBlocker) {
				Fighter[] left = weakened(theirs, ours, r);
				theirs = left[0];
				ours   = left[1];
			}
			if (theirs.gone()) continue;
			Foreseen f = foreseenBattle(new Duel(slot, card, b, blocker), ours, theirs);
			if (f.result()[0]) continue;
			boolean trade = !f.result()[1];
			CardData risked = atStake(slot, ours, b, theirs), yours = atStake(b, theirs, slot, ours);
			if (risked == mw.autoAbilityTriggers.fieldCardData(slot)) risked = card;
			if ((trade || taken > 0) && risked.cost() <= taken + (trade ? yours.cost() : 0)) continue;
			String lost = risked == card ? "it" : risked.name() + (risked == takerCard(slot) ? ", which takes its damage"
					: ", which takes the damage it deals");
			return card.name() + ": " + blocker.name() + (trade
					? " would trade " + (yours == blocker ? "" : yours.name() + " ") + "with " + lost
							+ ", and costs less (" + yours.cost() + " to " + risked.cost() + ")"
					: " would block and break " + lost) + (f.p1Trick() != null ? " with " + f.p1Trick() : "");
		}
		return null;
	}

	/**
	 * P2's Character at {@code slot}, attacking as {@code card}, as it would fight a block: raised by
	 * what its attack brings — its own "When … attacks" boost, "All the Forwards you control gain …"
	 * from any attack trigger on its side ({@link AutoAbilityTriggers#attackEffects}) — and by its own
	 * "When … is blocked" boost. A boost to a chosen Forward is not counted: the choice is the AI's.
	 */
	private Fighter attackingFighter(ForwardTarget slot, CardData card) {
		Fighter f = fighterAt(slot);
		for (AutoAbilityTriggers.TriggeredEffect te : mw.autoAbilityTriggers.attackEffects(card, false)) {
			CombatTrick t = te.source() == card ? CombatTrick.ofSelf(te.effectText(), card.name()) : null;
			if (t == null) {
				CombatTrick all = CombatTrick.of(te.effectText());
				if (all != null && all.subject() == null) t = all;
			}
			if (t != null) f = f.with(t);
		}
		for (String e : mw.autoAbilityTriggers.isBlockedEffects(card)) {
			CombatTrick t = CombatTrick.ofSelf(e, card.name());
			if (t != null) f = f.with(t);
		}
		return f;
	}

	/** {@code f}, the Character {@code card}, raised by its own "When … blocks" boosts. */
	private Fighter withBlockTriggers(Fighter f, CardData card) {
		for (String e : mw.autoAbilityTriggers.blockEffects(card)) {
			CombatTrick t = CombatTrick.ofSelf(e, card.name());
			if (t != null) f = f.with(t);
		}
		return f;
	}

	/**
	 * A battle's outcome once both sides have made the plays they would, {@code [attacker survives,
	 * blocker survives]}, and the trick of P1's that decides it, if one does.
	 */
	private record Foreseen(boolean[] result, String p1Trick) {}

	/**
	 * How the battle {@code b} would end, with P2's attacker as {@code mine} and P1's blocker as
	 * {@code theirs}: P1 plays whichever of its known tricks ({@link #knownP1Tricks}) leaves P2 worst
	 * off, or none, and P2 answers with a play of its own that keeps its attacker alive
	 * ({@link #battlePlays}), if it has one — the only kind {@link #playOwnCombatTrick} and
	 * {@link #answerBattleTrick} make. A removal of P1's that would take the attacker by itself is no
	 * risk of attacking: it could be played as well on a Forward that stayed home.
	 */
	private Foreseen foreseenBattle(Duel b, Fighter mine, Fighter theirs) {
		List<BattlePlay> answers = battlePlays(b);
		List<KnownTrick> threats = new ArrayList<>();
		threats.add(null);
		threats.addAll(knownP1Tricks(b.foe(), b.ours()));
		Foreseen worst = null;
		for (KnownTrick t : threats) {
			if (t != null && t.weaken() != null && mine.weakenedBy(t.weaken()).gone()) continue;
			boolean[] unanswered = clash(mine, theirs, null, t), best = unanswered;
			for (BattlePlay p : answers) {
				boolean[] r = clash(mine, theirs, p, t);
				if (r[0] && score(r) > score(best) && worth(gained(b, mine, theirs, unanswered, r), p.price())) best = r;
			}
			if (worst == null || score(best) < score(worst.result())) worst = new Foreseen(best, t == null ? null : t.what());
		}
		return worst;
	}

	/**
	 * The battle between P2's {@code mine} and P1's {@code theirs} once P2's {@code play} and P1's
	 * {@code trick} (either may be {@code null}) have resolved, boosts before damage and power loss —
	 * the order a battle's plays come in is not foreseen. {@code [mine survives, theirs survives]}; a
	 * Character a play takes off the field fights no battle.
	 */
	private static boolean[] clash(Fighter mine, Fighter theirs, BattlePlay play, KnownTrick trick) {
		if (play != null && play.boost() != null) mine = mine.with(play.boost());
		if (trick != null && trick.boost() != null) theirs = theirs.with(trick.boost());
		if (play != null && play.weaken() != null) {
			Fighter[] left = weakened(theirs, mine, play.weaken());
			theirs = left[0];
			mine   = left[1];
		}
		if (trick != null && trick.weaken() != null) {
			Fighter[] left = weakened(mine, theirs, trick.weaken());
			mine   = left[0];
			theirs = left[1];
		}
		if (play != null && play.leaves()) return new boolean[] { false, !theirs.gone() };
		if (mine.gone() || theirs.gone()) return new boolean[] { !mine.gone(), !theirs.gone() };
		return battle(mine, theirs, play == null ? null : play.boost());
	}

	/** How good {@code r} ({@code [mine survives, theirs survives]}) is for P2: break it and live, bounce, trade, lose. */
	private static int score(boolean[] r) {
		return r[0] ? (r[1] ? 2 : 3) : (r[1] ? 0 : 1);
	}

	/** A play P1 is known to have for a battle: a boost to its blocker, or a removal of P2's attacker. */
	private record KnownTrick(String what, CombatTrick boost, Removal weaken) {}

	/**
	 * The tricks P1 is known to have for a battle between its {@code blocker} and P2's
	 * {@code attacker} (decision of 2026-11-15): the action abilities on P1's field, which are face up,
	 * and the Summons in its hand it has revealed ({@link MainWindow#shownInHand}) — never a card P2
	 * has not seen. Each is a boost ({@link CombatTrick}) whose choice reaches the blocker, or a
	 * removal ({@link Removal}) whose choice reaches the attacker ({@code null}: none asked), that P1
	 * may play now and could pay for: its hand's Elements are hidden, so only the CP its active
	 * Backups and two per discard could raise is counted.
	 */
	private List<KnownTrick> knownP1Tricks(ForwardTarget blocker, ForwardTarget attacker) {
		List<KnownTrick> out = new ArrayList<>();
		CardData blocking = mw.autoAbilityTriggers.fieldCardData(blocker);
		forEachKnownP1Play((what, text, source, special, spendsItself) -> {
			// Gone to pay for it, the blocker has no battle left for its play to win.
			if (!spendsItself || source != blocking) addKnownTrick(out, what, text, source, special, blocker, attacker);
		});
		return out;
	}

	/** One play P1 is known to have: what to call it, its effect, the card that makes it, whether it is a special ability, and whether its cost takes that card off the field. */
	private interface KnownPlayVisitor { void visit(String what, String text, CardData source, boolean special, boolean spendsItself); }

	/**
	 * Visits every play P1 is known to have now, as {@link #knownP1Tricks} reads them: the action
	 * abilities on its field that it could use and pay for, and the Summons it has revealed in hand
	 * ({@link MainWindow#shownInHand}) that it could cast and pay for — never a card P2 has not seen.
	 */
	private void forEachKnownP1Play(KnownPlayVisitor visitor) {
		int hand = mw.gameState.getP1Hand().size();
		if (!mw.p1CastLimitReached() && !mw.summonCastingBanned(true))
			for (CardData c : mw.shownInHand(true)) {
				if (!c.isSummon() || mw.summonCastBlocked(c, true) || !mw.castRestrictionMet(c, true)) continue;
				if (p1CouldPay(mw.castCostFor(c, true), hand - 1)) visitor.visit(c.name(), c.summonEffect(), c, false, false);
			}
		forEachFieldAbility(true, (slot, card, ability) -> {
			if (p1CouldPay(ability.cpCost().size(), hand))
				visitor.visit(card.name() + "'s ability", ability.effectText(), card, ability.isSpecial(),
						costSpendsSource(ability, card));
		});
	}

	private void addKnownTrick(List<KnownTrick> out, String what, String text, CardData source, boolean special,
			ForwardTarget blocker, ForwardTarget attacker) {
		CombatTrick boost = trickOn(text, blocker);
		if (boost != null && trickReaches(text, boost, source, blocker, attacker, special, true)) {
			out.add(new KnownTrick(what, boost, null));
			return;
		}
		Removal weaken = attacker == null ? null : Removal.of(text);
		if (weaken != null && choiceReaches(text, source, attacker, special, true)) out.add(new KnownTrick(what, null, weaken));
		// Kimahri 20-073C taking the damage for the blocker, where he outlasts it.
		ForwardTarget slot = AbilityTiming.movesDamageOnto(text, source.name()) == AbilityTiming.Taker.ITSELF ? mw.findFieldSlot(source, true) : null;
		if (slot == null || slot.equals(blocker) || slot.zone() != ForwardTarget.CardZone.FORWARD || !takerOf(blocker).equals(blocker)
				|| !choiceReaches("Choose 1 Forward you control. Activate it.", source, blocker, special, true)) return;
		Fighter taker = aloneAt(slot), dealer = attacker == null ? null : fighterAt(attacker);
		if (dealer == null || !taker.falls(dealer.power(), dealer.touch().breaksWhatItHits()))
			out.add(new KnownTrick(what, CombatTrick.movedOnto(taker), null));
	}

	/** Whether P1 could raise {@code cp} CP: one per active Backup, two per card of the {@code discardable} it could discard. */
	private boolean p1CouldPay(int cp, int discardable) {
		CardData[] row = mw.cpPayableBackupCards(true);
		int backups = 0;
		for (int i = 0; i < row.length; i++) if (row[i] != null && mw.p1BackupStates[i] == CardState.ACTIVE) backups++;
		return backups + 2 * Math.max(0, discardable) >= cp;
	}

	/**
	 * A party P2 attacks with, from the Characters it holds back alone because a block beats them
	 * ({@code outmatched}, slot codes) — or {@code null}. Pairs before triples, the strongest first:
	 * the first that may form a party, that has no member P2 keeps home ({@link #keptToBlock}), and
	 * that no block of P1's goes wrong for ({@link #partyLossReason}).
	 */
	private List<Integer> partyOf(List<Integer> outmatched) {
		List<List<Integer>> parties = new ArrayList<>();
		int n = outmatched.size();
		for (int a = 0; a < n; a++)
			for (int b = a + 1; b < n; b++) {
				parties.add(List.of(outmatched.get(a), outmatched.get(b)));
				for (int c = b + 1; c < n; c++) parties.add(List.of(outmatched.get(a), outmatched.get(b), outmatched.get(c)));
			}
		parties.sort(Comparator.comparingInt((List<Integer> p) -> p.size()).thenComparingInt(p -> -mw.partyPower(false, p)));
		for (List<Integer> p : parties) {
			if (!mw.canFormValidParty(false, p) || partyLossReason(p) != null) continue;
			if (keptToBlock(p.stream().map(code -> mw.partyMember(false, code)).toList()) != null) continue;
			return p;
		}
		return null;
	}

	/**
	 * Why a block on P2's party at slot codes {@code codes} goes wrong for it, or {@code null} when
	 * none does: for each P1 Character that could block it ({@link MainWindow#p1BlockersAgainstParty}),
	 * as it stands and as each known boost of P1's would raise it ({@link #knownP1Tricks}), the spread
	 * of its damage that hurts P2 most ({@link CombatMath#partyLoss}), with the party's own blow where the
	 * blocker turns it back on a card of P2's. P2's own tricks are not counted: it plays none in a
	 * party's battle ({@link #ownDuel}).
	 */
	String partyLossReason(List<Integer> codes) {
		List<Fighter> members = new ArrayList<>();
		List<ForwardTarget> slots = codes.stream().map(code -> mw.partyMember(false, code)).toList();
		for (ForwardTarget t : slots) members.add(attackingFighter(t, attackingCard(t)));
		// What the blocker's damage can break: each member that takes its own, and once each, whoever
		// takes the others' — a member or not.
		List<CardData> cards = new ArrayList<>();
		List<CombatMath.Breakable> breakable = new ArrayList<>();
		List<ForwardTarget> takers = slots.stream().map(this::takerOf).filter(t -> !t.isP1()).distinct().toList();
		for (ForwardTarget taker : takers) {
			int m = slots.indexOf(taker);
			CardData c = m >= 0 ? attackingCard(taker) : mw.autoAbilityTriggers.fieldCardData(taker);
			cards.add(c);
			breakable.add(new CombatMath.Breakable((m >= 0 ? members.get(m) : aloneAt(taker)).coveredBy(null), c.cost(), m));
		}
		for (ForwardTarget b : mw.p1BlockersAgainstParty(codes)) {
			CardData blocker = mw.autoAbilityTriggers.fieldCardData(b);
			Fighter base = withBlockTriggers(fighterAt(b), blocker);
			List<Fighter> raised = new ArrayList<>(List.of(base));
			for (KnownTrick t : knownP1Tricks(b, null)) if (t.boost() != null) raised.add(base.with(t.boost()));
			ForwardTarget back = takerOf(b);
			int returnedTo = back.isP1() ? -1 : takers.indexOf(back);
			List<CardData> atRisk = new ArrayList<>(cards);
			List<CombatMath.Breakable> all = new ArrayList<>(breakable);
			if (!back.isP1() && returnedTo < 0) {
				returnedTo = all.size();
				int m = slots.indexOf(back);
				CardData c = m >= 0 ? attackingCard(back) : mw.autoAbilityTriggers.fieldCardData(back);
				atRisk.add(c);
				all.add(new CombatMath.Breakable((m >= 0 ? members.get(m) : aloneAt(back)).coveredBy(null), c.cost(), m, false));
			}
			int blockerCost = (back.isP1() ? takerCard(b) : blocker).cost();
			for (Fighter theirs : raised) {
				CombatMath.PartyLoss loss = CombatMath.partyLoss(members, all, theirs, blockerCost, returnedTo);
				if (loss == null) continue;
				String names = loss.broken().stream().map(i -> atRisk.get(i).name()).collect(Collectors.joining(" and "));
				return blocker.name() + " would break " + names + (loss.blockerSurvives() ? " and survive" : ", which cost more");
			}
		}
		return null;
	}

	/**
	 * P2's Character to attack with next when its attacks force lethal — {@link CPUOptional#LOSING_DAMAGE}
	 * on P1 through every way P1 could block them ({@link CombatMath#lethalOpener}) — or {@code null}.
	 * The chip-damage plan (decision of 2026-11-15): an attack a blocker beats can be part of it, since
	 * P1 short of hits to spare must block, and the damage left on the blocker lets a later attacker
	 * break it. Read from the board with each side's triggered boosts; tricks are not in the search.
	 */
	private ForwardTarget lethalOpener() { return lethalOpener(null); }

	/** {@link #lethalOpener()} with P2's dull Forward at {@code readied} active as well ({@code null}: none). */
	private ForwardTarget lethalOpener(ForwardTarget readied) { return lethalOpener(readied, Set.of()); }

	/** {@link #lethalOpener(ForwardTarget)} with the cards at {@code held}, of either side, dull. */
	private ForwardTarget lethalOpener(ForwardTarget readied, Set<ForwardTarget> held) {
		if (mw.cannotLoseTheGame(true)) return null;
		int hits = CPUOptional.LOSING_DAMAGE - mw.gameState.getP1DamageZone().size();
		List<ForwardTarget> slots = new ArrayList<>(p2AttackSlots());
		if (readied != null && !slots.contains(readied)) slots.add(readied);
		slots.removeAll(held);
		if (slots.size() < hits) return null;
		List<ForwardTarget> blockers = new ArrayList<>();
		List<List<ForwardTarget>> legal = new ArrayList<>();
		for (ForwardTarget s : slots) {
			List<ForwardTarget> l = mw.p1BlockersAgainst(s).stream().filter(b -> !held.contains(b)).toList();
			legal.add(l);
			for (ForwardTarget b : l) if (!blockers.contains(b)) blockers.add(b);
		}
		int[] cover = addStandIns(blockers);
		boolean[][] canBlock = new boolean[slots.size()][blockers.size()];
		for (int a = 0; a < slots.size(); a++)
			for (int b = 0; b < blockers.size(); b++) canBlock[a][b] = legal.get(a).contains(blockers.get(b));
		List<Fighter> attackers = new ArrayList<>();
		for (ForwardTarget s : slots) attackers.add(attackingFighter(s, attackingCard(s)));
		List<Fighter> defenders = new ArrayList<>();
		for (ForwardTarget b : blockers) {
			Fighter f = withBlockTriggers(aloneAt(b), mw.autoAbilityTriggers.fieldCardData(b));
			// A one-shot "the next damage dealt to it is dealt to [X] instead" spares it one battle.
			DamageResolver.DamageRoute route = mw.damageResolver.routeDamage(b, null);
			defenders.add(route.spent().isEmpty() || !route.moved() ? f : f.turnedOnto(aloneAt(route.on())));
		}
		int a = CombatMath.lethalOpener(attackers, defenders, canBlock, cover, hits);
		return a < 0 ? null : slots.get(a);
	}

	/**
	 * For each of {@code blockers}, the index among them of the Forward that takes its damage for it
	 * as long as it stands ({@link MainWindow#damageRedirectStandIn}), or {@code -1}. One that is not
	 * among them — dull, say, which stops no one taking damage — is added at the end.
	 */
	private int[] addStandIns(List<ForwardTarget> blockers) {
		int n = blockers.size();
		int[] cover = new int[2 * n];
		Arrays.fill(cover, -1);
		for (int b = 0; b < n; b++) {
			ForwardTarget t = blockers.get(b);
			CardData standIn = mw.damageRedirectStandIn(mw.autoAbilityTriggers.fieldCardData(t), t.isP1());
			if (standIn == null) continue;
			ForwardTarget slot = mw.findFieldSlot(standIn, t.isP1());
			if (!blockers.contains(slot)) blockers.add(slot);
			cover[b] = blockers.indexOf(slot);
		}
		return cover;
	}

	/**
	 * Why P2 keeps the Forwards among {@code leaving} home to block on P1's turn — or {@code null}.
	 * Only to stay alive (decision of 2026-11-15): when, with them dull from attacking, P1's Forwards
	 * could force lethal on P2 next turn ({@link #p1ForcesLethalNextTurn}) and could not with them
	 * home. A Brave attacker stays active, and a Monster or Backup acting as a Forward is one no longer
	 * by then, so neither is kept.
	 */
	private String keptToBlock(List<ForwardTarget> leaving) {
		List<CardData> away = new ArrayList<>();
		for (ForwardTarget t : leaving)
			if (t.zone() == ForwardTarget.CardZone.FORWARD && !mw.effectiveP2HasTrait(t.idx(), CardData.Trait.BRAVE))
				away.add(mw.p2ForwardCards.get(t.idx()));
		if (!opensLethal(away, null, 0)) return null;
		return "kept to block on your turn, when your Forwards could otherwise force 7 damage";
	}

	/**
	 * Whether P1's Forwards could force lethal on P2 next turn with P2's Forwards {@code away} dull,
	 * {@code damage} more points of damage taken and {@code arriving} on P2's field to block ({@code null}:
	 * nothing arrives), and could not as things stand.
	 */
	private boolean opensLethal(List<CardData> away, CardData arriving, int damage) {
		return (!away.isEmpty() || damage > 0) && p1ForcesLethalNextTurn(away, arriving, damage) && !p1ForcesLethalNextTurn(List.of());
	}

	/**
	 * Whether P1's Forwards, attacking on its next turn, could force lethal on P2 through the Forwards
	 * P2 would have active to block them — those active now, but for {@code away} — however P2 blocks
	 * ({@link CombatMath#lethalOpener}). Every P1 Forward attacks but one Frozen dull (it stays dull
	 * through P1's Active Phase) or barred from attacking; the damage on both sides is gone by then. A
	 * Forward P1 has yet to play, and every trick, is not foreseen.
	 */
	boolean p1ForcesLethalNextTurn(Collection<CardData> away) { return p1ForcesLethalNextTurn(away, null, 0); }

	/**
	 * {@link #p1ForcesLethalNextTurn(Collection)}, with P1's Forwards among {@code away} not attacking, once P2 has
	 * taken {@code damage} more points of damage and has cast {@code arriving}, which blocks with its printed power
	 * if it is a Forward ({@code null}: nothing).
	 */
	private boolean p1ForcesLethalNextTurn(Collection<CardData> away, CardData arriving, int damage) {
		if (mw.cannotLoseTheGame(false)) return false;
		int hits = CPUOptional.LOSING_DAMAGE - mw.gameState.getP2DamageZone().size() - damage;
		if (hits <= 0) return true;
		List<ForwardTarget> attackers = new ArrayList<>();
		for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
			CardData c = mw.p1ForwardCards.get(i);
			if (mw.barredFromAttackingPastThisTurn(c, true) || away.contains(c)) continue;
			if (mw.p1ForwardStates.get(i) != CardState.ACTIVE && Boolean.TRUE.equals(mw.p1ForwardFrozen.get(i))) continue;
			attackers.add(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
		}
		if (attackers.size() < hits) return false;
		List<ForwardTarget> blockers = new ArrayList<>();
		for (int i = 0; i < mw.p2ForwardCards.size(); i++)
			if (mw.p2ForwardStates.get(i) == CardState.ACTIVE && !isKept(new ArrayList<>(away), mw.p2ForwardCards.get(i)))
				blockers.add(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
		int home = blockers.size();
		int[] cover = addStandIns(blockers);
		boolean another = arriving != null && arriving.isForward();
		int last = blockers.size();
		boolean[][] canBlock = new boolean[attackers.size()][another ? last + 1 : last];
		for (int a = 0; a < attackers.size(); a++) {
			List<ForwardTarget> legal = blockCandidates(attackers.get(a));
			for (int b = 0; b < home; b++) canBlock[a][b] = legal.contains(blockers.get(b));
			if (another) canBlock[a][last] = !unblockable(attackers.get(a)) && !barredFromBlocking(attackers.get(a), arriving.cost(), arriving.power());
		}
		List<Fighter> af = new ArrayList<>(), bf = new ArrayList<>();
		for (ForwardTarget t : attackers) {
			CardData standIn = mw.damageRedirectStandIn(mw.p1ForwardCards.get(t.idx()), true);
			af.add(fresh(aloneAt(t)).coveredBy(standIn == null ? null : fresh(aloneAt(mw.findFieldSlot(standIn, true)))));
		}
		for (ForwardTarget t : blockers) bf.add(fresh(withBlockTriggers(aloneAt(t), mw.p2ForwardCards.get(t.idx()))));
		if (another) {
			bf.add(printed(arriving));
			cover = Arrays.copyOf(cover, last + 1);
			cover[last] = -1;
		}
		return CombatMath.lethalOpener(af, bf, canBlock, cover, hits) >= 0;
	}

	/** {@code f} as it will stand next turn: the damage on it gone with the end of this one. */
	private static Fighter fresh(Fighter f) {
		return new Fighter(f.power(), 0, f.firstStrike(), f.shielded(), f.touch());
	}

	/** {@code card}, a Forward not yet on the field, as it is printed. */
	private Fighter printed(CardData card) {
		return new Fighter(card.power(), 0, card.hasTrait(CardData.Trait.FIRST_STRIKE), card.hasTrait(CardData.Trait.CANNOT_BE_BROKEN),
				new Touch(mw.damageResolver.breaksWhatItDamages(card), mw.damageResolver.breaksItsDamager(card), false,
						MainWindow.STANDS_AGAINST_TOUCH.stream().anyMatch(card::hasTrait)));
	}

	/**
	 * Whether P2's Character {@code base}, attacking as {@code card}, is compelled to attack this
	 * turn: told to this turn ({@link MainWindow#p2MustAttack}), or bound once per turn — granted
	 * (Roche 29-076H), printed on it (Berserker, Umaro, Reddas), or field-wide (Layle 16-083H, Jack
	 * Garland 24-079L) — and yet to attack. The P2 half of {@link MainWindow#p1ForwardCompelledToAttackIdx}.
	 */
	private boolean p2MustAttackWith(CardData base, CardData card) {
		if (mw.p2MustAttack.contains(base)) return true;
		boolean oncePerTurn = mw.forwardsMustAttack(false)
				|| mw.permanentMustAttackOncePerTurn.contains(base)
				|| mw.selfMustAttackOncePerTurn(base);
		return oncePerTurn && mw.attacksMadeThisTurn.getOrDefault(card, 0) == 0;
	}

	// ── End Phase ────────────────────────────────────────────────────────

	void doEndPhase() {
		mw.gameState.advancePhase(); // MAIN_2 → END
		mw.refreshPhaseTracker();
		mw.logEntry("[P2] End Phase");
		mw.turnPhases().runEndPhase(false, () -> {
			if (cancelled || mw.gameState.isP1GameOver()) return;
			discardToHandLimit();
			step(() -> {
				// P2's turn is over — refresh their cast allowance for the turn now beginning, the
				// mirror of what MainWindow's End Phase does for P1.
				mw.p2Turn.resetCastTracking();
				if (mw.p2ExtraTurnThenLose) {
					mw.gameState.advancePhaseExtraTurn(); // END → ACTIVE, still P2's
					mw.refreshPhaseTracker();
					mw.beginExtraTurn(false);
					runTurn();
					return;
				}
				mw.gameState.advancePhase(); // END → ACTIVE (switches to P1, increments turn)
				mw.refreshPhaseTracker();
				step(() -> mw.turnPhases().runP1TurnStart());  // expects phase == ACTIVE
			});
		});
	}

	/** Discards P2 down to five cards, once its end-of-turn abilities have resolved: one of them may draw. */
	private void discardToHandLimit() {
		List<CardData> hand = mw.gameState.getP2Hand();
		HeldCard held = heldBackAttack();
		while (hand.size() > 5) {
			// The held Back Attack Character is kept for P1's turn, not thrown away for the hand limit.
			List<CardData> pool = new ArrayList<>(hand);
			if (held != null && pool.size() > 1) pool.removeIf(c -> c == held.card());
			CardData worst = pool.get(pickWorstHandCard(pool));
			int idx = 0;
			while (hand.get(idx) != worst) idx++;   // by identity: two copies of a printing are two cards
			CardData d = mw.gameState.discardP2FromHand(idx);
			if (d != null) mw.logEntry("[P2] End Phase — discards " + d.name());
		}
		mw.refreshP2BreakLabel();
		mw.refreshP2HandCountLabel();
	}


	// ── Helpers ──────────────────────────────────────────────────────────

	/**
	 * Whether P2 would rather spend this main phase playing a card than activating an ability.
	 *
	 * <p>True from {@link #HAND_PLAY_PREFERRED_AT} cards in hand up. The caller still has to find
	 * a play it can afford — this says which it prefers, not that one exists.
	 */
	boolean p2PrefersHandPlayOverAbilities() {
		return mw.gameState.getP2Hand().size() >= HAND_PLAY_PREFERRED_AT;
	}

	private boolean p2ForwardCanAttack(int idx) {
		return mw.p2ForwardStates.get(idx) == CardState.ACTIVE && p2ForwardCouldAttackOnceActive(idx);
	}

	/** Everything {@link #p2ForwardCanAttack} asks but that the Forward is active: what readying a dull one leaves to ask. */
	private boolean p2ForwardCouldAttackOnceActive(int idx) {
		CardData fwd = mw.p2ForwardCards.get(idx);
		if (mw.barredFromAttacking(fwd, false)) return false;
		if (!mw.hasAttackRemaining(mw.p2ForwardCards.get(idx))) return false;
		return mw.effectiveP2HasTrait(idx, CardData.Trait.HASTE)
			|| mw.p2ForwardPlayedOnTurn.get(idx) != mw.gameState.getTurnNumber();
	}

	/**
	 * Whether P2's {@code c} would meet one of its Characters under the uniqueness rule, on the field
	 * or arriving from Warp ({@link MainWindow#clashesOnFieldOrFromWarp}), so casting, playing or
	 * warping it in ends with both in the Break Zone.
	 */
	private boolean clashes(CardData c) {
		return !c.multicard() && mw.clashesOnFieldOrFromWarp(c, false);
	}

	/**
	 * The order P2 discards hand cards in to pay CP: a dead copy first — a Character {@link #clashes}
	 * names, which could only enter to take a Character of P2's down with it, worth nothing to P2 but
	 * its CP — then the cheapest.
	 */
	private Comparator<Integer> discardOrder(List<CardData> hand) {
		return Comparator.comparing((Integer i) -> !deadCopy(hand.get(i))).thenComparingInt(i -> hand.get(i).cost());
	}

	/** Whether {@code c} is a Character {@link #clashes} names: one P2 could not bring in without losing it. */
	private boolean deadCopy(CardData c) {
		return (c.isForward() || c.isBackup() || c.isMonster()) && clashes(c);
	}

	int pickWorstHandCard(List<CardData> hand) { return MainWindow.pickWorstHandCard0(hand); }

	/**
	 * Finds the best card P2 can play from hand, along with the minimum
	 * discards needed to afford it.
	 *
	 * @return {@code int[]} where {@code [0]} is the hand index of the card to
	 *         play and {@code [1..n]} are hand indices to discard first (sorted
	 *         ascending), or {@code null} if nothing is playable.
	 */
	/** Returns [castIdx, payment…] if any unspent LB card is affordable, else null. */
	/**
	 * P2's chosen LB play: which card to play, which face-down LB cards to turn face up paying its
	 * LB cost, and the Backups and hand cards that raise its CP cost — {@code breaks} among the Backups put
	 * into the Break Zone for it, slot to the Element each makes.
	 */
	record P2LbPlan(int castIdx, List<Integer> payment,
			List<Integer> dullBackups, List<Integer> discardIndices, Map<Integer, String> breaks) {}

	private void execute(P2LbPlan plan) {
		CardData card = mw.gameState.getP2LbDeck().get(plan.castIdx());
		mw.logEntry("[P2] Plays LB \"" + card.name() + "\"");
		lbPlaysThisTurn++;
		mw.executeLbPlay(false, card, plan.castIdx(), Set.copyOf(plan.payment()), plan.discardIndices(), plan.dullBackups(),
				plan.breaks());
	}

	/**
	 * P2's LB play, or null when nothing in the LB deck can be played.
	 *
	 * <p>The CP cost is raised the way every other P2 play raises one — through
	 * {@link #p2PlanPayment}, which dulls Backups and discards for CP. It used to be tested
	 * against banked CP alone:
	 *
	 * <pre>if (mw.gameState.getP2CpForElement(element) &lt; card.cost()) continue;</pre>
	 *
	 * <p>which no LB card could ever pass. P2 banks no standing CP — it generates CP only while
	 * paying for a play it has already chosen, and spends and clears it in the same step — so the
	 * pool is empty every time, and this is the first thing the main phase looks at. That, and not
	 * anything about the LB deck, is why P2 never played an LB card.
	 *
	 * <p>Printed cost rather than an effective one, which is what {@link #findPlayPlan} passes for
	 * a hand cast too. P2 ignoring its own cost reductions is a standing simplification of this
	 * planner; making the LB path alone honour them would make P2 play LB cards under discounts it
	 * would not use on anything else.
	 */
	P2LbPlan findLbPlayPlan() {
		return findLbPlayPlan(false);
	}

	/** {@link #findLbPlayPlan()}, or with {@code breaking} the one P2 can pay for by breaking a Backup for CP ({@link #planBreakingForCp}). */
	private P2LbPlan findLbPlayPlan(boolean breaking) {
		// This planner's own allowance, not a rule — see MAX_LB_PLAYS_PER_TURN. Asked before any
		// of the rules below, because once it is spent none of them can change the answer.
		if (lbPlaysThisTurn >= MAX_LB_PLAYS_PER_TURN) return null;
		// An LB card is cast, so a cast limit binds it — "you can only cast 2 cards per turn", and
		// the effects that forbid casting outright. Checked here as findPlayPlan checks it for a
		// hand cast. It was missing while no LB play could happen at all; it matters now that one
		// can.
		if (mw.p2CastLimitReached()) return null;
		List<CardData> lbDeck = mw.gameState.getP2LbDeck();
		for (int i = 0; i < lbDeck.size(); i++) {
			if (mw.p2SpentLbIndices.contains(i)) continue;
			CardData card = lbDeck.get(i);
			if (card.isSummon()) continue; // skip summons — no simple board placement
			if (clashes(card)) continue;
			if (mw.isP2LightDarkConflict(card)) continue;
			if (card.isBackup() && !mw.p2HasAvailableBackupSlot()) continue;
			if (!mw.castRestrictionMet(card, false) || regretsEntering(card)) continue;
			// Face-down LB cards available to pay the LB cost, this one excluded.
			List<Integer> available = new ArrayList<>();
			for (int j = 0; j < lbDeck.size(); j++) {
				if (j != i && !mw.p2SpentLbIndices.contains(j)) available.add(j);
			}
			if (available.size() < card.lbCost()) continue;
			List<Integer> payment = List.copyOf(available.subList(0, card.lbCost()));

			if (breaking) {
				P2Plan broken = planBreakingForCp(card, -1);
				if (broken == null) continue;
				return new P2LbPlan(i, payment, broken.dullBackups(), broken.discardIndices(), broken.breaks());
			}
			List<Integer>        backups      = new ArrayList<>();
			Map<Integer, String> backupElems  = new LinkedHashMap<>();
			List<Integer>        discards     = new ArrayList<>();
			Map<Integer, String> discardElems = new LinkedHashMap<>();
			// No hand index to exclude: an LB card is played out of the LB deck, so every card in
			// hand is available to be discarded for CP.
			// Priced as P1's LB cast is, so a field reduction lightens this payment too.
			if (!p2PlanPayment(card, mw.castCostFor(card, false), -1, backups, backupElems, discards, discardElems))
				continue;

			return new P2LbPlan(i, payment, List.copyOf(backups), List.copyOf(discards), Map.of());
		}
		return null;
	}

	/**
	 * Plays an LB card, or casts a borrowed one, that P2 can only pay for by breaking a Backup for CP, and
	 * returns whether it did.
	 */
	boolean castFromElsewhereBreakingABackup() {
		if (mw.breakForCpBackupSlots(false).isEmpty()) return false;
		P2LbPlan lb = findLbPlayPlan(true);
		if (lb != null) {
			execute(lb);
			return true;
		}
		for (Map.Entry<CardData, PlayableEntry> borrowed : castableBorrowed()) {
			CardData card = borrowed.getKey();
			P2Plan plan = planBreakingForCp(card, -1);
			if (plan == null || card.isSummon() && !worthItsBackup(card, plan)) continue;
			execute(new BorrowedCast(card, borrowed.getValue(), plan, unpaidText(card)));
			return true;
		}
		return false;
	}

	/**
	 * P2's chosen play for one cast: which card (hand idx for a hand-cast; -1 with
	 * {@code bzCard} set for a Break-Zone cast), what reduced cost to pay, and the
	 * chosen backup-dull / hand-discard contributions toward that cost.
	 */
	private record P2Plan(
			int cardIdx,                                  // -1 = BZ-cast; otherwise index into P2 hand
			int reducedCost,                              // effective cost after discounts
			List<Integer>          dullBackups,           // P2 backup indices to dull (1 CP each)
			Map<Integer, String>   backupElements,        // backup idx → element of CP contributed
			List<Integer>          discardIndices,        // P2 hand indices to discard (2 CP each)
			Map<Integer, String>   discardElements,       // hand idx → element of CP contributed
			boolean                warp,                  // pay warpCost() and bank the card rather than cast it
			AltPayment             altPayment,            // cast under an alternate cost instead; null = none
			int                    handedOver,            // what altPayment, extra and breaks give up, counted in cards
			boolean                discardCast,           // discardIndices are a discard-to-cast cost, not CP
			ExtraPayment           extra,                 // the extra cost paid beside the CP; null = none
			int                    lost,                  // what the Break Zone cards extra takes were worth there, in CP
			Map<Integer, String>   breaks,                // P2 backup idx put into the Break Zone for CP → its Element
			CardData               aim                    // the card the cast is made at; null = the picker's to choose
	) {
		/** A cast with no extra cost and no Backup broken for CP. */
		P2Plan(int cardIdx, int reducedCost, List<Integer> dullBackups, Map<Integer, String> backupElements,
				List<Integer> discardIndices, Map<Integer, String> discardElements, boolean warp, AltPayment altPayment,
				int handedOver, boolean discardCast) {
			this(cardIdx, reducedCost, dullBackups, backupElements, discardIndices, discardElements, warp, altPayment, handedOver,
					discardCast, null, 0, Map.of(), null);
		}

		/** This plan with {@code paid} beside its CP, which its choice is made at {@code target} for ({@code null}: any). */
		P2Plan paying(ExtraPayment paid, CardData target) {
			return new P2Plan(cardIdx, reducedCost, dullBackups, backupElements, discardIndices, discardElements, warp, altPayment,
					handedOver, discardCast, paid, lost, breaks, target);
		}

		/** This plan, its extra cost taking cards out of the Break Zone that were worth {@code cp} to P2 there. */
		P2Plan losing(int cp) {
			return new P2Plan(cardIdx, reducedCost, dullBackups, backupElements, discardIndices, discardElements, warp, altPayment,
					handedOver, discardCast, extra, cp, breaks, aim);
		}

		/** This plan with the Backup in {@code slot} broken for CP of {@code element} besides. */
		P2Plan breaking(int slot, String element) {
			return new P2Plan(cardIdx, reducedCost, dullBackups, backupElements, discardIndices, discardElements, warp, altPayment,
					handedOver, discardCast, extra, lost, Map.of(slot, element), aim);
		}

		/** Whether this cast pays an extra cost or breaks a Backup, which the CP payment P2 makes for itself does not cover. */
		boolean paysBesidesCp() { return extra != null || !breaks.isEmpty(); }

		/** An ordinary cast or a Warp, with no alternate cost. */
		P2Plan(int cardIdx, int reducedCost, List<Integer> dullBackups, Map<Integer, String> backupElements,
				List<Integer> discardIndices, Map<Integer, String> discardElements, boolean warp) {
			this(cardIdx, reducedCost, dullBackups, backupElements, discardIndices, discardElements, warp, null, 0, false);
		}

		/** A discard-to-cast: {@code discards} are the whole price (King 9-010R, 30-001H Auron). */
		static P2Plan discardCast(int cardIdx, List<Integer> discards) {
			return new P2Plan(cardIdx, 0, List.of(), Map.of(), discards, Map.of(), false, null, 0, true);
		}

		/** The cards this play costs P2: its discards, and what its alternate cost hands over. */
		int cardsSpent() { return discardIndices.size() + handedOver; }

		/** The Backup slots this play dulls or hands over. */
		Set<Integer> backupsUsed() {
			Set<Integer> used = new HashSet<>(dullBackups);
			used.addAll(breaks.keySet());
			if (altPayment == null) return used;
			used.addAll(altPayment.removeBackups());
			Stream.concat(altPayment.putToBz().stream(), altPayment.dulled().stream())
					.filter(t -> t.zone() == ForwardTarget.CardZone.BACKUP).forEach(t -> used.add(t.idx()));
			return used;
		}

		/** Whether what the alternate cost takes is nothing P2 misses: cards in its Break Zone, or Backups dulled as CP would dull them. */
		boolean handsNothingOver() {
			return altPayment != null && handedOver == 0 && altPayment.crystals() == 0 && altPayment.removeBackups().isEmpty()
					&& altPayment.putToBz().isEmpty()
					&& altPayment.dulled().stream().allMatch(t -> t.zone() == ForwardTarget.CardZone.BACKUP);
		}
	}

	/**
	 * Whether P2 currently has any legal hand-cast available. Exposed for tests, which need to
	 * assert on the planner's legality filtering without naming the private plan record.
	 */
	boolean hasLegalHandCast() {
		return findPlayPlan() != null;
	}

	/**
	 * Plans and performs a Warp cast for P2 if one is available, returning whether it did. The
	 * main phase reaches this route through {@link #findPlayPlan}, which tries it only once the
	 * ordinary casts are exhausted; this seam lets tests drive it on its own without naming the
	 * private plan record.
	 */
	boolean warpCastIfAble() {
		P2Plan plan = findWarpPlan(i -> true);
		if (plan == null) return false;
		executeP2HandPlay(plan);
		return true;
	}

	/**
	 * Plans and performs P2's next hand cast, returning whether it made one — the step the main
	 * phase takes after its ability sweep. A seam for tests, like {@link #warpCastIfAble}, so a
	 * cast's payment record can be checked without driving the timer-paced main phase.
	 */
	boolean castFromHandIfAble() {
		P2Plan plan = findPlayPlan();
		if (plan == null) return false;
		executeP2HandPlay(plan);
		return true;
	}

	private P2Plan findPlayPlan() {
		if (mw.p2CastLimitReached()) return null;
		List<CardData> hand = mw.gameState.getP2Hand();
		if (hand.isEmpty()) return null;

		// Kept for P1's turn, with the Backups to cast it then (decision 4); and the trick kept for
		// P2's attacks (heldTrick).
		HeldCard held = heldBackAttack();
		CardData heldCard = held != null ? held.card() : null;
		HeldCard trick = heldTrick();
		CardData heldTrickCard = trick != null ? trick.card() : null;

		// Forwards and Monsters — highest cost first
		List<Integer> fieldCands = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++) {
			CardData c = hand.get(i);
			if (c == heldCard || c == heldTrickCard) continue;
			if (!c.isForward() && !c.isMonster()) continue;
			if (clashes(c)) continue;
			if (mw.isP2LightDarkConflict(c)) continue;
			if (!mw.castRestrictionMet(c, false) || regretsEntering(c)) continue;
			fieldCands.add(i);
		}
		fieldCands.sort((a, b) -> hand.get(b).cost() - hand.get(a).cost());

		// Summons — highest cost first; skip while Summon casting is banned outright, by a field
		// ability or for the turn. The per-card check below asks the same question again, so this
		// is only the short-circuit; dropping it would cost the plan, not its correctness.
		List<Integer> summonCands = new ArrayList<>();
		if (!mw.summonCastingBanned(false)) {
			boolean p1HasAutoAbilityOnStack = mw.gameState.getStack().stream()
					.anyMatch(e -> e.isAutoAbility() && e.isP1());
			// Where P1 cancels the first of the turn, that one is cast for the sake of the next.
			boolean wasted = summonsWasted();
			int lead = wasted ? leadingSummon() : -1;
			if (lead >= 0) summonCands.add(lead);
			for (int i = 0; i < hand.size() && !wasted; i++) {
				CardData c = hand.get(i);
				if (!c.isSummon() || c == heldTrickCard) continue;
				if (ActionResolver.cancelsAutoAbility(c.summonEffect()) && !p1HasAutoAbilityOnStack) continue;
				if (!mw.castRestrictionMet(c, false) || losesByEntering(c)) continue;
				// The rule: a mandatory "Choose 1 …" with nothing to choose makes the cast illegal.
				// summonHasSomethingToHit below is the separate question of whether casting is worth
				// it, and answers it for texts this one deliberately passes.
				if (mw.summonCastBlocked(c, false)) continue;
				// One that does nothing without its extra cost is weighed with it (planAtItsBest).
				if (!onlyWithExtraCost(c) && !summonHasSomethingToHit(c)) continue;
				summonCands.add(i);
			}
			summonCands.sort((a, b) -> hand.get(b).cost() - hand.get(a).cost());
		}

		// Backups — highest cost first
		List<Integer> backupCands = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++) {
			CardData c = hand.get(i);
			if (c == heldCard || c == heldTrickCard) continue;
			if (!c.isBackup() || !mw.p2HasAvailableBackupSlot()) continue;
			if (clashes(c)) continue;
			if (mw.isP2LightDarkConflict(c)) continue;
			if (!mw.castRestrictionMet(c, false) || regretsEntering(c)) continue;
			backupCands.add(i);
		}
		backupCands.sort((a, b) -> hand.get(b).cost() - hand.get(a).cost());

		// Doublecast: any hand Summon with printed cost under the current threshold casts free —
		// take the most expensive one first (keeps the chain of successively lower costs alive)
		// before spending backups/discards on anything else.
		if (mw.p2DoublecastFreeSummons && mw.p2DoublecastLastSummonCost >= 0) {
			for (int i : summonCands) {
				// One that does nothing unless its extra cost is paid does nothing here: a free cast cannot pay it.
				if (mw.costs.doublecastsFree(hand.get(i), false) && !onlyWithExtraCost(hand.get(i)))
					return new P2Plan(i, 0, List.of(), Map.of(), List.of(), Map.of(), false);
			}
		}

		// A Character with Warp goes in by Warp while nothing on the board needs it there now.
		List<Integer> characterCands = new ArrayList<>(fieldCands);
		characterCands.addAll(backupCands);
		P2Plan warpFirst = preferredWarpPlan(characterCands);
		if (warpFirst != null) return warpFirst;

		List<Integer> candidates = new ArrayList<>(fieldCands);
		candidates.addAll(summonCands);
		candidates.addAll(backupCands);

		for (int cardIdx : candidates) {
			CardData card = hand.get(cardIdx);
			// Skip cards with a "reveal summons" ETF ability when no summons are available in hand.
			if (AutoAbilityTriggers.hasRevealSummonsConditionalEtf(card)) {
				boolean hasSummon = false;
				for (int j = 0; j < hand.size(); j++) {
					if (j == cardIdx) continue;
					if (hand.get(j).isSummon()) { hasSummon = true; break; }
				}
				if (!hasSummon) continue;
			}
			P2Plan plain = planUnbroken(card, cardIdx, false);
			P2Plan paid = card.isSummon() && summonsWasted() ? plain : planAtItsBest(card, cardIdx, plain, null);
			if (paid != null) return paid;
			// P2 could not raise the CP. A card printing a put-into-Break-Zone alternate cost has a
			// second route onto the field that costs no CP at all.
			AltPayment alt = card.altPutToBzCost() != null ? p2PlanAltPutToBzCost(card) : null;
			if (alt != null) return new P2Plan(cardIdx, 0, List.of(), Map.of(), List.of(), Map.of(), false, alt,
					alt.putToBz().size(), false);
			// A third: a discard-to-cast cost, whose cards are the whole price.
			List<Integer> discardCast = p2PlanDiscardCast(card, cardIdx);
			if (discardCast != null) return P2Plan.discardCast(cardIdx, discardCast);
		}
		// Nothing casts outright. A Warp card offers a second, usually far cheaper route: pay the
		// Warp cost now and the card enters the field by itself once its counters run out. Here it
		// is what is left over — a Summon, or a Character warped despite the board needing it,
		// because nothing could be cast in its place.
		P2Plan warp = findWarpPlan(i -> true);
		if (warp != null) return warp;
		// Last of all, a Backup put into the Break Zone for the CP that is missing. A Summon has to be
		// worth more than she is; a Character stays on the field in her place.
		for (int cardIdx : candidates) {
			CardData card = hand.get(cardIdx);
			P2Plan broken = planBreakingForCp(card, cardIdx);
			if (broken == null || card.isSummon() && !worthItsBackup(card, broken)) continue;
			return broken;
		}
		return findWarpPlanBreaking();
	}

	/** Whether what {@code summon} does, cast as {@code broken}, is worth more than the Backup that breaks for it and the rest it costs. */
	private boolean worthItsBackup(CardData summon, P2Plan broken) {
		EffectWorth worth = onlyWithExtraCost(summon) ? null : effectWorth(unpaidText(summon), summon, broken, null);
		return worth != null && worth.most() > priceOf(broken, backupCpWorth(summon));
	}

	/**
	 * The Warp cast P2 makes in place of casting a Character outright, or {@code null}. Warp is
	 * usually the cheaper route — 18-097R Rinoa warps for 《Water》 against a cast cost of 3 — and the
	 * card still enters the field once its counters run out, its arrival abilities with it; what it
	 * gives up is the turns until then. So it is taken while nothing calls for the Character on the
	 * field now: P1's Forwards could not force lethal on P2 next turn through the blockers P2 already
	 * has ({@link #p1ForcesLethalNextTurn}). The CP it saves goes to the next play this turn.
	 *
	 * <p>Only from {@code characterCands}, the Characters the main phase could cast now (cleared of
	 * name and Light/Dark clashes), and only one whose Warp costs less than its cast. A Summon is left
	 * to the fallback: what it does is wanted now, not when its counters run out.
	 */
	private P2Plan preferredWarpPlan(List<Integer> characterCands) {
		List<CardData> hand = mw.gameState.getP2Hand();
		Set<Integer> cheaper = new LinkedHashSet<>();
		for (int i : characterCands) {
			CardData c = hand.get(i);
			if (c.hasWarp() && c.warpCost().size() < mw.castCostFor(c, false)) cheaper.add(i);
		}
		if (cheaper.isEmpty() || p1ForcesLethalNextTurn(List.of())) return null;
		return findWarpPlan(cheaper::contains);
	}

	/**
	 * P2's Warp cast of a hand card at an index {@code among} admits, or null when none can be warped.
	 *
	 * <p>Gated like the P1 hand menu's Warp item: the cast-timing restriction and the cast limit
	 * (checked by the caller) apply, but the Light/Dark field rule does not — a Warp cast puts the
	 * card in the Removed-From-Play zone rather than on the field, so that is the business of the
	 * later turn when its counters run out and it enters. A copy of a Character on the field or
	 * already on its way from Warp ({@link #clashes}) is not warped: it lands beside that one and
	 * both go to the Break Zone. It pays for something else instead ({@link #discardOrder}).
	 *
	 * <p>Prefers the highest printed cost among the affordable ones. A Warp cost bears little
	 * relation to the printed one, so printed cost stands in for what the card is worth once it
	 * lands.
	 */
	private P2Plan findWarpPlan(Predicate<Integer> among) {
		for (int cardIdx : warpable(among)) {
			P2Plan plan = p2PlanWarp(cardIdx, mw.gameState.getP2Hand().get(cardIdx).warpCost());
			if (plan != null) return plan;
		}
		return null;
	}

	/**
	 * {@link #findWarpPlan} with one of P2's Backups put into the Break Zone for part of the Warp cost (8-053H
	 * Sherlotta), or {@code null}. For a Character alone, and judged as a cast is ({@link #planBreakingForCp}): the
	 * card on its way is to be worth more than those it costs.
	 */
	private P2Plan findWarpPlanBreaking() {
		for (int cardIdx : warpable(i -> !mw.gameState.getP2Hand().get(i).isSummon())) {
			CardData card = mw.gameState.getP2Hand().get(cardIdx);
			if (backupsWorth(1) > card.cost() / 2) continue;
			P2Plan best = null;
			for (BrokenForCp b : backupsBreakable(card.warpCost())) {
				P2Plan plan = p2PlanWarp(cardIdx, b.left());
				if (plan == null || best != null && plan.discardIndices().size() >= best.discardIndices().size()) continue;
				best = plan.breaking(b.slot(), b.element());
			}
			if (best != null && best.discardIndices().size() + backupsWorth(1) <= card.cost() / 2) return best;
		}
		return null;
	}

	/** P2's Warp cast of hand card {@code cardIdx} with {@code owed} of its Warp cost to pay, or {@code null}. */
	private P2Plan p2PlanWarp(int cardIdx, List<String> owed) {
		List<Integer>        backups     = new ArrayList<>();
		Map<Integer, String> backupElems = new LinkedHashMap<>();
		List<Integer>        discards    = new ArrayList<>();
		// A Fina-style grant ("Your Warp cost can be paid with CP of any Element") collapses every
		// element requirement into a generic one.
		return p2PlanTokenPayment(mw.warpCostAnyElement(false) ? Collections.nCopies(owed.size(), "") : owed, cardIdx, backups, backupElems, discards)
				? new P2Plan(cardIdx, 0, backups, backupElems, discards, Map.of(), true) : null;
	}

	/** The hand cards at an index {@code among} admits that P2 could warp, payment aside, dearest first. */
	private List<Integer> warpable(Predicate<Integer> among) {
		List<CardData> hand = mw.gameState.getP2Hand();
		List<Integer> cands = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++) {
			CardData c = hand.get(i);
			if (!c.hasWarp() || !among.test(i)) continue;
			if (deadCopy(c)) continue;
			if (mw.summonCastBlocked(c, false)) continue;
			if (!mw.castRestrictionMet(c, false)) continue;
			cands.add(i);
		}
		cands.sort((a, b) -> hand.get(b).cost() - hand.get(a).cost());
		return cands;
	}

	/**
	 * Plans P2's payment of {@code cost}, a Warp cost owed by hand card {@code handIdx} or a Priming cost ({@code -1}),
	 * into the out-params — backup slots to dull
	 * (1 CP each, with the element each is booked to) and hand indices to discard (2 CP each).
	 * Returns false, leaving the out-params in an unspecified state, when the cost cannot be
	 * raised.
	 *
	 * <p>Either is a list of per-element requirements plus generic entries rather than a
	 * single number, which is why it needs its own planner instead of {@link #p2PlanPayment}: only
	 * a Backup carrying the element settles an element requirement, while any Backup settles a
	 * generic one. Element requirements are therefore filled first — spending a matching Backup on
	 * the generic part would strand the requirement it was the only source for.
	 *
	 * <p>A discard's second CP pays a generic entry, as it does in {@code WarpPaymentDialog}, and what
	 * the plan turned out not to need is taken back at the end.
	 *
	 * <p>Banked CP counts toward an element requirement because
	 * {@link MainWindow#executeWarpPlay} and {@link Priming} clear that element's pool as part of the payment. CP
	 * banked in an element the cost does not name is left alone there, so it is not counted here
	 * either — the effect is that P2 warps and primes slightly less often than the rules would strictly
	 * allow, which is the safe direction to be wrong in.
	 */
	private boolean p2PlanTokenPayment(List<String> cost, int handIdx,
			List<Integer> outBackups, Map<Integer, String> outBackupElems, List<Integer> outDiscards) {
		if (cost.isEmpty()) return true;   // 《0》 — Mist 20-115R, Tidus 24-048L

		LinkedHashMap<String, Integer> need = new LinkedHashMap<>();
		int generic = 0;
		for (String e : cost) {
			if (e.isEmpty()) generic++;
			else need.merge(e, 1, Integer::sum);
		}
		for (Map.Entry<String, Integer> en : need.entrySet())
			en.setValue(Math.max(0, en.getValue() - mw.gameState.getP2CpForElement(en.getKey())));
		int owed = generic + need.values().stream().mapToInt(Integer::intValue).sum();

		CardData[] backups = p2CpBackups();
		List<CardData> kept = keptInHand();
		String[] costElems = need.keySet().toArray(String[]::new);
		Set<String> ldGrants = mw.lightDarkDiscardGrants(false);
		List<CardData> hand = mw.gameState.getP2Hand();

		// Element requirements: matching Backups first (a dull costs P2 nothing it keeps), then
		// matching discards. A discard makes both its CP of one element, and the one over when an odd
		// CP was owed pays a generic entry.
		for (Map.Entry<String, Integer> en : need.entrySet()) {
			String elem = en.getKey();
			int deficit = en.getValue();
			if (deficit <= 0) continue;

			List<Integer> matching = new ArrayList<>();
			for (int bi : mw.backupSlotsToDull(false))
				if (p2BackupCanPay(backups, bi) && !outBackups.contains(bi)
						&& p2BackupProduces(backups[bi], elem, null)) matching.add(bi);
			// Least versatile first, so a mono-element Backup is spent before a dual one that a
			// later requirement may be the only other source for.
			matching.sort(Comparator.comparingInt(bi ->
					(int) Arrays.stream(costElems)
							.filter(e -> p2BackupProduces(backups[bi], e, null)).count()));
			for (int bi : matching) {
				if (deficit <= 0) break;
				outBackups.add(bi);
				outBackupElems.put(bi, elem);
				deficit--;
			}

			List<Integer> discardable = new ArrayList<>();
			for (int i = 0; i < hand.size(); i++)
				if (i != handIdx && !outDiscards.contains(i) && hand.get(i).containsElement(elem)
						&& !isKept(kept, hand.get(i)) && CpPaymentUtils.canDiscardForCp(hand.get(i), ldGrants)) discardable.add(i);
			discardable.sort(discardOrder(hand));
			for (int di : discardable) {
				if (deficit <= 0) break;
				outDiscards.add(di);
				deficit -= 2;
			}
			if (deficit > 0) return false;
			generic += deficit;
		}

		// Generic requirements: any remaining Backup, then any remaining discardable hand card.
		for (int bi : mw.backupSlotsToDull(false)) {
			if (generic <= 0) break;
			if (!p2BackupCanPay(backups, bi) || outBackups.contains(bi)) continue;
			outBackups.add(bi);
			outBackupElems.put(bi, "");
			generic--;
		}
		List<Integer> genericDiscards = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++) {
			if (i == handIdx || outDiscards.contains(i) || isKept(kept, hand.get(i))) continue;
			if (CpPaymentUtils.canDiscardForCp(hand.get(i), ldGrants)) genericDiscards.add(i);
		}
		genericDiscards.sort(discardOrder(hand));
		for (int i : genericDiscards) {
			if (generic <= 0) break;
			outDiscards.add(i);
			generic -= 2;
		}
		if (generic > 0) return false;
		CpPaymentUtils.takeBackSpares(outBackups, outDiscards, () -> outBackups.size() + 2 * outDiscards.size() >= owed
				&& CpPaymentUtils.elementNeedsMet(outBackups.stream().map(bi -> backups[bi]).toList(),
						outDiscards.stream().map(hand::get).toList(), need,
						b -> need.keySet().stream().filter(e -> p2BackupProduces(b, e, null)).toList()));
		outBackupElems.keySet().retainAll(outBackups);
		return true;
	}

	/** Whether P2's Backup in {@code slot} can currently be dulled for CP. */
	private boolean p2BackupCanPay(CardData[] backups, int slot) {
		return backups[slot] != null && mw.p2BackupStates[slot] == CardState.ACTIVE;
	}

	/**
	 * Whether casting {@code summon} would accomplish anything, given what is on the board.
	 *
	 * <p>A Summon whose whole effect is "Choose 1 Forward. Deal it 4000 damage." resolves into an
	 * empty row as a no-op: the CP is spent, the card goes to the Break Zone, and nothing happens.
	 * Left unchecked P2 casts such a Summon every turn it can afford one, because nothing else in
	 * the plan looks at whether the effect has anywhere to land.
	 *
	 * <p>Only Summons that need a target are held back — see
	 * {@link ActionResolver#summonTargetRequirement}, which reports nothing for a Summon that is
	 * worth casting regardless, and for one it cannot read. One that turns damage onto a P1 Forward
	 * (22-037R Alexander) hits nothing by itself: it waits in hand for a battle or for damage of P1's
	 * ({@link CombatTrick#turns}). One that offers a menu needs an option with a card it is meant for:
	 * 26-087R Odin breaks a Forward whichever is taken, and one of P2's when neither reaches P1's.
	 */
	boolean summonHasSomethingToHit(CardData summon) {
		if (onlyWithExtraCost(summon) || summonsWasted()) return false;
		CombatTrick trick = CombatTrick.of(summon.summonEffect());
		if (trick != null && trick.turns()) return false;
		List<String> options = ActionResolverChoose.singleOptionMenuOptions(summon.summonEffect(), summon);
		if (!options.isEmpty()) {
			GameContextImpl board = new GameContextImpl(mw, false, false);
			return options.stream().anyMatch(o -> board.aiHasTargetFor(o, summon));
		}
		if (isLostOnWhatCancelsIt(summon)) return false;
		ActionResolver.SummonTargetNeed need =
				ActionResolver.summonTargetRequirement(summon.summonEffect());
		if (need == null) return true;
		// "you control" / "opponent controls" are read from P2's seat, since P2 is the caster. A harm
		// to what it chooses ("Choose 1 Forward. It loses 4000 power …") is not cast at P2's own
		// cards — the mirror of harmWouldOnlyHitP2 for abilities — unless the Summon names them.
		boolean ownServes = need.ownOnly() || !harmsWhatItChooses(summon.summonEffect());
		boolean own = !need.oppOnly() && ownServes && countFieldCards(false, need) > 0;
		boolean opp = !need.ownOnly() && countFieldCards(true,  need) > 0 && reachesAP1Card(summon);
		return own || opp;
	}

	/**
	 * Whether P1 has a card {@code summon}'s effect would do something to: one its choice may take
	 * (26-027R Kujata's "1 dull Forward"), that is what the effect asks of it ("If it is dull or has
	 * received damage, break it.", 27-031H Moomba), and whose damage is not dealt to a card of P2's
	 * instead (22-037R Alexander). One that leaves the game as it is chosen counts only where that is worth a
	 * card ({@link #worthSendingOff}), one that cancels the Summon ({@link #fizzles}) not at all, nor does any beside
	 * one the choice has to take as well. True for a choice this cannot read, or reads the first half of:
	 * "1 Forward you control and 1 Forward opponent controls" (26-072R Titan).
	 */
	private boolean reachesAP1Card(CardData summon) {
		String text = summon.summonEffect();
		TargetSpec spec = ActionResolver.targetSpec(text, summon);
		if (spec == null || spec.zone() != null || spec.selfOnly()) return true;
		boolean damage = ActionResolver.chooseTargetDamageAmount(text) > 0;
		List<ForwardTarget> choosable = mw.eligibleChoiceTargets(spec, summon, false, false);
		return !hasToBeCancelled(spec, choosable, summon) && choosable.stream()
				.anyMatch(t -> t.isP1() && !fizzles(t, summon) && (!damage || takerOf(t).isP1()) && meetsPickCondition(text, summon, t, false)
						&& (!stepsOut(t) || worthSendingOff(t, p2AttackSlots(), true)));
	}

	/**
	 * Whether the card at {@code t} is what {@code text}'s effect asks of the card it chooses, for
	 * {@code chooserIsP1}'s side; true when it asks nothing.
	 */
	private boolean meetsPickCondition(String text, CardData source, ForwardTarget t, boolean chooserIsP1) {
		PickCondition wanted = ActionResolverChoose.chosenConditionOf(text, source);
		// Built bare, as in choiceReaches.
		return wanted == null || wanted.met().test(new GameContextImpl(mw, chooserIsP1, false), t);
	}


	/** Counts the cards on one player's field that would answer {@code need}. */
	private int countFieldCards(boolean isP1, ActionResolver.SummonTargetNeed need) {
		int n = 0;
		if (need.forwards()) n += (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).size();
		if (need.monsters()) n += (isP1 ? mw.p1MonsterCards : mw.p2MonsterCards).size();
		if (need.backups())
			for (CardData b : isP1 ? mw.p1BackupCards : mw.p2BackupCards) if (b != null) n++;
		return n;
	}

	/**
	 * If P2 has any card it may cast from outside its hand (registered by an effect like
	 * "Choose 1 [Element] Summon in your Break Zone") that it can afford at the reduced
	 * cost via backup-dulling and/or hand discards, picks the most expensive one (best
	 * discount value) and executes the cast — passing over a Summon with nothing to hit, and
	 * with its extra cost paid where that is worth it ({@link #planAtItsBest}).
	 * Returns {@code true} if a cast was performed.
	 */
	boolean tryP2BzPlay() {
		for (Map.Entry<CardData, PlayableEntry> borrowed : castableBorrowed()) {
			CardData card = borrowed.getKey();
			PlayableEntry entry = borrowed.getValue();
			P2Plan plain = planBorrowed(card, entry);
			P2Plan plan  = entry.freeCast() ? plain : planAtItsBest(card, -1, plain, null);
			if (plan == null) continue;
			// Held rather than thrown at nothing: a target may turn up while it can still be cast.
			if (card.isSummon() && (summonsWasted() || plan.extra() == null && !summonHasSomethingToHit(card)) || goneByTheTurnsEndForNothing(card)) continue;
			execute(new BorrowedCast(card, entry, plan, null));
			return true;
		}
		return false;
	}

	/** "When Zenos enters the field from the Break Zone, at the end of the turn, remove Zenos from the game." (20-130L) */
	private static final Pattern REMOVED_AS_THE_TURN_ENDS = Pattern.compile("(?i)\\bfrom\\s+the\\s+Break\\s+Zone,\\s+at\\s+the\\s+end\\s+of\\s+the\\s+turn,"
			+ "\\s+remove\\s+(?<who>[^.]+?)\\s+from\\s+the\\s+game\\.");

	/** Whether {@code card}, cast out of the Break Zone, is removed as the turn ends with nothing done as it entered. */
	private boolean goneByTheTurnsEndForNothing(CardData card) {
		Matcher m = REMOVED_AS_THE_TURN_ENDS.matcher(card.textEn() == null ? "" : card.textEn());
		if (card.isSummon() || !m.find() || !m.group("who").equalsIgnoreCase(card.name())) return false;
		return AutoAbilityTriggers.ownArrivalEffects(card).stream()
				.allMatch(e -> mw.autoAbilityTriggers.nothingToActOn(e, card, false) != null);
	}

	/**
	 * A card P2 may cast from outside its hand, how it would pay — nothing, for a free cast; its hand index is
	 * -1 — and what a Summon would resolve as ({@code null}: not asked).
	 */
	private record BorrowedCast(CardData card, PlayableEntry entry, P2Plan plan, String text) {
		/** Its name, for the log, and that its extra cost is paid. */
		String what() { return card.name() + (plan.extra() == null ? "" : " with its extra cost"); }
	}

	private void execute(BorrowedCast c) {
		P2Plan plan = c.plan();
		if (plan.paysBesidesCp())
			aimedAt(plan.aim(), () -> mw.executePlayFromBz(false, c.card(), plan.discardIndices(), plan.dullBackups(), Map.of(),
					plan.breaks(), plan.extra()));
		else
			mw.executePlayFromBzP2(c.card(), c.entry(), plan.reducedCost(), plan.discardIndices(), plan.discardElements(),
					plan.dullBackups(), plan.backupElements());
	}

	/** The cards P2 may cast from outside its hand now ({@link MainWindow#bzPlayableP2}), payment and timing aside — dearest first. */
	private List<Map.Entry<CardData, PlayableEntry>> castableBorrowed() {
		List<Map.Entry<CardData, PlayableEntry>> out = new ArrayList<>();
		if (mw.bzPlayableP2.isEmpty() || mw.p2CastLimitReached()) return out;

		// Borrowed casts from any source zone (Break Zone or removed-from-game), most expensive first.
		List<Map.Entry<CardData, PlayableEntry>> entries = new ArrayList<>(mw.bzPlayableP2.entrySet());
		entries.sort((a, b) -> b.getKey().cost() - a.getKey().cost());

		for (Map.Entry<CardData, PlayableEntry> entry : entries) if (mayCastBorrowed(entry.getKey())) out.add(entry);
		return out;
	}

	/**
	 * Whether P2 may cast {@code card} from outside its hand, payment and timing aside: no copy of it, Light or Dark card or full
	 * Backup row in the way, so a borrowed cast makes no collision on the field.
	 */
	private boolean mayCastBorrowed(CardData card) {
		if (!mw.borrowedHandConditionMet(card, false)) return false;
		boolean isChar = card.isForward() || card.isBackup() || card.isMonster();
		if (isChar && (clashes(card) || mw.isP2LightDarkConflict(card))) return false;
		return !(card.isBackup() && !mw.p2HasAvailableBackupSlot()) && !mw.summonCastBlocked(card, false);
	}

	/** Whether P2 could cast {@code card} this turn once {@code entry} lets it (22-052H Helena Leonis's reveal), and pay for it. */
	boolean couldCastAs(CardData card, PlayableEntry entry) {
		return !mw.p2CastLimitReached() && mayCastBorrowed(card) && planBorrowed(card, entry) != null;
	}

	/** P2's cast of {@code card} under {@code entry} without its extra cost, or {@code null} when it cannot be paid. */
	private P2Plan planBorrowed(CardData card, PlayableEntry entry) {
		int cost = mw.borrowedCastCost(card, entry, false);
		List<Integer>        backups      = new ArrayList<>();
		Map<Integer, String> backupElems  = new LinkedHashMap<>();
		List<Integer>        discards     = new ArrayList<>();
		Map<Integer, String> discardElems = new LinkedHashMap<>();
		if (!entry.freeCast() && cost > 0) {
			boolean affordable = entry.anyElement()
					? p2PlanPaymentAnyElement(card, cost, backups, backupElems, discards, discardElems)
					: p2PlanPayment(card, cost, -1, backups, backupElems, discards, discardElems);
			if (!affordable) return null;
		}
		return new P2Plan(-1, cost, backups, backupElems, discards, discardElems, false);
	}

	/**
	 * The borrowed Summons P2 could cast and pay for now, one entry for each way ({@link #waysToCast}), for the
	 * plays it makes outside its own Main Phase: they are cast at any time a Summon in hand could be, bar one
	 * whose printing says otherwise.
	 */
	private List<BorrowedCast> borrowedSummons() {
		List<BorrowedCast> out = new ArrayList<>();
		if (summonsWasted()) return out;
		for (Map.Entry<CardData, PlayableEntry> borrowed : castableBorrowed()) {
			CardData card = borrowed.getKey();
			PlayableEntry entry = borrowed.getValue();
			if (!card.isSummon() || !mw.castRestrictionMet(card, false) || before.hand().contains(card)) continue;
			for (WayToCast way : entry.freeCast() ? waysToCastFree(card) : waysToCast(card, -1)) {
				P2Plan plan = way.extra() == null ? planBorrowed(card, entry) : planOffer(card, -1, way.extra());
				if (plan != null) out.add(new BorrowedCast(card, entry, plan, way.text()));
			}
		}
		return out;
	}

	/**
	 * As P1's turn runs out, casts a borrowed Summon whose permission runs out with it — one P2 was
	 * given on P1's turn (12-061L Krile's ability) and found no better moment
	 * for — and returns whether it did. Only at something it can hit, and never by discarding: left
	 * alone it stays in the Break Zone, which costs P2 nothing.
	 */
	private boolean castExpiringSummon(PriorityWindow window) {
		if (window != PriorityWindow.MAIN_2_END || mw.gameState.getCurrentPlayer() != GameState.Player.P1) return false;
		for (BorrowedCast c : borrowedSummons()) {
			if (!c.entry().expiresThisTurn() || c.plan().extra() != null || !c.plan().discardIndices().isEmpty()
					|| !summonHasSomethingToHit(c.card())) continue;
			mw.logEntry("[P2] Casts " + c.card().name() + reasoning(" — it can only be cast this turn"));
			execute(c);
			return true;
		}
		return false;
	}

	/**
	 * Payment planner for an any-element borrowed cast: any CP (active backup or hand discard)
	 * counts toward {@code cost} with no per-element minimums.  Records the chosen backups/discards
	 * (each tagged with its own element so payment deposits real CP); {@link MainWindow#executePlayFromBzP2}
	 * then drains CP across all elements.  Returns {@code true} when the cost can be covered.
	 */
	private boolean p2PlanPaymentAnyElement(CardData card, int cost,
			List<Integer> outBackups, Map<Integer, String> outBackupElems,
			List<Integer> outDiscards, Map<Integer, String> outDiscardElems) {
		int banked = 0;
		for (String e : Elements.ALL) banked += mw.gameState.getP2CpForElement(e);
		if (banked >= cost) return true;
		int total = banked;

		// Any Element may pay, but a Backups-only card still refuses discards and off-Element Backups.
		String backupElemOnly = card.cpBackupElement();
		CardData[] payable = p2CpBackups();
		for (int bi : mw.backupSlotsToDull(false)) {
			if (total >= cost) break;
			CardData bk = payable[bi];
			if (!p2BackupCanPay(payable, bi)) continue;
			if (!mw.costs.backupMayPay(bk, backupElemOnly)) continue;
			outBackups.add(bi);
			outBackupElems.put(bi, bk.elements()[0]);
			total += 1;
		}
		if (total >= cost || backupElemOnly != null) return total >= cost;

		List<CardData> hand = mw.gameState.getP2Hand();
		Set<String> ldGrants = mw.lightDarkDiscardGrants(false);
		List<CardData> kept = keptInHand();
		List<Integer> discardable = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++)
			if (!isKept(kept, hand.get(i)) && CpPaymentUtils.canDiscardForCp(hand.get(i), ldGrants)) discardable.add(i);
		discardable.sort(discardOrder(hand));
		for (int di : discardable) {
			if (total >= cost) break;
			outDiscards.add(di);
			outDiscardElems.put(di, hand.get(di).elements()[0]);
			total += 2;
		}
		if (total < cost) return false;
		int owed = cost - banked;
		CpPaymentUtils.takeBackSpares(outBackups, outDiscards, () -> outBackups.size() + 2 * outDiscards.size() >= owed);
		outBackupElems.keySet().retainAll(outBackups);
		outDiscardElems.keySet().retainAll(outDiscards);
		return true;
	}

	/**
	 * Greedy payment planner for P2: starting from P2's current CP, tries dulling eligible
	 * backups (preferring less-versatile ones first) and then discarding hand cards
	 * (cheapest matching-element first) until the simulated CP covers {@code reducedCost}.
	 * Returns {@code true} when affordable; the chosen plan is written into the four
	 * out-parameters.  Off-color backups and hand discards are used last: their CP counts
	 * toward the total but cannot satisfy per-element minimums.  {@code excludeHandIdx == -1}
	 * means no exclusion (used by BZ-cast where the source isn't in hand).
	 */
	/**
	 * P2's payment for {@code card}'s put-into-Break-Zone alternate cost, or {@code null} when it
	 * should not take that route: "You can put a total of 3 Forwards or Monsters you control into
	 * the Break Zone to play Kefka from your hand onto the field." (Kefka 4-080L, the only such
	 * card). Asked only once P2 cannot raise the CP: the cost replaces the CP cost outright, so
	 * the question is never whether P2 can pay but whether it should.
	 *
	 * <p>Which cards: the cheapest that may pay, by printed cost
	 * ({@link MainWindow#aiCheapestOwnTargets}), the measure every other payment the AI makes with
	 * its own cards uses.
	 *
	 * <p>Whether at all, in the same measure. P2 gives up those cards' printed cost and gains the
	 * card itself plus the opposing Forward or Monster its arrival breaks. That gain is read as the
	 * cheapest one there, since the AI's pick among them is not otherwise steered. So the route is
	 * taken only when the arrival has something to break and the gain outweighs what is handed
	 * over; three cards for one body and nothing else is never worth it.
	 */
	/**
	 * The hand cards P2 would discard to cast {@code card} (at {@code cardIdx}) for free under a
	 * discard-to-cast cost — the least valuable that qualify, as every other AI discard picks — or
	 * {@code null} when no such cost is open to it. Only reached once the CP route has failed, so a
	 * card P2 can pay for is never bought with cards instead.
	 */
	List<Integer> p2PlanDiscardCast(CardData card, int cardIdx) {
		List<CardData> hand = mw.gameState.getP2Hand();
		for (MainWindow.FieldDiscardCastEntry grant : mw.findDiscardCastGrants(card, false)) {
			List<Integer> pool = new ArrayList<>(mw.discardCastEligible(grant, cardIdx, false));
			if (pool.size() < grant.count()) continue;
			List<Integer> picks = new ArrayList<>();
			while (picks.size() < grant.count()) {
				List<CardData> cards = new ArrayList<>();
				for (int i : pool) cards.add(hand.get(i));
				picks.add(pool.remove(MainWindow.pickWorstHandCard0(cards)));
			}
			return picks;
		}
		return null;
	}

	AltPayment p2PlanAltPutToBzCost(CardData card) {
		CardData.AltPutToBzCost cost = card.altPutToBzCost();
		if (cost == null || !entersBreakingAnOpposingCharacter(card)) return null;
		int cheapestOpposing = Integer.MAX_VALUE;
		for (CardData c : mw.p1ForwardCards) cheapestOpposing = Math.min(cheapestOpposing, c.cost());
		for (CardData c : mw.p1MonsterCards) cheapestOpposing = Math.min(cheapestOpposing, c.cost());
		if (cheapestOpposing == Integer.MAX_VALUE) return null;
		List<ForwardTarget> eligible = mw.altPutToBzCandidates(cost, false);
		if (eligible.size() < cost.count()) return null;
		List<ForwardTarget> picks = mw.aiCheapestOwnTargets(eligible, cost.count(), null);
		int givenUp = 0;
		for (ForwardTarget t : picks) givenUp += mw.autoAbilityTriggers.fieldCardData(t).cost();
		if (givenUp >= card.cost() + cheapestOpposing) return null;
		return new AltPayment(0, List.of(), List.of(), picks, List.of());
	}

	/** Whether {@code card}'s own arrival breaks a card its controller's opponent controls — Kefka 4-080L's. */
	private static boolean entersBreakingAnOpposingCharacter(CardData card) {
		for (AutoAbility fa : card.autoAbilities()) {
			if (!fa.triggerCard().equalsIgnoreCase(card.name()) || !fa.trigger().contains("enter")) continue;
			if (ENTERS_BREAKING_OPPOSING.matcher(fa.effectText()).find()) return true;
		}
		return false;
	}

	private static final Pattern ENTERS_BREAKING_OPPOSING =
			Pattern.compile("(?i)\\bopponent\\s+controls\\.\\s+Break\\s+it\\b");

	private boolean p2PlanPayment(CardData card, int reducedCost, int excludeHandIdx,
			List<Integer> outBackups, Map<Integer, String> outBackupElems,
			List<Integer> outDiscards, Map<Integer, String> outDiscardElems) {
		return p2PlanPayment(card, reducedCost, excludeHandIdx, -1,
				outBackups, outBackupElems, outDiscards, outDiscardElems);
	}

	/**
	 * Variant of {@link #p2PlanPayment} with a second excluded hand index —
	 * {@code reservedHandIdx} is held back from discard-for-CP (e.g. a same-name copy reserved
	 * to pay a special ability's 《S》 discard cost). Pass -1 to reserve nothing.
	 */
	boolean p2PlanPayment(CardData card, int reducedCost, int excludeHandIdx, int reservedHandIdx,
			List<Integer> outBackups, Map<Integer, String> outBackupElems,
			List<Integer> outDiscards, Map<Integer, String> outDiscardElems) {
		if (!p2PickPayment(card, reducedCost, excludeHandIdx, reservedHandIdx,
				outBackups, outBackupElems, outDiscards, outDiscardElems)) return false;
		String[] elems = p2CastElements(card);
		int needed = p2CastElementsNeeded(card);
		CpPaymentUtils.takeBackSpares(outBackups, outDiscards, () -> {
			Map<String, Integer> cp = p2PlannedCp(card, elems, outBackups, outBackupElems, outDiscards, outDiscardElems);
			int[] own = Arrays.stream(elems).mapToInt(cp::get).toArray();
			return p2CanAfford(reducedCost, elems, own, cp.getOrDefault("", 0), needed);
		});
		outBackupElems.keySet().retainAll(outBackups);
		outDiscardElems.keySet().retainAll(outDiscards);
		if (PAID_WITH_ELEMENTS.matcher(card.textEn()).find() || PAID_WITH_ONE_ELEMENT.matcher(card.textEn()).find()
				|| KEPT_BY_ELEMENTS.matcher(card.textEn()).find())
			spreadOverElements(card, reducedCost, excludeHandIdx, reservedHandIdx, outBackups, outBackupElems, outDiscards, outDiscardElems);
		return true;
	}

	/**
	 * How many different Elements {@code card}'s cost has to be paid with for its arrival to do {@code what} to the 1 Forward it chooses
	 * ("If the cost to cast Ajido-Marujido was paid with CP of 5 or more different Elements, remove it from the game."); 0 when it does not.
	 */
	private static int elementsFor(CardData card, String what) {
		for (String effect : AutoAbilityTriggers.ownArrivalEffects(card)) {
			Matcher m = PAID_WITH_ELEMENTS.matcher(effect);
			if (m.find() && "more".equalsIgnoreCase(m.group("cmp")) && effect.substring(m.end()).trim().equalsIgnoreCase(", " + what + ".")
					&& effect.toLowerCase(Locale.ROOT).startsWith("choose 1 forward.")) return Integer.parseInt(m.group("n"));
		}
		return 0;
	}

	/**
	 * Of the {@code n} Forwards of P1's {@code source} would take first — the dearest it can choose — the dearest that sets off an ability P1
	 * is glad of as it is broken ({@link AutoAbilityTriggers#paysToBeBroken}), or {@code null}.
	 */
	private CardData paysP1ToBeBroken(CardData source, int n) {
		List<ForwardTarget> theirs = choosableByCost(source);
		if (theirs.isEmpty()) return null;
		int least = costOf(theirs.get(Math.min(n, theirs.size()) - 1));
		return theirs.stream().filter(t -> costOf(t) >= least).map(mw.autoAbilityTriggers::fieldCardData)
				.filter(c -> mw.autoAbilityTriggers.paysToBeBroken(c, true)).findFirst().orElse(null);
	}

	/** Those of P1's Forwards that {@code source} may choose with "choose 1 Forward", the dearest first. */
	private List<ForwardTarget> choosableByCost(CardData source) {
		return p1Combatants().stream().filter(t -> !stepsOut(t) && choiceReaches("Choose 1 Forward. Break it.", source, t, false))
				.sorted(Comparator.comparingInt(this::costOf).reversed()).toList();
	}

	/**
	 * The Forward of P1's that {@code source} takes by removing 1 from the game besides breaking 1: the dearest but the one the break
	 * takes, which may be one that cannot be broken. {@code null} when there is none.
	 */
	private ForwardTarget takenBesidesTheBreak(CardData source) {
		List<ForwardTarget> theirs = choosableByCost(source);
		ForwardTarget broken = theirs.stream().filter(t -> !unbreakable(t)).findFirst().orElse(null);
		return theirs.stream().filter(t -> t != broken).findFirst().orElse(null);
	}

	/** One of P2's own abilities that removes a Forward from the game, and the one of P1's for it to choose. */
	record AimedRemoval(StackOrderingDialog.Item item, CardData at) {}

	/**
	 * Where a card of P2's enters both breaking 1 Forward and removing 1 from the game (26-061H Ajido-Marujido, paid for with CP of
	 * enough Elements), and one of the two it will take cannot be broken, or pays P1 to be, has the removal resolve ahead of the break in
	 * {@code ordered} and take that one; {@code null}, and the order as it was, for anything else.
	 */
	AimedRemoval removalAheadOfBreak(List<StackOrderingDialog.Item> ordered) {
		for (int i = 0; i < ordered.size(); i++) {
			StackOrderingDialog.Item item = ordered.get(i);
			CardData source = item.source();
			int needed = elementsFor(source, "remove it from the game");
			if (needed == 0 || mw.lastCastPaymentCard != source || mw.lastCastPaymentDistinctElements < needed
					|| !item.ability().effectText().trim().toLowerCase(Locale.ROOT).endsWith("remove it from the game.")) continue;
			ForwardTarget second = takenBesidesTheBreak(source);
			CardData at = second != null && unbreakable(second) ? mw.autoAbilityTriggers.fieldCardData(second) : paysP1ToBeBroken(source, 2);
			if (at == null) return null;
			ordered.remove(i);
			ordered.add(IntStream.range(0, i).filter(k -> ordered.get(k).source() == source).findFirst().orElse(i), item);
			return new AimedRemoval(item, at);
		}
		return null;
	}

	/** "If the cost to cast Ajido-Marujido was paid with CP of 3 or more different Elements" (26-061H) — group {@code cmp} absent for exactly that many. */
	private static final Pattern PAID_WITH_ELEMENTS = Pattern.compile("(?i)\\bIf\\s+the\\s+cost\\s+to\\s+(?:cast|play)\\s+[^.]+?\\s+was\\s+paid\\s+with"
			+ "\\s+CP\\s+of\\s+(?:exactly\\s+)?(?<n>\\d+)(?:\\s+or\\s+(?<cmp>more|less))?\\s+different\\s+Elements\\b");

	/** "If the cost to cast Graff was only paid with Earth CP" (19-056C). */
	private static final Pattern PAID_WITH_ONE_ELEMENT = Pattern.compile("(?i)\\bIf\\s+the\\s+cost\\s+to\\s+(?:cast|play)\\s+[^.]+?\\s+was\\s+only\\s+paid\\s+with"
			+ "\\s+(?<element>\\w+)\\s+CP\\b");

	/** "if the cost to play Livia didn't include CP of 3 or more different Elements, put Livia into the Break Zone." (9-099R) */
	private static final Pattern KEPT_BY_ELEMENTS = Pattern.compile("(?i)\\bif\\s+the\\s+cost\\s+to\\s+(?:cast|play)\\s+(?<who>[^.]+?)\\s+didn't\\s+include"
			+ "\\s+CP\\s+of\\s+(?<n>\\d+)\\s+or\\s+more\\s+different\\s+Elements,\\s+put\\s+\\k<who>\\s+into\\s+the\\s+Break\\s+Zone\\b");

	/**
	 * Something a card does as it enters only where its cost was paid with the Elements {@code met} accepts, which takes at least
	 * {@code elements} of them: what it {@code does}, that condition aside, or {@code null} for staying on the field ({@link #KEPT_BY_ELEMENTS}).
	 */
	private record ElementPayoff(int elements, Predicate<Set<String>> met, String does) {}

	private static List<ElementPayoff> elementPayoffs(CardData card) {
		List<ElementPayoff> out = new ArrayList<>();
		for (AutoAbility fa : AutoAbilityTriggers.ownArrivals(card)) {
			String text = fa.effectText().trim();
			int least = fa.castPaymentMinElements();
			Matcher kept = KEPT_BY_ELEMENTS.matcher(text), one = PAID_WITH_ONE_ELEMENT.matcher(text), many = PAID_WITH_ELEMENTS.matcher(text);
			if (least > 0) {
				out.add(new ElementPayoff(least, paid -> paid.size() >= least, text));
			} else if (kept.find()) {
				int n = Integer.parseInt(kept.group("n"));
				out.add(new ElementPayoff(n, paid -> paid.size() >= n, null));
			} else if (one.find()) {
				String element = one.group("element");
				out.add(new ElementPayoff(1, paid -> paid.size() == 1 && paid.iterator().next().equalsIgnoreCase(element), withoutClause(text, one)));
			} else if (many.find() && !"less".equalsIgnoreCase(many.group("cmp"))) {
				int n = Integer.parseInt(many.group("n"));
				boolean exactly = many.group("cmp") == null;
				out.add(new ElementPayoff(n, paid -> exactly ? paid.size() == n : paid.size() >= n, withoutClause(text, many)));
			}
		}
		return out;
	}

	/** {@code text} without the clause {@code m} matched in it: "choose 1 Forward. Break it." */
	private static String withoutClause(String text, Matcher m) {
		String rest = text.substring(m.end()).replaceFirst("^\\s*,\\s*", "");
		return rest.isEmpty() ? text : text.substring(0, m.start()) + Character.toUpperCase(rest.charAt(0)) + rest.substring(1);
	}

	private static final Pattern READIES_ITS_FORWARDS = Pattern.compile("(?i)^activate\\s+all\\s+the\\s+Forwards\\s+you\\s+control\\.$");

	/**
	 * Whether what {@code card} does as it enters for the Elements paid is worth one hand card more to P2 as the board stands. What lasts
	 * for the turn is good for an attack still to come; a break, for a Forward that can be broken.
	 */
	private boolean worthOneCardMore(ElementPayoff payoff, CardData card) {
		String does = payoff.does();
		if (does == null) return true;
		if (READIES_ITS_FORWARDS.matcher(does).matches()) return mw.p2ForwardStates.contains(CardState.DULL);
		if (AbilityTiming.RAISES_ITS_POWER.matcher(does).find() && !(attacksToCome() && (AbilityTiming.givesHaste(does) || !p2AttackSlots().isEmpty()))) return false;
		if (does.endsWith(". Break it.") && p1Combatants().stream().filter(t -> choiceReaches(does, card, t, false)).allMatch(t -> unbreakable(t) || stepsOut(t))) return false;
		return mw.autoAbilityTriggers.arrivalWorthACard(does, card, false);
	}

	/**
	 * How many of {@code card}'s clauses on the Elements paid for it go P2's way with those of {@code paid}. One
	 * for "2 or less" is a price (16-074C Cactuar's point of damage), and goes its way unmet.
	 */
	private static int elementClausesMet(CardData card, Set<String> paid) {
		int met = 0, elements = paid.size();
		for (Matcher m = PAID_WITH_ONE_ELEMENT.matcher(card.textEn()); m.find(); )
			if (elements == 1 && paid.iterator().next().equalsIgnoreCase(m.group("element"))) met++;
		for (Matcher m = PAID_WITH_ELEMENTS.matcher(card.textEn()); m.find(); ) {
			int n = Integer.parseInt(m.group("n"));
			if (m.group("cmp") == null ? elements == n : m.group("cmp").equalsIgnoreCase("more") ? elements >= n : elements > n) met++;
		}
		Matcher kept = KEPT_BY_ELEMENTS.matcher(card.textEn());
		if (kept.find() && elements >= Integer.parseInt(kept.group("n"))) met++;
		return met;
	}

	/**
	 * Swaps a planned payment for {@code card} for one of as many Backups and as many hand cards whose Elements meet more of
	 * what its text asks of them ({@link #elementClausesMet}), if there is one, and none that would have it harm a Forward of
	 * P2's. Then, for each thing it does only for certain Elements that is worth it ({@link #worthOneCardMore}) and still to be paid
	 * for, for one of one hand card more. Pays as many as cost no more than a second Forward, removed from the game besides the one
	 * that is broken (26-061H Ajido-Marujido).
	 */
	private void spreadOverElements(CardData card, int reducedCost, int excludeHandIdx, int reservedHandIdx,
			List<Integer> outBackups, Map<Integer, String> outBackupElems, List<Integer> outDiscards, Map<Integer, String> outDiscardElems) {
		if (!card.castElementsAllowed().isEmpty()) return;
		CardData[] payable = p2CpBackups();
		List<CardData> hand = mw.gameState.getP2Hand(), kept = keptInHand();
		Set<String> ldGrants = mw.lightDarkDiscardGrants(false);
		List<Integer> slots = mw.backupSlotsToDull(false).stream()
				.filter(bi -> p2BackupCanPay(payable, bi) && mw.costs.backupMayPay(payable[bi], card.cpBackupElement())).toList();
		List<Integer> cards = card.cpBackupElement() != null ? List.of() : IntStream.range(0, hand.size())
				.filter(i -> i != excludeHandIdx && i != reservedHandIdx && !isKept(kept, hand.get(i)) && CpPaymentUtils.canDiscardForCp(hand.get(i), ldGrants))
				.boxed().sorted(discardOrder(hand)).toList();
		Set<String> paid = elementsPaid(card, outBackups, outBackupElems, outDiscards, outDiscardElems);
		ElementPayment planned = new ElementPayment(List.copyOf(outBackups), Map.copyOf(outBackupElems), List.copyOf(outDiscards), Map.copyOf(outDiscardElems), paid);
		ElementPayment better = planned;
		List<ElementPayoff> payoffs = elementPayoffs(card);
		List<ElementPayoff> harmful = payoffs.stream().filter(p -> p.does() != null && leastItsOwnSideLoses(card, p.does()) > 0).toList();
		ToIntFunction<Set<String>> gain = elements -> elementClausesMet(card, elements) - 2 * (int) harmful.stream().filter(p -> p.met().test(elements)).count();
		for (List<Integer> b : combinations(slots, outBackups.size()))
			for (List<Integer> d : combinations(cards, outDiscards.size())) {
				ElementPayment pays = elementPayment(card, reducedCost, payable, b, d);
				if (pays != null && gain.applyAsInt(pays.elements()) > gain.applyAsInt(better.elements())) better = pays;
			}
		int reach = elementsInReach(card, payable, slots, cards), toRemove = elementsFor(card, "remove it from the game");
		for (ElementPayoff payoff : payoffs) {
			if (harmful.contains(payoff) || payoff.elements() == toRemove || payoff.elements() > reach || payoff.met().test(better.elements()) || !worthOneCardMore(payoff, card)) continue;
			int most = better.gives().size() + 1, met = elementClausesMet(card, better.elements());
			ElementPayment more = leastPayment(card, reducedCost, payable, slots, cards, better.gives().size(), given -> given.size() <= most,
					elements -> payoff.met().test(elements) && elementClausesMet(card, elements) > met);
			if (more != null) better = more;
		}
		if (toRemove > 0 && toRemove <= reach && better.elements().size() < toRemove) {
			ForwardTarget second = takenBesidesTheBreak(card);
			int spare = second == null ? 0 : costOf(second), least = better.gives().size(), leastCost = costOfHand(better.gives());
			ElementPayment removes = second == null && paysP1ToBeBroken(card, 1) == null ? null
					: leastPayment(card, reducedCost, payable, slots, cards, least, given -> given.size() <= least + 1 || costOfHand(given) - leastCost <= spare,
							elements -> elements.size() >= toRemove);
			if (removes != null) better = removes;
		}
		if (better == planned) return;
		outBackups.clear();
		outBackups.addAll(better.dulls());
		outBackupElems.clear();
		outBackupElems.putAll(better.dullElems());
		outDiscards.clear();
		outDiscards.addAll(better.gives());
		outDiscardElems.clear();
		outDiscardElems.putAll(better.giveElems());
	}

	/** The summed printed cost of the cards at {@code indices} of P2's hand. */
	private int costOfHand(List<Integer> indices) {
		return indices.stream().mapToInt(i -> mw.gameState.getP2Hand().get(i).cost()).sum();
	}

	/**
	 * The payment for {@code card} out of {@code slots} and {@code cards} of the Elements {@code wanted}: the fewest hand cards, {@code least}
	 * of them or more, that P2 {@code mayGive}, and then the fewest Backups; {@code null} for none.
	 */
	private ElementPayment leastPayment(CardData card, int reducedCost, CardData[] payable, List<Integer> slots, List<Integer> cards, int least,
			Predicate<List<Integer>> mayGive, Predicate<Set<String>> wanted) {
		for (int d = least; d <= cards.size(); d++) {
			List<List<Integer>> given = combinations(cards, d).stream().filter(mayGive).toList();
			for (int b = 0; b <= slots.size() && !given.isEmpty(); b++)
				for (List<Integer> dulled : combinations(slots, b))
					for (List<Integer> gives : given) {
						ElementPayment pays = elementPayment(card, reducedCost, payable, dulled, gives);
						if (pays != null && wanted.test(pays.elements())) return pays;
					}
		}
		return null;
	}

	/** The most different Elements a payment for {@code card} out of {@code slots} and {@code cards} could be of ({@link #elementsPaid}). */
	private int elementsInReach(CardData card, CardData[] payable, List<Integer> slots, List<Integer> cards) {
		Set<String> reach = new HashSet<>();
		List<String> asked = List.of(p2CastElements(card));
		for (int bi : slots) {
			reach.add(payable[bi].elements()[0]);
			asked.stream().filter(e -> p2BackupProduces(payable[bi], e, card)).forEach(reach::add);
		}
		for (int di : cards) {
			CardData given = mw.gameState.getP2Hand().get(di);
			reach.add(given.elements()[0]);
			asked.stream().filter(given::containsElement).forEach(reach::add);
		}
		return reach.size();
	}

	/** A payment in P2's Backups to dull and hand cards to give, the Element each is booked to, and the Elements it is of. */
	private record ElementPayment(List<Integer> dulls, Map<Integer, String> dullElems, List<Integer> gives, Map<Integer, String> giveElems,
			Set<String> elements) {}

	/** Paying {@code card}'s {@code reducedCost} with all of {@code dulls} and {@code gives}, or {@code null} where they do not cover it. */
	private ElementPayment elementPayment(CardData card, int reducedCost, CardData[] payable, List<Integer> dulls, List<Integer> gives) {
		List<CardData> hand = mw.gameState.getP2Hand();
		String[] elems = p2CastElements(card);
		int[] cp = Arrays.stream(elems).mapToInt(mw.gameState::getP2CpForElement).toArray();
		Map<Integer, String> be = new LinkedHashMap<>(), de = new LinkedHashMap<>();
		for (int bi : dulls) be.put(bi, bookedTo(e -> p2BackupProduces(payable[bi], e, card), elems, cp, 1));
		for (int di : gives) de.put(di, bookedTo(hand.get(di)::containsElement, elems, cp, 2));
		Map<String, Integer> made = p2PlannedCp(card, elems, dulls, be, gives, de);
		if (!p2CanAfford(reducedCost, elems, Arrays.stream(elems).mapToInt(made::get).toArray(), made.getOrDefault("", 0), p2CastElementsNeeded(card))) return null;
		return new ElementPayment(dulls, be, gives, de, elementsPaid(card, dulls, be, gives, de));
	}

	/** The one of {@code elems} a source that {@code produces} is booked to, counted into {@code cp}; the first for one that makes none of them. */
	private static String bookedTo(Predicate<String> produces, String[] elems, int[] cp, int makes) {
		int ei = p2BestElementFor(produces, elems, cp);
		if (produces.test(elems[ei])) cp[ei] += makes;
		return elems[ei];
	}

	/** The Elements a planned payment is of, as {@link #executeP2HandPlay} records it. */
	private Set<String> elementsPaid(CardData card, List<Integer> dulls, Map<Integer, String> dullElems, List<Integer> discards, Map<Integer, String> discardElems) {
		Set<String> paid = new HashSet<>();
		for (int bi : dulls) paid.add(p2BackupProduces(mw.p2BackupCards[bi], dullElems.get(bi), card) ? dullElems.get(bi) : mw.p2BackupCards[bi].elements()[0]);
		for (int di : discards) {
			CardData d = mw.gameState.getP2Hand().get(di);
			paid.add(d.containsElement(discardElems.get(di)) ? discardElems.get(di) : d.elements()[0]);
		}
		return paid;
	}

	/** Every choice of {@code n} of {@code from}, the earlier ones first. */
	private static List<List<Integer>> combinations(List<Integer> from, int n) {
		if (n == 0) return List.of(List.of());
		List<List<Integer>> out = new ArrayList<>();
		for (int i = 0; i + n <= from.size(); i++)
			for (List<Integer> rest : combinations(from.subList(i + 1, from.size()), n - 1)) {
				List<Integer> one = new ArrayList<>(List.of(from.get(i)));
				one.addAll(rest);
				out.add(one);
			}
		return out;
	}

	/** The Elements whose CP {@code card}'s cast asks for: its own, or the ones it says alone may pay for it. */
	private static String[] p2CastElements(CardData card) {
		List<String> allowed = card.castElementsAllowed();
		return allowed.isEmpty() ? card.elements() : allowed.toArray(String[]::new);
	}

	/**
	 * How many of {@link #p2CastElements} P2's payment for {@code card} must include. Every cast needs at
	 * least 1 CP of each of the card's Elements, except a Light or Dark card and a card a field ability
	 * lets be paid with any Element (26-059R Llymlaen), which any CP pays for. A card held to certain
	 * Elements says itself how many of them it wants.
	 */
	private int p2CastElementsNeeded(CardData card) {
		if (!card.castElementsAllowed().isEmpty()) return card.castMinPaidElements();
		return card.isLightOrDark() || mw.isAnyElementCast(card, false) ? 0 : card.elements().length;
	}

	/**
	 * The CP a planned payment comes to in each of {@code elems}, P2's banked CP of them included, and
	 * under {@code ""} the CP of any other Element: what a source booked to an Element it cannot produce
	 * makes.
	 */
	private Map<String, Integer> p2PlannedCp(CardData cast, String[] elems, List<Integer> backups,
			Map<Integer, String> backupElems, List<Integer> discards, Map<Integer, String> discardElems) {
		Map<String, Integer> cp = new LinkedHashMap<>();
		for (String e : elems) cp.put(e, mw.gameState.getP2CpForElement(e));
		for (int b : backups)
			cp.merge(p2BackupProduces(mw.p2BackupCards[b], backupElems.get(b), cast) ? backupElems.get(b) : "", 1, Integer::sum);
		for (int d : discards)
			cp.merge(mw.gameState.getP2Hand().get(d).containsElement(discardElems.get(d)) ? discardElems.get(d) : "", 2, Integer::sum);
		return cp;
	}

	/** The search behind {@link #p2PlanPayment}: sources added in order of preference until the cost is met. */
	private boolean p2PickPayment(CardData card, int reducedCost, int excludeHandIdx, int reservedHandIdx,
			List<Integer> outBackups, Map<Integer, String> outBackupElems,
			List<Integer> outDiscards, Map<Integer, String> outDiscardElems) {
		// The printed payment restrictions, read as the payment dialog and P1's affordability check
		// read them. "You can only pay with Lightning CP to cast Sakura." leaves Lightning the only
		// Element and no off-Element source, Wol 9-121L's list leaves four; "… produced by
		// [Lightning] Backups …" rules out every discard and, when an Element is named, every Backup
		// not of it.
		String[] elems          = p2CastElements(card);
		boolean  offElementPays = card.castElementsAllowed().isEmpty();
		String   backupElemOnly = card.cpBackupElement();
		boolean  discardsPay    = backupElemOnly == null;
		int[] simCp = new int[elems.length];
		for (int ei = 0; ei < elems.length; ei++)
			simCp[ei] = mw.gameState.getP2CpForElement(elems[ei]);
		int anyCp = 0;
		int needed = p2CastElementsNeeded(card);

		if (p2CanAfford(reducedCost, elems, simCp, anyCp, needed)) return true;

		// Phase 1a: dull backups whose element matches at least one required element.
		// Prefer less-versatile (fewer matching elements) backups first.
		List<Integer> matchingBackups = new ArrayList<>();
		List<Integer> offColorBackups = new ArrayList<>();
		CardData[] payable = p2CpBackups();
		for (int bi : mw.backupSlotsToDull(false)) {
			CardData bk = payable[bi];
			if (!p2BackupCanPay(payable, bi)) continue;
			if (!mw.costs.backupMayPay(bk, backupElemOnly)) continue;
			boolean matches = false;
			for (String e : elems) if (p2BackupProduces(bk, e, card)) { matches = true; break; }
			if (matches) matchingBackups.add(bi);
			else if (offElementPays) offColorBackups.add(bi);
		}
		matchingBackups.sort(Comparator.comparingInt(bi ->
				(int) Arrays.stream(elems)
						.filter(e -> p2BackupProduces(payable[bi], e, card)).count()));
		for (int bi : matchingBackups) {
			if (p2CanAfford(reducedCost, elems, simCp, anyCp, needed)) break;
			CardData bk = payable[bi];
			int ei = p2BestElementFor(e -> p2BackupProduces(bk, e, card), elems, simCp);
			simCp[ei] += 1;
			outBackups.add(bi);
			outBackupElems.put(bi, elems[ei]);
		}
		if (p2CanAfford(reducedCost, elems, simCp, anyCp, needed)) return true;

		// Phase 1b: dull off-color backups — their CP counts toward total but not per-element
		// minimums.  Assign to elems[0] so payP2CostViaBackupsAndDiscards deposits correctly.
		for (int bi : offColorBackups) {
			if (p2CanAfford(reducedCost, elems, simCp, anyCp, needed)) break;
			anyCp += 1;
			outBackups.add(bi);
			outBackupElems.put(bi, elems[0]);
		}
		if (p2CanAfford(reducedCost, elems, simCp, anyCp, needed)) return true;

		// Phase 2: discard cheapest matching-element hand cards (Light/Dark only via field grant).
		List<CardData> hand = mw.gameState.getP2Hand();
		Set<String> ldGrants = mw.lightDarkDiscardGrants(false);
		List<Integer> discardable = new ArrayList<>();
		List<Integer> offColorDiscards = new ArrayList<>();
		List<CardData> kept = keptInHand();
		for (int i = 0; i < hand.size() && discardsPay; i++) {
			if (i == excludeHandIdx || i == reservedHandIdx) continue;
			CardData c = hand.get(i);
			if (isKept(kept, c)) continue;
			if (!CpPaymentUtils.canDiscardForCp(c, ldGrants)) continue;
			boolean matches = false;
			for (String e : elems) if (c.containsElement(e)) { matches = true; break; }
			if (matches)             discardable.add(i);
			else if (offElementPays) offColorDiscards.add(i);
		}
		discardable.sort(discardOrder(hand));
		for (int di : discardable) {
			CardData dc = hand.get(di);
			int ei = p2BestElementFor(dc::containsElement, elems, simCp);
			simCp[ei] += 2;
			outDiscards.add(di);
			outDiscardElems.put(di, elems[ei]);
			if (p2CanAfford(reducedCost, elems, simCp, anyCp, needed)) return true;
		}

		// Phase 2b: off-color discards — their CP counts toward total but not per-element
		// minimums (mirrors Phase 1b).  Assign to elems[0] so payP2CostViaBackupsAndDiscards
		// deposits correctly; the spend phase drains and clears that bucket.
		offColorDiscards.sort(discardOrder(hand));
		for (int di : offColorDiscards) {
			if (p2CanAfford(reducedCost, elems, simCp, anyCp, needed)) break;
			anyCp += 2;
			outDiscards.add(di);
			outDiscardElems.put(di, elems[0]);
		}
		return p2CanAfford(reducedCost, elems, simCp, anyCp, needed);
	}

	/**
	 * Returns true when {@code cpByElemIdx} (CP of each of the card's Elements) plus
	 * {@code anyCp} (CP of other Elements) covers {@code cost}.
	 *
	 * <p>With {@code needsEachElement} every one of the card's Elements must also have at least
	 * 1 CP of its own. That holds for a single-Element card as much as a multi-Element one: a
	 * cost-2 Lightning Forward cannot be paid by discarding one Water card for 2 Water CP.
	 */
	static boolean p2CanAfford(int cost, String[] elems, int[] cpByElemIdx, int anyCp, boolean needsEachElement) {
		return p2CanAfford(cost, elems, cpByElemIdx, anyCp, needsEachElement ? elems.length : 0);
	}

	/** As above, with the number of the Elements that must each have CP of their own. */
	static boolean p2CanAfford(int cost, String[] elems, int[] cpByElemIdx, int anyCp, int minElements) {
		if (cost <= 0) return true;
		int total = anyCp, paid = 0;
		for (int ei = 0; ei < elems.length; ei++) {
			if (cpByElemIdx[ei] >= 1) paid++;
			total += cpByElemIdx[ei];
		}
		return paid >= minElements && total >= cost;
	}

	/**
	 * Whether P2's Backup {@code bk} can produce CP of {@code elem} towards casting {@code card}, or
	 * towards an ability when that is {@code null}: {@link MainWindow#cpElementsOf}.
	 */
	private boolean p2BackupProduces(CardData bk, String elem, CardData card) {
		return mw.cpElementsOf(bk, false, card).contains(elem);
	}

	/**
	 * Returns the index into {@code elems} that a CP source should contribute to, among the
	 * Elements {@code produces} accepts, preferring those still short of their minimum of 1 CP.
	 */
	private static int p2BestElementFor(java.util.function.Predicate<String> produces, String[] elems, int[] simCp) {
		int bestEi = -1;
		int maxPriority = Integer.MIN_VALUE;
		for (int ei = 0; ei < elems.length; ei++) {
			if (!produces.test(elems[ei])) continue;
			// Deficit below minimum gets positive priority; surplus gets negative
			int priority = simCp[ei] < 1 ? (1 - simCp[ei]) : -simCp[ei];
			if (priority > maxPriority) { maxPriority = priority; bestEi = ei; }
		}
		return bestEi >= 0 ? bestEi : 0;
	}

	// ── OpponentController: decision requests ────────────────────────────
	//
	// The AI knows its answer immediately, so each of these runs its callback before returning.
	// A networked opponent will answer these same calls later, off a socket read.

	@Override
	public void requestBlocker(int effectiveAttackerPower, ForwardTarget attacker, boolean forcedBlock,
	                           Consumer<ForwardTarget> onChosen) {
		ForwardTarget block = takePlannedBlock(attacker);
		if (block == null) block = chooseBlocker(effectiveAttackerPower, attacker, forcedBlock);
		onChosen.accept(block != null ? block : lastBlock(blockCandidates(attacker)));
	}

	/**
	 * The block a combat trick readied against {@code attacker} ({@link #makeWinningBlock}), while
	 * its Forward is still a legal blocker and no Forward is compelled to block instead — or
	 * {@code null}. Taken once, whatever the answer.
	 */
	private ForwardTarget takePlannedBlock(ForwardTarget attacker) {
		PlannedBlock plan = plannedBlock;
		plannedBlock = null;
		if (plan == null || attacker == null || mw.autoAbilityTriggers.fieldCardData(attacker) != plan.attacker()) return null;
		ForwardTarget slot = mw.findFieldSlot(plan.blocker(), false);
		List<ForwardTarget> cands = blockCandidates(attacker);
		if (slot == null || !cands.contains(slot)) return null;
		for (ForwardTarget t : cands)
			if (mw.forwardCompelledToBlock(mw.autoAbilityTriggers.fieldCardData(t), plan.attacker())) return null;
		return slot;
	}

	@Override
	public void requestPartyBlocker(List<Integer> attackerIndices, int combinedPower,
	                                boolean forcedBlock, Consumer<Integer> onChosen) {
		ForwardTarget block = choosePartyBlocker(attackerIndices, forcedBlock);
		if (block == null) {
			List<ForwardTarget> able = partyBlockCandidates(attackerIndices);
			block = blockerThatTakesItsFoes(able, attackerIndices.stream().map(code -> mw.partyMember(true, code)).toList());
			if (block == null) block = lastBlock(able);
		}
		onChosen.accept(block == null ? null : (Integer) block.slotCode());
	}

	@Override
	public void requestPartyBlockerDamage(List<Integer> attackerIndices, int blockerPower,
	                                      Consumer<Map<Integer, Integer>> onAssigned) {
		onAssigned.accept(mw.p2AiBuildDamageMap(attackerIndices, blockerPower));
	}

	@Override
	public void holdPriority(PriorityWindow window, Runnable onPass, Runnable onActed) {
		if (cancelled || mw.gameState.isP1GameOver()) return;
		if (playInWindow(window, null)) {
			// The play goes on the Stack, or onto the field with abilities of its own to trigger. Once the
			// board has settled, priority is the turn player's again: P1's, or its own, and then it is asked
			// again as the Main Phase loop asks again after a play.
			step(onActed != null ? () -> leaveWindow(onActed) : () -> holdPriority(window, onPass, null));
			return;
		}
		leaveWindow(onPass);
	}

	/** Gives up priority in a window and runs {@code next}. */
	private void leaveWindow(Runnable next) {
		// A trick's aim not taken by now was never going to be: it must not reach a later choice.
		mw.aiAimedTarget = null;
		mw.aiAimedNext = null;
		mw.aiAimedNumber = null;
		mw.aiDeclaredActions = null;
		next.run();
	}

	// ── Priority outside its own Main Phase ──────────────────────────────

	/** Set while P2 answers one of P1's Stack entries, which the held trick ({@link #heldTrick}) does not stand in the way of. */
	private boolean answeringStack = false;

	/**
	 * Makes at most one play outside P2's own Main Phase loop — in {@code window} on P1's turn, in a
	 * combat window of P2's own turn, or on P1's Stack {@code entry} on either turn — and returns
	 * whether it made one. The one place every such play is chosen; the caller asks again once P2 has
	 * priority again in the window ({@link #holdPriority}: on P1's turn, when P1 has passed again) or the
	 * Stack comes back to the entry ({@link #respondToStack}), until this answers {@code false}.
	 *
	 * <p>On P1's turn: a reactive "the damage becomes 0" shield ({@link #activateReactiveShield}), a ban on
	 * attacks ({@link #barP1Attacks}), Back Attack, combat tricks, removal, a shield of its own against an
	 * attack that has got through ({@link #shieldItself}), and a borrowed Summon about to lapse
	 * ({@link #castExpiringSummon}). On P2's own turn: combat tricks after P1 blocks its attacker
	 * ({@link #playOwnCombatTrick}), and after damage a Forward that comes straight back ({@link #comeStraightBack}).
	 * In a battle on either: a Forward that takes its foe with it
	 * ({@link #breakWithItsFoe}), one that leaves the game out of a battle it would lose
	 * ({@link #stepOutOfBattle}), and a last use of one that is lost ({@link #useBeforeItFalls}). On a Stack entry: the self-bounce save
	 * ({@link #saveFromStackEntry}), the answers of decision 7, and the answer to P1's trick in a
	 * battle on P2's turn ({@link #answerBattleTrick}). A play that leaves nothing on the Stack — a
	 * Back Attack Character, say — is a play all the same, and the Stack window asks again after it.
	 *
	 * @param entry the P1 Stack entry being answered, for {@link PriorityWindow#STACK_RESPONSE};
	 *              {@code null} for every other window
	 */
	boolean playInWindow(PriorityWindow window, StackEntry entry) {
		if (window == PriorityWindow.STACK_RESPONSE) {
			answeringStack = true;
			try {
				return saveFromStackEntry(entry) || answerStackEntry(entry) || answerBattleTrick(entry);
			} finally {
				answeringStack = false;
			}
		}
		// The battle's damage is dealt, so nothing that weighs one is asked. With lethal on the board the next attack comes first.
		if (window == PriorityWindow.DAMAGE_DEALT)
			return mw.gameState.getCurrentPlayer() == GameState.Player.P2 && lethalOpener() == null && comeStraightBack(() -> {});
		if (mw.gameState.getCurrentPlayer() == GameState.Player.P2)
			return playOwnCombatTrick(window) || breakWithItsFoe(window) || useWhileAttacking(window) || stepOutOfBattle(window) || useBeforeItFalls(window);
		return activateReactiveShield() || barP1Attacks(window) || playBackAttack(window) || playCombatTrick(window)
				|| breakWithItsFoe(window) || stepOutOfBattle(window) || useBeforeItFalls(window) || playRemoval(window) || shieldItself(window) || castExpiringSummon(window);
	}

	/** Set while P2 weighs an ability as its attack is declared, a block of P1's still to come. */
	private boolean blockToCome = false;

	/**
	 * Once an attack of P2's is declared, and again once it is blocked or not, uses an ability that can be used only
	 * while a card or a party of its own attacks (25-073L Zack, 23-040L Adelle), judged as the Main Phase judges the
	 * others ({@link #p2HoldsAbility}), and returns whether it did.
	 */
	private boolean useWhileAttacking(PriorityWindow window) {
		if (window != PriorityWindow.ATTACK_DECLARED && window != PriorityWindow.BLOCK_DECLARED) return false;
		blockToCome = window == PriorityWindow.ATTACK_DECLARED;
		try {
			return useOwnAbility((ability, card) -> needsAnAttack(ability), () -> {});
		} finally {
			blockToCome = false;
		}
	}

	/** Whether P1 has a Forward that could block the attack P2 has just declared. */
	private boolean mayYetBeBlocked() {
		return blockToCome && mw.p2DeclaredAttackers.stream().map(c -> mw.findFieldSlot(c, false)).filter(Objects::nonNull)
				.anyMatch(slot -> !mw.p1BlockersAgainst(slot).isEmpty());
	}

	// ── Bans on P1's attacks ─────────────────────────────────────────────

	/** A way P2 could keep the {@code barred} of P1's Forwards from attacking this turn; {@code number} is the cost it would name. */
	private record BanPlay(CardData card, ActionAbility ability, ForwardTarget slot, AbilityCp cp, Integer number, List<ForwardTarget> barred, int worth) {}

	/**
	 * As P1's Attack Phase opens, uses an ability that keeps Forwards from attacking this turn
	 * ({@link AbilityTiming#ban}), and returns whether it did. One that costs only CP is worth it for a
	 * Forward that would get through: P2 has no block that survives it. One that costs a card, only where
	 * P1 could otherwise force lethal this turn and with it could not. Not one whose CP a better answer
	 * to the same attack wants ({@link #answersAttack}).
	 */
	private boolean barP1Attacks(PriorityWindow window) {
		if (window != PriorityWindow.ATTACK_PREPARATION || mw.gameState.getCurrentPlayer() != GameState.Player.P1) return false;
		List<ForwardTarget> coming = p1Combatants().stream().filter(mw::p1CouldAttackWith)
				.sorted(Comparator.comparingInt(this::costOf).thenComparingInt(t -> mw.fieldForwardPower(true, t.zone(), t.idx())).reversed()).toList();
		if (coming.isEmpty()) return false;
		List<ForwardTarget> through = coming.stream().filter(t -> !survivesABlockOf(t)).toList();
		boolean losing = p1ForcesLethalNow(List.of());
		List<BanPlay> plays = new ArrayList<>();
		forEachFieldAbility((slot, card, ability) -> {
			AbilityTiming.Ban ban = AbilityTiming.ban(ability.effectText());
			AbilityCp cp = ban == null ? null : planAbilityCp(ability, card);
			if (cp == null || stakeOf(ability, card, cp) < 0) return;
			boolean spends = cardsSpent(cp) + cardsGiven(ability) > 0 || costSpendsSource(ability, card);
			for (List<ForwardTarget> barred : barredBy(ban, ability, card, coming, through)) {
				int reached = (int) barred.stream().filter(through::contains).count();
				boolean saves = losing && !p1ForcesLethalNow(barred);
				if (spends ? !saves : !saves && (reached == 0 || spoilsAnAnswer(cp, slot, ability, barred.get(0)))) continue;
				plays.add(new BanPlay(card, ability, slot, cp, ban.which() == AbilityTiming.Barred.OF_A_COST ? costOf(barred.get(0)) : null,
						barred, reached + (saves ? 100 : 0)));
			}
		});
		plays.sort(Comparator.comparingInt((BanPlay b) -> -b.worth()).thenComparingInt(b -> cardsSpent(b.cp()) + cardsGiven(b.ability()))
				.thenComparingInt(b -> b.ability().cpCost().size()));
		for (BanPlay b : plays) {
			List<CardData> barred = b.barred().stream().map(mw.autoAbilityTriggers::fieldCardData).toList();
			mw.logEntry("[P2] Activates ability: " + b.card().name() + " — " + b.ability().effectText()
					+ reasoning(" (to keep " + barred.stream().map(CardData::name).collect(Collectors.joining(" and ")) + " from attacking)"));
			mw.aiAimedTarget = barred.get(0);
			mw.aiAimedNext   = barred.size() > 1 ? barred.get(1) : null;
			mw.aiAimedNumber = b.number();
			if (activate(b.ability(), b.card(), mw.abilityCostDull(b.slot()), b.cp())) return true;
			mw.aiAimedTarget = null;
			mw.aiAimedNext   = null;
			mw.aiAimedNumber = null;
			logAbandonedActivation(b.card());
		}
		return false;
	}

	/**
	 * The sets of P1's {@code coming} attackers that {@code ability} on {@code source}, a {@code ban}, could
	 * keep from attacking, dearest first in each: what its choice takes — of those that get {@code through}
	 * where it can, and any one or two others — all of one cost, all up to one, or all but the one P1 would still
	 * attack with, the dearest that gets through.
	 */
	private List<List<ForwardTarget>> barredBy(AbilityTiming.Ban ban, ActionAbility ability, CardData source,
			List<ForwardTarget> coming, List<ForwardTarget> through) {
		List<List<ForwardTarget>> out = new ArrayList<>();
		switch (ban.which()) {
			case UP_TO_A_COST -> out.add(coming.stream().filter(t -> costOf(t) <= ban.n()).toList());
			case ALL_BUT_ONE  -> {
				ForwardTarget still = through.isEmpty() ? coming.get(0) : through.get(0);
				out.add(coming.stream().filter(t -> !t.equals(still)).toList());
			}
			case OF_A_COST    -> coming.stream().map(this::costOf).distinct()
					.forEach(n -> out.add(coming.stream().filter(t -> costOf(t) == n).toList()));
			case CHOSEN       -> {
				List<ForwardTarget> able = coming.stream()
						.filter(t -> choiceReaches(ability.effectText(), source, t, ability.isSpecial())).toList();
				out.add(able.stream().filter(through::contains).limit(ban.n()).toList());
				for (ForwardTarget a : able) {
					out.add(List.of(a));
					if (ban.n() > 1) for (ForwardTarget b : able.subList(able.indexOf(a) + 1, able.size())) out.add(List.of(a, b));
				}
			}
		}
		out.removeIf(List::isEmpty);
		return out;
	}

	/** Whether P2 has a Forward that could block P1's {@code attacker} and survive, as the board stands. */
	private boolean survivesABlockOf(ForwardTarget attacker) {
		return chooseBlocker(mw.fieldForwardPower(true, attacker.zone(), attacker.idx()), attacker) != null
				|| blockCandidates(attacker).stream().anyMatch(f -> battle(fighterAt(f, attacker), fighterAt(attacker, f))[0]);
	}

	/** Whether P2 could deal with P1's {@code attacker} once it attacks: a removal that breaks it, a Back Attack that does or blocks it and lives. */
	private boolean answersAttack(ForwardTarget attacker) {
		if (!availableRemoval(attacker).isEmpty()) return true;
		List<CardData> hand = mw.gameState.getP2Hand();
		if (mw.p2CastLimitReached()) return false;
		for (int i = 0; i < hand.size(); i++) {
			CardData c = hand.get(i);
			if (c.hasTrait(CardData.Trait.BACK_ATTACK) && !c.isSummon() && castableOnOpponentsTurn(c)
					&& (mw.autoAbilityTriggers.arrivalRemoves(c, false) != null || ambushBlocks(c, attacker))
					&& planCast(c, i, false) != null) return true;
		}
		return false;
	}

	/** Whether paying {@code cp} for {@code ability} at {@code slot} leaves P2 without the {@link #answersAttack answer} it has to {@code attacker}. */
	private boolean spoilsAnAnswer(AbilityCp cp, ForwardTarget slot, ActionAbility ability, ForwardTarget attacker) {
		if (!answersAttack(attacker)) return false;
		Set<Integer> used = new HashSet<>(cp.dulls());
		if (slot.zone() == ForwardTarget.CardZone.BACKUP && ability.requiresDull()) used.add(slot.idx());
		return !withoutBackups(used, () -> answersAttack(attacker));
	}

	/**
	 * Whether P1's Forwards that can still attack this turn, but for the {@code held}, force lethal on P2
	 * through the blockers it has now, however it blocks — {@link #p1ForcesLethalNextTurn}, for this turn.
	 */
	private boolean p1ForcesLethalNow(Collection<ForwardTarget> held) {
		if (mw.cannotLoseTheGame(false)) return false;
		int hits = CPUOptional.LOSING_DAMAGE - mw.gameState.getP2DamageZone().size();
		List<ForwardTarget> attackers = p1Combatants().stream().filter(t -> mw.p1CouldAttackWith(t) && !held.contains(t)).toList();
		if (attackers.size() < hits) return false;
		List<ForwardTarget> blockers = new ArrayList<>();
		List<List<ForwardTarget>> legal = new ArrayList<>();
		for (ForwardTarget a : attackers) {
			List<ForwardTarget> l = blockCandidates(a);
			legal.add(l);
			for (ForwardTarget b : l) if (!blockers.contains(b)) blockers.add(b);
		}
		int able = blockers.size();
		int[] cover = addStandIns(blockers);
		boolean[][] canBlock = new boolean[attackers.size()][blockers.size()];
		for (int a = 0; a < attackers.size(); a++)
			for (int b = 0; b < able; b++) canBlock[a][b] = legal.get(a).contains(blockers.get(b));
		List<Fighter> af = new ArrayList<>(), bf = new ArrayList<>();
		for (ForwardTarget t : attackers) {
			CardData standIn = mw.damageRedirectStandIn(mw.autoAbilityTriggers.fieldCardData(t), true);
			af.add(aloneAt(t).coveredBy(standIn == null ? null : aloneAt(mw.findFieldSlot(standIn, true))));
		}
		for (ForwardTarget t : blockers) bf.add(withBlockTriggers(aloneAt(t), mw.autoAbilityTriggers.fieldCardData(t)));
		return CombatMath.lethalOpener(af, bf, canBlock, cover, hits) >= 0;
	}

	// ── The last point of damage ─────────────────────────────────────────

	/** Whether one more point of damage loses P2 the game, with nothing about to make it 0. */
	private boolean losesToOneMore() { return losesTo(1); }

	/** Whether {@code points} more points of damage, dealt at once, lose P2 the game, with nothing about to make them 0. */
	private boolean losesTo(int points) {
		return mw.gameState.getP2DamageZone().size() + points >= CPUOptional.LOSING_DAMAGE
				&& !mw.cannotLoseTheGame(false) && !mw.p2Turn.nextDamageZero;
	}

	private static final Pattern DAMAGED_THIS_MUCH_OR_LESS = Pattern.compile("(?i)\\bIf\\s+you\\s+have\\s+received\\s+(\\d+)\\s+points?\\s+of\\s+damage\\s+or\\s+less,");

	/** The points of damage {@code text} deals P2, resolving for it: none where P2 has received more than it asks for (18-078R Cindy). */
	private int pointsDealtToP2(String text) {
		Matcher most = DAMAGED_THIS_MUCH_OR_LESS.matcher(text);
		return most.find() && mw.gameState.getP2DamageZone().size() > Integer.parseInt(most.group(1)) ? 0 : CPUOptional.selfDamageIn(text);
	}

	/** Whether the points of damage {@code text} deals P2, resolving for it, lose it the game (2-146H Fusoya). */
	private boolean losesTheGame(String text) {
		int points = pointsDealtToP2(text);
		return points > 0 && losesTo(points);
	}

	/** Whether {@code card}, a Summon or a Character entering P2's field, deals P2 its last point of damage (11-011R Dadaluma). */
	private boolean losesByEntering(CardData card) {
		if (card.isSummon()) return losesTheGame(card.summonEffect());
		return losesAsTheTurnEnds(card) || mw.autoAbilityTriggers.selfEntryAbilitiesOnBlink(card, false, card).stream().map(AutoAbility::effectText)
				.anyMatch(t -> !OFFERS.matcher(t).find() && losesTheGame(t));
	}

	/** "At the end of each of your turns, if you control 1 or less Job Rebel, Leon deals you 1 point of damage." (24-090L) */
	private static final Pattern PUNISHES_FEW_OF_A_JOB = Pattern.compile("(?i)\\bAt\\s+the\\s+end\\s+of\\s+each\\s+of\\s+your\\s+turns,\\s+if\\s+you\\s+control\\s+"
			+ "(?<n>\\d+)\\s+or\\s+less\\s+Job\\s+(?<job>[^,.]+),\\s+[^.]*?\\bdeals\\s+you\\s+(?<points>\\d+)\\s+points?\\s+of\\s+damage\\b");

	/** Whether {@code card}, on P2's field beside what is there now, deals P2 its last point of damage as the turn ends. */
	private boolean losesAsTheTurnEnds(CardData card) {
		Matcher m = PUNISHES_FEW_OF_A_JOB.matcher(card.textEn() == null ? "" : card.textEn());
		if (!m.find() || !losesTo(Integer.parseInt(m.group("points")))) return false;
		String job = m.group("job").trim();
		return mw.fieldCards(false).stream().filter(c -> mw.meetsJobFilterEffective(c, job)).count()
				+ (CardFilters.meetsJobFilter(card, job) ? 1 : 0) <= Integer.parseInt(m.group("n"));
	}

	/** "Choose 1 Forward. …": anybody's, and one has to be chosen. */
	private static final Pattern HAS_TO_CHOOSE_A_FORWARD = Pattern.compile("(?i)^choose\\s+1\\s+Forward\\.\\s");
	/** "Place 1 Petrification Counter on it": a Forward that neither attacks nor blocks (22-034H Medusa). */
	private static final Pattern PETRIFIES = Pattern.compile("(?i)\\bplace\\s+1\\s+Petrification\\s+Counter\\s+on\\s+it\\b");

	/**
	 * Whether P2 is better off keeping {@code card}, a Character, in hand for now: it would lose the game by entering
	 * ({@link #losesByEntering}), or has to choose a Forward to harm with none of P1's to choose, and the least that
	 * costs P2 — {@code card} itself, where it is the only one — is worth more than half of what it brings (27-073R Ardyn).
	 */
	private boolean regretsEntering(CardData card) {
		if (losesByEntering(card)) return true;
		if (card.isSummon()) return false;
		if (cannotBeKept(card) || regretsItsElements(card)) return true;
		int damage = mw.gameState.getP2DamageZone().size();
		return mw.autoAbilityTriggers.selfEntryAbilitiesOnBlink(card, false, card).stream()
				.filter(fa -> fa.damageThreshold() <= damage && HAS_TO_CHOOSE_A_FORWARD.matcher(fa.effectText().trim()).find())
				.anyMatch(fa -> 2 * leastItsOwnSideLoses(card, fa.effectText().trim()) > card.cost());
	}

	/**
	 * Whether the Elements P2 would pay for {@code card} with are the wrong ones to cast it for: too few to keep it on the field
	 * (9-099R Livia), or so many that it has to harm a Forward with none of P1's to choose (14-055C Lezaford), at the same loss
	 * as in {@link #regretsEntering}.
	 */
	private boolean regretsItsElements(CardData card) {
		List<ElementPayoff> payoffs = elementPayoffs(card);
		int at = payoffs.isEmpty() ? -1 : MainWindow.identityIndexOf(mw.gameState.getP2Hand(), card);
		P2Plan plan = at < 0 ? null : planCast(card, at, false);
		if (plan == null) return false;
		Set<String> paid = elementsPaid(card, plan.dullBackups(), plan.backupElements(), plan.discardIndices(), plan.discardElements());
		return payoffs.stream().anyMatch(p -> p.does() == null ? !p.met().test(paid)
				: p.met().test(paid) && 2 * leastItsOwnSideLoses(card, p.does()) > card.cost());
	}

	/**
	 * "if you don't control a Card Name Maria and if you don't pay 《2》, put Leon into the Break Zone." (28-056C): what keeps a card
	 * on the field as it enters — a card of a name or Job, or else a price.
	 */
	private static final Pattern KEPT_AT_A_PRICE = Pattern.compile("(?i)^if\\s+you\\s+don't\\s+"
			+ "(?:control\\s+an?\\s+(?:(?<job>Job)|Card\\s+Name)\\s+(?<who>[^,.]+?)(?:\\s+other\\s+than\\s+[^,.]+?)?(?:\\s+and\\s+if\\s+you\\s+don't|,\\s+you)\\s+)?"
			+ "(?:pay\\s+《(?<pay>\\d+|C)》|remove\\s+(?<n>\\d+)\\s+(?<element>\\w+)\\s+cards\\s+from\\s+your\\s+Break\\s+Zone\\s+from\\s+the\\s+game)"
			+ "(?:,|\\s+or)\\s+put\\s+[^.]+?\\s+into\\s+the\\s+Break\\s+Zone\\.$");

	/** "choose 2 Backups you control. Remove them, and all the Forwards and Monsters opponent controls from the game." (21-074L Neo Exdeath) */
	private static final Pattern GIVES_BACKUPS_FOR_ALL_OF_THEIRS = Pattern.compile("(?i)^choose\\s+\\d+\\s+Backups\\s+you\\s+control\\.\\s+Remove\\s+them,"
			+ "\\s+and\\s+all\\s+the\\s+Forwards\\s+and\\s+Monsters\\s+opponent\\s+controls\\s+from\\s+the\\s+game\\.$");

	/**
	 * Whether {@code card}, cast from P2's hand, would go straight to the Break Zone for want of what keeps it on the field
	 * ({@link #KEPT_AT_A_PRICE}), after what its cast takes — or would take Backups of P2's with nothing of P1's to take with them.
	 */
	private boolean cannotBeKept(CardData card) {
		for (String effect : AutoAbilityTriggers.ownArrivalEffects(card)) {
			if (GIVES_BACKUPS_FOR_ALL_OF_THEIRS.matcher(effect).matches() && mw.p1ForwardCards.isEmpty() && mw.p1MonsterCards.isEmpty()) return true;
			Matcher m = KEPT_AT_A_PRICE.matcher(effect);
			if (!m.matches()) continue;
			String who = m.group("who");
			if (who != null && mw.fieldCards(false).stream().anyMatch(c -> m.group("job") != null ? mw.meetsJobFilterEffective(c, who)
					: CardFilters.meetsCardNameFilter(c, who))) continue;
			int idx = mw.gameState.getP2Hand().indexOf(card);
			P2Plan plan = idx < 0 ? null : planCast(card, idx, false);
			if (plan == null) continue;
			List<CardData> hand = mw.gameState.getP2Hand();
			if ("C".equalsIgnoreCase(m.group("pay"))) {
				if (mw.playerCrystals(false) < 1) return true;
			} else if (m.group("pay") != null) {
				long active = IntStream.range(0, mw.p2BackupCards.length)
						.filter(i -> mw.p2BackupCards[i] != null && mw.p2BackupStates[i] == CardState.ACTIVE && !plan.dullBackups().contains(i)).count();
				if (active + (long) CP_PER_CARD * (hand.size() - 1 - plan.discardIndices().size()) < Integer.parseInt(m.group("pay"))) return true;
			} else {
				long there = Stream.concat(mw.gameState.getP2BreakZone().stream(), plan.discardIndices().stream().map(hand::get))
						.filter(c -> c.containsElement(m.group("element"))).count();
				if (there < Integer.parseInt(m.group("n"))) return true;
			}
		}
		return false;
	}

	/** The printed cost of the least of its own that {@code text}, as {@code card} enters, has P2 lose; 0 where it may choose one of P1's, or loses none. */
	private int leastItsOwnSideLoses(CardData card, String text) {
		if (p1Combatants().stream().anyMatch(t -> choiceReaches(text, card, t, false))) return 0;
		Consumer<GameContext> effect = ActionResolver.parse(text, card);
		if (effect == null) return 0;
		GameContext ctx = new GameContextImpl(mw, false, false);
		boolean petrifies = PETRIFIES.matcher(text).find() || REMOVES_CHOSEN.matcher(text).find();
		int least = Integer.MAX_VALUE;
		for (ForwardTarget t : p2ForwardSlots()) {
			if (!choiceReaches(text, card, t, false)) continue;
			DamageForecast.Hit hit = petrifies ? null : DamageForecast.on(t, effect, ctx, null);
			boolean lost = petrifies || hit != null && !unbreakable(t) && mw.fieldForwardBreakableBy(false, t.zone(), t.idx(), hit.damage() + hit.powerLost());
			least = Math.min(least, lost ? costOf(t) : 0);
		}
		if (card.isForward() && HAS_TO_CHOOSE_A_FORWARD.matcher(text).find()) {
			DamageForecast.Hit hit = petrifies ? null : DamageForecast.on(new ForwardTarget(false, mw.p2ForwardCards.size(), ForwardTarget.CardZone.FORWARD), effect, ctx, null);
			boolean lost = petrifies || hit != null && hit.damage() + hit.powerLost() >= card.power();
			least = Math.min(least, lost ? card.cost() : 0);
		}
		return least == Integer.MAX_VALUE ? 0 : least;
	}

	private static final Pattern OFFERS = Pattern.compile("(?i)\\byou\\s+may\\b");

	/** A shield P2 could put on itself now ({@link AbilityTiming#shieldsItsPlayer}), and what it gives up for it: {@link #stakeOf(ActionAbility, CardData, AbilityCp)}. */
	private record SelfShield(CardData card, ActionAbility ability, ForwardTarget slot, AbilityCp cp, int stake) {}

	/** The cheapest {@link SelfShield} P2 has — with {@code free}, only one that costs it no card, the one that takes the damage included — or {@code null}. */
	private SelfShield selfShield(boolean free) {
		List<SelfShield> out = new ArrayList<>();
		forEachFieldAbility((slot, card, ability) -> {
			int taken = AbilityTiming.shieldsItsPlayer(ability.effectText(), card.name());
			AbilityCp cp = taken < 0 ? null : planAbilityCp(ability, card);
			int stake = cp == null ? -1 : stakeOf(ability, card, cp);
			if (stake < 0) return;
			boolean falls = taken > 0 && mw.fieldForwardBreakableBy(false, slot.zone(), slot.idx(), taken);
			if (free && (falls || cardsSpent(cp) + cardsGiven(ability) > 0)) return;
			out.add(new SelfShield(card, ability, slot, cp, stake + (falls ? card.cost() : 0)));
		});
		return out.stream().min(Comparator.comparingInt(SelfShield::stake)).orElse(null);
	}

	/**
	 * Once an attack of P1's has gone unblocked, has "the next damage dealt to you becomes 0" in place of the
	 * damage, and returns whether it did: at the cost of a card, or of the Forward that takes it, only to
	 * stay in the game.
	 */
	private boolean shieldItself(PriorityWindow window) {
		if (window != PriorityWindow.BLOCK_DECLARED || mw.p2HasBlocked || mw.p2DeclaredBlocker != null || mw.p2BlockingIdx >= 0
				|| mw.p2Turn.nextDamageZero || mw.survivingDeclaredAttackers(true).isEmpty()) return false;
		SelfShield shield = selfShield(!losesToOneMore());
		if (shield == null) return false;
		mw.logEntry("[P2] Activates ability: " + shield.card().name() + " — " + shield.ability().effectText());
		if (activate(shield.ability(), shield.card(), mw.abilityCostDull(shield.slot()), shield.cp())) return true;
		logAbandonedActivation(shield.card());
		return false;
	}

	/**
	 * The block that keeps P2 in the game when nothing else does: of the {@code able} blockers, none of which
	 * outlives the attack, the cheapest — {@code null} when the attack is not the last point of damage, or a
	 * {@link SelfShield} stops it for less.
	 */
	private ForwardTarget lastBlock(List<ForwardTarget> able) {
		if (able.isEmpty() || !losesToOneMore()) return null;
		ForwardTarget cheapest = able.stream().min(Comparator.comparingInt(this::costOf).thenComparingInt(this::blockStake)).get();
		SelfShield shield = selfShield(false);
		if (shield != null && shield.stake() < costOf(cheapest)) return null;
		explain("[P2] " + mw.autoAbilityTriggers.fieldCardData(cheapest).name() + " blocks: one more point of damage loses the game");
		return cheapest;
	}

	// ── A Forward that takes its foe with it ─────────────────────────────

	/** The ability of P2's Forward at {@code t} that breaks it along with what it fights ({@link AbilityTiming#breaksWithItsFoe}), if it could use it now, else {@code null}. */
	private ActionAbility breaksWithItsFoe(ForwardTarget t) {
		if (t.zone() != ForwardTarget.CardZone.FORWARD) return null;
		int i = t.idx();
		CardData card = mw.p2ForwardCards.get(i);
		if (mw.lostAbilitiesCards.contains(card)) return null;
		for (ActionAbility ability : mw.autoAbilityTriggers.actingAbilities(card, false))
			if (AbilityTiming.breaksWithItsFoe(ability.effectText())
					&& mw.canActivateAbility(ability, mw.p2ForwardFrozen.get(i), mw.p2ForwardStates.get(i), mw.p2ForwardPlayedOnTurn.get(i), card, false)
					&& planAbilityCp(ability, card) != null) return ability;
		return null;
	}

	/** The printed cost of those of P1's {@code foes} that can be broken. */
	private int breakableCost(List<ForwardTarget> foes) {
		return foes.stream().filter(f -> !unbreakable(f)).mapToInt(this::costOf).sum();
	}

	/**
	 * After a block on either turn, breaks a Forward of P2's along with what it blocks or is blocked by (2-114C
	 * Ninja) — every member of a party it blocks — and returns whether it did: when that takes more of P1's
	 * than the battle would, by more than P2 loses that the battle would have left it.
	 */
	private boolean breakWithItsFoe(PriorityWindow window) {
		if (window != PriorityWindow.BLOCK_DECLARED) return false;
		boolean defending = mw.gameState.getCurrentPlayer() == GameState.Player.P1;
		List<ForwardTarget> ours = new ArrayList<>(), foes = new ArrayList<>();
		if (defending) {
			if (mw.p2BlockingIdx < 0 || mw.p2BlockingIdx >= mw.p2ForwardCards.size()) return false;
			ours.add(new ForwardTarget(false, mw.p2BlockingIdx, ForwardTarget.CardZone.FORWARD));
			for (CardData a : mw.blockedAttackers(false)) foes.add(mw.findFieldSlot(a, true));
		} else {
			for (CardData a : mw.p2DeclaredAttackers) ours.add(mw.findFieldSlot(a, false));
			if (mw.p1DeclaredBlocker != null) foes.add(mw.findFieldSlot(mw.p1DeclaredBlocker, true));
		}
		ours.removeIf(Objects::isNull);
		foes.removeIf(Objects::isNull);
		if (foes.isEmpty()) return false;
		for (ForwardTarget own : ours) {
			ActionAbility ability = breaksWithItsFoe(own);
			if (ability == null) continue;
			CardData card = mw.p2ForwardCards.get(own.idx());
			boolean falls;
			int taken;
			if (ours.size() == 1 && foes.size() == 1) {
				boolean[] fought = battle(fighterAt(own, foes.get(0)), fighterAt(foes.get(0), own));
				falls = !fought[0];
				taken = fought[1] ? 0 : costOf(foes.get(0));
			} else {
				// A party deals its power together, to one Forward or, shared out by the blocker, from it.
				int ourPower = ours.stream().mapToInt(t -> mw.fieldForwardPower(false, t.zone(), t.idx())).sum();
				int theirPower = foes.stream().mapToInt(t -> mw.fieldForwardPower(true, t.zone(), t.idx())).sum();
				falls = defending && mw.fieldForwardBreakableBy(false, own.zone(), own.idx(), theirPower);
				taken = foes.stream().filter(f -> mw.fieldForwardBreakableBy(true, f.zone(), f.idx(), ourPower)).mapToInt(this::costOf).max().orElse(0);
			}
			AbilityCp cp = planAbilityCp(ability, card);
			int gained = breakableCost(foes) - taken, lost = falls ? 0 : card.cost();
			if (gained <= lost || !worth(gained - lost, stakeOf(ability, card, cp))) continue;
			mw.logEntry("[P2] Activates ability: " + card.name() + " — " + ability.effectText());
			if (activate(ability, card, mw.abilityCostDull(own), cp)) return true;
			logAbandonedActivation(card);
		}
		return false;
	}

	/** Of the {@code able} blockers, one worth less than P1's {@code attackers} that would take them all with it ({@link #breakWithItsFoe}), or {@code null}. */
	private ForwardTarget blockerThatTakesItsFoes(List<ForwardTarget> able, List<ForwardTarget> attackers) {
		return able.stream().filter(t -> breaksWithItsFoe(t) != null && breakableCost(attackers) > costOf(t))
				.min(Comparator.comparingInt(this::costOf)).orElse(null);
	}

	// ── Combat tricks (cpu-decisions.md OT 5) ────────────────────────────

	/**
	 * A P2 Forward a combat trick has readied to block {@code attacker}: the block
	 * {@link #requestBlocker} makes when the attack reaches the block step, which
	 * {@link #chooseBlocker} would not see — it reads power alone, not First Strike or a shield.
	 */
	private record PlannedBlock(CardData blocker, CardData attacker) {}
	private PlannedBlock plannedBlock = null;

	/**
	 * What damage sets off about a Forward beyond its amount: whether it breaks whatever Forward it
	 * damages (27-125S Luso), whether it breaks whatever Forward damages it (17-082R Lich), whether any
	 * damage breaks it (22-020R Vallaide's grant), and whether it {@code stands} against all three, which break
	 * without dealing damage.
	 */
	record Touch(boolean breaksWhatItHits, boolean breaksWhatHitsIt, boolean breaksOnceHit, boolean stands) {
		static final Touch NONE = new Touch(false, false, false, false);

		/** One that breaks whatever it damages from here on. */
		Touch deadly() { return new Touch(true, breaksWhatHitsIt, breaksOnceHit, stands); }
	}

	/**
	 * One side of a battle, as it stands or as a trick would leave it. Its {@code cover} is whoever is
	 * dealt its damage in its place (Daisy 18-060H), {@code null} when it takes its own: a covered
	 * Forward outlives any damage and strikes back at a First Strike, and what its side stands to lose
	 * in the battle is the cover. Boosts, power loss and breaks still reach the Forward itself.
	 *
	 * <p>{@code across} is a cover on the other side of the battle, for the next damage alone (22-037R
	 * Alexander): this side has nothing to lose by that damage, and the other loses the cover — the
	 * Forward it fights with, when the cover is {@link #FOE}.
	 */
	record Fighter(int power, int damage, boolean firstStrike, boolean shielded, Fighter cover, boolean across, Touch touch) {
		/** The {@code cover} of one whose damage is dealt back to the Forward fighting it. */
		static final Fighter FOE = new Fighter(Integer.MAX_VALUE / 2, 0, false, true);

		Fighter(int power, int damage, boolean firstStrike, boolean shielded) {
			this(power, damage, firstStrike, shielded, Touch.NONE);
		}

		Fighter(int power, int damage, boolean firstStrike, boolean shielded, Touch touch) {
			this(power, damage, firstStrike, shielded, null, false, touch);
		}

		private Fighter as(int power, int damage, boolean firstStrike, boolean shielded) {
			return new Fighter(power, damage, firstStrike, shielded, cover, across, touch);
		}

		/** With {@code t} played on it; one that {@link CombatTrick#turns} damage, onto the one it fights. */
		Fighter with(CombatTrick t) {
			Fighter f = raised(t.power(), t.firstStrike(), t.shield());
			if (t.reduces() > 0) f = f.as(f.power, f.damage - t.reduces(), f.firstStrike, f.shielded);
			if (t.deadly()) f = f.touching(f.touch.deadly());
			if (t.taker() != null) f = f.coveredBy(t.taker());
			return t.turns() ? f.turnedOnto(FOE) : f;
		}

		/** Its next blow taken as {@code by} harder: as if that much more damage were on whoever takes it already. */
		Fighter struckHarder(int by) {
			return by == 0 ? this : new Fighter(power, damage + by, firstStrike, shielded,
					cover == null || cover == FOE ? cover : cover.struckHarder(by), across, touch);
		}

		Fighter raised(int by, boolean givesFirstStrike, boolean shields) {
			return as(power + by, damage, firstStrike || givesFirstStrike, shielded || shields);
		}

		Fighter touching(Touch t) { return new Fighter(power, damage, firstStrike, shielded, cover, across, t); }

		Fighter coveredBy(Fighter by) { return new Fighter(power, damage, firstStrike, shielded, by, false, touch); }

		/** Its next damage dealt to {@code other} of the other side; {@link #FOE} for the one it fights. */
		Fighter turnedOnto(Fighter other) { return new Fighter(power, damage, firstStrike, shielded, other, true, touch); }

		/**
		 * As it stands once dealt {@code dmg} — on its cover, which covers it no more if that breaks it, or
		 * if it is one on the other side.
		 */
		Fighter struck(int dmg) {
			if (across) return coveredBy(null);
			if (cover == null) return as(power, falls(dmg, false) ? Math.max(damage + dmg, power) : damage + dmg, firstStrike, shielded);
			Fighter c = cover.struck(dmg);
			return coveredBy(c.gone() ? null : c);
		}

		/** Whether {@code dmg} dealt to it is enough to break this Forward itself. */
		boolean falls(int dmg) { return cover == null && !shielded && damage + dmg >= power; }

		/**
		 * Whether {@code dmg} dealt to it breaks this Forward itself, by its amount or by what it sets off
		 * ({@link Touch}); {@code deadly} when whoever deals it breaks what it damages.
		 */
		boolean falls(int dmg, boolean deadly) {
			return falls(dmg) || cover == null && !shielded && !touch.stands() && (deadly || touch.breaksOnceHit()) && feels(dmg);
		}

		/** Whether any of {@code dmg} dealt to it gets past what lessens its next damage, kept as damage below 0. */
		private boolean feels(int dmg) { return dmg > 0 && damage + dmg > 0; }

		/** Whether {@code dmg} dealt to it breaks a card of its side: itself, or its cover ({@link #falls(int, boolean)}). */
		boolean loses(int dmg, boolean deadly) { return cover == null ? falls(dmg, deadly) : !across && cover.falls(dmg, deadly); }

		/** Whether dealing it, or its cover, {@code dmg} gets the dealer broken (17-082R Lich). */
		boolean breaksItsDealer(int dmg) {
			return cover == null ? touch.breaksWhatHitsIt() && feels(dmg) : !across && cover.breaksItsDealer(dmg);
		}

		/** As {@code r} leaves it: damage on it, power lost, or broken — unless it cannot be. */
		Fighter weakenedBy(Removal r) {
			return switch (r.kind()) {
				case DAMAGE     -> struck(r.amount());
				case POWER_LOSS -> as(power - r.amount(), damage, firstStrike, shielded);
				case POWER_BECOMES -> as(r.amount(), damage, firstStrike, shielded);
				case POWER_HALVES -> as(Removal.halved(power), damage, firstStrike, shielded);
				case BREAK      -> shielded ? this : as(power, Math.max(damage, power), firstStrike, false);
			};
		}

		/**
		 * Whether it has left the field before any battle: no power left (put into the Break Zone,
		 * which "cannot be broken" does not stop), or damage up to its power.
		 */
		boolean gone() {
			return power <= 0 || (!shielded && damage >= power);
		}
	}

	/**
	 * The Character at {@code t} as a fighter: power, damage on it, First Strike, "cannot be broken" —
	 * the traits read on whichever row it fights from, a Monster or Backup acting as a Forward too —
	 * and whoever takes its damage for it ({@link #takerOf}).
	 */
	private Fighter fighterAt(ForwardTarget t) {
		ForwardTarget taker = takerOf(t);
		if (taker.equals(t)) return aloneAt(t);
		return taker.isP1() == t.isP1() ? aloneAt(t).coveredBy(aloneAt(taker)) : aloneAt(t).turnedOnto(aloneAt(taker));
	}

	/** {@link #fighterAt} as it fights the Character at {@code foe}: {@link #facing}. */
	private Fighter fighterAt(ForwardTarget t, ForwardTarget foe) {
		return facing(fighterAt(t), t, foe);
	}

	/**
	 * {@code f}, the Character at {@code t}, in a battle with the one at {@code foe}: where the damage
	 * dealt to {@code f} is dealt to whoever takes the foe's, it comes back on the foe in that battle.
	 */
	private Fighter facing(Fighter f, ForwardTarget t, ForwardTarget foe) {
		return f.across() && takerOf(t).equals(takerOf(foe)) ? f.turnedOnto(Fighter.FOE) : f;
	}

	/**
	 * The card the side of the Character at {@code t}, fighting as {@code f}, stands to lose in a battle
	 * with {@code foe}, fighting as {@code g}: the one that takes its damage, or another of its side its
	 * own damage comes back on — of the two, the one that falls, and the dearer where both do.
	 */
	private CardData atStake(ForwardTarget t, Fighter f, ForwardTarget foe, Fighter g) {
		ForwardTarget own = takerOf(t), back = takerOf(foe);
		if (own.isP1() != t.isP1()) own = t;
		boolean backFalls = back.isP1() == t.isP1() && !back.equals(own) && g.across() && g.cover().falls(f.power(), f.touch().breaksWhatItHits());
		boolean takesBack = backFalls && (!f.loses(g.power(), g.touch().breaksWhatItHits()) || costOf(back) > costOf(own));
		return mw.autoAbilityTriggers.fieldCardData(takesBack ? back : own);
	}

	/** Where the next damage dealt to the Forward at {@code t} lands: itself, or whoever is dealt it instead. */
	private ForwardTarget takerOf(ForwardTarget t) {
		return mw.damageResolver.takerOf(t);
	}

	/** The card at {@link #takerOf} {@code t}: what its side stands to lose by the damage dealt to it. */
	private CardData takerCard(ForwardTarget t) {
		return mw.autoAbilityTriggers.fieldCardData(takerOf(t));
	}

	/** {@link #fighterAt}, cover aside. */
	private Fighter aloneAt(ForwardTarget t) {
		return new Fighter(mw.fieldForwardPower(t.isP1(), t.zone(), t.idx()), mw.fieldCombatDamage(t.isP1(), t.zone(), t.idx()),
				mw.fieldForwardTrait(t.isP1(), t.zone(), t.idx(), CardData.Trait.FIRST_STRIKE),
				mw.fieldForwardTrait(t.isP1(), t.zone(), t.idx(), CardData.Trait.CANNOT_BE_BROKEN), touchOf(t));
	}

	/** What the damage the Character at {@code t} deals and is dealt sets off, as the board stands. */
	private Touch touchOf(ForwardTarget t) {
		CardData card = mw.fieldCombatant(t.isP1(), t.zone(), t.idx());
		return new Touch(mw.breaktouchBattleSet.contains(card) || mw.damageResolver.breaksWhatItDamages(card),
				mw.damageResolver.breaksItsDamager(card), mw.breakWhenDealtDamageSet.contains(card),
				mw.standsAgainstTouch(t));
	}

	/**
	 * Who comes out of a battle between P2's {@code mine} and P1's {@code theirs}:
	 * {@code [mine survives, theirs survives]}. Each deals its power to the other; one with First
	 * Strike the other lacks deals it first, and a Forward it breaks deals nothing back. A shielded
	 * Forward — "cannot be broken", or a "damage becomes 0" trick — is not broken, on either side.
	 * For a covered Forward it is the cover that survives or not: the card its side would lose. Damage
	 * dealt to one covered {@code across} is a loss to the side that deals it — on the dealer itself,
	 * beside what the other deals it, or on another card of its side.
	 *
	 * <p>What the damage sets off ({@link Touch}) breaks a Forward once both have dealt theirs, so it stops
	 * no blow: a First Strike that breaks what it hits, but not by its power, is struck back all the same.
	 */
	static boolean[] battle(Fighter mine, Fighter theirs) {
		// Each turning its damage back on the other, the first blow goes round to where it was aimed,
		// and that uses both up.
		if (mine.cover() == Fighter.FOE && theirs.cover() == Fighter.FOE)
			return battle(mine.coveredBy(null), theirs.coveredBy(null));
		Fighter[] f = { mine, theirs };
		int[] dealt = { 0, 0 };
		boolean[] hit = { false, false }, lost = { false, false }, deadly = { false, false };
		boolean together = mine.firstStrike() == theirs.firstStrike();
		int first = theirs.firstStrike() && !mine.firstStrike() ? 1 : 0;
		for (int by : new int[] { first, 1 - first }) {
			int foe = 1 - by;
			// Once a First Strike has broken either of them, nothing is dealt back.
			if (!together && by != first && (hit[by] && f[by].falls(dealt[by]) || hit[foe] && f[foe].falls(dealt[foe]))) continue;
			if (f[foe].across() && f[foe].cover() != Fighter.FOE) {
				lost[by] |= f[foe].cover().falls(f[by].power(), f[by].touch().breaksWhatItHits());
				continue;
			}
			int on = f[foe].across() ? by : foe;
			dealt[on] += f[by].power();
			hit[on] = true;
			deadly[on] |= f[by].touch().breaksWhatItHits() && f[by].power() > 0;
			lost[by] |= f[on].breaksItsDealer(f[by].power()) && !f[by].shielded() && !f[by].touch().stands();
		}
		for (int i = 0; i < 2; i++) lost[i] |= hit[i] && f[i].loses(dealt[i], deadly[i]);
		return new boolean[] { !lost[0], !lost[1] };
	}

	/** How damage two Forwards of opposite sides deal each other by an effect ends: whether the {@code foe} falls, and the printed cost that wins the striker's side. */
	record FightEnd(boolean foeFalls, int gain) {}

	/**
	 * What comes of the Character at {@code striker}, {@code boost} stronger, dealing damage equal to its power to
	 * the one at {@code foe}, and being {@code struckBack} by it. No battle: First Strike makes no difference, and
	 * neither does what a Forward does with battle damage.
	 */
	FightEnd fightEnd(ForwardTarget striker, ForwardTarget foe, boolean struckBack, int boost) {
		Fighter mine = facing(fighterAt(striker), striker, foe).raised(boost, false, false), theirs = fighterAt(foe, striker);
		boolean deadly = breaksByEffect(striker), theirsDeadly = breaksByEffect(foe);
		boolean back = theirs.across() && theirs.cover() == Fighter.FOE;
		boolean foeFalls = theirs.loses(mine.power(), deadly);
		boolean falls = theirs.breaksItsDealer(mine.power()) && !mine.shielded() && !mine.touch().stands()
				|| back && mine.loses(mine.power(), deadly) || struckBack && mine.loses(theirs.power(), theirsDeadly);
		int lost = falls ? costOf(takerOf(striker)) : 0;
		if (theirs.across() && !back && theirs.cover().falls(mine.power(), deadly)) lost += costOf(takerOf(foe));
		return new FightEnd(foeFalls, (foeFalls ? costOf(takerOf(foe)) : 0) - lost);
	}

	private boolean breaksByEffect(ForwardTarget t) {
		return mw.damageResolver.breaksWhatItDamages(mw.fieldCombatant(t.isP1(), t.zone(), t.idx()));
	}

	/** {@link #battle(Fighter, Fighter)} with what {@code trick} of P2's adds to the damage in it ({@code null}: nothing). */
	private static boolean[] battle(Fighter mine, Fighter theirs, CombatTrick trick) {
		if (trick == null) return battle(mine, theirs);
		boolean[] after = battle(mine.struckHarder(trick.exposes()), theirs.struckHarder(trick.raises()));
		return new boolean[] { after[0] && !trick.doomed(), after[1] };
	}

	/**
	 * {@code target} and {@code other}, the two sides of a battle, once {@code r} has reached
	 * {@code target}: damage {@link Fighter#across} turns away lands on the {@code other}, when that is
	 * who it is dealt to, and uses the turning up.
	 */
	private static Fighter[] weakened(Fighter target, Fighter other, Removal r) {
		boolean back = r.kind() == Removal.Kind.DAMAGE && target.across() && target.cover() == Fighter.FOE;
		return new Fighter[] { target.weakenedBy(r), back ? other.struck(r.amount()) : other };
	}

	/**
	 * A trick P2 could play now: what it is, what it does, how many cards it discards, and the play.
	 * {@code price} is what it has to win to be {@link #worth} playing: {@link #priceOf} an ability used
	 * from hand, {@link #stakeOf(ActionAbility, CardData, AbilityCp) what an ability on its field gives up},
	 * 0 for any other play. {@code guards} says it is an ability read as a {@link Protection}, whose worth
	 * against an effect {@link #protectionsFor} weighs.
	 */
	private record TrickPlay(String what, CombatTrick trick, int discards, int cost, int price, boolean guards, Runnable play) {
		TrickPlay(String what, CombatTrick trick, int discards, int cost, int price, Runnable play) {
			this(what, trick, discards, cost, price, false, play);
		}
	}

	/** Whether a play that wins P2 cards of {@code gained} printed cost, kept or taken, is worth its {@code price}. */
	private static boolean worth(int gained, int price) { return price == 0 || gained > price; }

	/** {@link #worth}, for a cancel: an even trade is worth it too, as it also spends what P1 paid for the entry; one that saves nothing is not. */
	private static boolean worthACancel(int gained, int price) { return gained > 0 && gained >= price; }

	/**
	 * The printed cost of what a play wins P2 in a battle that ends {@code without} it and {@code with}
	 * it ({@code [ours survives, theirs survives]}): {@code ours}, kept, and P1's {@code theirs}, taken.
	 */
	private static int gained(CardData ours, CardData theirs, boolean[] without, boolean[] with) {
		return (!without[0] && with[0] ? ours.cost() : 0) + (without[1] && !with[1] ? theirs.cost() : 0);
	}

	/** {@link #gained(CardData, CardData, boolean[], boolean[])} in {@code b}, fought by {@code mine} and {@code theirs}. */
	private int gained(Duel b, Fighter mine, Fighter theirs, boolean[] without, boolean[] with) {
		return gained(atStake(b.ours(), mine, b.foe(), theirs), atStake(b.foe(), theirs, b.ours(), mine), without, with);
	}

	/**
	 * Plays a combat trick in {@code window} on P1's turn when it decides a battle, and returns
	 * whether it did (decision 5):
	 * <ul>
	 *   <li>after P1 declares an attack P2 has no surviving blocker for — a trick that lets one of its
	 *       Forwards block and survive ({@link #makeWinningBlock}), or the block itself, with the trick to
	 *       follow it, when the trick dulls its Forward ({@link #plansBlockForTrick});</li>
	 *   <li>after the block — one that saves the blocker the battle would break, one that breaks the
	 *       attacker the battle would leave standing, or one that has a blocker lost either way take the
	 *       attacker along ({@link #winTheBlock}).</li>
	 * </ul>
	 * A trick is a Summon from hand, an action ability on P2's field or used from its hand (11-066C
	 * Antlion), or a Back Attack Character whose arrival is the trick, cheapest first; it may discard to
	 * pay, since it decides the battle. After the block a removal of the attacker counts as one ({@link #decide}).
	 */
	private boolean playCombatTrick(PriorityWindow window) {
		if (mw.gameState.getCurrentPlayer() != GameState.Player.P1) return false;
		if (window == PriorityWindow.ATTACK_DECLARED) return makeWinningBlock();
		if (window == PriorityWindow.BLOCK_DECLARED) return winTheBlock();
		return false;
	}

	private boolean makeWinningBlock() {
		ForwardTarget attacker = declaredP1Attacker();
		if (attacker == null) return false;
		CardData attackerCard = mw.autoAbilityTriggers.fieldCardData(attacker);
		if (plannedBlock != null && plannedBlock.attacker() == attackerCard) return false;
		int attackPower = mw.fieldForwardPower(true, attacker.zone(), attacker.idx());
		if (chooseBlocker(attackPower, attacker) != null) return false;
		List<ForwardTarget> cands = blockCandidates(attacker);
		// A Forward that survives the block already — by First Strike, or because it cannot be broken,
		// neither of which chooseBlocker reads — blocks for nothing: no trick is spent on it.
		for (ForwardTarget f : cands) {
			if (f.zone() != ForwardTarget.CardZone.FORWARD
					|| !battle(fighterAt(f, attacker), fighterAt(attacker, f))[0]) continue;
			CardData blocker = mw.autoAbilityTriggers.fieldCardData(f);
			explain("[P2] " + blocker.name() + " will block " + attackerCard.name() + ": it survives the battle");
			plannedBlock = new PlannedBlock(blocker, attackerCard);
			return false;
		}
		for (ForwardTarget f : cands) {
			if (f.zone() != ForwardTarget.CardZone.FORWARD) continue;
			Fighter mine = fighterAt(f, attacker), theirs = fighterAt(attacker, f);
			for (TrickPlay tp : availableTricks(f, attacker, true)) {
				Fighter readied = mine.with(tp.trick());
				boolean[] after = battle(readied, theirs, tp.trick());
				if (!after[0] || !worth(after[1] ? 0 : costOf(attacker), tp.price())) continue;
				if (mw.attackerPowerFilterExcludes(attackerCard, true, readied.power())) continue;
				if (mw.carriesHigherPowerBlockShield(attackerCard, true) && readied.power() > attackPower) continue;
				CardData blocker = mw.autoAbilityTriggers.fieldCardData(f);
				playTrick(tp, blocker, attackerCard, "so " + blocker.name() + " can block " + attackerCard.name() + " and survive");
				plannedBlock = new PlannedBlock(blocker, attackerCard);
				return true;
			}
		}
		ForwardTarget taker = blockerThatTakesItsFoes(cands, List.of(attacker));
		if (taker != null) {
			CardData blocker = mw.autoAbilityTriggers.fieldCardData(taker);
			explain("[P2] " + blocker.name() + " will block " + attackerCard.name() + ": it takes it along");
			plannedBlock = new PlannedBlock(blocker, attackerCard);
			return false;
		}
		if (plansBlockForTrick(cands, attacker, attackerCard)) return false;
		return readyABlocker(attacker, attackerCard);
	}

	/**
	 * Plans a block that loses as it stands, for a trick that wins it: one that dulls its Forward
	 * (11-066C Antlion), so it has to wait until the Forward has blocked, when {@link #winTheBlock} plays
	 * it. Only one that also breaks the attacker, and is {@link #worth} it.
	 */
	private boolean plansBlockForTrick(List<ForwardTarget> cands, ForwardTarget attacker, CardData attackerCard) {
		for (ForwardTarget f : cands) {
			if (f.zone() != ForwardTarget.CardZone.FORWARD) continue;
			Fighter mine = fighterAt(f, attacker), theirs = fighterAt(attacker, f);
			for (TrickPlay tp : availableTricks(f, attacker, false)) {
				if (!tp.trick().dulls() || !worth(costOf(attacker), tp.price())) continue;
				boolean[] after = battle(mine.with(tp.trick()), theirs, tp.trick());
				if (!after[0] || after[1]) continue;
				CardData blocker = mw.autoAbilityTriggers.fieldCardData(f);
				explain("[P2] " + blocker.name() + " will block " + attackerCard.name() + ": a trick after the block wins it");
				plannedBlock = new PlannedBlock(blocker, attackerCard);
				return true;
			}
		}
		return false;
	}

	private boolean winTheBlock() {
		Duel b = blockingDuel();
		return b != null && decide(b);
	}

	/** The battle in progress on P1's turn, once P2's Forward has blocked and until its damage is dealt, or {@code null}. */
	private Duel blockingDuel() {
		if (mw.attackSubStep == 3 || mw.p2BlockingIdx < 0 || mw.p2BlockedByAttacker == null) return null;
		ForwardTarget attacker = mw.findFieldSlot(mw.p2BlockedByAttacker, true);
		if (attacker == null || mw.p2BlockingIdx >= mw.p2ForwardCards.size()) return null;
		return new Duel(new ForwardTarget(false, mw.p2BlockingIdx, ForwardTarget.CardZone.FORWARD),
				mw.p2ForwardCards.get(mw.p2BlockingIdx), attacker, mw.autoAbilityTriggers.fieldCardData(attacker));
	}

	/**
	 * After the block, has P2's Forward in a battle it would not live through leave the game by its own ability, and returns
	 * whether it did: until the end of the turn ({@link AbilityTiming#stepsOut}), or to come straight back
	 * ({@link AbilityTiming#comesStraightBack}), a new card that is in no battle (rule 7.4) and does what it does as it arrives.
	 * Where the battle would break its foe too, only for more than the foe is worth.
	 */
	private boolean stepOutOfBattle(PriorityWindow window) {
		if (window != PriorityWindow.BLOCK_DECLARED) return false;
		Duel b = duelUnderWay();
		if (b == null || b.ours().zone() != ForwardTarget.CardZone.FORWARD) return false;
		Fighter mine = fighterAt(b.ours(), b.foe()), theirs = fighterAt(b.foe(), b.ours());
		boolean[] now = battle(mine, theirs);
		if (now[0] || atStake(b.ours(), mine, b.foe(), theirs) != b.oursCard()) return false;
		int forgone = now[1] ? 0 : costOf(b.foe());
		return leavesToSaveItself(b.ours(), forgone, "the battle", AbilityTiming::stepsOut)
				|| leavesToSaveItself(b.ours(), forgone - arrivalWorth(b.oursCard()), "the battle", (text, name) -> AbilityTiming.comesStraightBack(text, name) != null);
	}

	/** The battle of one against one in progress on either turn, blocked and not yet fought, or {@code null}. */
	private Duel duelUnderWay() {
		return mw.gameState.getCurrentPlayer() == GameState.Player.P2 ? ownDuel() : blockingDuel();
	}

	/**
	 * After the block, has P2's Character in a battle it is sure to lose, and that nothing wins or takes it out of, make the
	 * {@link #bestLastUse} of its own abilities, and returns whether it did. The attack stays blocked without its blocker, so
	 * giving the card up lets nothing through; but where it would take its foe along, only for more than that.
	 */
	private boolean useBeforeItFalls(PriorityWindow window) {
		if (window != PriorityWindow.BLOCK_DECLARED) return false;
		Duel b = duelUnderWay();
		if (b == null || mw.damageResolver.battleDamageWouldBeZero(b.foeCard()) || mw.escapedFromBattle.contains(b.oursCard())
				|| mw.escapedFromBattle.contains(b.foeCard()) || !takesDamageInFull(b.ours())) return false;
		Fighter mine = fighterAt(b.ours(), b.foe()), theirs = fighterAt(b.foe(), b.ours());
		boolean[] now = battle(mine, theirs);
		if (now[0] || atStake(b.ours(), mine, b.foe(), theirs) != b.oursCard()) return false;
		beyondSaving = Set.of(b.oursCard());
		damageByStaying = mw.damageResolver.battleDamageWouldBeZero(b.oursCard()) ? 0 : mine.power();
		FinalUse last;
		try {
			last = bestLastUse(Set.of(b.ours()), now[1] ? 0 : costOf(b.foe()) + CP_PER_CARD);
		} finally {
			beyondSaving = Set.of();
			damageByStaying = 0;
		}
		if (last == null) return false;
		mw.logEntry("[P2] Activates ability: " + last.card().name() + " — " + last.ability().effectText()
				+ reasoning(" — before the battle breaks it"));
		if (make(last)) return true;
		logAbandonedActivation(last.card());
		return false;
	}

	/**
	 * What a play of {@code price} and CP {@code cost} that has a battle end {@code after} in place of
	 * {@code now} ({@code [ours survives, theirs survives]}) is for, as the log puts it, or {@code null} when
	 * it is not {@link #worth} making: it saves {@code ours}, or breaks a {@code foe} that would have stood
	 * beside it — or, asked for a {@code trade}, has {@code ours}, lost either way, take a {@code foe} worth
	 * more than the play along.
	 */
	private static String whyPlay(CardData ours, CardData foe, boolean[] now, boolean[] after, int price, int cost, boolean trade) {
		if (trade) return !now[0] && !after[0] && now[1] && !after[1] && foe.cost() > Math.max(price, cost)
				? "to take " + foe.name() + " along with " + ours.name() : null;
		if (!worth(gained(ours, foe, now, after), price)) return null;
		return !now[0] && after[0] ? "to save " + ours.name()
				: now[0] && now[1] && after[0] && !after[1] ? "to break " + foe.name() : null;
	}

	/** Plays {@code tp} on {@code forward}, which fights {@code foe}, aiming its choices there ({@link #aim}). */
	private void playTrick(TrickPlay tp, CardData forward, CardData foe, String why) {
		mw.logEntry("[P2] Combat trick — " + tp.what() + reasoning(" " + why));
		aim(tp.trick(), forward, foe);
		tp.play().run();
	}

	/**
	 * Aims the choice of the play about to be made at {@code target} ({@link MainWindow#aiAimedTarget}),
	 * and, when it is a {@code trick} that turns damage, its second at {@code foe}.
	 */
	private void aim(CombatTrick trick, CardData target, CardData foe) {
		mw.aiAimedTarget = target;
		mw.aiAimedNext   = trick != null && trick.turns() ? foe : null;
	}

	/**
	 * The combat tricks P2 could play now that reach its Forward at {@code aimedAt}, cheapest first —
	 * fewest cards discarded, then lowest printed cost. With {@code beforeBlock}, none that dulls the
	 * Forward it is for: a dull Forward cannot block. One that turns damage onto a P1 Forward has to
	 * reach the one at {@code foe} as well ({@code null}: none of those).
	 */
	private List<TrickPlay> availableTricks(ForwardTarget aimedAt, ForwardTarget foe, boolean beforeBlock) {
		List<TrickPlay> out = new ArrayList<>();
		List<CardData> hand = mw.gameState.getP2Hand();
		if (!mw.p2CastLimitReached()) {
			for (int i = 0; i < hand.size(); i++) {
				CardData c = hand.get(i);
				List<WayToCast> ways = List.of();
				if (c.isSummon()) {
					if (mw.summonCastingBanned(false) || summonsWasted() || mw.summonCastBlocked(c, false) || !mw.castRestrictionMet(c, false)) continue;
					ways = waysToCast(c, i);
				} else if (c.hasTrait(CardData.Trait.BACK_ATTACK) && castableOnOpponentsTurn(c)) {
					ways = AutoAbilityTriggers.ownArrivalEffects(c).stream()
							.filter(e -> CombatTrick.of(e) != null).limit(1).map(e -> new WayToCast(e, null)).toList();
				}
				for (WayToCast way : ways) {
					CombatTrick trick = trickOn(way.text(), aimedAt);
					if (trick == null || (beforeBlock && trick.dulls())
							|| !trickReaches(way.text(), trick, c, aimedAt, foe, false, false)) continue;
					P2Plan plan = planCast(c, i, way);
					if (plan == null) continue;
					out.add(new TrickPlay(c.name() + (way.extra() == null ? "" : " with its extra cost"), trick, plan.cardsSpent(),
							c.cost(), stakeOf(plan), () -> executeP2HandPlay(plan)));
				}
			}
		}
		for (BorrowedCast b : borrowedSummons()) {
			CombatTrick trick = trickOn(b.text(), aimedAt);
			if (trick == null || (beforeBlock && trick.dulls())
					|| !trickReaches(b.text(), trick, b.card(), aimedAt, foe, false, false)) continue;
			out.add(new TrickPlay(b.what(), trick, b.plan().cardsSpent(), b.plan().reducedCost(), stakeOf(b.plan()), () -> execute(b)));
		}
		for (HandUse use : handUses()) {
			CombatTrick trick = trickOn(use.effect(), aimedAt);
			if (trick == null || (beforeBlock && trick.dulls())
					|| !trickReaches(use.effect(), trick, use.card(), aimedAt, foe, false, false)) continue;
			out.add(new TrickPlay(use.what(), trick, cardsSpent(use), use.ability().cpCost().size(), priceOf(use), () -> activate(use)));
		}
		addFieldAbilityTricks(out, aimedAt, foe, beforeBlock);
		if (foe != null) addMoves(out, aimedAt, foe);
		// Of two ways to make the same play, the one that reaches the rest of P2's Forwards as well, where it costs no more.
		boolean others = mw.p2ForwardCards.size() > 1;
		out.sort(Comparator.comparingInt(TrickPlay::discards).thenComparingInt(TrickPlay::cost).thenComparingInt(TrickPlay::price)
				.thenComparing(tp -> !others || tp.trick().subject() != null));
		return out;
	}

	/** The action abilities on P2's field, usable now, whose effect is a trick reaching {@code aimedAt}. */
	private void addFieldAbilityTricks(List<TrickPlay> out, ForwardTarget aimedAt, ForwardTarget foe, boolean beforeBlock) {
		for (int i = 0; i < mw.p2ForwardCards.size(); i++)
			addFieldAbilityTricks(out, aimedAt, foe, beforeBlock, new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD),
					mw.p2ForwardCards.get(i), mw.p2ForwardFrozen.get(i), mw.p2ForwardStates.get(i), mw.p2ForwardPlayedOnTurn.get(i));
		for (int i = 0; i < mw.p2BackupCards.length; i++)
			if (mw.p2BackupCards[i] != null)
				addFieldAbilityTricks(out, aimedAt, foe, beforeBlock, new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP),
						mw.p2BackupCards[i], mw.p2BackupFrozen[i], mw.p2BackupStates[i], mw.p2BackupPlayedOnTurn[i]);
		for (int i = 0; i < mw.p2MonsterCards.size(); i++)
			addFieldAbilityTricks(out, aimedAt, foe, beforeBlock, new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER),
					mw.p2MonsterCards.get(i), mw.p2MonsterFrozen.get(i), mw.p2MonsterStates.get(i), mw.p2MonsterPlayedOnTurn.get(i));
	}

	private void addFieldAbilityTricks(List<TrickPlay> out, ForwardTarget aimedAt, ForwardTarget foe, boolean beforeBlock,
			ForwardTarget slot, CardData card, boolean frozen, CardState state, int playedOn) {
		{
			if (card == null || mw.lostAbilitiesCards.contains(card)) return;
			for (ActionAbility ability : mw.autoAbilityTriggers.actingAbilities(card, false)) {
				String text = ability.effectText();
				CombatTrick trick = trickOn(text, aimedAt);
				boolean own = slot.equals(aimedAt);
				if (trick == null && own) trick = CombatTrick.ofSelf(text, card.name());
				if (trick == null) trick = CombatTrick.ofDoomed(text, own ? card.name() : null);
				Protection guard = Protection.of(text, card.name());
				if (trick == null && guard != null && covers(guard, text, card, slot, aimedAt, ability.isSpecial())) trick = guard.inBattle();
				CardData aimsElsewhere = null;
				if (trick == null && foe != null) {
					trick = damageTrick(text, card, slot, aimedAt, foe, ability.isSpecial());
					if (trick != null && aimsAtTheFoe(text, card)) aimsElsewhere = mw.autoAbilityTriggers.fieldCardData(foe);
				}
				List<String> declare = null;
				if (trick == null) {
					// A menu with a trick among its options (17-138S Rosa's +1000): that option, declared alone.
					for (String option : ActionResolverChoose.singleOptionMenuOptions(text, card)) {
						CombatTrick t = trickOn(option, aimedAt);
						if (t == null || (beforeBlock && t.dulls())) continue;
						trick = t;
						text = option;
						declare = List.of(option);
						break;
					}
				}
				if (trick == null || (beforeBlock && trick.dulls())) continue;
				// Dulling the Forward that has yet to block for its own trick leaves it unable to block;
				// one that has yet to attack will be dull from the attack by the time the trick is wanted.
				if ((beforeBlock || weighingAttack) && ability.requiresDull() && slot.equals(aimedAt)) continue;
				// Nor does it do anything for a Forward its own cost takes off the field.
				if (slot.equals(aimedAt) && costSpendsSource(ability, card)) continue;
				if (!mw.canActivateAbility(ability, frozen, state, playedOn, card, false)) continue;
				if (!trickReaches(text, trick, card, aimedAt, foe, ability.isSpecial(), false)) continue;
				AbilityCp cp = planAbilityCp(ability, card);
				if (cp == null) continue;
				int stake = stakeOf(ability, card, cp);
				if (stake < 0) continue;
				List<String> declared = declare;
				CardData aim = aimsElsewhere;
				out.add(new TrickPlay(card.name() + "'s ability", trick, cardsSpent(cp) + cardsGiven(ability), ability.cpCost().size(), stake,
						guard != null, () -> {
					mw.aiDeclaredActions = declared;
					if (aim != null) mw.aiAimedTarget = aim;
					activate(ability, card, mw.abilityCostDull(slot), cp);
					mw.aiDeclaredActions = null;
				}));
			}
		}
	}

	/**
	 * A use of an ability on P2's field that has the next damage dealt to one Forward of its own dealt to
	 * {@code taker}, another, instead ({@link AbilityTiming#movesDamageOnto}), and what it gives up for it:
	 * {@link #stakeOf(ActionAbility, CardData, AbilityCp)}.
	 */
	private record Move(CardData source, ActionAbility ability, ForwardTarget slot, ForwardTarget taker, AbilityCp cp, int stake) {}

	/** The {@link Move}s P2 could make now of the next damage dealt to its Forward at {@code t}; none when another card takes it already. */
	private List<Move> movesOf(ForwardTarget t) {
		if (t.isP1() || t.zone() != ForwardTarget.CardZone.FORWARD || !takerOf(t).equals(t)) return List.of();
		List<Move> out = new ArrayList<>();
		forEachFieldAbility((slot, card, ability) -> {
			AbilityTiming.Taker onto = AbilityTiming.movesDamageOnto(ability.effectText(), card.name());
			if (onto == null || slot.equals(t)
					|| !choiceReaches("Choose 1 Forward you control. Activate it.", card, t, ability.isSpecial())) return;
			AbilityCp cp = planAbilityCp(ability, card);
			int stake = cp == null ? -1 : stakeOf(ability, card, cp);
			if (stake < 0) return;
			for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
				ForwardTarget taker = new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD);
				if (taker.equals(t) || !takerOf(taker).equals(taker)) continue;
				boolean may = onto == AbilityTiming.Taker.ITSELF ? taker.equals(slot)
						: !mw.p2ForwardCards.get(i).name().equalsIgnoreCase(mw.p2ForwardCards.get(t.idx()).name())
								&& choiceReaches("Choose 1 Forward you control. Activate it.", card, taker, ability.isSpecial());
				if (may) out.add(new Move(card, ability, slot, taker, cp, stake));
			}
		});
		return out;
	}

	/** Makes {@code m}, of the next damage dealt to {@code saved}. */
	private void makeMove(Move m, CardData saved) {
		mw.aiAimedTarget = saved;
		mw.aiAimedNext   = mw.autoAbilityTriggers.fieldCardData(m.taker());
		activate(m.ability(), m.source(), mw.abilityCostDull(m.slot()), m.cp());
	}

	/**
	 * The {@link Move}s of the damage P1's Forward at {@code foe} is to deal P2's at {@code aimedAt} in battle, as
	 * tricks: where that breaks the one that takes it, a card given up for the one it saves.
	 */
	private void addMoves(List<TrickPlay> out, ForwardTarget aimedAt, ForwardTarget foe) {
		CardData saved = mw.autoAbilityTriggers.fieldCardData(aimedAt);
		for (Move m : movesOf(aimedAt)) {
			Fighter taker = aloneAt(m.taker()), theirs = fighterAt(foe, aimedAt);
			boolean falls = taker.falls(theirs.power(), theirs.touch().breaksWhatItHits());
			out.add(new TrickPlay(m.source().name() + "'s ability", CombatTrick.movedOnto(falls ? taker.raised(0, false, true) : taker),
					cardsSpent(m.cp()) + cardsGiven(m.ability()), m.ability().cpCost().size(), m.stake() + (falls ? costOf(m.taker()) : 0),
					() -> makeMove(m, saved)));
		}
	}

	/**
	 * What {@code text}, an ability of {@code source} at {@code slot}, does to the damage of the battle P2's
	 * Forward at {@code mine} fights with P1's at {@code foe}: adds to it ({@link AbilityTiming#raise}),
	 * keeps {@code foe}'s off ({@link AbilityTiming#softensTheChosen}), or has it break {@code foe} whatever it
	 * comes to ({@link AbilityTiming#breaksTheChosenOnceHit}). {@code null} when it does none of these, or
	 * cannot reach the one it would have to.
	 */
	private CombatTrick damageTrick(String text, CardData source, ForwardTarget slot, ForwardTarget mine, ForwardTarget foe, boolean special) {
		if (AbilityTiming.softensTheChosen(text))
			return choiceReaches(text, source, foe, special) ? new CombatTrick(null, 0, false, true, false) : null;
		if (AbilityTiming.breaksTheChosenOnceHit(text))
			return takerOf(foe).equals(foe) && choiceReaches(text, source, foe, special) ? CombatTrick.deadly(null) : null;
		AbilityTiming.Raise raise = AbilityTiming.raise(text, source.name());
		if (raise == null) return null;
		boolean reaches = switch (raise.whose()) {
			case OWN             -> slot.equals(mine);
			case CHOSEN          -> choiceReaches(text, source, mine, special);
			case DEALT_TO_CHOSEN -> choiceReaches(text, source, foe, special);
			case EVERYONES       -> true;
		};
		int by = raise.by() == AbilityTiming.DOUBLED ? mw.fieldForwardPower(false, mine.zone(), mine.idx()) : raise.by();
		return reaches ? CombatTrick.raising(by, raise.whose() == AbilityTiming.Raised.EVERYONES) : null;
	}

	/** Whether {@code text}, a {@link #damageTrick} of {@code source}'s, chooses the Forward P2's is fighting. */
	private static boolean aimsAtTheFoe(String text, CardData source) {
		AbilityTiming.Raise raise = AbilityTiming.raise(text, source.name());
		return AbilityTiming.softensTheChosen(text) || AbilityTiming.breaksTheChosenOnceHit(text) || raise != null && raise.whose() == AbilityTiming.Raised.DEALT_TO_CHOSEN;
	}

	/** Whether {@code p}, read off {@code text} on {@code source} at {@code slot}, covers P2's Character at {@code t}. */
	private boolean covers(Protection p, String text, CardData source, ForwardTarget slot, ForwardTarget t, boolean special) {
		return switch (p.reach()) {
			case SELF            -> slot.equals(t);
			case CHOSEN          -> choiceReaches(text, source, t, special);
			case SELF_AND_CHOSEN -> slot.equals(t) || choiceReaches(text, source, t, special);
			case ALL_OWN         -> !t.isP1() && mw.isFieldForward(mw.fieldCardDataOrNull(t), false);
			case GROUP           -> inGroup(p.group(), source, t);
			case SELF_AND_GROUP  -> slot.equals(t) || inGroup(p.group(), source, t);
		};
	}

	/** Whether the Character at {@code t} is one of the {@code group} ("Card Name Cecil and Card Name Ceodore") of P2's a {@link Protection} covers. */
	private boolean inGroup(String group, CardData source, ForwardTarget t) {
		String one = group.replaceAll("(?i)\\s+and\\s+", " or ").replaceAll("(?i)\\bForwards\\b", "Forward");
		return choiceReaches("Choose 1 " + one + " you control. Activate it.", source, t, false);
	}

	/**
	 * The trick {@code text} plays on the Forward at {@code t}, or {@code null}: what it says ({@link CombatTrick#of}), and the power
	 * the keywords it gives bring with them there (Brave, beside 21-062H Ash's "The Forwards with Brave … gain +3000 power.").
	 */
	private CombatTrick trickOn(String text, ForwardTarget t) {
		CombatTrick trick = CombatTrick.of(text);
		Set<CardData.Trait> keywords = CombatTrick.keywordsGiven(text);
		CardData card = keywords.isEmpty() || t == null ? null : mw.autoAbilityTriggers.fieldCardData(t);
		int more = card == null ? 0 : mw.powerFromGaining(keywords, card, t.isP1());
		return more > 0 ? CombatTrick.withPower(trick, text, more) : trick;
	}

	/**
	 * Whether {@code trick}, read off {@code text} on {@code source} and played by {@code chooserIsP1}'s
	 * side, can be aimed at its Character at {@code aimedAt} — and, when it turns damage, at the
	 * opponent's at {@code foe} ({@code null}: there is none to aim at).
	 */
	private boolean trickReaches(String text, CombatTrick trick, CardData source, ForwardTarget aimedAt, ForwardTarget foe,
			boolean special, boolean chooserIsP1) {
		if (trick.subject() == null) return true;
		// All the Forwards of a kind: the one it is wanted for has to be of that kind.
		if (!CHOOSES.matcher(text).find()) return choiceReaches(trick.subject() + " It gains +1000 power until the end of the turn.", source, aimedAt, special, chooserIsP1);
		if (!trick.turns()) return choiceReaches(text, source, aimedAt, special, chooserIsP1);
		return foe != null && choiceReaches(trick.ownChoice(), source, aimedAt, special, chooserIsP1)
				&& choiceReaches(CombatTrick.FOE_CHOICE, source, foe, special, chooserIsP1);
	}

	/** Whether the choice leading {@code text}, made for P2's {@code source}, may take the card at {@code target}. */
	private boolean choiceReaches(String text, CardData source, ForwardTarget target, boolean special) {
		return choiceReaches(text, source, target, special, false);
	}

	/**
	 * {@link #choiceReaches}, made for {@code chooserIsP1}'s side. A payoff gated on the chosen card's
	 * cost — "If its cost is equal to or less than the number of Job Class Zero Cadet you control,
	 * break it." (25-078H Seven) — reaches only a card the gate admits, counted on the chooser's board
	 * as it stands: choosing one over it pays for the ability and does nothing. So does P2's choice of one that
	 * cancels it ({@link #fizzles}).
	 */
	private boolean choiceReaches(String text, CardData source, ForwardTarget target, boolean special, boolean chooserIsP1) {
		TargetSpec spec = ActionResolver.targetSpec(text, source);
		if (spec == null || spec.zone() != null || !chooserIsP1 && fizzles(target, source)) return false;
		List<ForwardTarget> eligible = mw.eligibleChoiceTargets(spec, source, chooserIsP1, special);
		if (!eligible.contains(target) || !chooserIsP1 && hasToBeCancelled(spec, eligible, source)) return false;
		if (!meetsPickCondition(text, source, target, chooserIsP1)) return false;
		ToIntFunction<GameContext> gate = ActionResolverChoose.chosenCostGate(text, source);
		if (gate == null) return true;
		// Built bare: buildGameContext resets the resolving ability's flags, and this is asked
		// mid-resolution too (the follow-up damage weighed inside a "you may").
		GameContext ctx = new GameContextImpl(mw, chooserIsP1, false);
		CardData card = ctx.targetCard(target);
		return card != null && card.cost() <= gate.applyAsInt(ctx);
	}

	// ── Removal (cpu-decisions.md OT 6) ──────────────────────────────────

	/**
	 * A removal P2 could play now on one of P1's Forwards: what it is, what it does, how many cards it
	 * discards, its {@code price} as a {@link TrickPlay} has one, what it uses {@code up}, whose Summon or ability it is
	 * ({@code by}), and the play. One that does not {@code choose} acts on the Forward that blocks its card; one that {@code givesItUp}
	 * takes its own card off the field to pay.
	 */
	private record RemovalPlay(String what, Removal removal, boolean chooses, int discards, int cost, int price, UsedUp up, CardData by, boolean givesItUp, Runnable play) {
		RemovalPlay(String what, Removal removal, boolean chooses, int discards, int cost, int price, UsedUp up, CardData by, Runnable play) {
			this(what, removal, chooses, discards, cost, price, up, by, false, play);
		}
	}

	/**
	 * Breaks one of P1's Forwards with a removal on P1's turn, and returns whether it did
	 * (decision 6): the declared attacker, after P1 declares it, when P2 has no block that survives it —
	 * so its damage never lands; and as P1's Main Phase 2 ends, the dearest Forward it can break, so
	 * it cannot block on P2's turn. Only a Forward the removal breaks outright, as the board stands; as
	 * Main Phase 2 ends, that may be the one that takes the damage of the one aimed at ({@link #removalTakes}).
	 * A removal is a Summon from hand or borrowed ({@link #borrowedSummons}), or an action ability on
	 * P2's field or used from its hand ({@link Removal}), cheapest first; it may discard to pay. (A Back
	 * Attack Character whose arrival removes is {@link #playBackAttack}'s.) An attacker that leaves the game as
	 * it is chosen is not broken, and is chosen only to stay in the game ({@link #sendOffTheLastAttacker}). One that
	 * cancels what chooses it first is broken with a second play, where the first costs nothing ({@link #opening}).
	 */
	private boolean playRemoval(PriorityWindow window) {
		if (mw.gameState.getCurrentPlayer() != GameState.Player.P1) return false;
		if (followThrough()) return true;
		List<ForwardTarget> aims = new ArrayList<>();
		if (window == PriorityWindow.ATTACK_DECLARED) {
			ForwardTarget attacker = declaredP1Attacker();
			if (attacker == null) return false;
			CardData attackerCard = mw.autoAbilityTriggers.fieldCardData(attacker);
			int attackPower = mw.fieldForwardPower(true, attacker.zone(), attacker.idx());
			// A block that survives deals with the attacker already.
			if (chooseBlocker(attackPower, attacker) != null
					|| (plannedBlock != null && plannedBlock.attacker() == attackerCard)) return false;
			aims.add(attacker);
		} else if (window == PriorityWindow.MAIN_2_END) {
			for (int i = 0; i < mw.p1ForwardCards.size(); i++)
				if (mw.p1ForwardCards.get(i) != null) aims.add(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
			aims.sort(Comparator.comparingInt((ForwardTarget t) -> mw.autoAbilityTriggers.fieldCardData(t).cost()).reversed());
		} else {
			return false;
		}
		RemovalPlay best = null;
		ForwardTarget aim = null;
		CardData taken = null;
		for (ForwardTarget t : aims) {
			for (RemovalPlay rp : window == PriorityWindow.ATTACK_DECLARED ? availableRemoval(t)
					: availableRemoval(t, r -> removalTakes(r, t) != null)) {
				CardData takes = mw.autoAbilityTriggers.fieldCardData(removalTakes(rp.removal(), t));
				if (best != null && takes.cost() <= taken.cost()) continue;
				best  = rp;
				aim   = t;
				taken = takes;
			}
		}
		for (ForwardTarget t : aims) {
			if (taken != null && costOf(t) <= taken.cost()) continue;
			// Both of two cards only where the attack would lose P2 the game.
			boolean last = window == PriorityWindow.ATTACK_DECLARED && losesToOneMore() && blockCandidates(t).isEmpty();
			if (open(opening(t, last, (first, then) -> true))) return true;
		}
		if (best == null) return window == PriorityWindow.ATTACK_DECLARED && sendOffTheLastAttacker(aims.get(0));
		mw.logEntry("[P2] Removal — " + best.what() + reasoning(" breaks " + taken.name()
				+ (window == PriorityWindow.ATTACK_DECLARED ? " before it deals damage" : " before P2's turn")));
		mw.aiAimedTarget = mw.autoAbilityTriggers.fieldCardData(aim);
		best.play().run();
		return true;
	}

	/**
	 * The P1 Forward {@code r} breaks outright once it reaches the one at {@code target}: that one, or
	 * whoever takes its damage ({@link #takerOf}); {@code null} when it breaks none.
	 */
	private ForwardTarget removalTakes(Removal r, ForwardTarget target) {
		if (stepsOut(target)) return null;
		ForwardTarget on = r.kind() == Removal.Kind.DAMAGE ? takerOf(target) : target;
		return on.isP1() && removalBreaks(r, on, 0) ? on : null;
	}

	/** The removals P2 could play now that break P1's Forward at {@code target} outright, cheapest first. */
	private List<RemovalPlay> availableRemoval(ForwardTarget target) {
		return availableRemoval(target, r -> removalBreaks(r, target, 0));
	}

	/** The {@link #removalPlays} worth their price for the card they take: the one at {@code target}, or whoever takes its damage. */
	private List<RemovalPlay> availableRemoval(ForwardTarget target, Predicate<Removal> worth) {
		List<RemovalPlay> out = removalPlays(target, worth);
		out.removeIf(rp -> rp.chooses() && stepsOut(target) || !worth(costOf(rp.removal().kind() == Removal.Kind.DAMAGE ? takerOf(target) : target), rp.price()));
		return out;
	}

	/**
	 * The removals ({@link Removal}) P2 could play now whose choice can take P1's Character at
	 * {@code target} and that {@code worth} accepts, cheapest first — fewest cards discarded, then
	 * lowest printed cost — whatever their price.
	 */
	private List<RemovalPlay> removalPlays(ForwardTarget target, Predicate<Removal> worth) {
		List<RemovalPlay> out = new ArrayList<>();
		List<CardData> hand = mw.gameState.getP2Hand();
		if (!mw.p2CastLimitReached() && !mw.summonCastingBanned(false) && !summonsWasted()) {
			for (int i = 0; i < hand.size(); i++) {
				CardData c = hand.get(i);
				if (!c.isSummon() || before.hand().contains(c) || mw.summonCastBlocked(c, false) || !mw.castRestrictionMet(c, false)) continue;
				for (WayToCast way : waysToCast(c, i)) {
					SummonRemoval r = summonRemoval(way.text(), worth, null);
					if (r == null || !choiceReaches(way.text(), c, target, false)) continue;
					int at = i;
					P2Plan plan = keepingActive(r.boosts(), () -> planCast(c, at, way));
					if (plan == null) continue;
					out.add(new RemovalPlay(c.name() + (way.extra() == null ? "" : " with its extra cost"), r.removal(), true, plan.cardsSpent(),
							c.cost(), stakeOf(plan), usedUpBy(plan, c), c, () -> executeP2HandPlay(plan)));
				}
			}
		}
		for (BorrowedCast b : borrowedSummons()) {
			SummonRemoval r = summonRemoval(b.text(), worth, null);
			if (r == null || !choiceReaches(b.text(), b.card(), target, false)) continue;
			BorrowedCast cast = r.boosts().isEmpty() ? b : keepingActive(r.boosts(), this::borrowedSummons).stream()
					.filter(o -> o.card() == b.card() && o.text().equals(b.text())).findFirst().orElse(null);
			if (cast == null) continue;
			out.add(new RemovalPlay(cast.what(), r.removal(), true, cast.plan().cardsSpent(), cast.plan().reducedCost(), stakeOf(cast.plan()),
					usedUpBy(cast.plan(), cast.card()), cast.card(), () -> execute(cast)));
		}
		for (int i = 0; i < mw.p2ForwardCards.size(); i++)
			addFieldRemoval(out, target, worth, new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD), mw.p2ForwardCards.get(i),
					mw.p2ForwardFrozen.get(i), mw.p2ForwardStates.get(i), mw.p2ForwardPlayedOnTurn.get(i));
		for (int i = 0; i < mw.p2BackupCards.length; i++)
			if (mw.p2BackupCards[i] != null)
				addFieldRemoval(out, target, worth, new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP), mw.p2BackupCards[i],
						mw.p2BackupFrozen[i], mw.p2BackupStates[i], mw.p2BackupPlayedOnTurn[i]);
		for (int i = 0; i < mw.p2MonsterCards.size(); i++)
			addFieldRemoval(out, target, worth, new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER), mw.p2MonsterCards.get(i),
					mw.p2MonsterFrozen.get(i), mw.p2MonsterStates.get(i), mw.p2MonsterPlayedOnTurn.get(i));
		for (HandUse use : handUses()) {
			Removal r = Removal.of(use.effect());
			if (r == null || !worth.test(r) || !choiceReaches(use.effect(), use.card(), target, false)) continue;
			out.add(new RemovalPlay(use.what(), r, true, cardsSpent(use), use.ability().cpCost().size(), priceOf(use), UsedUp.UNTOLD, use.card(),
					() -> activate(use)));
		}
		out.sort(Comparator.comparingInt(RemovalPlay::discards).thenComparingInt(RemovalPlay::cost).thenComparingInt(RemovalPlay::price));
		return out;
	}

	/** A Summon of P2's as a removal, its damage counting what {@code boosts} — none, where it needs none — will add to it. */
	private record SummonRemoval(Removal removal, List<SummonBoost> boosts) {}

	/**
	 * The removal casting a Summon that reads {@code text} would be, if {@code worth} accepts it: as printed, or
	 * else its damage with as many of P2's {@link SummonBoost}s as that takes (13-065R Rydia), which
	 * {@link #boostOwnSummon} adds once the Summon is on the Stack. Only a boost that costs no CP, which
	 * the Summon's own payment would have to be planned around; and none from {@code spent}, a card that
	 * will have left the field by then ({@code null}: none). {@code null} when neither is worth it.
	 */
	private SummonRemoval summonRemoval(String text, Predicate<Removal> worth, CardData spent) {
		Removal r = Removal.of(text);
		if (r == null) return null;
		if (worth.test(r)) return new SummonRemoval(r, List.of());
		if (r.kind() != Removal.Kind.DAMAGE) return null;
		List<SummonBoost> with = new ArrayList<>();
		for (SummonBoost boost : summonBoosts()) {
			if (boost.card() == spent || before.unavailable(boost.card()) || !boost.ability().cpCost().isEmpty()) continue;
			with.add(boost);
			r = new Removal(Removal.Kind.DAMAGE, r.amount() + boost.amount());
			if (worth.test(r)) return new SummonRemoval(r, List.copyOf(with));
		}
		return null;
	}

	/** The Backups a Summon's payment must leave active, to add to its damage afterwards ({@link #p2CpBackups}). */
	private List<CardData> keptForBoost = List.of();

	/** What {@code plan} answers with the Backups of {@code boosts} paying for nothing. */
	private <T> T keepingActive(List<SummonBoost> boosts, Supplier<T> plan) {
		List<CardData> was = keptForBoost;
		keptForBoost = boosts.stream().map(SummonBoost::card).toList();
		try {
			return plan.get();
		} finally {
			keptForBoost = was;
		}
	}

	private void addFieldRemoval(List<RemovalPlay> out, ForwardTarget target, Predicate<Removal> worth, ForwardTarget slot,
			CardData card, boolean frozen, CardState state, int playedOn) {
		if (card == null || mw.lostAbilitiesCards.contains(card) || before.unavailable(card)) return;
		for (ActionAbility ability : mw.autoAbilityTriggers.actingAbilities(card, false)) {
			if (!mw.canActivateAbility(ability, frozen, state, playedOn, card, false)) continue;
			// "Cecil and the chosen Forward lose power of any value less than Cecil's power." (27-109L)
			Removal r = ActionResolverPatterns.CHOOSE_FORWARD_SHARED_POWER_LOSS_PATTERN.matcher(ability.effectText()).find()
					? new Removal(Removal.Kind.POWER_LOSS, Math.max(0, mw.fieldForwardPower(false, slot.zone(), slot.idx()) - 1) / 1000 * 1000)
					: Removal.of(ability.effectText());
			// "Deal 10000 damage to the Forward that blocks Onion Knight." (21-125S), which chooses nothing.
			boolean ofItsBlocker = r == null && mw.p2DeclaredAttackers.contains(card) && mw.p2DeclaredAttackers.size() == 1
					&& mw.p1DeclaredBlocker != null && mw.fieldCardDataOrNull(target) == mw.p1DeclaredBlocker;
			if (ofItsBlocker) r = Removal.ofBlocker(ability.effectText());
			if (r == null || !worth.test(r) || !ofItsBlocker && !choiceReaches(ability.effectText(), card, target, ability.isSpecial())) continue;
			AbilityCp cp = planAbilityCp(ability, card);
			if (cp == null) continue;
			int stake = stakeOf(ability, card, cp);
			if (stake < 0) continue;
			out.add(new RemovalPlay(card.name() + "'s ability", r, !ofItsBlocker, cardsSpent(cp) + cardsGiven(ability), ability.cpCost().size(), stake,
					usedUpBy(ability, card, cp), card, costSpendsSource(ability, card), () -> activate(ability, card, mw.abilityCostDull(slot), cp)));
		}
	}

	/**
	 * Whether {@code text}, made for {@code source}'s side, is a removal ({@link Removal}) whose choice
	 * can take P1's Forward at {@code target} and that would break it outright as the board stands:
	 * damage, or power lost, of at least what it has left — not one its damage already dooms — and
	 * for a break or damage, not one that cannot be broken. Printed amounts, so a boost is not counted
	 * ({@link #summonRemoval} counts P2's own).
	 */
	private boolean removalBreaks(String text, CardData source, ForwardTarget target, boolean special) {
		return removalBreaks(text, source, target, special, 0);
	}

	/** {@link #removalBreaks} with {@code extraDamage} more already on the Forward. */
	private boolean removalBreaks(String text, CardData source, ForwardTarget target, boolean special, int extraDamage) {
		Removal r = Removal.of(text);
		return r != null && !stepsOut(target) && choiceReaches(text, source, target, special) && removalBreaks(r, target, extraDamage);
	}

	/**
	 * Whether {@code r}, once it reaches the Forward at {@code target} (either side's), breaks it outright:
	 * {@link #removalBreaks}. Damage does not where another card takes it.
	 */
	private boolean removalBreaks(Removal r, ForwardTarget target, int extraDamage) {
		boolean isP1 = target.isP1();
		if (mw.fieldForwardBreakableBy(isP1, target.zone(), target.idx(), extraDamage)) return false;
		boolean unbreakable = mw.fieldForwardTrait(isP1, target.zone(), target.idx(), CardData.Trait.CANNOT_BE_BROKEN);
		return switch (r.kind()) {
			case BREAK      -> !unbreakable;
			case DAMAGE     -> !unbreakable && mw.damageResolver.breaksAimed(target, r.amount() + extraDamage);
			case POWER_LOSS -> mw.fieldForwardBreakableBy(isP1, target.zone(), target.idx(), r.amount() + extraDamage);
			case POWER_BECOMES, POWER_HALVES -> {
				int power = mw.fieldForwardPower(isP1, target.zone(), target.idx());
				int lost = power - (r.kind() == Removal.Kind.POWER_HALVES ? Removal.halved(power) : r.amount());
				yield lost > 0 && mw.fieldForwardBreakableBy(isP1, target.zone(), target.idx(), lost + extraDamage);
			}
		};
	}

	// ── A Forward that leaves the game as it is chosen (cpu-decisions.md SO) ──

	/** {@link AutoAbilityTriggers#stepsOutWhenChosen}: choosing the card at {@code t} does no more than send it off until the turn ends. */
	private boolean stepsOut(ForwardTarget t) { return mw.autoAbilityTriggers.stepsOutWhenChosen(t); }

	/**
	 * Whether P1's card at {@code t}, sent off now, would do something as it comes back at the end of the turn: 12-024H
	 * Emet-Selch breaks a dull Forward once P1 has 5 points of damage. On P2's turn those its attacks may yet deal count.
	 */
	boolean actsOnReturn(ForwardTarget t) {
		CardData card = mw.autoAbilityTriggers.fieldCardData(t);
		int damage = mw.gameState.getP1DamageZone().size()
				+ (mw.gameState.getCurrentPlayer() == GameState.Player.P2 && attacksToCome() ? p2AttackSlots().size() : 0);
		return mw.autoAbilityTriggers.selfEntryAbilitiesOnBlink(card, t.isP1(), card).stream()
				.anyMatch(fa -> fa.damageThreshold() <= damage && !ActionResolver.effectIsOnlyAPrice(fa.effectText()));
	}

	/**
	 * Whether P2 gains by having P1's Forward at {@code t} out of the game until the turn ends, on its own turn, with
	 * {@code attackers} left to attack: it forces lethal without that one, or gets an attack past it — where that costs a
	 * card for good ({@code spends}), an attack it alone holds back. Not for less than lethal where it would act as it
	 * comes back ({@link #actsOnReturn}).
	 */
	private boolean worthSendingOff(ForwardTarget t, List<ForwardTarget> attackers, boolean spends) {
		if (mw.gameState.getCurrentPlayer() != GameState.Player.P2 || !attacksToCome()) return false;
		Set<ForwardTarget> gone = new HashSet<>(p2AttackSlots());
		gone.removeAll(attackers);
		gone.add(t);
		if (lethalOpener() == null && lethalOpener(null, gone) != null) return true;
		// Asked while an attack is weighed, the answer would turn on that attack.
		if (weighingAttack || actsOnReturn(t)) return false;
		return attackers.stream().anyMatch(a -> {
			List<ForwardTarget> blockers = mw.p1BlockersAgainst(a);
			return blockers.contains(t) && (!spends || blockers.size() == 1 && weighAttack(a, attackingCard(a)).hold() != null);
		});
	}

	/** The one of P1's Forwards {@code ability} of {@code card}'s is worth using to send off ({@link #worthSendingOff}), or {@code null}. */
	private CardData worthSendingOff(ActionAbility ability, CardData card) {
		if (!harmsOrTakes(ability.effectText())) return null;
		return eligibleOfP1s(ability, card).stream()
				.filter(t -> stepsOut(t) && worthSendingOff(t, attackersAfter(ability, card), spendsForGood(ability)))
				.findFirst().map(mw.autoAbilityTriggers::fieldCardData).orElse(null);
	}

	/**
	 * Whether {@code ability} of {@code card}'s, a harm, does nothing to any card of P1's it can choose but send it off, or
	 * have to choose one that cancels it ({@link #fizzles}).
	 */
	private boolean onlySendsOff(ActionAbility ability, CardData card) {
		if (!harmsOrTakes(ability.effectText())) return false;
		TargetSpec spec = ActionResolver.targetSpec(ability.effectText(), card);
		List<ForwardTarget> reached = eligibleOfP1s(ability, card);
		return !reached.isEmpty() && (reached.stream().allMatch(t -> stepsOut(t) || fizzles(t, card)) || hasToBeCancelled(spec, reached, card));
	}

	/** {@link #onlySendsOff}, where that is no use to P2 ({@link #worthSendingOff}): not an ability that costs nothing, which leaves one cancel fewer. */
	private boolean choosesInVain(ActionAbility ability, CardData card) {
		return onlySendsOff(ability, card) && worthSendingOff(ability, card) == null
				&& !(costsNothing(ability) && eligibleOfP1s(ability, card).stream().anyMatch(t -> mw.autoAbilityTriggers.cancelsOnlyOnce(t, card)));
	}

	private static boolean costsNothing(ActionAbility ability) {
		return ability.cpCost().isEmpty() && !ability.hasXCost() && !ability.requiresDull() && ability.dullForwardCosts().isEmpty() && !spendsForGood(ability);
	}

	private static boolean harmsOrTakes(String text) {
		return harmsWhatItChooses(text) || TAKES_THE_CHOSEN_OFF.matcher(text.trim()).find();
	}

	/**
	 * Has P1's {@code attacker}, which leaves the game as it is chosen, chosen by the cheapest removal there is, where its
	 * attack would lose P2 the game and nothing can block it, and returns whether it did.
	 */
	private boolean sendOffTheLastAttacker(ForwardTarget attacker) {
		if (!stepsOut(attacker) || !losesToOneMore() || !blockCandidates(attacker).isEmpty()) return false;
		RemovalPlay play = removalPlays(attacker, r -> true).stream().filter(RemovalPlay::chooses).findFirst().orElse(null);
		if (play == null) return false;
		CardData card = mw.autoAbilityTriggers.fieldCardData(attacker);
		mw.logEntry("[P2] Removal — " + play.what() + reasoning(" sends " + card.name() + " off before its attack loses the game"));
		mw.aiAimedTarget = card;
		play.play().run();
		return true;
	}

	// ── A Forward that leaves the game and comes straight back (cpu-decisions.md CB) ──

	/** What P2 has a Forward of its own leave the game and come straight back for; {@code aim}: P1's Forward what it does on arriving goes at, or {@code null} for none in particular. */
	private record Comeback(CardData aim) {}

	/**
	 * What {@code ability}, by which {@code card} leaves the game and comes straight back ({@link AbilityTiming#comesStraightBack}),
	 * is worth using for on P2's own turn, or {@code null}. The trip changes nothing by itself, so it is made for what the
	 * card does as it arrives, as the board stands:
	 * <ul>
	 *   <li>it takes a blocker out of the way, and P2's other attacks then force lethal, whatever that costs;</li>
	 *   <li>it takes the one blocker of another attack out of the way, for no more than a card;</li>
	 *   <li>it does something worth more than the cost, by {@link #effectWorth}: 17-135S Edge breaks a Forward.</li>
	 * </ul>
	 * But for lethal, {@code card} makes its own attack first, and stays home where it would come back dull and is an active
	 * blocker. Its other use, out of the reach of what would break it, is {@link #leavesToSaveItself}'s.
	 */
	private Comeback worthComingBack(ActionAbility ability, CardData card) {
		ForwardTarget slot = mw.findFieldSlot(card, false);
		if (slot == null || card.isLb() || weighingAttack || mw.gameState.getCurrentPlayer() != GameState.Player.P2 || losesByEntering(card)) return null;
		AbilityCp cp = planAbilityCp(ability, card);
		int stake = cp == null ? -1 : stakeOf(ability, card, cp);
		boolean attacks = attacksToCome();
		if (stake < 0 || attacks && lethalOpener() != null) return null;
		int price = stake + CP_PER_CARD * cp.discards().size();
		List<String> arrival = arrivalOf(card);
		List<ForwardTarget> cleared = p1Combatants().stream().filter(t -> arrival.stream().anyMatch(does -> clearsTheWay(does, card, t))).toList();
		if (attacks)
			for (ForwardTarget t : cleared)
				if (lethalOpener(null, Set.of(slot, t)) != null) return new Comeback(mw.autoAbilityTriggers.fieldCardData(t));

		if (mw.fieldSlotStateAt(slot) == CardState.ACTIVE && (AbilityTiming.comesStraightBack(ability.effectText(), card.name()) == CardState.DULL
				|| attacks && p2AttackSlots().contains(slot) && weighAttack(slot, attackingCard(slot)).hold() == null)) return null;
		if (attacks && price <= CP_PER_CARD)
			for (ForwardTarget t : cleared)
				if (p2AttackSlots().stream().anyMatch(a -> !a.equals(slot) && mw.p1BlockersAgainst(a).equals(List.of(t)) && keptToBlock(List.of(a)) == null))
					return new Comeback(mw.autoAbilityTriggers.fieldCardData(t));
		for (String does : arrival) {
			EffectWorth worth = effectWorth(does, card, null, null);
			if (worth != null && worth.most() > price)
				return new Comeback(worth.aim() == null ? null : mw.autoAbilityTriggers.fieldCardData(worth.aim()));
		}
		return null;
	}

	/** What {@code card} of P2's does as it arrives, were it to leave the game and come straight back by its own ability, as the board stands. */
	private List<String> arrivalOf(CardData card) {
		int damage = mw.gameState.getP2DamageZone().size();
		return mw.autoAbilityTriggers.selfEntryAbilitiesOnBlink(card, false, card).stream()
				.filter(fa -> fa.damageThreshold() <= damage).map(fa -> asTheBoardStands(fa.effectText(), card)).filter(does -> !does.isBlank()).toList();
	}

	/** What {@link #arrivalOf} {@code card} is worth to P2, in printed cost: nothing for a wording {@link #effectWorth} does not read. */
	private int arrivalWorth(CardData card) {
		return (int) arrivalOf(card).stream().map(does -> effectWorth(does, card, null, null)).filter(Objects::nonNull).mapToDouble(EffectWorth::most).sum();
	}

	/** Whether {@code does}, an effect of P2's {@code source}, can be aimed at P1's Forward at {@code t} and keeps it from blocking this turn: dulled, broken or sent off. */
	private boolean clearsTheWay(String does, CardData source, ForwardTarget t) {
		Removal hit = Removal.of(does);
		if (hit == null && !Removal.deniesBlock(does) || !choiceReaches(does, source, t, false)) return false;
		return stepsOut(t) ? !actsOnReturn(t) : hit == null || removalBreaks(hit, t, 0);
	}

	// ── A card that cancels what chooses it (cpu-decisions.md CC) ────────────

	/**
	 * What a play of P2's leaves less of for one made after it: the cards {@code gone} from its field or dulled there, those
	 * whose ability cannot be used {@code again}, and the cards it takes out of the {@code hand}. {@code whole} says that is
	 * all it takes.
	 */
	private record UsedUp(Set<CardData> gone, Set<CardData> again, Set<CardData> hand, boolean whole) {
		static final UsedUp NOTHING = new UsedUp(Set.of(), Set.of(), Set.of(), true), UNTOLD = new UsedUp(Set.of(), Set.of(), Set.of(), false);

		boolean unavailable(CardData c) { return gone.contains(c) || again.contains(c); }
	}

	/** What the play before the one being planned uses up ({@link #after}). */
	private UsedUp before = UsedUp.NOTHING;
	/** The card of P1's that the play before the one being planned has had cancel it, or {@code null}. */
	private CardData opened = null;
	/** Set where the play before the one being planned is a Summon, the first of the turn. */
	private boolean firstSummonCast = false;

	/** What {@code plan} answers of the board once {@code first} has been cancelled, by the card at {@code t} where it chooses it. */
	private <T> T after(RemovalPlay first, ForwardTarget t, Supplier<T> plan) {
		before = first.up();
		opened = first.chooses() && mw.autoAbilityTriggers.cancelsWhatChooses(t, first.by()) ? mw.autoAbilityTriggers.fieldCardData(t) : null;
		firstSummonCast = first.by().isSummon();
		try {
			return plan.get();
		} finally {
			before = UsedUp.NOTHING;
			opened = null;
			firstSummonCast = false;
		}
	}

	/** The slots of P2's hand that {@link #before} takes. */
	private Set<Integer> usedBefore() {
		if (before.hand().isEmpty()) return Set.of();
		List<CardData> hand = mw.gameState.getP2Hand();
		return IntStream.range(0, hand.size()).filter(i -> before.hand().contains(hand.get(i))).boxed().collect(Collectors.toSet());
	}

	/** Whether an effect of {@code source}'s that chooses the card at {@code t} would be cancelled by it ({@link AutoAbilityTriggers#cancelsWhatChooses}). */
	private boolean fizzles(ForwardTarget t, CardData source) {
		return t.isP1() && mw.autoAbilityTriggers.cancelsWhatChooses(t, source) && mw.fieldCardDataOrNull(t) != opened;
	}

	/** Whether P1 would cancel the next Summon P2 casts, whatever it does, as its first of the turn (20-114L The Fiend). */
	private boolean summonsWasted() { return !firstSummonCast && mw.nextSummonIsCancelled(false); }

	/** {@link AutoAbilityTriggers#hasToBeCancelled}, of a choice P2 makes among the cards in {@code reached}. */
	private boolean hasToBeCancelled(TargetSpec spec, List<ForwardTarget> reached, CardData source) {
		return mw.autoAbilityTriggers.hasToBeCancelled(spec, reached.stream().filter(ForwardTarget::isP1).toList(), source, t -> fizzles(t, source));
	}

	/**
	 * Whether {@code summon} would be cancelled by a card its choice has to take, or, where it may choose none, has no other to
	 * choose and does nothing besides.
	 */
	private boolean isLostOnWhatCancelsIt(CardData summon) {
		String text = unpaidText(summon);
		TargetSpec spec = ActionResolver.targetSpec(text, summon);
		if (spec == null || spec.zone() != null || !harmsWhatItChooses(text)) return false;
		List<ForwardTarget> theirs = mw.eligibleChoiceTargets(spec, summon, false, false).stream().filter(ForwardTarget::isP1).toList();
		if (hasToBeCancelled(spec, theirs, summon)) return true;
		if (theirs.isEmpty() || !theirs.stream().allMatch(t -> fizzles(t, summon))) return false;
		EffectWorth worth = effectWorth(text, summon, null, null);
		return worth != null && worth.most() <= 0;
	}

	/** What casting {@code card} as {@code plan} uses up. */
	private UsedUp usedUpBy(P2Plan plan, CardData card) {
		Set<CardData> hand = plan.discardIndices().stream().map(mw.gameState.getP2Hand()::get).collect(Collectors.toSet());
		hand.add(card);
		return new UsedUp(plan.dullBackups().stream().map(i -> mw.p2BackupCards[i]).collect(Collectors.toSet()), Set.of(), hand,
				plan.extra() == null && plan.altPayment() == null && plan.breaks().isEmpty());
	}

	/** What using {@code ability} of {@code source}'s uses up, {@code cp} paying for it. */
	private UsedUp usedUpBy(ActionAbility ability, CardData source, AbilityCp cp) {
		List<CardData> hand = mw.gameState.getP2Hand();
		Set<Integer> taken = new LinkedHashSet<>(usedBefore());
		if (ability.isSpecial() && !mw.canPaySpecialCostWithCrystal(source, false) && !mw.specialSCostWaivedThisTurn.contains(source))
			taken.add(p2SpecialCostPayerSlot(source));
		boolean whole = ability.crystalCost() == 0 && ability.selfMillCost() == 0 && !ability.hasXCost() && ability.counterCosts().isEmpty()
				&& ability.dullForwardCosts().isEmpty() && ability.returnToHandCosts().isEmpty() && ability.removeFromGameCosts().isEmpty()
				&& ability.breakZoneCosts().stream().allMatch(c -> source.name().equalsIgnoreCase(c.name())) && cp.breaks().isEmpty();
		for (DiscardCost dc : ability.discardCosts()) {
			List<Integer> payers = mw.autoAbilityTriggers.discardCostPayerIdxs(ability, source, dc, hand, taken);
			whole &= dc.count() > 0 && payers.size() >= dc.count();
			taken.addAll(payers.subList(0, Math.clamp(dc.count(), 0, payers.size())));
		}
		taken.addAll(cp.discards());
		Set<CardData> gone = cp.dulls().stream().map(i -> mw.p2BackupCards[i]).collect(Collectors.toSet());
		if (ability.requiresDull() || costSpendsSource(ability, source)) gone.add(source);
		return new UsedUp(gone, ability.oncePerTurn() ? Set.of(source) : Set.of(),
				taken.stream().filter(i -> i >= 0).map(hand::get).collect(Collectors.toSet()), whole);
	}

	/** Two plays of P2's: {@code first}, which P1 cancels, and one that breaks the card at {@code at} once it has, as {@code then} tells of any. */
	private record Opening(ForwardTarget at, RemovalPlay first, Predicate<RemovalPlay> then) {}

	/** The card P2 is about to break, its cancel spent, with a play {@link #following} accepts; {@code null}: none. */
	private CardData toFollow = null;
	private Predicate<RemovalPlay> following = null;
	/** The cards P2 has had cancel something for this on turn {@link #openedOnTurn}: each once. */
	private final Set<CardData> openedThisTurn = new HashSet<>();
	private int openedOnTurn = -1;

	/**
	 * The cheapest way for P2 to break P1's Forward at {@code t} by having P1 cancel one play of its own and then making another,
	 * such as {@code fits} accepts, or {@code null}. The first costs nothing but CP, unless {@code cards} says P2 would spend one
	 * on it; the second is worth its price ({@link #worth}), or is for anything where it would.
	 */
	private Opening opening(ForwardTarget t, boolean cards, BiPredicate<RemovalPlay, RemovalPlay> fits) {
		CardData card = mw.autoAbilityTriggers.fieldCardData(t);
		if (stepsOut(t) || openedOnTurn == mw.gameState.getTurnNumber() && openedThisTurn.contains(card)) return null;
		for (RemovalPlay first : openers(t, cards)) {
			Predicate<RemovalPlay> then = p -> p.chooses() && (cards || worth(costOf(t), p.price())) && fits.test(first, p);
			if (after(first, t, () -> breaking(t)).stream().anyMatch(then)) return new Opening(t, first, then);
		}
		return null;
	}

	/** The {@link #removalPlays} that break P1's Forward at {@code t} outright. */
	private List<RemovalPlay> breaking(ForwardTarget t) { return removalPlays(t, r -> removalBreaks(r, t, 0)); }

	/**
	 * The plays P2 could have cancelled so that it can break P1's Forward at {@code t}, those that take fewest cards first: ones that
	 * choose it, where it cancels one of them each turn, and Summons, where P1 cancels the first. Only abilities on its field that
	 * give up nothing but CP, unless {@code cards}.
	 */
	private List<RemovalPlay> openers(ForwardTarget t, boolean cards) {
		boolean cancels = mw.autoAbilityTriggers.hasACancelToSpend(t);
		List<RemovalPlay> out = new ArrayList<>();
		if (cancels) forEachFieldAbility((slot, source, ability) -> {
			if (spendsForGood(ability) || !harmsOrTakes(ability.effectText()) || !mw.autoAbilityTriggers.cancelsOnlyOnce(t, source)
					|| !eligibleOfP1s(ability, source).contains(t)) return;
			AbilityCp cp = planAbilityCp(ability, source);
			if (cp == null || cardsSpent(cp) > 0) return;
			out.add(new RemovalPlay(source.name() + "'s ability", null, true, 0, ability.cpCost().size(), 0, usedUpBy(ability, source, cp), source,
					() -> activate(ability, source, mw.abilityCostDull(slot), cp)));
		});
		if (cards && cancels) {
			opened = mw.autoAbilityTriggers.fieldCardData(t);
			try {
				removalPlays(t, r -> true).stream().filter(p -> p.chooses() && mw.autoAbilityTriggers.cancelsOnlyOnce(t, p.by())).forEach(out::add);
			} finally {
				opened = null;
			}
		}
		if (cards && summonsWasted()) out.addAll(leads(t));
		out.removeIf(p -> !p.up().whole());
		out.sort(Comparator.comparingInt((RemovalPlay p) -> p.up().hand().size()).thenComparingInt(RemovalPlay::price).thenComparingInt(RemovalPlay::cost));
		return out;
	}

	/** The Summons P2 could cast from its hand to have P1 cancel the first, cheapest first; one that {@code chooses} may take the card at {@code t}. */
	private List<RemovalPlay> leads(ForwardTarget t) {
		List<RemovalPlay> out = new ArrayList<>();
		if (mw.p2CastLimitReached() || mw.summonCastingBanned(false)) return out;
		List<CardData> hand = mw.gameState.getP2Hand();
		for (int i = 0; i < hand.size(); i++) {
			CardData c = hand.get(i);
			if (!c.isSummon() || before.hand().contains(c) || onlyWithExtraCost(c) || ActionResolver.cancelsAutoAbility(c.summonEffect()) || mw.summonCastBlocked(c, false)
					|| !mw.castRestrictionMet(c, false)) continue;
			P2Plan plan = planUnbroken(c, i, false);
			if (plan == null) continue;
			TargetSpec spec = ActionResolver.targetSpec(unpaidText(c), c);
			boolean chooses = t != null && spec != null && spec.zone() == null && mw.eligibleChoiceTargets(spec, c, false, false).contains(t);
			out.add(new RemovalPlay(c.name(), null, chooses, plan.cardsSpent(), c.cost(), stakeOf(plan), usedUpBy(plan, c), c, () -> executeP2HandPlay(plan)));
		}
		out.sort(Comparator.comparingInt(RemovalPlay::cost).thenComparingInt(RemovalPlay::discards));
		return out;
	}

	/**
	 * The hand slot of the Summon for P1 to cancel as the first of the turn: the cheapest, where another no cheaper can still be
	 * paid for after it and does enough for both, or -1. Not where that one only breaks a card: two for one are spent for lethal
	 * alone ({@link #openForLethal}), so it has to do more than break P1's dearest Forward would.
	 */
	private int leadingSummon() {
		int dearest = p1Combatants().stream().mapToInt(t -> costOf(t) + CP_PER_CARD).max().orElse(0);
		List<CardData> hand = mw.gameState.getP2Hand();
		for (RemovalPlay lead : leads(null)) {
			if (!lead.up().whole()) continue;
			boolean followed = after(lead, null, () -> leads(null).stream().filter(p -> p.by() != lead.by() && p.cost() >= lead.cost()).anyMatch(p -> {
				EffectWorth worth = summonHasSomethingToHit(p.by()) ? effectWorth(unpaidText(p.by()), p.by(), null, null) : null;
				return worth != null && worth.flat() > Math.max(dearest, CP_PER_CARD * (lead.up().hand().size() + p.up().hand().size()));
			}));
			if (followed) return hand.indexOf(lead.by());
		}
		return -1;
	}

	/** Makes the first play of {@code o}, the second to come ({@link #followThrough}), and returns whether it did; {@code null}: there is none. */
	private boolean open(Opening o) {
		if (o == null) return false;
		CardData card = mw.autoAbilityTriggers.fieldCardData(o.at());
		if (openedOnTurn != mw.gameState.getTurnNumber()) openedThisTurn.clear();
		openedOnTurn = mw.gameState.getTurnNumber();
		openedThisTurn.add(card);
		toFollow  = card;
		following = o.then();
		mw.logEntry("[P2] Removal — " + o.first().what() + reasoning(" is for P1 to cancel, so that the next can break " + card.name()));
		aimedAt(o.first().chooses() ? card : null, o.first().play());
		return true;
	}

	/** Breaks the card P2 has just had cancel a play for it ({@link #open}), if it still can, and returns whether it made the play. */
	private boolean followThrough() {
		CardData card = toFollow;
		toFollow = null;
		ForwardTarget t = card == null || openedOnTurn != mw.gameState.getTurnNumber() ? null : mw.findFieldSlot(card, true);
		if (t == null) return false;
		RemovalPlay then = breaking(t).stream().filter(following).findFirst().orElse(null);
		if (then == null) return false;
		mw.logEntry("[P2] Removal — " + then.what() + reasoning(" breaks " + card.name()));
		aimedAt(card, then.play());
		return true;
	}

	/** On its own turn, starts on a Forward of P1's that cancels what chooses it with a play that costs no card and no attack ({@link #opening}). */
	private boolean breakWhatCancels() {
		return dearestCombatants().stream().filter(mw.autoAbilityTriggers::hasACancelToSpend)
				.anyMatch(t -> open(opening(t, false, (first, then) -> then.up().whole() && attackersUsedBy(first, then).isEmpty())));
	}

	/**
	 * On its own turn, spends a card if it has to on having P1 cancel it, where breaking one Forward with another then lets P2's
	 * attacks force lethal, as they could not ({@link #lethalOpener()}); returns whether it did.
	 */
	private boolean openForLethal() {
		if (mw.gameState.getCurrentPlayer() != GameState.Player.P2 || !attacksToCome()) return false;
		List<ForwardTarget> aims = dearestCombatants().stream().filter(t -> summonsWasted() || mw.autoAbilityTriggers.hasACancelToSpend(t)).toList();
		if (aims.isEmpty() || lethalOpener() != null) return false;
		return aims.stream().filter(t -> lethalOpener(null, Set.of(t)) != null && breaking(t).isEmpty())
				.anyMatch(t -> open(opening(t, true, (first, then) -> {
					Set<ForwardTarget> down = attackersUsedBy(first, then);
					down.add(t);
					return then.up().whole() && lethalOpener(null, down) != null;
				})));
	}

	private List<ForwardTarget> dearestCombatants() { return p1Combatants().stream().sorted(Comparator.comparingInt(this::costOf).reversed()).toList(); }

	/** P2's Characters with an attack to come this turn that one of {@code plays} dulls or gives up. */
	private Set<ForwardTarget> attackersUsedBy(RemovalPlay... plays) {
		return !attacksToCome() ? new HashSet<>() : p2AttackSlots().stream()
				.filter(a -> Arrays.stream(plays).anyMatch(p -> p.up().gone().contains(attackingCard(a)))).collect(Collectors.toCollection(HashSet::new));
	}

	// ── Combat tricks on its own attacks (cpu-decisions.md OA) ───────────────

	/** A battle between one Character of P2's, attacking or blocking, and one of P1's. */
	private record Duel(ForwardTarget ours, CardData oursCard, ForwardTarget foe, CardData foeCard) {}

	/**
	 * The battle in progress on P2's turn, once P1 has blocked its one attacker — or {@code null}: no
	 * block, a party, either Character gone from the field, or not the block step.
	 */
	private Duel ownDuel() {
		if (mw.gameState.getCurrentPlayer() != GameState.Player.P2 || mw.attackSubStep != 2) return null;
		if (mw.p2DeclaredAttackers.size() != 1 || mw.p1DeclaredBlocker == null) return null;
		CardData attackerCard = mw.p2DeclaredAttackers.get(0);
		ForwardTarget attacker = mw.findFieldSlot(attackerCard, false);
		ForwardTarget blocker = mw.findFieldSlot(mw.p1DeclaredBlocker, true);
		if (attacker == null || blocker == null) return null;
		return new Duel(attacker, attackerCard, blocker, mw.autoAbilityTriggers.fieldCardData(blocker));
	}

	/**
	 * A play that changes a battle: a {@code boost} to P2's Character in it ({@link CombatTrick}),
	 * a {@code weaken} of P1's ({@link Removal}), or neither for a choice that sends P1's off
	 * ({@link #stepsOut}) — with the card its choice is
	 * {@code aim}ed at, what it costs, its {@code price} as a {@link TrickPlay} has one, whether P2's Character
	 * {@code leaves} the field, and the battle, to pay for it, and the play.
	 */
	private record BattlePlay(String what, CombatTrick boost, Removal weaken, CardData aim, int discards, int cost, int price, boolean leaves, Runnable play) {}

	/**
	 * The plays that could change {@code b} now, cheapest first: tricks that reach P2's Character — from
	 * hand, Back Attack arrivals, abilities on its field ({@link #availableTricks}) — and removals whose
	 * choice reaches P1's ({@link #removalPlays}). Whether one is worth its price is the caller's
	 * to ask, of what it wins in the battle ({@link #gained}).
	 */
	private List<BattlePlay> battlePlays(Duel b) {
		List<BattlePlay> out = new ArrayList<>();
		for (TrickPlay tp : availableTricks(b.ours(), b.foe(), false))
			out.add(new BattlePlay(tp.what(), tp.trick(), null, b.oursCard(), tp.discards(), tp.cost(), tp.price(), false, tp.play()));
		boolean leaves = stepsOut(b.foe()), acts = leaves && actsOnReturn(b.foe());
		for (RemovalPlay rp : removalPlays(b.foe(), r -> true)) {
			boolean sendsOff = leaves && rp.chooses();
			if (sendsOff && acts) continue;   // what it saves would be broken as the turn ends
			out.add(new BattlePlay(rp.what(), null, sendsOff ? null : rp.removal(), b.foeCard(), rp.discards(), rp.cost(), rp.price(),
					rp.givesItUp() && rp.by() == b.oursCard(), rp.play()));
		}
		out.sort(Comparator.comparingInt(BattlePlay::discards).thenComparingInt(BattlePlay::cost).thenComparingInt(BattlePlay::price));
		return out;
	}

	/**
	 * How the battle between P2's {@code mine} and P1's {@code theirs} comes out once {@code play}
	 * resolves and then {@code pending} — P1's trick under it on the Stack — if any:
	 * {@code [mine survives, theirs survives]}. A blocker {@code play} takes off the field leaves the
	 * attacker standing, and the trick it was waiting for with nothing to land on; one it sends off is no loss to P1.
	 * One P2's Character {@code leaves} to pay for leaves P1's with nothing but the play itself to break it.
	 */
	static boolean[] outcome(Fighter mine, Fighter theirs, BattlePlay play, CombatTrick pending) {
		if (play.leaves()) return new boolean[] { false, play.weaken() == null || !theirs.weakenedBy(play.weaken()).gone() };
		if (play.boost() == null && play.weaken() == null) return new boolean[] { true, true };
		if (play.boost() != null) mine = mine.with(play.boost());
		if (play.weaken() != null) {
			Fighter[] left = weakened(theirs, mine, play.weaken());
			theirs = left[0];
			mine   = left[1];
			if (theirs.gone() || mine.gone()) return new boolean[] { !mine.gone(), !theirs.gone() };
		}
		if (pending != null) theirs = theirs.with(pending);
		return battle(mine, theirs, play.boost());
	}

	/**
	 * After P1 blocks P2's attacker on P2's turn, plays the cheapest trick that decides the battle
	 * ({@link #decide}), and returns whether it did.
	 */
	private boolean playOwnCombatTrick(PriorityWindow window) {
		if (window != PriorityWindow.BLOCK_DECLARED) return false;
		Duel b = ownDuel();
		return b != null && decide(b);
	}

	/**
	 * Plays the cheapest trick that decides {@code b}, a battle blocked and not yet fought, and returns
	 * whether it did: one that saves P2's Character the battle would break ("to save …"), one that breaks a
	 * foe the battle would leave standing beside it ("to break …"), or one that has a Character lost either
	 * way take the foe along ({@link #whyPlay}). A trick boosts P2's ({@link CombatTrick}) or weakens P1's —
	 * damage or power loss that the battle's damage then finishes, or a removal that takes it first
	 * ({@link Removal}). It may discard to pay, since it decides the battle (OT 5c of
	 * cpu-decisions.md, on either turn).
	 */
	private boolean decide(Duel b) {
		Fighter mine = fighterAt(b.ours(), b.foe()), theirs = fighterAt(b.foe(), b.ours());
		boolean[] now = battle(mine, theirs);
		CardData ours = atStake(b.ours(), mine, b.foe(), theirs), foe = atStake(b.foe(), theirs, b.ours(), mine);
		List<BattlePlay> plays = battlePlays(b);
		for (boolean trade : new boolean[] {false, true})
			for (BattlePlay p : plays) {
				String why = whyPlay(ours, foe, now, outcome(mine, theirs, p, null), p.price(), p.cost(), trade);
				if (why == null) continue;
				mw.logEntry("[P2] Combat trick — " + p.what() + reasoning(" " + why));
				aim(p.boost(), p.aim(), b.foeCard());
				p.play().run();
				return true;
			}
		return false;
	}

	/**
	 * Answers P1's trick on its blocker, cast after P2's attacker was blocked on P2's turn, with a
	 * trick of its own that undoes what it would do, and returns whether it did: when P1's boost would
	 * break the attacker that was safe ("to keep … alive"), or save the blocker the battle was
	 * breaking ("so … still breaks …"). The answer resolves first — so a blocker it takes off the
	 * field never receives P1's trick. Only a boost to the blocker is read ({@link CombatTrick}): a
	 * choice that took it, or every Forward P1 controls. (Breaking the blocker outright is
	 * {@link #answerStackEntry}'s, as for any Forward P1's buff is aimed at.)
	 */
	private boolean answerBattleTrick(StackEntry entry) {
		if (entry == null || !entry.isP1()) return false;
		Duel b = ownDuel();
		if (b == null) return false;
		String text = mw.resolvingEffectText(entry);
		CombatTrick pending = trickOn(text, b.foe());
		if (pending == null) return false;
		List<ForwardTarget> targets = mw.liveTargets(entry, false);
		if (pending.subject() != null && (targets == null || !targets.contains(b.foe()))) return false;
		if (pending.turns() && !targets.contains(b.ours())) return false;   // turned onto a card outside the battle
		Fighter mine = fighterAt(b.ours(), b.foe()), theirs = fighterAt(b.foe(), b.ours());
		boolean[] before = battle(mine, theirs), threatened = battle(mine, theirs.with(pending));
		String attackerName = atStake(b.ours(), mine, b.foe(), theirs).name();
		String blockerName = atStake(b.foe(), theirs, b.ours(), mine).name();
		for (BattlePlay p : battlePlays(b)) {
			boolean[] after = outcome(mine, theirs, p, pending);
			String why = before[0] && !threatened[0] && after[0] ? "to keep " + attackerName + " alive"
					: !before[1] && threatened[1] && after[0] && !after[1] ? "so " + attackerName + " still breaks " + blockerName
					: null;
			if (why == null || !worth(gained(b, mine, theirs, threatened, after), p.price())) continue;
			mw.logEntry("[P2] Answers " + entry.source().name() + " — " + p.what() + reasoning(" " + why));
			aim(p.boost(), p.aim(), b.foeCard());
			p.play().run();
			return true;
		}
		return false;
	}

	// ── Follow-up damage (cpu-decisions.md YM 16) ────────────────────────

	/** The card a sacrifice is about to spend, whose own CP no follow-up may count on ({@link #p2CpBackups}). */
	private CardData spentByTheOffer = null;

	/**
	 * Whether, with {@code extraDamage} dealt to P1's Forward at {@code target} — what a sacrifice
	 * buys (28-010R Jack Garland's 9000) — P2 could finish it later this turn: a damage or power-loss
	 * removal, a Summon from hand or an ability on its field, that would break it then and would not
	 * now — what Rydia would add to the Summon counted both times ({@link #summonRemoval}) — which it
	 * can pay for without {@code spent}, while a window it plays removal in is still ahead
	 * — the end of P1's Main Phase 2 on P1's turn (decision 6), its own Main Phase on its own.
	 */
	boolean followUpFinishes(ForwardTarget target, int extraDamage, CardData spent) {
		GameState.GamePhase phase = mw.gameState.getCurrentPhase();
		boolean ahead = mw.gameState.getCurrentPlayer() == GameState.Player.P1
				? phase != GameState.GamePhase.END
				: phase == GameState.GamePhase.MAIN_1 || phase == GameState.GamePhase.ATTACK
						|| phase == GameState.GamePhase.MAIN_2;
		if (!ahead) return false;
		spentByTheOffer = spent;
		try {
			List<CardData> hand = mw.gameState.getP2Hand();
			for (int i = 0; i < hand.size(); i++) {
				CardData c = hand.get(i);
				if (!c.isSummon() || mw.summonCastingBanned(false) || summonsWasted() || !mw.castRestrictionMet(c, false)) continue;
				if (summonFinishes(c, i, target, 0, null)) continue;
				if (summonFinishes(c, i, target, extraDamage, spent)) return true;
			}
			boolean[] found = { false };
			forEachFieldAbility((slot, card, ability) -> {
				if (found[0] || card == spent) return;
				if (!removalBreaks(ability.effectText(), card, target, ability.isSpecial(), extraDamage)
						|| removalBreaks(ability.effectText(), card, target, ability.isSpecial(), 0)) return;
				if (planAbilityCp(ability, card) != null) found[0] = true;
			});
			return found[0];
		} finally {
			spentByTheOffer = null;
		}
	}

	/**
	 * Whether P2 could cast the Summon at hand slot {@code at} to break P1's Forward at {@code target} with
	 * {@code extraDamage} more on it, one way or another ({@link #waysToCast}).
	 */
	private boolean summonFinishes(CardData summon, int at, ForwardTarget target, int extraDamage, CardData spent) {
		for (WayToCast way : waysToCast(summon, at)) {
			if (stepsOut(target) || !choiceReaches(way.text(), summon, target, false)) continue;
			SummonRemoval r = summonRemoval(way.text(), removal -> removalBreaks(removal, target, extraDamage), spent);
			if (r != null && keepingActive(r.boosts(), () -> planCast(summon, at, way)) != null) return true;
		}
		return false;
	}

	// ── Back Attack (cpu-decisions.md OT 4) ──────────────────────────────

	/**
	 * A card P2 keeps in hand for a play later — the Back Attack Character for P1's turn
	 * ({@link #heldBackAttack}), the combat trick for its attacks ({@link #heldTrick}) — and the
	 * active Backups set aside to cast it then.
	 */
	record HeldCard(CardData card, Set<Integer> backups) {}

	/** Set while {@link #heldBackAttack} plans the held card's own payment, which reads the whole row. */
	private boolean planningHeldCard = false;

	/** Set while {@link #heldTrick} plans the trick's own payment, which reads the row the Back Attack reserve leaves. */
	private boolean planningHeldTrick = false;

	/**
	 * Set while {@link #weighAttack} asks what P2 could play once its attacker is blocked, so the
	 * board reads as it will then: the trick is no longer held ({@link #heldTrick}), its Backups free to
	 * pay for it, and the attacker's own 《Dull》 ability spent by the attack ({@link #addFieldAbilityTricks}).
	 */
	private boolean weighingAttack = false;

	/**
	 * The Back Attack Character P2 keeps in hand for P1's turn, with the active Backups set aside to
	 * cast it then — or {@code null}. Asked on P2's own turn only; on P1's turn the reserve is what pays.
	 *
	 * <p>Held: a Character with an ambush use (a Forward, which can block) or an arrival use (an
	 * enters-the-field removal, {@link AutoAbilityTriggers#arrivalIsRemoval}) that the active Backups
	 * can pay for in full, nothing discarded — a card they cannot cover is cast or kept as ever, so
	 * nothing is held that could not be played. The dearest such card, and only one.
	 */
	HeldCard heldBackAttack() {
		if (planningHeldCard || mw.gameState.getCurrentPlayer() != GameState.Player.P2) return null;
		planningHeldCard = true;
		try {
			List<CardData> hand = mw.gameState.getP2Hand();
			HeldCard best = null;
			for (int i = 0; i < hand.size(); i++) {
				CardData c = hand.get(i);
				if (!c.hasTrait(CardData.Trait.BACK_ATTACK) || c.isSummon()) continue;
				if (!c.isForward() && !AutoAbilityTriggers.arrivalIsRemoval(c)) continue;
				if (best != null && c.cost() <= best.card().cost()) continue;
				P2Plan plan = planCast(c, i, true);
				if (plan == null) continue;
				best = new HeldCard(c, Set.copyOf(plan.dullBackups()));
			}
			return best;
		} finally {
			planningHeldCard = false;
		}
	}

	/**
	 * The combat trick P2 keeps for its attacks, with the active Backups set aside to cast it once P1
	 * blocks ({@link #playOwnCombatTrick}) — or {@code null}. Held on P2's turn from Main Phase 1 to
	 * the end of the Attack Phase, while P2 has a Forward that can attack and P1 an active Forward that
	 * could block it; not inside a battle, where it is spent, nor while P2 answers one of P1's Stack
	 * entries. Main Phase 2 has it back: a card it kept from Main Phase 1 would not have attacked this
	 * turn anyway, unless it had Haste.
	 *
	 * <p>The cheapest Summon in hand that reads as a trick ({@link CombatTrick}) able to reach one of
	 * those Forwards, or card with such an ability to use from hand (11-066C Antlion) that saving one of
	 * them or breaking its blocker could be {@link #worth} — and that the Backups the Back Attack reserve
	 * leaves can pay for in full, nothing discarded — so nothing is held that could not be played. Only
	 * one.
	 */
	HeldCard heldTrick() {
		if (planningHeldCard || planningHeldTrick || answeringStack || weighingAttack) return null;
		if (mw.gameState.getCurrentPlayer() != GameState.Player.P2) return null;
		GameState.GamePhase phase = mw.gameState.getCurrentPhase();
		if (phase != GameState.GamePhase.MAIN_1 && !(phase == GameState.GamePhase.ATTACK && mw.attackSubStep <= 0)) return null;
		if (mw.p2CastLimitReached() || mw.summonCastingBanned(false)) return null;
		if (!mw.p1ForwardStates.contains(CardState.ACTIVE)) return null;
		List<ForwardTarget> attackers = new ArrayList<>();
		for (int i = 0; i < mw.p2ForwardCards.size(); i++)
			if (p2ForwardCanAttack(i)) attackers.add(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
		if (attackers.isEmpty()) return null;
		List<ForwardTarget> foes = new ArrayList<>();
		for (int i = 0; i < mw.p1ForwardStates.size(); i++)
			if (mw.p1ForwardStates.get(i) == CardState.ACTIVE) foes.add(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
		planningHeldTrick = true;
		try {
			List<CardData> hand = mw.gameState.getP2Hand();
			HeldCard best = null;
			for (int i = 0; i < hand.size(); i++) {
				CardData c = hand.get(i);
				if (!c.isSummon() || summonsWasted() || (best != null && c.cost() >= best.card().cost())) continue;
				if (mw.summonCastBlocked(c, false) || !mw.castRestrictionMet(c, false)) continue;
				for (WayToCast way : waysToCast(c, i)) {
					if (attackers.stream().noneMatch(a -> {
						CombatTrick trick = trickOn(way.text(), a);
						return trick != null && foes.stream().anyMatch(f -> trickReaches(way.text(), trick, c, a, f, false, false));
					})) continue;
					P2Plan plan = way.extra() == null ? planCast(c, i, true) : planOffer(c, i, way.extra());
					if (plan == null || plan.cardsSpent() > 0) continue;
					best = new HeldCard(c, Set.copyOf(plan.dullBackups()));
					break;
				}
			}
			int least = best == null ? Integer.MAX_VALUE : best.card().cost();
			for (HandUse use : handUses()) {
				int price = priceOf(use);
				if (cardsSpent(use.cp()) > 0 || price >= least) continue;
				if (attackers.stream().noneMatch(a -> {
					CombatTrick trick = trickOn(use.effect(), a);
					return trick != null && foes.stream().anyMatch(f -> worth(Math.max(costOf(a), costOf(f)), price)
							&& trickReaches(use.effect(), trick, use.card(), a, f, false, false));
				})) continue;
				best  = new HeldCard(use.card(), Set.copyOf(use.cp().dulls()));
				least = price;
			}
			return best;
		} finally {
			planningHeldTrick = false;
		}
	}

	/** The held cards — the Back Attack Character, the trick — and those a play before it uses, which no payment discards for CP. */
	private List<CardData> keptInHand() {
		List<CardData> kept = new ArrayList<>(2);
		HeldCard backAttack = heldBackAttack(), trick = heldTrick();
		if (backAttack != null) kept.add(backAttack.card());
		if (trick != null) kept.add(trick.card());
		kept.addAll(before.hand());
		return kept;
	}

	/** Whether {@code c} is one of {@code kept}, by identity: two copies of a printing are two cards. */
	private static boolean isKept(List<CardData> kept, CardData c) {
		for (CardData k : kept) if (k == c) return true;
		return false;
	}

	/** Whether Backup slot {@code bi} is set aside for a held card. */
	private boolean reservedBackup(int bi) {
		HeldCard backAttack = heldBackAttack(), trick = heldTrick();
		return (backAttack != null && backAttack.backups().contains(bi)) || (trick != null && trick.backups().contains(bi));
	}

	/**
	 * Casts a Back Attack Character from hand in {@code window} on P1's turn, when one is worth it
	 * there, and returns whether it did. Three reasons, in order (decision 4):
	 * <ul>
	 *   <li>its arrival removes an opposing Forward now ({@link AutoAbilityTriggers#arrivalRemoves});</li>
	 *   <li>after P1 declares an attack, it is a blocker that survives it and P2 has none
	 *       ({@link #ambushBlocks});</li>
	 *   <li>as P1's Main Phase 2 ends, on the field before P2's turn — paid with Backups alone, which
	 *       are back at P2's Active Phase: the same card is cheaper cast then than paid for in cards
	 *       now.</li>
	 * </ul>
	 * The first two may discard to pay: the play is worth the cards.
	 */
	private boolean playBackAttack(PriorityWindow window) {
		if (mw.gameState.getCurrentPlayer() != GameState.Player.P1 || mw.p2CastLimitReached()) return false;
		List<CardData> hand = mw.gameState.getP2Hand();
		List<Integer> order = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++) order.add(i);
		order.sort((a, b) -> hand.get(b).cost() - hand.get(a).cost());
		ForwardTarget attacker = window == PriorityWindow.ATTACK_DECLARED ? declaredP1Attacker() : null;
		for (int i : order) {
			CardData c = hand.get(i);
			if (!c.hasTrait(CardData.Trait.BACK_ATTACK) || c.isSummon() || !castableOnOpponentsTurn(c)) continue;
			String why = window != PriorityWindow.OTHER ? mw.autoAbilityTriggers.arrivalRemoves(c, false) : null;
			boolean backupsOnly = false;
			if (why == null && attacker != null && ambushBlocks(c, attacker))
				why = "it blocks " + mw.autoAbilityTriggers.fieldCardData(attacker).name() + " and survives";
			if (why == null && window == PriorityWindow.MAIN_2_END) {
				why = "on the field before its own turn";
				backupsOnly = true;
			}
			if (why == null) continue;
			P2Plan plan = planCast(c, i, backupsOnly);
			if (plan == null) continue;
			mw.logEntry("[P2] Back Attack — " + c.name() + reasoning(": " + why));
			executeP2HandPlay(plan);
			return true;
		}
		return false;
	}

	/** P1's one declared attacker as a field slot, or {@code null}: none, or a party. */
	private ForwardTarget declaredP1Attacker() {
		if (mw.p1DeclaredAttackers.size() != 1) return null;
		return mw.findFieldSlot(mw.p1DeclaredAttackers.get(0), true);
	}

	/**
	 * Whether Back Attack Forward {@code card}, played now, would block {@code attacker} and survive
	 * it while nothing P2 already has would ({@link #chooseBlocker}) — the blocker the AI then picks.
	 * Read with the same attacker-side restrictions {@link #chooseBlocker} applies, on the printed power.
	 */
	private boolean ambushBlocks(CardData card, ForwardTarget attacker) {
		if (!card.isForward()) return false;
		CardData a = mw.autoAbilityTriggers.fieldCardData(attacker);
		if (a == null) return false;
		int attackPower = mw.fieldForwardPower(true, attacker.zone(), attacker.idx());
		if (chooseBlocker(attackPower, attacker) != null) return false;
		if (mw.p1CannotBeBlocked.contains(a) || mw.hasSelfCannotBeBlockedFieldAbility(a, true)
				|| mw.attackerConditionallyUnblockable(a, true)) return false;
		if (mw.p1AttackerCostFiltersExclude(a, card.cost())) return false;
		if (mw.attackerPowerFilterExcludes(a, true, card.power())) return false;
		if (mw.carriesHigherPowerBlockShield(a, true) && card.power() > attackPower) return false;
		Fighter theirs = fighterAt(attacker);
		CardData standIn = mw.damageRedirectStandIn(card, false);
		Fighter mine = printed(card);
		if (standIn == null && theirs.cover() == null && !foughtOut(mine, theirs)) return card.power() >= attackPower;
		return battle(mine.coveredBy(standIn == null ? null : aloneAt(mw.findFieldSlot(standIn, false))), theirs)[0];
	}

	/** Whether {@code card} may be cast from P2's hand now, on P1's turn — timing aside, which Back Attack settles. */
	private boolean castableOnOpponentsTurn(CardData card) {
		if (!card.castsAtSummonSpeed()) return false;
		if (clashes(card)) return false;
		if (mw.isP2LightDarkConflict(card)) return false;
		if (card.isBackup() && !mw.p2HasAvailableBackupSlot()) return false;
		return mw.castRestrictionMet(card, false);
	}

	/**
	 * P2's cast of hand card {@code cardIdx}, or {@code null} when it cannot be paid — or not without
	 * spending a card, when {@code backupsOnly}. Priced as P1's hand is, by the card's own modifiers and
	 * P2's field reductions; at its printed price or with the discount or the other cost it prints
	 * ({@link #planDiscountedCast}), whichever costs P2 fewer cards. Where they cost the same, the full
	 * price — unless the other gives nothing up ({@link P2Plan#handsNothingOver}) and leaves more Backups
	 * active. Only where neither can be paid, with Backups removed from the game ({@link #planBackupsRemoved}),
	 * and then with one put into the Break Zone for CP ({@link #planBreakingForCp}).
	 */
	private P2Plan planCast(CardData card, int cardIdx, boolean backupsOnly) {
		P2Plan plan = planUnbroken(card, cardIdx, backupsOnly);
		return plan != null || backupsOnly ? plan : planBreakingForCp(card, cardIdx);
	}

	/** {@link #planCast} with no Backup put into the Break Zone for CP. */
	private P2Plan planUnbroken(CardData card, int cardIdx, boolean backupsOnly) {
		P2Plan full = planAt(card, cardIdx, mw.castCostFor(card, false), null, 0);
		if (full != null && backupsOnly && full.cardsSpent() > 0) full = null;
		P2Plan less = planDiscountedCast(card, cardIdx, backupsOnly);
		if (less == null && full == null) return backupsOnly ? null : planBackupsRemoved(card, cardIdx);
		if (less == null || full == null) return full == null ? less : full;
		boolean better = less.cardsSpent() < full.cardsSpent()
				|| less.cardsSpent() == full.cardsSpent() && less.handsNothingOver()
						&& less.backupsUsed().size() < full.dullBackups().size();
		return better ? less : full;
	}

	/** P2's cast of hand card {@code cardIdx} for {@code cost} CP beside {@code alt} ({@code null}: none), or {@code null}. */
	private P2Plan planAt(CardData card, int cardIdx, int cost, AltPayment alt, int handedOver) {
		List<Integer>        backups     = new ArrayList<>();
		Map<Integer, String> backupElems = new LinkedHashMap<>();
		List<Integer>        discards    = new ArrayList<>();
		Map<Integer, String> discElems   = new LinkedHashMap<>();
		if (!p2PlanPayment(card, cost, cardIdx, backups, backupElems, discards, discElems)) return null;
		return new P2Plan(cardIdx, cost, backups, backupElems, discards, discElems, false, alt, handedOver, false);
	}

	/**
	 * P2's cast of hand card {@code cardIdx} for exactly the CP {@code owed} lists — an Element each, or
	 * empty for any — beside {@code alt}, or {@code null}: 27-027L Kefka's 《Ice》《Earth》《Lightning》, which
	 * needs a source of its own for each. With the fewest discards, then the fewest Backups, and none of the
	 * hand cards at {@code givenUp}, which pay for something else.
	 */
	private P2Plan planOwed(CardData card, int cardIdx, List<String> owed, AltPayment alt, int handedOver, List<Integer> givenUp) {
		Map<String, Integer> elements = new LinkedHashMap<>();
		for (String e : owed) if (!e.isEmpty()) elements.merge(e, 1, Integer::sum);
		CardData[] row = p2CpBackups();
		List<Integer> backups = new ArrayList<>();
		for (int i : mw.backupSlotsToDull(false)) if (p2BackupCanPay(row, i)) backups.add(i);
		List<CardData> hand = mw.gameState.getP2Hand(), kept = keptInHand();
		Set<String> ldGrants = mw.lightDarkDiscardGrants(false);
		List<Integer> discards = new ArrayList<>();
		for (int i = 0; i < hand.size() && !card.altBackupOnlyCp(); i++)
			if (i != cardIdx && !givenUp.contains(i) && !isKept(kept, hand.get(i))
					&& CpPaymentUtils.canDiscardForCp(hand.get(i), ldGrants)) discards.add(i);
		discards.sort(discardOrder(hand));
		Map<Integer, Set<String>> madeBy = new HashMap<>(), thrownFor = new HashMap<>();
		for (int i : backups)
			madeBy.put(i, elements.keySet().stream().filter(e -> p2BackupProduces(row[i], e, card)).collect(Collectors.toSet()));
		for (int i : discards)
			thrownFor.put(i, elements.keySet().stream().filter(hand.get(i)::containsElement).collect(Collectors.toSet()));
		BiPredicate<Collection<Integer>, Collection<Integer>> covers = (dulled, thrown) -> {
			List<Set<String>> sources = new ArrayList<>();
			List<Integer> makes = new ArrayList<>();
			for (int i : dulled) { sources.add(madeBy.get(i));    makes.add(1); }
			for (int i : thrown) { sources.add(thrownFor.get(i)); makes.add(CP_PER_CARD); }
			return CpPaymentUtils.elementCpCoverable(elements, sources, makes);
		};
		if (backups.size() + CP_PER_CARD * discards.size() < owed.size() || !covers.test(backups, discards)) return null;
		for (int d = 0; d <= Math.min(owed.size(), discards.size()); d++)
			for (int b = Math.max(0, owed.size() - CP_PER_CARD * d); b <= Math.min(owed.size(), backups.size()); b++)
				for (Set<Integer> thrown : CpPaymentUtils.choicesOf(discards, d))
					for (Set<Integer> dulled : CpPaymentUtils.choicesOf(backups, b))
						if (covers.test(dulled, thrown))
							return new P2Plan(cardIdx, owed.size(), List.copyOf(dulled), Map.of(), List.copyOf(thrown), Map.of(), false,
									alt, handedOver, false);
		return null;
	}

	/**
	 * Another price a card prints: a discount bought before its cost is paid ("Before paying the cost to
	 * cast X, you can … to reduce the cost required to cast X by N"), or a cost paid instead of its CP
	 * cost. What P2 hands over for it, what that is worth in cards, and the CP left to pay: {@code cost} of
	 * it as the card's own cost is paid, or exactly {@code owed} when that is not {@code null}.
	 */
	private record Discount(AltPayment payment, int worth, int cost, List<String> owed) {
		Discount(AltPayment payment, int worth, int cost) { this(payment, worth, cost, null); }
	}

	/** The Backups a discount being planned hands over, which pay no CP beside it ({@link #p2CpBackups}). */
	private List<CardData> handedOverBackups = List.of();

	/**
	 * P2's cast of {@code card} with its {@link Discount} bought, for the fewest cards and then the
	 * fewest Backups dulled — or {@code null}: it sells none, P2 cannot pay for it, or the play would
	 * cost P2 more cards than the printed cost is worth in discards.
	 */
	private P2Plan planDiscountedCast(CardData card, int cardIdx, boolean backupsOnly) {
		P2Plan best = null;
		for (Discount d : discountsFor(card)) {
			List<CardData> was = handedOverBackups;
			List<CardData> gone = new ArrayList<>();
			for (int slot : d.payment().removeBackups()) gone.add(mw.p2BackupCards[slot]);
			for (ForwardTarget t : d.payment().putToBz()) gone.add(mw.p2BackupCards[t.idx()]);
			handedOverBackups = gone;
			P2Plan plan;
			try {
				plan = d.owed() == null ? planAt(card, cardIdx, d.cost(), d.payment(), d.worth())
						: planOwed(card, cardIdx, d.owed(), d.payment(), d.worth(), List.of());
			} finally {
				handedOverBackups = was;
			}
			if (plan == null || plan.cardsSpent() > (backupsOnly ? 0 : card.cost() / 2)) continue;
			if (best == null || plan.cardsSpent() < best.cardsSpent()
					|| plan.cardsSpent() == best.cardsSpent() && plan.dullBackups().size() < best.dullBackups().size())
				best = plan;
		}
		return best;
	}

	/**
	 * The ways P2 could buy {@code card}'s discount now, those that give up its least valuable cards
	 * first, or the cost it prints in place of its CP cost ({@link #insteadOfCpCost}). Not the two
	 * discounts that cost nothing as they are taken: 17-140S Golbez's, which breaks him, and 20-081H
	 * Fenrir's, which binds its choice.
	 */
	private List<Discount> discountsFor(CardData card) {
		List<Discount> out = new ArrayList<>();
		CardData.AltBzRemovalReduction  fromBreakZone = card.altBzRemovalReduction();
		CardData.AltFieldRemovalPerCard perBackup     = card.altFieldRemovalPerCard();
		CardData.AltFieldRemoval        removal       = card.altFieldRemoval();
		CardData.AltPutToBzReduction    put           = card.altPutToBzReduction();
		if (fromBreakZone != null) {
			List<CardData> zone = mw.gameState.getP2BreakZone();
			BreakZoneWants wants = new BreakZoneWants(mw);
			List<CardData> picks = fromBreakZone.firstPaying(zone.stream().sorted(wants.leastMissedFirst()).toList());
			if (picks != null)
				out.add(new Discount(new AltPayment(0, List.of(), List.of(), List.of(), MainWindow.indexesOf(zone, picks)),
						inCards(wants.lostWith(picks)), mw.costs.altReducedCost(card, false, 0)));
		} else if (perBackup != null) {
			List<Integer> slots = backupsToHandOver(mw.altFieldRemovalPerCardCandidates(perBackup, false));
			for (int n = 1; n <= slots.size(); n++)
				for (Set<Integer> chosen : CpPaymentUtils.choicesOf(slots, n))
					out.add(new Discount(new AltPayment(0, List.of(), List.copyOf(chosen), List.of(), List.of()),
							backupsWorth(n), mw.costs.altReducedCost(card, false, n)));
		} else if (removal != null) {
			for (Set<Integer> chosen : CpPaymentUtils.choicesOf(
					backupsToHandOver(mw.altFieldRemovalCandidates(removal, false)), removal.count()))
				out.add(new Discount(new AltPayment(0, List.of(), List.copyOf(chosen), List.of(), List.of()),
						backupsWorth(removal.count()), mw.costs.altReducedCost(card, false, 0)));
		} else if (put != null) {
			List<Integer> slots = mw.altPutToBzReductionCandidates(put, false).stream()
					.filter(t -> t.zone() == ForwardTarget.CardZone.BACKUP).map(ForwardTarget::idx).toList();
			for (Set<Integer> chosen : CpPaymentUtils.choicesOf(backupsToHandOver(slots), put.count()))
				out.add(new Discount(new AltPayment(0, List.of(), List.of(),
						chosen.stream().map(s -> new ForwardTarget(false, s, ForwardTarget.CardZone.BACKUP)).toList(), List.of()),
						backupsWorth(put.count()), mw.costs.altReducedCost(card, false, 0)));
		} else if (card.altReduction() != null && card.altCrystalCost() > 0
				&& mw.playerCrystals(false) >= card.altCrystalCost()) {
			out.add(new Discount(new AltPayment(card.altCrystalCost(), List.of(), List.of(), List.of(), List.of()),
					othersWantCrystals(card) ? card.altCrystalCost() : 0, mw.costs.altReducedCost(card, false, 0)));
		} else if (card.altReduction() == null) {
			Discount instead = insteadOfCpCost(card);
			if (instead != null) out.add(instead);
		}
		return out;
	}

	/** {@code cp} of worth counted in cards, a part of one as a whole one. */
	private static int inCards(int cp) { return (cp + CP_PER_CARD - 1) / CP_PER_CARD; }

	/**
	 * The cost {@code card} prints "(instead of paying the CP cost)", as P2 would pay it now, or
	 * {@code null}: it prints none, P2 cannot, or it asks too much. Crystals are worth what they are in a
	 * discount. Cards are dulled only where P2 loses nothing by it ({@link #idleToDull}), and those in the
	 * Break Zone are free but for what P2 could have brought back ({@link BreakZoneWants}). Damage it deals P2
	 * (20-075L Cecil) counts as a card a point, and is refused when it loses the game or lets P1 force that
	 * next turn.
	 */
	private Discount insteadOfCpCost(CardData card) {
		List<DullForwardCost> dulls = card.altDullCosts();
		List<String> owed = card.altCpElements();
		int crystals = card.altCrystalCost();
		if (crystals == 0 && owed.isEmpty() && dulls.isEmpty()) return null;
		if (!mw.altConditionMet(card, false) || mw.playerCrystals(false) < crystals) return null;
		List<Integer> fromBreakZone = mw.selectAltBzRemovals(false, card.altBzRemovals());
		List<ForwardTarget> dulled = idleToDull(card, dulls);
		if (fromBreakZone == null || dulled == null) return null;
		int damage = mw.cannotLoseTheGame(false) ? 0 : CPUOptional.selfDamageIn(card.altDrawbackText());
		if (opensLethal(List.of(), card, damage)
				|| damage > 0 && mw.gameState.getP2DamageZone().size() + damage >= CPUOptional.LOSING_DAMAGE) return null;
		int lost = fromBreakZone.isEmpty() ? 0
				: new BreakZoneWants(mw).lostWith(fromBreakZone.stream().map(mw.gameState.getP2BreakZone()::get).toList());
		return new Discount(new AltPayment(crystals, dulled, List.of(), List.of(), fromBreakZone),
				(othersWantCrystals(card) ? crystals : 0) + damage + inCards(lost), owed.size(), owed);
	}

	/**
	 * The cards P2 would dull to pay {@code card}'s {@code costs} — none, for no such cost — or {@code null}
	 * when it should not. A Backup not set aside for another play; and a Forward or Monster with nothing
	 * left to do this turn, being any once the attacks are over, whoever's turn it is, and on P2's own turn
	 * one that cannot attack. None that is frozen, which P2's next Active Phase would leave dull. Backups
	 * first, then the weakest; and on P2's turn never so many that P1 could force lethal next turn through
	 * the rest and {@code card} ({@link #opensLethal}) — dulled on P1's, they are active again before that.
	 */
	private List<ForwardTarget> idleToDull(CardData card, List<DullForwardCost> costs) {
		if (costs.isEmpty()) return List.of();
		boolean ownTurn = mw.gameState.getCurrentPlayer() == GameState.Player.P2;
		if (card.altDullYourTurnOnly() && !ownTurn) return null;
		boolean attacksOver = mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2;
		List<ForwardTarget> attackers = attacksOver ? List.of() : p2AttackSlots();
		Predicate<ForwardTarget> idle = t -> !mw.fieldSlotFrozenAt(t) && !keptForBoost.contains(mw.autoAbilityTriggers.fieldCardData(t))
				&& (t.zone() == ForwardTarget.CardZone.BACKUP ? !reservedBackup(t.idx()) && mw.p2BackupCards[t.idx()] != spentByTheOffer
						: attacksOver || ownTurn && !attackers.contains(t));
		List<ForwardTarget> picks = mw.altDullAssignment(costs, List.of(), dfc -> mw.altDullCandidates(dfc, false).stream()
				.filter(idle)
				.sorted(Comparator.comparing((ForwardTarget t) -> t.zone() != ForwardTarget.CardZone.BACKUP)
						.thenComparingInt(t -> mw.fieldForwardPower(false, t.zone(), t.idx())))
				.toList());
		if (picks == null) return null;
		List<CardData> away = picks.stream().filter(t -> t.zone() == ForwardTarget.CardZone.FORWARD)
				.map(mw.autoAbilityTriggers::fieldCardData).toList();
		return ownTurn && opensLethal(away, card, 0) ? null : picks;
	}

	/**
	 * P2's cast of 18-123L Sonon for 1 Earth and 1 Lightning Backup removed from the game, or
	 * {@code null}. Weighed as Kefka 4-080L's three Forwards are ({@link #p2PlanAltPutToBzCost}), once P2
	 * cannot raise the CP: only when its arrival takes a P1 Forward, and that Forward and Sonon together
	 * cost more than the Backups did.
	 */
	private P2Plan planBackupsRemoved(CardData card, int cardIdx) {
		if (card.altReduction() != null || card.altFieldRemovals().isEmpty()) return null;
		List<Integer> slots = mw.altFieldRemovalPicks(card.altFieldRemovals(), false, this::backupsToHandOver);
		int taken = mw.autoAbilityTriggers.costTakenByArrivalPowerLoss(card, false);
		if (slots == null || taken < 0) return null;
		if (slots.stream().mapToInt(s -> mw.p2BackupCards[s].cost()).sum() >= card.cost() + taken) return null;
		return new P2Plan(cardIdx, 0, List.of(), Map.of(), List.of(), Map.of(), false,
				new AltPayment(0, List.of(), slots, List.of(), List.of()), slots.size(), false);
	}

	/**
	 * {@code slots} in the order P2 would give the Backups up, less those set aside for another play: a
	 * Backup that is not active, which could pay nothing this turn, then the cheapest.
	 */
	private List<Integer> backupsToHandOver(List<Integer> slots) {
		return slots.stream()
				.filter(s -> !reservedBackup(s) && !keptForBoost.contains(mw.p2BackupCards[s])
						&& mw.p2BackupCards[s] != spentByTheOffer)
				.sorted(Comparator.comparing((Integer s) -> mw.p2BackupStates[s] == CardState.ACTIVE)
						.thenComparingInt(s -> mw.p2BackupCards[s].cost()))
				.toList();
	}

	/**
	 * What {@code n} of P2's Backups are worth, counted in cards: two each, for the card and the CP it
	 * would go on making — and one less from a full row, which has no room for the next one drawn.
	 */
	private int backupsWorth(int n) { return 2 * n - (mw.p2HasAvailableBackupSlot() ? 0 : 1); }

	/** Whether a card other than {@code card} on P2's field or in its hand asks for Crystals. */
	private boolean othersWantCrystals(CardData card) {
		return Stream.of(mw.p2ForwardCards, Arrays.asList(mw.p2BackupCards), mw.p2MonsterCards, mw.gameState.getP2Hand())
				.flatMap(Collection::stream).filter(Objects::nonNull)
				.anyMatch(c -> c != card && asksForCrystals(c));
	}

	// ── Extra costs ("you may pay an extra 《…》"), and Backups broken for CP ─────

	/**
	 * One way P2 could pay a card's extra cost now: the payment, the CP it adds to the cast (an Element each,
	 * or empty for any), what it gives up counted in cards, what the cards it takes out of the Break Zone would
	 * still have been worth there ({@link BreakZoneWants#lostWith}), and the text the card resolves with it paid.
	 */
	private record ExtraCostOffer(ExtraPayment payment, List<String> cp, int cards, int lost, String text) {}

	/** One way P2 could cast a Summon: what it would resolve, with {@code extra} paid ({@code null}: nothing). */
	private record WayToCast(String text, ExtraCostOffer extra) {}

	/** Every way P2 could cast the Summon at hand slot {@code at} (-1: a borrowed one), without its extra cost first. */
	private List<WayToCast> waysToCast(CardData summon, int at) {
		if (summon.extraCost() == null) return List.of(new WayToCast(summon.summonEffect(), null));
		if (at >= 0 && mw.costs.doublecastsFree(summon, false)) return waysToCastFree(summon);
		List<WayToCast> out = new ArrayList<>();
		if (!onlyWithExtraCost(summon)) out.add(new WayToCast(unpaidText(summon), null));
		for (ExtraCostOffer offer : extraCostOffers(summon, at)) out.add(new WayToCast(offer.text(), offer));
		return out;
	}

	/**
	 * How P2 could cast {@code summon} without paying its cost, if it would do anything: no extra cost can be
	 * paid for such a cast, but the actions Crystals buy off a menu come with it ({@link MainWindow#showFreeSummonOnStack}).
	 */
	private static List<WayToCast> waysToCastFree(CardData summon) {
		if (onlyWithExtraCost(summon)) return List.of();
		boolean menu = summon.extraCost() != null && summon.extraCost().type() == ExtraCost.Type.CRYSTAL;
		return List.of(new WayToCast(menu ? ActionResolver.applyExtraCostPaid(extraCostText(summon)) : unpaidText(summon), null));
	}

	/** P2's cast of hand card {@code at} that {@code way}, or {@code null} when it cannot be paid. */
	private P2Plan planCast(CardData card, int at, WayToCast way) {
		return way.extra() == null ? planCast(card, at, false) : planOffer(card, at, way.extra());
	}

	/**
	 * P2's cast of the Summon {@code card} as an effect of its own lets it, at hand slot {@code at} or just revealed
	 * (-1), or {@code null} not to: only at something it can hit, and with its extra cost where {@link #planAtItsBest}
	 * has it. A revealed one (7-127L Yuna) stays on the deck unless paid for with at most one hand card.
	 */
	MainWindow.EffectCast planEffectCast(CardData card, int at) {
		if (summonsWasted()) return null;
		P2Plan plain = summonHasSomethingToHit(card) ? planAt(card, at, mw.castCostFor(card, false), null, 0) : null;
		P2Plan plan = planAtItsBest(card, at, at < 0 && plain != null && plain.cardsSpent() > 1 ? null : plain, null);
		return plan == null ? null : new MainWindow.EffectCast(plan.extra(),
				new CastPayment(plan.discardIndices(), plan.dullBackups(), plan.backupElements(), plan.breaks()), plan.aim());
	}

	/**
	 * The Summon in P2's hand it would cast where an effect lets it cast one of the {@code offered} without paying the
	 * cost: the dearest of those it may cast and has something to hit with, or {@code null}.
	 */
	CardData bestFreeSummon(Predicate<CardData> offered) {
		return mw.gameState.getP2Hand().stream()
				.filter(c -> c.isSummon() && offered.test(c) && !onlyWithExtraCost(c) && mw.castRestrictionMet(c, false)
						&& !mw.summonCastBlocked(c, false) && summonHasSomethingToHit(c))
				.max(Comparator.comparingInt(CardData::cost)).orElse(null);
	}

	/** What {@code card} prints its extra cost on: a Summon's effect, or the enters-the-field ability that asks after it. */
	private static String extraCostText(CardData card) {
		if (card.isSummon()) return card.summonEffect() == null ? "" : card.summonEffect();
		return AutoAbilityTriggers.ownArrivalEffects(card).stream()
				.filter(t -> !ActionResolver.applyExtraCostPaid(t).equals(ActionResolver.stripExtraCostClause(t)))
				.findFirst().orElse("");
	}

	/** What {@code summon} does cast without its extra cost, or its effect as printed when it has none. */
	private static String unpaidText(CardData summon) {
		return summon.extraCost() == null ? summon.summonEffect() : ActionResolver.stripExtraCostClause(extraCostText(summon));
	}

	/**
	 * Whether {@code card} is a Summon that does nothing unless its extra cost is paid: 18-136S Titan and 24-065H
	 * Fenrir, which read the card it took, and 24-038H Valefor, whose 《X》 is 0 without it.
	 */
	private static boolean onlyWithExtraCost(CardData card) {
		ExtraCost cost = card.isSummon() ? card.extraCost() : null;
		return cost != null && (cost.type() == ExtraCost.Type.CP_X || ONLY_WITH_EXTRA_COST.matcher(unpaidText(card)).find());
	}

	private static final Pattern ONLY_WITH_EXTRA_COST = Pattern.compile("(?i)\\bby\\s+the\\s+extra\\s+cost\\b");

	/**
	 * The ways P2 could pay the extra cost of {@code card}, at hand slot {@code cardIdx} or borrowed (-1), CP
	 * aside: from the Break Zone the cards the cost takes that it will miss least ({@link BreakZoneWants}) — for
	 * Titan one of each power, the weakest first, and never {@code card} itself, which is on the Stack by then — a hand card of each
	 * cost for Fenrir, and an 《X》 of each cost it could then play out of its deck for Valefor. Crystals count as
	 * cards where another card wants them.
	 */
	private List<ExtraCostOffer> extraCostOffers(CardData card, int cardIdx) {
		ExtraCost cost = card.extraCost();
		if (cost == null || !card.castElementsAllowed().isEmpty() || card.cpBackupElement() != null) return List.of();
		if (cardIdx >= 0 && mw.costs.doublecastsFree(card, false)) return List.of();
		String text = ActionResolver.applyExtraCostPaid(extraCostText(card));
		List<ExtraCostOffer> out = new ArrayList<>();
		switch (cost.type()) {
			case CP_FIXED -> out.add(new ExtraCostOffer(ExtraPayment.cpFixed(), cost.cpElements(), 0, 0, text));
			case CRYSTAL -> {
				if (mw.playerCrystals(false) >= cost.count())
					out.add(new ExtraCostOffer(ExtraPayment.crystals(cost.count()), List.of(),
							othersWantCrystals(card) ? cost.count() : 0, 0, text));
			}
			case BZ_REMOVE -> {
				List<CardData> zone = mw.gameState.getP2BreakZone();
				if (zone.stream().filter(c -> c != card && cost.matches(c)).count() < cost.count()) break;
				BreakZoneWants wants = new BreakZoneWants(mw);
				List<CardData> takes = zone.stream().filter(c -> c != card && cost.matches(c)).sorted(wants.leastMissedFirst()).toList();
				Matcher byPower = ActionResolverPatterns.FOLLOWUP_DAMAGE_EXTRA_COST_POWER.matcher(text);
				if (cost.count() != 1 || !byPower.find()) {
					List<CardData> gone = takes.subList(0, cost.count());
					out.add(new ExtraCostOffer(ExtraPayment.bzRemovals(MainWindow.indexesOf(zone, gone)), List.of(), 0,
							wants.lostWith(gone), text));
					break;
				}
				Map<Integer, CardData> ofPower = new TreeMap<>();
				for (CardData c : takes) ofPower.putIfAbsent(c.power(), c);
				ofPower.values().stream().sorted(wants.leastWantedFirst()).forEach(c -> out.add(new ExtraCostOffer(
						ExtraPayment.bzRemovals(MainWindow.indexesOf(zone, List.of(c))), List.of(), 0, wants.lostWith(List.of(c)),
						byPower.replaceFirst("Deal it " + c.power() + " damage."))));
			}
			case DISCARD_HAND -> {
				List<CardData> hand = mw.gameState.getP2Hand(), kept = keptInHand();
				Matcher byCost = ActionResolverPatterns.FOLLOWUP_IF_COST_EQUALS_DISCARD_BREAK_DRAW.matcher(text);
				if (cost.count() != 1 || !byCost.find()) break;
				Set<Integer> costs = new HashSet<>();
				for (int i : IntStream.range(0, hand.size()).boxed().sorted(discardOrder(hand)).toList()) {
					if (i == cardIdx || isKept(kept, hand.get(i)) || !costs.add(hand.get(i).cost())) continue;
					out.add(new ExtraCostOffer(ExtraPayment.handDiscards(List.of(i)), List.of(), 1, 0,
							byCost.replaceFirst("Break it. Draw ${draw} card.")
									.replaceFirst("(?i)^choose 1 Forward", "$0 of cost " + hand.get(i).cost())));
				}
			}
			case CP_X -> {
				Matcher play = REVEALS_AND_PLAYS.matcher(text.replaceAll("\\bcost\\s+(?:X|《X》)", "cost 99"));
				if (!play.matches()) break;
				for (int x : playableFromDeck(play, card).stream().map(CardData::cost).filter(c -> c > 0).collect(Collectors.toCollection(TreeSet::new)))
					out.add(new ExtraCostOffer(ExtraPayment.cpX(x), Collections.nCopies(x, ""), 0, 0,
							text.replaceAll("\\bcost\\s+(?:X|《X》)", "cost " + x)));
			}
		}
		return out;
	}

	/**
	 * P2's cast of {@code card}, at hand slot {@code cardIdx} or borrowed (-1), with {@code offer} paid — with a
	 * Backup broken for CP where nothing less raises it — or {@code null} when it cannot be.
	 */
	private P2Plan planOffer(CardData card, int cardIdx, ExtraCostOffer offer) {
		List<String> owed = new ArrayList<>(castOwed(card, cardIdx));
		owed.addAll(offer.cp());
		P2Plan plan = planOwed(card, cardIdx, owed, null, offer.cards(), offer.payment().handDiscards());
		if (plan == null) plan = planOwedBreaking(card, cardIdx, owed, offer.cards(), offer.payment().handDiscards());
		return plan == null ? null : plan.paying(offer.payment(), null).losing(offer.lost());
	}

	/**
	 * The CP casting {@code card} costs P2 now, an Element each, or empty for CP of any: from hand slot
	 * {@code cardIdx}, or (-1) out of its LB deck or as the card it was given leave to cast.
	 */
	private List<String> castOwed(CardData card, int cardIdx) {
		PlayableEntry borrowed = cardIdx < 0 ? mw.bzPlayableP2.get(card) : null;
		int cost = Math.max(0, borrowed == null ? mw.castCostFor(card, false) : mw.borrowedCastCost(card, borrowed, false));
		boolean any = p2CastElementsNeeded(card) == 0 || borrowed != null && borrowed.anyElement();
		return any ? Collections.nCopies(cost, "") : card.castCpElements(cost);
	}

	/**
	 * The cast of {@code card}, at hand slot {@code cardIdx} or borrowed (-1), P2 makes, given {@code plain}, the
	 * one without its extra cost: with that paid where what it adds ({@link #effectWorth}) is more than it costs,
	 * {@code plain} otherwise. A
	 * Summon that would do nothing either way is kept — {@code null} — if this can read it. {@code answered}
	 * is the Stack entry the cast answers, if it is made for one.
	 */
	private P2Plan planAtItsBest(CardData card, int cardIdx, P2Plan plain, StackEntry answered) {
		boolean onlyPaid = onlyWithExtraCost(card);
		if (card.extraCost() == null || !onlyPaid && (plain == null || plain.altPayment() != null || !plain.breaks().isEmpty()))
			return plain;
		int perBackup = backupCpWorth(card);
		String without = onlyPaid ? "" : ActionResolver.stripExtraCostClause(extraCostText(card));
		EffectWorth plainWorth = effectWorth(without, card, plain, answered);
		P2Plan best = onlyPaid || card.isSummon() && plainWorth != null && plainWorth.most() <= 0 ? null : plain;
		double plainNet = best == null ? 0 : (plainWorth == null ? 0 : plainWorth.most()) - priceOf(plain, perBackup);
		double most = plainNet;
		for (ExtraCostOffer offer : extraCostOffers(card, cardIdx)) {
			P2Plan plan = planOffer(card, cardIdx, offer);
			if (plan == null) continue;
			EffectWorth worth = effectWorth(offer.text(), card, plan, answered);
			// Unread but for what the extra cost adds behind it (18-045C Dryad's "also draw 1 card").
			if (plainWorth == null)
				worth = offer.text().startsWith(without) ? effectWorth(offer.text().substring(without.length()).trim(), card, plan, answered) : null;
			if (worth == null || worth.most() - priceOf(plan, perBackup) <= most) continue;
			most = worth.most() - priceOf(plan, perBackup);
			best = plan.paying(offer.payment(), card.isSummon() && worth.aim() != null ? mw.autoAbilityTriggers.fieldCardData(worth.aim()) : null);
		}
		return best;
	}

	/**
	 * What {@code plan} costs P2 in CP: {@code perBackup} for each Backup it dulls, a card's worth for each it
	 * spends, and what it loses of what is in its Break Zone.
	 */
	private static int priceOf(P2Plan plan, int perBackup) {
		return perBackup * plan.dullBackups().size() + CP_PER_CARD * plan.cardsSpent() + plan.lost();
	}

	/**
	 * What a play that decides something, a trick or a removal, has to win to be {@link #worth} casting as
	 * {@code plan}: nothing for CP and hand cards, which are there to be spent on it, but all it costs once that
	 * is a Backup or a card it could have brought back out of its Break Zone.
	 */
	private static int stakeOf(P2Plan plan) {
		return plan.breaks().isEmpty() ? plan.lost() : priceOf(plan, 1);
	}

	/**
	 * What the CP of one of P2's Backups is worth to it beside casting {@code card}: 1, or nothing when no other
	 * card in its hand could be cast with it this turn. On P1's turn nothing: they are active again before P2's.
	 */
	private int backupCpWorth(CardData card) {
		if (mw.gameState.getCurrentPlayer() == GameState.Player.P1) return 0;
		List<CardData> hand = mw.gameState.getP2Hand();
		CardData[] row = p2CpBackups();
		int within = CP_PER_CARD * Math.max(0, hand.size() - 2);
		for (int i = 0; i < row.length; i++) if (p2BackupCanPay(row, i)) within++;
		for (CardData c : hand) {
			if (c == card || mw.castCostFor(c, false) > within || !mw.castRestrictionMet(c, false)) continue;
			if (c.isSummon() ? mw.summonCastingBanned(false) || mw.summonCastBlocked(c, false) || !summonHasSomethingToHit(c)
					: !mw.autoAbilityTriggers.couldEnterField(c, false) || clashes(c)) continue;
			return 1;
		}
		return 0;
	}

	/**
	 * P2's cast of {@code card} — hand card {@code cardIdx}, or (-1) one out of its LB deck or that it was given
	 * leave to cast — with one of its Backups put into the Break Zone for part of the CP (8-053H Sherlotta),
	 * which may be dulled for more besides; or {@code null}: it has none to give, the rest cannot be paid, or
	 * the play would cost it more cards than the printed cost is worth in discards.
	 */
	private P2Plan planBreakingForCp(CardData card, int cardIdx) {
		if (onlyWithExtraCost(card) || backupsWorth(1) > card.cost() / 2) return null;
		P2Plan plan = planOwedBreaking(card, cardIdx, castOwed(card, cardIdx), 0, List.of());
		return plan == null || plan.cardsSpent() > card.cost() / 2 ? null : plan;
	}

	/** {@link #planOwed} with one of P2's Backups broken for part of the CP, for the fewest cards. */
	private P2Plan planOwedBreaking(CardData card, int cardIdx, List<String> owed, int handedOver, List<Integer> givenUp) {
		if (!card.castElementsAllowed().isEmpty() || card.cpBackupElement() != null) return null;
		P2Plan best = null;
		for (BrokenForCp b : backupsBreakable(owed)) {
			P2Plan plan = planOwed(card, cardIdx, b.left(), null, handedOver + backupsWorth(1), givenUp);
			if (plan == null || best != null && plan.cardsSpent() >= best.cardsSpent()) continue;
			best = plan.breaking(b.slot(), b.element());
		}
		return best;
	}

	/** A Backup of P2's put into the Break Zone for CP: its slot, the Element it makes, and what of the CP owed that leaves. */
	private record BrokenForCp(int slot, String element, List<String> left) {}

	/** The ways one of P2's Backups could be broken for part of {@code owed}, an Element each or empty for any; the one it misses least first. */
	private List<BrokenForCp> backupsBreakable(List<String> owed) {
		Map<Integer, Integer> makes = mw.breakForCpBackupSlots(false);
		List<BrokenForCp> out = new ArrayList<>();
		if (makes.isEmpty() || owed.isEmpty()) return out;
		for (int slot : backupsToHandOver(List.copyOf(makes.keySet())))
			for (String pays : new LinkedHashSet<>(owed)) {
				List<String> left = new ArrayList<>(owed);
				left.remove(pays);
				for (int more = 1; more < makes.get(slot); more++) if (!left.remove(pays)) left.remove("");
				out.add(new BrokenForCp(slot, pays.isEmpty() ? mw.p2BackupCards[slot].elements()[0] : pays, left));
			}
		return out;
	}

	/**
	 * What an effect is worth to P2 as the board stands, counted as {@link #CP_PER_CARD} counts a card and
	 * printed cost counts CP: {@code flat}, whatever it chooses, and what each card it may choose adds.
	 */
	private record EffectWorth(double flat, Map<ForwardTarget, Integer> at) {
		static final EffectWorth NOTHING = new EffectWorth(0, Map.of());

		EffectWorth plus(double more) { return new EffectWorth(flat + more, at); }

		/** The card worth choosing most, or {@code null}. */
		ForwardTarget aim() {
			return at.entrySet().stream().filter(e -> e.getValue() > 0).max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
		}

		double most() { return flat + (aim() == null ? 0 : at.get(aim())); }
	}

	private static final Pattern EX_BURST_MARK = Pattern.compile("(?i)^EX\\s+BURST\\s+");
	private static final Pattern WORTH_MENU = Pattern.compile(
			"(?is)^select\\s+(?:up\\s+to\\s+)?(?<n>\\d+)\\s+of\\s+the\\s+\\d+\\s+following\\s+actions\\.(?<rest>.*)$");
	/** The last sentence of an effect, where it is one of these: "Draw 1 card.", "Return Shiva to its owner's hand." */
	private static final Pattern WORTH_TAIL = Pattern.compile("(?is)^(?<head>(?:.*\\.)?)\\s*(?:draw\\s+(?<draws>\\d+)\\s+cards?"
			+ "|your\\s+opponent\\s+discards\\s+(?<discards>\\d+)\\s+cards?(?:\\s+from\\s+(?:his/her|their)\\s+hand)?|return\\s+(?<back>[^.]+?)\\s+to\\s+its\\s+owner's\\s+hand)\\.$");
	private static final Pattern WORTH_CHOICE_ALONE = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?\\d+\\s+[^.]+\\.$");
	private static final Pattern WORTH_BREAKS_ALL = Pattern.compile("(?i)^break\\s+all\\s+the\\s+Forwards\\s+of\\s+cost\\s+(?<n>\\d+)\\s+or\\s+less\\.$");
	private static final Pattern WORTH_P1_SELECTS = Pattern.compile("(?i)^your\\s+opponent\\s+selects\\s+(?:up\\s+to\\s+)?(?<n>\\d+)\\s+Forwards?"
			+ "(?<monsters>\\s+(?:and/)?or\\s+Monsters?)?\\s+they\\s+control(?:\\s+\\(select\\s+as\\s+many\\s+as\\s+possible\\))?\\.\\s+"
			+ "Put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone\\.$");
	private static final Pattern WORTH_DULLS = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?\\d+\\s+(?:Forward|Character)s?(?:\\s+opponent\\s+controls)?\\.\\s+"
			+ "dull\\s+(?:it|them)(?<freezes>\\s+and\\s+freeze\\s+(?:it|them))?\\.$");
	private static final Pattern WORTH_REMOVES = Pattern.compile("(?i)\\bremove\\s+it\\s+from\\s+the\\s+game\\.$");
	private static final Pattern WORTH_BREAKS_MONSTER = Pattern.compile("(?i)^choose\\s+1\\s+Monster(?:\\s+opponent\\s+controls)?\\.\\s+break\\s+it\\.$");
	private static final Pattern WORTH_MULTI_ELEMENT = Pattern.compile("(?i)^(?<choice>choose\\s+1\\s+Forward(?:\\s+opponent\\s+controls)?\\.)\\s+"
			+ "deal\\s+it\\s+(?<n>\\d+)\\s+damage\\.\\s+If\\s+it\\s+is\\s+a\\s+Multi-Element\\s+Forward,\\s+deal\\s+it\\s+(?<multi>\\d+)\\s+damage\\s+instead\\.$");
	/** An ability used from the Break Zone that plays its own card: "Play Edge onto the field." (20-044L) */
	private static final Pattern WORTH_PLAYS_ITSELF = Pattern.compile("(?i)^play\\s+(?<name>.+?)\\s+onto\\s+the\\s+field(?:\\s+dull)?\\.$");
	private static final Pattern WORTH_SEARCHES_ONTO_FIELD = Pattern.compile(
			"(?i)^search\\s+for\\s+1\\s+[^.]+?\\s+and\\s+play\\s+it\\s+onto\\s+the\\s+field(?:\\s+dull)?\\.$");
	private static final Pattern WORTH_BOOSTS = Pattern.compile("(?i)^(?:(?<all>all\\s+the\\s+Forwards\\s+you\\s+control\\s+gain)"
			+ "|choose\\s+1\\s+Forward\\s+you\\s+control\\.\\s+It\\s+gains)\\s+\\+\\d+\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\.$");
	private static final Pattern WORTH_ACTIVATES = Pattern.compile("(?i)^activate\\s+all\\s+the\\s+(?<kind>Forward|Character|Backup)s\\s+you\\s+control\\.$");
	/** "Choose up to 2 Forwards. Deal them 9000 damage." (24-110L Bahamut (XVI)): each choice what the same done to one card is. */
	private static final Pattern WORTH_SEVERAL = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?(?<n>[2-9])\\s+(?<what>[^.]*?\\bForward)s(?<rest>[^.]*)\\.\\s+"
			+ "(?<does>deal\\s+them\\s+\\d+\\s+damage|break\\s+them)\\.$");
	/** "Choose 1 Forward opponent controls. If your opponent doesn't pay 《3》, deal it 9000 damage." (24-058R Titan (XVI)) */
	private static final Pattern WORTH_UNLESS_PAID = Pattern.compile("(?i)^(?<choice>choose\\s+1\\s+[^.]+\\.)\\s+If\\s+your\\s+opponent\\s+doesn't\\s+pay\\s+"
			+ "《(?<n>\\d+)》,\\s+(?<does>[^.]+\\.)$");
	/** "Choose up to 3 Forwards. They gain "At the beginning of your opponent's Attack Phase, if you don't pay 《1》, break this Forward."" (29-068L Titan (XVI)) */
	private static final Pattern WORTH_BREAKS_AT_ATTACK = Pattern.compile("(?i)^choose\\s+up\\s+to\\s+(?<n>\\d+)\\s+Forwards\\.\\s+They\\s+gain\\s+"
			+ "['\"]At\\s+the\\s+beginning\\s+of\\s+your\\s+opponent's\\s+Attack\\s+Phase,\\s+if\\s+you\\s+don't\\s+pay\\s+《1》,\\s+break\\s+this\\s+Forward\\.['\"]"
			+ "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\.$");
	private static final Pattern WORTH_FREEZES_ALL = Pattern.compile("(?i)^freeze\\s+all\\s+the\\s+(?<kind>Forward|Character)s\\s+opponent\\s+controls\\.$");
	private static final Pattern WORTH_CASTS_FREE = Pattern.compile("(?i)^(?:you\\s+may\\s+)?cast\\s+1\\s+Summon\\s+of\\s+cost\\s+(?<n>\\d+)\\s+or\\s+less\\s+"
			+ "from\\s+your\\s+hand\\s+without\\s+paying\\s+the\\s+cost\\.$");
	private static final Pattern WORTH_SHIELDS = Pattern.compile("(?i)^(?:During\\s+this\\s+turn,\\s+if\\s+a\\s+Forward\\s+you\\s+control\\s+is\\s+dealt\\s+damage,"
			+ "\\s+reduce\\s+the\\s+damage\\s+by\\s+\\d+\\s+instead"
			+ "|choose\\s+1\\s+Forward\\.\\s+It\\s+gains\\s+['\"]This\\s+Forward\\s+cannot\\s+be\\s+chosen\\s+by\\s+your\\s+opponent's\\s+abilities\\.['\"]"
			+ "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)\\.$");
	private static final Pattern WORTH_HOLDS = Pattern.compile("(?i)^choose\\s+1\\s+Forward\\.\\s+It\\s+gains\\s+['\"]This\\s+Forward\\s+cannot\\s+attack\\s+or\\s+block\\.['\"]"
			+ "\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\.$");
	/** "Reveal the top 5 cards of your deck. Play up to 1 Wind Character or Earth Character of cost 5 or less among them onto the field …" */
	private static final Pattern REVEALS_AND_PLAYS = Pattern.compile("(?is)^reveal\\s+the\\s+top\\s+(?<n>\\d+)\\s+cards\\s+of\\s+your\\s+deck\\.\\s+"
			+ "Play\\s+(?:up\\s+to\\s+)?1\\s+(?<what>\\w+\\s+Character(?:\\s+or\\s+\\w+\\s+Character)?)\\s+of\\s+cost\\s+(?<cost>\\d+)\\s+or\\s+less\\s+"
			+ "among\\s+them\\s+onto\\s+the\\s+field\\b.*\\bto\\s+the\\s+bottom\\s+of\\s+your\\s+deck(?:\\s+in\\s+any\\s+order)?\\.$");

	/**
	 * What {@code text}, resolving for P2 off {@code source} cast with {@code plan} ({@code null}: not known), is
	 * worth as the board stands, or {@code null} for a wording this does not read end to end — the ones the
	 * cards with an extra cost print. {@code answered} is the Stack entry it is made in answer to, if any.
	 */
	private EffectWorth effectWorth(String text, CardData source, P2Plan plan, StackEntry answered) {
		String core = EX_BURST_MARK.matcher(text.trim()).replaceFirst("");
		Matcher menu = WORTH_MENU.matcher(core);
		if (menu.matches()) {
			int picks = Integer.parseInt(menu.group("n"));
			// "If you selected 2 actions, the cost … is increased": one fewer without it.
			if (source.extraCost() != null && source.extraCost().type() == ExtraCost.Type.CRYSTAL && (plan == null || plan.extra() == null)) picks--;
			List<EffectWorth> options = ActionResolver.selectFollowingOptions(menu.group("rest")).stream()
					.map(o -> effectWorth(o, source, plan, answered)).map(w -> w == null ? EffectWorth.NOTHING : w).toList();
			return new EffectWorth(bestPicks(options, 0, picks, Set.of()), Map.of());
		}
		TargetSpec spec = ActionResolver.targetSpec(core, source);
		if (spec != null && spec.zone() == null && hasToBeCancelled(spec, mw.eligibleChoiceTargets(spec, source, false, false), source)) return EffectWorth.NOTHING;
		double tails = 0;
		for (Matcher tail = WORTH_TAIL.matcher(core); tail.matches(); tail = WORTH_TAIL.matcher(core)) {
			String back = tail.group("back");
			if (tail.group("draws") != null) {
				int draws = Integer.parseInt(tail.group("draws"));
				if (mw.gameState.getP2MainDeck().size() - draws >= CPUOptional.DRAW_PHASE_CARDS) tails += CP_PER_CARD * draws;
			} else if (tail.group("discards") != null) {
				tails += CP_PER_CARD * Math.min(Integer.parseInt(tail.group("discards")), mw.gameState.getP1Hand().size());
			} else if (back.equalsIgnoreCase(source.name())) {
				tails += CP_PER_CARD;
			} else if (back.equalsIgnoreCase("that Forward")) {
				ForwardTarget t = answered == null || !answered.isP1() ? null : mw.findFieldSlot(answered.source(), true);
				if (t != null && t.zone() == ForwardTarget.CardZone.FORWARD) tails += Math.max(0, costOf(t) - CP_PER_CARD);
			} else {
				return null;
			}
			core = tail.group("head").trim();
		}
		EffectWorth worth = coreWorth(core, source, plan);
		return worth == null ? null : worth.plus(tails);
	}

	/**
	 * Whether {@code text}, resolving for P2 off {@code source}, is known to be worth nothing as the board stands: damage that
	 * breaks no Forward, a dull of one that is dull. False for a wording {@link #effectWorth} does not read; for a menu, whose
	 * options it counts as nothing where it cannot read them; and for a Freeze of all P1's Forwards, which it counts on the
	 * dull ones alone, though an active one may attack yet.
	 */
	boolean worthNothing(String text, CardData source) {
		if (WORTH_MENU.matcher(text.trim()).matches() || WORTH_FREEZES_ALL.matcher(text.trim()).matches()) return false;
		if (AbilityTiming.onlyHitsItsChoice(text)) {
			Consumer<GameContext> effect = ActionResolver.parse(text, source);
			return effect != null && p1Combatants().stream().filter(t -> choiceReaches(text, source, t, false)).allMatch(t -> {
				DamageForecast.Hit hit = DamageForecast.on(t, effect, new GameContextImpl(mw, false, true), null);
				return hit != null && !breaks(hit, t, 1);
			});
		}
		EffectWorth worth = effectWorth(text, source, null, null);
		return worth != null && worth.most() <= 0;
	}

	/** What {@code text}, resolving for P2 off {@code source}, is worth as the board stands; a wording {@link #effectWorth} does not read, as much as a card. */
	double worthOf(String text, CardData source) {
		EffectWorth worth = effectWorth(text, source, null, null);
		return worth == null ? CP_PER_CARD : worth.most();
	}

	/** The most {@code picks} of {@code options} from the {@code at}-th on come to, no two of them taking the same card. */
	private static double bestPicks(List<EffectWorth> options, int at, int picks, Set<ForwardTarget> taken) {
		if (picks <= 0 || at >= options.size()) return 0;
		EffectWorth option = options.get(at);
		double most = Math.max(bestPicks(options, at + 1, picks, taken), option.flat() + bestPicks(options, at + 1, picks - 1, taken));
		for (Map.Entry<ForwardTarget, Integer> e : option.at().entrySet()) {
			if (taken.contains(e.getKey())) continue;
			Set<ForwardTarget> now = new HashSet<>(taken);
			now.add(e.getKey());
			most = Math.max(most, option.flat() + e.getValue() + bestPicks(options, at + 1, picks - 1, now));
		}
		return most;
	}

	/** {@link #effectWorth} without the sentences it reads on their own. */
	private EffectWorth coreWorth(String core, CardData source, P2Plan plan) {
		if (core.isEmpty() || WORTH_CHOICE_ALONE.matcher(core).matches()) return EffectWorth.NOTHING;
		ToIntFunction<ForwardTarget> taking = t -> costOf(t) + CP_PER_CARD;
		int sweep = sweepOf(core);
		if (sweep > 0)
			return flat(mw.damageResolver.sweepBreaks(p1Combatants(), sweep).stream().filter(ForwardTarget::isP1).mapToInt(taking).sum());
		Matcher m = WORTH_BREAKS_ALL.matcher(core);
		if (m.matches()) {
			int most = Integer.parseInt(m.group("n"));
			return flat(Stream.concat(p1Combatants().stream(), p2ForwardSlots().stream()).filter(t -> costOf(t) <= most && !unbreakable(t))
					.mapToInt(t -> t.isP1() ? taking.applyAsInt(t) : -taking.applyAsInt(t)).sum());
		}
		m = WORTH_P1_SELECTS.matcher(core);
		if (m.matches()) {
			boolean monsters = m.group("monsters") != null;
			Set<ForwardTarget> pool = new LinkedHashSet<>(p1Combatants());
			for (int i = 0; monsters && i < mw.p1MonsterCards.size(); i++)
				if (mw.p1MonsterCards.get(i) != null) pool.add(new ForwardTarget(true, i, ForwardTarget.CardZone.MONSTER));
			return flat(pool.stream().mapToInt(taking).sorted().limit(Integer.parseInt(m.group("n"))).sum());
		}
		m = WORTH_PLAYS_ITSELF.matcher(core);
		if (m.matches())
			return !m.group("name").equalsIgnoreCase(source.name()) ? null
					: flat(mw.autoAbilityTriggers.couldEnterField(source, false) ? source.cost() + CP_PER_CARD : 0);
		if (WORTH_SEARCHES_ONTO_FIELD.matcher(core).matches()) {
			SearchProbe.Found found = SearchProbe.finds(mw, core, source, false);
			return found == null ? null : flat(found.cards().stream().filter(c -> mw.autoAbilityTriggers.couldEnterField(c, false))
					.mapToInt(c -> c.cost() + CP_PER_CARD).max().orElse(0));
		}
		m = WORTH_BOOSTS.matcher(core);
		int staying = (int) mw.p2ForwardCards.stream().filter(c -> !beyondSaving.contains(c)).count();
		if (m.matches()) return flat(m.group("all") != null ? staying : Math.min(1, staying));
		if (WORTH_SHIELDS.matcher(core).matches()) return flat(Math.min(1, staying));
		m = WORTH_ACTIVATES.matcher(core);
		if (m.matches()) {
			boolean backupsOnly = m.group("kind").equalsIgnoreCase("Backup");
			int worth = backupsOnly ? 0 : CP_PER_CARD * Collections.frequency(mw.p2ForwardStates, CardState.DULL);
			boolean handLeft = plan != null && mw.gameState.getP2Hand().size() - (plan.cardIdx() < 0 ? 0 : 1) > plan.discardIndices().size();
			if (!m.group("kind").equalsIgnoreCase("Forward") && handLeft)
				for (int i = 0; i < mw.p2BackupCards.length; i++)
					if (mw.p2BackupCards[i] != null && (mw.p2BackupStates[i] == CardState.DULL || plan.dullBackups().contains(i))) worth++;
			return flat(worth);
		}
		m = WORTH_SEVERAL.matcher(core);
		if (m.matches()) {
			EffectWorth each = coreWorth("Choose 1 " + m.group("what") + m.group("rest") + ". "
					+ m.group("does").replaceFirst("(?i)\\bthem\\b", "it") + ".", source, plan);
			return each == null ? null : flat(each.at().values().stream().sorted(Comparator.reverseOrder())
					.limit(Integer.parseInt(m.group("n"))).mapToInt(Integer::intValue).sum());
		}
		m = WORTH_UNLESS_PAID.matcher(core);
		if (m.matches()) {
			int tax = Integer.parseInt(m.group("n"));
			EffectWorth unpaid = coreWorth(m.group("choice") + " " + m.group("does"), source, plan);
			if (unpaid == null || !p1CouldPay(tax, mw.gameState.getP1Hand().size())) return unpaid;
			Map<ForwardTarget, Integer> at = new LinkedHashMap<>(unpaid.at());
			at.replaceAll((t, worth) -> Math.min(worth, tax));   // the CP it costs P1 to save it
			return new EffectWorth(unpaid.flat(), at);
		}
		m = WORTH_BREAKS_AT_ATTACK.matcher(core);
		if (m.matches()) {
			if (mw.gameState.getCurrentPlayer() != GameState.Player.P2 || mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) return EffectWorth.NOTHING;
			List<Integer> chosen = p1Combatants().stream().filter(t -> !unbreakable(t) && !stepsOut(t) && !fizzles(t, source)).map(taking::applyAsInt)
					.sorted(Comparator.reverseOrder()).limit(Integer.parseInt(m.group("n"))).toList();
			int saved = 0;
			while (saved < chosen.size() && p1CouldPay(saved + 1, mw.gameState.getP1Hand().size())) saved++;
			return flat(saved + chosen.subList(saved, chosen.size()).stream().mapToInt(Integer::intValue).sum());
		}
		m = WORTH_FREEZES_ALL.matcher(core);
		if (m.matches()) return flat(heldDullByFreezing(!m.group("kind").equalsIgnoreCase("Forward")));
		m = WORTH_CASTS_FREE.matcher(core);
		if (m.matches()) {
			int most = Integer.parseInt(m.group("n"));
			CardData free = bestFreeSummon(c -> c.cost() <= most);
			return flat(free == null ? 0 : free.cost());
		}
		Integer back = new BreakZoneWants(mw).broughtBackBy(core, source);
		if (back != null) return flat(back);
		m = REVEALS_AND_PLAYS.matcher(core);
		if (m.matches()) return flat(expectedFromReveal(playableFromDeck(m, source), Integer.parseInt(m.group("n"))));
		m = WORTH_DULLS.matcher(core);
		if (m.matches()) {
			TargetSpec spec = ActionResolver.targetSpec(core, source);
			if (spec == null) return null;
			boolean freezes = m.group("freezes") != null;
			Map<ForwardTarget, Integer> at = p1Choices(spec, source, t -> {
				boolean active = mw.fieldSlotStateAt(t) == CardState.ACTIVE, frozen = mw.fieldSlotFrozenAt(t);
				if (!active) return freezes && !frozen ? 1 : 0;
				return (freezes || frozen) && t.zone() == ForwardTarget.CardZone.FORWARD ? 2 : 1;
			});
			if (spec.maxCount() == 1) return new EffectWorth(0, at);
			return flat(at.values().stream().sorted(Comparator.reverseOrder()).limit(spec.maxCount()).mapToInt(Integer::intValue).sum());
		}
		if (WORTH_HOLDS.matcher(core).matches())
			return new EffectWorth(0, p1Choices(ActionResolver.targetSpec(core, source), source,
					t -> mw.fieldSlotStateAt(t) == CardState.ACTIVE ? 1 : 0));
		if (WORTH_BREAKS_MONSTER.matcher(core).matches())
			return new EffectWorth(0, p1Choices(ActionResolver.targetSpec(core, source), source, taking));
		m = WORTH_MULTI_ELEMENT.matcher(core);
		if (m.matches()) {
			int dealt = Integer.parseInt(m.group("n")), multi = Integer.parseInt(m.group("multi"));
			return new EffectWorth(0, p1Choices(ActionResolver.targetSpec(m.group("choice") + " Deal it " + dealt + " damage.", source), source, t -> {
				CardData c = mw.autoAbilityTriggers.fieldCardData(t);
				ForwardTarget on = removalTakes(new Removal(Removal.Kind.DAMAGE, c.elements().length > 1 ? multi : dealt), t);
				return on == null ? 0 : taking.applyAsInt(on);
			}));
		}
		boolean removes = WORTH_REMOVES.matcher(core).find();
		String asBreak = removes ? WORTH_REMOVES.matcher(core).replaceFirst("break it.") : core;
		Removal r = Removal.of(asBreak);
		if (r == null) return null;
		Map<ForwardTarget, Integer> at = new LinkedHashMap<>();
		for (ForwardTarget t : p1Combatants()) {
			if (stepsOut(t)) continue;
			ForwardTarget on = removes ? t : removalTakes(r, t);
			// A card removed from the game never comes back out of the Break Zone.
			if (on != null && choiceReaches(asBreak, source, t, false)) at.put(t, taking.applyAsInt(on) + (removes ? 1 : 0));
		}
		return new EffectWorth(0, at);
	}

	/**
	 * What Freezing all of P1's Forwards, and with {@code characters} its Backups and Monsters too, is worth: only
	 * a dull one not frozen yet is held down by it, a Forward out of a battle and another card short of its CP.
	 */
	private int heldDullByFreezing(boolean characters) {
		List<ForwardTarget> slots = new ArrayList<>();
		for (int i = 0; i < mw.p1ForwardCards.size(); i++) slots.add(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD));
		if (characters) {
			for (int i = 0; i < mw.p1BackupCards.length; i++)
				if (mw.p1BackupCards[i] != null) slots.add(new ForwardTarget(true, i, ForwardTarget.CardZone.BACKUP));
			for (int i = 0; i < mw.p1MonsterCards.size(); i++) slots.add(new ForwardTarget(true, i, ForwardTarget.CardZone.MONSTER));
		}
		return slots.stream().filter(t -> mw.fieldSlotStateAt(t) == CardState.DULL && !mw.fieldSlotFrozenAt(t))
				.mapToInt(t -> t.zone() == ForwardTarget.CardZone.FORWARD ? 2 : 1).sum();
	}

	private static EffectWorth flat(double worth) { return new EffectWorth(worth, Map.of()); }

	/** What each of P1's cards {@code spec} lets P2 choose is worth choosing. */
	private Map<ForwardTarget, Integer> p1Choices(TargetSpec spec, CardData source, ToIntFunction<ForwardTarget> worth) {
		Map<ForwardTarget, Integer> at = new LinkedHashMap<>();
		if (spec != null)
			for (ForwardTarget t : mw.eligibleChoiceTargets(spec, source, false, false))
				if (t.isP1() && !fizzles(t, source)) at.put(t, worth.applyAsInt(t));
		return at;
	}

	private List<ForwardTarget> p2ForwardSlots() {
		return IntStream.range(0, mw.p2ForwardCards.size()).mapToObj(i -> new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD)).toList();
	}

	private boolean unbreakable(ForwardTarget t) {
		return mw.effectiveCardHasTrait(mw.autoAbilityTriggers.fieldCardData(t), t.isP1(), CardData.Trait.CANNOT_BE_BROKEN);
	}

	/**
	 * The cards left in P2's deck that {@code play} ({@link #REVEALS_AND_PLAYS}) could put onto its field beside
	 * {@code source}, dearest first: what is in its deck P2 knows, though not where.
	 */
	private List<CardData> playableFromDeck(Matcher play, CardData source) {
		List<String> elements = Arrays.stream(play.group("what").split("\\s+"))
				.filter(w -> !w.equalsIgnoreCase("Character") && !w.equalsIgnoreCase("or")).toList();
		int most = Integer.parseInt(play.group("cost"));
		return mw.gameState.getP2MainDeck().stream()
				.filter(c -> c.cost() <= most && elements.stream().anyMatch(c::containsElement))
				.filter(c -> mw.autoAbilityTriggers.couldEnterField(c, false) && !clashes(c))
				.filter(c -> source.isSummon() || c.multicard() || !c.name().equalsIgnoreCase(source.name()))
				.sorted(Comparator.comparingInt(CardData::cost).reversed()).toList();
	}

	/** What the dearest of {@code playable}, dearest first, among the top {@code n} cards of P2's deck is worth on average. */
	private double expectedFromReveal(List<CardData> playable, int n) {
		int deck = mw.gameState.getP2MainDeck().size();
		if (deck - 1 < CPUOptional.DRAW_PHASE_CARDS) return 0;
		double expected = 0, noneSoFar = 1;
		for (int k = 0; k < playable.size(); k++) {
			// Of the cards dearer than this one none is among them, given which one of these is.
			double none = 1;
			for (int j = 0; j < Math.min(n, deck); j++) none *= Math.max(0, deck - (k + 1) - j) / (double) (deck - j);
			expected += (noneSoFar - none) * (playable.get(k).cost() + CP_PER_CARD);
			noneSoFar = none;
		}
		return expected;
	}

	// ── Priming ──────────────────────────────────────────────────────────
	//
	// A Forward topped with a card out of the deck for CP, in P2's Main Phase with the Stack empty
	// ({@link Priming}). It takes no card out of P2's hand and no slot, so it is weighed on its own: what the
	// card on top adds to the Forward and what topping it triggers, against the CP and cards it costs. It
	// goes ahead of the casts, but for the two in castsFirst.

	/**
	 * A Priming P2 could make: its Forward in {@code slot} topped with {@code top}, paid for with {@code cp}, and how
	 * much more than that it is worth. {@code beside}: with CP the next cast does not want.
	 */
	private record PrimingPlan(int slot, CardData top, AbilityCp cp, boolean beside, double gain) {}

	/** Primes the Forward of P2's that gains most by it, where one is worth its cost, and returns whether it did. */
	boolean primeIfWorthIt() {
		List<Integer> primers = IntStream.range(0, mw.p2ForwardCards.size()).filter(i -> mw.priming.mayPrime(i, false)).boxed().toList();
		if (primers.isEmpty()) return false;
		P2Plan next = findPlayPlan();
		PrimingPlan best = null;
		for (int slot : primers) {
			CardData primer = mw.p2ForwardCards.get(slot);
			List<String> cost = mw.effectivePrimingCost(primer, false);
			AbilityCp cp = next == null ? null : planPrimingBeside(cost, next);
			boolean beside = cp != null;
			if (!beside) cp = planPrimingCp(cost);
			if (cp == null) continue;
			int price = CP_PER_CARD * cardsSpent(cp) + (beside || next == null ? 0 : Math.max(0, castWorth(next) - castWorth(castAfterPaying(cp))));
			for (CardData top : mw.priming.primableTops(primer, false)) {
				if (losesItsAttack(slot, top)) continue;
				double gain = primingWorth(primer, top, cp) - price;
				if (gain > 0 && (best == null || gain > best.gain())) best = new PrimingPlan(slot, top, cp, beside, gain);
			}
		}
		if (best == null || next != null && castsFirst(best, next)) return false;
		mw.priming.executeCpuPriming(mw.p2ForwardCards.get(best.slot()), best.slot(), best.cp().discards(), best.cp().dulls(),
				best.cp().breaks(), best.top());
		return true;
	}

	/** What the cast {@code plan} puts to use: the cost of its card, less the cards it is paid with; nothing for {@code null}. */
	private int castWorth(P2Plan plan) {
		return plan == null ? 0 : Math.max(0, mw.gameState.getP2Hand().get(plan.cardIdx()).cost() - CP_PER_CARD * plan.cardsSpent());
	}

	/** The cast P2 would make next with {@code cp} paid out first, or {@code null}: none, or one wanting a card {@code cp} discards. */
	private P2Plan castAfterPaying(AbilityCp cp) {
		Set<Integer> gone = new HashSet<>(cp.dulls());
		gone.addAll(cp.breaks().keySet());
		P2Plan after = withoutBackups(gone, this::findPlayPlan);
		return after == null || cp.discards().contains(after.cardIdx()) || !Collections.disjoint(cp.discards(), after.discardIndices()) ? null : after;
	}

	/** {@code plan}, made as if none of P2's Backups in {@code slots} could pay CP. */
	private <T> T withoutBackups(Set<Integer> slots, Supplier<T> plan) {
		List<CardData> was = handedOverBackups;
		handedOverBackups = Stream.concat(was.stream(), slots.stream().map(s -> mw.p2BackupCards[s])).toList();
		try { return plan.get(); } finally { handedOverBackups = was; }
	}

	/** Whether P2's Forward in {@code slot}, new this turn and free to attack only by its Haste, could not once topped with {@code top}. */
	private boolean losesItsAttack(int slot, CardData top) {
		return mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_1 && !top.hasTrait(CardData.Trait.HASTE)
				&& mw.p2ForwardPlayedOnTurn.get(slot) == mw.gameState.getTurnNumber() && p2ForwardCanAttack(slot);
	}

	/**
	 * Whether P2 makes {@code next}, the cast it has planned, ahead of {@code plan}: a Forward that is to block
	 * where P1 would force lethal, or, while the CP reaches both, any cast whose Backups the Priming then
	 * activates (24-042R Garuda (XVI)).
	 */
	private boolean castsFirst(PrimingPlan plan, P2Plan next) {
		if (plan.beside())
			return mw.autoAbilityTriggers.triggeredByPriming(mw.p2ForwardCards.get(plan.slot()), plan.top(), false).stream()
					.map(t -> WORTH_ACTIVATES.matcher(t.ability().effectText())).anyMatch(m -> m.matches() && !m.group("kind").equalsIgnoreCase("Forward"));
		return !next.warp() && mw.gameState.getP2Hand().get(next.cardIdx()).isForward() && p1ForcesLethalNextTurn(List.of());
	}

	/**
	 * What topping {@code primer} with {@code top} for {@code cp} is worth to P2, counted as {@link #effectWorth} counts: what
	 * the card on top adds in cost or in power, 1000 to a CP, and what it triggers — a card's worth for a wording
	 * that does not read, since what a Priming triggers is to its player's good. Nothing where the search and what
	 * it triggers could leave the deck short of the next draw phase.
	 */
	private double primingWorth(CardData primer, CardData top, AbilityCp cp) {
		double worth = Math.max(top.cost() - primer.cost(), (top.power() - primer.power()) / 1000.0);
		P2Plan paid = new P2Plan(-1, 0, cp.dulls(), Map.of(), cp.discards(), Map.of(), false);
		int offDeck = 1;
		for (AutoAbilityTriggers.SourcedAuto fired : mw.autoAbilityTriggers.triggeredByPriming(primer, top, false)) {
			String text = fired.ability().effectText();
			EffectWorth does = effectWorth(text, fired.source(), paid, null);
			worth += does == null ? CP_PER_CARD : does.most();
			for (Matcher m = OFF_THE_DECK.matcher(text); m.find(); ) offDeck += Integer.parseInt(m.group("n1") != null ? m.group("n1") : m.group("n2"));
		}
		return mw.gameState.getP2MainDeck().size() - offDeck < CPUOptional.DRAW_PHASE_CARDS ? 0 : worth;
	}

	private static final Pattern OFF_THE_DECK = Pattern.compile("(?i)\\b(?:draw\\s+(?<n1>\\d+)\\s+cards?|top\\s+(?<n2>\\d+)\\s+cards?\\s+of\\s+your\\s+deck)");

	/** P2's payment of the Priming cost {@code cost} out of Backups alone, none of them one {@code next} uses, or {@code null}. */
	private AbilityCp planPrimingBeside(List<String> cost, P2Plan next) {
		AbilityCp cp = withoutBackups(next.backupsUsed(), () -> planUnbrokenPrimingCp(cost));
		return cp == null || !cp.discards().isEmpty() ? null : cp;
	}

	/** P2's payment of the Priming cost {@code cost}, with a Backup broken for part of it only where nothing less raises it, or {@code null}. */
	private AbilityCp planPrimingCp(List<String> cost) {
		AbilityCp unbroken = planUnbrokenPrimingCp(cost);
		if (unbroken != null) return unbroken;
		AbilityCp best = null;
		for (BrokenForCp b : backupsBreakable(cost)) {
			AbilityCp rest = planUnbrokenPrimingCp(b.left());
			if (rest == null || best != null && rest.discards().size() >= best.discards().size()) continue;
			best = new AbilityCp(rest.dulls(), rest.discards(), Map.of(b.slot(), b.element()));
		}
		return best;
	}

	private AbilityCp planUnbrokenPrimingCp(List<String> cost) {
		List<Integer> dulls = new ArrayList<>(), discards = new ArrayList<>();
		return p2PlanTokenPayment(cost, -1, dulls, new LinkedHashMap<>(), discards) ? new AbilityCp(dulls, discards, Map.of()) : null;
	}

	// ── Blocking AI ──────────────────────────────────────────────────────

	/**
	 * Picks the P2 Forward that blocks a party attack, out of those that may
	 * ({@link #partyBlockCandidates}): the highest-power active Forward that survives the weakest attacker's damage — the weakest of the cards that would take the party's
	 * damage ({@link #takerOf}); ahead of them, one whose damage goes to a card of P1's instead, which
	 * the whole party's blow then hits. Where a Forward's damage breaks by more than its amount, the one that
	 * wins most instead ({@link #bestBlockOfParty}). Returns {@code null} when none qualifies — unless
	 * {@code forcedBlock} is set, in which case a block is mandatory and the weakest that may block
	 * is thrown in front of the party instead. Mirrors the single-attacker fallback in
	 * {@link #chooseBlocker}.
	 */
	private ForwardTarget choosePartyBlocker(List<Integer> attackerIndices, boolean forcedBlock) {
		int minAttackerPower = Integer.MAX_VALUE;
		for (int code : attackerIndices) {
			if (mw.partyMemberBaseCard(true, code) == null) continue;
			ForwardTarget taker = takerOf(mw.partyMember(true, code));
			if (!taker.isP1()) continue;   // its damage comes back on P2
			minAttackerPower = Math.min(minAttackerPower, mw.fieldForwardPower(true, taker.zone(), taker.idx())
					- mw.fieldCombatDamage(true, taker.zone(), taker.idx()));
		}
		// A compelled Forward that can block takes the block, as in chooseBlocker; a compulsion
		// naming any member binds against the whole party.
		List<ForwardTarget> able = partyBlockCandidates(attackerIndices), compelled = new ArrayList<>();
		ForwardTarget untouched = null;
		for (ForwardTarget t : able) {
			CardData fwd = mw.autoAbilityTriggers.fieldCardData(t);
			if (untouched == null && takerOf(t).isP1()) untouched = t;
			for (int code : attackerIndices)
				if (mw.forwardCompelledToBlock(fwd, mw.partyMemberBaseCard(true, code))) { compelled.add(t); break; }
		}
		ToIntFunction<ForwardTarget> power = t -> mw.fieldForwardPower(false, t.zone(), t.idx());
		if (!compelled.isEmpty()) return bestCompelledBlocker(compelled, minAttackerPower, power);
		if (untouched != null) return untouched;
		List<ForwardTarget> party = attackerIndices.stream().map(code -> mw.partyMember(true, code)).toList();
		if (Stream.concat(able.stream(), party.stream()).anyMatch(t -> setsOff(fighterAt(t)))) {
			ForwardTarget best = bestBlockOfParty(able, party);
			if (best != null || !forcedBlock) return best;
		}
		ForwardTarget strongest = null;
		int strongestPower = 0;
		for (ForwardTarget t : able) {
			int pw = power.applyAsInt(t);
			if (pw >= minAttackerPower && pw > strongestPower) { strongest = t; strongestPower = pw; }
		}
		if (strongest != null) return strongest;

		// "Opponent must block [X] if possible" on any party member: no Forward survives the
		// block, but declining is not on offer, so the cheapest loss is the weakest one.
		return forcedBlock ? able.stream().min(Comparator.comparingInt(power)).orElse(null) : null;
	}

	/**
	 * Of P2's {@code able} blockers, the one that wins most from P1's {@code party} where a Forward's damage
	 * breaks by more than its amount ({@link Touch}): the printed cost of the members it breaks, less its own where
	 * it falls ({@link CombatMath#partyLoss}). {@code null} when each would cost P2 more than it takes.
	 */
	private ForwardTarget bestBlockOfParty(List<ForwardTarget> able, List<ForwardTarget> party) {
		List<Fighter> members = party.stream().map(this::fighterAt).toList();
		List<ForwardTarget> takers = party.stream().map(this::takerOf).filter(ForwardTarget::isP1).distinct().toList();
		List<CombatMath.Breakable> breakable = new ArrayList<>();
		for (ForwardTarget t : takers) breakable.add(new CombatMath.Breakable(aloneAt(t), costOf(t), party.indexOf(t)));
		ForwardTarget best = null;
		int most = -1;
		for (ForwardTarget b : able) {
			int cost = costOf(takerOf(b));
			CombatMath.PartyLoss loss = CombatMath.partyLoss(members, breakable,
					withBlockTriggers(fighterAt(b), mw.autoAbilityTriggers.fieldCardData(b)), cost - 1);
			if (loss == null) continue;
			int wins = loss.broken().stream().mapToInt(i -> breakable.get(i).cost()).sum() - (loss.blockerSurvives() ? 0 : cost);
			if (wins > most) { best = b; most = wins; }
		}
		return best;
	}

	/**
	 * The P2 Characters that may block the party of these P1 attackers: the {@link #blockCandidates} of every
	 * member, as any member's own bar covers them all, less those that cannot block a party.
	 */
	private List<ForwardTarget> partyBlockCandidates(List<Integer> attackerIndices) {
		List<ForwardTarget> able = null;
		for (int code : attackerIndices) {
			List<ForwardTarget> ofMember = blockCandidates(mw.partyMember(true, code));
			if (able == null) able = new ArrayList<>(ofMember);
			else able.retainAll(ofMember);
		}
		if (able == null) return List.of();
		able.removeIf(t -> mw.stillPrints(mw.autoAbilityTriggers.fieldCardData(t), CardData::cannotBlockParty));
		return able;
	}

	/**
	 * Whether P2's Forward {@code i} may be declared as a blocker, whoever attacks: active, or dull
	 * under {@code dullToo}, with neither its own text nor any effect keeping it from blocking.
	 */
	private boolean mayBlock(int i, boolean dullToo) {
		CardData f = mw.p2ForwardCards.get(i);
		return (dullToo || mw.p2ForwardStates.get(i) == CardState.ACTIVE) && !mw.p2CannotBlock.contains(f)
				&& !mw.blockBarredByFieldCostLock(f) && p2ForwardCouldBlockOnceActive(f);
	}

	/**
	 * Which of {@code compelled}, P2's Forwards all bound to block, takes the block: the
	 * strongest that survives {@code attackPower}, as an unforced block would pick, and failing
	 * that the weakest, the cheapest loss.
	 */
	private static ForwardTarget bestCompelledBlocker(List<ForwardTarget> compelled, int attackPower,
			ToIntFunction<ForwardTarget> power) {
		ForwardTarget best = null;
		int bestPow = -1;
		for (ForwardTarget t : compelled) {
			int p = power.applyAsInt(t);
			if (p >= attackPower && p > bestPow) { best = t; bestPow = p; }
		}
		return best != null ? best : compelled.stream().min(Comparator.comparingInt(power)).orElse(null);
	}

	/**
	 * The P2 Characters that may block {@code attacker} as the board stands — its Forwards, and its
	 * Monsters and Backups acting as Forwards — with every restriction the attacker carries applied;
	 * none when it cannot be blocked at all. What {@link #chooseBlocker} picks from, and what a combat
	 * trick on P1's turn may turn into a blocker (decision 5).
	 */
	List<ForwardTarget> blockCandidates(ForwardTarget attacker) {
		return blockCandidates(attacker, false);
	}

	/**
	 * {@link #blockCandidates(ForwardTarget)}, with {@code dullToo} counting P2's dull Forwards as well,
	 * as they would block once readied ({@link #readyABlocker}).
	 */
	private List<ForwardTarget> blockCandidates(ForwardTarget attacker, boolean dullToo) {
		CardData p1AttackerCard = attacker != null && attacker.isP1() ? mw.autoAbilityTriggers.fieldCardData(attacker) : null;
		if (unblockable(attacker)) return List.of();
		List<ForwardTarget> cands = new ArrayList<>();
		for (int i = 0; i < mw.p2ForwardStates.size(); i++) {
			ForwardTarget slot = new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD);
			if (mayBlock(i, dullToo) && !barredFromBlocking(attacker, slot)) cands.add(slot);
		}
		for (int i = 0; i < mw.p2MonsterCards.size(); i++) {
			if (!mw.p2MonsterCanBlockAsForward(i)) continue;
			// Jack Garland 29-123R bars Monster blockers outright, so it gates the zone rather than
			// any one candidate — checked here for the same reason the human side checks it in
			// isMonsterBlockSelectable: this loop is how a Monster becomes a blocker for P2.
			if (p1AttackerCard != null && mw.barsMonsterForwardBlockers(p1AttackerCard)) continue;
			ForwardTarget slot = new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER);
			if (!barredFromBlocking(attacker, slot)) cands.add(slot);
		}
		for (int i = 0; i < mw.p2BackupCards.length; i++) {
			if (!mw.p2BackupCanBlockAsForward(i)) continue;
			ForwardTarget slot = new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP);
			if (!barredFromBlocking(attacker, slot)) cands.add(slot);
		}
		return cands;
	}

	/** Whether nothing of P2's can block P1's {@code attacker}; never for {@code null} or a card of P2's. */
	private boolean unblockable(ForwardTarget attacker) {
		if (attacker == null || !attacker.isP1()) return false;
		CardData card = mw.autoAbilityTriggers.fieldCardData(attacker);
		return card != null && (mw.p1CannotBeBlocked.contains(card) || mw.hasSelfCannotBeBlockedFieldAbility(card, true)
				|| mw.attackerConditionallyUnblockable(card, true));
	}

	/** {@link #barredFromBlocking(ForwardTarget, int, int)} for the Character of P2's at {@code blocker}, its own text included (Lann 1-027H). */
	private boolean barredFromBlocking(ForwardTarget attacker, ForwardTarget blocker) {
		CardData card = mw.autoAbilityTriggers.fieldCardData(blocker);
		int power = mw.fieldForwardPower(false, blocker.zone(), blocker.idx());
		return barredFromBlocking(attacker, card.cost(), power)
				|| attacker != null && attacker.isP1() && mw.stillPrints(card, CardData::cannotBlockHigherPower)
						&& mw.fieldForwardPower(true, attacker.zone(), attacker.idx()) > power;
	}

	/** Whether P1's {@code attacker}, or an effect of this turn, bars a P2 blocker of that cost and power from blocking it. */
	private boolean barredFromBlocking(ForwardTarget attacker, int cost, int power) {
		CardData card = attacker != null && attacker.isP1() ? mw.autoAbilityTriggers.fieldCardData(attacker) : null;
		if (mw.p1AttackerCostFiltersExclude(card, cost) || mw.attackerPowerFilterExcludes(card, true, power)) return true;
		return card != null && power > mw.fieldForwardPower(true, attacker.zone(), attacker.idx())
				&& (mw.p2Turn.forwardCannotBlockInferiorPower || mw.carriesHigherPowerBlockShield(card, true));
	}

	ForwardTarget chooseBlocker(int effectiveAttackerPower, ForwardTarget attacker) {
		return chooseBlocker(effectiveAttackerPower, attacker, false);
	}

	ForwardTarget chooseBlocker(int effectiveAttackerPower, ForwardTarget attacker, boolean forcedBlock) {
		// Attacker-side restrictions are read off the attacking card, so they bind an attacker
		// acting as a Forward from the Monster or Backup row just as they do one on the Forward row.
		CardData p1AttackerCard       = null;
		boolean  p1AttackerHigherPower = false;
		int      p1AttackerPower       = 0;
		if (attacker != null && attacker.isP1()) {
			p1AttackerCard = mw.autoAbilityTriggers.fieldCardData(attacker);
		}
		int      p1AttackerFieldPower = 0;
		if (p1AttackerCard != null) {
			if (mw.p1CannotBeBlocked.contains(p1AttackerCard)) return null;
			// The standing, damage-gated spelling of the same restriction (Ritz 11-063L), which is
			// re-read per block rather than recorded in the set above.
			if (mw.hasSelfCannotBeBlockedFieldAbility(p1AttackerCard, true)) return null;
			// The conditional spelling (Zidane 8-115L's hand-size gate, the "If you control X"
			// printings). P2's own attackers get this through attackerConditionallyUnblockable;
			// this is the same check on the side where the AI is the one declining to block.
			if (mw.attackerConditionallyUnblockable(p1AttackerCard, true)) return null;
			p1AttackerFieldPower  = mw.fieldForwardPower(true, attacker.zone(), attacker.idx());
			// Printed or granted alike — Lann 1-027H prints it, Deathgaze 5-063H hands it to
			// himself for the turn, and the AI has to decline the block either way.
			p1AttackerHigherPower = mw.carriesHigherPowerBlockShield(p1AttackerCard, true);
			if (p1AttackerHigherPower) p1AttackerPower = p1AttackerFieldPower;
		}

		List<ForwardTarget> cands = blockCandidates(attacker);

		// A P2 Forward compelled to block (MainWindow.forwardCompelledToBlock: Dio 26-075C's
		// attacker-specific grant, Ricard 6-103H's printing, a turn's "must block" such as Mika
		// 29-122R's) leaves the AI no choice but which compelled Forward blocks (rule 10.1.3.1.3),
		// so it is settled before anything else — and whether the block is survivable does not
		// lift it. Only a legal blocker is bound, which is what "if possible" means and why the
		// compelled Forwards are looked for among cands rather than over the whole field.
		CardData attackerCard = attacker != null ? mw.autoAbilityTriggers.fieldCardData(attacker) : null;
		List<ForwardTarget> compelled = cands.stream()
				.filter(t -> mw.forwardCompelledToBlock(mw.autoAbilityTriggers.fieldCardData(t), attackerCard)).toList();
		if (!compelled.isEmpty()) {
			ForwardTarget best = attacker == null || !setsOff(fighterAt(attacker)) ? null
					: bestBlock(compelled, attacker, effectiveAttackerPower);
			return best != null ? best : bestCompelledBlocker(compelled, effectiveAttackerPower, this::blockStake);
		}

		ForwardTarget best = bestBlock(cands, attacker, effectiveAttackerPower);

		// No active candidate survives — see if a "discard 1 card: if Elem1..., if Elem2..."
		// combat-trick ability (e.g. Firion) can create a winning block: either boosting an
		// existing candidate over the line (Fire: +power/First Strike), or activating a dull
		// Forward that would otherwise not be a legal blocker at all (Water: +power/activate).
		if (best == null) {
			ForwardTarget trick = findDiscardCombatTrickBlocker(
					effectiveAttackerPower, p1AttackerCard, p1AttackerHigherPower, p1AttackerPower);
			if (trick != null) return trick;
		}

		// Forced block (e.g. "Opponent must block X if possible"): no survivor found — pick weakest candidate.
		if (best == null && forcedBlock && !cands.isEmpty()) {
			int minPow = Integer.MAX_VALUE;
			for (ForwardTarget t : cands) {
				int p = blockStake(t);
				if (p < minPow) { best = t; minPow = p; }
			}
		}
		return best;
	}

	/** Of {@code cands}, the strongest that survives {@code attacker}, one that costs nothing first ({@link #blockWorth}), or {@code null}. */
	private ForwardTarget bestBlock(List<ForwardTarget> cands, ForwardTarget attacker, int attackPower) {
		ForwardTarget best = null;
		int bestPow = -1, bestWorth = 0;
		for (ForwardTarget t : cands) {
			int p = mw.fieldForwardPower(false, t.zone(), t.idx());
			int worth = blockWorth(t, attacker, attackPower);
			if (worth > bestWorth || worth > 0 && worth == bestWorth && p > bestPow) { best = t; bestPow = p; bestWorth = worth; }
		}
		return best;
	}

	/**
	 * How good a block of {@code attacker}, of {@code attackPower}, by P2's {@code t} is: 2 when it
	 * survives, 0 when it does not, going by power alone. When another card takes either one's damage
	 * ({@link #takerOf}), or more than its amount breaks a Forward ({@link Touch}), the battle is fought out instead, for what each side would lose: 3 when P1
	 * takes the attack for it, 2 when P2 loses nothing, 1 for a trade that costs P2 no more than P1,
	 * 0 otherwise.
	 */
	private int blockWorth(ForwardTarget t, ForwardTarget attacker, int attackPower) {
		Fighter mine = attacker == null ? fighterAt(t) : fighterAt(t, attacker);
		Fighter theirs = attacker == null ? null : fighterAt(attacker, t);
		boolean covered = mine.cover() != null || theirs != null && theirs.cover() != null;
		if (!covered && (theirs == null || !foughtOut(mine, theirs))) return mine.power() >= attackPower ? 2 : 0;
		theirs = theirs == null ? new Fighter(attackPower, 0, false, false)
				: theirs.raised(attackPower - theirs.power(), false, false);
		boolean[] fought = battle(mine, theirs);
		if (fought[0]) return mine.across() ? 3 : 2;
		return !fought[1] && attacker != null &&
				atStake(t, mine, attacker, theirs).cost() <= atStake(attacker, theirs, t, mine).cost() ? 1 : 0;
	}

	/** Whether a battle between the two turns on more than power, going by what their damage sets off. */
	private static boolean foughtOut(Fighter a, Fighter b) { return setsOff(a) || setsOff(b); }

	private static boolean setsOff(Fighter f) {
		return f.touch().breaksWhatItHits() || f.touch().breaksWhatHitsIt() || f.touch().breaksOnceHit();
	}

	/**
	 * The power of the card a losing block by P2's {@code t} costs it: its own, or what is left of its
	 * cover's — past any attacker's where P1 takes its damage.
	 */
	private int blockStake(ForwardTarget t) {
		Fighter f = fighterAt(t), cover = f.cover();
		if (f.across()) return Integer.MAX_VALUE;
		return cover == null ? mw.fieldForwardPower(false, t.zone(), t.idx()) : cover.power() - cover.damage();
	}

	/** +N in "+N power" style effect text; 0 if no such fragment is present. */
	private static final Pattern BRANCH_POWER_BOOST = Pattern.compile("\\+(\\d+)\\s*power", Pattern.CASE_INSENSITIVE);

	private static int branchPowerBoost(String effectText) {
		Matcher m = BRANCH_POWER_BOOST.matcher(effectText);
		return m.find() ? Integer.parseInt(m.group(1)) : 0;
	}

	private static boolean branchGrantsFirstStrike(String effectText) {
		return effectText.toLowerCase().contains("first strike");
	}

	/**
	 * True when {@code effectText} activates {@code source} by name ("Activate Ghido."). Read both
	 * by the combat-trick reader, where activating turns a dull Forward into a legal blocker, and by
	 * {@link #tryP2UseAbility}, where it is the shape that must not be used on an already-active
	 * source.
	 */
	static boolean effectActivatesSelf(String effectText, CardData source) {
		return effectText.toLowerCase().contains("activate " + source.name().toLowerCase());
	}

	/** Index of the first hand card of {@code element}, or -1 if none. */
	private static int findHandCardIndex(List<CardData> hand, String element) {
		for (int i = 0; i < hand.size(); i++)
			if (hand.get(i).containsElement(element)) return i;
		return -1;
	}

	/**
	 * Looks for a P2 Forward — active or dull — whose "Discard 1 card: If the discarded card
	 * is of Elem1 Element, eff1. If ... Elem2 ..., eff2." ability, if paid with a matching card
	 * from hand, would let it survive and break {@code attackerPower} (or, for a dull Forward,
	 * become a legal blocker at all via an "activate" branch). If a viable trick is found, pays
	 * the discard and applies that branch's effect immediately, returning the now-eligible
	 * blocker. This is a same-instant tactical decision with no meaningful window for P1 to
	 * respond, so the effect is applied directly rather than round-tripped through the stack.
	 * Returns {@code null} if no such trick exists or no matching-element card is in hand.
	 */
	private ForwardTarget findDiscardCombatTrickBlocker(int effectiveAttackerPower, CardData p1AttackerCard,
			boolean p1AttackerHigherPower, int p1AttackerPower) {
		List<CardData> hand = mw.gameState.getP2Hand();
		if (hand.isEmpty()) return null;
		ForwardTarget attacker = p1AttackerCard == null ? null : mw.findFieldSlot(p1AttackerCard, true);
		boolean attackerCovered = attacker != null && !takerOf(attacker).equals(attacker);
		if (attackerCovered && !takerOf(attacker).isP1()) return null;   // what the blocker deals comes back on P2

		for (int i = 0; i < mw.p2ForwardStates.size(); i++) {
			CardData card = mw.p2ForwardCards.get(i);
			if (card == null) continue;
			if (mw.lostAbilitiesCards.contains(card)) continue;
			if (!mayBlock(i, true)) continue;
			CardState state = mw.p2ForwardStates.get(i);
			boolean isDull = state != CardState.ACTIVE;
			if (mw.p1AttackerCostFiltersExclude(p1AttackerCard, card.cost())) continue;
			// Its power does nothing for whoever takes its damage.
			ForwardTarget slot = new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD);
			if (!takerOf(slot).equals(slot)) continue;

			for (ActionAbility ability : card.actionAbilities()) {
				if (ability.discardCosts().size() != 1) continue;
				DiscardCost dc = ability.discardCosts().get(0);
				// Must be a plain "discard 1 card" cost — no filter, since either element could pay it.
				if (dc.count() != 1 || dc.cardName() != null || dc.element() != null
						|| dc.cardType() != null || dc.category() != null
						|| dc.job() != null) continue;
				List<ActionResolver.DiscardElementBranch> branches =
						ActionResolver.discardConditionalElementBranches(ability.effectText());
				if (branches == null) continue;
				if (!mw.canActivateAbility(ability, false, state, mw.p2ForwardPlayedOnTurn.get(i), card, false)) continue;

				for (ActionResolver.DiscardElementBranch branch : branches) {
					boolean activates = effectActivatesSelf(branch.effectText(), card);
					if (isDull && !activates) continue; // dull needs the activating branch specifically

					int basePower = mw.effectiveP2ForwardPower(i);
					int postPower = basePower + branchPowerBoost(branch.effectText());
					if (p1AttackerHigherPower && postPower > p1AttackerPower) continue;
					if (mw.p2Turn.forwardCannotBlockInferiorPower && p1AttackerCard != null
							&& postPower > p1AttackerPower) continue;
					// Equal power breaks BOTH characters — not "survives" per the user's ask — unless
					// First Strike breaks the attacker before it can deal damage back, in which
					// case reaching (not exceeding) the threshold is enough. It breaks no attacker
					// whose damage another card takes.
					boolean firstStrike = branchGrantsFirstStrike(branch.effectText()) && !attackerCovered;
					boolean survivesAndBreaks = firstStrike
							? postPower >= effectiveAttackerPower
							: postPower > effectiveAttackerPower;
					if (!survivesAndBreaks) continue;

					int handIdx = findHandCardIndex(hand, branch.element());
					if (handIdx < 0) continue; // no matching card to discard — no benefit possible

					CardData discarded = mw.playerBreakFromHand(false, handIdx);
					mw.lastDiscardedCostCard = discarded;
					mw.logEntry("[P2] " + card.name() + " — Discard cost: \""
							+ (discarded != null ? discarded.name() : "?") + "\" discarded");
					mw.refreshP2HandCountLabel();
					GameContext ctx = mw.buildGameContext(false);
					// The branch above only decided whether the trick is worth paying for; resolve the
					// whole ability so a multi-element discard gets every branch it satisfies, not just
					// the one that motivated the discard.
					Consumer<GameContext> effect = ActionResolver.parse(ability.effectText(), card);
					if (effect != null) {
						mw.logEntry("[P2] " + card.name() + " — " + branch.element() + " branch: " + branch.effectText());
						effect.accept(ctx);
					}
					if (ability.oncePerTurn())
						mw.usedOncePerTurnAbilities.computeIfAbsent(card, k -> new java.util.HashSet<>()).add(ability.effectText());
					return new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD);
				}
			}
		}
		return null;
	}

	// ── Action Ability AI ─────────────────────────────────────────────────

	/**
	 * Tries to activate any available P2 action ability this main phase.
	 *
	 * @param onDone run when no more usable abilities are found
	 * @param resume run <em>instead</em> after one is activated: activating changes what else is
	 *               affordable, so the phase restarts from the top rather than continuing down the
	 *               board.
	 *
	 * <p>{@code resume} is supplied by the caller rather than derived from {@code onDone}, and the
	 * distinction is the whole point of the second parameter. These helpers used to restart with
	 * {@code doMainPhase(onDone)} — re-entering the main phase carrying the continuation of the
	 * pass that was still running, so each activation wrapped another layer around the callback
	 * that ends the phase. Unwinding those layers cost the player one full priority round each:
	 * P2 auto-passed, P1 clicked Next, and instead of the phase advancing another identical
	 * handoff appeared. Three activations meant three rounds of clicking Next before Main 1 would
	 * end.
	 */
	private void tryP2ActionAbilities(Runnable onDone, Runnable resume) {
		if (mw.gameState.isP1GameOver()) return;
		GameState.GamePhase phase = mw.gameState.getCurrentPhase();
		boolean isAttackPrep = phase == GameState.GamePhase.ATTACK && mw.attackSubStep == 0;
		if (phase != GameState.GamePhase.MAIN_1 && phase != GameState.GamePhase.MAIN_2 && !isAttackPrep) {
			onDone.run();
			return;
		}
		if (phase != GameState.GamePhase.MAIN_2 && readyAnAttacker()) {
			step(resume);
			return;
		}
		if (!isAttackPrep && breakWhatCancels()) {
			step(resume);
			return;
		}
		if (useOwnAbility((ability, card) -> !needsAnAttack(ability), resume)) return;
		tryP2BzActionAbilities(() -> {
			if (tryP2HandAbility(HandUse::changesTheBoard)) step(resume);
			else tryP2SharedOpponentAbilities(onDone, resume);
		}, resume);
	}

	/** Whether {@code ability} can be used only while an attack of its own side's is under way. */
	private static boolean needsAnAttack(ActionAbility ability) {
		return ability.whileCardAttacking() != null || ability.whilePartyAttacking();
	}

	/** Uses the first ability on P2's field worth it now, of those {@code which} accepts, given its card, and returns whether it did. */
	private boolean useOwnAbility(BiPredicate<ActionAbility, CardData> which, Runnable resume) {
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
			CardData card = mw.p2ForwardCards.get(i);
			if (card == null) continue;
			if (tryP2UseAbility(card, mw.p2ForwardFrozen.get(i), mw.p2ForwardStates.get(i),
					mw.p2ForwardPlayedOnTurn.get(i),
					mw.abilityCostDull(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD)),
					resume, which)) return true;
		}
		for (int i = 0; i < mw.p2BackupCards.length; i++) {
			CardData card = mw.p2BackupCards[i];
			if (card == null) continue;
			// Set aside to pay for a held card — the Back Attack Character on P1's turn, the trick in
			// P2's battles: not dulled for an ability of its own either.
			if (reservedBackup(i)) continue;
			if (tryP2UseAbility(card, mw.p2BackupFrozen[i], mw.p2BackupStates[i], mw.p2BackupPlayedOnTurn[i],
					mw.abilityCostDull(new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP)),
					resume, which)) return true;
		}
		for (int i = 0; i < mw.p2MonsterCards.size(); i++) {
			CardData card = mw.p2MonsterCards.get(i);
			if (card == null) continue;
			if (tryP2UseAbility(card, mw.p2MonsterFrozen.get(i), mw.p2MonsterStates.get(i),
					mw.p2MonsterPlayedOnTurn.get(i),
					mw.abilityCostDull(new ForwardTarget(false, i, ForwardTarget.CardZone.MONSTER)),
					resume, which)) return true;
		}
		return false;
	}

	/**
	 * Activates one reactive "ability/summon damage becomes 0" shield ability on a P2 Forward not
	 * already shielded, and returns whether it did — a play of {@link #playInWindow}'s.
	 */
	private boolean activateReactiveShield() {
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
			CardData card = mw.p2ForwardCards.get(i);
			if (card == null) continue;
			if (mw.nullifyAbilityDmgSet.contains(card) // already shielded this turn
					|| mw.p2Turn.nullifyAbilityDmgFilters.stream().anyMatch(f -> f.test(card))) continue;
			if (mw.lostAbilitiesCards.contains(card)) continue;
			boolean isFrozen  = mw.p2ForwardFrozen.get(i);
			CardState state   = mw.p2ForwardStates.get(i);
			int playedTurn    = mw.p2ForwardPlayedOnTurn.get(i);
			final int fi      = i;
			for (ActionAbility ability : mw.autoAbilityTriggers.actingAbilities(card, false)) {
				if (!ActionResolver.isReactiveDamageShield(ability.effectText(), card)) continue;
				if (!mw.canActivateAbility(ability, isFrozen, state, playedTurn, card, false)) continue;
				if (ActionResolver.parse(ability.effectText(), card) == null) continue;
				List<Integer>        backupDullIndices = new ArrayList<>();
				Map<Integer, String> backupElems       = new LinkedHashMap<>();
				List<Integer>        discardIndices    = new ArrayList<>();
				Map<Integer, String> discardElems      = new LinkedHashMap<>();
				if (!p2PlanAbilityPayment(ability, card, backupDullIndices, backupElems, discardIndices, discardElems)) continue;
				mw.logEntry("[P2] Activates reactive shield: " + card.name() + " — " + ability.effectText());
				if (!mw.autoAbilityTriggers.executeP2AbilityActivation(ability, card,
						mw.abilityCostDull(new ForwardTarget(false, fi, ForwardTarget.CardZone.FORWARD)),
						backupDullIndices, discardIndices, 0)) {
					logAbandonedActivation(card);
					continue;
				}
				return true;
			}
		}
		return false;
	}

	/**
	 * Tries to activate any available P2 break-zone action abilities.
	 * Called at the end of {@link #tryP2ActionAbilities} before {@code onDone}, and takes the same
	 * pair: {@code onDone} when nothing fires, {@code resume} when something does.
	 */
	void tryP2BzActionAbilities(Runnable onDone, Runnable resume) {
		List<CardData> bz = mw.gameState.getP2BreakZone();
		for (CardData card : bz) {
			for (ActionAbility ability : card.actionAbilities()) {
				if (ability.breakZoneOnly() == null) continue;
				if (!mw.autoAbilityTriggers.canActivateBzAbility(ability, card, false)) continue;
				if (ActionResolver.parse(ability.effectText(), card) == null) continue;
				if (abilityHarmsChosenTarget(ability) && !p1HasAnyForward()) continue;
				if (harmWouldOnlyHitP2(ability, card)) continue;
				if (choosesInVain(ability, card)) continue;
				// Mirror of the above for the other side: an ability that can only choose a Forward P2
				// controls does nothing while P2 has none, so paying its cost is pure waste.
				if (ActionResolver.targetsOnlyOwnForwards(ability.effectText()) && !p2HasAnyForward()) continue;
				// And the other direction: a pure buff with nothing of P2's own to land on would
				// only make one of P1's Characters bigger.
				if (buffWouldOnlyHelpP1(ability, card)) continue;
				// A shield against the opponent's own Summons/abilities (Krile (XIV) 6-071H) gains
				// nothing when it resolves — it only pays off while their effect is already on the
				// stack.
				if (ActionResolver.isOwnForwardProtectionEffect(ability.effectText())) continue;
				// "Opponent cannot search" only matters if P1 actually has a search option available
				// this turn — otherwise it's a wasted Break Zone activation. The field-scan twin in
				// tryP2UseAbility is the one Mog (VI) 17-124H reaches.
				if (ActionResolver.isOpponentCannotSearchAbility(ability.effectText()) && !p1HasSearchOption()) continue;
				if (p2ShouldHoldCostlySacrifice(ability, card)) continue;
				if (losesTheGame(ability.effectText())) continue;
				if (playsItself(ability.effectText(), card)
						&& (losesByEntering(card) || !mw.autoAbilityTriggers.couldEnterField(card, false))) continue;
				if (boostsForNoFight(ability.effectText(), CombatTrick.of(ability.effectText()))) continue;
				// Used once and gone: a removal is kept for a card that cost P1 more than the CP it takes (20-069H Chaos).
				if (TAKES_THE_CHOSEN_OFF.matcher(ability.effectText().trim()).find() && ability.removeFromGameCosts().stream().anyMatch(c -> card.name().equalsIgnoreCase(c.cardName()))
						&& costBoughtBy(ability, card) < ability.cpCost().size() && !opensTheWay(ability, card)) continue;

				AbilityCp cp = planAbilityCp(ability, card);
				EffectWorth worth = cp == null ? null : worthItsBackup(ability, card, cp);
				if (worth == null) continue;

				mw.logEntry("[P2] Activates BZ ability: " + card.name() + " — " + ability.effectText());
				CardData aim = worth.aim() == null ? null : mw.autoAbilityTriggers.fieldCardData(worth.aim());
				if (aim != null) mw.aiAimedTarget = aim;
				boolean activated;
				try {
					activated = activate(ability, card, () -> {}, cp);
				} finally {
					if (aim != null) mw.aiAimedTarget = null;
				}
				if (!activated) {
					logAbandonedActivation(card);
					continue;
				}
				step(resume);
				return;
			}
		}
		onDone.run();
	}

	/**
	 * Logs a P2 activation the payment abandoned.  The "[P2] Activates …" line has already claimed
	 * something happened, so this says otherwise rather than leaving the log reading as though the
	 * ability resolved.
	 *
	 * <p>Every caller pairs it with {@code continue} rather than {@code step(resume)}, and that is
	 * the part that matters: an abandonment which commits nothing leaves the board exactly as the
	 * Main Phase scan found it, so restarting the scan picks the same ability again, forever. Moving
	 * on to the next ability instead makes the loop impossible regardless of why the payment bailed.
	 */
	private void logAbandonedActivation(CardData card) {
		mw.logEntry("[P2] " + card.name() + " — cost could not be paid; activation abandoned");
	}

	/**
	 * Minimum P2 hand size to keep after paying a "usableByEitherPlayer" ability's discard
	 * cost.  Activating one of P1's shared-use abilities only ever helps P2 indirectly (e.g.
	 * stripping a protective counter from P1's card), so it's not worth spending down P2's own
	 * hand advantage to do it.
	 */
	private static final int MIN_HAND_AFTER_SHARED_ABILITY = 2;

	/**
	 * "Each player can use this ability." — tries to activate a {@code usableByEitherPlayer}
	 * ability on one of P1's field cards, paying costs from P2's own resources.  Called as a
	 * low-priority fallback after P2 has exhausted its own abilities this main phase.  Same
	 * {@code onDone}/{@code resume} pair as {@link #tryP2ActionAbilities}.
	 */
	private void tryP2SharedOpponentAbilities(Runnable onDone, Runnable resume) {
		for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
			CardData card = mw.p1ForwardCards.get(i);
			if (card == null) continue;
			if (tryP2UseOpponentSharedAbility(card, mw.p1ForwardFrozen.get(i), mw.p1ForwardStates.get(i),
					mw.p1ForwardPlayedOnTurn.get(i),
					mw.abilityCostDull(new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD)),
					resume)) return;
		}
		for (int i = 0; i < mw.p1BackupCards.length; i++) {
			CardData card = mw.p1BackupCards[i];
			if (card == null) continue;
			if (tryP2UseOpponentSharedAbility(card, mw.p1BackupFrozen[i], mw.p1BackupStates[i], 0,
					mw.abilityCostDull(new ForwardTarget(true, i, ForwardTarget.CardZone.BACKUP)),
					resume)) return;
		}
		for (int i = 0; i < mw.p1MonsterCards.size(); i++) {
			CardData card = mw.p1MonsterCards.get(i);
			if (card == null) continue;
			if (tryP2UseOpponentSharedAbility(card, mw.p1MonsterFrozen.get(i), mw.p1MonsterStates.get(i),
					mw.p1MonsterPlayedOnTurn.get(i),
					mw.abilityCostDull(new ForwardTarget(true, i, ForwardTarget.CardZone.MONSTER)),
					resume)) return;
		}
		onDone.run();
	}

	/**
	 * Checks each {@code usableByEitherPlayer} action ability on {@code card} (a P1 card).
	 * If one is usable, affordable without giving up P2's hand advantage, and its effect is
	 * implemented, pays its cost from P2's resources and schedules {@code resume}.
	 * Returns {@code true} if an ability was dispatched.
	 */
	private boolean tryP2UseOpponentSharedAbility(CardData card, boolean isFrozen, CardState state,
			int playedTurn, Runnable applyDull, Runnable resume) {
		if (mw.lostAbilitiesCards.contains(card)) return false;
		for (ActionAbility ability : card.actionAbilities()) {
			if (!ability.usableByEitherPlayer()) continue;
			if (ability.whileCardInHand()) continue;
			if (ability.breakZoneOnly() != null) continue;
			if (!mw.canActivateAbility(ability, isFrozen, state, playedTurn, card, false)) continue;
			if (ActionResolver.parse(ability.effectText(), card) == null) continue;
			if (sharedUseBuysNothing(ability, card)) continue;
			if (!ability.discardCosts().isEmpty()) {
				int totalDiscard = ability.discardCosts().stream().mapToInt(DiscardCost::count).sum();
				if (mw.gameState.getP2Hand().size() - totalDiscard < MIN_HAND_AFTER_SHARED_ABILITY) continue;
			}

			List<Integer>        backupDullIndices = new ArrayList<>();
			Map<Integer, String> backupElems       = new LinkedHashMap<>();
			List<Integer>        discardIndices    = new ArrayList<>();
			Map<Integer, String> discardElems      = new LinkedHashMap<>();
			if (!p2PlanAbilityPayment(ability, card, backupDullIndices, backupElems, discardIndices, discardElems))
				continue;

			mw.logEntry("[P2] Activates shared ability on " + card.name() + " — " + ability.effectText());
			if (!mw.autoAbilityTriggers.executeP2AbilityActivation(ability, card, applyDull,
					backupDullIndices, discardIndices, 0)) {
				logAbandonedActivation(card);
				continue;
			}
			step(resume);
			return true;
		}
		return false;
	}

	/**
	 * Whether {@code ability}, which either player may use, does nothing for P2 on P1's {@code card} now: it keeps a
	 * card from blocking that could not block, or that no attack of P2's is coming to (28-076C Layle), or takes
	 * counters off one without any (13-108L Llednar).
	 */
	boolean sharedUseBuysNothing(ActionAbility ability, CardData card) {
		if (AbilityTiming.onlyBarsItsOwnBlock(ability.effectText(), card.name())) {
			int idx = mw.p1ForwardCards.indexOf(card);
			return idx < 0 || !p1CouldBlockWith(idx) || !attacksToCome() || p2AttackSlots().isEmpty();
		}
		String counters = AbilityTiming.countersItTakesOff(ability.effectText(), card.name());
		return counters != null && mw.gameState.getCounters(card, counters) == 0;
	}

	/**
	 * Checks each field action ability on {@code card}.  If one is usable, affordable,
	 * and its effect is implemented, pays its cost and schedules {@code resume}.
	 * Returns {@code true} if an ability was dispatched.
	 */
	boolean tryP2UseAbility(CardData card, boolean isFrozen, CardState state,
			int playedTurn, Runnable applyDull, Runnable resume) {
		return tryP2UseAbility(card, isFrozen, state, playedTurn, applyDull, resume, (ability, c) -> !needsAnAttack(ability));
	}

	/** {@link #tryP2UseAbility}, of the abilities {@code which} accepts, given {@code card}. */
	private boolean tryP2UseAbility(CardData card, boolean isFrozen, CardState state,
			int playedTurn, Runnable applyDull, Runnable resume, BiPredicate<ActionAbility, CardData> which) {
		if (mw.lostAbilitiesCards.contains(card)) return false;
		for (ActionAbility ability : mw.autoAbilityTriggers.actingAbilities(card, false)) {
			if (ability.whileCardInHand()) continue;
			if (ability.breakZoneOnly() != null) continue;
			if (!which.test(ability, card) || ability.whileCardBlocking() != null || ability.hasBlockingTargetEffect()
					|| ability.blockerForAttacker() != null) continue;
			if (!mw.canActivateAbility(ability, isFrozen, state, playedTurn, card, false)) continue;
			if (ActionResolver.parse(ability.effectText(), card) == null) continue;
			if (p2HoldsAbility(ability, card, state, playedTurn)) continue;

			AbilityCp cp = planAbilityCp(ability, card);
			EffectWorth worth = cp == null ? null : worthItsBackup(ability, card, cp);
			if (worth == null || playsTooLittle(ability, card, cp)) continue;
			// Cards discarded for its CP are spent for good, whatever its printed cost.
			if (!cp.discards().isEmpty() && AbilityTiming.onlyHitsItsChoice(ability.effectText()) && breaksNothing(ability, card, 1)) continue;

			// The Backups dulled for 《X》 join the payment; an X that buys nothing leaves the ability unused.
			int xValue = 0;
			if (ability.hasXCost()) {
				List<Integer> forX = p2BackupsForX(ability, card, cp.dulls());
				if (!forX.isEmpty()) {
					cp = new AbilityCp(Stream.concat(cp.dulls().stream(), forX.stream()).toList(), cp.discards(), Map.of());
					xValue = ability.xBoughtBy(forX.size());
				} else {
					PaidX broken = p2BreakingForX(ability, card, cp);
					if (broken == null) continue;
					cp = broken.cp();
					xValue = broken.x();
					worth = broken.worth();
				}
			}
			CardData aim = aimOf(ability, card, state, playedTurn, worth.aim() == null ? null : mw.autoAbilityTriggers.fieldCardData(worth.aim()));

			// A shot that breaks nothing alone was kept only for the shots that break a Forward
			// together (shotsBreakTogether); it goes at that Forward, as the ones after it will.
			ActionAbility own = ability.withEffectText(ActionResolver.withoutGrantedClauses(ability.effectText()));
			Shots shots = p2ShouldHoldDamageAbility(own, card) ? shotsBreakTogether(own, card) : null;
			mw.logEntry("[P2] Activates ability: " + card.name() + " — " + ability.effectText()
					+ (shots == null ? "" : reasoning(" (" + shots.count() + " shots break " + shots.target().name() + ")")));
			if (shots != null) aim = shots.target();
			if (aim == null) aim = brokenByWhatItCounts(own, card);
			// One that breaks nothing was kept only to send a Forward off, out of an attack's way.
			if (aim == null && (onlySendsOff(own, card) || AbilityTiming.onlyHitsItsChoice(own.effectText()) && breaksNothing(own, card, 1)))
				aim = worthSendingOff(own, card);
			if (aim != null) mw.aiAimedTarget = aim;
			boolean activated = false;
			// What a card does as it comes straight back chooses only once the ability has resolved: the aim stands until then.
			boolean choosesLater = AbilityTiming.comesStraightBack(ability.effectText(), card.name()) != null;
			try {
				activated = mw.autoAbilityTriggers.executeP2AbilityActivation(ability, card, applyDull,
						cp.dulls(), cp.discards(), xValue, cp.breaks());
			} finally {
				if (aim != null && !(activated && choosesLater)) mw.aiAimedTarget = null;
			}
			if (!activated) {
				logAbandonedActivation(card);
				continue;
			}
			step(!choosesLater ? resume : () -> {
				mw.aiAimedTarget = null;
				resume.run();
			});
			return true;
		}
		return false;
	}

	/** The card {@code ability} on {@code card} is used for, where its wording says which that has to be, or else {@code otherwise}; {@code null}: the choice is left to the picker. */
	private CardData aimOf(ActionAbility ability, CardData card, CardState state, int playedTurn, CardData otherwise) {
		String text = ability.effectText();
		CardData aim = otherwise;
		if (aim == null && AbilityTiming.stripsFirstStrike(text)) aim = p1FirstStriker();
		if (AbilityTiming.onlyGivesHaste(text)) aim = hasteTaker(ability, card);
		if (AbilityTiming.buysAttacks(text, card.name()) && STARTS_CHOOSING.matcher(text).find()) aim = takerOfTheAttack(ability, card);
		AbilityTiming.Passage passage = AbilityTiming.passesBlocks(text, card.name());
		if (passage != null && passage.chosen()) aim = passesBy(passage, ability, card);
		if (AbilityTiming.forcesABlock(text, card.name())) aim = beatenIfItBlocks(ability, card);
		if (AbilityTiming.MILLS_BY_THE_CHOSEN.matcher(text).find()) aim = sparesTheDeck(ability, card);
		if (ActionResolverChoose.borrowsChosenSpecial(text)) aim = specialToBorrow(ability, card, state, playedTurn);
		if (AbilityTiming.comesStraightBack(text, card.name()) != null) {
			Comeback comeback = worthComingBack(ability, card);
			aim = comeback == null ? null : comeback.aim();
		}
		return aim;
	}

	/** The cards P2 keeps in its deck when it pays a cost out of it: four turns of draws. */
	private static final int DECK_KEPT_AFTER_MILL_COST = 8;

	/**
	 * Whether P2 leaves {@code ability} on {@code card} unused for now although it could pay for it,
	 * because what it does buys nothing on the board as it stands. Asked by {@link #tryP2UseAbility}
	 * once the ability is known to be usable and readable.
	 *
	 * <p>Judged on the ability's own words ({@link ActionResolver#withoutGrantedClauses}). A clause it
	 * hands a card in quotation marks is that card's ability, which chooses and acts when it fires:
	 * 6-030C Militesi Coeurl's "When Militesi Coeurl attacks, choose 1 Forward. Dull it." read as a
	 * dull of this ability's own was held whenever P2 had no other attacker or P1 had no Forward —
	 * the boards where a fresh 5000-power attacker is worth the most.
	 */
	boolean p2HoldsAbility(ActionAbility ability, CardData card, CardState state, int playedTurn) {
		ActionAbility own = ability.withEffectText(ActionResolver.withoutGrantedClauses(ability.effectText()));
		String text = own.effectText();
		// Readying and boosting pay off only at the moment they decide something: an attack, a
		// block, a battle, a dodge. Swept up here, 17-138S Rosa activated herself, already active.
		// The readying section and the combat tricks choose that moment instead.
		if (readiesOrBoostsOnly(own, card)) return true;
		if (losesTheGame(text) || paysAtTheWrongMoment(ability, card) || findsNothing(ability, card)) return true;
		if (AbilityTiming.MILLS_BY_THE_CHOSEN.matcher(text).find() && sparesTheDeck(ability, card) == null) return true;
		if (ActionResolverChoose.borrowsChosenSpecial(text) && specialToBorrow(ability, card, state, playedTurn) == null) return true;
		// A deck put into the Break Zone as a cost is not there to draw from: 11-134S Don Corneo's 15
		// cards would run P2 out of it, and out of the game, for one Forward.
		int offTheDeck = own.selfMillCost() + own.removeFromGameCosts().stream().filter(c -> "DECK".equals(c.zone())).mapToInt(RemoveFromGameCost::count).sum();
		if (offTheDeck > 0 && !winsTheGame(text)
				&& mw.gameState.getP2MainDeck().size() - offTheDeck < DECK_KEPT_AFTER_MILL_COST) return true;
		// Nor is any of it worth another Counter where one does all there is to do (19-115H Veriaulde).
		String placed = AbilityTiming.countersItPlacesOnItself(text, card.name());
		if (offTheDeck > 0 && placed != null && mw.gameState.getCounters(card, placed) > 0) return true;
		if (givesUpTheWinningAttack(own, card) || givesUpAFreeAttack(own, card)) return true;
		// Coming straight back is worth what the card does as it arrives, weighed there against all it costs.
		if (AbilityTiming.comesStraightBack(text, card.name()) != null) return worthComingBack(own, card) == null;
		// Two Backups for one out of the Break Zone (11-089C Gadgeteer) leaves P2 a Backup short.
		if (ActionResolver.playsForTotalCostRemoved(text)) return true;
		// A menu is judged by its options, any of which may have something to do (21-027L Griever).
		List<String> menu = ActionResolverChoose.singleOptionMenuOptions(text, card);
		if (!menu.isEmpty()) {
			if (menu.stream().allMatch(o -> harmWouldOnlyHitP2(own.withEffectText(o), card) || mw.autoAbilityTriggers.nothingToActOn(o, card, false) != null)) return true;
		} else {
			if (abilityHarmsChosenTarget(own) && !p1HasAnyForward()) return true;
			// Any other harm to what it chooses — a power loss, a break — with no P1 card to choose.
			if (harmWouldOnlyHitP2(own, card)) return true;
		}
		// What leaves the game as it is chosen, and comes back as the turn ends, is worth choosing only to attack past it;
		// what cancels the choice, only to have it over with.
		if (choosesInVain(own, card)) return true;
		// Mirror of the above for the other side: an ability that can only choose a Forward P2
		// controls does nothing while P2 has none, so paying its cost is pure waste.
		if (ActionResolver.targetsOnlyOwnForwards(text) && !p2HasAnyForward()) return true;
		// And the other direction: a pure buff with nothing of P2's own to land on — once the
		// cost has taken the source off the field — would only make one of P1's bigger.
		if (buffWouldOnlyHelpP1(own, card)) return true;
		// A shield against the opponent's own Summons/abilities (Krile (XIV) 6-071H) gains
		// nothing when it resolves — it only pays off while their effect is already on the
		// stack. Same reasoning as the self-bounce skip below.
		if (ActionResolver.isOwnForwardProtectionEffect(text)) return true;
		// "Your opponent cannot search" (Mog (VI) 17-124H, paid by putting Mog into the Break
		// Zone) buys nothing unless P1 has a search it could make this turn.
		if (ActionResolver.isOpponentCannotSearchAbility(text) && !p1HasSearchOption()) return true;
		// A "return Forward to hand" bounce paid by sacrificing your own card(s) to the Break
		// Zone is only worth it when it removes an opponent's Forward. A self-only bounce
		// ("Forward you control") is never a proactive gain — it's a defensive save best left for
		// a reactive window — and an any-target bounce does nothing when P1 has no Forward to
		// return. Skipping both stops plays like Sahagin Chief sacrificing itself to bounce the
		// very Forward P2 just cast.
		if (!own.breakZoneCosts().isEmpty()
				&& ActionResolver.isReturnForwardToHandEffect(text)
				&& (ActionResolver.isReturnOwnForwardToHandEffect(text) || !p1HasAnyForward()))
			return true;
		// Don't waste a once-per-turn become-Forward ability on a Monster played this turn:
		// the resulting Forward can't attack yet, so hold it for blocking on P1's turn instead.
		if (card.isMonster() && own.oncePerTurn()
				&& playedTurn == mw.gameState.getTurnNumber()
				&& ActionResolver.isBecomeForwardUntilEotEffect(text, card))
			return true;
		// Don't spend hand cards on a "discard → self power boost until EOT" ability unless
		// a P1 Forward already outclasses the source, making the boost potentially life-saving.
		if (!own.discardCosts().isEmpty()
				&& ActionResolver.isTempSelfPowerBoostEffect(text, card)
				&& !p1ThreatensCard(card))
			return true;
		// Reactive shields ("if [card] is dealt damage by Summons/abilities, damage becomes 0")
		// are only useful on the opponent's turn; skip them here and let p2AutoPass handle them.
		if (ActionResolver.isReactiveDamageShield(text, card)) return true;
		// Dulling an opponent's Forward buys one thing: it cannot block. With no attacker of
		// P2's own to walk past it, that is a cost paid for nothing — 1-113R Lightning was
		// spending her once-per-turn dull on a Dadaluma with nothing behind it to attack.
		// Nor does it buy anything of a Forward already dull (20-033C Cerulean Drake).
		// The dull-or-activate toggle survives the check when P2 has a dull card of its own it can choose,
		// since the other half of the toggle is worth the cost on its own terms.
		if (ActionResolver.isOffensiveDullEffect(text)
				&& (!attacksAfter(own, card) && !mayYetBeBlocked() || p1Combatants().stream().noneMatch(t ->
						mw.fieldSlotStateAt(t) == CardState.ACTIVE && choiceReaches(text, card, t, own.isSpecial())))
				&& !(ActionResolver.isDullOrActivateToggle(text) && wakesOneOfItsOwn(own, card)))
			return true;
		// Nor is one blocker fewer worth a card for good, unless it lets an attack through that it stops now (19-076R Kuja).
		if (ActionResolver.isOffensiveDullEffect(text) && costSpendsSource(own, card) && !opensTheWay(own, card) && !unblocksAnAttack(own, card)
				&& !(ActionResolver.isDullOrActivateToggle(text) && wakesOneOfItsOwn(own, card))) return true;
		// Dulled and Frozen is worth a card for good only where that costs P1 more than the card (19-034C Nu Mou).
		if (costSpendsSource(own, card) && AbilityTiming.DULLS_AND_FREEZES_ONE.matcher(text.trim()).matches() && !opensTheWay(own, card)
				&& eligibleOfP1s(own, card).stream().noneMatch(t -> !fizzles(t, card) && heldWorth(t, false) > card.cost())) return true;
		// Doublecast is only worth its cost when a chain can actually fire: a payable hand
		// Summon with a strictly cheaper Summon alongside it (which would then cast free).
		if (ActionResolver.isDoublecastFreeSummonsEffect(text)
				&& (mw.p2DoublecastFreeSummons || !p2CanStartAffordableDoublecastChain(card))) return true;
		// "Discard 1 card: If Elem1..., if Elem2..." combat tricks (e.g. Firion) are reserved
		// for chooseBlocker's combat-trick evaluation: activating one here would either waste
		// a card outright (no matching-element card in hand) or grant a boost with no relevant
		// combat to use it in (e.g. no Haste to attack with the turn it enters the field).
		if (ActionResolver.discardConditionalElementBranches(text) != null) return true;
		// A self-boost with nothing to show for it — a keyword the source already carries, or
		// a boost no block on the board would turn.
		if (p2ShouldHoldSelfBoost(own, card)) return true;
		// A card-for-damage trade that breaks nothing is worth holding for a later board — unless it
		// is paid in Crystals, and the shots they buy break a Forward P1 has no known way to save.
		if (p2ShouldHoldDamageAbility(own, card) && shotsBreakTogether(own, card) == null && worthSendingOff(own, card) == null) return true;
		// One more active blocker for a turn is not worth a card for good (15-080C Geomancer), and Brave is
		// nothing to a Forward that has it (21-062H Ash).
		if (AbilityTiming.GIVES_BRAVE.matcher(text).matches() && (!own.breakZoneCosts().isEmpty() || p2ForwardSlots().stream()
				.noneMatch(t -> choiceReaches(text, card, t, own.isSpecial()) && !mw.effectiveP2HasTrait(t.idx(), CardData.Trait.BRAVE)))) return true;
		// Cards off its own field are worth giving up only for as much in return.
		if (p2ShouldHoldCostlySacrifice(own, card)) return true;
		// A sweep that hurts its own source as well is worth what it breaks beyond the source.
		if (p2ShouldHoldSweepThatHurtsSource(own, card)) return true;
		// Crystals a sweep on the same card would break more with are not spent on one Forward.
		if (p2SavesCrystalsForSweep(own, card, state, playedTurn)) return true;
		// Nor its one Dull on a sweep that breaks nothing.
		if (savesItsDull(own, card, state, playedTurn)) return true;
		// Activating an already-active source changes nothing, and can now loop forever.
		if (p2ShouldHoldActivateSelf(own, card, state)) return true;
		// Bouncing the source to play a card from hand is a swap, worth only a dearer card.
		if (p2ShouldHoldSelfBounceSwap(own, card)) return true;
		// Gogo's "Mimic" replays a special ability a Character used this turn — pointless (and a
		// wasted S + Dull cost) when none other than Mimic itself has been used yet. Asked of the
		// ability itself, which is what the special abilities used this turn are compared with.
		return ActionResolver.isUseSpecialAbilityUsedThisTurnEffect(text) && !hasMimicableSpecialAbility(ability);
	}

	/** Whether the points of damage {@code text} deals P1, resolving for P2, win P2 the game (23-117L Chaos). */
	private boolean winsTheGame(String text) {
		int points = AbilityTiming.pointsDealtToOpponent(text, false, false);
		return points > 0 && mw.gameState.getP1DamageZone().size() + points >= CPUOptional.LOSING_DAMAGE && !mw.cannotLoseTheGame(true);
	}

	/**
	 * Whether {@code ability}, a sweep of P1's Forwards that dulls {@code card} and would break none of them, is to wait
	 * for another ability of {@code card}'s that wants the same 《Dull》, and that P2 would use now (23-005R Golbez).
	 */
	private boolean savesItsDull(ActionAbility ability, CardData card, CardState state, int playedTurn) {
		int sweep = ability.requiresDull() ? AutoAbilityTriggers.damageToAllOpposing(ability.effectText()) : 0;
		if (sweep <= 0 || p1ForwardsSweptBy(sweep) > 0) return false;
		return mw.autoAbilityTriggers.actingAbilities(card, false).stream()
				.filter(o -> o.requiresDull() && !o.whileCardInHand() && o.breakZoneOnly() == null && AutoAbilityTriggers.damageToAllOpposing(o.effectText()) <= 0)
				.anyMatch(o -> mw.canActivateAbility(o, false, state, playedTurn, card, false) && ActionResolver.parse(o.effectText(), card) != null
						&& !p2HoldsAbility(o, card, state, playedTurn) && planAbilityCp(o, card) != null);
	}

	/**
	 * The dearest of P1's Forwards that {@code ability} on {@code card}, which removes cards of P2's deck for each CP of the
	 * one it chooses (27-078R Kylma), leaves P2 a deck to draw from with; {@code null} for none.
	 */
	private CardData sparesTheDeck(ActionAbility ability, CardData card) {
		Matcher m = AbilityTiming.MILLS_BY_THE_CHOSEN.matcher(ability.effectText());
		if (!m.find()) return null;
		int each = Integer.parseInt(m.group("n")), spare = mw.gameState.getP2MainDeck().size() - DECK_KEPT_AFTER_MILL_COST;
		return p1Combatants().stream().filter(t -> !unbreakable(t) && each * costOf(t) <= spare && choiceReaches(ability.effectText(), card, t, ability.isSpecial()))
				.max(Comparator.comparingInt(this::costOf)).map(mw.autoAbilityTriggers::fieldCardData).orElse(null);
	}

	/**
	 * Whether what {@code ability} does waits on something P2's own Main Phase has yet to bring: a battle, an
	 * effect of P1's, P1's attack ({@link AbilityTiming}, {@link Protection}). A combat trick is played in the
	 * battle it decides ({@link #playOwnCombatTrick}, {@link #playCombatTrick}), so one that does nothing before
	 * damage is dealt ({@link CombatTrick#shield}, {@link CombatTrick#reduces}) or that costs a card is not
	 * spent ahead of it, save for Haste, which has to come before the attack. The rest are played on P1's turn
	 * or in answer to P1's entry on the Stack ({@link #playInWindow}).
	 */
	private boolean paysAtTheWrongMoment(ActionAbility ability, CardData card) {
		String text = ability.effectText();
		CombatTrick trick = CombatTrick.of(text);
		if (trick == null && mw.p2ForwardCards.contains(card)) trick = CombatTrick.ofSelf(text, card.name());
		boolean spendsACard = ability.isSpecial() || !ability.breakZoneCosts().isEmpty() || !ability.discardCosts().isEmpty() || ability.crystalCost() > 0
				|| AbilityTiming.KEEPS_ITSELF_DULL.matcher(text).find();
		if (trick != null && (trick.power() == 0 && !trick.firstStrike() || spendsACard && !text.contains("Haste"))
				&& !text.contains("during your Main Phase")) return true;
		Protection guard = Protection.of(text, card.name());
		if (guard != null && !guard.lasts() && !guard.activates()) return true;
		if (CombatTrick.ofDoomed(text, card.name()) != null) return true;
		Removal weakens = Removal.of(text);
		if (weakens != null && (weakens.kind() == Removal.Kind.POWER_BECOMES || weakens.kind() == Removal.Kind.POWER_HALVES)
				&& p1Combatants().stream().noneMatch(t -> !stepsOut(t) && removalBreaks(weakens, t, 0))) return true;
		if (AbilityTiming.onlyShields(text) || AbilityTiming.onlyBarsAttacks(text) || AbilityTiming.breaksWithItsFoe(text)
				|| AbilityTiming.breaksTheChosenOnceHit(text) || AbilityTiming.onlyBarsItsOwnBlock(text, card.name())
				|| AbilityTiming.raise(text, card.name()) != null || AbilityTiming.shieldsItsPlayer(text, card.name()) >= 0
				|| AbilityTiming.onlyMarksTheChosen(text) || AbilityTiming.onlyGivesAJob(text) || Removal.ofBlocker(text) != null) return true;
		if (boostsForNoFight(text, trick)) return true;
		if (trick != null && trick.power() > 0 && !BRINGS_AN_ATTACK_OR_A_CARD.matcher(text).find() && p2AttackSlots().stream().noneMatch(t ->
				(!ability.requiresDull() || mw.fieldCardDataOrNull(t) != card)
						&& (CHOOSES.matcher(text).find() ? choiceReaches(text, card, t, ability.isSpecial()) : mw.fieldCardDataOrNull(t) == card || AbilityTiming.speaksOfItsOwnForwards(text)))) return true;
		if (trick != null && trick.power() > 0 && spendsACard && text.contains("during your Main Phase") && !text.contains("Haste") && !DRAWS.matcher(text).find()) {
			// Played ahead of the battle or not at all, so for one an attack of P2's would need (20-012C Goldsmith).
			CombatTrick boost = trick;
			if (p2ForwardSlots().stream().noneMatch(t -> (CHOOSES.matcher(text).find() ? choiceReaches(text, card, t, ability.isSpecial()) : mw.fieldCardDataOrNull(t) == card)
					&& p2BoostSavesAnAttacker(t.idx(), boost.power(), boost.firstStrike()))) return true;
		}
		if (AbilityTiming.buysAttacks(text, card.name()) && !TAKES_THE_CHOSEN_OFF.matcher(text.trim()).find() && (STARTS_CHOOSING.matcher(text).find() || mw.p2ForwardCards.contains(card))
				&& takerOfTheAttack(ability, card) == null) return true;
		if (AbilityTiming.KEEPS_POWER_DOWN.matcher(text.trim()).matches() || AbilityTiming.warpsItselfOut(text, card.name())) return true;
		AbilityTiming.Passage passage = AbilityTiming.passesBlocks(text, card.name());
		int barred = AbilityTiming.barsBlocksUpTo(text);
		// P1's Forwards block on P2's turn alone.
		if (mw.gameState.getCurrentPlayer() != GameState.Player.P2
				&& (passage != null || barred >= 0 || AbilityTiming.makesTheChosenBlock(text) || AbilityTiming.forcesABlock(text, card.name()))) return true;
		if (passage != null) return passesBy(passage, ability, card) == null;
		if (barred >= 0)
			return !attacksAfter(ability, card) || blockersOf(attackersAfter(ability, card)).stream()
					.noneMatch(b -> costOf(b) <= barred && (!CHOOSES.matcher(text).find() || choiceReaches(text, card, b, ability.isSpecial())));
		if (AbilityTiming.onlyGivesHaste(text)) return hasteTaker(ability, card) == null;
		if (AbilityTiming.forcesABlock(text, card.name())) return beatenIfItBlocks(ability, card) == null;
		int hastened = AbilityTiming.hastensAllUpTo(text);
		if (hastened >= 0)
			return IntStream.range(0, mw.p2ForwardCards.size()).noneMatch(i -> mw.p2ForwardCards.get(i).cost() <= hastened && wouldAttackWithHaste(i));
		if (AbilityTiming.stepsOut(text, card.name())) return !worthSteppingOut(ability, card);
		if (AbilityTiming.onlyRenamesItself(text)) return spendsACard || !ability.cpCost().isEmpty();
		if (AbilityTiming.onlyStripsKeywords(text))
			return !AbilityTiming.stripsFirstStrike(text) || p1FirstStriker() == null || !attacksAfter(ability, card);
		return false;
	}

	/** Whether {@code text}, a {@code trick} or {@code null}, is power for a Forward with nobody opposite to fight. */
	private boolean boostsForNoFight(String text, CombatTrick trick) {
		return trick != null && trick.power() > 0 && p1Combatants().isEmpty() && !BRINGS_AN_ATTACK_OR_A_CARD.matcher(text).find();
	}

	private static final Pattern STARTS_CHOOSING = Pattern.compile("(?i)^\\s*choose\\b");

	/**
	 * The strongest Forward that would make the attacks {@code ability} on {@code card} buys ({@link AbilityTiming#buysAttacks}), or
	 * {@code null}: one that can attack yet this turn, by the Haste it gives if not without it, and would
	 * ({@link #weighAttack}), where what it is given to do as it attacks has something to act on (21-005C Black Mage).
	 * One it readies has attacked, and does so again.
	 */
	private CardData takerOfTheAttack(ActionAbility ability, CardData card) {
		String text = ability.effectText();
		if (!attacksToCome()) return null;
		String asItAttacks = AbilityTiming.givenAsItAttacks(text, card.name());
		if (asItAttacks != null && mw.autoAbilityTriggers.nothingToActOn(asItAttacks, card, false) != null) return null;
		boolean chosen = STARTS_CHOOSING.matcher(text).find(), stronger = AbilityTiming.RAISES_ITS_POWER.matcher(text).find();
		CardData best = null;
		int bestPower = -1;
		for (ForwardTarget t : p2ForwardSlots()) {
			CardData c = mw.autoAbilityTriggers.fieldCardData(t);
			if (chosen ? !choiceReaches(text, card, t, ability.isSpecial()) : c != card) continue;
			boolean able = p2AttackSlots().contains(t);
			boolean attacks = able ? stronger || weighAttack(t, attackingCard(t)).hold() == null
					: AbilityTiming.givesHaste(text) && wouldAttackWithHaste(t.idx())
							|| AbilityTiming.readiesItself(text, card.name()) && mw.fieldSlotStateAt(t) == CardState.DULL;
			int power = mw.fieldForwardPower(false, t.zone(), t.idx());
			if (!attacks || power <= bestPower) continue;
			best = c;
			bestPower = power;
		}
		return best;
	}

	/**
	 * Whether the cost of {@code ability} on {@code card} dulls or takes a Character whose attack, as the board stands, forces lethal
	 * this turn ({@link #lethalOpener}), where the rest could not without it.
	 */
	private boolean givesUpTheWinningAttack(ActionAbility ability, CardData card) {
		if (beyondSaving.contains(card) || mw.gameState.getCurrentPlayer() != GameState.Player.P2 || !attacksToCome()) return false;
		Set<ForwardTarget> spent = new HashSet<>();
		ForwardTarget self = mw.findFieldSlot(card, false);
		if (self != null && (ability.requiresDull() || costSpendsSource(ability, card))) spent.add(self);
		for (DullForwardCost dfc : ability.dullForwardCosts())
			spent.addAll(mw.aiDullsFirst(new ArrayList<>(mw.autoAbilityTriggers.dullCostPayers(dfc, false).keySet()), dfc.count(), card));
		spent.addAll(mw.autoAbilityTriggers.autoResolveBzTargets(card,
				ability.breakZoneCosts().stream().filter(bz -> bz.name().isEmpty()).toList(), false));
		spent.retainAll(p2AttackSlots());
		return !spent.isEmpty() && lethalOpener() != null && lethalOpener(null, spent) == null && !winsTheGame(ability.effectText());
	}

	/** Whether an attack P2 holds back ({@link #weighAttack}) has for its only blocker a Forward that {@code ability} of {@code card}'s can choose. */
	private boolean unblocksAnAttack(ActionAbility ability, CardData card) {
		List<ForwardTarget> reached = eligibleOfP1s(ability, card).stream().filter(t -> !fizzles(t, card)).toList();
		return attackersAfter(ability, card).stream().filter(a -> weighAttack(a, attackingCard(a)).hold() != null)
				.map(a -> blockersOf(List.of(a))).anyMatch(b -> b.size() == 1 && reached.containsAll(b));
	}

	/** "Your opponent puts the top card of their deck into the Break Zone." (19-049R Makki-Chebukki) and nothing more. */
	private static final Pattern ONLY_MILLS_ONE = Pattern.compile("(?i)^Your\\s+opponent\\s+puts\\s+the\\s+top\\s+card\\s+of\\s+their\\s+deck\\s+into\\s+the\\s+Break\\s+Zone\\.$");
	/** "Put Gau on top of its owner's deck and shuffle your deck. Draw 1 card." (19-089H) */
	private static final Pattern SWAPS_ITSELF_FOR_A_CARD = Pattern.compile("(?i)^Put\\s+[^.]+?\\s+on\\s+top\\s+of\\s+its\\s+owner's\\s+deck\\s+and\\s+shuffle\\s+your\\s+deck\\.\\s+Draw\\s+1\\s+card\\.$");

	/**
	 * Whether {@code ability}, for little more than a card at most, would dull {@code card} where it has an attack to make that P1 has nothing to
	 * block with: a point of damage for nothing.
	 */
	private boolean givesUpAFreeAttack(ActionAbility ability, CardData card) {
		ForwardTarget self = mw.findFieldSlot(card, false);
		if (self == null || beyondSaving.contains(card) || !ability.requiresDull() || !attacksToCome() || !p2AttackSlots().contains(self) || !blockersOf(List.of(self)).isEmpty()
				|| mw.effectiveCardHasTrait(card, false, CardData.Trait.BRAVE)) return false;
		String does = whatItDoes(ability);
		return ONLY_MILLS_ONE.matcher(does).matches() && mw.gameState.getP1MainDeck().size() > DECK_KEPT_AFTER_MILL_COST
				|| SWAPS_ITSELF_FOR_A_CARD.matcher(does).matches()
				|| RECOVERS_CARDS.matcher(ability.effectText().trim()).matches() && costBoughtBy(ability, card) <= CP_PER_CARD;
	}

	/** P1's cards that {@code ability} of {@code card}'s can choose. */
	private List<ForwardTarget> eligibleOfP1s(ActionAbility ability, CardData card) {
		TargetSpec spec = ActionResolver.targetSpec(ability.effectText(), card);
		return spec == null ? List.of() : mw.eligibleAbilityChoiceTargets(spec, ability, card, false).stream().filter(ForwardTarget::isP1).toList();
	}

	/** Whether {@code ability} of {@code card}'s, which dulls or activates what it chooses, can choose a dull card of P2's but {@code card}. */
	private boolean wakesOneOfItsOwn(ActionAbility ability, CardData card) {
		TargetSpec spec = ActionResolver.targetSpec(ability.effectText(), card);
		return spec != null && mw.eligibleAbilityChoiceTargets(spec, ability, card, false).stream()
				.anyMatch(t -> !t.isP1() && mw.fieldSlotStateAt(t) == CardState.DULL && mw.fieldCardDataOrNull(t) != card);
	}

	private static final Pattern BRINGS_AN_ATTACK_OR_A_CARD = Pattern.compile("(?i)\\b(?:Haste|Brave|draw)\\b");

	/** P1's Characters that could block one of P2's {@code attackers}. */
	private Set<ForwardTarget> blockersOf(List<ForwardTarget> attackers) {
		Set<ForwardTarget> out = new LinkedHashSet<>();
		for (ForwardTarget a : attackers) out.addAll(mw.p1BlockersAgainst(a));
		return out;
	}

	/** P2's Characters with an attack to come this turn that the cost of {@code ability} on {@code card} leaves able to make it. */
	private List<ForwardTarget> attackersAfter(ActionAbility ability, CardData card) {
		if (!attacksToCome()) return List.of();
		boolean without = ability.requiresDull() || costSpendsSource(ability, card);
		return p2AttackSlots().stream().filter(t -> !without || mw.autoAbilityTriggers.fieldCardData(t) != card).toList();
	}

	/**
	 * The strongest of P2's Characters with an attack to come that {@code passage}, all {@code ability} on {@code card} does,
	 * takes past somebody who could block it, or {@code null}. One that has yet to be given Haste is let past nobody yet.
	 */
	private CardData passesBy(AbilityTiming.Passage passage, ActionAbility ability, CardData card) {
		if (passage.haste()) {
			int idx = mw.p2ForwardCards.indexOf(card);
			if (idx >= 0 && !p2ForwardCanAttack(idx)) return wouldAttackWithHaste(idx) ? card : null;
		}
		return attackersAfter(ability, card).stream()
				.filter(t -> passage.chosen() ? choiceReaches(ability.effectText(), card, t, ability.isSpecial()) : mw.autoAbilityTriggers.fieldCardData(t) == card)
				.filter(t -> mw.p1BlockersAgainst(t).stream().anyMatch(b -> costOf(b) >= passage.fromCost()))
				.max(Comparator.comparingInt(t -> mw.fieldForwardPower(false, t.zone(), t.idx())))
				.map(mw.autoAbilityTriggers::fieldCardData).orElse(null);
	}

	/**
	 * Whether {@code card}, whose {@code ability} has it step out of the game until the end of the turn, does enough
	 * as it comes back to be worth what that costs P2: 28-081L Kain, who breaks a Forward. Not while it has an
	 * attack to make first. Its other use, out of the way of what would break it, is {@link #leavesToSaveItself}'s.
	 */
	private boolean worthSteppingOut(ActionAbility ability, CardData card) {
		ForwardTarget slot = mw.findFieldSlot(card, false);
		if (slot == null || attacksToCome() && p2AttackSlots().contains(slot)) return false;
		AbilityCp cp = planAbilityCp(ability, card);
		int stake = cp == null ? -1 : stakeOf(ability, card, cp);
		return stake >= 0 && mw.autoAbilityTriggers.selfEntryAbilitiesOnBlink(card, false, card).stream()
				.map(fa -> effectWorth(fa.effectText(), card, null, null)).filter(Objects::nonNull).anyMatch(w -> w.most() > stake);
	}

	/**
	 * Whether {@code ability} acts on cards P2 can see are not there: a search its deck has no card for ({@link
	 * SearchProbe} — any player may count what is left in their own), a Summon to cast from a hand without
	 * one, a hand of P1's that is empty, a dull of no active Forward of P1's, an activation of nothing dull of
	 * its own, a freeze of no more dull Forwards of P1's than it costs P2, an attack for each point of damage
	 * with not two received, Break Zone cards of fewer Elements than the effect needs, a card of P1's cheap enough
	 * for what its own count allows (28-080C Gurdy), one of its own that does something as it comes back into the game
	 * (15-047R Kytes), a card it looks for among the top of its deck (27-090C Dragoon), dull Forwards of P1's to damage
	 * (25-029R Nooj), to keep dull (26-040R Menphina), Monsters to become Forwards (4-147H Kefka), or whatever else the effect is for ({@link AutoAbilityTriggers#nothingToActOn}).
	 */
	private boolean findsNothing(ActionAbility ability, CardData card) {
		String text = ability.effectText();
		if (ActionResolver.isDullOrActivateToggle(text) && wakesOneOfItsOwn(ability, card)) return false;
		if (ActionResolverChoose.chosenCostGate(text, card) != null)
			return p1Combatants().stream().noneMatch(t -> choiceReaches(text, card, t, ability.isSpecial()));
		if (AbilityTiming.STEPS_ANOTHER_OUT.matcher(text.trim()).find()) {
			TargetSpec spec = ActionResolver.targetSpec(text, card);
			return spec != null && mw.eligibleChoiceTargets(spec, card, false, false).stream()
					.noneMatch(t -> mw.autoAbilityTriggers.fieldCardData(t) != card && mw.doesSomethingComingBack(t, card));
		}
		if (AbilityTiming.opensOpponentsHand(text)) return mw.gameState.getP1Hand().isEmpty();
		if (AbilityTiming.WAKES_ITS_MONSTERS.matcher(text).find()) return mw.p2MonsterCards.stream().noneMatch(Objects::nonNull);
		if (AbilityTiming.REVEALS_A_SUMMON_FROM_HAND.matcher(text.trim()).find()) return mw.gameState.getP2Hand().stream().noneMatch(CardData::isSummon);
		// Without a hand P1 answers no attack; with none to make, there is nothing for it to answer.
		if (AbilityTiming.HIDES_HAND.matcher(text.trim()).find()) return mw.gameState.getP1Hand().isEmpty() || !attacksAfter(ability, card);
		Matcher set = AbilityTiming.SETS_ITS_POWER_FOR_GOOD.matcher(text);
		if (set.find() && set.group("who").toLowerCase(Locale.ROOT).endsWith(card.name().toLowerCase(Locale.ROOT))) {
			ForwardTarget slot = mw.findFieldSlot(card, false);
			return slot != null && mw.fieldForwardPower(false, slot.zone(), slot.idx()) >= Integer.parseInt(set.group("n"));
		}
		Matcher borrowed = BORROWS_A_SUMMON.matcher(text.trim());
		if (borrowed.find()) return !couldCastBorrowed(ability, card, borrowed.group("less") == null ? 0 : Integer.parseInt(borrowed.group("less")));
		if (ActionResolver.castsBreakZoneSummonFree(text)) return !hasBreakZoneSummonFor(text, card);
		if (AbilityTiming.CASTS_A_SUMMON_FROM_HAND.matcher(text).find()) {
			Matcher m = CASTS_A_SUMMON_OF_COST.matcher(text);
			int most = m.find() ? Integer.parseInt(m.group(1)) : Integer.MAX_VALUE;
			// What it saves is the Summon's cost, for the Characters dulled (19-055R Eiko).
			CardData free = bestFreeSummon(c -> c.cost() <= most);
			return free == null || free.cost() < ability.dullForwardCosts().stream().mapToInt(DullForwardCost::count).sum();
		}
		if (SEARCHES_FIRST.matcher(text).find() && !ability.hasXCost()) {
			SearchProbe.Found found = SearchProbe.finds(mw, text, card, false);
			return found != null && found.cards().isEmpty();
		}
		int elements = ActionResolver.elementsWantedOf(text);
		if (elements > 0) {
			TargetSpec spec = ActionResolver.targetSpec(text, card);
			if (spec != null && spec.zone() != null && !spec.opponentZone())
				return mw.gameState.getP2BreakZone().stream().flatMap(c -> Stream.of(c.elements())).distinct().count() < elements
						|| text.contains("your opponent discards") && mw.gameState.getP1Hand().isEmpty();
		}
		AbilityTiming.Waking waking = AbilityTiming.wakesAll(text);
		if (waking != null) return !wakesEnough(waking, ability, card);
		if (AbilityTiming.onlyActivates(text)) {
			TargetSpec spec = ActionResolver.targetSpec(text, card);
			return spec != null && mw.eligibleChoiceTargets(spec, card, false, false).stream()
					.noneMatch(t -> !t.isP1() && mw.fieldSlotStateAt(t) == CardState.DULL);
		}
		if (AbilityTiming.ATTACKS_PER_DAMAGE.matcher(text).find()) return mw.gameState.getP2DamageZone().size() < 2;
		Matcher freeze = AbilityTiming.FREEZES_ALL.matcher(text.trim());
		if (freeze.matches()) {
			long theirs = p1Combatants().stream().filter(t -> mw.fieldSlotStateAt(t) == CardState.DULL).count();
			// A Forward of P2's has attacked, or is about to, and would stay dull next turn.
			long ours = freeze.group("theirs") != null ? 0
					: mw.p2ForwardCards.stream().filter(c -> !c.name().equalsIgnoreCase(freeze.group("but").trim())).count();
			return theirs <= ours;
		}
		Matcher all = AbilityTiming.DULLS_ALL.matcher(text.trim());
		if (all.matches()) return !attacksAfter(ability, card) || !dullsMoreOfP1s(all);
		if (AbilityTiming.onlySilences(text))
			return p1Combatants().stream().filter(t -> choiceReaches(text, card, t, ability.isSpecial()))
					.map(mw.autoAbilityTriggers::fieldCardData).noneMatch(c -> c.textEn() != null && !c.textEn().isBlank());
		if (AbilityTiming.onlyFreezes(text)) {
			TargetSpec spec = ActionResolver.targetSpec(text, card);
			return spec != null && spec.zone() == null && mw.eligibleAbilityChoiceTargets(spec, ability, card, false).stream()
					.noneMatch(t -> t.isP1() && mw.fieldSlotStateAt(t) == CardState.DULL && !mw.fieldSlotFrozenAt(t));
		}
		Matcher sweep = AbilityTiming.DAMAGES_ALL_DULL.matcher(text.trim());
		if (sweep.matches()) {
			int damage = Integer.parseInt(sweep.group("n"));
			return p1Combatants().stream().noneMatch(t -> mw.fieldSlotStateAt(t) == CardState.DULL && mw.damageResolver.breaksTaker(t, damage));
		}
		if (AbilityTiming.BREAKS_ALL_DULL_BACKUPS.matcher(text.trim()).matches())
			return dullBackups(true) <= dullBackups(false) + ability.cpCost().size();
		String wanted = AbilityTiming.digsFor(text);
		if (wanted != null) return mw.gameState.getP2MainDeck().stream().noneMatch(c -> isOneOf(c, wanted));
		if (ability.hasXCost()) {
			Integer reaches = mw.autoAbilityTriggers.aiXFor(ability.effectText(), card, false,
					ability.xBoughtBy(spareBackupsForX(ability, card, List.of()).size()));
			return reaches != null && reaches < 0 && !mayBreakFor(ability, card);
		}
		if (text.contains("《C》")) return false;
		CostReductionModifier discount = SearchProbe.discountOf(text, card);
		if (discount != null) return !discountHelps(discount, ability, card);
		TargetSpec spec = ActionResolver.targetSpec(text, card);
		if (spec != null && spec.zone() != null && !spec.opponentZone())
			return mw.eligibleAbilityChoiceTargets(spec, ability, card, false).isEmpty() && !costFillsChoice(ability, card);
		return mw.autoAbilityTriggers.nothingToActOn(whatItDoes(ability), card, false) != null;
	}

	/**
	 * Whether P2 has a card in hand that {@code discount} makes cheaper, and that it could then pay for beside
	 * {@code ability}'s cost, {@code card} dulled or gone where the cost has it so (25-112H Sarah (MOBIUS)).
	 */
	private boolean discountHelps(CostReductionModifier discount, ActionAbility ability, CardData card) {
		AbilityCp cp = planAbilityCp(ability, card);
		if (cp == null) return false;
		List<CardData> hand = mw.gameState.getP2Hand();
		int spent = cp.discards().size() + cardsFromHand(ability);
		long backups = backupsLeft(ability, card, cp);
		return IntStream.range(0, hand.size()).filter(i -> !cp.discards().contains(i)).mapToObj(hand::get)
				.filter(c -> discount.matches(c) && mw.castRestrictionMet(c, false) && !clashes(c) && !mw.isP2LightDarkConflict(c)
						&& (!c.isBackup() || mw.p2HasAvailableBackupSlot()) && !(c.isSummon() && mw.summonCastBlocked(c, false)))
				.anyMatch(c -> discount.apply(mw.castCostFor(c, false)) <= backups + 2L * Math.max(0, hand.size() - spent - 1));
	}

	/** P2's active Backups that {@code ability} on {@code card}, paid with {@code cp}, leaves active. */
	private long backupsLeft(ActionAbility ability, CardData card, AbilityCp cp) {
		return IntStream.range(0, mw.p2BackupCards.length).filter(i -> mw.p2BackupCards[i] != null && mw.p2BackupStates[i] == CardState.ACTIVE
				&& !cp.dulls().contains(i) && !cp.breaks().containsKey(i)
				&& !(mw.p2BackupCards[i] == card && (ability.requiresDull() || costSpendsSource(ability, card)))).count();
	}

	/** "Choose 1 Earth Summon in your Break Zone. You can cast it … this turn. The cost required to cast it is reduced by 3." (22-066C Summoner), for its CP. */
	private static final Pattern BORROWS_A_SUMMON = Pattern.compile("(?i)^Choose\\s+1\\s+[^.]*\\bSummon\\b[^.]*\\bin\\s+your\\s+Break\\s+Zone\\.\\s+"
			+ "You\\s+can\\s+cast\\s+it\\b(?![^.]*\\bwithout\\s+paying\\b)[^.]*\\bthis\\s+turn\\."
			+ "(?:\\s+The\\s+cost\\s+required\\s+to\\s+cast\\s+it\\s+is\\s+reduced\\s+by\\s+(?<less>\\d+)\\.)?");

	/**
	 * Whether P2, once it has paid for {@code ability} on {@code card}, could still pay for one of the Summons in its Break Zone
	 * the ability then lets it cast, for {@code less} than its cost.
	 */
	private boolean couldCastBorrowed(ActionAbility ability, CardData card, int less) {
		TargetSpec spec = ActionResolver.targetSpec(ability.effectText(), card);
		AbilityCp cp = planAbilityCp(ability, card);
		if (spec == null || cp == null) return false;
		long left = backupsLeft(ability, card, cp) + (long) CP_PER_CARD * Math.max(0, mw.gameState.getP2Hand().size() - cp.discards().size() - cardsFromHand(ability));
		return mw.eligibleAbilityChoiceTargets(spec, ability, card, false).stream().map(t -> mw.gameState.getP2BreakZone().get(t.idx()))
				.anyMatch(c -> c.isSummon() && mw.castCostFor(c, false) - less <= left && !mw.summonCastBlocked(c, false) && summonHasSomethingToHit(c));
	}

	/**
	 * Whether one of the Summons {@code text}, on {@code source}, has P2 choose in a Break Zone and cast for nothing would do
	 * something as the board stands: it is cast as the effect resolves, not kept for a better moment (9-103R Iedolas).
	 */
	boolean hasBreakZoneSummonFor(String text, CardData source) {
		TargetSpec spec = ActionResolver.targetSpec(text, source);
		return spec != null && mw.eligibleChoiceTargets(spec, source, false, false).stream()
				.map(t -> (t.isP1() ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).get(t.idx()))
				.anyMatch(c -> c.isSummon() && !mw.summonCastBlocked(c, false) && mw.castRestrictionMet(c, false) && summonHasSomethingToHit(c));
	}

	/** The cards {@code ability}'s cost takes from its player's hand, CP aside. */
	private static int cardsFromHand(ActionAbility ability) {
		return ability.discardCosts().stream().mapToInt(DiscardCost::count).sum() + (ability.isSpecial() ? 1 : 0);
	}

	/** How many of the player's Backups are dull. */
	private long dullBackups(boolean isP1) {
		return IntStream.range(0, mw.playerBackupCards(isP1).length).filter(i -> mw.playerBackupCards(isP1)[i] != null)
				.filter(i -> mw.fieldSlotStateAt(new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP)) == CardState.DULL).count();
	}

	/** Whether {@code card} is what a text asks for: a Job, a Card Name, a Category, an Element's or a type, "or" between several. */
	private boolean isOneOf(CardData card, String wanted) {
		return Arrays.stream(wanted.split("\\s+or\\s+")).anyMatch(w ->
				w.startsWith("Job ") ? mw.meetsJobFilterEffective(card, w.substring("Job ".length()))
				: w.startsWith("Card Name ") ? CardFilters.meetsCardNameFilter(card, w.substring("Card Name ".length()))
				: w.startsWith("Category ") ? CardFilters.meetsCategoryFilter(card, w.substring("Category ".length()).replaceFirst("\\s+(?:card|Forward|Backup|Character)s?$", ""))
				: w.matches("(?i)cards?") || card.containsElement(w.replaceFirst("\\s+cards?$", "")) || card.type().equalsIgnoreCase(w.replaceFirst("s$", "")));
	}

	/**
	 * Whether what {@code ability}'s cost puts into P2's Break Zone might be what it chooses there: any card but {@code card}
	 * itself, whatever it is.
	 */
	private static boolean costFillsChoice(ActionAbility ability, CardData card) {
		return ability.isSpecial() || !ability.discardCosts().isEmpty() || ability.selfMillCost() > 0
				|| ability.breakZoneCosts().stream().anyMatch(c -> !card.name().equalsIgnoreCase(c.name()));
	}

	/**
	 * The Forward of P1's whose special ability {@code borrow} is to lend {@code card} (1-102H Kimahri): the dearest
	 * of those with one P2 would pay {@code borrow}'s cost for as the board stands, or {@code null} when there is none.
	 */
	private CardData specialToBorrow(ActionAbility borrow, CardData card, CardState state, int playedTurn) {
		return p1Combatants().stream().filter(t -> choiceReaches(borrow.effectText(), card, t, borrow.isSpecial()))
				.map(mw.autoAbilityTriggers::fieldCardData)
				.filter(c -> ActionResolverChoose.specialsRepointed(c, card).stream()
						.anyMatch(a -> !ActionResolverChoose.borrowsChosenSpecial(a.effectText())
								&& ActionResolver.parse(a.effectText(), card) != null
								&& !p2HoldsAbility(borrow.withEffectText(a.effectText()), card, state, playedTurn)))
				.max(Comparator.comparingInt(CardData::cost)).orElse(null);
	}

	/**
	 * Whether Haste is all P2's Forward at {@code idx} lacks to attack this turn — it came into play this turn —
	 * and P2 would then attack with it ({@link #weighAttack}).
	 */
	private boolean wouldAttackWithHaste(int idx) {
		CardData c = mw.p2ForwardCards.get(idx);
		if (c == null || !attacksToCome() || mw.p2ForwardStates.get(idx) != CardState.ACTIVE || p2ForwardCanAttack(idx)
				|| mw.barredFromAttacking(c, false) || !mw.hasAttackRemaining(mw.p2ForwardCards.get(idx))) return false;
		ForwardTarget slot = new ForwardTarget(false, idx, ForwardTarget.CardZone.FORWARD);
		return weighAttack(slot, attackingCard(slot)).hold() == null;
	}

	/**
	 * The dearest of P1's Forwards that {@code ability} can have block {@code card} (26-075C Dio) and that would break by it:
	 * without {@code card} breaking too, unless it costs no more. {@code null} for none, or with no attack of its to come.
	 */
	private CardData beatenIfItBlocks(ActionAbility ability, CardData card) {
		ForwardTarget slot = mw.findFieldSlot(card, false);
		if (slot == null || !attacksToCome() || ability.requiresDull() || !p2AttackSlots().contains(slot)) return null;
		Fighter mine = attackingFighter(slot, card);
		CardData best = null;
		for (ForwardTarget b : mw.p1BlockersAgainst(slot)) {
			CardData blocker = mw.autoAbilityTriggers.fieldCardData(b);
			if (best != null && blocker.cost() <= best.cost() || !choiceReaches(ability.effectText(), card, b, ability.isSpecial())) continue;
			boolean[] left = foreseenBattle(new Duel(slot, card, b, blocker), facing(mine, slot, b), withBlockTriggers(fighterAt(b, slot), blocker)).result();
			if (!left[1] && (left[0] || card.cost() <= blocker.cost())) best = blocker;
		}
		return best;
	}

	/**
	 * What P2 stands to win by having P1's Forward at {@code foe} block this turn: the best, over P2's attackers —
	 * {@code source} among them where it has begun its attack or there is no other — of the printed cost that takes from P1
	 * less what it takes from P2, the weaker foe first of equals. Below all of those one that is dull and stays so, or could
	 * block none of them.
	 */
	int worthOfMakingBlock(ForwardTarget foe, CardData source, boolean wakesIt) {
		CardData blocker = mw.fieldCardDataOrNull(foe);
		if (blocker == null || !wakesIt && mw.fieldSlotStateAt(foe) != CardState.ACTIVE) return Integer.MIN_VALUE;
		Set<ForwardTarget> attackers = new LinkedHashSet<>(p2AttackSlots());
		ForwardTarget own = mw.findFieldSlot(source, false);
		if (own != null && (attackers.isEmpty() || mw.gameState.getCurrentPhase() == GameState.GamePhase.ATTACK)) attackers.add(own);
		int power = mw.fieldForwardPower(true, foe.zone(), foe.idx()), best = -100_000_000 - power;
		for (ForwardTarget a : attackers) {
			if (!wakesIt && !mw.p1BlockersAgainst(a).contains(foe)) continue;
			CardData card = mw.autoAbilityTriggers.fieldCardData(a);
			boolean[] left = foreseenBattle(new Duel(a, card, foe, blocker), facing(attackingFighter(a, card), a, foe), withBlockTriggers(fighterAt(foe, a), blocker)).result();
			best = Math.max(best, 100_000 * ((left[1] ? 0 : blocker.cost()) - (left[0] ? 0 : card.cost())) - power);
		}
		return best;
	}

	/**
	 * What {@code c} is worth to P2 in its hand: nothing where it could not play it beside what it has on the field, and
	 * otherwise the more it costs the more, any that its Backups, the rest of its hand and its next draw could pay for next
	 * turn before any they could not.
	 */
	int worthInHand(CardData c) {
		if (deadCopy(c) || mw.isP2LightDarkConflict(c)) return 0;
		long backups = Arrays.stream(mw.p2BackupCards).filter(Objects::nonNull).count();
		return (c.cost() <= backups + (long) CP_PER_CARD * (mw.gameState.getP2Hand().size() + CARDS_DRAWN_A_TURN) ? 100 : 1) + c.cost();
	}

	private static final int CARDS_DRAWN_A_TURN = 2;

	/** The strongest Forward {@code ability} on {@code card} can choose that {@link #wouldAttackWithHaste}, or {@code null}. */
	private CardData hasteTaker(ActionAbility ability, CardData card) {
		boolean without = ability.requiresDull() || costSpendsSource(ability, card);
		CardData best = null;
		int bestPower = Integer.MIN_VALUE;
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
			CardData c = mw.p2ForwardCards.get(i);
			int power = mw.effectiveP2ForwardPower(i);
			if (power <= bestPower || without && c == card || !wouldAttackWithHaste(i)
					|| !choiceReaches(ability.effectText(), card, new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD), ability.isSpecial())) continue;
			best = c;
			bestPower = power;
		}
		return best;
	}

	/**
	 * Whether {@code waking}, all {@code ability} on {@code card} does, is worth its cost to P2 now: it wakes a dull Forward,
	 * or more Backups than the cards given up for it are worth in CP, with a card left in hand to spend that on.
	 */
	private boolean wakesEnough(AbilityTiming.Waking waking, ActionAbility ability, CardData card) {
		Predicate<ForwardTarget> woken = t -> mw.fieldSlotStateAt(t) == CardState.DULL && wakes(waking, t) && mw.autoAbilityTriggers.fieldCardData(t) != card;
		if (waking.forwards() && p2ForwardSlots().stream().anyMatch(woken)) return true;
		long backups = IntStream.range(0, mw.p2BackupCards.length).filter(i -> mw.p2BackupCards[i] != null)
				.mapToObj(i -> new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP)).filter(woken).count();
		return backups > ability.cpCost().size() + CP_PER_CARD * cardsGiven(ability)
				&& mw.gameState.getP2Hand().size() > ability.discardCosts().stream().mapToInt(DiscardCost::count).sum() + (ability.isSpecial() ? 1 : 0);
	}

	/** Whether {@code waking} wakes P2's card at {@code t}. */
	private boolean wakes(AbilityTiming.Waking waking, ForwardTarget t) {
		CardData c = mw.autoAbilityTriggers.fieldCardData(t);
		return c != null && (t.zone() == ForwardTarget.CardZone.BACKUP ? waking.backups() : waking.forwards())
				&& (waking.job() == null || mw.meetsJobFilterEffective(c, waking.job()))
				&& (waking.but() == null || !c.name().equalsIgnoreCase(waking.but()))
				&& (waking.element() == null || mw.effectiveElements(c).contains(waking.element()));
	}

	/** Whether P2 has an attack to come this turn with a Forward the cost of {@code ability} on {@code card} leaves it. */
	private boolean attacksAfter(ActionAbility ability, CardData card) {
		boolean without = ability.requiresDull() || costSpendsSource(ability, card);
		int dulled = ability.dullForwardCosts().stream().mapToInt(DullForwardCost::count).sum();
		return attacksToCome() && p2AttackSlots().stream().filter(t -> !without || mw.autoAbilityTriggers.fieldCardData(t) != card).count() > dulled;
	}

	private static final Pattern CASTS_A_SUMMON_OF_COST = Pattern.compile("(?i)\\bof\\s+cost\\s+(\\d+)\\s+or\\s+less\\b");
	private static final Pattern SEARCHES_FIRST = Pattern.compile("(?i)^Search\\s+for\\s+");

	/** Whether the mass dull {@code all} read ({@link AbilityTiming#DULLS_ALL}) dulls more active Forwards of P1's than of P2's. */
	private boolean dullsMoreOfP1s(Matcher all) {
		String job = all.group("job");
		int cost = job == null ? -1
				: (int) mw.fieldCards(false).stream().filter(c -> mw.meetsJobFilterEffective(c, job)).count();
		boolean keyword = all.group("keyword") != null;
		int theirs = (int) p1Combatants().stream().filter(t -> mw.fieldSlotStateAt(t) == CardState.ACTIVE
				&& (cost < 0 || costOf(t) == cost)
				&& (!keyword || Stream.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE)
						.anyMatch(k -> mw.fieldForwardTrait(true, t.zone(), t.idx(), k)))).count();
		int ours = job == null ? 0 : (int) p2ForwardSlots().stream()
				.filter(t -> mw.fieldSlotStateAt(t) == CardState.ACTIVE && costOf(t) == cost).count();
		return theirs > ours;
	}

	/** The strongest active Forward of P1's with First Strike, which could block with it, or {@code null}. */
	private CardData p1FirstStriker() {
		return p1Combatants().stream().filter(t -> mw.fieldSlotStateAt(t) == CardState.ACTIVE
						&& mw.fieldForwardTrait(true, t.zone(), t.idx(), CardData.Trait.FIRST_STRIKE))
				.max(Comparator.comparingInt(t -> mw.fieldForwardPower(true, t.zone(), t.idx())))
				.map(mw.autoAbilityTriggers::fieldCardData).orElse(null);
	}

	/**
	 * Returns true if P2 can actually start a Doublecast chain this turn: some hand Summon that
	 * (a) has a strictly cheaper Summon alongside it in hand (which would then cast free), and
	 * (b) P2 can afford right now per {@link #p2PlanPayment} — with one hand copy of
	 * {@code source}'s name reserved for the special's 《S》 discard cost and therefore not
	 * counted as a CP source.  Payment planning here is speculative (the plan lists are
	 * discarded); it prevents burning the ability when no chain could ever fire.
	 */
	private boolean p2CanStartAffordableDoublecastChain(CardData source) {
		if (mw.summonCastingBanned(false)) return false;
		List<CardData> hand = mw.gameState.getP2Hand();
		// Reserve the copy that will pay the 《S》 discard cost. Read through the shared rule rather
		// than matched on the name here: a primed Forward answers to its primer's name too, and a
		// proxy substitute (Tifa 26-076H) accepts a card of another name entirely, so a name test
		// alone called chains unaffordable that the payment would have paid for.
		int reservedIdx = p2SpecialCostPayerSlot(source);
		for (int i = 0; i < hand.size(); i++) {
			if (i == reservedIdx) continue;
			CardData starter = hand.get(i);
			if (!starter.isSummon()) continue;
			if (mw.summonCastBlocked(starter, false)) continue;
			boolean hasCheaper = false;
			for (int j = 0; j < hand.size(); j++) {
				if (j == i || j == reservedIdx) continue;
				CardData o = hand.get(j);
				if (o.isSummon() && o.cost() < starter.cost()) { hasCheaper = true; break; }
			}
			if (!hasCheaper) continue;
			List<Integer>        backups      = new ArrayList<>();
			Map<Integer, String> backupElems  = new LinkedHashMap<>();
			List<Integer>        discards     = new ArrayList<>();
			Map<Integer, String> discardElems = new LinkedHashMap<>();
			if (p2PlanPayment(starter, mw.castCostFor(starter, false), i, reservedIdx,
					backups, backupElems, discards, discardElems))
				return true;
		}
		return false;
	}

	/**
	 * Returns true if any P1 Forward (a Monster or Backup acting as one included) has effective power strictly
	 * greater than {@code card}'s current effective power — i.e. {@code card} would lose a
	 * combat with at least one P1 attacker without help.  Used to decide whether a
	 * discard-to-power-boost ability is worth activating.
	 */
	private boolean p1ThreatensCard(CardData card) {
		int sourcePower = p2EffectivePowerOf(card);
		return p1Combatants().stream().anyMatch(t -> mw.fieldForwardPower(true, t.zone(), t.idx()) > sourcePower);
	}

	/** Effective power of a P2 field card (Forward or Monster); falls back to base power. */
	private int p2EffectivePowerOf(CardData card) {
		for (int i = 0; i < mw.p2ForwardCards.size(); i++)
			if (mw.p2ForwardCards.get(i) == Priming.acting(card)) return mw.effectiveP2ForwardPower(i);
		for (int i = 0; i < mw.p2MonsterCards.size(); i++)
			if (mw.p2MonsterCards.get(i) == card) return mw.effectiveP2MonsterPower(i);
		return card.power();
	}

	/**
	 * True when P2 should hold an "Activate [self]" ability rather than use it, because the source
	 * is already active and the effect would change nothing.
	 *
	 * <p>Wasted CP was the whole cost of this before; it is a hang now. A Backup may fund its own
	 * ability by dulling for CP ({@link CpPaymentUtils#sourceCanFundOwnAbility}), so Ghido 3-131H's
	 * "《Water》: Activate Ghido." pays the 《Water》 with its own dull and is handed that same dull
	 * straight back — no net cost, an identical board, and a Main Phase that restarts and does it
	 * again forever. The ability exists to undo a dull, which is exactly why holding it while the
	 * source is active loses nothing.
	 *
	 * <p>An ability that does more and is paid for with a card (26-076H Tifa's special deals 8000 damage and may activate
	 * her) is not one of them.
	 *
	 * <p>Ghido is the only card in the corpus that can reach this state (the only Backup ability
	 * with a CP cost, no 《Dull》 cost, and an effect that re-activates its own source), but any
	 * future effect that hands its source's dull back at no net cost belongs here too.
	 */
	boolean p2ShouldHoldActivateSelf(ActionAbility ability, CardData source, CardState state) {
		if (state != CardState.ACTIVE || !effectActivatesSelf(ability.effectText(), source)) return false;
		return whatItDoes(ability).trim().equalsIgnoreCase("Activate " + source.name() + ".") || ability.oncePerTurn() || !spendsForGood(ability);
	}

	/**
	 * True when P2 should hold an ability that returns its own source to hand and plays a card from
	 * hand — Onion Knight 1-181H ("《1》《Dull》, return Onion Knight to its owner's hand: You may play
	 * 1 Card Name Onion Knight from your hand"), Onion Knight 17-044R. Used proactively that is a
	 * swap: the source's cost goes back to hand and the ability's CP is spent, so it gains only when
	 * the card it would play is dearer than both together — a 4-cost Onion Knight for 1-181H's 2 + 1.
	 *
	 * <p>Without this 1-181H played itself straight back — the only Onion Knight in hand once it had
	 * returned, and active again with Haste — and repeated that for 1 CP a time until nothing was
	 * left to pay with. The source is on the field while this is asked, so it is never the card
	 * weighed, and a second copy of it is no dearer than the first. Its other use, pulling the source
	 * out of a battle that would break it, is {@link #p2SelfBounceSave}'s and does not come here.
	 */
	boolean p2ShouldHoldSelfBounceSwap(ActionAbility ability, CardData source) {
		if (!returnsSourceToHand(ability, source)) return false;
		String play = ability.effectText().trim().replaceFirst("(?i)^you\\s+may\\s+", "");
		Function<GameContext, CardData> pick = ActionResolverHand.bestPlayableFromHand(play, 0);
		if (pick == null) return false;
		CardData best = pick.apply(mw.buildGameContext(false));
		return best == null || best.cost() <= source.cost() + ability.cpCost().size();
	}

	/**
	 * Whether {@code ability} on {@code source} plays a card out of P2's hand, and the best it could play there once
	 * {@code cp} is paid ({@link ActionResolverHand#bestPlayableFromHand}) saves P2 no more CP than the cost is worth: the
	 * Backups it dulls, the cards it discards, {@code source} where it leaves the field. Asked with the payment
	 * planned, since that may discard the very card, or not come in the Elements the play waits on (27-062L Krile
	 * (XIV)); one the field has no room for is none.
	 */
	private boolean playsTooLittle(ActionAbility ability, CardData source, AbilityCp cp) {
		if (ability.hasXCost()) return false;
		if (mw.autoAbilityTriggers.paidCpElementCount(false, cp.dulls(), cp.discards(), cp.breaks())
				< ActionResolverHand.elementsPaidToPlay(ability.effectText())) return true;
		boolean leaves = costSpendsSource(ability, source) || returnsSourceToHand(ability, source);
		List<CardData> hand = mw.gameState.getP2Hand();
		Function<GameContext, CardData> pick = ActionResolverHand.bestPlayableFromHand(whatItDoes(ability), c ->
				cp.discards().stream().anyMatch(i -> hand.get(i) == c)
				|| !mw.effectMayPlayOntoField(c, false, true)
						&& !(leaves && (c.name().equalsIgnoreCase(source.name()) || c.isBackup() && source.isBackup()
								|| c.isLightOrDark() && source.isLightOrDark())));
		if (pick == null) return false;
		CardData best = pick.apply(new GameContextImpl(mw, false, false));
		int price = cp.dulls().size() + CP_PER_CARD * (cp.discards().size() + (ability.isSpecial() ? 1 : 0)
				+ ability.discardCosts().stream().mapToInt(DiscardCost::count).sum())
				+ (!costSpendsSource(ability, source) ? 0 : source.isBackup() ? CP_PER_CARD * backupsWorth(1) : source.cost())
				+ (othersWantCrystals(source) ? ability.crystalCost() : 0);
		return best == null || best.cost() <= price;
	}

	// ── Abilities used from hand ("… if [the card] is in your hand") ─────

	/**
	 * An ability P2 could use from its hand now ({@link AutoAbilityTriggers#canActivateHandAbility}), and
	 * how it would pay the CP. {@code effect} is what the ability does, without the sentences on when it
	 * may be used and on what becomes of the card.
	 *
	 * <p>Which of them P2 uses is read off {@code effect}, anchored end to end: any other — 7-053C Zu,
	 * whose two Backups make no more CP than discarding him does — stays in hand.
	 */
	private record HandUse(CardData card, ActionAbility ability, String effect, AbilityCp cp) {

		String what() { return card.name() + "'s ability from hand"; }

		/** "Play Lightning onto the field." (24-070L) */
		boolean playsItself() { return effect.equalsIgnoreCase("Play " + card.name() + " onto the field."); }

		/** "Draw 1 card." (18-043C Thief) or "Gain 《C》." (16-047R Sherlotta): another thing in hand for this one. */
		boolean replacesItself() { return draws() || effect.equalsIgnoreCase("Gain 《C》."); }

		boolean draws() { return effect.equalsIgnoreCase("Draw 1 card."); }

		/** A chosen card removed or returned (11-021C Red Cap), or P1's Forwards all dulled (16-030L Shantotto). */
		boolean changesTheBoard() { return dullsAll() || HAND_REMOVAL.matcher(effect).matches(); }

		boolean dullsAll() { return effect.equalsIgnoreCase("Dull all the Forwards opponent controls."); }
	}

	/** One chosen card damaged, broken or returned to hand, and nothing else. */
	private static final Pattern HAND_REMOVAL = Pattern.compile("(?i)^Choose\\s+1\\s+(?:(?!you\\s+control)[^.])+\\.\\s+"
			+ "(?:Deal\\s+it\\s+(?<damage>\\d+)\\s+damage|(?<breaks>Break\\s+it)|(?<returns>Return\\s+it\\s+to\\s+its\\s+owner's\\s+hand))\\.$");

	/** The CP a card in hand is worth: what discarding it makes. */
	private static final int CP_PER_CARD = 2;

	/** The abilities P2 could use from its hand and pay for now, worth using or not. */
	private List<HandUse> handUses() {
		List<HandUse> out = new ArrayList<>();
		for (CardData card : mw.gameState.getP2Hand())
			for (ActionAbility ability : card.actionAbilities()) {
				if (!ability.whileCardInHand() || !mw.autoAbilityTriggers.canActivateHandAbility(ability, card, false)) continue;
				if (ActionResolver.parse(ability.effectText(), card) == null) continue;
				AbilityCp cp = planAbilityCp(ability, card);
				if (cp == null) continue;
				String effect = CardData.WHILE_CARD_IN_HAND_PATTERN.matcher(ability.effectText()).replaceFirst("");
				effect = ActionResolverPatterns.CAST_RFG_COST_CARD_THIS_TURN.matcher(effect).replaceFirst("").trim();
				out.add(new HandUse(card, ability, effect, cp));
			}
		return out;
	}

	private boolean activate(HandUse use) { return activate(use.ability(), use.card(), () -> {}, use.cp()); }

	/**
	 * Uses one of the hand abilities {@code kind} names, if one is worth it on the board as it stands
	 * ({@link #worthUsing}), and returns whether it did.
	 */
	private boolean tryP2HandAbility(Predicate<HandUse> kind) {
		for (HandUse use : handUses()) {
			if (!kind.test(use)) continue;
			ForwardTarget aim = HAND_REMOVAL.matcher(use.effect()).matches() ? bestTakenBy(use) : null;
			if (aim == null && !worthUsing(use)) continue;
			mw.logEntry("[P2] Uses " + use.card().name() + " from hand — " + use.effect()
					+ (aim == null ? "" : reasoning(" (at " + mw.autoAbilityTriggers.fieldCardData(aim).name() + ")")));
			boolean used;
			mw.aiAimedTarget = aim == null ? null : mw.autoAbilityTriggers.fieldCardData(aim);
			try {
				used = activate(use);
			} finally {
				mw.aiAimedTarget = null;
			}
			if (used) return true;
			logAbandonedActivation(use.card());
		}
		return false;
	}

	/**
	 * Whether {@code use}, which chooses nothing, is worth the card:
	 * <ul>
	 *   <li>playing itself, whenever it would stay on the field — with a Backup broken for the CP only for
	 *       no more cards than its printed cost is worth in discards, as its cast would;</li>
	 *   <li>a card or a Crystal in its place, only for one that could not enter P2's field — asked once
	 *       P2 has nothing left to play, and never by giving up another card for the CP. A draw leaves
	 *       the deck {@link #DECK_KEPT_AFTER_MILL_COST} cards; a Crystal wants something to spend it on;</li>
	 *   <li>dulling P1's Forwards, when P2's attacks this turn land two more points of damage for it, or
	 *       the last one.</li>
	 * </ul>
	 */
	private boolean worthUsing(HandUse use) {
		if (use.playsItself())
			return mw.autoAbilityTriggers.couldEnterField(use.card(), false)
					&& (use.cp().breaks().isEmpty() || cardsSpent(use.cp()) <= use.card().cost() / 2);
		if (use.replacesItself()) {
			if (mw.autoAbilityTriggers.couldEnterField(use.card(), false) || cardsSpent(use.cp()) > 0) return false;
			return use.draws() ? mw.gameState.getP2MainDeck().size() > DECK_KEPT_AFTER_MILL_COST : p2SpendsCrystals();
		}
		return use.dullsAll() && p2AttacksGainFromNoBlockers();
	}

	/**
	 * P1's card a hand removal is best aimed at: the one it takes that is worth the most, in printed
	 * cost, and more than {@code use} costs ({@link #priceOf}); {@code null} when it takes none worth it.
	 * One returned to hand is worth less by the CP the card makes there.
	 */
	private ForwardTarget bestTakenBy(HandUse use) {
		Matcher m = HAND_REMOVAL.matcher(use.effect());
		TargetSpec spec = m.matches() ? ActionResolver.targetSpec(use.effect(), use.card()) : null;
		if (spec == null || spec.zone() != null) return null;
		boolean returns = m.group("returns") != null;
		Removal removal = m.group("damage") != null
				? new Removal(Removal.Kind.DAMAGE, Integer.parseInt(m.group("damage"))) : new Removal(Removal.Kind.BREAK, 0);
		ForwardTarget best = null;
		int most = priceOf(use);
		for (ForwardTarget t : mw.eligibleAbilityChoiceTargets(spec, use.ability(), use.card(), false)) {
			if (!t.isP1() || stepsOut(t) || fizzles(t, use.card())) continue;
			boolean fights = mw.isFieldForward(mw.fieldCardDataOrNull(t), true);
			ForwardTarget takes = returns || !fights ? t : removalTakes(removal, t);
			if (takes == null || !fights && removal.kind() == Removal.Kind.DAMAGE) continue;
			int worth = costOf(takes) - (returns ? CP_PER_CARD : 0);
			if (worth > most) { most = worth; best = t; }
		}
		return best;
	}

	/** What {@code use} costs P2 besides the card itself: the CP it pays, and the printed cost of the field cards it gives up. */
	private int priceOf(HandUse use) {
		return priceOf(use.cp()) + removedFromField(use).stream().mapToInt(this::costOf).sum();
	}

	/** How many cards {@code use} costs P2 besides the card itself: given up for CP, or removed from its field. */
	private int cardsSpent(HandUse use) { return cardsSpent(use.cp()) + removedFromField(use).size(); }

	private List<ForwardTarget> removedFromField(HandUse use) {
		List<ForwardTarget> out = new ArrayList<>();
		for (RemoveFromGameCost rfg : use.ability().removeFromGameCosts())
			if ("FIELD".equals(rfg.zone())) out.addAll(mw.autoAbilityTriggers.cpuFieldRemovals(rfg, use.card()));
		return out;
	}

	/** Whether P2 has a card that asks for Crystals, on its field, in its hand or left in its deck. */
	private boolean p2SpendsCrystals() {
		return Stream.of(mw.p2ForwardCards, Arrays.asList(mw.p2BackupCards), mw.p2MonsterCards, mw.gameState.getP2Hand(),
						mw.gameState.getP2MainDeck())
				.flatMap(Collection::stream).filter(Objects::nonNull).anyMatch(ComputerPlayer::asksForCrystals);
	}

	private static boolean asksForCrystals(CardData c) {
		return c.altCrystalCost() > 0 || PAYS_CRYSTALS.matcher(c.textEn()).find();
	}

	/** "pay 《C》", or a 《C》 among the costs an ability is used for. */
	private static final Pattern PAYS_CRYSTALS = Pattern.compile("(?i)\\bpay\\s+(?:《[^》]*》)*《C》|《C》[^.:\\[]*:");

	/**
	 * Whether P2's attacks this turn would land two more points of damage with none of P1's Forwards
	 * able to block, or the last one P1 can take — if they are not going to land it anyway. Only before
	 * the attacks.
	 */
	private boolean p2AttacksGainFromNoBlockers() {
		if (mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2) return false;
		List<ForwardTarget> attackers = p2AttackSlots();
		Set<ForwardTarget> blockers = new HashSet<>();
		for (ForwardTarget a : attackers) blockers.addAll(mw.p1BlockersAgainst(a));
		int gained = Math.min(attackers.size(), blockers.size());
		if (gained == 0 || lethalOpener() != null) return false;
		int needed = CPUOptional.LOSING_DAMAGE - mw.gameState.getP1DamageZone().size();
		return gained >= 2 || attackers.size() >= needed && !mw.cannotLoseTheGame(true);
	}

	// ── Adding to its own Summon's damage (13-065R Rydia) ────────────────

	/** A Backup of P2's whose ability adds {@code amount} to a Summon's damage to Forwards, usable now. */
	private record SummonBoost(int slot, CardData card, ActionAbility ability, int amount) {}

	/** Every {@link SummonBoost} P2 has, save that one may still want a Summon on the Stack to choose. */
	private List<SummonBoost> summonBoosts() {
		List<SummonBoost> out = new ArrayList<>();
		for (int i = 0; i < mw.p2BackupCards.length; i++) {
			CardData card = mw.p2BackupCards[i];
			if (card == null || mw.lostAbilitiesCards.contains(card)) continue;
			for (ActionAbility ability : card.actionAbilities()) {
				int amount = ActionResolver.stackSummonDamageIncrease(ability.effectText());
				// Asked without its text, whose gate is that a Summon is on the Stack already.
				if (amount > 0 && mw.canActivateAbility(ability.withEffectText(""), mw.p2BackupFrozen[i], mw.p2BackupStates[i],
						mw.p2BackupPlayedOnTurn[i], card, false)) out.add(new SummonBoost(i, card, ability, amount));
			}
		}
		return out;
	}

	/** What P2 could add to the damage of a Summon it is putting on the Stack ({@link #boostOwnSummon}). */
	int summonDamageBoostReady() {
		return summonBoosts().stream().mapToInt(SummonBoost::amount).sum();
	}

	/** "Deal 5000 damage to all the Forwards opponent controls." — group {@code theirs} is absent when it hits both sides. */
	private static final Pattern SUMMON_HITS_ALL = Pattern.compile(
			"(?i)^Deal\\s+(?<amount>\\d+)\\s+damage\\s+to\\s+all\\s+the\\s+Forwards(?<theirs>\\s+(?:your\\s+)?opponent\\s+controls)?[.!]");

	/**
	 * P2's own Summon {@code entry} is on top of the Stack and P2 holds priority on it: adds to its
	 * damage where that takes more off P1's field than off P2's — a Forward the Summon leaves standing
	 * as it is, and breaks with what P2 can add. Returns whether it did; asked again as the Stack comes
	 * back round, for a second one.
	 */
	boolean boostOwnSummon(StackEntry entry) {
		if (entry == null || entry.isP1() || !entry.isSummon()
				|| mw.sourceDamageToForwardIsZeroedThisTurn(entry.source())) return false;
		List<SummonBoost> ready = summonBoosts();
		if (ready.isEmpty()) return false;
		Map<ForwardTarget, List<Integer>> hits = summonHits(entry);
		int added = mw.summonDmgToForwardBoostThisTurn.getOrDefault(entry.source(), 0);
		int most  = added + ready.stream().mapToInt(SummonBoost::amount).sum();
		int gain  = 0;
		CardData broken = null;
		for (Map.Entry<ForwardTarget, List<Integer>> hit : hits.entrySet()) {
			ForwardTarget t = hit.getKey();
			int damage = hit.getValue().stream().mapToInt(Integer::intValue).sum(), times = hit.getValue().size();
			CardData card = mw.autoAbilityTriggers.fieldCardData(t);
			if (card == null || mw.effectiveCardHasTrait(card, t.isP1(), CardData.Trait.CANNOT_BE_BROKEN)
					|| mw.fieldForwardBreakableBy(t.isP1(), t.zone(), t.idx(), damage + times * added)
					|| !mw.fieldForwardBreakableBy(t.isP1(), t.zone(), t.idx(), damage + times * most)) continue;
			gain += t.isP1() ? card.cost() : -card.cost();
			if (t.isP1() && (broken == null || card.cost() > broken.cost())) broken = card;
		}
		if (broken == null || gain <= 0) return false;
		for (SummonBoost boost : ready) {
			AbilityCp cp = planAbilityCp(boost.ability(), boost.card());
			if (cp == null || !worth(gain, stakeOf(cp))) continue;
			mw.logEntry("[P2] Activates ability: " + boost.card().name() + " — " + boost.ability().effectText()
					+ reasoning(" (" + entry.source().name() + " then breaks " + broken.name() + ")"));
			if (activate(boost.ability(), boost.card(),
					mw.abilityCostDull(new ForwardTarget(false, boost.slot(), ForwardTarget.CardZone.BACKUP)), cp)) return true;
			logAbandonedActivation(boost.card());
		}
		return false;
	}

	/**
	 * The Forwards P2's Summon {@code entry} is going to damage and by how much, one amount per hit, on
	 * the card that takes each ({@link #takerOf}). Empty when it deals none, or none that can be read.
	 */
	private Map<ForwardTarget, List<Integer>> summonHits(StackEntry entry) {
		Map<ForwardTarget, List<Integer>> hits = new LinkedHashMap<>();
		String text = mw.resolvingEffectText(entry);
		if (text == null) return hits;
		Matcher all = SUMMON_HITS_ALL.matcher(text.trim());
		if (all.find()) {
			int amount = Integer.parseInt(all.group("amount"));
			for (boolean side : all.group("theirs") != null ? new boolean[] {true} : new boolean[] {true, false})
				for (int i = 0; i < (side ? mw.p1ForwardCards : mw.p2ForwardCards).size(); i++)
					hits.computeIfAbsent(takerOf(new ForwardTarget(side, i, ForwardTarget.CardZone.FORWARD)),
							k -> new ArrayList<>()).add(amount);
			return hits;
		}
		List<ForwardTarget> targets = mw.liveTargets(entry, false);
		if (targets == null) return hits;
		// The declared option's own words, where the Summon is a menu.
		List<String> declared = mw.declaredSelectActions.get(entry);
		if (declared != null && declared.size() != 1) return hits;
		int amount = ActionResolver.chooseTargetDamageAmount(declared != null ? declared.get(0) : text);
		List<Integer> shares = mw.stackDivisions.get(entry);
		if (shares != null && shares.size() != targets.size()) return hits;
		if (amount <= 0 && shares == null) return hits;
		for (int i = 0; i < targets.size(); i++) {
			ForwardTarget on = takerOf(targets.get(i));
			if (on.zone() == ForwardTarget.CardZone.BREAK_ZONE) continue;
			hits.computeIfAbsent(on, k -> new ArrayList<>()).add(shares != null ? shares.get(i) : amount);
		}
		return hits;
	}

	/**
	 * P1 has put {@code entry} on the Stack and P2 holds priority on it: responds if anything is
	 * worth responding with ({@link #playInWindow}). Returns {@code true} when P2 did — a response on
	 * the Stack is then on top of {@code entry} and resolving ahead of it, and P2 is asked again when
	 * the Stack comes back round to the entry.
	 */
	boolean respondToStack(StackEntry entry) {
		return playInWindow(PriorityWindow.STACK_RESPONSE, entry);
	}

	/**
	 * Saves a Forward {@code entry} would take off the field ({@link #threatTo}) by having it leave first with its own ability
	 * ({@link #p2SelfBounceSave}). Only the choices {@code entry} has already made are weighed, read
	 * through {@link MainWindow#liveTargets} so a target that has since moved is still recognised.
	 */
	private boolean saveFromStackEntry(StackEntry entry) {
		List<ForwardTarget> targets = mw.liveTargets(entry, false);
		String text = mw.resolvingEffectText(entry);
		if (targets == null || text == null) return false;
		for (ForwardTarget t : targets) {
			if (t.isP1() || t.zone() != ForwardTarget.CardZone.FORWARD) continue;
			if (threatTo(text, t, targets) != null && p2SelfBounceSave(t)) return true;
		}
		return false;
	}

	// ── Readying: "Choose 1 Forward. Activate it." ────────────────────────
	//
	// Activating an active Forward does nothing, so a readying is worth its use only where a dull
	// Forward of P2's needs it: to attack in Main Phase 1 (readyAnAttacker), to block on P1's turn
	// (readyABlockerAsTurnEnds as P2's turn ends, readyABlocker during it), and to slip out of a
	// choice of P1's that takes dull Forwards (dodgesFor). 17-138S Rosa's other option, +1000 power,
	// is a combat trick (addFieldAbilityTricks).

	/**
	 * "Choose 1 Forward[ you control]. Activate it.", read end to end, with any "You can only use this
	 * ability …" sentence the effect carries behind it (21-104C Sage). One Forward or several (1-200S
	 * Baralai), of any kind (12-050C Dancer's "1 Wind Forward"); not a choice a Backup or a Monster may take. The
	 * power some give it with that (24-037R Ashe) is no use of its own.
	 */
	private static final Pattern READIES_CHOSEN_FORWARD = Pattern.compile(
			"(?i)^choose\\s+(?:up\\s+to\\s+)?\\d+\\s+(?:(?!Backup|Character|Monster)[^.])*?\\bForwards?\\b(?:(?!Backup|Character|Monster)[^.])*\\.\\s+activate\\s+(?:it|them)"
			+ "(?:\\.|(?:\\.|\\s+and)\\s+(?:it\\s+gains|they\\s+gain)\\s+\\+\\d+\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\.)"
			+ "(?:\\s*you\\s+can\\s+only\\s+use\\s+this\\s+ability\\b[^.]*\\.)*\\s*$");

	/**
	 * The text whose choice readies a Forward: an ability's whole effect (21-104C Sage), or an option
	 * of a menu that may be declared alone (17-138S Rosa), with that option as {@code declare}. One that chooses
	 * nothing but wakes P2's whole field, or a part of it (28-044H Edward), has that as {@code all}.
	 */
	private record Readying(String text, List<String> declare, AbilityTiming.Waking all) {}

	/** What {@code ability} on {@code source} readies with, or {@code null} when it readies nothing. */
	private static Readying readyingOf(ActionAbility ability, CardData source) {
		String text = ability.effectText();
		if (text == null) return null;
		if (READIES_CHOSEN_FORWARD.matcher(text.trim()).matches()) return new Readying(text, null, null);
		AbilityTiming.Waking all = AbilityTiming.wakesAll(text);
		if (all != null) return new Readying(text, null, all);
		for (String option : ActionResolverChoose.singleOptionMenuOptions(text, source))
			if (READIES_CHOSEN_FORWARD.matcher(option.trim()).matches()) return new Readying(option, List.of(option), null);
		return null;
	}

	/**
	 * Whether {@code ability} only readies or boosts a Forward: a readying on its own
	 * ({@link #readyingOf}), or a menu every option of which readies or is a combat trick (17-138S
	 * Rosa). The readying below and the combat tricks choose when it is used, never the Main Phase
	 * sweep ({@link #tryP2UseAbility}).
	 */
	static boolean readiesOrBoostsOnly(ActionAbility ability, CardData source) {
		String text = ability.effectText();
		if (text == null) return false;
		if (READIES_CHOSEN_FORWARD.matcher(text.trim()).matches()) return true;
		List<String> options = ActionResolverChoose.singleOptionMenuOptions(text, source);
		if (options.isEmpty()) return false;
		for (String option : options)
			if (!READIES_CHOSEN_FORWARD.matcher(option.trim()).matches() && CombatTrick.of(option) == null) return false;
		return true;
	}

	/**
	 * A readying P2 could play now, aimed at one of its dull Forwards: what it is, the card it is on, the
	 * cards and the CP it costs, what it puts at {@code stake} ({@link #stakeOf(ActionAbility, CardData, AbilityCp)}), and the play,
	 * which answers {@code false} when the payment abandoned it.
	 */
	private record ReadyPlay(String what, CardData source, int cards, int cost, int stake, BooleanSupplier play) {}

	/**
	 * The readyings P2 could play now whose choice reaches its Forward at {@code target}, cheapest
	 * first: fewest cards, then least CP. None that dulls a Forward or Monster of P2's to pay,
	 * which would rest one Character to ready another, unless it readies two (21-107R Mihli). One that breaks a Backup for the CP is here only when
	 * nothing less pays for it, and it is the caller's to say whether the attack, the block or the dodge
	 * is worth its {@code stake}.
	 */
	private List<ReadyPlay> availableReadies(ForwardTarget target) {
		List<ReadyPlay> out = new ArrayList<>();
		CardData forward = mw.autoAbilityTriggers.fieldCardData(target);
		if (forward == null) return out;
		forEachFieldAbility((slot, card, ability) -> {
			Readying r = readyingOf(ability, card);
			if (r == null) return;
			if (ability.requiresDull() && slot.zone() != ForwardTarget.CardZone.BACKUP && !readiesSeveral(r, ability, card)) return;
			if (ActionResolver.parse(ability.effectText(), card) == null) return;
			if (r.all() != null ? !wakes(r.all(), target) : !choiceReaches(r.text(), card, target, ability.isSpecial())) return;
			AbilityCp cp = planAbilityCp(ability, card);
			if (cp == null) return;
			int stake = stakeOf(ability, card, cp);
			if (stake < 0) return;
			out.add(new ReadyPlay(card.name() + "'s ability", card, cardsSpent(cp) + cardsGiven(ability), ability.cpCost().size(), stake, () -> {
				mw.aiAimedTarget = forward;
				mw.aiDeclaredActions = r.declare();
				try {
					return activate(ability, card, mw.abilityCostDull(slot), cp);
				} finally {
					mw.aiAimedTarget = null;
					mw.aiDeclaredActions = null;
				}
			}));
		});
		out.sort(Comparator.comparingInt(ReadyPlay::cards).thenComparingInt(ReadyPlay::cost));
		return out;
	}

	/** "Choose 2 Forwards other than Mihli …": group {@code n}. */
	private static final Pattern CHOOSES_N = Pattern.compile("(?i)^choose\\s+(?:up\\s+to\\s+)?(?<n>\\d+)\\b");

	/** Whether {@code r}, by {@code ability} of {@code card}'s, would ready two dull Forwards of P2's or more. */
	private boolean readiesSeveral(Readying r, ActionAbility ability, CardData card) {
		Matcher m = CHOOSES_N.matcher(r.text().trim());
		return r.all() == null && m.find() && Integer.parseInt(m.group("n")) > 1 && p2ForwardSlots().stream().filter(t -> mw.fieldCardDataOrNull(t) != card
				&& mw.fieldSlotStateAt(t) == CardState.DULL && choiceReaches(r.text(), card, t, ability.isSpecial())).count() > 1;
	}

	/** Plays the first of {@code plays} its payment does not abandon, on {@code forward}; returns whether one went on the Stack. */
	private boolean playReady(List<ReadyPlay> plays, CardData forward, String why) {
		for (ReadyPlay rp : plays) {
			mw.logEntry("[P2] " + rp.what() + " readies " + forward.name() + reasoning(" " + why));
			if (rp.play().getAsBoolean()) return true;
			logAbandonedActivation(rp.source());
		}
		return false;
	}

	/**
	 * In Main Phase 1 or Attack Preparation, readies a dull Forward of P2's that would then attack, and
	 * returns whether it did. One an effect dulled, or that came into play dull, with an attack left,
	 * attacks once readied when {@link #weighAttack} would send it as an active one — into a battle it
	 * comes out of well, or for damage no block takes — and P2 would not keep it home
	 * ({@link #keptToBlock}). The strongest such Forward is readied. A Backup breaks to pay for it only where
	 * the attack wins the game.
	 */
	boolean readyAnAttacker() {
		ForwardTarget best = null;
		List<ReadyPlay> bestPlays = List.of();
		int bestPower = Integer.MIN_VALUE;
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
			if (mw.p2ForwardCards.get(i) == null || mw.p2ForwardStates.get(i) != CardState.DULL
					|| !p2ForwardCouldAttackOnceActive(i)) continue;
			int power = mw.effectiveP2ForwardPower(i);
			if (power <= bestPower) continue;
			ForwardTarget slot = new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD);
			List<ReadyPlay> plays = availableReadies(slot).stream()
					.filter(rp -> rp.stake() == 0 || lethalOpener() == null && lethalOpener(slot) != null).toList();
			if (plays.isEmpty()) continue;
			CardData card = attackingCard(slot);
			boolean wins = plays.get(0).stake() > 0;
			if (!wins && weighAttack(slot, card).hold() != null) continue;
			if (!wins && !p2MustAttackWith(mw.autoAbilityTriggers.fieldCardData(slot), card) && keptToBlock(List.of(slot)) != null) continue;
			best = slot;
			bestPlays = plays;
			bestPower = power;
		}
		return best != null && playReady(bestPlays, mw.p2ForwardCards.get(best.idx()), "so it can attack");
	}

	/**
	 * As P2's Main Phase 2 ends, readies one of its dull Forwards to block on P1's turn — a readying
	 * kept all turn for an attack or a dodge, about to go unused — and returns whether it did. The
	 * strongest Forward that could block is readied, by a readying that discards nothing and, unless
	 * P1 has a Forward to block, spends no CP. A Backup breaks to pay for it only where P1 would otherwise
	 * force lethal ({@link #p1ForcesLethalNextTurn}) and that block stops it.
	 *
	 * <p>Kept instead while P1 could choose a dull Forward before P2's turn is out
	 * ({@link #p1CouldChooseADullForward}): it then answers that choice, readying the Forward chosen
	 * out of its reach ({@link #dodgesFor}). A choice P1 can make only on its own turn is no reason to
	 * keep it: the Forward readied now is already out of that choice's reach, and the readying is
	 * back for P1's turn.
	 */
	boolean readyABlockerAsTurnEnds() {
		ForwardTarget best = null;
		List<ReadyPlay> bestPlays = List.of();
		int bestPower = Integer.MIN_VALUE;
		boolean p1HasForward = p1HasAnyForward(), losing = p1ForcesLethalNextTurn(List.of());
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) {
			CardData f = mw.p2ForwardCards.get(i);
			if (f == null || mw.p2ForwardStates.get(i) != CardState.DULL || !p2ForwardCouldBlockOnceActive(f)) continue;
			int power = mw.effectiveP2ForwardPower(i);
			if (power <= bestPower) continue;
			List<ReadyPlay> plays = availableReadies(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD)).stream()
					.filter(rp -> rp.stake() == 0 ? rp.cards() == 0 && (rp.cost() == 0 || p1HasForward)
							: losing && !p1ForcesLethalNextTurn(List.of(), f, 0)).toList();
			if (plays.isEmpty()) continue;
			best = new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD);
			bestPlays = plays;
			bestPower = power;
		}
		if (best == null) return false;
		if (p1CouldChooseADullForward()) {
			explain("[P2] Keeps " + bestPlays.get(0).what() + ": you could choose a dull Forward before the turn ends");
			return false;
		}
		return playReady(bestPlays, mw.p2ForwardCards.get(best.idx()), "so it can block on your turn");
	}

	/** Whether nothing that outlasts this turn stops P2's Forward {@code f} from blocking. */
	private boolean p2ForwardCouldBlockOnceActive(CardData f) {
		return !mw.stillPrints(f, CardData::cannotBlockAtAll) && !mw.stillPrints(f, CardData::cannotAttackOrBlock) && !mw.p2CannotBlockPersistent.contains(f)
				&& !mw.isFieldAbilityCannotAttackOrBlock(f, false);
	}

	/**
	 * On P1's turn, once it declares {@code attacker} and no active Forward of P2's blocks it well:
	 * readies a dull Forward that would — one that survives the battle or trades with the attacker,
	 * the blocks {@link #chooseBlocker} takes, or any where the damage would lose P2 the game and nothing
	 * else can block — and plans the block with it ({@link #plannedBlock}).
	 * The strongest such Forward is readied. Returns whether it was. A Backup breaks to pay for it only where
	 * the block wins P2 more than that costs, or nothing else stops the damage that loses it the game.
	 */
	private boolean readyABlocker(ForwardTarget attacker, CardData attackerCard) {
		boolean losing = !mw.cannotLoseTheGame(false)
				&& mw.gameState.getP2DamageZone().size() + 1 >= CPUOptional.LOSING_DAMAGE && blockCandidates(attacker).isEmpty();
		ForwardTarget best = null;
		List<ReadyPlay> bestPlays = List.of();
		int bestPower = Integer.MIN_VALUE;
		for (ForwardTarget f : blockCandidates(attacker, true)) {
			if (f.zone() != ForwardTarget.CardZone.FORWARD || mw.p2ForwardStates.get(f.idx()) != CardState.DULL) continue;
			Fighter mine = fighterAt(f, attacker);
			boolean[] fought = battle(mine, fighterAt(attacker, f));
			if (!fought[0] && fought[1] && !losing) continue;
			if (mine.power() <= bestPower) continue;
			int gain = (fought[1] ? 0 : costOf(attacker)) - (fought[0] ? 0 : costOf(f));
			List<ReadyPlay> plays = availableReadies(f).stream().filter(rp -> losing || worth(gain, rp.stake())).toList();
			if (plays.isEmpty()) continue;
			best = f;
			bestPlays = plays;
			bestPower = mine.power();
		}
		if (best == null) return false;
		CardData blocker = mw.p2ForwardCards.get(best.idx());
		if (!playReady(bestPlays, blocker, "so it can block " + attackerCard.name())) return false;
		plannedBlock = new PlannedBlock(blocker, attackerCard);
		return true;
	}

	/**
	 * The readyings that take P2's Forward at {@code t} out of the reach of P1's {@code entry}: the
	 * entry chose it as a dull Forward, and active it is no longer one the entry could have chosen,
	 * so the entry passes it by (rule 11.11.2, {@link MainWindow#chosenStateCondition}).
	 */
	private List<ResponsePlay> dodgesFor(StackEntry entry, ForwardTarget t) {
		if (t.zone() != ForwardTarget.CardZone.FORWARD || mw.fieldSlotStateAt(t) != CardState.DULL
				|| !"dull".equals(mw.chosenStateCondition(entry))) return List.of();
		CardData forward = mw.autoAbilityTriggers.fieldCardData(t);
		List<ResponsePlay> out = new ArrayList<>();
		for (ReadyPlay rp : availableReadies(t)) {
			if (!worth(forward.cost(), rp.stake())) continue;
			out.add(new ResponsePlay("readies " + forward.name() + " with " + rp.what() + reasoning(" out of its reach"),
					rp.cards(), rp.cost(), () -> {
						if (!rp.play().getAsBoolean()) logAbandonedActivation(rp.source());
					}));
		}
		return out;
	}

	/**
	 * Whether P1 could choose one of P2's dull Forwards before P2's turn is out, as far as P2 can see
	 * ({@link #knownP1Tricks}'s reading): a Summon P1 has revealed in hand, or an action ability on its
	 * field, whose choice takes a dull Forward P2 controls, and that P1 could pay for.
	 */
	private boolean p1CouldChooseADullForward() {
		int hand = mw.gameState.getP1Hand().size();
		if (!mw.p1CastLimitReached() && !mw.summonCastingBanned(true))
			for (CardData c : mw.shownInHand(true)) {
				if (!c.isSummon() || mw.summonCastBlocked(c, true) || !mw.castRestrictionMet(c, true)) continue;
				if (choosesADullForwardOfP2s(c.summonEffect(), c) && p1CouldPay(mw.castCostFor(c, true), hand - 1)) return true;
			}
		boolean[] found = { false };
		forEachFieldAbility(true, (slot, card, ability) -> {
			if (!found[0] && choosesADullForwardOfP2s(ability.effectText(), card) && p1CouldPay(ability.cpCost().size(), hand))
				found[0] = true;
		});
		return found[0];
	}

	/** Whether {@code text}'s choice, made for P1's {@code source}, takes a dull Forward P2 controls. */
	static boolean choosesADullForwardOfP2s(String text, CardData source) {
		TargetSpec spec = text == null ? null : ActionResolver.targetSpec(text, source);
		return spec != null && spec.zone() == null && spec.inclForwards() && !spec.selfOnly()
				&& "dull".equalsIgnoreCase(spec.condition());
	}

	// ── Stack responses (cpu-decisions.md OT 7) ──────────────────────────

	/** What a P1 entry would do to one of P2's Characters it has chosen. */
	private enum Threat { BREAK, DAMAGE, REMOVE, POWER_LOSS }

	/** "… remove it/them from the game." / "… put it/them into the Break Zone." — gone either way. */
	private static final Pattern REMOVES_CHOSEN = Pattern.compile(
			"(?i)\\b(?:remove\\s+(?:it|them)\\s+from\\s+the\\s+game|put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone)\\b");
	/** "… it loses N power" / "they lose N power" — to 0 or less, and it is put into the Break Zone. */
	private static final Pattern LOSES_POWER_CHOSEN = Pattern.compile("(?i)\\b(?:it\\s+loses|they\\s+lose)\\s+(\\d+)\\s+power\\b");

	/**
	 * What P1's entry, reading {@code text}, would do to P2 by the Character at {@code t}, one of the
	 * {@code chosen} — break it, deal it lethal damage, remove it, take its power to 0 — or {@code null}
	 * when it would leave P2's on the field. Read narrowly: an effect it cannot read is taken to spare the
	 * Character, so nothing is paid for on a guess. A break or damage aimed at a Forward that cannot be broken
	 * threatens nothing. Damage is judged on the P2 Forward that takes it ({@link #takerOf}), with all
	 * the {@code chosen} deal it — which one of P1's own, covered by 22-037R Alexander, can too.
	 */
	private Threat threatTo(String text, ForwardTarget t, List<ForwardTarget> chosen) {
		if (t.zone() == ForwardTarget.CardZone.BREAK_ZONE) return null;
		if (t.isP1()) return damageThreatens(text, t, chosen) ? Threat.DAMAGE : null;
		boolean unbreakable = mw.fieldForwardTrait(false, t.zone(), t.idx(), CardData.Trait.CANNOT_BE_BROKEN);
		if (REMOVES_CHOSEN.matcher(text).find()) return Threat.REMOVE;
		Matcher loses = LOSES_POWER_CHOSEN.matcher(text);
		if (loses.find() && t.zone() != ForwardTarget.CardZone.BACKUP
				&& mw.fieldForwardBreakableBy(false, t.zone(), t.idx(), Integer.parseInt(loses.group(1)))) return Threat.POWER_LOSS;
		if (!unbreakable && BREAKS_CHOSEN.matcher(text).find()) return Threat.BREAK;
		if (t.zone() != ForwardTarget.CardZone.BACKUP && damageThreatens(text, t, chosen)) return Threat.DAMAGE;
		return null;
	}

	private static final Pattern CHOOSES = Pattern.compile("(?i)\\bchooses?\\b");

	/** A response P2 could make now: what it is, what it does, how many cards it spends, and the play. */
	private record ResponsePlay(String what, int discards, int cost, Runnable play) {}

	/**
	 * A Character of P2's that P1's entry is about to cost it: the one the entry {@code chose} — {@code null}
	 * for a sweep, which chooses none — the one it lands {@code on}, and what it does there: {@code hits}
	 * of {@code amount} each, for damage, or {@code amount} of power lost. A {@code null} threat is harm
	 * short of losing the card.
	 */
	private record Endangered(ForwardTarget chose, ForwardTarget on, Threat threat, int amount, int hits) {}

	/** The Characters {@code entry}, reading {@code text}, is about to cost P2: by its choice of {@code targets}, or by a sweep. */
	private List<Endangered> endangeredBy(String text, List<ForwardTarget> targets) {
		List<Endangered> out = new ArrayList<>();
		for (ForwardTarget t : targets) {
			Threat threat = threatTo(text, t, targets);
			if (threat == null) continue;
			ForwardTarget on = threat == Threat.DAMAGE ? takerOf(t) : t;
			Matcher m = (threat == Threat.POWER_LOSS ? LOSES_POWER_CHOSEN : DAMAGES_CHOSEN).matcher(text);
			int amount = (threat == Threat.DAMAGE || threat == Threat.POWER_LOSS) && m.find() ? Integer.parseInt(m.group(1)) : 0;
			out.add(new Endangered(t, on, threat, amount, (int) targets.stream().filter(o -> takerOf(o).equals(on)).count()));
		}
		Matcher all = SUMMON_HITS_ALL.matcher(text.trim());
		if (targets.isEmpty() && all.find()) {
			int amount = Integer.parseInt(all.group("amount"));
			Map<ForwardTarget, Integer> hits = new LinkedHashMap<>();
			for (int i = 0; i < mw.p2ForwardCards.size(); i++)
				hits.merge(takerOf(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD)), 1, Integer::sum);
			hits.forEach((on, n) -> {
				if (!on.isP1() && !unbreakable(on) && mw.fieldForwardBreakableBy(false, on.zone(), on.idx(), amount * n))
					out.add(new Endangered(null, on, Threat.DAMAGE, amount, n));
			});
		}
		return out;
	}

	/**
	 * Answers P1's Stack {@code entry} (decision 7), and returns whether P2 did — after the
	 * self-bounce save, which it keeps. Only the choices the entry has already made are weighed
	 * ({@link MainWindow#liveTargets}):
	 * <ul>
	 *   <li>an entry that would break or remove one of P2's Characters — the one it chose, or the one that
	 *       takes that one's damage ({@link #takerOf}) — is <b>cancelled</b> — a Summon,
	 *       ability or Back Attack arrival whose cancel takes it ({@link ActionResolver#stackCancelFilter})
	 *       — or the Character is <b>shielded</b> — by a trick that stops the damage or outgrows it
	 *       ({@link #shieldsFor}), one that turns it onto a Forward of P1's ({@link #turnsFor}) or moves it onto
	 *       another of P2's ({@link #movesFor}), one that makes it 0 ({@link #zeroesFor}), one that points the
	 *       entry at something else ({@link #redirectsFor}), or an ability
	 *       that protects it, taking it out of the entry's reach among them ({@link #protectionsFor}) —
	 *       whichever is cheapest. A sweep of P2's Forwards, which chooses none, is answered the same way. Where nothing
	 *       saves the Character, its own ability that puts it into the Break Zone is used first ({@link #lastUse});</li>
	 *   <li>an entry that buffs one of P1's Forwards ({@link CombatTrick}) is answered by <b>breaking
	 *       that Forward</b> with a removal that breaks it outright now ({@link #availableRemoval}).</li>
	 * </ul>
	 * It may discard to pay: the response saves or breaks a card. Ahead of them all, one that would deal P2 its
	 * last point of damage ({@link #staysInTheGame}).
	 */
	private boolean answerStackEntry(StackEntry entry) {
		if (entry == null || !entry.isP1()) return false;
		String text = mw.resolvingEffectText(entry);
		List<ForwardTarget> targets = mw.liveTargets(entry, false);
		if (text == null) return false;
		if (targets == null) {
			// A choice still to be made cannot be weighed; an effect with none to make has no target.
			if (CHOOSES.matcher(text).find()) return false;
			targets = List.of();
		}
		String source = entry.source().name();

		if (staysInTheGame(entry, text, targets)) return true;
		List<Endangered> endangered = endangeredBy(text, targets);
		boolean zeroed = mw.sourceDamageIsZeroedThisTurn(entry.source()), bySummon = mw.choosesAsSummon(entry);
		endangered.removeIf(e -> e.threat() == Threat.DAMAGE && (zeroed || shieldedAlready(e, text, bySummon)));
		boolean threatens = !endangered.isEmpty();
		if (threatens) {
			ResponsePlay best = cheapestSave(entry, text, targets, endangered);
			if (best == null) best = lastUse(entry, text, targets, endangered);
			if (best != null) {
				mw.logEntry("[P2] Answers " + source + " — " + best.what());
				best.play().run();
				return true;
			}
		}
		// Harm short of that — damage it survives, a freeze — is dodged when dodging costs nothing.
		if (!threatens && ActionResolver.chooseEffectHarmsTarget(text))
			for (ForwardTarget t : targets) {
				if (t.isP1()) continue;
				List<ResponsePlay> dodges = new ArrayList<>(dodgesFor(entry, t));
				dodges.addAll(protectionsFor(entry, List.of(new Endangered(t, t, null, 0, 0))));
				for (ResponsePlay dodge : dodges) {
					if (dodge.discards() > 0 || dodge.cost() > 0) continue;
					mw.logEntry("[P2] Answers " + source + " — " + dodge.what());
					dodge.play().run();
					return true;
				}
			}

		if (CombatTrick.of(text) != null) {
			for (ForwardTarget t : targets) {
				if (!t.isP1() || !mw.isFieldForward(mw.fieldCardDataOrNull(t), true)) continue;
				List<RemovalPlay> plays = availableRemoval(t);
				if (plays.isEmpty()) continue;
				CardData buffed = mw.autoAbilityTriggers.fieldCardData(t);
				mw.logEntry("[P2] Answers " + source + " — " + plays.get(0).what()
						+ reasoning(" breaks " + buffed.name() + " before the buff lands"));
				mw.aiAimedTarget = buffed;
				plays.get(0).play().run();
				return true;
			}
		}
		return false;
	}

	private static final Pattern UNREDUCED = Pattern.compile("(?i)\\bdamage\\s+cannot\\s+be\\s+reduced\\b");

	/**
	 * Whether what stands on the Character in danger ({@code e}) for this turn keeps the damage an entry reading {@code text} deals it from breaking
	 * it: the shield P2 answered that entry with, when it is asked again.
	 */
	private boolean shieldedAlready(Endangered e, String text, boolean bySummon) {
		ForwardTarget on = e.on();
		CardData card = mw.fieldCardDataOrNull(on);
		if (card == null || on.isP1()) return false;
		if (mw.damageResolver.takesNoEffectDamage(on, bySummon)) return true;
		if (mw.turn(false).dmgReductionDisabled || UNREDUCED.matcher(text).find()) return false;
		if (mw.allIncomingDmgZeroThisTurnSet.contains(card)) return true;
		boolean next = Stream.of(mw.nextIncomingDmgZeroSet, mw.nextOppEffectDmgZeroSet, mw.nextEffectDmgZeroSet).anyMatch(set -> set.contains(card));
		int less = mw.nextIncomingDmgReduceMap.getOrDefault(card, 0) + mw.nextAbilityDmgReduceMap.getOrDefault(card, 0);
		return (next || less > 0) && outlasts(on, e.amount() * (e.hits() - (next ? 1 : 0)) - Math.min(less, e.amount()), 0);
	}

	/** The cheapest play P2 has now that keeps a Character {@code entry}, aimed at {@code targets}, has in danger on the field, or {@code null}. */
	private ResponsePlay cheapestSave(StackEntry entry, String text, List<ForwardTarget> targets, List<Endangered> endangered) {
		List<ForwardTarget> inDanger = endangered.stream().map(Endangered::on).distinct().toList();
		List<ResponsePlay> saves = new ArrayList<>(cancelsFor(entry, own -> inDanger.stream()
				.filter(t -> mw.fieldCardDataOrNull(t) != own).mapToInt(this::costOf).sum()));
		for (Endangered e : endangered) {
			saves.addAll(shieldsFor(e));
			if (e.threat() == Threat.DAMAGE && e.chose() != null) saves.addAll(turnsFor(e.on(), text));
			if (e.threat() == Threat.DAMAGE) saves.addAll(movesFor(e, entry, endangered, targets));
			if (e.chose() != null && !e.chose().isP1()) {
				saves.addAll(dodgesFor(entry, e.chose()));
				saves.addAll(redirectsFor(entry, text, e));
			}
		}
		saves.addAll(protectionsFor(entry, endangered));
		saves.addAll(zeroesFor(entry, endangered.stream().filter(e -> e.threat() == Threat.DAMAGE)
				.map(Endangered::on).distinct().mapToInt(this::costOf).sum()));
		return saves.stream().min(Comparator.comparingInt(ResponsePlay::discards).thenComparingInt(ResponsePlay::cost)).orElse(null);
	}

	/**
	 * P2's cards that the P1 entry being answered, or the battle under way, takes whatever P2 does, while it weighs a
	 * {@link #bestLastUse} of one: given up or dulled as a cost, they cost it nothing, and what helps only them is wasted.
	 */
	private Set<CardData> beyondSaving = Set.of();

	/** The damage the card {@link #beyondSaving} deals its foe where it stays in the battle under way, or 0. */
	private int damageByStaying = 0;

	/** What a {@link #lastUse} wins P2 beyond the rest of its cost, in CP, and the card it is aimed at ({@code null}: whichever its choice takes by itself). */
	private record LastUse(double gain, CardData aim) {}

	/** A {@link LastUse} P2 could make now: of which ability of which card, and what it is paid with. */
	private record FinalUse(ForwardTarget slot, CardData card, ActionAbility ability, AbilityCp cp, LastUse use) {
		boolean givesItUp() { return costSpendsSource(ability, card); }
	}

	/**
	 * The use P2 makes of a Character that {@code entry} takes and nothing saves, or {@code null}: an ability of its
	 * own, since it is lost either way (30-126S Cid Garlond gives another Forward +3000 power). One that saves another
	 * Character the entry takes comes first, the dearest it can, and then the {@link #bestLastUse}. Only a card that is
	 * {@link #surelyLost} is used so.
	 */
	private ResponsePlay lastUse(StackEntry entry, String text, List<ForwardTarget> targets, List<Endangered> endangered) {
		Set<ForwardTarget> lost = endangered.stream().filter(e -> surelyLost(e, text)).map(Endangered::on).collect(Collectors.toSet());
		if (lost.isEmpty()) return null;
		beyondSaving = lost.stream().map(mw::fieldCardDataOrNull).filter(Objects::nonNull).collect(Collectors.toSet());
		try {
			ResponsePlay save = cheapestSave(entry, text, targets,
					endangered.stream().sorted(Comparator.comparingInt((Endangered e) -> costOf(e.on())).reversed()).toList());
			if (save != null) return save;
			FinalUse last = bestLastUse(lost, 0);
			return last == null ? null : new ResponsePlay("uses " + last.card().name() + "'s ability" + reasoning(" before " + last.card().name() + " is lost"),
					0, 0, () -> make(last));
		} finally {
			beyondSaving = Set.of();
		}
	}

	/**
	 * The ability that does P2 the most good ({@link #lastUseOf}) among those of its Characters {@code lost}, which are
	 * {@link #beyondSaving}, or {@code null}: one that takes its card off the field to pay, where it does more than the
	 * {@code forgone} P2 has of the card if it stays, or one that gives up nothing but the card's 《Dull》 and CP (1-084H
	 * Y'shtola). The second leaves the card there, so it comes before giving the card up, unless that takes the same 《Dull》.
	 */
	private FinalUse bestLastUse(Set<ForwardTarget> lost, double forgone) {
		List<FinalUse> uses = new ArrayList<>();
		forEachFieldAbility((slot, card, ability) -> {
			if (!lost.contains(slot)) return;
			boolean givesItUp = costSpendsSource(ability, card);
			if (!givesItUp && (!ability.requiresDull() || !ability.dullForwardCosts().isEmpty())) return;
			AbilityCp cp = planAbilityCp(ability, card);
			if (cp == null || !givesItUp && (cardsSpent(cp) > 0 || stakeOf(ability, card, cp) != 0)) return;
			LastUse use = lastUseOf(ability, card, cp, slot, lost);
			if (use != null && use.gain() > (givesItUp ? forgone : 0)) uses.add(new FinalUse(slot, card, ability, cp, use));
		});
		Comparator<FinalUse> byGain = Comparator.comparingDouble(u -> u.use().gain());
		FinalUse best = uses.stream().max(byGain).orElse(null);
		if (best == null || !best.givesItUp() || best.ability().requiresDull()) return best;
		return uses.stream().filter(u -> u.card() == best.card() && !u.givesItUp()).max(byGain).orElse(best);
	}

	/** Uses the ability of {@code last}, aimed as it is to be, and returns whether it did. */
	private boolean make(FinalUse last) {
		mw.aiAimedTarget = last.use().aim();
		try {
			return activate(last.ability(), last.card(), mw.abilityCostDull(last.slot()), last.cp());
		} finally {
			mw.aiAimedTarget = null;
		}
	}

	/** What takes a chosen card off the field said outright: a sentence of its own, with no condition ahead of it, no count behind it and no later moment. */
	private static final Pattern TAKEN_OUTRIGHT = Pattern.compile("(?i)(?:^|\\.\\s+)(?:until\\s+the\\s+end\\s+of\\s+the\\s+turn,\\s+)?"
			+ "(?:dull\\s+(?:it|them)\\s+and\\s+)?(?:break\\s+(?:it|them)|put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone|(?<out>remove\\s+(?:it|them)\\s+from\\s+the\\s+game)"
			+ "|deal\\s+(?:it|them)\\s+\\d+\\s+damage|(?:it\\s+loses|they\\s+lose)\\s+\\d+\\s+power(?:\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn)?)"
			+ "(?=\\s*(?:\\.|$|,?\\s+and\\b))");
	private static final Pattern COMES_BACK = Pattern.compile("(?i)\\b(?:play|return|put)\\b[^.]*\\bfield\\b");

	/**
	 * Whether the entry reading {@code text} takes P2's Character in danger ({@code e}) off the field for certain, unanswered: it says so
	 * outright ({@link #TAKEN_OUTRIGHT}), and nothing standing on the Character may stop it — a protection from damage of any kind
	 * (a save made earlier among them), from being broken or from leaving the field. Nor is it one that takes the
	 * damage of others: with it gone, that would land on them.
	 */
	private boolean surelyLost(Endangered e, String text) {
		ForwardTarget on = e.on();
		CardData card = mw.fieldCardDataOrNull(on);
		if (card == null || on.isP1() || mw.isProtectedFromLeavingField(card, false, true)) return false;
		if (e.chose() == null ? e.hits() != 1 : !e.chose().equals(on)) return false;
		Matcher taken = TAKEN_OUTRIGHT.matcher(text);
		if (e.chose() != null && (!taken.find() || taken.group("out") != null && COMES_BACK.matcher(text).find())) return false;
		if (e.threat() == Threat.BREAK)
			return Stream.of(CardData.Trait.CANNOT_BE_BROKEN_BY_NON_DMG, CardData.Trait.CANNOT_BE_BROKEN_BY_OPP_ABILITY_NON_DMG,
					CardData.Trait.CANNOT_BE_BROKEN_BY_ABILITY_NON_DMG).noneMatch(trait -> mw.effectiveCardHasTrait(card, false, trait));
		return e.threat() != Threat.DAMAGE || takesDamageInFull(on);
	}

	/** Whether nothing standing on P2's Character at {@code t} may lessen damage it is dealt, whatever deals it. */
	private boolean takesDamageInFull(ForwardTarget t) {
		DamageResolver.DamageProtections shields = mw.damageResolver.protections(false, t.zone(), t.idx());
		return shields.zeroed().isEmpty() && shields.reduced().isEmpty();
	}

	/**
	 * What using {@code ability} of {@code card}'s at {@code slot}, one of those {@code lost}, paid for with {@code cp} and
	 * with {@code card} or its 《Dull》, does for P2, or {@code null} for nothing: a trick or a protection for a Forward that stays
	 * ({@link #trickForAnother}), an effect worth more than the rest of its cost ({@link #effectWorth}), harm to P1's
	 * Forwards that breaks none ({@link #softens}), attacks of theirs it bars ({@link #barsAnAttack}) or takes the damage of
	 * ({@link #shieldsP2}), a card drawn, or whatever else P2 would use in its own Main Phase ({@link #p2HoldsAbility}), save
	 * for Counters that go with {@code card}. The Backups it dulls are a price on P2's own turn alone: on P1's they have
	 * nothing else to pay for (decision 2). So is each point of damage it deals P2, as much as a card. A cancel is none of
	 * these: the entry is left without its target already.
	 */
	private LastUse lastUseOf(ActionAbility ability, CardData card, AbilityCp cp, ForwardTarget slot, Set<ForwardTarget> lost) {
		String text = ability.effectText();
		int others = stakeOf(ability, card, cp);
		if (others < 0 || ability.hasXCost() || ActionResolver.stackCancelFilter(text, false) != null || ActionResolver.parse(text, card) == null
				|| losesTheGame(text) || harmWouldOnlyHitP2(ability, card) || buffWouldOnlyHelpP1(ability, card)) return null;
		int points = pointsDealtToP2(text);
		double price = others - stakeOf(cp) + CP_PER_CARD * (cardsSpent(cp) + points) + (mw.gameState.getCurrentPlayer() == GameState.Player.P2 ? cp.dulls().size() : 0);
		CardState state = mw.fieldSlotStateAt(slot);
		EffectWorth worth = effectWorth(DAMAGES_ITS_PLAYER.matcher(whatItDoes(ability)).replaceAll("").trim(), card, null, null);
		LastUse best = Stream.of(trickForAnother(ability, card, slot, lost), worth == null || worth.most() == 0 ? null
						: new LastUse(worth.most(), worth.aim() == null ? null : mw.autoAbilityTriggers.fieldCardData(worth.aim())),
						softens(ability, card), barsAnAttack(ability, card), shieldsP2(ability, card), drawnBeside(text) == 0 || CHOOSES.matcher(text).find()
								&& eligibleOfP1s(ability, card).isEmpty() ? null : new LastUse(drawnBeside(text), null))
				.filter(Objects::nonNull).max(Comparator.comparingDouble(LastUse::gain)).orElse(null);
		if (best == null && others == 0 && points == 0 && cp.discards().isEmpty() && !TAKES_FROM_P2_TOO.matcher(text).find()
				&& AbilityTiming.countersItPlacesOnItself(text, card.name()) == null && !p2HoldsAbility(ability, card, state, 0)) best = new LastUse(price + 1, null);
		if (best == null || best.gain() <= price) return null;
		CardData aim = aimOf(ability, card, state, 0, best.aim());
		if (aim == null && AbilityTiming.MILLS_BY_THE_CHOSEN.matcher(text).find()) return null;
		return new LastUse(best.gain() - price, aim == null ? brokenByWhatItCounts(ability, card) : aim);
	}

	/** An effect P2 gives something up for as it resolves — a card of its hand (11-125C Alchemist, 6-026C Bard), a Forward sent off or dulled (3-043C Time Mage, 3-067R Wind Drake) — which no {@link #lastUse} is sure to be worth. */
	private static final Pattern TAKES_FROM_P2_TOO = Pattern.compile("(?i)^Discard\\b|\\beach\\s+player\\b|\\byou\\s+control"
			+ "(?:\\s+other\\s+than\\s+[^.]+)?\\.\\s+(?:Remove|Return|Dull|Break|Put)\\s+(?:it|them)\\b");

	/**
	 * What {@code ability} of {@code card}'s at {@code slot} does for one of P2's Forwards not {@code lost} as a {@link CombatTrick} or a
	 * {@link Protection}, or {@code null}: aimed at the one it turns the most battles for this turn, or else the strongest.
	 */
	private LastUse trickForAnother(ActionAbility ability, CardData card, ForwardTarget slot, Set<ForwardTarget> lost) {
		String text = ability.effectText();
		Protection guard = Protection.of(text, card.name());
		ForwardTarget aim = null;
		int most = -1;
		for (ForwardTarget t : mw.slotsOfType(false, true, false, false)) {
			if (lost.contains(t)) continue;
			CombatTrick trick = trickOn(text, t);
			boolean guards = trick == null && guard != null && covers(guard, text, card, slot, t, ability.isSpecial());
			if (guards) trick = guard.inBattle();
			else if (trick == null || trick.doomed() || !trickReaches(text, trick, card, t, null, ability.isSpecial(), false)) continue;
			if ((guards ? guard.dulls() : trick.dulls()) && mw.fieldSlotStateAt(t) == CardState.ACTIVE) continue;
			int turned = trick == null ? 0 : battlesTurned(t, trick);
			if (turned < most || turned == most && mw.fieldForwardPower(false, t.zone(), t.idx()) <= mw.fieldForwardPower(false, aim.zone(), aim.idx())) continue;
			aim = t;
			most = turned;
		}
		if (aim == null) return null;
		return new LastUse(1 + Math.min(1, most) + drawnBeside(text), mw.autoAbilityTriggers.fieldCardData(aim));
	}

	private static final Pattern DRAWS_BESIDE = Pattern.compile("(?i)\\.\\s+Draw\\s+(\\d+)\\s+cards?\\.");

	/** What the cards {@code text} draws beside whatever else it does are worth, in CP: 0 for none, or none P2's deck can spare. */
	private int drawnBeside(String text) {
		Matcher draws = DRAWS_BESIDE.matcher(text);
		int n = draws.find() ? Integer.parseInt(draws.group(1)) : 0;
		return mw.gameState.getP2MainDeck().size() - n < CPUOptional.DRAW_PHASE_CARDS ? 0 : CP_PER_CARD * n;
	}

	/** How many of P1's Forwards {@code trick} has P2's at {@code t} survive or break that it would not without it, with a battle still to come this turn. */
	private int battlesTurned(ForwardTarget t, CombatTrick trick) {
		if (!attacksToCome() || mw.fieldSlotStateAt(t) != CardState.ACTIVE) return 0;
		return (int) p1Combatants().stream().filter(f -> {
			boolean[] without = battle(fighterAt(t, f), fighterAt(f, t)), with = battle(fighterAt(t, f).with(trick), fighterAt(f, t), trick);
			return with[0] && !without[0] || without[1] && !with[1];
		}).count();
	}

	/**
	 * Damage or a loss of power that {@code ability} of {@code card}'s does Forwards of P1's, the dearest it reaches or several, whether it
	 * breaks one or not; {@code null} for none, or for no more than the card deals by staying in its battle ({@link #damageByStaying}).
	 */
	private LastUse softens(ActionAbility ability, CardData card) {
		String text = ability.effectText(), does = whatItDoes(ability);
		if (AutoAbilityTriggers.damageToAllOpposing(text) > 0 || WORTH_SEVERAL.matcher(does).matches() && ActionResolver.chooseTargetDamageAmount(text) > 0)
			return p1Combatants().stream().allMatch(this::stepsOut) ? null : new LastUse(1, null);
		Removal r = Removal.of(does);
		if (r == null || r.kind() != Removal.Kind.DAMAGE && r.kind() != Removal.Kind.POWER_LOSS) return null;
		if (costSpendsSource(ability, card) && r.amount() <= damageByStaying) return null;
		return p1Combatants().stream().filter(t -> !stepsOut(t) && (r.kind() == Removal.Kind.POWER_LOSS || takerOf(t).isP1())
						&& choiceReaches(text, card, t, ability.isSpecial()))
				.max(Comparator.comparingInt(this::costOf)).map(t -> new LastUse(1, mw.autoAbilityTriggers.fieldCardData(t))).orElse(null);
	}

	/** P1's Forwards with an attack still to make this turn, the dearest first. */
	private List<ForwardTarget> p1AttacksToCome() {
		if (mw.gameState.getCurrentPlayer() != GameState.Player.P1 || !attacksToCome()) return List.of();
		return p1Combatants().stream().filter(mw::p1CouldAttackWith).sorted(Comparator.comparingInt(this::costOf).reversed()).toList();
	}

	/** An attack of P1's still to come this turn that {@code ability} of {@code card}'s keeps from being made ({@link AbilityTiming#ban}), the dearest Forward's it can choose, or {@code null}. */
	private LastUse barsAnAttack(ActionAbility ability, CardData card) {
		AbilityTiming.Ban ban = AbilityTiming.ban(ability.effectText());
		List<ForwardTarget> coming = p1AttacksToCome();
		if (ban == null || ban.which() == AbilityTiming.Barred.OF_A_COST || coming.isEmpty()) return null;
		ForwardTarget barred = barredBy(ban, ability, card, coming, coming).stream().flatMap(List::stream).findFirst().orElse(null);
		return barred == null ? null : new LastUse(1, ban.which() == AbilityTiming.Barred.CHOSEN ? mw.autoAbilityTriggers.fieldCardData(barred) : null);
	}

	/** A point of damage from an attack of P1's still to come this turn that {@code ability} of {@code card}'s keeps from P2 ({@link AbilityTiming#shieldsItsPlayer}), or {@code null}. */
	private LastUse shieldsP2(ActionAbility ability, CardData card) {
		return AbilityTiming.shieldsItsPlayer(ability.effectText(), card.name()) < 0 || mw.p2Turn.nextDamageZero || p1AttacksToCome().isEmpty()
				? null : new LastUse(CP_PER_CARD, null);
	}

	/**
	 * Answers P1's {@code entry}, reading {@code text} and aimed at {@code targets}, when the points of damage it is
	 * about to deal P2 would lose it the game, whatever the answer costs, and returns whether it did: cancels it, makes
	 * its damage 0 ({@link #zeroesFor}), or puts a shield on P2 itself ({@link SelfShield}) — whichever is cheapest.
	 */
	private boolean staysInTheGame(StackEntry entry, String text, List<ForwardTarget> targets) {
		int points = AbilityTiming.pointsDealtToOpponent(text, targets.stream().anyMatch(t -> !t.isP1()),
				mw.gameState.getCurrentPlayer() == GameState.Player.P2);
		if (points == 0 || !losesTo(points) || mw.sourceDamageIsZeroedThisTurn(entry.source())) return false;
		List<ResponsePlay> plays = new ArrayList<>(cancelsFor(entry, own -> Integer.MAX_VALUE));
		plays.addAll(zeroesFor(entry, Integer.MAX_VALUE));
		SelfShield shield = selfShield(false);
		if (shield != null) plays.add(new ResponsePlay("shields itself with " + shield.card().name() + "'s ability",
				cardsSpent(shield.cp()) + cardsGiven(shield.ability()), Math.max(shield.stake(), shield.ability().cpCost().size()),
				() -> activate(shield.ability(), shield.card(), mw.abilityCostDull(shield.slot()), shield.cp())));
		if (plays.isEmpty()) return false;
		ResponsePlay best = Collections.min(plays, Comparator.comparingInt(ResponsePlay::discards).thenComparingInt(ResponsePlay::cost));
		mw.logEntry("[P2] Answers " + entry.source().name() + " — " + best.what() + reasoning(" to stay in the game"));
		best.play().run();
		return true;
	}

	/**
	 * The {@link TargetRedirect}s P2 could play now that point {@code entry}, reading {@code text}, at something other than the
	 * Character it is about to cost P2 ({@code e}) — a Back Attack arrival (20-024H Calbrena, 20-038H Wicked Mask) or an ability
	 * on the field (15-045H Edge, 21-114L Faris, 11-109R Aemo) — where the card saved costs more than what the entry
	 * would take then ({@link #wonOn}), by more than what the redirect gives up.
	 */
	private List<ResponsePlay> redirectsFor(StackEntry entry, String text, Endangered e) {
		List<ResponsePlay> out = new ArrayList<>();
		int saved = costOf(e.on());
		List<CardData> hand = mw.gameState.getP2Hand();
		for (int i = 0; i < hand.size() && !mw.p2CastLimitReached(); i++) {
			CardData c = hand.get(i);
			if (!c.hasTrait(CardData.Trait.BACK_ATTACK) || !castableOnOpponentsTurn(c)) continue;
			TargetRedirect spec = AutoAbilityTriggers.ownArrivalEffects(c).stream().map(x -> ActionResolver.targetRedirect(x, c))
					.filter(Objects::nonNull).findFirst().orElse(null);
			if (spec == null || !mw.redirectEligibility(spec, c, false).test(entry)) continue;
			ForwardTarget onto = spec.replacement() == TargetRedirect.Replacement.TO_SOURCE ? null : redirectedTo(spec, entry, c, null);
			int won = spec.replacement() != TargetRedirect.Replacement.TO_SOURCE ? onto == null ? -saved : wonOn(entry, text, onto)
					: !couldChoose(entry, c) ? -saved : wouldTake(entry, text, c) ? -c.cost() : 0;
			P2Plan plan = saved + won <= 0 ? null : planAtItsBest(c, i, planCast(c, i, false), entry);
			if (plan != null)
				out.add(new ResponsePlay("turns it onto something else with " + c.name(), plan.cardsSpent(), c.cost(), () -> executeP2HandPlay(plan)));
		}
		forEachFieldAbility((slot, card, ability) -> {
			TargetRedirect spec = ActionResolver.targetRedirect(ability.effectText(), card);
			if (spec == null || !mw.redirectEligibility(spec, card, false).test(entry)) return;
			ForwardTarget onto = redirectedTo(spec, entry, card, costSpendsSource(ability, card) ? card : null);
			AbilityCp cp = onto == null ? null : planAbilityCp(ability, card);
			int stake = cp == null ? -1 : stakeOf(ability, card, cp), won = cp == null ? 0 : saved + wonOn(entry, text, onto);
			if (stake < 0 || won <= 0 || !worth(won, stake)) return;
			addAbilityResponse(out, "turns it onto something else with " + card.name() + "'s ability", slot, card, ability);
		});
		return out;
	}

	/** What {@code spec}, a redirect of {@code source}'s, would have {@code entry} choose instead, never {@code spent}; {@code null} for nothing it could. */
	private ForwardTarget redirectedTo(TargetRedirect spec, StackEntry entry, CardData source, CardData spent) {
		if (spec.replacement() == TargetRedirect.Replacement.TO_SOURCE) return mw.redirectSourceSlot(entry, source, false);
		List<ForwardTarget> now = mw.liveTargets(entry, false);
		List<ForwardTarget> pool = spec.replacement() == TargetRedirect.Replacement.OWN_FORWARD_OF_ELEMENT
				? mw.redirectCandidates(entry, false, spec.newTargetElement(), source)
				: mw.redirectCandidatesAnywhere(entry, now == null || now.isEmpty() ? null : mw.fieldCardDataOrNull(now.get(0)));
		pool = pool.stream().filter(t -> spent == null || mw.fieldCardDataOrNull(t) != spent).toList();
		return pool.isEmpty() ? null : bestRedirect(entry, pool);
	}

	/** The one of {@code candidates} P2 would rather have {@code entry} choose: P1's dearest it takes, or else P2's that loses the least. */
	ForwardTarget bestRedirect(StackEntry entry, List<ForwardTarget> candidates) {
		String text = mw.resolvingEffectText(entry);
		return Collections.max(candidates, Comparator.comparingInt((ForwardTarget t) -> text == null ? 0 : wonOn(entry, text, t))
				.thenComparing(ForwardTarget::isP1).thenComparingInt(t -> -costOf(t)));
	}

	/** The printed cost {@code entry}, reading {@code text}, takes from P1 by choosing the one card at {@code t}, below 0 for one it takes from P2. */
	private int wonOn(StackEntry entry, String text, ForwardTarget t) {
		if (!t.isP1()) {
			boolean unfelt = mw.damageResolver.takesNoEffectDamage(t, mw.choosesAsSummon(entry));
			return -endangeredBy(text, List.of(t)).stream().filter(e -> !unfelt || e.threat() != Threat.DAMAGE).mapToInt(e -> costOf(e.on())).sum();
		}
		CardData card = mw.fieldCardDataOrNull(t);
		if (card == null) return 0;
		if (REMOVES_CHOSEN.matcher(text).find() || BREAKS_CHOSEN.matcher(text).find() && !unbreakable(t)) return card.cost();
		Matcher loses = LOSES_POWER_CHOSEN.matcher(text), damage = DAMAGES_CHOSEN.matcher(text);
		if (t.zone() == ForwardTarget.CardZone.BACKUP) return 0;
		if (loses.find() && mw.fieldForwardBreakableBy(true, t.zone(), t.idx(), Integer.parseInt(loses.group(1)))) return card.cost();
		return damage.find() && mw.damageResolver.breaksTaker(t, Integer.parseInt(damage.group(1))) && !unbreakable(takerOf(t)) ? costOf(takerOf(t)) : 0;
	}

	/** {@link #wonOn}'s question of {@code card}, a Character of P2's not on the field yet: whether {@code entry} would take it. */
	private boolean wouldTake(StackEntry entry, String text, CardData card) {
		if (REMOVES_CHOSEN.matcher(text).find() || BREAKS_CHOSEN.matcher(text).find() && !card.hasTrait(CardData.Trait.CANNOT_BE_BROKEN)) return true;
		Matcher loses = LOSES_POWER_CHOSEN.matcher(text), damage = DAMAGES_CHOSEN.matcher(text);
		return !card.isBackup() && (loses.find() && Integer.parseInt(loses.group(1)) >= card.power()
				|| damage.find() && Integer.parseInt(damage.group(1)) >= card.power());
	}

	/** Whether {@code entry} could have chosen {@code card}, were it on P2's field, active, as printed. */
	private boolean couldChoose(StackEntry entry, CardData card) {
		if (mw.isProtectedFromEntry(card, false, entry)) return false;
		TargetSpec spec = ActionResolver.targetSpec(entry.effectText(), entry.source());
		if (spec == null || spec.zone() != null) return true;
		return (entry.isP1() ? !spec.selfOnly() : !spec.opponentOnly())
				&& (card.isForward() ? spec.inclForwards() : card.isBackup() ? spec.inclBackups() : spec.inclMonsters())
				&& (spec.condition() == null || spec.condition().equalsIgnoreCase("active"))
				&& (spec.element() == null || card.containsElement(spec.element()))
				&& CardFilters.meetsCostConstraint(card.cost(), spec.costVal(), spec.costCmp())
				&& CardFilters.meetsPowerConstraint(card.power(), spec.powerVal(), spec.powerCmp())
				&& CardFilters.meetsJobFilter(card, spec.jobFilter()) && CardFilters.meetsCardNameFilter(card, spec.cardNameFilter())
				&& CardFilters.meetsCategoryFilter(card, spec.categoryFilter());
	}

	/** Whether all that P1's entries on the Stack do to the cards of P2's they choose is damage none of those breaks by; {@code false} with no such entry. */
	boolean shrugsOffWhatChoosesIt() {
		boolean any = false;
		for (StackEntry entry : mw.gameState.getStack()) {
			List<ForwardTarget> targets = entry.isP1() ? mw.liveTargets(entry, false) : null;
			if (targets == null || targets.isEmpty() || targets.stream().allMatch(ForwardTarget::isP1)) continue;
			String text = mw.resolvingEffectText(entry);
			if (text == null || !AbilityTiming.onlyHitsItsChoice(text) || !DAMAGES_CHOSEN.matcher(text).find()
					|| endangeredBy(text, targets).stream().anyMatch(e -> !e.on().isP1())) return false;
			any = true;
		}
		return any;
	}

	/** Whether an entry of P1's on the Stack is about to break {@code own}, a card on P2's field (14-117L Omega). */
	boolean aboutToBeBroken(CardData own) {
		return mw.gameState.getStack().stream().filter(StackEntry::isP1).anyMatch(entry -> {
			String text = mw.resolvingEffectText(entry);
			List<ForwardTarget> targets = mw.liveTargets(entry, false);
			return text != null && (targets != null || !CHOOSES.matcher(text).find())
					&& endangeredBy(text, targets == null ? List.of() : targets).stream()
							.anyMatch(e -> (e.threat() == Threat.BREAK || e.threat() == Threat.DAMAGE) && mw.fieldCardDataOrNull(e.on()) == own);
		});
	}

	/** The abilities on P2's field that make the damage {@code entry} deals 0 (29-012H Neon), where the {@code saved} printed cost is {@link #worth} them. */
	private List<ResponsePlay> zeroesFor(StackEntry entry, int saved) {
		List<ResponsePlay> out = new ArrayList<>();
		forEachFieldAbility((slot, card, ability) -> {
			if (saved == 0 || !ActionResolver.zeroesAStackEntrysDamage(ability.effectText())
					|| !ActionResolver.stackMarkFilter(ability.effectText()).test(entry)) return;
			AbilityCp cp = planAbilityCp(ability, card);
			int stake = cp == null ? -1 : stakeOf(ability, card, cp);
			if (stake < 0 || !worth(saved, stake)) return;
			addAbilityResponse(out, "makes its damage 0 with " + card.name() + "'s ability", slot, card, ability);
		});
		return out;
	}

	/**
	 * The {@link Move}s of the damage {@code entry}, aimed at {@code targets}, is about to deal P2's Forward in danger
	 * ({@code e}) that keep it on the field: onto one that outlasts it, with what the entry deals that one already, or
	 * that is worth less than the one it saves — nothing, where the entry ({@code endangered}) breaks it anyway.
	 */
	private List<ResponsePlay> movesFor(Endangered e, StackEntry entry, List<Endangered> endangered, List<ForwardTarget> targets) {
		ForwardTarget t = e.on();
		if (!outlasts(t, e.amount() * (e.hits() - 1), 0)) return List.of();
		CardData saved = mw.autoAbilityTriggers.fieldCardData(t);
		List<ResponsePlay> out = new ArrayList<>();
		for (Move m : movesOf(t)) {
			ForwardTarget on = m.taker();
			boolean feelsIt = !mw.damageResolver.takesNoEffectDamage(on, mw.choosesAsSummon(entry)) && !unbreakable(on);
			int hits = 1 + (e.chose() == null ? 1 : (int) targets.stream().filter(o -> takerOf(o).equals(on)).count());
			boolean lost = feelsIt && !outlasts(on, e.amount() * hits, 0) && endangered.stream().noneMatch(o -> o.on().equals(on));
			if (!worth(saved.cost(), m.stake() + (lost ? costOf(on) : 0))) continue;
			CardData taker = mw.autoAbilityTriggers.fieldCardData(on);
			out.add(new ResponsePlay("moves the damage from " + saved.name() + " onto " + taker.name() + " with " + m.source().name() + "'s ability",
					cardsSpent(m.cp()) + cardsGiven(m.ability()), m.ability().cpCost().size() + (lost ? costOf(on) : 0), () -> makeMove(m, saved)));
		}
		return out;
	}

	private static final Pattern CANCELS_UNLESS_PAID = Pattern.compile("(?i)\\bIf\\s+your\\s+opponent\\s+doesn't\\s+pay\\s+《(?<n>\\d+)》,\\s+cancel\\s+its\\s+effect\\b");

	/** "… of cost N or less/more" in a cancel's choice — 4-136C Summoner's bound. */
	private static final Pattern CANCEL_COST_BOUND = Pattern.compile("(?i)\\bof\\s+cost\\s+(\\d+)\\s+or\\s+(less|more)\\b");

	/**
	 * Whether the cancel reading {@code text}, made for P2, takes {@code entry}: its own filter
	 * ({@link ActionResolver#stackCancelFilter}), a printed cost bound, and the entry not protected
	 * from cancels. A cancel that lets P1 pay or discard to keep the entry is no answer — P1 decides it — but for a
	 * CP price P1 cannot pay (25-104L Yuna).
	 */
	private boolean cancels(String text, StackEntry entry) {
		if (text == null) return false;
		Matcher tax = CANCELS_UNLESS_PAID.matcher(text);
		if (tax.find() ? p1CouldPay(Integer.parseInt(tax.group("n")), mw.gameState.getP1Hand().size())
				: text.matches("(?is).*\\b(?:doesn't|does\\s+not|unless)\\b.*")) return false;
		Predicate<StackEntry> filter = ActionResolver.stackCancelFilter(text, false);
		return filter != null && filter.test(entry) && mw.cancelChoiceClause(text, false).test(entry)
				&& cancelCanTake(text, entry);
	}

	/** Whether nothing keeps a cancel reading {@code text} from {@code entry}: a printed cost bound, or the entry protected from cancels. */
	private boolean cancelCanTake(String text, StackEntry entry) {
		if (mw.stackEntryProtectedFromCancel(entry)) return false;
		Matcher bound = CANCEL_COST_BOUND.matcher(text);
		if (bound.find()) {
			int n = Integer.parseInt(bound.group(1));
			int cost = entry.source().cost();
			if (bound.group(2).equalsIgnoreCase("less") ? cost > n : cost < n) return false;
		}
		return true;
	}

	/**
	 * The cancels P2 could play now that take {@code entry}: Summons, Back Attack arrivals, abilities on its field, each of
	 * these where the printed cost it saves P2 — {@code saved}, given the card it takes off the field to pay, or
	 * {@code null} for none — is {@link #worthACancel worth} what it gives up (24-003H Cyan, 1-053C Summoner).
	 */
	private List<ResponsePlay> cancelsFor(StackEntry entry, ToIntFunction<CardData> saved) {
		List<ResponsePlay> out = new ArrayList<>();
		List<CardData> hand = mw.gameState.getP2Hand();
		if (!mw.p2CastLimitReached()) {
			for (int i = 0; i < hand.size(); i++) {
				CardData c = hand.get(i);
				String text = null;
				if (c.isSummon()) {
					if (mw.summonCastingBanned(false) || summonsWasted() || mw.summonCastBlocked(c, false) || !mw.castRestrictionMet(c, false)) continue;
					text = unpaidText(c);
				} else if (c.hasTrait(CardData.Trait.BACK_ATTACK) && castableOnOpponentsTurn(c)) {
					text = AutoAbilityTriggers.ownArrivalEffects(c).stream().filter(e -> cancels(e, entry)).findFirst().orElse(null);
				}
				if (!cancels(text, entry)) continue;
				P2Plan plan = planAtItsBest(c, i, planCast(c, i, false), entry);
				if (plan == null) continue;
				out.add(new ResponsePlay("cancel with " + c.name(), plan.cardsSpent(), c.cost(),
						() -> executeP2HandPlay(plan)));
			}
		}
		forEachFieldAbility((slot, card, ability) -> {
			if (!cancels(ability.effectText(), entry)) return;
			AbilityCp cp = planAbilityCp(ability, card);
			if (cp == null || !worthACancel(saved.applyAsInt(costSpendsSource(ability, card) ? card : null), Math.max(0, stakeOf(ability, card, cp)))) return;
			addAbilityResponse(out, "cancel with " + card.name() + "'s ability", slot, card, ability);
		});
		for (HandUse use : handUses())
			if (cancels(use.effect(), entry))
				out.add(new ResponsePlay("cancel with " + use.what(), cardsSpent(use.cp()), use.ability().cpCost().size(),
						() -> activate(use)));
		return out;
	}

	/**
	 * The tricks P2 could play now that keep the Character in danger ({@code e}) on the field: a shield, less
	 * damage or more power than what is coming takes. An ability that is a {@link Protection} is left to
	 * {@link #protectionsFor}, which reads what it is a protection against.
	 */
	private List<ResponsePlay> shieldsFor(Endangered e) {
		List<ResponsePlay> out = new ArrayList<>();
		ForwardTarget t = e.on();
		if (t.zone() != ForwardTarget.CardZone.FORWARD || e.threat() == Threat.REMOVE) return out;
		CardData forward = mw.autoAbilityTriggers.fieldCardData(t);
		for (TrickPlay tp : availableTricks(t, null, false)) {
			CombatTrick trick = tp.trick();
			boolean stops = switch (e.threat()) {
				case BREAK      -> trick.unbreakable();
				case POWER_LOSS -> trick.power() > 0 && !mw.fieldForwardBreakableBy(false, t.zone(), t.idx(), e.amount() - trick.power());
				default         -> trick.unbreakable() || outlasts(t, e.amount() * (e.hits() - 1)
						+ (trick.shield() ? 0 : Math.max(0, e.amount() - trick.reduces())), trick.power());
			};
			if (tp.guards() || trick.doomed() || !stops || !worth(forward.cost(), tp.price())) continue;
			out.add(new ResponsePlay("shields " + forward.name() + " with " + tp.what(), tp.discards(), tp.cost(), () -> {
				mw.aiAimedTarget = forward;
				tp.play().run();
			}));
		}
		return out;
	}

	/** Whether P2's Character at {@code t} stays on the field dealt {@code damage}, {@code raised} by that much power. */
	private boolean outlasts(ForwardTarget t, int damage, int raised) {
		return damage <= 0 || !mw.fieldForwardBreakableBy(false, t.zone(), t.idx(), damage - raised);
	}

	/**
	 * The abilities on P2's field that would keep the Characters {@code entry} has in danger
	 * ({@code endangered}) from it, read as a {@link Protection}, each {@link #worth} the cards it saves: one
	 * the entry can no longer choose is no target of it any more ({@link MainWindow#followTargets}), and
	 * damage lessened, or a card that cannot be broken, leaves the card standing.
	 */
	private List<ResponsePlay> protectionsFor(StackEntry entry, List<Endangered> endangered) {
		List<ResponsePlay> out = new ArrayList<>();
		boolean bySummon = mw.choosesAsSummon(entry);
		forEachFieldAbility((slot, card, ability) -> {
			Protection p = Protection.of(ability.effectText(), card.name());
			if (p == null) return;
			List<ForwardTarget> saved = new ArrayList<>();
			for (Endangered e : endangered) {
				ForwardTarget at = protectedAt(p, ability, card, slot, e, bySummon);
				if (at != null && !(costSpendsSource(ability, card) && slot.equals(e.on())) && !saved.contains(at)) saved.add(at);
			}
			if (saved.isEmpty()) return;
			saved.sort(Comparator.comparingInt(this::costOf).reversed());
			boolean one = p.reach() == Protection.Reach.CHOSEN || p.reach() == Protection.Reach.SELF_AND_CHOSEN;
			AbilityCp cp = planAbilityCp(ability, card);
			int stake = cp == null ? -1 : stakeOf(ability, card, cp);
			if (stake < 0 || !worth(one ? costOf(saved.get(0)) : saved.stream().mapToInt(this::costOf).sum(), stake)) return;
			CardData kept = mw.autoAbilityTriggers.fieldCardData(saved.get(0));
			out.add(new ResponsePlay("protects " + kept.name() + " with " + card.name() + "'s ability",
					cardsSpent(cp) + cardsGiven(ability), ability.cpCost().size(), () -> {
				mw.aiAimedTarget = kept;
				activate(ability, card, mw.abilityCostDull(slot), cp);
			}));
		});
		return out;
	}

	/**
	 * Which Character {@code p}, an {@code ability} of {@code source} at {@code slot}, has to cover to save the
	 * one in danger ({@code e}) — the one chosen, taken out of the reach of a Summon ({@code bySummon}) or an
	 * ability, or the one it lands on — or {@code null} when it would not save it.
	 */
	private ForwardTarget protectedAt(Protection p, ActionAbility ability, CardData source, ForwardTarget slot, Endangered e, boolean bySummon) {
		ForwardTarget chose = e.chose(), on = e.on();
		if (p.hidden() != null && p.hidden().effect(bySummon) && chose != null && !chose.isP1()
				&& covers(p, ability.effectText(), source, slot, chose, ability.isSpecial())) return chose;
		if (e.threat() == null || on.zone() != ForwardTarget.CardZone.FORWARD && e.threat() != Threat.BREAK
				|| !covers(p, ability.effectText(), source, slot, on, ability.isSpecial())) return null;
		boolean saves = switch (e.threat()) {
			case REMOVE     -> false;
			case BREAK      -> p.unbreakable() || p.unbreakableByEffects();
			case POWER_LOSS -> p.power() > 0 && !mw.fieldForwardBreakableBy(false, on.zone(), on.idx(), e.amount() - p.power());
			case DAMAGE     -> p.unbreakable() || outlasts(on, p.leftOf(e.amount(), e.hits(), bySummon,
					mw.fieldForwardPower(false, on.zone(), on.idx())), p.power());
		};
		return saves ? on : null;
	}

	/**
	 * The tricks P2 could play now that turn the damage {@code text} is about to deal its Forward at
	 * {@code t} onto a Forward of P1's (22-037R Alexander): the dearest it would break, or failing that
	 * the dearest.
	 */
	private List<ResponsePlay> turnsFor(ForwardTarget t, String text) {
		Matcher m = DAMAGES_CHOSEN.matcher(text);
		if (t.zone() != ForwardTarget.CardZone.FORWARD || !m.find()) return List.of();
		int damage = Integer.parseInt(m.group(1));
		CardData forward = mw.autoAbilityTriggers.fieldCardData(t);
		List<ForwardTarget> foes = new ArrayList<>(p1Combatants());
		foes.removeIf(f -> !takerOf(f).isP1());
		foes.sort(Comparator.comparing((ForwardTarget f) -> !mw.damageResolver.breaksTaker(f, damage))
				.thenComparing(Comparator.comparingInt((ForwardTarget f) -> costOf(takerOf(f))).reversed()));
		for (ForwardTarget f : foes) {
			CardData foe = mw.autoAbilityTriggers.fieldCardData(f);
			List<ResponsePlay> out = new ArrayList<>();
			for (TrickPlay tp : availableTricks(t, f, false))
				if (tp.trick().turns() && worth(forward.cost(), tp.price()))
					out.add(new ResponsePlay("turns the damage from " + forward.name() + " onto " + foe.name()
						+ " with " + tp.what(), tp.discards(), tp.cost(), () -> {
					aim(tp.trick(), forward, foe);
					tp.play().run();
				}));
			if (!out.isEmpty()) return out;
		}
		return List.of();
	}

	/** Something on P2's field that may have an ability to use: its slot, the card, and the ability. */
	@FunctionalInterface
	private interface FieldAbilityVisitor { void visit(ForwardTarget slot, CardData card, ActionAbility ability); }

	/** Every action ability on P2's field usable now, as {@link MainWindow#canActivateAbility} judges it. */
	private void forEachFieldAbility(FieldAbilityVisitor visitor) {
		forEachFieldAbility(false, visitor);
	}

	/** {@link #forEachFieldAbility}, on {@code isP1}'s field. */
	private void forEachFieldAbility(boolean isP1, FieldAbilityVisitor visitor) {
		List<CardData>  fwds      = isP1 ? mw.p1ForwardCards        : mw.p2ForwardCards;
		List<Boolean>   fwdFrozen = isP1 ? mw.p1ForwardFrozen       : mw.p2ForwardFrozen;
		List<CardState> fwdStates = isP1 ? mw.p1ForwardStates       : mw.p2ForwardStates;
		List<Integer>   fwdPlayed = isP1 ? mw.p1ForwardPlayedOnTurn : mw.p2ForwardPlayedOnTurn;
		CardData[]      bkps      = isP1 ? mw.p1BackupCards         : mw.p2BackupCards;
		boolean[]       bkFrozen  = isP1 ? mw.p1BackupFrozen        : mw.p2BackupFrozen;
		CardState[]     bkStates  = isP1 ? mw.p1BackupStates        : mw.p2BackupStates;
		List<CardData>  mons      = isP1 ? mw.p1MonsterCards        : mw.p2MonsterCards;
		List<Boolean>   monFrozen = isP1 ? mw.p1MonsterFrozen       : mw.p2MonsterFrozen;
		List<CardState> monStates = isP1 ? mw.p1MonsterStates       : mw.p2MonsterStates;
		List<Integer>   monPlayed = isP1 ? mw.p1MonsterPlayedOnTurn : mw.p2MonsterPlayedOnTurn;
		for (int i = 0; i < fwds.size(); i++)
			visitAbilities(visitor, isP1, new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD), fwds.get(i),
					fwdFrozen.get(i), fwdStates.get(i), fwdPlayed.get(i));
		for (int i = 0; i < bkps.length; i++)
			if (bkps[i] != null)
				visitAbilities(visitor, isP1, new ForwardTarget(isP1, i, ForwardTarget.CardZone.BACKUP), bkps[i],
						bkFrozen[i], bkStates[i], 0);
		for (int i = 0; i < mons.size(); i++)
			visitAbilities(visitor, isP1, new ForwardTarget(isP1, i, ForwardTarget.CardZone.MONSTER), mons.get(i),
					monFrozen.get(i), monStates.get(i), monPlayed.get(i));
	}

	private void visitAbilities(FieldAbilityVisitor visitor, boolean isP1, ForwardTarget slot, CardData card, boolean frozen,
			CardState state, int playedOn) {
		if (card == null || mw.lostAbilitiesCards.contains(card)) return;
		for (ActionAbility ability : mw.autoAbilityTriggers.actingAbilities(card, isP1)) {
			if (!mw.canActivateAbility(ability, frozen, state, playedOn, card, isP1)) continue;
			// A menu of which one option is taken: each by itself, as it would be were it the one selected (25-104L Yuna).
			List<String> options = isP1 || ability.oncePerTurn() ? List.of() : ActionResolverChoose.singleOptionMenuOptions(ability.effectText(), card);
			for (String option : options) {
				ActionAbility alone = ability.withEffectText(option);
				if (mw.canActivateAbility(alone, frozen, state, playedOn, card, false)) visitor.visit(slot, card, alone);
			}
			if (options.isEmpty()) visitor.visit(slot, card, ability);
		}
	}

	/** Adds {@code ability} as a response when P2 can pay for it. */
	private void addAbilityResponse(List<ResponsePlay> out, String what, ForwardTarget slot, CardData card, ActionAbility ability) {
		AbilityCp cp = planAbilityCp(ability, card);
		if (cp == null) return;
		out.add(new ResponsePlay(what, cardsSpent(cp) + cardsGiven(ability), ability.cpCost().size(),
				() -> activate(ability, card, mw.abilityCostDull(slot), cp)));
	}

	/** "… break it/them." — the chosen are broken outright. */
	private static final Pattern BREAKS_CHOSEN = Pattern.compile("(?i)\\bbreak\\s+(?:it|them)\\b");
	/** "… deal it/them N damage." */
	private static final Pattern DAMAGES_CHOSEN = Pattern.compile("(?i)\\bdeal\\s+(?:it|them)\\s+(\\d+)\\s+damage\\b");

	/**
	 * Whether the damage {@code text} deals each of {@code chosen} breaks the P2 Forward that takes what is
	 * dealt to {@code t}, one of them.
	 */
	private boolean damageThreatens(String text, ForwardTarget t, List<ForwardTarget> chosen) {
		Matcher m = DAMAGES_CHOSEN.matcher(text);
		if (!m.find()) return false;
		ForwardTarget on = takerOf(t);
		if (on.isP1() || on.zone() == ForwardTarget.CardZone.FORWARD
				&& mw.effectiveHasTrait(false, on.idx(), CardData.Trait.CANNOT_BE_BROKEN)) return false;
		int hits = (int) chosen.stream().filter(c -> takerOf(c).equals(on)).count();
		return mw.fieldForwardBreakableBy(false, on.zone(), on.idx(), hits * Integer.parseInt(m.group(1)));
	}

	/**
	 * Saves P2's Forward at {@code t} from an effect about to break it by using an ability of its own that takes it off
	 * the field: one whose cost returns it to hand — Onion Knight 1-181H, the other half of what
	 * {@link #p2ShouldHoldSelfBounceSwap} holds it for — or one that has it step out of the game until the end of the turn
	 * (21-117R Rhus, 28-081L Kain), for a turn or two (24-041C Onion Knight), or only to come straight back (4-115L Lightning). Whatever such an ability plays, that card itself included, is a new card the waiting
	 * effect never chose. Bound by the ability's own timing ("only during your turn"), as any activation is.
	 */
	boolean p2SelfBounceSave(ForwardTarget t) {
		return leavesToSaveItself(t, 0, "the effect on the Stack", (text, name) -> true);
	}

	/**
	 * Has P2's Forward at {@code t} leave the field by an ability of its own whose text and card name {@code of} accepts,
	 * where it is worth more than that costs and {@code forgone}, what P2 would win by staying; {@code from} names what it
	 * is saved from.
	 */
	private boolean leavesToSaveItself(ForwardTarget t, int forgone, String from, BiPredicate<String, String> of) {
		int i = t.idx();
		CardData card = mw.p2ForwardCards.get(i);
		if (mw.lostAbilitiesCards.contains(card)) return false;
		for (ActionAbility ability : card.actionAbilities()) {
			boolean stepsOut = AbilityTiming.stepsOut(ability.effectText(), card.name()) || AbilityTiming.warpsItselfOut(ability.effectText(), card.name())
					|| AbilityTiming.comesStraightBack(ability.effectText(), card.name()) != null;
			if (!stepsOut && !returnsSourceToHand(ability, card) || !of.test(ability.effectText(), card.name())) continue;
			if (!mw.canActivateAbility(ability, mw.p2ForwardFrozen.get(i), mw.p2ForwardStates.get(i),
					mw.p2ForwardPlayedOnTurn.get(i), card, false)) continue;
			if (ActionResolver.parse(ability.effectText(), card) == null) continue;
			AbilityCp cp = planAbilityCp(ability, card);
			int stake = cp == null ? -1 : stepsOut ? stakeOf(ability, card, cp) : stakeOf(cp);
			if (stake < 0 || !worth(card.cost() - forgone, stake)) continue;
			mw.logEntry("[P2] Activates ability: " + card.name() + " — " + ability.effectText()
					+ reasoning(" — to save it from " + from));
			if (!activate(ability, card, mw.abilityCostDull(t), cp)) {
				logAbandonedActivation(card);
				continue;
			}
			return true;
		}
		return false;
	}

	/** Whether {@code ability}'s cost includes returning {@code source} itself to its owner's hand. */
	private static boolean returnsSourceToHand(ActionAbility ability, CardData source) {
		return ability.returnToHandCosts().stream()
				.anyMatch(r -> source.name().equalsIgnoreCase(r.cardName()));
	}

	/**
	 * True when P2 should hold a self-boost ability — "[self] gains +N power / First Strike / Haste
	 * until the end of the turn" — rather than pay for it. The first two reasons come from watching Firion
	 * 1-022R buy First Strike over and over until its CP ran out:
	 *
	 * <ul>
	 *   <li><b>The grant is already standing.</b> A keyword the source carries changes nothing when
	 *       it is granted again, and these abilities carry a CP cost and no once-per-turn limit, so
	 *       nothing else stopped the AI buying the same keyword on every pass through the main
	 *       phase. Asked of the <em>effective</em> traits, so a keyword the card prints or is being
	 *       granted from elsewhere counts as standing too.</li>
	 *   <li><b>Nothing on the board would turn on it.</b> Power and First Strike are bought to
	 *       carry a Forward through a block, so they are worth CP only while some Forward P1 could
	 *       block with would break this one as it stands and would not once the boost is up.
	 *       Brave is not weighed this way: what it buys is not surviving the attack, and the first
	 *       clause already stops it being bought twice.</li>
	 *   <li><b>Haste for a Forward that can attack without it</b>, or would not attack with it
	 *       ({@link #wouldAttackWithHaste}). Where it does buy an attack the rest is not weighed.</li>
	 * </ul>
	 *
	 * <p>Only asked of a Forward P2 controls. A Backup or Monster carrying one of these has no
	 * combat to spend it in, and the first clause holds it after a single use either way.
	 */
	boolean p2ShouldHoldSelfBoost(ActionAbility ability, CardData card) {
		ActionResolver.SelfBoost boost = ActionResolver.selfBoostGrant(ability.effectText(), card);
		if (boost == null) return false;
		int idx = mw.p2ForwardCards.indexOf(card);
		if (idx < 0) return !boost.traits().isEmpty();   // off the Forward row, one use is all there is
		boolean newTrait = false;
		for (CardData.Trait t : boost.traits())
			if (!mw.effectiveP2HasTrait(idx, t)) { newTrait = true; break; }
		if (boost.power() == 0 && !newTrait) return true;
		boolean haste = boost.traits().contains(CardData.Trait.HASTE);
		if (haste && wouldAttackWithHaste(idx)) return false;
		boolean grantsFirstStrike = boost.traits().contains(CardData.Trait.FIRST_STRIKE);
		if (boost.power() == 0 && !grantsFirstStrike) return haste && boost.traits().size() == 1;   // Brave, not yet held
		return !p2BoostSavesAnAttacker(idx, boost.power(), grantsFirstStrike);
	}

	/**
	 * Whether adding {@code addedPower} and, optionally, First Strike would carry P2's Forward at
	 * {@code idx} through a block it would not survive as it stands.
	 *
	 * <p>Measured against every Forward P1 could block with, one at a time: the boost is worth
	 * paying for as soon as it turns one of those blocks, since P1 chooses the blocker and the AI
	 * cannot know which. Damage already on either Forward counts — a blow that was survivable on
	 * a fresh Forward is lethal on a damaged one, which is exactly when the boost earns its cost.
	 *
	 * <p>A Forward that cannot attack is never saved by this: the block it would survive is one it
	 * will not be in.
	 */
	private boolean p2BoostSavesAnAttacker(int idx, int addedPower, boolean addsFirstStrike) {
		if (!p2ForwardCanAttack(idx)) return false;
		ForwardTarget slot = new ForwardTarget(false, idx, ForwardTarget.CardZone.FORWARD);
		for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
			if (!p1CouldBlockWith(i)) continue;
			ForwardTarget b = new ForwardTarget(true, i, ForwardTarget.CardZone.FORWARD);
			Fighter now = fighterAt(slot, b), blocker = fighterAt(b, slot);
			if (!battle(now, blocker)[0] && battle(now.raised(addedPower, addsFirstStrike, false), blocker)[0]) return true;
		}
		return false;
	}

	/**
	 * Whether P1's Forward at {@code idx} could block an attack P2 has not declared yet.
	 *
	 * <p>Deliberately not {@code MainWindow}'s block-legality check, which answers about the block
	 * in front of it and returns false while no attack is waiting on one. This is the prospective
	 * question the main phase can ask: the standing restrictions only, with everything that
	 * depends on which Forward is attacking left to the real check when the attack is made.
	 */
	private boolean p1CouldBlockWith(int idx) {
		CardData blocker = mw.p1ForwardCards.get(idx);
		if (blocker == null) return false;
		if (mw.p1ForwardStates.get(idx) != CardState.ACTIVE) return false;
		if (mw.p1CannotBlock.contains(blocker) || mw.p1CannotBlockPersistent.contains(blocker)) return false;
		if (mw.stillPrints(blocker, CardData::cannotBlockAtAll) || mw.stillPrints(blocker, CardData::cannotAttackOrBlock)) return false;
		if (mw.blockBarredByFieldCostLock(blocker)) return false;
		return !mw.isFieldAbilityCannotAttackOrBlock(blocker, true);
	}

	/**
	 * True when {@code ability} of {@code source}'s damages the Forward it chooses, or takes power from it for the
	 * turn, pays for that with something that does not come back ({@link #spendsForGood}), and no P1 Forward
	 * on the board would break under it — in which case P2 holds the ability rather than activating it.
	 * A sweep of P1's Forwards is held the same way: 21-004L Cyan's 《C》×5 "Deal 9000 damage to all the
	 * Forwards opponent controls.", 27-008C Gladiator putting himself into the Break Zone for 2000 to each.
	 *
	 * <p>The trade is what makes it worth holding: damage short of lethal is wiped at the end of the
	 * turn, so a card or a Crystal has been spent to change nothing, while the same number becomes
	 * lethal on a later board (a power boost expiring, a Forward already damaged in combat). An ability
	 * that costs no more than a dull Backup is free to soften a Forward up for the attack phase that
	 * follows, and a Dull spent is a Dull recovered next turn. One that dulls a Forward costs P2 its attack
	 * or its block, so it is held (25-100R Matt) where no attack is left to follow and nothing else would
	 * finish what it starts.
	 *
	 * <p>The amount is what the effect would deal as the board stands ({@link DamageForecast}), so a counted one is
	 * judged as a printed one is; one that only its resolution can tell never holds it. An ability that does
	 * more besides is held for a cost off the field or in Crystals alone. "Forward you control" is not a
	 * choice being held back for a better target. A sweep that takes two or more cards out of P2's hand (22-016H Minwu) has
	 * to break as much as they are worth.
	 */
	boolean p2ShouldHoldDamageAbility(ActionAbility ability, CardData source) {
		String text = ability.effectText();
		if (ability.isSpecial() && BREAKS_ALL_OPPOSING_FORWARDS.matcher(text).find()
				&& p1Combatants().stream().filter(t -> !unbreakable(t)).mapToInt(this::costOf).sum() <= CP_PER_CARD) return true;
		int sweep = sweepOf(text);
		if (sweep >= 0) {
			int discarded = ability.discardCosts().stream().mapToInt(DiscardCost::count).sum();
			boolean dullsAttackers = ability.dullForwardCosts().stream().anyMatch(dfc -> mw.aiDullsFirst(
					new ArrayList<>(mw.autoAbilityTriggers.dullCostPayers(dfc, false).keySet()), dfc.count(), source).stream().anyMatch(mw::couldAttackThisTurn));
			if (!spendsForGood(ability) && !dullsAttackers) return false;
			Set<ForwardTarget> broken = mw.damageResolver.sweepBreaks(p1Combatants(), sweep).stream().filter(ForwardTarget::isP1).collect(Collectors.toSet());
			// Nor is it worth its own card for less than that is (19-050C Matoya), unless it opens the way to lethal.
			int given = costSpendsSource(ability, source) && ability.crystalCost() == 0 ? givenUp(source) - bringsInLeaving(source) : 0;
			int paid = Math.max(given, discarded > 1 ? CP_PER_CARD * discarded : 0);
			return p1ForwardsSweptBy(sweep) == 0 || broken.stream().mapToInt(this::costOf).sum() < paid && lethalOpener() == null
					&& (discarded > 1 || !attacksToCome() || mw.gameState.getCurrentPlayer() != GameState.Player.P2 || lethalOpener(null, broken) == null);
		}
		if (!AbilityTiming.onlyHitsItsChoice(text))
			return (!ability.breakZoneCosts().isEmpty() || ability.crystalCost() > 0) && ActionResolver.chooseTargetDamageAmount(text) > 0
					&& abilityHarmsChosenTarget(ability) && breaksNothing(ability, source, 1);
		TargetSpec spec = ActionResolver.targetSpec(text, source);
		if (spec == null || spec.selfOnly()) return false;
		if (spendsForGood(ability))
			return !(AbilityTiming.dullsWhatItHits(text) && attacksAfter(ability, source)) && breaksNothing(ability, source, 1);
		if (!(ability.requiresDull() && mw.p2ForwardCards.contains(source)) && ability.dullForwardCosts().isEmpty()) return false;
		if (attacksAfter(ability, source) || !breaksNothing(ability, source, usesLeft(ability))) return false;
		return p1Combatants().stream().noneMatch(t -> {
			DamageForecast.Hit hit = hitOf(ability, source, t);
			return hit != null && followUpFinishes(t, hit.damage() + hit.powerLost(), source);
		});
	}

	/** Whether {@code ability}'s cost takes a card, Crystals or counters, or keeps its own card dull through P2's next turn (1-013H Sazh). */
	private static boolean spendsForGood(ActionAbility ability) {
		return ability.isSpecial() || ability.crystalCost() > 0 || ability.selfMillCost() > 0 || !ability.breakZoneCosts().isEmpty()
				|| !ability.discardCosts().isEmpty() || !ability.removeFromGameCosts().isEmpty() || !ability.returnToHandCosts().isEmpty()
				|| !ability.counterCosts().isEmpty() || AbilityTiming.KEEPS_ITSELF_DULL.matcher(ability.effectText()).find();
	}

	/** How often P2 could use {@code ability} now on the cards it dulls ("Dull 2 active Job Moogle", 24-097C), at least once. */
	private int usesLeft(ActionAbility ability) {
		if (ability.requiresDull() || ability.oncePerTurn()) return 1;
		return Math.max(1, ability.dullForwardCosts().stream()
				.mapToInt(c -> mw.autoAbilityTriggers.dullCostPayers(c, false).size() / Math.max(1, c.count())).min().orElse(1));
	}

	/**
	 * What {@code ability} of {@code source}'s would deal P1's card at {@code t}: {@link DamageForecast}'s answer, with the card
	 * P2 would discard for it, or the number it prints; {@code null} where neither can be told. An 《X》 is taken at the most
	 * P2 could pay (3-004H Garland).
	 */
	private DamageForecast.Hit hitOf(ActionAbility ability, CardData source, ForwardTarget t) {
		Consumer<GameContext> effect = ActionResolver.parse(ability.effectText(), source, ability.hasXCost() ? mostXFor(ability, source) : 0);
		DamageForecast.Hit hit = effect == null ? null
				: DamageForecast.on(t, effect, new GameContextImpl(mw, false, false), discardedFor(ability, source), ability.selfMillCost());
		if (hit != null) return hit;
		int damage = ActionResolver.chooseTargetDamageAmount(ability.effectText()), loss = ActionResolver.chooseTargetPowerLoss(ability.effectText());
		return damage > 0 || loss > 0 ? new DamageForecast.Hit(damage, loss) : null;
	}

	/** The card of P2's hand the first discard in {@code ability}'s cost would take, or {@code null}. */
	private CardData discardedFor(ActionAbility ability, CardData source) {
		if (ability.discardCosts().isEmpty()) return null;
		List<CardData> hand = mw.gameState.getP2Hand();
		int special = ability.isSpecial() ? p2SpecialCostPayerSlot(source) : -1;
		return mw.autoAbilityTriggers.discardCostPayerIdxs(ability, source, ability.discardCosts().get(0), hand,
				special < 0 ? Set.of() : Set.of(special)).stream().findFirst().map(hand::get).orElse(null);
	}

	/** Whether {@code times} of {@code hit}, aimed at P1's Forward at {@code t}, break it, or whoever takes its damage. */
	private boolean breaks(DamageForecast.Hit hit, ForwardTarget t, int times) {
		if (stepsOut(t)) return false;
		return hit.powerLost() > 0
				? mw.fieldForwardBreakableBy(true, t.zone(), t.idx(), times * (hit.powerLost() + hit.damage()))
				: mw.damageResolver.breaksTaker(t, times * hit.damage());
	}

	/**
	 * Whether no P1 Forward that {@code ability} of {@code source}'s can choose would break under {@code times} of it; never
	 * where that cannot be told. Optimistic by design: it reads raw power and damage ({@link DamageResolver#breaksTaker}), so
	 * a shielded Forward still counts as a kill.
	 */
	private boolean breaksNothing(ActionAbility ability, CardData source, int times) {
		for (ForwardTarget t : p1Combatants()) {
			if (!choiceReaches(ability.effectText(), source, t, ability.isSpecial())) continue;
			DamageForecast.Hit hit = hitOf(ability, source, t);
			if (hit == null || breaks(hit, t, times)) return false;
		}
		return true;
	}

	/**
	 * The dearest P1 Forward {@code ability} of {@code source}'s breaks by an amount it does not print — a counted one, or
	 * more of it under a condition — which the choice itself cannot see; {@code null} when there is none.
	 */
	private CardData brokenByWhatItCounts(ActionAbility ability, CardData source) {
		if (!AbilityTiming.onlyHitsItsChoice(ability.effectText())) return null;
		int damage = ActionResolver.chooseTargetDamageAmount(ability.effectText()), loss = ActionResolver.chooseTargetPowerLoss(ability.effectText());
		return p1Combatants().stream().filter(t -> choiceReaches(ability.effectText(), source, t, ability.isSpecial())).filter(t -> {
			DamageForecast.Hit hit = hitOf(ability, source, t);
			return hit != null && (hit.damage() != damage || hit.powerLost() != loss) && breaks(hit, t, 1);
		}).max(Comparator.comparingInt(this::costOf)).map(mw.autoAbilityTriggers::fieldCardData).orElse(null);
	}

	/** "Deal N damage to all the Forwards opponent controls and M damage to [the source]." */
	private static final Pattern SWEEP_THAT_HURTS_SOURCE = Pattern.compile(
			"(?i)^(?<sweep>Deal\\s+\\d+\\s+damage\\s+to\\s+all\\s+the\\s+Forwards\\s+opponent\\s+controls)"
			+ "\\s+and\\s+(?<own>\\d+)\\s+damage\\s+to\\s+(?<name>[^.]+)\\.?$");

	/**
	 * True when {@code ability} damages {@code source} along with P1's Forwards — 5-115C Dark Knight's "Deal
	 * 1000 damage to all the Forwards opponent controls and 2000 damage to Dark Knight." — and what it breaks
	 * of P1's costs no more than what it breaks of P2's. Breaking nothing on either side is held too: the
	 * damage left on the source is what P1's next attack or Summon finishes it with.
	 */
	boolean p2ShouldHoldSweepThatHurtsSource(ActionAbility ability, CardData source) {
		Matcher m = SWEEP_THAT_HURTS_SOURCE.matcher(ability.effectText().trim());
		if (!m.matches() || !m.group("name").trim().equalsIgnoreCase(source.name())) return false;
		int gained = mw.damageResolver.sweepBreaks(p1Combatants(), AutoAbilityTriggers.damageToAllOpposing(m.group("sweep")))
				.stream().filter(ForwardTarget::isP1).mapToInt(this::costOf).sum();
		int idx = mw.p2ForwardCards.indexOf(source);
		ForwardTarget self = idx < 0 ? null : new ForwardTarget(false, idx, ForwardTarget.CardZone.FORWARD);
		int lost = self != null && mw.damageResolver.breaksTaker(self, Integer.parseInt(m.group("own"))) ? costOf(takerOf(self)) : 0;
		return gained <= lost;
	}

	/** "Deal 2000 damage for each Backup your opponent controls to …" (19-039R Emerald Weapon), "Deal 1000 damage for every 2 Characters you control to …" (20-110H Hippokampos), or doubled this turn (19-129S Vanille). */
	private static final Pattern COUNTED_SWEEP = Pattern.compile("(?i)^(?<twice>During\\s+this\\s+turn,\\s+if\\s+a\\s+Forward\\s+opponent\\s+controls\\s+is\\s+dealt\\s+damage,"
			+ "\\s+double\\s+the\\s+damage\\s+instead\\.\\s+)?Deal\\s+(?<n>\\d+)\\s+damage(?:\\s+for\\s+(?:each|every\\s+(?<group>\\d+))\\s+(?<type>Backup|Forward|Character|Monster)s?"
			+ "\\s+(?:(?<own>you\\s+control)|your\\s+opponent\\s+controls))?\\s+to\\s+all\\s+the\\s+Forwards\\s+opponent\\s+controls\\.");

	/** The damage {@code text}, a sweep of P1's Forwards ({@link AutoAbilityTriggers#damageToAllOpposing} or {@link #COUNTED_SWEEP}), deals each as the board stands; -1 for any other text. */
	private int sweepOf(String text) {
		int printed = AutoAbilityTriggers.damageToAllOpposing(text);
		if (printed > 0) return printed;
		Matcher m = COUNTED_SWEEP.matcher(text.trim());
		if (!m.find() || m.group("twice") == null && m.group("type") == null) return -1;
		int each = Integer.parseInt(m.group("n")) * (m.group("twice") == null ? 1 : 2);
		if (m.group("type") == null) return each;
		String type = m.group("type").toLowerCase(Locale.ROOT);
		int count = (int) mw.fieldCards(m.group("own") == null).stream().filter(c -> switch (type) {
			case "backup"  -> c.isBackup();
			case "forward" -> c.isForward();
			case "monster" -> c.countsAsMonster();
			default        -> true;
		}).count();
		return each * (m.group("group") == null ? count : count / Integer.parseInt(m.group("group")));
	}

	/** "Break all the Forwards opponent controls." (5-012H Vermilion Bird l'Cie Caetuna). */
	private static final Pattern BREAKS_ALL_OPPOSING_FORWARDS =
			Pattern.compile("(?i)^Break\\s+all\\s+the\\s+Forwards\\s+opponent\\s+controls\\b");

	/**
	 * True when {@code ability} costs two or more cards of a type off P2's own field ("put 4
	 * Characters into the Break Zone", 14-106H Golbez) and buys less than they are worth, both sides
	 * measured in printed cost. What it buys is the dearest of P1's cards its choice may take — only
	 * those the damage would break, for a damage ability — or every P1 Forward for a sweep, or
	 * {@code source} for an ability that plays it from the Break Zone. Anything else has no price, and
	 * is held.
	 *
	 * <p>So is one that costs a single card, of a type (26-123L Zodiark) or {@code source} itself (27-117R Onion Knight),
	 * where all it is for is to take one of P1's off the field ({@link #TAKES_THE_CHOSEN_OFF}); but not where that
	 * Forward is the one between P2 and lethal. And one that costs {@code source} for a card out of the Break Zone (24-085C Mid).
	 */
	boolean p2ShouldHoldCostlySacrifice(ActionAbility ability, CardData source) {
		List<BreakZoneCost> typed = ability.breakZoneCosts().stream().filter(bz -> bz.name().isEmpty()).toList();
		int cards = typed.stream().mapToInt(BreakZoneCost::count).sum();
		boolean itself = ability.breakZoneCosts().stream().anyMatch(bz -> source.name().equalsIgnoreCase(bz.name())) || breaksItselfToo(ability.effectText(), source);
		if (cards < 2) {
			String text = ability.effectText().trim();
			int drawn = itself && cards == 0 ? cardsDrawnNet(text, source) : -1;
			if (drawn >= 0)
				return CP_PER_CARD * (drawn - ability.discardCosts().stream().mapToInt(DiscardCost::count).sum()) < worthOnField(source) - bringsInLeaving(source);
			boolean empties = EMPTIES_AND_DRAWS.matcher(text).find();
			boolean recovers = itself && RECOVERS_CARDS.matcher(text).matches();
			if (cards == 0 && !itself || !empties && !recovers && !(cards == 1 && playsItself(text, source)) && (!TAKES_THE_CHOSEN_OFF.matcher(text).find() || DRAWS.matcher(text).find())
					|| opensTheWay(ability, source)) return false;
		}
		int paid = !itself || cards >= 2 ? 0 : worthOnField(source) - bringsInLeaving(source);
		for (ForwardTarget t : mw.autoAbilityTriggers.autoResolveBzTargets(source, typed, false))
			paid += costOf(t);
		return costBoughtBy(ability, source) < paid;
	}

	/** Whether {@code text} breaks {@code source} along with what it chooses: "Break it and Lightning." (19-082H) */
	private static boolean breaksItselfToo(String text, CardData source) {
		return Pattern.compile("(?i)\\bbreak\\s+it\\s+and\\s+" + Pattern.quote(source.name()) + "\\.").matcher(text).find();
	}

	/** Whether {@code text}, an ability of {@code source}'s, plays {@code source}: "Play Mira onto the field dull." (20-102L) */
	private static boolean playsItself(String text, CardData source) {
		String self = "Play " + source.name() + " onto the field";
		return text.trim().regionMatches(true, 0, self, 0, self.length());
	}

	private static final Pattern DRAWS = Pattern.compile("(?i)\\bdraw\\s+\\d");

	/** "Draw 2 cards, then discard 1 card." (26-101C Aila), with more under a condition (17-111C Chemist) or a count (20-120C Fisher), and nothing more. */
	private static final Pattern ONLY_DRAWS = Pattern.compile("(?i)^Draw\\s+(?<n>\\d+)\\s+cards?"
			+ "(?:\\s+for\\s+every\\s+(?<every>\\d+)\\s+(?<element>\\w+)\\s+cards\\s+in\\s+your\\s+Break\\s+Zone)?"
			+ "(?:,\\s+then\\s+(?:discard|place)\\s+(?<back>\\d+)\\s+cards?(?:\\s+from\\s+your\\s+hand(?:\\s+at\\s+the\\s+bottom\\s+of\\s+your\\s+deck)?)?)?\\."
			+ "(?:\\s+If\\s+you\\s+have\\s+received\\s+a\\s+point\\s+of\\s+damage\\s+this\\s+turn,\\s+draw\\s+(?<hurt>\\d+)\\s+cards?,\\s+then\\s+discard\\s+(?<hurtback>\\d+)\\s+cards?\\s+instead\\.)?"
			+ "(?:\\s*You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+[^.]*\\.)*\\s*$");

	/** How many cards more {@code text}, of an ability that puts {@code source} into the Break Zone, leaves P2 with in hand where drawing is all it does; -1 for any other text. */
	private int cardsDrawnNet(String text, CardData source) {
		Matcher m = ONLY_DRAWS.matcher(text);
		if (!m.matches()) return -1;
		boolean hurt = m.group("hurt") != null && mw.turn(false).receivedDamageThisTurn;
		int n = Integer.parseInt(m.group(hurt ? "hurt" : "n"));
		if (m.group("every") != null)
			n *= (int) Stream.concat(mw.gameState.getP2BreakZone().stream(), Stream.of(source)).filter(c -> c.containsElement(m.group("element"))).count()
					/ Integer.parseInt(m.group("every"));
		String back = m.group(hurt ? "hurtback" : "back");
		return Math.max(0, n - (back == null ? 0 : Integer.parseInt(back)));
	}

	/**
	 * "Choose 1 Forward in your Break Zone. Add it to your hand." and nothing more, unless group {@code played} is played instead (24-085C Mid), or
	 * {@code n} of them for a point of damage (19-065C The Deathlord).
	 */
	private static final Pattern RECOVERS_CARDS = Pattern.compile("(?i)^Choose\\s+(?:up\\s+to\\s+)?(?<n>\\d+)\\s+[^.]*\\bin\\s+your\\s+Break\\s+Zone\\.\\s+Add\\s+(?:it|them)\\s+to\\s+your\\s+hand\\."
			+ "(?:\\s+[^.]+?\\s+deals\\s+you\\s+1\\s+point\\s+of\\s+damage\\.)?"
			+ "(?:\\s+If\\s+it\\s+is\\s+a\\s+Card\\s+Name\\s+(?<played>[^.,]+),\\s+play\\s+it\\s+onto\\s+the\\s+field\\s+instead\\.)?"
			+ "(?:\\s*You\\s+can\\s+only\\s+use\\s+this\\s+ability\\s+[^.]*\\.)*\\s*$");

	/** "Remove all the cards in your opponent's Break Zone from the game. Draw 1 card." (26-123L Zodiark) */
	private static final Pattern EMPTIES_AND_DRAWS = Pattern.compile(
			"(?i)^Remove\\s+all\\s+the\\s+cards\\s+in\\s+your\\s+opponent's\\s+Break\\s+Zone\\s+from\\s+the\\s+game\\.\\s+Draw\\s+1\\s+card\\.");

	/** "Choose 1 Forward …", or any other Character, and it is broken, returned to hand, put into the deck, removed from the game, or damaged or weakened by a printed number. */
	private static final Pattern TAKES_THE_CHOSEN_OFF = Pattern.compile("(?i)^Choose\\s+1\\s+(?![^.]*\\b(?:you\\s+control|Break\\s+Zone)\\b)[^.]*\\b(?:Forward|Monster|Character|Backup)\\b[^.]*\\.\\s+(?:Break\\s+it(?:\\s+and\\s+[^.]+)?\\."
			+ "|Return\\s+it\\s+to\\s+its\\s+owner's\\s+hand\\.|Remove\\s+it\\s+from\\s+the\\s+game\\.|Put\\s+it\\s+at\\s+the\\s+(?:top|bottom)\\s+of\\s+its\\s+owner's\\s+deck\\."
			+ "|Deal\\s+it\\s+(?:\\d+\\s+damage|damage\\s+equal\\s+to\\s+[^.]+?'s\\s+power)\\.|It\\s+loses\\s+\\d+\\s+power\\s+until\\s+the\\s+end\\s+of\\s+the\\s+turn\\.)");

	private static final Pattern DEALS_ITS_POWER = Pattern.compile("(?i)\\bDeal\\s+it\\s+damage\\s+equal\\s+to\\b");

	/** What {@code own}, on P2's field, is worth to it where something would have it leave: a Backup by the CP it goes on making, one {@link #beyondSaving} nothing. */
	int worthOnField(CardData own) {
		if (beyondSaving.contains(own)) return 0;
		return own.isBackup() ? CP_PER_CARD * backupsWorth(1) : own.cost();
	}

	/** What {@code own} costs P2 where its own ability spends it to win a battle, answer an effect or sweep: its printed cost, but no more than {@link #worthOnField}. */
	private int givenUp(CardData own) { return Math.min(own.cost(), worthOnField(own)); }

	/** Whether taking one of the Forwards {@code ability} of {@code source}'s can choose out of the way lets P2 force lethal, as it cannot now. */
	private boolean opensTheWay(ActionAbility ability, CardData source) {
		return attacksToCome() && mw.gameState.getCurrentPlayer() == GameState.Player.P2 && lethalOpener() == null
				&& p1Combatants().stream().filter(t -> choiceReaches(ability.effectText(), source, t, ability.isSpecial()))
						.anyMatch(t -> lethalOpener(null, Set.of(t)) != null);
	}

	/** The cost of the card {@code source} has P2 play from hand as it leaves the field (27-117R Onion Knight), or 0. */
	private int bringsInLeaving(CardData source) {
		return source.autoAbilities().stream().filter(fa -> fa.triggerCard().equalsIgnoreCase(source.name())
						&& (fa.trigger().contains("leaves the field") || fa.trigger().contains("break zone")))
				.map(fa -> ActionResolverHand.bestPlayableFromHand(fa.effectText().trim().replaceFirst("(?i)^you\\s+may\\s+", ""), 0))
				.filter(Objects::nonNull).map(pick -> pick.apply(new GameContextImpl(mw, false, false))).filter(Objects::nonNull)
				.mapToInt(CardData::cost).max().orElse(0);
	}

	private int costBoughtBy(ActionAbility ability, CardData source) {
		String text = ability.effectText().trim();
		if (BREAKS_ALL_OPPOSING_FORWARDS.matcher(text).find())
			return p1Combatants().stream().mapToInt(this::costOf).sum();
		if (playsItself(text, source)) return source.cost();
		if (EMPTIES_AND_DRAWS.matcher(text).find())
			return CP_PER_CARD + (mw.gameState.getP1BreakZone().stream().allMatch(c -> mw.bzCardProtectedFromOppRfg(c, true)) ? 0 : 1);
		TargetSpec spec = ActionResolver.targetSpec(text, source);
		Matcher recovers = RECOVERS_CARDS.matcher(text);
		if (spec != null && recovers.matches())
			return mw.eligibleAbilityChoiceTargets(spec, ability, source, false).stream().map(t -> mw.gameState.getP2BreakZone().get(t.idx()))
					.mapToInt(c -> c.cost() + (recovers.group("played") != null && CardFilters.meetsCardNameFilter(c, recovers.group("played")) ? CP_PER_CARD : 0))
					.boxed().sorted(Comparator.reverseOrder()).limit(Integer.parseInt(recovers.group("n"))).mapToInt(Integer::intValue).sum();
		if (spec == null || spec.zone() != null || spec.selfOnly()) return 0;
		boolean damage = ActionResolver.chooseTargetDamageAmount(text) > 0 || DEALS_ITS_POWER.matcher(text).find();
		boolean hits = damage || ActionResolver.chooseTargetPowerLoss(text) > 0;
		return mw.eligibleAbilityChoiceTargets(spec, ability, source, false).stream()
				.filter(t -> t.isP1() && !stepsOut(t) && !fizzles(t, source))
				.filter(t -> {
					DamageForecast.Hit hit = hits ? hitOf(ability, source, t) : null;
					return hit == null || breaks(hit, t, 1);
				})
				.map(t -> damage ? takerOf(t) : t).distinct()
				// A Monster is worth more than its cost, for the ability it goes on having.
				.map(t -> costOf(t) + (t.zone() == ForwardTarget.CardZone.MONSTER ? 1 : 0)).sorted(Comparator.reverseOrder())
				.limit(Math.max(1, spec.maxCount())).mapToInt(Integer::intValue).sum();
	}

	/** How many battles a Forward is taken to fight for its printed cost: each it misses is worth that share of it. */
	private static final double BATTLES_FOR_ITS_COST = 4;

	/** Whether the turn player has attacks left to declare this turn. */
	private boolean attacksToCome() {
		GameState.GamePhase phase = mw.gameState.getCurrentPhase();
		return phase == GameState.GamePhase.MAIN_1 || phase == GameState.GamePhase.ATTACK;
	}

	/**
	 * What a Dull and Freeze costs the controller of the card at {@code t}, in CP; {@code dull}: it is dull by then. It
	 * stays dull through its controller's next turn and the one after. A Forward misses an attack and a block by that,
	 * and while it is active the battles before them as well ({@link #BATTLES_FOR_ITS_COST}). A Backup or a Monster
	 * misses its next turn, and the rest of this one if it is active on its controller's.
	 */
	double heldWorth(ForwardTarget t, boolean dull) {
		boolean active = !dull && mw.fieldSlotStateAt(t) == CardState.ACTIVE, p2sTurn = mw.gameState.getCurrentPlayer() == GameState.Player.P2;
		boolean itsTurn = t.isP1() != p2sTurn;
		int missed = !active && mw.fieldSlotFrozenAt(t) ? 0 : 1;
		if (t.zone() != ForwardTarget.CardZone.FORWARD) return missed + (active && itsTurn ? 1 : 0);
		missed *= 2;
		boolean fightsNow = active && attacksToCome() && (!p2sTurn || (itsTurn ? p2AttackSlots().contains(t) : !p2AttackSlots().isEmpty()));
		if (fightsNow) missed++;
		if (active && itsTurn) missed++;
		return missed * costOf(t) / BATTLES_FOR_ITS_COST;
	}

	/**
	 * The {@code owed} of P2's {@code own} to be Dulled and Frozen with P1's {@code theirs}: those it misses least
	 * ({@link #heldWorth}), but none that can still attack where its attackers then force lethal. Backups in
	 * {@code dulls} are dull by then.
	 */
	List<ForwardTarget> ownToHoldDown(List<ForwardTarget> theirs, List<ForwardTarget> own, int owed, List<Integer> dulls) {
		List<ForwardTarget> least = own.stream().sorted(Comparator.comparingDouble(t -> heldWorth(t, dulledFor(t, dulls)))).toList();
		if (attacksToCome() && mw.gameState.getCurrentPlayer() == GameState.Player.P2) {
			List<ForwardTarget> attackers = p2AttackSlots(), home = least.stream().filter(t -> !attackers.contains(t)).limit(owed).toList();
			if (home.size() == owed && lethalOpener(null, union(theirs, home)) != null) return home;
		}
		return least.stream().limit(owed).toList();
	}

	private static boolean dulledFor(ForwardTarget t, List<Integer> dulls) {
		return t.zone() == ForwardTarget.CardZone.BACKUP && dulls.contains(t.idx());
	}

	private static Set<ForwardTarget> union(List<ForwardTarget> a, List<ForwardTarget> b) {
		Set<ForwardTarget> out = new HashSet<>(a);
		out.addAll(b);
		return out;
	}

	/**
	 * Why P2 should turn down an offer to Dull and Freeze {@code theirs}, all of P1's cards it can choose, that has to
	 * take {@code owed} of P2's {@code own} as well (20-029C Jihl Nabaat, 23-028L Cecil), or {@code null} when it should
	 * take it. Forcing lethal this turn, or keeping P1 from it on the next, settles that; otherwise what P1 misses
	 * ({@link #heldWorth}) has to be more than P2 gives up: the same of its own cards, the CP it pays with the Backups
	 * in {@code dulls} and the hand cards in {@code discards}, and a card for each point of {@code damage} it takes.
	 */
	String whyNotHoldOwnToo(List<ForwardTarget> theirs, List<ForwardTarget> own, int owed, List<Integer> dulls, List<Integer> discards, int damage) {
		List<ForwardTarget> given = ownToHoldDown(theirs, own, owed, dulls);
		AbilityCp cp = new AbilityCp(dulls, discards, Map.of());
		int price = CP_PER_CARD * (cardsSpent(cp) + damage);
		if (mw.gameState.getCurrentPlayer() == GameState.Player.P2) {
			Set<ForwardTarget> down = union(theirs, given);
			if (attacksToCome() && lethalOpener() == null && lethalOpener(null, down) != null) return null;
			boolean losing = p1ForcesLethalNextTurn(List.of());
			boolean loses  = p1ForcesLethalNextTurn(down.stream().map(mw.autoAbilityTriggers::fieldCardData).toList(), null, damage);
			if (losing != loses) return losing ? null : "it would let you force lethal next turn";
			if (!dulls.isEmpty() || !discards.isEmpty()) price += Math.max(0, castWorth(findPlayPlan()) - castWorth(castAfterPaying(cp)));
		}
		double gains = theirs.stream().mapToDouble(t -> heldWorth(t, false)).sum(), gives = price;
		for (ForwardTarget t : given) gives += heldWorth(t, dulledFor(t, dulls));
		return gains > gives ? null : String.format(Locale.ROOT, "holding down %s is worth %.1f CP and would cost it %.1f",
				theirs.stream().map(t -> mw.autoAbilityTriggers.fieldCardData(t).name()).collect(Collectors.joining(" and ")), gains, gives);
	}

	private int costOf(ForwardTarget t) {
		CardData card = mw.fieldCardDataOrNull(t);
		return card == null ? 0 : card.cost();
	}

	/**
	 * True when {@code ability} would spend Crystals on one Forward that a sweep on the same card
	 * could spend better: 21-004L Cyan's 《C》 "Choose 1 Forward. Deal it 3000 damage." beside her
	 * 《C》×5 "Deal 9000 damage to all the Forwards opponent controls." Held while the sweep can be
	 * used now, would break more of P1's Forwards than the one shot can (two or more), and the shot
	 * would leave too few Crystals to pay for it. A shot that leaves enough is not held: both can be
	 * had.
	 *
	 * <p>The sweep's other costs are read off {@link MainWindow#canActivateAbility}.
	 */
	boolean p2SavesCrystalsForSweep(ActionAbility ability, CardData card, CardState state, int playedTurn) {
		if (ability.crystalCost() <= 0 || ActionResolver.chooseTargetDamageAmount(ability.effectText()) <= 0)
			return false;
		int left = mw.playerCrystals(false) - ability.crystalCost();
		for (ActionAbility other : card.actionAbilities()) {
			int sweep = AutoAbilityTriggers.damageToAllOpposing(other.effectText());
			if (sweep <= 0 || other.crystalCost() <= 0 || left >= other.crystalCost()) continue;
			if (!mw.canActivateAbility(other, false, state, playedTurn, card, false)) continue;
			if (p1ForwardsSweptBy(sweep) >= 2) return true;
		}
		return false;
	}

	/**
	 * How many P1 Forwards (and Monsters acting as one) {@code damage} to each of them would break
	 * ({@link DamageResolver#sweepBreaks}); as optimistic as {@link #breaksNothing}.
	 */
	private int p1ForwardsSweptBy(int damage) {
		return (int) mw.damageResolver.sweepBreaks(p1Combatants(), damage).stream().filter(ForwardTarget::isP1).count();
	}

	/** P1's Forwards, and its Monsters and Backups acting as one, as targets. */
	private List<ForwardTarget> p1Combatants() { return mw.slotsOfType(true, true, false, false); }

	// ── Shots that break together: a Crystal-cost damage ability used more than once ──

	/** {@code count} shots of one damage ability, which break {@code target} between them. */
	record Shots(CardData target, int count) {}

	/**
	 * The P1 Forward that {@code ability}'s shots break between them this turn though one alone does
	 * not — 21-004L Cyan's 《C》 "Choose 1 Forward. Deal it 3000 damage.", three times into a 9000 —
	 * with how many it takes; or {@code null}. Damage stays until the end of the turn, so the shots
	 * add up.
	 *
	 * <p>Only an ability paid for in Crystals alone and usable more than once a turn, so each shot
	 * costs the same and the Crystals P2 holds say how many it has; and only a Forward P1 has no way
	 * to save as far as P2 can see ({@link #p1CanAvoidShots}): an answer after the first shot loses
	 * every Crystal spent before it. The dearest such Forward, then the one the fewest shots break.
	 * As optimistic as {@link #breaksNothing} about what each shot deals, but a Forward
	 * with any damage protection standing on it is never one.
	 */
	Shots shotsBreakTogether(ActionAbility ability, CardData source) {
		int damage = ActionResolver.chooseTargetDamageAmount(ability.effectText());
		if (damage <= 0 || ability.oncePerTurn() || !paidInCrystalsAlone(ability)) return null;
		if (!abilityHarmsChosenTarget(ability)) return null;
		int most = mw.playerCrystals(false) / ability.crystalCost();
		if (most < 2) return null;
		ForwardTarget shooter = mw.findFieldTarget(source, false);
		Shots best = null;
		for (ForwardTarget t : p1Combatants()) {
			if (stepsOut(t) || !takerOf(t).equals(t)) continue;   // the shots are not dealt to it; whoever takes them is looked at itself
			if (mw.fieldForwardBreakableBy(true, t.zone(), t.idx(), damage)) continue;   // one shot is enough
			int needed = 2;
			while (needed <= most && !mw.fieldForwardBreakableBy(true, t.zone(), t.idx(), needed * damage)) needed++;
			if (needed > most) continue;
			CardData card = mw.autoAbilityTriggers.fieldCardData(t);
			if (card == null) continue;
			if (best != null && (card.cost() < best.target().cost()
					|| (card.cost() == best.target().cost() && needed >= best.count()))) continue;
			if (!choiceReaches(ability.effectText(), source, t, ability.isSpecial())) continue;
			if (p1CanAvoidShots(t, shooter, new StackEntry(source, ability, false, 0, List.of(t)))) continue;
			best = new Shots(card, needed);
		}
		return best;
	}

	/** Whether {@code a} costs Crystals and nothing else — no CP, no Dull, no card. */
	private static boolean paidInCrystalsAlone(ActionAbility a) {
		return a.crystalCost() > 0 && !a.requiresDull() && !a.isSpecial() && a.selfMillCost() == 0 && !a.hasXCost()
				&& a.cpCost().isEmpty() && a.breakZoneCosts().isEmpty() && a.discardCosts().isEmpty()
				&& a.removeFromGameCosts().isEmpty() && a.returnToHandCosts().isEmpty() && a.counterCosts().isEmpty()
				&& a.dullForwardCosts().isEmpty() && a.bottomOfDeckCostCardName() == null && a.revealCost() == null;
	}

	/**
	 * Whether P1 has a way to keep shots at its Forward at {@code target} from breaking it, as far as
	 * P2 can see: the board, and the plays {@link #forEachKnownP1Play} knows of, never a card P2 has
	 * not seen. Read wide on purpose, since a way missed costs every Crystal spent before it:
	 * <ul>
	 *   <li>on the Forward: "cannot be broken", or any damage protection standing on it
	 *       ({@link DamageResolver#protections}), even one the shots would pass through;</li>
	 *   <li>on P1's field: an auto-ability that answers its Forward being chosen by P2 ("When … is
	 *       chosen by your opponent's Summon or ability, …"), on the Forward itself or for every
	 *       Forward P1 controls;</li>
	 *   <li>a known play that reaches the Forward with power, a damage shield, "cannot be broken" or a
	 *       return to hand, or that breaks the {@code shooter}, so no shot follows;</li>
	 *   <li>a cancel that would take {@code shot} once it is on the Stack ({@link #p1CouldCancel}).</li>
	 * </ul>
	 */
	private boolean p1CanAvoidShots(ForwardTarget target, ForwardTarget shooter, StackEntry shot) {
		CardData card = mw.autoAbilityTriggers.fieldCardData(target);
		if (card == null) return true;
		if (mw.fieldForwardTrait(true, target.zone(), target.idx(), CardData.Trait.CANNOT_BE_BROKEN)) return true;
		DamageResolver.DamageProtections shields = mw.damageResolver.protections(true, target.zone(), target.idx());
		if (!shields.zeroed().isEmpty() || !shields.reduced().isEmpty()) return true;
		if (answersBeingChosen(card)) return true;
		boolean[] avoids = { false };
		forEachKnownP1Play((what, text, source, special, spendsItself) -> {
			if (avoids[0] || text == null) return;
			boolean saves = SAVES_FROM_DAMAGE.matcher(text).find()
					&& (ALL_YOUR_FORWARDS.matcher(text).find() || choiceReaches(text, source, target, special, true));
			boolean stopsShooter = shooter != null && Removal.of(text) instanceof Removal r
					&& !stepsOut(shooter) && choiceReaches(text, source, shooter, special, true) && removalBreaks(r, shooter, 0);
			if (saves || stopsShooter) avoids[0] = true;
		});
		return avoids[0] || p1CouldCancel(shot);
	}

	/** Whether an auto ability on P1's field answers P2 choosing its {@code card}: that card's own, or one for every Forward P1 controls. */
	private boolean answersBeingChosen(CardData card) {
		return p1FieldCards().stream().anyMatch(c -> c.textEn() != null && ANSWERS_BEING_CHOSEN.matcher(c.textEn()).find()
				&& (c == card || EVERY_FORWARD_CHOSEN.matcher(c.textEn()).find()));
	}

	/**
	 * Whether P1 could cancel {@code shot} once it is on the Stack, as far as P2 can see: an action
	 * ability on its field, or a Summon it has revealed, whose cancel would take it — read with the
	 * predicates the activation gate itself applies ({@link MainWindow#canActivateAbility}) — and that
	 * it could pay for. Asked apart from {@link #forEachKnownP1Play}, which visits only what P1 could
	 * use now: a cancel is usable only once something is on the Stack for it to take.
	 */
	private boolean p1CouldCancel(StackEntry shot) {
		int hand = mw.gameState.getP1Hand().size();
		if (!mw.p1CastLimitReached() && !mw.summonCastingBanned(true))
			for (CardData c : mw.shownInHand(true))
				if (c.isSummon() && p1Cancels(c.summonEffect(), c, shot) && !mw.summonCastBlocked(c, true)
						&& p1CouldPay(mw.castCostFor(c, true), hand - 1)) return true;
		for (int i = 0; i < mw.p1ForwardCards.size(); i++)
			if (fieldCardCouldCancel(mw.p1ForwardCards.get(i), mw.p1ForwardStates.get(i), shot, hand)) return true;
		for (int i = 0; i < mw.p1BackupCards.length; i++)
			if (fieldCardCouldCancel(mw.p1BackupCards[i], mw.p1BackupStates[i], shot, hand)) return true;
		for (int i = 0; i < mw.p1MonsterCards.size(); i++)
			if (fieldCardCouldCancel(mw.p1MonsterCards.get(i), mw.p1MonsterStates.get(i), shot, hand)) return true;
		return false;
	}

	/** Whether an action ability of P1's {@code card}, in {@code state}, could cancel {@code shot}; {@code hand} is P1's hand size. */
	private boolean fieldCardCouldCancel(CardData card, CardState state, StackEntry shot, int hand) {
		if (card == null || mw.lostAbilitiesCards.contains(card)) return false;
		for (ActionAbility a : mw.autoAbilityTriggers.actingAbilities(card, true)) {
			if (!p1Cancels(a.effectText(), card, shot)) continue;
			if (a.requiresDull() && state != CardState.ACTIVE) continue;
			if (a.crystalCost() > mw.playerCrystals(true)) continue;
			if (p1CouldPay(a.cpCost().size(), hand)) return true;
		}
		return false;
	}

	/**
	 * Whether {@code text}, P1's cancel on {@code source}, would take {@code shot}. A cancel P2 could
	 * pay to keep ("unless …") still counts: it would cost P2 more than the shot.
	 */
	private boolean p1Cancels(String text, CardData source, StackEntry shot) {
		if (text == null || !cancelCanTake(text, shot)) return false;
		Predicate<StackEntry> filter = ActionResolver.stackCancelFilter(text, true);
		if (filter != null && filter.test(shot) && mw.cancelChoiceClause(text, true).test(shot)) return true;
		Predicate<StackEntry> choosingSelf = ActionResolver.opponentAbilityChoosingSelf(text, source, true);
		return choosingSelf != null && choosingSelf.and(mw.stackEntryChoosing(source)).test(shot);
	}

	/** The cards on P1's field, every zone. */
	private List<CardData> p1FieldCards() {
		List<CardData> out = new ArrayList<>();
		for (CardData c : mw.p1ForwardCards) if (c != null) out.add(c);
		for (CardData c : mw.p1BackupCards)  if (c != null) out.add(c);
		for (CardData c : mw.p1MonsterCards) if (c != null) out.add(c);
		return out;
	}

	/** "… is/are chosen by your opponent's …" — an auto-ability that answers a choice of P2's. */
	private static final Pattern ANSWERS_BEING_CHOSEN =
			Pattern.compile("(?i)\\b(?:is|are)\\s+chosen\\s+by\\s+your\\s+opponent'?s\\b");

	/** "… Forwards you control are chosen …" — the answer covers every Forward its controller has. */
	private static final Pattern EVERY_FORWARD_CHOSEN = Pattern.compile("(?i)\\bForwards\\s+you\\s+control\\s+are\\s+chosen\\b");

	/** Words of a play that would keep a Forward from being broken by damage. */
	private static final Pattern SAVES_FROM_DAMAGE = Pattern.compile("(?i)\\+\\d+\\s+power|damage\\b[^.]*?\\bbecomes\\s+0"
			+ "|reduce\\s+the\\s+damage|cannot\\s+be\\s+broken|return\\s+(?:it|them)\\s+to\\s+(?:its|their)\\s+owners?'?\\s+hands?");

	/** "All the Forwards you control …" — a play that reaches every Forward P1 has without choosing. */
	private static final Pattern ALL_YOUR_FORWARDS = Pattern.compile("(?i)\\ball\\s+the\\s+Forwards\\s+you\\s+control\\b");

	/** True if P1 has at least one Forward on the field, a Monster or Backup acting as one included. */
	private boolean p1HasAnyForward() { return mw.forwardCount(true) > 0; }

	/** Mirror of {@link #p1HasAnyForward} for P2's own side, counting Monsters acting as Forwards. */
	/**
	 * Whether P2 has anything that could declare an attack this turn — Forwards, plus the Monsters
	 * and Backups that are currently acting as Forwards.
	 *
	 * <p>Asks the same three predicates the attack phase itself loops over, so "the AI thinks it can
	 * attack" and "the AI then attacks" cannot disagree. That matters for the dull guard above: the
	 * whole value of dulling a blocker is the attack that follows it.
	 */
	private boolean p2HasAnyAttacker() {
		for (int i = 0; i < mw.p2ForwardStates.size(); i++)
			if (p2ForwardCanAttack(i)) return true;
		for (int i = 0; i < mw.p2MonsterStates.size(); i++)
			if (mw.p2MonsterCanAttackAsForward(i)) return true;
		for (int i = 0; i < mw.p2BackupCards.length; i++)
			if (mw.p2BackupCanAttackAsForward(i)) return true;
		return false;
	}

	/** Whether P2 controls a dull Forward — something the activate half of a toggle could turn. */
	private boolean p2HasDullForward() {
		return mw.slotsOfType(false, true, false, false).stream().anyMatch(t -> mw.fieldSlotStateAt(t) == CardState.DULL);
	}

	private boolean p2HasAnyForward() {
		return mw.forwardCount(false) > 0;
	}

	private static final Pattern SEARCH_WORD = Pattern.compile("(?i)\\bsearch\\b");

	/** True if the card's text mentions searching (deck search, either as a cast/ETB effect or an ability). */
	private static boolean mentionsSearch(String text) {
		return text != null && SEARCH_WORD.matcher(text).find();
	}

	/** True if any action or auto ability on {@code card} can search. */
	private static boolean hasSearchAbility(CardData card) {
		for (ActionAbility a : card.actionAbilities())
			if (mentionsSearch(a.effectText())) return true;
		for (AutoAbility a : card.autoAbilities())
			if (mentionsSearch(a.effectText())) return true;
		return false;
	}

	/**
	 * True if P1 currently has either a hand card they can afford to play whose text can search
	 * the deck, or a field Forward/Backup/Monster with a search-capable ability. Used to gate
	 * "your opponent cannot search this turn" disruption abilities (Mog (VI) 17-124H) so the CPU
	 * doesn't spend one for no effect.
	 */
	private boolean p1HasSearchOption() {
		List<CardData> hand = mw.gameState.getP1Hand();
		for (int i = 0; i < hand.size(); i++) {
			CardData c = hand.get(i);
			String text = c.isSummon() ? c.summonEffect() : c.textEn();
			if (mentionsSearch(text) && mw.canAffordCard(c, i)) return true;
		}
		for (int i = 0; i < mw.p1ForwardCards.size(); i++) {
			CardData c = mw.p1ForwardCards.get(i);
			if (c != null && !mw.lostAbilitiesCards.contains(c) && hasSearchAbility(c)) return true;
		}
        for (CardData c : mw.p1BackupCards) {
            if (c != null && !mw.lostAbilitiesCards.contains(c) && hasSearchAbility(c)) return true;
        }
		for (int i = 0; i < mw.p1MonsterCards.size(); i++) {
			CardData c = mw.p1MonsterCards.get(i);
			if (c != null && !mw.lostAbilitiesCards.contains(c) && hasSearchAbility(c)) return true;
		}
		return false;
	}

	/** "The Deathlord deals you 1 point of damage." (19-065C) */
	private static final Pattern DAMAGES_ITS_PLAYER = Pattern.compile("(?i)[^.]*\\bdeals\\s+you\\s+\\d+\\s+points?\\s+of\\s+damage\\b[^.]*\\."
			+ "(?:\\s+EX\\s+Bursts\\s+of\\s+cards\\s+put\\s+into\\s+the\\s+Damage\\s+Zone\\s+due\\s+to\\s+this\\s+ability\\s+cannot\\s+be\\s+used\\.)?");

	/**
	 * Returns true if the ability harms a chosen character target (deals damage, breaks, etc.)
	 * without restricting that target to own units ("you control").
	 * Used to skip activation when no opponent forwards are present — legally the AI could
	 * target its own forwards, but doing so is never beneficial.
	 */
	private static boolean abilityHarmsChosenTarget(ActionAbility ability) {
		String t = DAMAGES_ITS_PLAYER.matcher(ability.effectText()).replaceAll("").toLowerCase();
		if (t.contains("you control") || t.contains("forward you")) return false;
		// Damage to a chosen forward / character (single-target or quantity-qualified)
		return t.contains("deal") && (t.contains("forward") || t.contains("character") || t.contains(" it "));
	}

	/**
	 * True when {@code ability}'s "choose" only benefits what it picks and P2 will control nothing
	 * for it to pick — so every Character left to aim at is P1's, and paying the cost buys the
	 * opponent a bigger Forward.
	 *
	 * <p>The mirror of {@link #abilityHarmsChosenTarget}, which skips a harmful ability while P1
	 * has no Forward on the same reasoning. This half has to look past the cost as well, because
	 * the Forward that makes the ability look worth using can be the one the cost spends: Undead
	 * Princess 19-052C prints "Put Undead Princess into the Break Zone: Choose 1 Forward. It gains
	 * +4000 power until the end of the turn.", and when she is P2's last Forward the choice is made
	 * after she is already gone.
	 *
	 * <p>An opponent-only choice is left alone: a buff that names the opponent's cards is pointed
	 * there on purpose, and nothing here is a better judge of the printing than the printing.
	 */
	boolean buffWouldOnlyHelpP1(ActionAbility ability, CardData source) {
		if (!ActionResolver.chooseEffectBenefitsTarget(ability.effectText())) return false;
		TargetSpec spec = ActionResolver.targetSpec(ability.effectText(), source);
		if (spec == null || spec.zone() != null || spec.opponentOnly()) return false;
		boolean sourceIsSpent = costSpendsSource(ability, source);
		for (ForwardTarget t : mw.eligibleAbilityChoiceTargets(spec, ability, source, false)) {
			if (t.isP1()) continue;
			if (sourceIsSpent && mw.fieldCardDataOrNull(t) == source || beyondSaving.contains(mw.fieldCardDataOrNull(t))) continue;
			return false;
		}
		return true;
	}

	/**
	 * A harm done to what a "choose" picks: broken, put into the Break Zone, removed from the game,
	 * damaged, dulled, frozen, weakened, or kept from attacking or blocking. Narrower than
	 * {@link ActionResolverPatterns#CHOOSE_FOLLOWUP_HARMS_TARGET}, whose bare "cannot" also reads the
	 * protections — "It cannot be broken this turn." (1-146H Ricard) — as harm.
	 */
	private static final Pattern HARMS_THE_CHOSEN = Pattern.compile(
			"(?i)\\b(?:break\\s+(?:it|them)|put\\s+(?:it|them)\\s+into\\s+the\\s+Break\\s+Zone"
			+ "|remove\\s+(?:it|them)\\s+from\\s+the\\s+game|deal\\s+(?:it|them)\\b|(?:dull|freeze)\\s+(?:it|them)"
			+ "|(?:it|they)\\s+loses?|(?:its|their)\\s+power\\s+becomes|(?:it|they)\\s+cannot\\s+(?:attack|block)"
			+ "|(?:dull|deal\\s+\\d+\\s+damage\\s+to)\\s+the\\s+first)\\b");

	/**
	 * True when {@code ability}'s "choose" harms what it picks and P1 controls nothing it may choose — or
	 * nothing whose damage is not dealt to a card of P2's instead, for damage (22-037R Alexander) —
	 * so the pick lands on a Character of P2's own, or, for an "up to" choice, on nothing at all. 4-132R
	 * Tonberries put itself into the Break Zone for "Choose 1 Forward. It loses 2000 power until the
	 * end of the turn." with P2's own Malboro, a Forward for the turn, the only Forward to choose.
	 *
	 * <p>{@link #abilityHarmsChosenTarget} asks the same of damage alone, and only whether P1 has a
	 * Forward. This is the mirror of {@link #buffWouldOnlyHelpP1}: it asks the eligible targets, so a
	 * choice of Backups or of "cost 3 or less" counts only the P1 cards it can reach, and one with a
	 * condition on the pick — 30-058C Gladiator's "If it blocked a Forward this turn, break it." — only
	 * those that meet it. A pick the AI
	 * could want among its own cards — a blink, a shield, a bounce, an activation
	 * ({@link ActionResolver#aiOwnPickOf}) — is left to the gates that judge it, and so is a choice
	 * naming P2's own side, which is the ability's price rather than a harm aimed wrong.
	 *
	 * <p>An exact count has to be met, so "Choose 2 Forwards. Break them." (13-009H Selphie) needs that
	 * many of P1's or takes the rest from P2; unless the other pick is helped (6-107R Ultimecia).
	 */
	boolean harmWouldOnlyHitP2(ActionAbility ability, CardData source) {
		String text = ability.effectText();
		if (!harmsWhatItChooses(text) || ActionResolver.isDullOrActivateToggle(text) && wakesOneOfItsOwn(ability, source)) return false;
		TargetSpec spec = ActionResolver.targetSpec(text, source);
		if (spec == null || spec.zone() != null || spec.selfOnly()) return false;
		boolean damage = ActionResolver.chooseTargetDamageAmount(text) > 0;
		int wanted = spec.upTo() || spec.opponentOnly() || spec.maxCount() == Integer.MAX_VALUE
				|| ActionResolverChoose.helpsTheOther(text) ? 1 : spec.maxCount();
		for (ForwardTarget t : mw.eligibleAbilityChoiceTargets(spec, ability, source, false))
			if (t.isP1() && (!damage || takerOf(t).isP1()) && meetsPickCondition(text, source, t, false) && --wanted <= 0) return false;
		return true;
	}

	/**
	 * Whether {@code text}'s choice harms what it picks ({@link #HARMS_THE_CHOSEN}) with no pick of
	 * the AI's own it could want — a blink, a shield, a bounce, an activation
	 * ({@link ActionResolver#aiOwnPickOf}).
	 */
	private static boolean harmsWhatItChooses(String text) {
		if (text == null || !HARMS_THE_CHOSEN.matcher(text).find()) return false;
		AiOwnPick pick = ActionResolver.aiOwnPickOf(text);
		return pick == AiOwnPick.NONE || pick == AiOwnPick.SPEND;
	}

	/**
	 * Whether {@code ability}'s cost takes {@code source} itself off the field — the "Put [self]
	 * into the Break Zone:" and "Remove [self] from the game:" shape. Only the costs that name a
	 * card are read: a type-based cost ("put 2 Earth Backups into the Break Zone") is answered by
	 * whichever cards the payment planner picks, and guessing at that here would be a second
	 * planner to keep in step with the first.
	 */
	private static boolean costSpendsSource(ActionAbility ability, CardData source) {
		for (BreakZoneCost bz : ability.breakZoneCosts())
			if (source.name().equalsIgnoreCase(bz.name())) return true;
		for (RemoveFromGameCost rfg : ability.removeFromGameCosts())
			if ("FIELD".equals(rfg.zone()) && source.name().equalsIgnoreCase(rfg.cardName())) return true;
		return false;
	}

	/**
	 * True if any special ability used this turn (other than {@code mimic} itself, matched by name)
	 * is available for Gogo's "Mimic" to replay.
	 */
	private boolean hasMimicableSpecialAbility(ActionAbility mimic) {
		for (UsedSpecialAbility u : mw.specialAbilitiesUsedThisTurn)
			if (!u.ability().abilityName().equalsIgnoreCase(mimic.abilityName())) return true;
		return false;
	}

	/**
	 * P2's Backup row <em>as a CP source</em>: the live row, or an all-null copy while Titan (XVI)
	 * 29-068L's "During your turn, the Backups opponent controls cannot produce CP." is binding P2.
	 *
	 * <p>Every P2 payment planner reads the row through here, exactly as the payment dialogs take
	 * {@link MainWindow#cpPayableBackupCards} rather than the raw row. The planners all skip null
	 * slots already, so one masked row suppresses the whole set without four separate gates that
	 * could drift apart. They read the raw row until now, which let P2 pay for a reactive shield on
	 * P1's turn with CP its Backups were barred from producing — the suppression only binds while
	 * the card's controller has the turn, so P1's turn is the only window in which P2 can hit it.
	 *
	 * <p>Only for deciding what may be dulled for CP. The Backups are still on the field for
	 * everything else, which is why the row is masked rather than emptied.
	 *
	 * <p>On P2's own turn the Backups set aside for a held card — the Back Attack Character
	 * ({@link #heldBackAttack}), the trick for its attacks ({@link #heldTrick}) — are masked too, so
	 * nothing else P2 does on its turn spends them. So, on either turn, are the ones a Summon being
	 * planned wants active once it is cast ({@link #keptForBoost}).
	 */
	private CardData[] p2CpBackups() {
		CardData[] row = mw.cpPayableBackupCards(false);
		HeldCard held = heldBackAttack(), trick = heldTrick();
		boolean spending = spentByTheOffer != null && Arrays.asList(row).contains(spentByTheOffer);
		if ((held == null || held.backups().isEmpty()) && (trick == null || trick.backups().isEmpty()) && !spending
				&& keptForBoost.isEmpty() && handedOverBackups.isEmpty() && before.gone().isEmpty()) return row;
		CardData[] open = row.clone();
		if (held != null) for (int bi : held.backups()) if (bi < open.length) open[bi] = null;
		if (trick != null) for (int bi : trick.backups()) if (bi < open.length) open[bi] = null;
		// A Backup a sacrifice is about to put into the Break Zone pays for nothing after it, nor does
		// one the cast being planned hands over, or one the play before it dulls.
		for (int bi = 0; bi < open.length; bi++)
			if (open[bi] != null && (open[bi] == spentByTheOffer || keptForBoost.contains(open[bi])
					|| handedOverBackups.contains(open[bi]) || before.gone().contains(open[bi]))) open[bi] = null;
		return open;
	}

	/**
	 * The Backup slots P2 can spare for an 《X》 that buys something by the unit as an effect resolves
	 * — 21-004L Cyan's Crystals — in slot order. Active, and not frozen, which P2's next Active Phase would
	 * leave dull; read through {@link #p2CpBackups} so a held card's Backups stay set aside; and, on P2's own turn, none the
	 * hand play it would make next dulls ({@link #findPlayPlan}). The main phase plans one play at a
	 * time, so that next play is the only one protected.
	 */
	List<Integer> spareBackupsForX() {
		CardData[] payable = p2CpBackups();
		Set<Integer> nextPlay = Set.of();
		if (mw.gameState.getCurrentPlayer() == GameState.Player.P2) {
			P2Plan next = findPlayPlan();
			if (next != null) nextPlay = next.backupsUsed();
		}
		List<Integer> spare = new ArrayList<>();
		for (int bi = 0; bi < payable.length; bi++)
			if (payable[bi] != null && mw.p2BackupStates[bi] == CardState.ACTIVE && !mw.p2BackupFrozen[bi]
					&& !nextPlay.contains(bi)) spare.add(bi);
		return spare;
	}

	/**
	 * The Backup slots P2 dulls to pay the 《X》 of {@code ability} on {@code source}, beside the
	 * {@code used} ones paying the rest of its cost; empty when no X it can pay buys anything. Out of
	 * the Backups it can spare ({@link #spareBackupsForX}) that may pay for this ability — never the
	 * source, when its own 《Dull》 is part of the cost. Enough for the card the effect then takes
	 * ({@link AutoAbilityTriggers#aiXFor}), or all of them for an effect X only makes bigger.
	 */
	private List<Integer> p2BackupsForX(ActionAbility ability, CardData source, List<Integer> used) {
		List<Integer> spare = spareBackupsForX(ability, source, used);
		int mostX = ability.xBoughtBy(spare.size());
		if (mostX < 1) return List.of();
		Integer x = mw.autoAbilityTriggers.aiXFor(ability.effectText(), source, false, mostX);
		int units = x == null ? mostX : x;
		return units < 1 ? List.of() : List.copyOf(spare.subList(0, units * ability.xCost()));
	}

	/** Those of {@link #spareBackupsForX()} that may pay for {@code ability} on {@code source}, but for the {@code used} ones. */
	private List<Integer> spareBackupsForX(ActionAbility ability, CardData source, List<Integer> used) {
		List<Integer> spare = new ArrayList<>();
		for (int bi : spareBackupsForX()) {
			CardData bk = mw.p2BackupCards[bi];
			if (used.contains(bi) || (bk == source && !CpPaymentUtils.sourceCanFundOwnAbility(ability))) continue;
			if (CpPaymentUtils.backupMayPayFor(ability, e -> p2BackupProduces(bk, e, null))) spare.add(bi);
		}
		return spare;
	}

	/** The most P2 could pay as the 《X》 of {@code ability} on {@code source}: its spare Backups, and one broken for its CP. */
	private int mostXFor(ActionAbility ability, CardData source) {
		int broken = !mayBreakFor(ability, source) ? 0 : mw.breakForCpBackupSlots(false).entrySet().stream()
				.filter(e -> mw.p2BackupCards[e.getKey()] != source).mapToInt(Map.Entry::getValue).max().orElse(0);
		return Math.max(0, ability.xBoughtBy(spareBackupsForX(ability, source, List.of()).size() + broken));
	}

	/** "Deal it 6000 damage and 1000 more damage for each CP paid as X." (3-004H Garland) */
	private static final Pattern DAMAGE_PER_X = Pattern.compile(
			"(?i)\\bdeal\\s+it\\s+(?<n>\\d+)\\s+damage\\s+and\\s+(?<each>\\d+)\\s+more\\s+damage\\s+for\\s+each\\s+CP\\s+paid\\s+as\\s+X\\.");
	private static final Pattern OUT_OF_HAND = Pattern.compile("(?i)\\bfrom\\s+your\\s+hand\\b");

	/** An 《X》 P2 pays: the X, all it pays for the ability, and what the effect is then worth. */
	private record PaidX(int x, AbilityCp cp, EffectWorth worth) {}

	/**
	 * P2's payment of {@code ability}'s 《X》 with one of its Backups broken for part of it (8-053H Sherlotta),
	 * {@code cp} paying the rest of the cost: the X that leaves it furthest ahead, or {@code null} when what the
	 * effect takes for it is worth no more than all it costs. A card X reaches ({@link AutoAbilityTriggers#aiXFor})
	 * is worth its cost, and a card besides unless it was in P2's hand to begin with.
	 */
	private PaidX p2BreakingForX(ActionAbility ability, CardData source, AbilityCp cp) {
		if (!mayBreakFor(ability, source)) return null;
		Map<Integer, Integer> makes = mw.breakForCpBackupSlots(false);
		Integer slot = backupsToHandOver(List.copyOf(makes.keySet())).stream()
				.filter(s -> mw.p2BackupCards[s] != source).findFirst().orElse(null);
		if (slot == null) return null;
		// It is leaving, so its own dull goes first.
		List<Integer> spare = spareBackupsForX(ability, source, cp.dulls());
		spare.sort(Comparator.comparing(s -> !slot.equals(s)));
		int mostX = ability.xBoughtBy(spare.size() + makes.get(slot));
		String text = whatItDoes(ability);
		Integer reaches = mw.autoAbilityTriggers.aiXFor(ability.effectText(), source, false, mostX);
		PaidX best = null;
		double most = 0;
		for (int x = reaches == null ? 1 : Math.max(1, reaches); x <= (reaches == null ? mostX : reaches); x++) {
			Matcher damage = DAMAGE_PER_X.matcher(text);
			EffectWorth worth = reaches != null ? flat(x + (OUT_OF_HAND.matcher(text).find() ? 0 : CP_PER_CARD))
					: damage.find() ? effectWorth(damage.replaceFirst("Deal it "
							+ (Integer.parseInt(damage.group("n")) + x * Integer.parseInt(damage.group("each"))) + " damage."), source, null, null) : null;
			if (worth == null) return null;
			List<Integer> dulls = new ArrayList<>(cp.dulls());
			dulls.addAll(spare.subList(0, Math.max(0, x * ability.xCost() - makes.get(slot))));
			AbilityCp whole = new AbilityCp(dulls, cp.discards(), Map.of(slot, mw.p2BackupCards[slot].elements()[0]));
			int price = priceOf(ability, source, whole);
			if (price < 0 || worth.most() - price <= most) continue;
			most = worth.most() - price;
			best = new PaidX(x, whole, worth);
		}
		return best;
	}

	/** Returns unique non-empty CP cost elements, in encounter order. */
	private static String[] p2AbilityElements(ActionAbility ability) {
		LinkedHashSet<String> seen = new LinkedHashSet<>();
		for (String e : ability.cpCost()) if (!e.isEmpty()) seen.add(e);
		return seen.toArray(String[]::new);
	}

	/**
	 * How P2 raises an ability's CP: the Backup slots it dulls, the hand cards it discards, and the Backups it
	 * puts into the Break Zone for CP, slot to the Element each makes (8-053H Sherlotta).
	 */
	private record AbilityCp(List<Integer> dulls, List<Integer> discards, Map<Integer, String> breaks) {}

	/**
	 * P2's payment of {@code ability} on {@code source}, with a Backup broken for part of the CP only where
	 * nothing less raises it, or {@code null}. {@code source} is never the one that breaks, nor any Backup where
	 * {@link #mayBreakFor} rules it out. An 《X》 is not in it ({@link #p2BreakingForX}).
	 */
	private AbilityCp planAbilityCp(ActionAbility ability, CardData source) {
		AbilityCp unbroken = planUnbrokenAbilityCp(ability, source);
		if (unbroken != null) return unbroken;
		if (ability.hasXCost() || !mayBreakFor(ability, source)) return null;
		AbilityCp best = null;
		for (BrokenForCp b : backupsBreakable(ability.cpCost())) {
			if (mw.p2BackupCards[b.slot()] == source) continue;
			AbilityCp rest = planUnbrokenAbilityCp(ability.withCpCost(b.left()), source);
			if (rest == null || best != null && rest.discards().size() >= best.discards().size()) continue;
			best = new AbilityCp(rest.dulls(), rest.discards(), Map.of(b.slot(), b.element()));
		}
		return best;
	}

	/**
	 * Whether P2 considers breaking a Backup for the CP of {@code ability} on {@code source}: not where the cost
	 * names who may pay the CP, or takes another card off the field or dulls one, which might be that Backup.
	 */
	private boolean mayBreakFor(ActionAbility ability, CardData source) {
		return ability.cpBackupElement() == null && ability.cpAllowedElements() == null
				&& mw.actionAbilityCostIncreaseFor(false) <= 0 && ability.dullForwardCosts().isEmpty()
				&& ability.breakZoneCosts().stream().allMatch(c -> source.name().equalsIgnoreCase(c.name()))
				&& ability.returnToHandCosts().stream().allMatch(c -> source.name().equalsIgnoreCase(c.cardName()))
				&& ability.removeFromGameCosts().stream().noneMatch(c -> "FIELD".equals(c.zone()));
	}

	/**
	 * What {@code ability} on {@code source} is worth to P2 where paying {@code cp} breaks a Backup, or {@code null}
	 * where that is no more than all it costs, or cannot be read. {@link EffectWorth#NOTHING} where no Backup
	 * breaks, which is not judged here.
	 */
	private EffectWorth worthItsBackup(ActionAbility ability, CardData source, AbilityCp cp) {
		if (cp.breaks().isEmpty()) return EffectWorth.NOTHING;
		EffectWorth worth = effectWorth(whatItDoes(ability), source, null, null);
		int price = priceOf(ability, source, cp);
		return worth == null || price < 0 || worth.most() <= price ? null : worth;
	}

	/** {@code ability}'s effect in sentences, without what it grants and without its "You can only use this ability …". */
	private static String whatItDoes(ActionAbility ability) {
		return ActionResolver.stripRestrictionSentences(ActionResolver.withoutGrantedClauses(ability.effectText())).replaceFirst("(?<![.\"'])$", ".");
	}

	private AbilityCp planUnbrokenAbilityCp(ActionAbility ability, CardData source) {
		List<Integer> dulls = new ArrayList<>(), discards = new ArrayList<>();
		return p2PlanAbilityPayment(ability, source, dulls, new LinkedHashMap<>(), discards, new LinkedHashMap<>())
				? new AbilityCp(dulls, discards, Map.of()) : null;
	}

	/** Uses {@code ability} on {@code card}, paying {@code cp}; {@code applyDull} pays a 《Dull》 in its cost. */
	private boolean activate(ActionAbility ability, CardData card, Runnable applyDull, AbilityCp cp) {
		return mw.autoAbilityTriggers.executeP2AbilityActivation(ability, card, applyDull, cp.dulls(), cp.discards(), 0, cp.breaks());
	}

	/** The cards {@code cp} costs P2: its discards, and what the Backups it breaks are worth. */
	private int cardsSpent(AbilityCp cp) {
		return cp.discards().size() + (cp.breaks().isEmpty() ? 0 : backupsWorth(cp.breaks().size()));
	}

	/** What {@code cp} costs P2 in CP: 1 for each Backup it dulls, and a card's worth for each it spends. */
	private int priceOf(AbilityCp cp) { return cp.dulls().size() + CP_PER_CARD * cardsSpent(cp); }

	/** {@link #stakeOf(P2Plan)}, for an ability. */
	private int stakeOf(AbilityCp cp) { return cp.breaks().isEmpty() ? 0 : priceOf(cp); }

	/** The cards {@code ability}'s cost, CP aside, takes from P2: those it discards, its 《S》, those it puts into the Break Zone. */
	private static int cardsGiven(ActionAbility ability) {
		return ability.discardCosts().stream().mapToInt(DiscardCost::count).sum() + (ability.isSpecial() ? 1 : 0)
				+ ability.breakZoneCosts().stream().mapToInt(BreakZoneCost::count).sum();
	}

	/**
	 * What using {@code ability} on {@code source} with {@code cp}, to win a battle or answer an effect, has to
	 * win P2 in printed cost to be {@link #worth} it: a card's worth for each it discards, the printed cost of
	 * each it takes off P2's field, what P2 might have had back out of its Break Zone, and Crystals another card
	 * wants. 0 where it gives up nothing but CP; -1 for a cost this does not price, or one P2 cannot spare.
	 */
	private int stakeOf(ActionAbility ability, CardData source, AbilityCp cp) {
		if (!ability.returnToHandCosts().isEmpty() || ability.bottomOfDeckCostCardName() != null) return -1;
		int stake = stakeOf(cp) + CP_PER_CARD * (ability.discardCosts().stream().mapToInt(DiscardCost::count).sum() + (ability.isSpecial() ? 1 : 0));
		int deck = ability.selfMillCost();
		for (RemoveFromGameCost c : ability.removeFromGameCosts()) {
			if ("DECK".equals(c.zone())) deck += c.count();
			else if ("FIELD".equals(c.zone()) && source.name().equalsIgnoreCase(c.cardName())) stake += beyondSaving.contains(source) ? 0 : source.cost();
			else if (!"BREAK_ZONE".equals(c.zone())) return -1;
		}
		if (deck > 0 && mw.gameState.getP2MainDeck().size() - deck < DECK_KEPT_AFTER_MILL_COST) return -1;
		if (ability.removeFromGameCosts().stream().anyMatch(c -> "BREAK_ZONE".equals(c.zone())))
			stake += new BreakZoneWants(mw).lostWith(mw.autoAbilityTriggers.cpuBreakZonePayment(ability, source).stream()
					.filter(c -> !c.name().equalsIgnoreCase(source.name())).toList());
		for (BreakZoneCost bz : ability.breakZoneCosts()) {
			if (source.name().equalsIgnoreCase(bz.name())) { stake += givenUp(source); continue; }
			for (ForwardTarget t : mw.autoAbilityTriggers.autoResolveBzTargets(source, List.of(bz), false))
				stake += worthOnField(mw.autoAbilityTriggers.fieldCardData(t));
		}
		return stake + (othersWantCrystals(source) ? ability.crystalCost() : 0);
	}

	/**
	 * What using {@code ability} on {@code source} with {@code cp} costs P2 in CP, the rest of its cost with it: a
	 * card for each it discards, {@code source} where it breaks, and what P2 might have had back out of its Break
	 * Zone ({@link BreakZoneWants#lostWith}), but for {@code source} and its copies, there for this. -1 for a
	 * cost this does not price.
	 */
	private int priceOf(ActionAbility ability, CardData source, AbilityCp cp) {
		if (ability.removeFromGameCosts().stream().anyMatch(c -> !"BREAK_ZONE".equals(c.zone()))
				|| !ability.returnToHandCosts().isEmpty() || !ability.counterCosts().isEmpty()
				|| ability.bottomOfDeckCostCardName() != null || ability.selfMillCost() > 0) return -1;
		int cards = ability.discardCosts().stream().mapToInt(DiscardCost::count).sum() + (ability.isSpecial() ? 1 : 0);
		int lost = ability.removeFromGameCosts().isEmpty() ? 0
				: new BreakZoneWants(mw).lostWith(mw.autoAbilityTriggers.cpuBreakZonePayment(ability, source).stream()
						.filter(c -> !c.name().equalsIgnoreCase(source.name())).toList());
		if (othersWantCrystals(source)) lost += ability.crystalCost();
		return priceOf(cp) + CP_PER_CARD * cards + lost + (ability.breakZoneCosts().isEmpty() ? 0 : source.cost() + CP_PER_CARD);
	}

	/**
	 * P2's payment of {@code rawAbility}'s cost into the out-params, or false when it cannot be raised:
	 * {@link #p2PickAbilityPayment}'s, less what that turned out not to need.
	 */
	boolean p2PlanAbilityPayment(ActionAbility rawAbility, CardData source,
			List<Integer> outBackups, Map<Integer, String> outBackupElems,
			List<Integer> outDiscards, Map<Integer, String> outDiscardElems) {
		if (!p2PickAbilityPayment(rawAbility, source, outBackups, outBackupElems, outDiscards, outDiscardElems)) return false;
		ActionAbility ability = rawAbility.withIncreasedCp(mw.actionAbilityCostIncreaseFor(false));
		CpPaymentUtils.takeBackSpares(outBackups, outDiscards, () -> p2PaysAbility(ability, outBackups, outDiscards));
		outBackupElems.keySet().retainAll(outBackups);
		outDiscardElems.keySet().retainAll(outDiscards);
		spreadOverElements(ability, source, outBackups, outBackupElems, outDiscards, outDiscardElems);
		return true;
	}

	/**
	 * Swaps a planned payment of {@code ability}, on {@code source}, which plays a card only for CP of so many different Elements
	 * (27-062L Krile (XIV)), for one of them: the fewest hand cards, one more than planned at most, and then the fewest Backups.
	 * Whether the card is worth it is asked afterwards ({@link #playsTooLittle}).
	 */
	private void spreadOverElements(ActionAbility ability, CardData source, List<Integer> outBackups, Map<Integer, String> outBackupElems,
			List<Integer> outDiscards, Map<Integer, String> outDiscardElems) {
		int wanted = ActionResolverHand.elementsPaidToPlay(ability.effectText());
		if (wanted == 0 || ability.cpBackupElement() != null || ability.cpAllowedElements() != null
				|| mw.autoAbilityTriggers.paidCpElementCount(false, outBackups, outDiscards, Map.of()) >= wanted) return;
		CardData[] payable = p2CpBackups();
		List<CardData> hand = mw.gameState.getP2Hand(), kept = keptInHand();
		Set<String> ldGrants = mw.lightDarkDiscardGrants(false);
		List<Integer> slots = mw.backupSlotsToDull(false).stream().filter(bi -> p2BackupCanPay(payable, bi) && payable[bi] != source).toList();
		List<Integer> cards = IntStream.range(0, hand.size()).filter(i -> !isKept(kept, hand.get(i)) && CpPaymentUtils.canDiscardForCp(hand.get(i), ldGrants))
				.boxed().sorted(discardOrder(hand)).toList();
		int planned = outDiscards.size();
		for (int d = planned; d <= planned + 1; d++)
			for (int b = 0; b <= slots.size(); b++)
				for (List<Integer> dulled : combinations(slots, b))
					for (List<Integer> given : combinations(cards, d)) {
						if (mw.autoAbilityTriggers.paidCpElementCount(false, dulled, given, Map.of()) < wanted || !p2PaysAbility(ability, dulled, given)) continue;
						outBackups.clear();
						outBackups.addAll(dulled);
						outBackupElems.clear();
						for (int bi : dulled) outBackupElems.put(bi, payable[bi].elements()[0]);
						outDiscards.clear();
						outDiscards.addAll(given);
						outDiscardElems.clear();
						for (int di : given) outDiscardElems.put(di, hand.get(di).elements()[0]);
						return;
					}
	}

	/**
	 * Whether P2 pays {@code ability}'s CP by dulling {@code backups} and discarding {@code discards},
	 * beside what it has banked. Every named token owes 1 CP of its own Element, as
	 * {@link CostCalculator#canAffordCpTokens} counts it: 《Fire》《Fire》《1》 wants two Fire CP, which one
	 * Fire Backup and a Water card do not make.
	 */
	private boolean p2PaysAbility(ActionAbility ability, List<Integer> backups, List<Integer> discards) {
		Map<String, Integer> owed = new LinkedHashMap<>();
		for (String e : ability.cpCost()) if (!e.isEmpty()) owed.merge(e, 1, Integer::sum);
		int cp = backups.size() + 2 * discards.size();
		for (String e : owed.keySet()) cp += mw.gameState.getP2CpForElement(e);
		owed.replaceAll((e, n) -> n - mw.gameState.getP2CpForElement(e));
		List<Set<String>> sources = new ArrayList<>();
		List<Integer> sourceCp = new ArrayList<>();
		for (int b : backups) {
			sources.add(owed.keySet().stream().filter(e -> p2BackupProduces(mw.p2BackupCards[b], e, null)).collect(Collectors.toSet()));
			sourceCp.add(1);
		}
		for (int d : discards) {
			sources.add(owed.keySet().stream().filter(mw.gameState.getP2Hand().get(d)::containsElement).collect(Collectors.toSet()));
			sourceCp.add(2);
		}
		return cp >= ability.cpCost().size() && CpPaymentUtils.elementCpCoverable(owed, sources, sourceCp);
	}

	/**
	 * Greedy CP planner for action ability payment — same logic as {@link #p2PickPayment}
	 * but driven by the ability's element list and total cost.  Handles generic (empty-string)
	 * CP elements by allowing any active backup or any non-Light/Dark hand card to contribute.
	 *
	 * <p>{@code source} is the card whose ability is being paid for, and whether it may be dulled
	 * for CP toward that ability is {@link CpPaymentUtils#sourceCanFundOwnAbility}'s call: only a
	 * 《Dull》 cost rules it out, because that cost is already spending the dull. Without the source
	 * the planner had no way to know, and paid the 《Fire》 half of a 《Fire》《Dull》 cost by dulling
	 * the very card the 《Dull》 was about to dull — Yotsuyu activating for free while every other
	 * Backup stayed active. Matched by identity, not equality: {@link CardData} is a record, so a
	 * second copy of the same Backup on the row is {@code equals} to the source and would be
	 * excluded along with it.
	 */
	private boolean p2PickAbilityPayment(ActionAbility rawAbility, CardData source,
			List<Integer> outBackups, Map<Integer, String> outBackupElems,
			List<Integer> outDiscards, Map<Integer, String> outDiscardElems) {
		// Wakka 16-138S: counters buy the whole cost, so there is nothing to plan.
		if (rawAbility.isSpecial() && mw.specialCostCounterWaiver(source, false) != null) return true;
		// Plan against the cost P2 will actually be charged, tax included (The Emperor 20-092R).
		// Planning off the printed cost would have P2 commit to abilities it cannot pay for.
		ActionAbility ability = rawAbility.withIncreasedCp(mw.actionAbilityCostIncreaseFor(false));
		// Hand costs are settled before the CP planner below is allowed to spend the hand, because
		// it would otherwise spend the very cards they need. Two cards in hand, one of them the
		// same-named copy a 《S》 wants, and the copy goes to CP; the payment then finds no payer and
		// backs out. A 《S》 backs out having committed nothing, which the Main Phase loop reads as
		// "the ability is still available" and retries forever (Cloud 10-006R's Cross-slash); a
		// discard cost backs out having already dulled Backups and burned the hand for CP, which
		// terminates but pays in full for nothing. Both are answered the same way — reserve the
		// payers up front, and call the ability unaffordable when they cannot all be found.
		List<CardData> handNow = mw.gameState.getP2Hand();
		Set<Integer> reservedHandIdxs = new LinkedHashSet<>(usedBefore());
		if (ability.isSpecial() && !mw.canPaySpecialCostWithCrystal(source, false)
				&& !mw.specialSCostWaivedThisTurn.contains(source)) {
			int sCostSlot = p2SpecialCostPayerSlot(source);
			if (sCostSlot < 0) return false;
			reservedHandIdxs.add(sCostSlot);
		}
		// The 《S》 first, so the two never claim the same slot: the payment discards the 《S》 card
		// before it selects for the discard costs, and by then that slot is gone from the hand.
		for (DiscardCost dc : ability.discardCosts()) {
			List<Integer> payers = mw.autoAbilityTriggers.discardCostPayerIdxs(ability, source, dc, handNow, reservedHandIdxs);
			if (payers.size() < dc.count()) return false;
			reservedHandIdxs.addAll(payers.subList(0, dc.count()));
		}
		// Cards removed from the hand: the cheapest, as the payment takes them.
		for (RemoveFromGameCost rfg : ability.removeFromGameCosts()) {
			if (!"HAND".equals(rfg.zone()) || rfg.count() == -1) continue;
			List<Integer> payers = new ArrayList<>(mw.autoAbilityTriggers.eligibleRfgHandIndices(rfg, source, false));
			payers.removeAll(reservedHandIdxs);
			if (payers.size() < rfg.count()) return false;
			payers.sort(Comparator.comparingInt(i -> handNow.get(i).cost()));
			reservedHandIdxs.addAll(payers.subList(0, rfg.count()));
		}
		String[] elems = p2AbilityElements(ability);
		long genericCount = ability.cpCost().stream().filter(String::isEmpty).count();
		if (ability.cpCost().isEmpty()) return true;
		int[] simCp = new int[elems.length];
		for (int ei = 0; ei < elems.length; ei++)
			simCp[ei] = mw.gameState.getP2CpForElement(elems[ei]);

		if (p2PaysAbility(ability, outBackups, outDiscards)) return true;

		List<Integer> matchingBackups = new ArrayList<>();
		List<Integer> offColorBackups = new ArrayList<>();
		CardData[] payable = p2CpBackups();
		for (int bi : mw.backupSlotsToDull(false)) {
			CardData bk = payable[bi];
			if (!p2BackupCanPay(payable, bi) || (bk == source && !CpPaymentUtils.sourceCanFundOwnAbility(ability))) continue;
			if (!CpPaymentUtils.backupMayPayFor(ability, e -> p2BackupProduces(bk, e, null))) continue;
			boolean matches = false;
			for (String e : elems) if (p2BackupProduces(bk, e, null)) { matches = true; break; }
			if (matches) matchingBackups.add(bi);
			else         offColorBackups.add(bi);
		}
		matchingBackups.sort(Comparator.comparingInt(bi ->
				(int) Arrays.stream(elems)
						.filter(e -> p2BackupProduces(payable[bi], e, null)).count()));
		for (int bi : matchingBackups) {
			if (p2PaysAbility(ability, outBackups, outDiscards)) break;
			int ei = elems.length > 0 ? p2BestElementFor(e -> p2BackupProduces(payable[bi], e, null), elems, simCp) : 0;
			simCp[ei] += 1;
			outBackups.add(bi);
			outBackupElems.put(bi, elems[ei]);
		}
		if (p2PaysAbility(ability, outBackups, outDiscards)) return true;

		// Off-color backups can contribute to generic slots
		for (int bi : offColorBackups) {
			if (p2PaysAbility(ability, outBackups, outDiscards)) break;
			if (genericCount <= 0) break; // no generic slots available
			outBackups.add(bi);
			outBackupElems.put(bi, elems.length > 0 ? elems[0] : "");
		}
		if (p2PaysAbility(ability, outBackups, outDiscards)) return true;

		List<CardData> hand = mw.gameState.getP2Hand();
		Set<String> ldGrants = mw.lightDarkDiscardGrants(false);
		List<CardData> kept = keptInHand();
		List<Integer> discardable = new ArrayList<>();
		for (int i = 0; i < hand.size(); i++) {
			if (reservedHandIdxs.contains(i)) continue;
			CardData c = hand.get(i);
			if (isKept(kept, c)) continue;
			if (!CpPaymentUtils.canDiscardForCp(c, ldGrants)) continue;
			if (!CpPaymentUtils.discardMayPayFor(ability, c)) continue;
			if (elems.length == 0 || genericCount > 0) { discardable.add(i); continue; }
			for (String e : elems) if (c.containsElement(e)) { discardable.add(i); break; }
		}
		discardable.sort(discardOrder(hand));
		for (int di : discardable) {
			if (p2PaysAbility(ability, outBackups, outDiscards)) return true;
			// An all-generic cost (Onion Knight 1-181H's 《1》《Dull》) names no Element, so there is
			// no per-element bucket to credit and simCp is zero-length: ei is -1.
			int ei = elems.length > 0 ? p2BestElementFor(hand.get(di)::containsElement, elems, simCp) : -1;
			if (ei >= 0 && hand.get(di).containsElement(elems[ei])) simCp[ei] += 2;
			outDiscards.add(di);
			outDiscardElems.put(di, ei >= 0 ? elems[ei] : "");
			if (p2PaysAbility(ability, outBackups, outDiscards)) return true;
		}
		return false;
	}

	/**
	 * The P2 hand slot set aside to pay {@code source}'s 《S》 cost, or -1 when no card in hand can
	 * pay it.  Eligibility is {@code AutoAbilityTriggers.specialCostCandidateIdxs}' call, so the
	 * slot reserved here is one the payment will actually accept.
	 *
	 * <p>The cheapest of the eligible copies, and the payment picks the cheapest too
	 * ({@code AutoAbilityTriggers.cheapest}) — the reservation is only honoured because both ends
	 * answer "which copy pays" the same way, since the slot itself is never handed to the payment.
	 *
	 * <p>Cheapest rather than dearest because a 《S》 payer and a CP discard are wanted by the same
	 * cost ordering: every hand card is worth 2 CP whatever it cost to play, so which copy is set
	 * aside cannot change what P2 can afford — only which cards it keeps. Spending the cheap copy
	 * on the 《S》 leaves the dear one in hand; the earlier reading had this backwards, and reserved
	 * the dear copy to protect an affordability that was never at risk.
	 */
	private int p2SpecialCostPayerSlot(CardData source) {
		List<CardData> hand = mw.gameState.getP2Hand();
		return AutoAbilityTriggers.cheapest(hand,
				mw.autoAbilityTriggers.specialCostCandidateIdxs(source, hand, usedBefore(), false));
	}

	/**
	 * From {@code hand}, picks the index of the worst card whose type does NOT match
	 * {@code avoidType} ("Forward"/"Backup"/"Monster"/"Summon").  Falls back to
	 * {@link MainWindow#pickWorstHandCard0} when every card in hand is of the avoided type.
	 * "Worst" uses the same low-cost-first heuristic as {@code pickWorstHandCard0}.
	 */
	static int pickWorstAvoidingType(List<CardData> hand, String avoidType) {
		int bestIdx = -1, bestScore = Integer.MAX_VALUE;
		for (int i = 0; i < hand.size(); i++) {
			CardData c = hand.get(i);
			if (cardMatchesType(c, avoidType)) continue;
			int score = c.cost() + (c.isForward() ? 10 : 0);
			if (score < bestScore) { bestScore = score; bestIdx = i; }
		}
		return bestIdx >= 0 ? bestIdx : MainWindow.pickWorstHandCard0(hand);
	}

	/**
	 * Returns the card type ("Forward"/"Backup"/"Monster"/"Summon") that appears most
	 * often in {@code hand}.  Used by the CPU to name a type when Setzer enters the field.
	 * Ties are broken by the order Forward → Backup → Monster → Summon.
	 * Returns {@code "Forward"} when {@code hand} is empty.
	 */
	static String pickMostCommonCardType(List<CardData> hand) {
		if (hand.isEmpty()) return "Forward";
		String[] types = {"Forward", "Backup", "Monster", "Summon"};
		String best = types[0];
		long bestCount = 0;
		for (String t : types) {
			long count = hand.stream().filter(c -> cardMatchesType(c, t)).count();
			if (count > bestCount) { bestCount = count; best = t; }
		}
		return best;
	}

	static boolean cardMatchesType(CardData c, String type) {
		return switch (type) {
			case "Forward" -> c.isForward();
			case "Backup"  -> c.isBackup();
			case "Monster" -> c.isMonster();
			case "Summon"  -> c.isSummon();
			default        -> false;
		};
	}
}
