package org.freeplane.features.help;

import java.io.File;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Three-way merge of two edited mind maps against the last synced copy.
 * Nodes are aligned by ID. A node changed on only one side is taken from that side.
 * A node changed differently on both sides is left for the user to choose.
 */
public final class MindMapThreeWayMerge {
	public static final String LOCAL = "local";
	public static final String REMOTE = "remote";
	public static final String BOTH = "both";

	private static final List pending = new ArrayList();

	private MindMapThreeWayMerge() {
	}

	public static synchronized void rememberPending(final PendingMerge item) {
		if (item != null) {
			pending.add(item);
		}
	}

	public static synchronized List takePending() {
		final List copy = new ArrayList(pending);
		pending.clear();
		return copy;
	}

	public static Result merge(final File baseFile, final File localFile, final File remoteFile, final Map choices)
	        throws Exception {
		final Side base = read(baseFile);
		final Side local = read(localFile);
		final Side remote = read(remoteFile);
		final Result result = new Result();
		final Set ids = new HashSet();
		ids.addAll(base.nodes.keySet());
		ids.addAll(local.nodes.keySet());
		ids.addAll(remote.nodes.keySet());
		final Map decided = new LinkedHashMap();
		final Object[] idArray = ids.toArray();
		for (int i = 0; i < idArray.length; i++) {
			final String id = String.valueOf(idArray[i]);
			final Snap b = (Snap) base.nodes.get(id);
			final Snap l = (Snap) local.nodes.get(id);
			final Snap r = (Snap) remote.nodes.get(id);
			final String choice = choices == null ? null : (String) choices.get(id);
			if (choice != null) {
				decided.put(id, choice);
				continue;
			}
			if (l == null && r == null) {
				decided.put(id, "");
			}
			else if (same(l, r)) {
				decided.put(id, l == null ? REMOTE : LOCAL);
			}
			else if (same(l, b)) {
				decided.put(id, REMOTE);
			}
			else if (same(r, b)) {
				decided.put(id, LOCAL);
			}
			else {
				result.conflicts.add(new Conflict(id, textOf(l), textOf(r), l != null && r != null));
				decided.put(id, LOCAL);
			}
		}
		if (!result.conflicts.isEmpty() && (choices == null || choices.isEmpty())) {
			return result;
		}
		if (choices != null) {
			result.conflicts.clear();
		}
		result.xml = writeMerged(local, remote, decided);
		return result;
	}

	private static boolean same(final Snap left, final Snap right) {
		if (left == null || right == null) {
			return left == right;
		}
		return left.parentId.equals(right.parentId) && left.signature.equals(right.signature)
		        && left.childIds.equals(right.childIds);
	}

	private static String textOf(final Snap snap) {
		if (snap == null) {
			return "（没有这个节点）";
		}
		return snap.text.length() == 0 ? "（空节点）" : snap.text;
	}

	private static String writeMerged(final Side local, final Side remote, final Map decided) throws Exception {
		final Document doc = local.document != null ? local.document : remote.document;
		final Element map = doc.getDocumentElement();
		final String rootId = rootId(local, remote, decided);
		if (rootId == null) {
			throw new Exception("合并后没有根节点");
		}
		final Element oldRoot = firstNode(map);
		final Element newRoot = buildNode(doc, rootId, local, remote, decided, new HashSet());
		if (oldRoot != null) {
			map.replaceChild(newRoot, oldRoot);
		}
		else {
			map.appendChild(newRoot);
		}
		final Transformer transformer = TransformerFactory.newInstance().newTransformer();
		transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
		transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
		transformer.setOutputProperty(OutputKeys.INDENT, "no");
		final StringWriter writer = new StringWriter();
		transformer.transform(new DOMSource(doc), new StreamResult(writer));
		return writer.toString();
	}

	private static String rootId(final Side local, final Side remote, final Map decided) {
		if (local.rootId != null && kept(local.rootId, decided)) {
			return local.rootId;
		}
		if (remote.rootId != null && kept(remote.rootId, decided)) {
			return remote.rootId;
		}
		return local.rootId != null ? local.rootId : remote.rootId;
	}

