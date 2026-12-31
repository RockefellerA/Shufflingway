package shufflingway.menu;

import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextPane;
import javax.swing.KeyStroke;
import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import shufflingway.Changelog;
import shufflingway.Changelog.Release;

/** Help → Changelog: every release in the bundled changelog, newest first, ten to a page. */
public final class ChangelogDialog extends JDialog {

	static final int PER_PAGE = 10;

	private static final String BULLET = "•  ";

	private final List<Release> releases;
	private int page;

	final JTextPane text = new JTextPane();
	final JScrollPane scroll = new JScrollPane(text);
	final JButton newer = new JButton("Newer");
	final JButton older = new JButton("Older");
	final JLabel position = new JLabel();

	public ChangelogDialog(Window owner) {
		this(owner, Changelog.releases());
	}

	ChangelogDialog(Window owner, List<Release> releases) {
		super(owner, "Changelog", ModalityType.MODELESS);
		this.releases = releases;
		setDefaultCloseOperation(DISPOSE_ON_CLOSE);
		getRootPane().registerKeyboardAction(e -> dispose(),
				KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

		text.setEditable(false);
		text.setMargin(new Insets(8, 10, 8, 10));
		scroll.setPreferredSize(new Dimension(620, 480));

		newer.addActionListener(e -> showPage(page - 1));
		older.addActionListener(e -> showPage(page + 1));
		JPanel pager = new JPanel(new FlowLayout(FlowLayout.LEFT));
		pager.add(newer);
		pager.add(position);
		pager.add(older);

		JButton close = new JButton("Close");
		close.addActionListener(e -> dispose());
		getRootPane().setDefaultButton(close);
		JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
		buttons.add(close);

		JPanel south = new JPanel(new BorderLayout());
		south.add(pager, BorderLayout.WEST);
		south.add(buttons, BorderLayout.EAST);

		JPanel content = new JPanel(new BorderLayout(0, 8));
		content.setBorder(BorderFactory.createEmptyBorder(10, 10, 6, 10));
		content.add(scroll, BorderLayout.CENTER);
		content.add(south, BorderLayout.SOUTH);
		setContentPane(content);
		showPage(0);
		pack();
		setLocationRelativeTo(owner);
	}

	private int pages() {
		return Math.max(1, Math.ceilDiv(releases.size(), PER_PAGE));
	}

	/** Shows a page, counted from 0, from its top. */
	private void showPage(int page) {
		this.page = page;
		text.setText("");
		int from = page * PER_PAGE;
		int bullet = text.getFontMetrics(text.getFont()).stringWidth(BULLET);
		for (Release release : releases.subList(from, Math.min(from + PER_PAGE, releases.size()))) {
			append(release.version(), headingLetters(), spacing(0, text.getDocument().getLength() == 0 ? 0 : 16));
			for (String change : release.changes()) append(BULLET + change, SimpleAttributeSet.EMPTY, spacing(bullet, 4));
		}
		text.setCaretPosition(0);
		scroll.getViewport().setViewPosition(new Point());   // the caret alone stops short of the top margin
		position.setText("Page " + (page + 1) + " of " + pages());
		newer.setEnabled(page > 0);
		older.setEnabled(page < pages() - 1);
	}

	/**
	 * Adds a paragraph to the end of the page. It takes the pane's own font and colour, which follow
	 * the theme, except where {@code letters} says otherwise.
	 */
	private void append(String line, AttributeSet letters, AttributeSet spacing) {
		StyledDocument doc = text.getStyledDocument();
		try {
			// The break belongs to the paragraph above, whose last line would grow to fit a heading's.
			if (doc.getLength() > 0) doc.insertString(doc.getLength(), "\n", SimpleAttributeSet.EMPTY);
			doc.insertString(doc.getLength(), line, letters);
			doc.setParagraphAttributes(doc.getLength(), 0, spacing, false);
		} catch (BadLocationException e) {
			throw new IllegalStateException(e);
		}
	}

	private AttributeSet headingLetters() {
		SimpleAttributeSet letters = new SimpleAttributeSet();
		StyleConstants.setBold(letters, true);
		StyleConstants.setFontSize(letters, text.getFont().getSize() + 3);
		return letters;
	}

	/** @param hang how far the lines after the first are indented, which puts them under a change's text */
	private static AttributeSet spacing(int hang, int above) {
		SimpleAttributeSet spacing = new SimpleAttributeSet();
		StyleConstants.setLeftIndent(spacing, hang);
		StyleConstants.setFirstLineIndent(spacing, -hang);
		StyleConstants.setSpaceAbove(spacing, above);
		return spacing;
	}
}
