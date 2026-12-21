package org.freeplane.plugin.workspace.features.nodepins;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.MindMapDataRootResolver;

/**
 * Persists tag filter groups under {@code {dataRoot}/_data/<fileName>}.
 * Built-in group {@link #UNGROUPED_ID} always exists as a root node; custom groups
 * may nest under any other group with no depth limit.
 * <p>
 * Pins and Favorites each have their own store file so hierarchies stay independent.
 */
public final class TagGroupStore {

	public static final String UNGROUPED_ID = "ungrouped";
	public static final String PINS_FILE = "tag-groups.properties";
	public static final String FAVORITES_FILE = "favorite-tag-groups.properties";
	public static final String MAP_TABS_FILE = "map-tab-groups.properties";

	private static final String CHARSET = "UTF-8";
	private static final String KEY_GROUPS = "groups";
	private static final String PREFIX_NAME = "name.";
	private static final String PREFIX_PARENT = "parent.";
	private static final String PREFIX_TAG = "tag.";
	private static final String PREFIX_PINNED = "pinned.";
	/** Map-tab pin. Independent of group assignment and of pinned groups. */
	private static final String PREFIX_MAP_PIN = "map.pinned.";
	private static final String KEY_SHOW_PINNED_MAPS = "pinned.maps.show";
	private static final String KEY_ACTIVE = "active.group";
	private static final String KEY_ACTIVE_DIRECT = "active.direct";

	private static final Map INSTANCES = Collections.synchronizedMap(new LinkedHashMap());

	private final String fileName;
	private final List changeListeners = Collections.synchronizedList(new ArrayList());
	/** Depth-first ordered group ids; always starts with {@link #UNGROUPED_ID}. */
	private final List groupIds = Collections.synchronizedList(new ArrayList());
	private final Map groupNames = Collections.synchronizedMap(new LinkedHashMap());
	/** Custom group id → parent group id (missing/null means root). Ungrouped has no parent. */
	private final Map groupParents = Collections.synchronizedMap(new LinkedHashMap());
	private final Map tagToGroup = Collections.synchronizedMap(new LinkedHashMap());
	private final Set pinnedIds = Collections.synchronizedSet(new HashSet());
	private final Set pinnedMapKeys = Collections.synchronizedSet(new HashSet());
	private boolean loaded;
	private int loadedEpoch = -1;
	private long nextId;
	private String rememberedGroup = "";
	private boolean rememberedDirect;
	private String rememberedMemory = "";
	/** Map tabs: when true, pinned maps stay visible outside the current category. */
	private boolean showPinnedMaps = true;

	private TagGroupStore(final String fileName) {
		this.fileName = fileName != null && fileName.length() > 0 ? fileName : PINS_FILE;
	}

	/** Pins / Tags sidebar store ({@link #PINS_FILE}). */
	public static TagGroupStore getInstance() {
		return getInstance(PINS_FILE);
	}

	/** Favorites sidebar store ({@link #FAVORITES_FILE}). */
	public static TagGroupStore getFavoritesInstance() {
		return getInstance(FAVORITES_FILE);
	}

	public void addChangeListener(final Runnable listener) {
		if (listener != null) {
			changeListeners.add(listener);
		}
	}

	/** Re-read the file after a sync download and notify open group bars. */
	public void reloadFromDisk() {
		synchronized (this) {
			load();
			loaded = true;
		}
		fireChanged();
	}

	private void fireChanged() {
		final Object[] listeners = changeListeners.toArray();
		for (int i = 0; i < listeners.length; i++) {
			try {
				((Runnable) listeners[i]).run();
			}
			catch (final Exception ignore) {
			}
		}
	}

	public static synchronized TagGroupStore getInstance(final String fileName) {
		final String key = fileName != null && fileName.length() > 0 ? fileName : PINS_FILE;
		TagGroupStore store = (TagGroupStore) INSTANCES.get(key);
		if (store == null) {
			store = new TagGroupStore(key);
			INSTANCES.put(key, store);
		}
		return store;
	}

	/**
	 * All group ids in depth-first order (roots left-to-right, children nested beneath).
	 */
	public List getGroupIds() {
		ensureLoaded();
		synchronized (groupIds) {
			return new ArrayList(groupIds);
		}
	}

