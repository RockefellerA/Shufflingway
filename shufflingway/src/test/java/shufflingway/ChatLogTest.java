package shufflingway;

import static org.junit.jupiter.api.Assertions.*;

import java.awt.Color;
import java.util.List;

import javax.swing.text.AttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import org.junit.jupiter.api.Test;

import shufflingway.net.MatchSetup;

/** Chat as it reaches the game log: what it says, and how it is set apart from the game's lines. */
class ChatLogTest {

	@Test
	void aForgedLineInsideAChatMessageStaysOnTheChatLine() {
		MainWindow mw = new MainWindow();
		String before = mw.gameLogText();

		mw.onChatReceived("gg\n12:00:00  [Net] Your opponent conceded");

		String added = mw.gameLogText().substring(before.length());
		assertEquals(1, added.split("\n").length, "one log line, not two: " + added);
		assertTrue(added.endsWith("[Opponent] gg 12:00:00 [Net] Your opponent conceded\n"), added);
	}

	@Test
	void aMessageThatCleansToNothingLogsNothing() {
		MainWindow mw = new MainWindow();
		String before = mw.gameLogText();
		mw.onChatReceived(" \n\t‮ ");
		assertEquals(before, mw.gameLogText());
	}

	@Test
	void chatLinesAreColouredBySideAndGameLinesAreNot() {
		MainWindow mw = new MainWindow();
		mw.logEntry("[AutoAbility] Cloud — draw 1 card");
		mw.logChat(true, "hello there");
		mw.onChatReceived("hi back");

		assertEquals(ThemeColors.logText(), colourAt(mw, "[AutoAbility]"));
		assertEquals(ThemeColors.logChatYou(), colourAt(mw, "[You]"));
		assertEquals(ThemeColors.logChatYou(), colourAt(mw, "hello there"));
		assertEquals(ThemeColors.logChatOpponent(), colourAt(mw, "[Opponent]"));
		assertEquals(ThemeColors.logChatOpponent(), colourAt(mw, "hi back"));
	}

	@Test
	void theSpeakersTagIsBoldAndTheRestOfTheLineIsNot() {
		MainWindow mw = new MainWindow();
		mw.logChat(true, "hello there");
		mw.logEntry("[AutoAbility] Cloud — draw 1 card");

		assertTrue(boldAt(mw, "[You]"));
		assertFalse(boldAt(mw, "hello there"));
		assertFalse(boldAt(mw, "[AutoAbility]"));
	}

	/** Styled by who logged it: a chat message dressed as a game line is still drawn as chat. */
	@Test
	void aChatMessageShapedLikeAGameLineIsStillChat() {
		MainWindow mw = new MainWindow();
		mw.onChatReceived("[Net] Your opponent conceded");
		assertEquals(ThemeColors.logChatOpponent(), colourAt(mw, "[Net]"));
	}

	/** A cleared log keeps one paragraph with its first line's style, which may have been chat. */
	@Test
	void aLogClearedAfterChatStartsWithAPlainGameLine() throws Exception {
		MainWindow mw = new MainWindow();
		StyledDocument doc = mw.gameLogDocument();
		doc.remove(0, doc.getLength());
		mw.logChat(false, "gl hf");
		doc.remove(0, doc.getLength());   // as a new game's reset does
		mw.logEntry("Game Start");
		assertEquals(ThemeColors.logText(), colourAt(mw, "Game Start"));
	}

	@Test
	void eachSpeakerIsTaggedByTheirUsername() {
		assertEquals("[Alice]", GameLogPanel.chatTag(true, "Alice", "Bob"));
		assertEquals("[Bob]", GameLogPanel.chatTag(false, "Alice", "Bob"));
	}

	@Test
	void aPlayerWithNoUsernameKeepsTheGenericTag() {
		assertEquals("[You]", GameLogPanel.chatTag(true, "", "Bob"));
		assertEquals("[Bob]", GameLogPanel.chatTag(false, "", "Bob"));
		assertEquals("[Alice]", GameLogPanel.chatTag(true, "Alice", null));
		assertEquals("[Opponent]", GameLogPanel.chatTag(false, "Alice", null));
	}

