package shufflingway;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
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

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The space bar as a click on Next ({@link NextOnSpace}), from wherever on the board the keyboard is. */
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
}
