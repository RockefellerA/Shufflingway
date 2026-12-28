package shufflingway.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JPasswordField;
import javax.swing.JTextField;

import org.junit.jupiter.api.Test;

/** The Create Lobby form's name box, on a form that is built but never shown. */
class CreateLobbyDialogTest {

    private static void collect(Container in, List<JTextField> found) {
        for (Component c : in.getComponents()) {
            if (c instanceof JTextField f && !(c instanceof JPasswordField)) found.add(f);
            else if (c instanceof Container inner) collect(inner, found);
        }
    }

    @Test
    void theNameBoxTakesNoBannedCharactersAndStopsAtTheLengthLimit() {
        CreateLobbyDialog form = new CreateLobbyDialog(null);
        try {
            List<JTextField> boxes = new ArrayList<>();
            collect(form.getContentPane(), boxes);
            JTextField name = boxes.get(0);
            assertFalse(RemoteLobbyExchange.NAME_BANNED.matcher(name.getText()).find(), "the suggested name");

            name.selectAll();
            name.replaceSelection("@everyone <Friday> night's long tournament");
            assertEquals("everyone Friday night's ", name.getText());
            assertEquals(RemoteLobbyExchange.LOBBY_NAME_MAX_LENGTH, name.getText().length());
        } finally {
            form.dispose();
        }
    }
}
