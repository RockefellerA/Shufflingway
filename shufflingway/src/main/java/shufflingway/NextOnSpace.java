package shufflingway;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

import javax.swing.AbstractAction;
import javax.swing.AbstractButton;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.KeyStroke;
import javax.swing.LayoutFocusTraversalPolicy;
import javax.swing.MenuSelectionManager;

/**
 * Has the space bar press the Next button from anywhere on the board.
 *
 * <p>It presses as the mouse does: down as the key goes down, and clicked as the key comes up. A key held down
 * repeats, so a click on the way down would run through one phase after another, and into the buttons of whatever
 * dialog the first one opened. With Next disabled it does nothing.
 *
 * <p>A text field being typed in has to keep the key for itself, as the chat bar does ({@link GameLogPanel}).
 */
final class NextOnSpace {

	private final JButton next;

	private NextOnSpace(JButton next) { this.next = next; }

	/**
	 * Binds the key in {@code frame}. Swing gives Space to a focused button first, and a button clicked with the mouse
	 * keeps the focus, so neither {@code next} nor the {@code others} on the board take it. What has it instead, when
	 * nothing is being typed or selected, is the window's root pane.
	 */
	static NextOnSpace install(JFrame frame, JButton next, AbstractButton... others) {
		NextOnSpace key = new NextOnSpace(next);
		next.setFocusable(false);
		for (AbstractButton b : others) b.setFocusable(false);
		frame.setFocusTraversalPolicy(new LayoutFocusTraversalPolicy() {
			@Override public Component getDefaultComponent(Container of) {
				return of == frame ? frame.getRootPane() : super.getDefaultComponent(of);
			}
		});
		key.bind(false, new AbstractAction() {
			/** An open menu has its own use for the key. */
			@Override public boolean isEnabled() { return MenuSelectionManager.defaultManager().getSelectedPath().length == 0; }
			@Override public void actionPerformed(ActionEvent e) {
				next.getModel().setArmed(true);
				next.getModel().setPressed(true);
			}
		});
		key.bind(true, new AbstractAction() {
			@Override public void actionPerformed(ActionEvent e) {
				next.getModel().setPressed(false);   // clicks, if still armed
				next.getModel().setArmed(false);
			}
		});
		frame.addWindowFocusListener(new WindowAdapter() {
			@Override public void windowLostFocus(WindowEvent e) { key.letGo(); }
		});
		return key;
	}

	private void bind(boolean onRelease, AbstractAction action) {
		KeyStroke space = KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0, onRelease);
		next.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(space, space);
		next.getActionMap().put(space, action);
	}

	/** Takes a press back without a click: the window will not hear the key come up. */
	void letGo() {
		next.getModel().setArmed(false);
		next.getModel().setPressed(false);
	}
}
