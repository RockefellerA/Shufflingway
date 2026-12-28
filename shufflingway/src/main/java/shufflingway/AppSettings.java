package shufflingway;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Properties;

import shufflingway.graphics.BoardTexture;
import shufflingway.net.RemoteLobbyExchange;

/**
 * Persists application settings to {@code settings.ini} in the same directory
 * as the card database (see {@link scraper.AppPaths}).
 *
 * All access is through static methods; the file is loaded once on class
 * initialisation and can be saved at any time.
 */
public final class AppSettings {

    private static final String DIR  = scraper.AppPaths.appDataDir().toString();
    private static final String PATH = DIR + File.separator + "settings.ini";
    private static final String CARDBACK_CUSTOM_DIR =
            DIR + File.separator + "cardback" + File.separator + "custom";

    private static final Properties props = new Properties();

    static { load(); }

    private AppSettings() {}

    // -------------------------------------------------------------------------
    // Load / save
    // -------------------------------------------------------------------------

    /** Loads settings from disk, silently ignoring any I/O errors. */
    public static void load() {
        File file = new File(PATH);
        if (!file.exists()) return;
        try (FileInputStream fis = new FileInputStream(file)) {
            props.load(fis);
        } catch (IOException ignored) {}
    }

    /**
     * Writes current settings to disk, creating parent directories as needed.
     * Re-reads the file first and overlays our in-memory props on top so manual
     * edits to keys we don't manage (e.g. the {@code debug=1} gate) survive.
     */
    public static void save() {
        try {
            new File(DIR).mkdirs();
            Properties merged = new Properties();
            File file = new File(PATH);
            if (file.exists()) {
                try (FileInputStream fis = new FileInputStream(file)) {
                    merged.load(fis);
                } catch (IOException ignored) {}
            }
            merged.putAll(props);
            try (FileOutputStream fos = new FileOutputStream(PATH)) {
                merged.store(fos, "Shufflingway Settings");
            }
        } catch (IOException ignored) {}
    }

    // -------------------------------------------------------------------------
    // Settings
    // -------------------------------------------------------------------------

    /** Returns the saved P1 board color selection, or {@code "Light"} if unset or not an element. */
    public static String getP1BoardColor() {
        return ElementColor.boardColorOr(props.getProperty("p1.board.color"), "Light");
    }

    /** Saves the P1 board color selection (call {@link #save()} to persist). */
    public static void setP1BoardColor(String color) {
        props.setProperty("p1.board.color", color);
    }

    /** Returns the saved P2 board color selection, or {@code "Dark"} if unset or not an element. */
    public static String getP2BoardColor() {
        return ElementColor.boardColorOr(props.getProperty("p2.board.color"), "Dark");
    }

    /** Saves the P2 board color selection (call {@link #save()} to persist). */
    public static void setP2BoardColor(String color) {
        props.setProperty("p2.board.color", color);
    }

    /** The texture over P1's field color. Defaults to {@link BoardTexture#NONE}. */
    public static BoardTexture getP1BoardTexture() {
        return BoardTexture.parse(props.getProperty("p1.board.texture"));
    }

    /** Saves the texture over P1's field color (call {@link #save()} to persist). */
    public static void setP1BoardTexture(BoardTexture texture) {
        props.setProperty("p1.board.texture", texture.id());
    }

    /** The texture over P2's field color. Defaults to {@link BoardTexture#NONE}. */
    public static BoardTexture getP2BoardTexture() {
        return BoardTexture.parse(props.getProperty("p2.board.texture"));
    }

    /** Saves the texture over P2's field color (call {@link #save()} to persist). */
    public static void setP2BoardTexture(BoardTexture texture) {
        props.setProperty("p2.board.texture", texture.id());
    }

    /**
     * The window resolutions the user may choose from, smallest first: {@code "WxH"} strings, all
     * 16:9 like the 1920x1080 design grid. Preferences offers those that fit the screen, and the
     * largest that fits opens maximized (see {@link UiScale#opensMaximized}).
     */
    public static final String[] RESOLUTIONS = {
        "1280x720", "1920x1080", "2560x1440"
    };

    /** The window resolution used when none has been chosen and there is no screen to measure. */
    public static final String DEFAULT_RESOLUTION = "1920x1080";

    /**
     * Returns the resolution chosen in Preferences, validated against {@link #RESOLUTIONS}, or null
     * when none has been chosen (or the saved one is no longer offered). {@link UiScale} then picks
     * the largest the screen fits.
     */
    public static String getResolution() {
        String v = props.getProperty("window.resolution");
        for (String r : RESOLUTIONS) if (r.equals(v)) return v;
        return null;
    }

