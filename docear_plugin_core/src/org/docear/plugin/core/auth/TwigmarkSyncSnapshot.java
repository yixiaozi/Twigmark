package org.docear.plugin.core.auth;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.freeplane.core.util.MindMapDataRootResolver;

/**
 * Compares the working folder with the tree remembered after the last
 * successful sync. Size and modification time are enough to say a file changed.
 */
public final class TwigmarkSyncSnapshot {
	public static final class Change {
		public final String kind;
		public final String path;
		public final String fromPath;
		public final boolean directory;

		public Change(final String kind, final String path) {
			this(kind, path, "", false);
		}

		public Change(final String kind, final String path, final String fromPath, final boolean directory) {
			this.kind = kind;
			this.path = path;
			this.fromPath = fromPath == null ? "" : fromPath;
			this.directory = directory;
		}

		public String label() {
			if ("更名".equals(kind) && fromPath.length() > 0) {
				return "更名  " + fromPath + "  →  " + path;
			}
			return kind + "  " + path;
		}

		public String fileName() {
			final int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
			return slash >= 0 ? path.substring(slash + 1) : path;
		}

		public String toString() {
			if ("更名".equals(kind)) {
				return label();
			}
			return kind + "  " + fileName();
		}
	}

	public static final class Delta {
		public final boolean hasBaseline;
		public final int changed;
		public final List lines;
		public final List changes;

		public Delta(final boolean hasBaseline, final int changed) {
			this(hasBaseline, changed, new ArrayList(), new ArrayList());
		}

		public Delta(final boolean hasBaseline, final int changed, final List lines) {
			this(hasBaseline, changed, lines, new ArrayList());
		}

		public Delta(final boolean hasBaseline, final int changed, final List lines, final List changes) {
			this.hasBaseline = hasBaseline;
			this.changed = changed;
			this.lines = lines == null ? new ArrayList() : lines;
			this.changes = changes == null ? new ArrayList() : changes;
		}

		public String hoverHtml() {
			if (!hasBaseline) {
				return "还没有和上次同步比对过";
			}
			if (lines.isEmpty()) {
				return "没有未提交的文件";
			}
			final StringBuilder html = new StringBuilder("<html>");
			final int limit = Math.min(lines.size(), 24);
			for (int i = 0; i < limit; i++) {
				if (i > 0) {
					html.append("<br>");
				}
				html.append(escapeHtml(String.valueOf(lines.get(i))));
			}
			if (lines.size() > limit) {
				html.append("<br>还有 ").append(lines.size() - limit).append(" 个");
			}
			html.append("</html>");
			return html.toString();
		}

		private static String escapeHtml(final String text) {
			return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
		}
	}

	private TwigmarkSyncSnapshot() {
	}

	public static synchronized Delta compare(final File root) {
		final File store = storeFile();
		if (store == null || !store.isFile() || root == null || !root.isDirectory()) {
			return new Delta(false, 0);
		}
		final Map baseline = read(store);
		final Map current = currentMap(root);
		final List lines = new ArrayList();
		final List changes = new ArrayList();
		final Iterator currentIt = current.entrySet().iterator();
		while (currentIt.hasNext()) {
			final Map.Entry entry = (Map.Entry) currentIt.next();
			final Object previous = baseline.get(entry.getKey());
			if (!entry.getValue().equals(previous)) {
				final TwigmarkSyncSnapshot.Change change = new Change(previous == null ? "新增" : "修改",
				        String.valueOf(entry.getKey()));
				changes.add(change);
				lines.add(change.label());
			}
		}
		final Iterator baseIt = baseline.keySet().iterator();
		while (baseIt.hasNext()) {
			final Object key = baseIt.next();
			if (!current.containsKey(key)) {
				final TwigmarkSyncSnapshot.Change change = new Change("删除", String.valueOf(key));
				changes.add(change);
				lines.add(change.label());
			}
		}
		final List folded = foldRenames(changes, baseline, current, root);
		lines.clear();
		for (int i = 0; i < folded.size(); i++) {
			lines.add(((Change) folded.get(i)).label());
		}
		Collections.sort(lines);
		Collections.sort(folded, new java.util.Comparator() {
			public int compare(final Object a, final Object b) {
				return ((Change) a).label().compareTo(((Change) b).label());
			}
		});
		return new Delta(true, lines.size(), lines, folded);
	}

	/**
	 * Turn a directory rename into one 更名 row, and a file rename into 更名
	 * instead of a delete plus an add. {@code older} and {@code newer} map path to
	 * a content signature (fingerprint or blob hash).
	 */
	public static List foldRenames(final List changes, final Map older, final Map newer) {
		return foldRenames(changes, older, newer, null);
	}

