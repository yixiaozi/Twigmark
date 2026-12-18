package org.docear.plugin.ai.backend;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

import org.docear.plugin.ai.DocearAiConfig;
import org.freeplane.core.util.LogUtils;

/**
 * Asks Copilot CLI / Cursor CLI which models they currently offer, and keeps a short local cache
 * so the sidebar can show the last list immediately.
 */
public final class CliModelCatalog {

    public static final class Entry {
        public final String id;
        public final String label;

        public Entry(String id, String label) {
            this.id = id == null ? "" : id;
            this.label = label == null || label.length() == 0 ? this.id : label;
        }
    }

    private static final Pattern CURSOR_VERSION_DIR = Pattern.compile(
            "^\\d{4}\\.\\d{1,2}\\.\\d{1,2}(-\\d{2}-\\d{2}-\\d{2})?-[a-f0-9]+$");
    private static final long COPILOT_PROBE_TIMEOUT_MILLIS = 35000L;

    private CliModelCatalog() {
    }

    public static boolean isCliBackend(String backend) {
        return "copilot_cli".equalsIgnoreCase(backend) || "cursor_cli".equalsIgnoreCase(backend);
    }

    public static List<Entry> readCache(String backend) {
        File file = cacheFile(backend);
        if (file == null || !file.isFile()) {
            return Collections.emptyList();
        }
        return readCacheFile(file);
    }

    public static long cacheAgeMillis(String backend) {
        File file = cacheFile(backend);
        if (file == null || !file.isFile()) {
            return Long.MAX_VALUE;
        }
        return Math.max(0L, System.currentTimeMillis() - file.lastModified());
    }

    /** Blocking. Call off the UI thread. */
    public static List<Entry> refresh(String backend) {
        List<Entry> fetched;
        try {
            if ("cursor_cli".equalsIgnoreCase(backend)) {
                fetched = queryCursor();
            }
            else if ("copilot_cli".equalsIgnoreCase(backend)) {
                fetched = queryCopilot();
            }
            else {
                return Collections.emptyList();
            }
        }
        catch (Exception e) {
            LogUtils.warn("CLI model refresh failed: " + e.getMessage());
            fetched = Collections.emptyList();
        }
        if (fetched == null || fetched.isEmpty()) {
            List<Entry> previous = readCache(backend);
            return previous == null ? Collections.<Entry>emptyList() : previous;
        }
        writeCache(backend, fetched);
        return fetched;
    }

    static File[] locateCursorInstall() {
        String localAppData = System.getenv("LOCALAPPDATA");
        if (localAppData == null || localAppData.length() == 0) {
            return null;
        }
        File versions = new File(localAppData + File.separator + "cursor-agent" + File.separator + "versions");
        File[] dirs = versions.listFiles();
        if (dirs == null || dirs.length == 0) {
            return null;
        }
        File best = null;
        int bestDate = -1;
        for (int i = 0; i < dirs.length; i++) {
            File dir = dirs[i];
            if (dir == null || !dir.isDirectory()) {
                continue;
            }
            String name = dir.getName();
            if (!CURSOR_VERSION_DIR.matcher(name).matches()) {
                continue;
            }
            int date = versionDate(name);
            if (best == null || date > bestDate || (date == bestDate && name.compareTo(best.getName()) > 0)) {
                best = dir;
                bestDate = date;
            }
        }
        if (best == null) {
            return null;
        }
        File node = new File(best, "node.exe");
        File index = new File(best, "index.js");
        if (!node.isFile() || !index.isFile()) {
            return null;
        }
        return new File[] { node, index };
    }

    private static int versionDate(String name) {
        int dash = name.indexOf('-');
        String datePart = dash < 0 ? name : name.substring(0, dash);
        String[] parts = datePart.split("\\.");
        if (parts.length < 3) {
            return 0;
        }
        try {
            int year = Integer.parseInt(parts[0]);
            int month = Integer.parseInt(parts[1]);
            int day = Integer.parseInt(parts[2]);
            return year * 10000 + month * 100 + day;
        }
        catch (NumberFormatException e) {
            return 0;
        }
    }

