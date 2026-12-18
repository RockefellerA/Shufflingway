package shufflingway;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Image;
import java.awt.event.KeyEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.JToggleButton;
import javax.swing.RowFilter;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import javax.swing.table.TableRowSorter;

import scraper.CardScraper;
import shufflingway.graphics.CardAnimation;
import shufflingway.graphics.TriangleIcon;

public class CardBrowser extends JDialog {

    private static final String DB_URL = scraper.AppPaths.dbUrl();
    private static final String[] COLUMNS = {
        "Serial", "Name", "Type", "Element", "Cost", "Power",
        "Rarity", "Job", "Category 1", "Category 2", "Card Text"
    };
    /** The search dropdown's one entry for both category columns — see {@link #rowFilter}. */
    static final String CATEGORY_SEARCH = "Category";
    private static final int CATEGORY_1 = 8;
    private static final int CATEGORY_2 = 9;

    /**
     * The prices column's model index, after the card's own columns: a price is no card data, so
     * no search reads it (see {@link #rowFilter}). Its values come from {@link #prices}.
     */
    static final int PRICE = COLUMNS.length;
    /** A price that rose since the file before: its arrow's green. */
    private static final Color PRICE_UP = new Color(0x1E8E3E);
    /** A price that fell since the file before: its arrow's red. */
    private static final Color PRICE_DOWN = new Color(0xC62828);
    /** The Show Prices toggle's tooltip, except while the prices load. */
    private static final String PRICES_TIP = "Show each card's TCGplayer market price";
    /** The table's order on opening, and again when the prices column it was sorted by is hidden. */
    private static final List<RowSorter.SortKey> SERIAL_SORT = List.of(new RowSorter.SortKey(0, SortOrder.ASCENDING));

    private static final Color LB_BG = new Color(50, 50, 50);
    private static final Color LB_FG = new Color(0xFF, 0xD7, 0x00);

    /**
     * The preview card, here and in the Deck Manager. Elsewhere it is the card's own 429×600, not
     * UiScale'd: scaled with the window it came out gigantic at 1440p, for no gain in detail. On a
     * Mac it is 70% of that, so the tables beside it have room for their headers on a MacBook's
     * narrow screen. It is drawn from the full image, so it loses nothing on a Retina screen.
     */
    static final int PREVIEW_W = UiScale.macSize(429, 300);
    static final int PREVIEW_H = UiScale.macSize(600, 420);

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

    private final DefaultTableModel tableModel;
    private final JLabel cardImageLabel;
    /** Under the preview: buys the selected card on TCGplayer. */
    private final JButton buyButton;
    private final JLabel countLabel;
    private TableRowSorter<DefaultTableModel> sorter;
    private final Set<String> lbSerials = new HashSet<>();
    private final CardBinderView binderView;

    /** Shows and hides {@link #priceColumn}, downloading the prices the first time. */
    private final JToggleButton pricesToggle;
    /** Beside {@link #pricesToggle} while new prices download; hidden when the saved ones serve. */
    private final JComponent pricesSpinner;
    /** The prices column, held while it is out of the table so Show Prices can put it back. */
    private final TableColumn priceColumn;
    /** Under the table while prices show: where they are from and as of when. */
    private final JLabel pricesLabel;
    /** The prices the column shows; null until loaded. EDT only. */
    private TcgPlayerPrices.Snapshot prices;

    /** A loaded preview: the full-size icon, where it came from and a binder-size copy. */
    private record Preview(ImageIcon icon, String url, BufferedImage thumb) {}

    public CardBrowser(JFrame parent) {
        super(parent, "Card Browser", true);
        // Disposed, not hidden, so the close button reaches windowClosed as Escape does.
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);

