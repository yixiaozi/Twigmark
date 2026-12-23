package org.docear.plugin.core.ui.ribbons;

import java.awt.AWTEvent;
import java.awt.Cursor;
import java.net.URL;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Frame;
import java.awt.MouseInfo;
import java.awt.Point;
import java.awt.PointerInfo;
import java.awt.Rectangle;
import java.awt.Toolkit;
import java.awt.event.AWTEventListener;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JWindow;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.docear.plugin.core.auth.TwigmarkAuthClient;
import org.docear.plugin.core.auth.TwigmarkSyncSnapshot;
import org.freeplane.core.ui.components.UITools;
import org.freeplane.core.util.Compat;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.features.mode.Controller;
import org.freeplane.features.help.FileTextCompareDialog;
import org.freeplane.features.help.MindMapCompareDialog;
import org.pushingpixels.flamingo.api.common.JCommandButton;

/**
 * Hover list of files that differ from the last sync. A click opens the matching compare window.
 */
final class UncommittedFilesPopup {
	private static final int LIMIT = 200;
	private static final int ROW_HEIGHT = 30;
	private static final int MAX_POPUP_HEIGHT = 720;
	private static final int ACTION_WIDTH = 44;
	private static final Color LINK = new Color(0x1D, 0x4E, 0xD8);
	private JWindow window;
	private JList list;
	private JScrollPane filePane;
	private DefaultListModel model;
	private Map nodeByPath = new HashMap();
	private boolean nodeReady;
	private int hoverRow = -1;
	private boolean pointerOnFiles;
	private Component anchor;
	private TwigmarkSyncSnapshot.Delta delta = new TwigmarkSyncSnapshot.Delta(false, 0);
	private Timer hideTimer;
	private boolean busy;
	private boolean installed;
	/** Config rows stay hidden until the user clicks the section header. */
	private boolean configSectionExpanded;
	private java.util.Set unsynced = java.util.Collections.emptySet();

