package org.docear.plugin.core.auth;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.freeplane.core.resources.ResourceController;

/**
 * HTTP client for Twigmark account auth + per-user whole-tree file sync.
 * Server is authoritative for files under the signed-in user's directory tree.
 * Relative paths are preserved (mm, md, pdf, images, and any other files).
 */
public final class TwigmarkAuthClient {
	public static final String PROP_API_BASE = "twigmark.auth.api_base";
	public static final String PROP_TOKEN = "twigmark.auth.token";
	public static final String PROP_USERNAME = "twigmark.auth.username";
	public static final String PROP_EMAIL = "twigmark.auth.email";
	public static final String PROP_USER_ID = "twigmark.auth.user_id";
	public static final String DEFAULT_API_BASE = "https://twigmark.com";

	private static final int CONNECT_TIMEOUT_MS = 15000;
	private static final int READ_TIMEOUT_MS = 120000;
	private static final Charset UTF8 = Charset.forName("UTF-8");

	private final String apiBase;

	public TwigmarkAuthClient() {
		this(null);
	}

	public TwigmarkAuthClient(final String apiBaseOverride) {
		String base = apiBaseOverride;
		if (base == null || base.trim().length() == 0) {
			base = ResourceController.getResourceController().getProperty(PROP_API_BASE, DEFAULT_API_BASE);
		}
		this.apiBase = trimSlash(base == null ? DEFAULT_API_BASE : base.trim());
	}

	public String getApiBase() {
		return apiBase;
	}

	public AuthResult login(final String usernameOrEmail, final String password) throws IOException {
		final String body = "{\"username\":\"" + jsonEscape(usernameOrEmail) + "\",\"password\":\""
		        + jsonEscape(password) + "\"}";
		final String response = request("POST", "/api/auth/login", body, null, "application/json");
		final String token = extractString(response, "token");
		if (token == null || token.length() == 0) {
			throw new IOException(extractMessage(response, "Login failed"));
		}
		final String username = extractNestedString(response, "user", "username");
		final String email = extractNestedString(response, "user", "email");
		final String userId = extractNestedString(response, "user", "id");
		persistSession(token, username, email, userId);
		return new AuthResult(token, username, email, userId);
	}

	public AuthResult register(final String username, final String email, final String password) throws IOException {
		final String body = "{\"username\":\"" + jsonEscape(username) + "\",\"email\":\"" + jsonEscape(email)
		        + "\",\"password\":\"" + jsonEscape(password) + "\"}";
		final String response = request("POST", "/api/auth/register", body, null, "application/json");
		if (response.indexOf("\"ok\":true") < 0 && response.indexOf("\"ok\": true") < 0) {
			throw new IOException(extractMessage(response, "Registration failed"));
		}
		return login(username, password);
	}

	public AuthResult me() throws IOException {
		final String token = currentToken();
		if (token.length() == 0) {
			throw new IOException("Not signed in");
		}
		final String response = request("GET", "/api/auth/me", null, token, null);
		final String username = extractNestedString(response, "user", "username");
		final String email = extractNestedString(response, "user", "email");
		final String userId = extractNestedString(response, "user", "id");
		if (username == null) {
			throw new IOException(extractMessage(response, "Session invalid"));
		}
		persistSession(token, username, email, userId);
		return new AuthResult(token, username, email, userId);
	}

	public void logout() throws IOException {
		final String token = currentToken();
		try {
			if (token.length() > 0) {
				request("POST", "/api/auth/logout", "{}", token, "application/json");
			}
		}
		finally {
			clearSession();
		}
	}

	public String listFilesJson() throws IOException {
		final String token = requireToken();
		return request("GET", "/api/files", null, token, null);
	}

	/** @deprecated use {@link #uploadFile(String, byte[])} */
	public void uploadMindMap(final String fileName, final byte[] content) throws IOException {
		uploadFile(fileName, content);
	}

	/** @deprecated use {@link #downloadFile(String)} */
	public byte[] downloadMindMap(final String fileName) throws IOException {
		return downloadFile(fileName);
	}

	public void uploadFile(final String relativePath, final byte[] content) throws IOException {
		final String token = requireToken();
		final String safe = sanitizeRelativePath(relativePath);
		requestBytes("PUT", "/api/files/" + encodePath(safe), content == null ? new byte[0] : content, token,
		        "application/octet-stream");
	}

