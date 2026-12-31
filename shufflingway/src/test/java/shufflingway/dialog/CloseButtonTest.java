package shufflingway.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import javax.swing.JDialog;

import org.junit.jupiter.api.Test;

import com.formdev.flatlaf.FlatClientProperties;

class CloseButtonTest {

    @Test
    void aDialogThatHasToBeAnsweredShowsNoCloseButton() {
        JDialog dlg = new JDialog();
        CloseButton.remove(dlg);
        assertRemoved(dlg);
    }

    @Test
    void aDialogKeepsItsCloseButtonOnlyWhileClosingItIsAnAnswer() {
        JDialog closable = new JDialog();
        CloseButton.keepIf(closable, true);
        assertEquals(JDialog.DISPOSE_ON_CLOSE, closable.getDefaultCloseOperation());
        assertNull(closable.getRootPane().getClientProperty(FlatClientProperties.TITLE_BAR_SHOW_CLOSE));
        assertNull(closable.getRootPane().getClientProperty("Window.closeable"));

        JDialog mandatory = new JDialog();
        CloseButton.keepIf(mandatory, false);
        assertRemoved(mandatory);
    }

    private static void assertRemoved(JDialog dlg) {
        assertEquals(JDialog.DO_NOTHING_ON_CLOSE, dlg.getDefaultCloseOperation());
        assertEquals(false, dlg.getRootPane().getClientProperty(FlatClientProperties.TITLE_BAR_SHOW_CLOSE));
        assertEquals(false, dlg.getRootPane().getClientProperty("Window.closeable"));
    }
}
