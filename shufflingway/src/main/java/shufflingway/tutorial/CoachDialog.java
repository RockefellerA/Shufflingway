package shufflingway.tutorial;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.LayoutManager;
import java.awt.font.FontRenderContext;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import javax.swing.BorderFactory;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextArea;
import javax.swing.JTextPane;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.JTextComponent;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;
import javax.swing.text.TabSet;
import javax.swing.text.TabStop;

import shufflingway.ElementColor;
import shufflingway.FontLoader;
import shufflingway.UiScale;
import shufflingway.graphics.BezelButton;
import shufflingway.graphics.CrystalCostIcon;
import shufflingway.graphics.ElementCrystalIcon;
import shufflingway.graphics.SpecialCostIcon;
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

	/**
	 * What a step's text writes as card texts do and shows as its icon: the S of a Special ability's cost,
	 * a Crystal, and each Element by name.
	 */
	private static final Pattern SYMBOL = Pattern.compile("《([SC]|[A-Z][a-z]+)》");

	/** How many columns the tabs of a text with a {@link #SYMBOL} in it line up in. */
	private static final int COLUMNS = 4;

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

	/** The text wrapped to the dialog's width; a text component alone would not know its height until it was laid out. */
	private static JTextComponent body(String text) {
		JTextComponent c = SYMBOL.matcher(text).find() ? new JTextPane() : plain();
		c.setEditable(false);
		c.setFocusable(false);
		c.setOpaque(false);
		c.setBorder(null);
		c.setFont(FontLoader.loadPixelFont(14));
		c.setForeground(ToolTipStyle.TEXT);
		int w = UiScale.scale(430);
		if (c instanceof JTextPane p) fill(p, text, w); else c.setText(text);
		c.setSize(w, Short.MAX_VALUE);
		c.setPreferredSize(new Dimension(w, c.getPreferredSize().height));
		return c;
	}

	private static JTextArea plain() {
		JTextArea a = new JTextArea();
		a.setLineWrap(true);
		a.setWrapStyleWord(true);
		return a;
	}

	/** Puts {@code text} in {@code p}, {@code w} wide, which wraps by word by itself, with an icon for every {@link #SYMBOL}. */
	private static void fill(JTextPane p, String text, int w) {
		Matcher m = SYMBOL.matcher(text);
		int from = 0;
		while (m.find()) {
			append(p, text.substring(from, m.start()), null);
			append(p, " ", icon(m.group(1), p.getFont()));
			from = m.end();
		}
		append(p, text.substring(from), null);
		if (text.indexOf('\t') >= 0) lineUp(p.getStyledDocument(), w);
	}

	/** Sets the lines of {@code doc} that have tabs in {@link #COLUMNS} columns over {@code w}, a little apart from the rest. */
	private static void lineUp(StyledDocument doc, int w) {
		SimpleAttributeSet columns = new SimpleAttributeSet();
		StyleConstants.setTabSet(columns, new TabSet(IntStream.range(1, COLUMNS)
				.mapToObj(i -> new TabStop(i * w / (float) COLUMNS)).toArray(TabStop[]::new)));
		StyleConstants.setSpaceAbove(columns, UiScale.scale(4));
		StyleConstants.setSpaceBelow(columns, UiScale.scale(4));
		Element lines = doc.getDefaultRootElement();
		for (int i = 0; i < lines.getElementCount(); i++) {
			Element line = lines.getElement(i);
			int from = line.getStartOffset(), length = line.getEndOffset() - from;
			if (textOf(doc, from, length).indexOf('\t') >= 0) doc.setParagraphAttributes(from, length, columns, false);
		}
	}

	private static String textOf(StyledDocument doc, int from, int length) {
		try {
			return doc.getText(from, length);
		} catch (BadLocationException e) {
			throw new IllegalStateException(e);   // a line of the document is always a part of it
		}
	}

	/** Adds {@code text} to the end of {@code p}, or {@code shown} in its place. */
	private static void append(JTextPane p, String text, JLabel shown) {
		SimpleAttributeSet as = new SimpleAttributeSet();
		if (shown != null) StyleConstants.setComponent(as, shown);
		StyledDocument doc = p.getStyledDocument();
		try {
			doc.insertString(doc.getLength(), text, as);
		} catch (BadLocationException e) {
			throw new IllegalStateException(e);   // the end of the document is always a place in it
		}
	}

	/** The icon of {@code symbol}, a little taller than {@code font}'s capitals and centred on them. */
	private static JLabel icon(String symbol, Font font) {
		double capital = font.createGlyphVector(new FontRenderContext(null, true, true), "S").getVisualBounds().getHeight();
		boolean square = symbol.equals("S");   // a crystal is slimmer, and looks smaller than a square of its size
		int over = UiScale.scale(square ? 2 : 3), size = (int) Math.round(capital) + 2 * over;
		Icon icon = switch (symbol) {
			case "S" -> new SpecialCostIcon(size);
			case "C" -> new CrystalCostIcon(size);
			default  -> new ElementCrystalIcon(ElementColor.valueOf(symbol.toUpperCase()), size);
		};
		JLabel l = new JLabel(icon);
		l.setAlignmentY((size - over) / (float) size);
		l.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, UiScale.scale(2)));   // off a comma or full stop after it
		return l;
	}
}
