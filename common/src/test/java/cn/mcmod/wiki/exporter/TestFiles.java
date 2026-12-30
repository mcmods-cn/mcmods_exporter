package cn.mcmod.wiki.exporter;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class TestFiles {
    private TestFiles() {}

    public static Path writeString(Path path, String text) throws IOException {
        return writeString(path, text, StandardCharsets.UTF_8);
    }

    public static Path writeString(Path path, String text, Charset charset) throws IOException {
        return Files.write(path, text.getBytes(charset));
    }

    public static String readString(Path path) throws IOException {
        return readString(path, StandardCharsets.UTF_8);
    }

    public static String readString(Path path, Charset charset) throws IOException {
        return new String(Files.readAllBytes(path), charset);
    }
}
