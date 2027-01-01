package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The opponent's entry on the Stack holds this player's action abilities until they press Respond
 * in its window, as it already held their casts from hand ({@link MainWindow#castTimingWindowOpen}),
 * and now holds their casts of cards lent to them out of a Break Zone.
 *
 * <p>Reported from playtesting: with the opponent's action ability in the Stack window, the action
 * buttons on this player's cards could be clicked without Respond, answering an entry the window
 * still showed as unanswered.
 */
class StackRespondGateTest {

	@Test
	void theOpponentsEntryHoldsFieldAbilitiesUntilRespond() {
		MainWindow mw = inP2Main1();
		mw.placeCardInForwardZone(forward("Drawer", "《Dull》: Draw 1 card."));
		mw.p1ForwardPlayedOnTurn.set(0, 0);   // on the field since before this turn
		assertTrue(fieldAbilityUsable(mw), "the control: usable with nothing on the Stack");

		mw.gameState.pushStack(opponentsAbility(mw));
		assertFalse(fieldAbilityUsable(mw), "the opponent's ability is in the Stack window, unanswered");

		mw.respondOnStack();
		assertTrue(fieldAbilityUsable(mw), "Respond hands the board over");

		// The window opening again, on the same entry or the next, is answered afresh.
		mw.showStackWindow();
		assertFalse(fieldAbilityUsable(mw), "a new window waits on its own Respond");
	}

	@Test
	void abilitiesUsedFromHandAndTheBreakZoneWaitForRespondToo() {
		MainWindow mw = inP2Main1();
		CardData seer = forward("Seer", "《1》: Draw 1 card. You can only use this ability if Seer is in your hand.");
		CardData ghost = forward("Ghost", "《1》: Draw 1 card. You can only use this ability if Ghost is in the Break Zone.");
		ActionAbility fromHand = seer.actionAbilities().get(0);
		ActionAbility fromBz   = ghost.actionAbilities().get(0);
		assertTrue(fromHand.whileCardInHand());
		assertNotNull(fromBz.breakZoneOnly());
		for (CardData c : List.of(seer, forward("Filler", ""), forward("Filler", ""))) {
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1Hand().add(c);   // the two Fillers pay the CP
		}
		mw.gameState.getIdentity().put(ghost, true);
		mw.gameState.getP1BreakZone().add(ghost);
		AutoAbilityTriggers t = mw.autoAbilityTriggers;
		assertTrue(t.canActivateHandAbility(fromHand, seer, true), "the control: usable from hand");
		assertTrue(t.canActivateBzAbility(fromBz, ghost, true), "the control: usable from the Break Zone");

		mw.gameState.pushStack(opponentsAbility(mw));
		assertFalse(t.canActivateHandAbility(fromHand, seer, true));
		assertFalse(t.canActivateBzAbility(fromBz, ghost, true));

		mw.respondOnStack();
		assertTrue(t.canActivateHandAbility(fromHand, seer, true));
		assertTrue(t.canActivateBzAbility(fromBz, ghost, true));
	}

	@Test
	void anAbilityIsUsableWhereverThisPlayerHoldsPriorityInAnAttack() {
		// Rule 9.3.1.7: an action ability, wherever it is used from, in a Main Phase or the Attack Phase.
		List<String> all = List.of("hand", "Break Zone", "field", "granted", "Petrification removal");
		for (GameState.Player turn : GameState.Player.values()) {
			MainWindow mw = inMain1(turn);
			CardData seer  = forward("Seer", "《1》: Draw 1 card. You can only use this ability if Seer is in your hand.");
			CardData poet  = forward("Poet", "《1》: Draw 1 card. You can only use this ability during your Main Phase and if Poet is in your hand.");
			CardData ghost = forward("Ghost", "《1》: Draw 1 card. You can only use this ability if Ghost is in the Break Zone.");
			CardData shade = forward("Shade", "《1》: Draw 1 card. You can only use this ability during your Main Phase and if Shade is in the Break Zone.");
			CardData drawer = forward("Drawer", "《Dull》: Draw 1 card.");
			for (CardData c : List.of(seer, poet, forward("Filler", ""), forward("Filler", ""))) hold(mw, c);
			for (CardData c : List.of(ghost, shade)) {
				mw.gameState.getIdentity().put(c, true);
				mw.gameState.getP1BreakZone().add(c);
			}
			mw.placeCardInForwardZone(drawer);
			mw.p1ForwardPlayedOnTurn.set(0, 0);
			mw.p1TempGrantedAbilities.put(drawer, CardData.parseActionAbilities("《1》: Draw 1 card."));
			mw.gameState.placeCounters(drawer, "Petrification", 1);
			assertEquals(all, usable(mw, seer, ghost), "the control: in a Main Phase");
			if (turn == GameState.Player.P1) assertEquals(all, usable(mw, poet, shade), "and in this player's own");

			while (mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK) mw.gameState.advancePhase();
			for (int step = 1; step <= 2; step++) {
				mw.attackSubStep = step;
				String at = "turn " + turn + ", step " + step;
				assertEquals(List.of(), usable(mw, seer, ghost), "priority is not theirs, " + at);

				mw.gameState.pushStack(opponentsAbility(mw));
				assertEquals(List.of(), usable(mw, seer, ghost), "unanswered, " + at);
				mw.respondOnStack();
				assertEquals(all, usable(mw, seer, ghost), "answering the opponent's entry, " + at);
				mw.showStackWindow();   // the next window waits on its own Respond
				mw.gameState.popStack();

				mw.holdPriorityForPhaseOffer();
				assertEquals(all, usable(mw, seer, ghost), "holding priority, " + at);
				assertEquals(List.of("field", "granted", "Petrification removal"), usable(mw, poet, shade),
						"28-116H Louise's and 14-027R The Emperor's stay in the Main Phase, " + at);
				mw.onNextPhase();
				assertEquals(List.of(), usable(mw, seer, ghost), "passed, " + at);
			}
		}
	}

	/** Where P1 has a usable ability: {@code inHand}'s, {@code inBz}'s, and those of its first Forward. */
	private static List<String> usable(MainWindow mw, CardData inHand, CardData inBz) {
		List<String> out = new ArrayList<>();
		if (mw.autoAbilityTriggers.canActivateHandAbility(inHand.actionAbilities().get(0), inHand, true)) out.add("hand");
		if (mw.autoAbilityTriggers.canActivateBzAbility(inBz.actionAbilities().get(0), inBz, true)) out.add("Break Zone");
		var onField = mw.autoAbilityTriggers.fieldAbilityChoices(mw.p1ForwardCards.get(0), mw.p1ForwardFrozen.get(0),
				mw.p1ForwardStates.get(0), mw.p1ForwardPlayedOnTurn.get(0), true);
		List<String> kinds = List.of("field", "granted", "Petrification removal");
		assertEquals(kinds.size(), onField.size());
		for (int i = 0; i < kinds.size(); i++) if (onField.get(i).enabled()) out.add(kinds.get(i));
		return out;
	}

	@Test
	void anEntryInAnAttackWaitsForAFieldOrBreakZoneAbilityThatCouldAnswerIt() {
		withAuto(true, () -> {
			for (boolean fromBz : new boolean[] { false, true }) {
				MainWindow mw = inP2Main1();
				while (mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK) mw.gameState.advancePhase();
				mw.attackSubStep = 1;
				mw.gameState.pushStack(opponentsAbility(mw));
				assertTrue(mw.p1PassesStackByItself(), "the control: nothing to answer with");
				CardData c = forward("Ghost", fromBz
						? "Remove Ghost in the Break Zone from the game: Draw 1 card. You can only use this ability if Ghost is in the Break Zone."
						: "《Dull》: Draw 1 card.");
				if (fromBz) {
					mw.gameState.getIdentity().put(c, true);
					mw.gameState.getP1BreakZone().add(c);
				} else {
					mw.placeCardInForwardZone(c);
					mw.p1ForwardPlayedOnTurn.set(0, 0);
				}
				assertFalse(mw.p1PassesStackByItself(), fromBz ? "from the Break Zone" : "from the field");
			}
		});
	}

	@Test
	void castsLentOutOfTheBreakZoneKeepTheTimingOfACastFromHand() {
		// The Break Zone dialog asked nothing about when, so a lent Summon could be cast past the
		// Stack window, and a lent Forward on the opponent's entry, which a Forward in hand never may.
		MainWindow mw = inMain1(GameState.Player.P1);
		CardData bolt   = summon("Bolt");
		CardData knight = forward("Knight", "");
		for (CardData c : List.of(bolt, knight)) {
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1BreakZone().add(c);
			mw.registerBorrowedPlayable(true, c,
					new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, false, false, false));
		}
		assertTrue(mw.bzCastOffered(bolt), "the control: a Summon, with the Stack empty");
		assertTrue(mw.bzCastOffered(knight), "the control: a Forward, in this player's Main Phase");

		mw.gameState.pushStack(opponentsAbility(mw));
		assertFalse(mw.bzCastOffered(bolt), "the opponent's ability is in the Stack window, unanswered");
		assertFalse(mw.bzCastOffered(knight));
		assertNotNull(mw.borrowedCastBlockReason(bolt), "and Playable Cards bars it too");

		mw.respondOnStack();
		assertTrue(mw.bzCastOffered(bolt), "Respond opens it, as for a Summon in hand");
		assertNull(mw.borrowedCastBlockReason(bolt));
		assertFalse(mw.bzCastOffered(knight), "a Forward waits for the Stack to empty, Respond or not");
		assertEquals("Wrong timing", mw.borrowedCastBlockReason(knight));
	}

	@Test
	void nothingIsCastInTheEndPhaseNotEvenAsAResponse() {
		// Rule 9.5.1.1: abilities resolve there, and both players have priority on them, but not to cast or use anything.
		for (GameState.Player turn : GameState.Player.values()) {
			MainWindow mw = inMain1(turn);
			CardData bolt = summon("Bolt"), lent = summon("Lent");
			hold(mw, bolt);
			mw.gameState.getIdentity().put(lent, true);
			mw.gameState.getP1BreakZone().add(lent);
			mw.registerBorrowedPlayable(true, lent,
					new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, false, false, false));
			mw.gameState.pushStack(opponentsAbility(mw));
			mw.respondOnStack();
			assertTrue(mw.castTimingWindowOpen(bolt), "the control: in a Main Phase, turn " + turn);
			assertTrue(mw.bzCastOffered(lent));

			while (mw.gameState.getCurrentPhase() != GameState.GamePhase.END) mw.gameState.advancePhase();
			assertFalse(mw.castTimingWindowOpen(bolt), "turn " + turn);
			assertFalse(mw.bzCastOffered(lent));
			assertEquals("Wrong timing", mw.borrowedCastBlockReason(lent));
		}
	}

	@Test
	void aLentCardSaysWhenTheCastLimitOrABanHoldsIt() {
		MainWindow mw = inMain1(GameState.Player.P1);
		CardData knight = forward("Knight", "");
		mw.gameState.getIdentity().put(knight, true);
		mw.gameState.getP1BreakZone().add(knight);
		mw.registerBorrowedPlayable(true, knight,
				new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, false, false, false));
		mw.placeCardInForwardZone(forward("Ace", "You can only cast up to 2 cards per turn."));
		assertNull(mw.borrowedCastBlockReason(knight), "the control: nothing cast yet");

		mw.p1Turn.cardsCastThisTurn = 2;
		assertEquals("Cast limit reached", mw.borrowedCastBlockReason(knight));
		assertFalse(mw.bzCastOffered(knight));

		// 28-117H Vayne bars every cast, however few came before it.
		mw.p1Turn.cardsCastThisTurn = 0;
		mw.p1Turn.cannotCastThisTurn = true;
		assertEquals("Casting blocked", mw.borrowedCastBlockReason(knight));
		assertFalse(mw.bzCastOffered(knight));
	}

	// ── Passing by itself ────────────────────────────────────────────────

	@Test
	void anEntryPassesByItselfOnlyWithNothingToRespondWith() {
		withAuto(true, () -> {
			MainWindow mw = inP2Main1();
			assertFalse(mw.p1PassesStackByItself(), "nothing on the Stack to pass on");
			mw.gameState.pushStack(opponentsAbility(mw));
			assertTrue(mw.p1PassesStackByItself(), "an empty hand and board has no response");

			mw.placeCardInForwardZone(forward("Drawer", "《Dull》: Draw 1 card."));
			mw.p1ForwardPlayedOnTurn.set(0, 0);
			assertFalse(mw.p1PassesStackByItself(), "Drawer's ability could answer it");
			assertFalse(mw.stackLetsP1Act(), "and asking has not pressed Respond");

			mw.p1ForwardStates.set(0, CardState.DULL);
			assertTrue(mw.p1PassesStackByItself(), "dulled, it cannot");
			mw.respondOnStack();
			assertFalse(mw.p1PassesStackByItself(), "a player who pressed Respond passes with OK");
		});
	}

	@Test
	void aSummonInHandHoldsTheEntryAndAForwardDoesNot() {
		withAuto(true, () -> {
			// On this player's own turn too, where a Forward could be cast with the Stack empty.
			for (GameState.Player turn : GameState.Player.values()) {
				MainWindow mw = inMain1(turn);
				hold(mw, forward("Knight", ""));
				hold(mw, forward("Filler", ""));
				mw.gameState.pushStack(opponentsAbility(mw));
				assertTrue(mw.p1PassesStackByItself(), "a Forward is no response, turn " + turn);
				hold(mw, summon("Bolt"));
				assertFalse(mw.p1PassesStackByItself(), "a Summon is, turn " + turn);
			}
		});
	}

	@Test
	void aSummonThatCannotBePaidForDoesNotHoldTheEntry() {
		withAuto(true, () -> {
			MainWindow mw = inP2Main1();
			hold(mw, summon("Bolt"));   // nothing else to pay with
			mw.gameState.pushStack(opponentsAbility(mw));
			assertTrue(mw.p1PassesStackByItself());
		});
	}

	@Test
	void waitNeverPassesByItselfAndAutoPassesOnThisPlayersOwnEntryToo() {
		withAuto(false, () -> {
			MainWindow mw = inP2Main1();
			mw.gameState.pushStack(opponentsAbility(mw));
			assertFalse(mw.p1PassesStackByItself());
		});
		withAuto(true, () -> {
			MainWindow mw = inP2Main1();
			CardData mine = forward("Mine", "《Dull》: Draw 1 card.");
			mw.gameState.getIdentity().put(mine, true);
			mw.gameState.pushStack(new StackEntry(mine, mine.actionAbilities().get(0), true));
			assertTrue(mw.p1PassesStackByItself(), "nothing to add above it");
			hold(mw, summon("Bolt"));
			hold(mw, forward("Filler", ""));
			assertFalse(mw.p1PassesStackByItself(), "a Summon could be added");
		});
	}

	private static void withAuto(boolean auto, Runnable body) {
		boolean saved = AppSettings.isAutoAdvanceMainPhases();
		AppSettings.setAutoAdvanceMainPhases(auto);
		try {
			body.run();
		} finally {
			AppSettings.setAutoAdvanceMainPhases(saved);
		}
	}

	private static void hold(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, true);
		mw.gameState.getP1Hand().add(card);
	}

	// ── Board ────────────────────────────────────────────────────────────

	private static MainWindow inP2Main1() {
		return inMain1(GameState.Player.P2);
	}

	private static MainWindow inMain1(GameState.Player turn) {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(turn);
		while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
		mw.refreshPhaseTracker();
		return mw;
	}

	/** The opponent's Forward using its ability, as it stands on the Stack for this player to answer. */
	private static StackEntry opponentsAbility(MainWindow mw) {
		CardData caster = forward("Caster", "《Dull》: Draw 1 card.");
		mw.gameState.getIdentity().put(caster, false);
		return new StackEntry(caster, caster.actionAbilities().get(0), false);
	}

	private static boolean fieldAbilityUsable(MainWindow mw) {
		return mw.autoAbilityTriggers.fieldAbilityChoices(mw.p1ForwardCards.get(0), mw.p1ForwardFrozen.get(0),
				mw.p1ForwardStates.get(0), mw.p1ForwardPlayedOnTurn.get(0), true).get(0).enabled();
	}

	private static CardData summon(String name) {
		return new CardData(null, name, "Water", 1, 0, "Summon", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
	}

	private static CardData forward(String name, String text) {
		return new CardData(null, name, "Water", 1, 5000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), "", List.of(),
				CardData.parseActionAbilities(text), List.of(), CardData.parseFieldAbilities(text, "Forward"), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}
}
