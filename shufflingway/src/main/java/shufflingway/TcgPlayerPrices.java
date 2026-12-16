package shufflingway;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import org.json.JSONException;
import org.json.JSONObject;

import scraper.AppPaths;

/**
 * The day's TCGplayer prices for the cards, which the Card Browser's Show Prices column shows.
 *
 * <p>The app asks neither TCGplayer nor tcgcsv.com for them. The {@code tcgplayer-prices} workflow
 * pulls them once a day from tcgcsv's mirror of TCGplayer and publishes one file, {@link #URL}; the
 * app downloads that, and keeps the last good copy in its data folder ({@link #CACHE_FILE}) for when
 * it is offline. The file is keyed by TCGplayer product ID, so a card's price is that of its
 * {@link TcgPlayer#productId}, the product its Buy button opens.
 *
 * <p>Prices show with the date tcgcsv took them ({@link Snapshot#asOf}), and nothing here says
 * more about them than that they are TCGplayer's on that date.
 */
final class TcgPlayerPrices {

    private TcgPlayerPrices() {}

    /**
     * Where the workflow publishes the prices: the repository's prices branch. Its format is in
     * {@code .github/scripts/tcgplayer_prices.py}, which writes it.
     */
    static final String URL = "https://raw.githubusercontent.com/RockefellerA/Shufflingway/prices/prices.json";

    /** The last good download, in the app's data folder. */
    static final String CACHE_FILE = "tcgplayer_prices.json";

    /**
     * How long a download serves before the Card Browser asks for a newer one. The workflow
     * publishes once a day; an hour keeps a Card Browser opened all evening from downloading on
     * every opening, and still catches the new day's prices soon after they appear.
     */
    static final Duration REFRESH = Duration.ofHours(1);

    /**
     * One printing's prices in US dollars: TCGplayer's market price, null when there have been
     * too few sales for one, and its lowest listing.
     */
    record Price(Double market, Double low) {}

    /** A card's prices: its normal printing's and its foil's, either null if TCGplayer lists none. */
    record CardPrice(Price normal, Price foil) {
        /**
         * The price the column shows and sorts by: the normal printing's market price, or the
         * foil's for a card printed only in foil. Null when that printing has no market price:
         * the column then shows nothing rather than a price of another kind.
         */
        Double shown() {
            Price p = normal != null ? normal : foil;
            return p == null ? null : p.market();
        }
    }

    /** One day's prices, by product ID, and when tcgcsv took them. */
    record Snapshot(OffsetDateTime asOf, Map<Integer, CardPrice> byProduct) {
        /** {@code serial}'s prices, or null: it has no TCGplayer product, or the product no price. */
        CardPrice forSerial(String serial) {
            Integer id = TcgPlayer.productId(serial);
            return id == null ? null : byProduct.get(id);
        }

        /** The day {@link #asOf} falls on in {@code zone}. */
        LocalDate asOfDate(ZoneId zone) {
            return asOf.atZoneSameInstant(zone).toLocalDate();
        }
    }

    /** {@code dollars} as US dollars, as "$1,234.50". */
    static String dollars(double dollars) {
        return NumberFormat.getCurrencyInstance(Locale.US).format(dollars);
    }

    /** {@code price}'s printings, a line each, as "Foil: $8.05 market, $7.50 lowest listing". */
    static List<String> describe(CardPrice price) {
        List<String> lines = new ArrayList<>();
        if (price.normal() != null) lines.add(describe("Normal", price.normal()));
        if (price.foil() != null) lines.add(describe("Foil", price.foil()));
        return lines;
    }

    private static String describe(String printing, Price p) {
        String market = p.market() == null ? "no market price" : dollars(p.market()) + " market";
        String low = p.low() == null ? "" : ", " + dollars(p.low()) + " lowest listing";
        return printing + ": " + market + low;
    }

    // ---------------------------------------------------------------------------------------------
    // Reading the file
    // ---------------------------------------------------------------------------------------------

