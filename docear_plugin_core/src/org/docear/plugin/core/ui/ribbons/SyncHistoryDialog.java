package org.docear.plugin.core.ui.ribbons;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Frame;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextPane;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;
import javax.swing.text.BadLocationException;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;
import javax.swing.text.StyledDocument;

import org.docear.plugin.core.auth.TwigmarkAuthClient;
import org.docear.plugin.core.auth.TwigmarkSyncSnapshot;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.features.help.FileTextCompareDialog;
import org.freeplane.features.help.MindMapCompareDialog;
import org.freeplane.features.help.SyncFileRestore;
import org.freeplane.view.swing.features.git.GitLibraryPublisher;

/** Sync history: commits on the left, changed files and the diff on the right. */
final class SyncHistoryDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	private static final int MAX_DIFF_LINES = 2000;
	private static final Charset UTF8 = Charset.forName("UTF-8");
	private final JLabel summary = new JLabel("正在读取提交历史…");
	private final DefaultListModel history = new DefaultListModel();
	private final JList historyList = new JList(history);
	private final JLabel commitTitle = new JLabel(" ");
	private final JLabel commitMeta = new JLabel(" ");
	private final JTextPane commitBody = new JTextPane();
	private final DefaultListModel files = new DefaultListModel();
	private final JList fileList = new JList(files);
	private final JLabel diffTitle = new JLabel("点一个文件，这里显示和上一版的差异");
	private final JTextPane diffPane = new JTextPane();
	private final java.util.List rows = new java.util.ArrayList();
	private int loadSerial;
	private int diffSerial;

	private SyncHistoryDialog(final Frame owner) {
		super(owner, "同步历史", false);
		summary.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
		historyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		historyList.setCellRenderer(new HistoryRenderer());
		historyList.addListSelectionListener(new ListSelectionListener() {
			public void valueChanged(final ListSelectionEvent e) {
				if (!e.getValueIsAdjusting()) {
					showSelected();
				}
			}
		});
		commitTitle.setFont(commitTitle.getFont().deriveFont(Font.BOLD, 15f));
		commitTitle.setBorder(BorderFactory.createEmptyBorder(8, 10, 0, 10));
		commitMeta.setForeground(new Color(0x64, 0x74, 0x8B));
		commitMeta.setBorder(BorderFactory.createEmptyBorder(2, 10, 4, 10));
		commitBody.setEditable(false);
		commitBody.setBorder(BorderFactory.createEmptyBorder(4, 10, 6, 10));
		fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		fileList.addListSelectionListener(new ListSelectionListener() {
			public void valueChanged(final ListSelectionEvent e) {
				if (!e.getValueIsAdjusting()) {
					showDiff();
				}
			}
		});
		diffPane.setEditable(false);
		diffPane.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
		diffTitle.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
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
		final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
		buttons.add(compareButton);
		buttons.add(restoreButton);
		final JPanel filePanel = new JPanel(new BorderLayout());
		final JLabel fileTitle = new JLabel("修改的文件");
		fileTitle.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
		filePanel.add(fileTitle, BorderLayout.NORTH);
		filePanel.add(new JScrollPane(fileList), BorderLayout.CENTER);
		final JPanel diffPanel = new JPanel(new BorderLayout());
		diffPanel.add(diffTitle, BorderLayout.NORTH);
		diffPanel.add(new JScrollPane(diffPane), BorderLayout.CENTER);
		final JSplitPane filesAndDiff = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, filePanel, diffPanel);
		filesAndDiff.setResizeWeight(0.32);
		final JPanel header = new JPanel(new BorderLayout());
		header.add(commitTitle, BorderLayout.NORTH);
		header.add(commitMeta, BorderLayout.CENTER);
		header.add(new JScrollPane(commitBody), BorderLayout.SOUTH);
		commitBody.setPreferredSize(new Dimension(400, 72));
		final JPanel right = new JPanel(new BorderLayout());
		right.add(header, BorderLayout.NORTH);
		right.add(filesAndDiff, BorderLayout.CENTER);
		right.add(buttons, BorderLayout.SOUTH);
		final JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(historyList), right);
		split.setResizeWeight(0.28);
		split.setDividerLocation(260);
		getContentPane().add(summary, BorderLayout.NORTH);
		getContentPane().add(split, BorderLayout.CENTER);
		setSize(1100, 700);
		setMinimumSize(new Dimension(820, 480));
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
		history.clear();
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
			final Row row = new Row("v" + (newest - i), item, formatTime(format, item.createdAt));
			rows.add(row);
			history.addElement(row);
		}
		summary.setText("变更历史，最新在最上面。点一次提交，右边看改过的文件和差异。");
		if (history.getSize() > 0) {
			historyList.setSelectedIndex(0);
		}
	}

	private void showSelected() {
		final int index = historyList.getSelectedIndex();
		files.clear();
		clearDiff("点一个文件，这里显示和上一版的差异");
		if (index < 0 || index >= rows.size()) {
			commitTitle.setText(" ");
			commitMeta.setText(" ");
			commitBody.setText("");
			return;
		}
		final Row selected = (Row) rows.get(index);
		final String message = displayMessage(selected.item.message);
		commitTitle.setText(titleOf(message));
		commitMeta.setText(selected.version + "    " + selected.time);
		commitBody.setText(bodyOf(message) + "\n正在读取这一版改过的文件…");
		final int serial = ++loadSerial;
		new Thread(new Runnable() {
			public void run() {
				final String note = describe(selected);
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						if (serial != loadSerial || !isDisplayable()) {
							return;
						}
						commitBody.setText(note);
						commitBody.setCaretPosition(0);
						files.clear();
						for (int i = 0; i < selected.fileRows.size(); i++) {
							files.addElement(selected.fileRows.get(i));
						}
						selected.fileCount = selected.fileRows.size();
						historyList.repaint();
						if (!files.isEmpty()) {
							fileList.setSelectedIndex(0);
						}
						else {
							clearDiff("这一版没有列出改动的文件");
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
		text.append(bodyOf(message));
		try {
			final TwigmarkAuthClient client = new TwigmarkAuthClient();
			if (row.item.parentId == null || row.item.parentId.length() == 0) {
				text.append("\n这是最早的一版，一共 ").append(row.item.entryCount).append(" 个文件。");
			}
			else {
				final List newer = client.listTree(row.item.id);
				final List older = client.listTree(row.item.parentId);
				appendSyncDiff(row, newer, older);
				text.append("\n网站同步改了 ").append(syncCount(row)).append(" 个文件。");
			}
		}
		catch (Exception ex) {
			text.append("\n没有读到网站上的文件：").append(ex.getMessage() == null ? "" : ex.getMessage());
		}
		final long seconds = row.item.createdAt < 100000000000L ? row.item.createdAt : row.item.createdAt / 1000L;
		final GitLibraryPublisher.RecordedCommit git = GitLibraryPublisher.findAround(
		        MindMapDataRootResolver.getWorkingDirectory(), seconds, titleOf(message));
		if (git != null) {
			final String shortHash = git.hash.length() > 8 ? git.hash.substring(0, 8) : git.hash;
			text.append("\nGit ").append(shortHash);
			if (git.subject.length() > 0) {
				text.append("  ").append(git.subject);
			}
			final List gitChanges = new ArrayList();
			final Map gitOlder = new HashMap();
			final Map gitNewer = new HashMap();
			for (int i = 0; i < git.files.size() && i < 400; i++) {
				final String line = String.valueOf(git.files.get(i));
				final String[] parts = line.split("\t");
				final String kind = parts.length < 2 ? "修改" : parts[0];
				if ("更名".equals(kind) && parts.length >= 3) {
					gitChanges.add(new TwigmarkSyncSnapshot.Change("删除", parts[1]));
					gitChanges.add(new TwigmarkSyncSnapshot.Change("新增", parts[2]));
					gitOlder.put(parts[1], parts[1]);
					gitNewer.put(parts[2], parts[1]);
					continue;
				}
				final String path = parts.length < 2 ? line : parts[1];
				gitChanges.add(new TwigmarkSyncSnapshot.Change(kind, path));
				if ("删除".equals(kind)) {
					gitOlder.put(path, path);
				}
				else {
					gitNewer.put(path, path);
				}
			}
			final List foldedGit = TwigmarkSyncSnapshot.foldRenames(gitChanges, gitOlder, gitNewer);
			for (int i = 0; i < foldedGit.size() && i < 200; i++) {
				final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) foldedGit.get(i);
				final String after = "删除".equals(change.kind) ? "" : git.hash;
				final String before = "新增".equals(change.kind) ? "" : git.hash + "^";
				row.fileRows.add(new ListedFile("Git", change.kind, change.path, "", "", after, before, change.fromPath,
				        change.directory));
			}
		}
		return text.toString();
	}

	private static int syncCount(final Row row) {
		int count = 0;
		for (int i = 0; i < row.fileRows.size(); i++) {
			if ("同步".equals(((ListedFile) row.fileRows.get(i)).source)) {
				count++;
			}
		}
		return count;
	}

	private void appendSyncDiff(final Row row, final List newer, final List older) {
		final Map previous = new HashMap();
		final Map olderSig = new HashMap();
		final Map newerSig = new HashMap();
		for (int i = 0; i < older.size(); i++) {
			final TwigmarkAuthClient.SyncPath path = (TwigmarkAuthClient.SyncPath) older.get(i);
			previous.put(path.path, path);
			olderSig.put(path.path, path.blobHash);
		}
		final List changes = new ArrayList();
		final Map newerByPath = new HashMap();
		for (int i = 0; i < newer.size(); i++) {
			final TwigmarkAuthClient.SyncPath path = (TwigmarkAuthClient.SyncPath) newer.get(i);
			newerByPath.put(path.path, path);
			newerSig.put(path.path, path.blobHash);
			final TwigmarkAuthClient.SyncPath before = (TwigmarkAuthClient.SyncPath) previous.remove(path.path);
			if (before == null) {
				changes.add(new TwigmarkSyncSnapshot.Change("新增", path.path));
			}
			else if (!path.blobHash.equals(before.blobHash)) {
				changes.add(new TwigmarkSyncSnapshot.Change("修改", path.path));
			}
		}
		final Object[] removed = previous.values().toArray();
		for (int i = 0; i < removed.length; i++) {
			final TwigmarkAuthClient.SyncPath path = (TwigmarkAuthClient.SyncPath) removed[i];
			changes.add(new TwigmarkSyncSnapshot.Change("删除", path.path));
		}
		final List folded = TwigmarkSyncSnapshot.foldRenames(changes, olderSig, newerSig);
		int shown = 0;
		for (int i = 0; i < folded.size() && shown < 200; i++) {
			final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) folded.get(i);
			final TwigmarkAuthClient.SyncPath now = (TwigmarkAuthClient.SyncPath) newerByPath.get(change.path);
			final TwigmarkAuthClient.SyncPath was = (TwigmarkAuthClient.SyncPath) olderSigPath(older, change);
			final String blob = now == null ? "" : now.blobHash;
			final String before = was == null ? "" : was.blobHash;
			row.fileRows.add(new ListedFile("同步", change.kind, change.path, blob, before, "", "", change.fromPath,
			        change.directory));
			shown++;
		}
	}

	private static TwigmarkAuthClient.SyncPath olderSigPath(final List older, final TwigmarkSyncSnapshot.Change change) {
		final String wanted = change.fromPath.length() > 0 ? change.fromPath : change.path;
		if (change.directory) {
			return null;
		}
		for (int i = 0; i < older.size(); i++) {
			final TwigmarkAuthClient.SyncPath path = (TwigmarkAuthClient.SyncPath) older.get(i);
			if (wanted.equals(path.path)) {
				return path;
			}
		}
		return null;
	}

	private void showDiff() {
		final Object value = fileList.getSelectedValue();
		if (!(value instanceof ListedFile)) {
			return;
		}
		final ListedFile file = (ListedFile) value;
		diffTitle.setText(file.toString());
		if (file.directory) {
			clearDiff("目录从「" + file.fromPath + "」改名为「" + file.path + "」。里面的文件收成这一条。");
			return;
		}
		clearDiff("正在读取差异…");
		final int serial = ++diffSerial;
		new Thread(new Runnable() {
			public void run() {
				final DiffView view = buildDiff(file);
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						if (serial != diffSerial || !isDisplayable()) {
							return;
						}
						paintDiff(view);
					}
				});
			}
		}, "twigmark-sync-diff").start();
	}

	private DiffView buildDiff(final ListedFile file) {
		try {
			final File before = materialize(file, true);
			final File after = materialize(file, false);
			if (isBinary(before) || isBinary(after)) {
				return DiffView.message("这是二进制文件，不按行显示差异。"
				        + sizeText("上一版", before) + sizeText("这一版", after));
			}
			final String[] left = readLines(before);
			final String[] right = readLines(after);
			if (left.length > MAX_DIFF_LINES || right.length > MAX_DIFF_LINES) {
				return DiffView.message("文件超过 " + MAX_DIFF_LINES + " 行，这里不展开全文。可以用「和当前文件对比」。");
			}
			return DiffView.lines(diffLines(left, right));
		}
		catch (Exception ex) {
			return DiffView.message("没有读到差异：" + (ex.getMessage() == null ? "" : ex.getMessage()));
		}
	}

	private File materialize(final ListedFile file, final boolean before) throws Exception {
		if (file.directory) {
			return null;
		}
		final String blob = before ? file.beforeHash : file.blobHash;
		final String git = before ? file.beforeGit : file.gitHash;
		final String path = before && file.fromPath.length() > 0 ? file.fromPath : file.path;
		if ((blob == null || blob.length() == 0) && (git == null || git.length() == 0)) {
			return null;
		}
		final File dest = File.createTempFile("twigmark-history-", path.toLowerCase().endsWith(".mm") ? ".mm" : ".txt");
		dest.deleteOnExit();
		if (blob != null && blob.length() > 0) {
			new TwigmarkAuthClient().saveBlob(blob, dest);
			return dest;
		}
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		if (!GitLibraryPublisher.exportFile(root, git, path, dest)) {
			return null;
		}
		return dest;
	}

	private void paintDiff(final DiffView view) {
		diffPane.setText("");
		final StyledDocument doc = diffPane.getStyledDocument();
		if (view.message != null) {
			append(doc, view.message + "\n", Color.DARK_GRAY, Color.WHITE);
			return;
		}
		int added = 0;
		int removed = 0;
		for (int i = 0; i < view.lines.size(); i++) {
			final String[] line = (String[]) view.lines.get(i);
			if ("+".equals(line[0])) {
				added++;
				append(doc, lineText(line), new Color(0x14, 0x53, 0x2D), new Color(0xDC, 0xFC, 0xE7));
			}
			else if ("-".equals(line[0])) {
				removed++;
				append(doc, lineText(line), new Color(0x7F, 0x1D, 0x1D), new Color(0xFE, 0xE2, 0xE2));
			}
			else {
				append(doc, lineText(line), new Color(0x33, 0x41, 0x55), Color.WHITE);
			}
		}
		diffTitle.setText(diffTitle.getText() + "    +" + added + "  -" + removed);
		diffPane.setCaretPosition(0);
	}

	private static String lineText(final String[] line) {
		final String left = line[1].length() == 0 ? "    " : pad(line[1]);
		final String right = line[2].length() == 0 ? "    " : pad(line[2]);
		return left + " " + right + " " + line[0] + " " + line[3] + "\n";
	}

	private static String pad(final String number) {
		String text = number;
		while (text.length() < 4) {
			text = " " + text;
		}
		return text;
	}

	private static void append(final StyledDocument doc, final String text, final Color fg, final Color bg) {
		final SimpleAttributeSet style = new SimpleAttributeSet();
		StyleConstants.setForeground(style, fg);
		StyleConstants.setBackground(style, bg);
		try {
			doc.insertString(doc.getLength(), text, style);
		}
		catch (BadLocationException ignored) {
		}
	}

	private void clearDiff(final String text) {
		diffPane.setText(text);
	}

	private void compareSelected() {
		final Object value = fileList.getSelectedValue();
		if (!(value instanceof ListedFile)) {
			commitBody.setText(commitBody.getText() + "\n先选一个文件。");
			return;
		}
		final ListedFile file = (ListedFile) value;
		if (file.directory) {
			commitBody.setText(commitBody.getText() + "\n目录更名收成一条，请打开里面的导图再对比。");
			return;
		}
		final int index = historyList.getSelectedIndex();
		final String version = index >= 0 && index < rows.size() ? ((Row) rows.get(index)).version : "当时";
		new Thread(new Runnable() {
			public void run() {
				try {
					final File root = MindMapDataRootResolver.getWorkingDirectory();
					final File current = new File(root, file.path.replace('/', File.separatorChar));
					final File past = materialize(file, false);
					if (past == null) {
						throw new IllegalStateException("这一版没有这个文件");
					}
					final String leftLabel = version + " 的文件";
					final String note = "同步".equals(file.source) ? "左边是网站上这一版，右边是现在的文件"
					        : "左边是 Git 里这一次提交，右边是现在的文件";
					SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							final Frame owner = (Frame) SwingUtilities.getAncestorOfClass(Frame.class, SyncHistoryDialog.this);
							if (file.path.toLowerCase().endsWith(".mm")) {
								MindMapCompareDialog.showPrepared(owner, past, current.isFile() ? current : null, version,
								        "当前文件", leftLabel, "当前文件", note);
							}
							else {
								FileTextCompareDialog.showPrepared(owner, past, current.isFile() ? current : null, version,
								        "当前文件", leftLabel, "当前文件", note);
							}
						}
					});
				}
				catch (Exception ex) {
					SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							clearDiff("对比没有打开：" + (ex.getMessage() == null ? "" : ex.getMessage()));
						}
					});
				}
			}
		}, "twigmark-sync-compare").start();
	}

	private void restoreSelected() {
		final Object value = fileList.getSelectedValue();
		if (!(value instanceof ListedFile)) {
			commitBody.setText(commitBody.getText() + "\n先选一个文件。");
			return;
		}
		final ListedFile file = (ListedFile) value;
		if (file.directory) {
			commitBody.setText(commitBody.getText() + "\n目录更名不能按一条恢复，请选里面的文件。");
			return;
		}
		if (org.docear.plugin.core.auth.SharedConfigSync.isLocalOnlyPath(file.path)) {
			commitBody.setText(commitBody.getText() + "\n这是本机配置，不从同步历史恢复。");
			return;
		}
		final int index = historyList.getSelectedIndex();
		final String version = index >= 0 && index < rows.size() ? ((Row) rows.get(index)).version : "当时";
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
					final File past = materialize(file, "删除".equals(file.kind));
					if (past == null || !past.isFile()) {
						throw new IllegalStateException("没有读到这一版的文件");
					}
					final byte[] data = java.nio.file.Files.readAllBytes(past.toPath());
					SyncFileRestore.saveIfOpen(current);
					final File backup = SyncFileRestore.backup(current);
					SyncFileRestore.replace(current, data);
					if (org.docear.plugin.core.auth.SharedConfigSync.isSharedLibraryPath(file.path)) {
						org.docear.plugin.core.auth.SharedConfigSync.applyDownloadedShared(root);
					}
					message = backup == null ? "已恢复这一份。" : "已恢复这一份。原来的文件备份在 " + backup.getAbsolutePath();
				}
				catch (Exception ex) {
					message = "没有恢复：" + (ex.getMessage() == null ? "" : ex.getMessage());
				}
				final String shown = message;
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						clearDiff(shown);
					}
				});
			}
		}, "twigmark-sync-restore").start();
	}

	private static List diffLines(final String[] left, final String[] right) {
		final int n = left.length;
		final int m = right.length;
		final int[][] dp = new int[n + 1][m + 1];
		for (int i = n - 1; i >= 0; i--) {
			for (int j = m - 1; j >= 0; j--) {
				if (left[i].equals(right[j])) {
					dp[i][j] = dp[i + 1][j + 1] + 1;
				}
				else {
					dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
				}
			}
		}
		final List lines = new ArrayList();
		int i = 0;
		int j = 0;
		while (i < n && j < m) {
			if (left[i].equals(right[j])) {
				lines.add(new String[] { " ", String.valueOf(i + 1), String.valueOf(j + 1), left[i] });
				i++;
				j++;
			}
			else if (dp[i + 1][j] >= dp[i][j + 1]) {
				lines.add(new String[] { "-", String.valueOf(i + 1), "", left[i] });
				i++;
			}
			else {
				lines.add(new String[] { "+", "", String.valueOf(j + 1), right[j] });
				j++;
			}
		}
		while (i < n) {
			lines.add(new String[] { "-", String.valueOf(i + 1), "", left[i] });
			i++;
		}
		while (j < m) {
			lines.add(new String[] { "+", "", String.valueOf(j + 1), right[j] });
			j++;
		}
		return lines;
	}

	private static String[] readLines(final File file) throws Exception {
		if (file == null || !file.isFile()) {
			return new String[0];
		}
		final byte[] data = readAll(file);
		final String text = new String(data, UTF8).replace("\r\n", "\n").replace('\r', '\n');
		if (text.length() == 0) {
			return new String[0];
		}
		return text.split("\n", -1);
	}

	private static boolean isBinary(final File file) throws Exception {
		if (file == null || !file.isFile()) {
			return false;
		}
		final FileInputStream in = new FileInputStream(file);
		try {
			final byte[] buf = new byte[4096];
			final int n = in.read(buf);
			for (int i = 0; i < n; i++) {
				if (buf[i] == 0) {
					return true;
				}
			}
			return false;
		}
		finally {
			in.close();
		}
	}

	private static byte[] readAll(final File file) throws Exception {
		final FileInputStream in = new FileInputStream(file);
		try {
			final ByteArrayOutputStream out = new ByteArrayOutputStream();
			final byte[] buf = new byte[8192];
			int n;
			while ((n = in.read(buf)) >= 0) {
				out.write(buf, 0, n);
			}
			return out.toByteArray();
		}
		finally {
			in.close();
		}
	}

	private static String sizeText(final String label, final File file) {
		if (file == null || !file.isFile()) {
			return "  " + label + "没有文件";
		}
		return "  " + label + " " + file.length() + " 字节";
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
		final String body = text.substring(line + 1).trim();
		return body.length() == 0 ? "（没有更细的说明）" : body;
	}

	private static final class HistoryRenderer extends DefaultListCellRenderer {
		private static final long serialVersionUID = 1L;

		public Component getListCellRendererComponent(final JList list, final Object value, final int index,
		        final boolean selected, final boolean focus) {
			final JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, selected, focus);
			if (value instanceof Row) {
				final Row row = (Row) value;
				final String count = row.fileCount < 0 ? "" : "    " + row.fileCount + " 个文件";
				label.setText("<html><b>" + escape(titleOf(row.item.message)) + "</b><br>"
				        + escape(row.version + "  " + row.time + count) + "</html>");
				label.setBorder(BorderFactory.createEmptyBorder(6, 8, 6, 8));
			}
			return label;
		}

		private static String escape(final String text) {
			return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
		}
	}

	private static final class DiffView {
		final String message;
		final List lines;

		private DiffView(final String message, final List lines) {
			this.message = message;
			this.lines = lines;
		}

		static DiffView message(final String message) {
			return new DiffView(message, null);
		}

		static DiffView lines(final List lines) {
			return new DiffView(null, lines);
		}
	}

	private static final class Row {
		final String version;
		final String time;
		final TwigmarkAuthClient.HistoryItem item;
		final java.util.List fileRows = new java.util.ArrayList();
		int fileCount = -1;

		Row(final String version, final TwigmarkAuthClient.HistoryItem item, final String time) {
			this.version = version;
			this.item = item;
			this.time = time;
		}
	}

	private static final class ListedFile {
		final String source;
		final String kind;
		final String path;
		final String blobHash;
		final String beforeHash;
		final String gitHash;
		final String beforeGit;
		final String fromPath;
		final boolean directory;

		ListedFile(final String source, final String kind, final String path, final String blobHash,
		        final String beforeHash, final String gitHash, final String beforeGit, final String fromPath,
		        final boolean directory) {
			this.source = source;
			this.kind = kind;
			this.path = path;
			this.blobHash = blobHash == null ? "" : blobHash;
			this.beforeHash = beforeHash == null ? "" : beforeHash;
			this.gitHash = gitHash == null ? "" : gitHash;
			this.beforeGit = beforeGit == null ? "" : beforeGit;
			this.fromPath = fromPath == null ? "" : fromPath;
			this.directory = directory;
		}

		public String toString() {
			final String shown = "更名".equals(kind) && fromPath.length() > 0 ? fromPath + "  →  " + path : path;
			return kind + "  " + shown + ("Git".equals(source) ? "    Git" : "");
		}
	}
}
