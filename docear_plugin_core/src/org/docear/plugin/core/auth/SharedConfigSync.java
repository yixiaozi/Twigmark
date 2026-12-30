package org.docear.plugin.core.auth;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.docear.plugin.core.todoist.TodoistMappingStore;
import org.freeplane.core.resources.ResourceController;
import org.freeplane.core.util.Compat;
import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.features.encrypt.EncryptionConfig;
import org.freeplane.plugin.workspace.features.colors.SyncedLayoutReload;
import org.freeplane.view.swing.features.pomodoro.TimelineSyncSettings;

/**
 * Portable copies of settings that contain this computer's paths or secrets.
 * The copies live under {@code .data/sync/} and are what the server stores.
 * Missing folders and mind maps are skipped here and kept for the other computer.
 */
public final class SharedConfigSync {

	static final String SYNC_DIR = ".data/sync/";
	static final String UI_STATE = SYNC_DIR + "ui-state.properties";
	static final String EXPANDED = SYNC_DIR + "workspace-expanded.properties";
	static final String TODOIST_MAP = SYNC_DIR + "todoist-sync-map.properties";
	static final String TODOIST_LOCAL = SYNC_DIR + "todoist.local.properties";
	static final String ACCOUNT = SYNC_DIR + "twigmark-account.properties";
	static final String TIMELINE = SYNC_DIR + "timeline-sync.properties";
	static final String ENCRYPTION = SYNC_DIR + "encryption.properties";

	private static final String SIDE_ORDER = "org.freeplane.plugin.workspace.mindmapmode.side.tab.order";
	private static final String SIDE_HIDDEN = "org.freeplane.plugin.workspace.mindmapmode.side.tab.hidden";
	private static final String SIDE_SELECTED = "org.freeplane.plugin.workspace.mindmapmode.side.tab.selected";
	private static final String[] AUTO_KEYS = new String[] {
	        "format.side.tab.order",
	        "format.side.tab.hidden",
	        "format.side.tab.selected",
	        "workspace.maptabs.group.active",
	        "workspace.maptabs.group.direct",
	        "workspace.maptabs.group.active.memory",
	        "workspace.favorites.filter.active.group",
	        "workspace.favorites.filter.direct.only",
	        "workspace.favorites.filter.active.group.memory",
	        "workspace.nodepins.filter.active.group",
	        "workspace.nodepins.filter.direct.only",
	        "workspace.nodepins.filter.active.group.memory",
	        "tabbed_pane.width",
	        "tabbed_pane.collapsed"
	};

	private static final Set RESTORED_EXPANDED = new HashSet();
	private static final Set RESTORED_TODOIST = new HashSet();
	private static int applying;

	private SharedConfigSync() {
	}

	static boolean isSyncedPath(final String relativePath) {
		return UI_STATE.equals(relativePath) || EXPANDED.equals(relativePath) || TODOIST_MAP.equals(relativePath)
		        || TODOIST_LOCAL.equals(relativePath) || ACCOUNT.equals(relativePath) || TIMELINE.equals(relativePath)
		        || ENCRYPTION.equals(relativePath) || ".data/scanner.xml".equals(relativePath)
		        || ".data/formats.xml".equals(relativePath);
	}

	/** Shared preferences always travel under {@code .data/}, whichever folder this computer uses. */
	public static boolean isSharedLibraryPath(final String relativePath) {
		if (relativePath == null) {
			return false;
		}
		final String path = relativePath.replace('\\', '/');
		return TwigmarkSyncIgnore.SYNC_PATH.equals(path) || ".data/tag-colors.properties".equals(path)
		        || ".data/workspace-item-colors.properties".equals(path) || ".data/tag-groups.properties".equals(path)
		        || ".data/favorite-tag-groups.properties".equals(path) || ".data/map-tab-groups.properties".equals(path)
		        || isSessionOpenMapsPath(path) || ".data/auto.mmfilter".equals(path)
		        || ".data/ribbons/accelerator-windows.properties".equals(path)
		        || ".data/templates/standard.mm".equals(path) || isFavoritesSettingsPath(path) || isSyncedPath(path);
	}

	/**
	 * Library-root {@code data} and {@code _data} are this computer's config folders.
	 * Other files under {@code .data} stay local too. None of these belong on the server.
	 */
	public static boolean isLocalOnlyPath(final String relativePath) {
		if (relativePath == null || relativePath.length() == 0) {
			return false;
		}
		final String path = relativePath.replace('\\', '/');
		if ("data".equals(path) || path.startsWith("data/") || "_data".equals(path) || path.startsWith("_data/")) {
			return true;
		}
		if (".data".equals(path)) {
			return true;
		}
		return path.startsWith(".data/") && !isSharedLibraryPath(path);
	}