	private static boolean kept(final String id, final Map decided) {
		final String choice = (String) decided.get(id);
		return LOCAL.equals(choice) || REMOTE.equals(choice) || BOTH.equals(choice);
	}

	private static Element buildNode(final Document doc, final String id, final Side local, final Side remote,
	        final Map decided, final Set visiting) throws Exception {
		if (!visiting.add(id)) {
			throw new Exception("节点层级成环：" + id);
		}
		final String choice = (String) decided.get(id);
		final Snap localSnap = (Snap) local.nodes.get(id);
		final Snap remoteSnap = (Snap) remote.nodes.get(id);
		final Snap source = REMOTE.equals(choice) ? remoteSnap : localSnap;
		if (source == null) {
			throw new Exception("选中的一侧没有节点 " + id);
		}
		final Element copy = (Element) doc.importNode(source.element, false);
		copyChildrenExceptNodes(doc, source.element, copy);
		if (BOTH.equals(choice) && localSnap != null && remoteSnap != null
		        && !localSnap.text.equals(remoteSnap.text)) {
			copy.setAttribute("TEXT", localSnap.text + "\n" + remoteSnap.text);
		}
		final List childOrder = childOrder(id, choice, localSnap, remoteSnap, local, remote, decided);
		for (int i = 0; i < childOrder.size(); i++) {
			final String childId = String.valueOf(childOrder.get(i));
			copy.appendChild(buildNode(doc, childId, local, remote, decided, visiting));
		}
		visiting.remove(id);
		return copy;
	}

	private static List childOrder(final String parentId, final String choice, final Snap localSnap,
	        final Snap remoteSnap, final Side local, final Side remote, final Map decided) {
		final List order = new ArrayList();
		final Set seen = new HashSet();
		final Snap primary = REMOTE.equals(choice) ? remoteSnap : localSnap;
		final Snap secondary = REMOTE.equals(choice) ? localSnap : remoteSnap;
		appendChildren(order, seen, primary, parentId, local, remote, decided);
		appendChildren(order, seen, secondary, parentId, local, remote, decided);
		appendMovedChildren(order, seen, parentId, local, remote, decided);
		return order;
	}

	private static void appendChildren(final List order, final Set seen, final Snap parent, final String parentId,
	        final Side local, final Side remote, final Map decided) {
		if (parent == null) {
			return;
		}
		final String[] ids = parent.childIds.length() == 0 ? new String[0] : parent.childIds.split(",", -1);
		for (int i = 0; i < ids.length; i++) {
			final String childId = ids[i];
			if (childId.length() == 0 || seen.contains(childId) || !keptNode(childId, decided, local, remote)) {
				continue;
			}
			if (!parentId.equals(mergedParent(childId, local, remote, decided))) {
				continue;
			}
			seen.add(childId);
			order.add(childId);
		}
	}

	private static boolean keptNode(final String id, final Map decided, final Side local, final Side remote) {
		final String choice = (String) decided.get(id);
		if (REMOTE.equals(choice)) {
			return remote.nodes.get(id) != null;
		}
		if (LOCAL.equals(choice) || BOTH.equals(choice)) {
			return local.nodes.get(id) != null;
		}
		return false;
	}

	private static void appendMovedChildren(final List order, final Set seen, final String parentId, final Side local,
	        final Side remote, final Map decided) {
		final Object[] ids = decided.keySet().toArray();
		for (int i = 0; i < ids.length; i++) {
			final String childId = String.valueOf(ids[i]);
			if (seen.contains(childId) || !keptNode(childId, decided, local, remote)) {
				continue;
			}
			if (!parentId.equals(mergedParent(childId, local, remote, decided))) {
				continue;
			}
			seen.add(childId);
			order.add(childId);
		}
	}

	private static String mergedParent(final String id, final Side local, final Side remote, final Map decided) {
		final String choice = (String) decided.get(id);
		final Snap snap = REMOTE.equals(choice) ? (Snap) remote.nodes.get(id) : (Snap) local.nodes.get(id);
		if (snap == null) {
			final Snap other = (Snap) remote.nodes.get(id);
			return other == null ? "" : other.parentId;
		}
		return snap.parentId;
	}

