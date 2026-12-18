/*
 *  Freeplane - mind map editor
 *  Copyright (C) 2008 Dimitry Polivaev
 *
 *  This file author is Dimitry Polivaev
 *
 *  This program is free software: you can redistribute it and/or modify
 *  it under the terms of the GNU General Public License as published by
 *  the Free Software Foundation, either version 2 of the License, or
 *  (at your option) any later version.
 *
 *  This program is distributed in the hope that it will be useful,
 *  but WITHOUT ANY WARRANTY; without even the implied warranty of
 *  MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  GNU General Public License for more details.
 *
 *  You should have received a copy of the GNU General Public License
 *  along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.freeplane.main.mindmapmode;

import java.awt.Dimension;
import java.awt.event.KeyEvent;
import java.io.File;
import java.net.MalformedURLException;
import java.net.URI;

import javax.swing.Box;
import javax.swing.Icon;
import javax.swing.JComponent;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.SwingConstants;

import org.freeplane.core.resources.ResourceController;
import org.freeplane.core.ui.IEditHandler;
import org.freeplane.core.ui.IMouseListener;
import org.freeplane.core.ui.KeyBindingProcessor;
import org.freeplane.core.ui.SetAcceleratorOnNextClickAction;
import org.freeplane.core.ui.components.FButtonBar;
import org.freeplane.core.ui.components.FreeplaneToolBar;
import org.freeplane.core.ui.components.JResizer.Direction;
import org.freeplane.core.ui.components.OneTouchCollapseResizer;
import org.freeplane.core.ui.components.OneTouchCollapseResizer.CollapseDirection;
import org.freeplane.core.ui.components.OneTouchCollapseResizer.ComponentCollapseListener;
import org.freeplane.core.ui.components.DraggableTabbedPane;
import org.freeplane.core.ui.components.FormatSideTabManager;
import org.freeplane.core.ui.components.TabbedPaneWidthUtils;
import org.freeplane.core.ui.components.SideTabTitleUpdater;
import org.freeplane.core.ui.components.ResizeEvent;
import org.freeplane.core.ui.components.ResizerListener;
import org.freeplane.core.ui.components.UITools;
import org.freeplane.core.ui.theme.DocearUiTheme;
import org.freeplane.core.util.Compat;
import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.TextUtils;
import org.freeplane.features.attribute.AttributeController;
import org.freeplane.features.attribute.mindmapmode.AddAttributeAction;
import org.freeplane.features.attribute.mindmapmode.MAttributeController;
import org.freeplane.features.attribute.mindmapmode.RemoveAllAttributesAction;
import org.freeplane.features.attribute.mindmapmode.RemoveFirstAttributeAction;
import org.freeplane.features.attribute.mindmapmode.RemoveLastAttributeAction;
import org.freeplane.features.clipboard.ClipboardController;
import org.freeplane.features.clipboard.mindmapmode.MClipboardController;
import org.freeplane.features.cloud.CloudController;
import org.freeplane.features.cloud.mindmapmode.MCloudController;
import org.freeplane.features.edge.EdgeController;
import org.freeplane.features.edge.mindmapmode.AutomaticEdgeColorHook;
import org.freeplane.features.edge.mindmapmode.MEdgeController;
import org.freeplane.features.encrypt.mindmapmode.MEncryptionController;
import org.freeplane.features.export.mindmapmode.ExportController;
import org.freeplane.features.export.mindmapmode.ImportMindmanagerFiles;
import org.freeplane.features.icon.HierarchicalIcons;
import org.freeplane.features.icon.IStateIconProvider;
import org.freeplane.features.icon.IconController;
import org.freeplane.features.icon.UIIcon;
import org.freeplane.features.icon.mindmapmode.IconSelectionPlugin;
import org.freeplane.features.hashphotos.mindmapmode.HashPhotosEventsAutoSync;
import org.freeplane.features.icon.mindmapmode.ToggleCheckmarkIconAction;
import org.freeplane.features.icon.mindmapmode.ToggleFlagIconAction;
import org.freeplane.features.icon.mindmapmode.ToggleFunnelIconAction;
import org.freeplane.features.icon.mindmapmode.TogglePublishIconAction;
import org.freeplane.features.icon.mindmapmode.MIconController;
import org.freeplane.features.link.LinkController;
import org.freeplane.features.link.NodeLinks;
import org.freeplane.features.link.mindmapmode.MLinkController;
import org.freeplane.features.map.AlwaysUnfoldedNode;
import org.freeplane.features.map.FoldingController;
import org.freeplane.features.map.FreeNode;
import org.freeplane.features.map.MapController;
import org.freeplane.features.map.NodeModel;
import org.freeplane.features.map.SummaryNode;
import org.freeplane.features.map.mindmapmode.ChangeNodeLevelController;
import org.freeplane.features.map.LastSelectionMapExtensionIO;
import org.freeplane.features.map.mindmapmode.MMapController;
import org.freeplane.features.map.mindmapmode.NewParentNode;
import org.freeplane.features.mapio.mindmapmode.MMapIO;
import org.freeplane.features.mode.Controller;
import org.freeplane.features.mode.ModeController;
import org.freeplane.features.mode.mindmapmode.MModeController;
import org.freeplane.features.nodelocation.LocationController;
import org.freeplane.features.nodelocation.mindmapmode.MLocationController;
import org.freeplane.features.nodestyle.NodeStyleController;
import org.freeplane.features.nodestyle.mindmapmode.MNodeStyleController;
import org.freeplane.features.nodestyle.mindmapmode.RevisionPlugin;
import org.freeplane.features.note.NoteController;
import org.freeplane.features.note.mindmapmode.MNoteController;
import org.freeplane.features.spellchecker.mindmapmode.SpellCheckerController;
import org.freeplane.features.styles.AutomaticLayoutController;
import org.freeplane.features.styles.LogicalStyleController;
import org.freeplane.features.styles.MapStyle;
import org.freeplane.features.styles.mindmapmode.MLogicalStyleController;
import org.freeplane.features.styles.mindmapmode.MUIFactory;
import org.freeplane.features.styles.mindmapmode.ShowFormatPanelAction;
import org.freeplane.features.styles.mindmapmode.StyleEditorPanel;
import org.freeplane.features.text.TextController;
import org.freeplane.features.text.mindmapmode.MTextController;
import org.freeplane.features.text.mindmapmode.SortNodes;
import org.freeplane.features.text.mindmapmode.SplitNode;
import org.freeplane.features.time.CreationModificationPlugin;
import org.freeplane.features.ui.ToggleToolbarAction;
import org.freeplane.features.ui.ViewController;
import org.freeplane.features.url.UrlManager;
import org.freeplane.features.url.mindmapmode.ExternalModificationMapSelectionListener;
import org.freeplane.features.url.mindmapmode.MFileManager;
import org.freeplane.features.url.mindmapmode.SaveAll;
import org.freeplane.main.mindmapmode.stylemode.SModeControllerFactory;
import org.freeplane.view.swing.features.BlinkingNodeHook;
import org.freeplane.view.swing.features.FitToPage;
import org.freeplane.view.swing.features.filepreview.AddExternalImageAction;
import org.freeplane.view.swing.features.filepreview.ChangeExternalImageAction;
import org.freeplane.view.swing.features.filepreview.RemoveExternalImageAction;
import org.freeplane.view.swing.features.filepreview.ViewerController;
import org.freeplane.view.swing.features.nodehistory.NodeHistory;
import org.freeplane.view.swing.features.progress.mindmapmode.ProgressFactory;
import org.freeplane.view.swing.features.time.mindmapmode.EnhancedAllRemindersTabPanel;
import org.freeplane.view.swing.features.time.mindmapmode.EnhancedAllTodosTabPanel;
import org.freeplane.view.swing.features.time.mindmapmode.EnhancedAllPublishTabPanel;
import org.freeplane.view.swing.features.time.mindmapmode.EnhancedAllRecurringRemindersTabPanel;
import org.freeplane.view.swing.features.time.mindmapmode.EnhancedAllRecentlyModified;
import org.freeplane.view.swing.features.time.mindmapmode.ReminderHook;
import org.freeplane.view.swing.features.time.mindmapmode.ReminderTabPanel;
import org.freeplane.view.swing.features.pomodoro.PomodoroController;
import org.freeplane.view.swing.features.pomodoro.PomodoroTabPanel;
import org.freeplane.view.swing.features.reports.ReportViewportService;
import org.freeplane.view.swing.features.time.mindmapmode.ReminderTimelineTabPanel;
import org.freeplane.view.swing.features.time.mindmapmode.TodoTabPanel;
import org.freeplane.view.swing.map.ShowNotesInMapAction;
import org.freeplane.features.usagestats.UsageStatsManager;
import org.freeplane.features.usagestats.UsageStatsReportService;
import org.freeplane.view.swing.map.attribute.AttributePanelManager;
import org.freeplane.view.swing.map.attribute.EditAttributesAction;
import org.freeplane.view.swing.ui.DefaultNodeKeyListener;
import org.freeplane.view.swing.ui.UserInputListenerFactory;
import org.freeplane.view.swing.ui.mindmapmode.MMapMouseListener;
import org.freeplane.view.swing.ui.mindmapmode.MNodeDragListener;
import org.freeplane.view.swing.ui.mindmapmode.MNodeDropListener;
import org.freeplane.view.swing.ui.mindmapmode.MNodeMotionListener;


/**
 * @author Dimitry Polivaev 24.11.2008
 */
