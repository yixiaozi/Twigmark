package org.freeplane.view.swing.features.pomodoro;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Properties;

import org.freeplane.core.util.LogUtils;
import org.freeplane.core.util.MindMapDataRootResolver;

/**
 * Per-computer timeline sync settings. The file name includes the OS host name so two
 * computers that share a Dropbox config folder do not overwrite each other's switch,
 * machine name, or password.
 */
public final class TimelineSyncSettings {
	public static final String DEFAULT_URL = "https://timeline.wangyang.wiki";
	public static final String DEFAULT_SOFTWARE = "\u601d\u7ef4\u5bfc\u56fe";
	public static final String DEFAULT_TAG = "\u5de5\u4f5c/\u756a\u8304\u949f";

	public boolean enabled;
	public boolean auto = true;
	public String url = DEFAULT_URL;
	public String username = "";
	public String password = "";
	public String machineName = "";
	public String softwareName = DEFAULT_SOFTWARE;
	public String tag = DEFAULT_TAG;
	public boolean markPrivate = true;
	public String token = "";
	public long tokenExpMillis;

	private TimelineSyncSettings() {
	}

	/** Blank settings for the product dialog. {@link #save()} fills defaults and keeps the token. */
	public static TimelineSyncSettings editable() {
		return new TimelineSyncSettings();
	}

	public static TimelineSyncSettings load() {
		final TimelineSyncSettings settings = new TimelineSyncSettings();
		settings.machineName = localHostName();
		final File file = file();
		if (file.isFile()) {
			final Properties properties = new Properties();
			FileInputStream in = null;
			try {
				in = new FileInputStream(file);
				properties.load(in);
				settings.enabled = bool(properties.getProperty("enabled"), false);
				settings.auto = bool(properties.getProperty("auto"), true);
				settings.url = text(properties.getProperty("url"), DEFAULT_URL);
				settings.username = text(properties.getProperty("username"), "");
				settings.password = text(properties.getProperty("password"), "");
				settings.machineName = text(properties.getProperty("machineName"), settings.machineName);
				settings.softwareName = text(properties.getProperty("softwareName"), DEFAULT_SOFTWARE);
				settings.tag = text(properties.getProperty("tag"), DEFAULT_TAG);
				settings.markPrivate = bool(properties.getProperty("private"), true);
				settings.token = text(properties.getProperty("token"), "");
				settings.tokenExpMillis = longValue(properties.getProperty("tokenExp"));
			}
			catch (final Exception e) {
				LogUtils.warn("Timeline sync settings unreadable: " + e.getMessage());
			}
			finally {
				close(in);
			}
		}
		settings.normalize();
		return settings;
	}

	/**
	 * Write account fields from sync. Machine name stays this computer's name.
	 * A missing or unreadable payload is ignored by the caller.
	 */
	public static void importSynced(final boolean enabledFlag, final boolean autoFlag, final String urlValue,
	        final String usernameValue, final String passwordValue, final String softwareValue, final String tagValue,
	        final boolean privateFlag, final String tokenValue, final long tokenExp) {
		final TimelineSyncSettings settings = new TimelineSyncSettings();
		settings.enabled = enabledFlag;
		settings.auto = autoFlag;
		settings.url = urlValue == null ? "" : urlValue;
		settings.username = usernameValue == null ? "" : usernameValue;
		settings.password = passwordValue == null ? "" : passwordValue;
		settings.softwareName = softwareValue == null ? "" : softwareValue;
		settings.tag = tagValue == null ? "" : tagValue;
		settings.markPrivate = privateFlag;
		settings.machineName = localHostName();
		settings.token = tokenValue == null ? "" : tokenValue;
		settings.tokenExpMillis = tokenExp;
		settings.write();
	}

	public void save() {
		normalize();
		final TimelineSyncSettings previous = readRaw();
		final boolean credentialsChanged = previous == null || !url.equals(previous.url)
				|| !username.equals(previous.username) || !password.equals(previous.password);
		if (credentialsChanged) {
			token = "";
			tokenExpMillis = 0L;
		}
		else {
			token = previous.token;
			tokenExpMillis = previous.tokenExpMillis;
		}
		write();
	}

