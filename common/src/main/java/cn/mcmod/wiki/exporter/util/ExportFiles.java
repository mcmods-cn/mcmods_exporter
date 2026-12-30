package cn.mcmod.wiki.exporter.util;

import com.google.common.io.ByteStreams;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Staged files become visible to later stages and the archiver only after their writer closes. */
public final class ExportFiles {
    // Tilde is outside Minecraft's resource path alphabet.
    private static final String TEMPORARY_PREFIX = ".mcmods-write~";
    private static final String TEMPORARY_SUFFIX = ".tmp";

    private ExportFiles() {
    }

    @FunctionalInterface
    public interface InputSource {
        InputStream get() throws IOException;
    }

    public static void copy(Path file, InputSource source) throws IOException {
        replace(file, temporary -> {
            try (InputStream input = source.get(); OutputStream output = Files.newOutputStream(temporary)) {
                ByteStreams.copy(input, output);
            }
        });
    }

    public static void replace(Path file, WriteFile content) throws IOException {
        try (StagedWrite staged = stage(file)) {
            content.write(staged.temporary());
            staged.commit();
        }
    }

    public static StagedWrite stage(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), TEMPORARY_PREFIX, TEMPORARY_SUFFIX);
        return new StagedWrite(file, temporary);
    }

    public static final class StagedWrite implements AutoCloseable {
        private final Path file;
        private final Path temporary;
        private boolean committed;

        private StagedWrite(Path file, Path temporary) {
            this.file = file;
            this.temporary = temporary;
        }

        public Path temporary() {
            return temporary;
        }

        /** Publish after the writer has closed successfully. */
        public void commit() throws IOException {
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
            committed = true;
        }

        @Override
        public void close() throws IOException {
            if (!committed) {
                Files.deleteIfExists(temporary);
            }
        }
    }

    static boolean isUnfinishedWrite(Path file) {
        String name = file.getFileName().toString();
        return name.startsWith(TEMPORARY_PREFIX) && name.endsWith(TEMPORARY_SUFFIX);
    }

    @FunctionalInterface
    public interface WriteFile {
        void write(Path temporary) throws IOException;
    }
}
