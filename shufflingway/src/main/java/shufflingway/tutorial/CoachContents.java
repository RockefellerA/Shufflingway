package shufflingway.tutorial;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.GridLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntConsumer;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;

import shufflingway.UiScale;
import shufflingway.graphics.CardActionMenu;
import shufflingway.graphics.ToolTipStyle;
import shufflingway.graphics.TriangleIcon;

/**
 * The tutorial's table of contents: a header saying which topic this is, which opens into the list of
 * them all. Choosing one, the current one included, starts it from its beginning. The last row leaves
 * the tutorial.
 */
final class CoachContents extends JPanel {

	private static final Color FINISHED = new Color(0x8f, 0xc8, 0x98);

	private final List<String> topics;
	private final JLabel  heading = CoachDialog.label("", 13, CoachOverlay.GOLD);
	private final JLabel  arrow   = new JLabel();
	private final JPanel  list    = new JPanel(new GridLayout(0, 1));
	private final List<JLabel> rows = new ArrayList<>();
	private final Set<Integer> finished = new HashSet<>();
	private int current = -1;

	public CoachContents(List<String> topics, IntConsumer onTopic, Runnable onLeave) {
		super(new BorderLayout(0, UiScale.scale(6)));
		this.topics = List.copyOf(topics);
		setBackground(ToolTipStyle.BACKGROUND);
		setBorder(ToolTipStyle.framed(UiScale.scale(8), UiScale.scale(8)));

		JPanel head = new JPanel(new BorderLayout(UiScale.scale(10), 0));
		head.setOpaque(false);
		arrow.setForeground(ToolTipStyle.TEXT);
		head.add(heading, BorderLayout.WEST);
		head.add(arrow, BorderLayout.EAST);
		onPress(head, () -> open(!list.isVisible()));
		add(head, BorderLayout.NORTH);

		list.setOpaque(false);
		for (int i = 0; i < topics.size(); i++) {
			int topic = i;
			JLabel row = row((i + 1) + "  " + topics.get(i), () -> onTopic.accept(topic));
			rows.add(row);
			list.add(row);
		}
		list.add(row("Leave the tutorial", onLeave));
		add(list, BorderLayout.CENTER);
		open(false);
	}

	/** Marks {@code topic} as the one being played. */
	public void setCurrent(int topic) {
		current = topic;
		restyle();
	}

	/** Marks {@code topic} as played to its end. */
	public void setFinished(int topic) {
		finished.add(topic);
		restyle();
	}

	/** Shows or hides the list under the header, and resizes to fit. */
	public void open(boolean open) {
		list.setVisible(open);
		arrow.setIcon(new TriangleIcon(open ? TriangleIcon.Direction.UP : TriangleIcon.Direction.DOWN, UiScale.scale(9)));
		restyle();
	}

	public boolean isOpen() { return list.isVisible(); }

	private void restyle() {
		heading.setText(list.isVisible() || current < 0 ? "Tutorial"
				: "Tutorial  " + (current + 1) + " / " + topics.size());
		for (int i = 0; i < rows.size(); i++) {
			JLabel row = rows.get(i);
			row.setForeground(finished.contains(i) ? FINISHED : ToolTipStyle.TEXT);
			row.setOpaque(i == current);
		}
		setSize(getPreferredSize());
		validate();
		repaint();
	}

	private JLabel row(String text, Runnable onClick) {
		JLabel row = CoachDialog.label(text, 12, ToolTipStyle.TEXT);
		row.setBackground(CardActionMenu.HIGHLIGHT);
		row.setBorder(BorderFactory.createEmptyBorder(
				UiScale.scale(4), UiScale.scale(6), UiScale.scale(4), UiScale.scale(10)));
		onPress(row, onClick);
		row.addMouseListener(new MouseAdapter() {
			@Override public void mouseEntered(MouseEvent e) { light(row, true); }
			@Override public void mouseExited(MouseEvent e)  { light(row, current >= 0 && row == rows.get(current)); }
		});
		return row;
	}

	private static void light(JLabel row, boolean lit) {
		row.setOpaque(lit);
		row.repaint();
	}

	private static void onPress(Component c, Runnable onClick) {
		c.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		c.addMouseListener(new MouseAdapter() {
			@Override public void mousePressed(MouseEvent e) { onClick.run(); }
		});
	}
}
