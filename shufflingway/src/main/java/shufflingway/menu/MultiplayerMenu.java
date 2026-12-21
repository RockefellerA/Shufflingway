package shufflingway.menu;

import org.json.JSONObject;
import shufflingway.net.ActionType;
import shufflingway.net.ConnectionListener;
import shufflingway.net.GameAction;
import shufflingway.net.GameConnection;
import shufflingway.net.LocalLobbyDialog;
import shufflingway.net.MatchSetup;
import shufflingway.net.RemoteLobbyDialog;

import javax.swing.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Multiplayer menu — Local… hosts or joins a game over a direct TCP connection
 * ({@link LocalLobbyDialog}); hosts on the same network are discovered automatically (see
 * {@link shufflingway.net.LanDiscovery}). Remote… plays through the relay server instead
 * ({@link RemoteLobbyDialog}).
 * Once the lobby has agreed on decks, shuffle seed and first player, the active
 * {@link GameConnection} is stored and the resulting {@link MatchSetup} is handed to the
 * main window, which starts the game from it.
 */
public class MultiplayerMenu extends JMenu {

    private GameConnection activeConnection;
    private final JFrame owner;
    private final Consumer<String> onDisconnected;
    private BiConsumer<Boolean, String> onInterrupted;
    private Runnable onResumed;
    private final JMenuItem localItem  = new JMenuItem("Local…");
    private final JMenuItem remoteItem = new JMenuItem("Remote…");
    private final JMenuItem disconnectItem;

    /**
     * @param onConnected    receives the agreed match parameters; the main window starts the
     *                       networked game from them
     * @param onDisconnected receives why the connection ended. It carries a reason rather than
     *                       being a bare signal because the main window has to say what happened
     *                       and, more importantly, release anything still waiting on the peer
     */
    public MultiplayerMenu(JFrame owner, Consumer<MatchSetup> onConnected,
                           Consumer<String> onDisconnected, Consumer<GameAction> onActionReceived) {
        super("Multiplayer");
        this.owner          = owner;
        this.onDisconnected = onDisconnected;

        disconnectItem = new JMenuItem("Disconnect");
        refreshItems();

        // Hosting or joining is chosen by tab inside each dialog.
        localItem.addActionListener(e -> {
            LocalLobbyDialog dlg = new LocalLobbyDialog(owner);
            dlg.setVisible(true);
            if (dlg.getConnection() != null && dlg.getSetup() != null)
                activate(dlg.getConnection(), dlg.getSetup(), owner,
                        onConnected, onDisconnected, onActionReceived);
        });
        add(localItem);

        disconnectItem.addActionListener(e -> disconnect());

        remoteItem.addActionListener(e -> {
            RemoteLobbyDialog dlg = new RemoteLobbyDialog(owner);
            dlg.setVisible(true);
            if (dlg.getConnection() != null && dlg.getSetup() != null)
                activate(dlg.getConnection(), dlg.getSetup(), owner,
                        onConnected, onDisconnected, onActionReceived);
        });
        add(remoteItem);

        addSeparator();
        add(disconnectItem);
    }

    /**
     * Where to say, on the EDT, that a connection which rejoins has dropped and is waiting to be
     * whole again, and that it is ({@link ConnectionListener#onInterrupted},
     * {@link ConnectionListener#onResumed}). The game goes on meanwhile: what it sends is kept.
     *
     * @param onInterrupted given whether this side's own link failed, and what failed
     */
    public void setInterruptionHandlers(BiConsumer<Boolean, String> onInterrupted, Runnable onResumed) {
        this.onInterrupted = onInterrupted;
        this.onResumed = onResumed;
    }

