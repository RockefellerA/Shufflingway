package shufflingway;

import java.awt.AlphaComposite;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridLayout;
import java.awt.Image;
import java.awt.Insets;
import java.awt.Polygon;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.datatransfer.Clipboard;
import java.awt.datatransfer.DataFlavor;
import java.awt.datatransfer.StringSelection;
import java.awt.datatransfer.Transferable;
import java.awt.datatransfer.UnsupportedFlavorException;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.DropMode;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.TransferHandler;
import javax.swing.WindowConstants;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableRowSorter;

import scraper.DeckDatabase;
import scraper.DeckDatabase.DeckCardDetail;
import scraper.DeckDatabase.DeckEntry;

/**
 * The Deck Manager: its saved decks, the open deck, the card browser and a preview, all in one panel
 * that {@link #open} puts in a window. That is a window of its own, which can be maximized, snapped
 * and switched to from the taskbar, except on macOS: there a window the board does not own opens on
 * the desktop rather than over a full-screen board, so it is a modal dialog over the board instead.
 */
public class DeckManager extends JPanel {

    private static final String TITLE = "Deck Manager";

    private static final String[] BROWSER_COLUMNS = {
        "Serial", "Name", "Type", "Element", "Cost", "Power", "Rarity", "Job", "Category 1", "Category 2", "Card Text"
    };
    private static final String[] DECK_COLUMNS = {
        "Qty", "Serial", "Name", "Type", "Element", "Cost", "Power", "Job", "Category 1", "Category 2"
    };
    private static final int MAX_DECK_SIZE    = 50;
    private static final int MAX_LB_DECK_SIZE = 8;
    private static final int MAX_COPIES       = 3;

    private static final Pattern DECK_CARD_LINE =
            Pattern.compile("^(\\d+)\\s+.+\\(([^)]+)\\)\\s*$");

    // Deck list (left panel)
    private final DefaultListModel<DeckEntry> deckListModel = new DefaultListModel<>();
    private final JList<DeckEntry> deckList = new JList<>(deckListModel);
    /**
     * Set while {@link #moveDeck} takes a deck out of the list and puts it back elsewhere, so the
     * selection churn that causes does not reload a deck that never changed.
     */
    private boolean movingDeck;

    // Card browser (top-center)
    private final DefaultTableModel browserModel;
    private TableRowSorter<DefaultTableModel> browserSorter;
    private JTable cardTable;
    private CardBinderView.Switchable browserViews;
    private CardBinderView binderView;

    // Deck contents (bottom-center)
    private final DefaultTableModel deckModel;
    private JTable deckTable;

    private final JLabel countLabel;
    /** The Element pie and cost curve, at the deck list's lower left, opposite {@link #countLabel}. */
    private final DeckChartsButton chartsButton = new DeckChartsButton();
    private final JLabel cardImageLabel;
    /** The serial of the card the preview shows, or is loading; {@code null} before the first. */
    private String previewSerial;

    private static final Color LB_BG          = new Color(50, 50, 50);
    private static final Color LB_FG          = new Color(0xFF, 0xD7, 0x00);
    private static final Color SECTION_HDR_BG = new Color(55, 75, 105);
    private static final Color SECTION_HDR_FG = Color.WHITE;

    // Special thanks to AndrewDeMaio via GitHub for the initial header design and implementation.
    private static final String SEC_FORWARDS     = "Forwards";
    private static final String SEC_BACKUPS      = "Backups";
    private static final String SEC_SUMMONS      = "Summons";
    private static final String SEC_MONSTERS     = "Monsters";
    private static final String SEC_LIMIT_BREAKS = "Limit Breaks";

    private static final Color FORMAT_INACTIVE = new Color(0x60, 0x60, 0x60);
    private static final Color FORMAT_S_COLOR  = new Color(0x15, 0x65, 0xC0);
    private static final Color FORMAT_L3_COLOR = new Color(0xE6, 0x51, 0x00);
    private static final Color FORMAT_L6_COLOR = new Color(0x2E, 0x7D, 0x32);
    private static final Color FORMAT_T_COLOR  = new Color(0x6A, 0x1B, 0x9A);

    private static final Color BANNED_FG  = new Color(0xC6, 0x28, 0x28);
    private static final Color LIMITED_FG = new Color(0xE6, 0x51, 0x00);

    /** Sorts serials numerically on the set prefix (e.g. "9-001C" before "10-001H"). */
    private static final java.util.Comparator<Object> SERIAL_ORDER = (a, b) -> {
        String sa = a == null ? "" : a.toString();
        String sb = b == null ? "" : b.toString();
        int da = sa.indexOf('-'), db = sb.indexOf('-');
        if (da > 0 && db > 0) {
            try {
                int na = Integer.parseInt(sa.substring(0, da));
                int nb = Integer.parseInt(sb.substring(0, db));
                if (na != nb) return Integer.compare(na, nb);
            } catch (NumberFormatException ignored) {}
        }
        return sa.compareTo(sb);
    };

    // Native card-image size, deliberately NOT UiScale'd (matching CardBrowser): scaling the
    // preview with the window made it gigantic at taller resolutions (e.g. 1440p) for no
    // fidelity gain, since the source images are 429×600.
    private static final int PREVIEW_W = 429;
    private static final int PREVIEW_H = 600;

    private DeckDatabase db;
    private int selectedDeckId = -1;
    private JButton addBtn;
    private JButton addMaxBtn;
    private Set<String> lbSerials = new HashSet<>();
    private Map<String, String> prCardMap = null;

    // Per-section card lists — persist across collapse/expand so counts are always correct
    private final List<Object[]> deckForwards = new ArrayList<>();
    private final List<Object[]> deckBackups  = new ArrayList<>();
    private final List<Object[]> deckSummons  = new ArrayList<>();
    private final List<Object[]> deckMonsters = new ArrayList<>();
    private final List<Object[]> deckLbs      = new ArrayList<>();
    private final Set<String>    collapsedSections = new HashSet<>();

    // Format legality labels
    private JLabel formatS, formatL3, formatL6, formatT;
    private JLabel banlistWarningIcon;

    private final Banlist banlist = Banlist.get();
    /** Saved decks that break the Standard banlist; drives the My Decks highlight. */
    private final Set<Integer> banlistDeckIds = new HashSet<>();
    /** Each saved deck's Elements (see {@link DeckElements}); drawn as bars before its name in My Decks. */
    private final Map<Integer, Set<ElementColor>> deckElements = new HashMap<>();
    /** What in the open deck breaks the Standard banlist; its serials render in red. */
    private Banlist.Violations standardViolations = Banlist.Violations.NONE;

    /** The window this panel fills: see {@link DeckManager}. */
    private final Window window;

    /** Opens the Deck Manager over {@code parent}. On macOS it returns once the Deck Manager closes. */
    public static void open(JFrame parent) {
        new DeckManager(parent).window.setVisible(true);
    }

