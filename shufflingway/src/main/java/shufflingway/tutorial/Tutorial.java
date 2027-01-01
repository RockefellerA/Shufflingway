package shufflingway.tutorial;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.KeyEvent;
import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import javax.swing.JButton;
import javax.swing.JOptionPane;
import javax.swing.RootPaneContainer;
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
	/** An overlay on a window over the board, and what the window held when it was put on. */
	private record Popup(Container content, CoachOverlay overlay) {}
	/** The windows up over the board that steps happen in: the payment dialog, the Stack's and the EX Burst prompt. */
	private final Map<Window, Popup> popups = new LinkedHashMap<>();
	/** What {@link #dialog} was last placed around; it is placed again when this changes. */
	private List<Object> placedAround = List.of();

	/**
	 * The keyboard half of the lock: Space presses the board's Next or the Stack window's OK, and a menu's accelerators
	 * act from anywhere.
	 */
	private final KeyEventDispatcher keyBlocker = this::blocksKey;

	private Tutorial(TutorialGame game) {
		this.game   = game;
		this.board  = new TutorialBoard(game);
		List<TutorialSection> sections = new TutorialTopics(board).sections();
		this.topics = sections.stream().flatMap(s -> s.topics().stream()).toList();
		this.contents = new CoachContents(sections, this::play, this::leave);
		board.setContents(contents);
		this.cpuPassMsOutside = game.cpuPassMs();
	}

	private boolean blocksKey(KeyEvent e) {
		Component root = e.getComponent() == null ? null : SwingUtilities.getRoot(e.getComponent());
		if (root == null || root != game.frame() && !popups.containsKey(root)) return false;
		return !(e.getKeyCode() == KeyEvent.VK_SPACE && root == game.frame()
				&& (e.getID() == KeyEvent.KEY_RELEASED || asksForSpace()));
	}

	/** Whether the step on screen has the player click the board's Next or the Stack window's OK, which Space does too. */
	private boolean asksForSpace() {
		TutorialStep now = step();
		if (now == null || !now.takesClicks()) return false;
		CoachOverlay.Target at = now.target().get();
		return at != null && (at.component() == game.nextButton() || at.component() == game.letHappenButton());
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
			goTo(0);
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
		coachPopups(List.of());
		if (overlay != null) overlay.uninstall();
		game.setCpuPassMs(cpuPassMsOutside);
		game.tutorialClosed();
	}

	// -------------------------------------------------------------------------
	// Steps
	// -------------------------------------------------------------------------

	private List<TutorialStep> steps() { return topics.get(topic).steps(); }

	/** The step on screen, or {@code null} between steps, while the game goes on after a {@code pause} and while a board is being dealt. */
	TutorialStep step() { return step < 0 || dialog == null ? null : steps().get(step); }

	/**
	 * Whether the step on screen asks for {@code choice} in the menu of the card it points at: a prompt that
	 * has the player choose there ends with the choice, word for word.
	 */
	public boolean asksFor(String choice) {
		TutorialStep now = step();
		return now != null && now.prompt != null && now.prompt.endsWith("then " + choice);
	}

	private void tick() {
		if (step < 0) return;
		coachPopups(board.popups());
		if (betweenSteps) {
			if (readyFor(steps().get(step))) show(step);
			return;
		}
		TutorialStep now = steps().get(step);
		if (now.kind != TutorialStep.Kind.TELL && now.isDone()) { next(); return; }
		if (now.kind == TutorialStep.Kind.PAY && board.paymentDialog() == null) { goTo(stepThatOpened(step)); return; }
		refresh();
	}

	/** The step before {@code pay} that had the player open the payment dialog. */
	private int stepThatOpened(int pay) {
		int i = pay;
		while (steps().get(i).kind == TutorialStep.Kind.PAY) i--;
		return i;
	}

	private boolean readyFor(TutorialStep s) {
		return s.isReady() && switch (s.kind) {
			case PAY   -> board.paymentDialog() != null;
			case PAUSE -> game.isCpuWaiting() && game.isSettled();
			case ASK   -> (game.isSettled() || game.isAsking()) && s.target().get() != null;
			default    -> game.isSettled() || game.isAsking();
		};
	}

	private void next() {
		if (step + 1 < steps().size()) { goTo(step + 1); return; }
		contents.setFinished(topic);
		if (topic + 1 < topics.size()) play(topic + 1);
		else leave();
	}

	/** Lets the game go on after a {@code pause}, in full view; {@link #tick} moves on once the step is done. */
	private void resumeGame() {
		setDialog(null);
		aim(null);
		game.letCpuGoOn();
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
		if (s.kind == TutorialStep.Kind.PAUSE)
			buttons.add(CoachDialog.forward("Next", () -> { SoundEffects.play(Sound.TICK); resumeGame(); }));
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
		List<CoachOverlay> all = new ArrayList<>(List.of(overlay));
		for (Popup p : popups.values()) all.add(p.overlay());
		return all;
	}

	private void refresh() {
		overlay.refresh();
		place();
		for (CoachOverlay o : overlays()) o.refresh();
	}

	/** Puts the contents list and the dialog where they belong, when something they are placed around has moved. */
	private void place() {
		Rectangle area = boardArea();
		List<Rectangle> windows = new ArrayList<>();
		for (Window w : board.windowsOverBoard())
			windows.add(new Rectangle(SwingUtilities.convertPoint(w, 0, 0, overlay), w.getSize()));
		List<Object> around = List.of(area, windows, contents.getBounds());
		if (around.equals(placedAround)) return;

		// Beside the CPU's piles, which stand in the corner.
		Rectangle piles = SwingUtilities.convertRectangle(game.cpuDeck().getParent(), game.cpuDeck().getBounds(), overlay);
		contents.setLocation(piles.x + piles.width + UiScale.scale(14), area.y + UiScale.scale(8));
		placedAround = List.of(area, windows, contents.getBounds());
		if (dialog == null) return;

		List<Rectangle> cardsInPlay = new ArrayList<>();
		for (CoachOverlay.Target t : board.field()) {
			Rectangle r = t.boundsIn(overlay);
			if (r != null) cardsInPlay.add(r);
		}
		List<Rectangle> avoid = new ArrayList<>(List.of(contents.getBounds()));
		for (Rectangle w : windows) {
			Rectangle clear = new Rectangle(w);
			clear.grow(UiScale.scale(10), UiScale.scale(10));
			avoid.add(clear);
		}
		overlay.placeDialog(area, whereToSpeak(steps().get(step), area), avoid, cardsInPlay);
	}

	/** Where the dialog would stand with nothing in its way: the middle of the board, but for two kinds of step. */
	private Point whereToSpeak(TutorialStep s, Rectangle area) {
		CoachOverlay.Target t = s.target().get();
		if (t != null && SwingUtilities.getWindowAncestor(t.component()) != game.frame()) {
			// Beside the window it is in, on the side of what it points at, so the arrow crosses little of it.
			Rectangle r = t.boundsIn(overlay);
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

	/**
	 * Puts an overlay on each of the windows {@code up} over the board that has none, and forgets those that
	 * have closed. The Stack's window swaps its whole content when it shrinks to a bar, and gets a new one then.
	 */
	private void coachPopups(List<Window> up) {
		popups.entrySet().removeIf(e -> {
			boolean stays = up.contains(e.getKey())
					&& ((RootPaneContainer) e.getKey()).getContentPane() == e.getValue().content();
			if (!stays) e.getValue().overlay().uninstall();
			return !stays;
		});
		if (popups.size() == up.size()) return;
		for (Window w : up) {
			if (popups.containsKey(w)) continue;
			RootPaneContainer in = (RootPaneContainer) w;
			CoachOverlay o = new CoachOverlay(in.getRootPane());
			o.setDialogElsewhere(() -> dialog == null || !dialog.isShowing() ? null
					: SwingUtilities.convertRectangle(overlay, dialog.getBounds(), o));
			popups.put(w, new Popup(in.getContentPane(), o));
		}
		aim(betweenSteps ? null : steps().get(step));
	}
}
