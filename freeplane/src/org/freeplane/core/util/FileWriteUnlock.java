package org.freeplane.core.util;

import java.io.File;
import java.nio.file.Files;

/**
 * Windows refuses to overwrite a file that has the hidden attribute.
 * Settings files in this install are hidden, so a normal save fails with access denied
 * and the previous contents stay on disk.
 */
public final class FileWriteUnlock {
	private FileWriteUnlock() {
	}

	public static void prepare(final File file) {
		if (file == null || !file.exists()) {
			return;
		}
		try {
			Files.setAttribute(file.toPath(), "dos:hidden", Boolean.FALSE);
		}
		catch (final Exception ignored) {
		}
		try {
			Files.setAttribute(file.toPath(), "dos:readonly", Boolean.FALSE);
		}
		catch (final Exception ignored) {
		}
		file.setWritable(true);
	}
}
