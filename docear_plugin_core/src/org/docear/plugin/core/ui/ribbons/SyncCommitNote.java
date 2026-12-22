package org.docear.plugin.core.ui.ribbons;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.docear.plugin.core.auth.TwigmarkAuthClient;
import org.freeplane.core.util.LogUtils;
import org.freeplane.features.help.MindMapCompareDialog;

/**
 * Separate titles and details for the website sync and the Git commit.
 * The model only sees redacted structure, not note text or amounts.
 */
final class SyncCommitNote {
	private static final int AI_WAIT_SECONDS = 90;

	private SyncCommitNote() {
	}

	static String local(final List changes) {
		return localNote("更新", changes);
	}

	static String[] writeSeparate(final File root, final List syncChanges, final List gitChanges) {
		final String syncFallback = localNote("网站同步", syncChanges);
		final String gitFallback = localNote("Git 提交", gitChanges);
		final boolean syncHas = syncChanges != null && !syncChanges.isEmpty();
		final boolean gitHas = gitChanges != null && !gitChanges.isEmpty();
		if (!syncHas && !gitHas) {
			return new String[] { syncFallback, gitFallback };
		}
		final String generated = askAi(prompt(root, syncChanges, gitChanges));
		final String syncNote = syncHas ? sectionOr(generated, "[网站]", "[Git]", syncFallback) : syncFallback;
		final String gitNote = gitHas ? sectionOr(generated, "[Git]", null, gitFallback) : gitFallback;
		return new String[] { syncNote, gitNote };
	}

	static String titleOf(final String note) {
		if (note == null) {
			return "";
		}
		final int line = note.indexOf('\n');
		final String title = (line < 0 ? note : note.substring(0, line)).trim();
		return title.length() > 40 ? title.substring(0, 40) : title;
	}

	private static String localNote(final String label, final List changes) {
		final int count = changes == null ? 0 : changes.size();
		if (count == 0) {
			return label + "没有文件";
		}
		final StringBuilder body = new StringBuilder();
		final int limit = Math.min(count, 12);
		for (int i = 0; i < limit; i++) {
			if (i > 0) {
				body.append('\n');
			}
			body.append(labelOf(changes.get(i)));
		}
		if (count > limit) {
			body.append("\n…等 ").append(count).append(" 处");
		}
		return label + " " + count + " 个文件\n\n" + body;
	}

	private static String prompt(final File root, final List syncChanges, final List gitChanges) {
		final StringBuilder text = new StringBuilder();
		text.append("你在为同一次操作写两份中文提交说明。网站同步和 Git 提交的文件可能不一样，必须分成两段，不能共用同一段话。\n");
		text.append("每段第一行是不超过24个字的标题，空一行，再用3到6行写详情。详情要写出改了哪类内容：哪份导图新建或修改、节点是增加还是改写、有没有程序文件。\n");
		text.append("不要写出金额、账号、密码、电话、证件号、具体收支、备注原文，也不要复述节点原句。看到数字就写成「若干」。\n");
		text.append("只按这个格式输出：\n[网站]\n标题\n\n详情\n[Git]\n标题\n\n详情\n\n");
		text.append("网站同步的文件：\n").append(listOrNone(syncChanges));
		text.append("\n\n网站上这些导图的结构差异（备注和具体数字已去掉）：\n");
		text.append(mapBrief(root, syncChanges));
		text.append("\n\nGit 提交的文件：\n").append(listOrNone(gitChanges));
		text.append("\n\nGit 里这些导图的结构差异（备注和具体数字已去掉）：\n");
		text.append(mapBrief(root, gitChanges));
		return text.toString();
	}

	private static String listOrNone(final List changes) {
		if (changes == null || changes.isEmpty()) {
			return "（这一侧没有文件）";
		}
		final StringBuilder body = new StringBuilder();
		final int limit = Math.min(changes.size(), 20);
		for (int i = 0; i < limit; i++) {
			if (i > 0) {
				body.append('\n');
			}
			body.append(labelOf(changes.get(i)));
		}
		if (changes.size() > limit) {
			body.append("\n…还有 ").append(changes.size() - limit).append(" 个");
		}
		return body.toString();
	}

