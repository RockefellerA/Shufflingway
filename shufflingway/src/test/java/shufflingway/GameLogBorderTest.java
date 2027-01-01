package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatSystemProperties;
import java.awt.Color;
import java.awt.Component;
import java.awt.Insets;
import java.awt.image.BufferedImage;
import java.util.Map;
import javax.swing.JScrollPane;
import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import shufflingway.graphics.BlueFrame;

/** The bezel the game log is sunk into, in every theme but Classic Blue, which has a frame of its own. */
class GameLogBorderTest {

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
	void theLogIsSunkIntoABezelOnAllSides() throws Exception {
		onEdt(() -> {
			for (Theme theme : Theme.choices()) {
				if (theme == Theme.MENU_BLUE) continue;
				theme.install();
				assertBezel(new GameLogPanel(() -> null, text -> false), theme);
			}
		});
	}

	/** Each switch replaces the border of the theme before, rather than adding to it or keeping its colours. */
	@Test
	void theBezelFollowsAThemeSwitch() throws Exception {
		onEdt(() -> {
			Theme.PALADIN.install();
			GameLogPanel panel = new GameLogPanel(() -> null, text -> false);
			for (Theme theme : new Theme[] {Theme.DARK, Theme.MENU_BLUE, Theme.DARK_KNIGHT, Theme.PALADIN}) {
				theme.install();
				SwingUtilities.updateComponentTreeUI(panel);
				if (theme == Theme.MENU_BLUE) assertEquals(BlueFrame.class, scrollPane(panel).getBorder().getClass());
				else assertBezel(panel, theme);
			}
		});
	}

	// =============================================================================================

	private static final int W = 100, H = 60;

	/** The theme's ground round the outside, then a line darker than it along the top and left, and one lighter along the others. */
	private static void assertBezel(GameLogPanel panel, Theme theme) {
		JScrollPane scroll = scrollPane(panel);
		assertEquals(new Insets(3, 6, 3, 6), scroll.getInsets(), theme.name());
		scroll.setSize(W, H);
		scroll.doLayout();
		BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
		scroll.paint(img.createGraphics());

		int ground = light(UIManager.getColor("Panel.background"));
		assertEquals(ground, light(img, 0, H / 2), theme + ", at the left edge");
		assertEquals(ground, light(img, W - 1, H / 2), theme + ", at the right edge");
		assertTrue(light(img, 4, H / 2) < ground, theme + ", left");
		assertTrue(light(img, W / 2, 1) < ground, theme + ", top");
		assertTrue(light(img, W - 5, H / 2) > ground, theme + ", right");
		assertTrue(light(img, W / 2, H - 2) > ground, theme + ", bottom");
	}

	private static int light(BufferedImage img, int x, int y) {
		return light(new Color(img.getRGB(x, y)));
	}

	private static int light(Color c) {
		return c.getRed() + c.getGreen() + c.getBlue();
	}

	private static JScrollPane scrollPane(GameLogPanel panel) {
		for (Component c : panel.getComponents()) if (c instanceof JScrollPane s) return s;
		throw new AssertionError("the log has no scroll pane");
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
