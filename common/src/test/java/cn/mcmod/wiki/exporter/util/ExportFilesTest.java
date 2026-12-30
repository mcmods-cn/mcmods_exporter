package cn.mcmod.wiki.exporter.util;

import cn.mcmod.wiki.exporter.TestFiles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ExportFilesTest {
    @Test
    void failedResourceClosePreservesBytesWrittenByAnEarlierStage(@TempDir Path directory) throws IOException {
        Path texture = TestFiles.writeString(directory.resolve("shared.png"), "original texture");

        assertThrows(IOException.class, () -> ExportFiles.copy(texture,
            () -> new ByteArrayInputStream(new byte[]{1, 2, 3}) {
                @Override
                public void close() throws IOException {
                    throw new IOException("pack close failed");
                }
            }));

        assertEquals("original texture", TestFiles.readString(texture));
        try (Stream<Path> entries = Files.list(directory)) {
            assertEquals(1, entries.count());
        }
    }
}