	public byte[] downloadFile(final String relativePath) throws IOException {
		final String token = requireToken();
		final String safe = sanitizeRelativePath(relativePath);
		return requestRaw("GET", "/api/files/" + encodePath(safe), null, token, null);
	}

	public void deleteFile(final String relativePath) throws IOException {
		final String token = requireToken();
		final String safe = sanitizeRelativePath(relativePath);
		request("DELETE", "/api/files/" + encodePath(safe), null, token, null);
	}

	/**
	 * Legacy full-tree upload (one HTTP PUT per file). Prefer {@link #pushCommit}.
	 */
	public int pushTree(final File localRoot) throws IOException {
		return pushCommit(localRoot, "full pushTree fallback").entryCount;
	}

	/**
	 * Legacy full-tree download. Prefer {@link #pullCommit}.
	 */
	public int pullTree(final File localRoot) throws IOException {
		return pullCommit(localRoot).entryCount;
	}

	/**
	 * Git-like incremental push: hash local files, upload only missing blobs, create commit.
	 */
	public SyncResult pushCommit(final File localRoot, final String message) throws IOException {
		if (localRoot == null || !localRoot.isDirectory()) {
			throw new IOException("Local sync root is not a directory");
		}
		final List files = new ArrayList();
		collectFiles(localRoot, localRoot, files);
		final List entries = new ArrayList();
		final Map hashToBytes = new HashMap();
		for (int i = 0; i < files.size(); i++) {
			final File file = (File) files.get(i);
			final String rel = sanitizeRelativePath(relativePath(localRoot, file));
			final byte[] data = readFile(file);
			final String hash = sha256Hex(data);
			hashToBytes.put(hash, data);
			final StringBuilder entry = new StringBuilder();
			entry.append("{\"path\":\"").append(jsonEscape(rel)).append("\",\"blobHash\":\"")
			        .append(hash).append("\",\"size\":").append(data.length).append('}');
			entries.add(entry.toString());
		}
		final List hashes = new ArrayList(hashToBytes.keySet());
		final List missing = checkMissingBlobs(hashes);
		int uploaded = 0;
		for (int i = 0; i < missing.size(); i++) {
			final String hash = (String) missing.get(i);
			uploadBlob(hash, (byte[]) hashToBytes.get(hash));
			uploaded++;
		}
		final String headJson = request("GET", "/api/sync/head", null, requireToken(), null);
		final String parentId = extractNestedString(headJson, "head", "id");
		final StringBuilder body = new StringBuilder();
		body.append("{\"parentId\":");
		if (parentId == null || parentId.length() == 0) {
			body.append("null");
		}
		else {
			body.append('"').append(jsonEscape(parentId)).append('"');
		}
		body.append(",\"message\":\"").append(jsonEscape(message == null ? "" : message)).append("\",\"entries\":[");
		for (int i = 0; i < entries.size(); i++) {
			if (i > 0) {
				body.append(',');
			}
			body.append((String) entries.get(i));
		}
		body.append("]}");
		final String response = request("POST", "/api/sync/commits", body.toString(), requireToken(),
		        "application/json");
		final String commitId = extractNestedString(response, "commit", "id");
		final String countStr = extractNestedString(response, "commit", "entryCount");
		int entryCount = entries.size();
		try {
			if (countStr != null) {
				entryCount = Integer.parseInt(countStr);
			}
		}
		catch (NumberFormatException ignore) {
		}
		return new SyncResult(commitId, entryCount, uploaded, 0);
	}

