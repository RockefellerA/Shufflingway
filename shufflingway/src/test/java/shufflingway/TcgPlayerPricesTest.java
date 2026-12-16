package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

import org.json.JSONException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import shufflingway.TcgPlayerPrices.CardPrice;
import shufflingway.TcgPlayerPrices.Price;
import shufflingway.TcgPlayerPrices.Snapshot;
import shufflingway.TcgPlayerPrices.Source;
import shufflingway.TcgPlayerPrices.Trend;

/** The prices the Card Browser's Show Prices column reads, and how the app keeps them. Nothing here goes online. */
class TcgPlayerPricesTest {

    /** The published file as the workflow writes it. 132375 is 1-001H's product. */
    private static String file(String asOf) {
        return """
            {"asOf":"%s","currency":"USD","prices":{
              "132375":{"Foil":{"market":8.05,"low":8.05},"Normal":{"market":0.99,"low":0.52}},
              "500001":{"Foil":{"market":12.5,"low":11.0}},
              "500002":{"Normal":{"market":null,"low":0.25},"Foil":{"market":null,"low":2.0}}}}
            """.formatted(asOf);
    }

    private static final String TODAY = "2026-12-16T20:06:25+00:00";
    private static final String YESTERDAY = "2026-12-15T20:05:10+00:00";

    /**
     * When each load test runs: seven hours after TODAY's prices were taken, so TODAY's file is the
     * newest there can be, while the one after YESTERDAY's is due.
     */
    private static final Instant NOW = Instant.parse("2026-12-17T03:00:00Z");

    /** A download that must not happen. */
    private static final Source NEVER = () -> { throw new AssertionError("downloaded when it need not"); };

    /** A download that fails, as offline. */
    private static final Source OFFLINE = () -> { throw new IOException("offline"); };

    @TempDir Path dir;

    private CardPrice price(int productId) {
        return TcgPlayerPrices.parse(file(TODAY)).byProduct().get(productId);
    }

    // ---------------------------------------------------------------------------------------------
    // What the column shows
    // ---------------------------------------------------------------------------------------------

    @Test
    void theColumnShowsTheNormalPrintingsMarketPrice() {
        CardPrice p = price(132375);
        assertEquals(0.99, p.normal().market());
        assertEquals(0.52, p.normal().low());
        assertEquals(8.05, p.foil().market());
        assertEquals(0.99, p.shown());
    }

    @Test
    void aCardPrintedOnlyInFoilShowsTheFoilsPrice() {
        assertNull(price(500001).normal());
        assertEquals(12.5, price(500001).shown());
    }

    // Too few sales for a market price: the column shows nothing rather than a price of another kind.
    @Test
    void withNoMarketPriceTheColumnShowsNothing() {
        assertNull(price(500002).normal().market());
        assertNull(price(500002).shown());
    }

    // A card's price is that of the product its Buy button opens.
    @Test
    void aCardIsPricedByItsTcgplayerProduct() {
        Snapshot s = TcgPlayerPrices.parse(file(TODAY));
        assertEquals(0.99, s.forSerial("1-001H").shown());
        assertNull(s.forSerial("T-001"), "no product");
        assertNull(s.forSerial(null));
    }

    @Test
    void theTooltipGivesEachPrintingsMarketPriceAndLowestListing() {
        assertEquals(List.of("Normal: $0.99 market, $0.52 lowest listing", "Foil: $8.05 market, $8.05 lowest listing"),
                TcgPlayerPrices.describe(price(132375)));
        assertEquals(List.of("Foil: $12.50 market, $11.00 lowest listing"), TcgPlayerPrices.describe(price(500001)));
        assertEquals(List.of("Normal: no market price, $0.25 lowest listing", "Foil: no market price, $2.00 lowest listing"),
                TcgPlayerPrices.describe(price(500002)));
    }

    // US dollars wherever the user is.
    @Test
    void pricesAreInDollars() {
        assertEquals("$0.05", TcgPlayerPrices.dollars(0.05));
        assertEquals("$1,234.50", TcgPlayerPrices.dollars(1234.5));
    }

    // tcgcsv takes the prices at about 20:00 UTC, which is already the next day east of UTC+4.
    @Test
    void thePricesAreDatedWhereTheUserIs() {
        Snapshot s = TcgPlayerPrices.parse(file(TODAY));
        assertEquals(OffsetDateTime.parse(TODAY), s.asOf());
        assertEquals(LocalDate.of(2026, 12, 16), s.asOfDate(ZoneId.of("America/Los_Angeles")));
        assertEquals(LocalDate.of(2026, 12, 17), s.asOfDate(ZoneId.of("Pacific/Kiritimati")));
    }

    @Test
    void aFileNotInDollarsIsRefused() {
        assertThrows(JSONException.class, () -> TcgPlayerPrices.parse(file(TODAY).replace("USD", "EUR")));
    }

    // ---------------------------------------------------------------------------------------------
    // Which way prices moved
    // ---------------------------------------------------------------------------------------------