	public static List foldRenames(final List changes, final Map older, final Map newer, final File root) {
		final List modified = new ArrayList();
		final List deleted = new ArrayList();
		final List added = new ArrayList();
		if (changes != null) {
			for (int i = 0; i < changes.size(); i++) {
				final Change change = (Change) changes.get(i);
				if ("删除".equals(change.kind)) {
					deleted.add(change.path);
				}
				else if ("新增".equals(change.kind)) {
					added.add(change.path);
				}
				else {
					modified.add(change);
				}
			}
		}
		final Set deletedLeft = new HashSet(deleted);
		final Set addedLeft = new HashSet(added);
		final List folded = new ArrayList();
		final List dirRenames = directoryRenames(deletedLeft, addedLeft, older, newer);
		for (int i = 0; i < dirRenames.size(); i++) {
			final String[] pair = (String[]) dirRenames.get(i);
			folded.add(new Change("更名", pair[1], pair[0], true));
			markCovered(deletedLeft, pair[0]);
			markCovered(addedLeft, pair[1]);
			addEditedInside(folded, modified, pair[0], pair[1], older, newer);
		}
		pairFileRenames(folded, deletedLeft, addedLeft, older, newer, root);
		final Iterator deletedIt = deletedLeft.iterator();
		while (deletedIt.hasNext()) {
			folded.add(new Change("删除", String.valueOf(deletedIt.next())));
		}
		final Iterator addedIt = addedLeft.iterator();
		while (addedIt.hasNext()) {
			folded.add(new Change("新增", String.valueOf(addedIt.next())));
		}
		folded.addAll(modified);
		return folded;
	}

	private static List directoryRenames(final Set deleted, final Set added, final Map older, final Map newer) {
		final List candidates = new ArrayList();
		final Iterator deletedIt = deleted.iterator();
		while (deletedIt.hasNext()) {
			String dir = parentOf(String.valueOf(deletedIt.next()));
			while (dir.length() > 0) {
				if (!candidates.contains(dir)) {
					candidates.add(dir);
				}
				dir = parentOf(dir);
			}
		}
		Collections.sort(candidates, new java.util.Comparator() {
			public int compare(final Object a, final Object b) {
				return String.valueOf(a).length() - String.valueOf(b).length();
			}
		});
		final List chosen = new ArrayList();
		for (int i = 0; i < candidates.size(); i++) {
			final String oldDir = String.valueOf(candidates.get(i));
			if (coveredBy(chosen, oldDir)) {
				continue;
			}
			final String newDir = matchingNewDir(oldDir, deleted, added, older, newer);
			if (newDir != null) {
				chosen.add(new String[] { oldDir, newDir });
			}
		}
		return chosen;
	}

	private static String matchingNewDir(final String oldDir, final Set deleted, final Set added, final Map older,
	        final Map newer) {
		if (hasPathUnder(newer, oldDir) || older == null || newer == null) {
			return null;
		}
		final Set oldRels = relativePaths(deleted, oldDir);
		if (oldRels.isEmpty() || !oldRels.equals(relativePaths(keysUnder(older, oldDir), oldDir))) {
			return null;
		}
		String found = null;
		final Iterator addedIt = added.iterator();
		while (addedIt.hasNext()) {
			final String path = String.valueOf(addedIt.next());
			final String rel = relativeIfUnderParentSwap(path, oldRels);
			if (rel == null) {
				continue;
			}
			final String candidate = path.substring(0, path.length() - rel.length() - 1);
			if (candidate.length() == 0 || candidate.equals(oldDir) || hasPathUnder(older, candidate)) {
				continue;
			}
			if (!oldRels.equals(relativePaths(keysUnder(newer, candidate), candidate))) {
				continue;
			}
			if (!oldRels.equals(relativePaths(added, candidate))) {
				continue;
			}
			if (found != null && !found.equals(candidate)) {
				return null;
			}
			found = candidate;
		}
		return found;
	}

	private static String relativeIfUnderParentSwap(final String path, final Set oldRels) {
		String found = null;
		final Iterator it = oldRels.iterator();
		while (it.hasNext()) {
			final String rel = String.valueOf(it.next());
			if (path.endsWith("/" + rel) && (found == null || rel.length() > found.length())) {
				found = rel;
			}
		}
		return found;
	}

	private static void addEditedInside(final List folded, final List modified, final String oldDir, final String newDir,
	        final Map older, final Map newer) {
		if (older == null || newer == null) {
			return;
		}
		final Iterator it = newer.entrySet().iterator();
		while (it.hasNext()) {
			final Map.Entry entry = (Map.Entry) it.next();
			final String path = String.valueOf(entry.getKey());
			if (!under(path, newDir)) {
				continue;
			}
			final String oldPath = oldDir + path.substring(newDir.length());
			final Object before = older.get(oldPath);
			if (before != null && !before.equals(entry.getValue()) && !containsPath(modified, path)) {
				folded.add(new Change("修改", path));
			}
		}
	}