    /**
     * Reads the published file.
     *
     * @throws JSONException          if it is not the file the workflow writes, or not in US dollars
     * @throws DateTimeParseException if its asOf is not an ISO 8601 date and time
     * @throws NumberFormatException  if a product ID is not a number
     */
    static Snapshot parse(String json) {
        JSONObject root = new JSONObject(json);
        if (!"USD".equals(root.optString("currency"))) throw new JSONException("not in US dollars");
        OffsetDateTime asOf = OffsetDateTime.parse(root.getString("asOf"));
        JSONObject prices = root.getJSONObject("prices");
        Map<Integer, CardPrice> byProduct = new HashMap<>();
        for (String id : prices.keySet()) {
            JSONObject p = prices.getJSONObject(id);
            byProduct.put(Integer.valueOf(id), new CardPrice(price(p.optJSONObject("Normal")),
                    price(p.optJSONObject("Foil"))));
        }
        return new Snapshot(asOf, Map.copyOf(byProduct));
    }

    private static Price price(JSONObject o) {
        return o == null ? null : new Price(number(o, "market"), number(o, "low"));
    }

    /** {@code key}'s number, or null if it is absent or null. */
    private static Double number(JSONObject o, String key) {
        return o.isNull(key) ? null : o.getDouble(key);
    }

    // ---------------------------------------------------------------------------------------------
    // Loading
    // ---------------------------------------------------------------------------------------------

    /** Where {@link #load} gets the published file from: the network, or a test's stand-in. */
    @FunctionalInterface
    interface Source {
        String fetch() throws IOException;
    }

    /**
     * The newest prices to be had, from {@link #URL} and the app's data folder. Blocking: call it
     * off the EDT. See {@link #load(Path, Instant, Source)}.
     */
    static Snapshot load() {
        return load(AppPaths.appDataDir().resolve(CACHE_FILE), Instant.now(), TcgPlayerPrices::download);
    }

    /**
     * The newest prices to be had: those saved in {@code cache} if they were downloaded less than
     * {@link #REFRESH} ago, and otherwise a fresh download from {@code source}, which replaces them.
     * When the download fails or is not a file the workflow writes, the saved prices however old,
     * which carry their own date. Null only when there are none at all.
     */
    static Snapshot load(Path cache, Instant now, Source source) {
        if (downloadedSince(cache, now.minus(REFRESH))) {
            Snapshot saved = read(cache);
            if (saved != null) return saved;
        }
        try {
            String body = source.fetch();
            Snapshot fresh = parse(body);
            save(cache, body);
            return fresh;
        } catch (IOException | JSONException | DateTimeParseException | NumberFormatException e) {
            return read(cache);
        }
    }

    private static boolean downloadedSince(Path cache, Instant since) {
        try {
            return Files.getLastModifiedTime(cache).toInstant().isAfter(since);
        } catch (IOException e) {
            return false;
        }
    }

    /** The prices saved in {@code cache}, or null if there are none or they cannot be read. */
    private static Snapshot read(Path cache) {
        try {
            return parse(Files.readString(cache, StandardCharsets.UTF_8));
        } catch (IOException | JSONException | DateTimeParseException | NumberFormatException e) {
            return null;
        }
    }

    /**
     * Saves a download whole or not at all, so a failure part-way leaves the last good copy. The
     * prices just downloaded serve this session whether or not they could be saved.
     */
    private static void save(Path cache, String body) {
        Path tmp = cache.resolveSibling(cache.getFileName() + ".tmp");
        try {
            Files.writeString(tmp, body, StandardCharsets.UTF_8);
            try {
                Files.move(tmp, cache, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, cache, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) {}
        }
    }

    /** Downloads {@link #URL}, which GitHub sends gzipped (about 45 KB) when asked. */
    private static String download() throws IOException {
        HttpURLConnection conn = (HttpURLConnection) URI.create(URL).toURL().openConnection();
        conn.setRequestProperty("User-Agent", "Shufflingway-App");
        conn.setRequestProperty("Accept-Encoding", "gzip");
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(15000);
        try (InputStream raw = conn.getInputStream();
             InputStream in = "gzip".equalsIgnoreCase(conn.getContentEncoding()) ? new GZIPInputStream(raw) : raw) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }
}