    /** Saves the chosen window resolution (call {@link #save()} to persist). Applies on next launch. */
    public static void setResolution(String res) {
        props.setProperty("window.resolution", res);
    }

    /**
     * The ID of the monitor the window was on when it last closed ({@code GraphicsDevice.getIDstring()}),
     * or {@code null}. A maximized window opens there again.
     */
    public static String getWindowScreen() {
        return props.getProperty("window.screen");
    }

    /** Saves the monitor the window is on (call {@link #save()} to persist). */
    public static void setWindowScreen(String id) {
        props.setProperty("window.screen", id);
    }

    /**
     * Returns which side the info panel is docked to: {@code "left"} or {@code "right"}.
     * Defaults to {@code "left"} if unset (matching the former log position).
     */
    public static String getSidePanelSide() {
        return props.getProperty("side.panel.side", "left");
    }

    /** Saves the side panel docking side (call {@link #save()} to persist). */
    public static void setSidePanelSide(String side) {
        props.setProperty("side.panel.side", side);
    }

    /**
     * Returns the side-panel pixel width saved for {@code resolution}, or {@code defaultW} when
     * that resolution has none.
     *
     * <p>Kept per resolution because how much width the panel can spare depends on it: a width
     * chosen with a 2560x1440 window leaves the board cramped in a 1280x720 one, and the player
     * would have to redo the choice every time they switched.
     *
     * <p>A width saved before this was split per resolution is read as the fallback for every
     * resolution, so an existing preference carries over rather than being silently dropped. It is
     * never written back to, so the first save at any resolution starts the per-resolution set.
     */
    public static int getSidePanelWidth(String resolution, int defaultW) {
        String v = props.getProperty(sidePanelWidthKey(resolution));
        if (v == null) v = props.getProperty("side.panel.width");
        if (v == null) return defaultW;
        try { return Integer.parseInt(v); } catch (NumberFormatException e) { return defaultW; }
    }

    /** Saves the side-panel pixel width for {@code resolution} (call {@link #save()} to persist). */
    public static void setSidePanelWidth(String resolution, int w) {
        props.setProperty(sidePanelWidthKey(resolution), String.valueOf(w));
    }

    private static String sidePanelWidthKey(String resolution) {
        return "side.panel.width." + resolution;
    }

    /** Returns the directory where custom card back images are stored. */
    public static String getCardbackCustomDir() {
        return CARDBACK_CUSTOM_DIR;
    }

    /** Returns the absolute path of the user's custom card back, or {@code ""} if none is set. */
    public static String getCustomCardbackPath() {
        return props.getProperty("cardback.custom.path", "");
    }

    /** Sets the custom card back path (call {@link #save()} to persist). Pass {@code ""} to reset. */
    public static void setCustomCardbackPath(String path) {
        props.setProperty("cardback.custom.path", path);
    }

    // No ui.font.file setting: the typeface is fixed per role in FontLoader. A stale entry left in
    // an existing preferences file is simply ignored.

    /** Returns the counter tint color as a hex string (e.g. {@code "#36b06a"}). Defaults to green. */
    public static String getCounterColor() {
        return props.getProperty("counter.color", CounterColors.DEFAULT);
    }

    /** Sets the counter tint color (call {@link #save()} to persist). */
    public static void setCounterColor(String hex) {
        props.setProperty("counter.color", hex);
    }

    /**
     * The maximum length of a multiplayer username, in characters. Kept short because the name
     * is rendered into fixed-width furniture (the turn pill) that cannot grow to fit it.
     */
    public static final int USERNAME_MAX_LENGTH = 8;

    /**
     * Returns the multiplayer username, trimmed and clamped to {@link #USERNAME_MAX_LENGTH}, or
     * {@code ""} if the user has not chosen one. Callers that display it supply their own fallback
     * wording — "no name set" means different things for the local player and the opponent.
     */
    public static String getUsername() {
        return clampUsername(props.getProperty("multiplayer.username", ""));
    }

    /**
     * Sets the multiplayer username (call {@link #save()} to persist). The value is trimmed and
     * truncated to {@link #USERNAME_MAX_LENGTH}; a blank value clears the setting.
     */
    public static void setUsername(String name) {
        props.setProperty("multiplayer.username", clampUsername(name));
    }

