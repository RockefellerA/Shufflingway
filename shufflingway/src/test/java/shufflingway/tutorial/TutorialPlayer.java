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
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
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
		// Swing passes over what does not listen for the mouse, such as a plain label, to what holds it.
		while (hit.getMouseListeners().length == 0 && hit.getParent() != null) hit = hit.getParent();
		Point in = SwingUtilities.convertPoint(layers, p, hit);
		for (int id : new int[] { MouseEvent.MOUSE_PRESSED, MouseEvent.MOUSE_RELEASED, MouseEvent.MOUSE_CLICKED })
			hit.dispatchEvent(new MouseEvent(hit, id, System.currentTimeMillis(), InputEvent.BUTTON1_DOWN_MASK,
					in.x, in.y, 1, false, MouseEvent.BUTTON1));
	}

	/** Does what the step on screen asks; each click runs as its own event, since one can open a modal dialog. */
	void doStep(Tutorial t) throws Exception { doStep(t, onEdt(t::step)); }

	/** Does {@code s}, unless the tutorial has gone on from it. */
	void doStep(Tutorial t, TutorialStep s) throws Exception {
		if (s == null) return;
		switch (s.kind) {
			case TELL, PAUSE -> SwingUtilities.invokeLater(() -> {
				if (t.step() == s) button(frame.getLayeredPane(), "Next", "Next topic", "Finish").doClick(0);
			});
			case ASK, PAY -> {
				boolean[] clicked = new boolean[1];
				SwingUtilities.invokeLater(() -> {
					CoachOverlay.Target target = t.step() == s && !s.isDone() ? s.target().get() : null;
					if (target == null) return;
					clicked[0] = true;
					clickTarget(target);
				});
				int menu = s.prompt.indexOf("then Play");
				if (menu >= 0) {
					String choice = s.prompt.substring(menu + "then ".length());
					// No click, no menu: the step was done, and the tutorial about to go on from it.
					JMenuItem play = onEdt(() -> clicked[0] ? menuItem(choice) : null);
					if (play != null) SwingUtilities.invokeLater(() -> {
						MenuSelectionManager.defaultManager().clearSelectedPath();
						play.doClick(0);
					});
				}
			}
			case WATCH -> { }
		}
	}

	/** What the coach is saying, on the board. */
	CoachDialog dialog() {
		return all(frame.getLayeredPane()).stream().filter(CoachDialog.class::isInstance)
				.map(CoachDialog.class::cast).findFirst().orElseThrow();
	}

	/** Presses the row that says {@code text} in the contents list, opening the list first. */
	void clickContents(String text) {
		CoachContents contents = all(frame.getLayeredPane()).stream().filter(CoachContents.class::isInstance)
				.map(CoachContents.class::cast).findFirst().orElseThrow();
		if (!contents.isOpen()) clickTarget(CoachOverlay.Target.whole((JComponent) contents.getComponent(0)));
		for (Component c : all(contents))
			if (c instanceof JLabel l && l.isShowing() && l.getText() != null && l.getText().endsWith(text)) {
				clickTarget(CoachOverlay.Target.whole(l));
				return;
			}
		throw new AssertionError("no " + text + " in the contents");
	}

	/** The choices in the card's menu that is open. */
	static List<JMenuItem> menuItems() {
		List<JMenuItem> items = new ArrayList<>();
		for (MenuElement e : MenuSelectionManager.defaultManager().getSelectedPath())
			for (MenuElement k : e.getSubElements())
				if (k instanceof JMenuItem i) items.add(i);
		return items;
	}

	private static JMenuItem menuItem(String text) {
		return menuItems().stream().filter(i -> text.equals(i.getText())).findFirst()
				.orElseThrow(() -> new AssertionError("no " + text + " in the card's menu"));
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
