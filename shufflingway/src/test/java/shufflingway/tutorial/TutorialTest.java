package shufflingway.tutorial;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.*;
import static shufflingway.tutorial.TutorialPlayer.onEdt;

import java.awt.GraphicsEnvironment;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import javax.swing.JDialog;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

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

	private long forwards(boolean isP1) {
		return window.game().fieldCards(isP1).stream().filter(CardData::isForward).count();
	}

	@Test
	void everyTopicPlaysToItsEnd() throws Exception {
		Tutorial t = open();
		List<String> seen = new ArrayList<>();
		long stuckAt = System.currentTimeMillis() + 30_000;
		TutorialStep last = null;
		while (onEdt(window::running) != null) {
			TutorialStep s = onEdt(t::step);
			if (s != null && s != last) {
				seen.add(s.text);
				last = s;
				stuckAt = System.currentTimeMillis() + 30_000;
			}
			assertTrue(System.currentTimeMillis() < stuckAt, "stuck at: " + (last == null ? null : last.text));
			player.doStep(t);
			Thread.sleep(80);
		}
		int steps = onEdt(() -> new TutorialTopics(new TutorialBoard(window.game())).all().stream().mapToInt(x -> x.steps().size()).sum());
		assertEquals(steps, seen.size(), "a step was skipped or shown twice: " + seen);
		assertNull(onEdt(() -> window.game().state().getCurrentPhase()), "leaving clears the board");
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
		onEdt(() -> { t.play(1); return null; });
		while (onEdt(() -> t.step() == null || t.step().kind != TutorialStep.Kind.WATCH)) { player.doStep(t); Thread.sleep(80); }
		Thread.sleep(900);
		onEdt(() -> { t.play(2); return null; });
		Thread.sleep(3000);
		assertEquals(5, onEdt(() -> window.game().state().getTurnNumber()));
		assertEquals(GameState.GamePhase.MAIN_1, onEdt(() -> window.game().state().getCurrentPhase()));
		assertEquals(2, onEdt(() -> forwards(true)));
		assertEquals(1, onEdt(() -> forwards(false)));
	}
}
