package shufflingway.net;

import scraper.AppPaths;
import scraper.CardDatabase;
import shufflingway.AppSettings;
import shufflingway.DeckFormat;
import shufflingway.UpdateChecker;
import shufflingway.audio.Sound;
import shufflingway.audio.SoundEffects;
import shufflingway.dialog.DeckChooserPanel;
import shufflingway.ThemeColors;

import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.ItemEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.SQLException;
import java.util.List;

/**
 * Modal dialog for remote play through the relay server ({@code shufflingway.server.RelayServer}).
 * Nobody hosts: after connecting, the player sees every game on the server in one list
 * ({@link LobbyTable}) and joins a lobby with a seat open — entering its password first if it has
 * one — or creates their own with the button under the list ({@link CreateLobbyDialog}). A player
 * in a lobby can leave it for the list again without closing the dialog. The server starts the
 * match once both players in a lobby have confirmed a deck, so there is no Start button. See
 * {@link RemoteLobbyExchange} for the wire.
 *
 * <p>An older server lists only the lobbies with a seat open, and only to a player in none, and
 * has no message for leaving a lobby: there Leave Lobby hangs up and connects again.
 *
 * <p>On success it exposes a live {@link GameConnection} via {@link #getConnection()} and the agreed
 * {@link MatchSetup} via {@link #getSetup()}; cancelling or failing returns {@code null} from both.
 */
public class RemoteLobbyDialog extends JDialog {

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    /** How often the lobby list is refreshed. */
    private static final int POLL_MS = 4_000;

    private volatile GameConnection connection;
    private volatile MatchSetup     setup;

    /** The official relay, on the Server list whichever server was used last. */
    private static final ServerChoice OFFICIAL_SERVER =
            new ServerChoice(AppSettings.DEFAULT_REMOTE_SERVER, LocalHostPanel.DEFAULT_PORT, true);

    /** Editable: lists the official relay and the last server used, and takes any other address typed. */
    private final JComboBox<ServerChoice> serverBox;
    private final JTextField portField;
    private final JButton    connectBtn;

    private final LobbyTable lobbyTable;
    private final CreateLobbyDialog createForm;
    private final JButton createBtn;
    private final JButton leaveBtn;

    private final DeckChooserPanel deckChooser;
    private final JLabel statusLabel;
    private final JLabel banlistLabel;
    private final JLabel debugLabel;
    private final JButton confirmBtn;
    private final Timer pollTimer;

    // Lobby state; EDT only.
    /** The server accepted this client's HELLO. */
    private boolean welcomed;
    /** The server offers the lobby browser: lists to a player in a lobby, and LOBBY_LEAVE. */
    private boolean serverBrowses;
    /** A create, join or leave is in flight; the lobby buttons stay off until the answer. */
    private boolean awaitingReply;
    private String  pendingLobbyName;
    /** Whether the create or join in flight is a create. */
    private boolean pendingCreate;
    private String  lobbyName;
    /** Whether this client created the lobby it is in — the one a joiner is chimed in to. */
    private boolean createdLobby;
    /** Who sits opposite in the lobby, as the server last said; {@code null} for no one (or an old server). */
    private String  opponentName;
    private boolean settingsSeen;
    /** The server's banlist reset count as last seen; sent with the deck. */
    private int     lastResets;
    private int     confirmedDeckId = -1;
    /** Leave Lobby on an older server: the connection is closing so that it can be opened again. */
    private volatile boolean reconnecting;

    public RemoteLobbyDialog(Frame owner) {
        super(owner, "Remote Multiplayer", true);
        setResizable(false);
        setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);

        JPanel content = new JPanel(new BorderLayout(10, 10));
        content.setBorder(BorderFactory.createEmptyBorder(16, 20, 12, 20));

