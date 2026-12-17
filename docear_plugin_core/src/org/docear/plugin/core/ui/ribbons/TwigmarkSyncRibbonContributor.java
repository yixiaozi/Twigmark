package org.docear.plugin.core.ui.ribbons;

import java.awt.Component;
import java.awt.Font;
import java.io.File;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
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
import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.core.util.TextUtils;
import org.pushingpixels.flamingo.api.ribbon.JRibbonBand;
import org.pushingpixels.flamingo.api.ribbon.JRibbonComponent;

/**
 * Right-hand band on the tools tab: how many files differ from the last sync,
 * and one button that pushes then pulls.
 */
public class TwigmarkSyncRibbonContributor implements IRibbonContributorFactory {
	private final AtomicBoolean scanning = new AtomicBoolean(false);
	private volatile TwigmarkSyncSnapshot.Delta delta = new TwigmarkSyncSnapshot.Delta(false, 0);
	private JLabel statusLabel;
	private JButton syncButton;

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
				final JRibbonBand band = new JRibbonBand(
				        TextUtils.removeTranslateComment(TextUtils.getText("ribbon.sync.band")), null);
				final JPanel panel = new JPanel();
				panel.setOpaque(false);
				panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
				panel.setBorder(BorderFactory.createEmptyBorder(2, 6, 2, 8));
				statusLabel = new JLabel(TextUtils.getText("ribbon.sync.unknown"));
				statusLabel.setFont(statusLabel.getFont().deriveFont(Font.PLAIN, 12f));
				statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
				syncButton = new JButton(TextUtils.getText("ribbon.sync.action"));
				syncButton.setAlignmentX(Component.LEFT_ALIGNMENT);
				syncButton.setFocusable(false);
				syncButton.addActionListener(new java.awt.event.ActionListener() {
					public void actionPerformed(final java.awt.event.ActionEvent e) {
						startSync();
					}
				});
				panel.add(statusLabel);
				panel.add(Box.createVerticalStrut(6));
				panel.add(syncButton);
				band.addRibbonComponent(new JRibbonComponent(panel));
				parent.addChild(band, new ChildProperties(parseOrderSettings("last")));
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

			public void addChild(final Object child, final ChildProperties properties) {
			}
		};
	}

	private void startSync() {
		if (!TwigmarkAuthClient.isSignedIn()) {
			JOptionPane.showMessageDialog(syncButton, TextUtils.getText("ribbon.sync.need_login"),
			        TextUtils.getText("ribbon.sync.band"), JOptionPane.INFORMATION_MESSAGE);
			return;
		}
		if (TwigmarkSyncActivity.isRunning()) {
			return;
		}
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		TwigmarkSyncActivity.installStatusBar();
		TwigmarkSyncActivity.begin(TextUtils.getText("ProductSettingsAction.account.sync_progress_pull"));
		syncButton.setEnabled(false);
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
					final TwigmarkAuthClient.SyncResult pushed = client.pushCommit(root, "desktop sync", progress);
					final TwigmarkAuthClient.SyncResult pulled = client.pullCommit(root, progress);
					TwigmarkSyncSnapshot.remember(root);
					delta = TwigmarkSyncSnapshot.compare(root);
					TwigmarkSyncActivity.finish(TextUtils.format("ribbon.sync.done",
					        Integer.valueOf(pushed.blobsUploaded), Integer.valueOf(pulled.blobsDownloaded)));
				}
				catch (Exception ex) {
					final String message = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
					TwigmarkSyncActivity.finish(TextUtils.format("ribbon.sync.failed", message));
					SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							JOptionPane.showMessageDialog(syncButton,
							        TextUtils.format("ribbon.sync.failed", message),
							        TextUtils.getText("ribbon.sync.band"), JOptionPane.WARNING_MESSAGE);
						}
					});
				}
				finally {
					SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							if (syncButton != null) {
								syncButton.setEnabled(true);
							}
							refreshLabel();
						}
					});
				}
			}
		}, "twigmark-ribbon-sync").start();
	}

	private void scheduleScan() {
		if (TwigmarkSyncActivity.isRunning() || !scanning.compareAndSet(false, true)) {
			return;
		}
		final File root = MindMapDataRootResolver.getWorkingDirectory();
		new Thread(new Runnable() {
			public void run() {
				try {
					delta = TwigmarkSyncSnapshot.compare(root);
				}
				finally {
					scanning.set(false);
					SwingUtilities.invokeLater(new Runnable() {
						public void run() {
							refreshLabel();
						}
					});
				}
			}
		}, "twigmark-sync-scan").start();
	}

	private void refreshLabel() {
		if (statusLabel == null) {
			return;
		}
		if (TwigmarkSyncActivity.isRunning()) {
			statusLabel.setText(TwigmarkSyncActivity.currentText());
			if (syncButton != null) {
				syncButton.setEnabled(false);
			}
			return;
		}
		if (syncButton != null) {
			syncButton.setEnabled(true);
		}
		if (!delta.hasBaseline) {
			statusLabel.setText(TextUtils.getText("ribbon.sync.unknown"));
		}
		else if (delta.changed <= 0) {
			statusLabel.setText(TextUtils.getText("ribbon.sync.clean"));
		}
		else {
			statusLabel.setText(TextUtils.format("ribbon.sync.changed", Integer.valueOf(delta.changed)));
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
		if ("download".equals(stage)) {
			return TextUtils.format("ProductSettingsAction.account.sync_progress_download", Integer.valueOf(done),
			        Integer.valueOf(total), name);
		}
		return TextUtils.getText("ProductSettingsAction.account.sync_progress_pull");
	}
}
