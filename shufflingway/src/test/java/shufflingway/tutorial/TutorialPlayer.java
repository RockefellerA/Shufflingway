package shufflingway.tutorial;

import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.event.InputEvent;
import java.awt.event.MouseEvent;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

import javax.swing.AbstractButton;
import javax.swing.JFrame;
import javax.swing.JLayeredPane;
import javax.swing.JMenuItem;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;
import javax.swing.SwingUtilities;

/**
 * Does what the tutorial asks, with clicks sent where a mouse would send them: to whatever is topmost
 * at the point the arrow aims for.
 */
final class TutorialPlayer {

	private final JFrame frame;

	TutorialPlayer(JFrame frame) { this.frame = frame; }

	static <T> T onEdt(Callable<T> task) throws Exception {
		FutureTask<T> f = new FutureTask<>(task);
		SwingUtilities.invokeLater(f);
		return f.get();
	}

	/** Clicks where the arrow aims, on whatever is topmost there, as the mouse would. */
	static void clickTarget(CoachOverlay.Target target) {
		JLayeredPane layers = SwingUtilities.getRootPane(target.component()).getLayeredPane();
		Point2D aim = target.aimIn(layers);
		Point p = new Point((int) aim.getX(), (int) aim.getY());
		Component hit = SwingUtilities.getDeepestComponentAt(layers, p.x, p.y);
		Point in = SwingUtilities.convertPoint(layers, p, hit);
		for (int id : new int[] { MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED })
			hit.dispatchEvent(new MouseEvent(hit, id, System.currentTimeMillis(), InputEvent.BUTTON1_DOWN_MASK,
					in.x, in.y, 1, false, MouseEvent.BUTTON1));
	}

	/** Does what the step on screen asks; each click runs as its own event, since one can open a modal dialog. */
	void doStep(Tutorial t) throws Exception {
		TutorialStep s = onEdt(t::step);
		if (s == null) return;
		switch (s.kind) {
			case TELL -> SwingUtilities.invokeLater(() -> {
				if (t.step() == s) button(frame.getLayeredPane(), "Next", "Next topic", "Finish").doClick(0);
			});
			case ASK, PAY -> {
				SwingUtilities.invokeLater(() -> {
					CoachOverlay.Target target = t.step() == s && !s.isDone() ? s.target().get() : null;
					if (target != null) clickTarget(target);
				});
				if (s.prompt.endsWith("then Play")) {
					JMenuItem play = onEdt(() -> menuItem("Play"));
					SwingUtilities.invokeLater(() -> {
						MenuSelectionManager.defaultManager().clearSelectedPath();
						play.doClick(0);
					});
				}
			}
			case WATCH -> { }
		}
	}

	private static JMenuItem menuItem(String text) {
		for (MenuElement e : MenuSelectionManager.defaultManager().getSelectedPath())
			for (MenuElement k : e.getSubElements())
				if (k instanceof JMenuItem i && text.equals(i.getText())) return i;
		throw new AssertionError("no " + text + " in the card's menu");
	}

	private static AbstractButton button(Container root, String... texts) {
		for (Component c : all(root))
			if (c instanceof AbstractButton b && b.isShowing() && List.of(texts).contains(b.getText())) return b;
		throw new AssertionError("no " + List.of(texts));
	}

	private static List<Component> all(Container root) {
		List<Component> out = new ArrayList<>();
		for (Component c : root.getComponents()) {
			out.add(c);
			if (c instanceof Container k) out.addAll(all(k));
		}
		return out;
	}
}
