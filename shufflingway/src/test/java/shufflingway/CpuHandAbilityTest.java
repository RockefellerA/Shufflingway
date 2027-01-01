package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static shufflingway.TestCards.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;

/**
 * The CPU and the abilities used from hand ("You can only use this ability if Red Cap is in your
 * hand."): each played through its own Main Phase loop or a battle, on Swing timers, or asked of one
 * window. The cards print what the real ones do.
 */
class CpuHandAbilityTest {

	/** A card as a dealt deck builds it, every property read off {@code text}. */
	private static CardData card(String name, String element, String type, int cost, int power, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, power, type,
				false, 0, false, text, false, null, null, null));
	}

	private static CardData monster(String name, String element, int cost, String use) {
		return card(name, element, "Monster", cost, 0, use + " You can only use this ability if " + name + " is in your hand.");
	}

	private static CardData redCap() {
		return monster("Red Cap", "Fire", 3, "《Fire》, discard Red Cap, remove 1 Backup from the game: Choose 1 Forward. Deal it 7000 damage.");
	}

	private static CardData antlion() {
		return monster("Antlion", "Earth", 3, "《Earth》, discard Antlion, remove 1 Backup from the game: Choose 1 Forward you control. "
				+ "Dull it. Until the end of the turn, it gains +2000 power and \"This Forward cannot be broken.\"");
	}

	private static CardData flan() {
		return monster("Flan", "Earth", 2, "Discard Flan: Choose 1 blocking Forward. It gains +1000 power until the end of the turn.");
	}

	private static CardData sprite() {
		return monster("Sprite", "Water", 3, "《Water》, discard Sprite, remove 1 Backup from the game: Choose 1 Forward or Monster. "
				+ "Return it to its owner's hand.");
	}

	private static CardData thief(int cost) {
		return card("Thief", "Wind", "Backup", cost, 0,
				"《Wind》, discard Thief: Draw 1 card. You can only use this ability if Thief is in your hand.");
	}

	private static CardData shantotto() {
		return card("Shantotto", "Ice", "Forward", 4, 8000, "《Ice》《1》《C》, remove Shantotto in your hand from the game: Dull all the "
				+ "Forwards opponent controls. You can only use this ability if Shantotto is in your hand.");
	}

	private static CardData sherlotta() {
		return card("Sherlotta", "Wind", "Forward", 4, 6000,
				"Discard Sherlotta: Gain 《C》. You can only use this ability if Sherlotta is in your hand.");
	}

	private static CardData fina() {
		return card("Fina", "Wind", "Forward", 3, 7000, "Remove Fina in your hand from the game: Choose 1 auto-ability triggered from a "
				+ "Forward. Cancel its effect. You can only use this ability if you control 4 or more Wind Backups and if Fina is in your hand.");
	}

	private static CardData lightning() {
		return card("Lightning", "Earth", "Forward", 2, 7000, "《1》, reveal Lightning from your hand, remove 1 Card Name Lightning in the "
				+ "Break Zone from the game: Play Lightning onto the field. You can only use this ability if Lightning is in your hand.");
	}

	/** P2's turn at {@code phase}, ten cards in its deck, with P1 passing on every priority it is offered. */
	private static MainWindow at(GameState.Player player, GameState.GamePhase phase) {
		MainWindow mw = new MainWindow() {
			@Override void offerP1MainPhasePriority(Runnable onPass, Runnable onActed) { onPass.run(); }
		};
		mw.p2AutoPassMs = 1;
		mw.gameState.startFirstTurn(GameState.Player.P1);
		while (mw.gameState.getCurrentPlayer() != player || mw.gameState.getCurrentPhase() != phase) mw.gameState.advancePhase();
		deck(mw, 10);
		return mw;
	}

	private static MainWindow p2Main1() { return at(GameState.Player.P2, GameState.GamePhase.MAIN_1); }

	private static void deck(MainWindow mw, int cards) {
		mw.gameState.getP2MainDeck().clear();
		for (int i = 0; i < cards; i++) {
			CardData c = makeForward("Deck " + i, "Ice", 9, 1000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().add(c);
		}
	}

	private static void hand(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}
	}

	private static void backups(MainWindow mw, String element, int... costs) {
		for (int cost : costs) placeP2Backup(mw, makeBackup(element + " Aide " + cost, element, cost));
	}

	/** A Forward of P2's that has been on its field long enough to attack. */
	private static CardData veteran(MainWindow mw, String name) {
		CardData c = makeForward(name, "Fire", 3, 7000);
		placeP2Forward(mw, c);
		mw.p2ForwardPlayedOnTurn.set(mw.p2ForwardCards.indexOf(c), 0);
		return c;
	}

	private static CardData foe(MainWindow mw, String name, int cost, int power) {
		CardData c = makeForward(name, "Water", cost, power);
		placeP1Forward(mw, c);
		return c;
	}

	private static List<String> names(Iterable<CardData> cards) {
		List<String> out = new ArrayList<>();
		for (CardData c : cards) if (c != null) out.add(c.name());
		return out;
	}

	private static List<String> backupsOf(MainWindow mw) { return names(Arrays.asList(mw.p2BackupCards)); }

	/** Plays P2's Main Phase through, P1 passing on whatever goes on the Stack. */
	private static MainWindow playMainPhase(MainWindow mw) throws Exception {
		ComputerPlayer cpu = new ComputerPlayer(mw);
		cpu.pauseMs = 1;
		mw.opponent = cpu;
		boolean[] done = { false };
		SwingUtilities.invokeAndWait(() -> cpu.doMainPhase(() -> done[0] = true));
		playOut(mw, () -> done[0]);
		cpu.cancel();
		return mw;
	}

	private static void playOut(MainWindow mw, BooleanSupplier done) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
		boolean[] reached = { false };
		while (System.nanoTime() < deadline) {
			SwingUtilities.invokeAndWait(() -> {
				StackEntry top = mw.gameState.peekStack();
				if (top != null && !top.isP1()) mw.passStackPriority();
				reached[0] = done.getAsBoolean();
			});
			if (reached[0]) return;
			Thread.sleep(5);
		}
		fail("timed out; log:\n" + mw.gameLogText());
	}

	// ---- Removal ------------------------------------------------------------------------------

	@Test
	void redCapBreaksAForwardWorthMoreThanTheBackupItCosts() throws Exception {
		MainWindow mw = p2Main1();
		hand(mw, redCap());
		backups(mw, "Fire", 4, 2);
		CardData big = foe(mw, "Big", 7, 9000), dear = foe(mw, "Dear", 5, 7000), cheap = foe(mw, "Cheap", 4, 6000);
		playMainPhase(mw);
		assertEquals(List.of(big, cheap), mw.p1ForwardCards, "the dearest that 7000 breaks: " + dear.name());
		assertEquals(List.of("Fire Aide 4"), backupsOf(mw), "its cheapest Backup is the one removed");
		assertEquals(List.of("Red Cap"), names(mw.gameState.getP2BreakZone()));
		assertEquals(List.of(), mw.gameState.getP2Hand());
	}

	@Test
	void redCapIsHeldWhenItWouldBreakNothingWorthIt() throws Exception {
		MainWindow mw = p2Main1();
		hand(mw, redCap());
		backups(mw, "Fire", 2);
		foe(mw, "Tough", 6, 8000);
		foe(mw, "Cheap", 3, 5000);
		playMainPhase(mw);
		assertEquals(2, mw.p1ForwardCards.size());
		assertEquals(List.of("Red Cap"), names(mw.gameState.getP2Hand()), "8000 survives, and 3 is what it costs");
		assertEquals(List.of("Fire Aide 2"), backupsOf(mw));
	}

	@Test
	void redCapClearsABlockerAsTheOpponentsTurnEnds() throws Exception {
		MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_2);
		hand(mw, redCap());
		backups(mw, "Fire", 2);
		foe(mw, "Dear", 5, 7000);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		SwingUtilities.invokeAndWait(() -> assertTrue(cpu.playInWindow(PriorityWindow.MAIN_2_END, null)));
		playOut(mw, () -> mw.gameState.getStack().isEmpty());
		assertEquals(List.of(), mw.p1ForwardCards);
		assertTrue(mw.gameLogText().contains("[P2] Removal — Red Cap's ability from hand breaks Dear before P2's turn"));
	}

	@Test
	void spriteReturnsOnlyACardDearEnough() throws Exception {
		for (int cost : new int[] { 5, 6 }) {
			MainWindow mw = p2Main1();
			hand(mw, sprite());
			backups(mw, "Water", 2);
			foe(mw, "Foe", cost, 9000);
			playMainPhase(mw);
			assertEquals(cost == 5 ? List.of("Foe") : List.of(), names(mw.p1ForwardCards), "cost " + cost);
			assertEquals(cost == 5 ? List.of("Sprite") : List.of(), names(mw.gameState.getP2Hand()));
		}
	}

	@Test
	void aFreeOneIsWorthAnyCardItTakes() throws Exception {
		MainWindow mw = p2Main1();
		hand(mw, monster("Bomb", "Fire", 2, "Discard Bomb: Choose 1 Forward. Deal it 2000 damage."),
				monster("Coeurl", "Lightning", 2, "Discard Coeurl: Choose 1 Monster of cost 1. Break it."));
		foe(mw, "Small", 1, 2000);
		placeP1Monster(mw, makeMonster("Imp", "Fire", 1));
		playMainPhase(mw);
		assertEquals(List.of(), mw.p1ForwardCards);
		assertEquals(List.of(), mw.p1MonsterCards);
		assertEquals(List.of(), mw.gameState.getP2Hand());
	}

	@Test
	void sephirothBreaksADullForwardAndMayBeCastAfterwards() throws Exception {
		CardData sephiroth = card("Sephiroth", "Ice", "Forward", 3, 7000, "《Ice》《2》, remove Sephiroth in your hand from the game: Choose "
				+ "1 dull Forward. Break it. Until the end of your turn, you can cast Sephiroth removed by this ability's cost. You can only "
				+ "use this ability if Sephiroth is in your hand.");
		for (boolean dull : new boolean[] { false, true }) {
			MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_2);
			hand(mw, sephiroth);
			backups(mw, "Ice", 2, 2, 2);
			foe(mw, "Foe", 5, 9000);
			if (dull) mw.p1ForwardStates.set(0, CardState.DULL);
			ComputerPlayer cpu = new ComputerPlayer(mw);
			SwingUtilities.invokeAndWait(() -> assertEquals(dull, cpu.playInWindow(PriorityWindow.MAIN_2_END, null)));
			playOut(mw, () -> mw.gameState.getStack().isEmpty());
			assertEquals(dull, mw.p1ForwardCards.isEmpty());
			assertEquals(dull, mw.bzPlayableP2.containsKey(sephiroth));
		}
	}

	// ---- One card for another ---------------------------------------------------------------

	@Test
	void aBackupWithNoRoomForItIsTradedForACard() throws Exception {
		MainWindow mw = p2Main1();
		hand(mw, thief(1));
		backups(mw, "Wind", 2, 3, 4, 5, 6);
		playMainPhase(mw);
		assertEquals(List.of("Deck 0"), names(mw.gameState.getP2Hand()));
		assertEquals(List.of("Thief"), names(mw.gameState.getP2BreakZone()));
	}

	@Test
	void aBackupWithRoomForItIsPlayed() throws Exception {
		MainWindow mw = p2Main1();
		hand(mw, thief(1));
		backups(mw, "Wind", 2, 3, 4, 5);
		playMainPhase(mw);
		assertTrue(backupsOf(mw).contains("Thief"));
		assertEquals(10, mw.gameState.getP2MainDeck().size());
	}

	@Test
	void theCpuDoesNotDrawTowardsAnEmptyDeckNorDiscardToDraw() throws Exception {
		MainWindow low = p2Main1();
		deck(low, 8);
		hand(low, thief(1));
		backups(low, "Wind", 2, 3, 4, 5, 6);
		playMainPhase(low);
		assertEquals(List.of("Thief"), names(low.gameState.getP2Hand()));

		MainWindow dull = p2Main1();
		hand(dull, thief(1), makeForward("Other", "Wind", 9, 9000));
		backups(dull, "Wind", 2, 3, 4, 5, 6);
		for (int i = 0; i < 5; i++) dull.p2BackupStates[i] = CardState.DULL;
		playMainPhase(dull);
		assertEquals(List.of("Thief", "Other"), names(dull.gameState.getP2Hand()));
	}

	@Test
	void sherlottaBecomesACrystalWhenSheCannotBePlayedAndSomethingAsksForOne() throws Exception {
		for (boolean asks : new boolean[] { false, true }) {
			MainWindow mw = p2Main1();
			hand(mw, sherlotta());
			placeP2Forward(mw, sherlotta());
			placeP2Forward(mw, card("Reader", "Wind", "Forward", 2, 5000, asks ? "《C》《C》: Draw 1 card." : "Brave"));
			playMainPhase(mw);
			assertEquals(asks ? 1 : 0, mw.gameState.getP2Crystals());
			assertEquals(asks ? 0 : 1, mw.gameState.getP2Hand().size());
		}
	}

	// ---- Shantotto and Lightning ------------------------------------------------------------

	@Test
	void shantottoDullsTheBlockersTwoAttacksWouldMeet() throws Exception {
		for (int attackers = 1; attackers <= 2; attackers++) {
			MainWindow mw = p2Main1();
			hand(mw, shantotto());
			backups(mw, "Ice", 2, 3);
			mw.gameState.addP2Crystals(1);
			for (int i = 0; i < attackers; i++) veteran(mw, "Veteran " + i);
			foe(mw, "Foe", 5, 9000);
			foe(mw, "Foe Two", 5, 9000);
			playMainPhase(mw);
			CardState after = attackers == 2 ? CardState.DULL : CardState.ACTIVE;
			assertEquals(List.of(after, after), mw.p1ForwardStates, attackers + " attacking");
			assertEquals(attackers == 2 ? 0 : 1, mw.gameState.getP2Hand().size());
			assertEquals(attackers == 2 ? 0 : 1, mw.gameState.getP2Crystals());
		}
	}

	@Test
	void shantottoIsKeptOnceTheAttacksAreOver() throws Exception {
		MainWindow mw = at(GameState.Player.P2, GameState.GamePhase.MAIN_2);
		hand(mw, shantotto());
		backups(mw, "Ice", 2, 3);
		mw.gameState.addP2Crystals(1);
		veteran(mw, "Veteran");
		veteran(mw, "Veteran Two");
		foe(mw, "Foe", 5, 9000);
		foe(mw, "Foe Two", 5, 9000);
		playMainPhase(mw);
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void lightningPlaysHerselfForAnotherInTheBreakZone() throws Exception {
		for (boolean clash : new boolean[] { false, true }) {
			MainWindow mw = p2Main1();
			CardData lightning = lightning(), buried = makeForward("Lightning", "Lightning", 5, 9000);
			hand(mw, lightning);
			mw.gameState.getIdentity().put(buried, false);
			mw.gameState.getP2BreakZone().add(buried);
			backups(mw, "Water", 2);
			if (clash) placeP2Forward(mw, makeForward("Lightning", "Ice", 4, 8000));
			playMainPhase(mw);
			assertEquals(!clash, mw.p2ForwardCards.contains(lightning));
			assertEquals(clash, mw.gameState.getP2BreakZone().contains(buried));
		}
	}

	// ---- Fina -------------------------------------------------------------------------------

	/** P1's Forward's ability is about to break Guard, with {@code windBackups} on P2's field and Fina in its hand. */
	private static MainWindow finaAgainstABreak(int windBackups) throws Exception {
		MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_1);
		CardData guard = makeForward("Guard", "Wind", 4, 8000);
		placeP2Forward(mw, guard);
		hand(mw, fina());
		for (int i = 0; i < windBackups; i++) placeP2Backup(mw, makeBackup("Aide " + i, "Wind", 2));
		CardData hunter = card("Hunter", "Fire", "Forward", 4, 8000,
				"When Hunter attacks, choose 1 Forward opponent controls. Break it.");
		placeP1Forward(mw, hunter);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		cpu.pauseMs = 1;
		mw.opponent = cpu;
		SwingUtilities.invokeAndWait(() -> {
			mw.gameState.pushStack(new StackEntry(hunter, null, hunter.autoAbilities().get(0), true, 0, false,
					List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)), false, false, 0, 0));
			mw.showStackWindow();
		});
		playOut(mw, () -> mw.gameState.getStack().isEmpty());
		return mw;
	}

	@Test
	void finaCancelsAForwardsAbilityThatWouldBreakOne() throws Exception {
		MainWindow mw = finaAgainstABreak(4);
		assertEquals(List.of("Guard"), names(mw.p2ForwardCards));
		assertEquals(List.of(), mw.gameState.getP2Hand());
		assertTrue(mw.gameLogText().contains("[P2] Answers Hunter — cancel with Fina's ability from hand"));
	}

	@Test
	void finaNeedsHerFourWindBackups() throws Exception {
		MainWindow mw = finaAgainstABreak(3);
		assertEquals(List.of(), mw.p2ForwardCards);
		assertEquals(List.of("Fina"), names(mw.gameState.getP2Hand()));
	}

	@Test
	void finaCannotBeUsedWithNothingToCancel() {
		MainWindow mw = p2Main1();
		CardData fina = fina();
		hand(mw, fina);
		backups(mw, "Wind", 2, 3, 4, 5);
		assertFalse(mw.autoAbilityTriggers.canActivateHandAbility(fina.actionAbilities().get(0), fina, false));
	}

	// ---- During attacks ---------------------------------------------------------------------

	/** P1 attacks with its first Forward, and the battle is fought. */
	private static void p1Attacks(MainWindow mw) throws Exception {
		ComputerPlayer cpu = new ComputerPlayer(mw);
		cpu.pauseMs = 1;
		mw.opponent = cpu;
		mw.p1ForwardPlayedOnTurn.set(0, 0);
		mw.attackSubStep = 1;
		SwingUtilities.invokeAndWait(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty);
		cpu.cancel();
	}

	/** P2 attacks with its first Forward, P1 blocks with its own, and the battle is fought. */
	private static void p1Blocks(MainWindow mw) throws Exception {
		ComputerPlayer cpu = new ComputerPlayer(mw);
		cpu.pauseMs = 1;
		mw.opponent = cpu;
		boolean[] over = { false };
		SwingUtilities.invokeAndWait(() -> {
			mw.p2ForwardStates.set(0, CardState.DULL);
			mw.initP1BlockDeclaration(mw.p2ForwardCards.get(0), 0, () -> over[0] = true);
		});
		playOut(mw, () -> mw.pendingP2Attacker != null);
		SwingUtilities.invokeAndWait(() -> {
			mw.p1BlockerSelection = 0;
			mw.handleP1BlockAction();
		});
		playOut(mw, () -> over[0]);
		cpu.cancel();
	}

	private static MainWindow p1Attacking() { return at(GameState.Player.P1, GameState.GamePhase.ATTACK); }

	private static CardData guard(MainWindow mw, int cost, int power) {
		CardData c = makeForward("Guard", "Earth", cost, power);
		placeP2Forward(mw, c);
		return c;
	}

	@Test
	void antlionTurnsABlockIntoAWin() throws Exception {
		MainWindow mw = p1Attacking();
		hand(mw, antlion());
		backups(mw, "Earth", 4, 1);
		CardData attacker = foe(mw, "Attacker", 5, 8000), guard = guard(mw, 4, 7000);
		p1Attacks(mw);
		assertEquals(List.of(attacker), mw.gameState.getP1BreakZone(), "9000 against 8000");
		assertEquals(List.of(guard), mw.p2ForwardCards);
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "after it blocked");
		assertEquals(List.of("Earth Aide 4"), backupsOf(mw), "the cheapest Backup is the one removed");
		assertEquals(List.of("Antlion"), names(mw.gameState.getP2BreakZone()));
		assertEquals(0, mw.gameState.getP2DamageZone().size());
		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Antlion's ability from hand to save Guard"));
	}

	@Test
	void antlionIsHeldWhenTheBattleIsWorthLessThanTheBackup() throws Exception {
		MainWindow mw = p1Attacking();
		hand(mw, antlion());
		backups(mw, "Earth", 4, 4);
		foe(mw, "Attacker", 5, 8000);
		guard(mw, 4, 7000);
		p1Attacks(mw);
		assertEquals(List.of("Antlion"), names(mw.gameState.getP2Hand()), "a Backup of 4 and 1 CP, for a Forward of 5");
		assertEquals(List.of("Guard"), names(mw.p2ForwardCards), "so it does not block for him");
		assertEquals(1, mw.gameState.getP2DamageZone().size());
		assertEquals(2, backupsOf(mw).stream().filter(n -> n.startsWith("Earth")).count());
	}

	@Test
	void antlionSavesAnAttackerYouBlock() throws Exception {
		MainWindow mw = at(GameState.Player.P2, GameState.GamePhase.ATTACK);
		hand(mw, antlion());
		backups(mw, "Earth", 1);
		veteran(mw, "Striker");
		foe(mw, "Blocker", 4, 8000);
		p1Blocks(mw);
		assertEquals(List.of("Striker"), names(mw.p2ForwardCards));
		assertEquals(List.of("Blocker"), names(mw.gameState.getP1BreakZone()), "9000 against 8000");
		assertEquals(List.of("Antlion"), names(mw.gameState.getP2BreakZone()));
	}

	@Test
	void antlionSavesAForwardYouWouldBreakWhenItIsWorthTheBackup() throws Exception {
		for (int cost : new int[] { 4, 3 }) {
			MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_1);
			hand(mw, antlion());
			backups(mw, "Earth", 2);
			guard(mw, cost, 8000);
			ComputerPlayer cpu = new ComputerPlayer(mw);
			cpu.pauseMs = 1;
			mw.opponent = cpu;
			CardData doom = makeSummon("Doom", "Dark", 5, "Choose 1 Forward opponent controls. Break it.");
			SwingUtilities.invokeAndWait(() -> {
				mw.gameState.getIdentity().put(doom, true);
				mw.pushSummonOnStack(doom, true, 0, 0, false, List.of(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)), true);
				mw.showStackWindow();
			});
			playOut(mw, () -> mw.gameState.getStack().isEmpty());
			assertEquals(cost == 4 ? List.of("Guard") : List.of(), names(mw.p2ForwardCards), "a price of 3, for a Forward of " + cost);
			assertEquals(cost == 4 ? List.of() : List.of("Antlion"), names(mw.gameState.getP2Hand()));
		}
	}

	@Test
	void antlionIsKeptForTheAttacksAndPlayedAfterThem() throws Exception {
		MainWindow mw = p2Main1();
		CardData antlion = antlion();
		hand(mw, antlion);
		backups(mw, "Earth", 1, 1, 1, 1);
		veteran(mw, "Striker");
		foe(mw, "Blocker", 4, 8000);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		assertSame(antlion, cpu.heldTrick().card());
		playMainPhase(mw);
		assertEquals(List.of(antlion), mw.gameState.getP2Hand());
		assertEquals(4, backupsOf(mw).stream().filter(n -> n.startsWith("Earth")).count());

		mw.gameState.advancePhase();
		mw.gameState.advancePhase();
		assertEquals(GameState.GamePhase.MAIN_2, mw.gameState.getCurrentPhase());
		assertNull(cpu.heldTrick());
		playMainPhase(mw);
		assertEquals(List.of(antlion), mw.p2MonsterCards);
	}

	@Test
	void antlionIsNotKeptForForwardsWorthLessThanTheBackup() {
		MainWindow mw = p2Main1();
		hand(mw, antlion());
		backups(mw, "Earth", 4);
		veteran(mw, "Striker");
		foe(mw, "Blocker", 4, 8000);
		assertNull(new ComputerPlayer(mw).heldTrick(), "a price of 5");
	}

	@Test
	void flanTurnsAnEvenBlockIntoAWin() throws Exception {
		MainWindow mw = p1Attacking();
		hand(mw, flan());
		foe(mw, "Attacker", 3, 7000);
		guard(mw, 3, 7000);
		p1Attacks(mw);
		assertEquals(List.of("Guard"), names(mw.p2ForwardCards));
		assertEquals(List.of("Attacker"), names(mw.gameState.getP1BreakZone()));
		assertEquals(List.of("Flan"), names(mw.gameState.getP2BreakZone()));
	}

	@Test
	void redCapBreaksAnAttackerNothingCanBlock() throws Exception {
		MainWindow mw = p1Attacking();
		hand(mw, redCap());
		backups(mw, "Fire", 2);
		foe(mw, "Attacker", 5, 7000);
		p1Attacks(mw);
		assertEquals(List.of("Attacker"), names(mw.gameState.getP1BreakZone()));
		assertEquals(0, mw.gameState.getP2DamageZone().size());
	}

	@Test
	void aRemovalInABattleIsWorthTheForwardItSavesToo() throws Exception {
		// The Blocker falls either way: what the 7000 damage wins is the Striker, at a price of 4.
		for (int cost : new int[] { 4, 5 }) {
			MainWindow mw = at(GameState.Player.P2, GameState.GamePhase.ATTACK);
			hand(mw, redCap());
			backups(mw, "Fire", 3);
			placeP2Forward(mw, makeForward("Striker", "Fire", cost, 7000));
			foe(mw, "Blocker", 3, 7000);
			p1Blocks(mw);
			assertEquals(cost == 5 ? List.of("Striker") : List.of(), names(mw.p2ForwardCards), "cost " + cost);
			assertEquals(cost == 5 ? List.of() : List.of("Red Cap"), names(mw.gameState.getP2Hand()), "cost " + cost);
			assertEquals(List.of("Blocker"), names(mw.gameState.getP1BreakZone()));
		}
	}

	// ---- The card pays with itself ----------------------------------------------------------

	private static boolean p2Uses(MainWindow mw, CardData c, List<Integer> backups, List<Integer> discards) {
		return mw.autoAbilityTriggers.executeP2AbilityActivation(c.actionAbilities().get(0), c, () -> {},
				new ArrayList<>(backups), new ArrayList<>(discards), 0);
	}

	@Test
	void theCardUsedIsTheOneSpentNotAnotherOfItsName() {
		MainWindow mw = p2Main1();
		CardData other = makeBackup("Thief", "Wind", 1), used = thief(3);
		hand(mw, other, used);
		backups(mw, "Wind", 2);
		assertTrue(p2Uses(mw, used, List.of(0), List.of()));
		assertEquals(List.of(used), mw.gameState.getP2BreakZone());
		assertEquals(List.of(other), mw.gameState.getP2Hand());

		mw = p2Main1();
		CardData cheap = makeForward("Shantotto", "Ice", 1, 1000), shantotto = shantotto();
		hand(mw, cheap, shantotto);
		backups(mw, "Ice", 2, 3);
		mw.gameState.addP2Crystals(1);
		assertTrue(p2Uses(mw, shantotto, List.of(0, 1), List.of()));
		assertEquals(List.of(cheap), mw.gameState.getP2Hand());
	}

	@Test
	void theCardUsedDoesNotAlsoMakeTheCp() {
		MainWindow mw = p2Main1();
		CardData shantotto = shantotto();
		ActionAbility ability = shantotto.actionAbilities().get(0);
		hand(mw, shantotto);
		mw.gameState.addP2Crystals(1);
		assertFalse(mw.autoAbilityTriggers.canActivateHandAbility(ability, shantotto, false), "no CP but her own");
		hand(mw, makeForward("Other", "Ice", 3, 7000));
		assertTrue(mw.autoAbilityTriggers.canActivateHandAbility(ability, shantotto, false));
		assertFalse(p2Uses(mw, shantotto, List.of(), List.of(0)), "discarded for CP, she cannot be removed as well");
		assertEquals(2, mw.gameState.getP2Hand().size(), "and nothing was spent");
		assertEquals(1, mw.gameState.getP2Crystals());
	}

	@Test
	void aHandAbilityIsNotUsedFromTheField() {
		MainWindow mw = p2Main1();
		CardData redCap = redCap();
		mw.gameState.getIdentity().put(redCap, false);
		mw.placeP2CardInMonsterZone(redCap);
		backups(mw, "Fire", 2, 2);
		foe(mw, "Foe", 5, 7000);
		assertFalse(mw.canActivateAbility(redCap.actionAbilities().get(0), false, CardState.ACTIVE, 0, redCap, false));
	}
}