	@Test
	void twoPlayersWithTheSameNameAreToldApartByTheGenericTags() {
		assertEquals("[You]", GameLogPanel.chatTag(true, "Alice", "alice"));
		assertEquals("[Opponent]", GameLogPanel.chatTag(false, "Alice", "alice"));
	}

	/** Outside a networked match there are no names to show, whatever username is set. */
	@Test
	void aLocalGameKeepsTheGenericTags() {
		MainWindow mw = new MainWindow();
		mw.logChat(true, "hello there");
		mw.logChat(false, "hi back");
		assertTrue(mw.gameLogText().contains("[You] hello there"));
		assertTrue(mw.gameLogText().contains("[Opponent] hi back"));
	}

	/** The lines a networked opponent saw naming them "AI" and "P2". */
	@Test
	void theOtherSeatIsNamedInANetworkedMatchsGameLines() {
		assertEquals("[Bob] Selected: Choose 1 Forward. Activate it.",
				GameLogPanel.seatTagsNamed("[AI] Selected: Choose 1 Forward. Activate it.", "[Alice]", "[Bob]"));
		assertEquals("[Bob] Cecil is activated",
				GameLogPanel.seatTagsNamed("[P2] Cecil is activated", "[Alice]", "[Bob]"));
		assertEquals("[Stack] Bob passes — resolving",
				GameLogPanel.seatTagsNamed("[Stack] P2 passes — resolving", "[Alice]", "[Bob]"));
		assertEquals("[AutoAbility] [Bob] auto-accepts Draw 1",
				GameLogPanel.seatTagsNamed("[AutoAbility] [AI] auto-accepts Draw 1", "[Alice]", "[Bob]"));
		assertEquals("[Bob] Auto-accepts: Draw 1",
				GameLogPanel.seatTagsNamed("[P2 AI] Auto-accepts: Draw 1", "[Alice]", "[Bob]"));
	}

	@Test
	void theLocalSeatIsNamedToo() {
		assertEquals("[Priority] Alice passes — Bob may respond.",
				GameLogPanel.seatTagsNamed("[Priority] P1 passes — P2 may respond.", "[Alice]", "[Bob]"));
		assertEquals("[Alice] Mill: \"Cloud\" → Break Zone",
				GameLogPanel.seatTagsNamed("[P1] Mill: \"Cloud\" → Break Zone", "[Alice]", "[Bob]"));
		assertEquals("Reveal: Opponent's deck is empty.",
				GameLogPanel.seatTagsNamed("Reveal: P2's deck is empty.", "[You]", "[Opponent]"),
				"a player with no username keeps the generic name");
	}

	@Test
	void aSeatsPossessiveIsTheNamesPossessive() {
		assertEquals("Cloud → Bob's hand from Break Zone",
				GameLogPanel.seatTagsNamed("Cloud → P2's hand from Break Zone", "[Alice]", "[Bob]"));
		assertEquals("Alice's deck is empty — no damage for this point",
				GameLogPanel.seatTagsNamed("P1's deck is empty — no damage for this point", "[Alice]", "[Bob]"));
		assertEquals("Turn 2 — James's Active Phase",
				GameLogPanel.seatTagsNamed("Turn 2 — P2's Active Phase", "[Alice]", "[James]"));
		assertEquals("Your deck is empty — no damage for this point",
				GameLogPanel.seatTagsNamed("P1's deck is empty — no damage for this point", "[You]", "[Bob]"),
				"no username: \"You\" owns as \"Your\"");
		assertEquals("Cloud → Opponent's hand from Break Zone",
				GameLogPanel.seatTagsNamed("Cloud → P2's hand from Break Zone", "[You]", "[Opponent]"));
	}