	/** Top-level group ids (ungrouped first, then root custom groups in order). */
	public List getRootGroupIds() {
		ensureLoaded();
		final List roots = new ArrayList();
		synchronized (groupIds) {
			for (int i = 0; i < groupIds.size(); i++) {
				final String id = (String) groupIds.get(i);
				if (getParentId(id) == null) {
					roots.add(id);
				}
			}
		}
		sortPinnedFirst(roots);
		return roots;
	}

	/**
	 * Direct children of {@code parentId}. Pass {@code null} for root-level custom groups
	 * (excluding ungrouped — use {@link #getRootGroupIds()} for the full root list).
	 */
	public List getChildIds(final String parentId) {
		ensureLoaded();
		final List children = new ArrayList();
		final String normalizedParent = normalizeParentKey(parentId);
		synchronized (groupIds) {
			for (int i = 0; i < groupIds.size(); i++) {
				final String id = (String) groupIds.get(i);
				if (UNGROUPED_ID.equals(id)) {
					continue;
				}
				final String p = normalizeParentKey(getParentId(id));
				if (equalsNullable(normalizedParent, p)) {
					children.add(id);
				}
			}
		}
		sortPinnedFirst(children);
		return children;
	}

	public boolean isPinned(final String groupId) {
		ensureLoaded();
		return groupId != null && pinnedIds.contains(groupId);
	}

	/** A tag is in the pinned scope when its group, or a parent group, is pinned. */
	public boolean isInPinnedScope(final String tag) {
		String groupId = getTagGroupId(tag);
		final Set seen = new HashSet();
		while (groupId != null && seen.add(groupId)) {
			if (isPinned(groupId)) {
				return true;
			}
			groupId = getParentId(groupId);
		}
		return false;
	}

	public boolean setPinned(final String groupId, final boolean pinned) {
		if (!canRename(groupId)) {
			return false;
		}
		ensureLoaded();
		if (!containsGroup(groupId)) {
			return false;
		}
		if (pinned) {
			pinnedIds.add(groupId);
		}
		else {
			pinnedIds.remove(groupId);
		}
		save();
		fireChanged();
		return true;
	}

	/** Pinned groups stay in front of the others, like pinned browser tabs. Ungrouped keeps its place. */
	private void sortPinnedFirst(final List ids) {
		final List pinned = new ArrayList();
		final List rest = new ArrayList();
		final List ungrouped = new ArrayList();
		for (int i = 0; i < ids.size(); i++) {
			final String id = (String) ids.get(i);
			if (UNGROUPED_ID.equals(id)) {
				ungrouped.add(id);
			}
			else if (pinnedIds.contains(id)) {
				pinned.add(id);
			}
			else {
				rest.add(id);
			}
		}
		ids.clear();
		ids.addAll(ungrouped);
		ids.addAll(pinned);
		ids.addAll(rest);
	}

	public String getParentId(final String groupId) {
		ensureLoaded();
		if (groupId == null || UNGROUPED_ID.equals(groupId)) {
			return null;
		}
		synchronized (groupParents) {
			final String parent = (String) groupParents.get(groupId);
			if (parent == null || parent.length() == 0 || !containsGroup(parent)) {
				return null;
			}
			return parent;
		}
	}

	/**
	 * Walks up to the top-level group (depth 0). Ungrouped / unknown → {@link #UNGROUPED_ID}.
	 */
	public String getRootAncestorId(final String groupId) {
		ensureLoaded();
		if (groupId == null || UNGROUPED_ID.equals(groupId) || !containsGroup(groupId)) {
			return UNGROUPED_ID;
		}
		String current = groupId;
		final Set seen = new HashSet();
		while (current != null && seen.add(current)) {
			final String parent = getParentId(current);
			if (parent == null) {
				return current;
			}
			current = parent;
		}
		return UNGROUPED_ID;
	}

	public int getDepth(final String groupId) {
		ensureLoaded();
		if (groupId == null || UNGROUPED_ID.equals(groupId)) {
			return 0;
		}
		int depth = 0;
		String current = groupId;
		final Set seen = new HashSet();
		while (current != null && !UNGROUPED_ID.equals(current)) {
			if (!seen.add(current)) {
				break;
			}
			final String parent = getParentId(current);
			if (parent == null) {
				break;
			}
			depth++;
			current = parent;
		}
		return depth;
	}

