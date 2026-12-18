package org.freeplane.features.help;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Properties;

import org.freeplane.core.util.Compat;
import org.freeplane.core.util.FileWriteUnlock;

/**
 * Local record of compare rows the user has confirmed. Stays on this computer
 * and is not part of the sync allow-list. A row stays confirmed only while the
 * baseline text and the current text are still the same.
 */
final class CompareConfirmStore {
	private static Properties props;

	private CompareConfirmStore() {
	}

	static boolean matches(final File map, final String nodeId, final String kind, final String left, final String right) {
		load();
		final String saved = props.getProperty(key(map, nodeId, kind), "");
		return saved.length() > 0 && saved.equals(fingerprint(left, right));
	}

	static void remember(final File map, final String nodeId, final String kind, final String left, final String right) {
		load();
		props.setProperty(key(map, nodeId, kind), fingerprint(left, right));
		save();
	}

	private static String key(final File map, final String nodeId, final String kind) {
		final String path = map == null ? "" : map.getAbsolutePath();
		return path + "\t" + nodeId + "\t" + kind;
	}

	private static String fingerprint(final String left, final String right) {
		return Integer.toHexString((String.valueOf(left) + "\n" + String.valueOf(right)).hashCode());
	}

	private static void load() {
		if (props != null) {
			return;
		}
		props = new Properties();
		final File file = file();
		if (!file.isFile()) {
			return;
		}
		FileInputStream in = null;
		try {
			in = new FileInputStream(file);
			props.load(in);
		}
		catch (Exception ignored) {
			props = new Properties();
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

	private static void save() {
		final File file = file();
		final File parent = file.getParentFile();
		if (parent != null && !parent.isDirectory()) {
			parent.mkdirs();
		}
		FileWriteUnlock.prepare(file);
		FileOutputStream out = null;
		try {
			out = new FileOutputStream(file);
			props.store(out, "Twigmark compare confirmations, this computer only");
		}
		catch (Exception ignored) {
		}
		finally {
			if (out != null) {
				try {
					out.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	private static File file() {
		return new File(Compat.getApplicationUserDirectory(), "compare-confirmed.properties");
	}
}
