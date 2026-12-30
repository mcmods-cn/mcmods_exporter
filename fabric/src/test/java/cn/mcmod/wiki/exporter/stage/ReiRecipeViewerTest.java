package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.gson.JsonArray;
import dev.architectury.fluid.FluidStack;
import me.shedaniel.math.Rectangle;
import me.shedaniel.rei.api.client.gui.widgets.Slot;
import me.shedaniel.rei.api.common.entry.EntryStack;
import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReiRecipeViewerTest {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void preservesFluidTankAndStackComponentsThroughTheSharedWriter(@TempDir Path root) {
        var config = ExportConfig.fromSystemProperties(root, false, "all", ExportProfile.ALL);
        var context = new ExportContext(null, config, root, new ExportReport());
        var water = FluidStack.create(Fluids.WATER, 5_000_000_000L);
        var stack = new ItemStack(Items.DIAMOND, 3);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Variant"));
        var slots = new JsonArray();
        slots.add(ReiRecipeViewer.serializeSlot(context, 0, Slot.INPUT, new Rectangle(7, 13, 16, 58), List.of(entry(water))));
        slots.add(ReiRecipeViewer.serializeSlot(context, 1, Slot.OUTPUT, new Rectangle(80, 24, 16, 16), List.of(entry(stack))));
        var split = JeiLayoutTemplateJson.split(slots);
        var tank = split.templateSlots().get(0).getAsJsonObject();
        assertEquals("input_0", tank.get("slot_id").getAsString());
        assertEquals(tank.get("rect"), tank.get("visual_rect"));
        assertEquals(58, tank.getAsJsonObject("rect").get("height").getAsInt());
        var input = split.bindings().get(0).getAsJsonObject().getAsJsonArray("alternatives").get(0).getAsJsonObject();
        assertEquals("minecraft:water", input.get("resource_location").getAsString());
        assertEquals("fluid_stack", input.get("type").getAsString());
        assertEquals(5_000_000_000L, input.get("amount").getAsLong());
        var output = split.bindings().get(1).getAsJsonObject().getAsJsonArray("alternatives").get(0).getAsJsonObject();
        assertEquals("minecraft:diamond", output.get("item").getAsString());
        assertEquals(3, output.get("count").getAsInt());
        assertTrue(output.get("components").getAsString().contains("Variant"));
    }

    private static EntryStack<?> entry(Object value) {
        return (EntryStack<?>) Proxy.newProxyInstance(EntryStack.class.getClassLoader(), new Class<?>[]{EntryStack.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getIdentifier" -> null;
                case "isEmpty" -> false;
                case "getValue" -> value;
                default -> throw new AssertionError(method);
            });
    }
}