	private static void pairFileRenames(final List folded, final Set deletedLeft, final Set addedLeft, final Map older,
	        final Map newer, final File root) {
		final List deleted = new ArrayList(deletedLeft);
		final List added = new ArrayList(addedLeft);
		final Set usedAdded = new HashSet();
		for (int i = 0; i < deleted.size(); i++) {
			final String oldPath = String.valueOf(deleted.get(i));
			final String signature = signatureOf(older, oldPath);
			if (signature.length() == 0) {
				continue;
			}
			String match = uniqueAdded(added, usedAdded, newer, signature, fileNameOf(oldPath));
			if (match == null) {
				match = uniqueAdded(added, usedAdded, newer, signature, null);
			}
			if (match == null) {
				continue;
			}
			usedAdded.add(match);
			deletedLeft.remove(oldPath);
			addedLeft.remove(match);
			folded.add(new Change("更名", match, oldPath, false));
		}
		pairSimilarRenames(folded, deletedLeft, addedLeft, root);
	}

	/** A rename that also rewrote the file no longer has the old size and time. */
	private static void pairSimilarRenames(final List folded, final Set deletedLeft, final Set addedLeft,
	        final File root) {
		if (root == null || deletedLeft.isEmpty() || addedLeft.isEmpty()) {
			return;
		}
		final List deleted = new ArrayList(deletedLeft);
		final List added = new ArrayList(addedLeft);
		final Set usedAdded = new HashSet();
		final String commitId = lastCommitId();
		for (int i = 0; i < deleted.size() && i < 40; i++) {
			final String oldPath = String.valueOf(deleted.get(i));
			final byte[] before = previousBytes(root, commitId, oldPath);
			String match = null;
			int matches = 0;
			for (int j = 0; j < added.size(); j++) {
				final String newPath = String.valueOf(added.get(j));
				if (usedAdded.contains(newPath) || !sameExtension(oldPath, newPath)) {
					continue;
				}
				final byte[] after = currentBytes(root, newPath);
				if (!similarRename(oldPath, newPath, before, after)) {
					continue;
				}
				matches++;
				match = newPath;
				if (matches > 1) {
					break;
				}
			}
			if (matches != 1 || match == null) {
				continue;
			}
			usedAdded.add(match);
			deletedLeft.remove(oldPath);
			addedLeft.remove(match);
			folded.add(new Change("更名", match, oldPath, false));
		}
	}

	private static boolean similarRename(final String oldPath, final String newPath, final byte[] before,
	        final byte[] after) {
		if (after == null) {
			return false;
		}
		if (before != null && before.length > 0) {
			if (java.util.Arrays.equals(before, after)) {
				return true;
			}
			if (oldPath.toLowerCase().endsWith(".mm") && newPath.toLowerCase().endsWith(".mm")) {
				return sameMindMap(before, after);
			}
			return false;
		}
		return relatedNameInSameFolder(oldPath, newPath);
	}

	private static boolean sameMindMap(final byte[] before, final byte[] after) {
		final Set oldIds = nodeIds(before);
		final Set newIds = nodeIds(after);
		if (oldIds.isEmpty() || newIds.isEmpty()) {
			return false;
		}
		int overlap = 0;
		final Iterator it = oldIds.iterator();
		while (it.hasNext()) {
			if (newIds.contains(it.next())) {
				overlap++;
			}
		}
		final int smaller = Math.min(oldIds.size(), newIds.size());
		return overlap > 0 && overlap * 5 >= smaller * 3;
	}

	private static Set nodeIds(final byte[] data) {
		final Set ids = new HashSet();
		final String text = new String(data, java.nio.charset.Charset.forName("UTF-8"));
		int from = 0;
		while (true) {
			final int at = text.indexOf("ID=\"", from);
			if (at < 0) {
				break;
			}
			final int start = at + 4;
			final int end = text.indexOf('"', start);
			if (end < 0) {
				break;
			}
			ids.add(text.substring(start, end));
			from = end + 1;
		}
		return ids;
	}

	private static boolean relatedNameInSameFolder(final String oldPath, final String newPath) {
		if (!parentOf(oldPath).equals(parentOf(newPath))) {
			return false;
		}
		final String oldStem = stemOf(oldPath);
		final String newStem = stemOf(newPath);
		if (oldStem.length() == 0 || newStem.length() == 0) {
			return false;
		}
		return newStem.startsWith(oldStem) || oldStem.startsWith(newStem);
	}

	private static boolean sameExtension(final String left, final String right) {
		return extensionOf(left).equals(extensionOf(right));
	}

