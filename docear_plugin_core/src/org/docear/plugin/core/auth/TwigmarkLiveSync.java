package org.docear.plugin.core.auth;

import java.io.File;
import java.util.Timer;
import java.util.TimerTask;

import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.features.map.IMapLifeCycleListener;
import org.freeplane.features.map.MapModel;
import org.freeplane.features.mode.ModeController;

/**
 * After a map is saved, publish only the changed files. A history version is
 * written only when the user clicks 提交.
 */
public final class TwigmarkLiveSync {
	private static final long PUBLISH_DELAY_MS = 8000L;
	private static final Timer TIMER = new Timer("twigmark-live-sync", true);
	private static TimerTask publishTask;
	private static boolean installed;
	private static boolean publishing;

	private TwigmarkLiveSync() {
	}

	public static synchronized void install(final ModeController modeController) {
		if (installed || modeController == null) {
			return;
		}
		installed = true;
		modeController.getMapController().addMapLifeCycleListener(new IMapLifeCycleListener() {
			public void onCreate(final MapModel map) {
			}

			public void onRemove(final MapModel map) {
				noteLocalChange();
			}

			public void onSavedAs(final MapModel map) {
				noteLocalChange();
			}

			public void onSaved(final MapModel map) {
				noteLocalChange();
			}
		});
	}

	public static synchronized void noteLocalChange() {
		if (!TwigmarkAuthClient.isSignedIn()) {
			return;
		}
		if (publishTask != null) {
			publishTask.cancel();
		}
		publishTask = new TimerTask() {
			public void run() {
				publishNow();
			}
		};
		TIMER.schedule(publishTask, PUBLISH_DELAY_MS);
	}

	/** Publish pending files. Closing the app does not create a history version. */
	public static void flushOnExit() {
		publishNow();
	}

	private static void publishNow() {
		if (!TwigmarkAuthClient.isSignedIn() || TwigmarkSyncActivity.isRunning()) {
			noteLocalChange();
			return;
		}
		synchronized (TwigmarkLiveSync.class) {
			if (publishing) {
				return;
			}
			publishing = true;
		}
		try {
			final File root = MindMapDataRootResolver.getWorkingDirectory();
			if (root == null || !root.isDirectory()) {
				return;
			}
			final TwigmarkAuthClient client = new TwigmarkAuthClient();
			final TwigmarkAuthClient.HeadState head = client.fetchHead();
			if (head.live && head.revision != TwigmarkSyncSnapshot.lastRevision()) {
				client.mergePull(root, null);
			}
			client.publishLive(root, false, null);
		}
		catch (Exception ex) {
			LogUtils.warn("Twigmark live sync failed: " + (ex.getMessage() == null ? ex.getClass().getSimpleName()
			        : ex.getMessage()));
		}
		finally {
			synchronized (TwigmarkLiveSync.class) {
				publishing = false;
			}
		}
	}

}
