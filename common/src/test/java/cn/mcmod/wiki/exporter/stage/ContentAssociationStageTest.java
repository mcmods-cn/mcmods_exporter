package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.CreativeModeTab;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.*;

class ContentAssociationStageTest {
    @Test
    void exportsVanillaTabsAndSkipsPersonalHotbarContents(@TempDir Path root) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var config = ExportConfig.fromSystemProperties(root, false, "all", ExportProfile.ALL);
        ContentAssociationStage.exportCreativeTabs(new ExportContext(null, config, root, new ExportReport()));
        var json = JsonParser.parseString(Files.readString(root.resolve("registries/creative_tabs.json"))).getAsJsonObject();
        var tabs = new LinkedHashMap<String, JsonObject>();
        json.getAsJsonArray("entries").forEach(element -> {
            var tab = element.getAsJsonObject();
            assertNull(tabs.put(tab.get("id").getAsString(), tab));
        });
        assertEquals(CreativeModeTab.TABS.length, tabs.size());
        assertTrue(tabs.get("minecraft:hotbar").getAsJsonArray("items").isEmpty());
        assertTrue(tabs.get("minecraft:building_blocks").get("item_count").getAsInt() > 0);
        assertEquals(tabs.keySet().stream().sorted().toList(), tabs.keySet().stream().toList());
    }

    @Test
    void retainsFabricAndForgeLabelNamespaces() {
        assertEquals("example:machines", ContentAssociationStage.tabId("example.machines", 12).toString());
        assertEquals("example:machines", ContentAssociationStage.tabId("example:machines", 13).toString());
    }
}
