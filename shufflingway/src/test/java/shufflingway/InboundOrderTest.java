package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.SecondaryLoop;
import java.awt.Toolkit;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.BooleanSupplier;

import javax.swing.JDialog;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.GameState.GamePhase;
import shufflingway.GameState.Player;
import shufflingway.net.ActionType;
import shufflingway.net.ChoiceKind;
import shufflingway.net.GameAction;
import shufflingway.net.GameConnection;
import shufflingway.net.MatchSetup;

/**
 * When a client takes what its opponent did, and when its own player may act.
 *
 * <p>The two clients of a networked game reach one point at different times: a card slides into its slot
 * for as long as its art takes to load, a point of damage is turned over on a timer. What the opponent
 * does next can be here before this board has caught up, and what resolves first is part of the game, so
 * it waits ({@link RemoteOpponent}). And neither player moves while something of theirs is still arriving,
 * since the other client would put the two in another order.
 *
 * <p>One client at a time, fed what the other would send. The board is never shown, so the opponent's
 * entries stay on the Stack until a test passes on them, and this player's own wait for a pass as they
 * do on a board that is.
 */
@Timeout(60)
class InboundOrderTest {

	/** A client whose wire only records what is put on it, and whose waits show no dialog. */
	private static final class Seat extends MainWindow {
		final List<GameAction> sent    = new ArrayList<>();
		final List<String>     desyncs = new ArrayList<>();
		boolean deciding;
		/** The question this client's player has open, which holds its event loop as a dialog does. */
		SecondaryLoop question;
		/** Whether something was still arriving as each question was put. */
		final List<Boolean> arrivingWhenAsked = new ArrayList<>();
		boolean opensQuestions;

		Seat() {
			matchSetup = new MatchSetup(1, List.of("x"), "Deck", "Opponent", 7L, true, true);
			GameConnection wire = mock(GameConnection.class);
			when(wire.isConnected()).thenReturn(true);
			doAnswer(call -> sent.add(call.getArgument(0))).when(wire).send(any());
			opponent = new RemoteOpponent(this, wire, matchSetup);
		}

		RemoteOpponent remote() { return (RemoteOpponent) opponent; }

		@Override boolean waitsForStackPasses() { return true; }

		@Override boolean p1IsDeciding() { return deciding; }

		@Override void reportDesync(String detail) { desyncs.add(detail); }

		@Override List<Integer> decide(PlayerChoice choice) {
			if (!opensQuestions) return super.decide(choice);
			arrivingWhenAsked.add(isArriving());
			question = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
			question.enter();
			question = null;
			return List.of(0);
		}

		@Override JDialog buildWaitingForOpponentDialog(String prompt) {
			return new JDialog(frame, prompt, false) {
				@Override public void setVisible(boolean show) { }
			};
		}

		long sent(ActionType type) { return sent.stream().filter(a -> a.type() == type).count(); }

		long passesSent(ChoiceKind kind) {
			return sent.stream().filter(a -> a.type() == ActionType.CHOICE
					&& kind.name().equals(a.payload().optString("kind"))).count();
		}
	}

	private Seat mw;

	@AfterEach
	void endTheGame() throws Exception {
		if (mw != null) onEdt(() -> mw.remote().cancel());   // every wait still open unwinds with it
	}

	private static void onEdt(Runnable body) throws Exception {
		Throwable[] thrown = {null};
		SwingUtilities.invokeAndWait(() -> {
			try { body.run(); } catch (Throwable t) { thrown[0] = t; }
		});
		if (thrown[0] instanceof Error e) throw e;
		if (thrown[0] != null) throw new AssertionError(thrown[0]);
	}

	private static boolean holds(BooleanSupplier check) throws Exception {
		boolean[] held = {false};
		onEdt(() -> held[0] = check.getAsBoolean());
		return held[0];
	}

	private static void awaitUntil(BooleanSupplier check, String what) throws Exception {
		for (int i = 0; i < 250; i++) {
			if (holds(check)) return;
			Thread.sleep(20);
		}
		throw new AssertionError(what);
	}

	/** Long enough for everything this client looks at on a timer to have been looked at. */
	private static void letItCatchUp() throws Exception { Thread.sleep(300); }

	/** A client {@code phase} of {@code turnOf}'s turn 1, with both decks there to draw from. */
	private void begin(Player turnOf, GamePhase phase) throws Exception {
		onEdt(() -> {
			mw = new Seat();
			List<CardData> mine = new ArrayList<>(), theirs = new ArrayList<>();
			for (int i = 0; i < 20; i++) {
				mine.add(forward("Mine " + i));
				theirs.add(forward("Theirs " + i));
			}
			mw.gameState.initializeDeck(mine, List.of(), new Random(1));
			mw.gameState.initializeP2MainDeck(theirs, new Random(2));
			mw.gameState.startFirstTurn(turnOf);
			while (mw.gameState.getCurrentPhase() != phase) mw.gameState.advancePhase();
		});
	}

