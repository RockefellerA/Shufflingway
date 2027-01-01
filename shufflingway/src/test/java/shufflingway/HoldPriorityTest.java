package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static shufflingway.TestCards.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.tutorial.Tutorial;

/**
 * Whoever casts a Summon or uses an ability has priority again before their opponent does (rules 11.3.8, 11.6.11
 * and 11.7.11), so this player may add to the Stack above an entry of their own ({@code MainWindow.showStackWindow}).
 *
 * <p>The board is never shown, and {@link Board} stands in for its Stack window: it notes the entry that window
 * would open on and leaves it waiting, for the test to pass on as the player would.
 */
class HoldPriorityTest {

	private boolean auto;

	@BeforeEach
	void playOnAuto() {
		auto = AppSettings.isAutoAdvanceMainPhases();
		AppSettings.setAutoAdvanceMainPhases(true);
	}

	@AfterEach
	void putTheSettingBack() {
		AppSettings.setAutoAdvanceMainPhases(auto);
	}

	/** A board whose Stack window is answered by the test, against a CPU that only ever does as scripted. */
	private static final class Board extends MainWindow {
		/** The card of each entry the Stack window opened on, oldest first. */
		final List<String> asked   = new ArrayList<>();
		/** The card of each entry of P1's the CPU was offered. */
		final List<String> offered = new ArrayList<>();
		/** What the CPU does the next time it is offered an entry. */
		Runnable response;

		Board(GameState.Player turn, GameState.GamePhase phase) {
			gameState.startFirstTurn(turn);
			while (gameState.getCurrentPhase() != phase) gameState.advancePhase();
			for (int i = 0; i < 10; i++) {
				gameState.getP1MainDeck().add(ours(makeForward("Card " + i, "Ice", 1, 1000)));
				CardData theirs = makeForward("Theirs " + i, "Ice", 1, 1000);
				gameState.getIdentity().put(theirs, false);
				gameState.getP2MainDeck().add(theirs);
			}
			opponent = new ComputerPlayer(this) {
				@Override boolean playInWindow(PriorityWindow w, StackEntry entry) {
					if (w != PriorityWindow.STACK_RESPONSE) return false;
					offered.add(entry.source().name());
					Runnable r = response;
					response = null;
					if (r == null) return false;
					r.run();
					return true;
				}
				@Override boolean boostOwnSummon(StackEntry entry) { return false; }
				@Override public void runTurn() {}
			};
			refreshPhaseTracker();
		}

		CardData ours(CardData card) {
			gameState.getIdentity().put(card, true);
			return card;
		}

		void hold(CardData card) { gameState.getP1Hand().add(ours(card)); }

		/** P1's Forward, on the field since before this turn. */
		CardData field(CardData card) {
			placeP1Forward(this, card);
			p1ForwardPlayedOnTurn.set(p1ForwardCards.indexOf(card), 0);
			return card;
		}

		void cast(CardData summon) { showSummonOnStack(ours(summon), true); }

		void use(CardData user) {
			ForwardTarget at = fwd(true, p1ForwardCards.indexOf(user));
			autoAbilityTriggers.showActionAbilityPaymentDialog(user.actionAbilities().get(0), user, abilityCostDull(at), true);
		}

		/** The cards of the entries on the Stack, the top one first. */
		List<String> stack() { return gameState.getStack().reversed().stream().map(e -> e.source().name()).toList(); }

		int handSize() { return gameState.getP1Hand().size(); }

		@Override boolean canAskOnTheStack() { return true; }

		@Override void openStackWindow(StackEntry entry) { asked.add(entry.source().name()); }

		/** What was on the Stack at each choice P1 made on the board. */
		final List<List<String>> chosenOver = new ArrayList<>();

		/** P1 takes the first card offered. */
		@Override List<ForwardTarget> selectFieldTargetsInPlace(List<ForwardTarget> eligible, int count, boolean upTo,
				String title) {
			chosenOver.add(stack());
			return List.of(eligible.get(0));
		}
	}

	private static Board inMain1() { return new Board(GameState.Player.P1, GameState.GamePhase.MAIN_1); }

	private static CardData draws(String name) { return makeSummon(name, "Water", 1, "Draw 1 card."); }

	/** A Forward of P1's that can always add to the Stack once, by dulling. */
	private static CardData scholar(String name) {
		return makeTextCard(name, "Water", "Forward", 3, 5000, null, "《Dull》: Draw 1 card.");
	}

	// ---- Adding above an entry of one's own ---------------------------------------------------

