package org.freeplane.features.help;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.FontMetrics;
import java.awt.Frame;
import java.awt.Graphics;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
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
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.freeplane.features.map.MapModel;
import org.freeplane.features.map.NodeModel;
import org.freeplane.features.mode.Controller;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

public final class MindMapCompareDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	private static final String[] FILTERS = { "全部", "删除", "新增", "移动", "顺序变化", "文字变化", "备注变化", "链接变化", "图标变化",
	        "折叠变化", "属性变化" };
	private final JTextField leftField = new JTextField();
	private final JTextField rightField = new JTextField();
	private final JTextField searchField = new JTextField();
	private final JComboBox filterBox = new JComboBox(FILTERS);
	private final JLabel summary = new JLabel("选择两份导图后开始对比。路径可以直接粘贴。");
	private final JTextPane leftDetail = detailArea();
	private final JTextPane rightDetail = detailArea();
	private final List allRows = new ArrayList();
	private final DefaultTableModel model = new DefaultTableModel(new Object[] { "变化", "路径", "左侧", "右侧", "操作" }, 0) {
		private static final long serialVersionUID = 1L;

		public boolean isCellEditable(final int row, final int column) {
			return false;
		}
	};
	private final JTable table = new JTable(model);
	private String pendingNote = "";
	private String leftName = "左侧";
	private String rightName = "右侧";
	private int timeOnly;
	private long leftBytes;
	private long rightBytes;
	private JButton revertFileButton;
	private JButton deleteFileButton;
	private JButton undoDeleteButton;
	private boolean editingRight;
	private boolean committingEdit;
	private String editingKind = "";
	private String editingId = "";
	private String editingOriginal = "";
	private int compareGeneration;
	private String pendingDone = "";
	private static MindMapCompareDialog openDialog;

	private MindMapCompareDialog(final Frame owner, final File left, final File right, final String leftDisplay,
	        final String rightDisplay, final String leftLabel, final String rightLabel, final String note,
	        final boolean auto) {
		super(owner, "对比思维导图", false);
		setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		leftName = leftLabel == null || leftLabel.length() == 0 ? "左侧" : leftLabel;
		rightName = rightLabel == null || rightLabel.length() == 0 ? "右侧" : rightLabel;
		pendingNote = note == null ? "" : note;
		if (left != null) {
			CompareUi.setFile(leftField, left, leftDisplay == null ? left.getAbsolutePath() : leftDisplay);
		}
		if (right != null) {
			CompareUi.setFile(rightField, right, rightDisplay == null ? right.getAbsolutePath() : rightDisplay);
		}
		final JButton compare = new JButton("开始对比");
		compare.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				runCompare();
			}
		});
		leftField.addActionListener(compare.getActionListeners()[0]);
		rightField.addActionListener(compare.getActionListeners()[0]);
		final JButton swap = new JButton("对调");
		swap.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				swapSides();
			}
		});
		final JButton asText = new JButton("按文本对比");
		asText.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				final Frame frame = getOwner() instanceof Frame ? (Frame) getOwner() : null;
				FileTextCompareDialog.showPrepared(frame, CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField),
				        leftField.getText(), rightField.getText(), leftName, rightName, pendingNote);
			}
		});
		final JPanel leftButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
		leftButtons.add(browse(leftField, "选择左侧导图"));
		leftButtons.add(currentMapButton());
		final JPanel rightButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
		rightButtons.add(browse(rightField, "选择右侧导图"));
		rightButtons.add(swap);
		rightButtons.add(compare);
		final JPanel form = new JPanel(new GridLayout(2, 1, 0, 6));
		form.setBorder(BorderFactory.createEmptyBorder(12, 12, 8, 12));
		form.add(CompareUi.pathRow(leftName, leftField, leftButtons));
		form.add(CompareUi.pathRow(rightName, rightField, rightButtons));
		filterBox.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				publish();
			}
		});
		searchField.getDocument().addDocumentListener(new DocumentListener() {
			public void insertUpdate(final DocumentEvent e) {
				publish();
			}

			public void removeUpdate(final DocumentEvent e) {
				publish();
			}

			public void changedUpdate(final DocumentEvent e) {
				publish();
			}
		});
		revertFileButton = actionButton("回退整个文件", new Runnable() {
			public void run() {
				applyFile("revert");
			}
		});
		deleteFileButton = actionButton("删除当前文件", new Runnable() {
			public void run() {
				applyFile("delete");
			}
		});
		undoDeleteButton = actionButton("撤销删除", new Runnable() {
			public void run() {
				applyFile("undo");
			}
		});
		final JPanel tools = new JPanel(new BorderLayout(8, 0));
		tools.setBorder(BorderFactory.createEmptyBorder(0, 12, 8, 12));
		final JPanel toolButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
		toolButtons.add(asText);
		toolButtons.add(revertFileButton);
		toolButtons.add(deleteFileButton);
		toolButtons.add(undoDeleteButton);
		tools.add(filterBox, BorderLayout.WEST);
		tools.add(searchField, BorderLayout.CENTER);
		tools.add(toolButtons, BorderLayout.EAST);
		updateActionButtons();
		table.setAutoResizeMode(JTable.AUTO_RESIZE_SUBSEQUENT_COLUMNS);
		table.setRowHeight(28);
		table.getColumnModel().getColumn(0).setPreferredWidth(88);
		table.getColumnModel().getColumn(0).setMaxWidth(120);
		table.getColumnModel().getColumn(1).setPreferredWidth(280);
		table.getColumnModel().getColumn(4).setCellRenderer(new ActionCellRenderer());
		table.getColumnModel().getColumn(4).setPreferredWidth(248);
		table.getColumnModel().getColumn(4).setMinWidth(248);
		table.getColumnModel().getColumn(4).setMaxWidth(280);
		table.getSelectionModel().addListSelectionListener(new ListSelectionListener() {
			public void valueChanged(final ListSelectionEvent e) {
				showDetail();
			}
		});
		table.addMouseListener(new java.awt.event.MouseAdapter() {
			public void mouseClicked(final java.awt.event.MouseEvent e) {
				final int viewRow = table.rowAtPoint(e.getPoint());
				final int viewCol = table.columnAtPoint(e.getPoint());
				if (viewRow >= 0 && viewCol >= 0 && table.convertColumnIndexToModel(viewCol) == 4) {
					final Rectangle cell = table.getCellRect(viewRow, viewCol, false);
					final String action = actionAt(viewRow, e.getX() - cell.x, cell.width);
					if (action != null) {
						table.setRowSelectionInterval(viewRow, viewRow);
						applyRow(action);
					}
					return;
				}
				if (e.getClickCount() == 2) {
					revealSelected();
				}
			}
		});
		rightDetail.setToolTipText("双击这里，直接改当前内容");
		rightDetail.addMouseListener(new java.awt.event.MouseAdapter() {
			public void mouseClicked(final java.awt.event.MouseEvent e) {
				if (e.getClickCount() == 2) {
					beginRightEdit();
				}
			}
		});
		rightDetail.addFocusListener(new java.awt.event.FocusAdapter() {
			public void focusLost(final java.awt.event.FocusEvent e) {
				commitRightEdit();
			}
		});
		rightDetail.addKeyListener(new java.awt.event.KeyAdapter() {
			public void keyPressed(final java.awt.event.KeyEvent e) {
				if (e.getKeyCode() == java.awt.event.KeyEvent.VK_ENTER && e.isControlDown()) {
					commitRightEdit();
				}
				else if (e.getKeyCode() == java.awt.event.KeyEvent.VK_ESCAPE) {
					cancelRightEdit();
				}
			}
		});
		final JSplitPane details = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, labeled(leftName, leftDetail),
		        labeled(rightName, rightDetail));
		details.setResizeWeight(0.5);
		final JSplitPane center = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(table), details);
		center.setResizeWeight(0.62);
		final JPanel north = new JPanel(new BorderLayout());
		north.add(form, BorderLayout.NORTH);
		north.add(tools, BorderLayout.SOUTH);
		summary.setBorder(BorderFactory.createEmptyBorder(4, 12, 8, 12));
		getContentPane().add(north, BorderLayout.NORTH);
		getContentPane().add(center, BorderLayout.CENTER);
		getContentPane().add(summary, BorderLayout.SOUTH);
		getRootPane().setDefaultButton(compare);
		setMinimumSize(new Dimension(920, 560));
		setSize(1180, 740);
		setLocationRelativeTo(owner);
		table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
			private static final long serialVersionUID = 1L;

			public Component getTableCellRendererComponent(final JTable source, final Object value, final boolean isSelected,
			        final boolean hasFocus, final int row, final int column) {
				final Component rendered = super.getTableCellRendererComponent(source, value, isSelected, hasFocus, row, column);
				if (isConfirmedViewRow(row)) {
					rendered.setBackground(new Color(220, 252, 231));
					rendered.setForeground(new Color(22, 101, 52));
				}
				return rendered;
			}
		});
		addWindowListener(new java.awt.event.WindowAdapter() {
			public void windowClosed(final java.awt.event.WindowEvent e) {
				if (openDialog == MindMapCompareDialog.this) {
					openDialog = null;
				}
			}
		});
		if (pendingNote.length() > 0) {
			summary.setText(pendingNote);
		}
	}

	public static boolean isOpen() {
		return openDialog != null && openDialog.isVisible();
	}

	public static void showDialog(final Frame owner, final File current) {
		present(owner, current, null, null, null, "左侧", "右侧", "", false);
	}

	public static void showPrepared(final Frame owner, final File left, final File right, final String leftDisplay,
	        final String rightDisplay, final String leftLabel, final String rightLabel, final String note) {
		present(owner, left, right, leftDisplay, rightDisplay, leftLabel, rightLabel, note, true);
	}

	private static void present(final Frame owner, final File left, final File right, final String leftDisplay,
	        final String rightDisplay, final String leftLabel, final String rightLabel, final String note,
	        final boolean compare) {
		if (openDialog == null || !openDialog.isDisplayable()) {
			openDialog = new MindMapCompareDialog(owner, left, right, leftDisplay, rightDisplay, leftLabel, rightLabel,
			        note, false);
		}
		else {
			openDialog.bind(left, right, leftDisplay, rightDisplay, leftLabel, rightLabel, note);
		}
		openDialog.setVisible(true);
		openDialog.toFront();
		if (compare && (note == null || note.indexOf("\u6b63\u5728\u8bfb\u53d6") != 0)) {
			openDialog.runCompare();
		}
	}

	private void bind(final File left, final File right, final String leftDisplay, final String rightDisplay,
	        final String leftLabel, final String rightLabel, final String note) {
		leftName = leftLabel == null || leftLabel.length() == 0 ? "左侧" : leftLabel;
		rightName = rightLabel == null || rightLabel.length() == 0 ? "右侧" : rightLabel;
		pendingNote = note == null ? "" : note;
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
		summary.setText(pendingNote.length() > 0 ? pendingNote : "正在对比…");
	}

	private JButton browse(final JTextField field, final String title) {
		final JButton button = new JButton("浏览");
		button.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				CompareUi.choose(MindMapCompareDialog.this, field, "*.mm", title);
			}
		});
		return button;
	}

	private JButton currentMapButton() {
		final JButton button = new JButton("当前导图");
		button.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				final File current = currentMapFile();
				if (current == null) {
					summary.setText("当前没有打开的导图文件");
					return;
				}
				CompareUi.setFile(leftField, current, current.getAbsolutePath());
			}
		});
		return button;
	}

	private void swapSides() {
		final File left = CompareUi.fileFrom(leftField);
		final File right = CompareUi.fileFrom(rightField);
		final String leftText = leftField.getText();
		final String rightText = rightField.getText();
		CompareUi.setFile(leftField, right, rightText);
		CompareUi.setFile(rightField, left, leftText);
	}

	private void runCompare() {
		if (editingRight) {
			commitRightEdit();
			return;
		}
		final String done = pendingDone;
		pendingDone = "";
		final int generation = ++compareGeneration;
		final File leftFile = CompareUi.fileFrom(leftField);
		final File rightFile = CompareUi.fileFrom(rightField);
		allRows.clear();
		model.setRowCount(0);
		leftDetail.setText("");
		rightDetail.setText("");
		summary.setText(done.length() > 0 ? done + "。正在对比…" : "正在对比…");
		updateActionButtons();
		new Thread(new Runnable() {
			public void run() {
				String error = null;
				DiffOutcome outcome = null;
				long nextLeftBytes = -1L;
				long nextRightBytes = -1L;
				try {
					if (leftFile == null && rightFile == null) {
						error = "先选择两份导图，或把路径粘贴到输入框";
					}
					else if (leftFile != null && rightFile != null
					        && leftFile.getCanonicalPath().equals(rightFile.getCanonicalPath())) {
						error = "两侧是同一个文件，上次同步的版本没有取到，所以看不出差别。";
					}
					else {
						nextLeftBytes = leftFile != null && leftFile.isFile() ? leftFile.length() : -1L;
						nextRightBytes = rightFile != null && rightFile.isFile() ? rightFile.length() : -1L;
						outcome = diff(readSide(leftFile), readSide(rightFile));
					}
				}
				catch (Exception ex) {
					error = (ex.getMessage() == null ? "对比失败" : ex.getMessage()) + "。可以改用「按文本对比」。";
				}
				final String failure = error;
				final DiffOutcome ready = outcome;
				final long readyLeft = nextLeftBytes;
				final long readyRight = nextRightBytes;
				javax.swing.SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						if (generation != compareGeneration || !isDisplayable()) {
							return;
						}
						if (failure != null) {
							summary.setText(done.length() > 0 ? done + "。" + failure : failure);
							updateActionButtons();
							return;
						}
						leftBytes = readyLeft;
						rightBytes = readyRight;
						timeOnly = ready.timeOnly;
						allRows.addAll(ready.rows);
						publish();
						if (done.length() > 0) {
							summary.setText(done + "。" + summary.getText());
						}
						updateActionButtons();
					}
				});
			}
		}, "twigmark-map-compare").start();
	}

	private void publish() {
		model.setRowCount(0);
		table.clearSelection();
		final String kindFilter = String.valueOf(filterBox.getSelectedItem());
		final String query = searchField.getText().trim();
		int added = 0;
		int removed = 0;
		int moved = 0;
		int edited = 0;
		int matched = 0;
		for (int i = 0; i < allRows.size(); i++) {
			final Object[] row = (Object[]) allRows.get(i);
			final String kind = String.valueOf(row[0]);
			if ("新增".equals(kind)) {
				added++;
			}
			else if ("删除".equals(kind)) {
				removed++;
			}
			else if ("移动".equals(kind)) {
				moved++;
			}
			else {
				edited++;
			}
			if (!"全部".equals(kindFilter) && !kindFilter.equals(kind)) {
				continue;
			}
			if (query.length() > 0 && !contains(row, query)) {
				continue;
			}
			matched++;
			if (model.getRowCount() < 800) {
				model.addRow(new Object[] { row[0], row[1], row[2], row[3], "" });
			}
		}
		String text = "新增 " + added + "，删除 " + removed + "，移动 " + moved + "，内容变化 " + edited;
		if (query.length() > 0 || !"全部".equals(kindFilter)) {
			text += "。当前列出 " + matched + " 条";
		}
		if (matched > 800) {
			text += "。表中先显示前 800 条";
		}
		if (allRows.isEmpty()) {
			if (timeOnly > 0) {
				text = "文字、备注、链接、图标和结构没变。有 " + timeOnly + " 个节点只更新了保存时间";
			}
			else if (leftBytes >= 0 && rightBytes >= 0 && leftBytes != rightBytes) {
				text = "节点内容一致，但文件大小不同：上次 " + leftBytes + " 字节，现在 " + rightBytes + " 字节";
			}
			else {
				text = "两份导图的文字、备注、链接、图标和结构一致";
			}
		}
		else if (timeOnly > 0) {
			text += "。另有 " + timeOnly + " 个节点只更新了保存时间";
		}
		if (pendingNote.length() > 0) {
			text = pendingNote + " " + text;
		}
		summary.setText(text);
		if (model.getRowCount() > 0) {
			table.setRowSelectionInterval(0, 0);
		}
		else {
			showDetail();
		}
	}

	private void showDetail() {
		if (editingRight) {
			return;
		}
		final int row = table.getSelectedRow();
		if (row < 0) {
			leftDetail.setText("");
			rightDetail.setText("");
			updateActionButtons();
			return;
		}
		final String left = String.valueOf(table.getValueAt(row, 2));
		final String right = String.valueOf(table.getValueAt(row, 3));
		CompareTextHighlight.show(leftDetail, left, right, true);
		CompareTextHighlight.show(rightDetail, right, left, false);
		updateActionButtons();
	}

	private void beginRightEdit() {
		if (editingRight) {
			return;
		}
		final Object[] row = selectedRow();
		if (row == null) {
			summary.setText("先在表里选中一行");
			return;
		}
		final String kind = String.valueOf(row[0]);
		if (!"文字变化".equals(kind) && !"备注变化".equals(kind) && !"链接变化".equals(kind)) {
			summary.setText("这一处不能在右侧改，可以用回退或定位");
			return;
		}
		if (!currentIsRight()) {
			summary.setText("右侧不是当前文件，对调回来再改");
			return;
		}
		final File current = CompareActions.currentSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		if (current == null || !current.isFile()) {
			summary.setText("当前文件不在本机，不能改");
			return;
		}
		editingRight = true;
		editingKind = kind;
		editingId = String.valueOf(row[4]);
		editingOriginal = String.valueOf(row[3]);
		rightDetail.setEditable(true);
		rightDetail.setBackground(new Color(255, 251, 235));
		rightDetail.setText(editingOriginal);
		rightDetail.requestFocusInWindow();
		final int caret = rightDetail.getDocument().getLength();
		if (caret > 0) {
			rightDetail.setCaretPosition(caret);
		}
		summary.setText("改完后点击别处，或按 Ctrl+Enter 写回。按 Esc 取消");
	}

	private void commitRightEdit() {
		if (!editingRight || committingEdit) {
			return;
		}
		committingEdit = true;
		final String kind = editingKind;
		final String nodeId = editingId;
		final String original = editingOriginal;
		editingRight = false;
		rightDetail.setEditable(false);
		rightDetail.setBackground(Color.WHITE);
		String text = rightDetail.getText();
		if (text.endsWith("\r\n") && !original.endsWith("\r\n")) {
			text = text.substring(0, text.length() - 2);
		}
		else if ((text.endsWith("\n") || text.endsWith("\r")) && !original.endsWith("\n") && !original.endsWith("\r")) {
			text = text.substring(0, text.length() - 1);
		}
		try {
			if (text.equals(original)) {
				showDetail();
				return;
			}
			final File current = CompareActions.currentSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
			CompareActions.applyPlainText(current, nodeId, kind, text);
			pendingDone = "已经写回当前节点";
			runCompare();
		}
		catch (Exception ex) {
			summary.setText(ex.getMessage() == null ? "没有写回" : ex.getMessage());
			showDetail();
		}
		finally {
			committingEdit = false;
		}
	}

	private void cancelRightEdit() {
		if (!editingRight) {
			return;
		}
		editingRight = false;
		rightDetail.setEditable(false);
		rightDetail.setBackground(Color.WHITE);
		showDetail();
		summary.setText("已取消这次修改");
	}

	private JButton actionButton(final String text, final Runnable task) {
		final JButton button = new JButton(text);
		button.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				task.run();
			}
		});
		return button;
	}

	private void updateActionButtons() {
		if (revertFileButton == null) {
			return;
		}
		final File current = CompareActions.currentSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		final boolean currentExists = current != null && current.isFile();
		final File baseline = CompareActions.baselineSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		revertFileButton.setEnabled(currentExists && baseline != null && baseline.isFile());
		deleteFileButton.setEnabled(current != null && current.isFile());
		undoDeleteButton.setEnabled(current != null && !current.isFile() && baseline != null && baseline.isFile());
	}

	private boolean currentIsRight() {
		final File current = CompareActions.currentSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		final File right = CompareUi.fileFrom(rightField);
		return current != null && current == right;
	}

	private boolean currentFileExists() {
		final File current = CompareActions.currentSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		return current != null && current.isFile();
	}

	private String[] actionLabels(final String kind) {
		if (missingOnCurrent(kind)) {
			return new String[] { "加回来", "定位", "确认" };
		}
		if (addedOnCurrent(kind)) {
			return new String[] { "删掉", "定位", "确认" };
		}
		return new String[] { "回退", "定位", "确认" };
	}

	private String[] actionIds(final String kind) {
		if (missingOnCurrent(kind)) {
			return new String[] { "restore", "locate", "confirm" };
		}
		if (addedOnCurrent(kind)) {
			return new String[] { "delete", "locate", "confirm" };
		}
		return new String[] { "revert", "locate", "confirm" };
	}

	private boolean missingOnCurrent(final String kind) {
		return "删除".equals(kind) && currentIsRight() || "新增".equals(kind) && !currentIsRight();
	}

	private boolean addedOnCurrent(final String kind) {
		return "新增".equals(kind) && currentIsRight() || "删除".equals(kind) && !currentIsRight();
	}

	private int[] actionLefts(final String kind, final FontMetrics metrics, final int cellWidth) {
		final String[] labels = actionLabels(kind);
		final int[] lefts = new int[labels.length];
		int right = cellWidth - 6;
		for (int i = labels.length - 1; i >= 0; i--) {
			final int width = metrics.stringWidth(labels[i]) + 16;
			right -= width;
			lefts[i] = right;
			right -= 4;
		}
		return lefts;
	}

	private String actionAt(final int viewRow, final int localX, final int cellWidth) {
		final String kind = String.valueOf(table.getValueAt(viewRow, 0));
		final String[] labels = actionLabels(kind);
		final String[] ids = actionIds(kind);
		final int[] lefts = actionLefts(kind, table.getFontMetrics(table.getFont()), cellWidth);
		for (int i = 0; i < labels.length; i++) {
			final int width = table.getFontMetrics(table.getFont()).stringWidth(labels[i]) + 16;
			if (localX >= lefts[i] && localX <= lefts[i] + width) {
				if (!"confirm".equals(ids[i]) && !"locate".equals(ids[i]) && !currentFileExists()) {
					return null;
				}
				return ids[i];
			}
		}
		return null;
	}

	private final class ActionCellRenderer extends DefaultTableCellRenderer {
		private static final long serialVersionUID = 1L;

		public Component getTableCellRendererComponent(final JTable source, final Object value, final boolean isSelected,
		        final boolean hasFocus, final int row, final int column) {
			final JLabel label = (JLabel) super.getTableCellRendererComponent(source, "", isSelected, false, row, column);
			final String kind = String.valueOf(source.getValueAt(row, 0));
			final boolean enabled = currentFileExists();
			label.setText("");
			final Color background = isConfirmedViewRow(row) ? new Color(220, 252, 231) : label.getBackground();
			final ActionCell cell = new ActionCell(background, kind, enabled);
			cell.setFont(label.getFont());
			return cell;
		}
	}

	private final class ActionCell extends JPanel {
		private static final long serialVersionUID = 1L;
		private final String kind;
		private final boolean enabled;

		private ActionCell(final Color background, final String kind, final boolean enabled) {
			this.kind = kind;
			this.enabled = enabled;
			setOpaque(true);
			setBackground(background);
		}

		public void paintComponent(final Graphics g) {
			super.paintComponent(g);
			final FontMetrics metrics = g.getFontMetrics();
			final String[] labels = actionLabels(kind);
			final int[] lefts = actionLefts(kind, metrics, getWidth());
			final int top = Math.max(3, (getHeight() - 20) / 2);
			for (int i = 0; i < labels.length; i++) {
				final int width = metrics.stringWidth(labels[i]) + 16;
				final boolean buttonOn = enabled || "定位".equals(labels[i]) || "确认".equals(labels[i]);
				g.setColor(buttonOn ? new Color(37, 99, 235) : new Color(203, 213, 225));
				g.drawRect(lefts[i], top, width - 1, 19);
				g.setColor(buttonOn ? new Color(15, 23, 42) : new Color(148, 163, 184));
				g.drawString(labels[i], lefts[i] + 8, top + metrics.getAscent() + 2);
			}
		}
	}

	private void applyRow(final String action) {
		final Object[] row = selectedRow();
		if (row == null) {
			summary.setText("先在表里选中一行");
			return;
		}
		final String kind = String.valueOf(row[0]);
		final String nodeId = String.valueOf(row[4]);
		final File current = CompareActions.currentSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		final File baseline = CompareActions.baselineSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		if ("delete".equals(action)) {
			final int answer = JOptionPane.showConfirmDialog(this, "从当前导图删掉这个节点？", "删掉",
			        JOptionPane.OK_CANCEL_OPTION);
			if (answer != JOptionPane.OK_OPTION) {
				return;
			}
		}
		try {
			if ("restore".equals(action)) {
				CompareActions.restoreNode(baseline, current, nodeId);
				summary.setText("已经加回当前导图");
			}
			else if ("delete".equals(action)) {
				CompareActions.deleteNode(current, nodeId);
				summary.setText("已经从当前导图删掉");
			}
			else if ("revert".equals(action)) {
				CompareActions.revertNode(baseline, current, nodeId, kind);
				summary.setText("已经按上次同步回退这一处");
			}
			else if ("locate".equals(action)) {
				revealSelected();
				return;
			}
			else if ("confirm".equals(action)) {
				final String baselineText = currentIsRight() ? String.valueOf(row[2]) : String.valueOf(row[3]);
				final String currentText = currentIsRight() ? String.valueOf(row[3]) : String.valueOf(row[2]);
				CompareConfirmStore.remember(current, nodeId, kind, baselineText, currentText);
				table.repaint();
				summary.setText("已确认这一行，内容再变才会取消");
				return;
			}
			pendingDone = summary.getText();
			runCompare();
		}
		catch (Exception ex) {
			summary.setText(ex.getMessage() == null ? "没有改成" : ex.getMessage());
		}
	}

	private void applyFile(final String action) {
		final File current = CompareActions.currentSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		final File baseline = CompareActions.baselineSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		final String message = "revert".equals(action) ? "用上次同步的整份文件盖掉当前文件？"
		        : "delete".equals(action) ? "删除当前文件？" : "把上次同步的文件写回原来的位置？";
		if (JOptionPane.showConfirmDialog(this, message, "文件", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) {
			return;
		}
		try {
			if ("revert".equals(action)) {
				CompareActions.replaceFile(baseline, current);
				summary.setText("已经用上次同步的文件盖掉当前文件");
			}
			else if ("delete".equals(action)) {
				CompareActions.deleteFile(current);
				summary.setText("已经删除当前文件");
			}
			else {
				CompareActions.replaceFile(baseline, current);
				summary.setText("已经写回：" + current.getAbsolutePath());
			}
			pendingDone = summary.getText();
			runCompare();
		}
		catch (Exception ex) {
			summary.setText(ex.getMessage() == null ? "没有改成" : ex.getMessage());
		}
	}

	private Object[] selectedRow() {
		return rowAt(table.getSelectedRow());
	}

	private Object[] rowAt(final int viewRow) {
		if (viewRow < 0) {
			return null;
		}
		int seen = 0;
		for (int i = 0; i < allRows.size(); i++) {
			final Object[] row = (Object[]) allRows.get(i);
			if (!rowVisible(row)) {
				continue;
			}
			if (seen == viewRow) {
				return row;
			}
			seen++;
		}
		return null;
	}

	private boolean isConfirmedViewRow(final int viewRow) {
		final Object[] row = rowAt(viewRow);
		if (row == null) {
			return false;
		}
		final File current = CompareActions.currentSide(CompareUi.fileFrom(leftField), CompareUi.fileFrom(rightField));
		final String baselineText = currentIsRight() ? String.valueOf(row[2]) : String.valueOf(row[3]);
		final String currentText = currentIsRight() ? String.valueOf(row[3]) : String.valueOf(row[2]);
		return CompareConfirmStore.matches(current, String.valueOf(row[4]), String.valueOf(row[0]), baselineText,
		        currentText);
	}

	private void revealSelected() {
		final int viewRow = table.getSelectedRow();
		if (viewRow < 0) {
			summary.setText("先在表里选中一行");
			return;
		}
		String id = "";
		int seen = 0;
		for (int i = 0; i < allRows.size() && seen <= viewRow; i++) {
			final Object[] row = (Object[]) allRows.get(i);
			if (!rowVisible(row)) {
				continue;
			}
			if (seen == viewRow) {
				id = String.valueOf(row[4]);
				break;
			}
			seen++;
		}
		if (id.length() == 0 || id.startsWith("path:")) {
			summary.setText("这一行没有节点编号，不能定位");
			return;
		}
		final File target = workingCopy();
		if (target == null) {
			summary.setText("要定位的是本机上的导图，服务器副本不能直接打开");
			return;
		}
		try {
			openAndSelect(target, id);
		}
		catch (Exception ex) {
			summary.setText(ex.getMessage() == null ? "无法打开导图" : ex.getMessage());
		}
	}

	private boolean rowVisible(final Object[] row) {
		final String kindFilter = String.valueOf(filterBox.getSelectedItem());
		final String query = searchField.getText().trim();
		if (!"全部".equals(kindFilter) && !kindFilter.equals(String.valueOf(row[0]))) {
			return false;
		}
		return query.length() == 0 || contains(row, query);
	}

	private File workingCopy() {
		final File right = CompareUi.fileFrom(rightField);
		if (isWorkingMap(right)) {
			return right;
		}
		final File left = CompareUi.fileFrom(leftField);
		if (isWorkingMap(left)) {
			return left;
		}
		return null;
	}

	private static boolean isWorkingMap(final File file) {
		if (file == null || !file.isFile()) {
			return false;
		}
		final String name = file.getName().toLowerCase();
		if (!name.endsWith(".mm")) {
			return false;
		}
		final String tmp = System.getProperty("java.io.tmpdir");
		if (tmp == null) {
			return true;
		}
		final String tempPath = new File(tmp).getAbsolutePath();
		return !file.getAbsolutePath().startsWith(tempPath);
	}

	private static void openAndSelect(final File file, final String nodeId) throws Exception {
		final MapModel map = CompareActions.openMap(file);
		final NodeModel node = map.getNodeForID(nodeId);
		if (node == null) {
			throw new Exception("打开了导图，但没有找到这个节点");
		}
		Controller.getCurrentModeController().getMapController().select(node);
	}

	private static File currentMapFile() {
		try {
			final Controller controller = Controller.getCurrentController();
			if (controller == null) {
				return null;
			}
			final MapModel map = controller.getMap();
			return map == null ? null : map.getFile();
		}
		catch (Exception ex) {
			return null;
		}
	}

	private static boolean contains(final Object[] row, final String query) {
		for (int i = 0; i < 4; i++) {
			if (String.valueOf(row[i]).indexOf(query) >= 0) {
				return true;
			}
		}
		return false;
	}

	/**
	 * A short structural summary. Note text, links and attribute values are omitted so the
	 * caller can hand this to a model without private wording.
	 */
	public static String describeChanges(final File left, final File right) {
		try {
			final DiffOutcome outcome = diff(readSide(left), readSide(right));
			int added = 0;
			int removed = 0;
			int text = 0;
			int notes = 0;
			int other = 0;
			final StringBuilder samples = new StringBuilder();
			int shown = 0;
			for (int i = 0; i < outcome.rows.size(); i++) {
				final Object[] row = (Object[]) outcome.rows.get(i);
				final String kind = String.valueOf(row[0]);
				if ("新增".equals(kind)) {
					added++;
					shown = appendSample(samples, shown, "新增", String.valueOf(row[3]));
				}
				else if ("删除".equals(kind)) {
					removed++;
					shown = appendSample(samples, shown, "删除", String.valueOf(row[2]));
				}
				else if ("文字变化".equals(kind)) {
					text++;
					shown = appendSample(samples, shown, "文字", String.valueOf(row[3]));
				}
				else if ("备注变化".equals(kind)) {
					notes++;
				}
				else {
					other++;
				}
			}
			if (added == 0 && removed == 0 && text == 0 && notes == 0 && other == 0) {
				return outcome.timeOnly > 0 ? "只有保存时间变了，节点内容没有变" : "节点内容没有变化";
			}
			return "新增 " + added + "，删除 " + removed + "，文字 " + text + "，备注 " + notes + "，其他 " + other
			        + samples;
		}
		catch (Exception ex) {
			return "没有读出节点差异";
		}
	}

	private static int appendSample(final StringBuilder samples, final int shown, final String kind, final String text) {
		if (shown >= 6) {
			return shown;
		}
		final String safe = scrubSample(text);
		if (safe.length() == 0) {
			return shown;
		}
		samples.append("\n").append(kind).append(" ").append(safe);
		return shown + 1;
	}

	private static String scrubSample(final String text) {
		if (text == null) {
			return "";
		}
		String value = text.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
		final StringBuilder kept = new StringBuilder();
		int digits = 0;
		for (int i = 0; i < value.length(); i++) {
			final char c = value.charAt(i);
			if (c >= '0' && c <= '9') {
				digits++;
				continue;
			}
			if (digits > 0) {
				if (digits >= 2) {
					kept.append("若干");
				}
				else {
					kept.append(value.substring(i - digits, i));
				}
				digits = 0;
			}
			if (c == '<' || c == '>') {
				continue;
			}
			kept.append(c);
		}
		if (digits >= 2) {
			kept.append("若干");
		}
		else if (digits == 1) {
			kept.append(value.substring(value.length() - 1));
		}
		String result = kept.toString().replaceAll("\\s+", " ").trim();
		if (result.length() > 24) {
			result = result.substring(0, 24);
		}
		return result;
	}

	/** Added nodes, deleted nodes, and nodes whose content changed. {-1,-1,-1} if a file cannot be read. */
	public static int[] countNodeChanges(final File left, final File right) {
		try {
			final DiffOutcome outcome = diff(readSide(left), readSide(right));
			int added = 0;
			int removed = 0;
			final Set changed = new HashSet();
			for (int i = 0; i < outcome.rows.size(); i++) {
				final Object[] row = (Object[]) outcome.rows.get(i);
				final String kind = String.valueOf(row[0]);
				if ("新增".equals(kind)) {
					added++;
				}
				else if ("删除".equals(kind)) {
					removed++;
				}
				else {
					changed.add(String.valueOf(row[4]));
				}
			}
			return new int[] { added, removed, changed.size() };
		}
		catch (Exception ex) {
			return new int[] { -1, -1, -1 };
		}
	}

	private static DiffOutcome diff(final Map left, final Map right) {
		final List rows = new ArrayList();
		int timeOnly = 0;
		final Iterator leftIt = left.entrySet().iterator();
		while (leftIt.hasNext()) {
			final Map.Entry entry = (Map.Entry) leftIt.next();
			final MindNode a = (MindNode) entry.getValue();
			final MindNode b = (MindNode) right.get(entry.getKey());
			if (b == null) {
				rows.add(new Object[] { "删除", a.path, a.text, "", a.id });
			}
			else if (!contentEquals(a, b)) {
				if (!a.text.equals(b.text)) {
					rows.add(new Object[] { "文字变化", b.path, a.text, b.text, a.id });
				}
				if (!a.note.equals(b.note)) {
					rows.add(new Object[] { "备注变化", b.path, a.note, b.note, a.id });
				}
				if (!a.link.equals(b.link)) {
					rows.add(new Object[] { "链接变化", b.path, a.link, b.link, a.id });
				}
				if (!sameParent(a.parentId, b.parentId)) {
					rows.add(new Object[] { "移动", b.path, a.path, b.path, a.id });
				}
				if (!a.childIds.equals(b.childIds)) {
					rows.add(new Object[] { "顺序变化", b.path, a.childIds, b.childIds, a.id });
				}
				if (!a.icons.equals(b.icons)) {
					rows.add(new Object[] { "图标变化", b.path, a.icons, b.icons, a.id });
				}
				if (!a.folded.equals(b.folded)) {
					rows.add(new Object[] { "折叠变化", b.path, a.folded, b.folded, a.id });
				}
				if (!a.attrs.equals(b.attrs)) {
					rows.add(new Object[] { "属性变化", b.path, a.attrs, b.attrs, a.id });
				}
			}
			else if (a.modified.length() > 0 && !a.modified.equals(b.modified)) {
				timeOnly++;
			}
		}
		final Iterator rightIt = right.entrySet().iterator();
		while (rightIt.hasNext()) {
			final Map.Entry entry = (Map.Entry) rightIt.next();
			if (!left.containsKey(entry.getKey())) {
				final MindNode b = (MindNode) entry.getValue();
				rows.add(new Object[] { "新增", b.path, "", b.text, b.id });
			}
		}
		Collections.sort(rows, new Comparator() {
			public int compare(final Object a, final Object b) {
				final Object[] leftRow = (Object[]) a;
				final Object[] rightRow = (Object[]) b;
				final int kind = rank(String.valueOf(leftRow[0])) - rank(String.valueOf(rightRow[0]));
				if (kind != 0) {
					return kind;
				}
				return String.valueOf(leftRow[1]).compareTo(String.valueOf(rightRow[1]));
			}
		});
		return new DiffOutcome(rows, timeOnly);
	}

	private static boolean contentEquals(final MindNode a, final MindNode b) {
		return a.text.equals(b.text) && a.note.equals(b.note) && a.link.equals(b.link) && sameParent(a.parentId, b.parentId)
		        && a.childIds.equals(b.childIds) && a.icons.equals(b.icons) && a.folded.equals(b.folded)
		        && a.attrs.equals(b.attrs);
	}

	private static int rank(final String kind) {
		if ("删除".equals(kind)) {
			return 0;
		}
		if ("新增".equals(kind)) {
			return 1;
		}
		if ("移动".equals(kind)) {
			return 2;
		}
		if ("顺序变化".equals(kind)) {
			return 3;
		}
		if ("文字变化".equals(kind)) {
			return 4;
		}
		if ("备注变化".equals(kind)) {
			return 5;
		}
		if ("链接变化".equals(kind)) {
			return 6;
		}
		if ("图标变化".equals(kind)) {
			return 7;
		}
		if ("折叠变化".equals(kind)) {
			return 8;
		}
		if ("属性变化".equals(kind)) {
			return 9;
		}
		return 10;
	}

	private static boolean sameParent(final String left, final String right) {
		if (left == null || left.length() == 0) {
			return right == null || right.length() == 0;
		}
		return left.equals(right);
	}

	private static Map readSide(final File file) throws Exception {
		if (file == null || !file.isFile()) {
			return new HashMap();
		}
		return readMap(file);
	}

	private static Map readMap(final File file) throws Exception {
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		try {
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		}
		catch (Exception ignored) {
		}
		final DocumentBuilder builder = factory.newDocumentBuilder();
		final Element root = builder.parse(file).getDocumentElement();
		final Map nodes = new HashMap();
		final Node child = firstElement(root, "node");
		if (child instanceof Element) {
			walk((Element) child, "", "", nodes);
		}
		return nodes;
	}

	private static void walk(final Element element, final String parentPath, final String parentId, final Map nodes) {
		final String text = nodeText(element);
		final String path = parentPath.length() == 0 ? text : parentPath + " / " + text;
		String id = element.getAttribute("ID");
		if (id == null || id.length() == 0) {
			id = "path:" + path;
		}
		String link = element.getAttribute("LINK");
		if (link == null) {
			link = "";
		}
		final StringBuilder children = new StringBuilder();
		final StringBuilder icons = new StringBuilder();
		final List attrParts = new ArrayList();
		Node child = element.getFirstChild();
		while (child != null) {
			if (child instanceof Element) {
				final Element el = (Element) child;
				if ("node".equals(el.getNodeName())) {
					String childId = el.getAttribute("ID");
					if (childId == null || childId.length() == 0) {
						childId = "path";
					}
					if (children.length() > 0) {
						children.append(',');
					}
					children.append(childId);
					walk(el, path, id, nodes);
				}
				else if ("icon".equals(el.getNodeName())) {
					if (icons.length() > 0) {
						icons.append(',');
					}
					icons.append(el.getAttribute("BUILTIN"));
				}
				else if ("attribute".equals(el.getNodeName())) {
					attrParts.add(el.getAttribute("NAME") + "=" + el.getAttribute("VALUE"));
				}
			}
			child = child.getNextSibling();
		}
		Collections.sort(attrParts);
		final StringBuilder attrs = new StringBuilder();
		for (int i = 0; i < attrParts.size(); i++) {
			if (i > 0) {
				attrs.append('\n');
			}
			attrs.append(attrParts.get(i));
		}
		String folded = element.getAttribute("FOLDED");
		if (folded == null) {
			folded = "";
		}
		String modified = element.getAttribute("MODIFIED");
		if (modified == null) {
			modified = "";
		}
		nodes.put(id, new MindNode(id, parentId, path, text, noteOf(element), link, children.toString(), icons.toString(),
		        folded, attrs.toString(), modified));
	}

	private static String noteOf(final Element element) {
		Node child = element.getFirstChild();
		while (child != null) {
			if (child instanceof Element && "richcontent".equals(child.getNodeName())
			        && "NOTE".equals(((Element) child).getAttribute("TYPE"))) {
				return strip(textOf(child));
			}
			child = child.getNextSibling();
		}
		return "";
	}

	private static String textOf(final Node node) {
		final StringBuilder text = new StringBuilder();
		Node child = node.getFirstChild();
		while (child != null) {
			if (child.getNodeType() == Node.TEXT_NODE || child.getNodeType() == Node.CDATA_SECTION_NODE) {
				text.append(child.getNodeValue());
			}
			else {
				text.append(textOf(child));
			}
			child = child.getNextSibling();
		}
		return text.toString();
	}

	private static String strip(final String raw) {
		if (raw == null || raw.length() == 0) {
			return "";
		}
		return raw.replaceAll("<[^>]+>", " ").replace('\u00a0', ' ').replaceAll("\\s+", " ").trim();
	}

	private static String nodeText(final Element element) {
		final String text = element.getAttribute("TEXT");
		if (text != null && text.length() > 0) {
			return text;
		}
		return "(无标题)";
	}

	private static Node firstElement(final Element parent, final String name) {
		Node child = parent.getFirstChild();
		while (child != null) {
			if (child instanceof Element && name.equals(child.getNodeName())) {
				return child;
			}
			child = child.getNextSibling();
		}
		return null;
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

	private static final class DiffOutcome {
		final List rows;
		final int timeOnly;

		DiffOutcome(final List rows, final int timeOnly) {
			this.rows = rows;
			this.timeOnly = timeOnly;
		}
	}

	private static final class MindNode {
		final String id;
		final String parentId;
		final String path;
		final String text;
		final String note;
		final String link;
		final String childIds;
		final String icons;
		final String folded;
		final String attrs;
		final String modified;

		MindNode(final String id, final String parentId, final String path, final String text, final String note,
		        final String link, final String childIds, final String icons, final String folded, final String attrs,
		        final String modified) {
			this.id = id;
			this.parentId = parentId == null ? "" : parentId;
			this.path = path;
			this.text = text;
			this.note = note == null ? "" : note;
			this.link = link == null ? "" : link;
			this.childIds = childIds == null ? "" : childIds;
			this.icons = icons == null ? "" : icons;
			this.folded = folded == null ? "" : folded;
			this.attrs = attrs == null ? "" : attrs;
			this.modified = modified == null ? "" : modified;
		}
	}
}
