package com.kk.pde.ds.chatbot;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.IOException;
import java.util.List;

import javax.swing.JButton;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.border.EmptyBorder;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.kk.pde.ds.mcp.llm.TurnResult;

/**
 * Main chat window. Contains a model selector bar at the top,
 * a scrollable chat display in the center, and an input panel at the bottom.
 *
 * On startup, tests the API connection and auto-refreshes the model list.
 * {@link ModelSelector} is the list of models.
 */
public class ChatFrame extends JFrame {

	private static final long serialVersionUID = 1L;
	private static final Logger LOG = LoggerFactory.getLogger(ChatFrame.class);

	private final ChatService chatService;
	private final ChatPanel chatPanel;
	private final InputPanel inputPanel;
	private final ModelSelector modelSelector;
	private final JButton refreshModelsButton;
	private final JButton setDefaultButton;

	public ChatFrame(ChatService chatService) {
		this.chatService = chatService;

		setTitle("OSGi Chatbot");
		setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
		setPreferredSize(new Dimension(900, 600));

		JPanel contentPane = new JPanel(new BorderLayout(5, 5));
		contentPane.setBorder(new EmptyBorder(8, 8, 8, 8));
		contentPane.setBackground(DarkTheme.BG_DARK);
		setContentPane(contentPane);

		// --- Top bar: model selector ---
		JPanel topBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 2));
		topBar.setBackground(DarkTheme.BG_DARK);
		topBar.setOpaque(true);
		JLabel modelLabel = new JLabel("Model:");
		modelLabel.setForeground(DarkTheme.FG_PRIMARY);
		topBar.add(modelLabel);

		modelSelector = new ModelSelector(chatService.getConfig());
		topBar.add(modelSelector);

		refreshModelsButton = DarkTheme.createButton("Refresh Models");
		refreshModelsButton.addActionListener(new ActionListener() {
			@Override
			public void actionPerformed(ActionEvent e) {
				fetchModelsAsync();
			}
		});
		topBar.add(refreshModelsButton);

		setDefaultButton = DarkTheme.createButton("Set Default");
		setDefaultButton.addActionListener(new ActionListener() {
			@Override
			public void actionPerformed(ActionEvent e) {
				saveModelInUse();
			}
		});
		topBar.add(setDefaultButton);

		JButton settingsButton = DarkTheme.createButton("Settings");
		settingsButton.addActionListener(new ActionListener() {
			@Override
			public void actionPerformed(ActionEvent e) {
				new SettingsDialog(ChatFrame.this, chatService).setVisible(true); // waits until it closes
				modelSelector.showModelInUse();
			}
		});
		topBar.add(settingsButton);

		contentPane.add(topBar, BorderLayout.NORTH);

		// --- Center: chat display ---
		chatPanel = new ChatPanel();
		contentPane.add(chatPanel, BorderLayout.CENTER);

		// --- Bottom: input panel ---
		inputPanel = new InputPanel(
			new InputPanel.SendListener() {
				@Override
				public void onSend(String message) {
					sendMessageAsync(message);
				}
			},
			new InputPanel.ClearListener() {
				@Override
				public void onClear() {
					chatService.clearConversation();
					chatPanel.clear();
					chatPanel.addSystemMessage("Conversation cleared.");
				}
			}
		);
		contentPane.add(inputPanel, BorderLayout.SOUTH);

		pack();
		setLocationRelativeTo(null);
		inputPanel.focusInput();

		// Auto-test connection and fetch models after the frame is visible
		SwingUtilities.invokeLater(new Runnable() {
			@Override
			public void run() {
				testConnectionAndFetchModels();
			}
		});
	}

	/** The session model ends with the window. */
	@Override
	public void dispose() {
		chatService.getConfig().setSessionModel("");
		super.dispose();
	}

	/** Make the model in use the saved model. It is the session model, if the user selected one. */
	private void saveModelInUse() {
		String model = chatService.getConfig().getModel();
		try {
			chatService.getConfig().saveModel(model);
			chatPanel.addSystemMessage("Saved model: " + model);
		} catch (IOException e) {
			chatPanel.addSystemMessage(e.getMessage());
		}
		modelSelector.showModelInUse();
	}

	/**
	 * Test the API connection at startup. If successful, auto-refresh
	 * the model list so the user can pick from available models immediately.
	 */
	private void testConnectionAndFetchModels() {
		chatPanel.addSystemMessage("Testing connection to " + chatService.getConfig().getBaseUrl() + "...");

		new SwingWorker<ModelFetcher.Result, Void>() {
			@Override
			protected ModelFetcher.Result doInBackground() {
				return chatService.fetchModels();
			}

			@Override
			protected void done() {
				try {
					ModelFetcher.Result result = get();
					List<String> models = result.getModels();
					if (models.isEmpty()) {
						chatPanel.addSystemMessage(result.getFailure());
					} else {
						chatPanel.addSystemMessage(
							"Connected! Loaded " + models.size() + " tool-capable models.");
						modelSelector.setModels(models);
					}
				} catch (Exception e) {
					LOG.error("Startup connection test failed", e);
					chatPanel.addSystemMessage(
						"Connection failed: " + e.getMessage()
						+ "\nConfigure API key in Settings.");
				}
			}
		}.execute();
	}

	private void sendMessageAsync(final String message) {
		modelSelector.showModelInUse(); // the turn does not use a text that the user typed into the list
		chatPanel.addUserMessage(message);
		inputPanel.setSendEnabled(false);
		// Disable Clear too: the conversation refuses a clear during a turn.
		inputPanel.setClearEnabled(false);
		chatPanel.addSystemMessage("Thinking...");

		new SwingWorker<TurnResult, Void>() {
			@Override
			protected TurnResult doInBackground() {
				return chatService.send(message);
			}

			@Override
			protected void done() {
				try {
					chatPanel.addResult(get());
				} catch (Exception e) {
					LOG.error("Chat error", e);
					chatPanel.addFailure(e.getMessage());
				} finally {
					inputPanel.setSendEnabled(true);
					inputPanel.setClearEnabled(true);
					inputPanel.focusInput();
				}
			}
		}.execute();
	}

	private void fetchModelsAsync() {
		refreshModelsButton.setEnabled(false);
		refreshModelsButton.setText("Loading...");
		chatPanel.addSystemMessage("Fetching tool-capable models from " + chatService.getConfig().getBaseUrl() + "...");

		new SwingWorker<ModelFetcher.Result, Void>() {
			@Override
			protected ModelFetcher.Result doInBackground() {
				return chatService.fetchModels();
			}

			@Override
			protected void done() {
				try {
					ModelFetcher.Result result = get();
					List<String> models = result.getModels();
					if (models.isEmpty()) {
						chatPanel.addSystemMessage(result.getFailure());
					} else {
						modelSelector.setModels(models);
						chatPanel.addSystemMessage("Loaded " + models.size() + " tool-capable models.");
					}
				} catch (Exception e) {
					LOG.error("Failed to fetch models", e);
					chatPanel.addSystemMessage("Error fetching models: " + e.getMessage());
				} finally {
					refreshModelsButton.setEnabled(true);
					refreshModelsButton.setText("Refresh Models");
				}
			}
		}.execute();
	}
}
