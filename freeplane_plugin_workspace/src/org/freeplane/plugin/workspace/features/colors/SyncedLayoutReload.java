package org.freeplane.plugin.workspace.features.colors;

import java.awt.Component;
import java.awt.Container;
import java.awt.Frame;

import javax.swing.SwingUtilities;

import org.freeplane.core.ui.components.FormatSideTabManager;
import org.freeplane.core.util.LogUtils;
import org.freeplane.features.mode.Controller;
import org.freeplane.plugin.workspace.WorkspaceController;
import org.freeplane.plugin.workspace.components.tagfilter.TagGroupCascadeBar;
import org.freeplane.plugin.workspace.mindmapmode.MModeWorkspaceController;

/** Refresh side tabs, group selection, and expanded folders after synced preferences land. */
public final class SyncedLayoutReload {

	private SyncedLayoutReload() {
	}

	public static void schedule(final String sideOrder, final String sideHidden) {
		schedule(sideOrder, sideHidden, null);
	}

	public static void schedule(final String sideOrder, final String sideHidden, final String sideSelected) {
		if (SwingUtilities.isEventDispatchThread()) {
			apply(sideOrder, sideHidden, sideSelected);
			return;
		}
		SwingUtilities.invokeLater(new Runnable() {
			public void run() {
				apply(sideOrder, sideHidden, sideSelected);
			}
		});
	}

	private static void apply(final String sideOrder, final String sideHidden, final String sideSelected) {
		try {
			final Object extension = WorkspaceController.getCurrentModeExtension();
			if (extension instanceof MModeWorkspaceController) {
				final MModeWorkspaceController workspace = (MModeWorkspaceController) extension;
				if (sideOrder != null || sideHidden != null || sideSelected != null) {
					workspace.applySyncedSideTabs(sideOrder, sideHidden, sideSelected);
				}
				workspace.reloadExpandedFolders();
			}
			FormatSideTabManager.reapply();
			final Controller controller = Controller.getCurrentController();
			if (controller != null && controller.getViewController() != null) {
				final Frame frame = controller.getViewController().getFrame();
				if (frame != null) {
					reloadBars(frame);
				}
			}
		}
		catch (final Throwable t) {
			LogUtils.warn("Could not refresh synced layout", t);
		}
	}

	private static void reloadBars(final Component component) {
		if (component instanceof TagGroupCascadeBar) {
			((TagGroupCascadeBar) component).reloadRememberedSelection();
		}
		if (component instanceof Container) {
			final Component[] children = ((Container) component).getComponents();
			for (int i = 0; i < children.length; i++) {
				reloadBars(children[i]);
			}
		}
	}
}
