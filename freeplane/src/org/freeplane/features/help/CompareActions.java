package org.freeplane.features.help;

import java.io.File;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.freeplane.features.attribute.Attribute;
import org.freeplane.features.attribute.NodeAttributeTableModel;
import org.freeplane.features.attribute.mindmapmode.MAttributeController;
import org.freeplane.features.icon.IconController;
import org.freeplane.features.icon.factory.MindIconFactory;
import org.freeplane.features.icon.mindmapmode.MIconController;
import org.freeplane.features.link.LinkController;
import org.freeplane.features.link.mindmapmode.MLinkController;
import org.freeplane.features.map.MapController;
import org.freeplane.features.map.MapModel;
import org.freeplane.features.map.MapWriter;
import org.freeplane.features.map.NodeModel;
import org.freeplane.features.map.mindmapmode.MMapController;
import org.freeplane.features.mapio.MapIO;
import org.freeplane.features.mapio.mindmapmode.MMapIO;
import org.freeplane.features.mode.Controller;
import org.freeplane.features.note.NoteController;
import org.freeplane.features.note.mindmapmode.MNoteController;
import org.freeplane.core.ui.IEditHandler.FirstAction;
import org.freeplane.features.text.TextController;
import org.freeplane.features.text.mindmapmode.MTextController;
import org.freeplane.features.ui.IMapViewManager;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Apply a compare row back onto the local file. */
final class CompareActions {
	private CompareActions() {
	}

	static File currentSide(final File left, final File right) {
		if (right != null && !CompareUi.isTemporary(right)) {
			return right;
		}
		if (left != null && !CompareUi.isTemporary(left)) {
			return left;
		}
		return right != null ? right : left;
	}

	static File baselineSide(final File left, final File right) {
		final File current = currentSide(left, right);
		if (current == left) {
			return right;
		}
		return left;
	}

	static void restoreNode(final File baseline, final File current, final String nodeId) throws Exception {
		final Element source = requireNode(baseline, nodeId);
		final String parentId = parentId(source);
		if (parentId.length() == 0) {
			throw new Exception("根节点不能单独加回来");
		}
		final MapModel map = openMap(current);
		if (map.getNodeForID(nodeId) != null) {
			throw new Exception("当前导图里已经有这个节点");
		}
		final NodeModel parent = map.getNodeForID(parentId);
		if (parent == null) {
			throw new Exception("上一层节点不在当前导图里，先把上一层加回来");
		}
		final String xml = "<map version=\"freeplane 1.1.0\">" + serialize(source) + "</map>";
		final MapController maps = Controller.getCurrentModeController().getMapController();
		final NodeModel created = maps.getMapReader().createNodeTreeFromXml(map, new StringReader(xml), MapWriter.Mode.FILE);
		((MMapController) maps).insertNode(created, parent, insertIndex(parent, source));
		maps.select(created);
		save(map);
	}

	static void deleteNode(final File current, final String nodeId) throws Exception {
		final MapModel map = openMap(current);
		final NodeModel node = map.getNodeForID(nodeId);
		if (node == null) {
			throw new Exception("当前导图里没有这个节点");
		}
		if (node.isRoot()) {
			throw new Exception("根节点不能删除");
		}
		final MMapController maps = (MMapController) Controller.getCurrentModeController().getMapController();
		maps.deleteNode(node);
		save(map);
	}

	static void revertNode(final File baseline, final File current, final String nodeId, final String kind) throws Exception {
		final Element source = requireNode(baseline, nodeId);
		final MapModel map = openMap(current);
		final NodeModel node = map.getNodeForID(nodeId);
		if (node == null) {
			throw new Exception("当前导图里没有这个节点，可以先加回来");
		}
		final MMapController maps = (MMapController) Controller.getCurrentModeController().getMapController();
		if ("文字变化".equals(kind)) {
			((MTextController) TextController.getController()).setNodeText(node, attribute(source, "TEXT"));
		}
		else if ("备注变化".equals(kind)) {
			final String note = noteHtml(source);
			((MNoteController) NoteController.getController()).setNoteText(node, note.length() == 0 ? null : note);
		}
		else if ("链接变化".equals(kind)) {
			((MLinkController) LinkController.getController()).setLink(node, attribute(source, "LINK"), LinkController.LINK_ABSOLUTE);
		}
		else if ("折叠变化".equals(kind)) {
			maps.setFolded(node, "true".equals(attribute(source, "FOLDED")));
			map.setSaved(false);
		}
		else if ("图标变化".equals(kind)) {
			final MIconController icons = (MIconController) IconController.getController();
			icons.removeAllIcons(node);
			final List names = iconNames(source);
			for (int i = 0; i < names.size(); i++) {
				final String name = String.valueOf(names.get(i));
				if (name.length() > 0) {
					icons.addIcon(node, MindIconFactory.create(name));
				}
			}
		}
		else if ("属性变化".equals(kind)) {
			final MAttributeController attributes = MAttributeController.getController();
			NodeAttributeTableModel model = NodeAttributeTableModel.getModel(node);
			while (model != null && model.getRowCount() > 0) {
				attributes.removeAttribute(node, 0);
				model = NodeAttributeTableModel.getModel(node);
			}
			Node child = source.getFirstChild();
			while (child != null) {
				if (child instanceof Element && "attribute".equals(child.getNodeName())) {
					final Element attribute = (Element) child;
					attributes.addAttribute(node, new Attribute(attribute.getAttribute("NAME"), attribute.getAttribute("VALUE")));
				}
				child = child.getNextSibling();
			}
		}
		else if ("移动".equals(kind)) {
			final String parentId = parentId(source);
			final NodeModel parent = map.getNodeForID(parentId);
			if (parent == null) {
				throw new Exception("原来的上一层不在当前导图里");
			}
			maps.moveNode(node, parent, insertIndex(parent, source));
		}
		else if ("顺序变化".equals(kind)) {
			final List childIds = childIds(source);
			for (int i = 0; i < childIds.size(); i++) {
				final NodeModel child = map.getNodeForID(String.valueOf(childIds.get(i)));
				if (child != null && child.getParentNode() == node) {
					int at = i;
					final int limit = node.getChildCount() - 1;
					if (at > limit) {
						at = limit;
					}
					if (at < 0) {
						at = 0;
					}
					maps.moveNode(child, node, at);
				}
			}
		}
		else {
			throw new Exception("这一行不能回退");
		}
		maps.select(node);
		save(map);
	}

