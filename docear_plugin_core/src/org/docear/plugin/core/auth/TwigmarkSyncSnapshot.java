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
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.freeplane.core.util.MindMapDataRootResolver;

/**
 * Compares the working folder with the tree remembered after the last
 * successful sync. Size and modification time are enough to say a file changed.
 */
public final class TwigmarkSyncSnapshot {
	public static final class Change {
		public final String kind;
		public final String path;

		public Change(final String kind, final String path) {
			this.kind = kind;
			this.path = path;
		}

		public String label() {
			return kind + "  " + path;
		}

		public String fileName() {
			final int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
			return slash >= 0 ? path.substring(slash + 1) : path;
		}

		public String toString() {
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
		Collections.sort(lines);
		Collections.sort(changes, new java.util.Comparator() {
			public int compare(final Object a, final Object b) {
				return ((Change) a).label().compareTo(((Change) b).label());
			}
		});
		return new Delta(true, lines.size(), lines, changes);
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
		write(currentMap(root), keptCommit);
	}

	public static synchronized String lastCommitId() {
		final File store = storeFile();
		if (store == null || !store.isFile()) {
			return "";
		}
		return readCommitId(store);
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
		write(map, commitId == null ? "" : commitId);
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

	private static void write(final Map current, final String commitId) {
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