public class MModeControllerFactory {
	private static MModeControllerFactory instance;

	public static MModeController createModeController() {
		return MModeControllerFactory.getInstance().createModeControllerImpl();
	}

	private static MModeControllerFactory getInstance() {
		if (instance == null) {
			instance = new MModeControllerFactory();
		}
		return instance;
	}

// // 	private Controller controller;
 	private MModeController modeController;
	private MUIFactory uiFactory;
	public static final String TABBEDPANE_VIEW_COLLAPSED = "tabbed_pane.collapsed";
	public static final String TABBEDPANE_VIEW_WIDTH = "tabbed_pane.width";
	private static SideTabTitleUpdater formatTabTitleUpdater;

	private void createAddIns() {
		LastSelectionMapExtensionIO.install(modeController);
		UsageStatsReportService.install(modeController);
		ReportViewportService.install(modeController);
		// Pomodoro must install before its sidebar tab (tab ctor/reload uses SessionManager).
		try {
			PomodoroController.install(modeController);
		}
		catch (Exception e) {
			org.freeplane.core.util.LogUtils.severe("Pomodoro install failed; continuing without it", e);
		}
		try {
			org.freeplane.view.swing.features.finance.FinanceController.install(modeController);
			org.freeplane.view.swing.features.clipboardhistory.ClipboardHistoryController.install(modeController);
			org.freeplane.view.swing.features.keylog.KeyLogController.install(modeController);
		}
		catch (Exception e) {
			org.freeplane.core.util.LogUtils.severe("Finance install failed; continuing without it", e);
		}
		final JComponent tabs = (JComponent) modeController.getUserInputListenerFactory().getToolBar("/format").getComponent(1);
		tabs.add("\u63d0\u9192", new ReminderTabPanel(modeController));
		tabs.add("\u5168\u90e8\u63d0\u9192", new EnhancedAllRemindersTabPanel());
		tabs.add("\u5468\u671f\u63d0\u9192", new EnhancedAllRecurringRemindersTabPanel());
		tabs.add("\u65f6\u95f4\u8f74", new ReminderTimelineTabPanel());
		tabs.add("\u5f85\u529e", new TodoTabPanel(modeController));
		tabs.add("\u5168\u90e8\u5f85\u529e", new EnhancedAllTodosTabPanel());
		try {
			tabs.add("\u756a\u8304\u949f", new PomodoroTabPanel(modeController));
		}
		catch (Exception e) {
			org.freeplane.core.util.LogUtils.severe("Pomodoro tab failed; continuing without it", e);
		}
		installWorkspacePinnedNodesTab(modeController, tabs);
		tabs.add("\u5168\u90e8\u53d1\u5e03", new EnhancedAllPublishTabPanel());
		tabs.add("\u6700\u8fd1\u4fee\u6539", new EnhancedAllRecentlyModified());
		if (tabs instanceof JTabbedPane) {
			installFormatTabTitleUpdater((JTabbedPane) tabs);
		}
		new AttributePanelManager(modeController);
		new HierarchicalIcons();
		new AutomaticLayoutController();
		new BlinkingNodeHook();
		SummaryNode.install();
		AlwaysUnfoldedNode.install();
		FreeNode.install();
		new CreationModificationPlugin();
		HashPhotosEventsAutoSync.install(modeController);
		modeController.addExtension(ReminderHook.class, new ReminderHook(modeController));
		new AutomaticEdgeColorHook();
		new ViewerController();
		modeController.addAction(new AddAttributeAction());
		modeController.addAction(new RemoveFirstAttributeAction());
		modeController.addAction(new RemoveLastAttributeAction());
		modeController.addAction(new RemoveAllAttributesAction());
		modeController.addAction(new AddExternalImageAction());
		modeController.addAction(new RemoveExternalImageAction());
		modeController.addAction(new ChangeExternalImageAction());
		modeController.addAction(new ShowFormatPanelAction());
		modeController.addAction(new FitToPage());
		MEncryptionController.install(new MEncryptionController(modeController));
		modeController.addAction(new IconSelectionPlugin());
		modeController.addAction(new ToggleFunnelIconAction());
		modeController.addAction(new ToggleFlagIconAction());
		modeController.addAction(new TogglePublishIconAction());
		modeController.addAction(new ToggleCheckmarkIconAction());
		modeController.addAction(new NewParentNode());
		modeController.addAction(new SaveAll());
		modeController.addAction(new SortNodes());
		modeController.addAction(new SplitNode());
		new ChangeNodeLevelController(modeController);
		NodeHistory.install(modeController);
		modeController.addAction(new ImportMindmanagerFiles());
	}

