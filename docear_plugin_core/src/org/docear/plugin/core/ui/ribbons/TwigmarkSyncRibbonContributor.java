package org.docear.plugin.core.ui.ribbons;

import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.GridLayout;
import java.io.File;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import org.docear.plugin.core.auth.TwigmarkAuthClient;
import org.docear.plugin.core.auth.TwigmarkSyncActivity;
import org.docear.plugin.core.auth.TwigmarkSyncSnapshot;
import org.freeplane.core.ui.ribbon.ARibbonContributor;
import org.freeplane.core.ui.ribbon.IRibbonContributorFactory;
import org.freeplane.core.ui.ribbon.RibbonBuildContext;
import org.freeplane.core.resources.ResourceController;
import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.view.swing.features.git.GitLibraryPublisher;
import org.freeplane.view.swing.features.git.GitTabPanel;
import org.freeplane.core.util.TextUtils;
import org.freeplane.features.help.MindMapCompareDialog;
import org.freeplane.features.help.MindMapMergeDialog;
import org.pushingpixels.flamingo.api.common.HorizontalAlignment;
import org.pushingpixels.flamingo.api.common.JCommandButton;
import org.pushingpixels.flamingo.api.common.RichTooltip;
import org.pushingpixels.flamingo.api.common.icon.ImageWrapperResizableIcon;
import org.pushingpixels.flamingo.api.common.icon.ResizableIcon;
import org.pushingpixels.flamingo.api.ribbon.JRibbonBand;
import org.pushingpixels.flamingo.api.ribbon.JRibbonComponent;
import org.pushingpixels.flamingo.api.ribbon.RibbonElementPriority;

/**
 * Tools-tab band: compare the library with the server, and offer sync, commit, and pull.
 * When the server commit is newer, it is merged down automatically. Local edits are kept.
 */
public class TwigmarkSyncRibbonContributor implements IRibbonContributorFactory {
	private static final int JOB_AUTO = 0;
	private static final int JOB_SYNC = 1;
	private static final int JOB_COMMIT = 2;
	private static final int JOB_PULL = 3;

	private final AtomicBoolean scanning = new AtomicBoolean(false);
	private final AtomicBoolean autoQueued = new AtomicBoolean(false);
	private volatile TwigmarkSyncSnapshot.Delta delta = new TwigmarkSyncSnapshot.Delta(false, 0);
	private volatile TwigmarkSyncSnapshot.Delta liveDelta = new TwigmarkSyncSnapshot.Delta(false, 0);
	private volatile boolean serverKnown;
	private volatile String serverCommitId = "";
	private volatile int serverVersionCount = -1;
	private volatile int unsyncedCount;
	private volatile java.util.Set unsyncedPaths = java.util.Collections.emptySet();
	private JLabel versionCell;
	private volatile String compareError;
	private JRibbonBand syncBand;
	private final UncommittedFilesPopup filesPopup = new UncommittedFilesPopup();
	private JCommandButton syncButton;
	private JCommandButton compareButton;
	private JCommandButton commitButton;
	private JCommandButton pullButton;
	private JLabel[][] statValues;
	private int statsGeneration;
	private String statsKey = "";
	private Map nodeCountByPath;