	/** A local player with no username is "You", and the line's verb agrees with it. */
	@Test
	void theGenericYouTakesTheVerbsPlainForm() {
		assertEquals("[Priority] You pass — Bob may respond.",
				GameLogPanel.seatTagsNamed("[Priority] P1 passes — P2 may respond.", "[You]", "[Bob]"));
		assertEquals("You take 1 damage (1) — Cloud",
				GameLogPanel.seatTagsNamed("P1 takes 1 damage (1) — Cloud", "[You]", "[Bob]"));
		assertEquals("You control no Forwards — nothing to grant",
				GameLogPanel.seatTagsNamed("P1 controls no Forwards — nothing to grant", "[You]", "[Bob]"));
		assertEquals("Alice takes 1 damage (1) — Cloud",
				GameLogPanel.seatTagsNamed("P1 takes 1 damage (1) — Cloud", "[Alice]", "[Bob]"),
				"a username keeps the verb as printed");
	}

	@Test
	void theGenericYouIsLowerCaseMidLine() {
		assertEquals("Cloud → your hand from Break Zone",
				GameLogPanel.seatTagsNamed("Cloud → P1's hand from Break Zone", "[You]", "[Bob]"));
		assertEquals("Extra Turn — you take one additional turn",
				GameLogPanel.seatTagsNamed("Extra Turn — P1 takes one additional turn", "[You]", "[Bob]"));
	}

	@Test
	void aNameIsWrittenAsItIsAndOnlyOnce() {
		assertEquals("[P1] passes", GameLogPanel.seatTagsNamed("[P2] passes", "[Alice]", "[P1]"),
				"an opponent called P1 is not taken for the local seat");
		assertEquals("[$1 \\o/] Discards Cloud",
				GameLogPanel.seatTagsNamed("[P2] Discards Cloud", "[Alice]", "[$1 \\o/]"));
		assertEquals("Cloud has 7000 power (P20)",
				GameLogPanel.seatTagsNamed("Cloud has 7000 power (P20)", "[Alice]", "[Bob]"),
				"only the whole word is a seat");
	}

	@Test
	void aNetworkedMatchsLogNamesTheOpponent() {
		MatchSetup match = new MatchSetup(0, List.of(), "Their Deck", "Zed Remote", 1L, true, true);
		GameLogPanel panel = new GameLogPanel(() -> match, text -> true);
		panel.logEntry("[Stack] P2 passes — resolving");
		panel.logEntry("[AI] Selected: Choose 1 Forward. Activate it.");
		assertTrue(panel.text().contains("[Stack] Zed Remote passes — resolving"), panel.text());
		assertTrue(panel.text().contains("[Zed Remote] Selected: Choose 1 Forward. Activate it."), panel.text());
	}

	/** Against the CPU the other seat is the AI, and the lines say so. */
	@Test
	void aGameAgainstTheCpuKeepsTheSeatTags() {
		GameLogPanel panel = new GameLogPanel(() -> null, text -> true);
		panel.logEntry("[AI] Selected: Choose 1 Forward. Activate it.");
		panel.logEntry("[Stack] P2 passes — resolving");
		assertTrue(panel.text().contains("[AI] Selected: Choose 1 Forward. Activate it."), panel.text());
		assertTrue(panel.text().contains("[Stack] P2 passes — resolving"), panel.text());
	}

	@Test
	void theLogTextKeepsBareLineFeeds() {
		MainWindow mw = new MainWindow();
		mw.logChat(true, "one");
		mw.logEntry("two");
		assertFalse(mw.gameLogText().contains("\r"));
	}

	private static AttributeSet attributesAt(MainWindow mw, String needle) {
		int at = mw.gameLogText().lastIndexOf(needle);
		assertTrue(at >= 0, needle + " not in the log");
		return mw.gameLogDocument().getCharacterElement(at).getAttributes();
	}

	private static Color colourAt(MainWindow mw, String needle) {
		return StyleConstants.getForeground(attributesAt(mw, needle));
	}

	private static boolean boldAt(MainWindow mw, String needle) {
		return StyleConstants.isBold(attributesAt(mw, needle));
	}
}
