package org.docear.plugin.ai.usage;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.Date;

import org.docear.plugin.ai.DocearAiConfig;
import org.freeplane.core.util.LogUtils;

/**
 * Token totals reported by the model itself, kept apart from the local call counter.
 */
public final class AiProviderUsage {
	private static final String FILE_NAME = "provider-tokens.tsv";

	private AiProviderUsage() {
	}

	public static void recordOpenAiBody(final String backend, final String body) {
		if (body == null || body.length() == 0) {
			return;
		}
		long input = sumTokens(body, "prompt_tokens", "promptTokens");
		if (input <= 0L && body.indexOf("\"prompt_tokens\"") < 0 && body.indexOf("\"promptTokens\"") < 0) {
			input = sumTokens(body, "input_tokens", "inputTokens");
		}
		long output = sumTokens(body, "completion_tokens", "completionTokens");
		if (output <= 0L && body.indexOf("\"completion_tokens\"") < 0 && body.indexOf("\"completionTokens\"") < 0) {
			output = sumTokens(body, "output_tokens", "outputTokens");
		}
		if (input <= 0L && output <= 0L) {
			return;
		}
		final String key = backend == null || backend.length() == 0 ? "openrouter" : backend;
		append(key, input, output);
	}

	public static void recordCopilotFile(final File usageFile) {
		if (usageFile == null || !usageFile.isFile() || usageFile.length() == 0L) {
			return;
		}
		String text = "";
		try {
			final byte[] data = readBytes(usageFile);
			text = new String(data, "UTF-8");
		}
		catch (Exception ex) {
			LogUtils.warn("Could not read Copilot usage file: " + ex.getMessage());
			return;
		}
		final long input = sumTokens(text, "input_tokens", "inputTokens");
		final long output = sumTokens(text, "output_tokens", "outputTokens");
		if (input <= 0L && output <= 0L) {
			return;
		}
		append("copilot_cli", input, output);
	}

	public static long[] monthTotals(final String backend) {
		final long[] totals = new long[] { 0L, 0L };
		final String key = backend == null ? "" : backend;
		final String month = new SimpleDateFormat("yyyy-MM").format(new Date());
		final File file = file();
		if (!file.isFile()) {
			return totals;
		}
		BufferedReader reader = null;
		try {
			reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
			String line;
			while ((line = reader.readLine()) != null) {
				final String[] parts = line.split("\t");
				if (parts.length < 4 || !parts[0].startsWith(month) || !key.equals(parts[1])) {
					continue;
				}
				totals[0] += parse(parts[2]);
				totals[1] += parse(parts[3]);
			}
		}
		catch (Exception ex) {
			LogUtils.warn("Could not read provider usage: " + ex.getMessage());
		}
		finally {
			if (reader != null) {
				try {
					reader.close();
				}
				catch (Exception ignore) {
				}
			}
		}
		return totals;
	}

	public static String statusPhrase(final String backend) {
		final long[] totals = monthTotals(backend);
		if (totals[0] <= 0L && totals[1] <= 0L) {
			return "\u8fd8\u6ca1\u6709\u8fd9\u4e2a\u6a21\u578b\u8fd4\u56de\u7684 token";
		}
		return "\u672c\u6708\u8f93\u5165 " + totals[0] + " token\uff0c\u8f93\u51fa " + totals[1] + " token";
	}

	public static String backendLabel(final String backend) {
		if ("cursor_cli".equalsIgnoreCase(backend)) {
			return "Cursor CLI";
		}
		if ("copilot_cli".equalsIgnoreCase(backend)) {
			return "Copilot CLI";
		}
		if ("openrouter".equalsIgnoreCase(backend) || "openai".equalsIgnoreCase(backend)
		        || "openai_compatible".equalsIgnoreCase(backend)) {
			return "OpenRouter";
		}
		return backend == null || backend.length() == 0 ? "AI" : backend;
	}

	private static void append(final String backend, final long input, final long output) {
		final File file = file();
		final File parent = file.getParentFile();
		if (parent != null && !parent.exists()) {
			parent.mkdirs();
		}
		OutputStreamWriter writer = null;
		try {
			writer = new OutputStreamWriter(new FileOutputStream(file, true), "UTF-8");
			final String day = new SimpleDateFormat("yyyy-MM-dd").format(new Date());
			writer.write(day + "\t" + backend + "\t" + input + "\t" + output + "\n");
			writer.flush();
		}
		catch (Exception ex) {
			LogUtils.warn("Could not store provider usage: " + ex.getMessage());
		}
		finally {
			if (writer != null) {
				try {
					writer.close();
				}
				catch (Exception ignore) {
				}
			}
		}
	}

	private static long sumTokens(final String text, final String snake, final String camel) {
		if (text.indexOf("\"" + snake + "\"") >= 0) {
			return sumKey(text, snake);
		}
		return sumKey(text, camel);
	}

	private static long sumKey(final String text, final String key) {
		final String needle = "\"" + key + "\"";
		long total = 0L;
		int from = 0;
		while (from < text.length()) {
			final int at = text.indexOf(needle, from);
			if (at < 0) {
				break;
			}
			int colon = text.indexOf(':', at + needle.length());
			if (colon < 0) {
				break;
			}
			colon++;
			while (colon < text.length() && (text.charAt(colon) == ' ' || text.charAt(colon) == '\n'
			        || text.charAt(colon) == '\r' || text.charAt(colon) == '\t')) {
				colon++;
			}
			int end = colon;
			while (end < text.length() && (Character.isDigit(text.charAt(end)) || text.charAt(end) == '.')) {
				end++;
			}
			if (end > colon) {
				total += parse(text.substring(colon, end));
			}
			from = Math.max(end, at + needle.length());
		}
		return total;
	}

	private static long parse(final String value) {
		try {
			final int dot = value.indexOf('.');
			final String whole = dot < 0 ? value : value.substring(0, dot);
			return whole.length() == 0 ? 0L : Long.parseLong(whole);
		}
		catch (Exception ex) {
			return 0L;
		}
	}

	private static byte[] readBytes(final File file) throws Exception {
		final FileInputStream in = new FileInputStream(file);
		try {
			final byte[] data = new byte[(int) file.length()];
			int offset = 0;
			while (offset < data.length) {
				final int read = in.read(data, offset, data.length - offset);
				if (read < 0) {
					break;
				}
				offset += read;
			}
			return data;
		}
		finally {
			in.close();
		}
	}

	private static File file() {
		return new File(new File(new DocearAiConfig().getAiHomeDirectory(), "usage"), FILE_NAME);
	}
}
