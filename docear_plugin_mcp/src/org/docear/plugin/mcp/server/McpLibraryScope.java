package org.docear.plugin.mcp.server;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.net.InetAddress;

import org.freeplane.core.util.MindMapDataRootResolver;

import com.sun.net.httpserver.HttpExchange;

/**
 * Lets the account gateway point one MCP request at that account's library.
 * Headers are accepted only from loopback and only with the gateway secret.
 */
final class McpLibraryScope {
	private McpLibraryScope() {
	}

	static boolean enter(final HttpExchange exchange) throws Exception {
		LOCK.lock();
		try {
			return bindLibrary(exchange);
		}
		catch (Exception e) {
			LOCK.unlock();
			throw e;
		}
		catch (Error e) {
			LOCK.unlock();
			throw e;
		}
	}

	static void leave(final boolean bound) {
		try {
			if (bound) {
				MindMapDataRootResolver.unbindLibrary();
			}
		}
		finally {
			LOCK.unlock();
		}
	}

	private static boolean bindLibrary(final HttpExchange exchange) throws Exception {
		final String library = header(exchange, "X-Twigmark-Library");
		if (library.length() == 0) {
			return false;
		}
		final InetAddress remote = exchange.getRemoteAddress() == null ? null : exchange.getRemoteAddress().getAddress();
		if (remote == null || !remote.isLoopbackAddress()) {
			throw new IllegalArgumentException("Account library requests must come from this server");
		}
		final String expected = gatewaySecret();
		final String provided = header(exchange, "X-Twigmark-Gateway");
		if (expected.length() == 0 || !expected.equals(provided)) {
			throw new IllegalArgumentException("Account library request was rejected");
		}
		final File root = new File(System.getProperty("mcp.library.root", "")).getCanonicalFile();
		final File working = inside(library, System.getProperty("mcp.library.root", ""));
		if (working.equals(root)) {
			throw new IllegalArgumentException("Account library path is not allowed");
		}
		final File config = inside(header(exchange, "X-Twigmark-Config"), System.getProperty("mcp.library.configRoot", ""));
		final String workingName = working.getPath();
		final String configName = config.getPath();
		if (!configName.equals(workingName) && !configName.startsWith(workingName + File.separator)) {
			throw new IllegalArgumentException("Account config path is outside the account library");
		}
		if (!working.isDirectory() && !working.mkdirs()) {
			throw new IllegalArgumentException("Account library is missing");
		}
		if (!config.isDirectory() && !config.mkdirs()) {
			throw new IllegalArgumentException("Account MCP state directory is missing");
		}
		MindMapDataRootResolver.bindLibrary(working, config);
		return true;
	}

	private static File inside(final String path, final String rootPath) throws Exception {
		if (path == null || path.trim().length() == 0 || rootPath == null || rootPath.trim().length() == 0) {
			throw new IllegalArgumentException("Account library path is not allowed");
		}
		final File root = new File(rootPath).getCanonicalFile();
		final File target = new File(path.trim()).getCanonicalFile();
		final String rootName = root.getPath();
		final String targetName = target.getPath();
		if (!targetName.equals(rootName) && !targetName.startsWith(rootName + File.separator)) {
			throw new IllegalArgumentException("Account library path is outside the allowed folder");
		}
		return target;
	}

	private static String gatewaySecret() {
		final String file = System.getProperty("mcp.gateway.secretFile", "");
		if (file.length() == 0) {
			return "";
		}
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
			final String line = reader.readLine();
			return line == null ? "" : line.trim();
		}
		catch (Exception ignored) {
			return "";
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (Exception ignored) {
				}
			}
		}
	}

	private static String header(final HttpExchange exchange, final String name) {
		final java.util.List values = exchange.getRequestHeaders().get(name);
		if (values == null || values.isEmpty() || values.get(0) == null) {
			return "";
		}
		return String.valueOf(values.get(0)).trim();
	}

	/** Serializes account-library requests so one request cannot see another account's files. */
	private static final class LOCK {
		private static void lock() {
			synchronized (McpLibraryScope.class) {
				while (held) {
					try {
						McpLibraryScope.class.wait();
					}
					catch (InterruptedException e) {
						Thread.currentThread().interrupt();
						throw new IllegalStateException("Interrupted while waiting for the account library");
					}
				}
				held = true;
			}
		}

		private static void unlock() {
			synchronized (McpLibraryScope.class) {
				held = false;
				McpLibraryScope.class.notifyAll();
			}
		}

		private static boolean held;
	}
}