    /** A file with the market prices of the one before it, as the workflow writes once it has one. */
    private static final String WITH_PREVIOUS = """
            {"asOf":"%s","previousAsOf":"%s","currency":"USD","prices":{
              "132375":{"Foil":{"market":8.05,"low":8.05,"previousMarket":8.05},
                        "Normal":{"market":0.99,"low":0.52,"previousMarket":0.97}},
              "500001":{"Foil":{"market":12.5,"low":11.0,"previousMarket":13.0}},
              "500002":{"Normal":{"market":null,"low":0.25,"previousMarket":0.3}},
              "500003":{"Normal":{"market":1.5,"low":1.0}},
              "500004":{"Normal":{"market":2.0,"low":1.9,"previousMarket":null}}}}
            """.formatted(TODAY, YESTERDAY);

    private static CardPrice moved(int productId) {
        return TcgPlayerPrices.parse(WITH_PREVIOUS).byProduct().get(productId);
    }

    @Test
    void aPriceThatRoseOrFellSaysSo() {
        assertEquals(Trend.UP, moved(132375).trend(), "$0.97 -> $0.99");
        assertEquals(Trend.DOWN, moved(500001).trend(), "a foil-only card, by its foil: $13.00 -> $12.50");
        assertEquals(Trend.NONE, moved(132375).foil().trend(), "$8.05 both days");
    }

    // The arrow is the shown price's: the normal printing's, even when the foil moved the other way.
    @Test
    void theArrowFollowsThePriceTheColumnShows() {
        CardPrice p = new CardPrice(new Price(1.0, null, 0.9), new Price(5.0, null, 6.0));
        assertEquals(Trend.UP, p.trend());
    }

    @Test
    void withNothingToCompareThereIsNoArrow() {
        assertEquals(Trend.NONE, moved(500002).trend(), "no market price today");
        assertEquals(Trend.NONE, moved(500003).trend(), "not in the file before");
        assertEquals(Trend.NONE, moved(500004).trend(), "no market price the day before");
        assertEquals(Trend.NONE, price(132375).trend(), "a file with no earlier one to compare with");
    }

    // Compared to the cent, so a rounding difference in the file is no rise.
    @Test
    void pricesAreComparedToTheCent() {
        assertEquals(Trend.NONE, new Price(0.3, null, 0.1 + 0.2).trend());
        assertEquals(Trend.UP, new Price(0.31, null, 0.30).trend());
    }

    @Test
    void theTooltipGivesEachPrintingsChange() {
        assertEquals(List.of("Normal: $0.99 market (up from $0.97), $0.52 lowest listing",
                        "Foil: $8.05 market (unchanged), $8.05 lowest listing"),
                TcgPlayerPrices.describe(moved(132375)));
        assertEquals(List.of("Foil: $12.50 market (down from $13.00), $11.00 lowest listing"),
                TcgPlayerPrices.describe(moved(500001)));
        assertEquals(List.of("Normal: no market price, $0.25 lowest listing"), TcgPlayerPrices.describe(moved(500002)));
        assertEquals(List.of("Normal: $1.50 market, $1.00 lowest listing"), TcgPlayerPrices.describe(moved(500003)));
    }

    @Test
    void theFileSaysWhenThePricesItComparesWithWereTaken() {
        Snapshot s = TcgPlayerPrices.parse(WITH_PREVIOUS);
        assertEquals(OffsetDateTime.parse(YESTERDAY), s.previousAsOf());
        assertEquals(LocalDate.of(2026, 12, 15), s.previousAsOfDate(ZoneId.of("America/Los_Angeles")));
        Snapshot first = TcgPlayerPrices.parse(file(TODAY));
        assertNull(first.previousAsOf());
        assertNull(first.previousAsOfDate(ZoneId.of("America/Los_Angeles")));
    }

    // ---------------------------------------------------------------------------------------------
    // Loading
    // ---------------------------------------------------------------------------------------------

    private Path cache() {
        return dir.resolve(TcgPlayerPrices.CACHE_FILE);
    }

