package shufflingway;

import java.awt.Component;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.swing.JOptionPane;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Links to TCGplayer, where the cards Shufflingway shows can be bought: the Deck Manager's Buy Deck
 * button opens a {@link #deckUrl}, and the Card Browser's Buy on TCGplayer a {@link #cardUrl}. Every one
 * goes out through Shufflingway's affiliate link ({@link #affiliate}), and opens through
 * {@link #openAfterDisclosure}, which asks first with the affiliate disclosure.
 *
 * <p>Mass Entry finds cards by TCGplayer's names, which are not always the card's own: TCGplayer
 * tells apart the printings that share a name ("Cloud (Common)", "Squire (Male Unit)",
 * "Machina LB") and adds to others ("Cocytus EX"). Each line therefore names its card as
 * TCGplayer does, read from the {@code names} of {@link #MAPPING}, which
 * {@code tools/tcgplayer_mapping.py} generates from TCGplayer's catalog.
 *
 * <p>Checked in a browser on 2026-11-27: a {@link #deckUrl} opens Mass Entry for Final Fantasy
 * TCG with the deck's list filled in, where the buyer then chooses foil or non-foil and the like.
 * The two cards it could not find then, Cocytus and Squire, were the ones TCGplayer names
 * differently, which the {@code names} now cover.
 */
public final class TcgPlayer {

    private TcgPlayer() {}

    /**
     * Shown to the user before any link that could earn Shufflingway a commission opens, so they
     * know before they buy. On its own it does not say the link is an affiliate link:
     * {@link #purchaseQuestion} puts it under a question that does.
     */
    public static final String DISCLOSURE =
            "Any commission earned helps support server and development costs.";

    /** A card's TCGplayer product page, less the product ID. */
    static final String PRODUCT = "https://www.tcgplayer.com/product/";

    /** TCGplayer's Mass Entry page, which fills the cart from a typed list of cards. */
    static final String MASS_ENTRY = "https://www.tcgplayer.com/massentry";

    /** The product line Mass Entry is set to, as TCGplayer names the game. */
    static final String PRODUCT_LINE = "Final Fantasy TCG";

    /** Between Mass Entry lines in the {@code c} parameter. */
    private static final String LINE_BREAK = "||";

    /** Each card's TCGplayer product, and TCGplayer's name for the cards it names differently. */
    static final String MAPPING = "/data/tcgplayer_products.json";

    /** {@link #MAPPING}, by serial; read once, on first use. */
    private static final class Mapping {
        /** Each card's TCGplayer product ID. */
        static final Map<String, Integer> PRODUCTS;
        /** TCGplayer's names for the cards it names differently. */
        static final Map<String, String> NAMES;

        static {
            JSONObject json = read();
            JSONObject products = json.optJSONObject("products");
            JSONObject names = json.optJSONObject("names");
            Map<String, Integer> p = new HashMap<>();
            if (products != null) for (String serial : products.keySet()) p.put(serial, products.getInt(serial));
            Map<String, String> n = new HashMap<>();
            if (names != null) for (String serial : names.keySet()) n.put(serial, names.getString(serial));
            PRODUCTS = Map.copyOf(p);
            NAMES = Map.copyOf(n);
        }

        private static JSONObject read() {
            try (InputStream in = TcgPlayer.class.getResourceAsStream(MAPPING)) {
                if (in != null) return new JSONObject(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException | JSONException e) {
                // Then no card has a product page, and each goes into Mass Entry by its own name,
                // which finds most of them.
            }
            return new JSONObject();
        }
    }

    /** {@code serial}'s card as TCGplayer names it: its entry in the mapping's names, or {@code name}. */
    static String tcgplayerName(String serial, String name) {
        return serial == null ? name : Mapping.NAMES.getOrDefault(serial, name);
    }

    /**
     * {@code serial}'s TCGplayer product ID, or {@code null} if it has none: a Crystal token, a card
     * the mapping did not match, or one from a set newer than the mapping.
     */
    static Integer productId(String serial) {
        return serial == null ? null : Mapping.PRODUCTS.get(serial);
    }

    /** A link to {@code serial}'s product page, through {@link #affiliate}; {@code null} if it has none. */
    static String cardUrl(String serial) {
        Integer id = productId(serial);
        return id == null ? null : affiliate(PRODUCT + id);
    }

    /**
     * The question every link asks before it opens: whether to buy {@code what} through the
     * affiliate link, with {@link #DISCLOSURE} under it.
     *
     * @param what what the link buys, as "this deck"
     */
    static String purchaseQuestion(String what) {
        return "Buy " + what + " on TCGplayer via Shufflingway's affiliate link?\n" + DISCLOSURE;
    }

    /**
     * Asks the {@link #purchaseQuestion} for {@code what}, and opens {@code url} in the browser if
     * the user agrees. Every affiliate link opens through here, so none opens without the
     * disclosure.
     */
    static void openAfterDisclosure(Component parent, String title, String what, String url) {
        Object[] options = { "Open TCGplayer", "Cancel" };
        int pick = JOptionPane.showOptionDialog(parent, purchaseQuestion(what), title,
                JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, options[0]);
        if (pick == 0) Browser.open(url);
    }

    /**
     * Shufflingway's affiliate link, from TCGplayer's partner programme (run on impact.com). On
     * its own it lands on TCGplayer's home page; {@link #affiliate} points it elsewhere.
     */
    static final String AFFILIATE_LINK = "https://partner.tcgplayer.com/c/8313368/1780961/21018";

    /**
     * {@code destination} as an affiliate link, so the purchases it leads to are credited to
     * Shufflingway. Every link to TCGplayer goes out through here.
     *
     * <p>It is {@link #AFFILIATE_LINK} with {@code destination} encoded whole into its {@code u}
     * parameter, the programme's deep link: the click is recorded, then the browser is sent on to
     * {@code destination} as it was given.
     */
    static String affiliate(String destination) {
        return AFFILIATE_LINK + "?u=" + encode(destination);
    }

    /**
     * A link to Mass Entry with {@code rows}' cards filled in, through {@link #affiliate}. The
     * deck's Limit Break cards belong in it with the rest: they are cards the player needs too.
     *
     * @param rows the deck as the Deck Manager holds it: copies, serial, name, …; rows with no
     *             copies are left out
     */
    static String deckUrl(Collection<Object[]> rows) {
        List<String> lines = new ArrayList<>();
        for (Object[] r : rows) {
            int copies = r[0] instanceof Number n ? n.intValue() : 0;
            if (copies > 0) lines.add(massEntryLine(copies, (String) r[2], (String) r[1]));
        }
        return affiliate(MASS_ENTRY
                + "?productline=" + encode(PRODUCT_LINE)
                + "&c=" + encode(String.join(LINE_BREAK, lines)));
    }

    /** One Mass Entry line: the copies and the card as TCGplayer names it, as "3 Cloud (Common)". */
    static String massEntryLine(int copies, String name, String serial) {
        return copies + " " + tcgplayerName(serial, name);
    }

    /** {@code s} encoded for a query string, its spaces as {@code %20}, as browsers send them. */
    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
