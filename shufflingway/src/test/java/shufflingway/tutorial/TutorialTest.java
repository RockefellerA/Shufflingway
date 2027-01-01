package shufflingway.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;
import static shufflingway.tutorial.TutorialPlayer.onEdt;

import java.awt.Component;
import java.awt.Container;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.awt.event.MouseEvent;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.stream.IntStream;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JMenuItem;
import javax.swing.JToolTip;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import shufflingway.CardData;
import shufflingway.GameState;
import shufflingway.TutorialWindow;

/**
 * Plays the tutorial by doing what each step asks ({@link TutorialPlayer}). A step pointing at the wrong
 * place, or a lock that stops the right click, leaves the tutorial waiting and fails here.
 */
@Tag("display")
class TutorialTest {

	private TutorialWindow window;
	private TutorialPlayer player;

	@AfterEach
	void closeWindow() throws Exception {
		if (window != null) onEdt(() -> {
			if (window.running() != null) window.running().close();
			for (Window w : window.frame().getOwnedWindows()) w.dispose();
			window.frame().dispose();
			return null;
		});
	}

	private Tutorial open() throws Exception {
		assumeFalse(GraphicsEnvironment.isHeadless(), "needs a display");
		window = onEdt(() -> { TutorialWindow w = new TutorialWindow(); w.frame().setVisible(true); return w; });
		player = new TutorialPlayer(window.frame());
		Tutorial t = onEdt(window::start);
		await("the tutorial to open", () -> t.step() != null || window.running() == null);
		assumeTrue(onEdt(window::running) != null, "needs card data");
		return t;
	}

	private static void await(String what, Callable<Boolean> holds) throws Exception {
		long deadline = System.currentTimeMillis() + 30_000;
		while (System.currentTimeMillis() < deadline) {
			if (onEdt(holds)) return;
			Thread.sleep(20);
		}
		fail("gave up waiting for " + what);
	}

	/** Where the topic called {@code title} stands in the contents. */
	private int topic(String title) throws Exception {
		return onEdt(() -> new TutorialTopics(new TutorialBoard(window.game())).all().stream()
				.map(TutorialTopic::title).toList().indexOf(title));
	}

	private void playUntil(Tutorial t, TutorialStep.Kind kind) throws Exception {
		playOnUntil(t, "a " + kind, () -> t.step() != null && t.step().kind == kind);
	}

	private long forwards(boolean isP1) {
		return window.game().fieldCards(isP1).stream().filter(CardData::isForward).count();
	}

	private List<String> names(boolean isP1) {
		return window.game().fieldCards(isP1).stream().filter(CardData::isForward).map(CardData::name).sorted().toList();
	}

	/** Plays {@code topic} on from its start until {@code holds}. */
	private void playTopicUntil(Tutorial t, String topic, String what, Callable<Boolean> holds) throws Exception {
		int i = topic(topic);
		onEdt(() -> { t.play(i); return null; });
		playOnUntil(t, what, holds);
	}

	private void playOnUntil(Tutorial t, String what, Callable<Boolean> holds) throws Exception {
		long deadline = System.currentTimeMillis() + 60_000;
		while (true) {
			// Asked together: a step that came up after the question would be played past it.
			TutorialStep[] now = new TutorialStep[1];
			if (onEdt(() -> { now[0] = t.step(); return holds.call(); })) return;
			assertTrue(System.currentTimeMillis() < deadline, "never came to " + what);
			player.doStep(t, now[0]);
			Thread.sleep(80);
		}
	}

	private static boolean reads(Tutorial t, String start) { return t.step() != null && t.step().text.startsWith(start); }

	private static final int TOPICS = 16;

	static IntStream topics() { return IntStream.range(0, TOPICS); }

	/** Each topic shows all of its steps, once and in order, and then leads on to the next, or out of the tutorial. */
	@ParameterizedTest
	@MethodSource("topics")
	void aTopicPlaysToItsEnd(int i) throws Exception {
		Tutorial t = open();
		List<TutorialTopic> all = onEdt(() -> new TutorialTopics(new TutorialBoard(window.game())).all());
		assertEquals(TOPICS, all.size(), "every topic is to be played here");
		List<String> steps = texts(all.get(i));
		String next = i + 1 < TOPICS ? texts(all.get(i + 1)).get(0) : null;
		if (i > 0) onEdt(() -> { t.play(i); return null; });
		List<String> seen = new ArrayList<>(), pointless = new ArrayList<>();
		long stuckAt = System.currentTimeMillis() + 30_000;
		TutorialStep last = null;
		while (onEdt(window::running) != null) {
			TutorialStep s = onEdt(t::step);
			if (s != null && s.text.equals(next)) break;
			if (s != null && s != last) {
				seen.add(s.text);
				if (s.kind != TutorialStep.Kind.WATCH && !onEdt(() -> pointsAtSomething(s))) pointless.add(s.text);
				last = s;
				stuckAt = System.currentTimeMillis() + 30_000;
			}
			assertTrue(System.currentTimeMillis() < stuckAt, "stuck at: " + (last == null ? null : last.text));
			player.doStep(t, s);
			Thread.sleep(80);
		}
		assertEquals(steps, seen);
		assertEquals(i == 0 ? steps.subList(0, 1) : List.of(), pointless, "only the welcome has nothing to point at");
		if (next == null) assertNull(onEdt(() -> window.game().state().getCurrentPhase()), "leaving clears the board");
		else assertNotNull(onEdt(window::running), "left before " + next);
	}

