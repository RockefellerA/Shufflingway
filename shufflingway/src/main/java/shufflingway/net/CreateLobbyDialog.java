package shufflingway.net;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.KeyEvent;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.text.AbstractDocument;

import shufflingway.AppSettings;
import shufflingway.DeckFormat;
import shufflingway.ThemeColors;
import shufflingway.dialog.FormatPicker;
import shufflingway.dialog.NameFieldFilter;

/**
 * The Remote Multiplayer dialog's "Create Lobby" form: the lobby's name, an optional password,
 * and its deck rules, which are fixed once it is created. One form serves the whole Remote
 * Multiplayer dialog, so a create the server refuses (a name already taken) opens it again as the
 * player left it, with the server's reason over the buttons.
 */
final class CreateLobbyDialog extends JDialog {

    /** What the player asked for. */
    record Request(String name, String password, DeckFormat format, boolean banlist, boolean debug) {}

    private final JTextField nameField;
    private final JPasswordField passwordField;
    private final FormatPicker rules;
    private final JCheckBox debugBox = new JCheckBox("Allow Debug");
    private final JLabel problemLabel;
    private Request request;

    CreateLobbyDialog(Window owner) {
        super(owner, "Create Lobby", ModalityType.APPLICATION_MODAL);
        setResizable(false);
        setDefaultCloseOperation(JDialog.HIDE_ON_CLOSE);

        String username = AppSettings.getUsername();
        nameField = new JTextField(username.isEmpty() ? "" : username + "'s lobby", 16);
        ((AbstractDocument) nameField.getDocument())
                .setDocumentFilter(new NameFieldFilter(RemoteLobbyExchange.LOBBY_NAME_MAX_LENGTH));
        passwordField = new JPasswordField(16);
        passwordField.setToolTipText("Optional; leave blank for a lobby anyone can join");
        rules = new FormatPicker(DeckFormat.STANDARD, false);
        if (AppSettings.isDebugEnabled()) rules.addOption(debugBox);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 3, 3, 3);
        gc.anchor = GridBagConstraints.WEST;
        addRow(form, gc, 0, "Lobby name:", nameField);
        addRow(form, gc, 1, "Password:", passwordField);
        // Across both columns from the left edge. The Format row opens with its layout's 6px gap,
        // which the labels above are indented by too, so "Format:" lines up with them.
        gc.gridx = 0; gc.gridy = 2; gc.gridwidth = 2; gc.fill = GridBagConstraints.NONE;
        gc.weightx = 0;
        gc.insets = new Insets(3, 0, 3, 3);
        form.add(rules, gc);

        problemLabel = new JLabel(" ", SwingConstants.LEFT);
        problemLabel.putClientProperty("html.disable", Boolean.TRUE);
        problemLabel.setFont(new Font("Dialog", Font.BOLD, 12));
        problemLabel.setForeground(ThemeColors.text(new Color(0xc0392b)));

        JButton createBtn = new JButton("Create");
        createBtn.addActionListener(e -> submit());
        JButton cancelBtn = new JButton("Cancel");
        cancelBtn.addActionListener(e -> setVisible(false));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.add(cancelBtn);
        buttons.add(createBtn);

        JPanel south = new JPanel(new BorderLayout(0, 8));
        south.add(problemLabel, BorderLayout.NORTH);
        south.add(buttons, BorderLayout.SOUTH);

        JPanel content = new JPanel(new BorderLayout(0, 8));
        content.setBorder(BorderFactory.createEmptyBorder(14, 16, 12, 16));
        content.add(form, BorderLayout.CENTER);
        content.add(south, BorderLayout.SOUTH);
        content.registerKeyboardAction(e -> setVisible(false),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        setContentPane(content);
        getRootPane().setDefaultButton(createBtn);
        pack();
    }

    /** A label, at the Format row's indent, and its field. */
    private static void addRow(JPanel panel, GridBagConstraints gc, int row, String label, JComponent field) {
        gc.gridx = 0; gc.gridy = row; gc.gridwidth = 1; gc.fill = GridBagConstraints.NONE; gc.weightx = 0;
        gc.insets = new Insets(3, 6, 3, 3);
        panel.add(new JLabel(label), gc);
        gc.gridx = 1; gc.fill = GridBagConstraints.HORIZONTAL; gc.weightx = 1;
        gc.insets = new Insets(3, 3, 3, 3);
        panel.add(field, gc);
    }

    /**
     * Shows the form over its owner until the player creates or cancels.
     *
     * @param problem why the last attempt was refused, shown over the buttons; {@code null} for none
     * @return what to create, or {@code null} if the player cancelled
     */
    Request ask(String problem) {
        request = null;
        problemLabel.setText(problem == null || problem.isEmpty() ? " " : problem);
        setLocationRelativeTo(getOwner());
        nameField.requestFocusInWindow();
        nameField.selectAll();
        setVisible(true);
        return request;
    }

    /**
     * Checks what the server would refuse anyway, and closes the form with the request if it passes.
     * The name needs no check but that there is one: its field takes nothing else the server refuses.
     */
    private void submit() {
        String name = nameField.getText().trim();
        String password = new String(passwordField.getPassword());
        String problem = name.isEmpty() ? "Name your lobby."
                : password.length() > RemoteLobbyExchange.PASSWORD_MAX_LENGTH
                        ? "Passwords are at most " + RemoteLobbyExchange.PASSWORD_MAX_LENGTH + " characters."
                : null;
        if (problem != null) {
            problemLabel.setText(problem);
            return;
        }
        request = new Request(name, password, rules.format(), rules.banlist(),
                AppSettings.isDebugEnabled() && debugBox.isSelected());
        setVisible(false);
    }
}
