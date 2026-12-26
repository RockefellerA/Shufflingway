package shufflingway.tutorial;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.LayoutManager;

import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;

import shufflingway.FontLoader;
import shufflingway.UiScale;
import shufflingway.graphics.BezelButton;
import shufflingway.graphics.ToolTipStyle;
import shufflingway.graphics.TriangleIcon;

/**
 * What the coach says about one step, dressed as the tooltips are ({@link ToolTipStyle}): the topic and
 * how far through it this is, the text, and along the bottom either what the player is to do or the
 * buttons that move on. A step that waits for the player offers no Next.
 */
final class CoachDialog extends JPanel {

	private static final Color QUIET_TEXT = new Color(0x9c, 0x9c, 0xa4);
	private static final Color FORWARD    = new Color(0x3c, 0x5c, 0xa8);
	private static final Color BACKWARD   = new Color(0x5a, 0x5a, 0x64);

	/** @param prompt what the player is to do now, or {@code null} */
	public CoachDialog(String topic, String progress, String text, String prompt, JButton... buttons) {
		super(new BorderLayout(0, UiScale.scale(8)));
		setBackground(ToolTipStyle.BACKGROUND);
		setBorder(ToolTipStyle.framed(UiScale.scale(12), UiScale.scale(16)));

		JPanel head = clear(new BorderLayout(UiScale.scale(12), 0));
		head.add(label(topic, 17, CoachOverlay.GOLD), BorderLayout.WEST);
		head.add(label(progress, 11, QUIET_TEXT), BorderLayout.EAST);
		add(head, BorderLayout.NORTH);

		add(body(text), BorderLayout.CENTER);

		if (prompt == null && buttons.length == 0) return;
		JPanel foot = clear(new BorderLayout(UiScale.scale(12), 0));
		if (prompt != null) {
			JLabel l = label(prompt, 12, CoachOverlay.GOLD);
			l.setIcon(new TriangleIcon(TriangleIcon.Direction.RIGHT, UiScale.scale(8)));
			l.setIconTextGap(UiScale.scale(6));
			foot.add(l, BorderLayout.WEST);
		}
		JPanel row = clear(new FlowLayout(FlowLayout.RIGHT, UiScale.scale(6), 0));
		for (JButton b : buttons) row.add(b);
		foot.add(row, BorderLayout.EAST);
		add(foot, BorderLayout.SOUTH);
	}

	/** A button that goes on to the next step. */
	public static JButton forward(String text, Runnable onClick) { return button(text, FORWARD, onClick); }

	/** A button that goes back a step. */
	public static JButton backward(String text, Runnable onClick) { return button(text, BACKWARD, onClick); }

	private static JButton button(String text, Color face, Runnable onClick) {
		BezelButton b = new BezelButton(text, BezelButton.Round.NONE);
		b.setBackground(face);
		b.setForeground(Color.WHITE);
		b.setFont(FontLoader.loadPixelFont(12));
		b.setMargin(new Insets(0, 0, 0, 0));
		b.setFocusable(false);
		int w = b.getFontMetrics(b.getFont()).stringWidth(text) + UiScale.scale(28);
		b.setPreferredSize(new Dimension(Math.max(w, UiScale.scale(74)), UiScale.scale(26)));
		b.addActionListener(e -> onClick.run());
		return b;
	}

	private static JPanel clear(LayoutManager layout) {
		JPanel p = new JPanel(layout);
		p.setOpaque(false);
		return p;
	}

	static JLabel label(String text, float size, Color color) {
		JLabel l = new JLabel(text);
		l.setFont(FontLoader.loadPixelFont(size));
		l.setForeground(color);
		return l;
	}

	/** The text wrapped to the dialog's width; a text area alone would not know its height until it was laid out. */
	private static JTextArea body(String text) {
		JTextArea a = new JTextArea(text);
		a.setLineWrap(true);
		a.setWrapStyleWord(true);
		a.setEditable(false);
		a.setFocusable(false);
		a.setOpaque(false);
		a.setBorder(null);
		a.setFont(FontLoader.loadPixelFont(14));
		a.setForeground(ToolTipStyle.TEXT);
		int w = UiScale.scale(430);
		a.setSize(w, Short.MAX_VALUE);
		a.setPreferredSize(new Dimension(w, a.getPreferredSize().height));
		return a;
	}
}