	void install(final Component band) {
		anchor = band;
		if (installed) {
			return;
		}
		installed = true;
		hideTimer = new Timer(280, new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				if (!busy && !inSafeZone()) {
					hide();
				}
			}
		});
		hideTimer.setRepeats(false);
		Toolkit.getDefaultToolkit().addAWTEventListener(new AWTEventListener() {
			public void eventDispatched(final AWTEvent event) {
				if (!(event instanceof MouseEvent) || anchor == null || !anchor.isShowing()) {
					return;
				}
				final MouseEvent mouse = (MouseEvent) event;
				final Component source = mouse.getComponent();
				if (mouse.getID() == MouseEvent.MOUSE_ENTERED || mouse.getID() == MouseEvent.MOUSE_MOVED) {
					if (inSafeZone()) {
						hideTimer.stop();
					}
					if (mouse.getID() == MouseEvent.MOUSE_ENTERED && onAnchor(source) && !onCommand(source)
					        && (window == null || !window.isVisible())) {
						SwingUtilities.invokeLater(new Runnable() {
							public void run() {
								show();
							}
						});
					}
				}
				else if (mouse.getID() == MouseEvent.MOUSE_EXITED) {
					if (!inSafeZone()) {
						hideTimer.restart();
					}
				}
				else if (mouse.getID() == MouseEvent.MOUSE_PRESSED && !inSafeZone()) {
					hide();
				}
			}
		}, AWTEvent.MOUSE_EVENT_MASK | AWTEvent.MOUSE_MOTION_EVENT_MASK);
	}

	void present() {
		if (anchor == null || !anchor.isShowing() || delta.changes.isEmpty()) {
			return;
		}
		if (hideTimer != null) {
			hideTimer.stop();
		}
		show();
	}

	/** Totals from the last node compare. Null until that compare has finished. */
	int[] nodeChangeTotal() {
		if (!nodeReady || nodeByPath == null) {
			return null;
		}
		int added = 0;
		int deleted = 0;
		int modified = 0;
		final Object[] values = nodeByPath.values().toArray();
		for (int i = 0; i < values.length; i++) {
			if (!(values[i] instanceof int[])) {
				continue;
			}
			final int[] count = (int[]) values[i];
			if (count.length < 3 || count[0] < 0) {
				continue;
			}
			added += count[0];
			deleted += count[1];
			modified += count[2];
		}
		return new int[] { added, deleted, modified };
	}

	void setUnsynced(final java.util.Set paths) {
		unsynced = paths == null ? java.util.Collections.emptySet() : paths;
		if (list != null) {
			list.repaint();
		}
	}

	void setDelta(final TwigmarkSyncSnapshot.Delta next) {
		delta = next == null ? new TwigmarkSyncSnapshot.Delta(false, 0) : next;
		if (window != null && window.isVisible()) {
			fill();
		}
	}

	private void show() {
		if (MindMapCompareDialog.isOpen() || FileTextCompareDialog.isOpen()) {
			hide();
			return;
		}
		if (anchor == null || !anchor.isShowing() || delta.changes.isEmpty() || !hasVisibleRows()) {
			hide();
			return;
		}
		ensureWindow();
		if (!window.isVisible()) {
			configSectionExpanded = false;
		}
		fill();
		final java.awt.Point point = anchor.getLocationOnScreen();
		final Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
		int x = point.x;
		int y = point.y + anchor.getHeight();
		final int width = window.getWidth();
		final int height = window.getHeight();
		if (x + width > screen.width) {
			x = Math.max(0, screen.width - width);
		}
		if (y + height > screen.height) {
			y = Math.max(0, point.y - height);
		}
		window.setLocation(x, y);
		window.setVisible(true);
	}

	private void hide() {
		busy = false;
		pointerOnFiles = false;
		hoverRow = -1;
		if (window != null) {
			window.setVisible(false);
		}
	}

	private void ensureWindow() {
		if (window != null) {
			return;
		}
		final Frame owner = UITools.getFrame();
		window = new JWindow(owner);
		model = new DefaultListModel();
		list = new JList(model);
		list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		list.setFixedCellHeight(ROW_HEIGHT);
		list.setBackground(Color.WHITE);
		list.setCellRenderer(new DefaultListCellRenderer() {
			private static final long serialVersionUID = 1L;

			public Component getListCellRendererComponent(final JList source, final Object value, final int index,
			        final boolean selected, final boolean focus) {
				final JPanel row = new JPanel(new BorderLayout(16, 0));
				row.setOpaque(true);
				final boolean header = !(value instanceof TwigmarkSyncSnapshot.Change);
				row.setBackground(header ? new Color(0xE5, 0xE5, 0xE5) : Color.WHITE);
				row.setBorder(BorderFactory.createCompoundBorder(
				        BorderFactory.createMatteBorder(0, 0, 1, 0, new Color(0xE0, 0xE0, 0xE0)),
				        BorderFactory.createEmptyBorder(0, 10, 0, 12)));
				final JLabel name = new JLabel(rowName(value));
				name.setOpaque(false);
				name.setForeground(header ? new Color(0x33, 0x41, 0x55) : Color.BLACK);
				if (header) {
					name.setFont(name.getFont().deriveFont(java.awt.Font.BOLD));
				}
				final JPanel actions = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.RIGHT, 8, 0));
				actions.setOpaque(false);
				if (value instanceof TwigmarkSyncSnapshot.Change) {
					final String counts = rowDetail(value);
					if (counts.length() > 0) {
						final JLabel detail = new JLabel(counts);
						detail.setOpaque(false);
						detail.setForeground(new Color(0x33, 0x41, 0x55));
						actions.add(detail);
					}
					actions.add(linkLabel("\u6253\u5f00"));
					actions.add(linkLabel("\u5bf9\u6bd4"));
				}
				else if (value instanceof SectionHeader && ((SectionHeader) value).collapsible) {
					final JLabel detail = new JLabel(rowDetail(value));
					detail.setOpaque(false);
					detail.setForeground(new Color(0x1E, 0x29, 0x3B));
					detail.setFont(detail.getFont().deriveFont(java.awt.Font.BOLD, 16f));
					actions.add(detail);
				}
				row.add(name, BorderLayout.CENTER);
				row.add(actions, BorderLayout.EAST);
				return row;
			}
		});
		list.addMouseMotionListener(new java.awt.event.MouseMotionAdapter() {
			public void mouseMoved(final java.awt.event.MouseEvent e) {
				int row = list.locationToIndex(e.getPoint());
				final Rectangle bounds = row < 0 ? null : list.getCellBounds(row, row);
				if (bounds == null || !bounds.contains(e.getPoint())) {
					row = -1;
				}
				if (row != hoverRow) {
					hoverRow = row;
					list.repaint();
				}
				final Object hovered = row >= 0 ? model.getElementAt(row) : null;
				final int action = hovered instanceof TwigmarkSyncSnapshot.Change ? actionAt(e.getPoint(), row) : 0;
				list.setCursor(action == 0 ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
				if (row >= 0 && model.getElementAt(row) instanceof TwigmarkSyncSnapshot.Change) {
					list.setToolTipText(((TwigmarkSyncSnapshot.Change) model.getElementAt(row)).toString());
				}
				else if (row >= 0 && model.getElementAt(row) instanceof SectionHeader
				        && ((SectionHeader) model.getElementAt(row)).collapsible) {
					list.setToolTipText(configSectionExpanded ? "点击折叠配置文件" : "点击展开配置文件");
				}
				else {
					list.setToolTipText(null);
				}
			}
		});
		list.addMouseListener(new java.awt.event.MouseAdapter() {
			public void mouseExited(final java.awt.event.MouseEvent e) {
				hoverRow = -1;
				list.repaint();
			}

			public void mouseClicked(final java.awt.event.MouseEvent e) {
				if (e.getClickCount() != 1 || busy) {
					return;
				}
				final int index = list.locationToIndex(e.getPoint());
				if (index < 0) {
					return;
				}
				final Object value = model.getElementAt(index);
				if (value instanceof SectionHeader && ((SectionHeader) value).collapsible) {
					configSectionExpanded = !configSectionExpanded;
					fill();
					return;
				}
				if (!(value instanceof TwigmarkSyncSnapshot.Change)) {
					return;
				}
				final int action = actionAt(e.getPoint(), index);
				if (action == 1) {
					openLocal((TwigmarkSyncSnapshot.Change) value);
				}
				else if (action == 2) {
					open((TwigmarkSyncSnapshot.Change) value);
				}
			}
		});
		final JPanel body = new JPanel(new BorderLayout());
		body.setBackground(Color.WHITE);
		body.setBorder(BorderFactory.createLineBorder(new Color(180, 180, 180)));
		filePane = new JScrollPane(list);
		filePane.setBorder(BorderFactory.createEmptyBorder(4, 0, 4, 0));
		body.add(filePane, BorderLayout.CENTER);
		window.getContentPane().add(body);
		window.setSize(980, 80);
	}

	void setNodeCounts(final Map counts) {
		nodeByPath = counts == null ? new HashMap() : counts;
		nodeReady = counts != null;
		if (window != null && window.isVisible()) {
			if (!hasVisibleRows()) {
				hide();
				return;
			}
			fill();
			final int rows = model.getSize();
			final int height = Math.min(MAX_POPUP_HEIGHT, 24 + Math.max(rows, 1) * ROW_HEIGHT);
			window.setSize(window.getWidth(), height);
		}
		else if (list != null) {
			list.repaint();
		}
	}

	/** Modified maps stay hidden when add, delete, and edit counts are all zero. */
	boolean unchangedNodeMap(final TwigmarkSyncSnapshot.Change change) {
		if (!nodeReady || change == null || change.directory || !"修改".equals(change.kind)) {
			return false;
		}
		if (change.path == null || !change.path.toLowerCase().endsWith(".mm")) {
			return false;
		}
		final int[] count = (int[]) nodeByPath.get(change.path);
		if (count == null || count.length < 3 || count[0] != 0 || count[1] != 0 || count[2] != 0) {
			return false;
		}
		return count.length < 4 || count[3] == 0;
	}

	private boolean hasVisibleRows() {
		for (int i = 0; i < delta.changes.size(); i++) {
			final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) delta.changes.get(i);
			if (!unchangedNodeMap(change)) {
				return true;
			}
		}
		return false;
	}

	private String rowName(final Object value) {
		if (value instanceof TwigmarkSyncSnapshot.Change) {
			final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) value;
			return "更名".equals(change.kind) ? change.label() : change.toString();
		}
		if (value instanceof SectionHeader) {
			return ((SectionHeader) value).title + "  " + ((SectionHeader) value).count;
		}
		return String.valueOf(value);
	}

	private String rowDetail(final Object value) {
		if (value instanceof SectionHeader) {
			final SectionHeader header = (SectionHeader) value;
			if (!header.collapsible) {
				return "";
			}
			return configSectionExpanded ? "-" : "+";
		}
		if (!(value instanceof TwigmarkSyncSnapshot.Change)) {
			return "";
		}
		final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) value;
		final String sync = unsynced.contains(change.path) ? "未同步" : "已同步";
		if (change.directory || !change.path.toLowerCase().endsWith(".mm")) {
			return sync;
		}
		if (!nodeReady) {
			return sync + "    …";
		}
		final int[] count = (int[]) nodeByPath.get(change.path);
		if (count == null) {
			return sync;
		}
		if (count.length > 3 && count[3] != 0 && count[0] == 0 && count[1] == 0 && count[2] == 0) {
			return sync + "    加密内容有变化";
		}
		return sync + "    新增 " + count[0] + "    删除 " + count[1] + "    修改 " + count[2];
	}

	private void fill() {
		if (model == null) {
			return;
		}
		model.clear();
		final java.util.List configs = new java.util.ArrayList();
		final java.util.List others = new java.util.ArrayList();
		for (int i = 0; i < delta.changes.size(); i++) {
			final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) delta.changes.get(i);
			if (unchangedNodeMap(change)) {
				continue;
			}
			if (isConfigPath(change.path)) {
				configs.add(change);
			}
			else {
				others.add(change);
			}
		}
		int shown = 0;
		int omitted = 0;
		final int[] configResult = addSection("配置文件", configs, shown, true);
		shown = configResult[0];
		omitted += configResult[1];
		final int[] otherResult = addSection("导图与其他文件", others, shown, false);
		shown = otherResult[0];
		omitted += otherResult[1];
		if (omitted > 0) {
			model.addElement("还有 " + omitted + " 个，这里先显示 " + shown + " 个");
		}
		final int rows = model.getSize();
		final int height = Math.min(MAX_POPUP_HEIGHT, 24 + Math.max(rows, 1) * ROW_HEIGHT);
		window.setSize(860, height);
	}

	/** @return shown file count, then files left out because of {@link #LIMIT}. */
	private int[] addSection(final String title, final java.util.List changes, final int alreadyShown,
	        final boolean collapsible) {
		if (changes.isEmpty()) {
			return new int[] { alreadyShown, 0 };
		}
		final boolean collapsed = collapsible && !configSectionExpanded;
		model.addElement(new SectionHeader(title, changes.size(), collapsible));
		if (collapsed) {
			return new int[] { alreadyShown, 0 };
		}
		if (alreadyShown >= LIMIT) {
			return new int[] { alreadyShown, changes.size() };
		}
		int shown = alreadyShown;
		int added = 0;
		for (int i = 0; i < changes.size() && shown < LIMIT; i++) {
			model.addElement(changes.get(i));
			shown++;
			added++;
		}
		return new int[] { shown, changes.size() - added };
	}

	private static final class SectionHeader {
		final String title;
		final int count;
		final boolean collapsible;

		SectionHeader(final String title, final int count, final boolean collapsible) {
			this.title = title;
			this.count = count;
			this.collapsible = collapsible;
		}

	}

	static boolean isConfigPath(final String path) {
		if (path == null) {
			return false;
		}
		final String normalized = path.replace('\\', '/');
		return normalized.startsWith(".data/") || ".data".equals(normalized);
	}

	private boolean onCommand(final Component component) {
		Component cursor = component;
		while (cursor != null && cursor != anchor) {
			if (cursor instanceof JCommandButton) {
				return true;
			}
			cursor = cursor.getParent();
		}
		return false;
	}

	private boolean onAnchor(final Component component) {
		return component != null && anchor != null
		        && (component == anchor || SwingUtilities.isDescendingFrom(component, anchor));
	}

	private boolean onFiles(final Component component) {
		return component != null && filePane != null
		        && (component == filePane || SwingUtilities.isDescendingFrom(component, filePane));
	}

	/** Band, the popup, and the gap between them. Moving across that gap must not close the list. */
	private boolean inSafeZone() {
		final PointerInfo info = MouseInfo.getPointerInfo();
		if (info == null) {
			return pointerOnFiles;
		}
		final Point pointer = info.getLocation();
		final Rectangle band = boundsOf(anchor);
		final Rectangle popup = window != null && window.isShowing() ? window.getBounds() : null;
		if (band != null && band.contains(pointer)) {
			return true;
		}
		if (popup != null && popup.contains(pointer)) {
			return true;
		}
		if (band == null || popup == null) {
			return false;
		}
		final int left = Math.min(band.x, popup.x) - 8;
		final int right = Math.max(band.x + band.width, popup.x + popup.width) + 8;
		final int top = Math.min(band.y, popup.y) - 6;
		final int bottom = Math.max(band.y + band.height, popup.y + popup.height) + 6;
		return pointer.x >= left && pointer.x <= right && pointer.y >= top && pointer.y <= bottom;
	}

	private static Rectangle boundsOf(final Component component) {
		if (component == null || !component.isShowing()) {
			return null;
		}
		final Point origin = component.getLocationOnScreen();
		return new Rectangle(origin.x, origin.y, component.getWidth(), component.getHeight());
	}

	private static JLabel linkLabel(final String text) {
		final JLabel label = new JLabel(text);
		label.setOpaque(false);
		label.setForeground(LINK);
		label.setFont(label.getFont().deriveFont(java.awt.Font.PLAIN, 13f));
		return label;
	}

	/** 1 = open, 2 = compare, 0 = elsewhere in the row. */
	private int actionAt(final Point point, final int index) {
		final Rectangle bounds = list.getCellBounds(index, index);
		if (bounds == null || !bounds.contains(point)) {
			return 0;
		}
		final int fromRight = bounds.x + bounds.width - point.x;
		if (fromRight <= 12 + ACTION_WIDTH) {
			return 2;
		}
		if (fromRight <= 12 + ACTION_WIDTH * 2 + 8) {
			return 1;
		}
		return 0;
	}

	private void openLocal(final TwigmarkSyncSnapshot.Change change) {
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		final File local = new File(root, change.path.replace('/', File.separatorChar));
		if (change.directory) {
			if (!local.isDirectory()) {
				JOptionPane.showMessageDialog(UITools.getFrame(), "本机没有这个目录：" + change.path, "打开",
				        JOptionPane.INFORMATION_MESSAGE);
				return;
			}
			hide();
			try {
				java.awt.Desktop.getDesktop().open(local);
			}
			catch (Exception ex) {
				JOptionPane.showMessageDialog(UITools.getFrame(),
				        ex.getMessage() == null ? "打不开这个目录" : ex.getMessage(), "打开", JOptionPane.WARNING_MESSAGE);
			}
			return;
		}
		if (!local.isFile()) {
			JOptionPane.showMessageDialog(UITools.getFrame(), "本机没有这份文件：" + change.path, "打开",
			        JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		hide();
		try {
			final URL url = Compat.fileToUrl(local);
			if (change.path.toLowerCase().endsWith(".mm")) {
				Controller.getCurrentModeController().getMapController().newMap(url);
			}
			else {
				Controller.getCurrentController().getViewController().openDocument(url);
			}
		}
		catch (Exception ex) {
			JOptionPane.showMessageDialog(UITools.getFrame(),
			        ex.getMessage() == null ? "打不开这份文件" : ex.getMessage(), "打开", JOptionPane.WARNING_MESSAGE);
		}
	}

	private int openGeneration;

	private void open(final TwigmarkSyncSnapshot.Change change) {
		if (change.directory) {
			JOptionPane.showMessageDialog(UITools.getFrame(),
			        "目录从「" + change.fromPath + "」改名为「" + change.path + "」。里面的文件收成这一条，没有逐个对比。",
			        "更名", JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		busy = true;
		hideTimer.stop();
		hide();
		final int generation = ++openGeneration;
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		final File local = new File(root, change.path.replace('/', File.separatorChar));
		final String basePath = change.fromPath.length() > 0 ? change.fromPath : change.path;
		final Frame frame = UITools.getFrame();
		finish(frame, change, null, local, "正在读取上次同步…");
		if (!TwigmarkAuthClient.isSignedIn()) {
			finish(frame, change, null, local, "还没有登录，看不到上次同步的版本。路径可以直接粘贴。");
			return;
		}
		new Thread(new Runnable() {
			public void run() {
				File serverCopy = null;
				String error = null;
				try {
					if (!"新增".equals(change.kind)) {
						serverCopy = new TwigmarkAuthClient().materializeCommitted(basePath);
					}
				}
				catch (Exception ex) {
					error = ex.getMessage() == null ? "取不到服务器上的版本" : ex.getMessage();
				}
				final File base = serverCopy;
				final String failure = error;
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						if (generation != openGeneration) {
							return;
						}
						String note = failure;
						if (note == null && base == null) {
							note = "服务器上还没有这份文件，右侧是当前内容。";
						}
						else if (note == null && !local.isFile()) {
							note = "本机已经没有这份文件，左侧是上次同步的内容。";
						}
						finish(frame, change, base, local, note);
					}
				});
			}
		}, "twigmark-file-diff").start();
	}

	private void finish(final Frame frame, final TwigmarkSyncSnapshot.Change change, final File left, final File right,
	        final String note) {
		busy = false;
		hide();
		final boolean mindMap = change.path.toLowerCase().endsWith(".mm");
		if (mindMap) {
			MindMapCompareDialog.showPrepared(frame, left, right, change.path,
			        right == null ? "" : right.getAbsolutePath(), "上次同步", "当前文件", note);
		}
		else {
			FileTextCompareDialog.showPrepared(frame, left, right, change.path,
			        right == null ? "" : right.getAbsolutePath(), "上次同步", "当前文件", note);
		}
	}
}