	public boolean hasChildren(final String groupId) {
		return !getChildIds(groupId).isEmpty();
	}

	/**
	 * Returns true if {@code possibleDescendant} is {@code ancestorId} or nested under it.
	 */
	public boolean isDescendantOf(final String possibleDescendant, final String ancestorId) {
		if (possibleDescendant == null || ancestorId == null) {
			return false;
		}
		if (possibleDescendant.equals(ancestorId)) {
			return true;
		}
		ensureLoaded();
		String current = possibleDescendant;
		final Set seen = new HashSet();
		while (current != null) {
			if (!seen.add(current)) {
				return false;
			}
			current = getParentId(current);
			if (ancestorId.equals(current)) {
				return true;
			}
		}
		return false;
	}

	public String getGroupName(final String groupId) {
		ensureLoaded();
		if (groupId == null || UNGROUPED_ID.equals(groupId)) {
			return null;
		}
		synchronized (groupNames) {
			final String name = (String) groupNames.get(groupId);
			return name != null ? name : groupId;
		}
	}

	public boolean isUngrouped(final String groupId) {
		return groupId == null || UNGROUPED_ID.equals(groupId);
	}

	public boolean canRename(final String groupId) {
		return groupId != null && !UNGROUPED_ID.equals(groupId);
	}

	public boolean canRemove(final String groupId) {
		return canRename(groupId);
	}

	public boolean canAddChild(final String parentId) {
		if (parentId == null || parentId.length() == 0) {
			return true;
		}
		return containsGroup(parentId);
	}

	public String getTagGroupId(final String tag) {
		ensureLoaded();
		if (tag == null || tag.length() == 0) {
			return UNGROUPED_ID;
		}
		synchronized (tagToGroup) {
			final String groupId = (String) tagToGroup.get(tag);
			if (groupId == null || !containsGroup(groupId)) {
				return UNGROUPED_ID;
			}
			return groupId;
		}
	}

	public List getAssignedTagKeys() {
		ensureLoaded();
		synchronized (tagToGroup) {
			return new ArrayList(tagToGroup.keySet());
		}
	}

	/** Move an assignment to a new key. Does not notify listeners. */
	public void replaceTagKey(final String from, final String to) {
		if (from == null || to == null || from.length() == 0 || to.length() == 0 || from.equals(to)) {
			return;
		}
		ensureLoaded();
		synchronized (tagToGroup) {
			final String groupId = (String) tagToGroup.remove(from);
			if (groupId == null) {
				return;
			}
			if (!tagToGroup.containsKey(to)) {
				tagToGroup.put(to, groupId);
			}
			save();
		}
	}

	public String getRememberedGroup() {
		ensureLoaded();
		return rememberedGroup == null ? "" : rememberedGroup;
	}

	public boolean isRememberedDirect() {
		ensureLoaded();
		return rememberedDirect;
	}

	public String getRememberedMemory() {
		ensureLoaded();
		return rememberedMemory == null ? "" : rememberedMemory;
	}

	/** Remember the selected group in this same file so it can sync. Does not notify listeners. */
	public void setRememberedSelection(final String groupId, final boolean direct, final String memory) {
		ensureLoaded();
		final String nextGroup = groupId == null ? "" : groupId;
		final String nextMemory = memory == null ? "" : memory;
		if (nextGroup.equals(rememberedGroup) && direct == rememberedDirect && nextMemory.equals(rememberedMemory)) {
			return;
		}
		rememberedGroup = nextGroup;
		rememberedDirect = direct;
		rememberedMemory = nextMemory;
		save();
	}

	public boolean isShowPinnedMaps() {
		ensureLoaded();
		return showPinnedMaps;
	}

	public void setShowPinnedMaps(final boolean show) {
		ensureLoaded();
		if (showPinnedMaps == show) {
			return;
		}
		showPinnedMaps = show;
		save();
	}

	public boolean isMapPinned(final String mapKey) {
		ensureLoaded();
		return mapKey != null && pinnedMapKeys.contains(mapKey);
	}

