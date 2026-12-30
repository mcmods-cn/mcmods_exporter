package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.*;
import cn.mcmod.wiki.exporter.task.*;
import com.google.gson.*;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.oredict.OreDictionary;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class ClassicStacksTest {
    private ExportContext context;

    @BeforeEach void setup(@TempDir Path directory) {
        Bootstrap.register();
        context = new ExportContext(null, ExportConfig.fromSystemProperties(directory,false,"minecraft",ExportProfile.ALL),
            directory, new ExportReport());
    }

    @Test void allSixteenWoolColorsHaveSeparateAddressesAndWildcardAlternatives() {
        Map<ResourceLocation,ItemStack> variants = context.stacks().variants(Item.getItemFromBlock(Blocks.WOOL));
        assertEquals(16, variants.size());
        assertTrue(variants.containsKey(new ResourceLocation("minecraft:wool")));
        Set<String> names = new HashSet<>();
        for (Map.Entry<ResourceLocation,ItemStack> entry : variants.entrySet()) {
            String path = context.stackJson(entry.getValue()).get("item").getAsString();
            assertEquals(entry.getKey().toString(), path);
            assertTrue(names.add(path));
        }
        assertTrue(names.contains("minecraft:wool/__meta/15"));
        ItemStack wildcard = new ItemStack(Blocks.WOOL,3,OreDictionary.WILDCARD_VALUE);
        List<ItemStack> expanded = context.stacks().expand(wildcard);
        assertEquals(16, expanded.size());
        for (ItemStack stack : expanded) assertEquals(3, stack.getCount());
    }

    @Test void variantAddressIsStableAndNbtDoesNotCollide() {
        ResourceLocation base = new ResourceLocation("thermalfoundation:material");
        assertEquals("thermalfoundation:material/__meta/128", ClassicStacks.variant(base,128,null).toString());
        assertNotEquals(ClassicStacks.variant(base,128,"{a:1}"), ClassicStacks.variant(base,128,"{a:2}"));
        ItemStack stack = new ItemStack(Blocks.WOOL,4,5);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("name","frost");
        stack.setTagCompound(tag);
        JsonObject row = context.stackJson(stack);
        assertEquals("minecraft:wool/__meta/5", row.get("item").getAsString());
        assertEquals(tag.toString(),row.get("nbt_snbt").getAsString());
        assertEquals(4,row.get("count").getAsInt());
        assertFalse(row.has("metadata"), "Strict recipe stack schema has no metadata property");
    }

    @Test void oreDictionaryMapsToUniqueOrderedTagMembers() {
        assertEquals("forge:oredict/ingot_copper", TagStage.idFor("ingotCopper"));
        assertEquals("forge:oredict/plank_wood", TagStage.idFor("plankWood"));
        assertEquals("forge:oredict/dust_tiny_iron", TagStage.idFor("dustTinyIron"));
        Set<String> values = new TreeSet<>(Arrays.asList("minecraft:wool/__meta/6","minecraft:wool","minecraft:wool"));
        JsonArray tags = new JsonArray();
        TagStage.append(context,tags,TagStage.idFor("wool"),values,"wool");
        TagStage.append(context,tags,TagStage.idFor("other"),Collections.singleton("other:stone"),"other");
        assertEquals(1,tags.size());
        JsonObject row = tags.get(0).getAsJsonObject();
        assertEquals(2,row.get("value_count").getAsInt());
        assertEquals("minecraft:wool", row.getAsJsonArray("values").get(0).getAsString());
    }
}
