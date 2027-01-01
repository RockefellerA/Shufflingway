package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.SecondaryLoop;
import java.awt.Toolkit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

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
 * Adding to the Stack above one's own entry before the opponent answers it, in a networked game: both clients in
 * one JVM, each fed what the other sends, one message to an event, in the order it was sent.
 *
 * <p>Neither board is shown, so a client notes each entry its Stack window would open on, and a test presses Add and
 * OK for its player. {@link HoldPriorityTest} has the same against the CPU, and {@link InboundOrderTest} what one
 * client does with messages that come at an awkward moment.
 *
 * <p>The two share one event loop, so no test can have an effect ask a player something as it resolves: the other
 * client would wait for the answer on top of the wait it has to come out of.
 */
@Timeout(60)
class HoldPriorityOnlineTest {

	/** One client, whose player is asked about every entry unless {@link #auto}. */
	private static final class Seat extends MainWindow {
		final String name;
		Seat other;
		/** Whether this player's setting is Auto, which passes for them with nothing to play. */
		boolean auto = false;
		/** The entry the Stack window is up on, or {@code null}. */
		StackEntry window;
		/** The card of each entry the window opened on, oldest first. */
		final List<String> asked   = new ArrayList<>();
		final List<String> desyncs = new ArrayList<>();
		/** Whether the window ever opened with something still on its way. */
		boolean askedTooSoon;
		/** What this client sent, by what each message is. */
		final List<String> sent    = new ArrayList<>();

		Seat(String name, boolean isHost) {
			this.name  = name;
			matchSetup = new MatchSetup(1, List.of("x"), "Deck", "Opponent", 7L, isHost, true);
			GameConnection wire = mock(GameConnection.class);
			when(wire.isConnected()).thenReturn(true);
			doAnswer(call -> { carry(call.getArgument(0)); return null; }).when(wire).send(any());
			opponent = new RemoteOpponent(this, wire, matchSetup);
			autoAbilityTriggers.stackOrderChooser = offered -> offered;   // the order they come in
		}

		/** What this client has sent and the other is not given yet, or {@code null} while messages go straight through. */
		List<String> held;

		private void carry(GameAction action) {
			sent.add(action.type() == ActionType.CHOICE ? action.payload().getString("kind") : action.type().name());
			if (held != null) held.add(action.serialize()); else deliver(action.serialize());
		}

		/** Gives the other client what was held back, in the order it was sent. */
		void deliverHeld() {
			List<String> lines = held;
			held = null;
			lines.forEach(this::deliver);
		}

		private void deliver(String line) {
			SwingUtilities.invokeLater(() -> {
				GameAction arrived = GameAction.deserialize(line);
				if (arrived.type() == ActionType.STATE_CHECKSUM) other.onRemoteChecksum(arrived.payload());
				else other.remote().onActionReceived(arrived);
			});
		}

		RemoteOpponent remote() { return (RemoteOpponent) opponent; }

		long sent(ChoiceKind kind) { return sent.stream().filter(kind.name()::equals).count(); }

		@Override boolean waitsForStackPasses() { return true; }
		@Override boolean canAskOnTheStack()    { return true; }
		@Override boolean passesByItself()      { return auto; }

		/** This player takes the last option of every list they are shown: of the entries on the Stack, the top one. */
		@Override int decideOption(boolean chooserIsP1, int optionCount, String waitPrompt, IntSupplier localPick,
				IntSupplier cpuPick) {
			return super.decideOption(chooserIsP1, optionCount, waitPrompt, () -> optionCount - 1, cpuPick);
		}

		/** This player takes up every offer. */
		@Override int showEffectOptionDialog(String message, String title, Object[] options) { return 0; }

		@Override void openStackWindow(StackEntry entry) {
			window = entry;
			asked.add(entry.source().name());
			askedTooSoon |= isArriving();
		}

		/** Presses Add, or Respond, in the Stack window on {@code card}. */
		void act(String card) {
			assertEquals(card, window == null ? null : window.source().name(), name + "'s window");
			assertTrue(window == gameState.peekStack());
			respondOnStack();
			assertTrue(stackLetsP1Act());
		}

		/** Presses OK, or Pass, in the Stack window on {@code card}. */
		void pass(String card) {
			assertEquals(card, window == null ? null : window.source().name(), name + "'s window");
			assertTrue(window == gameState.peekStack());
			window = null;
			passInStackWindow();
		}

		/** Plays the card {@code card} from this player's hand, for nothing. */
		void play(String card) { play(card, Map.of()); }

		/** Plays it for the CP of the Backups in {@code breaks}, each put into the Break Zone for it. */
		void play(String card, Map<Integer, String> breaks) {
			List<CardData> hand = gameState.getP1Hand();
			for (int i = 0; i < hand.size(); i++)
				if (hand.get(i).name().equals(card)) {
					window = null;
					executePlay(hand.get(i), i, List.of(), List.of(), Map.of(), breaks);
					return;
				}
			throw new AssertionError(name + " has no " + card);
		}

		/** The pick this player has open on the board, which holds the event loop until the test ends it. */
		SecondaryLoop pick;

