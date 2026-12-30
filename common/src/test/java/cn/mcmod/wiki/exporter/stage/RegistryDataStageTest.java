package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.TestFiles;
import cn.mcmod.wiki.exporter.util.JsonFiles;
import com.google.common.collect.ImmutableList;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistryDataStageTest {
    @Test
    void qualifiedKeyIdsRetainTheDeclaredOwnerAndOriginalTranslationKey() {
        java.util.List<String> owners = java.util.Arrays.asList("minecraft", "tools", "example");
        assertEquals("minecraft", RegistryDataStage.mappingOwner("key.jump", "key.categories.misc", owners, true));
        assertEquals("minecraft.key.jump", RegistryDataStage.mappingId("key.jump", "minecraft"));
        assertEquals("example", RegistryDataStage.mappingOwner("key.example.jump", "key.categories.tools", owners, false));
        assertEquals("key.example.jump", RegistryDataStage.mappingId("key.example.jump", "example"));
        assertEquals("example", RegistryDataStage.mappingOwner("key.action", "key.categories.example", owners, false));
        assertEquals("example.key.action", RegistryDataStage.mappingId("key.action", "example"));
        assertEquals("example.action", RegistryDataStage.mappingId("example.action", "example"));
        assertEquals("key.jump", RegistryDataStage.mappingId("key.jump", null));
    }

    @Test
    void keyMappingOwnershipUsesWholeTranslationKeySegments() {
        assertTrue(RegistryDataStage.keyTranslationMatchesNamespaces("key.mekanism.mode", ImmutableList.of("mekanism")));
        assertTrue(RegistryDataStage.keyTranslationMatchesNamespaces("key.categories.create", ImmutableList.of("create")));
        assertFalse(RegistryDataStage.keyTranslationMatchesNamespaces("key.some_create_addon.mode", ImmutableList.of("create")));
        assertFalse(RegistryDataStage.keyTranslationMatchesNamespaces("key.minecraft.jump", ImmutableList.of("mekanism")));
    }

    @Test
    void registryCaptureYieldsBetweenObjectsInSourceOrder() {
        List<String> visited = new ArrayList<>();
        RegistryDataStage.RegistryDump<String> dump = new RegistryDataStage.RegistryDump<>("items",
            () -> ImmutableList.of("minecraft:acacia_boat", "other:boat", "minecraft:oak_boat"), id -> {
                visited.add(id);
                if (id.startsWith("other:")) {
                    return null;
                }
                JsonObject entry = new JsonObject();
                entry.addProperty("id", id);
                return entry;
            });

        assertTrue(dump.captureNext());
        assertTrue(visited.isEmpty());
        assertTrue(dump.captureNext());
        assertEquals(ImmutableList.of("minecraft:acacia_boat"), visited);
        assertTrue(dump.captureNext());
        assertEquals(ImmutableList.of("minecraft:acacia_boat", "other:boat"), visited);
        assertTrue(dump.captureNext());
        assertEquals(ImmutableList.of("minecraft:acacia_boat", "other:boat", "minecraft:oak_boat"), visited);
        assertFalse(dump.captureNext());
    }

    @Test
    void registryOutputYieldsAndMatchesOriginalGsonBytes(@TempDir Path root) throws IOException {
        JsonObject first = new JsonObject();
        first.addProperty("id", "minecraft:acacia_boat");
        first.addProperty("known_zero", 0);
        first.add("unknown", JsonNull.INSTANCE);
        first.addProperty("description", "冰\n<&\"\u2028\u2029");
        JsonObject last = new JsonObject();
        last.addProperty("id", "minecraft:oak_boat");
        RegistryDataStage.RegistryDump<JsonObject> dump = captured(ImmutableList.of(first, new JsonObject(), last));

        JsonArray entries = new JsonArray();
        entries.add(first);
        entries.add(last);
        JsonObject original = new JsonObject();
        original.addProperty("schema_version", "mcmods-registry/v1");
        original.addProperty("registry", "items");
        original.addProperty("count", 2);
        original.add("entries", entries);
        Path expected = root.resolve("original.json");
        JsonFiles.write(expected, original);

        Path target = root.resolve("registries/items.json");
        assertTrue(dump.writeNext(root), "header");
        assertFalse(Files.exists(target));
        assertTrue(dump.writeNext(root), "first row");
        assertFalse(Files.exists(target));
        assertTrue(dump.writeNext(root), "second row");
        assertFalse(Files.exists(target));
        assertFalse(dump.writeNext(root), "close and publish");
        assertArrayEquals(Files.readAllBytes(expected), Files.readAllBytes(target));
        try (Stream<Path> files = Files.list(target.getParent())) {
            assertEquals(ImmutableList.of(target), files.collect(Collectors.toList()));
        }
    }

    @Test
    void discardingDuringWritePreservesPublishedFileAndRemovesTemporary(@TempDir Path root) throws IOException {
        Path directory = Files.createDirectory(root.resolve("registries"));
        Path target = TestFiles.writeString(directory.resolve("items.json"), "previous export");
        JsonObject row = new JsonObject();
        row.addProperty("id", "minecraft:oak_boat");
        RegistryDataStage.RegistryDump<JsonObject> dump = captured(ImmutableList.of(row));

        assertTrue(dump.writeNext(root));
        assertTrue(dump.writeNext(root));
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(2, files.count());
        }
        assertEquals("previous export", TestFiles.readString(target));
        dump.discard();
        dump.discard();
        assertEquals("previous export", TestFiles.readString(target));
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(ImmutableList.of(target), files.collect(Collectors.toList()));
        }
    }

    @Test
    void failedPublicationLetsStageDiscardItsTemporaryWithoutTouchingTarget(@TempDir Path root) throws IOException {
        Path directory = Files.createDirectory(root.resolve("registries"));
        Path target = Files.createDirectory(directory.resolve("items.json"));
        Path original = TestFiles.writeString(target.resolve("original"), "preserve me");
        RegistryDataStage.RegistryDump<JsonObject> dump = captured(ImmutableList.of());

        assertTrue(dump.writeNext(root));
        assertThrows(IOException.class, () -> dump.writeNext(root));
        dump.discard();
        assertEquals("preserve me", TestFiles.readString(original));
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(ImmutableList.of(target), files.collect(Collectors.toList()));
        }
    }

    private static RegistryDataStage.RegistryDump<JsonObject> captured(List<JsonObject> rows) {
        RegistryDataStage.RegistryDump<JsonObject> dump = new RegistryDataStage.RegistryDump<>("items", () -> rows, row -> row.size() == 0 ? null : row);
        while (dump.captureNext()) {
            // Match the production capture sequence before any output step.
        }
        return dump;
    }
}
