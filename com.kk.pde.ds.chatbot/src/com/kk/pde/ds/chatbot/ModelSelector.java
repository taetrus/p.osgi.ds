package com.kk.pde.ds.chatbot;

import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JComboBox;
import javax.swing.JTextField;

/**
 * The list of models in the window, with a field to filter it. A model that the user selects becomes the
 * session model of {@link ChatConfig}. A typed text is only a filter: when the field loses the focus, it shows
 * the model in use again. Use this class on the event dispatch thread only.
 */
final class ModelSelector extends JComboBox<String> {

	private static final long serialVersionUID = 1L;

	private final ChatConfig config;
	private final DefaultComboBoxModel<String> items;

	/** The models of the endpoint, without the filter. Empty until {@link #setModels}. */
	private List<String> allModels = new ArrayList<String>();

	/** True while this class changes the items. Swing then also reports a selection, but not of the user. */
	private boolean changingItems;

	ModelSelector(ChatConfig config) {
		this(config, new DefaultComboBoxModel<String>());
	}

	private ModelSelector(final ChatConfig config, DefaultComboBoxModel<String> items) {
		super(items);
		this.config = config;
		this.items = items;
		setEditable(true);
		setPreferredSize(new Dimension(350, 26));
		setBackground(DarkTheme.BG_MEDIUM);
		setForeground(DarkTheme.FG_PRIMARY);
		showModelInUse();
		addActionListener(new ActionListener() {
			@Override
			public void actionPerformed(ActionEvent e) {
				String selected = (String) getSelectedItem();
				if (changingItems || !allModels.contains(selected)) {
					return;
				}
				// setModels() selects the model in use again. That is not a selection of the user.
				if (!selected.equals(config.getModel())) {
					config.setSessionModel(selected);
				}
				showModelInUse(); // and all items again, without the filter
			}
		});
		setupAutocomplete();
	}

	/** Replace the models of the endpoint. If the user entered one of them before, it applies now. */
	void setModels(List<String> models) {
		Object entered = getSelectedItem();
		allModels = new ArrayList<String>(models);
		showModelInUse();
		if (allModels.contains(entered)) {
			setSelectedItem(entered);
		}
	}

	/** Show the model that the next turn uses, and no filter. Call this after a change of the settings. */
	void showModelInUse() {
		String model = config.getModel();
		changingItems = true;
		try {
			items.removeAllElements();
			for (String m : allModels.isEmpty() ? Collections.singletonList(model) : allModels) {
				items.addElement(m);
			}
			setSelectedItem(model);
		} finally {
			changingItems = false;
		}
	}

	/**
	 * Attach a KeyListener to the editor field for type-to-filter
	 * autocomplete. Uses KeyListener instead of DocumentListener so that
	 * only real keyboard input triggers filtering — programmatic text
	 * changes (e.g. when user selects from dropdown) are ignored.
	 */
	private void setupAutocomplete() {
		final JTextField editorField = (JTextField) getEditor().getEditorComponent();
		editorField.addFocusListener(new FocusAdapter() {
			@Override
			public void focusLost(FocusEvent e) {
				if (!e.isTemporary()) { // temporary: the user is in a different window and comes back
					showModelInUse();
				}
			}
		});
		editorField.addKeyListener(new KeyAdapter() {
			@Override
			public void keyReleased(KeyEvent e) {
				int code = e.getKeyCode();
				// Ignore navigation keys — let the combo handle them
				if (code == KeyEvent.VK_ENTER || code == KeyEvent.VK_ESCAPE
						|| code == KeyEvent.VK_UP || code == KeyEvent.VK_DOWN) {
					return;
				}
				if (allModels.isEmpty()) return;

				String input = editorField.getText().trim().toLowerCase();
				changingItems = true;
				try {
					items.removeAllElements();
					for (String m : allModels) {
						if (m.toLowerCase().contains(input)) {
							items.addElement(m);
						}
					}
					// Restore the typed text (addElement changes it)
					editorField.setText(input);
					if (items.getSize() > 0) {
						showPopup();
					} else {
						hidePopup();
					}
				} finally {
					changingItems = false;
				}
			}
		});
	}
}
