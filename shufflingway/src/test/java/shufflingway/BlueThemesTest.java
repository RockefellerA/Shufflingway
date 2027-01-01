package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.formdev.flatlaf.FlatLaf;
import com.formdev.flatlaf.FlatSystemProperties;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.LookAndFeel;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import shufflingway.graphics.BlueFrame;
import shufflingway.graphics.BlueUi;

/**
 * The Classic Blue and Modern Blue themes: what they paint with the gradient, that they leave every
 * font alone, that the colours picked for other themes can be read on them, and that nothing of one
 * stays behind, under the other or under a theme that is not blue.
 */
class BlueThemesTest {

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
	void onlyTheTwoBluesAreBlue() {
		for (Theme theme : Theme.values())
			assertEquals(theme == Theme.CLASSIC_BLUE || theme == Theme.MODERN_BLUE, theme.isBlue(), theme.name());
	}

	@ParameterizedTest
	@EnumSource(names = {"CLASSIC_BLUE", "MODERN_BLUE"})
	void aPanelIsPaintedWithTheGradientUnlessItHasItsOwnColour(Theme theme) throws Exception {
		onEdt(() -> {
			theme.install();
			JPanel panel = new JPanel();
			BufferedImage img = painted(panel);
			assertTrue(blue(img, 0) > blue(img, 199) + 100, "light at the top, dark at the bottom");
			panel.setBackground(Color.ORANGE);
			img = painted(panel);
			assertEquals(Color.ORANGE.getRGB(), img.getRGB(30, 0));
			assertEquals(Color.ORANGE.getRGB(), img.getRGB(30, 199));
		});
	}

	/** No font of the theme is another face, size or weight than the other dark themes'. */
	@ParameterizedTest
	@EnumSource(names = {"CLASSIC_BLUE", "MODERN_BLUE"})
	void noFontChanges(Theme theme) throws Exception {
		onEdt(() -> {
			Theme.DARK_KNIGHT.install();
			Map<String, Font> darkKnight = fonts();
			theme.install();
			assertTrue(darkKnight.size() > 20, "only " + darkKnight.size() + " fonts found");
			assertEquals(darkKnight, fonts());
		});
	}

	@ParameterizedTest
	@EnumSource(names = {"CLASSIC_BLUE", "MODERN_BLUE"})
	void leavingTheThemeTakesItsPaintersAway(Theme theme) throws Exception {
		onEdt(() -> {
			Theme.DARK_KNIGHT.install();
			JScrollPane scroll = new JScrollPane(new JList<>(new String[] {"c"}));
			JPanel panel = new JPanel();
			for (JComponent c : List.of(new JLabel("a"), new JButton("b"), new JTable(3, 3), scroll)) panel.add(c);
			int scrollMode = scroll.getViewport().getScrollMode();
			Class<?> border = scroll.getBorder().getClass();

			theme.install();
			SwingUtilities.updateComponentTreeUI(panel);
			assertEquals(BlueFrame.class, scroll.getBorder().getClass());
			for (JComponent c : List.of(panel, scroll, scroll.getViewport(), (JComponent) scroll.getViewport().getView(),
					(JComponent) panel.getComponent(0), (JComponent) panel.getComponent(1), (JComponent) panel.getComponent(2)))
				assertEquals(BlueUi.class, c.getUI().getClass().getEnclosingClass(), c.getClass().getSimpleName());
			assertNotEquals(scrollMode, scroll.getViewport().getScrollMode(), "the gradient must not be scrolled along");

			Theme.DARK_KNIGHT.install();
			SwingUtilities.updateComponentTreeUI(panel);
			assertEquals(border, scroll.getBorder().getClass());
			assertEquals(scrollMode, scroll.getViewport().getScrollMode());
			for (JComponent c : List.of(panel, scroll, scroll.getViewport(), (JComponent) scroll.getViewport().getView(),
					(JComponent) panel.getComponent(0), (JComponent) panel.getComponent(1), (JComponent) panel.getComponent(2)))
				assertNotEquals(BlueUi.class, c.getUI().getClass().getEnclosingClass(), c.getClass().getSimpleName());
		});
	}

	/** A window open through a switch from one blue to the other looks as one opened after it does. */
	@Test
	void switchingBetweenTheTwoRestylesWhatIsOpen() throws Exception {
		onEdt(() -> {
			Theme.CLASSIC_BLUE.install();
			JScrollPane open = new JScrollPane(new JList<>(new String[] {"c"}));
			BufferedImage classic = painted(open);

			Theme.MODERN_BLUE.install();
			SwingUtilities.updateComponentTreeUI(open);
			BufferedImage modern = painted(open);
			assertTrue(luminance(new Color(classic.getRGB(30, 20))) > 1.5 * luminance(new Color(modern.getRGB(30, 20))),
					"Classic Blue is the brighter");
			assertSamePixels(painted(new JScrollPane(new JList<>(new String[] {"c"}))), modern);

			Theme.CLASSIC_BLUE.install();
			SwingUtilities.updateComponentTreeUI(open);
			assertSamePixels(classic, painted(open));
		});
	}

