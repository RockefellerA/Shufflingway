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
import java.nio.file.attribute.FileTime;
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
 * more about them than that they are TCGplayer's on that date. Each file also carries the market
 * prices of the file it replaced, usually the day before ({@link Snapshot#previousAsOf}), so every
 * copy of the app shows the same day's change, however long since it last downloaded.
 */
final class TcgPlayerPrices {

    private TcgPlayerPrices() {}

    /**
     * Where the workflow publishes the prices: the repository's prices branch. Its format is in
     * {@code .github/scripts/tcgplayer_prices.py}, which writes it.
     */
    static final String URL = "https://raw.githubusercontent.com/RockefellerA/Shufflingway/prices/prices.json";

    /**
     * The last good download, in the app's data folder. Its modified time is when the app last
     * looked for a newer one, whether or not it found one.
     */
    static final String CACHE_FILE = "tcgplayer_prices.json";

    /**
     * How long after a file's {@link Snapshot#asOf} the next one can appear. tcgcsv takes prices
     * once a day, so until then the saved file is the newest there is, and the app does not look.
     */
    static final Duration NEXT_FILE = Duration.ofHours(24);

    /**
     * Once the next file is due, how long to wait between looks while it has not appeared: the
     * workflow publishes it an hour or so after tcgcsv takes the prices, or later if a run is late.
     * GitHub serves the file from a cache that holds it up to 5 minutes, so looking more often
     * would not see a newer one any sooner.
     */
    static final Duration RECHECK = Duration.ofMinutes(5);

    /**
     * One printing's prices in US dollars: TCGplayer's market price, null when there have been
     * too few sales for one, and its lowest listing. {@code previousMarket} is the market price in
     * the file before this one ({@link Snapshot#previousAsOf}); null if that file had none for the
     * printing, or there was no such file.
     */
    record Price(Double market, Double low, Double previousMarket) {
        /** Which way the market price moved since {@code previousMarket}, to the cent. */
        Trend trend() {
            if (market == null || previousMarket == null) return Trend.NONE;
            return Trend.of(Long.compare(Math.round(market * 100), Math.round(previousMarket * 100)));
        }
    }

    /** Which way a price moved: {@link #NONE} when it did not, or there is nothing to compare it with. */
    enum Trend {
        UP, DOWN, NONE;

        static Trend of(int comparison) {
            return comparison > 0 ? UP : comparison < 0 ? DOWN : NONE;
        }
    }

    /** A card's prices: its normal printing's and its foil's, either null if TCGplayer lists none. */
    record CardPrice(Price normal, Price foil) {
        /**
         * The price the column shows and sorts by: the normal printing's market price, or the
         * foil's for a card printed only in foil. Null when that printing has no market price:
         * the column then shows nothing rather than a price of another kind.
         */
        Double shown() {
            Price p = shownPrinting();
            return p == null ? null : p.market();
        }

        /** Which way {@link #shown} moved since the file before. */
        Trend trend() {
            Price p = shownPrinting();
            return p == null ? Trend.NONE : p.trend();
        }

        private Price shownPrinting() {
            return normal != null ? normal : foil;
        }
    }

    /**
     * One day's prices, by product ID, and when tcgcsv took them; {@code previousAsOf} is when it
     * took the ones each {@link Price#previousMarket} comes from, or null if there were none.
     */
    record Snapshot(OffsetDateTime asOf, OffsetDateTime previousAsOf, Map<Integer, CardPrice> byProduct) {
        /** {@code serial}'s prices, or null: it has no TCGplayer product, or the product no price. */
        CardPrice forSerial(String serial) {
            Integer id = TcgPlayer.productId(serial);
            return id == null ? null : byProduct.get(id);
        }

        /** The day {@link #asOf} falls on in {@code zone}. */
        LocalDate asOfDate(ZoneId zone) {
            return asOf.atZoneSameInstant(zone).toLocalDate();
        }

        /** The day {@link #previousAsOf} falls on in {@code zone}, or null if there is none. */
        LocalDate previousAsOfDate(ZoneId zone) {
            return previousAsOf == null ? null : previousAsOf.atZoneSameInstant(zone).toLocalDate();
        }
    }

    /** {@code dollars} as US dollars, as "$1,234.50". */
    static String dollars(double dollars) {
        return NumberFormat.getCurrencyInstance(Locale.US).format(dollars);
    }

    /**
     * {@code price}'s printings, a line each, as "Foil: $8.05 market (up from $7.90), $7.50 lowest
     * listing". The change in brackets is since the file before, where it had the printing.
     */
    static List<String> describe(CardPrice price) {
        List<String> lines = new ArrayList<>();
        if (price.normal() != null) lines.add(describe("Normal", price.normal()));
        if (price.foil() != null) lines.add(describe("Foil", price.foil()));
        return lines;
    }

    private static String describe(String printing, Price p) {
        String market = p.market() == null ? "no market price" : dollars(p.market()) + " market" + change(p);
        String low = p.low() == null ? "" : ", " + dollars(p.low()) + " lowest listing";
        return printing + ": " + market + low;
    }

    /** The market price's change since the file before, in brackets after it; "" if there is nothing to compare. */
    private static String change(Price p) {
        if (p.previousMarket() == null) return "";
        return switch (p.trend()) {
            case UP -> " (up from " + dollars(p.previousMarket()) + ")";
            case DOWN -> " (down from " + dollars(p.previousMarket()) + ")";
            case NONE -> " (unchanged)";
        };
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
        OffsetDateTime previousAsOf = root.isNull("previousAsOf") ? null : OffsetDateTime.parse(root.getString("previousAsOf"));
        JSONObject prices = root.getJSONObject("prices");
        Map<Integer, CardPrice> byProduct = new HashMap<>();
        for (String id : prices.keySet()) {
            JSONObject p = prices.getJSONObject(id);
            byProduct.put(Integer.valueOf(id), new CardPrice(price(p.optJSONObject("Normal")),
                    price(p.optJSONObject("Foil"))));
        }
        return new Snapshot(asOf, previousAsOf, Map.copyOf(byProduct));
    }

    private static Price price(JSONObject o) {
        return o == null ? null : new Price(number(o, "market"), number(o, "low"), number(o, "previousMarket"));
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
        return load(() -> {});
    }

    /**
     * {@link #load()}, running {@code onDownload} on the loading thread just before it goes to the
     * network: not at all when the saved prices serve.
     */
    static Snapshot load(Runnable onDownload) {
        return load(AppPaths.appDataDir().resolve(CACHE_FILE), Instant.now(), () -> {
            onDownload.run();
            return download();
        });
    }

    /**
     * The newest prices to be had. The prices saved in {@code cache} serve until the next file is
     * due ({@link #NEXT_FILE}), with no download at all. After that the app downloads from
     * {@code source} at most every {@link #RECHECK}, and saves whatever it gets that is not older
     * than what it has; a newer file moves the next due time on a day.
     *
     * <p>When a download fails or is not a file the workflow writes, the saved prices however old,
     * which carry their own date. Null only when there are none at all.
     */
    static Snapshot load(Path cache, Instant now, Source source) {
        Snapshot saved = read(cache);
        if (saved != null && !shouldLook(saved, cache, now)) return saved;
        try {
            String body = source.fetch();
            Snapshot fresh = parse(body);
            if (saved != null && fresh.asOf().isBefore(saved.asOf())) {
                // GitHub's cache serving the file before the saved one: keep the newer prices.
                lookedAt(cache, now);
                return saved;
            }
            save(cache, body);
            lookedAt(cache, now);
            return fresh;
        } catch (IOException | JSONException | DateTimeParseException | NumberFormatException e) {
            return saved;
        }
    }

    /**
     * Whether to look for a file newer than {@code saved}: once the next is due, and not within
     * {@link #RECHECK} of the last look. Also when {@code saved} is dated after {@code now}, which
     * means the computer's clock is behind; waiting a day from then could mean never looking again.
     */
    private static boolean shouldLook(Snapshot saved, Path cache, Instant now) {
        Instant asOf = saved.asOf().toInstant();
        if (!asOf.isAfter(now) && now.isBefore(asOf.plus(NEXT_FILE))) return false;
        try {
            return !Files.getLastModifiedTime(cache).toInstant().isAfter(now.minus(RECHECK));
        } catch (IOException e) {
            return true;
        }
    }

    /** Records {@code now} as when the app last looked for a newer file, in {@code cache}'s modified time. */
    private static void lookedAt(Path cache, Instant now) {
        try {
            Files.setLastModifiedTime(cache, FileTime.from(now));
        } catch (IOException ignored) {
            // Then the next opening looks again a little sooner than it need.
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