		@Override List<ForwardTarget> selectFieldTargetsInPlace(List<ForwardTarget> eligible, int count, boolean upTo,
				String title) {
			pick = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
			turnFlowGate.beginChoice();
			try { pick.enter(); } finally { turnFlowGate.endChoice(); }
			pick = null;
			return List.of(eligible.get(0));
		}

		/** The cards of the entries on the Stack, the top one first. */
		List<String> stack() { return gameState.getStack().reversed().stream().map(e -> e.source().name()).toList(); }

		@Override void reportDesync(String detail) { desyncs.add(detail); }

		@Override JDialog buildWaitingForOpponentDialog(String prompt) {
			return new JDialog(frame, prompt, false) {
				@Override public void setVisible(boolean show) { }
			};
		}
	}

	private Seat host, joiner;

	@AfterEach
	void endTheGame() throws Exception {
		if (host != null) onEdt(() -> { host.remote().cancel(); joiner.remote().cancel(); });
	}

	private static void onEdt(Runnable body) throws Exception {
		Throwable[] thrown = {null};
		SwingUtilities.invokeAndWait(() -> {
			try { body.run(); } catch (Throwable t) { thrown[0] = t; }
		});
		if (thrown[0] instanceof Error e) throw e;
		if (thrown[0] != null) throw new AssertionError(thrown[0]);
	}

	private void awaitUntil(BooleanSupplier check, String what) throws Exception {
		boolean[] held = {false};
		for (int i = 0; i < 250; i++) {
			onEdt(() -> held[0] = check.getAsBoolean());
			if (held[0]) return;
			Thread.sleep(20);
		}
		throw new AssertionError(what + "\nhost stack " + host.stack() + ", asked " + host.asked + ", sent " + host.sent
				+ "\njoiner stack " + joiner.stack() + ", asked " + joiner.asked + ", sent " + joiner.sent);
	}

	/** Does the same thing to each client's copy of the game, told whether the host is P1 on it. */
	private void both(BiConsumer<Seat, Boolean> change) throws Exception {
		onEdt(() -> {
			change.accept(host, true);
			change.accept(joiner, false);
		});
	}

	/** Deals both clients one game, and plays it as far as {@code phase} of the host's first turn. */
	private void begin(GamePhase phase) throws Exception {
		onEdt(() -> {
			host   = new Seat("host", true);
			joiner = new Seat("joiner", false);
			host.other = joiner;
			joiner.other = host;
		});
		both((mw, hostIsP1) -> {
			List<CardData> hostDeck = new ArrayList<>(), joinerDeck = new ArrayList<>();
			for (int i = 0; i < 20; i++) {
				hostDeck.add(forward("Host " + i));
				joinerDeck.add(forward("Joiner " + i));
			}
			mw.gameState.initializeDeck(hostIsP1 ? hostDeck : joinerDeck, List.of(), mw.matchSetup.localDeckRandom());
			mw.gameState.initializeP2MainDeck(hostIsP1 ? joinerDeck : hostDeck, mw.matchSetup.remoteDeckRandom());
			mw.gameState.startFirstTurn(hostIsP1 ? Player.P1 : Player.P2);
			while (mw.gameState.getCurrentPhase() != phase) mw.gameState.advancePhase();
		});
	}

