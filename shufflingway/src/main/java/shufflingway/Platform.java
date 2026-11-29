package shufflingway;

import java.util.Locale;

/** The operating system the app runs on, for the places that look or behave differently on it. */
public final class Platform {

    /** Whether this is macOS. */
    public static final boolean MAC =
            System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");

    private Platform() {}
}