	private static String extensionOf(final String path) {
		final String name = fileNameOf(path).toLowerCase();
		final int dot = name.lastIndexOf('.');
		return dot < 0 ? "" : name.substring(dot);
	}

	private static String stemOf(final String path) {
		final String name = fileNameOf(path);
		final int dot = name.lastIndexOf('.');
		return dot <= 0 ? name : name.substring(0, dot);
	}

	private static byte[] currentBytes(final File root, final String path) {
		final File file = new File(root, path.replace('/', File.separatorChar));
		return readLimited(file);
	}

	private static byte[] previousBytes(final File root, final String commitId, final String path) {
		final String hash = baseHash(commitId, path);
		if (hash != null) {
			final File cached = new File(new File(System.getProperty("java.io.tmpdir"), "twigmark-sync-blobs"),
			        hash + ".mm");
			final byte[] cachedBytes = readLimited(cached);
			if (cachedBytes != null) {
				return cachedBytes;
			}
		}
		return gitBytes(root, path);
	}

	private static byte[] gitBytes(final File root, final String path) {
		Process process = null;
		try {
			process = Runtime.getRuntime().exec(new String[] { "git", "-C", root.getAbsolutePath(), "show",
			        "HEAD:" + path });
			final java.io.InputStream in = process.getInputStream();
			final java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
			final byte[] buf = new byte[8192];
			int n;
			int total = 0;
			while ((n = in.read(buf)) >= 0) {
				total += n;
				if (total > 2 * 1024 * 1024) {
					process.destroy();
					return null;
				}
				out.write(buf, 0, n);
			}
			if (process.waitFor() != 0) {
				return null;
			}
			return out.toByteArray();
		}
		catch (Exception ex) {
			return null;
		}
		finally {
			if (process != null) {
				process.destroy();
			}
		}
	}

