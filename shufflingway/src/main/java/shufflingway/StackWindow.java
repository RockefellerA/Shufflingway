package shufflingway;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Image;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JWindow;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;

import shufflingway.graphics.CardAnimation;
import shufflingway.graphics.TriangleIcon;
import shufflingway.graphics.WrappedTextLabel;

/**
 * The window this player answers the opponent's Stack entry in: the card, what it is about to do,
 * Respond and OK. Over an entry of their own it is where they add to the Stack before the opponent
 * answers, with Add and Pass.
 *
 * <p>It comes in two sizes, both centred on the seam between the two fields. Open, it holds
 * everything needed to decide whether to respond. Collapsed, it is one line, clear of the cards the
 * open window covers. Respond collapses it, since a response is made from
 * the board, and the arrow at either size switches to the other, so the entry can be read again
 * partway through a response.
 *
 * <p>The two sizes are two content panes, swapped, rather than one hidden inside the other, so
 * only the controls of the size on screen are in the window at all.
 */
final class StackWindow {

	/** What the controls do. The owner checks the window is still the current one. */
	interface Actions {
		/** OK or Pass: this player passes. */
		void pass();
		/** Respond or Add: this player acts from the board. */
		void respond();
		/** The pointer is over the card or its name. */
		void zoom();
		/** The pointer has left it. */
		void unzoom();
	}

	private static final Color BACKGROUND = new Color(28, 24, 40);
	private static final Color EDGE       = new Color(160, 110, 220);
	private static final Color HEADER     = new Color(210, 170, 255);
	private static final Color EFFECT     = new Color(205, 195, 220);
	private static final String WAITING    = "Your response...";
	private static final String PASSING    = "No response available — passing...";
	private static final String RESPONDING = "Responding — cast a response, or OK to pass...";
	private static final String WAITING_OWN = "Add to the Stack, or pass...";
	private static final String PASSING_OWN = "Nothing you can add — passing...";
	private static final String ADDING      = "Adding — cast or use something, or Pass...";

	private final JFrame owner;
	private final JWindow window;
	private final Actions actions;
	/** The screen point the window centres on, or {@code null} for the middle of the frame. */
	private final Supplier<Point> boardCentre;
	private final String kind;
	/** Whether the entry is this player's own. */
	private final boolean own;

	private final JPanel openPane;
	private final JPanel barPane;
	private final JLabel statusLabel;
	private final JLabel barKindLabel;
	private final JButton openRespond;
	private final JButton barRespond;
	private final JButton openOk;
	private final JButton barOk;

	private boolean collapsed = false;
	private boolean responding = false;

	/**
	 * Builds the window, without showing it.
	 *
	 * @param kind       "Summon", "Auto" or "Action": the header, and the collapsed bar's label
	 * @param own        whether the entry is this player's, which they may add to, rather than the opponent's
	 * @param effectText what the entry will do, as it will resolve; {@code null} or blank for none
	 * @param choices    what the entry settled as it went on the Stack, a line each: the menu options it
	 *                   selected, its targets, a division of damage; empty for one that settled nothing
	 * @param boardCentre where on screen the window centres, at either size, asked each time it is
	 *                    placed; {@code null} from it puts the window in the middle of the frame
	 */
	StackWindow(JFrame owner, String kind, boolean own, String cardName, String effectText, List<String> choices,
			String imageUrl, Supplier<Point> boardCentre, Actions actions) {
		this.owner = owner;
		this.kind = kind;
		this.own = own;
		this.boardCentre = boardCentre;
		this.actions = actions;
		window = new JWindow(owner);
		window.setFocusableWindowState(false);   // the keyboard stays with the board, where Space presses OK (NextOnSpace)

		statusLabel  = new JLabel(own ? WAITING_OWN : WAITING, SwingConstants.CENTER);
		barKindLabel = new JLabel(kind.toUpperCase(Locale.ROOT));
		openRespond  = button(own ? "Add" : "Respond");
		barRespond   = button(own ? "Add" : "Respond");
		openOk       = button(own ? "Pass" : "OK");
		barOk        = button(own ? "Pass" : "OK");
		openPane = buildOpenPane(cardName, effectText, choices, imageUrl);
		barPane  = buildBarPane(cardName);
		window.setContentPane(openPane);
	}

	/** Puts the window up at its open size, in the middle of the frame. */
	void show() {
		window.pack();
		place();
		window.setVisible(true);
	}

	void dispose() {
		window.dispose();
	}

	/** The window itself, for what has to stand it aside (see {@link ModalStepAside}). */
	JWindow window() {
		return window;
	}

	/** Says whether the window is about to pass by itself, for want of anything to respond with. */
	void setPassingByItself(boolean passing) {
		if (responding) return;
		statusLabel.setText(passing ? (own ? PASSING_OWN : PASSING) : own ? WAITING_OWN : WAITING);
	}

	boolean isCollapsed() {
		return collapsed;
	}

	/** The Respond or Add button of the size on screen; the bar has none once it was pressed. */
	JButton respondButton() { return collapsed ? barRespond : openRespond; }