    /**
     * Normalises a username from any source — the settings file or the wire — by taking out what a
     * name may not contain ({@link RemoteLobbyExchange#NAME_BANNED}), trimming it and truncating to
     * {@link #USERNAME_MAX_LENGTH}. Returns {@code ""} for a null or blank name.
     */
    public static String clampUsername(String name) {
        String v = name == null ? "" : RemoteLobbyExchange.withoutBanned(name).trim();
        return v.length() > USERNAME_MAX_LENGTH ? v.substring(0, USERNAME_MAX_LENGTH) : v;
    }

    /** The official relay server, which the remote lobby always offers whatever was used last. */
    public static final String DEFAULT_REMOTE_SERVER = "143.47.117.238";

    /** The relay server last connected to for remote play, or {@link #DEFAULT_REMOTE_SERVER} if none. */
    public static String getRemoteServer() {
        return props.getProperty("multiplayer.remote.server", DEFAULT_REMOTE_SERVER).trim();
    }

    /** The relay server's port as last used, or {@code defaultPort} if none has been. */
    public static int getRemotePort(int defaultPort) {
        String v = props.getProperty("multiplayer.remote.port");
        if (v == null) return defaultPort;
        try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return defaultPort; }
    }

    /** Records the relay server that just accepted a connection (call {@link #save()} to persist). */
    public static void setRemoteServer(String server, int port) {
        props.setProperty("multiplayer.remote.server", server.trim());
        props.setProperty("multiplayer.remote.port", String.valueOf(port));
    }

    /**
     * Whether P1's Main Phases advance by themselves when there is nothing left to do in them, and
     * the opponent's Main Phase priority windows and Stack entries pass likewise. Defaults to
     * {@code true}.
     */
    public static boolean isAutoAdvanceMainPhases() {
        return Boolean.parseBoolean(props.getProperty("gameplay.auto.advance.main.phases", "true"));
    }

    /** Sets the Main Phase auto-advance flag (call {@link #save()} to persist). */
    public static void setAutoAdvanceMainPhases(boolean enabled) {
        props.setProperty("gameplay.auto.advance.main.phases", Boolean.toString(enabled));
    }

    /**
     * Whether decks that break the {@link Banlist} — a banned card, a restricted card over its
     * limit, or a conditional name limit — are refused when choosing decks for a game against the
     * CPU. Set from the New Game dialog, which remembers it. Defaults to {@code false}.
     */
    public static boolean isBanlistAgainstCpu() {
        return Boolean.parseBoolean(props.getProperty("gameplay.banlist.against.cpu", "false"));
    }

    /** Sets the banlist-against-CPU flag (call {@link #save()} to persist). */
    public static void setBanlistAgainstCpu(boolean enabled) {
        props.setProperty("gameplay.banlist.against.cpu", Boolean.toString(enabled));
    }

    /**
     * The format last chosen for a game against the CPU, which decides the decks that may be
     * picked for it. Defaults to {@link DeckFormat#STANDARD}.
     */
    public static DeckFormat getCpuFormat() {
        return DeckFormat.parse(props.getProperty("gameplay.format.cpu", DeckFormat.STANDARD.id()));
    }

    /** Sets the CPU game's format (call {@link #save()} to persist). */
    public static void setCpuFormat(DeckFormat format) {
        props.setProperty("gameplay.format.cpu", format.id());
    }

    /**
     * The {@link Theme} name chosen in Preferences, or {@code null} until one is, which
     * {@link Theme#saved()} reads as the OS's light or dark default.
     */
    public static String getTheme() {
        return props.getProperty("appearance.theme");
    }

    /** Sets the theme (call {@link #save()} to persist). */
    public static void setTheme(String themeName) {
        props.setProperty("appearance.theme", themeName);
    }

    /**
     * How the board marks a Forward that cannot attack or use 《Dull》 abilities yet. Defaults to
     * {@link NotReadyIndicator#NONE}.
     */
    public static NotReadyIndicator getNotReadyIndicator() {
        return NotReadyIndicator.parse(props.getProperty("appearance.not.ready.indicator"));
    }

    /** Sets the not-ready indicator (call {@link #save()} to persist). */
    public static void setNotReadyIndicator(NotReadyIndicator indicator) {
        props.setProperty("appearance.not.ready.indicator", indicator.id());
    }

    /** Whether the Welcome dialog opens at launch. Defaults to {@code true}. */
    public static boolean isShowWelcome() {
        return Boolean.parseBoolean(props.getProperty("startup.show.welcome", "true"));
    }

    /** Sets whether the Welcome dialog opens at launch (call {@link #save()} to persist). */
    public static void setShowWelcome(boolean show) {
        props.setProperty("startup.show.welcome", Boolean.toString(show));
    }

    /**
     * Whether the Card Browser shows its prices column, as its Show Prices toggle was last left.
     * Defaults to {@code false}, so the Card Browser downloads no prices until asked to.
     */
    public static boolean isShowPrices() {
        return Boolean.parseBoolean(props.getProperty("cardbrowser.show.prices", "false"));
    }

    /** Sets whether the Card Browser shows prices (call {@link #save()} to persist). */
    public static void setShowPrices(boolean show) {
        props.setProperty("cardbrowser.show.prices", Boolean.toString(show));
    }

    /** Master switch for every sound the app plays. Defaults to {@code true}. */
    public static boolean isAudioEnabled() {
        return Boolean.parseBoolean(props.getProperty("audio.enabled", "true"));
    }

    /** Sets the audio master switch (call {@link #save()} to persist). */
    public static void setAudioEnabled(boolean enabled) {
        props.setProperty("audio.enabled", Boolean.toString(enabled));
    }

    /** The top of the sound-effect volume scale; the scale runs from 0 (silent) to this. */
    public static final int SFX_VOLUME_MAX = 10;

    /** The sound-effect volume used when none has been chosen. */
    public static final int DEFAULT_SFX_VOLUME = 7;

    /**
     * Returns the sound-effect volume, 0 to {@link #SFX_VOLUME_MAX}. An unset or unreadable value
     * reads as {@link #DEFAULT_SFX_VOLUME}; an out-of-range one (a hand-edited file) is clamped.
     */
    public static int getSfxVolume() {
        String v = props.getProperty("audio.sfx.volume");
        if (v == null) return DEFAULT_SFX_VOLUME;
        try { return clampSfxVolume(Integer.parseInt(v.trim())); }
        catch (NumberFormatException e) { return DEFAULT_SFX_VOLUME; }
    }

    /** Sets the sound-effect volume, clamped to 0..{@link #SFX_VOLUME_MAX} (call {@link #save()} to persist). */
    public static void setSfxVolume(int volume) {
        props.setProperty("audio.sfx.volume", String.valueOf(clampSfxVolume(volume)));
    }

    private static int clampSfxVolume(int volume) {
        return Math.max(0, Math.min(SFX_VOLUME_MAX, volume));
    }

    /**
     * Master switch for the Debug menu. The menu, and with it every debug tool and toggle, is hidden
     * unless {@code settings.ini} contains {@code debug=1}.
     * There is intentionally no setter — users opt in by editing the file by hand.
     */
    public static boolean isDebugEnabled() {
        return "1".equals(props.getProperty("debug", "0"));
    }

    /** Sets {@link #isDebugEnabled()} for this run. For tests only: the app never sets it. */
    static void setDebugEnabledForTests(boolean enabled) {
        if (enabled) props.setProperty("debug", "1");
        else props.remove("debug");
    }

    /**
     * Debug toggle: when {@code true}, the opening-hand mulligan button stays enabled across
     * repeated mulligans (overrides the once-per-game limit). Defaults to {@code false}.
     */
    public static boolean isDebugUnlimitedMulligan() {
        return Boolean.parseBoolean(props.getProperty("debug.unlimited.mulligan", "false"));
    }

    /** Sets the unlimited-mulligan debug flag (call {@link #save()} to persist). */
    public static void setDebugUnlimitedMulligan(boolean enabled) {
        props.setProperty("debug.unlimited.mulligan", Boolean.toString(enabled));
    }

    /**
     * Debug toggle: when {@code true}, P1 always wins the opening coin flip and goes first.
     * Defaults to {@code false} (random 50/50 flip).
     */
    public static boolean isDebugAlwaysWinCoinFlip() {
        return Boolean.parseBoolean(props.getProperty("debug.always.win.coin.flip", "false"));
    }

    /** Sets the always-win-coin-flip debug flag (call {@link #save()} to persist). */
    public static void setDebugAlwaysWinCoinFlip(boolean enabled) {
        props.setProperty("debug.always.win.coin.flip", Boolean.toString(enabled));
    }

    /**
     * Debug toggle: when {@code true}, the CPU logs why it plays as it does beside what it plays
     * ({@code ComputerPlayer.showsReasoning}). Set from the Debug menu. Defaults to {@code false}.
     */
    public static boolean isDebugCpuReasoning() {
        return Boolean.parseBoolean(props.getProperty("debug.cpu.reasoning", "false"));
    }

    /** Sets the CPU-reasoning debug flag (call {@link #save()} to persist). */
    public static void setDebugCpuReasoning(boolean enabled) {
        props.setProperty("debug.cpu.reasoning", Boolean.toString(enabled));
    }
}
