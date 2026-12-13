package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The links the Deck Manager's Buy Deck button and the Card Browser's Buy on TCGplayer open. */
class TcgPlayerTest {

    /** A deck row as the Deck Manager holds it: copies, serial, name, type, Element, cost. */
    private static Object[] row(int copies, String serial, String name) {
        return new Object[] { copies, serial, name, "Forward", "Fire", 3, 7000, null, null, null };
    }

    private static List<Object[]> deck(Object[]... rows) {
        return Arrays.asList(rows);
    }

    /** The decoded parameter {@code name} of {@code url}. */
    private static String parameter(String url, String name) {
        String query = URI.create(url).getRawQuery();
        for (String part : query.split("&"))
            if (part.startsWith(name + "="))
                return URLDecoder.decode(part.substring(name.length() + 1), StandardCharsets.UTF_8);
        throw new AssertionError("no " + name + " parameter in " + url);
    }

    /** Where the affiliate link {@code url} sends the browser on to. */
    private static String destination(String url) {
        assertTrue(url.startsWith(TcgPlayer.AFFILIATE_LINK + "?u="), url);
        return parameter(url, "u");
    }

    /** The Mass Entry list a deck link fills in: the {@code c} parameter of its destination. */
    private static String massEntryList(String url) {
        return parameter(destination(url), "c");
    }

    // Serials no card has, so these read the deck's own names, whatever TCGplayer calls real cards.
    @Test
    void aDeckLinkFillsMassEntryWithEachCardAndItsCopies() {
        String url = TcgPlayer.deckUrl(deck(
                row(3, "T-001", "Alpha"),
                row(2, "T-002", "Beta Gamma"),
                row(1, "T-003", "Delta")));
        assertTrue(destination(url).startsWith(TcgPlayer.MASS_ENTRY + "?productline=Final%20Fantasy%20TCG&c="), url);
        assertEquals("3 Alpha||2 Beta Gamma||1 Delta", massEntryList(url));
    }

    // A browser has to be able to open it as it is: no raw spaces, quotes or ampersands from a
    // card's name may reach the query string unencoded.
    @Test
    void namesWithPunctuationAreEncodedIntoAValidLink() {
        String url = TcgPlayer.deckUrl(deck(row(1, "T-001", "Auron & \"Yuna\" (FFX)")));
        assertTrue(url.matches("[\\x21-\\x7e]+"), "only printable, unspaced ASCII: " + url);
        URI.create(url);   // throws on anything a browser could not take as it is
        assertEquals("1 Auron & \"Yuna\" (FFX)", massEntryList(url));
    }

    @Test
    void aRowWithNoCopiesIsLeftOut() {
        assertEquals("2 Alpha", massEntryList(TcgPlayer.deckUrl(deck(row(2, "T-001", "Alpha"), row(0, "T-002", "Gone")))));
    }

    // The two cards Mass Entry could not find under their own names, in a browser on 2026-11-27.
    @Test
    void cardsTcgplayerNamesDifferentlyGoByItsName() {
        assertEquals("Cocytus EX", TcgPlayer.tcgplayerName("8-031R", "Cocytus"));
        // One name, two cards: TCGplayer tells them apart, and the serial says which is which.
        assertEquals("Squire (Female Unit)", TcgPlayer.tcgplayerName("1-025C", "Squire"));
        assertEquals("Squire (Male Unit)",   TcgPlayer.tcgplayerName("1-026C", "Squire"));
        assertEquals("2 Squire (Female Unit)||1 Cocytus EX", massEntryList(TcgPlayer.deckUrl(deck(
                row(2, "1-025C", "Squire"), row(1, "8-031R", "Cocytus")))));
    }

    @Test
    void aCardTcgplayerNamesTheSameKeepsItsOwnName() {
        assertEquals("Machina", TcgPlayer.tcgplayerName("22-013C", "Machina"));
        assertEquals("Alpha", TcgPlayer.tcgplayerName("T-001", "Alpha"));
    }

    @Test
    void aCardLinkOpensItsProductPage() {
        assertEquals(Integer.valueOf(132375), TcgPlayer.productId("1-001H"));
        assertEquals(TcgPlayer.PRODUCT + "132375", destination(TcgPlayer.cardUrl("1-001H")));
    }

    // Crystal tokens, and cards from a set newer than the mapping: the Card Browser's Buy is greyed out.
    @Test
    void aCardTcgplayerDoesNotListHasNoLink() {
        assertNull(TcgPlayer.productId("T-001"));
        assertNull(TcgPlayer.cardUrl("T-001"));
        assertNull(TcgPlayer.cardUrl(null));
    }

    // Every link asks this before it opens: it names the affiliate link, with the disclosure under it.
    @Test
    void thePurchaseQuestionNamesTheAffiliateLinkAndCarriesTheDisclosure() {
        assertEquals("Buy this deck on TCGplayer via Shufflingway's affiliate link?\n"
                        + "Any commission earned helps support server and development costs.",
                TcgPlayer.purchaseQuestion("this deck"));
    }

    // The programme's deep link: the affiliate link with the destination as its one parameter.
    @Test
    void theAffiliateLinkCarriesTheDestinationInItsUParameter() {
        String dest = "https://www.tcgplayer.com/product/132375";
        String url = TcgPlayer.affiliate(dest);
        assertEquals(TcgPlayer.AFFILIATE_LINK + "?u=https%3A%2F%2Fwww.tcgplayer.com%2Fproduct%2F132375", url);
        assertEquals(dest, destination(url));
    }

    // The Mass Entry link already has a query of its own: its & and = must be encoded into u, or
    // the affiliate link would read productline and c as its own parameters and drop them.
    @Test
    void aDestinationWithItsOwnQueryArrivesWhole() {
        String url = TcgPlayer.deckUrl(deck(row(2, "T-001", "Alpha"), row(1, "T-002", "Beta Gamma")));
        assertEquals(1, URI.create(url).getRawQuery().split("&").length, url);
        assertEquals(TcgPlayer.MASS_ENTRY + "?productline=Final%20Fantasy%20TCG&c=2%20Alpha%7C%7C1%20Beta%20Gamma",
                destination(url));
    }
}