	/** The OK or Pass button of the size on screen. */
	JButton okButton() { return collapsed ? barOk : openOk; }

	/** Switches to the collapsed bar, or back to the open window. */
	void setCollapsed(boolean collapse) {
		if (collapse == collapsed) return;
		collapsed = collapse;
		// The pointer was over the card or the name, and both are about to move.
		actions.unzoom();
		window.setContentPane(collapse ? barPane : openPane);
		window.pack();
		place();
		window.validate();
		window.repaint();
	}

	// ---- Building ------------------------------------------------------------

	private JPanel buildOpenPane(String cardName, String effectText, List<String> choices, String imageUrl) {
		JPanel panel = framed(new JPanel(new BorderLayout(6, 6)), 10, 14);

		JLabel header = new JLabel(spaced(kind), SwingConstants.CENTER);
		header.setFont(FontLoader.loadPixelFont(13));
		header.setForeground(HEADER);
		JButton collapse = arrowButton(TriangleIcon.Direction.DOWN,
				"Shrink to a bar, out of the way of the cards behind it");
		collapse.addActionListener(e -> setCollapsed(true));
		JPanel headerRow = new JPanel(new BorderLayout());
		headerRow.setOpaque(false);
		headerRow.add(header, BorderLayout.CENTER);
		headerRow.add(collapse, BorderLayout.EAST);
		// As wide as the arrow, so the header stays centred over the card.
		headerRow.add(Box.createRigidArea(collapse.getPreferredSize()), BorderLayout.WEST);
		panel.add(headerRow, BorderLayout.NORTH);

		JLabel cardImg = new JLabel("", SwingConstants.CENTER);
		cardImg.setPreferredSize(new Dimension(CardAnimation.CARD_W, CardAnimation.CARD_H));
		hoverZooms(cardImg);
		loadCardImage(cardImg, imageUrl);

		JLabel nameLabel = new JLabel(cardName, SwingConstants.CENTER);
		nameLabel.setFont(FontLoader.loadPixelFont(UiScale.macSize(10f, 13f)));
		nameLabel.setForeground(Color.WHITE);
		nameLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

		JPanel textPanel = new JPanel();
		textPanel.setLayout(new BoxLayout(textPanel, BoxLayout.Y_AXIS));
		textPanel.setOpaque(false);
		textPanel.add(nameLabel);
		if (effectText != null && !effectText.isBlank()) textPanel.add(wrapped(effectText, EFFECT, 3, 0));
		for (String choice : choices) textPanel.add(wrapped(choice, Color.WHITE, 6, 2));

		JPanel imagePanel = new JPanel(new BorderLayout(3, 3));
		imagePanel.setOpaque(false);
		imagePanel.add(cardImg,   BorderLayout.CENTER);
		imagePanel.add(textPanel, BorderLayout.SOUTH);
		panel.add(imagePanel, BorderLayout.CENTER);

		statusLabel.setFont(FontLoader.loadPixelFont(10));
		statusLabel.setForeground(Color.LIGHT_GRAY);

		openOk.addActionListener(e -> actions.pass());
		openRespond.addActionListener(e -> respond());
		JPanel btnPanel = new JPanel(new GridLayout(1, 2, 4, 0));
		btnPanel.setOpaque(false);
		btnPanel.add(openRespond);
		btnPanel.add(openOk);

		JPanel bottomPanel = new JPanel(new BorderLayout(4, 4));
		bottomPanel.setOpaque(false);
		bottomPanel.add(statusLabel, BorderLayout.NORTH);
		bottomPanel.add(btnPanel,    BorderLayout.CENTER);
		panel.add(bottomPanel, BorderLayout.SOUTH);
		return panel;
	}

