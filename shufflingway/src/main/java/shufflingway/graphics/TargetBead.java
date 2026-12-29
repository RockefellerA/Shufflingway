package shufflingway.graphics;

import shufflingway.UiScale;

import javax.swing.JComponent;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Container;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RadialGradientPaint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.util.function.Supplier;

/**
 * A red glowing bead at the center-top of a card on the field that an entry on the Stack targets,
 * the counterpart of the golden {@link ResolvingGlow} round the card whose ability it is.
 *
 * <p>It sits on the middle of the top edge of whatever bounds it was handed, read again every frame,
 * so it follows the card through a re-layout and goes dark if the card leaves the field.
 *
 * <p>A bead is active or waiting ({@link #setActive}). Active, it is bright and pulses; waiting, it is
 * dim and still, for a target of an entry lower on the Stack.
 *
 * <p>{@link #stop()} fades it out, after which it takes itself off its parent: a bead marks one card
 * once. It never takes the mouse, so the card underneath stays hoverable and clickable.
 */
public class TargetBead extends JComponent {

	private static final double PULSE_SEC = 1.3;
	private static final int FADE_MS = 190;
	/** How long a bead takes to ease between its active and waiting looks. */
	private static final int SETTLE_MS = 260;
	private static final int FRAME_MS = 16;

	private static final float ORB_R  = UiScale.scale(9f);
	private static final float HALO_R = UiScale.scale(24f);

	private static final Color HALO  = new Color(255, 32, 32);
	private static final Color SHINE = new Color(255, 214, 200);
	private static final Color BODY  = new Color(244, 36, 36);
	private static final Color EDGE  = new Color(120, 0, 8);
	private static final Color RIM   = new Color(40, 0, 0);

	private final Supplier<Rectangle> card;
	private final Timer timer = new Timer(FRAME_MS, e -> step());
	private long lastFrameNs;
	private double pulse = 0;
	private float opacity = 0f;
	private boolean fadingOut = false;
	private boolean active;
	/** 1 for the active look, 0 for the waiting one, and between them while easing towards {@link #active}. */
	private float activeLevel;

	/**
	 * @param card   the targeted card's bounds in this component's parent's coordinates, asked every
	 *               frame; {@code null} from it hides the bead without stopping it
	 * @param active whether it starts in the active look
	 */
	public TargetBead(Supplier<Rectangle> card, boolean active) {
		this.card = card;
		this.active = active;
		this.activeLevel = active ? 1f : 0f;
		setOpaque(false);
	}

	/** Fades the bead in over its card. */
	public void start() {
		lastFrameNs = System.nanoTime();
		follow();
		timer.start();
	}

	/** Fades the bead out, and then takes it off its parent. */
	public void stop() { fadingOut = true; }

	/** Bright and pulsing when {@code active}, the entry about to resolve; dim and still when it waits its turn. */
	public void setActive(boolean active) { this.active = active; }

	public boolean isActive() { return active; }

	/** Never under the mouse, so the card beneath keeps its hover and its clicks. */
	@Override
	public boolean contains(int x, int y) { return false; }

	/** Moves onto the middle of the card's top edge, or off the board when it has no bounds. */
	private void follow() {
		Rectangle on = card.get();
		int r = (int) Math.ceil(HALO_R);
		Rectangle at = on == null ? new Rectangle()
				: new Rectangle((int) Math.round(on.getCenterX()) - r, on.y - r, r * 2, r * 2);
		if (!at.equals(getBounds())) setBounds(at);
	}

	private void step() {
		long now = System.nanoTime();
		// Clamped, so a stalled EDT does not jump the pulse or the fade.
		double dt = Math.min((now - lastFrameNs) / 1_000_000_000.0, 0.05);
		lastFrameNs = now;
		pulse = (pulse + dt / PULSE_SEC) % 1.0;
		follow();

		float fade = (float) (dt * 1000.0 / FADE_MS), settle = (float) (dt * 1000.0 / SETTLE_MS);
		opacity = fadingOut ? Math.max(0f, opacity - fade) : Math.min(1f, opacity + fade);
		activeLevel = active ? Math.min(1f, activeLevel + settle) : Math.max(0f, activeLevel - settle);
		repaint();
		if (fadingOut && opacity <= 0f) {
			timer.stop();
			Container parent = getParent();
			if (parent != null) parent.remove(this);
		}
	}

	@Override
	protected void paintComponent(Graphics g0) {
		if (opacity <= 0f || getWidth() <= 0) return;
		Graphics2D g = (Graphics2D) g0.create();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		float cx = getWidth() / 2f, cy = getHeight() / 2f;

		float beat = (float) (0.5 + 0.5 * Math.sin(pulse * 2 * Math.PI));
		float halo = eased(0.22f, 0.65f + 0.35f * beat);
		g.setPaint(new RadialGradientPaint(cx, cy, HALO_R, new float[] {0f, 0.38f, 1f},
				new Color[] {alpha(HALO, halo), alpha(HALO, halo * 0.75f), alpha(HALO, 0f)}));
		g.fill(disc(cx, cy, HALO_R));

		float orb = eased(0.62f, 1f);
		// A dark rim, so the bead stands off red and light art alike.
		g.setPaint(alpha(RIM, orb * 0.8f));
		g.fill(disc(cx, cy, ORB_R + UiScale.scale(1.5f)));
		g.setPaint(new RadialGradientPaint(new Point2D.Float(cx, cy), ORB_R,
				new Point2D.Float(cx - ORB_R * 0.35f, cy - ORB_R * 0.4f), new float[] {0f, 0.42f, 1f},
				new Color[] {alpha(SHINE, eased(0.35f, 1f)), alpha(BODY, orb), alpha(EDGE, orb)},
				RadialGradientPaint.CycleMethod.NO_CYCLE));
		g.fill(disc(cx, cy, ORB_R));
		g.dispose();
	}

	/** Between the {@code waiting} look's value and the {@code lit} one's, by how far the bead has eased. */
	private float eased(float waiting, float lit) { return waiting + (lit - waiting) * activeLevel; }

	private static Ellipse2D disc(float cx, float cy, float r) {
		return new Ellipse2D.Float(cx - r, cy - r, r * 2, r * 2);
	}

	private Color alpha(Color c, float a) {
		return new Color(c.getRed(), c.getGreen(), c.getBlue(),
				Math.round(Math.max(0f, Math.min(1f, a * opacity)) * 255f));
	}
}
