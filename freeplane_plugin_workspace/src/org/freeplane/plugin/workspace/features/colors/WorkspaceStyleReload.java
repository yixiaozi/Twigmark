package org.freeplane.plugin.workspace.features.colors;

import javax.swing.SwingUtilities;

import org.freeplane.core.util.LogUtils;
import org.freeplane.plugin.workspace.components.maptabs.MapTabGroupIntegration;
import org.freeplane.plugin.workspace.features.favorites.FavoritesAndTagsStore;
import org.freeplane.plugin.workspace.features.nodepins.TagColorStore;
import org.freeplane.plugin.workspace.features.nodepins.TagGroupStore;

/**
 * Reloads synced color and group files into the open window.
 */
public final class WorkspaceStyleReload {

	private WorkspaceStyleReload() {
	}

	public static void schedule() {
		if (SwingUtilities.isEventDispatchThread()) {
			apply();
			return;
		}
		SwingUtilities.invokeLater(new Runnable() {
			public void run() {
				apply();
			}
		});
	}

	public static void apply() {
		try {
			TagColorStore.getInstance().reloadFromDisk();
			WorkspaceItemColorStore.getInstance().reloadFromDisk();
			TagGroupStore.getInstance().reloadFromDisk();
			TagGroupStore.getFavoritesInstance().reloadFromDisk();
			final TagGroupStore mapTabs = TagGroupStore.getInstance(MapTabGroupIntegration.STORE_FILE);
			MapTabGroupIntegration.migrateAssignmentKeys(mapTabs);
			mapTabs.reloadFromDisk();
			FavoritesAndTagsStore.getInstance().reloadAllProjects();
		}
		catch (final Throwable t) {
			LogUtils.warn("Could not refresh synced styles", t);
		}
	}
}