    DeckManager(JFrame parent) {
        super(new BorderLayout(4, 4));
        window = windowFor(parent, this);
        window.setSize(UiScale.scale(1600), UiScale.scale(800));
        window.setLocationRelativeTo(parent);
        java.net.URL iconUrl = getClass().getResource("/images/shufflingway.png");
        if (iconUrl != null) window.setIconImage(new javax.swing.ImageIcon(iconUrl).getImage());

        browserModel = new DefaultTableModel(BROWSER_COLUMNS, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };
        deckModel = new DefaultTableModel(DECK_COLUMNS, 0) {
            @Override public boolean isCellEditable(int r, int c) { return false; }
        };

        countLabel = new JLabel(formatCountLabel(0, 0), SwingConstants.RIGHT);
        countLabel.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 8));

        cardImageLabel = new JLabel("Select a card to preview", SwingConstants.CENTER);
        cardImageLabel.setPreferredSize(new Dimension(PREVIEW_W, PREVIEW_H));
        cardImageLabel.setBorder(BorderFactory.createEtchedBorder());
        // The banlist note is the label's text, under the card (see captionPreview).
        cardImageLabel.setVerticalTextPosition(SwingConstants.BOTTOM);
        cardImageLabel.setHorizontalTextPosition(SwingConstants.CENTER);

        JPanel imagePanel = new JPanel(new BorderLayout());
        imagePanel.setPreferredSize(new Dimension(PREVIEW_W + 10, PREVIEW_H));
        imagePanel.add(cardImageLabel, BorderLayout.CENTER);

        add(buildDeckListPanel(), BorderLayout.WEST);
        add(buildCenterSplit(),   BorderLayout.CENTER);
        add(imagePanel,           BorderLayout.EAST);

        // Trim the default width to whole binder columns, so no strip is left beside the last card.
        browserViews.fitWindowToColumns(window, browserViews.columnsThatFit(window));
        window.setLocationRelativeTo(parent);

        // Open DB and load data
        try {
            db = new DeckDatabase();
            lbSerials = db.getLbSerials();
            loadDeckList();
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(parent, "Error opening database:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }

        // Load card browser in the background so the dialog opens immediately
        loadBrowserCards();

        registerKeyboardAction(
                e -> window.dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);

        // The close button disposes the window as Escape does, so both end here.
        window.addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                if (db != null) try { db.close(); } catch (SQLException ignored) {}
                binderView.shutdown();
            }
        });
    }

    /**
     * The window {@code content} fills, disposed when closed: a modal dialog over {@code parent} on
     * macOS, a window of its own everywhere else.
     */
    private static Window windowFor(JFrame parent, JPanel content) {
        if (Platform.MAC) {
            JDialog dialog = new JDialog(parent, TITLE, true);
            dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            dialog.setContentPane(content);
            return dialog;
        }
        JFrame frame = new JFrame(TITLE);
        frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        frame.setContentPane(content);
        return frame;
    }

    /** The window the Deck Manager is in, for the README screenshots. */
    Window window() {
        return window;
    }

    /** A named preconstructed deck definition loaded from the starter decks resource file. */
    private record StarterDeck(String name, LinkedHashMap<String, Integer> cards) {}

    // -------------------------------------------------------------------------
    // Left panel: saved deck list
    // -------------------------------------------------------------------------

    private JPanel buildDeckListPanel() {
        deckList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        // Drag a deck to a gap between two others to move it there; a line marks the gap.
        deckList.setDragEnabled(true);
        deckList.setDropMode(DropMode.INSERT);
        deckList.setTransferHandler(new DeckReorderHandler());
        deckList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean sel, boolean focus) {
                super.getListCellRendererComponent(list, value, index, sel, focus);
                DeckEntry entry = value instanceof DeckEntry d ? d : null;
                Set<ElementColor> elements = entry == null ? null : deckElements.get(entry.id());
                setIcon(elements == null || elements.isEmpty() ? null
                        : new ElementBarsIcon(elements, getFont().getSize()));
                if (entry != null && banlistDeckIds.contains(entry.id())) {
                    // Red text only, as in the card tables; a selected row keeps the selection colours.
                    if (!sel) setForeground(ThemeColors.text(BANNED_FG));
                    setToolTipText("Breaks the Standard banlist");
                } else {
                    setToolTipText(null);
                }
                return this;
            }
        });
        deckList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && !movingDeck) {
                DeckEntry entry = deckList.getSelectedValue();
                if (entry != null) {
                    selectedDeckId = entry.id();
                    loadDeckCards(selectedDeckId);
                }
            }
        });

        JButton newBtn    = new JButton("New");
        JButton renameBtn = new JButton("Rename");
        JButton copyBtn   = new JButton("Copy");
        JButton deleteBtn = new JButton("Delete");

        newBtn.addActionListener(e    -> onNewDeck());
        renameBtn.addActionListener(e -> onRenameDeck());
        copyBtn.addActionListener(e   -> onCopyDeck());
        deleteBtn.addActionListener(e -> onDeleteDeck());

        JButton importBtn = new JButton("Import");
        JButton exportBtn = new JButton("Export");
        importBtn.addActionListener(e -> onImportDeck());
        exportBtn.addActionListener(e -> onExportDeck());

        JPanel mgmtPanel = new JPanel(new GridLayout(2, 2, 4, 4));
        mgmtPanel.add(newBtn);
        mgmtPanel.add(renameBtn);
        mgmtPanel.add(copyBtn);
        mgmtPanel.add(deleteBtn);

        JPanel ioPanel = new JPanel(new GridLayout(1, 2, 4, 4));
        ioPanel.add(importBtn);
        ioPanel.add(exportBtn);

        // ioPanel goes in CENTER, not SOUTH: with nothing in CENTER, BorderLayout puts its vgap both
        // below NORTH and above SOUTH, doubling the space over Import/Export to 8 px against the
        // grid's 4 between the other rows.
        JPanel southPanel = new JPanel(new BorderLayout(0, 4));
        southPanel.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        southPanel.add(mgmtPanel, BorderLayout.NORTH);
        southPanel.add(ioPanel,   BorderLayout.CENTER);

        JLabel title = new JLabel("My Decks", SwingConstants.CENTER);
        title.setFont(title.getFont().deriveFont(Font.BOLD, 13f));

        JButton starterBtn = buildStarterDeckButton();
        starterBtn.addActionListener(e -> onBrowseStarterDecks());
        starterBtn.setToolTipText("Browse Preconstructed Decks");

        JPanel headerPanel = new JPanel(new BorderLayout(4, 0));
        headerPanel.setBorder(BorderFactory.createEmptyBorder(4, 4, 2, 4));
        headerPanel.add(title,      BorderLayout.CENTER);
        headerPanel.add(starterBtn, BorderLayout.EAST);

        JPanel panel = new JPanel(new BorderLayout());
        // Panel width must accommodate the widest button row so labels like
        // "Rename" and "Import" don't clip when the UI is scaled down.
        int mgmtRowW = Math.max(newBtn.getPreferredSize().width, renameBtn.getPreferredSize().width)
                     + Math.max(copyBtn.getPreferredSize().width, deleteBtn.getPreferredSize().width);
        int ioRowW   = importBtn.getPreferredSize().width + exportBtn.getPreferredSize().width;
        int needed   = Math.max(mgmtRowW, ioRowW) + 16; // grid hgap + southPanel border
        panel.setPreferredSize(new Dimension(Math.max(UiScale.scale(200), needed), 0));
        panel.setBorder(BorderFactory.createEtchedBorder());
        panel.add(headerPanel,                  BorderLayout.NORTH);
        panel.add(new JScrollPane(deckList),    BorderLayout.CENTER);
        panel.add(southPanel,                   BorderLayout.SOUTH);
        return panel;
    }

    // -------------------------------------------------------------------------
    // Center: card browser (top) + deck contents (bottom)
    // -------------------------------------------------------------------------

    private JSplitPane buildCenterSplit() {
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT,
                buildBrowserPanel(), buildDeckContentPanel());
        split.setResizeWeight(0.55);
        // Defer divider placement until the dialog is shown and sized
        SwingUtilities.invokeLater(() -> split.setDividerLocation(0.55));
        return split;
    }

    private JPanel buildBrowserPanel() {
        cardTable = new JTable(browserModel) {
            @Override
            public Component prepareRenderer(TableCellRenderer renderer, int row, int col) {
                Component c = super.prepareRenderer(renderer, row, col);
                if (isRowSelected(row)) return c;
                String serial = (String) browserModel.getValueAt(convertRowIndexToModel(row), 0);
                boolean lbCell = lbSerials.contains(serial) && col == 0;
                if (renderer == getDefaultRenderer(Object.class))
                    c.setBackground(lbCell ? LB_BG : getBackground());
                // Set on every cell: a DefaultTableCellRenderer keeps its last foreground.
                c.setForeground(lbCell ? LB_FG
                        : banlist.isBannedInStandard(serial) ? ThemeColors.text(BANNED_FG)
                        : banlist.isLimitedInStandard(serial) ? ThemeColors.text(LIMITED_FG) : getForeground());
                return c;
            }
            @Override
            public String getToolTipText(MouseEvent e) {
                int row = rowAtPoint(e.getPoint());
                int col = columnAtPoint(e.getPoint());
                if (row < 0 || col < 0) return null;
                Object value = getValueAt(row, col);
                if (value == null) return null;
                String text = value.toString();
                if (text.isBlank()) return null;
                int textWidth = getFontMetrics(getFont()).stringWidth(text) + 4;
                return textWidth > getCellRect(row, col, false).width ? text : null;
            }
        };
        cardTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        cardTable.getTableHeader().setReorderingAllowed(false);
        cardTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);

        browserSorter = new TableRowSorter<>(browserModel);
        browserSorter.setComparator(0, SERIAL_ORDER);
        browserSorter.setSortKeys(java.util.List.of(new javax.swing.RowSorter.SortKey(0, javax.swing.SortOrder.ASCENDING)));
        cardTable.setRowSorter(browserSorter);
        // Hide the Card Text column from the view (still searchable via model index 10)
        cardTable.removeColumn(cardTable.getColumnModel().getColumn(10));
        applyBrowserRenderers(cardTable);
        setNarrowColumns(cardTable);
        cardTable.getColumnModel().getColumn(6).setMaxWidth(55);

        cardTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                String serial = browserSelectedSerial();
                if (serial != null) loadCardImageAsync(serial);
            }
        });
        previewSelectionOnClick(cardTable, this::browserSelectedSerial);

        // Search controls
        String[] columnChoices = new String[BROWSER_COLUMNS.length + 1];
        columnChoices[0] = "All Columns";
        System.arraycopy(BROWSER_COLUMNS, 0, columnChoices, 1, BROWSER_COLUMNS.length);

        JComboBox<String> columnDropdown = new JComboBox<>(columnChoices);
        JTextField searchField = new JTextField(20);
        JButton searchButton = new JButton("\uD83D\uDD0D"); // 🔍
        JButton clearButton  = new JButton("✕");

        Runnable doSearch = () -> applyFilter(searchField.getText(), columnDropdown.getSelectedIndex());
        searchButton.addActionListener(e -> doSearch.run());
        clearButton.addActionListener(e -> { searchField.setText(""); browserSorter.setRowFilter(null); });
        searchField.addActionListener(e -> doSearch.run());

        addBtn = new JButton("Add 1 to Deck  ▼");
        addBtn.setEnabled(false);
        addBtn.addActionListener(e -> addSelectedCard());

        addMaxBtn = new JButton("Add Max to Deck");
        addMaxBtn.setEnabled(false);
        addMaxBtn.addActionListener(e -> addMaxOfSelectedCard());
        holdNoKeyboardFocus(addBtn, addMaxBtn);

        // Refresh addMaxBtn label/state when the browser selection changes
        cardTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) refreshAddMaxBtn();
        });

        JPanel searchPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        searchPanel.add(new JLabel("Search:"));
        searchPanel.add(columnDropdown);
        searchPanel.add(searchField);
        searchPanel.add(searchButton);
        searchPanel.add(clearButton);
        searchPanel.add(addBtn);
        searchPanel.add(addMaxBtn);

        // Binder view: the same rows as a grid of cards, sharing the table's selection so the
        // preview and the Add buttons work unchanged.
        CardBinderView.Switchable views = CardBinderView.around(cardTable, 0, 1, 3);
        browserViews = views;
        binderView = views.binder();
        previewSelectionOnClick(binderView, this::browserSelectedSerial);

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder("Card Browser"));
        panel.add(views.barWithToggle(searchPanel), BorderLayout.NORTH);
        panel.add(views.content(),                  BorderLayout.CENTER);
        return panel;
    }

    private JPanel buildDeckContentPanel() {
        deckTable = new JTable(deckModel) {
            @Override
            public Component prepareRenderer(TableCellRenderer renderer, int row, int col) {
                if (isHeaderRow(row)) {
                    JLabel lbl = new JLabel(col == 2 ? (String) deckModel.getValueAt(row, 2) : "");
                    lbl.setBackground(SECTION_HDR_BG);
                    lbl.setForeground(SECTION_HDR_FG);
                    lbl.setOpaque(true);
                    lbl.setFont(getFont().deriveFont(Font.BOLD));
                    lbl.setBorder(BorderFactory.createEmptyBorder(0, col == 2 ? 6 : 0, 0, 0));
                    return lbl;
                }
                Component c = super.prepareRenderer(renderer, row, col);
                if (isRowSelected(row)) return c;
                String serial = (String) deckModel.getValueAt(row, 1);
                boolean lbCell = lbSerials.contains(serial) && col == 1;
                boolean breaksBanlist = standardViolations.flags(serial);
                if (renderer == getDefaultRenderer(Object.class))
                    c.setBackground(lbCell ? LB_BG : getBackground());
                // Set on every cell: a DefaultTableCellRenderer keeps its last foreground.
                c.setForeground(lbCell ? LB_FG
                        : breaksBanlist ? ThemeColors.text(BANNED_FG)
                        : banlist.isLimitedInStandard(serial) ? ThemeColors.text(LIMITED_FG) : getForeground());
                return c;
            }
            @Override
            public void changeSelection(int row, int col, boolean toggle, boolean extend) {
                if (!isHeaderRow(row)) super.changeSelection(row, col, toggle, extend);
            }
            @Override
            public void paint(java.awt.Graphics g) {
                super.paint(g);
                // Draw vertical grid lines only for non-header rows
                g.setColor(getGridColor());
                for (int col = 0; col < getColumnCount() - 1; col++) {
                    for (int row = 0; row < getRowCount(); row++) {
                        if (isHeaderRow(row)) continue;
                        java.awt.Rectangle r = getCellRect(row, col, true);
                        int lineX = r.x + r.width - 1;
                        g.drawLine(lineX, r.y, lineX, r.y + r.height - 1);
                    }
                }
            }
            @Override
            public String getToolTipText(MouseEvent e) {
                int row = rowAtPoint(e.getPoint());
                int col = columnAtPoint(e.getPoint());
                if (row < 0 || col < 0) return null;
                Object value = getValueAt(row, col);
                if (value == null) return null;
                String text = value.toString();
                if (text.isBlank()) return null;
                int textWidth = getFontMetrics(getFont()).stringWidth(text) + 4;
                return textWidth > getCellRect(row, col, false).width ? text : null;
            }
        };
        deckTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        deckTable.getTableHeader().setReorderingAllowed(false);
        deckTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        deckTable.setShowVerticalLines(false);
        deckTable.setIntercellSpacing(new Dimension(0, 1));
        applyDeckRenderers(deckTable);
        setDeckNarrowColumns(deckTable);

        deckTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                String serial = deckSelectedSerial();
                if (serial != null) loadCardImageAsync(serial);
            }
        });
        previewSelectionOnClick(deckTable, this::deckSelectedSerial);

        JButton removeBtn    = new JButton("Remove 1 from Deck  ✕");
        JButton removeAllBtn = new JButton("Remove All From Deck");
        holdNoKeyboardFocus(removeBtn, removeAllBtn);
        removeBtn.setEnabled(false);
        removeAllBtn.setEnabled(false);

        removeBtn.addActionListener(e -> removeSelectedCard());
        removeAllBtn.addActionListener(e -> removeAllOfSelectedCard());

        deckTable.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                int row = deckTable.rowAtPoint(e.getPoint());
                if (row >= 0 && isHeaderRow(row)) {
                    if (e.getClickCount() == 1) {
                        String label = (String) deckModel.getValueAt(row, 2);
                        String name  = label.substring(2); // strip "▶ " or "▼ "
                        int paren = name.lastIndexOf(" (");
                        if (paren >= 0) name = name.substring(0, paren); // strip " (N)"
                        if (collapsedSections.contains(name)) collapsedSections.remove(name);
                        else collapsedSections.add(name);
                        rebuildDeckModel();
                    }
                }
            }
        });

        // Enable/disable remove buttons based on selection and Qty
        deckTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                int row = deckTable.getSelectedRow();
                if (row >= 0 && !isHeaderRow(row)) {
                    Integer qty = (Integer) deckModel.getValueAt(row, 0);
                    removeBtn.setEnabled(true);
                    removeAllBtn.setEnabled(qty != null && qty > 1);
                } else {
                    removeBtn.setEnabled(false);
                    removeAllBtn.setEnabled(false);
                }
            }
        });

        formatS  = makeFormatLabel("S",  "Standard Constructed");
        formatL3 = makeFormatLabel("L3", "L3 Constructed");
        formatL6 = makeFormatLabel("L6", "L6 Constructed");
        formatT  = makeFormatLabel("T",  "Title");

        JButton collapseAllBtn = new JButton("Collapse All");
        JButton expandAllBtn   = new JButton("Expand All");
        collapseAllBtn.addActionListener(e -> {
            collapsedSections.addAll(List.of(SEC_FORWARDS, SEC_BACKUPS, SEC_SUMMONS, SEC_MONSTERS, SEC_LIMIT_BREAKS));
            rebuildDeckModel();
        });
        expandAllBtn.addActionListener(e -> {
            collapsedSections.clear();
            rebuildDeckModel();
        });

        JPanel removePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        removePanel.add(removeBtn);
        removePanel.add(removeAllBtn);
        removePanel.add(collapseAllBtn);
        removePanel.add(expandAllBtn);

        JLabel formatsLabel = new JLabel("Formats:");
        banlistWarningIcon = new JLabel(new WarningIcon(formatsLabel.getFontMetrics(formatsLabel.getFont()).getHeight()));
        banlistWarningIcon.setVisible(false);

        JPanel formatPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4));
        formatPanel.add(banlistWarningIcon);
        formatPanel.add(formatsLabel);
        formatPanel.add(formatS);
        formatPanel.add(formatL3);
        formatPanel.add(formatL6);
        formatPanel.add(formatT);

        JPanel btnPanel = new JPanel(new BorderLayout());
        btnPanel.add(removePanel, BorderLayout.WEST);
        btnPanel.add(formatPanel, BorderLayout.EAST);

        // The charts on the left, the card count on the right, each in the flow it always sat in.
        JPanel chartsPanel = new JPanel(new FlowLayout(FlowLayout.LEFT));
        chartsPanel.add(chartsButton);
        // Buy Deck: opens TCGplayer's Mass Entry with this deck's cards, Limit Break deck included,
        // through the affiliate link, with the commission disclosure beside it in the tooltip.
        // Commented out until Shufflingway is in TCGplayer's affiliate programme and
        // TcgPlayer.affiliate wraps its links. The link itself was checked in a browser.
        // JButton buyDeckBtn = new JButton("Buy Deck");
        // buyDeckBtn.setIcon(new CartIcon(buyDeckBtn.getFontMetrics(buyDeckBtn.getFont()).getHeight()));
        // buyDeckBtn.setToolTipText("<html>Open this deck's cards on TCGplayer<br>"
        //         + TcgPlayer.DISCLOSURE + "</html>");
        // buyDeckBtn.addActionListener(e -> {
        //     List<Object[]> cards = new ArrayList<>();
        //     for (List<Object[]> group : allDeckGroups()) cards.addAll(group);
        //     if (cards.isEmpty()) {
        //         JOptionPane.showMessageDialog(this, "Add some cards to the deck first.");
        //         return;
        //     }
        //     Browser.open(TcgPlayer.deckUrl(cards));
        // });
        // chartsPanel.add(buyDeckBtn);
        JPanel countPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        countPanel.add(countLabel);
        JPanel btnLabelsPanel = new JPanel(new BorderLayout());
        btnLabelsPanel.add(chartsPanel, BorderLayout.WEST);
        btnLabelsPanel.add(countPanel,  BorderLayout.EAST);

        JPanel panel = new JPanel(new BorderLayout());
        panel.setBorder(BorderFactory.createTitledBorder("Deck Contents"));
        panel.add(btnPanel,                   BorderLayout.NORTH);
        panel.add(new JScrollPane(deckTable), BorderLayout.CENTER);
        panel.add(btnLabelsPanel,             BorderLayout.SOUTH);
        return panel;
    }

    // -------------------------------------------------------------------------
    // Card browser loading
    // -------------------------------------------------------------------------

    private void loadBrowserCards() {
        new SwingWorker<List<Object[]>, Void>() {
            @Override
            protected List<Object[]> doInBackground() throws Exception {
                return db.getAllCards();
            }
            @Override
            protected void done() {
                try {
                    for (Object[] row : get()) browserModel.addRow(row);
                } catch (InterruptedException | ExecutionException e) {
                    JOptionPane.showMessageDialog(DeckManager.this,
                            "Error loading card browser:\n" + e.getMessage(),
                            "Database Error", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private void applyFilter(String text, int columnDropdownIndex) {
        if (text == null || text.isBlank()) {
            browserSorter.setRowFilter(null);
        } else {
            String regex = "(?i)" + Pattern.quote(text.trim());
            if (columnDropdownIndex == 0) {
                browserSorter.setRowFilter(RowFilter.regexFilter(regex));
            } else {
                browserSorter.setRowFilter(RowFilter.regexFilter(regex, columnDropdownIndex - 1));
            }
        }
    }

    // -------------------------------------------------------------------------
    // Cell renderers (mirroring CardBrowser style)
    // -------------------------------------------------------------------------

    private void applyBrowserRenderers(JTable table) {
        // Grey out Job (7) and Category 2 (9) when empty
        DefaultTableCellRenderer greyIfEmpty = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(
                    JTable t, Object value, boolean sel, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(t, value, sel, focus, row, col);
                // A selected cell keeps the selection colours super just set, as every other column's does.
                if (!sel)
                    setBackground(value == null || value.toString().isBlank()
                            ? ThemeColors.emptyCell(t) : t.getBackground());
                return this;
            }
        };
        for (int col : new int[]{7, 9})
            table.getColumnModel().getColumn(col).setCellRenderer(greyIfEmpty);

        // Grey out Power (5) when 0 or null
        table.getColumnModel().getColumn(5).setCellRenderer(powerRenderer());
        table.getColumnModel().getColumn(3).setCellRenderer(ElementBarsIcon.columnRenderer());
    }

    private void applyDeckRenderers(JTable table) {
        // Grey out Power (6) when 0 or null
        table.getColumnModel().getColumn(6).setCellRenderer(powerRenderer());
        table.getColumnModel().getColumn(4).setCellRenderer(ElementBarsIcon.columnRenderer());
        // Grey out Job (7) and Category 2 (9) when empty
        DefaultTableCellRenderer greyIfEmpty = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(
                    JTable t, Object value, boolean sel, boolean focus, int row, int col) {
                super.getTableCellRendererComponent(t, value, sel, focus, row, col);
                // A selected cell keeps the selection colours super just set, as every other column's does.
                if (!sel)
                    setBackground(value == null || value.toString().isBlank()
                            ? ThemeColors.emptyCell(t) : t.getBackground());
                return this;
            }
        };
        table.getColumnModel().getColumn(7).setCellRenderer(greyIfEmpty);
        table.getColumnModel().getColumn(9).setCellRenderer(greyIfEmpty);
    }

    private DefaultTableCellRenderer powerRenderer() {
        return new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(
                    JTable t, Object value, boolean sel, boolean focus, int row, int col) {
                boolean empty = value == null || Integer.valueOf(0).equals(value);
                super.getTableCellRendererComponent(t, empty ? null : value, sel, focus, row, col);
                if (!sel) setBackground(empty ? ThemeColors.emptyCell(t) : t.getBackground());
                return this;
            }
        };
    }

    // -------------------------------------------------------------------------
    // Deck list operations
    // -------------------------------------------------------------------------

    private void loadDeckList() throws SQLException {
        int prevId = selectedDeckId;
        deckListModel.clear();
        banlistDeckIds.clear();
        deckElements.clear();
        for (DeckEntry entry : db.getDecks()) {
            deckListModel.addElement(entry);
            List<Object[]> rows = db.getDeckCards(entry.id());
            if (!banlist.check(Banlist.STANDARD, Banlist.fromDeckRows(rows)).isEmpty())
                banlistDeckIds.add(entry.id());
            deckElements.put(entry.id(), DeckElements.of(rows, lbSerials));
        }
        // Restore selection if the deck still exists
        for (int i = 0; i < deckListModel.size(); i++) {
            if (deckListModel.get(i).id() == prevId) {
                deckList.setSelectedIndex(i);
                return;
            }
        }
    }

    /**
     * What a deck dragged in the list carries: its id, under a flavor nothing else offers and
     * nothing else accepts — so it cannot be dropped as text into the search field, say.
     */
    private record DeckDrag(int deckId) implements Transferable {
        static final DataFlavor FLAVOR = new DataFlavor(Integer.class, "Deck");

        @Override public DataFlavor[] getTransferDataFlavors() { return new DataFlavor[] { FLAVOR }; }
        @Override public boolean isDataFlavorSupported(DataFlavor f) { return FLAVOR.equals(f); }
        @Override public Object getTransferData(DataFlavor f) throws UnsupportedFlavorException {
            if (!isDataFlavorSupported(f)) throw new UnsupportedFlavorException(f);
            return deckId;
        }
    }

    /** Drag-and-drop reordering of the deck list: a deck dropped on a gap moves there. */
    private final class DeckReorderHandler extends TransferHandler {
        @Override public int getSourceActions(JComponent c) { return MOVE; }

        /**
         * Nothing goes to the clipboard. The list's Ctrl+X is Swing's cut, which exports whatever a
         * drag would, and a deck move is nothing anything can paste: it would only wipe what the
         * player had copied. A drag does not come through here.
         */
        @Override public void exportToClipboard(JComponent c, Clipboard clip, int action) {}

        @Override protected Transferable createTransferable(JComponent c) {
            DeckEntry entry = deckList.getSelectedValue();
            return entry == null ? null : new DeckDrag(entry.id());
        }

        @Override public boolean canImport(TransferSupport support) {
            return support.isDrop() && support.isDataFlavorSupported(DeckDrag.FLAVOR);
        }

        @Override public boolean importData(TransferSupport support) {
            if (!canImport(support)) return false;
            int deckId;
            try {
                deckId = (Integer) support.getTransferable().getTransferData(DeckDrag.FLAVOR);
            } catch (UnsupportedFlavorException | IOException e) {
                return false;
            }
            return moveDeck(deckId, ((JList.DropLocation) support.getDropLocation()).getIndex());
        }
    }

    /**
     * Moves deck {@code deckId} to {@code gap} — a position between rows, 0 above the first and
     * the list's size below the last — and saves the new order. The selection stays on the deck
     * it was on, which is not reloaded: moving a deck changes nothing in it.
     *
     * @return whether the deck moved; the gaps either side of it are where it already is
     */
    private boolean moveDeck(int deckId, int gap) {
        int from = -1;
        for (int i = 0; i < deckListModel.size(); i++)
            if (deckListModel.get(i).id() == deckId) { from = i; break; }
        if (from < 0 || gap < 0 || gap > deckListModel.size()) return false;
        int to = gap > from ? gap - 1 : gap;
        if (to == from) return false;

        DeckEntry selected = deckList.getSelectedValue();
        movingDeck = true;
        try {
            deckListModel.add(to, deckListModel.remove(from));
            if (selected != null) deckList.setSelectedValue(selected, true);
        } finally {
            movingDeck = false;
        }

        List<Integer> order = new ArrayList<>(deckListModel.size());
        for (int i = 0; i < deckListModel.size(); i++) order.add(deckListModel.get(i).id());
        try {
            db.reorderDecks(order);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error saving the deck order:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
            // Back to the order the database holds, rather than one shown but never saved.
            try { loadDeckList(); } catch (SQLException ignored) {}
        }
        return true;
    }

    private void loadDeckCards(int deckId) {
        clearDeckGroups();
        try {
            List<Object[]> rows = db.getDeckCards(deckId);
            for (Object[] row : rows) {
                if (lbSerials.contains((String) row[1])) { deckLbs.add(row); continue; }
                switch ((String) row[3]) {
                    case "Forward" -> deckForwards.add(row);
                    case "Backup"  -> deckBackups.add(row);
                    case "Summon"  -> deckSummons.add(row);
                    case "Monster" -> deckMonsters.add(row);
                    default        -> deckForwards.add(row);
                }
            }
            java.util.Comparator<Object[]> bySerial =
                    (a, b) -> SERIAL_ORDER.compare((String) a[1], (String) b[1]);
            deckForwards.sort(bySerial); deckBackups.sort(bySerial);
            deckSummons.sort(bySerial);  deckMonsters.sort(bySerial); deckLbs.sort(bySerial);
            rebuildDeckModel();
            refreshListedElements(deckId, rows);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error loading deck:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
        refreshAddMaxBtn();
        refreshFormatLegality();
    }

    /**
     * A preconstructed deck's Elements, as {@link DeckElements} reads a saved deck's. Its serials
     * are resolved the way {@link #importDeckFromSerials} resolves them, so the bars show the deck
     * an import would create.
     */
    private EnumSet<ElementColor> starterDeckElements(StarterDeck deck) throws SQLException {
        EnumSet<ElementColor> out = EnumSet.noneOf(ElementColor.class);
        for (String serial : deck.cards().keySet()) {
            String canonical = canonicalSerial(serial);
            if (canonical == null || lbSerials.contains(canonical)) continue;
            DeckCardDetail card = db.getCardDetailBySerial(canonical);
            if (card != null) DeckElements.addCard(out, card.element());
        }
        return out;
    }

    /** Re-reads an edited deck's Elements, repainting My Decks when its bars change. */
    private void refreshListedElements(int deckId, List<Object[]> rows) {
        EnumSet<ElementColor> now = DeckElements.of(rows, lbSerials);
        if (!now.equals(deckElements.put(deckId, now))) deckList.repaint();
    }

    private void rebuildDeckModel() {
        deckModel.setRowCount(0);
        addSection(SEC_FORWARDS,     deckForwards);
        addSection(SEC_BACKUPS,      deckBackups);
        addSection(SEC_SUMMONS,      deckSummons);
        addSection(SEC_MONSTERS,     deckMonsters);
        addSection(SEC_LIMIT_BREAKS, deckLbs);
        int fwd = sumQty(deckForwards), bak = sumQty(deckBackups),
            sum = sumQty(deckSummons),  mon = sumQty(deckMonsters), lb = sumQty(deckLbs);
        updateCountLabel(fwd + bak + sum + mon, lb);
        // The main deck only: Limit Break cards are a deck of their own.
        List<Object[]> main = new ArrayList<>();
        for (List<Object[]> group : List.of(deckForwards, deckBackups, deckSummons, deckMonsters)) main.addAll(group);
        chartsButton.setStats(DeckStats.of(main));
    }

    private void addSection(String name, List<Object[]> rows) {
        if (rows.isEmpty()) return;
        boolean collapsed = collapsedSections.contains(name);
        String label = (collapsed ? "▶ " : "▼ ") + name + " (" + sumQty(rows) + ")";
        deckModel.addRow(makeSectionHeader(label));
        if (!collapsed) {
            for (Object[] r : rows) deckModel.addRow(r);
        }
    }

    private static int sumQty(List<Object[]> rows) {
        int total = 0;
        for (Object[] r : rows) total += (Integer) r[0];
        return total;
    }

    private List<List<Object[]>> allDeckGroups() {
        return List.of(deckForwards, deckBackups, deckSummons, deckMonsters, deckLbs);
    }

    private void clearDeckGroups() {
        deckForwards.clear(); deckBackups.clear(); deckSummons.clear();
        deckMonsters.clear(); deckLbs.clear();
    }

    private void updateCountLabel(int mainTotal, int lbTotal) {
        countLabel.setText(formatCountLabel(mainTotal, lbTotal));
    }

    private static String formatCountLabel(int mainTotal, int lbTotal) {
        return mainTotal + " / " + MAX_DECK_SIZE + " cards"
                + "  (+" + lbTotal + "/" + MAX_LB_DECK_SIZE + " LB)";
    }

    private void onNewDeck() {
        String name = JOptionPane.showInputDialog(this, "Enter deck name:", "New Deck", JOptionPane.PLAIN_MESSAGE);
        if (name == null || name.isBlank()) return;
        try {
            int id = db.createDeck(name.trim());
            loadDeckList();
            selectDeckById(id);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error creating deck:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void onRenameDeck() {
        DeckEntry entry = deckList.getSelectedValue();
        if (entry == null) { JOptionPane.showMessageDialog(this, "Select a deck to rename."); return; }
        String name = (String) JOptionPane.showInputDialog(this, "Enter new name:", "Rename Deck",
                JOptionPane.PLAIN_MESSAGE, null, null, entry.name());
        if (name == null || name.isBlank()) return;
        try {
            db.renameDeck(entry.id(), name.trim());
            loadDeckList();
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error renaming deck:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void onCopyDeck() {
        DeckEntry entry = deckList.getSelectedValue();
        if (entry == null) { JOptionPane.showMessageDialog(this, "Select a deck to copy."); return; }
        String name = (String) JOptionPane.showInputDialog(this, "Enter name for copy:", "Copy Deck",
                JOptionPane.PLAIN_MESSAGE, null, null, entry.name() + " (Copy)");
        if (name == null || name.isBlank()) return;
        try {
            int newId = db.copyDeck(entry.id(), name.trim());
            loadDeckList();
            selectDeckById(newId);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error copying deck:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void onDeleteDeck() {
        DeckEntry entry = deckList.getSelectedValue();
        if (entry == null) { JOptionPane.showMessageDialog(this, "Select a deck to delete."); return; }
        int confirm = JOptionPane.showConfirmDialog(this,
                "Delete \"" + entry.name() + "\"? This cannot be undone.",
                "Delete Deck", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
        if (confirm != JOptionPane.YES_OPTION) return;
        try {
            db.deleteDeck(entry.id());
            selectedDeckId = -1;
            clearDeckGroups();
            deckModel.setRowCount(0);
            countLabel.setText(formatCountLabel(0, 0));
            chartsButton.setStats(DeckStats.EMPTY);
            refreshFormatLegality();
            loadDeckList();
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error deleting deck:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void selectDeckById(int id) {
        for (int i = 0; i < deckListModel.size(); i++) {
            if (deckListModel.get(i).id() == id) {
                deckList.setSelectedIndex(i);
                return;
            }
        }
    }

    // -------------------------------------------------------------------------
    // Add / remove cards in the selected deck
    // -------------------------------------------------------------------------

    /**
     * Keeps {@code buttons} from taking keyboard focus when clicked. A focused button is pressed
     * again by Space (and by Enter under FlatLaf), so a stray key after "Add 1 to Deck" would add a
     * second copy. A click still works; the keyboard simply never lands on them.
     */
    private static void holdNoKeyboardFocus(JButton... buttons) {
        for (JButton b : buttons) b.setFocusable(false);
    }

    private void addSelectedCard() {
        // No deck to add to: nothing happens, the way the Add buttons are disabled.
        if (selectedDeckId < 0) return;
        int viewRow = cardTable.getSelectedRow();
        if (viewRow < 0) return;
        int modelRow = cardTable.convertRowIndexToModel(viewRow);
        String serial = (String) browserModel.getValueAt(modelRow, 0);

        boolean isLb  = lbSerials.contains(serial);
        int current   = getCardCountInDeck(serial);

        if (getCombinedCardCountInDeck(serial) >= MAX_COPIES) return;
        if (isLb && getLbDeckTotal() >= MAX_LB_DECK_SIZE) {
            JOptionPane.showMessageDialog(this,
                    "LB deck is already at " + MAX_LB_DECK_SIZE + " cards.");
            return;
        }
        if (!isLb && getMainDeckTotal() >= MAX_DECK_SIZE) {
            JOptionPane.showMessageDialog(this,
                    "Main deck is already at " + MAX_DECK_SIZE + " cards.");
            return;
        }

        try {
            db.setCardCount(selectedDeckId, serial, current + 1);
            loadDeckCards(selectedDeckId);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error adding card:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void addMaxOfSelectedCard() {
        if (selectedDeckId < 0) return;
        int viewRow = cardTable.getSelectedRow();
        if (viewRow < 0) return;
        int modelRow = cardTable.convertRowIndexToModel(viewRow);
        String serial = (String) browserModel.getValueAt(modelRow, 0);
        int toAdd = computeMaxAddable(serial);
        if (toAdd <= 0) return;
        int current = getCardCountInDeck(serial);
        try {
            db.setCardCount(selectedDeckId, serial, current + toAdd);
            loadDeckCards(selectedDeckId);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error adding cards:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Returns how many more copies of the browser-selected card can still be added. */
    private int computeMaxAddable(String serial) {
        if (selectedDeckId < 0) return 0;
        boolean isLb = lbSerials.contains(serial);
        int current  = getCombinedCardCountInDeck(serial);
        int byLimit  = MAX_COPIES - current;
        int byZone   = isLb ? MAX_LB_DECK_SIZE - getLbDeckTotal()
                            : MAX_DECK_SIZE    - getMainDeckTotal();
        return Math.max(0, Math.min(byLimit, byZone));
    }

    /** Updates the label and enabled state of the Add 1 and Add Max buttons based on the current browser selection. */
    private void refreshAddMaxBtn() {
        if (addMaxBtn == null) return;
        int viewRow = cardTable == null ? -1 : cardTable.getSelectedRow();
        if (viewRow < 0 || selectedDeckId < 0) {
            if (addBtn != null) addBtn.setEnabled(false);
            addMaxBtn.setText("Add Max to Deck");
            addMaxBtn.setEnabled(false);
            return;
        }
        int modelRow = cardTable.convertRowIndexToModel(viewRow);
        String serial = (String) browserModel.getValueAt(modelRow, 0);
        int max = computeMaxAddable(serial);
        if (addBtn != null) addBtn.setEnabled(max > 0);
        addMaxBtn.setText("Add " + max + " to Deck");
        addMaxBtn.setEnabled(max > 1);
    }

    private void removeSelectedCard() {
        if (selectedDeckId < 0) return;
        int viewRow = deckTable.getSelectedRow();
        if (viewRow < 0 || isHeaderRow(viewRow)) return;
        String serial = (String) deckModel.getValueAt(viewRow, 1);
        int count     = (Integer) deckModel.getValueAt(viewRow, 0);

        try {
            db.setCardCount(selectedDeckId, serial, count - 1);
            loadDeckCards(selectedDeckId);
            restoreSelection(serial, viewRow);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error removing card:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /** Re-selects the row with the given serial after a reload, or the nearest row if it was removed. */
    private void restoreSelection(String serial, int fallbackViewRow) {
        for (int i = 0; i < deckModel.getRowCount(); i++) {
            if (serial.equals(deckModel.getValueAt(i, 1))) {
                deckTable.setRowSelectionInterval(i, i);
                return;
            }
        }
        // Card was fully removed — select the row that shifted into its position, or the last row
        int target = Math.min(fallbackViewRow, deckModel.getRowCount() - 1);
        if (target >= 0) deckTable.setRowSelectionInterval(target, target);
    }

    private void removeAllOfSelectedCard() {
        if (selectedDeckId < 0) return;
        int viewRow = deckTable.getSelectedRow();
        if (viewRow < 0 || isHeaderRow(viewRow)) return;
        String serial = (String) deckModel.getValueAt(viewRow, 1);

        try {
            db.setCardCount(selectedDeckId, serial, 0);
            loadDeckCards(selectedDeckId);
            restoreSelection(serial, viewRow);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error removing card:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    // -------------------------------------------------------------------------
    // Deck count helpers (read from in-memory model to avoid extra DB queries)
    // -------------------------------------------------------------------------

    private int getCardCountInDeck(String serial) {
        for (List<Object[]> group : allDeckGroups())
            for (Object[] r : group)
                if (serial.equals(r[1])) return (Integer) r[0];
        return 0;
    }

    /** Splits a serial on '/' and returns the trimmed components. */
    private static Set<String> splitSerial(String serial) {
        Set<String> parts = new java.util.HashSet<>();
        for (String part : serial.split("/"))
            parts.add(part.trim());
        return parts;
    }

    /**
     * Returns the total copies in the deck for a card identity, summing all deck entries
     * whose serial shares at least one component with the given serial after splitting on '/'.
     * This ensures dual-serial cards like "23-007C / 15-007C" are counted against "15-007C".
     */
    private int getCombinedCardCountInDeck(String serial) {
        Set<String> incoming = splitSerial(serial);
        int total = 0;
        for (List<Object[]> group : allDeckGroups()) {
            for (Object[] r : group) {
                for (String part : splitSerial((String) r[1])) {
                    if (incoming.contains(part)) { total += (Integer) r[0]; break; }
                }
            }
        }
        return total;
    }

    private int getMainDeckTotal() {
        return sumQty(deckForwards) + sumQty(deckBackups) + sumQty(deckSummons) + sumQty(deckMonsters);
    }

    private int getLbDeckTotal() {
        return sumQty(deckLbs);
    }

    // -------------------------------------------------------------------------
    // Deck Format Legality
    // -------------------------------------------------------------------------

    private void applyFormatState(JLabel lbl, boolean legal, Color activeColor) {
        lbl.setForeground(ThemeColors.text(legal ? activeColor : FORMAT_INACTIVE));
        lbl.setFont(lbl.getFont().deriveFont(legal ? Font.BOLD : Font.PLAIN));
    }

    private JLabel makeFormatLabel(String text, String tooltip) {
        JLabel lbl = new JLabel(text);
        lbl.setToolTipText(tooltip);
        lbl.setForeground(ThemeColors.text(FORMAT_INACTIVE));
        return lbl;
    }

    private void refreshFormatLegality() {
        if (formatS == null) return;

        int mainTotal = getMainDeckTotal();

        // Standard: exactly 50 main deck cards and nothing that breaks the banlist
        List<Object[]> deckRows = new ArrayList<>();
        Map<String, String> deckNames = new HashMap<>();
        for (List<Object[]> group : allDeckGroups()) {
            for (Object[] r : group) {
                deckRows.add(r);
                deckNames.put((String) r[1], (String) r[2]);
            }
        }
        standardViolations = banlist.check(Banlist.STANDARD, Banlist.fromDeckRows(deckRows));
        boolean breaksBanlist = !standardViolations.isEmpty();
        String warning = breaksBanlist ? standardBanlistWarning(standardViolations, deckNames) : null;
        boolean legalS = (mainTotal == MAX_DECK_SIZE) && !breaksBanlist;
        banlistWarningIcon.setVisible(breaksBanlist);
        banlistWarningIcon.setToolTipText(warning);
        deckTable.repaint();
        if (selectedDeckId >= 0) {
            boolean changed = breaksBanlist ? banlistDeckIds.add(selectedDeckId)
                                            : banlistDeckIds.remove(selectedDeckId);
            if (changed) deckList.repaint();
        }

        // Find the highest numeric set prefix across the entire card pool
        int maxPrefix = computeMaxGlobalSetPrefix();

        // L3 / L6: every card from the latest N sets or PR-, under each format's own banlist
        // section — not Standard's. Both are empty today, so neither bans anything.
        List<String> deckSerials = new ArrayList<>();
        for (Object[] r : deckRows) deckSerials.add((String) r[1]);
        List<Banlist.DeckCard> deckCards = Banlist.fromDeckRows(deckRows);
        boolean legalL3 = mainTotal == MAX_DECK_SIZE && DeckFormat.L3.setsAllow(deckSerials, maxPrefix)
                && banlist.check(DeckFormat.L3.banlistName(), deckCards).isEmpty();
        boolean legalL6 = mainTotal == MAX_DECK_SIZE && DeckFormat.L6.setsAllow(deckSerials, maxPrefix)
                && banlist.check(DeckFormat.L6.banlistName(), deckCards).isEmpty();

        // Title: its own construction rules and its own banlist section, over a 50-card main deck.
        TitleRules.Verdict title = TitleRules.check(TitleRules.fromDeckRows(deckRows, lbSerials));
        boolean titleBanned = !banlist.check(DeckFormat.TITLE.banlistName(), deckCards).isEmpty();
        boolean legalT = mainTotal == MAX_DECK_SIZE && title.legal() && !titleBanned;
        formatT.setToolTipText(legalT ? "Title — category " + title.category()
                : "Title: " + (mainTotal != MAX_DECK_SIZE ? "needs exactly 50 main deck cards"
                        : !title.legal() ? title.reason() : "breaks the Title banlist"));

        applyFormatState(formatS,   legalS,  FORMAT_S_COLOR);
        applyFormatState(formatL3,  legalL3, FORMAT_L3_COLOR);
        applyFormatState(formatL6,  legalL6, FORMAT_L6_COLOR);
        applyFormatState(formatT,   legalT,  FORMAT_T_COLOR);
    }

    /** Returns the highest numeric set prefix found in the card browser model (the global card pool). */
    private int computeMaxGlobalSetPrefix() {
        int max = 0;
        for (int i = 0; i < browserModel.getRowCount(); i++) {
            int p = DeckFormat.latestSet((String) browserModel.getValueAt(i, 0));
            if (p > max) max = p;
        }
        return max;
    }

    /**
     * The warning-icon tooltip listing what in the open deck breaks the Standard banlist: banned
     * cards, then restricted cards over their limit grouped by that limit, then each broken name
     * limit with the cards counted against it.
     */
    private static String standardBanlistWarning(Banlist.Violations v, Map<String, String> names) {
        List<String> sections = new ArrayList<>();
        if (!v.banned().isEmpty())
            sections.add("Banned in Standard:<br>" + cardList(v.banned(), names));
        Map<Integer, List<String>> restrictedByLimit = new TreeMap<>();
        v.overRestricted().forEach((serial, limit) ->
                restrictedByLimit.computeIfAbsent(limit, k -> new ArrayList<>()).add(serial));
        restrictedByLimit.forEach((limit, serials) -> sections.add(
                "Restricted to " + limit + " in Standard:<br>" + cardList(serials, names)));
        v.overNameLimit().forEach((rule, serials) -> sections.add(
                "Limited to " + rule.limit() + " named " + rule.describeNames() + " in Standard:<br>"
                + cardList(serials, names)));
        return "<html>" + String.join("<br><br>", sections) + "</html>";
    }

    /** "Name (serial)" per line, for a warning tooltip. */
    private static String cardList(Collection<String> serials, Map<String, String> names) {
        List<String> lines = new ArrayList<>();
        for (String serial : serials) lines.add(names.get(serial) + " (" + serial + ")");
        return String.join("<br>", lines);
    }

    /** A yellow warning triangle sized to sit beside a line of text. */
    private static final class WarningIcon implements Icon {
        private static final Color FILL    = new Color(0xFF, 0xC1, 0x07);
        private static final Color OUTLINE = new Color(0x8D, 0x6E, 0x00);
        private final int size;

        WarningIcon(int size) { this.size = Math.max(12, size); }

        @Override public int getIconWidth()  { return size; }
        @Override public int getIconHeight() { return size; }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.translate(x, y);
                int s = size - 1;
                Polygon tri = new Polygon(new int[]{s / 2, s, 0}, new int[]{0, s, s}, 3);
                g2.setColor(FILL);
                g2.fillPolygon(tri);
                g2.setColor(OUTLINE);
                g2.drawPolygon(tri);
                g2.setColor(Color.BLACK);
                g2.setFont(c.getFont().deriveFont(Font.BOLD, size * 0.7f));
                FontMetrics fm = g2.getFontMetrics();
                g2.drawString("!", (size - fm.stringWidth("!")) / 2f, s - size * 0.12f);
            } finally {
                g2.dispose();
            }
        }
    }

    // -------------------------------------------------------------------------
    // PR card map (promo reprints not in the API)
    // -------------------------------------------------------------------------

    private Map<String, String> getPrCardMap() {
        if (prCardMap != null) return prCardMap;
        prCardMap = new HashMap<>();
        try (InputStream is = getClass().getResourceAsStream("/data/pr_cards.txt")) {
            if (is == null) return prCardMap;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is))) {
                String line;
                while ((line = br.readLine()) != null) {
                    int slash = line.indexOf('/');
                    if (slash > 0) {
                        String pr  = line.substring(0, slash).trim();
                        String ser = line.substring(slash + 1).trim();
                        if (!pr.isEmpty() && !ser.isEmpty()) prCardMap.put(pr, ser);
                    }
                }
            }
        } catch (IOException ignored) {}
        return prCardMap;
    }

    // -------------------------------------------------------------------------
    // Import / Export
    // -------------------------------------------------------------------------

    private void onImportDeck() {
        JTextArea textArea = new JTextArea(16, 50);
        textArea.setLineWrap(true);
        textArea.setWrapStyleWord(true);
        textArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

        int result = JOptionPane.showConfirmDialog(this, new JScrollPane(textArea),
                "Paste Deck Text", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (result != JOptionPane.OK_OPTION) return;

        String text = textArea.getText().trim();
        if (text.isBlank()) return;

        String deckName = "Imported Deck";
        Map<String, Integer> cardMap = new LinkedHashMap<>();

        for (String line : text.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("Deck Name:")) {
                deckName = trimmed.substring("Deck Name:".length()).trim();
                continue;
            }
            Matcher m = DECK_CARD_LINE.matcher(trimmed);
            if (m.matches()) {
                int qty    = Integer.parseInt(m.group(1));
                String serial = m.group(2);
                cardMap.merge(serial, qty, Integer::sum);
            }
        }

        if (cardMap.isEmpty()) {
            JOptionPane.showMessageDialog(this, "No valid cards found in deck text.",
                    "Import Error", JOptionPane.ERROR_MESSAGE);
            return;
        }

        try {
            int newId = importDeckFromSerials(deckName, cardMap);
            if (newId >= 0) { loadDeckList(); selectDeckById(newId); }
        } catch (SQLException ex) {
            JOptionPane.showMessageDialog(this, "Error importing deck:\n" + ex.getMessage(),
                    "Import Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    /**
     * Resolves a serial-to-quantity map against the database, enforces deck size limits,
     * creates the deck, and adds the cards.  Returns the new deck ID, or {@code -1} if
     * the import was aborted due to a size violation.  Shows warning dialogs for missing
     * serials and size errors; throws {@link SQLException} for database failures.
     */
    /**
     * The database serial that a serial in an imported list stands for: an exact match, the full
     * form of a dual serial, or a promo reprint found through the PR card map. {@code null} when
     * none of those finds it.
     */
    private String canonicalSerial(String serial) throws SQLException {
        String canonical = db.resolveSerial(serial);
        if (canonical == null) {
            String prKey = serial.endsWith("P") ? serial.substring(0, serial.length() - 1) : serial;
            String mapped = getPrCardMap().get(prKey);
            if (mapped != null) canonical = db.resolveSerial(mapped);
        }
        return canonical;
    }

    private int importDeckFromSerials(String deckName, Map<String, Integer> cardMap) throws SQLException {
        List<String> missing = new ArrayList<>();
        Map<String, String> resolved = new LinkedHashMap<>();
        for (String serial : cardMap.keySet()) {
            String canonical = canonicalSerial(serial);
            if (canonical == null) missing.add(serial);
            else resolved.put(serial, canonical);
        }

        int importMainTotal = 0;
        int importLbTotal   = 0;
        for (Map.Entry<String, Integer> e : cardMap.entrySet()) {
            String canonical = resolved.get(e.getKey());
            if (canonical == null) continue;
            int qty = Math.min(e.getValue(), MAX_COPIES);
            if (lbSerials.contains(canonical)) importLbTotal += qty;
            else importMainTotal += qty;
        }
        List<String> sizeErrors = new ArrayList<>();
        if (importMainTotal > MAX_DECK_SIZE)
            sizeErrors.add("main deck has " + importMainTotal + " cards (limit: " + MAX_DECK_SIZE + ")");
        if (importLbTotal > MAX_LB_DECK_SIZE)
            sizeErrors.add("LB deck has " + importLbTotal + " cards (limit: " + MAX_LB_DECK_SIZE + ")");
        if (!sizeErrors.isEmpty()) {
            JOptionPane.showMessageDialog(this,
                    "Cannot import \"" + deckName + "\": " + String.join(", and ", sizeErrors) + ".",
                    "Import Error", JOptionPane.ERROR_MESSAGE);
            return -1;
        }

        int newId = db.createDeck(deckName);
        for (Map.Entry<String, Integer> e : cardMap.entrySet()) {
            String canonical = resolved.get(e.getKey());
            if (canonical != null) {
                int qty = e.getValue();
                if (qty > 0) db.setCardCount(newId, canonical, Math.min(qty, MAX_COPIES));
            }
        }

        if (!missing.isEmpty()) {
            JOptionPane.showMessageDialog(this,
                    "Card serials not found in \"" + deckName + "\": " + String.join(", ", missing),
                    "Import Warning", JOptionPane.WARNING_MESSAGE);
        }
        return newId;
    }

    // -------------------------------------------------------------------------
    // Preconstructed / starter deck browser
    // -------------------------------------------------------------------------

    /** Creates the compact pocket-icon button for the deck list header. */
    private JButton buildStarterDeckButton() {
        int iconSize = UiScale.scale(16);
        JButton btn = new JButton();
        try (InputStream is = getClass().getResourceAsStream("/images/pocket.png")) {
            if (is != null) {
                // The outer ImageIcon waits for the scaled copy to finish loading
                Image img = new ImageIcon(new ImageIcon(is.readAllBytes()).getImage()
                        .getScaledInstance(iconSize, iconSize, Image.SCALE_SMOOTH)).getImage();
                btn.setIcon(new SilhouetteIcon(img));
            } else {
                btn.setText("📦");
                btn.setFont(btn.getFont().deriveFont((float) iconSize));
            }
        } catch (IOException ignored) {
            btn.setText("📦");
            btn.setFont(btn.getFont().deriveFont((float) iconSize));
        }
        btn.setMargin(new Insets(1, 4, 1, 4));
        btn.setFocusPainted(false);
        return btn;
    }

    /**
     * A one-colour picture drawn in its button's text colour, so it reads against the button in
     * every theme: only the image's alpha is used. The pocket is drawn black, which would vanish on
     * a dark theme's buttons.
     */
    private static final class SilhouetteIcon implements Icon {
        private final BufferedImage mask;
        private BufferedImage tinted;
        private Color tintedIn;

        SilhouetteIcon(Image img) {
            mask = new BufferedImage(img.getWidth(null), img.getHeight(null), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = mask.createGraphics();
            g.drawImage(img, 0, 0, null);
            g.dispose();
        }

        @Override public int getIconWidth()  { return mask.getWidth(); }
        @Override public int getIconHeight() { return mask.getHeight(); }

        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            Color colour = c.isEnabled() ? c.getForeground() : Color.GRAY;
            if (!colour.equals(tintedIn)) {
                tinted = new BufferedImage(mask.getWidth(), mask.getHeight(), BufferedImage.TYPE_INT_ARGB);
                Graphics2D g2 = tinted.createGraphics();
                g2.drawImage(mask, 0, 0, null);
                g2.setComposite(AlphaComposite.SrcIn);
                g2.setColor(colour);
                g2.fillRect(0, 0, mask.getWidth(), mask.getHeight());
                g2.dispose();
                tintedIn = colour;
            }
            g.drawImage(tinted, x, y, null);
        }
    }

    /**
     * Reads {@code /data/starter_decks.txt} and returns all defined decks.
     * Format: {@code [Deck Name]} header lines followed by {@code N serial} card lines.
     * Blank lines and lines starting with {@code #} are ignored.
     */
    private List<StarterDeck> loadStarterDecks() {
        List<StarterDeck> result = new ArrayList<>();
        try (InputStream is = getClass().getResourceAsStream("/data/starter_decks.txt")) {
            if (is == null) return result;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(is))) {
                String deckName = null;
                LinkedHashMap<String, Integer> cards = null;
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                    if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
                        if (deckName != null && cards != null && !cards.isEmpty())
                            result.add(new StarterDeck(deckName, cards));
                        String rawName = trimmed.substring(1, trimmed.length() - 1).trim();
                        if (rawName.startsWith("*")) { deckName = null; cards = null; }
                        else                         { deckName = rawName; cards = new LinkedHashMap<>(); }
                    } else if (deckName != null && cards != null) {
                        String[] parts = trimmed.split("\\s+", 2);
                        if (parts.length == 2) {
                            try {
                                int qty    = Integer.parseInt(parts[0]);
                                String ser = parts[1].trim();
                                cards.merge(ser, qty, Integer::sum);
                            } catch (NumberFormatException ignored) {}
                        }
                    }
                }
                if (deckName != null && cards != null && !cards.isEmpty())
                    result.add(new StarterDeck(deckName, cards));
            }
        } catch (IOException ignored) {}
        return result;
    }

    /** Opens the preconstructed deck browser dialog. */
    private void onBrowseStarterDecks() {
        List<StarterDeck> decks = loadStarterDecks();
        if (decks.isEmpty()) {
            JOptionPane.showMessageDialog(this,
                    "No preconstructed decks are defined yet.\n" +
                    "Add deck definitions to data/starter_decks.txt.",
                    "No Preconstructed Decks", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        // The same Element bars My Decks shows. A deck whose cards cannot be read just goes without.
        Map<StarterDeck, Set<ElementColor>> elements = new IdentityHashMap<>();
        try {
            for (StarterDeck deck : decks) elements.put(deck, starterDeckElements(deck));
        } catch (SQLException e) {
            elements.clear();
        }

        JList<StarterDeck> deckNameList = new JList<>(decks.toArray(StarterDeck[]::new));
        deckNameList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(
                    JList<?> list, Object value, int index, boolean sel, boolean focus) {
                StarterDeck deck = (StarterDeck) value;
                super.getListCellRendererComponent(list, deck.name(), index, sel, focus);
                Set<ElementColor> deckElements = elements.get(deck);
                setIcon(deckElements == null || deckElements.isEmpty() ? null
                        : new ElementBarsIcon(deckElements, getFont().getSize()));
                return this;
            }
        });
        deckNameList.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);
        deckNameList.setVisibleRowCount(Math.min(decks.size(), 12));
        JScrollPane scroll = new JScrollPane(deckNameList);
        scroll.setPreferredSize(new Dimension(UiScale.scale(320), UiScale.scale(220)));

        int pick = JOptionPane.showConfirmDialog(this, scroll,
                "Select Preconstructed Decks to Import",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (pick != JOptionPane.OK_OPTION) return;

        List<StarterDeck> selected = deckNameList.getSelectedValuesList();
        if (selected.isEmpty()) return;

        StringBuilder msg = new StringBuilder("Import the following deck(s)?");
        for (StarterDeck deck : selected) msg.append("\n  • ").append(deck.name());
        int confirm = JOptionPane.showConfirmDialog(this, msg.toString(),
                "Confirm Import", JOptionPane.YES_NO_OPTION, JOptionPane.QUESTION_MESSAGE);
        if (confirm != JOptionPane.YES_OPTION) return;

        int lastId = -1;
        int importedCount = 0;
        for (StarterDeck deck : selected) {
            try {
                int newId = importDeckFromSerials(deck.name(), deck.cards());
                if (newId >= 0) { lastId = newId; importedCount++; }
            } catch (SQLException ex) {
                JOptionPane.showMessageDialog(this,
                        "Error importing \"" + deck.name() + "\":\n" + ex.getMessage(),
                        "Import Error", JOptionPane.ERROR_MESSAGE);
            }
        }

        if (importedCount > 0) {
            try { loadDeckList(); } catch (SQLException ex) {
                JOptionPane.showMessageDialog(this, "Error refreshing deck list:\n" + ex.getMessage(),
                        "Database Error", JOptionPane.ERROR_MESSAGE);
            }
            if (lastId >= 0) selectDeckById(lastId);
        }
    }

    private void onExportDeck() {
        DeckEntry entry = deckList.getSelectedValue();
        if (entry == null) { JOptionPane.showMessageDialog(this, "Select a deck to export."); return; }

        try {
            List<Object[]> cards = db.getDeckCards(entry.id());
            Set<String> lbSerials = db.getLbSerials();

            String[] typeOrder = {"Forward", "Summon", "Backup", "Monster"};
            Map<String, List<Object[]>> lbByType   = new LinkedHashMap<>();
            Map<String, List<Object[]>> mainByType = new LinkedHashMap<>();
            for (String t : typeOrder) {
                lbByType.put(t, new ArrayList<>());
                mainByType.put(t, new ArrayList<>());
            }

            // getDeckCards rows: [count, serial, name_en, type_en, ...]
            for (Object[] row : cards) {
                String serial = (String) row[1];
                String type   = normalizeFFType((String) row[3]);
                (lbSerials.contains(serial) ? lbByType : mainByType).get(type).add(row);
            }

            StringBuilder sb = new StringBuilder();
            sb.append("--Generated By Shufflingway--\n");
            sb.append("Deck Name: ").append(entry.name()).append("\n\n\n");
            appendFFSection(sb, "limit break", lbByType);
            sb.append("\n");
            appendFFSection(sb, "main", mainByType);

            Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new StringSelection(sb.toString()), null);
            JOptionPane.showMessageDialog(this, "Deck text copied to clipboard.",
                    "Export Successful", JOptionPane.INFORMATION_MESSAGE);
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error exporting deck:\n" + e.getMessage(),
                    "Export Error", JOptionPane.ERROR_MESSAGE);
        }
    }

    private static String normalizeFFType(String typeEn) {
        if (typeEn == null) return "Forward";
        return switch (typeEn) {
            case "Summon"  -> "Summon";
            case "Backup"  -> "Backup";
            case "Monster" -> "Monster";
            default        -> "Forward";
        };
    }

    private static void appendFFSection(StringBuilder sb, String sectionName,
            Map<String, List<Object[]>> byType) {
        int total = 0;
        for (List<Object[]> rows : byType.values())
            for (Object[] row : rows) total += (int) row[0];
        sb.append(sectionName).append("(").append(total).append("):\n\n");
        for (Map.Entry<String, List<Object[]>> e : byType.entrySet()) {
            int count = 0;
            for (Object[] row : e.getValue()) count += (int) row[0];
            sb.append(e.getKey()).append("(").append(count).append("):\n");
            for (Object[] row : e.getValue()) {
                String serial = (String) row[1];
                int slash = serial.indexOf('/');
                if (slash >= 0) serial = serial.substring(0, slash).trim();
                sb.append(row[0]).append(" ").append(row[2]).append(" (").append(serial).append(")\n");
            }
        }
    }

    // -------------------------------------------------------------------------
    // Card image preview
    // -------------------------------------------------------------------------

    /** A loaded preview: the full-size icon, where it came from and a binder-size copy. */
    private record Preview(ImageIcon icon, String url, BufferedImage thumb) {}

    /** The serial of the card selected in the browser (table or binder), or {@code null}. */
    private String browserSelectedSerial() {
        int viewRow = cardTable.getSelectedRow();
        return viewRow < 0 ? null : (String) browserModel.getValueAt(cardTable.convertRowIndexToModel(viewRow), 0);
    }

    /** The serial of the card selected in the deck list, or {@code null}; a section header is no card. */
    private String deckSelectedSerial() {
        int row = deckTable.getSelectedRow();
        return row < 0 || isHeaderRow(row) ? null : (String) deckModel.getValueAt(row, 1);
    }

    /**
     * Shows {@code view}'s selected card whenever {@code view} is clicked, even when the click selects
     * nothing new. The browser and the deck list keep separate selections, so going back to the card
     * still selected in the other one changes no selection, and the preview, which otherwise follows
     * selection changes, would go on showing the card from the list just left.
     *
     * <p>Checked once the click has been handled: a click that did change the selection has been
     * shown by then, and the check finds the preview already showing it.
     */
    private void previewSelectionOnClick(JComponent view, Supplier<String> selectedSerial) {
        view.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                SwingUtilities.invokeLater(() -> {
                    String serial = selectedSerial.get();
                    if (serial != null && !serial.equals(previewSerial)) loadCardImageAsync(serial);
                });
            }
        });
    }

    private void loadCardImageAsync(String serial) {
        previewSerial = serial;
        cardImageLabel.setIcon(null);
        cardImageLabel.setText("Loading…");
        cardImageLabel.setToolTipText(null);

        new SwingWorker<Preview, Void>() {
            @Override
            protected Preview doInBackground() throws Exception {
                try (java.sql.Connection conn = DriverManager.getConnection(scraper.AppPaths.dbUrl());
                     PreparedStatement ps = conn.prepareStatement(
                             "SELECT image_url FROM cards WHERE serial = ?")) {
                    ps.setString(1, serial);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            String url = rs.getString("image_url");
                            if (url != null && !url.isBlank()) {
                                Image img = ImageCache.load(url);
                                if (img != null)
                                    return new Preview(
                                            new ImageIcon(img.getScaledInstance(PREVIEW_W, PREVIEW_H, Image.SCALE_SMOOTH)),
                                            url, CardBinderView.thumbnail(img));
                            }
                        }
                    }
                }
                return null;
            }

            @Override
            protected void done() {
                try {
                    Preview preview = get();
                    // The preview may have just downloaded this card; show it in the binder too.
                    if (preview != null) binderView.imageLoaded(serial, preview.url(), preview.thumb());
                    // A card clicked since has the preview now; this slower load must not cover it.
                    if (!serial.equals(previewSerial)) return;
                    if (preview != null) {
                        cardImageLabel.setIcon(preview.icon());
                        captionPreview(serial, null);
                    } else {
                        cardImageLabel.setIcon(null);
                        captionPreview(serial, "No image available");
                    }
                } catch (InterruptedException | ExecutionException e) {
                    if (!serial.equals(previewSerial)) return;
                    cardImageLabel.setIcon(null);
                    captionPreview(serial, "Error loading image");
                }
            }
        }.execute();
    }

    /**
     * Sets the preview's text: {@code message} if there is one ("No image available"), then each
     * format's banlist note for the card, such as "Banned (Standard)". Banned notes are red and the
     * rest orange, as in the card tables, and hovering shows the rules in full. Under an image with
     * no note the text is one blank line, so the card sits at the same height either way.
     */
    private void captionPreview(String serial, String message) {
        List<Banlist.Listing> listings = banlist.listings(serial);
        if (listings.isEmpty()) {
            cardImageLabel.setText(message != null ? message : "<html>&nbsp;</html>");
            cardImageLabel.setToolTipText(null);
            return;
        }
        List<String> lines = new ArrayList<>();
        if (message != null) lines.add(message);
        List<String> rules = new ArrayList<>();
        for (Banlist.Listing listing : listings) {
            Color c = ThemeColors.text(listing.banned() ? BANNED_FG : LIMITED_FG);
            lines.add(String.format("<font color='#%06x'><b>%s</b></font>", c.getRGB() & 0xFFFFFF, listing.label()));
            rules.add(listing.explanation());
        }
        cardImageLabel.setText("<html><center>" + String.join("<br>", lines) + "</center></html>");
        cardImageLabel.setToolTipText("<html>" + String.join("<br>", rules) + "</html>");
    }

    // -------------------------------------------------------------------------
    // Column sizing
    // -------------------------------------------------------------------------

    private boolean isHeaderRow(int modelRow) {
        return deckModel.getValueAt(modelRow, 1) == null;
    }

    private Object[] makeSectionHeader(String label) {
        Object[] row = new Object[DECK_COLUMNS.length];
        row[2] = label;
        return row;
    }

    /** Constrains shared columns — applied to both the browser and deck tables. */
    private void setNarrowColumns(JTable table) {
        table.getColumnModel().getColumn(1).setPreferredWidth(86);
        table.getColumnModel().getColumn(2).setPreferredWidth(80);
        table.getColumnModel().getColumn(2).setMaxWidth(80);
        int[][] specs = {
            {0, 70,  90},  // Serial
            {3, 110, 120}, // Element: room for two Elements' bars and names
            {4, 45,  60},  // Cost
            {5, 55,  70},  // Power
        };
        for (int[] s : specs) {
            var col = table.getColumnModel().getColumn(s[0]);
            col.setPreferredWidth(s[1]);
            col.setMaxWidth(s[2]);
        }
        table.getColumnModel().getColumn(6).setPreferredWidth(70);  // Rarity (browser) / Job (deck)
        setCategoryColumns(table, 8);
    }

    /**
     * Category 1 and Category 2, from {@code firstCol}. The table is AUTO_RESIZE_ALL_COLUMNS, and
     * the columns without a max width — Name, Job and these two — split the leftover width evenly,
     * so a column's share of the table is set by how far its preferred width sits below the
     * others'. Each category comes out about 10% narrower than an even share at the default window
     * size (211px against Job's 250 in the browser); the width they give up goes to Name and Job.
     */
    private static void setCategoryColumns(JTable table, int firstCol) {
        table.getColumnModel().getColumn(firstCol).setPreferredWidth(36);
        table.getColumnModel().getColumn(firstCol + 1).setPreferredWidth(36);
    }

    /** Sizes all deck table columns independently (column order differs from the browser). */
    private void setDeckNarrowColumns(JTable table) {
        int[][] specs = {
            {0,  28,  38},  // Qty
            {1,  70,  90},  // Serial
            {3,  80,  80},  // Type
            {4, 110, 120},  // Element: room for two Elements' bars and names
            {5,  45,  60},  // Cost
            {6,  55,  70},  // Power
        };
        for (int[] s : specs) {
            var col = table.getColumnModel().getColumn(s[0]);
            col.setPreferredWidth(s[1]);
            col.setMaxWidth(s[2]);
        }
        table.getColumnModel().getColumn(2).setPreferredWidth(86);  // Name
        table.getColumnModel().getColumn(7).setPreferredWidth(70);  // Job
        setCategoryColumns(table, 8);
    }

    // -------------------------------------------------------------------------
    // Scripted setup, for ReadmeScreenshots
    // -------------------------------------------------------------------------

    /**
     * Selects the saved deck named {@code name} in My Decks, which loads it into Deck Contents, and
     * scrolls the list to it. Returns false, selecting nothing, when no deck has that name.
     */
    boolean selectDeckNamed(String name) {
        for (int i = 0; i < deckListModel.size(); i++) {
            if (deckListModel.get(i).name().equals(name)) {
                deckList.setSelectedIndex(i);
                deckList.ensureIndexIsVisible(i);
                return true;
            }
        }
        return false;
    }

    /** Whether the Card Browser has its rows, which load in the background after the window opens. */
    boolean browserLoaded() {
        return browserModel.getRowCount() > 0;
    }

    /**
     * Selects {@code serial} in the Card Browser, which previews it, and scrolls the browser to it.
     * Returns false when the browser does not list it, which it does not until {@link #browserLoaded()}.
     */
    boolean selectBrowserCard(String serial) {
        for (int row = 0; row < cardTable.getRowCount(); row++) {
            if (serial.equals(browserModel.getValueAt(cardTable.convertRowIndexToModel(row), 0))) {
                cardTable.setRowSelectionInterval(row, row);
                cardTable.scrollRectToVisible(cardTable.getCellRect(row, 0, true));
                return true;
            }
        }
        return false;
    }

    /** Whether the preview has finished loading {@code serial}'s image. */
    boolean previewShows(String serial) {
        return serial.equals(previewSerial) && cardImageLabel.getIcon() != null;
    }
}
