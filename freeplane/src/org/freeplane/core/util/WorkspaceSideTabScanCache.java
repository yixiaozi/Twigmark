package org.freeplane.core.util;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Background scan cache for workspace side tabs (file search, activity analysis, etc.).
 * Started after a short delay so application startup is not blocked.
 */
public final class WorkspaceSideTabScanCache {

	private static final int PRELOAD_DELAY_MS = 3000;

	private static volatile List<File> mindMapFiles = Collections.emptyList();
	private static volatile List<File> allFiles = Collections.emptyList();
	private static volatile boolean mindMapScanComplete;
	private static volatile boolean allFilesScanComplete;
	private static volatile boolean preloadScheduled;
	private static volatile int mindMapScanGeneration;
	private static volatile int allFilesScanGeneration;
	private static volatile long mindMapScannedAt;
	private static volatile long allFilesScannedAt;

	private WorkspaceSideTabScanCache() {
	}

	public static void schedulePreload() {
		synchronized (WorkspaceSideTabScanCache.class) {
			if (preloadScheduled) {
				return;
			}
			preloadScheduled = true;
		}
		final javax.swing.Timer timer = new javax.swing.Timer(PRELOAD_DELAY_MS, new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				((javax.swing.Timer) e.getSource()).stop();
				new Thread(new Runnable() {
					public void run() {
						preloadMindMapFiles();
						preloadAllFiles();
					}
				}, "WorkspaceSideTabScanCache").start();
			}
		});
		timer.setRepeats(false);
		timer.start();
	}

	public static boolean isMindMapScanComplete() {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return true;
		}
		return mindMapScanComplete;
	}

	public static boolean isAllFilesScanComplete() {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return true;
		}
		return allFilesScanComplete;
	}

	public static List<File> getMindMapFilesSnapshot() {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return collectBoundMindMaps();
		}
		if (!mindMapScanComplete) {
			return null;
		}
		synchronized (WorkspaceSideTabScanCache.class) {
			return new ArrayList<File>(mindMapFiles);
		}
	}

	/**
	 * Prefer the background preload snapshot; if not ready, scan synchronously and
	 * publish into the cache so subsequent MCP queries avoid another full walk.
	 */
	public static List<File> getMindMapFilesOrCollect() {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return collectBoundMindMaps();
		}
		final List<File> snapshot = getMindMapFilesSnapshot();
		if (snapshot != null) {
			return snapshot;
		}
		final List<File> files = new ArrayList<File>();
		MindMapDataRootResolver.collectMindmapFiles(files);
		sortByLastModifiedDesc(files);
		publishMindMapFiles(files);
		return new ArrayList<File>(files);
	}

	/**
	 * Publish a completed mind-map file walk into the shared cache so other callers
	 * (MCP tools, web library) avoid a second full directory scan.
	 */
	public static void publishMindMapFiles(final List<File> files) {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return;
		}
		final List<File> copy = files == null ? new ArrayList<File>() : new ArrayList<File>(files);
		synchronized (WorkspaceSideTabScanCache.class) {
			mindMapScanGeneration++;
			mindMapFiles = copy;
			mindMapScanComplete = true;
			mindMapScannedAt = System.currentTimeMillis();
		}
	}

	/**
	 * Walk the library again and replace the mind-map snapshot.
	 * The side-tab 刷新 button must call this: the startup snapshot does not see
	 * files restored or copied after the app started.
	 */
	public static List<File> rescanMindMapFiles() {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return collectBoundMindMaps();
		}
		final int generation;
		synchronized (WorkspaceSideTabScanCache.class) {
			generation = ++mindMapScanGeneration;
		}
		final List<File> files = new ArrayList<File>();
		try {
			MindMapDataRootResolver.collectMindmapFiles(files);
			sortByLastModifiedDesc(files);
		}
		catch (final Exception e) {
			LogUtils.warn(e);
			synchronized (WorkspaceSideTabScanCache.class) {
				return mindMapScanComplete ? new ArrayList<File>(mindMapFiles) : files;
			}
		}
		synchronized (WorkspaceSideTabScanCache.class) {
			if (generation == mindMapScanGeneration) {
				mindMapFiles = files;
				mindMapScanComplete = true;
				mindMapScannedAt = System.currentTimeMillis();
				return new ArrayList<File>(mindMapFiles);
			}
			if (mindMapScanComplete) {
				return new ArrayList<File>(mindMapFiles);
			}
			return new ArrayList<File>(files);
		}
	}

	/** Walk the library again and replace the all-files snapshot. */
	public static List<File> rescanAllFiles() {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return collectBoundAllFiles();
		}
		final int generation;
		synchronized (WorkspaceSideTabScanCache.class) {
			generation = ++allFilesScanGeneration;
		}
		final List<File> files = new ArrayList<File>();
		try {
			final File[] scanRoots = MindMapDataRootResolver.getScanRoots();
			for (int i = 0; i < scanRoots.length; i++) {
				if (scanRoots[i] != null && scanRoots[i].exists()) {
					collectAllFiles(scanRoots[i], files);
				}
			}
			sortByLastModifiedDesc(files);
		}
		catch (final Exception e) {
			LogUtils.warn(e);
			synchronized (WorkspaceSideTabScanCache.class) {
				return allFilesScanComplete ? new ArrayList<File>(allFiles) : files;
			}
		}
		synchronized (WorkspaceSideTabScanCache.class) {
			if (generation == allFilesScanGeneration) {
				allFiles = files;
				allFilesScanComplete = true;
				allFilesScannedAt = System.currentTimeMillis();
				return new ArrayList<File>(allFiles);
			}
			if (allFilesScanComplete) {
				return new ArrayList<File>(allFiles);
			}
			return new ArrayList<File>(files);
		}
	}

	public static boolean isMindMapScanStale(final long maxAgeMs) {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return false;
		}
		return !mindMapScanComplete || System.currentTimeMillis() - mindMapScannedAt > maxAgeMs;
	}

	public static boolean isAllFilesScanStale(final long maxAgeMs) {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return false;
		}
		return !allFilesScanComplete || System.currentTimeMillis() - allFilesScannedAt > maxAgeMs;
	}

	/** Drop cached file lists so the next call rescans (e.g. after large imports). */
	public static void invalidate() {
		synchronized (WorkspaceSideTabScanCache.class) {
			mindMapScanGeneration++;
			allFilesScanGeneration++;
			mindMapFiles = Collections.emptyList();
			allFiles = Collections.emptyList();
			mindMapScanComplete = false;
			allFilesScanComplete = false;
			mindMapScannedAt = 0L;
			allFilesScannedAt = 0L;
		}
	}

	public static List<File> getAllFilesSnapshot() {
		if (MindMapDataRootResolver.isLibraryBound()) {
			return collectBoundAllFiles();
		}
		if (!allFilesScanComplete) {
			return null;
		}
		synchronized (WorkspaceSideTabScanCache.class) {
			return new ArrayList<File>(allFiles);
		}
	}

	private static List<File> collectBoundMindMaps() {
		final List<File> files = new ArrayList<File>();
		MindMapDataRootResolver.collectMindmapFiles(files);
		sortByLastModifiedDesc(files);
		return files;
	}

	private static List<File> collectBoundAllFiles() {
		final List<File> files = new ArrayList<File>();
		final File[] scanRoots = MindMapDataRootResolver.getScanRoots();
		for (int i = 0; i < scanRoots.length; i++) {
			if (scanRoots[i] != null && scanRoots[i].exists()) {
				collectAllFiles(scanRoots[i], files);
			}
		}
		sortByLastModifiedDesc(files);
		return files;
	}

	private static void preloadMindMapFiles() {
		final int generation;
		synchronized (WorkspaceSideTabScanCache.class) {
			generation = ++mindMapScanGeneration;
		}
		try {
			final List<File> files = new ArrayList<File>();
			MindMapDataRootResolver.collectMindmapFiles(files);
			sortByLastModifiedDesc(files);
			synchronized (WorkspaceSideTabScanCache.class) {
				if (generation == mindMapScanGeneration) {
					mindMapFiles = files;
					mindMapScannedAt = System.currentTimeMillis();
				}
			}
		}
		catch (final Exception e) {
			LogUtils.warn(e);
		}
		finally {
			synchronized (WorkspaceSideTabScanCache.class) {
				if (generation == mindMapScanGeneration) {
					mindMapScanComplete = true;
					if (mindMapScannedAt == 0L) {
						mindMapScannedAt = System.currentTimeMillis();
					}
				}
			}
		}
	}

	private static void preloadAllFiles() {
		if (McpHeadlessFlags.isLeanMemory()) {
			LogUtils.info("WorkspaceSideTabScanCache: lean memory — skip all-files preload");
			return;
		}
		final int generation;
		synchronized (WorkspaceSideTabScanCache.class) {
			generation = ++allFilesScanGeneration;
		}
		try {
			final List<File> files = new ArrayList<File>();
			final File[] scanRoots = MindMapDataRootResolver.getScanRoots();
			for (int i = 0; i < scanRoots.length; i++) {
				if (scanRoots[i] != null && scanRoots[i].exists()) {
					collectAllFiles(scanRoots[i], files);
				}
			}
			sortByLastModifiedDesc(files);
			synchronized (WorkspaceSideTabScanCache.class) {
				if (generation == allFilesScanGeneration) {
					allFiles = files;
					allFilesScannedAt = System.currentTimeMillis();
				}
			}
		}
		catch (final Exception e) {
			LogUtils.warn(e);
		}
		finally {
			synchronized (WorkspaceSideTabScanCache.class) {
				if (generation == allFilesScanGeneration) {
					allFilesScanComplete = true;
					if (allFilesScannedAt == 0L) {
						allFilesScannedAt = System.currentTimeMillis();
					}
				}
			}
		}
	}

	private static void collectAllFiles(final File dir, final List<File> resultList) {
		final File[] children = dir.listFiles();
		if (children == null) {
			return;
		}
		for (int i = 0; i < children.length; i++) {
			final File child = children[i];
			if (child.isDirectory()) {
				final String name = child.getName();
				if (!name.startsWith(".") && !name.startsWith("_")) {
					collectAllFiles(child, resultList);
				}
			}
			else if (child.isFile()) {
				MindMapFileIdentity.addFileIfNew(child, resultList);
			}
		}
	}

	private static void sortByLastModifiedDesc(final List<File> files) {
		Collections.sort(files, new Comparator<File>() {
			public int compare(final File a, final File b) {
				return Long.compare(b.lastModified(), a.lastModified());
			}
		});
	}
}
