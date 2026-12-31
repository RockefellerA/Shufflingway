package shufflingway.menu;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Color;
import java.awt.Font;
import java.awt.Point;
import java.util.List;
import java.util.stream.IntStream;

import javax.swing.SwingUtilities;
import javax.swing.text.AttributeSet;
import javax.swing.text.StyledDocument;

import org.junit.jupiter.api.Test;

import shufflingway.Changelog.Release;

/** The dialog is laid out but never shown. */
class ChangelogDialogTest {

	@Test
	void tenReleasesToAPage() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			ChangelogDialog dialog = new ChangelogDialog(null, releases(23));
			assertPage(dialog, "Page 1 of 3", 1, 10, false, true);
			dialog.older.doClick();
			assertPage(dialog, "Page 2 of 3", 11, 20, true, true);
			dialog.older.doClick();
			assertPage(dialog, "Page 3 of 3", 21, 23, true, false);
			dialog.newer.doClick();
			assertPage(dialog, "Page 2 of 3", 11, 20, true, true);
			dialog.dispose();
		});
	}

	@Test
	void aFullLastPageHasNoEmptyOneAfterIt() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			ChangelogDialog one = new ChangelogDialog(null, releases(10));
			assertPage(one, "Page 1 of 1", 1, 10, false, false);
			one.dispose();
			ChangelogDialog two = new ChangelogDialog(null, releases(11));
			two.older.doClick();
			assertPage(two, "Page 2 of 2", 11, 11, true, false);
			two.dispose();
		});
	}

	@Test
	void aNewPageStartsAtItsTop() throws Exception {
		ChangelogDialog[] dialog = new ChangelogDialog[1];
		SwingUtilities.invokeAndWait(() -> {
			dialog[0] = new ChangelogDialog(null, releases(20));
			dialog[0].scroll.getViewport().setViewPosition(new Point(0, 300));
			assertEquals(300, dialog[0].scroll.getViewport().getViewPosition().y, "the page is long enough to scroll");
			dialog[0].older.doClick();
		});
		// The caret scrolls its text into view in an event of its own.
		SwingUtilities.invokeAndWait(() -> {
			assertEquals(0, dialog[0].scroll.getViewport().getViewPosition().y);
			dialog[0].dispose();
		});
	}

	/** In the theme's own font and colour, so a dark theme's page is not black on dark. */
	@Test
	void theTextIsStyledByTheTheme() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			ChangelogDialog dialog = new ChangelogDialog(null, releases(1));
			dialog.text.setFont(dialog.text.getFont().deriveFont(Font.PLAIN));
			dialog.text.setForeground(Color.MAGENTA);
			StyledDocument page = dialog.text.getStyledDocument();
			for (int at : new int[] {0, dialog.text.getText().indexOf("First")}) {
				AttributeSet style = page.getCharacterElement(at).getAttributes();
				assertEquals(dialog.text.getFont().getFamily(), page.getFont(style).getFamily());
				assertEquals(Color.MAGENTA, page.getForeground(style));
				assertEquals(at == 0, page.getFont(style).isBold(), "only the version is bold");
			}
			dialog.dispose();
		});
	}

	private static void assertPage(ChangelogDialog dialog, String position, int first, int last,
			boolean newer, boolean older) {
		assertEquals(position, dialog.position.getText());
		assertEquals(IntStream.rangeClosed(first, last).mapToObj(i -> "release " + i).toList(),
				dialog.text.getText().lines().filter(l -> l.startsWith("release ")).toList());
		assertEquals(newer, dialog.newer.isEnabled(), "Newer");
		assertEquals(older, dialog.older.isEnabled(), "Older");
	}

	private static List<Release> releases(int count) {
		return IntStream.rangeClosed(1, count)
				.mapToObj(i -> new Release("release " + i, List.of("First change.", "Second change.", "Third change.")))
				.toList();
	}
}
