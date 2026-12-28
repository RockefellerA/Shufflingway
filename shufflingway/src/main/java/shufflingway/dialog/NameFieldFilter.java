package shufflingway.dialog;

import javax.swing.text.AttributeSet;
import javax.swing.text.BadLocationException;
import javax.swing.text.DocumentFilter;

import shufflingway.net.RemoteLobbyExchange;

/**
 * Keeps a text field to what a username or lobby name may be: at most {@code limit} characters, and
 * none of {@link RemoteLobbyExchange#NAME_BANNED}. A banned key does nothing. A paste loses its banned
 * characters and whatever overflows, rather than being dropped whole, so pasting a long name fills
 * the field.
 */
public final class NameFieldFilter extends DocumentFilter {

    private final int limit;

    public NameFieldFilter(int limit) { this.limit = limit; }

    @Override
    public void insertString(FilterBypass fb, int offset, String text, AttributeSet attr)
            throws BadLocationException {
        replace(fb, offset, 0, text, attr);
    }

    @Override
    public void replace(FilterBypass fb, int offset, int length, String text, AttributeSet attr)
            throws BadLocationException {
        String typed = text == null ? "" : text;
        String insert = RemoteLobbyExchange.withoutBanned(typed);
        // A banned key pressed over a selection leaves the selection there, too.
        if (insert.isEmpty() && !typed.isEmpty()) return;
        int room = limit - (fb.getDocument().getLength() - length);
        if (room <= 0) return;
        if (insert.length() > room) insert = insert.substring(0, room);
        super.replace(fb, offset, length, insert, attr);
    }
}
