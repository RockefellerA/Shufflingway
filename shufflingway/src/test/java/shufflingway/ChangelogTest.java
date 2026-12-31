package shufflingway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import shufflingway.Changelog.Release;

class ChangelogTest {

	@Test
	void eachVersionLineOpensARelease() throws IOException {
		List<Release> releases = Changelog.parse(new StringReader("""
				# Shufflingway changelog
				- before any release

				[1.2.3]
				- Added [this] - and that.
				- Fixed it.

				[1.2.2]
				- Older.
				"""));
		assertEquals(List.of(
				new Release("1.2.3", List.of("Added [this] - and that.", "Fixed it.")),
				new Release("1.2.2", List.of("Older."))), releases);
	}

	@Test
	void windowsLineEndingsReadTheSame() throws IOException {
		assertEquals(List.of(new Release("1.0", List.of("One.", "Two."))),
				Changelog.parse(new StringReader("[1.0]\r\n- One.\r\n- Two.\r\n")));
	}

	/**
	 * Nothing in the bundled file is dropped by the parser, such as the second line of a change
	 * wrapped over two. The website reads the file by the same rules.
	 */
	@Test
	void everyLineOfTheBundledFileIsRead() throws IOException {
		List<String> read = new ArrayList<>();
		for (Release release : Changelog.releases()) {
			assertFalse(release.changes().isEmpty(), release.version() + " lists its changes");
			read.add("[" + release.version() + "]");
			for (String change : release.changes()) read.add("- " + change);
		}
		try (InputStream in = Changelog.class.getResourceAsStream("/data/changelog.txt")) {
			List<String> printed = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines()
					.map(String::strip).filter(l -> !l.isEmpty() && !l.startsWith("#")).toList();
			assertEquals(printed, read);
		}
	}

	/** The website shows the first few releases in the file as the latest. */
	@Test
	void theBundledFileIsNewestFirst() {
		List<Release> releases = Changelog.releases();
		for (int i = 1; i < releases.size(); i++) {
			String newer = releases.get(i - 1).version(), older = releases.get(i).version();
			assertTrue(Arrays.compare(numbers(newer), numbers(older)) > 0, newer + " comes before " + older);
		}
	}

	private static int[] numbers(String version) {
		return Arrays.stream(version.split("\\.")).mapToInt(Integer::parseInt).toArray();
	}
}
