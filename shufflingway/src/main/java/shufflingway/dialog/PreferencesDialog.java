package shufflingway.dialog;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.DisplayMode;
import java.awt.EventQueue;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GraphicsConfiguration;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.function.BiConsumer;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JColorChooser;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JSlider;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.KeyStroke;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import javax.swing.border.EtchedBorder;
import javax.swing.border.TitledBorder;
import javax.swing.colorchooser.AbstractColorChooserPanel;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.text.AbstractDocument;

import shufflingway.AppSettings;
import shufflingway.ElementColor;
import shufflingway.NotReadyIndicator;
import shufflingway.Platform;
import shufflingway.Theme;
import shufflingway.ThemeColors;
import shufflingway.UiScale;
import shufflingway.audio.Sound;
import shufflingway.audio.SoundEffects;
import shufflingway.graphics.BoardTexture;
import shufflingway.graphics.CardAnimation;
import shufflingway.graphics.CardBack;
import shufflingway.graphics.Counter;
import shufflingway.graphics.HiDpiCanvas;


public class PreferencesDialog extends JDialog {

	public PreferencesDialog(Frame owner) {
		this(owner, null, null, null, null);
	}

	/**
	 * @param onLayoutChanged     invoked after a layout setting changes (e.g. side panel side)
	 * @param onBoardColorChanged invoked as {@code (isP1, colorName)} when a field color changes;
	 *                            applies the color to the live board. May be {@code null}.
	 * @param onBoardTextureChanged invoked as {@code (isP1, texture)} when a field texture changes;
	 *                            applies it to the live board. May be {@code null}.
	 * @param onNotReadyIndicatorChanged invoked after the not-ready indicator changes, to redraw
	 *                            the Forwards on the live board. May be {@code null}.
	 */
	public PreferencesDialog(Frame owner, Runnable onLayoutChanged,
			BiConsumer<Boolean, String> onBoardColorChanged,
			BiConsumer<Boolean, BoardTexture> onBoardTextureChanged,
			Runnable onNotReadyIndicatorChanged) {
		super(owner, "Preferences", true);
		setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
		setResizable(false);

		JPanel contentPanel = new JPanel();
		contentPanel.setLayout(new BoxLayout(contentPanel, BoxLayout.Y_AXIS));
		contentPanel.setBorder(new EmptyBorder(12, 16, 8, 16));

		// ── Appearance ───────────────────────────────────────────────────────
		JPanel appearancePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
		appearancePanel.setBorder(group("Appearance"));
		appearancePanel.add(new JLabel("Theme:"));
		JComboBox<Theme> themeCombo = new JComboBox<>(Theme.choices());
		themeCombo.setSelectedItem(Theme.saved());
		themeCombo.addActionListener(e -> {
			Theme chosen = (Theme) themeCombo.getSelectedItem();
			chosen.save();
			// Not inline: restyling replaces the combo box's UI, and the UI that fired this event
			// still has work to do once listeners return.
			EventQueue.invokeLater(() -> {
				chosen.apply();
				pack();
			});
		});
		appearancePanel.add(themeCombo);
		appearancePanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		contentPanel.add(appearancePanel);
		contentPanel.add(javax.swing.Box.createVerticalStrut(8));

		// ── Layout ───────────────────────────────────────────────────────────
		JPanel layoutPanel = new JPanel();
		layoutPanel.setLayout(new BoxLayout(layoutPanel, BoxLayout.Y_AXIS));
		layoutPanel.setBorder(group("Layout"));

		JPanel sidePanelRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		sidePanelRow.add(new JLabel("Side Panel:"));
		JComboBox<String> sidePanelCombo = new JComboBox<>(new String[]{"Left", "Right"});
		sidePanelCombo.setSelectedItem("right".equals(AppSettings.getSidePanelSide()) ? "Right" : "Left");
		sidePanelCombo.addActionListener(e -> {
			AppSettings.setSidePanelSide("Right".equals(sidePanelCombo.getSelectedItem()) ? "right" : "left");
			AppSettings.save();
			if (onLayoutChanged != null) onLayoutChanged.run();
		});
		sidePanelRow.add(sidePanelCombo);
		sidePanelRow.setAlignmentX(Component.LEFT_ALIGNMENT);
		layoutPanel.add(sidePanelRow);

		layoutPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		contentPanel.add(layoutPanel);
		contentPanel.add(javax.swing.Box.createVerticalStrut(8));

		// ── Gameplay ─────────────────────────────────────────────────────────
		JPanel gameplayPanel = new JPanel();
		gameplayPanel.setLayout(new BoxLayout(gameplayPanel, BoxLayout.Y_AXIS));
		gameplayPanel.setBorder(group("Gameplay"));

		JPanel notReadyRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		notReadyRow.add(new JLabel("Not-ready Indicator:"));
		JComboBox<NotReadyIndicator> notReadyCombo = new JComboBox<>(NotReadyIndicator.values());
		notReadyCombo.setSelectedItem(AppSettings.getNotReadyIndicator());
		notReadyCombo.addActionListener(e -> {
			NotReadyIndicator chosen = (NotReadyIndicator) notReadyCombo.getSelectedItem();
			if (chosen == null || chosen == AppSettings.getNotReadyIndicator()) return;
			AppSettings.setNotReadyIndicator(chosen);
			AppSettings.save();
			if (onNotReadyIndicatorChanged != null) onNotReadyIndicatorChanged.run();
		});
		notReadyRow.add(notReadyCombo);
		notReadyRow.setAlignmentX(Component.LEFT_ALIGNMENT);
		gameplayPanel.add(notReadyRow);

		JLabel notReadyHint = new SmallPrint("<html><font size='2'>"
				+ "How characters that cannot attack or use Dull abilities yet are marked.</font></html>");
		notReadyHint.setBorder(new EmptyBorder(2, 4, 2, 4));
		notReadyHint.setAlignmentX(Component.LEFT_ALIGNMENT);
		gameplayPanel.add(notReadyHint);

		gameplayPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		contentPanel.add(gameplayPanel);
		contentPanel.add(javax.swing.Box.createVerticalStrut(8));

		// No font picker: typeface is fixed per role in FontLoader — Pixel Emulator for the numeric card
		// overlays, FF36 for everything else — because a single user-chosen face cannot serve both.

		// ── Field ────────────────────────────────────────────────────────────
		JPanel fieldColorPanel = new JPanel();
		fieldColorPanel.setLayout(new BoxLayout(fieldColorPanel, BoxLayout.Y_AXIS));
		fieldColorPanel.setBorder(group("Field"));

		// P2 above P1, as their fields sit on the board.
		fieldColorPanel.add(buildFieldColorRow("P2 Field:", AppSettings.getP2BoardColor(),
				AppSettings.getP2BoardTexture(), false, onBoardColorChanged, onBoardTextureChanged));
		fieldColorPanel.add(Box.createVerticalStrut(4));
		fieldColorPanel.add(buildFieldColorRow("P1 Field:", AppSettings.getP1BoardColor(),
				AppSettings.getP1BoardTexture(), true, onBoardColorChanged, onBoardTextureChanged));

		fieldColorPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		contentPanel.add(fieldColorPanel);
		contentPanel.add(javax.swing.Box.createVerticalStrut(8));

		// ── Card Back ────────────────────────────────────────────────────────
		JPanel cardBackPanel = new JPanel(new BorderLayout(4, 0));
		cardBackPanel.setBorder(BorderFactory.createCompoundBorder(
				group("Card Back"),
				new EmptyBorder(0, 8, 4, 0)));

		JPanel cardBackRows = new JPanel();
		cardBackRows.setLayout(new BoxLayout(cardBackRows, BoxLayout.Y_AXIS));
		CardBackPreview cardBackPreview = new CardBackPreview(cardBackRows);
		cardBackPanel.add(cardBackPreview, BorderLayout.WEST);
		cardBackPanel.add(cardBackRows, BorderLayout.CENTER);

		String existingPath = AppSettings.getCustomCardbackPath();
		String currentName = existingPath.isEmpty() ? "Default" : new File(existingPath).getName();
		JLabel currentLabel = new JLabel("Current: " + currentName);
		currentLabel.setBorder(new EmptyBorder(2, 4, 4, 4));
		currentLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
		cardBackRows.add(currentLabel);

		JButton resetButton = new JButton("Reset to Default");
		resetButton.setEnabled(!existingPath.isEmpty());

		JButton chooseButton = new JButton("Choose File…");
		chooseButton.addActionListener(e -> {
			JFileChooser chooser = new JFileChooser();
			chooser.setFileFilter(new FileNameExtensionFilter(
					"Image files (JPG, PNG, GIF, BMP)", "jpg", "jpeg", "png", "gif", "bmp"));
			if (chooser.showOpenDialog(cardBackPanel) != JFileChooser.APPROVE_OPTION) return;
			File selected = chooser.getSelectedFile();
			if (selected.length() > 5L * 1024 * 1024) {
				JOptionPane.showMessageDialog(cardBackPanel,
						"File must be under 5 MB.", "File Too Large", JOptionPane.WARNING_MESSAGE);
				return;
			}
			try {
				File destDir = new File(AppSettings.getCardbackCustomDir());
				destDir.mkdirs();
				File dest = new File(destDir, selected.getName());
				Files.copy(selected.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
				AppSettings.setCustomCardbackPath(dest.getAbsolutePath());
				AppSettings.save();
				currentLabel.setText("Current: " + dest.getName());
				resetButton.setEnabled(true);
				cardBackPreview.reload();
			} catch (IOException ex) {
				JOptionPane.showMessageDialog(cardBackPanel,
						"Could not copy file: " + ex.getMessage(), "Error", JOptionPane.ERROR_MESSAGE);
			}
		});

		resetButton.addActionListener(e -> {
			// Confirmed first, Cancel the default, so a stray click or Enter keeps the custom back.
			String custom = new File(AppSettings.getCustomCardbackPath()).getName();
			Object[] options = {"Reset", "Cancel"};
			int choice = JOptionPane.showOptionDialog(cardBackPanel,
					"Reset the card back to the default?\n\"" + custom + "\" will no longer be used.",
					"Reset Card Back", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
					null, options, options[1]);
			if (choice != 0) return;
			AppSettings.setCustomCardbackPath("");
			AppSettings.save();
			currentLabel.setText("Current: Default");
			resetButton.setEnabled(false);
			cardBackPreview.reload();
		});

		JPanel cardBackButtonRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		cardBackButtonRow.add(chooseButton);
		cardBackButtonRow.add(resetButton);
		cardBackButtonRow.setAlignmentX(Component.LEFT_ALIGNMENT);
		cardBackRows.add(cardBackButtonRow);

		JLabel cardBackHint = new SmallPrint(
				"<html><font size='2'>Max 5 MB. Supported: JPG, PNG, GIF, BMP.</font></html>");
		cardBackHint.setBorder(new EmptyBorder(2, 4, 4, 4));
		cardBackHint.setAlignmentX(Component.LEFT_ALIGNMENT);
		cardBackRows.add(cardBackHint);

		cardBackPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		contentPanel.add(cardBackPanel);

		// ── Counter ──────────────────────────────────────────────────────────
		contentPanel.add(javax.swing.Box.createVerticalStrut(8));

		JPanel counterSection = new JPanel();
		counterSection.setLayout(new BoxLayout(counterSection, BoxLayout.Y_AXIS));
		counterSection.setBorder(group("Counter"));

		// Preview: card-coloured background with the Counter orb on top
		int prevW = 52, prevH = 44;
		Counter counterPreview = new Counter(AppSettings.getCounterColor());
		int cw = 36, ch = 30;

		JPanel previewBackground = new JPanel(null) {
			@Override
			protected void paintComponent(Graphics g) {
				Graphics2D g2 = (Graphics2D) g;
				g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
				g2.setPaint(new GradientPaint(0, 0, new Color(0x6b4a2f),
						getWidth(), getHeight(), new Color(0x3a2817)));
				g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
			}
		};
		previewBackground.setPreferredSize(new Dimension(prevW, prevH));
		previewBackground.setMinimumSize(new Dimension(prevW, prevH));
		previewBackground.setMaximumSize(new Dimension(prevW, prevH));

		counterPreview.setBounds((prevW - cw) / 2, (prevH - ch) / 2, cw, ch);
		previewBackground.add(counterPreview);

		JButton colorButton = new JButton("Counter Color…");
		colorButton.addActionListener(e -> {
			Color initial = hexToColor(AppSettings.getCounterColor());
			String savedHex = AppSettings.getCounterColor();
			JColorChooser chooser = new JColorChooser(initial);

			// Keep only the Swatches panel; remove everything else
			for (AbstractColorChooserPanel panel : chooser.getChooserPanels()) {
				if (!panel.getDisplayName().equalsIgnoreCase("Swatches"))
					chooser.removeChooserPanel(panel);
			}

			// Replace the default preview with the counter orb on a card background
			int dpW = 80, dpH = 70, dcw = 56, dch = 48;
			Counter dialogPreview = new Counter(AppSettings.getCounterColor());
			JPanel dialogPreviewBg = new JPanel(null) {
				@Override protected void paintComponent(Graphics g) {
					Graphics2D g2 = (Graphics2D) g;
					g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
					g2.setPaint(new GradientPaint(0, 0, new Color(0x6b4a2f),
							getWidth(), getHeight(), new Color(0x3a2817)));
					g2.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
				}
			};
			dialogPreviewBg.setPreferredSize(new Dimension(dpW, dpH));
			dialogPreviewBg.setMinimumSize(new Dimension(dpW, dpH));
			dialogPreviewBg.setMaximumSize(new Dimension(dpW, dpH));
			dialogPreview.setBounds((dpW - dcw) / 2, (dpH - dch) / 2, dcw, dch);
			dialogPreviewBg.add(dialogPreview);
			chooser.setPreviewPanel(dialogPreviewBg);

			chooser.getSelectionModel().addChangeListener(ce -> {
				Color c = chooser.getColor();
				if (c != null) {
					String hex = colorToHex(c);
					counterPreview.setTint(hex);
					dialogPreview.setTint(hex);
				}
			});
			JDialog colorDialog = JColorChooser.createDialog(
					this, "Choose Counter Color", true, chooser,
					ok -> {
						Color chosen = chooser.getColor();
						if (chosen != null) {
							String hex = colorToHex(chosen);
							AppSettings.setCounterColor(hex);
							AppSettings.save();
							counterPreview.setTint(hex);
						}
					},
					cancel -> counterPreview.setTint(savedHex));
			colorDialog.setResizable(false);
			colorDialog.setVisible(true);
		});

		JPanel counterRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
		counterRow.add(previewBackground);
		counterRow.add(colorButton);
		counterRow.setAlignmentX(Component.LEFT_ALIGNMENT);
		counterSection.add(counterRow);

		counterSection.setAlignmentX(Component.LEFT_ALIGNMENT);
		contentPanel.add(counterSection);

		// ── Multiplayer ──────────────────────────────────────────────────────
		contentPanel.add(javax.swing.Box.createVerticalStrut(8));

		JPanel multiplayerPanel = new JPanel();
		multiplayerPanel.setLayout(new BoxLayout(multiplayerPanel, BoxLayout.Y_AXIS));
		multiplayerPanel.setBorder(group("Multiplayer"));

		JPanel usernameRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		usernameRow.add(new JLabel("Username:"));
		JTextField usernameField = new JTextField(AppSettings.USERNAME_MAX_LENGTH);
		usernameField.setText(AppSettings.getUsername());
		((AbstractDocument) usernameField.getDocument())
				.setDocumentFilter(new NameFieldFilter(AppSettings.USERNAME_MAX_LENGTH));
		usernameField.getDocument().addDocumentListener(new DocumentListener() {
			@Override public void insertUpdate(DocumentEvent e)  { persist(); }
			@Override public void removeUpdate(DocumentEvent e)  { persist(); }
			@Override public void changedUpdate(DocumentEvent e) { persist(); }
			private void persist() {
				AppSettings.setUsername(usernameField.getText());
				AppSettings.save();
			}
		});
		usernameRow.add(usernameField);
		usernameRow.setAlignmentX(Component.LEFT_ALIGNMENT);
		multiplayerPanel.add(usernameRow);

		JLabel usernameHint = new SmallPrint("<html><font size='2'>Up to "
				+ AppSettings.USERNAME_MAX_LENGTH
				+ " characters. Shown to your opponent; applies to the next match.</font></html>");
		usernameHint.setBorder(new EmptyBorder(2, 4, 2, 4));
		usernameHint.setAlignmentX(Component.LEFT_ALIGNMENT);
		multiplayerPanel.add(usernameHint);

		multiplayerPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		contentPanel.add(multiplayerPanel);

		// ── Buttons ──────────────────────────────────────────────────────────
		JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT));
		JButton closeButton = new JButton("Close");
		closeButton.addActionListener(e -> dispose());
		buttonPanel.add(closeButton);

