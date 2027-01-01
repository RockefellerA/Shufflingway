package shufflingway;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Supplier;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.net.ChoiceKind;

/**
 * Cards of Opus 19 to 30, each ability on a board of its own. The card under test is P2's, whose choices
 * the CPU makes, and prints what the real one does; the texts are the cards' own.
 */
class LateOpusBehaviorTest {

	// =========================================================================================
	// Boards
	// =========================================================================================

	private static CardData dealt(String name, String element, String type, int cost, int power, String job, String category, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, power, type, false, 0, text.contains("[[ex]]"), text, false, job, category, null));
	}

	private static CardData fwd(String name, String element, int cost, int power) { return dealt(name, element, "Forward", cost, power, null, null, ""); }

	private static CardData fwd(String name, String element, int cost, int power, String text) { return dealt(name, element, "Forward", cost, power, null, null, text); }

	private static CardData backup(String name, String element, int cost, String text) { return dealt(name, element, "Backup", cost, 0, null, null, text); }

	private static CardData monster(String name, String element, int cost) { return dealt(name, element, "Monster", cost, 0, null, null, ""); }

	private static CardData summon(String name) { return dealt(name, "Water", "Summon", 1, 0, null, null, "Draw 1 card."); }

	/** P2's Main Phase 1, both hands empty and eight cards in each deck. */
	private static MainWindow board() { return board(new MainWindow()); }

	private static MainWindow board(MainWindow mw) {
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

	private static CardData foe(int cost, int power) { return fwd("Foe" + cost, "Water", cost, power); }

	private static void p2BreakZoneHolds(MainWindow mw, CardData... cards) { hold(mw, false, mw.gameState.getP2BreakZone(), cards); }

	private static void p2HandHolds(MainWindow mw, CardData... cards) { hold(mw, false, mw.gameState.getP2Hand(), cards); }

	private static void p1HandHolds(MainWindow mw, CardData... cards) { hold(mw, true, mw.gameState.getP1Hand(), cards); }

	/** P2's deck is these cards, the first on top. */
	private static void p2DeckIs(MainWindow mw, CardData... cards) {
		mw.gameState.getP2MainDeck().clear();
		hold(mw, false, mw.gameState.getP2MainDeck(), cards);
	}

	private static void p2TookDamage(MainWindow mw, int points) { hold(mw, false, mw.gameState.getP2DamageZone(), many(points)); }

	private static void payers(MainWindow mw, String element, int n) { for (int i = 0; i < n; i++) p2(mw, backup("Payer" + element + i, element, 1, "")); }

	/** P2's Forwards have been there since their last turn, but for any called New. */
	private static void ready(MainWindow mw) {
		for (int i = 0; i < mw.p2ForwardCards.size(); i++) if (!mw.p2ForwardCards.get(i).name().equals("New")) mw.p2ForwardPlayedOnTurn.set(i, -1);
	}

	private static void toPhase(MainWindow mw, GameState.Player player, GameState.GamePhase phase) {
		while (mw.gameState.getCurrentPlayer() != player || mw.gameState.getCurrentPhase() != phase) mw.gameState.advancePhase();
	}

	private static ForwardTarget slot(boolean isP1, int i) { return new ForwardTarget(isP1, i, ForwardTarget.CardZone.FORWARD); }

	/** {@code act} as an effect of a card of that side's. */
	private static void effect(MainWindow mw, boolean isP1, Consumer<GameContext> act) {
		mw.currentAbilitySource = fwd("Source", "Fire", 1, 1000);
		mw.currentAbilitySourceIsP1 = isP1;
		act.accept(mw.buildGameContext(isP1));
		mw.currentAbilitySource = null;
		resolve(mw);
	}

	private static void runs(MainWindow mw, boolean isP1, String text) { effect(mw, isP1, ActionResolver.parse(text, fwd("Source", "Fire", 1, 1000))); }

	private static boolean usable(MainWindow mw, CardData c, int i) { return mw.canActivateAbility(c.actionAbilities().get(i), false, CardState.ACTIVE, 0, c, false); }

	/** {@code c} on P2's field, a copy of it in hand if it prints a special, {@code cp} Backups to pay with, and what {@code rest} adds. */
	private static MainWindow boardWith(CardData c, String element, int cp, Consumer<MainWindow> rest) {
		MainWindow mw = board();
		p2(mw, c);
		payers(mw, element, cp);
		if (c.actionAbilities().stream().anyMatch(ActionAbility::isSpecial)) p2HandHolds(mw, fwd(c.name(), "Fire", 1, 1000));
		rest.accept(mw);
		ready(mw);
		return mw;
	}

	/** In its Main Phase 1 the CPU leaves the card's abilities alone on that board. */
	private static void holds(CardData c, String element, int cp, Consumer<MainWindow> idle) {
		MainWindow mw = boardWith(c, element, cp, idle);
		assertFalse(usesInMain(mw, c), () -> c.name() + " has nothing to do\n" + mw.gameLogText());
	}

	/** In its Main Phase 1 the CPU uses one on that board. */
	private static MainWindow acts(CardData c, String element, int cp, Consumer<MainWindow> useful) {
		MainWindow mw = boardWith(c, element, cp, useful);
		assertTrue(usesInMain(mw, c), () -> c.name() + " has something to do\n" + mw.gameLogText());
		return mw;
	}

	/** Both: held on the one board and used on the other. */
	private static void weighs(Supplier<CardData> card, String element, int cp, Consumer<MainWindow> idle, Consumer<MainWindow> useful) {
		holds(card.get(), element, cp, idle);
		acts(card.get(), element, cp, useful);
	}

	/** P2's Forward 0 attacks, P1's Forward 0 blocks, and the battle is fought once the CPU has played what it will. */
	private static MainWindow fightsAsItAttacks(MainWindow mw) {
		ready(mw);
		toPhase(mw, GameState.Player.P2, GameState.GamePhase.ATTACK);
		mw.attackSubStep = 2;
		CardData mine = mw.p2ForwardCards.get(0), theirs = mw.p1ForwardCards.get(0);
		mw.p2DeclaredAttackers.add(mine);
		mw.p1BlockingIdx = 0;
		mw.p1DeclaredBlocker = theirs;
		for (int i = 0; i < 5 && new ComputerPlayer(mw).playInWindow(PriorityWindow.BLOCK_DECLARED, null); i++) resolve(mw);
		if (mw.p1ForwardCards.contains(theirs) && mw.p2ForwardCards.contains(mine)) mw.resolveCombat(mine, false, 0, theirs, true, 0);
		resolve(mw);
		return mw;
	}

	/** P2 may answer {@code text}, cast by P1 as a Summon or used by a Backup of theirs, before it resolves on {@code at}. */
	private static void faces(MainWindow mw, boolean summon, String text, ForwardTarget at) {
		toPhase(mw, GameState.Player.P1, GameState.GamePhase.MAIN_1);
		CardData source = summon ? dealt("Bolt", "Fire", "Summon", 2, 0, null, null, text) : backup("Caster", "Fire", 2, "《0》: " + text);
		if (summon) mw.gameState.getIdentity().put(source, true); else p1(mw, source);
		StackEntry entry = summon ? new StackEntry(source, null, null, true, 0, false, List.of(at), false, false, 0, 0)
				: new StackEntry(source, source.actionAbilities().get(0), true, 0, List.of(at));
		mw.gameState.pushStack(entry);
		mw.opponent = new ComputerPlayer(mw);
		for (int i = 0; i < 6 && mw.gameState.getStack().contains(entry) && mw.cpuRespondsTo(entry); i++)
			while (mw.gameState.getStack().contains(entry) && mw.gameState.peekStack() != entry) mw.resolveTopOfStack();
		resolve(mw);
	}

	private static boolean usesFromBreakZone(MainWindow mw) {
		boolean[] none = new boolean[1];
		new ComputerPlayer(mw).tryP2BzActionAbilities(() -> none[0] = true, () -> {});
		resolve(mw);
		return !none[0];
	}

	private static List<String> p1Field(MainWindow mw) { return names(mw.p1ForwardCards); }

	private static List<String> p2Field(MainWindow mw) { return names(mw.p2ForwardCards); }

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

	/** 3-004H Garland, judged by the damage of the most X the CPU can pay. */
	@Test
	void theCpuCountsItsBackupsForGarlandsX() {
		Supplier<CardData> garland = () -> fwd("Garland", "Fire", 4, 8000, "[[s]]Soul of Chaos[[/]] 《S》《X》《Dull》: Choose 1 Forward. Deal it 6000 damage and "
				+ "1000 more damage for each CP paid as X.");
		weighs(garland, "Fire", 2, mw -> p1(mw, foe(5, 9000)), mw -> p1(mw, foe(5, 8000)));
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
	void theCpuPlaysEitherKindOfCardKrileOffers() {
		Supplier<CardData> krile = () -> dealt("Krile", "Earth", "Backup", 2, 0, "Dawn Warrior", "V", "《Earth》《Dull》, put Krile into the Break Zone: "
				+ "Play 1 Card Name Galuf of cost 6 or less or 1 Earth Forward of cost 4 or less from your hand onto the field. You can only use this ability during your turn.");
		weighs(krile, "Earth", 4, mw -> {}, mw -> p2HandHolds(mw, fwd("Galuf", "Earth", 6, 9000)));
		weighs(krile, "Earth", 4, mw -> p2HandHolds(mw, fwd("Dear", "Earth", 6, 9000)), mw -> p2HandHolds(mw, fwd("Good", "Earth", 4, 8000)));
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

	@Test
	void theCpuPlaysOutOfItsHandOnlyWhatIsWorthTheCost() {
		String sibyl = "《Dull》, put Star Sibyl into the Break Zone: Play 1 Forward of cost 6 or less from your hand onto the field. You can only use this ability during your turn.";
		for (int cost : new int[] { 0, 3, 6 }) {
			MainWindow mw = board();
			CardData c = backup("Star Sibyl", "Fire", 3, sibyl);
			p2(mw, c);
			if (cost > 0) hold(mw, false, mw.gameState.getP2Hand(), fwd("Held", "Water", cost, 7000));
			assertEquals(cost == 6, usesInMain(mw, c));
			assertEquals(cost == 6 ? List.of("Held") : List.of(), names(mw.p2ForwardCards));
			assertEquals(cost == 6 ? List.of("Star Sibyl") : List.of(), p2BreakZone(mw));
		}
	}

	@Test
	void theCpuDoesNotPlayACardItsFieldHasNoRoomForOrPayWithIt() {
		String fran = "《Lightning》《Lightning》: Play 1 Card Name Balthier from your hand onto the field.";
		for (boolean onField : new boolean[] { false, true }) {
			MainWindow mw = board();
			CardData c = fwd("Fran", "Lightning", 3, 5000, fran);
			p2(mw, c, backup("A", "Lightning", 1, ""), backup("B", "Lightning", 1, ""));
			if (onField) p2(mw, fwd("Balthier", "Lightning", 5, 9000));
			hold(mw, false, mw.gameState.getP2Hand(), fwd("Balthier", "Lightning", 5, 9000));
			assertEquals(!onField, usesInMain(mw, c));
		}
		MainWindow mw = board();
		CardData c = fwd("Fran", "Lightning", 3, 5000, fran);
		p2(mw, c);
		hold(mw, false, mw.gameState.getP2Hand(), fwd("Balthier", "Lightning", 5, 9000));
		assertFalse(usesInMain(mw, c));
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void theCpuPaysForACountedBreakOnlyWithACardInItsReach() {
		String text = "《Lightning》《Dull》: Choose 1 Forward opponent controls. If its cost is equal to or less than the number of Category MBM Characters you control, break it and Gurdy.";
		for (int cost : new int[] { 1, 2 }) {
			MainWindow mw = board();
			CardData gurdy = dealt("Gurdy", "Lightning", "Backup", 3, 0, null, "MBM", text);
			p2(mw, gurdy, backup("Payer", "Lightning", 1, ""));
			p1(mw, fwd("Foe", "Water", cost, 7000));
			assertEquals(cost == 1, usesInMain(mw, gurdy));
			assertEquals(cost == 1 ? List.of() : List.of("Foe"), names(mw.p1ForwardCards));
		}
	}

	@Test
	void aForwardStepsOutOfTheGameToSaveItself() {
		String text = "When Kain enters the field by Summons or abilities, choose 1 Forward opponent controls. Break it.[[br]]"
				+ "Jump 《S》: Remove Kain from the game. Play Kain onto the field at the end of the turn.";
		for (int foe : new int[] { 9000, 7000 }) {
			MainWindow mw = board();
			p2(mw, fwd("Kain", "Lightning", 4, 8000, text));
			p1(mw, fwd("Foe", "Water", 5, foe));
			hold(mw, false, mw.gameState.getP2Hand(), fwd("Kain", "Lightning", 4, 8000, text));
			assertEquals(foe == 9000, playsAsItBlocks(mw));
			assertEquals(foe == 9000 ? List.of() : List.of("Kain"), names(mw.p2ForwardCards));
			if (foe != 9000) continue;
			mw.fireEndOfTurnEffects(false);
			resolve(mw);
			assertEquals(List.of("Kain"), names(mw.p2ForwardCards));
		}
	}

	@Test
	void theCpuStepsAnotherCardOutOnlyForWhatItDoesComingBack() {
		String kytes = "Remove Kytes from the game: Choose 1 Job Sky Pirate you control. Remove it from the game. Play it onto the field at the end of the turn.";
		for (boolean does : new boolean[] { false, true }) {
			MainWindow mw = board();
			CardData c = fwd("Kytes", "Wind", 2, 5000, kytes);
			p2(mw, c, dealt("Pirate", "Wind", "Forward", 4, 8000, "Sky Pirate", null, does ? "When Pirate enters the field, draw 1 card." : ""));
			assertEquals(does, usesInMain(mw, c));
		}
	}

	@Test
	void theCpuKeepsLayleFromBlockingOnlyAheadOfAnAttack() {
		String text = "《1》: Layle gains \"Layle cannot block.\" until the end of the turn. Each player can use this ability.";
		MainWindow mw = board();
		CardData own = fwd("Layle", "Earth", 3, 7000, text), theirs = fwd("Layle", "Earth", 3, 7000, text);
		p2(mw, own, backup("Payer", "Earth", 1, ""));
		assertFalse(usesInMain(mw, own));

		mw = board();
		p1(mw, theirs);
		assertTrue(new ComputerPlayer(mw).sharedUseBuysNothing(theirs.actionAbilities().get(0), theirs), "with nobody to attack");
		p2(mw, fwd("Attacker", "Fire", 5, 9000));
		mw.p2ForwardPlayedOnTurn.set(0, -1);
		assertFalse(new ComputerPlayer(mw).sharedUseBuysNothing(theirs.actionAbilities().get(0), theirs));
		mw.p1CannotBlock.add(theirs);
		assertTrue(new ComputerPlayer(mw).sharedUseBuysNothing(theirs.actionAbilities().get(0), theirs), "barred already");
	}

	@Test
	void theCpuWakesItsWholeFieldToBlockWithItAndNotWhenNothingIsDull() {
		String haste = "Hastemarch 《S》《Wind》《Wind》《Dull》: Activate all the Characters you control. You can only use this ability during your opponent's turn and only once per turn.";
		for (int power : new int[] { 9000, 2000 }) {
			MainWindow mw = board();
			p1(mw, fwd("Foe", "Water", 5, 8000));
			p2(mw, fwd("Blocker", "Wind", 5, power), backup("Edward", "Wind", 3, haste), backup("A", "Wind", 1, ""), backup("B", "Wind", 1, ""));
			hold(mw, false, mw.gameState.getP2Hand(), backup("Edward", "Wind", 3, haste));
			mw.p2ForwardStates.set(0, CardState.DULL);
			while (mw.gameState.getCurrentPlayer() != GameState.Player.P1 || mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK) mw.gameState.advancePhase();
			mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(0));
			assertEquals(power == 9000, new ComputerPlayer(mw).playInWindow(PriorityWindow.ATTACK_DECLARED, null));
			resolve(mw);
			assertEquals(power == 9000 ? CardState.ACTIVE : CardState.DULL, mw.p2ForwardStates.get(0));
		}

		String oracle = "《Wind》《Wind》《Dull》, put Oracle into the Break Zone: Activate all Characters you control.";
		for (boolean dull : new boolean[] { false, true }) {
			MainWindow mw = board();
			CardData c = backup("Oracle", "Wind", 2, oracle);
			p2(mw, fwd("Mate", "Wind", 5, 9000), c, backup("A", "Wind", 1, ""), backup("B", "Wind", 1, ""));
			if (dull) mw.p2ForwardStates.set(0, CardState.DULL);
			assertEquals(dull, usesInMain(mw, c));
		}
	}

	// =========================================================================================
	// Opus 27
	// =========================================================================================

	@Test
	void fujinRaisesTheTwoForwardsSheNames() {
		MainWindow mw = board();
		p2(mw, dealt("Fujin", "Lightning", "Backup", 2, 0, "Disciplinary Committee Member", "VIII", "The Card Name Seifer Forward and Card Name Raijin Forward you control gain +1000 power."), fwd("Seifer", "Fire", 4, 8000), fwd("Raijin", "Fire", 4, 8000), fwd("Other", "Fire", 4, 8000));
		assertEquals(List.of(9000, 9000, 8000), List.of(mw.effectiveP2ForwardPower(0), mw.effectiveP2ForwardPower(1), mw.effectiveP2ForwardPower(2)));
	}

	@Test
	void sphenesBreakZoneSurvivesASweepOfItAndOneThatTakesHerAsWell() {
		for (String sweep : List.of("Remove all the cards in your opponent's Break Zone from the game.",
				"Name 1 card type. Remove all the cards of named card type in your opponent's Break Zone from the game.",
				"Remove all the Characters in each player's Break Zone from the game.")) {
			MainWindow mw = board();
			p1(mw, dealt("Sphene", "Lightning", "Forward", 3, 7000, "Queen", "XIV", "All cards in your Break Zone cannot be removed from the game by your opponent's Summons or abilities.[[br]]《0》: Choose 1 Forward other than Card Name "
				+ "Sphene put in your Break Zone from the field during this turn. Add it to your hand. You can only use this ability during your turn and only once per "
				+ "turn."));
			hold(mw, true, mw.gameState.getP1BreakZone(), fwd("Kept", "Fire", 1, 1000));
			runs(mw, false, sweep);
			assertEquals(List.of("Kept"), names(mw.gameState.getP1BreakZone()), sweep);
		}

		MainWindow mw = board();
		p1(mw, dealt("Sphene", "Lightning", "Forward", 3, 7000, "Queen", "XIV", "All cards in your Break Zone cannot be removed from the game by your opponent's Summons or abilities.[[br]]《0》: Choose 1 Forward other than Card Name "
				+ "Sphene put in your Break Zone from the field during this turn. Add it to your hand. You can only use this ability during your turn and only once per "
				+ "turn."));
		hold(mw, true, mw.gameState.getP1BreakZone(), fwd("Kept", "Fire", 1, 1000));
		p2DeckIs(mw, fwd("A", "Fire/Ice", 1, 1000), fwd("B", "Wind/Earth", 1, 1000), fwd("C", "Lightning/Water", 1, 1000), fwd("D", "Light", 1, 1000),
				fwd("E", "Dark", 1, 1000), fwd("F", "Fire", 1, 1000), fwd("G", "Fire", 1, 1000), fwd("H", "Fire", 1, 1000));
		entersFromHand(mw, dealt("G'raha Tia", "Wind", "Forward", 5, 8000, "All-Rounder", "XIV", "When G'raha Tia enters the field from your hand, reveal the top 5 cards of your deck. Return them to the bottom of your deck in any order. If there "
				+ "were 3 or more different Elements among the revealed cards, draw 2 cards. If there were 5 or more, also during this turn, the cost required to cast "
				+ "your next card is reduced by 4. If there were 8 or more, also remove all the Characters opponent controls and all cards in your opponent's Break Zone "
				+ "from the game."));
		assertEquals(List.of(), p1Field(mw));
		assertEquals(List.of("Kept"), names(mw.gameState.getP1BreakZone()), "removed in the same sentence as she is");
	}

	@Test
	void theCpuGivesNoCardOfOpus27UpForNothing() {
		weighs(() -> dealt("Kylma", "Lightning", "Backup", 2, 0, "Kingdom of Elmont Soldier", "FFBE", "《Lightning》《Dull》, put Kylma into the Break Zone: Choose 1 Forward. Break it. Remove the top 2 cards of your deck from the game for each CP required "
				+ "to cast the chosen Forward."), "Lightning", 1,
				mw -> p1(mw, foe(4, 7000)),
				mw -> { p1(mw, foe(4, 7000)); p2DeckIs(mw, many(30)); });
		weighs(() -> dealt("Onion Knight", "Wind/Lightning", "Forward", 6, 8000, "Ninja", "DFF", "When Onion Knight leaves the field, you may play 1 Category DFF Forward of cost 4 or less from your hand onto the field dull.[[br]]Put Onion Knight "
				+ "into the Break Zone: Choose 1 Forward of cost 4 or less. Break it."), "Wind", 0,
				mw -> { p1(mw, foe(1, 1000)); p2HandHolds(mw, fwd("Held", "Fire", 1, 1000)); },
				mw -> { p1(mw, foe(4, 9000)); p2HandHolds(mw, dealt("Comes", "Fire", "Forward", 4, 8000, null, "DFF", "")); });
		weighs(() -> dealt("Reaper", "Ice", "Backup", 2, 0, "Standard Unit", "XIV", "When Reaper enters the field, choose 1 Forward opponent controls. Deal it damage equal to half of its power (round up to the nearest "
				+ "1000).[[br]]《Ice》《Dull》, put Reaper into the Break Zone: Choose 1 Forward opponent controls. Deal it damage equal to half of its power (round up to "
				+ "the nearest 1000)."), "Ice", 1,
				mw -> p1(mw, foe(6, 7000)),
				mw -> { p1(mw, foe(6, 7000)); mw.p1ForwardDamage.set(0, 3000); });
		weighs(() -> dealt("Malboro", "Earth", "Monster", 3, 0, "Malboro", "Special", "When Malboro enters the field, choose 1 Forward. It gains \"This Forward cannot block.\" until the end of the turn.[[br]]《Earth》《Dull》, put Malboro "
				+ "into the Break Zone: Choose 1 Forward. Deal it 3000 damage for each different Element among Characters you control."), "Earth", 1, mw -> p1(mw, foe(6, 9000)), mw -> p1(mw, foe(6, 3000)));
		weighs(() -> dealt("Dragoon", "Lightning", "Backup", 2, 0, "Standard Unit", "XIV", "《Dull》, put Dragoon into the Break Zone: Reveal the top 2 cards of your deck. Add 1 Job Dragoon or Card Name Dragoon among them to your hand and "
				+ "return the other cards to the bottom of your deck in any order."), "Fire", 0,
				mw -> {},
				mw -> p2DeckIs(mw, dealt("Wanted", "Fire", "Forward", 1, 1000, "Dragoon", null, ""), foe(1, 1000), foe(1, 1000), foe(1, 1000)));
		weighs(() -> dealt("Adelheid", "Water", "Backup", 3, 0, "Scholar", "XI", "《Water》《Dull》, put Adelheid into the Break Zone: Choose up to 2 Forwards in your Break Zone. Add them to your hand."), "Water", 1,
				mw -> p2BreakZoneHolds(mw, monster("M", "Fire", 1)),
				mw -> p2BreakZoneHolds(mw, fwd("A", "Fire", 5, 9000), fwd("B", "Fire", 4, 8000)));
		weighs(() -> dealt("Luneth", "Fire", "Forward", 4, 5000, "Warrior of Light", "III", "When Luneth enters the field, reveal the top card of your deck. If it is a Character of cost 3 or less, play it onto the field.[[br]][[s]]Minuet[[/]] "
				+ "《S》《Fire》: All the Forwards of cost 3 or less you control gain Haste until the end of the turn."), "Fire", 1,
				mw -> { p1(mw, foe(4, 7000)); p2(mw, fwd("There", "Fire", 3, 7000)); },
				mw -> { p1(mw, foe(4, 7000)); p2(mw, fwd("New", "Fire", 3, 9000)); });
		holds(dealt("Gladiolus", "Earth", "Forward", 3, 7000, "Retainer", "XV", "[[s]]Royal Guard[[/]] 《S》: Until the end of the turn, all the Category XV Forwards you control gain +5000 power and Brave."), "Earth", 0, mw -> {});
		weighs(() -> dealt("Koana", "Lightning", "Forward", 5, 7000, "Prince", "XIV", "《1》《Dull》: Choose 1 Forward. Dull it."), "Fire", 1, mw -> p1(mw, foe(6, 9000)), mw -> { p1(mw, foe(6, 9000)); p2(mw, fwd("Mate", "Fire", 4, 8000)); });
	}

	@Test
	void theCpuPaysToEmptyABreakZoneOnlyWithSomethingInIt() {
		for (boolean empty : new boolean[] { true, false }) {
			MainWindow mw = board();
			payers(mw, "Fire", 1);
			if (!empty) hold(mw, true, mw.gameState.getP1BreakZone(), foe(5, 9000));
			enters(mw, false, dealt("Terra", "Lightning/Fire", "Forward", 5, 7000, "Magitek Knight", "DFF", "When Terra enters the field, you may pay 《Fire》. When you do so, remove all the cards in your opponent's Break Zone from the game."));
			assertEquals(empty ? CardState.ACTIVE : CardState.DULL, mw.p2BackupStates[0]);
		}
	}

	@Test
	void theCpuPutsTheCardSchultzTakesOnTop() {
		MainWindow mw = board();
		p2DeckIs(mw, fwd("A", "Fire", 1, 1000), fwd("B", "Fire", 1, 1000), fwd("Wanted", "Water", 1, 1000), fwd("C", "Fire", 1, 1000));
		enters(mw, false, dealt("Schultz", "Water", "Backup", 4, 0, "Military Advisor", "XI", "[[ex]]EX BURST[[/]] When Schultz enters the field, look at the top 3 cards of your deck. Return these to the top and/or bottom of your deck in any "
				+ "order. Then, reveal the top card of your deck. If it is a Water card, add it to your hand."));
		assertEquals(List.of("Wanted"), p2Hand(mw));
	}

	@Test
	void theCpuBreaksAnAttackerWithCecilsBargainForAsLittleAsItTakes() {
		MainWindow mw = board();
		p2(mw, dealt("Cecil", "Light", "Forward", 4, 9000, "Dark Knight/Paladin", "IV", "《0》: Choose 1 Forward other than Cecil. Until the end of the turn, Cecil and the chosen Forward lose power of any value less than Cecil's power. "
				+ "(Units must be 1000.) You can only use this ability during your opponent's turn and only once per turn.[[br]]Discard 1 Light card: Cecil gains +10000 "
				+ "power until the end of the turn."));
		p1(mw, foe(4, 5000));
		ready(mw);
		toPhase(mw, GameState.Player.P1, GameState.GamePhase.ATTACK);
		assertTrue(new ComputerPlayer(mw).playInWindow(PriorityWindow.MAIN_2_END, null));
		resolve(mw);
		assertEquals(List.of(), p1Field(mw));
		assertEquals(4000, mw.effectiveP2ForwardPower(0));
	}

	// =========================================================================================
	// Opus 26
	// =========================================================================================

	@Test
	void miniFighterFreezesForAnIceCard() {
		for (String element : List.of("Ice", "Fire")) {
			MainWindow mw = board();
			CardData c = dealt("Mini Fighter", "Lightning", "Backup", 2, 0, "Standard Unit", "FFTS", "《Dull》, discard 1 card: Choose 1 Forward. Dull it. If the discarded card is of Ice Element, also Freeze it.");
			p2(mw, c);
			p1(mw, foe(5, 9000));
			p2HandHolds(mw, fwd("Discarded", element, 1, 1000));
			uses(mw, c, 0);
			assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));
			assertEquals(element.equals("Ice"), mw.fieldSlotFrozenAt(slot(true, 0)), element);
		}
	}

	@Test
	void aDiscardOfThisTurnIsNoReasonNextTurn() {
		MainWindow mw = board();
		CardData c = dealt("Mustadio", "Ice", "Forward", 3, 7000, "Machinist", "FFBE", "Back Attack[[br]]During this turn, if your opponent has discarded a card from their hand due to your Summons or abilities, the cost required to cast "
				+ "Mustadio is reduced by 3.[[br]]When Mustadio enters the field, choose 1 Character. Dull it.[[br]]When Mustadio is put from the field into the Break "
				+ "Zone, gain 《C》.");
		mw.gameState.getIdentity().put(c, false);
		p1HandHolds(mw, foe(1, 1000));
		assertEquals(3, mw.castCostFor(c, false));
		runs(mw, false, "Your opponent discards 1 card.");
		assertEquals(0, mw.castCostFor(c, false));
		mw.turnPhases().runEndPhase(false, () -> { });
		mw.turnPhases().runP1TurnStart();
		assertEquals(3, mw.castCostFor(c, false));
	}

	@Test
	void aMonsterLeavesTheFieldAsTheForwardItWas() {
		MainWindow mw = board();
		p2(mw, dealt("Blue Mage", "Water", "Forward", 4, 8000, "Standard Unit", "XI", "When Blue Mage enters the field, you may play 1 Monster of cost 2 or less from your hand onto the field.[[br]]When a Monster that is also a Forward "
				+ "you control is put from the field into the Break Zone, draw 1 card. This effect will trigger only during your turn and only once per turn."), dealt("Mandragora", "Earth", "Monster", 2, 7000, "Mandragora", "XI", "During your turn, Mandragora also becomes a Forward with 7000 power, \"When Mandragora deals damage to a Forward, break it.\" and \"When Mandragora "
				+ "deals damage to your opponent, put Mandragora into the Break Zone. When you do so, choose 1 card in your Break Zone. Add it to your hand.\""));
		effect(mw, false, ctx -> ctx.breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER)));
		assertEquals(1, mw.gameState.getP2Hand().size(), "Blue Mage draws for it");

		mw = board();
		p2(mw, dealt("Blue Mage", "Water", "Forward", 4, 8000, "Standard Unit", "XI", "When Blue Mage enters the field, you may play 1 Monster of cost 2 or less from your hand onto the field.[[br]]When a Monster that is also a Forward "
				+ "you control is put from the field into the Break Zone, draw 1 card. This effect will trigger only during your turn and only once per turn."), monster("Only a Monster", "Fire", 1));
		effect(mw, false, ctx -> ctx.breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER)));
		assertEquals(0, mw.gameState.getP2Hand().size());

		mw = board();
		p2(mw, dealt("Cecil", "Fire", "Forward", 4, 8000, "Paladin", "IV", "When Cecil enters the field, if you have a Card Name Cecil with Job Dark Knight in your Break Zone, draw 1 card.[[br]]When a Forward you control is "
				+ "put from the field into the Break Zone, choose 1 Forward opponent controls. Deal it 7000 damage."), dealt("Mandragora", "Earth", "Monster", 2, 7000, "Mandragora", "XI", "During your turn, Mandragora also becomes a Forward with 7000 power, \"When Mandragora deals damage to a Forward, break it.\" and \"When Mandragora "
				+ "deals damage to your opponent, put Mandragora into the Break Zone. When you do so, choose 1 card in your Break Zone. Add it to your hand.\""));
		p1(mw, foe(5, 9000));
		effect(mw, false, ctx -> ctx.breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER)));
		assertEquals(7000, mw.p1ForwardDamage.get(0), "Cecil's 7000 for a Forward of his");
	}

	@Test
	void cidAnswersTheExBurstThatRemovesHim() {
		for (String burst : List.of("Choose 1 Forward. Deal it 9000 damage.", "Choose 1 Backup opponent controls. Break it.")) {
			MainWindow mw = board();
			p1(mw, dealt("Cid (WOFF)", "Ice", "Backup", 2, 0, "Mech", "WOFF", "When your opponent uses an EX Burst, your opponent randomly discards 1 card."), foe(9, 9000));
			p2HandHolds(mw, fwd("A", "Fire", 1, 1000), fwd("B", "Fire", 1, 1000));
			CardData c = dealt("Burst", "Fire", "Summon", 1, 0, null, null, "[[ex]]EX BURST[[/]] " + burst);
			hold(mw, false, mw.gameState.getP2DamageZone(), c);
			mw.autoAbilityTriggers.triggerExBurst(c, false);
			resolve(mw);
			assertEquals(1, mw.gameState.getP2Hand().size(), burst);
		}
	}

	private static final String USES_AN_EX_BURST = "When your opponent uses an EX Burst, ";

	private static CardData cidWoff() { return dealt("Cid (WOFF)", "Ice", "Backup", 2, 0, "Mech", "WOFF", USES_AN_EX_BURST + "your opponent randomly discards 1 card."); }

	private static CardData feolthanos() {
		return dealt("Feolthanos", "Fire", "Forward", 5, 9000, "Aegyl", "XII", USES_AN_EX_BURST + "Feolthanos deals your opponent 3 points of damage.[[br]]   "
				+ "When Feolthanos is put from the field into the Break Zone, choose up to 2 Forwards. Deal them 9000 damage.");
	}

	private static CardData lenna() {
		return dealt("Lenna", "Water", "Backup", 2, 0, "Princess", "V", "[[ex]]EX BURST[[/]] " + USES_AN_EX_BURST + "draw 1 card.[[br]]   [[s]]Raise[[/]] 《S》《Water》《Dull》: "
				+ "Choose 1 Forward of cost 3 or less in your Break Zone. Play it onto the field dull.");
	}

	/** {@code isP1} takes a card with the EX Burst {@code burst} as a point of damage, and what comes of it resolves. */
	private static void revealsBurst(MainWindow mw, boolean isP1, String type, String burst) {
		CardData c = dealt("Burst", "Fire", type, 1, 0, null, null, "[[ex]]EX BURST[[/]] " + burst);
		hold(mw, isP1, isP1 ? mw.gameState.getP1DamageZone() : mw.gameState.getP2DamageZone(), c);
		mw.autoAbilityTriggers.triggerExBurst(c, isP1);
		resolve(mw);
	}

	/** Whether the CPU, with {@code hand} cards, uses the EX Burst {@code burst} of a Summon on the board {@code setUp} makes. */
	private static boolean cpuUses(String burst, int hand, Consumer<MainWindow> setUp) {
		List<String> log = new ArrayList<>();
		MainWindow mw = board(new MainWindow() { @Override void logEntry(String text) { log.add(text); } });
		p2HandHolds(mw, many(hand));
		setUp.accept(mw);
		revealsBurst(mw, false, "Summon", burst);
		return log.stream().noneMatch(l -> l.equals("[EX BURST] Burst — declined"));
	}

	@Test
	void cidAnswersOnlyAnExBurstThatIsUsed() {
		for (boolean uses : new boolean[] { true, false }) {
			MainWindow mw = board(new MainWindow() {
				@Override boolean decideYesNoAs(boolean chooserIsP1, ChoiceKind kind, String waitPrompt, BooleanSupplier localAsk, BooleanSupplier cpuAnswer) {
					assertEquals(ChoiceKind.EX_BURST, kind);
					assertTrue(chooserIsP1);
					return uses;
				}
			});
			p2(mw, cidWoff());
			p1HandHolds(mw, fwd("A", "Fire", 1, 1000), fwd("B", "Fire", 1, 1000));
			revealsBurst(mw, true, "Summon", "Draw 2 cards.");
			assertEquals(uses ? 3 : 2, mw.gameState.getP1Hand().size(), uses ? "two drawn and one discarded" : "declined: nothing drawn, nothing discarded");
			assertEquals(uses ? 1 : 0, mw.gameState.getP1BreakZone().size());
		}
	}

	@Test
	void theCpuDeclinesAnExBurstThatWouldOnlyFeedCid() {
		Consumer<MainWindow> cid = mw -> p1(mw, cidWoff(), foe(5, 9000));
		assertFalse(cpuUses("Draw 1 card.", 0, cid), "the card drawn is the one discarded");
		assertFalse(cpuUses("Draw 2 cards, then discard 1 card.", 0, cid));
		assertFalse(cpuUses("Draw 1 card. If your opponent has received 5 points of damage or more, draw 2 cards instead.", 0, cid));
		assertFalse(cpuUses("Search for 1 Forward and add it to your hand.", 0, cid), "nor a card it searches for");
		assertFalse(cpuUses("Choose 1 Forward in your Break Zone. Add it to your hand.", 0, cid.andThen(mw -> p2BreakZoneHolds(mw, fwd("Buried", "Fire", 3, 7000)))));
		assertTrue(cpuUses("Draw 1 card.", 0, mw -> p1(mw, foe(5, 9000))), "no Cid");
		assertTrue(cpuUses("Draw 1 card.", 2, cid), "the discard may take another card");
		assertTrue(cpuUses("Draw 2 cards.", 0, cid), "one of the two stays");
		assertTrue(cpuUses("Draw 1 card. If your opponent has received 5 points of damage or more, draw 2 cards instead.", 0,
				cid.andThen(mw -> hold(mw, true, mw.gameState.getP1DamageZone(), many(5)))));
		assertTrue(cpuUses("Choose 1 Forward. Deal it 9000 damage. Draw 1 card.", 0, cid), "it breaks a Forward besides");
		assertTrue(cpuUses("Choose 1 Forward. Deal it 4000 damage.", 0, cid), "there is no card to lose");
		assertFalse(cpuUses("Choose 1 Forward. Deal it 4000 damage.", 2, cid), "a card for damage that breaks nothing");
	}

	@Test
	void theCpuDoesNotDiscardForAnExBurstWhoseCardCidWouldTake() {
		for (int hand : new int[] { 1, 2 }) {
			MainWindow mw = board();
			p1(mw, cidWoff());
			p2HandHolds(mw, many(hand));
			revealsBurst(mw, false, "Backup", "When Burst enters the field, you may discard 1 card. If you do so, draw 1 card.");
			assertEquals(hand == 1 ? 0 : 2, mw.gameState.getP2BreakZone().size(), "with " + hand + " in hand");
			assertEquals(1, mw.gameState.getP2Hand().size());
		}
	}

	@Test
	void theCpuDeclinesAnyExBurstAgainstFeolthanos() {
		for (String burst : List.of("Draw 1 card.", "Choose 1 Forward. Break it.")) {
			MainWindow mw = board();
			p1(mw, feolthanos());
			revealsBurst(mw, false, "Summon", burst);
			assertEquals(1, mw.gameState.getP2DamageZone().size(), burst);
			assertEquals(List.of("Feolthanos"), names(mw.p1ForwardCards));
		}
	}

	@Test
	void theCpuDeclinesAnExBurstThatOnlyDrawsForLenna() {
		Consumer<MainWindow> lenna = mw -> { p1(mw, lenna(), foe(5, 9000)); mw.p1ForwardStates.set(0, CardState.DULL); };
		assertFalse(cpuUses("Choose 1 active Forward opponent controls. Break it.", 2, lenna), "nothing to choose");
		assertFalse(cpuUses("Choose 1 Forward opponent controls. Dull it.", 2, lenna), "dull already");
		assertFalse(cpuUses("Choose 1 Forward. Deal it 4000 damage.", 2, lenna), "it breaks nothing");
		assertFalse(cpuUses("Choose 1 Forward. Deal it 3000 damage for each Backup you control.", 2, lenna), "it has no Backup");
		assertTrue(cpuUses("Choose 1 Forward. Deal it 3000 damage for each Backup you control.", 2, lenna.andThen(mw -> payers(mw, "Fire", 3))));
		assertTrue(cpuUses("Choose 1 Forward. Break it.", 2, lenna));
		assertTrue(cpuUses("Draw 1 card.", 0, lenna), "a card each");
		assertTrue(cpuUses("Choose 1 Forward opponent controls. Dull it.", 2, mw -> { p1(mw, foe(5, 9000)); mw.p1ForwardStates.set(0, CardState.DULL); }), "no Lenna");
	}

	@Test
	void theCpuDeclinesAnExBurstThatCouldOnlyTakeItsOwnForward() {
		Consumer<MainWindow> dullFoe = mw -> { p1(mw, foe(5, 9000)); mw.p1ForwardStates.set(0, CardState.DULL); p2(mw, fwd("Own", "Fire", 4, 8000)); };
		assertFalse(cpuUses("Choose 1 active Forward. Break it.", 2, dullFoe));
		assertTrue(cpuUses("Choose 1 active Forward. It gains +2000 power until the end of the turn.", 2, dullFoe), "a help to its own");
		assertTrue(cpuUses("Choose 1 Forward. Break it.", 2, dullFoe), "P1's can be chosen");
	}

	/** 13-002L Akstar and 23-129H Lunafreya, whose EX Burst goes on the Stack. */
	private static CardData akstar() {
		return dealt("Akstar", "Fire", "Forward", 4, 8000, null, "FFBE", "When Akstar enters the field, choose 1 card with EX Burst in your Damage Zone. You may trigger its EX Burst effect. "
				+ "(This effect is put on the stack.)");
	}

	private static CardData lunafreya() {
		return dealt("Lunafreya", "Water", "Forward", 6, 9000, null, "XV", "When Lunafreya enters the field, reveal the top 5 cards of your deck. Add 1 card among them to your hand and return the "
				+ "other cards to the bottom of your deck in any order. If the card added to your hand has an EX Burst, you may trigger its EX Burst effect. (This effect is put on the stack.)");
	}

	private static CardData withBurst(String name, String type, String burst) { return dealt(name, "Fire", type, 1, 0, null, null, "[[ex]]EX BURST[[/]] " + burst); }

	/** A board that keeps its log, and on which P1 picks the first option of any list. */
	private static MainWindow logging(List<String> log) {
		return board(new MainWindow() {
			@Override void logEntry(String text) { log.add(text); }
			@Override int decideOption(boolean chooserIsP1, int optionCount, String waitPrompt, IntSupplier localPick, IntSupplier cpuPick) {
				return chooserIsP1 ? 0 : super.decideOption(false, optionCount, waitPrompt, localPick, cpuPick);
			}
		});
	}

	/** The names of the cards whose EX Burst the CPU puts on the Stack as {@code arrives} enters on the board {@code setUp} makes, and what comes of it resolves. */
	private static List<String> cpuStacks(CardData arrives, Consumer<MainWindow> setUp) {
		List<String> log = new ArrayList<>();
		MainWindow mw = logging(log);
		setUp.accept(mw);
		seat(mw, false, arrives);
		resolve(mw);
		return log.stream().filter(l -> l.contains("[EX Burst] ") && l.endsWith(" — placed on stack")).map(l -> l.replaceAll("^.*\\[EX Burst\\] | — placed on stack$", "")).toList();
	}

	@Test
	void aBurstPutOnTheStackIsAnsweredBeforeItResolves() {
		// Official FAQ, 26-030C Cid (WOFF): off 23-129H Lunafreya "and others" his ability resolves before the burst.
		MainWindow mw = logging(new ArrayList<>());
		p2(mw, cidWoff());
		CardData held = fwd("Held", "Fire", 1, 1000);
		p1HandHolds(mw, held);
		hold(mw, true, mw.gameState.getP1DamageZone(), withBurst("Burst", "Summon", "Draw 1 card."));
		seat(mw, true, akstar());
		resolve(mw);
		assertEquals(List.of("Held"), names(mw.gameState.getP1BreakZone()), "discarded ahead of the draw");
		assertEquals(1, mw.gameState.getP1Hand().size());

		for (CardData arrives : List.of(akstar(), lunafreya())) {
			List<String> log = new ArrayList<>();
			mw = logging(log);
			p1(mw, cidWoff());
			p2HandHolds(mw, many(2));
			CardData burst = withBurst("Burst", "Summon", "Draw 1 card.");
			mw.gameState.getIdentity().put(burst, false);
			if (arrives.name().equals("Akstar")) mw.gameState.getP2DamageZone().add(burst); else mw.gameState.getP2MainDeck().addFirst(burst);
			seat(mw, false, arrives);
			resolve(mw);
			int cid = log.indexOf("[AutoAbility] Resolving \"Cid (WOFF)\": your opponent randomly discards 1 card.");
			assertTrue(cid >= 0, arrives.name() + ": " + log);
			assertTrue(cid < log.indexOf("[EX Burst on Stack] Resolving \"Burst\": Draw 1 card."), arrives.name() + ": " + log);
		}
	}

	@Test
	void feolthanosAndLennaAnswerABurstPutOnTheStack() {
		MainWindow mw = logging(new ArrayList<>());
		p2(mw, feolthanos(), lenna());
		hold(mw, true, mw.gameState.getP1DamageZone(), withBurst("Burst", "Summon", "Draw 1 card."));
		seat(mw, true, akstar());
		resolve(mw);
		assertEquals(4, mw.gameState.getP1DamageZone().size(), "3 points from Feolthanos");
		assertEquals(1, mw.gameState.getP2Hand().size(), "Lenna's draw");
		assertEquals(1, mw.gameState.getP1Hand().size(), "and the burst still resolves");
	}

	@Test
	void theCpuPicksTheBurstWorthMostForAkstar() {
		CardData draws = withBurst("Draws", "Summon", "Draw 2 cards."), breaks = withBurst("Breaks", "Summon", "Choose 1 Forward. Break it."),
				harms = withBurst("Harms", "Summon", "Choose 1 active Forward. Break it."), idles = withBurst("Idles", "Backup", "When Idles enters the field, you may search for 1 Card Name Nobody and add it to your hand.");
		Consumer<MainWindow> all = mw -> hold(mw, false, mw.gameState.getP2DamageZone(), idles, harms, draws, breaks);
		assertEquals(List.of("Draws"), cpuStacks(akstar(), all), "nothing to break but Akstar");
		assertEquals(List.of("Breaks"), cpuStacks(akstar(), all.andThen(mw -> { p1(mw, foe(5, 9000)); mw.p1ForwardStates.set(0, CardState.DULL); })));
		assertEquals(List.of(), cpuStacks(akstar(), mw -> hold(mw, false, mw.gameState.getP2DamageZone(), harms)), "it would only break Akstar");
		assertEquals(List.of(), cpuStacks(akstar(), all.andThen(mw -> p1(mw, feolthanos()))), "3 points of damage for any of them");
	}

	@Test
	void theCpuCountsOnTheDiscardComingBeforeABurstOnTheStack() {
		Consumer<MainWindow> cid = mw -> p1(mw, cidWoff(), foe(5, 9000));
		Consumer<MainWindow> drawOne = mw -> hold(mw, false, mw.gameState.getP2DamageZone(), withBurst("Burst", "Summon", "Draw 1 card."));
		assertEquals(List.of("Burst"), cpuStacks(akstar(), cid.andThen(drawOne)), "no card to lose, and the one drawn is safe");
		assertEquals(List.of(), cpuStacks(akstar(), cid.andThen(drawOne).andThen(mw -> p2HandHolds(mw, many(1)))), "a card for a card");
		assertEquals(List.of("Burst"), cpuStacks(akstar(), cid.andThen(drawOne).andThen(mw -> p2HandHolds(mw, many(2)))));

		Function<String, Consumer<MainWindow>> onTop = burst -> mw -> {
			CardData c = withBurst("Burst", "Summon", burst);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addFirst(c);
		};
		assertEquals(List.of("Burst"), cpuStacks(lunafreya(), onTop.apply("Draw 1 card.")), "no Cid");
		assertEquals(List.of(), cpuStacks(lunafreya(), cid.andThen(onTop.apply("Draw 1 card."))), "the card she has just added would go");
		assertEquals(List.of("Burst"), cpuStacks(lunafreya(), cid.andThen(onTop.apply("Choose 1 Forward. Break it."))), "a card for a Forward");
		assertEquals(List.of(), cpuStacks(lunafreya(), mw -> { p1(mw, feolthanos()); onTop.apply("Draw 1 card.").accept(mw); }));
	}

	@Test
	void aBurstBehindDamageIsNoneUntilThatMuchIsReceived() {
		for (int damage : new int[] { 2, 3 }) {
			CardData ewen = dealt("Ewen", "Fire", "Forward", 2, 5000, null, null, "Damage 3 -- [[ex]]EX BURST[[/]] When Ewen is put into the Damage Zone, choose 1 Forward. Break it. (This ability may only be used as an EX Burst.)");
			List<String> used = damage == 3 ? List.of("Ewen") : List.of();
			assertEquals(used, cpuStacks(akstar(), mw -> {
				p1(mw, foe(5, 9000));
				hold(mw, false, mw.gameState.getP2DamageZone(), many(damage - 1));
				hold(mw, false, mw.gameState.getP2DamageZone(), ewen);
			}), damage + " points of damage");
			assertEquals(used, cpuStacks(lunafreya(), mw -> {
				p1(mw, foe(5, 9000));
				hold(mw, false, mw.gameState.getP2DamageZone(), many(damage));
				mw.gameState.getIdentity().put(ewen, false);
				mw.gameState.getP2MainDeck().clear();
				mw.gameState.getP2MainDeck().add(ewen);
			}), damage + " points of damage");
		}
	}

	@Test
	void aBurstThatAsksForADiscardResolvesOffTheStack() {
		// 7-063C Rem, 17-003C Elfe, 19-007C Dajh
		String dajh = "When Dajh enters the field, you may discard 1 card. If you do so, draw 1 card.";
		for (int hand : new int[] { 0, 1 }) {
			MainWindow mw = board();
			p2HandHolds(mw, many(hand));
			hold(mw, false, mw.gameState.getP2DamageZone(), withBurst("Dajh", "Backup", dajh));
			seat(mw, false, akstar());
			resolve(mw);
			assertEquals(hand, mw.gameState.getP2BreakZone().size(), "discarded with " + hand + " in hand");
			assertEquals(hand, mw.gameState.getP2Hand().size(), "drawn with " + hand + " in hand");
		}
		MainWindow mw = logging(new ArrayList<>());
		p2(mw, cidWoff());
		p1HandHolds(mw, many(1));
		hold(mw, true, mw.gameState.getP1DamageZone(), withBurst("Dajh", "Backup", dajh));
		seat(mw, true, akstar());
		resolve(mw);
		assertEquals(0, mw.gameState.getP1Hand().size(), "Cid took the card it would have been paid with");
	}

	@Test
	void aBurstOffTheStackCountsAsWhatItIsPrintedOn() {
		// Official FAQ, 23-129H Lunafreya: her burst has the Summon's or the auto-ability's information.
		for (String type : List.of("Summon", "Backup"))
			for (String by : List.of("Summons", "abilities")) {
				MainWindow mw = board();
				p1(mw, fwd("Foe", "Water", 5, 9000, "Foe cannot be chosen by your opponent's " + by + "."));
				CardData c = withBurst("Burst", type, (type.equals("Summon") ? "Choose" : "When Burst enters the field, choose") + " 1 Forward opponent controls. Break it.");
				hold(mw, false, mw.gameState.getP2DamageZone(), c);
				mw.autoAbilityTriggers.putBurstOnStack(c, false);
				resolve(mw);
				assertEquals(type.equals("Summon") == by.equals("Summons") ? 1 : 0, mw.p1ForwardCards.size(), type + " burst, cannot be chosen by " + by);
			}
	}

	@Test
	void noExtraCostIsCountedAsPaidForABurstOffTheStack() {
		// 27-002H Ifrit
		MainWindow mw = board();
		p1(mw, foe(5, 9000));
		CardData c = dealt("Ifrit", "Fire", "Summon", 2, 0, null, null, "If you cast Ifrit, you may remove 1 Card Name Ifrit in your Break Zone from the game as an extra cost.[[br]][[ex]]EX BURST[[/]] "
				+ "Choose 1 Forward. Deal it 5000 damage. If you paid the extra cost, deal it 8000 damage instead.");
		hold(mw, false, mw.gameState.getP2DamageZone(), c);
		mw.autoAbilityTriggers.putBurstOnStack(c, false);
		resolve(mw);
		assertEquals(5000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void aCommaInTheNameIsNoPartOfTheBurst() {
		// 14-006R Ifrit, Lord of the Inferno
		CardData c = dealt("Ifrit, Lord of the Inferno", "Fire", "Forward", 5, 9000, null, "XIV", "[[ex]]EX BURST[[/]] When Ifrit, Lord of the Inferno enters the field, choose up to 2 Forwards opponent controls. "
				+ "Deal them 4000 damage.[[br]]   If your Summon or an ability of a Character you control deals damage to a Forward, the damage increases by 1000 instead.");
		assertEquals("choose up to 2 Forwards opponent controls. Deal them 4000 damage.", c.exBurstEffect());
		for (int power : new int[] { 9000, 4000 }) {
			MainWindow mw = board();
			p1(mw, lenna(), foe(5, power));
			hold(mw, false, mw.gameState.getP2DamageZone(), c);
			mw.autoAbilityTriggers.triggerExBurst(c, false);
			resolve(mw);
			assertEquals(power == 4000 ? 1 : 0, mw.gameState.getP1Hand().size(), "Lenna draws only for a burst that breaks something");
		}
	}

	@Test
	void theCpuWeighsWhatOpus26Offers() {
		// The last point of damage, dealt to itself.
		weighs(() -> dealt("Fusoya", "Light", "Backup", 3, 0, "Lunarian", "IV", "《Dull》: Choose 1 Forward. Deal it 7000 damage. Fusoya deals you 1 point of damage."), "Fire", 0,
				mw -> { p1(mw, foe(5, 7000)); p2TookDamage(mw, 6); },
				mw -> { p1(mw, foe(5, 7000)); p2TookDamage(mw, 5); });
		for (int taken : new int[] { 6, 5 }) {
			MainWindow mw = board();
			p1(mw, foe(5, 9000));
			p2BreakZoneHolds(mw, dealt("Ardyn", "Dark", "Forward", 4, 8000, "Chief Minister", "XV", "Put Ardyn into the Break Zone: Choose 1 Forward opponent controls. It loses 8000 power until the end of the turn.[[br]]Damage 5 -- 《0》: Play Ardyn "
				+ "onto the field. When Ardyn enters the field, Ardyn deals you 1 point of damage. You can only use this ability during your Main Phase and if Ardyn is "
				+ "in the Break Zone."));
			p2TookDamage(mw, taken);
			assertEquals(taken == 5, usesFromBreakZone(mw));
		}
		weighs(() -> dealt("Ardyn", "Dark", "Forward", 4, 8000, "Chief Minister", "XV", "Put Ardyn into the Break Zone: Choose 1 Forward opponent controls. It loses 8000 power until the end of the turn.[[br]]Damage 5 -- 《0》: Play Ardyn "
				+ "onto the field. When Ardyn enters the field, Ardyn deals you 1 point of damage. You can only use this ability during your Main Phase and if Ardyn is "
				+ "in the Break Zone."), "Fire", 0, mw -> p1(mw, foe(5, 9000)), mw -> p1(mw, foe(5, 8000)));
		acts(dealt("Tifa", "Earth", "Forward", 4, 9000, "Martial Artist", "VII", "Brave[[br]][[s]]Relentless Rush[[/]] 《S》《Dull》: Choose 1 Forward. Deal it 8000 damage. If you control a Card Name Cloud, also activate Tifa."), "Earth", 0, mw -> p1(mw, foe(4, 7000), foe(2, 3000)));
		assertEquals(List.of("Earth card"), p2BreakZone(acts(dealt("Onion Knight (FFTS)", "Fire", "Backup", 2, 0, "Standard Unit", "FFTS", "《Dull》, discard 1 card: Choose 1 Forward. Deal it 3000 damage. If the discarded card is of Earth Element, deal it 6000 damage instead."), "Fire", 0,
				mw -> { p1(mw, foe(5, 6000)); p2HandHolds(mw, fwd("Held", "Fire", 1, 1000), fwd("Earth card", "Earth", 1, 1000)); })));
		holds(dealt("Onion Knight (FFTS)", "Fire", "Backup", 2, 0, "Standard Unit", "FFTS", "《Dull》, discard 1 card: Choose 1 Forward. Deal it 3000 damage. If the discarded card is of Earth Element, deal it 6000 damage instead."), "Fire", 0, mw -> { p1(mw, foe(5, 6000)); p2HandHolds(mw, fwd("Held", "Fire", 1, 1000)); });
		weighs(() -> dealt("Chemist", "Water", "Backup", 2, 0, "Standard Unit", "V", "《Dull》, discard 1 card: Choose 1 Forward. It loses 1000 power until the end of the turn. If the discarded card is of Wind Element, it also loses all "
				+ "its abilities until the end of the turn."), "Water", 0,
				mw -> { p1(mw, foe(5, 9000)); p2HandHolds(mw, fwd("Held", "Fire", 1, 1000)); },
				mw -> { p1(mw, foe(5, 9000), foe(3, 1000)); p2HandHolds(mw, fwd("Held", "Fire", 1, 1000)); });
		weighs(() -> dealt("Zodiark", "Dark", "Forward", 6, 9000, "Primal", "XIV", "Haste[[br]]《Dull》, put 1 Forward into the Break Zone: Choose 1 Forward. Remove it from the game. Your opponent removes 1 card in their hand from the "
				+ "game."), "Fire", 0,
				mw -> { p1(mw, foe(2, 1000)); p1HandHolds(mw, foe(1, 1000)); },
				mw -> { p1(mw, foe(5, 9000)); p1HandHolds(mw, foe(1, 1000)); p2(mw, fwd("Spare", "Fire", 1, 1000)); });
		weighs(() -> dealt("Freya", "Lightning", "Forward", 4, 8000, "Dragoon", "IX", "Haste[[br]][[s]]Dragon's Crest[[/]] 《S》《Lightning》: Choose 1 Forward. Deal it 2000 damage for each Job Dragoon and/or Card Name Dragoon in your Break "
				+ "Zone."), "Lightning", 1,
				mw -> p1(mw, foe(4, 4000)),
				mw -> { p1(mw, foe(4, 4000)); p2BreakZoneHolds(mw, dealt("A", "Fire", "Forward", 1, 1000, "Dragoon", null, ""), fwd("Dragoon", "Fire", 1, 1000)); });
		weighs(() -> dealt("Menphina", "Ice", "Backup", 3, 0, "The Twelve", "XIV", "《1》《Dull》: Choose 1 Forward. Freeze it."), "Ice", 1,
				mw -> p1(mw, foe(5, 9000), foe(4, 8000)),
				mw -> { p1(mw, foe(5, 9000), foe(4, 8000)); mw.p1ForwardStates.set(1, CardState.DULL); });
		weighs(() -> dealt("Dio", "Earth", "Forward", 3, 7000, "Park Director", "VII", "When Dio blocks or is blocked, Dio gains +3000 power until the end of the turn.[[br]]《Earth》《Earth》《1》: Choose 1 Forward. It gains \"This Forward "
				+ "must block Dio if possible.\" until the end of the turn."), "Earth", 3, mw -> p1(mw, foe(5, 20000)), mw -> p1(mw, foe(5, 9500)));
		weighs(() -> dealt("Iedolas", "Water", "Backup", 6, 0, "Emperor", "XV", "《Dull》, put Iedolas into the Break Zone: Choose 1 Forward of cost 5 or less opponent controls. Return it to its owner's hand."), "Water", 0, mw -> p1(mw, foe(1, 1000)), mw -> p1(mw, foe(5, 9000)));
	}

	@Test
	void theCpuPicksWhatDoesSomethingAsItsCardsOfOpus26Enter() {
		MainWindow mw = board();
		p2DeckIs(mw, fwd("A", "Fire", 1, 1000), dealt("Wanted", "Fire", "Forward", 1, 1000, "Warrior of Light", null, ""), fwd("B", "Fire", 1, 1000));
		enters(mw, false, dealt("Lenna", "Water", "Forward", 4, 8000, "Princess/Warrior of Light", "V", "When Lenna enters the field, select 1 of the 2 following actions. If you control a Card Name Faris, select up to 2 of the 2 following actions "
				+ "instead.[[br]]\"Your opponent selects 1 Forward they control. Put it into the Break Zone.\"[[br]]\"Search for 1 Job Warrior of Light and add it to "
				+ "your hand.\""));
		assertEquals(List.of("Wanted"), p2Hand(mw), "Lenna, with nobody opposite to put into the Break Zone");

		mw = board();
		p1HandHolds(mw, foe(1, 1000));
		enters(mw, false, dealt("Halone", "Ice", "Forward", 5, 9000, "The Twelve", "XIV", "When Halone enters the field or attacks, choose up to 2 Characters. If you control 6 or more Job The Twelve, dull them and Freeze them. Your opponent "
				+ "discards 1 card."));
		assertEquals(0, mw.gameState.getP1Hand().size(), "Halone's discard, with only her own to choose");

		mw = board();
		mw.gameState.addP2Crystals(5);
		p2BreakZoneHolds(mw, dealt("Back", "Fire", "Forward", 6, 9000, null, "WOFF", ""));
		enters(mw, false, dealt("Tama", "Earth", "Backup", 2, 0, "Companion", "WOFF", "When Tama enters the field, select 1 of the 2 following actions.[[br]]\"Gain 《C》.\"[[br]]\"You may pay 《C》. When you do so, choose 1 Category WOFF "
				+ "Character in your Break Zone. Add it to your hand.\""));
		assertEquals(List.of("Back"), p2Hand(mw), "Tama, with Crystals to spare");

		mw = board();
		CardData c = dealt("Sky Samurai", "Wind", "Forward", 3, 7000, "Standard Unit", "FFTS", "When Sky Samurai attacks, choose up to 2 Backups. Activate them. Sky Samurai gains +2000 power until the end of the turn.");
		p2(mw, c, backup("Awake", "Fire", 1, ""));
		attacks(mw, c);
		assertEquals(9000, mw.effectiveP2ForwardPower(0), "Sky Samurai, with no dull Backup to wake");
	}

	@Test
	void theCpuUsesNinjaInItsOwnAttack() {
		MainWindow mw = board();
		p1(mw, foe(4, 7000));
		p2(mw, fwd("Mine", "Fire", 5, 6000, "First Strike[[br]]Brave"), dealt("Ninja", "Lightning", "Backup", 2, 0, "Standard Unit", "V", "When Ninja enters the field, gain 《C》.[[br]]《Dull》, put Ninja into the Break Zone: Choose 1 Forward. Deal it 1000 damage. You can only use this "
				+ "ability during your turn."));
		fightsAsItAttacks(mw);
		assertEquals(List.of(), p1Field(mw));
		assertEquals(List.of("Mine"), p2Field(mw));
	}

	@Test
	void theCpuPaysForAjidoMarujidoWithTheElementsItAsksFor() {
		MainWindow mw = board();
		p1(mw, foe(5, 9000));
		payers(mw, "Earth", 3);
		payers(mw, "Fire", 1);
		payers(mw, "Ice", 1);
		p2HandHolds(mw, dealt("Ajido-Marujido", "Earth", "Forward", 6, 5000, "Mage", "XI", "When Ajido-Marujido enters the field, choose 1 Forward. If the cost to cast Ajido-Marujido was paid with CP of 3 or more different Elements, break "
				+ "it.[[br]]When Ajido-Marujido enters the field, choose 1 Forward. If the cost to cast Ajido-Marujido was paid with CP of 5 or more different Elements, "
				+ "remove it from the game."), fwd("A", "Earth", 1, 1000), fwd("B", "Earth", 1, 1000));
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		resolve(mw);
		assertEquals(List.of(), p1Field(mw));
	}

	@Test
	void theCpuGivesSylvestreUpForWhatABackupIsWorthNotForAllItCost() {
		for (int cost : new int[] { 4, 3 }) {
			MainWindow mw = board();
			p2(mw, fwd("Saved", "Fire", cost, 9000), dealt("Sylvestre", "Water", "Backup", 6, 0, "Emperor of Sanbreque", "XVI", "《Water》《Water》《Water》《Dull》, put Sylvestre into the Break Zone: Choose 1 ability that is choosing only 1 Forward you control. Cancel its effect."));
			payers(mw, "Water", 3);
			faces(mw, false, "Choose 1 Forward. Break it.", slot(false, 0));
			assertEquals(cost == 4 ? List.of("Saved") : List.of(), p2Field(mw));
			assertEquals(cost == 4, mw.p2BackupCards[0] == null, "a cost-6 Backup, worth 4 on the field");
		}
	}

	// =========================================================================================
	// Opus 25
	// =========================================================================================

	@Test
	void theEmperorDrawsOnceForAnEffectAndNotForASearchThatTookNothing() {
		record Row(String text, int drawn) {}
		for (Row row : List.of(new Row("Choose up to 2 Forwards in your Break Zone. Add them to your hand.", 1),
				new Row("Search for 1 Forward and add it to your hand.", 1),
				new Row("Search for 1 Card Name Nobody and add it to your hand.", 0))) {
			MainWindow mw = board();
			p1(mw, dealt("The Emperor", "Wind", "Forward", 3, 5000, "Emperor", "DFF", "Limit Break -- 2[[br]]When 1 or more cards are added to your opponent's hand from the Break Zone, draw 1 card.[[br]]When your opponent searches 1 or "
				+ "more cards, draw 1 card."));
			p2BreakZoneHolds(mw, fwd("A", "Fire", 1, 1000), fwd("B", "Fire", 1, 1000));
			runs(mw, false, row.text());
			assertEquals(row.drawn(), mw.gameState.getP1Hand().size(), row.text());
		}

		MainWindow mw = board();
		p1(mw, dealt("Remedi", "Ice", "Forward", 3, 7000, "Queen", "FFTA", "When your opponent searches for 1 or more cards, your opponent discards 1 card from their hand.[[br]]When your opponent discards a card from their "
				+ "hand due to your Summons or abilities, you may search for 1 Card Name Cid Randell and add it to your hand. This effect will trigger only once per "
				+ "turn."));
		p2HandHolds(mw, fwd("Held", "Fire", 1, 1000));
		runs(mw, false, "Search for 1 Card Name Nobody and add it to your hand.");
		assertEquals(List.of("Held"), p2Hand(mw), "Remedi, for the same");
	}

	@Test
	void necronNeedsACardHeRemoved() {
		MainWindow mw = board();
		CardData c = dealt("Necron", "Ice", "Forward", 4, 8000, "Necron", "PICTLOGICA", "When Necron enters the field, choose 1 Forward of cost 5 or less opponent controls. Remove it from the game for as long as Necron is on the "
				+ "field.[[br]]《Ice》《Dull》: Choose 1 card removed by Necron's ability. Put it into the Break Zone.");
		p2(mw, c);
		payers(mw, "Ice", 1);
		assertFalse(usable(mw, c, 0));

		mw = board();
		p1(mw, foe(5, 9000));
		payers(mw, "Ice", 1);
		c = dealt("Necron", "Ice", "Forward", 4, 8000, "Necron", "PICTLOGICA", "When Necron enters the field, choose 1 Forward of cost 5 or less opponent controls. Remove it from the game for as long as Necron is on the "
				+ "field.[[br]]《Ice》《Dull》: Choose 1 card removed by Necron's ability. Put it into the Break Zone.");
		enters(mw, false, c);
		assertTrue(usable(mw, c, 0));
	}

	@Test
	void yunaCanDullWithNothingOnTheStackToCancel() {
		MainWindow mw = board();
		CardData c = dealt("Yuna", "Light", "Forward", 2, 5000, "Gullwings", "X", "Dull 2 active Forwards: Select 1 of the 3 following actions.[[br]]\"Choose up to 2 Forwards. Dull them.\"[[br]]\"Choose 1 Character. Freeze "
				+ "it.\"[[br]]\"Choose 1 Summon or auto-ability. If your opponent doesn't pay 《1》, cancel its effect.\"");
		p2(mw, c, fwd("A", "Fire", 1, 1000), fwd("B", "Fire", 1, 1000));
		p1(mw, foe(5, 9000));
		assertTrue(usable(mw, c, 0));
	}

	@Test
	void theCpuWeighsWhatOpus25Offers() {
		CardData cadet = dealt("Cadet", "Fire", "Forward", 2, 5000, "Class Zero Cadet", null, "");
		weighs(() -> dealt("Zidane", "Wind", "Backup", 3, 0, "Tantalus Member/Thief", "PICTLOGICA", "《Dull》, put Zidane into the Break Zone: Choose up to 3 cards in your opponent's Break Zone. Remove them from the game."), "Fire", 0, mw -> {}, mw -> hold(mw, true, mw.gameState.getP1BreakZone(), many(3)));
		weighs(() -> dealt("Nooj", "Ice", "Backup", 4, 0, "Mevyn", "X", "《Dull》, put Nooj into the Break Zone: Deal 5000 damage to all the dull Forwards opponent controls."), "Fire", 0,
				mw -> p1(mw, foe(4, 5000)),
				mw -> { p1(mw, foe(4, 5000), foe(3, 4000)); mw.p1ForwardStates.set(0, CardState.DULL); mw.p1ForwardStates.set(1, CardState.DULL); });
		holds(dealt("Rem", "Wind", "Forward", 3, 7000, "Class Zero Cadet", "TYPE-0", "《Dull》, put Rem into the Break Zone: Activate all the Job Class Zero Cadet you control."), "Fire", 0, mw -> p2(mw, cadet));
		weighs(() -> dealt("Sarah (MOBIUS)", "Earth", "Forward", 4, 5000, "Princess/Crimson Archer", "MOBIUS", "《Dull》: During this turn, the cost required to cast your next Category MOBIUS Forward is reduced by 2 (it cannot become 0)."), "Fire", 2,
				mw -> p2HandHolds(mw, fwd("Held", "Fire", 4, 8000)),
				mw -> p2HandHolds(mw, dealt("Held", "Fire", "Forward", 4, 8000, null, "MOBIUS", "")));
		weighs(() -> dealt("Sophie", "Earth", "Forward", 4, 7000, "Earthshaker", "MOBIUS", "[[s]]Thor's Hammer[[/]] 《S》《Dull》: Choose 1 Forward. Deal it 3000 damage for each Backup you control."), "Fire", 3, mw -> p1(mw, foe(5, 20000)), mw -> p1(mw, foe(5, 9000)));
		weighs(() -> dealt("Abzu Shoat", "Water", "Monster", 1, 0, "Corneo's Pet", "VII", "《Dull》, discard 1 Water card: Choose 1 Forward. It loses 1000 power until the end of the turn."), "Fire", 0,
				mw -> { p1(mw, foe(4, 7000)); p2HandHolds(mw, fwd("Held", "Water", 1, 1000)); },
				mw -> { p1(mw, foe(4, 1000)); p2HandHolds(mw, fwd("Held", "Water", 1, 1000)); });
	}

	@Test
	void theCpuPaysOnlyForWhatItsCardsOfOpus25BringItAsTheyEnter() {
		MainWindow mw = board();
		payers(mw, "Water", 1);
		p2HandHolds(mw, fwd("Held", "Fire", 1, 1000));
		enters(mw, false, dealt("Tidus", "Water", "Forward", 5, 9000, "Guardian/Blitzballer", "X", "When Tidus enters the field, you may return 1 Backup you control to its owner's hand. If you do so, during this turn, the cost required to cast your "
				+ "next Category X Character is reduced by 3.[[br]]When Tidus or a Category X Character enters your field, choose 1 Forward opponent controls. It loses "
				+ "4000 power until the end of the turn."));
		assertNotNull(mw.p2BackupCards[0], "Tidus, with no Category X card in hand");

		mw = board();
		p2HandHolds(mw, fwd("Held", "Fire", 1, 1000));
		enters(mw, false, dealt("Shuyin", "Ice", "Forward", 5, 5000, "Illusion", "X", "When Shuyin enters the field, you may discard 1 card. When you do so, search for 1 Dark Forward and add it to your hand."));
		assertEquals(List.of("Held"), p2Hand(mw), "Shuyin, with no Dark Forward in the deck");

		for (int cp : new int[] { 1, 4 }) {
			mw = board();
			p1(mw, foe(5, 9000), foe(4, 9000));
			mw.p1ForwardStates.set(0, CardState.DULL);
			mw.p1ForwardStates.set(1, CardState.DULL);
			payers(mw, "Earth", cp);
			enters(mw, false, dealt("Cutter", "Earth", "Monster", 3, 8000, "War Machine", "VII", "When Cutter enters the field, you may pay 《X》《X》. When you do so, choose X dull Forwards. Break them.[[br]]《Earth》: Until the end of the turn, Cutter "
				+ "also becomes a Forward with 8000 power. You can only use this ability once per turn."));
			assertEquals(cp == 1 ? 2 : 0, mw.p1ForwardCards.size(), "Cutter with " + cp + " CP");
			assertEquals(cp == 1 ? CardState.ACTIVE : CardState.DULL, mw.p2BackupStates[0]);
		}
	}

	@Test
	void theCpuUsesASpecialThatWorksOnlyWhileItAttacks() {
		MainWindow mw = board();
		p1(mw, foe(6, 10000));
		p2(mw, dealt("Zack", "Lightning", "Forward", 4, 8000, "SOLDIER", "VII", "If you control 3 or more Category VII Forwards, Zack gains Haste.[[br]][[s]]Rush Assault[[/]] 《S》: Choose 1 Forward. Break it. You can only use this "
				+ "ability while Zack is attacking."));
		p2HandHolds(mw, fwd("Zack", "Fire", 1, 1000));
		fightsAsItAttacks(mw);
		assertEquals(List.of(), p1Field(mw));
		assertEquals(List.of("Zack"), p2Field(mw));
	}

	// =========================================================================================
	// Opus 24
	// =========================================================================================

	@Test
	void theCpuKeepsAMonsterItsAttackCouldSpendWithNothingToHit() {
		for (CardData c : List.of(dealt("Piscodaemon", "Ice", "Monster", 2, 0, "Mindflayer", "SOPFFO", "When 1 or more Forwards you control attack, you may put Piscodaemon into the Break Zone.[[br]]When Piscodaemon is put from the field into the Break "
				+ "Zone, choose up to 2 Characters. Dull them and Freeze them."), dealt("Leech Bat", "Wind", "Monster", 1, 0, "Bat", "SOPFFO", "When 1 or more Forwards you control attack, you may put Leech Bat into the Break Zone.[[br]]When Leech Bat is put from the field into the Break Zone, "
				+ "your opponent reveals their hand. You may select 1 card from their hand. If you do so, your opponent discards it and draws 1 card."))) {
			MainWindow mw = board();
			CardData attacker = fwd("Attacker", "Fire", 3, 7000);
			p2(mw, c, attacker);
			attacks(mw, attacker);
			assertEquals(List.of(c.name()), names(mw.p2MonsterCards));
		}
	}

	@Test
	void theCpuPicksNoFightItLosesAndTakesTheLastPoint() {
		MainWindow mw = board();
		p1(mw, foe(5, 20000));
		payers(mw, "Earth", 1);
		enters(mw, false, dealt("Morse", "Earth", "Forward", 3, 8000, "Warrior", "TYPE-0", "Brave[[br]]When Morse enters the field or attacks, you may pay 《Earth》. When you do so, choose 1 Forward opponent controls. Morse and the chosen "
				+ "Forward deal damage equal to their respective power to the other."));
		assertEquals(List.of("Morse"), p2Field(mw));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);

		mw = board();
		p1(mw, foe(5, 7000));
		hold(mw, true, mw.gameState.getP1DamageZone(), many(6));
		CardData c = dealt("Astrius", "Water", "Forward", 5, 9000, "Willweaver", "FFBE", "When Astrius attacks, select 1 of the 2 following actions. \"Choose 1 Forward. It loses 7000 power until the end of the turn.\" \"Astrius deals your "
				+ "opponent 1 point of damage.\"");
		p2(mw, c);
		attacks(mw, c);
		assertEquals(7, mw.gameState.getP1DamageZone().size(), "Astrius deals the seventh");
	}

	@Test
	void theCpuWeighsWhatOpus24Offers() {
		holds(dealt("Onion Knight", "Wind", "Forward", 3, 8000, "Onion Knight/Warrior of Light", "THEATRHYTHM", "《Wind》: Remove Onion Knight from the game. If you do so, place 2 Warp Counters on Onion Knight."), "Wind", 1, mw -> p1(mw, foe(4, 7000)));
		holds(dealt("Ashe", "Wind", "Backup", 5, 0, "Princess", "DFF", "《Dull》, put Ashe into the Break Zone: Choose 1 Forward. Activate it and it gains +1000 power until the end of the turn."), "Wind", 0, mw -> { p1(mw, foe(5, 20000)); p2(mw, fwd("Mate", "Fire", 3, 7000)); });
		weighs(() -> dealt("Gau", "Water", "Backup", 2, 0, "Wild Child", "VI", "《X》《Dull》, put Gau into the Break Zone: Search for up to 1 Card Name Gau of cost X and up to 1 Monster of cost X, play that Card Name Gau onto the "
				+ "field and add that Monster to your hand."), "Water", 4, mw -> {},
				mw -> p2DeckIs(mw, fwd("A", "Fire", 1, 1000), monster("M", "Fire", 3), fwd("Gau", "Fire", 3, 7000), fwd("B", "Fire", 1, 1000)));

		MainWindow mw = with(foe(4, 9500), () -> dealt("Sophia (SOPFFO)", "Wind", "Forward", 3, 8000, "Black Mage", "SOPFFO", "When Sophia (SOPFFO) enters the field, you may pay 《C》. When you do so, select 1 of the 2 following actions.[[br]]\"Choose 1 Forward of cost 5 or "
				+ "more. Break it.\"[[br]]\"Choose 1 Monster. Break it.\""));
		assertEquals(1, mw.gameState.getP2Crystals(), "Sophia, with nothing for either option");
		mw = with(foe(5, 9500), () -> dealt("Sophia (SOPFFO)", "Wind", "Forward", 3, 8000, "Black Mage", "SOPFFO", "When Sophia (SOPFFO) enters the field, you may pay 《C》. When you do so, select 1 of the 2 following actions.[[br]]\"Choose 1 Forward of cost 5 or "
				+ "more. Break it.\"[[br]]\"Choose 1 Monster. Break it.\""));
		assertEquals(0, mw.gameState.getP2Crystals());
		assertEquals(List.of(), p1Field(mw));

		mw = board();
		hold(mw, false, mw.gameState.getP2DamageZone(), fwd("Small", "Fire", 1, 1000), fwd("Big", "Water", 5, 9000));
		p2HandHolds(mw, fwd("Held", "Fire", 1, 1000));
		enters(mw, false, dealt("Strago", "Water", "Backup", 6, 0, "Blue Mage", "VI", "When Strago enters the field, choose 1 card in your Damage Zone. Add it to your hand. Put 1 card from your hand into the Damage Zone (its EX Burst "
				+ "effect will not trigger)."));
		assertEquals(List.of("Big"), p2Hand(mw), "Strago takes the best card back");

		mw = board();
		p1(mw, foe(1, 1000));
		p2(mw, fwd("A", "Fire", 5, 9000), fwd("B", "Fire", 6, 9000));
		enters(mw, false, dealt("Bhunivelze", "Ice", "Forward", 7, 10000, "God", "MOBIUS", "When Bhunivelze enters the field, you may put any number of Forwards and/or Monsters you control into the Break Zone. When you do so, your opponent "
				+ "selects 1 Forward they control for each Character you put into the Break Zone by this effect (select as many as possible). Put them into the Break "
				+ "Zone. Your opponent discards 1 card for each Character you put into the Break Zone by this effect."));
		assertEquals(List.of("A", "B", "Bhunivelze"), p2Field(mw), "none of them for a Forward of cost 1");
	}

	/** {@code card} enters P2's field with one Crystal to spend and {@code theirs} opposite. */
	private static MainWindow with(CardData theirs, Supplier<CardData> card) {
		MainWindow mw = board();
		p1(mw, theirs);
		mw.gameState.addP2Crystals(1);
		enters(mw, false, card.get());
		return mw;
	}

	// =========================================================================================
	// Opus 23
	// =========================================================================================

	@Test
	void frimeldaNeedsFourElementsAndTheCpuDoesNotSpendHerOnHerself() {
		String[] elements = { "Fire", "Ice", "Wind" };
		for (int others : new int[] { 2, 3 }) {
			MainWindow mw = board();
			p1(mw, foe(4, 8000));
			for (int i = 0; i < others; i++) p2(mw, backup("B" + i, elements[i], 1, ""));
			p2(mw, dealt("Frimelda", "Water", "Forward", 4, 8000, "Sword Saint", "FFTA2", "At the beginning of the Attack Phase during each of your turns, if there are 4 or more different Elements among Characters you control, select 1 of "
				+ "the 2 following actions.[[br]]\"Choose 1 Forward. Until the end of the turn, it loses 2000 power for each different Element among Characters you "
				+ "control.\"[[br]]\"Play 1 Forward of cost 4 or less from your hand onto the field.\""));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
			resolve(mw);
			assertEquals(others == 3 ? List.of() : List.of("Foe4"), p1Field(mw), others + 1 + " Elements");
		}
		MainWindow mw = board();
		for (String element : elements) p2(mw, backup("B" + element, element, 1, ""));
		p2(mw, dealt("Frimelda", "Water", "Forward", 4, 8000, "Sword Saint", "FFTA2", "At the beginning of the Attack Phase during each of your turns, if there are 4 or more different Elements among Characters you control, select 1 of "
				+ "the 2 following actions.[[br]]\"Choose 1 Forward. Until the end of the turn, it loses 2000 power for each different Element among Characters you "
				+ "control.\"[[br]]\"Play 1 Forward of cost 4 or less from your hand onto the field.\""));
		mw.autoAbilityTriggers.triggerAutoAbilitiesForBeginningOfAttackPhase(false);
		resolve(mw);
		assertEquals(List.of("Frimelda"), p2Field(mw), "with nobody opposite");
	}

	@Test
	void aMonsterDoesNotPayForItselfTwice() {
		for (CardData c : List.of(dealt("Notsugo", "Fire", "Monster", 1, 0, "Spook", "XIII", "《Dull》, put Notsugo and 1 Monster into the Break Zone: Choose 1 Forward opponent controls. Deal it 9000 damage."), dealt("Fencer (XIII)", "Lightning", "Monster", 1, 0, "Tilter", "XIII", "《Dull》, put Fencer (XIII) and 1 Monster into the Break Zone: Choose 1 Forward of cost 4 or less. Break it."))) {
			MainWindow mw = board();
			p2(mw, c);
			p1(mw, foe(4, 9000));
			assertFalse(usable(mw, c, 0), "with no other Monster");
			p2(mw, monster("Other", "Fire", 1));
			assertTrue(usable(mw, c, 0));
			uses(mw, c, 0);
			assertEquals(List.of(), names(mw.p2MonsterCards));
			assertEquals(List.of(), p1Field(mw));
		}
	}

	@Test
	void theCpuWeighsWhatOpus23Offers() {
		holds(dealt("Serah", "Lightning", "Forward", 4, 8000, "Saboteur", "XIII", "[[s]]Dispel[[/]] 《S》: During this turn, the power of Forwards opponent controls cannot be increased by Summons or abilities."), "Lightning", 0, mw -> p1(mw, foe(4, 9000)));
		holds(dealt("Azul", "Lightning", "Forward", 4, 8000, "Tsviets", "VII", "When Azul is dealt damage, choose up to 1 Forward opponent controls. Deal it the same amount of damage.[[br]]《C》: Choose 1 Forward. Until the end of "
				+ "the turn, it gains \"This Forward must attack once per turn if possible.\" and Azul gains +2000 power."), "Lightning", 0, mw -> mw.gameState.addP2Crystals(1));
		weighs(() -> dealt("Yuffie", "Wind", "Forward", 2, 5000, "Ninja", "VII", "《Wind》《Wind》: Yuffie gains \"Yuffie cannot be blocked.\" until the end of the turn."), "Wind", 2, mw -> {}, mw -> p1(mw, foe(4, 7000)));
		holds(dealt("Aemo", "Ice", "Backup", 2, 0, "Girl from the Future", "PICTLOGICA", "《Dull》, put Aemo into the Break Zone: Your opponent removes all their hand from the game face down. Your opponent can look at these removed cards at "
				+ "any time. At the end of the turn, your opponent adds them back to their hand. You can only use this ability during your turn."), "Ice", 0, mw -> {});
		assertEquals(List.of(), p1Field(acts(dealt("Golbez", "Fire", "Forward", 5, 9000, "Warlock", "DFF", "《Dull》: Deal 5000 damage to all the Forwards opponent controls.[[br]]《Fire》《Fire》《1》《Dull》: Choose 1 Forward. Break it."), "Fire", 3, mw -> p1(mw, foe(5, 9000)))), "5000 to all would break nobody");

		CardData c = dealt("Young Excenmille", "Water", "Forward", 2, 5000, "Griffon Knight", "XI", "Young Excenmille is also Card Name Excenmille in all situations.[[br]]《C》: Young Excenmille gains \"Young Excenmille cannot be chosen by your "
				+ "opponent's abilities.\" and Young Excenmille's power becomes 9000. (This effect does not end at the end of the turn.)");
		MainWindow mw = acts(c, "Fire", 0, m -> { p1(m, foe(4, 7000)); m.gameState.addP2Crystals(3); });
		assertFalse(usesInMain(mw, c), "Young Excenmille has it already");
	}

	@Test
	void theCpuTakesTheBestCardOpus23Shows() {
		MainWindow mw = board();
		p2DeckIs(mw, fwd("A", "Fire", 1, 1000), fwd("B", "Fire", 1, 1000), fwd("Best", "Fire", 6, 9000), fwd("C", "Fire", 1, 1000), fwd("D", "Fire", 1, 1000));
		payers(mw, "Fire", 3);
		enters(mw, false, dealt("Lunafreya", "Water", "Forward", 6, 7000, "Oracle", "XV", "When Lunafreya enters the field, reveal the top 5 cards of your deck. Add 1 card among them to your hand and return the other cards to the bottom of "
				+ "your deck in any order. If the card added to your hand has an EX Burst, you may trigger its EX Burst effect. (This effect is put on the stack.)"));
		assertEquals(List.of("Best"), p2Hand(mw), "Lunafreya");

		mw = board();
		p2DeckIs(mw, fwd("A", "Fire", 1, 1000), dealt("Small", "Fire", "Summon", 1, 0, null, null, "Draw 1 card."),
				dealt("Dear", "Fire", "Summon", 9, 0, null, null, "Draw 1 card."), fwd("B", "Fire", 1, 1000));
		enters(mw, false, dealt("Eiko", "Earth", "Forward", 6, 8000, "Summoner", "IX", "When Eiko enters the field, you may search for 1 Summon and remove it from the game. You can cast it without paying the cost this turn."));
		assertEquals(List.of("Dear"), names(mw.gameState.getP2PermanentRfp()), "Eiko");

		mw = board();
		p2(mw, backup("B1", "Fire", 1, ""), backup("B2", "Ice", 1, ""));
		p2DeckIs(mw, fwd("A", "Fire", 1, 1000), dealt("Wanted", "Fire", "Forward", 1, 1000, "Standard Unit", null, ""), fwd("B", "Fire", 1, 1000));
		enters(mw, false, dealt("Luso", "Light", "Forward", 5, 5000, "Clan Gully Member", "FFTA2", "When Luso enters the field, choose 1 Character you control. You may search for 1 Job Standard Unit of the same Element as the chosen Character and "
				+ "add it to your hand.[[br]]When a Job Standard Unit enters your field, Luso gains +4000 power until the end of the turn."));
		assertEquals(List.of("Wanted"), p2Hand(mw), "Luso chooses a Character of the Element he can find");

		mw = board();
		p1(mw, foe(4, 7000));
		p2BreakZoneHolds(mw, fwd("G'raha Tia", "Fire", 1, 1000));
		enters(mw, false, dealt("G'raha Tia", "Lightning", "Forward", 5, 9000, "Scion of the Seventh Dawn", "XIV", "When G'raha Tia enters the field, you may remove 1 Card Name G'raha Tia in your Break Zone from the game. When you do so, choose 2 Forwards opponent "
				+ "controls. Deal them 4000 damage and dull them."));
		assertEquals(List.of("G'raha Tia"), p2BreakZone(mw), "one Forward is not the two he must choose");
	}

	@Test
	void theCpuHasTheWeakestOfTheirsBlockZornAndThorn() {
		MainWindow mw = board();
		p1(mw, foe(4, 7000), foe(2, 3000));
		enters(mw, false, dealt("Zorn & Thorn", "Fire", "Forward", 2, 5000, "Court Jester", "IX", "When Zorn & Thorn enters the field or attacks, choose 1 Forward opponent controls. It gains \"If possible, this Forward must block.\" until the end "
				+ "of the turn."));
		assertEquals(List.of("Foe2"), names(mw.p1MustBlock));
	}

	// =========================================================================================
	// Opus 22
	// =========================================================================================

	@Test
	void sephirothCanBeCastUntilTheEndOfTheTurnOnly() {
		for (boolean nextTurn : new boolean[] { false, true }) {
			MainWindow mw = board();
			p1(mw, foe(3, 9000));
			mw.p1ForwardStates.set(0, CardState.DULL);
			payers(mw, "Ice", 3);
			CardData c = dealt("Sephiroth", "Ice", "Forward", 3, 7000, "SOLDIER", "VII", "When Sephiroth enters the field, your opponent discards 1 card.[[br]]《Ice》《2》, remove Sephiroth in your hand from the game: Choose 1 dull Forward. "
				+ "Break it. Until the end of your turn, you can cast Sephiroth removed by this ability's cost. You can only use this ability if Sephiroth is in your "
				+ "hand.");
			p2HandHolds(mw, c);
			uses(mw, c, 0);
			assertEquals(List.of(), p1Field(mw));
			if (nextTurn) mw.turnPhases().runEndPhase(false, () -> { });
			for (int i = 0; i < 3; i++) mw.p2BackupStates[i] = CardState.ACTIVE;
			assertEquals(!nextTurn, new ComputerPlayer(mw).tryP2BzPlay());
		}
	}

	@Test
	void theCpuWeighsWhatOpus22Offers() {
		holds(dealt("Folka", "Water", "Forward", 3, 7000, "Sworn Six of Paladia", "FFBE", "Remove Folka from the game: During this turn, your opponent may only declare attack once."), "Water", 0, mw -> p1(mw, foe(5, 9000), foe(4, 9000)));
		weighs(() -> dealt("Rinoa", "Ice", "Backup", 3, 0, "Resistance Fighter", "VIII", "《Dull》, put Rinoa into the Break Zone: Your opponent discards 2 cards. You can only use this ability during your turn."), "Ice", 0, mw -> {}, mw -> p1HandHolds(mw, foe(1, 1000), foe(1, 1000)));
		holds(dealt("Red Mage", "Fire", "Backup", 2, 0, "Standard Unit", "V", "《Dull》: Choose 1 Forward of cost 5 or less. It gains \"This Forward cannot block.\" until the end of the turn."), "Fire", 0, mw -> p1(mw, foe(5, 9000)));
		weighs(() -> dealt("Lulu", "Lightning", "Forward", 2, 5000, "Guardian", "X", "Discard 1 Summon: Choose 1 Forward. Deal it 5000 damage."), "Lightning", 0,
				mw -> { p1(mw, foe(5, 9000)); p2HandHolds(mw, summon("Discarded")); },
				mw -> { p1(mw, foe(5, 5000)); p2HandHolds(mw, summon("Discarded")); });
		weighs(() -> dealt("Summoner", "Earth", "Backup", 2, 0, "Standard Unit", "XI", "《1》《Dull》, discard 1 Earth card, put Summoner into the Break Zone: Choose 1 Earth Summon in your Break Zone. You can cast it at any time you could "
				+ "normally cast it this turn. The cost required to cast it is reduced by 3."), "Earth", 2,
				mw -> { p1(mw, foe(5, 9000)); p2HandHolds(mw, fwd("Held", "Earth", 1, 1000)); p2BreakZoneHolds(mw, earthSummon(9)); },
				mw -> { p1(mw, foe(5, 9000)); p2HandHolds(mw, fwd("Held", "Earth", 1, 1000)); p2BreakZoneHolds(mw, earthSummon(4)); });
	}

	private static CardData earthSummon(int cost) { return dealt("Back", "Earth", "Summon", cost, 0, null, null, "Choose 1 Forward. Break it."); }

	@Test
	void theCpuStopsAnAttackWithFolkaOnlyWhereOneMoreWouldEndTheGame() {
		for (int taken : new int[] { 0, 5 }) {
			MainWindow mw = board();
			p1(mw, foe(5, 9000), foe(4, 9000), foe(3, 9000));
			for (int i = 0; i < 3; i++) mw.p1ForwardPlayedOnTurn.set(i, -1);
			p2TookDamage(mw, taken);
			p2(mw, dealt("Folka", "Water", "Forward", 3, 7000, "Sworn Six of Paladia", "FFBE", "Remove Folka from the game: During this turn, your opponent may only declare attack once."));
			ready(mw);
			toPhase(mw, GameState.Player.P1, GameState.GamePhase.ATTACK);
			assertEquals(taken == 5, new ComputerPlayer(mw).playInWindow(PriorityWindow.ATTACK_PREPARATION, null), taken + " damage");
		}
	}

	@Test
	void theCpuPaysForWhatShantottoRemovesOnlyWhenItIsMoreThanItLoses() {
		for (boolean better : new boolean[] { true, false }) {
			MainWindow mw = board();
			p1(mw, better ? foe(4, 7000) : foe(6, 9000));
			p2(mw, fwd("Own", "Fire", better ? 7 : 1, 9000));
			payers(mw, "Earth", 5);
			enters(mw, false, dealt("Shantotto", "Earth", "Forward", 4, 9000, "Mage", "DFF", "When Shantotto enters the field, you may pay 《Earth》《Earth》《Earth》《Earth》《Earth》. When you do so, remove all the Forwards and Monsters other than "
				+ "Shantotto from the game."));
			assertEquals(better ? List.of("Foe4") : List.of(), p1Field(mw));
			assertEquals(better ? List.of("Own", "Shantotto") : List.of("Shantotto"), p2Field(mw));
		}
	}

	@Test
	void theCpuCastsNoMedusaThatMustChooseHerself() {
		for (boolean alone : new boolean[] { true, false }) {
			MainWindow mw = board();
			if (!alone) p1(mw, foe(5, 9000));
			payers(mw, "Ice", 3);
			p2HandHolds(mw, dealt("Medusa", "Ice", "Forward", 3, 7000, "Medusa", "III", "When Medusa enters the field, choose 1 Forward. Place 1 Petrification Counter on it and it gains \"If a Petrification Counter is placed on this "
				+ "Forward, this Forward cannot attack or block.\" and \"《5》: Remove all Petrification Counters from this Forward.\" (These effects do not end at the "
				+ "end of the turn.)"));
			assertEquals(!alone, new ComputerPlayer(mw).castFromHandIfAble());
		}
	}

	@Test
	void theCpuPicksTheOptionAndTheCardItCanUse() {
		MainWindow mw = board();
		p1HandHolds(mw, foe(1, 1000), foe(1, 1000));
		payers(mw, "Ice", 2);
		enters(mw, false, dealt("Kurasame", "Ice", "Forward", 7, 9000, "Agito Cadet", "TYPE-0", "When Kurasame enters the field, select 1 of the 2 following actions.[[br]]\"Choose up to the same number of Characters as the Ice Backups you "
				+ "control. Dull them and Freeze them.\"[[br]]\"Your opponent discards 1 card for each Ice Backup you control.\""));
		assertEquals(0, mw.gameState.getP1Hand().size(), "Kurasame, with nobody to dull");

		CardData c = dealt("Helena Leonis", "Wind", "Forward", 3, 7000, "Green Mage", "FFBE", "《C》: Reveal the top 2 cards of your deck. Remove 1 card among them from the game and put the other to the bottom of your deck. You can cast it at any "
				+ "time you could normally cast it this turn. The cost required to cast it is reduced by 2. You can only use this ability during your turn and only once "
				+ "per turn.");
		mw = boardWith(c, "Wind", 3, m -> {
			p2DeckIs(m, fwd("Too dear", "Lightning", 9, 9000), fwd("Fits", "Wind", 5, 9000), foe(1, 1000), foe(1, 1000));
			m.gameState.addP2Crystals(1);
		});
		assertTrue(usesInMain(mw, c));
		assertTrue(new ComputerPlayer(mw).tryP2BzPlay());
		resolve(mw);
		assertEquals(List.of("Fits", "Helena Leonis"), p2Field(mw));
	}

	// =========================================================================================
	// Opus 21
	// =========================================================================================

	@Test
	void queenTakesNoDamageWhileSheAttacks() {
		for (boolean attacking : new boolean[] { false, true }) {
			MainWindow mw = board();
			CardData c = dealt("Queen", "Lightning", "Forward", 3, 7000, "Class Zero Cadet", "DFF", "Haste[[br]]If Queen is attacking, Queen gains \"If Queen is dealt damage, the damage becomes 0 instead.\" and \"Queen cannot be chosen by your "
				+ "opponent's Summons or abilities.\"[[br]]《Lightning》《Lightning》: Queen gains +2000 power until the end of the turn. You can only use this ability if "
				+ "you control 2 or more Job Class Zero Cadet .");
			p2(mw, c);
			if (attacking) {
				toPhase(mw, GameState.Player.P2, GameState.GamePhase.ATTACK);
				mw.p2DeclaredAttackers.add(c);
			}
			effect(mw, true, ctx -> ctx.damageTarget(slot(false, 0), 1000));
			assertEquals(attacking ? 0 : 1000, mw.p2ForwardDamage.get(0));
		}
	}

	@Test
	void theCpuKeepsACrystalForSomethingItBreaks() {
		assertEquals(1, with(foe(4, 20000), () -> dealt("Gunbreaker", "Fire", "Forward", 3, 7000, "Standard Unit", "XIV", "When Gunbreaker enters the field, you may pay 《C》. When you do so, choose 1 Forward. Deal it 8000 damage.")).gameState.getP2Crystals());
		assertEquals(0, with(foe(4, 8000), () -> dealt("Gunbreaker", "Fire", "Forward", 3, 7000, "Standard Unit", "XIV", "When Gunbreaker enters the field, you may pay 《C》. When you do so, choose 1 Forward. Deal it 8000 damage.")).gameState.getP2Crystals());

		CardData c = dealt("Gilgamesh", "Lightning", "Forward", 4, 8000, "Praetorian", "DFF", "《C》: Until the end of the turn, Gilgamesh gains Haste, Brave and \"Gilgamesh can attack twice in the same turn.\"");
		MainWindow mw = boardWith(c, "Lightning", 0, m -> m.gameState.addP2Crystals(1));
		toPhase(mw, GameState.Player.P2, GameState.GamePhase.MAIN_2);
		assertFalse(usesInMain(mw, c), "a second attack, bought when the attacks are over");
		acts(dealt("Gilgamesh", "Lightning", "Forward", 4, 8000, "Praetorian", "DFF", "《C》: Until the end of the turn, Gilgamesh gains Haste, Brave and \"Gilgamesh can attack twice in the same turn.\""), "Lightning", 0, m -> m.gameState.addP2Crystals(1));
	}

	@Test
	void theCpuWeighsWhatOpus21Offers() {
		weighs(() -> dealt("Vermilion Bird l'Cie Caetuna", "Fire", "Backup", 2, 0, "L'Cie", "TYPE-0", "《Dull》: Choose 1 Forward. If it is put from the field into the Break Zone this turn, remove it from the game instead.[[br]]《Dull》, put 3 Backups into "
				+ "the Break Zone: Choose 2 Forwards. Deal them 10000 damage."), "Fire", 3, mw -> p1(mw, foe(5, 12000)), mw -> p1(mw, foe(6, 9000), foe(5, 9000)));
		weighs(() -> dealt("Fomor", "Ice", "Monster", 2, 0, "Undead", "MOBIUS", "《Dull》, put Fomor into the Break Zone: Choose 1 dull Forward. Deal it 4000 damage. If your opponent has 2 cards or less in their hand, deal it 7000 "
				+ "damage instead."), "Ice", 0,
				mw -> { p1(mw, foe(5, 7000)); mw.p1ForwardStates.set(0, CardState.DULL); p1HandHolds(mw, many(3)); },
				mw -> { p1(mw, foe(5, 7000)); mw.p1ForwardStates.set(0, CardState.DULL); });
		holds(dealt("Onion Knight", "Fire", "Forward", 4, 8000, "Onion Knight/Warrior of Light", "DFF", "Haste[[br]][[s]]Sword & Sorcery[[/]] 《S》: Deal 10000 damage to the Forward that blocks Onion Knight."), "Fire", 0, mw -> p1(mw, foe(6, 9000)));
		holds(dealt("Ram", "Earth", "Monster", 2, 0, "Ram", "MOBIUS", "《Earth》《Dull》: Choose 1 Forward. It gains +3000 power until the end of the turn. Ram will not activate during your next Active Phase."), "Earth", 1, mw -> { p1(mw, foe(5, 9000)); p2(mw, fwd("Mate", "Fire", 1, 1000)); });

		MainWindow mw = acts(dealt("Griever", "Ice", "Forward", 6, 9000, "Griever", "MOBIUS", "《Dull》: Select 1 of the 2 following actions.[[br]]\"Choose 1 dull Forward opponent controls. Break it.\"[[br]]\"Your opponent discards 1 card.\""), "Ice", 0, m -> { p1(m, foe(5, 9000)); p1HandHolds(m, foe(1, 1000)); });
		assertEquals(0, mw.gameState.getP1Hand().size(), "Griever's discard, with nobody dull to break");

		mw = boardWith(dealt("Ash", "Earth", "Forward", 3, 7000, "Monk", "SOPFFO", "Brave[[br]]《Dull》: Choose 1 Forward. It gains Brave until the end of the turn."), "Earth", 0, m -> { p1(m, foe(5, 9000)); p2(m, fwd("Has it", "Fire", 6, 9000, "First Strike[[br]]Brave"), fwd("Mate", "Fire", 5, 6000)); });
		assertTrue(usesInMain(mw, mw.p2ForwardCards.get(0)));
		assertTrue(mw.gameLogText().contains("chose Mate"), mw.gameLogText());
	}

	@Test
	void theCpuUsesSwordAndSorceryOnTheForwardThatBlocks() {
		MainWindow mw = board();
		p1(mw, foe(6, 9000));
		p2(mw, dealt("Onion Knight", "Fire", "Forward", 4, 8000, "Onion Knight/Warrior of Light", "DFF", "Haste[[br]][[s]]Sword & Sorcery[[/]] 《S》: Deal 10000 damage to the Forward that blocks Onion Knight."));
		p2HandHolds(mw, fwd("Onion Knight", "Fire", 1, 1000));
		fightsAsItAttacks(mw);
		assertEquals(List.of(), p1Field(mw));
		assertEquals(List.of("Onion Knight"), p2Field(mw));
	}

	@Test
	void theCpuTakesTheCardsThatCount() {
		MainWindow mw = board();
		p1(mw, foe(5, 9000));
		p2BreakZoneHolds(mw, fwd("A", "Fire", 5, 9000), fwd("B", "Fire", 5, 9000), fwd("C", "Fire", 5, 9000));
		enters(mw, false, dealt("Ultimecia", "Ice", "Forward", 5, 9000, "Witch", "VIII", "Ultimecia cannot be chosen by your opponent's Summons.[[br]]When Ultimecia enters the field, remove up to 5 Characters of cost 5 or more in your "
				+ "Break Zone from the game. When you removed 1 or more cards, choose the same number of Characters as the cards you removed this way. Dull them and "
				+ "Freeze them. Your opponent discards 1 card."));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "Ultimecia removes no more than there are to dull");
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0));

		mw = board();
		hold(mw, true, mw.gameState.getP1BreakZone(), dealt("S1", "Fire", "Summon", 9, 0, null, null, ""), dealt("S2", "Fire", "Summon", 9, 0, null, null, ""),
				fwd("A", "Fire", 1, 1000), fwd("B", "Fire", 1, 1000));
		enters(mw, false, dealt("Irvine", "Lightning", "Forward", 3, 7000, "Sniper", "VIII", "When Irvine enters the field or attacks, choose up to 2 cards in your opponent's Break Zone. Remove them from the game. If 2 Characters are removed "
				+ "from the game by this effect, until the end of the turn, Irvine gains +2000 power, Haste and First Strike."));
		assertEquals(9000, mw.effectiveP2ForwardPower(0), "Irvine takes the two Characters");

		mw = acts(dealt("Emperor Gestahl", "Lightning", "Backup", 2, 0, "Emperor", "VI", "《1》《Dull》, put Emperor Gestahl into the Break Zone: Choose 4 cards in your opponent's Break Zone. Remove them from the game. If these cards are of "
				+ "the same card type, also draw 1 card."), "Lightning", 1, m -> {
			hold(m, true, m.gameState.getP1BreakZone(), dealt("S1", "Fire", "Summon", 9, 0, null, null, ""), dealt("S2", "Fire", "Summon", 9, 0, null, null, ""));
			hold(m, true, m.gameState.getP1BreakZone(), many(4));
		});
		assertEquals(1, mw.gameState.getP2Hand().size(), "Emperor Gestahl takes four of one type");
	}

	@Test
	void theCpuAnswersTheLastAttackWithNinja() {
		MainWindow mw = board();
		p1(mw, foe(5, 9000));
		mw.p1ForwardPlayedOnTurn.set(0, -1);
		p2TookDamage(mw, 6);
		payers(mw, "Water", 2);
		mw.gameState.addP2Crystals(1);
		p2HandHolds(mw, dealt("Ninja", "Water", "Forward", 5, 7000, "Standard Unit", "XIV", "Back Attack[[br]]Before paying the cost to cast Ninja, you can pay 《C》 to reduce the cost required to cast Ninja by 3.[[br]]When Ninja enters the "
				+ "field, choose 1 Forward opponent controls. Return it to its owner's hand."));
		toPhase(mw, GameState.Player.P1, GameState.GamePhase.ATTACK);
		if (!new ComputerPlayer(mw).playInWindow(PriorityWindow.ATTACK_PREPARATION, null)) {
			mw.p1DeclaredAttackers.add(mw.p1ForwardCards.get(0));
			new ComputerPlayer(mw).playInWindow(PriorityWindow.ATTACK_DECLARED, null);
		}
		resolve(mw);
		assertEquals(List.of(), p1Field(mw));
	}

	// =========================================================================================
	// Opus 20
	// =========================================================================================

	@Test
	void auronShieldsThePlayerForThisTurnOnly() {
		for (boolean nextTurn : new boolean[] { false, true }) {
			MainWindow mw = board();
			CardData c = dealt("Auron", "Fire", "Forward", 5, 9000, "Guardian", "X", "《0》: During this turn, the next damage dealt to you becomes 0 and deal Auron 8000 damage instead. You can only use this ability once per turn.");
			p2(mw, c);
			uses(mw, c, 0);
			if (nextTurn) mw.turnPhases().runEndPhase(false, () -> { });
			mw.p2TakeDamage();
			resolve(mw);
			assertEquals(nextTurn ? 1 : 0, mw.gameState.getP2DamageZone().size());
			assertEquals(nextTurn ? 0 : 8000, mw.p2ForwardDamage.get(0));
		}
	}

	@Test
	void terraNeedsAnotherCategoryViForwardInTheParty() {
		for (String category : new String[] { "VI", "VII" }) {
			MainWindow mw = board();
			CardData c = dealt("Terra", "Ice", "Forward", 4, 8000, "Magitek Knight", "VI", "When Terra forms a party with a Category VI Forward and attacks, you may cast 1 Summon of cost 4 or less from your hand without paying the cost."),
					mate = dealt("Mate", "Ice", "Forward", 1, 1000, null, category, "");
			p2(mw, c, mate);
			p2HandHolds(mw, summon("Free"));
			mw.autoAbilityTriggers.triggerAutoAbilitiesForPartyAttack(false, List.of(c, mate));
			resolve(mw);
			assertEquals(category.equals("VI") ? List.of("Free") : List.of(), p2BreakZone(mw), category);
		}
	}

	@Test
	void theCpuWeighsWhatOpus20Offers() {
		weighs(() -> dealt("Fisher", "Water", "Backup", 2, 0, "Standard Unit", "XIV", "《Dull》, put Fisher into the Break Zone: Draw 1 card for every 10 Water cards in your Break Zone."), "Fire", 0,
				mw -> p2BreakZoneHolds(mw, many(3)),
				mw -> { for (int i = 0; i < 20; i++) p2BreakZoneHolds(mw, fwd("W" + i, "Water", 1, 1000)); });
		holds(dealt("Miner", "Earth", "Backup", 3, 0, "Standard Unit", "XIV", "《2》《Dull》, put Miner into the Break Zone: Draw 1 card."), "Fire", 2, mw -> {});
		holds(dealt("Knight", "Ice", "Backup", 2, 0, "Standard Unit", "V", "《Dull》, put Knight into the Break Zone: Choose 1 Forward of cost 3 or less. Dull it. You can only use this ability during your turn."), "Ice", 0, mw -> p1(mw, foe(3, 9000)));
		weighs(() -> dealt("Tifa", "Earth", "Forward", 1, 9000, "AVALANCHE Operative", "VII", "《2》: Tifa can attack once more this turn. You can only pay with CP produced by Backups to use this ability."), "Fire", 2, mw -> p1(mw, foe(4, 20000)), mw -> {});
		MainWindow mw = boardWith(dealt("Tifa", "Earth", "Forward", 1, 9000, "AVALANCHE Operative", "VII", "《2》: Tifa can attack once more this turn. You can only pay with CP produced by Backups to use this ability."), "Fire", 2, m -> {});
		mw.p2ForwardPlayedOnTurn.set(0, mw.gameState.getTurnNumber());
		assertFalse(new ComputerPlayer(mw).tryP2UseAbility(mw.p2ForwardCards.get(0), false, CardState.ACTIVE, mw.gameState.getTurnNumber(), () -> {}, () -> {}),
				"Tifa cannot attack this turn at all");
		holds(dealt("Hippokampos", "Water", "Monster", 3, 8000, "Artificial Lifeform", "XIV", "Dull 3 active Characters other than Hippokampos: Deal 1000 damage for every 2 Characters you control to all the Forwards opponent controls. Then, "
				+ "until the end of the turn, Hippokampos also becomes a Forward with 8000 power. You can only use this ability once per turn."), "Fire", 0, m -> { p1(m, foe(5, 20000)); p2(m, fwd("A", "Fire", 5, 9000), fwd("B", "Fire", 5, 9000), fwd("C", "Fire", 5, 9000)); });
		mw = acts(dealt("Hippokampos", "Water", "Monster", 3, 8000, "Artificial Lifeform", "XIV", "Dull 3 active Characters other than Hippokampos: Deal 1000 damage for every 2 Characters you control to all the Forwards opponent controls. Then, "
				+ "until the end of the turn, Hippokampos also becomes a Forward with 8000 power. You can only use this ability once per turn."), "Fire", 4, m -> { p1(m, foe(5, 3000)); p2(m, fwd("A", "Fire", 5, 9000), fwd("B", "Fire", 5, 9000)); });
		assertEquals(List.of(CardState.ACTIVE, CardState.ACTIVE), mw.p2ForwardStates, "it dulls Backups for that before its attackers");
	}

	@Test
	void theCpuBringsNothingBackThatCannotStayOrHasNothingToDo() {
		for (boolean another : new boolean[] { true, false }) {
			MainWindow mw = board();
			p2BreakZoneHolds(mw, dealt("Edge", "Wind", "Forward", 3, 7000, "Prince/Ninja", "IV", "When Edge enters the field, select 1 of the 3 following actions. If Edge was cast, select up to 3 of the 3 following actions instead. \"Choose 1 "
				+ "Forward. It gains +2000 power until the end of the turn.\" \"Choose up to 2 cards from either player's Break Zone. Remove them from the game.\" "
				+ "\"Edge gains Haste until the end of the turn.\"[[br]]《2》《C》: Play Edge onto the field. You can only use this ability during your turn and if Edge is "
				+ "in the Break Zone."));
			if (another) p2(mw, fwd("Edge", "Fire", 1, 1000));
			payers(mw, "Fire", 2);
			mw.gameState.addP2Crystals(1);
			assertEquals(!another, usesFromBreakZone(mw), "Edge");

			mw = board();
			if (!another) p1(mw, foe(3, 9000));
			p2BreakZoneHolds(mw, dealt("Zenos", "Dark", "Forward", 4, 9000, "Reaper", "XIV", "You can cast Zenos from your Break Zone.[[br]]When Zenos enters the field from the Break Zone, at the end of the turn, remove Zenos from the "
				+ "game.[[br]]When Zenos enters the field, choose 1 Forward of cost 3 or less. Break it. When it is put from the field into the Break Zone this turn, "
				+ "select 1 of the 2 following actions. \"Your opponent discards 1 card.\" \"Zenos gains Haste until the end of the turn.\""));
			payers(mw, "Fire", 4);
			mw.syncBzSelfCastPlayables(false);
			assertEquals(!another, new ComputerPlayer(mw).tryP2BzPlay(), "Zenos");
		}
	}

	@Test
	void theCpuPaysOnlyForWhatItsCardsOfOpus20BreakOrTake() {
		assertEquals(1, with(foe(5, 20000), () -> dealt("Palom", "Fire", "Forward", 2, 5000, "Black Mage", "IV", "When Palom enters the field, you may pay 《C》. When you do so, choose 1 Forward. Deal it 8000 damage.[[br]]Put Palom and 1 Card Name Porom into the "
				+ "Break Zone: Choose 1 Forward. Deal it 10000 damage.")).gameState.getP2Crystals(), "Palom");
		assertEquals(0, with(foe(5, 8000), () -> dealt("Palom", "Fire", "Forward", 2, 5000, "Black Mage", "IV", "When Palom enters the field, you may pay 《C》. When you do so, choose 1 Forward. Deal it 8000 damage.[[br]]Put Palom and 1 Card Name Porom into the "
				+ "Break Zone: Choose 1 Forward. Deal it 10000 damage.")).gameState.getP2Crystals(), "Palom");

		for (boolean alone : new boolean[] { true, false }) {
			MainWindow mw = board();
			CardData kefka = dealt("Kefka", "Fire", "Forward", 4, 8000, "Mage", "VI", "When Kefka enters the field, remove up to 3 Job Warring Triad with different names in your Break Zone from the game. Then, place 1 Magic Counter on "
				+ "Kefka for each card you removed due to this ability.[[br]]At the end of each of your turns, you may remove any number of Magic Counters from Kefka. "
				+ "When you do so, choose up to the same number of Forwards as the Magic Counters you removed. Deal them 9000 damage.");
			p2(mw, kefka);
			if (!alone) p1(mw, foe(5, 9000));
			mw.gameState.placeCounters(kefka, "Magic", 3);
			mw.autoAbilityTriggers.triggerAutoAbilitiesForEndOfTurn(false);
			resolve(mw);
			assertEquals(alone ? 3 : 2, mw.gameState.getCounters(kefka, "Magic"));
		}

		MainWindow mw = board();
		hold(mw, true, mw.gameState.getP1BreakZone(), many(2));
		p1(mw, fwd("Theirs", "Ice", 6, 7000));
		enters(mw, false, dealt("The Demon", "Fire", "Forward", 7, 9000, "Warring Triad", "MOBIUS", "When The Demon enters the field or attacks, select 1 of the 3 following actions. \"Choose 1 Forward. Remove all the cards in your opponent's Break "
				+ "Zone from the game. Deal it 1000 damage for each card removed by this effect.\" \"Name 1 Element. Deal 7000 damage to all Forwards of the named "
				+ "Element.\" \"Name 1 Job. Deal 8000 damage to all Forwards with the named Job.\""));
		assertEquals(List.of(), p1Field(mw), "The Demon names an Element for 7000, not 1000 for each of two cards");

		mw = board();
		p1(mw, foe(5, 9000), fwd("Able", "Fire", 4, 9000, "Able cannot be broken.[[br]]When Able attacks, draw 1 card."));
		enters(mw, false, dealt("Meliadoul", "Water", "Forward", 3, 7000, "Knight Templar", "PICTLOGICA", "When Meliadoul enters the field, choose 1 Forward opponent controls. As long as Meliadoul is on the field, it loses all its abilities.[[br]]Damage 3 "
				+ "-- Meliadoul gains +1000 power."));
		assertTrue(mw.gameLogText().contains("chose Able"), "Meliadoul silences one with something to lose");

		mw = board();
		p2(mw, backup("Dear", "Fire", 5, ""));
		p2HandHolds(mw, backup("Cheap", "Fire", 1, ""));
		enters(mw, false, dealt("Botanist", "Wind", "Backup", 3, 0, "Standard Unit", "XIV", "When Botanist enters the field, you may remove 1 Backup without 《Multicard》 you control from the game. When you do so, play 1 Backup from your hand "
				+ "onto the field. Its auto-ability will not trigger."));
		assertEquals("Dear", mw.p2BackupCards[0].name(), "Botanist");

		mw = board();
		p1(mw, foe(5, 3000));
		CardData frimelda = dealt("Frimelda", "Water", "Forward", 3, 7000, "Sword Saint", "PICTLOGICA", "When Frimelda attacks, draw 1 card, then discard 1 card. When you discard a Forward by this effect, choose 1 Forward. Until the end of the turn, it "
				+ "loses 3000 power and Frimelda gains +3000 power.");
		p2(mw, frimelda);
		p2HandHolds(mw, summon("Kept"), fwd("Discarded", "Fire", 1, 1000));
		attacks(mw, frimelda);
		assertEquals(List.of(), p1Field(mw), "Frimelda discards the Forward");
	}

	@Test
	void theCpuTurnsAnAbilityOntoCalbrenaAndLeavesASummonAlone() {
		for (boolean summon : new boolean[] { false, true }) {
			MainWindow mw = board();
			p2(mw, fwd("Dear", "Fire", 6, 6000));
			p2HandHolds(mw, dealt("Calbrena", "Ice", "Forward", 3, 7000, "Doll", "IV", "Back Attack[[br]]When Calbrena enters the field, choose 1 ability that is choosing only 1 Character either player controls. The ability is now "
				+ "choosing Calbrena instead, if possible.[[br]]When Calbrena is dealt damage by a Forward opponent controls, choose 1 Forward opponent controls. Deal "
				+ "it damage equal to Calbrena's power."), fwd("Held", "Ice", 1, 1000));
			payers(mw, "Ice", 3);
			faces(mw, summon, "Choose 1 Forward. Deal it 6000 damage.", slot(false, 0));
			assertEquals(summon ? List.of() : List.of("Calbrena", "Dear"), p2Field(mw));
		}
	}

	@Test
	void theCpuPutsNoDearerCardIntoTheBreakZoneToBringNoctisBack() {
		for (boolean cheap : new boolean[] { false, true }) {
			MainWindow mw = board();
			CardData c = dealt("Noctis", "Earth", "Forward", 3, 7000, "Prince", "XV", "When Noctis is put from the field into the Break Zone, you may put 1 Character you control into the Break Zone. When you do so, play Noctis from the "
				+ "Break Zone onto the field dull. Noctis gains +2000 power. (This effect does not end at the end of the turn.)");
			p2(mw, c, fwd("Dear", "Fire", 6, 9000));
			if (cheap) p2(mw, backup("Cheap", "Fire", 1, ""));
			effect(mw, false, ctx -> ctx.breakTarget(slot(false, 0)));
			assertEquals(cheap ? List.of("Dear", "Noctis") : List.of("Dear"), p2Field(mw));
		}
	}

	// =========================================================================================
	// Opus 19
	// =========================================================================================

	@Test
	void prisheAnswersHerOwnWarp() {
		MainWindow mw = board();
		p1(mw, foe(5, 9000));
		payers(mw, "Ice", 2);
		payers(mw, "Earth", 2);
		p2HandHolds(mw, dealt("Prishe", "Ice/Earth", "Forward", 3, 9000, "Abhorrent One/Monk", "XI", "Warp 2 -- 《Ice》《Earth》《2》[[br]]When Prishe in your hand is removed from the game due to Warp, choose 1 Forward. Deal it 8000 damage.[[br]]When Prishe "
				+ "enters the field, choose up to 1 Forward and up to 1 Backup. Dull them and Freeze them."));
		assertTrue(new ComputerPlayer(mw).warpCastIfAble());
		resolve(mw);
		assertEquals(8000, mw.p1ForwardDamage.get(0));
	}

	@Test
	void discountsOnTheNextCardOfAKindAddUpAndEndWithTheTurn() {
		MainWindow mw = board();
		CardData c = dealt("Fang", "Fire", "Forward", 4, 8000, "Commando/L'Cie", "DFF", "Haste[[br]]When Fang attacks, during this turn, the cost required to cast your next Card Name Bahamut is reduced by 2.[[br]]When you cast a Fire "
				+ "Summon, activate Fang. Fang gains \"If Fang deals damage to your opponent, the damage becomes 2 instead.\" until the end of the turn."), bahamut = dealt("Bahamut", "Fire", "Summon", 5, 0, null, null, "");
		p2(mw, c);
		mw.gameState.getIdentity().put(bahamut, false);
		attacks(mw, c);
		assertEquals(3, mw.castCostFor(bahamut, false));
		attacks(mw, c);
		assertEquals(1, mw.castCostFor(bahamut, false));
		mw.turnPhases().runEndPhase(false, () -> { });
		assertEquals(5, mw.castCostFor(bahamut, false));
	}

	@Test
	void theCpuWeighsWhatOpus19Offers() {
		weighs(() -> dealt("Veriaulde", "Wind/Lightning", "Forward", 2, 7000, "Yuke", "FFCC", "If a Guinea Pig Counter is placed on Veriaulde, Veriaulde gains \"When Veriaulde attacks, dull all the Forwards opponent controls.\" and Veriaulde's "
				+ "power becomes 9000.[[br]]Remove the top 5 cards of your deck from the game: Place 1 Guinea Pig Counter on Veriaulde."), "Wind", 0,
				mw -> { p1(mw, foe(5, 9000), foe(4, 9000)); p2DeckIs(mw, many(5)); },
				mw -> { p1(mw, foe(5, 9000), foe(4, 9000)); p2DeckIs(mw, many(30)); });
		acts(dealt("Cherukiki", "Fire/Wind", "Forward", 5, 5000, "White Mage", "XI", "《Dull》: Search for up to 1 Card Name Kukki-Chebukki and up to 1 Card Name Makki-Chebukki and play them onto the field."), "Fire", 0, mw -> { p1(mw, foe(5, 9000)); p2DeckIs(mw, fwd("A", "Fire", 1, 1000), fwd("Makki-Chebukki", "Wind", 3, 6000), fwd("B", "Fire", 1, 1000)); });
		holds(dealt("Cherukiki", "Fire/Wind", "Forward", 5, 5000, "White Mage", "XI", "《Dull》: Search for up to 1 Card Name Kukki-Chebukki and up to 1 Card Name Makki-Chebukki and play them onto the field."), "Fire", 0, mw -> p1(mw, foe(5, 9000)));
		weighs(() -> dealt("The Deathlord", "Earth", "Backup", 2, 0, "Deathlord", "PICTLOGICA", "《Earth》《Earth》《1》《Dull》, put The Deathlord into the Break Zone: Choose up to 2 Characters in your Break Zone. Add them to your hand. The Deathlord "
				+ "deals you 1 point of damage."), "Earth", 3,
				mw -> p2BreakZoneHolds(mw, fwd("Cheap", "Fire", 1, 1000)),
				mw -> p2BreakZoneHolds(mw, fwd("A", "Fire", 6, 9000), fwd("B", "Fire", 6, 9000)));
		weighs(() -> dealt("Nu Mou", "Ice", "Backup", 2, 0, "Standard Unit", "XII", "《Dull》, put Nu Mou into the Break Zone: Choose 1 Character. Dull it and Freeze it."), "Ice", 0, mw -> p1(mw, foe(1, 1000)), mw -> { p1(mw, foe(6, 9000)); p2(mw, fwd("Mate", "Ice", 4, 8000)); });
		weighs(() -> dealt("Matoya", "Wind", "Forward", 3, 7000, "Dancer", "FFL", "《Wind》《Wind》《1》, put Matoya into the Break Zone: Deal 4000 damage to all the Forwards opponent controls."), "Wind", 3, mw -> p1(mw, foe(1, 1000)), mw -> p1(mw, foe(5, 4000), foe(4, 4000)));
		holds(dealt("Makki-Chebukki", "Wind", "Forward", 3, 6000, "Ranger", "XI", "《Dull》: Your opponent puts the top card of their deck into the Break Zone. You can only use this ability once per turn."), "Wind", 0, mw -> hold(mw, true, mw.gameState.getP1MainDeck(), many(30)));

		CardData ace = dealt("Ace", "Fire", "Forward", 1, 9000, "Class Zero Cadet", "DFF", "When Ace attacks, choose 1 Forward opponent controls. Deal it 10000 damage.[[br]][[s]]Spiral Gambit[[/]] 《S》: Until the end of the turn, Ace gains "
				+ "Brave and \"Ace can attack twice in the same turn.\"");
		MainWindow mw = boardWith(ace, "Fire", 0, m -> {});
		mw.p2ForwardPlayedOnTurn.set(0, mw.gameState.getTurnNumber());
		assertFalse(new ComputerPlayer(mw).tryP2UseAbility(ace, false, CardState.ACTIVE, mw.gameState.getTurnNumber(), () -> {}, () -> {}), "Ace cannot attack this turn");
		acts(dealt("Ace", "Fire", "Forward", 1, 9000, "Class Zero Cadet", "DFF", "When Ace attacks, choose 1 Forward opponent controls. Deal it 10000 damage.[[br]][[s]]Spiral Gambit[[/]] 《S》: Until the end of the turn, Ace gains "
				+ "Brave and \"Ace can attack twice in the same turn.\""), "Fire", 0, m -> {});
	}

	@Test
	void theCpuCastsAceOnlyWithTheFiveCardsHeAsksFor() {
		for (int fire : new int[] { 0, 5 }) {
			MainWindow mw = board();
			payers(mw, "Fire", 1);
			p2BreakZoneHolds(mw, many(fire));
			p2HandHolds(mw, dealt("Ace", "Fire", "Forward", 1, 9000, "Class Zero Cadet", "DFF", "When Ace enters the field, if you don't remove 5 Fire cards from your Break Zone from the game, put Ace into the Break Zone.[[br]]When Ace attacks, "
				+ "choose 1 Forward opponent controls. Deal it 10000 damage.[[br]][[s]]Spiral Gambit[[/]] 《S》: Until the end of the turn, Ace gains Brave and \"Ace can "
				+ "attack twice in the same turn.\""));
			assertEquals(fire == 5, new ComputerPlayer(mw).castFromHandIfAble());
		}
	}

	@Test
	void theCpuWakesItsOwnWhereAnAbilityLetsItChooseEither() {
		MainWindow mw = board();
		p2(mw, dealt("Serah", "Ice", "Forward", 2, 5000, "Ravager", "XIII", "When a Job Moogle enters your field, choose up to 2 Characters. Dull them or activate them. This effect will trigger only once per turn."), fwd("Mate", "Fire", 3, 7000));
		mw.p2ForwardStates.set(1, CardState.DULL);
		enters(mw, false, dealt("Moogle", "Fire", "Forward", 1, 1000, "Moogle", null, ""));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(1));
	}

	@Test
	void theCpuSpendsUndeadPrincessInABattleItWins() {
		MainWindow mw = board();
		p2(mw, fwd("Mate", "Earth", 3, 7000));
		p2BreakZoneHolds(mw, dealt("Undead Princess", "Earth", "Forward", 1, 2000, "Undead", "FFCC", "Put Undead Princess into the Break Zone: Choose 1 Forward. It gains +4000 power until the end of the turn.[[br]]Remove Undead Princess in the Break "
				+ "Zone from the game: Choose 1 Earth Forward. It gains +2000 power until the end of the turn. You can only use this ability during your Main Phase and "
				+ "if Undead Princess is in the Break Zone."));
		assertFalse(usesFromBreakZone(mw), "with nobody opposite");

		mw = board();
		p1(mw, foe(6, 7000));
		p2(mw, fwd("Mine", "Fire", 5, 6000), dealt("Undead Princess", "Earth", "Forward", 1, 2000, "Undead", "FFCC", "Put Undead Princess into the Break Zone: Choose 1 Forward. It gains +4000 power until the end of the turn."));
		fightsAsItAttacks(mw);
		assertEquals(List.of(), p1Field(mw));
		assertTrue(p2Field(mw).contains("Mine"));
	}

	@Test
	void aMonsterActingAsAForwardLeavesTheFieldAsBoth() {
		MainWindow mw = board();
		p2(mw, dealt("Mira", "Earth", "Forward", 2, 5000, "Bounty Hunter", "FFL", "When a Monster you control is put from the field into the Break Zone, choose 1 Forward opponent controls. Deal it 2000 damage."),
				dealt("Cecil", "Fire", "Forward", 4, 8000, "Paladin", "IV", "When a Forward you control is put from the field into the Break Zone, choose 1 Forward opponent controls. Deal it 7000 damage."),
				dealt("Mandragora", "Earth", "Monster", 2, 7000, "Mandragora", "XI", "During your turn, Mandragora also becomes a Forward with 7000 power."));
		p1(mw, foe(5, 10000));
		effect(mw, false, ctx -> ctx.breakTarget(new ForwardTarget(false, 0, ForwardTarget.CardZone.MONSTER)));
		assertEquals(9000, mw.p1ForwardDamage.get(0), "Mira's 2000 for a Monster and Cecil's 7000 for a Forward");
	}

	// =========================================================================================
	// "Cast it without paying the cost.": out of the Break Zone, as the ability resolves
	// =========================================================================================

	private static CardData iedolas() {
		return backup("Iedolas", "Water", 4, "《Dull》, put Iedolas into the Break Zone: Choose 1 Summon of cost 4 or less in your Break Zone. Cast it without paying the cost. "
				+ "Remove that Summon from the game after use instead of putting it in the Break Zone.");
	}

	private static CardData bolt(int cost, int damage) {
		return dealt("Bolt" + cost, "Fire", "Summon", cost, 0, null, null, "Choose 1 Forward. Deal it " + damage + " damage.");
	}

	@Test
	void iedolasCastsHisSummonAsHisAbilityResolves() {
		CardData iedolas = iedolas();
		MainWindow mw = acts(iedolas, "Fire", 0, m -> {
			p1(m, foe(5, 9000));
			p2BreakZoneHolds(m, bolt(5, 9000), bolt(4, 9000));
		});
		assertEquals(List.of(), p1Field(mw), "broken before anybody does anything else");
		assertEquals(List.of("Bolt5", "Iedolas"), p2BreakZone(mw));
		assertEquals(List.of("Bolt4"), names(mw.gameState.getP2PermanentRfp()));
		assertTrue(mw.bzPlayableP2.isEmpty());
	}

	@Test
	void theCpuKeepsIedolasUntilASummonHasSomethingToHit() {
		holds(iedolas(), "Fire", 0, mw -> p2BreakZoneHolds(mw, bolt(4, 9000)));
		holds(iedolas(), "Fire", 0, mw -> { p1(mw, foe(5, 9000)); p2BreakZoneHolds(mw, bolt(5, 9000)); });
	}

	@Test
	void theCpuTakesNanaasSummonOnlyForWhatItHits() {
		String text = "When Nanaa Mihgo enters the field, select 1 of the 2 following actions. \"Choose 1 Forward of cost 2 or less in your opponent's Break Zone. Play it onto your field.\" "
				+ "\"Choose 1 Summon of cost 3 or less in your opponent's Break Zone. Cast it as though you owned it without paying the cost. If you cast it, remove that Summon from the game after use "
				+ "instead of putting it in the Break Zone.\"";
		for (boolean target : new boolean[] { false, true }) {
			MainWindow mw = board();
			CardData taken = bolt(3, 9000);
			hold(mw, true, mw.gameState.getP1BreakZone(), taken, fwd("Small", "Fire", 1, 1000));
			if (target) p1(mw, foe(5, 9000));
			enters(mw, false, dealt("Nanaa Mihgo", "Wind", "Forward", 4, 5000, null, "XI", text));
			// With nothing for the Summon to hit, the Forward is the option that does something.
			assertEquals(target ? List.of("Nanaa Mihgo") : List.of("Nanaa Mihgo", "Small"), p2Field(mw));
			assertEquals(List.of(), p1Field(mw));
			assertEquals(target ? List.of(taken) : List.of(), mw.gameState.getP1PermanentRfp(), "removed for its owner");
		}
	}

	// =========================================================================================
	// Battles, trades and payments the CPU weighs
	// =========================================================================================

	private static CardData ash() {
		return dealt("Ash", "Earth", "Forward", 3, 7000, "Princess", "SOPFFO", "Brave[[br]]The Forwards with Brave other than Ash you control gain +3000 power.[[br]]"
				+ "《Dull》: Choose 1 Forward. It gains Brave until the end of the turn.");
	}

	@Test
	void theCpuCountsThePowerAshGivesWithBrave() {
		MainWindow mw = board();
		p2(mw, fwd("Mine", "Fire", 5, 6000), ash());
		p1(mw, foe(6, 8000));
		fightsAsItAttacks(mw);
		assertEquals(List.of(), p1Field(mw), "6000 and 3000 beat 8000");
		assertEquals(List.of("Ash", "Mine"), p2Field(mw));

		mw = board();
		p2(mw, fwd("Mine", "Fire", 5, 6000), ash());
		p1(mw, foe(6, 10000));
		fightsAsItAttacks(mw);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(mw.p2ForwardCards.size() - 1), "9000 does nothing to 10000");

		// Brave already: she has given it her 3000, and her ability would add nothing.
		mw = board();
		p2(mw, fwd("Mine", "Fire", 5, 6000, "Brave[[br]]"), ash());
		assertEquals(9000, mw.effectiveP2ForwardPower(0));
		p1(mw, foe(6, 10000));
		fightsAsItAttacks(mw);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(mw.p2ForwardCards.size() - 1));
	}

	private static MainWindow farisEnters(int theirs, int own) {
		MainWindow mw = board();
		p1(mw, foe(theirs, 9000));
		p2(mw, fwd("Mine", "Water", own, 9000));
		enters(mw, false, backup("Faris", "Water", 2, "When Faris enters the field, you may remove 1 Forward you control from the game. When you do so, your opponent selects 1 Forward they control. "
				+ "Put it into the Break Zone."));
		return mw;
	}

	@Test
	void theCpuGivesFarisNoForwardDearerThanTheOneYouWouldGiveUp() {
		assertEquals(List.of("Mine"), p2Field(farisEnters(1, 6)));
		for (int own : new int[] { 1, 6 }) {
			MainWindow mw = farisEnters(6, own);
			assertEquals(List.of(), p2Field(mw), "cost " + own + " for cost 6");
			assertEquals(List.of(), p1Field(mw));
		}
	}

	@Test
	void theCpuPricesOnlyTheDullForwardsForCloudOfDarkness() {
		for (boolean dearerDull : new boolean[] { false, true }) {
			MainWindow mw = board();
			p1(mw, foe(1, 9000), foe(6, 9000));
			mw.p1ForwardStates.set(dearerDull ? 1 : 0, CardState.DULL);
			p2(mw, fwd("Mine", "Water", 3, 9000));
			enters(mw, false, dealt("Cloud of Darkness", "Ice", "Forward", 4, 8000, "Cloud of Darkness", "III", "When Cloud of Darkness enters the field, you may put 1 Character you control into the Break Zone. "
					+ "When you do so, your opponent selects 1 dull Forward he/she controls. Put it into the Break Zone."));
			assertEquals(dearerDull ? List.of("Cloud of Darkness") : List.of("Cloud of Darkness", "Mine"), p2Field(mw));
			assertEquals(dearerDull ? List.of("Foe1") : List.of("Foe1", "Foe6"), p1Field(mw));
		}
	}

	private static CardData ajido() {
		return dealt("Ajido-Marujido", "Earth", "Forward", 6, 5000, "Mage", "XI", "When Ajido-Marujido enters the field, choose 1 Forward. If the cost to cast Ajido-Marujido was paid with CP of 3 or more different Elements, "
				+ "break it.[[br]]When Ajido-Marujido enters the field, choose 1 Forward. If the cost to cast Ajido-Marujido was paid with CP of 5 or more different Elements, remove it from the game.");
	}

	/** P2 casts Ajido-Marujido with three Backups and two cards of five Elements between them: 6 CP is of four at most, 7 of five. */
	private static MainWindow ajidoAgainst(CardData... theirs) {
		MainWindow mw = board();
		p1(mw, theirs);
		for (String e : List.of("Earth", "Fire", "Ice")) payers(mw, e, 1);
		p2HandHolds(mw, ajido(), fwd("A", "Wind", 1, 1000), fwd("B", "Water", 1, 1000));
		assertTrue(new ComputerPlayer(mw).castFromHandIfAble());
		resolve(mw);
		return mw;
	}

	private static List<String> p1BreakZone(MainWindow mw) { return names(mw.gameState.getP1BreakZone()); }

	private static List<String> p1Removed(MainWindow mw) { return names(mw.gameState.getP1PermanentRfp()); }

	@Test
	void theCpuPaysMoreForAjidoMarujidoToRemoveAForwardYouWouldGainByLosing() {
		MainWindow mw = ajidoAgainst(foe(5, 9000));
		assertEquals(List.of("Foe5"), p1BreakZone(mw), "a break does for a Forward nobody misses");
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[2], "and it pays 6 CP for him");

		String draws = "When Kefka is put from the field into the Break Zone, draw 1 card.";
		mw = ajidoAgainst(fwd("Kefka", "Water", 5, 9000, draws));
		assertEquals(List.of("Kefka"), p1Removed(mw));
		assertEquals(List.of(), p1BreakZone(mw), "removed ahead of the break");

		mw = ajidoAgainst(fwd("Kefka", "Water", 4, 9000, draws));
		assertEquals(List.of("Kefka"), p1Removed(mw));

		mw = ajidoAgainst(foe(5, 9000), dealt("Watcher", "Water", "Backup", 1, 0, null, null, "When a Forward you control is put from the field into the Break Zone, draw 1 card."));
		assertEquals(List.of("Foe5"), p1Removed(mw), "your Watcher sees no break");

		mw = ajidoAgainst(fwd("Dark Knight", "Water", 5, 9000, "When Dark Knight is put from the field into the Break Zone, Dark Knight deals you 1 point of damage."));
		assertEquals(List.of("Dark Knight"), p1BreakZone(mw), "a break costs you a point of damage");
	}

	@Test
	void ajidoMarujidoRemovesTheOneYouWouldGainByAndBreaksTheOther() {
		CardData kefka = fwd("Kefka", "Water", 5, 9000, "When Kefka is put from the field into the Break Zone, draw 1 card.");
		MainWindow mw = ajidoAgainst(kefka, foe(4, 9000));
		assertEquals(List.of("Kefka"), p1Removed(mw));
		assertEquals(List.of("Foe4"), p1BreakZone(mw));
	}

	/** P2 casts Ajido-Marujido with a Backup of each of {@code backups} and a card of cost {@code each} for each of {@code cards}. */
	private static MainWindow ajidoPaidWith(List<String> backups, List<String> cards, int each, CardData... theirs) {
		MainWindow mw = mayCast(ajido(), backups, cards, each, theirs);
		assertFalse(names(mw.gameState.getP2Hand()).contains("Ajido-Marujido"));
		return mw;
	}

	/** P2, holding {@code card} and a Forward of cost {@code each} for each Element of {@code others}, casts what it will with a Backup of each of {@code backups}. */
	private static MainWindow mayCast(CardData card, List<String> backups, List<String> others, int each, CardData... theirs) {
		MainWindow mw = board();
		p1(mw, theirs);
		castsHolding(mw, card, backups, others, each);
		return mw;
	}

	private static void castsHolding(MainWindow mw, CardData card, List<String> backups, List<String> others, int each) {
		for (String e : backups) payers(mw, e, 1);
		p2HandHolds(mw, card);
		for (int i = 0; i < others.size(); i++) p2HandHolds(mw, fwd("Card" + i + others.get(i), others.get(i), each, 1000));
		new ComputerPlayer(mw).castFromHandIfAble();
		resolve(mw);
	}

	@Test
	void theCpuPaysMoreForAjidoMarujidoToTakeTwoForwards() {
		MainWindow mw = ajidoAgainst(foe(5, 9000), foe(4, 9000));
		assertEquals(List.of(), p1Field(mw), "a third Backup makes five Elements");
		assertEquals(1, p1Removed(mw).size());
		assertEquals(1, p1BreakZone(mw).size());

		List<String> two = List.of("Earth", "Fire"), three = List.of("Ice", "Wind", "Water");
		mw = ajidoPaidWith(two, three, 3, foe(5, 9000), foe(1, 9000));
		assertEquals(List.of(), p1Field(mw), "one card more");
		assertEquals(List.of(), names(mw.gameState.getP2Hand()));
		mw = ajidoPaidWith(two, three, 3, foe(5, 9000));
		assertEquals(List.of("Foe5"), p1BreakZone(mw));
		assertEquals(1, mw.gameState.getP2Hand().size(), "nothing for the removal to take");
	}

	@Test
	void theCpuPaysTwoCardsMoreForAjidoMarujidoOnlyForAForwardWorthThem() {
		List<String> five = List.of("Earth", "Fire", "Ice", "Wind", "Water");
		MainWindow mw = ajidoPaidWith(List.of(), five, 2, foe(5, 9000), foe(4, 9000));
		assertEquals(List.of(), p1Field(mw), "two cards of cost 2 for a Forward of cost 4");
		mw = ajidoPaidWith(List.of(), five, 2, foe(5, 9000), foe(3, 9000));
		assertEquals(List.of("Foe3"), p1Field(mw));
		assertEquals(List.of("Foe5"), p1BreakZone(mw));
		assertEquals(2, mw.gameState.getP2Hand().size());
	}

	@Test
	void theCpuPaysMoreForAjidoMarujidoToRemoveAForwardThatCannotBeBroken() {
		String stands = "This Forward cannot be broken.";
		MainWindow mw = ajidoAgainst(fwd("Wall", "Water", 5, 9000, stands.replace("This Forward", "Wall")));
		assertEquals(List.of("Wall"), p1Removed(mw));
		mw = ajidoAgainst(fwd("Wall", "Water", 5, 9000, stands.replace("This Forward", "Wall")), foe(4, 9000));
		assertEquals(List.of("Wall"), p1Removed(mw));
		assertEquals(List.of("Foe4"), p1BreakZone(mw));
	}

	private static CardData lezaford() {
		return dealt("Lezaford", "Wind", "Forward", 5, 9000, "Sage", "IX", "When Lezaford enters the field, choose 1 Forward. If the cost to cast Lezaford was paid with CP of 3 or more different Elements, break it.");
	}

	private static CardData lilty() {
		return dealt("Lilty", "Fire", "Forward", 4, 8000, null, "FFCC", "When Lilty enters the field, choose 1 Forward. If the cost to cast Lilty was paid with CP of 3 or more different Elements, deal it 8000 damage.");
	}

	private static int activeBackups(MainWindow mw) {
		return (int) IntStream.range(0, mw.p2BackupCards.length).filter(i -> mw.p2BackupCards[i] != null && mw.p2BackupStates[i] == CardState.ACTIVE).count();
	}

	@Test
	void theCpuGivesOneCardMoreForWhatThreeElementsBuy() {
		List<String> earths = List.of("Earth", "Earth", "Earth", "Earth", "Earth");
		MainWindow mw = mayCast(ajido(), earths, List.of("Fire", "Ice", "Wind"), 1, foe(5, 9000));
		assertEquals(List.of("Foe5"), p1BreakZone(mw));
		assertEquals(1, mw.gameState.getP2Hand().size(), "a Fire card and one of a third Element");
		assertEquals(3, activeBackups(mw), "two Backups for the rest");

		List<String> two = List.of("Fire", "Fire", "Earth", "Earth");
		mw = mayCast(lilty(), two, List.of("Wind", "Ice"), 1, foe(4, 8000));
		assertEquals(List.of("Foe4"), p1BreakZone(mw));
		assertEquals(1, mw.gameState.getP2Hand().size());
		mw = mayCast(lilty(), two, List.of("Wind", "Ice"), 1, foe(4, 9000));
		assertEquals(List.of("Lilty"), p2Field(mw));
		assertEquals(2, mw.gameState.getP2Hand().size(), "8000 would break nothing");

		mw = mayCast(dealt("Clavat", "Water", "Forward", 4, 8000, null, "FFCC", "When Clavat enters the field, if the cost to cast Clavat was paid with CP of 3 or more different Elements, "
				+ "your opponent selects 1 Forward they control. Put it into the Break Zone."), List.of("Water", "Water", "Earth", "Earth"), List.of("Wind", "Ice"), 1, foe(4, 9000));
		assertEquals(List.of("Foe4"), p1BreakZone(mw));
	}

	@Test
	void theCpuGivesACardForAFightOnlyWhereItWins() {
		CardData monk = dealt("Monk", "Earth", "Forward", 4, 7000, "Monk", "FFL", "When Monk enters the field, choose 1 Forward opponent controls. If the cost to cast Monk was paid with CP of 3 or more different Elements, "
				+ "Monk and the chosen Forward deal damage equal to their respective power to the other.");
		for (int power : new int[] { 5000, 9000 }) {
			MainWindow mw = mayCast(monk, List.of("Earth", "Earth", "Fire", "Fire"), List.of("Wind", "Ice"), 1, foe(4, power));
			assertEquals(List.of("Monk"), p2Field(mw));
			assertEquals(power < 7000 ? List.of("Foe4") : List.of(), p1BreakZone(mw));
			assertEquals(power < 7000 ? 1 : 2, mw.gameState.getP2Hand().size());
		}
	}

	@Test
	void theCpuGivesACardToActivateItsForwardsOnlyWhenOneIsDull() {
		for (CardState state : new CardState[] { CardState.DULL, CardState.ACTIVE }) {
			MainWindow mw = board();
			p2(mw, fwd("Mine", "Fire", 3, 5000));
			mw.p2ForwardStates.set(0, state);
			castsHolding(mw, dealt("White Mage", "Water", "Forward", 4, 7000, "White Mage", "III", "When White Mage enters the field, if the cost to play White Mage was paid with CP of 2 or more different Elements, "
					+ "activate all the Forwards you control."), List.of("Water", "Water", "Water", "Water"), List.of("Wind"), 1);
			assertEquals(List.of("Mine", "White Mage"), p2Field(mw).stream().sorted().toList());
			assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(names(mw.p2ForwardCards).indexOf("Mine")));
			assertEquals(state == CardState.DULL ? 0 : 1, mw.gameState.getP2Hand().size());
		}
	}

	@Test
	void theCpuPaysForKrilesPlayWithThreeElements() {
		for (int cost : new int[] { 5, 3 }) {
			MainWindow mw = board();
			p2(mw, dealt("Krile (XIV)", "Earth", "Forward", 2, 5000, "Scion", "XIV", "《3》《Dull》: If the cost to use this ability was paid with CP of 3 or more different Elements, "
					+ "play 1 Character of cost 5 or less from your hand onto the field. You can only use this ability during your Main Phase."));
			payers(mw, "Fire", 2);
			payers(mw, "Ice", 1);
			p2HandHolds(mw, fwd("Cheap", "Wind", 1, 1000), fwd("Friend", "Light", cost, 9000));
			assertEquals(cost == 5, usesInMain(mw, mw.p2ForwardCards.get(0)));
			assertEquals(cost == 5 ? List.of("Friend", "Krile (XIV)") : List.of("Krile (XIV)"), p2Field(mw), "a card and two Backups are 4 CP");
			assertEquals(cost == 5 ? 0 : 2, mw.gameState.getP2Hand().size());
		}
	}

	private static CardData livia() {
		return dealt("Livia", "Lightning", "Forward", 3, 9000, null, "XIV", "When Livia enters the field, if the cost to play Livia didn't include CP of 3 or more different Elements, put Livia into the Break Zone.");
	}

	@Test
	void theCpuCastsLiviaOnlyWithTheElementsThatKeepHer() {
		MainWindow mw = mayCast(livia(), List.of("Lightning", "Lightning", "Ice"), List.of("Fire"), 5);
		assertEquals(List.of("Livia"), p2Field(mw), "a Fire card and two of the Backups");
		mw = mayCast(livia(), List.of("Lightning", "Lightning", "Lightning"), List.of("Fire"), 5);
		assertEquals(List.of(), p2Field(mw));
		assertTrue(names(mw.gameState.getP2Hand()).contains("Livia"), "two Elements at most");
	}

	@Test
	void theCpuPaysForNoBreakThatCouldOnlyFallOnItsOwn() {
		MainWindow mw = mayCast(lezaford(), List.of("Wind", "Wind", "Earth", "Earth"), List.of("Fire", "Ice", "Wind"), 5);
		assertEquals(List.of("Lezaford"), p2Field(mw), "of Wind and Earth");
		CardData sephiroth = dealt("Sephiroth", "Dark", "Forward", 5, 10000, "SOLDIER", "VII", "When Sephiroth enters the field, choose 1 Forward. Remove it from the game.");
		for (CardData card : List.of(lilty(), lezaford(), sephiroth)) {
			mw = mayCast(card, List.of("Earth", "Fire", "Ice", "Wind", "Water"), List.of(), 1);
			assertEquals(List.of(), p2Field(mw));
			assertEquals(List.of(card.name()), names(mw.gameState.getP2Hand()), "held until there is one of yours to choose");
		}
	}

	private static CardData[] many(int n) {
		CardData[] cards = new CardData[n];
		for (int i = 0; i < n; i++) cards[i] = fwd("Card" + i, "Fire", 1, 1000);
		return cards;
	}
}
