package org.freeplane.features.help;

import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import javax.swing.SwingUtilities;
import java.awt.datatransfer.DataFlavor;
import java.awt.dnd.DnDConstants;
import java.awt.dnd.DropTarget;
import java.awt.dnd.DropTargetAdapter;
import java.awt.dnd.DropTargetDropEvent;
import java.io.File;
import java.util.List;

import java.awt.FileDialog;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;

import org.freeplane.core.util.MindMapDataRootResolver;

/** Shared path fields for the compare windows. */
final class CompareUi {
	private CompareUi() {
	}

	static JPanel pathRow(final String label, final JTextField field, final JComponent trailing) {
		final JPanel row = new JPanel(new BorderLayout(8, 0));
		final JLabel name = new JLabel(label);
		name.setPreferredSize(new Dimension(88, 26));
		row.add(name, BorderLayout.WEST);
		field.setEditable(true);
		field.setToolTipText("可以直接粘贴完整路径，回车开始对比");
		installDrop(field);
		row.add(field, BorderLayout.CENTER);
		if (trailing != null) {
			row.add(trailing, BorderLayout.EAST);
		}
		return row;
	}

	static void setFile(final JTextField field, final File file, final String display) {
		field.putClientProperty("compare.file", file);
		field.putClientProperty("compare.display", display);
		field.setText(display == null ? "" : display);
		field.setToolTipText(file == null ? "可以直接粘贴完整路径，回车开始对比" : file.getAbsolutePath());
		SwingUtilities.invokeLater(new Runnable() {
			public void run() {
				final String text = field.getText();
				if (text.length() > 0) {
					field.setCaretPosition(text.length());
				}
			}
		});
	}

	static File fileFrom(final JTextField field) {
		final String text = field.getText().trim();
		if (text.length() == 0) {
			return null;
		}
		final Object display = field.getClientProperty("compare.display");
		final Object bound = field.getClientProperty("compare.file");
		if (bound instanceof File && display != null && display.equals(text)) {
			return (File) bound;
		}
		return new File(text);
	}

	static void choose(final Dialog owner, final JTextField field, final String pattern, final String title) {
		final FileDialog dialog = new FileDialog(owner, title, FileDialog.LOAD);
		File current = fileFrom(field);
		if (current != null && isTemp(current)) {
			current = null;
		}
		File dir = null;
		if (current != null) {
			dir = current.isDirectory() ? current : current.getParentFile();
		}
		if (dir == null || !dir.isDirectory()) {
			dir = MindMapDataRootResolver.getWorkingDirectory();
		}
		if (dir != null && dir.isDirectory()) {
			dialog.setDirectory(dir.getAbsolutePath());
		}
		if (current != null && current.isFile()) {
			dialog.setFile(current.getName());
		}
		else if (pattern != null && pattern.length() > 0) {
			dialog.setFile(pattern);
		}
		dialog.setVisible(true);
		if (dialog.getFile() == null || dialog.getDirectory() == null) {
			return;
		}
		final File picked = new File(dialog.getDirectory(), dialog.getFile());
		setFile(field, picked, picked.getAbsolutePath());
	}

	static boolean isTemporary(final File file) {
		return isTemp(file);
	}

	private static boolean isTemp(final File file) {
		final String tmp = System.getProperty("java.io.tmpdir");
		if (tmp == null) {
			return false;
		}
		return file.getAbsolutePath().startsWith(new File(tmp).getAbsolutePath());
	}

	private static void installDrop(final JTextField field) {
		new DropTarget(field, DnDConstants.ACTION_COPY, new DropTargetAdapter() {
			public void drop(final DropTargetDropEvent event) {
				try {
					if (!event.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) {
						event.rejectDrop();
						return;
					}
					event.acceptDrop(DnDConstants.ACTION_COPY);
					final List files = (List) event.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
					if (files != null && !files.isEmpty() && files.get(0) instanceof File) {
						final File file = (File) files.get(0);
						setFile(field, file, file.getAbsolutePath());
						event.dropComplete(true);
						return;
					}
					event.dropComplete(false);
				}
				catch (Exception ex) {
					event.dropComplete(false);
				}
			}
		}, true);
	}
}
