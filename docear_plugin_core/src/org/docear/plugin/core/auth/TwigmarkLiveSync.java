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
 * written later, when editing has been quiet, or when the app closes.
 */
public final class TwigmarkLiveSync {
	private static final long PUBLISH_DELAY_MS = 8000L;
	private static final long CHECKPOINT_DELAY_MS = 180000L;
	private static final Timer TIMER = new Timer("twigmark-live-sync", true);
	private static TimerTask publishTask;
	private static TimerTask checkpointTask;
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
				publishNow(false);
			}
		};
		TIMER.schedule(publishTask, PUBLISH_DELAY_MS);
	}

	/** Publish pending files and freeze a version. Used when the app is closing. */
	public static void flushOnExit() {
		publishNow(true);
	}

	private static void publishNow(final boolean checkpoint) {
		if (!TwigmarkAuthClient.isSignedIn() || TwigmarkSyncActivity.isRunning()) {
			if (!checkpoint) {
				noteLocalChange();
			}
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
			final TwigmarkAuthClient.SyncResult published = client.publishLive(root, false, null);
			if (published.entryCount > 0 || checkpoint) {
				scheduleCheckpoint();
			}
			if (checkpoint) {
				client.checkpoint("关闭前保存");
			}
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

	private static synchronized void scheduleCheckpoint() {
		if (checkpointTask != null) {
			checkpointTask.cancel();
		}
		checkpointTask = new TimerTask() {
			public void run() {
				if (TwigmarkSyncActivity.isRunning()) {
					scheduleCheckpoint();
					return;
				}
				try {
					new TwigmarkAuthClient().checkpoint("暂停编辑后保存");
				}
				catch (Exception ex) {
					LogUtils.warn("Twigmark checkpoint failed: " + (ex.getMessage() == null ? ex.getClass().getSimpleName()
					        : ex.getMessage()));
				}
			}
		};
		TIMER.schedule(checkpointTask, CHECKPOINT_DELAY_MS);
	}
}
