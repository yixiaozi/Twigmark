package org.freeplane.features.help;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.awt.GridLayout;
import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.WindowConstants;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;
import javax.swing.table.DefaultTableModel;

/** Line diff for files that are not mind maps. */
public final class FileTextCompareDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	private static final int MAX_BYTES = 1500000;
	private static final int MAX_LINES = 1800;
	private final JTextField leftField = new JTextField();
	private final JTextField rightField = new JTextField();
	private final JLabel summary = new JLabel(" ");
	private final JCheckBox ignoreSpace = new JCheckBox("忽略行尾空格", true);
	private final JTextPane leftDetail = detailArea();
	private final JTextPane rightDetail = detailArea();
	private final DefaultTableModel model = new DefaultTableModel(new Object[] { "变化", "左行", "左侧", "右行", "右侧" }, 0) {
		private static final long serialVersionUID = 1L;

		public boolean isCellEditable(final int row, final int column) {
			return false;
		}
	};

	private static FileTextCompareDialog openDialog;

	private FileTextCompareDialog(final Frame owner, final File left, final File right, final String leftDisplay,
	        final String rightDisplay, final String leftLabel, final String rightLabel, final String note,
	        final boolean auto) {
		super(owner, "对比文件", false);
		setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		final String leftName = leftLabel == null ? "左侧" : leftLabel;
		final String rightName = rightLabel == null ? "右侧" : rightLabel;
		if (left != null) {
			CompareUi.setFile(leftField, left, leftDisplay == null ? left.getAbsolutePath() : leftDisplay);
		}
		if (right != null) {
			CompareUi.setFile(rightField, right, rightDisplay == null ? right.getAbsolutePath() : rightDisplay);
		}
		final JButton compare = new JButton("开始对比");
		compare.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				runCompare(leftName, rightName);
			}
		});
		leftField.addActionListener(compare.getActionListeners()[0]);
		rightField.addActionListener(compare.getActionListeners()[0]);
		final JPanel form = new JPanel(new GridLayout(2, 1, 0, 6));
		form.setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));
		form.add(CompareUi.pathRow(leftName, leftField, browse("浏览", leftField, "选择左侧文件")));
		final JButton revertFile = new JButton("回退整个文件");
		final JButton deleteFile = new JButton("删除当前文件");
		final JButton undoDelete = new JButton("撤销删除");
		final java.awt.event.ActionListener fileAction = new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				final String command = e.getActionCommand();
				final File current = CompareActions.currentSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
				final File baseline = CompareActions.baselineSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
				final String message = "回退整个文件".equals(command) ? "用上次同步的整份文件盖掉当前文件？"
				        : "删除当前文件".equals(command) ? "删除当前文件？" : "把上次同步的文件写回原来的位置？";
				if (JOptionPane.showConfirmDialog(FileTextCompareDialog.this, message, "文件",
				        JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
					return;
				}
				try {
					final String done;
					if ("删除当前文件".equals(command)) {
						CompareActions.deleteFile(current);
						done = "已经删除当前文件";
					}
					else {
						CompareActions.replaceFile(baseline, current);
						done = "已经写回：" + current.getAbsolutePath();
					}
					runCompare(leftName, rightName);
					if (summary.getText().indexOf("对比失败") < 0 && summary.getText().indexOf("找不到") < 0) {
						summary.setText(done + "。" + summary.getText());
					}
				}
				catch (Exception ex) {
					summary.setText(ex.getMessage() == null ? "没有改成" : ex.getMessage());
				}
			}
		};
		revertFile.setActionCommand("回退整个文件");
		deleteFile.setActionCommand("删除当前文件");
		undoDelete.setActionCommand("撤销删除");
		revertFile.addActionListener(fileAction);
		deleteFile.addActionListener(fileAction);
		undoDelete.addActionListener(fileAction);
		final JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
		actions.add(browse("浏览", rightField, "选择右侧文件"));
		actions.add(ignoreSpace);
		actions.add(compare);
		final JPanel fileRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
		fileRow.setBorder(BorderFactory.createEmptyBorder(0, 12, 4, 12));
		fileRow.add(revertFile);
		fileRow.add(deleteFile);
		fileRow.add(undoDelete);
		form.add(CompareUi.pathRow(rightName, rightField, actions));
		final JTable table = new JTable(model);
		table.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
		table.setRowHeight(22);
		table.getColumnModel().getColumn(0).setPreferredWidth(72);
		table.getColumnModel().getColumn(1).setPreferredWidth(56);
		table.getColumnModel().getColumn(2).setPreferredWidth(360);
		table.getColumnModel().getColumn(3).setPreferredWidth(56);
		table.getSelectionModel().addListSelectionListener(new ListSelectionListener() {
			public void valueChanged(final ListSelectionEvent e) {
				if (e.getValueIsAdjusting()) {
					return;
				}
				final int row = table.getSelectedRow();
				if (row < 0) {
					leftDetail.setText("");
					rightDetail.setText("");
					return;
				}
				final String left = String.valueOf(model.getValueAt(row, 2));
				final String right = String.valueOf(model.getValueAt(row, 4));
				CompareTextHighlight.show(leftDetail, left, right, true);
				CompareTextHighlight.show(rightDetail, right, left, false);
			}
		});
		summary.setBorder(BorderFactory.createEmptyBorder(0, 12, 8, 12));
		if (note != null && note.length() > 0) {
			summary.setText(note);
		}
		final JSplitPane details = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, labeled(leftName, leftDetail),
		        labeled(rightName, rightDetail));
		details.setResizeWeight(0.5);
		final JSplitPane center = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), details);
		center.setResizeWeight(0.62);
		final JPanel south = new JPanel(new BorderLayout());
		south.add(fileRow, BorderLayout.NORTH);
		south.add(summary, BorderLayout.SOUTH);
		getContentPane().add(form, BorderLayout.NORTH);
		getContentPane().add(center, BorderLayout.CENTER);
		getContentPane().add(south, BorderLayout.SOUTH);
		getRootPane().setDefaultButton(compare);
		setMinimumSize(new Dimension(860, 520));
		setSize(1100, 700);
		setLocationRelativeTo(owner);
		addWindowListener(new java.awt.event.WindowAdapter() {
			public void windowClosed(final java.awt.event.WindowEvent e) {
				if (openDialog == FileTextCompareDialog.this) {
					openDialog = null;
				}
			}
		});
		if (auto) {
			final String readyLeft = leftName;
			final String readyRight = rightName;
			javax.swing.SwingUtilities.invokeLater(new Runnable() {
				public void run() {
					runCompare(readyLeft, readyRight);
				}
			});
		}
	}

	public static boolean isOpen() {
		return openDialog != null && openDialog.isVisible();
	}

	public static void showPrepared(final Frame owner, final File left, final File right, final String leftDisplay,
	        final String rightDisplay, final String leftLabel, final String rightLabel, final String note) {
		if (openDialog == null || !openDialog.isDisplayable()) {
			openDialog = new FileTextCompareDialog(owner, left, right, leftDisplay, rightDisplay, leftLabel, rightLabel,
			        note, false);
		}
		else {
			openDialog.bind(left, right, leftDisplay, rightDisplay, note);
		}
		openDialog.setVisible(true);
		openDialog.toFront();
		if (note != null && note.indexOf("\u6b63\u5728\u8bfb\u53d6") == 0) {
			return;
		}
		final String readyLeft = leftLabel == null || leftLabel.length() == 0 ? "左侧" : leftLabel;
		final String readyRight = rightLabel == null || rightLabel.length() == 0 ? "右侧" : rightLabel;
		javax.swing.SwingUtilities.invokeLater(new Runnable() {
			public void run() {
				if (openDialog != null) {
					openDialog.runCompare(readyLeft, readyRight);
				}
			}
		});
	}

	private void bind(final File left, final File right, final String leftDisplay, final String rightDisplay,
	        final String note) {
		if (left == null) {
			CompareUi.setFile(leftField, null, "");
		}
		else {
			CompareUi.setFile(leftField, left, leftDisplay == null ? left.getAbsolutePath() : leftDisplay);
		}
		if (right == null) {
			CompareUi.setFile(rightField, null, "");
		}
		else {
			CompareUi.setFile(rightField, right, rightDisplay == null ? right.getAbsolutePath() : rightDisplay);
		}
		summary.setText(note == null || note.length() == 0 ? "正在对比…" : note);
	}

	private JButton browse(final String text, final JTextField field, final String title) {
		final JButton button = new JButton(text);
		button.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				CompareUi.choose(FileTextCompareDialog.this, field, "*.*", title);
			}
		});
		return button;
	}

	private void runCompare(final String leftName, final String rightName) {
		model.setRowCount(0);
		leftDetail.setText("");
		rightDetail.setText("");
		try {
			final SideText left = readSide(CompareUi.fileFrom(leftField));
			final SideText right = readSide(CompareUi.fileFrom(rightField));
			if (left.missing && right.missing) {
				summary.setText("先选择两个文件，或把路径粘贴到输入框");
				return;
			}
			if (left.binary || right.binary) {
				summary.setText(binarySummary(left, right, leftName, rightName));
				return;
			}
			final String[] leftLines = linesOf(left.text);
			final String[] rightLines = linesOf(right.text);
			final boolean trim = ignoreSpace.isSelected();
			final List rows = diff(leftLines, rightLines, trim);
			final int cap = Math.min(rows.size(), 800);
			for (int i = 0; i < cap; i++) {
				model.addRow((Object[]) rows.get(i));
			}
			String text = leftName + " " + leftLines.length + " 行，" + rightName + " " + rightLines.length + " 行，变化 "
			        + rows.size() + " 处";
			if (left.truncated || right.truncated) {
				text += "。文件较大，只读了前 " + (MAX_BYTES / 1000) + " KB";
			}
			if (rows.size() > cap) {
				text += "。表中先显示前 " + cap + " 条";
			}
			if (rows.isEmpty() && !left.missing && !right.missing) {
				text = "两份文件的文本一致。共 " + leftLines.length + " 行";
			}
			summary.setText(text);
		}
		catch (Exception ex) {
			summary.setText(ex.getMessage() == null ? "对比失败" : ex.getMessage());
		}
	}

	private static String binarySummary(final SideText left, final SideText right, final String leftName,
	        final String rightName) {
		final StringBuilder text = new StringBuilder("这是二进制文件，不能按行对比。");
		text.append(leftName).append(left.missing ? " 没有文件" : " " + left.size + " 字节");
		text.append("，").append(rightName).append(right.missing ? " 没有文件" : " " + right.size + " 字节");
		if (!left.missing && !right.missing && left.size == right.size) {
			text.append("。大小相同");
		}
		return text.toString();
	}

	private static List diff(final String[] left, final String[] right, final boolean trim) {
		final int n = left.length;
		final int m = right.length;
		final int[][] dp = new int[n + 1][m + 1];
		for (int i = n - 1; i >= 0; i--) {
			final String a = trim ? left[i].trim() : left[i];
			for (int j = m - 1; j >= 0; j--) {
				final String b = trim ? right[j].trim() : right[j];
				if (a.equals(b)) {
					dp[i][j] = dp[i + 1][j + 1] + 1;
				}
				else {
					dp[i][j] = Math.max(dp[i + 1][j], dp[i][j + 1]);
				}
			}
		}
		final List raw = new ArrayList();
		int i = 0;
		int j = 0;
		while (i < n && j < m) {
			final String a = trim ? left[i].trim() : left[i];
			final String b = trim ? right[j].trim() : right[j];
			if (a.equals(b)) {
				i++;
				j++;
			}
			else if (dp[i + 1][j] >= dp[i][j + 1]) {
				raw.add(new Object[] { "删除", Integer.valueOf(i + 1), left[i], "", "" });
				i++;
			}
			else {
				raw.add(new Object[] { "新增", "", "", Integer.valueOf(j + 1), right[j] });
				j++;
			}
		}
		while (i < n) {
			raw.add(new Object[] { "删除", Integer.valueOf(i + 1), left[i], "", "" });
			i++;
		}
		while (j < m) {
			raw.add(new Object[] { "新增", "", "", Integer.valueOf(j + 1), right[j] });
			j++;
		}
		return pairEdits(raw);
	}

	private static List pairEdits(final List raw) {
		final List rows = new ArrayList();
		int index = 0;
		while (index < raw.size()) {
			final Object[] row = (Object[]) raw.get(index);
			if (!"删除".equals(row[0])) {
				rows.add(row);
				index++;
				continue;
			}
			int end = index;
			while (end < raw.size() && "删除".equals(((Object[]) raw.get(end))[0])) {
				end++;
			}
			int add = end;
			while (add < raw.size() && "新增".equals(((Object[]) raw.get(add))[0])) {
				add++;
			}
			int d = index;
			int a = end;
			while (d < end && a < add) {
				final Object[] deleted = (Object[]) raw.get(d);
				final Object[] added = (Object[]) raw.get(a);
				rows.add(new Object[] { "修改", deleted[1], deleted[2], added[3], added[4] });
				d++;
				a++;
			}
			while (d < end) {
				rows.add(raw.get(d));
				d++;
			}
			while (a < add) {
				rows.add(raw.get(a));
				a++;
			}
			index = add;
		}
		return rows;
	}

	private static SideText readSide(final File file) throws Exception {
		if (file == null) {
			return SideText.missing();
		}
		if (!file.isFile()) {
			return SideText.missing();
		}
		if (isBinaryName(file) || isBinaryContent(file)) {
			return SideText.binary(file.length());
		}
		final boolean truncated = file.length() > MAX_BYTES;
		final byte[] data = readBytes(file, MAX_BYTES);
		String text = new String(data, "UTF-8");
		if (text.length() > 0 && text.charAt(0) == '\uFEFF') {
			text = text.substring(1);
		}
		final String[] lines = linesOf(text);
		if (lines.length > MAX_LINES) {
			final StringBuilder kept = new StringBuilder();
			for (int i = 0; i < MAX_LINES; i++) {
				if (i > 0) {
					kept.append('\n');
				}
				kept.append(lines[i]);
			}
			return new SideText(kept.toString(), false, false, true, file.length());
		}
		return new SideText(text, false, false, truncated, file.length());
	}

	private static String[] linesOf(final String text) {
		if (text == null || text.length() == 0) {
			return new String[0];
		}
		return text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
	}

	private static boolean isBinaryName(final File file) {
		final String name = file.getName().toLowerCase();
		return name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".gif")
		        || name.endsWith(".webp") || name.endsWith(".bmp") || name.endsWith(".ico") || name.endsWith(".pdf")
		        || name.endsWith(".zip") || name.endsWith(".jar") || name.endsWith(".class") || name.endsWith(".exe")
		        || name.endsWith(".dll") || name.endsWith(".mp3") || name.endsWith(".mp4") || name.endsWith(".wav")
		        || name.endsWith(".db") || name.endsWith(".ttf") || name.endsWith(".woff");
	}

	private static boolean isBinaryContent(final File file) {
		FileInputStream in = null;
		try {
			in = new FileInputStream(file);
			final byte[] probe = new byte[4096];
			final int n = in.read(probe);
			for (int i = 0; i < n; i++) {
				if (probe[i] == 0) {
					return true;
				}
			}
			return false;
		}
		catch (Exception ex) {
			return false;
		}
		finally {
			if (in != null) {
				try {
					in.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	private static byte[] readBytes(final File file, final int max) throws Exception {
		final FileInputStream in = new FileInputStream(file);
		try {
			final byte[] data = new byte[(int) Math.min(file.length(), max)];
			int off = 0;
			while (off < data.length) {
				final int n = in.read(data, off, data.length - off);
				if (n < 0) {
					break;
				}
				off += n;
			}
			return data;
		}
		finally {
			in.close();
		}
	}

	private static JTextPane detailArea() {
		final JTextPane area = new JTextPane() {
			private static final long serialVersionUID = 1L;

			public boolean getScrollableTracksViewportWidth() {
				return true;
			}
		};
		area.setEditable(false);
		area.setBackground(Color.WHITE);
		return area;
	}

	private static JPanel labeled(final String title, final JTextPane area) {
		final JPanel panel = new JPanel(new BorderLayout());
		final JLabel label = new JLabel(title);
		label.setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));
		panel.add(label, BorderLayout.NORTH);
		panel.add(new JScrollPane(area), BorderLayout.CENTER);
		return panel;
	}

	private static final class SideText {
		final String text;
		final boolean missing;
		final boolean binary;
		final boolean truncated;
		final long size;

		SideText(final String text, final boolean missing, final boolean binary, final boolean truncated,
		        final long size) {
			this.text = text == null ? "" : text;
			this.missing = missing;
			this.binary = binary;
			this.truncated = truncated;
			this.size = size;
		}

		static SideText missing() {
			return new SideText("", true, false, false, 0);
		}

		static SideText binary(final long size) {
			return new SideText("", false, true, false, size);
		}
	}
}
