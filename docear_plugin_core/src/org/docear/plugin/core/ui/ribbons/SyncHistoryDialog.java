package org.docear.plugin.core.ui.ribbons;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;
import javax.swing.table.DefaultTableModel;

import org.docear.plugin.core.auth.TwigmarkAuthClient;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.features.help.FileTextCompareDialog;
import org.freeplane.features.help.MindMapCompareDialog;
import org.freeplane.features.help.SyncFileRestore;
import org.freeplane.view.swing.features.git.GitLibraryPublisher;

/** Lists sync commits, and the website files beside the Git commit from the same moment. */
final class SyncHistoryDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	private final JLabel summary = new JLabel("正在读取提交历史…");
	private final DefaultTableModel model = new DefaultTableModel(new Object[] { "版本", "时间", "标题" }, 0) {
		private static final long serialVersionUID = 1L;

		public boolean isCellEditable(final int row, final int column) {
			return false;
		}
	};
	private final JTable table = new JTable(model);
	private final JTextArea detail = new JTextArea();
	private final DefaultListModel files = new DefaultListModel();
	private final JList fileList = new JList(files);
	private final java.util.List rows = new java.util.ArrayList();
	private int loadSerial;

	private SyncHistoryDialog(final Frame owner) {
		super(owner, "同步历史", false);
		summary.setBorder(BorderFactory.createEmptyBorder(10, 12, 8, 12));
		table.setRowHeight(26);
		table.getColumnModel().getColumn(0).setPreferredWidth(64);
		table.getColumnModel().getColumn(0).setMaxWidth(80);
		table.getColumnModel().getColumn(1).setPreferredWidth(140);
		table.getColumnModel().getColumn(1).setMaxWidth(180);
		detail.setEditable(false);
		detail.setLineWrap(true);
		detail.setWrapStyleWord(true);
		detail.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
		fileList.setVisibleRowCount(8);
		final JButton compareButton = new JButton("和当前文件对比");
		compareButton.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				compareSelected();
			}
		});
		final JButton restoreButton = new JButton("恢复这一份");
		restoreButton.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				restoreSelected();
			}
		});
		fileList.addMouseListener(new java.awt.event.MouseAdapter() {
			public void mouseClicked(final java.awt.event.MouseEvent e) {
				if (e.getClickCount() == 2) {
					compareSelected();
				}
			}
		});
		table.getSelectionModel().addListSelectionListener(new ListSelectionListener() {
			public void valueChanged(final ListSelectionEvent e) {
				if (e.getValueIsAdjusting()) {
					return;
				}
				showSelected();
			}
		});
		final JPanel filePanel = new JPanel(new BorderLayout());
		final JLabel fileTitle = new JLabel("这一版的文件（网站同步和 Git 可能不一样）");
		fileTitle.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
		final JPanel fileButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
		fileButtons.add(compareButton);
		fileButtons.add(restoreButton);
		filePanel.add(fileTitle, BorderLayout.NORTH);
		filePanel.add(new JScrollPane(fileList), BorderLayout.CENTER);
		filePanel.add(fileButtons, BorderLayout.SOUTH);
		final JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(detail), filePanel);
		split.setResizeWeight(0.45);
		split.setPreferredSize(new Dimension(840, 340));
		getContentPane().add(summary, BorderLayout.NORTH);
		getContentPane().add(new JScrollPane(table), BorderLayout.CENTER);
		getContentPane().add(split, BorderLayout.SOUTH);
		setSize(860, 640);
		setMinimumSize(new Dimension(640, 420));
		setLocationRelativeTo(owner);
	}

	static void open(final Component parent, final int knownCount) {
		final Frame owner = parent == null ? null
		        : (Frame) SwingUtilities.getAncestorOfClass(Frame.class, parent);
		final SyncHistoryDialog dialog = new SyncHistoryDialog(owner);
		dialog.setVisible(true);
		dialog.load(knownCount);
	}

	private void load(final int knownCount) {
		new Thread(new Runnable() {
			public void run() {
				String error = null;
				List items = null;
				try {
					if (!TwigmarkAuthClient.isSignedIn()) {
						error = "还没有登录，看不到服务器上的提交";
					}
					else {
						items = new TwigmarkAuthClient().fetchHistory(100);
					}
				}
				catch (Exception ex) {
					error = ex.getMessage() == null ? "没有读到历史" : ex.getMessage();
				}
				final String failure = error;
				final List ready = items;
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						if (!isDisplayable()) {
							return;
						}
						show(failure, ready, knownCount);
					}
				});
			}
		}, "twigmark-sync-history").start();
	}

	private void show(final String error, final List items, final int knownCount) {
		model.setRowCount(0);
		rows.clear();
		if (error != null) {
			summary.setText(error);
			return;
		}
		if (items == null || items.isEmpty()) {
			summary.setText("服务器上还没有提交");
			return;
		}
		final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm");
		final int newest = knownCount > items.size() ? knownCount : items.size();
		for (int i = 0; i < items.size(); i++) {
			final TwigmarkAuthClient.HistoryItem item = (TwigmarkAuthClient.HistoryItem) items.get(i);
			final String version = "v" + (newest - i);
			rows.add(new Row(version, item));
			model.addRow(new Object[] { version, formatTime(format, item.createdAt), titleOf(item.message) });
		}
		summary.setText("最近 " + items.size() + " 次提交，最新在最上面。点一行看标题、说明和文件。");
		if (model.getRowCount() > 0) {
			table.setRowSelectionInterval(0, 0);
		}
	}

	private void showSelected() {
		final int row = table.getSelectedRow();
		files.clear();
		if (row < 0 || row >= rows.size()) {
			detail.setText("");
			return;
		}
		final Row selected = (Row) rows.get(row);
		final String message = displayMessage(selected.item.message);
		detail.setText(selected.version + "  " + titleOf(message) + "\n\n说明\n" + bodyOf(message)
		        + "\n\n正在读取这一版的文件…");
		detail.setCaretPosition(0);
		final int serial = ++loadSerial;
		new Thread(new Runnable() {
			public void run() {
				final String text = describe(selected);
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						if (serial != loadSerial || !isDisplayable()) {
							return;
						}
						detail.setText(text);
						detail.setCaretPosition(0);
						files.clear();
						for (int i = 0; i < selected.fileRows.size(); i++) {
							files.addElement(selected.fileRows.get(i));
						}
						if (!files.isEmpty()) {
							fileList.setSelectedIndex(0);
						}
					}
				});
			}
		}, "twigmark-sync-history-files").start();
	}

	private String describe(final Row row) {
		synchronized (row) {
			return describeLocked(row);
		}
	}

	private String describeLocked(final Row row) {
		row.fileRows.clear();
		final String message = displayMessage(row.item.message);
		final StringBuilder text = new StringBuilder();
		text.append(row.version).append("  ").append(titleOf(message));
		text.append("\n\n说明\n").append(bodyOf(message));
		text.append("\n\n网站同步");
		try {
			final TwigmarkAuthClient client = new TwigmarkAuthClient();
			if (row.item.parentId == null || row.item.parentId.length() == 0) {
				text.append("\n这是最早的一版，一共 ").append(row.item.entryCount).append(" 个文件。没有上一版，所以不算改动清单。");
			}
			else {
				final List newer = client.listTree(row.item.id);
				final List older = client.listTree(row.item.parentId);
				appendSyncDiff(text, row, newer, older);
			}
		}
		catch (Exception ex) {
			text.append("\n没有读到网站上的文件：").append(ex.getMessage() == null ? "" : ex.getMessage());
		}
		text.append("\n\nGit");
		final long seconds = row.item.createdAt < 100000000000L ? row.item.createdAt : row.item.createdAt / 1000L;
		final GitLibraryPublisher.RecordedCommit git = GitLibraryPublisher.findAround(
		        MindMapDataRootResolver.getWorkingDirectory(), seconds, titleOf(message));
		if (git == null) {
			text.append("\n没有找到时间或标题对得上的 Git 提交。Git 管的文件和网站同步可以不是同一批。");
		}
		else {
			final String shortHash = git.hash.length() > 8 ? git.hash.substring(0, 8) : git.hash;
			text.append("  ").append(shortHash);
			if (git.subject.length() > 0) {
				text.append("  ").append(git.subject);
			}
			if (git.body.length() > 0 && !git.body.equals(git.subject)) {
				text.append("\n").append(git.body);
			}
			text.append("\n文件");
			if (git.files.isEmpty()) {
				text.append("\n（这次 Git 没有列出文件）");
			}
			for (int i = 0; i < git.files.size() && i < 200; i++) {
				final String line = String.valueOf(git.files.get(i));
				final int tab = line.indexOf('\t');
				final String kind = tab < 0 ? "修改" : line.substring(0, tab);
				final String path = tab < 0 ? line : line.substring(tab + 1);
				text.append("\n").append(kind).append("  ").append(path);
				final String gitHash = "删除".equals(kind) ? git.hash + "^" : git.hash;
				row.fileRows.add(new ListedFile("Git", kind, path, "", gitHash));
			}
			if (git.files.size() > 200) {
				text.append("\n…还有 ").append(git.files.size() - 200).append(" 个");
			}
		}
		return text.toString();
	}

	private void appendSyncDiff(final StringBuilder text, final Row row, final List newer, final List older) {
		final Map previous = new HashMap();
		for (int i = 0; i < older.size(); i++) {
			final TwigmarkAuthClient.SyncPath path = (TwigmarkAuthClient.SyncPath) older.get(i);
			previous.put(path.path, path);
		}
		final StringBuilder lines = new StringBuilder();
		int shown = 0;
		int changed = 0;
		for (int i = 0; i < newer.size(); i++) {
			final TwigmarkAuthClient.SyncPath path = (TwigmarkAuthClient.SyncPath) newer.get(i);
			final TwigmarkAuthClient.SyncPath before = (TwigmarkAuthClient.SyncPath) previous.remove(path.path);
			final String kind;
			if (before == null) {
				kind = "新增";
			}
			else if (!path.blobHash.equals(before.blobHash)) {
				kind = "修改";
			}
			else {
				continue;
			}
			changed++;
			if (shown < 200) {
				lines.append("\n").append(kind).append("  ").append(path.path);
				row.fileRows.add(new ListedFile("同步", kind, path.path, path.blobHash, ""));
				shown++;
			}
		}
		final Object[] removed = previous.values().toArray();
		for (int i = 0; i < removed.length; i++) {
			final TwigmarkAuthClient.SyncPath path = (TwigmarkAuthClient.SyncPath) removed[i];
			changed++;
			if (shown < 200) {
				lines.append("\n删除  ").append(path.path);
				row.fileRows.add(new ListedFile("同步", "删除", path.path, path.blobHash, ""));
				shown++;
			}
		}
		if (changed == 0) {
			text.append("\n相对上一版，网站上的文件没有变化。");
		}
		else {
			text.append("（").append(changed).append(" 个文件）");
			text.append(lines);
			if (changed > shown) {
				text.append("\n…还有 ").append(changed - shown).append(" 个");
			}
		}
	}

	private void compareSelected() {
		final Object value = fileList.getSelectedValue();
		if (!(value instanceof ListedFile)) {
			detail.append("\n\n先在下面的列表里选一个文件。");
			return;
		}
		final ListedFile file = (ListedFile) value;
		final int row = table.getSelectedRow();
		final String version = row >= 0 && row < rows.size() ? ((Row) rows.get(row)).version : "当时";
		new Thread(new Runnable() {
			public void run() {
				try {
					final File root = MindMapDataRootResolver.getWorkingDirectory();
					final File current = new File(root, file.path.replace('/', File.separatorChar));
					final File past = File.createTempFile("twigmark-sync-", file.path.toLowerCase().endsWith(".mm") ? ".mm" : ".txt");
					past.deleteOnExit();
					if (file.blobHash.length() > 0) {
						new TwigmarkAuthClient().saveBlob(file.blobHash, past);
					}
					else if (!GitLibraryPublisher.exportFile(root, file.gitHash, file.path, past)) {
						throw new IllegalStateException("Git 里没有读到这个文件");
					}
					final String leftLabel = version + " 的文件";
					final String note = "同步".equals(file.source) ? "左边是网站上这一版，右边是现在的文件"
					        : "左边是 Git 里这一次提交，右边是现在的文件";
					SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							final Frame owner = (Frame) SwingUtilities.getAncestorOfClass(Frame.class, SyncHistoryDialog.this);
							if (file.path.toLowerCase().endsWith(".mm")) {
								MindMapCompareDialog.showPrepared(owner, past, current, version, "当前文件", leftLabel,
								        "当前文件", note);
							}
							else {
								FileTextCompareDialog.showPrepared(owner, past, current, version, "当前文件", leftLabel,
								        "当前文件", note);
							}
						}
					});
				}
				catch (Exception ex) {
					SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							detail.append("\n\n对比没有打开：" + (ex.getMessage() == null ? "" : ex.getMessage()));
						}
					});
				}
			}
		}, "twigmark-sync-compare").start();
	}

	private void restoreSelected() {
		final Object value = fileList.getSelectedValue();
		if (!(value instanceof ListedFile)) {
			detail.append("\n\n先在下面的列表里选一个文件。");
			return;
		}
		final ListedFile file = (ListedFile) value;
		final int row = table.getSelectedRow();
		final String version = row >= 0 && row < rows.size() ? ((Row) rows.get(row)).version : "当时";
		final int answer = JOptionPane.showConfirmDialog(this,
		        "只把「" + file.path + "」恢复成 " + version + " 的内容。\n当前文件会先备份，其他文件不动。",
		        "恢复这一份", JOptionPane.OK_CANCEL_OPTION);
		if (answer != JOptionPane.OK_OPTION) {
			return;
		}
		new Thread(new Runnable() {
			public void run() {
				String message;
				try {
					final File root = MindMapDataRootResolver.getWorkingDirectory();
					final File current = new File(root, file.path.replace('/', File.separatorChar));
					final File past = File.createTempFile("twigmark-restore-",
					        file.path.toLowerCase().endsWith(".mm") ? ".mm" : ".bin");
					past.deleteOnExit();
					if (file.blobHash.length() > 0) {
						new TwigmarkAuthClient().saveBlob(file.blobHash, past);
					}
					else if (!GitLibraryPublisher.exportFile(root, file.gitHash, file.path, past)) {
						throw new IllegalStateException("没有读到这一版的文件");
					}
					final byte[] data = java.nio.file.Files.readAllBytes(past.toPath());
					SyncFileRestore.saveIfOpen(current);
					final File backup = SyncFileRestore.backup(current);
					SyncFileRestore.replace(current, data);
					message = backup == null ? "已恢复这一份。" : "已恢复这一份。原来的文件备份在 " + backup.getAbsolutePath();
				}
				catch (Exception ex) {
					message = "没有恢复：" + (ex.getMessage() == null ? "" : ex.getMessage());
				}
				final String shown = message;
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						detail.append("\n\n" + shown);
						detail.setCaretPosition(detail.getDocument().getLength());
					}
				});
			}
		}, "twigmark-sync-restore").start();
	}

	private static String formatTime(final SimpleDateFormat format, final long createdAt) {
		if (createdAt <= 0L) {
			return "";
		}
		final long millis = createdAt < 100000000000L ? createdAt * 1000L : createdAt;
		return format.format(new Date(millis));
	}

	private static String displayMessage(final String message) {
		if (message == null || message.trim().length() == 0 || "desktop commit".equals(message)
		        || "desktop sync".equals(message) || "full pushTree fallback".equals(message)
		        || "desktop push".equals(message)) {
			return "（这次没有写说明）";
		}
		return message.replace('\r', '\n').trim();
	}

	private static String titleOf(final String message) {
		final String text = displayMessage(message);
		final int line = text.indexOf('\n');
		final String title = (line < 0 ? text : text.substring(0, line)).trim();
		return title.length() > 48 ? title.substring(0, 48) : title;
	}

	private static String bodyOf(final String message) {
		final String text = displayMessage(message);
		final int line = text.indexOf('\n');
		if (line < 0) {
			return "（没有更细的说明）";
		}
		String body = text.substring(line + 1).trim();
		return body.length() == 0 ? "（没有更细的说明）" : body;
	}

	private static final class Row {
		final String version;
		final TwigmarkAuthClient.HistoryItem item;
		final java.util.List fileRows = new java.util.ArrayList();

		Row(final String version, final TwigmarkAuthClient.HistoryItem item) {
			this.version = version;
			this.item = item;
		}
	}

	private static final class ListedFile {
		final String source;
		final String kind;
		final String path;
		final String blobHash;
		final String gitHash;

		ListedFile(final String source, final String kind, final String path, final String blobHash,
		        final String gitHash) {
			this.source = source;
			this.kind = kind;
			this.path = path;
			this.blobHash = blobHash == null ? "" : blobHash;
			this.gitHash = gitHash == null ? "" : gitHash;
		}

		public String toString() {
			return source + "  " + kind + "  " + path;
		}
	}
}
