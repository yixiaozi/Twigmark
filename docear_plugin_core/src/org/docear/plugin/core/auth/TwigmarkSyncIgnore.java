package org.docear.plugin.core.auth;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Exclude list stored in the library data folder. Syntax follows a practical subset of .gitignore.
 * The file itself is always synced so other computers share the same rules.
 */
public final class TwigmarkSyncIgnore {
	public static final String FILE_NAME = ".twigmarkignore";
	public static final String SYNC_PATH = ".data/.twigmarkignore";

	private static final String DEFAULT_TEXT = "# \u540c\u6b65\u6392\u9664\u89c4\u5219\uff0c\u5199\u6cd5\u548c .gitignore \u76f8\u540c\u3002\n"
	        + "# \u7a7a\u884c\u548c # \u5f00\u5934\u7684\u884c\u4f1a\u88ab\u8df3\u8fc7\u3002\n"
	        + "# \u76ee\u5f55\u8bf7\u4ee5 / \u7ed3\u5c3e\u3002\u4e0d\u5e26 / \u7684\u540d\u5b57\u4f1a\u5339\u914d\u4efb\u610f\u4e00\u5c42\u3002\n"
	        + "# \u4ee5 / \u5f00\u5934\u53ea\u5339\u914d\u8d44\u6599\u5e93\u6839\u76ee\u5f55\u3002! \u5f00\u5934\u8868\u793a\u4e0d\u8981\u6392\u9664\u3002\n"
	        + "# \u8fd9\u4e2a\u6587\u4ef6\u4fdd\u5b58\u5728 .data \u91cc\uff0c\u4f1a\u7ee7\u7eed\u540c\u6b65\u3002\n"
	        + "\n"
	        + ".github/\n"
	        + ".gitignore\n"
	        + ".gitattributes\n"
	        + ".gitmodules\n"
	        + ".dropboxignore\n"
	        + ".dropbox/\n";

	private final List rules = new ArrayList();

	private TwigmarkSyncIgnore(final List rules) {
		this.rules.addAll(rules);
	}

	public static File file(final File root) {
		return new File(new File(root, ".data"), FILE_NAME);
	}

	/** Read the rules, creating the default file when it is missing. */
	public static TwigmarkSyncIgnore load(final File root) {
		migrateLegacy(root);
		final File file = root == null ? null : file(root);
		if (file != null && !file.isFile()) {
			write(root, DEFAULT_TEXT);
		}
		return parse(read(file));
	}

	public static String readText(final File root) {
		migrateLegacy(root);
		final File file = root == null ? null : file(root);
		if (file != null && !file.isFile()) {
			write(root, DEFAULT_TEXT);
		}
		final String text = read(file);
		return text == null ? DEFAULT_TEXT : text;
	}