	/** The fixed colours text is given: a format's, a ban's, a price's, a warning's. */
	private static final List<Color> TEXT_COLOURS = List.of(new Color(0x1565C0), new Color(0xE65100),
			new Color(0x2E7D32), new Color(0x6A1B9A), new Color(0xC62828), new Color(0x1E8E3E),
			new Color(200, 80, 80), new Color(40, 160, 40), Color.RED, Color.BLACK, Color.GRAY);

	/** 3:1 is the least contrast asked of large text and of icons, and a list's top row is its lightest ground. */
	@ParameterizedTest
	@EnumSource(names = {"CLASSIC_BLUE", "MODERN_BLUE"})
	void colouredTextCanBeReadInTheTopRowOfAList(Theme theme) throws Exception {
		onEdt(() -> {
			theme.install();
			JList<String> list = new JList<>(new String[0]);
			Color ground = new Color(painted(list).getRGB(30, 0));
			for (Color c : TEXT_COLOURS)
				assertTrue(contrast(ThemeColors.onBlue(c), ground) >= 3, c + " as " + ThemeColors.onBlue(c) + " on " + ground
						+ " is " + contrast(ThemeColors.onBlue(c), ground));
		});
	}

	/**
	 * 4.5:1 is the least contrast asked of small text. The top twentieth of a window is its title bar.
	 * Only Modern Blue is held to it: the top of Classic Blue is too bright for even white to reach it.
	 */
	@Test
	void smallTextCanBeReadAnywhereOnAModernBluePanel() throws Exception {
		onEdt(() -> {
			Theme.MODERN_BLUE.install();
			BufferedImage panel = painted(new JPanel());
			for (Color c : List.of(UIManager.getColor("Label.foreground"), UIManager.getColor("TitledBorder.titleColor"),
					ThemeColors.smallPrint()))
				for (int y = 10; y < 200; y++) {
					Color ground = new Color(panel.getRGB(30, y));
					assertTrue(contrast(c, ground) >= 4.5, c + " on " + ground + " is " + contrast(c, ground));
				}
		});
	}

	@Test
	void everyOtherThemeKeepsTheColoursAsTheyAre() throws Exception {
		onEdt(() -> {
			for (Theme theme : Theme.values()) {
				if (theme.isBlue()) continue;
				theme.install();
				for (Color c : TEXT_COLOURS) assertEquals(c, ThemeColors.onBlue(c), theme.name());
				assertEquals(Color.GRAY, ThemeColors.smallPrint(), theme.name());
			}
		});
	}

	/** See-through, so that the gradient of the table goes on beneath it. */
	@ParameterizedTest
	@EnumSource(names = {"CLASSIC_BLUE", "MODERN_BLUE"})
	void anEmptyCellLetsTheGradientThrough(Theme theme) throws Exception {
		onEdt(() -> {
			theme.install();
			assertTrue(ThemeColors.emptyCell(new JTable()).getAlpha() < 255);
			Theme.DARK_KNIGHT.install();
			assertFalse(ThemeColors.emptyCell(new JTable()).getAlpha() < 255);
		});
	}

	// =============================================================================================

	private static BufferedImage painted(JComponent c) {
		c.setSize(60, 200);
		c.doLayout();
		BufferedImage img = new BufferedImage(60, 200, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = img.createGraphics();
		c.paint(g);
		g.dispose();
		return img;
	}

	private static void assertSamePixels(BufferedImage expected, BufferedImage actual) {
		for (int y = 0; y < expected.getHeight(); y++)
			for (int x = 0; x < expected.getWidth(); x++)
				assertEquals(expected.getRGB(x, y), actual.getRGB(x, y), "at " + x + "," + y);
	}

	private static int blue(BufferedImage img, int y) {
		return img.getRGB(30, y) & 255;
	}

	private static Map<String, Font> fonts() {
		Map<String, Font> fonts = new TreeMap<>();
		for (Object key : UIManager.getLookAndFeelDefaults().keySet())
			if (key instanceof String s && UIManager.get(s) instanceof Font f) fonts.put(s, f);
		return fonts;
	}

	/** WCAG's contrast ratio, from 1 to 21. */
	private static double contrast(Color a, Color b) {
		double la = luminance(a), lb = luminance(b);
		return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
	}

	private static double luminance(Color c) {
		return 0.2126 * linear(c.getRed()) + 0.7152 * linear(c.getGreen()) + 0.0722 * linear(c.getBlue());
	}

	private static double linear(int channel) {
		double v = channel / 255.0;
		return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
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