	static boolean isRootConfigDirectory(final String name) {
		return ".data".equals(name) || "data".equals(name) || "_data".equals(name);
	}

	/**
	 * Copy the live shared preferences into the library {@code .data} folder before a scan.
	 * A computer whose config folder is {@code data} still publishes the same server paths.
	 */
	public static synchronized void publishLiveShared(final File root) {
		copyShared(liveConfigDirectory(), stagingDirectory(root));
	}

	/** After a download, put the shared preferences back into this computer's config folder. */
	public static synchronized void applyDownloadedShared(final File root) {
		copyShared(stagingDirectory(root), liveConfigDirectory());
	}

	private static boolean isSessionOpenMapsPath(final String path) {
		if (path == null || !path.startsWith(".data/")) {
			return false;
		}
		final String name = path.substring(".data/".length());
		return name.startsWith("session-open-maps") && name.endsWith(".properties") && name.indexOf('/') < 0;
	}

	private static boolean isFavoritesSettingsPath(final String path) {
		final String prefix = ".data/";
		final String suffix = "/favorites.settings";
		if (path == null || !path.startsWith(prefix) || !path.endsWith(suffix)) {
			return false;
		}
		final String middle = path.substring(prefix.length(), path.length() - suffix.length());
		return middle.length() > 0 && middle.indexOf('/') < 0;
	}

	private static File stagingDirectory(final File root) {
		return root == null ? null : new File(root, ".data");
	}

	private static File liveConfigDirectory() {
		try {
			return MindMapDataRootResolver.getApplicationConfigDirectory();
		}
		catch (final Exception e) {
			return null;
		}
	}

	private static void copyShared(final File from, final File to) {
		if (from == null || to == null || !from.isDirectory() || sameDirectory(from, to)) {
			return;
		}
		if (!to.exists() && !to.mkdirs()) {
			return;
		}
		copyIfDifferent(new File(from, "tag-colors.properties"), new File(to, "tag-colors.properties"));
		copyIfDifferent(new File(from, "workspace-item-colors.properties"), new File(to, "workspace-item-colors.properties"));
		copyIfDifferent(new File(from, "tag-groups.properties"), new File(to, "tag-groups.properties"));
		copyIfDifferent(new File(from, "favorite-tag-groups.properties"), new File(to, "favorite-tag-groups.properties"));
		copyIfDifferent(new File(from, "map-tab-groups.properties"), new File(to, "map-tab-groups.properties"));
		copyIfDifferent(new File(from, "auto.mmfilter"), new File(to, "auto.mmfilter"));
		copyIfDifferent(new File(from, "scanner.xml"), new File(to, "scanner.xml"));
		copyIfDifferent(new File(from, "formats.xml"), new File(to, "formats.xml"));
		copyIfDifferent(new File(new File(from, "ribbons"), "accelerator-windows.properties"),
		        new File(new File(to, "ribbons"), "accelerator-windows.properties"));
		copyIfDifferent(new File(new File(from, "templates"), "standard.mm"),
		        new File(new File(to, "templates"), "standard.mm"));
		final File[] children = from.listFiles();
		if (children == null) {
			return;
		}
		for (int i = 0; i < children.length; i++) {
			final File child = children[i];
			final String name = child.getName();
			if (child.isFile() && name.startsWith("session-open-maps") && name.endsWith(".properties")) {
				copyIfDifferent(child, new File(to, name));
			}
			else if (child.isDirectory()) {
				copyIfDifferent(new File(child, "favorites.settings"), new File(new File(to, name), "favorites.settings"));
			}
		}
	}

	private static boolean sameDirectory(final File left, final File right) {
		try {
			return left.getCanonicalFile().equals(right.getCanonicalFile());
		}
		catch (final IOException e) {
			return left.getAbsoluteFile().equals(right.getAbsoluteFile());
		}
	}

	private static void copyIfDifferent(final File source, final File dest) {
		if (source == null || dest == null || !source.isFile()) {
			return;
		}
		final byte[] bytes = readBytes(source);
		if (bytes.length == 0 && source.length() > 0) {
			return;
		}
		writeIfChanged(dest, bytes);
	}