	private static List<String> texts(TutorialTopic topic) { return topic.steps().stream().map(s -> s.text).toList(); }

	/** Some of what the step points at shows in the window it is in. */
	private static boolean pointsAtSomething(TutorialStep s) {
		CoachOverlay.Target target = s.target().get();
		return target != null && target.component().isShowing()
				&& target.boundsIn(SwingUtilities.getRootPane(target.component()).getLayeredPane()) != null;
	}

	@Test
	void theContentsListStartsAnyTopicAndLeaves() throws Exception {
		Tutorial t = open();
		onEdt(() -> { player.clickContents("Attacking"); return null; });
		await("Attacking", () -> t.step() != null && window.game().state().getTurnNumber() == 5
				&& t.step().text.startsWith("A few turns have gone by"));
		onEdt(() -> { player.clickContents("Paying with CP"); return null; });
		await("Paying with CP", () -> t.step() != null && window.game().state().getTurnNumber() == 1);
		onEdt(() -> { player.clickContents("Leave Tutorial"); return null; });
		await("the tutorial to close", () -> window.running() == null);
	}

	@Test
	void anAttackWaitsForNextOnceTheCpuHasAnsweredIt() throws Exception {
		Tutorial t = open();
		int attacking = topic("Attacking");
		onEdt(() -> { t.play(attacking); return null; });
		playUntil(t, TutorialStep.Kind.PAUSE);
		TutorialStep unblocked = onEdt(t::step);
		Thread.sleep(3000);
		assertSame(unblocked, onEdt(t::step), "moved on without Next");
		assertEquals(0, onEdt(() -> window.game().state().getP2DamageZone().size()), "the damage came before Next");
		player.doStep(t);
		await("the damage", () -> window.game().state().getP2DamageZone().size() == 1);

		playUntil(t, TutorialStep.Kind.PAUSE);
		TutorialStep blocked = onEdt(t::step);
		assertNotSame(unblocked, blocked);
		Thread.sleep(3000);
		assertSame(blocked, onEdt(t::step), "moved on without Next");
		assertEquals(1, onEdt(() -> forwards(false)), "Knight broke before Next");
		player.doStep(t);
		await("Knight to break", () -> forwards(false) == 0);
	}

	/** The point of Blocking: Tifa wins the first battle, no Forward is lost to the second, and each waits for Next. */
	@Test
	void blockingWinsOneBattleAndTakesOnePoint() throws Exception {
		Tutorial t = open();
		int blocking = topic("Blocking");
		onEdt(() -> { t.play(blocking); return null; });
		await("Ninja to attack", () -> t.step() != null && window.game().state().getTurnNumber() == 8);
		assertTrue(onEdt(() -> window.game().isChoosingBlocker()), "the topic spoke before the attack");
		assertEquals(List.of("Squire"), onEdt(() -> window.game().fieldCards(true).stream()
				.filter(c -> c.isForward() && window.game().isDull(c, true)).map(CardData::name).toList()));

		playUntil(t, TutorialStep.Kind.PAUSE);
		assertEquals(3, onEdt(() -> forwards(true)), "Tifa survives");
		assertEquals(List.of("Bartz", "Knight"), onEdt(() -> names(false)), "Ninja breaks");
		Thread.sleep(3000);
		assertFalse(onEdt(() -> window.game().isChoosingBlocker()), "Bartz attacked before Next");
		player.doStep(t);
		await("Bartz to attack", () -> window.game().isChoosingBlocker());

		playUntil(t, TutorialStep.Kind.PAUSE);
		assertEquals(1, onEdt(() -> window.game().state().getP1DamageZone().size()));
		assertEquals(3, onEdt(() -> forwards(true)));
		assertEquals(List.of("Bartz", "Knight"), onEdt(() -> names(false)));
		Thread.sleep(3000);
		assertEquals(8, onEdt(() -> window.game().state().getTurnNumber()), "the turn ended before Next");
	}