        // Under the preview, so it reads as the selected card's, in the list and the binder alike.
        buyButton = new JButton("Buy on TCGplayer");
        buyButton.setIcon(new CartIcon(buyButton.getFontMetrics(buyButton.getFont()).getHeight()));
        buyButton.setEnabled(false);
        JPanel buyPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 4));
        buyPanel.add(buyButton);
        int buyRow = buyPanel.getPreferredSize().height;

        // Tall enough for the whole preview with the Buy row under it.
        setSize(UiScale.dialogSize(parent, 960 + PREVIEW_W, PREVIEW_H + 100 + buyRow));
        setLocationRelativeTo(parent);
        setLayout(new BorderLayout());

        // --- Card table ---
        String[] modelColumns = Arrays.copyOf(COLUMNS, PRICE + 1);
        modelColumns[PRICE] = "Price";
        tableModel = new DefaultTableModel(modelColumns, 0) {
            @Override
            public boolean isCellEditable(int row, int col) { return false; }

            // A Double, so the column sorts by amount rather than as text.
            @Override
            public Class<?> getColumnClass(int col) {
                return col == PRICE ? Double.class : super.getColumnClass(col);
            }

            @Override
            public Object getValueAt(int row, int col) {
                if (col != PRICE) return super.getValueAt(row, col);
                TcgPlayerPrices.CardPrice price = cardPrice((String) super.getValueAt(row, 0));
                return price == null ? null : price.shown();
            }
        };

        JTable cardTable = new JTable(tableModel) {
            @Override
            public java.awt.Component prepareRenderer(TableCellRenderer renderer, int row, int col) {
                java.awt.Component c = super.prepareRenderer(renderer, row, col);
                if (!isRowSelected(row) && col == 0) {
                    String serial = (String) tableModel.getValueAt(convertRowIndexToModel(row), 0);
                    if (lbSerials.contains(serial)) {
                        c.setBackground(LB_BG);
                        c.setForeground(LB_FG);
                    } else {
                        c.setBackground(getBackground());
                        c.setForeground(getForeground());
                    }
                }
                return c;
            }
        };
        cardTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        cardTable.getTableHeader().setReorderingAllowed(false);
        cardTable.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);

        sorter = new TableRowSorter<>(tableModel);
        sorter.setComparator(0, SERIAL_ORDER);
        sorter.setSortKeys(SERIAL_SORT);
        cardTable.setRowSorter(sorter);
        // Hide the Card Text column from the view (still searchable via model index 10)
        cardTable.removeColumn(cardTable.getColumnModel().getColumn(10));

        // Out of the table until Show Prices puts it in.
        priceColumn = cardTable.getColumnModel().getColumn(cardTable.convertColumnIndexToView(PRICE));
        priceColumn.setCellRenderer(priceRenderer());
        priceColumn.setPreferredWidth(70);
        priceColumn.setMaxWidth(90);
        cardTable.removeColumn(priceColumn);

        // Widen Name (1), shrink Type (2), narrow Cost/Power/Rarity
        cardTable.getColumnModel().getColumn(1).setPreferredWidth(86);
        cardTable.getColumnModel().getColumn(2).setPreferredWidth(70);
        cardTable.getColumnModel().getColumn(4).setPreferredWidth(50);
        cardTable.getColumnModel().getColumn(4).setMaxWidth(60);
        cardTable.getColumnModel().getColumn(5).setPreferredWidth(60);
        cardTable.getColumnModel().getColumn(5).setMaxWidth(70);
        cardTable.getColumnModel().getColumn(6).setPreferredWidth(55);
        cardTable.getColumnModel().getColumn(6).setMaxWidth(65);

        // Grey out empty cells in Job (7), Category 1 (8), Category 2 (9)
        DefaultTableCellRenderer greyIfEmpty = new DefaultTableCellRenderer() {
            @Override
            public java.awt.Component getTableCellRendererComponent(
                    JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
                // A selected cell keeps the selection colours super just set, as every other column's does.
                if (!isSelected) {
                    boolean empty = value == null || value.toString().isBlank();
                    setBackground(empty ? ThemeColors.emptyCell(table) : table.getBackground());
                }
                return this;
            }
        };
        for (int col : new int[]{7, 9}) {
            cardTable.getColumnModel().getColumn(col).setCellRenderer(greyIfEmpty);
        }

        cardTable.getColumnModel().getColumn(3).setCellRenderer(ElementBarsIcon.columnRenderer());

        // Grey out Power (5) when value is 0 or null
        cardTable.getColumnModel().getColumn(5).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public java.awt.Component getTableCellRendererComponent(
                    JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                boolean empty = value == null || Integer.valueOf(0).equals(value);
                super.getTableCellRendererComponent(table, empty ? null : value, isSelected, hasFocus, row, column);
                if (!isSelected) {
                    setBackground(empty ? ThemeColors.emptyCell(table) : table.getBackground());
                }
                return this;
            }
        });

        // --- Search bar ---
        // One "Category" entry in place of the two category columns: a card carries its categories
        // in either column, so a search for one has to read both.
        List<String> columnChoices = new ArrayList<>();
        columnChoices.add("All Columns");
        for (String column : COLUMNS) {
            if (column.equals(COLUMNS[CATEGORY_2])) continue;
            columnChoices.add(column.equals(COLUMNS[CATEGORY_1]) ? CATEGORY_SEARCH : column);
        }

        JComboBox<String> columnDropdown = new JComboBox<>(columnChoices.toArray(String[]::new));
        JTextField searchField = new JTextField(20);
        JButton searchButton = new JButton("🔍"); // 🔍
        JButton clearButton  = new JButton("✕");

        searchButton.addActionListener(e -> applyFilter(searchField.getText(), (String) columnDropdown.getSelectedItem()));
        clearButton.addActionListener(e -> {
            searchField.setText("");
            sorter.setRowFilter(null);
            updateCount();
        });
        searchField.addActionListener(e -> applyFilter(searchField.getText(), (String) columnDropdown.getSelectedItem()));

        // --- Update button + spinner ---
        JButton updateButton = new JButton("Update Cards");
        JProgressBar spinner = new JProgressBar();
        spinner.setIndeterminate(true);
        spinner.setVisible(false);
        spinner.setPreferredSize(new Dimension(120, updateButton.getPreferredSize().height));

        updateButton.addActionListener(e -> {
            int choice = JOptionPane.showConfirmDialog(
                    CardBrowser.this,
                    "This will re-fetch all cards from the Square Enix API and update the database.\nContinue?",
                    "Update Cards",
                    JOptionPane.YES_NO_OPTION,
                    JOptionPane.QUESTION_MESSAGE);
            if (choice != JOptionPane.YES_OPTION) return;
            runScrape(updateButton, spinner);
        });

        pricesToggle = new JToggleButton("Show Prices");
        pricesToggle.setToolTipText(PRICES_TIP);
        pricesToggle.addActionListener(e -> onShowPrices(cardTable));
        // Update Cards' spinner at half its width, with the gap to the toggle shown and hidden with it.
        JProgressBar pricesBar = new JProgressBar();
        pricesBar.setIndeterminate(true);
        pricesBar.setToolTipText("Downloading the latest prices…");
        pricesBar.setPreferredSize(new Dimension(60, pricesToggle.getPreferredSize().height));
        pricesSpinner = Box.createHorizontalBox();
        pricesSpinner.add(pricesBar);
        pricesSpinner.add(Box.createHorizontalStrut(6));
        pricesSpinner.setVisible(false);

        JPanel searchPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        searchPanel.add(new JLabel("Search:"));
        searchPanel.add(columnDropdown);
        searchPanel.add(searchField);
        searchPanel.add(searchButton);
        searchPanel.add(clearButton);
        searchPanel.add(updateButton);
        searchPanel.add(spinner);

        // --- Full-size card image preview ---
        cardImageLabel = new JLabel("Select a card to preview", SwingConstants.CENTER);
        cardImageLabel.setPreferredSize(new Dimension(PREVIEW_W, PREVIEW_H));
        cardImageLabel.setBorder(BorderFactory.createEtchedBorder());

        JPanel imagePanel = new JPanel(new BorderLayout());
        imagePanel.setPreferredSize(new Dimension(PREVIEW_W + 10, PREVIEW_H + buyRow));
        imagePanel.add(cardImageLabel, BorderLayout.CENTER);
        imagePanel.add(buyPanel, BorderLayout.SOUTH);
        buyButton.addActionListener(e -> onBuyCard(cardTable));

        // Update preview on row selection (mouse click or keyboard navigation)
        cardTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                int row = cardTable.getSelectedRow();
                int modelRow = row < 0 ? -1 : cardTable.convertRowIndexToModel(row);
                if (modelRow >= 0) loadCardImageAsync((String) tableModel.getValueAt(modelRow, 0));
                updateBuyButton(modelRow);
            }
        });

        // --- Status bar ---
        countLabel = new JLabel("", SwingConstants.RIGHT);
        countLabel.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 8));
        pricesLabel = new JLabel("");
        pricesLabel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 0));

        JPanel southPanel = new JPanel(new BorderLayout());
        southPanel.add(pricesLabel, BorderLayout.WEST);
        southPanel.add(countLabel, BorderLayout.EAST);

        // List / binder views of the same rows, sharing the table's selection and so its preview.
        CardBinderView.Switchable views = CardBinderView.around(cardTable, 0, 1, 3);
        binderView = views.binder();

        // The bar over the table and the preview: the search at the left, Show Prices flush with the
        // table's right edge, over the prices column it adds, and the list/binder switch over the
        // preview. The switch's part is as wide as the preview, so the table's part ends where the
        // table does.
        JPanel pricesPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 4));
        pricesPanel.add(pricesSpinner);
        pricesPanel.add(pricesToggle);
        JPanel tableBar = new JPanel(new BorderLayout());
        tableBar.add(searchPanel, BorderLayout.CENTER);
        tableBar.add(pricesPanel, BorderLayout.EAST);
        JPanel viewBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4)) {
            @Override
            public Dimension getPreferredSize() {
                return new Dimension(imagePanel.getPreferredSize().width, super.getPreferredSize().height);
            }
        };
        viewBar.add(views.toggle());
        JPanel bar = new JPanel(new BorderLayout());
        bar.add(tableBar, BorderLayout.CENTER);
        bar.add(viewBar, BorderLayout.EAST);

        add(bar, BorderLayout.NORTH);
        add(views.content(), BorderLayout.CENTER);
        add(imagePanel, BorderLayout.EAST);
        add(southPanel, BorderLayout.SOUTH);
        // On a Mac it opens as wide as the screen (see UiScale.dialogSize), trimmed to the columns that fit.
        views.fitWindowToColumns(this, Platform.MAC ? views.columnsThatFit(this) : 6);
        setLocationRelativeTo(parent);

        getRootPane().registerKeyboardAction(
                e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                binderView.shutdown();
            }
        });

        // Left showing last time: load the prices now, and the column shows once they are in.
        if (AppSettings.isShowPrices()) {
            pricesToggle.setSelected(true);
            loadPrices(cardTable, false);
        }

        SwingWorker<Boolean, Void> initWorker = new SwingWorker<Boolean, Void>() {
            @Override
            protected Boolean doInBackground() throws Exception {
                try (java.sql.Connection c = DriverManager.getConnection(DB_URL);
                     java.sql.Statement s = c.createStatement();
                     java.sql.ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM cards")) {
                    return rs.next() && rs.getInt(1) > 0;
                }
            }
            @Override
            protected void done() {
                try {
                    if (!get()) {
                        int choice = JOptionPane.showConfirmDialog(
                                CardBrowser.this,
                                "No card data found. Fetch card data from the Square Enix API now?",
                                "No Cards Found",
                                JOptionPane.YES_NO_OPTION,
                                JOptionPane.QUESTION_MESSAGE);
                        if (choice == JOptionPane.YES_OPTION) {
                            runScrape(updateButton, spinner);
                        }
                    } else {
                        loadCards();
                    }
                } catch (Exception e) {
                    loadCards();
                }
            }
        };
        initWorker.execute();
    }

    private void runScrape(JButton updateButton, JProgressBar spinner) {
        updateButton.setEnabled(false);
        spinner.setVisible(true);
        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws Exception {
                CardScraper.main(new String[0]);
                return null;
            }
            @Override
            protected void done() {
                spinner.setVisible(false);
                tableModel.setRowCount(0);
                loadCards();
                updateButton.setEnabled(true);
            }
        }.execute();
    }

    /**
     * Enables {@link #buyButton} for the card at {@code modelRow}, or disables it: no card is
     * selected ({@code -1}), or the card has no TCGplayer product (a Crystal token, or a card newer
     * than the mapping).
     */
    private void updateBuyButton(int modelRow) {
        String serial = modelRow < 0 ? null : (String) tableModel.getValueAt(modelRow, 0);
        boolean listed = TcgPlayer.productId(serial) != null;
        buyButton.setEnabled(listed);
        buyButton.setToolTipText(listed ? "Buy " + tableModel.getValueAt(modelRow, 1) + " on TCGplayer"
                : serial != null ? "No TCGplayer link for this card" : null);
    }

    /** Buys the selected card on TCGplayer, through the affiliate link, once the user has agreed. */
    private void onBuyCard(JTable table) {
        int row = table.getSelectedRow();
        if (row < 0) return;
        int modelRow = table.convertRowIndexToModel(row);
        String serial = (String) tableModel.getValueAt(modelRow, 0);
        String url = TcgPlayer.cardUrl(serial);
        if (url == null) return;
        TcgPlayer.openAfterDisclosure(this, "Buy Card",
                tableModel.getValueAt(modelRow, 1) + " (" + serial + ")", url);
    }

    /** {@code serial}'s prices, or null: none loaded yet, or none for it. */
    private TcgPlayerPrices.CardPrice cardPrice(String serial) {
        return prices == null ? null : prices.forSerial(serial);
    }

    /**
     * Prices in dollars, right-aligned, each followed by a green up arrow if it rose since the file
     * before or a red down arrow if it fell; each printing's market price, its change and its lowest
     * listing in the tooltip. A card with no price greys like the other empty cells.
     */
    private TableCellRenderer priceRenderer() {
        int size = UiScale.scale(7);
        Icon up = trendIcon(TriangleIcon.Direction.UP, size, PRICE_UP);
        Icon down = trendIcon(TriangleIcon.Direction.DOWN, size, PRICE_DOWN);
        // Where neither arrow is, so the prices still line up with those beside one.
        Icon still = new Icon() {
            @Override public void paintIcon(Component c, Graphics g, int x, int y) {}
            @Override public int getIconWidth()  { return size; }
            @Override public int getIconHeight() { return size; }
        };
        DefaultTableCellRenderer renderer = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(
                    JTable table, Object value, boolean isSelected, boolean hasFocus, int row, int column) {
                Double price = (Double) value;
                super.getTableCellRendererComponent(table, price == null ? null : TcgPlayerPrices.dollars(price),
                        isSelected, hasFocus, row, column);
                TcgPlayerPrices.CardPrice p = cardPrice((String) tableModel.getValueAt(table.convertRowIndexToModel(row), 0));
                setIcon(price == null || p == null ? null : switch (p.trend()) {
                    case UP -> up;
                    case DOWN -> down;
                    case NONE -> still;
                });
                setToolTipText(p == null ? "No TCGplayer price for this card"
                        : "<html>" + String.join("<br>", TcgPlayerPrices.describe(p)) + "</html>");
                if (!isSelected) setBackground(price == null ? ThemeColors.emptyCell(table) : table.getBackground());
                return this;
            }
        };
        renderer.setHorizontalAlignment(SwingConstants.RIGHT);
        renderer.setHorizontalTextPosition(SwingConstants.LEADING);  // the arrow after the price
        renderer.setIconTextGap(UiScale.scale(3));
        return renderer;
    }

    /** A {@code direction} arrow in {@code color}, lightened on a dark theme as text colours are. */
    private static Icon trendIcon(TriangleIcon.Direction direction, int size, Color color) {
        return new TriangleIcon(direction, size) {
            @Override
            protected Color colorFor(Component c) {
                return ThemeColors.text(color);
            }
        };
    }

    /**
     * The line under the table while prices show: where they are from and as of when, and the day
     * the arrows compare them with, if the file has one.
     */
    private static String pricesCaption(TcgPlayerPrices.Snapshot prices) {
        ZoneId zone = ZoneId.systemDefault();
        DateTimeFormatter date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM);
        String caption = "TCGplayer market prices (USD) as of " + prices.asOfDate(zone).format(date);
        LocalDate previous = prices.previousAsOfDate(zone);
        return previous == null ? caption : caption + "; arrows show changes since " + previous.format(date);
    }

    /** Shows or hides the prices as the toggle now stands, loading them first if need be. */
    private void onShowPrices(JTable table) {
        boolean show = pricesToggle.isSelected();
        AppSettings.setShowPrices(show);
        AppSettings.save();
        if (show && prices == null) loadPrices(table, true);
        else showPrices(table, show);
    }

    /**
     * Loads the prices off the EDT, then shows them if the toggle is still pressed. If there are
     * none to be had, the toggle pops back out; {@code asked}, the user is told why.
     */
    private void loadPrices(JTable table, boolean asked) {
        pricesToggle.setEnabled(false);
        pricesToggle.setToolTipText("Loading prices…");
        new SwingWorker<TcgPlayerPrices.Snapshot, Void>() {
            @Override
            protected TcgPlayerPrices.Snapshot doInBackground() {
                return TcgPlayerPrices.load(() -> SwingUtilities.invokeLater(() -> pricesSpinner.setVisible(true)));
            }

            @Override
            protected void done() {
                pricesSpinner.setVisible(false);
                pricesToggle.setEnabled(true);
                pricesToggle.setToolTipText(PRICES_TIP);
                try {
                    prices = get();
                } catch (InterruptedException | ExecutionException e) {
                    prices = null;
                }
                if (prices == null) {
                    pricesToggle.setSelected(false);
                    if (asked) {
                        JOptionPane.showMessageDialog(CardBrowser.this,
                                "Card prices couldn't be downloaded. Check your internet connection and try again.",
                                "Show Prices", JOptionPane.WARNING_MESSAGE);
                    } else {
                        pricesToggle.setToolTipText("Card prices couldn't be downloaded. " + PRICES_TIP + ".");
                    }
                    return;
                }
                int rows = tableModel.getRowCount();
                if (rows > 0) tableModel.fireTableRowsUpdated(0, rows - 1);
                showPrices(table, pricesToggle.isSelected());
            }
        }.execute();
    }

    /**
     * Puts the prices column into the table as its last column, or takes it out, with its as-of
     * line under the table. Last, so no other column moves.
     */
    private void showPrices(JTable table, boolean show) {
        TableColumnModel columns = table.getColumnModel();
        boolean shown = table.convertColumnIndexToView(PRICE) >= 0;
        if (show && !shown) {
            columns.addColumn(priceColumn);
        } else if (!show && shown) {
            columns.removeColumn(priceColumn);
            // Sorted by a column no longer there, the rows would be in an order nothing on screen explains.
            List<? extends RowSorter.SortKey> keys = sorter.getSortKeys();
            if (!keys.isEmpty() && keys.get(0).getColumn() == PRICE) sorter.setSortKeys(SERIAL_SORT);
        }
        pricesLabel.setText(show && prices != null ? pricesCaption(prices) : "");
    }

    private void applyFilter(String text, String column) {
        sorter.setRowFilter(rowFilter(text, column));
        updateCount();
    }

    /**
     * The filter for a search of {@code text} in the dropdown entry {@code column}, or {@code null} for
     * no filter. {@code %} in the text stands for any run of characters. A column matches anywhere in
     * it, ignoring case, and "All Columns" any column. {@link #CATEGORY_SEARCH} instead matches a whole
     * category in Category 1 or Category 2, so "VII" finds Category VII and not VIII, and "FFT" not
     * FFTA ("FF%" finds both).
     */
    static RowFilter<Object, Object> rowFilter(String text, String column) {
        if (text == null || text.isBlank()) return null;
        String[] parts = text.trim().split("%", -1);
        StringBuilder body = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) body.append(".*");
            body.append(Pattern.quote(parts[i]));
        }
        if (CATEGORY_SEARCH.equals(column))
            return RowFilter.regexFilter("(?i)(?s)^\\s*" + body + "\\s*$", CATEGORY_1, CATEGORY_2);
        String regex = "(?i)(?s)" + body;
        int index = List.of(COLUMNS).indexOf(column);
        // All Columns means the card's own, not the prices after them.
        return index >= 0 ? RowFilter.regexFilter(regex, index)
                : RowFilter.regexFilter(regex, IntStream.range(0, COLUMNS.length).toArray());
    }

    private void updateCount() {
        int visible = sorter.getViewRowCount();
        int total   = tableModel.getRowCount();
        countLabel.setText(visible == total
                ? "Total Cards: " + total
                : "Showing " + visible + " of " + total + " cards");
    }

    private void loadCards() {
        String sql = "SELECT serial, name_en, type_en, element, cost, power, rarity, job_en, "
                   + "category_1, category_2, text_en, limit_break FROM cards ORDER BY serial";
        try (Connection conn = DriverManager.getConnection(DB_URL);
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                String serial = rs.getString("serial");
                if (rs.getInt("limit_break") == 1) lbSerials.add(serial);
                tableModel.addRow(new Object[]{
                    serial,
                    rs.getString("name_en"),
                    rs.getString("type_en"),
                    rs.getString("element"),
                    rs.getObject("cost"),
                    rs.getObject("power"),
                    rs.getString("rarity"),
                    rs.getString("job_en"),
                    rs.getString("category_1"),
                    rs.getString("category_2"),
                    rs.getString("text_en")
                });
            }
        } catch (SQLException e) {
            JOptionPane.showMessageDialog(this, "Error loading cards:\n" + e.getMessage(),
                    "Database Error", JOptionPane.ERROR_MESSAGE);
        }
        updateCount();
    }

    private void loadCardImageAsync(String serial) {
        cardImageLabel.setIcon(null);
        cardImageLabel.setText("Loading…");

        new SwingWorker<Preview, Void>() {
            @Override
            protected Preview doInBackground() throws Exception {
                try (Connection conn = DriverManager.getConnection(DB_URL);
                     PreparedStatement ps = conn.prepareStatement(
                             "SELECT image_url FROM cards WHERE serial = ?")) {
                    ps.setString(1, serial);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            String url = rs.getString("image_url");
                            if (url != null && !url.isBlank()) {
                                Image img = ImageCache.load(url);
                                if (img != null) {
                                    return new Preview(CardAnimation.cardIcon(img, PREVIEW_W, PREVIEW_H),
                                            url, CardBinderView.thumbnail(img));
                                }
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
                    if (preview != null) {
                        cardImageLabel.setIcon(preview.icon());
                        cardImageLabel.setText(null);
                        // The preview may have just downloaded this card; show it in the binder too.
                        binderView.imageLoaded(serial, preview.url(), preview.thumb());
                    } else {
                        cardImageLabel.setIcon(null);
                        cardImageLabel.setText("No image available");
                    }
                } catch (InterruptedException | ExecutionException e) {
                    cardImageLabel.setIcon(null);
                    cardImageLabel.setText("Error loading image");
                    e.printStackTrace();
                }
            }
        }.execute();
    }
}
