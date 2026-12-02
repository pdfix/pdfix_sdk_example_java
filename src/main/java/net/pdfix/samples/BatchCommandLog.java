////////////////////////////////////////////////////////////////////////////////////////////////////
// BatchCommandLog.java
// Copyright (c) 2026 PDFix. All Rights Reserved.
////////////////////////////////////////////////////////////////////////////////////////////////////

// Example how to log the result of a batch command (PsCommand).
//
// After PsCommand.Run(), PsCommand.SaveOutputToStream() returns a JSON with the result (status and
// report of changes) of every action of the batch. This example writes it as a readable log:
//
//   Summary:
//     [OK]     Fix Table Tag (tags: 3)
//     [OK]     Artifact Untagged Content (page_objects: 71)
//     [OK]     Fix Fonts (fonts: 4)
//     ...
//
// Note: the C++, C# and Python versions of this example also log the progress while the command
// runs (kEventProgressDidChange, the text PDFix Desktop shows in its status bar). The Java binding
// does not support Pdfix.RegisterEvent yet, so this version logs only the summary after the run.

package net.pdfix.samples;

import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import net.pdfix.pdfixlib.*;

public class BatchCommandLog {

    // Writes every line to the console and to the log file.
    private static class Log implements AutoCloseable {
        private final PrintWriter file;

        Log(String path) throws Exception {
            file = new PrintWriter(
                    new OutputStreamWriter(new FileOutputStream(path), StandardCharsets.UTF_8));
        }

        void write(String line) {
            System.out.println(line);
            file.println(line);
        }

        @Override
        public void close() {
            file.close();
        }
    }

    // Reads the command output JSON (PsCommand.SaveOutputToStream), null when there is none.
    private static JsonObject readOutput(Pdfix pdfix, PsCommand command) {
        PsStream stm = pdfix.CreateMemStream();
        if (stm == null) {
            return null;
        }
        try {
            if (!command.SaveOutputToStream(stm, PsDataFormat.kDataFormatJson, Pdfix.kSaveUncompressed)) {
                return null;
            }
            byte[] buffer = new byte[stm.GetSize()];
            if (buffer.length == 0 || !stm.Read(0, buffer)) {
                return null;
            }
            JsonElement json = JsonParser.parseString(new String(buffer, StandardCharsets.UTF_8));
            return json.isJsonObject() ? json.getAsJsonObject() : null;
        } catch (JsonParseException ex) {
            return null; // no or invalid output, nothing to summarize
        } finally {
            stm.Destroy();
        }
    }

    // string or number value of a JSON property, null when missing
    private static String getString(JsonObject obj, String name) {
        JsonElement value = obj.get(name);
        return (value != null && value.isJsonPrimitive()) ? value.getAsString() : null;
    }

    // Writes the result of every action of the batch.
    private static void logSummary(Pdfix pdfix, PsCommand command, Log log) {
        JsonObject output = readOutput(pdfix, command);
        if (output == null || !output.has("commands") || !output.get("commands").isJsonArray()) {
            return;
        }
        JsonArray commands = output.getAsJsonArray("commands");

        log.write("Summary:");
        for (JsonElement item : commands) {
            if (!item.isJsonObject()) {
                continue;
            }
            JsonObject cmd = item.getAsJsonObject();
            String title = getString(cmd, "title");
            if (title == null || title.isEmpty()) {
                title = getString(cmd, "name");
            }
            if (title == null || title.isEmpty()) {
                title = "action";
            }

            int exitCode = 0;
            String message = "";
            if (cmd.has("status") && cmd.get("status").isJsonObject()) {
                JsonObject status = cmd.getAsJsonObject("status");
                try {
                    exitCode = Integer.parseInt(getString(status, "exit_code"));
                } catch (NumberFormatException ex) {
                    exitCode = 0;
                }
                String msg = getString(status, "message");
                message = (msg != null) ? msg : "";
            }

            if (exitCode != 0) {
                log.write("  [FAILED] " + title + " - " + message);
                continue;
            }

            List<String> changes = new ArrayList<>();
            if (cmd.has("report") && cmd.get("report").isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : cmd.getAsJsonObject("report").entrySet()) {
                    changes.add(entry.getKey() + ": " + entry.getValue().getAsString());
                }
            }
            log.write("  [OK]     " + title
                    + (changes.isEmpty() ? "" : " (" + String.join(", ", changes) + ")"));
        }
    }

    // Run a batch command (JSON with "actions") on a PDF and write the result of every action to
    // the console and to logPath.
    public static void run(
            String openPath, // source PDF document
            String savePath, // output PDF document
            String commandPath, // batch command JSON (e.g. make-accessible.json)
            String logPath // output log file
    ) throws Exception {

        Pdfix pdfix = new Pdfix();
        PdfDoc doc = null;
        PsStream cmdStm = null;

        try (Log log = new Log(logPath)) {
            log.write("Batch command: " + commandPath);
            log.write("Document: " + openPath);

            doc = pdfix.OpenDoc(openPath, "");
            if (doc == null) {
                throw new Exception(pdfix.GetError());
            }

            PsCommand command = doc.GetCommand();
            if (command == null) {
                throw new Exception(pdfix.GetError());
            }

            cmdStm = pdfix.CreateFileStream(commandPath, PsFileMode.kPsReadOnly);
            if (cmdStm == null || !command.LoadParamsFromStream(cmdStm, PsDataFormat.kDataFormatJson)) {
                throw new Exception(pdfix.GetError());
            }

            log.write("Running...");
            long start = System.currentTimeMillis();
            boolean ok = command.Run();
            String error = ok ? "" : pdfix.GetError(); // read the SDK error before other calls reset it
            log.write("Finished in " + (System.currentTimeMillis() - start) + " ms");

            // the output is available also when an action failed
            logSummary(pdfix, command, log);

            if (!ok) {
                log.write("Batch command failed: " + error);
                throw new Exception(error);
            }

            if (!doc.Save(savePath, Pdfix.kSaveFull)) {
                throw new Exception(pdfix.GetError());
            }
            log.write("Saved: " + savePath);

        } finally {
            if (cmdStm != null) {
                cmdStm.Destroy();
            }
            if (doc != null) {
                doc.Close();
            }
            pdfix.Destroy();
        }
    }
}
