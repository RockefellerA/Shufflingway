package shufflingway.tutorial;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.Area;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JMenuBar;
import javax.swing.JPanel;
import javax.swing.JRootPane;
import javax.swing.JTextPane;
import javax.swing.SwingUtilities;
import javax.swing.text.StyleConstants;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import shufflingway.UiScale;
import shufflingway.graphics.CrystalCostIcon;
import shufflingway.graphics.ElementCrystalIcon;
import shufflingway.graphics.SpecialCostIcon;
import shufflingway.tutorial.CoachOverlay.Target;

/** Where the coach points, what it lets the player click, and where its dialog goes. Shows no window. */
class CoachOverlayTest {

	private final JRootPane window = new JRootPane();
	private final JPanel    board  = new JPanel(null);
	private final JMenuBar  menu   = new JMenuBar();
	private final JPanel    dialog = new JPanel();
	private CoachOverlay overlay;

	private void windowOf(int w, int h) {
		menu.setPreferredSize(new Dimension(w, 24));
		window.setContentPane(board);
		window.setJMenuBar(menu);
		window.setSize(w, h);
		layOut();
		overlay = new CoachOverlay(window);
		dialog.setPreferredSize(new Dimension(UiScale.scale(360), UiScale.scale(120)));
		overlay.setDialog(dialog);
	}

	private void layOut() {
		window.doLayout();
		window.getLayeredPane().doLayout();
	}

	private JButton button(int x, int y, int w, int h) {
		JButton b = new JButton();
		b.setBounds(x, y, w, h);
		board.add(b);
		return b;
	}

	private void coach(Target target, boolean takesClicks, List<Rectangle> avoid) {
		overlay.setTarget(() -> target, takesClicks);
		overlay.placeDialog(boardArea(), new Point(overlay.getWidth() / 2, overlay.getHeight() / 2), avoid, List.of());
		overlay.refresh();
	}

	private Rectangle boardArea() { return SwingUtilities.convertRectangle(board.getParent(), board.getBounds(), overlay); }

	/** What a click at this point of the board would reach. */
	private Component hitAt(double x, double y) {
		Point p = SwingUtilities.convertPoint(board, (int) x, (int) y, window.getLayeredPane());
		return SwingUtilities.getDeepestComponentAt(window.getLayeredPane(), p.x, p.y);
	}

	private static void assertPointsAt(Area target, Rectangle dialog) {
		Shape arrow = CoachOverlay.arrow(dialog, target);
		assertNotNull(arrow, "there is room for an arrow");
		Area over = new Area(arrow);
		over.intersect(target);
		assertTrue(over.isEmpty(), "the arrow stops short of the target");
		Area reach = new Area(new BasicStroke(2 * UiScale.scale(8f) + 4).createStrokedShape(arrow));
		reach.intersect(target);
		assertFalse(reach.isEmpty(), "the arrow ends beside the target");
	}

	@ParameterizedTest
	@CsvSource({ "1280,720", "1920,1080", "2560,1440", "3840,2160" })
	void pointsAtAThingWhereverItIsAndLetsOnlyItBeClicked(int w, int h) {
		windowOf(w, h);
		for (double fx : new double[] { 0, .25, .5, .75, 1 }) {
			for (double fy : new double[] { 0, .25, .5, .75, 1 }) {
				board.removeAll();
				JButton b = button((int) (fx * (board.getWidth() - 60)), (int) (fy * (board.getHeight() - 40)), 60, 40);
				Target target = Target.whole(b);
				String at = b.getBounds().toString();

				coach(target, true, List.of());
				Area lies = target.lyingIn(overlay);
				assertFalse(dialog.getBounds().intersects(lies.getBounds()), at);
				assertTrue(boardArea().contains(dialog.getBounds()), at);
				assertPointsAt(lies, dialog.getBounds());
				assertSame(b, hitAt(b.getX() + 30, b.getY() + 20), at);
				double beside = fx < .5 ? b.getX() + 80 : b.getX() - 20;
				assertNotSame(board, hitAt(beside, b.getY() + 20), at);

				coach(target, false, List.of());
				assertSame(overlay, hitAt(b.getX() + 30, b.getY() + 20), at);
			}
		}
	}

	@Test
	void followsAThingThatMovesAndAWindowThatIsResized() {
		windowOf(1280, 720);
		JButton b = button(100, 100, 60, 40);
		coach(Target.whole(b), true, List.of());
		b.setLocation(900, 500);
		window.setSize(1920, 1080);
		layOut();
		overlay.refresh();
		assertSame(b, hitAt(930, 520));
		assertSame(overlay, hitAt(130, 120));
		assertSame(overlay, hitAt(1900, 1000));
	}

	@Test
	void aCardMostlyOffTheWindowIsAimedAtWhereItShows() {
		windowOf(1280, 720);
		JButton b = button(600, board.getHeight() - 30, 100, 200);
		coach(Target.whole(b), true, List.of());
		Point2D aim = Target.whole(b).aimIn(overlay);
		assertTrue(aim.getY() < overlay.getHeight(), aim::toString);
		assertPointsAt(Target.whole(b).lyingIn(overlay), dialog.getBounds());
	}

