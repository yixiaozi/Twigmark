package org.freeplane.view.swing.features.git;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Commit and push the library when the working folder is already a Git repository. */
public final class GitLibraryPublisher {
	private GitLibraryPublisher() {
	}

	public static boolean hasRepository(final File workDir) {
		return findRepository(workDir) != null;
	}

	public static List changeLines(final File workDir) {
		final List lines = new ArrayList();
		final File repo = findRepository(workDir);
		if (repo == null) {
			return lines;
		}
		final GitCommand.Result status = GitCommand.run(repo, "status", "--porcelain");
		if (status.exitCode != 0) {
			return lines;
		}
		for (int i = 0; i < status.output.size(); i++) {
			final String line = (String) status.output.get(i);
			if (line == null || line.length() < 4) {
				continue;
			}
			final String path = line.substring(3).trim();
			final String kind = line.startsWith("??") ? "新增" : line.indexOf('D') >= 0 ? "删除" : "修改";
			lines.add(kind + "  " + path);
		}
		return lines;
	}

	public static boolean hasLocalChanges(final File workDir) {
		final File repo = findRepository(workDir);
		if (repo == null) {
			return false;
		}
		final GitCommand.Result status = GitCommand.run(repo, "status", "--porcelain");
		return status.exitCode == 0 && status.outputText().length() > 0;
	}

	/**
	 * Stage everything, commit, and push. An empty string means Git is not managing this folder,
	 * or there was nothing new to send.
	 */
	public static String commitAndPush(final File workDir, final String message) {
		final File repo = findRepository(workDir);
		if (repo == null) {
			return "";
		}
		final GitCommand.Result status = GitCommand.run(repo, "status", "--porcelain");
		if (status.exitCode != 0) {
			return "Git 状态没有读到";
		}
		final boolean dirty = status.outputText().length() > 0;
		if (dirty) {
			final GitCommand.Result add = GitCommand.run(repo, "add", "-A");
			if (add.exitCode != 0) {
				return "Git 添加失败：" + add.messageText();
			}
			final String text = message == null || message.trim().length() == 0 ? "更新工作目录" : message.trim();
			final GitCommand.Result commit = GitCommand.run(repo, "commit", "-m", text);
			if (commit.exitCode != 0) {
				final String detail = commit.messageText().toLowerCase();
				if (detail.indexOf("nothing to commit") < 0 && detail.indexOf("no changes added") < 0) {
					return "Git 提交失败：" + commit.messageText();
				}
			}
		}
		final GitCommand.Result ahead = GitCommand.run(repo, "status", "-sb");
		final boolean needsPush = ahead.outputText().indexOf("ahead") >= 0 || dirty;
		if (!needsPush) {
			return "";
		}
		final GitCommand.Result push = GitCommand.runRemote(repo, "push");
		if (push.exitCode != 0) {
			final String detail = push.messageText();
			if (detail.toLowerCase().indexOf("no upstream") >= 0 || detail.indexOf("has no upstream") >= 0) {
				return dirty ? "Git 已提交，远程还没有设置上游" : "";
			}
			return (dirty ? "Git 已提交，推送失败：" : "Git 推送失败：") + detail;
		}
		return dirty ? "Git 已提交并推送" : "Git 已推送";
	}

