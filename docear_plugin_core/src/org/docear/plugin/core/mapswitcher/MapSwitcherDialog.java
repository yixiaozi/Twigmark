package org.docear.plugin.core.mapswitcher;

import org.freeplane.core.ui.theme.DocearUiTheme;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Frame;
import java.awt.GraphicsEnvironment;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.util.ArrayList;
import java.util.List;

import javax.swing.AbstractAction;
import javax.swing.BorderFactory;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.border.EmptyBorder;

import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.TextUtils;
import org.freeplane.features.mode.Controller;
import org.freeplane.features.ui.IDocumentTabView;
import org.freeplane.features.ui.IMapViewManager;
import org.freeplane.main.application.DocumentTabSupport;
import org.freeplane.main.application.MapViewTabOrder;
import org.freeplane.view.swing.map.MapView;

/**
 * Alt+Space overlay: compact open-tab switcher (mind maps + report tabs)
 * with ←→/↑↓, Enter, Delete.
 */
final class MapSwitcherDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	private static MapSwitcherDialog current;
	private static long closedAt;

	private static final Color PANEL = DocearUiTheme.CANVAS;
	private static final Color TEXT = DocearUiTheme.TEXT;
	private static final Color MUTED = DocearUiTheme.TEXT_MUTED;
	private static final Color CARD = DocearUiTheme.SURFACE;
	private static final Color CARD_BORDER = DocearUiTheme.HAIRLINE;
	private static final Color SELECTED_BG = DocearUiTheme.ACCENT_WASH;
	private static final Color SELECTED_BORDER = DocearUiTheme.ACCENT_DEEP;
	private static final Color HAIRLINE = DocearUiTheme.HAIRLINE;

	private static final int CARD_H_GAP = 6;
	private static final int CARD_V_GAP = 6;
	private static final int CARD_HEIGHT = 34;
	private static final int CARD_MIN_WIDTH = 64;
	private static final int CARD_MAX_WIDTH = 140;
	private static final int DIALOG_MAX_WIDTH = 920;

	private final JPanel strip = new JPanel(new FlowLayout(FlowLayout.CENTER, CARD_H_GAP, CARD_V_GAP));
	private final JLabel hintLabel = new JLabel(" ");
	private final List entries = new ArrayList();
	private int selectedIndex;
	private boolean closing;
	/** Columns in the first wrapped row; recomputed after layout. */
	private int columnsPerRow = 1;
	private KeyEventDispatcher keyDispatcher;

	MapSwitcherDialog() {
		super(ownerFrame(), "", false);
		setUndecorated(true);
		setAlwaysOnTop(true);
		setFocusable(true);
		setFocusableWindowState(true);
		setAutoRequestFocus(true);
		setBackground(Color.WHITE);
		buildUi();
		installKeyDispatcher();
		setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		getRootPane().setOpaque(true);
		getRootPane().setBackground(Color.WHITE);
		getRootPane().setBorder(BorderFactory.createCompoundBorder(
		        BorderFactory.createLineBorder(new Color(0x64, 0x74, 0x8B), 1),
		        BorderFactory.createLineBorder(Color.WHITE, 2)));
		org.docear.plugin.core.ui.FloatingPanelDismiss.install(this, MapSwitcherAction.KEY);
		addWindowListener(new WindowAdapter() {
			@Override
			public void windowOpened(final WindowEvent e) {
				centerOnPointerScreen();
				focusRoot();
			}

			@Override
			public void windowClosed(final WindowEvent e) {
				closedAt = System.currentTimeMillis();
				removeKeyDispatcher();
				if (current == MapSwitcherDialog.this) {
					current = null;
				}
			}
		});
	}

	private void buildUi() {
		final JPanel root = new JPanel(new BorderLayout(0, 0));
		root.setOpaque(true);
		root.setBackground(Color.WHITE);
		root.setBorder(new EmptyBorder(10, 12, 8, 12));

		final JLabel title = new JLabel(TextUtils.getText("MapSwitcher.title"));
		title.setFont(preferUiFont(12f));
		title.setForeground(TEXT);
		title.setBorder(BorderFactory.createCompoundBorder(
		        BorderFactory.createMatteBorder(0, 0, 1, 0, HAIRLINE),
		        new EmptyBorder(0, 2, 8, 2)));

		strip.setOpaque(false);
		strip.setBorder(new EmptyBorder(0, 0, 2, 0));

		hintLabel.setFont(preferUiFont(11f));
		hintLabel.setForeground(MUTED);
		hintLabel.setBorder(BorderFactory.createCompoundBorder(
		        BorderFactory.createMatteBorder(1, 0, 0, 0, HAIRLINE),
		        new EmptyBorder(8, 2, 0, 2)));
		hintLabel.setText(TextUtils.getText("MapSwitcher.hint"));

		root.add(title, BorderLayout.NORTH);
		root.add(strip, BorderLayout.CENTER);
		root.add(hintLabel, BorderLayout.SOUTH);
		setContentPane(root);

		bindKey(KeyEvent.VK_ESCAPE, "mapswitch.cancel", new Runnable() {
			public void run() {
				dispose();
			}
		});
		bindKey(KeyEvent.VK_LEFT, "mapswitch.left", new Runnable() {
			public void run() {
				moveSelection(-1);
			}
		});
		bindKey(KeyEvent.VK_RIGHT, "mapswitch.right", new Runnable() {
			public void run() {
				moveSelection(1);
			}
		});
		bindKey(KeyEvent.VK_UP, "mapswitch.up", new Runnable() {
			public void run() {
				moveVertical(-1);
			}
		});
		bindKey(KeyEvent.VK_DOWN, "mapswitch.down", new Runnable() {
			public void run() {
				moveVertical(1);
			}
		});
		bindKey(KeyEvent.VK_ENTER, "mapswitch.open", new Runnable() {
			public void run() {
				activateSelected();
			}
		});
		bindKey(KeyEvent.VK_DELETE, "mapswitch.close", new Runnable() {
			public void run() {
				closeSelected();
			}
		});
		bindKey(KeyEvent.VK_BACK_SPACE, "mapswitch.close", new Runnable() {
			public void run() {
				closeSelected();
			}
		});
		getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(
		        KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, KeyEvent.ALT_DOWN_MASK), "mapswitch.right");
	}

	private static Frame ownerFrame() {
		try {
			final Controller controller = Controller.getCurrentController();
			if (controller != null && controller.getViewController() != null) {
				return controller.getViewController().getFrame();
			}
		}
		catch (Exception ignored) {
		}
		return null;
	}

	private void installKeyDispatcher() {
		keyDispatcher = new KeyEventDispatcher() {
			public boolean dispatchKeyEvent(final KeyEvent e) {
				if (!switcherOwnsInput()) {
					return false;
				}
				if (!isSwitcherKey(e)) {
					return false;
				}
				if (e.getID() == KeyEvent.KEY_PRESSED) {
					handleSwitcherKey(e.getKeyCode());
				}
				e.consume();
				return true;
			}
		};
		KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(keyDispatcher);
	}

	private void removeKeyDispatcher() {
		if (keyDispatcher != null) {
			KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(keyDispatcher);
			keyDispatcher = null;
		}
	}

	/** The panel stays in charge while it is open, even if the main window took focus. */
	private boolean switcherOwnsInput() {
		if (closing || !isShowing()) {
			return false;
		}
		final Window active = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
		return active == null || active == this || active == getOwner();
	}

	private static boolean isSwitcherKey(final KeyEvent e) {
		final int code = e.getKeyCode();
		return code == KeyEvent.VK_LEFT || code == KeyEvent.VK_RIGHT || code == KeyEvent.VK_UP
		        || code == KeyEvent.VK_DOWN || code == KeyEvent.VK_ENTER || code == KeyEvent.VK_DELETE
		        || code == KeyEvent.VK_BACK_SPACE || code == KeyEvent.VK_ESCAPE;
	}

	private void handleSwitcherKey(final int code) {
		if (code == KeyEvent.VK_LEFT) {
			moveSelection(-1);
		}
		else if (code == KeyEvent.VK_RIGHT) {
			moveSelection(1);
		}
		else if (code == KeyEvent.VK_UP) {
			moveVertical(-1);
		}
		else if (code == KeyEvent.VK_DOWN) {
			moveVertical(1);
		}
		else if (code == KeyEvent.VK_ENTER) {
			activateSelected();
		}
		else if (code == KeyEvent.VK_DELETE || code == KeyEvent.VK_BACK_SPACE) {
			closeSelected();
		}
		else if (code == KeyEvent.VK_ESCAPE) {
			dispose();
		}
	}

	private void bindKey(final int keyCode, final String name, final Runnable action) {
		getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(keyCode, 0), name);
		getRootPane().getActionMap().put(name, new AbstractAction() {
			private static final long serialVersionUID = 1L;

			public void actionPerformed(final ActionEvent e) {
				action.run();
			}
		});
	}

	private void reload(final int preferIndex) {
		reload(preferIndex, false);
	}

	private void reload(final int preferIndex, final boolean afterClose) {
		entries.clear();
		strip.removeAll();
		final Controller controller = Controller.getCurrentController();
		if (controller == null || controller.getMapViewManager() == null) {
			packAndLayout();
			return;
		}
		final IMapViewManager manager = controller.getMapViewManager();
		final Component activeMap = manager.getMapViewComponent();
		final IDocumentTabView activeDoc = DocumentTabSupport.getActiveDocumentView();
		int activeIndex = 0;

		List tabKeys = MapViewTabOrder.getVisibleTabKeysInOrder();
		if (tabKeys == null || tabKeys.isEmpty()) {
			tabKeys = MapViewTabOrder.getAllTabKeysInOrder();
		}
		if (tabKeys != null) {
			for (int i = 0; i < tabKeys.size(); i++) {
				final Object keyObj = tabKeys.get(i);
				if (!(keyObj instanceof Component)) {
					continue;
				}
				final Component tabKey = (Component) keyObj;
				final Entry entry = entryForTabKey(tabKey, activeMap, activeDoc);
				if (entry == null) {
					continue;
				}
				entries.add(entry);
				if (entry.active) {
					activeIndex = entries.size() - 1;
				}
			}
		}
		// Fallback when tab strip not ready: maps only.
		if (entries.isEmpty()) {
			final List views = manager.getMapViewVector();
			for (int i = 0; i < views.size(); i++) {
				final Object view = views.get(i);
				if (!(view instanceof MapView)) {
					continue;
				}
				final MapView mapView = (MapView) view;
				final String name = mapView.getName();
				if (name == null || name.length() == 0) {
					continue;
				}
				final boolean active = activeDoc == null && mapView == activeMap;
				entries.add(new Entry(mapView, formatMapTitle(name), active));
				if (active) {
					activeIndex = entries.size() - 1;
				}
			}
		}

		if (entries.isEmpty()) {
			final JLabel empty = new JLabel(TextUtils.getText("MapSwitcher.empty"));
			empty.setFont(preferUiFont(13f));
			empty.setForeground(MUTED);
			strip.add(empty);
			selectedIndex = 0;
			columnsPerRow = 1;
			packAndLayout();
			return;
		}
		if (afterClose) {
			selectedIndex = preferIndex;
			if (selectedIndex >= entries.size()) {
				selectedIndex = entries.size() - 1;
			}
			if (selectedIndex < 0) {
				selectedIndex = 0;
			}
		}
		else if (preferIndex >= 0 && preferIndex < entries.size()) {
			selectedIndex = preferIndex;
		}
		else if (entries.size() > 1) {
			selectedIndex = (activeIndex + 1) % entries.size();
		}
		else {
			selectedIndex = activeIndex;
		}
		rebuildCards();
		packAndLayout();
	}

	private static Entry entryForTabKey(final Component tabKey, final Component activeMap,
	        final IDocumentTabView activeDoc) {
		if (tabKey instanceof IDocumentTabView) {
			final IDocumentTabView doc = (IDocumentTabView) tabKey;
			final String title = doc.getTabTitle();
			if (title == null || title.length() == 0) {
				return null;
			}
			return new Entry(tabKey, pinnedTitle(tabKey, title), activeDoc == doc);
		}
		if (tabKey instanceof MapView) {
			final MapView mapView = (MapView) tabKey;
			final String name = mapView.getName();
			if (name == null || name.length() == 0) {
				return null;
			}
			final boolean active = activeDoc == null && mapView == activeMap;
			return new Entry(mapView, pinnedTitle(mapView, formatMapTitle(name)), active);
		}
		return null;
	}

	private void rebuildCards() {
		strip.removeAll();
		final Font nameFont = preferUiFont(12f);
		final FontMetrics metrics = getFontMetrics(nameFont);
		for (int i = 0; i < entries.size(); i++) {
			final Entry entry = (Entry) entries.get(i);
			final int index = i;
			final boolean selected = i == selectedIndex;
			final JPanel card = new JPanel(new BorderLayout(0, 0));
			card.setOpaque(true);
			card.setBackground(selected ? SELECTED_BG : CARD);
			card.setBorder(BorderFactory.createCompoundBorder(
			        BorderFactory.createLineBorder(selected ? SELECTED_BORDER : CARD_BORDER, selected ? 2 : 1),
			        new EmptyBorder(4, 8, 4, 8)));

			final String labelText = entry.active ? entry.title + " ·" : entry.title;
			final JLabel name = new JLabel(labelText, SwingConstants.CENTER);
			name.setFont(nameFont);
			name.setForeground(selected ? SELECTED_BORDER : TEXT);
			card.add(name, BorderLayout.CENTER);

			int textW = metrics.stringWidth(labelText) + 20;
			if (textW < CARD_MIN_WIDTH) {
				textW = CARD_MIN_WIDTH;
			}
			if (textW > CARD_MAX_WIDTH) {
				textW = CARD_MAX_WIDTH;
				name.setToolTipText(entry.title);
			}
			card.setPreferredSize(new Dimension(textW, CARD_HEIGHT));

			card.addMouseListener(new MouseAdapter() {
				@Override
				public void mouseClicked(final MouseEvent e) {
					selectedIndex = index;
					rebuildCards();
					packAndLayout();
					if (e.getClickCount() >= 2) {
						activateSelected();
					}
				}
			});
			strip.add(card);
		}
		strip.revalidate();
		strip.repaint();
	}

	private void moveSelection(final int delta) {
		if (entries.isEmpty()) {
			return;
		}
		final int size = entries.size();
		selectedIndex = ((selectedIndex + delta) % size + size) % size;
		rebuildCards();
		packAndLayout();
	}

	private void moveVertical(final int rowDelta) {
		if (entries.isEmpty()) {
			return;
		}
		validate();
		strip.doLayout();
		final int count = Math.min(entries.size(), strip.getComponentCount());
		if (count <= 1 || selectedIndex < 0 || selectedIndex >= count) {
			return;
		}
		final Rectangle current = strip.getComponent(selectedIndex).getBounds();
		final int currentMidX = current.x + current.width / 2;
		final int currentMidY = current.y + current.height / 2;
		int best = nearestInDirection(count, currentMidX, currentMidY, rowDelta);
		if (best < 0) {
			best = nearestWrapped(count, currentMidX, rowDelta);
		}
		if (best < 0 || best == selectedIndex) {
			return;
		}
		selectedIndex = best;
		rebuildCards();
		packAndLayout();
	}

	private int nearestInDirection(final int count, final int currentMidX, final int currentMidY, final int rowDelta) {
		int best = -1;
		int bestScore = Integer.MAX_VALUE;
		for (int i = 0; i < count; i++) {
			if (i == selectedIndex) {
				continue;
			}
			final Rectangle bounds = strip.getComponent(i).getBounds();
			final int midY = bounds.y + bounds.height / 2;
			if (rowDelta > 0 && midY <= currentMidY + 2) {
				continue;
			}
			if (rowDelta < 0 && midY >= currentMidY - 2) {
				continue;
			}
			final int dy = Math.abs(midY - currentMidY);
			final int dx = Math.abs(bounds.x + bounds.width / 2 - currentMidX);
			final int score = dy * 10000 + dx;
			if (score < bestScore) {
				bestScore = score;
				best = i;
			}
		}
		return best;
	}

	private int nearestWrapped(final int count, final int currentMidX, final int rowDelta) {
		int edgeY = rowDelta > 0 ? Integer.MAX_VALUE : Integer.MIN_VALUE;
		for (int i = 0; i < count; i++) {
			final Rectangle bounds = strip.getComponent(i).getBounds();
			final int midY = bounds.y + bounds.height / 2;
			if (rowDelta > 0) {
				edgeY = Math.min(edgeY, midY);
			}
			else {
				edgeY = Math.max(edgeY, midY);
			}
		}
		int best = -1;
		int bestDx = Integer.MAX_VALUE;
		for (int i = 0; i < count; i++) {
			final Rectangle bounds = strip.getComponent(i).getBounds();
			final int midY = bounds.y + bounds.height / 2;
			if (Math.abs(midY - edgeY) > 2) {
				continue;
			}
			final int dx = Math.abs(bounds.x + bounds.width / 2 - currentMidX);
			if (dx < bestDx) {
				bestDx = dx;
				best = i;
			}
		}
		return best;
	}

	private void refreshColumnsPerRow() {
		final int count = strip.getComponentCount();
		if (count <= 1) {
			columnsPerRow = Math.max(1, count);
			return;
		}
		final int firstY = strip.getComponent(0).getY();
		int cols = 0;
		for (int i = 0; i < count; i++) {
			if (Math.abs(strip.getComponent(i).getY() - firstY) <= 2) {
				cols++;
			}
			else {
				break;
			}
		}
		columnsPerRow = Math.max(1, cols);
	}

	private void activateSelected() {
		if (closing || entries.isEmpty() || selectedIndex < 0 || selectedIndex >= entries.size()) {
			dispose();
			return;
		}
		final Entry entry = (Entry) entries.get(selectedIndex);
		closing = true;
		try {
			activateEntry(entry);
		}
		catch (Exception e) {
			LogUtils.warn("MapSwitcher: could not switch to " + entry.title, e);
		}
		finally {
			dispose();
		}
	}

	private void activateEntry(final Entry entry) {
		final Controller controller = Controller.getCurrentController();
		if (controller == null) {
			return;
		}
		final IMapViewManager manager = controller.getMapViewManager();
		if (entry.tabKey instanceof IDocumentTabView) {
			final IDocumentTabView doc = (IDocumentTabView) entry.tabKey;
			DocumentTabSupport.openDocumentTab(doc);
			DocumentTabSupport.selectDocumentTab(doc);
			return;
		}
		if (entry.tabKey instanceof MapView) {
			final MapView mapView = (MapView) entry.tabKey;
			// Leaving a report/document tab: always restore the map viewport even
			// when this MapView is already the "current" map (changeToMapView no-op).
			DocumentTabSupport.deactivateDocumentView();
			if (manager != null) {
				if (mapView != manager.getMapViewComponent()) {
					manager.changeToMapView(mapView);
				}
				else {
					manager.refreshViewportView(mapView);
				}
			}
			MapViewTabOrder.selectTabKey(mapView);
		}
	}

	private void closeSelected() {
		if (closing || entries.isEmpty() || selectedIndex < 0 || selectedIndex >= entries.size()) {
			return;
		}
		final Entry entry = (Entry) entries.get(selectedIndex);
		final int previousIndex = selectedIndex > 0 ? selectedIndex - 1 : 0;
		setAlwaysOnTop(false);
		try {
			if (entry.tabKey instanceof IDocumentTabView) {
				((IDocumentTabView) entry.tabKey).requestClose(false);
			}
			else if (entry.tabKey instanceof MapView) {
				final Controller controller = Controller.getCurrentController();
				final IMapViewManager manager = controller.getMapViewManager();
				if (manager == null) {
					return;
				}
				final Component currentView = manager.getMapViewComponent();
				if (currentView != entry.tabKey) {
					DocumentTabSupport.deactivateDocumentView();
					manager.changeToMapView((MapView) entry.tabKey);
				}
				controller.close(false);
			}
		}
		catch (Exception e) {
			LogUtils.warn("MapSwitcher: could not close " + entry.title, e);
		}
		finally {
			if (isDisplayable()) {
				setAlwaysOnTop(true);
			}
		}
		if (!isDisplayable()) {
			return;
		}
		reload(previousIndex, true);
		if (entries.isEmpty()) {
			dispose();
			return;
		}
		focusRoot();
	}

	private void packAndLayout() {
		final int estimateCols = Math.max(1, Math.min(entries.size(), 10));
		final int preferWidth = Math.min(DIALOG_MAX_WIDTH, Math.max(360, estimateCols * 88 + 40));
		strip.setPreferredSize(null);
		pack();
		int width = Math.max(preferWidth, getWidth());
		if (width > DIALOG_MAX_WIDTH) {
			width = DIALOG_MAX_WIDTH;
		}
		strip.setPreferredSize(new Dimension(width - 28, strip.getPreferredSize().height));
		pack();
		refreshColumnsPerRow();
		final int rows = Math.max(1, (entries.size() + columnsPerRow - 1) / Math.max(1, columnsPerRow));
		final int stripHeight = rows * (CARD_HEIGHT + CARD_V_GAP) + 8;
		strip.setPreferredSize(new Dimension(width - 28, stripHeight));
		pack();
		setSize(new Dimension(width, Math.max(96, getHeight())));
		centerOnPointerScreen();
	}

	private void centerOnPointerScreen() {
		final Rectangle bounds = getBounds();
		java.awt.Point mouseLocation;
		try {
			mouseLocation = java.awt.MouseInfo.getPointerInfo().getLocation();
		}
		catch (Exception e) {
			mouseLocation = new java.awt.Point(bounds.x, bounds.y);
		}
		final GraphicsEnvironment ge = GraphicsEnvironment.getLocalGraphicsEnvironment();
		Rectangle screenBounds = ge.getMaximumWindowBounds();
		final java.awt.GraphicsDevice[] screens = ge.getScreenDevices();
		for (int i = 0; i < screens.length; i++) {
			final Rectangle screenRect = screens[i].getDefaultConfiguration().getBounds();
			if (screenRect.contains(mouseLocation)) {
				screenBounds = screenRect;
				break;
			}
		}
		setLocation(screenBounds.x + (screenBounds.width - bounds.width) / 2,
		        screenBounds.y + (screenBounds.height - bounds.height) / 3);
	}

	private void focusRoot() {
		SwingUtilities.invokeLater(new Runnable() {
			public void run() {
				restoreSwitcherFocus();
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						restoreSwitcherFocus();
					}
				});
			}
		});
	}

	private void restoreSwitcherFocus() {
		if (!isDisplayable() || !isVisible() || closing) {
			return;
		}
		final Window active = KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
		if (active != null && active != this && active != getOwner()) {
			return;
		}
		setAlwaysOnTop(true);
		toFront();
		requestFocus();
		getRootPane().requestFocusInWindow();
	}

	private static String pinnedTitle(final Component tabKey, final String title) {
		if (title == null) {
			return "";
		}
		return MapViewTabOrder.isPinnedTab(tabKey) ? "● " + title : title;
	}

	private static Font preferUiFont(final float size) {
		return DocearUiTheme.font(size);
	}

	private static String formatMapTitle(final String name) {
		if (name == null) {
			return "";
		}
		final String lower = name.toLowerCase();
		if (lower.endsWith(".mm")) {
			return name.substring(0, name.length() - 3);
		}
		return name;
	}

	static void openDialog() {
		if (current != null && current.isDisplayable()) {
			if (current.isVisible()) {
				current.dispose();
				return;
			}
			current.dispose();
		}
		if (System.currentTimeMillis() - closedAt < 400L) {
			return;
		}
		final Controller controller = Controller.getCurrentController();
		if (controller == null || controller.getMapViewManager() == null) {
			return;
		}
		final List tabKeys = MapViewTabOrder.getVisibleTabKeysInOrder();
		final List views = controller.getMapViewManager().getMapViewVector();
		final boolean hasTabs = tabKeys != null && !tabKeys.isEmpty();
		final boolean hasMaps = views != null && !views.isEmpty();
		if (!hasTabs && !hasMaps) {
			return;
		}
		current = new MapSwitcherDialog();
		current.reload(-1);
		current.setVisible(true);
	}

	private static final class Entry {
		final Component tabKey;
		final String title;
		final boolean active;

		Entry(final Component tabKey, final String title, final boolean active) {
			this.tabKey = tabKey;
			this.title = title;
			this.active = active;
		}
	}
}
