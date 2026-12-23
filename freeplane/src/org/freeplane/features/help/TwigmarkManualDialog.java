package org.freeplane.features.help;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Frame;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JDialog;
import javax.swing.JEditorPane;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.ListSelectionModel;
import javax.swing.WindowConstants;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;

/**
 * Chaptered handbook. The left list is the table of contents; the right page is one chapter.
 */
public final class TwigmarkManualDialog extends JDialog {
	private static final long serialVersionUID = 1L;
	private static final String[] TITLES = new String[] {
	        "怎么读",
	        "三个同步按钮",
	        "会同步的文件",
	        "留在本机的文件",
	        "未提交是什么",
	        "对比思维导图"
	};
	private static final String[] PAGES = new String[] { pageHow(), pageButtons(), pageSynced(), pageLocal(),
	        pagePending(), pageCompare() };

	private TwigmarkManualDialog(final Frame owner) {
		super(owner, "软件说明书", false);
		setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
		final DefaultListModel model = new DefaultListModel();
		for (int i = 0; i < TITLES.length; i++) {
			model.addElement((i + 1) + "  " + TITLES[i]);
		}
		final JList chapters = new JList(model);
		chapters.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
		chapters.setFont(new Font("Microsoft YaHei", Font.PLAIN, 14));
		chapters.setBackground(new Color(243, 239, 230));
		chapters.setFixedCellHeight(36);
		final JScrollPane toc = new JScrollPane(chapters);
		toc.setPreferredSize(new Dimension(220, 560));
		toc.setBorder(BorderFactory.createEmptyBorder());

		final JEditorPane page = new JEditorPane();
		page.setContentType("text/html");
		page.setEditable(false);
		page.setBackground(new Color(255, 254, 249));
		final JScrollPane reading = new JScrollPane(page);
		reading.setBorder(BorderFactory.createEmptyBorder());

		chapters.addListSelectionListener(new ListSelectionListener() {
			public void valueChanged(final ListSelectionEvent e) {
				if (e.getValueIsAdjusting()) {
					return;
				}
				final int index = chapters.getSelectedIndex();
				if (index < 0 || index >= PAGES.length) {
					return;
				}
				page.setText(PAGES[index]);
				page.setCaretPosition(0);
			}
		});
		chapters.setSelectedIndex(0);

		final JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, toc, reading);
		split.setDividerLocation(220);
		split.setBorder(BorderFactory.createEmptyBorder());
		getContentPane().add(split, BorderLayout.CENTER);
		setSize(980, 680);
		setLocationRelativeTo(owner);
	}

	public static void showDialog(final Frame owner) {
		final TwigmarkManualDialog dialog = new TwigmarkManualDialog(owner);
		dialog.setVisible(true);
	}

	private static String page(final String title, final String body) {
		return "<html><body style='font-family:Palatino Linotype,SimSun,serif;color:#2c2825;"
		        + "background:#fffef9;padding:28px 36px;line-height:1.75;font-size:15px'>"
		        + "<div style='color:#1f6f5b;font-size:12px;letter-spacing:2px'>TWIGMARK</div>"
		        + "<h1 style='font-weight:normal;font-size:28px;margin:8px 0 18px'>" + title + "</h1>" + body
		        + "</body></html>";
	}

	private static String pageHow() {
		return page("怎么读", "<p>左边是目录，点一章，右边就是这一章。可以边用软件边开着，它不会挡住你保存导图。</p>"
		        + "<p>说明书写的是现在这版软件实际在做的事：哪些文件会进服务器，三个按钮各自做什么，以及怎么对比两份思维导图。</p>");
	}

	private static String pageButtons() {
		return page("三个同步按钮", "<p>它们在「工具与帮助」最右侧。底下那一行字是状态，例如「已与服务器一致」或「1 个导图未提交」。配置文件的修改不计入这一行。</p>"
		        + "<p>保存导图后，改过的文件会自动同步到服务器。其他电脑按当前内容编号取最新文件，不用等你点提交。版本号只在暂停编辑、关闭软件，或你点「提交」时增加。</p>"
		        + "<p><b>同步</b>（双向箭头）先合并服务器上的新内容，再把本地改动同步上去，并记一个版本。</p>"
		        + "<p><b>提交</b>（向上箭头）把已经同步的当前内容记成一个版本。没有新改动就不会增加版本。</p>"
		        + "<p><b>拉取</b>（向下箭头）只取服务器当前内容，不上传。</p>"
		        + "<p>两边都改过的导图按节点合并。只有一边改过的节点直接采用那一边。同一个节点两边改得不一样时，会列出本地和服务器的文字，你可以选本地、服务器，或两段都留。写入前会备份当前文件。不是导图的文件，两边都改过时仍留在本地。</p>"
		        + "<p>登录之后，如果服务器的当前内容编号变了，软件会自己合并下来。本地保存后的改动也会自己同步上去。</p>"
		        + "<p>同步历史里可以选一个文件，先和现在的文件对比，再只恢复这一份。恢复前会把当前文件备份到 <code>.data/restore-backups</code>。其他文件不动。</p>"
		        + "<p>拉下来的标签颜色、分组和收藏会马上用到当前窗口，不用重启。</p>"
		        + "<p>窗口最底下右侧显示这个软件当前占用的 CPU 和内存，以及上次自动向服务器读取数据距现在多久。打开或关闭状态栏会马上记下来，下次启动保持原样。</p>");
	}

	private static String pageSynced() {
		return page("会同步的文件", "<p>资料库目录里的导图和普通文件会同步。下面这些配置也会跟着走：</p><ul>"
		        + "<li><code>.data/tag-colors.properties</code>　标签颜色</li>"
		        + "<li><code>.data/tag-groups.properties</code>　标签分组</li>"
		        + "<li><code>.data/favorite-tag-groups.properties</code>　收藏分组</li>"
		        + "<li><code>.data/map-tab-groups.properties</code>　导图页分组、每张导图属于哪一类、当前选中的分类、导图固定，以及「固定」开关。路径相对资料库</li>"
		        + "<li><code>.data/session-open-maps-本机.properties</code>　上次打开的导图，下次启动会全部打开</li>"
		        + "<li><code>.data/&lt;项目&gt;/favorites.settings</code>　收藏列表</li>"
		        + "<li><code>.data/workspace-item-colors.properties</code>　工作区文件颜色</li>"
		        + "<li><code>.data/ribbons/accelerator-windows.properties</code>　快捷键</li>"
		        + "<li><code>.data/templates/standard.mm</code>　默认模板</li>"
		        + "<li><code>.data/auto.mmfilter</code>　过滤条件</li>"
		        + "<li><code>.data/scanner.xml</code>　<code>.data/formats.xml</code>　导入时识别数字和日期的规则</li>"
		        + "<li><code>.data/sync/ui-state.properties</code>　左右标签的顺序、隐藏、当前选中的标签，以及当前选中的分组</li>"
		        + "<li><code>.data/sync/workspace-expanded.properties</code>　左侧展开的文件夹，路径相对资料库</li>"
		        + "<li><code>.data/sync/todoist-sync-map.properties</code>　<code>.data/sync/todoist.local.properties</code>　Todoist 对应关系和令牌</li>"
		        + "<li><code>.data/sync/twigmark-account.properties</code>　登录</li>"
		        + "<li><code>.data/sync/timeline-sync.properties</code>　时间轴账号。电脑名仍用这台机器自己的名字</li>"
		        + "<li><code>.data/sync/encryption.properties</code>　节点加密口令。到另一台电脑后会按那台机器重新加密保存</li></ul>"
		        + "<p>带绝对路径的内容先改成相对资料库的路径。这边还没有的文件夹或导图会跳过，另一台电脑上的记录还留着，等文件到了再展开或接上。</p>"
		        + "<p>这些文件改过之后会随即时同步上传。第一次使用新规则时，保存一次或点同步即可。</p>"
		        + "<p>不想上传的文件写在设置的「同步」页，保存成 <code>.data/.twigmarkignore</code>。写法和 <code>.gitignore</code> 相同，这份规则本身会同步。命中的文件留在本机，下一次提交后从服务器当前目录里去掉。</p>");
	}

	private static String pageLocal() {
		return page("留在本机的文件", "<p>配置目录如果叫 <code>data</code> 或 <code>_data</code>，整份都留在这台电脑。共用的设置会先写到 <code>.data</code> 再同步。<code>.data</code> 里其余内容不会上传。包括：</p><ul>"
		        + "<li>时间轴的本机操作记录、窗口位置</li>"
		        + "<li>键盘记录、剪贴板、审计库、日志</li>"
		        + "<li>同步自己的账本 <code>twigmark-sync-snapshot.txt</code></li>"
		        + "<li>上次和服务器通讯的时间 <code>twigmark-last-contact.txt</code></li>"
		        + "<li>恢复单份文件前留下的备份 <code>restore-backups</code></li>"
		        + "<li>图标缓存、单实例锁、卸载登记、损坏的设置、本地备份</li>"
		        + "<li>最后点中的节点</li></ul>"
		        + "<p>这些要么是密钥，要么只对这一台电脑有意义。</p>");
	}

	private static String pagePending() {
		return page("未提交是什么", "<p>状态行分开写还没同步上去的导图和其他文件。配置文件改了也不算进这一行。导图只在节点真的变了时才算。同步成功后，这一行会回到已一致；版本号要等检查点才会增加。</p>"
		        + "<p>把鼠标停在这一行字上，会列出路径，并标成新增、修改、删除或更名。目录改名只显示一条，里面的文件不再拆成删除和新增。点其中一行，就和上次同步到服务器的那一版对比。</p>"
		        + "<p>点版本号可以打开同步历史。左边是每次提交，右边是这一次改过的文件。点一个文件，下面直接显示和上一版的差异。</p>"
		        + "<p>导图按节点编号对齐。其他能当文本看的文件按行对比。图片、压缩包这类二进制文件只比较大小。</p>");
	}

	private static String pageCompare() {
		return page("对比思维导图", "<p>帮助里的「对比思维导图」用来看两份 <code>.mm</code> 差在哪。路径框可以粘贴地址，也可以把文件拖进去。浏览会打开系统的选择窗口，地址栏里可以直接输入路径，并先定位到当前这份文件所在的文件夹。</p>"
		        + "<p>按节点编号对齐。文字、备注、链接变了会分开列出；节点换了父节点记为移动；只在一侧出现的记为新增或删除。点一行可以在下面看完整内容，双击或「定位到节点」会打开本机那份导图并选中它。</p>"
		        + "<p>不是导图时用「按文本对比」，按行看增删改。它不改任何文件。</p>");
	}
}
