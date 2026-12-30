package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;
import net.minecraft.init.Bootstrap;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.item.ItemStack;
import net.minecraft.init.Items;
import net.minecraft.village.MerchantRecipe;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TradeDataStageTest {
    @Test
    void samplesTypedListingsDeterministicallyAndRetainsHealthyOffers(@TempDir Path root) {
        Bootstrap.register();
        ExportConfig config = ExportConfig.fromSystemProperties(root, false, "minecraft", ExportProfile.DATA);
        ExportContext context = new ExportContext(null, config, root, new ExportReport());
        ResourceLocation profession = new ResourceLocation("minecraft", "farmer");
        EntityVillager.ITradeList healthy = (entity, list, random) -> list.add(new MerchantRecipe(
            new ItemStack(Items.EMERALD), new ItemStack(Items.BREAD, random.nextInt(12) + 1)
        ));
        EntityVillager.ITradeList broken = (entity, list, random) -> {
            throw new IllegalArgumentException("fixture listing failed");
        };
        java.util.List<EntityVillager.ITradeList> factories = java.util.Arrays.asList(broken, healthy);
        JsonArray offers = TradeDataStage.sample(context, profession, 1, factories, null);
        assertEquals(offers, TradeDataStage.sample(context, profession, 1, factories, null));
        assertEquals(1, offers.size());
        JsonObject offer = offers.get(0).getAsJsonObject();
        assertEquals(1, offer.get("listing_index").getAsInt());
        JsonObject result = offer.getAsJsonObject("result");
        assertEquals("minecraft:bread", result.get("item").getAsString());
        assertTrue(result.get("count").getAsInt() >= 1 && result.get("count").getAsInt() <= 12);
    }
}
