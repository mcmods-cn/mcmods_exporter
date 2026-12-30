package cn.mcmod.wiki.exporter.util;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class JsonFiles {
    public static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().setPrettyPrinting().create();

    private JsonFiles() {
    }

    // Minecraft 1.16 ships Gson 2.8.0, whose deepCopy methods are package-private.
    public static JsonElement copyTree(JsonElement value) {
        if (value.isJsonObject()) return copyTree(value.getAsJsonObject());
        if (value.isJsonArray()) return copyTree(value.getAsJsonArray());
        return value;
    }

    public static JsonArray copyTree(JsonArray value) {
        JsonArray copy = new JsonArray();
        value.forEach(element -> copy.add(copyTree(element)));
        return copy;
    }

    public static JsonObject copyTree(JsonObject value) {
        JsonObject copy = new JsonObject();
        value.entrySet().forEach(entry -> copy.add(entry.getKey(), copyTree(entry.getValue())));
        return copy;
    }

    public static void write(Path file, JsonElement json) throws IOException {
        writeAtomically(file, writer -> GSON.toJson(json, writer));
    }

    public static void writeSerialized(Path file, String json) throws IOException {
        writeAtomically(file, writer -> writer.write(json));
    }

    private static void writeAtomically(Path file, WriteContent content) throws IOException {
        ExportFiles.replace(file, temporary -> {
            try (BufferedWriter writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                content.write(writer);
            }
        });
    }

    @FunctionalInterface
    private interface WriteContent {
        void write(BufferedWriter writer) throws IOException;
    }
}
