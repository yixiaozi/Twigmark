package org.freeplane.features.help;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.Frame;
import java.io.File;
import java.nio.charset.Charset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import java.awt.Component;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.SwingUtilities;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.DefaultTableModel;

/** Lets the user settle nodes that both the local map and the server changed. */
public final class MindMapMergeDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	private static MindMapMergeDialog openDialog;

	private final MindMapThreeWayMerge.PendingMerge pending;
	private final DefaultTableModel model = new DefaultTableModel(new Object[] { "节点", "本地", "服务器", "差异", "采用" }, 0) {
		private static final long serialVersionUID = 1L;

		public boolean isCellEditable(final int row, final int column) {
			return false;
		}
	};
	private final JTable table = new JTable(model);
	private final Map choices = new HashMap();

	private MindMapMergeDialog(final Frame owner, final MindMapThreeWayMerge.PendingMerge pending) {
		super(owner, "合并导图：" + pending.path, false);
		this.pending = pending;
		for (int i = 0; i < pending.conflicts.size(); i++) {
			final MindMapThreeWayMerge.Conflict conflict = (MindMapThreeWayMerge.Conflict) pending.conflicts.get(i);
			choices.put(conflict.nodeId, MindMapThreeWayMerge.LOCAL);
			model.addRow(new Object[] { conflict.nodeId, conflict.localText, conflict.remoteText, conflict.detail, "本地" });
		}
		table.setRowHeight(24);
		table.setDefaultRenderer(Object.class, new DefaultTableCellRenderer() {
			private static final long serialVersionUID = 1L;

			public Component getTableCellRendererComponent(final JTable owner, final Object value, final boolean selected,
			        final boolean focused, final int row, final int column) {
				final Component cell = super.getTableCellRendererComponent(owner, value, selected, focused, row, column);
				final String text = value == null ? "" : String.valueOf(value);
				setToolTipText(text.length() == 0 ? null : text);
				return cell;
			}
		});
		table.getColumnModel().getColumn(1).setPreferredWidth(260);
		table.getColumnModel().getColumn(2).setPreferredWidth(260);
		final JLabel hint = new JLabel("这些节点两边都改过，而且改得不一样。文字被截断时，把鼠标放上去可看全文。写入前会备份当前文件。");
		hint.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 10));
		final JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
		buttons.add(choiceButton("用本地", MindMapThreeWayMerge.LOCAL, "本地"));
		buttons.add(choiceButton("用服务器", MindMapThreeWayMerge.REMOTE, "服务器"));
		buttons.add(choiceButton("两段都留", MindMapThreeWayMerge.BOTH, "两段都留"));
		final JButton write = new JButton("写入合并结果");
		write.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				writeMerged();
			}
		});
		buttons.add(write);
		getContentPane().add(hint, BorderLayout.NORTH);
		getContentPane().add(new JScrollPane(table), BorderLayout.CENTER);
		getContentPane().add(buttons, BorderLayout.SOUTH);
		setSize(980, 460);
		setLocationRelativeTo(owner);
	}

	public static void showPending(final Frame owner) {
		final List items = MindMapThreeWayMerge.takePending();
		if (items.isEmpty()) {
			return;
		}
		SwingUtilities.invokeLater(new Runnable() {
			public void run() {
				showNext(owner, items, 0);
			}
		});
	}

	private static void showNext(final Frame owner, final List items, final int index) {
		if (index >= items.size()) {
			return;
		}
		if (openDialog != null && openDialog.isDisplayable()) {
			for (int i = index; i < items.size(); i++) {
				MindMapThreeWayMerge.rememberPending((MindMapThreeWayMerge.PendingMerge) items.get(i));
			}
			openDialog.toFront();
			return;
		}
		final MindMapThreeWayMerge.PendingMerge pending = (MindMapThreeWayMerge.PendingMerge) items.get(index);
		openDialog = new MindMapMergeDialog(owner, pending);
		openDialog.addWindowListener(new java.awt.event.WindowAdapter() {
			public void windowClosed(final java.awt.event.WindowEvent e) {
				openDialog = null;
				showNext(owner, items, index + 1);
			}
		});
		openDialog.setVisible(true);
	}

	private JButton choiceButton(final String label, final String choice, final String shown) {
		final JButton button = new JButton(label);
		button.addActionListener(new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				final int row = table.getSelectedRow();
				if (row < 0) {
					return;
				}
				final MindMapThreeWayMerge.Conflict conflict = (MindMapThreeWayMerge.Conflict) pending.conflicts.get(row);
				if (MindMapThreeWayMerge.BOTH.equals(choice) && !conflict.bothPresent) {
					JOptionPane.showMessageDialog(MindMapMergeDialog.this, "这一边已经没有这个节点，只能选留下或去掉。");
					return;
				}
				choices.put(conflict.nodeId, choice);
				model.setValueAt(shown, row, 4);
			}
		});
		return button;
	}

	private void writeMerged() {
		try {
			final MindMapThreeWayMerge.Result result = MindMapThreeWayMerge.merge(pending.baseFile, pending.localFile,
			        pending.remoteFile, choices);
			if (result.xml == null) {
				throw new Exception("没有生成合并后的导图");
			}
			SyncFileRestore.backup(pending.localFile);
			SyncFileRestore.replace(pending.localFile, result.xml.getBytes(Charset.forName("UTF-8")));
			MindMapThreeWayMerge.markResolved(pending.localFile, pending.remoteFile);
			dispose();
		}
		catch (Exception ex) {
			JOptionPane.showMessageDialog(this, ex.getMessage() == null ? "没有写入" : ex.getMessage());
		}
	}
}
