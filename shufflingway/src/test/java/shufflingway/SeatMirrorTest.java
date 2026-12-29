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
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;

import javax.swing.JDialog;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.GameState.GamePhase;
import shufflingway.GameState.Player;
import shufflingway.net.ActionType;
import shufflingway.net.ChoiceKind;
import shufflingway.net.GameAction;
import shufflingway.net.GameConnection;
import shufflingway.net.MatchSetup;

/**
 * Both clients of one networked game, played against each other in one JVM.
 *
 * <p>Each client seats its own player as P1 and works out the rules for itself, so a rule that means
 * something else from the other chair splits the game in two. {@link WireProtocolTest} proves what one
 * client sends and what one does with a message; these tests play the same turn on both and compare
 * the two boards, with the checksum the game itself uses. They run on the event thread, as the game
 * does: a card returning to the field is still arriving there when the call that returned it is over.
 */
@ExtendWith(SeatMirrorTest.OnTheEventThread.class)
@Timeout(60)
class SeatMirrorTest {

	/** Runs each test's body on the event thread. */
	static final class OnTheEventThread implements InvocationInterceptor {
		@Override public void interceptTestMethod(Invocation<Void> body, ReflectiveInvocationContext<Method> method,
				ExtensionContext context) throws Throwable { run(body); }

		@Override public void interceptTestTemplateMethod(Invocation<Void> body, ReflectiveInvocationContext<Method> method,
				ExtensionContext context) throws Throwable { run(body); }

		private static void run(Invocation<Void> body) throws Throwable {
			Throwable[] thrown = {null};
			SwingUtilities.invokeAndWait(() -> {
				try { body.proceed(); } catch (Throwable t) { thrown[0] = t; }
			});
			if (thrown[0] != null) throw thrown[0];
		}
	}

	/** Lets the event thread go on with its timers and animations until {@code done}, for at most 20 seconds. */
	private static void awaitOnEventThread(BooleanSupplier done) {
		SecondaryLoop loop = Toolkit.getDefaultToolkit().getSystemEventQueue().createSecondaryLoop();
		long deadline = System.nanoTime() + 20_000_000_000L;
		Timer poll = new Timer(20, null);
		poll.addActionListener(e -> { if (done.getAsBoolean() || System.nanoTime() > deadline) loop.exit(); });
		poll.start();
		loop.enter();
		poll.stop();
	}

	/** One client: what it sends waits in {@link #sent} to be delivered, and it opens no dialog. */
	private static final class Seat extends MainWindow {
		final List<GameAction> sent    = new ArrayList<>();
		final List<String>     desyncs = new ArrayList<>();
		/** The questions this client put to its own player, and the option that player takes each time. */
		final List<String>     asked   = new ArrayList<>();
		int answer = 0;
		/** The slot of their own row this client's player picks when an effect has them select a Forward. */
		int ownPick = 0;
		/** When set, the answer to every question either player is put: nothing is asked, or sent. */
		List<Integer> settledAnswer = null;
		/** How many cards were still attacking as each battle was digested. */
		final List<Integer>    attackingAtDigest = new ArrayList<>();

		Seat(boolean isHost) {
			matchSetup = new MatchSetup(1, List.of("x"), "Deck", "Opponent", 7L, isHost, true);
			connect();
		}

		/** Seats the other client's player across a wire that only records what is put on it. */
		void connect() {
			GameConnection wire = mock(GameConnection.class);
			when(wire.isConnected()).thenReturn(true);
			doAnswer(call -> sent.add(call.getArgument(0))).when(wire).send(any());
			opponent = new RemoteOpponent(this, wire, matchSetup);
		}

		RemoteOpponent remote() { return (RemoteOpponent) opponent; }