	/**
	 * Git-like incremental pull: paginate remote tree, download only missing blobs, materialize.
	 */
	public SyncResult pullCommit(final File localRoot) throws IOException {
		if (localRoot == null) {
			throw new IOException("Local sync root is required");
		}
		if (!localRoot.exists() && !localRoot.mkdirs()) {
			throw new IOException("Cannot create sync root: " + localRoot.getAbsolutePath());
		}
		final String headJson = request("GET", "/api/sync/head", null, requireToken(), null);
		final String commitId = extractNestedString(headJson, "head", "id");
		if (commitId == null || commitId.length() == 0) {
			return new SyncResult(null, 0, 0, 0);
		}
		final List remoteEntries = new ArrayList();
		String cursor = null;
		while (true) {
			String path = "/api/sync/tree?commit=" + URLEncoder.encode(commitId, "UTF-8") + "&limit=500";
			if (cursor != null && cursor.length() > 0) {
				path += "&cursor=" + URLEncoder.encode(cursor, "UTF-8");
			}
			final String pageJson = request("GET", path, null, requireToken(), null);
			final List page = extractTreeEntries(pageJson);
			remoteEntries.addAll(page);
			final String next = extractString(pageJson, "nextCursor");
			final String hasMore = extractString(pageJson, "hasMore");
			if (next == null || next.length() == 0 || "false".equals(hasMore) || page.isEmpty()) {
				break;
			}
			cursor = next;
		}
		final Set wanted = new HashSet();
		int downloaded = 0;
		for (int i = 0; i < remoteEntries.size(); i++) {
			final TreeEntry entry = (TreeEntry) remoteEntries.get(i);
			wanted.add(entry.path);
			final File target = new File(localRoot, entry.path.replace('/', File.separatorChar));
			if (target.isFile() && entry.blobHash.equals(sha256Hex(readFile(target)))) {
				continue;
			}
			final byte[] data = downloadBlob(entry.blobHash);
			final File parent = target.getParentFile();
			if (parent != null && !parent.exists() && !parent.mkdirs()) {
				throw new IOException("Cannot create directory: " + parent.getAbsolutePath());
			}
			writeFile(target, data);
			downloaded++;
		}
		// Remove local files not in remote tree (same skip rules as push collect).
		final List localFiles = new ArrayList();
		collectFiles(localRoot, localRoot, localFiles);
		for (int i = 0; i < localFiles.size(); i++) {
			final File file = (File) localFiles.get(i);
			final String rel = relativePath(localRoot, file).replace(File.separatorChar, '/');
			if (!wanted.contains(rel)) {
				file.delete();
			}
		}
		return new SyncResult(commitId, remoteEntries.size(), 0, downloaded);
	}

	private List checkMissingBlobs(final List hashes) throws IOException {
		final StringBuilder body = new StringBuilder("{\"hashes\":[");
		for (int i = 0; i < hashes.size(); i++) {
			if (i > 0) {
				body.append(',');
			}
			body.append('"').append(jsonEscape((String) hashes.get(i))).append('"');
		}
		body.append("]}");
		final String response = request("POST", "/api/sync/blobs/check", body.toString(), requireToken(),
		        "application/json");
		return extractStringArray(response, "missing");
	}

	private void uploadBlob(final String hash, final byte[] data) throws IOException {
		requestBytes("PUT", "/api/sync/blob/" + hash, data == null ? new byte[0] : data, requireToken(),
		        "application/octet-stream");
	}

	private byte[] downloadBlob(final String hash) throws IOException {
		return requestRaw("GET", "/api/sync/blob/" + hash, null, requireToken(), null);
	}

	private static String sha256Hex(final byte[] data) throws IOException {
		try {
			final MessageDigest md = MessageDigest.getInstance("SHA-256");
			final byte[] dig = md.digest(data == null ? new byte[0] : data);
			final StringBuilder sb = new StringBuilder(dig.length * 2);
			for (int i = 0; i < dig.length; i++) {
				sb.append(String.format("%02x", Integer.valueOf(dig[i] & 0xff)));
			}
			return sb.toString();
		}
		catch (Exception e) {
			throw new IOException("SHA-256 unavailable", e);
		}
	}

	private static List extractStringArray(final String json, final String field) {
		final List out = new ArrayList();
		if (json == null) {
			return out;
		}
		final String key = "\"" + field + "\"";
		int idx = json.indexOf(key);
		if (idx < 0) {
			return out;
		}
		idx = json.indexOf('[', idx);
		if (idx < 0) {
			return out;
		}
		int end = json.indexOf(']', idx);
		if (end < 0) {
			return out;
		}
		final String inner = json.substring(idx + 1, end);
		int q = 0;
		while (q < inner.length()) {
			final int a = inner.indexOf('"', q);
			if (a < 0) {
				break;
			}
			final StringBuilder sb = new StringBuilder();
			int p = a + 1;
			while (p < inner.length()) {
				final char c = inner.charAt(p++);
				if (c == '\\' && p < inner.length()) {
					sb.append(inner.charAt(p++));
				}
				else if (c == '"') {
					break;
				}
				else {
					sb.append(c);
				}
			}
			out.add(sb.toString());
			q = p;
		}
		return out;
	}

