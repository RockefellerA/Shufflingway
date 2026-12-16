package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiFunction;

import javax.swing.RowFilter;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.TableRowSorter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The card searches in the Deck Manager ({@link DeckManager#browserRowFilter}) and the Card Browser
 * ({@link CardBrowser#rowFilter}): one "Category" entry that reads both category columns and matches
 * a whole category, beside the per-column substring searches.
 */
class BrowserSearchTest {

    /** The two searches, which hold the same columns in the same order. */
    enum Browser {
        DECK_MANAGER(DeckManager::browserRowFilter, DeckManager.CATEGORY_SEARCH),
        CARD_BROWSER(CardBrowser::rowFilter, CardBrowser.CATEGORY_SEARCH);

        final BiFunction<String, String, RowFilter<Object, Object>> filter;
        final String category;

        Browser(BiFunction<String, String, RowFilter<Object, Object>> filter, String category) {
            this.filter   = filter;
            this.category = category;
        }
    }

    /** A browser row with only the name and the two categories filled. */
    private static Object[] row(String name, String category1, String category2) {
        return new Object[] { "1-001C", name, "Forward", "Fire", 3, 7000, "C", "", category1, category2, "" };
    }

    private static final List<Object[]> ROWS = List.of(
            row("Cloud",         "VII",  ""),
            row("Squall",        "VIII", ""),
            row("Tifa (DFF)",    "DFF",  "VII"),
            row("Laguna (DFF)",  "DFF",  "VIII"),
            row("Ramza",         "FFT",  ""),
            row("Marche",        "FFTA", ""),
            row("Vivi",          "IX",   ""));

    /** The names {@code browser} shows for a search of {@code text} under the dropdown entry {@code column}. */
    private static List<String> shown(Browser browser, String text, String column) {
        DefaultTableModel model = new DefaultTableModel(new Object[] {
                "Serial", "Name", "Type", "Element", "Cost", "Power", "Rarity", "Job",
                "Category 1", "Category 2", "Card Text" }, 0);
        ROWS.forEach(model::addRow);
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(model);
        sorter.setRowFilter(browser.filter.apply(text, column));
        List<String> names = new ArrayList<>();
        for (int v = 0; v < sorter.getViewRowCount(); v++)
            names.add((String) model.getValueAt(sorter.convertRowIndexToModel(v), 1));
        return names;
    }

    @ParameterizedTest
    @EnumSource(Browser.class)
    void aCategorySearchReadsBothColumns(Browser b) {
        assertEquals(List.of("Cloud", "Tifa (DFF)"), shown(b, "VII", b.category), "Category VII in either column");
        assertEquals(List.of("Tifa (DFF)", "Laguna (DFF)"), shown(b, "DFF", b.category));
    }

    @ParameterizedTest
    @EnumSource(Browser.class)
    void aCategorySearchMatchesTheWholeCategoryOnly(Browser b) {
        assertEquals(List.of("Squall", "Laguna (DFF)"), shown(b, "VIII", b.category));
        assertEquals(List.of("Ramza"), shown(b, "FFT", b.category), "not FFTA");
        assertEquals(List.of(), shown(b, "II", b.category), "not VII, VIII or IX");
    }

    @ParameterizedTest
    @EnumSource(Browser.class)
    void aCategorySearchIgnoresCaseAndSurroundingSpace(Browser b) {
        assertEquals(List.of("Cloud", "Tifa (DFF)"), shown(b, "  vii ", b.category));
    }

    @ParameterizedTest
    @EnumSource(Browser.class)
    void otherColumnsStillMatchASubstring(Browser b) {
        assertEquals(List.of("Laguna (DFF)"), shown(b, "lag", "Name"));
        assertEquals(List.of("Cloud", "Squall", "Tifa (DFF)", "Laguna (DFF)"), shown(b, "VII", "All Columns"),
                "All Columns is the substring search it always was");
    }

    @ParameterizedTest
    @EnumSource(Browser.class)
    void aBlankSearchShowsEverything(Browser b) {
        assertEquals(ROWS.size(), shown(b, " ", b.category).size());
    }

    // Its prices column comes after the card's own: All Columns must not find a card by its price.
    @Test
    void theCardBrowsersAllColumnsSearchDoesNotReadPrices() {
        DefaultTableModel model = new DefaultTableModel(new Object[] {
                "Serial", "Name", "Type", "Element", "Cost", "Power", "Rarity", "Job",
                "Category 1", "Category 2", "Card Text", "Price" }, 0);
        Object[] cloud = Arrays.copyOf(row("Cloud", "VII", ""), CardBrowser.PRICE + 1);
        cloud[CardBrowser.PRICE] = 0.99;
        model.addRow(cloud);
        TableRowSorter<DefaultTableModel> sorter = new TableRowSorter<>(model);
        sorter.setRowFilter(CardBrowser.rowFilter("0.99", "All Columns"));
        assertEquals(0, sorter.getViewRowCount());
        sorter.setRowFilter(CardBrowser.rowFilter("cloud", "All Columns"));
        assertEquals(1, sorter.getViewRowCount());
    }

    @Test
    void theCardBrowsersWildcardStillWorksInsideAWholeCategory() {
        assertEquals(List.of("Ramza", "Marche"), shown(Browser.CARD_BROWSER, "FF%", Browser.CARD_BROWSER.category));
        assertEquals(List.of("Squall", "Laguna (DFF)"),
                shown(Browser.CARD_BROWSER, "%III", Browser.CARD_BROWSER.category), "VIII ends in III; VII does not");
    }
}
