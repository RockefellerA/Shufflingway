package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatSystemProperties;
import java.awt.Color;
import java.awt.Component;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.lang.reflect.Field;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.JScrollPane;
import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import shufflingway.graphics.BlueFrame;

/**
 * The bezel the whole side panel is sunk into, in every theme but the two blue ones, which put a frame
 * of their own round each part of it. One window, never shown, is taken through the themes in turn, so
 * each has to replace the borders of the one before.
 */
class SidePanelBezelTest {

	private final LookAndFeel before = UIManager.getLookAndFeel();
	private final Map<String, String> extrasBefore = FlatLaf.getGlobalExtraDefaults();
	private final String embeddedBefore = System.getProperty(FlatSystemProperties.MENUBAR_EMBEDDED);

	@AfterEach
	void restoreTheLook() throws Exception {
		onEdt(() -> {
			Theme.CLASSIC.install();   // the theme in use is Classic until one is applied
			FlatLaf.setGlobalExtraDefaults(extrasBefore);
			UIManager.setLookAndFeel(before);
		});
		if (embeddedBefore == null) System.clearProperty(FlatSystemProperties.MENUBAR_EMBEDDED);
		else System.setProperty(FlatSystemProperties.MENUBAR_EMBEDDED, embeddedBefore);
	}

	@Test
	void theBezelRunsTheHeightOfThePanelRoundEveryPart() throws Exception {
		onEdt(() -> {
			Theme.PALADIN.install();
			MainWindow mw = new MainWindow();
			try {
				mw.frame.addNotify();
				for (Theme theme : new Theme[] {Theme.PALADIN, Theme.DARK, Theme.CLASSIC_BLUE, Theme.DARK_KNIGHT,
						Theme.MODERN_BLUE, Theme.LIGHT, Theme.PALADIN}) {
					theme.install();
					SwingUtilities.updateComponentTreeUI(mw.frame);
					mw.frame.validate();
					if (theme.isBlue()) assertFramedPartByPart(mw, theme); else assertBezel(mw, theme);
					assertDivider(mw, theme);
				}
			} finally {
				mw.frame.dispose();
			}
		});
	}

	/** The card is never stretched to fit the bezel: what it leaves has the proportions of a card. */
	@Test
	void thePreviewKeepsTheCardsProportionsInsideTheBezel() throws Exception {
		onEdt(() -> {
			Theme.PALADIN.install();
			MainWindow mw = new MainWindow();
			try {
				mw.frame.addNotify();
				mw.frame.validate();
				Insets rule = mw.cardPreviewPanel.getInsets();
				int cardW = mw.cardPreviewPanel.getWidth() - rule.left - rule.right;
				int cardH = mw.cardPreviewPanel.getHeight() - rule.top - rule.bottom;
				assertEquals(cardW * 600 / 429.0, cardH, 1, cardW + "x" + cardH);
			} finally {
				mw.frame.dispose();
			}
		});
	}

	// =============================================================================================

	private static final String[] PARTS = {"cardPreviewPanel", "phaseTracker", "nextBtnRow", "gameLog"};
	private static final int THICKNESS = 6;

	/** The ground round the outside, then a line darker than it along the top and left, and one lighter along the others. */
	private static void assertBezel(MainWindow mw, Theme theme) throws Exception {
		JComponent panel = part(mw, "sidePanel");
		int w = panel.getWidth(), h = panel.getHeight(), t = THICKNESS;
		assertEquals(new Insets(t, t, t, t), panel.getInsets(), theme.name());

		// The parts fill the bezel from top to bottom and side to side.
		int y = t;
		for (String name : PARTS) {
			Rectangle r = boundsIn(panel, part(mw, name));
			assertEquals(new Rectangle(t, y, w - 2 * t, r.height), r, theme + ", " + name);
			y += r.height;
		}
		assertEquals(h - t, y, theme + ", the foot of the log");
		assertEquals(new Insets(2, 0, 1, 0), logPane(mw).getInsets(), theme.name());

		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		panel.paint(img.createGraphics());
		int ground = light(UIManager.getColor("Panel.background"));
		for (int at : new int[] {h / 4, h / 2, h - 20}) {
			assertEquals(ground, light(img, 0, at), theme + ", at the left edge");
			assertEquals(ground, light(img, w - 1, at), theme + ", at the right edge");
			assertTrue(light(img, 4, at) < ground, theme + ", left");
			assertTrue(light(img, w - 5, at) > ground, theme + ", right");
		}
		assertTrue(light(img, w / 2, 4) < ground, theme + ", top");
		// The log has a top edge of its own, the same two lines as the bezel's.
		int log = boundsIn(panel, logPane(mw)).y;
		assertEquals(img.getRGB(w / 2, 4), img.getRGB(w / 2, log), theme + ", the log's top");
		assertEquals(img.getRGB(w / 2, 5), img.getRGB(w / 2, log + 1), theme + ", and the line below it");
		assertTrue(light(img, w / 2, h - 5) > ground, theme + ", bottom");
	}