	/** Updates only the cached login token, so a sync cannot write stale account fields. */
	public void storeToken(final String newToken, final long expMillis) {
		final TimelineSyncSettings current = load();
		current.token = newToken == null ? "" : newToken;
		current.tokenExpMillis = expMillis;
		current.write();
		token = current.token;
		tokenExpMillis = current.tokenExpMillis;
	}

	public String deviceName() {
		return softwareName;
	}

	public boolean hasLogin() {
		return url.length() > 0 && username.length() > 0 && password.length() > 0;
	}

	static File file() {
		return new File(MindMapDataRootResolver.getApplicationConfigDirectory(),
				"timeline-sync-" + sanitizedHost() + ".properties");
	}

	static File ledgerFile() {
		return new File(MindMapDataRootResolver.getApplicationConfigDirectory(),
				"timeline-sync-ledger-" + sanitizedHost() + ".properties");
	}

	private void write() {
		normalize();
		final Properties properties = new Properties();
		properties.setProperty("enabled", Boolean.toString(enabled));
		properties.setProperty("auto", Boolean.toString(auto));
		properties.setProperty("url", url);
		properties.setProperty("username", username);
		properties.setProperty("password", password);
		properties.setProperty("machineName", machineName);
		properties.setProperty("softwareName", softwareName);
		properties.setProperty("tag", tag);
		properties.setProperty("private", Boolean.toString(markPrivate));
		properties.setProperty("token", token == null ? "" : token);
		properties.setProperty("tokenExp", Long.toString(tokenExpMillis));
		final File file = file();
		FileOutputStream out = null;
		try {
			final File parent = file.getParentFile();
			if (parent != null && !parent.exists()) {
				parent.mkdirs();
			}
			out = new FileOutputStream(file);
			properties.store(out, "Twigmark timeline sync (this computer only)");
		}
		catch (final Exception e) {
			LogUtils.warn("Timeline sync settings not saved: " + e.getMessage());
		}
		finally {
			close(out);
		}
	}

	private static TimelineSyncSettings readRaw() {
		if (!file().isFile()) {
			return null;
		}
		return load();
	}

	private void normalize() {
		url = trimSlash(url.length() == 0 ? DEFAULT_URL : url);
		if (machineName.length() == 0) {
			machineName = localHostName();
		}
		if (softwareName.length() == 0) {
			softwareName = DEFAULT_SOFTWARE;
		}
		if (softwareName.length() > 80) {
			softwareName = softwareName.substring(0, 80);
		}
		if (machineName.length() > 80) {
			machineName = machineName.substring(0, 80);
		}
		if (tag.length() > 80) {
			tag = tag.substring(0, 80);
		}
	}

	private static String trimSlash(final String value) {
		String text = value == null ? "" : value.trim();
		while (text.endsWith("/")) {
			text = text.substring(0, text.length() - 1);
		}
		return text;
	}

	private static String localHostName() {
		final String env = System.getenv("COMPUTERNAME");
		if (env != null && env.trim().length() > 0) {
			return env.trim();
		}
		try {
			final String host = java.net.InetAddress.getLocalHost().getHostName();
			if (host != null && host.trim().length() > 0) {
				return host.trim();
			}
		}
		catch (final Exception e) {
			// fall through
		}
		final String user = System.getProperty("user.name", "pc");
		return user == null || user.trim().length() == 0 ? "pc" : user.trim();
	}

	private static String sanitizedHost() {
		final String host = localHostName();
		final StringBuilder sb = new StringBuilder(host.length());
		for (int i = 0; i < host.length(); i++) {
			final char c = host.charAt(i);
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_') {
				sb.append(c);
			}
			else {
				sb.append('_');
			}
		}
		if (sb.length() == 0) {
			return "pc";
		}
		return sb.toString();
	}

	private static boolean bool(final String value, final boolean fallback) {
		if (value == null) {
			return fallback;
		}
		return "true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value);
	}

	private static String text(final String value, final String fallback) {
		if (value == null) {
			return fallback;
		}
		return value.trim();
	}

	private static long longValue(final String value) {
		if (value == null || value.trim().length() == 0) {
			return 0L;
		}
		try {
			return Long.parseLong(value.trim());
		}
		catch (final NumberFormatException e) {
			return 0L;
		}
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
}