	/** Refresh portable files from the live settings before a scan or upload. */
	public static synchronized void export(final File root) {
		if (root == null || applying > 0) {
			return;
		}
		try {
			final File data = new File(root, ".data");
			writeIfChanged(new File(data, "sync/ui-state.properties"), uiStateBytes());
			writeIfChanged(new File(data, "sync/workspace-expanded.properties"), expandedBytes(root));
			writeIfChanged(new File(data, "sync/todoist-sync-map.properties"), todoistMapBytes(root));
			writeIfChanged(new File(data, "sync/todoist.local.properties"), todoistLocalBytes(root));
			writeIfChanged(new File(data, "sync/twigmark-account.properties"), accountBytes());
			writeIfChanged(new File(data, "sync/timeline-sync.properties"), timelineBytes());
			writeIfChanged(new File(data, "sync/encryption.properties"), encryptionBytes());
		}
		catch (final Exception e) {
			LogUtils.warn("Could not prepare shared settings for sync", e);
		}
	}

	/** Turn a downloaded portable copy into this computer's files. Missing paths are skipped. */
	public static synchronized void apply(final File root) {
		if (root == null) {
			return;
		}
		applying++;
		try {
			final File data = new File(root, ".data");
			final Map ui = readMap(new File(data, "sync/ui-state.properties"));
			applyUiKeys(ui);
			final int skippedExpanded = applyExpanded(root, new File(data, "sync/workspace-expanded.properties"));
			final int skippedTodoist = applyTodoistMap(root, new File(data, "sync/todoist-sync-map.properties"));
			applyTodoistLocal(root, new File(data, "sync/todoist.local.properties"));
			applyAccount(new File(data, "sync/twigmark-account.properties"));
			applyTimeline(new File(data, "sync/timeline-sync.properties"));
			applyEncryption(new File(data, "sync/encryption.properties"));
			if (skippedExpanded > 0 || skippedTodoist > 0) {
				LogUtils.info("Shared settings: skipped " + skippedExpanded + " missing folder(s) and " + skippedTodoist
				        + " missing mind map mapping(s)");
			}
			SyncedLayoutReload.schedule(value(ui, SIDE_ORDER), value(ui, SIDE_HIDDEN), value(ui, SIDE_SELECTED));
		}
		catch (final Exception e) {
			LogUtils.warn("Could not apply shared settings", e);
		}
		finally {
			applying--;
		}
	}

	private static byte[] uiStateBytes() {
		final Map map = new LinkedHashMap();
		final Properties user = loadProperties(userSettingsFile());
		put(map, SIDE_ORDER, user.getProperty(SIDE_ORDER, ""));
		put(map, SIDE_HIDDEN, user.getProperty(SIDE_HIDDEN, ""));
		put(map, SIDE_SELECTED, user.getProperty(SIDE_SELECTED, ""));
		final ResourceController rc = ResourceController.getResourceController();
		for (int i = 0; i < AUTO_KEYS.length; i++) {
			final String value = rc.getProperty(AUTO_KEYS[i], null);
			if (value != null) {
				put(map, AUTO_KEYS[i], value);
			}
		}
		return encode(map);
	}

	private static void applyUiKeys(final Map ui) {
		if (ui.isEmpty()) {
			return;
		}
		final ResourceController rc = ResourceController.getResourceController();
		for (int i = 0; i < AUTO_KEYS.length; i++) {
			if (ui.containsKey(AUTO_KEYS[i])) {
				rc.setProperty(AUTO_KEYS[i], value(ui, AUTO_KEYS[i]));
			}
		}
		try {
			rc.saveProperties();
		}
		catch (final Exception e) {
			LogUtils.warn("Could not save synced preference keys", e);
		}
		final File userFile = userSettingsFile();
		if (userFile == null) {
			return;
		}
		final Properties user = loadProperties(userFile);
		if (ui.containsKey(SIDE_ORDER)) {
			user.setProperty(SIDE_ORDER, value(ui, SIDE_ORDER));
		}
		if (ui.containsKey(SIDE_HIDDEN)) {
			user.setProperty(SIDE_HIDDEN, value(ui, SIDE_HIDDEN));
		}
		if (ui.containsKey(SIDE_SELECTED)) {
			user.setProperty(SIDE_SELECTED, value(ui, SIDE_SELECTED));
		}
		storeProperties(userFile, user, "user settings for the workspace");
	}

	private static boolean dropDamagedExpandedPath(final File root, final String relativePath) {
		if (org.freeplane.core.util.MindMapMojibakePath.isMisreadTwin(root, relativePath)) {
			return true;
		}
		if (!org.freeplane.core.util.MindMapMojibakePath.isDamagedLatin1(relativePath)) {
			return false;
		}
		final File file = fileForRelative(root, relativePath);
		return file == null || !file.exists();
	}

