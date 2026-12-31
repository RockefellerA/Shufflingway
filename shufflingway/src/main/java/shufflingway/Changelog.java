package shufflingway;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The releases in {@code /data/changelog.txt}, a hand-maintained resource, newest first.
 *
 * <p>A {@code [version]} line opens each release and a {@code - } line is one change in it, all on
 * the one line. Any other line is ignored. The website reads the same file from GitHub by the same
 * rules.
 */
public final class Changelog {

	private static final String RESOURCE = "/data/changelog.txt";

	private static final Pattern VERSION_LINE = Pattern.compile("^\\[(.+)\\]$");
	private static final Pattern CHANGE_LINE  = Pattern.compile("^-\\s+(.+)$");

	/** One release: its version as the file prints it, and its changes in file order. */
	public record Release(String version, List<String> changes) {}

	private Changelog() {}

	/** Every release in the changelog bundled with the app, in file order. */
	public static List<Release> releases() {
		try (InputStream in = Changelog.class.getResourceAsStream(RESOURCE)) {
			if (in == null) throw new IllegalStateException(RESOURCE + " is missing from the build");
			return parse(new InputStreamReader(in, StandardCharsets.UTF_8));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	static List<Release> parse(Reader reader) throws IOException {
		List<Release> releases = new ArrayList<>();
		BufferedReader lines = new BufferedReader(reader);
		String line;
		while ((line = lines.readLine()) != null) {
			line = line.strip();
			Matcher m;
			if ((m = VERSION_LINE.matcher(line)).matches()) {
				releases.add(new Release(m.group(1), new ArrayList<>()));
			} else if (!releases.isEmpty() && (m = CHANGE_LINE.matcher(line)).matches()) {
				releases.getLast().changes().add(m.group(1));
			}
		}
		return releases;
	}
}
