package shufflingway.net;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

import javax.swing.AbstractAction;
import javax.swing.ButtonModel;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingConstants;
import javax.swing.plaf.basic.BasicGraphicsUtils;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;

import shufflingway.ThemeColors;
import shufflingway.UpdateChecker;
import shufflingway.net.RemoteLobbyExchange.LobbyInfo;
import shufflingway.net.RemoteLobbyExchange.LobbyState;
import shufflingway.net.RemoteLobbyExchange.Mismatch;

/**
 * The Remote Multiplayer dialog's list of what is on the server, one row a game: a key if it
 * needs a password, its name, who sits in it, its deck rules, and on a lobby with a seat open a
 * Join button. Full lobbies and matches under way are listed without one, and the player's own lobby
 * comes first, in bold. A game on another version or card database is listed last and greyed, with
 * what differs where its Join button would be and, on hover, what to do about it.
 *
 * <p>The Join buttons are drawn by a cell renderer and pressed through the table's own mouse
 * events, so a list refreshed every few seconds never rebuilds a live button under the pointer.
 * Names other players chose are shown as written, never as HTML (see {@link PlainTextListRenderer}).
 */
final class LobbyTable extends JScrollPane {

    private static final int KEY = 0, NAME = 1, PLAYERS = 2, RULES = 3, ACTION = 4;
    private static final String[] HEADERS = { "", "Lobby", "Players", "Rules", "" };
    private static final int[] WIDTHS = { 26, 170, 150, 150, 112 };
    private static final int VISIBLE_ROWS = 6;

    /**
     * The player's own lobby, then open lobbies, full ones and matches under way, then the same of
     * the games they cannot play in; by name within each.
     */
    private static final Comparator<LobbyInfo> ORDER = Comparator
            .comparing((LobbyInfo l) -> !l.yours())
            .thenComparing(l -> l.mismatch() != Mismatch.NONE)
            .thenComparing(LobbyInfo::state)
            .thenComparing(LobbyInfo::name, String.CASE_INSENSITIVE_ORDER);

    private final Consumer<LobbyInfo> onJoin;
    private final Model model = new Model();
    private final JTable table;
    private final CellRenderer cells = new CellRenderer();
    private final JButton joinButton = new JButton("Join");

    private boolean joinsAllowed;
    /** Whether the player created the lobby marked as theirs, rather than joined it. */
    private boolean hosting;
    /** Shown in the middle of an empty list. */
    private String emptyText = "";
    /** The row whose Join button is held down, or -1. */
    private int pressedRow = -1;
    /** The row whose Join button is under the pointer, or -1. */
    private int hoverRow = -1;

