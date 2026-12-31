package shufflingway.graphics;

import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.GraphicsEnvironment;
import java.awt.font.FontRenderContext;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.SwingConstants;

import shufflingway.FontLoader;

/**
 * The caption under a card in a dialog: its name, and whatever the dialog adds to it. It is as wide
 * as the card, and a caption too long for one line goes onto a second rather than being cut short.
 *
 * <p>A second line makes that card's cell taller than its neighbours', so a dialog showing cards side
 * by side calls {@link #level} on them once they are all built ({@code CardGridPane} does so itself).
 * {@link #getText} is the whole caption, unbroken.
 */
public final class CardCaption extends JLabel {

	/** Font size of a caption, as {@link FontLoader#loadPixelFont} takes it. */
	public static final float SIZE = 9f;

	/** Height of the strip a one-line caption stands in; each further line adds its own height. */
	public static final int STRIP = 18;

	/**
	 * Room left beside a line. It is measured before the caption is on screen, where the metrics can
	 * come out a pixel or two narrower than the ones it is drawn with.
	 */
	private static final int SLACK = 4;

	/** What a dialog adds after the name, "(cost 5)", "[RFG]" or "- LB 3", kept on one line. */
	private static final Pattern TAG = Pattern.compile("\\s+(?:\\([^()]*\\)|\\[[^\\[\\]]*\\]|- LB \\d+)$");

	private final Font fallback;
	private final int width;
	private final int strip;

	/** The caption under a card drawn at full dialog size. */
	public CardCaption(String text) {
		this(text, SIZE, CardAnimation.CARD_W, STRIP);
	}

	/**
	 * @param fontSize the size {@link FontLoader#loadPixelFont} takes
	 * @param width    the width of the card it stands under
	 * @param strip    its height while it is a single line
	 */
	public CardCaption(String text, float fontSize, int width, int strip) {
		super(text, SwingConstants.CENTER);
		this.fallback = FontLoader.fallbackFont(fontSize);
		this.width = width;
		this.strip = strip;
		setFont(FontLoader.loadPixelFont(fontSize));
	}

	/** {@link #level(Iterable)} for every caption inside {@code row}. */
	public static int level(Container row) {
		return level(List.of(row));
	}

	/**
	 * Gives every caption inside {@code cells} the height of the tallest, its text at the top, so
	 * that the cards above them line up.
	 *
	 * @return how much taller than a single line that is: 0 unless some caption takes a second one
	 */
	public static int level(Iterable<? extends Component> cells) {
		List<CardCaption> captions = new ArrayList<>();
		for (Component c : cells) collect(c, captions);
		int extra = 0;
		for (CardCaption c : captions) extra = Math.max(extra, c.extraHeight());
		for (CardCaption c : captions) c.padTo(extra);
		return extra;
	}

	private static void collect(Component c, List<CardCaption> into) {
		if (c instanceof CardCaption caption) into.add(caption);
		else if (c instanceof Container k) for (Component child : k.getComponents()) collect(child, into);
	}

	/** How much taller than a single line the text needs. */
	public int extraHeight() {
		return (lines().size() - 1) * getFontMetrics(getFont()).getHeight();
	}

	/** Makes this {@code extra} taller than a single line, leaving what the text does not need below it. */
	public void padTo(int extra) {
		setBorder(BorderFactory.createEmptyBorder(0, 0, Math.max(0, extra - extraHeight()), 0));
	}

	@Override
	public Dimension getPreferredSize() {
		return new Dimension(width, strip + extraHeight() + getInsets().bottom);
	}

	@Override
	public Dimension getMinimumSize() {
		return getPreferredSize();
	}

	@Override
	public Dimension getMaximumSize() {
		return getPreferredSize();
	}

	@Override
	protected void paintComponent(Graphics g) {
		List<String> lines = lines();
		if (lines.size() == 1 && lines.get(0).equals(getText())) {
			super.paintComponent(g);
			return;
		}
		Graphics2D g2 = (Graphics2D) g.create();
		try {
			WrappedTextLabel.applyTextHints(g2);
			g2.setColor(getForeground());
			FontMetrics fm = getFontMetrics(getFont());
			int baseline = (strip - fm.getHeight()) / 2 + fm.getAscent();
			for (String line : lines) {
				float w = FontLoader.widthWithFallback(g2, line, getFont(), fallback);
				FontLoader.drawWithFallback(g2, line, Math.round((getWidth() - w) / 2f), baseline, getFont(), fallback);
				baseline += fm.getHeight();
			}
		} finally {
			g2.dispose();
		}
	}

	/** The caption as it is drawn, a line each: whole if it fits the card's width, broken between words if not. */
	List<String> lines() {
		String text = getText() == null ? "" : getText();
		FontRenderContext frc = WrappedTextLabel.layoutContext(defaultScreen());
		if (fits(text, frc)) return List.of(text);

		Matcher tag = TAG.matcher(text);
		boolean tagged = tag.find();
		List<String> lines = wrap(tagged ? text.substring(0, tag.start()) : text, frc);
		if (tagged) {
			String joined = lines.get(lines.size() - 1) + " " + tag.group().trim();
			if (fits(joined, frc)) lines.set(lines.size() - 1, joined);
			else lines.addAll(wrap(tag.group().trim(), frc));
		}
		return lines;
	}

	private boolean fits(String line, FontRenderContext frc) {
		return FontLoader.widthWithFallback(frc, line, getFont(), fallback) <= width - SLACK;
	}

	private List<String> wrap(String text, FontRenderContext frc) {
		return WrappedTextLabel.wrap(text, getFont(), fallback, width - SLACK, frc);
	}

	/** The screen to measure for. One for layout and drawing alike, so that both break the text the same way. */
	private static GraphicsConfiguration defaultScreen() {
		return GraphicsEnvironment.isHeadless() ? null
				: GraphicsEnvironment.getLocalGraphicsEnvironment().getDefaultScreenDevice().getDefaultConfiguration();
	}
}
