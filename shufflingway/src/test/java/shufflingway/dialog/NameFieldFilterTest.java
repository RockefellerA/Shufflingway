package shufflingway.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.text.AbstractDocument;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import shufflingway.AppSettings;

/** What can be typed and pasted into a username or lobby name box. */
class NameFieldFilterTest {

    private final JTextField field = new JTextField();

    @BeforeEach
    void limitToEight() {
        ((AbstractDocument) field.getDocument()).setDocumentFilter(new NameFieldFilter(8));
    }

    /**
     * Types each character in turn over the current selection, as key presses do: on the EDT, off
     * which the caret does not move along with what is typed.
     */
    private void type(String keys) throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            for (char c : keys.toCharArray()) field.replaceSelection(String.valueOf(c));
        });
    }

    @Test
    void theBannedKeysDoNothing() throws Exception {
        type("@Z<i>d@");
        assertEquals("Zid", field.getText());
    }

    @Test
    void otherPunctuationCanBeTyped() throws Exception {
        type("#2 (L3)!");
        assertEquals("#2 (L3)!", field.getText());
    }

    @Test
    void aBannedKeyLeavesTheSelectionWhereAnotherReplacesIt() throws Exception {
        type("Zidane");
        field.selectAll();
        type("@");
        assertEquals("Zidane", field.getText());
        type("V");
        assertEquals("V", field.getText());
    }

    @Test
    void aPasteLosesItsBannedCharactersBeforeItsLengthIsCounted() {
        field.replaceSelection("<@Garnet Til Alexandros>");
        assertEquals("Garnet T", field.getText());
    }

    @Test
    void aFullFieldCanStillBeClearedAndSet() throws Exception {
        type("Quistis1");
        field.setText("");
        assertEquals("", field.getText());
        field.setText("Rinoa");
        assertEquals("Rinoa", field.getText());
    }

    @Test
    void aNameSavedOrSentWithBannedCharactersLosesThem() {
        assertEquals("here", AppSettings.clampUsername("@here"));
        assertEquals("Steiner", AppSettings.clampUsername(" <Steiner> "));
        assertEquals("", AppSettings.clampUsername("@<>"));
    }
}