	/** No bezel under a blue theme: every part is as wide as the panel, in the theme's own frame. */
	private static void assertFramedPartByPart(MainWindow mw, Theme theme) throws Exception {
		JComponent panel = part(mw, "sidePanel");
		assertNull(panel.getBorder(), theme.name());
		for (String name : PARTS) assertEquals(panel.getWidth(), part(mw, name).getWidth(), theme + ", " + name);
		for (JComponent c : new JComponent[] {part(mw, "cardPreviewPanel"), part(mw, "phaseTracker"),
				part(mw, "nextBtnRow"), logPane(mw)})
			assertEquals(BlueFrame.class, c.getBorder().getClass(), theme.name());
	}

	/**
	 * The divider stands up, its light side on the left, from one end to the other with no line across
	 * either. Its shades are the bezel's. Under a blue theme it is a rail of the frames' metal instead.
	 */
	private static void assertDivider(MainWindow mw, Theme theme) throws Exception {
		JComponent divider = part(mw, "resizeHandle");
		int w = divider.getWidth(), h = divider.getHeight();
		assertEquals(5, w, theme.name());
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
		divider.paint(img.createGraphics());
		if (theme.isBlue()) {
			assertRail(img, theme);
			return;
		}
		for (int x = 1; x < w; x++)
			assertTrue(light(img, x, h / 2) < light(img, x - 1, h / 2), theme + ", darker to the right at " + x);
		assertEquals(UIManager.getColor("Panel.background").getRGB(), img.getRGB(2, h / 2), theme + ", its face");
		for (int y : new int[] {0, 1, h - 2, h - 1})
			for (int x = 0; x < w; x++)
				assertEquals(img.getRGB(x, h / 2), img.getRGB(x, y), theme + ", an end like the middle at " + x + ", " + y);

		JComponent panel = part(mw, "sidePanel");
		BufferedImage sunk = new BufferedImage(panel.getWidth(), panel.getHeight(), BufferedImage.TYPE_INT_RGB);
		panel.paint(sunk.createGraphics());
		int y = panel.getHeight() / 2;
		assertEquals(sunk.getRGB(panel.getWidth() - 5, y), img.getRGB(0, h / 2), theme + ", the panel's light line");
		assertEquals(sunk.getRGB(4, y), img.getRGB(w - 1, h / 2), theme + ", the panel's dark line");
	}

	/** Two pale columns and a darker one between two dark ones, all the way down, and duller at the foot than at the top. */
	private static void assertRail(BufferedImage img, Theme theme) {
		int h = img.getHeight();
		assertEquals(BlueFrame.Rail.WIDTH, img.getWidth(), theme.name());
		for (int y : new int[] {0, 1, h / 2, h - 2, h - 1}) {
			String at = theme + ", at " + y;
			assertEquals(img.getRGB(1, y), img.getRGB(2, y), at);
			assertTrue(light(img, 3, y) < light(img, 2, y), at + ", its edge");
			assertTrue(light(img, 0, y) < light(img, 3, y) / 2, at + ", left of it");
			assertTrue(light(img, 4, y) < light(img, 3, y) / 2, at + ", right of it");
		}
		assertTrue(light(img, 1, h - 1) < light(img, 1, 0), theme + ", down its height");
	}

	private static int light(BufferedImage img, int x, int y) {
		return light(new Color(img.getRGB(x, y)));
	}

	private static int light(Color c) {
		return c.getRed() + c.getGreen() + c.getBlue();
	}

	private static Rectangle boundsIn(Component ancestor, Component c) {
		return SwingUtilities.convertRectangle(c.getParent(), c.getBounds(), ancestor);
	}

	private static JScrollPane logPane(MainWindow mw) {
		for (Component c : mw.gameLog.getComponents()) if (c instanceof JScrollPane s) return s;
		throw new AssertionError("the log has no scroll pane");
	}

	private static JComponent part(MainWindow mw, String name) throws Exception {
		Field f = MainWindow.class.getDeclaredField(name);
		f.setAccessible(true);
		return (JComponent) f.get(mw);
	}

	private interface Body { void run() throws Exception; }

	private static void onEdt(Body body) throws Exception {
		Throwable[] failure = new Throwable[1];
		SwingUtilities.invokeAndWait(() -> {
			try { body.run(); } catch (Throwable t) { failure[0] = t; }
		});
		if (failure[0] instanceof Error e) throw e;
		if (failure[0] instanceof Exception e) throw e;
	}
}
