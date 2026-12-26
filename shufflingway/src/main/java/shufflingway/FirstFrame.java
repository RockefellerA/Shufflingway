package shufflingway;

import java.awt.Color;
import java.awt.Graphics;
import java.awt.Toolkit;
import java.awt.image.VolatileImage;

import javax.swing.JFrame;
import javax.swing.JRootPane;

/**
 * Opens the main window with its board already drawn, rather than as a blank sheet the board
 * appears on.
 *
 * <p>A window shows as soon as it is made visible, filled with its background colour, and Swing
 * paints it when it next gets the chance. The board's first painting is slow — its textures, fades
 * and fonts are all made then — so a maximized window would spend a quarter of a second as one
 * solid colour, which a light theme makes a flash of near-white. That first painting is done here
 * out of sight, while the launch splash is still up, and the window is painted the moment it shows.
 */
final class FirstFrame {

	private FirstFrame() {}

	/** Shows {@code frame}. On the event thread. */
	static void show(JFrame frame) {
		Color ground = frame.getBackground();
		// Windows fades the window in before it can be painted, and this is what it fades in.
		frame.setBackground(ThemeColors.unpaintedWindow());
		frame.addNotify();   // a window is laid out only once it has its native counterpart
		frame.validate();
		LaunchSplash.reached(LaunchSplash.Stage.WINDOW_LAID_OUT);
		paintOutOfSight(frame);

		frame.setVisible(true);
		JRootPane root = frame.getRootPane();
		root.paintImmediately(0, 0, root.getWidth(), root.getHeight());
		Toolkit.getDefaultToolkit().sync();
		frame.setBackground(ground);
	}

	/**
	 * Paints the window's contents into an image that is thrown away, for what the painting leaves
	 * cached. The image is of the kind Swing paints a window through, so the graphics card has the
	 * board's textures as well.
	 */
	private static void paintOutOfSight(JFrame frame) {
		JRootPane root = frame.getRootPane();
		if (root.getWidth() <= 0 || root.getHeight() <= 0) return;
		VolatileImage image = frame.createVolatileImage(root.getWidth(), root.getHeight());
		if (image == null) return;
		Graphics g = image.createGraphics();
		try {
			root.paint(g);
		} finally {
			g.dispose();
			image.flush();
		}
	}
}
