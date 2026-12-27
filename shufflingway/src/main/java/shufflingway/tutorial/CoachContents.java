package shufflingway.tutorial;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.IntConsumer;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JPanel;

import shufflingway.FontLoader;
import shufflingway.UiScale;
import shufflingway.graphics.CardActionMenu;
import shufflingway.graphics.ToolTipStyle;
import shufflingway.graphics.TriangleIcon;

/**
 * The tutorial's table of contents: a header saying which topic this is, which opens into the list of
 * them all, a gold divider naming each section of it. Choosing a topic, the current one included, starts
 * it from its beginning. The last row leaves the tutorial.
 */
final class CoachContents extends JPanel {

	private static final Color FINISHED = new Color(0x8f, 0xc8, 0x98);

	private final JLabel  heading = CoachDialog.label("", 13, CoachOverlay.GOLD);
	private final JLabel  arrow   = new JLabel();
	private final JPanel  list    = new JPanel(new GridBagLayout());
	private final List<JLabel> rows = new ArrayList<>();
	private final Set<Integer> finished = new HashSet<>();
	private int current = -1;

	/** Topics are numbered through from one section to the next. A section with none is left out. */
	public CoachContents(List<TutorialSection> sections, IntConsumer onTopic, Runnable onLeave) {
		super(new BorderLayout(0, UiScale.scale(4)));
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
		for (TutorialSection section : sections) {
			if (section.topics().isEmpty()) continue;
			addToList(new Divider(section.title().toUpperCase(Locale.ROOT)));
			for (TutorialTopic t : section.topics()) {
				int topic = rows.size();
				JLabel row = row((topic + 1) + "  " + t.title(), () -> onTopic.accept(topic));
				rows.add(row);
				addToList(row);
			}
		}
		addToList(new Divider(""));
		addToList(row("Leave Tutorial", onLeave));
		add(list, BorderLayout.CENTER);
		open(false);
	}

	/** Adds {@code c} under what the list has, as wide as the list. */
	private void addToList(Component c) {
		GridBagConstraints at = new GridBagConstraints();
		at.gridx = 0;
		at.weightx = 1;
		at.fill = GridBagConstraints.HORIZONTAL;
		list.add(c, at);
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
				: "Tutorial  " + (current + 1) + " / " + rows.size());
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

	/** A gold line across the list with a word in the middle of it, or unbroken if there is no word. */
	private static final class Divider extends JLabel {

		Divider(String word) {
			super(word, CENTER);
			setFont(FontLoader.loadPixelFont(11));
			setForeground(CoachOverlay.GOLD);
			FontMetrics fm = getFontMetrics(getFont());
			setPreferredSize(new Dimension(fm.stringWidth(word) + 2 * UiScale.scale(36),
					word.isEmpty() ? UiScale.scale(13) : fm.getHeight() + UiScale.scale(8)));
		}

		@Override
		protected void paintComponent(Graphics g0) {
			super.paintComponent(g0);
			Graphics2D g = (Graphics2D) g0.create();
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.setColor(getForeground());
			int thick = Math.max(1, UiScale.scale(1));
			if (getText().isEmpty()) {
				g.fillRect(0, (getHeight() - thick) / 2, getWidth(), thick);
			} else {
				int word = getFontMetrics(getFont()).stringWidth(getText()), gap = UiScale.scale(12);
				int before = (getWidth() - word) / 2 - gap, after = (getWidth() + word) / 2 + gap;
				// Level with the middle of the letters, which is not the middle of the label.
				Rectangle2D letters = getFont().createGlyphVector(g.getFontRenderContext(), getText()).getVisualBounds();
				int y = (int) Math.round(getBaseline(getWidth(), getHeight()) + letters.getCenterY() - thick / 2.0);
				g.fillRect(0, y, before, thick);
				g.fillRect(after, y, getWidth() - after, thick);
				diamond(g, before, y + thick / 2.0);
				diamond(g, after, y + thick / 2.0);
			}
			g.dispose();
		}

		/** The end of a line, beside the word. */
		private static void diamond(Graphics2D g, int x, double y) {
			double r = UiScale.scale(3.5f);
			Path2D p = new Path2D.Double();
			p.moveTo(x - r, y);
			p.lineTo(x, y - r);
			p.lineTo(x + r, y);
			p.lineTo(x, y + r);
			p.closePath();
			g.fill(p);
		}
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
