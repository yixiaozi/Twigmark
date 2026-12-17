package org.docear.plugin.core.auth;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.SwingUtilities;

import org.freeplane.features.mode.Controller;

/**
 * One sync job at a time. Progress is kept here so the status bar and any
 * newly opened settings window can show it after the window that started the
 * job has been closed.
 */
public final class TwigmarkSyncActivity {
	public interface Listener {
		void changed();
	}

	private static final int RECENT_LIMIT = 12;
	private static final CopyOnWriteArrayList listeners = new CopyOnWriteArrayList();
	private static final List recent = Collections.synchronizedList(new ArrayList());
	private static final AtomicBoolean paintPending = new AtomicBoolean(false);
	private static volatile boolean running;
	private static volatile String currentText = "";
	private static boolean statusBarInstalled;

	private TwigmarkSyncActivity() {
	}

	public static boolean isRunning() {
		return running;
	}

	public static String currentText() {
		return currentText == null ? "" : currentText;
	}

	public static List recentLines() {
		synchronized (recent) {
			return new ArrayList(recent);
		}
	}

	public static void addListener(final Listener listener) {
		if (listener != null) {
			listeners.addIfAbsent(listener);
		}
	}

	public static void removeListener(final Listener listener) {
		listeners.remove(listener);
	}

	public static void installStatusBar() {
		if (statusBarInstalled) {
			return;
		}
		statusBarInstalled = true;
		addListener(new Listener() {
			public void changed() {
				final Controller controller = Controller.getCurrentController();
				if (controller == null || controller.getViewController() == null) {
					return;
				}
				final String text = currentText();
				controller.getViewController().addStatusInfo("TwigmarkSync",
				        text.length() == 0 ? null : text, null, text.length() == 0 ? null : text);
			}
		});
	}

	public static void begin(final String text) {
		running = true;
		setText(text);
	}

	public static void progress(final String text) {
		running = true;
		setText(text);
	}

	public static void finish(final String text) {
		running = false;
		// The finished line stays in the settings log. The status bar only shows a job while it is moving.
		setText("");
	}

	private static void setText(final String text) {
		final String next = text == null ? "" : text;
		if (next.length() > 0 && !next.equals(currentText)) {
			synchronized (recent) {
				recent.add(0, next);
				while (recent.size() > RECENT_LIMIT) {
					recent.remove(recent.size() - 1);
				}
			}
		}
		currentText = next;
		if (!paintPending.compareAndSet(false, true)) {
			return;
		}
		SwingUtilities.invokeLater(new Runnable() {
			public void run() {
				paintPending.set(false);
				for (int i = 0; i < listeners.size(); i++) {
					((Listener) listeners.get(i)).changed();
				}
			}
		});
	}
}