	public ARibbonContributor getContributor(final Properties attributes) {
		return new ARibbonContributor() {
			public String getKey() {
				return "twigmarkSyncRibbon";
			}

			public void contribute(final RibbonBuildContext context, final ARibbonContributor parent) {
				if (parent == null) {
					return;
				}
				try {
					contributeSyncBand(parent);
				}
				catch (Throwable error) {
					LogUtils.severe("Twigmark sync ribbon skipped: " + error.getMessage(), error);
				}
			}

			private void contributeSyncBand(final ARibbonContributor parent) {
				syncBand = new JRibbonBand(
				        TextUtils.removeTranslateComment(TextUtils.getText("ribbon.sync.comparing")), null);
				syncButton = actionButton("ribbon.sync.action", "ribbon.sync.action.tooltip",
				        "/images/docear/tools/sync-both.png", JOB_SYNC);
				compareButton = actionButton("ribbon.sync.compare", "ribbon.sync.compare.tooltip",
				        "/images/docear/tools/map-compare.png", -1);
				commitButton = actionButton("ribbon.sync.commit", "ribbon.sync.commit.tooltip",
				        "/images/docear/tools/sync-commit.png", JOB_COMMIT);
				pullButton = actionButton("ribbon.sync.pull", "ribbon.sync.pull.tooltip",
				        "/images/docear/tools/sync-pull.png", JOB_PULL);
				syncBand.addCommandButton(syncButton, RibbonElementPriority.MEDIUM);
				syncBand.addCommandButton(compareButton, RibbonElementPriority.MEDIUM);
				syncBand.addCommandButton(commitButton, RibbonElementPriority.MEDIUM);
				syncBand.addCommandButton(pullButton, RibbonElementPriority.MEDIUM);
				final JPanel stats = buildStatsPanel();
				final JRibbonComponent statsComponent = new JRibbonComponent(stats);
				statsComponent.setOpaque(false);
				statsComponent.setHorizontalAlignment(HorizontalAlignment.FILL);
				syncBand.startGroup();
				syncBand.addRibbonComponent(statsComponent, 3);
				applyStats(new int[] { 0, 0, 0, 0, 0, 0, 0, 0, 0 }, null);
				filesPopup.install(syncBand);
				parent.addChild(syncBand, new ChildProperties(parseOrderSettings("last")));
				TwigmarkSyncActivity.addListener(new TwigmarkSyncActivity.Listener() {
					public void changed() {
						SwingUtilities.invokeLater(new Runnable() {
							public void run() {
								refreshLabel();
							}
						});
					}
				});
				final Timer timer = new Timer(45000, new java.awt.event.ActionListener() {
					public void actionPerformed(final java.awt.event.ActionEvent e) {
						scheduleScan();
					}
				});
				timer.setRepeats(true);
				timer.start();
				scheduleScan();
			}

			private JCommandButton actionButton(final String textKey, final String tipKey, final String iconPath,
			        final int mode) {
				final String title = TextUtils.getText(textKey);
				final ResizableIcon icon = loadIcon(iconPath);
				final JCommandButton button = icon == null ? new JCommandButton(title) : new JCommandButton(title, icon);
				button.setActionRichTooltip(new RichTooltip(title, TextUtils.getText(tipKey)));
				button.addActionListener(new java.awt.event.ActionListener() {
					public void actionPerformed(final java.awt.event.ActionEvent e) {
						if (mode < 0) {
							startCompare();
						}
						else {
							startJob(mode);
						}
					}
				});
				return button;
			}

			public void addChild(final Object child, final ChildProperties properties) {
			}
		};
	}

	private static ResizableIcon loadIcon(final String path) {
		try {
			final URL location = ResourceController.getResourceController().getResource(path);
			if (location != null) {
				return ImageWrapperResizableIcon.getIcon(location, new Dimension(16, 16));
			}
		}
		catch (Throwable error) {
			LogUtils.warn("Twigmark sync icon missing: " + path);
		}
		return null;
	}