	private static byte[] expandedBytes(final File root) {
		final Map previous = readLines(new File(new File(root, ".data"), "sync/workspace-expanded.properties"));
		final Set live = new HashSet();
		final Properties props = loadProperties(new File(MindMapDataRootResolver.getApplicationConfigDirectory(),
		        "workspace-expanded.properties"));
		final String raw = props.getProperty("expanded", "");
		final String[] parts = raw.split("[|\\n,]");
		final List out = new ArrayList();
		final Set seen = new HashSet();
		for (int i = 0; i < parts.length; i++) {
			final String portable = expansionToPortable(root, parts[i].trim());
			if (portable != null && seen.add(portable)) {
				out.add(portable);
				live.add(portable);
			}
		}
		boolean restored = false;
		final Iterator it = previous.keySet().iterator();
		while (it.hasNext()) {
			final String line = (String) it.next();
			if (!line.startsWith("rel:") || seen.contains(line)) {
				continue;
			}
			if (dropDamagedExpandedPath(root, line.substring(4))) {
				continue;
			}
			final File file = fileForRelative(root, line.substring(4));
			if (file == null) {
				continue;
			}
			if (!file.exists()) {
				out.add(line);
				seen.add(line);
			}
			else if (RESTORED_EXPANDED.add(line)) {
				out.add(line);
				seen.add(line);
				live.add(line);
				restored = true;
			}
		}
		if (restored) {
			writeLiveExpanded(live, root);
		}
		final Map encoded = new LinkedHashMap();
		for (int i = 0; i < out.size(); i++) {
			encoded.put("p" + i, (String) out.get(i));
		}
		return encode(encoded);
	}

	private static int applyExpanded(final File root, final File portable) {
		if (portable == null || !portable.isFile()) {
			return 0;
		}
		final Map lines = readLines(portable);
		int skipped = 0;
		final StringBuffer live = new StringBuffer();
		final Iterator it = lines.keySet().iterator();
		while (it.hasNext()) {
			final String line = (String) it.next();
			if (line.startsWith("rel:") && dropDamagedExpandedPath(root, line.substring(4))) {
				continue;
			}
			final String absolute = expansionToAbsolute(root, line);
			if (absolute == null) {
				if (line.startsWith("rel:")) {
					skipped++;
				}
				continue;
			}
			if (live.length() > 0) {
				live.append('|');
			}
			live.append(absolute);
		}
		final File target = new File(MindMapDataRootResolver.getApplicationConfigDirectory(),
		        "workspace-expanded.properties");
		final Properties props = new Properties();
		props.setProperty("expanded", live.toString());
		storeProperties(target, props, "Docear workspace expanded folders");
		return skipped;
	}

	private static void writeLiveExpanded(final Set portableKeys, final File root) {
		final StringBuffer live = new StringBuffer();
		final Iterator it = portableKeys.iterator();
		while (it.hasNext()) {
			final String absolute = expansionToAbsolute(root, (String) it.next());
			if (absolute == null) {
				continue;
			}
			if (live.length() > 0) {
				live.append('|');
			}
			live.append(absolute);
		}
		final File target = new File(MindMapDataRootResolver.getApplicationConfigDirectory(),
		        "workspace-expanded.properties");
		final Properties props = loadProperties(target);
		props.setProperty("expanded", live.toString());
		storeProperties(target, props, "Docear workspace expanded folders");
	}

	private static byte[] todoistMapBytes(final File root) {
		final File live = new File(Compat.getApplicationUserDirectory(), "todoist-sync-map.properties");
		final File portableFile = new File(new File(root, ".data"), "sync/todoist-sync-map.properties");
		final Map previous = readMap(portableFile);
		final Map current = readMap(live);
		final Map merged = new LinkedHashMap();
		final Iterator previousIt = previous.entrySet().iterator();
		while (previousIt.hasNext()) {
			final Map.Entry entry = (Map.Entry) previousIt.next();
			final String key = (String) entry.getKey();
			final String rel = todoistRelative(root, key, (String) entry.getValue());
			if (rel == null) {
				continue;
			}
			final File file = fileForRelative(root, rel);
			if (file != null && !file.exists()) {
				merged.put(key, entry.getValue());
			}
		}
		final Iterator currentIt = current.entrySet().iterator();
		while (currentIt.hasNext()) {
			final Map.Entry entry = (Map.Entry) currentIt.next();
			final String key = (String) entry.getKey();
			final String value = (String) entry.getValue();
			final String portableKey = relativizeTodoistField(root, key);
			final String portableValue = key.startsWith("#task:") ? relativizeTodoistField(root, value) : value;
			if (portableKey == null || portableValue == null) {
				continue;
			}
			merged.put(portableKey, portableValue);
		}
		materializeTodoist(root, merged);
		return encode(merged);
	}