	private static CardData card(String name, String type, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, "Fire", 3,
				type.equals("Forward") ? 7000 : 0, type, false, 0, false, text, false, "", "", null));
	}

	private static CardData forward(String name) { return card(name, "Forward", ""); }

	private static CardData draws(String name) { return card(name, "Summon", "Draw 1 card."); }

	/** Puts a card into a player's hand on both clients. */
	private void hold(boolean hosts, String name, String type, String text) throws Exception {
		both((mw, hostIsP1) -> {
			boolean isP1 = hosts == hostIsP1;
			CardData card = card(name, type, text);
			mw.gameState.getIdentity().put(card, isP1);
			(isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(card);
		});
	}

	private void holdSummon(boolean hosts, String name) throws Exception { hold(hosts, name, "Summon", "Draw 1 card."); }

	/** Puts a Forward onto a player's field on both clients, there since before this turn. */
	private void seat(boolean hosts, String name, String text) throws Exception {
		both((mw, hostIsP1) -> {
			boolean isP1 = hosts == hostIsP1;
			CardData card = card(name, "Forward", text);
			mw.gameState.getIdentity().put(card, isP1);
			if (isP1) mw.placeCardInForwardZone(card); else mw.placeP2CardInForwardZone(card);
			int slot = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).indexOf(card);
			(isP1 ? mw.p1ForwardStates : mw.p2ForwardStates).set(slot, CardState.ACTIVE);
			(isP1 ? mw.p1ForwardPlayedOnTurn : mw.p2ForwardPlayedOnTurn).set(slot, -1);
		});
	}

	private void isAsked(Seat seat, String card) throws Exception {
		awaitUntil(() -> seat.window != null && seat.window.source().name().equals(card)
				&& seat.gameState.peekStack() == seat.window, seat.name + " is asked about " + card);
	}

	private void add(Seat seat, String above, String card) throws Exception {
		isAsked(seat, above);
		onEdt(() -> {
			seat.act(above);
			seat.play(card);
		});
	}

	private void passes(Seat seat, String card) throws Exception {
		isAsked(seat, card);
		onEdt(() -> seat.pass(card));
	}

	/** Long enough for every message on its way, and everything looked at on a timer, to have been dealt with. */
	private static void letThemCatchUp() throws Exception { Thread.sleep(250); }

	/** Both are done with the Stack, nobody is waiting, and the two boards are the same. */
	private void endsInStep() throws Exception {
		awaitUntil(() -> host.stack().isEmpty() && joiner.stack().isEmpty()
				&& !host.remote().isParked() && !joiner.remote().isParked(), "the Stack resolves");
		letThemCatchUp();
		onEdt(() -> {
			assertEquals("", MatchChecksum.differences(MatchChecksum.ofCombat(host, true, 1),
					MatchChecksum.ofCombat(joiner, false, 1), true), "the two boards");
			assertEquals(List.of(), host.desyncs);
			assertEquals(List.of(), joiner.desyncs);
			assertFalse(host.remote().isParked() || joiner.remote().isParked());
			assertEquals(resolutions(host), resolutions(joiner), "in one order on both");
			for (Seat seat : List.of(host, joiner))
				assertFalse(seat.gameLogText().contains("[Sync]"), seat.gameLogText());
		});
	}

	/** The cards whose entries resolved, in order. */
	private static List<String> resolutions(Seat seat) {
		return seat.gameLogText().lines().filter(l -> l.contains("Resolving \""))
				.map(l -> l.replaceFirst(".*Resolving \"([^\"]+)\".*", "$1")).toList();
	}

	// =========================================================================================

	@Test
	void aSecondPlayGoesAboveTheFirstBeforeTheOpponentIsAskedAboutEither() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		holdSummon(true, "Second");
		onEdt(() -> host.play("First"));
		isAsked(host, "First");
		letThemCatchUp();
		onEdt(() -> {
			assertEquals(List.of("First"), joiner.stack(), "they see it");
			assertEquals(List.of(), joiner.asked, "and wait to hear whether more is added");
			assertTrue(joiner.gameState.getStack().size() == 1 && !joiner.stackLetsP1Act());
		});

		add(host, "First", "Second");
		isAsked(host, "Second");
		letThemCatchUp();
		onEdt(() -> {
			assertEquals(List.of("Second", "First"), joiner.stack());
			assertEquals(List.of(), joiner.asked);
		});

		passes(host, "Second");
		passes(joiner, "Second");
		isAsked(host, "First");   // priority is the turn player's again as it resolves
		letThemCatchUp();
		onEdt(() -> assertEquals(List.of("Second"), joiner.asked));
		passes(host, "First");
		passes(joiner, "First");

		endsInStep();
		onEdt(() -> {
			assertEquals(List.of("Second", "First"), resolutions(host));
			assertEquals(List.of("First", "Second", "First"), host.asked);
			assertEquals(List.of("Second", "First"), joiner.asked);
			assertEquals(2, host.sent(ChoiceKind.STACK_YIELD), "one for each time it was told of one");
			assertEquals(2, joiner.sent(ChoiceKind.STACK_PASS));
		});
	}

	@Test
	void theOpponentRespondsToEachOfThem() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		holdSummon(true, "Second");
		holdSummon(false, "Answer");
		holdSummon(false, "Another");
		onEdt(() -> host.play("First"));
		add(host, "First", "Second");
		passes(host, "Second");

		add(joiner, "Second", "Answer");
		isAsked(joiner, "Answer");   // their own, which they may add to first
		passes(joiner, "Answer");
		passes(host, "Answer");
		// Second is on top again: the host may add to it before the joiner has it, and is already waiting for a pass on it.
		isAsked(host, "Second");
		letThemCatchUp();
		onEdt(() -> assertEquals(List.of("Second", "Answer"), joiner.asked));
		passes(host, "Second");
		passes(joiner, "Second");

		passes(host, "First");
		add(joiner, "First", "Another");
		passes(joiner, "Another");
		passes(host, "Another");
		passes(host, "First");
		passes(joiner, "First");

		endsInStep();
		onEdt(() -> assertEquals(List.of("Answer", "Second", "Another", "First"), resolutions(host)));
	}

	@Test
	void theResponseIsAnsweredAboveAnEntryStillWaitedOn() throws Exception {
		begin(GamePhase.MAIN_1);
		for (String summon : List.of("First", "Second", "Third")) holdSummon(true, summon);
		holdSummon(false, "Answer");
		onEdt(() -> host.play("First"));
		passes(host, "First");
		add(joiner, "First", "Answer");
		passes(joiner, "Answer");
		add(host, "Answer", "Second");   // in response, and one more above it
		add(host, "Second", "Third");
		passes(host, "Third");
		passes(joiner, "Third");
		passes(host, "Second");
		passes(joiner, "Second");
		// Back to the joiner's own: they may add to it again before the host has it.
		passes(joiner, "Answer");
		passes(host, "Answer");
		passes(host, "First");
		passes(joiner, "First");

		endsInStep();
		onEdt(() -> assertEquals(List.of("Third", "Second", "Answer", "First"), resolutions(joiner)));
	}

	@Test
	void onePlayerOnAutoAndTheOtherOnWait() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		holdSummon(true, "Second");
		onEdt(() -> {
			host.auto = true;
			joiner.auto = false;
			host.play("First");
		});
		// The host has a Summon left but nothing to cast it with, so their client is done with each at once.
		isAsked(joiner, "First");
		onEdt(() -> assertEquals(List.of(), host.asked));
		passes(joiner, "First");
		endsInStep();

		onEdt(() -> {
			host.auto = false;
			joiner.auto = true;
			host.play("Second");
		});
		isAsked(host, "Second");
		letThemCatchUp();
		onEdt(() -> assertEquals(List.of("First"), joiner.asked, "not before the host is done, whatever their setting"));
		passes(host, "Second");
		passes(joiner, "Second");
		endsInStep();
	}

	@Test
	void triggersOfBothPlayersTogether() throws Exception {
		begin(GamePhase.MAIN_1);
		seat(true,  "Greeter", "When a Character other than Greeter enters your field, draw 1 card.");
		seat(false, "Spy", "When a Character enters your opponent's field, draw 1 card.");
		hold(true, "Arrival", "Forward", "When Arrival enters the field, draw 1 card.");
		holdSummon(true, "Added");
		onEdt(() -> host.play("Arrival"));
		awaitUntil(() -> host.stack().size() == 3 && joiner.stack().size() == 3, "all three trigger");
		onEdt(() -> assertEquals(host.stack(), joiner.stack(), "in one order"));

		// The joiner's went on last and is theirs to add to first; then the host's two, each with a Summon or not.
		passes(joiner, "Spy");
		passes(host, "Spy");
		String[] top = {null, null};
		onEdt(() -> { top[0] = host.stack().get(0); top[1] = host.stack().get(1); });
		add(host, top[0], "Added");
		passes(host, "Added");
		passes(joiner, "Added");
		passes(host, top[0]);
		passes(joiner, top[0]);
		passes(host, top[1]);
		passes(joiner, top[1]);

		endsInStep();
		onEdt(() -> assertEquals(List.of("Spy", "Added", top[0], top[1]), resolutions(joiner)));
	}

	@Test
	void anEntryCancelledByAResponse() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		holdSummon(true, "Second");
		hold(false, "Cancels", "Summon", "Choose 1 Summon. Cancel its effect.");
		onEdt(() -> host.play("First"));
		add(host, "First", "Second");
		passes(host, "Second");
		isAsked(joiner, "Second");
		onEdt(() -> {
			joiner.act("Second");
			joiner.play("Cancels");
		});
		passes(joiner, "Cancels");
		passes(host, "Cancels");
		// Second goes at once on both, with nobody asked about it again; First is asked about as ever.
		passes(host, "First");
		passes(joiner, "First");
		endsInStep();
		onEdt(() -> {
			assertEquals(List.of("First", "Second", "Cancels", "First"), host.asked);
			assertEquals(List.of("Second", "Cancels", "First"), joiner.asked);
			assertEquals(List.of("Cancels", "First"), resolutions(host));
		});
	}

	@Test
	void anEntryRedirectedByAResponse() throws Exception {
		begin(GamePhase.MAIN_1);
		seat(false, "Target", "");
		hold(true, "Bolt", "Forward", "When Bolt enters the field, choose 1 Forward opponent controls. Deal it 7000 damage.");
		hold(false, "Calbrena", "Forward", "Back Attack[[br]] When Calbrena enters the field, choose 1 ability that is choosing "
				+ "only 1 Character either player controls. The ability is now choosing Calbrena instead, if possible.");   // 20-024H
		onEdt(() -> host.play("Bolt"));
		passes(host, "Bolt");
		add(joiner, "Bolt", "Calbrena");
		passes(joiner, "Calbrena");
		passes(host, "Calbrena");
		// The entry on top is now a copy of the one the host has been waiting for a pass on.
		passes(host, "Bolt");
		passes(joiner, "Bolt");
		endsInStep();
		onEdt(() -> assertEquals(List.of("Target"), host.p2ForwardCards.stream().map(CardData::name).toList()));
	}

	@Test
	void aBackAttackCharacterWithNothingToTriggerLeavesTheEntryWhereItWas() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		hold(true,  "Host's Ambusher",   "Forward", "Back Attack");
		hold(false, "Joiner's Ambusher", "Forward", "Back Attack");
		holdSummon(false, "Answer");
		onEdt(() -> host.play("First"));
		// Added above First by the host, which puts nothing on the Stack: they still have priority.
		add(host, "First", "Host's Ambusher");
		awaitUntil(() -> host.p1ForwardCards.size() == 1 && joiner.p2ForwardCards.size() == 1, "it arrives on both");
		letThemCatchUp();
		onEdt(() -> {
			assertEquals(List.of(), joiner.asked);
			assertEquals(0, host.sent(ChoiceKind.STACK_YIELD));
			host.passInStackWindow();
		});
		isAsked(joiner, "First");

		// And by the joiner in response: First has stayed on top, so the host is not asked again.
		onEdt(() -> {
			joiner.act("First");
			joiner.play("Joiner's Ambusher");
		});
		awaitUntil(() -> joiner.p1ForwardCards.size() == 1 && host.p2ForwardCards.size() == 1, "it arrives on both");
		letThemCatchUp();
		onEdt(() -> {
			assertEquals(1, host.sent(ChoiceKind.STACK_YIELD));
			assertTrue(host.remote().isParked(), "they wait for the same pass");
			joiner.passInStackWindow();
		});
		endsInStep();
	}

	@Test
	void aCardThatArrivesAboveOnesOwnEntryBringsItsAbility() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		hold(true, "Ambusher", "Forward", "Back Attack [[br]] When Ambusher enters the field, draw 1 card.");
		onEdt(() -> host.play("First"));
		add(host, "First", "Ambusher");
		passes(host, "Ambusher");
		passes(joiner, "Ambusher");
		passes(host, "First");
		passes(joiner, "First");
		endsInStep();
		onEdt(() -> assertEquals(List.of("Ambusher", "First"), resolutions(joiner)));
	}

	@Test
	void twoPlaysInAWindowOfTheOpponentsTurnHandPriorityBackOnce() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(false, "Answer");
		holdSummon(false, "Another");
		seat(false, "Joiner's Aide", "《Dull》: Draw 1 card.");   // something to hold the window for
		onEdt(() -> {
			SwingUtilities.invokeLater(host::onNextPhase);   // which waits for the joiner
		});
		awaitUntil(() -> joiner.p1IsHoldingCombatPriority(), "the joiner has priority before the phase ends");
		onEdt(() -> joiner.play("Answer"));
		add(joiner, "Answer", "Another");
		passes(joiner, "Another");
		passes(host, "Another");
		passes(joiner, "Answer");
		passes(host, "Answer");

		awaitUntil(() -> host.gameLogText().contains("priority returns to you"), "the turn player has priority again");
		endsInStep();
		onEdt(() -> {
			assertEquals(1, joiner.sent(ChoiceKind.PRIORITY_PASS));
			assertEquals(GamePhase.MAIN_1, host.gameState.getCurrentPhase());
		});
	}

	@Test
	void thePhaseWaitsForATriggerThePlayerMayAddTo() throws Exception {
		begin(GamePhase.DRAW);
		holdSummon(true, "Added");
		both((mw, hostIsP1) -> {
			CardData reader = draws("Reader");
			mw.gameState.getIdentity().put(reader, hostIsP1);
			mw.pushSummonOnStack(reader, hostIsP1, 0, 0, false, null, false);
			mw.showStackWindow();
		});
		boolean[] wentOn = {false};
		onEdt(() -> host.onceStepIsOver(() -> wentOn[0] = true));
		add(host, "Reader", "Added");
		passes(host, "Added");
		passes(joiner, "Added");
		isAsked(host, "Reader");
		onEdt(() -> assertFalse(wentOn[0]));
		passes(host, "Reader");
		passes(joiner, "Reader");
		awaitUntil(() -> wentOn[0], "then the turn goes on");
		endsInStep();
	}

	@Test
	void anAbilityThatGoesOnTheStackUnderAPointOfDamageStillBeingTurnedOver() throws Exception {
		begin(GamePhase.MAIN_1);
		// After 13-006C Xande. Turned over, the point of damage may set off an EX Burst above the second ability.
		hold(true, "Xande", "Backup", "When Xande enters the field, you may receive 1 point of damage. When you do so, draw 1 card.");
		onEdt(() -> host.play("Xande"));
		for (int ability = 0; ability < 2; ability++) {
			passes(host, "Xande");
			passes(joiner, "Xande");
		}
		endsInStep();
		onEdt(() -> {
			assertEquals(1, host.gameState.getP1DamageZone().size());
			assertEquals(List.of("Xande", "Xande"), host.asked);
			assertFalse(host.askedTooSoon, "nobody is asked before it is");
		});
	}

	/** Each player has a Forward whose ability a Backup of the host's sets off as it is broken for CP. */
	private void aPaymentThatSetsOffAnAbilityOfEach() throws Exception {
		begin(GamePhase.MAIN_1);
		seat(true,  "Mourner", "When a Backup you control is put from the field into the Break Zone, draw 1 card.");
		seat(false, "Spy",     "When a Backup opponent controls is put from the field into the Break Zone, draw 1 card.");
		aBackupToBreak();
	}

	/** Puts a Backup onto the host's field on both clients, to be broken for the CP of a play. */
	private void aBackupToBreak() throws Exception {
		both((mw, hostIsP1) -> {
			CardData backup = card("Payment", "Backup", "");
			mw.gameState.getIdentity().put(backup, hostIsP1);
			if (hostIsP1) mw.placeCardInFirstBackupSlot(backup); else mw.placeP2CardInFirstBackupSlot(backup);
		});
	}

	@Test
	void whatAPaymentSetsOffWaitsForThePlayAndItsTargets() throws Exception {
		aPaymentThatSetsOffAnAbilityOfEach();
		hold(true, "Bolt", "Summon", "Choose 1 Forward. Deal it 1000 damage.");
		onEdt(() -> SwingUtilities.invokeLater(() -> host.play("Bolt", Map.of(0, "Fire"))));
		awaitUntil(() -> host.pick != null, "the host picks a target");
		letThemCatchUp();
		onEdt(() -> {
			assertEquals(List.of(), host.stack(), "with nothing else going on meanwhile");
			assertEquals(List.of(), host.asked, "the opponent has not been sent the play yet");
			assertEquals(List.of(), host.sent);
			assertFalse(host.remote().isParked(), "a wait begun here would keep the pick from ending");
			host.pick.exit();
		});

		awaitUntil(() -> host.stack().size() == 3 && joiner.stack().size() == 3, "the play joins them on both");
		onEdt(() -> {
			// The play was there before its cost was paid, and what that set off is above it.
			assertEquals(List.of("Spy", "Mourner", "Bolt"), host.stack());
			assertEquals(host.stack(), joiner.stack());
		});
		passes(joiner, "Spy");
		passes(host, "Spy");
		passes(host, "Mourner");
		passes(joiner, "Mourner");
		passes(host, "Bolt");
		passes(joiner, "Bolt");
		endsInStep();
		onEdt(() -> {
			assertEquals(List.of("Spy", "Mourner", "Bolt"), resolutions(host));
			assertEquals(List.of("Spy", "Mourner", "Bolt"), host.asked);
			assertEquals(List.of("Spy", "Mourner", "Bolt"), joiner.asked, "once about each");
		});
	}

	/** Waits for {@code seat}'s player to be choosing on the board, and has them take the first card offered. */
	private void picks(Seat seat, String what) throws Exception {
		awaitUntil(() -> seat.pick != null, seat.name + " picks " + what);
		SecondaryLoop[] open = {null};
		onEdt(() -> {
			open[0] = seat.pick;
			open[0].exit();
		});
		awaitUntil(() -> seat.pick != open[0], seat.name + " has picked");
	}

	@Test
	void theOpponentChoosesForWhatThePaymentSetOffOnceTheyHaveTheSummon() throws Exception {
		begin(GamePhase.MAIN_1);
		seat(false, "Spy", "When a Backup opponent controls is put from the field into the Break Zone, choose 1 Forward. Deal it 1000 damage.");
		seat(true,  "Target", "");
		seat(false, "Decoy", "");
		aBackupToBreak();
		hold(true, "Bolt", "Summon", "Choose 1 Forward opponent controls. Deal it 2000 damage.");
		onEdt(() -> SwingUtilities.invokeLater(() -> host.play("Bolt", Map.of(0, "Fire"))));
		picks(host, "what Bolt is aimed at, first");
		picks(joiner, "what Spy is aimed at");
		awaitUntil(() -> host.stack().equals(List.of("Spy", "Bolt")) && joiner.stack().equals(host.stack()), "both are on the Stack");
		passes(joiner, "Spy");
		passes(host, "Spy");
		passes(host, "Bolt");
		passes(joiner, "Bolt");
		endsInStep();
		onEdt(() -> assertEquals(3000, joiner.p1ForwardDamage.stream().mapToInt(d -> d).sum()
				+ joiner.p2ForwardDamage.stream().mapToInt(d -> d).sum(), "both found what they were aimed at"));
	}

	@Test
	void theTurnPlayerChoosesForWhatAResponseSetOffAsItWasPaidFor() throws Exception {
		// 27-031H Moomba, cast for two Forwards dulled, across from 7-091H The Emperor.
		begin(GamePhase.MAIN_1);
		seat(true, "The Emperor", "During your turn, when a Forward opponent controls becomes dull, choose 1 active Forward opponent controls. Deal it 3000 damage.");
		for (String name : List.of("Squall", "Zell", "Quistis", "Irvine")) seat(false, name, "");
		holdSummon(true, "First");
		hold(false, "Moomba", "Summon", "Choose 1 Forward. If it is dull or has received damage, break it.");
		onEdt(() -> host.play("First"));
		passes(host, "First");
		isAsked(joiner, "First");
		onEdt(() -> {
			joiner.act("First");
			joiner.window = null;
			List<ForwardTarget> dulled = List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
					new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD));
			SwingUtilities.invokeLater(() -> joiner.executeAltPlayAndSend(joiner.gameState.getP1Hand().get(0), 0,
					new AltPayment(0, dulled, List.of(), List.of(), List.of()), List.of(), List.of(), Map.of()));
		});
		picks(joiner, "what Moomba is aimed at");
		picks(host, "what the first of his is aimed at");
		picks(host, "what the second is aimed at");
		List<String> all = List.of("The Emperor", "The Emperor", "Moomba", "First");
		awaitUntil(() -> host.stack().equals(all) && joiner.stack().equals(all), "all are on the Stack");
		for (int i = 0; i < 2; i++) {
			passes(host, "The Emperor");
			passes(joiner, "The Emperor");
		}
		passes(joiner, "Moomba");
		passes(host, "Moomba");
		passes(host, "First");
		passes(joiner, "First");
		endsInStep();
		onEdt(() -> assertEquals(6000, joiner.p1ForwardDamage.stream().mapToInt(d -> d).sum()
				+ joiner.p2ForwardDamage.stream().mapToInt(d -> d).sum()));
	}

	@Test
	void thePlayChoosesItsTargetsAheadOfWhatItsPaymentSetOff() throws Exception {
		begin(GamePhase.MAIN_1);
		seat(true,  "Mourner", "When a Backup you control is put from the field into the Break Zone, choose 1 Forward. Deal it 1000 damage.");
		seat(false, "Target", "");
		aBackupToBreak();
		hold(true, "Bolt", "Summon", "Choose 1 Forward. Deal it 2000 damage.");
		onEdt(() -> {
			host.held = new ArrayList<>();   // one event loop: their wait for a pick would sit on top of the pick
			SwingUtilities.invokeLater(() -> host.play("Bolt", Map.of(0, "Fire")));
		});
		awaitUntil(() -> host.pick != null, "the host picks");
		onEdt(() -> {
			assertEquals(List.of(), host.stack(), "for Bolt, with nothing on the Stack before it");
			assertEquals(List.of(), host.sent);
		});
		picks(host, "what Bolt is aimed at");
		picks(host, "what Mourner is aimed at");
		onEdt(() -> {
			assertEquals(List.of("Mourner", "Bolt"), host.stack());
			assertEquals("PLAY_CARD", host.sent.get(0), "the play goes out ahead of any other answer");
			host.deliverHeld();
		});
		passes(host, "Mourner");
		passes(joiner, "Mourner");
		passes(host, "Bolt");
		passes(joiner, "Bolt");
		endsInStep();
		onEdt(() -> assertEquals(List.of("Mourner", "Bolt"), resolutions(joiner)));
	}

	@Test
	void soDoesWhatAnAbilitysCostSetsOff() throws Exception {
		begin(GamePhase.MAIN_1);
		seat(true, "Sentry", "When active Sentry becomes dull, draw 1 card.[[br]]《Dull》: Draw 1 card.");
		onEdt(() -> {
			CardData sentry = host.p1ForwardCards.get(0);
			host.autoAbilityTriggers.showActionAbilityPaymentDialog(sentry.actionAbilities().get(0), sentry,
					host.abilityCostDull(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)), true);
		});
		awaitUntil(() -> host.stack().size() == 2 && joiner.stack().size() == 2, "both are on the Stack");
		onEdt(() -> {
			for (Seat seat : List.of(host, joiner)) assertNotNull(seat.gameState.peekStack().autoAbility(), seat.name);
		});
		for (int i = 0; i < 2; i++) {
			passes(host, "Sentry");
			passes(joiner, "Sentry");
		}
		endsInStep();
	}

	/** Puts a Forward with Priming on the host's field on both clients, and its target in the host's deck. */
	private void aPrimer() throws Exception {
		seat(true, "Primer", "Priming \"Ifrit\" -- 《Fire》");
		both((mw, hostIsP1) -> {
			CardData ifrit = forward("Ifrit");
			mw.gameState.getIdentity().put(ifrit, hostIsP1);
			(hostIsP1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck()).add(ifrit);
			if (hostIsP1) mw.p1DeckRandom = mw.matchSetup.localDeckRandom();   // as a match shuffles them
			else          mw.p2DeckRandom = mw.matchSetup.remoteDeckRandom();
		});
	}

	@Test
	void theOpponentChoosesForWhatAPrimingsPaymentSetOffOnceTheyKnowOfIt() throws Exception {
		begin(GamePhase.MAIN_1);
		seat(false, "Spy", "When a Backup opponent controls is put from the field into the Break Zone, choose 1 Forward. Deal it 1000 damage.");
		aBackupToBreak();
		aPrimer();
		onEdt(() -> SwingUtilities.invokeLater(() ->
				host.priming.executePriming(host.p1ForwardCards.get(0), 0, List.of(), List.of(), Map.of(0, "Fire"))));
		picks(joiner, "what Spy is aimed at");
		passes(joiner, "Spy");
		passes(host, "Spy");
		endsInStep();
		onEdt(() -> assertEquals("Ifrit", joiner.p2ForwardCards.get(0).name()));
	}

	@Test
	void whatAPrimingsPaymentSetsOffIsAskedAboutOnceBothHaveThePrimedCard() throws Exception {
		aPaymentThatSetsOffAnAbilityOfEach();
		aPrimer();
		onEdt(() -> host.priming.executePriming(host.p1ForwardCards.get(1), 1, List.of(), List.of(), Map.of(0, "Fire")));
		passes(joiner, "Spy");
		passes(host, "Spy");
		passes(host, "Mourner");
		passes(joiner, "Mourner");
		endsInStep();
		onEdt(() -> assertEquals("Ifrit", joiner.p2ForwardCards.get(1).name()));
	}

	@Test
	void whatACharactersPaymentSetsOffIsAskedAboutOnceItIsPaid() throws Exception {
		aPaymentThatSetsOffAnAbilityOfEach();
		hold(true, "Arrival", "Forward", "");
		onEdt(() -> host.play("Arrival", Map.of(0, "Fire")));
		passes(joiner, "Spy");
		passes(host, "Spy");
		passes(host, "Mourner");
		passes(joiner, "Mourner");
		endsInStep();
		onEdt(() -> assertEquals(2, joiner.p2ForwardCards.size()));
	}

	@Test
	void nobodyIsAskedTwiceAboutAnEntryThatNeverLeftTheTop() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		onEdt(() -> host.play("First"));
		passes(host, "First");
		isAsked(joiner, "First");
		onEdt(() -> {
			host.showStackWindow();   // as anything that looks at the Stack does
			host.showStackWindow();
		});
		letThemCatchUp();
		onEdt(() -> assertEquals(List.of("First"), host.asked));
		passes(joiner, "First");
		endsInStep();
		onEdt(() -> assertEquals(1, host.sent(ChoiceKind.STACK_YIELD)));
	}

	/** Has another entry come and go above the one on top of {@code seat}'s Stack. */
	private static void coverAndUncover(Seat seat) {
		seat.gameState.pushStack(seat.gameState.peekStack().withPreSelectedTargets(null));
		seat.gameState.popStack();
	}

	@Test
	void aPassIsForgottenOnceTheEntryHasComeToTheTopAgain() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		onEdt(() -> host.play("First"));
		isAsked(host, "First");
		onEdt(() -> {
			host.pass("First");
			coverAndUncover(host);
		});
		letThemCatchUp();
		onEdt(() -> {
			assertEquals(0, host.sent(ChoiceKind.STACK_YIELD), "the host has not been asked since");
			host.showStackWindow();
			host.pass("First");
			host.turnFlowGate.beginChoice();   // which puts the message off
		});
		letThemCatchUp();
		onEdt(() -> {
			assertEquals(0, host.sent(ChoiceKind.STACK_YIELD));
			coverAndUncover(host);
			host.turnFlowGate.endChoice();
		});
		letThemCatchUp();
		onEdt(() -> {
			assertEquals(0, host.sent(ChoiceKind.STACK_YIELD), "nor since then");
			host.showStackWindow();
		});
		passes(host, "First");
		passes(joiner, "First");
		endsInStep();
	}

	@Test
	void theOpponentIsNotToldWhileThePlayerHasAQuestionInADialog() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		onEdt(() -> host.play("First"));
		isAsked(host, "First");
		SecondaryLoop[] dialog = {null};
		SwingUtilities.invokeLater(() -> host.decide(PlayerChoice.by(true, ChoiceKind.MAY).locally(() -> {
			dialog[0] = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
			dialog[0].enter();
			return List.of(1);
		})));
		awaitUntil(() -> dialog[0] != null, "the question is up");
		onEdt(() -> host.pass("First"));
		letThemCatchUp();
		onEdt(() -> {
			assertEquals(0, host.sent(ChoiceKind.STACK_YIELD));
			dialog[0].exit();
		});
		passes(joiner, "First");
		endsInStep();
	}

	/** On Auto, what there is to add counts once the resolution that put the entry there is over, not in the middle of it. */
	@Test
	void anEntryPutThereByAResolutionIsAskedAboutAfterIt() throws Exception {
		begin(GamePhase.MAIN_1);
		seat(true,  "Aide", "《Dull》: Draw 1 card.");
		seat(true,  "Mourner", "When a Forward opponent controls is put from the field into the Break Zone, draw 1 card.");
		seat(false, "Target", "");
		hold(true, "Quake", "Summon", "Choose 1 Forward opponent controls. Deal it 7000 damage. Activate all the Forwards you control.");
		both((mw, hostIsP1) -> {
			(hostIsP1 ? mw.p1ForwardStates : mw.p2ForwardStates).set(0, CardState.DULL);
			if (hostIsP1) mw.auto = true;
		});
		onEdt(() -> host.play("Quake"));
		passes(joiner, "Quake");
		// The ability goes on the Stack as the Forward breaks, and the Summon then readies the one the host could add with.
		passes(host, "Mourner");
		passes(joiner, "Mourner");
		endsInStep();
		onEdt(() -> assertEquals(List.of("Mourner"), host.asked));
	}

	@Test
	void aGameThatEndsWhileAPlayerIsStillAdding() throws Exception {
		begin(GamePhase.MAIN_1);
		holdSummon(true, "First");
		onEdt(() -> host.play("First"));
		isAsked(host, "First");
		awaitUntil(() -> joiner.remote().showsYieldWait(), "the joiner is told what they wait for");
		onEdt(() -> {
			joiner.onOpponentDisconnected("they left the game");
			assertFalse(joiner.remote().showsYieldWait());
			joiner.showStackWindow();
			assertEquals(List.of(), joiner.asked, "there is nobody to answer");
			assertFalse(joiner.remote().isParked());
		});
		// The one who was adding hears nothing of a pass, and is not left waiting for one.
		onEdt(() -> {
			host.onOpponentDisconnected("they left the game");
			host.pass("First");
		});
		letThemCatchUp();
		onEdt(() -> assertFalse(host.remote().isParked()));
	}
}
