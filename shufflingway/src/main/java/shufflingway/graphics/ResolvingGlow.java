package shufflingway.graphics;

import shufflingway.UiScale;

import javax.swing.JComponent;
import javax.swing.Timer;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.Line2D;
import java.awt.geom.PathIterator;
import java.awt.geom.RoundRectangle2D;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * A comet of light running clockwise around the inside edge of one card, shown for as long as
 * that card's effect is under way: a damage-zone card whose EX Burst is resolving, or a card on
 * the field whose action or auto ability is on the Stack, choosing its targets, or resolving.
 *
 * <p>Overlays a single card rather than a whole zone: the effect belongs to that one card, and the
 * glow is what says which one. {@link #stop()} takes it away, and both ends cross-fade, so an
 * effect that turns out to have nothing to ask blinks rather than snapping — or, if it starts and
 * stops within one event, never shows at all.
 *
 * <p>Placed one of two ways. {@link #start(int)} names a damage slot and leaves it to the damage
 * panel's layout, which reads {@link #slotIndex()}, to lay the glow over that slot.
 * {@link #track(Supplier)} hands over the bounds instead, read again every frame, so the glow
 * follows a field card through a re-layout and goes dark if the card leaves the field.
 *
 * <p>A glow is active or waiting ({@link #setActive}). Active, the comet runs; waiting, it is a dim,
 * still ring, for a card whose effect is on the Stack below the one under way.
 *
 * <p>It never takes the mouse: the card underneath stays hoverable and clickable, which matters
 * when that card is one of the targets being chosen.
 */
public class ResolvingGlow extends JComponent {

	/** Seconds the head takes to travel the perimeter once. */
	private static final double REVOLUTION_SEC = 1.8;
	/** How much of the perimeter the trail behind the head covers. */
	private static final double TRAIL_FRAC = 0.36;
	/** Segments the perimeter is cut into; the trail is drawn from those that fall inside it. */
	private static final int SEGMENTS = 120;
	private static final int FADE_MS = 190;
	/** How long a running glow takes to ease between its active and waiting looks. */
	private static final int SETTLE_MS = 260;
	private static final int FRAME_MS = 16;

	private static final Color HALO = new Color(255, 178, 36);
	private static final Color MID  = new Color(255, 216, 104);
	private static final Color CORE = new Color(255, 242, 190);

	private static final float HALO_W = UiScale.scale(11f);
	private static final float MID_W  = UiScale.scale(6f);
	private static final float CORE_W = UiScale.scale(2.5f);
	private static final float CORNER = UiScale.scale(6f);

	/** Damage slot this is drawn over, or -1 when idle or tracking.  Read by the damage panel's layout. */
	private int slot = -1;
	/** Where to sit when following a field card, read every frame; {@code null} when not tracking. */
	private Supplier<Rectangle> tracking;
	private boolean fadingOut = false;
	private float opacity = 0f;
	/** Whether the comet runs, or the glow is a waiting card's still ring. */
	private boolean active = true;
	/** 1 for the comet, 0 for the still ring, and between them while easing towards {@link #active}. */
	private float activeLevel = 1f;

	/** Running while the glow is shown or fading; {@code null} when idle. */
	private Timer timer;
	private long lastFrameNs;
	/** Head position along the perimeter, 0..1 clockwise from the top-left corner. */
	private double head = 0;

	/** Equally spaced perimeter points, cached against the size they were built for. */
	private float[][] ring;
	private int ringW = -1, ringH = -1;

	/** Multiplies every layer's alpha; see {@link #ResolvingGlow(float)}. */
	private final float strength;

	/** A glow at the strength a damage slot's dark background wants. */
	public ResolvingGlow() {
		this(1f);
	}

	/**
	 * @param strength how much brighter than a damage slot's glow to draw: a field card's art is
	 *                 mostly light, and over it the slot's strength reads as a faint tint
	 */
	public ResolvingGlow(float strength) {
		this.strength = strength;
		setOpaque(false);
	}

	// ---- Public API ----------------------------------------------------------

	/** Arms the glow over damage slot {@code slotIndex} (0-6) and fades it in. */
	public void start(int slotIndex) {
		if (slotIndex < 0) return;
		if (slot != slotIndex) { slot = slotIndex; head = 0; }
		tracking = null;
		run();
		// The slot is only known to the layout once it is set, so ask for one now.
		revalidate();
		repaint();
	}

	/**
	 * Arms the glow over whatever {@code bounds} returns, in this component's parent's
	 * coordinates, and fades it in. Asked again every frame; {@code null} hides the glow without
	 * stopping it, as for a card that has left the field. Handed the bounds it is already
	 * following, before it has faded out, it carries on round from where it is; any others start
	 * its head again at the top-left corner.
	 */
	public void track(Supplier<Rectangle> bounds) {
		if (bounds == null) return;
		if (tracking != bounds) { tracking = bounds; head = 0; }
		slot = -1;
		run();
		follow();
		repaint();
	}

	/** Fades the glow out; the slot or the tracked card is released once it has gone. */
	public void stop() {
		if (timer == null) return;
		fadingOut = true;
	}

	/** The damage slot to sit over, or -1 when the glow is idle or tracking and wants no slot. */
	public int slotIndex() { return slot; }

	/** Whether the glow is shown or still fading out: false once {@link #stop()} has let it go. */
	public boolean isRunning() { return timer != null; }

	/**
	 * Runs the comet when {@code active}, the effect under way; otherwise shows a dim, still ring,
	 * an effect waiting its turn. A running glow eases from one look to the other, and an idle one
	 * fades in already in the look asked for.
	 */
	public void setActive(boolean active) {
		this.active = active;
		if (timer == null) activeLevel = active ? 1f : 0f;
	}

	/** Whether the comet runs, rather than the still ring of an effect waiting its turn. */
	public boolean isActive() { return active; }

	/** Never under the mouse, so the card beneath keeps its hover and its clicks. */
	@Override
	public boolean contains(int x, int y) {
		return false;
	}

	private void run() {
		fadingOut = false;
		lastFrameNs = System.nanoTime();
		if (timer == null) {
			timer = new Timer(FRAME_MS, e -> step());
			timer.start();
		}
	}

	/** Moves onto the tracked bounds, or off the board when there are none. */
	private void follow() {
		if (tracking == null) return;
		Rectangle r = tracking.get();
		if (r == null) r = new Rectangle();
		if (!r.equals(getBounds())) setBounds(r);
	}

	// ---- Animation -----------------------------------------------------------

	private void step() {
		long now = System.nanoTime();
		double dt = (now - lastFrameNs) / 1_000_000_000.0;
		lastFrameNs = now;
		// A stalled EDT (a card image decode, a dialog opening) can hand us an arbitrarily long
		// frame; clamping keeps the head from jumping most of the way round in one step.
		dt = Math.min(dt, 0.05);

		head = (head + dt / REVOLUTION_SEC) % 1.0;
		follow();

		float delta = (float) (dt * 1000.0 / FADE_MS);
		opacity = fadingOut ? Math.max(0f, opacity - delta) : Math.min(1f, opacity + delta);
		float settle = (float) (dt * 1000.0 / SETTLE_MS);
		activeLevel = active ? Math.min(1f, activeLevel + settle) : Math.max(0f, activeLevel - settle);
		if (fadingOut && opacity <= 0f) {
			timer.stop();
			timer = null;
			fadingOut = false;
			if (tracking != null) {
				tracking = null;
				setBounds(0, 0, 0, 0);
			}
			slot = -1;
			revalidate();
		}
		repaint();
	}

	// ---- Rendering -----------------------------------------------------------

	@Override
	protected void paintComponent(Graphics g0) {
		int w = getWidth(), h = getHeight();
		if (opacity <= 0f || w <= 0 || h <= 0) return;

		float inset = HALO_W / 2f + 1f;
		if (w <= inset * 2 || h <= inset * 2) return;

		Shape path = new RoundRectangle2D.Float(inset, inset, w - inset * 2, h - inset * 2,
				CORNER, CORNER);
		float[][] pts = ring(path, w, h);

		Graphics2D g = (Graphics2D) g0.create();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

		// A slow breath under the comet, so a slot whose head is on the far side still reads as lit.
		// A waiting glow's ring holds still instead, a little brighter, as it has no comet on it.
		float breath = (float) (0.85 + 0.15 * Math.sin(head * 2 * Math.PI * 2));
		drawPass(g, path, pts, HALO, HALO_W, 0.16f, 0.07f * breath, 0.09f);
		drawPass(g, path, pts, MID,  MID_W,  0.26f, 0.05f * breath, 0.10f);
		drawPass(g, path, pts, CORE, CORE_W, 0.52f, 0.03f * breath, 0.16f);

		g.dispose();
	}

	/**
	 * Strokes one layer of the glow: a ring the whole way round, at {@code baseAlpha} while active
	 * and {@code waitingAlpha} while waiting, then while active the comet's trail on top of it,
	 * brightest at the head and falling away behind.
	 */
	private void drawPass(Graphics2D g, Shape path, float[][] pts,
			Color color, float width, float peakAlpha, float baseAlpha, float waitingAlpha) {
		g.setStroke(new BasicStroke(width, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

		float ring = waitingAlpha + (baseAlpha - waitingAlpha) * activeLevel;
		g.setColor(alpha(color, ring * opacity));
		g.draw(path);
		if (activeLevel <= 0f) return;

		for (int i = 0; i < SEGMENTS; i++) {
			// Distance back along the perimeter from the head to this segment, wrapped into 0..1.
			double behind = (head - i / (double) SEGMENTS + 1.0) % 1.0;
			if (behind > TRAIL_FRAC) continue;
			double falloff = 1.0 - behind / TRAIL_FRAC;
			float a = (float) (peakAlpha * falloff * falloff * opacity * activeLevel);
			if (a < 0.015f) continue;
			g.setColor(alpha(color, a));
			float[] p = pts[i], q = pts[i + 1];
			g.draw(new Line2D.Float(p[0], p[1], q[0], q[1]));
		}
	}

	private Color alpha(Color c, float a) {
		return new Color(c.getRed(), c.getGreen(), c.getBlue(),
				Math.round(Math.max(0f, Math.min(1f, a * strength)) * 255f));
	}

	// ---- Perimeter geometry --------------------------------------------------

	/** {@link #SEGMENTS}+1 equally spaced points round {@code path}, the last repeating the first. */
	private float[][] ring(Shape path, int w, int h) {
		if (ring != null && ringW == w && ringH == h) return ring;
		ring = resample(path, SEGMENTS);
		ringW = w;
		ringH = h;
		return ring;
	}

	private static float[][] resample(Shape path, int n) {
		List<double[]> flat = new ArrayList<>();
		double[] seg = new double[6];
		for (PathIterator it = path.getPathIterator(null, 0.25); !it.isDone(); it.next()) {
			int type = it.currentSegment(seg);
			if (type == PathIterator.SEG_MOVETO || type == PathIterator.SEG_LINETO)
				flat.add(new double[]{ seg[0], seg[1] });
		}
		if (flat.size() < 2) return new float[n + 1][2];
		// Shoelace: with y running down the screen, a positive area means the points already run
		// clockwise.  RoundRectangle2D does, but deriving it beats asserting it.
		double area = 0;
		for (int i = 0; i < flat.size(); i++) {
			double[] a = flat.get(i), b = flat.get((i + 1) % flat.size());
			area += a[0] * b[1] - b[0] * a[1];
		}
		if (area < 0) java.util.Collections.reverse(flat);

		flat.add(flat.get(0).clone());   // close the loop so the walk below can cross the seam
		double[] cum = new double[flat.size()];
		for (int i = 1; i < flat.size(); i++) {
			double[] a = flat.get(i - 1), b = flat.get(i);
			cum[i] = cum[i - 1] + Math.hypot(b[0] - a[0], b[1] - a[1]);
		}
		double total = cum[cum.length - 1];

		float[][] out = new float[n + 1][2];
		int cursor = 1;
		for (int k = 0; k <= n; k++) {
			double target = total * k / n;
			while (cursor < cum.length - 1 && cum[cursor] < target) cursor++;
			double span = cum[cursor] - cum[cursor - 1];
			double t = span == 0 ? 0 : (target - cum[cursor - 1]) / span;
			double[] a = flat.get(cursor - 1), b = flat.get(cursor);
			out[k][0] = (float) (a[0] + (b[0] - a[0]) * t);
			out[k][1] = (float) (a[1] + (b[1] - a[1]) * t);
		}
		return out;
	}
}