    private static List<Entry> queryCursor() throws Exception {
        File[] install = locateCursorInstall();
        if (install == null) {
            return Collections.emptyList();
        }
        ProcessBuilder pb = new ProcessBuilder(
                install[0].getAbsolutePath(),
                install[1].getAbsolutePath(),
                "models");
        pb.redirectErrorStream(true);
        Process process = pb.start();
        BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));
        List<Entry> entries = new ArrayList<Entry>();
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                Entry entry = parseCursorModelLine(line);
                if (entry != null) {
                    entries.add(entry);
                }
            }
        }
        finally {
            reader.close();
        }
        if (!waitFor(process, 15000L)) {
            process.destroy();
        }
        return entries;
    }

    static Entry parseCursorModelLine(String line) {
        if (line == null) {
            return null;
        }
        String trimmed = line.trim();
        if (trimmed.length() == 0 || trimmed.startsWith("Tip:") || trimmed.startsWith("Available models")) {
            return null;
        }
        int split = trimmed.indexOf(" - ");
        if (split <= 0) {
            return null;
        }
        String id = trimmed.substring(0, split).trim();
        String label = trimmed.substring(split + 3).trim();
        if (id.length() == 0 || id.indexOf(' ') >= 0) {
            return null;
        }
        return new Entry(id, label);
    }

    private static List<Entry> queryCopilot() throws Exception {
        String copilot = new CopilotCliBackend().locateExecutable();
        if (copilot == null) {
            return Collections.emptyList();
        }
        File logDir = new File(System.getProperty("java.io.tmpdir"),
                "twigmark-copilot-models-" + System.currentTimeMillis());
        if (!logDir.mkdirs() && !logDir.isDirectory()) {
            return Collections.emptyList();
        }
        Process process = null;
        BufferedReader reader = null;
        try {
            List<String> command = new ArrayList<String>();
            command.add("powershell.exe");
            command.add("-NoProfile");
            command.add("-ExecutionPolicy");
            command.add("Bypass");
            command.add("-Command");
            command.add(copilotProbeScript(copilot, logDir));
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            pb.directory(logDir);
            process = pb.start();
            reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));
            final BufferedReader drain = reader;
            Thread drainThread = new Thread(new Runnable() {
                public void run() {
                    try {
                        while (drain.readLine() != null) {
                            // The catalog is written to the debug log, not stdout.
                        }
                    }
                    catch (Exception ignored) {
                    }
                }
            }, "CopilotModelProbe");
            drainThread.setDaemon(true);
            drainThread.start();
            if (!waitFor(process, COPILOT_PROBE_TIMEOUT_MILLIS)) {
                process.destroy();
                drainThread.interrupt();
            }
            return parseCopilotLogs(logDir);
        }
        finally {
            if (reader != null) {
                try {
                    reader.close();
                }
                catch (Exception ignored) {
                }
            }
            if (process != null) {
                process.destroy();
            }
            deleteTree(logDir);
        }
    }

    private static String copilotProbeScript(String copilotPath, File logDir) {
        StringBuilder script = new StringBuilder();
        script.append("[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false); ");
        script.append("$OutputEncoding = [Console]::OutputEncoding; ");
        script.append("& '").append(copilotPath.replace("'", "''")).append("'");
        script.append(" -p 'ping' -s --model 'not-a-real-model-xyz'");
        script.append(" --log-level debug --no-custom-instructions --disable-builtin-mcps");
        script.append(" --log-dir '").append(logDir.getAbsolutePath().replace("'", "''")).append("'");
        return script.toString();
    }

    static List<Entry> parseCopilotLogs(File logDir) throws Exception {
        File[] logs = logDir.listFiles();
        if (logs == null) {
            return Collections.emptyList();
        }
        for (int i = 0; i < logs.length; i++) {
            File log = logs[i];
            if (log == null || !log.isFile() || !log.getName().endsWith(".log")) {
                continue;
            }
            List<Entry> parsed = parseCopilotLog(log);
            if (!parsed.isEmpty()) {
                return parsed;
            }
        }
        return Collections.emptyList();
    }

    private static List<Entry> parseCopilotLog(File log) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(log), "UTF-8"));
        try {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.indexOf("fetched model catalog") < 0) {
                    continue;
                }
                String payload = extractModelsPayload(line);
                if (payload == null) {
                    continue;
                }
                List<Entry> entries = parsePickerModels(unescapeJsonString(payload));
                if (!entries.isEmpty()) {
                    return entries;
                }
            }
        }
        finally {
            reader.close();
        }
        return Collections.emptyList();
    }

    static String extractModelsPayload(String line) {
        final String marker = "\"models\":\"";
        int start = line.indexOf(marker);
        if (start < 0) {
            return null;
        }
        int i = start + marker.length();
        StringBuilder raw = new StringBuilder();
        boolean escaped = false;
        for (; i < line.length(); i++) {
            char c = line.charAt(i);
            if (escaped) {
                raw.append('\\').append(c);
                escaped = false;
                continue;
            }
            if (c == '\\') {
                escaped = true;
                continue;
            }
            if (c == '"') {
                break;
            }
            raw.append(c);
        }
        return raw.toString();
    }

    static String unescapeJsonString(String value) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\' && i + 1 < value.length()) {
                char next = value.charAt(i + 1);
                if (next == '"' || next == '\\' || next == '/') {
                    out.append(next);
                    i++;
                    continue;
                }
                if (next == 'n') {
                    out.append('\n');
                    i++;
                    continue;
                }
            }
            out.append(c);
        }
        return out.toString();
    }

    static List<Entry> parsePickerModels(String json) {
        List<Entry> entries = new ArrayList<Entry>();
        entries.add(new Entry("auto", "\u81ea\u52a8"));
        if (json == null) {
            return entries.size() == 1 ? Collections.<Entry>emptyList() : entries;
        }
        int depth = 0;
        int start = -1;
        for (int i = 0; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '{') {
                if (depth == 0) {
                    start = i;
                }
                depth++;
            }
            else if (c == '}') {
                depth--;
                if (depth == 0 && start >= 0) {
                    String object = json.substring(start, i + 1);
                    if (object.indexOf("\"model_picker_enabled\":true") >= 0) {
                        String id = jsonStringField(object, "id");
                        String name = jsonStringField(object, "name");
                        if (id.length() > 0 && !containsId(entries, id)) {
                            String label = name.length() > 0 && !name.equals(id) ? name + " \u00b7 " + id : id;
                            entries.add(new Entry(id, label));
                        }
                    }
                    start = -1;
                }
                if (depth < 0) {
                    depth = 0;
                }
            }
        }
        return entries.size() > 1 ? entries : Collections.<Entry>emptyList();
    }

    private static boolean containsId(List<Entry> entries, String id) {
        for (int i = 0; i < entries.size(); i++) {
            if (id.equals(entries.get(i).id)) {
                return true;
            }
        }
        return false;
    }

    private static String jsonStringField(String object, String field) {
        String key = "\"" + field + "\":\"";
        int start = object.indexOf(key);
        if (start < 0) {
            return "";
        }
        int valueStart = start + key.length();
        int end = object.indexOf('"', valueStart);
        if (end < 0) {
            return "";
        }
        return object.substring(valueStart, end);
    }

    private static File cacheFile(String backend) {
        if (!isCliBackend(backend)) {
            return null;
        }
        String name = "cursor_cli".equalsIgnoreCase(backend) ? "cursor.tsv" : "copilot.tsv";
        return new File(new File(new DocearAiConfig().getAiHomeDirectory(), "cli_model_cache"), name);
    }

    private static List<Entry> readCacheFile(File file) {
        List<Entry> entries = new ArrayList<Entry>();
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(new FileInputStream(file), "UTF-8"));
            String line = reader.readLine();
            if (line == null) {
                return entries;
            }
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) {
                    continue;
                }
                entries.add(new Entry(line.substring(0, tab).trim(), line.substring(tab + 1).trim()));
            }
        }
        catch (Exception e) {
            LogUtils.warn("Could not read CLI model cache: " + e.getMessage());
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
        return entries;
    }

    private static void writeCache(String backend, List<Entry> entries) {
        File file = cacheFile(backend);
        if (file == null) {
            return;
        }
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        OutputStreamWriter writer = null;
        try {
            writer = new OutputStreamWriter(new FileOutputStream(file), "UTF-8");
            writer.write(String.valueOf(System.currentTimeMillis()));
            writer.write("\n");
            for (int i = 0; i < entries.size(); i++) {
                Entry entry = entries.get(i);
                writer.write(entry.id.replace('\t', ' '));
                writer.write('\t');
                writer.write(entry.label.replace('\t', ' ').replace('\n', ' '));
                writer.write("\n");
            }
            writer.flush();
        }
        catch (Exception e) {
            LogUtils.warn("Could not write CLI model cache: " + e.getMessage());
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

    private static boolean waitFor(Process process, long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            try {
                process.exitValue();
                return true;
            }
            catch (IllegalThreadStateException stillRunning) {
                try {
                    Thread.sleep(150L);
                }
                catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (int i = 0; i < children.length; i++) {
                    deleteTree(children[i]);
                }
            }
        }
        file.delete();
    }
}
