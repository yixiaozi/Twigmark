package org.docear.plugin.mcp.service;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Set;

import org.freeplane.features.map.IMapChangeListener;
import org.freeplane.features.map.INodeChangeListener;
import org.freeplane.features.map.MapChangeEvent;
import org.freeplane.features.map.MapController;
import org.freeplane.features.map.MapModel;
import org.freeplane.features.map.NodeChangeEvent;
import org.freeplane.features.map.NodeModel;
import org.freeplane.features.mode.Controller;
import org.freeplane.plugin.workspace.features.nodepins.NodeDetailsTagService;

/**
 * Marks nodes that MCP added or changed, so they can be counted later.
 * Tags are {@code mcp新增} and {@code mcp修改}.
 */
final class McpNodeMarks {
	static final String ADDED = "mcp新增";
	static final String MODIFIED = "mcp修改";

	private static Tracker active;
	private static boolean applying;

	private McpNodeMarks() {
	}

	static synchronized void begin(final MapModel map) {
		end();
		if (map == null || Controller.getCurrentModeController() == null) {
			return;
		}
		active = new Tracker(map);
		active.attach();
	}

	static synchronized void finish() {
		if (active == null) {
			return;
		}
		final Tracker tracker = active;
		active = null;
		tracker.detach();
		tracker.apply();
	}

	static synchronized void end() {
		if (active == null) {
			return;
		}
		active.detach();
		active = null;
	}

	static void markAdded(final NodeModel node) {
		addTag(node, ADDED);
	}

	static void markModified(final NodeModel node) {
		if (node == null) {
			return;
		}
		final Set tags = NodeDetailsTagService.getUserTags(node);
		if (tags.contains(ADDED)) {
			return;
		}
		addTag(node, MODIFIED);
	}

	private static void addTag(final NodeModel node, final String tag) {
		if (node == null || tag == null || applying) {
			return;
		}
		final Set tags = new LinkedHashSet(NodeDetailsTagService.getUserTags(node));
		if (tags.contains(tag)) {
			return;
		}
		tags.add(tag);
		applying = true;
		try {
			NodeDetailsTagService.setUserTags(node, tags);
		}
		finally {
			applying = false;
		}
	}

	private static final class Tracker implements IMapChangeListener, INodeChangeListener {
		private final MapModel map;
		private final Set added = new HashSet();
		private final Set modified = new HashSet();

		Tracker(final MapModel map) {
			this.map = map;
		}

		void attach() {
			final MapController controller = Controller.getCurrentModeController().getMapController();
			controller.addMapChangeListener(this);
			controller.addNodeChangeListener(this);
		}

		void detach() {
			if (Controller.getCurrentModeController() == null) {
				return;
			}
			final MapController controller = Controller.getCurrentModeController().getMapController();
			controller.removeMapChangeListener(this);
			controller.removeNodeChangeListener(this);
		}

		void apply() {
			final Iterator addedIt = added.iterator();
			while (addedIt.hasNext()) {
				final NodeModel node = map.getNodeForID(String.valueOf(addedIt.next()));
				markAdded(node);
			}
			final Iterator modifiedIt = modified.iterator();
			while (modifiedIt.hasNext()) {
				final String id = String.valueOf(modifiedIt.next());
				if (added.contains(id)) {
					continue;
				}
				markModified(map.getNodeForID(id));
			}
		}

		public void mapChanged(final MapChangeEvent event) {
		}

		public void onNodeDeleted(final NodeModel parent, final NodeModel child, final int index) {
		}

		public void onNodeInserted(final NodeModel parent, final NodeModel child, final int newIndex) {
			remember(added, child);
		}

		public void onNodeMoved(final NodeModel oldParent, final int oldIndex, final NodeModel newParent,
		        final NodeModel child, final int newIndex) {
			remember(modified, child);
		}

		public void onPreNodeMoved(final NodeModel oldParent, final int oldIndex, final NodeModel newParent,
		        final NodeModel child, final int newIndex) {
		}

		public void onPreNodeDelete(final NodeModel oldParent, final NodeModel selectedNode, final int index) {
		}

		public void nodeChanged(final NodeChangeEvent event) {
			if (event == null || applying) {
				return;
			}
			remember(modified, event.getNode());
		}

		private void remember(final Set ids, final NodeModel node) {
			if (node == null || node.getMap() != map) {
				return;
			}
			final String id = node.getID();
			if (id != null && id.length() > 0) {
				ids.add(id);
			}
			else if (ids == added) {
				node.createID();
				ids.add(node.getID());
			}
		}
	}
}
