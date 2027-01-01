package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior06Test extends CardBehaviorSupport {

	// =========================================================================================
	// P2 Warp casts.  MainWindow.executeP2WarpPlay had been written but never called: the commit
	// that generalized Warp to both seats did the resolution half (counter ticking, the RFP zone
	// UI, the placed/counter-removed triggers) and left the entry half unbuilt, so P2's Warp zone
	// could never be anything but empty.  ComputerPlayer.findWarpPlan is that entry: it runs as
	// findPlayPlan's last resort, once nothing in hand can be cast outright.
	// =========================================================================================


	@Test
	void theCpuWarpsAForwardItCouldNotOtherwiseAfford() {
		// Vincent 23-060L in miniature: printed cost 7, Warp 6 for a single 《Earth》.
		MainWindow mw = new MainWindow();
		CardData vincent = makeWarpForward("Vincent", "Earth", 7, 6, List.of("Earth"));
		mw.gameState.getP2Hand().add(vincent);
		giveP2Backup(mw, 0, "Earth Backup", "Earth");

		ComputerPlayer cpu = new ComputerPlayer(mw);
		assertTrue(cpu.hasLegalHandCast(),
				"one Backup cannot raise 7 CP, but it covers the Warp cost — findPlayPlan must reach it");
		assertTrue(cpu.warpCastIfAble());

		List<GameState.WarpEntry> zone = mw.gameState.getP2WarpZone();
		assertEquals(1, zone.size(), "the card belongs in P2's Removed-From-Play zone, not on the field");
		assertEquals(vincent, zone.get(0).card);
		assertEquals(6, zone.get(0).counters);
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "the Backup paying the cost is dulled");
		assertTrue(mw.gameState.getP2Hand().isEmpty());
		assertTrue(mw.p2ForwardCards.isEmpty(), "a Warp cast does not put the Forward into play");
	}

	@Test
	void theCpuWillNotWarpWhenAnElementRequirementHasNoSource() {
		// 《Earth》《Earth》 against one Earth Backup, one Fire Backup and a Fire card in hand: four
		// CP in total, but only one of them can be Earth.  A plain CP sum would wave this through.
		MainWindow mw = new MainWindow();
		CardData teodor = makeWarpForward("Teodor", "Earth", 9, 2, List.of("Earth", "Earth"));
		mw.gameState.getP2Hand().add(teodor);
		mw.gameState.getP2Hand().add(makeForward("Fire Spare", "Fire", 2, 5000));
		giveP2Backup(mw, 0, "Earth Backup", "Earth");
		giveP2Backup(mw, 1, "Fire Backup",  "Fire");

		assertFalse(new ComputerPlayer(mw).warpCastIfAble());
		assertTrue(mw.gameState.getP2WarpZone().isEmpty());
		assertEquals(2, mw.gameState.getP2Hand().size(), "a refused plan must not spend anything");
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[1]);
	}

	@Test
	void aGenericWarpCostIsPaidByBackupsOfAnyElement() {
		// The Emperor 19-110H warps for 《2》 — no element named, so off-colour Backups pay it.
		MainWindow mw = new MainWindow();
		CardData emperor = makeWarpForward("The Emperor", "Ice", 4, 2, List.of("", ""));
		mw.gameState.getP2Hand().add(emperor);
		giveP2Backup(mw, 0, "Fire Backup",  "Fire");
		giveP2Backup(mw, 1, "Water Backup", "Water");

		assertTrue(new ComputerPlayer(mw).warpCastIfAble());
		assertEquals(1, mw.gameState.getP2WarpZone().size());
		assertEquals(CardState.DULL, mw.p2BackupStates[0]);
		assertEquals(CardState.DULL, mw.p2BackupStates[1]);
	}

	@Test
	void theCpuDiscardsForWarpCpButNeverDiscardsTheCardItIsWarping() {
		// No Backups at all, so the 《Wind》 has to come from a hand discard — worth 2 CP, of which
		// one is wasted.  The card being warped is excluded from its own payment.
		MainWindow mw = new MainWindow();
		CardData sophie = makeWarpForward("Sophie", "Wind", 4, 1, List.of("Wind"));
		CardData spare  = makeForward("Wind Spare", "Wind", 2, 5000);
		mw.gameState.getP2Hand().add(sophie);
		mw.gameState.getP2Hand().add(spare);

		assertTrue(new ComputerPlayer(mw).warpCastIfAble());
		assertEquals(sophie, mw.gameState.getP2WarpZone().get(0).card);
		assertTrue(mw.gameState.getP2BreakZone().contains(spare), "the spare paid the cost");
		assertFalse(mw.gameState.getP2BreakZone().contains(sophie));
		assertTrue(mw.gameState.getP2Hand().isEmpty());
	}

	@Test
	void aCpuWarpPaymentIsLoggedAsACastsIs() {
		// 《Wind》《Wind》《1》: the Backup and the discard both have to show, ahead of the play they paid for.
		MainWindow mw = new MainWindow();
		CardData sophie = makeWarpForward("Sophie", "Wind", 6, 1, List.of("Wind", "Wind", ""));
		mw.gameState.getP2Hand().add(sophie);
		mw.gameState.getP2Hand().add(makeForward("Wind Spare", "Wind", 2, 5000));
		giveP2Backup(mw, 0, "Fire Backup", "Fire");

		assertTrue(new ComputerPlayer(mw).warpCastIfAble());

		String log = mw.gameLogText();
		assertTrue(log.contains("[P2] Dulls Fire Backup for CP"), log);
		assertTrue(log.contains("[P2] Discards Wind Spare for CP"), log);
		assertTrue(log.indexOf("Discards Wind Spare for CP") < log.indexOf("Played \"Sophie\" via Warp"), log);
	}

	@Test
	void aPlayerWarpPaymentIsLoggedToo() {
		MainWindow mw = new MainWindow();
		CardData sophie = makeWarpForward("Sophie", "Wind", 6, 1, List.of("Wind", ""));
		CardData spare  = makeForward("Wind Spare", "Wind", 2, 5000);
		mw.gameState.getP1Hand().add(sophie);
		mw.gameState.getP1Hand().add(spare);
		mw.p1BackupCards[0]  = makeFieldAbilityCard("Fire Backup", "Fire", "Backup", "");
		mw.p1BackupStates[0] = CardState.ACTIVE;

		mw.executeWarpPlay(true, sophie, 0, List.of(1), List.of(0), Map.of(), Map.of());

		String log = mw.gameLogText();
		assertTrue(log.contains("Dulls Fire Backup for CP"), log);
		assertTrue(log.contains("Discards Wind Spare for CP"), log);
		assertFalse(log.contains("[P2]"), log);
	}

	// ---- Warp ahead of the cast (AI play choice) -------------------------------------------------
	//
	// Found in playtesting: the CPU never warped, because it tried Warp only once nothing else
	// could be cast — and with a card to discard for CP, something always could. A Character it
	// could cast is now warped instead while P1 could not force lethal next turn.

	/** A CPU hand of an 18-097R Rinoa in miniature — cost 3, Warp 2 for 《Water》 — and three Water Backups to cast her. */
	private static MainWindow cpuHoldingAWarpForward(CardData rinoa) {
		MainWindow mw = new MainWindow();
		mw.gameState.getIdentity().put(rinoa, false);
		mw.gameState.getP2Hand().add(rinoa);
		for (int s = 0; s < 3; s++) giveP2Backup(mw, s, "Water Backup " + s, "Water");
		return mw;
	}

	@Test
	void theCpuWarpsACharacterItCouldCastWhenNothingNeedsItOnTheField() {
		CardData rinoa = makeWarpForward("Rinoa", "Water", 3, 2, List.of("Water"));
		MainWindow mw = cpuHoldingAWarpForward(rinoa);

		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());

		assertEquals(1, mw.gameState.getP2WarpZone().size(), "warped for 1 rather than cast for 3");
		assertSame(rinoa, mw.gameState.getP2WarpZone().get(0).card);
		assertEquals(2, Arrays.stream(mw.p2BackupStates).filter(s -> s == CardState.ACTIVE).count(),
				"the CP the Warp saved is left for the next play");
	}

	@Test
	void theCpuCastsItOutrightWhenP1CouldOtherwiseForceLethal() {
		CardData rinoa = makeWarpForward("Rinoa", "Water", 3, 2, List.of("Water"));
		MainWindow mw = cpuHoldingAWarpForward(rinoa);
		for (int i = 0; i < 6; i++) mw.gameState.getP2DamageZone().add(makeForward("Dmg " + i, "Fire", 1, 1000));
		placeP1Forward(mw, makeForward("Rival", "Fire", 3, 7000));

		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		resolveStack(mw);

		assertTrue(mw.gameState.getP2WarpZone().isEmpty(), "at 6 damage, one unblocked attack ends the game");
		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == rinoa));
	}

	// =========================================================================================
	// The CPU and Characters on their way from Warp (playtest: 26-038H Physalis came back from Warp,
	// its trigger played the second Physalis from hand, and both went to the Break Zone as the first
	// landed). A copy of a Character on P2's field or arriving from Warp is never played, cast or
	// warped; it is the first card discarded for CP.
	// =========================================================================================

	/** 26-038H Physalis as printed. */
	private static CardData physalis() {
		return dealt("Physalis", "Ice", "Forward", 5, 8000, "Agito Cadet", "TYPE-0",
				"Warp 1 -- 《Ice》《Ice》[[br]]When a Warp Counter is removed from Physalis, you may play 1 Forward "
				+ "of cost 5 or less with Warp from your hand onto the field. This effect will trigger only if "
				+ "Physalis is removed from the game.");
	}

	/** P2's turn, the CPU seated, with {@code warped} in P2's Warp Zone on its last counter and {@code hand} in hand. */
	private static MainWindow cpuWithPhysalisReturning(CardData warped, CardData... hand) {
		MainWindow mw = new MainWindow();
		mw.opponent = new ComputerPlayer(mw);
		mw.gameState.startFirstTurn(GameState.Player.P2);
		while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
		mw.gameState.getIdentity().put(warped, false);
		mw.gameState.addToP2WarpZone(warped, 1);
		for (CardData c : hand) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
		return mw;
	}

	@Test
	void physalisBackFromWarpPlaysAnotherWarpForwardRatherThanTheSecondPhysalis() {
		CardData first = physalis(), second = physalis();
		CardData rinoa = makeWarpForward("Rinoa", "Water", 3, 2, List.of("Water"));
		MainWindow mw = cpuWithPhysalisReturning(first, second, rinoa);

		mw.processWarpCounters(false);
		resolveStack(mw);

		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == first), "Physalis landed and stayed");
		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == rinoa), "the play took Rinoa");
		assertTrue(mw.gameState.getP2Hand().stream().anyMatch(c -> c == second));
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	@Test
	void physalisBackFromWarpPlaysNothingWhenTheSecondPhysalisIsAllThereIs() {
		CardData first = physalis(), second = physalis();
		MainWindow mw = cpuWithPhysalisReturning(first, second);

		mw.processWarpCounters(false);
		resolveStack(mw);

		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == first), "Physalis landed and stayed");
		assertTrue(mw.gameState.getP2Hand().stream().anyMatch(c -> c == second));
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	@Test
	void theCpuNeitherCastsNorWarpsACopyOfACardInItsWarpZone() {
		CardData warped = makeWarpForward("Rinoa", "Water", 3, 2, List.of("Water"));
		CardData copy = makeWarpForward("Rinoa", "Water", 3, 2, List.of("Water"));
		MainWindow mw = cpuHoldingAWarpForward(copy);
		mw.gameState.addToP2WarpZone(warped, 2);

		assertFalse(new ComputerPlayer(mw).castFromHandIfAble());

		assertTrue(mw.gameState.getP2Hand().contains(copy));
		assertEquals(1, mw.gameState.getP2WarpZone().size());
		assertTrue(mw.p2ForwardCards.isEmpty());
	}

	@Test
	void theCpuDiscardsACopyOfAWarpedCardForCpBeforeACheaperCard() {
		MainWindow mw = new MainWindow();
		CardData warped = makeWarpForward("Rinoa", "Water", 3, 2, List.of("Water"));
		mw.gameState.addToP2WarpZone(warped, 2);
		CardData copy = makeWarpForward("Rinoa", "Water", 3, 2, List.of("Water"));
		CardData cheap = makeForward("Drop", "Water", 1, 1000);
		CardData target = makeForward("Target", "Water", 2, 5000);
		for (CardData c : List.of(copy, cheap, target)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}

		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());

		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == target), "Target cast for the 2 CP of one discard");
		assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c == copy), "paid with the dead Rinoa");
		assertTrue(mw.gameState.getP2Hand().stream().anyMatch(c -> c == cheap), "not the cheaper Drop");
	}

	@Test
	void p2sMonstersCountForTheUniquenessRule() {
		MainWindow mw = new MainWindow();
		CardData goblin = makeMonsterWithText("Goblin", "Fire", "");
		mw.gameState.getIdentity().put(goblin, false);
		mw.placeP2CardInMonsterZone(goblin);

		assertTrue(mw.hasUniquenessClashOnField(makeForward("Goblin", "Fire", 2, 5000), false));
	}

	@Test
	void aPlayFromHandDoesNotOfferACopyOfACharacterAlreadyOnTheField() {
		// 16-051L Cecil's "play 1 Character of cost 4 or less from your hand", a Kain on the field and a
		// second in hand: 27-017R Luneth's FAQ has such a card "cannot be played" (it would only enter
		// to take the first into the Break Zone with it), so there is nothing to play.
		MainWindow mw = new MainWindow();
		CardData kain = makeForward("Kain", "Wind", 4, 8000), second = makeForward("Kain", "Wind", 4, 8000);
		mw.gameState.getIdentity().put(kain, true);
		mw.placeCardInForwardZone(kain);
		mw.gameState.getIdentity().put(second, true);
		mw.gameState.getP1Hand().add(second);

		ActionResolver.parse("Play 1 Character of cost 4 or less from your hand onto the field.",
				makeForward("Cecil", "Dark", 5, 9000)).accept(mw.buildGameContext(true));

		assertTrue(mw.p1ForwardCards.stream().anyMatch(c -> c == kain));
		assertTrue(mw.gameState.getP1Hand().stream().anyMatch(c -> c == second));
		assertTrue(mw.gameState.getP1BreakZone().isEmpty());
		assertTrue(mw.gameLogText().contains("No eligible cards in hand to play."));
	}

	// =========================================================================================
	// Black Mage 4-079C, "《Earth》《Dull》: Choose 1 Forward. It cannot become dull by your
	// opponent's Summons or abilities this turn."  The choose half already parsed; the sentence
	// after it did not, so the ability picked a Forward and then did nothing to it.  It is the
	// chosen-target spelling of what Guy 1-097H prints about itself, and lands on the same
	// CANNOT_BE_DULLED_BY_OPP trait every dulling path already honours.
	// =========================================================================================

	private static final String BLACK_MAGE_DULL_SHIELD =
			"Choose 1 Forward. It cannot become dull by your opponent's Summons or abilities this turn.";

	@Test
	void chosenForwardGainsDullImmunityForTheTurn() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));

		Consumer<GameContext> fn = ActionResolver.parse(BLACK_MAGE_DULL_SHIELD, null);
		assertNotNull(fn, "the follow-up sentence must not be dropped");
		fn.accept(ctx);

		verify(ctx).boostTarget(t, 0, EnumSet.of(CardData.Trait.CANNOT_BE_DULLED_BY_OPP));
	}

	@Test
	void theDullImmunityFollowupIsNamedInTheDescription() {
		assertEquals("ChooseCharacter / CannotBecomeDullByOpp",
				ActionResolver.fullDescription(BLACK_MAGE_DULL_SHIELD, null));
	}

	@Test
	void aShieldedForwardCannotBeDulledByTheOpponent() {
		// The grant is only worth having if the dulling paths honour it, which they do by trait.
		MainWindow mw = new MainWindow();
		mw.placeCardInForwardZone(makeForward("Shielded", "Earth", 3, 7000));
		mw.p1ForwardTempTraits.get(0).add(CardData.Trait.CANNOT_BE_DULLED_BY_OPP);

		mw.buildGameContext(false).dullTarget(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0),
				"P2's ability must not dull a Forward carrying the immunity");
	}

	// =========================================================================================
	// Iris 12-117R, "《Wind》《Earth》: Select 1 of the 2 following actions. ... 'Iris cannot be
	// blocked by a Forward of power 9000 or more' ..."  The modal wrapper and the +2000 option
	// already worked; the second option's quoted grant had no home.  Ark Angel MR 8-045R prints
	// the same sentence permanently, so reading it was solved — what was missing was a turn-scoped
	// place to put it, and a check both seats' block rules consult.
	// =========================================================================================

	private static final String IRIS_UNBLOCKABLE_GRANT =
			"Iris gains 'Iris cannot be blocked by a Forward of power 9000 or more' until the end of the turn.";

	private static CardData iris() { return makeForward("Iris", "Wind", 4, 5000); }

	@Test
	void irisSecondModalOptionParsesAsATurnScopedBlockRestriction() {
		CardData source = iris();
		assertNotNull(ActionResolver.parse(IRIS_UNBLOCKABLE_GRANT, source));
		assertEquals("GainsQuotedFieldAbilityUntilEot",
				ActionResolver.matchedPatternName(IRIS_UNBLOCKABLE_GRANT, source));

		// Both halves of the printed modal now report a parser rather than a "?".
		String modal = "Select 1 of the 2 following actions. "
				+ "\"Iris gains +2000 power until the end of the turn.\" "
				+ "\"" + IRIS_UNBLOCKABLE_GRANT + "\"";
		assertEquals("SelectFollowingActions(1 of 2: StandaloneSelfBoost | GainsQuotedFieldAbilityUntilEot)",
				ActionResolver.fullDescription(modal, source));
	}

	@Test
	void theGrantedPowerFilterBarsBlockersAtOrAboveTheThreshold() {
		MainWindow mw = new MainWindow();
		CardData attacker = iris();
		mw.placeCardInForwardZone(attacker);

		ActionResolver.parse(IRIS_UNBLOCKABLE_GRANT, attacker).accept(mw.buildGameContext(true));

		assertTrue(mw.attackerPowerFilterExcludes(attacker, true, 9000),  "9000 is 'or more'");
		assertTrue(mw.attackerPowerFilterExcludes(attacker, true, 12000));
		assertFalse(mw.attackerPowerFilterExcludes(attacker, true, 8000), "under the threshold may block");
	}

	@Test
	void theGrantedPowerFilterIsForgottenAtEndOfTurn() {
		MainWindow mw = new MainWindow();
		CardData attacker = iris();
		mw.placeCardInForwardZone(attacker);
		ActionResolver.parse(IRIS_UNBLOCKABLE_GRANT, attacker).accept(mw.buildGameContext(true));
		assertTrue(mw.attackerPowerFilterExcludes(attacker, true, 9000));

		mw.turnPhases().runEndPhase(false, () -> { });

		assertFalse(mw.attackerPowerFilterExcludes(attacker, true, 9000),
				"an until-end-of-turn grant must not survive the turn");
	}

	@Test
	void thePrintedPowerFilterStillReadsThroughTheSameCheck() {
		// Ark Angel MR 8-045R prints it rather than granting it; one accessor answers for both.
		MainWindow mw = new MainWindow();
		CardData arkAngel = makeForwardWithText("Ark Angel MR", "Wind", 5, 8000,
				"Ark Angel MR cannot be blocked by a Forward of power 7000 or more.");

		assertTrue(mw.attackerPowerFilterExcludes(arkAngel, true, 7000));
		assertFalse(mw.attackerPowerFilterExcludes(arkAngel, true, 6000));
	}

	// =========================================================================================
	// Alhanalem 18-018R, "《Dull》, put Alhanalem into the Break Zone: During this turn, if a
	// Character enters the field by your opponent's Summons or abilities, remove it from the game
	// instead."  A replacement rather than a removal — the Character never arrives, so its
	// "enters the field" ability never fires either.  Asked from inside the place… methods, which
	// is where those triggers fire, so both halves follow from the one check.
	// =========================================================================================

	private static final String ALHANALEM_EFFECT =
			"During this turn, if a Character enters the field by your opponent's Summons or "
			+ "abilities, remove it from the game instead.";

	/** Stands an ability of {@code source}'s up as the effect currently resolving for {@code isP1}. */
	private static void asResolvingAbility(MainWindow mw, String sourceName, boolean isP1) {
		mw.currentAbilitySource     = makeForward(sourceName, "Fire", 2, 5000);
		mw.currentAbilitySourceIsP1 = isP1;
	}

	@Test
	void alhanalemArmsTheReplacementForItsControllerOnly() {
		MainWindow mw = new MainWindow();
		ActionResolver.parse(ALHANALEM_EFFECT, null).accept(mw.buildGameContext(true));

		assertTrue(mw.p1Turn.oppFieldEntryBecomesRfg, "P1 used it, so P1 holds the permission");
		assertFalse(mw.p2Turn.oppFieldEntryBecomesRfg);
	}

	@Test
	void aCharacterPlayedByTheOpponentsAbilityIsRemovedFromTheGameInstead() {
		MainWindow mw = new MainWindow();
		ActionResolver.parse(ALHANALEM_EFFECT, null).accept(mw.buildGameContext(true));

		// P2's ability now plays a Forward onto P2's field.
		CardData intruder = makeForward("Intruder", "Fire", 3, 7000);
		mw.gameState.getIdentity().put(intruder, false);   // owner decides which RFP zone takes it
		asResolvingAbility(mw, "P2 Source", false);
		mw.placeP2CardInForwardZone(intruder);

		assertTrue(mw.p2ForwardCards.isEmpty(), "it must never reach the field");
		assertTrue(mw.gameState.getP2PermanentRfp().contains(intruder));
	}

	@Test
	void theReplacementLeavesCastsAndTheControllersOwnEffectsAlone() {
		MainWindow mw = new MainWindow();
		ActionResolver.parse(ALHANALEM_EFFECT, null).accept(mw.buildGameContext(true));

		// A cast is neither a Summon nor an ability, so it arrives as normal.
		asResolvingAbility(mw, "P2 Source", false);
		mw.lastCardWasCast = true;
		mw.placeP2CardInForwardZone(makeForward("Cast Normally", "Fire", 3, 7000));
		mw.lastCardWasCast = false;
		assertEquals(1, mw.p2ForwardCards.size(), "a cast Character is untouched");

		// And so does a Character P1's own ability plays: the sentence names the opponent's.
		asResolvingAbility(mw, "P1 Source", true);
		mw.placeCardInForwardZone(makeForward("Own Effect", "Ice", 3, 7000));
		assertEquals(1, mw.p1ForwardCards.size(), "your own ability is not 'your opponent's'");
	}

	@Test
	void theReplacementIsForgottenAtEndOfTurn() {
		MainWindow mw = new MainWindow();
		ActionResolver.parse(ALHANALEM_EFFECT, null).accept(mw.buildGameContext(true));

		mw.turnPhases().runEndPhase(false, () -> { });

		assertFalse(mw.p1Turn.oppFieldEntryBecomesRfg);
		asResolvingAbility(mw, "P2 Source", false);
		mw.placeP2CardInForwardZone(makeForward("Intruder", "Fire", 3, 7000));
		assertEquals(1, mw.p2ForwardCards.size(), "next turn it arrives normally");
	}

	// =========================================================================================
	// Rinoa 18-097R, "[[s]]Angelo Cannon[[/]] 《S》, reveal 1 Forward in your hand: Choose 1
	// Forward. Deal it damage equal to the power of the Forward you revealed."
	//
	// ACTION_ABILITY_PATTERN already had a group for the reveal phrase — added so the ability
	// would match at all — but nothing read it, so the cost was dropped and the damage figure had
	// no source.  Revealing spends nothing, which is what makes it unlike every cost beside it:
	// the payment's job is to record which card was shown, not to take it.
	// =========================================================================================

	private static final String ANGELO_CANNON =
			"[[s]]Angelo Cannon[[/]] 《S》, reveal 1 Forward in your hand: Choose 1 Forward. "
			+ "Deal it damage equal to the power of the Forward you revealed.";

	private static ActionAbility angeloCannon() {
		List<ActionAbility> as = CardData.parseActionAbilities(ANGELO_CANNON);
		assertEquals(1, as.size());
		return as.get(0);
	}

	@Test
	void angeloCannonParsesItsRevealCost() {
		ActionAbility a = angeloCannon();
		assertEquals("Angelo Cannon", a.abilityName());
		assertTrue(a.isSpecial());
		assertEquals(new RevealCost(1, "Forward"), a.revealCost());
		assertEquals("Choose 1 Forward. Deal it damage equal to the power of the Forward you revealed.",
				a.effectText());
	}

	@Test
	void aRevealCostBarsTheAbilityWhenNoMatchingCardIsInHand() {
		MainWindow mw = new MainWindow();
		CardData rinoa = makeForward("Rinoa", "Water", 3, 5000);
		mw.placeCardInForwardZone(rinoa);
		ActionAbility a = angeloCannon();
		// A second copy, which the 《S》 will be discarding — present throughout, so what the
		// assertions below turn on is the reveal cost and nothing else.
		mw.gameState.getP1Hand().add(makeForward("Rinoa", "Water", 3, 5000));

		// A hand with no other Forward cannot pay it, however many other cards it holds: the
		// copy paying the 《S》 leaves the hand, so it cannot also be the one revealed.
		mw.gameState.getP1Hand().add(makeSummon("Shiva", "Ice", 2, ""));
		assertFalse(mw.canActivateAbility(a, false, CardState.ACTIVE, 0, rinoa, true));

		mw.gameState.getP1Hand().add(makeForward("Squall", "Ice", 4, 8000));
		assertTrue(mw.canActivateAbility(a, false, CardState.ACTIVE, 0, rinoa, true));
	}

	@Test
	void payingTheRevealCostKeepsTheCardAndReportsItsPower() {
		MainWindow mw = new MainWindow();
		CardData squall = makeForward("Squall", "Ice", 4, 8000);
		mw.gameState.getP1Hand().add(makeSummon("Shiva", "Ice", 2, ""));
		mw.gameState.getP1Hand().add(squall);

		// One eligible Forward, so the choice is forced and no dialog is reached.
		assertEquals(8000, mw.payRevealCost(new RevealCost(1, "Forward"), true));
		assertTrue(mw.gameState.getP1Hand().contains(squall), "a revealed card stays in hand");
		assertEquals(2, mw.gameState.getP1Hand().size());
	}

	@Test
	void theCpuRevealsItsStrongestForwardBecauseTheDamageScalesWithIt() {
		MainWindow mw = new MainWindow();
		mw.opponent = new ComputerPlayer(mw);
		mw.gameState.getP2Hand().add(makeForward("Weak", "Water", 1, 3000));
		mw.gameState.getP2Hand().add(makeForward("Strong", "Water", 7, 11000));
		mw.gameState.getP2Hand().add(makeForward("Middling", "Water", 3, 7000));

		assertEquals(11000, mw.payRevealCost(new RevealCost(1, "Forward"), false),
				"unlike a discard, revealing costs nothing — so it shows the best one");
		assertEquals(3, mw.gameState.getP2Hand().size());
	}

	@Test
	void angeloCannonDealsTheRevealedForwardsPower() {
		ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = contextChoosing(List.of(t));
		when(ctx.revealedForwardPower()).thenReturn(8000);

		ActionResolver.parse(angeloCannon().effectText(), null).accept(ctx);

		verify(ctx).damageTarget(t, 8000);
	}

	@Test
	void angeloCannonDealsNothingWhenNoPowerWasRecorded() {
		GameContext ctx = contextChoosing(
				List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
		when(ctx.revealedForwardPower()).thenReturn(0);

		ActionResolver.parse(angeloCannon().effectText(), null).accept(ctx);

		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	// =========================================================================================
	// Effect wiring — the round of cards whose selections are bounded by something other than a
	// count: Bahamut SIN 28-087H (how many modal actions you may take is bought at cast time),
	// Vincent 2-077L (a total-cost budget spent across the picks), Jecht 14-108H and Shelke
	// 16-029R (as many Stack entries as you like), plus two self-grants that outlast the turn
	// (Ramza 16-017R) or pay their own card for a compulsion (Azul 23-077H), and a check that
	// Legendary Turk 17-042R's counter restriction actually gates activation.
	// =========================================================================================

	private static final String BAHAMUT_SIN_TEXT =
			"Select up to 2 of the 2 following actions. If you selected 2 actions, the cost required "
			+ "to cast Bahamut SIN is increased by 《C》《C》."
			+ "[[br]]\"Choose 1 active Forward. Break it.\""
			+ "[[br]]\"Choose 1 Forward of cost 3 or less. Break it.\"";

	private static final String RAMZA_16_TEXT =
			"《C》: Ramza gains Haste and Ramza's power becomes 9000.[[br]]   "
			+ "《C》: Ramza gains First Strike, Brave and \"Ramza can attack twice in the same turn.\"[[br]]   "
			+ "(These effects don't end at the end of the turn.)";

	private static final String AZUL_TEXT =
			"When Azul is dealt damage, choose up to 1 Forward opponent controls. Deal it the same "
			+ "amount of damage.[[br]]   《C》: Choose 1 Forward. Until the end of the turn, it "
			+ "gains \"This Forward must attack once per turn if possible.\" and Azul gains +2000 power.";

	private static final String LEGENDARY_TURK_ABILITY_TEXT =
			"Each Forward you control with a Turks Counter on it gains +5000 power.[[br]]   "
			+ "Discard 2 cards: Choose 1 Category VII Forward you control. Place 1 Turks Counter on it.[[br]]   "
			+ "Put Legendary Turk into the Break Zone: Choose 1 Forward. Break it. "
			+ "You can only use this ability if a Turks Counter is placed on Legendary Turk.";

	private static final String VINCENT_DEATH_PENALTY_TEXT =
			"Vincent cannot be broken by opposing Summons or abilities that don't deal damage.[[br]]"
			+ "[[s]]Death Penalty[[/]] 《S》《5》《Dull》: Choose as many Forwards "
			+ "as you want with a total cost of 7 or less. Break them.";

	/** A Forward whose action abilities are parsed from {@code text}, as the ETL would parse them. */
	private static CardData makeActionAbilityForward(String name, String element, String text) {
		return new CardData(null, name, element, 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(text), List.of(),
				CardData.parseFieldAbilities(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	// --- Ramza 16-017R: traits and a quoted permission, neither ending at end of turn ---------

	@Test
	void ramzaGrantsItsTraitsAndItsSecondAttackForGood() {
		CardData ramza = makeActionAbilityForward("Ramza", "Fire", RAMZA_16_TEXT);
		ActionAbility second = abilityOf(ramza, 1);
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> effect = ActionResolver.parse(second.effectText(), ramza);
		assertNotNull(effect, "the trait-plus-quoted-permission grant has to parse");
		effect.accept(ctx);

		verify(ctx).boostSourceForwardPermanently(ramza, 0,
				EnumSet.of(CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE));
		verify(ctx).grantMaxAttacksPermanently(ramza, 2);
		// No power is named in this half of the card — the other Crystal ability is the one that
		// sets it, and granting any here would stack a phantom boost on top of that.
		verify(ctx, never()).boostSourceForward(any(), anyInt(), any());
	}

	@Test
	void ramzaIsReportedUnderItsOwnPatternName() {
		CardData ramza = makeActionAbilityForward("Ramza", "Fire", RAMZA_16_TEXT);
		String text = abilityOf(ramza, 1).effectText();
		assertEquals("SelfGainsTraitsAndQuotedPermanent",
				ActionResolver.matchedPatternName(text, ramza));
		assertEquals("SelfGainsTraitsAndQuotedPermanent",
				ActionResolver.fullDescription(text, ramza));
	}

	@Test
	void ramzaSecondAttackSurvivesOnTheBoard() {
		MainWindow mw = new MainWindow();
		CardData ramza = makeActionAbilityForward("Ramza", "Fire", RAMZA_16_TEXT);
		placeP1Forward(mw, ramza);
		assertEquals(1, mw.maxAttacksPerTurn(ramza), "printed text alone grants no second attack");

		ActionResolver.parse(abilityOf(ramza, 1).effectText(), ramza)
				.accept(mw.buildGameContext(true));

		assertEquals(2, mw.maxAttacksPerTurn(ramza), "the granted permission is read back off the board");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE), "Brave came with it");
		assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE), "so did First Strike");
	}

	// --- Azul 23-077H: a compulsion for the chosen Forward, paid for in Azul's own power ------

	@Test
	void azulCompelsTheChosenForwardAndPaysItselfPower() {
		CardData azul = makeActionAbilityForward("Azul", "Lightning", AZUL_TEXT);
		ForwardTarget chosen = fwd(false, 1);
		GameContext ctx = contextChoosing(List.of(chosen));

		ActionResolver.parse(abilityOf(azul, 0).effectText(), azul).accept(ctx);

		verify(ctx).grantMustAttackOncePerTurnUntilEndOfTurn(chosen);
		verify(ctx).boostSourceForward(azul, 2000, EnumSet.noneOf(CardData.Trait.class));
	}

	@Test
	void azulsFollowupIsNoLongerReportedAsUnhandled() {
		CardData azul = makeActionAbilityForward("Azul", "Lightning", AZUL_TEXT);
		assertEquals("ChooseCharacter / GainsQuotedEotAndSelfPowerBoost",
				ActionResolver.fullDescription(abilityOf(azul, 0).effectText(), azul));
	}

	@Test
	void azulsCompulsionBindsTheChosenForwardOnTheBoard() {
		MainWindow mw = new MainWindow();
		enterP1AttackPhase(mw);
		mw.attackSubStep = 1;   // declaration sub-step — where the compulsion is read
		CardData azul   = makeActionAbilityForward("Azul", "Lightning", AZUL_TEXT);
		CardData target = makeForward("Rude", "Lightning", 3, 7000);
		placeP1Forward(mw, azul);    // idx 0
		placeP1Forward(mw, target);  // idx 1
		mw.p1ForwardPlayedOnTurn.set(0, 0);   // not summoning-sick
		mw.p1ForwardPlayedOnTurn.set(1, 0);
		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx(), "nothing is compelled to start with");

		mw.buildGameContext(true).grantMustAttackOncePerTurnUntilEndOfTurn(fwd(true, 1));

		assertEquals(1, mw.p1ForwardCompelledToAttackIdx(), "the chosen Forward must now attack");
		// "Once per turn" — one attack settles it, unlike the turn-scoped "must attack this turn".
		mw.recordAttackDeclared(target);
		assertEquals(-1, mw.p1ForwardCompelledToAttackIdx(), "one attack satisfies the compulsion");
	}

	// --- Jecht 14-108H / Shelke 16-029R: cancel as many Stack entries as you like -------------

	@Test
	void jechtBlockCancelsAnyNumberOfEntriesAcrossEveryKind() {
		CardData jecht = makeActionAbilityForward("Jecht", "Water",
				"[[s]]Jecht Block [[/]]《S》: Choose any number of Summons, auto-abilities, "
				+ "action abilities or special abilities. Cancel their effects.");
		String text = abilityOf(jecht, 0).effectText();
		GameContext ctx = mock(GameContext.class);

		ActionResolver.parse(text, jecht).accept(ctx);

		ArgumentCaptor<Predicate<StackEntry>> filter = ArgumentCaptor.forClass(Predicate.class);
		verify(ctx).cancelAnyNumberOfAbilitiesOnStack(filter.capture(), any());
		Predicate<StackEntry> f = filter.getValue();
		CardData any = makeForward("Any", "Water", 2, 5000);
		assertTrue(f.test(new StackEntry(any, null, true)), "a Summon is in range");
		assertTrue(f.test(new StackEntry(any, null, CardData.parseAutoAbilities(
				"When Any enters the field, draw 1 card.").get(0), true, 0, false, null,
				false, false, 0, 0)), "so is an auto-ability");
		assertEquals("CancelAnyNumberAbilitiesOnStack",
				ActionResolver.matchedPatternName(text, jecht));
	}

	@Test
	void shelkesCountertekReachesAutoAbilitiesOnly() {
		String text = "Choose any number of auto-abilities. Cancel their effects.";
		Predicate<StackEntry> f = ActionResolver.cancelAnyNumberFilter(text);
		assertNotNull(f, "the single-type list is the same family");
		CardData any = makeForward("Any", "Ice", 2, 5000);
		assertFalse(f.test(new StackEntry(any, null, true)), "a Summon is out of range");
		assertTrue(f.test(new StackEntry(any, null, CardData.parseAutoAbilities(
				"When Any enters the field, draw 1 card.").get(0), true, 0, false, null,
				false, false, 0, 0)), "an auto-ability is in range");
	}

	@Test
	void aTypeListNamingSomethingTheStackNeverHoldsIsDeclined() {
		assertNull(ActionResolver.cancelAnyNumberFilter(
				"Choose any number of Forwards. Cancel their effects."),
				"Forwards are not Stack entries — the loose type group must not claim this");
	}

	@Test
	void cancelAnyNumberGatesActivationOnHavingSomethingToCancel() {
		String text = "Choose any number of auto-abilities. Cancel their effects.";
		assertNotNull(ActionResolver.stackCancelFilter(text, true),
				"an empty stack has to be able to shut this ability off");
	}

	// --- Legendary Turk 17-042R: the counter restriction on its Break Zone ability ------------

	@Test
	void legendaryTurksBreakAbilityNeedsATurksCounterOnItself() {
		CardData turk = makeActionAbilityForward("Legendary Turk", "Ice", LEGENDARY_TURK_ABILITY_TEXT);
		ActionAbility breakAbility = abilityOf(turk, 1);
		assertEquals(1, breakAbility.minCounterRequired(), "the restriction parses as a minimum of 1");
		assertEquals("Turks", breakAbility.minCounterType());

		MainWindow mw = new MainWindow();
		placeP1Forward(mw, turk);
		assertFalse(mw.canActivateAbility(breakAbility, false, CardState.ACTIVE, 0, turk, true),
				"no Turks Counter — the ability is not available");

		mw.gameState.placeCounters(turk, "Turks", 1);
		assertTrue(mw.canActivateAbility(breakAbility, false, CardState.ACTIVE, 0, turk, true),
				"one Turks Counter opens it");

		// The counter has to be on Legendary Turk itself: one sitting on another Forward, which is
		// where the card's own discard ability may well have put it, does not unlock this.
		MainWindow other = new MainWindow();
		CardData turk2  = makeActionAbilityForward("Legendary Turk", "Ice", LEGENDARY_TURK_ABILITY_TEXT);
		CardData rufus  = makeForward("Rufus", "Ice", 3, 7000);
		placeP1Forward(other, turk2);
		placeP1Forward(other, rufus);
		other.gameState.placeCounters(rufus, "Turks", 1);
		assertFalse(other.canActivateAbility(abilityOf(turk2, 1), false, CardState.ACTIVE, 0, turk2, true),
				"a counter on someone else is not a counter on Legendary Turk");
	}

	// --- Vincent 2-077L: a selection bounded by a total-cost budget ---------------------------

	@Test
	void vincentBreaksTheForwardsChosenWithinTheBudget() {
		CardData vincent = makeActionAbilityForward("Vincent", "Earth", VINCENT_DEATH_PENALTY_TEXT);
		String text = abilityOf(vincent, 0).effectText();
		ForwardTarget a = fwd(false, 0);
		ForwardTarget b = fwd(false, 2);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectForwardsWithTotalCostAtMost(anyInt())).thenReturn(new ArrayList<>(List.of(a, b)));

		ActionResolver.parse(text, vincent).accept(ctx);

		verify(ctx).selectForwardsWithTotalCostAtMost(7);
		// Highest index first, so breaking one cannot shift the row index of the other.
		InOrder order = inOrder(ctx);
		order.verify(ctx).breakTarget(b);
		order.verify(ctx).breakTarget(a);
		assertEquals("ChooseForwardsTotalCostBreak", ActionResolver.matchedPatternName(text, vincent));
	}

	@Test
	void theBudgetIsSpentInPrintedCost() {
		MainWindow mw = new MainWindow();
		CardData cheap = makeForward("Cheap", "Earth", 2, 5000);
		CardData dear  = makeForward("Dear",  "Earth", 6, 9000);
		placeP1Forward(mw, cheap);
		placeP1Forward(mw, dear);
		assertEquals(2, mw.fieldTargetCost(fwd(true, 0)));
		assertEquals(6, mw.fieldTargetCost(fwd(true, 1)));
		assertEquals(0, mw.fieldTargetCost(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP)),
				"an empty slot costs nothing");
	}

	// --- Bahamut SIN 28-087H: the second action is bought at cast time ------------------------

	@Test
	void bahamutSinPricesItsSecondActionAsAnExtraCost() {
		CardData bahamut = makeSummon("Bahamut SIN", "Lightning", 4, BAHAMUT_SIN_TEXT);
		ExtraCost ec = bahamut.extraCost();
		assertNotNull(ec, "the surcharge is offered as an optional extra cost at cast time");
		assertEquals(ExtraCost.Type.CRYSTAL, ec.type());
		assertEquals(2, ec.count(), "《C》《C》 is two Crystals");

		ActionResolver.SelectActionsSurcharge surcharge =
				ActionResolver.selectActionsSurcharge(BAHAMUT_SIN_TEXT, "Bahamut SIN");
		assertNotNull(surcharge);
		assertEquals(2, surcharge.actions());
		assertEquals(2, surcharge.crystals());
	}

	@Test
	void aSurchargeNamingAnotherCardIsNotThisCardsPriceToPay() {
		assertNull(ActionResolver.selectActionsSurcharge(BAHAMUT_SIN_TEXT, "Bahamut"),
				"the clause names the card whose cost goes up, and it is not this one");
	}

	@Test
	void bahamutSinOffersOneActionUnpaidAndBothWhenPaid() {
		CardData bahamut = makeSummon("Bahamut SIN", "Lightning", 4, BAHAMUT_SIN_TEXT);
		String effect = bahamut.summonEffect();

		GameContext unpaid = mock(GameContext.class);
		when(unpaid.wasExtraCostPaid()).thenReturn(false);
		ActionResolver.parse(effect, bahamut).accept(unpaid);
		verify(unpaid).chooseActions(eq(bahamut), anyList(), eq(1), eq(true));

		GameContext paid = mock(GameContext.class);
		when(paid.wasExtraCostPaid()).thenReturn(true);
		ActionResolver.parse(effect, bahamut).accept(paid);
		// Exactly two, not "up to" two: the Crystals were spent on taking both.
		verify(paid).chooseActions(eq(bahamut), anyList(), eq(2), eq(false));
	}

	@Test
	void bahamutSinStillOffersItsTwoPrintedActions() {
		CardData bahamut = makeSummon("Bahamut SIN", "Lightning", 4, BAHAMUT_SIN_TEXT);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(bahamut.summonEffect(), bahamut).accept(ctx);

		ArgumentCaptor<List<String>> actions = ArgumentCaptor.forClass(List.class);
		verify(ctx).chooseActions(any(), actions.capture(), anyInt(), anyBoolean());
		assertEquals(List.of("Choose 1 active Forward. Break it.",
				"Choose 1 Forward of cost 3 or less. Break it."), actions.getValue(),
				"the surcharge sentence is a rider, not one of the options");
	}

	// =========================================================================================
	// Kefka 15-071H: "Divide all the Forwards opponent controls into 3 groups (You can make a
	// group of 0 Forwards). Your opponent selects 1 group among them. Put all the Forwards of the
	// other groups into the Break Zone."
	//
	// One effect, two deciders, in that order — so the tests come in three parts: that the whole
	// text is claimed as one thing rather than split into sentences, that each seat's answer is
	// the one the rules want, and that the removal takes the right cards off the row.
	// =========================================================================================

	private static final String KEFKA_15_TEXT =
			"[[ex]]EX BURST[[/]] When Kefka enters the field, gain 《C》.[[br]]   "
			+ "《C》《C》《C》: Divide all the Forwards opponent controls into 3 groups "
			+ "(You can make a group of 0 Forwards). Your opponent selects 1 group among them. "
			+ "Put all the Forwards of the other groups into the Break Zone.";

	private static CardData makeKefka() {
		return new CardData(null, "Kefka", "Earth", 4, 8000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(KEFKA_15_TEXT), CardData.parseAutoAbilities(KEFKA_15_TEXT),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, KEFKA_15_TEXT);
	}

	private static String kefkaDivideText() {
		return makeKefka().actionAbilities().get(0).effectText();
	}

	@Test
	void kefkaResolvesAsOneDivisionRatherThanThreeSentences() {
		CardData kefka = makeKefka();
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> effect = ActionResolver.parse(kefkaDivideText(), kefka);
		assertNotNull(effect, "the three-sentence ability has to parse as a whole");
		effect.accept(ctx);

		verify(ctx).divideOpponentForwardsIntoGroups(3);
		verify(ctx).logEntry(anyString());
		// Nothing else at all: the sentence splitter used to reach the last sentence on its own and
		// clear the board, which is the failure this ability is one bad ordering away from.
		verifyNoMoreInteractions(ctx);
	}

	@Test
	void kefkaIsReportedUnderItsOwnPatternName() {
		CardData kefka = makeKefka();
		assertEquals("DivideOppForwardsIntoGroups",
				ActionResolver.matchedPatternName(kefkaDivideText(), kefka));
		assertEquals("DivideOppForwardsIntoGroups",
				ActionResolver.fullDescription(kefkaDivideText(), kefka));
	}

	@Test
	void aDivisionIntoOneGroupIsNotADivision() {
		assertNull(ActionResolverBreak.tryParseDivideOppForwardsIntoGroups(
				"Divide all the Forwards opponent controls into 1 group. "
				+ "Your opponent selects 1 group among them. "
				+ "Put all the Forwards of the other groups into the Break Zone."),
				"one group leaves nothing to choose between and nothing to break");
	}

	// --- The two answers ---------------------------------------------------------------------

	@Test
	void theAiSplitsTheRowSoNoGroupIsWorthKeeping() {
		MainWindow mw = new MainWindow();
		List<CardData> row = List.of(
				makeForward("Big",    "Earth", 5, 9000),
				makeForward("Large",  "Earth", 4, 8000),
				makeForward("Medium", "Earth", 3, 7000),
				makeForward("Small",  "Earth", 1, 2000));

		// The AI seat: chooserIsP1 is false, so decide() takes the CPU branch and no dialog opens.
		List<Integer> assignment = mw.divideForwardsIntoGroups(false, row, 3);

		assertEquals(row.size(), assignment.size(), "one group number per Forward");
		assertTrue(assignment.stream().allMatch(g -> g >= 0 && g < 3), "every group is in range");
		assertNotEquals(assignment.get(0), assignment.get(1),
				"the two biggest Forwards are kept apart — that is the whole point of balancing");
		// Dealt strongest first into 3 groups, the fourth card joins the strongest one again.
		assertEquals(assignment.get(0), assignment.get(3));
	}

	@Test
	void theAiKeepsTheGroupWorthMost() {
		MainWindow mw = new MainWindow();
		List<CardData> row = List.of(
				makeForward("Weak",   "Earth", 1, 2000),
				makeForward("Strong", "Earth", 5, 9000),
				makeForward("Middle", "Earth", 3, 5000));
		// group 0 = Weak (2000), group 1 = Strong (9000), group 2 = Middle (5000)
		assertEquals(1, mw.selectGroupToKeep(false, row, List.of(0, 1, 2), 3));
	}

	@Test
	void theAiWouldRatherKeepOneBigForwardThanTwoSmallOnes() {
		MainWindow mw = new MainWindow();
		List<CardData> row = List.of(
				makeForward("Small A", "Earth", 1, 2000),
				makeForward("Small B", "Earth", 1, 2000),
				makeForward("Huge",    "Earth", 7, 9000));
		assertEquals(1, mw.selectGroupToKeep(false, row, List.of(0, 0, 1), 2),
				"9000 in one card beats 4000 spread over two");
	}

	@Test
	void anEmptyGroupIsStillAGroupTheAiCanBeOffered() {
		MainWindow mw = new MainWindow();
		List<CardData> row = List.of(makeForward("Only", "Earth", 3, 7000));
		// Everything in group 2; groups 0 and 1 are empty and must not be picked over it.
		assertEquals(2, mw.selectGroupToKeep(false, row, List.of(2), 3));
	}

	// --- The removal -------------------------------------------------------------------------

	@Test
	void everyGroupButTheKeptOneIsPutIntoTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData a = makeForward("A", "Earth", 2, 5000);
		CardData b = makeForward("B", "Earth", 3, 6000);
		CardData c = makeForward("C", "Earth", 4, 7000);
		CardData d = makeForward("D", "Earth", 5, 8000);
		placeP2Forward(mw, a);   // P2 idx 0
		placeP2Forward(mw, b);   // P2 idx 1
		placeP2Forward(mw, c);   // P2 idx 2
		placeP2Forward(mw, d);   // P2 idx 3

		// P1 controls Kefka, so the row being divided is P2's and group 1 is the one kept.
		mw.putUnkeptForwardGroupsIntoBreakZone(
				mw.buildGameContext(true), false, List.of(0, 1, 1, 2), 3, 1);

		assertEquals(List.of(b, c), mw.p2ForwardCards, "only the kept group is still on the row");
		assertTrue(mw.gameState.getP2BreakZone().contains(a), "A left with its group");
		assertTrue(mw.gameState.getP2BreakZone().contains(d), "so did D");
		assertFalse(mw.gameState.getP2BreakZone().contains(b), "B was kept");
	}

	@Test
	void keepingAnEmptyGroupClearsTheRow() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("A", "Earth", 2, 5000));
		placeP2Forward(mw, makeForward("B", "Earth", 3, 6000));

		// Both Forwards in group 0; the player keeps group 2, which holds nothing.
		mw.putUnkeptForwardGroupsIntoBreakZone(
				mw.buildGameContext(true), false, List.of(0, 0), 3, 2);

		assertTrue(mw.p2ForwardCards.isEmpty(), "keeping the empty group loses everything");
		assertEquals(2, mw.gameState.getP2BreakZone().size());
	}

	@Test
	void anAssignmentThatDoesNotMatchTheRowIsIgnored() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("A", "Earth", 2, 5000));
		placeP2Forward(mw, makeForward("B", "Earth", 3, 6000));

		// Three group numbers for a row of two — only a client that disagrees about the board
		// sends this, and acting on part of it would widen the gap rather than close it.
		mw.putUnkeptForwardGroupsIntoBreakZone(
				mw.buildGameContext(true), false, List.of(0, 1, 2), 3, 0);

		assertEquals(2, mw.p2ForwardCards.size(), "the board is left exactly as it was");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	@Test
	void aHalfFinishedDivisionRemovesNothing() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("A", "Earth", 2, 5000));
		placeP2Forward(mw, makeForward("B", "Earth", 3, 6000));

		// What the divide dialog hands back for a card still sitting in the holding row. It
		// belongs to no group, so it would read as "not the group being kept" and be broken.
		mw.putUnkeptForwardGroupsIntoBreakZone(
				mw.buildGameContext(true), false, java.util.Arrays.asList(0, -1), 3, 0);

		assertEquals(2, mw.p2ForwardCards.size(), "an unfinished division takes nothing");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	@Test
	void whatCountsAsADivisionOfTheRow() {
		assertTrue(MainWindow.isGroupAssignment(List.of(0, 2, 1), 3, 3), "one group per Forward");
		assertTrue(MainWindow.isGroupAssignment(List.of(0, 0, 0), 3, 3),
				"every Forward in one group leaves the other two empty, which the card allows");
		assertFalse(MainWindow.isGroupAssignment(List.of(0, 1), 3, 3), "too few group numbers");
		assertFalse(MainWindow.isGroupAssignment(List.of(0, 1, 2, 0), 3, 3), "too many");
		assertFalse(MainWindow.isGroupAssignment(java.util.Arrays.asList(0, -1, 1), 3, 3),
				"a Forward left unplaced is not in a group");
		assertFalse(MainWindow.isGroupAssignment(List.of(0, 1, 3), 3, 3), "there is no group 4");
	}

	// =========================================================================================
	// Aemo 23-022R: "《Dull》, put Aemo into the Break Zone: Your opponent removes all their hand
	// from the game face down. Your opponent can look at these removed cards at any time. At the
	// end of the turn, your opponent adds them back to their hand. You can only use this ability
	// during your turn."
	//
	// A loan rather than a removal: the hand leaves and comes back intact, so what the card buys
	// is a turn in which the opponent has no hand to spend. The tests come in three parts -- that
	// the three sentences are claimed as one effect rather than split, that the cards go to and
	// come back from the right zone, and that "face down" is enforced against the player who is
	// not allowed to look.
	// =========================================================================================

	private static final String AEMO_23_TEXT =
			"《Dull》, put Aemo into the Break Zone: Your opponent removes all their hand from the "
			+ "game face down. Your opponent can look at these removed cards at any time. At the "
			+ "end of the turn, your opponent adds them back to their hand. You can only use this "
			+ "ability during your turn.";

	private static CardData makeAemo() {
		return new CardData(null, "Aemo", "Ice", 2, 0, "Backup", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				CardData.parseActionAbilities(AEMO_23_TEXT), CardData.parseAutoAbilities(AEMO_23_TEXT),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, AEMO_23_TEXT);
	}

	private static ActionAbility aemoAbility() {
		return makeAemo().actionAbilities().get(0);
	}

	@Test
	void aemoResolvesAsOneLoanRatherThanThreeSentences() {
		CardData aemo = makeAemo();
		GameContext ctx = mock(GameContext.class);

		Consumer<GameContext> effect = ActionResolver.parse(aemoAbility().effectText(), aemo);
		assertNotNull(effect, "the three-sentence ability has to parse as a whole");
		effect.accept(ctx);

		verify(ctx).opponentRemovesHandFaceDownUntilEndOfTurn();
		verify(ctx).logEntry(anyString());
		// Nothing else: the sentence splitter reaches "your opponent adds them back to their hand"
		// on its own, which is a return of cards that were never taken.
		verifyNoMoreInteractions(ctx);
	}

	@Test
	void aemoIsReportedUnderItsOwnPatternName() {
		CardData aemo = makeAemo();
		assertEquals("OppRfgWholeHandFaceDown",
				ActionResolver.matchedPatternName(aemoAbility().effectText(), aemo));
		assertEquals("OppRfgWholeHandFaceDown",
				ActionResolver.fullDescription(aemoAbility().effectText(), aemo));
	}

	@Test
	void aemoCarriesItsTimingAsAFlagRatherThanAnEffect() {
		ActionAbility a = aemoAbility();
		assertTrue(a.yourTurnOnly(), "the ability is gated to its controller's turn at activation");
		assertTrue(a.requiresDull(), "the Dull symbol is part of the cost");
		assertFalse(a.breakZoneCosts().isEmpty(), "so is putting Aemo into the Break Zone");
	}

	@Test
	void aemoNeedsTheSentenceThatSaysWhoMayLook() {
		// Without it the removal is an ordinary face-down one and this parser must not claim it --
		// the pattern is what distinguishes Aemo from a card that has not been printed.
		assertNull(ActionResolverHand.tryParseOppRfgWholeHandFaceDown(
				"Your opponent removes all their hand from the game face down. "
				+ "At the end of the turn, your opponent adds them back to their hand."),
				"two of the three sentences are not this ability");
	}

	// --- Where the cards go, and when they come back -----------------------------------------

	@Test
	void aemoTakesTheWholeHandIntoTheOpponentsRfgZone() {
		MainWindow mw = new MainWindow();
		List<CardData> held = fillP2Hand(mw, 3);

		mw.buildGameContext(true).opponentRemovesHandFaceDownUntilEndOfTurn();

		assertTrue(mw.gameState.getP2Hand().isEmpty(), "the whole hand leaves");
		assertEquals(held, mw.gameState.getP2PermanentRfp(),
				"and lands in its owner's removed-from-game zone, in order");
		assertTrue(mw.gameState.getP1PermanentRfp().isEmpty(),
				"the ability user's own zone is not touched");
		for (CardData c : held)
			assertTrue(mw.gameState.isFaceDownInRfp(c), c.name() + " is face down");
	}

	@Test
	void aemoGivesTheHandBackAtTheEndOfTheTurn() {
		MainWindow mw = new MainWindow();
		List<CardData> held = fillP2Hand(mw, 3);

		mw.buildGameContext(true).opponentRemovesHandFaceDownUntilEndOfTurn();
		mw.fireEndOfTurnEffects(true);

		assertEquals(held, mw.gameState.getP2Hand(), "the hand comes back intact");
		assertTrue(mw.gameState.getP2PermanentRfp().isEmpty(), "and the RFG zone is empty again");
		for (CardData c : held)
			assertFalse(mw.gameState.isFaceDownInRfp(c),
					"leaving the zone ends the card's face-down stay in it");
	}

	@Test
	void aemoReturnsOnlyWhatIsStillRemoved() {
		MainWindow mw = new MainWindow();
		List<CardData> held = fillP2Hand(mw, 3);

		mw.buildGameContext(true).opponentRemovesHandFaceDownUntilEndOfTurn();
		// Something else claims one of the removed cards before the turn ends.
		assertTrue(mw.gameState.removeFromPermanentRfp(held.get(1)));

		mw.fireEndOfTurnEffects(true);

		assertEquals(List.of(held.get(0), held.get(2)), mw.gameState.getP2Hand(),
				"a card that left the zone in the meantime is not handed back a second time");
	}

	@Test
	void aemoAgainstAnEmptyHandDoesNothingAtAll() {
		MainWindow mw = new MainWindow();

		mw.buildGameContext(true).opponentRemovesHandFaceDownUntilEndOfTurn();
		mw.fireEndOfTurnEffects(true);

		assertTrue(mw.gameState.getP2PermanentRfp().isEmpty());
		assertTrue(mw.gameState.getP2Hand().isEmpty(),
				"no return is scheduled, so nothing appears out of an empty removal");
	}

	// --- Face down, and to whom --------------------------------------------------------------

	@Test
	void theAbilityUserMayNotLookAtWhatTheyRemoved() {
		MainWindow mw = new MainWindow();
		List<CardData> held = fillP2Hand(mw, 2);

		mw.buildGameContext(true).opponentRemovesHandFaceDownUntilEndOfTurn();

		for (CardData c : held) {
			assertTrue(mw.isFaceDownToLocalSeat(c, false),
					"hidden in the opponent's zone, the one this screen's player may not look at");
			assertFalse(mw.isFaceDownToLocalSeat(c, true),
					"the owner may look at these removed cards at any time");
		}
	}

	@Test
	void anOrdinaryRemovalIsStillShownFaceUp() {
		MainWindow mw = new MainWindow();
		CardData c = makeForward("Plain", "Ice", 2, 5000);
		mw.gameState.getIdentity().put(c, false);
		mw.gameState.addToPermanentRfp(c);

		assertFalse(mw.gameState.isFaceDownInRfp(c));
		assertFalse(mw.isFaceDownToLocalSeat(c, false),
				"removal from the game is public unless the effect says face down");
	}

	@Test
	void aemoUsedByTheOpponentHidesNothingFromItsOwner() {
		MainWindow mw = new MainWindow();
		CardData mine = makeForward("Mine", "Ice", 2, 5000);
		mw.gameState.getIdentity().put(mine, true);
		mw.gameState.getP1Hand().add(mine);

		// P2 activates, so P1's hand is the one removed -- and P1 is the player at this screen.
		mw.buildGameContext(false).opponentRemovesHandFaceDownUntilEndOfTurn();

		assertEquals(List.of(mine), mw.gameState.getP1PermanentRfp());
		assertTrue(mw.gameState.isFaceDownInRfp(mine), "face down to the player who removed it");
		assertFalse(mw.isFaceDownToLocalSeat(mine, true),
				"but its owner is the one looking, and the card is theirs to look at");
	}

	@Test
	void aCardRemovedAgainAfterComingBackStartsFaceUp() {
		MainWindow mw = new MainWindow();
		List<CardData> held = fillP2Hand(mw, 1);
		CardData c = held.get(0);

		mw.buildGameContext(true).opponentRemovesHandFaceDownUntilEndOfTurn();
		mw.fireEndOfTurnEffects(true);
		mw.gameState.addToPermanentRfp(c);

		assertFalse(mw.gameState.isFaceDownInRfp(c),
				"face down belongs to one stay in the zone, not to the card");
	}

	// =========================================================================================
	// Casting a Summon into an empty board, and saying so in the log.
	//
	// P2 cast Ifrit 1-004C ("Choose 1 Forward. Deal it 4000 damage.") turn after turn with no
	// Forward anywhere to hit: the CP went, the card went to the Break Zone, nothing happened.
	// Nothing in the AI's plan asked whether the effect had anywhere to land.
	//
	// The check has to be one-sided. A Summon that also does something untargeted — "Draw 1
	// card", "All the Fire Forwards you control gain +2000 power" — is still worth casting into
	// an empty board, and about a third of the Summons opening with a mandatory choice are of
	// that kind. Declining to cast one of those is a worse mistake than the bug being fixed, so
	// anything this cannot read confidently stays castable.
	//
	// The same log line carried "EX BURST" into an ordinary cast, which is a property of the
	// card rather than a description of what is resolving.
	// =========================================================================================

	/** The reported card: its whole effect is the chosen Forward. */
	private static final String IFRIT_1_004C = "[[ex]]EX BURST[[/]] Choose 1 Forward. Deal it 4000 damage.";

	private static ActionResolver.SummonTargetNeed needFor(String text) {
		return ActionResolver.summonTargetRequirement(text);
	}

	@Test
	void aSummonThatIsOnlyItsTargetNeedsOne() {
		ActionResolver.SummonTargetNeed need = needFor(IFRIT_1_004C);
		assertNotNull(need, "with no Forward to choose, casting Ifrit does nothing at all");
		assertTrue(need.forwards(), "a Forward is what would answer the choice");
		assertFalse(need.backups(),  "and a Backup would not");
		assertFalse(need.monsters(), "nor a Monster");
		assertFalse(need.ownOnly(), "the choice names either player's Forwards");
		assertFalse(need.oppOnly());
	}

	@Test
	void aSummonThatAlsoDoesSomethingUntargetedIsStillWorthCasting() {
		assertNull(needFor("Choose 1 Forward. Deal it 3000 damage. Draw 1 card."),
				"the draw happens whether or not there was a Forward");
		assertNull(needFor("Choose 1 Forward. Deal it 8000 damage. "
				+ "All the Fire Forwards you control gain +2000 power until the end of the turn."),
				"so does the power grant");
	}

	@Test
	void chooseUpToIsAlreadySatisfiedByChoosingNothing() {
		assertNull(needFor("Choose up to 2 Forwards opponent controls. Deal them 10000 damage."),
				"choosing none is a legal choice, so an empty board is not a wasted cast");
	}

	@Test
	void aChoiceOutsideTheFieldIsNotAnsweredByWhatIsOnIt() {
		assertNull(needFor("Choose 1 Forward in your Break Zone. Return it to your hand."),
				"the Break Zone is not the board, and this check cannot speak to it");
		assertNull(needFor("Choose 1 auto-ability. Cancel its effect."),
				"an auto-ability is not a Character");
	}

	@Test
	void theSideTheChoiceNamesIsCarried() {
		ActionResolver.SummonTargetNeed own = needFor("Choose 1 Forward you control. Dull it. "
				+ "It cannot be broken this turn.");
		assertNotNull(own);
		assertTrue(own.ownOnly(),  "only the caster's own Forwards answer this one");
		assertFalse(own.oppOnly());

		ActionResolver.SummonTargetNeed opp = needFor("Choose 1 Forward opponent controls. Break it.");
		assertNotNull(opp);
		assertTrue(opp.oppOnly());
		assertFalse(opp.ownOnly());
	}

	@Test
	void aCharacterChoiceIsAnsweredByAnyOfTheThree() {
		ActionResolver.SummonTargetNeed need = needFor("Choose 1 Character. Break it.");
		assertNotNull(need);
		assertTrue(need.forwards() && need.backups() && need.monsters(),
				"\"Character\" covers Forwards, Backups and Monsters alike");
	}

	// --- What the log says ---------------------------------------------------------------

	@Test
	void theExBurstMarkerIsNotPartOfTheEffect() {
		String effect = "Choose 1 Forward. Deal it 4000 damage.";
		assertEquals(effect, ActionResolver.stripExBurstPrefix("EX BURST " + effect),
				"the bare form summonEffect() leaves behind once it has taken the opening tag");
		assertEquals(effect, ActionResolver.stripExBurstPrefix("[[ex]]EX BURST[[/]] " + effect));
		assertEquals(effect, ActionResolver.stripExBurstPrefix("[[ex]]EX BURST[[/]]" + effect));
		assertEquals(effect, ActionResolver.stripExBurstPrefix("[[ex]]EX BURST [[/]]" + effect),
				"2-002C and 4-003C put the space inside the tag");
	}

	@Test
	void textWithoutTheMarkerIsLeftAlone() {
		String plain = "Choose 1 Forward. Deal it 8000 damage.";
		assertEquals(plain, ActionResolver.stripExBurstPrefix(plain));
		String mentions = "Choose 1 Forward. If Ifrit results from an EX Burst, deal it 8000 damage instead.";
		assertEquals(mentions, ActionResolver.stripExBurstPrefix(mentions),
				"7-005C talks about EX Bursts in its effect; only a leading marker is a marker");
	}

	// =========================================================================================
	// Effect wiring — the six Summons that read back how their own cast was paid for.
	//
	// "Choose 1 Forward. Break it. If the cost to cast Shiva was paid with CP of 3 or more
	// different Elements, your opponent discards 1 card from their hand." The condition is the
	// last sentence, so every parser ahead of it matched the base under find(), claimed the whole
	// ability and threw the condition away. What each card did before:
	//
	//   Shiva 16-028C     the opponent discarded whatever the payment had been
	//   Cactuar 16-074C   Cactuar always dealt its caster the point of damage
	//   Bahamut 16-016C   always 9000; the "12000 instead" never applied
	//   Ixion 16-086C     the board-wide half was dropped entirely
	//   Leviathan 16-125C the same
	//   Chocobo Chick     the same
	//
	// The counter itself already existed — MainWindow records the distinct Elements of every cast
	// payment for the Character form of this condition, which arrives as a trigger prefix and is
	// tested by AutoAbilityTriggers. A Summon has no trigger to hang a flag on, so the gate reads
	// the same counter off the GameContext at resolution time.
	//
	// Two of the tails put "also" between subject and verb — "all the Forwards you control also
	// gain +2000 power" — where parse()'s leading-"also" strip cannot reach it, and the clause
	// parsed as nothing at all.
	// =========================================================================================

	private static final String BAHAMUT_16_016C =
			"Choose 1 Forward. Deal it 9000 damage. If the cost to cast Bahamut was paid with "
			+ "CP of 3 or more different Elements, deal it 12000 damage instead.";
	private static final String SHIVA_16_028C =
			"Choose 1 dull Forward. Break it. If the cost to cast Shiva was paid with "
			+ "CP of 3 or more different Elements, your opponent discards 1 card from their hand.";
	private static final String CACTUAR_16_074C =
			"Choose 1 Forward. Break it. If the cost to cast Cactuar was paid with "
			+ "CP of 2 or less different Elements, Cactuar deals you 1 point of damage.";
	private static final String IXION_16_086C =
			"Choose 1 Forward. It loses 8000 power until the end of the turn. If the cost to cast "
			+ "Ixion was paid with CP of 3 or more different Elements, all the Forwards opponent "
			+ "controls also lose 2000 power until the end of the turn.";
	private static final String LEVIATHAN_16_125C =
			"Choose 1 Forward of cost 5 or less. Put it at the top or bottom of its owner's deck. "
			+ "If the cost to cast Leviathan was paid with CP of 3 or more different Elements, "
			+ "also draw 1 card, then discard 1 card from your hand.";
	private static final String CHOCOBO_CHICK_16_046C =
			"Activate all the Backups you control. Draw 1 card. If the cost to cast "
			+ "Chocobo Chick (VII) was paid with CP of 3 or more different Elements, all the "
			+ "Forwards you control also gain +2000 power until the end of the turn.";

	/**
	 * Resolves a cast-payment Summon against a mock that reports {@code distinctElements} paid,
	 * with {@code chosen} answering any choice the base half makes.
	 */
	private static GameContext resolveCastPaymentSummon(
			String name, String text, int distinctElements, ForwardTarget chosen) {
		CardData summon = makeSummon(name, "Fire", 4, text);
		Consumer<GameContext> fn = ActionResolver.parse(text, summon);
		assertNotNull(fn, name + "'s cast-payment gate should parse");
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of(chosen));
		when(ctx.castPaymentDistinctElements()).thenReturn(distinctElements);
		// Leviathan's base half moves the chosen card, so it reads the card behind the target.
		when(ctx.p1Forward(anyInt())).thenReturn(makeForward("Chosen", "Fire", 3, 5000));
		when(ctx.p2Forward(anyInt())).thenReturn(makeForward("Chosen", "Fire", 3, 5000));
		fn.accept(ctx);
		return ctx;
	}

	private static ForwardTarget anOpponentForward() {
		return new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
	}

	@Test
	void bahamutDealsNineThousandWhenThePaymentWasTooNarrow() {
		ForwardTarget t = anOpponentForward();
		GameContext ctx = resolveCastPaymentSummon("Bahamut", BAHAMUT_16_016C, 2, t);
		verify(ctx).damageTarget(t, 9000);
		verify(ctx, never()).damageTarget(t, 12000);
	}

	@Test
	void bahamutDealsTwelveThousandInsteadOnThreeElements() {
		ForwardTarget t = anOpponentForward();
		GameContext ctx = resolveCastPaymentSummon("Bahamut", BAHAMUT_16_016C, 3, t);
		verify(ctx).damageTarget(t, 12000);
		verify(ctx, never()).damageTarget(t, 9000);
	}

	@Test
	void bahamutStillChoosesOnlyOnceOnTheUpgradedBranch() {
		ForwardTarget t = anOpponentForward();
		GameContext ctx = resolveCastPaymentSummon("Bahamut", BAHAMUT_16_016C, 3, t);
		// "Deal it 12000 damage instead" replaces the base's last sentence, not its choice: the
		// alternative's "it" is the Forward the base picked, so the choose clause has to survive
		// into the replacement — and run exactly once.
		verify(ctx, times(1)).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void shivaBreaksRegardlessButOnlyMakesThemDiscardOnThreeElements() {
		ForwardTarget t = anOpponentForward();
		verify(resolveCastPaymentSummon("Shiva", SHIVA_16_028C, 3, t)).forceOpponentDiscard(1);
		GameContext narrow = resolveCastPaymentSummon("Shiva", SHIVA_16_028C, 2, t);
		verify(narrow).breakTarget(t);
		verify(narrow, never()).forceOpponentDiscard(anyInt());
	}

	@Test
	void cactuarPunishesTheNarrowPaymentRatherThanTheBroadOne() {
		ForwardTarget t = anOpponentForward();
		// The only "or less" printing in the family: the condition fires on a cheap payment.
		verify(resolveCastPaymentSummon("Cactuar", CACTUAR_16_074C, 2, t)).dealDamageToSelf(1);
		verify(resolveCastPaymentSummon("Cactuar", CACTUAR_16_074C, 3, t), never())
				.dealDamageToSelf(anyInt());
	}

	@Test
	void ixionAddsTheBoardWideDropOnThreeElements() {
		ForwardTarget t = anOpponentForward();
		GameContext ctx = resolveCastPaymentSummon("Ixion", IXION_16_086C, 3, t);
		verify(ctx).reduceTarget(eq(t), eq(8000), any());
		// "all the Forwards opponent controls also lose 2000 power" — the "also" sits between
		// subject and verb, which is where the clause used to stop parsing.
		verify(ctx).applyMassFieldPowerBoost(-2000, true, false, true, false, null, -1, null, null, null,
				EnumSet.noneOf(CardData.Trait.class));
	}

	@Test
	void ixionIsJustTheSingleTargetOnANarrowPayment() {
		ForwardTarget t = anOpponentForward();
		GameContext ctx = resolveCastPaymentSummon("Ixion", IXION_16_086C, 2, t);
		verify(ctx).reduceTarget(eq(t), eq(8000), any());
		verify(ctx, never()).applyMassFieldPowerBoost(anyInt(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyBoolean(), any(), anyInt(), any(), any(), any());
	}

	@Test
	void leviathanDrawsAndDiscardsOnlyOnThreeElements() {
		ForwardTarget t = anOpponentForward();
		verify(resolveCastPaymentSummon("Leviathan", LEVIATHAN_16_125C, 3, t)).drawCards(1);
		verify(resolveCastPaymentSummon("Leviathan", LEVIATHAN_16_125C, 2, t), never())
				.drawCards(anyInt());
	}

	@Test
	void chocoboChickBoostsTheBoardOnlyOnThreeElements() {
		ForwardTarget t = anOpponentForward();
		// The unconditional draw belongs to the base half and lands either way.
		verify(resolveCastPaymentSummon("Chocobo Chick (VII)", CHOCOBO_CHICK_16_046C, 2, t)).drawCards(1);
		verify(resolveCastPaymentSummon("Chocobo Chick (VII)", CHOCOBO_CHICK_16_046C, 3, t))
				.applyMassFieldPowerBoost(2000, true, false, false, true, null, -1, null, null, null,
						EnumSet.noneOf(CardData.Trait.class));
		verify(resolveCastPaymentSummon("Chocobo Chick (VII)", CHOCOBO_CHICK_16_046C, 2, t), never())
				.applyMassFieldPowerBoost(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
						anyBoolean(), any(), anyInt(), any(), any(), any(), any());
	}

	@Test
	void theCastPaymentGateIsReportedRatherThanTheBaseHalf() {
		CardData shiva = makeSummon("Shiva", "Ice", 4, SHIVA_16_028C);
		assertEquals("CastPaymentElementsGate",
				ActionResolver.matchedPatternName(SHIVA_16_028C, shiva),
				"naming the base half is what hid the dropped condition");
		assertEquals("ChooseCharacter / Break + IfCastPaidElements(3+: OpponentDiscard)",
				ActionResolver.fullDescription(SHIVA_16_028C, shiva));
	}

	// =========================================================================================
	// Effect wiring — Palom 3-016H's Meteor, the one ability that hands each pick its own amount.
	//
	// "Choose up to 3 Forwards opponent controls. Deal 1 of them 6000 damage, 1 of them 4000
	// damage, and 1 of them 2000 damage." The Choose chain claimed it — one dialog, an unordered
	// set of targets, and a followup chain with no branch for this wording — so it reached the
	// "followup not yet implemented" fallback: it logged, chose nothing and dealt nothing.
	//
	// A single multi-select cannot express it even once a followup branch exists, because nothing
	// in the returned set says which Forward takes which amount; the mapping would fall to
	// selection order, which the board dialog neither shows nor lets the player control. So the
	// selection is one prompt per amount, each labelled with the damage it carries and each blind
	// to the Forwards the earlier prompts took.
	//
	// Every pick is made before any damage lands. Applying damage between prompts would let the
	// first break shift the slot index a later pick was recorded at — the same hazard
	// sortedByIdxDesc exists for, and the reason the picks come back as a batch.
	// =========================================================================================

	private static final String PALOM_METEOR_TEXT =
			"[[s]]Meteor[[/]] 《S》《Fire》《Fire》《Fire》: Choose up to 3 Forwards opponent controls. "
			+ "Deal 1 of them 6000 damage, 1 of them 4000 damage, and 1 of them 2000 damage.";

	/** Palom's Meteor effect text, taken through the same ability split the engine uses. */
	private static String palomMeteorEffect() {
		CardData palom = makeActionAbilityForward("Palom", "Fire", PALOM_METEOR_TEXT);
		return abilityOf(palom, 0).effectText();
	}

	@Test
	void meteorAsksOncePerAmountInPrintedOrder() {
		CardData palom = makeActionAbilityForward("Palom", "Fire", PALOM_METEOR_TEXT);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectOppForwardsForTieredDamage(any())).thenReturn(List.of());

		ActionResolver.parse(palomMeteorEffect(), palom).accept(ctx);

		ArgumentCaptor<int[]> amounts = ArgumentCaptor.forClass(int[].class);
		verify(ctx).selectOppForwardsForTieredDamage(amounts.capture());
		assertArrayEquals(new int[] { 6000, 4000, 2000 }, amounts.getValue(),
				"one prompt per amount, biggest first, as printed");
	}

	@Test
	void meteorDealsEachPickTheAmountItsPromptCarried() {
		CardData palom = makeActionAbilityForward("Palom", "Fire", PALOM_METEOR_TEXT);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectOppForwardsForTieredDamage(any()))
				.thenReturn(List.of(pick(0, 6000), pick(1, 4000), pick(2, 2000)));

		ActionResolver.parse(palomMeteorEffect(), palom).accept(ctx);

		verify(ctx).damageTarget(fwd(false, 0), 6000);
		verify(ctx).damageTarget(fwd(false, 1), 4000);
		verify(ctx).damageTarget(fwd(false, 2), 2000);
	}

	@Test
	void meteorDamagesTheHighestSlotFirst() {
		CardData palom = makeActionAbilityForward("Palom", "Fire", PALOM_METEOR_TEXT);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		// Picked in prompt order, which is not slot order: the 6000 went to the lowest slot.
		when(ctx.selectOppForwardsForTieredDamage(any()))
				.thenReturn(List.of(pick(0, 6000), pick(3, 4000), pick(1, 2000)));

		ActionResolver.parse(palomMeteorEffect(), palom).accept(ctx);

		// Descending slot, each still carrying its own prompt's amount — a break at slot 3 cannot
		// shift slots 1 and 0 out from under the damage still to be dealt.
		InOrder order = inOrder(ctx);
		order.verify(ctx).damageTarget(fwd(false, 3), 4000);
		order.verify(ctx).damageTarget(fwd(false, 1), 2000);
		order.verify(ctx).damageTarget(fwd(false, 0), 6000);
	}

	@Test
	void meteorTakesAsFewPicksAsTheBoardOffers() {
		CardData palom = makeActionAbilityForward("Palom", "Fire", PALOM_METEOR_TEXT);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		// "up to 3": a declined or unanswerable prompt drops its amount and the rest still land.
		when(ctx.selectOppForwardsForTieredDamage(any()))
				.thenReturn(List.of(pick(0, 6000), pick(1, 2000)));

		ActionResolver.parse(palomMeteorEffect(), palom).accept(ctx);

		verify(ctx).damageTarget(fwd(false, 0), 6000);
		verify(ctx).damageTarget(fwd(false, 1), 2000);
		verify(ctx, never()).damageTarget(any(), eq(4000));
	}

	@Test
	void meteorAgainstAnEmptyBoardFizzlesRatherThanResolving() {
		CardData palom = makeActionAbilityForward("Palom", "Fire", PALOM_METEOR_TEXT);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectOppForwardsForTieredDamage(any())).thenReturn(List.of());

		ActionResolver.parse(palomMeteorEffect(), palom).accept(ctx);

		verify(ctx).markEffectFizzled();
		verify(ctx, never()).damageTarget(any(), anyInt());
	}

	@Test
	void meteorIsReportedWithItsAmountsRatherThanAsAnUnreadFollowup() {
		CardData palom = makeActionAbilityForward("Palom", "Fire", PALOM_METEOR_TEXT);
		String text = palomMeteorEffect();
		assertEquals("ChooseTieredDamage", ActionResolver.matchedPatternName(text, palom));
		assertEquals("ChooseTieredDamage(6000/4000/2000)",
				ActionResolver.fullDescription(text, palom),
				"the amounts are the whole of what this parser decides");
	}

	@Test
	void aCountThatDisagreesWithTheAmountsIsLeftToTheOtherMatchers() {
		CardData palom = makeActionAbilityForward("Palom", "Fire", PALOM_METEOR_TEXT);
		String mismatched = "Choose up to 2 Forwards opponent controls. Deal 1 of them 6000 damage, "
				+ "1 of them 4000 damage, and 1 of them 2000 damage.";
		assertNotEquals("ChooseTieredDamage", ActionResolver.matchedPatternName(mismatched, palom),
				"two picks and three amounts is not a text this parser can resolve, and guessing "
				+ "which half to believe would be worse than declining it");
	}

	// =========================================================================================
	// Board behaviour + effect wiring — "Job X or Card Name X", the union that was read as an AND.
	//
	// Some thirty printings name a card two ways at once, because the archetype is split across
	// the two: the cards printed with the name "Chocobo" carry the Job Standard Unit, and the Job
	// Chocobo cards are named "Stray Chocobo", "Black Chocobo", "Lucil". A card satisfies exactly
	// one of the halves, never both — so combining them with AND matched nothing at all.
	//
	// The union was already implemented twice: in the deck search (which counts how many of the
	// two identity filters are filled and switches to OR at two) and in the play-from-hand
	// selection. It was missing from the two board selections and from the passive field grant,
	// which is why these three landed:
	//
	//   Billy 29-048C  field  "The Job Chocobo Forwards and Card Name Chocobo Forwards you
	//                         control gain +3000 power." No pattern matched the shape at all —
	//                         the generic grant read "Chocobo Forwards and Card Name Chocobo" as
	//                         one job name, so no Chocobo of either kind was granted anything.
	//   Billy 29-048C  auto   "search for 1 Card Name Chloe, Job Chocobo or Card Name Chocobo" —
	//                         a three-way list. The name-list splitter read every term as a name,
	//                         so it hunted for a card called "Chloe, Job Chocobo".
	//   Bartz 29-052H  auto   "choose up to 2 Job Chocobo and/or Card Name Chocobo Characters in
	//                         your Break Zone" — the type noun stayed stuck to the name ("Chocobo
	//                         Characters"), and the two filters were ANDed.
	//
	// The field-count methods stay conjunctive on purpose: a caller wanting the union there asks
	// three times and subtracts, and the conjunctive answer is the overlap term.
	// =========================================================================================

	private static final String BILLY_FIELD_29_048C =
			"The Job Chocobo Forwards and Card Name Chocobo Forwards you control gain +3000 power.";
	private static final String BILLY_SEARCH_29_048C =
			"When Billy enters the field, you may search for 1 Card Name Chloe, Job Chocobo or "
			+ "Card Name Chocobo of cost 3 or less and play it onto the field.";
	private static final String BARTZ_BZ_29_052H =
			"When Bartz enters the field, choose up to 2 Job Chocobo and/or Card Name Chocobo "
			+ "Characters in your Break Zone. Add them to your hand.";

	/**
	 * A Forward carrying {@code text}'s parsed {@link FieldPowerGrant}s — the list the board reads
	 * when it works out effective power. {@code makeFieldAbilityForward} fills the
	 * {@code fieldAbilities} slot instead, which is the recognition record rather than the grant.
	 */
	private static CardData makeFieldGrantForward(String name, String job, String text) {
		return new CardData(null, name, "Wind", 3, 7000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), CardData.parseFieldAbilities(text, "Forward"),
				List.of(), CardData.parseFieldPowerGrants(text, "Forward"),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				job, null, null, text);
	}

	private static FieldPowerGrant billysGrant() {
		List<FieldPowerGrant> grants = CardData.parseFieldPowerGrants(BILLY_FIELD_29_048C, "Forward");
		assertEquals(1, grants.size(),
				"one grant carrying both filters, not one per branch: a power bonus is additive, "
				+ "so two grants would stack on any card that satisfied both");
		return grants.get(0);
	}

	@Test
	void billyGrantsBothKindsOfChocobo() {
		FieldPowerGrant g = billysGrant();
		assertTrue(g.appliesToCard(makeJobCard("Chocobo", "Wind", "Forward", "Standard Unit"), null),
				"the cards printed as Card Name Chocobo carry the Job Standard Unit");
		assertTrue(g.appliesToCard(makeJobCard("Stray Chocobo", "Wind", "Forward", "Chocobo"), null),
				"and the Job Chocobo cards are named something else");
		assertEquals(3000, g.powerBonus());
	}

	@Test
	void billyGrantsNothingToCardsMatchingNeitherHalf() {
		FieldPowerGrant g = billysGrant();
		assertFalse(g.appliesToCard(makeJobCard("Cloud", "Wind", "Forward", "SOLDIER"), null));
		assertFalse(g.appliesToCard(makeJobCard("Chocobo", "Wind", "Backup", "Standard Unit"), null),
				"the grant names Forwards, so a Backup of the right name is still out");
	}

	@Test
	void billysGrantReachesTheBoard() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldGrantForward("Billy", "Chocobo Ranch Hand", BILLY_FIELD_29_048C));
		placeP1Forward(mw, makeJobCard("Chocobo", "Wind", "Forward", "Standard Unit"));
		placeP1Forward(mw, makeJobCard("Stray Chocobo", "Wind", "Forward", "Chocobo"));
		placeP1Forward(mw, makeJobCard("Cloud", "Wind", "Forward", "SOLDIER"));
		assertEquals(10000, mw.effectiveP1ForwardPower(1), "named Chocobo: 7000 + 3000");
		assertEquals(10000, mw.effectiveP1ForwardPower(2), "Job Chocobo: 7000 + 3000");
		assertEquals(7000,  mw.effectiveP1ForwardPower(3), "and nothing for anyone else");
	}

	@Test
	void billyDoesNotGrantTwiceToACardThatIsBothAtOnce() {
		// One grant, not two: a card holding the Job and the name — a runtime-granted Job, or
		// "Bartz has all the jobs" (1-081R) — takes +3000, not +6000.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeFieldGrantForward("Billy", "Chocobo Ranch Hand", BILLY_FIELD_29_048C));
		placeP1Forward(mw, makeJobCard("Chocobo", "Wind", "Forward", "Chocobo"));
		assertEquals(10000, mw.effectiveP1ForwardPower(1));
	}

	@Test
	void billySearchesForChloeTheJobAndTheName() {
		CardData billy = makeAutoAbilityForward("Billy", "Wind", 5000, BILLY_SEARCH_29_048C);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(billy.autoAbilities().get(0).effectText(), billy).accept(ctx);

		ArgumentCaptor<String> name = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> job  = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> dest = ArgumentCaptor.forClass(String.class);
		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				eq(3), eq("less"), name.capture(), job.capture(), any(), any(), any(), any(),
				dest.capture(), anyInt(), anyBoolean(), any());
		assertEquals("Chloe|Chocobo", name.getValue(), "both names, and only the names");
		assertEquals("Chocobo", job.getValue(), "the job in the middle of the list is its own filter");
		assertEquals("field", dest.getValue(), "\"play it onto the field\", not add to hand");
	}

	@Test
	void bartzLooksForBothKindsOfChocoboInTheBreakZone() {
		CardData bartz = makeAutoAbilityForward("Bartz", "Wind", 7000, BARTZ_BZ_29_052H);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of());

		ActionResolver.parse(bartz.autoAbilities().get(0).effectText(), bartz).accept(ctx);

		ArgumentCaptor<String> job  = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> name = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<Boolean> fwd = ArgumentCaptor.forClass(Boolean.class);
		ArgumentCaptor<Boolean> bkp = ArgumentCaptor.forClass(Boolean.class);
		verify(ctx).selectCharactersFromBreakZone(eq(2), eq(true), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), fwd.capture(), bkp.capture(), anyBoolean(),
				job.capture(), name.capture(), any(), any(), anyBoolean(), any(), anyBoolean());
		assertEquals("Chocobo", job.getValue());
		assertEquals("Chocobo", name.getValue(), "\"Characters\" names the rows, not the card");
		assertTrue(fwd.getValue() && bkp.getValue(), "\"Characters\" is every row");
	}

	@Test
	void theTypeNounComesOffBothBranchesOfTheUnion() {
		// 21-009C states it twice — "Job Warrior  Forward or Card Name Warrior  Forward" — and it
		// belongs to neither filter. Leaving it on the job half while stripping it from the name
		// half would half-fix the card.
		CardData warrior = makeForward("Warrior", "Wind", 3, 5000);
		String text = "Choose 1 Job Warrior Forward or Card Name Warrior Forward you control. Dull it.";
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean())).thenReturn(List.of());

		ActionResolver.parse(text, warrior).accept(ctx);

		ArgumentCaptor<String> job  = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<String> name = ArgumentCaptor.forClass(String.class);
		ArgumentCaptor<Boolean> fwd = ArgumentCaptor.forClass(Boolean.class);
		ArgumentCaptor<Boolean> bkp = ArgumentCaptor.forClass(Boolean.class);
		verify(ctx).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), fwd.capture(), bkp.capture(), anyBoolean(),
				job.capture(), name.capture(), any(), any(), anyBoolean(), any(), anyBoolean());
		assertEquals("Warrior", job.getValue());
		assertEquals("Warrior", name.getValue());
		assertTrue(fwd.getValue(), "\"Forward\" names the Forward row");
		assertFalse(bkp.getValue(), "and only that row");
	}

	@Test
	void aListMixingNamesAndJobsIsSortedIntoTwoFilters() {
		String[] split = ActionResolver.splitCardNameAndJobList("Chloe, Job Chocobo or Card Name Chocobo");
		assertEquals("Chloe|Chocobo", split[0]);
		assertEquals("Chocobo", split[1]);

		String[] namesOnly = ActionResolver.splitCardNameAndJobList("Ashe, Card Name Basch");
		assertEquals("Ashe|Basch", namesOnly[0]);
		assertNull(namesOnly[1], "a list of names alone still yields no job filter");

		// The joiners the name-only splitter already had to cope with, kept working here.
		String[] oxford = ActionResolver.splitCardNameAndJobList("Arc,Card Name Ingus, or Card Name Luneth");
		assertEquals("Arc|Ingus|Luneth", oxford[0], "comma with no space, then an Oxford comma");
		assertNull(oxford[1]);

		String[] commaInName = ActionResolver.splitCardNameAndJobList("Cid, Lord of Levin or Job Dragoon");
		assertEquals("Cid, Lord of Levin", commaInName[0],
				"the comma inside a printed name is not a list separator — only one followed by a marker is");
		assertEquals("Dragoon", commaInName[1]);
	}

	@Test
	void theFieldCountsStayConjunctiveSoTheUnionArithmeticHolds() {
		// countSelfFieldCards(job, name) is the overlap term of jobN + nameN - bothN. If it ORed,
		// the subtraction would remove the whole union and the scaling source would undercount.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobCard("Chocobo", "Wind", "Forward", "Standard Unit"));
		placeP1Forward(mw, makeJobCard("Stray Chocobo", "Wind", "Forward", "Chocobo"));
		GameContext ctx = mw.buildGameContext(true);
		assertEquals(0, ctx.countSelfFieldCards(true, false, false, "Chocobo", "Chocobo"),
				"neither card is both a Job Chocobo and named Chocobo");
		assertEquals(1, ctx.countSelfFieldCards(true, false, false, "Chocobo", null));
		assertEquals(1, ctx.countSelfFieldCards(true, false, false, null, "Chocobo"));
	}

	// =========================================================================================
	// Effect wiring — the two search clauses the identity/cost groups read as part of a name.
	//
	// "Card Name Cecil with Job Paladin" (20-075L, 28-032H; 4-054L Onion Knight with Job Sage) is
	// the one identity phrase in the corpus meaning both filters at once rather than either. The
	// card-name group ran to the trailing "and" and took the whole phrase, so the search hunted
	// for a card called "Cecil with Job Paladin". Filling both filters is not enough on its own:
	// the search reads two filled identity filters as alternatives, which is right for the thirty
	// "Job X or Card Name X" printings and would fetch any Cecil or any Paladin here — so this
	// goes through its own conjunctive entry point.
	//
	// "of cost X" is the 《X》 the ability was paid with. The cost group accepted only digits, so
	// the clause failed to match and whatever group sat in front of it backtracked straight
	// across: Rem 25-051L searched for a job called "Class Zero Cadet of cost X", and three cards
	// whose whole search clause hung on it (13-103L, 13-104L, 23-051L) did not parse at all.
	// Rem also states its exclusion after the cost rather than before, which nothing accepted.
	// =========================================================================================

	private static final String CECIL_SEARCH_20_075L =
			"Search for 1 Card Name Cecil with Job Paladin and play it onto the field.";
	private static final String CECIL_SEARCH_28_032H =
			"search for 1 Card Name Cecil with Job Paladin of cost 4 or less and play it onto the field.";
	private static final String REM_SEARCH_25_051L =
			"search for 1 Job Class Zero Cadet of cost X other than Card Name Rem and play it onto the field.";

	/** Resolves a search clause against a mock, with {@code x} standing for any 《X》 paid. */
	private static GameContext resolveSearch(String text, int x) {
		CardData source = makeForward("Source", "Wind", 3, 7000);
		Consumer<GameContext> fn = ActionResolver.parse(text, source, x);
		assertNotNull(fn, "search clause should parse: " + text);
		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);
		return ctx;
	}

	@Test
	void cecilWantsTheOneCardThatIsBothAtOnce() {
		GameContext ctx = resolveSearch(CECIL_SEARCH_20_075L, 0);
		// The conjunctive entry point, not the ordinary search: that one reads two filled identity
		// filters as alternatives and would fetch any Cecil, or any Paladin.
		verify(ctx).searchDeckForNamedCardWithJob(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				eq(-1), isNull(), eq("Cecil"), eq("Paladin"),
				any(), any(), any(), eq("field"), anyInt(), anyBoolean(), any());
		verify(ctx, never()).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyBoolean(), any());
	}

	@Test
	void cecilKeepsACostCeilingStatedAfterTheJob() {
		verify(resolveSearch(CECIL_SEARCH_28_032H, 0))
				.searchDeckForNamedCardWithJob(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
						eq(4), eq("less"), eq("Cecil"), eq("Paladin"),
						any(), any(), any(), eq("field"), anyInt(), anyBoolean(), any());
	}

	@Test
	void onionKnightUsesTheSameShapeWithADifferentJob() {
		verify(resolveSearch(
				"search for 1 Card Name Onion Knight with Job Sage and play it onto the field.", 0))
				.searchDeckForNamedCardWithJob(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
						anyInt(), any(), eq("Onion Knight"), eq("Sage"),
						any(), any(), any(), eq("field"), anyInt(), anyBoolean(), any());
	}

	@Test
	void remSearchesForACadetCostingExactlyWhatWasPaid() {
		GameContext ctx = resolveSearch(REM_SEARCH_25_051L, 4);
		verify(ctx).searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				eq(4), isNull(), isNull(), eq("Class Zero Cadet"),
				any(), any(), eq("Rem"), any(), eq("field"), anyInt(), anyBoolean(), any());
	}

	@Test
	void aCostOfXTracksThePaymentRatherThanBeingFixed() {
		verify(resolveSearch(REM_SEARCH_25_051L, 7)).searchDeckForCard(
				anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				eq(7), isNull(), any(), any(), any(), any(), any(), any(), any(), anyInt(), anyBoolean(), any());
	}

	@Test
	void costXCarriesItsOwnComparatorWhenOneIsPrinted() {
		// "of cost X or less" is printed as often as the bare form — 5-041R Lightning, 22-049H
		// Bartz, 8-141S Red XIII, 26-040R — and the ceiling has to survive.
		verify(resolveSearch(
				"search for 1 Card Name Lightning of cost X or less and play it onto the field.", 6))
				.searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
						eq(6), eq("less"), eq("Lightning"), isNull(),
						any(), any(), any(), any(), eq("field"), anyInt(), anyBoolean(), any());
	}

	@Test
	void theNameExclusionIsReadOnEitherSideOfTheCost() {
		// Rem states it after the cost; every printing that states it at all states it before,
		// though none of those also carries a cost. Same sentence either way.
		verify(resolveSearch(REM_SEARCH_25_051L, 4)).searchDeckForCard(
				anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyInt(), any(), any(), any(), any(), any(), eq("Rem"), any(), any(), anyInt(), anyBoolean(), any());
		verify(resolveSearch(
				"search for 1 Job Samurai other than Card Name Cyan of cost 3 or less and add it to your hand.", 0))
				.searchDeckForCard(anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
						eq(3), eq("less"), any(), eq("Samurai"), any(), any(), eq("Cyan"), any(),
						any(), anyInt(), anyBoolean(), any());
	}

	// =========================================================================================
	// Summon casting needs something to choose
	//
	// A Summon chooses its targets as it is cast, so a Summon whose text opens "Choose 1 Forward."
	// cannot be cast at all while no Forward can be chosen. A Character is not held to this: it
	// enters and its auto-abilities trigger, finding nothing to fire at if that is how the board
	// stands.
	//
	// Only a mandatory opening choice binds the cast. "Choose up to 2" is answered by choosing
	// none; "Select 1 of the 2 following actions" selects a mode rather than a target, and the
	// quoted actions do their own choosing on resolution. The pool consulted is the one the choice
	// prompt would be built from, so a Forward nothing may choose is no choice here either.
	//
	// Losing the target afterwards is a different question and not this one's: the Summon sits on
	// the Stack and fizzles, and the cast that put it there stays legal.
	// =========================================================================================

	private static final String SHIVA_CHOOSE_FORWARD  = "Choose 1 Forward. Dull it and Freeze it.";
	private static final String SHIVA_CHOOSE_DULL     = "Choose 1 dull Forward. Deal it 5000 damage.";
	private static final String ODIN_CHOOSE_OPPONENTS = "Choose 1 Forward opponent controls. Break it.";
	/** Ramuh 14-091R — "up to" is answered by choosing nothing, so the board never blocks it. */
	private static final String RAMUH_UP_TO_TWO =
			"Choose up to 2 Forwards. Deal them 4000 damage.";
	/** Alexander 19-035R — the outer verb is "Select", and it names actions rather than targets. */
	private static final String ALEXANDER_TWO_ACTIONS =
			"Select 1 of the 2 following actions.[[br]]   \"Choose 1 Forward of cost 5 or more. Break it.\""
			+ "[[br]]   \"Choose 1 Monster. Break it. Draw 1 card.\"";
	/** Leviathan 14-113R's third action — a Break Zone choice, deferred to resolution as always. */
	private static final String LEVIATHAN_FROM_BREAK_ZONE =
			"Choose 1 Water Forward in your Break Zone. Add it to your hand.";

	@Test
	void aSummonWithNoForwardToChooseCannotBeCast() {
		MainWindow mw = new MainWindow();
		CardData shiva = makeSummon("Shiva", "Ice", 1, SHIVA_CHOOSE_FORWARD);

		assertTrue(mw.summonCastBlocked(shiva, true),
				"an empty board answers \"Choose 1 Forward\" with nothing, so there is no cast to make");

		mw.placeP2CardInForwardZone(makeForward("Sabin", "Fire", 3, 7000));
		assertFalse(mw.summonCastBlocked(shiva, true),
				"one Forward anywhere on the board is a legal choice");
	}

	@Test
	void theChoiceIsCheckedAgainstTheFilterItNames() {
		MainWindow mw = new MainWindow();
		CardData shiva = makeSummon("Shiva", "Ice", 2, SHIVA_CHOOSE_DULL);
		placeP1Forward(mw, makeForward("Sabin", "Fire", 3, 7000));

		assertTrue(mw.summonCastBlocked(shiva, true),
				"the only Forward is active, and the text asks for a dull one");

		mw.p1ForwardStates.set(0, CardState.DULL);
		assertFalse(mw.summonCastBlocked(shiva, true));
	}

	@Test
	void aChoiceRestrictedToTheOpponentIsNotAnsweredByYourOwnField() {
		MainWindow mw = new MainWindow();
		CardData odin = makeSummon("Odin", "Lightning", 4, ODIN_CHOOSE_OPPONENTS);
		placeP1Forward(mw, makeForward("Sabin", "Fire", 3, 7000));

		assertTrue(mw.summonCastBlocked(odin, true),
				"P1's own Forward is not one the opponent controls");
		// The same board seen from the other seat: P1's Forward is P2's opponent's.
		assertFalse(mw.summonCastBlocked(odin, false));
	}

	@Test
	void aForwardNothingMayChooseIsNoChoiceAtAll() {
		MainWindow mw = new MainWindow();
		CardData shiva = makeSummon("Shiva", "Ice", 1, SHIVA_CHOOSE_FORWARD);
		// Belgemine 12-125H's shield names no player, so it binds her controller's opponent too.
		mw.placeP2CardInForwardZone(makeForwardWithText("Belgemine", "Water", 4, 8000,
				"Belgemine cannot be chosen by Summons."));

		assertTrue(mw.summonCastBlocked(shiva, true),
				"the board's only Forward is one this Summon could never point at");
	}

	@Test
	void anOptionalChoiceLeavesTheCastAlone() {
		MainWindow mw = new MainWindow();
		assertFalse(mw.summonCastBlocked(makeSummon("Ramuh", "Lightning", 3, RAMUH_UP_TO_TWO), true),
				"choosing none of them is a legal choice");
	}

	@Test
	void selectingAnActionIsNotChoosingATarget() {
		MainWindow mw = new MainWindow();
		CardData alexander = makeSummon("Alexander", "Wind", 6, ALEXANDER_TWO_ACTIONS);

		assertNull(ActionResolver.mandatoryChoiceTargetSpec(alexander.summonEffect(), alexander),
				"the quoted actions choose when the Summon resolves; the cast selects among them");
		assertFalse(mw.summonCastBlocked(alexander, true));
	}

	@Test
	void aChoiceNamingTheBreakZoneIsAskedOfTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData leviathan = makeSummon("Leviathan", "Water", 3, LEVIATHAN_FROM_BREAK_ZONE);

		TargetSpec spec = ActionResolver.mandatoryChoiceTargetSpec(leviathan.summonEffect(), leviathan);
		assertNotNull(spec);
		assertEquals("in your Break Zone", spec.zone(),
				"which card is picked waits for resolution, since the zone moves;"
						+ " whether one is there does not");
		assertTrue(mw.summonCastBlocked(leviathan, true), "P1's Break Zone is empty");

		mw.gameState.getP1BreakZone().add(makeForward("Kimahri", "Water", 2, 5000));
		assertFalse(mw.summonCastBlocked(leviathan, true));
	}

	@Test
	void charactersMayEnterWithNothingToFireAt() {
		MainWindow mw = new MainWindow();
		CardData forward = makeForwardWithText("Sabin", "Fire", 3, 7000,
				"When Sabin enters the field, choose 1 Forward. Deal it 3000 damage.");

		assertFalse(mw.summonCastBlocked(forward, true),
				"the rule is about casting a Summon; a Forward's ability triggers on entering");
	}

	@Test
	void askingLeavesNoResolutionInProgressBehind() {
		MainWindow mw = new MainWindow();
		mw.summonHasCastTarget(makeSummon("Shiva", "Ice", 1, SHIVA_CHOOSE_FORWARD), true);

		assertFalse(mw.currentResolutionIsSummon,
				"the question is asked from menu paint and from the AI's planning, outside any resolution");
		assertNull(mw.currentSummonSource);
	}

	// =========================================================================================
	// Summon casting needs something to choose — the choices the field cannot answer
	//
	// Three of them, and each was invisible to the field check for its own reason. A choice
	// naming a Break Zone is decoded like any other but its pick waits for resolution, since the
	// zone moves in between — whether one is there, though, is answerable at either moment. A
	// choice naming the Stack is not a card in a zone at all, so the pattern that reads card
	// kinds cannot see it. And one card chooses out of its owner's Damage Zone, which is empty
	// until they have been dealt damage.
	// =========================================================================================

	/** Ark 12-002H — castable only in answer to something. */
	private static final String ARK_CANCEL_AUTO_ABILITY =
			"Choose 1 auto-ability. Cancel its effect. If that auto-ability triggered from a Forward, "
			+ "deal that Forward 8000 damage.";
	/** Bahamut 2-080C — the Summon it answers has to be pointed at the caster's own side. */
	private static final String BAHAMUT_CANCEL_SUMMON_ON_MINE =
			"Choose 1 Summon targeting a Character you control. Cancel its effect.";
	/** Phoenix 26-017R — answered by the caster's own Break Zone. */
	private static final String PHOENIX_FROM_BREAK_ZONE =
			"Choose 1 Fire Forward of cost 2 or less in your Break Zone. Play it onto the field dull.";
	/** Ark 23-113R — the one printing that chooses out of a Damage Zone. */
	private static final String ARK_FROM_DAMAGE_ZONE =
			"Choose 1 card in your Damage Zone. Add it to your hand and draw 1 card. Then, put 1 card "
			+ "from your hand into the Damage Zone (its EX Burst effect will not trigger).";
	/** Zodiark 23-016R — \"with 9000 power or less\", the other spelling of a power ceiling. */
	private static final String ZODIARK_POWER_CEILING =
			"Choose 1 Forward with 9000 power or less and up to 1 Forward in your opponent's Break "
			+ "Zone. Remove them from the game.";

	/** An auto-ability entry belonging to {@code isP1}, waiting on the Stack. */
	private static StackEntry autoAbilityOnStack(CardData source, boolean isP1) {
		return new StackEntry(source, null,
				CardData.parseAutoAbilities("When " + source.name() + " enters the field, draw 1 card.").get(0),
				isP1, 0, false, null, false, false, 0, 0);
	}

	private static void clearStack(MainWindow mw) {
		while (mw.gameState.popStack() != null) { /* drained */ }
	}

	@Test
	void aChoiceAnsweredByTheStackNeedsSomethingOnIt() {
		MainWindow mw = new MainWindow();
		CardData ark = makeSummon("Ark", "Ice", 3, ARK_CANCEL_AUTO_ABILITY);
		// A board full of Forwards is no help: this Summon chooses off the Stack, not off it.
		placeP1Forward(mw, makeForward("Sabin", "Fire", 3, 7000));

		assertTrue(mw.summonCastBlocked(ark, true), "there is no auto-ability waiting to be cancelled");

		mw.gameState.pushStack(autoAbilityOnStack(makeForward("Leon", "Dark", 3, 7000), false));
		assertFalse(mw.summonCastBlocked(ark, true));
	}

	@Test
	void aCounterToASummonNeedsOnePointedAtYourOwnSide() {
		MainWindow mw = new MainWindow();
		CardData bahamut = makeSummon("Bahamut", "Ice", 3, BAHAMUT_CANCEL_SUMMON_ON_MINE);
		CardData shiva   = makeSummon("Shiva", "Ice", 1, SHIVA_CHOOSE_FORWARD);
		placeP1Forward(mw, makeForward("Sabin", "Fire", 3, 7000));
		mw.placeP2CardInForwardZone(makeForward("Leon", "Dark", 3, 7000));

		assertTrue(mw.summonCastBlocked(bahamut, true), "nothing on the Stack to cancel");

		mw.gameState.pushStack(summonChoosing(shiva, false, fwd(false, 0)));
		assertTrue(mw.summonCastBlocked(bahamut, true),
				"that Summon is choosing its own controller's Forward, not one P1 controls");

		clearStack(mw);
		mw.gameState.pushStack(summonChoosing(shiva, false, fwd(true, 0)));
		assertFalse(mw.summonCastBlocked(bahamut, true));
	}

	@Test
	void aChoiceAnsweredByTheBreakZoneNeedsACardThere() {
		MainWindow mw = new MainWindow();
		CardData phoenix = makeSummon("Phoenix", "Fire", 2, PHOENIX_FROM_BREAK_ZONE);
		// The field is irrelevant to a choice that names the Break Zone.
		placeP1Forward(mw, makeForward("Sabin", "Fire", 2, 7000));

		assertTrue(mw.summonCastBlocked(phoenix, true), "an empty Break Zone answers nothing");

		mw.gameState.getP1BreakZone().add(makeForward("Zidane", "Fire", 5, 8000));
		assertTrue(mw.summonCastBlocked(phoenix, true), "cost 5 is past the ceiling the text names");

		mw.gameState.getP1BreakZone().add(makeForward("Vaan", "Fire", 2, 5000));
		assertFalse(mw.summonCastBlocked(phoenix, true));
	}

	@Test
	void theBreakZoneAskedIsTheCastersOwn() {
		MainWindow mw = new MainWindow();
		CardData phoenix = makeSummon("Phoenix", "Fire", 2, PHOENIX_FROM_BREAK_ZONE);
		mw.gameState.getP2BreakZone().add(makeForward("Vaan", "Fire", 2, 5000));

		assertTrue(mw.summonCastBlocked(phoenix, true), "\"your Break Zone\" is P1's, and P1's is empty");
		assertFalse(mw.summonCastBlocked(phoenix, false), "read from P2's seat, the same card is theirs");
	}

	@Test
	void aChoiceAnsweredByTheDamageZoneNeedsDamageTaken() {
		MainWindow mw = new MainWindow();
		CardData ark = makeSummon("Ark", "Dark", 4, ARK_FROM_DAMAGE_ZONE);

		assertTrue(mw.summonCastBlocked(ark, true), "nobody has taken damage yet, so the zone is empty");

		mw.gameState.getP1DamageZone().add(makeForward("Zidane", "Wind", 5, 8000));
		assertFalse(mw.summonCastBlocked(ark, true));
	}

	@Test
	void withNPowerOrLessIsReadAsThePowerCeilingItIs() {
		MainWindow mw = new MainWindow();
		CardData zodiark = makeSummon("Zodiark", "Dark", 5, ZODIARK_POWER_CEILING);

		TargetSpec spec = ActionResolver.mandatoryChoiceTargetSpec(zodiark.summonEffect(), zodiark);
		assertNotNull(spec, "only the \"of power N\" spelling was readable, so this matched nothing at all");
		assertEquals(9000, spec.powerVal());
		assertEquals("less", spec.powerCmp());
		assertNull(spec.zone(), "the Break Zone belongs to the optional second choice, not this one");

		mw.placeP2CardInForwardZone(makeForward("Sephiroth", "Dark", 7, 10000));
		assertTrue(mw.summonCastBlocked(zodiark, true), "10000 power is over the ceiling");

		mw.placeP2CardInForwardZone(makeForward("Leon", "Dark", 3, 9000));
		assertFalse(mw.summonCastBlocked(zodiark, true));
	}

	// =========================================================================================
	// Ardyn 26-122H: "Damage 5 -- 《0》: Play Ardyn onto the field. When Ardyn enters the field,
	// Ardyn deals you 1 point of damage. You can only use this ability during your Main Phase and
	// if Ardyn is in the Break Zone."
	//
	// Parsing + board behaviour. Two things were wrong. The closing restriction was read as "a card
	// named Ardyn must be in your Break Zone while this ability is used from the field", which is
	// not something this ability can ever be: breakZoneOnly stayed null, and the Break Zone dialog
	// lists only abilities that have it, so nothing could ever activate it. Seventeen other
	// printings of the same sentence were dead for the same reason. Separately, the middle sentence
	// was picked up a second time as a standing "When Ardyn enters the field" auto-ability, so
	// casting Ardyn from hand dealt his controller a point of damage he never printed.
	// =========================================================================================


	@Test
	void ardynsRestrictionMakesTheAbilityOneUsedFromTheBreakZone() {
		ActionAbility a = ardynBreakZoneAbility();
		assertEquals("Ardyn", a.breakZoneOnly(), "the sentence names the source, so it is a BZ ability");
		assertNull(a.ownBreakZoneNameRequired(), "that field is for a grant naming some other card");
		assertTrue(a.mainPhaseOnly());
		assertEquals(5, a.damageThreshold());
	}

	@Test
	void theSiblingPrintingsOfThatSentenceAreReadTheSameWay() {
		// Every card in the corpus that prints it names itself, so all of them are Break Zone
		// abilities. Two spellings, with and without the Main Phase clause.
		for (String text : List.of(
				"《Fire》《Fire》《4》: Play Noel onto the field. You can only use this ability "
						+ "during your Main Phase and if Noel is in the Break Zone.",
				"Put 2 Ice Backups into the Break Zone: Play Undead Princess onto the field dull. "
						+ "You can only use this ability if Undead Princess is in the Break Zone.")) {
			ActionAbility a = CardData.parseActionAbilities(text).get(0);
			assertNotNull(a.breakZoneOnly(), text);
			assertNull(a.ownBreakZoneNameRequired(), text);
		}
	}

	@Test
	void theGrantThatReallyDoesNameAnotherCardStillSetsTheOtherField() {
		// Innocence 13-137S: the abilities are used from the field and ask for a *copy* of Innocence
		// in the Break Zone. That is what ownBreakZoneNameRequired is for, and it must survive.
		String text = "If you have a Card Name Innocence in your Break Zone, Innocence gains "
				+ "\"《Fire》《Dull》: Choose 1 Forward. Deal it 10000 damage.\"";
		List<ActionAbility> granted = CardData.parseActionAbilities(text);
		assertEquals(1, granted.size());
		assertEquals("Innocence", granted.get(0).ownBreakZoneNameRequired());
		assertNull(granted.get(0).breakZoneOnly());
	}

	@Test
	void ardynPrintsNoStandingEntersTheFieldAbility() {
		// The trigger sentence sits inside the Break Zone ability's effect, so it belongs to that
		// ability. Read as a standing one it fired on every arrival, an ordinary cast included.
		assertTrue(CardData.parseAutoAbilities(ARDYN_26_122H).isEmpty());
	}

	@Test
	void aTriggerPrintedBeforeTheCostIsStillAnAutoAbility() {
		// The truncation is per [[br]] segment and starts at the cost marker, so a trigger printed
		// ahead of an action ability keeps both its place and its full effect text.
		String text = "When Leo enters the field, place 1 Kingdom Counter on Leo for each Category "
				+ "FFCC Character you control.[[br]]   《1》《Dull》, remove X Kingdom Counters from "
				+ "Leo: Choose 1 Forward in your Break Zone. If its cost is X, play it onto the field.";
		List<AutoAbility> autos = CardData.parseAutoAbilities(text);
		assertEquals(1, autos.size());
		assertEquals("enters the field", autos.get(0).trigger());
		assertTrue(autos.get(0).effectText().contains("Kingdom Counter on Leo"));
	}

	@Test
	void aCostClauseMayItselfCarryCostTokens() {
		// Magic Pot 4-094R: "《Earth》《Dull》, put Magic Pot and 1 Forward without 《Multicard》 into
		// the Break Zone:". The trailing clause holds a 《…》 token of its own, so a marker that
		// stopped at the first token it met would cut the cost in half.
		String text = "《Earth》《Dull》, put Magic Pot and 1 Forward without 《Multicard》 into the "
				+ "Break Zone: Search for 1 Forward with the same name as the Forward you put into "
				+ "the Break Zone and play it onto the field.";
		assertTrue(CardData.parseAutoAbilities(text).isEmpty());
		assertEquals(1, CardData.parseActionAbilities(text).size());
	}

	@Test
	void aParentheticalCostReminderDoesNotHideTheColon() {
		// Penelo 15-115H prints "《5》 (This cost is reduced by 1 ….):" — the one cost form that
		// contains a full stop, which is why it is matched as its own group rather than by the
		// comma-led clause.
		String text = "《5》 (This cost is reduced by 1 for each Job Sky Pirate other than Penelo "
				+ "you control.): Play Penelo onto the field. When Penelo enters the field, draw 1 card.";
		assertTrue(CardData.parseAutoAbilities(text).isEmpty());
	}

	@Test
	void ardynComesBackFromTheBreakZoneAndThenHurtsYou() {
		CardData ardyn = makeForwardWithText("Ardyn", "Dark", 4, 8000, ARDYN_26_122H);
		Consumer<GameContext> fn = ActionResolver.parse(ardynBreakZoneAbility().effectText(), ardyn);
		assertNotNull(fn);

		GameContext ctx = resolvingPayoffsAtOnce(mock(GameContext.class));
		when(ctx.returnSourceFromBreakZoneToField(ardyn, false)).thenReturn(true);
		fn.accept(ctx);

		// Order matters: he is on the field before the damage his arrival costs is dealt.
		InOrder order = inOrder(ctx);
		order.verify(ctx).returnSourceFromBreakZoneToField(ardyn, false);
		order.verify(ctx).dealDamageToSelf(1);
	}

	@Test
	void theDamageFiveGateIsEnforcedFromTheBreakZoneToo() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		CardData ardyn = makeForwardWithText("Ardyn", "Dark", 4, 8000, ARDYN_26_122H);
		ActionAbility a = ardynBreakZoneAbility();

		for (int i = 0; i < 4; i++) mw.gameState.getP1DamageZone().add(makeForward("Dmg", "Fire", 1, 1000));
		assertFalse(mw.autoAbilityTriggers.canActivateBzAbility(a, ardyn, true), "4 damage is short of 5");

		mw.gameState.getP1DamageZone().add(makeForward("Dmg", "Fire", 1, 1000));
		assertTrue(mw.autoAbilityTriggers.canActivateBzAbility(a, ardyn, true));
	}

	// =========================================================================================
	// Undead Princess 19-052C: "Put Undead Princess into the Break Zone: Choose 1 Forward. It gains
	// +4000 power until the end of the turn.[[br]] Remove Undead Princess in the Break Zone from the
	// game: Choose 1 Earth Forward. It gains +2000 power until the end of the turn. You can only use
	// this ability during your Main Phase and if Undead Princess is in the Break Zone."
	//
	// Activation legality + AI targeting. Found in playtesting, where the CPU played her, broke her
	// on the spot to hand the *player's* Forward +4000 power, and then removed her from the game for
	// a +2000 there was no Earth Forward anywhere to receive.
	//
	// Three separate faults, one card:
	//   * Rule 11.6.5 ("an action ability needs a legal target to choose, or the player cannot use
	//     it") was enforced for Summons only — summonHasCastTarget — so the Break Zone ability could
	//     be paid for with nothing to aim it at.
	//   * An ability chooses as it is *activated*, so the "this is a buff, aim it at your own board"
	//     flag that withAiTargetPreference sets at resolution time arrived after the pick was made.
	//   * Nothing stopped the AI paying for a buff whose only remaining target was the opponent's —
	//     which is what she becomes the moment her own cost takes her off the field.
	// =========================================================================================

	private static final String UNDEAD_PRINCESS_19_052C =
			"Put Undead Princess into the Break Zone: Choose 1 Forward. It gains +4000 power until "
			+ "the end of the turn.[[br]]   Remove Undead Princess in the Break Zone from the game: "
			+ "Choose 1 Earth Forward. It gains +2000 power until the end of the turn. You can only "
			+ "use this ability during your Main Phase and if Undead Princess is in the Break Zone.[[br]]";

	private static CardData undeadPrincess() {
		return makeForwardWithText("Undead Princess", "Earth", 1, 2000, UNDEAD_PRINCESS_19_052C);
	}

	/** Her two action abilities: [0] the self-break +4000, [1] the Break Zone remove-from-game +2000. */
	private static List<ActionAbility> undeadPrincessAbilities() {
		List<ActionAbility> abilities = undeadPrincess().actionAbilities();
		assertEquals(2, abilities.size(), "both halves of the card have to parse for the rest to mean anything");
		assertNull(abilities.get(0).breakZoneOnly(), "the first is used from the field");
		assertNotNull(abilities.get(1).breakZoneOnly(), "the second names itself, so it is a BZ ability");
		return abilities;
	}

	@Test
	void theBreakZoneAbilityNeedsAnEarthForwardToAimAt() {
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
		CardData    princess = undeadPrincess();
		ActionAbility bz     = undeadPrincessAbilities().get(1);
		mw.gameState.getIdentity().put(princess, false);
		mw.gameState.getP2BreakZone().add(princess);

		assertFalse(mw.autoAbilityTriggers.canActivateBzAbility(bz, princess, false),
				"an empty board answers \"Choose 1 Earth Forward\" with nothing");

		placeP1Forward(mw, makeForward("Vayne", "Wind", 4, 8000));
		assertFalse(mw.autoAbilityTriggers.canActivateBzAbility(bz, princess, false),
				"a Wind Forward is not an Earth one");

		placeP1Forward(mw, makeForward("Golem", "Earth", 3, 7000));
		assertTrue(mw.autoAbilityTriggers.canActivateBzAbility(bz, princess, false),
				"the rule is about a legal target existing, not about whose it is");
	}

	@Test
	void anAbilityWithSomethingToChooseIsStillUsable() {
		// The gate has to refuse only the unanswerable choice: her field ability chooses any
		// Forward, and she is one herself, so it stays usable on an otherwise empty board.
		MainWindow mw = new MainWindow();
		advanceTo(mw, GameState.Player.P2, GameState.GamePhase.MAIN_1);
		CardData      princess = undeadPrincess();
		ActionAbility field    = undeadPrincessAbilities().get(0);
		placeP2Forward(mw, princess);

		assertTrue(mw.canActivateAbility(field, false, CardState.ACTIVE,
				mw.gameState.getTurnNumber(), princess, false));
	}

	@Test
	void aPureBuffAimsTheAiAtItsOwnBoardAsItIsActivated() {
		// The pick is made here, at activation, which is why the preference has to be set here too.
		MainWindow mw = new MainWindow();
		CardData   princess = undeadPrincess();
		CardData   ally     = makeForward("Golem", "Earth", 3, 7000);
		placeP1Forward(mw, makeForward("Vayne", "Wind", 4, 8000));
		placeP2Forward(mw, ally);

		List<ForwardTarget> picked = ActionResolver.preSelectTargets(
				undeadPrincessAbilities().get(0).effectText(), princess, 0, mw.buildGameContext(false));

		assertNotNull(picked);
		assertEquals(1, picked.size());
		assertFalse(picked.get(0).isP1(), "+4000 power belongs on the AI's own Forward");
		assertSame(ally, mw.fieldCardDataOrNull(picked.get(0)));
	}

	@Test
	void theAiWillNotSacrificeHerToBuffTheOpponent() {
		MainWindow mw = new MainWindow();
		CardData   princess = undeadPrincess();
		ActionAbility field = undeadPrincessAbilities().get(0);
		placeP1Forward(mw, makeForward("Vayne", "Wind", 4, 8000));
		placeP2Forward(mw, princess);

		assertTrue(new ComputerPlayer(mw).buffWouldOnlyHelpP1(field, princess),
				"her own cost breaks her, so the only Forward left to choose is P1's");

		placeP2Forward(mw, makeForward("Golem", "Earth", 3, 7000));
		assertFalse(new ComputerPlayer(mw).buffWouldOnlyHelpP1(field, princess),
				"with a second Forward of its own the AI has somewhere worth putting it");
	}

	@Test
	void aHarmfulChooseIsLeftToTheGateThatAlreadyJudgesIt() {
		// The buff gate must not claim a removal: pointing one at P1's board is the whole idea.
		MainWindow mw = new MainWindow();
		CardData   source = makeForwardWithText("Shiva", "Ice", 3, 7000,
				"Put Shiva into the Break Zone: Choose 1 Forward. Break it.");
		placeP1Forward(mw, makeForward("Vayne", "Wind", 4, 8000));
		placeP2Forward(mw, source);

		assertFalse(new ComputerPlayer(mw).buffWouldOnlyHelpP1(
				source.actionAbilities().get(0), source));
	}

	// =========================================================================================
	// 4-132R Tonberries: "Put Tonberries into the Break Zone: Choose 1 Forward. It loses 2000 power
	// until the end of the turn." (AI activation.)
	//
	// Found in playtesting: with no Forward on P1's side, the CPU turned its 4-142R Malboro into a
	// Forward, then put Tonberries into the Break Zone to shrink it. The gate that holds a harmful
	// ability back while P1 has no Forward (abilityHarmsChosenTarget) knew damage only.
	// =========================================================================================

	private static final String TONBERRIES_SACRIFICE =
			"Put Tonberries into the Break Zone: Choose 1 Forward. It loses 2000 power until the end of the turn.";

	@Test
	void theAiWillNotSacrificeTonberriesToShrinkItsOwnForward() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Malboro", "Water", 3, 6000));
		assertTrue(harmWouldOnlyHitP2(mw, "Tonberries", TONBERRIES_SACRIFICE),
				"every Forward it could choose is P2's own");

		MainWindow withRival = new MainWindow();
		placeP1Forward(withRival, makeForward("Vayne", "Wind", 4, 8000));
		assertFalse(harmWouldOnlyHitP2(withRival, "Tonberries", TONBERRIES_SACRIFICE));
	}

	@Test
	void aHarmCountsOnlyTheP1CardsItsChoiceCanReach() {
		// A P1 Forward is not enough when the choice cannot reach it — the reason this asks the
		// eligible targets rather than whether P1 has a Forward.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Vayne", "Wind", 5, 8000));
		assertTrue(harmWouldOnlyHitP2(mw, "Skeleton", "《Dull》: Choose 1 Forward of cost 2 or less. Break it."));
	}

	@Test
	void aProtectionIsNotTakenForAHarm() {
		// CHOOSE_FOLLOWUP_HARMS_TARGET reads a bare "cannot", which is why the gate has its own pattern.
		MainWindow mw = new MainWindow();
		assertFalse(harmWouldOnlyHitP2(mw, "Ricard", "《Dull》: Choose 1 Forward. It cannot be broken this turn."));
		assertFalse(harmWouldOnlyHitP2(mw, "Zemus", "《Dull》: Choose 1 Forward. It cannot be blocked this turn."));
	}

	@Test
	void aChoiceOfP2sOwnSideIsItsPriceNotAHarmAimedWrong() {
		MainWindow mw = new MainWindow();
		assertFalse(harmWouldOnlyHitP2(mw, "Delita", "《Dull》: Choose 1 Forward you control. Break it."));
	}

	// ---- The same harm, cast as a Summon (AI cast choice) ----------------------------------------
	//
	// summonHasSomethingToHit counted a Forward of P2's own as something for the Summon to hit, so
	// "Choose 1 Forward. It loses 4000 power" was cast with no P1 Forward and landed on P2's own.

	@Test
	void theCpuWillNotCastAHarmfulSummonAtItsOwnBoard() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Ally", "Water", 3, 7000));
		CardData drain = makeSummon("Drain", "Water", 2, "Choose 1 Forward. It loses 4000 power until the end of the turn.");
		ComputerPlayer cpu = new ComputerPlayer(mw);

		assertFalse(cpu.summonHasSomethingToHit(drain), "the only Forward to choose is P2's own");
		placeP1Forward(mw, makeForward("Rival", "Fire", 3, 7000));
		assertTrue(cpu.summonHasSomethingToHit(drain));
	}

	@Test
	void aHelpfulSummonStillCountsP2sOwnForwards() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Ally", "Water", 3, 7000));
		CardData boost = makeSummon("Boost", "Water", 2, "Choose 1 Forward. It gains +4000 power until the end of the turn.");
		assertTrue(new ComputerPlayer(mw).summonHasSomethingToHit(boost));
	}

	// =========================================================================================
	// Leo 13-067L: "《1》《Dull》, remove X Kingdom Counters from Leo: Choose 1 Forward other than
	// Card Name Leo, Light or Dark in your Break Zone. If its cost is X, play it onto the field."
	//
	// Parsing + effect wiring. Both halves of the choice were lost. The exclusion clause names a
	// card and then two Elements, and only the card had a place in the pattern — so the comma
	// after "Leo" became the followup separator, which carried "Light or Dark" and the whole
	// "in your Break Zone" into the followup. The choice then read the *field*. And the cost
	// condition had no handler, so the generic play-onto-field followup ran instead and played the
	// chosen card whatever it cost — the same for Lenna 12-109L, Zemus 5-108L, Ifalna 20-067R and
	// Maquis the Phantasm 17-115R, which print the same sentence.
	// =========================================================================================

	private static final String LEO_13_067L_EFFECT =
			"Choose 1 Forward other than Card Name Leo, Light or Dark in your Break Zone. "
			+ "If its cost is X, play it onto the field. "
			+ "You can only use this ability during your turn and only once per turn.";

	// The cost half of this ability, the variable counter removal and the X it produces, is
	// covered by the Lenna 12-109L section further up, which Leo shares.

	@Test
	void leoSearchesHisOwnBreakZoneWithBothExclusionsApplied() {
		GameContext ctx = mock(GameContext.class);
		stubOwnBzHit(ctx);
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeForward("Terra", "Fire", 3, 7000));

		Consumer<GameContext> fn = ActionResolver.parse(LEO_13_067L_EFFECT, null, 3);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).selectCharactersFromBreakZone(
				eq(1), anyBoolean(), eq(false), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(),
				anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), eq("Leo"), anyBoolean(), eq("Light or Dark"), anyBoolean());
	}

	@Test
	void leoPlaysTheChosenForwardOnlyWhenItsCostIsExactlyX() {
		for (int cost : new int[] { 2, 3, 4 }) {
			GameContext ctx = mock(GameContext.class);
			ForwardTarget hit = stubOwnBzHit(ctx);
			when(ctx.p1BreakZoneCard(0)).thenReturn(makeForward("Terra", "Fire", cost, 7000));

			ActionResolver.parse(LEO_13_067L_EFFECT, null, 3).accept(ctx);

			if (cost == 3) verify(ctx).playTargetOntoField(hit);
			else           verify(ctx, never()).playTargetOntoField(any());
		}
	}

	@Test
	void theElementExclusionReadsAnOrListAsWellAsAnAndList() {
		// "Light or Dark" here; "Light and Dark" is how the other spelling of this constraint prints.
		CardData light = makeForward("Cecil", "Light", 3, 7000);
		CardData dark  = makeForward("Golbez", "Dark", 3, 7000);
		CardData fire  = makeForward("Terra", "Fire", 3, 7000);
		assertFalse(CardFilters.meetsElementExclusion(light, "Light or Dark"));
		assertFalse(CardFilters.meetsElementExclusion(dark,  "Light or Dark"));
		assertTrue (CardFilters.meetsElementExclusion(fire,  "Light or Dark"));
	}

	// =========================================================================================
	// "Other than Light or Dark" on a Break Zone choice, on a real board: Leo 13-067L above, and
	// the spelling with no card name in front — Meia 11-101H, Lenna 3-144L, Golbez 17-140S and
	// Refia 26-129R.
	//
	// The Break Zone filter was handed the excluded Elements and never applied them, which the
	// mock tests above cannot see. And with no "Card Name" ahead of it, the choose pattern took
	// "Light or Dark" as the name of a card nobody has. PR-110 Lightning's "other than Lightning"
	// stays a name: it is her own.
	// =========================================================================================

	private static final String MEIA_11_101H_EFFECT =
			"choose 1 Character other than Light or Dark in your Break Zone. Add it to your hand.";

	/** Resolves {@code text} from P2's seat, where the CPU chooses, under {@code source}. */
	private static void resolveSourcedAsP2(MainWindow mw, CardData source, String text, int x) {
		Consumer<GameContext> effect = ActionResolver.parse(text, source, x);
		assertNotNull(effect, text);
		mw.currentAbilitySource = source;
		mw.currentAbilitySourceIsP1 = false;
		try { effect.accept(mw.buildGameContext(false)); } finally { mw.currentAbilitySource = null; }
	}

	private static void putInP2Bz(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
	}

	@Test
	void leoNeverPlaysALightOrDarkForwardFromTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData leo = makeForward("Leo", "Fire", 4, 8000);
		putInP2Bz(mw, makeForward("Cecil", "Light", 3, 7000), makeForward("Golbez", "Dark", 3, 7000));

		resolveSourcedAsP2(mw, leo, LEO_13_067L_EFFECT, 3);
		assertTrue(mw.p2ForwardCards.isEmpty(), "both cost X, both excluded");

		CardData terra = makeForward("Terra", "Fire", 3, 7000);
		putInP2Bz(mw, terra);
		resolveSourcedAsP2(mw, leo, LEO_13_067L_EFFECT, 3);
		assertEquals(List.of(terra), mw.p2ForwardCards);
	}

	@Test
	void meiaAddsOnlyACharacterOfAnotherElementToHand() {
		MainWindow mw = new MainWindow();
		CardData meia = makeForward("Meia", "Lightning", 3, 7000);
		putInP2Bz(mw, makeForward("Cecil", "Light", 3, 7000), makePlainBackup("Kuja", "Dark", 2));

		resolveSourcedAsP2(mw, meia, MEIA_11_101H_EFFECT, 0);
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "\"Light or Dark\" names two Elements, not a card");

		CardData rydia = makePlainBackup("Rydia", "Water", 2);
		putInP2Bz(mw, rydia);
		resolveSourcedAsP2(mw, meia, MEIA_11_101H_EFFECT, 0);
		assertEquals(List.of(rydia), mw.gameState.getP2Hand());
	}

	@Test
	void anOtherThanClauseIsReadAsElementsOnlyWhenItNamesNoCard() {
		TargetSpec meia = ActionResolver.targetSpec(MEIA_11_101H_EFFECT, makeForward("Meia", "Lightning", 3, 7000));
		assertNull(meia.excludeName());
		assertEquals("Light or Dark", meia.excludeElement());

		TargetSpec ownName = ActionResolver.targetSpec(
				"Choose 1 Forward other than Lightning. You may return it to its owner's hand.",
				makeForward("Lightning", "Light", 4, 7000));
		assertEquals("Lightning", ownName.excludeName(), "PR-110 Lightning means herself");
		assertNull(ownName.excludeElement());

		TargetSpec cardName = ActionResolver.targetSpec("Choose 1 Forward other than Card Name Lightning. Dull it.",
				makeForward("Snow", "Water", 3, 7000));
		assertEquals("Lightning", cardName.excludeName(), "printed as a card name");
		assertNull(cardName.excludeElement());
	}

	// =========================================================================================
	// The CPU's choice among its own cards when the choice spends them: "Choose 1 Character you
	// control. Break it." (Delita 1-112R) and its kin, and a type-based "Put 1 Backup into the
	// Break Zone:" cost (Mystic 1-096C). Both are paid with the CPU's cheapest card by printed
	// cost, and with the card whose ability is asking only when nothing else is eligible
	// (MainWindow.aiCheapestOwnTargets). Graff 25-116H's section in LimitBehaviorTest covers a
	// choice made as an ability goes on the Stack. These cover the reading of the text, a choice
	// made as the effect resolves, and the cost.
	//
	// A blink is the other own-side pick with a rule of its own: "Remove it from the game. Then,
	// play the removed Forward onto the field dull." (Rinoa 6-041L). It pays off only through
	// what triggers on the way back, so the CPU blinks the card with an enters-the-field ability
	// that would trigger again and is more than a price, and never an LB card, which the trip
	// sends to the LB deck (MainWindow.aiBestOwnBlinkTargets).
	// =========================================================================================

	private static final String RINOA_6_041L_EFFECT = "choose 1 Forward other than Rinoa you control. "
			+ "Remove it from the game. Then, play the removed Forward onto the field dull.";

	@Test
	void aChoiceSpendsItsPickWhenTheNextSentenceTakesItForGood() {
		for (String spends : List.of(
				"choose 1 Forward you control. Remove it from the game.",                       // Graff 25-116H
				"choose 1 Character you control. Break it.",                                    // Delita 1-112R
				"choose 1 Character you control. Remove it from the game. Draw 2 cards.",       // Sephiroth 29-087L
				"choose 1 Backup you control. You may remove it from the game. If you do so, "  // Fordola 8-147S
						+ "Fordola gains +1000 power, Haste, First Strike and Brave."))
			assertTrue(ActionResolver.chooseEffectSpendsTarget(spends), spends);
		for (String keeps : List.of(
				"choose 1 Forward other than Rinoa you control. Remove it from the game. "    // Rinoa 6-041L
						+ "Then, play the removed Forward onto the field dull.",
				"Choose 1 Job Sky Pirate you control. Remove it from the game. "              // Kytes 15-047R
						+ "Play it onto the field at the end of the turn.",
				"Choose 1 Forward you control. Dull it. It cannot be broken this turn.",       // Titan 1-110C
				"Choose 1 Forward you control. It gains +2000 power until the end of the turn."))
			assertFalse(ActionResolver.chooseEffectSpendsTarget(keeps), keeps);
	}

	@Test
	void resolvingABreakOfItsOwnTheCpuGivesUpItsCheapestCharacter() {
		MainWindow mw = new MainWindow();
		CardData delita = makeForward("Delita", "Earth", 3, 9000);
		CardData dear   = makeForward("Dear", "Earth", 4, 8000);
		CardData aide   = makePlainBackup("Aide", "Earth", 1);
		placeP2Forward(mw, delita);
		placeP2Forward(mw, dear);
		mw.gameState.getIdentity().put(aide, false);
		TestCards.placeP2Backup(mw, aide);

		resolveSourcedAsP2(mw, delita, "Choose 1 Character you control. Break it.", 0);

		assertEquals(List.of(aide), mw.gameState.getP2BreakZone(), "cost 1; a Backup counts as a Character");
		assertTrue(mw.p2ForwardCards.containsAll(List.of(delita, dear)));
	}

	@Test
	void resolvingABreakOfItsOwnTheCpuSparesTheCardAsking() {
		MainWindow mw = new MainWindow();
		CardData delita = makeForward("Delita", "Earth", 3, 9000);
		CardData dear   = makeForward("Dear", "Earth", 4, 8000);
		placeP2Forward(mw, delita);
		placeP2Forward(mw, dear);

		resolveSourcedAsP2(mw, delita, "Choose 1 Character you control. Break it.", 0);

		assertEquals(List.of(dear), mw.gameState.getP2BreakZone(), "Delita is cheaper, and the one asking");
	}

	@Test
	void theCpuPaysAPutABackupCostWithItsCheapestBackup() {
		// It used to hand this choice to the human's on-board picker.
		MainWindow mw = new MainWindow();
		CardData mystic = makeForwardWithText("Mystic", "Earth", 2, 3000,
				"Put 1 Backup into the Break Zone: Mystic gains +3000 power until the end of the turn.");
		placeP2Forward(mw, mystic);
		CardData dear  = makePlainBackup("Dear", "Earth", 5);
		CardData cheap = makePlainBackup("Cheap", "Earth", 2);
		for (CardData b : List.of(dear, cheap)) {
			mw.gameState.getIdentity().put(b, false);
			TestCards.placeP2Backup(mw, b);
		}

		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(mystic.actionAbilities().get(0), mystic,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0));

		assertEquals(List.of(cheap), mw.gameState.getP2BreakZone());
		assertSame(dear, mw.p2BackupCards[0]);
	}

	@Test
	void aBlinkIsARemovalPlayedStraightBack() {
		for (String blinks : List.of(
				RINOA_6_041L_EFFECT,
				"choose 1 Forward you control. Remove it from the game. Then, play the removed Forward "  // Unei 10-023H
						+ "onto the field dull",
				"Choose 1 Job Sky Pirate you control. Remove it from the game. "                         // Kytes 15-047R
						+ "Play it onto the field at the end of the turn."))
			assertTrue(ActionResolver.chooseEffectBlinksTarget(blinks), blinks);
		for (String not : List.of(
				"choose 1 Forward you control. Remove it from the game. When you do so, choose 1 Forward in "  // Hojo 14-072R
						+ "your Break Zone with a cost inferior to that of the removed Forward. Play it onto the field.",
				"choose 1 Forward you control. Remove it from the game."))                                     // Graff 25-116H
			assertFalse(ActionResolver.chooseEffectBlinksTarget(not), not);
	}

	@Test
	void anEntryAbilityIsReadAsOnlyAPriceWhenNothingFollowsThePrice() {
		for (String price : List.of(
				"choose 1 Character you control. Break it.",                                       // Delita 1-112R
				"choose 1 Character you control. Return it to its owner's hand.",                   // Tidus 7-117C
				"Dadaluma deals you 1 point of damage.",                                             // 11-011R
				"discard 2 cards.",                                                                  // Tifa 20-077L
				"your opponent gains control of Leon."))                                             // Leon 6-063H
			assertTrue(ActionResolver.effectIsOnlyAPrice(price), price);
		for (String payoff : List.of(
				"choose 1 Character you control. Remove it from the game. Draw 2 cards.",          // Sephiroth 29-087L
				"choose 1 Forward of cost 3 or less opponent controls. Break it. Kuja deals you 1 point of damage.",
				"draw 1 card."))
			assertFalse(ActionResolver.effectIsOnlyAPrice(payoff), payoff);
	}

	@Test
	void theCpuBlinksTheForwardWhoseEntryAbilityPaysOff() throws Exception {
		MainWindow mw = new MainWindow();
		CardData rinoa  = makeForward("Rinoa", "Ice", 4, 7000);
		CardData plain  = makeForward("Plain", "Ice", 6, 9000);
		CardData drawer = makeForwardWithText("Drawer", "Ice", 2, 5000, "When Drawer enters the field, draw 1 card.");
		mw.suppressAutoAbilityForNextCards = 3;   // the board, without its arrivals
		for (CardData c : List.of(rinoa, plain, drawer)) placeP2Forward(mw, c);
		assertTrue(mw.gameState.getStack().isEmpty());

		// On the EDT, as in the game: the return from the removed zone holds the card's enter
		// triggers until its animation has run, which the second pass lets it do.
		SwingUtilities.invokeAndWait(() -> resolveSourcedAsP2(mw, rinoa, RINOA_6_041L_EFFECT, 0));
		SwingUtilities.invokeAndWait(() -> { });

		int d = mw.p2ForwardCards.indexOf(drawer);
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(d), "Drawer made the trip and came back dull");
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(plain)),
				"the dearer Forward has nothing to trigger on the way back");
		assertEquals(1, mw.gameState.getStack().size());
		assertSame(drawer, mw.gameState.peekStack().source(), "its draw triggered again");
	}

	@Test
	void theCpuPassesOverAnEntryAbilityThatIsOnlyAPriceOrWouldNotTrigger() {
		MainWindow mw = new MainWindow();
		CardData rinoa  = makeForward("Rinoa", "Ice", 4, 7000);
		CardData delita = makeForwardWithText("Delita", "Earth", 3, 9000,
				"When Delita enters the field, choose 1 Character you control. Break it.");
		CardData kain   = makeForwardWithText("Kain", "Wind", 5, 8000,
				"When Kain enters the field from your hand, draw 1 card.");
		CardData plain  = makeForward("Plain", "Ice", 4, 7000);
		mw.suppressAutoAbilityForNextCards = 4;   // the board, without its arrivals
		for (CardData c : List.of(rinoa, delita, kain, plain)) placeP2Forward(mw, c);

		resolveSourcedAsP2(mw, rinoa, RINOA_6_041L_EFFECT, 0);

		assertEquals(CardState.DULL, mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(plain)),
				"cheaper than Kain, whose draw a blink cannot trigger, and not Delita, who would break a card again");
		for (CardData c : List.of(delita, kain))
			assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(c)), c.name());
	}

	/** An LB Forward whose enters-the-field ability draws a card — the blink a player would want. */
	private static CardData makeDrawingLbForward(String name) {
		String text = "When " + name + " enters the field, draw 1 card.";
		return new CardData(null, name, "Lightning", 4, 8000, "Forward", true, 2, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	/** P1's Rinoa blinks P1's Forward at {@code idx}, on the EDT as in the game, with the animation let run. */
	private static void blinkAsP1(MainWindow mw, CardData rinoa, int idx) throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			GameContext ctx = mw.buildGameContext(true);
			ctx.preloadTargets(List.of(new ForwardTarget(true, idx, ForwardTarget.CardZone.FORWARD)));
			mw.currentAbilitySource = rinoa;
			mw.currentAbilitySourceIsP1 = true;
			try { ActionResolver.parse(RINOA_6_041L_EFFECT, rinoa).accept(ctx); }
			finally { mw.currentAbilitySource = null; }
		});
		SwingUtilities.invokeAndWait(() -> { });
	}

	/** {@code card} already in P1's removed-from-game zone, from some earlier effect. */
	private static CardData removedEarlierByP1(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, true);
		mw.gameState.addToPermanentRfp(card);
		return card;
	}

	@Test
	void aBlinkedLbCardLeavesTheFieldAndNothingComesBack() throws Exception {
		MainWindow mw = new MainWindow();
		CardData rinoa   = makeForward("Rinoa", "Ice", 4, 7000);
		CardData lb      = makeDrawingLbForward("Lightning");
		CardData earlier = removedEarlierByP1(mw, makeForward("Earlier", "Fire", 3, 7000));
		mw.suppressAutoAbilityForNextCards = 2;   // the board, without its arrivals
		placeP1Forward(mw, rinoa);
		placeP1Forward(mw, lb);
		// Cast from the LB deck, which turned it face up. The deck list holds every LB card all
		// game; face up is the spent mark on its slot.
		mw.gameState.getP1LbDeck().add(lb);
		mw.spentLbIndices.add(0);

		blinkAsP1(mw, rinoa, mw.p1ForwardCards.indexOf(lb));

		assertEquals(List.of(rinoa), mw.p1ForwardCards, "it left, and nothing came in its place");
		assertEquals(List.of(lb), mw.gameState.getP1LbDeck(), "rule 15.2.8.4.1: back to the LB deck");
		assertEquals(Set.of(0), mw.spentLbIndices, "still face up, so it cannot be cast again");
		assertEquals(List.of(earlier), mw.gameState.getP1PermanentRfp(), "the card removed earlier stays removed");
		assertTrue(mw.gameState.getStack().isEmpty(), "and no enter-the-field ability triggered");
	}

	@Test
	void aBlinkReturnsTheCardItRemovedRatherThanTheLastOneRemoved() throws Exception {
		MainWindow mw = new MainWindow();
		CardData rinoa   = makeForward("Rinoa", "Ice", 4, 7000);
		CardData ally    = makeForward("Ally", "Ice", 3, 6000);
		CardData earlier = removedEarlierByP1(mw, makeForward("Earlier", "Fire", 3, 7000));
		placeP1Forward(mw, rinoa);
		placeP1Forward(mw, ally);

		blinkAsP1(mw, rinoa, mw.p1ForwardCards.indexOf(ally));

		assertEquals(List.of(rinoa, ally), mw.p1ForwardCards);
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(1), "onto the field dull");
		assertEquals(List.of(earlier), mw.gameState.getP1PermanentRfp());
	}

	@Test
	void theCpuNeverBlinksAnLbCardWhileAnotherForwardIsEligible() {
		MainWindow mw = new MainWindow();
		CardData rinoa = makeForward("Rinoa", "Ice", 4, 7000);
		CardData lb = makeDrawingLbForward("Lightning");
		CardData plain = makeForward("Plain", "Ice", 4, 7000);
		mw.suppressAutoAbilityForNextCards = 3;   // the board, without its arrivals
		for (CardData c : List.of(rinoa, lb, plain)) placeP2Forward(mw, c);
		mw.gameState.getP2LbDeck().add(lb);

		resolveSourcedAsP2(mw, rinoa, RINOA_6_041L_EFFECT, 0);

		assertTrue(mw.p2ForwardCards.contains(lb), "the trip would end in the LB deck");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(plain)));
	}

	// -----------------------------------------------------------------------------------------
	// The other own-side picks (GameContext.AiOwnPick): a return to hand is a save for a card the
	// opponent's Stack entry is aimed at and otherwise a price paid with the cheapest; a shield
	// goes to what is threatened, then to what is in battle, then to the dearest; a buff to what
	// is in battle, then to the strongest, and "Activate it." to a dull card; and an "up to"
	// choice that would give a card up takes none.
	// -----------------------------------------------------------------------------------------

	private static final String TIDUS_7_117C_EFFECT = "choose 1 Character you control. Return it to its owner's hand.";

	/** P1's "Choose 1 Forward. Break it." waiting on the Stack, aimed at {@code target} on P2's row. */
	private static void p1BreakAimedAt(MainWindow mw, CardData target) {
		CardData caster = makeForwardWithText("Caster", "Fire", 3, 5000, "《1》: Choose 1 Forward. Break it.");
		mw.gameState.pushStack(new StackEntry(caster, caster.actionAbilities().get(0), true, 0,
				List.of(new ForwardTarget(false, mw.p2ForwardCards.indexOf(target), ForwardTarget.CardZone.FORWARD))));
	}

	@Test
	void aReturnOfItsOwnIsPaidWithTheCheapestAndNotTheCardAsking() {
		MainWindow mw = new MainWindow();
		CardData tidus = makeForward("Tidus", "Water", 4, 9000);
		CardData dear  = makeForward("Dear", "Water", 5, 8000);
		CardData aide  = makePlainBackup("Aide", "Water", 1);
		placeP2Forward(mw, tidus);
		placeP2Forward(mw, dear);
		mw.gameState.getIdentity().put(aide, false);
		TestCards.placeP2Backup(mw, aide);

		resolveSourcedAsP2(mw, tidus, TIDUS_7_117C_EFFECT, 0);

		assertEquals(List.of(aide), mw.gameState.getP2Hand(), "the cheapest; Tidus would undo his own arrival");
	}

	/** P2's own Forwards and Backups as selection targets. */
	private static List<ForwardTarget> p2Own(MainWindow mw) {
		List<ForwardTarget> out = new ArrayList<>();
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) out.add(new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD));
		for (int i = 0; i < mw.p2BackupCards.length; i++)
			if (mw.p2BackupCards[i] != null) out.add(new ForwardTarget(false, i, ForwardTarget.CardZone.BACKUP));
		return out;
	}

	@Test
	void aReturnOfItsOwnSavesTheCardTheOpponentIsAimingAt() {
		// The pick itself, against the Stack: P1's break aimed at Dear makes the return a save.
		MainWindow mw = new MainWindow();
		CardData tidus = makeForward("Tidus", "Water", 4, 9000);
		CardData dear  = makeForward("Dear", "Water", 5, 8000);
		CardData aide  = makePlainBackup("Aide", "Water", 1);
		placeP2Forward(mw, tidus);
		placeP2Forward(mw, dear);
		mw.gameState.getIdentity().put(aide, false);
		TestCards.placeP2Backup(mw, aide);

		assertEquals(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP)),
				mw.aiOwnBounceTargets(p2Own(mw), 1, tidus), "nothing threatened: the cheapest, as a price");
		p1BreakAimedAt(mw, dear);
		assertEquals(List.of(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)),
				mw.aiOwnBounceTargets(p2Own(mw), 1, tidus), "Dear, pulled back out of the break's way");
	}

	@Test
	void tidusArrivingUnderABreakSavesTheForwardItIsAimedAt() {
		// The same save through the game: Tidus arrives while P1's break waits beneath, his trigger
		// chooses as it goes on the Stack above it (with the Stack window held shut meanwhile, or the
		// break would resolve right there), and the break then finds Dear gone.
		MainWindow mw = new MainWindow();
		CardData dear = makeForward("Dear", "Water", 5, 8000);
		CardData aide = makePlainBackup("Aide", "Water", 1);
		placeP2Forward(mw, dear);
		mw.gameState.getIdentity().put(aide, false);
		TestCards.placeP2Backup(mw, aide);
		p1BreakAimedAt(mw, dear);

		placeP2Forward(mw, makeForwardWithText("Tidus", "Water", 4, 9000,
				"When Tidus enters the field, " + TIDUS_7_117C_EFFECT));
		assertEquals(2, mw.gameState.stackSize(), "Tidus's trigger above the break");
		mw.resolveTopOfStack();   // the trigger, then the break the CPU passes on

		assertEquals(List.of(dear), mw.gameState.getP2Hand(), "pulled back out of the break's way");
		assertTrue(mw.gameState.getStack().isEmpty());
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "the break found nothing");
	}

	/** Bismarck, Lord of the Mists 14-042L's end-of-turn return, on P2's field beside a Wind ally. */
	private static CardData bismarckBeside(MainWindow mw, CardData ally) {
		CardData bismarck = makeForwardWithText("Bismarck", "Wind", 5, 9000, "At the end of each of your turns, "
				+ "choose up to 1 Wind Character you control. Return it to its owner's hand.");
		placeP2Forward(mw, bismarck);
		placeP2Forward(mw, ally);
		return bismarck;
	}

	@Test
	void anUpToReturnOfItsOwnTakesNothing() {
		MainWindow mw = new MainWindow();
		bismarckBeside(mw, makeForward("Ally", "Wind", 2, 5000));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		resolveStack(mw);

		assertTrue(mw.gameState.getP2Hand().isEmpty(), "nothing given up that does not have to be");
	}

	@Test
	void aShieldOfItsOwnGoesToTheDearestUnlessAnotherIsThreatened() {
		// Titan 1-110C: "Choose 1 Forward you control. Dull it. It cannot be broken this turn."
		String titan = "Choose 1 Forward you control. Dull it. It cannot be broken this turn.";
		MainWindow mw = new MainWindow();
		CardData dear  = makeForward("Dear", "Earth", 5, 9000);
		CardData cheap = makeForward("Cheap", "Earth", 2, 5000);
		placeP2Forward(mw, dear);
		placeP2Forward(mw, cheap);

		resolveSourcedAsP2(mw, makeSummon("Titan", "Earth", 2, titan), titan, 0);
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "nothing threatened: the dearest");

		// The pick against the Stack, for the reason the return test above gives.
		p1BreakAimedAt(mw, cheap);
		assertEquals(List.of(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)),
				mw.aiBestOwnShieldTargets(p2Own(mw), 1), "what the break is aimed at");
	}

	@Test
	void aBuffOfItsOwnGoesToTheForwardInBattleAndOtherwiseTheStrongest() {
		String buff = "Choose 1 Forward you control. It gains +2000 power until the end of the turn.";
		for (boolean battle : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData big   = makeForward("Big", "Fire", 5, 8000);
			CardData small = makeForward("Small", "Fire", 2, 5000);
			placeP2Forward(mw, big);
			placeP2Forward(mw, small);
			if (battle) mw.p2DeclaredAttackers.add(small);

			resolveSourcedAsP2(mw, makeSummon("Boost", "Fire", 1, buff), buff, 0);

			CardData boosted = battle ? small : big;
			assertEquals(2000, mw.p2ForwardPowerBoost.get(mw.p2ForwardCards.indexOf(boosted)),
					battle ? "the one attacking" : "out of battle: the strongest");
		}
	}

	@Test
	void anActivationOfItsOwnGoesToADullForward() {
		MainWindow mw = new MainWindow();
		CardData active = makeForward("Active", "Ice", 5, 9000);
		CardData dull   = makeForward("Dull", "Ice", 2, 5000);
		placeP2Forward(mw, active);
		placeP2Forward(mw, dull);
		mw.p2ForwardStates.set(1, CardState.DULL);
		String activate = "Choose 1 Forward you control. Activate it.";

		resolveSourcedAsP2(mw, makeSummon("Wake", "Ice", 1, activate), activate, 0);

		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(1));
	}

	// =========================================================================================
	// Vallaide 22-020R: "《1》: Choose 1 Forward. It gains \"When this Forward is dealt damage,
	// break this Forward.\" until the end of the turn."
	//
	// Effect wiring + board behaviour. The choose header parsed and the grant did not, so the
	// ability logged "followup not yet implemented" and the chosen Forward walked away unharmed.
	// The grant watches the receiving side of any damage at all, which is what separates it from
	// the Breaktouch grant beside it: that one watches the Forward that *deals* battle damage.
	// =========================================================================================


	@Test
	void vallaideArmsTheChosenForwardRatherThanShieldingIt() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(fwd(false, 0))));

		Consumer<GameContext> fn = ActionResolver.parse(VALLAIDE_22_020R_ABILITY, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).grantBreakWhenDealtDamage(fwd(false, 0));
		verify(ctx, never()).shieldBreaktouchBattle(any());
	}

	@Test
	void anArmedForwardBreaksOnAnyAmountOfAbilityDamage() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Sephiroth", "Dark", 7, 10000);
		placeP2Forward(mw, victim);
		mw.buildGameContext(true).grantBreakWhenDealtDamage(fwd(false, 0));

		mw.applyDamageToForward(false, 0, 1000, true, false);

		assertTrue(mw.p2ForwardCards.isEmpty(), "1000 damage on a 10000 Forward is still damage");
		assertEquals(List.of(victim), mw.gameState.getP2BreakZone());
	}

	@Test
	void anArmedForwardBreaksOnCombatDamageItSurvived() {
		// The armed Forward attacks into a blocker far too small to kill it, so the only thing
		// that can break it is the grant. Run twice: once armed, once not.
		for (boolean armed : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData attacker = makeForward("Big", "Fire", 5, 9000);
			CardData blocker  = makeForward("Chip", "Earth", 1, 3000);
			placeP1Forward(mw, attacker);
			placeP2Forward(mw, blocker);
			if (armed) mw.buildGameContext(true).grantBreakWhenDealtDamage(fwd(true, 0));

			mw.resolveCombat(attacker, true, 0, blocker, false, 0);

			assertEquals(armed ? List.of() : List.of(attacker), mw.p1ForwardCards,
					armed ? "3000 is not lethal to 9000, but it is damage"
					      : "unarmed, the same blow leaves it standing");
			assertTrue(mw.p2ForwardCards.isEmpty(), "the blocker died to the attacker's power either way");
		}
	}

	@Test
	void cannotBeBrokenStillSavesAnArmedForward() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Sephiroth", "Dark", 7, 10000);
		placeP2Forward(mw, victim);
		GameContext ctx = mw.buildGameContext(true);
		ctx.grantBreakWhenDealtDamage(fwd(false, 0));
		ctx.shieldCannotBeBroken(fwd(false, 0));

		mw.applyDamageToForward(false, 0, 1000, true, false);

		assertEquals(List.of(victim), mw.p2ForwardCards, "this is a break, and the shield answers breaks");
	}

	@Test
	void theGrantIsDroppedWhenTheTurnEnds() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Sephiroth", "Dark", 7, 10000);
		placeP2Forward(mw, victim);
		mw.buildGameContext(true).grantBreakWhenDealtDamage(fwd(false, 0));

		mw.turnPhases().runEndPhase(false, () -> { });
		mw.applyDamageToForward(false, 0, 1000, true, false);

		assertEquals(List.of(victim), mw.p2ForwardCards, "the grant only lasted the turn");
	}

	// =========================================================================================
	// Gogo 9-107C: "《0》: Choose 1 Forward opponent controls. Gogo gains his/her action abilities
	// until the end of the turn."
	//
	// Effect wiring + board behaviour. The followup had no handler, so the ability chose a Forward
	// and did nothing with it. The borrowed abilities go into the same until-end-of-turn grant map
	// the menu already reads, with their text re-pointed at Gogo the way his Mimic re-points a
	// copied special — an ability that names its own card would otherwise act on the donor still
	// standing across the table.
	// =========================================================================================

	private static final String GOGO_9_107C_ABILITY =
			"Choose 1 Forward opponent controls. Gogo gains his/her action abilities until the end "
			+ "of the turn. You can only use this ability once per turn.";

	/** A donor with one plain action ability that names itself, and one Special. */
	private static CardData makeAbilityDonor() {
		return makeForwardWithText("Tidus", "Water", 3, 7000,
				"《1》: Activate Tidus. Tidus gains +1000 power until the end of the turn."
				+ "[[br]][[s]]Blitz Ace[[/]] 《S》《Dull》: Choose 1 Forward. Break it.");
	}

	@Test
	void gogoBorrowsTheChosenForwardsAbilitiesRatherThanTheOtherWayRound() {
		CardData gogo = makeForward("Gogo", "Water", 3, 7000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(fwd(false, 0))));

		Consumer<GameContext> fn = ActionResolver.parse(GOGO_9_107C_ABILITY, gogo);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).gainTargetActionAbilitiesUntilEndOfTurn(gogo, fwd(false, 0));
	}

	@Test
	void theBorrowedAbilityIsRePointedAtGogo() {
		MainWindow mw = new MainWindow();
		CardData gogo  = makeForward("Gogo", "Water", 3, 7000);
		CardData donor = makeAbilityDonor();
		placeP1Forward(mw, gogo);
		placeP2Forward(mw, donor);

		mw.buildGameContext(true).gainTargetActionAbilitiesUntilEndOfTurn(gogo, fwd(false, 0));

		List<ActionAbility> gained = mw.p1TempGrantedAbilities.get(gogo);
		assertEquals(1, gained.size(), "the Special is a different kind of ability and is not gained");
		assertEquals("Activate Gogo. Gogo gains +1000 power until the end of the turn.",
				gained.get(0).effectText());
		assertEquals(List.of(""), gained.get(0).cpCost(), "the printed cost comes with it");
		assertNull(mw.p2TempGrantedAbilities.get(donor), "the donor keeps what it had and gains nothing");
	}

	@Test
	void theBorrowedAbilitiesAreDroppedWhenTheTurnEnds() {
		MainWindow mw = new MainWindow();
		CardData gogo = makeForward("Gogo", "Water", 3, 7000);
		placeP1Forward(mw, gogo);
		placeP2Forward(mw, makeAbilityDonor());
		mw.buildGameContext(true).gainTargetActionAbilitiesUntilEndOfTurn(gogo, fwd(false, 0));
		assertFalse(mw.p1TempGrantedAbilities.isEmpty());

		mw.clearBackupForwardState();

		assertTrue(mw.p1TempGrantedAbilities.isEmpty());
	}

	@Test
	void aDonorWithNoActionAbilitiesLendsNothing() {
		MainWindow mw = new MainWindow();
		CardData gogo = makeForward("Gogo", "Water", 3, 7000);
		placeP1Forward(mw, gogo);
		placeP2Forward(mw, makeForward("Vanille", "Light", 2, 5000));

		mw.buildGameContext(true).gainTargetActionAbilitiesUntilEndOfTurn(gogo, fwd(false, 0));

		assertTrue(mw.p1TempGrantedAbilities.isEmpty());
	}

	// =========================================================================================
	// Kimahri 1-102H, Ronso Rage: "Choose 1 Forward opponent controls. Kimahri gains its Special
	// Ability until the end of the turn. You can use this ability without paying any cost but only
	// once."
	//
	// Effect wiring. The copy itself already worked; what it copied was the donor's text verbatim,
	// so a Special naming its own card acted on the donor rather than on Kimahri — Tidus's
	// "Activate Tidus" activated the Tidus still standing across the table. Re-pointed through the
	// same rewrite Gogo's Mimic and Clive's borrowed Eikon specials use.
	// =========================================================================================

	private static final String KIMAHRI_1_102H_ABILITY =
			"Choose 1 Forward opponent controls. Kimahri gains its Special Ability until the end of "
			+ "the turn. You can use this ability without paying any cost but only once.";

	/** A donor with one self-naming Special and one ordinary action ability. */
	private static CardData makeSpecialDonor() {
		return makeForwardWithText("Tidus", "Water", 3, 7000,
				"\u300a1\u300b: Choose 1 Forward. Deal it 1000 damage."
				+ "[[br]][[s]]Blitz Ace[[/]] \u300aS\u300b\u300aDull\u300b: Activate Tidus. "
				+ "Tidus gains +2000 power until the end of the turn.");
	}

	/** Runs Kimahri's ability against a mock that offers the donor as the only choice. */
	private static List<ActionAbility> kimahriCopies(CardData kimahri, CardData donor) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(fwd(false, 0))));
		when(ctx.p2Forward(0)).thenReturn(donor);

		Consumer<GameContext> fn = ActionResolver.parse(KIMAHRI_1_102H_ABILITY, kimahri);
		assertNotNull(fn);
		fn.accept(ctx);

		ArgumentCaptor<ActionAbility> copied = ArgumentCaptor.forClass(ActionAbility.class);
		verify(ctx, atLeast(0)).grantCopiedSpecialAbilityFreeOnce(eq(kimahri), copied.capture());
		return copied.getAllValues();
	}

	@Test
	void kimahriCopiesOnlyTheSpecialAndRePointsItAtHimself() {
		List<ActionAbility> copies = kimahriCopies(makeForward("Kimahri", "Earth", 4, 8000), makeSpecialDonor());

		assertEquals(1, copies.size(), "the donor's plain action ability is not a Special");
		assertEquals("Blitz Ace", copies.get(0).abilityName());
		assertEquals("Activate Kimahri. Kimahri gains +2000 power until the end of the turn.",
				copies.get(0).effectText());
	}

	@Test
	void aDonorSpecialThatNamesNobodyIsCopiedUnchanged() {
		CardData donor = makeForwardWithText("Squall", "Ice", 3, 7000,
				"[[s]]Renzokuken[[/]] \u300aS\u300b: Choose 1 Forward. Deal it 7000 damage.");
		List<ActionAbility> copies = kimahriCopies(makeForward("Kimahri", "Earth", 4, 8000), donor);

		assertEquals(1, copies.size());
		assertEquals("Choose 1 Forward. Deal it 7000 damage.", copies.get(0).effectText());
	}

	@Test
	void kimahrisAbilityIsDescribedByItsOwnParserRatherThanAsAChoose() {
		// The name chain has always reported this parser; the description chain reached the
		// ChooseCharacter block first and reported "ChooseCharacter / ? + ?".
		CardData kimahri = makeForward("Kimahri", "Earth", 4, 8000);
		assertEquals("ChooseOppFwdGainsSpecialAbilityFreeOnce",
				ActionResolver.matchedPatternName(KIMAHRI_1_102H_ABILITY, kimahri));
		assertEquals("ChooseOppFwdGainsSpecialAbilityFreeOnce",
				ActionResolver.fullDescription(KIMAHRI_1_102H_ABILITY, kimahri));
	}

	// =========================================================================================
	// Lightning 1-141L, Army of One: "Until the end of the turn, Lightning gains Haste, First
	// Strike and "When Lightning attacks, choose up to 1 Forward opponent controls. If it is
	// possible, it must block Lightning this turn"."
	//
	// Effect wiring. The whole ability was being claimed by the choose chain, which find()s the
	// "choose up to 1 Forward opponent controls" printed *inside* the quotation: activating it
	// asked for a Forward there and then, granted nothing, and compelled nobody. Two gaps behind
	// that — the attack-trigger grant could not read the keywords the same sentence hands over, and
	// the compulsion is spelled with the attacker's name in it, which no followup read.
	// =========================================================================================

	private static final String LIGHTNING_1_141L_ABILITY =
			"Until the end of the turn, Lightning gains Haste, First Strike and \"When Lightning "
			+ "attacks, choose up to 1 Forward opponent controls. If it is possible, it must block "
			+ "Lightning this turn\".";
	private static final String LIGHTNING_1_141L_GRANTED = "When Lightning attacks, choose up to 1 Forward opponent "
			+ "controls. If it is possible, it must block Lightning this turn";

	@Test
	void armyOfOneGrantsTheKeywordsAndTheAttackTrigger() {
		CardData lightning = makeForward("Lightning", "Lightning", 6, 9000);
		Consumer<GameContext> fn = ActionResolver.parse(LIGHTNING_1_141L_ABILITY, lightning);
		assertNotNull(fn);

		GameContext ctx = mock(GameContext.class);
		fn.accept(ctx);

		verify(ctx).boostSourceForward(lightning, 0,
				EnumSet.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE));
		verify(ctx).grantSelfAutoAbilityUntilEndOfTurn(lightning, LIGHTNING_1_141L_GRANTED);
		// Nothing is chosen at activation — the choice belongs to the trigger, when she attacks.
		verify(ctx, never()).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void theGrantedTriggerCompelsTheChosenForwardToBlockLightning() {
		CardData lightning = makeForward("Lightning", "Lightning", 6, 9000);
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(LIGHTNING_1_141L_ABILITY, lightning).accept(ctx);

		verify(ctx).grantSelfAutoAbilityUntilEndOfTurn(lightning, LIGHTNING_1_141L_GRANTED);
		// The granted clause fires as Lightning's own auto ability, which resolves its effect so.
		List<AutoAbility> granted = CardData.parseAutoAbilities(LIGHTNING_1_141L_GRANTED);
		assertEquals("attacks", granted.get(0).trigger());
		Consumer<GameContext> trigger = ActionResolver.parse(granted.get(0).effectText(), lightning);

		GameContext atk = mock(GameContext.class);
		when(atk.consumePreloadedTargets()).thenReturn(null);
		when(atk.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(fwd(false, 0))));

		trigger.accept(atk);

		// Stored in the wording MainWindow's block rules read, the same one Dio 26-075C's grant uses.
		verify(atk).grantFieldAbilityUntilEndOfTurn(fwd(false, 0),
				"This Forward must block Lightning if possible.");
	}

	@Test
	void theBareFormOfTheAttackTriggerGrantStillParses() {
		// Heretical Knight Garland 9-061R prints the same grant without keywords.
		CardData garland = makeForward("Heretical Knight Garland", "Earth", 8, 9000);
		String text = "Until the end of the turn, Heretical Knight Garland gains \"When Heretical "
				+ "Knight Garland attacks, deal 6000 damage to all the Forwards opponent controls.\"";
		assertEquals("SelfGainsWhenAttacksEOT", ActionResolver.matchedPatternName(text, garland));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(text, garland).accept(ctx);
		verify(ctx).grantSelfAutoAbilityUntilEndOfTurn(garland,
				"When Heretical Knight Garland attacks, deal 6000 damage to all the Forwards opponent controls.");
		verify(ctx, never()).boostSourceForward(any(), anyInt(), any());
	}

	@Test
	void theGrantIsDeclinedWhenTheSentenceNamesSomeoneElse() {
		// The subject check keeps this parser off a sentence granting the trigger to another card:
		// every primitive it calls acts on the source, so a mismatch would buff the wrong Forward.
		// The text still parses — the choose chain claims it off the quotation, which is what it
		// did for Lightning herself before this parser could read her keywords.
		CardData snow = makeForward("Snow", "Lightning", 4, 8000);
		assertNotEquals("SelfGainsWhenAttacksEOT",
				ActionResolver.matchedPatternName(LIGHTNING_1_141L_ABILITY, snow));
	}

	// =========================================================================================
	// Gestahlian Empire Cid 11-026H: "\u300aDull\u300b: Choose 1 Monster you control. Select 1 Counter
	// placed on it, and place 1 additional Counter of the same type as the selected Counter on
	// that Monster."
	//
	// Effect wiring + board behaviour. The choose header parsed and the followup did not, so the
	// ability picked a Monster and logged "followup not yet implemented". Which counter is copied
	// is a decision rather than something the text names, so the primitive asks whenever the
	// Monster carries more than one kind — the mirror of the remove-one-counter effect.
	// =========================================================================================

	private static final String CID_11_026H_ABILITY =
			"Choose 1 Monster you control. Select 1 Counter placed on it, and place 1 additional "
			+ "Counter of the same type as the selected Counter on that Monster.";

	private static CardData makeCounterMonster(String name) {
		return new CardData(null, name, "Ice", 2, 5000, "Monster", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
	}

	@Test
	void cidChoosesAMonsterAndDuplicatesOneOfItsCounters() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		ForwardTarget hit = new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(hit)));

		Consumer<GameContext> fn = ActionResolver.parse(CID_11_026H_ABILITY, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).duplicateOneCounterOnTarget(hit);
		// Monsters only, and only the controller's own.
		verify(ctx).selectCharacters(eq(1), anyBoolean(), eq(false), eq(true), any(), any(),
				anyInt(), any(), anyInt(), any(), eq(false), eq(false), eq(true),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void theOnlyCounterTypeOnTheMonsterIsCopiedWithoutAsking() {
		MainWindow mw = new MainWindow();
		CardData monster = makeCounterMonster("Magitek Armor");
		mw.gameState.getIdentity().put(monster, true);
		mw.placeCardInMonsterZone(monster);
		mw.gameState.placeCounters(monster, "Magitek", 3);

		mw.buildGameContext(true).duplicateOneCounterOnTarget(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER));

		assertEquals(4, mw.gameState.getCounters(monster, "Magitek"));
	}

	@Test
	void aMonsterCarryingNoCountersHasNothingToCopy() {
		MainWindow mw = new MainWindow();
		CardData monster = makeCounterMonster("Magitek Armor");
		mw.gameState.getIdentity().put(monster, true);
		mw.placeCardInMonsterZone(monster);

		mw.buildGameContext(true).duplicateOneCounterOnTarget(
				new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER));

		assertTrue(mw.gameState.getCountersMap(monster).isEmpty(), "no type to copy — the effect fizzles");
	}

	// =========================================================================================
	// Tulien 21-072H: "\u300a0\u300b: Choose 1 Forward. Until the end of the turn, it gains "This Forward
	// must attack once per turn if possible." and "This Forward must block if possible.""
	//
	// Effect wiring + board behaviour. Both compulsions are spelled the way a printed field ability
	// spells them, which neither of the plain must-attack/must-block followups reads, and the
	// sentence never breaks — its only ". " sequences sit inside the quotations. So the whole
	// followup fell through to the unimplemented warning and the ability resolved as a bare target
	// selection. Read as one grant, beside Azul 23-077H's quoted-clause-plus-power-boost.
	// =========================================================================================

	private static final String TULIEN_21_072H_ABILITY =
			"Choose 1 Forward. Until the end of the turn, it gains \"This Forward must attack once "
			+ "per turn if possible.\" and \"This Forward must block if possible.\" "
			+ "You can only use this ability once per turn.";

	@Test
	void tulienHandsTheChosenForwardBothCompulsions() {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(fwd(false, 0))));

		Consumer<GameContext> fn = ActionResolver.parse(TULIEN_21_072H_ABILITY, null);
		assertNotNull(fn);
		fn.accept(ctx);

		verify(ctx).grantMustAttackOncePerTurnUntilEndOfTurn(fwd(false, 0));
		verify(ctx).setP2ForwardMustBlock(0);
	}

	@Test
	void bothCompulsionsLandOnTheBoardAndClearWithTheTurn() {
		MainWindow mw = new MainWindow();
		CardData victim = makeForward("Vaan", "Wind", 3, 7000);
		placeP1Forward(mw, victim);
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(fwd(true, 0)));

		ActionResolver.parse(TULIEN_21_072H_ABILITY, null).accept(ctx);

		assertTrue(mw.permanentMustAttackOncePerTurn.contains(victim));
		assertTrue(mw.p1MustBlock.contains(victim));
	}

	@Test
	void aTwoQuotedGrantIsDeclinedWhenAClauseNamesAnotherCard() {
		// The subject check the Azul branch applies, for the same reason: a clause naming a third
		// party is a different effect, and applying it to the grantee would compel the wrong card.
		// Declining leaves the ability visibly unhandled instead of silently doing the wrong thing.
		String text = "Choose 1 Forward. Until the end of the turn, it gains \"Tulien must attack "
				+ "once per turn if possible.\" and \"This Forward must block if possible.\"";
		assertEquals("ChooseCharacter / ?", ActionResolver.fullDescription(text, null));
	}

	@Test
	void theOlderOrderOfTheBlockClauseReadsTheSame() {
		// "If possible, this Forward must block." is how the other printings spell it.
		String text = "Choose 1 Forward. Until the end of the turn, it gains \"This Forward must "
				+ "attack once per turn if possible.\" and \"If possible, this Forward must block.\"";
		assertEquals("ChooseCharacter / MustAttackAndMustBlock",
				ActionResolver.fullDescription(text, null));
	}

    // =========================================================================================
    // Break-Zone self-play — naming the imperative without claiming the sentences it hides in
    //
    // "Play [Self] onto the field." parses (26-122H Ardyn and 30 other abilities reach that
    // parser). The parser matches with find(), and the corpus is full of longer sentences carrying
    // that phrase — "search for 1 Forward … and play it onto the field" — which parse() gives to an
    // earlier parser. The name follows the site parse() picked, so those keep the name of the
    // parser that runs them and Ardyn's own sentence is named for this one.
    // =========================================================================================

    private static final String ARDYN_26_122H_EFFECT =
            "Play Ardyn onto the field. When Ardyn enters the field, Ardyn deals you 1 point of damage. "
            + "You can only use this ability during your Main Phase and if Ardyn is in the Break Zone.";

    @Test
    void ardynsBreakZoneReplayIsNamedRatherThanReportedAsAQuestionMark() {
        CardData ardyn = makeForward("Ardyn", "Dark", 5, 9000);

        assertEquals("PlaySourceOntoField + DealPlayerDamageToSelf",
                ActionResolver.matchedPatternName(ARDYN_26_122H_EFFECT, ardyn));
        assertEquals("PlaySourceOntoField + DealPlayerDamageToSelf",
                ActionResolver.fullDescription(ARDYN_26_122H_EFFECT, ardyn),
                "both sentences named, so the parsing report no longer flags this ability");
    }

    @Test
    void aMidSentencePlayKeepsTheNameOfTheParserThatActuallyRunsIt() {
        // 17-009C Samurai. The rider is read as the added card's branch, not as a standalone
        // "play it onto the field", which PlaySourceOntoField would take for the source.
        CardData samurai = makeForward("Samurai", "Fire", 2, 5000);
        String text = "Choose 1 Job Standard Unit Forward in your Break Zone. Add it to your hand. "
                + "If it is a Fire Forward of cost 3 or less, play it onto the field instead.";

        assertEquals("ChooseCharacter / AddToHand + IfAddedCard(PlayOntoField)",
                ActionResolver.fullDescription(text, samurai));
    }

    // =========================================================================================

    // =========================================================================================
    // Porom 15-119L — a conditional rider on the Forward the first sentence already chose
    //
    // "Choose 1 Forward of cost 5 or less. It loses all abilities until the end of the turn. If 3
    // or more EXP Counters are placed on Porom, its power also becomes 1000 until the end of the
    // turn." The choose chain splits that into a primary followup and a secondary, and the
    // secondary's "its" is the Forward the primary chose while the counters counted are Porom's
    // own — so it is built inside the choose chain, where lastChosenTargets() can reach it, rather
    // than parsed as a standalone sentence. Left to the general chain it logged "not yet
    // implemented" and the second half of the ability did nothing.
    // =========================================================================================

    private static final String POROM_15_119L_EFFECT =
            "Choose 1 Forward of cost 5 or less. It loses all abilities until the end of the turn. "
            + "If 3 or more EXP Counters are placed on Porom, its power also becomes 1000 until the end of the turn. "
            + "You can only use this ability once per turn.";

    @Test
    void poromsAbilityDescribesBothOfItsSentences() {
        CardData porom = makeForward("Porom", "Water", 2, 4000);
        assertEquals("ChooseCharacter / LoseAllAbilitiesEot + IfSourceCounters(PowerBecomes)",
                ActionResolver.fullDescription(POROM_15_119L_EFFECT, porom));
    }

    @Test
    void poromDropsTheChosenForwardToOneThousandOnceThreeExpCountersAreOnHer() {
        CardData porom = makeForward("Porom", "Water", 2, 4000);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
        when(ctx.lastChosenTargets()).thenReturn(List.of(t));
        when(ctx.getCounters(porom, "EXP")).thenReturn(3);

        Consumer<GameContext> fn = ActionResolver.parse(POROM_15_119L_EFFECT, porom);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).targetLoseAllAbilitiesUntilEndOfTurn(t);
        verify(ctx).setTargetBasePower(t, 1000);
    }

    @Test
    void poromStillStripsAbilitiesWhenSheIsShortOfTheThirdCounter() {
        CardData porom = makeForward("Porom", "Water", 2, 4000);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
        when(ctx.lastChosenTargets()).thenReturn(List.of(t));
        when(ctx.getCounters(porom, "EXP")).thenReturn(2);

        Consumer<GameContext> fn = ActionResolver.parse(POROM_15_119L_EFFECT, porom);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).targetLoseAllAbilitiesUntilEndOfTurn(t);
        verify(ctx, never()).setTargetBasePower(any(), anyInt());
    }

    @Test
    void theCounterRiderIsDeclinedWhenTheCountersAreNamedOnAnotherCard() {
        // The gate reads the source's counters and nothing else would be right, so a sentence
        // naming a different card falls through to the general chain rather than being read as
        // if it had said "Porom".
        CardData porom = makeForward("Porom", "Water", 2, 4000);
        assertNotNull(ActionResolverChoose.secondaryCounterGatedPowerBecomes(
                "If 3 or more EXP Counters are placed on Porom, its power also becomes 1000 until the end of the turn.",
                porom));
        assertNull(ActionResolverChoose.secondaryCounterGatedPowerBecomes(
                "If 3 or more EXP Counters are placed on Palom, its power also becomes 1000 until the end of the turn.",
                porom));
    }

    // =========================================================================================

    // =========================================================================================
    // Cecil 9-109H — a damage shield that bills the card which lent it
    //
    // "Choose 1 Forward you control other than Cecil. During this turn, the next time this Forward
    // would take damage, reduce it by 4000 instead and deal Cecil 4000 damage." Both halves are
    // one replacement, so the kickback is stored alongside the reduction and consumed with it. It
    // is dealt after the shielded Forward's damage has fully resolved: a kickback is damage, and
    // can break a Forward and renumber the zone the damage path is still indexing into.
    // =========================================================================================

    private static final String CECIL_9_109H_EFFECT =
            "Choose 1 Forward you control other than Cecil. During this turn, the next time this Forward "
            + "would take damage, reduce it by 4000 instead and deal Cecil 4000 damage. "
            + "You can only use this ability once per turn.";

    @Test
    void cecilArmsTheShieldWithHisOwnNameAsTheBill() {
        CardData cecil = makeForward("Cecil", "Water", 4, 8000);
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        Consumer<GameContext> fn = ActionResolver.parse(CECIL_9_109H_EFFECT, cecil);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).shieldNextIncomingDamageReductionKickback(t, 4000, cecil, 4000);
        assertEquals("ChooseCharacter / ShieldNextDmgReductionKickback",
                ActionResolver.fullDescription(CECIL_9_109H_EFFECT, cecil));
    }

    @Test
    void theBillIsDeclinedWhenTheDamageIsOwedToSomeoneOtherThanTheSource() {
        // Every primitive this branch calls hands the damage to the ability's own source, so a
        // sentence naming a different card must not report this name either.
        CardData kain = makeForward("Kain", "Wind", 4, 8000);
        assertNotEquals("ShieldNextDmgReductionKickback",
                ActionResolver.matchedFollowupName(
                        "During this turn, the next time this Forward would take damage, reduce it by "
                        + "4000 instead and deal Cecil 4000 damage.", kain));
    }

    @Test
    void cecilTakesTheDamageHeSpared() {
        MainWindow mw = new MainWindow();
        CardData cecil  = makeForward("Cecil", "Water", 4, 8000);
        CardData shield = makeForward("Ceodore", "Water", 3, 7000);
        placeDamagedP1Forward(mw, cecil, 0);
        placeDamagedP1Forward(mw, shield, 0);

        mw.buildGameContext(true).shieldNextIncomingDamageReductionKickback(
                new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD), 4000, cecil, 4000);
        mw.applyDamageToForward(true, 1, 5000, true, false);

        assertEquals(1000, mw.p1ForwardDamage.get(1), "shielded Forward: 5000 reduced by 4000");
        assertEquals(4000, mw.p1ForwardDamage.get(0), "Cecil paid the 4000 he spared");
    }

    @Test
    void theShieldAndItsBillAreBothSpentByOneHit() {
        MainWindow mw = new MainWindow();
        CardData cecil  = makeForward("Cecil", "Water", 4, 8000);
        CardData shield = makeForward("Ceodore", "Water", 3, 7000);
        placeDamagedP1Forward(mw, cecil, 0);
        placeDamagedP1Forward(mw, shield, 0);

        mw.buildGameContext(true).shieldNextIncomingDamageReductionKickback(
                new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD), 4000, cecil, 4000);
        mw.applyDamageToForward(true, 1, 5000, true, false);
        mw.applyDamageToForward(true, 1, 1000, true, false);

        assertEquals(2000, mw.p1ForwardDamage.get(1), "the second hit lands in full");
        assertEquals(4000, mw.p1ForwardDamage.get(0), "Cecil is billed once, not twice");
    }

    @Test
    void damageThatCannotBeReducedSpendsTheShieldWithoutBillingCecil() {
        MainWindow mw = new MainWindow();
        CardData cecil  = makeForward("Cecil", "Water", 4, 8000);
        CardData shield = makeForward("Ceodore", "Water", 3, 7000);
        placeDamagedP1Forward(mw, cecil, 0);
        placeDamagedP1Forward(mw, shield, 0);

        mw.buildGameContext(true).shieldNextIncomingDamageReductionKickback(
                new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD), 4000, cecil, 4000);
        mw.applyDamageToForward(true, 1, 5000, true, true);

        assertEquals(5000, mw.p1ForwardDamage.get(1), "unreducible damage lands in full");
        assertEquals(0, mw.p1ForwardDamage.get(0),
                "Cecil is billed for softening a hit, not for one that went through");
    }

    @Test
    void aCecilWhoHasLeftTheFieldOwesNothing() {
        MainWindow mw = new MainWindow();
        CardData cecil  = makeForward("Cecil", "Water", 4, 8000);
        CardData shield = makeForward("Ceodore", "Water", 3, 7000);
        placeDamagedP1Forward(mw, cecil, 0);
        placeDamagedP1Forward(mw, shield, 0);

        mw.buildGameContext(true).shieldNextIncomingDamageReductionKickback(
                new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD), 4000, cecil, 4000);
        mw.breakP1Forward(0);
        mw.applyDamageToForward(true, 0, 5000, true, false);

        assertEquals(1, mw.p1ForwardCards.size(), "only the shielded Forward is left");
        assertEquals(1000, mw.p1ForwardDamage.get(0), "the shield still applied");
    }

    // =========================================================================================

    // =========================================================================================
    // Rinok 9-078C — doubling the next damage a chosen Job deals
    //
    // "Choose 1 Job Headhunter. During this turn, the next damage it deals to a Forward becomes
    // double the damage instead." The whole-text parser written for this wording spells its own
    // choose clause and requires the word "Forward" in it, which "Choose 1 Job Headhunter." does
    // not carry — and it sits behind tryParseChooseCharacter in parse() regardless, so no card in
    // the corpus ever reached it. Read as a followup instead, after the Job filter is parsed.
    // =========================================================================================

    private static final String RINOK_9_078C_EFFECT =
            "Choose 1 Job Headhunter. During this turn, the next damage it deals to a Forward becomes "
            + "double the damage instead. You can only use this ability once per turn.";

    @Test
    void rinokDoublesTheNextDamageTheChosenHeadhunterDeals() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));

        Consumer<GameContext> fn = ActionResolver.parse(RINOK_9_078C_EFFECT, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).doubleForwardNextOutgoingDamage(t);
        assertEquals("ChooseCharacter / DoubleNextOutgoingDamage",
                ActionResolver.fullDescription(RINOK_9_078C_EFFECT, null));
    }

    @Test
    void theJobFilterSurvivesIntoTheTargetSelection() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        // Left unstubbed this returns an empty list, not null, and selectTargets takes that as
        // "targets already supplied" and never asks the player anything.
        when(ctx.consumePreloadedTargets()).thenReturn(null);
        when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
            .thenReturn(List.of(t));

        Consumer<GameContext> fn = ActionResolver.parse(RINOK_9_078C_EFFECT, null);
        assertNotNull(fn);
        fn.accept(ctx);

        ArgumentCaptor<String> job = ArgumentCaptor.forClass(String.class);
        verify(ctx).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
                any(), any(), anyInt(), any(), anyInt(), any(),
                anyBoolean(), anyBoolean(), anyBoolean(),
                job.capture(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
        assertEquals("Headhunter", job.getValue());
    }

    // =========================================================================================

    // =========================================================================================
    // Apprentice Mage EXP Counters (Palom 15-011L, Porom 15-119L) — board behaviour
    //
    // "At the end of each of your turns, place 1 EXP Counter on each Job Apprentice Mage you
    // control." The trigger was already captured; the effect was not, so both cards sat at their
    // printed power forever and Porom's action ability could never reach its 3-counter branch.
    // The sweep is defined by the Job, not by the printing, so it covers the pair standing
    // together and any Backup Apprentice Mage beside them.
    // =========================================================================================

    private static final String APPRENTICE_MAGE_PRINTED =
            "At the end of each of your turns, place 1 EXP Counter on each Job Apprentice Mage you control.";
    /** What {@code CardData} hands the resolver once it has taken the trigger off the front. */
    private static final String APPRENTICE_MAGE_TICK =
            "place 1 EXP Counter on each Job Apprentice Mage you control.";

    @Test
    void theExpTickIsCapturedAsAnEndOfTurnTriggerAndParsesItsEffect() {
        List<AutoAbility> autos = CardData.parseAutoAbilities(APPRENTICE_MAGE_PRINTED);
        assertEquals(1, autos.size());
        assertEquals("end of your turn", autos.get(0).trigger());
        assertEquals(APPRENTICE_MAGE_TICK, autos.get(0).effectText());

        assertEquals("PlaceCountersOnEachJob",
                ActionResolver.matchedPatternName(APPRENTICE_MAGE_TICK, null));
        assertNotNull(ActionResolver.parse(APPRENTICE_MAGE_TICK, null),
                "no source is needed — the Job filter picks the cards, not the printing's name");
    }

    @Test
    void theTickPlacesACounterOnEveryApprenticeMageAndNothingElse() {
        MainWindow mw = new MainWindow();
        CardData palom  = makeJobCard("Palom",  "Fire",  "Forward", "Apprentice Mage");
        CardData porom  = makeJobCard("Porom",  "Water", "Forward", "Apprentice Mage");
        CardData stray  = makeJobCard("Rydia",  "Water", "Forward", "Summoner");
        placeP1Forward(mw, palom);
        placeP1Forward(mw, porom);
        placeP1Forward(mw, stray);

        ActionResolver.parse(APPRENTICE_MAGE_TICK, palom).accept(mw.buildGameContext(true));

        assertEquals(1, mw.gameState.getCounters(palom, "EXP"), "the printing is swept too");
        assertEquals(1, mw.gameState.getCounters(porom, "EXP"), "and so is its partner");
        assertEquals(0, mw.gameState.getCounters(stray, "EXP"), "a different Job is untouched");
    }

    @Test
    void theTickReachesBackupsAndLeavesTheOpponentAlone() {
        MainWindow mw = new MainWindow();
        CardData ownBackup = makeJobCard("Apprentice", "Fire", "Backup", "Apprentice Mage");
        CardData oppMage   = makeJobCard("Palom",      "Fire", "Forward", "Apprentice Mage");
        mw.placeCardInFirstBackupSlot(ownBackup);
        mw.placeP2CardInForwardZone(oppMage);

        ActionResolver.parse(APPRENTICE_MAGE_TICK, ownBackup).accept(mw.buildGameContext(true));

        assertEquals(1, mw.gameState.getCounters(ownBackup, "EXP"), "\"you control\" is not \"Forwards\"");
        assertEquals(0, mw.gameState.getCounters(oppMage, "EXP"), "the opponent's Apprentice Mage is not yours");
    }

    @Test
    void poromReachesHerThreeCounterBranchOnceTheTickHasRunThreeTimes() {
        // The pair of abilities read the same counters, and until the tick was wired the second
        // one could only ever take its "power unchanged" branch.
        MainWindow mw = new MainWindow();
        CardData porom  = makeJobCard("Porom",  "Water", "Forward", "Apprentice Mage");
        CardData victim = makeForward("Victim", "Fire", 3, 9000);
        placeP1Forward(mw, porom);
        mw.placeP2CardInForwardZone(victim);

        Consumer<GameContext> tick = ActionResolver.parse(APPRENTICE_MAGE_TICK, porom);
        for (int i = 0; i < 3; i++) tick.accept(mw.buildGameContext(true));
        assertEquals(3, mw.gameState.getCounters(porom, "EXP"));

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(POROM_15_119L_EFFECT, porom).accept(ctx);

        assertEquals(1000, mw.effectiveP2ForwardPower(0), "3 EXP Counters, so the power becomes 1000");
    }

    // =========================================================================================

    // =========================================================================================
    // Aerith 25-035L / Meliadoul 20-116R — a silence that lasts as long as its warden stands
    //
    // "When Aerith enters the field, choose 1 Character opponent controls. As long as Aerith is on
    // the field, it loses all its abilities." Not a duration the turn ends, so it is held as a
    // victim-to-warden pairing and answered live by lostAbilitiesCards, exactly as Gentiana's
    // standing suppression is: the abilities come back the moment the warden leaves, and there is
    // no event to hang that restoration on.
    //
    // The warden is matched by identity. The text names the printing's own card, so an opposing
    // card that happens to share the name is a different card and must neither sustain the silence
    // nor lift it.
    // =========================================================================================

    private static final String AERITH_25_035L_EFFECT =
            "choose 1 Character opponent controls. As long as Aerith is on the field, it loses all its abilities.";

    @Test
    void aerithsSilenceIsNamedAndDistinctFromTheEndOfTurnOne() {
        CardData aerith = makeForward("Aerith", "Wind", 2, 4000);
        assertEquals("ChooseCharacter / LosesAbilitiesWhileSourceOnField",
                ActionResolver.fullDescription(AERITH_25_035L_EFFECT, aerith));
        assertEquals("ChooseCharacter / LoseAllAbilitiesEot",
                ActionResolver.fullDescription(
                        "Choose 1 Forward. It loses all its abilities until the end of the turn.", aerith),
                "the until-end-of-turn wording still reaches its own branch");
    }

    @Test
    void theSilenceIsDeclinedWhenTheClauseNamesACardOtherThanTheSource() {
        // Every warden this branch installs is the ability's own printing, so a sentence naming
        // anything else must not report this name either.
        CardData tifa = makeForward("Tifa", "Wind", 2, 4000);
        assertNotEquals("LosesAbilitiesWhileSourceOnField",
                ActionResolver.matchedFollowupName(
                        "As long as Aerith is on the field, it loses all its abilities.", tifa));
    }

    @Test
    void theVictimStaysSilencedWhileAerithStandsAndRecoversWhenSheLeaves() {
        MainWindow mw = new MainWindow();
        CardData aerith = makeForward("Aerith", "Wind", 2, 4000);
        CardData victim = makeForward("Sephiroth", "Dark", 7, 9000);
        placeP1Forward(mw, aerith);
        mw.placeP2CardInForwardZone(victim);

        mw.buildGameContext(true).targetLoseAllAbilitiesWhileWardenOnField(
                new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD), aerith);

        assertTrue(mw.lostAbilitiesCards.contains(victim), "silenced while Aerith is on the field");
        mw.breakP1Forward(0);
        assertFalse(mw.lostAbilitiesCards.contains(victim), "Aerith left, so the silence lifts");
    }

    @Test
    void anOpposingCardOfTheSameNameNeitherSustainsNorLiftsTheSilence() {
        MainWindow mw = new MainWindow();
        CardData ownAerith = makeForward("Aerith", "Wind", 2, 4000);
        CardData impostor  = makeForward("Aerith", "Wind", 2, 4000);   // the opponent's own copy
        CardData victim    = makeForward("Sephiroth", "Dark", 7, 9000);
        placeP1Forward(mw, ownAerith);
        mw.placeP2CardInForwardZone(impostor);
        mw.placeP2CardInForwardZone(victim);

        mw.buildGameContext(true).targetLoseAllAbilitiesWhileWardenOnField(
                new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD), ownAerith);
        assertTrue(mw.lostAbilitiesCards.contains(victim));

        mw.breakP1Forward(0);
        assertFalse(mw.lostAbilitiesCards.contains(victim),
                "the warden is the printing that resolved the trigger, not every card sharing its name");
    }

    @Test
    void aBackupCanBeTheVictimToo() {
        // "Choose 1 Character", not "Choose 1 Forward" — the pairing is stored against whatever
        // the target resolves to.
        MainWindow mw = new MainWindow();
        CardData aerith = makeForward("Aerith", "Wind", 2, 4000);
        CardData backup = makeJobCard("Shinra Manager", "Wind", "Backup", "Shinra");
        placeP1Forward(mw, aerith);
        mw.placeP2CardInFirstBackupSlot(backup);

        mw.buildGameContext(true).targetLoseAllAbilitiesWhileWardenOnField(
                new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP), aerith);

        assertTrue(mw.lostAbilitiesCards.contains(backup));
    }

    // =========================================================================================

    // =========================================================================================
    // Yuna 12-105L — a reduction that scales with the party that just attacked
    //
    // "When Yuna forms a party and attacks, choose 1 Forward. It loses 4000 power for each
    // attacking Forward until the end of the turn." Every other "for each" reduction in the
    // followup chain counts a field the text names a controller for; this one counts the attacking
    // party, which is neither side's field. It read as an unimplemented followup, so the ability
    // chose a Forward and did nothing to it.
    // =========================================================================================

    // =========================================================================================
    // 17-137S Rydia, enters the field: "you may search for 2 Summons each with a different cost.
    // Then, your opponent selects 1 card among them and puts it into the Break Zone. Add the other
    // to your hand."
    //
    // Three sentences, one effect: the search sizes the offer, the selection splits it, and "the
    // other" means nothing without the two before it. Read apart, the last sentence was claimed by
    // tryParseReturnNamedToHand, which took "the other" for a card name and searched the field for
    // it — so the search, the selection and the Break Zone put were all discarded.
    //
    // The searcher naming the two best cards in their deck is the worst way to play it: the
    // opponent takes whichever half they least want kept.
    // =========================================================================================

    private static final String RYDIA_17_137S_SEARCH =
            "search for 2 Summons each with a different cost. Then, your opponent selects 1 card "
            + "among them and puts it into the Break Zone. Add the other to your hand.";

    @Test
    void rydiasSearchReachesItsOwnPrimitiveRatherThanANamedCardLookup() {
        GameContext ctx = mock(GameContext.class);

        Consumer<GameContext> fn = ActionResolver.parse(RYDIA_17_137S_SEARCH, null);
        assertNotNull(fn, "all three sentences are one effect and have to parse together");
        fn.accept(ctx);

        verify(ctx).searchSummonsDiffCostOpponentSelectsOneBreakRestToHand(2);
        verify(ctx, never()).returnNamedCardToYourHand(any());
    }

    @Test
    void aLoneSummonIsTakenByTheOpponentAndNothingReachesHand() {
        // The one end-to-end path that asks nobody anything: with a single eligible Summon there is
        // no selection to make and nothing left over to be "the other".
        MainWindow mw = new MainWindow();
        CardData onlySummon = makeSummon("Shiva", "Ice", 2, "");
        mw.gameState.getIdentity().put(onlySummon, false);
        mw.gameState.getP2MainDeck().add(onlySummon);

        mw.searchSummonsDiffCostOpponentSelectsOneBreakRestToHand(false, 2);

        assertTrue(mw.gameState.getP2BreakZone().contains(onlySummon),
                "the opponent takes the only card on offer");
        assertTrue(mw.gameState.getP2Hand().isEmpty(), "nothing is left over to keep");
        assertFalse(mw.gameState.getP2MainDeck().contains(onlySummon), "and it left the deck");
    }

    @Test
    void aDeckWithNoSummonsFizzlesWithoutTouchingAnything() {
        MainWindow mw = new MainWindow();
        CardData notASummon = makeForward("Cloud", "Ice", 3, 8000);
        mw.gameState.getIdentity().put(notASummon, false);
        mw.gameState.getP2MainDeck().add(notASummon);

        mw.searchSummonsDiffCostOpponentSelectsOneBreakRestToHand(false, 2);

        assertTrue(mw.gameState.getP2BreakZone().isEmpty());
        assertTrue(mw.gameState.getP2Hand().isEmpty());
        assertEquals(1, mw.gameState.getP2MainDeck().size(), "the Forward stays in the deck");
    }

    @Test
    void aBlockedSearchTakesNothing() {
        MainWindow mw = new MainWindow();
        CardData summon = makeSummon("Ifrit", "Fire", 3, "");
        mw.gameState.getIdentity().put(summon, false);
        mw.gameState.getP2MainDeck().add(summon);
        mw.turn(false).cannotSearchThisTurn = true;

        mw.searchSummonsDiffCostOpponentSelectsOneBreakRestToHand(false, 2);

        assertEquals(1, mw.gameState.getP2MainDeck().size(), "a blocked search finds nothing");
        assertTrue(mw.gameState.getP2BreakZone().isEmpty());
    }

    // Mog (VI) 17-124H: "Put Mog (VI) into the Break Zone: During this turn, your opponent cannot
    // search." The flag is read when the search resolves, so resolving Mog first — used ahead of
    // time, or in response with the search already on the Stack — is what blocks it.
    private static final String MOG_CANNOT_SEARCH = "During this turn, your opponent cannot search.";

    @Test
    void mogResolvedAheadOfAnOpposingSearchBlocksIt() {
        MainWindow mw = new MainWindow();
        CardData summon = makeSummon("Ifrit", "Fire", 3, "");
        mw.gameState.getIdentity().put(summon, false);
        mw.gameState.getP2MainDeck().add(summon);
        CardData mog = makeForward("Mog (VI)", "Water", 3, 7000);

        ActionResolver.parse(MOG_CANNOT_SEARCH, mog).accept(mw.buildGameContext(true));
        assertTrue(mw.turn(false).cannotSearchThisTurn, "Mog binds the opponent");
        assertFalse(mw.turn(true).cannotSearchThisTurn, "and not its own controller");

        boolean moved = mw.searchDeckForCard(false, false, false, false, true, -1, null,
                null, null, null, null, null, null, "hand", 1, false, null);

        assertFalse(moved);
        assertEquals(1, mw.gameState.getP2MainDeck().size());
        assertTrue(mw.gameState.getP2Hand().isEmpty());
    }

    // Lenne 2-142R, 3-152S, 6-010H: a search that reads the deck itself rather than going through
    // searchDeckForCard, so it carries its own check.
    @Test
    void mogBlocksTheSearchAndCastSummonFamily() {
        MainWindow mw = new MainWindow();
        CardData summon = makeSummon("Ifrit", "Fire", 3, "");
        mw.gameState.getIdentity().put(summon, false);
        mw.gameState.getP2MainDeck().add(summon);
        mw.turn(false).cannotSearchThisTurn = true;

        int castCost = mw.buildGameContext(false).searchAndCastSummonFreeFromDeck(-1, null);

        assertEquals(-1, castCost, "nothing was cast");
        assertEquals(1, mw.gameState.getP2MainDeck().size());
        assertTrue(mw.gameState.getP2BreakZone().isEmpty());
    }

    // 10-081R: "each player may search" — a block on one player leaves the other's search alone.
    @Test
    void mogBlocksOnlyTheOpponentsHalfOfAnEachPlayerSearch() {
        MainWindow mw = new MainWindow();
        CardData p1Big = makeForward("Gilgamesh", "Fire", 5, 9000);
        CardData p2Big = makeForward("Exdeath", "Earth", 5, 9000);
        mw.gameState.getIdentity().put(p1Big, true);
        mw.gameState.getIdentity().put(p2Big, false);
        mw.gameState.getP1MainDeck().add(p1Big);
        mw.gameState.getP2MainDeck().add(p2Big);
        mw.turn(true).cannotSearchThisTurn = true;

        // P1's half would open a dialog if it were reached; the block has to stop it first.
        mw.buildGameContext(false).eachPlayerMaySearchForwardMinPowerToHand(1, 8000);

        assertEquals(1, mw.gameState.getP1MainDeck().size(), "the blocked player searched nothing");
        assertTrue(mw.gameState.getP1Hand().isEmpty());
        assertEquals(List.of(p2Big), mw.gameState.getP2Hand(), "the other player still searched");
    }

    @Test
    void theCpuOffersTheDearestSummonOfEachDistinctCost() {
        List<CardData> pool = List.of(
                makeSummon("Cheap", "Fire", 1, ""),
                makeSummon("Mid", "Fire", 3, ""),
                makeSummon("AlsoMid", "Ice", 3, ""),
                makeSummon("Dear", "Water", 5, ""));

        List<CardData> picked = MainWindow.aiPickSummonsOfDistinctCost(pool, 2);

        assertEquals(2, picked.size());
        assertEquals(5, picked.get(0).cost(), "dearest first");
        assertEquals(3, picked.get(1).cost(), "then the next distinct cost, not a second 3-cost");
    }

    @Test
    void theOpponentDeniesTheDearestOnOffer() {
        List<CardData> offer = List.of(
                makeSummon("Cheap", "Fire", 1, ""),
                makeSummon("Dear", "Water", 6, ""));

        assertEquals(1, MainWindow.indexOfDearest(offer),
                "denying an option means taking the one worth most");
    }

    // 17-137S Rydia: "When you cast a Summon, choose 1 Forward opponent controls. It loses 1000
    // power for each CP required to cast that Summon until the end of the turn." The same shape as
    // Yuna's below — a "for each" that counts neither side's field — and it read as an
    // unimplemented followup for the same reason, so Rydia chose a Forward and did nothing to it.
    //
    // The count is the Summon's printed cost, recorded when it goes on the Stack: the ability
    // resolves after the cast that woke it has finished, so there is nothing left to ask by then.

    private static final String RYDIA_17_137S_CAST_TRIGGER =
            "choose 1 Forward opponent controls. It loses 1000 power for each CP required to cast "
            + "that Summon until the end of the turn.";

    @Test
    void rydiaScalesTheReductionByTheCastSummonsCost() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
        when(ctx.lastCastSummonCost()).thenReturn(3);

        Consumer<GameContext> fn = ActionResolver.parse(RYDIA_17_137S_CAST_TRIGGER, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).reduceTarget(t, 3000, EnumSet.noneOf(CardData.Trait.class));
        assertEquals("ChooseCharacter / PowerReduceForEachCastSummonCp",
                ActionResolver.fullDescription(RYDIA_17_137S_CAST_TRIGGER, null));
    }

    @Test
    void rydiasMultiplierIsNotDroppedForAFlatReduction() {
        // The bare "it loses N power" pattern finds its match inside this sentence too, so without
        // the branch ahead of it a cost-6 Summon would take 1000 power off instead of 6000.
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
        when(ctx.lastCastSummonCost()).thenReturn(6);

        ActionResolver.parse(RYDIA_17_137S_CAST_TRIGGER, null).accept(ctx);

        verify(ctx).reduceTarget(t, 6000, EnumSet.noneOf(CardData.Trait.class));
        verify(ctx, never()).reduceTarget(t, 1000, EnumSet.noneOf(CardData.Trait.class));
    }

    @Test
    void theCastSummonCostIsRecordedBeforeTheTriggersFire() {
        // The engine half: the ability reads this off MainWindow, and it has to be set by the time
        // the cast-Summon triggers run rather than after the Stack resolves.
        MainWindow mw = new MainWindow();
        assertEquals(0, mw.buildGameContext(true).lastCastSummonCost(),
                "no Summon cast yet, so the reduction is 0 rather than some other card's number");
        mw.lastCastSummonCost = 4;
        assertEquals(4, mw.buildGameContext(true).lastCastSummonCost());
    }

    private static final String YUNA_12_105L_EFFECT =
            "choose 1 Forward. It loses 4000 power for each attacking Forward until the end of the turn.";

    @Test
    void yunaScalesTheReductionByTheSizeOfTheAttackingParty() {
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
        when(ctx.currentPartyAttackerCount()).thenReturn(3);

        Consumer<GameContext> fn = ActionResolver.parse(YUNA_12_105L_EFFECT, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).reduceTarget(t, 12000, EnumSet.noneOf(CardData.Trait.class));
        assertEquals("ChooseCharacter / PowerReduceForEachAttacker",
                ActionResolver.fullDescription(YUNA_12_105L_EFFECT, null));
    }

    @Test
    void theMultiplierIsNotDroppedForAFlatReduction() {
        // The bare "it loses N power" pattern finds its match inside this sentence, so the scaled
        // branch has to be reached first or the reduction silently becomes 4000.
        GameContext ctx = mock(GameContext.class);
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
        when(ctx.currentPartyAttackerCount()).thenReturn(2);

        ActionResolver.parse(YUNA_12_105L_EFFECT, null).accept(ctx);

        verify(ctx, never()).reduceTarget(eq(t), eq(4000), any());
        verify(ctx).reduceTarget(t, 8000, EnumSet.noneOf(CardData.Trait.class));
    }

    @Test
    void thePartyCountIgnoresMembersThatHaveAlreadyLeftTheField() {
        MainWindow mw = new MainWindow();
        CardData yuna  = makeForward("Yuna",  "Water", 3, 7000);
        CardData rikku = makeForward("Rikku", "Water", 2, 5000);
        CardData paine = makeForward("Paine", "Water", 2, 5000);
        placeP1Forward(mw, yuna);
        placeP1Forward(mw, rikku);
        placeP1Forward(mw, paine);
        mw.p1Turn.currentPartyAttackers = new ArrayList<>(List.of(yuna, rikku, paine));

        assertEquals(3, mw.buildGameContext(true).currentPartyAttackerCount());
        mw.breakP1Forward(2);
        assertEquals(2, mw.buildGameContext(true).currentPartyAttackerCount(),
                "a Forward that has left is no longer an attacking Forward");
    }

    // =========================================================================================

    // =========================================================================================
    // "You may discard 1 Job X. When you do so, …" — the Chaos cycle and friends
    //
    // Kraken (IX) 14-104C, Maliris (IX) 14-018C, Tiamat (IX) 14-048C, Lich (IX) 14-076C,
    // Mog (VI) 24-104R and Raz 29-112C. The opening clause did not parse, so the "When you do so"
    // sequence parser declined and the whole ability fell to whichever later parser matched its
    // second sentence: the three with a target clause resolved it with no discard demanded at all
    // — Maliris dealt 8000 for free — and the other three did nothing.
    //
    // The discard pattern now takes the "you may" and drops the "from your hand" requirement,
    // which is all the sequence parser needed to claim these texts whole.
    // =========================================================================================

    private static final String KRAKEN_14_104C_EFFECT =
            "you may discard 1 Job Chaos. When you do so, draw 2 cards.";
    private static final String MALIRIS_14_018C_EFFECT =
            "you may discard 1 Job Chaos. When you do so, choose 1 Forward. Deal it 8000 damage.";

    @Test
    void krakenDrawsOnlyAfterTheDiscardHappens() {
        GameContext ctx = resolvingPayoffsAtOnce(mock(GameContext.class));
        when(ctx.effectMadeProgress()).thenReturn(true);

        Consumer<GameContext> fn = ActionResolver.parse(KRAKEN_14_104C_EFFECT, null);
        assertNotNull(fn);
        fn.accept(ctx);

        // The draw is its own delayed ability once the discard is made (rule 11.8.17).
        InOrder order = inOrder(ctx);
        order.verify(ctx).mayDiscardCardOfJobFromHand("Chaos");
        order.verify(ctx).triggerWhenYouDoSo(any(), eq("draw 2 cards."), anyInt(), any());
        order.verify(ctx).drawCards(2);
    }

    @Test
    void krakenDrawsNothingWhenTheOfferIsDeclined() {
        GameContext ctx = mock(GameContext.class);
        when(ctx.effectMadeProgress()).thenReturn(false);

        ActionResolver.parse(KRAKEN_14_104C_EFFECT, null).accept(ctx);

        verify(ctx).mayDiscardCardOfJobFromHand("Chaos");
        verify(ctx, never()).drawCards(anyInt());
    }

    @Test
    void malirisNoLongerDealsItsDamageWithoutPayingForIt() {
        // The regression this fixes: the discard clause was dropped entirely and the damage was
        // resolved unconditionally.
        assertEquals("WhenYouDoSo", ActionResolver.matchedPatternName(MALIRIS_14_018C_EFFECT, null));

        GameContext ctx = mock(GameContext.class);
        when(ctx.effectMadeProgress()).thenReturn(false);
        ActionResolver.parse(MALIRIS_14_018C_EFFECT, null).accept(ctx);

        verify(ctx).mayDiscardCardOfJobFromHand("Chaos");
        verify(ctx, never()).damageTarget(any(), anyInt());
    }

    @Test
    void theMandatorySpellingIsStillMandatory() {
        // 16-007R Black Waltz 2 pays this as an ability cost and prints no "you may".
        GameContext ctx = mock(GameContext.class);
        ActionResolver.parse("Discard 1 Job Black Mage from your hand.", null).accept(ctx);

        verify(ctx).selfDiscardByJob("Black Mage");
        verify(ctx, never()).mayDiscardCardOfJobFromHand(any());
    }

    // -----------------------------------------------------------------------------------------
    // Morrow 16-015H: "When Morrow forms a party and attacks, discard 1 card from your hand. If
    // you do so, draw 2 cards."
    //
    // The unfiltered discard was the one member of this family that never fizzled. effectProgress
    // starts true and only markEffectFizzled() clears it, so tryParseWhenYouDoSoSequence's gate
    // was open however the discard went — Morrow drew 2 off an empty hand, having discarded
    // nothing. Its three filtered siblings had been closing this from the start.
    // -----------------------------------------------------------------------------------------

    @Test
    void anImpossibleUnfilteredDiscardFizzlesTheEffect() {
        MainWindow mw = new MainWindow();   // P2 side: no dialog, and an empty hand
        GameContext ctx = mw.buildGameContext(false);
        ctx.resetEffectProgress();
        ctx.selfDiscard(1);

        assertFalse(ctx.effectMadeProgress(),
                "nothing was discarded, so Morrow's \"if you do so\" half is off");
    }

    @Test
    void aDiscardThatHappensLeavesTheEffectLive() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2Hand().add(makeForward("Anything", "Fire", 2, 5000));
        GameContext ctx = mw.buildGameContext(false);
        ctx.resetEffectProgress();
        ctx.selfDiscard(1);

        assertTrue(ctx.effectMadeProgress(), "the card went to the Break Zone, so the payoff runs");
        assertEquals(0, mw.gameState.getP2Hand().size());
    }

    /**
     * Short of the count is not "doing so". No printing pairs a multi-card discard with an "if you
     * do so", so this and "discarded nothing" agree on every card in the corpus — the sentence is
     * what decides it, not a card.
     */
    @Test
    void aPartialDiscardDoesNotCountAsHavingDoneIt() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2Hand().add(makeForward("Only One", "Fire", 2, 5000));
        GameContext ctx = mw.buildGameContext(false);
        ctx.resetEffectProgress();
        ctx.selfDiscard(2);

        assertEquals(0, mw.gameState.getP2Hand().size(), "it still discards as much as it can");
        assertFalse(ctx.effectMadeProgress(), "but 1 of 2 is not what the card said to do");
    }

    /** End to end: the parsed ability, not just the primitive underneath it. */
    @Test
    void morrowDrawsNothingWhenHisHandIsEmpty() {
        MainWindow mw = new MainWindow();
        for (int i = 0; i < 5; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck" + i, "Fire", 2, 5000));
        GameContext ctx = mw.buildGameContext(false);

        Consumer<GameContext> fn = ActionResolver.parse(
                "discard 1 card from your hand. If you do so, draw 2 cards.", null);
        assertNotNull(fn, "Morrow should parse");
        fn.accept(ctx);

        assertEquals(0, mw.gameState.getP2Hand().size(), "no discard was possible, so no draw");
        assertEquals(5, mw.gameState.getP2MainDeck().size(), "the deck is untouched");
    }

    @Test
    void morrowDrawsTwoWhenHeCanPayTheDiscard() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2Hand().add(makeForward("Pitch", "Fire", 2, 5000));
        for (int i = 0; i < 5; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck" + i, "Fire", 2, 5000));
        GameContext ctx = mw.buildGameContext(false);

        ActionResolver.parse("discard 1 card from your hand. If you do so, draw 2 cards.", null).accept(ctx);

        assertEquals(2, mw.gameState.getP2Hand().size(), "one pitched, two drawn");
        assertEquals(3, mw.gameState.getP2MainDeck().size());
    }

    @Test
    void anEmptyHandFizzlesTheOfferRatherThanPromptingForIt() {
        MainWindow mw = new MainWindow();   // P2 side: no dialog, and no Job Chaos in hand
        GameContext ctx = mw.buildGameContext(false);
        ctx.resetEffectProgress();
        ctx.mayDiscardCardOfJobFromHand("Chaos");

        assertFalse(ctx.effectMadeProgress(), "nothing to discard, so the \"when you do so\" half is off");
    }

    @Test
    void theOpponentAiTakesAnOfferItCanAfford() {
        MainWindow mw = new MainWindow();
        mw.gameState.getP2Hand().add(makeJobCard("Kraken (IX)", "Water", "Forward", "Chaos"));
        GameContext ctx = mw.buildGameContext(false);
        ctx.resetEffectProgress();
        ctx.mayDiscardCardOfJobFromHand("Chaos");

        assertTrue(ctx.effectMadeProgress(), "the payoff is always worth more than the card");
        assertEquals(0, mw.gameState.getP2Hand().size());
    }

    // =========================================================================================

    // =========================================================================================
    // "You may discard …" — making the offer an offer
    //
    // HandPickDialog's discard chooser has no Pass button and cannot be dismissed, by design: the
    // player is taken to have committed by accepting a "you may?" prompt first. Two paths reached
    // it without ever putting that prompt up.
    //
    // 1-190S Bahamut Fury ("You may discard 1 card from your hand. If you do so, deal it 7000
    // damage. If not, deal it 5000 damage.") showed P1 a modal that only closes by discarding, so
    // the "If not" branch could not be taken. mayDiscardCardOfTypeFromHandOrElse now offers first,
    // exactly as the by-name twin has always done for 5-003C Ifrit and 4-006L Caius.
    //
    // 7-040C Yunalesca's offer sits mid-ability, after the choose: the dulling and freezing are what
    // the discard buys, and an opponent's Forward is what the CPU spends the Summon on.
    // =========================================================================================

    private static final String YUNALESCA_7_040C_EFFECT =
            "choose 1 Forward. You may discard 1 Summon from your hand. "
            + "If you do so, dull it and Freeze it.";

    @Test
    void yunalescaDullsAndFreezesOnlyForTheSummon() {
        for (boolean discards : new boolean[] {true, false}) {
            GameContext ctx = mock(GameContext.class);
            ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
            when(ctx.consumePreloadedTargets()).thenReturn(List.of(t));
            doAnswer(inv -> {
                inv.<Consumer<GameContext>>getArgument(discards ? 1 : 2).accept(ctx);
                return null;
            }).when(ctx).mayDiscardCardOfTypeFromHandOrElse(any(), any(), any());

            ActionResolver.parse(YUNALESCA_7_040C_EFFECT, null).accept(ctx);

            InOrder order = inOrder(ctx);
            order.verify(ctx).adviseOptionalHarm(List.of(t));
            order.verify(ctx).mayDiscardCardOfTypeFromHandOrElse(eq("summon"), any(), any());
            order.verify(ctx, times(discards ? 1 : 0)).dullAndFreezeTarget(t);
        }
    }

    @Test
    void theCpuSpendsASummonOnYunalescaOnlyForAnOpposingForward() {
        record Row(boolean foe, String held, boolean spends) {}
        for (Row row : List.of(new Row(true, "Summon", true), new Row(true, "Forward", false), new Row(false, "Summon", false))) {
            MainWindow mw = p2MainPhase();
            if (row.foe()) placeP1Forward(mw, makeForward("Foe", "Fire", 5, 9000));
            CardData yunalesca = makeForward("Yunalesca", "Ice", 3, 7000), held = dealt("Held", "Ice", row.held(), 1, 1000, null, null, "");
            placeP2Forward(mw, yunalesca);
            p2Holds(mw, held);
            abilityOf(mw, yunalesca, false, YUNALESCA_7_040C_EFFECT);
            assertEquals(row.spends() ? List.of() : List.of(held), mw.gameState.getP2Hand(), row.toString());
            assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), row.toString());
            if (!row.foe()) continue;
            assertEquals(row.spends() ? CardState.DULL : CardState.ACTIVE, mw.p1ForwardStates.get(0), row.toString());
            assertEquals(row.spends(), mw.p1ForwardFrozen.get(0), row.toString());
        }
    }

    @Test
    void theOfferIsNamedAndKeptApartFromTheFormThatCarriesItsOwnPayoff() {
        assertEquals("ChooseCharacter / MayDiscardTypeThen",
                ActionResolver.fullDescription(YUNALESCA_7_040C_EFFECT, null));
        assertEquals("ChooseCharacter / MayDiscardNamedDealDamage",
                ActionResolver.fullDescription(BAHAMUT_FURY_EFFECT,
                        makeForward("Bahamut Fury", "Fire", 6, 0)));
    }

    @Test
    void bahamutFuryTakesTheIfNotBranchWhenThereIsNothingToDiscard() {
        // P1 with an empty hand: no eligible card, so no prompt is raised and the "If not" branch
        // is the one that runs. This is the path that used to reach a modal with no way out.
        MainWindow mw = new MainWindow();
        assertTrue(mw.gameState.getP1Hand().isEmpty());

        boolean[] ran = { false, false };
        mw.buildGameContext(true).mayDiscardCardOfTypeFromHandOrElse("card",
                c -> ran[0] = true, c -> ran[1] = true);

        assertFalse(ran[0], "nothing was discarded");
        assertTrue(ran[1], "so the smaller damage is dealt");
    }

    @Test
    void theOpponentAiStillTakesTheUpgradeItCanAfford() {
        // P2 has no dialog to accept, and its behaviour is deliberately unchanged by the fix.
        MainWindow mw = new MainWindow();
        mw.gameState.getP2Hand().add(makeForward("Spare", "Fire", 2, 5000));

        boolean[] ran = { false, false };
        mw.buildGameContext(false).mayDiscardCardOfTypeFromHandOrElse("card",
                c -> ran[0] = true, c -> ran[1] = true);

        assertTrue(ran[0], "the discard happened");
        assertFalse(ran[1]);
        assertEquals(0, mw.gameState.getP2Hand().size());
    }

    // =========================================================================================

    // =========================================================================================
    // Blade Beam (Cloud 4-145H, Machina 3-022H) — the blow and the splash
    //
    // "Choose 1 Forward opponent controls. Deal it 8000 damage, and deal 4000 damage to all the
    // other Forwards opponent controls." The two clauses are joined by a comma, so the choose
    // chain's sentence split never separated them and there was no secondary for the splash to be
    // parsed as; the plain damage followup then find()-matched "Deal it 8000 damage" on its own and
    // claimed the whole text. Both cards dealt the 8000 and dropped the 4000 entirely.
    //
    // The splash resolves against cards, not indices. The blow can break the Forward it is dealt
    // to, and that renumbers the row every later index would be read against.
    // =========================================================================================


    @Test
    void bladeBeamIsNamedForBothOfItsClauses() {
        assertEquals("ChooseCharacter / DamageAndSplashOthers",
                ActionResolver.fullDescription(BLADE_BEAM_EFFECT, null));
        assertEquals("DamageAndSplashOthers",
                ActionResolver.matchedFollowupName(
                        "Deal it 8000 damage, and deal 4000 damage to all the other Forwards opponent controls.",
                        null));
        assertEquals("Damage",
                ActionResolver.matchedFollowupName("Deal it 8000 damage.", null),
                "the plain clause still reaches the plain name");
    }

    @Test
    void bladeBeamCallsTheSplashOnEveryOtherOpponentForward() {
        ForwardTarget t = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
        GameContext ctx = contextChoosing(List.of(t));
        CardData other = makeForward("Other", "Fire", 3, 9000);
        ForwardTarget otherSlot = new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD);
        when(ctx.isP1()).thenReturn(true);
        when(ctx.forwardsOf(false)).thenReturn(List.of(t, otherSlot));
        when(ctx.targetCard(otherSlot)).thenReturn(other);
        when(ctx.fieldSlotOf(other)).thenReturn(otherSlot);

        Consumer<GameContext> fn = ActionResolver.parse(BLADE_BEAM_EFFECT, null);
        assertNotNull(fn);
        fn.accept(ctx);

        verify(ctx).damageTarget(t, 8000);
        verify(ctx).damageTarget(otherSlot, 4000);
        verify(ctx, times(2)).damageTarget(any(), anyInt());
    }

    @Test
    void bladeBeamHitsTheChosenForwardForEightAndTheRestForFour() {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, makeForward("Mine", "Fire", 3, 9000));
        placeP2Forward(mw, makeForward("Target",  "Ice", 3, 9000));
        placeP2Forward(mw, makeForward("Bystander", "Ice", 3, 9000));

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(BLADE_BEAM_EFFECT, null).accept(ctx);

        assertEquals(8000, mw.p2ForwardDamage.get(0), "the chosen Forward takes the blow");
        assertEquals(4000, mw.p2ForwardDamage.get(1), "the rest of the row takes the splash");
        assertEquals(0, mw.p1ForwardDamage.get(0), "\"opponent controls\" does not mean yours");
    }

    @Test
    void theSplashStillLandsWhenTheBlowBreaksTheForwardItWasDealtTo() {
        // The trap the identity lookup exists for: breaking the chosen Forward shifts every index
        // behind it, so a splash resolved against the indices read beforehand would hit the wrong
        // cards — or run off the end of the row.
        MainWindow mw = new MainWindow();
        placeP2Forward(mw, makeForward("Fragile", "Ice", 1, 3000));
        placeP2Forward(mw, makeForward("Second",  "Ice", 3, 9000));
        placeP2Forward(mw, makeForward("Third",   "Ice", 3, 9000));

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(BLADE_BEAM_EFFECT, null).accept(ctx);

        assertEquals(2, mw.p2ForwardCards.size(), "8000 broke the 3000-power Forward");
        assertEquals("Second", mw.p2ForwardCards.get(0).name());
        assertEquals("Third",  mw.p2ForwardCards.get(1).name());
        assertEquals(4000, mw.p2ForwardDamage.get(0), "and both survivors still took the splash");
        assertEquals(4000, mw.p2ForwardDamage.get(1));
    }

    @Test
    void aLoneForwardTakesTheBlowAndNothingElseHappens() {
        MainWindow mw = new MainWindow();
        placeP2Forward(mw, makeForward("Alone", "Ice", 3, 9000));

        GameContext ctx = mw.buildGameContext(true);
        ctx.preloadTargets(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(BLADE_BEAM_EFFECT, null).accept(ctx);

        assertEquals(1, mw.p2ForwardCards.size());
        assertEquals(8000, mw.p2ForwardDamage.get(0), "there is no other Forward to splash");
    }

    @Test
    void machinaFiresTheSameWayFromTheOpposingSide() {
        // 3-022H Machina prints the identical sentence behind a different cost, and P2 using it
        // must splash P1's row rather than its own.
        MainWindow mw = new MainWindow();
        placeP2Forward(mw, makeForward("Machina's Ally", "Fire", 3, 9000));
        placeP1Forward(mw, makeForward("Target",    "Wind", 3, 9000));
        placeP1Forward(mw, makeForward("Bystander", "Wind", 3, 9000));

        GameContext ctx = mw.buildGameContext(false);
        ctx.preloadTargets(List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)));
        ActionResolver.parse(BLADE_BEAM_EFFECT, null).accept(ctx);

        assertEquals(8000, mw.p1ForwardDamage.get(0));
        assertEquals(4000, mw.p1ForwardDamage.get(1));
        assertEquals(0, mw.p2ForwardDamage.get(0), "Machina's own side is untouched");
    }

    // =========================================================================================

    // =========================================================================================
    // Balthier 2-065L "Fires of War" — a shield that binds both players
    //
    // "Balthier cannot be chosen by a Summon or an ability this turn and gains First Strike until
    // the end of the turn." The sentence names no player, so the immunity is symmetric: Balthier's
    // own controller cannot target him either. Every other turn-scoped shield in the family is
    // spelled "by your opponent's …" and seeds the opponent-scoped sets, which is why this needed a
    // shield of its own rather than a widening of theirs.
    // =========================================================================================

    private static final String BALTHIER_2_065L_EFFECT =
            "Balthier cannot be chosen by a Summon or an ability this turn "
            + "and gains First Strike until the end of the turn.";

    @Test
    void firesOfWarParsesAndIsNamedForBothOfItsHalves() {
        CardData balthier = makeForward("Balthier", "Wind", 4, 8000);
        assertNotNull(ActionResolver.parse(BALTHIER_2_065L_EFFECT, balthier));
        assertEquals("SelfCannotBeChosenByAnyAndGainsTraits",
                ActionResolver.matchedPatternName(BALTHIER_2_065L_EFFECT, balthier));
        assertEquals("SelfCannotBeChosenByAnyAndGainsTraits",
                ActionResolver.fullDescription(BALTHIER_2_065L_EFFECT, balthier));
    }

    @Test
    void firesOfWarShieldsBalthierFromEitherPlayer() {
        MainWindow mw = new MainWindow();
        CardData balthier = makeForward("Balthier", "Wind", 4, 8000);
        CardData chooser  = makeForward("Chooser", "Fire", 3, 5000);
        placeP1Forward(mw, balthier);

        ActionResolver.parse(BALTHIER_2_065L_EFFECT, balthier).accept(mw.buildGameContext(true));

        assertTrue(mw.isProtectedFromChoice(balthier, true, false, true,  chooser), "opponent's Summon");
        assertTrue(mw.isProtectedFromChoice(balthier, true, false, false, chooser), "opponent's ability");
        assertTrue(mw.isProtectedFromChoice(balthier, true, true,  true,  chooser),
                "\"a Summon\" names no player, so his own side is bound too");
        assertTrue(mw.isProtectedFromChoice(balthier, true, true,  false, chooser),
                "and likewise for abilities");
    }

    @Test
    void firesOfWarAlsoGrantsFirstStrike() {
        MainWindow mw = new MainWindow();
        CardData balthier = makeForward("Balthier", "Wind", 4, 8000);
        placeP1Forward(mw, balthier);

        ActionResolver.parse(BALTHIER_2_065L_EFFECT, balthier).accept(mw.buildGameContext(true));

        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
    }

    @Test
    void firesOfWarIsDeclinedWhenTheSentenceNamesAnotherCard() {
        // Every primitive it calls acts on the source, so a mismatch would shield the wrong Forward.
        CardData fran = makeForward("Fran", "Wind", 3, 7000);
        assertNull(ActionResolver.parse(BALTHIER_2_065L_EFFECT, fran));
    }

    // =========================================================================================

    // =========================================================================================
    // Bartz 7-059L "Rapid Fire" — a payoff unlocked by two other Special abilities
    //
    // "If Bartz used Spellblade and Dual-Wield this turn, until the end of the turn, Bartz gains
    // Haste, Brave and 'Bartz can attack 3 times in the same turn'." The payoff half already
    // parsed; the gate in front of it did not, so the whole ability was unparsed.
    //
    // The record it reads is the one Gogo's Mimic already keeps — every Special activated this
    // turn, with the card that activated it — so no new tracking was needed.
    // =========================================================================================

    private static final String BARTZ_7_059L_EFFECT =
            "If Bartz used Spellblade and Dual-Wield this turn, until the end of the turn, "
            + "Bartz gains Haste, Brave and \"Bartz can attack 3 times in the same turn\".";

    private static ActionAbility specialNamed(String name) {
        List<ActionAbility> abilities = CardData.parseActionAbilities(
                "[[s]]" + name + "[[/]] 《S》: Choose 1 Forward. Deal it 5000 damage.");
        assertEquals(1, abilities.size(), "the probe ability should parse as one Special");
        assertEquals(name, abilities.get(0).abilityName());
        return abilities.get(0);
    }

    @Test
    void rapidFireIsDescribedByItsGateAndWhatItUnlocks() {
        CardData bartz = makeForward("Bartz", "Wind", 3, 7000);
        assertEquals("IfSourceUsedSpecialsThisTurn",
                ActionResolver.matchedPatternName(BARTZ_7_059L_EFFECT, bartz));
        assertEquals("IfSourceUsedSpecialsThisTurn(UntilEotGainsPowerTraitsAndQuoted)",
                ActionResolver.fullDescription(BARTZ_7_059L_EFFECT, bartz));
    }

    @Test
    void rapidFireDoesNothingUntilBothSpecialsHaveBeenUsed() {
        MainWindow mw = new MainWindow();
        CardData bartz = makeForward("Bartz", "Wind", 3, 7000);
        placeP1Forward(mw, bartz);
        Consumer<GameContext> fn = ActionResolver.parse(BARTZ_7_059L_EFFECT, bartz);
        assertNotNull(fn);

        fn.accept(mw.buildGameContext(true));
        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "neither Special used yet");

        mw.specialAbilitiesUsedThisTurn.add(new UsedSpecialAbility(bartz, specialNamed("Spellblade")));
        fn.accept(mw.buildGameContext(true));
        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE), "one of the two is not enough");
    }

    @Test
    void rapidFireGrantsHasteBraveAndTheThirdAttackOnceBothAreUsed() {
        MainWindow mw = new MainWindow();
        CardData bartz = makeForward("Bartz", "Wind", 3, 7000);
        placeP1Forward(mw, bartz);
        mw.specialAbilitiesUsedThisTurn.add(new UsedSpecialAbility(bartz, specialNamed("Spellblade")));
        mw.specialAbilitiesUsedThisTurn.add(new UsedSpecialAbility(bartz, specialNamed("Dual-Wield")));

        ActionResolver.parse(BARTZ_7_059L_EFFECT, bartz).accept(mw.buildGameContext(true));

        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
        assertEquals(3, mw.grantedMaxAttacks.get(bartz),
                "the quoted clause was already handled — only the gate in front of it was missing");
    }

    @Test
    void anotherCopyOfBartzDoesNotUnlockThisOne() {
        // The record is read by identity: the question is what this Bartz has done.
        MainWindow mw = new MainWindow();
        CardData bartz  = makeForward("Bartz", "Wind", 3, 7000);
        CardData twin   = makeForward("Bartz", "Wind", 3, 7000);
        placeP1Forward(mw, bartz);
        mw.specialAbilitiesUsedThisTurn.add(new UsedSpecialAbility(twin, specialNamed("Spellblade")));
        mw.specialAbilitiesUsedThisTurn.add(new UsedSpecialAbility(twin, specialNamed("Dual-Wield")));

        ActionResolver.parse(BARTZ_7_059L_EFFECT, bartz).accept(mw.buildGameContext(true));

        assertFalse(mw.effectiveP1HasTrait(0, CardData.Trait.HASTE));
    }

    // =========================================================================================
    // Ninja 2-013C: "When Ninja is blocked, deal the blocking Forward 2000 damage."
    //
    // The break half of this family was wired (6-088L Estinien's "break the blocking Forward"),
    // the damage half was not. "The blocking Forward" is not a choice — it is whoever blocked this
    // attack, which only the block event knows — so it is not a member of the "Choose 1 blocking
    // Forward. Deal it N damage." family (21-029R Squall) that the resolver already had.
    //
    // No new primitive: the sentence names no attacker because the card *is* the attacker, so it
    // asks the same question DAMAGE_TO_COMBAT_BLOCKER already answers for the printings that name
    // one ("Deal N damage to the Forward that blocks [Name]"). Both wordings now go through one
    // lookup, so they cannot disagree about who the blocker is.
    // =========================================================================================

    private static final String NINJA_2_013C_PING = "deal the blocking Forward 2000 damage.";

    /** Ninja on P1's row, blocked by a P2 Forward — the state a declared block leaves behind. */
    private static MainWindow blockedNinjaBoard(CardData ninja, CardData blocker) {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, ninja);
        placeP2Forward(mw, blocker);
        // Set between "Blocker Declared" and resolveCombat, which is exactly the window an
        // is-blocked trigger fires in.
        mw.p2BlockingIdx      = 0;
        mw.p2BlockedByAttacker = ninja;
        return mw;
    }

    @Test
    void ninjaParsesAsTheDamageTwinOfTheBreakSibling() {
        CardData ninja = makeForward("Ninja", "Fire", 2, 5000);
        assertEquals("DamageBlockingForward", ActionResolver.matchedPatternName(NINJA_2_013C_PING, ninja));
        assertEquals("BreakBlockingForward",
                ActionResolver.matchedPatternName("break the blocking Forward.", ninja),
                "and the sibling it was modelled on is unchanged");
    }

    @Test
    void ninjaDamagesWhicheverForwardBlockedHim() {
        CardData ninja   = makeForward("Ninja", "Fire", 2, 5000);
        CardData blocker = makeForward("Blocker", "Ice", 3, 7000);
        MainWindow mw = blockedNinjaBoard(ninja, blocker);

        ActionResolver.parse(NINJA_2_013C_PING, ninja).accept(mw.buildGameContext(true));

        assertEquals(2000, mw.p2ForwardDamage.get(0), "the blocker takes the 2000");
        assertTrue(mw.p2ForwardCards.contains(blocker), "7000 power survives it");
    }

    @Test
    void ninjaBreaksABlockerTheDamageIsLethalTo() {
        CardData ninja   = makeForward("Ninja", "Fire", 2, 5000);
        CardData blocker = makeForward("Chip", "Ice", 1, 2000);
        MainWindow mw = blockedNinjaBoard(ninja, blocker);
        mw.gameState.getIdentity().put(blocker, false);

        ActionResolver.parse(NINJA_2_013C_PING, ninja).accept(mw.buildGameContext(true));

        assertTrue(mw.p2ForwardCards.isEmpty(), "2000 is lethal to a 2000-power blocker");
        assertTrue(mw.gameState.getP2BreakZone().contains(blocker));
    }

    @Test
    void ninjaDoesNothingWhenTheAttackWentUnblocked() {
        // The trigger cannot fire unblocked, but the effect must no-op rather than pick a victim
        // if it is ever resolved without a blocker on record.
        CardData ninja = makeForward("Ninja", "Fire", 2, 5000);
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, ninja);
        placeP2Forward(mw, makeForward("Bystander", "Ice", 3, 7000));

        ActionResolver.parse(NINJA_2_013C_PING, ninja).accept(mw.buildGameContext(true));

        assertEquals(0, mw.p2ForwardDamage.get(0), "nobody blocked, so nobody is the blocking Forward");
    }

    @Test
    void theBlockingForwardDamagePatternDoesNotClaimTheScalingWording() {
        // Yuffie 25-049C ends her sentence with the same phrase but scales the damage by a counter
        // ("deal 4000 damage for each Shuriken Counter placed on Yuffie to the blocking Forward").
        // A find() on a loose pattern would take a flat 4000 out of it; this one is anchored.
        CardData yuffie = makeForward("Yuffie", "Wind", 2, 4000);
        assertNotEquals("DamageBlockingForward", ActionResolver.matchedPatternName(
                YUFFIE_25_049C_PAYOFF, yuffie));
    }

    // =========================================================================================
    // Abilities on "the Forward blocking [card]": 1-112R Delita, 4-020R Marche, 5-112R Naghi by a
    // choice, 8-148S Yugiri and 9-099R Livia without one. They are used in the priority round after
    // the block (rule 10.1.3.6), and a blocked party is blocked as one Character (10.1.3.4), so its
    // blocker is blocking every member.
    // =========================================================================================


    /** Declares {@code attackers} for {@code isP1}, blocked by the other side's Forward in slot 1. */
    private static void declareBlocked(MainWindow mw, boolean isP1, CardData... attackers) {
        for (CardData c : List.of(makeForward("Bystander", "Ice", 3, 7000), makeForward("Blocker", "Ice", 3, 7000)))
            if (isP1) placeP2Forward(mw, c); else placeP1Forward(mw, c);
        (isP1 ? mw.p1DeclaredAttackers : mw.p2DeclaredAttackers).addAll(List.of(attackers));
        CardData one = attackers.length == 1 ? attackers[0] : null;   // a party names no one attacker
        if (isP1) { mw.p2BlockingIdx = 1; mw.p2BlockedByAttacker = one; }
        else      { mw.p1BlockingIdx = 1; mw.p1BlockedByAttacker = one; }
    }

    @Test
    void anAbilityOnTheForwardBlockingACardIsUsedOnceItsBlockIsDeclared() {
        for (boolean isP1 : new boolean[] { true, false }) for (String text : ON_THE_BLOCKER) for (boolean party : new boolean[] { false, true }) {
            String of = (isP1 ? "P1, " : "P2, ") + text + (party ? " in a party" : "");
            MainWindow mw = inAttackOf(isP1);
            CardData hero = heroBesidePal(mw, isP1, text);
            CardData pal  = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).get(1);
            mw.attackSubStep = 2;
            assertFalse(heroCanUseIt(mw, hero, isP1), "no Forward is blocking: " + of);

            declareBlocked(mw, isP1, party ? new CardData[] { pal, hero } : new CardData[] { hero });
            assertTrue(heroCanUseIt(mw, hero, isP1), "the round after the block: " + of);

            GameContext ctx = mw.buildGameContext(isP1);
            if (isP1) ctx.preloadTargets(List.of(new ForwardTarget(false, 1, ForwardTarget.CardZone.FORWARD)));   // P2 picks its own
            ActionResolver.parse(hero.actionAbilities().get(0).effectText(), hero).accept(ctx);
            List<CardData> theirs = isP1 ? mw.p2ForwardCards : mw.p1ForwardCards;
            assertEquals(List.of("Bystander"), theirs.stream().map(CardData::name).toList(), "the blocker breaks: " + of);
        }
    }

    @Test
    void anEffectOnTheForwardThatBlocksACardReachesTheBlockerOfItsParty() {
        // 2-013C Ninja, 15-096C Noel, 21-125S Onion Knight and 25-049C Yuffie deal damage; 2-114C Ninja breaks.
        for (String text : List.of("deal the blocking Forward 2000 damage.", "deal 6000 damage to the Forward that blocks Hero.",
                "Deal 10000 damage to the Forward that blocks Hero.", "deal 4000 damage for each Shuriken Counter placed on Hero "
                + "to the blocking Forward. Then, remove all Shuriken Counters from Hero.",
                "Break Hero as well as the Forward that blocks or is blocked by Hero."))
            for (boolean isP1 : new boolean[] { true, false }) for (boolean inParty : new boolean[] { true, false }) {
                MainWindow mw = inAttackOf(isP1);
                CardData hero = heroBesidePal(mw, isP1, "");
                List<CardData> ours = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards, theirs = isP1 ? mw.p2ForwardCards : mw.p1ForwardCards;
                CardData pal = ours.get(1), friend = makeForward("Friend", "Fire", 3, 5000);
                if (isP1) placeP1Forward(mw, friend); else placeP2Forward(mw, friend);
                mw.gameState.placeCounters(hero, "Shuriken", 2);
                declareBlocked(mw, isP1, pal, inParty ? hero : friend);
                CardData blocker = theirs.get(1);

                ActionResolver.parse(text, hero).accept(mw.buildGameContext(isP1));

                String of = (isP1 ? "P1, " : "P2, ") + text;
                List<Integer> damage = isP1 ? mw.p2ForwardDamage : mw.p1ForwardDamage;
                assertEquals(0, damage.get(0), "never the Forward standing beside the blocker: " + of);
                boolean hit = !theirs.contains(blocker) || damage.get(1) > 0;
                assertEquals(inParty, hit, (inParty ? "a member of the blocked party: " : "a party Hero is not in: ") + of);
            }
    }

    /** 2-114C Ninja and 17-068R Duke Snakeheart, and 9-018R Bergan, for a card named Hero. */
    private static final List<String> BREAKS_ITS_BATTLE = List.of(
            "Break Hero as well as the Forward that blocks or is blocked by Hero.",
            "break Hero and any Forwards that are blocked by Hero.");
    private static final String BERGAN_9_018R = "deal 7000 damage to the Forward that blocks or is blocked by Hero.";

    /** Hero of {@code isP1}'s, in slot 1, blocking {@code attackers} — and a Forward of the attacker's that stays home. */
    private static CardData heroBlocks(MainWindow mw, boolean isP1, CardData... attackers) {
        CardData hero = makeForward("Hero", "Fire", 3, 5000);
        for (CardData c : List.of(makeForward("Beside", "Fire", 3, 5000), hero))
            if (isP1) placeP1Forward(mw, c); else placeP2Forward(mw, c);
        List<CardData> other = new ArrayList<>(List.of(makeForward("Home", "Ice", 3, 9000)));
        other.addAll(List.of(attackers));
        for (CardData c : other) if (isP1) placeP2Forward(mw, c); else placeP1Forward(mw, c);
        (isP1 ? mw.p2DeclaredAttackers : mw.p1DeclaredAttackers).addAll(List.of(attackers));
        CardData one = attackers.length == 1 ? attackers[0] : null;
        if (isP1) { mw.p1BlockingIdx = 1; mw.p1BlockedByAttacker = one; }
        else      { mw.p2BlockingIdx = 1; mw.p2BlockedByAttacker = one; }
        mw.attackSubStep = 2;
        return hero;
    }

    @Test
    void aCardThatBreaksWhatItBlocksBreaksTheWholeParty() {
        for (String text : BREAKS_ITS_BATTLE) for (boolean isP1 : new boolean[] { true, false }) for (boolean party : new boolean[] { true, false }) {
            MainWindow mw = inAttackOf(!isP1);
            CardData first = makeForward("First", "Ice", 3, 9000), second = makeForward("Second", "Ice", 3, 9000);
            CardData hero = heroBlocks(mw, isP1, party ? new CardData[] { first, second } : new CardData[] { first });

            ActionResolver.parse(text, hero).accept(mw.buildGameContext(isP1));

            String of = (isP1 ? "P1, " : "P2, ") + text + (party ? " a party" : "");
            assertEquals(List.of("Home"), (isP1 ? mw.p2ForwardCards : mw.p1ForwardCards).stream().map(CardData::name).toList(), of);
            assertEquals(List.of("Beside"), (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).stream().map(CardData::name).toList(), of);
        }
    }

    @Test
    void berganDamagesTheForwardHeIsInBattleWithFromEitherSide() {
        CardData anyHero = makeForward("Hero", "Fire", 3, 5000);
        assertEquals("DamageToBattlePartner", ActionResolver.matchedPatternName(BERGAN_9_018R, anyHero));
        assertNull(ActionResolver.parse(BERGAN_9_018R, makeForward("Other", "Fire", 3, 5000)), "another card's battle");
        for (boolean isP1 : new boolean[] { true, false }) {
            MainWindow mw = inAttackOf(!isP1);
            CardData hero = heroBlocks(mw, isP1, makeForward("First", "Ice", 3, 9000));
            ActionResolver.parse(BERGAN_9_018R, hero).accept(mw.buildGameContext(isP1));
            assertEquals(List.of(0, 7000), isP1 ? mw.p2ForwardDamage : mw.p1ForwardDamage, "the attacker he blocks");

            for (boolean party : new boolean[] { false, true }) {
                mw = inAttackOf(isP1);
                hero = heroBesidePal(mw, isP1, "");
                CardData pal = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).get(1);
                declareBlocked(mw, isP1, party ? new CardData[] { hero, pal } : new CardData[] { hero });
                ActionResolver.parse(BERGAN_9_018R, hero).accept(mw.buildGameContext(isP1));
                assertEquals(List.of("Bystander"), (isP1 ? mw.p2ForwardCards : mw.p1ForwardCards).stream()
                        .map(CardData::name).toList(), "7000 breaks the Forward blocking him");
            }
        }
    }

    @Test
    void bergansControllerSplitsHisDamageAcrossThePartyHeBlocks() {
        MainWindow mw = new MainWindow() {
            @Override List<Integer> showDivideDamageDialog(int damage, String prompt, List<CardData> cards) {
                assertEquals(7000, damage);
                assertEquals(List.of("First", "Second"), cards.stream().map(CardData::name).toList(), "the party, and no one else");
                return List.of(3000, 4000);
            }
        };
        CardData hero = heroBlocks(mw, true, makeForward("First", "Ice", 3, 9000), makeForward("Second", "Ice", 3, 9000));
        ActionResolver.parse(BERGAN_9_018R, hero).accept(mw.buildGameContext(true));
        assertEquals(List.of(0, 3000, 4000), mw.p2ForwardDamage);

        // The CPU's own: enough to break the member it can.
        mw = new MainWindow();
        hero = heroBlocks(mw, false, makeForward("Big", "Ice", 3, 9000), makeForward("Small", "Ice", 3, 6000));
        ActionResolver.parse(BERGAN_9_018R, hero).accept(mw.buildGameContext(false));
        assertEquals(List.of("Home", "Big"), mw.p1ForwardCards.stream().map(CardData::name).toList());
        assertEquals(List.of(0, 1000), mw.p1ForwardDamage);
    }

    @Test
    void theBlockerIsStillKnownOnceAnotherForwardHasLeftItsRow() {
        for (boolean isP1 : new boolean[] { true, false }) for (String text : ON_THE_BLOCKER) {
            MainWindow mw = inAttackOf(isP1);
            CardData hero = heroBesidePal(mw, isP1, text);
            declareBlocked(mw, isP1, hero);
            mw.attackSubStep = 2;
            CardData blocker = (isP1 ? mw.p2ForwardCards : mw.p1ForwardCards).get(1);

            if (isP1) mw.breakP2Forward(0); else mw.breakP1Forward(0);
            assertTrue(mw.isForwardBlocking(!isP1, 0), "the blocker has moved up to the first slot");
            assertTrue(heroCanUseIt(mw, hero, isP1), text);

            if (isP1) placeP2Forward(mw, makeForward("Late", "Ice", 3, 7000)); else placeP1Forward(mw, makeForward("Late", "Ice", 3, 7000));
            if (isP1) mw.breakP2Forward(0); else mw.breakP1Forward(0);
            assertFalse((isP1 ? mw.p2ForwardCards : mw.p1ForwardCards).contains(blocker));
            assertFalse(heroCanUseIt(mw, hero, isP1), "the blocker has gone, and the Forward in its slot is not blocking");
        }
    }

    @Test
    void theForwardBlockingAnotherAttackerIsNotTheOneBlockingThisCard() {
        for (boolean isP1 : new boolean[] { true, false }) for (String text : ON_THE_BLOCKER) {
            MainWindow mw = inAttackOf(isP1);
            CardData hero = heroBesidePal(mw, isP1, text);
            declareBlocked(mw, isP1, (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).get(1));
            mw.attackSubStep = 2;
            assertFalse(heroCanUseIt(mw, hero, isP1), "Pal attacked and was blocked, not Hero: " + text);
        }
    }

    // =========================================================================================
    // Yuffie 25-049C: "When Yuffie is blocked, deal 4000 damage for each Shuriken Counter placed
    // on Yuffie to the blocking Forward. Then, remove all Shuriken Counters from Yuffie."
    //
    // This reported as parsed and was worse than unparsed. REMOVE_ALL_COUNTERS is unanchored and
    // matched with find(), so it took its clause out of the sentence's tail and claimed the whole
    // ability — Yuffie removed every Shuriken Counter her attack trigger had banked and dealt no
    // damage at all. The reports counted her as working the entire time, because a card that
    // parses is not looked at again.
    //
    // Claimed whole or not at all, and read through the same blocker lookup as Ninja 2-013C's
    // flat-damage sibling. The count is taken at resolution — the xValue channel the other
    // "damage for each Counter" printings use (14-013C Koboldroid Yang, 14-028C Goblin) is filled
    // when an *action* ability is activated, and this is an auto ability with no such step.
    // =========================================================================================

    private static final String YUFFIE_25_049C_PAYOFF =
            "deal 4000 damage for each Shuriken Counter placed on Yuffie to the blocking Forward. "
            + "Then, remove all Shuriken Counters from Yuffie.";

    /** Yuffie blocked by a P2 Forward, holding {@code counters} Shuriken Counters. */
    private static MainWindow blockedYuffieBoard(CardData yuffie, CardData blocker, int counters) {
        MainWindow mw = new MainWindow();
        placeP1Forward(mw, yuffie);
        placeP2Forward(mw, blocker);
        mw.gameState.getIdentity().put(blocker, false);
        mw.gameState.placeCounters(yuffie, "Shuriken", counters);
        mw.p2BlockingIdx       = 0;
        mw.p2BlockedByAttacker = yuffie;
        return mw;
    }

    @Test
    void yuffieNoLongerReportsAsABareCounterWipe() {
        CardData yuffie = makeForward("Yuffie", "Wind", 2, 4000);
        assertEquals("DamageBlockingForwardPerCounterThenClear",
                ActionResolver.matchedPatternName(YUFFIE_25_049C_PAYOFF, yuffie),
                "RemoveAllCounters used to win this by finding its clause in the tail");
    }

    @Test
    void yuffieSpendsHerCountersOnDamageBeforeClearingThem() {
        CardData yuffie  = makeForward("Yuffie", "Wind", 2, 4000);
        CardData blocker = makeForward("Blocker", "Ice", 5, 9000);
        MainWindow mw = blockedYuffieBoard(yuffie, blocker, 2);

        ActionResolver.parse(YUFFIE_25_049C_PAYOFF, yuffie).accept(mw.buildGameContext(true));

        // 4000 x 2 counters. Read before the clear-down, which is the whole ordering question:
        // counted first, spent, then removed.
        assertEquals(8000, mw.p2ForwardDamage.get(0), "two counters are worth 8000, not 4000");
        assertEquals(0, mw.gameState.getCounters(yuffie, "Shuriken"), "and the counters are spent");
    }

    @Test
    void yuffieBreaksABlockerHerBankedCountersOutscale() {
        CardData yuffie  = makeForward("Yuffie", "Wind", 2, 4000);
        CardData blocker = makeForward("Blocker", "Ice", 5, 9000);
        MainWindow mw = blockedYuffieBoard(yuffie, blocker, 3);

        ActionResolver.parse(YUFFIE_25_049C_PAYOFF, yuffie).accept(mw.buildGameContext(true));

        assertTrue(mw.p2ForwardCards.isEmpty(), "12000 is lethal to a 9000-power blocker");
        assertTrue(mw.gameState.getP2BreakZone().contains(blocker));
    }

    @Test
    void yuffieWithNoCountersDealsNothingRatherThanWipingSilently() {
        // The state the old reading made permanent: nothing to scale off. It must now be visible as
        // "no damage", not as a counter wipe that looked like the ability had worked.
        CardData yuffie  = makeForward("Yuffie", "Wind", 2, 4000);
        CardData blocker = makeForward("Blocker", "Ice", 5, 9000);
        MainWindow mw = blockedYuffieBoard(yuffie, blocker, 0);

        ActionResolver.parse(YUFFIE_25_049C_PAYOFF, yuffie).accept(mw.buildGameContext(true));

        assertEquals(0, mw.p2ForwardDamage.get(0));
        assertTrue(mw.p2ForwardCards.contains(blocker));
    }

    @Test
    void theCompoundIsDeclinedWhenItsTwoHalvesDisagree() {
        // Both halves name a counter and a card, and they have to be the same counter on the same
        // card. Scaling off one and clearing another is not something this can express, so the
        // parser declines rather than half-applying it.
        //
        // Asked of the parser, not of parse(): the chain behind it still ends at the unanchored
        // REMOVE_ALL_COUNTERS, which would find its clause in either tail and claim the sentence as
        // a bare counter wipe. That is precisely the reading this parser is ordered ahead of for
        // the printing that exists, and these two synthetic texts show it is ordering rather than
        // luck that keeps Yuffie away from it.
        CardData yuffie = makeForward("Yuffie", "Wind", 2, 4000);
        assertNull(ActionResolverDamage.tryParseDamageBlockingForwardPerCounterThenClear(
                "deal 4000 damage for each Shuriken Counter placed on Yuffie to the blocking "
                + "Forward. Then, remove all Magic Counters from Yuffie.", yuffie),
                "different counter in each half");
        assertNull(ActionResolverDamage.tryParseDamageBlockingForwardPerCounterThenClear(
                "deal 4000 damage for each Shuriken Counter placed on Yuffie to the blocking "
                + "Forward. Then, remove all Shuriken Counters from Wakka.", yuffie),
                "the clear-down names a card that is not the source");
    }

    @Test
    void theFlatBlockingForwardDamageSiblingIsUnaffected() {
        // The two live next to each other in the chain; neither may claim the other's sentence.
        CardData ninja = makeForward("Ninja", "Fire", 2, 5000);
        assertEquals("DamageBlockingForward",
                ActionResolver.matchedPatternName("deal the blocking Forward 2000 damage.", ninja));
    }

    // =========================================================================================
    // Omega 14-117L: "At the end of each player's turn, if there is no Weapon Counter placed on
    // Omega, place 1 Weapon Counter on Omega. If 1 or more Weapon Counters are placed on Omega,
    // Omega deals your opponent 1 point of damage and remove all Weapon Counters from Omega
    // instead."
    //
    // Two exclusive branches, and only the first was reachable. tryParsePlaceCounters matches with
    // find(), so it located "place 1 Weapon Counter on Omega" inside the alternation and claimed
    // the whole ability — Omega banked a counter at the end of every turn and never converted one
    // into damage. Reported as parsed the entire time, so nothing looked at it again.
    //
    // Neither branch needed new machinery: both go back through parse(), which already reads
    // PlaceCounters, DealPlayerDamageToOpponent and RemoveAllCounters. What was missing was a gate
    // above them that sees the alternation whole.
    //
    // The second branch is itself two clauses, and that is its own trap: "Omega deals your opponent
    // 1 point of damage and remove all Weapon Counters from Omega" parses, on its own, as nothing
    // but the removal. A whole-text answer is not evidence the whole text was read, which is why
    // the run is split and both halves must resolve.
    // =========================================================================================

    private static final String OMEGA_14_117L_CYCLE =
            "if there is no Weapon Counter placed on Omega, place 1 Weapon Counter on Omega. "
            + "If 1 or more Weapon Counters are placed on Omega, Omega deals your opponent 1 point "
            + "of damage and remove all Weapon Counters from Omega instead.";

    @Test
    void omegaReadsBothBranchesRatherThanOnlyTheReachableOne() {
        CardData omega = makeForward("Omega", "Dark", 5, 9000);
        assertEquals("CounterAbsentElsePresentGate",
                ActionResolver.matchedPatternName(OMEGA_14_117L_CYCLE, omega),
                "PlaceCounters used to win this by finding the first branch's effect");
        assertEquals("IfNoCounter(Weapon: PlaceCounters | 1+: DealPlayerDamageToOpponent + RemoveAllCounters)",
                ActionResolver.fullDescription(OMEGA_14_117L_CYCLE, omega),
                "and the report now names the branch that was being dropped");
    }

    @Test
    void omegaBanksACounterWhenItHasNone() {
        MainWindow mw = new MainWindow();
        CardData omega = makeForward("Omega", "Dark", 5, 9000);
        placeP1Forward(mw, omega);

        ActionResolver.parse(OMEGA_14_117L_CYCLE, omega).accept(mw.buildGameContext(true));

        assertEquals(1, mw.gameState.getCounters(omega, "Weapon"));
        assertEquals(0, mw.gameState.getP2DamageZone().size(), "the empty branch deals nothing");
    }

    @Test
    void omegaSpendsItsCountersOnDamageOnceItHasAny() {
        MainWindow mw = new MainWindow();
        CardData omega = makeForward("Omega", "Dark", 5, 9000);
        placeP1Forward(mw, omega);
        mw.gameState.initializeP2MainDeck(
                List.of(makeForward("P2 Deck", "Ice", 2, 5000), makeForward("P2 Deck 2", "Ice", 2, 5000)),
                new Random());
        mw.gameState.placeCounters(omega, "Weapon", 2);

        ActionResolver.parse(OMEGA_14_117L_CYCLE, omega).accept(mw.buildGameContext(true));

        // Both halves of the "instead" branch: the damage that was being dropped, and the clear-down
        // that was all the old reading ever did.
        assertEquals(1, mw.gameState.getP2DamageZone().size(), "1 point of damage to the opponent");
        assertEquals(0, mw.gameState.getCounters(omega, "Weapon"), "and the counters are spent");
    }

    @Test
    void theTwoBranchGateRequiresItsFourNamesToAgree() {
        // The counter and the card are named twice each. A gate counting one counter and a payoff
        // spending another is not something this can express, so it is declined rather than guessed.
        CardData omega = makeForward("Omega", "Dark", 5, 9000);
        assertNull(ActionResolverState.tryParseCounterAbsentElsePresentGate(
                "if there is no Weapon Counter placed on Omega, place 1 Weapon Counter on Omega. "
                + "If 1 or more Barrier Counters are placed on Omega, Omega deals your opponent 1 "
                + "point of damage and remove all Barrier Counters from Omega instead.", omega, 0),
                "the two branches count different counters");
        assertNull(ActionResolverState.tryParseCounterAbsentElsePresentGate(
                "if there is no Weapon Counter placed on Shinryu, place 1 Weapon Counter on "
                + "Shinryu. If 1 or more Weapon Counters are placed on Shinryu, Shinryu deals your "
                + "opponent 1 point of damage and remove all Weapon Counters from Shinryu instead.", omega, 0),
                "the gate names a card that is not the source");
    }

    @Test
    void aBranchWithAnUnreadableClauseSinksTheWholeGate() {
        // Both branches must resolve or neither is claimed. Half a gate is what the old reading
        // was, and it is worse than leaving the ability visibly unread.
        CardData omega = makeForward("Omega", "Dark", 5, 9000);
        assertNull(ActionResolverState.tryParseCounterAbsentElsePresentGate(
                "if there is no Weapon Counter placed on Omega, place 1 Weapon Counter on Omega. "
                + "If 1 or more Weapon Counters are placed on Omega, Omega does something no "
                + "printed card has ever asked for and remove all Weapon Counters from Omega "
                + "instead.", omega, 0));
    }

    @Test
    void theSingleBranchCounterGateIsUnaffected() {
        // Number 24 20-036H's one-sentence gate keeps its own parser; the two-branch form sits
        // above it in the chain and must not claim it.
        CardData n24 = makeForward("Number 24", "Ice", 3, 7000);
        assertEquals("CountersOnSelfGate", ActionResolver.matchedPatternName(
                "if 3 or more Barrier Counters are placed on Number 24, dull Number 24.", n24));
    }

    // =========================================================================================

    // =========================================================================================
    // Malboro 4-142R — the "or is blocked" half of a granted trigger
    //
    // "Until the end of the turn, Malboro also becomes a Forward with 6000 power and 'When Malboro
    // blocks or is blocked, all the Forwards opponent controls lose 2000 power until the end of the
    // turn.'" The grant was registered as a block trigger only, and the is-blocked event reads a
    // different map — so it fired when Malboro blocked and never when Malboro attacked and was
    // blocked, which is the half the card is usually played for.
    //
    // The description was wrong too, and for a reason worth keeping: fullDescription reached the
    // all-Forwards power-boost reader before the become-Forward one, and that reader find()s the
    // boost printed inside the quotation. Malboro was reported as "AllFieldPowerBoost + ?" — a
    // sweep it does not perform.
    // =========================================================================================

    private static final String MALBORO_4_142R_EFFECT =
            "Until the end of the turn, Malboro also becomes a Forward with 6000 power and "
            + "\"When Malboro blocks or is blocked, all the Forwards opponent controls lose 2000 power "
            + "until the end of the turn.\" You can only use this ability once per turn.";

    @Test
    void malboroIsNoLongerDescribedAsASweepItDoesNotPerform() {
        CardData malboro = makeForward("Malboro", "Water", 3, 0);
        assertEquals("BecomeForwardUntilEot",
                ActionResolver.matchedPatternName(MALBORO_4_142R_EFFECT, malboro));
        assertEquals("BecomeForwardUntilEot",
                ActionResolver.fullDescription(MALBORO_4_142R_EFFECT, malboro),
                "the boost quoted inside the grant is not an effect this ability performs itself");
    }

    /** Seats Malboro as a P1 Monster and runs its ability, leaving the granted trigger armed. */
    private static CardData armedMalboro(MainWindow mw) {
        CardData malboro = makeForward("Malboro", "Water", 3, 0);
        mw.gameState.getIdentity().put(malboro, true);
        mw.placeCardInMonsterZone(malboro);
        ActionResolver.parse(MALBORO_4_142R_EFFECT, malboro).accept(mw.buildGameContext(true));
        return malboro;
    }

    @Test
    void malboroBecomesAForwardAndArmsBothHalvesOfItsTrigger() {
        MainWindow mw = new MainWindow();
        CardData malboro = armedMalboro(mw);

        assertEquals(6000, mw.p1MonsterForwardPower(0));
        // One granted ability, whose trigger the block and the is-blocked loops both answer to.
        assertTrue(mw.effectiveAutoAbilities(malboro).stream()
                .anyMatch(a -> a.trigger().equals("blocks or is blocked") && a.triggerCard().equals("Malboro")));
    }

    @Test
    void theGrantedTriggerFiresWhenMalboroIsBlocked() {
        // The half that was missing: Malboro attacks, the opponent blocks, and the opponent's row
        // should lose 2000 power.
        MainWindow mw = new MainWindow();
        CardData malboro = armedMalboro(mw);
        placeP2Forward(mw, makeForward("Blocker", "Fire", 3, 7000));
        placeP2Forward(mw, makeForward("Bystander", "Fire", 3, 7000));

        mw.autoAbilityTriggers.triggerAutoAbilitiesForIsBlocked(malboro, true);
        resolveStack(mw);

        assertEquals(5000, mw.effectiveP2ForwardPower(0));
        assertEquals(5000, mw.effectiveP2ForwardPower(1));
    }

    @Test
    void theGrantedTriggerStillFiresWhenMalboroBlocks() {
        MainWindow mw = new MainWindow();
        CardData malboro = armedMalboro(mw);
        placeP2Forward(mw, makeForward("Attacker", "Fire", 3, 7000));

        mw.autoAbilityTriggers.triggerAutoAbilitiesForBlock(malboro, true);
        resolveStack(mw);

        assertEquals(5000, mw.effectiveP2ForwardPower(0));
    }

    @Test
    void aGrantThatOnlySaysBlocksIsNotArmedForBeingBlocked() {
        // 18-089H Echidna's wording. The clause is granted as the trigger it prints, so naming one
        // event does not answer for the other.
        MainWindow mw = new MainWindow();
        CardData echidna = makeForward("Echidna", "Water", 4, 0);
        mw.gameState.getIdentity().put(echidna, true);
        mw.placeCardInMonsterZone(echidna);

        ActionResolver.parse("Until the end of the turn, Echidna also becomes a Forward with 8000 power "
                + "and \"When Echidna blocks, draw 1 card.\"", echidna).accept(mw.buildGameContext(true));

        int hand = mw.gameState.getP1Hand().size();
        mw.gameState.getP1MainDeck().addFirst(makeForward("Drawn", "Water", 2, 5000));
        mw.gameState.getP1MainDeck().addFirst(makeForward("Drawn", "Water", 2, 5000));
        mw.autoAbilityTriggers.triggerAutoAbilitiesForIsBlocked(echidna, true);
        resolveStack(mw);
        assertEquals(hand, mw.gameState.getP1Hand().size(), "the clause says nothing about being blocked");

        mw.autoAbilityTriggers.triggerAutoAbilitiesForBlock(echidna, true);
        resolveStack(mw);
        assertEquals(hand + 1, mw.gameState.getP1Hand().size());
    }

    // =========================================================================================

    // =========================================================================================
    // Gilgamesh 1-128R "Morphing Time" — the sentence the doubling parser was eating
    //
    // "Until the end of the turn, Gilgamesh doubles its power and gains First Strike and Brave.
    // Gilgamesh can attack twice this turn. You can use this ability only during your turn."
    //
    // The doubling parser claims the whole ability, and its traits group stops at the first "." —
    // so the second attack, which is what the ability is played for, was silently discarded.
    // Gilgamesh doubled and gained its keywords and then attacked once.
    //
    // The trailing sentence is read as one specific, anchored form rather than dispatched through
    // parse(). That group stops at the first "." wherever it falls, including inside a quotation:
    // 17-084C Lorenzo's tail is the back half of a quoted ability, and handing that to the general
    // chain would resolve a fragment as an effect of its own.
    // =========================================================================================

    private static final String MORPHING_TIME_EFFECT =
            "Until the end of the turn, Gilgamesh doubles its power and gains First Strike and Brave. "
            + "Gilgamesh can attack twice this turn. You can use this ability only during your turn.";

    @Test
    void morphingTimeDoublesPowerGrantsKeywordsAndTheSecondAttack() {
        MainWindow mw = new MainWindow();
        CardData gilgamesh = makeForward("Gilgamesh", "Lightning", 3, 7000);
        placeP1Forward(mw, gilgamesh);

        ActionResolver.parse(MORPHING_TIME_EFFECT, gilgamesh).accept(mw.buildGameContext(true));

        assertEquals(14000, mw.effectiveP1ForwardPower(0), "7000 doubled");
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.FIRST_STRIKE));
        assertTrue(mw.effectiveP1HasTrait(0, CardData.Trait.BRAVE));
        assertEquals(2, mw.grantedMaxAttacks.get(gilgamesh),
                "the sentence the traits group used to stop in front of");
    }

    @Test
    void theRestrictionSentenceIsNotMistakenForTheAttackClause() {
        // "You can use this ability only during your turn." is a flag on the ability, stripped
        // before the trailing sentence is matched rather than parsed as an effect.
        CardData gilgamesh = makeForward("Gilgamesh", "Lightning", 3, 7000);
        assertEquals("StandaloneDoublesItsPowerUntil",
                ActionResolver.matchedPatternName(MORPHING_TIME_EFFECT, gilgamesh));

        List<ActionAbility> abilities = CardData.parseActionAbilities(
                "[[s]]Gilgamesh Morphing Time [[/]]《S》《Lightning》《Lightning》: " + MORPHING_TIME_EFFECT);
        assertEquals(1, abilities.size());
        assertTrue(abilities.get(0).yourTurnOnly(), "carried as a flag, not resolved as an effect");
    }

    @Test
    void aDoublingWithNoTrailingSentenceGrantsNoExtraAttack() {
        MainWindow mw = new MainWindow();
        CardData gilgamesh = makeForward("Gilgamesh", "Lightning", 3, 7000);
        placeP1Forward(mw, gilgamesh);

        ActionResolver.parse("Until the end of the turn, Gilgamesh doubles its power.", gilgamesh)
                .accept(mw.buildGameContext(true));

        assertEquals(14000, mw.effectiveP1ForwardPower(0));
        assertNull(mw.grantedMaxAttacks.get(gilgamesh));
    }

    @Test
    void aTrailingSentenceNamingAnotherCardIsIgnored() {
        // The grant acts on the source, so a sentence naming someone else must not arm it.
        MainWindow mw = new MainWindow();
        CardData gilgamesh = makeForward("Gilgamesh", "Lightning", 3, 7000);
        placeP1Forward(mw, gilgamesh);

        ActionResolver.parse("Until the end of the turn, Gilgamesh doubles its power. "
                + "Bartz can attack twice this turn.", gilgamesh).accept(mw.buildGameContext(true));

        assertNull(mw.grantedMaxAttacks.get(gilgamesh));
    }

    @Test
    void aQuotedTailIsNotMistakenForTheAttackClause() {
        // 17-084C Lorenzo's shape. The traits group stops at the "." inside the quotation, so what
        // the trailing-sentence check is handed is the fragment `Add it to your hand."`. The
        // anchored pattern declines it, which is the whole reason this reads one specific sentence
        // rather than dispatching whatever follows through parse().
        //
        // Called directly: Lorenzo does not reach this parser through parse() at all — the choose
        // chain claims the ability off the clause printed inside the quotation, so the card neither
        // doubles nor gains the trigger. That is a separate, pre-existing gap.
        MainWindow mw = new MainWindow();
        CardData lorenzo = makeForward("Lorenzo", "Earth", 3, 7000);
        placeP1Forward(mw, lorenzo);
        int handBefore = mw.gameState.getP1Hand().size();

        Consumer<GameContext> fn = ActionResolverPower.tryParseStandaloneDoublesItsPowerUntil(
                "until the end of the turn, Lorenzo doubles its power and gains "
                + "\"When Lorenzo deals damage to your opponent, choose 1 Character in your Break Zone. "
                + "Add it to your hand.\"", lorenzo);
        assertNotNull(fn);
        fn.accept(mw.buildGameContext(true));

        assertEquals(14000, mw.effectiveP1ForwardPower(0), "the doubling half still happens");
        assertEquals(handBefore, mw.gameState.getP1Hand().size(), "and the fragment resolved nothing");
        assertNull(mw.grantedMaxAttacks.get(lorenzo));
    }

    // =========================================================================================

	// =========================================================================================
	// Board behaviour — Halicarnassus 7-119H: "When Halicarnassus enters the field, all the
	// Forwards opponent controls lose their abilities until the end of the turn."
	//
	// The primitive and the pattern both already existed; what did not was the possessive. The
	// pattern demanded "lose all abilities", so the only two printings that say "lose their
	// abilities" — Halicarnassus and 24-105R Malboro's longer form — fell through it and the
	// ability did nothing at all.
	// =========================================================================================

	private static final String HALICARNASSUS_ETF =
			"all the Forwards opponent controls lose their abilities until the end of the turn.";

	@Test
	void halicarnassusStripsEveryForwardTheOpponentControls() {
		MainWindow mw = new MainWindow();
		CardData hali = makeForward("Halicarnassus", "Water", 3, 7000);
		placeP2Forward(mw, hali);
		CardData ally = makeForward("Ally", "Water", 3, 7000);
		placeP2Forward(mw, ally);
		CardData first  = makeForward("First",  "Fire", 3, 7000);
		CardData second = makeForward("Second", "Fire", 4, 8000);
		placeP1Forward(mw, first);
		placeP1Forward(mw, second);

		resolveAsP2(mw, HALICARNASSUS_ETF, hali);

		assertTrue(mw.lostAbilitiesCards.contains(first),  "every Forward on the far side, not just one");
		assertTrue(mw.lostAbilitiesCards.contains(second));
		assertFalse(mw.lostAbilitiesCards.contains(hali),  "and nothing on Halicarnassus' own side");
		assertFalse(mw.lostAbilitiesCards.contains(ally));
	}

	@Test
	void andGivesThoseAbilitiesBackAtTheEndOfTheTurn() {
		MainWindow mw = new MainWindow();
		CardData hali = makeForward("Halicarnassus", "Water", 3, 7000);
		placeP2Forward(mw, hali);
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, victim);

		resolveAsP2(mw, HALICARNASSUS_ETF, hali);
		assertTrue(mw.lostAbilitiesCards.contains(victim));

		GameContext ctx = mw.buildGameContext(false);
		for (Consumer<GameContext> eot : List.copyOf(mw.endOfTurnEffects)) eot.accept(ctx);

		assertFalse(mw.lostAbilitiesCards.contains(victim),
				"the wording is 'until the end of the turn', so the strip has to be scheduled off");
	}

	@Test
	void theLongerMalboroWordingIsReadByItsOwnParserRatherThanOffThisPrefix() {
		// "…lose all their abilities and 3000 power." shares this text's whole prefix and is a
		// different effect — it strips abilities AND sweeps power. This used to assert that
		// nothing claimed it, which was true and also why 24-105R Malboro did nothing; what it
		// locks now is that the ability-only parser still refuses it and the pair-parser takes it.
		String malboro = "all the Forwards opponent controls lose all their abilities and 3000 power.";
		assertNull(ActionResolverFieldAbility.tryParseOppFwdsLoseAllAbilitiesEot(malboro),
				"the ability-only parser anchors with matches(), so the prefix cannot claim it");
		assertEquals("OppFwdsLoseAllAbilitiesAndPowerEot",
				ActionResolver.matchedPatternName(malboro, null));
	}

    // =========================================================================================

	// =========================================================================================
	// Effect wiring + board behaviour — Qator Bashtar 22-058H: "When Qator Bashtar enters the
	// field, choose 1 Forward of power 4000 or less in your Break Zone. Play it onto the field.
	// Its auto-ability will not trigger."
	//
	// The first two sentences already resolved through the choose chain's PlayOntoField followup.
	// The third reached the generic secondary parse, matched nothing, and became a log line — so
	// the Forward Qator brought back entered the field with its own enters-the-field trigger
	// firing, which is exactly what the sentence forbids. It is not an effect that follows the
	// play; it qualifies it, and has to be read where the play happens.
	// =========================================================================================

	private static final String QATOR_ETF =
			"choose 1 Forward of power 4000 or less in your Break Zone. Play it onto the field. "
			+ "Its auto-ability will not trigger.";

	@Test
	void qatorPlaysTheChosenForwardThroughTheSuppressingPrimitive() {
		GameContext ctx = mock(GameContext.class);
		ForwardTarget picked = new ForwardTarget(true, 0, ForwardTarget.CardZone.BREAK_ZONE);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharactersFromBreakZone(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(new ArrayList<>(List.of(picked)));

		Consumer<GameContext> effect =
				ActionResolver.parse(QATOR_ETF, makeForward("Qator Bashtar", "Earth", 4, 8000));
		assertNotNull(effect);
		effect.accept(ctx);

		verify(ctx).playTargetOntoFieldNoAutoAbility(picked);
		verify(ctx, never()).playTargetOntoField(any());
	}

	/** A Forward with an enters-the-field ability, sitting in P2's Break Zone ready to be played. */
	private static MainWindow revenantInBreakZone() {
		MainWindow mw = new MainWindow();
		CardData revived = makeAutoAbilityForward("Revenant", "Earth", 4000,
				"When Revenant enters the field, draw 1 card.");
		mw.gameState.getIdentity().put(revived, false);
		mw.gameState.getP2BreakZone().add(revived);
		return mw;
	}

	/** The Break Zone target for the only card in P2's Break Zone. */
	private static ForwardTarget p2BreakZoneTop() {
		return new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE);
	}

	@Test
	void andTheRevivedForwardsEntersTheFieldTriggerDoesNotFire() {
		MainWindow mw = revenantInBreakZone();
		CardData revived = mw.gameState.getP2BreakZone().get(0);

		mw.buildGameContext(false).playTargetOntoFieldNoAutoAbility(p2BreakZoneTop());

		assertTrue(mw.p2ForwardCards.contains(revived), "it is still played onto the field");
		assertTrue(mw.gameState.getStack().isEmpty(),
				"but its own enters-the-field ability never reached the Stack");
	}

	@Test
	void aPlainPlayOntoFieldStillLetsThatTriggerFire() {
		MainWindow mw = revenantInBreakZone();

		mw.buildGameContext(false).playTargetOntoField(p2BreakZoneTop());

		assertEquals(1, mw.gameState.getStack().size(),
				"the suppression is Qator's sentence, not something every Break Zone play does");
	}

	@Test
	void andASuppressedPlayDoesNotSilenceWhateverEntersAfterIt() {
		// The suppression is a one-shot flag consumed by the trigger it was armed for. Left
		// standing it would swallow the next arrival's trigger too — a bug that only shows up a
		// play later, and nowhere near the card that caused it.
		MainWindow mw = revenantInBreakZone();
		mw.buildGameContext(false).playTargetOntoFieldNoAutoAbility(p2BreakZoneTop());
		assertEquals(0, mw.suppressAutoAbilityForNextCards, "the suppression was consumed, not left armed");

		placeP2Forward(mw, makeAutoAbilityForward("Latecomer", "Earth", 7000,
				"When Latecomer enters the field, draw 1 card."));

		assertEquals(1, mw.gameState.getStack().size());
	}

    // =========================================================================================

	// =========================================================================================
	// Board behaviour — Livia 9-099R: "When Livia enters the field, if the cost to play Livia
	// didn't include CP of 3 or more different Elements, put Livia into the Break Zone."
	//
	// The negated member of the cast-payment family, and the only printing of it. The affirmative
	// wording is stripped off the trigger into AutoAbility.castPaymentMinElements, a floor — which
	// cannot say "fewer than" — so this one is read as a gate over the whole effect instead.
	//
	// Which payment it asks about is the point of the card. The seat-wide record is whatever was
	// last paid for anything, so a Livia put onto the field by some other card's effect would
	// inherit the previous cast's Elements and stay. The gate goes through the card-scoped query,
	// and a Livia nobody paid for reads as nothing paid at all.
	// =========================================================================================

	private static final String LIVIA_ETF =
			"if the cost to play Livia didn't include CP of 3 or more different Elements, "
			+ "put Livia into the Break Zone.";

	/** Livia on P1's field, with {@code paid} recorded as the payment that put her there. */
	private static MainWindow liviaBoard(CardData livia, String... paid) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, livia);
		mw.lastCastPaymentElements.addAll(List.of(paid));
		mw.lastCastPaymentCard = livia;
		return mw;
	}

	private static void resolveAsP1(MainWindow mw, String text, CardData source) {
		Consumer<GameContext> effect = ActionResolver.parse(text, source);
		assertNotNull(effect, "the printed wording has to parse for the rest of this to mean anything");
		effect.accept(mw.buildGameContext(true));
	}

	@Test
	void liviaStaysWhenThreeElementsPaidForHer() {
		CardData livia = makeForward("Livia", "Lightning", 3, 9000);
		MainWindow mw = liviaBoard(livia, "Lightning", "Fire", "Ice");

		resolveAsP1(mw, LIVIA_ETF, livia);

		assertTrue(mw.p1ForwardCards.contains(livia));
		assertFalse(mw.gameState.getP1BreakZone().contains(livia));
	}

	@Test
	void butGoesStraightToTheBreakZoneOnTwo() {
		CardData livia = makeForward("Livia", "Lightning", 3, 9000);
		MainWindow mw = liviaBoard(livia, "Lightning", "Fire");

		resolveAsP1(mw, LIVIA_ETF, livia);

		assertFalse(mw.p1ForwardCards.contains(livia));
		assertTrue(mw.gameState.getP1BreakZone().contains(livia));
	}

	@Test
	void aLiviaNobodyPaidForIsNotSavedByTheLastCastOnRecord() {
		// She was put onto the field some other way — off the Break Zone, out of the deck — while
		// the seat's payment record still holds the three Elements spent on the card before her.
		CardData livia = makeForward("Livia", "Lightning", 3, 9000);
		MainWindow mw = liviaBoard(livia, "Lightning", "Fire", "Ice");
		mw.lastCastPaymentCard = makeForward("Somebody Else", "Fire", 5, 9000);

		resolveAsP1(mw, LIVIA_ETF, livia);

		assertTrue(mw.gameState.getP1BreakZone().contains(livia),
				"the payment on record bought a different card, so it bought her nothing");
	}

	@Test
	void theNegatedGateOnlyAnswersForTheCardThatPrintsIt() {
		assertNull(ActionResolver.parse(LIVIA_ETF, makeForward("Someone Else", "Lightning", 3, 9000)),
				"like the rest of the family, it asks about its own carrier's arrival");
	}

    // =========================================================================================

	// =========================================================================================
	// Board behaviour — Cloud of Darkness 25-092C: "When Cloud of Darkness enters the field, your
	// opponent selects up to 2 Forwards they control. Then, put all the Forwards opponent controls
	// other than the selected Forwards into the Break Zone."
	//
	// Two sentences tied together only by "the selected Forwards", which the sentence splitter
	// does not read as a backward reference. Left to it, the second resolves alone as an unbounded
	// "put all the Forwards opponent controls into the Break Zone" — the opponent's whole row, with
	// no selection in front of it. So the pair is read as one pattern.
	//
	// The choice is the opponent's, and what they pick is what *survives*: the controller picking
	// instead would be the same sentence read backwards.
	// =========================================================================================

	private static final String COD_ETF =
			"your opponent selects up to 2 Forwards they control. Then, put all the Forwards "
			+ "opponent controls other than the selected Forwards into the Break Zone.";

	@Test
	void cloudOfDarknessLeavesTheOpponentTheTwoTheyPicked() {
		MainWindow mw = new MainWindow();
		CardData cod = makeForward("Cloud of Darkness", "Water", 5, 8000);
		placeP1Forward(mw, cod);
		// P2 answers for itself here, and keeps what it can least afford to lose — the two
		// costliest — so Cheap is the one that goes.
		CardData cheap = makeForward("Cheap", "Ice", 1, 3000);
		CardData mid   = makeForward("Mid",   "Ice", 4, 8000);
		CardData dear  = makeForward("Dear",  "Ice", 6, 9000);
		placeP2Forward(mw, cheap);
		placeP2Forward(mw, mid);
		placeP2Forward(mw, dear);

		resolveAsP1(mw, COD_ETF, cod);

		assertTrue(mw.p2ForwardCards.contains(mid));
		assertTrue(mw.p2ForwardCards.contains(dear));
		assertFalse(mw.p2ForwardCards.contains(cheap));
		assertTrue(mw.gameState.getP2BreakZone().contains(cheap));
	}

	@Test
	void andTakesNothingFromTheControllersOwnSide() {
		MainWindow mw = new MainWindow();
		CardData cod = makeForward("Cloud of Darkness", "Water", 5, 8000);
		CardData ally = makeForward("Ally", "Water", 2, 5000);
		placeP1Forward(mw, cod);
		placeP1Forward(mw, ally);
		placeP2Forward(mw, makeForward("A", "Ice", 3, 7000));
		placeP2Forward(mw, makeForward("B", "Ice", 3, 7000));
		placeP2Forward(mw, makeForward("C", "Ice", 3, 7000));

		resolveAsP1(mw, COD_ETF, cod);

		assertEquals(2, mw.p1ForwardCards.size(), "the effect names only the Forwards opponent controls");
		assertTrue(mw.p1ForwardCards.contains(cod));
		assertTrue(mw.p1ForwardCards.contains(ally));
		assertEquals(2, mw.p2ForwardCards.size(), "and leaves the far side exactly the 2 it may keep");
	}

	@Test
	void anOpponentAtOrUnderTheLimitLosesNothing() {
		MainWindow mw = new MainWindow();
		CardData cod = makeForward("Cloud of Darkness", "Water", 5, 8000);
		placeP1Forward(mw, cod);
		placeP2Forward(mw, makeForward("A", "Ice", 3, 7000));
		placeP2Forward(mw, makeForward("B", "Ice", 3, 7000));

		resolveAsP1(mw, COD_ETF, cod);

		assertEquals(2, mw.p2ForwardCards.size());
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

    // =========================================================================================

	// =========================================================================================
	// Board behaviour — the two-sided printings of the same effect: Cloud of Darkness 18-091R
	// ("each player selects 1 Forward they control. Then, put all the Forwards other than the
	// selected Forwards into the Break Zone.") and 1-158H, which says it in the passive ("All the
	// Forwards that were not selected are put into the Break Zone."). With 25-092C above, those
	// three are the whole family in the corpus.
	//
	// Neither sweep names a side, and that silence is the effect: it takes the controller's own
	// row too, Cloud of Darkness included. That is also what made the sentence split dangerous
	// here in a way it is not for 25-092C — resolved alone the sweep does not merely empty the
	// opponent's board, it empties both.
	//
	// Only the AI's half of the selection can be driven from a test: a seat answered by the local
	// player answers through a modal selection bar. So these run with P2 as the controller and P1
	// holding nothing, which is also the path where a seat with no Forwards is skipped rather than
	// asked. The both-sides wiring is pinned against a mock instead.
	// =========================================================================================

	private static final String COD_EACH_PLAYER_IMPERATIVE =
			"each player selects 1 Forward they control. Then, put all the Forwards other than "
			+ "the selected Forwards into the Break Zone.";

	private static final String COD_EACH_PLAYER_PASSIVE =
			"each Player selects 1 Forward he/she controls. "
			+ "All the Forwards that were not selected are put into the Break Zone.";

	@Test
	void bothWordingsOfTheTwoSidedFormReachTheSamePrimitive() {
		for (String text : List.of(COD_EACH_PLAYER_IMPERATIVE, COD_EACH_PLAYER_PASSIVE)) {
			GameContext ctx = mock(GameContext.class);
			Consumer<GameContext> effect =
					ActionResolver.parse(text, makeForward("Cloud of Darkness", "Water", 6, 7000));
			assertNotNull(effect, text);
			effect.accept(ctx);

			verify(ctx).eachPlayerSelectForwardsBreakRest(1);
			verify(ctx, never()).opponentSelectsUpToNForwardsBreakRest(anyInt());
		}
	}

	@Test
	void theOpponentOnlyWordingIsNotClaimedByTheTwoSidedParser() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(COD_ETF, makeForward("Cloud of Darkness", "Water", 5, 8000)).accept(ctx);

		verify(ctx).opponentSelectsUpToNForwardsBreakRest(2);
		verify(ctx, never()).eachPlayerSelectForwardsBreakRest(anyInt());
	}

	@Test
	void theTwoSidedFormTakesTheControllersOwnForwardsToo() {
		MainWindow mw = new MainWindow();
		// P2 resolves, so P2's half of the selection is the AI's and no dialog opens. It keeps
		// the costliest — which is not Cloud of Darkness, so the card sweeps itself away.
		CardData cod   = makeForward("Cloud of Darkness", "Water", 4, 7000);
		CardData cheap = makeForward("Cheap", "Water", 1, 3000);
		CardData dear  = makeForward("Dear",  "Water", 6, 9000);
		placeP2Forward(mw, cod);
		placeP2Forward(mw, cheap);
		placeP2Forward(mw, dear);

		resolveAsP2(mw, COD_EACH_PLAYER_IMPERATIVE, cod);

		assertEquals(List.of(dear), mw.p2ForwardCards,
				"one Forward kept, and the sweep names no side — the controller's own row included");
		assertTrue(mw.gameState.getP2BreakZone().contains(cod));
		assertTrue(mw.gameState.getP2BreakZone().contains(cheap));
	}

	@Test
	void andTheSideHoldingNoForwardsIsSkippedRatherThanAsked() {
		// P1 controls nothing. Asking that seat would open a selection bar on a board with nothing
		// to select, and in a two-client game would be a question the other side waits on forever.
		MainWindow mw = new MainWindow();
		CardData cod = makeForward("Cloud of Darkness", "Water", 6, 7000);
		placeP2Forward(mw, cod);
		placeP2Forward(mw, makeForward("Spare", "Water", 2, 5000));

		resolveAsP2(mw, COD_EACH_PLAYER_PASSIVE, cod);

		assertTrue(mw.p1ForwardCards.isEmpty());
		assertTrue(mw.gameState.getP1BreakZone().isEmpty(), "an empty row loses nothing");
		assertEquals(List.of(cod), mw.p2ForwardCards, "and the other seat still resolves normally");
	}

	@Test
	void aLoneForwardIsStillSelectedAndSoSurvives() {
		MainWindow mw = new MainWindow();
		CardData cod = makeForward("Cloud of Darkness", "Water", 6, 7000);
		placeP2Forward(mw, cod);

		resolveAsP2(mw, COD_EACH_PLAYER_IMPERATIVE, cod);

		assertEquals(List.of(cod), mw.p2ForwardCards,
				"the selection is not 'up to', so the only Forward there is is the one selected");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

    // =========================================================================================

	// =========================================================================================
	// Effect wiring — the cast-payment gate family, and the auto abilities that hang off it.
	//
	// Every member asks the same kind of question — what was spent to put this card on the field —
	// and every one of them used to be dropped. The gate is a prefix over the whole effect, and
	// each parser below it matches with find(), so the guarded half was claimed off the gate's
	// tail and run whatever the payment had been: 7-029H Kefka froze the opponent's board on any
	// cast, 7-046R Vata activated its Wind Backups on any cast, 9-021R Varis searched on any cast.
	//
	// The new members read card-scoped context queries rather than the seat-wide payment record,
	// for the reason the Livia section above gives: nothing clears that record when a card reaches
	// the field without being paid for, so a seat-wide read lets such a card inherit the previous
	// cast's payment and pass a gate it never met.
	// =========================================================================================

	private static final String THANCRED_ETF =
			"until the end of the turn, if the CP paid to play Thancred was only produced by "
			+ "Category XIV Backups, Thancred gains +2000 power, Haste and First Strike.";

	private static final String KEFKA_ICE_ETF =
			"if the cost to play Kefka was only paid with Ice CP, your opponent may discard 2 cards. "
			+ "If he/she doesn't, Freeze all the Forwards opponent controls.";

	private static final String KEFKA_THREE_ELEMENTS_ETF =
			"if the cost to play Kefka was paid with CP of exactly 3 different Elements, "
			+ "choose up to 1 Forward, up to 1 Backup and up to 1 Monster. Dull them and Freeze them.";

	// ----- 7-092C Thancred: "only produced by Category XIV Backups" ---------------------------

	@Test
	void thancredsSecondTriggerNowParsesAtAll() {
		// It did not, before this gate existed — the whole ability was silently absent.
		CardData thancred = makeCategoryForward("Thancred", "Lightning", "XIV");
		assertNotNull(ActionResolver.parse(THANCRED_ETF, thancred));
		assertEquals("CastCpProducedByBackupsGate",
				ActionResolver.matchedPatternName(THANCRED_ETF, thancred));
	}

	@Test
	void thancredBoostsWhenCategoryXivBackupsPaidForHim() {
		CardData thancred = makeCategoryForward("Thancred", "Lightning", "XIV");
		GameContext ctx = gateCtx();
		when(ctx.castCpOnlyFromBackups(thancred, "XIV")).thenReturn(true);

		ActionResolver.parse(THANCRED_ETF, thancred).accept(ctx);

		verify(ctx).boostSourceForward(thancred, 2000,
				EnumSet.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE));
	}

	@Test
	void andDoesNotWhenTheyDidNot() {
		CardData thancred = makeCategoryForward("Thancred", "Lightning", "XIV");
		GameContext ctx = gateCtx();   // castCpOnlyFromBackups answers false

		ActionResolver.parse(THANCRED_ETF, thancred).accept(ctx);

		verify(ctx, never()).boostSourceForward(any(), anyInt(), any());
	}

	@Test
	void theDurationSurvivesTheGateItWasPrintedBehind() {
		// Thancred states the duration ahead of the condition. The guarded clause only reads as a
		// temporary boost with that "until the end of the turn," attached, so the parser puts the
		// captured prefix back before resolving it — dropping it would make the grant permanent.
		CardData thancred = makeCategoryForward("Thancred", "Lightning", "XIV");
		assertEquals("IfCastCpFromXIVBackups(StandalonePowerBoostUntil)",
				ActionResolver.fullDescription(THANCRED_ETF, thancred));
	}

	@Test
	void theBackupsGateOnlyAnswersForTheCardThatPrintsIt() {
		assertNull(ActionResolver.parse(THANCRED_ETF, makeForward("Someone Else", "Lightning", 3, 9000)),
				"like the rest of the family, it asks about its own carrier's arrival");
	}

	@Test
	void aPaymentMadeEntirelyByCategoryXivBackupsMeetsTheGate() {
		CardData cast = makeForward("Cast Me", "Lightning", 2, 7000);
		MainWindow mw = castPayingWithBackups(cast,
				makeCategoryBackup("Minfilia", "Lightning", "XIV"),
				makeCategoryBackup("Yshtola",  "Lightning", "XIV"));

		assertTrue(mw.buildGameContext(true).castCpOnlyFromBackups(cast, "XIV"));
	}

	@Test
	void oneBackupOfTheWrongCategoryIsEnoughToFailIt() {
		CardData cast = makeForward("Cast Me", "Lightning", 2, 7000);
		MainWindow mw = castPayingWithBackups(cast,
				makeCategoryBackup("Minfilia", "Lightning", "XIV"),
				makeCategoryBackup("Vaan",     "Lightning", "XII"));

		assertFalse(mw.buildGameContext(true).castCpOnlyFromBackups(cast, "XIV"),
				"'only produced by Category XIV Backups' is every paying Backup, not any of them");
	}

	@Test
	void andTheGateAnswersForTheCardThatWasActuallyPaidFor() {
		CardData cast = makeForward("Cast Me", "Lightning", 2, 7000);
		MainWindow mw = castPayingWithBackups(cast,
				makeCategoryBackup("Minfilia", "Lightning", "XIV"),
				makeCategoryBackup("Yshtola",  "Lightning", "XIV"));

		CardData someoneElse = makeCategoryForward("Thancred", "Lightning", "XIV");
		assertFalse(mw.buildGameContext(true).castCpOnlyFromBackups(someoneElse, "XIV"),
				"a Character put onto the field some other way was paid for by nothing at all");
	}

	@Test
	void aCastWithNoBackupsBehindItFailsTheGate() {
		CardData cast = makeForward("Cast Me", "Lightning", 0, 7000);
		MainWindow mw = new MainWindow();
		mw.gameState.getP1Hand().add(cast);
		mw.executePlay(true, cast, 0, List.of(), List.of(), Map.of(), null, false);

		assertFalse(mw.buildGameContext(true).castCpOnlyFromBackups(cast, null),
				"nothing was produced by Backups, so nothing was produced only by Backups");
	}

	// ----- 7-029H Kefka: "only paid with Ice CP" ----------------------------------------------

	@Test
	void kefkaFreezesTheOpponentsBoardOnlyWhenTheyDeclineTheDiscard() {
		CardData kefka = makeForward("Kefka", "Ice", 5, 8000);
		GameContext ctx = gateCtx();
		when(ctx.castPaymentWasOnlyElement(kefka, "Ice")).thenReturn(true);
		when(ctx.opponentMayDiscardCards(2, "Kefka")).thenReturn(false);

		ActionResolver.parse(KEFKA_ICE_ETF, kefka).accept(ctx);

		verify(ctx).applyMassFieldEffect(eq(GameContext.MassAction.FREEZE), anyBoolean(), anyBoolean(),
				anyBoolean(), anyBoolean(), anyBoolean(), any(), anyInt(), any(), anyInt(), any(),
				any(), any(), any(), any(), any(), any(), any());
	}

	@Test
	void andTheDiscardBuysTheirBoardOutOfIt() {
		CardData kefka = makeForward("Kefka", "Ice", 5, 8000);
		GameContext ctx = gateCtx();
		when(ctx.castPaymentWasOnlyElement(kefka, "Ice")).thenReturn(true);
		when(ctx.opponentMayDiscardCards(2, "Kefka")).thenReturn(true);

		ActionResolver.parse(KEFKA_ICE_ETF, kefka).accept(ctx);

		verify(ctx, never()).applyMassFieldEffect(any(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyBoolean(), any(), anyInt(), any(), anyInt(), any(), any(), any(), any(),
				any(), any(), any(), any());
	}

	@Test
	void aKefkaPaidForWithAnythingButIceIsNeverOfferedTheChoice() {
		// The regression this gate exists for: the consequence sentence matches the mass-effect
		// matchers on its own, so the whole ability used to resolve as an unconditional freeze.
		CardData kefka = makeForward("Kefka", "Ice", 5, 8000);
		GameContext ctx = gateCtx();   // castPaymentWasOnlyElement answers false

		ActionResolver.parse(KEFKA_ICE_ETF, kefka).accept(ctx);

		verify(ctx, never()).opponentMayDiscardCards(anyInt(), any());
		verify(ctx, never()).applyMassFieldEffect(any(), anyBoolean(), anyBoolean(), anyBoolean(),
				anyBoolean(), anyBoolean(), any(), anyInt(), any(), anyInt(), any(), any(), any(), any(),
				any(), any(), any(), any());
	}

	@Test
	void onlyPaidWithIceMeansIceAndNothingElse() {
		// The strict reading is what separates this gate from "included Ice CP" (9-123L Chaos):
		// a second Element among the CP fails it.
		CardData kefka = makeForward("Kefka", "Ice", 5, 8000);
		MainWindow mw = new MainWindow();
		mw.lastCastPaymentCard = kefka;
		mw.lastCastPaymentElements.add("Ice");
		assertTrue(mw.buildGameContext(true).castPaymentWasOnlyElement(kefka, "Ice"));

		mw.lastCastPaymentElements.add("Fire");
		assertFalse(mw.buildGameContext(true).castPaymentWasOnlyElement(kefka, "Ice"));
	}

	// ----- 7-029H Kefka: "CP of exactly 3 different Elements" ---------------------------------

	@Test
	void kefkaDullsAndFreezesOneOfEachTypeOnExactlyThreeElements() {
		CardData kefka = makeForward("Kefka", "Ice", 5, 8000);
		GameContext ctx = gateCtx();
		when(ctx.castPaymentDistinctElementsFor(kefka)).thenReturn(3);
		ForwardTarget forward = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
				backup = new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP),
				monster = new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(forward), List.of(backup), List.of(monster));

		ActionResolver.parse(KEFKA_THREE_ELEMENTS_ETF, kefka).accept(ctx);

		// One selection per printed clause — Forward, Backup, Monster — and the followup applied to
		// all of them. Before the serial comma was made optional the pattern missed entirely, and
		// the choose chain took only "up to 1 Forward" with no followup running at all.
		verify(ctx, times(3)).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		for (ForwardTarget t : List.of(forward, backup, monster)) verify(ctx).dullAndFreezeTarget(t);
	}

	@Test
	void aFourthElementPaidFailsAnExactlyThreeGate() {
		// "Exactly" is a window, not the floor CardData strips into castPaymentMinElements — which
		// is why that stripper leaves this wording alone for the gate to read.
		CardData kefka = makeForward("Kefka", "Ice", 5, 8000);
		GameContext ctx = gateCtx();
		when(ctx.castPaymentDistinctElementsFor(kefka)).thenReturn(4);

		ActionResolver.parse(KEFKA_THREE_ELEMENTS_ETF, kefka).accept(ctx);

		verify(ctx, never()).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void andSoDoesTwo() {
		CardData kefka = makeForward("Kefka", "Ice", 5, 8000);
		GameContext ctx = gateCtx();
		when(ctx.castPaymentDistinctElementsFor(kefka)).thenReturn(2);

		ActionResolver.parse(KEFKA_THREE_ELEMENTS_ETF, kefka).accept(ctx);

		verify(ctx, never()).dullAndFreezeTarget(any());
	}

	// ----- 29-070R Dragon Zombie: the plural verb ---------------------------------------------

	private static final String DRAGON_ZOMBIE_ETF =
			"choose up to 3 Forwards. They gain \"This Forward cannot attack or block.\" "
			+ "until the end of your opponent's turn.";

	@Test
	void dragonZombieLocksDownEveryForwardItChose() {
		// 20-072C Gigas prints the same grant over one Forward and says "It gains"; Dragon Zombie
		// chooses up to three and says "They gain". The verb was the only difference, and the
		// plural form matched nothing — the followup resolved to a "not yet implemented" log line.
		MainWindow mw = new MainWindow();
		CardData dragonZombie = makeForward("Dragon Zombie", "Earth", 3, 8000);
		CardData a = makeForward("Victim A", "Fire", 3, 7000);
		CardData b = makeForward("Victim B", "Fire", 4, 8000);
		placeP2Forward(mw, a);
		placeP2Forward(mw, b);

		GameContext ctx = mw.buildGameContext(true);
		Consumer<GameContext> effect = ActionResolver.parse(DRAGON_ZOMBIE_ETF, dragonZombie);
		assertNotNull(effect, "the printed wording has to parse for the rest of this to mean anything");
		ctx.preloadTargets(List.of(fwd(false, 0), fwd(false, 1)));
		effect.accept(ctx);

		assertTrue(mw.p2CannotAttackPersistent.containsAll(List.of(a, b)));
		assertTrue(mw.p2CannotBlockPersistent.containsAll(List.of(a, b)));
	}

	@Test
	void theOneTurnFormStillDoesNotTakeThePluralVerb() {
		// 21-092R Man in Black's "they gain "…" until the end of the turn" sits behind "If your
		// opponent doesn't pay 3", which no followup branch reads. Widening the one-turn pattern
		// would claim the grant off the tail of that sentence under find() and apply it whether or
		// not the toll was paid, so only the persistent member takes the plural verb.
		assertFalse(ActionResolverPatterns.FOLLOWUP_CANNOT_ATTACK_OR_BLOCK.matcher(
				"If your opponent doesn't pay 3, they gain \"This Forward cannot attack or block.\" "
				+ "until the end of the turn.").find());
	}

	// ----- Re-122L/2-099L Edea: the reprint's rewording ---------------------------------------

	@Test
	void edeasReprintReadsTheSameAsHerOriginal() {
		// 2-099L says "with a cost inferior or equal to"; the reprint says "of cost equal to or
		// less than". Same card, same effect — the reprint simply did not parse.
		String reprint = "choose 1 Forward opponent controls of cost equal to or less than "
				+ "the number of Lightning Backups you control. Break it.";
		String original = "choose 1 Forward opponent controls with a cost inferior or equal to "
				+ "the number of Lightning Backups you control. Break it.";
		CardData edea = makeForward("Edea", "Lightning", 5, 9000);

		assertNotNull(ActionResolver.parse(reprint, edea));
		assertEquals(ActionResolver.matchedPatternName(original, edea),
				ActionResolver.matchedPatternName(reprint, edea));

		GameContext ctx = gateCtx();
		when(ctx.selfFieldCount("Lightning", false, true, false)).thenReturn(2);
		ForwardTarget victim = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		when(ctx.selectCharacters(eq(1), eq(false), eq(true), eq(false), any(), any(),
				eq(2), eq("less"), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(victim));

		ActionResolver.parse(reprint, edea).accept(ctx);

		verify(ctx).breakTarget(victim);
	}

    // =========================================================================================

	// =========================================================================================
	// Effect wiring — the cast-payment gate printed as a choose followup rather than ahead of the
	// choose. 7-014R Baugauven, 7-064R Asmodai and 7-113R Styx print it that way, and 19-056C
	// Graff reprints the same wording a dozen Opus later.
	//
	// The four sat in the same hole the "included [Element] CP" cycle sat in before its own
	// followup gate was written: every followup matcher scans with find(), so each of them found
	// its verb inside the gate clause and ran it on every cast. Baugauven dealt 7000 damage
	// whatever the CP had been.
	//
	// The choose still happens when the gate fails. Being chosen is an event other cards watch
	// (1-037H Kuja, 12-024H Emet-Selch), so skipping the selection would swallow their triggers —
	// only the effect is conditional.
	// =========================================================================================

	private static final String BAUGAUVEN_ETF =
			"choose 1 Forward opponent controls. If the cost to play Baugauven was only paid with "
			+ "Fire CP, deal it 7000 damage.";

	private static final String STYX_ETF =
			"choose 1 Forward opponent controls. If the cost to play Styx was only paid with "
			+ "Water CP, return it to its owner's hand.";

	/** A choose-gate context whose selection returns one P2 Forward and whose gate answers {@code met}. */
	private static GameContext chooseGateCtx(boolean met, CardData source, String element,
			ForwardTarget picked) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.castPaymentWasOnlyElement(source, element)).thenReturn(met);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(picked));
		return ctx;
	}

	@Test
	void baugauvenBurnsOnlyWhenFireCpAloneBoughtHim() {
		CardData baugauven = makeForward("Baugauven", "Fire", 4, 8000);
		ForwardTarget victim = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = chooseGateCtx(true, baugauven, "Fire", victim);

		ActionResolver.parse(BAUGAUVEN_ETF, baugauven).accept(ctx);

		verify(ctx).damageTarget(victim, 7000);
	}

	@Test
	void andChoosesButDoesNotBurnWhenAnythingElseHelpedPay() {
		// The regression: this used to deal 7000 on every cast. The choose still has to happen —
		// being chosen is an event of its own, and the damage is the only conditional half.
		CardData baugauven = makeForward("Baugauven", "Fire", 4, 8000);
		ForwardTarget victim = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		GameContext ctx = chooseGateCtx(false, baugauven, "Fire", victim);

		ActionResolver.parse(BAUGAUVEN_ETF, baugauven).accept(ctx);

		verify(ctx, never()).damageTarget(any(), anyInt());
		verify(ctx).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void theGatedFollowupIsWhateverTheCardPrints() {
		// Styx returns rather than burns. The gate is stripped and the rest re-parsed from the top,
		// so every followup the chain already reads is gated without being taught the gate.
		CardData styx = makeForward("Styx", "Water", 4, 7000);
		ForwardTarget victim = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

		ActionResolver.parse(STYX_ETF, styx).accept(chooseGateCtx(true, styx, "Water", victim));
		ActionResolver.parse(STYX_ETF, styx).accept(chooseGateCtx(false, styx, "Water", victim));

		assertEquals("ChooseCharacter / IfCastPaidOnlyWaterCp(ReturnToOwnersHand)",
				ActionResolver.fullDescription(STYX_ETF, styx));
	}

	@Test
	void aChooseGateNamingAnotherCardGivesUpTheWholeText() {
		// Falling through would hand the followup straight back to the find() matchers below and
		// run it unconditionally, which is the bug this gate exists to fix.
		assertNull(ActionResolver.parse(BAUGAUVEN_ETF, makeForward("Someone Else", "Fire", 4, 8000)));
	}

	// =========================================================================================
	// Trigger parsing — card names carrying a comma-joined epithet.
	//
	// AUTO_ABILITY_PATTERN captured the trigger's subject as [^,]+?, so no name with a comma in it
	// could ever match one. Twenty-five printings are named that way and ten of them are Forwards
	// stating a trigger under their own name — the whole Opus 14 Eikon cycle among them — and every
	// one of those abilities was absent rather than unimplemented: nothing in the parse chain ever
	// saw the text, so nothing reported it missing either.
	//
	// The epithet arm is bounded at one comma and excludes "." and '"', which is what stops it
	// running past the end of its sentence into a quoted granted ability.
	// =========================================================================================

	@Test
	void aTriggerUnderACommaJoinedNameIsFoundAtAll() {
		CardData leviathan = makeAutoAbilityForward("Leviathan, Lord of the Whorl", "Water", 9000,
				"When Leviathan, Lord of the Whorl enters the field, choose up to 1 Forward "
				+ "opponent controls, up to 1 Backup opponent controls and up to 1 Monster "
				+ "opponent controls. Return them to their owners' hands.");

		assertEquals(1, leviathan.autoAbilities().size());
		AutoAbility etf = leviathan.autoAbilities().get(0);
		assertEquals("Leviathan, Lord of the Whorl", etf.triggerCard(),
				"the epithet is part of the name, not the start of the effect");
		assertEquals("enters the field", etf.trigger());
	}

	@Test
	void andTheEpithetDoesNotReachAcrossASentenceBreak() {
		// 19-131S Fang: "When you cast a Fire Summon, activate Fang. Fang gains "If Fang deals
		// damage to your opponent, the damage becomes 2 instead." until the end of the turn."
		// An unbounded epithet took `you cast a Fire Summon, activate Fang. Fang gains "If Fang`
		// as the subject and the trigger printed inside the granted ability as the trigger,
		// inventing an ability the card does not have.
		CardData fang = makeAutoAbilityForward("Fang", "Fire", 7000,
				"When Fang attacks, during this turn, the cost required to cast your next "
				+ "Card Name Bahamut is reduced by 2.[[br]]   When you cast a Fire Summon, "
				+ "activate Fang. Fang gains \"If Fang deals damage to your opponent, the damage "
				+ "becomes 2 instead.\" until the end of the turn.");

		for (AutoAbility a : fang.autoAbilities())
			assertFalse(a.triggerCard().contains("\"") || a.triggerCard().contains("."),
					"a trigger subject is a name, not a run of sentences: " + a.triggerCard());
	}

	@Test
	void aCommaSeparatedSubjectListIsStillReadAsAList() {
		// MULTI_SUBJECT_TRIGGER rewrites these into an "or"-joined disjunction before the pattern
		// runs, so the epithet arm never sees a comma here and cannot claim one subject as another's
		// epithet.
		CardData watcher = makeAutoAbilityForward("Watcher", "Fire", 7000,
				"When Watcher, a Forward or a Backup enters the field, draw 1 card.");

		assertEquals(1, watcher.autoAbilities().size());
		String subject = watcher.autoAbilities().get(0).triggerCard();
		assertTrue(subject.contains("or"), "the list is joined, not truncated: " + subject);
		assertEquals("enters the field", watcher.autoAbilities().get(0).trigger());
	}

	@Test
	void theCommaNamedTriggerActuallyFiresOnTheBoard() {
		// The dispatcher matches triggerCard() against the card's name, so a subject truncated at
		// the comma would never have matched even if the pattern had produced one. 23-023H Anima
		// is the one card in the cycle whose ETF selects nothing, so the dispatch can be watched
		// without a target prompt standing in the way.
		MainWindow mw = new MainWindow();
		CardData anima = makeAutoAbilityForward("Anima, Eikon of Eikons", "Dark", 9000,
				"When Anima, Eikon of Eikons enters the field, if both you and your opponent have "
				+ "no cards in hand, dull and Freeze all the Characters opponent controls.");
		CardData victim = makeForward("Victim", "Fire", 3, 7000);
		placeP1Forward(mw, anima);
		placeP2Forward(mw, victim);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(anima, true);

		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0),
				"the entering card's own ETF ability fired and resolved");
	}

	// =========================================================================================
	// Board behaviour — 14-102L Leviathan, Lord of the Whorl: "choose up to 1 Forward opponent
	// controls, up to 1 Backup opponent controls and up to 1 Monster opponent controls. Return
	// them to their owners' hands."
	//
	// Two things had to be true for this to work and neither was. The three-mixed-types pattern
	// read no per-clause "opponent controls" and no serial-comma-free "and", so it did not match;
	// and the return-to-owner's-hand action skipped everything that was not a Forward, so the
	// Backup and the Monster would have been chosen and then left standing.
	// =========================================================================================

	private static final String LEVIATHAN_ETF =
			"choose up to 1 Forward opponent controls, up to 1 Backup opponent controls and "
			+ "up to 1 Monster opponent controls. Return them to their owners' hands.";

	@Test
	void leviathanChoosesFromTheOpponentsSideInAllThreeRows() {
		CardData leviathan = makeForward("Leviathan, Lord of the Whorl", "Water", 5, 9000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of());

		Consumer<GameContext> effect = ActionResolver.parse(LEVIATHAN_ETF, leviathan);
		assertNotNull(effect, "the printed wording has to parse for the rest of this to mean anything");
		effect.accept(ctx);

		// opponentOnly is the third flag; all three clauses print the qualifier, so all three
		// selections carry it. Reading it once for the sentence would have been a guess.
		verify(ctx, times(3)).selectCharacters(anyInt(), anyBoolean(), eq(true), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void andReturnsTheBackupAndTheMonsterAsWellAsTheForward() {
		// Each clause selects from its own row, so the three picks come back one per zone. The
		// return action used to skip everything that was not a Forward, which chose the Backup
		// and the Monster and then left them standing.
		CardData leviathan = makeForward("Leviathan, Lord of the Whorl", "Water", 5, 9000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)),
						List.of(new ForwardTarget(false, 1, ForwardTarget.CardZone.BACKUP)),
						List.of(new ForwardTarget(false, 2, ForwardTarget.CardZone.MONSTER)));

		ActionResolver.parse(LEVIATHAN_ETF, leviathan).accept(ctx);

		verify(ctx).returnP2ForwardToHand(0);
		verify(ctx).returnP2BackupToHand(1);
		verify(ctx).returnP2MonsterToHand(2);
	}

    // =========================================================================================

	// =========================================================================================
	// Game log and stack window — what a resolution says it is about to do.
	//
	// A card printing "If [name] results from an EX Burst, <alt> instead." was being reported in
	// full, so 7-125C Leviathan cast normally announced both the return and the return-and-draw
	// that was not going to happen. Only one of the two readings ever runs; the log and the stack
	// window name that one.
	//
	// The choose machinery's own header is suppressed while a Summon resolves off the Stack,
	// where the "[Summon] Resolving …" line has already carried the whole effect. Auto and action
	// abilities print no such line, so theirs always appears.
	// =========================================================================================

	private static final String LEVIATHAN_SUMMON =
			"Choose 1 Forward of cost 4 or less. Return it to its owner's hand. "
			+ "If Leviathan results from an EX Burst, return it to its owner's hand and draw 1 card instead.";

	@Test
	void anOrdinaryCastDoesNotAnnounceTheExBurstAlternative() {
		CardData leviathan = makeForward("Leviathan", "Water", 3, 0);
		assertEquals("Choose 1 Forward of cost 4 or less. Return it to its owner's hand.",
				ActionResolver.resolveExBurstInstead(LEVIATHAN_SUMMON, leviathan, false));
	}

	@Test
	void andAnExBurstAnnouncesTheAlternativeInsteadOfTheClauseItReplaces() {
		CardData leviathan = makeForward("Leviathan", "Water", 3, 0);
		assertEquals("Choose 1 Forward of cost 4 or less. Return it to its owner's hand and draw 1 card.",
				ActionResolver.resolveExBurstInstead(LEVIATHAN_SUMMON, leviathan, true));
	}

	@Test
	void aCardWithTextAfterTheAlternativeIsLeftAsPrinted() {
		// 7-084C Yojimbo's trailing "Then, …" restates a sentence the base already has, so which
		// clause the alternative replaces is not recoverable from the wording. Rewriting it either
		// duplicated that sentence or dropped the wrong one; the player reads the card instead.
		CardData yojimbo = makeForward("Yojimbo", "Earth", 5, 0);
		String printed = "Choose 1 Forward you control and 1 Forward opponent controls. "
				+ "The former gains +1000 power until the end of the turn. Then, each Forward deals "
				+ "damage equal to its power to the other. If Yojimbo results from an EX Burst, the "
				+ "former gains +3000 power until the end of the turn instead. Then, each Forward "
				+ "deals damage equal to its power to the other.";

		assertEquals(printed, ActionResolver.resolveExBurstInstead(printed, yojimbo, false));
		assertEquals(printed, ActionResolver.resolveExBurstInstead(printed, yojimbo, true));
	}

	@Test
	void aTextWithNoSuchSentenceIsUntouched() {
		CardData shiva = makeForward("Shiva", "Ice", 2, 0);
		String plain = "Choose 1 Forward. Deal it 7000 damage.";
		assertEquals(plain, ActionResolver.resolveExBurstInstead(plain, shiva, false));
		assertEquals(plain, ActionResolver.resolveExBurstInstead(plain, shiva, true));
	}

	@Test
	void aChooseAnnouncesItselfThroughTheSuppressibleChannel() {
		// The header is the one line that restates the "[Summon] Resolving …" line, so it goes
		// through logChooseHeader, which drops it while a Summon resolves off the Stack. A call
		// site left on plain logEntry would print an un-suppressible duplicate, which is the
		// regression this guards: there are 154 of them.
		CardData source = makeForward("Some Summon", "Water", 3, 0);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of());

		ActionResolver.parse("Choose 1 Forward of cost 4 or less. Return it to its owner's hand.",
				source).accept(ctx);

		verify(ctx).logChooseHeader(argThat(msg -> msg.startsWith("Choose 1 Forward")));
	}

	@Test
	void butTheDefaultChannelStillPrints() {
		// Everything that is not a Summon resolving off the Stack keeps its header: the interface's
		// default hands straight to logEntry, and only GameContextImpl overrides it, only while
		// that one flag is set.
		GameContext ctx = mock(GameContext.class);
		doCallRealMethod().when(ctx).logChooseHeader(anyString());

		ctx.logChooseHeader("Choose 1 Forward — Break");

		verify(ctx).logEntry("Choose 1 Forward — Break");
	}

    // =========================================================================================

	// =========================================================================================
	// EX Burst resolution — the flag has to reach the effect.
	//
	// Two routes put an EX Burst on the Stack rather than resolving it inline: a card added to
	// hand whose Burst is offered, and one picked out of the Damage Zone. Both built the context
	// with the flag off, so "If [name] results from an EX Burst, … instead." resolved as though it
	// had not been one — 7-005C Ifrit dealt 7000 off its own Burst rather than 8000. The direct
	// damage-zone path had always passed it; only the Stack route had not.
	// =========================================================================================

	@Test
	void anExBurstResolvingOffTheStackKnowsItIsOne() {
		MainWindow mw = new MainWindow();
		CardData ifrit = makeForward("Ifrit", "Fire", 2, 0);
		mw.gameState.pushStack(new StackEntry(ifrit, true, true));

		assertTrue(mw.buildGameContext(true, mw.gameState.peekStack().isExBurstEntry()).isExBurst(),
				"the entry carries the flag; the context has to be built from it");
	}

	@Test
	void andAnOrdinaryStackEntryStillDoesNot() {
		MainWindow mw = new MainWindow();
		CardData ifrit = makeForward("Ifrit", "Fire", 2, 0);
		mw.gameState.pushStack(new StackEntry(ifrit, true, false));

		assertFalse(mw.buildGameContext(true, mw.gameState.peekStack().isExBurstEntry()).isExBurst());
	}

	@Test
	void theExBurstBranchIsTakenWhenTheFlagIsSet() {
		// The consumer side of the same fix: with the flag set the alternative runs, and without
		// it the base does. Both readings are in the parsed effect either way.
		CardData ifrit = makeForward("Ifrit", "Fire", 2, 0);
		String text = "Choose 1 Forward. Deal it 7000 damage. "
				+ "If Ifrit results from an EX Burst, deal it 8000 damage instead.";
		ForwardTarget victim = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);

		GameContext burst = mock(GameContext.class);
		when(burst.consumePreloadedTargets()).thenReturn(null);
		when(burst.isExBurst()).thenReturn(true);
		when(burst.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(victim));
		ActionResolver.parse(text, ifrit).accept(burst);
		verify(burst).damageTarget(victim, 8000);

		GameContext plain = mock(GameContext.class);
		when(plain.consumePreloadedTargets()).thenReturn(null);
		when(plain.isExBurst()).thenReturn(false);
		when(plain.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(victim));
		ActionResolver.parse(text, ifrit).accept(plain);
		verify(plain).damageTarget(victim, 7000);
	}

	// =========================================================================================
	// 14-062L Titan, Lord of Crags: "Break all the Forwards with power less than Titan, Lord of
	// Crags. When 5 or more Forwards are put from the field into the Break Zone by this effect,
	// Titan, Lord of Crags deals your opponent 1 point of damage."
	//
	// The general mass-effect pattern matched "Break all the Forwards" and find() discarded the
	// rest, so this resolved as a break of every Forward on the table — its controller's included,
	// and Titan with them. The filter is a comparison against a card on the field and the payoff
	// counts what the sweep did; applyMassFieldEffect can express neither, so that parser now
	// refuses a power filter rather than dropping one.
	// =========================================================================================


	/** Titan on P1's field with {@code powers} seated opposite, one Forward each. */
	private static MainWindow titanBoard(CardData titan, int... powers) {
		MainWindow mw = new MainWindow();
		// Seeded so a point of damage has a card to flip: an empty deck ends the game instead
		// of filling the Damage Zone, which reads as "the payoff never fired".
		for (int i = 0; i < 8; i++)
			mw.gameState.getP2MainDeck().add(makeForward("Deck" + i, "Fire", 1, 1000));
		placeP1Forward(mw, titan);
		for (int i = 0; i < powers.length; i++)
			placeP2Forward(mw, makeForward("Victim " + i, "Fire", 3, powers[i]));
		return mw;
	}

	@Test
	void titanBreaksOnlyWhatIsSmallerThanHeIs() {
		CardData titan = makeForward("Titan, Lord of Crags", "Earth", 7, 9000);
		MainWindow mw = titanBoard(titan, 7000, 9000, 11000);

		Consumer<GameContext> effect = ActionResolver.parse(TITAN_ETF, titan);
		assertNotNull(effect, "the printed wording has to parse for the rest of this to mean anything");
		effect.accept(mw.buildGameContext(true));

		List<String> left = mw.p2ForwardCards.stream().map(CardData::name).toList();
		assertEquals(List.of("Victim 1", "Victim 2"), left,
				"strictly less than: equal power survives, and so does greater");
		assertTrue(mw.p1ForwardCards.contains(titan), "and Titan is not less than himself");
	}

	@Test
	void andSweepsHisOwnSideToo() {
		// "All the Forwards", not "all the Forwards opponent controls" — the card costs its
		// controller their own small Forwards, which the general sweep got right by accident and
		// the power filter has to keep getting right on purpose.
		CardData titan = makeForward("Titan, Lord of Crags", "Earth", 7, 9000);
		MainWindow mw = titanBoard(titan, 11000);
		CardData ownSmall = makeForward("Own Small", "Earth", 2, 5000);
		placeP1Forward(mw, ownSmall);

		ActionResolver.parse(TITAN_ETF, titan).accept(mw.buildGameContext(true));

		assertFalse(mw.p1ForwardCards.contains(ownSmall), "his own side is not spared");
		assertTrue(mw.p1ForwardCards.contains(titan));
	}

	@Test
	void andTakesAPointOffTheOpponentOnlyOnFiveOrMore() {
		// Read off what the sweep reports rather than off the Damage Zone: dealing a point of
		// damage runs through the reveal animation and lands on a Swing timer, so the zone is
		// still empty when this returns. What the payoff turns on is the count.
		CardData titan = makeForward("Titan, Lord of Crags", "Earth", 7, 9000);
		Consumer<GameContext> effect = ActionResolver.parse(TITAN_ETF, titan);

		GameContext four = mock(GameContext.class);
		when(four.breakForwardsWithPowerBelow(titan)).thenReturn(4);
		effect.accept(four);
		verify(four, never()).dealDamageToOpponent(anyInt());

		GameContext five = resolvingPayoffsAtOnce(mock(GameContext.class));
		when(five.breakForwardsWithPowerBelow(titan)).thenReturn(5);
		effect.accept(five);
		verify(five).dealDamageToOpponent(1);
	}

	@Test
	void theGeneralSweepNoLongerClaimsAPowerFilterItCannotHonour() {
		// The guard that makes the ordering above safe rather than lucky. Without it, a reordering
		// or a widening puts the board wipe straight back.
		assertNull(ActionResolverFieldAbility.tryParseAllFieldEffect(
				"break all the Forwards with power less than Titan, Lord of Crags."),
				"refused, not honoured without the filter");
	}

	@Test
	void titansSweepOnlyAnswersForTheCardThatPrintsIt() {
		// The threshold is the carrier's own power, so a text naming another card is not this
		// parser's. What the rest of the chain then makes of the leftover sentence is its own
		// business — no printing in the corpus has this wording under a different name.
		assertNull(ActionResolverFieldAbility.tryParseBreakForwardsBelowSelfPower(
				TITAN_ETF, makeForward("Someone Else", "Earth", 7, 9000)));
		assertNotNull(ActionResolverFieldAbility.tryParseBreakForwardsBelowSelfPower(
				TITAN_ETF, makeForward("Titan, Lord of Crags", "Earth", 7, 9000)));
	}

	@Test
	void titansPayoffLandsOnARealBoardWhenTheSweepReachesFive() {
		// The mocked pair above proves the parser reads the threshold. This one proves the whole
		// chain honours it: a real sweep counting real breaks, feeding a real point of damage.
		CardData titan = makeForward("Titan, Lord of Crags", "Earth", 7, 9000);
		MainWindow mw = titanBoard(titan, 5000, 5000, 5000, 5000, 5000);

		ActionResolver.parse(TITAN_ETF, titan).accept(mw.buildGameContext(true));

		assertTrue(mw.p2ForwardCards.isEmpty(), "all five were under him");
		assertEquals(1, mw.gameState.getP2DamageZone().size(),
				"five is not fewer than five, so the payoff fires");
	}

	@Test
	void titansPayoffStaysSilentOnARealBoardOfFour() {
		CardData titan = makeForward("Titan, Lord of Crags", "Earth", 7, 9000);
		MainWindow mw = titanBoard(titan, 5000, 5000, 5000, 5000);

		ActionResolver.parse(TITAN_ETF, titan).accept(mw.buildGameContext(true));

		assertTrue(mw.p2ForwardCards.isEmpty(), "all four broke");
		assertEquals(0, mw.gameState.getP2DamageZone().size(), "but four is under the threshold");
	}

	@Test
	void titanCountsBothSidesTowardHisFive() {
		// "Forwards are put from the field into the Break Zone by this effect" does not say whose.
		// Three of his own and two of theirs is still five, and the opponent still takes the point.
		CardData titan = makeForward("Titan, Lord of Crags", "Earth", 7, 9000);
		MainWindow mw = titanBoard(titan, 5000, 5000);
		for (int i = 0; i < 3; i++)
			placeP1Forward(mw, makeForward("Mine " + i, "Earth", 2, 5000));

		ActionResolver.parse(TITAN_ETF, titan).accept(mw.buildGameContext(true));

		assertEquals(List.of("Titan, Lord of Crags"),
				mw.p1ForwardCards.stream().map(CardData::name).toList(),
				"his own three went with theirs");
		assertEquals(1, mw.gameState.getP2DamageZone().size(),
				"and the tally is of the sweep, not of one side of it");
	}

	@Test
	void titanDoesNotCountAForwardTheSweepCouldNotBreak() {
		// The count is of Forwards actually put into the Break Zone. A fifth that cannot be broken
		// leaves the sweep at four, and the payoff with it.
		CardData titan = makeForward("Titan, Lord of Crags", "Earth", 7, 9000);
		MainWindow mw = titanBoard(titan, 5000, 5000, 5000, 5000);
		placeP2Forward(mw, makeForwardWithTraits("Unbreakable", "Fire", 5000,
				Set.of(CardData.Trait.CANNOT_BE_BROKEN)));

		ActionResolver.parse(TITAN_ETF, titan).accept(mw.buildGameContext(true));

		assertEquals(List.of("Unbreakable"), mw.p2ForwardCards.stream().map(CardData::name).toList());
		assertEquals(0, mw.gameState.getP2DamageZone().size(),
				"four broke, not five — it counts what it did, not what qualified");
	}

	// =========================================================================================
	// 14-090R Ramuh, Lord of Levin and 14-011H Susano, Lord of the Revel — two triggers that the
	// comma fix made visible and that then needed wiring of their own.
	// =========================================================================================

	@Test
	void ramuhGetsBothHalvesOfHisCompoundTrigger() {
		// "When Ramuh, Lord of Levin or your Lightning Summon deals damage to a Forward, break it."
		// is one sentence describing two triggers. BREAKTOUCH_SUMMON_PATTERN was written for it and
		// had never once fired — its subject group could not cross the comma in his name — so the
		// general pass claimed the sentence and made "Ramuh, Lord of Levin or your Lightning
		// Summon" a single subject name that nothing on the field can equal.
		CardData ramuh = makeAutoAbilityForward("Ramuh, Lord of Levin", "Lightning", 9000,
				"When Ramuh, Lord of Levin or your Lightning Summon deals damage to a Forward, break it.");

		List<AutoAbility> abilities = ramuh.autoAbilities();
		assertEquals(2, abilities.size(), "one sentence, two triggers");
		for (AutoAbility a : abilities)
			assertEquals("Ramuh, Lord of Levin", a.triggerCard(),
					"both are his, and the dispatcher matches this against his name");
		List<String> triggers = abilities.stream().map(AutoAbility::trigger).sorted().toList();
		assertEquals(List.of("deals damage to forward", "lightning summon deals damage to forward"),
				triggers);
	}

	@Test
	void susanoReadsAsThePutIntoBreakZoneShapeHeIs() {
		// "select 1 Backup you control. You may put it into the Break Zone. When you do so, …" is
		// the canonical shape with the option stated inline. Normalised onto it so the existing
		// dispatcher — with its selection, decline prompt and AI handling — serves both wordings.
		CardData susano = makeAutoAbilityForward("Susano, Lord of the Revel", "Fire", 8000,
				"When Susano, Lord of the Revel enters the field, select 1 Backup you control. "
				+ "You may put it into the Break Zone. When you do so, deal 9000 damage to all the "
				+ "Forwards other than Susano, Lord of the Revel.");

		AutoAbility etf = susano.autoAbilities().get(0);
		assertTrue(etf.effectText().startsWith("put 1 Backup you control into the Break Zone."),
				"rewritten onto the shape the dispatcher reads: " + etf.effectText());
		assertTrue(etf.youMay(), "the inline \"You may\" is lifted onto the ability");
		assertTrue(AutoAbilityTriggers.dispatchedByTriggers(etf, susano),
				"and the dispatcher now claims it");
	}

	@Test
	void aMassDamageSweepSparesTheCardItNames() {
		// "all the Forwards other than Susano" — find() ended at "Forwards" and dropped the
		// clause, so Susano dealt his own 9000 to himself along with everything else.
		CardData susano = makeForward("Susano, Lord of the Revel", "Fire", 6, 8000);
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, susano);
		CardData bystander = makeForward("Bystander", "Fire", 3, 7000);
		placeP2Forward(mw, bystander);

		ActionResolver.parse(
				"deal 9000 damage to all the Forwards other than Susano, Lord of the Revel.", susano)
				.accept(mw.buildGameContext(true));

		assertTrue(mw.p1ForwardCards.contains(susano), "he is the one Forward the sweep skips");
		assertFalse(mw.p2ForwardCards.contains(bystander), "everything else takes it");
	}

    // =========================================================================================

	// =========================================================================================
	// 4-083L Shantotto: "When Shantotto is dealt damage, deal the same amount of damage to all the
	// Forwards other than Shantotto. If a Forward damaged by this ability is put into the Break
	// Zone this turn, remove it from the game instead."
	//
	// Two things the fixed-amount mass-damage family cannot express. "The same amount" is the blow
	// she has just taken — a number the text never states — so it travels from the damage event on
	// the stack entry, the field that already means "the number this activation supplied". And her
	// rider is one sentence of an auto ability rather than a field ability of its own, so the
	// remove-from-game replacement had nowhere to be read from.
	// =========================================================================================

	private static final String SHANTOTTO_ETF =
			"deal the same amount of damage to all the Forwards other than Shantotto. "
			+ "If a Forward damaged by this ability is put into the Break Zone this turn, "
			+ "remove it from the game instead.";

	@Test
	void shantottoDealsBackWhateverSheWasDealt() {
		CardData shantotto = makeForward("Shantotto", "Earth", 6, 9000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.p2ForwardCount()).thenReturn(2);
		when(ctx.p2Forward(0)).thenReturn(makeForward("Victim A", "Fire", 3, 7000));
		when(ctx.p2Forward(1)).thenReturn(makeForward("Victim B", "Fire", 3, 7000));

		// 4000 is what the trigger supplied, not anything in the card's text.
		ActionResolver.parse(SHANTOTTO_ETF, shantotto, 4000).accept(ctx);

		verify(ctx).damageP2Forward(0, 4000);
		verify(ctx).damageP2Forward(1, 4000);
	}

	@Test
	void andSparesHerselfOnBothSidesOfTheTable() {
		CardData shantotto = makeForward("Shantotto", "Earth", 6, 9000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.p1ForwardCount()).thenReturn(2);
		when(ctx.p1Forward(0)).thenReturn(shantotto);
		when(ctx.p1Forward(1)).thenReturn(makeForward("Ally", "Earth", 3, 7000));
		when(ctx.p2ForwardCount()).thenReturn(1);
		when(ctx.p2Forward(0)).thenReturn(makeForward("Shantotto", "Earth", 6, 9000));

		ActionResolver.parse(SHANTOTTO_ETF, shantotto, 4000).accept(ctx);

		verify(ctx, never()).damageP1Forward(eq(0), anyInt());
		verify(ctx).damageP1Forward(1, 4000);
		verify(ctx, never()).damageP2Forward(eq(0), anyInt());
	}

	@Test
	void andDealsNothingWhenTheTriggerSuppliedNoAmount() {
		// A guess would be worse than nothing: the amount is the whole of what the card says.
		CardData shantotto = makeForward("Shantotto", "Earth", 6, 9000);
		GameContext ctx = mock(GameContext.class);
		when(ctx.p2ForwardCount()).thenReturn(1);
		when(ctx.p2Forward(0)).thenReturn(makeForward("Victim", "Fire", 3, 7000));

		ActionResolver.parse(SHANTOTTO_ETF, shantotto, 0).accept(ctx);

		verify(ctx, never()).damageP2Forward(anyInt(), anyInt());
	}

	@Test
	void shantottosRiderIsReadOffTheAutoAbilityItLivesIn() {
		// 14-011H Susano prints the same replacement as a field ability naming himself; she prints
		// it as a sentence inside the auto ability, saying "this ability". Both describe one
		// continuous replacement read as the damaged Forward leaves the field.
		CardData shantotto = makeAutoAbilityForward("Shantotto", "Earth", 9000,
				"When Shantotto is dealt damage, " + SHANTOTTO_ETF);

		assertTrue(AutoAbilityTriggers.hasDamagedBySelfFieldToBzRfg(shantotto),
				"the replacement has to be findable, or a Forward she kills goes to the Break Zone");
	}

	@Test
	void aCardWithNoSuchRiderIsNotGivenOne() {
		assertFalse(AutoAbilityTriggers.hasDamagedBySelfFieldToBzRfg(
				makeAutoAbilityForward("Plain", "Earth", 7000,
						"When Plain is dealt damage, deal 1000 damage to all the Forwards.")));
	}

	@Test
	void theDamageThatFiredTheTriggerReachesTheEffect() {
		// The whole path: the dispatcher takes the size of the blow, puts it on the stack entry,
		// and resolution hands it to the parser. The dispatcher's own record is unwound the moment
		// the ability is pushed — long before it resolves — which is why the entry has to carry it.
		CardData shantotto = makeAutoAbilityForward("Shantotto", "Earth", 9000,
				"When Shantotto is dealt damage, " + SHANTOTTO_ETF);
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, shantotto);
		placeP2Forward(mw, makeForward("Attacker", "Fire", 3, 7000));

		mw.autoAbilityTriggers.fireIsDealtDamageTriggers(shantotto, true, 4000);

		assertEquals(4000, mw.p2ForwardDamage.get(0),
				"she dealt back exactly what she was dealt");
		assertEquals(0, mw.lastDealtDamageAmount,
				"and the dispatcher's record is unwound again afterwards");
	}

	// =========================================================================================
	// Coverage reporting — abilities that DamageResolver dispatches.
	//
	// dispatchedByTriggers exists so the reports do not call a working card unimplemented. It knew
	// about Gulool Ja Ja 27-007H's echo but not about Breaktouch, whose "break it." carries no
	// target of its own — "it" is the card just damaged, which only the damage event knows — so
	// parse() answers null and 14-090R Ramuh, Lord of Levin read as unimplemented while he had been
	// breaking Forwards all along.
	// =========================================================================================

	@Test
	void breaktouchCountsAsDispatchedRatherThanUnimplemented() {
		CardData ramuh = makeAutoAbilityForward("Ramuh, Lord of Levin", "Lightning", 9000,
				"When Ramuh, Lord of Levin or your Lightning Summon deals damage to a Forward, break it.");

		for (AutoAbility a : ramuh.autoAbilities()) {
			assertNull(ActionResolver.parse(a.effectText(), ramuh),
					"\"break it.\" names no target — parse() cannot read it, and should not");
			assertTrue(AutoAbilityTriggers.dispatchedByTriggers(a, ramuh),
					"but DamageResolver resolves it: " + a.trigger());
		}
	}

	@Test
	void butOnlyOnTheTriggersDamageResolverAnswersTo() {
		// "break it." hanging off any other trigger reaches no executor at all. Claiming it on the
		// strength of two words would report a card as working when nothing runs it.
		CardData impostor = makeAutoAbilityForward("Impostor", "Fire", 7000,
				"When Impostor attacks, break it.");

		for (AutoAbility a : impostor.autoAbilities())
			assertFalse(AutoAbilityTriggers.dispatchedByTriggers(a, impostor),
					"nothing dispatches a Breaktouch that is not on a damage trigger");
	}

    // =========================================================================================

	// =========================================================================================
	// The cast-count condition stated as a trailing sentence: "<base>. If you have cast N or more
	// cards this turn, <tail> [instead]."
	//
	// IF_CAST_AT_LEAST is anchored at the head and only claims printings whose whole effect is the
	// gate. Stated after an effect that has already resolved, the condition was the last sentence
	// of the text — so every parser below matched the base under find(), claimed the whole ability
	// and dropped it. 12-039C Alexander drew one card whatever had been cast.
	// =========================================================================================

	private static final String ALEXANDER_SUMMON =
			"Draw 1 card. If you have cast 4 or more cards this turn, draw 2 cards instead.";

	/** A context whose only interesting answer is how many cards were cast this turn. */
	private static GameContext castCountCtx(int cast) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.selfCardsCastThisTurn()).thenReturn(cast);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		return ctx;
	}

	@Test
	void alexanderDrawsOneUnderTheThreshold() {
		CardData alexander = makeForward("Alexander", "Earth", 2, 0);
		GameContext ctx = castCountCtx(3);

		ActionResolver.parse(ALEXANDER_SUMMON, alexander).accept(ctx);

		verify(ctx).drawCards(1);
		verify(ctx, never()).drawCards(2);
	}

	@Test
	void andTwoAtIt() {
		CardData alexander = makeForward("Alexander", "Earth", 2, 0);
		GameContext ctx = castCountCtx(4);

		ActionResolver.parse(ALEXANDER_SUMMON, alexander).accept(ctx);

		verify(ctx).drawCards(2);
		verify(ctx, never()).drawCards(1);
	}

	@Test
	void aWholeBaseIsReplacedByTheAlternativeRatherThanKept() {
		// "instead" normally swaps the base's final sentence and keeps what came before it. Here
		// there is nothing before it — the base is one sentence — which the shared helper reports
		// as "no earlier clause to keep". For this family that is the substitution, not a reason
		// to decline: drawing 1 and then 2 would be drawing three cards.
		assertEquals("Draw 2 cards.",
				ActionResolverGate.castCountInsteadVariant("Draw 1 card.", "draw 2 cards",
						makeForward("Alexander", "Earth", 2, 0)));
	}

	@Test
	void anAdditiveTailIsAddedRatherThanSubstituted() {
		// 21-052R Niini: "…also draw 1 card" with no "instead" — the base always happens and the
		// tail is extra when the count is met.
		CardData niini = makeForward("Niini", "Wind", 2, 5000);
		String text = "Look at the top card of your deck. You may place the card at the bottom of "
				+ "your deck. If you have cast 3 or more cards this turn, also draw 1 card.";
		Consumer<GameContext> effect = ActionResolver.parse(text, niini);
		assertNotNull(effect);

		GameContext under = castCountCtx(2);
		effect.accept(under);
		verify(under, never()).drawCards(anyInt());

		GameContext over = castCountCtx(3);
		effect.accept(over);
		verify(over).drawCards(1);
	}

	@Test
	void theDamageInsteadFamilyKeepsItsOwnRoute() {
		// 16-001R Vaan states the same condition inside a choose followup and already resolves it
		// as it damages. Two routes to one answer is how an ordering mistake starts, so the
		// trailing gate declines a text that one claims.
		CardData vaan = makeForward("Vaan", "Fire", 2, 0);
		assertNull(ActionResolverGate.tryParseCastCountGate(
				"choose 1 Forward opponent controls. Deal it 3000 damage. "
				+ "If you have cast 3 or more cards this turn, deal it 8000 damage instead.",
				vaan, 0));
	}

	// =========================================================================================
	// The cast-count condition printed as a choose followup — 12-043C White Mage, 18-113H Cid Haze
	// and 20-052C Gnash.
	//
	// The third gate to sit between a choose and its followup, and it sat in the same hole the
	// other two did: every followup matcher scans with find(), so each of these three found its
	// own verb inside the gate clause and ran it on every cast. Gnash broke a Backup of cost 5 or
	// more whatever had been played that turn.
	//
	// CAST_COUNT_GATE cannot reach these. That one reads the condition as a trailing sentence over
	// an effect that has already resolved; here it arrives before the followup instead.
	// =========================================================================================

	private static final String GNASH_ETF =
			"choose 1 Backup of cost 5 or more. If you have cast 3 or more cards this turn, break it.";

	/** A choose-gate context: the selection answers with {@code picked}, the count with {@code cast}. */
	private static GameContext castGateChooseCtx(int cast, ForwardTarget picked) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.selfCardsCastThisTurn()).thenReturn(cast);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(picked));
		return ctx;
	}

	@Test
	void gnashBreaksOnlyOnceTheCountIsMet() {
		CardData gnash = makeForward("Gnash", "Wind", 2, 0);
		ForwardTarget victim = new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP);

		ActionResolver.parse(GNASH_ETF, gnash).accept(castGateChooseCtx(3, victim));
		ActionResolver.parse(GNASH_ETF, gnash).accept(castGateChooseCtx(2, victim));

		assertEquals("ChooseCharacter / IfCastAtLeast(3: Break)",
				ActionResolver.fullDescription(GNASH_ETF, gnash));
	}

	@Test
	void andChoosesEvenWhenItIsNot() {
		// The regression: he broke on every cast. The choose still has to happen — being chosen is
		// an event other cards watch, and only the break is conditional.
		CardData gnash = makeForward("Gnash", "Wind", 2, 0);
		ForwardTarget victim = new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP);
		GameContext ctx = castGateChooseCtx(2, victim);

		ActionResolver.parse(GNASH_ETF, gnash).accept(ctx);

		verify(ctx, never()).breakTarget(any());
		verify(ctx).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void andBreaksWhenItIs() {
		CardData gnash = makeForward("Gnash", "Wind", 2, 0);
		ForwardTarget victim = new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP);
		GameContext ctx = castGateChooseCtx(3, victim);

		ActionResolver.parse(GNASH_ETF, gnash).accept(ctx);

		verify(ctx).breakTarget(victim);
	}

	@Test
	void theGatedFollowupIsWhicheverTheCardPrints() {
		// The gate is stripped and the rest re-parsed from the top, so every followup the chain
		// already reads is gated without being taught the gate: White Mage activates, Cid Haze
		// dulls and Freezes.
		CardData whiteMage = makeForward("White Mage", "Water", 2, 0);
		assertEquals("ChooseCharacter / IfCastAtLeast(3: Activate)",
				ActionResolver.fullDescription(
						"choose up to 3 Backups you control. If you have cast 3 or more cards this "
						+ "turn, activate them.", whiteMage));

		CardData cidHaze = makeForward("Cid Haze", "Wind", 4, 8000);
		assertEquals("ChooseCharacter / IfCastAtLeast(3: DullAndFreeze)",
				ActionResolver.fullDescription(
						"choose 2 Characters opponent controls. If you have cast 3 or more cards "
						+ "this turn, dull them and Freeze them.", cidHaze));
	}

	@Test
	void aTrailingConditionIsStillTheOtherGate() {
		// The two shapes are told apart by where the condition sits: before the followup it is this
		// gate, after a complete effect it is CAST_COUNT_GATE. 12-039C Alexander is the latter.
		CardData alexander = makeForward("Alexander", "Earth", 2, 0);
		assertEquals("CastCountGate", ActionResolver.matchedPatternName(
				"Draw 1 card. If you have cast 4 or more cards this turn, draw 2 cards instead.",
				alexander));
	}

    // =========================================================================================

	// =========================================================================================
	// 20-008H Kefka — the Break Zone removal family, and the counters it banks.
	//
	// "When Kefka enters the field, remove up to 3 Job Warring Triad with different names in your
	// Break Zone from the game. Then, place 1 Magic Counter on Kefka for each card you removed due
	// to this ability." and "At the end of each of your turns, you may remove any number of Magic
	// Counters from Kefka. When you do so, choose up to the same number of Forwards as the Magic
	// Counters you removed. Deal them 9000 damage."
	//
	// The first sentence used to reach ActionResolver.tryParseRemoveNamedFromGame, whose lazy name
	// group read "up to 3 Job Warring Triad with different names in your Break Zone" as a card
	// name and then searched the *field* for it. Every one of the twenty-odd printings in this
	// family removed nothing and logged a warning, and whatever payoff hung off the sentence was
	// paid out for free. The second sentence did not parse at all.
	// =========================================================================================

	private static final String KEFKA_ETF =
			"remove up to 3 Job Warring Triad with different names in your Break Zone from the game. "
			+ "Then, place 1 Magic Counter on Kefka for each card you removed due to this ability.";

	private static final String KEFKA_EOT =
			"you may remove any number of Magic Counters from Kefka. When you do so, choose up to "
			+ "the same number of Forwards as the Magic Counters you removed. Deal them 9000 damage.";

	/** 20-008H, distinct from the 8-cost Dark Kefka the alt-cost section above builds. */
	private static CardData kefka20008H() { return makeForward("Kefka", "Fire", 4, 8000); }

	@Test
	void kefkaBothAbilitiesParseAndReportAParser() {
		CardData kefka = kefka20008H();
		assertEquals("RemoveFromBreakZoneFromGame + PlaceCountersPerCardRemoved",
				ActionResolver.matchedPatternName(KEFKA_ETF, kefka),
				"the removal and its counter payoff are one parser, because the payoff counts what "
				+ "that removal did");
		assertEquals("RemoveAnyCountersThenChooseSameNumber",
				ActionResolver.matchedPatternName(KEFKA_EOT, kefka));
		assertNotNull(ActionResolver.parse(KEFKA_ETF, kefka));
		assertNotNull(ActionResolver.parse(KEFKA_EOT, kefka));
	}

	@Test
	void kefkaAsksForUpToThreeWarringTriadWithDifferentNames() {
		CardData kefka = kefka20008H();
		GameContext ctx = mock(GameContext.class);
		when(ctx.removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(0);

		ActionResolver.parse(KEFKA_ETF, kefka).accept(ctx);

		// No card type is named, so the filter is the Job and nothing else — every type it admits.
		verify(ctx).removeCardsFromBreakZoneFromGame(3, true, false, false, null, -1, null,
				true, true, true, true, "Warring Triad", null, null, PickGate.DISTINCT_NAMES);
	}

	@Test
	void kefkaBanksOneMagicCounterPerCardTheSweepActuallyTook() {
		CardData kefka = kefka20008H();
		GameContext ctx = mock(GameContext.class);
		when(ctx.removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(2);

		ActionResolver.parse(KEFKA_ETF, kefka).accept(ctx);

		verify(ctx).placeCounters(kefka, "Magic", 2);
	}

	@Test
	void andBanksNoneWhenTheSweepTookNothing() {
		// "For each card you removed" over an empty removal is zero, not one. The old chain paid
		// the payoff regardless, because the removal it hung off never reported failing.
		CardData kefka = kefka20008H();
		GameContext ctx = mock(GameContext.class);
		when(ctx.removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(0);

		ActionResolver.parse(KEFKA_ETF, kefka).accept(ctx);

		verify(ctx, never()).placeCounters(any(), anyString(), anyInt());
	}

	@Test
	void kefkasCounterIsNotTheRunningTallyOnTheCard() {
		// Two resolutions in a row: the second must pay out its own removal, not the pair. A
		// cumulative "cards removed by this source" reading — the only count GameContext exposes
		// across resolutions — would hand the second one 3.
		CardData kefka = kefka20008H();
		GameContext ctx = mock(GameContext.class);
		when(ctx.removeCardsFromBreakZoneFromGame(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any())).thenReturn(2, 1);

		Consumer<GameContext> etf = ActionResolver.parse(KEFKA_ETF, kefka);
		etf.accept(ctx);
		etf.accept(ctx);

		InOrder order = inOrder(ctx);
		order.verify(ctx).placeCounters(kefka, "Magic", 2);
		order.verify(ctx).placeCounters(kefka, "Magic", 1);
	}

	@Test
	void kefkaTakesTheWarringTriadOutOfARealBreakZone() {
		// Through the CPU's side, which is the branch that resolves a Break Zone selection without
		// a modal dialog. The zone holds two Demons, so the different-names rule is what decides
		// whether the third pick is the second Demon or the Goddess.
		MainWindow mw = new MainWindow();
		CardData kefka = kefka20008H();
		mw.gameState.getIdentity().put(kefka, false);
		mw.placeP2CardInForwardZone(kefka);

		seedP2BreakZone(mw,
				makeJobForward("The Demon",   "Fire",  "Warring Triad"),
				makeJobForward("The Demon",   "Fire",  "Warring Triad"),
				makeJobForward("The Goddess", "Wind",  "Warring Triad"),
				makeJobForward("The Fiend",   "Water", "Warring Triad"),
				makeForward("Not Triad", "Fire", 3, 7000));
		List<CardData> bz = mw.gameState.getP2BreakZone();

		ActionResolver.parse(KEFKA_ETF, kefka).accept(mw.buildGameContext(false));

		List<String> left = bz.stream().map(CardData::name).toList();
		assertEquals(List.of("The Demon", "Not Triad"), left,
				"three taken, one of each name; the duplicate Demon and the non-Triad stay");
		assertEquals(3, mw.gameState.getCounters(kefka, "Magic"),
				"one Magic Counter for each card that actually went");
	}

	@Test
	void andTakesOnlyWhatSharesNoNameWhenTheZoneIsAllOneCard() {
		// Three copies of one name is one legal pick, not three. "Up to 3" is a ceiling the
		// different-names rule can hold well under.
		MainWindow mw = new MainWindow();
		CardData kefka = kefka20008H();
		mw.gameState.getIdentity().put(kefka, false);
		mw.placeP2CardInForwardZone(kefka);

		for (int i = 0; i < 3; i++)
			seedP2BreakZone(mw, makeJobForward("The Demon", "Fire", "Warring Triad"));
		List<CardData> bz = mw.gameState.getP2BreakZone();

		ActionResolver.parse(KEFKA_ETF, kefka).accept(mw.buildGameContext(false));

		assertEquals(2, bz.size(), "one Demon went and two stayed");
		assertEquals(1, mw.gameState.getCounters(kefka, "Magic"));
	}

	@Test
	void andLeavesAnEmptyBreakZoneAlone() {
		MainWindow mw = new MainWindow();
		CardData kefka = kefka20008H();
		mw.gameState.getIdentity().put(kefka, false);
		mw.placeP2CardInForwardZone(kefka);

		ActionResolver.parse(KEFKA_ETF, kefka).accept(mw.buildGameContext(false));

		assertEquals(0, mw.gameState.getCounters(kefka, "Magic"), "nothing removed, nothing banked");
	}

	@Test
	void kefkaSpendsTheCountersHeBankedOnHisOwnTurnsEnd() {
		CardData kefka = kefka20008H();
		CardData victim = makeForward("Victim", "Ice", 3, 7000);
		GameContext ctx = resolvingPayoffsAtOnce(mock(GameContext.class));
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.getCounters(kefka, "Magic")).thenReturn(3);
		when(ctx.selectNumber(eq(0), eq(3), anyString())).thenReturn(2);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));

		ActionResolver.parse(KEFKA_EOT, kefka).accept(ctx);

		verify(ctx).removeCounters(kefka, "Magic", 2);
		// The ceiling handed to the choose chain is the number of counters actually spent, not the
		// number that were on him.
		verify(ctx).selectCharacters(eq(2), eq(true), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).damageTarget(any(ForwardTarget.class), eq(9000));
	}

	@Test
	void andSpendsNothingWhenHeIsAskedForNone() {
		// Zero is the "you may" half of the sentence: declining removes no counter, and the payoff
		// it gates does not happen.
		CardData kefka = kefka20008H();
		GameContext ctx = mock(GameContext.class);
		when(ctx.getCounters(kefka, "Magic")).thenReturn(3);
		when(ctx.selectNumber(eq(0), eq(3), anyString())).thenReturn(0);

		ActionResolver.parse(KEFKA_EOT, kefka).accept(ctx);

		verify(ctx, never()).removeCounters(any(), anyString(), anyInt());
		verify(ctx).markEffectFizzled();
	}

	@Test
	void andIsNotEvenAskedWithNoCountersOnHim() {
		CardData kefka = kefka20008H();
		GameContext ctx = mock(GameContext.class);
		when(ctx.getCounters(kefka, "Magic")).thenReturn(0);

		ActionResolver.parse(KEFKA_EOT, kefka).accept(ctx);

		verify(ctx, never()).selectNumber(anyInt(), anyInt(), anyString());
		verify(ctx).markEffectFizzled();
	}

	@Test
	void kefkasBurnAnswersOnlyForTheCardThatPrintsIt() {
		// The counters come off the printing card, so a text naming another card is not this
		// parser's — the same rule the sibling counter parsers in ActionResolverState follow.
		assertNull(ActionResolverState.tryParseRemoveAnyCountersThenChooseSameNumber(
				KEFKA_EOT, makeForward("Someone Else", "Fire", 4, 8000)));
		assertNotNull(ActionResolverState.tryParseRemoveAnyCountersThenChooseSameNumber(
				KEFKA_EOT, kefka20008H()));
	}

	// --- Yang 28-071H, the discard spelling of the same shape ------------------------------
	//
	// Kefka spends counters, Yang spends cards out of hand, and both then choose "up to the same
	// number" of Forwards and burn them for 9000. The quantity exists only inside the one
	// resolution either way, which is why neither can go through the generic "When you do so"
	// split, and why the payoff is rewritten with the count and handed back to parse() rather than
	// having target selection restated in the parser.

	private static final String YANG_28_071H =
			"discard any number of cards. When you do so, choose up to the same number of Forwards "
			+ "opponent controls as the discarded cards. Deal them 9000 damage.";

	private static CardData yang28071H() { return makeForward("Yang", "Earth", 3, 8000); }

	@Test
	void yangIsReadWholeRatherThanSplitAtWhenYouDoSo() {
		assertEquals("DiscardAnyNumberThenChooseSameNumber",
				ActionResolver.matchedPatternName(YANG_28_071H, yang28071H()));
		assertEquals("DiscardAnyNumberThenChooseSameNumber / ChooseCharacter / Damage",
				ActionResolver.fullDescription(YANG_28_071H, yang28071H()));
	}

	@Test
	void yangSizesTheChoiceByHowManyCardsActuallyWent() {
		GameContext ctx = resolvingPayoffsAtOnce(mock(GameContext.class));
		when(ctx.consumePreloadedTargets()).thenReturn(null);
		when(ctx.opponentForwardCount()).thenReturn(3);
		when(ctx.mayDiscardAnyNumberFromHand(anyInt())).thenReturn(2);
		when(ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean()))
				.thenReturn(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)));

		ActionResolver.parse(YANG_28_071H, yang28071H()).accept(ctx);

		// The ceiling is what was discarded, not what was held or what the board offers, and the
		// choice reaches only across the table — "Forwards opponent controls".
		verify(ctx).selectCharacters(eq(2), eq(true), eq(true), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx).damageTarget(any(ForwardTarget.class), eq(9000));
	}

	@Test
	void theAiIsOfferedOnlyAsManyDiscardsAsThePayoffCanSpend() {
		// Every discard past the opponent's last Forward buys nothing, and the AI cannot see that
		// from inside the discard. Left to selectNumber's take-the-maximum convention it would
		// empty its hand for one target.
		GameContext ctx = mock(GameContext.class);
		when(ctx.opponentForwardCount()).thenReturn(1);
		when(ctx.mayDiscardAnyNumberFromHand(anyInt())).thenReturn(0);

		ActionResolver.parse(YANG_28_071H, yang28071H()).accept(ctx);

		verify(ctx).mayDiscardAnyNumberFromHand(1);
	}

	@Test
	void yangDoesNothingWhenNoCardIsGivenUp() {
		// "Any number" includes none, and "When you do so" then has nothing to hang off.
		GameContext ctx = mock(GameContext.class);
		when(ctx.opponentForwardCount()).thenReturn(3);
		when(ctx.mayDiscardAnyNumberFromHand(anyInt())).thenReturn(0);

		ActionResolver.parse(YANG_28_071H, yang28071H()).accept(ctx);

		verify(ctx, never()).selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(),
				any(), any(), anyInt(), any(), anyInt(), any(), anyBoolean(), anyBoolean(),
				anyBoolean(), any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
		verify(ctx, never()).damageTarget(any(ForwardTarget.class), anyInt());
		verify(ctx).markEffectFizzled();
	}

	@Test
	void yangDeclinesAPayoffTheChainCannotRead() {
		// Proved at parse time, and for both counts: an ability wired on a payoff that cannot
		// resolve does nothing on the turn it fires, where one reported unparsed is a visible gap.
		//
		// What this catches is a payoff the choose chain will not take at all. It does not catch a
		// readable choice with an unreadable verb after it — that chain matches with find() and
		// drops the tail, so "choose up to 2 Forwards opponent controls. Wibble the frobnitz."
		// parses as a bare choice. Kefka's counter sibling has the same hole, and closing it means
		// changing what the choose chain claims rather than what these two parsers accept.
		assertNull(ActionResolverHand.tryParseDiscardAnyNumberThenChooseSameNumber(
				"discard any number of cards. When you do so, choose up to the same number of "
				+ "frobnitzes as the discarded cards. Deal them 9000 damage.",
				yang28071H()));
		assertNotNull(ActionResolverHand.tryParseDiscardAnyNumberThenChooseSameNumber(
				YANG_28_071H, yang28071H()));
	}

	@Test
	void theAiDiscardsItsWorstCardsUpToTheCapAndReportsWhatWent() {
		MainWindow mw = new MainWindow();
		List<CardData> hand = mw.gameState.getP2Hand();
		for (CardData c : List.of(makeForward("A", "Earth", 1, 1000),
				makeForward("B", "Earth", 2, 2000), makeForward("C", "Earth", 3, 3000))) {
			mw.gameState.getIdentity().put(c, false);
			hand.add(c);
		}

		assertEquals(2, mw.buildGameContext(false).mayDiscardAnyNumberFromHand(2));
		assertEquals(1, hand.size(), "two left the hand");
		assertEquals(2, mw.gameState.getP2BreakZone().size());
		assertTrue(mw.p2Turn.discardedByEffectThisTurn);
	}

	@Test
	void theCapIsHeldToTheHandTheAiActuallyHas() {
		MainWindow mw = new MainWindow();
		CardData only = makeForward("Only", "Earth", 1, 1000);
		mw.gameState.getIdentity().put(only, false);
		mw.gameState.getP2Hand().add(only);

		// A board of five Forwards does not conjure five cards to spend.
		assertEquals(1, mw.buildGameContext(false).mayDiscardAnyNumberFromHand(5));
		assertTrue(mw.gameState.getP2Hand().isEmpty());
	}

	@Test
	void anEmptyHandDiscardsNothingAndSaysSo() {
		MainWindow mw = new MainWindow();
		assertEquals(0, mw.buildGameContext(false).mayDiscardAnyNumberFromHand(3));
		assertFalse(mw.p2Turn.discardedByEffectThisTurn);
	}

	private static final String YANG_28_071H_PRINTED = "You can only pay with CP produced by Backups to cast Yang."
			+ "[[br]]When Yang enters the field, you may discard any number of cards. When you do so, choose up to "
			+ "the same number of Forwards opponent controls as the discarded cards. Deal them 9000 damage.";

	@Test
	void yangsPrintedYouMayIsNotASecondOffer() {
		// "Any number" includes none, so the discard's own picker is the choice and declining it is
		// discarding nothing. Read as an optional ability as well, the trigger would ask first — one
		// offer, put twice.
		List<AutoAbility> autos = CardData.parseAutoAbilities(YANG_28_071H_PRINTED);
		assertEquals(1, autos.size());
		assertEquals("enters the field", autos.get(0).trigger());
		assertFalse(autos.get(0).youMay(), "no question at trigger time");
		assertEquals(YANG_28_071H, autos.get(0).effectText(), "the text the discard reads, whole");
	}

	@Test
	void aCpuYangSpendsHisWorstCardsOnTheForwardsAcrossTheTable() {
		// Through his arrival: the one choice left is the discard's, capped at what the payoff can use.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Target A", "Fire", 3, 7000));
		placeP1Forward(mw, makeForward("Target B", "Fire", 3, 7000));
		fillHand(mw, false, 3);

		placeP2Forward(mw, dealt("Yang", "Earth", "Forward", 3, 9000, "Monk", "IV", YANG_28_071H_PRINTED));
		resolveStack(mw);

		assertEquals(1, mw.gameState.getP2Hand().size(), "two discards, for the two Forwards");
		assertTrue(mw.p1ForwardCards.isEmpty(), "and each took 9000");
	}

	@Test
	void theBreakZoneRemovalDeclinesWhatItCannotHonour() {
		CardData probe = makeForward("Probe", "Fire", 4, 8000);
		// Two filters, one selection: 12-112L Selh'teus draws a single pick list from two pools, which
		// the either-spec removal expresses. A half it could not read would decline the whole.
		assertNotNull(ActionResolverState.tryParseRemoveFromBreakZoneFromGame(
				"remove up to 5 Fire Forwards and/or Ice Forwards in your Break Zone from the game.",
				probe));
		assertNull(ActionResolverState.tryParseRemoveFromBreakZoneFromGame(
				"remove up to 5 Fire Forwards and/or Forwards with Warp in your Break Zone from the game.",
				probe));
		// A trailing sentence the chain cannot read declines too. 11-138S Sephiroth's alternative
		// ("or put Sephiroth into the Break Zone") is not a "Then, …" clause, and reporting the
		// removal alone would quietly drop the choice the card is built around.
		assertNull(ActionResolverState.tryParseRemoveFromBreakZoneFromGame(
				"remove 3 cards from your Break Zone from the game or put Sephiroth into the Break Zone.",
				probe));
		// But the plain removal, with nothing hanging off it, is read in full.
		assertNotNull(ActionResolverState.tryParseRemoveFromBreakZoneFromGame(
				"remove all the Characters in each player's Break Zone from the game.", probe));
	}

	@Test
	void theBreakZoneRemovalReadsTheFiltersItsFamilyPrints() {
		CardData probe = makeForward("Probe", "Fire", 4, 8000);
		for (String text : List.of(
				"remove up to 5 Characters of cost 5 or more in your Break Zone from the game.",
				"remove 2 Job Captain in your Break Zone from the game.",
				"remove 4 Forwards of cost 4, each of a different Element in your Break Zone from the game.",
				"remove 1 Card Name G'raha Tia in your Break Zone from the game.",
				"remove any number of cards in your Break Zone from the game.",
				"remove all the Characters in your opponent's Break Zone from the game.",
				"remove 3 Category MBM Characters in your Break Zone from the game.",
				"remove 10 Fire cards in your Break Zone from the game.",
				"remove 5 Fire cards from your Break Zone from the game."))
			assertNotNull(ActionResolverState.tryParseRemoveFromBreakZoneFromGame(text, probe), text);
	}

	@Test
	void theWholeZoneWipeStaysWithTheParserThatOwnsIt() {
		// "Remove all the cards in your opponent's Break Zone from the game" has its own parser and
		// needs no selection at all. The removal parser sits behind it in every chain, so the
		// ordering is what keeps a whole-zone wipe out of a picker dialog.
		CardData probe = makeForward("Probe", "Fire", 4, 8000);
		assertEquals("RemoveAllOppBzFromGame", ActionResolver.matchedPatternName(
				"Remove all the cards in your opponent's Break Zone from the game.", probe));
	}
}
