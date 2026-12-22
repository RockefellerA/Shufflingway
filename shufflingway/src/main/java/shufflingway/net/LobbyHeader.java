package shufflingway.net;

import shufflingway.ThemeColors;

import javax.swing.*;
import java.awt.*;

/**
 * The line at the top of the Local and Remote Multiplayer dialogs that says whom the dialog
 * reaches, so a player does not try one dialog for the other's game.
 */
final class LobbyHeader {

    private LobbyHeader() {}

    static JLabel create(String description) {
        JLabel label = new JLabel(description);
        label.setFont(new Font("Dialog", Font.PLAIN, 12));
        label.setForeground(ThemeColors.dimText());
        return label;
    }
}
