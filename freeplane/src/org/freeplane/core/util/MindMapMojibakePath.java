package org.freeplane.core.util;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;

/**
 * Repairs library paths whose UTF-8 bytes were read as ISO-8859-1.
 * One bad read turns {@code 常用文件} into {@code å¸¸ç¨æä»¶}; repeating it
 * produces the longer {@code Ã¥Â¸Â¸...} folder names.
 */
public final class MindMapMojibakePath {

	private static final Charset LATIN1 = Charset.forName("ISO-8859-1");
	private static final Charset UTF8 = Charset.forName("UTF-8");

	private MindMapMojibakePath() {
	}

	/** Undo repeated UTF-8 / Latin-1 misreads. Returns the original text when it is already sound. */
	public static String repair(final String text) {
		if (text == null || text.length() == 0) {
			return text;
		}
		String current = text;
		for (int i = 0; i < 6; i++) {
			final String next = repairOnce(current);
			if (next == null || next.equals(current)) {
				break;
			}
			current = next;
		}
		return current;
	}

	/**
	 * True when {@code relativePath} is a misread copy of another path that already
	 * exists under {@code root}. The genuine path itself returns false.
	 */
	public static boolean isMisreadTwin(final File root, final String relativePath) {
		if (root == null || relativePath == null || relativePath.length() == 0) {
			return false;
		}
		final String repaired = repair(relativePath.replace('\\', '/'));
		if (repaired == null || repaired.equals(relativePath.replace('\\', '/'))) {
			return false;
		}
		final File twin = new File(root, repaired.replace('/', File.separatorChar));
		return twin.exists();
	}

	/**
	 * True when the path is only Latin-1 characters and at least one of them is
	 * outside ASCII. Real Chinese library names contain characters above U+00FF.
	 * A damaged copy can lose bytes, so strict repair alone may not recognize it.
	 */
	public static boolean isDamagedLatin1(final String text) {
		if (text == null || text.length() == 0) {
			return false;
		}
		boolean latin = false;
		for (int i = 0; i < text.length(); i++) {
			final char c = text.charAt(i);
			if (c > 0xFF) {
				return false;
			}
			if (c >= 0x80) {
				latin = true;
			}
		}
		return latin;
	}

	/**
	 * Prefer the repaired file when this path is a misread twin.
	 * If the repaired parent folder already exists, keep using that folder even
	 * when the repaired file itself is not there yet, so a bad path cannot
	 * create a second tree beside the real one.
	 */
	public static File preferExisting(final File file) {
		if (file == null) {
			return null;
		}
		final String repaired = repair(file.getPath());
		if (repaired == null || repaired.equals(file.getPath())) {
			return file;
		}
		final File real = new File(repaired);
		if (real.exists()) {
			return real;
		}
		final File realParent = real.getParentFile();
		if (realParent != null && realParent.isDirectory()) {
			return real;
		}
		return file;
	}

	private static String repairOnce(final String text) {
		if (!looksMisread(text)) {
			return null;
		}
		final byte[] raw = text.getBytes(LATIN1);
		if (!isWellFormedUtf8(raw)) {
			return null;
		}
		final String decoded = new String(raw, UTF8);
		if (decoded.equals(text) || decoded.indexOf('\uFFFD') >= 0) {
			return null;
		}
		return decoded;
	}

	private static boolean looksMisread(final String text) {
		for (int i = 0; i < text.length(); i++) {
			final char c = text.charAt(i);
			if (c >= 0x80 && c <= 0xFF) {
				return true;
			}
			if (c > 0xFF) {
				return false;
			}
		}
		return false;
	}

	private static boolean isWellFormedUtf8(final byte[] raw) {
		try {
			UTF8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
			        .decode(ByteBuffer.wrap(raw));
			return true;
		}
		catch (final CharacterCodingException e) {
			return false;
		}
	}
}
