package org.freeplane.features.ui;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;

import javax.swing.JLabel;
import javax.swing.Timer;

import org.freeplane.core.util.Compat;
import org.freeplane.core.util.MindMapDataRootResolver;

import com.sun.jna.Native;
import com.sun.jna.Structure;
import com.sun.jna.platform.win32.BaseTSD;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinNT;
import com.sun.jna.win32.StdCallLibrary;

/** Status-bar text for this process: CPU, memory, and the last server sync. */
final class StatusResourceMonitor {
	private final JLabel label;
	private final Timer timer;
	private long previousCpuTime = -1L;
	private long previousWallTime = -1L;

	StatusResourceMonitor(final JLabel label) {
		this.label = label;
		this.timer = new Timer(1000, new java.awt.event.ActionListener() {
			public void actionPerformed(final java.awt.event.ActionEvent e) {
				refresh();
			}
		});
	}

	void start() {
		refresh();
		timer.start();
	}

	private void refresh() {
		final String cpu = cpuText();
		final String memory = memoryText();
		final String sync = contactText("twigmark-last-contact.txt");
		final String timeline = contactText("timeline-last-contact.txt");
		label.setText("CPU " + cpu + "    内存 " + memory + "    同步:" + sync + "    时间轴:" + timeline);
		label.setToolTipText(null);
		label.setVisible(true);
	}

	private String cpuText() {
		try {
			final java.lang.management.OperatingSystemMXBean raw = ManagementFactory.getOperatingSystemMXBean();
			if (raw instanceof com.sun.management.OperatingSystemMXBean) {
				final double load = ((com.sun.management.OperatingSystemMXBean) raw).getProcessCpuLoad();
				if (load >= 0d) {
					return Math.round(load * 100d) + "%";
				}
			}
			if (raw instanceof com.sun.management.OperatingSystemMXBean) {
				final long cpu = ((com.sun.management.OperatingSystemMXBean) raw).getProcessCpuTime();
				final long wall = System.nanoTime();
				if (previousCpuTime >= 0L && wall > previousWallTime) {
					final int processors = Math.max(1, raw.getAvailableProcessors());
					final double load = (cpu - previousCpuTime) / (double) ((wall - previousWallTime) * processors);
					previousCpuTime = cpu;
					previousWallTime = wall;
					return Math.max(0, Math.round(load * 100d)) + "%";
				}
				previousCpuTime = cpu;
				previousWallTime = wall;
			}
		}
		catch (Throwable ignored) {
		}
		return "--";
	}

	private String memoryText() {
		final long bytes = processMemoryBytes();
		if (bytes <= 0L) {
			return "--";
		}
		final double mb = bytes / (1024d * 1024d);
		if (mb >= 1024d) {
			return String.format(java.util.Locale.CHINA, "%.1f GB", Double.valueOf(mb / 1024d));
		}
		return Math.round(mb) + " MB";
	}

	private static long processMemoryBytes() {
		if (Compat.isWindowsOS()) {
			try {
				final WinNT.HANDLE process = Kernel32.INSTANCE.GetCurrentProcess();
				final ProcessMemoryCounters counters = new ProcessMemoryCounters();
				counters.cb = counters.size();
				if (PsapiLibrary.INSTANCE.GetProcessMemoryInfo(process, counters, counters.cb)) {
					return counters.WorkingSetSize.longValue();
				}
			}
			catch (Throwable ignored) {
			}
		}
		try {
			final MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
			return memory.getHeapMemoryUsage().getUsed() + memory.getNonHeapMemoryUsage().getUsed();
		}
		catch (Throwable ignored) {
			return -1L;
		}
	}

	private static String contactText(final String fileName) {
		final long when = contactMillis(fileName);
		if (when <= 0L) {
			return "还没有";
		}
		long seconds = (System.currentTimeMillis() - when) / 1000L;
		if (seconds < 0L) {
			seconds = 0L;
		}
		if (seconds < 60L) {
			return seconds + "秒前";
		}
		final long minutes = seconds / 60L;
		if (minutes < 60L) {
			return minutes + "分钟前";
		}
		final long hours = minutes / 60L;
		if (hours < 24L) {
			return hours + "小时前";
		}
		return (hours / 24L) + "天前";
	}

	private static long contactMillis(final String fileName) {
		final File dir = MindMapDataRootResolver.getApplicationConfigDirectory();
		if (dir == null) {
			return 0L;
		}
		final File store = new File(dir, fileName);
		if (!store.isFile()) {
			return 0L;
		}
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(store), "UTF-8"));
			final String line = reader.readLine();
			if (line == null) {
				return 0L;
			}
			return Long.parseLong(line.trim());
		}
		catch (Exception ignored) {
			return 0L;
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

	private interface PsapiLibrary extends StdCallLibrary {
		PsapiLibrary INSTANCE = (PsapiLibrary) Native.loadLibrary("psapi", PsapiLibrary.class);

		boolean GetProcessMemoryInfo(WinNT.HANDLE process, ProcessMemoryCounters counters, int cb);
	}

	public static class ProcessMemoryCounters extends Structure {
		public int cb;
		public int PageFaultCount;
		public BaseTSD.SIZE_T PeakWorkingSetSize;
		public BaseTSD.SIZE_T WorkingSetSize;
		public BaseTSD.SIZE_T QuotaPeakPagedPoolUsage;
		public BaseTSD.SIZE_T QuotaPagedPoolUsage;
		public BaseTSD.SIZE_T QuotaPeakNonPagedPoolUsage;
		public BaseTSD.SIZE_T QuotaNonPagedPoolUsage;
		public BaseTSD.SIZE_T PagefileUsage;
		public BaseTSD.SIZE_T PeakPagefileUsage;

		protected java.util.List getFieldOrder() {
			return java.util.Arrays.asList(new String[] { "cb", "PageFaultCount", "PeakWorkingSetSize", "WorkingSetSize",
			        "QuotaPeakPagedPoolUsage", "QuotaPagedPoolUsage", "QuotaPeakNonPagedPoolUsage",
			        "QuotaNonPagedPoolUsage", "PagefileUsage", "PeakPagefileUsage" });
		}
	}
}