	private static void materializeTodoist(final File root, final Map portable) {
		final File live = new File(Compat.getApplicationUserDirectory(), "todoist-sync-map.properties");
		final Map current = readMap(live);
		boolean changed = false;
		final Iterator it = portable.entrySet().iterator();
		while (it.hasNext()) {
			final Map.Entry entry = (Map.Entry) it.next();
			final String key = (String) entry.getKey();
			if (key.startsWith("#task:")) {
				continue;
			}
			final String rel = pathPart(key);
			final File file = fileForRelative(root, rel);
			if (file == null || !file.exists()) {
				continue;
			}
			final String absoluteKey = file.getAbsolutePath() + key.substring(rel.length());
			if (!current.containsKey(absoluteKey) && RESTORED_TODOIST.add(key)) {
				current.put(absoluteKey, entry.getValue());
				changed = true;
			}
		}
		if (changed) {
			writeMap(live, current);
			TodoistMappingStore.reloadAfterSync();
		}
	}

	private static int applyTodoistMap(final File root, final File portable) {
		if (portable == null || !portable.isFile()) {
			return 0;
		}
		final Map source = readMap(portable);
		final Map live = new LinkedHashMap();
		int skipped = 0;
		final Iterator it = source.entrySet().iterator();
		while (it.hasNext()) {
			final Map.Entry entry = (Map.Entry) it.next();
			final String key = (String) entry.getKey();
			final String value = (String) entry.getValue();
			if (key.startsWith("#task:")) {
				final String absolute = absolutizeTodoistField(root, value);
				if (absolute == null) {
					skipped++;
					continue;
				}
				live.put(key, absolute);
			}
			else {
				final String absolute = absolutizeTodoistField(root, key);
				if (absolute == null) {
					skipped++;
					continue;
				}
				live.put(absolute, value);
			}
		}
		writeMap(new File(Compat.getApplicationUserDirectory(), "todoist-sync-map.properties"), live);
		TodoistMappingStore.reloadAfterSync();
		return skipped;
	}

	private static byte[] todoistLocalBytes(final File root) {
		final Properties props = loadProperties(new File(Compat.getApplicationUserDirectory(), "todoist.local.properties"));
		final Map map = new LinkedHashMap();
		final Iterator it = props.entrySet().iterator();
		while (it.hasNext()) {
			final Map.Entry entry = (Map.Entry) it.next();
			final String key = String.valueOf(entry.getKey());
			String value = String.valueOf(entry.getValue());
			if ("todoist.import_target".equals(key)) {
				final String repaired = org.freeplane.core.util.MindMapMojibakePath.repair(value);
				if (repaired != null && repaired.length() > 0) {
					value = repaired;
				}
				value = relativizePath(root, value);
			}
			put(map, key, value);
		}
		return encode(map);
	}

	private static void applyTodoistLocal(final File root, final File portable) {
		final Map source = readMap(portable);
		if (source.isEmpty()) {
			return;
		}
		final Properties props = new Properties();
		final Iterator it = source.entrySet().iterator();
		while (it.hasNext()) {
			final Map.Entry entry = (Map.Entry) it.next();
			String value = (String) entry.getValue();
			if ("todoist.import_target".equals(entry.getKey())) {
				final String repaired = org.freeplane.core.util.MindMapMojibakePath.repair(value);
				if (repaired != null && repaired.length() > 0) {
					value = repaired;
				}
				final File file = fileForRelative(root, value);
				if (file == null) {
					LogUtils.info("Todoist import target is outside the library and was skipped");
					continue;
				}
				if (!file.exists()) {
					LogUtils.info("Todoist import target is not on this computer yet");
				}
				value = file.getAbsolutePath();
			}
			props.setProperty((String) entry.getKey(), value);
		}
		storeProperties(new File(Compat.getApplicationUserDirectory(), "todoist.local.properties"), props,
		        "Todoist integration");
	}

