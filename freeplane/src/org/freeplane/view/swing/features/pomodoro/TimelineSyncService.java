package org.freeplane.view.swing.features.pomodoro;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.swing.SwingUtilities;

import org.freeplane.core.util.Compat;
import org.freeplane.core.util.HtmlUtils;
import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.features.map.MapModel;
import org.freeplane.features.map.NodeModel;
import org.freeplane.features.mode.Controller;

/**
 * Uploads completed pomodoro sessions to the TickNote timeline.
 * <p>
 * Only ids that start with {@code pm_} are sent. Other timeline rows are never read back
 * and never rewritten. Nothing is deleted on the server: a shared map, a stale computer,
 * or the 200-session cap on a node must not erase cloud history.
 * <p>
 * The id is {@code pm_} plus a hash of the map root id, the node id, and the session
 * start. Those three values live in the {@code .mm} file, so two computers that share
 * the map upload the same row instead of creating a second one. The absolute path and
 * the machine name are not part of the id or the device label.
 */
public final class TimelineSyncService {
	public interface Listener {
		void finished(Result result);
	}

	public static final class Result {
		public final boolean ok;
		public final String error;
		public final int uploaded;
		public final int skipped;
		public final int total;

		Result(final boolean ok, final String error, final int uploaded, final int skipped, final int total) {
			this.ok = ok;
			this.error = error;
			this.uploaded = uploaded;
			this.skipped = skipped;
			this.total = total;
		}
	}

	private static final Charset UTF8 = Charset.forName("UTF-8");
	private static final int MAX_FILE_BYTES = 32 * 1024 * 1024;
	private static final int BATCH = 80;
	private static final AtomicBoolean INSTALLED = new AtomicBoolean(false);
	private static final AtomicInteger GENERATION = new AtomicInteger();
	private static final Map<String, FileCache> FILE_CACHE = new HashMap<String, FileCache>();