        // ── Server ───────────────────────────────────────────────────────────
        // The last server that accepted this client is chosen, so it only has to be typed once; the
        // official relay stays on the list beside it.
        ServerChoice last = lastServer();
        serverBox = new JComboBox<>(last == OFFICIAL_SERVER
                ? new ServerChoice[] { OFFICIAL_SERVER }
                : new ServerChoice[] { OFFICIAL_SERVER, last });
        serverBox.setEditable(true);
        serverBox.setSelectedItem(last);
        serverBox.setRenderer(new PlainTextListRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> l, Object v, int i,
                                                                    boolean sel, boolean focus) {
                JLabel c = (JLabel) super.getListCellRendererComponent(l, v, i, sel, focus);
                if (v instanceof ServerChoice s) c.setText(s.label());
                return c;
            }
        });
        serverBox.setPreferredSize(new Dimension(new JTextField(14).getPreferredSize().width,
                serverBox.getPreferredSize().height));
        portField   = new JTextField(String.valueOf(last.port()), 5);
        // Picking a listed server brings its port; an address typed in keeps the port as it is.
        serverBox.addItemListener(e -> {
            if (e.getStateChange() == ItemEvent.SELECTED && e.getItem() instanceof ServerChoice s) {
                portField.setText(String.valueOf(s.port()));
            }
        });
        connectBtn  = new JButton("Connect");
        connectBtn.addActionListener(e -> attemptConnect());
        JPanel serverRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        serverRow.add(new JLabel("Server:"));
        serverRow.add(serverBox);
        serverRow.add(new JLabel("Port:"));
        serverRow.add(portField);
        serverRow.add(connectBtn);

        // ── Games ────────────────────────────────────────────────────────────
        lobbyTable = new LobbyTable(this::joinLobby);
        lobbyTable.setEmptyText(NOT_CONNECTED);
        createForm = new CreateLobbyDialog(this);
        createBtn  = new JButton("Create Lobby…");
        createBtn.addActionListener(e -> createLobby(null));
        leaveBtn   = new JButton("Leave Lobby");
        leaveBtn.addActionListener(e -> leaveLobby());

        JPanel lobbyButtons = new JPanel();
        lobbyButtons.setLayout(new BoxLayout(lobbyButtons, BoxLayout.X_AXIS));
        lobbyButtons.add(createBtn);
        lobbyButtons.add(Box.createHorizontalStrut(8));
        lobbyButtons.add(leaveBtn);
        lobbyButtons.add(Box.createHorizontalGlue());

        JPanel games = new JPanel(new BorderLayout(0, 6));
        games.add(lobbyTable, BorderLayout.CENTER);
        games.add(lobbyButtons, BorderLayout.SOUTH);

        JPanel connect = new JPanel(new BorderLayout(0, 10));
        connect.add(serverRow, BorderLayout.NORTH);
        connect.add(games, BorderLayout.CENTER);

        JPanel top = new JPanel(new BorderLayout(0, 10));
        top.add(LobbyHeader.create("Play with friends anywhere using the official Shufflingway server."),
                BorderLayout.NORTH);
        top.add(connect, BorderLayout.CENTER);
        content.add(top, BorderLayout.NORTH);

        // ── Deck and status ──────────────────────────────────────────────────
        deckChooser = new DeckChooserPanel("Your Deck", this::refreshControls);

        statusLabel = new JLabel("Enter the server's address and connect.", SwingConstants.CENTER);
        statusLabel.setFont(new Font("Dialog", Font.PLAIN, 12));
        // Blank rather than hidden while off, so each line's height is reserved from the start and
        // the dialog (not resizable) does not have to make room when a lobby switches one on.
        banlistLabel = noticeLabel();
        debugLabel   = noticeLabel();

        JPanel notices = new JPanel(new GridLayout(0, 1, 0, 2));
        notices.add(banlistLabel);
        notices.add(debugLabel);
        JPanel south = new JPanel(new BorderLayout(0, 2));
        south.add(statusLabel, BorderLayout.CENTER);
        south.add(notices, BorderLayout.SOUTH);

        JPanel centre = new JPanel(new BorderLayout(0, 6));
        centre.add(deckChooser, BorderLayout.CENTER);
        centre.add(south, BorderLayout.SOUTH);
        content.add(centre, BorderLayout.CENTER);

        confirmBtn = new JButton("Confirm Deck");
        confirmBtn.addActionListener(e -> confirmDeck());
        JButton cancelBtn = new JButton("Cancel");
        cancelBtn.addActionListener(e -> dispose());

        JPanel btnRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        btnRow.add(cancelBtn);
        btnRow.add(confirmBtn);
        content.add(btnRow, BorderLayout.SOUTH);

        // An older server answers no poll from a player in a lobby, so none is sent to one.
        pollTimer = new Timer(POLL_MS, e -> {
            GameConnection conn = connection;
            if (conn != null && welcomed && (serverBrowses || lobbyName == null)) conn.send(RemoteLobbyExchange.listAction());
        });

        // Leaving without a match hangs up, which frees this player's seat on the server.
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                pollTimer.stop();
                GameConnection conn = connection;
                if (setup == null && conn != null) conn.close();
            }
        });

        setContentPane(content);
        pack();
        setLocationRelativeTo(owner);
        getRootPane().setDefaultButton(connectBtn);
        refreshControls();
    }

    /** What the list says before there is a server to list. */
    private static final String NOT_CONNECTED = "Connect to a server to see its games.";

    /** A relay server on the Server list. The box shows it by its address, as if typed. */
    private record ServerChoice(String host, int port, boolean official) {
        @Override public String toString() { return host; }

        /** How the drop-down lists it: the port only when it is not the usual one. */
        String label() {
            return host + (port != LocalHostPanel.DEFAULT_PORT ? ":" + port : "")
                    + (official ? "  (official)" : "");
        }
    }

    /** The server that last accepted this client, as {@link #OFFICIAL_SERVER} if it was that one. */
    private static ServerChoice lastServer() {
        String host = AppSettings.getRemoteServer();
        int port = AppSettings.getRemotePort(LocalHostPanel.DEFAULT_PORT);
        if (host.isEmpty() || (host.equals(OFFICIAL_SERVER.host()) && port == OFFICIAL_SERVER.port())) {
            return OFFICIAL_SERVER;
        }
        return new ServerChoice(host, port, false);
    }

    private static JLabel noticeLabel() {
        JLabel l = new JLabel(" ", SwingConstants.CENTER);
        l.setFont(new Font("Dialog", Font.BOLD, 12));
        l.setForeground(ThemeColors.text(new Color(0xc0392b)));
        return l;
    }

    /** Whether the player is looking for a game: connected, in no lobby, and waiting on no answer. */
    private boolean browsing() {
        return connection != null && welcomed && lobbyName == null && !awaitingReply;
    }

    /** Enables each control for the stage the dialog is at: connecting, browsing, or in a lobby. */
    private void refreshControls() {
        boolean disconnected = connection == null;
        boolean browsing = browsing();
        serverBox.setEnabled(disconnected);
        portField.setEnabled(disconnected);
        connectBtn.setEnabled(disconnected);

        // Greyed out until a server has accepted this client, connecting included.
        lobbyTable.setEnabled(!disconnected && welcomed);
        lobbyTable.setJoinsAllowed(browsing);
        lobbyTable.setHosting(createdLobby);
        createBtn.setEnabled(browsing);
        leaveBtn.setEnabled(!disconnected && lobbyName != null && !awaitingReply);

        confirmBtn.setEnabled(lobbyName != null && settingsSeen && confirmedDeckId < 0
                && deckChooser.getSelectedDeckId() >= 0);
        if (lobbyName != null) getRootPane().setDefaultButton(confirmBtn);
    }

    // ---------------------------------------------------------------------------------------------
    // Browsing
    // ---------------------------------------------------------------------------------------------

    /** Replaces the list, keeping the selected game selected if it is still listed. */
    private void showLobbies(List<RemoteLobbyExchange.LobbyInfo> lobbies) {
        lobbyTable.setLobbies(lobbies);
        lobbyTable.setEmptyText("No games on this server yet.");
        if (statusLabel.getText().startsWith("Connected")) {
            boolean joinable = lobbies.stream().anyMatch(RemoteLobbyExchange.LobbyInfo::joinable);
            boolean otherVersion = lobbies.stream().anyMatch(l -> l.state() == RemoteLobbyExchange.LobbyState.OPEN
                    && l.mismatch() == RemoteLobbyExchange.Mismatch.VERSION);
            statusLabel.setText(joinable ? "Connected. Join a game, or create your own lobby."
                    : otherVersion ? "Connected. The open games are on another version; yours is "
                            + UpdateChecker.currentVersion() + "."
                    : "Connected. Nothing to join yet: create a lobby, or wait for one to open.");
        }
        refreshControls();
    }

    /** Joins {@code lobby}, asking for its password first if it has one. */
    private void joinLobby(RemoteLobbyExchange.LobbyInfo lobby) {
        GameConnection conn = connection;
        if (conn == null || !browsing()) return;
        String password = "";
        if (lobby.hasPassword()) {
            password = askPassword(lobby);
            // The prompt is modal, but the server's messages are not held up by it.
            if (password == null || connection != conn || !browsing()) return;
        }
        awaitingReply = true;
        pendingLobbyName = lobby.name();
        pendingCreate = false;
        statusLabel.setText("Joining \"" + lobby.name() + "\"…");
        conn.send(RemoteLobbyExchange.joinAction(lobby.name(), password));
        refreshControls();
    }

    /** Asks for {@code lobby}'s password; {@code null} if the player cancelled or entered none. */
    private String askPassword(RemoteLobbyExchange.LobbyInfo lobby) {
        JLabel prompt = new JLabel("\"" + lobby.name() + "\" needs a password.");
        prompt.putClientProperty("html.disable", Boolean.TRUE);
        JPasswordField field = new JPasswordField(16);
        // Focus the field once the prompt is on screen; JOptionPane gives it to the OK button.
        field.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && field.isShowing()) {
                SwingUtilities.invokeLater(field::requestFocusInWindow);
            }
        });
        JPanel panel = new JPanel(new BorderLayout(0, 6));
        panel.add(prompt, BorderLayout.NORTH);
        panel.add(field, BorderLayout.CENTER);
        int answer = JOptionPane.showConfirmDialog(this, panel, "Join Lobby",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        String password = new String(field.getPassword());
        return answer == JOptionPane.OK_OPTION && !password.isEmpty() ? password : null;
    }

    /**
     * Opens the Create Lobby form and sends what the player fills in.
     *
     * @param problem why the server refused the last create, shown on the form; {@code null} for none
     */
    private void createLobby(String problem) {
        if (!browsing()) return;
        CreateLobbyDialog.Request r = createForm.ask(problem);
        GameConnection conn = connection;
        if (r == null || conn == null || !browsing()) return;
        awaitingReply = true;
        pendingLobbyName = r.name();
        pendingCreate = true;
        statusLabel.setText("Creating \"" + r.name() + "\"…");
        conn.send(RemoteLobbyExchange.createAction(r.name(), r.password(), r.banlist(), r.debug(), r.format()));
        refreshControls();
    }

    private void showError(String reason) {
        boolean createRefused = awaitingReply && pendingCreate && lobbyName == null;
        awaitingReply = false;
        pendingLobbyName = null;
        statusLabel.setText(reason);
        refreshControls();
        // The form opens again as the player left it, with the reason. Later rather than now: this
        // runs while the reading thread waits on the EDT, and a modal form would hold it there.
        if (createRefused) SwingUtilities.invokeLater(() -> createLobby(reason));
    }

    // ---------------------------------------------------------------------------------------------
    // In a lobby
    // ---------------------------------------------------------------------------------------------

    /** Applies the lobby's options, in wire order; the first set means the create or join worked. */
    private void applySettings(LobbyExchange.LobbySettings s) {
        if (lobbyName == null) {
            lobbyName = pendingLobbyName == null ? "the lobby" : pendingLobbyName;
            createdLobby = pendingCreate;
            awaitingReply = false;
            GameConnection conn = connection;
            // A browser server lists the lobby as this player's at once; an older one stops listing.
            if (!serverBrowses) pollTimer.stop();
            else if (conn != null) conn.send(RemoteLobbyExchange.listAction());
        }
        debugLabel.setText(s.debug() ? "Debug Mode: Enabled" : " ");
        banlistLabel.setText(DeckFormat.describe(s.format(), s.banlist()));
        deckChooser.setRules(s.format(), s.banlist());
        boolean first = !settingsSeen;
        boolean reset = s.resets() != lastResets;
        settingsSeen = true;
        lastResets   = s.resets();
        if (first) {
            // A deck chosen before the lobby's settings were known stands if they allow it. The
            // banlist, if on, has already deselected one it refuses.
            if (deckChooser.getSelectedDeckId() >= 0) confirmDeck();
            else showLobbyStatus("In \"" + lobbyName + "\".");
        } else if (reset) {
            unconfirm();
            deckChooser.clearSelection();
            statusLabel.setText("The lobby's deck rules changed. Choose a deck and confirm it.");
        }
        refreshControls();
    }

    /** Sends the chosen deck to the server, which starts the match once the opponent's is in too. */
    private void confirmDeck() {
        int id = deckChooser.getSelectedDeckId();
        GameConnection conn = connection;
        if (id < 0 || conn == null || lobbyName == null) return;
        try {
            conn.send(RemoteLobbyExchange.deckAction(id, deckChooser.getSelectedDeckName(), lastResets));
        } catch (SQLException ex) {
            statusLabel.setText("Could not read your deck: " + ex.getMessage());
            return;
        }
        confirmedDeckId = id;
        deckChooser.setEnabled(false);
        showLobbyStatus("In \"" + lobbyName + "\".");
        refreshControls();
    }

    /**
     * Someone has taken the seat opposite, or left it ({@code present} false). The lobby's creator
     * hears a chime when someone joins — they may well have looked away while they waited.
     */
    private void opponentChanged(String username, boolean present) {
        if (lobbyName == null) return;
        String who = username.isEmpty() ? "An opponent" : username;
        opponentName = present ? (username.isEmpty() ? "your opponent" : username) : null;
        if (present && createdLobby) SoundEffects.play(Sound.LOBBY_JOIN);
        showLobbyStatus(!present ? who + " left \"" + lobbyName + "\"."
                : createdLobby ? who + " joined \"" + lobbyName + "\"."
                : "In \"" + lobbyName + "\" with " + who + ".");
    }

    /**
     * {@code lead}, then what is left before the match starts: a deck to confirm, or the opponent's —
     * named once the server has said who it is — or, with no one opposite, an opponent to join.
     */
    private void showLobbyStatus(String lead) {
        String rest = confirmedDeckId < 0 ? "Choose a deck and confirm it."
                : opponentName != null ? "Deck confirmed; waiting for " + opponentName + " to confirm theirs…"
                : "Deck confirmed; waiting for an opponent…";
        statusLabel.setText(lead + " " + rest);
    }

    private void unconfirm() {
        confirmedDeckId = -1;
        deckChooser.setEnabled(true);
    }

    // ---------------------------------------------------------------------------------------------
    // Leaving a lobby
    // ---------------------------------------------------------------------------------------------

    /**
     * Leaves the lobby for the list. A browser server answers LOBBY_LEAVE; an older one has no
     * such message, and a lobby there is left by hanging up, so the dialog connects again.
     */
    private void leaveLobby() {
        GameConnection conn = connection;
        if (conn == null || lobbyName == null || awaitingReply) return;
        awaitingReply = true;
        statusLabel.setText("Leaving \"" + lobbyName + "\"…");
        refreshControls();
        if (serverBrowses) {
            conn.send(RemoteLobbyExchange.leaveAction());
        } else {
            reconnecting = true;
            conn.close();
        }
    }

    /**
     * This player is out of their lobby: they left it ({@code reason} blank), or its creator did.
     * A match that started before the leave reached the server goes ahead instead; this never runs.
     */
    private void leftLobby(String reason) {
        // A second notice: the lobby closed under the player as they were leaving it.
        if (lobbyName == null) return;
        String name = lobbyName;
        lobbyTable.forgetOwnLobby();
        clearLobby();
        awaitingReply = false;
        statusLabel.setText(reason.isEmpty() ? "Left \"" + name + "\". Join a game, or create your own lobby."
                : reason + ", which closed \"" + name + "\".");
        refreshControls();
    }

    /** Forgets the lobby this player was in, and everything it had set. */
    private void clearLobby() {
        pendingLobbyName = null;
        lobbyName        = null;
        createdLobby     = false;
        opponentName     = null;
        settingsSeen     = false;
        lastResets       = 0;
        unconfirm();
        debugLabel.setText(" ");
        banlistLabel.setText(" ");
        deckChooser.setRules(DeckFormat.STANDARD, false);
    }

    // ---------------------------------------------------------------------------------------------
    // Connection
    // ---------------------------------------------------------------------------------------------

    /** Runs {@code r} on the EDT and waits, so the lobby's state moves in wire order. */
    private static void onEdt(Runnable r) {
        try {
            SwingUtilities.invokeAndWait(r);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        }
    }

    private void attemptConnect() {
        String server = String.valueOf(serverBox.getEditor().getItem()).trim();
        if (server.isEmpty()) { statusLabel.setText("Enter a server address."); return; }
        int port;
        try {
            port = Integer.parseInt(portField.getText().trim());
        } catch (NumberFormatException e) {
            statusLabel.setText("Invalid port number.");
            return;
        }

        connectBtn.setEnabled(false);
        serverBox.setEnabled(false);
        portField.setEnabled(false);
        statusLabel.setText("Connecting…");

        new Thread(() -> {
            try {
                Socket socket = new Socket();
                socket.connect(new InetSocketAddress(server, port), CONNECT_TIMEOUT_MS);
                GameConnection conn = new GameConnection(socket);
                connection = conn;

                SwingUtilities.invokeLater(() -> statusLabel.setText("Verifying…"));
                String localChecksum;
                try (CardDatabase db = new CardDatabase(AppPaths.dbPath())) {
                    localChecksum = db.computeCardChecksum();
                }
                GameAction hello = RemoteLobbyExchange.helloAction(UpdateChecker.currentVersion(), localChecksum);
                conn.send(hello);
                RemoteLobbyExchange.Welcome welcome = RemoteLobbyExchange.awaitWelcomeOffer(conn);
                boolean browses = welcome.browses();
                conn.send(RemoteLobbyExchange.listAction());

                SwingUtilities.invokeLater(() -> {
                    welcomed = true;
                    serverBrowses = browses;
                    // Saved only once the server has accepted us, so a mistyped address is not kept.
                    AppSettings.setRemoteServer(server, port);
                    AppSettings.save();
                    statusLabel.setText("Connected. Fetching games…");
                    lobbyTable.setEmptyText("Fetching games…");
                    pollTimer.start();
                    refreshControls();
                });

                RemoteLobbyExchange.RemoteMatch match = RemoteLobbyExchange.awaitMatch(conn,
                        new RemoteLobbyExchange.LobbyListener() {
                            @Override public void onLobbies(List<RemoteLobbyExchange.LobbyInfo> lobbies) {
                                onEdt(() -> showLobbies(lobbies));
                            }
                            @Override public void onError(String reason) {
                                onEdt(() -> showError(reason));
                            }
                            @Override public void onSettings(LobbyExchange.LobbySettings settings) {
                                onEdt(() -> applySettings(settings));
                            }
                            @Override public void onOpponent(String username, boolean present) {
                                onEdt(() -> opponentChanged(username, present));
                            }
                            @Override public void onLeft(String reason) {
                                onEdt(() -> leftLobby(reason));
                            }
                        });

                int[] deck = {-1};
                onEdt(() -> deck[0] = confirmedDeckId);
                if (deck[0] < 0) throw new IOException("Server started the match before your deck was confirmed");
                // The relay gives a match a resume secret only when both clients can rejoin, so
                // both sides number their messages or neither does.
                GameAction resume = match.resumeAction();
                if (welcome.rejoins() && resume != null) {
                    conn.enableRejoin(new RejoinDialer(server, port, hello, resume, false));
                }
                setup = match.toSetup(deck[0]);
                SwingUtilities.invokeLater(this::dispose);
            } catch (IOException | SQLException | RuntimeException ex) {
                GameConnection conn = connection;
                if (conn != null) { conn.close(); connection = null; }
                boolean rejoin = reconnecting;
                reconnecting = false;
                SwingUtilities.invokeLater(() -> {
                    if (!rejoin) {
                        resetAfterFailure("Failed: " + ex.getMessage());
                        return;
                    }
                    // Leave Lobby on an older server: hung up, which left the lobby; now back in.
                    resetAfterFailure(" ");
                    attemptConnect();
                });
            }
        }, "RemoteLobby-connect").start();
    }

    private void resetAfterFailure(String message) {
        pollTimer.stop();
        welcomed      = false;
        serverBrowses = false;
        awaitingReply = false;
        clearLobby();
        lobbyTable.clear();
        lobbyTable.setEmptyText(NOT_CONNECTED);
        statusLabel.setText(message);
        getRootPane().setDefaultButton(connectBtn);
        refreshControls();
    }

    /** Returns the live connection, or {@code null} if cancelled or failed. */
    public GameConnection getConnection() { return connection; }

    /** The agreed match parameters, or {@code null} if setup did not complete. */
    public MatchSetup getSetup() { return setup; }
}
