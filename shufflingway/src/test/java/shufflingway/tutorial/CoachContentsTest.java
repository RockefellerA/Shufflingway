package shufflingway.tutorial;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Component;
import java.awt.Container;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JLabel;

import org.junit.jupiter.api.Test;

/** The tutorial's list of topics. Shows no window. */
class CoachContentsTest {

	private final List<Integer> chosen = new ArrayList<>();
	private final CoachContents contents = new CoachContents(
			List.of(section("First", "One", "Two"), section("Second", "Three"), section("Third")),
			chosen::add, () -> chosen.add(-1));

	private static TutorialSection section(String title, String... topics) {
		return new TutorialSection(title, List.of(topics).stream().map(t -> new TutorialTopic(t, null, List.of())).toList());
	}

	/** Everything the open list says, from top to bottom. */
	private List<JLabel> lines() {
		contents.open(true);
		Container list = (Container) contents.getComponent(1);
		list.doLayout();
		return List.of(list.getComponents()).stream().map(JLabel.class::cast).toList();
	}

	private static void press(Component c) {
		MouseEvent e = new MouseEvent(c, MouseEvent.MOUSE_PRESSED, 0, 0, 1, 1, 1, false);
		for (MouseListener l : c.getMouseListeners()) l.mousePressed(e);
	}

	@Test
	void aDividerNamesEachSectionThatHasTopics() {
		assertEquals(List.of("FIRST", "1  One", "2  Two", "SECOND", "3  Three", "", "Leave Tutorial"),
				lines().stream().map(JLabel::getText).toList());
	}

	@Test
	void everyLineIsAsWideAsTheListAndUnderTheOneBefore() {
		int bottom = 0;
		for (JLabel l : lines()) {
			assertEquals(l.getParent().getWidth(), l.getWidth(), l.getText());
			assertTrue(l.getY() >= bottom, l.getText());
			bottom = l.getY() + l.getHeight();
		}
		assertEquals(bottom, contents.getComponent(1).getHeight(), "nothing is cut off");
	}

	@Test
	void onlyTopicsAndLeaveCanBeChosen() {
		lines().forEach(CoachContentsTest::press);
		assertEquals(List.of(0, 1, 2, -1), chosen);
	}

	@Test
	void countsTheTopicsOfEverySection() {
		contents.open(false);
		contents.setCurrent(2);
		JLabel heading = (JLabel) ((Container) contents.getComponent(0)).getComponent(0);
		assertEquals("Tutorial  3 / 3", heading.getText());
	}
}