	private static List extractTreeEntries(final String json) {
		final List out = new ArrayList();
		if (json == null) {
			return out;
		}
		int idx = 0;
		while (true) {
			idx = json.indexOf("\"path\"", idx);
			if (idx < 0) {
				break;
			}
			final String path = extractString(json.substring(idx), "path");
			final String blob = extractString(json.substring(idx), "blobHash");
			final String sizeStr = extractString(json.substring(idx), "size");
			idx += 6;
			if (path == null || blob == null) {
				continue;
			}
			int size = 0;
			try {
				size = Integer.parseInt(sizeStr);
			}
			catch (Exception ignore) {
			}
			out.add(new TreeEntry(path, blob, size));
		}
		return out;
	}

	private static final class TreeEntry {
		final String path;
		final String blobHash;
		final int size;

		TreeEntry(final String path, final String blobHash, final int size) {
			this.path = path;
			this.blobHash = blobHash;
			this.size = size;
		}
	}

	public static final class SyncResult {
		public final String commitId;
		public final int entryCount;
		public final int blobsUploaded;
		public final int blobsDownloaded;

		public SyncResult(final String commitId, final int entryCount, final int blobsUploaded,
		        final int blobsDownloaded) {
			this.commitId = commitId;
			this.entryCount = entryCount;
			this.blobsUploaded = blobsUploaded;
			this.blobsDownloaded = blobsDownloaded;
		}
	}

	public static String currentToken() {
		final String token = ResourceController.getResourceController().getProperty(PROP_TOKEN, "");
		return token == null ? "" : token.trim();
	}

	public static boolean isSignedIn() {
		return currentToken().length() > 0;
	}

	public static String currentUsername() {
		final String v = ResourceController.getResourceController().getProperty(PROP_USERNAME, "");
		return v == null ? "" : v.trim();
	}

	public static void clearSession() {
		final ResourceController rc = ResourceController.getResourceController();
		rc.setProperty(PROP_TOKEN, "");
		rc.setProperty(PROP_USERNAME, "");
		rc.setProperty(PROP_EMAIL, "");
		rc.setProperty(PROP_USER_ID, "");
	}

	public static void persistApiBase(final String apiBase) {
		if (apiBase == null) {
			return;
		}
		ResourceController.getResourceController().setProperty(PROP_API_BASE, trimSlash(apiBase.trim()));
	}

	private static void persistSession(final String token, final String username, final String email,
	        final String userId) {
		final ResourceController rc = ResourceController.getResourceController();
		rc.setProperty(PROP_TOKEN, token == null ? "" : token);
		rc.setProperty(PROP_USERNAME, username == null ? "" : username);
		rc.setProperty(PROP_EMAIL, email == null ? "" : email);
		rc.setProperty(PROP_USER_ID, userId == null ? "" : userId);
	}

	private String requireToken() throws IOException {
		final String token = currentToken();
		if (token.length() == 0) {
			throw new IOException("Not signed in");
		}
		return token;
	}

	private String request(final String method, final String path, final String jsonBody, final String token,
	        final String contentType) throws IOException {
		final byte[] body = jsonBody == null ? null : jsonBody.getBytes(UTF8);
		final byte[] raw = requestRaw(method, path, body, token, contentType);
		return new String(raw, UTF8);
	}

	private void requestBytes(final String method, final String path, final byte[] body, final String token,
	        final String contentType) throws IOException {
		requestRaw(method, path, body, token, contentType);
	}

	private byte[] requestRaw(final String method, final String path, final byte[] body, final String token,
	        final String contentType) throws IOException {
		final URL url = new URL(apiBase + path);
		final HttpURLConnection conn = (HttpURLConnection) url.openConnection();
		conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
		conn.setReadTimeout(READ_TIMEOUT_MS);
		conn.setRequestMethod(method);
		conn.setRequestProperty("Accept", "application/json, application/octet-stream, */*");
		if (token != null && token.length() > 0) {
			conn.setRequestProperty("Authorization", "Bearer " + token);
		}
		if (body != null) {
			conn.setDoOutput(true);
			conn.setRequestProperty("Content-Type", contentType == null ? "application/octet-stream" : contentType);
			conn.setRequestProperty("Content-Length", String.valueOf(body.length));
			final OutputStream out = conn.getOutputStream();
			try {
				out.write(body);
			}
			finally {
				out.close();
			}
		}
		final int code = conn.getResponseCode();
		final InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
		final byte[] raw = readAll(stream);
		if (code >= 400) {
			final String text = new String(raw == null ? new byte[0] : raw, UTF8);
			throw new IOException(extractMessage(text, "HTTP " + code));
		}
		return raw == null ? new byte[0] : raw;
	}