	static void editNode(final File current, final String nodeId) throws Exception {
		final MapModel map = openMap(current);
		final NodeModel node = map.getNodeForID(nodeId);
		if (node == null) {
			throw new Exception("当前导图里没有这个节点");
		}
		Controller.getCurrentModeController().getMapController().select(node);
		((MTextController) TextController.getController()).edit(FirstAction.EDIT_CURRENT, false);
	}

	static void applyPlainText(final File current, final String nodeId, final String kind, final String text)
	        throws Exception {
		final MapModel map = openMap(current);
		final NodeModel node = map.getNodeForID(nodeId);
		if (node == null) {
			throw new Exception("当前导图里没有这个节点");
		}
		if ("文字变化".equals(kind)) {
			((MTextController) TextController.getController()).setNodeText(node, text);
		}
		else if ("备注变化".equals(kind)) {
			final String trimmed = text == null ? "" : text.trim();
			((MNoteController) NoteController.getController()).setNoteText(node,
			        trimmed.length() == 0 ? null : "<html><body><p>" + escapeHtml(trimmed) + "</p></body></html>");
		}
		else if ("链接变化".equals(kind)) {
			((MLinkController) LinkController.getController()).setLink(node, text == null ? "" : text.trim(),
			        LinkController.LINK_ABSOLUTE);
		}
		else {
			throw new Exception("这一处不能在右侧改，可以用回退或定位");
		}
		save(map);
	}

	private static String escapeHtml(final String text) {
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	static void replaceFile(final File from, final File to) throws Exception {
		if (from == null || !from.isFile()) {
			throw new Exception("没有上次同步的文件可以盖回去");
		}
		if (to == null) {
			throw new Exception("不知道要写回哪个路径");
		}
		final boolean reopen = isOpen(to);
		closeIfOpen(to);
		final File parent = to.getParentFile();
		if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
			throw new Exception("建不了目录：" + parent.getAbsolutePath());
		}
		Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
		if (reopen && to.getName().toLowerCase().endsWith(".mm")) {
			openMap(to);
		}
	}

	static void deleteFile(final File file) throws Exception {
		if (file == null || !file.isFile()) {
			throw new Exception("当前文件已经不在了");
		}
		closeIfOpen(file);
		if (!file.delete()) {
			throw new Exception("没有删掉：" + file.getAbsolutePath());
		}
	}

	static MapModel openMap(final File file) throws Exception {
		if (file == null || !file.isFile()) {
			throw new Exception("当前导图不在本机上");
		}
		final Controller controller = Controller.getCurrentController();
		if (controller == null) {
			throw new Exception("导图窗口还没准备好");
		}
		final String wanted = file.getCanonicalPath();
		final IMapViewManager views = controller.getMapViewManager();
		final java.util.Map openMaps = views.getMaps();
		if (openMaps != null) {
			final java.util.Iterator it = openMaps.entrySet().iterator();
			while (it.hasNext()) {
				final java.util.Map.Entry entry = (java.util.Map.Entry) it.next();
				final MapModel candidate = (MapModel) entry.getValue();
				if (candidate != null && candidate.getFile() != null
				        && wanted.equals(candidate.getFile().getCanonicalPath())) {
					views.changeToMapView(String.valueOf(entry.getKey()));
					return candidate;
				}
			}
		}
		// openDocument() hands the file to Windows, which starts another program.
		controller.getModeController().getMapController().newMap(file.toURI().toURL());
		final MapModel map = controller.getMap();
		if (map == null || map.getFile() == null || !wanted.equals(map.getFile().getCanonicalPath())) {
			throw new Exception("没有在本软件里打开这份导图");
		}
		return map;
	}

