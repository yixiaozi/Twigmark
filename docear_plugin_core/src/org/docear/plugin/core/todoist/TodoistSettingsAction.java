package org.docear.plugin.core.todoist;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.io.File;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;

import org.freeplane.core.ui.AFreeplaneAction;
import org.freeplane.core.ui.theme.DocearUiTheme;
import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.TextUtils;
import org.freeplane.features.mode.Controller;

public class TodoistSettingsAction extends AFreeplaneAction {
	private static final long serialVersionUID = 1L;
	public static final String KEY = "TodoistSettingsAction";

	public TodoistSettingsAction() {
		super(KEY);
	}

	public void actionPerformed(ActionEvent e) {
		showSettingsDialog();
	}

	static void showSettingsDialog() {
		final Component owner = Controller.getCurrentController().getViewController().getFrame();
		final JTextField projectField = new JTextField(TodoistConfig.getProjectName(), 32);
		final JTextField projectIdField = new JTextField(TodoistConfig.getProjectId(), 32);
		final JTextField importTargetField = new JTextField(TodoistConfig.getImportTargetFile().getAbsolutePath(), 32);
		final JPasswordField tokenField = new JPasswordField(TodoistConfig.getApiToken(), 32);
		styleField(projectField);
		styleField(projectIdField);
		styleField(importTargetField);
		styleField(tokenField);

		final JCheckBox autoSyncCheck = new JCheckBox(TextUtils.getText("todoist.settings.auto_sync"),
				TodoistConfig.isAutoSyncEnabled());
		autoSyncCheck.setFont(DocearUiTheme.font(12f));
		autoSyncCheck.setForeground(DocearUiTheme.TEXT);
		autoSyncCheck.setOpaque(false);

		final JSpinner intervalSpinner = new JSpinner(new SpinnerNumberModel(
				TodoistConfig.getAutoSyncIntervalMinutes(), 1, 120, 1));

		final JPanel panel = new JPanel(new GridBagLayout());
		DocearUiTheme.styleSurface(panel);
		panel.setBorder(new EmptyBorder(8, 8, 4, 8));
		GridBagConstraints c = new GridBagConstraints();
		c.gridx = 0;
		c.gridy = 0;
		c.anchor = GridBagConstraints.WEST;
		c.insets = new Insets(4, 4, 4, 4);
		panel.add(fieldLabel(TextUtils.getText("todoist.settings.token")), c);
		c.gridx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		c.weightx = 1.0;
		panel.add(tokenField, c);
		c.gridx = 0;
		c.gridy = 1;
		c.fill = GridBagConstraints.NONE;
		c.weightx = 0;
		panel.add(fieldLabel(TextUtils.getText("todoist.settings.project")), c);
		c.gridx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		c.weightx = 1.0;
		panel.add(projectField, c);
		c.gridx = 0;
		c.gridy = 2;
		c.fill = GridBagConstraints.NONE;
		c.weightx = 0;
		panel.add(fieldLabel(TextUtils.getText("todoist.settings.project_id")), c);
		c.gridx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		c.weightx = 1.0;
		panel.add(projectIdField, c);
		c.gridx = 0;
		c.gridy = 3;
		c.fill = GridBagConstraints.NONE;
		c.weightx = 0;
		panel.add(fieldLabel(TextUtils.getText("todoist.settings.import_target")), c);
		c.gridx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		c.weightx = 1.0;
		panel.add(importTargetRow(importTargetField, owner), c);
		c.gridx = 0;
		c.gridy = 4;
		c.gridwidth = 2;
		c.fill = GridBagConstraints.HORIZONTAL;
		panel.add(autoSyncCheck, c);
		c.gridx = 0;
		c.gridy = 5;
		c.gridwidth = 1;
		c.fill = GridBagConstraints.NONE;
		c.weightx = 0;
		panel.add(fieldLabel(TextUtils.getText("todoist.settings.auto_sync_interval")), c);
		c.gridx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		c.weightx = 1.0;
		panel.add(intervalSpinner, c);
		c.gridx = 0;
		c.gridy = 6;
		c.gridwidth = 2;
		panel.add(DocearUiTheme.mutedLabel(TextUtils.getText("todoist.settings.hint")), c);

		int option = JOptionPane.showConfirmDialog(owner, panel, TextUtils.getText("todoist.settings.title"),
				JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
		if (option != JOptionPane.OK_OPTION) {
			return;
		}
		save(new String(tokenField.getPassword()), projectField.getText(), projectIdField.getText(),
		        importTargetField.getText(), autoSyncCheck.isSelected(),
		        ((Integer) intervalSpinner.getValue()).intValue(), owner);
	}

	public static void save(final String token, final String projectNameRaw, final String projectIdRaw,
	        final String importTargetRaw, final boolean auto, final int minutes, final Component owner) {
		final String previousName = TodoistConfig.getProjectName();
		final String previousId = TodoistConfig.getProjectId();
		TodoistConfig.setApiToken(token == null ? "" : token);
		final String projectName = projectNameRaw == null ? "" : projectNameRaw.trim();
		TodoistConfig.setProjectName(projectName);
		final String projectId = projectIdRaw == null ? "" : projectIdRaw.trim();
		final boolean nameChanged = !previousName.equals(TodoistConfig.getProjectName());
		if (projectId.length() == 0) {
			TodoistConfig.clearStoredProjectId();
		}
		else if (!(nameChanged && projectId.equals(previousId))) {
			TodoistConfig.setProjectId(projectId, TodoistConfig.getProjectName());
		}
		TodoistConfig.setImportTargetFile(normalizeImportPath(importTargetRaw));
		TodoistConfig.setAutoSyncEnabled(auto);
		TodoistConfig.setAutoSyncIntervalMinutes(minutes);
		final String savedToken = TodoistConfig.getApiToken();
		if (savedToken.length() > 0) {
			try {
				new TodoistApiClient(savedToken).checkToken();
			}
			catch (Exception ex) {
				LogUtils.warn("Todoist token check failed", ex);
				JOptionPane.showMessageDialog(owner, ex.getMessage(), TextUtils.getText("todoist.settings.title"),
				        JOptionPane.WARNING_MESSAGE);
			}
		}
		TodoistAutoSyncService.getInstance().restartPeriodicTimer();
		if (TodoistConfig.isAutoSyncEnabled()) {
			TodoistAutoSyncService.getInstance().requestImmediateFullSync();
		}
	}

	public static File chooseImportTarget(final Component owner, final String currentPath) {
		return chooseMindMapFile(owner, currentPath);
	}

	private static JPanel importTargetRow(final JTextField field, final Component owner) {
		final JPanel row = new JPanel(new BorderLayout(6, 0));
		DocearUiTheme.styleSurface(row);
		row.add(field, BorderLayout.CENTER);
		final JButton browse = DocearUiTheme.softButton(TextUtils.getText("browse"));
		browse.addActionListener(new ActionListener() {
			public void actionPerformed(final ActionEvent e) {
				final File selected = chooseMindMapFile(owner, field.getText());
				if (selected != null) {
					field.setText(selected.getAbsolutePath());
				}
			}
		});
		row.add(browse, BorderLayout.EAST);
		return row;
	}

	/** Open a chooser filtered to {@code .mm} mind maps. */
	private static File chooseMindMapFile(final Component owner, final String currentPath) {
		final JFileChooser chooser = new JFileChooser();
		chooser.setDialogTitle(TextUtils.getText("todoist.settings.import_target"));
		chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
		chooser.setAcceptAllFileFilterUsed(false);
		chooser.setFileFilter(new FileNameExtensionFilter("Mind map (*.mm)", "mm"));
		File start = null;
		if (currentPath != null && currentPath.trim().length() > 0) {
			start = new File(currentPath.trim());
		}
		if (start != null) {
			final File dir = start.isDirectory() ? start : start.getParentFile();
			if (dir != null && dir.isDirectory()) {
				chooser.setCurrentDirectory(dir);
			}
			if (start.isFile()) {
				chooser.setSelectedFile(start);
			}
		}
		if (chooser.showOpenDialog(owner) != JFileChooser.APPROVE_OPTION) {
			return null;
		}
		final File selected = chooser.getSelectedFile();
		return selected == null ? null : selected.getAbsoluteFile();
	}

	/** Prefer a clean absolute path so hand-typed / pasted paths do not get doubled. */
	private static String normalizeImportPath(final String raw) {
		if (raw == null) {
			return "";
		}
		final String trimmed = raw.trim();
		if (trimmed.length() == 0) {
			return "";
		}
		try {
			return new File(trimmed).getCanonicalFile().getAbsolutePath();
		}
		catch (Exception e) {
			return new File(trimmed).getAbsolutePath();
		}
	}

	private static JLabel fieldLabel(final String text) {
		final JLabel label = new JLabel(text);
		label.setFont(DocearUiTheme.font(12f));
		label.setForeground(DocearUiTheme.TEXT);
		return label;
	}

	private static void styleField(final JTextField field) {
		field.setFont(DocearUiTheme.font(13f));
		field.setForeground(DocearUiTheme.TEXT);
		field.setBackground(DocearUiTheme.SURFACE);
		field.setCaretColor(DocearUiTheme.ACCENT_DEEP);
		field.setSelectionColor(DocearUiTheme.SELECTION);
	}
}