	/** Pin or unpin a map tab. Does not change the map's group. */
	public void setMapPinned(final String mapKey, final boolean pinned) {
		if (mapKey == null || mapKey.length() == 0) {
			return;
		}
		ensureLoaded();
		final boolean changed;
		if (pinned) {
			changed = pinnedMapKeys.add(mapKey);
		}
		else {
			changed = pinnedMapKeys.remove(mapKey);
		}
		if (changed) {
			save();
			fireChanged();
		}
	}

	public void replaceMapPinKey(final String from, final String to) {
		if (from == null || to == null || from.equals(to) || from.length() == 0 || to.length() == 0) {
			return;
		}
		ensureLoaded();
		if (pinnedMapKeys.remove(from)) {
			pinnedMapKeys.add(to);
			save();
		}
	}

	public void setTagGroup(final String tag, final String groupId) {
		if (tag == null || tag.length() == 0) {
			return;
		}
		ensureLoaded();
		final String target = resolveGroupId(groupId);
		synchronized (tagToGroup) {
			if (UNGROUPED_ID.equals(target)) {
				tagToGroup.remove(tag);
			}
			else {
				tagToGroup.put(tag, target);
			}
			save();
		}
	}

	/** Creates a root-level custom group. */
	public String addGroup(final String name) {
		return addGroup(name, null);
	}

	/**
	 * Creates a group under {@code parentId}. Pass {@code null} or empty for a root group.
	 * Parent may be {@link #UNGROUPED_ID} or any custom group; nesting has no depth limit.
	 */
	public String addGroup(final String name, final String parentId) {
		ensureLoaded();
		final String trimmed = name != null ? name.trim() : "";
		if (trimmed.length() == 0) {
			return null;
		}
		final String resolvedParent = resolveParentForCreate(parentId);
		if (parentId != null && parentId.length() > 0 && !UNGROUPED_ID.equals(parentId)
				&& resolvedParent == null) {
			return null;
		}
		final String id = "g" + (++nextId);
		synchronized (groupIds) {
			insertAfterLastSibling(id, resolvedParent);
			groupNames.put(id, trimmed);
			if (resolvedParent != null) {
				groupParents.put(id, resolvedParent);
			}
			rebuildTraversalOrder();
			save();
		}
		return id;
	}

	public boolean renameGroup(final String groupId, final String name) {
		if (!canRename(groupId)) {
			return false;
		}
		final String trimmed = name != null ? name.trim() : "";
		if (trimmed.length() == 0) {
			return false;
		}
		ensureLoaded();
		synchronized (groupNames) {
			if (!containsGroup(groupId)) {
				return false;
			}
			groupNames.put(groupId, trimmed);
			save();
			return true;
		}
	}

	/**
	 * Moves {@code groupId} under {@code newParentId} (null = root). Rejects cycles and
	 * moving ungrouped. Sibling order places the moved group last among its new siblings.
	 */
	public boolean moveGroup(final String groupId, final String newParentId) {
		if (!canRename(groupId)) {
			return false;
		}
		ensureLoaded();
		if (!containsGroup(groupId)) {
			return false;
		}
		final String targetParent = resolveParentForCreate(newParentId);
		if (newParentId != null && newParentId.length() > 0 && !UNGROUPED_ID.equals(newParentId)
				&& targetParent == null) {
			return false;
		}
		if (targetParent != null && isDescendantOf(targetParent, groupId)) {
			return false;
		}
		final String currentParent = getParentId(groupId);
		if (equalsNullable(normalizeParentKey(currentParent), normalizeParentKey(targetParent))) {
			return true;
		}
		synchronized (groupIds) {
			if (targetParent == null) {
				groupParents.remove(groupId);
			}
			else {
				groupParents.put(groupId, targetParent);
			}
			rebuildTraversalOrder();
			save();
			return true;
		}
	}

