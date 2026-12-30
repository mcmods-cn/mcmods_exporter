package cn.mcmod.wiki.exporter.task;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.TagParser;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class StackComponentsTest {
    @Test
    void persistentComponentsRoundTripIncludingRemovedDefaults(@TempDir Path root) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var config = ExportConfig.fromSystemProperties(root, false, "minecraft", ExportProfile.DATA);
        var context = new ExportContext(null, config, root, new ExportReport());
        var stack = new ItemStack(Items.DIAMOND_PICKAXE);
        assertFalse(context.stackJson(stack).has("components"));
        stack.set(DataComponents.DAMAGE, 19);
        stack.remove(DataComponents.ATTRIBUTE_MODIFIERS);
        var json = context.stackJson(stack);
        var encoded = TagParser.parseTag(json.get("components").getAsString());
        var decoded = DataComponentPatch.CODEC.parse(NbtOps.INSTANCE, encoded).getOrThrow();
        assertEquals(stack.getComponentsPatch(), decoded);
    }
}
