package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.awt.Component;
import java.awt.Container;
import java.awt.EventQueue;
import java.awt.GraphicsEnvironment;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.InputEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JLayeredPane;
import javax.swing.JWindow;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import scraper.DeckDatabase.DeckCardDetail;
import shufflingway.graphics.ResolvingGlow;
import shufflingway.graphics.TargetBead;
import shufflingway.graphics.WrappedTextLabel;
import shufflingway.net.ActionType;
import shufflingway.net.ChoiceKind;
import shufflingway.net.ConnectionListener;
import shufflingway.net.GameAction;
import shufflingway.net.GameConnection;
import shufflingway.net.MatchSetup;

/**
 * A response arriving while this client waits for the opponent's pass on its own Stack entry.
 *
 * <p>Reported from a two-window playtest: "Waiting for your opponent to respond to Reeve..." up,
 * Y'shtola's Stack window beside it, and nothing on screen would take a click. The sequence is
 * Reeve 16-104R entering this player's field, his auto-ability going on the Stack, and the opponent
 * answering it with Y'shtola 5-068L: "Put Y'shtola into the Break Zone: Choose 1 Summon or
 * auto-ability. Cancel its effect."
 *
 * <p>The wait used to be a modal dialog, which blocked the response's Stack window and the board
 * behind it alike, so each client waited on the other. It is a secondary loop now, with the board
 * blocked by {@link MainWindow#refreshOpponentWaitBlock} only while the decision is the opponent's.
 *
 * <p>The window tests need a realised frame. They post real mouse events through the system event
 * queue rather than calling {@code doClick}, which would walk straight past whatever blocks input —
 * the thing under test. A click on the board is posted to the frame, where the OS delivers one, so
 * Swing routes it to whatever lies on top at that point. A control test clicks the Stack window with
 * no wait open, so a failure is the wait, not the synthesised click. They are skipped headless,
 * and run only with {@code -Pdisplay}, since every one of them opens the board on screen.
 */
@Tag("display")
class StackResponseWindowTest {

    private ServerSocket   listener;
    private Socket         hostSide, joinerSide;
    private GameConnection host,     joiner;

    /** What this client sent to the far side, oldest first. */
    private final BlockingQueue<GameAction> sent = new ArrayBlockingQueue<>(64);

    private MainWindow     mw;
    private RemoteOpponent remote;

    @BeforeEach
    void connect() throws IOException {
        listener   = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        joinerSide = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
        hostSide   = listener.accept();
        host   = new GameConnection(hostSide);
        joiner = new GameConnection(joinerSide);
        joiner.addListener(new ConnectionListener() {
            @Override public void onActionReceived(GameAction action) { sent.add(action); }
            @Override public void onDisconnected(String reason) {}
        });
        joiner.start();
    }

    @AfterEach
    void tearDown() throws Exception {
        if (mw != null) {
            // The cancel takes down every wait still parked on the EDT, so the nested loops unwind
            // before the windows they belong to go.
            SwingUtilities.invokeAndWait(() -> {
                remote.cancel();
                for (Window w : mw.frame.getOwnedWindows()) w.dispose();
                mw.frame.dispose();
            });
        }
        if (host     != null) host.close();
        if (joiner   != null) joiner.close();
        if (listener != null) listener.close();
    }

    // =========================================================================================
    // Realised windows
    // =========================================================================================

    @Test
    void aPostedClickReachesTheStackWindowWhenNothingIsWaiting() throws Exception {
        // The control: the opponent's Reeve is on top and this player holds priority on it, with
        // no wait of this client's own open. OK has to pass, or the tests below prove nothing.
        assumeDisplay();
        Cards c = cards();
        onEdt(() -> {
            seat();
            mw.gameState.getIdentity().put(c.reeve, false);
            mw.gameState.pushStack(reeveTrigger(c.reeve, false));
            mw.frame.setVisible(true);
            showTheirEntry();
        });
        JButton ok = awaitButton("OK");

        click(ok);

        awaitTrue(() -> onEdtGet(() -> mw.gameState.stackSize() == 0), "OK resolved Reeve's trigger");
        assertStackPassSent();
    }

    @Test
    void okWaitsForWhatIsStillArriving() throws Exception {
        // Their client has what is on its way in already, and would resolve it ahead of this pass.
        assumeDisplay();
        Cards c = cards();
        onEdt(() -> {
            seat();
            mw.gameState.getIdentity().put(c.reeve, false);
            mw.gameState.pushStack(reeveTrigger(c.reeve, false));
            mw.frame.setVisible(true);
            showTheirEntry();
            mw.turnFlowGate.beginPendingTrigger();
        });
        JButton ok = awaitButton("OK");

        click(ok);
        click(ok);
        settle();
        assertEquals(1, (int) onEdtGet(() -> mw.gameState.stackSize()), "nothing resolves yet");
        assertTrue(sent.isEmpty(), "and no pass has gone out");

        onEdt(() -> mw.turnFlowGate.endPendingTrigger());
        awaitTrue(() -> onEdtGet(() -> mw.gameState.stackSize()) == 0, "the click was lost");
        assertStackPassSent();
        settle();
        assertTrue(sent.isEmpty(), "one pass, however often it was clicked");
    }

    @Test
    void theOpponentsResponseCanBePassedWhileTheirPassOnYourEntryIsAwaited() throws Exception {
        assumeDisplay();
        Cards c = cards();
        StackEntry reeve = openReeveWaitAndRespondWithYshtola(c);
        JButton ok = awaitButton("OK");

        click(ok);
        settle();

        assertEquals(0, (int) onEdtGet(() -> mw.gameState.stackSize()), "OK on Y'shtola's window "
                + "landed: she resolved and Reeve's trigger left cancelled. The opponent's client is "
                + "parked on this player's pass on her, so if it does not, neither side can move.");
        assertStackPassSent();
        assertFalse(onEdtGet(() -> remote.isAwaitingStackPass(reeve)),
                "Reeve's trigger was cancelled, so the wait for a pass on it is released");
        assertFalse(onEdtGet(this::waitDialogShowing));
    }

    @Test
    void theBoardTakesClicksWhileRespondingToTheOpponentsResponse() throws Exception {
        // Respond hands control to the board: a counter-response is cast from hand or used off the
        // field. So the frame has to take clicks too, not just the Stack window.
        assumeDisplay();
        Cards c = cards();
        openReeveWaitAndRespondWithYshtola(c);

        assertTrue(boardTakesAClick(), "a click on the board was dropped while the wait for Reeve "
                + "is open, so Respond can never be followed by a response");
    }

    @Test
    void theBoardIsBlockedWhileTheOpponentHoldsPriorityOnYourEntry() throws Exception {
        // What the modal dialog used to do, and the block now has to: with Reeve's trigger waiting on
        // their pass, the decision is theirs, and a click here would act out of turn.
        assumeDisplay();
        Cards c = cards();
        openReeveWait(c);

        assertFalse(boardTakesAClick(), "the board is blocked while the opponent holds priority");
        assertTrue(onEdtGet(this::waitDialogShowing), "and the wait says what it is waiting for");
    }