	private static byte[] readLimited(final File file) {
		if (file == null || !file.isFile() || file.length() <= 0 || file.length() > 2 * 1024 * 1024) {
			return null;
		}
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
			return off == data.length ? data : null;
		}
		catch (Exception ex) {
			return null;
		}
		finally {
			if (in != null) {
				try {
					in.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	private static String uniqueAdded(final List added, final Set usedAdded, final Map newer, final String signature,
	        final String fileName) {
		String found = null;
		for (int i = 0; i < added.size(); i++) {
			final String path = String.valueOf(added.get(i));
			if (usedAdded.contains(path) || !signature.equals(signatureOf(newer, path))) {
				continue;
			}
			if (fileName != null && !fileName.equals(fileNameOf(path))) {
				continue;
			}
			if (found != null) {
				return null;
			}
			found = path;
		}
		return found;
	}

	private static String signatureOf(final Map signatures, final String path) {
		if (signatures == null || path == null) {
			return "";
		}
		final Object value = signatures.get(path);
		return value == null ? "" : String.valueOf(value);
	}

	private static boolean containsPath(final List changes, final String path) {
		for (int i = 0; i < changes.size(); i++) {
			if (path.equals(((Change) changes.get(i)).path)) {
				return true;
			}
		}
		return false;
	}

	private static void markCovered(final Set paths, final String dir) {
		final Iterator it = paths.iterator();
		while (it.hasNext()) {
			if (under(String.valueOf(it.next()), dir)) {
				it.remove();
			}
		}
	}

	private static boolean coveredBy(final List chosen, final String dir) {
		for (int i = 0; i < chosen.size(); i++) {
			final String[] pair = (String[]) chosen.get(i);
			if (dir.equals(pair[0]) || under(dir, pair[0])) {
				return true;
			}
		}
		return false;
	}

	private static Set relativePaths(final Set paths, final String dir) {
		final Set rels = new HashSet();
		final Iterator it = paths.iterator();
		while (it.hasNext()) {
			final String path = String.valueOf(it.next());
			if (under(path, dir)) {
				rels.add(path.substring(dir.length() + 1));
			}
		}
		return rels;
	}

	private static Set keysUnder(final Map map, final String dir) {
		final Set keys = new HashSet();
		if (map == null) {
			return keys;
		}
		final Iterator it = map.keySet().iterator();
		while (it.hasNext()) {
			final String path = String.valueOf(it.next());
			if (under(path, dir)) {
				keys.add(path);
			}
		}
		return keys;
	}

	private static boolean hasPathUnder(final Map map, final String dir) {
		return !keysUnder(map, dir).isEmpty();
	}

	private static boolean under(final String path, final String dir) {
		return path != null && dir != null && path.startsWith(dir + "/");
	}

	private static String parentOf(final String path) {
		if (path == null) {
			return "";
		}
		final int slash = path.lastIndexOf('/');
		return slash <= 0 ? "" : path.substring(0, slash);
	}

	private static String fileNameOf(final String path) {
		final int slash = path == null ? -1 : path.lastIndexOf('/');
		return slash >= 0 ? path.substring(slash + 1) : String.valueOf(path);
	}

	public static void remember(final File root) {
		remember(root, null);
	}

	public static synchronized void remember(final File root, final String commitId) {
		final File store = storeFile();
		if (store == null || root == null || !root.isDirectory()) {
			return;
		}
		final String keptCommit = commitId == null ? lastCommitId() : commitId;
		write(currentMap(root), keptCommit, lastRevision());
	}

	public static synchronized String lastCommitId() {
		final File store = storeFile();
		if (store == null || !store.isFile()) {
			return "";
		}
		return readCommitId(store);
	}

	/** Live content revision last pulled or published. 0 when this computer has not seen one. */
	public static synchronized int lastRevision() {
		final File store = storeFile();
		if (store == null || !store.isFile()) {
			return 0;
		}
		return readRevision(store);
	}

	/** Keep fingerprints and only record the new history commit. */
	public static synchronized void rememberCommit(final String commitId) {
		final File store = storeFile();
		if (store == null) {
			return;
		}
		final Map map = store.isFile() ? read(store) : new HashMap();
		write(map, commitId == null ? "" : commitId, lastRevision());
	}

	public static synchronized void rememberRevision(final int revision) {
		final File store = storeFile();
		if (store == null) {
			return;
		}
		final Map map = store.isFile() ? read(store) : new HashMap();
		write(map, lastCommitId(), revision);
	}

	/**
	 * Record fingerprints for files that now match the server, and drop deleted paths.
	 * Other local edits keep their previous fingerprint.
	 */
	public static synchronized void markSynced(final File root, final List files, final List deletedPaths) {
		final File store = storeFile();
		if (store == null || root == null) {
			return;
		}
		final Map map = store.isFile() ? read(store) : new HashMap();
		if (files != null) {
			for (int i = 0; i < files.size(); i++) {
				final File file = (File) files.get(i);
				if (file == null || !file.isFile()) {
					continue;
				}
				final String path = TwigmarkAuthClient.syncRelativePath(root, file).replace('\t', ' ');
				map.put(path, file.length() + ":" + file.lastModified());
			}
		}
		if (deletedPaths != null) {
			for (int i = 0; i < deletedPaths.size(); i++) {
				map.remove(String.valueOf(deletedPaths.get(i)));
			}
		}
		write(map, lastCommitId());
	}

	/** Treat the file's current size and time as already synced, without changing the commit. */
	public static synchronized void acceptCurrent(final File root, final File file) {
		final File store = storeFile();
		if (store == null || root == null || file == null || !file.isFile()) {
			return;
		}
		final Map map = store.isFile() ? read(store) : new HashMap();
		final String path = TwigmarkAuthClient.syncRelativePath(root, file).replace('\t', ' ');
		map.put(path, file.length() + ":" + file.lastModified());
		write(map, lastCommitId(), lastRevision());
	}

	/** Path to size:mtime for files recorded at the last sync. */
	public static synchronized Map fingerprints() {
		final File store = storeFile();
		if (store == null || !store.isFile()) {
			return new HashMap();
		}
		return read(store);
	}

	/**
	 * Record the server commit and refresh fingerprints for files taken from that commit.
	 * Local edits that were not in {@code updatedFiles} keep their old fingerprint.
	 */
	public static synchronized void applyMerge(final File root, final String commitId, final List updatedFiles) {
		final File store = storeFile();
		if (store == null || root == null) {
			return;
		}
		final Map map = store.isFile() ? read(store) : new HashMap();
		if (updatedFiles != null) {
			for (int i = 0; i < updatedFiles.size(); i++) {
				final File file = (File) updatedFiles.get(i);
				if (file == null || !file.isFile()) {
					continue;
				}
				final String path = TwigmarkAuthClient.syncRelativePath(root, file).replace('\t', ' ');
				map.put(path, file.length() + ":" + file.lastModified());
			}
		}
		write(map, commitId == null ? "" : commitId, lastRevision());
	}

	private static Map currentMap(final File root) {
		final Map map = new HashMap();
		final List files = TwigmarkAuthClient.listSyncFiles(root);
		for (int i = 0; i < files.size(); i++) {
			final File file = (File) files.get(i);
			final String path = TwigmarkAuthClient.syncRelativePath(root, file).replace('\t', ' ');
			map.put(path, file.length() + ":" + file.lastModified());
		}
		return map;
	}

	private static Map read(final File store) {
		final Map map = new HashMap();
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(store), "UTF-8"));
			String line;
			while ((line = reader.readLine()) != null) {
				if (line.startsWith("#")) {
					continue;
				}
				final int tab = line.lastIndexOf('\t');
				if (tab <= 0) {
					continue;
				}
				map.put(line.substring(0, tab), line.substring(tab + 1));
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (Exception ignored) {
				}
			}
		}
		return map;
	}