	public static void write(final File root, final String text) {
		if (root == null) {
			return;
		}
		final File data = new File(root, ".data");
		if (!data.exists() && !data.mkdirs()) {
			return;
		}
		migrateLegacy(root);
		OutputStreamWriter writer = null;
		try {
			writer = new OutputStreamWriter(new FileOutputStream(file(root)), "UTF-8");
			writer.write(text == null ? "" : text.replace("\r\n", "\n"));
			if (text != null && text.length() > 0 && !text.endsWith("\n")) {
				writer.write('\n');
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

	public boolean excludes(final String relativePath, final boolean directory) {
		if (relativePath == null || relativePath.length() == 0) {
			return false;
		}
		final String path = relativePath.replace('\\', '/');
		if (SYNC_PATH.equals(path) || FILE_NAME.equals(path)) {
			return false;
		}
		boolean excluded = false;
		for (int i = 0; i < rules.size(); i++) {
			final Rule rule = (Rule) rules.get(i);
			if (rule.matches(path, directory)) {
				excluded = !rule.negate;
			}
		}
		return excluded;
	}

	/** Move a root-level file left by the previous build into .data. */
	private static void migrateLegacy(final File root) {
		if (root == null) {
			return;
		}
		final File legacy = new File(root, FILE_NAME);
		final File dest = file(root);
		if (!legacy.isFile()) {
			return;
		}
		if (!dest.isFile()) {
			final String text = read(legacy);
			if (text != null) {
				final File data = dest.getParentFile();
				if (data != null && !data.exists() && !data.mkdirs()) {
					return;
				}
				OutputStreamWriter writer = null;
				try {
					writer = new OutputStreamWriter(new FileOutputStream(dest), "UTF-8");
					writer.write(text);
				}
				catch (Exception ignored) {
					return;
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
		}
		if (dest.isFile()) {
			legacy.delete();
		}
	}

	private static TwigmarkSyncIgnore parse(final String text) {
		final List rules = new ArrayList();
		if (text == null) {
			return new TwigmarkSyncIgnore(rules);
		}
		final String[] lines = text.split("\n");
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].trim();
			if (line.length() == 0 || line.charAt(0) == '#') {
				continue;
			}
			boolean negate = false;
			if (line.charAt(0) == '!') {
				negate = true;
				line = line.substring(1).trim();
			}
			if (line.length() == 0) {
				continue;
			}
			final boolean dirOnly = line.endsWith("/");
			if (dirOnly) {
				line = line.substring(0, line.length() - 1);
			}
			final boolean anchored = line.startsWith("/") || line.indexOf('/') >= 0;
			if (line.startsWith("/")) {
				line = line.substring(1);
			}
			if (line.length() == 0) {
				continue;
			}
			rules.add(new Rule(negate, dirOnly, anchored, line));
		}
		return new TwigmarkSyncIgnore(rules);
	}

	private static String read(final File file) {
		if (file == null || !file.isFile()) {
			return null;
		}
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
			final StringBuilder text = new StringBuilder();
			String line;
			while ((line = reader.readLine()) != null) {
				text.append(line).append('\n');
			}
			return text.toString();
		}
		catch (Exception ignored) {
			return null;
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
	}

	private static final class Rule {
		final boolean negate;
		final boolean dirOnly;
		final boolean anchored;
		final String body;
		final Pattern pattern;

		Rule(final boolean negate, final boolean dirOnly, final boolean anchored, final String body) {
			this.negate = negate;
			this.dirOnly = dirOnly;
			this.anchored = anchored;
			this.body = body;
			this.pattern = Pattern.compile(glob(body));
		}

		boolean matches(final String path, final boolean directory) {
			if (dirOnly) {
				if (anchored) {
					if ((directory && pattern.matcher(path).matches()) || path.equals(body)) {
						return true;
					}
					return path.startsWith(body + "/") || underGlob(path);
				}
				final String[] parts = path.split("/");
				for (int i = 0; i < parts.length; i++) {
					final boolean partIsDir = directory || i < parts.length - 1;
					if (partIsDir && pattern.matcher(parts[i]).matches()) {
						return true;
					}
				}
				return false;
			}
			if (anchored) {
				return pattern.matcher(path).matches();
			}
			final int slash = path.lastIndexOf('/');
			final String name = slash >= 0 ? path.substring(slash + 1) : path;
			return pattern.matcher(name).matches();
		}

		/** Anchored directory globs such as {@code build*} also cover files underneath. */
		private boolean underGlob(final String path) {
			final int slash = path.lastIndexOf('/');
			if (slash <= 0) {
				return false;
			}
			String cursor = path.substring(0, slash);
			while (cursor.length() > 0) {
				if (pattern.matcher(cursor).matches()) {
					return true;
				}
				final int next = cursor.lastIndexOf('/');
				if (next < 0) {
					break;
				}
				cursor = cursor.substring(0, next);
			}
			return false;
		}
	}

	private static String glob(final String body) {
		final StringBuilder out = new StringBuilder();
		for (int i = 0; i < body.length(); i++) {
			final char c = body.charAt(i);
			if (c == '*' && i + 1 < body.length() && body.charAt(i + 1) == '*') {
				if (i + 2 < body.length() && body.charAt(i + 2) == '/') {
					out.append("(?:.*/)?");
					i += 2;
				}
				else {
					out.append(".*");
					i++;
				}
			}
			else if (c == '*') {
				out.append("[^/]*");
			}
			else if (c == '?') {
				out.append("[^/]");
			}
			else if (".+()[]{}^$|\\".indexOf(c) >= 0) {
				out.append('\\').append(c);
			}
			else {
				out.append(c);
			}
		}
		return out.toString();
	}
}