	@Test
	void aHalfCoveredCardIsAimedAtAndClickedOnlyWhereItShows() {
		windowOf(1280, 720);
		JButton b = button(600, 400, 100, 100);
		Target target = new Target(b, () -> {
			Area shows = new Area(new Rectangle(0, 0, 100, 100));
			shows.subtract(new Area(new Rectangle(20, 20, 80, 80)));
			return shows;
		});
		coach(target, true, List.of());
		Point2D aim = target.aimIn(overlay);
		assertTrue(target.lyingIn(overlay).contains(aim));
		assertSame(b, hitAt(610, 480));
		assertSame(overlay, hitAt(660, 460));
	}

	@Test
	void theDialogKeepsClearOfWhatItIsToldToAvoid() {
		windowOf(1920, 1080);
		JButton b = button(100, 100, 60, 40);
		Rectangle middle = new Rectangle(700, 300, 500, 400);
		coach(Target.whole(b), true, List.of(middle));
		assertFalse(dialog.getBounds().intersects(middle), () -> dialog.getBounds().toString());
	}

	@Test
	void cardsAreKeptClearOfOnlyWhileThereIsRoom() {
		windowOf(1920, 1080);
		overlay.setTarget(() -> null, false);
		Point middle = new Point(960, 540);
		Rectangle card = new Rectangle(900, 480, 120, 160);
		overlay.placeDialog(boardArea(), middle, List.of(), List.of(card));
		assertFalse(dialog.getBounds().intersects(card));
		overlay.placeDialog(boardArea(), middle, List.of(), List.of(boardArea()));
		assertTrue(dialog.getBounds().contains(middle));
	}

	@Test
	void theMenuBarIsCoveredAndEverythingIsGivenBackAfterwards() {
		windowOf(1280, 720);
		JButton b = button(100, 100, 60, 40);
		coach(null, false, List.of());
		assertSame(overlay, SwingUtilities.getDeepestComponentAt(window.getLayeredPane(), 200, 10));
		assertSame(overlay, hitAt(130, 120));
		overlay.uninstall();
		assertSame(menu, SwingUtilities.getDeepestComponentAt(window.getLayeredPane(), 200, 10));
		assertSame(b, hitAt(130, 120));
	}

	/** Nothing else in the dialog is red, and the markup would show as brackets round a letter. */
	@Test
	void theCostOfASpecialIsShownAsItsIcon() throws Exception {
		assertEquals(0, TutorialPlayer.onEdt(() -> redIn("It costs 1 Fire CP and an S.")));
		assertNotEquals(0, TutorialPlayer.onEdt(() -> redIn("It costs 1 Fire CP and an 《S》.")));
	}

	@Test
	void eachSymbolIsShownAsItsOwnIcon() throws Exception {
		assertEquals(List.of(CrystalCostIcon.class, SpecialCostIcon.class),
				TutorialPlayer.onEdt(() -> iconsIn("Pay 《C》 and an 《S》.")));
		assertEquals(List.of(), TutorialPlayer.onEdt(() -> iconsIn("Pay a Crystal.")));
		assertEquals(List.of(ElementCrystalIcon.class, ElementCrystalIcon.class),
				TutorialPlayer.onEdt(() -> iconsIn("《Fire》 Fire\t《Dark》 Dark")));
	}

	/** The kinds of icon in the dialog's text, in order. */
	private static List<Class<?>> iconsIn(String text) {
		List<Class<?>> icons = new ArrayList<>();
		for (Component c : new CoachDialog("Abilities", "1 / 1", text, null).getComponents()) {
			if (!(c instanceof JTextPane p)) continue;
			for (int i = 0; i < p.getStyledDocument().getLength(); i++)
				if (StyleConstants.getComponent(p.getStyledDocument().getCharacterElement(i).getAttributes()) instanceof JLabel l)
					icons.add(l.getIcon().getClass());
		}
		return icons;
	}

	private static int redIn(String text) {
		CoachDialog d = new CoachDialog("Abilities", "1 / 1", text, null);
		// A text pane seats what is set into it only on the event thread and in a window, which need not show.
		JFrame holder = new JFrame();
		holder.setContentPane(d);
		holder.pack();
		BufferedImage i = new BufferedImage(d.getWidth(), d.getHeight(), BufferedImage.TYPE_INT_RGB);
		d.paint(i.getGraphics());
		holder.dispose();
		int red = 0;
		for (int x = 0; x < i.getWidth(); x++)
			for (int y = 0; y < i.getHeight(); y++) {
				Color c = new Color(i.getRGB(x, y));
				if (c.getRed() > 180 && c.getGreen() < 80 && c.getBlue() < 80) red++;
			}
		return red;
	}
}