	private static String readCommitId(final File store) {
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(store), "UTF-8"));
			String line;
			while ((line = reader.readLine()) != null) {
				if (line.startsWith("#commit\t")) {
					return line.substring("#commit\t".length()).trim();
				}
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (Exception ignored) {
				}
			}
		}
		return "";
	}

	private static int readRevision(final File store) {
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(store), "UTF-8"));
			String line;
			while ((line = reader.readLine()) != null) {
				if (line.startsWith("#revision\t")) {
					try {
						return Integer.parseInt(line.substring("#revision\t".length()).trim());
					}
					catch (NumberFormatException ignore) {
						return 0;
					}
				}
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (Exception ignored) {
				}
			}
		}
		return 0;
	}

	private static void write(final Map current, final String commitId) {
		write(current, commitId, lastRevision());
	}

	private static void write(final Map current, final String commitId, final int revision) {
		final File store = storeFile();
		if (store == null) {
			return;
		}
		final File parent = store.getParentFile();
		if (parent != null && !parent.exists()) {
			parent.mkdirs();
		}
		BufferedWriter writer = null;
		try {
			writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(store), "UTF-8"));
			writer.write("#commit\t");
			writer.write(commitId == null ? "" : commitId);
			writer.newLine();
			writer.write("#revision\t");
			writer.write(String.valueOf(revision < 0 ? 0 : revision));
			writer.newLine();
			writer.write("#synced\t");
			writer.write(String.valueOf(System.currentTimeMillis()));
			writer.newLine();
			final Iterator it = current.entrySet().iterator();
			while (it.hasNext()) {
				final Map.Entry entry = (Map.Entry) it.next();
				writer.write(String.valueOf(entry.getKey()));
				writer.write('\t');
				writer.write(String.valueOf(entry.getValue()));
				writer.newLine();
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (writer != null) {
				try {
					writer.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	/**
	 * Remember the server blob of every path at the commit this computer last synced.
	 * Merge uses these hashes when an older server tree is incomplete.
	 */
	public static synchronized void rememberBase(final String commitId, final Map pathToHash) {
		final File store = baseFile();
		if (store == null || pathToHash == null) {
			return;
		}
		final File parent = store.getParentFile();
		if (parent != null && !parent.exists()) {
			parent.mkdirs();
		}
		BufferedWriter writer = null;
		try {
			writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(store), "UTF-8"));
			writer.write("#commit\t");
			writer.write(commitId == null ? "" : commitId);
			writer.newLine();
			final Iterator it = pathToHash.entrySet().iterator();
			while (it.hasNext()) {
				final Map.Entry entry = (Map.Entry) it.next();
				if (entry.getKey() == null || entry.getValue() == null) {
					continue;
				}
				writer.write(String.valueOf(entry.getKey()).replace('\t', ' '));
				writer.write('\t');
				writer.write(String.valueOf(entry.getValue()));
				writer.newLine();
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (writer != null) {
				try {
					writer.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	/** Point the remembered hashes at a newer history commit without changing the hashes. */
	public static synchronized void retargetBase(final String previousCommit, final String commitId) {
		if (previousCommit == null || commitId == null || commitId.length() == 0) {
			return;
		}
		rememberBase(commitId, readBase(previousCommit));
	}

	/** Update remembered server hashes without rewriting paths that did not change. */
	public static synchronized void patchBase(final String commitId, final Map pathToHash, final List deletedPaths) {
		if (commitId == null || commitId.length() == 0) {
			return;
		}
		final Map hashes = readBase(commitId);
		if (pathToHash != null) {
			hashes.putAll(pathToHash);
		}
		if (deletedPaths != null) {
			for (int i = 0; i < deletedPaths.size(); i++) {
				hashes.remove(String.valueOf(deletedPaths.get(i)));
			}
		}
		rememberBase(commitId, hashes);
	}

	private static Map readBase(final String commitId) {
		final Map hashes = new HashMap();
		final File store = baseFile();
		if (store == null || !store.isFile() || commitId == null) {
			return hashes;
		}
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(store), "UTF-8"));
			String line = reader.readLine();
			if (line == null || !line.startsWith("#commit\t")
			        || !commitId.equals(line.substring("#commit\t".length()).trim())) {
				return hashes;
			}
			while ((line = reader.readLine()) != null) {
				final int tab = line.indexOf('\t');
				if (tab <= 0) {
					continue;
				}
				hashes.put(line.substring(0, tab), line.substring(tab + 1).trim());
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (Exception ignored) {
				}
			}
		}
		return hashes;
	}

	/** Blob hash saved for {@code path} when {@code commitId} was the last synced commit. */
	public static synchronized String baseHash(final String commitId, final String path) {
		if (commitId == null || commitId.length() == 0 || path == null) {
			return null;
		}
		final File store = baseFile();
		if (store == null || !store.isFile()) {
			return null;
		}
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(store), "UTF-8"));
			String line = reader.readLine();
			if (line == null || !line.startsWith("#commit\t") || !commitId.equals(line.substring("#commit\t".length()).trim())) {
				return null;
			}
			while ((line = reader.readLine()) != null) {
				final int tab = line.indexOf('\t');
				if (tab <= 0) {
					continue;
				}
				if (path.equals(line.substring(0, tab))) {
					final String hash = line.substring(tab + 1).trim();
					return hash.length() == 0 ? null : hash;
				}
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (Exception ignored) {
				}
			}
		}
		return null;
	}

	/** Hashes of the last history version. Live publishes do not rewrite this file. */
	public static synchronized Map versionHashes(final String commitId) {
		final Map hashes = new HashMap();
		final File store = versionFile();
		if (store == null || !store.isFile() || commitId == null || commitId.length() == 0) {
			return hashes;
		}
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(store), "UTF-8"));
			String line = reader.readLine();
			if (line == null || !line.startsWith("#commit\t")
			        || !commitId.equals(line.substring("#commit\t".length()).trim())) {
				return hashes;
			}
			while ((line = reader.readLine()) != null) {
				final int tab = line.indexOf('\t');
				if (tab <= 0) {
					continue;
				}
				final String rest = line.substring(tab + 1);
				final int next = rest.indexOf('\t');
				hashes.put(line.substring(0, tab), next < 0 ? rest.trim() : rest.substring(0, next).trim());
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (Exception ignored) {
				}
			}
		}
		return hashes;
	}

	public static synchronized String versionHash(final String commitId, final String path) {
		final Object hash = versionHashes(commitId).get(path);
		return hash == null ? null : String.valueOf(hash);
	}

	public static synchronized void rememberVersionHashes(final String commitId, final Map hashes) {
		writeVersion(commitId, hashes, null);
	}

	/** Record the files on disk as the new history version. */
	public static synchronized void rememberVersionFromLocal(final File root, final String commitId) {
		if (root == null || !root.isDirectory() || commitId == null || commitId.length() == 0) {
			return;
		}
		final Map hashes = new HashMap();
		final Map prints = new HashMap();
		final List files = TwigmarkAuthClient.listSyncFiles(root);
		for (int i = 0; i < files.size(); i++) {
			final File file = (File) files.get(i);
			if (file == null || !file.isFile()) {
				continue;
			}
			try {
				final String path = TwigmarkAuthClient.syncRelativePath(root, file).replace('\t', ' ');
				hashes.put(path, TwigmarkAuthClient.hashFile(file));
				prints.put(path, file.length() + ":" + file.lastModified());
			}
			catch (Exception ignored) {
			}
		}
		writeVersion(commitId, hashes, prints);
	}

	/** SHA-256 of a local file, reused while size and time stay the same. */
	public static synchronized String cachedHash(final File root, final File file) {
		if (root == null || file == null || !file.isFile()) {
			return null;
		}
		final String path = TwigmarkAuthClient.syncRelativePath(root, file).replace('\t', ' ');
		final String print = file.length() + ":" + file.lastModified();
		final Map cached = readVersionCache();
		final Object cachedLine = cached.get(path);
		if (cachedLine != null) {
			final String text = String.valueOf(cachedLine);
			final int tab = text.indexOf('\t');
			if (tab > 0 && print.equals(text.substring(tab + 1))) {
				return text.substring(0, tab);
			}
		}
		try {
			final String hash = TwigmarkAuthClient.hashFile(file);
			cached.put(path, hash + "\t" + print);
			writeVersionCache(cached);
			return hash;
		}
		catch (Exception ignored) {
			return null;
		}
	}

	/** Compare local files with the hashes of one history version. */
	public static synchronized Delta compareToHashes(final File root, final Map versionHashes) {
		if (root == null || !root.isDirectory() || versionHashes == null) {
			return new Delta(false, 0);
		}
		final Map currentHashes = new HashMap();
		final Map cached = readVersionCache();
		final List files = TwigmarkAuthClient.listSyncFiles(root);
		for (int i = 0; i < files.size(); i++) {
			final File file = (File) files.get(i);
			if (file == null || !file.isFile()) {
				continue;
			}
			final String path = TwigmarkAuthClient.syncRelativePath(root, file).replace('\t', ' ');
			final String print = file.length() + ":" + file.lastModified();
			final Object cachedLine = cached.get(path);
			String hash = null;
			if (cachedLine != null) {
				final String text = String.valueOf(cachedLine);
				final int tab = text.indexOf('\t');
				if (tab > 0 && print.equals(text.substring(tab + 1))) {
					hash = text.substring(0, tab);
				}
			}
			if (hash == null) {
				try {
					hash = TwigmarkAuthClient.hashFile(file);
				}
				catch (Exception ignored) {
					continue;
				}
			}
			currentHashes.put(path, hash);
			cached.put(path, hash + "\t" + print);
		}
		writeVersionCache(cached);
		final List changes = new ArrayList();
		final Iterator currentIt = currentHashes.entrySet().iterator();
		while (currentIt.hasNext()) {
			final Map.Entry entry = (Map.Entry) currentIt.next();
			final Object previous = versionHashes.get(entry.getKey());
			if (previous == null) {
				changes.add(new Change("新增", String.valueOf(entry.getKey())));
			}
			else if (!entry.getValue().equals(previous)) {
				changes.add(new Change("修改", String.valueOf(entry.getKey())));
			}
		}
		final Iterator versionIt = versionHashes.keySet().iterator();
		while (versionIt.hasNext()) {
			final Object key = versionIt.next();
			if (!currentHashes.containsKey(key)) {
				changes.add(new Change("删除", String.valueOf(key)));
			}
		}
		final List folded = foldRenames(changes, versionHashes, currentHashes, root);
		final List lines = new ArrayList();
		for (int i = 0; i < folded.size(); i++) {
			lines.add(((Change) folded.get(i)).label());
		}
		Collections.sort(lines);
		Collections.sort(folded, new java.util.Comparator() {
			public int compare(final Object a, final Object b) {
				return ((Change) a).label().compareTo(((Change) b).label());
			}
		});
		return new Delta(true, lines.size(), lines, folded);
	}

	private static Map readVersionCache() {
		final Map map = new HashMap();
		final File store = versionCacheFile();
		if (store == null || !store.isFile()) {
			return map;
		}
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(store), "UTF-8"));
			String line;
			while ((line = reader.readLine()) != null) {
				final int tab = line.indexOf('\t');
				if (tab <= 0) {
					continue;
				}
				map.put(line.substring(0, tab), line.substring(tab + 1));
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (Exception ignored) {
				}
			}
		}
		return map;
	}

	private static void writeVersionCache(final Map cached) {
		final File store = versionCacheFile();
		if (store == null) {
			return;
		}
		BufferedWriter writer = null;
		try {
			writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(store), "UTF-8"));
			final Iterator it = cached.entrySet().iterator();
			while (it.hasNext()) {
				final Map.Entry entry = (Map.Entry) it.next();
				writer.write(String.valueOf(entry.getKey()));
				writer.write('\t');
				writer.write(String.valueOf(entry.getValue()));
				writer.newLine();
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (writer != null) {
				try {
					writer.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	private static void writeVersion(final String commitId, final Map hashes, final Map prints) {
		final File store = versionFile();
		if (store == null) {
			return;
		}
		BufferedWriter writer = null;
		try {
			writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(store), "UTF-8"));
			writer.write("#commit\t");
			writer.write(commitId == null ? "" : commitId);
			writer.newLine();
			if (hashes != null) {
				final Iterator it = hashes.entrySet().iterator();
				while (it.hasNext()) {
					final Map.Entry entry = (Map.Entry) it.next();
					writer.write(String.valueOf(entry.getKey()));
					writer.write('\t');
					writer.write(String.valueOf(entry.getValue()));
					if (prints != null && prints.get(entry.getKey()) != null) {
						writer.write('\t');
						writer.write(String.valueOf(prints.get(entry.getKey())));
					}
					writer.newLine();
				}
			}
		}
		catch (Exception ignored) {
		}
		finally {
			if (writer != null) {
				try {
					writer.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	private static File versionFile() {
		final File dir = MindMapDataRootResolver.getApplicationConfigDirectory();
		if (dir == null) {
			return null;
		}
		return new File(dir, "twigmark-sync-version.txt");
	}

	private static File versionCacheFile() {
		final File dir = MindMapDataRootResolver.getApplicationConfigDirectory();
		if (dir == null) {
			return null;
		}
		return new File(dir, "twigmark-sync-version-cache.txt");
	}

	private static File storeFile() {
		final File dir = MindMapDataRootResolver.getApplicationConfigDirectory();
		if (dir == null) {
			return null;
		}
		return new File(dir, "twigmark-sync-snapshot.txt");
	}

	private static File baseFile() {
		final File dir = MindMapDataRootResolver.getApplicationConfigDirectory();
		if (dir == null) {
			return null;
		}
		return new File(dir, "twigmark-sync-base.txt");
	}
}
