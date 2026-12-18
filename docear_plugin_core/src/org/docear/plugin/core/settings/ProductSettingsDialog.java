package org.docear.plugin.core.settings;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSpinner;
import javax.swing.JTabbedPane;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.border.EmptyBorder;

import javax.swing.JTextArea;

import org.docear.plugin.core.auth.TwigmarkAuthClient;
import org.docear.plugin.core.auth.TwigmarkSyncActivity;
import org.docear.plugin.core.auth.TwigmarkSyncSnapshot;
import org.docear.plugin.core.eagle.EagleConfig;
import org.docear.plugin.core.eagle.EagleItemIndex;
import org.docear.plugin.core.todoist.TodoistConfig;
import org.docear.plugin.core.todoist.TodoistSettingsAction;
import org.freeplane.core.resources.ResourceController;
import org.freeplane.core.ui.AFreeplaneAction;
import org.freeplane.core.ui.theme.DocearUiTheme;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.core.util.MindMapFileIdentity;
import org.freeplane.core.util.TextUtils;
import org.freeplane.features.encrypt.EncryptionConfig;
import org.freeplane.features.mode.Controller;
import org.freeplane.view.swing.features.finance.FinanceLedgerService;
import org.freeplane.view.swing.features.git.GitConfig;
import org.freeplane.view.swing.features.pomodoro.TimelineSyncService;
import org.freeplane.view.swing.features.pomodoro.TimelineSyncSettings;

/**
 * Product settings hub: working directory + MCP / Git / Finance / QuickCapture / Eagle.
 */
public final class ProductSettingsDialog extends JDialog {
	private static final long serialVersionUID = 1L;

	private static final String PROP_INBOX_DIRECTORY = "quickcapture.inbox_directory";
	private static final String PROP_INBOX_FILENAME = "quickcapture.inbox_filename";

	private final JTextField workingDirField = new JTextField(36);
	private final JTextField configDirField = new JTextField(36);
	private final JTextArea eagleLibrariesArea = new JTextArea(5, 36);
	private final JTextField eaglePrimaryField = new JTextField(36);
	private final JCheckBox eagleAutoImport = new JCheckBox();
	private final JLabel eagleIndexLabel = DocearUiTheme.mutedLabel(" ");
	private final JCheckBox mcpEnabled = new JCheckBox();
	private final JTextField mcpHostField = new JTextField(16);
	private final JSpinner mcpPortSpinner = new JSpinner(new SpinnerNumberModel(7720, 1, 65535, 1));
	private final JCheckBox mcpReadOnly = new JCheckBox();
	private final JCheckBox mcpAuthEnabled = new JCheckBox();
	private final JPasswordField mcpApiKeyField = new JPasswordField(28);
	private final JComboBox mcpAuthRoleCombo = new JComboBox(new String[] {
	        "owner", "write", "read" });
	private final JCheckBox mcpWebEnabled = new JCheckBox();
	private final JTextField mcpLlmBaseUrlField = new JTextField(28);
	private final JPasswordField mcpLlmApiKeyField = new JPasswordField(28);
	private final JTextField mcpLlmModelField = new JTextField(20);
	private final JCheckBox mcpCursorSync = new JCheckBox();
	private final JCheckBox mcpAuditEnabled = new JCheckBox();
	private final JLabel mcpStatusBadge = DocearUiTheme.titleLabel(" ");
	private final JLabel mcpStatusLabel = DocearUiTheme.mutedLabel(" ");
	private final JLabel mcpAuditLabel = DocearUiTheme.mutedLabel(" ");
	private final JLabel mcpWebUrlLabel = DocearUiTheme.mutedLabel(" ");
	private final JTextField gitRepoField = new JTextField(36);
	private final JTextField financeMapField = new JTextField(36);
	private final JTextField inboxDirField = new JTextField(36);
	private final JTextField inboxFileField = new JTextField(16);
	private final JTextField windowTaglineField = new JTextField(28);
	private static final String PROP_WINDOW_TAGLINE = "twigmark.window.tagline";
	private static final String DEFAULT_WINDOW_TAGLINE = "\u601d\u7ef4\u5bfc\u56fe";
	private final JTextField accountApiBaseField = new JTextField(28);
	private final JTextField accountUserField = new JTextField(20);
	private final JPasswordField accountPasswordField = new JPasswordField(20);
	private final JLabel accountIdentityLabel = DocearUiTheme.titleLabel(" ");
	private final JLabel accountStatusLabel = DocearUiTheme.mutedLabel(" ");
	private final JTextArea accountLogArea = new JTextArea(8, 42);
	private JPanel accountLoginBox;
	private JLabel accountHintLabel;
	private JButton accountLoginButton;
	private JButton accountLogoutButton;
	private JButton accountSwitchButton;
	private boolean accountEditingLogin;
	private final List accountLocalLog = new ArrayList();
	private final List accountServerLog = new ArrayList();
	private JButton accountPushButton;
	private JButton accountPullButton;
	private boolean accountSyncing;
	private final TwigmarkSyncActivity.Listener accountActivityListener = new TwigmarkSyncActivity.Listener() {
		public void changed() {
			if (!isDisplayable()) {
				return;
			}
			accountStatusLabel.setText(TwigmarkSyncActivity.currentText());
			final boolean busy = TwigmarkSyncActivity.isRunning();
			if (accountPushButton != null) {
				accountPushButton.setEnabled(TwigmarkAuthClient.isSignedIn() && !busy);
			}
			if (accountPullButton != null) {
				accountPullButton.setEnabled(TwigmarkAuthClient.isSignedIn() && !busy);
			}
			renderAccountLog();
		}
	};
	private final JCheckBox timelineEnabled = new JCheckBox();
	private final JCheckBox timelineAuto = new JCheckBox();
	private final JCheckBox timelinePrivate = new JCheckBox();
	private final JTextField timelineUrlField = new JTextField(28);
	private final JTextField timelineUserField = new JTextField(20);
	private final JPasswordField timelinePasswordField = new JPasswordField(20);
	private final JTextField timelineMachineField = new JTextField(20);
	private final JTextField timelineSoftwareField = new JTextField(20);
	private final JTextField timelineTagField = new JTextField(20);
	private final JLabel timelineDeviceLabel = DocearUiTheme.mutedLabel(" ");
	private final JLabel timelineStatus = DocearUiTheme.mutedLabel(" ");
	private JButton timelineSyncButton;
	private final JPasswordField todoistTokenField = new JPasswordField(28);
	private final JTextField todoistProjectField = new JTextField(28);
	private final JTextField todoistProjectIdField = new JTextField(28);
	private final JTextField todoistImportField = new JTextField(28);
	private final JCheckBox todoistAuto = new JCheckBox();
	private final JSpinner todoistInterval = new JSpinner(new SpinnerNumberModel(15, 1, 120, 1));
	private final JPasswordField encryptPasswordField = new JPasswordField(28);
	private final JPasswordField encryptConfirmField = new JPasswordField(28);
	private boolean saved;