	/**
	 * Removes a custom group and all of its descendant subgroups. Tags that belonged
	 * to any removed group fall back to ungrouped.
	 */
	public boolean removeGroup(final String groupId) {
		if (!canRemove(groupId)) {
			return false;
		}
		ensureLoaded();
		synchronized (groupIds) {
			if (!groupIds.contains(groupId)) {
				return false;
			}
			final List toRemove = collectSubtreeGroupIds(groupId);
			final Set removeSet = new HashSet(toRemove);
			synchronized (tagToGroup) {
				for (final Iterator it = tagToGroup.entrySet().iterator(); it.hasNext();) {
					final Map.Entry entry = (Map.Entry) it.next();
					if (removeSet.contains(entry.getValue())) {
						it.remove();
					}
				}
			}
			for (int i = 0; i < toRemove.size(); i++) {
				final String id = (String) toRemove.get(i);
				groupIds.remove(id);
				groupNames.remove(id);
				groupParents.remove(id);
				pinnedIds.remove(id);
			}
			rebuildTraversalOrder();
			save();
			return true;
		}
	}

	/** Depth-first list of {@code rootId} and all nested descendants under it. */
	private List collectSubtreeGroupIds(final String rootId) {
		final List result = new ArrayList();
		collectSubtreeGroupIdsRecursive(rootId, result);
		return result;
	}

	private void collectSubtreeGroupIdsRecursive(final String groupId, final List out) {
		out.add(groupId);
		final List children = getChildIds(groupId);
		for (int i = 0; i < children.size(); i++) {
			collectSubtreeGroupIdsRecursive((String) children.get(i), out);
		}
	}

	/** Null / empty / ungrouped → root level (ungrouped is a leaf tab, not a nestable folder). */
	private String resolveParentForCreate(final String parentId) {
		if (parentId == null || parentId.length() == 0 || UNGROUPED_ID.equals(parentId)) {
			return null;
		}
		if (!containsGroup(parentId)) {
			return null;
		}
		return parentId;
	}

	private String resolveGroupId(final String groupId) {
		if (groupId == null || UNGROUPED_ID.equals(groupId) || !containsGroup(groupId)) {
			return UNGROUPED_ID;
		}
		return groupId;
	}

	private boolean containsGroup(final String groupId) {
		synchronized (groupIds) {
			return groupIds.contains(groupId);
		}
	}

	private void insertAfterLastSibling(final String newId, final String parentId) {
		final String normalizedParent = normalizeParentKey(parentId);
		int insertAt = groupIds.size();
		for (int i = groupIds.size() - 1; i >= 0; i--) {
			final String id = (String) groupIds.get(i);
			if (UNGROUPED_ID.equals(id)) {
				continue;
			}
			if (equalsNullable(normalizeParentKey(getParentId(id)), normalizedParent)) {
				insertAt = i + 1;
				break;
			}
		}
		if (insertAt > groupIds.size()) {
			insertAt = groupIds.size();
		}
		groupIds.add(insertAt, newId);
	}

	/**
	 * Rebuilds {@link #groupIds} as depth-first preorder: ungrouped, then each root and
	 * its descendants. Preserves relative sibling order from the current list.
	 */
	private void rebuildTraversalOrder() {
		final List previous = new ArrayList(groupIds);
		final List ordered = new ArrayList();
		ordered.add(UNGROUPED_ID);
		appendChildrenInOrder(ordered, null, previous);
		for (int i = 0; i < previous.size(); i++) {
			final String id = (String) previous.get(i);
			if (!ordered.contains(id) && containsGroupLoose(id, previous)) {
				ordered.add(id);
			}
		}
		groupIds.clear();
		groupIds.addAll(ordered);
	}

	private void appendChildrenInOrder(final List ordered, final String parentId, final List previous) {
		final String normalizedParent = normalizeParentKey(parentId);
		for (int i = 0; i < previous.size(); i++) {
			final String id = (String) previous.get(i);
			if (UNGROUPED_ID.equals(id) || ordered.contains(id)) {
				continue;
			}
			final String p = normalizeParentKey((String) groupParents.get(id));
			if (!equalsNullable(normalizedParent, p)) {
				continue;
			}
			if (p != null && !UNGROUPED_ID.equals(p) && !containsGroupLoose(p, previous)
					&& !ordered.contains(p)) {
				continue;
			}
			ordered.add(id);
			appendChildrenInOrder(ordered, id, previous);
		}
	}

	private boolean containsGroupLoose(final String groupId, final List list) {
		return list.contains(groupId);
	}

