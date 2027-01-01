package shufflingway.dialog;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Component;
import java.util.ArrayList;
import java.util.List;

import javax.swing.JComboBox;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;

import org.junit.jupiter.api.Test;

import shufflingway.ElementColor;
import shufflingway.graphics.BoardTexture;

/** A field's row in Preferences: its colour cannot be chosen while its texture hides the colour. */
class FieldRowTest {

	@Test
	void theColourIsOffOnlyForATextureThatHidesIt() throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			for (BoardTexture t : BoardTexture.values()) {
				JPanel row = PreferencesDialog.buildFieldColorRow("P1 Field:", ElementColor.boardColorChoices()[0], t,
						true, null, null);
				List<JComboBox<?>> combos = new ArrayList<>();
				for (Component c : row.getComponents()) if (c instanceof JComboBox<?> combo) combos.add(combo);
				assertEquals(2, combos.size());
				assertEquals(t != BoardTexture.CLASSIC_BLUE && t != BoardTexture.MODERN_BLUE, combos.get(0).isEnabled(),
						"the colour, with " + t);
				assertEquals(t, combos.get(1).getSelectedItem());
				assertEquals(true, combos.get(1).isEnabled(), "the texture, with " + t);
			}
		});
	}
}
