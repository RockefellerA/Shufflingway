package shufflingway;

import static org.junit.jupiter.api.Assertions.*;
import static shufflingway.TestCards.*;

import java.awt.GraphicsEnvironment;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import shufflingway.graphics.CardSlideAnimator;

/**
 * Replacing a game partway through one: whatever the old game had left for a timer to finish must
 * not be finished on the new game's board. {@code resetForNewGame} can stop the timers it has hold
 * of, but not a wait for the board to settle, a point of damage still sliding in, or a card still
 * arriving on the field.
 */
class NewGameResetTest {

	/** Longer than any timer these tests leave running: the slide of a card, and the settle poll. */
	private static final long OUTLAST_MS = CardSlideAnimator.TOTAL_FRAMES * CardSlideAnimator.FRAME_MS + 500L;

	private static <T> T onEdt(Callable<T> task) throws Exception {
		FutureTask<T> f = new FutureTask<>(task);
		SwingUtilities.invokeLater(f);
		return f.get();
	}

	private static void outlastTimers() throws Exception {
		Thread.sleep(OUTLAST_MS);
		SwingUtilities.invokeAndWait(() -> { });
	}

	private static CardData owned(MainWindow mw, CardData card, boolean isP1) {
		mw.gameState.getIdentity().put(card, isP1);
		return card;
	}

	/** Replaces the game in progress with one at P1's first Main Phase 1, both decks stocked. */
	private static void deal(MainWindow mw) {
		mw.resetForNewGame();
		for (int i = 0; i < 5; i++) {
			mw.gameState.getP1MainDeck().add(owned(mw, makeForward("P1 deck " + i, "Fire", 1, 1000), true));
			mw.gameState.getP2MainDeck().add(owned(mw, makeForward("P2 deck " + i, "Water", 1, 1000), false));
		}
		mw.gameState.startFirstTurn(GameState.Player.P1);
		while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
	}

	@Test
	void aPassWaitingForTheOldBoardDoesNotMoveTheNewGameOn() throws Exception {
		MainWindow mw = onEdt(MainWindow::new);
		onEdt(() -> {
			mw.p2AutoPassMs = 1;
			deal(mw);
			mw.onNextPhase();               // P1 passes at the end of Main Phase 1; P2 answers on a timer
			mw.turnFlowGate.beginChoice();  // and its answer waits for the board to settle
			return null;
		});
		Thread.sleep(150);
		onEdt(() -> { deal(mw); return null; });
		outlastTimers();
		assertEquals(GameState.GamePhase.MAIN_1, onEdt(() -> mw.gameState.getCurrentPhase()));
	}

	@Test
	void workWaitingForTheBoardToSettleIsDroppedWithItsGame() throws Exception {
		MainWindow mw = onEdt(MainWindow::new);
		boolean[] ran = new boolean[1];
		onEdt(() -> {
			mw.turnFlowGate.beginChoice();
			mw.runWhenBoardSettled(() -> ran[0] = true);
			mw.resetForNewGame();
			return null;
		});
		outlastTimers();
		assertFalse(onEdt(() -> ran[0]));
	}

	@Test
	void aPointOfDamageStillSlidingInIsNotFinishedOnTheNewBoard() throws Exception {
		for (boolean isP1 : new boolean[] {true, false}) {
			MainWindow mw = onEdt(MainWindow::new);
			boolean[] ran = new boolean[1];
			onEdt(() -> {
				deal(mw);
				if (isP1) mw.p1TakeDamage(() -> ran[0] = true); else mw.p2TakeDamage(() -> ran[0] = true);
				deal(mw);
				mw.turnFlowGate.beginPendingTrigger();   // one the new game is waiting on
				return null;
			});
			outlastTimers();
			assertFalse(onEdt(() -> ran[0]), "the old battle carried on, damage to P" + (isP1 ? 1 : 2));
			assertEquals(1, onEdt(() -> mw.turnFlowGate.pendingTriggers()),
					"the old reveal released the new game's wait, damage to P" + (isP1 ? 1 : 2));
		}
	}

	@Test
	void aCardStillArrivingIsForgottenWithItsGame() throws Exception {
		MainWindow mw = onEdt(MainWindow::new);
		CardData old = makeForward("Old", "Fire", 1, 1000), fresh = makeForward("Fresh", "Fire", 1, 1000);
		onEdt(() -> {
			deal(mw);
			owned(mw, old, true);
			mw.fieldEntryAnimator.placeWithAnim(old, true, FieldEntryAnimator.Style.FROM_HAND,
					() -> mw.placeCardInForwardZone(old));
			assertTrue(mw.fieldEntryAnimator.isBusy());
			deal(mw);
			assertFalse(mw.fieldEntryAnimator.isBusy(), "nothing is arriving on the new board");
			return null;
		});
		outlastTimers();
		onEdt(() -> {
			owned(mw, fresh, true);
			mw.fieldEntryAnimator.placeWithAnim(fresh, true, FieldEntryAnimator.Style.FROM_HAND,
					() -> mw.placeCardInForwardZone(fresh));
			assertTrue(mw.fieldEntryAnimator.isBusy(), "the old arrival was counted off against this one");
			assertEquals(List.of(fresh), mw.p1ForwardCards);
			return null;
		});
	}

	/**
	 * An on-board choice waits inside the effect that opened it. The game is not replaced until that
	 * effect has returned, so nothing it goes on to do reaches the new board.
	 */
	@Tag("display")
	@Test
	void anOpenChoiceIsClosedAndItsEffectReturnsBeforeTheNextGame() throws Exception {
		Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "needs a display");
		MainWindow mw = onEdt(MainWindow::new);
		List<String> order = Collections.synchronizedList(new ArrayList<>());
		onEdt(() -> { deal(mw); placeP1Forward(mw, makeForward("Mine", "Fire", 1, 1000)); return null; });
		List<ForwardTarget> mine = List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD));
		CountDownLatch opened = new CountDownLatch(1), replaced = new CountDownLatch(1);
		SwingUtilities.invokeLater(() -> {
			SwingUtilities.invokeLater(opened::countDown);   // dispatched by the first choice's own loop
			order.add("first " + mw.selectFieldTargetsInPlace(mine, 1, true, "First").size());
			order.add("second " + mw.selectFieldTargetsInPlace(mine, 1, false, "Second").size());
		});
		assertTrue(opened.await(5, TimeUnit.SECONDS), "the choice never opened");
		SwingUtilities.invokeLater(() -> mw.leaveGame(() -> { order.add("replaced"); replaced.countDown(); }));
		assertTrue(replaced.await(5, TimeUnit.SECONDS), "the game was never replaced: " + order);
		assertEquals(List.of("first 0", "second 0", "replaced"), order);
		assertTrue(onEdt(() -> mw.turnFlowGate.isClear()));
	}

	@Test
	void withNothingOpenTheNextGameStartsAtOnce() throws Exception {
		MainWindow mw = onEdt(MainWindow::new);
		assertTrue(onEdt(() -> {
			boolean[] ran = new boolean[1];
			mw.leaveGame(() -> ran[0] = true);
			return ran[0];
		}));
	}
}
