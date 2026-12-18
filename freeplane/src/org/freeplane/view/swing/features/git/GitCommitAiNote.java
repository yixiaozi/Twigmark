package org.freeplane.view.swing.features.git;

import java.io.File;
import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.freeplane.core.util.LogUtils;
import org.freeplane.features.help.MindMapCompareDialog;

/** Asks the configured AI for a Git commit title and detail. Node wording stays redacted. */
final class GitCommitAiNote {
	private static final int AI_WAIT_SECONDS = 90;

	private GitCommitAiNote() {
	}

	static String[] generate(final File repo, final List selected) {
		final String generated = askAi(prompt(repo, selected));
		return splitNote(generated);
	}

	static String compose(final String title, final String detail) {
		final String head = title == null ? "" : title.trim();
		final String body = detail == null ? "" : detail.trim();
		if (head.length() == 0) {
			return body;
		}
		if (body.length() == 0) {
			return head;
		}
		return head + "\n\n" + body;
	}

	private static String prompt(final File repo, final List selected) {
		final StringBuilder text = new StringBuilder();
		text.append("你在为一次 Git 提交写中文说明。\n");
		text.append("第一行是不超过24个字的标题，空一行，再用3到6行写详情。\n");
		text.append("详情要写出改了哪类内容：哪份导图新建或修改、节点是增加还是改写、有没有程序文件。\n");
		text.append("不要写出金额、账号、密码、电话、证件号、具体收支、备注原文，也不要复述节点原句。看到数字就写成「若干」。\n");
		text.append("只输出标题和详情，不要加前后说明。\n\n");
		text.append("这次提交的文件：\n").append(fileList(selected));
		text.append("\n\n这些导图相对上一版的结构差异（备注和具体数字已去掉）：\n");
		text.append(mapBrief(repo, selected));
		return text.toString();
	}

	private static String fileList(final List selected) {
		if (selected == null || selected.isEmpty()) {
			return "（没有文件）";
		}
		final StringBuilder body = new StringBuilder();
		final int limit = Math.min(selected.size(), 30);
		for (int i = 0; i < limit; i++) {
			final GitFileChange change = (GitFileChange) selected.get(i);
			if (i > 0) {
				body.append('\n');
			}
			body.append(statusLabel(change.getStatus())).append("  ").append(change.getRelativePath());
		}
		if (selected.size() > limit) {
			body.append("\n…还有 ").append(selected.size() - limit).append(" 个");
		}
		return body.toString();
	}

	private static String statusLabel(final GitFileChange.Status status) {
		if (status == GitFileChange.Status.ADDED) {
			return "新增";
		}
		if (status == GitFileChange.Status.DELETED) {
			return "删除";
		}
		return "修改";
	}

	private static String mapBrief(final File repo, final List selected) {
		if (repo == null || selected == null || selected.isEmpty()) {
			return "（没有导图）";
		}
		final StringBuilder brief = new StringBuilder();
		int maps = 0;
		for (int i = 0; i < selected.size() && maps < 4; i++) {
			final GitFileChange change = (GitFileChange) selected.get(i);
			final String path = change.getRelativePath().replace('\\', '/');
			if (!path.toLowerCase().endsWith(".mm")) {
				continue;
			}
			if (maps > 0) {
				brief.append('\n');
			}
			brief.append(path).append("：");
			File past = null;
			try {
				if (change.getStatus() != GitFileChange.Status.ADDED) {
					past = File.createTempFile("git-ai-", ".mm");
					past.deleteOnExit();
					if (!GitCommand.exportStdout(repo, past, "show", "HEAD:" + path)) {
						past.delete();
						past = null;
					}
				}
				final File current = change.getStatus() == GitFileChange.Status.DELETED
				        ? null : new File(repo, path.replace('/', File.separatorChar));
				brief.append(MindMapCompareDialog.describeChanges(past, current != null && current.isFile() ? current : null));
			}
			catch (Exception ex) {
				brief.append("没有读出节点差异");
			}
			finally {
				if (past != null) {
					past.delete();
				}
			}
			maps++;
		}
		return maps == 0 ? "（没有导图，只有其他文件）" : brief.toString();
	}

	private static String askAi(final String prompt) {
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
			LogUtils.info("Git commit AI summary skipped: " + ex.getMessage());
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
			LogUtils.info("Git commit AI summary timed out: " + ex.getMessage());
			return "";
		}
		finally {
			pool.shutdownNow();
		}
	}

	private static String[] splitNote(final String raw) {
		final String tidy = tidy(raw);
		if (tidy.length() == 0) {
			return new String[] { "", "" };
		}
		final int split = tidy.indexOf("\n\n");
		if (split < 0) {
			final int line = tidy.indexOf('\n');
			if (line < 0) {
				return new String[] { clipTitle(tidy), "" };
			}
			return new String[] { clipTitle(tidy.substring(0, line)), tidy.substring(line + 1).trim() };
		}
		return new String[] { clipTitle(tidy.substring(0, split)), tidy.substring(split + 2).trim() };
	}

	private static String clipTitle(final String title) {
		final String text = title == null ? "" : title.trim();
		return text.length() > 40 ? text.substring(0, 40) : text;
	}

	private static String tidy(final String raw) {
		if (raw == null || raw.trim().length() == 0) {
			return "";
		}
		final String[] lines = raw.replace('\r', '\n').split("\n");
		final StringBuilder kept = new StringBuilder();
		int content = 0;
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].trim();
			if (line.length() == 0) {
				if (content == 1 && kept.length() > 0 && kept.charAt(kept.length() - 1) != '\n') {
					kept.append('\n');
				}
				continue;
			}
			if (line.startsWith("```") || line.startsWith("[Git]") || line.startsWith("[网站]")) {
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
			if (kept.length() > 0 && kept.charAt(kept.length() - 1) != '\n') {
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
}