	@Test
	void aTopicCanBeStartedAgainWhileThePlayerIsToBlock() throws Exception {
		Tutorial t = open();
		int blocking = topic("Blocking"), attacking = topic("Attacking");
		onEdt(() -> { t.play(blocking); return null; });
		await("Ninja to attack", () -> window.game().isChoosingBlocker());
		onEdt(() -> { t.play(attacking); return null; });
		Thread.sleep(1500);
		assertFalse(onEdt(() -> window.game().isChoosingBlocker()));
		assertEquals(5, onEdt(() -> window.game().state().getTurnNumber()));
		playUntil(t, TutorialStep.Kind.PAUSE);
	}

	@Test
	void aTopicCanBeStartedAgainWhileAnAttackWaits() throws Exception {
		Tutorial t = open();
		int attacking = topic("Attacking");
		onEdt(() -> { t.play(attacking); return null; });
		playUntil(t, TutorialStep.Kind.PAUSE);
		onEdt(() -> { t.play(attacking); return null; });
		Thread.sleep(3000);
		assertEquals(TutorialStep.Kind.TELL, onEdt(() -> t.step().kind));
		assertFalse(onEdt(() -> window.game().isCpuWaiting()));
		assertEquals(0, onEdt(() -> window.game().state().getP2DamageZone().size()));
		playUntil(t, TutorialStep.Kind.PAUSE);
	}

	@Test
	void onlyWhatTheStepAsksForCanBeClicked() throws Exception {
		Tutorial t = open();
		while (onEdt(() -> t.step() == null || t.step().kind == TutorialStep.Kind.TELL)) { player.doStep(t); Thread.sleep(80); }
		TutorialBoard on = new TutorialBoard(window.game());
		// Squire is asked for; no other card in hand opens its menu, and Next does not move the phase on.
		for (String other : List.of("Ifrit", "Cloud", "Samurai", "Black Belt")) {
			onEdt(() -> { TutorialPlayer.clickTarget(on.inHand(other).get()); return null; });
			assertEquals(0, onEdt(() -> MenuSelectionManager.defaultManager().getSelectedPath().length), other);
		}
		onEdt(() -> { TutorialPlayer.clickTarget(on.nextButton().get()); return null; });
		assertEquals(GameState.GamePhase.MAIN_1, onEdt(() -> window.game().state().getCurrentPhase()));
		onEdt(() -> { TutorialPlayer.clickTarget(on.inHand("Squire").get()); return null; });
		assertNotEquals(0, onEdt(() -> MenuSelectionManager.defaultManager().getSelectedPath().length), "Squire");
	}

	@Test
	void spaceClicksNextOnlyOnAStepThatAsksForIt() throws Exception {
		Tutorial t = open();
		int attacking = topic("Attacking");
		onEdt(() -> { t.play(attacking); return null; });
		await("the topic", () -> t.step() != null);
		JButton next = window.game().nextButton();
		int[] clicks = { 0 };
		onEdt(() -> { next.addActionListener(e -> clicks[0]++); return null; });

		while (onEdt(() -> t.step() == null || !"Click Next or press the Spacebar twice".equals(t.step().prompt))) {
			if (onEdt(() -> {
				if (t.step() == null) return false;
				pressSpace();
				return true;
			})) assertEquals(0, clicks[0], "a step that asks for something else");
			player.doStep(t);
			Thread.sleep(80);
		}
		TutorialStep asked = onEdt(t::step);
		await("Space to have done the step", () -> {
			if (t.step() != asked || asked.isDone()) return true;
			if (next.isEnabled()) pressSpace();
			return false;
		});
		assertEquals(2, clicks[0]);
	}

	/** Presses and lets go of the space bar, with nothing on the board focused but the window. */
	private void pressSpace() {
		Component on = window.frame().getRootPane();
		for (int id : new int[] { KeyEvent.KEY_PRESSED, KeyEvent.KEY_RELEASED })
			on.dispatchEvent(new KeyEvent(on, id, System.currentTimeMillis(), 0, KeyEvent.VK_SPACE, ' '));
	}

	@Test
	void closingThePaymentGoesBackToTheStepThatOpenedIt() throws Exception {
		Tutorial t = open();
		TutorialBoard on = new TutorialBoard(window.game());
		while (onEdt(() -> t.step() == null || t.step().kind != TutorialStep.Kind.PAY)) { player.doStep(t); Thread.sleep(80); }
		JDialog payment = onEdt(on::paymentDialog);
		SwingUtilities.invokeLater(payment::dispose);
		await("the step that opens the payment", () -> t.step() != null && t.step().kind == TutorialStep.Kind.ASK);
		while (onEdt(() -> t.step() == null || t.step().kind != TutorialStep.Kind.PAY)) { player.doStep(t); Thread.sleep(80); }
	}

