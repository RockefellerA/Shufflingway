package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import shufflingway.net.ChoiceKind;

/** Card behavior tests, one of CardBehaviorNNTest's numbered parts: {@link CardBehaviorSupport} says how they are laid out. */
public class CardBehavior10Test extends CardBehaviorSupport {

	// =========================================================================================
	// Break Zone cost reductions: "Before paying the cost to cast X, you can remove N [cards] in
	// your Break Zone from the game to reduce the cost required to cast X by M." Eight printings,
	// read by CardData.altBzRemovalReduction and paid through AltPayment.bzRemovals. And 18-123L
	// Sonon's two-Backup "instead of paying the CP cost", read by CardData.altFieldRemovals.
	// =========================================================================================

	private static String bzReduceText(String name, String what, int by) {
		return "Before paying the cost to cast " + name + ", you can remove " + what + " in your Break Zone from the "
				+ "game to reduce the cost required to cast " + name + " by " + by + ".";
	}

	private static final String KING_23_082H = bzReduceText("King", "4 Characters", 4)
			+ "[[br]]   When King attacks, you may discard 2 cards. When you do so, choose 1 Forward. Break it.";

	private static final String SONON_18_123L = "Back Attack[[br]]   You can remove 1 Earth Backup you control and 1 "
			+ "Lightning Backup you control from the game (instead of paying the CP cost) to cast Sonon.";

	@Test
	void everyBreakZoneReductionReadsWhole() {
		record Case(String name, String what, int by, int count, int filters, boolean distinct) {}
		for (Case c : List.of(
				new Case("Minwu", "3 Summons each of a different Element", 3, 3, 1, true),
				new Case("Barnabas (XVI)", "3 Category XVI Characters", 3, 3, 1, false),
				new Case("King", "4 Characters", 4, 4, 1, false),
				new Case("Prishe", "1 Card Name Prishe", 5, 1, 1, false),
				new Case("Kain", "1 Dark Forward", 2, 1, 1, false),
				new Case("Unei", "a total of 2 Earth and/or Water Summons", 2, 2, 2, false),
				new Case("Bahamut", "10 Fire Characters and/or Category X Characters", 5, 10, 2, false),
				new Case("Odin", "6 Lightning cards", 6, 6, 1, false))) {
			CardData.AltBzRemovalReduction r = CardData.parseAltBzRemovalReduction(bzReduceText(c.name(), c.what(), c.by()));
			assertNotNull(r, c.name());
			assertEquals(c.count(), r.count(), c.name());
			assertEquals(c.filters(), r.anyOf().size(), c.name());
			assertEquals(c.distinct(), r.distinctElements(), c.name());
			assertEquals(c.by(), r.reduction(), c.name());
		}
		assertNull(CardData.parseAltBzRemovalReduction(bzReduceText("X", "2 Forwards of cost 3 or less", 2)),
				"a qualifier it cannot read leaves the cost unread rather than looser");
	}

	@Test
	void theBreakZoneReductionIsACastCostNotAFieldAbility() {
		CardData king = makeTextCard("King", "Lightning", "Forward", 5, 9000, null, KING_23_082H);
		assertTrue(king.fieldAbilities().isEmpty());
		assertEquals(List.of("Lightning"), king.altCpElements(), "cost 5 reduced by 4");

		String unei = bzReduceText("Unei", "a total of 2 Earth and/or Water Summons", 2);
		assertTrue(CardData.parseFieldAbilities(unei, "Forward").isEmpty(),
				"Unei's cost is no longer read as a RemoveNamedFromGame field ability");
	}

	@Test
	void theBreakZoneFiltersAdmitWhatTheyPrint() {
		CardData.AltBzRemovalReduction unei = CardData.parseAltBzRemovalReduction(
				bzReduceText("Unei", "a total of 2 Earth and/or Water Summons", 2));
		assertTrue(unei.admits(makeSummon("Titan", "Earth", 3, "")));
		assertTrue(unei.admits(makeSummon("Leviathan", "Water", 3, "")));
		assertFalse(unei.admits(makeSummon("Ifrit", "Fire", 3, "")));
		assertFalse(unei.admits(makeForward("Earth Guy", "Earth", 3, 5000)), "a Forward is not a Summon");

		CardData.AltBzRemovalReduction bahamut = CardData.parseAltBzRemovalReduction(
				bzReduceText("Bahamut", "10 Fire Characters and/or Category X Characters", 5));
		assertTrue(bahamut.admits(makeForward("Fire Guy", "Fire", 3, 5000)));
		assertTrue(bahamut.admits(makeCategoryForward("Ice X", "Ice", "X")));
		assertFalse(bahamut.admits(makeSummon("Ifrit", "Fire", 3, "")), "a Summon is not a Character");

		CardData.AltBzRemovalReduction prishe = CardData.parseAltBzRemovalReduction(
				bzReduceText("Prishe", "1 Card Name Prishe", 5));
		assertTrue(prishe.admits(makeForward("Prishe", "Earth", 6, 9000)));
		assertFalse(prishe.admits(makeForward("Ulmia", "Earth", 3, 5000)));
	}

	@Test
	void minwusSummonsMustEachAnswerForADifferentElement() {
		CardData.AltBzRemovalReduction minwu = CardData.parseAltBzRemovalReduction(
				bzReduceText("Minwu", "3 Summons each of a different Element", 3));
		CardData fire1 = makeSummon("Ifrit", "Fire", 3, ""), fire2 = makeSummon("Bomb", "Fire", 2, "");
		CardData ice = makeSummon("Shiva", "Ice", 3, ""), fireWater = makeSummon("Steam", "Fire/Water", 3, "");

		assertFalse(minwu.payableFrom(List.of(fire1, fire2, ice)), "two Fire Summons are one Element");
		assertFalse(minwu.paidBy(List.of(fire1, fire2, ice)));
		assertTrue(minwu.paidBy(List.of(fire1, ice, fireWater)), "the two-Element Summon stands for Water");
		assertTrue(minwu.payableFrom(List.of(fire1, fire2, ice, fireWater)));
	}

	/** P1's Break Zone holds {@code n} Forwards. */
	private static void p1BreakZoneForwards(MainWindow mw, int n) {
		for (int i = 0; i < n; i++) {
			CardData c = makeForward("Gone " + i, "Fire", 2, 5000);
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1BreakZone().add(c);
		}
	}

	@Test
	void kingIsAffordableOnlyWithFourCharactersInTheBreakZone() {
		CardData king = makeTextCard("King", "Lightning", "Forward", 5, 9000, null, KING_23_082H);
		MainWindow mw = new MainWindow();
		activeP1Backups(mw, 0);
		CardData lightning = makePlainBackup("Spark", "Lightning", 2);
		mw.gameState.getIdentity().put(lightning, true);
		mw.p1BackupCards[0] = lightning;
		mw.p1BackupStates[0] = CardState.ACTIVE;

		p1BreakZoneForwards(mw, 3);
		assertFalse(mw.costs.canAffordAltCost(king, -1), "three is short of four");
		p1BreakZoneForwards(mw, 1);
		assertTrue(mw.costs.canAffordAltCost(king, -1), "four removed leave 1 Lightning CP");
	}

	@Test
	void aBreakZoneReductionRemovesItsCardsAndPlaysTheCard() {
		CardData free = makeTextCard("Free King", "Lightning", "Forward", 4, 9000, null,
				bzReduceText("Free King", "4 Characters", 4));
		MainWindow mw = new MainWindow();
		p1BreakZoneForwards(mw, 5);
		List<CardData> gone = List.copyOf(mw.gameState.getP1BreakZone().subList(1, 5));
		mw.gameState.getIdentity().put(free, true);
		mw.gameState.getP1Hand().add(free);

		mw.executeAltPlay(true, free, 0, new AltPayment(0, List.of(), List.of(), List.of(), List.of(1, 2, 3, 4)),
				List.of(), List.of(), Map.of(), null, false);

		assertTrue(mw.p1ForwardCards.contains(free));
		assertEquals(1, mw.gameState.getP1BreakZone().size());
		assertTrue(mw.gameState.getP1PermanentRfp().containsAll(gone), "removed from the game");
	}

	@Test
	void sononReadsBothBackupsAndNoCp() {
		CardData sonon = makeTextCard("Sonon", "Earth/Lightning", "Forward", 4, 8000, null, SONON_18_123L);
		assertEquals(List.of(new CardData.AltFieldRemoval(1, "Earth", "Backup"),
				new CardData.AltFieldRemoval(1, "Lightning", "Backup")), sonon.altFieldRemovals());
		assertTrue(sonon.altCpElements().isEmpty(), "instead of paying the CP cost");
		assertTrue(sonon.fieldAbilities().stream().noneMatch(f -> f.effectText().contains("instead of paying")));
	}

	@Test
	void sononNeedsTwoBackupsNotOneThatMatchesBoth() {
		CardData sonon = makeTextCard("Sonon", "Earth/Lightning", "Forward", 4, 8000, null, SONON_18_123L);
		MainWindow mw = new MainWindow();
		p1Backup(mw, 0, "Both", "Earth/Lightning");
		assertFalse(mw.costs.canAffordAltCost(sonon, -1), "one Backup pays one clause");
		p1Backup(mw, 1, "Rock", "Earth");
		assertTrue(mw.costs.canAffordAltCost(sonon, -1), "the dual Backup takes the Lightning clause");
	}

	@Test
	void sononRemovesHisTwoBackupsAndEnters() {
		CardData sonon = makeTextCard("Sonon", "Earth/Lightning", "Forward", 4, 8000, null, SONON_18_123L);
		MainWindow mw = new MainWindow();
		p1Backup(mw, 0, "Rock", "Earth");
		p1Backup(mw, 1, "Spark", "Lightning");
		CardData rock = mw.p1BackupCards[0], spark = mw.p1BackupCards[1];
		mw.gameState.getIdentity().put(sonon, true);
		mw.gameState.getP1Hand().add(sonon);

		mw.executeAltPlay(true, sonon, 0, new AltPayment(0, List.of(), List.of(0, 1), List.of(), List.of()),
				List.of(), List.of(), Map.of(), null, false);

		assertTrue(mw.p1ForwardCards.contains(sonon));
		assertTrue(mw.gameState.getP1PermanentRfp().containsAll(List.of(rock, spark)));
	}

	// =========================================================================================
	// A Backup or Monster broken by an effect leaves through the same slot helpers a put into the
	// Break Zone uses: its own triggers fire, "remove it from the game instead" applies, and the
	// Monster row's parallel lists stay aligned. The mass break also asks breakTarget, so a card
	// that cannot be broken survives it.
	// =========================================================================================

	private static final String GUARD_TEXT = "When Guard is put from the field into the Break Zone, draw 1 card.";

	@Test
	void aBackupBrokenByAnEffectFiresItsOwnBreakZoneTrigger() {
		MainWindow mw = new MainWindow();
		CardData guard = makeTextBackup("Guard", "Ice", GUARD_TEXT);
		mw.gameState.getIdentity().put(guard, false);
		mw.placeP2CardInFirstBackupSlot(guard);

		mw.buildGameContext(true).breakTarget(p2Backup(0));

		assertNull(mw.p2BackupCards[0]);
		assertTrue(mw.gameState.getP2BreakZone().contains(guard));
		assertEquals(List.of(guard), triggerSources(mw));
	}

	@Test
	void aBackupBrokenByAnEffectHonoursRemoveFromGameInstead() {
		MainWindow mw = new MainWindow();
		CardData backup = makePlainBackup("Marked", "Ice", 2);
		mw.gameState.getIdentity().put(backup, false);
		mw.placeP2CardInFirstBackupSlot(backup);
		mw.rfgInsteadOfBzThisTurn.add(backup);

		mw.buildGameContext(true).breakTarget(p2Backup(0));

		assertFalse(mw.gameState.getP2BreakZone().contains(backup));
		assertTrue(mw.gameState.getP2PermanentRfp().contains(backup), "removed from the game instead");
	}

	@Test
	void aMonsterBrokenByAnEffectTakesItsDamageWithIt() {
		MainWindow mw = new MainWindow();
		CardData hurt = makeMonsterWithAutos("Hurt", "Earth", ""), whole = makeMonsterWithAutos("Whole", "Earth", "");
		for (CardData m : List.of(hurt, whole)) {
			mw.gameState.getIdentity().put(m, false);
			mw.placeP2CardInMonsterZone(m);
		}
		mw.p2MonsterDamage.set(0, 3000);

		mw.buildGameContext(true).breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER));

		assertEquals(List.of(whole), mw.p2MonsterCards);
		assertEquals(List.of(0), mw.p2MonsterDamage, "the damage left with the Monster that carried it");
		assertTrue(mw.gameState.getP2BreakZone().contains(hurt));
	}

	@Test
	void theMassBreakSparesABackupThatCannotBeBroken() {
		MainWindow mw = new MainWindow();
		CardData shielded = makeTextBackup("Shielded", "Ice", "Shielded cannot be broken.");
		CardData plain = makePlainBackup("Plain", "Ice", 2);
		for (CardData b : List.of(shielded, plain)) {
			mw.gameState.getIdentity().put(b, false);
			mw.placeP2CardInFirstBackupSlot(b);
		}

		ActionResolver.parse("Break all the Backups opponent controls.", makeSummon("Quake", "Earth", 5, ""))
				.accept(mw.buildGameContext(true));

		assertSame(shielded, mw.p2BackupCards[0], "cannot be broken");
		assertNull(mw.p2BackupCards[1]);
		assertTrue(mw.gameState.getP2BreakZone().contains(plain));
	}

	// =========================================================================================
	// 15-042R Locke's reveal (read once the ETL splits the printed "aCategory") and 27-014H Terra's
	// "dull active Terra. When you do so, …", where dulling is the price of the payoff.
	// =========================================================================================

	private static final String LOCKE_PAYOFF = "reveal the top card of your deck. If it is a Category VI Character, "
			+ "add it to your hand. If it is not a Category VI Character, put it into the Break Zone.";

	@Test
	void lockeKeepsACategoryVICharacterAndBinsAnythingElse() {
		CardData locke = makeForward("Locke", "Ice", 5, 9000);
		for (boolean six : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData top = six ? makeCategoryForward("Celes", "Ice", "VI") : makeCategoryForward("Squall", "Ice", "VIII");
			mw.gameState.getIdentity().put(top, false);
			mw.gameState.getP2MainDeck().addFirst(top);

			ActionResolver.parse(LOCKE_PAYOFF, locke).accept(mw.buildGameContext(false));

			assertEquals(six, mw.gameState.getP2Hand().contains(top), "Category VI: " + six);
			assertEquals(!six, mw.gameState.getP2BreakZone().contains(top), "Category VI: " + six);
		}
	}

	private static final String TERRA_PAYOFF = "dull active Terra. When you do so, choose 1 Forward. Deal it 8000 damage.";

	/** P2 fields Terra, active or dull; P1 fields one 10000-power Forward. */
	private static MainWindow terraBoard(CardData terra, boolean active) {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, terra);
		if (!active) mw.p2ForwardStates.set(0, CardState.DULL);
		placeP1Forward(mw, makeForward("Target", "Fire", 5, 10000));
		return mw;
	}

	@Test
	void terraDullsHerselfToDealEightThousand() {
		CardData terra = makeForward("Terra", "Fire", 4, 5000);
		MainWindow mw = terraBoard(terra, true);

		ActionResolver.parse(TERRA_PAYOFF, terra).accept(mw.buildGameContext(false));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "the price");
		assertEquals(0, mw.p1ForwardDamage.get(0), "the damage waits on the Stack as its own ability");
		resolveStack(mw);

		assertEquals(8000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void aDullTerraCannotPayAndDealsNothing() {
		CardData terra = makeForward("Terra", "Fire", 4, 5000);
		MainWindow mw = terraBoard(terra, false);

		ActionResolver.parse(TERRA_PAYOFF, terra).accept(mw.buildGameContext(false));

		assertEquals(0, mw.p1ForwardDamage.get(0), "no price paid, no payoff");
	}

	@Test
	void aSummonThatMakesTheOpponentDiscardFiresTheDueToYourSummonsWatcher() {
		MainWindow mw = new MainWindow();
		CardData watcher = makeForwardWithText("Watcher", "Wind", 3, 7000, "When your opponent discards a card from "
				+ "their hand due to your Summons or abilities, draw 1 card.");
		mw.suppressAutoAbilityForNextCards = 1;
		placeP1Forward(mw, watcher);
		CardData drawn = makeForward("Drawn", "Wind", 1, 1000);
		mw.gameState.getIdentity().put(drawn, true);
		mw.gameState.getP1MainDeck().addFirst(drawn);
		CardData held = makeForward("Held", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(held, false);
		mw.gameState.getP2Hand().add(held);

		String text = "Your opponent discards 1 card.";
		CardData summon = makeSummon("Mind Blast", "Wind", 2, text);
		mw.currentSummonSource = summon;
		mw.currentSummonSourceIsP1 = true;
		mw.currentResolutionIsSummon = true;
		try {
			ActionResolver.parse(text, summon).accept(mw.buildGameContext(true));
		} finally {
			mw.currentSummonSource = null;
			mw.currentResolutionIsSummon = false;
		}

		assertTrue(mw.gameState.getP2BreakZone().contains(held), "the Summon made P2 discard");
		assertTrue(mw.gameState.getP1Hand().contains(drawn), "and the watcher drew — a Summon counts, not only abilities");
	}

	@Test
	void aOneOrMoreDiscardWatcherFiresOncePerEffectAndAPerCardOneForEachCard() {
		for (boolean oneOrMore : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			String subject = oneOrMore ? "1 or more cards" : "a card from their hand";
			CardData watcher = makeForwardWithText("Watcher", "Wind", 3, 7000, "When your opponent discards " + subject
					+ " due to your Summons or abilities, draw 1 card.");
			mw.suppressAutoAbilityForNextCards = 1;
			placeP1Forward(mw, watcher);
			for (int i = 0; i < 3; i++) {
				CardData d = makeForward("Deck " + i, "Wind", 1, 1000);
				mw.gameState.getIdentity().put(d, true);
				mw.gameState.getP1MainDeck().addFirst(d);
			}
			for (int i = 0; i < 2; i++) {
				CardData h = makeForward("Held " + i, "Fire", 2, 5000);
				mw.gameState.getIdentity().put(h, false);
				mw.gameState.getP2Hand().add(h);
			}

			// Through the Stack, as a real cast resolves: the watchers wait for the Summon to finish.
			CardData summon = makeSummon("Mind Blast", "Wind", 2, "Your opponent discards 2 cards.");
			mw.gameState.getIdentity().put(summon, true);
			mw.pushSummonOnStack(summon, true, 0, 0, false, null, false);
			mw.showStackWindow();

			assertTrue(mw.gameState.getP2Hand().isEmpty(), "both cards discarded");
			assertEquals(oneOrMore ? 1 : 2, mw.gameState.getP1Hand().size(), subject);
		}
	}

	@Test
	void mirasAiDoesNotSpendItsOnlyMonsterOnTheCp() {
		CardData monster = makeMonsterWithAutos("Bomb", "Fire", "");
		MainWindow mw = miraBoard(monster);
		CardData arriving = makeForward("Arriving", "Ice", 3, 7000);

		placeP1Forward(mw, arriving);

		assertTrue(mw.gameState.getP2Hand().contains(monster), "the only Monster is not paid away for CP");
		assertTrue(mw.p1ForwardCards.contains(arriving), "nothing else pays 《1》, so the payoff is skipped");
	}

	@Test
	void miraPaysWithTheOtherCardThenDiscardsTheMonster() {
		CardData monster = makeMonsterWithAutos("Bomb", "Fire", "");
		CardData spare = makeForward("Spare", "Fire", 2, 5000);
		MainWindow mw = miraBoard(monster, spare);
		CardData arriving = makeForward("Arriving", "Ice", 3, 7000);

		placeP1Forward(mw, arriving);
		resolveStack(mw);

		assertTrue(mw.gameState.getP2BreakZone().containsAll(List.of(spare, monster)), "CP from the spare, then the discard");
		assertFalse(mw.p1ForwardCards.contains(arriving), "that Forward is broken");
	}

	private static final String ADAM_14_032R = "If your opponent has 2 cards or less in their hand, Proto fal'Cie Adam "
			+ "gains +2000 power and First Strike.[[br]]   When Proto fal'Cie Adam enters the field, place 2 Manipulator "
			+ "Counters on Proto fal'Cie Adam.[[br]]   When Proto fal'Cie Adam is chosen by Summons or abilities, remove 1 "
			+ "Manipulator Counter from Proto fal'Cie Adam. If you do so, cancel its effect.";

	/** P1 fields Adam with {@code counters} Manipulator Counters; a P2 Summon chooses him for 5000 damage. */
	private static MainWindow adamChosenWith(int counters) {
		MainWindow mw = new MainWindow();
		CardData adam = makeForwardWithText("Proto fal'Cie Adam", "Water", 3, 7000, ADAM_14_032R);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP1Forward(mw, adam);
		mw.gameState.placeCounters(adam, "Manipulator", counters);
		// Four cards in P2's hand, so his power stays 7000.
		for (int i = 0; i < 4; i++) {
			CardData c = makeForward("Held " + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
		String text = "Choose 1 Forward opponent controls. Deal it 5000 damage.";
		CardData summon = makeSummon("Bolt", "Lightning", 3, text);
		mw.currentSummonSource = summon;
		mw.currentSummonSourceIsP1 = false;
		mw.currentResolutionIsSummon = true;
		try {
			ActionResolver.parse(text, summon).accept(mw.buildGameContext(false));
		} finally {
			mw.currentSummonSource = null;
			mw.currentResolutionIsSummon = false;
		}
		return mw;
	}

	@Test
	void adamSpendsAManipulatorCounterToCancelTheEffectThatChoseHim() {
		MainWindow mw = adamChosenWith(2);
		assertEquals(0, mw.p1ForwardDamage.get(0), "cancelled");
		assertEquals(1, mw.gameState.getCounters(mw.p1ForwardCards.get(0), "Manipulator"), "one counter paid it");
	}

	@Test
	void adamWithNoCounterLeftCannotCancel() {
		MainWindow mw = adamChosenWith(0);
		assertEquals(5000, mw.p1ForwardDamage.get(0), "\"If you do so\" — nothing removed, nothing cancelled");
	}

	// =========================================================================================
	// The partial-parse report's DATA-GATED rows, checked on a real board: each ability asks which
	// card was chosen or revealed, which the report's recording stub cannot answer.
	// =========================================================================================

	@Test
	void albaGainsHasteForASummonAndPowerForACharacter() {
		String text = "choose 1 card in your opponent's Break Zone. Remove it from the game. If it is a Summon, Alba "
				+ "gains Haste until the end of the turn. If it is a Character, Alba gains +3000 power until the end of "
				+ "the turn.";
		for (boolean summon : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData alba = makeForward("Alba", "Wind", 2, 5000);
			mw.suppressAutoAbilityForNextCards = 1;
			placeP2Forward(mw, alba);
			CardData gone = summon ? makeSummon("Ifrit", "Fire", 3, "") : makeForward("Gone", "Fire", 3, 7000);
			mw.gameState.getIdentity().put(gone, true);
			mw.gameState.getP1BreakZone().add(gone);

			ActionResolver.parse(text, alba).accept(mw.buildGameContext(false));

			assertTrue(mw.gameState.getP1PermanentRfp().contains(gone), "removed: " + gone.name());
			assertEquals(summon, mw.effectiveP2HasTrait(0, CardData.Trait.HASTE), "Haste only for a Summon");
			assertEquals(summon ? 5000 : 8000, mw.fieldForwardPower(false, ForwardTarget.CardZone.FORWARD, 0),
					"+3000 only for a Character");
		}
	}

	/** P2's deck: {@code top} first, then four Forwards, then an "Under" card below the five revealed. */
	private static List<CardData> revealFiveDeck(MainWindow mw, CardData top) {
		List<CardData> deck = new ArrayList<>(List.of(top));
		for (int i = 0; i < 4; i++) deck.add(makeForward("Miss " + i, "Fire", 6, 9000));
		deck.add(makeForward("Under", "Fire", 6, 9000));
		stackP2Deck(mw, deck.toArray(CardData[]::new));
		return deck;
	}

	@Test
	void shadowAddsTheRevealedBackupAndBottomsTheRest() {
		MainWindow mw = new MainWindow();
		CardData shadow = makeForward("Shadow", "Fire", 5, 9000);
		CardData backup = makePlainBackup("Interceptor", "Fire", 4);   // cost 4: too dear for the free play
		List<CardData> deck = revealFiveDeck(mw, backup);

		ActionResolver.parse("reveal the top 5 cards of your deck. Add 1 Backup among them to your hand and return the "
				+ "other cards to the bottom of your deck in any order. Then, you may play 1 Backup of cost 2 or less "
				+ "from your hand onto the field.", shadow).accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2Hand().contains(backup), "the Backup is added");
		assertSame(deck.get(5), mw.gameState.getP2MainDeck().peekFirst(), "the other four went under");
		assertEquals(5, mw.gameState.getP2MainDeck().size());
	}

	@Test
	void tsengAddsTheRevealedTurkAndBottomsTheRest() {
		MainWindow mw = new MainWindow();
		CardData tseng = makeForward("Tseng", "Lightning", 4, 7000);
		CardData turk = makeJobCard("Reno", "Lightning", "Forward", "Member of the Turks");
		List<CardData> deck = revealFiveDeck(mw, turk);

		ActionResolver.parse("reveal the top 5 cards of your deck. Add 1 Job Member of the Turks among them to your hand "
				+ "and return the other cards to the bottom of your deck in any order. Then, you may play 1 Job Member "
				+ "of the Turks from your hand onto the field.", tseng).accept(mw.buildGameContext(false));

		assertTrue(mw.gameState.getP2Hand().contains(turk) || mw.p2ForwardCards.contains(turk),
				"the Turk is added (and may then be played)");
		assertSame(deck.get(5), mw.gameState.getP2MainDeck().peekFirst(), "the other four went under");
	}

	@Test
	void zackDealsHisControllerAPointOnlyForADearCharacter() {
		String text = "play 1 Category VII Character from your hand onto the field. If its cost is 5 or more, Zack deals "
				+ "you 1 point of damage.";
		for (int cost : new int[] { 5, 4 }) {
			MainWindow mw = new MainWindow();
			CardData zack = makeForward("Zack", "Lightning", 5, 9000);
			CardData played = new CardData(null, "Cloud", "Wind", cost, 8000, "Forward", false, 0, false, false,
					Set.of(), 0, List.of(), null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
					List.of(), List.of(), List.of(), List.of(), List.of(), false, false, null, false, false, false,
					false, false, 1, null, "VII", null, "");
			mw.gameState.getIdentity().put(played, false);
			mw.gameState.getP2Hand().add(played);
			// A point of damage moves the top card of the deck into the Damage Zone.
			stackP2Deck(mw, makeForward("D1", "Fire", 1, 1000), makeForward("D2", "Fire", 1, 1000));

			ActionResolver.parse(text, zack).accept(mw.buildGameContext(false));

			assertTrue(mw.p2ForwardCards.contains(played), "played at cost " + cost);
			assertEquals(cost >= 5 ? 1 : 0, mw.gameState.getP2DamageZone().size(), "cost " + cost);
		}
	}

	@Test
	void leviathanDrawsAndDiscardsOnlyForThreeElements() {
		String text = "Choose 1 Forward of cost 5 or less. Put it at the top or bottom of its owner's deck. If the cost to "
				+ "cast Leviathan was paid with CP of 3 or more different Elements, also draw 1 card, then discard 1 "
				+ "card from your hand.";
		for (int elements : new int[] { 3, 2 }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Target", "Fire", 3, 7000));
			CardData held = makeForward("Held", "Water", 2, 5000);
			mw.gameState.getIdentity().put(held, false);
			mw.gameState.getP2Hand().add(held);
			stackP2Deck(mw, makeForward("Drawn", "Water", 1, 1000), makeForward("D2", "Water", 1, 1000));
			mw.lastCastPaymentDistinctElements = elements;
			CardData leviathan = makeSummon("Leviathan", "Water", 4, text);

			ActionResolver.parse(text, leviathan).accept(mw.buildGameContext(false));

			assertTrue(mw.p1ForwardCards.isEmpty(), "the Forward went to its owner's deck");
			assertEquals(elements >= 3 ? 1 : 0, mw.gameState.getP2BreakZone().size(), elements + " Elements: the discard");
			assertEquals(1, mw.gameState.getP2Hand().size(), elements + " Elements: drew one and discarded one, or neither");
		}
	}

	@Test
	void lightningsPartnerGoesBackToHandAtTheEndOfTheTurn() {
		MainWindow mw = new MainWindow();
		CardData lightning = makeForward("Lightning", "Lightning", 3, 7000);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, lightning);
		CardData snow = makeCategoryForward("Snow", "Ice", "XIII");
		mw.gameState.getIdentity().put(snow, false);
		mw.gameState.getP2Hand().add(snow);

		ActionResolver.parse("play 1 Category XIII Forward of cost 6 or less from your hand onto the field dull, forming a "
				+ "party with Lightning and attacking (you can play a Forward of any Element). At the end of the turn, "
				+ "return it to its owner's hand.", lightning).accept(mw.buildGameContext(false));
		assertTrue(mw.p2ForwardCards.contains(snow), "played");

		mw.fireEndOfTurnEffects(false);
		assertTrue(mw.gameState.getP2Hand().contains(snow), "and returned at the end of the turn");
		assertFalse(mw.p2ForwardCards.contains(snow));
	}

	private static final String LIGHTNING_PAYOFF = "play 1 Category XIII Forward of cost 6 or less from your hand onto "
			+ "the field dull, forming a party with Lightning and attacking (you can play a Forward of any Element). At "
			+ "the end of the turn, return it to its owner's hand.";

	/** P2 fields an attacking Lightning with a Category XIII Forward of another Element in hand; resolves her payoff. */
	private static MainWindow lightningAttackingWithPartner(CardData lightning, CardData partner) {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, lightning);
		mw.p2DeclaredAttackers.add(lightning);
		mw.gameState.getIdentity().put(partner, false);
		mw.gameState.getP2Hand().add(partner);
		ActionResolver.parse(LIGHTNING_PAYOFF, lightning).accept(mw.buildGameContext(false));
		return mw;
	}

	@Test
	void lightningsPartnerJoinsHerAttackAsAParty() {
		CardData lightning = makeForward("Lightning", "Lightning", 3, 7000);
		CardData snow = makeCategoryForward("Snow", "Ice", "XIII");
		MainWindow mw = lightningAttackingWithPartner(lightning, snow);

		assertEquals(List.of(lightning, snow), mw.p2DeclaredAttackers, "Snow is attacking alongside her");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(1), "entered dull");
		assertTrue(mw.turn(false).formedPartyThisTurn);

		List<Integer> party = mw.partyWithJoiners(false, List.of(0));
		assertEquals(List.of(0, 1), party, "the single attack becomes a party of both");
		assertNull(mw.partyWithJoiners(false, List.of(0)), "the joiner is spent once read");

		placeP1Forward(mw, makeForward("Blocker", "Fire", 3, 7000));
		mw.openP1BlockVsParty(party, () -> { });
		assertEquals(List.of(0, 1), mw.pendingP2PartyIndices, "P1 blocks a party of two");
	}

	@Test
	void lightningsPartnerDoesNotJoinWhenSheIsNotAttacking() {
		MainWindow mw = new MainWindow();
		CardData lightning = makeForward("Lightning", "Lightning", 3, 7000);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, lightning);
		CardData snow = makeCategoryForward("Snow", "Ice", "XIII");
		mw.gameState.getIdentity().put(snow, false);
		mw.gameState.getP2Hand().add(snow);

		ActionResolver.parse(LIGHTNING_PAYOFF, lightning).accept(mw.buildGameContext(false));

		assertTrue(mw.p2ForwardCards.contains(snow), "still played");
		assertTrue(mw.p2DeclaredAttackers.isEmpty(), "but there is no attack to join");
		assertNull(mw.partyWithJoiners(false, List.of(0)));
	}

	private static final String RED_XIII_PAYOFF ="you may pay 《Fire》. If you do so, play 1 Forward from your hand onto "
			+ "the field. If it leaves the field for any reason, remove it from the game instead. At the end of the turn, "
			+ "remove it from the game.";

	/** P2 fields Red XIII with an active Fire Backup to pay 《Fire》 and a Forward in hand; resolves his payoff. */
	private static MainWindow redXiiiPlayed(CardData forward) {
		MainWindow mw = new MainWindow();
		CardData red = makePlainBackup("Red XIII", "Fire", 2);
		mw.gameState.getIdentity().put(red, false);
		mw.placeP2CardInFirstBackupSlot(red);
		CardData fire = makePlainBackup("Kindling", "Fire", 1);
		mw.gameState.getIdentity().put(fire, false);
		mw.placeP2CardInFirstBackupSlot(fire);
		// Backups enter dull; these two have been out since an earlier turn.
		Arrays.fill(mw.p2BackupStates, CardState.ACTIVE);
		mw.gameState.getIdentity().put(forward, false);
		mw.gameState.getP2Hand().add(forward);
		ActionResolver.parse(RED_XIII_PAYOFF, red).accept(mw.buildGameContext(false));
		return mw;
	}

	@Test
	void redXiiisForwardIsRemovedFromTheGameAtTheEndOfTheTurn() {
		CardData guest = makeForward("Guest", "Fire", 4, 8000);
		MainWindow mw = redXiiiPlayed(guest);
		assertTrue(mw.p2ForwardCards.contains(guest), "paid and played");

		mw.fireEndOfTurnEffects(false);
		assertTrue(mw.gameState.getP2PermanentRfp().contains(guest));
	}

	@Test
	void redXiiisForwardIsRemovedInsteadOfBreakingEarly() {
		CardData guest = makeForward("Guest", "Fire", 4, 8000);
		MainWindow mw = redXiiiPlayed(guest);

		mw.buildGameContext(true).breakTarget(new ForwardTarget(false, mw.p2ForwardCards.indexOf(guest),
				ForwardTarget.CardZone.FORWARD));

		assertFalse(mw.gameState.getP2BreakZone().contains(guest), "not the Break Zone");
		assertTrue(mw.gameState.getP2PermanentRfp().contains(guest), "removed from the game instead");
	}

	/** P2 fields Red XIII with no active Backup, holds {@code hand}, and resolves his payoff. */
	private static MainWindow redXiiiWithNoBackupToDull(CardData... hand) {
		MainWindow mw = new MainWindow();
		CardData red = makePlainBackup("Red XIII", "Fire", 2);
		mw.gameState.getIdentity().put(red, false);
		mw.placeP2CardInFirstBackupSlot(red);   // enters dull, so it cannot pay
		for (CardData c : hand) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
		ActionResolver.parse(RED_XIII_PAYOFF, red).accept(mw.buildGameContext(false));
		return mw;
	}

	@Test
	void theAiDoesNotDiscardTheForwardRedXiiiWouldPlay() {
		CardData guest = makeForward("Guest", "Fire", 4, 8000);
		MainWindow mw = redXiiiWithNoBackupToDull(guest);

		assertTrue(mw.gameState.getP2Hand().contains(guest), "the only Forward is not paid away");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "and nothing else was spent");
	}

	@Test
	void theAiPaysRedXiiiWithASpareCardAndPlaysTheForward() {
		CardData guest = makeForward("Guest", "Fire", 4, 8000);
		CardData spare = makeSummon("Kindling", "Fire", 1, "");
		MainWindow mw = redXiiiWithNoBackupToDull(guest, spare);

		assertTrue(mw.gameState.getP2BreakZone().contains(spare), "the CP came from the spare");
		assertTrue(mw.p2ForwardCards.contains(guest), "and Guest was played");
	}

	@Test
	void redXiiisForwardIsRemovedInsteadOfReturningToHand() {
		CardData guest = makeForward("Guest", "Fire", 4, 8000);
		MainWindow mw = redXiiiPlayed(guest);

		mw.buildGameContext(false).returnP2ForwardToHand(mw.p2ForwardCards.indexOf(guest));

		assertFalse(mw.gameState.getP2Hand().contains(guest), "\"for any reason\" covers the hand too");
		assertTrue(mw.gameState.getP2PermanentRfp().contains(guest));
		assertTrue(mw.rfgWhenLeavesField.isEmpty(), "the mark is spent");
	}

	// =========================================================================================
	// The last twelve auto abilities the coverage report listed. 19-002L Ace, 3-030L Kuja, 28-097H
	// Vaan and 17-082R Lich's Breaktouch half were real gaps; the other eight already ran through
	// trigger-layer paths that AutoAbilityTriggers.dispatchedByTriggers could not see.
	// =========================================================================================

	private static final String ACE_ENTRY = "if you don't remove 5 Fire cards from your Break Zone from the "
			+ "game, put Ace into the Break Zone.";

	/** P2 fields {@code ace} over {@code fireCards} Fire Forwards and one Water in the Break Zone, and resolves his entry. */
	private static MainWindow aceEnters(CardData ace, int fireCards) {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, ace);
		List<CardData> bz = new ArrayList<>();
		for (int i = 0; i < fireCards; i++) bz.add(makeForward("Ember " + i, "Fire", 2, 5000));
		bz.add(makeForward("Tide", "Water", 2, 5000));
		for (CardData c : bz) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
		ActionResolver.parse(ACE_ENTRY, ace).accept(mw.buildGameContext(false));
		return mw;
	}

	@Test
	void aceStaysWhenFiveFireCardsAreRemoved() {
		CardData ace = makeForward("Ace", "Fire", 1, 9000);
		MainWindow mw = aceEnters(ace, 5);

		assertTrue(mw.p2ForwardCards.contains(ace), "the AI pays to keep him");
		assertEquals(List.of("Tide"), mw.gameState.getP2BreakZone().stream().map(CardData::name).toList(),
				"exactly the five Fire cards went");
		assertEquals(5, mw.gameState.getP2PermanentRfp().size());
	}

	@Test
	void aceGoesToTheBreakZoneWhenFourFireCardsCannotPay() {
		CardData ace = makeForward("Ace", "Fire", 1, 9000);
		MainWindow mw = aceEnters(ace, 4);

		assertFalse(mw.p2ForwardCards.contains(ace));
		assertTrue(mw.gameState.getP2BreakZone().contains(ace));
		assertTrue(mw.gameState.getP2PermanentRfp().isEmpty(), "nothing is taken toward a price that cannot be met");
	}

	private static final String KUJA_DULL = "choose 1 Forward. You may pay 《1》. If you do so, dull it.";

	/** P2's Kuja resolves his dull against a lone P1 Forward, holding {@code hand}. */
	private static MainWindow kujaResolves(CardData foe, CardData... hand) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, foe);
		mw.gameState.getP2Hand().clear();
		for (CardData c : hand) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
		ActionResolver.parse(KUJA_DULL, makeForward("Kuja", "Ice", 3, 7000)).accept(mw.buildGameContext(false));
		return mw;
	}

	@Test
	void kujaDullsTheChosenForwardWhenHePays() {
		CardData spare = makeForward("Spare", "Ice", 2, 5000);
		MainWindow mw = kujaResolves(makeForward("Foe", "Fire", 3, 7000), spare);

		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
		assertTrue(mw.gameState.getP2BreakZone().contains(spare), "the 《1》 was paid");
	}

	@Test
	void kujaDoesNotDullWithoutPaying() {
		MainWindow mw = kujaResolves(makeForward("Foe", "Fire", 3, 7000));

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(0), "no CP, so no dull");
	}

	private static final String VAAN_ATTACK = "remove 3 Category MBM Characters in your Break Zone from the game. "
			+ "When you do so, activate Vaan and Vaan gains \"Vaan can attack twice in the same turn.\" until "
			+ "the end of the turn.";

	/** P2's dull {@code vaan} resolves his attack trigger over {@code mbmCards} Category MBM Characters. */
	private static MainWindow vaanAttacks(CardData vaan, int mbmCards) {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, vaan);
		mw.p2ForwardStates.set(0, CardState.DULL);
		for (int i = 0; i < mbmCards; i++) {
			CardData c = makeCategoryForward("Moogle " + i, "Water", "MBM");
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
		ActionResolver.parse(VAAN_ATTACK, vaan).accept(mw.buildGameContext(false));
		resolveStack(mw);
		return mw;
	}

	@Test
	void vaanRemovesThreeToActivateAndAttackAgain() {
		CardData vaan = makeForward("Vaan", "Water", 4, 8000);
		MainWindow mw = vaanAttacks(vaan, 3);

		assertEquals(3, mw.gameState.getP2PermanentRfp().size());
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		assertEquals(Integer.valueOf(2), mw.grantedMaxAttacks.get(vaan));
	}

	@Test
	void vaanGetsNothingFromARemovalShortOfThree() {
		CardData vaan = makeForward("Vaan", "Water", 4, 8000);
		MainWindow mw = vaanAttacks(vaan, 2);

		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "two is not the three the payoff is bought with");
		assertNull(mw.grantedMaxAttacks.get(vaan));
		assertTrue(mw.gameState.getP2PermanentRfp().isEmpty(), "and neither card is spent on a price it cannot meet");
		assertEquals(2, mw.gameState.getP2BreakZone().size());
	}

	/** P2's context over a Break Zone holding {@code cards}. */
	private static GameContext p2WithBreakZone(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
		return mw.buildGameContext(false);
	}

	@Test
	void aRemovalPriceIsUnpayableWhenTheBreakZoneIsShort() {
		String vaan = VAAN_ATTACK;
		GameContext two = p2WithBreakZone(new MainWindow(),
				makeCategoryForward("M1", "Water", "MBM"), makeCategoryForward("M2", "Water", "MBM"),
				makeCategoryForward("Other", "Water", "XII"));
		assertTrue(ActionResolver.whenYouDoSoPriceUnpayable(vaan, two), "two MBM Characters cannot pay 3");

		GameContext three = p2WithBreakZone(new MainWindow(), makeCategoryForward("M1", "Water", "MBM"),
				makeCategoryForward("M2", "Water", "MBM"), makeCategoryForward("M3", "Water", "MBM"));
		assertFalse(ActionResolver.whenYouDoSoPriceUnpayable(vaan, three));
	}

	@Test
	void anAndOrRemovalPriceCountsBothPoolsOnce() {
		// 29-005L Cloud's price: 3 from Fire cards and/or Category VII cards, one pool.
		String cloud = "remove 3 Fire cards in your Break Zone and/or Category VII cards in your Break Zone "
				+ "from the game. When you do so, draw 1 card.";
		CardData both = makeCategoryForward("Both", "Fire", "VII");
		GameContext mixed = p2WithBreakZone(new MainWindow(), makeForward("Ember", "Fire", 2, 5000), both,
				makeCategoryForward("Seven", "Ice", "VII"));
		assertFalse(ActionResolver.whenYouDoSoPriceUnpayable(cloud, mixed), "one of each, and a card that is both");

		GameContext short2 = p2WithBreakZone(new MainWindow(), makeForward("Ember", "Fire", 2, 5000),
				makeCategoryForward("Both", "Fire", "VII"));
		assertTrue(ActionResolver.whenYouDoSoPriceUnpayable(cloud, short2), "a card answering both counts once");
	}

	@Test
	void aRemovalPriceHonoursItsSelectionRider() {
		// 28-063H Kirin: "4 Forwards of cost 4, each of a different Element".
		String kirin = "remove 4 Forwards of cost 4, each of a different Element in your Break Zone from the "
				+ "game. When you do so, draw 1 card.";
		GameContext repeat = p2WithBreakZone(new MainWindow(), makeForward("A", "Fire", 4, 7000),
				makeForward("B", "Fire", 4, 7000), makeForward("C", "Ice", 4, 7000), makeForward("D", "Wind", 4, 7000));
		assertTrue(ActionResolver.whenYouDoSoPriceUnpayable(kirin, repeat), "four Forwards, three Elements");

		GameContext distinct = p2WithBreakZone(new MainWindow(), makeForward("A", "Fire", 4, 7000),
				makeForward("B", "Earth", 4, 7000), makeForward("C", "Ice", 4, 7000), makeForward("D", "Wind", 4, 7000));
		assertFalse(ActionResolver.whenYouDoSoPriceUnpayable(kirin, distinct));
	}

	@Test
	void anUnpayableRemovalIsNotOfferedAndGoesNowhere() {
		MainWindow mw = new MainWindow();
		CardData vaan = makeForwardWithText("Vaan", "Water", 4, 8000, "When Vaan attacks, you may " + VAAN_ATTACK);
		placeP2Forward(mw, vaan);
		p2WithBreakZone(mw, makeCategoryForward("M1", "Water", "MBM"));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(vaan, false);

		assertTrue(mw.gameState.getStack().isEmpty(), "the AI is not handed an offer it cannot pay");
		assertEquals(1, mw.gameState.getP2BreakZone().size());
	}

	@Test
	void aPayableRemovalIsOfferedAndTaken() {
		MainWindow mw = new MainWindow();
		CardData vaan = makeForwardWithText("Vaan", "Water", 4, 8000, "When Vaan attacks, you may " + VAAN_ATTACK);
		placeP2Forward(mw, vaan);
		p2WithBreakZone(mw, makeCategoryForward("M1", "Water", "MBM"), makeCategoryForward("M2", "Water", "MBM"),
				makeCategoryForward("M3", "Water", "MBM"));

		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(vaan, false);

		assertEquals(1, mw.gameState.getStack().size(), "three MBM Characters pay, so the AI takes it");
	}

	@Test
	void theActivateAndGainsCompoundNeedsBothHalvesToRead() {
		CardData vaan = makeForward("Vaan", "Water", 4, 8000);
		assertNotNull(ActionResolver.parse("activate Vaan and Vaan gains \"Vaan can attack twice in the same "
				+ "turn.\" until the end of the turn.", vaan));
		assertNull(ActionResolver.parse("activate Vaan and Vaan gains \"Vaan frobnicates.\" until the end of "
				+ "the turn.", vaan), "an unread grant declines the activation with it");
	}

	@Test
	void lichBreaksTheForwardHeDamages() {
		MainWindow mw = new MainWindow();
		CardData lich = makeForwardWithText("Lich", "Earth", 5, 9000, LICH_17_082R);
		CardData foe  = makeForward("Foe", "Fire", 3, 7000);
		placeP2Forward(mw, lich);
		placeP1Forward(mw, foe);

		assertTrue(mw.fireBreaktouchForDamage(lich, false, true, ForwardTarget.CardZone.FORWARD, 0, 1000));
		assertFalse(mw.p1ForwardCards.contains(foe));
		assertTrue(mw.gameState.getP1BreakZone().contains(foe));
	}

	@Test
	void theReportCreditsTheTriggerLayersOwnDispatchers() {
		String[][] cards = {
			{ "Grenade", "Monster", "When a Forward of your opponent with 8000 power or less enters the field, "
					+ "put Grenade into the Break Zone. If you do so, deal it 8000 damage." },
			{ "Hill Gigas", "Monster", "When a Character opponent controls uses an action ability, put Hill Gigas "
					+ "into the Break Zone. If you do so, cancel its effect and break that Character." },
			{ "Gogo", "Forward", "When a Forward or Monster you control uses an action ability, Gogo uses the "
					+ "same action ability without paying the cost. This effect will trigger only once per turn." },
			{ "Behemoth K", "Forward", "When Behemoth K is chosen by a Forward's ability, break that Forward." },
			{ "Zeid", "Forward", "When Zeid is dealt damage by a Character, that Character's controller discards "
					+ "1 card from his/her hand." },
			{ "Mira", "Forward", "When an opponent's Forward enters the field, you may pay 《1》 and discard 1 "
					+ "Monster. When you do so, break that Forward." },
		};
		for (String[] c : cards) {
			CardData card = makeTextCard(c[0], "Fire", c[1], 2, c[1].equals("Forward") ? 7000 : 0, null, c[2]);
			assertEquals(1, card.autoAbilities().size(), c[0]);
			assertTrue(AutoAbilityTriggers.dispatchedByTriggers(card.autoAbilities().get(0), card), c[0]);
		}
	}

	@Test
	void theReportDoesNotCreditAnArrivalPayoffWithNoArrival() {
		// "deal it" means the arriving Forward only behind an enters-field trigger; behind an attack
		// there is no such card, and the handler declines.
		CardData card = makeTextCard("Bomb", "Fire", "Forward", 2, 5000, null, "When Bomb attacks, put Bomb "
				+ "into the Break Zone. If you do so, deal it 8000 damage.");
		assertFalse(AutoAbilityTriggers.dispatchedByTriggers(card.autoAbilities().get(0), card));
	}

    // =========================================================================================

	// =========================================================================================
	// Samurai 17-009C and its cycle — "If it is a <Element> Forward of cost 3 or less, play it onto
	// the field instead."
	//
	// The rider tests the card the ability just chose, and runs through the add-to-hand branch
	// that 24-085C Mid already uses — but only once parseRevealCondition can read the condition.
	// It could not read an Element with a cost bound, nor 12-096H's "also a Forward", so the
	// sentence fell through to a standalone parse, where tryParsePlaySourceOntoField took "play it
	// onto the field" as the source: every use played Samurai itself out of the Break Zone, and the
	// chosen card went to hand as well. That parser now declines an "it" under test or replaced.
	// =========================================================================================

	private static final String SAMURAI_17_009C =
			"Choose 1 Job Standard Unit Forward in your Break Zone. Add it to your hand. "
			+ "If it is a Fire Forward of cost 3 or less, play it onto the field instead.";

	private static GameContext samuraiRiderMock(ForwardTarget chosen, CardData inBreakZone) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));
		when(ctx.p1BreakZoneCard(0)).thenReturn(inBreakZone);
		return ctx;
	}

	@Test
	void samuraiPlaysTheChosenFireForwardOfCostThreeOrLess() {
		ForwardTarget chosen = fwd(true, 0);
		GameContext ctx = samuraiRiderMock(chosen, makeForward("Soldier", "Fire", 3, 7000));

		ActionResolver.parse(SAMURAI_17_009C, makeForward("Samurai", "Fire", 2, 5000)).accept(ctx);

		verify(ctx).playTargetOntoField(chosen);
		verify(ctx, never()).addTargetToHand(any());
		verify(ctx, never()).returnSourceFromBreakZoneToField(any(), anyBoolean());
	}

	@Test
	void samuraiAddsAnythingOutsideTheConditionToHand() {
		for (CardData card : List.of(
				makeForward("Soldier", "Fire", 4, 7000),     // cost too high
				makeForward("Soldier", "Ice", 3, 7000))) {   // wrong Element
			ForwardTarget chosen = fwd(true, 0);
			GameContext ctx = samuraiRiderMock(chosen, card);

			ActionResolver.parse(SAMURAI_17_009C, makeForward("Samurai", "Fire", 2, 5000)).accept(ctx);

			verify(ctx).addTargetToHand(chosen);
			verify(ctx, never()).playTargetOntoField(any());
			verify(ctx, never()).returnSourceFromBreakZoneToField(any(), anyBoolean());
		}
	}

	@Test
	void theMonsterThatIsAlsoAForwardIsPlayed() {
		// 12-096H: "choose 1 Monster of cost 2 or less … If it is also a Forward, play it onto the
		// field instead."
		String text = "choose 1 Monster of cost 2 or less in your Break Zone. Add it to your hand. "
				+ "If it is also a Forward, play it onto the field instead.";
		CardData source = makeForward("Seifer", "Fire", 3, 7000);

		ForwardTarget chosen = fwd(true, 0);
		GameContext played = samuraiRiderMock(chosen, makeTextCard("Gigas", "Fire", "Forward", 2, 5000, null, ""));
		ActionResolver.parse(text, source).accept(played);
		verify(played).playTargetOntoField(chosen);

		GameContext added = samuraiRiderMock(chosen, makeTextCard("Bomb", "Fire", "Monster", 2, 0, null, ""));
		ActionResolver.parse(text, source).accept(added);
		verify(added).addTargetToHand(chosen);
		verify(added, never()).playTargetOntoField(any());
	}

	@Test
	void aTestedOrReplacedItIsNeverTheSource() {
		CardData samurai = makeForward("Samurai", "Fire", 2, 5000);
		assertNull(ActionResolverPlay.tryParsePlaySourceOntoField(
				"If it is a Fire Forward of cost 3 or less, play it onto the field instead.", samurai));
		assertNotNull(ActionResolverPlay.tryParsePlaySourceOntoField("Play it onto the field.", samurai),
				"a bare self-play still names the source");
	}

	@Test
	void theSamuraiRiderIsDescribedAsTheAddedCardsBranch() {
		assertEquals("ChooseCharacter / AddToHand + IfAddedCard(PlayOntoField)",
				ActionResolver.fullDescription(SAMURAI_17_009C, makeForward("Samurai", "Fire", 2, 5000)));
	}

	// =========================================================================================
	// Summon-in-the-Break-Zone choices that ChooseCharacter used to claim first
	//
	// Three dedicated parsers sat ~1,100 lines below tryParseChooseCharacter in dispatch(), which
	// finds their opening "Choose … Summon in your Break Zone" with find() and ran it with the rest
	// unread: 3-126H chose four Summons and logged "followup not yet implemented"; 22-066C chose one
	// and neither made it castable nor reduced its cost. 23-011L happened to resolve correctly
	// through the choose chain and now resolves through its own parser to the same calls.
	// =========================================================================================

	@Test
	void chooseFourSummonsAddsOneAndRemovesTheRest() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Choose 4 Summons in your Break Zone. Add 1 of them to your hand, "
				+ "and remove the rest from the game.", null).accept(ctx);
		verify(ctx).chooseSummonsFromBzPickOneToHandRestRfg(4);
		assertEquals("ChooseNSummonsBzPickOneHandRestRfg", ActionResolver.matchedPatternName(
				"Choose 4 Summons in your Break Zone. Add 1 of them to your hand, "
				+ "and remove the rest from the game.", null));
	}

	@Test
	void theChosenEarthSummonBecomesCastableAtThreeLess() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("Choose 1 Earth Summon in your Break Zone. You can cast it at any time "
				+ "you could normally cast it this turn. The cost required to cast it is reduced by 3.",
				null).accept(ctx);
		verify(ctx).chooseSummonInBzMakeCastable("Earth", 3);
	}

	@Test
	void theSummonAddedToHandStillDiscountsTheNextSummon() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("choose 1 Summon in your Break Zone. Add it to your hand. During this "
				+ "turn, the cost required to cast your next Summon is reduced by 2 (it cannot become 0).",
				null).accept(ctx);
		verify(ctx).chooseSummonFromOwnBzToHand();
		verify(ctx).applyNextCastCostReduction(any());
	}

	// =========================================================================================
	// Princess Sarah 21-048L — "Choose 1 Forward. Until the end of the turn, it gains "This Forward
	// cannot be chosen by EX Bursts.""
	//
	// ChooseCharacter read the opening choose and logged the grant as "followup not yet
	// implemented"; tryParseChooseForwardsGainAbilityEot, the parser for quoted grants, declined on
	// the trailing use restriction — and would only have granted an action ability anyway. Now the
	// one-Forward form of Wol's EX Burst shield.
	// =========================================================================================

	private static final String SARAH_21_048L =
			"Choose 1 Forward. Until the end of the turn, it gains \"This Forward cannot be chosen by "
			+ "EX Bursts.\" You can only use this ability during your Main Phase and only once per turn.";

	@Test
	void sarahShieldsTheChosenForwardFromExBursts() {
		ForwardTarget chosen = fwd(true, 0);
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen));

		ActionResolver.parse(SARAH_21_048L, makeForward("Princess Sarah", "Light", 3, 0)).accept(ctx);

		verify(ctx).shieldCannotBeChosenByExBurst(chosen);
		assertEquals("ChooseForwardCannotBeChosenByExBurstsEot",
				ActionResolver.matchedPatternName(SARAH_21_048L, null));
	}

	@Test
	void anExBurstCannotChooseTheShieldedForwardButACastStillCan() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Mine", "Earth", 3, 7000));
		mw.buildGameContext(true, false).shieldCannotBeChosenByExBurst(fwd(true, 0));

		assertFalse(aChooseFindsAForward(mw, true), "the only Forward is out of an EX Burst's reach");
		assertTrue(aChooseFindsAForward(mw, false), "an ordinary choose is untouched");

		mw.cannotBeChosenByExBurstThisTurn.clear();
		assertTrue(aChooseFindsAForward(mw, true), "\"until the end of the turn\" is the set's lifetime");
	}

	@Test
	void sarahsShieldCoversOnlyTheForwardShePicked() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Mine", "Earth", 3, 7000));
		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		mw.buildGameContext(true, false).shieldCannotBeChosenByExBurst(fwd(true, 0));

		assertTrue(aChooseFindsAForward(mw, true), "the other Forward is still choosable");
	}

	// =========================================================================================
	// "You may pay 《Fire》《Fire》《Fire》. When you do so, …" as a SelectFollowingActions option
	//
	// Each chosen option is resolved with parse(), and a payment run of one Element repeated (or
	// with generic CP on top) did not parse: tryParseMayPayCostThenEffect declines those runs,
	// because it is also handed auto abilities whose payment the trigger layer charges. Picking
	// the option logged "unrecognized" and did nothing — 10-131S Ace, 17-076H, 17-097H, 9-053R,
	// and 27-035R, whose option also carries a leading control condition that the "When you do
	// so" veto rejected. tryParseYouMayPayElementRunThenEffect takes only sentences that literally
	// say "You may", and only the runs the other parser declines.
	// =========================================================================================


	@Test
	void acesPaidOptionOffersThreeFireWhenPicked() {
		String paid = "You may pay 《Fire》《Fire》《Fire》. When you do so, choose 1 Forward opponent controls. "
				+ "Deal it 9000 damage.";
		CardData ace = makeTextCard("Ace", "Fire", "Backup", 2, 0, null, "");
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		when(ctx.chooseActions(any(), any(), anyInt(), anyBoolean())).thenReturn(List.of(paid));

		ActionResolver.parse(ACE_10_131S, ace).accept(ctx);

		verify(ctx).mayPayElementCpToEffect(eq("Fire"), eq(3), any());
		verify(ctx, never()).logEntry(startsWith("Select actions — unrecognized"));
	}

	@Test
	void anElementRunWithGenericCpOnTopChargesBoth() {
		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse("You may pay 《Earth》《Earth》《2》. When you do so, break all Forwards.", null)
				.accept(ctx);
		verify(ctx).mayPayElementAndGenericCpToEffect(eq("Earth"), eq(2), eq(2), any());
	}

	@Test
	void aSingleElementCostStaysWithTheExistingParser() {
		assertEquals("MayPayCostThenEffect", ActionResolver.matchedPatternName(
				"You may pay 《Lightning》. When you do so, choose 1 Forward of cost 2 or less. Break it.", null));
	}

	@Test
	void aLiftedAutoAbilityPaymentIsNotClaimed() {
		// The trigger layer charges these itself; without the literal "You may" this parser stays out.
		assertNull(ActionResolverCost.tryParseYouMayPayElementRunThenEffect(
				"pay 《Fire》《Fire》. When you do so, choose 1 Forward. Deal it 7000 damage.", null, 0));
	}

	@Test
	void lagunasOptionIsGatedOnTheControlConditionAsAWhole() {
		String option = "If you control a Card Name Laguna, you may pay 《Ice》《1》. When you do so, "
				+ "search for 1 Card Name Squall and play it onto the field.";
		CardData source = makeTextCard("Kiros", "Ice", "Forward", 3, 7000, null, "");

		GameContext without = mock(GameContext.class);
		when(without.controlConditionMet(any())).thenReturn(false);
		ActionResolver.parse(option, source).accept(without);
		verify(without, never()).mayPayElementAndGenericCpToEffect(any(), anyInt(), anyInt(), any());

		GameContext with = mock(GameContext.class);
		when(with.controlConditionMet(any())).thenReturn(true);
		ActionResolver.parse(option, source).accept(with);
		verify(with).mayPayElementAndGenericCpToEffect(eq("Ice"), eq(1), eq(1), any());
	}

	// =========================================================================================
	// "select up to N Backups. Activate them." — 11-102C Libertus's Nyx rider. The sentence did
	// not parse, so it logged "not yet implemented" at resolution while its description read
	// "IfAddedCard(Activate)". 3-061R Diablos's control-gated half is in SummonBehaviorTest.
	// =========================================================================================

	private static List<ForwardTarget> anyBackupSelection(GameContext ctx) {
		return ctx.selectCharacters(anyInt(), anyBoolean(), anyBoolean(), anyBoolean(), any(), any(),
				anyInt(), any(), anyInt(), any(), anyBoolean(), eq(true), anyBoolean(),
				any(), any(), any(), any(), anyBoolean(), any(), anyBoolean());
	}

	@Test
	void nyxAddedToHandActivatesUpToTwoBackups() {
		String text = "choose 1 Category XV Character in your Break Zone. Add it to your hand. "
				+ "If it is Card Name Nyx, select up to 2 Backups. Activate them.";
		ForwardTarget chosen = fwd(true, 0);
		ForwardTarget backup = new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP);
		GameContext ctx = mock(GameContext.class);
		// Preloaded for the choice only; the rider's selection goes to the picker.
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(chosen), (List<ForwardTarget>) null);
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeTextCard("Nyx", "Lightning", "Forward", 4, 8000, null, ""));
		when(anyBackupSelection(ctx)).thenReturn(List.of(backup));

		ActionResolver.parse(text, makeTextCard("Regis", "Light", "Forward", 5, 9000, null, "")).accept(ctx);

		verify(ctx).addTargetToHand(chosen);
		verify(ctx).activateTarget(backup);
	}

	@Test
	void anyOtherCardAddedToHandActivatesNothing() {
		String text = "choose 1 Category XV Character in your Break Zone. Add it to your hand. "
				+ "If it is Card Name Nyx, select up to 2 Backups. Activate them.";
		GameContext ctx = mock(GameContext.class);
		when(ctx.consumePreloadedTargets()).thenReturn(List.of(fwd(true, 0)));
		when(ctx.p1BreakZoneCard(0)).thenReturn(makeTextCard("Noctis", "Lightning", "Forward", 4, 8000, null, ""));

		ActionResolver.parse(text, makeTextCard("Regis", "Light", "Forward", 5, 9000, null, "")).accept(ctx);

		verify(ctx, never()).activateTarget(any());
	}

	// =========================================================================================
	// Ursula 21-061H — "《C》: During this turn, the Forwards you control cannot be chosen by EX
	// Bursts."
	//
	// Resolved as shieldAllOwnForwardsCannotBeChosen(true, false), the Summon shield: it kept the
	// opponent's ordinarily cast Summons off Ursula's side as well, and let every Character's EX
	// Burst through. Now the one-side form of Wol's EX Burst ban.
	// =========================================================================================

	private static final String URSULA_21_061H =
			"During this turn, the Forwards you control cannot be chosen by EX Bursts.";

	private static void resolveUrsulaAsP1(MainWindow mw) {
		ActionResolver.parse(URSULA_21_061H, makeForward("Ursula", "Earth", 4, 8000))
				.accept(mw.buildGameContext(true, false));
	}

	@Test
	void ursulasForwardsAreOutOfAnExBurstsReach() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Mine", "Earth", 3, 7000));
		assertTrue(aChooseFindsAForward(mw, true), "an EX Burst finds it to begin with");

		resolveUrsulaAsP1(mw);

		assertFalse(aChooseFindsAForward(mw, true));
	}

	@Test
	void ursulaDoesNotStopAnOrdinaryCast() {
		// The old reading's over-reach: it was the Summon shield.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Mine", "Earth", 3, 7000));
		resolveUrsulaAsP1(mw);

		assertTrue(aChooseFindsAForward(mw, false));
	}

	@Test
	void ursulaCoversOnlyHerOwnSideAndLaterArrivals() {
		MainWindow mw = new MainWindow();
		resolveUrsulaAsP1(mw);
		placeP1Forward(mw, makeForward("Latecomer", "Earth", 3, 7000));
		assertFalse(aChooseFindsAForward(mw, true), "a Forward arriving afterwards is hers too");

		placeP2Forward(mw, makeForward("Theirs", "Fire", 3, 7000));
		assertTrue(aChooseFindsAForward(mw, true), "the opponent's Forwards are not covered");
		assertTrue(mw.p1Turn.forwardsCannotBeChosenByExBurstThisTurn);
		assertFalse(mw.p2Turn.forwardsCannotBeChosenByExBurstThisTurn);
	}

	// =========================================================================================
	// Recurring phase triggers read by CardData, not by the field-ability parsers
	//
	// "At the end of each player's turn, …", "At the beginning of your opponent's Main Phase 1, …"
	// and their siblings are lifted by CardData.parseAutoAbilities into phase-triggered auto
	// abilities, whose inner effect then goes through parse() like any other. Seven parsers that read
	// the whole sentence, trigger included, for a fireField… dispatcher that no longer exists were
	// deleted as dead; Auron 20-002H is pinned here because its gated draw had no test on the path
	// that replaced them.
	// =========================================================================================

	private static final String AURON_20_002H_END_OF_TURN =
			"At the end of each player's turn, if Auron has received 4000 damage or more, draw 1 card.";

	private static GameContext auronOnTheFieldWithDamage(CardData auron, int damage) {
		GameContext ctx = mock(GameContext.class);
		when(ctx.isP1()).thenReturn(true);
		when(ctx.fieldSlotOf(auron)).thenReturn(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
		when(ctx.p1ForwardCurrentDamage(0)).thenReturn(damage);
		return ctx;
	}

	@Test
	void auronsEndOfTurnDrawIsLiftedIntoAnEachPlayersTurnTrigger() {
		List<AutoAbility> autos = CardData.parseAutoAbilities(AURON_20_002H_END_OF_TURN);
		assertEquals(1, autos.size());
		assertEquals("end of each player's turn", autos.get(0).trigger());
	}

	@Test
	void auronDrawsOnlyWithFourThousandDamageOrMore() {
		CardData auron = makeForward("Auron", "Fire", 5, 9000);
		String effect = CardData.parseAutoAbilities(AURON_20_002H_END_OF_TURN).get(0).effectText();

		GameContext hurt = auronOnTheFieldWithDamage(auron, 4000);
		ActionResolver.parse(effect, auron).accept(hurt);
		verify(hurt).drawCards(1);

		GameContext scratched = auronOnTheFieldWithDamage(auron, 3000);
		ActionResolver.parse(effect, auron).accept(scratched);
		verify(scratched, never()).drawCards(anyInt());
	}

	// =========================================================================================
	// Discarding one card from hand
	//
	// MainWindow.playerBreakFromHand — costs, the hand limit, and every "discard N" effect — files
	// the card through addToBreakZone, so "If a card is put into your Break Zone in any situation,
	// remove it from the game instead" (Ace) applies to it as it does to the whole-hand discard.
	// And a Summon counts as "your Summons or abilities" for the opponent-discard watchers (the
	// set-7 Gremlin family), not only an ability.
	// =========================================================================================

	private static final String BZ_TO_RFG_ANY_SITUATION =
			"If a card is put into your Break Zone in any situation, remove it from the game instead.";

	@Test
	void aSingleDiscardHonoursTheAnySituationReplacement() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForwardWithText("Ace", "Fire", 3, 7000, BZ_TO_RFG_ANY_SITUATION));
		CardData discarded = makeForward("Discarded", "Ice", 2, 5000);

		p2DiscardsDuring(mw, discarded, null, false);

		assertFalse(mw.gameState.getP2Hand().contains(discarded));
		assertFalse(mw.gameState.getP2BreakZone().contains(discarded), "it used to land in the Break Zone");
		assertTrue(mw.gameState.getP2PermanentRfp().stream().anyMatch(c -> c == discarded));
	}

	@Test
	void aSingleDiscardWithoutAReplacementStillGoesToTheBreakZone() {
		MainWindow mw = new MainWindow();
		CardData discarded = makeForward("Discarded", "Ice", 2, 5000);

		p2DiscardsDuring(mw, discarded, null, false);

		assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c == discarded));
		assertTrue(mw.gameState.getP2PermanentRfp().isEmpty());
	}

	@Test
	void anOpposingSummonFiresTheOpponentDiscardsWatcher() {
		MainWindow mw = new MainWindow();
		CardData watcher = makeForwardWithText("Gremlin", "Fire", 3, 7000,
				"When your opponent discards a card from their hand due to your Summons or abilities, draw 1 card.");
		placeP2Forward(mw, watcher);
		CardData discarded = makeForward("Discarded", "Ice", 2, 5000);
		mw.gameState.getIdentity().put(discarded, true);
		mw.gameState.getP1Hand().add(discarded);

		mw.currentSummonSource = makeSummon("Shiva", "Ice", 2, "");
		mw.currentSummonSourceIsP1 = false;
		try {
			mw.playerBreakFromHand(true, mw.gameState.getP1Hand().indexOf(discarded));
		} finally {
			mw.currentSummonSource = null;
		}

		assertEquals(List.of(watcher), triggerSources(mw));
	}

	// =========================================================================================
	// Animated arrivals: a card slides or bursts onto the field before its enter-the-field
	// triggers fire (FieldEntryAnimator). What the placement set up must still reach them.
	// =========================================================================================

	@Test
	void aSuppressedArrivalStaysSilentWhileAnotherCardEntersDuringItsAnimation() throws Exception {
		MainWindow mw = new MainWindow();
		CardData quiet = makeForwardWithText("Quiet", "Fire", 3, 7000, "When Quiet enters the field, draw 1 card.");
		CardData loud  = makeForwardWithText("Loud",  "Fire", 3, 7000, "When Loud enters the field, draw 1 card.");
		mw.gameState.getIdentity().put(quiet, false);

		// "Its auto-ability will not trigger" for Quiet, which is still sliding in when Loud arrives.
		//
		// Both placements run in one EDT task, as they would in the game. The animator queues its
		// play step with invokeLater, so inside this task it cannot have run yet — Quiet is
		// guaranteed to be mid-arrival when Loud lands. Driven from the test thread instead, the
		// play step could run on the EDT between (or during) the two placements: Quiet's held
		// trigger briefly sets the suppression count while it runs, which could silence Loud, and
		// the animator's in-flight count was written from two threads with nothing ordering them.
		List<List<CardData>> seen = new ArrayList<>();
		SwingUtilities.invokeAndWait(() -> {
			mw.suppressAutoAbilityForNextCards = 1;
			mw.fieldEntryAnimator.placeWithAnim(quiet, false, FieldEntryAnimator.Style.FROM_HAND, null,
					() -> mw.placeP2CardInForwardZone(quiet));
			placeP2Forward(mw, loud);
			seen.add(triggerSources(mw));
		});
		assertEquals(List.of(loud), seen.get(0), "Loud is not the arrival the suppression was for");

		SwingUtilities.invokeAndWait(() -> { });   // the animation finishes; Quiet's held triggers run

		assertEquals(List.of(loud), triggerSources(mw), "Quiet arrived silent");
		assertFalse(mw.fieldEntryAnimator.isBusy());
		assertEquals(0, mw.suppressAutoAbilityForNextCards);
	}

	@Test
	void aPlayFromHandIsPlacedOutrightWhenTheWindowIsNotOnScreen() {
		MainWindow mw = new MainWindow();
		CardData card = makeForwardWithText("Arrival", "Fire", 3, 7000, "When Arrival enters the field, draw 1 card.");
		mw.gameState.getIdentity().put(card, false);

		mw.placeFromHandWithAnim(card, false, null, () -> mw.placeP2CardInForwardZone(card));

		assertEquals(List.of(card), triggerSources(mw), "no animation to wait for, so the trigger is not held");
		assertFalse(mw.fieldEntryAnimator.isBusy());
	}

	// =========================================================================================
	// Affordability of a multi-Element cost: each Element needs 1 CP from a source of its own. A
	// Fire/Ice discard pays Fire or Ice, not both (CpPaymentUtils.distinctSourcesCover).
	// =========================================================================================

	@Test
	void oneSourceCannotPayTwoElements() {
		assertFalse(CpPaymentUtils.distinctSourcesCover(List.of("Fire", "Ice"), List.of(Set.of("Fire", "Ice"))));
		assertTrue(CpPaymentUtils.distinctSourcesCover(List.of("Fire", "Ice"),
				List.of(Set.of("Fire", "Ice"), Set.of("Ice"))));
		assertTrue(CpPaymentUtils.distinctSourcesCover(List.of(), List.of()), "nothing needed is always met");
	}

	@Test
	void aSourceTakenByAnEarlierElementIsMovedWhenAnotherCanTakeItsPlace() {
		// Fire claims the Fire/Ice source first; Ice can only use that one, so Fire moves to the Fire source.
		assertTrue(CpPaymentUtils.distinctSourcesCover(List.of("Fire", "Ice"),
				List.of(Set.of("Fire", "Ice"), Set.of("Fire"))));
	}

	@Test
	void twoCopiesOfAFireIceForwardCannotPayForEachOther() {
		// Leon 12-113C: Fire/Ice, cost 2. Discarding the other copy makes 2 CP of Fire or of Ice.
		MainWindow mw = new MainWindow();
		mw.gameState.getP1Hand().add(makeForward("Leon", "Fire/Ice", 2, 7000));
		mw.gameState.getP1Hand().add(makeForward("Leon", "Fire/Ice", 2, 7000));

		assertFalse(mw.canAffordCard(mw.gameState.getP1Hand().get(0), 0), "no second source for the other Element");
		assertFalse(mw.canAffordCard(mw.gameState.getP1Hand().get(1), 1));
	}

	@Test
	void aSourceForTheOtherElementMakesTheFireIceForwardAffordable() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1Hand().add(makeForward("Leon", "Fire/Ice", 2, 7000));
		mw.gameState.getP1Hand().add(makeForward("Leon", "Fire/Ice", 2, 7000));
		mw.gameState.getP1Hand().add(makeForward("Ice Card", "Ice", 2, 5000));

		assertTrue(mw.canAffordCard(mw.gameState.getP1Hand().get(0), 0), "Leon pays Fire, the Ice card pays Ice");
	}

	@Test
	void bankedCpOfTheOtherElementMakesTheFireIceForwardAffordable() {
		MainWindow mw = new MainWindow();
		mw.gameState.getP1Hand().add(makeForward("Leon", "Fire/Ice", 2, 7000));
		mw.gameState.getP1Hand().add(makeForward("Leon", "Fire/Ice", 2, 7000));
		mw.gameState.addP1Cp("Ice", 1);

		assertTrue(mw.canAffordCard(mw.gameState.getP1Hand().get(0), 0));
	}

	@Test
	void aFireIceBackupPaysOnlyOneElementOfAFireIceCost() {
		MainWindow mw = new MainWindow();
		CardData backup = makePlainBackup("Rebel Backup", "Fire/Ice", 2);
		mw.p1BackupCards[0] = backup;
		mw.p1BackupStates[0] = CardState.ACTIVE;
		mw.gameState.getP1Hand().add(makeForward("Leon", "Fire/Ice", 2, 7000));
		mw.gameState.getP1Hand().add(makeForward("Fire Card", "Fire", 2, 5000));

		assertTrue(mw.canAffordCard(mw.gameState.getP1Hand().get(0), 0), "the Fire card pays Fire, the Backup Ice");

		mw.gameState.getP1Hand().remove(1);
		assertFalse(mw.canAffordCard(mw.gameState.getP1Hand().get(0), 0),
				"the Backup alone is one source for two Elements");
	}

	@Test
	void anOffElementBackupPaysTheGenericPartOfACost() {
		MainWindow mw = new MainWindow();
		activeP1Backups(mw, "Fire", "Water", "Water");
		mw.gameState.getP1Hand().add(makeForward("Fire Card", "Fire", 3, 7000));

		assertTrue(mw.canAffordCard(mw.gameState.getP1Hand().get(0), 0),
				"1 Fire CP for the Element, 2 Water CP for the rest — the payment dialog accepts this");
	}

	@Test
	void offElementBackupsCannotStandInForTheElementItself() {
		MainWindow mw = new MainWindow();
		activeP1Backups(mw, "Water", "Water", "Water");
		mw.gameState.getP1Hand().add(makeForward("Fire Card", "Fire", 2, 7000));

		assertFalse(mw.canAffordCard(mw.gameState.getP1Hand().get(0), 0), "3 CP, none of it Fire");
	}

	@Test
	void anElementOnlyCastCountsOnlySourcesOfThatElement() {
		// 13-075R Sakura: "You can only pay with Lightning CP to cast Sakura."
		MainWindow mw = new MainWindow();
		CardData sakura = makeForwardWithText("Sakura", "Lightning", 4, 8000,
				"You can only pay with Lightning CP to cast Sakura.");
		assertEquals("Lightning", sakura.castElementOnly());
		activeP1Backups(mw, "Lightning", "Water", "Water");
		mw.gameState.getP1Hand().add(sakura);
		mw.gameState.getP1Hand().add(makeForward("Water Card", "Water", 2, 5000));

		assertFalse(mw.canAffordCard(sakura, 0), "only 1 of the 5 CP on offer is Lightning");

		mw.gameState.getP1Hand().add(makeForward("Lightning Card", "Lightning", 2, 5000));
		activeP1Backups(mw, "Lightning", "Lightning", "Water");
		assertTrue(mw.canAffordCard(sakura, 0), "2 Lightning Backups and a Lightning discard make 4 Lightning CP");
	}

	@Test
	void aBackupOnlyCastCountsNoDiscards() {
		// 20-039R Rude: "You can only pay with CP produced by Backups to cast Rude."
		MainWindow mw = new MainWindow();
		CardData rude = makeForwardWithText("Rude", "Ice", 3, 7000,
				"You can only pay with CP produced by Backups to cast Rude.");
		assertTrue(rude.castBackupCpOnly());
		mw.gameState.getP1Hand().add(rude);
		mw.gameState.getP1Hand().add(makeForward("Ice Card", "Ice", 2, 5000));
		mw.gameState.getP1Hand().add(makeForward("Ice Card", "Ice", 2, 5000));

		assertFalse(mw.canAffordCard(rude, 0), "4 Ice CP in hand, none of it from a Backup");

		activeP1Backups(mw, "Ice", "Wind", "Wind");
		assertTrue(mw.canAffordCard(rude, 0), "three Backups, one of them Ice");
	}

	private static final String FIRION_24_083H_RESTRICTION =
			"You can only pay with CP produced by Lightning Backups to cast Firion.";

	@Test
	void theCastPaymentRestrictionsReadEveryPrintedWording() {
		CardData firion = makeForwardWithText("Firion", "Lightning", 2, 7000, FIRION_24_083H_RESTRICTION);
		assertEquals("Lightning", firion.cpBackupElement());
		assertTrue(firion.castBackupCpOnly(), "an Element-named Backups-only cast is still Backups-only");

		// 12-060R Graham: the older "play … from your hand onto the field" is the same cast.
		assertEquals("Earth", makeForwardWithText("Graham", "Earth", 3, 7000,
				"You can only pay with CP produced by Earth Backups to play Graham from your hand onto the field.")
				.cpBackupElement());
		assertEquals("", makeForwardWithText("Bahamut", "Fire", 4, 9000,
				"You can only pay with CP produced by Backups to cast Bahamut.").cpBackupElement(),
				"any Backup may pay");
		// 2-007L Emperor Xande.
		assertEquals("Fire", makeForwardWithText("Emperor Xande", "Fire", 5, 9000,
				"You can only pay with Fire CP to play Emperor Xande onto the field.").castElementOnly());

		// 20-077L Tifa restricts an ability's payment, not her cast.
		CardData tifa = makeForwardWithText("Tifa", "Earth", 1, 5000,
				"You can only pay with CP produced by Backups to use this ability.");
		assertNull(tifa.cpBackupElement());
		assertFalse(tifa.castBackupCpOnly());
	}

	@Test
	void anElementBackupsOnlyCastCountsOnlyBackupsOfThatElement() {
		MainWindow mw = new MainWindow();
		CardData firion = makeForwardWithText("Firion", "Lightning", 2, 7000, FIRION_24_083H_RESTRICTION);
		mw.gameState.getP1Hand().add(firion);
		mw.gameState.getP1Hand().add(makeForward("Lightning Card", "Lightning", 2, 5000));
		activeP1Backups(mw, "Lightning", "Water", "Water");

		assertFalse(mw.canAffordCard(firion, 0), "one Lightning Backup; the Water Backups and the discard do not count");

		activeP1Backups(mw, "Lightning", "Lightning", "Water");
		assertTrue(mw.canAffordCard(firion, 0));
	}

	/** Whether P2 would plan a payment of {@code cost} for hand card 0, and which Backups it dulls. */
	private static boolean p2Plans(MainWindow mw, CardData card, int cost, List<Integer> backups, List<Integer> discards) {
		return new ComputerPlayer(mw).p2PlanPayment(card, cost, 0, -1,
				backups, new LinkedHashMap<>(), discards, new LinkedHashMap<>());
	}

	@Test
	void theCpuHonoursAnElementOnlyCast() {
		MainWindow mw = new MainWindow();
		CardData sakura = makeForwardWithText("Sakura", "Lightning", 4, 8000,
				"You can only pay with Lightning CP to cast Sakura.");
		mw.gameState.getP2Hand().add(sakura);
		mw.gameState.getP2Hand().add(makeForward("Water Card", "Water", 2, 5000));
		activeP2Backups(mw, "Lightning", "Water", "Water");

		assertFalse(p2Plans(mw, sakura, 4, new ArrayList<>(), new ArrayList<>()),
				"5 CP on offer, 1 of it Lightning");
	}

	@Test
	void theCpuHonoursABackupsOnlyCast() {
		MainWindow mw = new MainWindow();
		CardData rude = makeForwardWithText("Rude", "Ice", 3, 7000,
				"You can only pay with CP produced by Backups to cast Rude.");
		mw.gameState.getP2Hand().add(rude);
		mw.gameState.getP2Hand().add(makeForward("Ice Card", "Ice", 2, 5000));
		mw.gameState.getP2Hand().add(makeForward("Ice Card", "Ice", 2, 5000));
		activeP2Backups(mw, "Ice");

		List<Integer> discards = new ArrayList<>();
		assertFalse(p2Plans(mw, rude, 3, new ArrayList<>(), discards), "one Backup; the discards may not pay");
		assertTrue(discards.isEmpty());

		activeP2Backups(mw, "Ice", "Wind", "Wind");
		assertTrue(p2Plans(mw, rude, 3, new ArrayList<>(), new ArrayList<>()));
	}

	@Test
	void theCpuHonoursAnElementBackupsOnlyCast() {
		MainWindow mw = new MainWindow();
		CardData firion = makeForwardWithText("Firion", "Lightning", 2, 7000, FIRION_24_083H_RESTRICTION);
		mw.gameState.getP2Hand().add(firion);
		activeP2Backups(mw, "Lightning", "Water");

		assertFalse(p2Plans(mw, firion, 2, new ArrayList<>(), new ArrayList<>()), "the Water Backup may not pay");

		activeP2Backups(mw, "Water", "Lightning", "Lightning");
		List<Integer> backups = new ArrayList<>();
		assertTrue(p2Plans(mw, firion, 2, backups, new ArrayList<>()));
		assertEquals(List.of(1, 2), backups.stream().sorted().toList(), "the two Lightning Backups, not the Water one");
	}

	// =========================================================================================
	// Paying a 《Dull》 cost is becoming dull, whatever row the source is on and whoever pays.
	// MainWindow.abilityCostDull is the one runnable the menu, the CPU and a remote replay use.
	// =========================================================================================

	/** A card of {@code type} that activates itself when it becomes dull, so the trigger shows. */
	private static CardData selfActivatingOnDull(String name, String type) {
		String text = "When " + name + " becomes dull, activate " + name + ".";
		return new CardData(null, name, "Fire", 2, 5000, type, false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				null, null, null, text);
	}

	@Test
	void aBackupDulledForItsOwnCostFiresItsBecomesDullTrigger() {
		MainWindow mw = new MainWindow();
		CardData sage = selfActivatingOnDull("Sage", "Backup");
		assertEquals("becomes dull", sage.autoAbilities().get(0).trigger());
		mw.gameState.getIdentity().put(sage, false);
		mw.p2BackupCards[0]  = sage;
		mw.p2BackupStates[0] = CardState.ACTIVE;

		// The CPU's own activation hands the payment this runnable.
		mw.abilityCostDull(new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP)).run();

		// P2's trigger waits on the Stack for P1's response window rather than resolving at once.
		assertEquals(1, mw.gameState.stackSize(),
				"the trigger fired — Forwards were the only row that did");
		assertEquals("becomes dull", mw.gameState.peekStack().autoAbility().trigger());
		assertSame(sage, mw.gameState.peekStack().source());
	}

	@Test
	void aMonsterDulledForItsOwnCostFiresItsBecomesDullTrigger() {
		MainWindow mw = new MainWindow();
		CardData golem = selfActivatingOnDull("Golem", "Monster");
		mw.gameState.getIdentity().put(golem, true);
		mw.placeCardInMonsterZone(golem);
		assertEquals(CardState.ACTIVE, mw.p1MonsterStates.get(0));

		mw.abilityCostDull(new ForwardTarget(true, 0, ForwardTarget.CardZone.MONSTER)).run();

		assertEquals(CardState.ACTIVE, mw.p1MonsterStates.get(0));
	}

	@Test
	void anAlreadyDullSourceDoesNotBecomeDullAgain() {
		MainWindow mw = new MainWindow();
		CardData sage = selfActivatingOnDull("Sage", "Backup");
		mw.gameState.getIdentity().put(sage, true);
		mw.p1BackupCards[0]  = sage;
		mw.p1BackupStates[0] = CardState.DULL;

		mw.abilityCostDull(new ForwardTarget(true, 0, ForwardTarget.CardZone.BACKUP)).run();

		assertEquals(CardState.DULL, mw.p1BackupStates[0], "no transition, so no trigger");
	}

	// =========================================================================================
	// Seat-routed decisions made as an effect resolves.
	//
	// Each of these used to branch on "is the local player choosing?" and hand every other answer
	// to the AI — right against the built-in opponent, wrong against a remote human, whose client
	// asked them while this one guessed. Each now goes through MainWindow.decide, so the remote
	// seat's answer is read off the wire. The answers delivered here are ones the AI would never
	// give, so a pass proves the wire was read rather than the heuristic agreeing by luck.
	// =========================================================================================


	@Test
	void anOpponentsForcedDiscardIsTheCardTheyChose() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		inP2Hand(mw, makeForward("Cheap", "Fire", 1, 3000));
		CardData dear = inP2Hand(mw, makeForward("Dear", "Fire", 7, 10000));
		// The AI throws away its least valuable card; they kept that and let the dear one go.
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.HAND_CARDS, List.of(1)));

		mw.buildGameContext(true).forceOpponentDiscard(1);

		assertEquals(List.of("Cheap"), forwardNames(mw.gameState.getP2Hand()));
		assertTrue(mw.gameState.getP2BreakZone().contains(dear));
		assertSame(dear, mw.lastDiscardedCard, "the same bookkeeping whichever seat discarded");
	}

	@Test
	void aPaymentTheOpponentOwesIsTheOneTheyMade() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		mw.p2BackupCards[0]  = makePlainBackup("Backup", "Fire", 2);
		mw.p2BackupStates[0] = CardState.ACTIVE;
		inP2Hand(mw, makeForward("Kept", "Fire", 2, 5000));
		CardData spent = inP2Hand(mw, makeForward("Spent", "Fire", 2, 5000));
		// No Backups dulled, hand index 1 discarded. The AI would have dulled the Backup.
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.CP_PAYMENT, List.of(0, 1)));
		boolean[] applied = { false };

		mw.buildGameContext(true).opponentMayPayToPreventAction(1, () -> applied[0] = true);

		assertFalse(applied[0], "they paid, so the effect was prevented");
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
		assertTrue(mw.gameState.getP2BreakZone().contains(spent));
	}

	@Test
	void aPaymentTheOpponentDeclinedLetsTheEffectLand() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		mw.p2BackupCards[0]  = makePlainBackup("Backup", "Fire", 2);
		mw.p2BackupStates[0] = CardState.ACTIVE;
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.CP_PAYMENT, List.of()));
		boolean[] applied = { false };

		mw.buildGameContext(true).opponentMayPayToPreventAction(1, () -> applied[0] = true);

		assertTrue(applied[0]);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "nothing was spent");
	}

	@Test
	void aPaymentShortOfTheCostIsRefusedAndSpendsNothing() {
		MainWindow mw = new MainWindow();
		mw.desyncReported = true;   // the refusal reports a desync; keep its dialog from opening
		RemoteOpponent remote = seatAgainstRemote(mw);
		mw.p2BackupCards[0]  = makePlainBackup("Backup", "Fire", 2);
		mw.p2BackupStates[0] = CardState.ACTIVE;
		mw.p2BackupCards[1]  = makePlainBackup("Other", "Fire", 2);
		mw.p2BackupStates[1] = CardState.ACTIVE;
		// One Backup dulled against a cost of 2.
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.CP_PAYMENT, List.of(1, 0)));
		boolean[] applied = { false };

		mw.buildGameContext(true).opponentMayPayToPreventAction(2, () -> applied[0] = true);

		assertTrue(applied[0], "an answer this client will not act on is no payment");
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "and a half-paid cost is not left behind");
	}

	@Test
	void theCpuPaysWhatItOwesItselfRatherThanAskingThisPlayer() {
		// The payment dialog had no AI half: a cost the CPU owed was put to the local human, over
		// the CPU's Backups and hand. Reaching a dialog here would hang or throw, not pass.
		MainWindow mw = new MainWindow();
		mw.p2BackupCards[0]  = makePlainBackup("Backup", "Fire", 2);
		mw.p2BackupStates[0] = CardState.ACTIVE;
		boolean[] applied = { false };

		mw.buildGameContext(true).opponentMayPayToPreventAction(1, () -> applied[0] = true);

		assertFalse(applied[0]);
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "the CPU paid with its own Backup");
	}

	@Test
	void anOpponentsYouMayIsTheirAnswer() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		// The AI accepts every "you may" of this shape; they declined.
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.MAY, List.of(0)));
		boolean[] ran = { false };

		mw.buildGameContext(false).playerMayDoEffect("draw 1 card", ctx -> ran[0] = true);

		assertFalse(ran[0]);
	}

	@Test
	void anOpponentsPickFromTheirBreakZoneIsReadFromTheWire() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		CardData cheap = makeForward("Cheap", "Fire", 1, 3000);
		CardData dear  = makeForward("Dear", "Fire", 7, 10000);
		for (CardData c : List.of(cheap, dear)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2BreakZone().add(c);
		}
		// Packed from their seat, where their Break Zone is P1's. The AI takes the costliest.
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.OWN_FIELD_CARD,
				List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD).choiceCode())));

		mw.buildGameContext(false).salvageCharacterFromOwnBreakZone(1, true, false, false);

		assertEquals(List.of("Cheap"), forwardNames(mw.gameState.getP2Hand()));
		assertEquals(List.of("Dear"), forwardNames(mw.gameState.getP2BreakZone()));
	}

	@Test
	void anOpponentsNumberIsTheOneTheySent() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		// Positions from min: 2..5, and they picked 3. The AI picks the maximum.
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.OPTION, List.of(1)));

		assertEquals(3, mw.buildGameContext(false).selectNumber(2, 5, "How many?"));
	}

	@Test
	void anOpponentsDamageDivisionIsTheOneTheySent() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		List<CardData> cards = List.of(makeForward("Weak", "Fire", 1, 2000),
				makeForward("Strong", "Fire", 5, 9000));
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.OPTION, List.of(0, 5000)));

		assertEquals(List.of(0, 5000),
				mw.buildGameContext(false).divideDamageAmount(5000, "Divide", cards),
				"the AI breaks the weak one first; they put it all on the strong one");
	}

	@Test
	void theCpuDividesItsOwnDamageRatherThanAskingThisPlayer() {
		MainWindow mw = new MainWindow();
		List<CardData> cards = List.of(makeForward("Strong", "Fire", 5, 9000),
				makeForward("Weak", "Fire", 1, 2000));

		List<Integer> split = mw.buildGameContext(false).divideDamageAmount(5000, "Divide", cards);

		assertEquals(List.of(3000, 2000), split, "enough to break the weak one, the rest on the other");
	}

	/**
	 * Three Forwards on P2's side for 9-113H Famfrit's "each player selects up to 2 (select as many
	 * as possible)", which P2 must answer with exactly two. P1 holds nothing and is not asked.
	 */
	private static MainWindow famfritAgainstRemote(RemoteOpponent[] remoteOut) {
		MainWindow mw = new MainWindow();
		remoteOut[0] = seatAgainstRemote(mw);
		placeP2Forward(mw, makeForward("Cheap", "Water", 2, 5000));
		placeP2Forward(mw, makeForward("Mid", "Water", 3, 7000));
		placeP2Forward(mw, makeForward("Dear", "Water", 6, 10000));
		return mw;
	}

	/** Delivers {@code slots} of their own Forward row as their OWN_FIELD_CARD answer. */
	private static void remoteGaveUp(RemoteOpponent remote, int... slots) {
		List<Integer> codes = new ArrayList<>();
		for (int slot : slots)
			codes.add(new ForwardTarget(true, slot, ForwardTarget.CardZone.FORWARD).choiceCode());
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.OWN_FIELD_CARD, codes));
	}

	@Test
	void anOpponentsExactCountSelectionIsTheOneTheySent() {
		RemoteOpponent[] remote = new RemoteOpponent[1];
		MainWindow mw = famfritAgainstRemote(remote);
		// The AI would give up its two cheapest; they kept the cheapest.
		remoteGaveUp(remote[0], 1, 2);

		mw.buildGameContext(true).eachPlayerSelectUpToNAndBreak(2, true, true);

		assertEquals(List.of("Cheap"), forwardNames(mw.p2ForwardCards));
	}

	@Test
	void anOpponentsExactCountSelectionThatFallsShortIsRefused() {
		RemoteOpponent[] remote = new RemoteOpponent[1];
		MainWindow mw = famfritAgainstRemote(remote);
		mw.desyncReported = true;
		remoteGaveUp(remote[0], 2);

		mw.buildGameContext(true).eachPlayerSelectUpToNAndBreak(2, true, true);

		assertEquals(3, mw.p2ForwardCards.size(),
				"one where the card says two would keep a Forward Famfrit takes");
	}

	@Test
	void anOpponentsSelectionNamingOneCardTwiceIsRefused() {
		RemoteOpponent[] remote = new RemoteOpponent[1];
		MainWindow mw = famfritAgainstRemote(remote);
		mw.desyncReported = true;
		remoteGaveUp(remote[0], 2, 2);

		mw.buildGameContext(true).eachPlayerSelectUpToNAndBreak(2, true, true);

		assertEquals(3, mw.p2ForwardCards.size(), "the right count, but only one card given up");
	}

	@Test
	void aChoiceStillOutstandingWhenTheGameStopsIsNotADesync() {
		RemoteOpponent[] remote = new RemoteOpponent[1];
		MainWindow mw = famfritAgainstRemote(remote);
		remote[0].cancel();

		mw.buildGameContext(true).eachPlayerSelectUpToNAndBreak(2, true, true);

		assertFalse(mw.desyncReported, "the empty answer is the game ending, not the boards disagreeing");
		assertEquals(3, mw.p2ForwardCards.size());
	}

	// =========================================================================================
	// Casts that are not an ordinary cast from hand.
	//
	// A card borrowed out of a Break Zone or a Removed From Game zone ("cast it as though you
	// owned it") sent nothing at all, so the far client never saw it leave or arrive. It now
	// travels as a BORROWED_PLAY. A Summon cast from hand while an effect resolves ("cast 1
	// Summon from your hand, its cost reduced by N") sent a PLAY_CARD into a resolution the far
	// client was running too, where the CPU's branch had already cast its first Summon for free.
	// It now crosses as two answers — which Summon, and the payment — and both clients cast it.
	// =========================================================================================

	/** A Backup of P2's in {@code slot}, active and able to pay. */
	private static void activeP2Backup(MainWindow mw, int slot, String name) {
		CardData b = makePlainBackup(name, "Fire", 2);
		mw.gameState.getIdentity().put(b, false);
		mw.p2BackupCards[slot]  = b;
		mw.p2BackupStates[slot] = CardState.ACTIVE;
	}

	@Test
	void anOpponentsBorrowedCastComesOutOfTheZoneTheyNamed() {
		MainWindow mw = new MainWindow();
		// Borrowed out of this player's Break Zone: their opponent's, from where they sit.
		mw.gameState.getP1BreakZone().add(makeForward("Filler", "Fire", 1, 1000));
		CardData borrowed = makeForward("Borrowed", "Fire", 2, 6000);
		mw.gameState.getIdentity().put(borrowed, true);
		mw.gameState.getP1BreakZone().add(borrowed);
		mw.registerBorrowedPlayable(false, borrowed, PlayableEntry.bzThisTurn(0));
		activeP2Backup(mw, 0, "Payer");
		RemoteOpponent remote = inboundOnly(mw);

		remote.onActionReceived(RemoteOpponent.borrowedPlayAction(borrowed,
				new MainWindow.BorrowedSource(PlayableEntry.SourceZone.BREAK_ZONE, false, 1),
				List.of(), List.of(0), Map.of(), Map.of(), null));

		assertTrue(mw.p2ForwardCards.contains(borrowed), "it arrived on their field");
		assertEquals(List.of("Filler"), forwardNames(mw.gameState.getP1BreakZone()));
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "and their Backup paid for it");
		assertFalse(mw.bzPlayableP2.containsKey(borrowed), "the permission is spent");
	}

	@Test
	void aBorrowedCastThisClientNeverAllowedIsRefused() {
		MainWindow mw = new MainWindow();
		mw.desyncReported = true;   // the refusal reports a desync; keep its dialog from opening
		CardData borrowed = makeForward("Borrowed", "Fire", 2, 6000);
		mw.gameState.getIdentity().put(borrowed, true);
		mw.gameState.getP1BreakZone().add(borrowed);
		activeP2Backup(mw, 0, "Payer");

		inboundOnly(mw).onActionReceived(RemoteOpponent.borrowedPlayAction(borrowed,
				new MainWindow.BorrowedSource(PlayableEntry.SourceZone.BREAK_ZONE, false, 0),
				List.of(), List.of(0), Map.of(), Map.of(), null));

		assertTrue(mw.gameState.getP1BreakZone().contains(borrowed), "nothing moved");
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "and nothing was spent");
	}

	@Test
	void theCpusBorrowedCastSpendsItsOneShotDiscount() {
		// The CPU's copy of the borrowed-cast tail never consumed a cost reduction its cast used;
		// the standard path's always had. Both now finish in the same place.
		MainWindow mw = new MainWindow();
		CardData borrowed = makeForward("Borrowed", "Fire", 2, 6000);
		mw.gameState.getIdentity().put(borrowed, false);
		mw.gameState.getP2BreakZone().add(borrowed);
		PlayableEntry entry = PlayableEntry.bzThisTurn(0);
		mw.registerBorrowedPlayable(false, borrowed, entry);
		CostReductionModifier mod = new CostReductionModifier(1, true, true, true, false, false, false,
				null, null, "borrowed", null, false);
		mw.p2ActiveCostReductions.add(mod);

		mw.executePlayFromBzP2(borrowed, entry, 0, List.of(), Map.of(), List.of(), Map.of());

		assertTrue(mw.p2ForwardCards.contains(borrowed));
		assertFalse(mw.p2ActiveCostReductions.contains(mod));
	}

	private static final String DISCOUNTED_TARGETLESS_SUMMON = "Draw 1 card.";

	@Test
	void anOpponentsDiscountedCastIsTheSummonTheyChoseAndThePaymentTheyMade() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		inP2Hand(mw, makeSummon("First", "Fire", 2, DISCOUNTED_TARGETLESS_SUMMON));
		CardData second = inP2Hand(mw, makeSummon("Second", "Fire", 2, DISCOUNTED_TARGETLESS_SUMMON));
		inP2Hand(mw, makeForward("Fodder", "Fire", 1, 1000));
		activeP2Backup(mw, 0, "Payer");
		// The AI would cast the first Summon, paying with the Backup. They cast the second, and
		// paid by discarding the Forward (hand index 2) instead.
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.HAND_CARDS, List.of(1)));
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.CAST_PAYMENT,
				new CastPayment(List.of(2), List.of(), Map.of(), Map.of()).toAnswer()));

		mw.buildGameContext(false).castSummonFromHandDiscounted(1);

		assertSame(second, mw.gameState.peekStack().source(), "the Summon they chose is on the Stack");
		assertEquals(List.of("First"), forwardNames(mw.gameState.getP2Hand()),
				"the other Summon stayed, and the Forward paid");
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
		assertTrue(mw.activeCostReductions.isEmpty(), "the discount did not outlive the cast");
	}

	@Test
	void anOpponentWhoBacksOutOfTheirDiscountedCastCastsNothing() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		inP2Hand(mw, makeSummon("Only", "Fire", 2, DISCOUNTED_TARGETLESS_SUMMON));
		activeP2Backup(mw, 0, "Payer");
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.HAND_CARDS, List.of(0)));
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.CAST_PAYMENT, List.of()));

		mw.buildGameContext(false).castSummonFromHandDiscounted(1);

		assertEquals(0, mw.gameState.stackSize());
		assertEquals(1, mw.gameState.getP2Hand().size());
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
	}

	@Test
	void theCpuPaysForItsDiscountedCastInsteadOfCastingItFree() {
		MainWindow mw = new MainWindow();
		CardData summon = inP2Hand(mw, makeSummon("Summon", "Fire", 2, DISCOUNTED_TARGETLESS_SUMMON));
		activeP2Backup(mw, 0, "Payer");

		mw.buildGameContext(false).castSummonFromHandDiscounted(1);

		assertSame(summon, mw.gameState.peekStack().source());
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "cost 2, 1 off: one Backup's worth");
	}

	// =========================================================================================
	// Decisions MainWindow asks itself mid-resolution. The same bug as the rest of this family,
	// found by the audit of MainWindow's own dialogs: the local player asked, the other seat
	// answered by the AI — or, for a field ability, by the local player on the other seat's behalf.
	// =========================================================================================

	@Test
	void anOpponentWhoDeclinesTheirExBurstIsNotGivenIt() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		CardData ewen = makeForwardWithText("Ewen", "Earth", 1, 5000, "When Ewen is put from the field into the Break "
				+ "Zone, you may put Ewen on top of its owner's deck.[[br]]   Damage 3 -- [[ex]]EX BURST[[/]] When Ewen is "
				+ "put into the Damage Zone, choose 1 Forward. Break it. (This ability may only be used as an EX Burst.)");
		CardData victim = makeForward("Genesis", "Ice", 3, 9000);
		placeP1Forward(mw, victim);
		mw.gameState.getIdentity().put(ewen, false);
		for (int i = 0; i < 3; i++) mw.gameState.getP2DamageZone().add(makeForward("Filler", "Fire", 1, 1000));
		// The AI always activates; they declined.
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.EX_BURST, List.of(0)));

		mw.autoAbilityTriggers.triggerExBurst(ewen, false);

		assertTrue(mw.p1ForwardCards.contains(victim));
	}

	@Test
	void theOpponentsRemoveInsteadAbilityIsTheirChoiceNotThisPlayers() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		CardData holder = makeTextCard("Warden", "Dark", "Backup", 3, 0, null,
				"If a Character is put from the field into the Break Zone, you may remove it from the game instead.");
		mw.gameState.getIdentity().put(holder, false);
		mw.p2BackupCards[0]  = holder;
		mw.p2BackupStates[0] = CardState.ACTIVE;
		CardData victim = makeForward("Victim", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(victim, true);
		// The AI would remove its opponent's Character; they let it go to the Break Zone.
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.MAY, List.of(0)));

		mw.addToBreakZone(victim, true);

		assertTrue(mw.gameState.getP1BreakZone().contains(victim));
	}

	@Test
	void theCpuDecidesItsOwnRemoveInsteadAbility() {
		// This player used to be asked, on the CPU's behalf, what the CPU's field ability did.
		MainWindow mw = new MainWindow();
		CardData holder = makeTextCard("Warden", "Dark", "Backup", 3, 0, null,
				"If a Character is put from the field into the Break Zone, you may remove it from the game instead.");
		mw.gameState.getIdentity().put(holder, false);
		mw.p2BackupCards[0]  = holder;
		mw.p2BackupStates[0] = CardState.ACTIVE;
		CardData victim = makeForward("Victim", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(victim, true);

		mw.addToBreakZone(victim, true);

		assertFalse(mw.gameState.getP1BreakZone().contains(victim), "the CPU removes its opponent's Characters");
	}

	@Test
	void anOpponentsDifferentCostSearchTakesWhatTheyChose() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		for (int cost = 1; cost <= 3; cost++) {
			CardData s = makeSummon("Summon " + cost, "Fire", cost, "Draw 1 card.");
			mw.gameState.getIdentity().put(s, false);
			mw.gameState.getP2MainDeck().addLast(s);
		}
		// The AI takes the first pair of different costs (1 and 2); they took 1 and 3. A pair either
		// way: "search for 2 … each with a different cost" finds two or none (21-032R Terra's FAQ).
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.DECK_SEARCH, List.of(0, 2)));

		mw.searchDeckNElementSummonsDifferentCost(false, 2, "Fire");

		assertEquals(List.of("Summon 1", "Summon 3"), forwardNames(mw.gameState.getP2Hand()));
		assertEquals(1, mw.gameState.getP2MainDeck().size());
	}

	@Test
	void anOpponentsDifferentCostSearchOfOneTakesNothing() {
		// The answer the test above used to send: one card where the search asks for two.
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		for (int cost = 1; cost <= 3; cost++) {
			CardData s = makeSummon("Summon " + cost, "Fire", cost, "Draw 1 card.");
			mw.gameState.getIdentity().put(s, false);
			mw.gameState.getP2MainDeck().addLast(s);
		}
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.DECK_SEARCH, List.of(2)));

		mw.searchDeckNElementSummonsDifferentCost(false, 2, "Fire");

		assertTrue(mw.gameState.getP2Hand().isEmpty());
		assertEquals(3, mw.gameState.getP2MainDeck().size());
	}

	// =========================================================================================
	// The Stack priority handshake. Both clients hold the same Stack, so it is mirrored: the
	// controller's client waits for the opponent's STACK_PASS on its own entry, and the other
	// client sends one when its player clicks OK. Before this the controller's client resolved its
	// own entries at once, and the other client ran a local 10-second countdown that told nobody.
	// =========================================================================================

	@Test
	void theControllersEntryResolvesOnTheOpponentsPass() {
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		CardData summon = makeSummon("Mine", "Ice", 2, "");
		mw.gameState.getIdentity().put(summon, true);
		mw.pushSummonOnStack(summon, true, 0, 0, false, null, false);
		StackEntry entry = mw.gameState.peekStack();
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.STACK_PASS, List.of()));

		mw.resolveOnOpponentsPass(remote, entry);

		assertEquals(0, mw.gameState.stackSize(), "they passed, so it resolved");
		assertTrue(mw.gameState.getP1BreakZone().contains(summon));
	}

	@Test
	void aPassWaitsForTheEntryItIsForToBeOnTop() {
		// The wait is scheduled after the push; by the time it runs, a response can sit above the
		// entry, and the pass that is coming is for that response's turn, not this one's.
		MainWindow mw = new MainWindow();
		RemoteOpponent remote = seatAgainstRemote(mw);
		CardData mine = makeSummon("Mine", "Ice", 2, "");
		mw.gameState.getIdentity().put(mine, true);
		mw.pushSummonOnStack(mine, true, 0, 0, false, null, false);
		StackEntry entry = mw.gameState.peekStack();
		mw.pushSummonOnStack(makeSummon("Theirs", "Fire", 2, ""), false, 0, 0, false, null, false);
		remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.STACK_PASS, List.of()));

		mw.resolveOnOpponentsPass(remote, entry);

		assertEquals(2, mw.gameState.stackSize(), "nothing resolved out of turn");
	}

	@Test
	void passingOnTheOpponentsEntryResolvesIt() {
		MainWindow mw = new MainWindow();
		inboundOnly(mw);
		CardData theirs = makeSummon("Theirs", "Fire", 2, "");
		mw.gameState.getIdentity().put(theirs, false);
		mw.pushSummonOnStack(theirs, false, 0, 0, false, null, false);

		mw.passStackPriority();

		assertEquals(0, mw.gameState.stackSize());
		assertTrue(mw.gameState.getP2BreakZone().contains(theirs));
	}

	@Test
	void theCpuStillPassesAtOnce() {
		// No handshake without a remote player: the controller's entry resolves as it always did.
		MainWindow mw = new MainWindow();
		CardData summon = makeSummon("Mine", "Ice", 2, "");
		mw.gameState.getIdentity().put(summon, true);
		mw.pushSummonOnStack(summon, true, 0, 0, false, null, false);

		mw.showStackWindow();

		assertEquals(0, mw.gameState.stackSize());
	}

	@Test
	void theCpuCastsNoDiscountedSummonItCannotPayFor() {
		MainWindow mw = new MainWindow();
		inP2Hand(mw, makeSummon("Summon", "Fire", 3, DISCOUNTED_TARGETLESS_SUMMON));

		mw.buildGameContext(false).castSummonFromHandDiscounted(1);

		assertEquals(0, mw.gameState.stackSize(), "it used to cast it for nothing");
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	// =========================================================================================
	// Fusoya 16-119H — an enters-the-field ability dispatch() has no site for. The
	// characterization file shows it as "parsed (null) (null)": the trigger layer reads it through
	// its own inline shape (SelectFollowingActionsDynamicElements), so the golden file says nothing
	// about what it does. These pin it on a real board. Driven as P2, where the AI takes every
	// action it is offered. (22-122L Tidus, the other such ability, is in LimitBehaviorTest.)
	//
	// Fusoya counts the Elements other than Water in the CP paid to cast him, and that count is
	// what he paid for — so a Fusoya put onto the field by an effect was paid for by nothing.
	// =========================================================================================


	@Test
	void fusoyaPaidForWithWaterAloneTakesNoAction() {
		FusoyaBoard b = fusoyaBoard(true, "Water");

		b.enter();

		assertTrue(b.mw().gameState.getP2Hand().isEmpty(), "Water is the one Element that does not count");
		assertTrue(b.mw().gameState.getP2BreakZone().contains(b.summon()));
	}

	@Test
	void fusoyaTakesTheTopTwoActionsForTwoOtherElements() {
		FusoyaBoard b = fusoyaBoard(true, "Water", "Fire", "Ice");

		b.enter();

		List<CardData> hand = b.mw().gameState.getP2Hand();
		assertEquals(2, hand.size(), "one card drawn and the Summon: " + hand);
		assertTrue(hand.contains(b.summon()), "the second action took the Summon from the Break Zone");
		assertTrue(b.mw().p1ForwardCards.containsAll(List.of(b.cecil(), b.kain())),
				"the third and fourth actions are past the count");
	}

	@Test
	void fusoyaWithThreeOtherElementsStopsAboveTheFourthAction() {
		FusoyaBoard b = fusoyaBoard(true, "Water", "Fire", "Ice", "Wind");

		b.enter();

		assertEquals(2, b.mw().gameState.getP2Hand().size());
		List<CardData> returned = b.mw().gameState.getP1Hand();
		assertEquals(1, returned.size(), "the third action returned one of P1's Forwards: " + returned);
		CardData stayed = returned.contains(b.cecil()) ? b.kain() : b.cecil();
		assertTrue(b.mw().p1ForwardCards.contains(stayed), "the fourth action is past the count");
		assertTrue(b.mw().gameState.getP1MainDeck().isEmpty());
	}

	@Test
	void fusoyaWithFourOtherElementsTakesAllFour() {
		FusoyaBoard b = fusoyaBoard(true, "Water", "Fire", "Ice", "Wind", "Earth");

		b.enter();

		assertEquals(2, b.mw().gameState.getP2Hand().size());
		assertTrue(b.mw().gameState.getP2Hand().contains(b.summon()));
		List<CardData> returned = b.mw().gameState.getP1Hand();
		assertEquals(1, returned.size(), "one Forward returned to its owner's hand: " + returned);
		CardData other = returned.contains(b.cecil()) ? b.kain() : b.cecil();
		assertFalse(b.mw().p1ForwardCards.contains(other));
		assertEquals(other, b.mw().gameState.getP1MainDeck().peekFirst(),
				"and the other put on top of its owner's deck");
	}

	@Test
	void aFusoyaNobodyPaidForInheritsNoActionsFromTheLastCast() {
		// Put onto the field by an effect, while the payment record still holds the four Elements
		// spent on the card cast before him.
		FusoyaBoard b = fusoyaBoard(false, "Water", "Fire", "Ice", "Wind", "Earth");

		b.enter();

		assertTrue(b.mw().gameState.getP2Hand().isEmpty(),
				"the payment on record bought a different card, so it bought Fusoya nothing");
		assertTrue(b.mw().p1ForwardCards.containsAll(List.of(b.cecil(), b.kain())));
	}

	// =========================================================================================
	// Typhon 14-049H: "When Typhon enters the field, choose 1 Forward. Put it under the top four
	// cards of its owner's deck." The only card in the corpus that puts a card under the top N. The
	// move used to put the Forward in twice — once at the bottom of its owner's deck, again under
	// the top four of the deck on its controller's side — so a deck grew by two, and a Forward
	// taken from its owner landed in the wrong player's deck.
	// =========================================================================================

	private static final String TYPHON_14_049H = "If you control 3 or more Wind Backups, Typhon also "
			+ "becomes a Forward with 8000 power.[[br]]   When Typhon enters the field, choose 1 Forward. "
			+ "Put it under the top four cards of its owner's deck.";

	/** {@code count} distinct cards, owned by {@code player1}'s side, as that side's whole deck. */
	private static void fillDeck(MainWindow mw, boolean player1, String prefix, int count) {
		Deque<CardData> deck = player1 ? mw.gameState.getP1MainDeck() : mw.gameState.getP2MainDeck();
		deck.clear();
		for (int i = 0; i < count; i++) {
			CardData d = makeForward(prefix + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(d, player1);
			deck.addLast(d);
		}
	}

	private static long copiesOf(Deque<CardData> deck, CardData card) {
		return deck.stream().filter(c -> c == card).count();
	}

	/** A P2 Typhon enters the field; with no Forward of P2's own, its choice is P1's one Forward. */
	private static void typhonEnters(MainWindow mw) {
		CardData typhon = makeTextCard("Typhon", "Wind", "Monster", 3, 8000, "Typhon", TYPHON_14_049H);
		mw.gameState.getIdentity().put(typhon, false);
		mw.placeP2CardInMonsterZone(typhon);
		fireAndResolve(mw, () -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(typhon, false));
	}

	@Test
	void typhonPutsTheForwardUnderTheTopFourCardsOfItsOwnersDeck() {
		MainWindow mw = new MainWindow();
		fillDeck(mw, true, "P1Deck", 6);
		fillDeck(mw, false, "P2Deck", 6);
		CardData cloud = makeForward("Cloud", "Wind", 5, 9000);
		placeP1Forward(mw, cloud);

		typhonEnters(mw);

		Deque<CardData> deck = mw.gameState.getP1MainDeck();
		assertFalse(mw.p1ForwardCards.contains(cloud), "off the field");
		assertEquals(1, copiesOf(deck, cloud), "in the deck once, not also at the bottom: " + deck);
		assertEquals(7, deck.size());
		assertEquals(4, new ArrayList<>(deck).indexOf(cloud), "beneath the top four: " + deck);
		assertEquals(6, mw.gameState.getP2MainDeck().size());
	}

	@Test
	void aForwardTakenFromItsOwnerGoesUnderItsOwnersDeckNotItsControllers() {
		MainWindow mw = new MainWindow();
		fillDeck(mw, true, "P1Deck", 6);
		fillDeck(mw, false, "P2Deck", 6);
		// P2's Forward, now controlled by P1.
		CardData borrowed = makeForward("Borrowed", "Wind", 5, 9000);
		mw.gameState.getIdentity().put(borrowed, false);
		mw.placeCardInForwardZone(borrowed);
		assertTrue(mw.p1ForwardCards.contains(borrowed));

		typhonEnters(mw);

		Deque<CardData> owners = mw.gameState.getP2MainDeck();
		assertFalse(mw.p1ForwardCards.contains(borrowed), "off the field");
		assertEquals(0, copiesOf(mw.gameState.getP1MainDeck(), borrowed),
				"its controller's deck is not where it goes");
		assertEquals(6, mw.gameState.getP1MainDeck().size());
		assertEquals(1, copiesOf(owners, borrowed), "once, in its owner's deck: " + owners);
		assertEquals(4, new ArrayList<>(owners).indexOf(borrowed), "beneath the top four: " + owners);
	}

	@Test
	void aDeckShorterThanFourTakesTheForwardAtTheBottom() {
		MainWindow mw = new MainWindow();
		fillDeck(mw, true, "P1Deck", 2);
		CardData cloud = makeForward("Cloud", "Wind", 5, 9000);
		placeP1Forward(mw, cloud);

		typhonEnters(mw);

		Deque<CardData> deck = mw.gameState.getP1MainDeck();
		assertEquals(3, deck.size(), "" + deck);
		assertEquals(cloud, deck.peekLast());
	}

	// =========================================================================================
	// Opponent-hand-size boosts: "If your opponent has N cards or less in their hand, X gains ..."
	// and the threshold-0 spelling, "has no cards". (Parsing and board behaviour.)
	//
	// "No cards" is a limit of 0, which IfControlBoost spells OPPONENT_HAND_EMPTY because 0 there
	// means no limit at all. Squall 6-033H prints both spellings on one card, so the two limits
	// have to stay apart: his Haste and First Strike hold against two cards or fewer, his power
	// only against none. Viktora 22-114H, the other "no cards" printing, is in LimitBehaviorTest.
	// =========================================================================================

	private static final String SQUALL_6_033H = "If your opponent has 2 cards or less in his/her hand, Squall "
			+ "gains Haste and First Strike.[[br]] If your opponent has no cards in his/her hand, Squall gains "
			+ "+3000 power.";

	/** Squall 6-033H on P2's field, facing a P1 hand of {@code held} cards. */
	private static CardData squallFacing(MainWindow mw, int held) {
		CardData squall = makeIcbCard("Squall", "Ice", "Forward", SQUALL_6_033H);
		placeP2Forward(mw, squall);
		for (int i = 0; i < held; i++) {
			CardData c = makeForward("Held " + i, "Water", 2, 5000);
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1Hand().add(c);
		}
		return squall;
	}

	@Test
	void noCardsInTheOpponentsHandIsALimitOfZero() {
		List<IfControlBoost> boosts = CardData.parseIfControlBoosts(SQUALL_6_033H, "Forward");

		assertEquals(2, boosts.size(), "one boost per sentence");
		assertEquals(2, boosts.get(0).opponentHandLimit());
		assertTrue(boosts.get(1).limitsOpponentHand(), "\"no cards\" is a condition, not the absence of one");
		assertEquals(0, boosts.get(1).opponentHandLimit());
		assertEquals(3000, boosts.get(1).powerBonus());
	}

	@Test
	void againstAnEmptyHandSquallGainsBothBoosts() {
		MainWindow mw = new MainWindow();
		CardData squall = squallFacing(mw, 0);
		int s = mw.p2ForwardCards.indexOf(squall);

		assertEquals(squall.power() + 3000, mw.effectiveP2ForwardPower(s));
		assertTrue(mw.effectiveP2HasTrait(s, CardData.Trait.HASTE));
		assertTrue(mw.effectiveP2HasTrait(s, CardData.Trait.FIRST_STRIKE));
	}

	@Test
	void againstOneCardSquallKeepsHisKeywordsButNotThePower() {
		MainWindow mw = new MainWindow();
		CardData squall = squallFacing(mw, 1);
		int s = mw.p2ForwardCards.indexOf(squall);

		assertEquals(squall.power(), mw.effectiveP2ForwardPower(s), "no cards means none");
		assertTrue(mw.effectiveP2HasTrait(s, CardData.Trait.HASTE), "two cards or fewer");
		assertTrue(mw.effectiveP2HasTrait(s, CardData.Trait.FIRST_STRIKE));
	}

	@Test
	void againstThreeCardsSquallGainsNothing() {
		MainWindow mw = new MainWindow();
		CardData squall = squallFacing(mw, 3);
		int s = mw.p2ForwardCards.indexOf(squall);

		assertEquals(squall.power(), mw.effectiveP2ForwardPower(s));
		assertFalse(mw.effectiveP2HasTrait(s, CardData.Trait.HASTE));
		assertFalse(mw.effectiveP2HasTrait(s, CardData.Trait.FIRST_STRIKE));
	}

	// =========================================================================================
	// "Put from the field into the Break Zone this turn", the Job spelling: Ravus 14-094R, "During
	// this turn, if a Job Captain you controlled has been put from the field into the Break Zone,
	// the cost required to cast Ravus is reduced by 4." (Board behaviour.)
	//
	// A destination, not a break: a Captain broken or merely put there counts, a Backup as well as
	// a Forward. Read off PlayerTurnState.putToBzFromFieldThisTurn, as Barret 15-133S's use
	// condition and Nyx 23-127R's Element and Category spelling (in LimitBehaviorTest) are.
	// =========================================================================================

	private static final String RAVUS_14_094R = "During this turn, if a Job Captain you controlled has been put "
			+ "from the field into the Break Zone, the cost required to cast Ravus is reduced by 4.";

	/** Ravus with only his cost modifier parsed: the cost under test. */
	private static int ravusCost(MainWindow mw) {
		CardData ravus = new CardData(null, "Ravus", "Lightning", 5, 9000, "Forward", false, 0, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				CardData.parseSelfCostModifiers(RAVUS_14_094R),
				List.of(), List.of(),
				false, false, null, false, false, false, false, false, 1,
				"Captain", "XV", null, RAVUS_14_094R);
		return mw.castCostFor(ravus, true);
	}

	@Test
	void ravusCostsFiveUntilACaptainGoes() {
		MainWindow mw = new MainWindow();
		assertEquals(5, ravusCost(mw));

		placeP1Forward(mw, makeJobCard("Glauca", "Lightning", "Forward", "Emperor"));
		mw.breakP1Forward(0);
		assertEquals(5, ravusCost(mw), "another Job");
	}

	@Test
	void aCaptainForwardPutIntoTheBreakZoneTakesFourOffRavus() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobCard("Cor", "Lightning", "Forward", "Captain"));

		mw.putP1ForwardIntoBreakZone(0);

		assertEquals(1, ravusCost(mw), "put there, not broken");
	}

	@Test
	void aCaptainBackupPutIntoTheBreakZoneTakesFourOffRavus() {
		MainWindow mw = new MainWindow();
		CardData captain = makeJobCard("Cor", "Lightning", "Backup", "Captain");
		mw.gameState.getIdentity().put(captain, true);
		mw.p1BackupCards[0] = captain;

		mw.autoAbilityTriggers.breakP1BackupSlot(0);

		assertEquals(1, ravusCost(mw), "a Job Captain, not only a Forward");
	}

	// =========================================================================================
	// Quoted shields granted to a side's other Forwards: "The Category II Forwards other than Minwu
	// you control gain "This Forward cannot be chosen by your opponent's abilities."" (24-053H, and
	// Steiner 28-101L, Gippal 25-020R with +2000 power in front). (Parsing and board behaviour.)
	//
	// CardData.quotedGrantsToOthers rewrites each quoted passive into the unquoted sentence its
	// reader already takes, "this Forward" standing for the grant's subject. Warrior of Light
	// 24-120R, the one printing with a damage passive beside the shield, is in LimitBehaviorTest.
	// A subject neither reader takes is left unread rather than read in part.
	// =========================================================================================

	private static final String MINWU_24_053H = "The Category II Forwards other than Minwu you control gain "
			+ "\"This Forward cannot be chosen by your opponent's abilities.\"";
	private static final String GIPPAL_25_020R = "The Category X Forwards other than Gippal you control gain "
			+ "+2000 power and \"This Forward cannot be chosen by your opponent's abilities.\"";

	@Test
	void aQuotedShieldReadsAsTheShieldItQuotes() {
		IfControlBoost minwu = CardData.parseIfControlBoosts(MINWU_24_053H, "Forward").get(0);
		assertTrue(minwu.cannotBeChosenByAbilities());
		assertFalse(minwu.cannotBeChosenBySummons(), "abilities only");
		assertTrue(minwu.chosenImmunityOpponentOnly(), "\"your opponent's\"");
		assertTrue(minwu.appliesToCard(makeCategoryForward("Firion", "Fire", "II"), null));
		assertFalse(minwu.appliesToCard(makeCategoryForward("Minwu", "Light", "II"), null), "other than Minwu");
		assertFalse(minwu.appliesToCard(makeCategoryForward("Cloud", "Fire", "VII"), null), "Category II only");

		List<IfControlBoost> gippal = CardData.parseIfControlBoosts(GIPPAL_25_020R, "Forward");
		assertEquals(1, gippal.size(), "the shield; the power is parseFieldPowerGrants'");
		assertTrue(gippal.get(0).cannotBeChosenByAbilities());
	}

	@Test
	void minwusCategoryIiAllyCannotBeChosenByAnOpposingAbility() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeIcbCard("Minwu", "Light", "Forward", MINWU_24_053H));
		CardData ally = makeCategoryForward("Firion", "Fire", "II");
		placeP1Forward(mw, ally);
		CardData caster = makeForward("Caster", "Fire", 3, 7000);
		placeP2Forward(mw, caster);

		mw.currentAbilitySource = caster;
		mw.currentAbilitySourceIsP1 = false;
		try {
			ActionResolver.parse("Choose 1 Forward opponent controls. Dull it.", caster).accept(mw.buildGameContext(false));
		} finally {
			mw.currentAbilitySource = null;
		}

		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(mw.p1ForwardCards.indexOf(ally)));
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0), "Minwu shields the others, not himself");
	}

	@Test
	void aGrantToASubjectNeitherReaderTakesIsLeftUnread() {
		// A counter filter (Porom 23-110R, which the counter-threshold reader takes) and a union of two
		// subjects (Bikke 21-113R): neither canonical sentence has a place for them, so they stay
		// unread here rather than reaching too many Forwards.
		String porom = "The Forwards with 2 or more EXP Counters on them you control gain \"If this Forward is "
				+ "dealt damage, reduce the damage by 2000 instead.\"";
		String bikke = "The Job Pirate  Forwards and Card Name Viking  Forwards other than Bikke you control gain "
				+ "\"If this Forward is dealt damage by your opponent's abilities, the damage becomes 0 instead.\"";
		assertTrue(CardData.quotedGrantsToOthers(porom).isEmpty());
		assertTrue(CardData.quotedGrantsToOthers(bikke).isEmpty());
		assertEquals(bikke, CardData.fieldDamageRiderText(bikke), "the damage scan reads it as printed");
	}

	// =========================================================================================
	// A Forward's own shield "by your opponent's Summons or abilities": Rydia 15-083L, "If Rydia is
	// dealt damage by your opponent's Summons or abilities, the damage becomes 0 instead." (Board
	// behaviour.) Her controller's own Summons and abilities pass through it; the other self-named
	// printings, Selh'teus 24-118R among them, read the same clause the same way.
	// =========================================================================================

	private static final String RYDIA_15_083L =
			"If Rydia is dealt damage by your opponent's Summons or abilities, the damage becomes 0 instead.";

	/** Rydia on P1's field, dealt 3000 by an ability used from {@code sideIsP1}'s seat. */
	private static int rydiaDamageFromAbilityOf(boolean sideIsP1) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForwardWithText("Rydia", "Earth", 2, 5000, RYDIA_15_083L));
		CardData caster = makeForward("Caster", "Fire", 3, 7000);
		mw.currentAbilitySource = caster;
		mw.currentAbilitySourceIsP1 = sideIsP1;
		try {
			ActionResolver.parse("Deal 3000 damage to all the Forwards.", caster).accept(mw.buildGameContext(sideIsP1));
		} finally {
			mw.currentAbilitySource = null;
		}
		return mw.p1ForwardDamage.get(0);
	}

	@Test
	void rydiasShieldStopsAnOpposingAbility() {
		assertEquals(0, rydiaDamageFromAbilityOf(false));
	}

	@Test
	void rydiasShieldLetsHerOwnSidesAbilityThrough() {
		assertEquals(3000, rydiaDamageFromAbilityOf(true), "\"your opponent's\" Summons or abilities");
	}

	// =========================================================================================
	// 30-057H Kimahri: "Put Kimahri into the Break Zone: Choose 1 Category X Forward. During this
	// turn, if it is dealt damage, the damage becomes 0 instead." (Board behaviour.)
	//
	// The sentence 9-068H Mist Dragon prints after a dull, here on its own, read into the same
	// unspent shield as 5-081C Cockatrice's: every hit for the rest of the turn, whatever deals it.
	// No side is printed, so the CPU has to know the sentence is a shield, or it hands it to the
	// opponent's Category X Forward.
	// =========================================================================================

	private static final String KIMAHRI_30_057H = "Put Kimahri into the Break Zone: Choose 1 Category X Forward. "
			+ "During this turn, if it is dealt damage, the damage becomes 0 instead.";

	/** 30-057H Kimahri, beside 7-108H's {@link #makeKimahri}. */
	private static CardData makeKimahri30() {
		return makeTextCard("Kimahri", "Earth", "Forward", 4, 9000, "Ronso", KIMAHRI_30_057H);
	}

	/**
	 * Resolves "Deal {@code amount} damage to all the Forwards." as a Summon, or as an ability, used
	 * from {@code sideIsP1}'s seat — the damage a source-scoped shield sorts by kind and by side.
	 */
	private static void dealToAllForwards(MainWindow mw, boolean sideIsP1, boolean asSummon, int amount) {
		CardData caster = asSummon ? makeSummon("Bolt", "Lightning", 3, "") : makeForward("Caster", "Fire", 3, 7000);
		Consumer<GameContext> effect = ActionResolver.parse("Deal " + amount + " damage to all the Forwards.", caster);
		assertNotNull(effect);
		if (asSummon) {
			mw.currentSummonSource = caster;
			mw.currentSummonSourceIsP1 = sideIsP1;
			mw.currentResolutionIsSummon = true;
		} else {
			mw.currentAbilitySource = caster;
			mw.currentAbilitySourceIsP1 = sideIsP1;
		}
		try {
			effect.accept(mw.buildGameContext(sideIsP1));
		} finally {
			mw.currentSummonSource = null;
			mw.currentResolutionIsSummon = false;
			mw.currentAbilitySource = null;
		}
	}

	/** {@code effectText} resolved from P1's seat at P1's Forward in slot 0. */
	private static void resolveAtP1sFirstForward(MainWindow mw, String effectText, CardData source) {
		GameContext ctx = mw.buildGameContext(true);
		ctx.preloadTargets(List.of(fwd(true, 0)));
		Consumer<GameContext> effect = ActionResolver.parse(effectText, source);
		assertNotNull(effect, effectText);
		effect.accept(ctx);
	}

	@Test
	void kimahrisShieldIsNamedForTheDamageItStops() {
		CardData kimahri = makeKimahri30();
		assertEquals("ChooseCharacter / ZeroAllIncomingDamage",
				ActionResolver.fullDescription(kimahri.actionAbilities().get(0).effectText(), kimahri));
	}

	@Test
	void kimahrisShieldStopsEveryHitForTheRestOfTheTurn() {
		MainWindow mw = new MainWindow();
		CardData tidus = makeCategoryForward("Tidus", "Water", "X");
		placeP1Forward(mw, tidus);
		CardData kimahri = makeKimahri30();
		resolveAtP1sFirstForward(mw, kimahri.actionAbilities().get(0).effectText(), kimahri);

		dealToAllForwards(mw, false, false, 3000);
		dealToAllForwards(mw, false, false, 3000);
		dealToAllForwards(mw, false, true, 3000);
		mw.applyDamageToForward(true, 0, 5000, false, false);

		assertEquals(List.of(tidus), mw.p1ForwardCards);
		assertEquals(0, mw.p1ForwardDamage.get(0), "abilities, a Summon and battle; and not spent by the first");
	}

	@Test
	void theCpuShieldsItsOwnCategoryXForwardWithKimahri() {
		MainWindow mw = new MainWindow();
		CardData kimahri = makeKimahri30();
		placeP2Forward(mw, kimahri);
		CardData yuna = makeCategoryForward("Yuna", "Water", "X");
		CardData vivi = makeCategoryForward("Vivi", "Fire", "IX");
		placeP2Forward(mw, yuna);
		placeP2Forward(mw, vivi);
		CardData theirs = makeCategoryForward("Tidus", "Water", "X");
		placeP1Forward(mw, theirs);

		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(kimahri.actionAbilities().get(0), kimahri,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0));
		assertTrue(mw.gameState.getP2BreakZone().contains(kimahri), "the cost");
		resolveStack(mw);

		assertTrue(mw.allIncomingDmgZeroThisTurnSet.contains(yuna), "its own Forward, which the shield helps");
		assertFalse(mw.allIncomingDmgZeroThisTurnSet.contains(theirs));
		assertFalse(mw.allIncomingDmgZeroThisTurnSet.contains(vivi), "Category X only");
	}

	// =========================================================================================
	// 30-091C White Mage: "《Dull》, put White Mage into the Break Zone: Choose 1 Forward you control.
	// During this turn, if it is dealt damage by abilities, the damage becomes 0 instead." (Board
	// behaviour.)
	//
	// "By abilities" names no player, so either side's abilities are stopped; a Summon is not an
	// ability, and battle damage is neither. That is exactly the turn-long ability-only shield
	// 17-127H Engelbert's grant already used.
	// =========================================================================================

	private static final String WHITE_MAGE_30_091C = "《Dull》, put White Mage into the Break Zone: Choose 1 Forward "
			+ "you control. During this turn, if it is dealt damage by abilities, the damage becomes 0 instead.";

	private static CardData makeWhiteMage() {
		return makeTextCard("White Mage", "Water", "Backup", 2, 0, "Standard Unit", WHITE_MAGE_30_091C);
	}

	@Test
	void whiteMagesShieldIsNamedForTheDamageItStops() {
		CardData whiteMage = makeWhiteMage();
		assertEquals("ChooseCharacter / ZeroIncomingAbilityDamage",
				ActionResolver.fullDescription(whiteMage.actionAbilities().get(0).effectText(), whiteMage));
	}

	@Test
	void whiteMagesShieldStopsEitherPlayersAbilitiesButNotSummonsOrBattle() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Ally", "Water", 5, 9000));
		CardData whiteMage = makeWhiteMage();
		resolveAtP1sFirstForward(mw, whiteMage.actionAbilities().get(0).effectText(), whiteMage);

		dealToAllForwards(mw, false, false, 3000);
		assertEquals(0, mw.p1ForwardDamage.get(0), "the opponent's ability");
		dealToAllForwards(mw, true, false, 3000);
		assertEquals(0, mw.p1ForwardDamage.get(0), "and its own side's: \"by abilities\" names no player");
		dealToAllForwards(mw, false, true, 3000);
		assertEquals(3000, mw.p1ForwardDamage.get(0), "a Summon is not an ability");
		mw.applyDamageToForward(true, 0, 2000, false, false);
		assertEquals(5000, mw.p1ForwardDamage.get(0), "nor is battle damage");
	}

	@Test
	void theCpuSpendsWhiteMageOnAForwardItControls() {
		MainWindow mw = new MainWindow();
		CardData whiteMage = makeWhiteMage();
		TestCards.placeP2Backup(mw, whiteMage);
		CardData mine = makeForward("Mine", "Water", 3, 7000);
		placeP2Forward(mw, mine);
		CardData theirs = makeForward("Theirs", "Fire", 3, 7000);
		placeP1Forward(mw, theirs);

		assertTrue(mw.autoAbilityTriggers.executeP2AbilityActivation(whiteMage.actionAbilities().get(0), whiteMage,
				() -> {}, new ArrayList<>(), new ArrayList<>(), 0));
		assertTrue(mw.gameState.getP2BreakZone().contains(whiteMage), "the cost");
		resolveStack(mw);

		assertTrue(mw.nullifyAbilityOnlyDmgSet.contains(mine));
		assertFalse(mw.nullifyAbilityOnlyDmgSet.contains(theirs), "you control");
	}

	// =========================================================================================
	// 30-027C Celes: "《Dull》, put Celes into the Break Zone: Choose 1 auto-ability. Your opponent
	// pays 《3》 or cancel its effect." (Board behaviour.)
	//
	// Opus 30's wording of "If your opponent doesn't pay 《N》, cancel its effect.": the same payer
	// and the same choice, read by the same parser. Used from P1's seat, so the CPU decides whether
	// to pay, and it pays whenever it can afford to.
	// =========================================================================================

	private static final String CELES_30_027C = "《Dull》, put Celes into the Break Zone: Choose 1 auto-ability. Your "
			+ "opponent pays 《3》 or cancel its effect.";

	private static CardData makeCeles() {
		return makeTextCard("Celes", "Ice", "Backup", 2, 0, "Opera Singer", CELES_30_027C);
	}

	/** An enters-the-field auto-ability of P2's on the Stack. */
	private static StackEntry p2AutoAbilityOnStack(MainWindow mw) {
		CardData from = makeForward("Drawer", "Fire", 2, 5000);
		AutoAbility aa = CardData.parseAutoAbilities("When Drawer enters the field, draw 1 card.").get(0);
		StackEntry entry = new StackEntry(from, null, aa, false, 0, false, null, false, false, 0, 0);
		mw.gameState.pushStack(entry);
		return entry;
	}

	/** Celes's effect resolved from P1's seat. */
	private static void useCelesAsP1(MainWindow mw) {
		CardData celes = makeCeles();
		ActionResolver.parse(celes.actionAbilities().get(0).effectText(), celes).accept(mw.buildGameContext(true));
	}

	@Test
	void celesIsReadAsTheCancelUnlessPaidFamily() {
		CardData celes = makeCeles();
		String effect = celes.actionAbilities().get(0).effectText();
		assertEquals("CancelStackEntryUnlessPay", ActionResolver.matchedPatternName(effect, celes));

		GameContext ctx = mock(GameContext.class);
		ActionResolver.parse(effect, celes).accept(ctx);
		verify(ctx).cancelFilteredAbilityOnStackUnlessOpponentPays(any(), any(), eq(3));
	}

	@Test
	void celesReachesAutoAbilitiesOnly() {
		Predicate<StackEntry> filter = ActionResolver.stackCancelFilter(
				makeCeles().actionAbilities().get(0).effectText(), true);
		assertNotNull(filter);
		assertTrue(filter.test(stackEntry(false, false, true, false)), "an auto-ability, either player's");
		assertTrue(filter.test(stackEntry(false, true, true, false)));
		assertFalse(filter.test(stackEntry(true, false, false, false)), "not a Summon");
	}

	@Test
	void celesCannotBeUsedWithNoAutoAbilityOnTheStack() {
		MainWindow mw = new MainWindow();
		CardData celes = makeCeles();
		TestCards.placeP1Backup(mw, celes);
		ActionAbility ability = celes.actionAbilities().get(0);
		mw.gameState.pushStack(new StackEntry(makeSummon("Bolt", "Lightning", 3, "Draw 1 card."), null, false));
		assertFalse(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, celes, true), "a Summon is not one");

		p2AutoAbilityOnStack(mw);
		assertTrue(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, celes, true));
	}

	@Test
	void celesCancelsAnAutoAbilityTheOpponentCannotPayFor() {
		MainWindow mw = new MainWindow();
		StackEntry entry = p2AutoAbilityOnStack(mw);

		useCelesAsP1(mw);

		assertTrue(mw.cancelledStackEntries.contains(entry), "no CP to pay with");
	}

	@Test
	void celesLetsTheAutoAbilityThroughWhenTheOpponentPays() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 3; i++) TestCards.placeP2Backup(mw, TestCards.makeBackup("Aide " + i, "Fire", 2));
		StackEntry entry = p2AutoAbilityOnStack(mw);

		useCelesAsP1(mw);

		assertFalse(mw.cancelledStackEntries.contains(entry));
		for (CardState s : mw.p2BackupStates)
			if (s != null) assertEquals(CardState.DULL, s, "all three Backups dulled for the 《3》");
	}

	// =========================================================================================
	// 30-003H Edgar: "When Edgar enters the field, reveal the top 2 cards of your deck. Add up to 2
	// Fire cards among them to your hand and put the rest of the cards into the Break Zone."
	// (Board behaviour.) The one-allowance form of the per-Element quota reveal.
	// =========================================================================================

	private static final String EDGAR_30_003H = "When Edgar enters the field, reveal the top 2 cards of your deck. "
			+ "Add up to 2 Fire cards among them to your hand and put the rest of the cards into the Break Zone.";

	@Test
	void edgarAddsTheFireCardAmongTheTopTwoAndBreaksTheRest() {
		MainWindow mw = new MainWindow();
		CardData fire  = makeForward("Fire One", "Fire", 3, 7000);
		CardData water = makeForward("Water One", "Water", 3, 7000);
		CardData third = makeForward("Third", "Fire", 3, 7000);
		stackP2Deck(mw, fire, water, third);

		resolveAutoAs(mw, false, makeTextCard("Edgar", "Fire", "Forward", 5, 8000, "King", EDGAR_30_003H), 0);

		assertEquals(List.of(fire), mw.gameState.getP2Hand());
		assertEquals(List.of(water), mw.gameState.getP2BreakZone(), "the rest, into the Break Zone");
		assertSame(third, mw.gameState.getP2MainDeck().peekFirst(), "the third card is out of reach");
	}

	@Test
	void edgarTakesBothWhenBothAreFire() {
		MainWindow mw = new MainWindow();
		CardData fire  = makeForward("Fire One", "Fire", 3, 7000);
		CardData multi = makeForward("Fire Water", "Fire/Water", 4, 8000);
		stackP2Deck(mw, fire, multi);

		resolveAutoAs(mw, false, makeTextCard("Edgar", "Fire", "Forward", 5, 8000, "King", EDGAR_30_003H), 0);

		assertEquals(Set.of(fire, multi), Set.copyOf(mw.gameState.getP2Hand()), "up to 2");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
	}

	// =========================================================================================
	// 30-044L Fickblix: "When Fickblix enters the field, reveal the top 5 cards of your deck. Add up
	// to 1 Forward and up to 1 Monster among them to your hand and return the other cards to the
	// bottom of your deck in any order." (Board behaviour.) A quota per card type.
	// =========================================================================================

	private static final String FICKBLIX_30_044L = "When Fickblix enters the field, reveal the top 5 cards of your "
			+ "deck. Add up to 1 Forward and up to 1 Monster among them to your hand and return the other cards "
			+ "to the bottom of your deck in any order.";

	@Test
	void fickblixTakesOneForwardAndOneMonster() {
		MainWindow mw = new MainWindow();
		CardData cheapFwd = makeForward("Cheap", "Wind", 3, 7000);
		CardData dearFwd  = makeForward("Dear", "Wind", 5, 9000);
		CardData monster  = TestCards.makeMonster("Mon", "Wind", 2);
		CardData backup   = TestCards.makeBackup("Aide", "Wind", 4);
		CardData summon   = makeSummon("Bolt", "Wind", 2, "Draw 1 card.");
		CardData sixth    = makeForward("Sixth", "Wind", 2, 5000);
		stackP2Deck(mw, cheapFwd, dearFwd, monster, backup, summon, sixth);

		resolveAutoAs(mw, false, makeTextCard("Fickblix", "Wind", "Forward", 4, 4000, "Goblin", FICKBLIX_30_044L), 0);

		assertEquals(List.of(dearFwd, monster), mw.gameState.getP2Hand(),
				"one of each: a second Forward has no allowance left, and a Backup has none at all");
		assertSame(sixth, mw.gameState.getP2MainDeck().peekFirst(), "the other three went under it");
		assertEquals(4, mw.gameState.getP2MainDeck().size());
	}

	// =========================================================================================
	// 30-079C Cid Garlond: "When Cid Garlond enters the field, reveal the top 5 cards of your deck.
	// Add up to 1 Lightning card and up to 1 Multi-Element card among them to your hand and return
	// the other cards to the bottom of your deck in any order." (Board behaviour.)
	// =========================================================================================

	private static final String CID_GARLOND_30_079C = "When Cid Garlond enters the field, reveal the top 5 cards of "
			+ "your deck. Add up to 1 Lightning card and up to 1 Multi-Element card among them to your hand and "
			+ "return the other cards to the bottom of your deck in any order.";

	@Test
	void cidGarlondTakesOneLightningCardAndOneMultiElementCard() {
		MainWindow mw = new MainWindow();
		CardData cheapLightning = makeForward("Cheap Lightning", "Lightning", 2, 5000);
		CardData dearLightning  = TestCards.makeBackup("Dear Lightning", "Lightning", 4);
		CardData multi          = makeForward("Fire Ice", "Fire/Ice", 3, 7000);
		CardData water          = makeForward("Water", "Water", 5, 9000);
		CardData fire           = makeForward("Fire", "Fire", 1, 3000);
		stackP2Deck(mw, cheapLightning, dearLightning, multi, water, fire);

		resolveAutoAs(mw, false, makeTextCard("Cid Garlond", "Lightning", "Backup", 5, 0,
				"Member of the Garlond Ironworks", CID_GARLOND_30_079C), 0);

		assertEquals(List.of(dearLightning, multi), mw.gameState.getP2Hand(),
				"one Lightning card and one Multi-Element card; a second Lightning card has no allowance");
		assertEquals(3, mw.gameState.getP2MainDeck().size());
	}

	// =========================================================================================
	// 30-104H Jayden Rundall: "When Jayden Rundall enters the field, reveal the top 7 cards of your
	// deck. Play up to 1 Category FFBE Character of cost 2 or less and up to 1 Category FFBE
	// Character of cost 4 or less among them onto the field. Then, shuffle the other cards and return
	// them to the bottom of your deck." (Board behaviour.)
	//
	// The two allowances overlap, so the haul is matched rather than counted: two cost-3 or cost-4
	// Characters are not a legal pair, a cost-4 and a cost-2 are.
	// =========================================================================================

	private static final String JAYDEN_30_104H = "When Jayden Rundall enters the field, reveal the top 7 cards of your "
			+ "deck. Play up to 1 Category FFBE Character of cost 2 or less and up to 1 Category FFBE Character of "
			+ "cost 4 or less among them onto the field. Then, shuffle the other cards and return them to the "
			+ "bottom of your deck.";

	@Test
	void jaydenPlaysOneFfbeCharacterFromEachCostBand() {
		MainWindow mw = new MainWindow();
		CardData four   = categoryCard("Four", "Water", "Forward", 4, "FFBE");
		CardData three  = categoryCard("Three", "Water", "Forward", 3, "FFBE");
		CardData one    = categoryCard("One", "Water", "Backup", 1, "FFBE");
		CardData other  = categoryCard("Other", "Water", "Forward", 1, "VII");
		CardData summon = categoryCard("Summon", "Water", "Summon", 1, "FFBE");
		CardData five   = categoryCard("Five", "Water", "Forward", 5, "FFBE");
		CardData two    = categoryCard("Two", "Water", "Forward", 2, "FFBE");
		CardData eighth = makeForward("Eighth", "Fire", 3, 7000);
		stackP2Deck(mw, four, three, one, other, summon, five, two, eighth);

		resolveAutoAs(mw, false, makeTextCard("Jayden Rundall", "Light", "Forward", 6, 8000, "King", JAYDEN_30_104H), 0);

		assertEquals(Set.of(four, two), Set.copyOf(mw.p2ForwardCards),
				"the cost-4 one fills the wider band and the cost-2 one the narrower; the cost-3 one would "
				+ "need a second cost-4-or-less slot");
		assertSame(eighth, mw.gameState.getP2MainDeck().peekFirst(), "the other five went under it");
		assertEquals(6, mw.gameState.getP2MainDeck().size());
	}

	// A revealed card is offered only if it may enter, and only beside the cards already picked
	// (MainWindow.effectMayPlayAlongside): rule 7.7.3 forbids deploying two of a name or two Light or
	// Dark Characters at once, and the reveal family follows 27-017R Luneth's FAQ, under which a card
	// that cannot enter "cannot be played" rather than entering and being put into the Break Zone.

	/** Jayden entering P2's field, with {@code deck} as the top of P2's deck; the CPU answers the reveal. */
	private static MainWindow cpuJaydenArrives(MainWindow mw, CardData... deck) {
		stackP2Deck(mw, deck);
		placeP2Forward(mw, makeTextCard("Jayden Rundall", "Light", "Forward", 6, 8000, "King", JAYDEN_30_104H));
		resolveStack(mw);
		return mw;
	}

	@Test
	void jaydenPassesOverALightCharacterBesideHimself() {
		MainWindow mw = new MainWindow();
		CardData elena = categoryCard("Elena", "Light", "Forward", 1, "FFBE");
		CardData four  = categoryCard("Four", "Water", "Forward", 4, "FFBE");
		cpuJaydenArrives(mw, elena, four, makeForward("Filler", "Fire", 3, 5000));

		assertEquals(2, mw.p2ForwardCards.size(), "Jayden and the cost-4 Forward");
		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == four));
		assertTrue(mw.gameState.getP2MainDeck().stream().anyMatch(c -> c == elena),
				"a second Light Character cannot enter, so it goes under the deck with the rest");
	}

	@Test
	void jaydenPassesOverANameAlreadyOnTheField() {
		MainWindow mw = new MainWindow();
		CardData standing = categoryCard("Lasswell", "Ice", "Forward", 4, "FFBE");
		placeP2Forward(mw, standing);
		CardData copy = categoryCard("Lasswell", "Ice", "Forward", 2, "FFBE");
		CardData one  = categoryCard("One", "Water", "Forward", 1, "FFBE");
		cpuJaydenArrives(mw, copy, one, makeForward("Filler", "Fire", 3, 5000));

		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == standing), "the Lasswell already there stays");
		assertTrue(mw.p2ForwardCards.stream().anyMatch(c -> c == one));
		assertTrue(mw.gameState.getP2BreakZone().isEmpty(), "nothing met the uniqueness rule");
		assertTrue(mw.gameState.getP2MainDeck().stream().anyMatch(c -> c == copy));
	}

	@Test
	void jaydenNeverPlaysTwoCopiesOfOneNameTogether() {
		MainWindow mw = new MainWindow();
		CardData first  = categoryCard("Lasswell", "Ice", "Forward", 2, "FFBE");
		CardData second = categoryCard("Lasswell", "Ice", "Forward", 2, "FFBE");
		cpuJaydenArrives(mw, first, second, makeForward("Filler", "Fire", 3, 5000));

		assertEquals(1, mw.p2ForwardCards.stream().filter(c -> c.name().equals("Lasswell")).count(),
				"both fit a cost band, but deploying two of a name at once is prohibited");
		assertTrue(mw.gameState.getP2BreakZone().isEmpty());
		assertEquals(2, mw.gameState.getP2MainDeck().size(), "the other Lasswell and the filler");
	}

	@Test
	void jaydenPlaysNoMoreBackupsThanThereAreFreeSlots() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 4; i++) TestCards.placeP2Backup(mw, TestCards.makeBackup("Backup " + i, "Fire", 2));
		CardData two  = categoryCard("Kall", "Ice", "Backup", 2, "FFBE");
		CardData four = categoryCard("Sakura", "Lightning", "Backup", 4, "FFBE");
		cpuJaydenArrives(mw, two, four, makeForward("Filler", "Fire", 3, 5000));

		assertEquals(5, Arrays.stream(mw.p2BackupCards).filter(Objects::nonNull).count(),
				"one free slot, so one of the two Backups");
		assertEquals(2, mw.gameState.getP2MainDeck().size(), "the other Backup is not lost: it goes under the deck");
	}

	@Test
	void jaydenLeavesABackupInTheDeckWithEveryBackupSlotFull() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 5; i++) TestCards.placeP2Backup(mw, TestCards.makeBackup("Backup " + i, "Fire", 2));
		CardData kall = categoryCard("Kall", "Ice", "Backup", 2, "FFBE");
		cpuJaydenArrives(mw, kall, makeForward("Filler", "Fire", 3, 5000));

		assertTrue(Arrays.stream(mw.p2BackupCards).noneMatch(c -> c == kall));
		assertTrue(mw.gameState.getP2MainDeck().stream().anyMatch(c -> c == kall),
				"not offered, so not lost between the deck and a full Backup row");
	}

	// =========================================================================================
	// 30-011R Blank: "When Blank or a Job Thief enters your field, your opponent removes the top card
	// of their deck from the game." (Board behaviour.)
	//
	// 30-103L Ultima Weapon prints the same removal after its damage, three cards at a time.
	// =========================================================================================


	@Test
	void blankAndEachArrivingThiefMakeTheOpponentRemoveTheirTopCard() {
		MainWindow mw = new MainWindow();
		fillP1Deck(mw, 4);
		CardData top = mw.gameState.getP1MainDeck().peekFirst();

		placeP2Forward(mw, makeTextCard("Blank", "Fire", "Forward", 3, 7000, "Thief", BLANK_30_011R));
		resolveStack(mw);
		assertEquals(List.of(top), mw.gameState.getP1RemovedFromGame(), "Blank himself, from the top of their deck");

		placeP2Forward(mw, makeJobCard("Zidane", "Wind", "Forward", "Thief"));
		resolveStack(mw);
		assertEquals(2, mw.gameState.getP1RemovedFromGame().size(), "a Job Thief");

		placeP2Forward(mw, makeForward("Steiner", "Water", 3, 7000));
		resolveStack(mw);
		assertEquals(2, mw.gameState.getP1RemovedFromGame().size(), "anything else does not");
		assertEquals(2, mw.gameState.getP1MainDeck().size());
		assertTrue(mw.gameState.getP2RemovedFromGame().isEmpty(), "their deck, not yours");
	}

	@Test
	void ultimaWeaponDeals10000AndTheOpponentRemovesThreeCards() {
		MainWindow mw = new MainWindow();
		fillP1Deck(mw, 4);
		CardData theirs = makeForward("Theirs", "Water", 7, 12000);
		placeP1Forward(mw, theirs);
		CardData ultima = makeTextCard("Ultima Weapon", "Light", "Forward", 5, 10000, "Weapon",
				"At the beginning of the Attack Phase during each of your turns, choose 1 Forward opponent controls. "
				+ "Deal it 10000 damage. Your opponent removes the top 3 cards of their deck from the game.");

		resolveAutoAs(mw, false, ultima, 0);

		assertEquals(10000, mw.p1ForwardDamage.get(0));
		assertEquals(3, mw.gameState.getP1RemovedFromGame().size());
		assertEquals(1, mw.gameState.getP1MainDeck().size());
	}

	// =========================================================================================
	// 30-048R Malebranche: "When a Forward with 《LB》 enters your opponent's field, Malebranche also
	// becomes a Forward with 9000 power. (This effect does not end at the end of the turn.) This
	// ability will not trigger if Malebranche is a Forward." 30-119S Yeti prints the same promotion
	// on "When your opponent discards 1 or more cards due to your Summons or abilities". (Board
	// behaviour.)
	// =========================================================================================

	@Test
	void malebrancheBecomesAForwardWhenAnLbForwardEntersTheOpponentsField() {
		MainWindow mw = new MainWindow();
		CardData malebranche = makeTextCard("Malebranche", "Wind", "Monster", 2, 9000, "Cie'th",
				"When a Forward with 《LB》 enters your opponent's field, Malebranche also becomes a Forward with "
				+ "9000 power. (This effect does not end at the end of the turn.) This ability will not trigger "
				+ "if Malebranche is a Forward.");
		mw.gameState.getIdentity().put(malebranche, false);
		mw.placeP2CardInMonsterZone(malebranche);

		placeP1Forward(mw, makeForward("Plain", "Fire", 3, 7000));
		resolveStack(mw);
		assertFalse(mw.isP2MonsterTemporarilyForward(0), "a Forward from the main deck");

		CardData lb = new CardData(null, "Limit", "Fire", 6, 9000, "Forward", true, 2, false, false,
				Set.of(), 0, List.of(), null, List.of(),
				List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
				List.of(), List.of(), false, false, null, false, false, false, false, false, 1,
				null, null, null, "");
		placeP1Forward(mw, lb);
		resolveStack(mw);
		assertTrue(mw.isP2MonsterTemporarilyForward(0), "an LB Forward entering the opponent's field");
	}

	@Test
	void yetiBecomesAForwardWhenItsSideMakesTheOpponentDiscard() {
		MainWindow mw = new MainWindow();
		CardData yeti = makeTextCard("Yeti", "Ice", "Monster", 1, 9000, "Yeti",
				"When your opponent discards 1 or more cards due to your Summons or abilities, Yeti also becomes a "
				+ "Forward with 9000 power. (This effect does not end at the end of the turn.) This ability will "
				+ "not trigger if Yeti is a Forward.");
		mw.gameState.getIdentity().put(yeti, false);
		mw.placeP2CardInMonsterZone(yeti);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForDiscardByEffect(makeForward("Discarded", "Fire", 2, 5000), false);
		resolveStack(mw);

		assertTrue(mw.isP2MonsterTemporarilyForward(0));
	}

	// =========================================================================================
	// 30-082H Barbara: "When a Job Dragoon Forward or a Card Name Dragoon Forward other than Barbara
	// enters your field, until the end of the turn, it gains +2000 power and Haste." (Board
	// behaviour.)
	//
	// "It" is the Forward that arrived, which the watcher runs with preloaded. "Other than Barbara"
	// closes the whole list: Barbara is a Job Dragoon herself, and her own arrival must not fire it.
	// 11-045H Edge and 22-003R Ayame print the same list-then-exclusion shape.
	// =========================================================================================

	private static final String BARBARA_30_082H = "When Barbara enters the field, reveal the top card of your deck. "
			+ "If it is a Job Dragoon or a Card Name Dragoon, you may play it onto the field.[[br]]When a Job Dragoon "
			+ "Forward or a Card Name Dragoon Forward other than Barbara enters your field, until the end of the "
			+ "turn, it gains +2000 power and Haste.";

	@Test
	void barbaraGivesAnArrivingDragoonForwardPlus2000AndHaste() {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, makeTextCard("Barbara", "Lightning", "Forward", 4, 8000, "Dragoon", BARBARA_30_082H));

		CardData kain = makeJobCard("Kain", "Lightning", "Forward", "Dragoon");
		placeP2Forward(mw, kain);
		resolveStack(mw);
		int k = mw.p2ForwardCards.indexOf(kain);
		assertEquals(9000, mw.effectiveP2ForwardPower(k), "a Job Dragoon Forward");
		assertTrue(mw.effectiveP2HasTrait(k, CardData.Trait.HASTE));

		CardData named = makeForward("Dragoon", "Lightning", 3, 7000);
		placeP2Forward(mw, named);
		resolveStack(mw);
		assertEquals(9000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(named)), "a Card Name Dragoon Forward");

		CardData plain = makeForward("Plain", "Lightning", 3, 7000);
		placeP2Forward(mw, plain);
		resolveStack(mw);
		assertEquals(7000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(plain)));
	}

	@Test
	void barbaraDoesNotBoostHerselfOnArriving() {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Not a Dragoon", "Fire", 3, 7000));
		CardData barbara = makeTextCard("Barbara", "Lightning", "Forward", 4, 8000, "Dragoon", BARBARA_30_082H);
		placeP2Forward(mw, barbara);
		resolveStack(mw);
		int b = mw.p2ForwardCards.indexOf(barbara);

		assertEquals(8000, mw.effectiveP2ForwardPower(b), "\"other than Barbara\" covers her Job too");
		assertFalse(mw.effectiveP2HasTrait(b, CardData.Trait.HASTE));
	}

	@Test
	void ayameNoLongerBoostsHerselfOnArriving() {
		MainWindow mw = new MainWindow();
		CardData ayame = makeTextCard("Ayame", "Fire", "Forward", 3, 5000, "Samurai",
				"When a Job Samurai or a Card Name Samurai other than Ayame enters your field, Ayame gains +4000 "
				+ "power until the end of the turn.");
		placeP2Forward(mw, ayame);
		resolveStack(mw);
		assertEquals(5000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(ayame)), "she is a Job Samurai");

		placeP2Forward(mw, makeJobCard("Samurai Ally", "Fire", "Forward", "Samurai"));
		resolveStack(mw);
		assertEquals(9000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(ayame)), "another Samurai does");
	}

	// =========================================================================================
	// 30-108R Lightning: "When a Forward enters your opponent's field other than from their hand,
	// break that Forward." (Board behaviour.)
	//
	// Claimed only as the whole effect of Lightning's own watcher: "Break that Forward" is also
	// Breaktouch's wording, which DamageResolver tells apart by the general triggered-target reader.
	// =========================================================================================

	private static final String LIGHTNING_30_108R = "When a Forward enters your opponent's field other than from their "
			+ "hand, break that Forward.";

	@Test
	void lightningBreaksAForwardEnteringTheOpponentsFieldOtherThanFromHand() {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, makeTextCard("Lightning", "Fire/Ice", "Forward", 4, 8000, "Knight of Etro", LIGHTNING_30_108R));

		CardData blinked = makeForward("Blinked", "Water", 3, 7000);
		mw.lastCardWasCast = false;
		placeP1Forward(mw, blinked);
		assertTrue(mw.p1ForwardCards.contains(blinked), "the break waits on the Stack");
		resolveStack(mw);

		assertTrue(mw.gameState.getP1BreakZone().contains(blinked));
	}

	@Test
	void lightningLeavesAForwardCastFromHandAlone() {
		MainWindow mw = new MainWindow();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, makeTextCard("Lightning", "Fire/Ice", "Forward", 4, 8000, "Knight of Etro", LIGHTNING_30_108R));

		CardData cast = makeForward("Cast", "Water", 3, 7000);
		mw.lastCardWasCast = true;
		try {
			placeP1Forward(mw, cast);
		} finally {
			mw.lastCardWasCast = false;
		}

		assertTrue(mw.p1ForwardCards.contains(cast));
	}

	@Test
	void breaktouchStillReadsItsOwnBreakThatForward() {
		// The sentence Lightning's parser claims is Breaktouch's too; the general reader the damage
		// path asks must still say no to it, or Breaktouch is diverted.
		assertFalse(ActionResolver.isTriggeredTargetAction("break that Forward."));
		assertNull(ActionResolver.parse("break that Forward.", makeForward("Breaktoucher", "Dark", 3, 7000)),
				"claimed only as a watcher's whole effect");
	}

	// =========================================================================================
	// 30-100L Refia: "When Refia enters the field, you may play 1 Multi-Element Forward of cost 4 or
	// less from your hand onto the field." (Board behaviour.)
	// =========================================================================================

	@Test
	void refiaPlaysAMultiElementForwardOfCostFourOrLess() {
		MainWindow mw = new MainWindow();
		CardData multi4  = makeForward("Fire Ice", "Fire/Ice", 4, 8000);
		CardData mono2   = makeForward("Fire", "Fire", 2, 5000);
		CardData multi5  = makeForward("Fire Water", "Fire/Water", 5, 9000);
		for (CardData c : List.of(mono2, multi5, multi4)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
		CardData refia = makeTextCard("Refia", "Water", "Forward", 4, 8000, "Warrior of Light",
				"When Refia enters the field, you may play 1 Multi-Element Forward of cost 4 or less from your hand "
				+ "onto the field.");

		resolveAutoAs(mw, false, refia, 0);

		assertEquals(List.of(multi4), mw.p2ForwardCards);
		assertEquals(List.of(mono2, multi5), mw.gameState.getP2Hand(), "single-Element, and cost 5");
	}

	// =========================================================================================
	// 30-040C Chocobo: "When Chocobo enters the field, if a Job Chocobo or a Card Name Chocobo you
	// controlled attacked this turn, draw 1 card." 16-042R Lasswell prints the same gate: "At the
	// end of each of your turns, if a Job Knight you controlled attacked this turn, your opponent
	// discards 1 card from their hand." (Board behaviour.)
	//
	// Lasswell's payoff used to find() on its own, and his opponent discarded at the end of every
	// one of his turns with the condition dropped.
	// =========================================================================================

	private static final String CHOCOBO_30_040C = "When Chocobo enters the field, if a Job Chocobo or a Card Name "
			+ "Chocobo you controlled attacked this turn, draw 1 card.";

	/** Chocobo's ETF resolved for P2 on P2's turn, after {@code attacker} (if any) attacked. */
	private static MainWindow chocoboAfterAttackBy(CardData attacker, GameState.Player turn) {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(turn);
		stackP2Deck(mw, makeForward("Top", "Wind", 2, 5000));
		if (attacker != null) mw.recordAttackDeclared(attacker);
		resolveAutoAs(mw, false, makeTextCard("Chocobo", "Wind", "Backup", 2, 0, "Standard Unit", CHOCOBO_30_040C), 0);
		return mw;
	}

	@Test
	void chocoboDrawsAfterAJobChocoboAttacked() {
		MainWindow mw = chocoboAfterAttackBy(makeJobCard("Boko", "Wind", "Forward", "Chocobo"), GameState.Player.P2);
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void chocoboDrawsAfterACardNameChocoboAttacked() {
		MainWindow mw = chocoboAfterAttackBy(makeForward("Chocobo", "Wind", 2, 5000), GameState.Player.P2);
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void chocoboDrawsNothingAfterSomethingElseAttacked() {
		MainWindow mw = chocoboAfterAttackBy(makeForward("Steiner", "Water", 3, 7000), GameState.Player.P2);
		assertTrue(mw.gameState.getP2Hand().isEmpty());
	}

	@Test
	void anOpposingChocobosAttackIsNotOneYouControlled() {
		// Only the turn player attacks, so on P1's turn the attackers on record are P1's.
		MainWindow mw = chocoboAfterAttackBy(makeJobCard("Boko", "Wind", "Forward", "Chocobo"), GameState.Player.P1);
		assertTrue(mw.gameState.getP2Hand().isEmpty());
	}

	@Test
	void lasswellsOpponentDiscardsOnlyAfterAKnightAttacked() {
		CardData lasswell = makeTextCard("Lasswell", "Ice", "Forward", 2, 5000, "Knight",
				"At the end of each of your turns, if a Job Knight you controlled attacked this turn, your opponent "
				+ "discards 1 card from their hand.");
		for (boolean knightAttacked : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			mw.gameState.startFirstTurn(GameState.Player.P2);
			CardData only = makeForward("Only", "Fire", 2, 5000);
			mw.gameState.getIdentity().put(only, true);
			mw.gameState.getP1Hand().add(only);
			mw.recordAttackDeclared(knightAttacked ? makeJobCard("Rain", "Fire", "Forward", "Knight")
					: makeForward("Plain", "Fire", 3, 7000));

			resolveAutoAs(mw, false, lasswell, 0);

			assertEquals(knightAttacked ? 0 : 1, mw.gameState.getP1Hand().size(),
					knightAttacked ? "a Job Knight attacked" : "no Knight attacked: no discard");
		}
	}

	// =========================================================================================
	// 30-077R Zack: "When Zack enters the field, if you don't control a Job SOLDIER other than Zack,
	// you pay 《3》 or put Zack into the Break Zone." (Board behaviour.)
	//
	// "You pay 《3》 or …" is Opus 30's wording of "if you don't pay 《3》, …": the same payer, deciding
	// the same way. The CPU pays whenever it can afford to.
	// =========================================================================================

	private static final String ZACK_30_077R = "When Zack enters the field, if you don't control a Job SOLDIER other "
			+ "than Zack, you pay 《3》 or put Zack into the Break Zone.";

	/** Zack on P2's field beside {@code backups} Backups and {@code allies}; his gate then resolves. */
	private static CardData zackResolvesBeside(MainWindow mw, int backups, CardData... allies) {
		CardData zack = makeTextCard("Zack", "Lightning", "Forward", 1, 8000, "SOLDIER", ZACK_30_077R);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, zack);
		for (int i = 0; i < backups; i++) TestCards.placeP2Backup(mw, TestCards.makeBackup("Aide " + i, "Lightning", 2));
		for (CardData ally : allies) {
			mw.suppressAutoAbilityForNextCards = 1;
			placeP2Forward(mw, ally);
		}
		resolveAutoAs(mw, false, zack, 0);
		return zack;
	}

	@Test
	void zackGoesToTheBreakZoneWhenNothingCanPay() {
		MainWindow mw = new MainWindow();
		CardData zack = zackResolvesBeside(mw, 0);
		assertTrue(mw.gameState.getP2BreakZone().contains(zack));
	}

	@Test
	void zackStaysWhenItsControllerPays() {
		MainWindow mw = new MainWindow();
		CardData zack = zackResolvesBeside(mw, 3);
		assertTrue(mw.p2ForwardCards.contains(zack));
		for (CardState s : mw.p2BackupStates)
			if (s != null) assertEquals(CardState.DULL, s, "the 《3》");
	}

	@Test
	void zackAsksNothingBesideAnotherSoldier() {
		MainWindow mw = new MainWindow();
		CardData zack = zackResolvesBeside(mw, 0, makeJobCard("Cloud", "Wind", "Forward", "SOLDIER"));
		assertTrue(mw.p2ForwardCards.contains(zack), "the gate is shut, so there is nothing to pay");
	}

	@Test
	void aSoldierBackupShutsZacksGateToo() {
		// "a Job SOLDIER" names no card type, so a Backup counts. One Backup cannot raise 《3》, so
		// had the gate stayed open he would have gone to the Break Zone.
		MainWindow mw = new MainWindow();
		TestCards.placeP2Backup(mw, makeJobCard("Kunsel", "Lightning", "Backup", "SOLDIER"));
		CardData zack = zackResolvesBeside(mw, 0);
		assertTrue(mw.p2ForwardCards.contains(zack));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "nothing was paid");
	}

	@Test
	void anOpponentsSoldierLeavesZacksGateOpen() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeJobCard("Cloud", "Wind", "Forward", "SOLDIER"));
		CardData zack = zackResolvesBeside(mw, 0);
		assertTrue(mw.gameState.getP2BreakZone().contains(zack), "\"you control\": a SOLDIER across the table is not his");
	}

	// 30-077R Zack's second auto ability: "When Zack enters the field, choose 1 Forward. Deal it 4000
	// damage." Read off the printed text as a whole, so the two triggers are told apart by position.

	private static final String ZACK_30_077R_FULL = ZACK_30_077R
			+ "[[br]]When Zack enters the field, choose 1 Forward. Deal it 4000 damage.";

	private static CardData zack30() {
		return dealt("Zack", "Lightning", "Forward", 1, 8000, "SOLDIER", "VII", ZACK_30_077R_FULL);
	}

	@Test
	void zacksPrintedTextIsTwoSeparateArrivalTriggers() {
		List<AutoAbility> autos = zack30().autoAbilities();
		assertEquals(2, autos.size());
		assertEquals("enters the field", autos.get(0).trigger());
		assertEquals("enters the field", autos.get(1).trigger());
		assertTrue(autos.get(0).effectText().startsWith("if you don't control a Job SOLDIER"));
		assertEquals("choose 1 Forward. Deal it 4000 damage.", autos.get(1).effectText());
	}

	@Test
	void zacksArrivalDeals4000DamageToTheChosenForward() {
		MainWindow broken = new MainWindow();
		CardData four = makeForward("Four", "Fire", 2, 4000);
		placeP1Forward(broken, four);
		resolveAutoAs(broken, false, zack30(), 1);
		assertTrue(broken.gameState.getP1BreakZone().contains(four), "4000 damage breaks a 4000-power Forward");

		MainWindow survives = new MainWindow();
		CardData five = makeForward("Five", "Fire", 3, 5000);
		placeP1Forward(survives, five);
		resolveAutoAs(survives, false, zack30(), 1);
		assertTrue(survives.p1ForwardCards.contains(five));
		assertEquals(4000, survives.p1ForwardDamage.get(0), "and leaves a 5000-power one standing with it");
	}

	// =========================================================================================
	// 30-076L Cloud: "When Cloud enters the field, Cloud gains "Cloud cannot be broken." until the
	// end of your opponent's turn. / At the beginning of Main Phase 1 during each of your turns, you
	// may play 1 Character of cost 3 or less from your hand onto the field. / Punisher Mode 《S》:
	// Choose 1 of your opponent's abilities that is choosing Cloud. Cancel its effect. Cloud deals
	// your opponent 1 point of damage." (Board behaviour.)
	//
	// The shield is 29-058R Ardyn's, tested in full with him. Punisher Mode is a cancel before it is
	// damage: it cannot be used without an opposing ability choosing Cloud on the Stack, it cancels
	// that one only, and the point of damage follows.
	// =========================================================================================

	private static final String CLOUD_30_076L = "When Cloud enters the field, Cloud gains \"Cloud cannot be broken.\" "
			+ "until the end of your opponent's turn.[[br]]At the beginning of Main Phase 1 during each of your turns, "
			+ "you may play 1 Character of cost 3 or less from your hand onto the field.[[br]][[s]]Punisher Mode[[/]] "
			+ "《S》: Choose 1 of your opponent's abilities that is choosing Cloud. Cancel its effect. Cloud deals your "
			+ "opponent 1 point of damage.";

	private static CardData cloud30() {
		return dealt("Cloud", "Lightning", "Forward", 4, 9000, "Rider", "VII", CLOUD_30_076L);
	}

	/** {@link #cloud30} on P1's field, his arrival trigger held back, and another Cloud in hand for his 《S》. */
	private static CardData cloudOnP1Field(MainWindow mw) {
		CardData cloud = cloud30();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP1Forward(mw, cloud);
		CardData spare = makeForward("Cloud", "Wind", 2, 5000);
		mw.gameState.getIdentity().put(spare, true);
		mw.gameState.getP1Hand().add(spare);
		return cloud;
	}

	/** {@link #cloud30} on P2's field, his arrival trigger held back, with {@code hand} in P2's hand. */
	private static CardData cloudOnP2FieldHolding(MainWindow mw, CardData... hand) {
		CardData cloud = cloud30();
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, cloud);
		for (CardData c : hand) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
		return cloud;
	}

	private static boolean canUsePunisherMode(MainWindow mw, CardData cloud) {
		return mw.canActivateAbility(cloud.actionAbilities().get(0), false, CardState.ACTIVE, 0, cloud, true);
	}

	@Test
	void cloudsTextIsTwoAutoAbilitiesAndASpecialThatCancels() {
		CardData cloud = cloud30();
		assertEquals(List.of("enters the field", "beginning of main phase 1"),
				cloud.autoAbilities().stream().map(AutoAbility::trigger).toList());
		ActionAbility punisher = cloud.actionAbilities().get(0);
		assertTrue(punisher.isSpecial());
		assertEquals("Punisher Mode", punisher.abilityName());
		assertEquals("CancelOpponentAbilityChoosingSelf", ActionResolver.matchedPatternName(punisher.effectText(), cloud),
				"a cancel, not a point of damage on its own");
		assertEquals("CancelOpponentAbilityChoosingSelf + DealPlayerDamageToOpponent",
				ActionResolver.fullDescription(punisher.effectText(), cloud));
	}

	@Test
	void cloudCannotBeBrokenUntilTheEndOfHisOpponentsTurn() {
		MainWindow mw = new MainWindow();
		CardData cloud = cloudOnP1Field(mw);
		resolveAutoAs(mw, true, cloud, 0);
		int idx = mw.p1ForwardCards.indexOf(cloud);

		mw.p1ForwardTempTraits.forEach(EnumSet::clear);
		assertTrue(mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN), "his own end phase does not end it");

		mw.turnPhases().runEndPhase(false, () -> { });
		assertFalse(mw.effectiveP1HasTrait(idx, CardData.Trait.CANNOT_BE_BROKEN), "his opponent's does");
	}

	@Test
	void atHisMainPhase1CloudPlaysACharacterOfCostThreeOrLess() {
		MainWindow mw = new MainWindow();
		CardData four   = makeForward("Four", "Fire", 4, 8000);
		CardData backup = makePlainBackup("Three", "Lightning", 3);
		cloudOnP2FieldHolding(mw, four, backup);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(false);
		resolveStack(mw);

		assertSame(backup, mw.p2BackupCards[0], "a Backup is a Character too");
		assertEquals(List.of(four), mw.gameState.getP2Hand(), "cost 4 is more than 3");
	}

	@Test
	void cloudPlaysNothingAtHisOpponentsMainPhase1() {
		MainWindow mw = new MainWindow();
		CardData backup = makePlainBackup("Three", "Lightning", 3);
		cloudOnP2FieldHolding(mw, backup);

		// What the start of P1's Main Phase 1 fires: P1's own triggers, and both sides' each-turn ones.
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(true);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1EachTurn();
		resolveStack(mw);

		assertEquals(List.of(backup), mw.gameState.getP2Hand(), "\"during each of your turns\"");
	}

	@Test
	void punisherModeNeedsAnOpposingAbilityThatIsChoosingCloud() {
		MainWindow mw = new MainWindow();
		CardData cloud = cloudOnP1Field(mw);                        // P1 idx 0
		placeP1Forward(mw, makeForward("Tifa", "Earth", 3, 7000));  // P1 idx 1
		assertFalse(canUsePunisherMode(mw, cloud), "nothing on the Stack");

		p2AbilityChoosing(mw, p1Fwd(1));
		assertFalse(canUsePunisherMode(mw, cloud), "choosing Tifa, not Cloud");

		ActionAbility deal = CardData.parseActionAbilities("《1》: Choose 1 Forward. Deal it 5000 damage.").get(0);
		mw.gameState.pushStack(new StackEntry(makeForward("Ally", "Fire", 3, 7000), deal, true, 0, List.of(p1Fwd(0))));
		assertFalse(canUsePunisherMode(mw, cloud), "his own side's ability is not his opponent's");

		mw.gameState.pushStack(summonChoosing(makeSummon("Ramuh", "Lightning", 3, ""), false, p1Fwd(0)));
		assertFalse(canUsePunisherMode(mw, cloud), "a Summon is not an ability");

		p2AbilityChoosing(mw, p1Fwd(1), p1Fwd(0));
		assertTrue(canUsePunisherMode(mw, cloud), "choosing Cloud among others is still choosing Cloud");
	}

	@Test
	void punisherModeCancelsTheAbilityChoosingCloudAndDealsOnePointOfDamage() {
		MainWindow mw = new MainWindow();
		CardData cloud = cloudOnP1Field(mw);                        // P1 idx 0
		placeP1Forward(mw, makeForward("Tifa", "Earth", 3, 7000));  // P1 idx 1
		stackP2Deck(mw, makeForward("Top", "Wind", 2, 5000));
		StackEntry atTifa  = p2AbilityChoosing(mw, p1Fwd(1));
		StackEntry atCloud = p2AbilityChoosing(mw, p1Fwd(0));

		ActionResolver.parse(cloud.actionAbilities().get(0).effectText(), cloud).accept(mw.buildGameContext(true));

		// A cancelled entry on top of the Stack is taken off as soon as the Stack is next shown,
		// which the point of damage does, so the cancel is read off what it left behind.
		assertTrue(mw.gameState.getStack().stream().noneMatch(e -> e == atCloud), "the ability choosing Cloud is gone");
		assertEquals(0, mw.p1ForwardDamage.get(0), "without dealing Cloud its 5000 damage");
		assertTrue(mw.gameState.getStack().stream().anyMatch(e -> e == atTifa),
				"only an ability choosing Cloud is in reach: Tifa's still waits to resolve");
		assertFalse(mw.cancelledStackEntries.contains(atTifa));
		assertEquals(1, mw.gameState.getP2DamageZone().size(), "Cloud deals your opponent 1 point of damage");
	}

	// =========================================================================================
	// What stands in front of "[Name] deals your opponent N point(s) of damage". (Board behaviour.)
	//
	// 13-119L Sophie: "At the end of each of your turns, if Sophie has 10000 power or more, draw 1
	//   card and Sophie deals your opponent 1 point of damage."
	// 7-010L Jecht: "When Jecht enters the field, if you have at least 2 points of damage more than
	//   your opponent, Jecht deals your opponent 1 point of damage."
	// 21-133S Tidus: "When a Forward opponent controls is returned from the field to its owner's
	//   hand, draw 1 card and gain 《C》."
	//
	// The damage reading takes no subject but its own card's name, so a condition or a second
	// effect cannot pass for the dealer. Each condition has a gate of its own, and "draw N card(s)
	// and …" reads both halves or neither.
	// =========================================================================================

	private static final String SOPHIE_13_119L = "For each Earth Forward other than Sophie you control, Sophie gains "
			+ "+2000 power.[[br]]For each Water Forward other than Sophie you control, Sophie gains +2000 power.[[br]]"
			+ "At the end of each of your turns, if Sophie has 10000 power or more, draw 1 card and Sophie deals your "
			+ "opponent 1 point of damage.";
	private static final String JECHT_7_010L = "If you have received 4 points of damage or more, the cost for playing "
			+ "Jecht onto the field is reduced by 4.[[br]]When Jecht enters the field, if you have at least 2 points of "
			+ "damage more than your opponent, Jecht deals your opponent 1 point of damage.";
	private static final String TIDUS_21_133S = "[[ex]]EX BURST[[/]] When Tidus enters the field, choose 1 Forward "
			+ "opponent controls. Return it to its owner's hand.[[br]]When a Forward opponent controls is returned from the "
			+ "field to its owner's hand, draw 1 card and gain 《C》. This effect will trigger only once per turn.";

	private static CardData sophie13() {
		return dealt("Sophie", "Earth/Water", "Forward", 2, 4000, "Monk", "MOBIUS", SOPHIE_13_119L);
	}

	/** {@code sophie} on {@code isP1}'s field beside {@code earthAllies} other Earth Forwards, each +2000 to her. */
	private static void seatSophie(MainWindow mw, boolean isP1, CardData sophie, int earthAllies) {
		List<CardData> cards = new ArrayList<>(List.of(sophie));
		for (int i = 0; i < earthAllies; i++) cards.add(makeForward("Ally " + i, "Earth", 2, 5000));
		for (CardData c : cards) {
			if (isP1) placeP1Forward(mw, c);
			else      placeP2Forward(mw, c);
		}
	}

	/** P2's Sophie beside {@code earthAllies} other Earth Forwards; her end-of-turn ability then resolves. */
	private static MainWindow sophieResolvesBeside(int earthAllies) {
		MainWindow mw = new MainWindow();
		CardData sophie = sophie13();
		seatSophie(mw, false, sophie, earthAllies);
		stackP2Deck(mw, makeForward("Drawn", "Wind", 2, 5000));
		stackP1Deck(mw, makeForward("Flipped", "Wind", 2, 5000));
		resolveAutoAs(mw, false, sophie, 0);
		return mw;
	}

	@Test
	void sophieDrawsAndDealsOneDamageAtTenThousandPower() {
		MainWindow mw = sophieResolvesBeside(3);   // 4000 + 3 × 2000
		assertEquals(1, mw.gameState.getP2Hand().size(), "draw 1 card");
		assertEquals(1, mw.gameState.getP1DamageZone().size(), "and Sophie deals your opponent 1 point of damage");
	}

	@Test
	void sophieDoesNeitherBelowTenThousandPower() {
		MainWindow mw = sophieResolvesBeside(2);   // 8000
		assertTrue(mw.gameState.getP2Hand().isEmpty(), "the draw is under the condition too");
		assertTrue(mw.gameState.getP1DamageZone().isEmpty());
	}

	@Test
	void sophieAsksAboutHerOwnPowerNotAnOpposingSophies() {
		// Two copies of one printing are equal records; the gate finds her by identity.
		MainWindow mw = new MainWindow();
		CardData theirs = sophie13();
		CardData mine   = sophie13();
		seatSophie(mw, true, theirs, 3);    // P1's Sophie at 10000
		seatSophie(mw, false, mine, 0);     // P2's at 4000
		stackP2Deck(mw, makeForward("Drawn", "Wind", 2, 5000));
		stackP1Deck(mw, makeForward("Flipped", "Wind", 2, 5000));

		resolveAutoAs(mw, false, mine, 0);

		assertTrue(mw.gameState.getP2Hand().isEmpty());
		assertTrue(mw.gameState.getP1DamageZone().isEmpty());
	}

	/** P2's Jecht arriving with P2 on {@code own} points of damage and P1 on {@code theirs}. */
	private static MainWindow jechtArrivesAt(int own, int theirs) {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < own; i++)    mw.gameState.getP2DamageZone().add(makeForward("P2 Damage " + i, "Fire", 2, 5000));
		for (int i = 0; i < theirs; i++) mw.gameState.getP1DamageZone().add(makeForward("P1 Damage " + i, "Fire", 2, 5000));
		stackP1Deck(mw, makeForward("Flipped", "Wind", 2, 5000));
		resolveAutoAs(mw, false, dealt("Jecht", "Fire", "Forward", 5, 9000, "Guardian", "DFF", JECHT_7_010L), 0);
		return mw;
	}

	@Test
	void jechtsArrivalIsHisOnlyAutoAbility() {
		List<AutoAbility> autos = dealt("Jecht", "Fire", "Forward", 5, 9000, "Guardian", "DFF", JECHT_7_010L).autoAbilities();
		assertEquals(1, autos.size(), "the cost reduction is not an auto ability");
		assertEquals("enters the field", autos.get(0).trigger());
	}

	@Test
	void jechtDealsOneDamageWithALeadOfTwoOrMore() {
		assertEquals(2, jechtArrivesAt(3, 1).gameState.getP1DamageZone().size(), "a lead of exactly 2");
		assertEquals(2, jechtArrivesAt(5, 1).gameState.getP1DamageZone().size(), "a lead of 4");
	}

	@Test
	void jechtDealsNothingWithALeadOfLessThanTwo() {
		assertEquals(1, jechtArrivesAt(2, 1).gameState.getP1DamageZone().size(), "a lead of 1");
		assertEquals(3, jechtArrivesAt(1, 3).gameState.getP1DamageZone().size(), "behind");
		assertEquals(0, jechtArrivesAt(0, 0).gameState.getP1DamageZone().size(), "level");
	}

	@Test
	void tidusDrawsAndGainsACrystalWhenAnOpposingForwardIsReturned() {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Drawn", "Wind", 2, 5000));
		int crystals = mw.gameState.getP2Crystals();

		resolveAutoAs(mw, false, dealt("Tidus", "Wind", "Forward", 5, 9000, "Guardian/Blitzballer", "DFF", TIDUS_21_133S), 1);

		assertEquals(1, mw.gameState.getP2Hand().size(), "draw 1 card");
		assertEquals(crystals + 1, mw.gameState.getP2Crystals(), "and gain 《C》");
	}

	@Test
	void theDamageReadingTakesACardNameAsTheDealer() {
		CardData sophie = makeForward("Sophie", "Earth", 2, 4000);
		assertEquals("DealPlayerDamageToOpponent",
				ActionResolver.matchedPatternName("Sophie deals your opponent 1 point of damage.", sophie));
		assertEquals("DealPlayerDamageToOpponent",
				ActionResolver.matchedPatternName("Sophie also deals your opponent 1 point of damage.", sophie),
				"19-138S Lightning's \"also\" is not part of the name");
		assertNotNull(ActionResolver.parse("Bahamut deals your opponent 1 point of damage.", sophie),
				"an auto-ability copied onto another card resolves with that card as its source");
		assertNull(ActionResolver.parse("if Sophie is singing, Sophie deals your opponent 1 point of damage.", sophie),
				"an unread condition leaves the sentence unread rather than dropped");
	}

	@Test
	void whatStandsInFrontOfTheDamageIsNoDealer() {
		CardData sophie = makeForward("Sophie", "Earth", 2, 4000);
		assertFalse(ActionResolverDamage.namesTheDealer("draw 1 card and Sophie", sophie));
		assertFalse(ActionResolverDamage.namesTheDealer("Draw 1 card and Sophie", sophie), "a clause, capitalised or not");
		assertFalse(ActionResolverDamage.namesTheDealer("Cloud. Cancel its effect. Cloud", sophie));
		assertFalse(ActionResolverDamage.namesTheDealer(
				"if you have at least 2 points of damage more than your opponent, Jecht", sophie));

		for (String name : List.of("Warrior of Light", "Semblance of a Lion", "Man in Black",
				"White Tiger l'Cie Qun'mi", "Ifrit (XVI)", "Balthier & Fran"))
			assertTrue(ActionResolverDamage.namesTheDealer(name, sophie), name);

		// A name with clause punctuation in it is read as one only as its own card's.
		CardData wroth = makeForward("Adrammelech, the Wroth", "Fire", 6, 9000);
		assertFalse(ActionResolverDamage.namesTheDealer("Adrammelech, the Wroth", sophie));
		assertTrue(ActionResolverDamage.namesTheDealer("Adrammelech, the Wroth", wroth));
	}

	@Test
	void aDrawJoinedToAnEffectItCannotReadIsNotADrawOnItsOwn() {
		CardData any = makeForward("Any", "Wind", 2, 5000);
		assertNull(ActionResolver.parse("Draw 1 card and sing a song.", any));
		assertNull(ActionResolver.parse("Draw 2 cards and sing a song.", any), "\"cards\" cannot back off to \"card\"");
		assertEquals("DrawCards", ActionResolver.matchedPatternName("Draw 2 cards.", any));
	}

	@Test
	void theSelfDamageConditionDoesNotReadItsOwnOpposite() {
		assertEquals(new DamageInsteadCondition.YouReceivedDamageAtLeast(6),
				ActionResolver.parseDamageInsteadCondition("you have received 6 points of damage or more"));
		assertEquals(new DamageInsteadCondition.YouReceivedDamageAtLeast(6),
				ActionResolver.parseDamageInsteadCondition("you have received 6 points of damage"), "16-140S Sin's bare form");
		assertNull(ActionResolver.parseDamageInsteadCondition("you have received 5 points of damage or less"),
				"a ceiling is not a floor");

		// The ceilings the corpus prints have gates of their own: 16-020L Luso, 18-078R Cindy,
		// 25-005H Ace, 29-013H Bahamut.
		assertEquals("IfSelfDamageAtMost", ActionResolver.matchedPatternName(
				"if you have received 5 points of damage or less, draw 1 card.", makeForward("Luso", "Fire", 3, 7000)));
		assertEquals("IfOpponentDamageAtMost", ActionResolver.matchedPatternName(
				"if your opponent has received 5 points of damage or less, Ace deals your opponent 1 point of damage.",
				makeForward("Ace", "Fire", 3, 7000)));
	}

	// =========================================================================================
	// A condition on the opponent's hand in front of an effect that reads on its own. (Board
	// behaviour.)
	//
	// 19-033C Lean: "When Lean enters the field, if your opponent has 1 card or less in their hand,
	//   you may search for 1 card and add it to your hand."
	// 8-034R Scale Toad: "At the end of your opponent's turn, if your opponent has 2 cards or more in
	//   his/her hand, your opponent discards 1 card from his/her hand." 25-022C Edward prints the
	//   same gate at 3.
	//
	// The two hand gates are dispatched ahead of the search and discard readers, which take the
	// effect with find() and would run it whatever the hand held.
	// =========================================================================================

	private static final String LEAN_19_033C = "When Lean enters the field, if your opponent has 1 card or less in "
			+ "their hand, you may search for 1 card and add it to your hand.";
	private static final String SCALE_TOAD_8_034R = "At the end of your opponent's turn, if your opponent has 2 cards "
			+ "or more in his/her hand, your opponent discards 1 card from his/her hand.";
	private static final String EDWARD_25_022C = "When Edward enters the field, choose up to 2 Characters opponent "
			+ "controls. If your opponent has 1 card or less in their hand, dull them and Freeze them.[[br]]When Edward "
			+ "enters the field, if your opponent has 3 cards or more in their hand, your opponent discards 1 card.";

	/**
	 * Lean's arrival against a mocked board: the opponent holds {@code oppHand} cards and every "you
	 * may" is taken. Not a board test — the CPU declines every optional effect, so a CPU Lean would
	 * search nothing either way and could not tell a met condition from a declined search.
	 */
	private static GameContext leanResolvesAgainst(int oppHand) {
		CardData lean = dealt("Lean", "Ice", "Backup", 3, 0, "Scientist", "TYPE-0", LEAN_19_033C);
		GameContext ctx = mock(GameContext.class);
		when(ctx.opponentHandSize()).thenReturn(oppHand);
		when(ctx.promptYouMay(anyString())).thenReturn(true);
		ActionResolver.parse(lean.autoAbilities().get(0).effectText(), lean).accept(ctx);
		return ctx;
	}

	@Test
	void leanSearchesWhileTheOpponentHoldsOneCardOrNone() {
		assertTrue(searched(leanResolvesAgainst(1)), "1 card or less");
		assertTrue(searched(leanResolvesAgainst(0)));
	}

	@Test
	void leanDoesNotSearchAgainstTwoCards() {
		GameContext ctx = leanResolvesAgainst(2);
		assertFalse(searched(ctx));
		verify(ctx, never()).promptYouMay(anyString());
	}

	// =========================================================================================
	// A condition on the size of a hand is asked as the ability triggers, and again as it resolves
	// (rule 11.8.13). (Board behaviour.) One that fails as it triggers never goes on the Stack, so
	// emptying a hand in response cannot turn it on.
	//
	// Every printing that opens on one: 10-026C Bard, 10-080H Basch, 15-041L Lightning, 17-029L
	// Xezat, 19-033C Lean, 22-025C Cloud of Darkness, 23-023H Anima, 25-022C Edward, 8-034R Scale
	// Toad, 30-018C Blue Mage; and 13-028L Physalis, whose select menu asks it as well.
	// =========================================================================================

	private static final String BARD_10_026C =
			"When Bard enters the field, if your opponent has no cards in his/her hand, draw 1 card.";

	/** A board with a P2 deck to draw from, {@code p1Hand} cards in P1's hand and {@code p2Hand} in P2's. */
	private static MainWindow handGateBoard(int p1Hand, int p2Hand) {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 5; i++) {
			CardData c = makeForward("Deck " + i, "Ice", 2, 5000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addLast(c);
		}
		fillHand(mw, true, p1Hand);
		fillHand(mw, false, p2Hand);
		return mw;
	}

	/** How many entries P2's {@code name} puts on the Stack as they enter, each player holding what is given. */
	private static int entersWithHands(String name, String text, int p1Hand, int p2Hand) {
		MainWindow mw = handGateBoard(p1Hand, p2Hand);
		placeP2Forward(mw, makeForwardWithText(name, "Ice", 3, 7000, text));
		return mw.gameState.stackSize();
	}

	@Test
	void anEntersAbilityGatedOnAHandDoesNotTriggerWhenTheConditionFails() {
		assertEquals(1, entersWithHands("Bard", BARD_10_026C, 0, 3), "no cards");
		assertEquals(0, entersWithHands("Bard", BARD_10_026C, 1, 3));

		String cloud = "When Cloud of Darkness enters the field, if your opponent has 2 cards or less in their hand, "
				+ "your opponent selects 1 Forward they control. Put it into the Break Zone.";
		assertEquals(1, entersWithHands("Cloud of Darkness", cloud, 2, 0), "2 cards or less");
		assertEquals(0, entersWithHands("Cloud of Darkness", cloud, 3, 0));

		assertEquals(1, entersWithHands("Lean", LEAN_19_033C, 1, 0), "1 card or less");
		assertEquals(0, entersWithHands("Lean", LEAN_19_033C, 2, 0));

		String xezat = "When Xezat enters the field, if your opponent has 3 or more cards in their hand, your opponent "
				+ "reveals their hand. Select 1 card in their hand other than a Backup. Your opponent discards this card.";
		assertEquals(1, entersWithHands("Xezat", xezat, 3, 0), "3 or more cards");
		assertEquals(0, entersWithHands("Xezat", xezat, 2, 0));

		String blueMage = "When Blue Mage enters the field, if you have no cards in your hand, your opponent discards 1 card.";
		assertEquals(1, entersWithHands("Blue Mage", blueMage, 4, 0), "the hand of the ability's own controller");
		assertEquals(0, entersWithHands("Blue Mage", blueMage, 0, 1));

		String anima = "When Anima, Eikon of Eikons enters the field, if both you and your opponent have no cards in hand, "
				+ "dull and Freeze all the Characters opponent controls.";
		assertEquals(1, entersWithHands("Anima, Eikon of Eikons", anima, 0, 0));
		assertEquals(0, entersWithHands("Anima, Eikon of Eikons", anima, 1, 0), "both hands");
		assertEquals(0, entersWithHands("Anima, Eikon of Eikons", anima, 0, 1), "both hands");
	}

	@Test
	void edwardsSecondAbilityAloneWaitsOnTheHand() {
		// The first makes its choice whatever the hand holds; only the second opens on a condition.
		assertEquals(2, entersWithHands("Edward", EDWARD_25_022C, 3, 0), "3 cards or more");
		assertEquals(1, entersWithHands("Edward", EDWARD_25_022C, 2, 0));
	}

	/** Entries on the Stack once {@code phase} has fired for P2's {@code name}. */
	private static int phaseWithHands(String name, String text, int p1Hand, int p2Hand, Consumer<MainWindow> phase) {
		MainWindow mw = handGateBoard(p1Hand, p2Hand);
		placeP2Forward(mw, makeForwardWithText(name, "Ice", 3, 7000, text));
		phase.accept(mw);
		return mw.gameState.stackSize();
	}

	@Test
	void aPhaseAbilityGatedOnAHandDoesNotTriggerWhenTheConditionFails() {
		Consumer<MainWindow> endOfP2s = mw -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		assertEquals(1, phaseWithHands("Lightning", LIGHTNING_TEXT, 0, 0, endOfP2s));
		assertEquals(0, phaseWithHands("Lightning", LIGHTNING_TEXT, 1, 0, endOfP2s), "each player's hand");
		assertEquals(0, phaseWithHands("Lightning", LIGHTNING_TEXT, 0, 1, endOfP2s), "each player's hand");

		Consumer<MainWindow> endOfP1s = mw -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(true);
		assertEquals(1, phaseWithHands("Scale Toad", SCALE_TOAD_8_034R, 2, 0, endOfP1s), "2 cards or more");
		assertEquals(0, phaseWithHands("Scale Toad", SCALE_TOAD_8_034R, 1, 0, endOfP1s));

		String basch = "At the beginning of the Attack Phase during each of your turns, if you have 2 or more cards in "
				+ "your hand, Basch gains Brave until the end of the turn. If you have 4 or more cards in your hand, "
				+ "Basch also gains +2000 power until the end of the turn.";
		Consumer<MainWindow> attack = mw -> mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
		assertEquals(0, phaseWithHands("Basch", basch, 5, 1, attack), "his controller's hand");
		assertEquals(1, phaseWithHands("Basch", basch, 0, 2, attack), "the lower of his two conditions is enough");
		assertEquals(1, phaseWithHands("Basch", basch, 0, 4, attack));
	}

	@Test
	void aHandEmptiedInResponseTurnsNothingOnAndOneRefilledTurnsItOff() {
		MainWindow late = handGateBoard(1, 0);
		placeP2Forward(late, makeForwardWithText("Bard", "Ice", 3, 7000, BARD_10_026C));
		late.gameState.getP1Hand().clear();
		resolveStack(late);
		assertEquals(0, late.gameState.getP2Hand().size(), "P1 held a card as Bard entered");

		MainWindow refilled = handGateBoard(0, 0);
		placeP2Forward(refilled, makeForwardWithText("Bard", "Ice", 3, 7000, BARD_10_026C));
		assertEquals(1, refilled.gameState.stackSize());
		fillHand(refilled, true, 1);
		resolveStack(refilled);
		assertEquals(0, refilled.gameState.getP2Hand().size(), "asked again as it resolves");

		MainWindow empty = handGateBoard(0, 0);
		placeP2Forward(empty, makeForwardWithText("Bard", "Ice", 3, 7000, BARD_10_026C));
		resolveStack(empty);
		assertEquals(1, empty.gameState.getP2Hand().size(), "met both times");
	}

	/** {@code card} in {@code isP1}'s hand behind {@code others} more, the other player holding 1. */
	private static MainWindow lastInHand(CardData card, boolean isP1, int others) {
		MainWindow mw = handGateBoard(isP1 ? others : 1, isP1 ? 1 : others);
		mw.gameState.getIdentity().put(card, isP1);
		(isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(card);
		return mw;
	}

	@Test
	void theCardPlayedHasLeftItsHandBeforeTheHandIsCounted() {
		CardData blueMage = makeForwardWithText("Blue Mage", "Fire", 2, 7000, "When Blue Mage enters the field, if you "
				+ "have no cards in your hand, your opponent discards 1 card.");
		String fails = "its condition is not met, so it does not trigger";

		MainWindow played = lastInHand(blueMage, false, 0);
		played.buildGameContext(false).playSourceFromHandOntoField(blueMage);
		assertEquals(1, played.gameState.stackSize(), "put onto the field by an effect");

		for (boolean isP1 : new boolean[] { true, false }) {
			// Cast with the only other card in hand discarded for its 2 CP.
			MainWindow cast = lastInHand(blueMage, isP1, 1);
			cast.executePlay(isP1, blueMage, 1, List.of(0), List.of(), Map.of());
			assertEquals(List.of(blueMage), isP1 ? cast.p1ForwardCards : cast.p2ForwardCards);
			assertFalse(cast.gameLogText().contains(fails), "the last card, cast by " + (isP1 ? "P1" : "P2"));

			MainWindow holding = lastInHand(blueMage, isP1, 2);
			holding.executePlay(isP1, blueMage, 2, List.of(0), List.of(), Map.of());
			assertTrue(holding.gameLogText().contains(fails), "one card is still held by " + (isP1 ? "P1" : "P2"));
		}
	}

	// =========================================================================================
	// "If you have cast N or more cards this turn" is asked as the ability triggers, and again as
	// it resolves (rule 11.8.13). (Board behaviour.) A Summon cast in response raises the count too
	// late to turn the ability on.
	//
	// Every printing that opens on it: 12-037L Ashe, 13-036R Eight, 14-052C Fran, 15-061H Lehko
	// Habhoka ("3 or 4", and "5 or more"), 16-048H Zidane, 17-063R Luso (at 3 and at 7), 21-042H Vaan.
	// =========================================================================================

	private static final String FRAN_14_052C =
			"When Fran enters the field, if you have cast 3 or more cards this turn, draw 1 card.";

	/** P2's {@code name} arriving on a turn P2 has cast {@code cast} cards, their own cast among them. */
	private static MainWindow arrivesHavingCast(String name, String text, int cast) {
		MainWindow mw = handGateBoard(0, 0);
		mw.turn(false).cardsCastThisTurn = cast;
		mw.turn(true).cardsCastThisTurn  = 9;   // P1's casts are not P2's
		placeP2Forward(mw, makeForwardWithText(name, "Wind", 3, 7000, text));
		return mw;
	}

	@Test
	void anEntersAbilityGatedOnCastsDoesNotTriggerShortOfThem() {
		assertEquals(0, arrivesHavingCast("Fran", FRAN_14_052C, 2).gameState.stackSize());
		assertEquals(1, arrivesHavingCast("Fran", FRAN_14_052C, 3).gameState.stackSize());
		assertEquals(1, arrivesHavingCast("Fran", FRAN_14_052C, 6).gameState.stackSize(), "or more");

		String eight = "When Eight enters the field, if you have cast 2 or more cards this turn, Eight gains Haste until "
				+ "the end of the turn.";
		assertEquals(0, arrivesHavingCast("Eight", eight, 1).gameState.stackSize());
		assertEquals(1, arrivesHavingCast("Eight", eight, 2).gameState.stackSize());

		String luso = "When Luso enters the field, if you have cast 3 or more cards this turn, draw 1 card.[[br]]When Luso "
				+ "enters the field, if you have cast 7 or more cards this turn, deal 8000 damage to all the Forwards "
				+ "opponent controls.";
		assertEquals(0, arrivesHavingCast("Luso", luso, 2).gameState.stackSize());
		assertEquals(1, arrivesHavingCast("Luso", luso, 6).gameState.stackSize(), "the first ability alone");
		assertEquals(2, arrivesHavingCast("Luso", luso, 7).gameState.stackSize(), "each on its own count");
	}

	@Test
	void aCastInResponseDoesNotTurnAnAbilityOn() {
		MainWindow late = arrivesHavingCast("Fran", FRAN_14_052C, 2);
		late.noteCardCast(makeSummon("Response", "Wind", 1, "Draw 1 card."), false);
		resolveStack(late);
		assertTrue(late.gameState.getP2Hand().isEmpty(), "two cast as she entered");

		MainWindow met = arrivesHavingCast("Fran", FRAN_14_052C, 3);
		resolveStack(met);
		assertEquals(1, met.gameState.getP2Hand().size());
	}

	@Test
	void theCardCastCountsItselfBeforeItsAbilityAsks() {
		CardData fran = makeForwardWithText("Fran", "Fire", 2, 7000, FRAN_14_052C);
		for (boolean isP1 : new boolean[] { true, false }) {
			for (int before : new int[] { 1, 2 }) {
				MainWindow mw = lastInHand(fran, isP1, 1);
				mw.turn(isP1).cardsCastThisTurn = before;
				mw.executePlay(isP1, fran, 1, List.of(0), List.of(), Map.of());
				assertEquals(before + 1 < 3, mw.gameLogText().contains("its condition is not met, so it does not trigger"),
						(isP1 ? "P1" : "P2") + " casts Fran after " + before);
			}
		}
	}

	/** The end of a turn P2 cast {@code cast} cards on, {@code name} on their field and nothing yet resolved. */
	private static MainWindow turnEndsHavingCast(String name, String text, int cast) {
		MainWindow mw = arrivesHavingCast(name, text, cast);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		return mw;
	}

	@Test
	void anEndOfTurnAbilityGatedOnCastsDoesNotTriggerOutsideThem() {
		String ashe = "At the end of each of your turns, if you have cast 3 or more cards this turn, draw 1 card.";
		assertEquals(0, turnEndsHavingCast("Ashe", ashe, 2).gameState.stackSize());
		assertEquals(1, turnEndsHavingCast("Ashe", ashe, 3).gameState.stackSize());

		// Lehko's two bands do not meet: at any count at most one of his abilities triggers.
		int[] entries = { 0, 0, 0, 1, 1, 1, 1 };
		for (int cast = 0; cast < entries.length; cast++)
			assertEquals(entries[cast], turnEndsHavingCast("Lehko Habhoka", LEHKO_15_061H, cast).gameState.stackSize(),
					cast + " cast");

		// "3 or 4" that is 5 by the time it resolves is met once and not twice; "5 or more" never triggered.
		MainWindow past = turnEndsHavingCast("Lehko Habhoka", LEHKO_15_061H, 4);
		CardData lehko = past.p2ForwardCards.get(0);
		past.noteCardCast(makeSummon("Response", "Wind", 1, "Draw 1 card."), false);
		resolveStack(past);
		assertEquals(List.of(lehko), past.p2ForwardCards, "he pays nothing and finds nothing");
	}

	// =========================================================================================
	// A condition on what has happened this turn is asked as the ability triggers, and again as it
	// resolves (rule 11.8.13). (Board behaviour.) A Forward broken once the turn has ended comes too
	// late to turn an end-of-turn ability on.
	//
	// Every printing that opens on one: 12-105L Yuna (a party formed), 30-040C Chocobo and 16-042R
	// Lasswell (an attack), 15-023R Werei (a discard you caused), 15-035H Setzer, 15-100R Ragelise and
	// 24-024R Shiva (XVI) (put from the field into the Break Zone), 20-129H Spiritus (《C》 paid).
	// =========================================================================================

	private static final String YUNA_12_105L_ENTERS =
			"When Yuna enters the field, if a Forward you controlled formed a party this turn, draw 2 cards.";
	private static final String SETZER_15_035H_END_OF_TURN = "At the end of each player's turn, if a Forward you "
			+ "controlled has been put from the field into the Break Zone this turn, gain 《C》.";

	/** {@code turn}'s turn, once {@code happened} has, with P2's {@code name} then arriving. */
	private static MainWindow arrivesAfter(String name, String text, GameState.Player turn, Consumer<MainWindow> happened) {
		MainWindow mw = handGateBoard(0, 0);
		mw.gameState.startFirstTurn(turn);
		happened.accept(mw);
		placeP2Forward(mw, makeForwardWithText(name, "Wind", 3, 7000, text));
		return mw;
	}

	@Test
	void anEntersAbilityGatedOnThisTurnDoesNotTriggerWithoutIt() {
		GameState.Player p1 = GameState.Player.P1, p2 = GameState.Player.P2;
		assertEquals(0, arrivesAfter("Yuna", YUNA_12_105L_ENTERS, p2, mw -> { }).gameState.stackSize());
		assertEquals(0, arrivesAfter("Yuna", YUNA_12_105L_ENTERS, p1,
				mw -> mw.turn(true).formedPartyThisTurn = true).gameState.stackSize(), "P1's party");
		MainWindow party = arrivesAfter("Yuna", YUNA_12_105L_ENTERS, p2, mw -> mw.turn(false).formedPartyThisTurn = true);
		assertEquals(1, party.gameState.stackSize());
		resolveStack(party);
		assertEquals(2, party.gameState.getP2Hand().size());

		Consumer<MainWindow> named  = mw -> mw.recordAttackDeclared(makeForward("Chocobo", "Wind", 2, 5000));
		Consumer<MainWindow> job    = mw -> mw.recordAttackDeclared(makeJobCard("Boko", "Wind", "Forward", "Chocobo"));
		Consumer<MainWindow> either = mw -> mw.recordAttackDeclared(makeForward("Steiner", "Water", 3, 7000));
		assertEquals(1, arrivesAfter("Chocobo", CHOCOBO_30_040C, p2, named).gameState.stackSize());
		assertEquals(1, arrivesAfter("Chocobo", CHOCOBO_30_040C, p2, job).gameState.stackSize());
		assertEquals(0, arrivesAfter("Chocobo", CHOCOBO_30_040C, p2, either).gameState.stackSize(), "no Chocobo attacked");
		assertEquals(0, arrivesAfter("Chocobo", CHOCOBO_30_040C, p1, named).gameState.stackSize(), "P1's Chocobo");
	}

	/** Breaks {@code count} Forwards of {@code isP1}'s on {@code mw}. */
	private static void breakForwardsOf(MainWindow mw, boolean isP1, int count) {
		for (int i = 0; i < count; i++) {
			CardData lost = makeForward("Lost " + i, "Fire", 2, 5000);
			mw.gameState.getIdentity().put(lost, isP1);
			if (isP1) { placeP1Forward(mw, lost); mw.breakP1Forward(mw.p1ForwardCards.indexOf(lost)); }
			else      { placeP2Forward(mw, lost); mw.breakP2Forward(mw.p2ForwardCards.indexOf(lost)); }
		}
	}

	/** The end of P2's turn, once {@code happened} has, with P2's {@code name} on the field and nothing yet resolved. */
	private static MainWindow turnEndsAfter(String name, String text, Consumer<MainWindow> happened) {
		MainWindow mw = arrivesAfter(name, text, GameState.Player.P2, m -> { });
		happened.accept(mw);
		assertEquals(0, mw.gameState.stackSize(), "nothing is on the Stack before the turn ends");
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		return mw;
	}

	private static int entriesAsTurnEndsAfter(String name, String text, Consumer<MainWindow> happened) {
		return turnEndsAfter(name, text, happened).gameState.stackSize();
	}

	@Test
	void anEndOfTurnAbilityGatedOnThisTurnDoesNotTriggerWithoutIt() {
		Consumer<MainWindow> nothing = mw -> { };

		assertEquals(0, entriesAsTurnEndsAfter("Setzer", SETZER_15_035H_END_OF_TURN, nothing));
		assertEquals(0, entriesAsTurnEndsAfter("Setzer", SETZER_15_035H_END_OF_TURN, mw -> breakForwardsOf(mw, true, 1)),
				"only the opponent's was lost");
		assertEquals(1, entriesAsTurnEndsAfter("Setzer", SETZER_15_035H_END_OF_TURN, mw -> breakForwardsOf(mw, false, 1)));

		String ragelise = "At the end of each of your turns, if a Forward has been put from the field into the Break Zone "
				+ "this turn, gain 《C》.";
		assertEquals(0, entriesAsTurnEndsAfter("Ragelise", ragelise, nothing));
		assertEquals(1, entriesAsTurnEndsAfter("Ragelise", ragelise, mw -> breakForwardsOf(mw, true, 1)), "either player's");
		assertEquals(1, entriesAsTurnEndsAfter("Ragelise", ragelise, mw -> breakForwardsOf(mw, false, 1)), "either player's");

		String shiva = "At the end of each of your turns, " + SHIVA_XVI_END_OF_TURN;
		assertEquals(0, entriesAsTurnEndsAfter("Shiva (XVI)", shiva, mw -> breakForwardsOf(mw, true, 1)), "1 is not 2");
		assertEquals(0, entriesAsTurnEndsAfter("Shiva (XVI)", shiva, mw -> breakForwardsOf(mw, false, 2)), "her own");
		assertEquals(1, entriesAsTurnEndsAfter("Shiva (XVI)", shiva, mw -> breakForwardsOf(mw, true, 2)));

		assertEquals(0, entriesAsTurnEndsAfter("Werei", WEREI_15_023R, nothing));
		assertEquals(0, entriesAsTurnEndsAfter("Werei", WEREI_15_023R,
				mw -> mw.turn(true).causedOpponentDiscardThisTurn = true), "a discard P1 caused");
		assertEquals(1, entriesAsTurnEndsAfter("Werei", WEREI_15_023R,
				mw -> mw.turn(false).causedOpponentDiscardThisTurn = true));

		String lasswell = "At the end of each of your turns, if a Job Knight you controlled attacked this turn, your opponent "
				+ "discards 1 card from their hand.";
		assertEquals(0, entriesAsTurnEndsAfter("Lasswell", lasswell,
				mw -> mw.recordAttackDeclared(makeForward("Plain", "Fire", 3, 7000))));
		assertEquals(1, entriesAsTurnEndsAfter("Lasswell", lasswell,
				mw -> mw.recordAttackDeclared(makeJobCard("Rain", "Fire", "Forward", "Knight"))));

		for (int paid = 0; paid <= 3; paid++) {
			int spent = paid;
			assertEquals(paid >= 2 ? 1 : 0, entriesAsTurnEndsAfter("Spiritus", SPIRITUS_20_129H_END_OF_TURN, mw -> {
				mw.buildGameContext(false).gainCrystal(3);
				for (int i = 0; i < spent; i++) mw.playerSpendCrystals(false, 1);
			}), paid + " paid");
		}
	}

	@Test
	void setzerAsksOfHisOwnControllerAtTheEndOfTheOpponentsTurnToo() {
		for (boolean p1Lost : new boolean[] { true, false }) {
			MainWindow mw = arrivesAfter("Setzer", SETZER_15_035H_END_OF_TURN, GameState.Player.P1, m -> { });
			breakForwardsOf(mw, p1Lost, 1);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(true);
			assertEquals(p1Lost ? 0 : 1, mw.gameState.stackSize(), (p1Lost ? "P1" : "P2") + " lost a Forward");
		}
	}

	@Test
	void endOfTurnAbilitiesTriggerTogetherSoNoneHasResolvedWhenSetzerAsks() {
		// P1's own entries resolve as they are pushed: the CPU passes at once. "Each of your turns" and
		// "each player's turn" still end with the same turn, so Setzer asks with Doomed on the field.
		MainWindow mw = handGateBoard(0, 0);
		mw.gameState.startFirstTurn(GameState.Player.P1);
		placeP1Forward(mw, makeForwardWithText("Setzer", "Ice", 4, 7000, SETZER_15_035H_END_OF_TURN));
		CardData doomed = makeForwardWithText("Doomed", "Fire", 2, 5000,
				"At the end of each of your turns, put Doomed into the Break Zone.");
		placeP1Forward(mw, doomed);

		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(true);

		assertFalse(mw.p1ForwardCards.contains(doomed));
		assertEquals(0, mw.playerCrystals(true), "nothing had been lost as the turn ended");
	}

	@Test
	void aForwardBrokenAfterTheTurnEndsDoesNotTurnSetzerOn() {
		MainWindow late = turnEndsAfter("Setzer", SETZER_15_035H_END_OF_TURN, mw -> { });
		breakForwardsOf(late, false, 1);
		resolveStack(late);
		assertEquals(0, late.playerCrystals(false), "nothing had been lost as the turn ended");

		MainWindow met = turnEndsAfter("Setzer", SETZER_15_035H_END_OF_TURN, mw -> breakForwardsOf(mw, false, 1));
		resolveStack(met);
		assertEquals(1, met.playerCrystals(false));
	}

	// =========================================================================================
	// A condition on the cards in the Break Zone, or removed from the game, is asked as the ability
	// triggers, and again as it resolves (rule 11.8.13). (Board behaviour.) A Summon used in response
	// reaches the Break Zone too late to turn the ability on, and removing one can still turn it off.
	//
	// Every printing that opens on one: 12-029L The Emperor, 13-120H Doga and 20-100R Fusoya (your
	// Break Zone), 17-091L Exdeath (removed cards, either player's), 20-107H Urianger, 28-022L Kadaj and
	// 29-053R Benedikta (removed cards you own).
	// =========================================================================================

	private static final String FUSOYA_20_100R_ENTERS =
			"When Fusoya enters the field, if you have 2 or more Summons in your Break Zone, draw 1 card.";

	private static CardData spentSummon() {
		return makeSummon("Spent", "Fire", 1, "Draw 1 card.");
	}

	@Test
	void anEntersAbilityGatedOnTheBreakZoneDoesNotTriggerShortOfIt() {
		GameState.Player p2 = GameState.Player.P2;
		Consumer<MainWindow> one = mw -> inBreakZone(mw, false, spentSummon(), makeForward("Lost", "Fire", 2, 5000));
		assertEquals(0, arrivesAfter("Fusoya", FUSOYA_20_100R_ENTERS, p2, one).gameState.stackSize(), "one Summon, one Forward");
		assertEquals(0, arrivesAfter("Fusoya", FUSOYA_20_100R_ENTERS, p2,
				mw -> inBreakZone(mw, true, spentSummon(), spentSummon())).gameState.stackSize(), "P1's Break Zone");
		assertEquals(1, arrivesAfter("Fusoya", FUSOYA_20_100R_ENTERS, p2,
				mw -> inBreakZone(mw, false, spentSummon(), spentSummon())).gameState.stackSize());

		String emperor = "When The Emperor enters the field, " + EMPEROR_12_029L;
		assertEquals(0, arrivesAfter("The Emperor", emperor, p2,
				mw -> inBreakZone(mw, false, makeForward("The Emperor", "Ice", 2, 5000))).gameState.stackSize(),
				"the one on the field is not in the Break Zone");
		assertEquals(1, arrivesAfter("The Emperor", emperor, p2, mw -> inBreakZone(mw, false,
				makeForward("The Emperor", "Ice", 2, 5000), makeForward("The Emperor", "Ice", 2, 5000))).gameState.stackSize());
	}

	@Test
	void dogasAttackDoesNotTriggerShortOfNineSummons() {
		for (int summons : new int[] { 8, 9 }) {
			MainWindow mw = arrivesAfter("Doga", "When Doga attacks, " + DOGA_13_120H, GameState.Player.P2, m -> { });
			for (int i = 0; i < summons; i++) inBreakZone(mw, false, spentSummon());
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(mw.p2ForwardCards.get(0), false);
			assertEquals(summons == 9 ? 1 : 0, mw.gameState.stackSize(), summons + " Summons");
		}
	}

	@Test
	void anAbilityGatedOnRemovedCardsDoesNotTriggerShortOfThem() {
		GameState.Player p2 = GameState.Player.P2;
		String urianger = "When Urianger enters the field, if 1 or more of your cards have been removed from the game, you "
				+ "may search for 1 Category XIV Forward and add it to your hand.";
		assertEquals(0, arrivesAfter("Urianger", urianger, p2, mw -> removedFromGame(mw, true, 3, "Knight")).gameState.stackSize(),
				"P1's cards are not his");
		assertEquals(1, arrivesAfter("Urianger", urianger, p2, mw -> removedFromGame(mw, false, 1, "Knight")).gameState.stackSize());

		String benedikta = "When Benedikta enters the field, if any Job Eikon you own are removed from the game, Benedikta gains "
				+ "Haste until the end of the turn.";
		assertEquals(0, arrivesAfter("Benedikta", benedikta, p2, mw -> removedFromGame(mw, false, 2, "Knight")).gameState.stackSize());
		assertEquals(1, arrivesAfter("Benedikta", benedikta, p2, mw -> removedFromGame(mw, false, 1, "Eikon")).gameState.stackSize());

		String kadaj = "At the end of each of your turns, if you have 2 or more Job Remnant you own removed from the game, your "
				+ "opponent discards 2 cards.";
		assertEquals(0, entriesAsTurnEndsAfter("Kadaj", kadaj, mw -> {
			removedFromGame(mw, false, 1, "Remnant");
			removedFromGame(mw, true, 2, "Remnant");
		}), "one of his own, two of P1's");
		assertEquals(1, entriesAsTurnEndsAfter("Kadaj", kadaj, mw -> removedFromGame(mw, false, 2, "Remnant")));

		String exdeath = "At the end of each of your turns, if there are 20 or more cards removed from the game, your opponent "
				+ "selects 1 Character they control. Remove it from the game.";
		for (int p1s : new int[] { 9, 10 })
			assertEquals(p1s == 10 ? 1 : 0, entriesAsTurnEndsAfter("Exdeath", exdeath, mw -> {
				removedFromGame(mw, true, p1s, "Knight");
				removedFromGame(mw, false, 10, "Knight");
			}), "both players' cards count: " + (p1s + 10));
	}

	@Test
	void aBreakZoneFilledInResponseTurnsNothingOnAndOneEmptiedTurnsItOff() {
		MainWindow late = arrivesAfter("Fusoya", FUSOYA_20_100R_ENTERS, GameState.Player.P2,
				mw -> inBreakZone(mw, false, spentSummon()));
		inBreakZone(late, false, spentSummon());
		resolveStack(late);
		assertTrue(late.gameState.getP2Hand().isEmpty(), "one Summon was there as he entered");

		MainWindow emptied = arrivesAfter("Fusoya", FUSOYA_20_100R_ENTERS, GameState.Player.P2,
				mw -> inBreakZone(mw, false, spentSummon(), spentSummon()));
		emptied.gameState.getP2BreakZone().remove(0);
		resolveStack(emptied);
		assertTrue(emptied.gameState.getP2Hand().isEmpty(), "asked again as it resolves");

		MainWindow met = arrivesAfter("Fusoya", FUSOYA_20_100R_ENTERS, GameState.Player.P2,
				mw -> inBreakZone(mw, false, spentSummon(), spentSummon()));
		resolveStack(met);
		assertEquals(1, met.gameState.getP2Hand().size());
	}

	@Test
	void aSummonDiscardedToCastFusoyaIsInTheBreakZoneBeforeHisAbilityAsks() {
		CardData fusoya = makeForwardWithText("Fusoya", "Fire", 2, 4000, FUSOYA_20_100R_ENTERS);
		for (boolean isP1 : new boolean[] { true, false }) {
			for (int before : new int[] { 0, 1 }) {
				MainWindow mw = handGateBoard(0, 0);
				for (int i = 0; i < before; i++) inBreakZone(mw, isP1, spentSummon());
				for (CardData c : List.of(spentSummon(), fusoya)) {
					mw.gameState.getIdentity().put(c, isP1);
					(isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand()).add(c);
				}
				mw.executePlay(isP1, fusoya, 1, List.of(0), List.of(), Map.of());
				assertEquals(before == 0, mw.gameLogText().contains("its condition is not met, so it does not trigger"),
						(isP1 ? "P1" : "P2") + " discards a Summon for him with " + before + " there already");
			}
		}
	}

	// =========================================================================================
	// A condition on the different Elements among your cards is asked as the ability triggers, and
	// again as it resolves (rule 11.8.13). (Board behaviour.) A Character arriving in response is too
	// late to turn the ability on, and one leaving, or one Element too many for Wol, still turns it off.
	//
	// Every printing that opens on one: 9-058L Luso (Forwards alone), 19-037R Wol ("exactly"),
	// 22-108H Lenna (one ability at 2, one at 4) and 27-062L Krile (XIV). 23-107L Frimelda's menu has
	// its own check (AutoAbilityTriggers.selectConditionHolds).
	// =========================================================================================

	private static final String LENNA_22_108H_ENTERS =
			"When Lenna enters the field, if there are 2 or more different Elements among Characters you control, draw 1 card."
			+ "[[br]] When Lenna enters the field, if there are 4 or more different Elements among Characters you control, your "
			+ "opponent selects 1 Forward they control. Put it into the Break Zone.";
	private static final String WOL_19_037R_ENTERS = "When Wol enters the field, " + WOL_19_037R_TEXT;

	/** Gives {@code isP1} one Backup of each of {@code elements}. */
	private static void backupsOf(MainWindow mw, boolean isP1, String... elements) {
		for (String e : elements) placeBackup(mw, makePlainBackup(e + " Backup", e, 2), isP1);
	}

	/** How many entries P2's {@code name}, a Wind Forward, puts on the Stack entering beside Backups of {@code elements}. */
	private static int entersBesideElements(String name, String text, String... elements) {
		return arrivesAfter(name, text, GameState.Player.P2, mw -> backupsOf(mw, false, elements)).gameState.stackSize();
	}

	@Test
	void anEntersAbilityGatedOnDifferentElementsDoesNotTriggerShortOfThem() {
		assertEquals(0, entersBesideElements("Lenna", LENNA_22_108H_ENTERS), "her own Element alone");
		assertEquals(0, entersBesideElements("Lenna", LENNA_22_108H_ENTERS, "Wind", "Wind"), "three cards of one Element");
		assertEquals(1, entersBesideElements("Lenna", LENNA_22_108H_ENTERS, "Fire"), "the draw");
		assertEquals(1, entersBesideElements("Lenna", LENNA_22_108H_ENTERS, "Fire", "Ice"));
		assertEquals(2, entersBesideElements("Lenna", LENNA_22_108H_ENTERS, "Fire", "Ice", "Earth"), "both of them");
		assertEquals(2, entersBesideElements("Lenna", LENNA_22_108H_ENTERS, "Fire/Ice", "Earth"), "a Fire/Ice card is two");

		String krile = "When Krile (XIV) enters the field, if there are 3 or more different Elements among Characters you control, "
				+ "look at the top 4 cards of your deck. Add 1 card among them to your hand and return the other cards to the bottom "
				+ "of your deck in any order.";
		assertEquals(0, entersBesideElements("Krile (XIV)", krile, "Fire"));
		assertEquals(1, entersBesideElements("Krile (XIV)", krile, "Fire", "Ice"));
	}

	@Test
	void wolTriggersOnExactlyThreeElementsAndNotOnFour() {
		assertEquals(0, entersBesideElements("Wol", WOL_19_037R_ENTERS, "Fire"));
		assertEquals(1, entersBesideElements("Wol", WOL_19_037R_ENTERS, "Fire", "Ice"));
		assertEquals(0, entersBesideElements("Wol", WOL_19_037R_ENTERS, "Fire", "Ice", "Earth"), "one too many");
	}

	@Test
	void theOpponentsElementsAreNotAmongYours() {
		assertEquals(0, arrivesAfter("Lenna", LENNA_22_108H_ENTERS, GameState.Player.P2, mw -> {
			backupsOf(mw, true, "Fire", "Ice");
			forwardsOf(mw, true, "Earth", "Water");
		}).gameState.stackSize());
		assertEquals(1, arrivesAfter("Wol", WOL_19_037R_ENTERS, GameState.Player.P2, mw -> {
			backupsOf(mw, false, "Fire", "Ice");
			backupsOf(mw, true, "Earth");
		}).gameState.stackSize(), "P1's Earth is not his fourth");
	}

	@Test
	void lusosAttackDoesNotTriggerShortOfFiveElementsAmongForwards() {
		String luso = "When Luso attacks, if there are 5 or more different Elements among Forwards you control, Luso deals your "
				+ "opponent 1 point of damage.";
		for (String[] others : new String[][] { { "Fire", "Ice", "Earth" }, { "Fire", "Ice", "Earth", "Water" } }) {
			MainWindow mw = arrivesAfter("Luso", luso, GameState.Player.P2, m -> forwardsOf(m, false, others));
			backupsOf(mw, false, "Lightning");
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(mw.p2ForwardCards.get(others.length), false);
			assertEquals(others.length == 4 ? 1 : 0, mw.gameState.stackSize(),
					(others.length + 1) + " Elements among Forwards, and a Lightning Backup");
		}
	}

	@Test
	void anElementArrivingInResponseTurnsNothingOnAndOneLeavingTurnsItOff() {
		MainWindow late = arrivesAfter("Lenna", LENNA_22_108H_ENTERS, GameState.Player.P2, mw -> { });
		backupsOf(late, false, "Fire");
		resolveStack(late);
		assertTrue(late.gameState.getP2Hand().isEmpty(), "only her own Element was there as she entered");

		MainWindow left = arrivesAfter("Lenna", LENNA_22_108H_ENTERS, GameState.Player.P2, mw -> forwardsOf(mw, false, "Fire"));
		left.breakP2Forward(0);
		resolveStack(left);
		assertTrue(left.gameState.getP2Hand().isEmpty(), "asked again as it resolves");

		MainWindow met = arrivesAfter("Lenna", LENNA_22_108H_ENTERS, GameState.Player.P2, mw -> forwardsOf(mw, false, "Fire"));
		resolveStack(met);
		assertEquals(1, met.gameState.getP2Hand().size());
	}

	@Test
	void aFourthElementArrivingInResponseTakesWolsSearchAway() {
		for (boolean fourth : new boolean[] { true, false }) {
			CardData wanted = makeForward("Wanted", "Fire/Ice", 3, 7000);
			MainWindow mw = arrivesAfter("Wol", WOL_19_037R_ENTERS, GameState.Player.P2, m -> {
				backupsOf(m, false, "Fire", "Ice");
				m.gameState.getIdentity().put(wanted, false);
				m.gameState.getP2MainDeck().addLast(wanted);
			});
			if (fourth) backupsOf(mw, false, "Earth");
			resolveStack(mw);
			assertEquals(!fourth, mw.gameState.getP2Hand().contains(wanted), fourth ? "four Elements now" : "still three");
		}
	}

	// =========================================================================================
	// Different Elements on the field are counted as the cards stand now, not as they are printed.
	// (Board behaviour.) 1-107L Shantotto is six, 7-128H Yuri every one except Dark, 1-103C Kimahri
	// those of the opposing Characters, and a card whose Element was changed (12-021R Necron) only
	// the new one. The count is read by a trigger's condition (22-108H Lenna), by an amount
	// (16-002H Ace) and by a field ability (9-058L Luso, 18-035R Arc).
	// =========================================================================================

	private static final String YURI_7_128H = "Yuri has all the Elements except Dark.";
	private static final String KIMAHRI_1_103C =
			"Kimahri gains Elements of all the Characters opponent controls except Light and Dark.";

	/** How many different Elements are among all of {@code isP1}'s Characters. */
	private static int elementsOf(MainWindow mw, boolean isP1) {
		return mw.buildGameContext(isP1).selfDistinctElementCount(true, true, true);
	}

	@Test
	void theElementsACardGainsAreCounted() {
		MainWindow mw = new MainWindow();
		CardData shantotto = shantotto(SHANTOTTO_PRONOUN);
		placeBackup(mw, shantotto, false);
		assertEquals(6, elementsOf(mw, false));
		mw.lostAbilitiesCards.add(shantotto);
		assertEquals(1, elementsOf(mw, false), "Earth alone, once her abilities are lost");

		MainWindow facing = new MainWindow();
		placeBackup(facing, makeFieldAbilityCard("Kimahri", "Earth", "Backup", KIMAHRI_1_103C), false);
		assertEquals(1, elementsOf(facing, false), "nobody to learn from");
		backupsOf(facing, true, "Fire/Ice", "Dark");
		assertEquals(3, elementsOf(facing, false), "Earth, Fire and Ice, and never Dark");
		assertEquals(3, elementsOf(facing, true), "P1 has their own: Fire, Ice and Dark");
	}

	@Test
	void yuriCountsAsEveryElementExceptDarkWhileSheHasHerAbility() {
		MainWindow mw = new MainWindow();
		CardData yuri = makeForwardWithText("Yuri", "Light", 4, 8000, YURI_7_128H);
		placeP2Forward(mw, yuri);
		assertEquals(7, elementsOf(mw, false));
		assertFalse(mw.effectiveContainsElement(yuri, "Dark"));

		mw.lostAbilitiesCards.add(yuri);
		assertEquals(1, elementsOf(mw, false), "the printed Light is left");
		assertTrue(mw.effectiveContainsElement(yuri, "Light"));
		assertFalse(mw.effectiveContainsElement(yuri, "Fire"));
	}

	@Test
	void aChangedElementIsCountedInPlaceOfThePrintedOne() {
		MainWindow mw = new MainWindow();
		forwardsOf(mw, false, "Fire", "Fire/Ice");
		assertEquals(2, elementsOf(mw, false));
		mw.elementOverrideMap.put(mw.p2ForwardCards.get(0), "Dark");
		assertEquals(3, elementsOf(mw, false), "Dark, Fire and Ice");
		mw.elementOverrideMap.put(mw.p2ForwardCards.get(1), "Dark");
		assertEquals(1, elementsOf(mw, false), "both are Dark and nothing else");
	}

	@Test
	void shantottoTurnsAnElementConditionOnAsItTriggers() {
		assertEquals(2, arrivesAfter("Lenna", LENNA_22_108H_ENTERS, GameState.Player.P2,
				mw -> placeBackup(mw, shantotto(SHANTOTTO_PRONOUN), false)).gameState.stackSize(), "six Elements: both of hers");
		assertEquals(0, arrivesAfter("Lenna", LENNA_22_108H_ENTERS, GameState.Player.P2, mw -> {
			backupsOf(mw, false, "Fire");
			mw.elementOverrideMap.put(mw.p2BackupCards[0], "Wind");
		}).gameState.stackSize(), "the Fire Backup has become Wind, as she is");
		assertEquals(0, arrivesAfter("Wol", WOL_19_037R_ENTERS, GameState.Player.P2,
				mw -> placeBackup(mw, shantotto(SHANTOTTO_PRONOUN), false)).gameState.stackSize(), "six is not exactly three");
	}

	@Test
	void acesBoostCountsTheElementsShantottoGains() {
		MainWindow mw = arrivesAfter("Ace", "When Ace attacks, " + ACE_16_002H_EFFECT, GameState.Player.P2,
				m -> placeBackup(m, shantotto(SHANTOTTO_PRONOUN), false));
		int before = mw.effectiveP2ForwardPower(0);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(mw.p2ForwardCards.get(0), false);
		resolveStack(mw);
		assertEquals(before + 6000, mw.effectiveP2ForwardPower(0));
	}

	@Test
	void aFieldAbilityGatedOnElementsReadsThemAsTheyStand() {
		String arc = "If there are 4 or more different Elements among Forwards you control, the Forwards you control gain "
				+ "+2000 power.";
		MainWindow mw = new MainWindow();
		forwardsOf(mw, false, "Fire", "Ice");
		placeP2Forward(mw, makeForward("Second Ice Forward", "Ice", 3, 7000));
		placeP2Forward(mw, makeForwardWithPowerGrant("Arc", "Wind", 7000, arc));
		assertEquals(7000, mw.effectiveP2ForwardPower(3), "Fire, Ice and Wind");
		mw.elementOverrideMap.put(mw.p2ForwardCards.get(2), "Water");
		assertEquals(9000, mw.effectiveP2ForwardPower(3), "Water makes four");
		mw.elementOverrideMap.put(mw.p2ForwardCards.get(0), "Ice");
		assertEquals(7000, mw.effectiveP2ForwardPower(3), "and Fire is gone again");

		placeBackup(mw, shantotto(SHANTOTTO_PRONOUN), false);
		assertEquals(7000, mw.effectiveP2ForwardPower(3), "a Backup is not among the Forwards");
	}

	// =========================================================================================
	// "You can only form a party from Forwards with the same Element" (rule 15.1.1.9.2) is asked of the
	// Elements the Forwards have now. (Board behaviour.) 7-128H Yuri has every one except Dark, and a
	// Forward whose Element was changed (12-021R Necron, 5-148H Kam'lanaut) has only the new one.
	// =========================================================================================

	/** Whether {@code isP1}'s Forwards at {@code indices} may form a party on {@code mw}. */
	private static boolean mayParty(MainWindow mw, boolean isP1, Integer... indices) {
		return mw.canFormValidParty(isP1, List.of(indices));
	}

	@Test
	void yuriFormsAPartyWithAForwardOfAnyElementExceptDark() {
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData yuri = makeForwardWithText("Yuri", "Light", 4, 8000, YURI_7_128H);
			if (isP1) placeP1Forward(mw, yuri); else placeP2Forward(mw, yuri);
			forwardsOf(mw, isP1, "Fire", "Ice", "Dark");
			assertTrue(mayParty(mw, isP1, 0, 1), "she is Fire too");
			assertTrue(mayParty(mw, isP1, 2, 0), "and Ice, in either order");
			assertFalse(mayParty(mw, isP1, 0, 3), "but never Dark");
			assertFalse(mayParty(mw, isP1, 0, 1, 2), "Fire and Ice still share nothing with each other");

			mw.lostAbilitiesCards.add(yuri);
			assertFalse(mayParty(mw, isP1, 0, 1), "printed Light, once her abilities are lost");
		}
	}

	@Test
	void aChangedElementDecidesWhoAForwardMayPartyWith() {
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			forwardsOf(mw, isP1, "Fire", "Ice", "Fire/Ice");
			List<CardData> row = isP1 ? mw.p1ForwardCards : mw.p2ForwardCards;
			assertFalse(mayParty(mw, isP1, 0, 1));
			assertTrue(mayParty(mw, isP1, 0, 2));

			mw.elementOverrideMap.put(row.get(1), "Fire");
			assertTrue(mayParty(mw, isP1, 0, 1), "the Ice one has become Fire");
			assertTrue(mayParty(mw, isP1, 0, 1, 2));

			mw.elementOverrideMap.put(row.get(2), "Dark");
			assertFalse(mayParty(mw, isP1, 0, 2), "the Fire/Ice one is only Dark now");
			assertTrue(mayParty(mw, isP1, 2), "and may still attack alone");
		}
	}

	// =========================================================================================
	// A condition on the opponent's dull or damaged cards is asked as the ability triggers, and again
	// as it resolves (rule 11.8.13). (Board behaviour.) A card dulled in response is too late to turn
	// the ability on, and one activated in response still turns it off.
	//
	// Every printing that opens on one: 10-025R Kam'lanaut, 18-034R Lasswell and 24-021H Kurasame (4 or
	// more dull Characters), 8-035H Squall (any dull Forwards) and 10-092C Sakura (a damaged Forward).
	// =========================================================================================

	private static final String LASSWELL_18_034R_ENTERS =
			"When Lasswell enters the field, if your opponent controls 4 or more dull Characters, draw 1 card.";
	private static final String SQUALL_8_035H_ENTERS = "When Squall enters the field, if your opponent controls any dull "
			+ "Forwards, your opponent discards 1 card from his/her hand.";
	private static final String SAKURA_10_092C_ENTERS =
			"When Sakura enters the field, if your opponent controls a damaged Forward, draw 2 cards.";

	/** Gives {@code isP1} two Forwards, a Backup and a Monster, the first {@code dull} of the four dull. */
	private static void fourCharacters(MainWindow mw, boolean isP1, int dull) {
		forwardsOf(mw, isP1, "Fire", "Ice");
		backupsOf(mw, isP1, "Water");
		CardData monster = makeMonsterWithText("Bomb", "Fire", "");
		mw.gameState.getIdentity().put(monster, isP1);
		if (isP1) mw.placeCardInMonsterZone(monster); else mw.placeP2CardInMonsterZone(monster);
		List<CardState> forwards = isP1 ? mw.p1ForwardStates : mw.p2ForwardStates;
		for (int i = 0; i < 2; i++) forwards.set(i, dull > i ? CardState.DULL : CardState.ACTIVE);
		(isP1 ? mw.p1BackupStates : mw.p2BackupStates)[0] = dull > 2 ? CardState.DULL : CardState.ACTIVE;
		(isP1 ? mw.p1MonsterStates : mw.p2MonsterStates).set(0, dull > 3 ? CardState.DULL : CardState.ACTIVE);
	}

	@Test
	void anEntersAbilityGatedOnDullCharactersDoesNotTriggerShortOfThem() {
		GameState.Player p2 = GameState.Player.P2;
		String kamlanaut = "When Kam'lanaut enters the field, if your opponent controls 4 or more dull Characters, your opponent "
				+ "discards 1 card from his/her hand.";
		for (int dull = 0; dull <= 4; dull++) {
			int d = dull;
			assertEquals(d == 4 ? 1 : 0, arrivesAfter("Lasswell", LASSWELL_18_034R_ENTERS, p2,
					mw -> fourCharacters(mw, true, d)).gameState.stackSize(), d + " dull");
			assertEquals(d == 4 ? 1 : 0, arrivesAfter("Kam'lanaut", kamlanaut, p2,
					mw -> fourCharacters(mw, true, d)).gameState.stackSize(), d + " dull");
		}
		assertEquals(0, arrivesAfter("Lasswell", LASSWELL_18_034R_ENTERS, p2,
				mw -> fourCharacters(mw, false, 4)).gameState.stackSize(), "his own dull Characters");
	}

	@Test
	void kurasamesAttackDoesNotTriggerShortOfFourDullCharacters() {
		String kurasame = "When Kurasame attacks, if your opponent controls 4 or more dull Characters, draw 1 card.";
		for (int dull : new int[] { 3, 4 }) {
			MainWindow mw = arrivesAfter("Kurasame", kurasame, GameState.Player.P2, m -> fourCharacters(m, true, dull));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(mw.p2ForwardCards.get(0), false);
			assertEquals(dull == 4 ? 1 : 0, mw.gameState.stackSize(), dull + " dull");
		}
	}

	@Test
	void squallsDiscardTriggersOnADullForwardAndNothingElse() {
		GameState.Player p2 = GameState.Player.P2;
		assertEquals(0, arrivesAfter("Squall", SQUALL_8_035H_ENTERS, p2,
				mw -> fourCharacters(mw, true, 0)).gameState.stackSize(), "none is dull");
		assertEquals(0, arrivesAfter("Squall", SQUALL_8_035H_ENTERS, p2, mw -> {
			fourCharacters(mw, true, 4);
			for (int i = 0; i < 2; i++) mw.p1ForwardStates.set(i, CardState.ACTIVE);
		}).gameState.stackSize(), "a dull Backup and a dull Monster");
		assertEquals(1, arrivesAfter("Squall", SQUALL_8_035H_ENTERS, p2,
				mw -> fourCharacters(mw, true, 1)).gameState.stackSize());
	}

	@Test
	void sakurasDrawTriggersOnADamagedForwardOfTheOpponents() {
		GameState.Player p2 = GameState.Player.P2;
		assertEquals(0, arrivesAfter("Sakura", SAKURA_10_092C_ENTERS, p2,
				mw -> fourCharacters(mw, true, 2)).gameState.stackSize(), "dull, but unhurt");
		assertEquals(0, arrivesAfter("Sakura", SAKURA_10_092C_ENTERS, p2, mw -> {
			fourCharacters(mw, true, 0);
			forwardsOf(mw, false, "Wind");
			mw.p2ForwardDamage.set(0, 3000);
		}).gameState.stackSize(), "the hurt one is her own side's");
		assertEquals(1, arrivesAfter("Sakura", SAKURA_10_092C_ENTERS, p2, mw -> {
			fourCharacters(mw, true, 0);
			mw.p1ForwardDamage.set(1, 3000);
		}).gameState.stackSize());
	}

	@Test
	void aCharacterDulledInResponseTurnsNothingOnAndOneActivatedTurnsItOff() {
		MainWindow late = arrivesAfter("Lasswell", LASSWELL_18_034R_ENTERS, GameState.Player.P2, mw -> fourCharacters(mw, true, 3));
		late.p1MonsterStates.set(0, CardState.DULL);
		resolveStack(late);
		assertTrue(late.gameState.getP2Hand().isEmpty(), "three were dull as he entered");

		MainWindow woken = arrivesAfter("Lasswell", LASSWELL_18_034R_ENTERS, GameState.Player.P2, mw -> fourCharacters(mw, true, 4));
		woken.p1ForwardStates.set(0, CardState.ACTIVE);
		resolveStack(woken);
		assertTrue(woken.gameState.getP2Hand().isEmpty(), "asked again as it resolves");

		MainWindow met = arrivesAfter("Lasswell", LASSWELL_18_034R_ENTERS, GameState.Player.P2, mw -> fourCharacters(mw, true, 4));
		resolveStack(met);
		assertEquals(1, met.gameState.getP2Hand().size());
	}

	// =========================================================================================
	// A Monster or Backup acting as a Forward is one of the Forwards a count of dull or damaged ones,
	// or of their Elements, looks at, as it is for "if you control 3 or more Forwards". (Board
	// behaviour.) Among "Characters" it still counts once.
	// =========================================================================================

	/** Gives {@code isP1} a Monster of {@code element} acting as a 5000-power Forward. */
	private static void actingMonster(MainWindow mw, boolean isP1, String element) {
		CardData monster = makeMonsterWithText(element + " Monster", element, "");
		mw.gameState.getIdentity().put(monster, isP1);
		if (isP1) mw.placeCardInMonsterZone(monster); else mw.placeP2CardInMonsterZone(monster);
		(isP1 ? mw.p1MonsterTempForwardPower : mw.p2MonsterTempForwardPower).put(monster, 5000);
	}

	/** Gives {@code isP1} a Backup of {@code element} acting as a 5000-power Forward. */
	private static void actingBackup(MainWindow mw, boolean isP1, String element) {
		CardData backup = makePlainBackup(element + " Acting Backup", element, 2);
		placeBackup(mw, backup, isP1);
		(isP1 ? mw.p1BackupTempForwardPower : mw.p2BackupTempForwardPower).put(backup, 5000);
	}

	@Test
	void aDullCharacterActingAsAForwardTurnsSquallOn() {
		GameState.Player p2 = GameState.Player.P2;
		assertEquals(0, arrivesAfter("Squall", SQUALL_8_035H_ENTERS, p2, mw -> {
			actingMonster(mw, true, "Fire");
			actingBackup(mw, true, "Ice");
		}).gameState.stackSize(), "both are active");
		assertEquals(1, arrivesAfter("Squall", SQUALL_8_035H_ENTERS, p2, mw -> {
			actingMonster(mw, true, "Fire");
			mw.p1MonsterStates.set(0, CardState.DULL);
		}).gameState.stackSize(), "a Monster");
		assertEquals(1, arrivesAfter("Squall", SQUALL_8_035H_ENTERS, p2, mw -> {
			actingBackup(mw, true, "Ice");
			mw.p1BackupStates[0] = CardState.DULL;
		}).gameState.stackSize(), "a Backup");
	}

	@Test
	void aDamagedCharacterActingAsAForwardTurnsSakuraOn() {
		GameState.Player p2 = GameState.Player.P2;
		assertEquals(0, arrivesAfter("Sakura", SAKURA_10_092C_ENTERS, p2, mw -> {
			actingMonster(mw, true, "Fire");
			actingBackup(mw, true, "Ice");
		}).gameState.stackSize(), "neither is hurt");
		assertEquals(1, arrivesAfter("Sakura", SAKURA_10_092C_ENTERS, p2, mw -> {
			actingMonster(mw, true, "Fire");
			mw.p1MonsterDamage.set(0, 2000);
		}).gameState.stackSize(), "a Monster");
		assertEquals(1, arrivesAfter("Sakura", SAKURA_10_092C_ENTERS, p2, mw -> {
			actingBackup(mw, true, "Ice");
			mw.p1BackupForwardDamage.put(mw.p1BackupCards[0], 2000);
		}).gameState.stackSize(), "a Backup");
	}

	@Test
	void aCharacterActingAsAForwardIsCountedOnceAmongCharacters() {
		MainWindow mw = new MainWindow();
		actingMonster(mw, true, "Fire");
		actingBackup(mw, true, "Ice");
		mw.p1MonsterStates.set(0, CardState.DULL);
		mw.p1BackupStates[0] = CardState.DULL;
		GameContext p2s = mw.buildGameContext(false);
		assertEquals(2, p2s.countOppFieldCardsWithCondition(true, true, true, "dull"));
		assertEquals(2, p2s.countOppFieldCardsWithCondition(true, false, false, "dull"));
		assertEquals(1, p2s.countOppFieldCardsWithCondition(false, true, false, "dull"), "it is still a Backup");
		assertTrue(p2s.opponentControlsCard("Backup", "dull"));
		assertEquals(2, mw.opposingDullForwardCount(false), "29-030H Celes, 8-091H Alba and 25-021R Chimera Brain");
		assertEquals(0, mw.opposingDullForwardCount(true), "P2 has none");
	}

	@Test
	void lusoCountsTheElementsOfCharactersActingAsForwards() {
		String luso = "When Luso attacks, if there are 5 or more different Elements among Forwards you control, Luso deals your "
				+ "opponent 1 point of damage.";
		for (boolean acting : new boolean[] { true, false }) {
			MainWindow mw = arrivesAfter("Luso", luso, GameState.Player.P2, m -> forwardsOf(m, false, "Fire", "Ice"));
			actingMonster(mw, false, "Earth");
			actingBackup(mw, false, "Water");
			if (!acting) mw.p2MonsterTempForwardPower.clear();
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(mw.p2ForwardCards.get(2), false);
			assertEquals(acting ? 1 : 0, mw.gameState.stackSize(), acting ? "five Elements" : "the Monster is only a Monster");
		}
	}

	@Test
	void aDamagedCharacterActingAsAForwardCanBeChosenAsADamagedForward() {
		String any = "Choose 1 damaged Forward. Break it.", theirs = "Choose 1 damaged Forward opponent controls. Break it.";
		for (boolean ownerIsP1 : new boolean[] { true, false }) {
			String owner = ownerIsP1 ? "P1's" : "P2's";
			MainWindow mw = new MainWindow();
			actingMonster(mw, ownerIsP1, "Fire");
			actingBackup(mw, ownerIsP1, "Ice");
			for (boolean chooserIsP1 : new boolean[] { true, false })
				assertEquals(List.of(), choosable(mw, chooserIsP1, any), owner + ", undamaged");

			CardData backup = (ownerIsP1 ? mw.p1BackupCards : mw.p2BackupCards)[0];
			(ownerIsP1 ? mw.p1MonsterDamage : mw.p2MonsterDamage).set(0, 2000);
			(ownerIsP1 ? mw.p1BackupForwardDamage : mw.p2BackupForwardDamage).put(backup, 2000);
			Set<ForwardTarget> both = Set.of(new ForwardTarget(ownerIsP1, 0, ForwardTarget.CardZone.MONSTER),
					new ForwardTarget(ownerIsP1, 0, ForwardTarget.CardZone.BACKUP));
			for (boolean chooserIsP1 : new boolean[] { true, false })
				assertEquals(both, Set.copyOf(choosable(mw, chooserIsP1, any)), owner + ", damaged");
			assertEquals(both, Set.copyOf(choosable(mw, !ownerIsP1, theirs)));
			assertEquals(List.of(), choosable(mw, ownerIsP1, theirs), "they are the chooser's own");

			(ownerIsP1 ? mw.p1MonsterTempForwardPower : mw.p2MonsterTempForwardPower).clear();
			(ownerIsP1 ? mw.p1BackupTempForwardPower : mw.p2BackupTempForwardPower).clear();
			assertEquals(List.of(), choosable(mw, !ownerIsP1, any), owner + ", no longer Forwards");
		}
	}

	@Test
	void theCpuBreaksADamagedMonsterActingAsAForward() {
		MainWindow mw = new MainWindow();
		actingMonster(mw, true, "Fire");
		CardData monster = mw.p1MonsterCards.get(0);
		p2Resolves(mw, "Choose 1 damaged Forward. Break it.");
		assertTrue(mw.p1MonsterCards.contains(monster), "it has taken no damage");
		mw.p1MonsterDamage.set(0, 2000);
		p2Resolves(mw, "Choose 1 damaged Forward. Break it.");
		assertTrue(mw.gameState.getP1BreakZone().contains(monster));
	}

	@Test
	void aMonsterAttackingAsAForwardCanBeChosenAsAnAttackingForward() {
		MainWindow mw = new MainWindow();
		actingMonster(mw, false, "Fire");
		String attacking = "Choose 1 attacking Forward. Break it.";
		assertEquals(List.of(), choosable(mw, true, attacking));
		mw.p2DeclaredAttackers.add(mw.p2MonsterCards.get(0));
		assertEquals(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER)), choosable(mw, true, attacking));
	}

	@Test
	void aCharacterActingAsAForwardIsAForwardWithATraitOnlyWhenItHasIt() {
		// 10-073C Joker: "Choose 1 Forward with Brave."
		String joker = "Choose 1 Forward with Brave. During this turn, the next damage dealt to it is reduced by 2000 instead.";
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			actingMonster(mw, isP1, "Fire");
			actingBackup(mw, isP1, "Ice");
			for (boolean chooserIsP1 : new boolean[] { true, false })
				assertEquals(List.of(), choosable(mw, chooserIsP1, joker), "neither has Brave");

			CardData monster = (isP1 ? mw.p1MonsterCards : mw.p2MonsterCards).get(0);
			CardData backup  = (isP1 ? mw.p1BackupCards : mw.p2BackupCards)[0];
			(isP1 ? mw.p1MonsterTempTraits : mw.p2MonsterTempTraits).put(monster, EnumSet.of(CardData.Trait.BRAVE));
			(isP1 ? mw.p1BackupTempTraits : mw.p2BackupTempTraits).put(backup, EnumSet.of(CardData.Trait.BRAVE));
			for (boolean chooserIsP1 : new boolean[] { true, false })
				assertEquals(Set.of(new ForwardTarget(isP1, 0, ForwardTarget.CardZone.MONSTER),
						new ForwardTarget(isP1, 0, ForwardTarget.CardZone.BACKUP)), Set.copyOf(choosable(mw, chooserIsP1, joker)));
		}
	}

	/** P1's {@code attacker} is blocked by P2's {@code blocker}, a Monster or a Backup acting as a Forward. */
	private static void blockedByP2s(MainWindow mw, CardData attacker, CardData blocker) {
		mw.p1DeclaredAttackers.clear();
		mw.p1DeclaredAttackers.add(attacker);
		mw.p2DeclaredBlocker = blocker;
	}

	@Test
	void aForwardBlockingANamedCardIsTheOneThatBlocksIt() {
		// 1-112R Delita and 4-020R Marche by name, 5-112R Naghi by Job.
		String byName = "Choose 1 Forward blocking Delita. Break it.";
		String byJob  = "Choose 1 Forward blocking a Job Class Zero Cadet. It loses 1000 power until the end of the turn.";
		MainWindow mw = new MainWindow();
		CardData delita = makeForward("Delita", "Earth", 5, 9000);
		CardData cadet  = dealt("Ace", "Fire", "Forward", 3, 7000, "Class Zero Cadet", null, "");
		placeP1Forward(mw, delita);
		placeP1Forward(mw, cadet);
		actingMonster(mw, false, "Fire");
		actingMonster(mw, false, "Water");
		actingBackup(mw, false, "Ice");
		assertEquals(List.of(), choosable(mw, true, byName), "nothing blocks him");

		blockedByP2s(mw, delita, mw.p2MonsterCards.get(1));
		assertEquals(List.of(new ForwardTarget(false, 1, ForwardTarget.CardZone.MONSTER)), choosable(mw, true, byName));
		assertEquals(List.of(), choosable(mw, true, byJob), "Delita is no Cadet");

		blockedByP2s(mw, cadet, mw.p2BackupCards[0]);
		assertEquals(List.of(), choosable(mw, true, byName), "it blocks another Forward");
		assertEquals(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP)), choosable(mw, true, byJob));

		CardData forward = makeForward("Blocker", "Wind", 3, 7000);
		placeP2Forward(mw, forward);
		blockedByP2s(mw, delita, forward);
		mw.p2BlockingIdx       = 0;
		mw.p2BlockedByAttacker = delita;
		assertEquals(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)), choosable(mw, true, byName));
	}

	@Test
	void anEffectIsRedirectedOnlyToAForwardBlockingTheNamedCard() {
		MainWindow mw = new MainWindow();
		CardData delita = makeForwardWithText("Delita", "Earth", 5, 9000, "《0》: Choose 1 Forward blocking Delita. Break it.");
		placeP1Forward(mw, delita);
		actingMonster(mw, false, "Fire");
		actingMonster(mw, false, "Water");
		blockedByP2s(mw, delita, mw.p2MonsterCards.get(0));
		StackEntry strike = new StackEntry(delita, delita.actionAbilities().get(0), true);
		assertEquals(List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER)), mw.redirectCandidatesAnywhere(strike, null));
	}

	@Test
	void anAbilityThatChoosesTheBlockerIsUsedOnAMonsterBlockingAsAForward() {
		for (boolean isP1 : new boolean[] { true, false }) for (String text : ON_THE_BLOCKER.subList(0, 2)) {
			MainWindow mw = inAttackOf(isP1);
			CardData hero = heroBesidePal(mw, isP1, text);
			actingMonster(mw, !isP1, "Fire");
			(isP1 ? mw.p1DeclaredAttackers : mw.p2DeclaredAttackers).add(hero);
			mw.attackSubStep = 2;
			assertFalse(heroCanUseIt(mw, hero, isP1), "nothing blocks");
			if (isP1) mw.p2DeclaredBlocker = mw.p2MonsterCards.get(0); else mw.p1DeclaredBlocker = mw.p1MonsterCards.get(0);
			assertTrue(heroCanUseIt(mw, hero, isP1), text);
			assertEquals(List.of(new ForwardTarget(!isP1, 0, ForwardTarget.CardZone.MONSTER)),
					choosable(mw, isP1, text.substring(text.indexOf("Choose"))));
		}
	}

	@Test
	void anEffectOnTheForwardThatBlocksACardReachesAMonsterOrBackupBlockingAsOne() {
		// 8-148S Yugiri and 9-099R Livia, 6-088L Estinien, 2-114C and 2-013C Ninja, 15-096C Noel and 21-125S Onion Knight,
		// 25-049C Yuffie, 9-018R Bergan.
		for (String text : List.of("Break the Forward that blocks Hero.", "break the blocking Forward.",
				"Break Hero as well as the Forward that blocks or is blocked by Hero.",
				"deal the blocking Forward 2000 damage.", "deal 2000 damage to the Forward that blocks Hero.",
				"deal 1000 damage for each Shuriken Counter placed on Hero to the blocking Forward. Then, remove all Shuriken "
				+ "Counters from Hero.", "deal 2000 damage to the Forward that blocks or is blocked by Hero."))
			for (boolean isP1 : new boolean[] { true, false }) for (boolean inParty : new boolean[] { true, false })
				for (ForwardTarget.CardZone zone : List.of(ForwardTarget.CardZone.MONSTER, ForwardTarget.CardZone.BACKUP)) {
					MainWindow mw = inAttackOf(isP1);
					CardData hero = heroBesidePal(mw, isP1, "");
					mw.gameState.placeCounters(hero, "Shuriken", 2);
					CardData bystander = makeForward("Bystander", "Ice", 3, 7000);
					if (isP1) placeP2Forward(mw, bystander); else placeP1Forward(mw, bystander);
					actingMonster(mw, !isP1, "Fire");
					actingBackup(mw, !isP1, "Ice");
					ForwardTarget slot = new ForwardTarget(!isP1, 0, zone);
					CardData blocker = mw.fieldCardDataOrNull(slot);
					List<CardData> attackers = isP1 ? mw.p1DeclaredAttackers : mw.p2DeclaredAttackers;
					if (inParty) attackers.add((isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).get(1));
					attackers.add(hero);
					if (isP1) mw.p2DeclaredBlocker = blocker; else mw.p1DeclaredBlocker = blocker;

					ActionResolver.parse(text, hero).accept(mw.buildGameContext(isP1));

					String of = (isP1 ? "P1, " : "P2, ") + zone + (inParty ? ", in a party: " : ": ") + text;
					boolean breaks = text.regionMatches(true, 0, "break", 0, 5);
					assertEquals(!breaks, mw.findFieldSlot(blocker, !isP1) != null, of);
					if (!breaks) assertEquals(2000, mw.fieldCombatDamage(!isP1, zone, 0), of);
					assertTrue((isP1 ? mw.p2ForwardCards : mw.p1ForwardCards).contains(bystander), of);
					assertEquals(0, (isP1 ? mw.p2ForwardDamage : mw.p1ForwardDamage).get(0), "never the Forward beside it: " + of);
				}
	}

	@Test
	void anAbilityThatBreaksTheBlockerIsUsedOnAMonsterBlockingAsAForward() {
		String yugiri = ON_THE_BLOCKER.get(2);
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = inAttackOf(isP1);
			CardData hero = heroBesidePal(mw, isP1, yugiri);
			CardData pal  = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).get(1);
			actingMonster(mw, !isP1, "Fire");
			CardData monster = (isP1 ? mw.p2MonsterCards : mw.p1MonsterCards).get(0);
			List<CardData> attackers = isP1 ? mw.p1DeclaredAttackers : mw.p2DeclaredAttackers;
			mw.attackSubStep = 2;
			attackers.add(pal);
			if (isP1) mw.p2DeclaredBlocker = monster; else mw.p1DeclaredBlocker = monster;
			assertFalse(heroCanUseIt(mw, hero, isP1), "it blocks Pal");
			assertNull(mw.buildGameContext(isP1).combatBlockerOf("Hero"));
			assertEquals(List.of(new ForwardTarget(isP1, 1, ForwardTarget.CardZone.FORWARD)),
					mw.buildGameContext(!isP1).combatBattlePartnersOf(monster), "and is in Battle with Pal");

			attackers.set(0, hero);
			assertTrue(heroCanUseIt(mw, hero, isP1));
			mw.breakFieldCard(!isP1, ForwardTarget.CardZone.MONSTER, 0);
			assertFalse(heroCanUseIt(mw, hero, isP1), "the blocker has gone");
		}
	}

	// =========================================================================================
	// "For each Forward you control": a Monster or Backup acting as a Forward is one of them. (Board
	// behaviour.) One that is not acting is not, and a card that is two of the types asked for is
	// still one card.
	// =========================================================================================

	private static final String WAKKA_1_216S = "When Wakka attacks, choose 1 Forward you control. Until the end of the turn, it "
			+ "gains +1000 power for each Forward you control.";
	private static final String QUACHO_QUEEN_3_132R = "Choose 1 Forward. It gains +1000 power for each Forward you control until the "
			+ "end of the turn.";
	private static final String JECHT_1_015L = "For each Forward opponent controls, Jecht gains +1000 power.";

	/** P1's one 20000-power Forward against P2's Forward, Monster and Backup, the last two acting as Forwards or not. */
	private static MainWindow forwardCountBoard(boolean monsterActs, boolean backupActs) {
		MainWindow mw = handGateBoard(0, 0);
		placeP1Forward(mw, makeForward("Foe", "Ice", 2, 20000));
		placeP2Forward(mw, makeForward("Own", "Fire", 3, 7000));
		actingMonster(mw, false, "Fire");
		actingBackup(mw, false, "Water");
		if (!monsterActs) mw.p2MonsterTempForwardPower.clear();
		if (!backupActs) mw.p2BackupTempForwardPower.clear();
		return mw;
	}

	/** What the power of all P2's Forwards comes to, those acting as Forwards included. */
	private static int p2sTotalPower(MainWindow mw) {
		return mw.slotsOfType(false, true, false, false).stream()
				.mapToInt(t -> mw.fieldForwardPower(false, t.zone(), t.idx())).sum();
	}

	@Test
	void amountsForEachForwardYouControlCountThoseActingAsForwards() {
		Map<String, Integer> damage = Map.of(
				"Choose 1 Forward. Deal it 2000 damage for each Forward you control.", 2000,                       // 29-074H Moogle Trio
				"choose 1 Forward opponent controls. Deal it 4000 damage for each Forward you control.", 4000,     // 10-071R Cid (MOBIUS)
				"choose 1 Forward opponent controls. Deal it 2000 damage for each Forward you control (up to 3 Forwards).", 2000);
		Map<String, Integer> powerLoss = Map.of(
				"choose 1 Forward opponent controls. It loses 2000 power for each Forward you control until the end of the turn.", 2000,
				"choose 1 Forward opponent controls. It loses 1000 power for each Forward you control until the end of the turn.", 1000,
				"Choose 1 Forward. Until the end of the turn, it loses 2000 power for each Forward you control.", 2000); // PR-109 Yuna
		for (boolean monster : new boolean[] { false, true })
			for (boolean backup : new boolean[] { false, true }) {
				int forwards = 1 + (monster ? 1 : 0) + (backup ? 1 : 0);
				damage.forEach((text, each) -> {
					MainWindow mw = forwardCountBoard(monster, backup);
					p2Resolves(mw, text);
					assertEquals(each * forwards, mw.p1ForwardDamage.get(0), forwards + " Forwards: " + text);
				});
				powerLoss.forEach((text, each) -> {
					MainWindow mw = forwardCountBoard(monster, backup);
					p2Resolves(mw, text);
					assertEquals(20000 - each * forwards, mw.effectiveP1ForwardPower(0), forwards + " Forwards: " + text);
				});
			}
	}

	@Test
	void firionStopsAtThreeForwardsWhateverTheyAre() {
		MainWindow mw = forwardCountBoard(true, true);
		placeP2Forward(mw, makeForward("Fourth", "Wind", 3, 7000));
		p2Resolves(mw, "choose 1 Forward opponent controls. Deal it 2000 damage for each Forward you control (up to 3 Forwards).");
		assertEquals(6000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void wakkaAndQuachoQueenRaiseByEveryForwardYouControl() {
		for (boolean monster : new boolean[] { false, true })
			for (boolean backup : new boolean[] { false, true }) {
				int others = (monster ? 1 : 0) + (backup ? 1 : 0);
				MainWindow mw = forwardCountBoard(monster, backup);
				int before = p2sTotalPower(mw);
				p2Resolves(mw, QUACHO_QUEEN_3_132R);
				assertEquals(before + 1000 * (1 + others), p2sTotalPower(mw), "Quacho Queen, " + others + " acting");

				mw = forwardCountBoard(monster, backup);
				mw.gameState.startFirstTurn(GameState.Player.P2);
				placeP2Forward(mw, makeForwardWithText("Wakka", "Water", 4, 8000, WAKKA_1_216S));
				before = p2sTotalPower(mw);
				mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(mw.p2ForwardCards.get(1), false);
				resolveStack(mw);
				assertEquals(before + 1000 * (2 + others), p2sTotalPower(mw), "Wakka, " + others + " acting");
			}
	}

	@Test
	void aFilteredCountTakesOnlyTheActingForwardsThatFit() {
		String tifa = "choose 1 Forward opponent controls. Deal it 4000 damage for each Category VII Forward you control.";
		String cetia = "choose 1 Forward. Deal it 4000 damage for each Job Warrior of the Crystal Forward you control.";
		String akstar = "choose 1 Forward opponent controls. Deal it 3000 damage for each Forward of cost 3 you control.";
		String yenke = "Choose 1 Forward. It gains +1000 power for each Earth Forward you control until the end of the turn.";
		for (boolean acting : new boolean[] { false, true }) {
			Supplier<MainWindow> board = () -> {
				MainWindow mw = handGateBoard(0, 0);
				placeP1Forward(mw, makeForward("Foe", "Ice", 2, 20000));
				placeP2Forward(mw, dealt("Own", "Fire", "Forward", 5, 7000, "Knight", "I", ""));
				for (CardData c : List.of(dealt("Fits", "Earth", "Monster", 3, 0, "Warrior of the Crystal", "VII", ""),
						dealt("Does Not", "Wind", "Monster", 2, 0, "Soldier", "VI", ""))) {
					mw.gameState.getIdentity().put(c, false);
					mw.placeP2CardInMonsterZone(c);
					if (acting) mw.p2MonsterTempForwardPower.put(c, 5000);
				}
				return mw;
			};
			Map.of(tifa, 4000, cetia, 4000, akstar, 3000).forEach((text, each) -> {
				MainWindow mw = board.get();
				p2Resolves(mw, text);
				assertEquals(acting ? each : 0, mw.p1ForwardDamage.get(0), text);
			});
			MainWindow mw = board.get();
			int before = p2sTotalPower(mw);
			p2Resolves(mw, yenke);
			assertEquals(before + (acting ? 1000 : 0), p2sTotalPower(mw), yenke);
		}
	}

	@Test
	void aCardThatIsTwoOfTheTypesCountsOnce() {
		for (boolean acting : new boolean[] { false, true }) {
			MainWindow mw = forwardCountBoard(acting, acting);
			p2Resolves(mw, "Choose 1 Forward. Deal it 1000 damage for each Character you control.");
			assertEquals(3000, mw.p1ForwardDamage.get(0));
		}
		// 12-124L Thancred
		String thancred = "choose 1 active Forward opponent controls. If its cost is equal to or less than the number of Lightning "
				+ "Forwards and/or Lightning Backups you control, break it.";
		for (int cost : new int[] { 2, 3 })
			for (boolean monster : new boolean[] { false, true }) {
				MainWindow mw = handGateBoard(0, 0);
				placeP1Forward(mw, makeForward("Foe", "Ice", cost, 7000));
				placeP2Forward(mw, makeForward("Thancred", "Lightning", 5, 8000));
				actingBackup(mw, false, "Lightning");
				if (monster) actingMonster(mw, false, "Lightning");
				p2Resolves(mw, thancred);
				assertEquals(cost > (monster ? 3 : 2) ? 1 : 0, mw.p1ForwardCards.size(), "cost " + cost + ", acting Monster: " + monster);
			}
	}

	@Test
	void andoriaCountsTheForwardsYouControlAsSheResolves() {
		// 17-108C Andoria
		for (boolean acting : new boolean[] { false, true }) {
			MainWindow mw = forwardCountBoard(acting, false);
			p2Resolves(mw, "choose 1 Forward. If you control 2 or more Forwards, put it at the bottom of its owner's deck.");
			assertEquals(acting ? 0 : 1, mw.p1ForwardCards.size());
		}
	}

	@Test
	void jechtGainsForEachForwardTheOpponentControls() {
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData jecht = dealt("Jecht", "Fire", "Forward", 5, 8000, "Guardian", "X", JECHT_1_015L), foe = makeForward("Foe", "Ice", 2, 5000);
			if (isP1) placeP1Forward(mw, jecht); else placeP2Forward(mw, jecht);
			if (isP1) placeP2Forward(mw, foe); else placeP1Forward(mw, foe);
			IntSupplier power = () -> isP1 ? mw.effectiveP1ForwardPower(0) : mw.effectiveP2ForwardPower(0);
			assertEquals(9000, power.getAsInt());
			actingMonster(mw, isP1, "Fire");
			assertEquals(9000, power.getAsInt(), "his own side's");
			actingMonster(mw, !isP1, "Fire");
			actingBackup(mw, !isP1, "Water");
			assertEquals(11000, power.getAsInt());
			(isP1 ? mw.p2MonsterTempForwardPower : mw.p1MonsterTempForwardPower).clear();
			assertEquals(10000, power.getAsInt(), "the Monster is only a Monster again");
		}
	}

	@Test
	void theFieldCountsAgreeOnWhatAForwardIsForEitherPlayer() {
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData sophie = categoryCard("Sophie", "Wind", "Forward", 3, "FFBE");
			if (isP1) placeP1Forward(mw, sophie); else placeP2Forward(mw, sophie);
			actingMonster(mw, isP1, "Fire");
			actingBackup(mw, isP1, "Water");
			GameContext own = mw.buildGameContext(isP1), theirs = mw.buildGameContext(!isP1);
			Map.of("Forward", 3, "Forwards", 3, "Character", 3, "Characters", 3, "Monsters", 1, "Backups", 1)
					.forEach((type, count) -> assertEquals(count, own.ownFieldCount(type), type));
			assertEquals(3, own.countSelfFieldCards(true, false, false, null, null));
			assertEquals(3, theirs.countOppFieldCards(true, false, false, null, null, null, null));
			assertEquals(0, own.countOppFieldCards(true, true, true, null, null, null, null));
			assertEquals(2, own.countSelfFieldCardsExcluding(true, false, false, sophie), "19-045H Sophie leaves herself out");
			assertEquals(1, own.selfFieldCount("Water", true, false, false));
			assertEquals(1, own.selfFieldCount("Water", true, true, true));
			assertEquals(1, own.ownFieldCountByCategory("FFBE", "Forwards"));

			// A Forward that is also a Monster in all situations is one card of either type.
			MainWindow both = new MainWindow();
			if (isP1) placeP1Forward(both, alsoAMonster("Fritt", 3)); else placeP2Forward(both, alsoAMonster("Fritt", 3));
			for (String type : List.of("Forward", "Monster", "Character"))
				assertEquals(1, both.buildGameContext(isP1).ownFieldCount(type), type);
			assertEquals(1, both.buildGameContext(isP1).selfFieldCount("Fire", false, false, true));
			assertEquals(1, both.buildGameContext(isP1).countSelfFieldCards(true, false, true, null, null));
		}
	}

	// =========================================================================================
	// "The highest power Forward you control", "all the other Forwards opponent controls" and "all the
	// Forwards opponent controls lose …": a Monster or Backup acting as a Forward is one of them. (Board
	// behaviour.)
	// =========================================================================================

	private static final String OVJANG_AND_MNEJING_17_085R = "Choose 1 Character. It loses all its abilities until the end of the turn.";
	private static final String MALBORO_24_105R = "until the end of the turn, all the Forwards opponent controls lose all their abilities and "
			+ "3000 power.";
	private static final String ANDREA_RHODEA_16_106R = "All the Forwards opponent controls lose all abilities until the end of the turn.";

	private static void placeForward(MainWindow mw, boolean isP1, CardData card) {
		if (isP1) placeP1Forward(mw, card); else placeP2Forward(mw, card);
	}

	/** The damage on the card, wherever it stands on {@code isP1}'s field, or -1 when it has left. */
	private static int damageOn(MainWindow mw, boolean isP1, CardData card) {
		ForwardTarget t = mw.findFieldSlot(card, isP1);
		return t == null ? -1 : mw.fieldCombatDamage(isP1, t.zone(), t.idx());
	}

	@Test
	void theHighestPowerForwardMayBeOneActingAsAForward() {
		String atomos = "Choose 1 Forward. Deal it damage equal to the highest power Forward you control."; // 3-074R
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			placeP1Forward(mw, makeForward("Foe", "Ice", 3, 20000));
			placeP2Forward(mw, makeForward("Own", "Fire", 3, 3000));
			if (backup) actingBackup(mw, false, "Fire"); else actingMonster(mw, false, "Fire");
			p2Resolves(mw, atomos);
			assertEquals(5000, mw.p1ForwardDamage.get(0), "acting Backup: " + backup);
			mw.p2MonsterTempForwardPower.clear();
			mw.p2BackupTempForwardPower.clear();
			p2Resolves(mw, atomos);
			assertEquals(8000, mw.p1ForwardDamage.get(0), "3000 more, off the Forward alone");
		}
		// 13-053R Alexander, whose former is the Monster itself: 5000 and the 3000 it has just gained.
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Foe", "Ice", 3, 20000));
		actingMonster(mw, false, "Fire");
		for (int i = 0; i < 5; i++) mw.gameState.getP2DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
		p2Resolves(mw, "Choose 1 Forward you control and up to 1 Forward opponent controls. Until the end of the turn, the former gains "
				+ "+3000 power and \"This Forward cannot become dull by your opponent's Summons or abilities.\" If you have received 5 points "
				+ "of damage or more, also deal the latter damage equal to the highest power Forward you control.");
		assertEquals(8000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void theWeakestForwardMayBeOneActingAsAForward() {
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			placeForward(mw, isP1, makeForward("Strong", "Ice", 3, 9000));
			GameContext other = mw.buildGameContext(!isP1);
			assertEquals(9000, other.opponentLowestForwardPower());
			actingMonster(mw, isP1, "Fire");
			assertEquals(5000, other.opponentLowestForwardPower(), "4-141C Mime");
		}
	}

	@Test
	void bladeBeamSplashesThoseActingAsForwards() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean aimedAtTheMonster : new boolean[] { false, true }) {
				MainWindow mw = new MainWindow();
				CardData first = makeForward("First", "Ice", 3, 9000), second = makeForward("Second", "Ice", 3, 9000);
				CardData monster = makeMonsterWithText("Monster", "Fire", ""), plain = makeMonsterWithText("Plain", "Fire", "");
				CardData backup = makePlainBackup("Backup", "Water", 2);
				placeForward(mw, !isP1, first);
				placeForward(mw, !isP1, second);
				ForwardTarget monsterSlot = acting(mw, !isP1, monster);
				acting(mw, !isP1, plain);
				(isP1 ? mw.p2MonsterTempForwardPower : mw.p1MonsterTempForwardPower).remove(plain);
				acting(mw, !isP1, backup);
				CardData own = makeMonsterWithText("Own", "Fire", "");
				acting(mw, isP1, own);

				GameContext ctx = mw.buildGameContext(isP1);
				ctx.preloadTargets(List.of(aimedAtTheMonster ? monsterSlot : new ForwardTarget(!isP1, 0, ForwardTarget.CardZone.FORWARD)));
				ActionResolver.parse(BLADE_BEAM_EFFECT, null).accept(ctx);
				assertEquals(aimedAtTheMonster ? 4000 : 8000, damageOn(mw, !isP1, first));
				assertEquals(aimedAtTheMonster ? -1 : 4000, damageOn(mw, !isP1, monster), "8000 breaks it, 4000 does not");
				assertEquals(4000, damageOn(mw, !isP1, second));
				assertEquals(4000, damageOn(mw, !isP1, backup));
				assertEquals(0, damageOn(mw, !isP1, plain), "only a Monster");
				assertEquals(0, damageOn(mw, isP1, own), "the user's own");
			}
	}

	@Test
	void marachAndYunaReachEveryOtherForwardWhateverItIs() {
		for (boolean spareTheMonster : new boolean[] { false, true }) {
			// P1's effect, so the CPU selects: the cheapest it has.
			Function<String, MainWindow> after = text -> {
				MainWindow mw = new MainWindow();
				placeP2Forward(mw, makeForward("Forward", "Ice", spareTheMonster ? 6 : 1, 9000));
				acting(mw, false, dealt("Monster", "Fire", "Monster", spareTheMonster ? 1 : 6, 0, "", "", ""));
				acting(mw, false, makePlainBackup("Backup", "Water", 4));
				ActionResolver.parse(text, makeForward("Source", "Ice", 3, 7000)).accept(mw.buildGameContext(true));
				return mw;
			};
			MainWindow marach = after.apply(MARACH_TEXT);
			assertEquals(spareTheMonster ? 4000 : 0, marach.p2ForwardDamage.get(0));
			assertEquals(spareTheMonster ? 0 : 4000, marach.p2MonsterDamage.get(0));
			assertEquals(4000, damageOn(marach, false, marach.p2BackupCards[0]));

			MainWindow yuna = after.apply(YUNA_18_033R);
			assertEquals(spareTheMonster, yuna.p2ForwardStates.get(0) == CardState.DULL && yuna.p2ForwardFrozen.get(0));
			assertEquals(!spareTheMonster, yuna.p2MonsterStates.get(0) == CardState.DULL && yuna.p2MonsterFrozen.get(0));
			assertTrue(yuna.p2BackupStates[0] == CardState.DULL && yuna.p2BackupFrozen[0]);
		}
	}

	@Test
	void amidatelionTakesTheKeywordsOfThoseActingAsForwards() {
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData forward = makeTraitCard("Forward", "Ice", "Forward", "First Strike[[br]]");
			CardData monster = makeTraitCard("Monster", "Fire", "Monster", "Haste[[br]]"), backup = makeTraitCard("Backup", "Water", "Backup", "Brave[[br]]");
			CardData plain = makeTraitCard("Plain", "Fire", "Monster", "Haste[[br]]");
			placeForward(mw, !isP1, forward);
			for (CardData c : List.of(monster, backup, plain)) acting(mw, !isP1, c);
			(isP1 ? mw.p2MonsterTempForwardPower : mw.p1MonsterTempForwardPower).remove(plain);
			(isP1 ? mw.p2MonsterTempTraits : mw.p1MonsterTempTraits).put(monster, EnumSet.of(CardData.Trait.BRAVE, CardData.Trait.CANNOT_BE_BROKEN));
			Map<CardData, CardData.Trait> printed = Map.of(forward, CardData.Trait.FIRST_STRIKE, monster, CardData.Trait.HASTE,
					backup, CardData.Trait.BRAVE, plain, CardData.Trait.HASTE);
			printed.forEach((c, trait) -> assertTrue(mw.effectiveCardHasTrait(c, !isP1, trait), c.name()));

			ActionResolver.parse(AMIDATELION_EFFECT, makeForward("Amidatelion", "Water", 2, 0)).accept(mw.buildGameContext(isP1));
			printed.forEach((c, trait) -> assertEquals(c == plain, mw.effectiveCardHasTrait(c, !isP1, trait), c.name()));
			assertFalse(mw.effectiveCardHasTrait(monster, !isP1, CardData.Trait.BRAVE), "one it had been given");
			assertTrue(mw.effectiveCardHasTrait(monster, !isP1, CardData.Trait.CANNOT_BE_BROKEN), "not one of the three");
			assertFalse(mw.lostAbilitiesCards.contains(monster));

			mw.fireEndOfTurnEffects(isP1);
			for (CardData c : List.of(monster, backup))
				assertTrue(mw.effectiveCardHasTrait(c, !isP1, printed.get(c)), c.name() + ", the turn over");
		}
	}

	@Test
	void thoseActingAsForwardsLoseAllTheirAbilitiesWithTheForwards() {
		String xande = "All the Job Knight Forwards opponent controls lose all their abilities until the end of the turn."; // 27-010L, naming Knight
		for (boolean isP1 : new boolean[] { true, false })
			for (String text : List.of(ANDREA_RHODEA_16_106R, MALBORO_24_105R, xande)) {
				MainWindow mw = new MainWindow();
				CardData forward = dealt("Forward", "Ice", "Forward", 3, 9000, "Knight", "", "");
				CardData monster = dealt("Monster", "Fire", "Monster", 3, 0, "Knight", "", "Haste[[br]]When Monster attacks, draw 1 card.");
				CardData backup = dealt("Backup", "Water", "Backup", 3, 0, "Soldier", "", ""), plain = dealt("Plain", "Fire", "Monster", 3, 0, "Knight", "", "");
				placeForward(mw, !isP1, forward);
				for (CardData c : List.of(monster, backup, plain)) acting(mw, !isP1, c);
				(isP1 ? mw.p2MonsterTempForwardPower : mw.p1MonsterTempForwardPower).remove(plain);
				var given = isP1 ? mw.p2MonsterTempTraits : mw.p1MonsterTempTraits;
				given.put(monster, EnumSet.of(CardData.Trait.BRAVE));

				ActionResolver.parse(text, makeForward("Source", "Fire", 3, 7000)).accept(mw.buildGameContext(isP1));
				for (CardData c : List.of(forward, monster)) assertTrue(mw.lostAbilitiesCards.contains(c), c.name() + ": " + text);
				assertEquals(!text.equals(xande), mw.lostAbilitiesCards.contains(backup), "no Knight: " + text);
				assertFalse(mw.lostAbilitiesCards.contains(plain), "no Forward: " + text);
				for (CardData.Trait trait : List.of(CardData.Trait.HASTE, CardData.Trait.BRAVE))
					assertFalse(mw.effectiveCardHasTrait(monster, !isP1, trait), trait + ": " + text);
				int loss = text.equals(MALBORO_24_105R) ? 3000 : 0;
				assertEquals(9000 - loss, powerOf(mw, !isP1, forward));
				assertEquals(5000 - loss, powerOf(mw, !isP1, monster));
				assertEquals(5000 - loss, powerOf(mw, !isP1, backup));

				given.put(monster, EnumSet.of(CardData.Trait.FIRST_STRIKE));
				assertTrue(mw.effectiveCardHasTrait(monster, !isP1, CardData.Trait.FIRST_STRIKE), "given since: " + text);
				mw.fireEndOfTurnEffects(isP1);
				assertFalse(mw.lostAbilitiesCards.contains(monster), "the turn over: " + text);
			}
	}

	@Test
	void aMonsterThatLosesTheAbilityMakingItAForwardIsNoLongerOne() {
		// 23-006R Soulcage
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData soulcage = dealt("Soulcage", "Fire", "Monster", 3, 0, "Monster", "", "If you control 2 or more Monsters, Soulcage also becomes "
					+ "a Forward with 9000 power.");
			CardData madeOne = makeMonsterWithText("Made One", "Fire", "");
			mw.gameState.getIdentity().put(soulcage, !isP1);
			if (isP1) mw.placeP2CardInMonsterZone(soulcage); else mw.placeCardInMonsterZone(soulcage);
			acting(mw, !isP1, madeOne);
			assertTrue(mw.isFieldForward(soulcage, !isP1));

			ActionResolver.parse(ANDREA_RHODEA_16_106R, makeForward("Andrea", "Fire", 3, 7000)).accept(mw.buildGameContext(isP1));
			assertFalse(mw.isFieldForward(soulcage, !isP1));
			assertTrue(mw.isFieldForward(madeOne, !isP1), "an effect made it one, not an ability of its own");
			mw.fireEndOfTurnEffects(isP1);
			assertTrue(mw.isFieldForward(soulcage, !isP1), "the turn over");
		}
	}

	@Test
	void theCharacterChosenIsTheOneThatLosesItsAbilities() {
		for (boolean isP1 : new boolean[] { true, false })
			for (int pick = 0; pick < 3; pick++) {
				MainWindow mw = new MainWindow();
				List<CardData> theirs = List.of(makeForward("Forward", "Ice", 3, 9000), makeMonsterWithText("Monster", "Fire", ""),
						makePlainBackup("Backup", "Water", 2));
				placeForward(mw, !isP1, theirs.get(0));
				acting(mw, !isP1, theirs.get(1));
				(isP1 ? mw.p2MonsterTempForwardPower : mw.p1MonsterTempForwardPower).clear();
				placeBackup(mw, theirs.get(2), !isP1);
				GameContext ctx = mw.buildGameContext(isP1);
				ctx.preloadTargets(List.of(mw.findFieldSlot(theirs.get(pick), !isP1)));
				ActionResolver.parse(OVJANG_AND_MNEJING_17_085R, makeForward("Mnejing", "Earth", 3, 7000)).accept(ctx);
				for (int i = 0; i < 3; i++)
					assertEquals(i == pick, mw.lostAbilitiesCards.contains(theirs.get(i)), theirs.get(pick).name() + " chosen, " + theirs.get(i).name());
			}
	}

	@Test
	void aPowerChangeOfAllTheForwardsReachesThoseActingAsForwards() {
		String tchakka = "All the Forwards opponent controls lose 2000 power until the end of the turn."; // 18-092C
		String ozma = "All the Forwards opponent controls lose 2000 power for each CP required to play them until the end of the turn."; // 5-124H
		String gain = "All the Forwards you control gain +1000 power until the end of the turn.";
		for (boolean isP1 : new boolean[] { true, false }) {
			Function<String, int[]> powers = text -> {
				MainWindow mw = new MainWindow();
				boolean side = text.equals(gain) == isP1;
				List<CardData> cards = List.of(dealt("Forward", "Ice", "Forward", 1, 9000, "", "", ""), dealt("Monster", "Fire", "Monster", 1, 0, "", "", ""),
						dealt("Backup", "Water", "Backup", 2, 0, "", "", ""));
				placeForward(mw, side, cards.get(0));
				acting(mw, side, cards.get(1));
				acting(mw, side, cards.get(2));
				ActionResolver.parse(text, makeForward("Source", "Fire", 3, 7000)).accept(mw.buildGameContext(isP1));
				return cards.stream().mapToInt(c -> powerOf(mw, side, c)).toArray();
			};
			assertArrayEquals(new int[] { 7000, 3000, 3000 }, powers.apply(tchakka));
			assertArrayEquals(new int[] { 7000, 3000, 1000 }, powers.apply(ozma));
			assertArrayEquals(new int[] { 10000, 6000, 6000 }, powers.apply(gain));
		}
	}

	@Test
	void aCharacterActingAsAForwardLeftWithoutPowerIsPutIntoTheBreakZone() {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("One", "Ice", 2, 5000), makeForward("Two", "Ice", 2, 5000), makeForward("Three", "Ice", 2, 5000));
		placeP1Forward(mw, makeForward("Strong", "Ice", 3, 9000));
		actingMonster(mw, true, "Fire");
		actingBackup(mw, false, "Water");
		CardData monster = mw.p1MonsterCards.get(0), backup = mw.p2BackupCards[0];
		// 8-135H Ark
		p2Resolves(mw, "All the Forwards lose 8000 power until the end of the turn. Draw 1 card for each Forward whose power became 0 or less "
				+ "due to the previous effect.");
		assertTrue(mw.gameState.getP1BreakZone().contains(monster));
		assertTrue(mw.gameState.getP2BreakZone().contains(backup));
		assertEquals(1, mw.p1ForwardCards.size());
		assertEquals(2, mw.gameState.getP2Hand().size(), "one card for each of the two");
	}

	// =========================================================================================
	// "All the Forwards you control gain …" a keyword, a protection, a second attack, or power by Job,
	// name, Element or Category: a Monster or Backup acting as a Forward is one of them, and attacks no
	// more often than any Forward. (Board behaviour.)
	// =========================================================================================

	private static final String ASURA_23_039R = "Activate all the Forwards you control. Until the end of the turn, all the Forwards you control gain "
			+ "\"This Forward cannot be returned to its owner's hand by your opponent's Summons or abilities.\" and "
			+ "\"The power of this Forward cannot be decreased by your opponent's Summons or abilities.\"";
	private static final String TENZEN_24_115R = "until the end of the turn, all the Job Samurai Forwards and Card Name Samurai Forwards you control "
			+ "gain +3000 power, Brave and \"This Forward can attack twice in the same turn.\"";

	/** A Monster or, when {@code backup}, a Backup of the name, Element, Job and Category given. */
	private static CardData ofKind(boolean backup, String name, String element, String job, String category) {
		return dealt(name, element, backup ? "Backup" : "Monster", 2, 0, job, category, "");
	}

	@Test
	void aKeywordForAllTheForwardsReachesOneActingAsAForward() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData mine = ofKind(backup, "Mine", "Fire", null, "XIV"), stranger = ofKind(backup, "Stranger", "Fire", null, "VII"),
					resting = ofKind(backup, "Resting", "Fire", null, "XIV"), theirs = ofKind(backup, "Theirs", "Fire", null, "XIV");
			acting(mw, false, mine);
			acting(mw, false, stranger);
			acting(mw, true, theirs);
			if (backup) placeBackup(mw, resting, false); else mw.placeP2CardInMonsterZone(resting);

			// 14-015R Zenos
			p2Resolves(mw, "all the Category XIV Forwards you control gain Haste until the end of the turn.");
			assertTrue(has(mw, false, mine, CardData.Trait.HASTE));
			assertFalse(has(mw, false, stranger, CardData.Trait.HASTE), "another Category");
			assertFalse(has(mw, false, resting, CardData.Trait.HASTE), "not acting as a Forward");
			assertFalse(has(mw, true, theirs, CardData.Trait.HASTE), "the opponent's");

			// 27-124S Cloud
			p2Resolves(mw, "until the end of the turn, all the Forwards you control gain +3000 power and Brave.");
			assertTrue(has(mw, false, mine, CardData.Trait.BRAVE));
			assertTrue(has(mw, false, stranger, CardData.Trait.BRAVE));
			assertEquals(8000, powerOf(mw, false, mine));
			assertFalse(has(mw, false, resting, CardData.Trait.BRAVE));
		}
	}

	@Test
	void aKeywordGrantedToOneActingAsAForwardCountsForAFieldAbilityThatAsksForIt() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			placeP2Forward(mw, dealt("Ash", "Earth", "Forward", 4, 8000, null, "XII", // 21-062H
					"The Forwards with Brave other than Ash you control gain +3000 power."));
			CardData ally = ofKind(backup, "Ally", "Earth", null, null);
			acting(mw, false, ally);
			assertEquals(5000, powerOf(mw, false, ally));
			p2Resolves(mw, "until the end of the turn, all the Forwards you control gain +3000 power and Brave.");
			assertEquals(11000, powerOf(mw, false, ally));
		}
	}

	@Test
	void powerByJobElementOrCategoryReachesOneActingAsAForwardOnce() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData both = ofKind(backup, "Both", "Earth", "Warrior", "MOBIUS"), neither = ofKind(backup, "Neither", "Fire", "Thief", "VII");
			acting(mw, false, both);
			acting(mw, false, neither);

			// 15-059C Llyud
			p2Resolves(mw, "all the Job Warrior Forwards you control gain +3000 power until the end of the turn.");
			assertEquals(8000, powerOf(mw, false, both));
			assertEquals(5000, powerOf(mw, false, neither));

			// 13-057H Graff
			p2Resolves(mw, "all the Earth Forwards and Category MOBIUS Forwards you control gain +2000 power until the end of the turn.");
			assertEquals(10000, powerOf(mw, false, both), "Earth and Category MOBIUS, and one Forward");
			assertEquals(5000, powerOf(mw, false, neither));
		}
	}

	@Test
	void oneActingAsAForwardAttacksAsOftenAsItsGrantAllows() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = p2MainPhase();
			CardData samurai = ofKind(backup, "Swordsman", "Fire", "Samurai", null);
			ForwardTarget slot = acting(mw, false, samurai);
			if (backup) mw.p2BackupPlayedOnTurn[slot.idx()] = -1; else mw.p2MonsterPlayedOnTurn.set(slot.idx(), -1);
			BooleanSupplier canAttack = () -> backup ? mw.p2BackupCanAttackAsForward(slot.idx()) : mw.p2MonsterCanAttackAsForward(slot.idx());

			p2Resolves(mw, TENZEN_24_115R);
			assertEquals(8000, powerOf(mw, false, samurai));
			assertTrue(has(mw, false, samurai, CardData.Trait.BRAVE));
			assertTrue(canAttack.getAsBoolean());
			mw.recordAttackDeclared(samurai);
			assertTrue(canAttack.getAsBoolean(), "a second attack");
			mw.recordAttackDeclared(samurai);
			assertFalse(canAttack.getAsBoolean(), "and no third, Brave or not");
		}
	}

	@Test
	void aBraveCharacterActingAsAForwardAttacksOncePerTurn() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = p2MainPhase();
			for (boolean isP1 : new boolean[] { true, false }) {
				CardData brave = makeTraitCard("Brave One", "Fire", backup ? "Backup" : "Monster", "Brave[[br]]");
				ForwardTarget slot = acting(mw, isP1, brave);
				if (backup) (isP1 ? mw.p1BackupPlayedOnTurn : mw.p2BackupPlayedOnTurn)[slot.idx()] = -1;
				else        (isP1 ? mw.p1MonsterPlayedOnTurn : mw.p2MonsterPlayedOnTurn).set(slot.idx(), -1);
				BooleanSupplier canAttack = () -> isP1 ? mw.p1CouldAttackWith(slot)
						: backup ? mw.p2BackupCanAttackAsForward(slot.idx()) : mw.p2MonsterCanAttackAsForward(slot.idx());
				assertTrue(canAttack.getAsBoolean());
				mw.recordAttackDeclared(brave);
				assertFalse(canAttack.getAsBoolean(), "Brave leaves it active, not free to attack again");
			}
		}
	}

	@Test
	void allTheForwardsCannotBeBrokenCoversOneActingAsAForward() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData shielded = ofKind(backup, "Shielded", "Fire", null, null), late = ofKind(backup, "Late", "Fire", null, null);
			acting(mw, false, shielded);
			// 12-122L Regis
			p2Resolves(mw, "All the Forwards you control gain \"This Forward cannot be broken\" until the end of the turn.");
			acting(mw, false, late);

			GameContext p1 = mw.buildGameContext(true);
			p1.breakTarget(mw.findFieldSlot(shielded, false));
			p1.breakTarget(mw.findFieldSlot(late, false));
			assertNotNull(mw.findFieldSlot(shielded, false), "broken by an effect");
			assertNull(mw.findFieldSlot(late, false), "it became a Forward after the shield");

			p1.damageTarget(mw.findFieldSlot(shielded, false), 9000);
			resolveStack(mw);
			assertNotNull(mw.findFieldSlot(shielded, false), "broken by damage");
		}
	}

	@Test
	void asuraProtectsOneActingAsAForward() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData guarded = ofKind(backup, "Guarded", "Fire", null, null), late = ofKind(backup, "Late", "Fire", null, null);
			ForwardTarget slot = acting(mw, false, guarded);
			if (backup) mw.p2BackupStates[slot.idx()] = CardState.DULL; else mw.p2MonsterStates.set(slot.idx(), CardState.DULL);
			p2Resolves(mw, ASURA_23_039R);
			assertEquals(CardState.ACTIVE, mw.fieldSlotStateAt(mw.findFieldSlot(guarded, false)));
			acting(mw, false, late);

			GameContext p1 = mw.buildGameContext(true);
			p1.reduceTarget(mw.findFieldSlot(guarded, false), 2000, EnumSet.noneOf(CardData.Trait.class));
			p1.reduceTarget(mw.findFieldSlot(late, false), 2000, EnumSet.noneOf(CardData.Trait.class));
			assertEquals(5000, powerOf(mw, false, guarded));
			assertEquals(3000, powerOf(mw, false, late), "it became a Forward after Asura");

			// Both at once, so neither slot has moved when the other is asked for.
			p1.applyMassFieldEffect(GameContext.MassAction.RETURN_TO_HAND, true, false, false, true, false, null, -1, null, -1, null, null);
			assertNotNull(mw.findFieldSlot(guarded, false), "returned to the hand");
			assertNull(mw.findFieldSlot(late, false));
			assertTrue(mw.gameState.getP2Hand().contains(late));
		}
	}

	@Test
	void cidSophiarMovesKeywordsBetweenCharactersActingAsForwards() {
		for (String backupName : List.of("Bold", "Hasty")) {
			MainWindow mw = new MainWindow();
			CardData monster = makeTraitCard("Hasty", "Fire", "Monster", "Haste[[br]]"), backup = makeTraitCard(backupName, "Fire", "Backup", "Brave[[br]]");
			acting(mw, false, monster);
			acting(mw, true, backup);
			// 15-072R Cid Sophiar
			p2Resolves(mw, "Choose 1 Forward and 1 other Forward. Until the end of the turn, the former loses Haste, First Strike and Brave. "
					+ "Then, the latter gains all the abilities lost by the previous effect until the end of the turn.");
			boolean monsterGained = has(mw, false, monster, CardData.Trait.BRAVE);
			for (CardData.Trait keyword : List.of(CardData.Trait.HASTE, CardData.Trait.BRAVE)) {
				assertEquals(monsterGained, has(mw, false, monster, keyword), "the latter has both keywords, the former neither: " + keyword);
				assertEquals(!monsterGained, has(mw, true, backup, keyword), "the latter has both keywords, the former neither: " + keyword);
			}
		}
	}

	@Test
	void oneOtherForwardIsNeverTheOneActingAsAForwardAlreadyChosen() {
		MainWindow mw = new MainWindow();
		acting(mw, true, ofKind(true, "Only", "Fire", null, null));
		// 24-008C Salamander (XII RW)
		List<StackChoice> chosen = ChoiceRehearsal.of(ActionResolver.parse("Choose 1 Forward and up to 1 other Forward. Deal the former 7000 damage. "
				+ "If you control 5 or more Backups, also deal the latter 5000 damage.", makeForward("Source", "Fire", 1, 1000)), mw.buildGameContext(false));
		assertEquals(1, chosen.get(0).targets().size());
		assertEquals(List.of(), chosen.get(1).targets(), "there is no other Forward");
	}

	// =========================================================================================
	// "Forwards of the same Element as [name]", "negate all damage dealt to all the Forwards you control",
	// the Forwards forming a party, and the CPU's Attack Phase: a Monster or Backup acting as a Forward is
	// one of them. (Board behaviour.)
	// =========================================================================================

	@Test
	void princessSarahRaisesOneActingAsAForwardOfHerElement() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData water = ofKind(backup, "Wet", "Water", null, null), fire = ofKind(backup, "Dry", "Fire", null, null),
					theirs = ofKind(backup, "Theirs", "Water", null, null);
			placeBackup(mw, makePlainBackup("Princess Sarah", "Water", 2), false);
			acting(mw, false, water);
			acting(mw, false, fire);
			acting(mw, true, theirs);
			// 11-128H
			p2Resolves(mw, "All the Forwards of the same Element as Princess Sarah you control gain +1000 power until the end of the turn.");
			assertEquals(6000, powerOf(mw, false, water));
			assertEquals(5000, powerOf(mw, false, fire));
			assertEquals(5000, powerOf(mw, true, theirs));
		}
	}

	@Test
	void negatingDamageReachesOneActingAsAForward() {
		String larsa = "Negate all damage dealt to all the Forwards you control."; // 9-119C
		String miwa = "activate all the Forwards you control and negate all damage dealt to them."; // 22-105H
		String arciela = "Choose 1 Forward. Negate all damage dealt to it. It gains +4000 power until the end of the turn."; // 17-065H
		for (boolean backup : new boolean[] { false, true })
			for (String text : List.of(larsa, miwa, arciela)) {
				MainWindow mw = new MainWindow();
				CardData hurt = ofKind(backup, "Hurt", "Fire", null, null);
				ForwardTarget slot = acting(mw, false, hurt);
				if (backup) mw.p2BackupStates[slot.idx()] = CardState.DULL; else mw.p2MonsterStates.set(slot.idx(), CardState.DULL);
				mw.buildGameContext(true).damageTarget(slot, 3000);
				assertEquals(3000, damageOn(mw, false, hurt));
				p2Resolves(mw, text);
				assertEquals(0, damageOn(mw, false, hurt), text);
				assertEquals(text.equals(miwa) ? CardState.ACTIVE : CardState.DULL, mw.fieldSlotStateAt(mw.findFieldSlot(hurt, false)), text);
			}
	}

	@Test
	void negatingDamageOnYourForwardsLeavesTheOpponentsAlone() {
		MainWindow mw = new MainWindow();
		CardData theirs = ofKind(true, "Theirs", "Fire", null, null);
		mw.buildGameContext(false).damageTarget(acting(mw, true, theirs), 3000);
		p2Resolves(mw, "Negate all damage dealt to all the Forwards you control.");
		assertEquals(3000, damageOn(mw, true, theirs));
	}

	@Test
	void aPartyBoostReachesAMemberActingAsAForward() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData chocobo = dealt("Chocobo", "Wind", "Forward", 2, 5000, null, null, "When Chocobo forms a party and attacks, Chocobo and all the "
					+ "Forwards forming a party with it gain +3000 power until the end of the turn."); // 1-075C
			CardData member = ofKind(backup, "Member", "Wind", null, null), bench = ofKind(backup, "Bench", "Wind", null, null),
					lapsed = ofKind(backup, "Lapsed", "Wind", null, null);
			placeP2Forward(mw, chocobo);
			acting(mw, false, member);
			acting(mw, false, bench);
			acting(mw, false, lapsed);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(false, List.of(chocobo, member, lapsed));
			(backup ? mw.p2BackupTempForwardPower : mw.p2MonsterTempForwardPower).remove(lapsed);
			resolveStack(mw);
			assertEquals(8000, powerOf(mw, false, chocobo));
			assertEquals(8000, powerOf(mw, false, member));
			assertEquals(5000, powerOf(mw, false, bench), "not in the party");
			// 12-105L Yuna's "for each attacking Forward"
			assertEquals(2, mw.buildGameContext(false).currentPartyAttackerCount(), "the one no longer a Forward is not counted");
		}
	}

	@Test
	void aPartyMemberActingAsAForwardMayBeChosenAsAForwardFormingAParty() {
		TargetSpec spec = ActionResolver.targetSpec("Choose 1 Forward forming a party. It gains +2000 power until the end of the turn.", null); // 15-052C
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				MainWindow mw = new MainWindow();
				CardData partner = makeForward("Partner", "Wind", 2, 5000), member = ofKind(backup, "Member", "Wind", null, null);
				placeForward(mw, isP1, partner);
				ForwardTarget slot = acting(mw, isP1, member);
				acting(mw, isP1, ofKind(backup, "Bench", "Wind", null, null));
				(isP1 ? mw.p1DeclaredAttackers : mw.p2DeclaredAttackers).addAll(List.of(partner, member));
				for (boolean chooserIsP1 : new boolean[] { true, false })
					assertEquals(Set.of(mw.findFieldSlot(partner, isP1), slot),
							Set.copyOf(new GameContextImpl(mw, chooserIsP1, false).eligibleCharacters(spec)), "the two in the party");
			}
	}

	@Test
	void theCpuHasAnAttackPhaseWhenOnlyAnActingCharacterCanAttack() {
		for (boolean backup : new boolean[] { false, true })
			for (boolean arrivedThisTurn : new boolean[] { false, true }) {
				MainWindow mw = p2MainPhase();
				ForwardTarget slot = acting(mw, false, ofKind(backup, "Attacker", "Fire", null, null));
				int arrived = arrivedThisTurn ? mw.gameState.getTurnNumber() : -1;
				if (backup) mw.p2BackupPlayedOnTurn[slot.idx()] = arrived; else mw.p2MonsterPlayedOnTurn.set(slot.idx(), arrived);
				ComputerPlayer cpu = new ComputerPlayer(mw);
				cpu.enterP2AttackPhase();
				cpu.cancel();
				assertEquals(arrivedThisTurn ? GameState.GamePhase.MAIN_2 : GameState.GamePhase.ATTACK, mw.gameState.getCurrentPhase());
			}
	}

	// =========================================================================================
	// What else is handed to "all the Forwards you control" (or the opponent does): protection from being
	// chosen or blocked, a Counter, a triggered ability, a named Job or Element. A Monster or Backup acting
	// as a Forward is one of them. (Board behaviour.)
	// =========================================================================================

	/** What {@code chooserIsP1} may choose as "1 Forward" with a Summon or, not {@code asSummon}, an ability. */
	private static List<CardData> choosableForwards(MainWindow mw, boolean chooserIsP1, boolean asSummon, boolean exBurst) {
		mw.currentResolutionIsSummon = asSummon;
		try {
			return new GameContextImpl(mw, chooserIsP1, exBurst).eligibleCharacters(ActionResolver.targetSpec("Choose 1 Forward. Break it.", null))
					.stream().map(mw::fieldCardDataOrNull).toList();
		} finally {
			mw.currentResolutionIsSummon = false;
		}
	}

	@Test
	void theForwardsThatCannotBeChosenIncludeOneActingAsAForward() {
		String unsaganashi = "Activate all the Forwards you control. They cannot be chosen by your opponent's Summons or abilities this turn."; // 10-045C
		String cid = "All the Forwards you control gain 'This Forward cannot be chosen by your opponent's Summons.' until the end of the turn."; // 22-044R
		for (boolean backup : new boolean[] { false, true })
			for (String text : List.of(unsaganashi, cid)) {
				MainWindow mw = new MainWindow();
				CardData shielded = ofKind(backup, "Shielded", "Fire", null, null), late = ofKind(backup, "Late", "Fire", null, null);
				acting(mw, false, shielded);
				p2Resolves(mw, text);
				acting(mw, false, late);
				assertEquals(List.of(late), choosableForwards(mw, true, true, false), text);
				assertEquals(text.equals(cid), choosableForwards(mw, true, false, false).contains(shielded), "Cid's names Summons alone");
				assertTrue(choosableForwards(mw, false, true, false).contains(shielded), "its own controller may still choose it");
			}
	}

	@Test
	void theForwardsOfACostThatCannotBeChosenIncludeOneActingAsAForward() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData warrior = makeForward("Warrior of Light", "Light", 7, 9000);
			CardData three = dealt("Three", "Fire", backup ? "Backup" : "Monster", 3, 0, null, null, ""), two = ofKind(backup, "Two", "Fire", null, null),
					resting = dealt("Resting", "Fire", backup ? "Backup" : "Monster", 3, 0, null, null, "");
			placeP2Forward(mw, warrior);
			acting(mw, false, three);
			acting(mw, false, two);
			acting(mw, false, resting);
			(backup ? mw.p2BackupTempForwardPower : mw.p2MonsterTempForwardPower).remove(resting);
			// 21-121L
			ActionResolver.parse("Until the end of the turn, Warrior of Light and the Forwards of cost 3 you control gain \"This Forward cannot be "
					+ "chosen by your opponent's Summons or abilities.\"", warrior).accept(mw.buildGameContext(false));
			assertEquals(List.of(two), choosableForwards(mw, true, true, false));
			assertFalse(mw.cannotBeChosenBySummons.contains(resting), "no Forward as the shield was given");
		}
	}

	@Test
	void theForwardsAnExBurstCannotChooseIncludeOneActingAsAForward() {
		String ursula = "During this turn, the Forwards you control cannot be chosen by EX Bursts."; // 21-061H
		String wol = "All Forwards cannot be chosen by Summons' EX Bursts or Characters' EX Bursts this turn."; // 5-075L
		for (boolean backup : new boolean[] { false, true })
			for (String text : List.of(ursula, wol)) {
				MainWindow mw = new MainWindow();
				CardData mine = ofKind(backup, "Mine", "Fire", null, null), theirs = ofKind(backup, "Theirs", "Fire", null, null);
				acting(mw, false, mine);
				acting(mw, true, theirs);
				p2Resolves(mw, text);
				for (boolean asSummon : new boolean[] { true, false }) {
					assertEquals(text.equals(ursula) ? List.of(theirs) : List.of(), choosableForwards(mw, true, asSummon, true), text);
					assertEquals(2, choosableForwards(mw, true, asSummon, false).size(), "no EX Burst");
				}
				CardData bomb = makeForward("Bomb", "Fire", 3, 3000);
				for (boolean exBurst : new boolean[] { true, false })
					assertEquals(exBurst, mw.isProtectedFromEntry(mine, false, new StackEntry(bomb, null, null, true, 0, exBurst, List.of(),
							false, false, 0, 0, null, null)), "chosen anew by a card already on the Stack");
			}
	}

	@Test
	void ninjaKeepsBlockersOffOneActingAsAForward() {
		// 23-049C
		String ninja = "choose 1 Forward. It gains \"This Forward cannot be blocked by a Forward of cost 3 or more.\" until the end of the turn. If you "
				+ "control 5 or more Backups, all the Forwards you control gain \"This Forward cannot be blocked by a Forward of cost 3 or more.\" "
				+ "until the end of the turn instead.";
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 4; i++) placeBackup(mw, makePlainBackup("Backup " + i, "Water", 2), false);
		CardData backup = ofKind(true, "Backup 5", "Fire", null, null), monster = ofKind(false, "Monster", "Fire", null, null);
		acting(mw, false, backup);
		acting(mw, false, monster);
		p2Resolves(mw, ninja);
		assertEquals(Set.of(backup, monster), Set.copyOf(mw.p2CannotBeBlockedByCost.keySet()));

		MainWindow mine = new MainWindow();
		acting(mine, true, monster);
		ActionResolver.parse("all the Forwards you control gain \"This Forward cannot be blocked by a Forward of cost 3 or more.\" until the end of the turn.",
				makeForward("Source", "Fire", 1, 1000)).accept(mine.buildGameContext(true));
		assertTrue(mine.p1AttackerCostFiltersExclude(monster, 3));
		assertFalse(mine.p1AttackerCostFiltersExclude(monster, 2));
	}

	@Test
	void theGoddessesDoomReachesOneActingAsAForward() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData doomed = ofKind(backup, "Doomed", "Fire", null, null), late = ofKind(backup, "Late", "Fire", null, null),
					mine = ofKind(backup, "Mine", "Fire", null, null);
			acting(mw, true, doomed);
			acting(mw, false, mine);
			p2Resolves(mw, "place 1 Doom Counter on all the Forwards opponent controls."); // 20-057L
			acting(mw, true, late);
			assertEquals(List.of(1, 0, 0), List.of(doomed, late, mine).stream().map(c -> mw.gameState.getCounters(c, "Doom")).toList());
			p2Resolves(mw, "break all the Forwards opponent controls with a Doom Counter on them.");
			assertNull(mw.findFieldSlot(doomed, true));
			assertNotNull(mw.findFieldSlot(late, true));
		}
	}

	@Test
	void blacksmithsAttackAbilityReachesOneActingAsAForward() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData striker = ofKind(backup, "Striker", "Fire", null, null), victim = makeForward("Victim", "Ice", 4, 7000);
			acting(mw, false, striker);
			placeP1Forward(mw, victim);
			// 20-006C
			p2Resolves(mw, "until the end of the turn, all the Forwards you control gain \"When this Forward attacks, choose 1 Forward opponent "
					+ "controls. Deal it 7000 damage.\"");
			mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(striker, false);
			resolveStack(mw);
			assertTrue(mw.gameState.getP1BreakZone().contains(victim));
		}
	}

	@Test
	void hashmalsJobOrElementReachesOneActingAsAForwardUntilTheEndOfTheTurn() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData named = ofKind(backup, "Named", "Fire", "Thief", null), resting = ofKind(backup, "Resting", "Fire", null, null);
			acting(mw, false, named);
			acting(mw, false, resting);
			(backup ? mw.p2BackupTempForwardPower : mw.p2MonsterTempForwardPower).remove(resting);
			GameContext p2 = mw.buildGameContext(false); // 2-087R names one or the other
			p2.grantAllControlledForwardsJobUntilEOT("Samurai");
			p2.grantAllControlledForwardsElementUntilEOT("Ice");
			assertTrue(mw.meetsJobFilterEffective(named, "Samurai"));
			assertTrue(mw.meetsJobFilterEffective(named, "Thief"), "beside its own");
			assertTrue(mw.effectiveContainsElement(named, "Ice"));
			assertFalse(mw.meetsJobFilterEffective(resting, "Samurai"));
			assertFalse(mw.effectiveContainsElement(resting, "Ice"));
			p2Resolves(mw, "all the Job Samurai Forwards you control gain +3000 power until the end of the turn.");
			assertEquals(8000, powerOf(mw, false, named));

			mw.clearTurnScopedGrantsAndMarks();
			assertFalse(mw.meetsJobFilterEffective(named, "Samurai"));
		}
	}

	@Test
	void bartzHasTheJobsOfAForwardThatOnlyActsAsOne() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData bartz = makeBartz(); // 3-065L
			CardData samurai = ofKind(backup, "Acting", "Fire", "Samurai", null), ninja = ofKind(backup, "Resting", "Fire", "Ninja", null);
			placeP2Forward(mw, bartz);
			acting(mw, false, samurai);
			acting(mw, false, ninja);
			Map<CardData, Integer> promoted = backup ? mw.p2BackupTempForwardPower : mw.p2MonsterTempForwardPower;
			promoted.remove(ninja);
			acting(mw, true, ofKind(backup, "Theirs", "Fire", "Knight", null));
			assertEquals(Set.of("freelancer", "samurai"), mw.effectiveJobs(bartz));
			assertTrue(mw.meetsJobFilterEffective(bartz, "Samurai"));
			assertFalse(mw.meetsJobFilterEffective(bartz, "Ninja"), "a " + ninja.type() + " that is no Forward");
			assertFalse(has(mw, false, bartz, CardData.Trait.HASTE), "two Jobs are not three");
			assertEquals(List.of(bartz, samurai), new GameContextImpl(mw, false, false)
					.eligibleCharacters(ActionResolver.targetSpec("Choose 1 Job Samurai Forward. Activate it.", null)).stream().map(mw::fieldCardDataOrNull).toList());

			promoted.put(ninja, 5000);
			assertTrue(has(mw, false, bartz, CardData.Trait.HASTE), "three");
			promoted.clear();
			assertEquals(Set.of("freelancer"), mw.effectiveJobs(bartz));
		}
	}

	@Test
	void aBartzThatHasLostItsAbilitiesIsNotChosenByABorrowedJob() {
		MainWindow mw = new MainWindow();
		CardData bartz = makeBartz(), samurai = withJob("Cyan", "Samurai");
		placeP2Forward(mw, bartz);
		placeP2Forward(mw, samurai);
		mw.lostAbilitiesCards.add(bartz);
		assertEquals(List.of(samurai), new GameContextImpl(mw, false, false)
				.eligibleCharacters(ActionResolver.targetSpec("Choose 1 Job Samurai Forward. Activate it.", null)).stream().map(mw::fieldCardDataOrNull).toList());
	}

	@Test
	void aCardThatNamesItsElementBecomesItInWhicheverRow() {
		String text = "《1》: Name 1 Element other than Light and Dark. %s becomes the named Element until the end of the turn. You can only use this ability once per turn.";
		for (String type : List.of("Forward", "Backup")) // 12-105L Yuna, 7-071R Shantotto
			for (boolean isP1 : new boolean[] { true, false }) {
				MainWindow mw = new MainWindow();
				CardData card = dealt("Namer", "Earth", type, 2, type.equals("Forward") ? 5000 : 0, null, null, text.formatted("Namer"));
				if (type.equals("Forward")) placeForward(mw, isP1, card); else placeBackup(mw, card, isP1);
				GameContext ctx = spy(mw.buildGameContext(isP1));
				doReturn("Fire").when(ctx).selectElement(anyString(), any());
				ActionResolver.resolve(card.actionAbilities().get(0), card, mw.gameState, ctx, 0);
				assertEquals(Set.of("Fire"), mw.elementsNow(card), type);
				mw.fireEndOfTurnEffects(isP1);
				assertEquals(Set.of("Earth"), mw.elementsNow(card), type);
			}
	}

	@Test
	void elenasAttackConditionCountsAForwardThatOnlyActsAsOne() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			Map<CardData, Integer> promoted = backup ? mw.p2BackupTempForwardPower : mw.p2MonsterTempForwardPower;
			CardData elena = makeJobFieldForward("Elena", "Lightning", "Member of the Turks", ELENA_ATTACK_GATE); // 11-088R
			placeP2Forward(mw, elena);
			CardData fourth = ofKind(backup, "Fourth", "Fire", null, null), turk = ofKind(backup, "Reno", "Fire", "Member of the Turks", null);
			acting(mw, false, turk);
			assertFalse(mw.isFieldAbilityCannotAttack(elena, false), "a Member of the Turks beside her");
			promoted.remove(turk);
			assertTrue(mw.isFieldAbilityCannotAttack(elena, false), "who is no Forward now");

			for (int i = 0; i < 2; i++) placeP2Forward(mw, makeForward("Ally " + i, "Fire", 3, 5000));
			acting(mw, false, fourth);
			assertFalse(mw.isFieldAbilityCannotAttack(elena, false), "four Forwards");
			promoted.remove(fourth);
			assertTrue(mw.isFieldAbilityCannotAttack(elena, false), "three");
		}
	}

	@Test
	void sherlottaMakesTheElementOfAForwardThatOnlyActsAsOne() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				MainWindow mw = new MainWindow();
				CardData sherlotta = dealt("Sherlotta", "Earth", "Backup", 2, 0, null, "FFCC",
						"If Sherlotta is on the field, Sherlotta can produce CP of any Element of the Forwards you control."); // 13-058C
				placeBackup(mw, sherlotta, isP1);
				placeForward(mw, isP1, makeForward("Ally", "Ice", 3, 5000));
				CardData water = ofKind(backup, "Water", "Water", null, null);
				acting(mw, isP1, water);
				acting(mw, !isP1, ofKind(backup, "Theirs", "Wind", null, null));
				assertEquals(Set.of("Earth", "Ice", "Water"), Set.copyOf(mw.cpElementsOf(sherlotta, isP1, null)));
				(backup ? isP1 ? mw.p1BackupTempForwardPower : mw.p2BackupTempForwardPower
						: isP1 ? mw.p1MonsterTempForwardPower : mw.p2MonsterTempForwardPower).remove(water);
				assertEquals(Set.of("Earth", "Ice"), Set.copyOf(mw.cpElementsOf(sherlotta, isP1, null)));
			}
	}

	private static final String KING_OF_EBLAN_9_005H = "If your opponent doesn't control any Forwards, King of Eblan cannot attack.";
	private static final String LUNAFREYA_15_125R_GATE = "If you don't control a Card Name Noctis Forward, Lunafreya cannot attack or block.";
	private static final String ARIA_10_108R_GATE = "If you don't control any Forwards, Aria (III) does not activate during your Active Phase.";

	@Test
	void aNumberOfOpposingForwardsIncludesThoseThatOnlyActAsOne() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				MainWindow mw = new MainWindow();
				CardData phantom = dealt("Ephemeral Phantom", "Fire", "Forward", 2, 5000, null, null,
						"When your opponent controls 2 or more Forwards, Ephemeral Phantom gains +2000 power."); // 2-004C
				placeForward(mw, isP1, phantom);
				placeForward(mw, !isP1, makeForward("Foe", "Ice", 3, 5000));
				CardData second = ofKind(backup, "Second", "Ice", null, null);
				acting(mw, !isP1, second);
				assertEquals(7000, powerOf(mw, isP1, phantom), "P1: " + isP1 + ", Backup: " + backup);
				promoted(mw, !isP1, backup).remove(second);
				assertEquals(5000, powerOf(mw, isP1, phantom), "one Forward");
			}
	}

	@Test
	void aForwardOfAPowerIsLookedForAmongThoseThatOnlyActAsOne() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				MainWindow mw = new MainWindow();
				CardData yenke = dealt("Yenke", "Earth", "Forward", 3, 5000, null, "X",
						"If you control a Forward of power 9000 or more other than Yenke, Yenke gains +2000 power."); // 30-054C
				CardData estinien = dealt("Estinien", "Ice", "Forward", 4, 8000, null, "XIV",
						"If your opponent controls a Forward of power 9000 or more, Estinien gains Haste."); // 30-130S
				placeForward(mw, isP1, yenke);
				placeForward(mw, !isP1, estinien);
				CardData big = ofKind(backup, "Big", "Earth", null, null);
				acting(mw, isP1, big);
				promoted(mw, isP1, backup).put(big, 9000);
				assertEquals(7000, powerOf(mw, isP1, yenke), "P1: " + isP1 + ", Backup: " + backup);
				assertTrue(has(mw, !isP1, estinien, CardData.Trait.HASTE));
				promoted(mw, isP1, backup).put(big, 8000);
				assertEquals(5000, powerOf(mw, isP1, yenke));
				assertFalse(has(mw, !isP1, estinien, CardData.Trait.HASTE));
			}
	}

	@Test
	void whatACardNeedsOfTheForwardsOnTheFieldCountsThoseThatOnlyActAsOne() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				MainWindow mw = new MainWindow();
				CardData king = dealt("King of Eblan", "Lightning", "Forward", 3, 7000, null, "IV", KING_OF_EBLAN_9_005H);
				CardData lunafreya = dealt("Lunafreya", "Water", "Forward", 3, 7000, null, "XV", LUNAFREYA_15_125R_GATE);
				placeForward(mw, isP1, king);
				placeForward(mw, isP1, lunafreya);
				CardData foe = ofKind(backup, "Foe", "Ice", null, null), noctis = ofKind(backup, "Noctis", "Ice", null, null);
				acting(mw, !isP1, foe);
				acting(mw, isP1, noctis);
				assertFalse(mw.isFieldAbilityCannotAttack(king, isP1), "P1: " + isP1 + ", Backup: " + backup);
				assertFalse(mw.isFieldAbilityCannotAttackOrBlock(lunafreya, isP1));
				promoted(mw, !isP1, backup).remove(foe);
				promoted(mw, isP1, backup).remove(noctis);
				assertTrue(mw.isFieldAbilityCannotAttack(king, isP1), "no opposing Forward");
				assertTrue(mw.isFieldAbilityCannotAttackOrBlock(lunafreya, isP1), "Noctis is no Forward");
			}
	}

	@Test
	void ariaActivatesBesideAForwardThatOnlyActsAsOne() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				MainWindow mw = new MainWindow();
				CardData aria = dealt("Aria (III)", "Water", "Backup", 2, 0, null, "III", ARIA_10_108R_GATE);
				placeBackup(mw, aria, isP1);
				CardData mine = ofKind(backup, "Mine", "Water", null, null);
				acting(mw, isP1, mine);
				assertFalse(mw.blockedFromActivating(aria), "P1: " + isP1 + ", Backup: " + backup);
				promoted(mw, isP1, backup).remove(mine);
				assertTrue(mw.blockedFromActivating(aria), "no Forward");
			}
	}

	@Test
	void aCostThatCountsYourForwardsCountsThoseThatOnlyActAsOne() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData yunalesca = dealt("Yunalesca", "Water", "Forward", 5, 8000, null, "X",
					"The cost required to cast your Summons is reduced by 1 for each Job Summoner Forward you control (it cannot become 0)."); // 11-123R
			placeP1Forward(mw, yunalesca);
			CardData summoner = ofKind(backup, "Garnet", "Water", "Summoner", null);
			acting(mw, true, summoner);
			CardData leviathan = dealt("Leviathan", "Water", "Summon", 4, 0, null, null, "Draw 1 card.");
			assertEquals(3, mw.effectiveCastCost(leviathan), "Backup: " + backup);
			promoted(mw, true, backup).remove(summoner);
			assertEquals(4, mw.effectiveCastCost(leviathan));
		}
	}

	@Test
	void machinaCountsYourForwardsThatOnlyActAsOne() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				MainWindow mw = new MainWindow();
				CardData machina = dealt("Machina", "Fire", "Forward", 5, 9000, null, "TYPE-0", "If you control 2 or less Forwards, Machina gains "
						+ "Brave and \"When Machina attacks, deal 4000 damage to all the Forwards opponent controls.\""); // 15-017H
				CardData castable = dealt("Machina", "Ice", "Forward", 1, 4000, null, "TYPE-0",
						"You can only cast Machina if you don't control any Forwards."); // 25-106R
				CardData first = ofKind(backup, "First", "Fire", null, null), second = ofKind(backup, "Second", "Fire", null, null);
				acting(mw, isP1, first);
				assertFalse(mw.castRestrictionMet(castable, isP1), "P1: " + isP1 + ", Backup: " + backup);
				placeForward(mw, isP1, machina);
				acting(mw, isP1, second);
				assertFalse(has(mw, isP1, machina, CardData.Trait.BRAVE), "three Forwards");
				promoted(mw, isP1, backup).remove(first);
				assertTrue(has(mw, isP1, machina, CardData.Trait.BRAVE), "two");
			}
	}

	@Test
	void flareStarIsUsableWhileOzmaIsAForwardHoweverItBecameOne() {
		String flareStar = "[[s]]Flare Star[[/]] 《S》《Water》《Water》《2》《Dull》: All the Forwards opponent controls lose 2000 power for each "
				+ "CP required to play them until the end of the turn. You can only use this ability if Ozma is a Forward."; // 5-124H
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData ozma = dealt("Ozma", "Water", backup ? "Backup" : "Monster", 5, 0, null, "IX", flareStar);
			ActionAbility ability = ozma.actionAbilities().get(0);
			assertTrue(ability.requiresSourceIsForward());
			acting(mw, true, ozma);
			for (int i = 0; i < 2; i++) mw.gameState.getP1Hand().add(dealt("Ozma", "Water", "Monster", 5, 0, null, "IX", flareStar));
			for (int i = 0; i < 4; i++) mw.gameState.getP1Hand().add(makeForward("Payment " + i, "Water", 2, 5000));
			advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
			assertTrue(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, ozma, true), "Backup: " + backup);
			promoted(mw, true, backup).remove(ozma);
			assertFalse(mw.canActivateAbility(ability, false, CardState.ACTIVE, 0, ozma, true), "no Forward, Backup: " + backup);
		}
	}

	private static final String YAGUDO_17_060C = "Choose 1 Forward. Its power becomes 4000 until the end of the turn.";

	@Test
	void thePowerOfAForwardThatOnlyActsAsOneBecomesTheOneNamed() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				String of = "P1: " + isP1 + ", Backup: " + backup;
				MainWindow mw = new MainWindow();
				CardData card = ofKind(backup, "Actor", "Ice", null, null);
				ForwardTarget at = acting(mw, isP1, card);
				GameContext ctx = mw.buildGameContext(false);
				ctx.setTargetBasePower(at, 4000);
				assertEquals(4000, powerOf(mw, isP1, card), of);
				ctx.boostTarget(at, 1000, EnumSet.noneOf(CardData.Trait.class));
				assertEquals(5000, powerOf(mw, isP1, card), "a boost lies on top, " + of);

				ctx.makeTargetTemporaryForward(at, 7000);
				assertEquals(8000, powerOf(mw, isP1, card), "the later power counts, " + of);
				ctx.setTargetBasePower(at, 3000);
				assertEquals(4000, powerOf(mw, isP1, card), of);

				ctx.damageTarget(at, 3000);
				assertEquals(3000, damageOn(mw, isP1, card), of);
				ctx.setTargetBasePower(at, 2000);
				assertEquals(-1, damageOn(mw, isP1, card), "3000 damage on 3000 power breaks it, " + of);
			}
	}

	@Test
	void aPowerGivenToAForwardThatOnlyActsAsOneEndsWithTheTurn() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			// Always a Forward, so that the turn ends the power it was given and not what it is.
			CardData card = dealt("Standing", "Ice", backup ? "Backup" : "Monster", 2, 0, null, null, "");
			ForwardTarget at = acting(mw, true, card);
			mw.buildGameContext(false).makeTargetForwardPermanently(at, 8000);
			p2Resolves(mw, YAGUDO_17_060C);
			assertEquals(4000, powerOf(mw, true, card), "Backup: " + backup);
			mw.fireEndOfTurnEffects(false);
			mw.clearBackupForwardState();
			assertEquals(8000, powerOf(mw, true, card), "Backup: " + backup);
		}
	}

	@Test
	void allTheForwardsPowerBecomesReachesThoseThatOnlyActAsOne() {
		MainWindow mw = new MainWindow();
		List<CardData> all = new ArrayList<>();
		for (boolean isP1 : new boolean[] { true, false }) {
			CardData row = makeForward("Row " + isP1, "Ice", 3, 7000), monster = ofKind(false, "Monster " + isP1, "Ice", null, null),
					backup = ofKind(true, "Backup " + isP1, "Ice", null, null), resting = ofKind(true, "Resting " + isP1, "Ice", null, null);
			placeForward(mw, isP1, row);
			acting(mw, isP1, monster);
			acting(mw, isP1, backup);
			placeBackup(mw, resting, isP1);
			for (CardData c : List.of(row, monster, backup)) all.add(c);
		}
		mw.buildGameContext(false).setAllForwardsBasePower(3000); // 15-053H Diabolos
		for (CardData c : all) assertEquals(3000, powerOf(mw, mw.fieldSideOf(c), c), c.name());
	}

	private static final String CLOUD_OF_DARKNESS_18_091R =
			"each player selects 1 Forward they control. Then, put all the Forwards other than the selected Forwards into the Break Zone.";
	private static final String CLOUD_OF_DARKNESS_25_092C = "your opponent selects up to 2 Forwards they control. Then, put all the Forwards "
			+ "opponent controls other than the selected Forwards into the Break Zone.";

	@Test
	void aForwardThatOnlyActsAsOneIsSelectedOrGoesWithTheRest() {
		for (boolean backup : new boolean[] { false, true })
			for (boolean costly : new boolean[] { false, true }) {
				String of = "Backup: " + backup + ", costly: " + costly;
				MainWindow mw = new MainWindow();
				CardData row = makeForward("Row", "Ice", 4, 7000);
				CardData actor = dealt("Actor", "Ice", backup ? "Backup" : "Monster", costly ? 6 : 2, 0, null, null, "");
				CardData resting = ofKind(backup, "Resting", "Ice", null, null);
				placeP2Forward(mw, row);
				if (backup) placeBackup(mw, resting, false); else mw.placeP2CardInMonsterZone(resting);
				acting(mw, false, actor);
				// P2's AI keeps the costliest. P1 has no Forward to be asked about.
				p2Resolves(mw, CLOUD_OF_DARKNESS_18_091R);
				assertEquals(costly, mw.fieldSideOf(actor) != null, of);
				assertEquals(!costly, mw.fieldSideOf(row) != null, of);
				assertNotNull(mw.fieldSideOf(resting), "not a Forward, " + of);
			}
	}

	@Test
	void theForwardsNotSelectedIncludeSeveralThatOnlyActAsOne() {
		MainWindow mw = new MainWindow();
		CardData keep1 = makeForward("Keep 1", "Ice", 7, 7000), keep2 = ofKindOfCost(false, "Keep 2", 6);
		List<CardData> going = List.of(ofKindOfCost(false, "M1", 1), ofKindOfCost(false, "M2", 2), ofKindOfCost(true, "B1", 1),
				ofKindOfCost(true, "B2", 2));
		acting(mw, false, going.get(0));
		acting(mw, false, keep2);
		for (CardData c : going.subList(1, 4)) acting(mw, false, c);
		placeP2Forward(mw, keep1);
		ActionResolver.parse(CLOUD_OF_DARKNESS_25_092C, makeForward("Cloud of Darkness", "Lightning", 5, 8000))
				.accept(mw.buildGameContext(true));
		assertNotNull(mw.fieldSideOf(keep1));
		assertNotNull(mw.fieldSideOf(keep2));
		for (CardData c : going) assertTrue(mw.gameState.getP2BreakZone().contains(c), c.name());
	}

	private static CardData ofKindOfCost(boolean backup, String name, int cost) {
		return dealt(name, "Ice", backup ? "Backup" : "Monster", cost, 0, null, null, "");
	}

	@Test
	void theForwardAPlayerSelectsToBreakOrDamageMayBeOneThatOnlyActsAsOne() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData actor = ofKindOfCost(backup, "Actor", 3), cheap = ofKindOfCost(backup, "Cheap", 2);
			acting(mw, false, cheap);
			acting(mw, false, actor);
			p2Resolves(mw, "each player selects 1 Forward of cost 3 or more they control. Break them."); // 28-077R
			assertTrue(mw.gameState.getP2BreakZone().contains(actor), "Backup: " + backup);
			assertNotNull(mw.fieldSideOf(cheap));
			p2Resolves(mw, "each player selects 1 Forward they control. Deal them 3000 damage."); // 28-019R
			assertEquals(3000, damageOn(mw, false, cheap), "Backup: " + backup);
			p2Resolves(mw, "each player selects 1 Forward they control. Deal them 9000 damage.");
			assertTrue(mw.gameState.getP2BreakZone().contains(cheap), "Backup: " + backup);
		}
	}

	@Test
	void famfritSelectsAmongForwardsThatOnlyActAsOne() {
		MainWindow mw = new MainWindow();
		CardData actor = ofKindOfCost(true, "Actor", 1), monster = ofKindOfCost(false, "Monster", 2), resting = ofKindOfCost(true, "Resting", 1);
		CardData row = makeForward("Row", "Ice", 5, 7000);
		placeP2Forward(mw, row);
		mw.placeP2CardInMonsterZone(monster);
		placeBackup(mw, resting, false);
		acting(mw, false, actor);
		p2Resolves(mw, "Each player selects up to 2 Forwards or Monsters they control (select as many as possible). Put them into the Break Zone."); // 9-113H
		assertEquals(Set.of(actor, monster), Set.copyOf(mw.gameState.getP2BreakZone()));
		assertNotNull(mw.fieldSideOf(row));
		assertNotNull(mw.fieldSideOf(resting));
	}

	@Test
	void kefkaDividesTheForwardsThatOnlyActAsOneToo() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData row = makeForward("Row", "Ice", 4, 4000), first = ofKind(backup, "First", "Ice", null, null),
					second = ofKind(backup, "Second", "Ice", null, null), resting = ofKind(backup, "Resting", "Ice", null, null);
			acting(mw, false, first);
			if (backup) placeBackup(mw, resting, false); else mw.placeP2CardInMonsterZone(resting);
			acting(mw, false, second);
			placeP2Forward(mw, row);
			List<CardData> theirs = List.of(row, first, second);
			// The AI's part in either seat reads the power they have as Forwards.
			assertEquals(List.of(2, 0, 1), mw.divideForwardsIntoGroups(false, theirs, 3), "Backup: " + backup);
			assertEquals(1, mw.selectGroupToKeep(false, theirs, List.of(0, 1, 2), 3), "Backup: " + backup);

			mw.putUnkeptForwardGroupsIntoBreakZone(mw.buildGameContext(true), false, List.of(0, 1, 2), 3, 1);
			assertEquals(Set.of(row, second), Set.copyOf(mw.gameState.getP2BreakZone()), "Backup: " + backup);
			assertNotNull(mw.fieldSideOf(first));
			assertNotNull(mw.fieldSideOf(resting));
		}
	}

	private static final String GARLAND_23_001C = "Choose 1 Forward opponent controls. You gain control of it until the end of the turn.";

	@Test
	void controlOfAForwardThatOnlyActsAsOneIsTakenAsItStands() {
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData actor = ofKind(backup, "Actor", "Ice", null, null), behind = ofKind(backup, "Behind", "Ice", null, null);
			ForwardTarget at = acting(mw, true, actor);
			if (backup) placeBackup(mw, behind, true); else mw.placeCardInMonsterZone(behind);
			GameContext ctx = mw.buildGameContext(true);
			ctx.boostTarget(at, 1000, EnumSet.of(CardData.Trait.BRAVE));
			ctx.damageTarget(at, 2000);
			ctx.dullAndFreezeTarget(at);
			p2Resolves(mw, CHAOS_16_129L);
			assertEquals(Boolean.FALSE, mw.fieldSideOf(actor), of);
			assertEquals(Boolean.TRUE, mw.fieldSideOf(behind), of);
			assertTrue(mw.isFieldForward(actor, false), of);
			assertEquals(6000, powerOf(mw, false, actor), of);
			assertEquals(2000, damageOn(mw, false, actor), of);
			assertTrue(has(mw, false, actor, CardData.Trait.BRAVE), of);
			ForwardTarget now = mw.findFieldSlot(actor, false);
			assertEquals(CardState.DULL, mw.fieldSlotStateAt(now), of);
			assertEquals(Boolean.TRUE, backup ? mw.p2BackupFrozen[now.idx()] : mw.p2MonsterFrozen.get(now.idx()), of);

			mw.fireEndOfTurnEffects(false);
			assertEquals(Boolean.FALSE, mw.fieldSideOf(actor), "for good, " + of);
			mw.buildGameContext(true).breakTarget(mw.findFieldSlot(actor, false));
			assertTrue(mw.gameState.getP1BreakZone().contains(actor), "its owner's Break Zone, " + of);
		}
	}

	@Test
	void controlUntilTheEndOfTheTurnGoesBackThoughTheCardIsNoForwardByThen() {
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData actor = ofKind(backup, "Actor", "Ice", null, null);
			ForwardTarget at = acting(mw, true, actor);
			promoted(mw, true, backup).clear();
			mw.buildGameContext(true).makeTargetTemporaryForward(at, 5000);
			p2Resolves(mw, GARLAND_23_001C);
			assertEquals(Boolean.FALSE, mw.fieldSideOf(actor), of);
			assertEquals(5000, powerOf(mw, false, actor), of);
			mw.fireEndOfTurnEffects(false);
			mw.clearBackupForwardState();
			assertEquals(Boolean.TRUE, mw.fieldSideOf(actor), of);
			assertFalse(mw.isFieldForward(actor, true), of);
			assertFalse(mw.p2BackupTempForwardPower.containsKey(actor) || mw.p2MonsterTempForwardPower.containsKey(actor), of);
		}
	}

	@Test
	void controlForAsLongAsACardIsOnTheFieldGoesBackAsItLeaves() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData corneo = makeForward("Don Corneo", "Water", 3, 5000), actor = ofKind(backup, "Actor", "Ice", null, null);
			placeP2Forward(mw, corneo);
			acting(mw, true, actor);
			ActionResolver.parse("Choose 1 Forward. You gain control of it for as long as Don Corneo is on the field.", corneo) // 11-134S
					.accept(aimedAt(mw, mw.findFieldSlot(actor, true)));
			assertEquals(Boolean.FALSE, mw.fieldSideOf(actor), "Backup: " + backup);
			mw.breakP2Forward(0);
			assertEquals(Boolean.TRUE, mw.fieldSideOf(actor), "Backup: " + backup);
		}
	}

	/** P2's context with {@code t} already chosen. */
	private static GameContext aimedAt(MainWindow mw, ForwardTarget t) {
		GameContext ctx = spy(mw.buildGameContext(false));
		doReturn(List.of(t)).when(ctx).consumePreloadedTargets();
		return ctx;
	}

	@Test
	void takingACardYouHaveACopyOfSendsBothToTheBreakZone() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData theirs = ofKind(backup, "Actor", "Ice", null, null), mine = ofKind(backup, "Actor", "Ice", null, null);
			acting(mw, true, theirs);
			if (backup) placeBackup(mw, mine, false); else { mw.gameState.getIdentity().put(mine, false); mw.placeP2CardInMonsterZone(mine); }
			p2Resolves(mw, GARLAND_23_001C);
			assertTrue(mw.gameState.getP1BreakZone().contains(theirs), "Backup: " + backup);
			assertTrue(mw.gameState.getP2BreakZone().contains(mine), "Backup: " + backup);
			mw.fireEndOfTurnEffects(false);
			assertNull(mw.fieldSideOf(theirs), "nothing left to give back");
		}
	}

	@Test
	void aLastingBoostGoesToAForwardThatOnlyActsAsOne() {
		String garland = "choose 1 Forward other than Heretical Knight Garland you control. As long as Heretical Knight Garland is on the field, "
				+ "it gains +4000 power and Brave."; // 16-066R
		String angeal = "Choose 1 Forward. It gains +3000 power. (This effect does not end at the end of the turn.)"; // 28-060R
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData knight = makeForward("Heretical Knight Garland", "Fire", 5, 8000), actor = ofKind(backup, "Actor", "Ice", null, null);
			placeP2Forward(mw, knight);
			acting(mw, false, actor);
			ActionResolver.parse(garland, knight).accept(aimedAt(mw, mw.findFieldSlot(actor, false)));
			assertEquals(9000, powerOf(mw, false, actor), of);
			assertTrue(has(mw, false, actor, CardData.Trait.BRAVE), of);
			ActionResolver.parse(angeal, knight).accept(aimedAt(mw, mw.findFieldSlot(actor, false)));
			assertEquals(12000, powerOf(mw, false, actor), of);
			mw.breakP2Forward(0);
			assertEquals(8000, powerOf(mw, false, actor), "Garland's part leaves with him, " + of);
			assertFalse(has(mw, false, actor, CardData.Trait.BRAVE), of);
		}
	}

	@Test
	void aChosenForwardThatOnlyActsAsOneGoesOntoItsOwnersDeck() {
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData wakka = makeForward("Wakka", "Water", 3, 6000);
			placeP2Forward(mw, wakka);
			for (int i = 0; i < 6; i++) mw.gameState.getP1MainDeck().add(makeForward("Deck " + i, "Ice", 2, 5000));
			CardData weak = ofKind(backup, "Weak", "Ice", null, null), strong = ofKind(backup, "Strong", "Ice", null, null),
					third = ofKind(backup, "Third", "Ice", null, null);
			for (CardData c : List.of(weak, strong, third)) acting(mw, true, c);
			promoted(mw, true, backup).put(strong, 7000);
			String onTop = "choose 1 Forward opponent controls. If its power is equal to or less than Wakka's power, put it on top of its owner's deck."; // 24-108H
			ActionResolver.parse(onTop, wakka).accept(aimedAt(mw, mw.findFieldSlot(strong, true)));
			assertEquals(Boolean.TRUE, mw.fieldSideOf(strong), "7000 power, " + of);
			ActionResolver.parse(onTop, wakka).accept(aimedAt(mw, mw.findFieldSlot(weak, true)));
			assertSame(weak, new ArrayList<>(mw.gameState.getP1MainDeck()).get(0), of);
			ActionResolver.parse("choose 1 Forward. Put it under the top four cards of its owner's deck.", wakka) // 14-049H
					.accept(aimedAt(mw, mw.findFieldSlot(third, true)));
			assertSame(third, new ArrayList<>(mw.gameState.getP1MainDeck()).get(4), of);
			ActionResolver.parse("choose 1 Forward opponent controls. Put it at the bottom of its owner's deck.", wakka) // 11-024L
					.accept(aimedAt(mw, mw.findFieldSlot(strong, true)));
			assertSame(strong, new ArrayList<>(mw.gameState.getP1MainDeck()).get(8), of);
		}
	}

	@Test
	void whatAnEffectAsksOfTheChosenForwardIsReadOffOneThatOnlyActsAsOne() {
		String squall = "choose 1 Forward. If it is dull, deal it 8000 damage."; // 10-033L
		String quina = "Choose 1 Forward opponent controls which has been dealt damage this turn. If that Forward has a special ability or an "
				+ "action ability, break it."; // 3-133C
		String cecil = "choose 1 dull Forward opponent controls. If its cost is equal to or less than the damage you have received, break it."; // 5-086L
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData first = ofKind(backup, "First", "Ice", null, null), second = ofKindOfCost(backup, "Second", 2),
					plain = ofKind(backup, "Plain", "Ice", null, null),
					able = dealt("Able", "Ice", backup ? "Backup" : "Monster", 2, 0, null, null, "《0》: Draw 1 card.");
			for (CardData c : List.of(first, second, plain, able)) acting(mw, true, c);
			ActionResolver.parse(squall, null).accept(aimedAt(mw, mw.findFieldSlot(first, true)));
			assertEquals(0, damageOn(mw, true, first), "active, " + of);
			mw.buildGameContext(true).dullTarget(mw.findFieldSlot(first, true));
			ActionResolver.parse(squall, null).accept(aimedAt(mw, mw.findFieldSlot(first, true)));
			assertTrue(mw.gameState.getP1BreakZone().contains(first), of);

			mw.buildGameContext(true).dullTarget(mw.findFieldSlot(second, true));
			mw.gameState.getP2DamageZone().add(makeForward("Damage 1", "Ice", 2, 5000));
			ActionResolver.parse(cecil, null).accept(aimedAt(mw, mw.findFieldSlot(second, true)));
			assertNotNull(mw.fieldSideOf(second), "cost 2 against 1 damage, " + of);
			mw.gameState.getP2DamageZone().add(makeForward("Damage 2", "Ice", 2, 5000));
			ActionResolver.parse(cecil, null).accept(aimedAt(mw, mw.findFieldSlot(second, true)));
			assertTrue(mw.gameState.getP1BreakZone().contains(second), of);

			for (CardData c : List.of(plain, able)) {
				mw.buildGameContext(false).damageTarget(mw.findFieldSlot(c, true), 1000);
				ActionResolver.parse(quina, null).accept(aimedAt(mw, mw.findFieldSlot(c, true)));
			}
			assertNotNull(mw.fieldSideOf(plain), "no ability, " + of);
			assertTrue(mw.gameState.getP1BreakZone().contains(able), of);
		}
	}

	@Test
	void theDamageDealtInsteadGoesByTheForwardThatOnlyActsAsOne() {
		String lulu = "Choose 1 Forward. Deal it 3000 damage. If it is a Multi-Element Forward, deal it 5000 damage instead."; // 18-016C
		String redMage = "Choose 1 Forward. Deal it 1000 damage. If it is active, deal it 2000 damage instead."; // 5-097C
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData multi = ofKind(backup, "Multi", "Fire/Water", null, null), mono = ofKind(backup, "Mono", "Fire", null, null);
			for (CardData c : List.of(multi, mono)) {
				acting(mw, true, c);
				promoted(mw, true, backup).put(c, 9000);
				ActionResolver.parse(lulu, null).accept(aimedAt(mw, mw.findFieldSlot(c, true)));
			}
			assertEquals(5000, damageOn(mw, true, multi), of);
			assertEquals(3000, damageOn(mw, true, mono), of);
			mw.buildGameContext(true).dullTarget(mw.findFieldSlot(multi, true));
			for (CardData c : List.of(multi, mono)) ActionResolver.parse(redMage, null).accept(aimedAt(mw, mw.findFieldSlot(c, true)));
			assertEquals(6000, damageOn(mw, true, multi), "dull, " + of);
			assertEquals(5000, damageOn(mw, true, mono), "active, " + of);
		}
	}

	@Test
	void damageEqualToPowerAndDividedDamageCountForwardsThatOnlyActAsOne() {
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData monk = ofKind(backup, "Fist", "Earth", "Monk", null), foe = ofKind(backup, "Foe", "Ice", null, null);
			acting(mw, false, monk);
			acting(mw, true, foe);
			promoted(mw, false, backup).put(monk, 7000);
			promoted(mw, true, backup).put(foe, 8000);
			p2Resolves(mw, "Choose 1 Job Monk Forward or Card Name Monk Forward you control and 1 Forward opponent controls. "
					+ "Each Forward deals damage equal to its power to the other."); // 12-070C
			assertEquals(7000, damageOn(mw, true, foe), of);
			assertTrue(mw.gameState.getP2BreakZone().contains(monk), "8000 damage on 7000 power, " + of);

			CardData row = makeForward("Row", "Ice", 4, 9000), other = ofKind(backup, "Other", "Ice", null, null);
			placeP1Forward(mw, row);
			acting(mw, true, other);
			promoted(mw, true, backup).put(other, 9000);
			p2Resolves(mw, "Divide 12000 damage equally among all the Forwards opponent controls (round up to the nearest 1000)."); // 4-130H
			assertEquals(4000, damageOn(mw, true, row), of);
			assertEquals(4000, damageOn(mw, true, other), of);
			assertTrue(mw.gameState.getP1BreakZone().contains(foe), "11000 on 8000 power, " + of);
		}
	}

	@Test
	void aForwardThatOnlyActsAsOneCanBeMadeToFightOrKeptFromIt() {
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData theirs = ofKind(backup, "Theirs", "Ice", null, null), mine = ofKind(backup, "Mine", "Ice", null, null),
					barred = ofKind(backup, "Barred", "Ice", null, null), attacker = makeForward("Attacker", "Fire", 3, 7000);
			acting(mw, true, theirs);
			acting(mw, false, mine);
			acting(mw, false, barred);
			placeP1Forward(mw, attacker);
			String tulien = "Choose 1 Forward. Until the end of the turn, it gains \"This Forward must attack once per turn if possible.\" and "
					+ "\"This Forward must block if possible.\""; // 21-072H
			for (CardData c : List.of(theirs, mine))
				ActionResolver.parse(tulien, null).accept(aimedAt(mw, mw.findFieldSlot(c, mw.fieldSideOf(c))));
			for (CardData c : List.of(theirs, mine)) {
				assertTrue(mw.permanentMustAttackOncePerTurn.contains(c), c.name() + ", " + of);
				assertTrue(mw.forwardCompelledToBlock(c, attacker), c.name() + ", " + of);
			}

			ForwardTarget across = mw.findFieldSlot(attacker, true);
			ComputerPlayer cpu = new ComputerPlayer(mw);
			assertTrue(cpu.blockCandidates(across).contains(mw.findFieldSlot(barred, false)), of);
			ActionResolver.parse("choose 1 Forward. It gains \"This Forward cannot attack or block.\" until the end of the turn.", null) // 17-044R
					.accept(aimedAt(mw, mw.findFieldSlot(barred, false)));
			assertFalse(cpu.blockCandidates(across).contains(mw.findFieldSlot(barred, false)), of);
			assertTrue(mw.barredFromAttacking(barred, false), of);
		}
	}

	@Test
	void theCpuBlocksAPartyWithAForwardThatOnlyActsAsOne() {
		for (boolean backup : new boolean[] { false, true })
			for (boolean compelled : new boolean[] { false, true }) {
				String of = "Backup: " + backup + ", compelled: " + compelled;
				MainWindow mw = new MainWindow();
				placeP1Forward(mw, makeForward("First", "Fire", 3, 6000));
				placeP1Forward(mw, makeForward("Second", "Fire", 3, 6000));
				CardData big = ofKind(backup, "Big", "Ice", null, null), small = ofKind(backup, "Small", "Ice", null, null);
				acting(mw, false, small);
				acting(mw, false, big);
				promoted(mw, false, backup).put(big, 9000);
				if (compelled) mw.p2MustBlock.add(small);
				List<Integer> chosen = new ArrayList<>();
				new ComputerPlayer(mw).requestPartyBlocker(List.of(0, 1), 12000, false, chosen::add);
				assertEquals(1, chosen.size(), of);
				assertNotNull(chosen.get(0), of);
				assertSame(compelled ? small : big, mw.partyMemberBaseCard(false, chosen.get(0)), of);
			}
	}

	@Test
	void anAbilityGivenToForwardsWithACounterCoversOneThatOnlyActsAsOne() {
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			placeP2Forward(mw, dealt("Tidus", "Water", "Forward", 5, 8000, null, "X", TIDUS_TEXT)); // 27-102R
			CardData counted = ofKind(backup, "Counted", "Water", null, null), bare = ofKind(backup, "Bare", "Water", null, null);
			for (CardData c : List.of(counted, bare)) {
				acting(mw, false, c);
				promoted(mw, false, backup).put(c, 9000);
			}
			mw.gameState.placeCounters(counted, "Guardian", 1);
			for (CardData c : List.of(counted, bare)) mw.buildGameContext(true).damageTarget(mw.findFieldSlot(c, false), 7000);
			assertEquals(2000, damageOn(mw, false, counted), of);
			assertEquals(7000, damageOn(mw, false, bare), of);
		}
	}

	@Test
	void aSourceToBeBrokenAtTheEndOfTheTurnIsFoundWhereverItStands() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				MainWindow mw = new MainWindow();
				CardData source = ofKind(backup, "Source", "Ice", null, null);
				acting(mw, isP1, source);
				mw.buildGameContext(isP1).breakSourceAtEndOfTurn(source);
				assertNotNull(mw.fieldSideOf(source));
				mw.fireEndOfTurnEffects(isP1);
				assertTrue((isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).contains(source), "P1: " + isP1 + ", Backup: " + backup);
			}
	}

	@Test
	void aMarkOnAForwardThatOnlyActsAsOneIsAnsweredAsItIsBroken() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < 3; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck " + i, "Ice", 2, 5000));
			CardData marked = ofKind(backup, "Marked", "Ice", null, null);
			acting(mw, true, marked);
			ActionResolver.parse("Choose 1 Forward. Deal it 5000 damage. When it is put from the field into the Break Zone this turn, draw 1 card.",
					dealt("Brynhildr", "Fire", "Summon", 2, 0, null, null, "")) // 15-014H
					.accept(aimedAt(mw, mw.findFieldSlot(marked, true)));
			resolveStack(mw);
			assertTrue(mw.gameState.getP1BreakZone().contains(marked), "Backup: " + backup);
			assertEquals(1, mw.gameState.getP2Hand().size(), "Backup: " + backup);
		}
	}

	@Test
	void whatGoesToAForwardOfACategoryGoesToOneThatOnlyActsAsOne() {
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData source = makeForward("Kiros", "Fire", 2, 5000), laguna = ofKind(backup, "Laguna", "Ice", null, "VIII"),
					stranger = ofKind(backup, "Stranger", "Ice", null, "VII");
			placeP2Forward(mw, source);
			for (CardData c : List.of(laguna, stranger)) {
				acting(mw, false, c);
				ActionResolver.parse(KIROS_6_004C, source).accept(aimedAt(mw, mw.findFieldSlot(c, false)));
				assertEquals(7000, powerOf(mw, false, c), of);
			}
			for (CardData.Trait t : List.of(CardData.Trait.HASTE, CardData.Trait.FIRST_STRIKE, CardData.Trait.BRAVE)) {
				assertTrue(has(mw, false, laguna, t), t + ", " + of);
				assertFalse(has(mw, false, stranger, t), t + ", " + of);
			}
		}
	}

	@Test
	void titanCountsTheForwardsThatOnlyActAsOneAmongThoseHeBreaks() {
		for (int broken : new int[] { 4, 5 }) {
			MainWindow mw = new MainWindow();
			for (int i = 0; i < 4; i++) mw.gameState.getP1MainDeck().add(makeForward("Deck " + i, "Ice", 2, 5000));
			CardData titan = makeForward("Titan, Lord of Crags", "Earth", 7, 9000), big = ofKind(false, "Big", "Ice", null, null);
			placeP2Forward(mw, titan);
			acting(mw, true, big);
			promoted(mw, true, false).put(big, 9000);
			List<CardData> small = new ArrayList<>();
			for (int i = 0; i < broken; i++) {
				small.add(ofKind(i % 2 == 0, "Small " + i, "Ice", null, null));
				acting(mw, i != 0, small.get(i));
			}
			ActionResolver.parse(TITAN_ETF, titan).accept(mw.buildGameContext(false));
			resolveStack(mw);
			for (CardData c : small) assertNull(mw.fieldSideOf(c), c.name());
			assertNotNull(mw.fieldSideOf(big), "9000 power is not less than Titan's");
			assertEquals(broken == 5 ? 1 : 0, mw.gameState.getP1DamageZone().size(), broken + " broken");
		}
	}

	@Test
	void aMonsterThatWatchesForAPartyAttackSeesIt() {
		MainWindow mw = new MainWindow();
		CardData watcher = dealt("Watcher", "Wind", "Monster", 2, 0, null, null,
				"When a party you control attacks, all Forwards in that party gain +5000 power until the end of the turn."); // the text of 12-058C
		CardData first = makeForward("First", "Wind", 3, 5000), second = ofKind(true, "Second", "Wind", null, null);
		mw.gameState.getIdentity().put(watcher, false);
		mw.placeP2CardInMonsterZone(watcher);
		placeP2Forward(mw, first);
		acting(mw, false, second);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(false, List.of(first, second));
		resolveStack(mw);
		assertEquals(10000, powerOf(mw, false, first));
		assertEquals(10000, powerOf(mw, false, second));
	}

	@Test
	void aForwardThatOnlyActsAsOnePaysACostOfAForward() {
		String cloud = "《Dull》, put 1 Category VII Forward into the Break Zone: Search for 1 Forward that costs 1 CP more than the Forward put into the "
				+ "Break Zone and play it onto the field. You can only use this ability during your Main Phase."; // 11-136S
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			// Not a Forward of the Category himself, so that he cannot pay for it.
			CardData source = dealt("Cloud", "Earth", "Backup", 2, 0, null, "VI", cloud), tifa = ofKind(backup, "Tifa", "Earth", null, "VII");
			placeBackup(mw, source, true);
			mw.p1BackupStates[0] = CardState.ACTIVE;
			acting(mw, true, tifa);
			advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
			ActionAbility ability = source.actionAbilities().get(0);
			assertTrue(mw.canActivateAbility(ability, false, CardState.ACTIVE, -1, source, true), "Backup: " + backup);
			promoted(mw, true, backup).remove(tifa);
			assertFalse(mw.canActivateAbility(ability, false, CardState.ACTIVE, -1, source, true), "no Forward, Backup: " + backup);
		}
	}

	@Test
	void gogoStaysWhileTheOpponentHasAForwardThatOnlyActsAsOne() {
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData foe = makeForward("Foe", "Ice", 3, 5000), actor = ofKind(backup, "Actor", "Ice", null, null),
					gogo = dealt("Famed Mimic Gogo", "Fire", "Forward", 3, 7000, null, "VI",
							"If your opponent doesn't control Forwards, put Famed Mimic Gogo into the Break Zone."); // 3-142H
			placeP1Forward(mw, foe);
			acting(mw, true, actor);
			placeP2Forward(mw, gogo);
			mw.breakP1Forward(0);
			resolveStack(mw);
			assertNotNull(mw.fieldSideOf(gogo), of);
			mw.buildGameContext(false).breakTarget(mw.findFieldSlot(actor, true));
			resolveStack(mw);
			assertTrue(mw.gameState.getP2BreakZone().contains(gogo), of);
		}
	}

	@Test
	void damageToAForwardThatOnlyActsAsOneIsDealtToDaisyInstead() {
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			CardData daisy = dealt("Daisy", "Earth", "Forward", 3, 7000, null, null,
					DAISY_REDIRECT); // 18-060H
			CardData covered = ofKind(backup, "Covered", "Earth", null, null);
			placeP2Forward(mw, daisy);
			acting(mw, false, covered);
			mw.buildGameContext(true).damageTarget(mw.findFieldSlot(covered, false), 3000);
			assertEquals(0, damageOn(mw, false, covered), "Backup: " + backup);
			assertEquals(3000, damageOn(mw, false, daisy), "Backup: " + backup);
		}
	}

	@Test
	void ultimaRemovesAndCountsTheForwardsThatOnlyActAsOne() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 10; i++) mw.gameState.getP2MainDeck().add(makeForward("Deck " + i, "Ice", 2, 5000));
		CardData monster = ofKind(false, "Monster", "Ice", null, null), backup = ofKind(true, "Backup", "Fire", null, null),
				light = ofKind(false, "Light", "Light", null, null), resting = ofKind(true, "Resting", "Ice", null, null);
		acting(mw, true, monster);
		acting(mw, false, backup);
		acting(mw, true, light);
		placeBackup(mw, resting, true);
		p2Resolves(mw, "Remove from the game all the Forwards on the field other than Light and Dark. Then, remove from the top of your deck twice "
				+ "the number of cards removed by the previous effect.", true); // 3-145L
		assertNull(mw.fieldSideOf(monster));
		assertNull(mw.fieldSideOf(backup));
		assertNotNull(mw.fieldSideOf(light));
		assertNotNull(mw.fieldSideOf(resting));
		assertEquals(6, mw.gameState.getP2MainDeck().size(), "twice the 2 removed");
	}

	@Test
	void aShieldForYourForwardsCoversOneThatOnlyActsAsOne() {
		String rikku = "The Job Gullwings Forwards you control cannot be chosen by your opponent's abilities."; // 6-062R
		String tifa = "The Category VII Forwards you control cannot be broken by opposing Summons or abilities that don't deal damage."; // 11-071L gains it
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				String of = "P1: " + isP1 + ", Backup: " + backup;
				MainWindow mw = new MainWindow();
				placeForward(mw, isP1, dealt("Rikku", "Wind", "Forward", 3, 7000, null, "X", rikku));
				placeForward(mw, isP1, dealt("Wol", "Wind", "Forward", 5, 9000, null, "MOBIUS", WOL_16_044L));
				placeForward(mw, isP1, dealt("Tifa", "Earth", "Forward", 5, 9000, null, "VII", tifa));
				CardData yuna = ofKind(backup, "Yuna", "Wind", "Gullwings", null), costly = ofKindOfCost(backup, "Costly", 5),
						barret = ofKind(backup, "Barret", "Earth", null, "VII"), stranger = ofKind(backup, "Stranger", "Ice", null, null);
				for (CardData c : List.of(yuna, costly, barret, stranger)) acting(mw, isP1, c);
				assertTrue(mw.isProtectedFromChoice(yuna, isP1, !isP1, false, null), of);
				assertFalse(mw.isProtectedFromChoice(yuna, isP1, !isP1, true, null), "a Summon may, " + of);
				assertFalse(mw.isProtectedFromChoice(yuna, isP1, isP1, false, null), "her own side may, " + of);
				for (boolean summon : new boolean[] { true, false }) {
					assertTrue(mw.isProtectedFromChoice(costly, isP1, !isP1, summon, null), of);
					assertFalse(mw.isProtectedFromChoice(stranger, isP1, !isP1, summon, null), of);
				}
				for (CardData c : List.of(barret, stranger)) mw.buildGameContext(!isP1).breakTarget(mw.findFieldSlot(c, isP1));
				assertNotNull(mw.fieldSideOf(barret), of);
				assertNull(mw.fieldSideOf(stranger), of);

				promoted(mw, isP1, backup).clear();
				assertFalse(mw.isProtectedFromChoice(yuna, isP1, !isP1, false, null), "no Forward, " + of);
				mw.buildGameContext(!isP1).breakTarget(mw.findFieldSlot(barret, isP1));
				assertNull(mw.fieldSideOf(barret), "no Forward, " + of);
			}
	}

	@Test
	void gentianaSilencesADullForwardThatOnlyActsAsOne() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				String of = "P1: " + isP1 + ", Backup: " + backup;
				MainWindow mw = new MainWindow();
				placeForward(mw, isP1, dealt("Gentiana", "Ice", "Forward", 4, 7000, null, "XV", GENTIANA_11_033R));
				CardData actor = ofKind(backup, "Actor", "Ice", null, null), resting = ofKind(backup, "Resting", "Ice", null, null);
				ForwardTarget at = acting(mw, !isP1, actor);
				acting(mw, !isP1, resting);
				promoted(mw, !isP1, backup).remove(resting);
				GameContext ctx = mw.buildGameContext(isP1);
				ctx.activateTarget(at);
				assertFalse(mw.lostAbilitiesCards.contains(actor), "active, " + of);
				ctx.dullTarget(at);
				ctx.dullTarget(mw.findFieldSlot(resting, !isP1));
				assertTrue(mw.lostAbilitiesCards.contains(actor), of);
				assertFalse(mw.lostAbilitiesCards.contains(resting), "not a Forward, " + of);
				ctx.activateTarget(at);
				assertFalse(mw.lostAbilitiesCards.contains(actor), "active again, " + of);
			}
	}

	@Test
	void gentianaLeavesAMonsterAForwardThatIsOneByItsOwnText() {
		MainWindow mw = new MainWindow();
		CardData monster = dealt("Red Cap", "Fire", "Monster", 2, 0, null, null, "During your turn, Red Cap also becomes a Forward with 7000 power."); // 11-021C
		placeP2Forward(mw, dealt("Gentiana", "Ice", "Forward", 4, 7000, null, "XV", GENTIANA_11_033R));
		mw.gameState.getIdentity().put(monster, true);
		mw.placeCardInMonsterZone(monster);
		advanceTo(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		assertTrue(mw.isFieldForward(monster, true));
		mw.buildGameContext(true).dullTarget(mw.findFieldSlot(monster, true));
		assertTrue(mw.lostAbilitiesCards.contains(monster));
		assertTrue(mw.isFieldForward(monster, true));
		assertEquals(7000, powerOf(mw, true, monster));
	}

	@Test
	void whatLunafreyaBringsBackEntersDullThoughItIsAMonster() {
		MainWindow mw = new MainWindow();
		CardData monster = ofKind(false, "Actor", "Ice", null, null);
		mw.gameState.getIdentity().put(monster, false);
		mw.gameState.getP2BreakZone().add(monster);
		mw.triggeringBrokenCard = monster;
		p2Resolves(mw, "play the Forward placed in the Break Zone onto the field dull."); // 8-132L
		assertEquals(Boolean.FALSE, mw.fieldSideOf(monster));
		assertEquals(CardState.DULL, mw.fieldSlotStateAt(mw.findFieldSlot(monster, false)));
	}

	@Test
	void aForwardThatOnlyActsAsOnePartiesAcrossElementsWhereYourForwardsMay() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				String of = "P1: " + isP1 + ", Backup: " + backup;
				MainWindow mw = new MainWindow();
				CardData shinju = dealt("Shinju", "Water", "Backup", 2, 0, "Morze's Soiree Member", "FFBE",
						"The Job Morze's Soiree Member Forwards you control can form a party with Job Morze's Soiree Member Forwards of any Element."); // 16-075R
				placeBackup(mw, shinju, isP1);
				CardData first = ofKind(backup, "First", "Fire", "Morze's Soiree Member", null),
						second = ofKind(backup, "Second", "Ice", "Morze's Soiree Member", null), stranger = ofKind(backup, "Stranger", "Ice", null, null);
				int a = acting(mw, isP1, first).slotCode(), b = acting(mw, isP1, second).slotCode(), c = acting(mw, isP1, stranger).slotCode();
				assertTrue(mw.canFormValidParty(isP1, List.of(a, b)), of);
				assertFalse(mw.canFormValidParty(isP1, List.of(a, c)), of);
			}
	}

	@Test
	void mogReturnsTheChosenForwardThatOnlyActsAsOneToItsOwnersHand() {
		String duskRequiem = CardData.parseActionAbilities(MOG_VI_TEXT).get(0).effectText();
		for (boolean backup : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			mw.gameState.getP2MainDeck().add(makeForward("Even", "Ice", 2, 5000));
			CardData actor = ofKind(backup, "Actor", "Ice", null, null);
			acting(mw, true, actor);
			ActionResolver.parse(duskRequiem, makeForward("Mog (VI)", "Water", 4, 4000)).accept(aimedAt(mw, mw.findFieldSlot(actor, true)));
			assertTrue(mw.gameState.getP1Hand().contains(actor), "Backup: " + backup);
			assertEquals(1, mw.gameState.getP2Hand().size(), "the revealed card, Backup: " + backup);
		}
	}

	@Test
	void whatRaisesTheDamageDealtToAForwardRaisesItForOneThatOnlyActsAsOne() {
		for (boolean isP1 : new boolean[] { true, false })
			for (boolean backup : new boolean[] { false, true }) {
				String of = "P1: " + isP1 + ", Backup: " + backup;
				MainWindow mw = new MainWindow();
				CardData samurai = makeForward("Samurai", "Fire", 3, 6000);
				placeForward(mw, !isP1, samurai);
				CardData hit = ofKind(backup, "Hit", "Ice", null, null);
				acting(mw, isP1, hit);
				GameContext ctx = mw.buildGameContext(!isP1);
				ctx.boostForwardOutgoingDamageThisTurn(mw.findFieldSlot(samurai, !isP1), 1000); // 15-007C
				mw.currentAbilitySource = samurai;
				try {
					ctx.damageTarget(mw.findFieldSlot(hit, isP1), 1000);
					assertEquals(2000, damageOn(mw, isP1, hit), of);
					ctx.doublePlayerAbilityOutgoingDamage(); // 17-001H Adelard
					ctx.damageTarget(mw.findFieldSlot(hit, isP1), 500);
					assertEquals(4000, damageOn(mw, isP1, hit), of);
				} finally {
					mw.currentAbilitySource = null;
				}
			}
	}

	@Test
	void damageThatCannotBeReducedIsNotReducedForAForwardThatOnlyActsAsOne() {
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData shielded = dealt("Shielded", "Ice", backup ? "Backup" : "Monster", 2, 0, null, null,
					"If Shielded is dealt damage, reduce the damage by 2000 instead.");
			acting(mw, true, shielded);
			mw.buildGameContext(false).damageTarget(mw.findFieldSlot(shielded, true), 3000);
			assertEquals(1000, damageOn(mw, true, shielded), of);
			mw.buildGameContext(false).damageTargetUnreduced(mw.findFieldSlot(shielded, true), 3000);
			assertEquals(4000, damageOn(mw, true, shielded), of);
		}
	}

	/** Seats a Backup or Monster that is only that. */
	private static CardData resting(MainWindow mw, boolean isP1, CardData card) {
		acting(mw, isP1, card);
		promoted(mw, isP1, card.isBackup()).remove(card);
		return card;
	}

	@Test
	void aCardThatIsBothAForwardAndAMonsterFillsOneOfTheTwoPicks() {
		String yiazmat = "choose up to 1 Forward opponent controls and up to 1 Monster opponent controls. Break them."; // 30-116H
		MainWindow mw = new MainWindow();
		CardData giant = ofKindOfCost(false, "Iron Giant", 6);
		acting(mw, true, giant);
		CardData worm = resting(mw, true, ofKindOfCost(false, "Sand Worm", 1));
		p2Resolves(mw, yiazmat);
		assertTrue(mw.gameState.getP1BreakZone().containsAll(List.of(giant, worm)), "one as the Forward, the other as the Monster");

		mw = new MainWindow();
		CardData forward = makeForward("Forward", "Ice", 2, 3000), only = ofKindOfCost(false, "Only", 6);
		placeP1Forward(mw, forward);
		acting(mw, true, only);
		p2Resolves(mw, yiazmat);
		assertTrue(mw.gameState.getP1BreakZone().containsAll(List.of(forward, only)), "the CPU keeps the one Monster for the Monster");
	}

	@Test
	void aCardTheOtherPickCannotDoWithoutIsKeptForIt() {
		TargetSpec oneForward = ActionResolver.targetSpec("Choose 1 Forward. Break it.", null), oneBackup = ActionResolver.targetSpec("Choose 1 Backup. Break it.", null),
				upToOneBackup = ActionResolver.targetSpec("Choose up to 1 Backup. Break it.", null);
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Forward", "Ice", 3, 9000));
		ForwardTarget both = acting(mw, false, ofKind(true, "Both", "Ice", null, null));
		GameContext player = mw.buildGameContext(true);
		assertEquals(List.of(both), player.neededByLaterPicks(List.of(), oneForward, List.of(oneBackup), false), "2-047L");
		assertEquals(List.of(), player.neededByLaterPicks(List.of(), oneForward, List.of(upToOneBackup), false), "a player may leave it short");
		resting(mw, false, ofKind(true, "Another", "Ice", null, null));
		assertEquals(List.of(), player.neededByLaterPicks(List.of(), oneForward, List.of(oneBackup), false), "there is another Backup");
	}

	@Test
	void bothPicksOfAChoiceThatNeedsTwoAreFilledOrNeitherIs() {
		for (String text : List.of("Choose 1 Forward and 1 Backup. Break them.", // B-038
				"Choose 1 Forward and 1 Backup opponent controls. Break the Forward and return the Backup to its owner's hand.")) { // as 1-052R
			MainWindow mw = new MainWindow();
			CardData both = ofKindOfCost(true, "Both", 6);
			acting(mw, true, both);
			p2Resolves(mw, text);
			assertEquals(Boolean.TRUE, mw.fieldSideOf(both), "it cannot be the two, " + text);
			CardData forward = makeForward("Forward", "Ice", 2, 3000);
			placeP1Forward(mw, forward);
			p2Resolves(mw, text);
			assertNull(mw.fieldSideOf(both), text);
			assertTrue(mw.gameState.getP1BreakZone().contains(forward), text);
		}
	}

	@Test
	void theCpuSpendsItsOwnForwardWhereTheOnlyOtherOneIsTheOnlyBackup() {
		MainWindow mw = new MainWindow();
		CardData own = makeForward("Own", "Ice", 2, 3000), both = ofKindOfCost(true, "Both", 6);
		placeP2Forward(mw, own);
		acting(mw, true, both);
		p2Resolves(mw, "Choose 1 Forward and 1 Backup. Break them."); // B-038
		assertTrue(mw.gameState.getP2BreakZone().contains(own), "both picks are required");
		assertTrue(mw.gameState.getP1BreakZone().contains(both));

		mw = new MainWindow();
		own = makeForward("Own", "Ice", 2, 3000);
		placeP2Forward(mw, own);
		acting(mw, true, ofKindOfCost(false, "Both", 6));
		p2Resolves(mw, "Choose up to 1 Forward and up to 1 Monster. Break them.");
		assertEquals(Boolean.FALSE, mw.fieldSideOf(own), "an \"up to\" pick is left short sooner than that");
	}

	@Test
	void whatTheCpuMustDoToACardOfItsOwnItDoesToTheCheapest() {
		for (String text : List.of("Choose 1 Forward and 1 Backup. Dull them and Freeze them.", // 2-047L
				"Choose 1 Forward and 1 Backup. Break them.", "Choose 1 Forward. Dull it.", "Choose 1 Forward. Freeze it."))
			for (int i = 0; i < 8; i++) { // equal cards are taken at random
				MainWindow mw = new MainWindow();
				CardData small = makeForward("Small", "Ice", 2, 3000), cheap = ofKindOfCost(true, "Cheap", 1);
				placeP2Forward(mw, makeForward("Big", "Ice", 6, 9000));
				placeP2Forward(mw, small);
				placeP2Forward(mw, makeForward("Middle", "Ice", 4, 7000));
				placeBackup(mw, ofKindOfCost(true, "Dear", 5), false);
				placeBackup(mw, cheap, false);
				List<CardData> chosen = ActionResolver.chooseForStack(text, makeForward("Source", "Ice", 3, 7000), 0, mw.buildGameContext(false))
						.targets().stream().map(mw::stackTargetCardOrNull).toList();
				assertEquals(text.contains("Backup") ? List.of(small, cheap) : List.of(small), chosen, text);
			}
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Own", "Ice", 2, 3000));
		assertEquals(List.of(), ActionResolver.chooseForStack("Choose up to 1 Forward. Dull it and Freeze it.",
				makeForward("Source", "Ice", 3, 7000), 0, mw.buildGameContext(false)).targets(), "it need not take one");
	}

	@Test
	void eachOfThreePicksTakesACardOfItsOwn() {
		MainWindow mw = new MainWindow();
		CardData forward = makeForward("Forward", "Ice", 2, 3000), backup = ofKindOfCost(true, "Backup", 5), monster = ofKindOfCost(false, "Monster", 6);
		placeP1Forward(mw, forward);
		acting(mw, true, backup);
		acting(mw, true, monster);
		p2Resolves(mw, "choose up to 1 Forward opponent controls, up to 1 Backup opponent controls and up to 1 Monster opponent controls. "
				+ "Return them to their owners' hands."); // 14-102L
		assertTrue(mw.gameState.getP1Hand().containsAll(List.of(forward, backup, monster)));
	}

	@Test
	void sinTakesAsManyAsTheTwoHalvesCanTogether() {
		for (boolean isP1 : new boolean[] { true, false }) {
			MainWindow mw = new MainWindow();
			CardData forward = makeForward("Forward", "Ice", 3, 7000), both = ofKindOfCost(true, "Both", 1), backup = ofKindOfCost(true, "Backup", 4);
			placeForward(mw, isP1, forward);
			acting(mw, isP1, both);
			resting(mw, isP1, backup);
			ActionResolver.parse(SIN_27_101L_PAYOFF, null).accept(mw.buildGameContext(!isP1));
			assertTrue((isP1 ? mw.gameState.getP1BreakZone() : mw.gameState.getP2BreakZone()).containsAll(List.of(forward, both, backup)),
					"the Backup is not safe behind the one that is also a Forward, P1: " + isP1);
		}
	}

	@Test
	void aBackupActingAsAForwardIsChosenByItsElementAndByWhenItEntered() {
		String baugauven = "Choose 1 Forward of any Element except Fire. Deal it 1000 damage."; // 7-014R
		String ramuh = "Choose 1 Forward that entered the field this turn. Deal it 1000 damage."; // 10-102H
		for (boolean backup : new boolean[] { false, true }) {
			String of = "Backup: " + backup;
			MainWindow mw = new MainWindow();
			CardData fire = ofKind(backup, "Fire", "Fire", null, null), ice = ofKind(backup, "Ice", "Ice", null, null);
			acting(mw, true, fire);
			p2Resolves(mw, baugauven);
			assertEquals(0, damageOn(mw, true, fire), of);
			acting(mw, true, ice);
			p2Resolves(mw, baugauven);
			assertEquals(1000, damageOn(mw, true, ice), of);

			p2Resolves(mw, ramuh);
			assertEquals(2000, damageOn(mw, true, fire) + damageOn(mw, true, ice), of);
			if (backup) Arrays.fill(mw.p1BackupPlayedOnTurn, -1); else Collections.fill(mw.p1MonsterPlayedOnTurn, -1);
			p2Resolves(mw, ramuh);
			assertEquals(2000, damageOn(mw, true, fire) + damageOn(mw, true, ice), "both were here before, " + of);
		}
	}

	@Test
	void salamanderDealsTheLatterItsDamageAfterTheFormerIsBroken() {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 5; i++) placeP2Backup(mw, i, makePlainBackup("Backup " + i, "Fire", 2));
		CardData first = makeForward("First", "Water", 5, 7000), second = makeForward("Second", "Water", 5, 5000),
				third = makeForward("Third", "Water", 5, 9000);
		for (CardData c : List.of(first, second, third)) placeP1Forward(mw, c);
		GameContext ctx = spy(mw.buildGameContext(false));
		doReturn(List.of(mw.findFieldSlot(first, true)), List.of(mw.findFieldSlot(second, true))).when(ctx).consumePreloadedTargets();
		ActionResolver.parse("Choose 1 Forward and up to 1 other Forward. Deal the former 7000 damage. "
				+ "If you control 5 or more Backups, also deal the latter 5000 damage.",
				makeForward("Salamander", "Fire", 3, 7000)).accept(ctx); // 24-008C
		assertEquals(List.of(true, true, false), List.of(first, second, third).stream()
				.map(mw.gameState.getP1BreakZone()::contains).toList());
		assertEquals(0, damageOn(mw, true, third));
	}

	// =========================================================================================
	// A condition on how the card was paid for is asked as the ability triggers (rule 11.8.13), of
	// that card's own payment. (Board behaviour.) An ability whose payment falls short never goes on
	// the Stack.
	//
	// Every printing that opens on one: "included [Element] CP" (7-003C Red Mage, 7-027C Black Mage,
	// 7-122C Mime, 9-123L Chaos (MOBIUS), 13-030C Yuke, 13-044C Selkie, 13-066C Lilty), "was only paid
	// with [Element] CP" (7-029H Kefka, 7-046R Vata), "exactly 3 different Elements" (7-029H Kefka,
	// 9-021R Varis), "didn't include CP of 3 or more different Elements" (9-099R Livia), "only produced
	// by Category XIV Backups" (7-092C Thancred) and "if you paid the extra cost" (14-128H Prishe,
	// 27-064C Summoner). One that chooses first and asks after (13-004C Clavat) is not conditional.
	// =========================================================================================

	private static final String NOT_TRIGGERED = "so it does not trigger";

	private static final String YUKE_13_030C_DRAW =
			"When Yuke enters the field, if the cost paid to cast Yuke included Water CP, draw 1 card.";

	private static final String SELKIE_13_044C =
			"When Selkie enters the field, if the cost paid to cast Selkie included Fire CP, Selkie gains Haste until the end of "
			+ "the turn.[[br]] When Selkie enters the field, if the cost paid to cast Selkie included Earth CP, until the end of "
			+ "the turn, all the Forwards you control gain +2000 power and Brave.";

	private static final String LIVIA_9_099R =
			"When Livia enters the field, if the cost to play Livia didn't include CP of 3 or more different Elements, put Livia "
			+ "into the Break Zone.";

	/** {@code isP1} casts {@code card}, discarding a card of each of {@code elements} for the CP. */
	private static MainWindow castDiscarding(boolean isP1, CardData card, String... elements) {
		MainWindow mw = handGateBoard(0, 0);
		List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
		List<Integer> discards = new ArrayList<>();
		for (String e : elements) {
			CardData c = makeForward(e + " Payment", e, 2, 5000);
			mw.gameState.getIdentity().put(c, isP1);
			discards.add(hand.size());
			hand.add(c);
		}
		mw.gameState.getIdentity().put(card, isP1);
		hand.add(card);
		mw.executePlay(isP1, card, hand.size() - 1, discards, List.of(), Map.of());
		return mw;
	}

	/** How many entries P2's {@code name}, a Forward of {@code element}, puts on the Stack, cast with CP of {@code paid}. */
	private static int entersPaidWith(String name, String element, String text, String... paid) {
		MainWindow mw = castDiscarding(false, makeForwardWithText(name, element, 2 * paid.length, 7000, text), paid);
		assertEquals(1, mw.p2ForwardCards.size(), name + " was cast");
		return mw.gameState.stackSize();
	}

	@Test
	void anEntersAbilityGatedOnAnElementPaidDoesNotTriggerWithoutIt() {
		assertEquals(0, entersPaidWith("Yuke", "Ice", YUKE_13_030C_DRAW, "Ice", "Wind"));
		assertEquals(1, entersPaidWith("Yuke", "Ice", YUKE_13_030C_DRAW, "Ice", "Water"));
		assertEquals(0, entersPaidWith("Selkie", "Wind", SELKIE_13_044C, "Wind", "Ice"));
		assertEquals(1, entersPaidWith("Selkie", "Wind", SELKIE_13_044C, "Wind", "Fire"));
		assertEquals(2, entersPaidWith("Selkie", "Wind", SELKIE_13_044C, "Wind", "Fire", "Earth"), "each asks for its own");

		MainWindow mw = castDiscarding(false, makeForwardWithText("Yuke", "Ice", 4, 7000, YUKE_13_030C_DRAW), "Ice", "Water");
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP2Hand().size(), "the condition holds again as it resolves");
	}

	@Test
	void anEntersAbilityGatedOnWhichElementsPaidTriggersOnThoseAlone() {
		String vata = "When Vata enters the field, if the cost to play Vata was only paid with Wind CP, activate all the Wind "
				+ "Backups you control.";
		assertEquals(1, entersPaidWith("Vata", "Wind", vata, "Wind", "Wind"));
		assertEquals(0, entersPaidWith("Vata", "Wind", vata, "Wind", "Ice"));

		String varis = "When Varis enters the field, if the cost to play Varis was paid with CP of exactly 3 different Elements, "
				+ "you may search for 1 card and add it to your hand.";
		assertEquals(0, entersPaidWith("Varis", "Ice", varis, "Ice", "Fire"));
		assertEquals(1, entersPaidWith("Varis", "Ice", varis, "Ice", "Fire", "Wind"));
		assertEquals(0, entersPaidWith("Varis", "Ice", varis, "Ice", "Fire", "Wind", "Earth"), "exactly three");
	}

	@Test
	void liviasDebtDoesNotTriggerWhenThreeElementsPaidForHer() {
		assertEquals(1, entersPaidWith("Livia", "Lightning", LIVIA_9_099R, "Lightning", "Fire"));
		assertEquals(0, entersPaidWith("Livia", "Lightning", LIVIA_9_099R, "Lightning", "Fire", "Ice"));
		for (boolean isP1 : new boolean[] { true, false }) {
			for (String[] paid : new String[][] { { "Lightning", "Fire" }, { "Lightning", "Fire", "Ice" } }) {
				CardData livia = makeForwardWithText("Livia", "Lightning", 2 * paid.length, 9000, LIVIA_9_099R);
				MainWindow mw = castDiscarding(isP1, livia, paid);
				resolveStack(mw);
				String who = (isP1 ? "P1" : "P2") + " paid " + paid.length + " Elements";
				assertEquals(paid.length == 3, mw.gameLogText().contains(NOT_TRIGGERED), who);
				assertEquals(paid.length == 3, (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).contains(livia), who);
			}
		}
	}

	@Test
	void chaosTriggersOnceWhenAnyOfHisThreeElementsPaidForHim() {
		String chaos = "When Chaos (MOBIUS) enters the field, if the cost paid to play Chaos (MOBIUS) included Fire CP, deal 5000 "
				+ "damage to all the Forwards opponent controls. If the cost paid to play Chaos (MOBIUS) included Ice CP, your "
				+ "opponent discards 1 card from his/her hand. If the cost paid to play Chaos (MOBIUS) included Lightning CP, your "
				+ "opponent puts 1 Forward he/she controls into the Break Zone.";
		assertEquals(0, entersPaidWith("Chaos (MOBIUS)", "Dark", chaos, "Wind", "Earth"));
		for (String one : List.of("Fire", "Ice", "Lightning"))
			assertEquals(1, entersPaidWith("Chaos (MOBIUS)", "Dark", chaos, "Wind", one), one);
		assertEquals(1, entersPaidWith("Chaos (MOBIUS)", "Dark", chaos, "Fire", "Ice", "Lightning"), "one ability");
	}

	@Test
	void thancredTriggersWhenOnlyCategoryXivBackupsPaidForHim() {
		String thancred = "When Thancred enters the field, until the end of the turn, if the CP paid to play Thancred was only "
				+ "produced by Category XIV Backups, Thancred gains +2000 power, Haste and First Strike.";
		for (String second : new String[] { "XIV", "VI" }) {
			MainWindow mw = handGateBoard(0, 0);
			placeBackup(mw, makeCategoryBackup("Minfilia", "Lightning", "XIV"), false);
			placeBackup(mw, makeCategoryBackup("Second Payer", "Lightning", second), false);
			CardData card = makeForwardWithText("Thancred", "Lightning", 2, 7000, thancred);
			p2Holds(mw, card);
			mw.executePlay(false, card, 0, List.of(), List.of(0, 1), Map.of());
			assertEquals(second.equals("XIV") ? 1 : 0, mw.gameState.stackSize(), second);
			resolveStack(mw);
			assertEquals(second.equals("XIV") ? 2000 : 0, mw.p2ForwardPowerBoost.get(0), second);
		}
	}

	@Test
	void aCharacterAnEffectPutOntoTheFieldWasPaidForWithNothing() {
		// The Elements on record paid for the card before it.
		Consumer<MainWindow> castBefore = mw -> {
			mw.lastCastPaymentCard = makeForward("Cast Before", "Water", 6, 9000);
			mw.lastCastPaymentElements.addAll(List.of("Water", "Fire", "Earth"));
			mw.lastCastPaymentDistinctElements = 3;
		};
		GameState.Player p2 = GameState.Player.P2;
		assertEquals(0, arrivesAfter("Yuke", YUKE_13_030C_DRAW, p2, castBefore).gameState.stackSize());
		assertEquals(0, arrivesAfter("Selkie", SELKIE_13_044C, p2, castBefore).gameState.stackSize());
		MainWindow mw = arrivesAfter("Livia", LIVIA_9_099R, p2, castBefore);
		assertEquals(1, mw.gameState.stackSize());
		assertEquals(Set.of("Water", "Fire", "Earth"), Set.copyOf(mw.lastCastPaymentElements), "the record is the last cast's again");
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.isEmpty());
	}

	@Test
	void aCastIsPaidWithTheCpItsSourcesMakeWhateverTheCardsOwnElement() {
		for (boolean isP1 : new boolean[] { true, false }) {
			for (boolean fromBreakZone : new boolean[] { false, true }) {
				String how = (isP1 ? "P1" : "P2") + (fromBreakZone ? ", from the Break Zone" : ", from hand");
				MainWindow mw = handGateBoard(0, 0);
				backupsOf(mw, isP1, "Fire");
				placeBackup(mw, dealt("Sage", "Earth", "Backup", 2, 0, null, null,
						"If Sage is on the field, Sage can produce CP of any Element."), isP1);
				CardData cast = makeForward("Cast", "Ice", 6, 9000);
				mw.gameState.getIdentity().put(cast, isP1);
				List<CardData> hand = isP1 ? mw.gameState.getP1Hand() : mw.gameState.getP2Hand();
				for (String e : List.of("Water", "Wind/Ice")) {
					CardData c = makeForward(e + " Payment", e, 2, 5000);
					mw.gameState.getIdentity().put(c, isP1);
					hand.add(c);
				}
				Map<Integer, String> sageMakes = Map.of(1, "Lightning");
				if (fromBreakZone) {
					inBreakZone(mw, isP1, cast);
					mw.executePlayFromBz(isP1, cast, List.of(0, 1), List.of(0, 1), sageMakes, Map.of(), null);
				} else {
					hand.add(cast);
					mw.executePlay(isP1, cast, 2, List.of(0, 1), List.of(0, 1), sageMakes);
				}
				assertSame(cast, mw.lastCastPaymentCard, how);
				assertEquals(Set.of("Fire", "Lightning", "Water", "Ice"), mw.lastCastPaymentElements,
						how + ": the Wind/Ice card pays the Ice it owes");
				assertEquals(4, mw.lastCastPaymentDistinctElements, how);
			}
		}
	}

	@Test
	void anEntersAbilityGatedOnTheExtraCostDoesNotTriggerUnpaid() {
		for (boolean paid : new boolean[] { false, true }) {
			for (CardData card : List.of(summoner27064C(), makeExtraCostBackup("Prishe", "Wind", PRISHE_14_128H))) {
				MainWindow mw = handGateBoard(0, 0);
				placeBackup(mw, card, false);
				mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(card, false, paid);
				assertEquals(paid ? 1 : 0, mw.gameState.stackSize(), card.name());
				assertEquals(!paid, mw.gameLogText().contains(NOT_TRIGGERED), card.name());
			}
		}
	}

	// =========================================================================================
	// A condition on the Counters a card carries is asked as the ability triggers, and again as it
	// resolves (rule 11.8.13). (Board behaviour.)
	//
	// Every printing that opens on one: 20-036H Number 24 (Barrier), 16-067L Aerith (Reraise, from the
	// removed cards), 21-007L Shadow (Warp), 13-073H Kain (Brainwashing, as he left the field) and
	// 14-117L Omega, whose Weapon Counter decides which of two effects it is.
	// =========================================================================================

	private static final String NUMBER_24_END_OF_TURN =
			"At the end of each of your turns, if 3 or more Barrier Counters are placed on Number 24, dull Number 24.";

	/** Places {@code n} {@code counter} Counters on P2's first Forward. */
	private static Consumer<MainWindow> onP2s(String counter, int n) {
		return mw -> mw.gameState.placeCounters(mw.p2ForwardCards.get(0), counter, n);
	}

	@Test
	void number24DullsOnlyAfterATurnEndsWithThreeBarrierCounters() {
		assertEquals(0, entriesAsTurnEndsAfter("Number 24", NUMBER_24_END_OF_TURN, mw -> { }));
		assertEquals(0, entriesAsTurnEndsAfter("Number 24", NUMBER_24_END_OF_TURN, onP2s("Barrier", 2)));
		assertEquals(0, entriesAsTurnEndsAfter("Number 24", NUMBER_24_END_OF_TURN, onP2s("Weapon", 3)), "Counters of another kind");
		for (boolean oneGoes : new boolean[] { false, true }) {
			MainWindow mw = turnEndsAfter("Number 24", NUMBER_24_END_OF_TURN, onP2s("Barrier", 3));
			assertEquals(1, mw.gameState.stackSize());
			if (oneGoes) mw.gameState.removeCounters(mw.p2ForwardCards.get(0), "Barrier", 1);
			resolveStack(mw);
			assertEquals(oneGoes ? CardState.ACTIVE : CardState.DULL, mw.p2ForwardStates.get(0),
					"the shield he loses in response takes him back under three");
		}
	}

	@Test
	void kainGoesOnTheStackOnlyWhenHeLeftWithABrainwashingCounter() {
		for (int counters : new int[] { 0, 1 }) {
			MainWindow mw = handGateBoard(0, 0);
			CardData kain = kain();
			placeP2Forward(mw, kain);
			if (counters > 0) onP2s("Brainwashing", counters).accept(mw);
			mw.putP2ForwardIntoBreakZone(0);
			assertEquals(counters, mw.gameState.stackSize());
			resolveStack(mw);
			assertEquals(counters > 0, mw.p1ForwardCards.contains(kain));
		}
	}

	@Test
	void aerithsCountdownDoesNotTriggerWithoutAReraiseCounter() {
		for (int counters : new int[] { 0, 1, 2 }) {
			MainWindow mw = handGateBoard(0, 0);
			mw.gameState.startFirstTurn(GameState.Player.P2);
			CardData aerith = removedAerith(mw, false, counters);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1(false);
			assertEquals(counters > 0 ? 1 : 0, mw.gameState.stackSize());
			resolveStack(mw);
			assertEquals(counters == 1, mw.p2ForwardCards.contains(aerith), "the last one brings her back");
		}
	}

	private static final String SHADOW_21_007L_END_OF_TURN =
			"At the end of each of your turns, if 1 or more Warp Counters are placed on Shadow, remove 1 Warp Counter from Shadow "
			+ "for each Category VI Forward you control. This effect will trigger only if Shadow is removed from the game.";

	/** P2's Shadow removed from the game, with {@code warpCounters} on it or, at 0, with none. */
	private static CardData removedShadow(MainWindow mw, int warpCounters) {
		CardData shadow = makeForwardWithText("Shadow", "Fire", 5, 9000, SHADOW_21_007L_END_OF_TURN);
		mw.gameState.getIdentity().put(shadow, false);
		if (warpCounters > 0) mw.gameState.addToP2WarpZone(shadow, warpCounters); else mw.gameState.addToPermanentRfp(shadow);
		return shadow;
	}

	/** P2's turn, with {@code forwards} Category VI Forwards of P2's on the field. */
	private static MainWindow besideCategoryVI(int forwards) {
		MainWindow mw = handGateBoard(0, 0);
		mw.gameState.startFirstTurn(GameState.Player.P2);
		for (int i = 0; i < forwards; i++) placeP2Forward(mw, makeCategoryForward("Figaro " + i, "Fire", "VI"));
		return mw;
	}

	@Test
	void eachShadowCountsDownOnItsOwnWarpCounters() {
		MainWindow mw = besideCategoryVI(1);
		removedShadow(mw, 3);
		removedShadow(mw, 3);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		assertEquals(2, mw.gameState.stackSize());
		resolveStack(mw);
		assertEquals(List.of(2, 2), mw.gameState.getP2WarpZone().stream().map(e -> e.counters).toList());

		mw = besideCategoryVI(1);
		removedShadow(mw, 0);
		removedShadow(mw, 3);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		assertEquals(1, mw.gameState.stackSize(), "the one with no Warp Counter does not trigger on the other's");
		resolveStack(mw);
		assertEquals(2, mw.gameState.getP2WarpZone().get(0).counters);

		mw = besideCategoryVI(2);
		CardData last = removedShadow(mw, 1);
		CardData other = removedShadow(mw, 6);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.contains(last), "it returned on its last one");
		assertSame(other, mw.gameState.getP2WarpZone().get(0).card);
		assertEquals(4, mw.gameState.getP2WarpZone().get(0).counters, "and took nothing from the other");
	}

	@Test
	void shadowsCountdownTriggersOnlyFromWarp() {
		for (boolean warped : new boolean[] { false, true }) {
			MainWindow mw = besideCategoryVI(1);
			removedShadow(mw, warped ? 3 : 0);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
			assertEquals(warped ? 1 : 0, mw.gameState.stackSize());
			resolveStack(mw);
			if (warped) assertEquals(2, mw.gameState.getP2WarpZone().get(0).counters);
		}
	}

	@Test
	void omegaTriggersWithOrWithoutAWeaponCounter() {
		String omega = "At the end of each player's turn, if there is no Weapon Counter placed on Omega, place 1 Weapon Counter on "
				+ "Omega. If 1 or more Weapon Counters are placed on Omega, Omega deals your opponent 1 point of damage and remove all "
				+ "Weapon Counters from Omega instead.";
		for (int counters : new int[] { 0, 1 }) {
			MainWindow mw = turnEndsAfter("Omega", omega, onP2s("Weapon", counters));
			assertEquals(1, mw.gameState.stackSize());
			mw.resolveTopOfStack();
			assertEquals(1 - counters, mw.gameState.getCounters(mw.p2ForwardCards.get(0), "Weapon"));
		}
	}

	// =========================================================================================
	// A condition on how the card itself stands is asked as the ability triggers (rule 11.8.13), of
	// that very card, and again as it resolves. (Board behaviour.)
	//
	// Every printing that opens on one: "is dull" (15-046C Dancer), "has 10000 power or more" (13-119L
	// Sophie), "has received 4000 damage or more" (20-002H Auron), and "is not a Forward" on the
	// Monsters that become one for good (7-006R Varuna, 7-026R Gremlin, 7-050R Condor, 7-070R Zaghnal,
	// 7-098R Flanborg, 7-111R Geosgaeno). 30-048R Malebranche and 30-119S Yeti say it only as "This
	// ability will not trigger if [Self] is a Forward."
	// =========================================================================================

	@Test
	void dancerGoesOnTheStackOnlyWhenDull() {
		assertEquals(0, entriesAsTurnEndsAfter("Dancer", DANCER_15_046C_TEXT, mw -> { }), "active");

		MainWindow mw = turnEndsAfter("Dancer", DANCER_15_046C_TEXT, m -> m.p2ForwardStates.set(0, CardState.DULL));
		assertEquals(1, mw.gameState.stackSize());
		placeP1Forward(mw, makeForward("Victim", "Fire", 3, 7000));
		mw.p2ForwardStates.set(0, CardState.ACTIVE);
		mw.resolveTopOfStack();
		assertEquals(0, mw.p1ForwardDamage.get(0), "active again as it resolves");
	}

	@Test
	void oneDullDancerDoesNotTurnTheOtherOn() {
		MainWindow mw = turnEndsAfter("Dancer", DANCER_15_046C_TEXT, m -> {
			// 《Multicard》, so two may stand side by side.
			m.placeP2CardInFirstBackupSlot(makeFieldAbilityCard("Grantor", "Wind", "Backup",
					"You can play 2 or more Card Name Dancer onto the field."));
			placeP2Forward(m, makeAutoAbilityForward("Dancer", "Wind", 7000, DANCER_15_046C_TEXT));
			placeP1Forward(m, makeForward("Victim", "Fire", 3, 7000));
			m.p2ForwardStates.set(1, CardState.DULL);
		});
		assertEquals(2, mw.p2ForwardCards.size());
		assertEquals(1, mw.gameState.stackSize());
		assertSame(mw.p2ForwardCards.get(1), mw.gameState.getStack().get(0).source());
		resolveStack(mw);
		assertEquals(2000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void sophieGoesOnTheStackOnlyAtTenThousandPower() {
		for (int earthAllies : new int[] { 2, 3 }) {   // 4000 and 2000 for each
			MainWindow mw = handGateBoard(0, 0);
			mw.gameState.startFirstTurn(GameState.Player.P2);
			seatSophie(mw, false, sophie13(), earthAllies);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
			assertEquals(earthAllies == 3 ? 1 : 0, mw.gameState.stackSize(), earthAllies + " Earth allies");
		}
	}

	@Test
	void auronGoesOnTheStackOnlyWithFourThousandDamage() {
		for (int damage : new int[] { 0, 3000, 4000 })
			assertEquals(damage == 4000 ? 1 : 0, entriesAsTurnEndsAfter("Auron", AURON_20_002H_END_OF_TURN, mw -> {
				placeP2Forward(mw, makeForward("Hurt", "Fire", 3, 9000));
				mw.p2ForwardDamage.set(0, damage);
				mw.p2ForwardDamage.set(1, 5000);
			}), damage + " damage on him, whatever is on another");
	}

	private static final String STAYS_A_FORWARD = " (This effect does not end at the end of the turn. This ability will not "
			+ "trigger if %1$s is a Forward.)";

	/** {@code name}, P2's Monster with {@code text}, on a board where it is P2's turn. */
	private static MainWindow withP2sMonster(String name, String text) {
		MainWindow mw = handGateBoard(0, 0);
		mw.gameState.startFirstTurn(GameState.Player.P2);
		CardData monster = makeTextCard(name, "Earth", "Monster", 2, 9000, "Monster", text);
		mw.gameState.getIdentity().put(monster, false);
		mw.placeP2CardInMonsterZone(monster);
		return mw;
	}

	@Test
	void zaghnalTriggersUntilHeIsAForward() {
		MainWindow mw = withP2sMonster("Zaghnal", "When a Character of cost 6 or more enters your field, if Zaghnal is not a Forward, "
				+ "Zaghnal also becomes a Forward with 9000 power." + STAYS_A_FORWARD.formatted("Zaghnal"));
		placeP2Forward(mw, makeForward("First", "Fire", 6, 9000));
		assertEquals(1, mw.gameState.stackSize());
		resolveStack(mw);
		assertTrue(mw.isP2MonsterTemporarilyForward(0));
		placeP2Forward(mw, makeForward("Second", "Fire", 6, 9000));
		assertEquals(0, mw.gameState.stackSize(), "he is a Forward already");
	}

	@Test
	void condorTriggersOnTheFifthBackupUntilHeIsAForward() {
		MainWindow mw = withP2sMonster("Condor", "When a Backup enters your field, if you control 5 or more Backups and if Condor is "
				+ "not a Forward, Condor also becomes a Forward with 8000 power and \"When Condor attacks, activate all the Wind "
				+ "Characters other than Condor you control\"." + STAYS_A_FORWARD.formatted("Condor"));
		for (int i = 0; i < 5; i++) {
			assertEquals(0, mw.gameState.stackSize(), i + " Backups");
			mw.placeP2CardInFirstBackupSlot(makePlainBackup("Backup " + i, "Wind", 2));
		}
		assertEquals(1, mw.gameState.stackSize());
		resolveStack(mw);
		assertTrue(mw.isP2MonsterTemporarilyForward(0));
		mw.breakFieldCard(false, ForwardTarget.CardZone.BACKUP, 0);
		mw.placeP2CardInFirstBackupSlot(makePlainBackup("Sixth", "Wind", 2));
		assertEquals(0, mw.gameState.stackSize(), "he is a Forward already");
	}

	@Test
	void aMonsterThatBecomesAForwardForGoodDoesNotTriggerAsOne() {
		Map<String, String> effects = new LinkedHashMap<>();
		effects.put("Varuna", "if Varuna is not a Forward, Varuna also becomes a Forward with 8000 power and Brave." + STAYS_A_FORWARD);
		effects.put("Gremlin", GREMLIN_7_026R_EFFECT);
		effects.put("Flanborg", "if Flanborg is not a Forward, Flanborg also becomes a Forward with 7000 power and \"When Flanborg is put "
				+ "from the field into the Break Zone, you may search for 1 Job Militarized Flan and add it to your hand\"." + STAYS_A_FORWARD);
		effects.put("Geosgaeno", "if Geosgaeno is not a Forward, Geosgaeno also becomes a Forward with 7000 power and \"If Geosgaeno "
				+ "receives damage, the damage is reduced by 1000 instead\"." + STAYS_A_FORWARD);
		for (String name : List.of("Malebranche", "Yeti"))
			effects.put(name, "%1$s also becomes a Forward with 9000 power. (This effect does not end at the end of the turn.) This "
					+ "ability will not trigger if %1$s is a Forward.");
		effects.forEach((name, text) -> {
			MainWindow mw = withP2sMonster(name, "");
			CardData monster = mw.p2MonsterCards.get(0);
			GameContext ctx = mw.buildGameContext(false);
			String effect = text.formatted(name);
			assertEquals(true, ActionResolverGate.triggerConditionHolds(effect, monster, ctx), name);
			ActionResolver.parse(effect, monster).accept(ctx);
			assertEquals(false, ActionResolverGate.triggerConditionHolds(effect, monster, ctx), name + ", a Forward now");
		});
		// 12-086C Behemoth's option prints no such condition.
		MainWindow mw = withP2sMonster("Behemoth", "");
		assertNull(ActionResolverGate.triggerConditionHolds("Behemoth also becomes a Forward with 9000 power. (This effect does not end at "
				+ "the end of the turn.)", mw.p2MonsterCards.get(0), mw.buildGameContext(false)));
	}

	// =========================================================================================
	// A condition on how the players stand is asked as the ability triggers (rule 11.8.13), and again
	// as it resolves. (Board behaviour.)
	//
	// Every printing that opens on one: a 《C》 held or not (20-104R Ramza, 15-048L Kain), a lead of 2
	// points of damage (7-010L Jecht), and a player with no Forwards (8-102R Death Machine).
	// =========================================================================================

	@Test
	void kainGoesOnTheStackOnlyWithNoCrystalHeld() {
		String kain = "At the end of each of your turns, " + KAIN_CRYSTAL_CHECK;
		assertEquals(0, entriesAsTurnEndsAfter("Kain", kain, mw -> mw.gameState.addP2Crystals(1)));

		MainWindow mw = turnEndsAfter("Kain", kain, m -> m.gameState.addP1Crystals(1));
		assertEquals(1, mw.gameState.stackSize(), "P1's Crystal is not his controller's");
		mw.gameState.addP2Crystals(1);
		mw.resolveTopOfStack();
		assertEquals("Kain", mw.p2ForwardCards.get(0).name(), "a 《C》 gained before he resolves keeps him");
	}

	@Test
	void ramzaGoesOnTheStackOnlyWithACrystalHeld() {
		String ramza = "When Ramza enters the field, if you have a 《C》, Ramza gains Haste and \"When Ramza is put from the field into "
				+ "the Break Zone, choose 1 Forward opponent controls. Break it.\" (These effects do not end at the end of the turn.)";
		GameState.Player p2 = GameState.Player.P2;
		assertEquals(0, arrivesAfter("Ramza", ramza, p2, mw -> { }).gameState.stackSize());
		assertEquals(0, arrivesAfter("Ramza", ramza, p2, mw -> mw.gameState.addP1Crystals(1)).gameState.stackSize(), "P1's");
		MainWindow mw = arrivesAfter("Ramza", ramza, p2, m -> m.gameState.addP2Crystals(1));
		assertEquals(1, mw.gameState.stackSize());
		resolveStack(mw);
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE));
	}

	@Test
	void jechtGoesOnTheStackOnlyWithALeadOfTwoPoints() {
		for (int[] points : new int[][] { { 0, 0 }, { 1, 0 }, { 0, 2 }, { 2, 0 }, { 3, 1 } }) {   // P2's, P1's
			MainWindow mw = handGateBoard(0, 0);
			for (int i = 0; i < points[0]; i++) mw.gameState.getP2DamageZone().add(makeForward("P2 Damage " + i, "Fire", 2, 5000));
			for (int i = 0; i < points[1]; i++) mw.gameState.getP1DamageZone().add(makeForward("P1 Damage " + i, "Fire", 2, 5000));
			placeP2Forward(mw, dealt("Jecht", "Fire", "Forward", 5, 9000, "Guardian", "DFF", JECHT_7_010L));
			assertEquals(points[0] - points[1] >= 2 ? 1 : 0, mw.gameState.stackSize(), points[0] + " points to " + points[1]);
		}
	}

	@Test
	void deathMachineGoesOnTheStackOnlyWhileAPlayerHasNoForwards() {
		String text = "Each turn, at the beginning of Main Phase 1, if either player doesn't control Forwards, put Death Machine into the "
				+ "Break Zone.";
		Consumer<MainWindow> p1s = mw -> placeP1Forward(mw, makeForward("P1's", "Fire", 3, 7000));
		Consumer<MainWindow> p2s = mw -> placeP2Forward(mw, makeForward("P2's", "Fire", 3, 7000));
		Map<Consumer<MainWindow>, Integer> boards = new LinkedHashMap<>();
		boards.put(mw -> { }, 1);
		boards.put(p1s, 1);
		boards.put(p2s, 1);
		boards.put(p1s.andThen(p2s), 0);
		// A Monster or Backup acting as a Forward is one.
		boards.put(p1s.andThen(mw -> actingMonster(mw, false, "Fire")), 0);
		boards.put(p2s.andThen(mw -> actingBackup(mw, true, "Ice")), 0);
		boards.forEach((board, entries) -> {
			MainWindow mw = withP2sMonster("Death Machine", text);
			CardData machine = mw.p2MonsterCards.get(0);
			board.accept(mw);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1EachTurn();
			assertEquals(entries, mw.gameState.stackSize());
			resolveStack(mw);
			assertEquals(entries == 0, mw.p2MonsterCards.contains(machine));
		});

		MainWindow mw = withP2sMonster("Death Machine", text);
		p1s.accept(mw);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1EachTurn();
		actingMonster(mw, false, "Fire");
		resolveStack(mw);
		assertEquals(2, mw.p2MonsterCards.size(), "P2 has a Forward again as it resolves");
	}

	// =========================================================================================
	// What the CPU takes because it costs nothing, and the draw it turns down. (Board behaviour.)
	//
	// CPUOptional's rules: an offer that costs nothing is taken — "you may search for …" from
	// 19-033C Lean or 12-106R Relm — and an offer that would lose the game is declined: a draw its
	// deck cannot cover, or 13-060R Cecil's point of damage taken at 6.
	// =========================================================================================

	@Test
	void aCpuLeanTakesTheSearch() {
		MainWindow mw = new MainWindow();
		fillHand(mw, true, 1);
		stackP2Deck(mw, makeForward("Found", "Ice", 2, 5000));
		resolveAutoAs(mw, false, dealt("Lean", "Ice", "Backup", 3, 0, "Scientist", "TYPE-0", LEAN_19_033C), 0);
		assertEquals(1, mw.gameState.getP2Hand().size(), "a search costs nothing");
	}

	@Test
	void aCpuRelmSearchesForTheChosenCardsNamesake() {
		// 12-106R Relm: "choose 1 Character without 《Multicard》 other than Relm. You may search for 1
		// Character with the same name and add it to your hand." The choose chain's own search.
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Garnet", "Earth", 3, 7000));
		CardData copy = makeForward("Garnet", "Earth", 3, 7000);
		stackP2Deck(mw, makeForward("Filler", "Fire", 2, 5000), copy);
		resolveAutoAs(mw, false, makeTextCard("Relm", "Water", "Forward", 4, 5000, "Pictomancer",
				"When Relm enters the field, choose 1 Character without 《Multicard》 other than Relm. You may "
				+ "search for 1 Character with the same name and add it to your hand."), 0);
		assertEquals(1, mw.gameState.getP2Hand().size());
		assertSame(copy, mw.gameState.getP2Hand().get(0));
	}

	private static final String FREE_DRAW_ON_ARRIVAL = "When Drawer enters the field, you may draw 1 card.";

	@Test
	void aCpuTakesAFreeDrawItsDeckCanCover() {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Top", "Fire", 2, 5000));
		placeP2Forward(mw, makeTextCard("Drawer", "Fire", "Forward", 2, 5000, null, FREE_DRAW_ON_ARRIVAL));
		resolveStack(mw);
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void aCpuDeclinesADrawItsDeckCannotCover() {
		// "you may draw 1 card" from an empty deck: drawing would lose the game, so the CPU declines.
		MainWindow mw = new MainWindow();
		mw.gameState.getP2MainDeck().clear();
		placeP2Forward(mw, makeTextCard("Drawer", "Fire", "Forward", 2, 5000, null, FREE_DRAW_ON_ARRIVAL));
		resolveStack(mw);
		assertFalse(mw.gameState.isP1GameOver(), "the game goes on");
		assertTrue(mw.gameState.getP2Hand().isEmpty());
	}

	private static final String CECIL_13_060R = "When Cecil enters the field, you may receive 1 point of damage. When "
			+ "you do so, choose 1 Forward opponent controls. Cecil and the chosen Forward deal damage equal to their "
			+ "respective power to the other.[[br]]Damage 3 -- Cecil gains +1000 power and Brave.";

	/**
	 * A CPU Cecil arriving while P2 has received {@code damage} points and P1 has one Forward out. P2
	 * has a deck for the damage to flip from, so the point lands as damage rather than a mill-out.
	 */
	private static MainWindow cpuCecilArrivesAt(int damage) {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < damage; i++) mw.gameState.getP2DamageZone().add(makeForward("Filler", "Fire", 1, 1000));
		stackP2Deck(mw, makeForward("Deck 1", "Fire", 2, 5000), makeForward("Deck 2", "Fire", 2, 5000));
		placeP1Forward(mw, makeForward("Target", "Fire", 3, 5000));
		placeP2Forward(mw, makeTextCard("Cecil", "Dark", "Forward", 5, 8000, "Dark Knight", CECIL_13_060R));
		resolveStack(mw);
		return mw;
	}

	@Test
	void aCpuCecilWillNotTakeTheSeventhPoint() {
		MainWindow mw = cpuCecilArrivesAt(6);
		assertFalse(mw.gameState.isP1GameOver(), "the game goes on");
		assertEquals(6, mw.gameState.getP2DamageZone().size());
		assertEquals(1, mw.playerForwardCards(true).size(), "no fight without the price");
		assertTrue(mw.gameLogText().contains("[CPU] declines (taking 1 damage at 6 would lose the game)"),
				"declined by the rule, not by the call site");
	}

	@Test
	void aCpuCecilPaysThePointWhileItCanAffordIt() {
		MainWindow mw = cpuCecilArrivesAt(5);
		assertFalse(mw.gameState.isP1GameOver());
		assertEquals(6, mw.gameState.getP2DamageZone().size());
		assertTrue(mw.playerForwardCards(true).isEmpty(), "Cecil's 8000 breaks the 5000 Forward");
	}

	// =========================================================================================
	// A price the CPU will not pay for nothing. (Board behaviour.)
	//
	// CPUOptional declines a priced offer whose payoff has nothing to act on, read by
	// AutoAbilityTriggers.nothingToActOn: a choice is judged on the side the AI's target picker
	// would aim it at, and every part of the payoff has to be empty — 28-032H Cecil's discard still
	// lands with no Character to choose. The exception is an opening choice of opposing cards with
	// nothing there to choose: it cancels the whole payoff (rule 11.11.2), so 30-116H Yiazmat's point
	// of damage does not count against a board with neither a Forward nor a Monster.
	// =========================================================================================

	private static final String ANGEAL_28_060R = "When Angeal is put from the field into the Break Zone, you may "
			+ "remove Angeal from the game. When you do so, choose 1 Forward. It gains +3000 power. (This effect does "
			+ "not end at the end of the turn.)";

	/** A CPU Angeal broken beside {@code allies}, with one 5000 Forward across the table. */
	private static MainWindow cpuAngealBreaksBeside(CardData... allies) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Rival", "Fire", 3, 5000));
		placeP2Forward(mw, makeTextCard("Angeal", "Earth", "Forward", 3, 7000, "SOLDIER", ANGEAL_28_060R));
		for (CardData ally : allies) placeP2Forward(mw, ally);
		resolveStack(mw);
		mw.breakP2Forward(0);
		resolveStack(mw);
		return mw;
	}

	@Test
	void aCpuAngealStaysInTheBreakZoneWithNoForwardOfItsOwnToBoost() {
		MainWindow mw = cpuAngealBreaksBeside();
		assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c.name().equals("Angeal")), "not removed");
		assertTrue(mw.gameState.getP2RemovedFromGame().isEmpty());
		assertEquals(5000, mw.effectiveP1ForwardPower(0), "the boost is not handed across the table");
		assertTrue(mw.gameLogText().contains("[CPU] declines (its payoff has no card of its own to choose)"));
	}

	@Test
	void aCpuAngealRemovesHimselfToBoostAnAlly() {
		MainWindow mw = cpuAngealBreaksBeside(makeForward("Ally", "Earth", 2, 5000));
		assertTrue(mw.gameState.getP2RemovedFromGame().stream().anyMatch(c -> c.name().equals("Angeal")));
		assertEquals(8000, mw.effectiveP2ForwardPower(0));
		assertEquals(5000, mw.effectiveP1ForwardPower(0));
	}

	private static final String CECIL_28_032H = "When Cecil enters the field, you may remove 3 Forwards in your Break "
			+ "Zone from the game. When you do so, choose 1 Character. Dull it and Freeze it. Your opponent discards 1 card.";

	/** A CPU 28-032H Cecil arriving with 3 Forwards in its Break Zone, against an empty P1 field and {@code p1Hand} cards. */
	private static MainWindow cpuCecilFreezesAgainst(int p1Hand) {
		MainWindow mw = new MainWindow();
		for (int i = 0; i < 3; i++) mw.gameState.getP2BreakZone().add(makeForward("Fallen " + i, "Ice", 2, 5000));
		fillHand(mw, true, p1Hand);
		placeP2Forward(mw, makeTextCard("Cecil", "Ice", "Forward", 4, 8000, "Dark Knight", CECIL_28_032H));
		resolveStack(mw);
		return mw;
	}

	@Test
	void aCpuCecilKeepsItsBreakZoneWhenNeitherPartOfThePayoffLands() {
		MainWindow mw = cpuCecilFreezesAgainst(0);
		assertEquals(3, mw.gameState.getP2BreakZone().size());
		assertTrue(mw.gameState.getP2RemovedFromGame().isEmpty());
		assertTrue(mw.gameLogText().contains("[CPU] declines (its payoff has no opposing card to choose and no card "
				+ "in the opponent's hand to take)"));
	}

	@Test
	void aCpuCecilPaysForTheDiscardWithNoCharacterToFreeze() {
		MainWindow mw = cpuCecilFreezesAgainst(1);
		assertEquals(3, mw.gameState.getP2RemovedFromGame().size());
		assertTrue(mw.gameState.getP1Hand().isEmpty(), "the discard still lands");
	}

	@Test
	void aCpuPaineStaysWithNoPaineInHandToReplaceHer() {
		MainWindow mw = new MainWindow();
		CardData paine = makeTextCard("Paine", "Wind", "Forward", 2, 5000, null,
				"At the end of each of your turns, you may put Paine into the Break Zone. If you do so, "
				+ "play 1 Card Name Paine from your hand onto the field.");
		mw.gameState.getIdentity().put(paine, false);
		mw.placeP2CardInForwardZone(paine);
		fillHand(mw, false, 1);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.contains(paine), "nothing to play in her place");
		assertTrue(mw.gameLogText().contains("[CPU] declines (its payoff has no card in hand for it to play)"));
	}

	@Test
	void aBoostToEveryForwardOfItsOwnNeedsOneOut() {
		// 16-071C Gladiator, a Backup, boosts the Forwards beside him.
		MainWindow mw = new MainWindow();
		CardData gladiator = makePlainBackup("Gladiator", "Earth", 2);
		String payoff = "until the end of the turn, all the Forwards you control gain +10000 power and Brave.";
		assertEquals("its payoff has no Forward of its own to reach",
				mw.autoAbilityTriggers.nothingToActOn(payoff, gladiator, false));
		placeP2Forward(mw, makeForward("Ally", "Earth", 2, 5000));
		assertNull(mw.autoAbilityTriggers.nothingToActOn(payoff, gladiator, false));
	}

	@Test
	void aSearchByNameNeedsACopyLeftInTheDeck() {
		MainWindow mw = new MainWindow();
		CardData palom = makeForward("Palom", "Ice", 1, 3000);
		String payoff = "search for 1 Card Name Palom, and play it onto the field.";
		stackP2Deck(mw, makeForward("Porom", "Water", 1, 3000));
		assertEquals("its payoff has no Palom left in the deck to find",
				mw.autoAbilityTriggers.nothingToActOn(payoff, palom, false));
		stackP2Deck(mw, makeForward("Porom", "Water", 1, 3000), makeForward("Palom", "Ice", 1, 3000));
		assertNull(mw.autoAbilityTriggers.nothingToActOn(payoff, palom, false));
	}

	private static final String YIAZMAT_30_116H = "When Yiazmat enters the field or at the beginning of Main Phase 1 "
			+ "during each of your turns, you may remove 5 Category MBM cards in your Break Zone from the game. When you "
			+ "do so, choose up to 1 Forward opponent controls and up to 1 Monster opponent controls. Break them. "
			+ "Yiazmat deals your opponent 1 point of damage.";

	/** A CPU Yiazmat arriving with 5 Category MBM cards in its Break Zone, after {@code p1Field} sets P1's side. */
	private static MainWindow cpuYiazmatArrivesAgainst(Consumer<MainWindow> p1Field) {
		MainWindow mw = new MainWindow();
		fillDeck(mw, true, "P1 Deck", 3);
		for (int i = 0; i < 5; i++) mw.gameState.getP2BreakZone().add(makeCategoryForward("MBM " + i, "Water", "MBM"));
		p1Field.accept(mw);
		placeP2Forward(mw, makeTextCard("Yiazmat", "Lightning", "Forward", 5, 10000, "Dragon", YIAZMAT_30_116H));
		resolveStack(mw);
		return mw;
	}

	@Test
	void bothOfYiazmatsTriggersOfferTheRemovalRatherThanMakeIt() {
		// "When … enters the field or at the beginning of Main Phase 1 during each of your turns, you
		// may …" — the "you may" belongs to both abilities the sentence makes, and comes off the effect.
		CardData yiazmat = makeTextCard("Yiazmat", "Lightning", "Forward", 5, 10000, "Dragon", YIAZMAT_30_116H);
		assertEquals(2, yiazmat.autoAbilities().size());
		for (AutoAbility fa : yiazmat.autoAbilities()) {
			assertTrue(fa.youMay(), fa.trigger());
			assertTrue(fa.effectText().startsWith("remove 5 Category MBM cards"), fa.effectText());
		}
	}

	@Test
	void aCpuYiazmatKeepsItsBreakZoneWithNeitherAForwardNorAMonsterToChoose() {
		MainWindow mw = cpuYiazmatArrivesAgainst(p1 -> { });
		assertEquals(5, mw.gameState.getP2BreakZone().size());
		assertTrue(mw.gameState.getP2RemovedFromGame().isEmpty());
		assertTrue(mw.gameLogText().contains("[CPU] declines (its payoff opens on a choice with no opposing card to "
				+ "choose, which cancels all of it)"));
	}

	@Test
	void aCpuYiazmatPaysToBreakALoneMonsterAndDealItsDamage() {
		CardData monster = TestCards.makeMonster("Ahriman", "Wind", 2);
		MainWindow mw = cpuYiazmatArrivesAgainst(p1 -> TestCards.placeP1Monster(p1, monster));
		assertEquals(5, mw.gameState.getP2RemovedFromGame().size());
		assertTrue(mw.gameState.getP1BreakZone().contains(monster));
		assertEquals(1, mw.gameState.getP1DamageZone().size());
	}

	@Test
	void aCpuYiazmatPaysToBreakALoneForwardAndDealItsDamage() {
		CardData rival = makeForward("Rival", "Fire", 3, 7000);
		MainWindow mw = cpuYiazmatArrivesAgainst(p1 -> placeP1Forward(p1, rival));
		assertEquals(5, mw.gameState.getP2RemovedFromGame().size());
		assertTrue(mw.gameState.getP1BreakZone().contains(rival));
		assertEquals(1, mw.gameState.getP1DamageZone().size());
	}

	@Test
	void anOpeningChoiceOfOwnCardsStillLetsTheRestOfThePayoffCount() {
		// The price can hand the payer's own side a target, so only an opposing choice is judged empty
		// up front: with nothing of its own to boost, the draw after it is still worth the price.
		MainWindow mw = new MainWindow();
		CardData source = makeForward("Source", "Wind", 3, 7000);
		assertNull(mw.autoAbilityTriggers.nothingToActOn(
				"choose 1 Forward you control. It gains +2000 power until the end of the turn. Draw 1 card.", source, false));
		assertEquals("its payoff opens on a choice with no opposing card to choose, which cancels all of it",
				mw.autoAbilityTriggers.nothingToActOn(
						"choose 1 Forward opponent controls. Deal it 5000 damage. Draw 1 card.", source, false));
	}

	// =========================================================================================
	// A card the CPU puts into the Break Zone to break an opposing one. (Board behaviour.)
	//
	// CPUOptional takes the trade with chance (cost / 5)², on the printed cost of what it breaks:
	// the arrival behind 26-031H Cid Raines' "break it.", or the dearest card a "choose 1 … Break it."
	// reaches (28-058R Arciela) — which the AI's picker then breaks. The roll is pinned.
	// =========================================================================================

	private static final String CID_RAINES_26_031H = "When a Forward enters your opponent's field other than from "
			+ "their hand, you may put Cid Raines into the Break Zone. When you do so, break it.";

	/** P1's Forward of {@code cost} arriving other than from hand, under a CPU Cid Raines rolling {@code roll}. */
	private static CardData arrivalUnderCpuCidRaines(MainWindow mw, int cost, double roll) {
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, makeTextCard("Cid Raines", "Ice", "Forward", 2, 5000, "l'Cie", CID_RAINES_26_031H));
		CardData arrival = makeForward("Arrival", "Water", cost, 7000);
		CPUOptional.roll = () -> roll;
		try {
			mw.lastCardWasCast = false;
			placeP1Forward(mw, arrival);
			resolveStack(mw);
		} finally {
			CPUOptional.roll = Math::random;
		}
		return arrival;
	}

	@Test
	void aCpuCidRainesAlwaysBreaksAnArrivalOfCostFive() {
		MainWindow mw = new MainWindow();
		CardData arrival = arrivalUnderCpuCidRaines(mw, 5, 0.99);
		assertTrue(mw.gameState.getP1BreakZone().contains(arrival));
		assertTrue(mw.gameState.getP2BreakZone().stream().anyMatch(c -> c.name().equals("Cid Raines")));
		assertTrue(mw.gameLogText().contains("[CPU] accepts (breaking a cost-5 card is worth the sacrifice)"));
	}

	@Test
	void aCpuCidRainesTradesForACheapArrivalOnlyWhenTheRollComesInUnder() {
		MainWindow under = new MainWindow();
		CardData taken = arrivalUnderCpuCidRaines(under, 2, 0.125);
		assertTrue(under.gameState.getP1BreakZone().contains(taken), "12 is under cost 2's 16%");
		assertTrue(under.gameLogText().contains(
				"[CPU] accepts (breaking a cost-2 card is worth the sacrifice 16% of the time; rolled 12)"));

		MainWindow over = new MainWindow();
		CardData spared = arrivalUnderCpuCidRaines(over, 2, 0.25);
		assertTrue(over.p1ForwardCards.contains(spared));
		assertTrue(over.p2ForwardCards.stream().anyMatch(c -> c.name().equals("Cid Raines")), "kept");
		assertTrue(over.gameLogText().contains(
				"[CPU] declines (breaking a cost-2 card is worth the sacrifice 16% of the time; rolled 25)"));
	}

	private static final String ARCIELA_28_058R = "When a Category XI Forward of cost 6 or more enters your field, you "
			+ "may put Arciela into the Break Zone. When you do so, choose 1 Character opponent controls. Break it.";

	/** A CPU Arciela rolling {@code roll} as a Category XI cost-6 Forward joins her, against {@code p1Forwards}. */
	private static MainWindow cpuArcielaAgainst(double roll, CardData... p1Forwards) {
		MainWindow mw = new MainWindow();
		for (CardData f : p1Forwards) placeP1Forward(mw, f);
		CardData arciela = dealt("Arciela", "Water", "Backup", 3, 0, "Archduchess", "XI", ARCIELA_28_058R);
		mw.gameState.getIdentity().put(arciela, false);
		mw.placeP2CardInFirstBackupSlot(arciela);
		CPUOptional.roll = () -> roll;
		try {
			placeP2Forward(mw, dealt("Prishe", "Earth", "Forward", 6, 9000, "Monk", "XI", ""));
			resolveStack(mw);
		} finally {
			CPUOptional.roll = Math::random;
		}
		return mw;
	}

	@Test
	void aCpuArcielaBreaksTheDearestOpposingCharacter() {
		// Three times over: a random pick among three would get this right only one time in 27.
		for (int i = 0; i < 3; i++) {
			CardData cheap = makeForward("Cheap", "Fire", 2, 5000);
			CardData dear  = makeForward("Dear", "Fire", 6, 9000);
			CardData mid   = makeForward("Mid", "Fire", 3, 7000);
			MainWindow mw = cpuArcielaAgainst(0.99, cheap, dear, mid);
			assertTrue(mw.gameState.getP1BreakZone().contains(dear), "the cost-6 Forward, not a cheaper one");
			assertTrue(mw.p1ForwardCards.containsAll(List.of(cheap, mid)));
			assertTrue(mw.gameLogText().contains("[CPU] accepts (breaking a cost-6 card is worth the sacrifice)"));
		}
	}

	@Test
	void aCpuArcielaKeepsHerselfWhenOnlyACheapCharacterIsThereAndTheRollIsOver() {
		CardData cheap = makeForward("Cheap", "Fire", 2, 5000);
		MainWindow mw = cpuArcielaAgainst(0.25, cheap);
		assertTrue(mw.p1ForwardCards.contains(cheap));
		assertTrue(mw.gameState.getP2BreakZone().stream().noneMatch(c -> c.name().equals("Arciela")));
		assertTrue(mw.gameLogText().contains(
				"[CPU] declines (breaking a cost-2 card is worth the sacrifice 16% of the time; rolled 25)"));
	}

	@Test
	void theBreakTargetIsReadOnlyOffALoneBreakOfAnOpposingCard() {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, makeForward("Rival", "Fire", 4, 8000));
		placeP2Forward(mw, makeForward("Own", "Fire", 6, 9000));
		CardData redMage = makePlainBackup("Red Mage", "Fire", 3);
		AutoAbilityTriggers triggers = mw.autoAbilityTriggers;
		assertEquals(4, triggers.breakTargetCost("choose 1 Forward of cost 4 or less. Break it.", redMage, false));
		assertEquals(-1, triggers.breakTargetCost("choose 1 Forward of cost 3 or less. Break it.", redMage, false),
				"nothing opposing in reach — its own cost-6 Forward does not count");
		assertEquals(-1, triggers.breakTargetCost("choose 1 Forward. Break it. Draw 1 card.", redMage, false),
				"a break and something else");
		assertEquals(-1, triggers.breakTargetCost("choose 1 Forward. Deal it 8000 damage.", redMage, false));
		assertEquals(-1, triggers.breakTargetCost("break it.", redMage, false), "no arrival behind \"it\"");
	}

	// =========================================================================================
	// A card the CPU discards for a payoff. (Board behaviour.)
	//
	// One card for a payoff that lands is a fair trade and stays a yes. CPUOptional declines damage
	// that would break nothing, two or more cards for what costs less than they do (summed printed
	// cost of its cheapest), a payoff turning on the discarded card that no card in hand would make
	// land — and the AI discards the card that does — and Crystals with nothing of its own to spend
	// them on.
	// =========================================================================================


	private static final String RED_XIII_17_021C = "When Red XIII enters the field, you may discard 1 card. When you do "
			+ "so, choose 1 Forward. Deal it 7000 damage.";

	@Test
	void aCpuRedXiiiKeepsItsCardWhenTheDamageWouldBreakNothing() {
		CardData spare = makePlainBackup("Spare", "Fire", 1);
		CardData rival = makeForward("Rival", "Ice", 4, 8000);
		MainWindow mw = cpuDiscarderArrives("Red XIII", RED_XIII_17_021C, List.of(rival), spare);
		assertTrue(mw.gameState.getP2Hand().contains(spare));
		assertTrue(mw.gameLogText().contains("[CPU] declines (its damage would break no opposing Forward)"));
	}

	@Test
	void aCpuRedXiiiDiscardsForDamageThatBreaks() {
		CardData spare = makePlainBackup("Spare", "Fire", 1);
		CardData rival = makeForward("Rival", "Ice", 3, 7000);
		MainWindow mw = cpuDiscarderArrives("Red XIII", RED_XIII_17_021C, List.of(rival), spare);
		assertTrue(mw.gameState.getP2Hand().isEmpty());
		assertTrue(mw.gameState.getP1BreakZone().contains(rival));
	}

	private static final String HEIDEGGER_14_086R = "When Heidegger enters the field, you may discard 2 cards. When you "
			+ "do so, choose 1 Forward. Break it.";

	@Test
	void aCpuHeideggerPaysTwoCardsForAForwardDearerThanBoth() {
		CardData rival = makeForward("Rival", "Ice", 5, 9000);
		MainWindow mw = cpuDiscarderArrives("Heidegger", HEIDEGGER_14_086R, List.of(rival),
				makePlainBackup("Cheap A", "Fire", 2), makePlainBackup("Cheap B", "Fire", 2));
		assertTrue(mw.gameState.getP1BreakZone().contains(rival));
		assertTrue(mw.gameLogText().contains("[CPU] accepts (a cost-5 card is worth 2 cards costing 4)"));
	}

	@Test
	void aCpuHeideggerKeepsTwoCardsDearerThanTheForward() {
		CardData rival = makeForward("Rival", "Ice", 3, 7000);
		MainWindow mw = cpuDiscarderArrives("Heidegger", HEIDEGGER_14_086R, List.of(rival),
				makePlainBackup("Cheap A", "Fire", 2), makePlainBackup("Cheap B", "Fire", 2));
		assertTrue(mw.p1ForwardCards.contains(rival));
		assertEquals(2, mw.gameState.getP2Hand().size());
		assertTrue(mw.gameLogText().contains("[CPU] declines (a cost-3 card is not worth 2 cards costing 4)"));
	}

	@Test
	void whatACardBringsBackIsPricedAtItsOwnCost() {
		MainWindow mw = new MainWindow();
		holdP2(mw, makePlainBackup("A", "Ice", 1), makePlainBackup("B", "Ice", 1), makePlainBackup("C", "Ice", 3));
		CardData moggle = makeForward("Good King Moggle Mog XII", "Ice", 4, 8000);
		CPUOptional.CardTrade back = mw.autoAbilityTriggers.cardTrade("discard 2 cards. If you do so, return "
				+ "Good King Moggle Mog XII to your hand.", moggle, false, CPUOptional.Cost.DISCARD);
		assertEquals(new CPUOptional.CardTrade(2, 2, 4, false, false), back, "its two cheapest, for itself");
		CardData caius = makeForward("Caius", "Fire", 5, 9000);
		assertEquals(5, mw.autoAbilityTriggers.cardTrade("discard 3 cards. When you do so, play Caius from the Break "
				+ "Zone onto the field dull.", caius, false, CPUOptional.Cost.DISCARD).thrownCost(), "1 + 1 + 3");
	}

	// =========================================================================================
	// A card of its own the CPU pays from the field. (Board behaviour.)
	//
	// Priced as a discard is (decision 13): one card for a payoff that lands, damage or a power loss
	// that breaks, two or more for what costs as much — and paid with its cheapest eligible card. A
	// sweep of both sides is paid only when it breaks more of the opponent's, by printed cost. A card
	// from its own Break Zone costs next to nothing.
	// =========================================================================================

	private static final String BACKUP_FOR_8000 = "When Wakka enters the field, you may put 1 Backup you control into "
			+ "the Break Zone. When you do so, choose 1 Forward. Deal it 8000 damage.";

	/** P2 Backups {@code backups} on the field, then a CPU Wakka (20-126C's price, on arrival) against {@code rival}. */
	private static MainWindow cpuWakkaArrives(CardData rival, CardData... backups) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, rival);
		for (CardData b : backups) {
			mw.gameState.getIdentity().put(b, false);
			mw.placeP2CardInFirstBackupSlot(b);
		}
		placeP2Forward(mw, makeTextCard("Wakka", "Water", "Forward", 7, 9000, null, BACKUP_FOR_8000));
		resolveStack(mw);
		return mw;
	}

	@Test
	void aCpuKeepsItsBackupWhenTheDamageItBuysWouldBreakNothing() {
		CardData backup = makePlainBackup("Spare", "Water", 1);
		CardData rival = makeForward("Rival", "Ice", 5, 9000);
		MainWindow mw = cpuWakkaArrives(rival, backup);
		assertTrue(Arrays.asList(mw.p2BackupCards).contains(backup));
		assertTrue(mw.gameLogText().contains("[CPU] declines (its damage would break no opposing Forward)"));
	}

	@Test
	void aCpuPaysWithItsCheapestBackup() {
		// Three times over: a random pick between the two would get this right one time in 8.
		for (int i = 0; i < 3; i++) {
			CardData cheap = makePlainBackup("Cheap", "Water", 1);
			CardData dear  = makePlainBackup("Dear", "Water", 5);
			CardData rival = makeForward("Rival", "Ice", 4, 8000);
			MainWindow mw = cpuWakkaArrives(rival, dear, cheap);
			assertTrue(mw.gameState.getP2BreakZone().contains(cheap));
			assertTrue(Arrays.asList(mw.p2BackupCards).contains(dear));
			assertTrue(mw.gameState.getP1BreakZone().contains(rival));
		}
	}

	private static final String SUSANO_SWEEP = "When Susano enters the field, you may put 1 Backup you control into the "
			+ "Break Zone. When you do so, deal 9000 damage to all the Forwards other than Susano.";

	/** A CPU Susano (14-011H's sweep) beside its own {@code ally}, against P1's {@code rival}. */
	private static MainWindow cpuSusanoSweeps(CardData ally, CardData rival) {
		MainWindow mw = new MainWindow();
		placeP1Forward(mw, rival);
		CardData backup = makePlainBackup("Spare", "Fire", 1);
		mw.gameState.getIdentity().put(backup, false);
		mw.placeP2CardInFirstBackupSlot(backup);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, ally);
		placeP2Forward(mw, makeTextCard("Susano", "Fire", "Forward", 6, 8000, null, SUSANO_SWEEP));
		resolveStack(mw);
		return mw;
	}

	@Test
	void aCpuSusanoSweepsWhenItTakesMoreOfTheirsThanItsOwn() {
		CardData ally  = makeForward("Ally", "Fire", 2, 5000);
		CardData rival = makeForward("Rival", "Ice", 5, 9000);
		MainWindow mw = cpuSusanoSweeps(ally, rival);
		assertTrue(mw.gameState.getP1BreakZone().contains(rival));
		assertTrue(mw.gameState.getP2BreakZone().contains(ally), "the sweep is both sides'");
		assertTrue(mw.gameLogText().contains("[CPU] accepts (its sweep breaks cost 5 of the opponent's Forwards and 2 of its own)"));
	}

	@Test
	void aCpuSusanoHoldsTheSweepWhenItWouldCostItMore() {
		CardData ally  = makeForward("Ally", "Fire", 5, 9000);
		CardData rival = makeForward("Rival", "Ice", 2, 5000);
		MainWindow mw = cpuSusanoSweeps(ally, rival);
		assertTrue(mw.p2ForwardCards.contains(ally));
		assertTrue(mw.p1ForwardCards.contains(rival));
		assertTrue(mw.gameLogText().contains("[CPU] declines (its sweep breaks cost 2 of the opponent's Forwards and 5 of its own)"));
	}

	// =========================================================================================
	// An effect the CPU may make on a card already chosen. (Board behaviour.)
	//
	// "Deal it N damage?", "Return it to its owner's hand?" (GameContext.playerMayDoEffectOn). On the
	// opponent's card, the site's yes; on the CPU's own, damage is declined, and a return is made only
	// to pull the card out of the way of the opponent's Stack entry or for what it buys (decision 14).
	// =========================================================================================

	@Test
	void aCpuWillNotDealDamageToItsOwnForwardWhenItIsAllThereIsToChoose() {
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Fire", 3, 7000);
		placeP2Forward(mw, ally);
		placeP2Forward(mw, makeTextCard("Burner", "Fire", "Forward", 2, 5000, null,
				"When Burner enters the field, choose 1 Forward. You may deal it 6000 damage."));
		resolveStack(mw);
		assertTrue(mw.p2ForwardDamage.stream().allMatch(d -> d == 0), "nothing of its own is damaged");
		assertTrue(mw.gameLogText().contains("[CPU] declines (it would damage its own "));
	}

	@Test
	void aCpuDealsTheDamageToTheOpponentsForward() {
		MainWindow mw = new MainWindow();
		CardData rival = makeForward("Rival", "Ice", 3, 9000);
		placeP1Forward(mw, rival);
		placeP2Forward(mw, makeTextCard("Burner", "Fire", "Forward", 2, 5000, null,
				"When Burner enters the field, choose 1 Forward. You may deal it 6000 damage."));
		resolveStack(mw);
		assertEquals(6000, (int) mw.p1ForwardDamage.get(mw.p1ForwardCards.indexOf(rival)));
	}

	@Test
	void aCpuKeepsItsOwnCharacterOnTheFieldWhenReturningItBuysNothing() {
		// 17-054R's wording.
		MainWindow mw = new MainWindow();
		CardData ally = makeForward("Ally", "Fire", 3, 7000);
		placeP2Forward(mw, ally);
		placeP2Forward(mw, makeTextCard("Bouncer", "Fire", "Forward", 2, 5000, null,
				"When Bouncer enters the field, choose 1 Character other than Bouncer you control. You may return it "
				+ "to its owner's hand."));
		resolveStack(mw);
		assertTrue(mw.p2ForwardCards.contains(ally));
		assertTrue(mw.gameLogText().contains("[CPU] declines (returning its own Ally neither saves it nor buys anything)"));
	}

	@Test
	void aCpuMiounneReturnsItsOwnCharacterForTheDraw() {
		// 5-067R Miounne: "… If you do so, draw 1 card."
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Top", "Wind", 1, 1000));
		CardData ally = makeForward("Ally", "Wind", 3, 7000);
		placeP2Forward(mw, ally);
		placeP2Forward(mw, makeTextCard("Miounne", "Wind", "Forward", 2, 5000, null,
				"When Miounne enters the field, choose 1 Character other than Miounne you control. You may return it "
				+ "to its owner's hand. If you do so, draw 1 card."));
		resolveStack(mw);
		assertTrue(mw.gameState.getP2Hand().contains(ally));
		assertEquals(2, mw.gameState.getP2Hand().size(), "the Ally back, and the draw");
	}

	// =========================================================================================
	// 18-033R Yuna's replay: "Choose 1 Forward. Deal it 8000 damage. You may dull active Yuna. When
	// you do so, use this special ability again without paying the cost." (Board behaviour.)
	//
	// The CPU used to pass on every replay; it now uses the ability again while the damage would
	// break an opposing Forward (CPUOptional decision 15).
	// =========================================================================================

	private static final String YUNA_18_033R_SPECIAL = "Choose 1 Forward. Deal it 8000 damage. You may dull active "
			+ "Yuna. When you do so, use this special ability again without paying the cost.";

	/** A CPU Yuna using her special ability against P1's {@code theirs}. */
	private static MainWindow cpuYunaUsesHerSpecialAgainst(CardData... theirs) {
		MainWindow mw = new MainWindow();
		for (CardData t : theirs) placeP1Forward(mw, t);
		CardData yuna = makeForward("Yuna", "Water", 3, 5000);
		placeP2Forward(mw, yuna);
		mw.currentAbilitySource = yuna;
		mw.currentAbilitySourceIsP1 = false;
		mw.currentAbilityIsSpecial = true;
		try {
			ActionResolver.parse(YUNA_18_033R_SPECIAL, yuna).accept(mw.buildGameContext(false));
			resolveStack(mw);
		} finally {
			mw.currentAbilitySource = null;
			mw.currentAbilityIsSpecial = false;
		}
		return mw;
	}

	@Test
	void aCpuYunaUsesHerAbilityAgainWhileAnotherForwardWouldBreak() {
		MainWindow mw = cpuYunaUsesHerSpecialAgainst(makeForward("A", "Ice", 4, 8000), makeForward("B", "Ice", 4, 8000));
		assertTrue(mw.p1ForwardCards.isEmpty(), "both broken");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "Yuna dulled to use it again");
	}

	@Test
	void aCpuYunaStaysActiveWhenNothingIsLeftToBreak() {
		// When the replay is offered the first Forward is still on the field, its 8000 damage
		// already lethal: it is going to the Break Zone whatever Yuna does.
		MainWindow mw = cpuYunaUsesHerSpecialAgainst(makeForward("A", "Ice", 4, 8000));
		assertTrue(mw.p1ForwardCards.isEmpty());
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0));
		assertTrue(mw.gameLogText().contains("[CPU] declines (no opposing Forward for its damage to reach)"));
	}

	@Test
	void aCpuYunaHitsAForwardTooBigForOneUseTwice() {
		MainWindow mw = cpuYunaUsesHerSpecialAgainst(makeForward("Big", "Ice", 6, 10000));
		assertTrue(mw.p1ForwardCards.isEmpty(), "8000 and 8000 more break the 10000 Forward");
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0));
	}

	private static final String LANN_16_102R = "When Lann enters the field, choose 1 Monster in your Break Zone. You may "
			+ "remove it from the game. If you do so, Lann gains +2000 power and \"At the beginning of the Attack Phase "
			+ "during each player's turn, choose 1 Forward opponent controls. Dull it.\" (This effect does not end at the "
			+ "end of the turn.)";

	@Test
	void aCpuLannRemovesAMonsterFromItsBreakZoneForTheBoost() {
		MainWindow mw = new MainWindow();
		CardData monster = makeTextCard("Fallen", "Fire", "Monster", 2, 0, null, "");
		mw.gameState.getIdentity().put(monster, false);
		mw.gameState.getP2BreakZone().add(monster);
		CardData lann = makeTextCard("Lann", "Fire", "Forward", 3, 7000, null, LANN_16_102R);
		placeP2Forward(mw, lann);
		resolveStack(mw);
		assertTrue(mw.gameState.getP2RemovedFromGame().contains(monster));
		assertEquals(9000, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(lann)));
		assertTrue(mw.gameLogText().contains("[CPU] accepts (a card from its Break Zone costs next to nothing)"));
	}

	private static final String PICTOMANCER_27_067C = "When Pictomancer enters the field, you may discard 1 card. When "
			+ "you do so, choose 1 Forward of the same cost as the discarded card. Break it.";

	@Test
	void aCpuPictomancerDiscardsTheCardWhoseCostBreaksTheDearestForward() {
		CardData cheap = makePlainBackup("Cheap", "Earth", 1);
		CardData match = makeForward("Match", "Earth", 5, 9000);
		CardData dear  = makeForward("Dear", "Ice", 5, 9000);
		CardData mid   = makeForward("Mid", "Ice", 3, 7000);
		MainWindow mw = cpuDiscarderArrives("Pictomancer", PICTOMANCER_27_067C, List.of(dear, mid), cheap, match);
		assertTrue(mw.gameState.getP2BreakZone().contains(match), "the cost-5 card, not the cheapest");
		assertTrue(mw.gameState.getP2Hand().contains(cheap));
		assertTrue(mw.gameState.getP1BreakZone().contains(dear));
		assertTrue(mw.p1ForwardCards.contains(mid));
	}

	@Test
	void aCpuPictomancerKeepsItsHandWhenNoCostInItMatchesAnOpposingForward() {
		MainWindow mw = cpuDiscarderArrives("Pictomancer", PICTOMANCER_27_067C,
				List.of(makeForward("Three", "Ice", 3, 7000), makeForward("Four", "Ice", 4, 8000)),
				makePlainBackup("One", "Earth", 1), makePlainBackup("Two", "Earth", 2));
		assertEquals(2, mw.gameState.getP2Hand().size());
		assertTrue(mw.gameLogText().contains("[CPU] declines (no card in its hand would make its payoff land)"));
	}

	private static final String KOLKA_18_057C = "When Kolka enters the field, you may discard 1 Forward. When you do so, "
			+ "choose 1 Forward. Deal it damage equal to the discarded Forward's power.";

	@Test
	void aCpuKolkaDiscardsTheForwardStrongEnoughToBreak() {
		CardData small = makeForward("Small", "Earth", 2, 5000);
		CardData big   = makeForward("Big", "Earth", 5, 9000);
		CardData rival = makeForward("Rival", "Ice", 4, 8000);
		MainWindow mw = cpuDiscarderArrives("Kolka", KOLKA_18_057C, List.of(rival), small, big);
		assertTrue(mw.gameState.getP2BreakZone().contains(big), "9000 breaks the 8000 Forward; 5000 would not");
		assertTrue(mw.gameState.getP2Hand().contains(small));
		assertTrue(mw.gameState.getP1BreakZone().contains(rival));
	}

	private static final String DOGA_19_061H = "When Doga enters the field, you may discard 1 Summon. When you do so, "
			+ "gain 《C》《C》.";

	@Test
	void aCpuDogaTakesCrystalsWhenItsCardsSpendThem() {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeTextCard("Spender", "Earth", "Forward", 3, 7000, null,
				"《Earth》《C》《Dull》: Choose 1 Forward. Break it."));
		CardData summon = makeTextCard("Bolt", "Earth", "Summon", 2, 0, null, "Choose 1 Forward. Deal it 4000 damage.");
		holdP2(mw, summon);
		placeP2Forward(mw, makeTextCard("Doga", "Earth", "Forward", 2, 5000, null, DOGA_19_061H));
		resolveStack(mw);
		assertEquals(2, mw.gameState.getP2Crystals());
		assertTrue(mw.gameState.getP2Hand().isEmpty());
	}

	@Test
	void aCpuDogaKeepsItsSummonWhenNothingOfItsOwnSpendsCrystals() {
		MainWindow mw = new MainWindow();
		stackP2Deck(mw, makeForward("Plain", "Earth", 3, 7000));
		CardData summon = makeTextCard("Bolt", "Earth", "Summon", 2, 0, null, "Choose 1 Forward. Deal it 4000 damage.");
		holdP2(mw, summon);
		placeP2Forward(mw, makeTextCard("Doga", "Earth", "Forward", 2, 5000, null, DOGA_19_061H));
		resolveStack(mw);
		assertEquals(0, mw.gameState.getP2Crystals());
		assertTrue(mw.gameState.getP2Hand().contains(summon));
		assertTrue(mw.gameLogText().contains("[CPU] declines (its payoff has no card of its own that spends Crystals)"));
	}

	@Test
	void aCardUsesCrystalsWhenItSpendsOrCountsThemNotWhenItOnlyGainsThem() {
		assertTrue(AutoAbilityTriggers.usesCrystals(makeTextCard("A", "Fire", "Forward", 2, 5000, null,
				"《Fire》《C》《Dull》: Deal 7000 damage to all the Forwards opponent controls.")));
		assertTrue(AutoAbilityTriggers.usesCrystals(makeTextCard("B", "Fire", "Forward", 2, 5000, null,
				"B gains +1000 power for each Crystal you have.")));
		assertFalse(AutoAbilityTriggers.usesCrystals(makeTextCard("C", "Fire", "Forward", 2, 5000, null, DOGA_19_061H)));
		assertFalse(AutoAbilityTriggers.usesCrystals(makeTextCard("D", "Fire", "Backup", 2, 0, null,
				"When D enters the field, you may pay 《X》. When you do so, gain 《C》 for each CP paid as X.")));
	}

	/** P1's {@code card} resolving auto ability {@code index} while P2 holds {@code oppHand} cards. */
	private static MainWindow opponentHoldingResolves(int oppHand, CardData card, int index) {
		MainWindow mw = new MainWindow();
		fillHand(mw, false, oppHand);
		resolveAutoAs(mw, true, card, index);
		return mw;
	}

	@Test
	void scaleToadsOpponentDiscardsFromTwoCardsAndKeepsALastOne() {
		CardData toad = dealt("Scale Toad", "Ice", "Monster", 3, 0, "Frog", "FFCC", SCALE_TOAD_8_034R);
		assertEquals(1, opponentHoldingResolves(2, toad, 0).gameState.getP2Hand().size(), "2 cards or more: discard 1");
		assertEquals(1, opponentHoldingResolves(1, toad, 0).gameState.getP2Hand().size(), "1 card is fewer than 2");
	}

	@Test
	void edwardsOpponentDiscardsOnlyFromThreeCards() {
		CardData edward = dealt("Edward", "Ice", "Backup", 3, 0, "King/Bard", "IV", EDWARD_25_022C);
		assertEquals(2, opponentHoldingResolves(3, edward, 1).gameState.getP2Hand().size());
		assertEquals(2, opponentHoldingResolves(2, edward, 1).gameState.getP2Hand().size(), "2 cards is fewer than 3");
	}

	// =========================================================================================
	// 15-061H Lehko Habhoka: "At the end of each of your turns, if you have cast 3 or 4 cards this
	// turn, you may put Lehko Habhoka into the Break Zone. If you do so, search for 1 Character of
	// cost 4 or less and play it onto the field. / … if you have cast 5 or more cards this turn, …
	// cost 8 or less …" (Board behaviour.)
	//
	// Run by the trigger layer's ConditionGateMay shape, not by parse(): the shape gates on the cast
	// count, then hands "put Lehko Habhoka into the Break Zone. If you do so, …" to the inline table,
	// which pays before it searches. Driven through the real end-of-turn trigger for that reason.
	// =========================================================================================

	private static final String LEHKO_15_061H = "At the end of each of your turns, if you have cast 3 or 4 cards this "
			+ "turn, you may put Lehko Habhoka into the Break Zone. If you do so, search for 1 Character of cost 4 or "
			+ "less and play it onto the field.[[br]]At the end of each of your turns, if you have cast 5 or more cards "
			+ "this turn, you may put Lehko Habhoka into the Break Zone. If you do so, search for 1 Character of cost 8 "
			+ "or less and play it onto the field.";

	/** P2's Lehko Habhoka at the end of a turn P2 cast {@code cast} cards on, a cost-4 and a cost-8 Forward in the deck. */
	private static MainWindow lehkoEndsATurnHavingCast(int cast, CardData lehko) {
		MainWindow mw = new MainWindow();
		TestCards.placeP2Backup(mw, lehko);
		stackP2Deck(mw, makeForward("Eight", "Wind", 8, 9000), makeForward("Four", "Wind", 4, 8000));
		mw.turn(false).cardsCastThisTurn = cast;
		mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
		resolveStack(mw);
		return mw;
	}

	private static CardData lehko15() {
		return dealt("Lehko Habhoka", "Wind", "Backup", 4, 0, "Military Advisor", "XI", LEHKO_15_061H);
	}

	private static List<String> p2ForwardNames(MainWindow mw) {
		return mw.p2ForwardCards.stream().map(CardData::name).toList();
	}

	@Test
	void lehkoTradesHimselfForACostFourCharacterAtThreeOrFourCast() {
		for (int cast : new int[] { 3, 4 }) {
			CardData lehko = lehko15();
			MainWindow mw = lehkoEndsATurnHavingCast(cast, lehko);
			assertTrue(mw.gameState.getP2BreakZone().contains(lehko), cast + " cast: Lehko pays with himself");
			assertEquals(List.of("Four"), p2ForwardNames(mw), cast + " cast: cost 4 or less");
		}
	}

	@Test
	void lehkoReachesCostEightAtFiveCast() {
		CardData lehko = lehko15();
		MainWindow mw = lehkoEndsATurnHavingCast(5, lehko);
		assertTrue(mw.gameState.getP2BreakZone().contains(lehko));
		assertEquals(1, mw.p2ForwardCards.size(), "one search: at 5 the lower tier is out of reach");
	}

	@Test
	void lehkoStaysAndSearchesNothingBelowThreeCast() {
		CardData lehko = lehko15();
		MainWindow mw = lehkoEndsATurnHavingCast(2, lehko);
		assertSame(lehko, mw.p2BackupCards[0], "neither condition is met, so nothing is paid");
		assertTrue(mw.p2ForwardCards.isEmpty());
		assertEquals(2, mw.gameState.getP2MainDeck().size());
	}

	// =========================================================================================
	// An "up to" choice the CPU makes with nothing on the side its effect is for. (Board behaviour.)
	//
	// 27-113R Firion: "When Firion enters the field, choose up to 3 Fire Backups and/or Wind Backups.
	// Activate them. …" — no "you control", so either side's Backups are eligible. The CPU aims a
	// help at its own cards and a harm at the opponent's; with none of the right side's to choose,
	// "up to" lets it choose nothing, and it does. A choice it must make still takes what there is.
	// =========================================================================================

	private static final String FIRION_27_113R = "When Firion enters the field, choose up to 3 Fire Backups and/or "
			+ "Wind Backups. Activate them. Look at the top 3 cards of your deck. Add 1 card among them to your hand "
			+ "and return the other cards to the bottom of your deck in any order.";

	/** P2's Firion arriving with P1's dull Fire Backup on the board, and {@code p2Backup} on P2's if not null. */
	private static MainWindow firionArrivesBeside(CardData p2Backup) {
		MainWindow mw = new MainWindow();
		TestCards.placeP1Backup(mw, TestCards.makeBackup("Their Backup", "Fire", 2));
		mw.p1BackupStates[0] = CardState.DULL;
		if (p2Backup != null) {
			TestCards.placeP2Backup(mw, p2Backup);
			mw.p2BackupStates[0] = CardState.DULL;
		}
		stackP2Deck(mw, makeForward("Top A", "Fire", 2, 5000), makeForward("Top B", "Fire", 2, 5000),
				makeForward("Top C", "Fire", 2, 5000));
		resolveAutoAs(mw, false, dealt("Firion", "Fire/Wind", "Forward", 7, 5000, "Warrior/Rebel", "II", FIRION_27_113R), 0);
		return mw;
	}

	@Test
	void aCpuFirionActivatesNothingRatherThanTheOpponentsBackups() {
		MainWindow mw = firionArrivesBeside(null);
		assertEquals(CardState.DULL, mw.p1BackupStates[0], "the only eligible Backup is the opponent's");
	}

	@Test
	void aCpuFirionActivatesItsOwnBackups() {
		MainWindow mw = firionArrivesBeside(TestCards.makeBackup("Own Backup", "Wind", 2));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
		assertEquals(CardState.DULL, mw.p1BackupStates[0]);
	}

	@Test
	void anUpToHarmWithNoOpposingTargetSparesTheCpusOwnForwards() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Own Forward", "Fire", 3, 7000));
		resolveAutoAs(mw, false, makeTextCard("Caster", "Fire", "Forward", 3, 7000, null,
				"When Caster enters the field, choose up to 2 Forwards. Deal them 5000 damage."), 0);
		assertEquals(0, mw.p2ForwardDamage.get(0), "up to 2 — so none");
	}

	@Test
	void aChoiceTheCpuMustMakeStillTakesItsOwnWhenThatIsAllThereIs() {
		MainWindow mw = new MainWindow();
		placeP2Forward(mw, makeForward("Own Forward", "Fire", 3, 7000));
		resolveAutoAs(mw, false, makeTextCard("Caster", "Fire", "Forward", 3, 7000, null,
				"When Caster enters the field, choose 1 Forward. Deal it 5000 damage."), 0);
		assertEquals(5000, mw.p2ForwardDamage.get(0), "\"choose 1\" is not optional");
	}

	// =========================================================================================
	// 30-026R Zenos: "When Zenos enters the field, choose 1 Forward you control or 1 Job Warrior of
	// Light Forward opponent controls. Break it." (Board behaviour.)
	//
	// One choice from two pools on different sides, through Gnash 7-057R's either-spec primitive.
	// The CPU breaks the opponent's Warrior of Light when there is one, and its own cheapest Forward
	// only when there is not.
	// =========================================================================================

	private static final String ZENOS_30_026R = "When Zenos enters the field, choose 1 Forward you control or 1 Job "
			+ "Warrior of Light Forward opponent controls. Break it.";

	@Test
	void zenosBreaksAWarriorOfLightTheOpponentControls() {
		MainWindow mw = new MainWindow();
		CardData zenos = makeTextCard("Zenos", "Ice", "Forward", 3, 9000, "General", ZENOS_30_026R);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, zenos);
		CardData wol   = makeJobCard("Warrior of Light", "Light", "Forward", "Warrior of Light");
		CardData plain = makeForward("Plain", "Fire", 5, 9000);
		placeP1Forward(mw, plain);
		placeP1Forward(mw, wol);

		resolveAutoAs(mw, false, zenos, 0);

		assertTrue(mw.gameState.getP1BreakZone().contains(wol));
		assertTrue(mw.p1ForwardCards.contains(plain), "not a Job Warrior of Light");
		assertTrue(mw.p2ForwardCards.contains(zenos));
	}

	@Test
	void zenosBreaksOneOfItsOwnWithoutAnOpposingWarriorOfLight() {
		MainWindow mw = new MainWindow();
		CardData zenos = makeTextCard("Zenos", "Ice", "Forward", 3, 9000, "General", ZENOS_30_026R);
		mw.suppressAutoAbilityForNextCards = 1;
		placeP2Forward(mw, zenos);
		CardData cheap = makeForward("Cheap", "Ice", 1, 3000);
		placeP2Forward(mw, cheap);
		CardData plain = makeForward("Plain", "Fire", 5, 9000);
		placeP1Forward(mw, plain);

		resolveAutoAs(mw, false, zenos, 0);

		assertTrue(mw.p1ForwardCards.contains(plain), "the opponent's non-Warrior of Light is never on offer");
		assertTrue(mw.gameState.getP2BreakZone().contains(cheap), "its own cheapest");
		assertTrue(mw.p2ForwardCards.contains(zenos));
	}

	@Test
	void gnashKeepsItsOwnParser() {
		assertEquals("ChooseEitherCostSpecBreak", ActionResolver.matchedPatternName("choose 1 Forward of cost 1 "
				+ "opponent controls or 1 Monster of cost 2 or less opponent controls. Break it.", null));
	}
}
