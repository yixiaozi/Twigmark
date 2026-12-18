package org.docear.plugin.ai.backend;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.docear.plugin.ai.DocearAiConfig;
import org.freeplane.core.util.LogUtils;

/**
 * Cursor Agent CLI（agent）聊天后端。
 * 提示词写入临时文件再交给 CLI，避免 Windows 命令行长度限制。
 * 使用只读的 ask 模式，不改工作区文件。
 */
public class CursorCliBackend implements AiBackend {

    private static final long PROCESS_TIMEOUT_MILLIS = 180000L;
    private static final String WRAPPER_JS =
            "var fs = require('fs');\n"
                    + "var prompt = fs.readFileSync(process.argv[2], 'utf8');\n"
                    + "var agentIndex = process.argv[3];\n"
                    + "var flags = process.argv.slice(4);\n"
                    + "var argv = [process.execPath, agentIndex];\n"
                    + "for (var i = 0; i < flags.length; i++) { argv.push(flags[i]); }\n"
                    + "argv.push(prompt);\n"
                    + "process.argv = argv;\n"
                    + "require(agentIndex);\n";

    private volatile Process activeProcess;
    private volatile boolean cancelRequested;

    @Override
    public List<String> generateSubNodes(String prompt, int count) {
        String output = chat(prompt);
        List<String> lines = new ArrayList<String>();
        if (output == null || output.length() == 0) {
            return lines;
        }
        String[] parts = output.split("\\r?\\n");
        for (int i = 0; i < parts.length && lines.size() < count; i++) {
            String line = parts[i].trim();
            if (line.length() > 0) {
                lines.add(line);
            }
        }
        return lines;
    }

    @Override
    public String chat(String message) {
        if (message == null || message.trim().length() == 0) {
            return "";
        }
        final StringBuilder full = new StringBuilder();
        chatStreaming(message.trim(), new AiChatStreamListener() {
            public void onChunk(String chunk) {
                full.append(chunk);
            }

            public void onComplete(String fullText) {
            }

            public void onError(String message) {
            }

            public boolean isCancelled() {
                return false;
            }
        });
        return full.toString().trim();
    }

    @Override
    public void chatStreaming(String message, AiChatStreamListener listener) {
        if (message == null || message.trim().length() == 0) {
            if (listener != null) {
                listener.onComplete("");
            }
            return;
        }
        runAgent(message.trim(), listener);
    }

    @Override
    public void cancelCurrentRequest() {
        cancelRequested = true;
        Process process = activeProcess;
        if (process != null) {
            process.destroy();
        }
    }

    @Override
    public boolean isAvailable() {
        return CliModelCatalog.locateCursorInstall() != null;
    }