    private void activate(GameConnection conn, MatchSetup setup, JFrame owner,
                          Consumer<MatchSetup> onConnected, Consumer<String> onDisconnected,
                          Consumer<GameAction> onActionReceived) {
        if (activeConnection != null) activeConnection.close();
        activeConnection = conn;
        inPlay = conn;
        addExitHook();
        refreshItems();

        conn.addListener(new ConnectionListener() {
            @Override
            public void onActionReceived(GameAction action) {
                SwingUtilities.invokeLater(() -> onActionReceived.accept(action));
            }
            @Override
            public void onDisconnected(String reason) {
                if (inPlay == conn) inPlay = null;
                SwingUtilities.invokeLater(() -> {
                    activeConnection = null;
                    refreshItems();
                    if (onDisconnected != null) onDisconnected.accept(reason);
                    JOptionPane.showMessageDialog(owner,
                        "The connection to your opponent was lost: " + reason,
                        "Disconnected", JOptionPane.WARNING_MESSAGE);
                });
            }
            @Override
            public void onInterrupted(boolean ourEnd, String reason) {
                SwingUtilities.invokeLater(() -> {
                    if (onInterrupted != null) onInterrupted.accept(ourEnd, reason);
                });
            }
            @Override
            public void onResumed() {
                SwingUtilities.invokeLater(() -> {
                    if (onResumed != null) onResumed.run();
                });
            }
        });

        // Hand the setup over before starting the reader: onConnected only queues the game
        // start on the EDT, and queuing it first guarantees it runs ahead of any inbound action.
        // Started the other way round, a fast peer's first message could be processed against a
        // game that had not been built yet.
        onConnected.accept(setup);
        conn.start();
    }

    /**
     * Multiplayer → Disconnect: tells the opponent, closes the connection — which ends the lobby
     * for both players, host or not — and says so. Does nothing to the connection when none is open.
     * A connection that is apart, rejoining, carries the goodbye on one last try at the far side,
     * which goes on in the background ({@link GameConnection#leave}).
     */
    public void disconnect() {
        if (activeConnection != null) {
            leave(activeConnection);
            activeConnection = null;
        }
        refreshItems();
        if (onDisconnected != null) onDisconnected.accept("you left the game");
        JOptionPane.showMessageDialog(owner, "Disconnected.", "Multiplayer",
                JOptionPane.INFORMATION_MESSAGE);
    }

    /**
     * While connected only Disconnect is live: hosting or joining another game would drop this
     * one without a word to the opponent. A new game with the same opponent is File → New Game.
     */
    private void refreshItems() {
        boolean connected = activeConnection != null;
        localItem.setEnabled(!connected);
        remoteItem.setEnabled(!connected);
        disconnectItem.setEnabled(connected);
    }

    /** Returns the active connection, or {@code null} if not connected. */
    public GameConnection getActiveConnection() { return activeConnection; }

    // ---------------------------------------------------------------------------------------------
    // Saying goodbye
    // ---------------------------------------------------------------------------------------------

    /**
     * The connection of the game under way, for the hook that says goodbye on it when the app
     * quits; and a goodbye said while apart that is still being delivered, for the hook to wait
     * on. JVM-wide, as the hook is.
     */
    private static volatile GameConnection inPlay;
    private static volatile Thread farewell;
    private static final AtomicBoolean exitHookAdded = new AtomicBoolean();

    static GameAction goodbye() {
        return GameAction.of(ActionType.DISCONNECT, new JSONObject().put("reason", "Player left"));
    }

    private static void leave(GameConnection conn) {
        if (inPlay == conn) inPlay = null;
        Thread t = conn.leave(goodbye());
        if (t != null) farewell = t;
    }

    /**
     * Quitting the app mid-game (File → Exit, closing the window) says goodbye on the connection,
     * as Disconnect does, so that the opponent is told at once rather than left to wait out the
     * rejoin window. Quitting while apart waits for the goodbye to be delivered, for at most
     * {@link GameConnection#FAREWELL_MS} and a second.
     */
    private static void addExitHook() {
        if (!exitHookAdded.compareAndSet(false, true)) return;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            GameConnection conn = inPlay;
            if (conn != null) leave(conn);
            Thread t = farewell;
            if (t == null) return;
            try {
                t.join(GameConnection.FAREWELL_MS + 1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "MultiplayerMenu-goodbye"));
    }
}