    /** Saves {@code body} as if last looked for {@code ago} before {@link #NOW}. */
    private void saved(String body, Duration ago) throws IOException {
        Files.writeString(cache(), body, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(cache(), FileTime.from(NOW.minus(ago)));
    }

    /** When the app last looked for a newer file, as the saved file's modified time records it. */
    private Instant lastLooked() throws IOException {
        return Files.getLastModifiedTime(cache()).toInstant();
    }

    /** A download of {@code body} that counts itself in {@code count[0]}. */
    private static Source counting(String body, int[] count) {
        return () -> {
            count[0]++;
            return body;
        };
    }

    @Test
    void aDownloadIsSavedForNextTime() throws IOException {
        Snapshot s = TcgPlayerPrices.load(cache(), NOW, () -> file(TODAY));
        assertEquals(OffsetDateTime.parse(TODAY), s.asOf());
        assertEquals(file(TODAY), Files.readString(cache(), StandardCharsets.UTF_8));
        assertEquals(NOW, lastLooked());
        assertFalse(Files.exists(dir.resolve(TcgPlayerPrices.CACHE_FILE + ".tmp")));
    }

    // tcgcsv takes prices once a day: until a day after TODAY's, there can be nothing newer.
    @Test
    void untilTheNextFileIsDueTheSavedPricesServeWithNoDownload() throws IOException {
        saved(file(TODAY), Duration.ofHours(6));
        assertEquals(OffsetDateTime.parse(TODAY), TcgPlayerPrices.load(cache(), NOW, NEVER).asOf());
        assertEquals(OffsetDateTime.parse(TODAY),
                TcgPlayerPrices.load(cache(), Instant.parse("2026-12-17T20:00:00Z"), NEVER).asOf(),
                "20:00 UTC the next day, six minutes before it is due");
    }

    @Test
    void aNewFileServesUntilTheOneAfterIsDue() throws IOException {
        saved(file(YESTERDAY), Duration.ofHours(2));
        assertEquals(OffsetDateTime.parse(TODAY), TcgPlayerPrices.load(cache(), NOW, () -> file(TODAY)).asOf());
        assertEquals(file(TODAY), Files.readString(cache(), StandardCharsets.UTF_8));
        assertEquals(OffsetDateTime.parse(TODAY),
                TcgPlayerPrices.load(cache(), NOW.plus(TcgPlayerPrices.RECHECK.multipliedBy(2)), NEVER).asOf());
    }

    // Due, but the workflow has not published it yet: each look finds YESTERDAY's again.
    @Test
    void whileTheNextFileIsLateTheAppLooksAtMostEveryFiveMinutes() throws IOException {
        int[] downloads = {0};
        Source notYet = counting(file(YESTERDAY), downloads);
        saved(file(YESTERDAY), Duration.ofMinutes(4));
        TcgPlayerPrices.load(cache(), NOW, notYet);
        assertEquals(0, downloads[0], "looked 4 minutes ago");

        Instant later = NOW.plus(Duration.ofMinutes(2));
        assertEquals(OffsetDateTime.parse(YESTERDAY), TcgPlayerPrices.load(cache(), later, notYet).asOf());
        assertEquals(1, downloads[0], "6 minutes since the last look");
        assertEquals(later, lastLooked());

        TcgPlayerPrices.load(cache(), later.plus(Duration.ofMinutes(1)), notYet);
        assertEquals(1, downloads[0], "a minute since the last look");
        TcgPlayerPrices.load(cache(), later.plus(TcgPlayerPrices.RECHECK), notYet);
        assertEquals(2, downloads[0]);
    }

    // GitHub's cache can serve the file before the one saved, for up to 5 minutes after a publish.
    @Test
    void anOlderDownloadDoesNotReplaceNewerPrices() throws IOException {
        saved(file(TODAY), Duration.ofHours(1));
        Instant due = Instant.parse("2026-12-17T21:00:00Z");
        assertEquals(OffsetDateTime.parse(TODAY), TcgPlayerPrices.load(cache(), due, () -> file(YESTERDAY)).asOf());
        assertEquals(file(TODAY), Files.readString(cache(), StandardCharsets.UTF_8));
        assertEquals(due, lastLooked());
    }

    // A file dated after now means the clock is behind: waiting a day from its date could mean never looking.
    @Test
    void withTheClockBehindTheFileTheAppStillLooks() throws IOException {
        Instant behind = Instant.parse("2026-12-01T12:00:00Z");
        saved(file(TODAY), Duration.ZERO);
        Files.setLastModifiedTime(cache(), FileTime.from(behind.minus(Duration.ofHours(1))));
        int[] downloads = {0};
        TcgPlayerPrices.load(cache(), behind, counting(file(TODAY), downloads));
        assertEquals(1, downloads[0]);
    }

    // They carry their own date, which the Card Browser shows under the table.
    @Test
    void offlineTheLastSavedPricesServeHoweverOld() throws IOException {
        saved(file(YESTERDAY), Duration.ofDays(3));
        assertEquals(OffsetDateTime.parse(YESTERDAY), TcgPlayerPrices.load(cache(), NOW, OFFLINE).asOf());
    }

    @Test
    void aDownloadThatIsNotThePricesFileLeavesTheSavedOnes() throws IOException {
        saved(file(YESTERDAY), Duration.ofDays(1));
        Snapshot s = TcgPlayerPrices.load(cache(), NOW, () -> "<html>Rate limited</html>");
        assertEquals(OffsetDateTime.parse(YESTERDAY), s.asOf());
        assertEquals(file(YESTERDAY), Files.readString(cache(), StandardCharsets.UTF_8));
    }

    // The toggle then pops back out.
    @Test
    void withNothingSavedAndNoDownloadThereAreNoPrices() {
        assertNull(TcgPlayerPrices.load(cache(), NOW, OFFLINE));
    }

    @Test
    void anUnreadableSaveIsDownloadedOver() throws IOException {
        saved("{ half a file", Duration.ofMinutes(5));
        assertNotNull(TcgPlayerPrices.load(cache(), NOW, () -> file(TODAY)));
        assertEquals(file(TODAY), Files.readString(cache(), StandardCharsets.UTF_8));
    }
}