	private static CardData card(String name, String type, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, "Fire", 3,
				type.equals("Forward") ? 7000 : 0, type, false, 0, false, text, false, "", "", null));
	}

	private static CardData forward(String name) { return card(name, "Forward", ""); }

	private CardData theirHand(CardData card) {
		mw.gameState.getIdentity().put(card, false);
		mw.gameState.getP2Hand().add(card);
		return card;
	}

	private CardData seat(boolean isP1, CardData card) {
		mw.gameState.getIdentity().put(card, isP1);
		if (isP1) {
			mw.placeCardInForwardZone(card);
			int slot = mw.p1ForwardCards.indexOf(card);
			mw.p1ForwardStates.set(slot, CardState.ACTIVE);
			mw.p1ForwardPlayedOnTurn.set(slot, -1);
		} else {
			mw.placeP2CardInForwardZone(card);
			int slot = mw.p2ForwardCards.indexOf(card);
			mw.p2ForwardStates.set(slot, CardState.ACTIVE);
			mw.p2ForwardPlayedOnTurn.set(slot, -1);
		}
		return card;
	}

	/** Hands the client {@code actions} as the wire does, each in an event of its own, one straight after another. */
	private void arrives(GameAction... actions) {
		for (GameAction a : actions) {
			GameAction arrived = GameAction.deserialize(a.serialize());
			SwingUtilities.invokeLater(() -> mw.remote().onActionReceived(arrived));
		}
	}

	/** Their play of {@code card}, from the top of their hand as it will stand by then. */
	private static GameAction play(CardData card) {
		return RemoteOpponent.playCardAction(card, 0, List.of(), List.of(), Map.of(), null, Map.of());
	}

	private static GameAction pass(ChoiceKind kind) { return RemoteOpponent.choiceAction(kind, List.of()); }

	/** Their word that they add nothing more above their own entry on top of the Stack. */
	private static GameAction theyAreDone() { return pass(ChoiceKind.STACK_YIELD); }

	private static GameAction attackWith(int idx) {
		return RemoteOpponent.attackAction(ForwardTarget.CardZone.FORWARD, List.of(idx), 7000);
	}

	/** This player's Summon on the Stack, waiting for the opponent's pass. */
	private StackEntry mySummonWaits() throws Exception {
		onEdt(() -> {
			CardData mine = card("My Summon", "Summon", "Draw 1 card.");
			mw.gameState.getIdentity().put(mine, true);
			mw.pushSummonOnStack(mine, true, 0, 0, false, null, false);
			mw.showStackWindow();
		});
		StackEntry entry = mw.gameState.peekStack();
		awaitUntil(() -> mw.remote().isAwaitingStackPass(entry), "the Summon waits for their pass");
		return entry;
	}

	/** Puts {@code card} onto the field as a card from hand arrives, still sliding in as this returns. */
	private void startLanding(CardData card, boolean isP1) {
		mw.gameState.getIdentity().put(card, isP1);
		mw.fieldEntryAnimator.placeWithAnim(card, isP1, FieldEntryAnimator.Style.FROM_HAND,
				() -> { if (isP1) mw.placeCardInForwardZone(card); else mw.placeP2CardInForwardZone(card); });
		assertTrue(mw.isArriving());
	}

	private void assertNoDesync() { assertEquals(List.of(), mw.desyncs); }

	/** Whether the entries on the Stack are these cards', the one that went on it last coming last. */
	private boolean stackHolds(String... names) {
		return mw.gameState.getStack().stream().map(e -> e.source().name()).toList().equals(List.of(names));
	}

	// =========================================================================================
	// What the opponent did waits for this board
	// =========================================================================================

	@Test
	void aPlayWaitsForACardStillSlidingIntoItsSlot() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		CardData landing = card("Landing", "Forward", "When Landing enters the field, draw 1 card.");
		CardData next = forward("Next");
		onEdt(() -> {
			startLanding(landing, false);
			theirHand(next);
			mw.remote().onActionReceived(theyAreDone());
			mw.remote().onActionReceived(play(next));
			assertEquals(List.of(landing), mw.p2ForwardCards, "its ability is still to go on the Stack");
		});

		awaitUntil(() -> stackHolds("Landing"), "which it does once it has landed");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(List.of(landing), mw.p2ForwardCards);
			mw.passStackPriority();
		});

		awaitUntil(() -> mw.p2ForwardCards.contains(next), "then the next card is played");
		assertNoDesync();
	}

	@Test
	void aSecondPlayInOnePriorityWindowWaitsForTheFirstToResolve() throws Exception {
		begin(Player.P2, GamePhase.ATTACK);
		CardData first = card("First", "Summon", "Draw 1 card."), second = card("Second", "Forward", "Back Attack");
		onEdt(() -> {
			seat(false, forward("Attacker"));
			theirHand(first);
			theirHand(second);
			arrives(attackWith(0), play(first), theyAreDone(), play(second));
		});

		awaitUntil(() -> stackHolds("First"), "the Summon is on the Stack");
		letItCatchUp();
		onEdt(() -> {
			assertFalse(mw.p2ForwardCards.contains(second));
			mw.passStackPriority();
		});

		awaitUntil(() -> mw.p2ForwardCards.contains(second), "then the Forward is played, in the same window");
		assertEquals(0, mw.sent(ActionType.BLOCK), "which they have not passed in");
		assertNoDesync();
	}

	@Test
	void aPlayWaitsForTheCardBeforeItAndForWhatItSetOff() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		CardData first  = card("First", "Forward", "When First enters the field, draw 1 card.");
		CardData second = forward("Second");
		onEdt(() -> {
			theirHand(first);
			theirHand(second);
			arrives(play(first), theyAreDone(), play(second));
		});

		awaitUntil(() -> stackHolds("First"), "the first card's ability goes on the Stack");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(List.of(first), mw.p2ForwardCards, "and for that to resolve");
			mw.passStackPriority();
		});

		awaitUntil(() -> mw.p2ForwardCards.contains(second), "then the second is played");
		assertEquals(1, mw.gameState.getP2Hand().size(), "the card drawn is what is left in their hand");
		assertNoDesync();
	}

	@Test
	void aPassDoesNotOvertakeThePlayMadeBeforeIt() throws Exception {
		begin(Player.P2, GamePhase.ATTACK);
		CardData response = card("Response", "Summon", "Draw 1 card.");
		onEdt(() -> {
			seat(false, forward("Attacker"));
			seat(false, forward("Reserve"));
			theirHand(response);
			// The second attack and what was done in it are here before the first has been fought.
			arrives(attackWith(0), pass(ChoiceKind.PRIORITY_PASS), pass(ChoiceKind.PRIORITY_PASS), pass(ChoiceKind.PRIORITY_PASS),
					attackWith(1), play(response), pass(ChoiceKind.PRIORITY_PASS));
		});

		awaitUntil(() -> stackHolds("Response"), "the Summon cast in the second attack is on the Stack");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(1, mw.gameState.getP1DamageZone().size(), "the first attack is over");
			assertEquals(1, mw.sent(ActionType.BLOCK), "the second is still being declared: they cast before they passed");
			mw.passStackPriority();
		});

		awaitUntil(() -> mw.sent(ActionType.BLOCK) == 2, "and their pass ends the round once it has resolved");
		assertNoDesync();
	}

	@Test
	void theNextAttackWaitsForTheBattleBeforeItHoweverQuietTheBoard() throws Exception {
		begin(Player.P2, GamePhase.ATTACK);
		onEdt(() -> {
			seat(false, forward("Attacker"));
			seat(false, forward("Reserve"));
			seat(true, forward("Blocker"));
			arrives(attackWith(0), pass(ChoiceKind.PRIORITY_PASS), attackWith(1));
		});

		awaitUntil(() -> mw.p1InBlockDeclaration(), "this player is choosing a blocker");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(1), "nothing else is going on, but the battle is not over");
			SwingUtilities.invokeLater(mw::handleP1BlockAction);
			arrives(pass(ChoiceKind.PRIORITY_PASS), pass(ChoiceKind.PRIORITY_PASS));
		});

		awaitUntil(() -> mw.p2ForwardStates.get(1) == CardState.DULL, "then the reserve attacks");
		assertEquals(1, mw.gameState.getP1DamageZone().size());
		assertNoDesync();
	}

	@Test
	void aPassOnAnEntryWaitsForTheCardPlayedInResponseToIt() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		StackEntry mine = mySummonWaits();
		CardData ambusher = card("Ambusher", "Forward", "Back Attack [[br]] When Ambusher enters the field, draw 1 card.");
		onEdt(() -> {
			theirHand(ambusher);
			arrives(play(ambusher), pass(ChoiceKind.STACK_PASS));
		});

		awaitUntil(() -> stackHolds("My Summon", "Ambusher"), "the ambusher's ability is above the Summon");
		letItCatchUp();
		onEdt(() -> {
			assertTrue(mw.gameState.getStack().contains(mine), "their pass on the Summon came after that ability");
			mw.passStackPriority();
		});

		awaitUntil(() -> mw.gameState.getStack().isEmpty(), "and resolves the Summon once it is their turn to pass");
		assertEquals(1, mw.gameState.getP1Hand().size());
		assertNoDesync();
	}

	@Test
	void eachPassGoesToTheEntryItWasMadeOn() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		onEdt(() -> seat(true, card("Watcher", "Forward",
				"When a Character enters your opponent's field, draw 1 card.")));
		StackEntry mine = mySummonWaits();
		CardData ambusher = card("Ambusher", "Forward", "Back Attack");
		onEdt(() -> {
			theirHand(ambusher);
			// They passed on the watcher's ability, then on the Summon beneath it.
			arrives(play(ambusher), pass(ChoiceKind.STACK_PASS), pass(ChoiceKind.STACK_PASS));
		});

		awaitUntil(() -> mw.gameState.getStack().isEmpty() && !mw.remote().isParked(), "both resolve");
		assertFalse(mw.remote().isAwaitingStackPass(mine));
		assertEquals(2, mw.gameState.getP1Hand().size());
		String log = mw.gameLogText();
		assertTrue(log.indexOf("Resolving \"Watcher\"") < log.indexOf("Resolving \"My Summon\""), log);
		assertNoDesync();
	}

	@Test
	void aPassSentAheadOfItsRoundDoesNotHoldUpTheOneAWaitIsFor() throws Exception {
		begin(Player.P2, GamePhase.ATTACK);
		mySummonWaits();

		onEdt(() -> arrives(pass(ChoiceKind.PRIORITY_PASS), pass(ChoiceKind.STACK_PASS)));

		awaitUntil(() -> mw.gameState.getStack().isEmpty(), "the Summon was waited on for good");
		assertNoDesync();
	}

	/** Their Summon, on top of the Stack, resolves as far as a question it puts to this player. */
	private void theirSummonAsksThisPlayer() throws Exception {
		awaitUntil(() -> mw.gameState.peekStack() != null && mw.gameState.peekStack().source().name().equals("Asks"),
				"their Summon is on the Stack");
		onEdt(() -> {
			mw.opensQuestions = true;
			SwingUtilities.invokeLater(mw::passStackPriority);
		});
		awaitUntil(() -> mw.question != null, "it asks this player");
	}

	private CardData[] theyHoldASummonThatAsksAndAnAmbusher() {
		for (int i = 0; i < 2; i++) mw.gameState.getP1Hand().add(forward("In hand " + i));
		return new CardData[] { theirHand(card("Asks", "Summon", "Your opponent discards 1 card.")),
				theirHand(card("Ambusher", "Forward", "Back Attack")) };
	}

	@Test
	void aPlayWaitsForAnEffectThatIsStillAskingThisPlayer() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		onEdt(() -> {
			CardData[] hand = theyHoldASummonThatAsksAndAnAmbusher();
			arrives(play(hand[0]), theyAreDone(), play(hand[1]));
		});
		theirSummonAsksThisPlayer();
		letItCatchUp();
		onEdt(() -> {
			assertTrue(mw.p2ForwardCards.isEmpty(), "the Summon has not finished resolving");
			mw.question.exit();
		});

		awaitUntil(() -> !mw.p2ForwardCards.isEmpty(), "then the Forward is played");
		assertNoDesync();
	}

	@Test
	void soDoesOneMadeInResponseToThisPlayersEntry() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		mySummonWaits();
		onEdt(() -> {
			CardData[] hand = theyHoldASummonThatAsksAndAnAmbusher();
			arrives(play(hand[0]), theyAreDone(), play(hand[1]), pass(ChoiceKind.STACK_PASS));
		});
		theirSummonAsksThisPlayer();
		letItCatchUp();
		onEdt(() -> {
			assertTrue(mw.p2ForwardCards.isEmpty(), "the Summon has not finished resolving");
			mw.question.exit();
		});

		awaitUntil(() -> mw.gameState.getStack().isEmpty(), "their pass lets this player's own Summon resolve");
		assertEquals(1, mw.p2ForwardCards.size(), "after the Forward they played");
		assertNoDesync();
	}

	@Test
	void theTurnDoesNotMoveOnUnderAnEntryStillWaitingForTheirPass() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		mySummonWaits();

		onEdt(() -> arrives(RemoteOpponent.phaseAdvanceAction(GamePhase.ATTACK, 1, false), pass(ChoiceKind.STACK_PASS)));

		awaitUntil(() -> mw.gameState.getCurrentPhase() == GamePhase.ATTACK, "the phase moves on");
		String log = mw.gameLogText();
		assertTrue(log.indexOf("Resolving \"My Summon\"") < log.indexOf("Attack Phase"), log);
		assertNoDesync();
	}

	@Test
	void aWaitIsNotHeldUpByWhatItBeganInsideOf() throws Exception {
		begin(Player.P2, GamePhase.ATTACK);
		CardData response = card("Response", "Summon", "Draw 1 card.");
		boolean[] over = {false};
		onEdt(() -> {
			mw.turnFlowGate.beginChoice();           // a pick on the board that opened first
			mw.turnFlowGate.beginPendingTrigger();   // and an EX Burst being dealt with
			mw.turnFlowGate.pendingTriggerDue();
			SwingUtilities.invokeLater(() -> { mw.remote().awaitPriorityPass(); over[0] = true; });
		});
		awaitUntil(() -> mw.remote().isParked(), "this player waits for them in a priority window");

		onEdt(() -> {
			theirHand(response);
			arrives(play(response), theyAreDone());
		});
		awaitUntil(() -> stackHolds("Response"), "neither can end before the wait does, so they can act in it");
		onEdt(() -> {
			mw.passStackPriority();
			arrives(pass(ChoiceKind.PRIORITY_PASS));
		});
		awaitUntil(() -> over[0], "and pass");
		assertNoDesync();
	}

	@Test
	void thisPlayersOwnEntryIsOfferedOnlyOnceTheirPickIsOver() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		onEdt(() -> {
			mw.turnFlowGate.beginChoice();   // the targets of a play that goes above it
			CardData mine = card("My Summon", "Summon", "Draw 1 card.");
			mw.gameState.getIdentity().put(mine, true);
			mw.pushSummonOnStack(mine, true, 0, 0, false, null, false);
			mw.showStackWindow();
		});
		letItCatchUp();
		onEdt(() -> {
			assertFalse(mw.remote().isParked(), "a wait begun here would keep the pick from ending");
			assertEquals(0, mw.passesSent(ChoiceKind.STACK_YIELD));
			mw.turnFlowGate.endChoice();
		});

		awaitUntil(() -> mw.remote().isParked(), "then they are asked");
		onEdt(() -> assertEquals(1, mw.passesSent(ChoiceKind.STACK_YIELD)));
	}

	@Test
	void norIsItHeldBackForGoodByABoardThatNeverSettles() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		onEdt(() -> {
			mw.remote().heldLimitMs = 400;
			mw.turnFlowGate.beginChoice();   // and nothing ever ends it
		});

		mySummonWaits();

		onEdt(() -> assertEquals(1, mw.passesSent(ChoiceKind.STACK_YIELD)));
	}

	// =========================================================================================
	// They may add to the Stack above their own entry until they say they are done
	// =========================================================================================

	@Test
	void aSecondPlayBeforeTheyAreDoneGoesAboveTheFirst() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		CardData first = card("First", "Summon", "Draw 1 card."), second = card("Second", "Summon", "Draw 1 card.");
		onEdt(() -> {
			theirHand(first);
			theirHand(second);
			arrives(play(first), play(second), theyAreDone());
		});

		awaitUntil(() -> stackHolds("First", "Second"), "nothing of theirs has been passed on in between");
		assertNoDesync();
	}

	@Test
	void theOneTheyAddWaitsForTheCardBeforeItToLand() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		CardData landing = card("Landing", "Forward", "When Landing enters the field, draw 1 card.");
		CardData added   = card("Added", "Summon", "Draw 1 card.");
		onEdt(() -> {
			startLanding(landing, false);
			theirHand(added);
			mw.remote().onActionReceived(play(added));
			assertTrue(mw.gameState.getStack().isEmpty(), "what they added it to is not there yet");
		});

		awaitUntil(() -> stackHolds("Landing", "Added"), "then it goes above that");
		assertNoDesync();
	}

	@Test
	void theTurnDoesNotMoveOnWhileTheyMayStillAdd() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		CardData first = card("First", "Summon", "Draw 1 card.");
		onEdt(() -> {
			theirHand(first);
			arrives(play(first), RemoteOpponent.phaseAdvanceAction(GamePhase.ATTACK, 1, false), theyAreDone());
		});
		awaitUntil(() -> stackHolds("First"), "their Summon is on the Stack");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(GamePhase.MAIN_1, mw.gameState.getCurrentPhase());
			assertFalse(mw.remote().waitsForYield(), "their word that they are done is not held up behind it");
			mw.passStackPriority();
		});

		awaitUntil(() -> mw.gameState.getCurrentPhase() == GamePhase.ATTACK, "the phase moves on once it has resolved");
		assertNoDesync();
	}

	@Test
	void nobodyWaitsForThatWordFromAnOpponentWhoHasGone() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		onEdt(() -> {
			CardData theirs = card("Theirs", "Summon", "Draw 1 card.");
			mw.gameState.getIdentity().put(theirs, false);
			mw.pushSummonOnStack(theirs, false, 0, 0, false, null, false);
			assertTrue(mw.remote().waitsForYield());
			mw.remote().cancel();
			assertFalse(mw.remote().waitsForYield(), "the player is asked about it at once");
		});
	}

	@Test
	void wordThatTheyAreDoneWaitsForTheEntryItIsAbout() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		arrives(theyAreDone());
		letItCatchUp();
		onEdt(() -> {
			CardData theirs = card("Theirs", "Summon", "Draw 1 card.");
			mw.gameState.getIdentity().put(theirs, false);
			mw.pushSummonOnStack(theirs, false, 0, 0, false, null, false);
			mw.showStackWindow();
			assertTrue(mw.remote().waitsForYield());
		});
		awaitUntil(() -> !mw.remote().waitsForYield(), "it is there for the entry");
		assertNoDesync();
	}

	@Test
	void thePlayersOwnEntryIsOfferedOncePerTimeItComesToTheTop() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		mySummonWaits();
		CardData response = card("Response", "Summon", "Draw 1 card.");
		onEdt(() -> {
			mw.showStackWindow();   // as anything that looks at the Stack does
			mw.showStackWindow();
			theirHand(response);
			arrives(play(response), theyAreDone());
		});
		awaitUntil(() -> stackHolds("My Summon", "Response"), "they respond");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(1, mw.passesSent(ChoiceKind.STACK_YIELD));
			mw.passStackPriority();
		});

		awaitUntil(() -> mw.passesSent(ChoiceKind.STACK_YIELD) == 2, "theirs resolved, and this player had priority again");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(2, mw.passesSent(ChoiceKind.STACK_YIELD));
			arrives(pass(ChoiceKind.STACK_PASS));
		});
		awaitUntil(() -> mw.gameState.getStack().isEmpty() && !mw.remote().isParked(), "one wait took the pass");
		assertNoDesync();
	}

	@Test
	void aCancelledEntryIsNeitherOfferedNorWaitedOn() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		onEdt(() -> {
			for (boolean isP1 : new boolean[] {true, false}) {
				CardData card = card("Cancelled", "Summon", "Draw 1 card.");
				mw.gameState.getIdentity().put(card, isP1);
				mw.pushSummonOnStack(card, isP1, 0, 0, false, null, false);
				mw.cancelStackEntry(mw.gameState.peekStack());
				mw.showStackWindow();
				assertTrue(mw.gameState.getStack().isEmpty(), "both clients resolve it at once");
			}
		});
		letItCatchUp();
		onEdt(() -> {
			assertEquals(0, mw.passesSent(ChoiceKind.STACK_YIELD));
			assertFalse(mw.remote().isParked());
			assertFalse(mw.remote().showsYieldWait());
		});
	}

	@Test
	void thePlayerIsToldOfAnOpponentWhoTakesTheirTimeAndNoLonger() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		CardData first = card("First", "Summon", "Draw 1 card."), second = card("Second", "Summon", "Draw 1 card.");
		onEdt(() -> {
			theirHand(first);
			theirHand(second);
			arrives(play(first));
		});
		awaitUntil(() -> stackHolds("First"), "their Summon is on the Stack");
		onEdt(() -> assertFalse(mw.remote().showsYieldWait(), "most are done at once"));
		awaitUntil(() -> mw.remote().showsYieldWait(), "they are thinking");

		onEdt(() -> arrives(play(second)));
		awaitUntil(() -> stackHolds("First", "Second"), "they add another");
		onEdt(() -> assertFalse(mw.remote().showsYieldWait(), "which is a wait of its own"));
		awaitUntil(() -> mw.remote().showsYieldWait(), "they are thinking again");

		onEdt(() -> arrives(theyAreDone()));
		awaitUntil(() -> !mw.remote().showsYieldWait(), "and are done");
		onEdt(() -> mw.passStackPriority());
		awaitUntil(() -> mw.remote().showsYieldWait(), "the first is on top again, and they may add to it");
		onEdt(() -> {
			mw.remote().cancel();   // the connection is lost
			assertFalse(mw.remote().showsYieldWait());
		});
	}

	@Test
	void aPointOfDamageHasArrivedOnceItIsTurnedOver() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		CardData burst = MainWindow.buildCardData(new DeckCardDetail(null, "Burst", "Fire", 3, 0, "Summon", false, 0,
				true, "EX BURST Draw 1 card.", false, "", "", null));
		onEdt(() -> {
			mw.gameState.getIdentity().put(burst, true);
			mw.gameState.getP1MainDeck().addFirst(burst);
			mw.opensQuestions = true;
			mw.p1TakeDamage();
			assertTrue(mw.isArriving(), "its EX Burst is still to come");
		});

		awaitUntil(() -> mw.question != null, "the player is asked about the EX Burst");
		onEdt(() -> {
			assertEquals(List.of(false), mw.arrivingWhenAsked, "a wait that began here would never end");
			mw.question.exit();
		});
	}

	@Test
	void anActionIsNotHeldForGoodByABoardThatNeverSettles() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		CardData held = forward("Held");
		onEdt(() -> {
			theirHand(held);
			mw.remote().heldLimitMs = 400;
			mw.deciding = true;
			mw.turnFlowGate.beginPendingTrigger();   // and nothing ever ends it
			arrives(play(held));
		});

		Thread.sleep(900);
		onEdt(() -> {
			assertTrue(mw.p2ForwardCards.isEmpty(), "a player who is deciding is given the time they take");
			mw.deciding = false;
		});

		awaitUntil(() -> mw.p2ForwardCards.contains(held), "the game stopped for both players");
	}

	// =========================================================================================
	// What this player does waits for their own board
	// =========================================================================================

	@Test
	void nothingCanBePlayedUntilTheLastCardHasLanded() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		CardData summon = card("Summon", "Summon", "Draw 1 card.");
		onEdt(() -> {
			assertTrue(mw.castTimingWindowOpen(summon));
			startLanding(forward("Landing"), true);
			assertFalse(mw.castTimingWindowOpen(summon), "their client would resolve the arrival first");
			assertFalse(mw.stackLetsP1Act(), "nor use an ability");
			assertFalse(mw.priming.primingTimingWindowOpen(true), "nor prime");
		});

		awaitUntil(() -> !mw.isArriving(), "it lands");
		onEdt(() -> assertTrue(mw.castTimingWindowOpen(summon) && mw.stackLetsP1Act()));
	}

	@Test
	void againstTheCpuNothingWaits() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		onEdt(() -> {
			mw.remote().cancel();
			mw.opponent = new ComputerPlayer(mw);
			startLanding(forward("Landing"), true);
			assertTrue(mw.castTimingWindowOpen(forward("Next")));
			mw.opponent = new RemoteOpponent(mw, mock(GameConnection.class), mw.matchSetup);
		});
	}

	@Test
	void nextWaitsForACardStillLanding() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		onEdt(() -> {
			startLanding(forward("Landing"), true);
			mw.nextPhaseButton.setEnabled(true);
			mw.nextPhaseButton.doClick(0);
			mw.nextPhaseButton.doClick(0);
			assertEquals(0, mw.sent(ActionType.PRIORITY_OFFER));
		});

		awaitUntil(() -> mw.sent(ActionType.PRIORITY_OFFER) > 0, "the click was lost");
		letItCatchUp();
		onEdt(() -> assertEquals(1, mw.sent(ActionType.PRIORITY_OFFER), "one phase, however often it was clicked"));
	}

	@Test
	void nextIsForgottenWhenTheCardThatLandedPutsAnAbilityOnTheStack() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		onEdt(() -> {
			startLanding(card("Landing", "Forward", "When Landing enters the field, draw 1 card."), true);
			mw.nextPhaseButton.setEnabled(true);
			mw.nextPhaseButton.doClick(0);
		});

		awaitUntil(() -> mw.remote().isParked(), "the ability waits for the opponent");
		letItCatchUp();
		onEdt(() -> assertEquals(0, mw.sent(ActionType.PRIORITY_OFFER)));
	}

	// =========================================================================================
	// A step of the turn is not taken over what the last one set off
	// =========================================================================================

	@Test
	void priorityOnAnAttackIsPassedOnlyOnceItsAbilitiesHaveResolved() throws Exception {
		begin(Player.P1, GamePhase.ATTACK);
		onEdt(() -> {
			seat(true, card("Attacker", "Forward", "When Attacker attacks, draw 1 card."));
			mw.attackSubStep = 1;
			mw.executeP1Attack(List.of(0));
		});
		awaitUntil(() -> mw.remote().isParked(), "the ability waits for the opponent");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(1, mw.sent(ActionType.ATTACK));
			assertEquals(0, mw.passesSent(ChoiceKind.PRIORITY_PASS), "a pass now would be about the ability");
			arrives(pass(ChoiceKind.STACK_PASS));
		});

		awaitUntil(() -> mw.passesSent(ChoiceKind.PRIORITY_PASS) == 1, "then priority is passed on the attack");
	}

	// =========================================================================================
	// The opponent acts in a window of this player's turn, and this player has priority again
	// =========================================================================================

	/** What the opponent sends in place of a pass once what they played in the window has resolved. */
	private static GameAction acted() { return RemoteOpponent.choiceAction(ChoiceKind.PRIORITY_PASS, RemoteOpponent.ACTED); }

	@Test
	void aPhaseTheOpponentActedInIsOfferedAgain() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		CardData response = card("Response", "Summon", "Draw 1 card.");
		onEdt(() -> {
			theirHand(response);
			arrives(play(response), acted());
			SwingUtilities.invokeLater(mw::onNextPhase);   // which waits for them
		});
		awaitUntil(() -> stackHolds("Response"), "their Summon is on the Stack");
		letItCatchUp();
		onEdt(() -> {
			assertFalse(mw.gameLogText().contains("priority returns to you"), "which comes first");
			mw.passStackPriority();
		});

		awaitUntil(() -> mw.gameLogText().contains("priority returns to you"), "then this player has priority");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(GamePhase.MAIN_1, mw.gameState.getCurrentPhase(), "in the same phase");
			assertTrue(mw.nextPhaseButton.isEnabled());
			assertFalse(mw.remote().isParked());
			assertEquals(1, mw.sent(ActionType.PRIORITY_OFFER));
			arrives(pass(ChoiceKind.PRIORITY_PASS));
			SwingUtilities.invokeLater(mw::onNextPhase);
		});

		awaitUntil(() -> mw.gameState.getCurrentPhase() != GamePhase.MAIN_1, "a pass from each of them in a row ends it");
		assertEquals(2, mw.sent(ActionType.PRIORITY_OFFER));
		assertNoDesync();
	}

	@Test
	void aCombatStepTheOpponentActedInStartsItsRoundAgain() throws Exception {
		begin(Player.P1, GamePhase.ATTACK);
		onEdt(() -> {
			seat(true, forward("Attacker"));
			mw.attackSubStep = 1;
			arrives(acted());
			SwingUtilities.invokeLater(() -> mw.executeP1Attack(List.of(0)));
		});
		awaitUntil(() -> mw.passesSent(ChoiceKind.PRIORITY_PASS) == 2, "this player is asked on the attack again");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(1, mw.attackSubStep, "with no block declared yet");
			arrives(pass(ChoiceKind.PRIORITY_PASS));
		});

		awaitUntil(() -> mw.attackSubStep == 2, "then the block is");
		assertNoDesync();
	}

	@Test
	void aPlayInTheOpponentsPhaseGivesItBackToThem() throws Exception {
		begin(Player.P2, GamePhase.MAIN_1);
		CardData mine = card("Mine", "Summon", "Draw 1 card.");
		onEdt(() -> {
			mw.gameState.getIdentity().put(mine, true);
			mw.gameState.getP1Hand().add(mine);
			for (int i = 0; i < 3; i++) TestCards.placeP1Backup(mw, TestCards.makeBackup("Aide " + i, "Fire", 1));
			mw.holdPriorityForPhaseOffer();
			assertTrue(mw.p1IsHoldingCombatPriority());
			mw.executePlay(mine, mw.gameState.getP1Hand().indexOf(mine), List.of(), List.of(0, 1, 2), Map.of(), Map.of());
		});
		awaitUntil(() -> mw.remote().isParked(), "the Summon waits for the opponent");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(0, mw.passesSent(ChoiceKind.PRIORITY_PASS), "priority goes back only once it has resolved");
			arrives(pass(ChoiceKind.STACK_PASS));
		});

		awaitUntil(() -> mw.passesSent(ChoiceKind.PRIORITY_PASS) == 1, "then it does");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(List.of(1), mw.sent.getLast().payload().getJSONArray("indices").toList(), "as a play, not a pass");
			assertFalse(mw.p1IsHoldingCombatPriority());
			assertEquals(1, mw.passesSent(ChoiceKind.PRIORITY_PASS), "once");
		});
		assertNoDesync();
	}

	@Test
	void mainPhase1WaitsForWhatTheTurnsDrawSetOff() throws Exception {
		begin(Player.P2, GamePhase.END);
		onEdt(() -> {
			seat(true, card("Reader", "Forward", "When you draw a card, Reader gains +1000 power until the end of the turn."));
			mw.gameState.advancePhase();
			mw.turnPhases().runP1TurnStart();
		});
		awaitUntil(() -> mw.remote().isParked(), "the first of the two abilities waits for the opponent");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(GamePhase.DRAW, mw.gameState.getCurrentPhase());
			assertEquals(1, mw.sent(ActionType.ADVANCE_PHASE), "only into the Draw Phase");
			arrives(pass(ChoiceKind.STACK_PASS), pass(ChoiceKind.STACK_PASS));
		});

		awaitUntil(() -> mw.gameState.getCurrentPhase() == GamePhase.MAIN_1, "then the turn goes on");
		assertEquals(2, mw.sent(ActionType.ADVANCE_PHASE));
	}

	@Test
	void anAttackPhaseWithNoAttackerStillWaitsForItsOwnAbilities() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		onEdt(() -> {
			CardData reader = seat(true, card("Reader", "Forward",
					"At the beginning of the Attack Phase during each of your turns, draw 1 card."));
			mw.p1ForwardStates.set(mw.p1ForwardCards.indexOf(reader), CardState.DULL);
			arrives(pass(ChoiceKind.PRIORITY_PASS));
			mw.onNextPhase();
		});
		awaitUntil(() -> mw.remote().isParked(), "the ability waits for the opponent");
		letItCatchUp();
		onEdt(() -> {
			assertEquals(GamePhase.ATTACK, mw.gameState.getCurrentPhase());
			arrives(pass(ChoiceKind.STACK_PASS));
		});

		awaitUntil(() -> mw.gameState.getCurrentPhase() == GamePhase.MAIN_2, "then the phase is over");
	}

	// =========================================================================================
	// The opponent hears of an action before anything it sets off asks them a question
	// =========================================================================================

	/** Seats, on the opponent's side, an ability that has them choose as it goes on the Stack. */
	private void theyWatchFor(String event) {
		for (int i = 0; i < 2; i++) seat(true, forward("Mine to choose " + i));
		seat(false, card("Watcher", "Forward", event + ", choose 1 Forward opponent controls. Dull it."));
	}

	private void assertTheyWereToldOf(ActionType type, Runnable action) throws Exception {
		onEdt(() -> SwingUtilities.invokeLater(action));
		awaitUntil(() -> mw.remote().isParked(), "their ability asks them which Forward");
		onEdt(() -> {
			assertTrue(mw.gameState.getStack().isEmpty(), "before it is on the Stack");
			assertEquals(1, mw.sent(type), "they cannot answer about something they have not been told of");
		});
	}

	@Test
	void anAttackIsSentBeforeTheDefendersAbilitiesAskThem() throws Exception {
		begin(Player.P1, GamePhase.ATTACK);
		onEdt(() -> {
			theyWatchFor("When a Forward opponent controls attacks");
			mw.attackSubStep = 1;
		});

		assertTheyWereToldOf(ActionType.ATTACK, () -> mw.executeP1Attack(List.of(0)));
	}

	@Test
	void soIsAPartysAttack() throws Exception {
		begin(Player.P1, GamePhase.ATTACK);
		onEdt(() -> {
			theyWatchFor("When a Forward opponent controls attacks");
			mw.attackSubStep = 1;
		});

		assertTheyWereToldOf(ActionType.ATTACK, () -> mw.executeP1Attack(List.of(0, 1)));
	}

	@Test
	void soIsTheAttackOfAMonsterActingAsAForward() throws Exception {
		begin(Player.P1, GamePhase.ATTACK);
		onEdt(() -> {
			theyWatchFor("When a Forward opponent controls attacks");
			CardData monster = card("Monster", "Monster", "Monster is also a Forward with 7000 power.");
			mw.gameState.getIdentity().put(monster, true);
			mw.placeCardInMonsterZone(monster);
			mw.attackSubStep = 1;
		});

		assertTheyWereToldOf(ActionType.ATTACK, () -> mw.executeP1Attack(
				List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER).slotCode())));
	}

	@Test
	void soIsTheAttackOfABackupActingAsAForward() throws Exception {
		begin(Player.P1, GamePhase.ATTACK);
		onEdt(() -> {
			theyWatchFor("When a Forward opponent controls attacks");
			CardData backup = card("Backup", "Backup", "Backup is also a Forward with 7000 power.");
			mw.gameState.getIdentity().put(backup, true);
			mw.placeCardInFirstBackupSlot(backup);
			mw.attackSubStep = 1;
		});

		assertTheyWereToldOf(ActionType.ATTACK, () -> mw.executeP1Attack(
				List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP).slotCode())));
	}

	/** This player's Backup, broken for CP to pay for a play. */
	private Map<Integer, String> aBackupToBreak() {
		CardData backup = card("Payment", "Backup", "");
		mw.gameState.getIdentity().put(backup, true);
		mw.placeCardInFirstBackupSlot(backup);
		return Map.of(0, "Fire");
	}

	@Test
	void aCharactersCastIsSentBeforeItsPaymentSetsAnythingOff() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		CardData cast = forward("Cast");
		Map<Integer, String> breaks = new HashMap<>();
		onEdt(() -> {
			theyWatchFor("When a Character opponent controls is put from the field into the Break Zone");
			breaks.putAll(aBackupToBreak());
			mw.gameState.getP1Hand().add(cast);
			mw.gameState.getIdentity().put(cast, true);
		});

		assertTheyWereToldOf(ActionType.PLAY_CARD,
				() -> mw.executePlay(cast, 0, List.of(), List.of(), Map.of(), breaks));
	}

	@Test
	void soIsALimitBreakPlay() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		CardData lb = forward("Limit Break");
		Map<Integer, String> breaks = new HashMap<>();
		onEdt(() -> {
			theyWatchFor("When a Character opponent controls is put from the field into the Break Zone");
			breaks.putAll(aBackupToBreak());
			mw.gameState.getP1LbDeck().add(lb);
			mw.gameState.getIdentity().put(lb, true);
		});

		assertTheyWereToldOf(ActionType.LB_PLAY,
				() -> mw.executeLbPlay(lb, 0, Set.of(), List.of(), List.of(), breaks));
	}

	@Test
	void soIsAWarpPlay() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		CardData warped = card("Warped", "Forward", "Warp 2 -- 《Fire》");
		Map<Integer, String> breaks = new HashMap<>();
		onEdt(() -> {
			theyWatchFor("When a Character opponent controls is put from the field into the Break Zone");
			breaks.putAll(aBackupToBreak());
			mw.gameState.getP1Hand().add(warped);
			mw.gameState.getIdentity().put(warped, true);
		});

		assertTheyWereToldOf(ActionType.WARP_PLAY,
				() -> mw.executeWarpPlay(warped, 0, List.of(), List.of(), Map.of(), breaks));
	}

	// =========================================================================================
	// Art that does not come
	// =========================================================================================

	@Test
	void aCardWhoseArtNeverComesLandsAllTheSame() throws Exception {
		begin(Player.P1, GamePhase.MAIN_1);
		try (ServerSocket silent = new ServerSocket(0, 5, InetAddress.getLoopbackAddress())) {
			String url = "http://127.0.0.1:" + silent.getLocalPort() + "/card.png";
			CardData landing = MainWindow.buildCardData(new DeckCardDetail(url, "Landing", "Fire", 3, 7000,
					"Forward", false, 0, false, "When Landing enters the field, draw 1 card.", false, "", "", null));
			onEdt(() -> {
				mw.fieldEntryAnimator.artWaitMs = 500;
				startLanding(landing, true);
				// A slot with a size, as on a board that is shown: the art is asked for only then.
				mw.findFieldSlotLabel(landing, true).setSize(100, 140);
			});
			Thread.sleep(200);
			onEdt(() -> assertTrue(mw.isArriving(), "it waits for its art"));

			awaitUntil(() -> stackHolds("Landing"), "it lands without it, and its ability triggers");
			onEdt(() -> assertFalse(mw.isArriving()));
		}
	}
}