	private static String mapBrief(final File root, final List changes) {
		if (root == null || changes == null || changes.isEmpty()) {
			return "（没有导图）";
		}
		final List maps = new ArrayList();
		for (int i = 0; i < changes.size() && maps.size() < 4; i++) {
			final Object item = changes.get(i);
			final String path = pathOf(item);
			if (item instanceof org.docear.plugin.core.auth.TwigmarkSyncSnapshot.Change
			        && ((org.docear.plugin.core.auth.TwigmarkSyncSnapshot.Change) item).directory) {
				continue;
			}
			if (!path.toLowerCase().endsWith(".mm")) {
				continue;
			}
			maps.add(changes.get(i));
		}
		if (maps.isEmpty()) {
			return "（没有导图，只有其他文件）";
		}
		final StringBuilder brief = new StringBuilder();
		TwigmarkAuthClient client = null;
		for (int i = 0; i < maps.size(); i++) {
			final Object item = maps.get(i);
			final String line = labelOf(item);
			final String path = pathOf(item);
			if (i > 0) {
				brief.append("\n");
			}
			brief.append(path).append("：");
			try {
				final File local = new File(root, path.replace('/', File.separatorChar));
				File past = null;
				if (line.indexOf("新增") < 0 && TwigmarkAuthClient.isSignedIn()) {
					if (client == null) {
						client = new TwigmarkAuthClient();
					}
					String committedPath = path;
					if (item instanceof org.docear.plugin.core.auth.TwigmarkSyncSnapshot.Change) {
						final String from = ((org.docear.plugin.core.auth.TwigmarkSyncSnapshot.Change) item).fromPath;
						if (from.length() > 0) {
							committedPath = from;
						}
					}
					past = client.materializeCommitted(committedPath);
				}
				final File right = local.isFile() ? local : null;
				final File left = line.indexOf("删除") >= 0 ? past : line.indexOf("新增") >= 0 ? null : past;
				final File current = line.indexOf("删除") >= 0 ? null : right;
				brief.append(MindMapCompareDialog.describeChanges(left, current));
			}
			catch (Exception ex) {
				brief.append("没有读出节点差异");
			}
		}
		return brief.toString();
	}

	private static String labelOf(final Object item) {
		if (item instanceof org.docear.plugin.core.auth.TwigmarkSyncSnapshot.Change) {
			return ((org.docear.plugin.core.auth.TwigmarkSyncSnapshot.Change) item).label();
		}
		return String.valueOf(item);
	}

	private static String pathOf(final Object item) {
		if (item instanceof org.docear.plugin.core.auth.TwigmarkSyncSnapshot.Change) {
			return ((org.docear.plugin.core.auth.TwigmarkSyncSnapshot.Change) item).path.replace('\\', '/');
		}
		final String line = String.valueOf(item);
		final int split = line.lastIndexOf("  ");
		final String path = split < 0 ? line.trim() : line.substring(split + 2).trim();
		return path.replace('\\', '/');
	}

	private static String askAi(final String prompt) {
		try {
			final String enabled = org.freeplane.core.resources.ResourceController.getResourceController()
			        .getProperty("ai.enabled", "true");
			if (enabled != null && "false".equalsIgnoreCase(enabled.trim())) {
				return "";
			}
		}
		catch (Exception ignore) {
		}
		try {
			final Class controllerClass = Class.forName("org.docear.plugin.ai.DocearAiController");
			final Object controller = controllerClass.getMethod("getController", new Class[0]).invoke(null, new Object[0]);
			if (controller == null) {
				return "";
			}
			final Object backend = controllerClass.getMethod("getBackend", new Class[0]).invoke(controller, new Object[0]);
			if (backend == null) {
				return "";
			}
			final Method available = backend.getClass().getMethod("isAvailable", new Class[0]);
			if (!Boolean.TRUE.equals(available.invoke(backend, new Object[0]))) {
				return "";
			}
			final Method chat = backend.getClass().getMethod("chat", new Class[] { String.class });
			return chatWithTimeout(backend, chat, prompt);
		}
		catch (ClassNotFoundException missing) {
			return "";
		}
		catch (Exception ex) {
			LogUtils.info("Sync commit note skipped AI: " + ex.getMessage());
			return "";
		}
	}