	private static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
		public Thread newThread(final Runnable runnable) {
			final Thread thread = new Thread(runnable, "timeline-sync");
			thread.setDaemon(true);
			return thread;
		}
	});

	private TimelineSyncService() {
	}

	public static void install() {
		if (!INSTALLED.compareAndSet(false, true)) {
			return;
		}
		EXEC.schedule(new Runnable() {
			public void run() {
				final TimelineSyncSettings settings = TimelineSyncSettings.load();
				if (!settings.enabled || !settings.auto) {
					return;
				}
				final Result result = syncNow();
				if (!result.ok) {
					LogUtils.warn("Timeline sync: " + result.error);
				}
				else {
					LogUtils.info("Timeline sync uploaded " + result.uploaded + ", unchanged " + result.skipped
							+ ", library " + result.total);
				}
			}
		}, 12L, TimeUnit.SECONDS);
	}

	/** Debounced upload after a pomodoro is stored. Does nothing while the switch is off. */
	public static void schedule() {
		final TimelineSyncSettings settings = TimelineSyncSettings.load();
		if (!settings.enabled || !settings.auto) {
			return;
		}
		final int generation = GENERATION.incrementAndGet();
		EXEC.schedule(new Runnable() {
			public void run() {
				if (generation != GENERATION.get()) {
					return;
				}
				final TimelineSyncSettings current = TimelineSyncSettings.load();
				if (!current.enabled || !current.auto) {
					return;
				}
				final Result result = syncNow();
				if (!result.ok) {
					LogUtils.warn("Timeline sync: " + result.error);
				}
				else if (result.uploaded > 0) {
					LogUtils.info("Timeline sync uploaded " + result.uploaded + ", unchanged " + result.skipped);
				}
			}
		}, 2L, TimeUnit.SECONDS);
	}

	public static void syncNowAsync(final Listener listener) {
		GENERATION.incrementAndGet();
		EXEC.execute(new Runnable() {
			public void run() {
				final Result result = syncNow();
				if (listener == null) {
					return;
				}
				SwingUtilities.invokeLater(new Runnable() {
					public void run() {
						listener.finished(result);
					}
				});
			}
		});
	}

	static Result syncNow() {
		try {
			final TimelineSyncSettings settings = TimelineSyncSettings.load();
			if (!settings.enabled) {
				return new Result(false, "disabled", 0, 0, 0);
			}
			if (!settings.hasLogin()) {
				return new Result(false, "missing-login", 0, 0, 0);
			}
			if (!settings.url.startsWith("http://") && !settings.url.startsWith("https://")) {
				return new Result(false, "bad-url", 0, 0, 0);
			}
			final List<Draft> drafts = collect(settings);
			final Properties ledger = loadLedger();
			final List<Draft> pending = new ArrayList<Draft>();
			int skipped = 0;
			for (int i = 0; i < drafts.size(); i++) {
				final Draft draft = drafts.get(i);
				draft.device = settings.deviceName();
				draft.tag = settings.tag == null ? "" : settings.tag;
				draft.markPrivate = settings.markPrivate;
				draft.contentHash = hash(canonical(draft, settings));
				final String previous = ledger.getProperty(draft.id);
				if (draft.contentHash.equals(previous)) {
					skipped++;
				}
				else {
					pending.add(draft);
				}
			}
			if (pending.isEmpty()) {
				rememberContact();
				return new Result(true, null, 0, skipped, drafts.size());
			}
			final String token = login(settings);
			int uploaded = 0;
			for (int offset = 0; offset < pending.size(); offset += BATCH) {
				final int end = Math.min(pending.size(), offset + BATCH);
				final List<Draft> batch = pending.subList(offset, end);
				postBatch(settings, token, batch);
				for (int i = 0; i < batch.size(); i++) {
					final Draft draft = batch.get(i);
					ledger.setProperty(draft.id, draft.contentHash);
				}
				uploaded += batch.size();
				saveLedger(ledger);
			}
			rememberContact();
			return new Result(true, null, uploaded, skipped, drafts.size());
		}
		catch (final Exception e) {
			LogUtils.warn("Timeline sync failed", e);
			final String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
			return new Result(false, message, 0, 0, 0);
		}
	}

	private static void rememberContact() {
		final File dir = MindMapDataRootResolver.getApplicationConfigDirectory();
		if (dir == null) {
			return;
		}
		final File store = new File(dir, "timeline-last-contact.txt");
		java.io.OutputStreamWriter writer = null;
		try {
			org.freeplane.core.util.FileWriteUnlock.prepare(store);
			writer = new java.io.OutputStreamWriter(new java.io.FileOutputStream(store), "UTF-8");
			writer.write(String.valueOf(System.currentTimeMillis()));
			writer.write('\n');
		}
		catch (Exception ignored) {
		}
		finally {
			if (writer != null) {
				try {
					writer.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	private static List<Draft> collect(final TimelineSyncSettings settings) throws Exception {
		final Set<String> openPaths = new HashSet<String>();
		final Map<String, Draft> byId = new LinkedHashMap<String, Draft>();
		final Runnable readOpen = new Runnable() {
			public void run() {
				collectOpenMaps(byId, openPaths, settings);
			}
		};
		if (SwingUtilities.isEventDispatchThread()) {
			readOpen.run();
		}
		else {
			SwingUtilities.invokeAndWait(readOpen);
		}
		final List files = new ArrayList();
		MindMapDataRootResolver.collectMindmapFiles(files);
		for (int i = 0; i < files.size(); i++) {
			final File file = (File) files.get(i);
			if (file == null || openPaths.contains(pathKey(file)) || !isScannable(file)) {
				continue;
			}
			final List<Draft> fromDisk = cachedDiskDrafts(file, settings);
			for (int d = 0; d < fromDisk.size(); d++) {
				putDraft(byId, fromDisk.get(d));
			}
		}
		return new ArrayList<Draft>(byId.values());
	}

	private static void collectOpenMaps(final Map<String, Draft> byId, final Set<String> openPaths,
			final TimelineSyncSettings settings) {
		try {
			final Controller controller = Controller.getCurrentController();
			if (controller == null || controller.getMapViewManager() == null) {
				return;
			}
			final Map maps = controller.getMapViewManager().getMaps();
			if (maps == null) {
				return;
			}
			for (final Object value : maps.values()) {
				if (!(value instanceof MapModel)) {
					continue;
				}
				final MapModel map = (MapModel) value;
				if (map.getFile() != null) {
					openPaths.add(pathKey(map.getFile()));
				}
				if (map.getRootNode() == null) {
					continue;
				}
				final String rootId = map.getRootNode().getID();
				final String fileName = map.getFile() == null ? "unsaved.mm" : map.getFile().getName();
				walk(map.getRootNode(), rootId, fileName, byId, settings);
			}
		}
		catch (final Exception e) {
			LogUtils.warn("Timeline sync skipped open maps: " + e.getMessage());
		}
	}

	private static void walk(final NodeModel node, final String rootId, final String fileName,
			final Map<String, Draft> byId, final TimelineSyncSettings settings) {
		if (node == null) {
			return;
		}
		final PomodoroExtension extension = PomodoroExtension.getExtension(node);
		if (extension != null && extension.getLog() != null && extension.getLog().length() > 0) {
			final long modified = modifiedMillis(node);
			final List records = PomodoroLog.decode(extension.getLog());
			for (int i = 0; i < records.size(); i++) {
				final PomodoroSessionRecord record = (PomodoroSessionRecord) records.get(i);
				final Draft draft = makeDraft(rootId, node.getID(), fileName, plain(node.getText()), modified, record,
						settings);
				putDraft(byId, draft);
			}
		}
		final List<NodeModel> children = node.getChildren();
		for (int i = 0; i < children.size(); i++) {
			walk(children.get(i), rootId, fileName, byId, settings);
		}
	}

	private static List<Draft> cachedDiskDrafts(final File file, final TimelineSyncSettings settings) {
		final String key = pathKey(file);
		final long modified = file.lastModified();
		final long length = file.length();
		synchronized (FILE_CACHE) {
			final FileCache cached = FILE_CACHE.get(key);
			if (cached != null && cached.modified == modified && cached.length == length) {
				return cached.drafts;
			}
		}
		List<Draft> drafts;
		try {
			drafts = parseFile(file, settings);
		}
		catch (final Exception e) {
			LogUtils.warn("Timeline sync skipped " + file.getName() + ": " + e.getMessage());
			drafts = new ArrayList<Draft>();
		}
		synchronized (FILE_CACHE) {
			FILE_CACHE.put(key, new FileCache(modified, length, drafts));
		}
		return drafts;
	}

	static List<Draft> parseFile(final File file, final TimelineSyncSettings settings) throws Exception {
		if (file.length() <= 0 || file.length() > MAX_FILE_BYTES) {
			return new ArrayList<Draft>();
		}
		final byte[] data = readBytes(file);
		String text = new String(data, UTF8);
		if (text.startsWith("\uFEFF")) {
			text = text.substring(1);
		}
		if (text.indexOf("POMODORO_LOG=") < 0) {
			return new ArrayList<Draft>();
		}
		final List<Draft> drafts = new ArrayList<Draft>();
		String rootId = "";
		final int length = text.length();
		int i = 0;
		while (i < length) {
			final int start = indexOfNode(text, i);
			if (start < 0) {
				break;
			}
			final int end = endOfTag(text, start);
			if (end < 0) {
				break;
			}
			final Map<String, String> attrs = parseAttributes(text.substring(start, end));
			if (rootId.length() == 0) {
				rootId = text(attrs.get("ID"));
			}
			final String log = attrs.get("POMODORO_LOG");
			if (log != null && log.length() > 0 && rootId.length() > 0) {
				final String nodeId = text(attrs.get("ID"));
				final long modified = longAttr(attrs.get("MODIFIED"));
				final List records = PomodoroLog.decode(log);
				for (int r = 0; r < records.size(); r++) {
					final PomodoroSessionRecord record = (PomodoroSessionRecord) records.get(r);
					final Draft draft = makeDraft(rootId, nodeId, file.getName(), plain(attrs.get("TEXT")), modified,
							record, settings);
					if (draft != null) {
						drafts.add(draft);
					}
				}
			}
			i = end + 1;
		}
		return drafts;
	}

	private static Draft makeDraft(final String rootId, final String nodeId, final String fileName, final String note,
			final long modifiedMs, final PomodoroSessionRecord record, final TimelineSyncSettings settings) {
		if (record == null || rootId == null || rootId.length() == 0 || nodeId == null || nodeId.length() == 0) {
			return null;
		}
		if (record.startMs <= 0L || record.endMs < record.startMs || record.focusMs <= 0L) {
			return null;
		}
		final Draft draft = new Draft();
		draft.id = sessionId(rootId, nodeId, record.startMs);
		draft.note = note.length() == 0 ? "\u672a\u547d\u540d" : note;
		draft.details = sessionNote(record);
		draft.fieldFile = fileName == null ? "" : fileName;
		draft.fieldRoot = rootId;
		draft.fieldNode = nodeId;
		draft.fieldPauses = PomodoroPauseInterval.formatRanges(record.pauseIntervals);
		draft.startMs = record.startMs;
		draft.endMs = record.endMs;
		draft.focusMs = record.focusMs;
		draft.updatedAtMs = Math.max(record.endMs, modifiedMs);
		draft.device = settings.deviceName();
		draft.tag = settings.tag == null ? "" : settings.tag;
		draft.markPrivate = settings.markPrivate;
		return draft;
	}

	private static String sessionNote(final PomodoroSessionRecord record) {
		if (record == null || !record.hasNote()) {
			return "";
		}
		return record.note.replace('\r', ' ').replace('\n', ' ');
	}

	static String sessionId(final String rootId, final String nodeId, final long startMs) {
		return "pm_" + sha1Hex(rootId + "\n" + nodeId + "\n" + startMs).substring(0, 32);
	}

	private static void putDraft(final Map<String, Draft> byId, final Draft draft) {
		if (draft == null || draft.id == null) {
			return;
		}
		final Draft existing = byId.get(draft.id);
		if (existing == null || draft.updatedAtMs >= existing.updatedAtMs) {
			byId.put(draft.id, draft);
		}
	}

	private static String login(final TimelineSyncSettings settings) throws Exception {
		final long now = System.currentTimeMillis();
		if (settings.token != null && settings.token.length() > 0 && settings.tokenExpMillis > now + 60L * 1000L) {
			return settings.token;
		}
		final String body = "{\"username\":" + jsonString(settings.username) + ",\"password\":"
				+ jsonString(settings.password) + "}";
		final HttpResult response = request(settings.url + "/api/auth/login", null, body);
		if (response.status == 401) {
			throw new IllegalStateException("bad-credentials");
		}
		if (response.status < 200 || response.status >= 300) {
			throw new IllegalStateException("login " + response.status);
		}
		final String token = jsonStringField(response.body, "token");
		if (token.length() == 0) {
			throw new IllegalStateException("login-no-token");
		}
		settings.storeToken(token, jwtExpMillis(token));
		return token;
	}

	private static void postBatch(final TimelineSyncSettings settings, final String token, final List<Draft> batch)
			throws Exception {
		final StringBuilder sb = new StringBuilder(batch.size() * 256);
		sb.append("{\"sessions\":[");
		for (int i = 0; i < batch.size(); i++) {
			if (i > 0) {
				sb.append(',');
			}
			appendSession(sb, batch.get(i));
		}
		sb.append("]}");
		final HttpResult response = request(settings.url + "/api/sync/push", token, sb.toString());
		if (response.status == 401) {
			settings.storeToken("", 0L);
			throw new IllegalStateException("unauthorized");
		}
		if (response.status < 200 || response.status >= 300 || response.body.indexOf("\"ok\":true") < 0) {
			throw new IllegalStateException("push " + response.status);
		}
	}

	private static void appendSession(final StringBuilder sb, final Draft draft) {
		sb.append("{\"id\":").append(jsonString(draft.id));
		sb.append(",\"note\":").append(jsonString(draft.note));
		sb.append(",\"details\":").append(jsonString(draft.details));
		sb.append(",\"fields\":{");
		sb.append("\"source\":\"pomodoro\"");
		sb.append(",\"file\":").append(jsonString(text(draft.fieldFile)));
		sb.append(",\"rootId\":").append(jsonString(text(draft.fieldRoot)));
		sb.append(",\"nodeId\":").append(jsonString(text(draft.fieldNode)));
		if (draft.fieldPauses != null && draft.fieldPauses.length() > 0) {
			sb.append(",\"pauses\":").append(jsonString(draft.fieldPauses));
		}
		else {
			sb.append(",\"pauses\":null");
		}
		sb.append('}');
		sb.append(",\"tags\":");
		if (draft.tag == null || draft.tag.length() == 0) {
			sb.append("[]");
		}
		else {
			sb.append('[').append(jsonString(draft.tag)).append(']');
		}
		sb.append(",\"rounds\":1");
		sb.append(",\"minutes\":").append(String.format(Locale.US, "%.4f", draft.focusMs / 60000.0));
		sb.append(",\"device\":").append(jsonString(draft.device));
		sb.append(",\"startedAt\":").append(jsonString(iso(draft.startMs)));
		sb.append(",\"endedAt\":").append(jsonString(iso(draft.endMs)));
		sb.append(",\"updatedAt\":").append(jsonString(iso(draft.updatedAtMs)));
		sb.append(",\"deleted\":false");
		sb.append(",\"isPrivate\":").append(draft.markPrivate ? "true" : "false");
		sb.append('}');
	}

	private static String canonical(final Draft draft, final TimelineSyncSettings settings) {
		return draft.note + "\u0001" + draft.details + "\u0001" + text(draft.fieldFile) + "\u0001"
				+ text(draft.fieldRoot) + "\u0001" + text(draft.fieldNode) + "\u0001" + text(draft.fieldPauses)
				+ "\u0001" + draft.startMs + "\u0001" + draft.endMs + "\u0001" + draft.focusMs + "\u0001"
				+ settings.deviceName() + "\u0001" + settings.tag + "\u0001" + settings.markPrivate;
	}

	private static HttpResult request(final String url, final String token, final String body) throws Exception {
		final HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
		connection.setConnectTimeout(20000);
		connection.setReadTimeout(120000);
		connection.setRequestMethod("POST");
		connection.setDoOutput(true);
		connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
		connection.setRequestProperty("Accept", "application/json");
		connection.setRequestProperty("User-Agent", "Twigmark-Pomodoro-Sync");
		if (token != null && token.length() > 0) {
			connection.setRequestProperty("Authorization", "Bearer " + token);
		}
		final byte[] bytes = body.getBytes(UTF8);
		connection.setRequestProperty("Content-Length", Integer.toString(bytes.length));
		OutputStream out = null;
		try {
			out = connection.getOutputStream();
			out.write(bytes);
		}
		finally {
			close(out);
		}
		final int status = connection.getResponseCode();
		final InputStream in = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
		final String response = readLimited(in, 8000);
		connection.disconnect();
		return new HttpResult(status, response);
	}

	private static Properties loadLedger() {
		final Properties properties = new Properties();
		final File file = TimelineSyncSettings.ledgerFile();
		if (!file.isFile()) {
			return properties;
		}
		FileInputStream in = null;
		try {
			in = new FileInputStream(file);
			properties.load(in);
		}
		catch (final Exception e) {
			LogUtils.warn("Timeline sync ledger unreadable: " + e.getMessage());
		}
		finally {
			close(in);
		}
		return properties;
	}

	private static void saveLedger(final Properties ledger) {
		final File file = TimelineSyncSettings.ledgerFile();
		FileOutputStream out = null;
		try {
			final File parent = file.getParentFile();
			if (parent != null && !parent.exists()) {
				parent.mkdirs();
			}
			out = new FileOutputStream(file);
			ledger.store(out, "Uploaded pomodoro ids for this computer");
		}
		catch (final Exception e) {
			LogUtils.warn("Timeline sync ledger not saved: " + e.getMessage());
		}
		finally {
			close(out);
		}
	}

	private static int indexOfNode(final String text, final int from) {
		int i = from;
		while (i >= 0 && i < text.length()) {
			i = text.indexOf("<node", i);
			if (i < 0) {
				return -1;
			}
			final int next = i + 5;
			if (next >= text.length()) {
				return -1;
			}
			final char boundary = text.charAt(next);
			if (boundary == ' ' || boundary == '>' || boundary == '/' || boundary == '\n' || boundary == '\r'
					|| boundary == '\t') {
				return i;
			}
			i = next;
		}
		return -1;
	}

	private static int endOfTag(final String text, final int start) {
		boolean quote = false;
		for (int i = start; i < text.length(); i++) {
			final char c = text.charAt(i);
			if (c == '"') {
				quote = !quote;
			}
			else if (c == '>' && !quote) {
				return i;
			}
		}
		return -1;
	}

	private static Map<String, String> parseAttributes(final String tag) {
		final Map<String, String> attrs = new HashMap<String, String>();
		int i = 5;
		final int length = tag.length();
		while (i < length) {
			while (i < length && isSpace(tag.charAt(i))) {
				i++;
			}
			if (i >= length || tag.charAt(i) == '>' || tag.charAt(i) == '/') {
				break;
			}
			final int nameStart = i;
			while (i < length && tag.charAt(i) != '=' && !isSpace(tag.charAt(i)) && tag.charAt(i) != '>'
					&& tag.charAt(i) != '/') {
				i++;
			}
			final String name = tag.substring(nameStart, i);
			while (i < length && isSpace(tag.charAt(i))) {
				i++;
			}
			if (i >= length || tag.charAt(i) != '=') {
				break;
			}
			i++;
			while (i < length && isSpace(tag.charAt(i))) {
				i++;
			}
			if (i >= length || tag.charAt(i) != '"') {
				break;
			}
			i++;
			final int valueStart = i;
			while (i < length && tag.charAt(i) != '"') {
				i++;
			}
			attrs.put(name, unescapeXml(tag.substring(valueStart, i)));
			if (i < length && tag.charAt(i) == '"') {
				i++;
			}
		}
		return attrs;
	}

	static String unescapeXml(final String value) {
		if (value == null || value.indexOf('&') < 0) {
			return value == null ? "" : value;
		}
		final StringBuilder sb = new StringBuilder(value.length());
		for (int i = 0; i < value.length(); i++) {
			final char c = value.charAt(i);
			if (c != '&') {
				sb.append(c);
				continue;
			}
			final int semi = value.indexOf(';', i + 1);
			if (semi < 0 || semi - i > 12) {
				sb.append(c);
				continue;
			}
			final String entity = value.substring(i + 1, semi);
			if ("amp".equals(entity)) {
				sb.append('&');
			}
			else if ("lt".equals(entity)) {
				sb.append('<');
			}
			else if ("gt".equals(entity)) {
				sb.append('>');
			}
			else if ("quot".equals(entity)) {
				sb.append('"');
			}
			else if ("apos".equals(entity)) {
				sb.append('\'');
			}
			else if (entity.startsWith("#x") || entity.startsWith("#X")) {
				appendCodePoint(sb, entity.substring(2), 16);
			}
			else if (entity.startsWith("#")) {
				appendCodePoint(sb, entity.substring(1), 10);
			}
			else {
				sb.append(c);
				continue;
			}
			i = semi;
		}
		return sb.toString();
	}

	private static void appendCodePoint(final StringBuilder sb, final String digits, final int radix) {
		try {
			final int codePoint = Integer.parseInt(digits, radix);
			if (Character.isValidCodePoint(codePoint)) {
				sb.append(Character.toChars(codePoint));
			}
		}
		catch (final NumberFormatException e) {
			sb.append('&');
		}
	}

	private static String plain(final String text) {
		if (text == null) {
			return "";
		}
		String value = text.trim();
		if (HtmlUtils.isHtmlNode(value)) {
			value = HtmlUtils.htmlToPlain(value);
		}
		value = value.replace('\n', ' ').replace('\r', ' ').replaceAll("\\s+", " ").trim();
		if (value.length() > 180) {
			value = value.substring(0, 180);
		}
		return value;
	}

	private static long modifiedMillis(final NodeModel node) {
		if (node.getHistoryInformation() == null || node.getHistoryInformation().getLastModifiedAt() == null) {
			return 0L;
		}
		return node.getHistoryInformation().getLastModifiedAt().getTime();
	}

	private static boolean isScannable(final File file) {
		final String name = file.getName();
		if (name.startsWith("~") || name.indexOf("\u51b2\u7a81\u526f\u672c") >= 0) {
			return false;
		}
		final String lower = name.toLowerCase(Locale.US);
		return lower.endsWith(".mm") && !lower.endsWith(".autosave.mm");
	}

	private static String pathKey(final File file) {
		String path = file.getAbsolutePath();
		if (Compat.isWindowsOS()) {
			path = path.toLowerCase(Locale.US);
		}
		return path;
	}

	private static String iso(final long millis) {
		final SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
		format.setTimeZone(TimeZone.getTimeZone("UTC"));
		return format.format(new Date(millis));
	}

	private static String jsonString(final String value) {
		final String text = value == null ? "" : value;
		final StringBuilder sb = new StringBuilder(text.length() + 2);
		sb.append('"');
		for (int i = 0; i < text.length(); i++) {
			final char c = text.charAt(i);
			if (c == '"') {
				sb.append("\\\"");
			}
			else if (c == '\\') {
				sb.append("\\\\");
			}
			else if (c == '\n') {
				sb.append("\\n");
			}
			else if (c == '\r') {
				sb.append("\\r");
			}
			else if (c == '\t') {
				sb.append("\\t");
			}
			else if (c < 0x20) {
				sb.append(' ');
			}
			else {
				sb.append(c);
			}
		}
		sb.append('"');
		return sb.toString();
	}

	private static String jsonStringField(final String json, final String field) {
		final String needle = "\"" + field + "\"";
		final int key = json.indexOf(needle);
		if (key < 0) {
			return "";
		}
		final int colon = json.indexOf(':', key + needle.length());
		if (colon < 0) {
			return "";
		}
		int i = colon + 1;
		while (i < json.length() && isSpace(json.charAt(i))) {
			i++;
		}
		if (i >= json.length() || json.charAt(i) != '"') {
			return "";
		}
		i++;
		final StringBuilder sb = new StringBuilder();
		while (i < json.length()) {
			final char c = json.charAt(i);
			if (c == '"') {
				break;
			}
			if (c == '\\' && i + 1 < json.length()) {
				final char next = json.charAt(i + 1);
				if (next == '"' || next == '\\' || next == '/') {
					sb.append(next);
				}
				else if (next == 'n') {
					sb.append('\n');
				}
				else if (next == 'r') {
					sb.append('\r');
				}
				else if (next == 't') {
					sb.append('\t');
				}
				else {
					sb.append(next);
				}
				i += 2;
				continue;
			}
			sb.append(c);
			i++;
		}
		return sb.toString();
	}

	private static long jwtExpMillis(final String token) {
		try {
			final String[] parts = token.split("\\.");
			if (parts.length < 2) {
				return System.currentTimeMillis() + 6L * 24L * 60L * 60L * 1000L;
			}
			final byte[] json = base64Url(parts[1]);
			final String text = new String(json, UTF8);
			final int key = text.indexOf("\"exp\"");
			if (key < 0) {
				return System.currentTimeMillis() + 6L * 24L * 60L * 60L * 1000L;
			}
			int i = text.indexOf(':', key);
			if (i < 0) {
				return System.currentTimeMillis() + 6L * 24L * 60L * 60L * 1000L;
			}
			i++;
			while (i < text.length() && isSpace(text.charAt(i))) {
				i++;
			}
			int end = i;
			while (end < text.length() && text.charAt(end) >= '0' && text.charAt(end) <= '9') {
				end++;
			}
			final long seconds = Long.parseLong(text.substring(i, end));
			return seconds * 1000L;
		}
		catch (final Exception e) {
			return System.currentTimeMillis() + 6L * 24L * 60L * 60L * 1000L;
		}
	}

	private static byte[] base64Url(final String value) {
		String text = value.replace('-', '+').replace('_', '/');
		while (text.length() % 4 != 0) {
			text += "=";
		}
		return javax.xml.bind.DatatypeConverter.parseBase64Binary(text);
	}

	private static String hash(final String value) {
		return sha1Hex(value);
	}

	private static String sha1Hex(final String value) {
		try {
			final MessageDigest digest = MessageDigest.getInstance("SHA-1");
			final byte[] bytes = digest.digest(value.getBytes(UTF8));
			final StringBuilder sb = new StringBuilder(bytes.length * 2);
			for (int i = 0; i < bytes.length; i++) {
				final int v = bytes[i] & 0xff;
				if (v < 16) {
					sb.append('0');
				}
				sb.append(Integer.toHexString(v));
			}
			return sb.toString();
		}
		catch (final Exception e) {
			throw new IllegalStateException(e);
		}
	}

	private static byte[] readBytes(final File file) throws Exception {
		final FileInputStream in = new FileInputStream(file);
		try {
			final ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.min(file.length(), MAX_FILE_BYTES));
			final byte[] buf = new byte[8192];
			int n;
			int total = 0;
			while ((n = in.read(buf)) >= 0) {
				total += n;
				if (total > MAX_FILE_BYTES) {
					throw new IllegalStateException("file too large");
				}
				out.write(buf, 0, n);
			}
			return out.toByteArray();
		}
		finally {
			in.close();
		}
	}

	private static String readLimited(final InputStream in, final int max) throws Exception {
		if (in == null) {
			return "";
		}
		try {
			final ByteArrayOutputStream out = new ByteArrayOutputStream();
			final byte[] buf = new byte[1024];
			int n;
			while (out.size() < max && (n = in.read(buf)) >= 0) {
				final int allowed = Math.min(n, max - out.size());
				out.write(buf, 0, allowed);
			}
			return new String(out.toByteArray(), UTF8);
		}
		finally {
			close(in);
		}
	}

	private static long longAttr(final String value) {
		if (value == null || value.length() == 0) {
			return 0L;
		}
		try {
			return Long.parseLong(value.trim());
		}
		catch (final NumberFormatException e) {
			return 0L;
		}
	}

	private static String text(final String value) {
		return value == null ? "" : value;
	}

	private static boolean isSpace(final char c) {
		return c == ' ' || c == '\n' || c == '\r' || c == '\t';
	}

	private static void close(final java.io.Closeable closeable) {
		if (closeable == null) {
			return;
		}
		try {
			closeable.close();
		}
		catch (final Exception e) {
			// ignore
		}
	}

	private static final class Draft {
		String id;
		String note;
		String details;
		String fieldFile;
		String fieldRoot;
		String fieldNode;
		String fieldPauses;
		String tag;
		String device;
		boolean markPrivate;
		long startMs;
		long endMs;
		long focusMs;
		long updatedAtMs;
		String contentHash;
	}

	private static final class FileCache {
		final long modified;
		final long length;
		final List<Draft> drafts;

		FileCache(final long modified, final long length, final List<Draft> drafts) {
			this.modified = modified;
			this.length = length;
			this.drafts = drafts;
		}
	}

	private static final class HttpResult {
		final int status;
		final String body;

		HttpResult(final int status, final String body) {
			this.status = status;
			this.body = body == null ? "" : body;
		}
	}
}