	private static String normalizeParentKey(final String parentId) {
		if (parentId == null || parentId.length() == 0) {
			return null;
		}
		return parentId;
	}

	private static boolean equalsNullable(final String a, final String b) {
		if (a == null) {
			return b == null;
		}
		return a.equals(b);
	}

	private void ensureLoaded() {
		final int epoch = org.freeplane.core.util.MindMapDataRootResolver.libraryEpoch();
		if (loaded && loadedEpoch == epoch) {
			return;
		}
		synchronized (this) {
			if (loaded && loadedEpoch == epoch) {
				return;
			}
			load();
			loaded = true;
			loadedEpoch = epoch;
		}
	}

	private File resolveFile() {
		final File dir = MindMapDataRootResolver.getApplicationConfigDirectory();
		if (dir == null) {
			return null;
		}
		if (!dir.exists() && !dir.mkdirs()) {
			LogUtils.warn("Could not create tag group dir: " + dir.getAbsolutePath());
			return null;
		}
		return new File(dir, fileName);
	}

	private void resetDefaults() {
		groupIds.clear();
		groupNames.clear();
		groupParents.clear();
		tagToGroup.clear();
		pinnedIds.clear();
		pinnedMapKeys.clear();
		rememberedGroup = "";
		rememberedDirect = false;
		rememberedMemory = "";
		showPinnedMaps = true;
		groupIds.add(UNGROUPED_ID);
		nextId = System.currentTimeMillis();
	}

