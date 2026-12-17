package org.docear.plugin.core.auth;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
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
	public static final class Delta {
		public final boolean hasBaseline;
		public final int changed;

		public Delta(final boolean hasBaseline, final int changed) {
			this.hasBaseline = hasBaseline;
			this.changed = changed;
		}
	}

	private TwigmarkSyncSnapshot() {
	}

	public static Delta compare(final File root) {
		final File store = storeFile();
		if (store == null || !store.isFile() || root == null || !root.isDirectory()) {
			return new Delta(false, 0);
		}
		final Map baseline = read(store);
		final Map current = currentMap(root);
		int changed = 0;
		final Iterator currentIt = current.entrySet().iterator();
		while (currentIt.hasNext()) {
			final Map.Entry entry = (Map.Entry) currentIt.next();
			if (!entry.getValue().equals(baseline.get(entry.getKey()))) {
				changed++;
			}
		}
		final Iterator baseIt = baseline.keySet().iterator();
		while (baseIt.hasNext()) {
			if (!current.containsKey(baseIt.next())) {
				changed++;
			}
		}
		return new Delta(true, changed);
	}

	public static void remember(final File root) {
		final File store = storeFile();
		if (store == null || root == null || !root.isDirectory()) {
			return;
		}
		final File parent = store.getParentFile();
		if (parent != null && !parent.exists()) {
			parent.mkdirs();
		}
		final Map current = currentMap(root);
		BufferedWriter writer = null;
		try {
			writer = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(store), "UTF-8"));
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

	private static File storeFile() {
		final File dir = MindMapDataRootResolver.getApplicationConfigDirectory();
		if (dir == null) {
			return null;
		}
		return new File(dir, "twigmark-sync-snapshot.txt");
	}
}