	private static void save(final MapModel map) throws Exception {
		final Object io = Controller.getCurrentModeController().getExtension(MapIO.class);
		if (!(io instanceof MMapIO) || !((MMapIO) io).save(map)) {
			throw new Exception("改动还在内存里，没有写回文件");
		}
	}

	private static int insertIndex(final NodeModel parent, final Element source) {
		int index = 0;
		Node sibling = source.getPreviousSibling();
		while (sibling != null) {
			if (sibling instanceof Element && "node".equals(sibling.getNodeName())) {
				final String id = ((Element) sibling).getAttribute("ID");
				final NodeModel existing = parent.getMap().getNodeForID(id);
				if (existing != null && existing.getParentNode() == parent) {
					final int at = parent.getIndex(existing);
					if (at + 1 > index) {
						index = at + 1;
					}
				}
			}
			sibling = sibling.getPreviousSibling();
		}
		if (index > parent.getChildCount()) {
			return parent.getChildCount();
		}
		return index;
	}

	private static boolean isOpen(final File file) throws Exception {
		if (file == null) {
			return false;
		}
		final Controller controller = Controller.getCurrentController();
		if (controller == null) {
			return false;
		}
		return controller.getMapViewManager().checkIfFileIsAlreadyOpened(file.toURI().toURL()) != null;
	}

	private static void closeIfOpen(final File file) throws Exception {
		if (file == null) {
			return;
		}
		final Controller controller = Controller.getCurrentController();
		if (controller == null) {
			return;
		}
		final IMapViewManager views = controller.getMapViewManager();
		final String opened = views.checkIfFileIsAlreadyOpened(file.toURI().toURL());
		if (opened == null) {
			return;
		}
		views.changeToMapView(opened);
		if (!views.close(true)) {
			throw new Exception("这份导图正打开着，先关掉才能改文件");
		}
	}

	private static Element requireNode(final File file, final String nodeId) throws Exception {
		if (file == null || !file.isFile()) {
			throw new Exception("没有上次同步的导图");
		}
		if (nodeId == null || nodeId.length() == 0 || nodeId.startsWith("path:")) {
			throw new Exception("这一行没有节点编号");
		}
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		try {
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		}
		catch (Exception ignored) {
		}
		final Element found = find(factory.newDocumentBuilder().parse(file).getDocumentElement(), nodeId);
		if (found == null) {
			throw new Exception("上次的版本里没有这个节点");
		}
		return found;
	}

	private static Element find(final Element parent, final String id) {
		if (id.equals(parent.getAttribute("ID"))) {
			return parent;
		}
		Node child = parent.getFirstChild();
		while (child != null) {
			if (child instanceof Element) {
				final Element found = find((Element) child, id);
				if (found != null) {
					return found;
				}
			}
			child = child.getNextSibling();
		}
		return null;
	}

	private static String parentId(final Element node) {
		final Node parent = node.getParentNode();
		if (parent instanceof Element && "node".equals(parent.getNodeName())) {
			final String id = ((Element) parent).getAttribute("ID");
			return id == null ? "" : id;
		}
		return "";
	}

	private static List childIds(final Element node) {
		final List ids = new ArrayList();
		Node child = node.getFirstChild();
		while (child != null) {
			if (child instanceof Element && "node".equals(child.getNodeName())) {
				ids.add(((Element) child).getAttribute("ID"));
			}
			child = child.getNextSibling();
		}
		return ids;
	}

	private static List iconNames(final Element node) {
		final List names = new ArrayList();
		Node child = node.getFirstChild();
		while (child != null) {
			if (child instanceof Element && "icon".equals(child.getNodeName())) {
				names.add(((Element) child).getAttribute("BUILTIN"));
			}
			child = child.getNextSibling();
		}
		return names;
	}

	private static String noteHtml(final Element node) throws Exception {
		Node child = node.getFirstChild();
		while (child != null) {
			if (child instanceof Element && "richcontent".equals(child.getNodeName())
			        && "NOTE".equals(((Element) child).getAttribute("TYPE"))) {
				Node html = child.getFirstChild();
				while (html != null) {
					if (html instanceof Element) {
						return serialize((Element) html);
					}
					html = html.getNextSibling();
				}
			}
			child = child.getNextSibling();
		}
		return "";
	}

	private static String attribute(final Element node, final String name) {
		final String value = node.getAttribute(name);
		return value == null ? "" : value;
	}

	private static String serialize(final Element element) throws Exception {
		final Transformer transformer = TransformerFactory.newInstance().newTransformer();
		transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
		final StringWriter writer = new StringWriter();
		transformer.transform(new DOMSource(element), new StreamResult(writer));
		return writer.toString();
	}
}