	private static void copyChildrenExceptNodes(final Document doc, final Element source, final Element target) {
		Node child = source.getFirstChild();
		while (child != null) {
			if (!(child instanceof Element) || !"node".equals(child.getNodeName())) {
				target.appendChild(doc.importNode(child, true));
			}
			child = child.getNextSibling();
		}
	}

	private static Side read(final File file) throws Exception {
		final Side side = new Side();
		if (file == null || !file.isFile()) {
			return side;
		}
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		try {
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		}
		catch (Exception ignored) {
		}
		final DocumentBuilder builder = factory.newDocumentBuilder();
		side.document = builder.parse(file);
		final Element root = firstNode(side.document.getDocumentElement());
		if (root != null) {
			side.rootId = walk(root, "", side.nodes);
		}
		return side;
	}

	private static String walk(final Element element, final String parentId, final Map nodes) {
		String id = element.getAttribute("ID");
		if (id == null || id.length() == 0) {
			id = "anon-" + nodes.size();
		}
		final StringBuilder children = new StringBuilder();
		final StringBuilder signature = new StringBuilder();
		signature.append(element.getAttribute("TEXT")).append('\n');
		signature.append(element.getAttribute("LINK")).append('\n');
		signature.append(element.getAttribute("FOLDED")).append('\n');
		Node child = element.getFirstChild();
		while (child != null) {
			if (child instanceof Element) {
				final Element el = (Element) child;
				if ("node".equals(el.getNodeName())) {
					final String childId = walk(el, id, nodes);
					if (children.length() > 0) {
						children.append(',');
					}
					children.append(childId);
				}
				else {
					signature.append(el.getNodeName()).append(':').append(el.getAttribute("BUILTIN"))
					        .append(':').append(el.getAttribute("NAME")).append(':').append(el.getAttribute("VALUE"))
					        .append(':').append(textContent(el)).append('\n');
				}
			}
			child = child.getNextSibling();
		}
		String text = element.getAttribute("TEXT");
		if (text == null) {
			text = "";
		}
		nodes.put(id, new Snap(id, parentId, signature.toString(), children.toString(), text, element));
		return id;
	}

	private static String textContent(final Element element) {
		final String text = element.getTextContent();
		return text == null ? "" : text.trim();
	}

	private static Element firstNode(final Element map) {
		if (map == null) {
			return null;
		}
		Node child = map.getFirstChild();
		while (child != null) {
			if (child instanceof Element && "node".equals(child.getNodeName())) {
				return (Element) child;
			}
			child = child.getNextSibling();
		}
		return null;
	}

	public static final class Result {
		public String xml;
		public final List conflicts = new ArrayList();
	}

	public static final class Conflict {
		public final String nodeId;
		public final String localText;
		public final String remoteText;
		public final boolean bothPresent;

		Conflict(final String nodeId, final String localText, final String remoteText, final boolean bothPresent) {
			this.nodeId = nodeId;
			this.localText = localText;
			this.remoteText = remoteText;
			this.bothPresent = bothPresent;
		}
	}

	public static final class PendingMerge {
		public final File localFile;
		public final File baseFile;
		public final File remoteFile;
		public final String path;
		public final List conflicts;

		public PendingMerge(final String path, final File localFile, final File baseFile, final File remoteFile,
		        final List conflicts) {
			this.path = path;
			this.localFile = localFile;
			this.baseFile = baseFile;
			this.remoteFile = remoteFile;
			this.conflicts = conflicts;
		}
	}

	private static final class Side {
		Document document;
		String rootId;
		final Map nodes = new HashMap();
	}

	private static final class Snap {
		final String id;
		final String parentId;
		final String signature;
		final String childIds;
		final String text;
		final Element element;

		Snap(final String id, final String parentId, final String signature, final String childIds, final String text,
		        final Element element) {
			this.id = id;
			this.parentId = parentId == null ? "" : parentId;
			this.signature = signature;
			this.childIds = childIds;
			this.text = text;
			this.element = element;
		}
	}
}