	private static byte[] accountBytes() {
		final ResourceController rc = ResourceController.getResourceController();
		final Map map = new LinkedHashMap();
		put(map, "token", rc.getProperty(TwigmarkAuthClient.PROP_TOKEN, ""));
		put(map, "username", rc.getProperty(TwigmarkAuthClient.PROP_USERNAME, ""));
		put(map, "email", rc.getProperty(TwigmarkAuthClient.PROP_EMAIL, ""));
		put(map, "userId", rc.getProperty(TwigmarkAuthClient.PROP_USER_ID, ""));
		put(map, "apiBase", rc.getProperty(TwigmarkAuthClient.PROP_API_BASE, ""));
		if (value(map, "token").length() == 0) {
			final Properties file = loadProperties(new File(MindMapDataRootResolver.getApplicationConfigDirectory(),
			        "twigmark-account.properties"));
			put(map, "token", file.getProperty("token", ""));
			put(map, "username", file.getProperty("username", ""));
			put(map, "email", file.getProperty("email", ""));
			put(map, "userId", file.getProperty("userId", ""));
			put(map, "apiBase", file.getProperty("apiBase", ""));
		}
		return encode(map);
	}

	private static void applyAccount(final File portable) {
		final Map source = readMap(portable);
		if (value(source, "token").length() == 0) {
			return;
		}
		final ResourceController rc = ResourceController.getResourceController();
		rc.setProperty(TwigmarkAuthClient.PROP_TOKEN, value(source, "token"));
		rc.setProperty(TwigmarkAuthClient.PROP_USERNAME, value(source, "username"));
		rc.setProperty(TwigmarkAuthClient.PROP_EMAIL, value(source, "email"));
		rc.setProperty(TwigmarkAuthClient.PROP_USER_ID, value(source, "userId"));
		if (value(source, "apiBase").length() > 0) {
			rc.setProperty(TwigmarkAuthClient.PROP_API_BASE, value(source, "apiBase"));
		}
		final Properties props = new Properties();
		props.setProperty("token", value(source, "token"));
		props.setProperty("username", value(source, "username"));
		props.setProperty("email", value(source, "email"));
		props.setProperty("userId", value(source, "userId"));
		props.setProperty("apiBase", value(source, "apiBase"));
		storeProperties(new File(MindMapDataRootResolver.getApplicationConfigDirectory(), "twigmark-account.properties"),
		        props, "Twigmark account");
	}

	private static byte[] timelineBytes() {
		final TimelineSyncSettings settings = TimelineSyncSettings.load();
		final Map map = new LinkedHashMap();
		put(map, "enabled", Boolean.toString(settings.enabled));
		put(map, "auto", Boolean.toString(settings.auto));
		put(map, "url", settings.url);
		put(map, "username", settings.username);
		put(map, "password", settings.password);
		put(map, "softwareName", settings.softwareName);
		put(map, "tag", settings.tag);
		put(map, "private", Boolean.toString(settings.markPrivate));
		put(map, "token", settings.token);
		put(map, "tokenExp", Long.toString(settings.tokenExpMillis));
		return encode(map);
	}

	private static void applyTimeline(final File portable) {
		final Map source = readMap(portable);
		if (source.isEmpty()) {
			return;
		}
		long exp = 0L;
		try {
			exp = Long.parseLong(value(source, "tokenExp"));
		}
		catch (final Exception ignore) {
		}
		TimelineSyncSettings.importSynced(Boolean.parseBoolean(value(source, "enabled")),
		        Boolean.parseBoolean(value(source, "auto")), value(source, "url"), value(source, "username"),
		        value(source, "password"), value(source, "softwareName"), value(source, "tag"),
		        Boolean.parseBoolean(value(source, "private")), value(source, "token"), exp);
	}

	private static byte[] encryptionBytes() {
		final Map map = new LinkedHashMap();
		try {
			put(map, "password", EncryptionConfig.getPassword());
		}
		catch (final Exception e) {
			LogUtils.warn("Encryption password on this computer could not be read for sync");
			final File existing = new File(new File(MindMapDataRootResolver.getApplicationConfigDirectory(), "sync"),
			        "encryption.properties");
			if (existing.isFile()) {
				return readBytes(existing);
			}
		}
		return encode(map);
	}

	private static void applyEncryption(final File portable) {
		final Map source = readMap(portable);
		if (!source.containsKey("password")) {
			return;
		}
		try {
			EncryptionConfig.setPassword(value(source, "password"));
		}
		catch (final Exception e) {
			LogUtils.warn("Could not store the synced encryption password on this computer");
		}
	}

	private static String expansionToPortable(final File root, final String key) {
		if (key == null || key.length() == 0) {
			return null;
		}
		if (key.startsWith("node:") || key.startsWith("rel:")) {
			return key;
		}
		if (!key.startsWith("file:")) {
			return null;
		}
		try {
			final File file = new File(URI.create(key));
			final String rel = relativeUnder(root, file);
			return rel == null ? null : "rel:" + rel;
		}
		catch (final Exception e) {
			return null;
		}
	}

