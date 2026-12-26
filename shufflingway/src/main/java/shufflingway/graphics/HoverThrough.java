package shufflingway.graphics;

import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;

import javax.swing.AbstractButton;
import javax.swing.JComponent;
import javax.swing.JMenuBar;
import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

/**
 * Lets the pointer through a component that covers the board and takes its clicks, so hovering a card
 * still zooms it.
 *
 * <p>Swing sends every mouse event over a cover to the cover itself, enter and exit included, and the
 * board's hover zoom is exactly those: each card's {@code mouseEntered} and {@code mouseExited}. So
 * movement is forwarded to the component under the pointer, and the enter and exit synthesised as it
 * crosses from one to the next, the way Swing's own dispatcher does. Presses, releases, clicks, drags
 * and the wheel go no further than the cover.
 *
 * <p>Hover is not forwarded to a control, which would only light up for a click that cannot land.
 */
public final class HoverThrough extends MouseAdapter {

	private final JComponent over;
	private final Container  board;
	/** The component the pointer was last forwarded to, or {@code null} when it is over none. */
	private Component hovered;

	private HoverThrough(JComponent over, Container board) {
		this.over  = over;
		this.board = board;
	}

	/** Has {@code over} take the mouse from {@code board}, all but its hover. {@code board} must not hold {@code over}. */
	public static HoverThrough install(JComponent over, Container board) {
		HoverThrough hover = new HoverThrough(over, board);
		over.addMouseListener(hover);
		over.addMouseMotionListener(hover);
		over.addMouseWheelListener(e -> {});
		return hover;
	}

	/**
	 * Forgets the component under the pointer, for a cover that is going away. It hears nothing more,
	 * and Swing's dispatcher resumes with the component there: a card hovered through the cover is
	 * entered again, and exited when the pointer leaves it.
	 */
	public void forget() { hovered = null; }

	/** A menu bar, button or editable field: something that acts when clicked or typed into. */
	public static boolean isControl(Component c) {
		return c instanceof JMenuBar || c instanceof AbstractButton
				|| (c instanceof JTextComponent t && t.isEditable());
	}

	@Override public void mouseMoved(MouseEvent e)   { hoverAt(e); }
	@Override public void mouseEntered(MouseEvent e) { hoverAt(e); }

	@Override
	public void mouseExited(MouseEvent e) {
		if (hovered != null) send(hovered, MouseEvent.MOUSE_EXITED, e);
		hovered = null;
	}

	private void hoverAt(MouseEvent e) {
		Component under = listenerAt(e.getX(), e.getY());
		if (under != hovered) {
			if (hovered != null) send(hovered, MouseEvent.MOUSE_EXITED, e);
			hovered = under;
			if (under != null) send(under, MouseEvent.MOUSE_ENTERED, e);
		}
		if (under != null && e.getID() == MouseEvent.MOUSE_MOVED) send(under, MouseEvent.MOUSE_MOVED, e);
	}

	/**
	 * The deepest component under the point that listens to the mouse — the one Swing would have
	 * delivered to with the cover out of the way — or {@code null} when that is a control.
	 */
	private Component listenerAt(int x, int y) {
		Point p = SwingUtilities.convertPoint(over, x, y, board);
		Component c = SwingUtilities.getDeepestComponentAt(board, p.x, p.y);
		while (c != null && c != board && c.getMouseListeners().length == 0
				&& c.getMouseMotionListeners().length == 0)
			c = c.getParent();
		if (c == null || c == board) return null;
		for (Component k = c; k != null && k != board; k = k.getParent())
			if (isControl(k)) return null;
		return c;
	}

	private void send(Component to, int id, MouseEvent from) {
		MouseEvent converted = SwingUtilities.convertMouseEvent(over, from, to);
		to.dispatchEvent(new MouseEvent(to, id, from.getWhen(), from.getModifiersEx(),
				converted.getX(), converted.getY(), 0, false, MouseEvent.NOBUTTON));
	}
}
