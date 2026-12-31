package shufflingway.dialog;

import javax.swing.JDialog;

import com.formdev.flatlaf.FlatClientProperties;

/**
 * The close button in a dialog's title bar. A dialog that has to be answered shows none, rather than
 * one that does nothing when it is clicked: its own buttons are the only way out of it.
 */
public final class CloseButton {

    /** The root pane property that enables a Mac window's close button, which the system draws. */
    private static final String MAC_CLOSEABLE = "Window.closeable";

    private CloseButton() {}

    /** Takes the close button off {@code dlg}, and has it ignore Alt+F4 and the like as well. */
    public static void remove(JDialog dlg) {
        dlg.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);
        dlg.getRootPane().putClientProperty(FlatClientProperties.TITLE_BAR_SHOW_CLOSE, false);
        dlg.getRootPane().putClientProperty(MAC_CLOSEABLE, false);
    }

    /** Leaves {@code dlg} its close button, which disposes it, if {@code closable}; otherwise {@link #remove}s it. */
    public static void keepIf(JDialog dlg, boolean closable) {
        if (closable) dlg.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        else remove(dlg);
    }
}