	private static byte[] readAll(final InputStream in) throws IOException {
		if (in == null) {
			return new byte[0];
		}
		final ByteArrayOutputStream buf = new ByteArrayOutputStream();
		final byte[] chunk = new byte[8192];
		int n;
		try {
			while ((n = in.read(chunk)) >= 0) {
				buf.write(chunk, 0, n);
			}
		}
		finally {
			in.close();
		}
		return buf.toByteArray();
	}

	private static byte[] readFile(final File file) throws IOException {
		final FileInputStream in = new FileInputStream(file);
		try {
			return readAll(in);
		}
		finally {
			in.close();
		}
	}

	private static void writeFile(final File file, final byte[] data) throws IOException {
		final FileOutputStream out = new FileOutputStream(file);
		try {
			out.write(data == null ? new byte[0] : data);
		}
		finally {
			out.close();
		}
	}

	private static void collectFiles(final File root, final File dir, final List out) {
		final File[] children = dir.listFiles();
		if (children == null) {
			return;
		}
		for (int i = 0; i < children.length; i++) {
			final File child = children[i];
			final String name = child.getName();
			if (shouldSkipDir(name) && child.isDirectory()) {
				continue;
			}
			if (child.isDirectory()) {
				collectFiles(root, child, out);
			}
			else if (child.isFile() && !shouldSkipFile(name)) {
				out.add(child);
			}
		}
	}

	private static boolean shouldSkipDir(final String name) {
		return ".git".equals(name) || "_data".equals(name) || ".data".equals(name) || ".Twigmark".equals(name)
		        || "__MACOSX".equals(name);
	}

	private static boolean shouldSkipFile(final String name) {
		final String lower = name.toLowerCase();
		return lower.endsWith(".tmp") || lower.endsWith(".part") || lower.endsWith(".swp") || name.endsWith("~")
		        || ".DS_Store".equals(name) || "Thumbs.db".equals(name);
	}

	private static String relativePath(final File root, final File file) throws IOException {
		final String rootPath = root.getCanonicalPath();
		final String filePath = file.getCanonicalPath();
		if (!filePath.startsWith(rootPath)) {
			throw new IOException("File outside sync root: " + filePath);
		}
		String rel = filePath.substring(rootPath.length());
		while (rel.startsWith(File.separator)) {
			rel = rel.substring(1);
		}
		return rel.replace(File.separatorChar, '/');
	}

	static String sanitizeRelativePath(final String relativePath) throws IOException {
		if (relativePath == null || relativePath.trim().length() == 0) {
			throw new IOException("Missing file path");
		}
		String path = relativePath.trim().replace('\\', '/');
		while (path.startsWith("/")) {
			path = path.substring(1);
		}
		if (path.length() == 0 || path.equals(".") || path.indexOf("..") >= 0) {
			throw new IOException("Invalid relative path");
		}
		final String[] parts = path.split("/");
		final StringBuilder sb = new StringBuilder();
		for (int i = 0; i < parts.length; i++) {
			final String part = parts[i];
			if (part.length() == 0 || part.equals(".")) {
				continue;
			}
			if (part.equals("..") || !part.matches("^[A-Za-z0-9._\\- \\u4e00-\\u9fff]+$")) {
				throw new IOException("Invalid path segment: " + part);
			}
			if (sb.length() > 0) {
				sb.append('/');
			}
			sb.append(part);
		}
		if (sb.length() == 0) {
			throw new IOException("Invalid relative path");
		}
		return sb.toString();
	}

	private static String encodePath(final String relativePath) throws IOException {
		try {
			final String[] parts = relativePath.split("/");
			final StringBuilder sb = new StringBuilder();
			for (int i = 0; i < parts.length; i++) {
				if (i > 0) {
					sb.append('/');
				}
				sb.append(URLEncoder.encode(parts[i], "UTF-8").replace("+", "%20"));
			}
			return sb.toString();
		}
		catch (Exception e) {
			throw new IOException("Cannot encode path: " + relativePath, e);
		}
	}

