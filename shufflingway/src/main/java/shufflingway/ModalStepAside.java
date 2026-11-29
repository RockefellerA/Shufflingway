package shufflingway;

import java.awt.AWTEvent;
import java.awt.Dialog;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.AWTEventListener;
import java.awt.event.ComponentEvent;
import java.awt.event.WindowEvent;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Hides a set of windows while a modal dialog is open, and shows them again once none is.
 *
 * <p>For macOS, where the board's borderless windows (the Opening Hand, the Stack window) can stack
 * above a dialog the board opens after them: a new dialog is ordered just above the board, which can
 * leave it beneath the board's other windows. A modal dialog there can be neither seen nor got past,
 * since it blocks the window covering it. The hidden windows cannot be used while the dialog is open
 * anyway.
 */
final class ModalStepAside implements AWTEventListener {

    private final Supplier<List<Window>> windows;
    private final Runnable onStepAside;

    /** The windows this hid, to show again; a window disposed meanwhile is left closed. */
    private final Set<Window> hidden = Collections.newSetFromMap(new IdentityHashMap<>());

    private ModalStepAside(Supplier<List<Window>> windows, Runnable onStepAside) {
        this.windows = windows;
        this.onStepAside = onStepAside;
    }

    /**
     * Starts stepping aside for every modal dialog the app opens.
     *
     * @param windows     the windows to hide, asked for each time a modal dialog opens; nulls are skipped
     * @param onStepAside run after hiding any, for whatever floats over them (a hover zoom)
     */
    static void install(Supplier<List<Window>> windows, Runnable onStepAside) {
        Toolkit.getDefaultToolkit().addAWTEventListener(new ModalStepAside(windows, onStepAside),
                AWTEvent.COMPONENT_EVENT_MASK | AWTEvent.WINDOW_EVENT_MASK);
    }

    /**
     * Whether {@code e} says a dialog has gone: hidden, or disposed. Disposing drops the events
     * still queued for the window, its hidden event among them, so a disposed dialog, which is how
     * every option pane goes, is heard of only through its closed event.
     */
    private static boolean gone(AWTEvent e) {
        return e.getID() == ComponentEvent.COMPONENT_HIDDEN || e.getID() == WindowEvent.WINDOW_CLOSED;
    }

    @Override
    public void eventDispatched(AWTEvent e) {
        if (!(e.getSource() instanceof Dialog dialog) || !dialog.isModal()) return;
        if (e.getID() == ComponentEvent.COMPONENT_SHOWN) {
            boolean any = false;
            for (Window w : windows.get()) {
                if (w != null && w != dialog && w.isVisible()) {
                    w.setVisible(false);
                    hidden.add(w);
                    any = true;
                }
            }
            if (any) onStepAside.run();
        } else if (gone(e) && !hidden.isEmpty() && !modalDialogShowing()) {
            // A disposed window is no longer displayable, and showing it would bring it back.
            for (Window w : hidden) if (w.isDisplayable()) w.setVisible(true);
            hidden.clear();
        }
    }

    private static boolean modalDialogShowing() {
        for (Window w : Window.getWindows())
            if (w instanceof Dialog d && d.isModal() && d.isShowing()) return true;
        return false;
    }
}