	private ProductSettingsDialog(final Frame owner, final boolean firstRun) {
		super(owner, firstRun ? TextUtils.getText("ProductSettingsAction.first_run_title")
		        : TextUtils.getText("ProductSettingsAction.text"), true);
		setLayout(new BorderLayout(0, 0));
		getContentPane().setBackground(DocearUiTheme.CANVAS);
		final JPanel root = new JPanel(new BorderLayout(0, 0));
		DocearUiTheme.styleCanvas(root);
		root.setBorder(new EmptyBorder(12, 14, 10, 14));

		final JLabel intro = DocearUiTheme.mutedLabel(firstRun
		        ? TextUtils.getText("ProductSettingsAction.first_run_hint")
		        : TextUtils.getText("ProductSettingsAction.hint"));
		intro.setBorder(new EmptyBorder(0, 0, 10, 0));
		root.add(intro, BorderLayout.NORTH);

		final JTabbedPane tabs = new JTabbedPane();
		tabs.setFont(DocearUiTheme.font(12f, Font.BOLD));
		tabs.addTab(TextUtils.getText("ProductSettingsAction.tab.working_dir"), tabPage(buildWorkingDirTab()));
		tabs.addTab(TextUtils.getText("ProductSettingsAction.tab.account"), tabPage(buildAccountTab()));
		tabs.addTab(TextUtils.getText("ProductSettingsAction.tab.mcp"), tabPage(buildMcpTab()));
		tabs.addTab(TextUtils.getText("ProductSettingsAction.tab.git"), tabPage(buildGitTab()));
		tabs.addTab(TextUtils.getText("ProductSettingsAction.tab.finance"), tabPage(buildFinanceTab()));
		tabs.addTab(TextUtils.getText("ProductSettingsAction.tab.timeline"), tabPage(buildTimelineTab()));
		tabs.addTab(TextUtils.getText("ProductSettingsAction.tab.quickcapture"), tabPage(buildQuickCaptureTab()));
		tabs.addTab(TextUtils.getText("ProductSettingsAction.tab.eagle"), tabPage(buildEagleTab()));
		tabs.addTab(TextUtils.getText("todoist.settings.title"), tabPage(buildTodoistSection()));
		tabs.addTab(TextUtils.getText("encryption.settings.title"), tabPage(buildEncryptionSection()));
		tabs.addTab(TextUtils.getText("ProductSettingsAction.section.preferences"), tabPage(buildPreferencesSection()));
		tabs.setPreferredSize(new Dimension(760, 640));
		root.add(tabs, BorderLayout.CENTER);

		final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
		buttons.setOpaque(false);
		buttons.setBorder(new EmptyBorder(10, 0, 0, 0));
		final JButton cancel = DocearUiTheme.softButton(TextUtils.getText("cancel"));
		final JButton save = DocearUiTheme.primaryButton(TextUtils.getText("ok"));
		cancel.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				saved = false;
				dispose();
			}
		});
		save.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				if (applyChanges(firstRun)) {
					saved = true;
					dispose();
				}
			}
		});
		buttons.add(cancel);
		buttons.add(save);
		root.add(buttons, BorderLayout.SOUTH);

		add(root);
		loadValues();
		TwigmarkSyncActivity.installStatusBar();
		TwigmarkSyncActivity.addListener(accountActivityListener);
		addWindowListener(new WindowAdapter() {
			public void windowClosed(final WindowEvent e) {
				TwigmarkSyncActivity.removeListener(accountActivityListener);
			}
		});
		pack();
		setMinimumSize(new Dimension(680, 480));
		setLocationRelativeTo(owner);
	}

	public static boolean showDialog(final boolean firstRun) {
		final Frame frame = Controller.getCurrentController().getViewController().getFrame();
		final ProductSettingsDialog dialog = new ProductSettingsDialog(frame, firstRun);
		dialog.setVisible(true);
		return dialog.saved;
	}

	private JComponent tabPage(final JComponent body) {
		final JPanel wrap = new JPanel(new BorderLayout());
		DocearUiTheme.styleCanvas(wrap);
		wrap.add(body, BorderLayout.NORTH);
		final JScrollPane scroll = new JScrollPane(wrap);
		scroll.setBorder(null);
		scroll.getViewport().setOpaque(false);
		scroll.setOpaque(false);
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		return scroll;
	}

	private JPanel buildTodoistSection() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		int row = 0;
		addLabel(panel, c, row, TextUtils.getText("todoist.settings.token"));
		c.gridx = 1;
		c.gridy = row;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(todoistTokenField, c);
		row++;
		addLabel(panel, c, row, TextUtils.getText("todoist.settings.project"));
		c.gridx = 1;
		c.gridy = row;
		panel.add(todoistProjectField, c);
		row++;
		addLabel(panel, c, row, TextUtils.getText("todoist.settings.project_id"));
		c.gridx = 1;
		c.gridy = row;
		panel.add(todoistProjectIdField, c);
		row++;
		addLabel(panel, c, row, TextUtils.getText("todoist.settings.import_target"));
		final JPanel importRow = new JPanel(new BorderLayout(6, 0));
		importRow.setOpaque(false);
		importRow.add(todoistImportField, BorderLayout.CENTER);
		final JButton browse = DocearUiTheme.softButton(TextUtils.getText("browse"));
		browse.addActionListener(new ActionListener() {
			public void actionPerformed(final ActionEvent e) {
				final File selected = TodoistSettingsAction.chooseImportTarget(ProductSettingsDialog.this,
				        todoistImportField.getText());
				if (selected != null) {
					todoistImportField.setText(selected.getAbsolutePath());
				}
			}
		});
		importRow.add(browse, BorderLayout.EAST);
		c.gridx = 1;
		c.gridy = row;
		panel.add(importRow, c);
		row++;
		todoistAuto.setText(TextUtils.getText("todoist.settings.auto_sync"));
		todoistAuto.setOpaque(false);
		addCheck(panel, c, row, todoistAuto);
		row++;
		addLabel(panel, c, row, TextUtils.getText("todoist.settings.auto_sync_interval"));
		c.gridx = 1;
		c.gridy = row;
		c.fill = GridBagConstraints.NONE;
		panel.add(todoistInterval, c);
		row++;
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 3;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("todoist.settings.hint")), c);
		return panel;
	}

	private JPanel buildEncryptionSection() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		addLabel(panel, c, 0, TextUtils.getText("encryption.settings.password"));
		c.gridx = 1;
		c.gridy = 0;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(encryptPasswordField, c);
		addLabel(panel, c, 1, TextUtils.getText("encryption.settings.confirm"));
		c.gridx = 1;
		c.gridy = 1;
		panel.add(encryptConfirmField, c);
		c.gridx = 0;
		c.gridy = 2;
		c.gridwidth = 3;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("encryption.settings.hint")), c);
		return panel;
	}

	private JPanel buildPreferencesSection() {
		final JPanel panel = formPanel();
		panel.setLayout(new BorderLayout(0, 8));
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("ProductSettingsAction.preferences.hint")),
		        BorderLayout.NORTH);
		final JPanel tagline = new JPanel(new BorderLayout(8, 0));
		tagline.setOpaque(false);
		tagline.add(DocearUiTheme.mutedLabel("\u7a97\u53e3\u6807\u9898"), BorderLayout.WEST);
		windowTaglineField.setToolTipText("\u663e\u793a\u5728 Twigmark \u540e\u9762\u3002\u7559\u7a7a\u5219\u53ea\u663e\u793a Twigmark\u3002");
		tagline.add(windowTaglineField, BorderLayout.CENTER);
		panel.add(tagline, BorderLayout.CENTER);
		final JButton open = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.preferences.open"));
		open.addActionListener(new ActionListener() {
			public void actionPerformed(final ActionEvent e) {
				final AFreeplaneAction action = Controller.getCurrentModeController().getAction("PropertyAction");
				if (action != null) {
					action.actionPerformed(new ActionEvent(open, ActionEvent.ACTION_PERFORMED, ""));
				}
			}
		});
		final JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
		row.setOpaque(false);
		row.add(open);
		panel.add(row, BorderLayout.SOUTH);
		return panel;
	}

	private JPanel buildAccountTab() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		int row = 0;

		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 3;
		c.weightx = 1;
		panel.add(accountIdentityLabel, c);
		row++;

		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 3;
		panel.add(accountStatusLabel, c);
		row++;

		accountLoginBox = formPanel();
		final GridBagConstraints loginConstraints = baseConstraints();
		addLabel(accountLoginBox, loginConstraints, 0, TextUtils.getText("ProductSettingsAction.account.api_base"));
		loginConstraints.gridx = 1;
		loginConstraints.gridy = 0;
		loginConstraints.weightx = 1;
		accountLoginBox.add(accountApiBaseField, loginConstraints);
		addLabel(accountLoginBox, loginConstraints, 1, TextUtils.getText("ProductSettingsAction.account.username"));
		loginConstraints.gridx = 1;
		loginConstraints.gridy = 1;
		accountLoginBox.add(accountUserField, loginConstraints);
		addLabel(accountLoginBox, loginConstraints, 2, TextUtils.getText("ProductSettingsAction.account.password"));
		loginConstraints.gridx = 1;
		loginConstraints.gridy = 2;
		accountLoginBox.add(accountPasswordField, loginConstraints);
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 3;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(accountLoginBox, c);
		row++;

		final JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
		actions.setOpaque(false);
		accountLoginButton = DocearUiTheme.primaryButton(TextUtils.getText("ProductSettingsAction.account.login"));
		accountLogoutButton = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.account.logout"));
		accountSwitchButton = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.account.switch"));
		accountPushButton = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.account.sync_push"));
		accountPullButton = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.account.sync_pull"));
		final JButton syncRefresh = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.account.sync_refresh"));
		accountLoginButton.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				doAccountLogin();
			}
		});
		accountLogoutButton.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				doAccountLogout();
			}
		});
		accountSwitchButton.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				accountEditingLogin = true;
				accountPasswordField.setText("");
				refreshAccountChrome();
			}
		});
		accountPushButton.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				doAccountSyncPush();
			}
		});
		accountPullButton.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				doAccountSyncPull();
			}
		});
		syncRefresh.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				refreshAccountServerLog();
			}
		});
		actions.add(accountLoginButton);
		actions.add(accountSwitchButton);
		actions.add(accountLogoutButton);
		actions.add(accountPushButton);
		actions.add(accountPullButton);
		actions.add(syncRefresh);
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 3;
		c.fill = GridBagConstraints.NONE;
		panel.add(actions, c);
		row++;

		accountHintLabel = DocearUiTheme.mutedLabel(TextUtils.getText("ProductSettingsAction.account.hint"));
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 3;
		panel.add(accountHintLabel, c);
		row++;

		addLabel(panel, c, row, TextUtils.getText("ProductSettingsAction.account.sync_log"));
		row++;
		accountLogArea.setEditable(false);
		accountLogArea.setLineWrap(true);
		accountLogArea.setWrapStyleWord(true);
		accountLogArea.setFont(DocearUiTheme.font(12f));
		final JScrollPane logScroll = new JScrollPane(accountLogArea);
		logScroll.setPreferredSize(new Dimension(520, 320));
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 3;
		c.weightx = 1;
		c.fill = GridBagConstraints.BOTH;
		panel.add(logScroll, c);
		loadAccountLog();
		refreshAccountServerLog();
		return panel;
	}

	private void doAccountLogin() {
		TwigmarkAuthClient.persistApiBase(accountApiBaseField.getText());
		final String user = accountUserField.getText() == null ? "" : accountUserField.getText().trim();
		final String password = passwordValue(accountPasswordField);
		if (user.length() == 0 || password.length() == 0) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.account.need_credentials"),
			        getTitle(), JOptionPane.WARNING_MESSAGE);
			return;
		}
		try {
			new TwigmarkAuthClient().login(user, password);
			accountPasswordField.setText("");
			accountEditingLogin = false;
			refreshAccountChrome();
		}
		catch (Exception ex) {
			JOptionPane.showMessageDialog(this, ex.getMessage(), getTitle(), JOptionPane.ERROR_MESSAGE);
		}
	}

	private void doAccountLogout() {
		try {
			new TwigmarkAuthClient().logout();
		}
		catch (Exception ex) {
			TwigmarkAuthClient.clearSession();
		}
		accountEditingLogin = true;
		refreshAccountChrome();
	}

	private void doAccountSyncPush() {
		if (!TwigmarkAuthClient.isSignedIn()) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.account.need_login"),
			        getTitle(), JOptionPane.WARNING_MESSAGE);
			return;
		}
		if (TwigmarkSyncActivity.isRunning()) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.account.sync_busy"),
			        getTitle(), JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		TwigmarkAuthClient.persistApiBase(accountApiBaseField.getText());
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		TwigmarkSyncActivity.installStatusBar();
		setAccountSyncing(true);
		showAccountProgress("scan", 0, 0, "");
		final ProductSettingsDialog dialog = this;
		new Thread(new Runnable() {
			public void run() {
				try {
					final TwigmarkAuthClient.SyncResult result = new TwigmarkAuthClient().pushCommit(root,
					        "desktop push", 					        new TwigmarkAuthClient.SyncProgress() {
						        public void onProgress(final String stage, final int done, final int total,
						                final String detail) {
							        showAccountProgress(stage, done, total, detail);
						        }
					        });
					final String commit = result.commitId == null ? "-"
					        : result.commitId.substring(0, Math.min(8, result.commitId.length()));
					final String pushed = TextUtils.format("ProductSettingsAction.account.log_push_ok",
					        Integer.valueOf(result.entryCount), Integer.valueOf(result.blobsUploaded), commit);
					final String line = result.skipped > 0
					        ? pushed + TextUtils.format("ProductSettingsAction.account.log_skipped",
					                Integer.valueOf(result.skipped))
					        : pushed;
					TwigmarkSyncSnapshot.remember(root, result.commitId);
					javax.swing.SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							rememberAccountLog(line);
							TwigmarkSyncActivity.finish(line);
							setAccountSyncing(false);
							refreshAccountChrome();
							refreshAccountServerLog();
						}
					});
				}
				catch (final Throwable ex) {
					final String line = TextUtils.format("ProductSettingsAction.account.log_fail",
					        ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
					javax.swing.SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							rememberAccountLog(line);
							TwigmarkSyncActivity.finish(line);
							setAccountSyncing(false);
							refreshAccountChrome();
							final java.awt.Component owner = dialog.isDisplayable() ? (java.awt.Component) dialog
							        : org.freeplane.features.mode.Controller.getCurrentController().getViewController()
							                .getFrame();
							JOptionPane.showMessageDialog(owner, ex.getMessage(), dialog.getTitle(),
							        JOptionPane.ERROR_MESSAGE);
						}
					});
				}
			}
		}, "twigmark-sync-push").start();
	}

	private void doAccountSyncPull() {
		if (!TwigmarkAuthClient.isSignedIn()) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.account.need_login"),
			        getTitle(), JOptionPane.WARNING_MESSAGE);
			return;
		}
		if (TwigmarkSyncActivity.isRunning()) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.account.sync_busy"),
			        getTitle(), JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		TwigmarkAuthClient.persistApiBase(accountApiBaseField.getText());
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		TwigmarkSyncActivity.installStatusBar();
		setAccountSyncing(true);
		showAccountProgress("pull", 0, 0, "");
		final ProductSettingsDialog dialog = this;
		new Thread(new Runnable() {
			public void run() {
				try {
					final TwigmarkAuthClient.SyncResult result = new TwigmarkAuthClient().pullCommit(root,
					        new TwigmarkAuthClient.SyncProgress() {
						        public void onProgress(final String stage, final int done, final int total,
						                final String detail) {
							        showAccountProgress(stage, done, total, detail);
						        }
					        });
					final String line = TextUtils.format("ProductSettingsAction.account.log_pull_ok",
					        Integer.valueOf(result.entryCount), Integer.valueOf(result.blobsDownloaded));
					TwigmarkSyncSnapshot.remember(root, result.commitId);
					javax.swing.SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							rememberAccountLog(line);
							TwigmarkSyncActivity.finish(line);
							setAccountSyncing(false);
							refreshAccountChrome();
							refreshAccountServerLog();
						}
					});
				}
				catch (final Throwable ex) {
					final String line = TextUtils.format("ProductSettingsAction.account.log_fail",
					        ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
					javax.swing.SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							rememberAccountLog(line);
							TwigmarkSyncActivity.finish(line);
							setAccountSyncing(false);
							refreshAccountChrome();
							final java.awt.Component owner = dialog.isDisplayable() ? (java.awt.Component) dialog
							        : org.freeplane.features.mode.Controller.getCurrentController().getViewController()
							                .getFrame();
							JOptionPane.showMessageDialog(owner, ex.getMessage(), dialog.getTitle(),
							        JOptionPane.ERROR_MESSAGE);
						}
					});
				}
			}
		}, "twigmark-sync-pull").start();
	}

	private static String accountIdentityText() {
		if (!TwigmarkAuthClient.isSignedIn()) {
			return TextUtils.getText("ProductSettingsAction.account.status_signed_out");
		}
		final String name = TwigmarkAuthClient.currentUsername();
		final String email = TwigmarkAuthClient.currentEmail();
		if (email.length() > 0 && !email.equalsIgnoreCase(name)) {
			return TextUtils.format("ProductSettingsAction.account.signed_in_detail", name, email);
		}
		return TextUtils.format("ProductSettingsAction.account.status_signed_in", name);
	}

	private void refreshAccountChrome() {
		final boolean signedIn = TwigmarkAuthClient.isSignedIn();
		accountIdentityLabel.setText(accountIdentityText());
		final boolean showLogin = !signedIn || accountEditingLogin;
		if (accountLoginBox != null) {
			accountLoginBox.setVisible(showLogin);
		}
		if (accountHintLabel != null) {
			accountHintLabel.setVisible(!signedIn);
		}
		if (accountLoginButton != null) {
			accountLoginButton.setVisible(showLogin);
		}
		if (accountSwitchButton != null) {
			accountSwitchButton.setVisible(signedIn && !accountEditingLogin);
		}
		if (accountLogoutButton != null) {
			accountLogoutButton.setVisible(signedIn);
		}
		final boolean busy = TwigmarkSyncActivity.isRunning();
		if (accountPushButton != null) {
			accountPushButton.setVisible(signedIn);
			accountPushButton.setEnabled(signedIn && !busy);
		}
		if (accountPullButton != null) {
			accountPullButton.setVisible(signedIn);
			accountPullButton.setEnabled(signedIn && !busy);
		}
		if (busy) {
			accountStatusLabel.setText(TwigmarkSyncActivity.currentText());
		}
		else if (TwigmarkSyncActivity.currentText().length() > 0) {
			accountStatusLabel.setText(TwigmarkSyncActivity.currentText());
		}
		else {
			accountStatusLabel.setText(signedIn ? TextUtils.getText("ProductSettingsAction.account.idle") : " ");
		}
		revalidate();
		repaint();
	}

	private void setAccountSyncing(final boolean syncing) {
		accountSyncing = syncing;
		if (accountPushButton != null) {
			accountPushButton.setEnabled(!syncing);
		}
		if (accountPullButton != null) {
			accountPullButton.setEnabled(!syncing);
		}
	}

	private void showAccountProgress(final String stage, final int done, final int total, final String detail) {
		final String name = detail == null ? "" : detail;
		final String text;
		if ("scan".equals(stage)) {
			text = TextUtils.format("ProductSettingsAction.account.sync_progress_scan", Integer.valueOf(done),
			        Integer.valueOf(total), name);
		}
		else if ("upload".equals(stage)) {
			text = TextUtils.format("ProductSettingsAction.account.sync_progress_upload", Integer.valueOf(done),
			        Integer.valueOf(total), name);
		}
		else if ("commit".equals(stage)) {
			text = TextUtils.getText("ProductSettingsAction.account.sync_progress_commit");
		}
		else if ("download".equals(stage)) {
			text = TextUtils.format("ProductSettingsAction.account.sync_progress_download", Integer.valueOf(done),
			        Integer.valueOf(total), name);
		}
		else {
			text = TextUtils.getText("ProductSettingsAction.account.sync_progress_pull");
		}
		if (TwigmarkSyncActivity.isRunning()) {
			TwigmarkSyncActivity.progress(text);
		}
		else {
			TwigmarkSyncActivity.begin(text);
		}
		javax.swing.SwingUtilities.invokeLater(new Runnable() {
			public void run() {
				accountStatusLabel.setText(text);
			}
		});
	}

	private void rememberAccountLog(final String line) {
		final String stamped = new SimpleDateFormat("MM-dd HH:mm").format(new Date()) + "  " + line;
		accountLocalLog.add(0, stamped);
		while (accountLocalLog.size() > 40) {
			accountLocalLog.remove(accountLocalLog.size() - 1);
		}
		saveAccountLog();
		renderAccountLog();
	}

	private void renderAccountLog() {
		final StringBuilder sb = new StringBuilder();
		if (TwigmarkSyncActivity.isRunning()) {
			sb.append(TwigmarkSyncActivity.currentText());
			final List live = TwigmarkSyncActivity.recentLines();
			for (int i = 0; i < live.size(); i++) {
				final String line = String.valueOf(live.get(i));
				if (line.equals(TwigmarkSyncActivity.currentText())) {
					continue;
				}
				sb.append('\n').append(line);
			}
			if (!accountLocalLog.isEmpty() || !accountServerLog.isEmpty()) {
				sb.append("\n\n");
			}
		}
		if (accountLocalLog.isEmpty() && !TwigmarkSyncActivity.isRunning()) {
			sb.append(TextUtils.getText("ProductSettingsAction.account.sync_empty"));
		}
		else {
			for (int i = 0; i < accountLocalLog.size(); i++) {
				if (i > 0) {
					sb.append('\n');
				}
				sb.append(accountLocalLog.get(i));
			}
		}
		if (!accountServerLog.isEmpty()) {
			sb.append("\n\n").append(TextUtils.getText("ProductSettingsAction.account.sync_server")).append('\n');
			for (int i = 0; i < accountServerLog.size(); i++) {
				if (i > 0) {
					sb.append('\n');
				}
				sb.append(accountServerLog.get(i));
			}
		}
		accountLogArea.setText(sb.toString());
		accountLogArea.setCaretPosition(0);
	}

	private File accountLogFile() {
		return new File(MindMapDataRootResolver.getApplicationConfigDirectory(), "twigmark-sync.log");
	}

	private void loadAccountLog() {
		accountLocalLog.clear();
		final File file = accountLogFile();
		if (file.isFile()) {
			try {
				final BufferedReader reader = new BufferedReader(
				        new InputStreamReader(new FileInputStream(file), "UTF-8"));
				try {
					String line;
					while ((line = reader.readLine()) != null && accountLocalLog.size() < 40) {
						if (line.trim().length() > 0) {
							accountLocalLog.add(line);
						}
					}
				}
				finally {
					reader.close();
				}
			}
			catch (Exception ignore) {
			}
		}
		renderAccountLog();
	}

	private void saveAccountLog() {
		final File file = accountLogFile();
		try {
			final File parent = file.getParentFile();
			if (parent != null && !parent.exists()) {
				parent.mkdirs();
			}
			final OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(file), "UTF-8");
			try {
				for (int i = 0; i < accountLocalLog.size(); i++) {
					writer.write(String.valueOf(accountLocalLog.get(i)));
					writer.write('\n');
				}
			}
			finally {
				writer.close();
			}
		}
		catch (Exception ignore) {
		}
	}

	private void refreshAccountServerLog() {
		if (!TwigmarkAuthClient.isSignedIn()) {
			accountServerLog.clear();
			renderAccountLog();
			return;
		}
		new Thread(new Runnable() {
			public void run() {
				try {
					final List items = new TwigmarkAuthClient().fetchHistory(20);
					final List lines = new ArrayList();
					final SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm");
					for (int i = 0; i < items.size(); i++) {
						final TwigmarkAuthClient.HistoryItem item = (TwigmarkAuthClient.HistoryItem) items.get(i);
						final String when = item.createdAt <= 0 ? ""
						        : fmt.format(new Date(item.createdAt * 1000L));
						final String id = item.id == null ? "" : item.id.substring(0, Math.min(8, item.id.length()));
						lines.add(when + "  " + item.message + "  " + item.entryCount + "  " + id);
					}
					javax.swing.SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							accountServerLog.clear();
							accountServerLog.addAll(lines);
							renderAccountLog();
						}
					});
				}
				catch (Exception ignore) {
				}
			}
		}, "twigmark-sync-history").start();
	}

	private JPanel buildWorkingDirTab() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		addLabel(panel, c, 0, TextUtils.getText("ProductSettingsAction.working_dir"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(workingDirField, c);
		c.gridx = 2;
		c.weightx = 0;
		c.fill = GridBagConstraints.NONE;
		panel.add(browseButton(workingDirField, true, TextUtils.getText("ProductSettingsAction.working_dir")), c);

		addLabel(panel, c, 1, TextUtils.getText("ProductSettingsAction.config_dir_label"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(configDirField, c);
		c.gridx = 2;
		c.weightx = 0;
		c.fill = GridBagConstraints.NONE;
		panel.add(browseButton(configDirField, true, TextUtils.getText("ProductSettingsAction.config_dir_label")), c);

		c.gridx = 0;
		c.gridy = 2;
		c.gridwidth = 3;
		c.fill = GridBagConstraints.HORIZONTAL;
		final JLabel note = DocearUiTheme.mutedLabel(TextUtils.getText("ProductSettingsAction.working_dir_note"));
		panel.add(note, c);
		workingDirField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
			public void insertUpdate(javax.swing.event.DocumentEvent e) {
				suggestConfigIfBlank();
			}

			public void removeUpdate(javax.swing.event.DocumentEvent e) {
				suggestConfigIfBlank();
			}

			public void changedUpdate(javax.swing.event.DocumentEvent e) {
				suggestConfigIfBlank();
			}
		});
		return panel;
	}

	private JPanel buildMcpTab() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		mcpEnabled.setText(TextUtils.getText("ProductSettingsAction.mcp.enabled"));
		mcpReadOnly.setText(TextUtils.getText("ProductSettingsAction.mcp.readonly"));
		mcpAuthEnabled.setText(TextUtils.getText("ProductSettingsAction.mcp.auth_enabled"));
		mcpWebEnabled.setText(TextUtils.getText("ProductSettingsAction.mcp.web_enabled"));
		mcpCursorSync.setText(TextUtils.getText("ProductSettingsAction.mcp.cursor_sync"));
		mcpAuditEnabled.setText(TextUtils.getText("ProductSettingsAction.mcp.audit_enabled"));
		int row = 0;
		addCheck(panel, c, row++, mcpEnabled);
		addLabel(panel, c, row, TextUtils.getText("ProductSettingsAction.mcp.host"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(mcpHostField, c);
		row++;
		addLabel(panel, c, row, TextUtils.getText("ProductSettingsAction.mcp.port"));
		c.gridx = 1;
		panel.add(mcpPortSpinner, c);
		row++;
		addCheck(panel, c, row++, mcpReadOnly);
		addCheck(panel, c, row++, mcpAuthEnabled);
		addLabel(panel, c, row, TextUtils.getText("ProductSettingsAction.mcp.api_key"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(mcpApiKeyField, c);
		row++;
		addLabel(panel, c, row, TextUtils.getText("ProductSettingsAction.mcp.api_key_role"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		mcpAuthRoleCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
			public java.awt.Component getListCellRendererComponent(javax.swing.JList list, Object value, int index,
			        boolean isSelected, boolean cellHasFocus) {
				final java.awt.Component comp = super.getListCellRendererComponent(list, value, index, isSelected,
				        cellHasFocus);
				final String role = value == null ? "owner" : String.valueOf(value);
				setText(TextUtils.getText("ProductSettingsAction.mcp.role." + role));
				return comp;
			}
		});
		panel.add(mcpAuthRoleCombo, c);
		row++;
		c.gridx = 1;
		c.gridy = row;
		c.fill = GridBagConstraints.NONE;
		c.weightx = 0;
		final JPanel keyActions = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		keyActions.setOpaque(false);
		final JButton generateKey = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.mcp.generate_key"));
		final JButton bindPublic = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.mcp.bind_public"));
		generateKey.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				mcpApiKeyField.setText(generateMcpApiKey());
				mcpAuthEnabled.setSelected(true);
			}
		});
		bindPublic.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				mcpHostField.setText("0.0.0.0");
				mcpAuthEnabled.setSelected(true);
				if (passwordValue(mcpApiKeyField).length() == 0) {
					mcpApiKeyField.setText(generateMcpApiKey());
				}
			}
		});
		keyActions.add(generateKey);
		keyActions.add(bindPublic);
		panel.add(keyActions, c);
		row++;
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 2;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("ProductSettingsAction.mcp.auth_hint")), c);
		row++;
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 2;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("ProductSettingsAction.mcp.keys_file_hint")), c);
		row++;
		addCheck(panel, c, row++, mcpWebEnabled);
		addLabel(panel, c, row, TextUtils.getText("ProductSettingsAction.mcp.llm_base_url"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(mcpLlmBaseUrlField, c);
		row++;
		addLabel(panel, c, row, TextUtils.getText("ProductSettingsAction.mcp.llm_api_key"));
		c.gridx = 1;
		panel.add(mcpLlmApiKeyField, c);
		row++;
		addLabel(panel, c, row, TextUtils.getText("ProductSettingsAction.mcp.llm_model"));
		c.gridx = 1;
		panel.add(mcpLlmModelField, c);
		row++;
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 2;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(mcpWebUrlLabel, c);
		row++;
		addCheck(panel, c, row++, mcpCursorSync);
		addCheck(panel, c, row++, mcpAuditEnabled);

		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 2;
		c.fill = GridBagConstraints.HORIZONTAL;
		final JPanel statusCard = new JPanel(new BorderLayout(6, 4));
		DocearUiTheme.styleSurface(statusCard);
		statusCard.setBorder(BorderFactory.createCompoundBorder(DocearUiTheme.hairlineBorder(),
		        new EmptyBorder(8, 10, 8, 10)));
		mcpStatusBadge.setFont(DocearUiTheme.font(14f, java.awt.Font.BOLD));
		final JPanel statusText = new JPanel(new GridBagLayout());
		statusText.setOpaque(false);
		final GridBagConstraints sc = new GridBagConstraints();
		sc.gridx = 0;
		sc.gridy = 0;
		sc.anchor = GridBagConstraints.WEST;
		sc.insets = new Insets(0, 0, 2, 0);
		statusText.add(mcpStatusBadge, sc);
		sc.gridy = 1;
		statusText.add(mcpStatusLabel, sc);
		sc.gridy = 2;
		statusText.add(mcpAuditLabel, sc);
		statusCard.add(statusText, BorderLayout.CENTER);

		final JPanel statusActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
		statusActions.setOpaque(false);
		final JButton refreshStatus = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.mcp.refresh"));
		final JButton restart = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.mcp.restart"));
		final JButton openAudit = DocearUiTheme.primaryButton(TextUtils.getText("ProductSettingsAction.mcp.open_audit"));
		refreshStatus.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				refreshMcpStatus();
			}
		});
		restart.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				if (!validateMcpSettings()) {
					return;
				}
				applyMcpRuntimeProperties();
				final McpRuntimeFacade.Backend backend = McpRuntimeFacade.get();
				if (backend != null) {
					backend.restartServer();
				}
				refreshMcpStatus();
			}
		});
		openAudit.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				final McpRuntimeFacade.Backend backend = McpRuntimeFacade.get();
				if (backend != null) {
					backend.openStatusAuditDialog(Controller.getCurrentController().getViewController().getFrame());
				}
				else {
					JOptionPane.showMessageDialog(ProductSettingsDialog.this,
					        TextUtils.getText("ProductSettingsAction.mcp.unavailable"), getTitle(),
					        JOptionPane.INFORMATION_MESSAGE);
				}
			}
		});
		statusActions.add(refreshStatus);
		statusActions.add(restart);
		statusActions.add(openAudit);
		statusCard.add(statusActions, BorderLayout.SOUTH);
		panel.add(statusCard, c);
		return panel;
	}

	private JPanel buildGitTab() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		addLabel(panel, c, 0, TextUtils.getText("ProductSettingsAction.git.repo"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(gitRepoField, c);
		c.gridx = 2;
		c.weightx = 0;
		c.fill = GridBagConstraints.NONE;
		panel.add(browseButton(gitRepoField, true), c);
		c.gridx = 0;
		c.gridy = 1;
		c.gridwidth = 3;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("ProductSettingsAction.git.hint")), c);
		return panel;
	}

	private JPanel buildFinanceTab() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		addLabel(panel, c, 0, TextUtils.getText("ProductSettingsAction.finance.map"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(financeMapField, c);
		c.gridx = 2;
		c.weightx = 0;
		c.fill = GridBagConstraints.NONE;
		panel.add(browseButton(financeMapField, false), c);
		c.gridx = 0;
		c.gridy = 1;
		c.gridwidth = 3;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("ProductSettingsAction.finance.hint")), c);
		return panel;
	}

	private JPanel buildTimelineTab() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		timelineEnabled.setText(TextUtils.getText("ProductSettingsAction.timeline.enabled"));
		timelineAuto.setText(TextUtils.getText("ProductSettingsAction.timeline.auto"));
		timelinePrivate.setText(TextUtils.getText("ProductSettingsAction.timeline.private"));
		int row = 0;
		addCheck(panel, c, row++, timelineEnabled);
		addCheck(panel, c, row++, timelineAuto);
		addTimelineField(panel, c, row++, TextUtils.getText("ProductSettingsAction.timeline.url"), timelineUrlField);
		addTimelineField(panel, c, row++, TextUtils.getText("ProductSettingsAction.timeline.username"), timelineUserField);
		addTimelineField(panel, c, row++, TextUtils.getText("ProductSettingsAction.timeline.password"),
		        timelinePasswordField);
		addTimelineField(panel, c, row++, TextUtils.getText("ProductSettingsAction.timeline.machine"),
		        timelineMachineField);
		addTimelineField(panel, c, row++, TextUtils.getText("ProductSettingsAction.timeline.software"),
		        timelineSoftwareField);
		addTimelineField(panel, c, row++, TextUtils.getText("ProductSettingsAction.timeline.tag"), timelineTagField);
		addCheck(panel, c, row++, timelinePrivate);
		c.gridx = 0;
		c.gridy = row++;
		c.gridwidth = 2;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(timelineDeviceLabel, c);
		c.gridy = row++;
		final JLabel hint = DocearUiTheme.mutedLabel("<html><body style='width:420px'>"
		        + TextUtils.getText("ProductSettingsAction.timeline.hint") + "</body></html>");
		panel.add(hint, c);
		c.gridy = row++;
		c.fill = GridBagConstraints.NONE;
		timelineSyncButton = DocearUiTheme.softButton(TextUtils.getText("ProductSettingsAction.timeline.sync_now"));
		timelineSyncButton.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				syncTimelineNow();
			}
		});
		panel.add(timelineSyncButton, c);
		c.gridy = row;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(timelineStatus, c);
		timelineSoftwareField.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
			public void insertUpdate(javax.swing.event.DocumentEvent e) {
				refreshTimelineDeviceLabel();
			}

			public void removeUpdate(javax.swing.event.DocumentEvent e) {
				refreshTimelineDeviceLabel();
			}

			public void changedUpdate(javax.swing.event.DocumentEvent e) {
				refreshTimelineDeviceLabel();
			}
		});
		final JScrollPane scroll = new JScrollPane(panel);
		scroll.setBorder(BorderFactory.createEmptyBorder());
		scroll.setOpaque(false);
		scroll.getViewport().setOpaque(false);
		scroll.setPreferredSize(new Dimension(560, 420));
		final JPanel wrap = new JPanel(new BorderLayout());
		wrap.setOpaque(false);
		wrap.add(scroll, BorderLayout.CENTER);
		return wrap;
	}

	private static void addTimelineField(final JPanel panel, final GridBagConstraints c, final int row,
	        final String label, final java.awt.Component field) {
		addLabel(panel, c, row, label);
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(field, c);
	}

	private void loadTimelineForm() {
		final TimelineSyncSettings settings = TimelineSyncSettings.load();
		timelineEnabled.setSelected(settings.enabled);
		timelineAuto.setSelected(settings.auto);
		timelineUrlField.setText(settings.url);
		timelineUserField.setText(settings.username);
		timelinePasswordField.setText(settings.password);
		timelineMachineField.setText(settings.machineName);
		timelineSoftwareField.setText(settings.softwareName);
		timelineTagField.setText(settings.tag);
		timelinePrivate.setSelected(settings.markPrivate);
		refreshTimelineDeviceLabel();
		timelineStatus.setText(" ");
	}

	private TimelineSyncSettings readTimelineForm() {
		final TimelineSyncSettings settings = TimelineSyncSettings.editable();
		settings.enabled = timelineEnabled.isSelected();
		settings.auto = timelineAuto.isSelected();
		settings.url = timelineUrlField.getText() == null ? "" : timelineUrlField.getText().trim();
		settings.username = timelineUserField.getText() == null ? "" : timelineUserField.getText().trim();
		settings.password = passwordValue(timelinePasswordField);
		settings.machineName = timelineMachineField.getText() == null ? "" : timelineMachineField.getText().trim();
		settings.softwareName = timelineSoftwareField.getText() == null ? "" : timelineSoftwareField.getText().trim();
		settings.tag = timelineTagField.getText() == null ? "" : timelineTagField.getText().trim();
		settings.markPrivate = timelinePrivate.isSelected();
		return settings;
	}

	private boolean timelineLoginReady() {
		final String url = timelineUrlField.getText() == null ? "" : timelineUrlField.getText().trim();
		final String username = timelineUserField.getText() == null ? "" : timelineUserField.getText().trim();
		return (url.startsWith("http://") || url.startsWith("https://")) && username.length() > 0
		        && passwordValue(timelinePasswordField).length() > 0;
	}

	private void saveTimelineForm() {
		readTimelineForm().save();
		final TimelineSyncSettings settings = TimelineSyncSettings.load();
		if (settings.enabled && settings.auto) {
			TimelineSyncService.schedule();
		}
	}

	private void refreshTimelineDeviceLabel() {
		String software = timelineSoftwareField.getText() == null ? "" : timelineSoftwareField.getText().trim();
		if (software.length() == 0) {
			software = TimelineSyncSettings.DEFAULT_SOFTWARE;
		}
		timelineDeviceLabel.setText(TextUtils.format("ProductSettingsAction.timeline.device_preview", software));
	}

	private void syncTimelineNow() {
		if (!timelineEnabled.isSelected()) {
			timelineStatus.setText(TextUtils.getText("ProductSettingsAction.timeline.disabled"));
			return;
		}
		if (!timelineLoginReady()) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.timeline.need_login"),
			        getTitle(), JOptionPane.WARNING_MESSAGE);
			return;
		}
		readTimelineForm().save();
		if (timelineSyncButton != null) {
			timelineSyncButton.setEnabled(false);
		}
		timelineStatus.setText(TextUtils.getText("ProductSettingsAction.timeline.working"));
		TimelineSyncService.syncNowAsync(new TimelineSyncService.Listener() {
			public void finished(final TimelineSyncService.Result result) {
				if (!isDisplayable()) {
					return;
				}
				if (timelineSyncButton != null) {
					timelineSyncButton.setEnabled(true);
				}
				if (!result.ok) {
					timelineStatus.setText(TextUtils.format("ProductSettingsAction.timeline.failed",
					        timelineErrorText(result.error)));
				}
				else if (result.total == 0) {
					timelineStatus.setText(TextUtils.getText("ProductSettingsAction.timeline.none"));
				}
				else {
					timelineStatus.setText(TextUtils.format("ProductSettingsAction.timeline.result",
					        Integer.valueOf(result.uploaded), Integer.valueOf(result.skipped),
					        Integer.valueOf(result.total)));
				}
			}
		});
	}

	private static String timelineErrorText(final String error) {
		if ("bad-credentials".equals(error)) {
			return TextUtils.getText("ProductSettingsAction.timeline.bad_credentials");
		}
		if ("missing-login".equals(error) || "disabled".equals(error)) {
			return TextUtils.getText("ProductSettingsAction.timeline.need_login");
		}
		if ("bad-url".equals(error)) {
			return TextUtils.getText("ProductSettingsAction.timeline.bad_url");
		}
		return error == null ? "" : error;
	}

	private JPanel buildQuickCaptureTab() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		addLabel(panel, c, 0, TextUtils.getText("ProductSettingsAction.quickcapture.dir"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(inboxDirField, c);
		c.gridx = 2;
		c.weightx = 0;
		c.fill = GridBagConstraints.NONE;
		panel.add(browseButton(inboxDirField, true), c);
		addLabel(panel, c, 1, TextUtils.getText("ProductSettingsAction.quickcapture.file"));
		c.gridx = 1;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(inboxFileField, c);
		c.gridx = 0;
		c.gridy = 2;
		c.gridwidth = 3;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("ProductSettingsAction.quickcapture.hint")), c);
		return panel;
	}

	private JPanel buildEagleTab() {
		final JPanel panel = formPanel();
		final GridBagConstraints c = baseConstraints();
		eagleLibrariesArea.setLineWrap(true);
		eagleLibrariesArea.setWrapStyleWord(true);
		eagleLibrariesArea.setFont(DocearUiTheme.font(12f));
		final JScrollPane libScroll = new JScrollPane(eagleLibrariesArea);
		libScroll.setPreferredSize(new Dimension(420, 100));

		c.gridx = 0;
		c.gridy = 0;
		c.gridwidth = 3;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("eagle.settings.libraries")), c);
		c.gridy = 1;
		c.weightx = 1;
		c.weighty = 1;
		c.fill = GridBagConstraints.BOTH;
		panel.add(libScroll, c);
		c.gridy = 2;
		c.weighty = 0;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("eagle.settings.primary")), c);
		c.gridy = 3;
		c.gridwidth = 2;
		panel.add(eaglePrimaryField, c);
		c.gridx = 2;
		c.gridwidth = 1;
		c.fill = GridBagConstraints.NONE;
		panel.add(browseButton(eaglePrimaryField, true), c);
		c.gridx = 0;
		c.gridy = 4;
		c.gridwidth = 3;
		eagleAutoImport.setText(TextUtils.getText("eagle.settings.auto_import"));
		eagleAutoImport.setOpaque(false);
		eagleAutoImport.setFont(DocearUiTheme.font(12f));
		panel.add(eagleAutoImport, c);
		c.gridy = 5;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("eagle.settings.hint")), c);
		c.gridy = 6;
		panel.add(eagleIndexLabel, c);
		c.gridy = 7;
		c.fill = GridBagConstraints.NONE;
		final JButton rebuild = DocearUiTheme.softButton(TextUtils.getText("eagle.settings.rebuild_now"));
		rebuild.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				applyEagleFieldsToConfig();
				EagleItemIndex.getInstance().rebuild(true, null);
				refreshEagleIndexLabel();
				JOptionPane.showMessageDialog(ProductSettingsDialog.this,
						TextUtils.format("eagle.settings.rebuilt",
								Integer.valueOf(EagleItemIndex.getInstance().size()),
								Integer.valueOf(EagleConfig.existingLibraryRoots().size())),
						TextUtils.getText("ProductSettingsAction.tab.eagle"), JOptionPane.INFORMATION_MESSAGE);
			}
		});
		panel.add(rebuild, c);
		return panel;
	}

	private void applyEagleFieldsToConfig() {
		EagleConfig.setLibraryPathsText(eagleLibrariesArea.getText());
		final String primary = eaglePrimaryField.getText() == null ? "" : eaglePrimaryField.getText().trim();
		EagleConfig.setPrimaryLibrary(primary.length() == 0 ? null : new File(primary));
		EagleConfig.setAutoImportEnabled(eagleAutoImport.isSelected());
	}

	private void refreshEagleIndexLabel() {
		eagleIndexLabel.setText(TextUtils.format("eagle.settings.index_status",
				Integer.valueOf(EagleItemIndex.getInstance().size()),
				Integer.valueOf(EagleConfig.existingLibraryRoots().size())));
	}

	private void loadValues() {
		workingDirField.setText(MindMapDataRootResolver.getWorkingDirectory().getAbsolutePath());
		configDirField.setText(MindMapDataRootResolver.getApplicationConfigDirectory().getAbsolutePath());
		eagleLibrariesArea.setText(EagleConfig.getLibraryPathsText());
		final File primary = EagleConfig.getPrimaryLibrary();
		eaglePrimaryField.setText(primary == null ? "" : primary.getAbsolutePath());
		eagleAutoImport.setSelected(EagleConfig.isAutoImportEnabled());
		refreshEagleIndexLabel();
		final ResourceController rc = ResourceController.getResourceController();
		final String tagline = rc.getProperty(PROP_WINDOW_TAGLINE, null);
		windowTaglineField.setText(tagline == null ? DEFAULT_WINDOW_TAGLINE : tagline);
		mcpEnabled.setSelected(isTrue(rc.getProperty("mcp.enabled", "true")));
		mcpHostField.setText(rc.getProperty("mcp.host", "127.0.0.1"));
		try {
			mcpPortSpinner.setValue(Integer.valueOf(Integer.parseInt(rc.getProperty("mcp.port", "7720"))));
		}
		catch (NumberFormatException e) {
			mcpPortSpinner.setValue(Integer.valueOf(7720));
		}
		mcpReadOnly.setSelected(isTrue(rc.getProperty("mcp.readonly", "false")));
		mcpAuthEnabled.setSelected(isTrue(rc.getProperty("mcp.auth.enabled", "false")));
		mcpApiKeyField.setText(rc.getProperty("mcp.auth.apiKey", ""));
		mcpAuthRoleCombo.setSelectedItem(normalizeMcpRole(rc.getProperty("mcp.auth.role", "owner")));
		mcpWebEnabled.setSelected(isTrue(rc.getProperty("mcp.web.enabled", "true")));
		mcpLlmBaseUrlField.setText(rc.getProperty("mcp.web.llm.baseUrl", "https://openrouter.ai/api/v1"));
		mcpLlmApiKeyField.setText(rc.getProperty("mcp.web.llm.apiKey", ""));
		mcpLlmModelField.setText(rc.getProperty("mcp.web.llm.model", "openai/gpt-4o-mini"));
		mcpCursorSync.setSelected(isTrue(rc.getProperty("mcp.cursorPlugin.sync.enabled", "true")));
		mcpAuditEnabled.setSelected(isTrue(rc.getProperty("mcp.audit.enabled", "true")));
		refreshMcpStatus();
		gitRepoField.setText(GitConfig.getConfiguredRepositoryPathRaw());
		financeMapField.setText(rc.getProperty(FinanceLedgerService.PROP_MAP_PATH, FinanceLedgerService.DEFAULT_FILENAME));
		inboxDirField.setText(rc.getProperty(PROP_INBOX_DIRECTORY, ""));
		inboxFileField.setText(rc.getProperty(PROP_INBOX_FILENAME, "\u6536\u4ef6\u7bb1.mm"));
		accountApiBaseField.setText(rc.getProperty(TwigmarkAuthClient.PROP_API_BASE, TwigmarkAuthClient.DEFAULT_API_BASE));
		accountUserField.setText(TwigmarkAuthClient.currentUsername());
		accountEditingLogin = !TwigmarkAuthClient.isSignedIn();
		refreshAccountChrome();
		loadTimelineForm();
		todoistTokenField.setText(TodoistConfig.getApiToken());
		todoistProjectField.setText(TodoistConfig.getProjectName());
		todoistProjectIdField.setText(TodoistConfig.getProjectId());
		todoistImportField.setText(TodoistConfig.getImportTargetFile().getAbsolutePath());
		todoistAuto.setSelected(TodoistConfig.isAutoSyncEnabled());
		todoistInterval.setValue(Integer.valueOf(TodoistConfig.getAutoSyncIntervalMinutes()));
		final String encryptPassword = EncryptionConfig.getPassword();
		encryptPasswordField.setText(encryptPassword);
		encryptConfirmField.setText(encryptPassword);
	}

	private void suggestConfigIfBlank() {
		final String config = configDirField.getText() == null ? "" : configDirField.getText().trim();
		if (config.length() > 0) {
			return;
		}
		final String path = workingDirField.getText() == null ? "" : workingDirField.getText().trim();
		if (path.length() == 0 || !MindMapDataRootResolver.isUsableWorkingDirectoryPath(path)) {
			return;
		}
		configDirField.setText(MindMapDataRootResolver.suggestedConfigDirectory(new File(path)).getAbsolutePath());
	}

	private boolean applyChanges(final boolean firstRun) {
		final String encryptPassword = passwordValue(encryptPasswordField);
		final String encryptConfirm = passwordValue(encryptConfirmField);
		if (!encryptPassword.equals(encryptConfirm)) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("encryption.settings.mismatch"), getTitle(),
			        JOptionPane.ERROR_MESSAGE);
			return false;
		}
		final String working = workingDirField.getText() == null ? "" : workingDirField.getText().trim();
		if (working.length() == 0) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.working_dir_required"),
			        getTitle(), JOptionPane.WARNING_MESSAGE);
			return false;
		}
		if (timelineEnabled.isSelected() && !timelineLoginReady()) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.timeline.need_login"),
			        getTitle(), JOptionPane.WARNING_MESSAGE);
			return false;
		}
		if (!MindMapDataRootResolver.isUsableWorkingDirectoryPath(working)) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.working_dir_invalid_os"),
			        getTitle(), JOptionPane.WARNING_MESSAGE);
			return false;
		}
		String config = configDirField.getText() == null ? "" : configDirField.getText().trim();
		if (config.length() == 0) {
			config = MindMapDataRootResolver.suggestedConfigDirectory(new File(working)).getAbsolutePath();
		}
		if (!MindMapDataRootResolver.isUsableWorkingDirectoryPath(config)) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.config_dir_invalid_os"),
			        getTitle(), JOptionPane.WARNING_MESSAGE);
			return false;
		}
		final File workingDir = new File(working);
		final File configDir = MindMapDataRootResolver.normalizeChosenConfigDirectory(new File(config));
		final File previousWorking = MindMapDataRootResolver.getWorkingDirectory();
		final File previousConfig = MindMapDataRootResolver.getApplicationConfigDirectory();
		final boolean workingChanged = !samePath(previousWorking, workingDir);
		final boolean configChanged = !samePath(previousConfig, configDir);
		try {
			MindMapDataRootResolver.setWorkingDirectory(workingDir);
			MindMapDataRootResolver.setConfigDirectory(configDir);
			if (MindMapDataRootResolver.isEffectivelyEmptyWorkingDirectory(workingDir)) {
				org.docear.plugin.core.workspace.WorkingDirectoryDefaults.seedInto(workingDir);
			}
		}
		catch (Exception e) {
			JOptionPane.showMessageDialog(this, e.getMessage(), getTitle(), JOptionPane.ERROR_MESSAGE);
			return false;
		}

		if (!validateMcpSettings()) {
			return false;
		}
		applyMcpRuntimeProperties();
		final McpRuntimeFacade.Backend backend = McpRuntimeFacade.get();
		if (backend != null) {
			backend.restartServer();
		}

		GitConfig.setRepositoryPath(gitRepoField.getText());

		final ResourceController rc = ResourceController.getResourceController();
		final String tagline = windowTaglineField.getText() == null ? "" : windowTaglineField.getText().trim();
		rc.setProperty(PROP_WINDOW_TAGLINE, tagline);
		rc.setProperty(FinanceLedgerService.PROP_MAP_PATH,
		        financeMapField.getText() == null ? "" : financeMapField.getText().trim());
		rc.setProperty(PROP_INBOX_DIRECTORY, inboxDirField.getText() == null ? "" : inboxDirField.getText().trim());
		rc.setProperty(PROP_INBOX_FILENAME,
		        inboxFileField.getText() == null || inboxFileField.getText().trim().length() == 0
		                ? "\u6536\u4ef6\u7bb1.mm" : inboxFileField.getText().trim());
		TwigmarkAuthClient.persistApiBase(accountApiBaseField.getText());
		saveTimelineForm();

		applyEagleFieldsToConfig();
		try {
			if (!EagleConfig.existingLibraryRoots().isEmpty()) {
				EagleItemIndex.getInstance().rebuild(false, null);
			}
		}
		catch (Exception e) {
			JOptionPane.showMessageDialog(this, e.getMessage(), getTitle(), JOptionPane.WARNING_MESSAGE);
		}

		MindMapDataRootResolver.markSetupCompleted();
		EncryptionConfig.setPassword(encryptPassword);
		TodoistSettingsAction.save(passwordValue(todoistTokenField), todoistProjectField.getText(),
		        todoistProjectIdField.getText(), todoistImportField.getText(), todoistAuto.isSelected(),
		        ((Integer) todoistInterval.getValue()).intValue(), this);

		if ((workingChanged || configChanged) && !firstRun) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.restart_hint"), getTitle(),
			        JOptionPane.INFORMATION_MESSAGE);
		}
		ResourceController.getResourceController().saveProperties();
		return true;
	}

	private static boolean samePath(final File a, final File b) {
		return MindMapFileIdentity.isSameFile(a, b);
	}

	private JButton browseButton(final JTextField field, final boolean directoriesOnly) {
		return browseButton(field, directoriesOnly, TextUtils.getText("ProductSettingsAction.working_dir"));
	}

	private JButton browseButton(final JTextField field, final boolean directoriesOnly, final String title) {
		final JButton button = DocearUiTheme.softButton(TextUtils.getText("browse"));
		button.addActionListener(new ActionListener() {
			public void actionPerformed(ActionEvent e) {
				File start = null;
				final String current = field.getText();
				if (current != null && current.trim().length() > 0) {
					final File candidate = new File(current.trim());
					if (directoriesOnly && !MindMapDataRootResolver.isUsableWorkingDirectoryPath(current.trim())) {
						start = null;
					}
					else {
						start = candidate;
					}
				}
				if (start == null) {
					try {
						start = MindMapDataRootResolver.getWorkingDirectory();
					}
					catch (Exception ignored) {
						start = new File(System.getProperty("user.home", "."));
					}
				}
				final String dialogTitle = title != null ? title : TextUtils.getText("browse");
				final File selected = org.freeplane.core.util.DirectoryPicker.choose(ProductSettingsDialog.this,
				        dialogTitle, start, directoriesOnly);
				if (selected != null) {
					field.setText(selected.getAbsolutePath());
				}
			}
		});
		return button;
	}

	private static JPanel formPanel() {
		final JPanel panel = new JPanel(new GridBagLayout());
		DocearUiTheme.styleSurface(panel);
		panel.setBorder(BorderFactory.createCompoundBorder(DocearUiTheme.hairlineBorder(),
		        new EmptyBorder(12, 12, 12, 12)));
		return panel;
	}

	private static GridBagConstraints baseConstraints() {
		final GridBagConstraints c = new GridBagConstraints();
		c.gridx = 0;
		c.gridy = 0;
		c.anchor = GridBagConstraints.WEST;
		c.insets = new Insets(4, 4, 4, 4);
		return c;
	}

	private static void addLabel(final JPanel panel, final GridBagConstraints c, final int row, final String text) {
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 1;
		c.weightx = 0;
		c.fill = GridBagConstraints.NONE;
		final JLabel label = new JLabel(text);
		label.setFont(DocearUiTheme.font(12f));
		label.setForeground(DocearUiTheme.TEXT);
		panel.add(label, c);
	}

	private static void addCheck(final JPanel panel, final GridBagConstraints c, final int row, final JCheckBox box) {
		c.gridx = 0;
		c.gridy = row;
		c.gridwidth = 2;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		box.setOpaque(false);
		box.setFont(DocearUiTheme.font(12f));
		box.setForeground(DocearUiTheme.TEXT);
		panel.add(box, c);
	}

	private void applyMcpRuntimeProperties() {
		final ResourceController rc = ResourceController.getResourceController();
		rc.setProperty("mcp.enabled", mcpEnabled.isSelected() ? "true" : "false");
		final String host = mcpHostField.getText() == null || mcpHostField.getText().trim().length() == 0
		        ? "127.0.0.1" : mcpHostField.getText().trim();
		rc.setProperty("mcp.host", host);
		rc.setProperty("mcp.port", String.valueOf(((Number) mcpPortSpinner.getValue()).intValue()));
		rc.setProperty("mcp.readonly", mcpReadOnly.isSelected() ? "true" : "false");
		rc.setProperty("mcp.auth.enabled", mcpAuthEnabled.isSelected() ? "true" : "false");
		rc.setProperty("mcp.auth.apiKey", passwordValue(mcpApiKeyField));
		rc.setProperty("mcp.auth.role", normalizeMcpRole(String.valueOf(mcpAuthRoleCombo.getSelectedItem())));
		rc.setProperty("mcp.web.enabled", mcpWebEnabled.isSelected() ? "true" : "false");
		final String baseUrl = mcpLlmBaseUrlField.getText() == null || mcpLlmBaseUrlField.getText().trim().length() == 0
		        ? "https://openrouter.ai/api/v1" : mcpLlmBaseUrlField.getText().trim();
		rc.setProperty("mcp.web.llm.baseUrl", baseUrl);
		rc.setProperty("mcp.web.llm.apiKey", passwordValue(mcpLlmApiKeyField));
		final String model = mcpLlmModelField.getText() == null || mcpLlmModelField.getText().trim().length() == 0
		        ? "openai/gpt-4o-mini" : mcpLlmModelField.getText().trim();
		rc.setProperty("mcp.web.llm.model", model);
		rc.setProperty("mcp.cursorPlugin.sync.enabled", mcpCursorSync.isSelected() ? "true" : "false");
		rc.setProperty("mcp.audit.enabled", mcpAuditEnabled.isSelected() ? "true" : "false");
		final McpRuntimeFacade.Backend llmBackend = McpRuntimeFacade.get();
		if (llmBackend != null) {
			llmBackend.syncLlmFromProductSettings(baseUrl, passwordValue(mcpLlmApiKeyField), model);
		}
	}

	private boolean validateMcpSettings() {
		final String host = mcpHostField.getText() == null || mcpHostField.getText().trim().length() == 0
		        ? "127.0.0.1" : mcpHostField.getText().trim();
		final boolean publicBind = isPublicMcpHost(host);
		final String apiKey = passwordValue(mcpApiKeyField);
		if ((publicBind || mcpAuthEnabled.isSelected()) && apiKey.length() == 0) {
			JOptionPane.showMessageDialog(this, TextUtils.getText("ProductSettingsAction.mcp.api_key_required"),
			        getTitle(), JOptionPane.WARNING_MESSAGE);
			return false;
		}
		if (publicBind && !mcpAuthEnabled.isSelected()) {
			mcpAuthEnabled.setSelected(true);
		}
		return true;
	}

	private void refreshMcpStatus() {
		final ResourceController rc = ResourceController.getResourceController();
		final String host = mcpHostField.getText() == null || mcpHostField.getText().trim().length() == 0
		        ? rc.getProperty("mcp.host", "127.0.0.1") : mcpHostField.getText().trim();
		final String port = String.valueOf(((Number) mcpPortSpinner.getValue()).intValue());
		mcpStatusLabel.setText(TextUtils.format("ProductSettingsAction.mcp.status", host, port));
		mcpWebUrlLabel.setText(TextUtils.format("ProductSettingsAction.mcp.web_url",
		        isPublicMcpHost(host) ? "127.0.0.1" : host, port)
		        + "  |  "
		        + TextUtils.getText("ProductSettingsAction.mcp.webchat_db_hint"));

		final McpRuntimeFacade.Backend backend = McpRuntimeFacade.get();
		if (backend == null) {
			mcpStatusBadge.setText(TextUtils.getText("ProductSettingsAction.mcp.state.unavailable"));
			mcpStatusBadge.setForeground(DocearUiTheme.TEXT_MUTED);
			mcpAuditLabel.setText(TextUtils.getText("ProductSettingsAction.mcp.unavailable"));
			return;
		}
		final boolean running = backend.isServerRunning();
		final boolean healthy = backend.probeHealth();
		if (!mcpEnabled.isSelected()) {
			mcpStatusBadge.setText(TextUtils.getText("ProductSettingsAction.mcp.state.disabled"));
			mcpStatusBadge.setForeground(DocearUiTheme.TEXT_MUTED);
		}
		else if (running && healthy) {
			mcpStatusBadge.setText(TextUtils.getText("ProductSettingsAction.mcp.state.running"));
			mcpStatusBadge.setForeground(DocearUiTheme.SUCCESS);
		}
		else if (running) {
			mcpStatusBadge.setText(TextUtils.getText("ProductSettingsAction.mcp.state.listening"));
			mcpStatusBadge.setForeground(DocearUiTheme.WARNING);
		}
		else {
			mcpStatusBadge.setText(TextUtils.getText("ProductSettingsAction.mcp.state.stopped"));
			mcpStatusBadge.setForeground(DocearUiTheme.DANGER);
		}
		final String err = backend.getLastError();
		if (err != null && err.length() > 0) {
			mcpStatusLabel.setText(mcpStatusLabel.getText() + "  |  " + err);
		}
		mcpAuditLabel.setText(TextUtils.format("ProductSettingsAction.mcp.audit_status",
		        backend.isAuditEnabled() ? TextUtils.getText("ProductSettingsAction.mcp.audit_on")
		                : TextUtils.getText("ProductSettingsAction.mcp.audit_off"),
		        Integer.valueOf(backend.getAuditEventCount()), Integer.valueOf(backend.getAuditPendingCount()),
		        backend.getAuditDbPath()));
	}

	private static String passwordValue(final JPasswordField field) {
		if (field == null) {
			return "";
		}
		final char[] chars = field.getPassword();
		if (chars == null || chars.length == 0) {
			return "";
		}
		return new String(chars).trim();
	}

	private static String normalizeMcpRole(final String raw) {
		if (raw == null) {
			return "owner";
		}
		final String value = raw.trim().toLowerCase();
		if ("read".equals(value) || "readonly".equals(value) || "viewer".equals(value)) {
			return "read";
		}
		if ("write".equals(value) || "editor".equals(value)) {
			return "write";
		}
		return "owner";
	}

	private static boolean isPublicMcpHost(final String host) {
		if (host == null || host.length() == 0) {
			return false;
		}
		final String h = host.trim().toLowerCase();
		return !("127.0.0.1".equals(h) || "localhost".equals(h) || "::1".equals(h));
	}

	private static String generateMcpApiKey() {
		final SecureRandom random = new SecureRandom();
		final byte[] bytes = new byte[24];
		random.nextBytes(bytes);
		final StringBuilder sb = new StringBuilder("tm_");
		for (int i = 0; i < bytes.length; i++) {
			final int v = bytes[i] & 0xff;
			if (v < 16) {
				sb.append('0');
			}
			sb.append(Integer.toHexString(v));
		}
		return sb.toString();
	}

	private static boolean isTrue(final String value) {
		return value != null && ("true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value));
	}
}