		// ── Tabs ─────────────────────────────────────────────────────────────
		// Everything above is the General tab. The dialog packs to the tallest tab, so the
		// shorter ones keep their content pinned to the top.
		JTabbedPane tabs = new JTabbedPane();
		tabs.addTab("General", contentPanel);
		tabs.addTab("Graphics", buildGraphicsTab(owner));
		tabs.addTab("Audio", buildAudioTab());

		getContentPane().setLayout(new BorderLayout());
		getContentPane().add(tabs,        BorderLayout.CENTER);
		getContentPane().add(buttonPanel, BorderLayout.SOUTH);

		getRootPane().registerKeyboardAction(
			e -> dispose(),
			KeyStroke.getKeyStroke("ESCAPE"),
			JComponent.WHEN_IN_FOCUSED_WINDOW
		);

		pack();
		setLocationRelativeTo(owner);
	}

	/**
	 * Builds the Graphics tab: the window resolution, which the whole 16:9 board scales uniformly
	 * to fit. Only the sizes that fit {@code owner}'s screen are offered, and the tab says whether
	 * the selected one fills that screen maximized or opens as a window. The window is sized from
	 * it once, at startup, so a change says it applies after a restart rather than resizing the
	 * window behind the dialog.
	 */
	private static JComponent buildGraphicsTab(Frame owner) {
		JPanel graphicsPanel = new JPanel();
		graphicsPanel.setLayout(new BoxLayout(graphicsPanel, BoxLayout.Y_AXIS));
		graphicsPanel.setBorder(new EmptyBorder(12, 16, 8, 16));

		JPanel displayPanel = new JPanel();
		displayPanel.setLayout(new BoxLayout(displayPanel, BoxLayout.Y_AXIS));
		displayPanel.setBorder(group("Display"));

		JLabel resHint = new SmallPrint(
				"<html><font size='2'>Applies after restart.</font></html>");
		resHint.setBorder(new EmptyBorder(0, 4, 2, 4));
		resHint.setAlignmentX(Component.LEFT_ALIGNMENT);
		resHint.setVisible(false);

		GraphicsConfiguration screen = owner == null ? null : owner.getGraphicsConfiguration();
		List<String> offered = UiScale.resolutionsFor(screen);
		JLabel modeHint = new SmallPrint("");
		modeHint.setBorder(new EmptyBorder(2, 4, 0, 4));
		modeHint.setAlignmentX(Component.LEFT_ALIGNMENT);
		modeHint.setVisible(screen != null);

		// The sizes are in the screen's points, which a scaled screen has fewer of than pixels: a
		// MacBook 2560 pixels across is 1470 points, and fits only 1280x720. There the size that
		// fills the screen is named for that, rather than for a size well under the screen's, and a
		// line says what the screen is.
		String scaledScreen = describeScaledScreen(screen);
		ResolutionChoice[] choices = new ResolutionChoice[offered.size()];
		for (int i = 0; i < choices.length; i++) {
			String res = offered.get(i);
			boolean fills = scaledScreen != null
					&& UiScale.opensMaximized(res, screen.getBounds().width, screen.getBounds().height);
			choices[i] = new ResolutionChoice(res, fills ? "Fill screen" : res);
		}
		JLabel screenHint = new SmallPrint("<html><font size='2'>" + scaledScreen + "</font></html>");
		screenHint.setBorder(new EmptyBorder(2, 4, 0, 4));
		screenHint.setAlignmentX(Component.LEFT_ALIGNMENT);
		screenHint.setVisible(scaledScreen != null);

		JPanel resolutionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		resolutionRow.add(new JLabel("Resolution:"));
		JComboBox<ResolutionChoice> resolutionCombo = new JComboBox<>(choices);
		String inEffect = AppSettings.getResolution() != null ? AppSettings.getResolution() : UiScale.resolution();
		ResolutionChoice initial = choices[choices.length - 1];
		for (ResolutionChoice c : choices) if (c.res().equals(inEffect)) initial = c;
		resolutionCombo.setSelectedItem(initial);
		Runnable describeMode = () -> {
			ResolutionChoice selected = (ResolutionChoice) resolutionCombo.getSelectedItem();
			if (screen == null || selected == null) return;
			Rectangle b = screen.getBounds();
			modeHint.setText("<html><font size='2'>"
					+ (UiScale.opensMaximized(selected.res(), b.width, b.height)
							? "Fills this screen (maximized)." : "Opens as a window.")
					+ "</font></html>");
		};
		describeMode.run();
		resolutionCombo.addActionListener(e -> {
			describeMode.run();
			ResolutionChoice chosen = (ResolutionChoice) resolutionCombo.getSelectedItem();
			String current = AppSettings.getResolution() != null ? AppSettings.getResolution() : UiScale.resolution();
			if (chosen == null || chosen.res().equals(current)) return;
			AppSettings.setResolution(chosen.res());
			AppSettings.save();
			resHint.setVisible(true);
		});
		resolutionRow.add(resolutionCombo);
		resolutionRow.setAlignmentX(Component.LEFT_ALIGNMENT);
		displayPanel.add(resolutionRow);
		displayPanel.add(modeHint);
		displayPanel.add(screenHint);
		displayPanel.add(resHint);

		displayPanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		graphicsPanel.add(displayPanel);

		JPanel tab = new JPanel(new BorderLayout());
		tab.add(graphicsPanel, BorderLayout.NORTH);
		return tab;
	}

	/** A choice in the Graphics tab's resolution list: {@code res} is what is saved, {@code label} what shows. */
	private record ResolutionChoice(String res, String label) {
		@Override public String toString() {
			return label;
		}
	}

	/**
	 * A line saying what a scaled screen is, for the Graphics tab: on a Mac, the size macOS says it
	 * "looks like", which is its size in points. Elsewhere, its pixels and its display scaling. Null
	 * for an unscaled screen, or none.
	 */
	private static String describeScaledScreen(GraphicsConfiguration screen) {
		if (screen == null) return null;
		double scale = screen.getDefaultTransform().getScaleX();
		if (scale <= 1.0) return null;
		Rectangle b = screen.getBounds();
		if (Platform.MAC) {
			String perPoint = scale == Math.rint(scale) ? String.valueOf((int) scale) : String.valueOf(scale);
			return "This screen looks like " + b.width + "×" + b.height + " (" + perPoint + " pixels per point).";
		}
		DisplayMode mode = screen.getDevice().getDisplayMode();
		boolean known = mode != null && mode.getWidth() > 0 && mode.getHeight() > 0;
		int w = known ? mode.getWidth() : (int) Math.round(b.width * scale);
		int h = known ? mode.getHeight() : (int) Math.round(b.height * scale);
		return "This screen is " + w + "×" + h + " at " + Math.round(scale * 100) + "% scaling.";
	}

	/**
	 * Builds the Audio tab: the master Enable Audio switch and the sound-effect volume slider.
	 * Both persist as they change. Turning audio on, or letting go of the slider, plays a tick at
	 * the new level so the setting can be heard rather than guessed at.
	 */
	private static JComponent buildAudioTab() {
		JPanel audioPanel = new JPanel();
		audioPanel.setLayout(new BoxLayout(audioPanel, BoxLayout.Y_AXIS));
		audioPanel.setBorder(new EmptyBorder(12, 16, 8, 16));

		JCheckBox enableBox = new JCheckBox("Enable Audio", AppSettings.isAudioEnabled());
		enableBox.setAlignmentX(Component.LEFT_ALIGNMENT);
		audioPanel.add(enableBox);
		audioPanel.add(javax.swing.Box.createVerticalStrut(8));

		JPanel volumePanel = new JPanel();
		volumePanel.setLayout(new BoxLayout(volumePanel, BoxLayout.Y_AXIS));
		volumePanel.setBorder(group("Volume"));

		JPanel sfxRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		JLabel sfxLabel = new JLabel("Sound Effects:");
		JSlider sfxSlider = new JSlider(0, AppSettings.SFX_VOLUME_MAX, AppSettings.getSfxVolume());
		sfxSlider.setMajorTickSpacing(5);
		sfxSlider.setMinorTickSpacing(1);
		sfxSlider.setPaintTicks(true);
		sfxSlider.setPaintLabels(true);
		sfxSlider.setSnapToTicks(true);
		JLabel sfxValue = new JLabel(String.valueOf(sfxSlider.getValue()));
		// Wide enough for "10", so the row does not shift as the value crosses into two digits.
		sfxValue.setPreferredSize(new Dimension(
				sfxValue.getFontMetrics(sfxValue.getFont()).stringWidth("10") + 4,
				sfxValue.getPreferredSize().height));
		sfxSlider.addChangeListener(e -> {
			sfxValue.setText(String.valueOf(sfxSlider.getValue()));
			AppSettings.setSfxVolume(sfxSlider.getValue());
			// Write the file once per gesture, not once per step of a drag.
			if (!sfxSlider.getValueIsAdjusting()) {
				AppSettings.save();
				SoundEffects.play(Sound.TICK);
			}
		});
		sfxRow.add(sfxLabel);
		sfxRow.add(sfxSlider);
		sfxRow.add(sfxValue);
		sfxRow.setAlignmentX(Component.LEFT_ALIGNMENT);
		volumePanel.add(sfxRow);

		volumePanel.setAlignmentX(Component.LEFT_ALIGNMENT);
		audioPanel.add(volumePanel);

		Runnable syncEnabled = () -> {
			boolean on = enableBox.isSelected();
			sfxLabel.setEnabled(on);
			sfxSlider.setEnabled(on);
			sfxValue.setEnabled(on);
		};
		syncEnabled.run();
		enableBox.addActionListener(e -> {
			AppSettings.setAudioEnabled(enableBox.isSelected());
			AppSettings.save();
			syncEnabled.run();
			SoundEffects.play(Sound.TICK);
		});

		JPanel tab = new JPanel(new BorderLayout());
		tab.add(audioPanel, BorderLayout.NORTH);
		return tab;
	}

	/**
	 * Builds one field row: a label, a color dropdown seeded to {@code current} and a texture
	 * dropdown seeded to {@code currentTexture}. On change each persists its choice (via
	 * {@link AppSettings}) and applies it to the live board through its callback. The color dropdown is
	 * off while the texture chosen hides the color ({@link BoardTexture#hidesColour}).
	 */
	static JPanel buildFieldColorRow(String label, String current, BoardTexture currentTexture,
			boolean isP1, BiConsumer<Boolean, String> onBoardColorChanged,
			BiConsumer<Boolean, BoardTexture> onBoardTextureChanged) {
		JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		row.add(new JLabel(label));
		JComboBox<String> combo = new JComboBox<>(ElementColor.boardColorChoices());
		combo.setSelectedItem(current);
		combo.setFocusable(false);
		combo.addActionListener(e -> {
			String sel = (String) combo.getSelectedItem();
			if (sel == null) return;
			if (isP1) AppSettings.setP1BoardColor(sel);
			else      AppSettings.setP2BoardColor(sel);
			AppSettings.save();
			if (onBoardColorChanged != null) onBoardColorChanged.accept(isP1, sel);
		});
		row.add(combo);

		row.add(Box.createHorizontalStrut(8));
		row.add(new JLabel("Texture:"));
		JComboBox<BoardTexture> textureCombo = new JComboBox<>(BoardTexture.values());
		textureCombo.setSelectedItem(currentTexture);
		textureCombo.setFocusable(false);
		combo.setEnabled(!currentTexture.hidesColour());
		textureCombo.addActionListener(e -> {
			BoardTexture sel = (BoardTexture) textureCombo.getSelectedItem();
			if (sel == null) return;
			combo.setEnabled(!sel.hidesColour());
			if (isP1) AppSettings.setP1BoardTexture(sel);
			else      AppSettings.setP2BoardTexture(sel);
			AppSettings.save();
			if (onBoardTextureChanged != null) onBoardTextureChanged.accept(isP1, sel);
		});
		row.add(textureCombo);
		row.setAlignmentX(Component.LEFT_ALIGNMENT);
		return row;
	}

	/** The titled outline round a group of settings. */
	private static Border group(String title) {
		return BorderFactory.createTitledBorder(new GroupEdge(), title, TitledBorder.LEFT, TitledBorder.TOP);
	}

	/**
	 * An etched line, in the theme's own border colour on Classic Blue: Swing etches one in shades of
	 * the panel's colour, and shades of blue are lost on the gradient.
	 */
	private static final class GroupEdge extends EtchedBorder {
		@Override
		public Color getHighlightColor(Component c) {
			return Theme.current() == Theme.MENU_BLUE
					? UIManager.getColor("Component.borderColor") : super.getHighlightColor(c);
		}

		@Override
		public Color getShadowColor(Component c) {
			return Theme.current() == Theme.MENU_BLUE ? new Color(0, 0, 20, 150) : super.getShadowColor(c);
		}
	}

	/** A line of small print, whose colour follows the theme. */
	private static final class SmallPrint extends JLabel {
		SmallPrint(String text) {
			super(text);
		}

		@Override
		public void updateUI() {
			super.updateUI();
			setForeground(ThemeColors.smallPrint());
		}
	}

	/** The card back in use, drawn as a small card as tall as {@code rows}, the lines it sits beside. */
	private static final class CardBackPreview extends JComponent {

		private final JComponent rows;
		private Image cardBack = CardBack.load();
		/** {@link #cardBack} scaled to the size last painted, or {@code null} before that. */
		private BufferedImage scaled;

		CardBackPreview(JComponent rows) {
			this.rows = rows;
		}

		/** Shows the card back now in the settings. */
		void reload() {
			cardBack = CardBack.load();
			scaled = null;
			repaint();
		}

		/** Asked of {@code rows} each time: a change of theme changes their height. */
		@Override
		public Dimension getPreferredSize() {
			int h = rows.getPreferredSize().height;
			return new Dimension(Math.round(h * (float) CardAnimation.CARD_W / CardAnimation.CARD_H), h);
		}

		@Override
		protected void paintComponent(Graphics g) {
			Dimension size = getPreferredSize();
			if (scaled == null || HiDpiCanvas.logicalWidth(scaled) != size.width
					|| HiDpiCanvas.logicalHeight(scaled) != size.height)
				scaled = CardAnimation.toARGB(cardBack, size.width, size.height, CardAnimation.renderScale());
			g.drawImage(HiDpiCanvas.display(scaled), 0, 0, null);
		}
	}

	private static Color hexToColor(String hex) {
		if (hex == null) return new Color(0x36b06a);
		String s = hex.trim();
		if (s.startsWith("#")) s = s.substring(1);
		if (s.length() == 3) {
			StringBuilder b = new StringBuilder();
			for (char c : s.toCharArray()) b.append(c).append(c);
			s = b.toString();
		}
		if (s.length() != 6) return new Color(0x36b06a);
		try {
			return new Color(Integer.parseInt(s, 16));
		} catch (NumberFormatException e) {
			return new Color(0x36b06a);
		}
	}

	private static String colorToHex(Color c) {
		return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
	}
}
