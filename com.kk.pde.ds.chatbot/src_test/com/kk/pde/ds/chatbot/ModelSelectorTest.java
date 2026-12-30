package com.kk.pde.ds.chatbot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.awt.Component;
import java.awt.event.FocusEvent;
import java.awt.event.FocusListener;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import javax.swing.SwingUtilities;
import javax.swing.text.JTextComponent;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.kk.pde.ds.openrouter.SavedSettings;

/**
 * Tier-1 tests of {@link ModelSelector}, the list of models in the window: the text in it is the model that the
 * next turn uses.
 *
 * <p>A combo box needs no window and no screen, and the build runs these tests headless. The settings are real, with
 * a temporary file. {@code setSelectedItem} is what Swing calls when the user selects an item.</p>
 */
class ModelSelectorTest {

	@TempDir
	File folder;

	private ChatConfig config;
	private ModelSelector selector;

	@BeforeEach
	void setUp() throws Exception {
		config = new ChatConfig(new File(folder, "chatbot.properties"));
		config.save(new SavedSettings("", "vendor/a", ""));
		SwingUtilities.invokeAndWait(() -> selector = new ModelSelector(config));
	}

	/** The text that the user sees. */
	private String shownText() throws Exception {
		String[] text = new String[1];
		SwingUtilities.invokeAndWait(() -> text[0] = ((JTextComponent) selector.getEditor().getEditorComponent()).getText());
		return text[0];
	}

	private List<String> items() throws Exception {
		List<String> items = new ArrayList<String>();
		SwingUtilities.invokeAndWait(() -> {
			for (int i = 0; i < selector.getItemCount(); i++) {
				items.add(selector.getItemAt(i));
			}
		});
		return items;
	}

	private void setModels(String... models) throws Exception {
		SwingUtilities.invokeAndWait(() -> selector.setModels(Arrays.asList(models)));
	}

	private void select(String model) throws Exception {
		SwingUtilities.invokeAndWait(() -> selector.setSelectedItem(model));
	}

	/** Type this text into the field. With no window, no component has the focus, so the test calls the listeners. */
	private void type(String text) throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			JTextComponent field = (JTextComponent) selector.getEditor().getEditorComponent();
			field.setText(text);
			for (KeyListener listener : field.getKeyListeners()) {
				listener.keyReleased(new KeyEvent(field, KeyEvent.KEY_RELEASED, 0, 0, KeyEvent.VK_Z, 'z'));
			}
		});
	}

	/** @param temporary true if a different window gets the focus, and the field gets it back later */
	private void loseTheFocus(boolean temporary) throws Exception {
		SwingUtilities.invokeAndWait(() -> {
			Component field = selector.getEditor().getEditorComponent();
			for (FocusListener listener : field.getFocusListeners()) {
				listener.focusLost(new FocusEvent(field, FocusEvent.FOCUS_LOST, temporary));
			}
		});
	}

	@Test
	void anItemThatTheUserSelectsIsTheSessionModel() throws Exception {
		assertEquals("vendor/a", shownText());
		assertEquals(Arrays.asList("vendor/a"), items(), "before the list comes");
		setModels("vendor/a", "vendor/b");

		select("vendor/b");

		assertEquals("vendor/b", config.getModel());
		assertEquals("vendor/b", shownText());
		assertEquals("vendor/a", config.readSaved().getModel());
	}

	/** Before the change, the list showed the earlier model after a save in the Settings dialog. */
	@Test
	void theListShowsTheSavedModelImmediatelyAfterASave() throws Exception {
		setModels("vendor/a", "vendor/b");
		select("vendor/b");

		config.save(new SavedSettings("", "vendor/not-in-the-list", ""));
		SwingUtilities.invokeAndWait(() -> selector.showModelInUse());

		assertEquals("vendor/not-in-the-list", shownText());
		assertEquals(Arrays.asList("vendor/a", "vendor/b"), items());
	}

	/** Only the user makes a session model. If the list made one, it would hide a later change of the file. */
	@Test
	void aNewListIsNotASelectionOfTheUser() throws Exception {
		setModels("vendor/a", "vendor/b");
		assertEquals("vendor/a", shownText());

		new SavedSettings("", "vendor/b", "").write(new File(folder, "chatbot.properties"));
		config.readSaved();

		assertEquals("vendor/b", config.getModel());
	}

	/** The connection test can be slow. The user can enter a model before the list comes. */
	@Test
	void aModelThatTheUserEnteredBeforeTheListCameApplies() throws Exception {
		select("vendor/b");
		assertEquals("vendor/a", config.getModel(), "not in the list, so it does not apply");

		setModels("vendor/a", "vendor/b");

		assertEquals("vendor/b", config.getModel());
		assertEquals("vendor/b", shownText());
	}

	/** Before the change, the text stayed in the field, but the next turn used a different model. */
	@Test
	void aTypedTextIsOnlyAFilterAndGoesAwayWithTheFocus() throws Exception {
		setModels("vendor/a", "vendor/b");
		type("zzz");
		assertEquals("zzz", shownText());
		assertEquals(Collections.emptyList(), items(), "the filter finds nothing");

		loseTheFocus(false);

		assertEquals("vendor/a", config.getModel());
		assertEquals("vendor/a", shownText());
		assertEquals(Arrays.asList("vendor/a", "vendor/b"), items());
	}

	/** For example, the user gets the name of the model from the browser. */
	@Test
	void theFilterStaysWhileTheUserIsInADifferentWindow() throws Exception {
		setModels("vendor/a", "vendor/b");
		type("zzz");

		loseTheFocus(true);

		assertEquals("zzz", shownText());
	}

	@Test
	void aNewListReplacesATextThatIsNotAModel() throws Exception {
		setModels("vendor/a", "vendor/b");
		select("vend");

		setModels("vendor/a", "vendor/c");

		assertEquals("vendor/a", config.getModel());
		assertEquals("vendor/a", shownText());
	}
}
