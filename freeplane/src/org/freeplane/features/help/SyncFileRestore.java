package org.freeplane.features.help;

import java.awt.Component;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.Date;

import javax.swing.SwingUtilities;

import org.freeplane.core.util.FileWriteUnlock;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.features.map.MapModel;
import org.freeplane.features.mode.Controller;
import org.freeplane.features.ui.IMapViewManager;

/** Replace one library file, after backing up the current copy, and reload it if it is open. */
public final class SyncFileRestore {
	private SyncFileRestore() {
	}

	public static File backup(final File current) throws Exception {
		if (current == null || !current.isFile()) {
			return null;
		}
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		final String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
		final String relative = relativePath(root, current);
		final File dest = new File(new File(MindMapDataRootResolver.getApplicationConfigDirectory(), "restore-backups"),
		        stamp + File.separator + relative.replace('/', File.separatorChar));
		final File parent = dest.getParentFile();
		if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
			throw new Exception("建不了备份目录");
		}
		Files.copy(current.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING);
		return dest;
	}

	public static void replace(final File target, final byte[] data) throws Exception {
		if (target == null) {
			throw new Exception("不知道要写回哪个路径");
		}
		if (data == null) {
			throw new Exception("没有这一版的文件内容");
		}
		final boolean[] reopen = new boolean[] { false };
		final Component[] previous = new Component[1];
		runOnEdt(new Runnable() {
			public void run() {
				try {
					final Controller controller = Controller.getCurrentController();
					if (controller != null) {
						previous[0] = controller.getMapViewManager().getMapViewComponent();
					}
					reopen[0] = closeIfOpen(target);
				}
				catch (Exception ex) {
					throw new RuntimeException(ex);
				}
			}
		});
		final File parent = target.getParentFile();
		if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
			throw new Exception("建不了目录：" + parent.getAbsolutePath());
		}
		final boolean hidden = isHidden(target);
		try {
			FileWriteUnlock.prepare(target);
			final FileOutputStream out = new FileOutputStream(target);
			try {
				out.write(data);
			}
			finally {
				out.close();
				if (hidden) {
					hideAgain(target);
				}
			}
		}
		catch (Exception ex) {
			reopenIfNeeded(target, reopen[0], previous[0]);
			throw ex;
		}
		reopenIfNeeded(target, reopen[0], previous[0]);
	}

	private static void reopenIfNeeded(final File target, final boolean reopen, final Component previous) throws Exception {
		if (!reopen || target == null || !target.getName().toLowerCase().endsWith(".mm") || !target.isFile()) {
			return;
		}
		runOnEdt(new Runnable() {
			public void run() {
				try {
					openMap(target);
					restoreMapView(previous);
				}
				catch (Exception ex) {
					throw new RuntimeException(ex);
				}
			}
		});
	}

	private static void restoreMapView(final Component previous) {
		if (previous == null) {
			return;
		}
		final Controller controller = Controller.getCurrentController();
		if (controller == null) {
			return;
		}
		final IMapViewManager views = controller.getMapViewManager();
		if (views.getMapViewComponent() != previous) {
			views.changeToMapView(previous);
		}
	}

	public static void saveIfOpen(final File file) throws Exception {
		runOnEdt(new Runnable() {
			public void run() {
				try {
					final MapModel map = findOpen(file);
					if (map != null && !map.isSaved()) {
						final Object io = Controller.getCurrentModeController()
						        .getExtension(org.freeplane.features.mapio.MapIO.class);
						if (io instanceof org.freeplane.features.mapio.mindmapmode.MMapIO
						        && !((org.freeplane.features.mapio.mindmapmode.MMapIO) io).save(map)) {
							throw new Exception("这份导图没有保存，先保存再合并或恢复");
						}
					}
				}
				catch (Exception ex) {
					throw new RuntimeException(ex);
				}
			}
		});
	}

	/** True when this file already has a map window. */
	public static boolean isOpen(final File file) {
		try {
			return findOpen(file) != null;
		}
		catch (Exception ex) {
			return false;
		}
	}

	private static boolean closeIfOpen(final File file) throws Exception {
		final Controller controller = Controller.getCurrentController();
		if (controller == null || file == null || !file.isFile()) {
			return false;
		}
		final IMapViewManager views = controller.getMapViewManager();
		boolean closed = false;
		// The same map can be open in more than one window. Close every window,
		// otherwise reopening it creates a second tab named <2>.
		for (int guard = 0; guard < 16; guard++) {
			final String opened = views.checkIfFileIsAlreadyOpened(file.toURI().toURL());
			if (opened == null) {
				break;
			}
			views.changeToMapView(opened);
			if (!views.close(true)) {
				throw new Exception("这份导图正打开着，先关掉才能改文件");
			}
			closed = true;
		}
		if (views.checkIfFileIsAlreadyOpened(file.toURI().toURL()) != null) {
			throw new Exception("这份导图正打开着，先关掉才能改文件");
		}
		return closed;
	}

	private static void openMap(final File file) throws Exception {
		final Controller controller = Controller.getCurrentController();
		if (controller == null) {
			throw new Exception("导图窗口还没准备好");
		}
		if (controller.getMapViewManager().checkIfFileIsAlreadyOpened(file.toURI().toURL()) != null) {
			return;
		}
		controller.getModeController().getMapController().newMap(file.toURI().toURL());
	}

	private static MapModel findOpen(final File file) throws Exception {
		if (file == null || !file.isFile()) {
			return null;
		}
		final Controller controller = Controller.getCurrentController();
		if (controller == null) {
			return null;
		}
		final String wanted = file.getCanonicalPath();
		final java.util.Map openMaps = controller.getMapViewManager().getMaps();
		if (openMaps == null) {
			return null;
		}
		final java.util.Iterator it = openMaps.values().iterator();
		while (it.hasNext()) {
			final MapModel candidate = (MapModel) it.next();
			if (candidate != null && candidate.getFile() != null
			        && wanted.equals(candidate.getFile().getCanonicalPath())) {
				return candidate;
			}
		}
		return null;
	}

	private static String relativePath(final File root, final File file) throws Exception {
		final String rootPath = root.getCanonicalPath();
		final String filePath = file.getCanonicalPath();
		if (filePath.startsWith(rootPath)) {
			String relative = filePath.substring(rootPath.length());
			if (relative.startsWith(File.separator)) {
				relative = relative.substring(1);
			}
			return relative.replace('\\', '/');
		}
		return file.getName();
	}

	private static boolean isHidden(final File file) {
		if (file == null || !file.isFile()) {
			return false;
		}
		try {
			return Boolean.TRUE.equals(Files.getAttribute(file.toPath(), "dos:hidden"));
		}
		catch (Exception ignored) {
			return file.isHidden();
		}
	}

	private static void hideAgain(final File file) {
		try {
			Files.setAttribute(file.toPath(), "dos:hidden", Boolean.TRUE);
		}
		catch (Exception ignored) {
		}
	}

	private static void runOnEdt(final Runnable action) throws Exception {
		if (SwingUtilities.isEventDispatchThread()) {
			action.run();
			return;
		}
		final Exception[] error = new Exception[1];
		SwingUtilities.invokeAndWait(new Runnable() {
			public void run() {
				try {
					action.run();
				}
				catch (RuntimeException ex) {
					error[0] = ex.getCause() instanceof Exception ? (Exception) ex.getCause() : ex;
				}
				catch (Exception ex) {
					error[0] = ex;
				}
			}
		});
		if (error[0] != null) {
			throw error[0];
		}
	}
}