	@Test
	void aSecondSummonGoesAboveTheFirstAndResolvesBeforeIt() {
		Board mw = inMain1();
		mw.field(scholar("Scholar"));   // leaves something to add throughout
		CardData second = draws("Second");
		mw.cast(draws("First"));

		assertEquals(List.of("First"), mw.asked);
		assertEquals(List.of(), mw.offered, "the opponent has not had priority yet");
		assertEquals(1, mw.gameState.stackSize());
		assertFalse(mw.castTimingWindowOpen(second), "the board is for reading until Add is pressed");

		mw.respondOnStack();
		assertTrue(mw.castTimingWindowOpen(second));
		mw.cast(second);
		assertEquals(List.of("First", "Second"), mw.asked, "and may be added to in its turn");
		assertEquals(2, mw.gameState.stackSize());
		assertFalse(mw.stackLetsP1Act(), "a new window waits on its own Add");

		int hand = mw.handSize();
		mw.passInStackWindow();
		assertEquals(List.of("Second"), mw.offered);
		assertEquals(hand + 1, mw.handSize(), "only Second has resolved");
		assertEquals(List.of("First"), mw.stack());
		mw.passInStackWindow();
		assertEquals(List.of("Second", "First"), mw.offered, "the opponent is asked about each");
		assertEquals(hand + 2, mw.handSize());
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void anAbilityGoesAboveASummonOfOnesOwnAndASummonAboveAnAbility() {
		Board mw = inMain1();
		CardData one = mw.field(scholar("One")), two = mw.field(scholar("Two"));
		mw.cast(draws("Insight"));
		mw.respondOnStack();
		mw.use(one);
		assertEquals(List.of("One", "Insight"), mw.stack());

		mw.respondOnStack();
		mw.use(two);
		assertEquals(List.of("Two", "One", "Insight"), mw.offered, "nothing is left to add, so each goes straight on");
		assertEquals(List.of("Insight", "One"), mw.asked);
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void theOpponentsResponseResolvesFirstAndThePlayerIsAskedAgain() {
		Board mw = inMain1();
		mw.field(scholar("Scholar"));
		mw.response = () -> {
			CardData theirs = draws("Theirs");
			mw.gameState.getIdentity().put(theirs, false);
			mw.pushSummonOnStack(theirs, false, 0, 0, false, null, false);
		};
		mw.cast(draws("Mine"));
		mw.passInStackWindow();

		assertEquals(List.of("Mine", "Theirs"), mw.asked, "their Summon, to answer");
		assertEquals(List.of("Theirs", "Mine"), mw.stack());
		mw.passInStackWindow();
		assertEquals(List.of("Mine", "Theirs", "Mine"), mw.asked);
		mw.passInStackWindow();
		assertEquals(List.of("Mine", "Mine"), mw.offered);
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void theEntryBelowFindsItsTargetAsTheAddedPlayLeftIt() {
		// Rule 11.11.2: the choice is checked again as it resolves.
		Board mw = inMain1();
		mw.field(scholar("Scholar"));
		CardData target = makeForward("Target", "Ice", 3, 7000), other = makeForward("Other", "Ice", 3, 7000);
		placeP2Forward(mw, target);
		placeP2Forward(mw, other);
		CardData bolt = mw.ours(makeSummon("Bolt", "Fire", 1, "Choose 1 Forward opponent controls. Deal it 9000 damage."));
		mw.pushSummonOnStack(bolt, true, 0, 0, false, List.of(fwd(false, 0)), true);
		mw.showStackWindow();
		mw.respondOnStack();
		CardData flare = mw.ours(makeSummon("Flare", "Fire", 1, "Choose 1 Forward opponent controls. Break it."));
		mw.pushSummonOnStack(flare, true, 0, 0, false, List.of(fwd(false, 0)), true);
		mw.showStackWindow();

		mw.passInStackWindow();
		assertEquals(List.of(other), mw.p2ForwardCards, "Flare broke the Target");
		mw.passInStackWindow();
		assertEquals(List.of(other), mw.p2ForwardCards, "and Bolt does not turn on whoever took its place");
		assertEquals(List.of(0), mw.p2ForwardDamage);
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void onlyWhatCanBePlayedInResponseCanBeAdded() {
		Board mw = inMain1();
		CardData knight = makeForward("Knight", "Water", 1, 5000), bolt = draws("Bolt");
		mw.hold(knight);
		mw.hold(bolt);
		mw.hold(makeForward("Filler", "Water", 1, 1000));
		assertTrue(mw.castTimingWindowOpen(knight), "the control: with the Stack empty");

		mw.cast(draws("Insight"));
		mw.respondOnStack();
		assertTrue(mw.castTimingWindowOpen(bolt));
		assertFalse(mw.castTimingWindowOpen(knight), "a Character waits for the Stack to empty");
	}

	// ---- Auto and Wait ------------------------------------------------------------------------

	@Test
	void onAutoAnEntryWithNothingToAddGoesStraightToTheOpponent() {
		Board mw = inMain1();
		int hand = mw.handSize();
		mw.cast(draws("Insight"));
		assertEquals(List.of(), mw.asked);
		assertEquals(List.of("Insight"), mw.offered);
		assertEquals(hand + 1, mw.handSize(), "resolved before the cast returned");
	}

	@Test
	void onWaitEveryEntryOfOnesOwnStopsInTheEndPhaseToo() {
		AppSettings.setAutoAdvanceMainPhases(false);
		for (GameState.GamePhase phase : List.of(GameState.GamePhase.MAIN_1, GameState.GamePhase.END)) {
			for (GameState.Player turn : GameState.Player.values()) {
				Board mw = new Board(turn, phase);
				CardData bolt = draws("Bolt");
				mw.hold(bolt);
				mw.hold(makeForward("Filler", "Water", 1, 1000));
				mw.gameState.pushStack(new StackEntry(mw.ours(scholar("Scholar")), scholar("Scholar").actionAbilities().get(0), true));
				mw.showStackWindowIfNeeded();
				String at = phase + ", turn " + turn;
				assertEquals(List.of("Scholar"), mw.asked, at);
				assertFalse(mw.p1PassesStackByItself(), at);

				mw.respondOnStack();
				assertEquals(phase != GameState.GamePhase.END, mw.castTimingWindowOpen(bolt), "rule 9.5.1.1, " + at);
				mw.passInStackWindow();
				assertEquals(phase != GameState.GamePhase.END ? List.of("Scholar") : List.of(), mw.offered, at);
				assertTrue(mw.gameState.getStack().isEmpty(), at);
			}
		}
	}

	// ---- This player's triggered abilities ----------------------------------------------------

	/** 15-063C Romaa Mihgo, whose ability triggers for each card drawn. */
	private static CardData romaa() {
		return makeTextCard("Romaa Mihgo", "Wind", "Forward", 3, 7000, null,
				"When you draw a card, Romaa Mihgo gains +1000 power until the end of the turn.");
	}

	@Test
	void atTheDrawPhaseMainPhase1WaitsForTheTriggersOfTheDraw() throws Exception {
		AppSettings.setAutoAdvanceMainPhases(false);
		Board[] made = new Board[1];
		onEdt(() -> {
			Board mw = made[0] = new Board(GameState.Player.P1, GameState.GamePhase.ACTIVE);
			mw.field(romaa());
			mw.gameState.getP1MainDeck().add(mw.ours(makeForward("Top", "Ice", 1, 1000)));
			mw.onNextPhase();
		});
		Board mw = made[0];
		Thread.sleep(300);   // longer than the turn's own poll of the board
		onEdt(() -> {
			assertEquals(List.of("Romaa Mihgo"), mw.asked);
			assertEquals(GameState.GamePhase.DRAW, mw.gameState.getCurrentPhase(), "her ability is still waiting");
			mw.passInStackWindow();
		});
		awaitOnEdt(() -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_1, mw);
		assertEquals(List.of("Romaa Mihgo"), mw.offered);
	}

	@Test
	void theCpusMainPhase1WaitsForTheTriggersOfItsDrawToo() throws Exception {
		Board[] made = new Board[1];
		onEdt(() -> {
			Board mw = made[0] = new Board(GameState.Player.P2, GameState.GamePhase.ACTIVE);
			placeP2Forward(mw, romaa());
			ComputerPlayer cpu = new ComputerPlayer(mw);
			cpu.pauseMs = 1;
			mw.opponent = cpu;
			cpu.runTurn();
		});
		Board mw = made[0];
		awaitOnEdt(() -> !mw.asked.isEmpty(), mw);
		Thread.sleep(300);
		onEdt(() -> {
			assertEquals(List.of("Romaa Mihgo"), mw.asked);
			assertEquals(GameState.GamePhase.DRAW, mw.gameState.getCurrentPhase());
			mw.passInStackWindow();
		});
		awaitOnEdt(() -> mw.gameState.getCurrentPhase() != GameState.GamePhase.DRAW, mw);
		onEdt(() -> mw.gameState.setP1GameOver(true));   // the rest of its turn is not this test's business
	}

	@Test
	void aStepDoesNotWaitOnAnEmptyStack() {
		Board mw = inMain1();
		boolean[] ran = { false };
		mw.onceStepIsOver(() -> ran[0] = true);
		assertTrue(ran[0], "at once, as on a board with nothing waiting");
	}

	@Test
	void nextDoesNothingWhileAnEntryOfOnesOwnWaits() {
		Board mw = inMain1();
		mw.field(scholar("Scholar"));
		mw.cast(draws("Insight"));
		mw.nextPhaseButton.setEnabled(true);
		mw.nextPhaseButton.doClick();
		assertFalse(mw.gameLogText().contains("P1 passes"), "the phase is not over while the Stack holds it");

		mw.passInStackWindow();
		mw.nextPhaseButton.doClick();
		assertTrue(mw.gameLogText().contains("P1 passes"), "the control: with the Stack empty");
	}

	@Test
	void whatAPaymentSetsOffGoesAboveTheAbilityItPaidFor() {
		// The ability was on the Stack before its cost was paid.
		AppSettings.setAutoAdvanceMainPhases(false);
		Board mw = inMain1();
		CardData sentry = mw.field(makeTextCard("Sentry", "Water", "Forward", 3, 5000, null,
				"When active Sentry becomes dull, draw 1 card.[[br]]《Dull》: Sentry gains +1000 power until the end of the turn."));
		assertEquals(1, sentry.autoAbilities().size());
		assertEquals(1, sentry.actionAbilities().size());
		int hand = mw.handSize();

		mw.use(sentry);

		assertEquals(List.of("Sentry", "Sentry"), mw.stack());
		assertNotNull(mw.gameState.peekStack().autoAbility(), "what the cost set off is on top");
		assertEquals(List.of("Sentry"), mw.asked, "about the top one, and once");
		assertEquals(hand, mw.handSize());
		mw.passInStackWindow();
		assertEquals(hand + 1, mw.handSize(), "which resolves first");
		assertEquals(5000, mw.effectiveP1ForwardPower(0));
		assertEquals(List.of("Sentry", "Sentry"), mw.asked, "then about the ability");
		mw.passInStackWindow();
		assertEquals(6000, mw.effectiveP1ForwardPower(0));
		assertEquals(List.of("Sentry", "Sentry"), mw.offered);
		assertTrue(mw.gameState.getStack().isEmpty());

		// And the next ability used is no lower than it should be.
		mw.field(scholar("Scholar"));
		mw.cast(draws("Insight"));
		mw.use(mw.p1ForwardCards.get(1));
		assertEquals(List.of("Scholar", "Insight"), mw.stack());
	}

	/** A Forward with an ability that a Character of its controller's sets off as it is put into the Break Zone. */
	private static CardData mourner() {
		return makeTextCard("Mourner", "Water", "Forward", 3, 5000, null,
				"When a Character you control is put from the field into the Break Zone, draw 1 card.");
	}

	private static CardData primer() {
		return MainWindow.buildCardData(new DeckCardDetail(null, "Primer", "Water", 3, 7000, "Forward", false, 0, false,
				"Priming \"Ifrit\" -- 《Water》", false, "", "", null));
	}

	/** Puts a Backup on the field in {@code slot}, to be broken for the CP of a play. */
	private static void toBreak(Board mw, int slot) { placeBackupAt(mw, mw.ours(makeBackup("Payment " + slot, "Water", 1)), slot); }

	private static void placeBackupAt(Board mw, CardData backup, int slot) {
		mw.placeCardInFirstBackupSlot(backup);
		assertSame(backup, mw.p1BackupCards[slot]);
	}

	@Test
	void soItDoesAboveASummonAlsoWithAnEntryBelow() {
		AppSettings.setAutoAdvanceMainPhases(false);
		Board mw = inMain1();
		mw.field(mourner());
		toBreak(mw, 0);
		mw.cast(draws("Insight"));
		mw.respondOnStack();
		mw.hold(draws("Second"));
		mw.executePlay(true, mw.gameState.getP1Hand().get(0), 0, List.of(), List.of(), Map.of(), null, false, Map.of(0, "Water"));

		assertEquals(List.of("Mourner", "Second", "Insight"), mw.stack());
		assertEquals(List.of("Insight", "Mourner"), mw.asked);
		for (int i = 0; i < 3; i++) mw.passInStackWindow();
		assertEquals(List.of("Mourner", "Second", "Insight"), mw.offered);
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void thePlayChoosesAheadOfWhatItsPaymentSetOff() {
		AppSettings.setAutoAdvanceMainPhases(false);
		Map<Integer, String> breaks = Map.of(0, "Water");
		Map<String, BiConsumer<Board, CardData>> casts = new LinkedHashMap<>();
		casts.put("from hand", (mw, bolt) -> {
			mw.hold(bolt);
			mw.executePlay(true, bolt, 0, List.of(), List.of(), Map.of(), null, false, breaks);
		});
		casts.put("from the Break Zone", (mw, bolt) -> {
			mw.gameState.getP1BreakZone().add(mw.ours(bolt));
			mw.executePlayFromBz(true, bolt, List.of(), List.of(), Map.of(), breaks, null);
		});
		casts.put("by Limit Break", (mw, bolt) -> {
			mw.gameState.getP1LbDeck().add(mw.ours(bolt));
			mw.executeLbPlay(bolt, 0, Set.of(), List.of(), List.of(), breaks);
		});
		casts.forEach((how, cast) -> {
			Board mw = inMain1();
			for (String name : List.of("One", "Two")) placeP2Forward(mw, makeForward(name, "Ice", 3, 9000));
			mw.field(makeTextCard("Mourner", "Water", "Forward", 3, 5000, null,
					"When a Backup you control is put from the field into the Break Zone, choose 1 Forward opponent controls. Deal it 1000 damage."));
			toBreak(mw, 0);
			cast.accept(mw, makeSummon("Bolt", "Water", 1, "Choose 1 Forward opponent controls. Deal it 2000 damage."));
			assertEquals(List.of(List.of(), List.of("Bolt")), mw.chosenOver, how);
			assertEquals(List.of("Mourner", "Bolt"), mw.stack(), how);
			assertEquals(List.of("Mourner"), mw.asked, how);
			mw.passInStackWindow();
			mw.passInStackWindow();
			assertEquals(List.of(3000, 0), mw.p2ForwardDamage, how);
		});
	}

	@Test
	void anAbilityChoosesAheadOfWhatItsCostSetOff() {
		AppSettings.setAutoAdvanceMainPhases(false);
		Board mw = inMain1();
		for (String name : List.of("One", "Two")) placeP2Forward(mw, makeForward(name, "Ice", 3, 9000));
		CardData sentry = mw.field(makeTextCard("Sentry", "Water", "Forward", 3, 5000, null,
				"When active Sentry becomes dull, choose 1 Forward opponent controls. Deal it 1000 damage.[[br]]"
				+ "《Dull》: Choose 1 Forward opponent controls. Deal it 2000 damage."));
		mw.use(sentry);
		assertEquals(List.of(List.of(), List.of("Sentry")), mw.chosenOver);
		assertNotNull(mw.gameState.peekStack().autoAbility(), "what the cost set off is on top");
		mw.passInStackWindow();
		mw.passInStackWindow();
		assertEquals(List.of(3000, 0), mw.p2ForwardDamage);
	}

	@Test
	void thePlayerOrdersWhatTheWholePaymentSetOff() {
		// The alternate cost sets one off and the CP the other: both wait for the play, and go on the Stack together.
		AppSettings.setAutoAdvanceMainPhases(false);
		Board mw = inMain1();
		List<List<String>> ordered = new ArrayList<>();
		mw.autoAbilityTriggers.stackOrderChooser = offered -> {
			ordered.add(offered.stream().map(i -> i.source().name()).toList());
			mw.showStackWindowIfNeeded();   // as a card landing meanwhile would
			assertEquals(List.of(), mw.asked, "not with the order still to be chosen");
			return offered;   // resolving in the order they triggered
		};
		mw.field(makeTextCard("Mourner", "Water", "Forward", 3, 5000, null,
				"When a Forward you control is put from the field into the Break Zone, draw 1 card."));
		mw.field(makeTextCard("Keeper", "Water", "Forward", 3, 5000, null,
				"When a Backup you control is put from the field into the Break Zone, draw 1 card."));
		CardData given = mw.field(makeForward("Given", "Water", 1, 1000));
		toBreak(mw, 0);
		mw.hold(draws("Insight"));
		AltPayment alternate = new AltPayment(0, List.of(), List.of(), List.of(fwd(true, mw.p1ForwardCards.indexOf(given))), List.of());
		mw.executeAltPlay(true, mw.gameState.getP1Hand().get(0), 0, alternate, List.of(), List.of(), Map.of(0, "Water"), null, false);

		assertEquals(List.of(List.of("Mourner", "Keeper")), ordered, "asked once");
		assertEquals(List.of("Mourner", "Keeper", "Insight"), mw.stack());
	}

	@Test
	void aCardDulledInsteadOfPayingCpSetsItsAbilityOffToo() {
		AppSettings.setAutoAdvanceMainPhases(false);
		// 26-042R Alexander, for 14-046C Sniper and one more.
		Board mw = inMain1();
		for (String name : List.of("One", "Two")) placeP2Forward(mw, makeForward(name, "Ice", 5, 9000));
		mw.field(makeTextCard("Sniper", "Wind", "Forward", 4, 8000, null,
				"When active Sniper becomes dull, choose 1 Forward opponent controls. Deal it 4000 damage."));
		mw.field(makeForward("Other", "Wind", 3, 7000));
		mw.hold(makeSummon("Alexander", "Wind", 3, "Choose 1 Character of cost 5 or more. Break it."));
		castDulling(mw, true, fwd(true, 0), fwd(true, 1));
		assertEquals(List.of(CardState.DULL, CardState.DULL), mw.p1ForwardStates);
		assertEquals(List.of("Sniper", "Alexander"), mw.stack());
		assertEquals(List.of(List.of(), List.of("Alexander")), mw.chosenOver);
		mw.passInStackWindow();
		assertEquals(List.of(4000, 0), mw.p2ForwardDamage);

		// A Backup and a Monster, for a Character (30-085R Lucielle Ovis, 30-111H Gau).
		mw = inMain1();
		mw.autoAbilityTriggers.stackOrderChooser = offered -> offered;
		CardData king    = mw.ours(makeTextCard("King", "Water", "Backup", 2, 0, null, "When active King becomes dull, draw 1 card."));
		CardData ahriman = mw.ours(makeTextCard("Ahriman", "Water", "Monster", 2, 0, null, "When active Ahriman becomes dull, draw 1 card."));
		mw.placeCardInFirstBackupSlot(king);
		mw.p1BackupStates[0] = CardState.ACTIVE;
		mw.placeCardInMonsterZone(ahriman);
		mw.hold(makeForward("Arrival", "Water", 1, 1000));
		castDulling(mw, true, new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP), new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER));
		assertEquals(List.of("King", "Ahriman"), mw.stack());
		assertEquals(1, mw.p1ForwardCards.size());
		assertEquals("King", mw.asked.get(0));
	}

	@Test
	void theOtherPlayersCardsSeeThemDulledToo() {
		// 27-031H Moomba on P1's turn, across from 7-091H The Emperor, once for each Forward.
		AppSettings.setAutoAdvanceMainPhases(false);
		Board mw = inMain1();
		mw.field(makeTextCard("The Emperor", "Lightning", "Forward", 5, 9000, null,
				"During your turn, when a Forward opponent controls becomes dull, choose 1 active Forward opponent controls. Deal it 3000 damage."));
		for (String name : List.of("Squall", "Zell", "Quistis")) placeP2Forward(mw, makeForward(name, "Ice", 3, 9000));
		for (int i = 0; i < 3; i++) mw.p2ForwardStates.set(i, CardState.ACTIVE);
		CardData moomba = draws("Moomba");
		mw.gameState.getIdentity().put(moomba, false);
		mw.gameState.getP2Hand().add(moomba);
		castDulling(mw, false, fwd(false, 0), fwd(false, 1));
		assertEquals(List.of("The Emperor", "The Emperor", "Moomba"), mw.stack());
		mw.passInStackWindow();
		mw.passInStackWindow();
		assertEquals(List.of(0, 0, 6000), mw.p2ForwardDamage);
	}

	/** Casts the only card in the player's hand by dulling {@code payers} instead of paying its CP. */
	private static void castDulling(Board mw, boolean isP1, ForwardTarget... payers) {
		CardData card = (isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).get(0);
		mw.executeAltPlay(isP1, card, 0, new AltPayment(0, List.of(payers), List.of(), List.of(), List.of()),
				List.of(), List.of(), Map.of(), null, false);
	}

	@Test
	void anAbilityThatTriggersByItselfDuringAPaymentWaitsToo() {
		AppSettings.setAutoAdvanceMainPhases(false);
		Board mw = inMain1();
		CardData mourner = mw.field(mourner());
		mw.payingForPlay(true);
		mw.autoAbilityTriggers.executeDelayedAutoAbility(mourner.autoAbilities().get(0), mourner, true, null);
		assertEquals(List.of(), mw.stack());
		mw.payingForPlay(false);
		mw.cast(draws("Insight"));
		assertEquals(List.of("Mourner", "Insight"), mw.stack());
	}

	@Test
	void aCardThatLandsDuringAPaymentDoesNotWaitForThePlay() throws Exception {
		// It arrived first, and "due to your cast" is known only as it lands.
		AppSettings.setAutoAdvanceMainPhases(false);
		Board[] board = {null};
		onEdt(() -> {
			Board mw = board[0] = inMain1();
			CardData lander = mw.ours(makeTextCard("Lander", "Water", "Forward", 3, 5000, null,
					"When Lander enters the field due to your cast, draw 1 card."));
			assertTrue(lander.autoAbilities().get(0).castOnly());
			mw.lastCardWasCast = true;
			mw.fieldEntryAnimator.placeWithAnim(lander, true, FieldEntryAnimator.Style.FROM_HAND, () -> mw.placeCardInForwardZone(lander));
			mw.lastCardWasCast = false;
			mw.payingForPlay(true);
			assertEquals(List.of(), mw.stack(), "still on its way");
		});
		Board mw = board[0];
		boolean[] landed = {false};
		for (int i = 0; i < 250 && !landed[0]; i++) {
			Thread.sleep(20);
			onEdt(() -> landed[0] = !mw.fieldEntryAnimator.isBusy());
		}
		onEdt(() -> {
			assertEquals(List.of("Lander"), mw.stack());
			assertEquals(List.of(), mw.asked, "with a play being paid for");
			mw.payingForPlay(false);
			mw.cast(draws("Insight"));
			assertEquals(List.of("Insight", "Lander"), mw.stack());
		});
	}

	@Test
	void aCostPaidInTwoGoesIsOnePayment() {
		// An alternate cost is paid ahead of the CP, and each of the two sets the ability off.
		AppSettings.setAutoAdvanceMainPhases(false);
		Board mw = inMain1();
		mw.field(mourner());
		CardData given = mw.field(makeForward("Given", "Water", 1, 1000));
		toBreak(mw, 0);
		mw.hold(draws("Insight"));
		AltPayment alternate = new AltPayment(0, List.of(), List.of(), List.of(fwd(true, mw.p1ForwardCards.indexOf(given))), List.of());
		mw.executeAltPlay(true, mw.gameState.getP1Hand().get(0), 0, alternate, List.of(), List.of(), Map.of(0, "Water"), null, false);

		assertEquals(List.of("Mourner", "Mourner", "Insight"), mw.stack());
		assertEquals(List.of("Mourner"), mw.asked);
	}

	@Test
	void aPlayThatPutsNothingOnTheStackAsksAsItEnds() {
		AppSettings.setAutoAdvanceMainPhases(false);
		Map<Integer, String> breaks = Map.of(0, "Water");
		// An arrival asks for the window too. These arrivals are silent, so that the end of the play is what asks.
		Map<String, Consumer<Board>> plays = new LinkedHashMap<>();
		plays.put("a Character from hand", mw -> {
			mw.hold(makeForward("Arrival", "Water", 1, 1000));
			mw.suppressAutoAbilityForNextCards = 1;
			mw.executePlay(true, mw.gameState.getP1Hand().get(0), 0, List.of(), List.of(), Map.of(), null, false, breaks);
			assertEquals(2, mw.p1ForwardCards.size());
		});
		plays.put("a borrowed Character", mw -> {
			CardData arrival = mw.ours(makeForward("Arrival", "Water", 1, 1000));
			mw.gameState.getP1BreakZone().add(arrival);
			mw.suppressAutoAbilityForNextCards = 1;
			mw.executePlayFromBz(true, arrival, List.of(), List.of(), Map.of(), breaks, null);
			assertEquals(2, mw.p1ForwardCards.size());
		});
		plays.put("a Limit Break Character", mw -> {
			CardData arrival = mw.ours(makeForward("Arrival", "Water", 1, 1000));
			mw.gameState.getP1LbDeck().add(arrival);
			mw.suppressAutoAbilityForNextCards = 1;
			mw.executeLbPlay(arrival, 0, Set.of(), List.of(), List.of(), breaks);
			assertEquals(2, mw.p1ForwardCards.size());
		});
		plays.put("a Warp", mw -> {
			mw.hold(makeTextCard("Warped", "Water", "Forward", 3, 5000, null, "Warp 2 -- 《Water》"));
			mw.executeWarpPlay(mw.gameState.getP1Hand().get(0), 0, List.of(), List.of(), Map.of(), breaks);
			assertEquals(1, mw.gameState.getP1WarpZone().size());
		});
		plays.put("a Priming", mw -> {
			CardData primer = mw.field(primer());
			mw.gameState.getP1MainDeck().add(mw.ours(makeForward("Ifrit", "Water", 6, 9000)));
			mw.priming.executePriming(primer, mw.p1ForwardCards.indexOf(primer), List.of(), List.of(), breaks);
			assertEquals("Ifrit", mw.p1ForwardCards.get(1).name());
		});
		plays.put("a Priming that finds nothing", mw -> {
			CardData primer = mw.field(primer());
			mw.priming.executePriming(primer, mw.p1ForwardCards.indexOf(primer), List.of(), List.of(), breaks);
			assertSame(primer, mw.p1ForwardCards.get(1));
		});
		plays.forEach((play, make) -> {
			Board mw = inMain1();
			mw.field(mourner());
			toBreak(mw, 0);
			make.accept(mw);
			assertEquals(List.of("Mourner"), mw.stack(), play);
			assertEquals(Set.of("Mourner"), Set.copyOf(mw.asked), play);

			// That payment is over: the next play goes above what it set off, not below.
			mw.respondOnStack();
			mw.cast(draws("Insight"));
			assertEquals(List.of("Insight", "Mourner"), mw.stack(), play);
			int hand = mw.handSize();
			mw.passInStackWindow();
			mw.passInStackWindow();
			assertEquals(hand + 2, mw.handSize(), play);
			assertTrue(mw.gameState.getStack().isEmpty(), play);
		});
	}

	/** The CPU's turn, with {@code theirs} and a Backup to break for CP on its field, and a card of P1's that sees it broken. */
	private static Board facing(CardData theirs) {
		Board mw = new Board(GameState.Player.P2, GameState.GamePhase.MAIN_1);
		mw.field(makeTextCard("Spy", "Water", "Forward", 3, 5000, null,
				"When a Character opponent controls is put from the field into the Break Zone, draw 1 card."));
		mw.field(scholar("Scholar"));
		CardData payment = makeBackup("Payment", "Water", 1);
		for (CardData c : List.of(theirs, payment)) mw.gameState.getIdentity().put(c, false);
		placeP2Forward(mw, theirs);
		mw.placeP2CardInFirstBackupSlot(payment);
		return mw;
	}

	@Test
	void anAbilityOfTheCpusGivenUpHalfwayAsksAsItEnds() {
		CardData user = makeTextCard("User", "Water", "Forward", 3, 5000, null, "《Water》, discard 1 card: Draw 1 card.");
		Board mw = facing(user);
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "nothing to discard");
		assertFalse(mw.autoAbilityTriggers.executeP2AbilityActivation(user.actionAbilities().get(0), user, () -> {},
				List.of(), List.of(), 0, Map.of(0, "Water")));

		assertEquals(List.of("Spy"), mw.stack());
		assertEquals(List.of("Spy"), mw.asked);
	}

	@Test
	void theOpponentsPrimingAsksAsItEndsToo() {
		// Theirs over the wire, which found nothing.
		CardData primer = primer();
		Board mw = facing(primer);
		mw.p2DeckRandom = new Random(1);
		List<CardData> shuffled = new ArrayList<>(mw.gameState.getP2MainDeck());
		Collections.shuffle(shuffled, new Random(1));
		mw.priming.executeRemotePriming(primer, 0, List.of(), List.of(), Map.of(0, "Water"), null, shuffled);

		assertEquals(List.of("Spy"), mw.stack());
		assertEquals(List.of("Spy"), mw.asked);
	}

	@Test
	void theCpusPrimingAsksAsItEndsToo() {
		CardData primer = primer(), ifrit = makeForward("Ifrit", "Water", 6, 9000);
		Board mw = facing(primer);
		mw.gameState.getIdentity().put(ifrit, false);
		mw.gameState.getP2MainDeck().add(ifrit);
		mw.priming.executeCpuPriming(primer, 0, List.of(), List.of(), Map.of(0, "Water"), ifrit);

		assertEquals(List.of("Spy"), mw.stack());
		assertEquals(Set.of("Spy"), Set.copyOf(mw.asked));
	}

	@Test
	void theEntryBelowWaitsWhileAPlayAboveItIsPaidFor() {
		// What the payment sets off asks for the Stack's window, with nothing left to add: Sentry is dull by then.
		Board mw = inMain1();
		CardData sentry = mw.field(makeTextCard("Sentry", "Water", "Forward", 3, 5000, null,
				"When active Sentry becomes dull, draw 1 card.[[br]]《Dull》: Sentry gains +1000 power until the end of the turn."));
		mw.cast(draws("Insight"));
		mw.respondOnStack();
		mw.use(sentry);
		assertEquals(List.of("Insight"), mw.asked);
		assertEquals(List.of("Sentry", "Sentry", "Insight"), mw.offered, "the trigger, the ability, and only then the Summon");
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void aResponseToWhatAPaymentSetOffIsAnsweredAndNothingIsLost() {
		Board mw = inMain1();
		CardData sentry = mw.field(makeTextCard("Sentry", "Water", "Forward", 3, 5000, null,
				"When active Sentry becomes dull, draw 1 card.[[br]]《Dull》: Sentry gains +1000 power until the end of the turn."));
		mw.field(scholar("Scholar"));
		mw.cast(draws("Insight"));
		mw.respondOnStack();
		mw.use(sentry);
		assertEquals(List.of("Sentry", "Sentry", "Insight"), mw.stack());
		mw.response = () -> {
			CardData theirs = draws("Theirs");
			mw.gameState.getIdentity().put(theirs, false);
			mw.pushSummonOnStack(theirs, false, 0, 0, false, null, false);
		};
		mw.passInStackWindow();
		assertEquals(List.of("Theirs", "Sentry", "Sentry", "Insight"), mw.stack());
		for (int i = 0; i < 4; i++) mw.passInStackWindow();
		assertTrue(mw.gameState.getStack().isEmpty());
		assertEquals(List.of("Insight", "Sentry", "Theirs", "Sentry", "Sentry", "Insight"), mw.asked);
		assertEquals(6000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void aBackAttackForwardAddedLeavesTheEntryWaiting() {
		// It goes to the field and not on the Stack, so this player is still adding until they pass.
		Board mw = inMain1();
		CardData ambusher = makeForwardWithTraits("Ambusher", "Water", 9000, EnumSet.of(CardData.Trait.BACK_ATTACK));
		mw.hold(ambusher);
		mw.hold(makeForward("Filler", "Water", 1, 1000));
		mw.hold(makeForward("Filler", "Water", 1, 1000));
		mw.cast(draws("Insight"));
		assertEquals(List.of("Insight"), mw.asked);
		mw.respondOnStack();
		mw.executePlay(true, ambusher, 0, List.of(1, 2), List.of(), Map.of(), null, false);

		assertEquals(List.of(ambusher), mw.p1ForwardCards);
		assertEquals(List.of("Insight"), mw.stack());
		assertTrue(mw.stackLetsP1Act());
		assertEquals(List.of(), mw.offered);
		mw.passInStackWindow();
		assertEquals(List.of("Insight"), mw.offered);
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void aTriggerDuringAnotherEntrysResolutionWaitsForItsEnd() {
		Board mw = inMain1();
		mw.field(romaa());
		mw.field(scholar("Scholar"));
		mw.cast(makeSummon("Insight", "Water", 1, "Draw 2 cards."));
		mw.passInStackWindow();
		assertEquals(List.of("Insight", "Romaa Mihgo"), mw.asked, "one window, on the top one of the two");
		assertEquals(2, mw.gameState.stackSize());
		assertFalse(mw.isResolvingStack);
		mw.passInStackWindow();
		mw.passInStackWindow();
		assertEquals(List.of("Insight", "Romaa Mihgo", "Romaa Mihgo"), mw.offered);
		assertEquals(9000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void aSummonCastInsideAResolutionIsAskedAboutOnceThatIsOver() {
		Board mw = inMain1();
		mw.field(scholar("Scholar"));
		mw.isResolvingStack = true;   // as while an effect has this player cast it
		mw.cast(draws("Insight"));
		assertEquals(List.of(), mw.asked);
		assertEquals(List.of(), mw.offered);
		mw.isResolvingStack = false;
		mw.showStackWindow();         // as the resolution ends
		assertEquals(List.of("Insight"), mw.asked);
	}

	// ---- What each entry keeps from the play that made it -------------------------------------

	@Test
	void rydiaReadsTheCostOfTheSummonThatTriggeredHer() {
		// 17-137S, on the CPU's side so that nobody is asked for the target. Her first ability is still on the
		// Stack as the second Summon is cast.
		Board mw = inMain1();
		CardData rydia = makeTextCard("Rydia", "Water", "Forward", 3, 5000, null, "When you cast a Summon, choose 1 Forward "
				+ "opponent controls. It loses 1000 power for each CP required to cast that Summon until the end of the turn.");
		placeP2Forward(mw, rydia);
		mw.field(makeForward("Wall", "Earth", 9, 20000));
		for (int cost : new int[] { 2, 5 }) {
			CardData summon = makeSummon("Cost " + cost, "Water", cost, "Draw 1 card.");
			mw.gameState.getIdentity().put(summon, false);
			mw.showSummonOnStack(summon, false);
		}
		assertEquals(List.of("Rydia", "Cost 5", "Rydia", "Cost 2"), mw.stack());

		mw.passInStackWindow();
		assertEquals(15000, mw.effectiveP1ForwardPower(0));
		mw.passInStackWindow();
		mw.passInStackWindow();
		assertEquals(13000, mw.effectiveP1ForwardPower(0), "2 for the first, not 5 again");
	}

	@Test
	void amarantReadsTheForwardHisOwnAbilityWasPaidWith() {
		// 3-013R, twice, on the CPU's side: the second is paid for while the first is on the Stack.
		Board mw = inMain1();
		mw.field(makeForward("Wall", "Earth", 9, 20000));
		for (int power : new int[] { 2000, 5000 }) {
			CardData amarant = makeTextCard("Amarant " + power, "Fire", "Forward", 5, 9000, null,
					"《Dull》, put 1 Forward into the Break Zone: Choose 1 Forward. Deal it damage equal to the power "
					+ "of the Forward put in the Break Zone.");
			placeP2Forward(mw, amarant);
			placeP2Forward(mw, makeForward("Paid " + power, "Fire", 1, power));
			int at = mw.p2ForwardCards.indexOf(amarant);
			mw.p2ForwardPlayedOnTurn.set(at, 0);
			assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(amarant.actionAbilities().get(0), amarant,
					mw.abilityCostDull(fwd(false, at)), List.of(), List.of(), 0));
			assertEquals(power, mw.lastBzCostForwardPower, "the control: what this one was paid with");
		}
		assertEquals(List.of("Amarant 5000", "Amarant 2000"), mw.stack());

		mw.passInStackWindow();
		assertEquals(5000, mw.p1ForwardDamage.get(0));
		mw.passInStackWindow();
		assertEquals(7000, mw.p1ForwardDamage.get(0), "2000 more, not 5000 again");
	}

	@Test
	void marcheReadsTheForwardHisOwnAbilityDulled() {
		// 4-020R, used twice on the CPU's side with a different Forward to dull each time.
		Board mw = inMain1();
		CardData marche = makeTextCard("Marche", "Fire", "Forward", 3, 7000, null, "Dull 1 active Forward: Choose 1 Forward "
				+ "blocking Marche. Deal it damage equal to the power of the dull Forward.");
		placeP2Forward(mw, marche);
		mw.p2ForwardStates.set(0, CardState.DULL);
		List<StackEntry> used = new ArrayList<>();
		for (int power : new int[] { 2000, 5000 }) {
			placeP2Forward(mw, makeForward("Dulled " + power, "Fire", 1, power));
			assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(marche.actionAbilities().get(0), marche,
					() -> {}, List.of(), List.of(), 0));
			assertEquals(power, mw.lastDullForwardCostPower, "the control: what this one was paid with");
			used.add(mw.gameState.peekStack());
		}
		mw.abilityCostCards.get(used.get(0)).restore(mw);
		assertEquals(2000, mw.lastDullForwardCostPower);
	}

	// ---- Where nobody is asked ----------------------------------------------------------------

	@Test
	void aCancelledEntryGoesWithoutAsking() {
		Board mw = inMain1();
		mw.field(scholar("Scholar"));
		mw.cast(draws("Insight"));
		mw.cancelledStackEntries.add(mw.gameState.peekStack());
		mw.showStackWindow();
		assertEquals(List.of("Insight"), mw.asked, "only before it was cancelled");
		assertEquals(List.of(), mw.offered);
		assertTrue(mw.gameState.getStack().isEmpty());
	}

	@Test
	void theTutorialGoesStraightOn() {
		AppSettings.setAutoAdvanceMainPhases(false);
		// Even at a point where the tutorial's CPU is waiting for an answer, which counts there as something to play.
		Board taught = inMain1();
		ScriptedOpponent cpu = mock(ScriptedOpponent.class);
		when(cpu.awaitedAnswer()).thenReturn("Ifrit");
		taught.opponent = cpu;
		taught.tutorial = mock(Tutorial.class);
		taught.cast(draws("Insight"));
		assertEquals(List.of(), taught.asked);
		assertTrue(taught.gameState.getStack().isEmpty());
	}

	// ---- Priority on the opponent's turn ------------------------------------------------------

	@Test
	void priorityReturnsToTheTurnPlayerOnceAfterTwoPlaysOfOnesOwn() throws Exception {
		Board[] made = new Board[1];
		int[] passes = { 0 };
		onEdt(() -> {
			Board mw = made[0] = new Board(GameState.Player.P2, GameState.GamePhase.ATTACK);
			CardData one = mw.field(scholar("One")), two = mw.field(scholar("Two"));
			mw.field(scholar("Three"));
			mw.offerP1AttackPrepPriority(() -> passes[0]++);
			mw.use(one);
			mw.respondOnStack();
			mw.use(two);
			assertEquals(List.of("Two", "One"), mw.stack());
			assertEquals(List.of("One", "Two"), mw.asked);
		});
		Board mw = made[0];
		Thread.sleep(300);
		onEdt(() -> {
			assertFalse(mw.gameLogText().contains("P1 has acted"), "both are still on the Stack");
			mw.passInStackWindow();
			mw.passInStackWindow();
		});
		awaitOnEdt(() -> mw.gameLogText().contains("P1 has acted") && mw.p1IsHoldingCombatPriority(), mw);
		onEdt(() -> {
			assertEquals(1, mw.gameLogText().split("P1 has acted", -1).length - 1, "once, after both");
			assertEquals(0, passes[0], "and the turn player's pass asks this player again");
			mw.onNextPhase();
			assertEquals(1, passes[0]);
		});
	}

	// ---- Help ---------------------------------------------------------------------------------

	private static void onEdt(Runnable r) throws Exception { SwingUtilities.invokeAndWait(r); }

	private static void awaitOnEdt(BooleanSupplier done, Board mw) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		boolean[] reached = { false };
		while (!reached[0]) {
			assertTrue(System.nanoTime() < deadline, () -> "timed out; log:\n" + mw.gameLogText());
			Thread.sleep(20);
			onEdt(() -> reached[0] = done.getAsBoolean());
		}
	}
}
