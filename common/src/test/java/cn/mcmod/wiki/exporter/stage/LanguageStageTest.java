package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.TestFiles;
import cn.mcmod.wiki.exporter.config.*;
import cn.mcmod.wiki.exporter.task.*;
import com.google.gson.*;
import net.minecraft.client.resources.*;
import net.minecraft.client.resources.data.MetadataSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class LanguageStageTest {
    @Test void parsesClassicKeyValueWithoutLosingEqualsOrUnicode() throws Exception {
        String text = "\ufeff# heading\nitem.key=铁=Iron\nempty=\nignored\nn=%2$04d %.2f\nx=old\nx=new\n";
        Map<String,String> values = LanguageStage.parse(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)));
        assertEquals(4, values.size());
        assertEquals("铁=Iron", values.get("item.key"));
        assertEquals("", values.get("empty"));
        assertEquals("%2$s %s", values.get("n"));
        assertEquals("new", values.get("x"));
        assertEquals("zh_cn", LanguageStage.normalize("zh-CN"));
        assertEquals("lang/en_US.lang", LanguageStage.location("target", "lang/en_US.lang").getPath());
    }

    @Test void packPriorityPrecedesCaseAndDependencyTranslationsStayPrivate(@TempDir Path root) throws Exception {
        Path low = root.resolve("base"), high = root.resolve("i18n.zip");
        for (String name : new String[]{"target","dependency"}) {
            Path file = low.resolve("assets/" + name + "/lang/en_us.lang");
            Files.createDirectories(file.getParent());
            TestFiles.writeString(file, "same=base\n" + name + ".only=kept");
        }
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(high))) {
            for (String language : new String[]{"en_US","ru_ru","zh_CN"}) {
                zip.putNextEntry(new ZipEntry("assets/target/lang/" + language + ".lang"));
                zip.write(("same=pack " + language).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        SimpleReloadableResourceManager manager = new SimpleReloadableResourceManager(new MetadataSerializer());
        FileResourcePack top = new FileResourcePack(high.toFile());
        try {
            manager.reloadResources(Arrays.asList(new FolderResourcePack(low.toFile()), top));
            ExportContext context = new ExportContext(null, ExportConfig.fromSystemProperties(root, false, "target", ExportProfile.ALL),
                root, new ExportReport());
            LanguageStage stage = new LanguageStage();
            stage.prepare(context, manager, new TreeSet<>());
            assertTrue(context.languages().contains("ru_ru"));
            assertEquals(StageResult.MORE_WORK, stage.step(context));
            assertEquals(1, context.translations().size());
            while (stage.step(context) == StageResult.MORE_WORK) { }
            assertEquals("kept", context.translations().get("en_us").get("dependency.only"));
            assertEquals("pack en_US", context.translations().get("en_us").get("same"));
            JsonObject row = new JsonParser().parse(TestFiles.readString(root.resolve("translations/en_us.json"))).getAsJsonObject();
            assertEquals(2, row.get("translation_count").getAsInt());
            assertFalse(row.getAsJsonObject("translations").has("dependency.only"));
            assertEquals("pack zh_CN", context.translations().get("zh_cn").get("same"));
        } finally { top.close(); }
    }
}
