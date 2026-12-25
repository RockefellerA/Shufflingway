package shufflingway;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;

/**
 * Cards of Opus 19 to 30, each ability on a board of its own. The card under test is P2's, whose choices
 * the CPU makes, and prints what the real one does; the texts are the cards' own.
 */
class LateOpusBehaviorTest {

	// =========================================================================================
	// Boards
	// =========================================================================================

	private static CardData dealt(String name, String element, String type, int cost, int power, String job, String category, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, power, type, false, 0, false, text, false, job, category, null));
	}

	private static CardData fwd(String name, String element, int cost, int power) { return dealt(name, element, "Forward", cost, power, null, null, ""); }

	private static CardData fwd(String name, String element, int cost, int power, String text) { return dealt(name, element, "Forward", cost, power, null, null, text); }

	private static CardData backup(String name, String element, int cost, String text) { return dealt(name, element, "Backup", cost, 0, null, null, text); }

	private static CardData monster(String name, String element, int cost) { return dealt(name, element, "Monster", cost, 0, null, null, ""); }

	private static CardData summon(String name) { return dealt(name, "Water", "Summon", 1, 0, null, null, "Draw 1 card."); }

	/** P2's Main Phase 1, both hands empty and eight cards in each deck. */
	private static MainWindow board() {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P1);
		while (mw.gameState.getCurrentPlayer() != GameState.Player.P2 || mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
		mw.gameState.getP1Hand().clear();
		mw.gameState.getP2Hand().clear();
		for (int i = 0; i < 8; i++) {
			hold(mw, true, mw.gameState.getP1MainDeck(), fwd("Deck" + i, "Fire", 1, 1000));
			hold(mw, false, mw.gameState.getP2MainDeck(), fwd("Deck" + i, "Fire", 1, 1000));
		}
		return mw;
	}

	private static void hold(MainWindow mw, boolean isP1, Collection<CardData> zone, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, isP1);
			zone.add(c);
		}
	}

	private static void seat(MainWindow mw, boolean isP1, CardData c) {
		mw.gameState.getIdentity().put(c, isP1);
		if (c.isBackup()) {
			CardData[] slots = isP1 ? mw.p1BackupCards : mw.p2BackupCards;
			int i = 0;
			while (slots[i] != null) i++;
			slots[i] = c;
			(isP1 ? mw.p1BackupStates : mw.p2BackupStates)[i] = CardState.ACTIVE;
		} else if (c.isMonster()) {
			if (isP1) mw.placeCardInMonsterZone(c); else mw.placeP2CardInMonsterZone(c);
		} else if (isP1) mw.placeCardInForwardZone(c); else mw.placeP2CardInForwardZone(c);
	}

	/** On P1's field before the test began, with nothing it prints on entering fired. */
	private static void p1(MainWindow mw, CardData... cards) { for (CardData c : cards) quietly(mw, true, c); }

	/** On P2's field before the test began, with nothing it prints on entering fired. */
	private static void p2(MainWindow mw, CardData... cards) { for (CardData c : cards) quietly(mw, false, c); }

	private static void quietly(MainWindow mw, boolean isP1, CardData c) {
		mw.suppressAutoAbilityForNextCards = c.isBackup() ? 0 : 1;
		seat(mw, isP1, c);
		mw.suppressAutoAbilityForNextCards = 0;
	}

	/** {@code c} enters {@code isP1}'s field by an effect, and what triggers resolves. */
	private static void enters(MainWindow mw, boolean isP1, CardData c) {
		seat(mw, isP1, c);
		if (c.isBackup()) mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(c, isP1);
		resolve(mw);
	}

	/** {@code c} enters P2's field from their hand. */
	private static void entersFromHand(MainWindow mw, CardData c) {
		mw.leftHandAwaitingArrival.add(c);
		enters(mw, false, c);
	}

	private static void resolve(MainWindow mw) {
		for (int i = 0; i < 40 && !mw.gameState.getStack().isEmpty(); i++) mw.resolveTopOfStack();
	}

	private static void attacks(MainWindow mw, CardData c) {
		mw.autoAbilityTriggers.triggerAutoAbilitiesForAttack(c, false);
		resolve(mw);
	}

	/** P2 uses the card's ability {@code i}, paid for or not. */
	private static void uses(MainWindow mw, CardData c, int i) {
		mw.autoAbilityTriggers.executeP2AbilityActivation(c.actionAbilities().get(i), c, () -> {}, new ArrayList<>(), new ArrayList<>(), 0);
		resolve(mw);
	}

	/** Whether the CPU uses an ability of {@code c} of its own accord in its Main Phase 1. */
	private static boolean usesInMain(MainWindow mw, CardData c) {
		boolean used = new ComputerPlayer(mw).tryP2UseAbility(c, false, CardState.ACTIVE, 0, () -> {}, () -> {});
		resolve(mw);
		return used;
	}

	/** Whether the CPU has something to play once its Forward 0 has blocked P1's. */
	private static boolean playsAsItBlocks(MainWindow mw) {
		while (mw.gameState.getCurrentPlayer() != GameState.Player.P1 || mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
		mw.p2BlockingIdx = 0;
		mw.p2BlockedByAttacker = mw.p1ForwardCards.get(0);
		boolean played = new ComputerPlayer(mw).playInWindow(PriorityWindow.BLOCK_DECLARED, null);
		resolve(mw);
		return played;
	}

	private static List<String> names(Collection<CardData> cards) { return cards.stream().map(CardData::name).sorted().toList(); }

	private static List<String> p2Hand(MainWindow mw) { return names(mw.gameState.getP2Hand()); }

	private static List<String> p2BreakZone(MainWindow mw) { return names(mw.gameState.getP2BreakZone()); }

	// =========================================================================================
	// Opus 30
	// =========================================================================================

	private static CardData lightning() {
		return fwd("Lightning", "Fire", 4, 8000, "When Lightning or a Forward enters your field other than from your hand, choose 1 Forward opponent "
				+ "controls. Deal it 5000 damage.[[br]]When a Forward enters your opponent's field other than from their hand, break that Forward.");
	}

	@Test
	void lightningAnswersWhatEntersOtherThanFromYourHand() {
		for (boolean herself : new boolean[] { true, false })
			for (boolean fromHand : new boolean[] { true, false }) {
				MainWindow mw = board();
				p1(mw, fwd("Foe", "Water", 5, 9000));
				CardData arriving = herself ? lightning() : fwd("Other", "Fire", 2, 5000);
				if (!herself) p2(mw, lightning());
				if (fromHand) entersFromHand(mw, arriving); else enters(mw, false, arriving);
				assertEquals(List.of(fromHand ? 0 : 5000), mw.p1ForwardDamage, "herself " + herself + ", from hand " + fromHand);
			}
	}

	@Test
	void shantottoSparesHerself() {
		MainWindow mw = board();
		p1(mw, fwd("Foe", "Water", 5, 9000));
		p2(mw, fwd("Ally", "Fire", 5, 9000), backup("Mage", "Lightning", 2, ""));
		enters(mw, false, fwd("Shantotto", "Lightning", 8, 9000, "When Shantotto enters the field, deal 1000 damage for each Lightning "
				+ "Character you control to all the Forwards other than Shantotto."));
		assertEquals(List.of(2000), mw.p1ForwardDamage);
		assertEquals(List.of(2000, 0), mw.p2ForwardDamage);
	}

	@Test
	void mumorReadiesDancersByJobAndByName() {
		MainWindow mw = board();
		p2(mw, dealt("Troupe", "Fire", "Forward", 2, 5000, "Dancer", null, ""), fwd("Dancer", "Fire", 2, 5000), fwd("Other", "Fire", 2, 5000),
				fwd("Mumor", "Water", 4, 8000, "At the beginning of the Attack Phase during each of your turns, activate all the Job Dancer and "
						+ "Card Name Dancer you control."));
		for (int i = 0; i < 3; i++) mw.p2ForwardStates.set(i, CardState.DULL);
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
		resolve(mw);
		assertEquals(List.of(CardState.ACTIVE, CardState.ACTIVE, CardState.DULL), mw.p2ForwardStates.subList(0, 3));
	}

	@Test
	void aCardInTheBreakZoneIsPutAtTheBottomOfItsOwnersDeck() {
		MainWindow mw = board();
		CardData eiko = backup("Eiko", "Water", 2, "《Dull》, put Eiko into the Break Zone: Choose 1 Summon in your Break Zone. Put it at the bottom of its owner's deck.");
		p2(mw, eiko);
		hold(mw, false, mw.gameState.getP2BreakZone(), fwd("Other", "Fire", 1, 1000), summon("Called"));
		uses(mw, eiko, 0);
		assertEquals(List.of("Eiko", "Other"), p2BreakZone(mw));
		assertEquals("Called", mw.gameState.getP2MainDeck().peekLast().name());

		mw = board();
		hold(mw, false, mw.gameState.getP2BreakZone(), dealt("Clive", "Fire", "Forward", 3, 7000, "Dominant", null, ""), fwd("Other", "Fire", 1, 1000));
		enters(mw, false, fwd("Joshua", "Fire", 1, 3000, "When Joshua enters the field, choose 1 Job Eikon or Job Dominant in your Break Zone. Put it at the bottom of its owner's deck."));
		assertEquals(List.of("Other"), p2BreakZone(mw));
		assertEquals("Clive", mw.gameState.getP2MainDeck().peekLast().name());
	}

	@Test
	void theCpuPicksThreeDifferentElementsForCid() {
		String text = "《Dull》: Choose 3 cards in your Break Zone. Remove them from the game. If there are 3 or more different Elements among them, "
				+ "your opponent discards 1 card. You can only use this ability during your turn and only once per turn.";
		for (boolean third : new boolean[] { true, false }) {
			MainWindow mw = board();
			CardData cid = backup("Cid", "Ice", 2, text);
			p2(mw, cid);
			hold(mw, true, mw.gameState.getP1Hand(), fwd("Held", "Fire", 1, 1000));
			hold(mw, false, mw.gameState.getP2BreakZone(), fwd("Fire A", "Fire", 1, 1000), fwd("Fire B", "Fire", 1, 1000), fwd("Ice", "Ice", 1, 1000),
					fwd("Last", third ? "Wind" : "Fire", 1, 1000));
			assertEquals(third, usesInMain(mw, cid));
			assertEquals(third ? List.of() : List.of("Held"), names(mw.gameState.getP1Hand()));
			assertEquals(third ? 1 : 4, mw.gameState.getP2BreakZone().size(), "held back when it would take nothing");
		}
	}

	@Test
	void theCpuTakesTheActionThatDoesSomething() {
		String lulu = "When Lulu enters the field, select 1 of the 2 following actions.[[br]]\"Search for 1 Card Name Wakka and add it to your hand.\""
				+ "[[br]]\"Play 1 Card Name Wakka of cost 4 or less from your hand onto the field.\"";
		MainWindow mw = board();
		hold(mw, false, mw.gameState.getP2Hand(), fwd("Wakka", "Ice", 4, 5000));
		enters(mw, false, fwd("Lulu", "Fire", 3, 7000, lulu));
		assertEquals(List.of("Lulu", "Wakka"), names(mw.p2ForwardCards), "no Wakka in the deck to search for");

		CardData firion = fwd("Firion", "Wind", 4, 9000, "When Firion attacks, select 1 of the 2 following actions.[[br]]\"Firion gains First Strike until "
				+ "the end of the turn.\"[[br]]\"Choose 1 Character you control. Activate it and Firion.\"");
		mw = board();
		p2(mw, firion, fwd("Ally", "Wind", 2, 5000));
		mw.p2ForwardStates.set(0, CardState.DULL);
		mw.p2ForwardStates.set(1, CardState.DULL);
		attacks(mw, firion);
		assertEquals(List.of(CardState.ACTIVE, CardState.ACTIVE), mw.p2ForwardStates, "with no foe to strike first, both are readied");

		String quina = "When Quina enters the field, select 1 of the 2 following actions.[[br]]\"Choose 1 Monster of cost 2 or less you control. Break it. "
				+ "Draw 1 card.\"[[br]]\"Choose 1 Monster of cost 2 or less opponent controls. Break it.\"";
		mw = board();
		p2(mw, monster("Own", "Fire", 2));
		p1(mw, monster("Theirs", "Fire", 2));
		enters(mw, false, backup("Quina", "Water", 2, quina));
		assertEquals(List.of("Own"), names(mw.p2MonsterCards));
		assertEquals(List.of(), names(mw.p1MonsterCards));
	}

	@Test
	void theCpuSharesCissneisCounters() {
		MainWindow mw = board();
		CardData ally = fwd("Ally", "Wind", 2, 5000), cissnei = fwd("Cissnei", "Wind", 2, 5000,
				"When Cissnei enters the field, choose 1 Forward you control. Place 1 Shuriken Counter on it and Cissnei.");
		p1(mw, fwd("Foe", "Water", 5, 9000));
		p2(mw, ally);
		enters(mw, false, cissnei);
		assertEquals(1, mw.gameState.getCounters(ally, "Shuriken"));
		assertEquals(1, mw.gameState.getCounters(cissnei, "Shuriken"));
	}

	@Test
	void theCpuHalvesPowerInTheFightItWins() {
		CardData steiner = fwd("Steiner", "Water", 4, 8000, "[[s]]Rend Power[[/]] 《S》《Dull》: Choose 1 Forward. Halve its power until the end of the turn "
				+ "(round down to the nearest 1000).");
		MainWindow mw = board();
		p1(mw, fwd("Foe", "Fire", 6, 9000));
		p2(mw, fwd("Ally", "Water", 5, 7000), steiner);
		hold(mw, false, mw.gameState.getP2Hand(), fwd("Steiner", "Water", 1, 1000));
		for (int i = 0; i < 2; i++) mw.p2ForwardPlayedOnTurn.set(i, -1);
		assertFalse(usesInMain(mw, steiner), "nothing to gain by it yet");
		assertTrue(playsAsItBlocks(mw));
		assertEquals(4000, mw.effectiveP1ForwardPower(0));
	}

	@Test
	void theCpuReturnsTheDearestCharacter() {
		for (boolean dearestFirst : new boolean[] { true, false }) {
			MainWindow mw = board();
			CardData dear = fwd("Dear", "Water", 5, 5000);
			if (dearestFirst) p1(mw, dear);
			p1(mw, fwd("A", "Water", 1, 9000), fwd("B", "Water", 2, 9000), fwd("C", "Water", 3, 9000));
			if (!dearestFirst) p1(mw, dear);
			enters(mw, false, fwd("Bismarck", "Wind", 5, 9000, "When Bismarck enters the field, choose 1 Character opponent controls. If your opponent "
					+ "controls 4 or more Characters, return it to its owner's hand."));
			assertEquals(List.of("Dear"), names(mw.gameState.getP1Hand()));
		}
	}

	// =========================================================================================
	// Primed Forwards: one Character, read by the card on top
	// =========================================================================================

	private static CardData clive(String text) { return dealt("Clive", "Fire", "Forward", 3, 7000, "Dominant", "XVI", text); }

	private static CardData ifrit(String text) { return dealt("Ifrit", "Fire", "Forward", 6, 9000, "Eikon", "XVI", text); }

	/** P2's {@code top} is primed onto its {@code base}, already on the field. */
	private static void primes(MainWindow mw, CardData base, CardData top) {
		mw.gameState.getIdentity().put(top, false);
		mw.priming.applyPrimedCard(top, base, 0, false);
		resolve(mw);
	}

	/** {@code isP1} has {@code text} happen, choosing as the CPU would. */
	private static void has(MainWindow mw, boolean isP1, String text) {
		CardData source = fwd("Source", "Fire", 1, 1000);
		mw.gameState.getIdentity().put(source, isP1);
		ActionResolver.parse(text, source).accept(mw.buildGameContext(isP1));
		resolve(mw);
	}

	private static MainWindow primed(CardData base, CardData top) {
		MainWindow mw = board();
		p2(mw, base);
		primes(mw, base, top);
		return mw;
	}

	@Test
	void aPrimedForwardIsReadByTheCardOnTop() {
		MainWindow mw = primed(clive(""), ifrit("Brave[[br]]"));
		assertEquals(9000, mw.effectiveP2ForwardPower(0));
		assertTrue(mw.effectiveP2HasTrait(0, CardData.Trait.BRAVE));
		has(mw, false, "All the Job Eikon Forwards you control gain +1000 power until the end of the turn.");
		assertEquals(10000, mw.effectiveP2ForwardPower(0));
		has(mw, false, "All the Job Dominant Forwards you control gain +1000 power until the end of the turn.");
		assertEquals(10000, mw.effectiveP2ForwardPower(0), "the card beneath is not read");
	}

	@Test
	void theAbilitiesOfTheCardOnTopAreInForceOnceItIsPrimed() {
		MainWindow mw = primed(clive(""), dealt("Titan (XVI)", "Earth", "Forward", 4, 9000, "Eikon", "XVI",
				"During your turn, the Backups opponent controls cannot produce CP."));
		assertTrue(mw.backupCpSuppressed(true));

		mw = primed(clive(""), ifrit("When a Forward enters your opponent's field, draw 1 card."));
		enters(mw, true, fwd("Foe", "Fire", 2, 2000));
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void aPrimedForwardHasBothNamesForTheUniquenessRule() {
		MainWindow mw = primed(clive(""), ifrit(""));
		assertTrue(mw.hasUniquenessClashOnField(fwd("Clive", "Fire", 2, 2000), false));
		assertTrue(mw.hasUniquenessClashOnField(fwd("Ifrit", "Fire", 2, 2000), false));
		assertFalse(mw.hasUniquenessClashOnField(fwd("Jill", "Fire", 2, 2000), false));
	}

	@Test
	void aForwardKeepsWhatItHadAsItIsPrimed() {
		MainWindow mw = board();
		CardData base = clive(""), top = ifrit("");
		p2(mw, base);
		mw.gameState.placeCounters(base, "Test", 2);
		has(mw, false, "Choose 1 Forward you control. It cannot attack this turn.");
		primes(mw, base, top);
		assertEquals(2, mw.gameState.getCounters(top, "Test"));
		assertTrue(mw.barredFromAttacking(top, false));
	}

	@Test
	void aChangedOriginalPowerIsReplacedByThatOfTheCardOnTop() {
		MainWindow mw = board();
		CardData base = clive("");
		p2(mw, base);
		has(mw, false, "Choose 1 Forward you control. Its power becomes 1000 until the end of the turn.");
		assertEquals(1000, mw.effectiveP2ForwardPower(0));
		primes(mw, base, ifrit(""));
		assertEquals(9000, mw.effectiveP2ForwardPower(0));
	}

	@Test
	void aPrimedForwardLeavesOnceAndOnlyTheCardOnTopAnswers() {
		MainWindow mw = primed(clive("When Clive is put from the field into the Break Zone, draw 3 cards."),
				ifrit("When Ifrit is put from the field into the Break Zone, draw 1 card."));
		mw.breakP2Forward(0);
		resolve(mw);
		assertEquals(1, mw.gameState.getP2Hand().size());
		assertEquals(List.of("Clive"), p2BreakZone(mw));
		assertEquals(List.of("Ifrit"), names(mw.gameState.getP2PermanentRfp()));
	}

	@Test
	void theUniquenessRuleTakesBothCardsOfAPrimedForward() {
		MainWindow mw = primed(clive(""), ifrit(""));
		seat(mw, false, clive(""));
		assertEquals(List.of("Clive", "Clive"), p2BreakZone(mw));
		assertEquals(List.of("Ifrit"), names(mw.gameState.getP2PermanentRfp()));
	}

	// =========================================================================================
	// Special abilities
	// =========================================================================================

	/** 12-110L Neo Exdeath "is also Card Name Exdeath in all situations": the names are shared both ways. */
	@Test
	void aSpecialAbilityIsPaidWithACardOfAnyNameItHas() {
		String special = "[[s]]Vacuum Wave[[/]] 《S》: Draw 1 card.", also = "Neo Exdeath is also Card Name Exdeath in all situations.";
		CardData neo = fwd("Neo Exdeath", "Fire", 7, 9000, also + "[[br]]" + special), exdeath = fwd("Exdeath", "Fire", 5, 8000, special);
		assertTrue(canPayWith(neo, fwd("Exdeath", "Fire", 1, 1000)));
		assertTrue(canPayWith(exdeath, fwd("Neo Exdeath", "Fire", 1, 1000, also)));
		assertFalse(canPayWith(neo, fwd("Other", "Fire", 1, 1000)));
	}

	private static boolean canPayWith(CardData user, CardData inHand) {
		MainWindow mw = board();
		p2(mw, user);
		hold(mw, false, mw.gameState.getP2Hand(), inHand);
		ActionAbility special = user.actionAbilities().get(0);
		return mw.canActivateAbility(special, false, CardState.ACTIVE, -1, user, false)
				&& !mw.autoAbilityTriggers.specialCostCandidateIdxs(user, mw.gameState.getP2Hand(), List.of(), false).isEmpty();
	}

	// =========================================================================================
	// Opus 29
	// =========================================================================================

	@Test
	void ramuhDiscardsAJobEikon() {
		MainWindow mw = board();
		hold(mw, false, mw.gameState.getP2Hand(), dealt("Shiva", "Ice", "Forward", 5, 9000, "Eikon", "XVI", ""));
		enters(mw, false, dealt("Ramuh (XVI)", "Lightning", "Forward", 5, 9000, "Eikon", "XVI", "When Ramuh (XVI) enters the field, you may "
				+ "discard 1 Summon or Job Eikon. When you do so, reveal the top 2 cards of your deck. Add all the Lightning cards and Category XVI "
				+ "cards among them to your hand and put the rest of the cards into the Break Zone."));
		assertEquals(List.of("Deck0", "Deck1", "Shiva"), p2BreakZone(mw));
	}

	@Test
	void theCpuDullsAnotherForwardForChocobosHaste() {
		String text = "When Chocobo enters the field, you may dull 1 active Wind Forward you control. When you do so, Chocobo gains Haste until the end of the turn.";
		MainWindow mw = board();
		CardData chocobo = fwd("Chocobo", "Wind", 3, 7000, text);
		enters(mw, false, chocobo);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "not Chocobo itself");

		mw = board();
		p2(mw, fwd("Small", "Wind", 1, 1000), fwd("Big", "Wind", 6, 9000));
		for (int i = 0; i < 2; i++) mw.p2ForwardPlayedOnTurn.set(i, 0);
		enters(mw, false, fwd("Chocobo", "Wind", 3, 7000, text));
		assertEquals(List.of(CardState.DULL, CardState.ACTIVE, CardState.ACTIVE), mw.p2ForwardStates);
		assertTrue(mw.effectiveP2HasTrait(2, CardData.Trait.HASTE));

		mw = board();
		p2(mw, fwd("Big", "Wind", 6, 9000));
		mw.p2ForwardPlayedOnTurn.set(0, 0);
		enters(mw, false, fwd("Chocobo", "Wind", 3, 7000, text));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "the better attacker keeps its attack");
	}

	@Test
	void theCpuPlaysACardForFreeRatherThanDrawOne() {
		String text = "When Cecil enters the field, select 1 of the 2 following actions.[[br]]\"Draw 1 card.\"[[br]]"
				+ "\"Play 1 Character of cost 2 or less from your hand onto the field.\"";
		MainWindow mw = board();
		hold(mw, false, mw.gameState.getP2Hand(), fwd("Small", "Water", 2, 5000));
		enters(mw, false, fwd("Cecil", "Water", 5, 9000, text));
		assertEquals(List.of("Cecil", "Small"), names(mw.p2ForwardCards));

		mw = board();
		hold(mw, false, mw.gameState.getP2Hand(), fwd("Dear", "Water", 3, 5000));
		enters(mw, false, fwd("Cecil", "Water", 5, 9000, text));
		assertEquals(2, mw.gameState.getP2Hand().size(), "nothing it may play, so it draws");
	}

	@Test
	void theCpuHasWindDrakeRemoveTheCardItWantsBack() {
		MainWindow mw = board();
		hold(mw, false, mw.gameState.getP2BreakZone(), fwd("Small", "Wind", 1, 1000), fwd("Big", "Wind", 6, 9000));
		enters(mw, false, fwd("Wind Drake", "Wind", 5, 8000, "When Wind Drake enters the field, choose 1 Character in your Break Zone. Remove it from the game."
				+ "[[br]]When Wind Drake leaves the field, add the card removed by Wind Drake's ability to your hand."));
		assertEquals(List.of("Small"), p2BreakZone(mw));
		mw.breakP2Forward(0);
		resolve(mw);
		assertEquals(List.of("Big"), p2Hand(mw));
	}

	@Test
	void theCpuDoesNotGiveUpABackupForBrave() {
		MainWindow mw = board();
		CardData geomancer = backup("Geomancer", "Earth", 2, "《Dull》, put Geomancer into the Break Zone: Choose 1 Forward. It gains Brave until the end of the turn. "
				+ "You can only use this ability during your turn.");
		p2(mw, fwd("Ally", "Earth", 3, 7000), geomancer);
		mw.p2ForwardPlayedOnTurn.set(0, 0);
		assertFalse(usesInMain(mw, geomancer));
	}

	// =========================================================================================
	// Opus 28
	// =========================================================================================

	@Test
	void aCardPlayedAtTheEndOfTheTurnEntersByTheAbilityThatPlaysIt() throws Exception {
		MainWindow mw = board();
		p1(mw, fwd("Foe", "Water", 5, 9000));
		CardData kain = fwd("Kain", "Lightning", 4, 8000, "When Kain enters the field by Summons or abilities, choose 1 Forward opponent controls. Break it."
				+ "[[br]]《Lightning》: Remove Kain from the game. Play Kain onto the field at the end of the turn.");
		p2(mw, kain);
		uses(mw, kain, 0);
		assertEquals(List.of(), mw.p2ForwardCards);
		mw.fireEndOfTurnEffects(false);
		// What entering triggers waits for the card to finish sliding in.
		for (int i = 0; i < 100 && !mw.p1ForwardCards.isEmpty(); i++) {
			Thread.sleep(20);
			javax.swing.SwingUtilities.invokeAndWait(() -> resolve(mw));
		}
		assertEquals(List.of("Kain"), names(mw.p2ForwardCards));
		assertEquals(List.of(), mw.p1ForwardCards);
	}

	@Test
	void ardynDoublesWhatHisTollDealsEitherPlayer() {
		for (int taken : new int[] { 2, 3 }) {
			MainWindow mw = board();
			hold(mw, false, mw.gameState.getP2DamageZone(), many(taken));
			p2(mw, fwd("Ardyn", "Fire", 4, 9000, "At the beginning of Main Phase 1 during each player's turn, if that player doesn't put 1 Character they control "
					+ "into the Break Zone, Ardyn deals that player 1 point of damage.[[br]]Damage 3 -- If Ardyn deals damage to a player, double the damage instead."));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfMainPhase1EachTurn();
			resolve(mw);
			assertEquals(taken == 3 ? 5 : 3, mw.gameState.getP2DamageZone().size());
		}
	}

	@Test
	void theCpuDoesNotPayForABreakThatCouldOnlyTakeItsOwn() {
		String text = "When Lightning enters the field or attacks, you may discard 1 card. When you do so, choose 1 Forward. Break it. "
				+ "If the discarded card is a Card Name Lightning, also draw 1 card.";
		MainWindow mw = board();
		hold(mw, false, mw.gameState.getP2Hand(), fwd("Lightning", "Lightning", 1, 1000));
		enters(mw, false, fwd("Lightning", "Lightning", 6, 9000, text));
		assertEquals(List.of("Lightning"), names(mw.p2ForwardCards));
		assertEquals(1, mw.gameState.getP2Hand().size());

		mw = board();
		p1(mw, fwd("Foe", "Water", 5, 9000));
		hold(mw, false, mw.gameState.getP2Hand(), fwd("Small", "Lightning", 1, 1000));
		enters(mw, false, fwd("Lightning", "Lightning", 6, 9000, text));
		assertEquals(List.of(), mw.p1ForwardCards);
	}

	@Test
	void theCpuShieldsAnotherForwardBesideRydia() {
		MainWindow mw = board();
		CardData ally = dealt("Ally", "Earth", "Forward", 2, 5000, null, "IV", ""), rydia = dealt("Rydia", "Earth", "Forward", 5, 5000, null, "IV",
				"《0》: Choose 1 Category IV Forward you control. Rydia and it gain \"This Forward cannot be chosen by your opponent's Summons or abilities.\" "
				+ "until the end of your opponent's turn. You can only use this ability during your turn and only once per turn.");
		p2(mw, ally, rydia);
		uses(mw, rydia, 0);
		assertTrue(mw.cannotBeChosenByAbilitiesUntilNextTurn.contains(rydia));
		assertTrue(mw.cannotBeChosenByAbilitiesUntilNextTurn.contains(ally));
	}

	@Test
	void theCpuDiscardsToYangOnlyForWhatHisDamageBreaks() {
		String text = "When Yang enters the field, you may discard any number of cards. When you do so, choose up to the same number of Forwards opponent "
				+ "controls as the discarded cards. Deal them 9000 damage.";
		MainWindow mw = board();
		p1(mw, fwd("Wall", "Water", 7, 10000), fwd("Foe", "Water", 5, 9000));
		hold(mw, false, mw.gameState.getP2Hand(), many(3));
		enters(mw, false, fwd("Yang", "Earth", 3, 9000, text));
		assertEquals(2, mw.gameState.getP2Hand().size());
		assertEquals(List.of("Wall"), names(mw.p1ForwardCards));
	}

	private static CardData[] many(int n) {
		CardData[] cards = new CardData[n];
		for (int i = 0; i < n; i++) cards[i] = fwd("Card" + i, "Fire", 1, 1000);
		return cards;
	}
}