	private MModeController createModeControllerImpl() {
//		this.controller = controller;
		createStandardControllers();
		createAddIns();
		File file = new File(Compat.getApplicationUserDirectory(), "mindmapmoderibbon.xml");		
		if (file.exists()) {
			LogUtils.info("using alternative ribbon configuration file: "+file.getAbsolutePath());
			try {				
				modeController.getUserInputListenerFactory().getRibbonBuilder().updateRibbon(file.toURI().toURL());
			}
			catch (MalformedURLException e) {				
				LogUtils.severe("MModeControllerFactory.createStandardControllers(): "+e.getMessage());
			}
		}
		else {
			modeController.getUserInputListenerFactory().getRibbonBuilder().updateRibbon(ResourceController.getResourceController().getResource("/xml/mindmapmoderibbon.xml"));
		}
		return modeController;
	}

	private void createStandardControllers() {
		final Controller controller = Controller.getCurrentController();
		modeController = new MModeController(controller);
		final UserInputListenerFactory userInputListenerFactory = new UserInputListenerFactory(modeController);
		
        final IMouseListener nodeMouseMotionListener = new MNodeMotionListener();
        userInputListenerFactory.setNodeMouseMotionListener(nodeMouseMotionListener);
		final JPopupMenu popupmenu = new JPopupMenu();
		userInputListenerFactory.setNodePopupMenu(popupmenu);
		modeController.setUserInputListenerFactory(userInputListenerFactory);
		controller.addModeController(modeController);
		controller.selectModeForBuild(modeController);
		new MMapController(modeController);
		modeController.getMapController().addNodeSelectionListener(userInputListenerFactory.getRibbonBuilder().getMapChangeAdapter());
		modeController.getMapController().addNodeChangeListener(userInputListenerFactory.getRibbonBuilder().getMapChangeAdapter());
		modeController.getMapController().addMapChangeListener(userInputListenerFactory.getRibbonBuilder().getMapChangeAdapter());
		modeController.getMapController().addMapLifeCycleListener(userInputListenerFactory.getRibbonBuilder().getMapChangeAdapter());
		final MFileManager fileManager = new MFileManager();
		UrlManager.install(fileManager);
		MMapIO.install(modeController);
		controller.getMapViewManager().addMapViewChangeListener(fileManager);
		IconController.install(new MIconController(modeController));
		new ProgressFactory().installActions(modeController);
		final MapController mapController = modeController.getMapController();
		controller.getMapViewManager().addMapSelectionListener(
		    new ExternalModificationMapSelectionListener((MMapController) mapController));
		EdgeController.install(new MEdgeController(modeController));
		CloudController.install(new MCloudController(modeController));
		NoteController.install(new MNoteController(modeController));
		userInputListenerFactory.setMapMouseListener(new MMapMouseListener());
		final MTextController textController = new MTextController(modeController);
		TextController.install(textController);
		LinkController.install(new MLinkController());
		NodeStyleController.install(new MNodeStyleController(modeController));
		ClipboardController.install(new MClipboardController());
		userInputListenerFactory.setNodeDragListener(new MNodeDragListener());
		userInputListenerFactory.setNodeDropTargetListener(new MNodeDropListener());
		LocationController.install(new MLocationController());
		final MLogicalStyleController logicalStyleController = new MLogicalStyleController(modeController);
		LogicalStyleController.install(logicalStyleController);
		logicalStyleController.initM();
		AttributeController.install(new MAttributeController(modeController));
		userInputListenerFactory.setNodeKeyListener(new DefaultNodeKeyListener(new IEditHandler() {
			public void edit(final KeyEvent e, final FirstAction action, final boolean editLong) {
				((MTextController) MTextController.getController(modeController)).getEventQueue().activate(e);
				textController.edit(action, editLong);
			}
		}));
		userInputListenerFactory.setNodeMotionListener(new MNodeMotionListener());
		modeController.addAction(new EditAttributesAction());
		SpellCheckerController.install(modeController);
		ExportController.install(new ExportController("/xml/ExportWithXSLT.xml"));
		MapStyle.install(true);
		final FreeplaneToolBar toolbar = new FreeplaneToolBar("main_toolbar", SwingConstants.HORIZONTAL);
		toolbar.putClientProperty(ViewController.VISIBLE_PROPERTY_KEY, "toolbarVisible");
		//RIBBONS - disable top toolbars
		//userInputListenerFactory.addToolBar("/main_toolbar", ViewController.TOP, toolbar);
		//userInputListenerFactory.addToolBar("/filter_toolbar", ViewController.TOP, FilterController.getController(controller).getFilterToolbar());
		userInputListenerFactory.addToolBar("/status", ViewController.BOTTOM, controller.getViewController()
		    .getStatusBar());
		final JTabbedPane tabs = new DraggableTabbedPane();
		Box resisableTabs = Box.createHorizontalBox();
		//DOCEAR - new OneTouchCollapseResizer
		boolean expanded = true;
		try {
			expanded = !Boolean.parseBoolean(ResourceController.getResourceController().getProperty(TABBEDPANE_VIEW_COLLAPSED, "false"));
		}
		catch (Exception e) {
			// ignore -> default is true
		}
		
		OneTouchCollapseResizer otcr = new OneTouchCollapseResizer(Direction.RIGHT, CollapseDirection.COLLAPSE_RIGHT);
		resisableTabs.add(otcr);
		//resisableTabs.add(new JResizer(Direction.RIGHT));
		resisableTabs.add(tabs);
		final int savedTabWidth = ResourceController.getResourceController().getIntProperty(TABBEDPANE_VIEW_WIDTH, 360);
		tabs.setPreferredSize(new java.awt.Dimension(Math.max(savedTabWidth, 200), 100));
		otcr.addResizerListener(new ResizerListener() {			
			public void componentResized(ResizeEvent event) {
				if(event.getComponent().equals(tabs)) {
					ResourceController.getResourceController().setProperty(TABBEDPANE_VIEW_WIDTH, String.valueOf(((JComponent) event.getComponent()).getPreferredSize().width));
					ResourceController.getResourceController().saveApplicationFlagsOnly();
				}
			}
		});
		otcr.addCollapseListener(new ComponentCollapseListener() {			
			public void componentCollapsed(ResizeEvent event) {
				if(event.getComponent().equals(tabs)) {
					ResourceController.getResourceController().setProperty(TABBEDPANE_VIEW_COLLAPSED, "true");
				}
			}

			public void componentExpanded(ResizeEvent event) {
				if(event.getComponent().equals(tabs)) {
					ResourceController.getResourceController().setProperty(TABBEDPANE_VIEW_COLLAPSED, "false");
				}
			}
		});
		tabs.setTabLayoutPolicy(JTabbedPane.WRAP_TAB_LAYOUT);
		DocearUiTheme.styleTabbedPane(tabs);
		org.freeplane.core.ui.components.TabbedPaneStableOrder.install(tabs);
		otcr.setExpanded(expanded);
		resisableTabs.putClientProperty(ViewController.VISIBLE_PROPERTY_KEY, "styleScrollPaneVisible");
		modeController.getUserInputListenerFactory().addToolBar("/format", ViewController.RIGHT, resisableTabs);
		KeyBindingProcessor keyProcessor = new KeyBindingProcessor();
		modeController.addExtension(KeyBindingProcessor.class, keyProcessor);
//		keyProcessor.addKeyStrokeProcessor(userInputListenerFactory.getMenuBuilder());
		keyProcessor.addKeyStrokeProcessor(userInputListenerFactory.getRibbonBuilder().getAcceleratorManager());
		final FButtonBar fButtonToolBar = new FButtonBar(controller.getViewController().getRootPaneContainer().getRootPane(), keyProcessor);
		fButtonToolBar.putClientProperty(ViewController.VISIBLE_PROPERTY_KEY, "fbarVisible");
		fButtonToolBar.setVisible(ResourceController.getResourceController().getBooleanProperty("fbarVisible"));
		userInputListenerFactory.addToolBar("/fbuttons", ViewController.TOP, fButtonToolBar);
		controller.addAction(new ToggleToolbarAction("ToggleFBarAction", "/fbuttons"));
		SModeControllerFactory.install();
		modeController.addAction(new SetAcceleratorOnNextClickAction());
		modeController.addAction(new ShowNotesInMapAction());
		userInputListenerFactory.getMenuBuilder().setAcceleratorChangeListener(fButtonToolBar);
		userInputListenerFactory.getRibbonBuilder().getAcceleratorManager().setAcceleratorChangeListener(fButtonToolBar);
		userInputListenerFactory.addToolBar("/icon_toolbar", ViewController.LEFT, ((MIconController) IconController
		    .getController()).getIconToolBarScrollPane());
		modeController.addAction(new ToggleToolbarAction("ToggleLeftToolbarAction", "/icon_toolbar"));
		new RevisionPlugin();
		FoldingController.install(new FoldingController());
		
		uiFactory = new MUIFactory();
		mapController.addNodeChangeListener(uiFactory);
		mapController.addNodeSelectionListener(uiFactory);
		mapController.addMapChangeListener(uiFactory);
		controller.getMapViewManager().addMapSelectionListener(uiFactory);
		final MToolbarContributor menuContributor = new MToolbarContributor(uiFactory);
		modeController.addExtension(MUIFactory.class, uiFactory);
		modeController.addMenuContributor(menuContributor);
		
		
		IconController.getController(modeController).addStateIconProvider(new IStateIconProvider() {			
			public UIIcon getStateIcon(NodeModel node) {
				final URI link = NodeLinks.getLink(node);
				return wrapIcon(LinkController.getLinkIcon(link, node));
			}

			private UIIcon wrapIcon(final Icon linkIcon) {
				UIIcon icon = null;
				if(linkIcon != null) {
					if(linkIcon instanceof UIIcon) {
						icon = (UIIcon) linkIcon;
					}
					else {
    					icon = new UIIcon("ownIcon", null) {
    						public Icon getIcon() {
    							return linkIcon;
    						}
    					};
					}
				}
				return icon;
			}
		});
	}