	private void startJob(final int mode) {
		if (!TwigmarkAuthClient.isSignedIn()) {
			if (mode == JOB_AUTO) {
				autoQueued.set(false);
			}
			else {
				JOptionPane.showMessageDialog(syncButton, TextUtils.getText("ribbon.sync.need_login"),
				        TextUtils.getText("ribbon.sync.band"), JOptionPane.INFORMATION_MESSAGE);
			}
			return;
		}
		if (TwigmarkSyncActivity.isRunning()) {
			if (mode == JOB_AUTO) {
				autoQueued.set(false);
			}
			return;
		}
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		TwigmarkSyncActivity.installStatusBar();
		TwigmarkSyncActivity.begin(TextUtils.getText("ProductSettingsAction.account.sync_progress_pull"));
		setButtonsEnabled(false);
		new Thread(new Runnable() {
			public void run() {
				try {
					final TwigmarkAuthClient client = new TwigmarkAuthClient();
					final TwigmarkAuthClient.SyncProgress progress = new TwigmarkAuthClient.SyncProgress() {
						public void onProgress(final String stage, final int done, final int total, final String detail) {
							final String text = progressText(stage, done, total, detail);
							if (TwigmarkSyncActivity.isRunning()) {
								TwigmarkSyncActivity.progress(text);
							}
							else {
								TwigmarkSyncActivity.begin(text);
							}
						}
					};
					final TwigmarkAuthClient.SyncResult merged = client.mergePull(root, progress);
					liveDelta = new TwigmarkAuthClient().dropUnchangedMaps(root, TwigmarkSyncSnapshot.compare(root));
					delta = versionDelta(root, liveDelta);
					serverCommitId = merged.commitId == null ? TwigmarkSyncSnapshot.lastCommitId() : merged.commitId;
					serverKnown = true;
					readServerVersion(client);
					compareError = null;
					if (mode == JOB_AUTO) {
						final TwigmarkAuthClient.SyncResult published = publishChanged(client, root, progress, false);
						TwigmarkSyncActivity.finish(TextUtils.format("ribbon.sync.merged",
						        Integer.valueOf(merged.blobsDownloaded), Integer.valueOf(merged.keptLocal))
						        + (published.blobsUploaded > 0 ? "，已同步 " + published.entryCount + " 处改动" : ""));
						return;
					}
					if (mode == JOB_PULL) {
						TwigmarkSyncActivity.finish(TextUtils.format("ribbon.sync.merged",
						        Integer.valueOf(merged.blobsDownloaded), Integer.valueOf(merged.keptLocal)));
						return;
					}
					final boolean gitChanges = GitLibraryPublisher.hasLocalChanges(root);
					if (delta.changed <= 0 && !gitChanges && !needsCheckpoint(client)) {
						if (mode == JOB_COMMIT) {
							TwigmarkSyncActivity.finish(TextUtils.getText("ribbon.sync.nothing"));
						}
						else {
							TwigmarkSyncActivity.finish(TextUtils.format("ribbon.sync.merged",
							        Integer.valueOf(merged.blobsDownloaded), Integer.valueOf(merged.keptLocal)));
						}
						return;
					}
					final boolean useGitDraft = gitChanges && GitTabPanel.hasCommitDraft();
					TwigmarkSyncActivity.progress(useGitDraft ? "正在写网站说明，Git 使用已填写的标题和详情…"
					        : "正在分别写网站和 Git 的说明…");
					final java.util.List gitLines = gitChanges && !useGitDraft ? GitLibraryPublisher.changeLines(root)
					        : java.util.Collections.emptyList();
					final String[] notes = SyncCommitNote.writeSeparate(root, delta.changes, gitLines);
					final String gitMessage = useGitDraft ? GitTabPanel.draftCommitMessage() : notes[1];
					TwigmarkAuthClient.SyncResult pushed = null;
					if (delta.changed > 0 || needsCheckpoint(client)) {
						pushed = publishChanged(client, root, progress, true);
						if (needsCheckpoint(client)) {
							pushed = client.checkpoint(notes[0]);
						}
						liveDelta = new TwigmarkAuthClient().dropUnchangedMaps(root, TwigmarkSyncSnapshot.compare(root));
						delta = versionDelta(root, liveDelta);
						serverCommitId = pushed.commitId == null ? "" : pushed.commitId;
						readServerVersion(client);
					}
					TwigmarkSyncActivity.progress("正在提交 Git…");
					final String gitStatus = GitLibraryPublisher.commitAndPush(root, gitMessage);
					if (useGitDraft && gitStatus != null && gitStatus.indexOf("已提交") >= 0) {
						GitTabPanel.clearCommitDraft();
					}
					final StringBuilder done = new StringBuilder();
					if (pushed != null) {
						done.append(TextUtils.format("ribbon.sync.done", Integer.valueOf(pushed.blobsUploaded),
						        Integer.valueOf(merged.blobsDownloaded)));
					}
					else {
						done.append(TextUtils.format("ribbon.sync.merged", Integer.valueOf(merged.blobsDownloaded),
						        Integer.valueOf(merged.keptLocal)));
					}
					final String syncTitle = SyncCommitNote.titleOf(notes[0]);
					final String gitTitle = SyncCommitNote.titleOf(gitMessage);
					if (pushed != null && syncTitle.length() > 0) {
						done.append("。网站：").append(syncTitle);
					}
					if (gitTitle.length() > 0 && gitChanges) {
						done.append("。Git：").append(gitTitle);
					}
					if (gitStatus.length() > 0) {
						done.append("。").append(gitStatus);
					}
					TwigmarkSyncActivity.finish(done.toString());
				}
				catch (Exception ex) {
					final String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
					compareError = message;
					TwigmarkSyncActivity.finish(TextUtils.format("ribbon.sync.failed", message));
					if (mode != JOB_AUTO) {
						SwingUtilities.invokeLater(new Runnable() {
							public void run() {
								JOptionPane.showMessageDialog(syncButton,
								        TextUtils.format("ribbon.sync.failed", message),
								        TextUtils.getText("ribbon.sync.band"), JOptionPane.WARNING_MESSAGE);
							}
						});
					}
					else {
						LogUtils.warn("Twigmark auto merge failed: " + message);
					}
				}
				finally {
					if (mode == JOB_AUTO) {
						autoQueued.set(false);
					}
					SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							setButtonsEnabled(true);
							refreshLabel();
							final java.awt.Frame owner = (java.awt.Frame) SwingUtilities.getAncestorOfClass(
							        java.awt.Frame.class, syncButton);
							MindMapMergeDialog.showPending(owner);
						}
					});
				}
			}
		}, mode == JOB_AUTO ? "twigmark-auto-merge" : "twigmark-ribbon-sync").start();
	}

	private static TwigmarkAuthClient.SyncResult publishChanged(final TwigmarkAuthClient client, final File root,
	        final TwigmarkAuthClient.SyncProgress progress, final boolean includeKept) throws Exception {
		try {
			return client.publishLive(root, includeKept, progress);
		}
		catch (Exception ex) {
			final String message = ex.getMessage() == null ? "" : ex.getMessage();
			if (message.indexOf("还不支持即时同步") < 0) {
				throw ex;
			}
			return client.pushCommit(root, "sync", progress);
		}
	}

	private static TwigmarkSyncSnapshot.Delta versionDelta(final File root, final TwigmarkSyncSnapshot.Delta fallback) {
		if (!TwigmarkAuthClient.isSignedIn()) {
			return fallback;
		}
		try {
			return new TwigmarkAuthClient().compareToLastVersion(root);
		}
		catch (Exception ex) {
			LogUtils.warn("Could not compare with the last version: " + ex.getMessage());
			return fallback;
		}
	}

	private static boolean needsCheckpoint(final TwigmarkAuthClient client) {
		try {
			final TwigmarkAuthClient.HeadState head = client.fetchHead();
			return head.live && head.revision != head.checkpointRevision;
		}
		catch (Exception ex) {
			return false;
		}
	}

	private void startCompare() {
		if (!TwigmarkAuthClient.isSignedIn()) {
			JOptionPane.showMessageDialog(compareButton, TextUtils.getText("ribbon.sync.need_login"),
			        TextUtils.getText("ribbon.sync.band"), JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		if (TwigmarkSyncActivity.isRunning()) {
			return;
		}
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		showStatus(TextUtils.getText("ribbon.sync.compare.running"));
		setButtonsEnabled(false);
		new Thread(new Runnable() {
			public void run() {
				try {
					liveDelta = TwigmarkSyncSnapshot.compare(root);
					if (TwigmarkAuthClient.isSignedIn()) {
						liveDelta = new TwigmarkAuthClient().dropUnchangedMaps(root, liveDelta);
					}
					delta = versionDelta(root, liveDelta);
					compareError = null;
				}
				catch (Exception ex) {
					compareError = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
				}
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						setButtonsEnabled(true);
						refreshLabel();
						if (compareError != null) {
							return;
						}
						if (delta.changes.isEmpty()) {
							showStatus(TextUtils.getText("ribbon.sync.compare.same"));
							return;
						}
						filesPopup.present();
						scheduleNodeStats();
					}
				});
			}
		}, "twigmark-workspace-compare").start();
	}

	private void scheduleScan() {
		if (TwigmarkSyncActivity.isRunning() || !scanning.compareAndSet(false, true)) {
			return;
		}
		showStatus(TextUtils.getText("ribbon.sync.comparing"));
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		new Thread(new Runnable() {
			public void run() {
				boolean auto = false;
				try {
					liveDelta = TwigmarkSyncSnapshot.compare(root);
					if (TwigmarkAuthClient.isSignedIn()) {
						liveDelta = new TwigmarkAuthClient().dropUnchangedMaps(root, liveDelta);
					}
					delta = versionDelta(root, liveDelta);
					compareError = null;
					serverKnown = false;
					serverCommitId = "";
					if (TwigmarkAuthClient.isSignedIn()) {
						try {
							final TwigmarkAuthClient client = new TwigmarkAuthClient();
							final TwigmarkAuthClient.HeadState head = client.fetchHead();
							serverCommitId = head.id;
							rememberVersion(client, head.commitCount);
							serverKnown = true;
							final String localCommit = TwigmarkSyncSnapshot.lastCommitId();
							final boolean behind = head.live
							        ? head.revision != TwigmarkSyncSnapshot.lastRevision()
							        : serverCommitId.length() > 0 && !serverCommitId.equals(localCommit);
							try {
								unsyncedPaths = client.unsyncedPaths(root);
								unsyncedCount = unsyncedPaths.size();
							}
							catch (Exception syncEx) {
								unsyncedCount = -1;
							}
							auto = (behind || liveDelta.changed > 0 || unsyncedCount > 0)
							        && !TwigmarkSyncActivity.isRunning();
						}
						catch (Exception ex) {
							compareError = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
						}
					}
				}
				finally {
					scanning.set(false);
					final boolean startAuto = auto;
					SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							refreshLabel();
							if (startAuto && autoQueued.compareAndSet(false, true)) {
								startJob(JOB_AUTO);
							}
						}
					});
				}
			}
		}, "twigmark-sync-scan").start();
	}

	private void refreshLabel() {
		if (syncBand == null) {
			return;
		}
		filesPopup.setDelta(delta);
		filesPopup.setUnsynced(unsyncedPaths);
		syncBand.setToolTipText(delta.changes.isEmpty() ? delta.hoverHtml() : null);
		showServerVersion();
		scheduleStats();
		if (TwigmarkSyncActivity.isRunning()) {
			final String runningText = TwigmarkSyncActivity.currentText();
			showStatus(runningText.length() == 0 ? TextUtils.getText("ribbon.sync.band") : runningText);
			setButtonsEnabled(false);
			return;
		}
		setButtonsEnabled(true);
		if (!TwigmarkAuthClient.isSignedIn()) {
			showStatus(TextUtils.getText("ribbon.sync.need_login"));
			return;
		}
		if (!serverKnown && compareError != null) {
			showStatus(TextUtils.format("ribbon.sync.compare_failed", compareError));
			return;
		}
		final boolean serverAhead = serverKnown && serverCommitId.length() > 0
		        && !serverCommitId.equals(TwigmarkSyncSnapshot.lastCommitId());
		if (!serverKnown && !delta.hasBaseline) {
			showStatus(TextUtils.getText("ribbon.sync.unknown"));
			return;
		}
		final int[] pending = pendingCounts(visibleDelta());
		final boolean localPending = pending[0] + pending[1] > 0;
		if (serverAhead && localPending) {
			showStatus(pendingStatus(true, pending[0], pending[1]));
		}
		else if (serverAhead) {
			showStatus(TextUtils.getText("ribbon.sync.server_ahead"));
		}
		else if (unsyncedCount > 0) {
			showStatus(unsyncedCount + " 个文件还没同步到服务器");
		}
		else if (localPending) {
			showStatus("已同步到服务器，" + pendingStatus(false, pending[0], pending[1]));
		}
		else if (serverKnown) {
			showStatus(TextUtils.getText("ribbon.sync.in_sync"));
		}
		else if (!delta.hasBaseline) {
			showStatus(TextUtils.getText("ribbon.sync.unknown"));
		}
		else {
			showStatus(TextUtils.getText("ribbon.sync.clean"));
		}
	}

	private JPanel buildStatsPanel() {
		final Color grid = new Color(0xCB, 0xD5, 0xE1);
		final JPanel stats = new JPanel(new GridLayout(5, 4, 1, 1)) {
			private static final long serialVersionUID = 1L;

			protected void paintComponent(final Graphics g) {
				g.setColor(grid);
				g.fillRect(0, 0, getWidth(), getHeight());
			}
		};
		stats.setOpaque(false);
		stats.setBorder(BorderFactory.createLineBorder(grid));
		versionCell = statCell("…", true, false);
		versionCell.setHorizontalAlignment(JLabel.CENTER);
		versionCell.setFont(versionCell.getFont().deriveFont(10f));
		versionCell.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
		versionCell.setToolTipText("正在读取服务器上的提交次数");
		versionCell.addMouseListener(new java.awt.event.MouseAdapter() {
			public void mouseClicked(final java.awt.event.MouseEvent e) {
				SyncHistoryDialog.open(versionCell, serverVersionCount);
			}
		});
		stats.add(versionCell);
		stats.add(statCell("新增", true, true));
		stats.add(statCell("删除", true, true));
		stats.add(statCell("修改", true, true));
		final String[] names = { "文件", "配置", "导图", "节点" };
		statValues = new JLabel[4][3];
		for (int row = 0; row < 4; row++) {
			stats.add(statCell(names[row], false, false));
			for (int col = 0; col < 3; col++) {
				statValues[row][col] = statCell("0", false, true);
				stats.add(statValues[row][col]);
			}
		}
		stats.setPreferredSize(new Dimension(220, 220));
		stats.setMinimumSize(new Dimension(220, 90));
		return stats;
	}

	private void readServerVersion(final TwigmarkAuthClient client) {
		try {
			rememberVersion(client, client.fetchHead().commitCount);
		}
		catch (Exception ignored) {
		}
	}

	private void rememberVersion(final TwigmarkAuthClient client, final int commitCount) {
		if (commitCount >= 0) {
			serverVersionCount = commitCount;
			return;
		}
		try {
			serverVersionCount = client.fetchHistory(100).size();
		}
		catch (Exception ignored) {
		}
	}

	private void showServerVersion() {
		if (versionCell == null) {
			return;
		}
		if (serverVersionCount < 0) {
			versionCell.setText("…");
			versionCell.setToolTipText("正在读取服务器上的提交次数");
			return;
		}
		versionCell.setText("v" + serverVersionCount);
		versionCell.setToolTipText("服务器提交次数，点这里看历史");
	}

	private static JLabel statCell(final String text, final boolean header, final boolean alignRight) {
		final JLabel label = new JLabel(text);
		label.setFont(label.getFont().deriveFont(header ? 11f : 12f));
		label.setForeground(header ? new Color(0x64, 0x74, 0x8B) : new Color(0x1E, 0x29, 0x3B));
		label.setHorizontalAlignment(alignRight ? JLabel.RIGHT : JLabel.LEFT);
		label.setOpaque(true);
		label.setBackground(header ? new Color(0xF4, 0xF7, 0xFB) : Color.WHITE);
		label.setBorder(BorderFactory.createEmptyBorder(0, 6, 0, 6));
		return label;
	}

	private void applyStats(final int[] files, final int[] nodes) {
		if (statValues == null) {
			return;
		}
		for (int col = 0; col < 3; col++) {
			statValues[0][col].setText(String.valueOf(countAt(files, col)));
			statValues[1][col].setText(String.valueOf(countAt(files, col + 6)));
			statValues[2][col].setText(String.valueOf(countAt(files, col + 3)));
		}
		if (nodes == null) {
			setNodeCells("…", "…", "…");
		}
		else if (nodes[0] == -3) {
			setNodeCells("–", "–", "–");
		}
		else if (nodes[0] < 0) {
			setNodeCells("–", "–", "–");
		}
		else {
			setNodeCells(String.valueOf(nodes[0]), String.valueOf(nodes[1]), String.valueOf(nodes[2]));
		}
	}

	private static int countAt(final int[] files, final int index) {
		return files != null && index >= 0 && index < files.length ? files[index] : 0;
	}

	private void setNodeCells(final String added, final String deleted, final String modified) {
		statValues[3][0].setText(added);
		statValues[3][1].setText(deleted);
		statValues[3][2].setText(modified);
	}

	private void scheduleStats() {
		if (statValues == null) {
			return;
		}
		final String key = delta.changed + ":" + delta.lines.size() + ":"
		        + (delta.changes.isEmpty() ? "" : String.valueOf(delta.changes.get(0))) + ":"
		        + (delta.changes.isEmpty() ? "" : String.valueOf(delta.changes.get(delta.changes.size() - 1)));
		if (key.equals(statsKey)) {
			return;
		}
		statsKey = key;
		statsGeneration++;
		nodeCountByPath = null;
		final TwigmarkSyncSnapshot.Delta snapshot = delta;
		final int[] files = fileCounts(snapshot);
		if (snapshot.changes.isEmpty()) {
			applyStats(files, new int[] { 0, 0, 0 });
			filesPopup.setNodeCounts(new HashMap());
			return;
		}
		applyStats(files, new int[] { -3, 0, 0 });
		filesPopup.setNodeCounts(null);
		scheduleNodeStats();
	}

	private void scheduleNodeStats() {
		if (statValues == null || delta.changes.isEmpty()) {
			return;
		}
		final int generation = ++statsGeneration;
		final TwigmarkSyncSnapshot.Delta snapshot = delta;
		final int[] files = fileCounts(snapshot);
		applyStats(files, null);
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		new Thread(new Runnable() {
			public void run() {
				final NodeStats stats = nodeCounts(root, snapshot);
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						if (generation == statsGeneration) {
							nodeCountByPath = stats.byPath;
							filesPopup.setNodeCounts(stats.byPath);
							applyStats(fileCounts(visibleDelta()), stats.total);
							if (!TwigmarkSyncActivity.isRunning()) {
								refreshLabel();
							}
						}
					}
				});
			}
		}, "twigmark-diff-stats").start();
	}

	/** Maps whose nodes match the last version stay out of the pending count. */
	private TwigmarkSyncSnapshot.Delta visibleDelta() {
		if (nodeCountByPath == null || delta == null || delta.changes.isEmpty()) {
			return delta;
		}
		final java.util.List kept = new java.util.ArrayList();
		final java.util.List lines = new java.util.ArrayList();
		for (int i = 0; i < delta.changes.size(); i++) {
			final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) delta.changes.get(i);
			if (unchangedNodeMap(change)) {
				continue;
			}
			kept.add(change);
			lines.add(change.label());
		}
		return new TwigmarkSyncSnapshot.Delta(delta.hasBaseline, kept.size(), lines, kept);
	}

	private boolean unchangedNodeMap(final TwigmarkSyncSnapshot.Change change) {
		if (nodeCountByPath == null || change == null || change.directory || !"修改".equals(change.kind)) {
			return false;
		}
		if (change.path == null || !change.path.toLowerCase().endsWith(".mm")) {
			return false;
		}
		final int[] count = (int[]) nodeCountByPath.get(change.path);
		if (count == null || count.length < 3 || count[0] != 0 || count[1] != 0 || count[2] != 0) {
			return false;
		}
		return count.length < 4 || count[3] == 0;
	}

	private static boolean encryptedMap(final File file) {
		if (file == null || !file.isFile()) {
			return false;
		}
		java.io.FileInputStream in = null;
		try {
			in = new java.io.FileInputStream(file);
			final byte[] buf = new byte[8192];
			final String needle = "ENCRYPTED_CONTENT";
			String tail = "";
			int n;
			while ((n = in.read(buf)) >= 0) {
				final String chunk = tail + new String(buf, 0, n, "ISO-8859-1");
				if (chunk.indexOf(needle) >= 0) {
					return true;
				}
				tail = chunk.length() > needle.length() ? chunk.substring(chunk.length() - needle.length()) : chunk;
			}
			return false;
		}
		catch (Exception ex) {
			return false;
		}
		finally {
			if (in != null) {
				try {
					in.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	private static String pendingStatus(final boolean serverAhead, final int maps, final int files) {
		if (maps > 0 && files > 0) {
			return TextUtils.format(serverAhead ? "ribbon.sync.server_and_local" : "ribbon.sync.local_only",
			        Integer.valueOf(maps), Integer.valueOf(files));
		}
		if (maps > 0) {
			return TextUtils.format(serverAhead ? "ribbon.sync.server_maps" : "ribbon.sync.local_maps",
			        Integer.valueOf(maps));
		}
		return TextUtils.format(serverAhead ? "ribbon.sync.server_files" : "ribbon.sync.local_files",
		        Integer.valueOf(files));
	}

	/** Mind maps, then other files. Config changes are left out. */
	private static int[] pendingCounts(final TwigmarkSyncSnapshot.Delta snapshot) {
		final int[] files = fileCounts(snapshot);
		return new int[] { files[3] + files[4] + files[5], files[0] + files[1] + files[2] };
	}

	private static int[] fileCounts(final TwigmarkSyncSnapshot.Delta snapshot) {
		int added = 0;
		int deleted = 0;
		int modified = 0;
		int mapsAdded = 0;
		int mapsDeleted = 0;
		int mapsModified = 0;
		int configAdded = 0;
		int configDeleted = 0;
		int configModified = 0;
		for (int i = 0; i < snapshot.changes.size(); i++) {
			final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) snapshot.changes.get(i);
			final boolean config = UncommittedFilesPopup.isConfigPath(change.path);
			final boolean mindMap = !config && !change.directory && change.path.toLowerCase().endsWith(".mm");
			if ("新增".equals(change.kind)) {
				if (config) {
					configAdded++;
				}
				else if (mindMap) {
					mapsAdded++;
				}
				else {
					added++;
				}
			}
			else if ("删除".equals(change.kind)) {
				if (config) {
					configDeleted++;
				}
				else if (mindMap) {
					mapsDeleted++;
				}
				else {
					deleted++;
				}
			}
			else if (config) {
				configModified++;
			}
			else if (mindMap) {
				mapsModified++;
			}
			else {
				modified++;
			}
		}
		return new int[] { added, deleted, modified, mapsAdded, mapsDeleted, mapsModified,
		        configAdded, configDeleted, configModified };
	}

	private static NodeStats nodeCounts(final File root, final TwigmarkSyncSnapshot.Delta snapshot) {
		final Map byPath = new HashMap();
		int added = 0;
		int deleted = 0;
		int modified = 0;
		if (!TwigmarkAuthClient.isSignedIn()) {
			return new NodeStats(new int[] { -2, 0, 0 }, byPath);
		}
		try {
			final TwigmarkAuthClient client = new TwigmarkAuthClient();
			for (int i = 0; i < snapshot.changes.size(); i++) {
				final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) snapshot.changes.get(i);
				if (change.directory || !change.path.toLowerCase().endsWith(".mm")) {
					continue;
				}
				final File local = root == null ? null : new File(root, change.path.replace('/', File.separatorChar));
				final String basePath = change.fromPath.length() > 0 ? change.fromPath : change.path;
				final File server = "新增".equals(change.kind) ? null : baseCopy(client, basePath);
				final File right = local != null && local.isFile() ? local : null;
				int[] count = MindMapCompareDialog.countNodeChanges(server, right);
				if (count[0] < 0) {
					continue;
				}
				if (count[0] == 0 && count[1] == 0 && count[2] == 0
				        && (encryptedMap(server) || encryptedMap(right))) {
					count = new int[] { 0, 0, 0, 1 };
				}
				byPath.put(change.path, count);
				added += count[0];
				deleted += count[1];
				modified += count[2];
			}
		}
		catch (Exception ex) {
			LogUtils.warn("Could not count node changes: " + ex.getMessage());
			return new NodeStats(new int[] { -1, -1, -1 }, byPath);
		}
		return new NodeStats(new int[] { added, deleted, modified }, byPath);
	}

	private static File baseCopy(final TwigmarkAuthClient client, final String path) throws Exception {
		String hash = TwigmarkSyncSnapshot.versionHash(TwigmarkSyncSnapshot.lastCommitId(), path);
		if (hash == null || hash.length() == 0) {
			hash = TwigmarkSyncSnapshot.baseHash(TwigmarkSyncSnapshot.lastCommitId(), path);
		}
		if (hash == null || hash.length() == 0) {
			return client.materializeCommitted(path);
		}
		final File tmp = File.createTempFile("twigmark-base-", ".mm");
		tmp.deleteOnExit();
		client.saveBlob(hash, tmp);
		return tmp;
	}

	private static final class NodeStats {
		final int[] total;
		final Map byPath;

		NodeStats(final int[] total, final Map byPath) {
			this.total = total;
			this.byPath = byPath;
		}
	}

	private void showStatus(final String text) {
		if (syncBand != null && text != null) {
			syncBand.setTitle(text);
		}
	}

	private void setButtonsEnabled(final boolean enabled) {
		if (syncButton != null) {
			syncButton.setEnabled(enabled);
		}
		if (compareButton != null) {
			compareButton.setEnabled(enabled);
		}
		if (commitButton != null) {
			commitButton.setEnabled(enabled);
		}
		if (pullButton != null) {
			pullButton.setEnabled(enabled);
		}
	}

	private static String progressText(final String stage, final int done, final int total, final String detail) {
		final String name = detail == null ? "" : detail;
		if ("scan".equals(stage)) {
			return TextUtils.format("ProductSettingsAction.account.sync_progress_scan", Integer.valueOf(done),
			        Integer.valueOf(total), name);
		}
		if ("upload".equals(stage)) {
			return TextUtils.format("ProductSettingsAction.account.sync_progress_upload", Integer.valueOf(done),
			        Integer.valueOf(total), name);
		}
		if ("commit".equals(stage)) {
			return TextUtils.getText("ProductSettingsAction.account.sync_progress_commit");
		}
		if ("check".equals(stage)) {
			return TextUtils.format("ProductSettingsAction.account.sync_progress_check", Integer.valueOf(done),
			        Integer.valueOf(total), name);
		}
		if ("download".equals(stage)) {
			return TextUtils.format("ProductSettingsAction.account.sync_progress_download", Integer.valueOf(done),
			        Integer.valueOf(total), name);
		}
		return TextUtils.getText("ProductSettingsAction.account.sync_progress_pull");
	}
}