    /** @param onJoin run, on the EDT, with the lobby whose Join the player pressed */
    LobbyTable(Consumer<LobbyInfo> onJoin) {
        this.onJoin = onJoin;
        table = new JTable(model) {
            // Greyed while disabled, as a disabled text field is, so a list with no server behind it
            // yet reads as out of use. Asked of the theme each paint, so a theme switch reaches it.
            @Override public Color getBackground() {
                return isEnabled() ? super.getBackground() : ThemeColors.disabledField();
            }
            @Override protected JTableHeader createDefaultTableHeader() {
                return new JTableHeader(columnModel) {
                    @Override public Color getForeground() {
                        return isEnabled() ? super.getForeground() : ThemeColors.dimText();
                    }
                };
            }
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                if (getRowCount() == 0 && !emptyText.isEmpty()) paintEmptyText((Graphics2D) g);
            }
        };
        table.setFillsViewportHeight(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setShowGrid(false);
        table.setIntercellSpacing(new Dimension(0, 0));
        table.getTableHeader().setReorderingAllowed(false);
        table.getTableHeader().setResizingAllowed(false);

        joinButton.setMargin(new Insets(1, 10, 1, 10));
        joinButton.setFocusable(false);
        table.setRowHeight(Math.max(table.getRowHeight(), joinButton.getPreferredSize().height + 4));

        int width = 0;
        for (int c = 0; c < HEADERS.length; c++) {
            TableColumn col = table.getColumnModel().getColumn(c);
            col.setPreferredWidth(WIDTHS[c]);
            col.setCellRenderer(c == ACTION ? new ActionRenderer() : cells);
            width += WIDTHS[c];
        }
        TableColumn key = table.getColumnModel().getColumn(KEY);
        key.setMinWidth(WIDTHS[KEY]);
        key.setMaxWidth(WIDTHS[KEY]);
        table.setPreferredScrollableViewportSize(new Dimension(width, VISIBLE_ROWS * table.getRowHeight()));

        MouseAdapter mouse = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                int r = joinCellAt(e.getPoint());
                if (r >= 0 && e.getButton() == MouseEvent.BUTTON1) setPressedRow(r);
            }
            @Override public void mouseReleased(MouseEvent e) {
                int r = pressedRow;
                setPressedRow(-1);
                if (r >= 0 && joinCellAt(e.getPoint()) == r) join(r);
            }
            @Override public void mouseClicked(MouseEvent e) {
                // A double click anywhere on an open lobby's row joins it too; on the button itself
                // the press has already done so.
                if (e.getClickCount() == 2 && joinCellAt(e.getPoint()) < 0) join(table.rowAtPoint(e.getPoint()));
            }
            @Override public void mouseMoved(MouseEvent e) { setHoverRow(joinCellAt(e.getPoint())); }
            @Override public void mouseDragged(MouseEvent e) { setHoverRow(joinCellAt(e.getPoint())); }
            @Override public void mouseExited(MouseEvent e) { setHoverRow(-1); }
        };
        table.addMouseListener(mouse);
        table.addMouseMotionListener(mouse);

        // Enter joins the selected lobby, rather than moving the selection down a row.
        table.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "joinSelected");
        table.getActionMap().put("joinSelected", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent e) { join(table.getSelectedRow()); }
        });

        setViewportView(table);
    }

    // ---------------------------------------------------------------------------------------------
    // What the dialog sets
    // ---------------------------------------------------------------------------------------------

    /** Replaces the list, keeping the selected game selected if it is still listed. */
    void setLobbies(List<LobbyInfo> lobbies) {
        LobbyInfo selected = selected();
        List<LobbyInfo> rows = new ArrayList<>(lobbies);
        rows.sort(ORDER);
        setPressedRow(-1);
        hoverRow = -1;
        model.set(rows);
        if (selected != null) {
            for (int r = 0; r < rows.size(); r++) {
                LobbyInfo l = rows.get(r);
                if (l.name().equals(selected.name()) && l.state() == selected.state()) {
                    table.setRowSelectionInterval(r, r);
                    break;
                }
            }
        }
    }

    /**
     * The player has left the lobby marked as theirs, before the server's next list says so: one
     * they created is gone, and one they joined has its seat open again.
     */
    void forgetOwnLobby() {
        List<LobbyInfo> rows = new ArrayList<>();
        for (LobbyInfo l : model.rows) {
            if (!l.yours()) rows.add(l);
            else if (!hosting) rows.add(new LobbyInfo(l.name(), l.creator(), l.hasPassword(), l.banlist(),
                    l.debug(), l.format(), LobbyState.OPEN, "", false));
        }
        setLobbies(rows);
    }

    void clear() {
        setLobbies(List.of());
    }

    /** Whether the Join buttons work: only while the player is browsing, in no lobby and waiting on no answer. */
    void setJoinsAllowed(boolean allowed) {
        if (allowed == joinsAllowed) return;
        joinsAllowed = allowed;
        if (!allowed) setPressedRow(-1);
        table.repaint();
    }

    /** Whether the player created the lobby marked as theirs (it reads "Hosting") or joined it ("Joined"). */
    void setHosting(boolean hosting) {
        this.hosting = hosting;
        table.repaint();
    }

    /** What an empty list says: why there is nothing in it, or what to do about it. */
    void setEmptyText(String text) {
        emptyText = text == null ? "" : text;
        table.repaint();
    }

    /** Greys the list out, header and all, while there is no server to list; its rows cannot be chosen. */
    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        table.setEnabled(enabled);
        table.getTableHeader().setEnabled(enabled);
        table.repaint();
        table.getTableHeader().repaint();
    }

    // ---------------------------------------------------------------------------------------------
    // Joining
    // ---------------------------------------------------------------------------------------------

    private LobbyInfo selected() {
        int r = table.getSelectedRow();
        return r >= 0 && r < model.rows.size() ? model.rows.get(r) : null;
    }

    /** The row whose Join button is at {@code p}, or -1: not the action column, or no button there now. */
    private int joinCellAt(Point p) {
        int r = table.rowAtPoint(p);
        if (r < 0 || table.columnAtPoint(p) != ACTION) return -1;
        return joinsAllowed && model.rows.get(r).joinable() ? r : -1;
    }

    private void join(int row) {
        if (!joinsAllowed || row < 0 || row >= model.rows.size()) return;
        LobbyInfo l = model.rows.get(row);
        if (l.joinable()) onJoin.accept(l);
    }

    private void setPressedRow(int row) {
        if (row == pressedRow) return;
        repaintRow(pressedRow);
        pressedRow = row;
        repaintRow(row);
    }

    private void setHoverRow(int row) {
        if (row == hoverRow) return;
        repaintRow(hoverRow);
        hoverRow = row;
        repaintRow(row);
        table.setCursor(row >= 0 ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : Cursor.getDefaultCursor());
    }

    private void repaintRow(int row) {
        if (row >= 0 && row < table.getRowCount()) table.repaint(table.getCellRect(row, ACTION, true));
    }

    private void paintEmptyText(Graphics2D g) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setFont(table.getFont());
            g2.setColor(ThemeColors.dimText());
            FontMetrics fm = g2.getFontMetrics();
            Rectangle vis = table.getVisibleRect();
            float x = vis.x + (vis.width - fm.stringWidth(emptyText)) / 2f;
            float y = vis.y + (vis.height - fm.getHeight()) / 2f + fm.getAscent();
            BasicGraphicsUtils.drawString(table, g2, emptyText, x, y);
        } finally {
            g2.dispose();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Rows
    // ---------------------------------------------------------------------------------------------

    /** Every column of a row holds its {@link LobbyInfo}; the renderers pick out what each shows. */
    private static final class Model extends AbstractTableModel {
        private List<LobbyInfo> rows = List.of();

        void set(List<LobbyInfo> rows) {
            this.rows = List.copyOf(rows);
            fireTableDataChanged();
        }

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return HEADERS.length; }
        @Override public String getColumnName(int c) { return HEADERS[c]; }
        @Override public Object getValueAt(int r, int c) { return rows.get(r); }
    }

    private static String nameOf(String username) {
        return username.isEmpty() ? "—" : username;
    }

    static String players(LobbyInfo l) {
        return nameOf(l.creator()) + (l.state() == LobbyState.OPEN ? "" : " vs " + nameOf(l.opponent()));
    }

    static String rules(LobbyInfo l) {
        return l.format().label() + (l.banlist() ? "  ·  Banlist" : "") + (l.debug() ? "  ·  Debug" : "");
    }

    /** What the action column says on a row with no Join button. */
    private String status(LobbyInfo l) {
        if (l.yours()) return hosting ? "Hosting" : "Joined";
        return switch (l.state()) {
            case FULL -> "Full";
            case PLAYING -> "Playing";
            case OPEN -> switch (l.mismatch()) {
                case VERSION -> l.version().isEmpty() ? "Other version" : "Version " + l.version();
                case CARDS -> "Other card data";
                case NONE -> "";
            };
        };
    }

    /**
     * Why a player on {@code ownVersion} cannot play in {@code l}, and what would let them;
     * {@code null} if nothing about their client stops them.
     */
    static String mismatchNote(LobbyInfo l, String ownVersion) {
        return switch (l.mismatch()) {
            case NONE -> null;
            case CARDS -> "This game uses different card data from yours. Both players need to sync their cards to play together.";
            case VERSION -> l.version().isEmpty() ? "This game is on a different version of Shufflingway from yours."
                    : "This game is on version " + l.version() + "; yours is " + ownVersion + ". "
                    + (UpdateChecker.DEV_NETWORK_VERSION.equals(l.version())
                            || UpdateChecker.DEV_NETWORK_VERSION.equals(ownVersion)
                            ? "Development builds can only play each other."
                            : UpdateChecker.isNewer(l.version(), ownVersion) ? "Update Shufflingway to play in it."
                            : "Its players need to update Shufflingway to play with you.");
        };
    }

    /** The text columns, and the action column of a row with no Join button. */
    private final class CellRenderer extends DefaultTableCellRenderer {
        CellRenderer() {
            putClientProperty("html.disable", Boolean.TRUE);
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                       boolean focus, int row, int column) {
            super.getTableCellRendererComponent(t, "", selected, false, row, column);
            LobbyInfo l = (LobbyInfo) value;
            setIcon(null);
            setToolTipText(mismatchNote(l, UpdateChecker.networkVersion()));
            setHorizontalAlignment(SwingConstants.LEADING);
            setFont(t.getFont().deriveFont(l.yours() ? Font.BOLD : Font.PLAIN));
            // A game the player cannot join is greyed, unless it is their own.
            if (!selected && !l.joinable() && !l.yours()) setForeground(ThemeColors.dimText());
            switch (column) {
                case KEY -> {
                    setHorizontalAlignment(SwingConstants.CENTER);
                    if (l.hasPassword()) {
                        setIcon(KEY_ICON);
                        if (l.mismatch() == Mismatch.NONE) setToolTipText("Needs a password");
                    }
                }
                case NAME -> setText(l.name());
                case PLAYERS -> setText(players(l));
                case RULES -> setText(rules(l));
                default -> {
                    setHorizontalAlignment(SwingConstants.CENTER);
                    setText(status(l));
                }
            }
            return this;
        }
    }

    /** The action column: a Join button on an open lobby, else what {@link #status} says. */
    private final class ActionRenderer implements TableCellRenderer {
        /** Centres the button in its cell, on the row's own background. */
        private final JPanel holder = new JPanel(new GridBagLayout());

        ActionRenderer() {
            holder.add(joinButton);
        }

        @Override
        public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                       boolean focus, int row, int column) {
            Component cell = cells.getTableCellRendererComponent(t, value, selected, focus, row, column);
            if (!((LobbyInfo) value).joinable()) return cell;
            holder.setBackground(cell.getBackground());
            joinButton.setEnabled(joinsAllowed && t.isEnabled());
            ButtonModel m = joinButton.getModel();
            m.setRollover(row == hoverRow);
            m.setArmed(row == pressedRow);
            m.setPressed(row == pressedRow);
            return holder;
        }
    }

    /** A small key, drawn in the cell's text colour: the lobby needs a password. */
    private static final Icon KEY_ICON = new Icon() {
        @Override public int getIconWidth()  { return 14; }
        @Override public int getIconHeight() { return 14; }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.translate(x, y);
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
                g2.setColor(c.getForeground());
                g2.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g2.draw(new Ellipse2D.Float(1.2f, 4f, 6f, 6f));          // the bow
                g2.draw(new Line2D.Float(7.2f, 7f, 13f, 7f));            // the shaft
                g2.draw(new Line2D.Float(10.6f, 7f, 10.6f, 9.6f));       // the teeth
                g2.draw(new Line2D.Float(12.8f, 7f, 12.8f, 10.2f));
            } finally {
                g2.dispose();
            }
        }
    };
}