	private void load() {
		resetDefaults();
		final File file = resolveFile();
		if (file == null || !file.isFile()) {
			return;
		}
		final Properties props = new Properties();
		InputStreamReader reader = null;
		try {
			reader = new InputStreamReader(new FileInputStream(file), CHARSET);
			props.load(reader);
			final String groupsValue = props.getProperty(KEY_GROUPS, "");
			final List loadedIds = new ArrayList();
			loadedIds.add(UNGROUPED_ID);
			final String[] parts = groupsValue.split(",");
			for (int i = 0; i < parts.length; i++) {
				final String id = parts[i].trim();
				if (id.length() == 0 || UNGROUPED_ID.equals(id) || loadedIds.contains(id)) {
					continue;
				}
				loadedIds.add(id);
				final String name = props.getProperty(PREFIX_NAME + id, id);
				groupNames.put(id, name);
				updateNextId(id);
			}
			for (int i = 0; i < loadedIds.size(); i++) {
				final String id = (String) loadedIds.get(i);
				if (UNGROUPED_ID.equals(id)) {
					continue;
				}
				final String parent = props.getProperty(PREFIX_PARENT + id);
				if (parent != null && parent.length() > 0 && loadedIds.contains(parent)
						&& !id.equals(parent)) {
					groupParents.put(id, parent);
				}
			}
			for (int i = 0; i < loadedIds.size(); i++) {
				final String id = (String) loadedIds.get(i);
				if ("true".equalsIgnoreCase(props.getProperty(PREFIX_PINNED + id))) {
					pinnedIds.add(id);
				}
			}
			rememberedGroup = props.getProperty(KEY_ACTIVE, "");
			if (rememberedGroup == null) {
				rememberedGroup = "";
			}
			rememberedDirect = "true".equalsIgnoreCase(props.getProperty(KEY_ACTIVE_DIRECT, "false"));
			rememberedMemory = props.getProperty("active.memory", "");
			if (rememberedMemory == null) {
				rememberedMemory = "";
			}
			if (MAP_TABS_FILE.equals(fileName)) {
				final String showPinned = props.getProperty(KEY_SHOW_PINNED_MAPS);
				showPinnedMaps = showPinned == null || !"false".equalsIgnoreCase(showPinned);
			}
			breakParentCycles(loadedIds);
			groupIds.clear();
			groupIds.addAll(loadedIds);
			rebuildTraversalOrder();
			for (final Iterator it = props.keySet().iterator(); it.hasNext();) {
				final String key = (String) it.next();
				if (!key.startsWith(PREFIX_TAG)) {
					continue;
				}
				final String tag = key.substring(PREFIX_TAG.length());
				final String groupId = props.getProperty(key);
				if (tag.length() > 0 && groupId != null && groupIds.contains(groupId)
						&& !UNGROUPED_ID.equals(groupId)) {
					tagToGroup.put(tag, groupId);
				}
			}
			for (final Iterator pinIt = props.keySet().iterator(); pinIt.hasNext();) {
				final String key = (String) pinIt.next();
				if (!key.startsWith(PREFIX_MAP_PIN)) {
					continue;
				}
				final String mapKey = key.substring(PREFIX_MAP_PIN.length());
				if (mapKey.length() > 0 && "true".equalsIgnoreCase(props.getProperty(key))) {
					pinnedMapKeys.add(mapKey);
				}
			}
		}
		catch (final Exception e) {
			LogUtils.warn("Could not load tag groups from " + file.getAbsolutePath(), e);
			resetDefaults();
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (final Exception ignore) {
				}
			}
		}
	}

	private void breakParentCycles(final List loadedIds) {
		for (int i = 0; i < loadedIds.size(); i++) {
			final String id = (String) loadedIds.get(i);
			if (UNGROUPED_ID.equals(id)) {
				continue;
			}
			final Set seen = new HashSet();
			String current = id;
			while (current != null) {
				if (!seen.add(current)) {
					groupParents.remove(id);
					break;
				}
				current = (String) groupParents.get(current);
			}
		}
	}

	private void updateNextId(final String id) {
		if (id == null || !id.startsWith("g")) {
			return;
		}
		try {
			final long value = Long.parseLong(id.substring(1));
			if (value >= nextId) {
				nextId = value + 1;
			}
		}
		catch (final NumberFormatException ignore) {
		}
	}

	private void save() {
		final File file = resolveFile();
		if (file == null) {
			return;
		}
		final Properties props = new Properties();
		final StringBuilder groups = new StringBuilder(UNGROUPED_ID);
		synchronized (groupIds) {
			for (int i = 0; i < groupIds.size(); i++) {
				final String id = (String) groupIds.get(i);
				if (UNGROUPED_ID.equals(id)) {
					continue;
				}
				groups.append(',').append(id);
				final String name = (String) groupNames.get(id);
				if (name != null) {
					props.setProperty(PREFIX_NAME + id, name);
				}
				final String parent = (String) groupParents.get(id);
				if (parent != null && parent.length() > 0 && groupIds.contains(parent)) {
					props.setProperty(PREFIX_PARENT + id, parent);
				}
				if (pinnedIds.contains(id)) {
					props.setProperty(PREFIX_PINNED + id, "true");
				}
			}
		}
		props.setProperty(KEY_GROUPS, groups.toString());
		if (rememberedGroup != null && rememberedGroup.length() > 0) {
			props.setProperty(KEY_ACTIVE, rememberedGroup);
			props.setProperty(KEY_ACTIVE_DIRECT, rememberedDirect ? "true" : "false");
		}
		if (rememberedMemory != null && rememberedMemory.length() > 0) {
			props.setProperty("active.memory", rememberedMemory);
		}
		if (MAP_TABS_FILE.equals(fileName)) {
			props.setProperty(KEY_SHOW_PINNED_MAPS, showPinnedMaps ? "true" : "false");
		}
		synchronized (tagToGroup) {
			for (final Iterator it = tagToGroup.entrySet().iterator(); it.hasNext();) {
				final Map.Entry entry = (Map.Entry) it.next();
				props.setProperty(PREFIX_TAG + entry.getKey(), (String) entry.getValue());
			}
		}
		synchronized (pinnedMapKeys) {
			for (final Iterator pinIt = pinnedMapKeys.iterator(); pinIt.hasNext();) {
				props.setProperty(PREFIX_MAP_PIN + pinIt.next(), "true");
			}
		}
		OutputStreamWriter writer = null;
		try {
			org.freeplane.core.util.FileWriteUnlock.prepare(file);
			writer = new OutputStreamWriter(new FileOutputStream(file), CHARSET);
			props.store(writer, "Docear tag filter groups (nested via parent.<id>)");
		}
		catch (final Exception e) {
			LogUtils.warn("Could not save tag groups to " + file.getAbsolutePath(), e);
		}
		finally {
			if (writer != null) {
				try {
					writer.close();
				}
				catch (final Exception ignore) {
				}
			}
		}
	}
}