	/** One line: the arrow back to the open window, what is on the Stack, and the buttons. */
	private JPanel buildBarPane(String cardName) {
		JPanel panel = framed(new JPanel(new BorderLayout(8, 0)), 4, 6);

		JButton expand = arrowButton(TriangleIcon.Direction.UP, "Show the card and its effect again");
		expand.addActionListener(e -> setCollapsed(false));
		panel.add(expand, BorderLayout.WEST);

		barKindLabel.setFont(FontLoader.loadPixelFont(10));
		barKindLabel.setForeground(HEADER);
		JLabel name = new JLabel(cardName);
		name.setFont(FontLoader.loadPixelFont(UiScale.macSize(10f, 13f)));
		name.setForeground(Color.WHITE);
		JPanel what = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 0));
		what.setOpaque(false);
		what.add(barKindLabel);
		what.add(name);
		hoverZooms(what);
		JPanel middle = new JPanel(new GridBagLayout());   // centres the line vertically
		middle.setOpaque(false);
		middle.add(what);
		panel.add(middle, BorderLayout.CENTER);

		barOk.addActionListener(e -> actions.pass());
		barRespond.addActionListener(e -> respond());
		JPanel btnPanel = new JPanel(new GridLayout(1, 0, 4, 0));
		btnPanel.setOpaque(false);
		btnPanel.add(barRespond);
		btnPanel.add(barOk);
		panel.add(btnPanel, BorderLayout.EAST);
		return panel;
	}

	// ---- Behaviour -----------------------------------------------------------

	/** Respond or Add, from either size: the board is this player's now, so the window gets out of its way. */
	private void respond() {
		if (responding) return;
		responding = true;
		openRespond.setEnabled(false);
		// Gone rather than greyed: the bar has no room to spare, and OK is all it still offers.
		barRespond.getParent().remove(barRespond);
		statusLabel.setText(own ? ADDING : RESPONDING);
		barKindLabel.setText(own ? "Adding above" : "Responding to");
		actions.respond();
		if (!collapsed) {
			setCollapsed(true);
		} else {
			// Pressed on the bar, which has lost a button: fit it to what is left.
			window.pack();
			place();
		}
	}

	/**
	 * Centres the window on {@link #boardCentre}, kept inside the frame.
	 */
	private void place() {
		if (!owner.isShowing()) return;
		Rectangle frameBounds = new Rectangle(owner.getLocationOnScreen(), owner.getSize());
		Point centre = boardCentre != null ? boardCentre.get() : null;
		if (centre == null) centre = new Point((int) frameBounds.getCenterX(), (int) frameBounds.getCenterY());
		int x = centre.x - window.getWidth() / 2;
		int y = centre.y - window.getHeight() / 2;
		x = Math.max(frameBounds.x, Math.min(x, frameBounds.x + frameBounds.width - window.getWidth()));
		y = Math.max(frameBounds.y, Math.min(y, frameBounds.y + frameBounds.height - window.getHeight()));
		window.setLocation(x, y);
	}

	private void hoverZooms(JComponent c) {
		c.addMouseListener(new MouseAdapter() {
			@Override public void mouseEntered(MouseEvent e) { actions.zoom(); }
			@Override public void mouseExited(MouseEvent e)  { actions.unzoom(); }
		});
	}

	private static void loadCardImage(JLabel target, String imageUrl) {
		new SwingWorker<ImageIcon, Void>() {
			@Override protected ImageIcon doInBackground() throws Exception {
				Image img = ImageCache.load(imageUrl);
				return img == null ? null : CardAnimation.cardIcon(img, CardAnimation.CARD_W, CardAnimation.CARD_H);
			}
			@Override protected void done() {
				try {
					ImageIcon icon = get();
					if (icon != null) { target.setIcon(icon); target.setText(null); }
				} catch (InterruptedException | ExecutionException ignored) {}
			}
		}.execute();
	}

	// ---- Parts ---------------------------------------------------------------

	private static JPanel framed(JPanel panel, int padV, int padH) {
		panel.setBackground(BACKGROUND);
		panel.setBorder(BorderFactory.createCompoundBorder(
				BorderFactory.createLineBorder(EDGE, 2),
				BorderFactory.createEmptyBorder(padV, padH, padV, padH)));
		return panel;
	}

	/**
	 * Centred text under the card's name, broken to the window's width. Not an HTML label: that lays
	 * each line out at 1x and draws it wider on a Retina screen, running a full centred line off the
	 * window's right edge. This one lays its lines out at the widths the screen draws them at.
	 */
	private static WrappedTextLabel wrapped(String text, Color colour, int padTop, int padBottom) {
		WrappedTextLabel label = new WrappedTextLabel(text,
				UiScale.macSize(9f, 12f), UiScale.scale(UiScale.macSize(300, 364)));
		label.setForeground(colour);
		label.setAlignmentX(Component.CENTER_ALIGNMENT);
		label.setBorder(BorderFactory.createEmptyBorder(padTop, 0, padBottom, 0));
		return label;
	}

	private static JButton button(String text) {
		JButton b = new JButton(text);
		b.setFont(FontLoader.loadPixelFont(11));
		b.setFocusable(false);
		return b;
	}

	/** A small borderless arrow, in the header's colour. */
	private static JButton arrowButton(TriangleIcon.Direction direction, String tooltip) {
		int size = UiScale.scale(10);
		JButton b = new JButton(new TriangleIcon(direction, size, direction == TriangleIcon.Direction.UP
				|| direction == TriangleIcon.Direction.DOWN ? size * 2 / 3 : size));
		b.setForeground(HEADER);
		b.setFocusable(false);
		b.setToolTipText(tooltip);
		b.setContentAreaFilled(false);
		b.setBorderPainted(false);
		b.setFocusPainted(false);
		int pad = UiScale.scale(5);
		b.setBorder(BorderFactory.createEmptyBorder(pad, pad, pad, pad));
		return b;
	}

	/** "Action" as the header spells it: "A C T I O N". */
	private static String spaced(String word) {
		return String.join(" ", word.toUpperCase(Locale.ROOT).split(""));
	}

	// ---- For tests and renders ----------------------------------------------

	/** The pane of the size on screen. */
	JComponent currentPane() {
		return collapsed ? barPane : openPane;
	}
}
