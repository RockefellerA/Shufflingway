package shufflingway;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.awt.Window;
import java.awt.event.ActionListener;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JScrollBar;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The space bar as a click on Next, or on OK while the Stack window is up ({@link NextOnSpace}), from wherever on
 * the board the keyboard is.
 */
@Tag("display")
class NextOnSpaceTest {

	private int clicks;

	/** Runs {@code test} on a board that is on screen, with Next live and doing nothing but count its clicks. */
	private void onBoard(Consumer<MainWindow> test) throws Exception {
		EventQueue.invokeAndWait(() -> {
			MainWindow mw = new MainWindow();
			JButton next = mw.nextPhaseButton;
			for (ActionListener l : next.getActionListeners()) next.removeActionListener(l);
			next.addActionListener(e -> clicks++);
			next.setEnabled(true);
			mw.frame.setVisible(true);
			try {
				test.accept(mw);
			} finally {
				mw.frame.dispose();
			}
		});
	}

	private static void key(Component on, int id) {
		on.dispatchEvent(new KeyEvent(on, id, System.currentTimeMillis(), 0,
				id == KeyEvent.KEY_TYPED ? KeyEvent.VK_UNDEFINED : KeyEvent.VK_SPACE, ' '));
	}

	private static void tapSpace(Component on) {
		key(on, KeyEvent.KEY_PRESSED);
		key(on, KeyEvent.KEY_TYPED);
		key(on, KeyEvent.KEY_RELEASED);
	}

	private static <T extends Component> List<T> all(Container in, Class<T> kind) {
		List<T> found = new ArrayList<>();
		for (Component c : in.getComponents()) {
			if (kind.isInstance(c)) found.add(kind.cast(c));
			if (c instanceof Container k) found.addAll(all(k, kind));
		}
		return found;
	}

	@Test
	void spaceClicksNextOnceHoweverLongItIsHeld() throws Exception {
		onBoard(mw -> {
			Component board = mw.frame.getRootPane();
			for (int i = 0; i < 5; i++) key(board, KeyEvent.KEY_PRESSED);   // a held key repeats
			assertEquals(0, clicks, "as with the mouse, the click is on the way up");
			key(board, KeyEvent.KEY_RELEASED);
			assertEquals(1, clicks);
			tapSpace(board);
			assertEquals(2, clicks);
		});
	}

	@Test
	void spaceDoesNothingWhileNextIsNotOffered() throws Exception {
		onBoard(mw -> {
			mw.nextPhaseButton.setEnabled(false);
			tapSpace(mw.frame.getRootPane());
			assertEquals(0, clicks);
			mw.nextPhaseButton.setEnabled(true);
			key(mw.frame.getRootPane(), KeyEvent.KEY_RELEASED);
			assertEquals(0, clicks, "a key that went down before Next was offered");
		});
	}

	@Test
	void theGameLogPassesSpaceOnAndTheChatBarTypesIt() throws Exception {
		onBoard(mw -> {
			mw.gameLog.setChatEnabled(true);
			tapSpace(all(mw.gameLog, JTextPane.class).get(0));
			assertEquals(1, clicks, "the log is only read");

			JTextField chat = all(mw.gameLog, JTextField.class).get(0);
			tapSpace(chat);
			assertEquals(1, clicks);
			assertEquals(" ", chat.getText());
		});
	}

	@Test
	void aPressIsForgottenWhenTheWindowWillNotHearTheKeyComeUp() throws Exception {
		onBoard(mw -> {
			key(mw.frame.getRootPane(), KeyEvent.KEY_PRESSED);
			mw.frame.getWindowFocusListeners()[0].windowLostFocus(null);
			key(mw.frame.getRootPane(), KeyEvent.KEY_RELEASED);
			assertEquals(0, clicks);
		});
	}

	@Test
	void noButtonOnTheBoardTakesTheKeyForItself() throws Exception {
		onBoard(mw -> {
			for (AbstractButton b : all(mw.frame.getContentPane(), AbstractButton.class))
				assertTrue(!b.isFocusable() || b.getParent() instanceof JScrollBar, "" + b);
			assertSame(mw.frame.getRootPane(), mw.frame.getFocusTraversalPolicy().getDefaultComponent(mw.frame));
		});
	}

	// ---- While the Stack window is up ---------------------------------------------------------

	/** {@link #onBoard}, on Wait so that nothing passes by itself, with {@code test} a Main Phase of P1's to play in. */
	private void onBoardInMain1(Consumer<MainWindow> test) throws Exception {
		boolean auto = AppSettings.isAutoAdvanceMainPhases();
		AppSettings.setAutoAdvanceMainPhases(false);
		try {
			onBoard(mw -> {
				mw.gameState.startFirstTurn(GameState.Player.P1);
				while (mw.gameState.getCurrentPhase() != GameState.GamePhase.MAIN_1) mw.gameState.advancePhase();
				mw.opponent = new ComputerPlayer(mw) {
					@Override boolean playInWindow(PriorityWindow w, StackEntry entry) { return false; }
				};
				test.accept(mw);
			});
		} finally {
			AppSettings.setAutoAdvanceMainPhases(auto);
		}
	}

	/** Puts a Summon of {@code isP1}'s on the Stack and opens its window. */
	private static void openWindowOnASummon(MainWindow mw, boolean isP1) {
		CardData bolt = TestCards.makeSummon("Bolt", "Fire", 1, "");
		mw.gameState.getIdentity().put(bolt, isP1);
		mw.gameState.pushStack(new StackEntry(bolt, null, isP1));
		mw.showStackWindow();
		mw.nextPhaseButton.setEnabled(true);
	}