	private static String expansionToAbsolute(final File root, final String portable) {
		if (portable == null || portable.length() == 0) {
			return null;
		}
		if (portable.startsWith("node:")) {
			return portable;
		}
		if (!portable.startsWith("rel:")) {
			return null;
		}
		final File file = fileForRelative(root, portable.substring(4));
		if (file == null || !file.exists()) {
			return null;
		}
		try {
			return file.getCanonicalFile().toURI().toString();
		}
		catch (final Exception e) {
			return file.getAbsoluteFile().toURI().toString();
		}
	}

	private static String relativizeTodoistField(final File root, final String field) {
		if (field == null) {
			return null;
		}
		if (field.startsWith("#task:")) {
			return field;
		}
		final int sep = field.lastIndexOf('|');
		final String path = sep < 0 ? field : field.substring(0, sep);
		final String tail = sep < 0 ? "" : field.substring(sep);
		if (path.indexOf(':') < 0 && !path.startsWith("/") && !path.startsWith("\\")) {
			return field;
		}
		final String rel = relativeUnder(root, new File(path));
		if (rel == null) {
			return null;
		}
		return rel + tail;
	}

	private static String absolutizeTodoistField(final File root, final String field) {
		if (field == null || field.startsWith("#task:")) {
			return field;
		}
		final int sep = field.lastIndexOf('|');
		final String path = sep < 0 ? field : field.substring(0, sep);
		final String tail = sep < 0 ? "" : field.substring(sep);
		if (path.indexOf(':') >= 0 || path.startsWith("/") || path.startsWith("\\")) {
			final File file = new File(path);
			return file.exists() ? file.getAbsolutePath() + tail : null;
		}
		final File file = fileForRelative(root, path);
		if (file == null || !file.exists()) {
			return null;
		}
		return file.getAbsolutePath() + tail;
	}

	private static String todoistRelative(final File root, final String key, final String value) {
		final String field = key.startsWith("#task:") ? value : key;
		final String portable = relativizeTodoistField(root, field);
		if (portable == null) {
			return null;
		}
		return pathPart(portable);
	}

	private static String pathPart(final String field) {
		final int sep = field.lastIndexOf('|');
		return sep < 0 ? field : field.substring(0, sep);
	}

	private static String relativizePath(final File root, final String path) {
		if (path == null || path.trim().length() == 0) {
			return "";
		}
		final String rel = relativeUnder(root, new File(path.trim()));
		return rel == null ? path.trim() : rel;
	}

	private static String relativeUnder(final File root, final File file) {
		try {
			final String rootPath = root.getCanonicalPath();
			final String filePath = file.getCanonicalPath();
			final String rootNorm = rootPath.endsWith(File.separator) ? rootPath : rootPath + File.separator;
			if (!filePath.equals(rootPath) && !filePath.startsWith(rootNorm)) {
				return null;
			}
			String rel = filePath.equals(rootPath) ? "" : filePath.substring(rootNorm.length());
			return rel.replace('\\', '/');
		}
		catch (final Exception e) {
			return null;
		}
	}

	private static File fileForRelative(final File root, final String relative) {
		if (relative == null || relative.indexOf("..") >= 0 || relative.indexOf(':') >= 0) {
			return null;
		}
		final File file = new File(root, relative.replace('/', File.separatorChar));
		try {
			final String rootPath = root.getCanonicalPath();
			final String filePath = file.getCanonicalPath();
			if (!filePath.equals(rootPath) && !filePath.startsWith(rootPath + File.separator)) {
				return null;
			}
			return file;
		}
		catch (final Exception e) {
			return null;
		}
	}

	private static File userSettingsFile() {
		final File users = new File(MindMapDataRootResolver.getApplicationConfigDirectory(), "users");
		final File local = new File(new File(users, "local"), "user.settings");
		if (local.isFile()) {
			return local;
		}
		final File[] children = users.listFiles();
		if (children == null) {
			return local;
		}
		for (int i = 0; i < children.length; i++) {
			final File candidate = new File(children[i], "user.settings");
			if (candidate.isFile()) {
				return candidate;
			}
		}
		return local;
	}

	private static void put(final Map map, final String key, final String value) {
		map.put(key, value == null ? "" : value);
	}

	private static String value(final Map map, final String key) {
		final Object raw = map.get(key);
		return raw == null ? "" : String.valueOf(raw);
	}

	private static byte[] encode(final Map map) {
		final StringBuffer sb = new StringBuffer();
		final Iterator it = map.entrySet().iterator();
		while (it.hasNext()) {
			final Map.Entry entry = (Map.Entry) it.next();
			sb.append(escape(String.valueOf(entry.getKey())));
			sb.append('=');
			sb.append(escape(String.valueOf(entry.getValue())));
			sb.append('\n');
		}
		return sb.toString().getBytes(java.nio.charset.Charset.forName("UTF-8"));
	}

