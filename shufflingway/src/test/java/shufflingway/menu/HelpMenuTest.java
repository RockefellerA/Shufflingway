package shufflingway.menu;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.JMenuItem;
import javax.swing.event.MenuEvent;
import javax.swing.event.MenuListener;

import org.junit.jupiter.api.Test;

class HelpMenuTest {

	/** The tutorial deals real cards, so it can be chosen only once they have been fetched, and from then on. */
	@Test
	void theTutorialNeedsCardData() {
		AtomicBoolean fetched = new AtomicBoolean();
		HelpMenu help = new HelpMenu(null, () -> {}, fetched::get);
		JMenuItem tutorial = item(help, "Tutorial");

		open(help);
		assertFalse(tutorial.isEnabled(), "no card data");
		assertNotNull(tutorial.getToolTipText(), "says why");
		assertTrue(item(help, "Getting Started").isEnabled(), "which is where to fetch it");

		fetched.set(true);
		open(help);
		assertTrue(tutorial.isEnabled(), "fetched since the menu was last open");
		assertNull(tutorial.getToolTipText());
	}

	@Test
	void theChangelogComesRightAfterCheckForUpdates() {
		HelpMenu help = new HelpMenu(null, () -> {}, () -> true);
		int updates = help.getPopupMenu().getComponentIndex(item(help, "Check for Updates..."));
		assertSame(item(help, "Changelog"), help.getItem(updates + 1));
	}

	private static void open(HelpMenu menu) {
		for (MenuListener l : menu.getMenuListeners()) l.menuSelected(new MenuEvent(menu));
	}

	private static JMenuItem item(HelpMenu menu, String text) {
		for (int i = 0; i < menu.getItemCount(); i++)
			if (menu.getItem(i) != null && text.equals(menu.getItem(i).getText())) return menu.getItem(i);
		throw new AssertionError("no " + text);
	}
}