	private static String chatWithTimeout(final Object backend, final Method chat, final String prompt) {
		final ExecutorService pool = Executors.newSingleThreadExecutor();
		try {
			final Future future = pool.submit(new Callable() {
				public Object call() throws Exception {
					return chat.invoke(backend, new Object[] { prompt });
				}
			});
			final Object value = future.get(AI_WAIT_SECONDS, TimeUnit.SECONDS);
			return value == null ? "" : String.valueOf(value);
		}
		catch (Exception ex) {
			try {
				backend.getClass().getMethod("cancelCurrentRequest", new Class[0]).invoke(backend, new Object[0]);
			}
			catch (Exception ignore) {
			}
			LogUtils.info("Sync commit note AI timed out: " + ex.getMessage());
			return "";
		}
		finally {
			pool.shutdownNow();
		}
	}

	private static String sectionOr(final String raw, final String start, final String end, final String fallback) {
		if (raw == null || raw.trim().length() == 0) {
			return fallback;
		}
		final int from = raw.indexOf(start);
		if (from < 0) {
			return fallback;
		}
		final int body = from + start.length();
		final int to = end == null ? raw.length() : indexAfter(raw, end, body);
		final String slice = raw.substring(body, to < 0 ? raw.length() : to);
		final String tidy = tidy(slice);
		return tidy.length() == 0 ? fallback : tidy;
	}

	private static int indexAfter(final String raw, final String mark, final int from) {
		final int at = raw.indexOf(mark, from);
		return at < 0 ? raw.length() : at;
	}

	private static String tidy(final String raw) {
		final String[] lines = raw.replace('\r', '\n').split("\n");
		final StringBuilder kept = new StringBuilder();
		int content = 0;
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].trim();
			if (line.length() == 0) {
				continue;
			}
			if (line.startsWith("```") || line.startsWith("[网站]") || line.startsWith("[Git]")) {
				continue;
			}
			while (line.startsWith("#") || line.startsWith("-") || line.startsWith("*") || line.startsWith("\"")
			        || line.startsWith("“")) {
				line = line.substring(1).trim();
			}
			while (line.endsWith("\"") || line.endsWith("”")) {
				line = line.substring(0, line.length() - 1).trim();
			}
			if (line.length() == 0 || "标题".equals(line) || "详情".equals(line)) {
				continue;
			}
			line = scrubLine(line);
			if (kept.length() > 0) {
				kept.append(content == 1 ? "\n\n" : "\n");
			}
			kept.append(line);
			content++;
			if (content >= 7) {
				break;
			}
		}
		return kept.toString().trim();
	}

	private static String scrubLine(final String line) {
		final StringBuilder kept = new StringBuilder();
		int digits = 0;
		for (int i = 0; i < line.length(); i++) {
			final char c = line.charAt(i);
			if (c >= '0' && c <= '9') {
				digits++;
				continue;
			}
			if (digits > 0) {
				if (digits >= 4) {
					kept.append("若干");
				}
				else {
					kept.append(line.substring(i - digits, i));
				}
				digits = 0;
			}
			kept.append(c);
		}
		if (digits >= 4) {
			kept.append("若干");
		}
		else if (digits > 0) {
			kept.append(line.substring(line.length() - digits));
		}
		return kept.toString();
	}
}