	private static Map readLines(final File file) {
		final Map map = readMap(file);
		final Map lines = new LinkedHashMap();
		final Iterator it = map.values().iterator();
		while (it.hasNext()) {
			final String line = (String) it.next();
			if (line.length() > 0) {
				lines.put(line, line);
			}
		}
		return lines;
	}

	private static Map readMap(final File file) {
		final Map map = new LinkedHashMap();
		if (file == null || !file.isFile()) {
			return map;
		}
		InputStreamReader reader = null;
		try {
			reader = new InputStreamReader(new FileInputStream(file), "UTF-8");
			final StringBuffer sb = new StringBuffer();
			final char[] buf = new char[2048];
			int n;
			while ((n = reader.read(buf)) >= 0) {
				sb.append(buf, 0, n);
			}
			final String[] lines = sb.toString().split("\n");
			for (int i = 0; i < lines.length; i++) {
				final String line = lines[i].trim();
				if (line.length() == 0 || (line.startsWith("#") && !line.startsWith("#task:"))) {
					continue;
				}
				final int eq = line.indexOf('=');
				if (eq <= 0) {
					continue;
				}
				map.put(unescape(line.substring(0, eq)), unescape(line.substring(eq + 1)));
			}
		}
		catch (final Exception e) {
			LogUtils.warn("Could not read " + file.getName());
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (final IOException ignore) {
				}
			}
		}
		return map;
	}

	private static void writeMap(final File file, final Map map) {
		writeIfChanged(file, encode(map));
	}

	private static void writeIfChanged(final File file, final byte[] data) {
		try {
			if (file.isFile() && Arrays.equals(readBytes(file), data)) {
				return;
			}
			final File parent = file.getParentFile();
			if (parent != null && !parent.exists()) {
				parent.mkdirs();
			}
			org.freeplane.core.util.FileWriteUnlock.prepare(file);
			final FileOutputStream out = new FileOutputStream(file);
			try {
				out.write(data);
			}
			finally {
				out.close();
			}
		}
		catch (final Exception e) {
			LogUtils.warn("Could not write " + file.getName());
		}
	}

	private static byte[] readBytes(final File file) {
		FileInputStream in = null;
		try {
			in = new FileInputStream(file);
			final byte[] data = new byte[(int) file.length()];
			int off = 0;
			while (off < data.length) {
				final int n = in.read(data, off, data.length - off);
				if (n < 0) {
					break;
				}
				off += n;
			}
			return data;
		}
		catch (final Exception e) {
			return new byte[0];
		}
		finally {
			if (in != null) {
				try {
					in.close();
				}
				catch (final IOException ignore) {
				}
			}
		}
	}

	private static Properties loadProperties(final File file) {
		final Properties props = new Properties();
		if (file == null || !file.isFile()) {
			return props;
		}
		InputStreamReader reader = null;
		try {
			reader = new InputStreamReader(new FileInputStream(file), "UTF-8");
			props.load(reader);
		}
		catch (final Exception ignore) {
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (final IOException ignore) {
				}
			}
		}
		return props;
	}

	private static void storeProperties(final File file, final Properties props, final String comment) {
		OutputStreamWriter writer = null;
		try {
			final File parent = file.getParentFile();
			if (parent != null && !parent.exists()) {
				parent.mkdirs();
			}
			org.freeplane.core.util.FileWriteUnlock.prepare(file);
			writer = new OutputStreamWriter(new FileOutputStream(file), "UTF-8");
			props.store(writer, comment);
		}
		catch (final Exception e) {
			LogUtils.warn("Could not store " + file.getName());
		}
		finally {
			if (writer != null) {
				try {
					writer.close();
				}
				catch (final IOException ignore) {
				}
			}
		}
	}

	private static String escape(final String value) {
		return value.replace("\\", "\\\\").replace("\n", "\\n").replace("=", "\\=");
	}

	private static String unescape(final String value) {
		final StringBuffer sb = new StringBuffer();
		boolean escaped = false;
		for (int i = 0; i < value.length(); i++) {
			final char c = value.charAt(i);
			if (escaped) {
				sb.append(c == 'n' ? '\n' : c);
				escaped = false;
			}
			else if (c == '\\') {
				escaped = true;
			}
			else {
				sb.append(c);
			}
		}
		if (escaped) {
			sb.append('\\');
		}
		return sb.toString();
	}
}
