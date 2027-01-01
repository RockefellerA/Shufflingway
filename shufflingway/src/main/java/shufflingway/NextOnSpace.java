package shufflingway;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.function.Supplier;

import javax.swing.AbstractAction;
import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.KeyStroke;
import javax.swing.LayoutFocusTraversalPolicy;
import javax.swing.MenuSelectionManager;

/**
 * Has the space bar press the button that moves the game on, from anywhere on the board: Next, or the Stack
 * window's OK while that window is up ({@code MainWindow.buttonForSpace}).
 *
 * <p>It presses as the mouse does: down as the key goes down, and clicked as the key comes up. A key held down
 * repeats, so a click on the way down would run through one phase after another, and into the buttons of whatever
 * dialog the first one opened. The button is settled as the key goes down, and clicked only if Space is still for
 * it as the key comes up. With that button disabled it does nothing.
 *
 * <p>A text field being typed in has to keep the key for itself, as the chat bar does ({@link GameLogPanel}).
 */
final class NextOnSpace {

	/** How long a press is ignored once the Stack window has come up or gone ({@link #pause}). */
	static final int PAUSE_MS = 300;

	private final Supplier<JButton> target;
	/** The button this press is on, or {@code null} for none. */
	private JButton pressed;
	/** Whether the key is down: what comes from it until it is up again is the key repeating. */
	private boolean down;
	private long    pausedUntil = System.nanoTime();

	private NextOnSpace(Supplier<JButton> target) { this.target = target; }

	/**
	 * Binds the key in {@code frame}. Swing gives Space to a focused button first, and a button clicked with the mouse
	 * keeps the focus, so neither {@code next} nor the {@code others} on the board take it. What has it instead, when
	 * nothing is being typed or selected, is the window's root pane.
	 *
	 * @param target the button Space is for, asked each time; {@code null} from it for none
	 */
	static NextOnSpace install(JFrame frame, JButton next, Supplier<JButton> target, AbstractButton... others) {
		NextOnSpace key = new NextOnSpace(target);
		next.setFocusable(false);
		for (AbstractButton b : others) b.setFocusable(false);
		frame.setFocusTraversalPolicy(new LayoutFocusTraversalPolicy() {
			@Override public Component getDefaultComponent(Container of) {
				return of == frame ? frame.getRootPane() : super.getDefaultComponent(of);
			}
		});
		key.bind(frame, false, new AbstractAction() {
			/** An open menu has its own use for the key. */
			@Override public boolean isEnabled() { return MenuSelectionManager.defaultManager().getSelectedPath().length == 0; }
			@Override public void actionPerformed(ActionEvent e) { key.press(); }
		});
		key.bind(frame, true, new AbstractAction() {
			@Override public void actionPerformed(ActionEvent e) { key.release(); }
		});
		frame.addWindowFocusListener(new WindowAdapter() {
			@Override public void windowLostFocus(WindowEvent e) { key.letGo(); }
		});
		return key;
	}

	/** On the root pane rather than on Next, whose bindings are dead while it is disabled, as it is when the opponent plays. */
	private void bind(JFrame frame, boolean onRelease, AbstractAction action) {
		KeyStroke space = KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0, onRelease);
		frame.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(space, space);
		frame.getRootPane().getActionMap().put(space, action);
	}

	private void press() {
		if (down) return;
		down = true;
		if (System.nanoTime() - pausedUntil < 0) return;
		pressed = target.get();
		if (pressed == null) return;
		pressed.getModel().setArmed(true);
		pressed.getModel().setPressed(true);
	}

	private void release() {
		JButton button = pressed;
		if (button != null && target.get() != button) button.getModel().setArmed(false);
		down    = false;
		pressed = null;
		if (button == null) return;
		button.getModel().setPressed(false);   // clicks, if still armed
		button.getModel().setArmed(false);
	}

	/** Takes a press back without a click: the window will not hear the key come up. */
	void letGo() {
		if (pressed != null) pressed.getModel().setArmed(false);
		release();
	}

	/**
	 * Ignores the key for a moment, since what it is for has just changed: a tap meant for Next would pass the entry
	 * in a Stack window the player has not read yet, and one meant for that window would end the phase behind it. A
	 * press ignored this way stays ignored until the key has come up, however long it is held.
	 */
	void pause() {
		pausedUntil = System.nanoTime() + PAUSE_MS * 1_000_000L;
	}
}
