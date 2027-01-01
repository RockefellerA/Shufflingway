package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static shufflingway.TestCards.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.graphics.CardAnimation;

/**
 * The windows the CPU holds priority in while P1 acts (tools/claude/cpu-decisions.md, OT), driven
 * through the real turn flow: P1 passes, the CPU makes a play in the window, and the turn carries on.
 *
 * <p>The plays are scripted ({@link ScriptedCpu}) — which play is worth making is not these tests'
 * business — but each is made the way the CPU makes it on its own turn, paid for out of its own
 * Backups ({@link ComputerPlayer#castFromHandIfAble}). The turn flow runs on Swing timers, so each
 * test drives it on the EDT and waits for where it should end up; P1's Respond window, which a bare
 * {@link MainWindow} never shows, is stood in for by passing on whatever the CPU puts on the Stack.
 */
class OpponentTurnWindowTest {

	/**
	 * The real CPU, recording every window it is asked in, and that P2's turn began rather than
	 * playing it. {@link #playing} turns it into a scripted one: the first time it holds priority in
	 * that window it makes that play, and it makes none of its own anywhere — the engine-readiness
	 * tests are about the window, not about what the CPU would choose.
	 */
	private static final class ScriptedCpu extends ComputerPlayer {
		final List<PriorityWindow> held = new ArrayList<>();
		private PriorityWindow window;
		private BooleanSupplier play;
		private boolean scriptOnly;
		boolean turnBegan;

		ScriptedCpu(MainWindow mw) {
			super(mw);
			pauseMs = 1;
		}

		ScriptedCpu playing(PriorityWindow window, BooleanSupplier play) {
			this.window = window;
			this.play = play;
			this.scriptOnly = true;
			return this;
		}

		@Override boolean playInWindow(PriorityWindow w, StackEntry entry) {
			held.add(w);
			if (w == window && play != null) {
				BooleanSupplier p = play;
				play = null;
				if (p.getAsBoolean()) return true;
			}
			return !scriptOnly && super.playInWindow(w, entry);
		}

		@Override public void runTurn() { turnBegan = true; }
	}

	/** A board at {@code phase} of P1's turn, against {@code cpu}'s seat. */
	private static MainWindow p1sTurnAt(GameState.GamePhase phase) {
		MainWindow mw = new MainWindow();
		mw.p2AutoPassMs = 1;
		mw.gameState.startFirstTurn(GameState.Player.P1);
		while (mw.gameState.getCurrentPhase() != phase) mw.gameState.advancePhase();
		for (int i = 0; i < 5; i++) {
			CardData filler = makeForward("Deck " + i, "Ice", 1, 1000);
			mw.gameState.getIdentity().put(filler, false);
			mw.gameState.getP2MainDeck().add(filler);
		}
		return mw;
	}

	/** P2 holds {@code card} and {@code backups} active Fire Backups to pay for it with. */
	private static void p2Holds(MainWindow mw, CardData card, int backups) {
		for (int i = 0; i < backups; i++) placeP2Backup(mw, makeBackup("Aide " + i, "Fire", 1));
		mw.gameState.getIdentity().put(card, false);
		mw.gameState.getP2Hand().add(card);
	}

	/** A Fire Summon that breaks whatever opposing Forward 9000 damage reaches. */
	private static CardData bolt() {
		return makeSummon("Bolt", "Fire", 1, "Choose 1 Forward opponent controls. Deal it 9000 damage.");
	}

	/** A Fire Forward with Back Attack, cost 3, power 9000. */
	private static CardData ambusher() {
		return makeForwardWithTraits("Ambusher", "Fire", 9000, EnumSet.of(CardData.Trait.BACK_ATTACK));
	}

	private static void onEdt(Runnable r) throws Exception {
		SwingUtilities.invokeAndWait(r);
	}

	/** How the log line ends that gives P1 priority back in a phase of their own, for them to pass again. */
	private static final String PHASE_IS_YOURS_AGAIN = "priority returns to you. Click Next Phase to pass.";

