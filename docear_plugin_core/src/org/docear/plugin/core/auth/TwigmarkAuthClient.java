package org.docear.plugin.core.auth;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.freeplane.core.resources.ResourceController;
import org.freeplane.core.util.FileWriteUnlock;
import org.freeplane.core.util.MindMapDataRootResolver;
import org.freeplane.features.help.MindMapCompareDialog;
import org.freeplane.features.help.MindMapThreeWayMerge;
import org.freeplane.features.help.SyncFileRestore;
import org.freeplane.plugin.workspace.features.colors.WorkspaceStyleReload;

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
	private static Map committedHashes;
	private static String committedHead = "";
	private static long committedAt;
	private static final List lastKeptPaths = new ArrayList();

	private static final int CONNECT_TIMEOUT_MS = 15000;
	private static final int READ_TIMEOUT_MS = 120000;
	private static final int BLOB_CHECK_BATCH = 500;
	private static final long MAX_SYNC_FILE_BYTES = 80L * 1024L * 1024L;
	private static final Charset UTF8 = Charset.forName("UTF-8");
	private static final Object SESSION_LOCK = new Object();
	private static boolean accountFileLoaded;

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
		return pushCommit(localRoot, message, null);
	}

	public SyncResult pushCommit(final File localRoot, final String message, final SyncProgress progress)
	        throws IOException {
		if (localRoot == null || !localRoot.isDirectory()) {
			throw new IOException("Local sync root is not a directory");
		}
		SharedConfigSync.export(localRoot);
		SharedConfigSync.publishLiveShared(localRoot);
		final List files = new ArrayList();
		collectFiles(localRoot, localRoot, files);
		report(progress, "scan", 0, files.size(), "");
		final List entries = new ArrayList();
		final Map hashToFile = new HashMap();
		int skipped = 0;
		for (int i = 0; i < files.size(); i++) {
			final File file = (File) files.get(i);
			final String rel = sanitizeRelativePath(relativePath(localRoot, file));
			report(progress, "scan", i + 1, files.size(), rel);
			if (file.length() > MAX_SYNC_FILE_BYTES) {
				skipped++;
				continue;
			}
			String hash;
			long size = file.length();
			try {
				hash = sha256File(file);
				final File unchanged = unchangedMapBlob(file, rel, hash);
				if (unchanged != null) {
					hash = sha256File(unchanged);
					size = unchanged.length();
					hashToFile.put(hash, unchanged);
				}
			}
			catch (IOException ex) {
				skipped++;
				continue;
			}
			if (!hashToFile.containsKey(hash)) {
				hashToFile.put(hash, file);
			}
			final StringBuilder entry = new StringBuilder();
			entry.append("{\"path\":\"").append(jsonEscape(rel)).append("\",\"blobHash\":\"")
			        .append(hash).append("\",\"size\":").append(size).append('}');
			entries.add(entry.toString());
		}
		final List hashes = new ArrayList(hashToFile.keySet());
		final List missing = checkMissingBlobs(hashes);
		int uploaded = 0;
		report(progress, "upload", 0, missing.size(), "");
		for (int i = 0; i < missing.size(); i++) {
			final String hash = (String) missing.get(i);
			final File file = (File) hashToFile.get(hash);
			report(progress, "upload", i + 1, missing.size(), file == null ? "" : file.getName());
			uploadBlob(hash, readFile(file));
			uploaded++;
		}
		report(progress, "commit", files.size(), files.size(), "");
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
		rememberBaseFromFiles(commitId, localRoot, files);
		return new SyncResult(commitId, entryCount, uploaded, 0, skipped);
	}

	/**
	 * Git-like incremental pull: paginate remote tree, download only missing blobs, materialize.
	 */
	public SyncResult pullCommit(final File localRoot) throws IOException {
		return pullCommit(localRoot, null);
	}

	public SyncResult pullCommit(final File localRoot, final SyncProgress progress) throws IOException {
		if (localRoot == null) {
			throw new IOException("Local sync root is required");
		}
		if (!localRoot.exists() && !localRoot.mkdirs()) {
			throw new IOException("Cannot create sync root: " + localRoot.getAbsolutePath());
		}
		SharedConfigSync.export(localRoot);
		SharedConfigSync.publishLiveShared(localRoot);
		report(progress, "pull", 0, 0, "");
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
		boolean styleUpdated = false;
		boolean sharedUpdated = false;
		final TwigmarkSyncIgnore ignore = TwigmarkSyncIgnore.load(localRoot);
		report(progress, "download", 0, remoteEntries.size(), "");
		for (int i = 0; i < remoteEntries.size(); i++) {
			final TreeEntry entry = (TreeEntry) remoteEntries.get(i);
			if (TwigmarkSyncIgnore.FILE_NAME.equals(entry.path) || ignore.excludes(entry.path, false)
			        || SharedConfigSync.isLocalOnlyPath(entry.path)
			        || skipDamagedLibraryPath(localRoot, entry.path)) {
				continue;
			}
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
			if (isLiveStylePath(entry.path)) {
				styleUpdated = true;
			}
			if (SharedConfigSync.isSyncedPath(entry.path)) {
				sharedUpdated = true;
			}
			if (downloaded % 5 == 0) {
				report(progress, "download", downloaded, remoteEntries.size(), entry.path);
			}
		}
		report(progress, "download", downloaded, remoteEntries.size(), "");
		if (styleUpdated || sharedUpdated) {
			SharedConfigSync.applyDownloadedShared(localRoot);
		}
		if (styleUpdated) {
			WorkspaceStyleReload.schedule();
		}
		if (sharedUpdated) {
			SharedConfigSync.apply(localRoot);
		}
		// Remove local files not in remote tree (same skip rules as push collect).
		final List localFiles = new ArrayList();
		collectFiles(localRoot, localRoot, localFiles);
		for (int i = 0; i < localFiles.size(); i++) {
			final File file = (File) localFiles.get(i);
			final String rel = relativePath(localRoot, file).replace(File.separatorChar, '/');
			if (!wanted.contains(rel) && !isSharedConfigPath(rel)) {
				file.delete();
			}
		}
		rememberBaseFromTree(commitId, remoteEntries);
		return new SyncResult(commitId, remoteEntries.size(), 0, downloaded);
	}

	/** Current server commit id, or an empty string when the account has no commit yet. */
	public String fetchHeadId() throws IOException {
		return fetchHead().id;
	}

	/** HEAD plus how many commits the server is keeping for this account. */
	public HeadState fetchHead() throws IOException {
		final String headJson = request("GET", "/api/sync/head", null, requireToken(), null);
		TwigmarkLastContact.rememberNow();
		final String commitId = extractNestedString(headJson, "head", "id");
		int commitCount = -1;
		final String rawCount = extractString(headJson, "commitCount");
		if (rawCount != null && rawCount.length() > 0 && !"null".equals(rawCount)) {
			try {
				commitCount = Integer.parseInt(rawCount);
			}
			catch (NumberFormatException ignore) {
				commitCount = -1;
			}
		}
		int revision = 0;
		int checkpointRevision = 0;
		final String rawRevision = extractString(headJson, "revision");
		final String rawCheckpoint = extractString(headJson, "checkpointRevision");
		try {
			if (rawRevision != null && rawRevision.length() > 0) {
				revision = Integer.parseInt(rawRevision);
			}
		}
		catch (NumberFormatException ignore) {
			revision = 0;
		}
		try {
			if (rawCheckpoint != null && rawCheckpoint.length() > 0) {
				checkpointRevision = Integer.parseInt(rawCheckpoint);
			}
		}
		catch (NumberFormatException ignore) {
			checkpointRevision = 0;
		}
		return new HeadState(commitId == null ? "" : commitId, commitCount, revision, checkpointRevision,
		        rawRevision != null);
	}

	/**
	 * Write the last committed bytes of one relative path to a temp file.
	 * Returns null when that path is not in the current server tree.
	 */
	public File materializeCommitted(final String relativePath) throws IOException {
		if (relativePath == null || relativePath.length() == 0) {
			return null;
		}
		final String wanted = relativePath.replace('\\', '/');
		final String hash = lookupCommittedHash(wanted);
		if (hash == null || hash.length() == 0) {
			return null;
		}
		final byte[] data = downloadBlob(hash);
		String suffix = ".bin";
		final int dot = wanted.lastIndexOf('.');
		if (dot >= 0 && wanted.length() - dot <= 10 && wanted.indexOf('/', dot) < 0) {
			suffix = wanted.substring(dot);
		}
		final File tmp = File.createTempFile("twigmark-base-", suffix);
		tmp.deleteOnExit();
		writeFile(tmp, data);
		return tmp;
	}

	private String lookupCommittedHash(final String wanted) throws IOException {
		synchronized (TwigmarkAuthClient.class) {
			final String head = fetchHeadId();
			final long now = System.currentTimeMillis();
			if (committedHashes == null || !head.equals(committedHead) || now - committedAt > 15000L) {
				committedHashes = loadCurrentIndex(head);
				committedHead = head;
				committedAt = now;
			}
			final Object hash = committedHashes.get(wanted);
			return hash == null ? null : String.valueOf(hash);
		}
	}

	private Map loadCommittedIndex(final String commitId) throws IOException {
		final Map index = new HashMap();
		String cursor = null;
		while (true) {
			String path = "/api/sync/tree?commit=" + URLEncoder.encode(commitId, "UTF-8") + "&limit=500";
			if (cursor != null && cursor.length() > 0) {
				path += "&cursor=" + URLEncoder.encode(cursor, "UTF-8");
			}
			final String pageJson = request("GET", path, null, requireToken(), null);
			final List page = extractTreeEntries(pageJson);
			for (int i = 0; i < page.size(); i++) {
				final TreeEntry entry = (TreeEntry) page.get(i);
				index.put(entry.path, entry.blobHash);
			}
			final String next = extractString(pageJson, "nextCursor");
			final String hasMore = extractString(pageJson, "hasMore");
			if (next == null || next.length() == 0 || "false".equals(hasMore) || page.isEmpty()) {
				break;
			}
			cursor = next;
		}
		return index;
	}

	/**
	 * Bring the server tree down without wiping local work.
	 * Missing files are downloaded, unless that path was in the last snapshot and
	 * the local file is gone. That absence is a local delete or move, and pulling
	 * the server copy back would undo it. Files unchanged since the last snapshot
	 * take the server copy. Files edited locally are left in place. Nothing already
	 * on disk is deleted.
	 */
	public SyncResult mergePull(final File localRoot, final SyncProgress progress) throws IOException {
		if (localRoot == null) {
			throw new IOException("Local sync root is required");
		}
		if (!localRoot.exists() && !localRoot.mkdirs()) {
			throw new IOException("Cannot create sync root: " + localRoot.getAbsolutePath());
		}
		SharedConfigSync.export(localRoot);
		SharedConfigSync.publishLiveShared(localRoot);
		report(progress, "pull", 0, 0, "");
		final HeadState head = fetchHead();
		final String commitId = head.id;
		if ((commitId == null || commitId.length() == 0) && head.revision <= 0) {
			return new SyncResult(null, 0, 0, 0, 0, 0);
		}
		if (head.live && head.revision > 0 && head.revision == TwigmarkSyncSnapshot.lastRevision()) {
			return new SyncResult(commitId, 0, 0, 0, 0, 0);
		}
		synchronized (lastKeptPaths) {
			lastKeptPaths.clear();
		}
		final List remoteEntries = fetchTree(head.live, commitId);
		final Map baseline = TwigmarkSyncSnapshot.fingerprints();
		final String baseCommit = TwigmarkSyncSnapshot.lastCommitId();
		Map baseHashes = null;
		final List updated = new ArrayList();
		int downloaded = 0;
		int kept = 0;
		boolean styleUpdated = false;
		boolean sharedUpdated = false;
		final TwigmarkSyncIgnore ignore = TwigmarkSyncIgnore.load(localRoot);
		report(progress, "check", 0, remoteEntries.size(), "");
		for (int i = 0; i < remoteEntries.size(); i++) {
			final TreeEntry entry = (TreeEntry) remoteEntries.get(i);
			if (TwigmarkSyncIgnore.FILE_NAME.equals(entry.path) || ignore.excludes(entry.path, false)
			        || SharedConfigSync.isLocalOnlyPath(entry.path)
			        || skipDamagedLibraryPath(localRoot, entry.path)) {
				continue;
			}
			report(progress, "check", i + 1, remoteEntries.size(), entry.path);
			final File target = new File(localRoot, entry.path.replace('/', File.separatorChar));
			final boolean mindMap = entry.path.toLowerCase().endsWith(".mm");
			if (!target.isFile()) {
				if (baseline.containsKey(entry.path)) {
					// Moved or deleted locally after the last sync. Do not recreate the old path.
					continue;
				}
				writeDownloaded(target, entry.blobHash);
				updated.add(target);
				downloaded++;
				if (isLiveStylePath(entry.path)) {
					styleUpdated = true;
				}
				if (SharedConfigSync.isSyncedPath(entry.path)) {
					sharedUpdated = true;
				}
				continue;
			}
			final String fingerprint = target.length() + ":" + target.lastModified();
			final String baseHash = TwigmarkSyncSnapshot.baseHash(baseCommit, entry.path);
			if (fingerprint.equals(baseline.get(entry.path)) && entry.blobHash.equals(baseHash)) {
				updated.add(target);
				continue;
			}
			if (fingerprint.equals(baseline.get(entry.path)) && baseHash != null && baseHash.length() > 0
			        && !entry.blobHash.equals(baseHash)) {
				// Local bytes are still the last synced copy. Take the server file without hashing.
				writeDownloaded(target, entry.blobHash);
				updated.add(target);
				downloaded++;
				if (isLiveStylePath(entry.path)) {
					styleUpdated = true;
				}
				if (SharedConfigSync.isSyncedPath(entry.path)) {
					sharedUpdated = true;
				}
				continue;
			}
			if (mindMap) {
				try {
					SyncFileRestore.saveIfOpen(target);
				}
				catch (Exception ignored) {
				}
			}
			final String localHash;
			try {
				localHash = sha256File(target);
			}
			catch (IOException ex) {
				kept++;
				rememberKept(entry.path);
				continue;
			}
			if (entry.blobHash.equals(localHash)) {
				updated.add(target);
				continue;
			}
			if (mindMap && sameNodes(target, entry.blobHash)) {
				// Nodes already match the server. Timestamp or formatting differences are not a local edit.
				updated.add(target);
				continue;
			}
			final boolean untouched = fingerprint.equals(baseline.get(entry.path))
			        || (mindMap && unchangedSinceBase(target, entry.path, baseCommit));
			if (untouched) {
				writeDownloaded(target, entry.blobHash);
				updated.add(target);
				downloaded++;
				if (isLiveStylePath(entry.path)) {
					styleUpdated = true;
				}
				if (SharedConfigSync.isSyncedPath(entry.path)) {
					sharedUpdated = true;
				}
			}
			else if (mindMap) {
				if (baseHashes == null) {
					baseHashes = baseCommit.length() == 0 ? new HashMap() : loadCurrentIndex(baseCommit);
				}
				final int merged = tryMergeMap(target, entry, baseCommit, baseHashes);
				if (merged > 0) {
					downloaded++;
				}
				else if (merged == 0) {
					// Local copy was already chosen for this server version. Leave it for publish.
				}
				else {
					kept++;
					rememberKept(entry.path);
				}
			}
			else {
				kept++;
				rememberKept(entry.path);
			}
		}
		if (styleUpdated || sharedUpdated) {
			SharedConfigSync.applyDownloadedShared(localRoot);
		}
		if (styleUpdated) {
			WorkspaceStyleReload.schedule();
		}
		if (sharedUpdated) {
			SharedConfigSync.apply(localRoot);
		}
		TwigmarkSyncSnapshot.applyMerge(localRoot, commitId == null ? "" : commitId, updated);
		rememberBaseFromTree(commitId == null ? "" : commitId, remoteEntries);
		if (head.live) {
			TwigmarkSyncSnapshot.rememberRevision(head.revision);
		}
		invalidateCommittedIndex();
		return new SyncResult(commitId, remoteEntries.size(), 0, downloaded, 0, kept);
	}

	/**
	 * Upload only files whose size or time changed since the last sync.
	 * This bumps the live revision. It does not create a history version.
	 */
	public SyncResult publishLive(final File localRoot, final boolean includeKept, final SyncProgress progress)
	        throws IOException {
		return publishLive(localRoot, includeKept, progress, 0);
	}

	private SyncResult publishLive(final File localRoot, final boolean includeKept, final SyncProgress progress,
	        final int attempt) throws IOException {
		if (localRoot == null || !localRoot.isDirectory()) {
			throw new IOException("Local sync root is not a directory");
		}
		SharedConfigSync.export(localRoot);
		SharedConfigSync.publishLiveShared(localRoot);
		final HeadState head = fetchHead();
		if (!head.live) {
			throw new IOException("服务器还不支持即时同步");
		}
		if (head.revision != TwigmarkSyncSnapshot.lastRevision()) {
			mergePull(localRoot, progress);
		}
		final Map liveHashes = liveHashIndex();
		final Map current = new HashMap();
		final List files = listSyncFiles(localRoot);
		for (int i = 0; i < files.size(); i++) {
			final File file = (File) files.get(i);
			final String rel = syncRelativePath(localRoot, file);
			if (skipDamagedLibraryPath(localRoot, rel)) {
				continue;
			}
			current.put(rel, file);
		}
		final List changes = new ArrayList();
		final Map hashToFile = new HashMap();
		final List syncedFiles = new ArrayList();
		final List deleted = new ArrayList();
		final String commitId = TwigmarkSyncSnapshot.lastCommitId();
		int skipped = 0;
		report(progress, "scan", 0, current.size(), "");
		final Iterator currentIt = current.entrySet().iterator();
		while (currentIt.hasNext()) {
			final Map.Entry item = (Map.Entry) currentIt.next();
			final String rel = String.valueOf(item.getKey());
			final File file = (File) item.getValue();
			if (skipDamagedLibraryPath(localRoot, rel)) {
				continue;
			}
			if (!includeKept && wasKept(rel)) {
				skipped++;
				continue;
			}
			if (file.length() > MAX_SYNC_FILE_BYTES) {
				skipped++;
				continue;
			}
			final String hash = TwigmarkSyncSnapshot.cachedHash(localRoot, file);
			if (hash == null) {
				skipped++;
				continue;
			}
			final Object remote = liveHashes.get(rel);
			if (remote != null && hash.equals(String.valueOf(remote))) {
				syncedFiles.add(file);
				continue;
			}
			if (!hashToFile.containsKey(hash)) {
				hashToFile.put(hash, file);
			}
			changes.add("{\"path\":\"" + jsonEscape(rel) + "\",\"blobHash\":\"" + hash + "\",\"size\":" + file.length()
			        + "}");
			syncedFiles.add(file);
		}
		final Iterator liveIt = liveHashes.keySet().iterator();
		while (liveIt.hasNext()) {
			final String rel = String.valueOf(liveIt.next());
			if (!current.containsKey(rel)) {
				if (!includeKept && wasKept(rel)) {
					skipped++;
					continue;
				}
				changes.add("{\"path\":\"" + jsonEscape(rel) + "\",\"deleted\":true}");
				deleted.add(rel);
			}
		}
		if (!syncedFiles.isEmpty() && changes.isEmpty()) {
			TwigmarkSyncSnapshot.markSynced(localRoot, syncedFiles, null);
			return new SyncResult(commitId, 0, 0, 0, skipped, 0);
		}
		if (changes.isEmpty()) {
			return new SyncResult(commitId, 0, 0, 0, skipped, 0);
		}
		final List hashes = new ArrayList(hashToFile.keySet());
		final List missing = hashes.isEmpty() ? new ArrayList() : checkMissingBlobs(hashes);
		int uploaded = 0;
		report(progress, "upload", 0, missing.size(), "");
		for (int i = 0; i < missing.size(); i++) {
			final String hash = (String) missing.get(i);
			final File file = (File) hashToFile.get(hash);
			report(progress, "upload", i + 1, missing.size(), file == null ? "" : file.getName());
			uploadBlob(hash, readFile(file));
			uploaded++;
		}
		int revision;
		try {
			revision = postLive(changes);
		}
		catch (IOException ex) {
			final String message = ex.getMessage() == null ? "" : ex.getMessage();
			if (attempt > 0 || message.indexOf("需要重新发布改动") < 0) {
				throw ex;
			}
			return publishLive(localRoot, includeKept, progress, attempt + 1);
		}
		TwigmarkSyncSnapshot.markSynced(localRoot, syncedFiles, deleted);
		final Map patched = new HashMap();
		for (int i = 0; i < syncedFiles.size(); i++) {
			final File file = (File) syncedFiles.get(i);
			try {
				patched.put(syncRelativePath(localRoot, file), sha256File(file));
			}
			catch (Exception ignored) {
			}
		}
		if (commitId.length() > 0) {
			TwigmarkSyncSnapshot.patchBase(commitId, patched, deleted);
		}
		TwigmarkSyncSnapshot.rememberRevision(revision);
		invalidateCommittedIndex();
		return new SyncResult(commitId, changes.size(), uploaded, 0, skipped, 0);
	}

	/** Freeze the current live tree as one history version. The library is not hashed again. */
	public SyncResult checkpoint(final String message) throws IOException {
		final HeadState head = fetchHead();
		if (!head.live) {
			throw new IOException("服务器还不支持即时同步");
		}
		if (head.revision == head.checkpointRevision && head.id.length() > 0) {
			return new SyncResult(head.id, 0, 0, 0);
		}
		final String body = "{\"message\":\"" + jsonEscape(message == null ? "" : message) + "\"}";
		final String response = request("POST", "/api/sync/checkpoint", body, requireToken(), "application/json");
		final String commitId = extractNestedString(response, "commit", "id");
		final String nextId = commitId == null || commitId.length() == 0 ? head.id : commitId;
		final String previous = TwigmarkSyncSnapshot.lastCommitId();
		TwigmarkSyncSnapshot.rememberCommit(nextId);
		if (previous.length() > 0 && nextId.length() > 0 && !previous.equals(nextId)) {
			TwigmarkSyncSnapshot.retargetBase(previous, nextId);
		}
		TwigmarkSyncSnapshot.rememberVersionFromLocal(MindMapDataRootResolver.getWorkingDirectory(), nextId);
		invalidateCommittedIndex();
		return new SyncResult(nextId, 0, 0, 0);
	}

	private int postLive(final List changes) throws IOException {
		IOException last = null;
		for (int attempt = 0; attempt < 2; attempt++) {
			final int base = TwigmarkSyncSnapshot.lastRevision();
			final StringBuilder body = new StringBuilder();
			body.append("{\"baseRevision\":").append(base).append(",\"changes\":[");
			for (int i = 0; i < changes.size(); i++) {
				if (i > 0) {
					body.append(',');
				}
				body.append((String) changes.get(i));
			}
			body.append("]}");
			try {
				final String response = request("POST", "/api/sync/live", body.toString(), requireToken(),
				        "application/json");
				final String raw = extractString(response, "revision");
				return raw == null ? base + 1 : Integer.parseInt(raw);
			}
			catch (IOException ex) {
				last = ex;
				final String message = ex.getMessage() == null ? "" : ex.getMessage();
				if (attempt == 0 && (message.indexOf("当前内容编号") >= 0 || message.indexOf("revision") >= 0)) {
					final File root = MindMapDataRootResolver.getWorkingDirectory();
					mergePull(root, null);
					throw new IOException("服务器内容已更新，需要重新发布改动");
				}
				throw ex;
			}
			catch (NumberFormatException ex) {
				throw new IOException("服务器没有返回内容编号");
			}
		}
		throw last == null ? new IOException("即时同步失败") : last;
	}

	private List fetchTree(final boolean live, final String commitId) throws IOException {
		final List remoteEntries = new ArrayList();
		String cursor = null;
		while (true) {
			String path;
			if (live) {
				path = "/api/sync/tree?live=1&limit=500";
			}
			else {
				path = "/api/sync/tree?commit=" + URLEncoder.encode(commitId == null ? "" : commitId, "UTF-8")
				        + "&limit=500";
			}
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
		return remoteEntries;
	}

	/** Paths whose local bytes differ from the server's current tree. */
	public java.util.Set unsyncedPaths(final File root) throws IOException {
		final java.util.Set unsynced = new HashSet();
		if (root == null || !root.isDirectory()) {
			return unsynced;
		}
		final Map liveHashes = liveHashIndex();
		final List files = listSyncFiles(root);
		final Map local = new HashMap();
		for (int i = 0; i < files.size(); i++) {
			final File file = (File) files.get(i);
			final String rel = syncRelativePath(root, file);
			local.put(rel, file);
			final String hash = TwigmarkSyncSnapshot.cachedHash(root, file);
			final Object remote = liveHashes.get(rel);
			if (hash == null || remote == null || !hash.equals(String.valueOf(remote))) {
				unsynced.add(rel);
			}
		}
		final Iterator liveIt = liveHashes.keySet().iterator();
		while (liveIt.hasNext()) {
			final String rel = String.valueOf(liveIt.next());
			if (!local.containsKey(rel)) {
				unsynced.add(rel);
			}
		}
		return unsynced;
	}

	private Map liveHashIndex() throws IOException {
		final List entries = fetchTree(true, "");
		final Map index = new HashMap();
		for (int i = 0; i < entries.size(); i++) {
			final TreeEntry entry = (TreeEntry) entries.get(i);
			if (entry != null && entry.path != null && entry.blobHash != null) {
				index.put(entry.path, entry.blobHash);
			}
		}
		return index;
	}

	private Map loadCurrentIndex(final String commitId) throws IOException {
		final HeadState head = fetchHead();
		final List entries = fetchTree(head.live, head.live ? head.id : commitId);
		final Map index = new HashMap();
		for (int i = 0; i < entries.size(); i++) {
			final TreeEntry entry = (TreeEntry) entries.get(i);
			index.put(entry.path, entry.blobHash);
		}
		return index;
	}

	private static void rememberKept(final String path) {
		synchronized (lastKeptPaths) {
			if (path != null && !lastKeptPaths.contains(path)) {
				lastKeptPaths.add(path);
			}
		}
	}

	private static boolean wasKept(final String path) {
		synchronized (lastKeptPaths) {
			return lastKeptPaths.contains(path);
		}
	}

	private static void invalidateCommittedIndex() {
		synchronized (TwigmarkAuthClient.class) {
			committedHashes = null;
			committedHead = "";
			committedAt = 0L;
		}
	}

	/**
	 * Both sides changed this map. Merge by node id against the last synced copy.
	 * A clean merge is written back. Nodes changed on both sides stay local until the user chooses.
	 * The merged file is not marked as already synced, so it still shows as uncommitted.
	 */
	private int tryMergeMap(final File target, final TreeEntry entry, final String baseCommit, final Map baseHashes) {
		File baseFile = null;
		File remoteFile = null;
		try {
			SyncFileRestore.saveIfOpen(target);
			remoteFile = File.createTempFile("twigmark-remote-", ".mm");
			remoteFile.deleteOnExit();
			saveBlob(entry.blobHash, remoteFile);
			if (MindMapThreeWayMerge.alreadyResolved(target, remoteFile)) {
				// Local file is the copy already kept for this server version.
				// It still has to be published. Do not treat it as an open conflict.
				return 0;
			}
			String baseHash = TwigmarkSyncSnapshot.baseHash(baseCommit, entry.path);
			if (baseHash == null || baseHash.length() == 0) {
				final Object stored = baseHashes.get(entry.path);
				baseHash = stored == null ? "" : String.valueOf(stored);
			}
			if (baseHash.length() == 0) {
				// No ancestor means every differing node would look like a conflict.
				// Keep the local map until a real base is available.
				return 0;
			}
			baseFile = File.createTempFile("twigmark-base-", ".mm");
			baseFile.deleteOnExit();
			saveBlob(baseHash, baseFile);
			final MindMapThreeWayMerge.Result result = MindMapThreeWayMerge.merge(baseFile, target, remoteFile, null);
			if (!result.conflicts.isEmpty()) {
				MindMapThreeWayMerge.rememberPending(new MindMapThreeWayMerge.PendingMerge(entry.path, target, baseFile,
				        remoteFile, result.conflicts));
				return 0;
			}
			if (result.xml == null || result.xml.length() == 0) {
				return -1;
			}
			SyncFileRestore.backup(target);
			SyncFileRestore.replace(target, result.xml.getBytes("UTF-8"));
			MindMapThreeWayMerge.markResolved(target, remoteFile);
			return 1;
		}
		catch (Exception ex) {
			return -1;
		}
	}

	private void rememberBaseFromTree(final String commitId, final List remoteEntries) {
		final Map hashes = new HashMap();
		if (remoteEntries != null) {
			for (int i = 0; i < remoteEntries.size(); i++) {
				final TreeEntry entry = (TreeEntry) remoteEntries.get(i);
				if (entry != null && entry.path != null && entry.blobHash != null) {
					hashes.put(entry.path, entry.blobHash);
				}
			}
		}
		TwigmarkSyncSnapshot.rememberBase(commitId, hashes);
	}

	private void rememberBaseFromFiles(final String commitId, final File localRoot, final List files) {
		final Map hashes = new HashMap();
		if (localRoot != null && files != null) {
			for (int i = 0; i < files.size(); i++) {
				final File file = (File) files.get(i);
				if (file == null || !file.isFile()) {
					continue;
				}
				try {
					final String rel = sanitizeRelativePath(relativePath(localRoot, file));
					hashes.put(rel, sha256File(file));
				}
				catch (Exception ignored) {
				}
			}
		}
		TwigmarkSyncSnapshot.rememberBase(commitId, hashes);
	}

	private void writeDownloaded(final File target, final String blobHash) throws IOException {
		final byte[] data = downloadBlob(blobHash);
		final File parent = target.getParentFile();
		if (parent != null && !parent.exists() && !parent.mkdirs()) {
			throw new IOException("Cannot create directory: " + parent.getAbsolutePath());
		}
		if (target.getName().toLowerCase().endsWith(".mm") && SyncFileRestore.isOpen(target)) {
			try {
				SyncFileRestore.replace(target, data);
				return;
			}
			catch (Exception ex) {
				throw new IOException(ex.getMessage() == null ? "Cannot reload the open map" : ex.getMessage());
			}
		}
		writeFile(target, data);
	}

	/**
	 * Drop mind maps whose nodes match the last synced copy. A timestamp-only
	 * rewrite is not an uncommitted edit. Maps the server changed are left for merge.
	 */
	public TwigmarkSyncSnapshot.Delta dropUnchangedMaps(final File root, final TwigmarkSyncSnapshot.Delta delta) {
		if (root == null || delta == null || delta.changes.isEmpty() || !isSignedIn()) {
			return delta;
		}
		final String commitId = TwigmarkSyncSnapshot.lastCommitId();
		final List kept = new ArrayList();
		final List lines = new ArrayList();
		for (int i = 0; i < delta.changes.size(); i++) {
			final TwigmarkSyncSnapshot.Change change = (TwigmarkSyncSnapshot.Change) delta.changes.get(i);
			if (!"修改".equals(change.kind) || !change.path.toLowerCase().endsWith(".mm")) {
				kept.add(change);
				lines.add(change.label());
				continue;
			}
			final File local = new File(root, change.path.replace('/', File.separatorChar));
			if (unchangedSinceBase(local, change.path, commitId)) {
				TwigmarkSyncSnapshot.acceptCurrent(root, local);
				continue;
			}
			kept.add(change);
			lines.add(change.label());
		}
		return new TwigmarkSyncSnapshot.Delta(delta.hasBaseline, kept.size(), lines, kept);
	}

	/** Last synced blob for a map whose nodes were not edited. Null when the local edit is real. */
	private File unchangedMapBlob(final File local, final String path, final String localHash) {
		if (local == null || path == null || !path.toLowerCase().endsWith(".mm")) {
			return null;
		}
		final String baseHash = TwigmarkSyncSnapshot.baseHash(TwigmarkSyncSnapshot.lastCommitId(), path);
		if (baseHash == null || baseHash.length() == 0 || baseHash.equals(localHash)) {
			return null;
		}
		try {
			SyncFileRestore.saveIfOpen(local);
			final File base = blobFile(baseHash);
			return sameNodes(local, base) ? base : null;
		}
		catch (Exception ex) {
			return null;
		}
	}

	private boolean unchangedSinceBase(final File local, final String path, final String commitId) {
		if (local == null || !local.isFile() || path == null) {
			return false;
		}
		final String baseHash = TwigmarkSyncSnapshot.baseHash(commitId, path);
		if (baseHash == null || baseHash.length() == 0) {
			return false;
		}
		try {
			SyncFileRestore.saveIfOpen(local);
			return sameNodes(local, blobFile(baseHash));
		}
		catch (Exception ex) {
			return false;
		}
	}

	private boolean sameNodes(final File local, final String blobHash) {
		try {
			return sameNodes(local, blobFile(blobHash));
		}
		catch (Exception ex) {
			return false;
		}
	}

	private static boolean sameNodes(final File left, final File right) {
		final int[] count = MindMapCompareDialog.countNodeChanges(left, right);
		return count[0] == 0 && count[1] == 0 && count[2] == 0;
	}

	private File blobFile(final String hash) throws IOException {
		final File dir = new File(System.getProperty("java.io.tmpdir"), "twigmark-sync-blobs");
		if (!dir.isDirectory() && !dir.mkdirs()) {
			final File tmp = File.createTempFile("twigmark-blob-", ".mm");
			tmp.deleteOnExit();
			saveBlob(hash, tmp);
			return tmp;
		}
		final File cached = new File(dir, hash + ".mm");
		if (cached.isFile() && cached.length() > 0) {
			return cached;
		}
		saveBlob(hash, cached);
		return cached;
	}

	public List fetchHistory(final int limit) throws IOException {
		final int capped = limit < 1 ? 1 : Math.min(limit, 100);
		final String json = request("GET", "/api/sync/history?limit=" + capped, null, requireToken(), null);
		final List items = new ArrayList();
		final int commits = json.indexOf("\"commits\"");
		if (commits < 0) {
			return items;
		}
		int idx = json.indexOf('[', commits);
		if (idx < 0) {
			return items;
		}
		while (idx < json.length()) {
			final int obj = json.indexOf('{', idx);
			if (obj < 0) {
				break;
			}
			final int end = endOfJsonObject(json, obj);
			if (end < 0) {
				break;
			}
			final String slice = json.substring(obj, end + 1);
			final String id = extractString(slice, "id");
			final String parentId = extractString(slice, "parentId");
			final String message = extractString(slice, "message");
			final String created = extractString(slice, "createdAt");
			final String count = extractString(slice, "entryCount");
			long createdAt = 0L;
			int entryCount = 0;
			try {
				createdAt = Long.parseLong(created);
			}
			catch (Exception ignore) {
			}
			try {
				entryCount = Integer.parseInt(count);
			}
			catch (Exception ignore) {
			}
			if (id != null && id.length() > 0) {
				items.add(new HistoryItem(id, parentId == null ? "" : parentId,
				        message == null ? "" : message, createdAt, entryCount));
			}
			idx = end + 1;
			if (json.indexOf(']', idx) >= 0 && json.indexOf('{', idx) > json.indexOf(']', idx)) {
				break;
			}
		}
		return items;
	}

	private static void report(final SyncProgress progress, final String stage, final int done, final int total,
	        final String detail) {
		if (progress == null) {
			return;
		}
		try {
			progress.onProgress(stage, done, total, detail == null ? "" : detail);
		}
		catch (Exception ignore) {
		}
	}

	private List checkMissingBlobs(final List hashes) throws IOException {
		final List missing = new ArrayList();
		for (int start = 0; start < hashes.size(); start += BLOB_CHECK_BATCH) {
			final int end = Math.min(start + BLOB_CHECK_BATCH, hashes.size());
			final StringBuilder body = new StringBuilder("{\"hashes\":[");
			for (int i = start; i < end; i++) {
				if (i > start) {
					body.append(',');
				}
				body.append('"').append(jsonEscape((String) hashes.get(i))).append('"');
			}
			body.append("]}");
			final String response = request("POST", "/api/sync/blobs/check", body.toString(), requireToken(),
			        "application/json");
			missing.addAll(extractStringArray(response, "missing"));
		}
		return missing;
	}

	private void uploadBlob(final String hash, final byte[] data) throws IOException {
		requestBytes("PUT", "/api/sync/blob/" + hash, data == null ? new byte[0] : data, requireToken(),
		        "application/octet-stream");
	}

	private byte[] downloadBlob(final String hash) throws IOException {
		return requestRaw("GET", "/api/sync/blob/" + hash, null, requireToken(), null);
	}

	static String hashFile(final File file) throws IOException {
		return sha256File(file);
	}

	/**
	 * Compare the working folder with the last history version, not the live tree.
	 * The ribbon uses this so a live sync does not hide uncommitted file counts.
	 */
	public TwigmarkSyncSnapshot.Delta compareToLastVersion(final File root) throws IOException {
		final HeadState head = fetchHead();
		Map hashes = TwigmarkSyncSnapshot.versionHashes(head.id);
		if (hashes.isEmpty() && head.id != null && head.id.length() > 0) {
			final List entries = fetchTree(false, head.id);
			hashes = new HashMap();
			for (int i = 0; i < entries.size(); i++) {
				final TreeEntry entry = (TreeEntry) entries.get(i);
				if (entry != null && entry.path != null && entry.blobHash != null) {
					hashes.put(entry.path, entry.blobHash);
				}
			}
			TwigmarkSyncSnapshot.rememberVersionHashes(head.id, hashes);
		}
		return TwigmarkSyncSnapshot.compareToHashes(root, hashes);
	}

	private static String sha256File(final File file) throws IOException {
		try {
			final MessageDigest md = MessageDigest.getInstance("SHA-256");
			final FileInputStream in = new FileInputStream(file);
			try {
				final byte[] buf = new byte[65536];
				int n;
				while ((n = in.read(buf)) >= 0) {
					md.update(buf, 0, n);
				}
			}
			finally {
				in.close();
			}
			return hex(md.digest());
		}
		catch (IOException ex) {
			throw ex;
		}
		catch (Exception ex) {
			throw new IOException("SHA-256 unavailable", ex);
		}
	}

	private static String sha256Hex(final byte[] data) throws IOException {
		try {
			final MessageDigest md = MessageDigest.getInstance("SHA-256");
			return hex(md.digest(data == null ? new byte[0] : data));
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
					p = appendJsonEscape(sb, inner, p);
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

	/** Progress notices for a long push or pull. Called from the sync thread. */
	public interface SyncProgress {
		void onProgress(String stage, int done, int total, String detail);
	}

	public List listTree(final String commitId) throws IOException {
		final List entries = new ArrayList();
		if (commitId == null || commitId.length() == 0) {
			return entries;
		}
		String cursor = null;
		while (true) {
			String path = "/api/sync/tree?commit=" + URLEncoder.encode(commitId, "UTF-8") + "&limit=500";
			if (cursor != null && cursor.length() > 0) {
				path += "&cursor=" + URLEncoder.encode(cursor, "UTF-8");
			}
			final String pageJson = request("GET", path, null, requireToken(), null);
			final List page = extractTreeEntries(pageJson);
			for (int i = 0; i < page.size(); i++) {
				final TreeEntry entry = (TreeEntry) page.get(i);
				entries.add(new SyncPath(entry.path, entry.blobHash, entry.size));
			}
			final String next = extractString(pageJson, "nextCursor");
			final String hasMore = extractString(pageJson, "hasMore");
			if (next == null || next.length() == 0 || "false".equals(hasMore) || page.isEmpty()) {
				break;
			}
			cursor = next;
		}
		return entries;
	}

	public void saveBlob(final String hash, final File dest) throws IOException {
		final byte[] data = downloadBlob(hash);
		final File parent = dest.getParentFile();
		if (parent != null && !parent.exists() && !parent.mkdirs()) {
			throw new IOException("Cannot create directory: " + parent.getAbsolutePath());
		}
		writeFile(dest, data);
	}

	public static final class SyncPath {
		public final String path;
		public final String blobHash;
		public final int size;

		public SyncPath(final String path, final String blobHash, final int size) {
			this.path = path == null ? "" : path;
			this.blobHash = blobHash == null ? "" : blobHash;
			this.size = size;
		}
	}

	public static final class HistoryItem {
		public final String id;
		public final String parentId;
		public final String message;
		public final long createdAt;
		public final int entryCount;

		public HistoryItem(final String id, final String message, final long createdAt, final int entryCount) {
			this(id, "", message, createdAt, entryCount);
		}

		public HistoryItem(final String id, final String parentId, final String message, final long createdAt,
		        final int entryCount) {
			this.id = id;
			this.parentId = parentId == null || "null".equals(parentId) ? "" : parentId;
			this.message = message;
			this.createdAt = createdAt;
			this.entryCount = entryCount;
		}
	}

	public static final class SyncResult {
		public final String commitId;
		public final int entryCount;
		public final int blobsUploaded;
		public final int blobsDownloaded;
		public final int skipped;
		public final int keptLocal;

		public SyncResult(final String commitId, final int entryCount, final int blobsUploaded,
		        final int blobsDownloaded) {
			this(commitId, entryCount, blobsUploaded, blobsDownloaded, 0, 0);
		}

		public SyncResult(final String commitId, final int entryCount, final int blobsUploaded,
		        final int blobsDownloaded, final int skipped) {
			this(commitId, entryCount, blobsUploaded, blobsDownloaded, skipped, 0);
		}

		public SyncResult(final String commitId, final int entryCount, final int blobsUploaded,
		        final int blobsDownloaded, final int skipped, final int keptLocal) {
			this.commitId = commitId;
			this.entryCount = entryCount;
			this.blobsUploaded = blobsUploaded;
			this.blobsDownloaded = blobsDownloaded;
			this.skipped = skipped;
			this.keptLocal = keptLocal;
		}
	}

	public static String currentToken() {
		ensureAccountFileLoaded();
		return rawProperty(PROP_TOKEN);
	}

	public static boolean isSignedIn() {
		return currentToken().length() > 0;
	}

	public static String currentUsername() {
		ensureAccountFileLoaded();
		return rawProperty(PROP_USERNAME);
	}

	public static String currentEmail() {
		ensureAccountFileLoaded();
		return rawProperty(PROP_EMAIL);
	}

	public static void clearSession() {
		final ResourceController rc = ResourceController.getResourceController();
		rc.setProperty(PROP_TOKEN, "");
		rc.setProperty(PROP_USERNAME, "");
		rc.setProperty(PROP_EMAIL, "");
		rc.setProperty(PROP_USER_ID, "");
		writeAccountFile("", rawProperty(PROP_USERNAME), "", "", rawProperty(PROP_API_BASE));
		flushPreferences();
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
		writeAccountFile(token, username, email, userId, rawProperty(PROP_API_BASE));
		flushPreferences();
	}

	private static String rawProperty(final String key) {
		final String value = ResourceController.getResourceController().getProperty(key, "");
		return value == null ? "" : value.trim();
	}

	private static File accountFile() {
		return new File(MindMapDataRootResolver.getApplicationConfigDirectory(), "twigmark-account.properties");
	}

	/** Login used to live only in memory until the process exited cleanly, so a restart asked again. */
	private static void ensureAccountFileLoaded() {
		if (accountFileLoaded) {
			return;
		}
		synchronized (SESSION_LOCK) {
			if (accountFileLoaded) {
				return;
			}
			accountFileLoaded = true;
			if (rawProperty(PROP_TOKEN).length() > 0) {
				return;
			}
			final File file = accountFile();
			if (!file.isFile()) {
				return;
			}
			final Properties props = new Properties();
			InputStreamReader reader = null;
			try {
				reader = new InputStreamReader(new FileInputStream(file), UTF8);
				props.load(reader);
			}
			catch (Exception ignore) {
				return;
			}
			finally {
				if (reader != null) {
					try {
						reader.close();
					}
					catch (IOException ignore) {
					}
				}
			}
			final String token = props.getProperty("token", "");
			if (token == null || token.trim().length() == 0) {
				return;
			}
			final ResourceController rc = ResourceController.getResourceController();
			rc.setProperty(PROP_TOKEN, token.trim());
			rc.setProperty(PROP_USERNAME, valueOf(props, "username"));
			rc.setProperty(PROP_EMAIL, valueOf(props, "email"));
			rc.setProperty(PROP_USER_ID, valueOf(props, "userId"));
			final String apiBase = valueOf(props, "apiBase");
			if (apiBase.length() > 0) {
				rc.setProperty(PROP_API_BASE, trimSlash(apiBase));
			}
		}
	}

	private static void writeAccountFile(final String token, final String username, final String email,
	        final String userId, final String apiBase) {
		synchronized (SESSION_LOCK) {
			accountFileLoaded = true;
			OutputStreamWriter writer = null;
			try {
				final File file = accountFile();
				final File parent = file.getParentFile();
				if (parent != null && !parent.exists()) {
					parent.mkdirs();
				}
				final Properties props = new Properties();
				props.setProperty("token", token == null ? "" : token);
				props.setProperty("username", username == null ? "" : username);
				props.setProperty("email", email == null ? "" : email);
				props.setProperty("userId", userId == null ? "" : userId);
				props.setProperty("apiBase", apiBase == null ? "" : apiBase);
				writer = new OutputStreamWriter(new FileOutputStream(file), UTF8);
				props.store(writer, "Twigmark account session");
			}
			catch (Exception ignore) {
			}
			finally {
				if (writer != null) {
					try {
						writer.close();
					}
					catch (IOException ignore) {
					}
				}
			}
		}
	}

	private static void flushPreferences() {
		try {
			ResourceController.getResourceController().saveProperties();
		}
		catch (Exception ignore) {
		}
	}

	private static String valueOf(final Properties props, final String key) {
		final String value = props.getProperty(key, "");
		return value == null ? "" : value.trim();
	}

	private static String hex(final byte[] dig) {
		final StringBuilder sb = new StringBuilder(dig.length * 2);
		for (int i = 0; i < dig.length; i++) {
			sb.append(String.format("%02x", Integer.valueOf(dig[i] & 0xff)));
		}
		return sb.toString();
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
		final boolean hidden = isHidden(file);
		// Windows refuses to overwrite a hidden file and reports access denied.
		FileWriteUnlock.prepare(file);
		final FileOutputStream out = new FileOutputStream(file);
		try {
			out.write(data == null ? new byte[0] : data);
		}
		finally {
			out.close();
			if (hidden) {
				hideAgain(file);
			}
		}
	}

	private static boolean isHidden(final File file) {
		if (file == null || !file.isFile()) {
			return false;
		}
		try {
			return Boolean.TRUE.equals(Files.getAttribute(file.toPath(), "dos:hidden"));
		}
		catch (Exception ignored) {
			return file.isHidden();
		}
	}

	private static void hideAgain(final File file) {
		try {
			Files.setAttribute(file.toPath(), "dos:hidden", Boolean.TRUE);
		}
		catch (Exception ignored) {
		}
	}

	static List listSyncFiles(final File root) {
		final List files = new ArrayList();
		if (root != null && root.isDirectory()) {
			SharedConfigSync.export(root);
			SharedConfigSync.publishLiveShared(root);
			collectFiles(root, root, files);
		}
		return files;
	}

	static String syncRelativePath(final File root, final File file) {
		final String rootPath = root.getAbsolutePath();
		final String filePath = file.getAbsolutePath();
		if (!filePath.startsWith(rootPath)) {
			return file.getName();
		}
		String rel = filePath.substring(rootPath.length());
		while (rel.startsWith(File.separator)) {
			rel = rel.substring(1);
		}
		return rel.replace(File.separatorChar, '/');
	}

	private static void collectFiles(final File root, final File dir, final List out) {
		collectFiles(root, dir, out, TwigmarkSyncIgnore.load(root), "");
	}

	private static void collectFiles(final File root, final File dir, final List out, final TwigmarkSyncIgnore ignore,
	        final String prefix) {
		final File[] children = dir.listFiles();
		if (children == null) {
			return;
		}
		for (int i = 0; i < children.length; i++) {
			final File child = children[i];
			final String name = child.getName();
			final String relative = prefix.length() == 0 ? name : prefix + "/" + name;
			if (child.isDirectory() && dir.equals(root) && SharedConfigSync.isRootConfigDirectory(name)) {
				if (".data".equals(name)) {
					collectSharedConfig(child, out);
				}
				continue;
			}
			if (shouldSkipDir(name) && child.isDirectory()) {
				continue;
			}
			if (ignore.excludes(relative, child.isDirectory())) {
				continue;
			}
			if (child.isDirectory()) {
				collectFiles(root, child, out, ignore, relative);
			}
			else if (child.isFile() && !shouldSkipFile(name)) {
				out.add(child);
			}
		}
	}

	/** Preferences the user chose to keep with the library. The rest of .data stays local. */
	private static void collectSharedConfig(final File dataDir, final List out) {
		addSharedConfig(out, new File(dataDir, TwigmarkSyncIgnore.FILE_NAME));
		addSharedConfig(out, new File(dataDir, "tag-colors.properties"));
		addSharedConfig(out, new File(dataDir, "workspace-item-colors.properties"));
		addSharedConfig(out, new File(dataDir, "tag-groups.properties"));
		addSharedConfig(out, new File(dataDir, "favorite-tag-groups.properties"));
		addSharedConfig(out, new File(dataDir, "map-tab-groups.properties"));
		final File[] sessionFiles = dataDir.listFiles();
		if (sessionFiles != null) {
			for (int i = 0; i < sessionFiles.length; i++) {
				final String name = sessionFiles[i].getName();
				if (sessionFiles[i].isFile() && name.startsWith("session-open-maps") && name.endsWith(".properties")) {
					addSharedConfig(out, sessionFiles[i]);
				}
			}
		}
		addSharedConfig(out, new File(dataDir, "auto.mmfilter"));
		addSharedConfig(out, new File(dataDir, "scanner.xml"));
		addSharedConfig(out, new File(dataDir, "formats.xml"));
		addSharedConfig(out, new File(new File(dataDir, "sync"), "ui-state.properties"));
		addSharedConfig(out, new File(new File(dataDir, "sync"), "workspace-expanded.properties"));
		addSharedConfig(out, new File(new File(dataDir, "sync"), "todoist-sync-map.properties"));
		addSharedConfig(out, new File(new File(dataDir, "sync"), "todoist.local.properties"));
		addSharedConfig(out, new File(new File(dataDir, "sync"), "twigmark-account.properties"));
		addSharedConfig(out, new File(new File(dataDir, "sync"), "timeline-sync.properties"));
		addSharedConfig(out, new File(new File(dataDir, "sync"), "encryption.properties"));
		addSharedConfig(out, new File(new File(dataDir, "ribbons"), "accelerator-windows.properties"));
		addSharedConfig(out, new File(new File(dataDir, "templates"), "standard.mm"));
		final File[] children = dataDir.listFiles();
		if (children == null) {
			return;
		}
		for (int i = 0; i < children.length; i++) {
			if (children[i].isDirectory()) {
				addSharedConfig(out, new File(children[i], "favorites.settings"));
			}
		}
	}

	private static void addSharedConfig(final List out, final File file) {
		if (file.isFile()) {
			out.add(file);
		}
	}

	private static boolean isSharedConfigPath(final String relativePath) {
		return SharedConfigSync.isSharedLibraryPath(relativePath);
	}

	/** Colors, groups, and favorites. Downloading one of these refreshes the open window. */
	private static boolean isLiveStylePath(final String relativePath) {
		return ".data/tag-colors.properties".equals(relativePath)
		        || ".data/workspace-item-colors.properties".equals(relativePath)
		        || ".data/tag-groups.properties".equals(relativePath)
		        || ".data/favorite-tag-groups.properties".equals(relativePath)
		        || ".data/map-tab-groups.properties".equals(relativePath)
		        || isFavoritesSettingsPath(relativePath);
	}

	private static boolean isFavoritesSettingsPath(final String relativePath) {
		final String prefix = ".data/";
		final String suffix = "/favorites.settings";
		if (relativePath == null || !relativePath.startsWith(prefix) || !relativePath.endsWith(suffix)) {
			return false;
		}
		final String middle = relativePath.substring(prefix.length(), relativePath.length() - suffix.length());
		return middle.length() > 0 && middle.indexOf('/') < 0;
	}

	/** Mojibake copies of a real library path must not be downloaded or uploaded again. */
	private static boolean skipDamagedLibraryPath(final File root, final String relativePath) {
		if (org.freeplane.core.util.MindMapMojibakePath.isMisreadTwin(root, relativePath)) {
			return true;
		}
		return org.freeplane.core.util.MindMapMojibakePath.isDamagedLatin1(relativePath);
	}

	private static boolean shouldSkipDir(final String name) {
		return ".git".equals(name) || ".svn".equals(name) || ".hg".equals(name) || ".jj".equals(name)
		        || "_data".equals(name) || ".data".equals(name) || ".Twigmark".equals(name)
		        || "__MACOSX".equals(name) || "__pycache__".equals(name);
	}

	/** Office lock files, VCS leftovers, and editor scratch files. Not user content. */
	private static boolean shouldSkipFile(final String name) {
		if (name == null || name.length() == 0) {
			return true;
		}
		final String lower = name.toLowerCase();
		if ("thumbs.db".equals(lower) || "ehthumbs.db".equals(lower) || "ehthumbs_vista.db".equals(lower)
		        || "desktop.ini".equals(lower) || ".ds_store".equals(lower)) {
			return true;
		}
		// Excel/Word/PowerPoint owner file, LibreOffice lock, AppleDouble resource fork.
		if (name.startsWith("~$") || name.startsWith("._") || name.startsWith(".~lock.")) {
			return true;
		}
		if (name.endsWith("~") || lower.endsWith(".swp") || lower.endsWith(".swo") || lower.endsWith(".swn")) {
			return true;
		}
		if (lower.endsWith(".tmp") || lower.endsWith(".temp") || lower.endsWith(".part")
		        || lower.endsWith(".crdownload") || lower.endsWith(".partial") || lower.endsWith(".download")) {
			return true;
		}
		// Word/Excel recovery copies, Access locks, git merge leftovers.
		return lower.endsWith(".asd") || lower.endsWith(".wbk") || lower.endsWith(".xlk")
		        || lower.endsWith(".laccdb") || lower.endsWith(".ldb") || lower.endsWith(".orig")
		        || lower.endsWith(".rej");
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

	/** Allow real note names (CJK punctuation, parentheses). Block traversal and Windows-reserved characters. */
	private static boolean isSafePathSegment(final String part) {
		if (part == null || part.length() == 0 || ".".equals(part) || "..".equals(part)) {
			return false;
		}
		for (int i = 0; i < part.length(); i++) {
			final char c = part.charAt(i);
			if (c < 0x20 || c == 0x7f) {
				return false;
			}
			switch (c) {
			case '/':
			case '\\':
			case ':':
			case '*':
			case '?':
			case '"':
			case '<':
			case '>':
			case '|':
				return false;
			default:
				break;
			}
		}
		return true;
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
			if (!isSafePathSegment(part)) {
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

	private static int endOfJsonObject(final String json, final int start) {
		int depth = 0;
		boolean inString = false;
		boolean escape = false;
		for (int i = start; i < json.length(); i++) {
			final char c = json.charAt(i);
			if (inString) {
				if (escape) {
					escape = false;
				}
				else if (c == '\\') {
					escape = true;
				}
				else if (c == '"') {
					inString = false;
				}
				continue;
			}
			if (c == '"') {
				inString = true;
			}
			else if (c == '{') {
				depth++;
			}
			else if (c == '}') {
				depth--;
				if (depth == 0) {
					return i;
				}
			}
		}
		return -1;
	}

	/** idx points at the character after the backslash. Returns the next unread index. */
	private static int appendJsonEscape(final StringBuilder sb, final String json, final int idx) {
		final char esc = json.charAt(idx);
		int next = idx + 1;
		if (esc == 'n') {
			sb.append('\n');
		}
		else if (esc == 'r') {
			sb.append('\r');
		}
		else if (esc == 't') {
			sb.append('\t');
		}
		else if (esc == 'u' && next + 4 <= json.length()) {
			try {
				sb.append((char) Integer.parseInt(json.substring(next, next + 4), 16));
				next += 4;
			}
			catch (Exception ignore) {
				sb.append(esc);
			}
		}
		else {
			sb.append(esc);
		}
		return next;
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
					idx = appendJsonEscape(sb, json, idx);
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

	public static final class HeadState {
		public final String id;
		public final int commitCount;
		public final int revision;
		public final int checkpointRevision;
		public final boolean live;

		public HeadState(final String id, final int commitCount) {
			this(id, commitCount, 0, 0, false);
		}

		public HeadState(final String id, final int commitCount, final int revision, final int checkpointRevision,
		        final boolean live) {
			this.id = id == null ? "" : id;
			this.commitCount = commitCount;
			this.revision = revision;
			this.checkpointRevision = checkpointRevision;
			this.live = live;
		}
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
