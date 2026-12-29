package com.kk.pde.ds.chatbot;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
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

	@Test
	void aNewListReplacesATextThatIsNotAModel() throws Exception {
		setModels("vendor/a", "vendor/b");
		select("vend");

		setModels("vendor/a", "vendor/c");

		assertEquals("vendor/a", config.getModel());
		assertEquals("vendor/a", shownText());
	}
}