	/**
	 * The Git commit closest to a sync version. Its files and message can differ from the website commit.
	 */
	public static RecordedCommit findAround(final File workDir, final long epochSeconds, final String title) {
		final File repo = findRepository(workDir);
		if (repo == null) {
			return null;
		}
		final GitCommand.Result log = GitCommand.run(repo, "log", "-n", "40", "--format=%H%x09%ct%x09%s");
		if (log.exitCode != 0) {
			return null;
		}
		String bestHash = "";
		String bestSubject = "";
		long bestDistance = Long.MAX_VALUE;
		final String wanted = title == null ? "" : title.trim();
		for (int i = 0; i < log.output.size(); i++) {
			final String line = (String) log.output.get(i);
			if (line == null) {
				continue;
			}
			final int tab1 = line.indexOf('\t');
			final int tab2 = tab1 < 0 ? -1 : line.indexOf('\t', tab1 + 1);
			if (tab1 < 0 || tab2 < 0) {
				continue;
			}
			final String hash = line.substring(0, tab1).trim();
			final String subject = line.substring(tab2 + 1).trim();
			long when = 0L;
			try {
				when = Long.parseLong(line.substring(tab1 + 1, tab2).trim());
			}
			catch (Exception ignore) {
			}
			final long distance = Math.abs(when - epochSeconds);
			final boolean titleHit = wanted.length() > 0
			        && (subject.indexOf(wanted) >= 0 || wanted.indexOf(subject) >= 0);
			if (titleHit && distance < 7200L && (bestHash.length() == 0 || distance < bestDistance)) {
				bestHash = hash;
				bestSubject = subject;
				bestDistance = distance;
				continue;
			}
			if (bestHash.length() == 0 && distance < bestDistance && distance <= 180L) {
				bestHash = hash;
				bestSubject = subject;
				bestDistance = distance;
			}
		}
		if (bestHash.length() == 0) {
			return null;
		}
		final GitCommand.Result show = GitCommand.run(repo, "show", "--name-status", "-M", "--format=%B", "-n", "1",
		        bestHash);
		final List files = new ArrayList();
		final StringBuilder body = new StringBuilder();
		boolean filesStarted = false;
		if (show.exitCode == 0) {
			for (int i = 0; i < show.output.size(); i++) {
				final String line = (String) show.output.get(i);
				if (line == null) {
					continue;
				}
				if (line.length() > 2 && line.charAt(0) == 'R') {
					final int first = line.indexOf('\t');
					final int second = first < 0 ? -1 : line.indexOf('\t', first + 1);
					if (first > 0 && second > first) {
						filesStarted = true;
						files.add("更名\t" + line.substring(first + 1, second).trim() + "\t"
						        + line.substring(second + 1).trim());
						continue;
					}
				}
				if (line.length() > 2 && line.charAt(1) == '\t'
				        && "AMDTRCU".indexOf(line.charAt(0)) >= 0) {
					filesStarted = true;
					final String path = line.substring(2).trim();
					final String kind = line.charAt(0) == 'A' ? "新增" : line.charAt(0) == 'D' ? "删除" : "修改";
					files.add(kind + "\t" + path);
					continue;
				}
				if (!filesStarted) {
					if (body.length() > 0) {
						body.append('\n');
					}
					body.append(line);
				}
			}
		}
		return new RecordedCommit(bestHash, bestSubject, body.toString().trim(), files);
	}

	public static boolean exportFile(final File workDir, final String hash, final String relativePath, final File dest) {
		final File repo = findRepository(workDir);
		if (repo == null || hash == null || relativePath == null || dest == null) {
			return false;
		}
		final String spec = hash + ":" + relativePath.replace('\\', '/');
		return GitCommand.exportStdout(repo, dest, "show", spec);
	}

	public static final class RecordedCommit {
		public final String hash;
		public final String subject;
		public final String body;
		public final List files;

		public RecordedCommit(final String hash, final String subject, final String body, final List files) {
			this.hash = hash == null ? "" : hash;
			this.subject = subject == null ? "" : subject;
			this.body = body == null ? "" : body;
			this.files = files == null ? new ArrayList() : files;
		}
	}

	private static File findRepository(final File workDir) {
		File dir = workDir;
		while (dir != null) {
			if (new File(dir, ".git").exists()) {
				return dir;
			}
			dir = dir.getParentFile();
		}
		final File located = GitConfig.locateRepository();
		if (located != null && workDir != null) {
			final String root = located.getAbsolutePath();
			final String wanted = workDir.getAbsolutePath();
			if (wanted.startsWith(root)) {
				return located;
			}
		}
		return null;
	}
}
