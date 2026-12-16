package org.docear.plugin.core.auth;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.Charset;

import org.freeplane.core.resources.ResourceController;

/**
 * HTTP client for Twigmark account auth + per-user mind-map file sync.
 * Server is authoritative for uploaded .mm files under the signed-in user.
 */
public final class TwigmarkAuthClient {
	public static final String PROP_API_BASE = "twigmark.auth.api_base";
	public static final String PROP_TOKEN = "twigmark.auth.token";
	public static final String PROP_USERNAME = "twigmark.auth.username";
	public static final String PROP_EMAIL = "twigmark.auth.email";
	public static final String PROP_USER_ID = "twigmark.auth.user_id";
	public static final String DEFAULT_API_BASE = "https://twigmark.com";

	private static final int CONNECT_TIMEOUT_MS = 15000;
	private static final int READ_TIMEOUT_MS = 30000;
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

	public void uploadMindMap(final String fileName, final byte[] content) throws IOException {
		final String token = requireToken();
		final String safe = sanitizeFileName(fileName);
		requestBytes("PUT", "/api/files/" + safe, content, token, "application/x-freemind");
	}

	public byte[] downloadMindMap(final String fileName) throws IOException {
		final String token = requireToken();
		final String safe = sanitizeFileName(fileName);
		return requestRaw("GET", "/api/files/" + safe, null, token, null);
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
		final byte[] chunk = new byte[4096];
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

	private static String sanitizeFileName(final String fileName) throws IOException {
		if (fileName == null) {
			throw new IOException("Missing file name");
		}
		String name = fileName.trim().replace('\\', '/');
		final int slash = name.lastIndexOf('/');
		if (slash >= 0) {
			name = name.substring(slash + 1);
		}
		if (!name.toLowerCase().endsWith(".mm")) {
			name = name + ".mm";
		}
		if (!name.matches("^[A-Za-z0-9._\\-\\u4e00-\\u9fff]+\\.mm$")) {
			throw new IOException("Invalid mind-map file name");
		}
		return name;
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