	private static void outlastThePause() {
		try {
			Thread.sleep(NextOnSpace.PAUSE_MS + 30);
		} catch (InterruptedException e) {
			throw new AssertionError(e);
		}
	}

	@Test
	void spacePassesInTheStackWindowAndThenIsForNextAgain() throws Exception {
		for (boolean own : new boolean[] { false, true }) {
			clicks = 0;
			onBoardInMain1(mw -> {
				Component board = mw.frame.getRootPane();
				openWindowOnASummon(mw, own);
				mw.nextPhaseButton.setEnabled(own);   // disabled as the opponent plays
				outlastThePause();
				tapSpace(board);
				assertEquals(0, mw.gameState.stackSize(), "passed, and the Summon has resolved");
				assertEquals(0, clicks, "Next is left alone");
				mw.nextPhaseButton.setEnabled(true);

				tapSpace(board);
				assertEquals(0, clicks, "a second tap meant for the window does not end the phase behind it");
				outlastThePause();
				tapSpace(board);
				assertEquals(1, clicks);
			});
		}
	}

	@Test
	void spacePassesOnceTheWindowIsABarToo() throws Exception {
		onBoardInMain1(mw -> {
			openWindowOnASummon(mw, true);
			mw.stackWindow.respondButton().doClick();
			assertTrue(mw.stackWindow.isCollapsed());
			outlastThePause();
			tapSpace(mw.frame.getRootPane());
			assertEquals(0, mw.gameState.stackSize());
			assertEquals(0, clicks);
		});
	}

	@Test
	void aTapMeantForNextDoesNotPassInAWindowThatHasJustOpened() throws Exception {
		onBoardInMain1(mw -> {
			Component board = mw.frame.getRootPane();
			openWindowOnASummon(mw, false);
			tapSpace(board);
			assertEquals(1, mw.gameState.stackSize(), "nobody can have read it yet");

			key(board, KeyEvent.KEY_PRESSED);
			outlastThePause();
			for (int i = 0; i < 5; i++) key(board, KeyEvent.KEY_PRESSED);
			key(board, KeyEvent.KEY_RELEASED);
			assertEquals(1, mw.gameState.stackSize(), "nor is a key still down from before");
			assertEquals(0, clicks);
			tapSpace(board);
			assertEquals(0, mw.gameState.stackSize());
		});
	}

	@Test
	void aKeyThatWentDownOnNextDoesNotComeUpOnTheWindow() throws Exception {
		onBoardInMain1(mw -> {
			Component board = mw.frame.getRootPane();
			key(board, KeyEvent.KEY_PRESSED);
			openWindowOnASummon(mw, false);
			outlastThePause();
			key(board, KeyEvent.KEY_PRESSED);   // held, it repeats
			key(board, KeyEvent.KEY_RELEASED);
			assertEquals(1, mw.gameState.stackSize());
			assertEquals(0, clicks, "and Next is no longer what it is for");
		});
	}

	@Test
	void spaceIsForNeitherWhileATargetIsPickedOverTheWindow() throws Exception {
		onBoardInMain1(mw -> {
			openWindowOnASummon(mw, true);
			outlastThePause();
			mw.fieldTargetingActive = true;
			tapSpace(mw.frame.getRootPane());
			assertEquals(1, mw.gameState.stackSize());
			assertEquals(0, clicks);
			mw.fieldTargetingActive = false;
			tapSpace(mw.frame.getRootPane());
			assertEquals(0, mw.gameState.stackSize());
		});
	}

	@Test
	void theStackWindowLeavesTheKeyboardWithTheBoard() throws Exception {
		onBoardInMain1(mw -> {
			openWindowOnASummon(mw, false);
			Window window = SwingUtilities.getWindowAncestor(mw.stackWindow.okButton());
			assertFalse(window.getFocusableWindowState(), "clicked, it would keep the key from the board");
			for (AbstractButton b : all(window, AbstractButton.class)) assertFalse(b.isFocusable(), "" + b);
		});
	}

	@Test
	void anEntryOfOnesOwnOffersAddAndPass() throws Exception {
		onBoardInMain1(mw -> {
			openWindowOnASummon(mw, false);
			assertEquals(List.of("Respond", "OK"), List.of(mw.stackWindow.respondButton().getText(), mw.stackWindow.okButton().getText()));
			mw.stackWindow.okButton().doClick();
			openWindowOnASummon(mw, true);
			assertEquals(List.of("Add", "Pass"), List.of(mw.stackWindow.respondButton().getText(), mw.stackWindow.okButton().getText()));
			assertFalse(mw.stackLetsP1Act());

			mw.stackWindow.respondButton().doClick();
			assertTrue(mw.stackLetsP1Act());
			CardData lent = TestCards.makeSummon("Lent", "Fire", 1, "");
			mw.showStackWindow();
			assertTrue(mw.stackLetsP1Act(), "asked for again while they add, it stays as it is");

			mw.stackWindow.okButton().doClick();
			assertEquals(0, mw.gameState.stackSize());
			assertNull(mw.stackWindow);

			openWindowOnASummon(mw, true);
			assertEquals("Press Add first", mw.borrowedCastBlockReason(lent));
		});
	}
}