	private void installWorkspacePinnedNodesTab(final ModeController modeController, final JComponent tabsComponent) {
		if (!(tabsComponent instanceof JTabbedPane)) {
			return;
		}
		try {
			final Class installerClass = Class
					.forName("org.freeplane.plugin.workspace.components.nodepins.PinnedNodesTabInstaller");
			final java.lang.reflect.Method method = installerClass.getMethod("tryInstall", ModeController.class,
					JTabbedPane.class);
			method.invoke(null, modeController, (JTabbedPane) tabsComponent);
		}
		catch (final ClassNotFoundException e) {
			// workspace plugin not loaded
		}
		catch (final Exception e) {
			LogUtils.warn(e);
		}
	}

	public static void applyFormatTabbedPaneWidth(final JTabbedPane tabs) {
		if (tabs == null) {
			return;
		}
		if (ResourceController.getResourceController().getBooleanProperty(TABBEDPANE_VIEW_COLLAPSED)) {
			return;
		}
		int width = ResourceController.getResourceController().getIntProperty(TABBEDPANE_VIEW_WIDTH, 360);
		if (width <= 10) {
			width = 360;
		}
		final int height = tabs.getPreferredSize().height > 0 ? tabs.getPreferredSize().height : 32;
		tabs.setPreferredSize(new java.awt.Dimension(width, height));
		tabs.revalidate();
	}

	public static void installFormatTabTitleUpdater(final JTabbedPane tabs) {
		if (tabs == null) {
			return;
		}
		FormatSideTabManager.install(tabs);
		if (formatTabTitleUpdater == null) {
			formatTabTitleUpdater = SideTabTitleUpdater.install(tabs, new Runnable() {
				public void run() {
					applyFormatTabbedPaneWidth(tabs);
				}
			});
		}
		formatTabTitleUpdater.bindRightTabs();
		FormatSideTabManager.onTabsChanged(tabs);
		applyFormatTabbedPaneWidth(tabs);
	}

	public static void refreshFormatTabTitles(final JTabbedPane tabs) {
		if (tabs == null) {
			return;
		}
		if (formatTabTitleUpdater == null) {
			formatTabTitleUpdater = SideTabTitleUpdater.install(tabs, new Runnable() {
				public void run() {
					applyFormatTabbedPaneWidth(tabs);
				}
			});
		}
		formatTabTitleUpdater.bindRightTabs();
		FormatSideTabManager.onTabsChanged(tabs);
		applyFormatTabbedPaneWidth(tabs);
	}
}