    @Test
    void hoverStillReachesTheCardsWhileTheBoardIsBlocked() throws Exception {
        // A card's zoom is its mouseEntered and mouseExited, so a player waiting on the opponent can
        // still read the board. Probed on a stand-in card of the test's own, laid over the board:
        // the zoom itself loads the card image off the EDT, which is no state a test can wait on.
        assumeDisplay();
        Cards c = cards();
        openReeveWait(c);
        List<Integer> heard = new ArrayList<>();
        Point over = onEdtGet(() -> {
            JLabel card = standInCard();
            card.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { heard.add(e.getID()); }
                @Override public void mouseExited(MouseEvent e)  { heard.add(e.getID()); }
            });
            return SwingUtilities.convertPoint(card, card.getWidth() / 2, card.getHeight() / 2, mw.frame);
        });

        move(over);
        move(new Point(1, 1));   // the title bar: off the board altogether

        assertEquals(List.of(MouseEvent.MOUSE_ENTERED, MouseEvent.MOUSE_EXITED), heard,
                "the pointer crossing the card is heard by it, blocked or not");
    }

    @Test
    void theControlsLookDisabledWhileTheBoardIsBlocked() throws Exception {
        assumeDisplay();
        Cards c = cards();
        openReeveWait(c);
        List<Integer> heard = new ArrayList<>();
        Point over = onEdtGet(() -> {
            JButton next = mw.nextPhaseButton;
            next.setEnabled(true);   // as turn flow might have left it
            next.addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent e) { heard.add(e.getID()); }
            });
            return SwingUtilities.convertPoint(next, next.getWidth() / 2, next.getHeight() / 2, mw.frame);
        });

        move(over);

        HoverOnlyGlassPane pane = onEdtGet(() -> (HoverOnlyGlassPane) mw.frame.getGlassPane());
        List<Rectangle> faded = onEdtGet(() ->
                pane.fadedControls().stream().map(HoverOnlyGlassPane.Faded::bounds).toList());
        Rectangle next = onEdtGet(() -> SwingUtilities.convertRectangle(
                mw.nextPhaseButton.getParent(), mw.nextPhaseButton.getBounds(), pane));
        Rectangle menu = onEdtGet(() -> SwingUtilities.convertRectangle(
                mw.frame.getJMenuBar().getParent(), mw.frame.getJMenuBar().getBounds(), pane));
        assertTrue(faded.contains(next), "the Next button is faded");
        assertTrue(faded.contains(menu), "and so is the menu bar");
        assertTrue(onEdtGet(() -> mw.nextPhaseButton.isEnabled()),
                "by painting over it: what turn flow set is left as it was");
        assertEquals(List.of(), heard, "and it does not light up under the pointer");

        onEdt(() -> {
            remote.onActionReceived(yshtolaCancel(c.yshtola));
            theyAreDone();
        });

        assertFalse(onEdtGet(pane::isVisible), "with this player to answer, nothing is faded");
    }

    @Test
    void theBoardBlocksAgainOnceTheResponseHasResolved() throws Exception {
        // Y'shtola resolves without touching the wait's entry here: a response that does not cancel
        // Reeve returns priority to him, and the wait for the opponent's pass on him resumes.
        assumeDisplay();
        Cards c = cards();
        StackEntry reeve = openReeveWait(c);
        CardData bolt = vanillaSummon("Bolt");
        onEdt(() -> {
            mw.gameState.getIdentity().put(bolt, false);
            mw.gameState.pushStack(new StackEntry(bolt, null, false));
            showTheirEntry();
        });
        assertTrue(boardTakesAClick(), "their response is this player's to answer");

        click(awaitButton("OK"));
        awaitTrue(() -> onEdtGet(() -> mw.gameState.stackSize() == 1), "the response resolved");

        assertTrue(onEdtGet(() -> remote.isAwaitingStackPass(reeve)), "still waiting on Reeve");
        assertFalse(boardTakesAClick(), "and the board is blocked again");
        assertTrue(onEdtGet(this::waitDialogShowing));
    }

    // =========================================================================================
    // Respond, the collapsed bar, the glow on a card using an ability, and casts lent from the
    // Break Zone
    // =========================================================================================

    @Test
    void respondFoldsTheWindowIntoABarAndHandsTheBoardOver() throws Exception {
        // The open window covers the middle of the board, where the cards a response is made with
        // stand. Once Respond is pressed it is a one-line bar, with OK still on it.
        assumeDisplay();
        CardData bolt = vanillaSummon("Bolt");
        onEdt(() -> {
            seat();
            mw.gameState.getIdentity().put(bolt, false);
            mw.gameState.pushStack(new StackEntry(bolt, null, false));
            mw.frame.setVisible(true);
            showTheirEntry();
        });
        JButton respond = awaitButton("Respond");
        Window window = onEdtGet(() -> SwingUtilities.getWindowAncestor(respond));
        int openHeight = onEdtGet(window::getHeight);
        assertFalse(onEdtGet(mw::stackLetsP1Act), "the board waits on Respond");

        click(respond);
        settle();

        assertTrue(onEdtGet(mw::stackLetsP1Act), "Respond hands the board over");
        assertTrue(onEdtGet(window::getHeight) < openHeight / 3,
                "and the window is a bar, " + onEdtGet(window::getHeight) + " high against " + openHeight);
        assertFalse(onEdtGet(() -> buttons(((JWindow) window).getContentPane()).stream()
                .anyMatch(b -> "Respond".equals(b.getText()))), "with Respond gone from it");

        click(awaitButton("OK"));

        awaitTrue(() -> onEdtGet(() -> mw.gameState.stackSize() == 0), "OK on the bar passed");
        assertStackPassSent();
    }

    @Test
    void theWindowShowsHowTheOpponentDividedTheDamage() throws Exception {
        // The split is settled as the ability goes on the Stack, and the player it is aimed at is
        // the one deciding whether to respond.
        assumeDisplay();
        CardData vivi = vanillaSummon("Vivi");
        onEdt(() -> {
            seat();
            for (String name : List.of("Samurai", "Viking"))
                TestCards.placeP1Forward(mw, TestCards.makeForward(name, "Water", 3, 6000));
            mw.gameState.getIdentity().put(vivi, false);
            StackEntry entry = new StackEntry(vivi, null, null, false, 0, false,
                    List.of(TestCards.fwd(true, 0), TestCards.fwd(true, 1)), false, false, 0, 0);
            mw.gameState.pushStack(entry);
            mw.stackDivisions.put(entry, List.of(6000, 1000));
            mw.frame.setVisible(true);
            showTheirEntry();
        });
        Window window = SwingUtilities.getWindowAncestor(awaitButton("Respond"));
        assertEquals(List.of("Divided: Samurai 6000 · Viking 1000"),
                onEdtGet(() -> texts(((JWindow) window).getContentPane())));

        // Viking goes in response, and the window comes back round to the entry.
        onEdt(() -> {
            mw.buildGameContext(true).returnP1ForwardToHand(1);
            mw.showStackWindow();
        });
        Window again = SwingUtilities.getWindowAncestor(awaitButton("Respond"));
        assertEquals(List.of("Divided: Samurai 6000 · Viking no longer a target"),
                onEdtGet(() -> texts(((JWindow) again).getContentPane())));
    }

    @Test
    void theWindowShowsWhatTheOpponentSelectedAndChose() throws Exception {
        // The printed menu alone says neither, and both were settled as the ability went on the Stack.
        assumeDisplay();
        String text = "When Physalis enters the field or attacks, if your opponent has 3 cards or less in their hand, "
                + "select 1 of the 2 following actions. If your opponent has no cards in their hand, select up to 2 of "
                + "the 2 following actions instead. \"Choose 1 Character. Dull it and Freeze it.\" \"Draw 1 card.\"";
        CardData physalis = TestCards.makeTextCard("Physalis", "Ice", "Forward", 5, 9000, null, text);
        onEdt(() -> {
            seat();
            TestCards.placeP1Forward(mw, TestCards.makeForward("Viking", "Water", 3, 6000));
            mw.gameState.getIdentity().put(physalis, false);
            StackEntry entry = new StackEntry(physalis, null, physalis.autoAbilities().get(0), false, 0, false,
                    List.of(TestCards.fwd(true, 0)), false, false, 0, 0);
            mw.gameState.pushStack(entry);
            mw.declaredSelectActions.put(entry, List.of("Choose 1 Character. Dull it and Freeze it."));
            mw.frame.setVisible(true);
            showTheirEntry();
        });
        Window window = SwingUtilities.getWindowAncestor(awaitButton("Respond"));
        List<String> shown = onEdtGet(() -> texts(((JWindow) window).getContentPane()));
        assertEquals(3, shown.size(), shown.toString());
        assertTrue(shown.get(0).startsWith("If your opponent has 3 cards or less"), shown.get(0));
        assertEquals(List.of("Selected: Choose 1 Character. Dull it and Freeze it.", "Target: Viking (yours)"),
                shown.subList(1, 3));
    }

    /** The wrapped text in {@code root}, top to bottom. */
    private static List<String> texts(Container root) {
        List<String> out = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (c instanceof WrappedTextLabel l) out.add(l.text());
            else if (c instanceof Container k) out.addAll(texts(k));
        }
        return out;
    }

    @Test
    void withNothingToRespondWithTheWindowPassesItselfAndTellsTheOpponent() throws Exception {
        assumeDisplay();
        boolean saved = AppSettings.isAutoAdvanceMainPhases();
        AppSettings.setAutoAdvanceMainPhases(true);
        try {
            openBoltWindow(300);

            awaitTrue(() -> onEdtGet(() -> mw.gameState.stackSize() == 0), "the window passed itself");
            assertStackPassSent();
            assertTrue(onEdtGet(mw::gameLogText).contains("Nothing you can respond with"));
        } finally {
            AppSettings.setAutoAdvanceMainPhases(saved);
        }
    }

    @Test
    void onWaitTheWindowStaysUntilAutoIsChosen() throws Exception {
        assumeDisplay();
        boolean saved = AppSettings.isAutoAdvanceMainPhases();
        AppSettings.setAutoAdvanceMainPhases(false);
        try {
            openBoltWindow(50);
            Thread.sleep(500);
            assertEquals(1, onEdtGet(() -> mw.gameState.stackSize()), "Wait asks for the click");
            assertNull(sent.poll());

            AppSettings.setAutoAdvanceMainPhases(true);
            awaitTrue(() -> onEdtGet(() -> mw.gameState.stackSize() == 0), "Auto takes over the open window");
            assertStackPassSent();
        } finally {
            AppSettings.setAutoAdvanceMainPhases(saved);
        }
    }

    @Test
    void respondPressedInTimeStopsTheWindowPassingItself() throws Exception {
        assumeDisplay();
        boolean saved = AppSettings.isAutoAdvanceMainPhases();
        AppSettings.setAutoAdvanceMainPhases(true);
        try {
            openBoltWindow(400);
            onEdt(mw::respondOnStack);
            Thread.sleep(1000);
            assertEquals(1, onEdtGet(() -> mw.gameState.stackSize()), "the player took their priority up");
            assertNull(sent.poll());
        } finally {
            AppSettings.setAutoAdvanceMainPhases(saved);
        }
    }

    /** The opponent's Summon in the Stack window, over an empty board and hand. */
    private void openBoltWindow(int autoPassMs) throws Exception {
        CardData bolt = vanillaSummon("Bolt");
        onEdt(() -> {
            seat();
            mw.stackAutoPassMs = autoPassMs;
            mw.gameState.getIdentity().put(bolt, false);
            mw.gameState.pushStack(new StackEntry(bolt, null, false));
            mw.frame.setVisible(true);
            showTheirEntry();
        });
    }

    @Test
    void theWindowCentresOnTheLineBetweenTheFieldsOpenAndCollapsed() throws Exception {
        // Where the game's other prompts centre. The frame's own middle is off the board's by half
        // the side panel and by the menu bar, which put the open window off to one side.
        assumeDisplay();
        CardData bolt = vanillaSummon("Bolt");
        onEdt(() -> {
            seat();
            mw.frame.setVisible(true);
        });
        // Settled on screen first, as in a game, where the frame has long been up: placed in the event
        // that shows the frame, the window measures a board the OS is still maximizing.
        settle();
        onEdt(() -> {
            mw.gameState.getIdentity().put(bolt, false);
            mw.gameState.pushStack(new StackEntry(bolt, null, false));
            showTheirEntry();
        });
        JButton respond = awaitButton("Respond");
        Window window = onEdtGet(() -> SwingUtilities.getWindowAncestor(respond));
        Point line = onEdtGet(mw::stackBoardCentre);
        assertNotNull(line, "the board is on screen");
        Rectangle frame = onEdtGet(() -> new Rectangle(mw.frame.getLocationOnScreen(), mw.frame.getSize()));
        assertFalse(isCentredOn(frame, line), "the control: the frame's middle is somewhere else");

        assertTrue(onEdtGet(() -> isCentredOn(window.getBounds(), line)),
                "open, on " + line + ": " + onEdtGet(window::getBounds));

        click(respond);
        settle();

        assertTrue(onEdtGet(() -> isCentredOn(window.getBounds(), line)),
                "collapsed, on " + line + ": " + onEdtGet(window::getBounds));
    }

    /** Within a pixel, the rounding of an odd width or height. */
    private static boolean isCentredOn(Rectangle r, Point p) {
        return Math.abs(r.getCenterX() - p.x) <= 1 && Math.abs(r.getCenterY() - p.y) <= 1;
    }

    // Nothing in these abilities draws: neither deck is dealt here, and drawing from an empty one
    // ends the game.

    @Test
    void theCardUsingAnActionAbilityGlowsWhileTheStackHoldsIt() throws Exception {
        CardData caster = forwardWithAbility("Caster", "《Dull》: Caster gains +1000 power until the end of the turn.");
        assertGlowsUntilResolved(caster, new StackEntry(caster, caster.actionAbilities().get(0), false));
    }

    @Test
    void theCardWhoseAutoAbilityIsOnTheStackGlowsToo() throws Exception {
        // A trigger that placing the card does not fire, so the entry pushed here is the only one.
        CardData watcher = forwardWithAuto("Watcher",
                "When Watcher attacks, Watcher gains +1000 power until the end of the turn.");
        assertGlowsUntilResolved(watcher, autoEntry(watcher));
    }

    @Test
    void theEntryUnderWayRunsItsCometAndThoseBeneathItWaitWithAStillRing() throws Exception {
        assumeDisplay();
        CardData caster  = forwardWithAbility("Caster", "《Dull》: Caster gains +1000 power until the end of the turn.");
        CardData watcher = forwardWithAuto("Watcher",
                "When Watcher attacks, Watcher gains +1000 power until the end of the turn.");
        onEdt(() -> {
            seat();
            for (CardData c : List.of(caster, watcher)) {
                mw.gameState.getIdentity().put(c, false);
                mw.placeP2CardInForwardZone(c);
            }
            mw.gameState.pushStack(new StackEntry(caster, caster.actionAbilities().get(0), false));
            mw.gameState.pushStack(autoEntry(watcher));
            mw.frame.setVisible(true);
            showTheirEntry();
        });

        awaitTrue(() -> onEdtGet(() -> mw.abilityGlowActive(watcher) == Boolean.TRUE
                        && mw.abilityGlowActive(caster) == Boolean.FALSE),
                "Watcher's trigger, the Stack window's entry, runs its comet; Caster's ability beneath it waits");

        click(awaitButton("OK"));

        awaitTrue(() -> onEdtGet(() -> mw.abilityGlowActive(watcher) == null
                        && mw.abilityGlowActive(caster) == Boolean.TRUE),
                "with Watcher's resolved, Caster's is the entry under way");
    }

    /** {@code source}'s one auto ability, as the trigger layer puts it on the Stack for the opponent. */
    private static StackEntry autoEntry(CardData source) {
        return new StackEntry(source, null, source.autoAbilities().get(0), false, 0, false, null, false, false, 0, 0);
    }

    /**
     * {@code card}, on the opponent's field, glows while {@code entry} waits in the Stack window for
     * this player's answer, and stops once OK has resolved it.
     */
    private void assertGlowsUntilResolved(CardData card, StackEntry entry) throws Exception {
        assumeDisplay();
        onEdt(() -> {
            seat();
            mw.gameState.getIdentity().put(card, false);
            mw.placeP2CardInForwardZone(card);
            mw.gameState.pushStack(entry);
            mw.frame.setVisible(true);
            showTheirEntry();
        });
        Rectangle bounds = onEdtGet(() -> {
            JLabel slot = mw.findFieldSlotLabel(card, false);
            return SwingUtilities.convertRectangle(slot.getParent(), slot.getBounds(),
                    mw.frame.getRootPane().getLayeredPane());
        });

        awaitTrue(() -> onEdtGet(() -> litGlows().stream().anyMatch(bounds::contains)),
                "a glow circles " + card.name() + "'s card while its ability waits for this player's answer");

        click(awaitButton("OK"));

        awaitTrue(() -> onEdtGet(() -> litGlows().isEmpty()), "and goes once it has resolved");
    }

    // =========================================================================================
    // Target beads: the red bead on each card an entry on the Stack chose
    // =========================================================================================

    private static final String HIT = "When Watcher attacks, choose 1 Forward. Deal it 1000 damage.";

    @Test
    void theSecondOfTwoSameNamedForwardsAloneWearsTheBeadUntilTheEffectStarts() throws Exception {
        assumeDisplay();
        CardData watcher = forwardWithAuto("Watcher", HIT);
        CardData first = plainForward("Viking"), second = plainForward("Viking");
        AtomicBoolean beadedAsItHit = new AtomicBoolean(), hit = new AtomicBoolean();
        onEdt(() -> {
            seatWith(List.of(watcher), List.of(first, second));
            mw.gameLogDocument().addDocumentListener(new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent e) {
                    if (mw.p1ForwardDamage.get(1) == 0 || hit.getAndSet(true)) return;
                    beadedAsItHit.set(mw.targetBeadActive(second) != null);
                }
                @Override public void removeUpdate(DocumentEvent e) {}
                @Override public void changedUpdate(DocumentEvent e) {}
            });
            pushAndShow(autoEntry(watcher, new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)));
        });

        assertEquals(Boolean.TRUE, onEdtGet(() -> mw.targetBeadActive(second)), "the Viking it chose");
        assertNull(onEdtGet(() -> mw.targetBeadActive(first)), "the other Viking is not a target");
        assertNull(onEdtGet(() -> mw.targetBeadActive(watcher)), "nor is the card using the ability");
        awaitTrue(() -> onEdtGet(() -> beadsOver(second) == 1 && litBeads().size() == 1),
                "one bead, on the middle of the chosen Viking's top edge");

        click(awaitButton("OK"));

        awaitTrue(hit::get, "the ability deals its damage");
        assertFalse(beadedAsItHit.get(), "the bead is let go of before the effect runs");
        assertEquals(1000, onEdtGet(() -> mw.p1ForwardDamage.get(1)));
        awaitTrue(() -> onEdtGet(() -> litBeads().isEmpty()), "and fades off the board");
    }

    @Test
    void aBeadStaysWithItsCardWhenTheSlotsMoveAndGoesWhenTheCardLeaves() throws Exception {
        assumeDisplay();
        CardData watcher = forwardWithAuto("Watcher", HIT);
        CardData ahead = plainForward("Ahead"), viking = plainForward("Viking"), behind = plainForward("Behind");
        onEdt(() -> {
            seatWith(List.of(watcher), List.of(ahead, viking, behind));
            pushAndShow(autoEntry(watcher, new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)));
            mw.breakP1Forward(0);
            mw.showStackWindow();
        });
        awaitTrue(() -> onEdtGet(() -> beadsOver(viking) == 1 && litBeads().size() == 1),
                "Viking moved up a slot, and Behind has the one Viking was chosen in");
        assertEquals(Boolean.TRUE, onEdtGet(() -> mw.targetBeadActive(viking)));
        assertNull(onEdtGet(() -> mw.targetBeadActive(behind)));

        onEdt(() -> {
            mw.breakP1Forward(0);
            mw.showStackWindow();
        });
        assertNull(onEdtGet(() -> mw.targetBeadActive(viking)), "Viking has left the field");
        awaitTrue(() -> onEdtGet(() -> litBeads().isEmpty()), "and takes its bead with it");
    }

    @Test
    void theTopEntrysBeadsAreBrightAndThoseBeneathItWaitTheirTurn() throws Exception {
        // A Summon beneath, which has no card on the field to circle: its beads are all that shows.
        assumeDisplay();
        CardData watcher = forwardWithAuto("Watcher", HIT);
        CardData bolt = summon("Bolt", "Choose 1 Forward. Deal it 1000 damage.");
        CardData viking = plainForward("Viking"), samurai = plainForward("Samurai");
        onEdt(() -> {
            seatWith(List.of(watcher), List.of(viking, samurai));
            mw.gameState.getIdentity().put(bolt, false);
            mw.gameState.pushStack(new StackEntry(bolt, null, null, false, 0, false,
                    List.of(new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD)), false, false, 0, 0));
            pushAndShow(autoEntry(watcher, new ForwardTarget(true, 1, ForwardTarget.CardZone.FORWARD)));
        });
        assertEquals(Boolean.TRUE, onEdtGet(() -> mw.targetBeadActive(samurai)), "Watcher's, on top");
        assertEquals(Boolean.FALSE, onEdtGet(() -> mw.targetBeadActive(viking)), "the Summon's waits");

        click(awaitButton("OK"));

        awaitTrue(() -> onEdtGet(() -> mw.targetBeadActive(samurai) == null
                && mw.targetBeadActive(viking) == Boolean.TRUE), "with Watcher's resolved, the Summon's is next");
    }

    @Test
    void aCardBothEntriesChoseIsBrightAndACancelledEntryHasNoBead() throws Exception {
        assumeDisplay();
        CardData watcher = forwardWithAuto("Watcher", HIT);
        CardData viking = plainForward("Viking");
        ForwardTarget onViking = new ForwardTarget(true, 0, ForwardTarget.CardZone.FORWARD);
        onEdt(() -> {
            seatWith(List.of(watcher), List.of(viking));
            mw.gameState.pushStack(autoEntry(watcher, onViking));
            pushAndShow(autoEntry(watcher, onViking));
        });
        assertEquals(Boolean.TRUE, onEdtGet(() -> mw.targetBeadActive(viking)));
        awaitTrue(() -> onEdtGet(() -> litBeads().size() == 1), "one bead for the one card");

        onEdt(() -> {
            mw.gameState.getStack().forEach(mw::cancelStackEntry);
            mw.runWithAbilityFocus(watcher, "", () -> {});   // re-reads the Stack, as resolving the cancel does
        });
        assertNull(onEdtGet(() -> mw.targetBeadActive(viking)), "neither entry will do anything to it");
    }

    @Test
    void aTargetInTheBreakZoneHasNoBead() throws Exception {
        assumeDisplay();
        CardData watcher = forwardWithAuto("Watcher",
                "When Watcher attacks, choose 1 Forward in your Break Zone. Add it to your hand.");
        CardData fallen = plainForward("Fallen"), standing = plainForward("Standing");
        onEdt(() -> {
            seatWith(List.of(watcher), List.of(standing));
            mw.gameState.getIdentity().put(fallen, false);
            mw.gameState.getP2BreakZone().add(fallen);
            pushAndShow(autoEntry(watcher, new ForwardTarget(false, 0, ForwardTarget.CardZone.BREAK_ZONE)));
        });
        awaitButton("OK");
        assertNull(onEdtGet(() -> mw.targetBeadActive(fallen)));
        assertTrue(onEdtGet(() -> litBeads().isEmpty()), "nor does any card on the field");
    }

    /** Seats a match with {@code theirs} on the opponent's field and {@code ours} on this player's, as Forwards. */
    private void seatWith(List<CardData> theirs, List<CardData> ours) {
        seat();
        for (CardData c : theirs) { mw.gameState.getIdentity().put(c, false); mw.placeP2CardInForwardZone(c); }
        for (CardData c : ours)   { mw.gameState.getIdentity().put(c, true);  mw.placeCardInForwardZone(c); }
    }

    /** Opens the Stack window on the opponent's entry on top, as it opens once they have nothing to add above it. */
    private void showTheirEntry() {
        mw.showStackWindow();
        theyAreDone();
    }

    private void theyAreDone() {
        remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.STACK_YIELD, List.of()));
    }

    private void pushAndShow(StackEntry entry) {
        mw.gameState.pushStack(entry);
        mw.frame.setVisible(true);
        showTheirEntry();
    }

    /** {@link #autoEntry(CardData)}, having chosen {@code target} as it went on the Stack. */
    private static StackEntry autoEntry(CardData source, ForwardTarget target) {
        return new StackEntry(source, null, source.autoAbilities().get(0), false, 0, false, List.of(target),
                false, false, 0, 0);
    }

    /** A Forward with no ability, and the multi-card mark, so one player may have two of it on the field. */
    private static CardData plainForward(String name) {
        return new CardData(null, name, "Fire", 2, 5000, "Forward", false, 0, false, true,
                Set.of(), 0, List.of(), "", List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, "");
    }

    private List<Rectangle> litBeads() {
        List<Rectangle> out = new ArrayList<>();
        for (Component c : mw.frame.getRootPane().getLayeredPane().getComponents())
            if (c instanceof TargetBead b && !b.getBounds().isEmpty()) out.add(b.getBounds());
        return out;
    }

    /** How many beads sit within {@code card}'s slot on this player's field, across its middle and in its top half. */
    private long beadsOver(CardData card) {
        JLabel slot = mw.findFieldSlotLabel(card, true);
        Rectangle in = SwingUtilities.convertRectangle(slot.getParent(), slot.getBounds(),
                mw.frame.getRootPane().getLayeredPane());
        return litBeads().stream().filter(b -> Math.abs(b.getCenterX() - in.getCenterX()) <= in.width / 8.0
                && b.getCenterY() >= in.y && b.getCenterY() < in.getCenterY()).count();
    }

    @Test
    void aSummonLentOutOfTheBreakZoneWaitsForRespondAndSaysSo() throws Exception {
        assumeDisplay();
        CardData bolt  = vanillaSummon("Bolt");
        CardData shiva = vanillaSummon("Shiva");
        onEdt(() -> {
            seat();
            mw.gameState.getIdentity().put(bolt, false);
            mw.gameState.getIdentity().put(shiva, true);
            mw.gameState.getP1BreakZone().add(shiva);
            mw.registerBorrowedPlayable(true, shiva,
                    new PlayableEntry(PlayableEntry.SourceZone.BREAK_ZONE, 0, false, false, false, false));
            mw.gameState.pushStack(new StackEntry(bolt, null, false));
            mw.frame.setVisible(true);
            showTheirEntry();
        });
        JButton respond = awaitButton("Respond");
        assertFalse(onEdtGet(() -> mw.bzCastOffered(shiva)), "the Break Zone does not offer it yet");
        assertEquals("Press Respond first", onEdtGet(() -> mw.borrowedCastBlockReason(shiva)),
                "and Playable Cards says what opens it");

        click(respond);
        settle();

        assertTrue(onEdtGet(() -> mw.bzCastOffered(shiva)), "Respond opens it");
        assertNull(onEdtGet(() -> mw.borrowedCastBlockReason(shiva)));
    }

    /** Where every glow on the board is drawn, leaving out those with nothing to circle. */
    private List<Rectangle> litGlows() {
        List<Rectangle> out = new ArrayList<>();
        for (Component c : mw.frame.getRootPane().getLayeredPane().getComponents())
            if (c instanceof ResolvingGlow g && !g.getBounds().isEmpty()) out.add(g.getBounds());
        return out;
    }

    /** A Forward whose one action ability is {@code text}. */
    private static CardData forwardWithAbility(String name, String text) {
        return new CardData(null, name, "Fire", 2, 5000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), "", List.of(),
                CardData.parseActionAbilities(text), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    /** A Forward whose one auto ability is {@code text}. */
    private static CardData forwardWithAuto(String name, String text) {
        return new CardData(null, name, "Fire", 2, 5000, "Forward", false, 0, false, false,
                Set.of(), 0, List.of(), "", List.of(),
                List.of(), CardData.parseAutoAbilities(text), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    // =========================================================================================
    // Whoever put an entry on the Stack may add to it before the other player answers
    // =========================================================================================

    @Test
    void thisPlayersOwnEntryOpensTheWindowBeforeTheOpponentHasIt() throws Exception {
        assumeDisplay();
        boolean saved = AppSettings.isAutoAdvanceMainPhases();
        AppSettings.setAutoAdvanceMainPhases(false);
        CardData bolt = vanillaSummon("Bolt");
        try {
            onEdt(() -> {
                seat();
                mw.gameState.getIdentity().put(bolt, true);
                mw.gameState.pushStack(new StackEntry(bolt, null, true));
                mw.frame.setVisible(true);
                mw.showStackWindow();
            });
            awaitButton("Add");
            assertFalse(onEdtGet(this::waitDialogShowing), "nobody is waited for yet");
            assertTrue(boardTakesAClick());

            click(awaitButton("Pass"));
            awaitTrue(() -> onEdtGet(this::waitDialogShowing), "then the opponent's pass is");
            assertFalse(boardTakesAClick(), "with the board blocked");

            onEdt(() -> remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.STACK_PASS, List.of())));
            awaitTrue(() -> onEdtGet(() -> mw.gameState.getStack().isEmpty() && !waitDialogShowing()), "and it resolves");
            assertTrue(boardTakesAClick());
        } finally {
            AppSettings.setAutoAdvanceMainPhases(saved);
        }
    }

    /**
     * Paying for a Priming sets an ability off, and the printing is then chosen in a modal dialog, with the opponent not
     * yet told of the Priming. What was set off waits for that, and so does the window for a card that lands meanwhile.
     */
    @Test
    void whatAPrimingsPaymentSetsOffWaitsForTheChoiceOfPrinting() throws Exception {
        assumeDisplay();
        CardData lander = built("Lander", "Forward", "When Lander enters the field, draw 1 card.", null);
        onEdt(() -> {
            seat();
            CardData primer  = built("Primer", "Forward", "Priming \"Ifrit\" -- 《Fire》", null);
            CardData mourner = built("Mourner", "Forward",
                    "When a Backup you control is put from the field into the Break Zone, draw 1 card.", null);
            CardData payment = built("Payment", "Backup", "", null);
            CardData one = built("Ifrit", "Forward", "", "one"), other = built("Ifrit", "Forward", "", "other");
            for (CardData c : List.of(primer, mourner, payment, one, other, lander)) mw.gameState.getIdentity().put(c, true);
            mw.placeCardInForwardZone(primer);
            mw.placeCardInForwardZone(mourner);
            mw.placeCardInFirstBackupSlot(payment);
            mw.gameState.getP1MainDeck().addAll(List.of(one, other));
            mw.frame.setVisible(true);
            SwingUtilities.invokeLater(() -> mw.priming.executePriming(primer, 0, List.of(), List.of(), Map.of(0, "Fire")));
        });
        JDialog[] choice = {null};
        awaitTrue(() -> onEdtGet(() -> {
            for (Window w : mw.frame.getOwnedWindows())
                if (w instanceof JDialog d && d.isShowing() && d.getTitle().startsWith("Choose version")) choice[0] = d;
            return choice[0] != null;
        }), "the player chooses a printing");
        assertTrue(onEdtGet(() -> mw.gameState.getStack().isEmpty()));
        onEdt(() -> mw.autoAbilityTriggers.aheadOfPayment(
                () -> mw.autoAbilityTriggers.triggerAutoAbilitiesForEntersField(lander, true, false)));
        settle();
        assertEquals(1, (int) onEdtGet(() -> mw.gameState.stackSize()));
        assertFalse(onEdtGet(this::waitDialogShowing));
        assertTrue(sent.isEmpty(), "nothing is said before the Priming is");

        click(onEdtGet(() -> firstPicture(choice[0].getContentPane())));
        GameAction first = sent.poll(5, TimeUnit.SECONDS), then = sent.poll(5, TimeUnit.SECONDS);
        assertEquals(ActionType.PRIME, first.type());
        assertEquals(ChoiceKind.STACK_YIELD.name(), then.payload().optString("kind"));
        assertEquals(List.of("Lander", "Mourner"),
                onEdtGet(() -> mw.gameState.getStack().stream().map(e -> e.source().name()).toList()));
        awaitTrue(() -> onEdtGet(this::waitDialogShowing), "and only then is the opponent waited for");
        onEdt(() -> remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.STACK_PASS, List.of())));
        then = sent.poll(5, TimeUnit.SECONDS);
        assertEquals(ChoiceKind.STACK_YIELD.name(), then.payload().optString("kind"), "then about Lander's");
        awaitTrue(() -> onEdtGet(this::waitDialogShowing), "which waits in its turn");
        onEdt(() -> remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.STACK_PASS, List.of())));
        awaitTrue(() -> onEdtGet(() -> mw.gameState.getStack().isEmpty() && !waitDialogShowing()), "and it resolves");
    }

    private static CardData built(String name, String type, String text, String imageUrl) {
        return MainWindow.buildCardData(new DeckCardDetail(imageUrl, name, "Fire", 3, type.equals("Forward") ? 7000 : 0, type,
                false, 0, false, text, false, "", "", null));
    }

    /** The first card shown in {@code root}: a label that takes a press. */
    private static JLabel firstPicture(Container root) {
        for (Component c : root.getComponents()) {
            if (c instanceof JLabel l && l.getMouseListeners().length > 0) return l;
            if (c instanceof Container k && firstPicture(k) instanceof JLabel found) return found;
        }
        return null;
    }

    @Test
    void theBoardIsBlockedWhileTheOpponentTakesTimeOverTheirOwnEntry() throws Exception {
        assumeDisplay();
        CardData bolt = vanillaSummon("Bolt");
        onEdt(() -> {
            seat();
            mw.gameState.getIdentity().put(bolt, false);
            mw.gameState.pushStack(new StackEntry(bolt, null, false));
            mw.frame.setVisible(true);
            mw.showStackWindow();
            assertFalse(waitDialogShowing(), "most are done at once, and it would only flash");
        });
        awaitTrue(() -> onEdtGet(this::waitDialogShowing), "the player is told what they wait for");
        assertFalse(boardTakesAClick());

        onEdt(this::theyAreDone);
        awaitButton("Respond");
        assertFalse(onEdtGet(this::waitDialogShowing));
        assertTrue(boardTakesAClick(), "now it is this player's to answer");
    }

    @Test
    void aLostConnectionFreesTheBoardFromThatWait() throws Exception {
        assumeDisplay();
        CardData bolt = vanillaSummon("Bolt");
        onEdt(() -> {
            seat();
            mw.gameState.getIdentity().put(bolt, false);
            mw.gameState.pushStack(new StackEntry(bolt, null, false));
            mw.frame.setVisible(true);
            mw.showStackWindow();
        });
        awaitTrue(() -> onEdtGet(this::waitDialogShowing), "the player waits");

        onEdt(() -> mw.onOpponentDisconnected("the connection dropped"));
        assertFalse(onEdtGet(this::waitDialogShowing));
        assertTrue(boardTakesAClick());
    }

    // =========================================================================================
    // Stack bookkeeping, both seats, with no modal wait
    //
    // Controls for the tests above: if these pass, the two clients agree on the sequence and the
    // only thing in the way is the window that should have taken the click.
    // =========================================================================================

    @Test
    void reevesControllerPassingOnYshtolaCancelsReeveAndReleasesTheWait() throws Exception {
        assumeDisplay();
        Cards c = cards();
        StackEntry reeve = openReeveWaitAndRespondWithYshtola(c);

        onEdt(() -> {
            assertEquals(2, mw.gameState.stackSize(),
                    () -> "her ability went on the Stack above Reeve's\n" + mw.gameLogText());
            assertSame(c.yshtola, mw.gameState.peekStack().source());

            mw.passStackPriority();

            assertTrue(mw.gameState.getP2BreakZone().contains(c.yshtola), () -> "her cost put her there;"
                    + " still on P2's field = " + mw.p2ForwardCards.contains(c.yshtola)
                    + ", in P1's Break Zone = " + mw.gameState.getP1BreakZone().contains(c.yshtola)
                    + "\n" + mw.gameLogText());
        });

        awaitTrue(() -> onEdtGet(() -> mw.gameState.stackSize()) == 0, "Y'shtola resolved and Reeve's trigger left cancelled");
        assertFalse(onEdtGet(() -> remote.isAwaitingStackPass(reeve)));
        assertStackPassSent();
    }

    @Test
    void yshtolasControllerResolvesOnThePassAndNeverWaitsOnReeve() throws Exception {
        // The other seat: Reeve is the opponent's, Y'shtola's ability is this player's own.
        Cards c = cards();
        onEdt(() -> {
            seat();
            mw.gameState.getIdentity().put(c.reeve, false);
            StackEntry reeve = reeveTrigger(c.reeve, false);
            mw.gameState.pushStack(reeve);
            mw.gameState.getIdentity().put(c.yshtola, true);
            ActionAbility cancel = c.yshtola.actionAbilities().get(cancelAbilityIndex(c.yshtola, true));
            StackEntry mine = new StackEntry(c.yshtola, cancel, true);
            mw.gameState.pushStack(mine);
            remote.onActionReceived(RemoteOpponent.choiceAction(ChoiceKind.STACK_PASS, List.of()));

            mw.resolveOnOpponentsPass(remote, mine);

            assertEquals(0, mw.gameState.stackSize());
            assertFalse(remote.isAwaitingStackPass(reeve), "a cancelled entry is waited on by nobody");
        });
    }

    // ── Scenario ─────────────────────────────────────────────────────────

    private record Cards(CardData reeve, CardData yshtola) {}

    private static Cards cards() throws Exception {
        CardData reeve   = CardCorpus.bySerial("16-104R");
        CardData yshtola = CardCorpus.bySerial("5-068L");
        Assumptions.assumeTrue(reeve != null && yshtola != null, "needs shufflingway.db");
        return new Cards(reeve, yshtola);
    }

    private void seat() {
        mw = new MainWindow();
        mw.stackAutoPassMs = 60_000;   // the empty hand has no response: the clicks here come first
        remote = new RemoteOpponent(mw, host, new MatchSetup(1, List.of("h1"), "Deck", "Host", 7L, true, true));
        mw.opponent = remote;
    }

    /** Reeve's enters-the-field auto-ability, as the trigger layer puts it on the Stack. */
    private static StackEntry reeveTrigger(CardData reeve, boolean isP1) {
        AutoAbility etf = reeve.autoAbilities().stream()
                .filter(a -> a.trigger().contains("enter")).findFirst().orElseThrow();
        return new StackEntry(reeve, null, etf, isP1, 0, false, null, false, false, 0, 0);
    }

    private int cancelAbilityIndex(CardData yshtola, boolean ownerIsP1) {
        List<ActionAbility> catalogue = mw.autoAbilityTriggers.abilityCatalogue(yshtola, ownerIsP1);
        for (int i = 0; i < catalogue.size(); i++)
            if (catalogue.get(i).effectText().contains("Cancel its effect")) return i;
        throw new AssertionError("Y'shtola's cancel is not in her ability catalogue: " + catalogue);
    }

    /** The opponent's activation of Y'shtola's cancel, off their first Forward slot, as they send it. */
    private GameAction yshtolaCancel(CardData yshtola) {
        int idx = cancelAbilityIndex(yshtola, false);
        ActionAbility ability = mw.autoAbilityTriggers.abilityCatalogue(yshtola, false).get(idx);
        // Her own slot is both where the ability comes from and what its Break Zone cost puts
        // there; the sender's client settles that before committing, as autoResolveBzTargets does.
        ForwardTarget self = new ForwardTarget(true, mw.p2ForwardCards.indexOf(yshtola),
                ForwardTarget.CardZone.FORWARD);
        return RemoteOpponent.activateAbilityAction(yshtola, AbilitySource.onField(self), idx, ability,
                new AbilityPayment(List.of(), List.of(), List.of(self), 0, -1, Map.of()));
    }

    /**
     * Shows the board with the opponent's Y'shtola on their field and this player's Reeve trigger on
     * the Stack, and starts the wait for the opponent's pass on it.
     */
    private StackEntry openReeveWait(Cards c) throws Exception {
        StackEntry[] reeve = new StackEntry[1];
        onEdt(() -> {
            seat();
            mw.gameState.getIdentity().put(c.yshtola, false);
            mw.placeP2CardInForwardZone(c.yshtola);   // first, for the reason given above
            mw.gameState.getIdentity().put(c.reeve, true);
            reeve[0] = reeveTrigger(c.reeve, true);
            mw.gameState.pushStack(reeve[0]);
            mw.desyncReported = true;   // a desync dialog would be one more window over the board
            mw.frame.setVisible(true);
        });
        // Parks the EDT in the wait's loop; everything after this runs inside it.
        SwingUtilities.invokeLater(() -> mw.resolveOnOpponentsPass(remote, reeve[0]));
        awaitTrue(() -> onEdtGet(this::waitDialogShowing), "the wait for a pass on Reeve is up",
                () -> onEdtGet(mw::gameLogText));
        return reeve[0];
    }

    /**
     * {@link #openReeveWait}, then delivers the opponent's Y'shtola response inside the wait, exactly
     * as the socket reader would.
     */
    private StackEntry openReeveWaitAndRespondWithYshtola(Cards c) throws Exception {
        StackEntry reeve = openReeveWait(c);

        onEdt(() -> {
            remote.onActionReceived(yshtolaCancel(c.yshtola));
            theyAreDone();
        });

        assertEquals(2, (int) onEdtGet(() -> mw.gameState.stackSize()),
                "Y'shtola's response went on the Stack above Reeve's trigger");
        assertSame(c.yshtola, onEdtGet(() -> mw.gameState.peekStack().source()));
        assertTrue(onEdtGet(() -> remote.isAwaitingStackPass(reeve)), "and the wait for Reeve holds under it");
        assertFalse(onEdtGet(this::waitDialogShowing), "though it stands aside while this player answers");
        return reeve;
    }

    /** A label laid over the board above everything else, listening to the mouse as a card slot does. */
    private JLabel standInCard() {
        JLabel card = new JLabel("card");
        card.setBounds(300, 300, 60, 80);
        mw.frame.getLayeredPane().add(card, JLayeredPane.PALETTE_LAYER);
        return card;
    }

    /** A Summon with no text: it resolves to nothing, which is all a placeholder response needs. */
    private static CardData vanillaSummon(String name) { return summon(name, ""); }

    private static CardData summon(String name, String text) {
        return new CardData(null, name, "Fire", 2, 0, "Summon", false, 0, false, false,
                Set.of(), 0, List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(),
                false, false, null, false, false, false, false, false, 1,
                null, null, null, text);
    }

    /**
     * Whether a press on the board's Next button gets to it. Posted to the frame at the button's
     * position, which is where the OS delivers one, so it reaches whatever is on top there. The
     * button is disabled meanwhile — a disabled component still hears the mouse, as its tooltip
     * does, but cannot advance the phase — and only pressed, never released.
     */
    private boolean boardTakesAClick() throws Exception {
        AtomicBoolean reached = new AtomicBoolean();
        MouseAdapter probe = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { reached.set(true); }
        };
        boolean[] wasEnabled = new boolean[1];
        Point at = onEdtGet(() -> {
            JButton next = mw.nextPhaseButton;
            wasEnabled[0] = next.isEnabled();
            next.setEnabled(false);
            next.addMouseListener(probe);
            return SwingUtilities.convertPoint(next, next.getWidth() / 2, next.getHeight() / 2, mw.frame);
        });
        try {
            Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(new MouseEvent(mw.frame,
                    MouseEvent.MOUSE_PRESSED, System.currentTimeMillis(), InputEvent.BUTTON1_DOWN_MASK,
                    at.x, at.y, 1, false, MouseEvent.BUTTON1));
            settle();
            return reached.get();
        } finally {
            onEdt(() -> {
                mw.nextPhaseButton.removeMouseListener(probe);
                mw.nextPhaseButton.setEnabled(wasEnabled[0]);
            });
        }
    }

    // ── Windows and clicks ───────────────────────────────────────────────

    private static void assumeDisplay() {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless(), "needs a display");
    }

    private boolean waitDialogShowing() {
        for (Window w : mw.frame.getOwnedWindows())
            if (w instanceof JDialog d && d.isShowing() && "Waiting for opponent".equals(d.getTitle()))
                return true;
        return false;
    }

    /** The button labelled {@code text} on the showing Stack window, once it is up. */
    private JButton awaitButton(String text) throws Exception {
        JButton[] found = new JButton[1];
        awaitTrue(() -> onEdtGet(() -> {
            for (Window w : mw.frame.getOwnedWindows())
                if (w instanceof JWindow jw && jw.isShowing())
                    for (JButton b : buttons(jw.getContentPane()))
                        if (text.equals(b.getText())) { found[0] = b; return true; }
            return false;
        }), "the Stack window with its " + text + " button is up");
        return found[0];
    }

    private static List<JButton> buttons(Container root) {
        List<JButton> out = new ArrayList<>();
        for (Component c : root.getComponents()) {
            if (c instanceof JButton b) out.add(b);
            if (c instanceof Container k) out.addAll(buttons(k));
        }
        return out;
    }

    /**
     * A left click on {@code target}, posted to the system event queue the way the OS delivers one,
     * so a modal dialog's event filter sees it before the component does.
     */
    private static void click(Component target) {
        EventQueue q = Toolkit.getDefaultToolkit().getSystemEventQueue();
        int x = target.getWidth() / 2, y = target.getHeight() / 2;
        long now = System.currentTimeMillis();
        q.postEvent(new MouseEvent(target, MouseEvent.MOUSE_PRESSED, now,
                InputEvent.BUTTON1_DOWN_MASK, x, y, 1, false, MouseEvent.BUTTON1));
        q.postEvent(new MouseEvent(target, MouseEvent.MOUSE_RELEASED, now,
                0, x, y, 1, false, MouseEvent.BUTTON1));
        q.postEvent(new MouseEvent(target, MouseEvent.MOUSE_CLICKED, now,
                0, x, y, 1, false, MouseEvent.BUTTON1));
    }

    /** The pointer moving to {@code at} in the frame, posted where the OS delivers it. */
    private void move(Point at) throws Exception {
        Component frame = onEdtGet(() -> mw.frame);
        Toolkit.getDefaultToolkit().getSystemEventQueue().postEvent(new MouseEvent(frame,
                MouseEvent.MOUSE_MOVED, System.currentTimeMillis(), 0, at.x, at.y, 0, false,
                MouseEvent.NOBUTTON));
        settle();
    }

    /** Lets the posted events and anything they queued run. */
    private static void settle() throws Exception {
        for (int i = 0; i < 5; i++) {
            SwingUtilities.invokeAndWait(() -> {});
            Thread.sleep(50);
        }
    }

    private void assertStackPassSent() throws InterruptedException {
        GameAction action;
        do {
            action = sent.poll(5, TimeUnit.SECONDS);
            assertNotNull(action, "no pass went out - the opponent's client would still be waiting");
            // Reeve is this player's own in some of these, and was offered first.
        } while (ChoiceKind.STACK_YIELD.name().equals(action.payload().optString("kind")));
        assertEquals(ActionType.CHOICE, action.type());
        assertEquals(ChoiceKind.STACK_PASS.name(), action.payload().getString("kind"));
    }

    // ── EDT plumbing ─────────────────────────────────────────────────────

    private interface EdtBody { void run() throws Exception; }
    private interface EdtValue<T> { T get() throws Exception; }

    private static void onEdt(EdtBody body) throws Exception {
        Exception[] thrown = new Exception[1];
        Error[] error = new Error[1];
        SwingUtilities.invokeAndWait(() -> {
            try { body.run(); } catch (Exception e) { thrown[0] = e; } catch (Error e) { error[0] = e; }
        });
        if (error[0]  != null) throw error[0];
        if (thrown[0] != null) throw thrown[0];
    }

    private static <T> T onEdtGet(EdtValue<T> value) throws Exception {
        List<T> out = new ArrayList<>(1);
        onEdt(() -> out.add(value.get()));
        return out.get(0);
    }

    private interface Check { boolean ok() throws Exception; }

    private static void awaitTrue(Check check, String what) throws Exception {
        awaitTrue(check, what, () -> "");
    }

    /** {@code detail} is read only on a timeout, and appended to the failure. */
    private static void awaitTrue(Check check, String what, EdtValue<String> detail) throws Exception {
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline) {
            if (check.ok()) return;
            Thread.sleep(25);
        }
        fail("timed out waiting until " + what + "\n" + detail.get());
    }
}
