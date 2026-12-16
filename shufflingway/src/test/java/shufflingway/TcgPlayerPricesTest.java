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
import shufflingway.TcgPlayerPrices.Snapshot;
import shufflingway.TcgPlayerPrices.Source;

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

    /** When each load test runs: seven hours after TODAY's prices were taken. */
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
    // Loading
    // ---------------------------------------------------------------------------------------------

    private Path cache() {
        return dir.resolve(TcgPlayerPrices.CACHE_FILE);
    }

    /** Saves {@code body} as if downloaded {@code ago} before {@link #NOW}. */
    private void saved(String body, Duration ago) throws IOException {
        Files.writeString(cache(), body, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(cache(), FileTime.from(NOW.minus(ago)));
    }

    @Test
    void aDownloadIsSavedForNextTime() throws IOException {
        Snapshot s = TcgPlayerPrices.load(cache(), NOW, () -> file(TODAY));
        assertEquals(OffsetDateTime.parse(TODAY), s.asOf());
        assertEquals(file(TODAY), Files.readString(cache(), StandardCharsets.UTF_8));
        assertFalse(Files.exists(dir.resolve(TcgPlayerPrices.CACHE_FILE + ".tmp")));
    }

    @Test
    void pricesDownloadedWithinTheHourServeWithoutDownloadingAgain() throws IOException {
        saved(file(TODAY), Duration.ofMinutes(50));
        assertEquals(OffsetDateTime.parse(TODAY), TcgPlayerPrices.load(cache(), NOW, NEVER).asOf());
    }

    @Test
    void olderPricesAreReplacedByANewDownload() throws IOException {
        saved(file(YESTERDAY), Duration.ofHours(2));
        assertEquals(OffsetDateTime.parse(TODAY), TcgPlayerPrices.load(cache(), NOW, () -> file(TODAY)).asOf());
        assertEquals(file(TODAY), Files.readString(cache(), StandardCharsets.UTF_8));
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
