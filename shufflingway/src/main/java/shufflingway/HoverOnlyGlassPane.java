package shufflingway;

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import shufflingway.graphics.HoverThrough;

/**
 * A glass pane that swallows clicks on the board but lets the pointer through, so hovering a card
 * still zooms it while this client waits on the opponent — and fades the board's controls, so what
 * cannot be clicked does not look as though it can.
 *
 * <p>{@link HoverThrough} does the letting through; presses, releases, clicks, drags and the wheel
 * stop here.
 *
 * <p><b>The controls are faded by painting, not disabled.</b> Turn flow keeps running under a wait
 * and enables and disables them as it goes — the Next button above all — so switching them off and
 * restoring them afterwards would undo whatever it did meanwhile. The menu bar, buttons and
 * editable text fields are painted over in the colour around them instead, and hover is not
 * forwarded to them, so they do not light up either. Controls already disabled are left as they
 * are, since they already look it.
 */
final class HoverOnlyGlassPane extends JPanel {

	/** How strongly a control is faded toward the colour around it, out of 255. */
	private static final int FADE_ALPHA = 150;

	/** One faded control: where it lies in this pane, and the colour it is faded toward. */
	record Faded(Rectangle bounds, Color toward) {}

	/** What the glass pane covers: the frame's layered pane, menu bar included. */
	private final Container board;
	private final HoverThrough hover;

	HoverOnlyGlassPane(Container board) {
		this.board = board;
		setOpaque(false);
		hover = HoverThrough.install(this, board);
	}

	@Override
	public void setVisible(boolean visible) {
		if (!visible) hover.forget();
		super.setVisible(visible);
	}

	@Override
	protected void paintComponent(Graphics g) {
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			for (Faded f : fadedControls()) {
				g2.setColor(f.toward());
				g2.fill(f.bounds());
			}
		} finally {
			g2.dispose();
		}
	}

	/** The controls this pane fades as it stands, in its own coordinates. */
	List<Faded> fadedControls() {
		List<Faded> out = new ArrayList<>();
		collectControls(board, out);
		return out;
	}

	private void collectControls(Container parent, List<Faded> out) {
		for (Component c : parent.getComponents()) {
			if (!c.isShowing()) continue;
			if (HoverThrough.isControl(c)) {
				if (c.isEnabled())
					out.add(new Faded(SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), this),
							fadeToward(c)));
			} else if (c instanceof Container k) {
				collectControls(k, out);
			}
		}
	}

	/** The background showing around {@code c} — its nearest opaque ancestor's — made translucent. */
	private static Color fadeToward(Component c) {
		Component around = c.getParent();
		while (around != null && !around.isOpaque()) around = around.getParent();
		Color bg = around != null ? around.getBackground() : c.getBackground();
		return new Color(bg.getRed(), bg.getGreen(), bg.getBlue(), FADE_ALPHA);
	}
}
