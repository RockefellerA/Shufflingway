package shufflingway.tutorial;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;

import scraper.DeckDatabase;
import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.AppLogger;
import shufflingway.ImageCache;
import shufflingway.UiScale;
import shufflingway.audio.Sound;
import shufflingway.audio.SoundEffects;

/**
 * Runs the tutorial: a game against a CPU that does as it is told, played a step at a time under a
 * {@link CoachOverlay} that lets the player click only what the step asks for. What it teaches is
 * {@link TutorialTopics}; this only plays it.
 *
 * <p>Each topic deals its own board ({@link TutorialStage}), so any can be started from the contents
 * list at any time. The steps drive the real game through the real controls. This watches the board on
 * a timer to see when a step has been done, since no one event covers every way a board changes.
 *
 * <p>Between two steps the board is left to settle in full view: the coach's dialog and the dimming go
 * while a card slides into place or the CPU passes, and come back with the next step.
 */
public final class Tutorial {

	private static final int TICK_MS = 50;

	/** How long the CPU is shown holding priority here: long enough to notice, and it happens at every phase. */
	private static final int CPU_PASS_MS = 800;

	private final TutorialGame game;
	private final TutorialBoard board;
	private final List<TutorialTopic> topics;
	private final Map<String, DeckCardDetail> cards = new HashMap<>();

	private final CoachContents contents;
	/** The overlay on the board, while the tutorial is open. */
	private CoachOverlay overlay;
	private final Timer         ticker = new Timer(TICK_MS, e -> tick());
	private final int           cpuPassMsOutside;

	private boolean closed;
	private int topic;
	/** The step on screen, or the one coming up while {@link #betweenSteps}; -1 while no board is dealt. */
	private int step = -1;
	private boolean betweenSteps;

	private CoachDialog  dialog;
	/** The overlay on the payment dialog, and the dialog it is on, while one is up. */
	private CoachOverlay paymentOverlay;
	private JDialog      paymentDialog;
	/** What {@link #dialog} was last placed around; it is placed again when this changes. */
	private List<Object> placedAround = List.of();

	/** The keyboard half of the lock: Space presses a focused button, and a menu's accelerators act from anywhere. */
	private final KeyEventDispatcher keyBlocker = this::blocksKey;

	private Tutorial(TutorialGame game) {
		this.game   = game;
		this.board  = new TutorialBoard(game);
		this.topics = new TutorialTopics(board).all();
		this.contents = new CoachContents(topics.stream().map(TutorialTopic::title).toList(), this::play, this::leave);
		this.cpuPassMsOutside = game.cpuPassMs();
	}

	private boolean blocksKey(KeyEvent e) {
		Component root = e.getComponent() == null ? null : SwingUtilities.getRoot(e.getComponent());
		return root != null && (root == game.frame() || root == paymentDialog);
	}

	/**
	 * Opens the tutorial on {@code game} at its first topic, once its cards and their pictures are loaded.
	 * Says so instead when the card data has not been fetched yet.
	 */
	public static Tutorial open(TutorialGame game) {
		Tutorial t = new Tutorial(game);
		game.frame().setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
		new SwingWorker<Boolean, Void>() {
			@Override protected Boolean doInBackground() throws Exception { return t.loadCards(); }
			@Override protected void done() {
				game.frame().setCursor(null);
				if (t.closed) return;
				boolean ready = false;
				try {
					ready = get();
				} catch (InterruptedException | ExecutionException e) {
					AppLogger.log("Tutorial cards could not be loaded", e);
				}
				if (ready) { t.begin(); return; }
				t.close();
				JOptionPane.showMessageDialog(game.frame(),
						"The tutorial needs the card data.\nChoose Help > Getting Started to fetch it, then start the tutorial again.",
						"Tutorial", JOptionPane.INFORMATION_MESSAGE);
			}
		}.execute();
		return t;
	}

	/** Reads every card the topics use; {@code false} when one is not in the database. */
	boolean loadCards() throws SQLException {
		Set<String> serials = new LinkedHashSet<>();
		for (TutorialTopic t : topics) serials.addAll(t.stage().serials());
		try (DeckDatabase db = new DeckDatabase()) {
			for (String s : serials) {
				DeckCardDetail d = db.getCardDetailBySerial(s);
				if (d == null) return false;
				cards.put(s, d);
			}
		}
		for (DeckCardDetail d : cards.values()) {
			try {
				ImageCache.load(d.imageUrl());
			} catch (IOException e) {
				AppLogger.log("No picture for " + d.name(), e);   // its slot shows a placeholder
			}
		}
		return true;
	}

