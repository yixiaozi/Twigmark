package org.docear.plugin.core.auth;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;

import org.freeplane.core.util.FileWriteUnlock;
import org.freeplane.core.util.MindMapDataRootResolver;

/** Remembers when this computer last read sync data from the server. Local only. */
public final class TwigmarkLastContact {
	private TwigmarkLastContact() {
	}

	public static void rememberNow() {
		final File dir = MindMapDataRootResolver.getApplicationConfigDirectory();
		if (dir == null) {
			return;
		}
		final File store = new File(dir, "twigmark-last-contact.txt");
		OutputStreamWriter writer = null;
		try {
			FileWriteUnlock.prepare(store);
			writer = new OutputStreamWriter(new FileOutputStream(store), "UTF-8");
			writer.write(String.valueOf(System.currentTimeMillis()));
			writer.write('\n');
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
}