	private static List extractPathList(final String json) {
		final List paths = new ArrayList();
		if (json == null) {
			return paths;
		}
		int idx = 0;
		while (true) {
			idx = json.indexOf("\"path\"", idx);
			if (idx < 0) {
				break;
			}
			idx += 6;
			final int colon = json.indexOf(':', idx);
			if (colon < 0) {
				break;
			}
			int q = json.indexOf('"', colon + 1);
			if (q < 0) {
				break;
			}
			final StringBuilder sb = new StringBuilder();
			q++;
			while (q < json.length()) {
				final char c = json.charAt(q++);
				if (c == '\\' && q < json.length()) {
					sb.append(json.charAt(q++));
				}
				else if (c == '"') {
					break;
				}
				else {
					sb.append(c);
				}
			}
			if (sb.length() > 0) {
				paths.add(sb.toString());
			}
		}
		return paths;
	}

	private static String trimSlash(final String value) {
		if (value == null) {
			return "";
		}
		String v = value.trim();
		while (v.endsWith("/")) {
			v = v.substring(0, v.length() - 1);
		}
		return v;
	}

	private static String jsonEscape(final String value) {
		if (value == null) {
			return "";
		}
		final StringBuilder sb = new StringBuilder(value.length() + 8);
		for (int i = 0; i < value.length(); i++) {
			final char c = value.charAt(i);
			switch (c) {
			case '\\':
				sb.append("\\\\");
				break;
			case '"':
				sb.append("\\\"");
				break;
			case '\n':
				sb.append("\\n");
				break;
			case '\r':
				sb.append("\\r");
				break;
			case '\t':
				sb.append("\\t");
				break;
			default:
				if (c < 0x20) {
					sb.append(String.format("\\u%04x", Integer.valueOf(c)));
				}
				else {
					sb.append(c);
				}
			}
		}
		return sb.toString();
	}

	private static String extractMessage(final String json, final String fallback) {
		final String message = extractString(json, "message");
		if (message != null && message.length() > 0) {
			return message;
		}
		return fallback;
	}

	private static String extractNestedString(final String json, final String objectName, final String field) {
		if (json == null) {
			return null;
		}
		final int obj = json.indexOf("\"" + objectName + "\"");
		if (obj < 0) {
			return null;
		}
		final int brace = json.indexOf('{', obj);
		if (brace < 0) {
			return null;
		}
		int depth = 0;
		int end = -1;
		for (int i = brace; i < json.length(); i++) {
			final char c = json.charAt(i);
			if (c == '{') {
				depth++;
			}
			else if (c == '}') {
				depth--;
				if (depth == 0) {
					end = i + 1;
					break;
				}
			}
		}
		if (end < 0) {
			return null;
		}
		return extractString(json.substring(brace, end), field);
	}

	private static String extractString(final String json, final String field) {
		if (json == null || field == null) {
			return null;
		}
		final String key = "\"" + field + "\"";
		int idx = json.indexOf(key);
		if (idx < 0) {
			return null;
		}
		idx = json.indexOf(':', idx + key.length());
		if (idx < 0) {
			return null;
		}
		idx++;
		while (idx < json.length() && Character.isWhitespace(json.charAt(idx))) {
			idx++;
		}
		if (idx >= json.length()) {
			return null;
		}
		if (json.charAt(idx) == '"') {
			final StringBuilder sb = new StringBuilder();
			idx++;
			while (idx < json.length()) {
				final char c = json.charAt(idx++);
				if (c == '\\' && idx < json.length()) {
					sb.append(json.charAt(idx++));
				}
				else if (c == '"') {
					break;
				}
				else {
					sb.append(c);
				}
			}
			return sb.toString();
		}
		final int start = idx;
		while (idx < json.length()) {
			final char c = json.charAt(idx);
			if (c == ',' || c == '}' || Character.isWhitespace(c)) {
				break;
			}
			idx++;
		}
		return json.substring(start, idx);
	}

	public static final class AuthResult {
		public final String token;
		public final String username;
		public final String email;
		public final String userId;

		public AuthResult(final String token, final String username, final String email, final String userId) {
			this.token = token;
			this.username = username;
			this.email = email;
			this.userId = userId;
		}
	}
}