	@Test
	void aTopicCanBeStartedAgainWhileTheCpuIsTakingItsTurn() throws Exception {
		Tutorial t = open();
		int backups = topic("Playing Backups"), attacking = topic("Attacking");
		onEdt(() -> { t.play(backups); return null; });
		while (onEdt(() -> t.step() == null || t.step().kind != TutorialStep.Kind.WATCH)) { player.doStep(t); Thread.sleep(80); }
		Thread.sleep(900);
		onEdt(() -> { t.play(attacking); return null; });
		Thread.sleep(3000);
		assertEquals(5, onEdt(() -> window.game().state().getTurnNumber()));
		assertEquals(GameState.GamePhase.MAIN_1, onEdt(() -> window.game().state().getCurrentPhase()));
		assertEquals(2, onEdt(() -> forwards(true)));
		assertEquals(1, onEdt(() -> forwards(false)));
	}

	/** The point of Summons and the Stack: the window waits to be read, and the response beats the Summon it answers. */
	@Test
	void aResponseHappensBeforeTheSummonItAnswers() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "Summons and the Stack", "Leviathan", () -> reads(t, "Your opponent cast a Summon"));
		Thread.sleep(3000);
		assertNotNull(onEdt(() -> window.game().stackWindow()), "the Stack's window passed by itself");

		playOnUntil(t, "Ifrit's result", () -> reads(t, "Ifrit was on top"));
		assertEquals(List.of("Bartz"), onEdt(() -> names(false)), "Knight broke");
		assertEquals(1, onEdt(() -> window.game().state().getStack().size()), "Leviathan still waits");

		playOnUntil(t, "the end", () -> reads(t, "Ifrit is now in your Break Zone"));
		Thread.sleep(3000);
		assertEquals(10, onEdt(() -> window.game().state().getTurnNumber()), "the CPU went on without Next");
	}

	@Test
	void eachAbilityDoesWhatItsStepSays() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "Abilities", "Cloud's choice", () -> reads(t, "Cloud entered the field"));
		CardData cloud = onEdt(() -> window.game().fieldCards(true).stream().filter(c -> c.name().equals("Cloud")).findFirst().orElseThrow());
		assertEquals(7000, onEdt(() -> window.power(cloud, true)), "Tifa is a Category VII Forward");

		playOnUntil(t, "Ninja to break", () -> reads(t, "The two abilities dealt"));
		assertEquals(List.of("Archer", "Bartz"), onEdt(() -> names(false)));
		assertTrue(onEdt(() -> window.game().fieldCards(true).stream().noneMatch(c -> c.name().equals("Black Mage"))));

		playOnUntil(t, "the end", () -> reads(t, "Bartz is dull"));
		assertEquals(List.of("Archer", "Bartz"), onEdt(() -> names(false)), "Bartz survives");
		assertTrue(onEdt(() -> window.game().isDull(bartz(), false)));
		assertEquals(List.of(), onEdt(() -> window.game().state().getP1Hand()), "Tifa was the last card");
	}

	private CardData bartz() {
		return window.game().fieldCards(false).stream().filter(c -> c.name().equals("Bartz")).findFirst().orElseThrow();
	}

	@Test
	void bothExBurstsGoOff() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "EX Bursts", "Valefor", () -> reads(t, "The damage was Valefor"));
		assertEquals(5, onEdt(() -> window.game().state().getP2DamageZone().size()));
		assertEquals(List.of("Cloud", "Samurai", "Squire", "Tifa"), onEdt(() -> names(true)), "3000 damage breaks none of them");

		playOnUntil(t, "Ifrit", () -> reads(t, "The top card of your deck was Ifrit"));
		playOnUntil(t, "the end", () -> reads(t, "Ifrit broke Archer"));
		assertEquals(List.of("Bartz"), onEdt(() -> names(false)));
		assertEquals(2, onEdt(() -> window.game().state().getP1DamageZone().size()));
		Thread.sleep(3000);
		assertEquals(12, onEdt(() -> window.game().state().getTurnNumber()), "the turn ended before the tutorial did");
	}

	@Test
	void monstersAndMulticardsDoWhatTheirTopicSays() throws Exception {
		Tutorial t = open();
		GameState game = onEdt(() -> window.game().state());
		playTopicUntil(t, "Monsters & Multicards", "Bomb on the field", () -> reads(t, "Monsters sit apart"));
		assertFalse(onEdt(() -> window.game().isDull(yours("Bomb"), true)), "it enters active");
		playOnUntil(t, "Red Cap", () -> reads(t, "Some Monsters can become"));
		assertEquals(List.of("Bartz"), onEdt(() -> names(false)), "Bomb broke Knight");
		assertEquals(List.of("Cloud", "Red Mage"), onEdt(() -> game.getP1Hand().stream().map(CardData::name).toList()), "and drew a card");
		assertTrue(onEdt(() -> game.getP1BreakZone().stream().anyMatch(c -> c.name().equals("Bomb"))));
		assertEquals(7000, onEdt(() -> window.powerAsForward(yours("Red Cap"))));

		playOnUntil(t, "the second Cloud", () -> reads(t, "Each player can only have one"));
		assertEquals(List.of(false, true), onEdt(() -> List.of(window.canPlayFromHand(0), window.canPlayFromHand(1))),
				"each could pay for the other, so only the name stops Cloud");
		playOnUntil(t, "the last step", () -> reads(t, "You now have two Red Mages"));
		assertEquals(2, onEdt(() -> window.game().fieldCards(true).stream().filter(c -> c.name().equals("Red Mage")).count()));
		assertEquals(List.of(), onEdt(game::getP1Hand));
	}

	private CardData yours(String name) {
		return window.game().fieldCards(true).stream().filter(c -> c.name().equals(name)).findFirst().orElseThrow();
	}

	@Test
	void aPartyBreaksWhatNoneOfItCouldAlone() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "Party Attacks", "the block", () -> reads(t, "Your opponent blocks with Trion"));
		assertEquals(List.of("Bartz", "Trion"), onEdt(() -> names(false)), "Trion broke before Next");

		playOnUntil(t, "the split", () -> reads(t, "Trion dealt its 9000 damage"));
		assertEquals(List.of("Bartz"), onEdt(() -> names(false)));
		assertEquals(List.of("Cloud", "Samurai", "Tifa"), onEdt(() -> names(true)), "Squire broke");
		assertEquals(5, onEdt(() -> window.game().state().getP2DamageZone().size()), "a blocked party deals no point");
	}

	/** The first step comes up as the cards are dealt, before the window would have laid them out by itself. */
	@Test
	void theFirstDialogKeepsOffTheCardItIsAbout() throws Exception {
		Tutorial t = open();
		int party = topic("Party Attacks");
		onEdt(() -> { t.play(party); return null; });
		await("Trion", () -> t.step() != null && pointsAtSomething(t.step()));
		Thread.sleep(500);
		assertFalse(onEdt(() -> {
			CoachDialog dialog = player.dialog();
			JComponent overlay = (JComponent) dialog.getParent();
			return dialog.getBounds().intersects(t.step().target().get().boundsIn(overlay));
		}));
	}

	@Test
	void finishTheGameIsWon() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "Finish the Game", "Kain's battle", () -> reads(t, "Cecil broke before"));
		assertEquals(List.of(), onEdt(() -> names(false)));
		assertEquals(List.of("Kain", "Tifa"), onEdt(() -> names(true)));
		CardData kain = onEdt(() -> window.game().fieldCards(true).stream().filter(c -> c.name().equals("Kain")).findFirst().orElseThrow());
		assertEquals(9000, onEdt(() -> window.power(kain, true)));

		playOnUntil(t, "the win", () -> reads(t, "That was your opponent's seventh"));
		assertTrue(onEdt(() -> window.game().state().isP1GameOver()));
		assertEquals(7, onEdt(() -> window.game().state().getP2DamageZone().size()));
		assertEquals(3, onEdt(() -> window.game().state().getP1DamageZone().size()));
	}

	/** The step says to hold the mouse over an icon, with the overlay lying over the board. */
	@Test
	void theKeywordIconsExplainThemselvesThroughTheOverlay() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "Keywords", "the icons", () -> reads(t, "The icons beside a Forward"));
		onEdt(() -> {
			CoachOverlay overlay = (CoachOverlay) player.dialog().getParent();
			Rectangle icons = t.step().target().get().boundsIn(overlay);
			Point on = new Point(icons.x + icons.width / 5, (int) icons.getCenterY());
			for (int id : new int[] { MouseEvent.MOUSE_ENTERED, MouseEvent.MOUSE_MOVED })
				overlay.dispatchEvent(new MouseEvent(overlay, id, System.currentTimeMillis(), 0, on.x, on.y, 0, false, MouseEvent.NOBUTTON));
			return null;
		});
		await("the icon's tooltip", () -> tips(window.frame().getLayeredPane()).stream()
				.anyMatch(tip -> tip.getTipText().contains("<b>First Strike</b>") || tip.getTipText().contains("<b>Haste</b>")));
	}

	private static List<JToolTip> tips(Container in) {
		List<JToolTip> out = new ArrayList<>();
		for (Component c : in.getComponents()) {
			if (c instanceof JToolTip tip && tip.isShowing()) out.add(tip);
			if (c instanceof Container k) out.addAll(tips(k));
		}
		return out;
	}

	@Test
	void keywordsDoWhatTheirTopicSays() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "Keywords", "the first attack", () -> reads(t, "Ninja attacked"));
		CardData atlas = onEdt(() -> window.game().fieldCards(true).stream().filter(c -> c.name().equals("Atlas")).findFirst().orElseThrow());
		assertEquals(10000, onEdt(() -> window.power(atlas, true)));
		assertEquals(List.of("Atlas", "Kain"), onEdt(() -> names(true)), "priority passed by itself in this attack");

		playOnUntil(t, "the second attack", () -> reads(t, "Bartz is still dull"));
		CardData bartz = onEdt(() -> window.game().fieldCards(false).stream().filter(c -> c.name().equals("Bartz")).findFirst().orElseThrow());
		assertTrue(onEdt(() -> window.game().isDull(bartz, false)), "frozen in the CPU's Active Phase");
		assertFalse(onEdt(() -> window.game().isChoosingBlocker()), "the player has priority first");

		playOnUntil(t, "the block's end", () -> reads(t, "Scarmiglione broke Knight"));
		assertEquals(List.of("Bartz", "Ninja"), onEdt(() -> names(false)));
		assertEquals(List.of("Atlas", "Kain", "Scarmiglione"), onEdt(() -> names(true)));
		assertEquals(5, onEdt(() -> window.game().state().getP1DamageZone().size()));
	}

	@Test
	void crystalTokensDoWhatTheirTopicSays() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "Crystal Tokens", "the first step", () -> reads(t, "Crystals are tokens"));
		assertEquals(1, crystals());
		playOnUntil(t, "the second Crystal", () -> reads(t, "You have 2 Crystals now"));
		assertEquals(2, crystals());
		playOnUntil(t, "Luneth's turn", () -> reads(t, "A Crystal can also be part"));
		assertEquals(1, crystals());
		assertEquals(List.of("Knight"), onEdt(() -> names(false)), "Gunbreaker's damage broke Bartz");
		playOnUntil(t, "the last step", () -> reads(t, "You have spent both Crystals"));
		assertEquals(0, crystals());
		assertEquals(List.of(), onEdt(() -> names(false)));
	}

	private int crystals() throws Exception { return onEdt(() -> window.game().state().getP1Crystals()); }

	/** Declined or closed, the prompt would leave the topic with nothing to go on from. */
	@Test
	void aPromptCanOnlyBeAnsweredAsTheStepAsks() throws Exception {
		Tutorial t = open();
		TutorialBoard on = new TutorialBoard(window.game());
		playTopicUntil(t, "Crystal Tokens", "the prompt to pay", () -> t.step() != null && "Click Pay".equals(t.step().prompt));
		onEdt(() -> { TutorialPlayer.clickTarget(on.promptButton("Decline").get()); return null; });
		onEdt(() -> {
			JDialog prompt = window.game().effectPrompt();
			prompt.dispatchEvent(new WindowEvent(prompt, WindowEvent.WINDOW_CLOSING));
			return null;
		});
		assertNotNull(onEdt(() -> window.game().effectPrompt()));
		assertEquals(2, crystals());
		onEdt(() -> { TutorialPlayer.clickTarget(on.promptButton("Pay").get()); return null; });
		await("the choice of a Forward", () -> window.game().isChoosingTarget());
		assertEquals(1, crystals());
	}

	@Test
	void alternateCostsDoWhatTheirTopicSays() throws Exception {
		Tutorial t = open();
		GameState game = onEdt(() -> window.game().state());
		playTopicUntil(t, "Alternate Costs", "Kujata's cost", () -> reads(t, "Both Forwards are dull"));
		assertEquals(List.of("Laguna", "Terra"), onEdt(() -> window.game().fieldCards(true).stream()
				.filter(c -> window.game().isDull(c, true)).map(CardData::name).sorted().toList()), "one click dulls both, and no Backup");
		playOnUntil(t, "Trion's end", () -> reads(t, "Kujata broke Trion"));
		assertEquals(List.of("Bartz", "Cecil"), onEdt(() -> names(false)));
		playOnUntil(t, "Cecil's end", () -> reads(t, "Kiros costs 3 CP"));
		assertEquals(List.of("Bartz"), onEdt(() -> names(false)), "Bard's extra cost was paid");
		playOnUntil(t, "the Warp cost", () -> reads(t, "Kiros was removed from play"));
		assertEquals(List.of(1), onEdt(() -> game.getP1WarpZone().stream().map(e -> e.counters).toList()));
		assertEquals(List.of("Laguna", "Terra"), onEdt(() -> names(true)));
		playOnUntil(t, "Kiros", () -> reads(t, "Your Main Phase 1 began"));
		assertEquals(List.of("Kiros", "Laguna", "Terra"), onEdt(() -> names(true)));
		playOnUntil(t, "the last step", () -> reads(t, "Laguna and Terra are active again"));
		assertTrue(onEdt(() -> window.game().fieldCards(false).stream().filter(CardData::isForward)
				.allMatch(c -> window.game().isDull(c, false))), "nothing is left to block with");
		assertFalse(onEdt(() -> window.game().fieldCards(true).stream().anyMatch(c -> window.game().isDull(c, true))));
	}

	/** Played for its printed cost, the card would open a payment that no step is about. */
	@Test
	void aCardCanOnlyBePlayedTheWayTheStepAsks() throws Exception {
		Tutorial t = open();
		TutorialBoard on = new TutorialBoard(window.game());
		for (String[] card : new String[][] { { "Kujata", "Play (Alt" }, { "Bard", "Play (Extra Cost" }, { "Kiros", "Play (Warp" } }) {
			Callable<Boolean> asked = () -> t.step() != null && t.step().prompt != null
					&& t.step().prompt.startsWith("Click " + card[0] + ", then");
			if (card[0].equals("Kujata")) playTopicUntil(t, "Alternate Costs", "Kujata", asked);
			else playOnUntil(t, card[0], asked);
			onEdt(() -> { TutorialPlayer.clickTarget(on.inHand(card[0]).get()); return null; });
			List<JMenuItem> choices = onEdt(TutorialPlayer::menuItems);
			assertTrue(choices.size() > 1, card[0]);
			for (JMenuItem c : choices) assertEquals(c.getText().startsWith(card[1]), c.isEnabled(), c.getText());
			onEdt(() -> { MenuSelectionManager.defaultManager().clearSelectedPath(); return null; });
		}
	}

	@Test
	void limitBreakDoesWhatItsTopicSays() throws Exception {
		Tutorial t = open();
		GameState game = onEdt(() -> window.game().state());
		playTopicUntil(t, "Limit Break", "the first step", () -> reads(t, "This button opens"));
		assertEquals("LIMIT - 8", limitButton());
		playOnUntil(t, "Zack's costs", () -> reads(t, "You can still use 6"));
		assertEquals("LIMIT - 6", limitButton());
		assertEquals(List.of("Black Belt", "Zack"), onEdt(() -> names(true)));
		assertEquals(List.of("Paladin"), onEdt(() -> names(false)), "Zack's damage broke Knight");
		assertEquals(List.of("Samurai"), onEdt(() -> game.getP1Hand().stream().map(CardData::name).toList()));
		playOnUntil(t, "the block's end", () -> reads(t, "Zack and Paladin broke"));
		assertEquals(List.of("Black Belt"), onEdt(() -> names(true)));
		assertEquals(List.of(), onEdt(() -> names(false)));
		assertFalse(onEdt(() -> game.getP1BreakZone().stream().anyMatch(c -> c.name().equals("Zack"))));
		assertEquals("LIMIT - 6", limitButton());
		playOnUntil(t, "the last step", () -> reads(t, "With 6 cards left"));
		assertEquals(11, onEdt(game::getTurnNumber));
	}

	private String limitButton() throws Exception {
		return onEdt(() -> ((JButton) window.game().yourLimitDeck()).getText());
	}

	@Test
	void primingDoesWhatItsTopicSays() throws Exception {
		Tutorial t = open();
		GameState game = onEdt(() -> window.game().state());
		playTopicUntil(t, "Priming", "the deck", () -> reads(t, "You have an Ifrit (XVI)"));
		int deck = onEdt(() -> game.getP1MainDeck().size());
		playOnUntil(t, "the damage", () -> reads(t, "Clive and Ifrit (XVI) are now"));
		assertEquals(List.of("Ifrit (XVI)"), onEdt(() -> names(true)), "one Forward");
		assertEquals(10000, onEdt(() -> window.power(yours("Ifrit (XVI)"), true)));
		assertEquals(deck - 1, onEdt(() -> game.getP1MainDeck().size()));
		assertEquals(List.of("Knight"), onEdt(() -> names(false)), "Ifrit's damage broke Trion");
		assertEquals(2, onEdt(() -> game.getP1Hand().size()), "the Backups paid for all of it");
		assertFalse(onEdt(() -> window.game().isDull(yours("Ifrit (XVI)"), true)), "Clive could have attacked");
	}

	@Test
	void aPaymentClosedAtConfirmIsNotMadeInMonstersAndMulticards() throws Exception { closeEachPaymentAtConfirm("Monsters & Multicards", 3); }

	@Test
	void aPaymentClosedAtConfirmIsNotMadeInPriming() throws Exception { closeEachPaymentAtConfirm("Priming", 1); }

	@Test
	void aPaymentClosedAtConfirmIsNotMadeInCrystalTokens() throws Exception { closeEachPaymentAtConfirm("Crystal Tokens", 2); }

	@Test
	void aPaymentClosedAtConfirmIsNotMadeInAlternateCosts() throws Exception { closeEachPaymentAtConfirm("Alternate Costs", 2); }

	@Test
	void aPaymentClosedAtConfirmIsNotMadeInLimitBreak() throws Exception { closeEachPaymentAtConfirm("Limit Break", 2); }

	/** Whatever {@code topic} goes on to say, each of its payments that is closed at Confirm is to be opened again. */
	private void closeEachPaymentAtConfirm(String topic, int payments) throws Exception {
		Tutorial t = open();
		TutorialBoard on = new TutorialBoard(window.game());
		List<TutorialStep> steps = onEdt(() -> new TutorialTopics(on).all()).get(topic(topic)).steps();
		int closed = 0;
		for (int i = 0; i < steps.size(); i++) {
			TutorialStep confirm = steps.get(i);
			if (confirm.prompt == null || !confirm.prompt.startsWith("Click Confirm")) continue;
			int opener = i;
			while (steps.get(opener).kind == TutorialStep.Kind.PAY) opener--;
			String opens = steps.get(opener).prompt;
			Callable<Boolean> atConfirm = () -> t.step() != null && confirm.prompt.equals(t.step().prompt)
					&& confirm.text.equals(t.step().text);
			if (closed++ == 0) playTopicUntil(t, topic, confirm.prompt, atConfirm);
			else playOnUntil(t, confirm.prompt, atConfirm);
			JDialog payment = onEdt(on::paymentDialog);
			SwingUtilities.invokeLater(payment::dispose);
			await("a step after the closed payment", () -> on.paymentDialog() == null && t.step() != null && !atConfirm.call());
			assertEquals(opens, onEdt(() -> t.step().prompt), "closed at " + confirm.prompt);
		}
		assertEquals(payments, closed);
	}

	@Test
	void aTopicCanBeStartedAfterTheGameIsWon() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "Finish the Game", "the win", () -> reads(t, "That was your opponent's seventh"));
		playTopicUntil(t, "Attacking", "an attack", () -> t.step() != null && t.step().kind == TutorialStep.Kind.PAUSE);
		assertFalse(onEdt(() -> window.game().state().isP1GameOver()));
	}

	@Test
	void aTopicCanBeStartedAgainWhileTheStackWaits() throws Exception {
		Tutorial t = open();
		int attacking = topic("Attacking");
		playTopicUntil(t, "Summons and the Stack", "the choice of a Forward", () -> window.game().isChoosingTarget());
		onEdt(() -> { t.play(attacking); return null; });
		Thread.sleep(1500);
		assertNull(onEdt(() -> window.game().stackWindow()));
		assertFalse(onEdt(() -> window.game().isChoosingTarget()));
		assertEquals(5, onEdt(() -> window.game().state().getTurnNumber()));
		playUntil(t, TutorialStep.Kind.PAUSE);
	}

	/** While the Stack's window is up, only the button the step points at works. */
	@Test
	void theStackWindowIsLockedToo() throws Exception {
		Tutorial t = open();
		TutorialBoard on = new TutorialBoard(window.game());
		playTopicUntil(t, "Summons and the Stack", "Respond", () -> t.step() != null && "Click Respond".equals(t.step().prompt));
		onEdt(() -> { TutorialPlayer.clickTarget(on.letHappenButton().get()); return null; });
		assertNotNull(onEdt(() -> window.game().stackWindow()), "OK worked while Respond was asked for");
		for (int i = 0; i < 10; i++) {   // past the moment in which Space does nothing in a window that has just opened
			Thread.sleep(150);
			onEdt(() -> { pressSpace(); return null; });
		}
		assertEquals(1, onEdt(() -> window.game().state().getStack().size()), "nor does Space");
		onEdt(() -> { TutorialPlayer.clickTarget(on.respondButton().get()); return null; });
		assertTrue(onEdt(() -> window.game().isResponding()));
	}

	@Test
	void spacePassesInTheStackWindowOnTheStepThatAsksForIt() throws Exception {
		Tutorial t = open();
		playTopicUntil(t, "Summons and the Stack", "OK", () -> t.step() != null && "Click OK or press the Spacebar".equals(t.step().prompt));
		assertEquals(1, onEdt(() -> window.game().state().getStack().size()));
		await("Space to have passed", () -> {
			if (window.game().state().getStack().isEmpty()) return true;
			pressSpace();
			return false;
		});
	}
}
