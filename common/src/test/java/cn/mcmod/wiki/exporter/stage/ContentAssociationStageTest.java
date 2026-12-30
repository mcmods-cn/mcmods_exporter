package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.TestFiles;
import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.init.Bootstrap;
import net.minecraft.creativetab.CreativeTabs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class ContentAssociationStageTest {
    @Test
    void exportsVanillaTabsAndSkipsPersonalHotbarContents(@TempDir Path root) throws Exception {
        Bootstrap.register();
        ExportConfig config = ExportConfig.fromSystemProperties(root, false, "all", ExportProfile.ALL);
        ContentAssociationStage.exportCreativeTabs(new ExportContext(null, config, root, new ExportReport()));
        JsonObject json = new JsonParser().parse(TestFiles.readString(root.resolve("registries/creative_tabs.json"))).getAsJsonObject();
        LinkedHashMap<String, JsonObject> tabs = new LinkedHashMap<>();
        json.getAsJsonArray("entries").forEach(element -> {
            JsonObject tab = element.getAsJsonObject();
            assertNull(tabs.put(tab.get("id").getAsString(), tab));
        });
        assertEquals(CreativeTabs.CREATIVE_TAB_ARRAY.length, tabs.size());
        assertTrue(tabs.get("minecraft:hotbar").getAsJsonArray("items").size() == 0);
        assertTrue(tabs.get("minecraft:building_blocks").get("item_count").getAsInt() > 0);
        assertEquals(tabs.keySet().stream().sorted().collect(Collectors.toList()), tabs.keySet().stream().collect(Collectors.toList()));
    }

    @Test
    void retainsFabricAndForgeLabelNamespaces() {
        assertEquals("example:machines", ContentAssociationStage.tabId("example.machines", 12).toString());
        assertEquals("example:machines", ContentAssociationStage.tabId("example:machines", 13).toString());
    }
}