	/**
	 * Lets the turn flow run until {@code done} holds, passing — as P1 would in the Respond window —
	 * on each entry the CPU puts on the Stack, and passing again in a phase of P1's own that the CPU has
	 * acted at the end of. Fails after 15 seconds, naming {@code what}.
	 */
	private static void playOut(MainWindow mw, BooleanSupplier done, String what) throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
		while (System.nanoTime() < deadline) {
			boolean[] reached = { false };
			onEdt(() -> {
				StackEntry top = mw.gameState.peekStack();
				if (top != null && !top.isP1()) mw.passStackPriority();
				reached[0] = done.getAsBoolean();
				if (!reached[0] && mw.gameLogText().stripTrailing().endsWith(PHASE_IS_YOURS_AGAIN)) mw.onNextPhase();
			});
			if (reached[0]) return;
			Thread.sleep(20);
		}
		fail("timed out waiting for " + what + "; log:\n" + mw.gameLogText());
	}

	/** P1's Forward, on the field since an earlier turn so it may attack. */
	private static CardData p1Attacker(MainWindow mw, int power) {
		CardData attacker = makeForward("Attacker", "Water", 3, power);
		placeP1Forward(mw, attacker);
		mw.p1ForwardPlayedOnTurn.set(mw.p1ForwardCards.indexOf(attacker), 0);
		return attacker;
	}

	// ---- The phase changes ----------------------------------------------------------------

	@Test
	void aSummonCastAsMainPhase1EndsResolvesAndTheAttackPhaseFollows() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData target = makeForward("Target", "Water", 3, 7000);
		placeP1Forward(mw, target);
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.MAIN_1_END, cpu::castFromHandIfAble);

		onEdt(mw::onNextPhase);
		playOut(mw, () -> mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1, "Main Phase 1 to end");

		assertTrue(mw.gameState.getP1BreakZone().contains(target), "the Bolt resolved");
		assertTrue(cpu.held.contains(PriorityWindow.MAIN_1_END));
		assertTrue(mw.gameState.getCurrentPhase() == GameState.GamePhase.ATTACK
				|| mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2, "the turn moved on");
	}

	@Test
	void aSummonCastAtAttackPreparationResolvesAndDeclareAttackersFollows() throws Exception {
		// Two that may attack, so one is left to declare whichever the Bolt breaks: with none left the
		// phase ends instead.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 0;
		p1Attacker(mw, 7000);
		CardData target = makeForward("Target", "Water", 3, 7000);
		placeP1Forward(mw, target);
		mw.p1ForwardPlayedOnTurn.set(mw.p1ForwardCards.indexOf(target), 0);
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.ATTACK_PREPARATION, cpu::castFromHandIfAble);

		onEdt(mw::onNextPhase);
		playOut(mw, () -> mw.attackSubStep == 1, "Declare Attackers");

		assertTrue(cpu.held.contains(PriorityWindow.ATTACK_PREPARATION));
		assertEquals(1, mw.gameState.getP1BreakZone().size(), "the Bolt broke one of the two");
		assertEquals(GameState.GamePhase.ATTACK, mw.gameState.getCurrentPhase());
	}

	@Test
	void aSummonCastAsMainPhase2EndsResolvesAndTheTurnPasses() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		CardData target = makeForward("Target", "Water", 3, 7000);
		placeP1Forward(mw, target);
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.MAIN_2_END, cpu::castFromHandIfAble);

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertTrue(mw.gameState.getP1BreakZone().contains(target), "the Bolt resolved before the End Phase");
		assertTrue(cpu.held.contains(PriorityWindow.MAIN_2_END));
	}

	// ---- The combat checkpoints -----------------------------------------------------------

	@Test
	void aSummonThatBreaksTheDeclaredAttackerEndsTheBattleUndamaged() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.ATTACK_DECLARED, cpu::castFromHandIfAble);

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertTrue(mw.gameState.getP2DamageZone().isEmpty(), "no attacker left to deal damage");
		assertTrue(cpu.held.contains(PriorityWindow.ATTACK_DECLARED));
	}

	@Test
	void aSummonThatBreaksAnUnblockedAttackerAfterTheBlockStepStopsItsDamage() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.BLOCK_DECLARED, cpu::castFromHandIfAble);

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertEquals(EVERY_WINDOW, cpu.held.stream().distinct().toList(), "asked at every checkpoint, in order");
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertTrue(mw.gameState.getP2DamageZone().isEmpty(), "broken before damage, so none is dealt");
	}

	@Test
	void anActionAbilityUsedAfterTheAttackIsDeclaredResolvesAndTheBattleEnds() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		CardData gunner = makeTextCard("Gunner", "Fire", "Forward", 3, 5000, null,
				"《Dull》: Choose 1 Forward opponent controls. Deal it 9000 damage.");
		placeP2Forward(mw, gunner);
		mw.p2ForwardPlayedOnTurn.set(0, 0);   // on the field since an earlier turn, so its 《Dull》 is payable
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.ATTACK_DECLARED, () -> mw.autoAbilityTriggers.executeP2AbilityActivation(
				gunner.actionAbilities().get(0), gunner,
				mw.abilityCostDull(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD)), List.of(), List.of(), 0));

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertEquals(CardState.DULL, mw.p2ForwardStates.get(0), "the Gunner paid with its 《Dull》");
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
	}

	@Test
	void aBackAttackForwardPlayedAfterTheAttackIsDeclaredCanBlockIt() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		CardData ambusher = ambusher();
		p2Holds(mw, ambusher, 3);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.ATTACK_DECLARED, cpu::castFromHandIfAble);

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertTrue(mw.p2ForwardCards.contains(ambusher), "it entered, and survived the block");
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker), "9000 breaks the 7000 attacker");
		assertTrue(mw.gameState.getP2DamageZone().isEmpty(), "blocked, so no damage");
	}

	@Test
	void theCpusBlockerGlowsOrangeFromTheBlockUntilTheBattleIsOver() throws Exception {
		// What lowers the blocker out of its row is the same field, so this is the lift's lifetime too.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 7000);
		CardData guard = p2Forward(mw, "Guard", 9000);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		Object[] duringBlockStep = new Object[2];
		mw.opponent = cpu.playing(PriorityWindow.BLOCK_DECLARED, () -> {
			duringBlockStep[0] = mw.p2DeclaredBlocker;
			duringBlockStep[1] = mw.combatGlowFor(guard, false);
			return false;
		});

		p1AttacksWith(mw);

		assertSame(guard, duringBlockStep[0], "declared as the blocker before anyone responds to the block");
		assertEquals(CardAnimation.GLOW_BLOCKING, duringBlockStep[1]);
		assertTrue(mw.p2ForwardCards.contains(guard), "it survived the battle");
		assertNull(mw.p2DeclaredBlocker, "and once damage is dealt it is no longer blocking");
		assertNull(mw.combatGlowFor(guard, false), "so the orange has come off");
	}

	// ---- P1's Stack entries ----------------------------------------------------------------

	/** P1 casts {@code summon}; returns once the CPU has had its say on it. */
	private static void p1Casts(MainWindow mw, CardData summon) throws Exception {
		onEdt(() -> {
			mw.gameState.getIdentity().put(summon, true);
			mw.pushSummonOnStack(summon, true, 0, 0, false, null, false);
			mw.showStackWindow();
		});
	}

	@Test
	void aSummonCastInResponseResolvesFirstAndP1sEntryThenResolves() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData target = makeForward("Target", "Water", 3, 7000);
		placeP1Forward(mw, target);
		CardData top = makeForward("Top", "Water", 1, 1000);
		mw.gameState.getIdentity().put(top, true);
		mw.gameState.getP1MainDeck().add(top);
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.STACK_RESPONSE, cpu::castFromHandIfAble);

		p1Casts(mw, makeSummon("Insight", "Water", 1, "Draw 1 card."));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.gameState.getP1BreakZone().contains(target), "the response resolved");
		assertTrue(mw.gameState.getP1Hand().contains(top), "and P1's Summon after it");
		assertEquals(List.of(PriorityWindow.STACK_RESPONSE, PriorityWindow.STACK_RESPONSE), cpu.held,
				"asked again when the Stack came back round to P1's entry");
	}

	@Test
	void aBackAttackForwardPlayedInResponseLeavesP1sEntryToResolve() throws Exception {
		// Nothing goes on the Stack for a Character: the response is made, and P1's entry is still
		// on top waiting for the CPU to pass on it.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData top = makeForward("Top", "Water", 1, 1000);
		mw.gameState.getIdentity().put(top, true);
		mw.gameState.getP1MainDeck().add(top);
		CardData ambusher = ambusher();
		p2Holds(mw, ambusher, 3);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.STACK_RESPONSE, cpu::castFromHandIfAble);

		p1Casts(mw, makeSummon("Insight", "Water", 1, "Draw 1 card."));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "P1's Summon to resolve");

		assertTrue(mw.p2ForwardCards.contains(ambusher));
		assertTrue(mw.gameState.getP1Hand().contains(top));
	}

	// ---- Back Attack (decision 4): the real CPU's own plays ---------------------------------

	/** Built as a dealt card is, so "Back Attack" in its text becomes the trait and its abilities parse. */
	private static CardData dealt(String name, String element, String type, int cost, int power, String text) {
		return MainWindow.buildCardData(new DeckCardDetail(null, name, element, cost, power, type,
				false, 0, false, text, false, null, null, null));
	}

	/** A Back Attack Forward whose arrival deals 4000 damage to an opposing Forward — 8-100R Jinnai's shape. */
	private static CardData sniper() {
		return dealt("Sniper", "Fire", "Forward", 3, 5000, "Back Attack[[br]]When Sniper enters the field, choose 1 "
				+ "Forward opponent controls. Deal it 4000 damage.");
	}

	@Test
	void theCpuAmbushesAnAttackerItHasNoBlockerFor() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		CardData ambusher = ambusher();
		p2Holds(mw, ambusher, 3);
		mw.opponent = new ScriptedCpu(mw);

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertTrue(mw.p2ForwardCards.contains(ambusher));
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker), "it blocked, and its 9000 broke the 7000");
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
		assertTrue(mw.gameLogText().contains("[P2] Back Attack — Ambusher: it blocks Attacker and survives"));
	}

	@Test
	void theCpuKeepsItsAmbusherWhenAForwardItAlreadyHasBlocks() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 7000);
		placeP2Forward(mw, makeForward("Guard", "Fire", 4, 9000));
		CardData ambusher = ambusher();
		p2Holds(mw, ambusher, 3);
		mw.opponent = new ScriptedCpu(mw);

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertTrue(mw.gameState.getP2Hand().contains(ambusher), "the Guard blocks; nothing to ambush for");
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
	}

	@Test
	void theCpuKeepsItsAmbusherWhenItWouldNotSurviveTheBlock() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 10000);
		CardData ambusher = ambusher();
		p2Holds(mw, ambusher, 3);
		mw.opponent = new ScriptedCpu(mw);

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertTrue(mw.gameState.getP2Hand().contains(ambusher), "9000 does not survive 10000");
		assertEquals(1, mw.gameState.getP2DamageZone().size());
	}

	@Test
	void theCpuPlaysABackAttackArrivalThatBreaksAForward() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData target = makeForward("Target", "Water", 2, 4000);
		placeP1Forward(mw, target);
		CardData sniper = sniper();
		p2Holds(mw, sniper, 3);
		mw.opponent = new ScriptedCpu(mw);

		onEdt(mw::onNextPhase);
		playOut(mw, () -> mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1, "Main Phase 1 to end");

		assertTrue(mw.p2ForwardCards.contains(sniper));
		assertTrue(mw.gameState.getP1BreakZone().contains(target), "its 4000 broke the 4000 Forward");
		assertTrue(mw.gameLogText().contains("[P2] Back Attack — Sniper: its arrival's 4000 damage breaks a Forward"));
	}

	@Test
	void theCpuHoldsABackAttackArrivalThatWouldBreakNothing() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		placeP1Forward(mw, makeForward("Big", "Water", 3, 7000));
		CardData sniper = sniper();
		p2Holds(mw, sniper, 3);
		mw.opponent = new ScriptedCpu(mw);

		onEdt(mw::onNextPhase);
		playOut(mw, () -> mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1, "Main Phase 1 to end");

		assertTrue(mw.gameState.getP2Hand().contains(sniper), "4000 breaks no 7000 Forward");
	}

	@Test
	void theCpuFlashesItsBackAttackForwardInAsYourTurnEnds() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		CardData ambusher = ambusher();
		p2Holds(mw, ambusher, 3);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertTrue(mw.p2ForwardCards.contains(ambusher), "on the field before its own turn");
		assertTrue(mw.gameLogText().contains("[P2] Back Attack — Ambusher: on the field before its own turn"));
	}

	@Test
	void theCpuWillNotDiscardToFlashInAsYourTurnEnds() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		CardData ambusher = ambusher();
		p2Holds(mw, ambusher, 0);
		for (int i = 0; i < 2; i++) {
			CardData spare = makeForward("Spare " + i, "Fire", 1, 1000);
			mw.gameState.getIdentity().put(spare, false);
			mw.gameState.getP2Hand().add(spare);
		}
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertTrue(mw.gameState.getP2Hand().contains(ambusher), "cheaper cast on its own turn, with its Backups back");
		assertEquals(3, mw.gameState.getP2Hand().size(), "nothing discarded");
	}

	// ---- Back Attack on the CPU's own turn: held, with the Backups to cast it ---------------

	/** P2's own Main Phase 1, with {@code backups} active Fire Backups. */
	private static MainWindow p2sMainPhaseWith(int backups) {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P2);
		while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
		for (int i = 0; i < backups; i++) placeP2Backup(mw, makeBackup("Aide " + i, "Fire", 1));
		return mw;
	}

	private static void p2Draws(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, false);
		mw.gameState.getP2Hand().add(card);
	}

	private static long activeP2Backups(MainWindow mw) {
		long n = 0;
		for (int i = 0; i < mw.p2BackupCards.length; i++)
			if (mw.p2BackupCards[i] != null && mw.p2BackupStates[i] == CardState.ACTIVE) n++;
		return n;
	}

	@Test
	void theCpuKeepsItsBackAttackForwardAndTheBackupsToCastItOnYourTurn() {
		MainWindow mw = p2sMainPhaseWith(5);
		CardData ambusher = ambusher();
		CardData plain = makeForward("Plain", "Fire", 2, 5000);
		p2Draws(mw, ambusher);
		p2Draws(mw, plain);
		ComputerPlayer cpu = new ComputerPlayer(mw);

		assertTrue(cpu.castFromHandIfAble(), "the Plain Forward, with the two Backups not set aside");
		assertFalse(cpu.castFromHandIfAble(), "the Ambusher is kept");

		assertTrue(mw.p2ForwardCards.contains(plain));
		assertTrue(mw.gameState.getP2Hand().contains(ambusher));
		assertEquals(3, activeP2Backups(mw), "the three that cast it on P1's turn");
	}

	@Test
	void theCpuDoesNotDiscardItsHeldCardToPayForAnother() {
		MainWindow mw = p2sMainPhaseWith(3);
		CardData ambusher = ambusher();
		p2Draws(mw, ambusher);
		p2Draws(mw, makeForward("Plain", "Fire", 2, 5000));
		ComputerPlayer cpu = new ComputerPlayer(mw);

		assertFalse(cpu.castFromHandIfAble(), "Plain could only be paid by discarding the Ambusher");
		assertTrue(mw.gameState.getP2Hand().contains(ambusher));
		assertEquals(3, activeP2Backups(mw));
	}

	@Test
	void theCpuCastsABackAttackForwardItsBackupsCouldNotCoverOnYourTurn() {
		// Not held: two Backups cannot pay its 3 alone, so it is cast as any Forward is.
		MainWindow mw = p2sMainPhaseWith(2);
		CardData ambusher = ambusher();
		p2Draws(mw, ambusher);
		p2Draws(mw, makeForward("Fodder", "Fire", 1, 1000));
		ComputerPlayer cpu = new ComputerPlayer(mw);

		assertTrue(cpu.castFromHandIfAble());
		assertTrue(mw.p2ForwardCards.contains(ambusher));
	}

	// ---- Combat tricks (decision 5) ---------------------------------------------------------

	/** A Fire Summon, cost 1: "Choose 1 Forward. It gains +2000 power until the end of the turn." */
	private static CardData might() {
		return makeSummon("Might", "Fire", 1, "Choose 1 Forward. It gains +2000 power until the end of the turn.");
	}

	/** P2's active Forward {@code name}, on the field since an earlier turn. */
	private static CardData p2Forward(MainWindow mw, String name, int power) {
		CardData f = makeForward(name, "Fire", 3, power);
		placeP2Forward(mw, f);
		mw.p2ForwardPlayedOnTurn.set(mw.p2ForwardCards.indexOf(f), 0);
		return f;
	}

	/** P1 attacks with {@code attacker}; returns once the battle is over. */
	private static void p1AttacksWith(MainWindow mw) throws Exception {
		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");
	}

	@Test
	void aTrickLetsAForwardBlockThatOtherwiseCouldNotSurvive() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 8000);
		CardData guard = p2Forward(mw, "Guard", 7000);
		p2Holds(mw, might(), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker), "9000 breaks the 8000 attacker");
		assertTrue(mw.p2ForwardCards.contains(guard), "and survives it");
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Might so Guard can block Attacker and survive"));
	}

	@Test
	void theTrickIsAimedAtTheForwardThatCanBlock() throws Exception {
		// The stronger Forward is dull, so it cannot block; the buff picker's own order would hand it the
		// +2000 and leave the Guard to watch.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 8000);
		CardData resting = p2Forward(mw, "Resting", 7500);
		mw.p2ForwardStates.set(mw.p2ForwardCards.indexOf(resting), CardState.DULL);
		CardData guard = p2Forward(mw, "Guard", 7000);
		p2Holds(mw, might(), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertTrue(mw.p2ForwardCards.contains(guard));
		assertEquals(7500, mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(resting)), "the boost went to the Guard");
	}

	@Test
	void noTrickIsSpentOnABattleItWouldNotDecide() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 10000);
		p2Forward(mw, "Guard", 7000);
		CardData might = might();
		p2Holds(mw, might, 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP2Hand().contains(might), "9000 does not survive 10000");
		assertEquals(1, mw.gameState.getP2DamageZone().size());
	}

	@Test
	void anAbilityOnItsFieldSavesABlockerAnEvenBattleWouldBreak() throws Exception {
		// 7000 blocks 7000: chooseBlocker takes the trade. After the block the Drillmaster's +1000 makes
		// it a win.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		CardData guard = p2Forward(mw, "Guard", 7000);
		CardData drillmaster = makeTextCard("Drillmaster", "Fire", "Backup", 2, 0, null,
				"《Dull》: Choose 1 Forward you control. It gains +1000 power until the end of the turn.");
		placeP2Backup(mw, drillmaster);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.p2ForwardCards.contains(guard), "8000 survives 7000");
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Drillmaster's ability to save Guard"));
	}

	@Test
	void aBlockerThatCannotBeBrokenBlocksAndATrickFinishesTheAttacker() throws Exception {
		// The Wall survives any battle, which chooseBlocker (power alone) does not see; it blocks for
		// nothing, and after the block +2000 turns its 5000 into enough to break the 7000 attacker.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		CardData wall = makeForwardWithTraits("Wall", "Fire", 5000, EnumSet.of(CardData.Trait.CANNOT_BE_BROKEN));
		placeP2Forward(mw, wall);
		mw.p2ForwardPlayedOnTurn.set(0, 0);
		p2Holds(mw, might(), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameLogText().contains("[P2] Wall will block Attacker: it survives the battle"));
		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Might to break Attacker"));
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertTrue(mw.p2ForwardCards.contains(wall));
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
	}

	@Test
	void aBackAttackArrivalIsATrickToo() throws Exception {
		// A Back Attack Backup whose arrival is the +2000 — Kain 19-073C's shape with power instead.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 8000);
		CardData guard = p2Forward(mw, "Guard", 7000);
		CardData coach = dealt("Coach", "Fire", "Backup", 2, 0, "Back Attack[[br]]When Coach enters the field, choose 1 "
				+ "Forward. It gains +2000 power until the end of the turn.");
		p2Holds(mw, coach, 2);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(Arrays.asList(mw.p2BackupCards).contains(coach));
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertTrue(mw.p2ForwardCards.contains(guard));
	}

	// ---- Removal (decision 6) ---------------------------------------------------------------

	@Test
	void theCpuBreaksYourAttackerBeforeItDealsDamage() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		p2Holds(mw, bolt(), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
		assertTrue(mw.gameLogText().contains("[P2] Removal — Bolt breaks Attacker before it deals damage"));
	}

	@Test
	void theRemovalIsAimedAtTheAttackerNotABiggerForwardBesideIt() throws Exception {
		// The damage picker's own order (the strongest it breaks) would take the Big Forward.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		CardData big = makeForward("Big", "Water", 5, 8000);
		placeP1Forward(mw, big);
		p2Holds(mw, bolt(), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertTrue(mw.p1ForwardCards.contains(big));
	}

	@Test
	void theCpuKeepsItsRemovalWhenABlockAlreadyDealsWithTheAttacker() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		p2Forward(mw, "Guard", 9000);
		CardData bolt = bolt();
		p2Holds(mw, bolt, 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP2Hand().contains(bolt));
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker), "the Guard's block broke it");
	}

	@Test
	void theCpuKeepsRemovalThatWouldNotBreakTheAttacker() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 10000);
		CardData bolt = bolt();
		p2Holds(mw, bolt, 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP2Hand().contains(bolt), "9000 does not break 10000");
		assertEquals(1, mw.gameState.getP2DamageZone().size());
	}

	@Test
	void anAbilityOnItsFieldBreaksYourAttacker() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		placeP2Backup(mw, makeTextCard("Gunner", "Fire", "Backup", 2, 0, null,
				"《Dull》: Choose 1 Forward opponent controls. Deal it 8000 damage."));
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "paid with the Gunner's 《Dull》");
	}

	/**
	 * A Backup whose ability breaks a Forward only within its Job Class Zero Cadet count — 25-078H
	 * Seven's Sadistic Spikes, paid with 《Dull》 rather than her Special's discard — beside
	 * {@code otherCadets} more Cadets. She is one herself.
	 */
	private static CardData sevenWithCadets(MainWindow mw, int otherCadets) {
		CardData seven = makeTextCard("Seven", "Water", "Backup", 2, 0, "Class Zero Cadet",
				"《Dull》: Choose 1 Forward. If its cost is equal to or less than the number of Job Class "
				+ "Zero Cadet you control, break it.");
		placeP2Backup(mw, seven);
		for (int i = 0; i < otherCadets; i++)
			placeP2Backup(mw, makeJobCard("Cadet " + i, "Water", "Backup", "Class Zero Cadet"));
		return seven;
	}

	@Test
	void aCostGatedBreakTakesAnAttackerItsCountAdmits() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);   // cost 3
		sevenWithCadets(mw, 2);                      // three Cadets
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertEquals(CardState.DULL, mw.p2BackupStates[0], "paid with Seven's 《Dull》");
	}

	@Test
	void aCostGatedBreakIsKeptForAnAttackerOverItsCount() throws Exception {
		// One Cadet admits cost 1, and the attacker costs 3: the ability would be paid for and break
		// nothing, so the CPU keeps it and takes the damage.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		sevenWithCadets(mw, 0);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0], "Seven's ability was not spent");
		assertTrue(mw.p1ForwardCards.contains(attacker));
		assertEquals(1, mw.gameState.getP2DamageZone().size());
	}

	@Test
	void asYourTurnEndsACostGatedBreakTakesTheDearestForwardItsCountAdmits() throws Exception {
		// The dearest Forward, 5, is over the count of 3; the next one down is not.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		CardData cheap = makeForward("Cheap", "Water", 2, 5000);
		CardData mid = makeForward("Mid", "Water", 3, 7000);
		CardData dear = makeForward("Dear", "Water", 5, 8000);
		placeP1Forward(mw, cheap);
		placeP1Forward(mw, mid);
		placeP1Forward(mw, dear);
		sevenWithCadets(mw, 2);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertTrue(mw.gameState.getP1BreakZone().contains(mid), "the dearest one three Cadets admit");
		assertTrue(mw.p1ForwardCards.containsAll(List.of(cheap, dear)));
		// Decided on Mid, not aimed at Dear and redirected by the pick: the pick's own narrowing
		// would land the same break, but the decision is what has to know.
		assertTrue(mw.gameLogText().contains("[P2] Removal — Seven's ability breaks Mid before P2's turn"));
	}

	@Test
	void asYourTurnEndsTheCpuBreaksTheDearestForwardItCan() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		CardData cheap = makeForward("Cheap", "Water", 2, 5000);
		CardData dear = makeForward("Dear", "Water", 5, 8000);
		CardData tooBig = makeForward("Too Big", "Water", 7, 10000);
		placeP1Forward(mw, cheap);
		placeP1Forward(mw, dear);
		placeP1Forward(mw, tooBig);
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertTrue(mw.gameState.getP1BreakZone().contains(dear), "the dearest one 9000 breaks");
		assertTrue(mw.p1ForwardCards.containsAll(List.of(cheap, tooBig)));
		assertTrue(mw.gameLogText().contains("[P2] Removal — Bolt breaks Dear before P2's turn"));
	}

	@Test
	void noRemovalIsSpentOnAForwardThatCannotBeBroken() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		CardData wall = makeForwardWithTraits("Wall", "Water", 5000, EnumSet.of(CardData.Trait.CANNOT_BE_BROKEN));
		placeP1Forward(mw, wall);
		CardData bolt = bolt();
		p2Holds(mw, bolt, 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertTrue(mw.gameState.getP2Hand().contains(bolt));
		assertTrue(mw.p1ForwardCards.contains(wall));
	}

	// ---- Removal counting what 13-065R Rydia adds to it --------------------------------------

	private static CardData rydia() {
		return makeTextCard("Rydia", "Earth", "Backup", 6, 0, "Summoner",
				"《Dull》: Choose 1 Summon. If it deals damage to a Forward this turn, the damage increases by 1000 instead.");
	}

	/** P1's Forward of {@code power} attacks a CPU with {@code summon} in hand, Rydia, and {@code aides} Fire Backups. */
	private static MainWindow attackIntoRydia(int power, CardData summon, int aides) throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, power);
		placeP2Backup(mw, rydia());
		p2Holds(mw, summon, aides);
		mw.opponent = new ScriptedCpu(mw);
		p1AttacksWith(mw);
		return mw;
	}

	@Test
	void theCpuCountsRydiaWhenItBreaksYourAttacker() throws Exception {
		MainWindow mw = attackIntoRydia(10000, bolt(), 1);
		assertEquals(List.of(), mw.p1ForwardCards, "9000, and 1000 from Rydia");
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
		assertEquals(CardState.DULL, mw.p2BackupStates[0]);
	}

	@Test
	void theCpuKeepsASummonEvenRydiaLeavesShort() throws Exception {
		CardData bolt = bolt();
		MainWindow mw = attackIntoRydia(11000, bolt, 1);
		assertTrue(mw.gameState.getP2Hand().contains(bolt));
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
	}

	@Test
	void rydiaIsNotSpentOnASummonThatBreaksWithoutHer() throws Exception {
		MainWindow mw = attackIntoRydia(9000, bolt(), 1);
		assertEquals(List.of(), mw.p1ForwardCards);
		assertEquals(CardState.ACTIVE, mw.p2BackupStates[0]);
	}

	@Test
	void rydiaDoesNotPayForTheSummonSheHasToAddTo() throws Exception {
		// Two CP: one Aide and Rydia could pay it, and would leave 9000 against 10000.
		for (int aides : new int[] {1, 2}) {
			CardData bolt = makeSummon("Bolt", "Fire", 2, "Choose 1 Forward opponent controls. Deal it 9000 damage.");
			MainWindow mw = attackIntoRydia(10000, bolt, aides);
			assertEquals(aides == 1, mw.gameState.getP2Hand().contains(bolt));
			assertEquals(aides == 1 ? 1 : 0, mw.p1ForwardCards.size());
		}
	}

	@Test
	void asYourTurnEndsTheCpuBreaksTheDearestForwardRydiaLetsIt() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		CardData mid = makeForward("Mid", "Water", 3, 9000), dear = makeForward("Dear", "Water", 5, 10000);
		placeP1Forward(mw, mid);
		placeP1Forward(mw, dear);
		placeP2Backup(mw, rydia());
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertEquals(List.of(mid), mw.p1ForwardCards);
		assertTrue(mw.gameState.getP1BreakZone().contains(dear));
	}

	@Test
	void theCpuCountsRydiaWhenItAnswersYourBuff() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData brute = makeForward("Brute", "Water", 3, 10000);
		placeP1Forward(mw, brute);
		placeP2Backup(mw, rydia());
		p2Holds(mw, bolt(), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, makeSummon("Pump", "Water", 1, "Choose 1 Forward. It gains +3000 power until the end of the turn."),
				new ForwardTarget(true, mw.p1ForwardCards.indexOf(brute), ForwardTarget.CardZone.FORWARD));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.gameState.getP1BreakZone().contains(brute));
	}

	@Test
	void theCpuCountsRydiaForASummonItWasLent() throws Exception {
		CardData bolt = bolt();
		MainWindow mw = lentAt(GameState.GamePhase.ATTACK, bolt);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 10000);
		placeP2Backup(mw, rydia());
		mw.opponent = new ScriptedCpu(mw);
		p1AttacksWith(mw);
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
	}

	/** Whether the CPU puts Jack in against an arrival of {@code power}, holding {@code summon}, with Rydia and an Aide beside him. */
	private static boolean jackPaysBesideRydia(int power, CardData summon) {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		mw.opponent = new ScriptedCpu(mw);
		placeP2Backup(mw, rydia());
		mw.gameState.getIdentity().put(summon, false);
		mw.gameState.getP2Hand().add(summon);
		arrivalUnderJack(mw, power, 1);
		return jackPaid(mw);
	}

	@Test
	void aFollowUpToJacksDamageCountsRydia() {
		assertTrue(jackPaysBesideRydia(14000, spark()), "9000, then 4000 and Rydia's 1000");
		assertFalse(jackPaysBesideRydia(15000, spark()));
	}

	@Test
	void jackIsKeptWhereASummonAndRydiaAreEnough() {
		assertFalse(jackPaysBesideRydia(10000, bolt()), "the Bolt's 9000 and Rydia's 1000 break it without him");
	}

	// ---- Stack responses (decision 7) --------------------------------------------------------

	/** P1 casts {@code summon} with its targets already chosen; returns once the CPU has had its say. */
	private static void p1CastsAt(MainWindow mw, CardData summon, ForwardTarget... targets) throws Exception {
		onEdt(() -> {
			mw.gameState.getIdentity().put(summon, true);
			mw.pushSummonOnStack(summon, true, 0, 0, false, List.of(targets), true);
			mw.showStackWindow();
		});
	}

	private static CardData p1Bolt() {
		return makeSummon("Thunder", "Lightning", 2, "Choose 1 Forward opponent controls. Deal it 9000 damage.");
	}

	private static ForwardTarget p2Slot(MainWindow mw, CardData card) {
		return new ForwardTarget(false, mw.p2ForwardCards.indexOf(card), ForwardTarget.CardZone.FORWARD);
	}

	@Test
	void theCpuCancelsYourSummonThatWouldBreakItsForward() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2Forward(mw, "Guard", 7000);
		// 2-080C Carbuncle's wording.
		CardData counter = makeSummon("Counter", "Fire", 1,
				"Choose 1 Summon targeting a Character you control. Cancel its effect.");
		p2Holds(mw, counter, 1);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, p1Bolt(), p2Slot(mw, guard));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.p2ForwardCards.contains(guard));
		assertEquals(0, (int) mw.p2ForwardDamage.get(mw.p2ForwardCards.indexOf(guard)), "Thunder was cancelled");
		assertTrue(mw.gameState.getP2BreakZone().contains(counter));
		assertTrue(mw.gameLogText().contains("[P2] Answers Thunder — cancel with Counter"));
	}

	@Test
	void theCpuCancelsYourSummonWithAnAbilityOnItsField() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2Forward(mw, "Guard", 7000);
		// 1-053C Summoner's wording, without the Ice CP.
		CardData summoner = dealt("Summoner", "Ice", "Backup", 2, 0,
				"Put Summoner into the Break Zone: Choose 1 Summon. Cancel its effect.");
		placeP2Backup(mw, summoner);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, p1Bolt(), p2Slot(mw, guard));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.p2ForwardCards.contains(guard), "Thunder was cancelled");
		assertTrue(mw.gameState.getP2BreakZone().contains(summoner));
	}

	/**
	 * Whether the CPU answers 1-004C Ifrit, aimed at its 4000-power Forward of cost {@code cost}, with 1-053C Summoner
	 * and the Ice Backup beside it, and {@code others} more Backups in the row.
	 */
	private static boolean summonerAnswersIfrit(int cost, int others) throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = makeForward("Guard", "Fire", cost, 4000);
		placeP2Forward(mw, guard);
		CardData summoner = dealt("Summoner", "Ice", "Backup", 3, 0,
				"《Ice》, put Summoner into the Break Zone: Choose 1 Summon. Cancel its effect.");
		placeP2Backup(mw, summoner);
		placeP2Backup(mw, makeBackup("Icicle", "Ice", 2));
		for (int i = 0; i < others; i++) placeP2Backup(mw, makeBackup("Aide " + i, "Water", 2));
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, dealt("Ifrit", "Fire", "Summon", 1, 0, "[[ex]]EX BURST[[/]] Choose 1 Forward. Deal it 4000 damage."),
				p2Slot(mw, guard));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		boolean answered = mw.gameState.getP2BreakZone().contains(summoner);
		assertEquals(answered, mw.p2ForwardCards.contains(guard), "the Forward is saved by the cancel alone");
		return answered;
	}

	@Test
	void summonerSavesAForwardThatCostsAsMuchAsSheDoes() throws Exception {
		assertTrue(summonerAnswersIfrit(4, 0));
		assertTrue(summonerAnswersIfrit(3, 0), "an even trade");
		assertFalse(summonerAnswersIfrit(2, 0), "she is worth more than it");
	}

	@Test
	void summonerCountsForLessInAFullRow() throws Exception {
		assertTrue(summonerAnswersIfrit(2, 3));
		assertFalse(summonerAnswersIfrit(1, 3));
	}

	@Test
	void theCpuLetsAnEntryThatTakesNothingOfItsOwnResolve() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData top = makeForward("Top", "Water", 1, 1000);
		mw.gameState.getIdentity().put(top, true);
		mw.gameState.getP1MainDeck().add(top);
		CardData counter = makeSummon("Counter", "Fire", 1,
				"Choose 1 Summon targeting a Character you control. Cancel its effect.");
		p2Holds(mw, counter, 1);
		mw.opponent = new ScriptedCpu(mw);

		p1Casts(mw, makeSummon("Insight", "Water", 1, "Draw 1 card."));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.gameState.getP2Hand().contains(counter));
		assertTrue(mw.gameState.getP1Hand().contains(top));
	}

	@Test
	void theCpuShieldsItsForwardFromYourDamage() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2Forward(mw, "Guard", 7000);
		p2Holds(mw, makeSummon("Veil", "Fire", 1,
				"Choose 1 Forward. During this turn, the next damage dealt to it becomes 0 instead."), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, p1Bolt(), p2Slot(mw, guard));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.p2ForwardCards.contains(guard), "the 9000 became 0");
		assertTrue(mw.gameLogText().contains("[P2] Answers Thunder — shields Guard with Veil"));
	}

	@Test
	void aShieldAgainstDamageIsNotSpentOnABreak() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2Forward(mw, "Guard", 7000);
		CardData veil = makeSummon("Veil", "Fire", 1,
				"Choose 1 Forward. During this turn, the next damage dealt to it becomes 0 instead.");
		p2Holds(mw, veil, 1);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, makeSummon("Doom", "Dark", 3, "Choose 1 Forward opponent controls. Break it."), p2Slot(mw, guard));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.gameState.getP2Hand().contains(veil), "it stops damage, not a break");
		assertTrue(mw.gameState.getP2BreakZone().contains(guard));
	}

	@Test
	void theCpuBreaksTheForwardYourBuffIsAimedAt() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData brute = makeForward("Brute", "Water", 3, 6000);
		placeP1Forward(mw, brute);
		p2Holds(mw, bolt(), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, makeSummon("Pump", "Water", 1, "Choose 1 Forward. It gains +3000 power until the end of the turn."),
				new ForwardTarget(true, mw.p1ForwardCards.indexOf(brute), ForwardTarget.CardZone.FORWARD));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.gameState.getP1BreakZone().contains(brute));
		assertTrue(mw.gameLogText().contains("[P2] Answers Pump — Bolt breaks Brute before the buff lands"));
	}

	@Test
	void aBackAttackArrivalThatCancelsAnswersYourSummon() throws Exception {
		// The arrival's trigger is pushed while the response is being built, when the Stack window is
		// held back — the window must still open for it afterwards.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2Forward(mw, "Guard", 7000);
		CardData seven = dealt("Seven", "Fire", "Backup", 2, 0, "Back Attack[[br]]When Seven enters the field, choose "
				+ "1 Summon. Cancel its effect.");
		p2Holds(mw, seven, 2);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, p1Bolt(), p2Slot(mw, guard));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(Arrays.asList(mw.p2BackupCards).contains(seven));
		assertTrue(mw.p2ForwardCards.contains(guard), "Thunder was cancelled");
	}

	// ---- A last use of a card your entry is about to take (decision 7f) ----------------------

	/** 30-126S Cid Garlond: a 5000-power Forward that gives itself up for +3000 power. */
	private static CardData cidGarlond() {
		return dealt("Cid Garlond", "Lightning", "Forward", 3, 5000, "Put Cid Garlond into the Break Zone: Choose 1 Forward. "
				+ "It gains +3000 power until the end of the turn.");
	}

	/** 3-018C Vivi's damage, as a Summon: {@code damage} to one Forward. */
	private static CardData fireball(int damage) {
		return makeSummon("Fireball", "Fire", 2, "Choose 1 Forward opponent controls. Deal it " + damage + " damage.");
	}

	/** Lets P1's {@code summon}, aimed at {@code target}, resolve with the CPU's answers to it. */
	private static void answered(MainWindow mw, CardData summon, CardData target) throws Exception {
		mw.opponent = new ScriptedCpu(mw);
		p1CastsAt(mw, summon, mw.findFieldSlot(target, false));
		playOut(mw, () -> mw.gameState.getStack().isEmpty() && mw.isBoardSettled(), "the Stack to empty");
	}

	private static int p2Power(MainWindow mw, CardData forward) {
		return mw.effectiveP2ForwardPower(mw.p2ForwardCards.indexOf(forward));
	}

	@Test
	void aForwardYourDamageWouldBreakGivesItsPowerToAnotherFirst() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData cid = cidGarlond();
		placeP2Forward(mw, cid);
		CardData ally = p2Forward(mw, "Ally", 7000);
		placeP1Forward(mw, makeForward("Brute", "Water", 5, 9000));

		answered(mw, fireball(5000), cid);

		assertTrue(mw.gameState.getP2BreakZone().contains(cid));
		assertEquals(10000, p2Power(mw, ally), mw.gameLogText());
		assertTrue(mw.gameLogText().contains("[P2] Answers Fireball — uses Cid Garlond's ability"), mw.gameLogText());
		assertFalse(mw.gameLogText().contains("Cid Garlond takes"), "Fireball had nothing left to hit");
	}

	@Test
	void aBreakIsAnsweredTheSameWay() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData cid = cidGarlond();
		placeP2Forward(mw, cid);
		CardData ally = p2Forward(mw, "Ally", 7000);

		answered(mw, makeSummon("Doom", "Dark", 3, "Choose 1 Forward opponent controls. Break it."), cid);

		assertEquals(10000, p2Power(mw, ally), mw.gameLogText());
	}

	@Test
	void aForwardThatSurvivesYourDamageIsNotGivenUp() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData cid = cidGarlond();
		placeP2Forward(mw, cid);
		CardData ally = p2Forward(mw, "Ally", 7000);

		answered(mw, fireball(4000), cid);

		assertTrue(mw.p2ForwardCards.contains(cid));
		assertEquals(7000, p2Power(mw, ally));
	}

	@Test
	void aLastUseIsNotMadeForYourForward() throws Exception {
		// Cid is the CPU's only Forward: once he is gone, the only one to choose is P1's.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData cid = cidGarlond();
		placeP2Forward(mw, cid);
		CardData brute = makeForward("Brute", "Water", 5, 9000);
		placeP1Forward(mw, brute);

		answered(mw, fireball(5000), cid);

		assertTrue(mw.gameState.getP2BreakZone().contains(cid));
		assertEquals(9000, mw.effectiveP1ForwardPower(mw.p1ForwardCards.indexOf(brute)));
		assertFalse(mw.gameLogText().contains("[P2] Answers"), mw.gameLogText());
	}

	@Test
	void aForwardThatCanBeSavedIsSavedRatherThanGivenUp() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData cid = cidGarlond();
		placeP2Forward(mw, cid);
		p2Forward(mw, "Ally", 7000);
		p2Holds(mw, makeSummon("Veil", "Fire", 1,
				"Choose 1 Forward. During this turn, the next damage dealt to it becomes 0 instead."), 1);

		answered(mw, fireball(5000), cid);

		assertTrue(mw.p2ForwardCards.contains(cid), mw.gameLogText());
	}

	@Test
	void aForwardShieldedAlreadyIsNotShieldedAgain() throws Exception {
		// The CPU is asked again as the Stack comes back round to Fireball, the first Veil resolved.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2Forward(mw, "Guard", 5000);
		String veil = "Choose 1 Forward. During this turn, the next damage dealt to it becomes 0 instead.";
		p2Holds(mw, makeSummon("Veil", "Fire", 1, veil), 1);
		p2Holds(mw, makeSummon("Spare", "Fire", 1, veil), 1);

		answered(mw, fireball(5000), guard);

		assertTrue(mw.p2ForwardCards.contains(guard));
		assertEquals(1, mw.gameState.getP2Hand().size(), mw.gameLogText());
	}

	@Test
	void aBreakThatHangsOnAConditionTakesNothingForCertain() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData cid = cidGarlond();
		placeP2Forward(mw, cid);
		p2Forward(mw, "Ally", 7000);

		// 27-031H Moomba's wording.
		answered(mw, makeSummon("Verdict", "Fire", 2, "Choose 1 Forward opponent controls. If it is dull or has received damage, break it."), cid);

		assertTrue(mw.p2ForwardCards.contains(cid), mw.gameLogText());
	}

	@Test
	void theLastUseGoesToTheForwardItTurnsABattleFor() throws Exception {
		// Against a 9000: the 10000 beats it as it is, the 2000 loses to it either way.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData cid = cidGarlond();
		placeP2Forward(mw, cid);
		CardData strong = p2Forward(mw, "Strong", 10000);
		CardData middle = p2Forward(mw, "Middle", 7000);
		CardData weak = p2Forward(mw, "Weak", 2000);
		placeP1Forward(mw, makeForward("Brute", "Water", 5, 9000));

		answered(mw, fireball(5000), cid);

		assertEquals(List.of(10000, 10000, 2000), List.of(p2Power(mw, strong), p2Power(mw, middle), p2Power(mw, weak)), mw.gameLogText());
	}

	@Test
	void aSweepThatTakesBothIsAnsweredWithOneToSaveTheOther() throws Exception {
		// Cheaper than Cid, so not worth him — but the sweep takes him too.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData cid = cidGarlond();
		placeP2Forward(mw, cid);
		CardData ally = makeForward("Ally", "Fire", 1, 4000);
		placeP2Forward(mw, ally);
		mw.opponent = new ScriptedCpu(mw);

		p1Casts(mw, makeSummon("Meteor", "Fire", 5, "Deal 5000 damage to all the Forwards opponent controls."));
		playOut(mw, () -> mw.gameState.getStack().isEmpty() && mw.isBoardSettled(), "the Stack to empty");

		assertTrue(mw.p2ForwardCards.contains(ally), mw.gameLogText());
		assertTrue(mw.gameState.getP2BreakZone().contains(cid));
	}

	@Test
	void aBackupYouBreakDrawsItsCardsFirst() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData scholar = dealt("Scholar", "Water", "Backup", 2, 0, "《Dull》, put Scholar into the Break Zone: Draw 1 card.");
		placeP2Backup(mw, scholar);
		int held = mw.gameState.getP2Hand().size();

		answered(mw, makeSummon("Quake", "Earth", 2, "Choose 1 Backup opponent controls. Break it."), scholar);

		assertEquals(held + 1, mw.gameState.getP2Hand().size(), mw.gameLogText());
		assertTrue(mw.gameState.getP2BreakZone().contains(scholar));
	}

	@Test
	void aForwardYouBreakTakesOneOfYoursWithIt() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		// 13-001R Irvine's wording.
		CardData irvine = dealt("Irvine", "Fire", "Forward", 2, 5000, "Put Irvine into the Break Zone: Choose 1 Forward. Deal it 5000 damage.");
		placeP2Forward(mw, irvine);
		CardData ally = p2Forward(mw, "Ally", 4000);
		CardData small = makeForward("Small", "Water", 1, 5000);
		placeP1Forward(mw, makeForward("Brute", "Water", 5, 9000));
		placeP1Forward(mw, small);

		answered(mw, fireball(5000), irvine);

		assertTrue(mw.gameState.getP1BreakZone().contains(small), mw.gameLogText());
		assertTrue(mw.p2ForwardCards.contains(ally));
	}

	@Test
	void aForwardYouBreakUsesItsDullFirst() throws Exception {
		record Row(String why, String ability, int damage, boolean ally, boolean used) {}
		for (Row row : List.of(
				new Row("it is lost (21-056R)", "《Dull》: Choose 1 Forward. Deal it 4000 damage.", 5000, false, true),
				new Row("it survives", "《Dull》: Choose 1 Forward. Deal it 4000 damage.", 4000, false, false),
				new Row("another Forward gets the power (24-067R)", "《Dull》: Choose 1 Forward. It gains +2000 power until the end of the turn.", 8000, true, true),
				new Row("only it and P1's would", "《Dull》: Choose 1 Forward. It gains +2000 power until the end of the turn.", 8000, false, false),
				new Row("it costs a card", "《Dull》, discard 1 card: Choose 1 Forward. Deal it 4000 damage.", 5000, false, false))) {
			MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
			CardData guard = dealt("Guard", "Ice", "Forward", 3, 5000, row.ability());
			placeP2Forward(mw, guard);
			mw.p2ForwardPlayedOnTurn.set(0, 0);
			CardData ally = row.ally() ? p2Forward(mw, "Ally", 7000) : null;
			placeP1Forward(mw, makeForward("Brute", "Water", 5, 9000));
			p2Holds(mw, makeForward("Card", "Fire", 1, 1000), 0);

			answered(mw, fireball(row.damage()), guard);

			String what = row.why() + "\n" + mw.gameLogText();
			assertEquals(row.used(), mw.gameLogText().contains("[P2] Answers Fireball — uses Guard's ability"), what);
			assertEquals(row.damage() < 5000, mw.p2ForwardCards.contains(guard), what);
			assertEquals(row.used() && !row.ally() ? 4000 : 0, mw.p1ForwardDamage.get(0), what);
			if (row.ally()) assertEquals(9000, p2Power(mw, ally), what);
			assertEquals(1, mw.gameState.getP2Hand().size(), what);
		}
	}

	@Test
	void aForwardYouBreakUsesItsDullBeforeItGivesItselfUp() throws Exception {
		// The two together break the Brute, as neither does alone.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData vivi = dealt("Vivi", "Fire", "Forward", 2, 5000, "《Dull》: Choose 1 Forward. Deal it 4000 damage.[[br]]"
				+ "Put Vivi into the Break Zone: Choose 1 Forward. Deal it 5000 damage.");
		placeP2Forward(mw, vivi);
		mw.p2ForwardPlayedOnTurn.set(0, 0);
		CardData brute = makeForward("Brute", "Water", 5, 9000);
		placeP1Forward(mw, brute);

		answered(mw, fireball(5000), vivi);

		assertTrue(mw.gameState.getP1BreakZone().contains(brute), mw.gameLogText());
		assertTrue(mw.gameState.getP2BreakZone().contains(vivi));
		assertFalse(mw.gameLogText().contains("Vivi takes"), "Fireball had nothing left to hit");
	}

	@Test
	void aBackupYouBreakBarsAnAttackFirst() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		// 2-033C Black Mage's wording.
		CardData mage = dealt("Black Mage", "Ice", "Backup", 3, 0, "Put Black Mage into the Break Zone: No Forward of cost 3 or less can attack this turn.");
		placeP2Backup(mw, mage);
		CardData attacker = p1Attacker(mw, 7000);
		assertTrue(mw.p1CouldAttackWith(mw.findFieldSlot(attacker, true)));

		answered(mw, makeSummon("Quake", "Earth", 2, "Choose 1 Backup opponent controls. Break it."), mage);

		assertFalse(mw.p1CouldAttackWith(mw.findFieldSlot(attacker, true)), mw.gameLogText());
	}

	@Test
	void aLastUseThatAimsAtYourForwardLeavesTheCpuADeck() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		// 27-078R Kylma. Of a deck of 12 the CPU keeps 8: enough to break the Forward of cost 2, not the one of cost 5.
		CardData kylma = dealt("Kylma", "Lightning", "Backup", 3, 0, "《Dull》, put Kylma into the Break Zone: Choose 1 Forward. Break it. "
				+ "Remove the top 2 cards of your deck from the game for each CP required to cast the chosen Forward.");
		placeP2Backup(mw, kylma);
		for (int i = 0; i < 7; i++) {
			CardData filler = makeForward("More " + i, "Ice", 1, 1000);
			mw.gameState.getIdentity().put(filler, false);
			mw.gameState.getP2MainDeck().add(filler);
		}
		CardData brute = makeForward("Brute", "Water", 5, 9000), small = makeForward("Small", "Water", 2, 4000);
		placeP1Forward(mw, brute);
		placeP1Forward(mw, small);

		answered(mw, makeSummon("Quake", "Earth", 2, "Choose 1 Backup opponent controls. Break it."), kylma);

		assertTrue(mw.gameState.getP1BreakZone().contains(small), mw.gameLogText());
		assertEquals(8, mw.gameState.getP2MainDeck().size());
	}

	@Test
	void aLastUseIsNotPaidForWithACardFromHand() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData squire = dealt("Squire", "Fire", "Forward", 2, 3000, "《Fire》《Fire》, put Squire into the Break Zone: Choose 1 Forward. "
				+ "It gains +1000 power until the end of the turn.");
		placeP2Forward(mw, squire);
		p2Forward(mw, "Ally", 7000);
		CardData kept = makeForward("Kept", "Fire", 9, 9000);
		p2Holds(mw, kept, 0);

		answered(mw, fireball(5000), squire);

		assertTrue(mw.gameState.getP2Hand().contains(kept), mw.gameLogText());
	}

	// ---- Sacrifice for damage, counting a follow-up (cpu-decisions.md YM 16) ------------------

	private static final String JACK_28_010R = "When a Forward enters your opponent's field other than from their hand, "
			+ "you may put Jack Garland into the Break Zone. When you do so, deal that Forward 9000 damage.";

	/** A Fire Summon, cost 1, dealing 4000 to an opposing Forward — a follow-up. */
	private static CardData spark() {
		return makeSummon("Spark", "Fire", 1, "Choose 1 Forward opponent controls. Deal it 4000 damage.");
	}

	/** A CPU Jack Garland (a Fire Backup) and {@code aides} more Fire Backups; P1's Forward of {@code power} then arrives other than from hand. */
	private static CardData arrivalUnderJack(MainWindow mw, int power, int aides) {
		placeP2Backup(mw, makeTextCard("Jack Garland", "Fire", "Backup", 4, 0, null, JACK_28_010R));
		for (int i = 0; i < aides; i++) placeP2Backup(mw, makeBackup("Aide " + i, "Fire", 1));
		CardData arrival = makeForward("Arrival", "Water", 5, power);
		mw.lastCardWasCast = false;
		placeP1Forward(mw, arrival);
		while (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();
		return arrival;
	}

	private static boolean jackPaid(MainWindow mw) {
		return mw.gameState.getP2BreakZone().stream().anyMatch(c -> c.name().equals("Jack Garland"));
	}

	@Test
	void jackPaysForDamageThatBreaksTheArrivalByItself() {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		mw.opponent = new ScriptedCpu(mw);
		CardData arrival = arrivalUnderJack(mw, 9000, 0);
		assertTrue(jackPaid(mw));
		assertTrue(mw.gameState.getP1BreakZone().contains(arrival));
	}

	@Test
	void jackKeepsHimselfWhenHisDamageBreaksNothingAndNothingFollowsUp() {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		mw.opponent = new ScriptedCpu(mw);
		CardData arrival = arrivalUnderJack(mw, 12000, 0);
		assertFalse(jackPaid(mw));
		assertTrue(mw.p1ForwardCards.contains(arrival));
		assertTrue(mw.gameLogText().contains("[CPU] declines (its damage would break nothing, and nothing it can "
				+ "still play this turn would finish the Forward)"));
	}

	@Test
	void jackPaysWhenAFollowUpWouldFinishTheArrivalAndItDoesAsYourTurnEnds() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;
		CardData spark = spark();
		mw.gameState.getIdentity().put(spark, false);
		mw.gameState.getP2Hand().add(spark);
		CardData arrival = arrivalUnderJack(mw, 12000, 1);

		assertTrue(jackPaid(mw), "9000 now, and Spark's 4000 finishes the 3000 left");
		assertEquals(9000, (int) mw.p1ForwardDamage.get(mw.p1ForwardCards.indexOf(arrival)));

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertTrue(mw.gameState.getP1BreakZone().contains(arrival), "the follow-up landed as P1's turn ended");
	}

	@Test
	void aFollowUpJackHimselfWouldHaveToPayForIsNoFollowUp() {
		// The only Fire CP for Spark is Jack's, and Jack is what the offer puts into the Break Zone.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		mw.opponent = new ScriptedCpu(mw);
		CardData spark = spark();
		mw.gameState.getIdentity().put(spark, false);
		mw.gameState.getP2Hand().add(spark);
		arrivalUnderJack(mw, 12000, 0);
		assertFalse(jackPaid(mw));
	}

	@Test
	void noFollowUpIsCountedWithNoWindowLeftThisTurn() {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.END);
		mw.opponent = new ScriptedCpu(mw);
		CardData spark = spark();
		mw.gameState.getIdentity().put(spark, false);
		mw.gameState.getP2Hand().add(spark);
		arrivalUnderJack(mw, 12000, 1);
		assertFalse(jackPaid(mw), "the damage would be gone before the CPU could follow it up");
	}

	@Test
	void vincentPutsABackupInForDamageAFollowUpWouldFinish() {
		// 23-119R Vincent's shape on the CPU's own turn: 9000 into a 10000 Forward breaks nothing, but a
		// 2000 Summon in hand finishes it in the Main Phase still under way.
		MainWindow mw = p2sMainPhaseWith(2);
		CardData theirs = makeForward("Theirs", "Water", 6, 10000);
		placeP1Forward(mw, theirs);
		CardData nudge = makeSummon("Nudge", "Fire", 1, "Choose 1 Forward opponent controls. Deal it 2000 damage.");
		p2Draws(mw, nudge);
		mw.opponent = new ScriptedCpu(mw);
		placeP2Forward(mw, makeTextCard("Vincent", "Fire", "Forward", 5, 8000, null, "When Vincent enters the field, "
				+ "you may put 1 Fire Backup you control into the Break Zone. When you do so, choose 1 Forward opponent "
				+ "controls. Deal it 9000 damage."));
		while (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();

		assertEquals(9000, (int) mw.p1ForwardDamage.get(mw.p1ForwardCards.indexOf(theirs)));
		assertEquals(1, mw.gameState.getP2BreakZone().size(), "a Fire Backup paid for it");
	}

	// ---- Combat tricks on the CPU's own attacks (cpu-decisions.md OA) ------------------------

	/** P2's own Attack Phase, against the real CPU. */
	private static MainWindow p2sAttackPhase() {
		MainWindow mw = new MainWindow();
		mw.p2AutoPassMs = 1;
		mw.gameState.startFirstTurn(GameState.Player.P2);
		while (mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK) mw.gameState.advancePhase();
		mw.opponent = new ScriptedCpu(mw);
		return mw;
	}

	/** P1's active Forward {@code name}. */
	private static CardData p1Blocker(MainWindow mw, String name, int power) {
		CardData f = makeForward(name, "Water", 3, power);
		placeP1Forward(mw, f);
		return f;
	}

	/** P2's {@code attacker} attacks, P1 blocks it with {@code blocker}, and the battle is fought; returns once it is over. */
	private static void p1BlocksTheCpusAttack(MainWindow mw, CardData attacker, CardData blocker) throws Exception {
		boolean[] over = { false };
		onEdt(() -> {
			int idx = mw.p2ForwardCards.indexOf(attacker);
			mw.p2ForwardStates.set(idx, CardState.DULL);
			mw.initP1BlockDeclaration(attacker, idx, () -> over[0] = true);
		});
		playOut(mw, () -> mw.pendingP2Attacker != null, "P1 to be asked for a blocker");
		onEdt(() -> {
			mw.p1BlockerSelection = mw.p1ForwardCards.indexOf(blocker);
			mw.handleP1BlockAction();
		});
		playOut(mw, () -> over[0], "the battle to end");
	}

	@Test
	void theCpuSavesItsAttackerFromYourBlocker() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 7000);
		CardData blocker = p1Blocker(mw, "Blocker", 8000);
		p2Holds(mw, might(), 1);

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Might to save Striker"));
		assertTrue(mw.p2ForwardCards.contains(striker), "9000 survives 8000");
		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
	}

	@Test
	void theCpuUsesAnAbilityThatChoosesTheForwardBlockingItsAttacker() throws Exception {
		// 1-112R Delita, whose choice exists only once he is blocked.
		MainWindow mw = p2sAttackPhase();
		CardData delita = p2TextForward(mw, "Delita", 7000, "《0》: Choose 1 Forward blocking Delita. Break it.");
		CardData bystander = p1Blocker(mw, "Bystander", 9000);
		CardData blocker = p1Blocker(mw, "Blocker", 9000);

		p1BlocksTheCpusAttack(mw, delita, blocker);

		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Delita's ability to save Delita"));
		assertTrue(mw.p2ForwardCards.contains(delita));
		assertEquals(List.of(bystander), mw.p1ForwardCards, "the Forward blocking him, not the one beside it");
	}

	@Test
	void yourBlockerStaysOrangeFromTheBlockUntilTheBattleIsOver() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 7000);
		CardData blocker = p1Blocker(mw, "Blocker", 9000);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		Object[] duringBlockStep = new Object[1];
		mw.opponent = cpu.playing(PriorityWindow.BLOCK_DECLARED, () -> {
			duringBlockStep[0] = mw.combatGlowFor(blocker, true);
			return false;
		});

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertEquals(CardAnimation.GLOW_BLOCKING, duringBlockStep[0],
				"still orange after the block is declared and P1's selection is cleared");
		assertTrue(mw.p1ForwardCards.contains(blocker), "it survived the battle");
		assertNull(mw.combatGlowFor(blocker, true), "and once damage is dealt the orange has come off");
	}

	@Test
	void theCpuBreaksABlockerItsAttackerWouldOnlyBounceOff() throws Exception {
		// The Wall cannot be broken, so the battle leaves both standing; +2000 makes its 5000 enough.
		MainWindow mw = p2sAttackPhase();
		CardData wall = makeForwardWithTraits("Wall", "Fire", 5000, EnumSet.of(CardData.Trait.CANNOT_BE_BROKEN));
		placeP2Forward(mw, wall);
		mw.p2ForwardPlayedOnTurn.set(0, 0);
		CardData blocker = p1Blocker(mw, "Blocker", 7000);
		p2Holds(mw, might(), 1);

		p1BlocksTheCpusAttack(mw, wall, blocker);

		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Might to break Blocker"));
		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
	}

	@Test
	void theCpuWeakensYourBlockerSoItsAttackerWins() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 7000);
		CardData blocker = p1Blocker(mw, "Blocker", 9000);
		p2Holds(mw, makeSummon("Sap", "Fire", 1,
				"Choose 1 Forward opponent controls. It loses 3000 power until the end of the turn."), 1);

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Sap to save Striker"));
		assertTrue(mw.p2ForwardCards.contains(striker), "7000 against the 6000 left");
		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
	}

	@Test
	void damageTheBattleFinishesBreaksABlockerTheAttackerAloneCouldNot() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData wall = makeForwardWithTraits("Wall", "Fire", 5000, EnumSet.of(CardData.Trait.CANNOT_BE_BROKEN));
		placeP2Forward(mw, wall);
		mw.p2ForwardPlayedOnTurn.set(0, 0);
		CardData blocker = p1Blocker(mw, "Blocker", 7000);
		p2Holds(mw, makeSummon("Spark", "Fire", 1, "Choose 1 Forward opponent controls. Deal it 3000 damage."), 1);

		p1BlocksTheCpusAttack(mw, wall, blocker);

		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Spark to break Blocker"), "3000 and then 5000");
		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
	}

	@Test
	void noTrickIsSpentWhenItsAttackerAlreadyWins() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 9000);
		CardData blocker = p1Blocker(mw, "Blocker", 7000);
		CardData might = might();
		p2Holds(mw, might, 1);

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertTrue(mw.gameState.getP2Hand().contains(might));
		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
	}

	@Test
	void noTrickIsSpentOnABattleItCannotTurn() throws Exception {
		// +2000 makes 7000 into 9000, which still breaks against 10000 and does not break it.
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 7000);
		CardData blocker = p1Blocker(mw, "Blocker", 10000);
		CardData might = might();
		p2Holds(mw, might, 1);

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertTrue(mw.gameState.getP2Hand().contains(might));
		assertTrue(mw.gameState.getP2BreakZone().contains(striker));
	}

	@Test
	void theCpuAnswersYourBoostToYourBlockerWithOneOfItsOwn() throws Exception {
		// 8000 beats the 7000 blocker; P1's +3000 would turn that round. The CPU's +3000 resolves first
		// and leaves 11000 against 10000.
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 8000);
		CardData blocker = p1Blocker(mw, "Blocker", 7000);
		p2Holds(mw, makeSummon("Surge", "Fire", 1, "Choose 1 Forward. It gains +3000 power until the end of the turn."), 1);
		int si = mw.p2ForwardCards.indexOf(striker), bi = mw.p1ForwardCards.indexOf(blocker);
		mw.p2ForwardStates.set(si, CardState.DULL);
		mw.attackSubStep = 2;
		mw.p2DeclaredAttackers.add(striker);
		mw.p1DeclaredBlocker = blocker;
		mw.p1BlockingIdx = bi;
		mw.p1BlockedByAttacker = striker;

		p1CastsAt(mw, makeSummon("Pump", "Water", 1, "Choose 1 Forward. It gains +3000 power until the end of the turn."),
				new ForwardTarget(true, bi, ForwardTarget.CardZone.FORWARD));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.gameLogText().contains("[P2] Answers Pump — Surge to keep Striker alive"));
		assertEquals(11000, mw.effectiveP2ForwardPower(si));
		assertEquals(10000, mw.effectiveP1ForwardPower(bi));
	}

	@Test
	void noAnswerToABoostThatDoesNotTurnTheBattle() throws Exception {
		// 10000 against 7000: P1's +2000 leaves the blocker broken all the same.
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 10000);
		CardData blocker = p1Blocker(mw, "Blocker", 7000);
		CardData surge = makeSummon("Surge", "Fire", 1, "Choose 1 Forward. It gains +3000 power until the end of the turn.");
		p2Holds(mw, surge, 1);
		int si = mw.p2ForwardCards.indexOf(striker), bi = mw.p1ForwardCards.indexOf(blocker);
		mw.p2ForwardStates.set(si, CardState.DULL);
		mw.attackSubStep = 2;
		mw.p2DeclaredAttackers.add(striker);
		mw.p1DeclaredBlocker = blocker;
		mw.p1BlockingIdx = bi;
		mw.p1BlockedByAttacker = striker;

		p1CastsAt(mw, makeSummon("Pump", "Water", 1, "Choose 1 Forward. It gains +2000 power until the end of the turn."),
				new ForwardTarget(true, bi, ForwardTarget.CardZone.FORWARD));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.gameState.getP2Hand().contains(surge));
	}

	// ---- The trick held through Main Phase 1 -------------------------------------------------

	@Test
	void mainPhase1KeepsATrickAndTheBackupToCastItWhenTheCpuWillAttack() {
		MainWindow mw = p2sMainPhaseWith(3);
		p2Forward(mw, "Striker", 7000);
		p1Blocker(mw, "Blocker", 8000);
		CardData might = might();
		CardData plain = makeForward("Plain", "Fire", 2, 5000);
		p2Draws(mw, might);
		p2Draws(mw, plain);
		ComputerPlayer cpu = new ComputerPlayer(mw);

		assertSame(might, cpu.heldTrick().card());
		assertTrue(cpu.castFromHandIfAble(), "the Plain Forward, with the two Backups not set aside");
		assertFalse(cpu.castFromHandIfAble(), "Might is kept for the attack");
		assertTrue(mw.gameState.getP2Hand().contains(might));
		assertEquals(1, activeP2Backups(mw), "the one that casts it after the block");
	}

	@Test
	void noTrickIsHeldWithNothingOfYoursToBlock() {
		MainWindow mw = p2sMainPhaseWith(3);
		p2Forward(mw, "Striker", 7000);
		CardData resting = p1Blocker(mw, "Resting", 8000);
		mw.p1ForwardStates.set(mw.p1ForwardCards.indexOf(resting), CardState.DULL);
		p2Draws(mw, might());
		ComputerPlayer cpu = new ComputerPlayer(mw);

		assertNull(cpu.heldTrick());
	}

	@Test
	void noTrickIsHeldWithoutAForwardThatCanAttack() {
		MainWindow mw = p2sMainPhaseWith(3);
		CardData fresh = makeForward("Fresh", "Fire", 3, 7000);
		placeP2Forward(mw, fresh);
		mw.p2ForwardPlayedOnTurn.set(0, mw.gameState.getTurnNumber());
		p1Blocker(mw, "Blocker", 8000);
		p2Draws(mw, might());
		ComputerPlayer cpu = new ComputerPlayer(mw);

		assertNull(cpu.heldTrick(), "played this turn, no Haste");
	}

	@Test
	void theHeldTrickIsBackInMainPhase2AndWhileTheBattleIsFought() {
		MainWindow mw = p2sMainPhaseWith(3);
		p2Forward(mw, "Striker", 7000);
		p1Blocker(mw, "Blocker", 8000);
		p2Draws(mw, might());
		ComputerPlayer cpu = new ComputerPlayer(mw);
		mw.gameState.advancePhase();
		assertEquals(GameState.GamePhase.ATTACK, mw.gameState.getCurrentPhase());

		mw.attackSubStep = 0;
		assertNotNull(cpu.heldTrick(), "Attack Preparation: still kept");
		mw.attackSubStep = 2;
		assertNull(cpu.heldTrick(), "after the block: there to be spent");
		mw.attackSubStep = -1;
		mw.gameState.advancePhase();
		assertNull(cpu.heldTrick(), "Main Phase 2");
	}

	// ---- The CPU's attack choice (HANDOFF-cpu-backlog.md item 6) -----------------------------

	/**
	 * The real CPU declares its next attack on {@link #p2sAttackPhase}'s board: true when it has
	 * ({@link MainWindow#p2DeclaredAttackers} names the attacker), false when it ended the phase
	 * without one. Both happen before the call returns — the battle that follows is left to run.
	 */
	private static boolean cpuAttacks(MainWindow mw) throws Exception {
		boolean[] declined = { false };
		onEdt(() -> ((ComputerPlayer) mw.opponent).doAttackPhase(() -> declined[0] = true));
		return !declined[0];
	}

	@Test
	void theCpuHoldsBackAnAttackerYourBlockerWouldBreak() throws Exception {
		// The playtest: 28-017C Firion, cast with Haste, against an 8000 that can block him.
		MainWindow mw = p2sAttackPhase();
		CardData firion = makeForwardWithTraits("Firion", "Fire", 5000, EnumSet.of(CardData.Trait.HASTE));
		placeP2Forward(mw, firion);
		mw.p2ForwardPlayedOnTurn.set(0, mw.gameState.getTurnNumber());
		p1Blocker(mw, "Blocker", 8000);

		assertFalse(cpuAttacks(mw));
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "still there to block on your turn");
		assertTrue(mw.gameLogText().contains("[P2] Holds back Firion: Blocker would block and break it"));
	}

	@Test
	void theCpuAttacksWithAForwardThatSurvivesEveryBlock() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 9000);
		p1Blocker(mw, "Blocker", 8000);

		assertTrue(cpuAttacks(mw));
		assertEquals(List.of(striker), mw.p2DeclaredAttackers);
	}

	@Test
	void theCpuAttacksWithTheForwardThatWinsAndHoldsTheOneThatLoses() throws Exception {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Weak", 5000);
		CardData strong = p2Forward(mw, "Strong", 9000);
		p1Blocker(mw, "Blocker", 8000);

		assertTrue(cpuAttacks(mw));
		assertEquals(List.of(strong), mw.p2DeclaredAttackers);
	}

	@Test
	void aBlockerThatCannotBlockIsNoReasonToHoldBack() throws Exception {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 5000);
		p1Blocker(mw, "Resting", 8000);
		mw.p1ForwardStates.set(0, CardState.DULL);
		CardData barred = p1Blocker(mw, "Barred", 8000);
		mw.p1CannotBlock.add(barred);

		assertTrue(cpuAttacks(mw));
	}

	@Test
	void firstStrikeOnYourBlockerTurnsAnEvenTradeIntoALoss() throws Exception {
		// 6000 against 6000 would trade; First Strike breaks the attacker before it deals its damage.
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 6000);
		placeP1Forward(mw, makeForwardWithTraits("Duelist", "Water", 6000, EnumSet.of(CardData.Trait.FIRST_STRIKE)));

		assertFalse(cpuAttacks(mw));
		assertTrue(mw.p2ForwardCards.contains(striker));
	}

	@Test
	void anEvenTradeIsTaken() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 5000);   // cost 3
		p1Blocker(mw, "Blocker", 5000);                       // cost 3

		assertTrue(cpuAttacks(mw));
		assertEquals(List.of(striker), mw.p2DeclaredAttackers);
	}

	@Test
	void aTradeThatCostsTheCpuTheDearerCardIsNot() throws Exception {
		MainWindow mw = p2sAttackPhase();
		placeP2Forward(mw, makeForward("Star", "Fire", 5, 5000));
		mw.p2ForwardPlayedOnTurn.set(0, 0);
		placeP1Forward(mw, makeForward("Cheap", "Water", 2, 5000));

		assertFalse(cpuAttacks(mw));
		assertTrue(mw.gameLogText().contains("[P2] Holds back Star: Cheap would trade with it, and costs less (2 to 5)"));
	}

	@Test
	void theCpuAttacksIntoYourBlockerWithATrickThatWinsTheBattle() throws Exception {
		// Might makes 7000 into 9000 against 8000. It is held for the attack, its Backup with it — the
		// hold that must not hide it from the question of whether to attack.
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 7000);
		p1Blocker(mw, "Blocker", 8000);
		p2Holds(mw, might(), 1);
		assertNotNull(((ComputerPlayer) mw.opponent).heldTrick());

		assertTrue(cpuAttacks(mw));
		assertEquals(List.of(striker), mw.p2DeclaredAttackers);
	}

	@Test
	void aTrickThatCannotTurnTheBattleIsNoReasonToAttack() throws Exception {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 7000);
		p1Blocker(mw, "Blocker", 10000);
		p2Holds(mw, might(), 1);

		assertFalse(cpuAttacks(mw));
	}

	@Test
	void aForwardThatMustAttackAttacksWhateverItMeets() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 5000);
		p1Blocker(mw, "Blocker", 8000);
		mw.p2MustAttack.add(striker);

		assertTrue(cpuAttacks(mw));
		assertEquals(List.of(striker), mw.p2DeclaredAttackers);
	}

	// ---- What the CPU foresees: your known tricks, triggers on both sides ---------------------

	/** P1 holds {@code card}, and has shown it — revealed it from hand or on its way in. */
	private static void p1HoldsRevealed(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, true);
		mw.gameState.getP1Hand().add(card);
		mw.noteShownInHand(true, List.of(card));
	}

	private static CardData pump() {
		return makeSummon("Pump", "Water", 1, "Choose 1 Forward you control. It gains +3000 power until the end of the turn.");
	}

	/** A P2 Forward from {@code text}, on the field since an earlier turn. */
	private static CardData p2TextForward(MainWindow mw, String name, int power, String text) {
		CardData f = makeTextCard(name, "Fire", "Forward", 3, power, null, text);
		placeP2Forward(mw, f);
		mw.p2ForwardPlayedOnTurn.set(mw.p2ForwardCards.indexOf(f), 0);
		return f;
	}

	@Test
	void aTrickYouRevealedIsForeseen() {
		// 9000 beats 8000, but not the 11000 your Pump would make of it.
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 9000);
		p1Blocker(mw, "Blocker", 8000);
		placeP1Backup(mw, makeBackup("Ally", "Water", 1));
		p1HoldsRevealed(mw, pump());

		assertEquals("Striker: Blocker would block and break it with Pump",
				new ComputerPlayer(mw).weighAttack(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
						mw.p2ForwardCards.get(0)).hold());
	}

	@Test
	void aTrickYouHaveNotRevealedIsNot() throws Exception {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 9000);
		p1Blocker(mw, "Blocker", 8000);
		placeP1Backup(mw, makeBackup("Ally", "Water", 1));
		CardData pump = pump();
		mw.gameState.getIdentity().put(pump, true);
		mw.gameState.getP1Hand().add(pump);

		assertTrue(cpuAttacks(mw));
	}

	@Test
	void aRevealedTrickYouCannotPayForIsNoThreat() throws Exception {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 9000);
		p1Blocker(mw, "Blocker", 8000);
		p1HoldsRevealed(mw, pump());   // no Backup, and no other card to discard

		assertTrue(cpuAttacks(mw));
	}

	@Test
	void anAbilityOnYourFieldIsForeseen() {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 9000);
		p1Blocker(mw, "Blocker", 8000);
		placeP1Backup(mw, makeTextCard("Coach", "Water", "Backup", 2, 0, null,
				"《Dull》: Choose 1 Forward you control. It gains +3000 power until the end of the turn."));

		assertEquals("Striker: Blocker would block and break it with Coach's ability",
				new ComputerPlayer(mw).weighAttack(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
						mw.p2ForwardCards.get(0)).hold());
	}

	@Test
	void yourBlockersOwnBlockBoostIsForeseen() {
		// 1-113C Delita: 7000 that blocks as 9000.
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 8000);
		placeP1Forward(mw, makeTextCard("Delita", "Water", "Forward", 3, 7000, null,
				"When Delita blocks, Delita gains +2000 power until the end of the turn."));

		assertNotNull(new ComputerPlayer(mw).weighAttack(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
				mw.p2ForwardCards.get(0)).hold());
	}

	@Test
	void itsOwnAttackBoostIsCounted() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData charger = p2TextForward(mw, "Charger", 6000, "When Charger attacks, Charger gains +3000 power until the end of the turn.");
		p1Blocker(mw, "Blocker", 8000);

		assertTrue(cpuAttacks(mw));
		assertEquals(List.of(charger), mw.p2DeclaredAttackers);
	}

	@Test
	void itsOwnDamageToTheBlockerIsCounted() throws Exception {
		// 15-096C Noel's wording: the blocker is gone before the battle.
		MainWindow mw = p2sAttackPhase();
		p2TextForward(mw, "Noel", 5000, "When Noel is blocked, deal 9000 damage to the Forward that blocks Noel.");
		p1Blocker(mw, "Blocker", 8000);

		assertTrue(cpuAttacks(mw));
	}

	@Test
	void anAttackTriggerIsAimedAtTheBlockerThatWouldBeatIt() throws Exception {
		// Left to itself the damage would take the biggest Forward it breaks, the dull Resting, which
		// cannot block; aimed, it takes the Blocker that can.
		MainWindow mw = p2sAttackPhase();
		CardData sniper = p2TextForward(mw, "Sniper", 5000,
				"When Sniper attacks, choose 1 Forward opponent controls. Deal it 8000 damage.");
		CardData resting = p1Blocker(mw, "Resting", 8000);
		mw.p1ForwardStates.set(mw.p1ForwardCards.indexOf(resting), CardState.DULL);
		CardData blocker = p1Blocker(mw, "Blocker", 7000);

		assertTrue(cpuAttacks(mw));
		assertEquals(List.of(sniper), mw.p2DeclaredAttackers);
		playOut(mw, () -> mw.gameState.getP1BreakZone().contains(blocker) || mw.gameState.getP1BreakZone().contains(resting),
				"the attack trigger to resolve");
		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
		assertTrue(mw.p1ForwardCards.contains(resting));
	}

	@Test
	void anAttackTriggerThatKeepsTheBlockerFromBlockingLetsItAttack() throws Exception {
		MainWindow mw = p2sAttackPhase();
		p2TextForward(mw, "Taunter", 5000, "When Taunter attacks, choose 1 Forward opponent controls. It cannot block this turn.");
		p1Blocker(mw, "Blocker", 8000);

		assertTrue(cpuAttacks(mw));
	}

	/**
	 * The playtest of 2026-12-29: 30-130S Estinien, whose attack breaks a Forward, stayed home facing 14-036L Shiva,
	 * who can slip away for 3 Backups, and 30-121S Haurchefant, who can shield a Forward by going to the Break Zone.
	 */
	private static MainWindow estinienFacing(int p2FireCharacters, int p1Backups) {
		MainWindow mw = p2sAttackPhase();
		placeP2Forward(mw, makeTextCard("Estinien", "Fire", "Forward", 7, 8000, null,
				"When Estinien attacks, choose 1 Forward opponent controls. If you control 4 or more Fire Characters, break it."));
		mw.p2ForwardPlayedOnTurn.set(0, 0);
		for (int i = 1; i < p2FireCharacters; i++) placeP2Backup(mw, makeBackup("Squire " + i, "Fire", 1));
		placeP1Forward(mw, makeTextCard("Shiva", "Ice", "Forward", 5, 9000, null,
				"Put 3 Backups into the Break Zone: Remove Shiva from the game. Then, play Shiva onto the field."));
		placeP1Forward(mw, makeTextCard("Haurchefant", "Ice", "Forward", 4, 8000, null,
				"Put Haurchefant into the Break Zone: Choose 1 Forward. During this turn, the next damage dealt to it becomes 0 instead."));
		for (int i = 0; i < p1Backups; i++) placeP1Backup(mw, makeBackup("Ally " + i, "Water", 1));
		return mw;
	}

	private static ComputerPlayer.AttackCall callOfTheFirst(MainWindow mw) {
		return new ComputerPlayer(mw).weighAttack(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
				mw.p2ForwardCards.get(0));
	}

	@Test
	void aForwardItsAttackBreaksPaysForTheOneItMayLose() throws Exception {
		// Shiva (5) for nothing, and Haurchefant (4) if he blocks: more than Estinien (7).
		MainWindow mw = estinienFacing(4, 2);
		CardData shiva = mw.p1ForwardCards.get(0);

		assertSame(shiva, callOfTheFirst(mw).aim());
		assertTrue(cpuAttacks(mw));
		playOut(mw, () -> mw.gameState.getP1BreakZone().contains(shiva), "the attack trigger to break Shiva");
	}

	@Test
	void aBreakYouCouldSlipAwayFromPaysForNothing() {
		assertNotNull(callOfTheFirst(estinienFacing(4, 3)).hold(), "3 Backups send Shiva off and back, and she blocks");
	}

	@Test
	void anAttackTriggerWhoseConditionIsNotMetPaysForNothing() {
		assertNotNull(callOfTheFirst(estinienFacing(3, 2)).hold());
	}

	@Test
	void aBreakWorthLessThanTheAttackerDoesNotPayForIt() {
		// Either Forward broken leaves one that breaks Estinien (7) and survives, for a card of cost 5.
		MainWindow mw = estinienFacing(4, 2);
		placeP1Forward(mw, makeForward("Titan", "Earth", 5, 9000));

		assertNotNull(callOfTheFirst(mw).hold());
	}

	@Test
	void aBreakOnYourDullForwardPaysForTheAttackerToo() {
		// Dull, she cannot block; with two who can, no one break clears the way, and hers is worth the most.
		MainWindow mw = estinienFacing(4, 2);
		mw.p1ForwardStates.set(0, CardState.DULL);
		placeP1Forward(mw, makeForward("Francel", "Ice", 4, 8000));
		mw.lostAbilitiesCards.add(mw.p1ForwardCards.get(1));   // or Haurchefant would shield Francel

		assertSame(mw.p1ForwardCards.get(0), callOfTheFirst(mw).aim());
	}

	@Test
	void aConditionedAttackTriggerClearsTheBlocker() {
		// 27-122S Wuk Lamat's wording.
		MainWindow mw = p2sAttackPhase();
		p2TextForward(mw, "Wuk Lamat", 5000,
				"When Wuk Lamat attacks, choose 1 Forward opponent controls. If you control 3 or more Characters, deal it 7000 damage.");
		CardData blocker = p1Blocker(mw, "Blocker", 7000);
		placeP2Backup(mw, makeBackup("Squire 1", "Fire", 1));
		assertNotNull(callOfTheFirst(mw).hold(), "2 Characters");

		placeP2Backup(mw, makeBackup("Squire 2", "Fire", 1));
		assertSame(blocker, callOfTheFirst(mw).aim());
	}

	@Test
	void aBlockerThatGoesToTheBreakZoneToShieldAForwardCannotShieldItself() {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 5000);
		placeP1Forward(mw, makeTextCard("Martyr", "Water", "Forward", 3, 5000, null,
				"Put Martyr into the Break Zone: Choose 1 Forward. During this turn, the next damage dealt to it becomes 0 instead."));
		assertNull(callOfTheFirst(mw).hold(), "an even trade at worst");

		placeP1Forward(mw, makeForward("Friend", "Water", 3, 5000));
		assertNotNull(callOfTheFirst(mw).hold(), "but it can shield Friend");
	}

	// ---- Parties, lethal, and keeping a blocker home ------------------------------------------

	@Test
	void twoForwardsYourBlockerBeatsAloneAttackAsAParty() throws Exception {
		// 10000 breaks the 8000, whose 8000 breaks only one of them: an even trade at worst.
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Left", 5000);
		p2Forward(mw, "Right", 5000);
		p1Blocker(mw, "Blocker", 8000);

		assertTrue(cpuAttacks(mw));
		assertTrue(mw.gameLogText().contains("[P2] Party Attack! "));
	}

	@Test
	void noPartyYourBlockerWouldBreakAndSurvive() throws Exception {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Left", 3000);
		p2Forward(mw, "Right", 3000);
		p1Blocker(mw, "Blocker", 8000);

		assertFalse(cpuAttacks(mw));
	}

	@Test
	void oneHitFromLosingYouMustBlockEveryAttackAndThreeWearYourBlockerDown() throws Exception {
		MainWindow mw = p2sAttackPhase();
		for (int i = 0; i < 6; i++) mw.gameState.getP1DamageZone().add(makeForward("Dmg " + i, "Water", 1, 1000));
		placeP2Forward(mw, makeForward("Fire", "Fire", 3, 5000));
		placeP2Forward(mw, makeForward("Ice", "Ice", 3, 5000));
		placeP2Forward(mw, makeForward("Wind", "Wind", 3, 5000));
		for (int i = 0; i < 3; i++) mw.p2ForwardPlayedOnTurn.set(i, 0);
		p1Blocker(mw, "Blocker", 8000);

		assertTrue(cpuAttacks(mw));
		assertTrue(mw.gameLogText().contains("[P2] Goes for lethal"));
	}

	@Test
	void twoCannotWearItDownAndAreHeld() throws Exception {
		MainWindow mw = p2sAttackPhase();
		for (int i = 0; i < 6; i++) mw.gameState.getP1DamageZone().add(makeForward("Dmg " + i, "Water", 1, 1000));
		placeP2Forward(mw, makeForward("Fire", "Fire", 3, 5000));
		placeP2Forward(mw, makeForward("Ice", "Ice", 3, 5000));
		for (int i = 0; i < 2; i++) mw.p2ForwardPlayedOnTurn.set(i, 0);
		p1Blocker(mw, "Blocker", 8000);

		assertFalse(cpuAttacks(mw));
	}

	@Test
	void theCpuKeepsHomeTheBlockerThatKeepsItAlive() throws Exception {
		// One hit from losing: attacking would leave your 7000 nothing to stop it next turn.
		MainWindow mw = p2sAttackPhase();
		for (int i = 0; i < 6; i++) mw.gameState.getP2DamageZone().add(makeForward("Dmg " + i, "Fire", 1, 1000));
		p2Forward(mw, "Guard", 9000);
		p1Blocker(mw, "Raider", 7000);

		assertFalse(cpuAttacks(mw));
		assertTrue(mw.gameLogText().contains("[P2] Holds back Guard: kept to block on your turn"));
	}

	@Test
	void aSafeAttackerIsNotKeptHomeWhenAnotherCanBlock() throws Exception {
		MainWindow mw = p2sAttackPhase();
		for (int i = 0; i < 6; i++) mw.gameState.getP2DamageZone().add(makeForward("Dmg " + i, "Fire", 1, 1000));
		CardData striker = p2Forward(mw, "Striker", 9000);
		p2Forward(mw, "Guard", 9000);
		p1Blocker(mw, "Raider", 7000);

		assertTrue(cpuAttacks(mw));
		assertEquals(List.of(striker), mw.p2DeclaredAttackers);
	}

	// ---- The CPU's reasoning in the log (a debug setting) -------------------------------------

	@Test
	void withReasoningOffAnAttackerHeldBackLeavesNoLine() throws Exception {
		ComputerPlayer.showsReasoning = false;
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 5000);
		p1Blocker(mw, "Blocker", 8000);

		assertFalse(cpuAttacks(mw));
		assertFalse(mw.gameLogText().contains("Holds back"));
	}

	@Test
	void withReasoningOffAPlayIsLoggedWithoutItsReason() throws Exception {
		ComputerPlayer.showsReasoning = false;
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 7000);
		CardData blocker = p1Blocker(mw, "Blocker", 8000);
		p2Holds(mw, might(), 1);

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Might"));
		assertFalse(mw.gameLogText().contains("to save Striker"));
	}

	@Test
	void askingWhoCouldBlockLeavesNoAttackPending() {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 5000);
		CardData blocker = p1Blocker(mw, "Blocker", 8000);

		List<ForwardTarget> blockers = mw.p1BlockersAgainst(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD));

		assertEquals(List.of(new ForwardTarget(true, mw.p1ForwardCards.indexOf(blocker), ForwardTarget.CardZone.FORWARD)), blockers);
		assertNull(mw.pendingP2Attacker);
		assertEquals(-1, mw.pendingP2AttackerIdx);
	}

	// ---- Your Attack Phase with nothing to attack with ---------------------------------------

	/** P1 holds {@code card} in hand. */
	private static void p1Holds(MainWindow mw, CardData card) {
		mw.gameState.getIdentity().put(card, true);
		mw.gameState.getP1Hand().add(card);
	}

	/** A Water Forward with Back Attack, cost 3, power 9000 — for P1's hand. */
	private static CardData p1Ambusher(String name) {
		return makeForwardWithTraits(name, "Water", 9000, EnumSet.of(CardData.Trait.BACK_ATTACK));
	}

	@Test
	void aBackAttackCardYouCannotPayForDoesNotOpenAnAttackPhaseWithNoAttackers() throws Exception {
		// The playtest: a hand of Back Attack cards, nothing to pay for one, no Forward to attack with.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		p1Holds(mw, p1Ambusher("Lurker"));

		onEdt(mw::onNextPhase);
		playOut(mw, () -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2, "Main Phase 2");

		assertTrue(mw.gameLogText().contains("No attackers available — skipping to Main Phase 2"));
	}

	@Test
	void aBackAttackCardYouCanPayForOpensAttackPreparation() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		for (int i = 0; i < 3; i++) placeP1Backup(mw, makeBackup("Ally " + i, "Water", 1));
		p1Holds(mw, p1Ambusher("Lurker"));

		onEdt(mw::onNextPhase);
		playOut(mw, () -> mw.gameState.getCurrentPhase() == GameState.GamePhase.ATTACK && mw.attackSubStep == 0,
				"Attack Preparation");
	}

	@Test
	void passingAttackPreparationWithNothingToAttackWithEndsThePhase() throws Exception {
		// Held open for the Back Attack card; passed up, there is nothing to declare.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		for (int i = 0; i < 3; i++) placeP1Backup(mw, makeBackup("Ally " + i, "Water", 1));
		p1Holds(mw, p1Ambusher("Lurker"));
		onEdt(mw::onNextPhase);
		playOut(mw, () -> mw.attackSubStep == 0, "Attack Preparation");

		onEdt(mw::onNextPhase);
		playOut(mw, () -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2, "Main Phase 2");
		assertEquals(-1, mw.attackSubStep);
	}

	@Test
	void removalOnYourOnlyAttackerInAttackPreparationEndsThePhase() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 0;
		CardData attacker = p1Attacker(mw, 7000);
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(PriorityWindow.ATTACK_PREPARATION, cpu::castFromHandIfAble);

		onEdt(mw::onNextPhase);
		playOut(mw, () -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2, "Main Phase 2");
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
	}

	// ---- A combat window you have used ---------------------------------------------------------

	@Test
	void aCombatWindowHasNothingLeftOnceYourTrickHasResolved() throws Exception {
		// The playtest: a trick on your attacker, and then nothing else to play — priority comes back
		// to you, and the auto-advance watcher may pass it for you.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 7000);
		placeP1Backup(mw, makeBackup("Ally", "Water", 1));
		CardData pump = makeSummon("Pump", "Water", 1, "Choose 1 Forward you control. It gains +3000 power until the end of the turn.");
		p1Holds(mw, pump);
		mw.opponent = new ScriptedCpu(mw);

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, () -> mw.gameLogText().contains("Use an ability or summon, or pass priority with 'Next'"),
				"P1 to hold priority after declaring");
		assertFalse(mw.heldPriorityHasNothingLeft(), "Pump in hand, and a Backup to pay for it");

		onEdt(() -> mw.gameState.getP1Hand().remove(pump));
		p1CastsAt(mw, pump, new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Pump to resolve");

		assertEquals(10000, mw.effectiveP1ForwardPower(0));
		assertTrue(mw.heldPriorityHasNothingLeft(), "the window is still P1's, with nothing left to play");
	}

	// ---- Priority comes back to the turn player (rules 11.1.5 to 11.1.7) ---------------------------

	/** How often {@code line} stands in the log. */
	private static int logged(MainWindow mw, String line) { return mw.gameLogText().split(Pattern.quote(line), -1).length - 1; }

	@Test
	void aPhaseOfYoursGoesOnOnceTheCpuHasActedAsItEnds() throws Exception {
		record End(GameState.GamePhase phase, PriorityWindow window) {}
		for (End end : List.of(new End(GameState.GamePhase.MAIN_1, PriorityWindow.MAIN_1_END),
				new End(GameState.GamePhase.ATTACK, PriorityWindow.ATTACK_PREPARATION),
				new End(GameState.GamePhase.MAIN_2, PriorityWindow.MAIN_2_END))) {
			MainWindow mw = p1sTurnAt(end.phase());
			if (end.phase() == GameState.GamePhase.ATTACK) mw.attackSubStep = 0;
			p1Attacker(mw, 7000);
			CardData ambusher = ambusher();
			p2Holds(mw, ambusher, 3);
			ScriptedCpu cpu = new ScriptedCpu(mw);
			mw.opponent = cpu.playing(end.window(), cpu::castFromHandIfAble);

			onEdt(mw::onNextPhase);
			playOut(mw, () -> mw.gameLogText().contains(PHASE_IS_YOURS_AGAIN), "priority to come back in " + end);
			onEdt(() -> {
				assertTrue(mw.p2ForwardCards.contains(ambusher), "what the CPU did is done");
				assertEquals(end.phase(), mw.gameState.getCurrentPhase(), "and the phase is not over");
				assertEquals(end.phase() == GameState.GamePhase.ATTACK ? 0 : -1, mw.attackSubStep);
				assertTrue(mw.nextPhaseButton.isEnabled());
				assertTrue(mw.castTimingWindowOpen(bolt()), "you may act in it");
				assertEquals(end.phase() != GameState.GamePhase.ATTACK, mw.castTimingWindowOpen(makeForward("Ally", "Water", 1, 1000)),
						"and go on with a Main Phase as before");
				mw.onNextPhase();
			});

			playOut(mw, () -> mw.gameState.getCurrentPhase() != end.phase() || mw.attackSubStep > 0, "your second pass to end " + end);
			onEdt(() -> mw.gameState.setP1GameOver(true));
			assertEquals(2, cpu.held.stream().filter(w -> w == end.window()).count(), "the CPU may act again after it");
			assertEquals(1, logged(mw, PHASE_IS_YOURS_AGAIN), "and passed, which with your pass ends " + end);
		}
	}

	@Test
	void youMayAnswerWhatTheCpuDidAtEveryCheckpointOfYourAttack() throws Exception {
		for (PriorityWindow acted : EVERY_WINDOW) {
			MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
			mw.attackSubStep = 1;
			p1Attacker(mw, 10000);
			p1CanActAnyTime(mw);
			CardData ambusher = ambusher();
			p2Holds(mw, ambusher, 3);
			ScriptedCpu cpu = new ScriptedCpu(mw);
			mw.opponent = cpu.playing(acted, cpu::castFromHandIfAble);
			onEdt(() -> mw.executeP1Attack(List.of(0)));

			List<Boolean> ambushed = new ArrayList<>();
			List<PriorityWindow> given = p1PassesUntil(mw, acted, () -> ambushed.add(mw.p2ForwardCards.contains(ambusher)),
					mw.p1DeclaredAttackers::isEmpty);

			List<PriorityWindow> expected = new ArrayList<>(EVERY_WINDOW);
			expected.add(EVERY_WINDOW.indexOf(acted), acted);
			assertEquals(expected, given, "one more window, in the same step");
			assertEquals(expected, cpu.held);
			assertEquals(List.of(false, true), ambushed, "the second with the Ambusher there to answer");
		}
	}

	/** P1 casts, from hand and as a click does, a Summon that does nothing to a battle: it has P2 draw 1 card. */
	private static void p1CastsFromHand(MainWindow mw) {
		CardData top = makeForward("Top", "Ice", 9, 1000);
		mw.gameState.getIdentity().put(top, false);
		if (mw.gameState.getP2MainDeck().isEmpty()) mw.gameState.getP2MainDeck().add(top);
		CardData s = makeSummon("Largesse", "Water", 0, "Your opponent draws 1 card.");
		p1Holds(mw, s);
		mw.executePlay(s, mw.gameState.getP1Hand().indexOf(s), List.of(), List.of(), Map.of(), Map.of());
	}

	@Test
	void theCpuMayAnswerWhatYouDidAtEveryCheckpointOfItsAttack() throws Exception {
		for (PriorityWindow acted : EVERY_WINDOW) {
			MainWindow mw = p2sAttackPhase();
			CardData striker = p2Forward(mw, "Striker", 7000);
			p1CanActAnyTime(mw);
			ScriptedCpu cpu = new ScriptedCpu(mw);
			mw.opponent = cpu.playing(null, null);
			boolean[] over = { false }, cast = { false };
			List<PriorityWindow> given = new ArrayList<>();
			onEdt(() -> mw.initP1BlockDeclaration(striker, 0, () -> over[0] = true));
			playOut(mw, () -> {
				// A play is under way until the log says priority went back for it.
				boolean acting = cast[0] && !mw.gameLogText().contains("P1 has acted");
				if (mw.p1IsHoldingCombatPriority() && !acting) {
					given.add(mw.cpuPriorityWindow());
					if (given.getLast() == acted && !cast[0]) { cast[0] = true; p1CastsFromHand(mw); }
					mw.onNextPhase();   // just after a play, a click too early to pass anything
				}
				return over[0];
			}, "the attack to end");

			List<PriorityWindow> expected = new ArrayList<>(EVERY_WINDOW);
			expected.add(EVERY_WINDOW.indexOf(acted), acted);
			assertEquals(expected, given, "a second window for you, once the CPU has passed again");
			assertEquals(expected, cpu.held.stream().filter(w -> w != PriorityWindow.STACK_RESPONSE).toList(),
					"the CPU is asked first each time");
			assertEquals(1, logged(mw, "[Priority] P1 has acted — priority returns to P2."));
		}
	}

	@Test
	void theCpuMayAnswerWhatYouDidAtItsAttackPreparation() throws Exception {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 7000);
		p1CanActAnyTime(mw);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(null, null);
		boolean[] passed = { false };
		onEdt(() -> {
			mw.offerP1AttackPrepPriority(() -> passed[0] = true);
			assertEquals(List.of(), cpu.held, "the CPU has passed already: that is why you are asked");
			p1CastsFromHand(mw);
		});
		playOut(mw, () -> mw.gameLogText().contains("P1 has acted") && mw.p1IsHoldingCombatPriority(), "priority to come round again");

		assertTrue(cpu.held.contains(PriorityWindow.ATTACK_PREPARATION), "through the CPU");
		assertFalse(passed[0]);
		onEdt(mw::onNextPhase);
		assertTrue(passed[0]);
	}

	@Test
	void usingAnAbilityGivesPriorityBackAsACastDoes() throws Exception {
		MainWindow mw = p2sAttackPhase();
		p1Deck(mw);
		CardData reader = makeTextCard("Reader", "Water", "Backup", 2, 0, null, "《0》: Draw 1 card.");
		placeP1Backup(mw, reader);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu.playing(null, null);
		onEdt(() -> {
			mw.offerP1AttackPrepPriority(() -> {});
			mw.autoAbilityTriggers.showActionAbilityPaymentDialog(reader.actionAbilities().get(0), reader, () -> {}, true);
		});
		playOut(mw, () -> mw.gameLogText().contains("P1 has acted") && mw.p1IsHoldingCombatPriority(), "priority to come round again");

		assertEquals(1, mw.gameState.getP1Hand().size(), "once the ability has resolved");
		assertTrue(cpu.held.contains(PriorityWindow.ATTACK_PREPARATION), "through the CPU");
	}

	@Test
	void aPlayAfterYouHavePassedIsNotMadeInTheWindowYouPassed() throws Exception {
		// An answer to what the CPU does next, say. The window is over, and the turn has gone on from it once already.
		for (boolean mainPhase : new boolean[] { false, true }) {
			MainWindow mw = p2sAttackPhase();
			p2Forward(mw, "Striker", 7000);
			p1CanActAnyTime(mw);
			int[] passed = { 0 }, acted = { 0 };
			onEdt(() -> {
				if (mainPhase) mw.offerP1MainPhasePriority(() -> passed[0]++, () -> acted[0]++);
				else mw.offerP1AttackPrepPriority(() -> passed[0]++);
				mw.onNextPhase();
				p1CastsFromHand(mw);
			});
			playOut(mw, mw::isBoardSettled, "the Summon to resolve");
			Thread.sleep(300);   // longer than the board is looked at for having settled

			assertEquals(1, passed[0]);
			assertEquals(0, acted[0]);
			assertEquals(0, logged(mw, "P1 has acted"));
		}
	}

	@Test
	void theCpuGoesOnWithItsMainPhaseOnceYouHaveActedInIt() throws Exception {
		for (boolean youAct : new boolean[] { false, true }) {
			MainWindow mw = new MainWindow();
			mw.p2AutoPassMs = 1;
			mw.gameState.startFirstTurn(GameState.Player.P2);
			while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_2) mw.gameState.advancePhase();
			p1CanActAnyTime(mw);
			placeP1Forward(mw, makeForward("Ally", "Water", 3, 7000));
			for (int i = 0; i < 3; i++) placeP2Backup(mw, makeBackup("Aide " + i, "Fire", 1));
			CardData gift = makeForward("Gift", "Fire", 1, 9000);
			mw.gameState.getIdentity().put(gift, false);
			mw.gameState.getP2MainDeck().addFirst(gift);
			ScriptedCpu cpu = new ScriptedCpu(mw);
			mw.opponent = cpu;
			boolean[] over = { false };
			onEdt(() -> cpu.doMainPhase(() -> over[0] = true));
			playOut(mw, () -> mw.p1PriorityInP2MainOnDone != null, "your window in the CPU's Main Phase");

			if (youAct) {
				onEdt(() -> {
					p1CastsFromHand(mw);
					mw.onNextPhase();
					assertFalse(over[0], "a click too early to pass anything");
				});
				playOut(mw, () -> mw.p2ForwardCards.contains(gift) && mw.p1PriorityInP2MainOnDone != null,
						"the CPU to play the card your Summon drew it, and to pass again");
			}
			onEdt(mw::onNextPhase);

			assertTrue(over[0], "and your pass ends the phase");
			assertEquals(youAct ? 1 : 0, logged(mw, "[Priority] P1 has acted — priority returns to P2."));
		}
	}

	@Test
	void yourWindowWaitsForTheCpusAbilityOnTheStack() throws Exception {
		// Asked with the ability still to resolve, there is nothing you could do, and the window would pass itself.
		MainWindow mw = p2sAttackPhase();
		p1CanActAnyTime(mw);
		CardData caster = makeTextCard("Caster", "Fire", "Forward", 2, 5000, null, "《Dull》: Draw 1 card.");
		placeP2Forward(mw, caster);
		mw.gameState.getP2MainDeck().add(makeForward("Top", "Ice", 9, 1000));
		boolean[] passed = { false };
		onEdt(() -> {
			mw.gameState.pushStack(new StackEntry(caster, caster.actionAbilities().get(0), false));
			mw.offerP1AttackPrepPriority(() -> passed[0] = true);
			assertFalse(passed[0]);
			assertFalse(mw.p1IsHoldingCombatPriority());
		});
		playOut(mw, mw::p1IsHoldingCombatPriority, "the window to open once it has resolved");
		assertFalse(passed[0]);
	}

	// ---- The beginning of the CPU's Attack Phase ---------------------------------------------------

	/** P2's Main Phase 1 against the real CPU, in a turn that stops as its Main Phase 2 ends, with a dull Forward of P2's whose text is {@code text}. */
	private static MainWindow p2sTurnWithADull(String name, String text) {
		MainWindow mw = new MainWindow() {
			@Override void offerP1MainPhasePriority(Runnable onPass, Runnable onActed) { }
		};
		mw.p2AutoPassMs = 1;
		mw.gameState.startFirstTurn(GameState.Player.P2);
		while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
		p1Deck(mw);
		mw.gameState.getP2MainDeck().add(makeForward("Top", "Ice", 9, 1000));
		placeP2Forward(mw, makeTextCard(name, "Fire", "Forward", 3, 7000, null, text));
		mw.p2ForwardStates.set(0, CardState.DULL);
		mw.p2ForwardPlayedOnTurn.set(0, -1);
		mw.opponent = new ScriptedCpu(mw);
		return mw;
	}

	@Test
	void abilitiesAtTheBeginningOfTheCpusAttackPhaseNeedNoAttacker() throws Exception {
		MainWindow mw = p2sTurnWithADull("Resting", "");
		placeP2Backup(mw, makeTextCard("Herald", "Fire", "Backup", 2, 0, null,
				"At the beginning of the Attack Phase during each of your turns, draw 1 card."));
		placeP1Backup(mw, makeTextCard("Watcher", "Water", "Backup", 2, 0, null,
				"At the beginning of the Attack Phase during each player's turn, draw 1 card."));

		onEdt(((ComputerPlayer) mw.opponent)::enterP2AttackPhase);
		playOut(mw, () -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2, "Main Phase 2");

		assertEquals(1, mw.gameState.getP2Hand().size(), "its own Herald's");
		assertEquals(1, mw.gameState.getP1Hand().size(), "your Watcher's");
		assertTrue(mw.gameLogText().contains("[P2] No attackers available — skipping to Main Phase 2"));
	}

	@Test
	void aForwardReadiedAtTheBeginningOfTheCpusAttackPhaseAttacks() throws Exception {
		MainWindow mw = p2sTurnWithADull("Striker", "At the beginning of the Attack Phase during each of your turns, activate Striker.");

		onEdt(((ComputerPlayer) mw.opponent)::enterP2AttackPhase);
		playOut(mw, () -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2, "Main Phase 2");

		assertEquals(1, mw.gameState.getP1DamageZone().size(), mw.gameLogText());
	}

	// ---- The End Phase, where nothing is cast or used (rule 9.5.1.1) ---------------------------------

	@Test
	void theCpuCannotAnswerAnAbilityInTheEndPhase() throws Exception {
		for (GameState.GamePhase phase : List.of(GameState.GamePhase.MAIN_2, GameState.GamePhase.END)) {
			MainWindow mw = p1sTurnAt(phase);
			p1Deck(mw);
			CardData reader = makeTextCard("Reader", "Water", "Forward", 3, 7000, null, "At the end of each of your turns, draw 1 card.");
			placeP1Forward(mw, reader);
			CardData bolt = bolt();
			p2Holds(mw, bolt, 1);
			ScriptedCpu cpu = new ScriptedCpu(mw);
			mw.opponent = cpu.playing(PriorityWindow.STACK_RESPONSE, cpu::castFromHandIfAble);

			onEdt(() -> {
				mw.gameState.pushStack(new StackEntry(reader, null, reader.autoAbilities().get(0), true, 0, false, null, false, false, 0, 0));
				mw.showStackWindow();
			});
			playOut(mw, () -> mw.gameState.getStack().isEmpty() && mw.isBoardSettled(), "the ability to resolve");

			boolean mayAnswer = phase != GameState.GamePhase.END;
			assertEquals(mayAnswer, cpu.held.contains(PriorityWindow.STACK_RESPONSE), "in " + phase);
			assertEquals(mayAnswer, !mw.gameState.getP2Hand().contains(bolt), "in " + phase);
			assertEquals(1, mw.gameState.getP1Hand().size(), "and the ability resolves, in " + phase);
		}
	}

	// ---- The seam itself --------------------------------------------------------------------

	@Test
	void eachCheckpointIsNamedForWhatHasJustHappened() {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		assertEquals(PriorityWindow.MAIN_1_END, mw.cpuPriorityWindow());
		mw.gameState.advancePhase();
		mw.attackSubStep = 0;
		assertEquals(PriorityWindow.ATTACK_PREPARATION, mw.cpuPriorityWindow());
		mw.attackSubStep = 1;
		assertEquals(PriorityWindow.ATTACK_DECLARED, mw.cpuPriorityWindow());
		mw.attackSubStep = 2;
		assertEquals(PriorityWindow.BLOCK_DECLARED, mw.cpuPriorityWindow());
		mw.attackSubStep = 3;
		assertEquals(PriorityWindow.DAMAGE_DEALT, mw.cpuPriorityWindow());
		mw.gameState.advancePhase();
		assertEquals(PriorityWindow.MAIN_2_END, mw.cpuPriorityWindow());
	}

	@Test
	void withNothingToPlayTheCpuPassesEveryWindowOnce() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 7000);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertEquals(EVERY_WINDOW, cpu.held);
		assertEquals(1, mw.gameState.getP2DamageZone().size(), "unblocked, the attacker's point lands");
	}

	// ---- Priming, in the Main Phase the CPU plays out -----------------------------------------

	@Test
	void theCpusMainPhasePrimesAndCastsBesideIt() throws Exception {
		MainWindow mw = p2sMainPhaseWith(0);
		CardData hugo = dealt("Hugo", "Earth", "Forward", 4, 8000, "Priming \"Titan\" -- 《Earth》");
		placeP2Forward(mw, hugo);
		for (int i = 0; i < 3; i++) placeP2Backup(mw, makeBackup("Aide " + i, "Earth", 1));
		CardData titan = dealt("Titan", "Earth", "Forward", 5, 9000, "When Hugo primes into Titan, draw 1 card.");
		for (CardData c : List.of(makeForward("A", "Ice", 9, 1000), makeForward("B", "Ice", 9, 1000), makeForward("C", "Ice", 9, 1000),
				makeForward("D", "Ice", 9, 1000), titan)) {
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2MainDeck().addLast(c);
		}
		CardData cast = makeForward("Cast", "Earth", 2, 5000);
		p2Holds(mw, cast, 0);

		ComputerPlayer cpu = new ComputerPlayer(mw);
		mw.opponent = cpu;
		onEdt(() -> cpu.doMainPhase(() -> { }));
		playOut(mw, () -> mw.p2ForwardCards.contains(cast) && mw.gameState.getStack().isEmpty(), "the CPU to cast");

		assertEquals(titan, mw.p2ForwardCards.get(mw.forwardSlotOf(false, hugo)));
		assertTrue(mw.gameLogText().contains("[P2] Primed: \"Hugo\" topped with \"Titan\""));
	}

	// ---- Readying: 17-138S Rosa ---------------------------------------------------------------

	/** 17-138S Rosa as printed: free, once a turn, activate a Forward or give one +1000 power. */
	private static CardData rosa() {
		return makeTextCard("Rosa", "Water", "Forward", 4, 8000, null,
				"《0》: Select 1 of the 2 following actions. If you control a Card Name Cecil, select up to 2 of the 2 "
				+ "following actions instead. You can only use this ability once per turn. [[br]] "
				+ "\"Choose 1 Forward. Activate it.\" [[br]] \"Choose 1 Forward. It gains +1000 power until the end of the turn.\"");
	}

	/** P2's Rosa, on the field since an earlier turn, dull when {@code dull}. */
	private static CardData p2Rosa(MainWindow mw, boolean dull) {
		CardData rosa = rosa();
		placeP2Forward(mw, rosa);
		int i = mw.p2ForwardCards.indexOf(rosa);
		mw.p2ForwardPlayedOnTurn.set(i, 0);
		if (dull) mw.p2ForwardStates.set(i, CardState.DULL);
		return rosa;
	}

	/** P2's Forward {@code name}, on the field since an earlier turn and dull. */
	private static CardData p2DullForward(MainWindow mw, String name, int power) {
		CardData f = p2Forward(mw, name, power);
		mw.p2ForwardStates.set(mw.p2ForwardCards.indexOf(f), CardState.DULL);
		return f;
	}

	private static CardState stateOf(MainWindow mw, CardData p2Forward) {
		return mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(p2Forward));
	}

	/** A Summon that breaks a dull Forward — 16-028C Shiva's wording. */
	private static CardData dullBreaker() {
		return makeSummon("Shiva", "Ice", 2, "Choose 1 dull Forward. Break it.");
	}

	@Test
	void rosasMenuOnlyReadiesOrBoosts() {
		CardData rosa = rosa();
		assertEquals(1, rosa.actionAbilities().size());
		assertTrue(ComputerPlayer.readiesOrBoostsOnly(rosa.actionAbilities().get(0), rosa));
		CardData sage = makeTextCard("Sage", "Water", "Forward", 4, 7000, null,
				"《0》: Choose 1 Forward. Activate it. You can only use this ability once per turn.");
		assertTrue(ComputerPlayer.readiesOrBoostsOnly(sage.actionAbilities().get(0), sage), "21-104C Sage");
		CardData mixed = makeTextCard("Mixed", "Water", "Forward", 4, 7000, null,
				"《0》: Select 1 of the 2 following actions. [[br]] \"Choose 1 Forward. Activate it.\" [[br]] \"Draw 1 card.\"");
		assertFalse(ComputerPlayer.readiesOrBoostsOnly(mixed.actionAbilities().get(0), mixed), "a draw is neither");
	}

	@Test
	void rosaKeepsHerAbilityWhenNoForwardIsDull() throws Exception {
		// The playtest: with every Forward active, she spent it before combat activating herself.
		// Attack Preparation, where the Main Phase sweep runs once more before the attack.
		MainWindow mw = p2sAttackPhase();
		mw.attackSubStep = 0;
		CardData rosa = p2Rosa(mw, false);

		assertTrue(cpuAttacks(mw));
		assertEquals(List.of(rosa), mw.p2DeclaredAttackers, "she attacked, with nothing spent first");
		assertFalse(mw.gameLogText().contains("Activates ability: Rosa"));
		assertFalse(mw.gameLogText().contains("Rosa's ability"));
	}

	@Test
	void rosaReadiesAFrozenForwardSoItCanAttack() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData frosted = p2DullForward(mw, "Frosted", 9000);
		mw.p2ForwardFrozen.set(mw.p2ForwardCards.indexOf(frosted), true);
		p2Rosa(mw, false);
		ComputerPlayer cpu = (ComputerPlayer) mw.opponent;

		boolean[] readied = { false };
		onEdt(() -> readied[0] = cpu.readyAnAttacker());
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "Rosa's ability to resolve");

		assertTrue(readied[0]);
		assertEquals(CardState.ACTIVE, stateOf(mw, frosted));
		assertTrue(mw.gameLogText().contains("[P2] Rosa's ability readies Frosted so it can attack"));
	}

	@Test
	void noForwardIsReadiedToAttackIntoABlockThatBreaksIt() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData frosted = p2DullForward(mw, "Frosted", 5000);
		p2Rosa(mw, false);
		p1Blocker(mw, "Blocker", 9000);
		ComputerPlayer cpu = (ComputerPlayer) mw.opponent;

		boolean[] readied = { true };
		onEdt(() -> readied[0] = cpu.readyAnAttacker());

		assertFalse(readied[0]);
		assertEquals(CardState.DULL, stateOf(mw, frosted));
	}

	@Test
	void asItsTurnEndsRosaReadiesAForwardToBlockOnYours() throws Exception {
		MainWindow mw = p2sAttackPhase();
		mw.gameState.advancePhase();
		CardData veteran = p2DullForward(mw, "Veteran", 9000);
		p2Rosa(mw, false);
		p1Blocker(mw, "Raider", 7000);
		ComputerPlayer cpu = (ComputerPlayer) mw.opponent;

		boolean[] readied = { false };
		onEdt(() -> readied[0] = cpu.readyABlockerAsTurnEnds());
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "Rosa's ability to resolve");

		assertTrue(readied[0]);
		assertEquals(CardState.ACTIVE, stateOf(mw, veteran));
		assertTrue(mw.gameLogText().contains("[P2] Rosa's ability readies Veteran so it can block on your turn"));
	}

	@Test
	void rosaKeepsHerAbilityWhileYouCouldChooseADullForward() throws Exception {
		MainWindow mw = p2sAttackPhase();
		mw.gameState.advancePhase();
		CardData veteran = p2DullForward(mw, "Veteran", 9000);
		p2Rosa(mw, false);
		p1HoldsRevealed(mw, dullBreaker());
		placeP1Backup(mw, makeBackup("Ally 1", "Ice", 1));
		placeP1Backup(mw, makeBackup("Ally 2", "Ice", 1));
		ComputerPlayer cpu = (ComputerPlayer) mw.opponent;

		boolean[] readied = { true };
		onEdt(() -> readied[0] = cpu.readyABlockerAsTurnEnds());

		assertFalse(readied[0]);
		assertEquals(CardState.DULL, stateOf(mw, veteran));
		assertTrue(mw.gameLogText().contains(
				"[P2] Keeps Rosa's ability: you could choose a dull Forward before the turn ends"));
	}

	@Test
	void aDullForwardActivatedBeforeYourSummonResolvesIsNoLongerItsTarget() throws Exception {
		// Rule 11.11.2, the rule Rosa's dodge rests on: a target no longer in the state the choice asked for is invalid.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2DullForward(mw, "Guard", 7000);
		CardData shiva = dullBreaker();
		onEdt(() -> {
			mw.gameState.getIdentity().put(shiva, true);
			mw.pushSummonOnStack(shiva, true, 0, 0, false, List.of(p2Slot(mw, guard)), true);
			mw.p2ForwardStates.set(mw.p2ForwardCards.indexOf(guard), CardState.ACTIVE);
			mw.resolveTopOfStack();
		});

		assertTrue(mw.p2ForwardCards.contains(guard));
		assertTrue(mw.gameLogText().contains("none of its targets remain, effect cancelled"));
	}

	/** {@code text}, cast on {@code target} by {@code isP1} in answer to what is on the Stack, resolves ahead of it. */
	private static void answeredWith(MainWindow mw, boolean isP1, String text, ForwardTarget target) {
		CardData answer = makeSummon("Answer", "Water", 1, text);
		mw.gameState.getIdentity().put(answer, isP1);
		mw.pushSummonOnStack(answer, isP1, 0, 0, false, List.of(target), true);
		mw.resolveTopOfStack();
	}

	private static String gains(int power) { return "Choose 1 Forward. It gains +" + power + " power until the end of the turn."; }

	private static String loses(int power) { return "Choose 1 Forward. It loses " + power + " power until the end of the turn."; }

	/** Whether P2's Forward of {@code power} is still there after P1's Summon reading {@code text} at it, and P2's {@code answer} first. */
	private static boolean outlives(int power, String text, String answer) throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2Forward(mw, "Guard", power);
		CardData aimed = makeSummon("Aimed", "Fire", 1, text);
		onEdt(() -> {
			mw.gameState.getIdentity().put(aimed, true);
			mw.pushSummonOnStack(aimed, true, 0, 0, false, List.of(p2Slot(mw, guard)), true);
			if (answer != null) answeredWith(mw, false, answer, p2Slot(mw, guard));
			while (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();
		});
		return mw.p2ForwardCards.contains(guard);
	}

	@Test
	void aForwardWhosePowerNoLongerFitsYourChoiceIsNoLongerItsTarget() throws Exception {
		// Rule 11.11.2 again. 6-069C Machinist's words, then 4-051H Alexander's.
		String upTo5000 = "Choose 1 Forward of power 5000 or less. Break it.";
		assertFalse(outlives(4000, upTo5000, null));
		assertTrue(outlives(4000, upTo5000, gains(3000)), "7000 power");
		assertFalse(outlives(4000, upTo5000, gains(1000)), "5000 is still within it");

		String from9000 = "Choose 1 Forward of power 9000 or more. Break it.";
		assertFalse(outlives(9000, from9000, null));
		assertTrue(outlives(9000, from9000, loses(3000)), "6000 power");
		assertFalse(outlives(10000, from9000, loses(1000)), "9000 is still within it");
	}

	@Test
	void morePowerSavesAForwardFromDamageButNotFromAPlainBreak() throws Exception {
		assertFalse(outlives(4000, "Choose 1 Forward. Deal it 4000 damage.", null));
		assertTrue(outlives(4000, "Choose 1 Forward. Deal it 4000 damage.", gains(3000)));
		assertFalse(outlives(4000, "Choose 1 Forward. Break it.", gains(3000)));
	}

	@Test
	void anAbilitysPowerLimitIsAskedAgainAsItResolves() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2Forward(mw, "Guard", 4000);
		CardData machinist = dealt("Machinist", "Earth", "Backup", 2, 0, "《Earth》《Earth》《1》《Dull》, put Machinist into the Break "
				+ "Zone: Choose 1 Forward of power 5000 or less. Break it.");
		onEdt(() -> {
			mw.gameState.getIdentity().put(machinist, true);
			mw.gameState.pushStack(new StackEntry(machinist, machinist.actionAbilities().get(0), true, 0, List.of(p2Slot(mw, guard))));
			answeredWith(mw, false, gains(3000), p2Slot(mw, guard));
			while (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();
		});

		assertTrue(mw.p2ForwardCards.contains(guard));
		assertTrue(mw.gameLogText().contains("none of its targets remain, effect cancelled"));
	}

	@Test
	void theOtherHalfOfAChoiceStillResolvesWhenAForwardOutgrowsIt() throws Exception {
		// Rule 11.11.2.1, on 23-016R Bahamut.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData weak = makeForward("Weak", "Water", 4, 9000), fallen = makeForward("Fallen", "Water", 3, 7000);
		placeP1Forward(mw, weak);
		mw.gameState.getIdentity().put(fallen, true);
		mw.gameState.getP1BreakZone().add(fallen);
		CardData bahamut = makeSummon("Bahamut", "Fire", 5, "Choose 1 Forward with 9000 power or less and up to 1 Forward in your "
				+ "opponent's Break Zone. Remove them from the game.");
		onEdt(() -> {
			mw.gameState.getIdentity().put(bahamut, false);
			mw.pushSummonOnStack(bahamut, false, 0, 0, false, null, false);
			answeredWith(mw, true, gains(1000), new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
			while (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();
		});

		assertEquals(List.of(weak), mw.p1ForwardCards, "10000 power is over 9000");
		assertEquals(List.of(fallen), mw.gameState.getP1RemovedFromGame());
	}

	@Test
	void aForwardReadiedOutOfOneHalfOfAChoiceIsNoLongerItsTarget() throws Exception {
		// 10-030H Shiva: each half asks a state of its own, and each is asked again.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData awake = makeForward("Awake", "Water", 4, 9000), asleep = makeForward("Asleep", "Water", 4, 9000);
		placeP1Forward(mw, awake);
		placeP1Forward(mw, asleep);
		mw.p1ForwardStates.set(1, CardState.DULL);
		CardData shiva = makeSummon("Shiva", "Ice", 4, "Choose 1 active Forward and 1 dull Forward. Dull the former and deal the "
				+ "latter 9000 damage.");
		onEdt(() -> {
			mw.gameState.getIdentity().put(shiva, false);
			mw.pushSummonOnStack(shiva, false, 0, 0, false, null, false);
			assertEquals(2, mw.gameState.peekStack().preSelectedTargets().size());
			mw.p1ForwardStates.set(1, CardState.ACTIVE);
			mw.resolveTopOfStack();
		});

		assertEquals(List.of(awake, asleep), mw.p1ForwardCards, "active, it was no dull Forward to damage");
		assertEquals(CardState.DULL, mw.p1ForwardStates.get(0), "the other half still resolved");
	}

	/** Whether 6-112H Shuyin, 7000 power, takes P1's 6000-power Forward once it has gained {@code its} power and he {@code his}. */
	private static boolean shuyinTakesIt(int its, int his) throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData prey = makeForward("Prey", "Fire", 3, 6000);
		placeP1Forward(mw, prey);
		CardData shuyin = dealt("Shuyin", "Water", "Forward", 5, 7000, "When Shuyin enters the field, choose 1 Forward with a power "
				+ "inferior to Shuyin's. You gain control of this Forward until the end of the turn.");
		onEdt(() -> {
			mw.gameState.getIdentity().put(shuyin, false);
			placeP2Forward(mw, shuyin);
			assertEquals(1, mw.gameState.getStack().size(), "his ability waits on the Stack");
			if (his > 0) answeredWith(mw, false, gains(his), p2Slot(mw, shuyin));
			if (its > 0) answeredWith(mw, true, gains(its), new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
			while (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();
		});
		return mw.p2ForwardCards.contains(prey);
	}

	@Test
	void aLimitSetByTheSourcesOwnPowerMovesWithIt() throws Exception {
		assertTrue(shuyinTakesIt(0, 0));
		assertFalse(shuyinTakesIt(1000, 0), "7000 is not inferior to 7000");
		assertTrue(shuyinTakesIt(1000, 1000), "7000 is inferior to 8000");
	}

	@Test
	void rosaReadiesTheDullForwardYourSummonChoseAndItFizzles() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData guard = p2DullForward(mw, "Guard", 7000);
		p2Rosa(mw, false);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, dullBreaker(), p2Slot(mw, guard));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.p2ForwardCards.contains(guard), "active, it was no dull Forward for Shiva to break");
		assertEquals(CardState.ACTIVE, stateOf(mw, guard));
		assertTrue(mw.gameLogText().contains("[P2] Answers Shiva — readies Guard with Rosa's ability out of its reach"));
	}

	@Test
	void rosaReadiesADullForwardToBlockYourAttacker() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 8000);
		CardData guard = p2DullForward(mw, "Guard", 9000);
		p2Rosa(mw, true);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameLogText().contains("[P2] Rosa's ability readies Guard so it can block Attacker"));
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker), "9000 breaks the 8000 attacker");
		assertTrue(mw.p2ForwardCards.contains(guard));
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
	}

	/**
	 * Sherlotta, dull, and 2-130C Astrologian beside 1 Water Backup: 《Water》《Water》《Dull》 activates a Forward
	 * only if she is broken for the second CP. Returns her.
	 */
	private static CardData readiesByBreakingSherlotta(MainWindow mw) {
		CardData sherlotta = dealt("Sherlotta", "Wind", "Backup", 2, 0,
				"If you pay a CP, you may put Sherlotta into the Break Zone to produce 1 CP of any Element. (You can dull Sherlotta to pay the CP.)");
		placeP2Backup(mw, sherlotta);
		mw.p2BackupStates[0] = CardState.DULL;
		placeP2Backup(mw, dealt("Astrologian", "Water", "Backup", 2, 0, "《Water》《Water》《Dull》: Choose 1 Forward. Activate it."));
		placeP2Backup(mw, makeBackup("Aide", "Water", 1));
		return sherlotta;
	}

	@Test
	void sherlottaBreaksToReadyABlockerWorthMoreThanSheIs() throws Exception {
		record Row(int attackerCost, int guardPower, int damage, boolean blocks) {}
		for (Row row : List.of(
				new Row(6, 9000, 0, true),
				new Row(2, 9000, 0, false),                                       // she is worth more than the attacker
				new Row(2, 9000, 6, true),                                        // the game is worth more than she is
				new Row(6, 5000, 6, true),                                        // even for a Forward the block breaks
				new Row(6, 5000, 3, false))) {
			MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
			mw.attackSubStep = 1;
			CardData attacker = makeForward("Attacker", "Water", row.attackerCost(), 8000);
			placeP1Forward(mw, attacker);
			mw.p1ForwardPlayedOnTurn.set(0, 0);
			p2DullForward(mw, "Guard", row.guardPower());
			CardData sherlotta = readiesByBreakingSherlotta(mw);
			for (int i = 0; i < row.damage(); i++) mw.gameState.getP2DamageZone().add(makeForward("Damage " + i, "Fire", 1, 1000));
			mw.opponent = new ScriptedCpu(mw);

			p1AttacksWith(mw);

			assertEquals(row.blocks(), mw.gameState.getP2BreakZone().contains(sherlotta), row.toString());
			assertEquals(row.blocks(), mw.gameLogText().contains("[P2] Astrologian's ability readies Guard so it can block Attacker"), row.toString());
			assertEquals(row.damage() + (row.blocks() ? 0 : 1), mw.gameState.getP2DamageZone().size(), row.toString());
		}
	}

	@Test
	void sherlottaBreaksToReadyTheForwardYourSummonChoseWhenItIsWorthMore() throws Exception {
		for (int cost : new int[] {6, 1}) {
			MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
			CardData guard = makeForward("Guard", "Fire", cost, 7000);
			placeP2Forward(mw, guard);
			mw.p2ForwardStates.set(0, CardState.DULL);
			CardData sherlotta = readiesByBreakingSherlotta(mw);
			mw.opponent = new ScriptedCpu(mw);

			p1CastsAt(mw, dullBreaker(), p2Slot(mw, guard));
			playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

			assertEquals(cost == 6, mw.p2ForwardCards.contains(guard), "cost " + cost);
			assertEquals(cost == 6, mw.gameState.getP2BreakZone().contains(sherlotta), "cost " + cost);
		}
	}

	@Test
	void rosasBoostSavesABlockerAnEvenTradeWouldBreak() throws Exception {
		// Rosa is dull, so the Guard blocks: 7000 against 7000, a trade chooseBlocker takes. +1000 wins it.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		CardData guard = p2Forward(mw, "Guard", 7000);
		p2Rosa(mw, true);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Rosa's ability to save Guard"));
		assertTrue(mw.p2ForwardCards.contains(guard));
		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
	}

	@Test
	void rosasBoostSavesTheCpusAttackerFromYourBlocker() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 7000);
		p2Rosa(mw, false);
		CardData blocker = p1Blocker(mw, "Blocker", 7500);

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Rosa's ability to save Striker"));
		assertTrue(mw.p2ForwardCards.contains(striker), "8000 survives 7500");
		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
	}

	// ---- 21-004L Cyan's Crystals: bought with spare Backups, spent where they break -----------

	private static final String CYAN_TEXT = "When Cyan enters the field, you may pay 《X》. When you do so, gain 《C》 "
			+ "for each CP paid as X. The maximum you can pay for 《X》 is 5.[[br]]   《C》: Cyan gains +3000 power "
			+ "until the end of the turn.[[br]]   《C》: Choose 1 Forward. Deal it 3000 damage.[[br]]   "
			+ "《C》《C》《C》《C》《C》: Deal 9000 damage to all the Forwards opponent controls.";

	private static CardData cyan() {
		return makeTextCard("Cyan", "Fire", "Forward", 3, 7000, "Samurai", CYAN_TEXT);
	}

	/** Cyan enters P2's field, her offer and its payoff resolve; returns the Crystals P2 gained. */
	private static int cyanArrives(MainWindow mw) {
		int before = mw.gameState.getP2Crystals();
		placeP2Forward(mw, cyan());
		mw.resolveTopOfStack();
		if (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();
		return mw.gameState.getP2Crystals() - before;
	}

	@Test
	void theCpuBuysCyansCrystalsWithTheBackupsItsNextPlayLeaves() {
		// Five Backups, two of them for the Forward it would cast next: three Crystals, not one.
		MainWindow mw = p2sMainPhaseWith(5);
		mw.opponent = new ComputerPlayer(mw);
		CardData next = makeForward("Next", "Fire", 2, 5000);
		p2Draws(mw, next);

		assertEquals(3, cyanArrives(mw));
		assertEquals(2, activeP2Backups(mw), "the two that cast Next");
		assertTrue(mw.gameState.getP2Hand().contains(next));
	}

	@Test
	void theCpuTurnsCyanDownWhenItsNextPlayNeedsEveryBackup() {
		MainWindow mw = p2sMainPhaseWith(2);
		mw.opponent = new ComputerPlayer(mw);
		p2Draws(mw, makeForward("Next", "Fire", 2, 5000));

		assertEquals(0, cyanArrives(mw));
		assertEquals(2, activeP2Backups(mw));
		assertTrue(mw.gameLogText().contains("no Backup to spare for 《X》"));
	}

	@Test
	void theCpuDiscardsNothingForCyansCrystals() {
		// No Backup at all. It used to discard a card for 2 CP and take two Crystals for it.
		MainWindow mw = p2sMainPhaseWith(0);
		mw.opponent = new ComputerPlayer(mw);
		p2Draws(mw, makeForward("Dear", "Fire", 7, 10000));

		assertEquals(0, cyanArrives(mw));
		assertEquals(1, mw.gameState.getP2Hand().size());
	}

	@Test
	void theBackupsHeldForABackAttackForwardBuyNoCrystals() {
		// HANDOFF-cpu-backlog.md item 11, on this payment: the three that cast the Ambusher on your
		// turn stay set aside.
		MainWindow mw = p2sMainPhaseWith(5);
		mw.opponent = new ComputerPlayer(mw);
		p2Draws(mw, ambusher());

		assertEquals(2, cyanArrives(mw));
		assertEquals(3, activeP2Backups(mw));
	}

	@Test
	void cyansCrystalsGoOnlyOnDamageThatBreaksSomething() {
		MainWindow mw = p2sMainPhaseWith(0);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData cyan = cyan();
		placeP2Forward(mw, cyan);
		mw.gameState.addP2Crystals(5);
		ActionAbility shot = cyan.actionAbilities().get(1), sweep = cyan.actionAbilities().get(2);
		placeP1Forward(mw, makeForward("Big", "Water", 5, 16000));

		assertTrue(cpu.p2HoldsAbility(shot, cyan, CardState.ACTIVE, -1),
				"3000 breaks nothing of 16000, nor do the five shots the Crystals buy");
		assertTrue(cpu.p2HoldsAbility(sweep, cyan, CardState.ACTIVE, -1), "nor does 9000");

		placeP1Forward(mw, makeForward("Small", "Water", 1, 3000));
		assertFalse(cpu.p2HoldsAbility(shot, cyan, CardState.ACTIVE, -1),
				"3000 breaks Small, and the sweep would break nothing more");
		assertFalse(cpu.p2HoldsAbility(sweep, cyan, CardState.ACTIVE, -1));
	}

	@Test
	void cyanKeepsHerCrystalsForTheSweepWhenItBreaksMore() {
		MainWindow mw = p2sMainPhaseWith(0);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData cyan = cyan();
		placeP2Forward(mw, cyan);
		mw.gameState.addP2Crystals(5);
		ActionAbility shot = cyan.actionAbilities().get(1);
		placeP1Forward(mw, makeForward("Small", "Water", 1, 3000));
		placeP1Forward(mw, makeForward("Other", "Water", 1, 3000));

		assertTrue(cpu.p2HoldsAbility(shot, cyan, CardState.ACTIVE, -1),
				"one Crystal on Small leaves four, short of the sweep that breaks both");

		mw.gameState.addP2Crystals(1);
		assertFalse(cpu.p2HoldsAbility(shot, cyan, CardState.ACTIVE, -1), "with six, both can be had");
	}

	/** Cyan with only her one-Forward shot, on P2's field and unable to attack this turn, and {@code crystals} Crystals. */
	private static CardData cyanWithShots(MainWindow mw, int crystals) {
		CardData shooter = makeTextCard("Cyan", "Fire", "Forward", 3, 7000, "Samurai",
				"《C》: Choose 1 Forward. Deal it 3000 damage.");
		placeP2Forward(mw, shooter);
		mw.p2ForwardPlayedOnTurn.set(mw.p2ForwardCards.indexOf(shooter), mw.gameState.getTurnNumber());
		mw.gameState.addP2Crystals(crystals);
		return shooter;
	}

	@Test
	void cyanShootsAForwardYouCannotSaveUntilItBreaks() throws Exception {
		// Three Crystals at 3000 a shot: no one shot breaks Nine, three together do. Wall would take
		// four, one more than there are, so every shot goes at Nine.
		MainWindow mw = p2sAttackPhase();
		mw.attackSubStep = 0;
		cyanWithShots(mw, 3);
		CardData nine = p1Blocker(mw, "Nine", 9000);
		CardData wall = p1Blocker(mw, "Wall", 12000);
		boolean[] over = { false };

		onEdt(() -> ((ComputerPlayer) mw.opponent).doAttackPhase(() -> over[0] = true));
		playOut(mw, () -> over[0], "the CPU's Attack Phase to end");

		assertTrue(mw.gameState.getP1BreakZone().contains(nine));
		assertEquals(0, mw.gameState.getP2Crystals());
		assertEquals(0, (int) mw.p1ForwardDamage.get(mw.p1ForwardCards.indexOf(wall)));
		assertTrue(mw.gameLogText().contains("(3 shots break Nine)"));
	}

	@Test
	void cyanHoldsHerShotsWhenTheyCannotAddUpToABreak() {
		MainWindow mw = p2sMainPhaseWith(0);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData cyan = cyanWithShots(mw, 2);
		placeP1Forward(mw, makeForward("Nine", "Water", 5, 9000));

		assertTrue(cpu.p2HoldsAbility(cyan.actionAbilities().get(0), cyan, CardState.ACTIVE, -1), "two shots make 6000");
	}

	/** The shots Cyan, with three Crystals, would plan at your 9000 Nine once {@code board} is set up. */
	private static ComputerPlayer.Shots shotsAtNine(Consumer<MainWindow> board) {
		MainWindow mw = p2sMainPhaseWith(0);
		CardData cyan = cyanWithShots(mw, 3);
		placeP1Forward(mw, makeForward("Nine", "Water", 5, 9000));
		board.accept(mw);
		return new ComputerPlayer(mw).shotsBreakTogether(cyan.actionAbilities().get(0), cyan);
	}

	@Test
	void cyanPlansNoShotsYourBoardCouldStop() {
		assertEquals(3, shotsAtNine(mw -> {}).count());
		assertNull(shotsAtNine(mw -> placeP1Backup(mw, makeTextCard("Guardian", "Water", "Backup", 2, 0, null,
				"《Dull》: Choose 1 Forward you control. It gains +2000 power until the end of the turn."))),
				"a face-up boost lifts Nine out of reach after the first shot");
		assertNull(shotsAtNine(mw -> placeP1Backup(mw, makeTextCard("Sniper", "Water", "Backup", 2, 0, null,
				"《Dull》: Choose 1 Forward. Deal it 8000 damage."))),
				"a face-up removal breaks Cyan before her last shot");
		assertNull(shotsAtNine(mw -> placeP1Backup(mw, makeTextCard("Warden", "Water", "Backup", 2, 0, null,
				"《Dull》: Choose 1 action ability. Cancel its effect."))),
				"a face-up cancel stops a shot");
		assertNull(shotsAtNine(mw -> placeP1Backup(mw, makeTextCard("Keeper", "Water", "Backup", 2, 0, null,
				"《Dull》: Choose 1 ability that is choosing only 1 Forward you control. Cancel its effect."))),
				"so does one that cancels only what chooses your own Forward");
		assertEquals(3, shotsAtNine(mw -> placeP1Backup(mw, makeTextCard("Idle", "Water", "Backup", 2, 0, null,
				"《Dull》: Choose 1 Summon. Cancel its effect."))).count(),
				"a cancel that reaches only Summons leaves the shots alone");
		assertNull(shotsAtNine(mw -> mw.nullifyAbilityDmgSet.add(mw.p1ForwardCards.get(0))),
				"a damage shield already stands on Nine");
	}

	@Test
	void cyanReadsOnlyTheCardsYouHaveShownHer() {
		// A boost in your hand would save Nine; the CPU does not know it is there until you show it.
		MainWindow mw = p2sMainPhaseWith(0);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData cyan = cyanWithShots(mw, 3);
		ActionAbility shot = cyan.actionAbilities().get(0);
		placeP1Forward(mw, makeForward("Nine", "Water", 5, 9000));
		CardData boost = makeSummon("Boost", "Water", 1,
				"Choose 1 Forward you control. It gains +5000 power until the end of the turn.");
		for (CardData c : List.of(boost, makeForward("Other", "Water", 2, 5000))) {
			mw.gameState.getIdentity().put(c, true);
			mw.gameState.getP1Hand().add(c);
		}

		assertFalse(cpu.p2HoldsAbility(shot, cyan, CardState.ACTIVE, -1), "unseen, it is no reason to hold");

		mw.noteShownInHand(true, List.of(boost));
		assertTrue(cpu.p2HoldsAbility(shot, cyan, CardState.ACTIVE, -1), "shown, it could undo every shot before it");
	}

	// ---- A Summon lent on P1's turn, for that turn ---------------------------------------------

	/** P1's {@code phase}, with {@code summon} in P2's Break Zone and leave for P2 to cast it for nothing this turn. */
	private static MainWindow lentAt(GameState.GamePhase phase, CardData summon) {
		MainWindow mw = p1sTurnAt(phase);
		mw.gameState.getIdentity().put(summon, false);
		mw.gameState.getP2BreakZone().add(summon);
		mw.registerBorrowedPlayable(false, summon,
				new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, true, true, true));
		return mw;
	}

	/** P2's Kefka (19-057L), with {@code summons} in its Break Zone, is broken in P1's {@code phase}. */
	private static MainWindow kefkaFallsAt(GameState.GamePhase phase, CardData... summons) throws Exception {
		MainWindow mw = p1sTurnAt(phase);
		for (CardData s : summons) {
			mw.gameState.getIdentity().put(s, false);
			mw.gameState.getP2BreakZone().add(s);
		}
		placeP2Forward(mw, dealt("Kefka", "Ice", "Forward", 7, 9000, "When Kefka is put from the field into the Break "
				+ "Zone, choose 1 Summon of cost 4 or less in your Break Zone. You may cast it without paying the cost. "
				+ "If you cast it, remove that Summon from the game after use instead of putting it in the Break Zone."));
		return mw;
	}

	private static void kefkaBreaks(MainWindow mw) throws Exception {
		onEdt(() -> {
			mw.breakP2Forward(0);
			while (!mw.gameState.getStack().isEmpty()) mw.resolveTopOfStack();
		});
	}

	@Test
	void aFreeSummonGivenOnYourTurnIsCastBeforeTheTurnEnds() throws Exception {
		CardData asura = makeSummon("Asura", "Ice", 2, "Draw 1 card.");
		MainWindow mw = lentAt(GameState.GamePhase.MAIN_2, asura);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertEquals(1, mw.gameState.getP2Hand().size(), "the Asura drew");
		assertFalse(mw.gameState.getP2BreakZone().contains(asura));
		assertTrue(mw.gameState.getP2PermanentRfp().contains(asura), "removed from the game after use");
	}

	@Test
	void aFreeSummonGivenOnYourTurnBreaksYourNextAttacker() throws Exception {
		CardData bolt = bolt();
		MainWindow mw = lentAt(GameState.GamePhase.ATTACK, bolt);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 7000);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker));
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
		assertTrue(mw.gameState.getP2PermanentRfp().contains(bolt));
	}

	@Test
	void aFreeSummonWithNothingToHitStaysInTheBreakZone() throws Exception {
		CardData bolt = bolt();
		MainWindow mw = lentAt(GameState.GamePhase.MAIN_2, bolt);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertTrue(mw.gameState.getP2BreakZone().contains(bolt));
		assertTrue(mw.bzPlayableP2.isEmpty(), "and the permission lapsed with the turn");
	}

	@Test
	void kefkaCastsTheSummonItCanUseAsHeFalls() throws Exception {
		CardData bolt = bolt();
		CardData asura = makeSummon("Asura", "Ice", 2, "Draw 1 card.");
		CardData big = makeSummon("Big Bolt", "Fire", 4, "Choose 1 Forward opponent controls. Deal it 9000 damage.");
		MainWindow mw = kefkaFallsAt(GameState.GamePhase.MAIN_2, bolt, asura, big);
		mw.opponent = new ScriptedCpu(mw);
		kefkaBreaks(mw);
		assertEquals(List.of(asura), mw.gameState.getP2PermanentRfp(), "no Forward for either Bolt");
		assertEquals(1, mw.gameState.getP2Hand().size(), "the Asura drew");

		MainWindow facing = kefkaFallsAt(GameState.GamePhase.MAIN_2, bolt, asura, big);
		facing.opponent = new ScriptedCpu(facing);
		placeP1Forward(facing, makeForward("Target", "Water", 3, 7000));
		kefkaBreaks(facing);
		assertEquals(List.of(big), facing.gameState.getP2PermanentRfp(), "the dearest it can use");
		assertTrue(facing.p1ForwardCards.isEmpty(), "and it broke the Target");
	}

	@Test
	void kefkaLeavesASummonWithNothingToHitWhereItIs() throws Exception {
		CardData bolt = bolt();
		MainWindow mw = kefkaFallsAt(GameState.GamePhase.MAIN_2, bolt);
		mw.opponent = new ScriptedCpu(mw);
		kefkaBreaks(mw);
		assertTrue(mw.gameState.getP2BreakZone().contains(bolt));
		assertTrue(mw.bzPlayableP2.isEmpty(), "\"You may cast it\" is now or never");
	}

	@Test
	void onItsOwnTurnTheCpuHoldsAFreeSummonUntilThereIsATarget() {
		MainWindow mw = new MainWindow();
		CardData bolt = bolt();
		mw.gameState.getIdentity().put(bolt, false);
		mw.gameState.getP2BreakZone().add(bolt);
		mw.registerBorrowedPlayable(false, bolt,
				new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, true, true, true));
		ComputerPlayer cpu = new ComputerPlayer(mw);
		assertFalse(cpu.tryP2BzPlay());
		assertTrue(mw.bzPlayableP2.containsKey(bolt));
		placeP1Forward(mw, makeForward("Target", "Water", 3, 7000));
		assertTrue(cpu.tryP2BzPlay());
	}

	// =========================================================================================
	// A Forward whose damage another card takes (Daisy 18-060H, Tidus 26-112H), as the CPU plans
	// battles: it outlives any blow and strikes back at a First Strike, and what its side stands to
	// lose is the card that takes the damage.
	// =========================================================================================

	/** Daisy 18-060H, dull so that she neither attacks nor blocks herself. */
	private static CardData daisy(MainWindow mw, boolean isP1, int cost, int power) {
		CardData d = makeTextCard("Daisy", "Earth", "Forward", cost, power, null,
				"If a Forward you control other than Daisy is dealt damage, the damage is dealt to Daisy instead.");
		if (isP1) { placeP1Forward(mw, d); mw.p1ForwardStates.set(mw.p1ForwardCards.indexOf(d), CardState.DULL); }
		else      { placeP2Forward(mw, d); mw.p2ForwardStates.set(mw.p2ForwardCards.indexOf(d), CardState.DULL); }
		return d;
	}

	private static String holdOfTheFirst(MainWindow mw) {
		return new ComputerPlayer(mw).weighAttack(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD),
				mw.p2ForwardCards.get(0)).hold();
	}

	@Test
	void anEvenAttackIntoABlockerDaisyCoversIsNoTrade() {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 9000);
		p1Blocker(mw, "Blocker", 9000);
		assertNull(holdOfTheFirst(mw), "3 for 3 is a trade it takes");

		daisy(mw, true, 3, 12000);
		assertEquals("Striker: Blocker would block and break it", holdOfTheFirst(mw));
	}

	@Test
	void anAttackerDaisyCoversRisksDaisyAndNotItself() {
		for (int power : new int[] { 8000, 12000 }) {
			MainWindow mw = p2sAttackPhase();
			p2Forward(mw, "Striker", 5000);
			p1Blocker(mw, "Blocker", 9000);
			daisy(mw, false, 3, power);

			assertEquals(power == 12000 ? null : "Striker: Blocker would block and break Daisy, which takes its damage",
					holdOfTheFirst(mw));
		}
	}

	@Test
	void aPartyDaisyCoversRisksDaisyAlone() {
		for (int power : new int[] { 0, 8000, 9000 }) {
			MainWindow mw = p2sAttackPhase();
			p2Forward(mw, "Member A", 3000);
			p2Forward(mw, "Member B", 3000);
			p1Blocker(mw, "Blocker", 8000);
			if (power > 0) daisy(mw, false, 3, power);

			assertEquals(power == 0 ? "Blocker would break Member A and Member B and survive"
					: power == 8000 ? "Blocker would break Daisy and survive" : null,
					new ComputerPlayer(mw).partyLossReason(List.of(0, 1)));
		}
	}

	/** The block the CPU makes of P1's 7000 attacker with its Guard, given {@code setUp}; {@code null} for none. */
	private static ForwardTarget guardsBlock(int guardPower, Consumer<MainWindow> setUp) {
		MainWindow mw = new MainWindow();
		p1Attacker(mw, 7000);
		p2Forward(mw, "Guard", guardPower);
		setUp.accept(mw);
		return new ComputerPlayer(mw).chooseBlocker(7000, new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
	}

	@Test
	void theCpuBlocksBehindADaisyThatLivesThroughIt() {
		ForwardTarget guard = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		assertNull(guardsBlock(3000, mw -> { }), "3000 falls to 7000");
		assertEquals(guard, guardsBlock(3000, mw -> daisy(mw, false, 3, 8000)), "8000 takes the 7000");
		assertNull(guardsBlock(3000, mw -> daisy(mw, false, 3, 7000)), "Daisy for nothing");
		assertNull(guardsBlock(9000, mw -> daisy(mw, false, 9, 7000)), "a 9-cost Daisy for the attacker");
		assertEquals(guard, guardsBlock(9000, mw -> daisy(mw, false, 1, 7000)), "a 1-cost one");
	}

	@Test
	void theCpuMakesNoEvenBlockOfAnAttackerDaisyCovers() {
		assertNotNull(guardsBlock(7000, mw -> { }), "7000 for 7000 is a trade");
		assertNull(guardsBlock(7000, mw -> daisy(mw, true, 3, 12000)), "the Guard for nothing");
		assertNotNull(guardsBlock(8000, mw -> daisy(mw, true, 3, 12000)), "8000 survives it all the same");
	}

	@Test
	void noTrickIsSpentOnABlockerWhoseDamageDaisyTakes() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 7000);
		p2Forward(mw, "Guard", 7000);
		CardData daisy = daisy(mw, false, 1, 7000);
		placeP2Backup(mw, makeTextCard("Drillmaster", "Fire", "Backup", 2, 0, null,
				"《Dull》: Choose 1 Forward you control. It gains +1000 power until the end of the turn."));
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertFalse(mw.p2ForwardCards.contains(daisy), "the trade was made");
		assertFalse(mw.gameLogText().contains("Combat trick"), "+1000 on the Guard does not save Daisy");
	}

	@Test
	void theCpuBlocksAPartyDaisyCoversOnlyWhenItCouldBreakDaisy() {
		for (int power : new int[] { 5000, 9000 }) {
			MainWindow mw = new MainWindow();
			p1Attacker(mw, 3000);
			p1Blocker(mw, "Member B", 3000);
			daisy(mw, true, 3, power);
			p2Forward(mw, "Guard", 5000);
			List<Integer> chosen = new ArrayList<>();
			new ComputerPlayer(mw).requestPartyBlocker(List.of(0, 1), 6000, false, chosen::add);
			assertEquals(power == 5000 ? 0 : null, chosen.get(0), "Daisy " + power);
		}
	}

	@Test
	void theCpusSpreadGoesToWhoeverTakesTheDamage() {
		// Yuna's 2000 is Tidus's 9000, out of reach: the 6000 finishes the Ally first.
		MainWindow mw = new MainWindow();
		p1Blocker(mw, "Yuna", 2000);
		p1Blocker(mw, "Ally", 5000);
		assertEquals(Map.of(0, 2000, 1, 4000), mw.p2AiBuildDamageMap(List.of(0, 1), 6000));

		placeP1Forward(mw, makeTextCard("Tidus", "Water", "Forward", 5, 9000, null,
				"If a Card Name Yuna Forward you control is dealt damage, the damage is dealt to Tidus instead."));
		assertEquals(Map.of(1, 5000, 0, 1000), mw.p2AiBuildDamageMap(List.of(0, 1), 6000));
	}

	@Test
	void aBlockerDaisyCoversHoldsOffAttackAfterAttack() {
		for (boolean covered : new boolean[] { false, true }) {
			MainWindow mw = p2sAttackPhase();
			for (int i = 0; i < 6; i++) mw.gameState.getP2DamageZone().add(makeForward("Damage", "Fire", 1, 1000));
			p1Blocker(mw, "Attacker A", 5000);
			p1Blocker(mw, "Attacker B", 5000);
			p2Forward(mw, "Guard", 4000);
			if (covered) daisy(mw, false, 3, 11000);
			assertEquals(!covered, new ComputerPlayer(mw).p1ForcesLethalNextTurn(
					mw.p2ForwardCards.subList(1, mw.p2ForwardCards.size())), "covered: " + covered);
		}
	}

	// ---- Aiming Summons and abilities at one ---------------------------------------------------

	/** The names of what the CPU picks for {@code text}, as it would when the effect is put on the Stack. */
	private static List<String> aims(MainWindow mw, String text) {
		CardData source = makeSummon("Aimed", "Fire", 1, text);
		return ActionResolver.preSelectTargets(text, source, 0, mw.buildGameContext(false)).stream()
				.map(t -> mw.fieldCardAt(t.isP1(), t.zone(), t.idx()).name()).toList();
	}

	@Test
	void damageIsAimedByWhatItBreaksBehindDaisy() {
		// Small falls to 5000 only while it takes its own damage.
		String shot = "Choose 1 active Forward opponent controls. Deal it 5000 damage.";
		for (int i = 0; i < 8; i++) {   // ties are left to chance
			MainWindow mw = new MainWindow();
			p1Blocker(mw, "Small", 3000);
			p1Blocker(mw, "Big", 9000);
			assertEquals(List.of("Small"), aims(mw, shot));

			CardData daisy = daisy(mw, true, 3, 5000);
			mw.p1ForwardStates.set(mw.p1ForwardCards.indexOf(daisy), CardState.ACTIVE);
			assertEquals(List.of("Daisy"), aims(mw, shot), "she is what it breaks, so it is aimed at her");
		}
	}

	@Test
	void powerLossIsAimedAtTheForwardItselfWhoeverTakesItsDamage() {
		for (int i = 0; i < 8; i++) {
			MainWindow mw = new MainWindow();
			p1Blocker(mw, "Small", 3000);
			p1Blocker(mw, "Big", 9000);
			daisy(mw, true, 3, 12000);
			assertEquals(List.of("Small"), aims(mw,
					"Choose 1 Forward opponent controls. It loses 5000 power until the end of the turn."));
		}
	}

	@Test
	void twoHitsThatOnlyTogetherBreakDaisyBothGoHerWay() {
		MainWindow mw = new MainWindow();
		p1Blocker(mw, "Yuna", 9000);
		p1Blocker(mw, "Wall", 12000);
		placeP1Forward(mw, makeTextCard("Tidus", "Water", "Forward", 5, 7000, null,
				"If a Card Name Yuna Forward you control is dealt damage, the damage is dealt to Tidus instead."));
		for (int i = 0; i < 8; i++)
			assertEquals(List.of("Tidus", "Yuna"), aims(mw, "Choose 2 Forwards opponent controls. Deal them 4000 damage."));
	}

	@Test
	void damageIsNotAimedWhereItWouldComeBack() {
		// 22-037R Alexander on Small: 5000 at it would break the CPU's own Striker.
		for (int i = 0; i < 8; i++) {
			MainWindow mw = new MainWindow();
			p1Blocker(mw, "Small", 3000);
			p1Blocker(mw, "Big", 9000);
			p2Forward(mw, "Striker", 5000);
			alexander(mw, true, 0, 0);
			assertEquals(List.of("Big"), aims(mw, "Choose 1 Forward opponent controls. Deal it 5000 damage."));
		}
	}

	@Test
	void aSummonWhoseDamageCouldOnlyComeBackIsNotCast() {
		MainWindow mw = new MainWindow();
		p1Blocker(mw, "Small", 3000);
		p2Forward(mw, "Striker", 5000);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		assertTrue(cpu.summonHasSomethingToHit(bolt()));
		alexander(mw, true, 0, 0);
		assertFalse(cpu.summonHasSomethingToHit(bolt()));
		assertTrue(cpu.summonHasSomethingToHit(makeSummon("Break", "Fire", 1,
				"Choose 1 Forward opponent controls. Break it.")), "a break is not damage");
	}

	@Test
	void damageThatOnlyDaisyWouldTakeDoesNotStopHerSidesAttacker() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 7000);
		CardData daisy = daisy(mw, true, 3, 5000);
		CardData bolt = bolt();
		p2Holds(mw, bolt, 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.p1ForwardCards.contains(daisy), "breaking her would not have stopped the attack");
		assertEquals(1, mw.gameState.getP2DamageZone().size());
	}

	@Test
	void asYourTurnEndsTheCpuCountsDaisyForTheForwardsSheCovers() throws Exception {
		// Dear, at 8000, would fall to the 9000 but for Daisy: it is her the Bolt breaks.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		CardData dear = makeForward("Dear", "Water", 5, 8000);
		placeP1Forward(mw, dear);
		CardData daisy = daisy(mw, true, 3, 9000);
		p2Holds(mw, bolt(), 1);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn to begin");
		onEdt(() -> mw.gameState.setP1GameOver(true));

		assertTrue(mw.gameState.getP1BreakZone().contains(daisy));
		assertTrue(mw.p1ForwardCards.contains(dear));
		assertTrue(mw.gameLogText().contains("[P2] Removal — Bolt breaks Daisy before P2's turn"));
	}

	@Test
	void theCpuShieldsItsDaisyAndNotTheForwardYouAimedAt() throws Exception {
		for (int power : new int[] { 9000, 10000 }) {
			MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
			CardData guard = p2Forward(mw, "Guard", 7000);
			CardData daisy = daisy(mw, false, 3, power);
			p2Holds(mw, makeSummon("Veil", "Fire", 1,
					"Choose 1 Forward. During this turn, the next damage dealt to it becomes 0 instead."), 1);
			mw.opponent = new ScriptedCpu(mw);

			p1CastsAt(mw, p1Bolt(), p2Slot(mw, guard));
			playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

			assertTrue(mw.p2ForwardCards.containsAll(List.of(guard, daisy)));
			assertEquals(power == 9000, mw.gameLogText().contains("[P2] Answers Thunder — shields Daisy with Veil"),
					"at 10000 she lives through it");
		}
	}

	@Test
	void aSweepIsAddedUpOnDaisy() {
		// 9000 to each breaks neither Forward behind her, and one hit would not break her; two do.
		MainWindow mw = p2sMainPhaseWith(0);
		ComputerPlayer cpu = new ComputerPlayer(mw);
		CardData cyan = cyan();
		placeP2Forward(mw, cyan);
		mw.gameState.addP2Crystals(5);
		ActionAbility shot = cyan.actionAbilities().get(1), sweep = cyan.actionAbilities().get(2);
		placeP1Forward(mw, makeForward("Small", "Water", 1, 3000));
		daisy(mw, true, 3, 16000);

		assertTrue(cpu.p2HoldsAbility(shot, cyan, CardState.ACTIVE, -1), "3000 at Small is dealt to Daisy");
		assertFalse(cpu.p2HoldsAbility(sweep, cyan, CardState.ACTIVE, -1), "18000 is");
		assertEquals(List.of(new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)), mw.damageResolver.sweepBreaks(
				List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD),
						new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)), 9000));
	}

	// ---- Alexander 22-037R: "the next damage dealt to the former is dealt to the latter instead" ----

	/** {@code isP1}'s Alexander: the next damage dealt to its Forward {@code former} is dealt to the opponent's {@code latter}. */
	private static void alexander(MainWindow mw, boolean isP1, int former, int latter) {
		mw.buildGameContext(isP1).redirectNextIncomingDamage(new ForwardTarget(isP1, former, ForwardTarget.CardZone.FORWARD),
				new ForwardTarget(!isP1, latter, ForwardTarget.CardZone.FORWARD));
	}

	@Test
	void theCpuDoesNotAttackIntoABlockerThatTurnsItsDamageBack() {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 9000);
		p2Forward(mw, "Other", 8000);
		p1Blocker(mw, "Blocker", 2000);
		assertNull(holdOfTheFirst(mw), "2000 is no match for 9000");

		alexander(mw, true, 0, 0);
		assertEquals("Striker: Blocker would block and break it", holdOfTheFirst(mw));

		alexander(mw, true, 0, 1);
		assertEquals("Striker: Blocker would block and break Other, which takes the damage it deals", holdOfTheFirst(mw));
	}

	@Test
	void theCpusAttackerThatTurnsDamageBackFearsNoBlocker() {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 2000);
		p1Blocker(mw, "Blocker", 9000);
		assertNotNull(holdOfTheFirst(mw));
		alexander(mw, false, 0, 0);
		assertNull(holdOfTheFirst(mw));
	}

	@Test
	void aPartyDoesNotAttackIntoABlockerThatTurnsItsBlowBack() {
		for (int latter = 0; latter < 3; latter++) {
			MainWindow mw = p2sAttackPhase();
			p2Forward(mw, "Member A", 5000);
			p2Forward(mw, "Member B", 5000);
			p2Forward(mw, "Bystander", 5000);
			p1Blocker(mw, "Blocker", 1000);
			ComputerPlayer cpu = new ComputerPlayer(mw);
			assertNull(cpu.partyLossReason(List.of(0, 1)));
			alexander(mw, true, 0, latter);
			assertEquals("Blocker would break " + mw.p2ForwardCards.get(latter).name() + " and survive",
					cpu.partyLossReason(List.of(0, 1)));
		}
	}

	@Test
	void theCpuBlocksWithTheForwardThatTurnsTheAttackBack() {
		ForwardTarget guard = new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD);
		assertEquals(guard, guardsBlock(1000, mw -> {
			p2Forward(mw, "Big", 8000);
			alexander(mw, false, 0, 0);
		}), "ahead of the 8000 that would survive");
		assertNull(guardsBlock(9000, mw -> alexander(mw, true, 0, 0)), "its own 9000 would come back on the Guard");
	}

	@Test
	void theCpuBlocksAPartyWithTheForwardThatTurnsItsBlowBack() {
		MainWindow mw = new MainWindow();
		p1Attacker(mw, 5000);
		p1Blocker(mw, "Member B", 5000);
		p2Forward(mw, "Guard", 1000);
		p2Forward(mw, "Big", 9000);
		alexander(mw, false, 0, 1);
		List<Integer> chosen = new ArrayList<>();
		new ComputerPlayer(mw).requestPartyBlocker(List.of(0, 1), 10000, false, chosen::add);
		assertEquals(List.of(0), chosen);
	}

	@Test
	void theCpuShieldsTheForwardYourOwnShotWouldBeTurnedOnto() throws Exception {
		// P1 aims at its own Forward, whose damage Alexander deals to the CPU's Guard.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		p1Blocker(mw, "Lure", 9000);
		CardData guard = p2Forward(mw, "Guard", 7000);
		alexander(mw, true, 0, 0);
		p2Holds(mw, makeSummon("Veil", "Fire", 1,
				"Choose 1 Forward. During this turn, the next damage dealt to it becomes 0 instead."), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, makeSummon("Thunder", "Lightning", 2, "Choose 1 Forward. Deal it 9000 damage."),
				new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.p2ForwardCards.contains(guard));
		assertTrue(mw.gameLogText().contains("[P2] Answers Thunder — shields Guard with Veil"));
	}

	// ---- The CPU's own Alexander: kept for a battle, or for damage of yours ----------------------

	private static CardData alexanderCard() {
		return makeSummon("Alexander", "Fire", 1, "Choose 1 Forward you control and 1 Forward opponent controls. During "
				+ "this turn, the next damage dealt to the former is dealt to the latter instead. If the CP paid to cast "
				+ "Alexander was only produced by Backups, also draw 1 card.");
	}

	@Test
	void theCpuNeverCastsAlexanderInItsMainPhase() {
		for (boolean canAttack : new boolean[] { true, false }) {
			MainWindow mw = p2sMainPhaseWith(3);
			p2Forward(mw, "Striker", 7000);
			if (!canAttack) mw.p2ForwardPlayedOnTurn.set(0, mw.gameState.getTurnNumber());
			p1Blocker(mw, "Blocker", 8000);
			CardData alexander = alexanderCard();
			p2Draws(mw, alexander);
			ComputerPlayer cpu = new ComputerPlayer(mw);

			assertEquals(canAttack, cpu.heldTrick() != null, "with a Backup set aside while there is an attack to make");
			assertFalse(cpu.castFromHandIfAble());
			assertTrue(mw.gameState.getP2Hand().contains(alexander));
		}
	}

	@Test
	void theCpuBlocksAndTurnsYourAttackBackOnTheAttacker() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 9000);
		CardData bystander = makeForward("Bystander", "Water", 9, 9000);
		placeP1Forward(mw, bystander);
		CardData guard = p2Forward(mw, "Guard", 1000);
		CardData dear = dullDear(mw);
		p2Holds(mw, alexanderCard(), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1AttacksWith(mw);

		assertTrue(mw.gameState.getP1BreakZone().contains(attacker), "by its own 9000");
		assertTrue(mw.p1ForwardCards.contains(bystander));
		assertTrue(mw.p2ForwardCards.containsAll(List.of(guard, dear)));
		assertTrue(mw.gameState.getP2DamageZone().isEmpty());
		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Alexander so Guard can block Attacker and survive"));
	}

	/** A dearer Forward of the CPU's that cannot block: the shield picker's own choice for the former. */
	private static CardData dullDear(MainWindow mw) {
		CardData dear = makeForward("Dear", "Fire", 9, 2000);
		placeP2Forward(mw, dear);
		mw.p2ForwardStates.set(mw.p2ForwardCards.indexOf(dear), CardState.DULL);
		return dear;
	}

	@Test
	void theCpuSavesItsAttackerByTurningYourBlockBack() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 2000);
		CardData dear = dullDear(mw);
		CardData blocker = p1Blocker(mw, "Blocker", 9000);
		CardData bystander = makeForward("Bystander", "Water", 9, 9000);
		placeP1Forward(mw, bystander);
		p2Holds(mw, alexanderCard(), 1);
		CardData top = makeForward("Top", "Water", 1, 1000);
		mw.gameState.getIdentity().put(top, false);
		mw.gameState.getP2MainDeck().addFirst(top);
		mw.gameState.getP2MainDeck().add(makeForward("Next", "Water", 1, 1000));

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertTrue(mw.gameLogText().contains("[P2] Combat trick — Alexander to save Striker"));
		assertTrue(mw.p2ForwardCards.containsAll(List.of(striker, dear)));
		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
		assertTrue(mw.p1ForwardCards.contains(bystander));
		assertTrue(mw.gameState.getP2Hand().contains(top), "Alexander was paid for with Backups only");
	}

	@Test
	void holdingAlexanderTheCpuAttacksIntoABiggerBlocker() {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 2000);
		p1Blocker(mw, "Blocker", 9000);
		assertNotNull(holdOfTheFirst(mw));
		p2Holds(mw, alexanderCard(), 1);
		assertNull(holdOfTheFirst(mw));
	}

	@Test
	void theCpuTurnsYourDamageOntoTheDearestForwardItBreaks() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		CardData cheap = makeForward("Cheap", "Water", 2, 5000), dear = makeForward("Dearer", "Water", 5, 9000),
				tooBig = makeForward("Too Big", "Water", 7, 10000);
		for (CardData c : List.of(cheap, dear, tooBig)) placeP1Forward(mw, c);
		CardData guard = p2Forward(mw, "Guard", 7000);
		p2Holds(mw, alexanderCard(), 1);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, p1Bolt(), p2Slot(mw, guard));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.gameLogText().contains("[P2] Answers Thunder — turns the damage from Guard onto Dearer with Alexander"));
		assertTrue(mw.gameState.getP1BreakZone().contains(dear));
		assertTrue(mw.p1ForwardCards.containsAll(List.of(cheap, tooBig)));
		assertTrue(mw.p2ForwardCards.contains(guard));
	}

	@Test
	void alexanderIsKeptFromABreakItCannotStop() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_1);
		p1Blocker(mw, "Theirs", 5000);
		CardData guard = p2Forward(mw, "Guard", 7000);
		CardData alexander = alexanderCard();
		p2Holds(mw, alexander, 1);
		mw.opponent = new ScriptedCpu(mw);

		p1CastsAt(mw, makeSummon("Odin", "Lightning", 2, "Choose 1 Forward opponent controls. Break it."), p2Slot(mw, guard));
		playOut(mw, () -> mw.gameState.getStack().isEmpty(), "the Stack to empty");

		assertTrue(mw.gameState.getP2Hand().contains(alexander));
	}

	@Test
	void anAlexanderYouHaveShownKeepsTheCpuFromAttacking() {
		MainWindow mw = p2sAttackPhase();
		p2Forward(mw, "Striker", 9000);
		p1Blocker(mw, "Blocker", 2000);
		CardData alexander = alexanderCard();
		mw.gameState.getIdentity().put(alexander, true);
		mw.gameState.getP1Hand().addAll(List.of(alexander, makeForward("Spare", "Water", 2, 5000)));
		assertNull(holdOfTheFirst(mw), "unseen, it is not known");
		mw.noteShownInHand(true, List.of(alexander));
		assertEquals("Striker: Blocker would block and break it with Alexander", holdOfTheFirst(mw));
	}

	// ---- Forwards that blocked (30-058C Gladiator) --------------------------------------------

	private static boolean blockedThisTurn(MainWindow mw, boolean isP1, CardData card) {
		int at = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).indexOf(card);
		return mw.buildGameContext(false).targetBlockedForwardThisTurn(new ForwardTarget(isP1, at, ForwardTarget.CardZone.FORWARD));
	}

	@Test
	void yourForwardThatBlockedIsKnownToHaveUntilTheTurnEnds() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 1000);
		CardData bystander = p1Blocker(mw, "Bystander", 9000), blocker = p1Blocker(mw, "Blocker", 9000);

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertTrue(blockedThisTurn(mw, true, blocker));
		assertFalse(blockedThisTurn(mw, true, bystander));
		onEdt(mw.turnPhases()::runP1TurnStart);
		assertFalse(blockedThisTurn(mw, true, blocker), "P1's turn now");
	}

	@Test
	void theCpuBreaksYourBlockerWithGladiator() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 1000);
		CardData bystander = p1Blocker(mw, "Bystander", 9000), blocker = p1Blocker(mw, "Blocker", 9000);
		placeP2Backup(mw, dealt("Gladiator", "Earth", "Backup", 2, 0, "《Earth》《Dull》, put Gladiator into the Break Zone: Choose 1 Forward. "
				+ "If it blocked a Forward this turn, break it."));
		placeP2Backup(mw, makeBackup("Aide", "Earth", 1));
		Arrays.fill(mw.p2BackupPlayedOnTurn, 0);

		p1BlocksTheCpusAttack(mw, striker, blocker);

		assertTrue(mw.gameState.getP1BreakZone().contains(blocker));
		assertTrue(mw.p1ForwardCards.contains(bystander));
		assertTrue(mw.p2ForwardCards.contains(striker));
	}

	@Test
	void theCpusForwardThatBlockedIsKnownToHave() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		p1Blocker(mw, "Striker", 1000);
		CardData blocker = p2Forward(mw, "Blocker", 9000);
		mw.p1ForwardPlayedOnTurn.set(0, 0);
		mw.opponent = new ScriptedCpu(mw);
		mw.attackSubStep = 1;

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, mw.p1DeclaredAttackers::isEmpty, "the battle to end");

		assertTrue(mw.gameLogText().contains("[P2] Blocker blocks!"));
		assertTrue(blockedThisTurn(mw, false, blocker));
	}

	// ---- The order of the End Phase (rule 9.5.1) ------------------------------------------------

	/** Five cards on each player's deck, for the turn that follows. */
	private static void p1Deck(MainWindow mw) {
		for (int i = 0; i < 5; i++) {
			CardData filler = makeForward("P1 Deck " + i, "Ice", 1, 1000);
			mw.gameState.getIdentity().put(filler, true);
			mw.gameState.getP1MainDeck().add(filler);
		}
	}

	/** P2's Main Phase 2, against {@code ScriptedCpu}, with P2's {@code name} on the field. */
	private static MainWindow p2sMainPhase2With(String name, String text) {
		MainWindow mw = new MainWindow();
		mw.gameState.startFirstTurn(GameState.Player.P2);
		while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_2) mw.gameState.advancePhase();
		for (int i = 0; i < 5; i++) {
			CardData filler = makeForward("Deck " + i, "Ice", 1, 1000);
			mw.gameState.getIdentity().put(filler, false);
			mw.gameState.getP2MainDeck().add(filler);
		}
		p1Deck(mw);
		placeP2Forward(mw, makeTextCard(name, "Ice", "Forward", 3, 7000, "Knight", text));
		mw.opponent = new ScriptedCpu(mw);
		return mw;
	}

	/** Ends P2's turn and lets it run until P1's begins. */
	private static void p2EndsTheTurn(MainWindow mw) throws Exception {
		onEdt(() -> ((ComputerPlayer) mw.opponent).doEndPhase());
		playOut(mw, () -> mw.gameState.getCurrentPlayer() == GameState.Player.P1
				&& mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_1, "P1's turn");
	}

	@Test
	void damageIsStillThereWhenP2sEndOfTurnAbilityResolves() throws Exception {
		// 20-002H Auron, waiting on P1's pass as P1's turn ends.
		for (int damage : new int[] { 3000, 4000 }) {
			MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
			placeP2Forward(mw, makeTextCard("Auron", "Fire", "Forward", 4, 8000, null, "At the end of each player's turn, "
					+ "if Auron has received 4000 damage or more, draw 1 card."));
			mw.p2ForwardDamage.set(0, damage);
			ScriptedCpu cpu = new ScriptedCpu(mw);
			mw.opponent = cpu;

			onEdt(mw::onNextPhase);
			playOut(mw, () -> cpu.turnBegan, "P2's turn");

			assertEquals(damage >= 4000 ? 1 : 0, mw.gameState.getP2Hand().size(), damage + " damage");
			assertEquals(0, (int) mw.p2ForwardDamage.get(0), "gone once the turn is over");
		}
	}

	@Test
	void theAttackIsStillOnRecordWhenP2sEndOfTurnAbilityResolves() throws Exception {
		// 16-042R Lasswell, waiting on P1's pass as his own turn ends.
		MainWindow mw = p2sMainPhase2With("Lasswell", "At the end of each of your turns, if a Job Knight you controlled "
				+ "attacked this turn, your opponent discards 1 card from their hand.");
		CardData held = makeForward("Held", "Fire", 2, 5000);
		mw.gameState.getIdentity().put(held, true);
		mw.gameState.getP1Hand().add(held);
		mw.recordAttackDeclared(mw.p2ForwardCards.get(0));

		p2EndsTheTurn(mw);

		assertTrue(mw.gameState.getP1BreakZone().contains(held), mw.gameLogText());
		assertTrue(mw.attacksMadeThisTurn.isEmpty(), "gone once the turn is over");
	}

	@Test
	void theCpuDiscardsToFiveAfterItsEndOfTurnDraw() throws Exception {
		MainWindow mw = p2sMainPhase2With("Drawer", "At the end of each of your turns, draw 1 card.");
		for (int i = 0; i < 5; i++) {
			CardData c = makeForward("Hand " + i, "Ice", 2, 5000);
			mw.gameState.getIdentity().put(c, false);
			mw.gameState.getP2Hand().add(c);
		}

		p2EndsTheTurn(mw);

		assertEquals(5, mw.gameState.getP2Hand().size());
		assertEquals(1, mw.gameState.getP2BreakZone().size(), "it drew a sixth and let one go");
	}

	@Test
	void whatACardReturningAtTheEndOfTheTurnGrantsEndsWithThatTurn() throws Exception {
		// The card comes back as the turn ends, and its arrival gives a boost for that turn alone.
		MainWindow mw = p1sTurnAt(GameState.GamePhase.MAIN_2);
		placeP2Forward(mw, makeForward("Ally", "Ice", 3, 7000));
		CardData back = makeTextCard("Returner", "Ice", "Forward", 2, 5000, null,
				"When Returner enters the field, all the Forwards you control gain +2000 power until the end of the turn.");
		mw.gameState.getIdentity().put(back, false);
		mw.endOfTurnEffects.add(ctx -> mw.placeP2CardInForwardZone(back));
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;

		onEdt(mw::onNextPhase);
		playOut(mw, () -> cpu.turnBegan, "P2's turn");

		assertTrue(mw.gameLogText().contains("Returner — pushed to stack"), mw.gameLogText());
		assertEquals(7000, mw.effectiveP2ForwardPower(0), "the boost does not carry into the next turn");
	}

	// ---- The priority round after damage (rule 10.1.4.4) ------------------------------------

	/** Gives P1 an ability to use in any window, and a deck to take damage from. */
	private static void p1CanActAnyTime(MainWindow mw) {
		p1Deck(mw);
		placeP1Backup(mw, makeTextCard("Coach", "Water", "Backup", 2, 0, null,
				"《0》: Choose 1 Forward. It gains +1000 power until the end of the turn."));
	}

	/** Passes every window P1 is given until {@code done}, having run {@code afterDamage} in the one after damage; returns what each was. */
	private static List<PriorityWindow> p1PassesUntil(MainWindow mw, Runnable afterDamage, BooleanSupplier done) throws Exception {
		return p1PassesUntil(mw, PriorityWindow.DAMAGE_DEALT, afterDamage, done);
	}

	/** Passes every window P1 is given until {@code done}, having run {@code act} in each {@code in}; returns what each was. */
	private static List<PriorityWindow> p1PassesUntil(MainWindow mw, PriorityWindow in, Runnable act, BooleanSupplier done) throws Exception {
		List<PriorityWindow> given = new ArrayList<>();
		playOut(mw, () -> {
			if (mw.p1IsHoldingCombatPriority()) {
				PriorityWindow window = mw.cpuPriorityWindow();
				given.add(window);
				if (window == in) act.run();
				mw.onNextPhase();
			}
			return done.getAsBoolean();
		}, "the attack to end");
		return given;
	}

	private static final List<PriorityWindow> EVERY_WINDOW =
			List.of(PriorityWindow.ATTACK_DECLARED, PriorityWindow.BLOCK_DECLARED, PriorityWindow.DAMAGE_DEALT);

	/** Whether the Forward {@code card} of {@code isP1}'s is lit as, and can be chosen as, {@code "attacking"} or {@code "blocking"}. */
	private static boolean is(MainWindow mw, boolean isP1, CardData card, String condition) {
		int idx = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).indexOf(card);
		boolean choosable = mw.slotIsInState(new ForwardTarget(isP1, idx, ForwardTarget.CardZone.FORWARD), condition);
		boolean lit = mw.combatGlowFor(card, isP1) == ("attacking".equals(condition) ? CardAnimation.GLOW_ATTACKING : CardAnimation.GLOW_BLOCKING);
		assertEquals(lit, choosable, card.name() + " is lit just when it can be chosen as " + condition);
		return choosable;
	}

	@Test
	void youHavePriorityAfterTheDamageOfTheCpusAttack() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 7000);
		p1CanActAnyTime(mw);
		boolean[] over = { false };
		onEdt(() -> mw.initP1BlockDeclaration(striker, 0, () -> over[0] = true));

		assertEquals(EVERY_WINDOW, p1PassesUntil(mw, () -> {
			assertEquals(1, mw.gameState.getP1DamageZone().size(), "the damage is dealt by then");
			assertTrue(is(mw, false, striker, "attacking"));
		}, () -> over[0]));
		assertFalse(is(mw, false, striker, "attacking"));
	}

	@Test
	void bothPlayersHavePriorityAfterTheDamageOfYourAttack() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData attacker = p1Attacker(mw, 8000);
		p1CanActAnyTime(mw);
		ScriptedCpu cpu = new ScriptedCpu(mw);
		mw.opponent = cpu;
		onEdt(() -> mw.executeP1Attack(List.of(0)));

		assertEquals(EVERY_WINDOW, p1PassesUntil(mw, () -> {
			assertEquals(1, mw.gameState.getP2DamageZone().size(), "the damage is dealt by then");
			assertTrue(is(mw, true, attacker, "attacking"));
		}, () -> mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK));
		assertTrue(cpu.held.contains(PriorityWindow.DAMAGE_DEALT), "the CPU second, before the phase moves on");
		assertFalse(is(mw, true, attacker, "attacking"));
	}

	@Test
	void theCpusPartyDisbandsOnlyAfterThePriorityThatFollowsDamage() throws Exception {
		MainWindow mw = p2sAttackPhase();
		List<CardData> party = List.of(p2Forward(mw, "Left", 7000), p2Forward(mw, "Right", 7000));
		p1CanActAnyTime(mw);
		boolean[] over = { false };
		onEdt(() -> mw.initP1BlockDeclarationVsParty(List.of(0, 1), 14000, () -> over[0] = true));

		assertEquals(EVERY_WINDOW, p1PassesUntil(mw, () -> {
			for (int i = 0; i < 2; i++) {
				assertTrue(mw.isFormingParty(false, i));
				assertTrue(is(mw, false, party.get(i), "attacking"));
			}
		}, () -> over[0]));
		for (int i = 0; i < 2; i++) assertFalse(mw.isFormingParty(false, i));
	}

	@Test
	void yourBlockerIsStillBlockingAfterTheDamage() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 5000);
		CardData wall = p1Blocker(mw, "Wall", 9000);
		p1CanActAnyTime(mw);
		boolean[] over = { false };
		onEdt(() -> mw.initP1BlockDeclaration(striker, 0, () -> over[0] = true));

		assertEquals(EVERY_WINDOW, p1PassesUntil(mw, () -> assertTrue(is(mw, true, wall, "blocking")), () -> {
			if (mw.pendingP2Attacker != null) {
				mw.p1BlockerSelection = 0;
				mw.handleP1BlockAction();
			}
			return over[0];
		}));
		assertFalse(is(mw, true, wall, "blocking"));
	}

	@Test
	void yourPartyDisbandsOnlyAfterThePriorityThatFollowsDamage() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		CardData first = p1Attacker(mw, 8000), second = p1Blocker(mw, "Partner", 8000);
		mw.p1ForwardPlayedOnTurn.set(1, 0);
		p1CanActAnyTime(mw);
		mw.opponent = new ScriptedCpu(mw);
		onEdt(() -> mw.executeP1Attack(List.of(0, 1)));

		assertEquals(EVERY_WINDOW, p1PassesUntil(mw, () -> {
			for (int i = 0; i < 2; i++) assertTrue(mw.isFormingParty(true, i));
			assertTrue(is(mw, true, first, "attacking") && is(mw, true, second, "attacking"));
		}, () -> mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK));
		for (int i = 0; i < 2; i++) assertFalse(mw.isFormingParty(true, i));
	}

	@Test
	void theCpusBlockerIsStillBlockingAfterTheDamage() throws Exception {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		p1Attacker(mw, 5000);
		CardData guard = p2Forward(mw, "Guard", 9000);
		p1CanActAnyTime(mw);
		mw.opponent = new ScriptedCpu(mw);
		onEdt(() -> mw.executeP1Attack(List.of(0)));

		assertEquals(EVERY_WINDOW, p1PassesUntil(mw, () -> assertTrue(is(mw, false, guard, "blocking")),
				() -> mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK));
		assertFalse(is(mw, false, guard, "blocking"));
	}

	@Test
	void anAttackerThatLeavesAndComesBackIsNotAttacking() throws Exception {
		MainWindow mw = p2sAttackPhase();
		CardData striker = p2Forward(mw, "Striker", 7000);
		p1CanActAnyTime(mw);
		boolean[] over = { false };
		onEdt(() -> mw.initP1BlockDeclaration(striker, 0, () -> over[0] = true));

		p1PassesUntil(mw, () -> {
			mw.noteSeatedOnField(striker);
			assertFalse(is(mw, false, striker, "attacking"), "a new card by rule 7.4");
		}, () -> over[0]);
	}

	// ---- A fighter that leaves the field and comes back is in no battle (rule 7.4) -----------

	/** {@code card}, on {@code isP1}'s field, leaves the game and comes straight back, as 4-115L Lightning does. */
	private static void leavesAndReturns(MainWindow mw, boolean isP1, CardData card) {
		ActionResolver.parse("Remove " + card.name() + " from the game. Then, play " + card.name() + " onto the field.", card)
				.accept(mw.buildGameContext(isP1));
		assertTrue((isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).contains(card), mw.gameLogText());
	}

	/** The damage on the Forward {@code card} of {@code isP1}'s, or -1 once it is off the field. */
	private static int damageOn(MainWindow mw, boolean isP1, CardData card) {
		int idx = (isP1 ? mw.p1ForwardCards : mw.p2ForwardCards).indexOf(card);
		return idx < 0 ? -1 : (isP1 ? mw.p1ForwardDamage : mw.p2ForwardDamage).get(idx);
	}

	/**
	 * {@code attackers} of P1's, or of P2's, attack, and {@code blocker} ({@code null}: none) blocks for the other; {@code act} is run
	 * the first time P1 is given the window {@code in}, and the attack is played out.
	 */
	private static void fight(MainWindow mw, boolean p1Attacks, List<Integer> attackers, CardData blocker, PriorityWindow in, Runnable act) throws Exception {
		boolean[] over = { false };
		p1CanActAnyTime(mw);
		if (p1Attacks) {
			mw.attackSubStep = 1;
			mw.opponent = new ScriptedCpu(mw);
			onEdt(() -> mw.executeP1Attack(attackers));
		} else if (attackers.size() == 1) onEdt(() -> {
			mw.dullAndRecordAttacker(false, attackers.get(0));
			mw.initP1BlockDeclaration(mw.p2ForwardCards.get(attackers.get(0)), attackers.get(0), () -> over[0] = true);
		});
		else onEdt(() -> mw.declareP2PartyAttack(attackers, () -> over[0] = true));
		int[] acted = { 0 };
		p1PassesUntil(mw, in, () -> { if (acted[0]++ == 0) act.run(); }, () -> {
			if (mw.pendingP2Attacker != null) {
				mw.p1BlockerSelection = mw.p1ForwardCards.indexOf(blocker);
				mw.handleP1BlockAction();
			}
			return p1Attacks ? mw.gameState.getCurrentPhase() != GameState.GamePhase.ATTACK || mw.attackSubStep == 1 && mw.p1DeclaredAttackers.isEmpty() : over[0];
		});
		assertNotEquals(0, acted[0], mw.gameLogText());
	}

	@Test
	void aBlockedFighterThatLeavesAndComesBackIsNotInTheBattle() throws Exception {
		for (boolean p1Attacks : new boolean[] { true, false })
			for (boolean attackerLeaves : new boolean[] { true, false }) {
				MainWindow mw = p1Attacks ? p1sTurnAt(GameState.GamePhase.ATTACK) : p2sAttackPhase();
				CardData ours = p1Attacks ? p1Attacker(mw, 7000) : p1Blocker(mw, "Wall", 8000);
				CardData theirs = p2Forward(mw, "Theirs", p1Attacks ? 8000 : 7000);
				boolean p1Leaves = p1Attacks == attackerLeaves;
				fight(mw, p1Attacks, List.of(0), p1Attacks ? theirs : ours, PriorityWindow.BLOCK_DECLARED,
						() -> leavesAndReturns(mw, p1Leaves, p1Leaves ? ours : theirs));
				String what = (p1Attacks ? "P1" : "P2") + " attacks, the " + (attackerLeaves ? "attacker" : "blocker") + " leaves\n" + mw.gameLogText();
				assertEquals(0, damageOn(mw, true, ours), what);
				assertEquals(0, damageOn(mw, false, theirs), what);
				assertEquals(0, mw.gameState.getP1DamageZone().size() + mw.gameState.getP2DamageZone().size(), "blocked all the same: " + what);
			}
	}

	@Test
	void theCardBeneathAPrimedFighterThatComesBackAloneIsNotInTheBattle() throws Exception {
		for (boolean p1Attacks : new boolean[] { true, false })
			for (boolean blocked : new boolean[] { true, false }) {
				MainWindow mw = p1Attacks ? p1sTurnAt(GameState.GamePhase.ATTACK) : p2sAttackPhase();
				CardData base = p1Attacks ? p1Attacker(mw, 7000) : p2Forward(mw, "Striker", 7000);
				mw.stackPrimed(p1Attacks, 0, makeForward("Ifrit (XVI)", "Fire", 5, 8000));
				CardData blocker = !blocked ? null : p1Attacks ? p2Forward(mw, "Guard", 9000) : p1Blocker(mw, "Guard", 9000);
				fight(mw, p1Attacks, List.of(0), blocker, PriorityWindow.BLOCK_DECLARED, () -> {
					ActionResolver.parse("Remove " + base.name() + " from the game. Then, play " + base.name() + " onto the field.", base)
							.accept(mw.buildGameContext(p1Attacks));
					assertEquals(List.of(base), p1Attacks ? mw.p1ForwardCards : mw.p2ForwardCards, mw.gameLogText());
				});
				assertEquals(0, damageOn(mw, p1Attacks, base), mw.gameLogText());
				if (blocked) assertEquals(0, damageOn(mw, !p1Attacks, blocker), mw.gameLogText());
				assertEquals(0, mw.gameState.getP1DamageZone().size() + mw.gameState.getP2DamageZone().size(), mw.gameLogText());
			}
	}

	@Test
	void anUnblockedAttackerThatLeavesAndComesBackDealsNoDamage() throws Exception {
		for (boolean p1Attacks : new boolean[] { true, false })
			for (boolean leaves : new boolean[] { true, false }) {
				MainWindow mw = p1Attacks ? p1sTurnAt(GameState.GamePhase.ATTACK) : p2sAttackPhase();
				CardData attacker = p1Attacks ? p1Attacker(mw, 7000) : p2Forward(mw, "Striker", 7000);
				fight(mw, p1Attacks, List.of(0), null, PriorityWindow.BLOCK_DECLARED, () -> { if (leaves) leavesAndReturns(mw, p1Attacks, attacker); });
				assertEquals(leaves ? 0 : 1, (p1Attacks ? mw.gameState.getP2DamageZone() : mw.gameState.getP1DamageZone()).size(), mw.gameLogText());
			}
	}

	@Test
	void aPartyGoesOnWithoutTheMemberThatLeavesAndComesBack() throws Exception {
		for (PriorityWindow in : List.of(PriorityWindow.ATTACK_DECLARED, PriorityWindow.BLOCK_DECLARED)) {
			MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
			CardData first = p1Attacker(mw, 4000), second = p1Blocker(mw, "Partner", 4000);
			mw.p1ForwardPlayedOnTurn.set(1, 0);
			CardData guard = p2Forward(mw, "Guard", 9000);
			fight(mw, true, List.of(0, 1), guard, in, () -> leavesAndReturns(mw, true, first));
			assertEquals(4000, damageOn(mw, false, guard), "the other member's blow alone, " + in + "\n" + mw.gameLogText());
			assertEquals(0, damageOn(mw, true, first), in + "\n" + mw.gameLogText());
			assertEquals(-1, damageOn(mw, true, second), in + "\n" + mw.gameLogText());
		}
	}

	@Test
	void anUnblockedPartyDealsDamageWhileAMemberOfItIsLeft() throws Exception {
		for (int leaving = 1; leaving <= 2; leaving++) {
			MainWindow mw = p2sAttackPhase();
			List<CardData> party = List.of(p2Forward(mw, "Left", 7000), p2Forward(mw, "Right", 7000)).subList(0, leaving);
			fight(mw, false, List.of(0, 1), null, PriorityWindow.BLOCK_DECLARED, () -> party.forEach(c -> leavesAndReturns(mw, false, c)));
			assertEquals(leaving == 1 ? 1 : 0, mw.gameState.getP1DamageZone().size(), leaving + " left\n" + mw.gameLogText());
		}
	}

	@Test
	void theCpuShieldsItselfFromNoAttackItHasBlocked() throws Exception {
		// The blocker leaves and comes back: the attack was blocked, and deals P2 no damage.
		for (boolean blocks : new boolean[] { true, false }) {
			MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
			p1Attacker(mw, 7000);
			CardData guard = p2Forward(mw, "Guard", blocks ? 8000 : 3000);
			placeP2Backup(mw, makeTextCard("Warden", "Ice", "Backup", 2, 0, null, "《0》: During this turn, the next damage dealt to you becomes 0 instead."));
			fight(mw, true, List.of(0), guard, PriorityWindow.BLOCK_DECLARED, () -> { if (blocks) leavesAndReturns(mw, false, guard); });
			assertEquals(!blocks, mw.gameLogText().contains("Activates ability: Warden"), mw.gameLogText());
			assertEquals(0, mw.gameState.getP2DamageZone().size(), mw.gameLogText());
		}
	}

	@Test
	void theCpuHasItsForwardComeStraightBackOutOfABattleItWouldLose() throws Exception {
		for (boolean p1Attacks : new boolean[] { true, false }) {
			MainWindow mw = p1Attacks ? p1sTurnAt(GameState.GamePhase.ATTACK) : p2sAttackPhase();
			CardData ours = p1Attacks ? p1Attacker(mw, 6000) : p1Blocker(mw, "Wall", 9000);
			CardData hers = makeTextCard("Lightning", "Lightning", "Forward", 5, 7000, null,
					"Discard 1 Card Name Lightning: Remove Lightning from the game. Then, play Lightning onto the field dull.");
			placeP2Forward(mw, hers);
			CardData spare = makeForward("Lightning", "Lightning", 1, 1000);
			mw.gameState.getIdentity().put(spare, false);
			mw.gameState.getP2Hand().add(spare);

			// She wins the block until P1 makes its attacker the stronger of the two.
			fight(mw, p1Attacks, List.of(0), ours, PriorityWindow.BLOCK_DECLARED, () -> {
				if (p1Attacks) ActionResolver.parse("Attacker gains +3000 power until the end of the turn.", ours).accept(mw.buildGameContext(true));
			});

			String log = mw.gameLogText();
			assertTrue(log.contains("to save it from the battle"), log);
			assertTrue(mw.gameState.getP2Hand().isEmpty(), log);
			assertEquals(0, damageOn(mw, false, hers), log);
			assertEquals(CardState.DULL, mw.p2ForwardStates.get(mw.p2ForwardCards.indexOf(hers)), log);
			assertEquals(0, damageOn(mw, true, ours), log);
			assertEquals(0, mw.gameState.getP1DamageZone().size() + mw.gameState.getP2DamageZone().size(), log);
		}
	}

	@Test
	void theCpuGivesUpAForwardItsBattleWouldBreakAndTheAttackStaysBlocked() throws Exception {
		for (boolean p1Attacks : new boolean[] { true, false }) {
			MainWindow mw = p1Attacks ? p1sTurnAt(GameState.GamePhase.ATTACK) : p2sAttackPhase();
			CardData ours = p1Attacks ? p1Attacker(mw, 4000) : p1Blocker(mw, "Wall", 9000);
			CardData cid = cidGarlond();
			placeP2Forward(mw, cid);
			// Too weak to block in Cid's place, and behind him in the row.
			CardData ally = p2Forward(mw, "Ally", 1000);

			fight(mw, p1Attacks, List.of(0), ours, PriorityWindow.BLOCK_DECLARED, () -> {
				if (p1Attacks) ActionResolver.parse("Attacker gains +5000 power until the end of the turn.", ours).accept(mw.buildGameContext(true));
			});

			String log = mw.gameLogText();
			assertTrue(log.contains("before the battle breaks it"), log);
			assertTrue(mw.gameState.getP2BreakZone().contains(cid), log);
			assertEquals(4000, p2Power(mw, ally), log);
			assertEquals(0, damageOn(mw, true, ours), log);
			assertEquals(0, mw.gameState.getP1DamageZone().size() + mw.gameState.getP2DamageZone().size(), "blocked all the same: " + log);
		}
	}

	// ---- An attacker that leaves the field as its own attack triggers resolve -------------------

	private static final String BREAKS_A_DULL_FORWARD = "choose 1 dull Forward. Break it.";

	/** P1's Forward {@code name}, cost 5, able to attack, with "When {@code name} attacks, {@code effect}". */
	private static CardData p1Striker(MainWindow mw, String name, String effect) {
		CardData card = makeTextCard(name, "Ice", "Forward", 5, 7000, null, "When " + name + " attacks, " + effect);
		placeP1Forward(mw, card);
		mw.p1ForwardPlayedOnTurn.set(mw.p1ForwardCards.indexOf(card), 0);
		return card;
	}

	/** P1's turn at Declare Attackers. */
	private static MainWindow p1DeclaresAttackers() {
		MainWindow mw = p1sTurnAt(GameState.GamePhase.ATTACK);
		mw.attackSubStep = 1;
		mw.opponent = new ScriptedCpu(mw);
		return mw;
	}

	private static boolean p1MayDeclareAgain(MainWindow mw) {
		return mw.attackSubStep == 1 && mw.p1DeclaredAttackers.isEmpty() && mw.isBoardSettled();
	}

	@Test
	void yourOnlyAttackerBreakingItselfMovesYouOnToMainPhase2() throws Exception {
		// The playtest: 27-028H Seymour, the only dull Forward there was, broken by his own ability.
		MainWindow mw = p1DeclaresAttackers();
		CardData martyr = p1Striker(mw, "Martyr", BREAKS_A_DULL_FORWARD);
		boolean[] lit = { false };
		mw.opponent = new ScriptedCpu(mw).playing(PriorityWindow.STACK_RESPONSE, () -> {
			lit[0] = is(mw, true, martyr, "attacking");
			return false;
		});

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, () -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2, "Main Phase 2");

		String log = mw.gameLogText();
		assertTrue(lit[0], "attacking from the moment it is declared, its ability still on the Stack\n" + log);
		assertTrue(mw.gameState.getP1BreakZone().contains(martyr), log);
		assertTrue(mw.gameState.getP2DamageZone().isEmpty(), log);
		assertTrue(log.contains("Martyr — nothing else to choose"), "a pick that makes itself is said: " + log);
		assertTrue(mw.p1DeclaredAttackers.isEmpty(), log);
		assertEquals(-1, mw.attackSubStep);
	}

	@Test
	void youHavePriorityOnceBeforeMainPhase2WhenYouHaveSomethingToUse() throws Exception {
		// Rule 10.1.2.6: the triggers over, the turn player gains priority, attacker or none.
		MainWindow mw = p1DeclaresAttackers();
		p1Striker(mw, "Martyr", BREAKS_A_DULL_FORWARD);
		p1CanActAnyTime(mw);
		p2Forward(mw, "Guard", 7000);   // one left for P1's ability to choose
		onEdt(() -> mw.executeP1Attack(List.of(0)));

		assertEquals(List.of(PriorityWindow.ATTACK_DECLARED), p1PassesUntil(mw, () -> { },
				() -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2), "no block, and no damage, to respond to");
	}

	@Test
	void withAnotherForwardToAttackWithYouMayDeclareAgain() throws Exception {
		MainWindow mw = p1DeclaresAttackers();
		CardData martyr = p1Striker(mw, "Martyr", BREAKS_A_DULL_FORWARD);
		CardData other = p1Attacker(mw, 7000);

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, () -> mw.gameState.getP1BreakZone().contains(martyr) && p1MayDeclareAgain(mw), "another declaration");

		assertEquals(GameState.GamePhase.ATTACK, mw.gameState.getCurrentPhase());
		assertEquals(CardState.ACTIVE, mw.p1ForwardStates.get(mw.p1ForwardCards.indexOf(other)), "it did not attack in Martyr's slot");
		assertTrue(mw.gameState.getP2DamageZone().isEmpty(), mw.gameLogText());
	}

	@Test
	void aMonsterAttackingAsAForwardMayBreakItselfToo() throws Exception {
		MainWindow mw = p1DeclaresAttackers();
		CardData imp = makeTextCard("Imp", "Ice", "Monster", 2, 0, null, "When Imp attacks, " + BREAKS_A_DULL_FORWARD);
		placeP1Monster(mw, imp);
		mw.p1MonsterTempForwardPower.put(imp, 5000);

		onEdt(() -> mw.executeP1Attack(List.of(ForwardTarget.slotCode(ForwardTarget.CardZone.MONSTER, 0))));
		playOut(mw, () -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2, "Main Phase 2");

		assertTrue(mw.gameState.getP1BreakZone().contains(imp), mw.gameLogText());
		assertTrue(mw.gameState.getP2DamageZone().isEmpty(), mw.gameLogText());
	}

	@Test
	void yourPartyGoesOnWithoutTheMemberThatBreaksItself() throws Exception {
		MainWindow mw = p1DeclaresAttackers();
		CardData martyr = p1Striker(mw, "Martyr", "choose 1 Forward of cost 5 or more. Break it.");
		CardData partner = makeForward("Partner", "Ice", 3, 4000);
		placeP1Forward(mw, partner);
		mw.p1ForwardPlayedOnTurn.set(1, 0);
		// The two together, 11000, would break it.
		CardData guard = p2Forward(mw, "Guard", 9000);

		onEdt(() -> mw.executeP1Attack(List.of(0, 1)));
		playOut(mw, () -> mw.gameState.getCurrentPhase() == GameState.GamePhase.MAIN_2, "Main Phase 2");

		String log = mw.gameLogText();
		assertTrue(mw.gameState.getP1BreakZone().containsAll(List.of(martyr, partner)), log);
		assertEquals(4000, damageOn(mw, false, guard), "the Partner's blow alone: " + log);
	}

	@Test
	void aForwardMayJoinYourAttackAsItsTriggersResolve() throws Exception {
		// 26-098L Lightning: "… onto the field dull, forming a party with Lightning and attacking".
		MainWindow mw = p1DeclaresAttackers();
		p1Striker(mw, "Leader", "draw 1 card.");
		p1Deck(mw);
		CardData joiner = makeForward("Joiner", "Ice", 3, 7000);
		placeP1Forward(mw, joiner);
		boolean[] joined = { false };
		mw.opponent = new ScriptedCpu(mw).playing(PriorityWindow.STACK_RESPONSE, () -> {
			joined[0] = mw.joinAttackAsParty(joiner, mw.p1ForwardCards.get(0), true);
			return false;
		});

		onEdt(() -> mw.executeP1Attack(List.of(0)));
		playOut(mw, () -> !mw.gameState.getP2DamageZone().isEmpty(), "the party's damage");

		assertTrue(joined[0], mw.gameLogText());
		assertTrue(mw.turn(true).formedPartyThisTurn);
	}

	@Test
	void aCpuAttackerBrokenAsItsTriggerChoosesEndsThatAttackAlone() throws Exception {
		MainWindow mw = p2sAttackPhase();
		ScriptedCpu cpu = (ScriptedCpu) mw.opponent;
		CardData raider = makeTextCard("Raider", "Fire", "Forward", 3, 7000, null,
				"When Raider attacks, choose 1 Forward opponent controls. Deal it 1000 damage.");
		placeP2Forward(mw, raider);
		p2Forward(mw, "Reserve", 7000);
		p1Deck(mw);
		// 3-088L
		CardData delita = makeTextCard("Delita", "Earth", "Forward", 5, 9000, null,
				"When Delita is chosen by an ability of a Character your opponent controls, break that Character.");
		placeP1Forward(mw, delita);
		boolean[] over = { false };

		onEdt(() -> cpu.declareAttack(new ForwardTarget(false, 0, ForwardTarget.CardZone.FORWARD), delita, () -> over[0] = true));
		playOut(mw, () -> over[0], "the attack to end");

		String log = mw.gameLogText();
		assertTrue(mw.gameState.getP2BreakZone().contains(raider), log);
		assertEquals(CardState.ACTIVE, mw.p2ForwardStates.get(0), "the Reserve did not attack in its slot: " + log);
		assertTrue(mw.gameState.getP1DamageZone().isEmpty(), log);
		assertTrue(mw.p2DeclaredAttackers.isEmpty(), log);
	}
}
