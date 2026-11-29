package shufflingway.graphics;

import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.geom.AffineTransform;
import java.awt.image.AbstractMultiResolutionImage;
import java.awt.image.BufferedImage;
import java.awt.image.ImageObserver;
import java.util.List;

/**
 * A canvas held at the screen's resolution rather than the board's: {@code scale} times its
 * logical size in pixels. A Retina display draws each board pixel with 2x2 device pixels, and
 * Windows display scaling at 150% with 1.5x1.5. A card scaled down to its size in board pixels is
 * blown back up by the screen and reads soft. A card drawn on this canvas keeps every pixel the
 * screen has for it.
 *
 * <p>{@link #createGraphics} comes pre-scaled, so code that draws on the canvas in board
 * coordinates, such as the glows, pills, counters and trait tabs, lands on device pixels without
 * knowing. {@link #display} hands the canvas to an icon at its logical size.
 *
 * <p>Only made on a scaled screen. At 100% the cards are plain {@link BufferedImage}s, and every
 * helper here passes one through unchanged.
 */
public final class HiDpiCanvas extends BufferedImage {

	private final int logicalW;
	private final int logicalH;

	public HiDpiCanvas(int logicalW, int logicalH, double scale) {
		super(pixels(logicalW, scale), pixels(logicalH, scale), TYPE_INT_ARGB);
		this.logicalW = logicalW;
		this.logicalH = logicalH;
	}

	private static int pixels(int logical, double scale) {
		return Math.max(1, (int) Math.round(logical * scale));
	}

	/** A Graphics in board coordinates: (0, 0) to the logical size covers every pixel. */
	@Override
	public Graphics2D createGraphics() {
		Graphics2D g = super.createGraphics();
		g.scale(getWidth() / (double) logicalW, getHeight() / (double) logicalH);
		return g;
	}

	/** {@code img}'s width in board pixels. */
	public static int logicalWidth(BufferedImage img) {
		return img instanceof HiDpiCanvas c ? c.logicalW : img.getWidth();
	}

	/** {@code img}'s height in board pixels. */
	public static int logicalHeight(BufferedImage img) {
		return img instanceof HiDpiCanvas c ? c.logicalH : img.getHeight();
	}

	/** Device pixels per board pixel in {@code img}: 1 for a plain image. */
	public static double scaleOf(BufferedImage img) {
		return img instanceof HiDpiCanvas c ? c.getWidth() / (double) c.logicalW : 1.0;
	}

	/**
	 * A blank ARGB canvas of the given logical size, at {@code like}'s resolution: a plain image of
	 * that size when {@code like} is one.
	 */
	public static BufferedImage blank(BufferedImage like, int logicalW, int logicalH) {
		return like instanceof HiDpiCanvas
				? new HiDpiCanvas(logicalW, logicalH, scaleOf(like))
				: new BufferedImage(logicalW, logicalH, TYPE_INT_ARGB);
	}

	/** A Graphics addressing {@code img}'s own pixels, for work done in pixels rather than board coordinates. */
	public static Graphics2D pixelGraphics(BufferedImage img) {
		return img instanceof HiDpiCanvas c ? c.pixelGraphics() : img.createGraphics();
	}

	private Graphics2D pixelGraphics() {
		return super.createGraphics();
	}

	/** Draws {@code img} at its logical size: pixel for pixel onto a canvas of the same scale. */
	public static void drawLogical(Graphics2D g, BufferedImage img, int x, int y) {
		g.drawImage(img, x, y, logicalWidth(img), logicalHeight(img), null);
	}

	/**
	 * Draws {@code img} through {@code at}, which maps the image's board coordinates: a canvas
	 * is shrunk to its logical size first. A plain image is drawn through {@code at} as it is.
	 */
	public static void drawLogical(Graphics2D g, BufferedImage img, AffineTransform at) {
		if (img instanceof HiDpiCanvas c) {
			at = new AffineTransform(at);
			at.scale(c.logicalW / (double) c.getWidth(), c.logicalH / (double) c.getHeight());
		}
		g.drawImage(img, at, null);
	}

	/**
	 * {@code img} ready for an {@link javax.swing.ImageIcon}. A {@code HiDpiCanvas} becomes an
	 * image that reports its logical size and draws from its full pixels. Anything else is
	 * returned as it is.
	 */
	public static Image display(Image img) {
		return img instanceof HiDpiCanvas c ? new Display(c) : img;
	}

	/**
	 * The {@link BufferedImage} an icon's image draws from, at its full resolution: the canvas
	 * behind a {@link #display} image, or a {@code BufferedImage} itself. {@code null} for anything
	 * else, such as a toolkit image from {@link Image#getScaledInstance}.
	 */
	public static BufferedImage bufferOf(Image img) {
		if (img instanceof Display d) return d.canvas;
		return img instanceof BufferedImage bi ? bi : null;
	}

	/**
	 * A canvas as Swing sees it: its logical size for layout, its full pixels for drawing. Java2D
	 * asks a multi-resolution image for the variant matching the device pixels it is drawing to,
	 * so on a scaled screen the canvas goes onto the screen pixel for pixel.
	 */
	private static final class Display extends AbstractMultiResolutionImage {
		private final HiDpiCanvas canvas;

		Display(HiDpiCanvas canvas) {
			this.canvas = canvas;
		}

		@Override public int getWidth(ImageObserver observer)  { return canvas.logicalW; }
		@Override public int getHeight(ImageObserver observer) { return canvas.logicalH; }
		@Override protected Image getBaseImage()              { return canvas; }
		@Override public Image getResolutionVariant(double w, double h) { return canvas; }
		@Override public List<Image> getResolutionVariants()  { return List.of(canvas); }
	}
}