		/** The other player's next {@code count} passes, delivered ahead of the windows they answer. */
		void theyPass(int count) {
			for (int i = 0; i < count; i++)
				remote().onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.PRIORITY_PASS, List.of()));
		}

		@Override void reportDesync(String detail) { desyncs.add(detail); }

		@Override JDialog buildWaitingForOpponentDialog(String prompt) {
			return new JDialog(frame, prompt, false) {
				@Override public void setVisible(boolean show) { }
			};
		}

		@Override void sendCombatChecksum() {
			attackingAtDigest.add(p1DeclaredAttackers.size() + p2DeclaredAttackers.size());
			super.sendCombatChecksum();
		}

		@Override List<Integer> decide(PlayerChoice choice) {
			return settledAnswer != null ? settledAnswer : super.decide(choice);
		}

		@Override List<ForwardTarget> selectFieldTargetsInPlace(List<ForwardTarget> eligible, int count, boolean upTo,
				String title) {
			return List.of(eligible.get(ownPick));
		}

		@Override int showEffectOptionDialog(String message, String title, Object[] options) {
			asked.add(message);
			return answer;
		}
	}

	private final Seat host = new Seat(true), joiner = new Seat(false);

	/** Does the same thing to each client's copy of the game, told whether the host is P1 on it. */
	private void both(BiConsumer<MainWindow, Boolean> change) {
		change.accept(host, true);
		change.accept(joiner, false);
	}

	/**
	 * Delivers everything sent, and what is sent in answer, until nothing is on its way. Priority is left
	 * out: a test hands a client the passes it will wait for ({@link Seat#theyPass}) before it waits.
	 */
	private void deliver() {
		while (!host.sent.isEmpty() || !joiner.sent.isEmpty()) {
			deliver(host, joiner);
			deliver(joiner, host);
		}
	}

	/** Blocks kept off the wire: a client handed its passes early declares one before the attacker could have it. */
	private List<GameAction> blocksKeptBack;

	private void deliver(Seat from, Seat to) {
		List<GameAction> batch = new ArrayList<>(from.sent);
		from.sent.clear();
		for (GameAction sent : batch) {
			GameAction arrived = GameAction.deserialize(sent.serialize());
			if (arrived.type() == ActionType.STATE_CHECKSUM) to.onRemoteChecksum(arrived.payload());
			else if (arrived.type() == ActionType.BLOCK && blocksKeptBack != null) blocksKeptBack.add(arrived);
			else if (arrived.type() != ActionType.PRIORITY_OFFER && !isPass(arrived)) to.remote().onActionReceived(arrived);
		}
	}

	private static boolean isPass(GameAction action) {
		return action.type() == ActionType.CHOICE
				&& ChoiceKind.PRIORITY_PASS.name().equals(action.payload().optString("kind"));
	}

	/** Deals both clients one game, and plays it as far as {@code phase} of the first turn. */
	private void begin(Player hostSeesFirst, GamePhase phase) {
		both((mw, hostIsP1) -> {
			List<CardData> hostDeck = new ArrayList<>(), joinerDeck = new ArrayList<>();
			for (int i = 0; i < 20; i++) {
				hostDeck.add(forward("Host " + i));
				joinerDeck.add(forward("Joiner " + i));
			}
			mw.gameState.initializeDeck(hostIsP1 ? hostDeck : joinerDeck, List.of(), mw.matchSetup.localDeckRandom());
			mw.gameState.initializeP2MainDeck(hostIsP1 ? joinerDeck : hostDeck, mw.matchSetup.remoteDeckRandom());
			mw.gameState.startFirstTurn(hostIsP1 == (hostSeesFirst == Player.P1) ? Player.P1 : Player.P2);
			while (mw.gameState.getCurrentPhase() != phase) mw.gameState.advancePhase();
		});
		assertBoardsAgree();
	}

	private static CardData card(String name, String type, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, "Fire", 3,
				type.equals("Backup") ? 0 : 7000, type, false, 0, false, text, false, "", "", null));
	}

	private static CardData forward(String name) { return card(name, "Forward", ""); }

	/** Puts {@code card} on {@code isP1}'s side of {@code mw}, as a card that player owns, active. */
	private static CardData seat(MainWindow mw, boolean isP1, CardData card) {
		mw.gameState.getIdentity().put(card, isP1);
		if (card.isBackup())       { if (isP1) mw.placeCardInFirstBackupSlot(card); else mw.placeP2CardInFirstBackupSlot(card); }
		else if (card.isMonster()) { if (isP1) mw.placeCardInMonsterZone(card);     else mw.placeP2CardInMonsterZone(card); }
		else                       { if (isP1) mw.placeCardInForwardZone(card);     else mw.placeP2CardInForwardZone(card); }
		return card;
	}

	private static void breakForward(MainWindow mw, boolean isP1, int idx) {
		if (isP1) mw.breakP1Forward(idx); else mw.breakP2Forward(idx);
	}

	private String hostSeesDiffer() {
		return MatchChecksum.differences(MatchChecksum.ofCombat(host, true, 1),
				MatchChecksum.ofCombat(joiner, false, 1), true);
	}

	private void assertBoardsAgree() { assertEquals("", hostSeesDiffer(), "the two boards"); }

	/** The two clients agree on the board and the turn, and neither ever reported otherwise. */
	private void assertInStep() {
		assertBoardsAgree();
		assertEquals(host.gameState.getCurrentPhase(), joiner.gameState.getCurrentPhase());
		assertEquals(host.gameState.getTurnNumber(),   joiner.gameState.getTurnNumber());
		assertEquals(host.gameState.getCurrentPlayer() == Player.P1, joiner.gameState.getCurrentPlayer() == Player.P2,
				"each is the other's P2");
		assertEquals(List.of(), host.desyncs);
		assertEquals(List.of(), joiner.desyncs);
	}

	// =========================================================================================
	// A phase a player sits out (16-037R Babus, 6-127L Hraesvelgr): the opponent's client spends the
	// mark at the same phase, and does nothing the skipped phase would have done.
	// =========================================================================================

	/** Ends the joiner's turn, so that the host's begins on both clients. */
	private void hostsTurnBegins() {
		joiner.onNextPhase();
		deliver();
	}

	@Test
	void aSkippedMainPhase1IsSkippedOnBothClients() {
		begin(Player.P2, GamePhase.END);
		both((mw, hostIsP1) -> {
			CardData warped = forward("Warped");
			mw.gameState.getIdentity().put(warped, hostIsP1);
			if (hostIsP1) mw.gameState.addToP1WarpZone(warped, 3); else mw.gameState.addToP2WarpZone(warped, 3);
			seat(mw, hostIsP1, card("Barnabas", "Backup",
					"At the beginning of your Main Phase 1, if you don't control Card Name Lugae, dull Barnabas."));
			mw.addPhaseSkip(hostIsP1, GamePhase.MAIN_1);
		});
		host.theyPass(1);

		hostsTurnBegins();

		assertEquals(3, host.gameState.getP1WarpZone().get(0).counters, "the phase that takes counters off never began");
		assertEquals(3, joiner.gameState.getP2WarpZone().get(0).counters, "for either player");
		assertEquals(CardState.ACTIVE, joiner.p2BackupStates[0], "nor did anything that waits for it");
		assertTrue(joiner.skipPhasesNextTurn(false).isEmpty(), "and the mark is spent, not owed to a later turn");
		assertInStep();
	}

	@ParameterizedTest
	@EnumSource(value = GamePhase.class, names = { "ATTACK", "MAIN_2" })
	void aLaterPhaseSkippedIsSkippedOnBothClients(GamePhase skipped) {
		String text = "At the beginning of your " + skipped.displayName + ", draw 1 card.";
		begin(Player.P2, GamePhase.END);
		both((mw, hostIsP1) -> {
			CardData watcher = card("Watcher", "Backup", text);
			assertFalse(watcher.autoAbilities().isEmpty(), "the text has to read as a trigger");
			seat(mw, hostIsP1, watcher);
			mw.addPhaseSkip(hostIsP1, skipped);
		});
		hostsTurnBegins();

		// Nothing can attack, so passing Main Phase 1 carries the turn to Main Phase 2, and through it
		// to the joiner's turn when that is the one skipped.
		host.theyPass(2);
		host.onNextPhase();
		deliver();

		assertTrue(joiner.skipPhasesNextTurn(false).isEmpty());
		assertTrue(joiner.gameState.getStack().isEmpty(), "nothing triggered for a phase that never began");
		assertTrue(joiner.gameLogText().contains(skipped.displayName + " skipped"), joiner.gameLogText());
		assertInStep();
	}

	// =========================================================================================
	// 5-147L Eald'narche's Paradise: "Take 1 more turn after this one. At the end of that turn, you
	// lose the game."
	// =========================================================================================

	private static final String PARADISE = "Take 1 more turn after this one. At the end of that turn, you lose the game.";

	/** On both clients the host resolves Paradise, on their turn, with one Forward dull. */
	private void hostResolvesParadise() {
		begin(Player.P1, GamePhase.MAIN_1);
		both((mw, hostIsP1) -> {
			CardData ealdnarche = seat(mw, hostIsP1, forward("Eald'narche"));
			(hostIsP1 ? mw.p1ForwardStates : mw.p2ForwardStates).set(0, CardState.DULL);
			mw.usedOncePerTurnAbilities.put(ealdnarche, Set.of("used this turn"));
			ActionResolver.parse(PARADISE, ealdnarche).accept(mw.buildGameContext(hostIsP1));
			while (mw.gameState.getCurrentPhase() != GamePhase.END) mw.gameState.advancePhase();
		});
	}

	@Test
	void anExtraTurnBelongsToThePlayerWhoTookIt() {
		hostResolvesParadise();
		assertTrue(host.p1ExtraTurnThenLose);
		assertTrue(joiner.p2ExtraTurnThenLose, "the host is the joiner's P2");
		assertFalse(joiner.p1ExtraTurnThenLose, "the joiner's own player resolved nothing");
	}

	@Test
	void anExtraTurnIsAWholeTurnOnBothClients() {
		hostResolvesParadise();

		host.onNextPhase();
		deliver();

		assertEquals(Player.P1, host.gameState.getCurrentPlayer(), "still the host's");
		assertEquals(2, host.gameState.getTurnNumber());
		assertEquals(GamePhase.MAIN_1, host.gameState.getCurrentPhase());
		assertEquals(CardState.ACTIVE, host.p1ForwardStates.get(0), "it began with an Active Phase");
		assertEquals(CardState.ACTIVE, joiner.p2ForwardStates.get(0), "on the other client too");
		assertEquals(2, host.gameState.getP1Hand().size(), "and a draw");
		assertTrue(host.usedOncePerTurnAbilities.isEmpty(), "once per turn is once in each");
		assertTrue(joiner.usedOncePerTurnAbilities.isEmpty());
		assertInStep();
	}

	@Test
	void theExtraTurnIsLostByThePlayerWhoTookItOnBothClients() {
		hostResolvesParadise();
		host.onNextPhase();
		deliver();
		assertFalse(host.gameState.isP1GameOver());

		// Out of Main Phase 1, through an Attack Phase without an attack, and out of Main Phase 2.
		host.theyPass(4);
		for (int i = 0; i < 6 && !host.gameState.isP1GameOver(); i++) host.onNextPhase();
		deliver();

		assertTrue(host.gameState.isP1GameOver());
		assertTrue(joiner.gameState.isP1GameOver(), "the game ends on the other client as well");
		assertTrue(host.gameLogText().contains("You Lose!"), "the host took the turn");
		assertTrue(joiner.gameLogText().contains("You Win!"), "and it is the joiner who wins");
		assertEquals(List.of(), joiner.desyncs);
	}

	@Test
	void theCpuTakesItsOwnExtraTurn() {
		MainWindow mw = new MainWindow();
		List<CardData> mine = new ArrayList<>();
		for (int i = 0; i < 20; i++) mine.add(forward("Mine " + i));
		mw.gameState.initializeDeck(mine, List.of());
		// Summons with nothing to cast them on: this turn is about whose it is, not what is done in it.
		List<CardData> cpus = new ArrayList<>();
		for (int i = 0; i < 20; i++) cpus.add(card("Theirs " + i, "Summon", "Choose 1 Forward. Deal it 1000 damage."));
		mw.gameState.initializeP2MainDeck(cpus, new Random(1));
		mw.gameState.startFirstTurn(Player.P2);
		while (mw.gameState.getCurrentPhase() != GamePhase.MAIN_2) mw.gameState.advancePhase();
		mw.p2ExtraTurnThenLose = true;
		mw.opponent = new ComputerPlayer(mw);

		((ComputerPlayer) mw.opponent).doEndPhase();
		awaitOnEventThread(() -> mw.gameState.isP1GameOver() || mw.gameState.getCurrentPlayer() == Player.P1);

		assertTrue(mw.gameState.isP1GameOver(), mw.gameLogText());
		assertEquals(2, mw.gameState.getTurnNumber(), "one more turn, and no turn of P1's between");
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "P1 never drew for one");
		assertTrue(mw.gameLogText().contains("You Win!"));
	}

	// =========================================================================================
	// 7-056H Dorgann: "Remove it from the game for as long as Dorgann is on the field." Several cards
	// held at once come back in one order on both clients, which is the slot each of them then has.
	// =========================================================================================

	private static List<String> names(List<CardData> cards) { return cards.stream().map(CardData::name).toList(); }

	@Test
	void theCardsAWardenHeldComeBackInTheOrderTheyWereRemoved() {
		List<String> removed = List.of("First", "Second", "Third", "Fourth", "Fifth", "Sixth");
		begin(Player.P1, GamePhase.MAIN_1);
		both((mw, hostIsP1) -> {
			CardData dorgann = seat(mw, hostIsP1, forward("Dorgann"));
			for (String name : removed) {
				CardData held = forward(name);
				mw.gameState.getIdentity().put(held, !hostIsP1);
				mw.gameState.addToPermanentRfp(held);
				mw.tempExiledCards.put(held, dorgann);
			}
			breakForward(mw, hostIsP1, 0);
			assertTrue(mw.tempExiledCards.isEmpty(), "nothing is held any more");
		});

		assertEquals(removed, names(host.p2ForwardCards));
		assertEquals(removed, names(joiner.p1ForwardCards));
		assertInStep();
	}

	@Test
	void cardsOfBothPlayersAreHeldInOneOrderOnBothClients() {
		// Each client lists its own player's cards apart from the other's, and calls itself P1.
		both((mw, hostIsP1) -> {
			CardData warden = seat(mw, hostIsP1, forward("Warden"));
			for (String name : List.of("Joiner's", "Host's")) {
				CardData held = forward(name);
				mw.gameState.getIdentity().put(held, name.startsWith("Host") == hostIsP1);
				mw.gameState.addToPermanentRfp(held);
				mw.tempExiledCards.put(held, warden);
			}
			assertEquals(List.of("Host's", "Joiner's"), names(mw.exiledWhileOnField(warden, hostIsP1)),
					"the warden's player first, on either client");
		});
	}

	// =========================================================================================
	// Forwards that changed hands. One is filed among its owner's other cards from across the table, so
	// when cards leave both sides at once, both clients have to take the same side first.
	// =========================================================================================

	/** A Forward each, and one each taken from the other: the host has [H1, J taken], the joiner [J1, H taken]. */
	private void aStolenForwardOnEachSide(Player hostSeesFirst) {
		begin(hostSeesFirst, GamePhase.MAIN_1);
		both((mw, hostIsP1) -> {
			seat(mw, hostIsP1,  forward("H1"));
			seat(mw, !hostIsP1, forward("J1"));
			mw.stealForwardControl(hostIsP1,  seat(mw, !hostIsP1, forward("J taken")), "permanent", false);
			mw.stealForwardControl(!hostIsP1, seat(mw, hostIsP1,  forward("H taken")), "permanent", false);
		});
		assertEquals(List.of("H1", "J taken"), names(host.p1ForwardCards));
		assertEquals(List.of("J1", "H taken"), names(host.p2ForwardCards));
	}

	private static ForwardTarget forwardSlot(boolean isP1, int idx) {
		return new ForwardTarget(isP1, idx, ForwardTarget.CardZone.FORWARD);
	}

	private void assertNoForwardsLeft() {
		assertEquals(List.of(), names(host.p1ForwardCards));
		assertEquals(List.of(), names(host.p2ForwardCards));
	}

	static Stream<Arguments> effectsThatEmptyTheField() {
		return Stream.of(
				"Break all the Forwards.",
				"Return all the Forwards to their owners' hands.",
				"Remove all the Forwards from the game.",
				"Deal 8000 damage to all the Forwards.",
				"Deal 8000 damage to Forwards of all Elements except Water.",
				"All the Forwards lose 8000 power until the end of the turn.",
				"Choose up to 4 Forwards. Break them.",
				"Choose up to 4 Forwards. Deal them 8000 damage.",
				"Choose up to 4 Forwards. Divide 32000 damage among them equally.",
				"Choose up to 4 Forwards. Return them to their owners' hands.",
				"Choose up to 4 Forwards. Put them at the bottom of their owners' decks.")
				.flatMap(text -> Stream.of(Arguments.of(text, true), Arguments.of(text, false)));
	}

	@ParameterizedTest
	@MethodSource("effectsThatEmptyTheField")
	void cardsLeavingBothSidesAreFiledInOneOrderOnBothClients(String text, boolean hostsEffect) {
		aStolenForwardOnEachSide(Player.P1);
		both((mw, hostIsP1) -> {
			GameContext ctx = mw.buildGameContext(hostsEffect == hostIsP1);
			// The choice, for a text that makes one, listed as its player made it.
			if (text.startsWith("Choose")) ctx.preloadTargets(List.of(forwardSlot(hostIsP1, 0), forwardSlot(!hostIsP1, 0),
					forwardSlot(hostIsP1, 1), forwardSlot(!hostIsP1, 1)));
			ActionResolver.parse(text, forward("Source")).accept(ctx);
		});

		assertNoForwardsLeft();
		assertInStep();
	}

	static Stream<Arguments> otherWaysToEmptyTheField() {
		CardData shantotto = forward("Shantotto");
		CardData strongest = MainWindow.buildCardData(
				new DeckCardDetail(null, "Strongest", "Fire", 9, 9000, "Forward", false, 0, false, "", false, "", "", null));
		Consumer<GameContext> sameAmount = ActionResolverDamage.tryParseDealSameAmountToAllForwardsExcept(
				"Deal the same amount of damage to all the Forwards other than Shantotto.", shantotto, 8000);
		Consumer<GameContext> named = ActionResolverDamage.tryParseNameJobOrElementThenDamageMatching(
				"Name 1 Element. Deal 8000 damage to all Forwards of the named Element.");
		return Stream.of(
				Arguments.of("the same amount", List.of(), sameAmount),
				Arguments.of("a named Element",
						NamedThing.toAnswer(NamedThing.of(NamedThing.Vocabulary.ELEMENT, "Fire"), warning -> { }), named),
				Arguments.of("less power",      List.of(), (Consumer<GameContext>) ctx -> ctx.breakForwardsWithPowerBelow(strongest)),
				Arguments.of("base power 0",    List.of(), (Consumer<GameContext>) ctx -> ctx.setAllForwardsBasePower(0)),
				Arguments.of("top or bottom",   List.of(1), (Consumer<GameContext>) ctx -> ActionResolver.putOnTopOrBottomOfOwnersDeck(ctx,
						List.of(forwardSlot(true, 0), forwardSlot(true, 1), forwardSlot(false, 0), forwardSlot(false, 1)))));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("otherWaysToEmptyTheField")
	void everyOtherSweepOfBothSidesTakesThemInOneOrderToo(String what, List<Integer> answer, Consumer<GameContext> effect) {
		aStolenForwardOnEachSide(Player.P1);
		both((mw, hostIsP1) -> {
			((Seat) mw).settledAnswer = answer;
			effect.accept(mw.buildGameContext(hostIsP1));
		});

		assertNoForwardsLeft();
		assertInStep();
	}

	@ParameterizedTest
	@EnumSource(Player.class)
	void cardsThatBreakAfterABattleBreakInOneOrderOnBothClients(Player hostSeesFirst) {
		aStolenForwardOnEachSide(hostSeesFirst);
		both((mw, hostIsP1) -> {
			mw.breakAfterCombatSet.addAll(mw.p1ForwardCards);
			mw.breakAfterCombatSet.addAll(mw.p2ForwardCards);
			mw.resolvePostCombatBreaks();
		});

		assertNoForwardsLeft();
		assertInStep();
	}

	static Stream<Arguments> effectsThatHaveEachPlayerSelect() {
		return Stream.of(
				Arguments.of("damage",         1, 0, (Consumer<GameContext>) ctx -> ctx.eachPlayerSelectForwardAndDamage(8000)),
				Arguments.of("break",          1, 0, (Consumer<GameContext>) ctx -> ctx.eachPlayerSelectForwardAndBreak(-1, null, true)),
				Arguments.of("break the rest", 0, 1, (Consumer<GameContext>) ctx -> ctx.eachPlayerSelectForwardsBreakRest(1)));
	}

	/** Each player gives up a card the joiner owns: the host the one they took, the joiner their own. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("effectsThatHaveEachPlayerSelect")
	void whatEachPlayerSelectsLeavesInOneOrderOnBothClients(String what, int hostPicks, int joinerPicks,
			Consumer<GameContext> effect) {
		aStolenForwardOnEachSide(Player.P1);
		host.ownPick   = hostPicks;
		joiner.ownPick = joinerPicks;
		// The host waits for this in the middle of the effect, before the joiner's client has run its own.
		host.remote().onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.OWN_FIELD_CARD,
				List.of(forwardSlot(true, joinerPicks).choiceCode())));

		effect.accept(host.buildGameContext(true));
		deliver(host, joiner);
		effect.accept(joiner.buildGameContext(false));
		joiner.sent.clear();                 // the answer the host already has

		assertEquals(List.of("H1"),      names(host.p1ForwardCards));
		assertEquals(List.of("H taken"), names(host.p2ForwardCards));
		assertEquals(2, host.gameState.getP2BreakZone().size(), "both to their owner's Break Zone");
		assertInStep();
	}

	@Test
	void everythingEachPlayerPutsAwayLeavesInOneOrderOnBothClients() {
		aStolenForwardOnEachSide(Player.P1);
		// "Select as many as possible": with no more than the count, neither player has a choice to make.
		both((mw, hostIsP1) -> mw.buildGameContext(hostIsP1).eachPlayerSelectUpToNAndBreak(2, true, false));

		assertNoForwardsLeft();
		assertInStep();
	}

	/** 11-134S Don Corneo: "You gain control of it for as long as Don Corneo is on the field." */
	@Test
	void theForwardsDonCorneoTookGoHomeInTheOrderTheyStood() {
		List<String> taken = List.of("First", "Second", "Third", "Fourth", "Fifth", "Sixth");
		begin(Player.P1, GamePhase.MAIN_1);
		both((mw, hostIsP1) -> {
			seat(mw, hostIsP1, forward("Don Corneo"));
			for (String name : taken)
				mw.stealForwardControl(hostIsP1, seat(mw, !hostIsP1, forward(name)), "whileCardOnField:Don Corneo", false);
			assertEquals(7, (hostIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards).size());
			breakForward(mw, hostIsP1, 0);
		});

		assertEquals(taken, names(host.p2ForwardCards));
		assertEquals(taken, names(joiner.p1ForwardCards));
		assertInStep();
	}

	/** B-026 Exdeath needs no stolen card: it takes Forwards from both Break Zones into one row. */
	@Test
	void forwardsPlayedFromBothBreakZonesStandInOneOrderOnBothClients() {
		begin(Player.P1, GamePhase.MAIN_1);
		both((mw, hostIsP1) -> {
			for (int i = 0; i < 3; i++) seat(mw, hostIsP1, card("Backup " + i, "Backup", ""));
			for (boolean hosts : new boolean[] { true, false }) {
				CardData fallen = forward(hosts ? "Host's" : "Joiner's");
				boolean  p1     = hosts == hostIsP1;
				mw.gameState.getIdentity().put(fallen, p1);
				(p1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).add(fallen);
			}
			GameContext ctx = mw.buildGameContext(hostIsP1);
			ctx.preloadTargets(List.of(new ForwardTarget(hostIsP1, 0, ForwardTarget.CardZone.BREAK_ZONE),
					new ForwardTarget(!hostIsP1, 0, ForwardTarget.CardZone.BREAK_ZONE)));
			ActionResolver.parse("Choose up to 3 Forwards among all Break Zones. Play all the Forwards among them of cost "
					+ "equal to or less than the number of Backups you control onto your field.", forward("Exdeath")).accept(ctx);
		});
		awaitOnEventThread(() -> host.p1ForwardCards.size() == 2 && joiner.p2ForwardCards.size() == 2);

		assertEquals(2, host.p1ForwardCards.size(), host.gameLogText());
		assertInStep();
	}

	// =========================================================================================
	// A mirror match: an ability that removes its own card by name, with a copy on each side.
	// =========================================================================================

	static Stream<Arguments> abilitiesThatRemoveTheirOwnCard() {
		return Stream.of(
				Arguments.of("Shuyin", "Choose 1 Forward opponent controls. Remove it and Shuyin from the game."),       // 28-030H
				Arguments.of("Ghost", "Choose 1 Forward. Remove it and Ghost from the game."),                           // 9-036H
				Arguments.of("Lightning", "Remove Lightning from the game. Then, play Lightning onto the field dull."),  // 4-115L
				Arguments.of("Edge", "Remove Edge from the game. Then, play Edge onto the field."))                      // 17-135S
				.flatMap(a -> Stream.of(Arguments.of(a.get()[0], a.get()[1], true), Arguments.of(a.get()[0], a.get()[1], false)));
	}

	@ParameterizedTest
	@MethodSource("abilitiesThatRemoveTheirOwnCard")
	void anAbilityRemovesItsOwnCopyOnBothClients(String name, String text, boolean hostsAbility) {
		begin(Player.P1, GamePhase.MAIN_1);
		boolean blinks = text.contains("Then, play");
		both((mw, hostIsP1) -> {
			boolean  p1      = hostsAbility == hostIsP1;
			CardData own     = seat(mw, p1,  forward(name));
			CardData chosen  = seat(mw, !p1, forward("Chosen"));
			CardData another = seat(mw, !p1, forward(name));
			GameContext ctx = mw.buildGameContext(p1);
			if (!blinks) ctx.preloadTargets(List.of(forwardSlot(!p1, 0)));

			ActionResolver.parse(text, own).accept(ctx);

			List<CardData> ownRow = p1 ? mw.p1ForwardCards : mw.p2ForwardCards, otherRow = p1 ? mw.p2ForwardCards : mw.p1ForwardCards;
			assertEquals(blinks, ownRow.contains(own), "gone, or gone and back");
			assertEquals(blinks, otherRow.contains(chosen));
			assertTrue(otherRow.contains(another), "the other player's copy stays");
		});
		assertInStep();
	}

	// =========================================================================================
	// 19-101R Leviathan: "Until the end of the next turn, your opponent cannot cast any copies of it."
	// =========================================================================================

	@ParameterizedTest
	@EnumSource(Player.class)
	void aCastBanEndsWithTheSameTurnOnBothClients(Player hostSeesFirst) {
		begin(hostSeesFirst, GamePhase.MAIN_1);
		both((mw, hostIsP1) -> mw.buildGameContext(hostIsP1).barOpponentFromCastingName("Bounced"));

		boolean hostsTurn = hostSeesFirst == Player.P1;
		for (boolean barred : new boolean[] { true, false }) {
			boolean ending = hostsTurn;
			both((mw, hostIsP1) -> {
				mw.turnPhases().runEndPhase(ending == hostIsP1, () -> { });
				assertEquals(barred, mw.castNameBanned("Bounced", !hostIsP1), (hostIsP1 ? "host" : "joiner") + "'s client");
			});
			hostsTurn = !hostsTurn;
		}
	}

	// =========================================================================================
	// 1-176H Yuna / 3-101R Enuo: "If a Character is put from the field into the Break Zone, you may
	// remove it from the game instead." With one on each side, both clients ask the same player first.
	// =========================================================================================

	private static final String ENUO =
			"If a Character is put from the field into the Break Zone, you may remove it from the game instead.";

	/** An Enuo each, and a Forward of the joiner's to lose, on the host's turn. */
	private void anEnuoOnEachSide() {
		begin(Player.P1, GamePhase.MAIN_1);
		both((mw, hostIsP1) -> {
			seat(mw, true,  card("Enuo", "Forward", ENUO));
			seat(mw, false, card("Enuo", "Forward", ENUO));
			seat(mw, !hostIsP1, forward("Doomed"));
		});
	}

	private void loseTheJoinersForward() {
		both((mw, hostIsP1) -> {
			breakForward(mw, !hostIsP1, 1);
			deliver();
		});
	}

	@Test
	void theTurnPlayerIsAskedFirstOnBothClients() {
		anEnuoOnEachSide();
		host.answer = 0;                     // "Remove from Game"

		loseTheJoinersForward();

		assertEquals(1, host.asked.size(), "it is the host's turn");
		assertEquals(List.of(), joiner.asked, "and once they have removed it there is nothing left to ask");
		assertEquals(List.of("Doomed"), names(host.gameState.getP2PermanentRfp()));
		assertInStep();
	}

	@Test
	void theOtherPlayerIsAskedOnceTheTurnPlayerDeclines() {
		anEnuoOnEachSide();
		host.answer   = 1;                   // "Break Zone"
		joiner.answer = 0;                   // "Remove from Game"
		// The host waits for this in the middle of its own break, before the joiner's client has run its own.
		host.remote().onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.MAY, List.of(1)));

		breakForward(host, false, 1);
		deliver(host, joiner);
		breakForward(joiner, true, 1);
		joiner.sent.clear();                 // the answer the host already has

		assertEquals(1, host.asked.size());
		assertEquals(1, joiner.asked.size());
		assertEquals(List.of("Doomed"), names(joiner.gameState.getP1PermanentRfp()));
		assertInStep();
	}

	// =========================================================================================
	// The turn-start checksum: taken by each client at the same moment, and compared once both exist.
	// =========================================================================================

	@Test
	void anEffectDueAtMainPhase1IsNotADesync() {
		begin(Player.P2, GamePhase.END);
		both((mw, hostIsP1) -> {
			seat(mw, hostIsP1, forward("Doomed"));
			mw.pendingMainPhase1Effects.add(new MainWindow.PendingMainPhase1(hostIsP1, false,
					ctx -> ctx.breakTarget(ctx.fieldSlotOf((hostIsP1 ? mw.p1ForwardCards : mw.p2ForwardCards).get(0))), null));
		});

		hostsTurnBegins();

		assertTrue(host.p1ForwardCards.isEmpty(), "the effect did come due");
		assertInStep();
	}

	@Test
	void aBoardThatDiffersAsATurnBeginsIsReportedToBothPlayers() {
		begin(Player.P2, GamePhase.END);
		host.gameState.getP1BreakZone().add(forward("Only here"));

		hostsTurnBegins();

		assertEquals(List.of("the board differs from the opponent's at the start of turn 2: your Break Zone"), host.desyncs);
		assertEquals(List.of("the board differs from the opponent's at the start of turn 2: their Break Zone"), joiner.desyncs);
	}

	/** Begins the host's turn there, with a card the last one put in the Break Zone still to go on the joiner's client. */
	private void hostsTurnBeginsAheadOfTheJoiner() {
		begin(Player.P2, GamePhase.END);
		host.gameState.getP2BreakZone().add(forward("Resolved"));
		joiner.onNextPhase();
		deliver(joiner, host);
		joiner.turnFlowGate.beginPendingTrigger();
		deliver();
		assertEquals(GamePhase.MAIN_1, host.gameState.getCurrentPhase());
		assertEquals(GamePhase.ACTIVE, joiner.gameState.getCurrentPhase(), "their turn waits for it");
	}

	private void awaitTheJoinersMainPhase() {
		awaitOnEventThread(() -> {
			deliver();
			return joiner.gameState.getCurrentPhase() == GamePhase.MAIN_1;
		});
		deliver();
	}

	@Test
	void aClientStillCatchingUpTakesItsDigestOnceItHas() {
		hostsTurnBeginsAheadOfTheJoiner();

		joiner.gameState.getP1BreakZone().add(forward("Resolved"));
		joiner.turnFlowGate.endPendingTrigger();
		awaitTheJoinersMainPhase();

		assertInStep();
	}

	@Test
	void aClientThatWentOnWithoutCatchingUpTakesNoDigest() {
		hostsTurnBeginsAheadOfTheJoiner();

		joiner.remote().heldLimitMs = 100;
		awaitTheJoinersMainPhase();

		assertEquals(List.of(), host.desyncs, "the joiner's board is not one to compare with yet");
		assertEquals(List.of(), joiner.desyncs);
	}

	// =========================================================================================
	// The combat checksum
	// =========================================================================================

	@Test
	void aBattleIsDigestedWithNothingAttackingAnyMoreOnEitherClient() {
		begin(Player.P1, GamePhase.ATTACK);
		both((mw, hostIsP1) -> {
			seat(mw, hostIsP1, forward("Attacker"));
			(hostIsP1 ? mw.p1ForwardStates : mw.p2ForwardStates).set(0, CardState.ACTIVE);
			(hostIsP1 ? mw.p1ForwardPlayedOnTurn : mw.p2ForwardPlayedOnTurn).set(0, -1);
		});
		host.attackSubStep = 1;
		host.theyPass(2);
		joiner.theyPass(2);

		host.executeP1Attack(List.of(0));
		// Each point of damage is turned over before the battle it came from is finished with.
		awaitOnEventThread(() -> {
			deliver();
			return !host.attackingAtDigest.isEmpty() && !joiner.attackingAtDigest.isEmpty();
		});
		deliver();

		assertEquals(1, host.gameState.getP2DamageZone().size(), "the attack went through");
		assertEquals(1, joiner.gameState.getP1DamageZone().size());
		assertEquals(List.of(0), host.attackingAtDigest, "an ability asking who is attacking hears the same on both");
		assertEquals(List.of(0), joiner.attackingAtDigest);
		assertInStep();
	}

	@Test
	void theDefendersOwnAbilityChoosesAsTheAttackIsDeclared() {
		begin(Player.P1, GamePhase.ATTACK);
		both((mw, hostIsP1) -> {
			for (int i = 0; i < 3; i++) {
				seat(mw, hostIsP1, forward("Attacker " + i));
				(hostIsP1 ? mw.p1ForwardStates : mw.p2ForwardStates).set(i, CardState.ACTIVE);
				(hostIsP1 ? mw.p1ForwardPlayedOnTurn : mw.p2ForwardPlayedOnTurn).set(i, -1);
			}
			seat(mw, !hostIsP1, card("Babus", "Forward",
					"When a Forward opponent controls attacks, choose 1 Forward opponent controls. Dull it."));
			(hostIsP1 ? mw.p2ForwardStates : mw.p1ForwardStates).set(0, CardState.DULL);
		});
		host.attackSubStep = 1;
		host.theyPass(2);
		joiner.theyPass(2);
		joiner.ownPick = 2;
		blocksKeptBack = new ArrayList<>();

		// The host waits inside its own declaration for the joiner's answer.
		Timer wire = new Timer(20, e -> SwingUtilities.invokeLater(this::deliver));
		wire.start();
		host.executeP1Attack(List.of(0));
		host.passStackPriority();
		assertEquals(1, blocksKeptBack.size());
		host.remote().onActionReceived(blocksKeptBack.get(0));
		awaitOnEventThread(() -> host.attackingAtDigest.size() == 1 && joiner.attackingAtDigest.size() == 1);
		wire.stop();
		deliver();

		assertEquals(List.of(CardState.DULL, CardState.ACTIVE, CardState.DULL), host.p1ForwardStates, "the one they chose");
		assertEquals(host.p1ForwardStates, joiner.p2ForwardStates);
		assertEquals(1, joiner.gameState.getP1DamageZone().size(), "and the attack went through");
		assertInStep();
	}

	@Test
	void battlesAreCountedAfreshInTheNextGame() {
		begin(Player.P1, GamePhase.ATTACK);
		host.sendCombatChecksum();           // the game ended here before the joiner's battle did

		for (Seat seat : List.of(host, joiner)) {
			seat.resetForNewGame();
			seat.connect();
			seat.sent.clear();
		}
		begin(Player.P1, GamePhase.ATTACK);
		host.sendCombatChecksum();
		joiner.sendCombatChecksum();
		both((mw, hostIsP1) -> seat(mw, hostIsP1, forward("Newcomer")));
		host.sendCombatChecksum();
		deliver(host, joiner);
		joiner.sendCombatChecksum();
		deliver();

		assertInStep();
	}

	// =========================================================================================
	// A checksum per zone: a difference is reported by the name of the zone it is in.
	// =========================================================================================

	private static Arguments differing(String zone, Consumer<MainWindow> change) { return Arguments.of(zone, change); }

	private static Stream<Arguments> oneZoneAtATime() {
		return Stream.of(
				differing("hand",        mw -> mw.gameState.getP1Hand().set(0, forward("Another"))),
				differing("hand",        mw -> Collections.swap(mw.gameState.getP1Hand(), 0, 1)),
				differing("deck",        mw -> mw.gameState.getP1MainDeck().addLast(mw.gameState.getP1MainDeck().removeFirst())),
				differing("Break Zone",  mw -> mw.gameState.getP1BreakZone().add(forward("Another"))),
				differing("Damage Zone", mw -> mw.gameState.getP1DamageZone().add(forward("Another"))),
				differing("removed cards", mw -> mw.gameState.addToPermanentRfp(owned(mw, forward("Another")))),
				differing("Warp cards",  mw -> mw.gameState.addToP1WarpZone(forward("Another"), 2)),
				differing("Crystals",    mw -> mw.gameState.addP1Crystals(1)),
				differing("used LB cards", mw -> mw.spentLbIndices.add(0)),
				differing("damage or dull state", mw -> mw.p1ForwardDamage.set(0, 1000)),
				differing("damage or dull state", mw -> mw.p1ForwardStates.set(0, CardState.DULL)),
				differing("damage or dull state", mw -> mw.p1BackupFrozen[0] = true),
				differing("power or traits", mw -> mw.p1ForwardPowerBoost.set(0, 1000)),
				differing("power or traits", mw -> mw.p1ForwardTempTraits.get(0).add(CardData.Trait.BRAVE)),
				differing("counters",    mw -> mw.gameState.placeCounters(mw.p1BackupCards[0], "EXP", 1)),
				differing("Forwards, damage or dull state, power or traits", mw -> seat(mw, true, forward("Another"))),
				differing("Backups, damage or dull state",  mw -> seat(mw, true, card("Another", "Backup", ""))),
				differing("Monsters, damage or dull state", mw -> seat(mw, true, card("Another", "Monster", ""))));
	}

	private static CardData owned(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, true);
		return card;
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("oneZoneAtATime")
	void aDifferenceIsReportedByItsZone(String zone, Consumer<MainWindow> change) {
		begin(Player.P1, GamePhase.ATTACK);
		both((mw, hostIsP1) -> {
			seat(mw, hostIsP1, forward("Fighter"));
			seat(mw, hostIsP1, card("Helper", "Backup", ""));
			(hostIsP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).addAll(Arrays.asList(forward("One"), forward("Two")));
		});
		assertBoardsAgree();

		change.accept(host);
		host.sendCombatChecksum();
		joiner.sendCombatChecksum();
		deliver();

		assertEquals(List.of("the board differs from the opponent's after battle 1 of turn 1: your " + zone), host.desyncs);
		assertEquals(List.of("the board differs from the opponent's after battle 1 of turn 1: their " + zone), joiner.desyncs);
	}

	@Test
	void aReportNamesBothPlayersZones() {
		begin(Player.P1, GamePhase.ATTACK);
		host.gameState.getP1BreakZone().add(forward("Another"));
		joiner.gameState.getP1Hand().add(forward("Another"));
		assertEquals("your Break Zone; their hand", hostSeesDiffer());
	}

	@Test
	void anOpenPileInAnotherOrderIsLoggedAndNotCalledTheEndOfTheGame() {
		begin(Player.P1, GamePhase.ATTACK);
		host.gameState.getP1BreakZone().addAll(Arrays.asList(forward("One"), forward("Two")));
		joiner.gameState.getP2BreakZone().addAll(Arrays.asList(forward("Two"), forward("One")));

		host.sendCombatChecksum();
		joiner.sendCombatChecksum();
		deliver();

		assertTrue(host.gameLogText().contains("after battle 1 of turn 1: your Break Zone order"), host.gameLogText());
		assertTrue(joiner.gameLogText().contains("after battle 1 of turn 1: their Break Zone order"));
		assertEquals(List.of(), host.desyncs, "both hold the same cards there");
		assertEquals(List.of(), joiner.desyncs);
	}

	@Test
	void whatIsInAHandIsNotSentInTheOpen() {
		begin(Player.P1, GamePhase.ATTACK);
		host.gameState.getP1Hand().add(forward("Secret"));
		host.sendCombatChecksum();
		assertFalse(host.sent.get(0).serialize().contains("Secret"));
	}
}
