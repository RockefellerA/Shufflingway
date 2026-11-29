package shufflingway.graphics;

import javax.swing.*;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

/**
 * Transparent overlay installed on the frame's DRAG_LAYER that renders
 * in-flight card-slide animations without intercepting mouse events.
 */
public class CardSlideAnimator extends JComponent {

	public static final int TOTAL_FRAMES = 20;   // 320 ms at 16 ms/frame
	public static final int FRAME_MS     = 16;

	private static class Slide {
		final BufferedImage img;
		final Point         start, end;
		int frame;   // negative while waiting for the stagger delay to elapse

		Slide(BufferedImage img, Point start, Point end, int delayFrames) {
			this.img   = img;
			this.start = start;
			this.end   = end;
			this.frame = -delayFrames;
		}
	}

	private final List<Slide> slides = new ArrayList<>();
	private final Timer       timer;
	private final OverlayDirtyRegion dirty = new OverlayDirtyRegion();

	public CardSlideAnimator() {
		setOpaque(false);
		setFocusable(false);
		timer = new Timer(FRAME_MS, e -> tick());
		timer.setCoalesce(true);
	}

	/** Installs the animator on {@code frame}'s layered pane at DRAG_LAYER. */
	public static CardSlideAnimator install(JFrame frame) {
		CardSlideAnimator a  = new CardSlideAnimator();
		JLayeredPane      lp = frame.getRootPane().getLayeredPane();
		a.setBounds(0, 0, lp.getWidth(), lp.getHeight());
		lp.add(a, JLayeredPane.DRAG_LAYER);
		lp.addComponentListener(new ComponentAdapter() {
			@Override public void componentResized(ComponentEvent e) {
				a.setBounds(0, 0, lp.getWidth(), lp.getHeight());
			}
		});
		return a;
	}

	/**
	 * Queues a card-slide animation. Both points must already be in the
	 * layered-pane coordinate space and represent the center of {@code img},
	 * whatever its size — a bare card, or a slot render with the card already
	 * turned to its field state — and it is drawn at its logical size, so a
	 * {@link HiDpiCanvas} slides at full resolution. {@code delayFrames} ticks
	 * elapse before the card begins moving.
	 */
	public void startSlide(BufferedImage img, Point start, Point end, int delayFrames) {
		slides.add(new Slide(img, start, end, delayFrames));
		if (!timer.isRunning()) timer.start();
	}

	/** Never intercepts mouse events — the board components below stay active. */
	@Override
	public boolean contains(int x, int y) {
		return false;
	}

	/** Advances every slide one frame. Package-private so a test can step frames on the EDT. */
	void tick() {
		slides.removeIf(s -> { s.frame++; return s.frame >= TOTAL_FRAMES; });
		if (slides.isEmpty()) timer.stop();
		Rectangle now = null;
		for (Slide s : slides) {
			Point p = position(s);
			if (p == null) continue;
			int w = HiDpiCanvas.logicalWidth(s.img), h = HiDpiCanvas.logicalHeight(s.img);
			now = OverlayDirtyRegion.union(now, new Rectangle(
					p.x - w / 2 - OverlayDirtyRegion.PAD,
					p.y - h / 2 - OverlayDirtyRegion.PAD,
					w + 2 * OverlayDirtyRegion.PAD,
					h + 2 * OverlayDirtyRegion.PAD));
		}
		dirty.repaint(this, now);
	}

	/** Where {@code s}'s centre is this frame, or {@code null} while it waits out its delay. */
	private static Point position(Slide s) {
		if (s.frame <= 0) return null;
		double t = easeIn((double) s.frame / TOTAL_FRAMES);
		return new Point((int) Math.round(s.start.x + (s.end.x - s.start.x) * t),
				(int) Math.round(s.start.y + (s.end.y - s.start.y) * t));
	}

	@Override
	protected void paintComponent(Graphics g) {
		if (slides.isEmpty()) return;
		Graphics2D g2 = (Graphics2D) g.create();
		g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
				RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		for (Slide s : slides) {
			Point p = position(s);
			if (p == null) continue;   // still in stagger delay
			HiDpiCanvas.drawLogical(g2, s.img,
					p.x - HiDpiCanvas.logicalWidth(s.img)  / 2,
					p.y - HiDpiCanvas.logicalHeight(s.img) / 2);
		}
		g2.dispose();
	}

	/** Quadratic ease-in: card accelerates as it leaves the deck. */
	private static double easeIn(double t) {
		return t * t;
	}
}