    private void runAgent(String prompt, AiChatStreamListener listener) {
        cancelRequested = false;
        File[] install = CliModelCatalog.locateCursorInstall();
        if (install == null) {
            if (listener != null) {
                listener.onError("\u672a\u68c0\u6d4b\u5230 Cursor CLI\u3002");
                listener.onComplete("");
            }
            return;
        }
        File promptFile = null;
        File wrapperFile = null;
        File workspace = null;
        Process process = null;
        BufferedReader reader = null;
        try {
            workspace = new File(System.getProperty("java.io.tmpdir"),
                    "twigmark-cursor-" + System.currentTimeMillis());
            workspace.mkdirs();
            promptFile = writeUtf8(File.createTempFile("docear_cursor_prompt_", ".txt"), prompt);
            wrapperFile = writeUtf8(File.createTempFile("docear_cursor_wrap_", ".js"), WRAPPER_JS);

            List<String> command = new ArrayList<String>();
            command.add(install[0].getAbsolutePath());
            command.add(wrapperFile.getAbsolutePath());
            command.add(promptFile.getAbsolutePath());
            command.add(install[1].getAbsolutePath());
            command.add("-p");
            command.add("--mode");
            command.add("ask");
            command.add("--output-format");
            command.add("text");
            command.add("--trust");
            command.add("--sandbox");
            command.add("disabled");
            command.add("--workspace");
            command.add(workspace.getAbsolutePath());
            String model = new DocearAiConfig().getCliModel("cursor_cli");
            if (model != null && model.length() > 0) {
                command.add("--model");
                command.add(model);
            }

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.redirectErrorStream(true);
            pb.directory(workspace);
            process = pb.start();
            activeProcess = process;

            final StringBuilder output = new StringBuilder();
            reader = new BufferedReader(new InputStreamReader(process.getInputStream(), "UTF-8"));
            final BlockingQueue<String> lineQueue = new LinkedBlockingQueue<String>();
            final AtomicBoolean readerFinished = new AtomicBoolean(false);
            final BufferedReader streamReader = reader;
            Thread readerThread = new Thread(new Runnable() {
                public void run() {
                    try {
                        String nextLine;
                        while ((nextLine = streamReader.readLine()) != null) {
                            lineQueue.put(nextLine);
                        }
                    }
                    catch (Exception e) {
                        LogUtils.warn("Cursor CLI reader stopped: " + e.getMessage());
                    }
                    finally {
                        readerFinished.set(true);
                    }
                }
            }, "CursorCliReader");
            readerThread.setDaemon(true);
            readerThread.start();

            long deadline = System.currentTimeMillis() + PROCESS_TIMEOUT_MILLIS;
            while (true) {
                if (cancelRequested || (listener != null && listener.isCancelled())) {
                    process.destroy();
                    readerThread.interrupt();
                    finish(listener, output.toString().trim(), "\u5df2\u53d6\u6d88\u751f\u6210\u3002");
                    return;
                }
                if (System.currentTimeMillis() >= deadline) {
                    process.destroy();
                    readerThread.interrupt();
                    finish(listener, output.toString().trim(), "\u8bf7\u6c42\u8d85\u65f6\u3002");
                    return;
                }
                String line = lineQueue.poll(500, TimeUnit.MILLISECONDS);
                if (line == null) {
                    if (readerFinished.get() && lineQueue.isEmpty()) {
                        break;
                    }
                    continue;
                }
                String chunk = line + "\n";
                output.append(chunk);
                if (listener != null) {
                    listener.onChunk(chunk);
                }
            }
            if (!waitFor(process, 5000L)) {
                process.destroy();
            }
            String result = output.toString().trim();
            if (looksLikeAuthFailure(result)) {
                finish(listener, "", "Cursor \u672a\u767b\u5f55\u6216\u5df2\u8fc7\u671f\uff0c\u8bf7\u5148\u6267\u884c agent login\u3002");
                return;
            }
            if (result.startsWith("Error:") && result.length() < 400) {
                finish(listener, "", result);
                return;
            }
            if (listener != null) {
                listener.onComplete(result);
            }
        }
        catch (Exception e) {
            LogUtils.severe("Error calling Cursor CLI: " + e.getMessage());
            finish(listener, "", "\u8c03\u7528\u5931\u8d25: " + e.getMessage());
        }
        finally {
            activeProcess = null;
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
            deleteQuietly(promptFile);
            deleteQuietly(wrapperFile);
            deleteTree(workspace);
        }
    }

    private static void finish(AiChatStreamListener listener, String text, String error) {
        if (listener == null) {
            return;
        }
        if (error != null && error.length() > 0) {
            listener.onError(error);
        }
        listener.onComplete(text == null ? "" : text);
    }

    private static boolean looksLikeAuthFailure(String result) {
        if (result == null || result.length() == 0) {
            return false;
        }
        String lower = result.toLowerCase();
        return lower.indexOf("agent login") >= 0
                || lower.indexOf("not logged") >= 0
                || lower.indexOf("authentication required") >= 0
                || lower.indexOf("cursor_api_key") >= 0;
    }

    private static File writeUtf8(File file, String text) throws Exception {
        FileOutputStream fos = new FileOutputStream(file);
        try {
            OutputStreamWriter writer = new OutputStreamWriter(fos, "UTF-8");
            writer.write(text == null ? "" : text);
            writer.flush();
            writer.close();
        }
        finally {
            fos.close();
        }
        return file;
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

    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            file.delete();
        }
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