	void begin() {
		game.setCpuPassMs(CPU_PASS_MS);
		overlay = new CoachOverlay(game.frame().getRootPane());
		overlay.add(contents);
		KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyBlocker);
		ticker.start();
		play(0);
	}

	/** Starts topic {@code i} from its beginning, whatever is on the board. */
	void play(int i) {
		step = -1;
		game.leave(() -> {
			if (closed) return;
			topic = i;
			contents.setCurrent(i);
			contents.open(false);
			topics.get(i).stage().deal(game, serial -> game.print(cards.get(serial)));
			show(0);
		});
	}

	/** Leaves the tutorial for an empty board. */
	private void leave() {
		step = -1;
		game.leave(() -> {
			if (closed) return;
			close();
			game.reset();
		});
	}

	/** Takes the coach off the board and gives the board back, as it stands. */
	public void close() {
		closed = true;
		ticker.stop();
		KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyBlocker);
		coachPayment(null);
		if (overlay != null) overlay.uninstall();
		game.setCpuPassMs(cpuPassMsOutside);
		game.tutorialClosed();
	}

	// -------------------------------------------------------------------------
	// Steps
	// -------------------------------------------------------------------------

	private List<TutorialStep> steps() { return topics.get(topic).steps(); }

	/** The step on screen, or {@code null} between steps and while a board is being dealt. */
	TutorialStep step() { return step < 0 || betweenSteps ? null : steps().get(step); }

	private void tick() {
		if (step < 0) return;
		coachPayment(board.paymentDialog());
		if (betweenSteps) {
			if (readyFor(steps().get(step))) show(step);
			return;
		}
		TutorialStep now = steps().get(step);
		if (now.kind != TutorialStep.Kind.TELL && now.isDone()) { next(); return; }
		if (now.kind == TutorialStep.Kind.PAY && paymentDialog == null) { goTo(stepThatOpened(step)); return; }
		refresh();
	}

	/** The step before {@code pay} that had the player open the payment dialog. */
	private int stepThatOpened(int pay) {
		int i = pay;
		while (steps().get(i).kind == TutorialStep.Kind.PAY) i--;
		return i;
	}

	private boolean readyFor(TutorialStep s) {
		return s.kind == TutorialStep.Kind.PAY ? paymentDialog != null
				: game.isSettled();
	}

	private void next() {
		if (step + 1 < steps().size()) { goTo(step + 1); return; }
		contents.setFinished(topic);
		if (topic + 1 < topics.size()) play(topic + 1);
		else leave();
	}

	/** Shows step {@code i}, once the board is ready for it. */
	private void goTo(int i) {
		if (readyFor(steps().get(i))) { show(i); return; }
		step = i;
		betweenSteps = true;
		setDialog(null);
		aim(null);
	}

	private void show(int i) {
		step = i;
		betweenSteps = false;
		TutorialStep s = steps().get(i);
		setDialog(new CoachDialog(topics.get(topic).title(), (i + 1) + " / " + steps().size(), s.text, s.prompt,
				buttonsFor(i)));
		aim(s);
	}

	private JButton[] buttonsFor(int i) {
		List<JButton> buttons = new ArrayList<>();
		TutorialStep s = steps().get(i);
		// Back only over what was read: a step that was played has changed the board.
		if (i > 0 && steps().get(i - 1).kind == TutorialStep.Kind.TELL
				&& (s.kind == TutorialStep.Kind.TELL || s.kind == TutorialStep.Kind.ASK))
			buttons.add(CoachDialog.backward("Back", () -> { SoundEffects.play(Sound.TICK); show(i - 1); }));
		if (s.kind == TutorialStep.Kind.TELL) {
			String label = i + 1 < steps().size() ? "Next" : topic + 1 < topics.size() ? "Next topic" : "Finish";
			buttons.add(CoachDialog.forward(label, () -> { SoundEffects.play(Sound.TICK); next(); }));
		}
		return buttons.toArray(JButton[]::new);
	}

	// -------------------------------------------------------------------------
	// The coach on screen
	// -------------------------------------------------------------------------

	private void setDialog(CoachDialog d) {
		dialog = d;
		overlay.setDialog(d);
		placedAround = List.of();
	}

	/** Points at what {@code s} does and dims the rest; {@code null}, or a step that only watches, leaves the board in full view. */
	private void aim(TutorialStep s) {
		boolean dimming = s != null && s.kind != TutorialStep.Kind.WATCH;
		for (CoachOverlay o : overlays()) {
			o.setTarget(s == null ? () -> null : s.target(), s != null && s.takesClicks());
			o.setDimming(dimming);
		}
		refresh();
	}

	private List<CoachOverlay> overlays() {
		return paymentOverlay == null ? List.of(overlay) : List.of(overlay, paymentOverlay);
	}

	private void refresh() {
		overlay.refresh();
		place();
		for (CoachOverlay o : overlays()) o.refresh();
	}

	/** Puts the contents list and the dialog where they belong, when something they are placed around has moved. */
	private void place() {
		Rectangle area = boardArea();
		Rectangle payment = paymentDialog == null ? new Rectangle()
				: new Rectangle(SwingUtilities.convertPoint(paymentDialog, 0, 0, overlay), paymentDialog.getSize());
		List<Object> around = List.of(area, payment, contents.getBounds());
		if (around.equals(placedAround)) return;

		// Beside the CPU's piles, which stand in the corner.
		Rectangle piles = SwingUtilities.convertRectangle(game.cpuDeck().getParent(), game.cpuDeck().getBounds(), overlay);
		contents.setLocation(piles.x + piles.width + UiScale.scale(14), area.y + UiScale.scale(8));
		placedAround = List.of(area, payment, contents.getBounds());
		if (dialog == null) return;

		List<Rectangle> cardsInPlay = new ArrayList<>();
		for (CoachOverlay.Target t : board.field()) {
			Rectangle r = t.boundsIn(overlay);
			if (r != null) cardsInPlay.add(r);
		}
		payment.grow(UiScale.scale(10), UiScale.scale(10));
		overlay.placeDialog(area, whereToSpeak(steps().get(step), area),
				paymentDialog == null ? List.of(contents.getBounds()) : List.of(contents.getBounds(), payment), cardsInPlay);
	}

	/** Where the dialog would stand with nothing in its way: the middle of the board, but for two kinds of step. */
	private Point whereToSpeak(TutorialStep s, Rectangle area) {
		if (s.kind == TutorialStep.Kind.PAY && s.target().get() != null) {
			// Beside the payment dialog, on the side of what it points at, so the arrow crosses little of it.
			Rectangle r = s.target().get().boundsIn(overlay);
			if (r != null) return new Point((int) r.getCenterX(), (int) r.getCenterY());
		}
		if (s.kind == TutorialStep.Kind.WATCH)   // over the hand, which is no use now, and off the rows to be watched
			return new Point((int) area.getCenterX(),
					area.y + area.height - dialog.getPreferredSize().height / 2 - UiScale.scale(8));
		return new Point((int) area.getCenterX(), (int) area.getCenterY());
	}

	/** The board itself, without the side panel, in the overlay's coordinates. */
	private Rectangle boardArea() {
		Container pane = game.frame().getContentPane();
		Component main = ((BorderLayout) pane.getLayout()).getLayoutComponent(BorderLayout.CENTER);
		return SwingUtilities.convertRectangle(pane, main.getBounds(), overlay);
	}

	/** Puts an overlay on the payment dialog while one is up, and forgets it once it has closed. */
	private void coachPayment(JDialog payment) {
		if (payment == paymentDialog) return;
		if (paymentOverlay != null) paymentOverlay.uninstall();
		paymentDialog = payment;
		paymentOverlay = null;
		if (payment == null) return;
		CoachOverlay o = new CoachOverlay(payment.getRootPane());
		o.setDialogElsewhere(() -> dialog == null || !dialog.isShowing() ? null
				: SwingUtilities.convertRectangle(overlay, dialog.getBounds(), o));
		paymentOverlay = o;
		aim(betweenSteps ? null : steps().get(step));
	}
}
