package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static shufflingway.TestCards.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;

/**
 * The CPU and the abilities on its field that are worth something at one moment alone: a ban on attacks
 * as P1's Attack Phase opens, a protection in answer to an effect, harder blows and trades in a battle,
 * a shield or a block before the last point of damage. The cards print what the real ones do.
 */
class CpuAbilityTimingTest {

	/** A card as a dealt deck builds it, every property read off {@code text}. */
	private static CardData card(String name, String element, String type, int cost, int power, String job, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, power, type,
				false, 0, false, text, false, job, null, null));
	}

	private static CardData forward(String name, String element, int cost, int power, String text) {
		return card(name, element, "Forward", cost, power, null, text);
	}

	private static CardData backup(String name, String element, int cost, String text) {
		return card(name, element, "Backup", cost, 0, null, text);
	}

	private static CardData timeMage() {
		return backup("Time Mage", "Ice", 2, "《Ice》《Dull》: Choose 1 Forward. It cannot attack this turn.");
	}

	private static CardData blackMage() {
		return backup("Black Mage", "Ice", 3, "Put Black Mage into the Break Zone: No Forward of cost 3 or less can attack this turn.");
	}

	private static CardData arcanist() {
		return backup("Arcanist", "Ice", 2, "《Ice》《1》《Dull》: Select 1 number. All Forwards of that cost cannot attack this turn.");
	}

	private static CardData elementalist() {
		return forward("Elementalist", "Wind", 2, 5000, "《Wind》《Dull》: Choose 1 Forward you control. It cannot be chosen by your "
				+ "opponent's Summons or abilities this turn.");
	}

	private static CardData whiteMage() {
		return forward("White Mage", "Wind", 1, 3000, "Put White Mage into the Break Zone: During this turn, if a Forward you control is "
				+ "dealt damage by a Summon or an ability, the damage becomes 0 instead.");
	}

	private static CardData sage() {
		return backup("Sage", "Fire", 2, "《Dull》, put Sage into the Break Zone: Choose 1 Forward you control. If it deals damage to a "
				+ "Forward this turn, the damage increases by 2000 instead.");
	}

	private static CardData ninja() {
		return forward("Ninja", "Lightning", 2, 3000, "《Lightning》《Lightning》: Break Ninja as well as the Forward that blocks or is blocked by Ninja.");
	}

	private static CardData gabranth() {
		return forward("Gabranth", "Earth", 4, 8000, "Put Gabranth into the Break Zone: During this turn, the next damage dealt to you becomes 0 instead.");
	}

	private static CardData auron() {
		return forward("Auron", "Fire", 5, 9000, "《0》: During this turn, the next damage dealt to you becomes 0 and deal Auron 8000 "
				+ "damage instead. You can only use this ability once per turn.");
	}

	private static MainWindow at(GameState.Player player, GameState.GamePhase phase) {
		MainWindow mw = new MainWindow() {
			@Override void offerP1MainPhasePriority(Runnable onPass) { onPass.run(); }
		};
		mw.p2AutoPassMs = 1;
		mw.gameState.startFirstTurn(GameState.Player.P1);
		// Past the first turn of each, so that what is seated arrived before this one.
		for (int i = 0; i < 12; i++) mw.gameState.advancePhase();
		while (mw.gameState.getCurrentPlayer() != player || mw.gameState.getCurrentPhase() != phase) mw.gameState.advancePhase();
		mw.gameState.getP2Hand().clear();
		mw.gameState.getP1Hand().clear();
		return mw;
	}

	/** Seats {@code cards} on P2's field as if they had been there since before the turn. */
	private static void p2(MainWindow mw, CardData... cards) {
		for (CardData c : cards) {
			if (c.isBackup()) { placeP2Backup(mw, c); continue; }
			placeP2Forward(mw, c);
			mw.p2ForwardPlayedOnTurn.set(mw.p2ForwardCards.indexOf(c), -1);
		}
	}

	private static CardData foe(MainWindow mw, String name, int cost, int power) {
		CardData c = makeForward(name, "Water", cost, power);
		placeP1Forward(mw, c);
		mw.p1ForwardPlayedOnTurn.set(mw.p1ForwardCards.indexOf(c), -1);
		return c;
	}

	private static void aides(MainWindow mw, String element, int n) {
		for (int i = 0; i < n; i++) placeP2Backup(mw, makeBackup(element + " Aide " + i, element, 1));
	}

	/** Another card named like {@code c} in P2's hand, to pay its 《S》 with. */
	private static void spare(MainWindow mw, CardData c) {
		CardData copy = makeForward(c.name(), c.elements()[0], 1, 1000);
		mw.gameState.getIdentity().put(copy, false);
		mw.gameState.getP2Hand().add(copy);
	}

	private static void p2Damage(MainWindow mw, int points) {
		for (int i = 0; i < points; i++) mw.gameState.getP2DamageZone().add(makeForward("Damage " + i, "Ice", 1, 1000));
	}

	private static List<String> names(Iterable<CardData> cards) {
		List<String> out = new ArrayList<>();
		for (CardData c : cards) if (c != null) out.add(c.name());
		return out;
	}

	private static void resolveStack(MainWindow mw) {
		while (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();
	}

	/** Asks the CPU in {@code window} until it passes, each play resolving; whether it made one. */
	private static boolean plays(MainWindow mw, PriorityWindow window) {
		boolean any = false;
		for (int i = 0; i < 5 && new ComputerPlayer(mw).playInWindow(window, null); i++) {
			any = true;
			resolveStack(mw);
		}
		return any;
	}

	// ---- Bans on P1's attacks -----------------------------------------------------------------

	/** Which of P1's Forwards cannot attack once its Attack Phase opens, the CPU having had its say. */
	private static List<String> barredAsAttacksOpen(MainWindow mw) {
		plays(mw, PriorityWindow.ATTACK_PREPARATION);
		return names(mw.p1ForwardCards.stream().filter(c -> mw.barredFromAttacking(c, true)).toList());
	}

	private static MainWindow p1Attacks() { return at(GameState.Player.P1, GameState.GamePhase.ATTACK); }

	@Test
	void anAttackIsBarredWhereNoBlockSurvivesIt() {
		for (int blocker : new int[] {3000, 10000}) {
			MainWindow mw = p1Attacks();
			foe(mw, "Big", 5, 9000);
			foe(mw, "Small", 3, 2000);
			p2(mw, timeMage(), makeForward("Blocker", "Ice", 5, blocker));
			aides(mw, "Ice", 1);
			assertEquals(blocker == 3000 ? List.of("Big") : List.of(), barredAsAttacksOpen(mw), "a " + blocker + " blocker");
		}
	}

	@Test
	void aBanThatCostsItsCardIsKeptForLethal() {
		record Row(int damage, int cost, boolean used) {}
		for (Row row : List.of(new Row(4, 3, false), new Row(5, 3, true), new Row(5, 4, false))) {
			MainWindow mw = p1Attacks();
			foe(mw, "One", row.cost(), 9000);
			foe(mw, "Two", row.cost(), 8000);
			p2(mw, blackMage());
			p2Damage(mw, row.damage());
			assertEquals(row.used() ? List.of("One", "Two") : List.of(), barredAsAttacksOpen(mw), row.toString());
			assertEquals(row.used() ? List.of() : List.of("Black Mage"), names(Arrays.asList(mw.p2BackupCards)), row.toString());
		}
	}

	@Test
	void theNumberNamedIsTheCostMostOfTheAttackersHave() {
		MainWindow mw = p1Attacks();
		foe(mw, "Six", 6, 9000);
		foe(mw, "Three", 3, 9000);
		foe(mw, "Another Three", 3, 8000);
		foe(mw, "Two", 2, 9000);
		p2(mw, arcanist());
		aides(mw, "Ice", 2);
		assertEquals(List.of("Three", "Another Three"), barredAsAttacksOpen(mw));
	}

	@Test
	void aBanOnTwoTakesBothOfTheAttackersThatWouldBeLethal() {
		CardData izayoi = forward("Izayoi", "Water", 4, 8000,
				"[[s]]Illusions[[/]] 《S》《Water》《Water》: Choose up to 2 Forwards. They cannot attack or block this turn.");
		for (int damage : new int[] {4, 6}) {
			MainWindow mw = p1Attacks();
			foe(mw, "One", 5, 9000);
			foe(mw, "Two", 4, 9000);
			p2(mw, izayoi);
			spare(mw, izayoi);
			aides(mw, "Water", 2);
			p2Damage(mw, damage);
			assertEquals(damage == 6 ? List.of("One", "Two") : List.of(), barredAsAttacksOpen(mw), damage + " points of damage");
		}
	}

	// ---- Protections --------------------------------------------------------------------------

	/** P1 has {@code text} aimed at {@code targets} on the Stack, as a Summon or an ability; the CPU answers, and all of it resolves. */
	private static void faces(MainWindow mw, boolean summon, String text, ForwardTarget... targets) throws Exception {
		ComputerPlayer cpu = new ComputerPlayer(mw);
		mw.opponent = cpu;
		CardData source = summon ? makeSummon("Bolt", "Fire", 2, text) : backup("Caster", "Fire", 2, "《0》: " + text);
		mw.gameState.getIdentity().put(source, true);
		SwingUtilities.invokeAndWait(() -> {
			if (summon) mw.pushSummonOnStack(source, true, 0, 0, false, List.of(targets), true);
			else {
				placeP1Backup(mw, source);
				mw.gameState.pushStack(new StackEntry(source, source.actionAbilities().get(0), true, 0, List.of(targets)));
			}
			mw.showStackWindow();
		});
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
		boolean[] done = { false };
		while (!done[0] && System.nanoTime() < deadline) {
			SwingUtilities.invokeAndWait(() -> {
				StackEntry top = mw.gameState.peekStack();
				if (top != null && !top.isP1()) mw.passStackPriority();
				done[0] = mw.gameState.getStack().isEmpty();
			});
			Thread.sleep(5);
		}
		assertTrue(done[0], "the Stack never emptied; log:\n" + mw.gameLogText());
		cpu.cancel();
	}

	private static ForwardTarget p2Slot(int i) { return new ForwardTarget(false, i, ForwardTarget.CardZone.FORWARD); }

	@Test
	void aForwardInDangerIsProtectedByWhatWouldSaveIt() throws Exception {
		String dealt = "Choose 1 Forward. Deal it %d damage.", broken = "Choose 1 Forward. Break it.";
		CardData runda = backup("Runda", "Earth", 2, "《Dull》: Choose 1 Forward you control. During this turn, the next damage dealt to it "
				+ "by Summons or abilities is reduced by 3000 instead.");
		CardData healer = backup("White Mage", "Water", 2, "《Dull》, put White Mage into the Break Zone: Choose 1 Forward you control. "
				+ "During this turn, if it is dealt damage by abilities, the damage becomes 0 instead.");
		CardData flintlock = backup("Flintlock", "Water", 2, "《Dull》: Choose 1 Forward. During this turn, if it is dealt damage less than "
				+ "its power, the damage becomes 0 instead.");
		CardData rosa = forward("Rosa", "Water", 4, 5000, "[[s]]Shell[[/]] 《S》《Water》: Until the end of the turn, Rosa and the Card Name "
				+ "Cecil and Card Name Ceodore you control gain \"This Character cannot be chosen by your opponent's Summons or abilities.\"");
		CardData shalua = backup("Shalua", "Ice", 2, "《Dull》, put Shalua into the Break Zone: The next damage dealt to Card Name Shelke becomes 0 this turn.");
		CardData ricard = forward("Ricard", "Lightning", 4, 8000, "《Lightning》, put Ricard into the Break Zone: Choose 1 Forward. It cannot be broken this turn.");
		record Row(CardData protector, String ally, int cost, int marked, String effect, boolean summon, boolean saved) {}
		for (Row row : List.of(
				new Row(elementalist(), "Ally", 5, 0, broken, true, true),
				new Row(elementalist(), "Ally", 5, 0, broken, false, true),
				new Row(whiteMage(), "Ally", 5, 0, dealt.formatted(7000), true, true),
				new Row(whiteMage(), "Ally", 5, 0, broken, true, false),
				new Row(runda, "Ally", 5, 0, dealt.formatted(9000), true, true),
				new Row(runda, "Ally", 5, 0, dealt.formatted(10000), true, false),
				new Row(healer, "Ally", 5, 0, dealt.formatted(7000), false, true),
				new Row(healer, "Ally", 5, 0, dealt.formatted(7000), true, false),
				new Row(flintlock, "Ally", 5, 1000, dealt.formatted(6000), true, true),
				new Row(flintlock, "Ally", 5, 1000, dealt.formatted(7000), true, false),
				new Row(rosa, "Cecil", 5, 0, broken, true, true),
				new Row(rosa, "Kain", 5, 0, broken, true, false),
				new Row(shalua, "Shelke", 5, 0, dealt.formatted(9000), true, true),
				new Row(shalua, "Ally", 5, 0, dealt.formatted(9000), true, false),
				new Row(ricard, "Ally", 6, 0, broken, true, true),
				new Row(ricard, "Ally", 3, 0, broken, true, false))) {
			MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_1);
			CardData ally = makeForward(row.ally(), "Fire", row.cost(), 7000);
			p2(mw, ally, row.protector());
			mw.p2ForwardDamage.set(0, row.marked());
			aides(mw, row.protector().elements()[0], 1);
			if (row.protector() == rosa) spare(mw, rosa);
			faces(mw, row.summon(), row.effect(), p2Slot(0));
			assertEquals(row.saved(), mw.p2ForwardCards.contains(ally), row + "\n" + mw.gameLogText());
			if (!row.saved()) assertFalse(mw.gameLogText().contains("protects"), "used for nothing: " + row);
		}
	}

	@Test
	void aSweepIsAnsweredForEveryForwardItWouldTake() throws Exception {
		for (CardData shield : List.of(whiteMage(), backup("Cecil", "Water", 2, "《Dull》, put Cecil into the Break Zone: During this turn, if a "
				+ "Forward you control is dealt damage, reduce the damage by 2000 instead.")))
			for (int damage : new int[] {8000, 5000}) {
				MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_1);
				CardData one = makeForward("One", "Fire", 5, 7000), two = makeForward("Two", "Fire", 4, 7000);
				p2(mw, one, two, shield);
				faces(mw, true, "Deal " + damage + " damage to all the Forwards opponent controls.");
				assertTrue(mw.p2ForwardCards.containsAll(List.of(one, two)), shield.name() + " against " + damage + "\n" + mw.gameLogText());
				assertEquals(damage == 8000, mw.gameLogText().contains("protects"), shield.name() + " against " + damage);
			}
	}

	@Test
	void aBackupHidesFromWhatWouldBreakIt() throws Exception {
		MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_1);
		CardData edward = backup("Edward", "Ice", 3, "[[s]]Escape[[/]] 《S》: Edward cannot be chosen by your opponent's Summons or abilities this turn.");
		p2(mw, edward);
		spare(mw, edward);
		faces(mw, true, "Choose 1 Character. Break it.", new ForwardTarget(false, 0, ForwardTarget.CardZone.BACKUP));
		assertSame(edward, mw.p2BackupCards[0]);
	}

	@Test
	void protectionsAreHeldInTheMainPhase() {
		for (CardData c : List.of(elementalist(), whiteMage(), sage(), gabranth(), auron())) {
			MainWindow mw = at(GameState.Player.P2, GameState.GamePhase.MAIN_1);
			foe(mw, "Foe", 4, 7000);
			p2(mw, c, makeForward("Ally", "Fire", 3, 7000));
			aides(mw, c.elements()[0], 2);
			assertFalse(new ComputerPlayer(mw).tryP2UseAbility(c, false, CardState.ACTIVE, 0, () -> {}, () -> {}), c.name());
		}
	}

	// ---- In a battle --------------------------------------------------------------------------

	/** P2's Forward 0 fights P1's Forward 0, blocked by it on P2's turn or blocking it on P1's; the CPU has its say, and it is fought out. */
	private static void fight(MainWindow mw, boolean p2sTurn) {
		CardData mine = mw.p2ForwardCards.get(0), theirs = mw.p1ForwardCards.get(0);
		if (p2sTurn) {
			mw.attackSubStep = 2;
			mw.p2DeclaredAttackers.add(mine);
			mw.p1BlockingIdx = 0;
			mw.p1DeclaredBlocker = theirs;
		} else {
			mw.p1DeclaredAttackers.add(theirs);
			mw.p2BlockingIdx = 0;
			mw.p2DeclaredBlocker = mine;
			mw.p2BlockedByAttacker = theirs;
		}
		plays(mw, PriorityWindow.BLOCK_DECLARED);
		if (!mw.p1ForwardCards.contains(theirs) || !mw.p2ForwardCards.contains(mine)) return;
		if (p2sTurn) mw.resolveCombat(mine, false, 0, theirs, true, 0);
		else mw.resolveCombat(theirs, true, 0, mine, false, 0);
		resolveStack(mw);
	}

	private static MainWindow attackPhaseOf(boolean p2sTurn) {
		return at(p2sTurn ? GameState.Player.P2 : GameState.Player.P1, GameState.GamePhase.ATTACK);
	}

	@Test
	void aForwardStrikesHarderWhereThatDecidesTheBattle() {
		String deals = "If it deals damage to a Forward this turn, the damage increases by 2000 instead.";
		record Row(CardData raiser, int power, boolean wins) {}
		for (boolean p2sTurn : new boolean[] {true, false})
			for (Row row : List.of(new Row(sage(), 8000, true), new Row(sage(), 9000, false),
					new Row(backup("Summoner", "Fire", 2, "《Dull》, put Summoner into the Break Zone: If a Forward receives damage this turn, the damage increases by 1000 instead."), 7000, true),
					new Row(backup("Red Mage", "Fire", 2, "《Fire》《Dull》: Choose 1 Forward. During this turn, the damage dealt to it is increased by 1000 instead."), 7000, true),
					new Row(backup("Fran", "Fire", 2, "《Dull》: Choose 1 Job Sky Pirate you control. " + deals), 8000, true),
					new Row(backup("Rinok", "Fire", 2, "《Fire》: Choose 1 Job Sky Pirate. During this turn, the next damage it deals to a Forward becomes double the "
							+ "damage instead. You can only use this ability once per turn."), 12000, true))) {
				MainWindow mw = attackPhaseOf(p2sTurn);
				CardData foe = foe(mw, "Foe", 4, row.power());
				// First Strike: what it deals settles the battle.
				CardData mine = card("Vaan", "Fire", "Forward", 5, 6000, "Sky Pirate", "First Strike[[br]]When Vaan enters the field, draw 1 card.");
				p2(mw, mine, row.raiser());
				aides(mw, "Fire", 1);
				resolveStack(mw);
				fight(mw, p2sTurn);
				assertEquals(!row.wins(), mw.p1ForwardCards.contains(foe), row + (p2sTurn ? " on its turn" : " on P1's") + "\n" + mw.gameLogText());
				assertEquals(row.wins(), mw.p2ForwardCards.contains(mine), row.toString());
				if (!row.wins()) assertTrue(names(Arrays.asList(mw.p2BackupCards)).contains(row.raiser().name()), "kept where it decides nothing");
			}
	}

	@Test
	void theNextBlowOfAFoeIsSoftened() {
		MainWindow mw = attackPhaseOf(false);
		CardData foe = foe(mw, "Foe", 4, 7000), mine = makeForward("Mine", "Fire", 5, 7000);
		p2(mw, mine, backup("Archer", "Wind", 2, "《Wind》《Dull》, put Archer into the Break Zone: Choose 1 Forward opponent controls. During this "
				+ "turn, the next damage it deals to a Forward becomes 0 instead."));
		aides(mw, "Wind", 1);
		fight(mw, false);
		assertEquals(List.of(mine), mw.p2ForwardCards);
		assertFalse(mw.p1ForwardCards.contains(foe));
	}

	@Test
	void aForwardLostEitherWayTakesADearerFoeAlong() {
		for (boolean p2sTurn : new boolean[] {true, false})
			for (int cost : new int[] {4, 2}) {
				MainWindow mw = attackPhaseOf(p2sTurn);
				foe(mw, "Foe", cost, 8000);
				p2(mw, makeForward("Mine", "Fire", 3, 6000), sage());
				fight(mw, p2sTurn);
				assertTrue(mw.p2ForwardCards.isEmpty());
				assertEquals(cost != 4, mw.p1ForwardCards.size() == 1, "a foe of cost " + cost + ", for a Sage of 2");
				assertEquals(cost != 4, mw.p2BackupCards[0] != null, "a foe of cost " + cost + ", for a Sage of 2");
			}
	}

	@Test
	void ninjaTakesWhatItFightsWithItWhenThatIsWorthMore() {
		record Row(int cost, int power, int aides, boolean used) {}
		for (boolean p2sTurn : new boolean[] {true, false})
			for (Row row : List.of(new Row(5, 9000, 2, true), new Row(5, 9000, 1, false), new Row(5, 2000, 2, false))) {
				MainWindow mw = attackPhaseOf(p2sTurn);
				foe(mw, "Foe", row.cost(), row.power());
				p2(mw, ninja());
				aides(mw, "Lightning", row.aides());
				fight(mw, p2sTurn);
				assertEquals(row.used(), mw.gameLogText().contains("Activates ability: Ninja"), row.toString());
				assertEquals(row.power() == 9000 && !row.used(), mw.p1ForwardCards.size() == 1, row.toString());
			}
	}

	/** The Forwards of P1's {@code attackers} attack, alone or as a party; what the CPU blocks with. */
	private static String blocksWith(MainWindow mw, CardData... attackers) {
		mw.p1DeclaredAttackers.addAll(List.of(attackers));
		ComputerPlayer cpu = new ComputerPlayer(mw);
		cpu.playInWindow(PriorityWindow.ATTACK_DECLARED, null);
		Integer[] at = { null };
		if (attackers.length == 1) cpu.requestBlocker(attackers[0].power(), new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD), false,
				t -> at[0] = t == null ? null : t.idx());
		else cpu.requestPartyBlocker(List.of(0, 1), 0, false, i -> at[0] = i);
		return at[0] == null ? "none" : mw.p2ForwardCards.get(at[0]).name();
	}

	@Test
	void ninjaBlocksWhatItWouldTakeAlong() {
		MainWindow mw = p1Attacks();
		p2(mw, ninja());
		aides(mw, "Lightning", 2);
		assertEquals("Ninja", blocksWith(mw, foe(mw, "Foe", 5, 9000)));

		mw = p1Attacks();
		p2(mw, ninja());
		aides(mw, "Lightning", 2);
		assertEquals("none", blocksWith(mw, foe(mw, "Foe", 2, 9000)), "worth no more than it is");

		mw = p1Attacks();
		p2(mw, ninja());
		aides(mw, "Lightning", 2);
		assertEquals("Ninja", blocksWith(mw, foe(mw, "One", 2, 9000), foe(mw, "Two", 3, 9000)));
	}

	// ---- The last point of damage -------------------------------------------------------------

	@Test
	void theLastPointOfDamageIsBlockedWhateverItCosts() {
		for (boolean party : new boolean[] {true, false}) for (int damage : new int[] {5, 6}) {
			MainWindow mw = p1Attacks();
			p2(mw, makeForward("Dear", "Fire", 4, 3000), makeForward("Cheap", "Fire", 2, 1000));
			p2Damage(mw, damage);
			CardData one = foe(mw, "One", 5, 9000), two = foe(mw, "Two", 4, 9000);
			assertEquals(damage == 6 ? "Cheap" : "none", party ? blocksWith(mw, one, two) : blocksWith(mw, one), damage + " points, a party " + party);
		}
	}

	@Test
	void theCpuShieldsItselfFromAnUnblockedAttack() {
		record Row(CardData shield, int damage, int marked, boolean used) {}
		for (Row row : List.of(new Row(gabranth(), 6, 0, true), new Row(gabranth(), 5, 0, false),
				// Auron outlives the 8000 he takes for it — unless he is hurt already.
				new Row(auron(), 2, 0, true), new Row(auron(), 2, 1000, false), new Row(auron(), 6, 1000, true))) {
			MainWindow mw = p1Attacks();
			p2(mw, row.shield());
			mw.p2ForwardStates.set(0, CardState.DULL);
			mw.p2ForwardDamage.set(0, row.marked());
			p2Damage(mw, row.damage());
			mw.p1DeclaredAttackers.add(foe(mw, "Foe", 5, 9000));
			assertEquals(row.used(), plays(mw, PriorityWindow.BLOCK_DECLARED), row.toString());
			assertEquals(row.used(), mw.p2Turn.nextDamageZero, row.toString());
		}
	}

	// ---- Boosts, damage and activations at the right moment -----------------------------------

	private static CardData kefka() {
		return backup("Kefka", "Earth", 4, "《Dull》: Choose 1 Forward you control. It gains +5000 power until the end of the turn. At the end of the turn, break it.");
	}

	private static CardData berserker() {
		return forward("Berserker", "Fire", 2, 5000, "《Fire》: Berserker gains +3000 power until the end of the turn. At the end of the turn, break Berserker.");
	}

	private static CardData baralai() {
		return backup("Baralai", "Wind", 2, "《Dull》, put Baralai into the Break Zone: Choose up to 2 Forwards. Activate them.");
	}

	private static CardData wakka() {
		return forward("Wakka", "Water", 4, 8000, "[[s]]Status Reels[[/]] 《S》《Water》: Choose 1 Forward. Until the end of the turn, it loses all its "
				+ "abilities and its power becomes 1000.");
	}

	/** Whether the CPU uses {@code c}, seated since before the turn and able to pay, in its Main Phase 1. */
	private static boolean usesInMain(MainWindow mw, CardData c) {
		if (!mw.p2ForwardCards.contains(c)) p2(mw, c);
		aides(mw, c.elements()[0], 4);
		spare(mw, c);
		spare(mw, makeForward("Other", c.elements()[0], 1, 1000));
		boolean used = new ComputerPlayer(mw).tryP2UseAbility(c, false, CardState.ACTIVE, 0, () -> {}, () -> {});
		resolveStack(mw);
		return used;
	}

	private static MainWindow p2sMain() { return at(GameState.Player.P2, GameState.GamePhase.MAIN_1); }

	@Test
	void whatDecidesNothingInTheMainPhaseIsKept() {
		for (CardData c : List.of(kefka(), berserker(), baralai(), wakka(),
				forward("Ninja", "Wind", 3, 6000, "《Wind》, discard 1 card from your hand: Choose 1 Forward. Deal it 2000 damage."),
				forward("Terra", "Ice", 3, 6000, "[[s]]Trance[[/]] 《S》《Ice》《Ice》: Until the end of the turn, Terra gains +3000 power and First Strike."),
				forward("Terra", "Ice", 4, 7000, "[[s]]Magic Charge[[/]] 《S》: Terra gains \"If Terra deals damage to a Forward, double the damage\" until the end of the turn."),
				forward("Tidus", "Water", 4, 7000, "[[s]]Blitz Ace[[/]] 《S》《Water》《Water》: Until the end of the turn Tidus gains Brave. Tidus can attack as many "
						+ "times as your points of damage this turn."),
				forward("Ultimecia", "Water", 5, 9000, "[[s]]Time Compression[[/]] 《S》《Water》《Water》《Water》: Freeze all the Forwards other than Ultimecia."),
				forward("Vayne", "Ice", 4, 8000, "[[s]]Force of Will[[/]] 《S》《Ice》《Ice》: Freeze all the Forwards opponent controls."),
				forward("Orlandeau", "Lightning", 5, 7000, "《Lightning》《Lightning》: Orlandeau gains Haste until the end of the turn."),
				backup("Red Mage", "Lightning", 2, "《Lightning》《Dull》: Choose 1 Forward. It gains Haste until the end of the turn."),
				backup("Aerith", "Wind", 3, "[[s]]Planet Protector[[/]] 《S》《Dull》: Activate all Forwards you control. They cannot be chosen by Summons or abilities this turn."),
				backup("White Mage", "Water", 2, "《Water》《Dull》, put White Mage into the Break Zone: Activate all the Forwards you control."),
				backup("Sazh", "Fire", 3, "《Dull》: Choose 1 Forward. Deal it 2000 damage. Sazh will not activate during your next Active Phase."))) {
			MainWindow mw = p2sMain();
			foe(mw, "Foe", 4, 7000);
			foe(mw, "Small", 2, 3000);
			p2(mw, makeForward("Ally", "Fire", 3, 7000));
			assertFalse(usesInMain(mw, c), c.name() + ": " + c.actionAbilities().get(0).effectText());
		}
	}

	@Test
	void whatTheMainPhaseGivesSomethingToDoIsUsed() {
		record Row(CardData card, Consumer<MainWindow> board) {}
		for (Row row : List.of(
				new Row(wakka(), mw -> mw.p1ForwardDamage.set(1, 1000)),
				new Row(forward("Ninja", "Wind", 3, 6000, "《Wind》, discard 1 card from your hand: Choose 1 Forward. Deal it 2000 damage."), mw -> mw.p1ForwardDamage.set(1, 1000)),
				new Row(backup("Sazh", "Fire", 3, "《Dull》: Choose 1 Forward. Deal it 2000 damage. Sazh will not activate during your next Active Phase."),
						mw -> mw.p1ForwardDamage.set(1, 1000)),
				new Row(forward("Tidus", "Water", 4, 7000, "[[s]]Blitz Ace[[/]] 《S》《Water》《Water》: Until the end of the turn Tidus gains Brave. Tidus can attack as many "
						+ "times as your points of damage this turn."), mw -> p2Damage(mw, 2)),
				new Row(forward("Ultimecia", "Water", 5, 9000, "[[s]]Time Compression[[/]] 《S》《Water》《Water》《Water》: Freeze all the Forwards other than Ultimecia."),
						mw -> Collections.fill(mw.p1ForwardStates, CardState.DULL)),
				new Row(backup("White Mage", "Water", 2, "《Water》《Dull》, put White Mage into the Break Zone: Activate all the Forwards you control."),
						mw -> mw.p2ForwardStates.set(0, CardState.DULL)))) {
			MainWindow mw = p2sMain();
			foe(mw, "Foe", 4, 7000);
			foe(mw, "Small", 2, 3000);
			p2(mw, makeForward("Ally", "Fire", 3, 7000));
			row.board().accept(mw);
			assertTrue(usesInMain(mw, row.card()), row.card().name());
		}
	}

	@Test
	void hasteGoesToAForwardThatWouldAttackWithIt() {
		record Row(CardData card, boolean itself) {}
		for (Row row : List.of(new Row(forward("Orlandeau", "Lightning", 5, 7000, "《Lightning》《Lightning》: Orlandeau gains Haste until the end of the turn."), true),
				new Row(forward("Terra", "Fire", 3, 7000, "《Fire》: Until the end of the turn, Terra gains +2000 power and Haste."), true),
				new Row(backup("Red Mage", "Lightning", 2, "《Lightning》《Dull》: Choose 1 Forward. It gains Haste until the end of the turn."), false)))
			for (int blocker : new int[] {3000, 12000}) {
				MainWindow mw = p2sMain();
				foe(mw, "Foe", 4, blocker);
				p2(mw, makeForward("Old", "Fire", 6, 9000));
				CardData newcomer = row.itself() ? row.card() : makeForward("New", "Fire", 3, 7000);
				p2(mw, newcomer);
				mw.p2ForwardPlayedOnTurn.set(1, mw.gameState.getTurnNumber());
				assertEquals(blocker == 3000, usesInMain(mw, row.card()), row.card().name() + " against " + blocker);
				assertEquals(blocker == 3000, mw.effectiveP2HasTrait(1, CardData.Trait.HASTE), row.card().name() + " against " + blocker);
				assertFalse(mw.effectiveP2HasTrait(0, CardData.Trait.HASTE), "it can attack already");
			}
	}

	@Test
	void aForwardBoostsItselfWhereThatDecidesTheBattle() {
		record Row(CardData card, int foe) {}
		for (boolean p2sTurn : new boolean[] {true, false})
			for (Row row : List.of(
					new Row(forward("Terra", "Ice", 3, 6000, "[[s]]Trance[[/]] 《S》《Ice》《Ice》: Until the end of the turn, Terra gains +3000 power and First Strike."), 8000),
					new Row(forward("Terra", "Ice", 4, 6000, "[[s]]Magic Charge[[/]] 《S》: Terra gains \"If Terra deals damage to a Forward, double the damage\" until the end of the turn."), 9000),
					new Row(forward("Layle", "Ice", 3, 6000, "Discard 1 card: Layle gains +1000 power until the end of the turn."), 6500),
					new Row(forward("Gilgamesh", "Ice", 3, 6000, "《Ice》: Gilgamesh gains +1000 power until the end of the turn."), 6500))) {
				CardData c = row.card();
				MainWindow mw = attackPhaseOf(p2sTurn);
				CardData foe = foe(mw, "Foe", 6, row.foe());
				p2(mw, c);
				aides(mw, "Ice", 2);
				spare(mw, c);
				fight(mw, p2sTurn);
				assertFalse(mw.p1ForwardCards.contains(foe), c.name() + (p2sTurn ? " on its turn\n" : " on P1's\n") + mw.gameLogText());
			}
	}

	@Test
	void aForwardBoostsItselfToOutlastDamage() throws Exception {
		for (int damage : new int[] {6000, 7000}) {
			MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_1);
			CardData gilgamesh = forward("Gilgamesh", "Earth", 5, 6000, "《Earth》: Gilgamesh gains +1000 power until the end of the turn. "
					+ "You can only use this ability once per turn.");
			p2(mw, gilgamesh);
			aides(mw, "Earth", 1);
			faces(mw, true, "Choose 1 Forward. Deal it " + damage + " damage.", p2Slot(0));
			assertEquals(damage == 6000, mw.p2ForwardCards.contains(gilgamesh), damage + "\n" + mw.gameLogText());
			assertEquals(damage == 6000, mw.gameLogText().contains("Gilgamesh gains"), "spent only where it helps");
		}
	}

	@Test
	void aBoostThatBreaksItsForwardIsForOneLostAlready() {
		record Row(CardData booster, int power, int cost, boolean used) {}
		for (boolean p2sTurn : new boolean[] {true, false})
			for (Row row : List.of(new Row(kefka(), 9000, 4, true), new Row(kefka(), 4000, 4, false), new Row(kefka(), 11000, 4, false),
					new Row(berserker(), 7000, 4, true), new Row(berserker(), 4000, 4, false), new Row(berserker(), 9000, 4, false))) {
				MainWindow mw = attackPhaseOf(p2sTurn);
				CardData foe = foe(mw, "Foe", row.cost(), row.power());
				if (row.booster().isBackup()) p2(mw, makeForward("Mine", "Fire", 3, 5000));
				p2(mw, row.booster());
				aides(mw, "Fire", 1);
				fight(mw, p2sTurn);
				assertEquals(row.used(), mw.gameLogText().contains("Combat trick"), row + (p2sTurn ? " on its turn" : " on P1's"));
				assertEquals(row.power() > 5000 && !row.used(), mw.p1ForwardCards.contains(foe), row.toString());
			}
	}

	@Test
	void theFoeInABattleIsWeakenedOnEitherTurn() {
		for (boolean p2sTurn : new boolean[] {true, false})
			for (CardData c : List.of(wakka(), forward("Shiva", "Water", 4, 8000, "《Water》: Choose 1 Forward. Deal it 2000 damage."))) {
				MainWindow mw = attackPhaseOf(p2sTurn);
				CardData foe = foe(mw, "Foe", 6, 9000);
				foe(mw, "Bystander", 7, 9000);
				p2(mw, c);
				aides(mw, "Water", 2);
				spare(mw, c);
				fight(mw, p2sTurn);
				assertFalse(mw.p1ForwardCards.contains(foe), c.name() + (p2sTurn ? " on its turn\n" : " on P1's\n") + mw.gameLogText());
			}
	}

	@Test
	void aRemovalThatCostsItsOwnCardHasToBeWorthIt() {
		for (int cost : new int[] {6, 1}) {
			MainWindow mw = attackPhaseOf(true);
			CardData foe = foe(mw, "Foe", cost, 9000);
			p2(mw, makeForward("Mine", "Fire", 1, 8000), backup("Bomb", "Fire", 3, "Put Bomb into the Break Zone: Choose 1 Forward. Break it."));
			fight(mw, true);
			assertEquals(cost == 1, names(Arrays.asList(mw.p2BackupCards)).contains("Bomb"), "for a foe of cost " + cost);
			assertEquals(cost == 1, mw.p1ForwardCards.contains(foe));
		}
	}

	@Test
	void twoAreWokenTogetherForTheAttackThatWins() {
		for (int damage : new int[] {6, 0}) {
			MainWindow mw = p2sMain();
			p2(mw, makeForward("One", "Fire", 3, 7000), makeForward("Two", "Fire", 4, 8000), baralai());
			mw.p2ForwardStates.set(0, CardState.DULL);
			mw.p2ForwardStates.set(1, CardState.DULL);
			for (int i = 0; i < damage; i++) mw.gameState.getP1DamageZone().add(makeForward("Damage " + i, "Ice", 1, 1000));
			assertEquals(damage == 6, new ComputerPlayer(mw).readyAnAttacker(), "P1 on " + damage);
			resolveStack(mw);
			assertEquals(Collections.nCopies(2, damage == 6 ? CardState.ACTIVE : CardState.DULL), mw.p2ForwardStates.subList(0, 2));
		}
	}

	// ---- Forwards that break what they damage -------------------------------------------------

	private static CardData luso() { return forward("Luso", "Lightning", 1, 3000, "When Luso deals damage to a Forward, break it."); }

	private static CardData lich() {
		return forward("Lich", "Earth", 5, 9000, "When Lich deals damage to a Forward or is dealt damage by a Forward, break that Forward.");
	}

	/** A Forward no ability breaks without dealing it damage. */
	private static CardData bulwark(int cost, int power) {
		return forward("Bulwark", "Water", cost, power, "Bulwark cannot be broken by opposing Summons or abilities that don't deal damage.");
	}

	private static CardData swift(int cost, int power) { return forward("Swift", "Water", cost, power, "First Strike[[br]]When Swift enters the field, draw 1 card."); }

	private static CardData plain(int cost, int power) { return plain("Plain", cost, power); }

	private static CardData plain(String name, int cost, int power) { return makeForward(name, "Fire", cost, power); }

	/** {@code foe} on P1's field and {@code mine} on P2's, in the Attack Phase of {@code player}. */
	private static MainWindow facing(GameState.Player player, CardData foe, CardData... mine) {
		MainWindow mw = at(player, GameState.GamePhase.ATTACK);
		placeP1Forward(mw, foe);
		mw.p1ForwardPlayedOnTurn.set(0, -1);
		p2(mw, mine);
		resolveStack(mw);
		return mw;
	}

	private static boolean attacks(CardData mine, CardData foe) {
		MainWindow mw = facing(GameState.Player.P2, foe, mine);
		return new ComputerPlayer(mw).weighAttack(p2Slot(0), mine).hold() == null;
	}

	@Test
	void theCpuAttacksWithWhatBreaksItsBlocker() {
		assertTrue(attacks(luso(), plain(5, 9000)), "a 9000 for a Luso");
		assertFalse(attacks(luso(), bulwark(5, 9000)));
		assertFalse(attacks(luso(), swift(5, 9000)), "broken before he strikes");
		assertTrue(attacks(lich(), plain(6, 10000)));
		assertFalse(attacks(lich(), plain(3, 10000)), "a trade that costs the dearer card");
	}

	@Test
	void theCpuDoesNotAttackIntoWhatWouldBreakItsAttacker() {
		assertFalse(attacks(plain(5, 9000), luso()));
		assertTrue(attacks(bulwark(5, 9000), luso()));
		assertTrue(attacks(swift(5, 9000), luso()));
		assertFalse(attacks(plain(6, 10000), lich()));
		assertFalse(attacks(swift(6, 10000), lich()), "Lich breaks what damages him, First Strike or not");
		assertTrue(attacks(bulwark(6, 10000), lich()));
	}

	@Test
	void theCpuBlocksWithWhatBreaksTheAttacker() {
		record Row(CardData attacker, CardData blocker, boolean blocks) {}
		for (Row row : List.of(new Row(plain(5, 9000), luso(), true), new Row(bulwark(5, 9000), luso(), false),
				new Row(luso(), plain(5, 9000), false), new Row(luso(), plain(1, 3000), true), new Row(luso(), bulwark(5, 9000), true),
				new Row(plain(6, 10000), lich(), true), new Row(plain(3, 10000), lich(), false))) {
			MainWindow mw = facing(GameState.Player.P1, row.attacker(), row.blocker());
			assertEquals(row.blocks() ? row.blocker().name() : "none", blocksWith(mw, row.attacker()), row.toString());
		}
	}

	@Test
	void aPartyIsWeighedAgainstWhatBreaksItsMembers() {
		for (boolean deadly : new boolean[] {true, false}) {
			MainWindow mw = facing(GameState.Player.P2, deadly ? luso() : plain(1, 3000), plain("One", 4, 7000), plain("Two", 4, 7000));
			assertEquals(deadly, new ComputerPlayer(mw).partyLossReason(List.of(0, 1)) != null, "against Luso: " + deadly);
		}
		CardData one = plain("One", 4, 7000), two = plain("Two", 4, 7000);
		MainWindow mw = facing(GameState.Player.P1, one, plain(4, 7000), luso());
		placeP1Forward(mw, two);
		assertEquals("Luso", blocksWith(mw, one, two), "he takes both");

		mw = facing(GameState.Player.P1, luso(), plain(5, 9000));
		CardData small = plain(1, 2000);
		placeP1Forward(mw, small);
		assertEquals("none", blocksWith(mw, mw.p1ForwardCards.get(0), small), "2 cost taken for 5 lost");
	}

	@Test
	void whatBreaksWhatItDamagesGivesEachMemberTheLeastThatDamagesIt() {
		MainWindow mw = facing(GameState.Player.P1, plain(1, 5000), luso());
		for (int cost : new int[] {4, 2, 3}) placeP1Forward(mw, plain("Cost " + cost, cost, 7000));
		mw.p2DeclaredBlocker = mw.p2ForwardCards.get(0);
		assertEquals(Map.of(1, 1000, 3, 1000, 2, 1000), mw.p2AiBuildDamageMap(List.of(0, 1, 2, 3), 3000), "the dearest three");
	}

	@Test
	void aBlockersDamageIsNotWastedOnWhatCannotBeBroken() {
		MainWindow mw = facing(GameState.Player.P1, forward("Rock", "Earth", 2, 3000, "Rock cannot be broken."), plain(5, 9000));
		placeP1Forward(mw, plain(4, 8000));
		mw.p2DeclaredBlocker = mw.p2ForwardCards.get(0);
		assertEquals(8000, mw.p2AiBuildDamageMap(List.of(0, 1), 9000).get(1));
	}

	@Test
	void aTrickThatHasTheFoeBreakDecidesTheBattle() {
		CardData soldier = backup("Sky Soldier", "Fire", 2, "《Dull》, put Sky Soldier into the Break Zone: Choose 1 Forward. It gains \"When "
				+ "this Forward deals battle damage to a Forward, break that Forward.\" until the end of the turn.");
		CardData vallaide = forward("Vallaide", "Fire", 2, 5000, "《1》: Choose 1 Forward. It gains \"When this Forward is dealt damage, break "
				+ "this Forward.\" until the end of the turn. You can only use this ability once per turn.");
		for (CardData trick : List.of(soldier, vallaide)) for (boolean p2sTurn : new boolean[] {true, false})
			for (CardData foe : List.of(plain(5, 9000), bulwark(5, 9000))) {
				MainWindow mw = facing(p2sTurn ? GameState.Player.P2 : GameState.Player.P1, foe, makeForward("Mine", "Fire", 2, 5000), trick);
				aides(mw, "Fire", 1);
				fight(mw, p2sTurn);
				boolean decides = foe.name().equals("Plain");
				assertEquals(!decides, mw.p1ForwardCards.contains(foe), trick.name() + " against " + foe.name());
				assertEquals(decides, mw.gameLogText().contains("Combat trick"), trick.name() + " against " + foe.name());
			}
		for (CardData trick : List.of(soldier, vallaide)) {
			MainWindow mw = at(GameState.Player.P2, GameState.GamePhase.MAIN_1);
			foe(mw, "Foe", 5, 9000);
			p2(mw, trick, plain(2, 5000));
			aides(mw, "Fire", 1);
			assertFalse(new ComputerPlayer(mw).tryP2UseAbility(trick, false, CardState.ACTIVE, 0, () -> {}, () -> {}), trick.name());
		}
	}

	// ---- Damage moved onto another Forward ----------------------------------------------------

	private static CardData kimahri() {
		return forward("Kimahri", "Earth", 5, 8000, "《0》: Choose 1 Forward you control other than Kimahri. During this turn, the next damage "
				+ "dealt to it is dealt to Kimahri instead. You can only use this ability once per turn.");
	}

	private static CardData paladin() {
		return backup("Paladin", "Water", 2, "《Water》《Dull》, put Paladin into the Break Zone: Choose 1 Forward you control and 1 other "
				+ "Forward you control. During this turn, the next damage dealt to the former is received by the latter instead.");
	}

	@Test
	void aBlowIsMovedOntoAForwardThatOutlastsItOrIsWorthLess() {
		record Row(int foePower, int cost, List<String> left) {}
		for (boolean p2sTurn : new boolean[] {true, false})
			for (Row row : List.of(new Row(7000, 5, List.of("Mine", "Kimahri")), new Row(9000, 5, List.of("Kimahri")), new Row(9000, 6, List.of("Mine")))) {
				MainWindow mw = facing(p2sTurn ? GameState.Player.P2 : GameState.Player.P1, plain(3, row.foePower()),
						makeForward("Mine", "Fire", row.cost(), 5000), kimahri());
				fight(mw, p2sTurn);
				assertEquals(row.left(), names(mw.p2ForwardCards), row.toString());
				assertEquals(row.left().contains("Mine"), mw.gameLogText().contains("Combat trick"), row.toString());
			}
	}

	@Test
	void aBlowIsMovedOntoTheOneThatLosesLeastByIt() {
		MainWindow mw = facing(GameState.Player.P1, plain(3, 8000), makeForward("Mine", "Fire", 6, 5000),
				makeForward("Cheap", "Fire", 1, 1000), makeForward("Sturdy", "Fire", 5, 9000), paladin());
		aides(mw, "Water", 1);
		fight(mw, false);
		assertEquals(List.of("Mine", "Cheap", "Sturdy"), names(mw.p2ForwardCards), mw.gameLogText());
		assertEquals(8000, mw.p2ForwardDamage.get(2));
	}

	@Test
	void theCpuCountsOnAMoveOfItsOwnAndOnP1s() {
		assertFalse(attacks(plain(5, 5000), plain(3, 7000)));
		MainWindow mw = facing(GameState.Player.P2, plain(3, 7000), plain(5, 5000), kimahri());
		assertNull(new ComputerPlayer(mw).weighAttack(p2Slot(0), mw.p2ForwardCards.get(0)).hold(), "Kimahri would take the blow");

		mw = facing(GameState.Player.P2, plain(3, 6000), plain(1, 6000));
		assertNull(new ComputerPlayer(mw).weighAttack(p2Slot(0), mw.p2ForwardCards.get(0)).hold(), "a trade for a dearer card");
		placeP1Forward(mw, kimahri());
		mw.p1ForwardStates.set(1, CardState.DULL);
		assertNotNull(new ComputerPlayer(mw).weighAttack(p2Slot(0), mw.p2ForwardCards.get(0)).hold(), "P1's Kimahri would take that blow");
	}

	@Test
	void damageOfAnEffectIsMovedWhereTheOtherOutlastsIt() throws Exception {
		CardData riddar = forward("Riddar", "Earth", 4, 9000, "If you control 3 or more Forwards, Riddar gains \"If Riddar is dealt damage by your "
				+ "opponent's abilities, the damage becomes 0 instead.\"[[br]]《0》: Choose 1 Forward you control other than Riddar. During this turn, "
				+ "the next damage dealt to it is dealt to Riddar instead. You can only use this ability once per turn.");
		String one = "Choose 1 Forward. Deal it %d damage.", both = "Choose 2 Forwards. Deal them %d damage.";
		record Row(CardData taker, int cost, String text, boolean summon, List<String> left) {}
		for (Row row : List.of(new Row(kimahri(), 5, one.formatted(7000), true, List.of("Mine", "Kimahri")),
				new Row(kimahri(), 5, one.formatted(9000), true, List.of("Kimahri")),
				new Row(kimahri(), 6, one.formatted(9000), true, List.of("Mine")),
				new Row(kimahri(), 5, "Choose 1 Forward. Break it.", true, List.of("Kimahri")),
				new Row(kimahri(), 5, both.formatted(3000), true, List.of("Mine", "Kimahri")),
				new Row(kimahri(), 5, both.formatted(5000), true, List.of("Kimahri")),
				new Row(riddar, 3, one.formatted(12000), false, List.of("Mine", "Riddar", "Third")),
				new Row(riddar, 3, one.formatted(12000), true, List.of("Riddar", "Third")))) {
			MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_1);
			p2(mw, makeForward("Mine", "Fire", row.cost(), 3000), row.taker());
			if (row.taker() == riddar) p2(mw, makeForward("Third", "Fire", 1, 1000));
			faces(mw, row.summon(), row.text(), row.text().startsWith("Choose 2") ? new ForwardTarget[] { p2Slot(0), p2Slot(1) } : new ForwardTarget[] { p2Slot(0) });
			assertEquals(row.left(), names(mw.p2ForwardCards), row + "\n" + mw.gameLogText());
			assertEquals(row.left().contains("Mine"), mw.gameLogText().contains("moves the damage"), row.toString());
		}
	}

	// ---- Damage made 0, and the last point of it dealt by an effect ---------------------------

	private static CardData neon() {
		return forward("Neon", "Water", 3, 7000, "[[s]]Runic[[/]] 《S》: Choose 1 Summon or auto-ability. During this turn, if it deals damage "
				+ "to a Forward or a player, the damage becomes 0 instead.");
	}

	@Test
	void theCpuMakesTheDamageOfAnEffectZero() throws Exception {
		record Row(String text, boolean summon, int cost, boolean used) {}
		for (Row row : List.of(new Row("Choose 1 Forward. Deal it 7000 damage.", true, 5, true), new Row("Choose 1 Forward. Deal it 7000 damage.", true, 1, false),
				new Row("Choose 1 Forward. Deal it 7000 damage.", false, 5, false), new Row("Choose 1 Forward. Break it.", true, 5, false))) {
			MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_1);
			CardData neon = neon();
			p2(mw, makeForward("Mine", "Fire", row.cost(), 5000), neon);
			spare(mw, neon);
			faces(mw, row.summon(), row.text(), p2Slot(0));
			assertEquals(row.used() ? List.of("Mine", "Neon") : List.of("Neon"), names(mw.p2ForwardCards), row + "\n" + mw.gameLogText());
			assertEquals(row.used() ? 0 : 1, mw.gameState.getP2Hand().size(), row.toString());
		}
	}

	@Test
	void theLastPointOfDamageAnEffectWouldDealIsAnswered() throws Exception {
		String point = "Bolt deals your opponent 1 point of damage.", three = "Bolt deals your opponent 3 points of damage.";
		record Row(CardData answer, String text, int damage, boolean answered) {}
		for (Row row : List.of(new Row(neon(), point, 6, true), new Row(neon(), point, 5, false), new Row(neon(), three, 4, true),
				new Row(gabranth(), point, 6, true), new Row(gabranth(), point, 5, false))) {
			MainWindow mw = at(GameState.Player.P1, GameState.GamePhase.MAIN_1);
			p2(mw, row.answer());
			spare(mw, row.answer());
			p2Damage(mw, row.damage());
			for (int i = 0; i < 5; i++) mw.gameState.getP2MainDeck().addLast(plain(1, 1000));
			faces(mw, true, row.text());
			assertEquals(row.answered() ? row.damage() : row.damage() + 1, mw.gameState.getP2DamageZone().size(), row + "\n" + mw.gameLogText());
			assertEquals(row.answered(), mw.gameLogText().contains("[P2] Answers"), row.toString());
		}
	}
}
