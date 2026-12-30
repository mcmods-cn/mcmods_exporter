package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.mixin.ChestPartsAccess;
import cn.mcmod.wiki.exporter.render.ObjVertexConsumer;
import net.minecraft.client.renderer.blockentity.ChestRenderer;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChestUvModelTest {
    @Test
    void singleAndDoubleChestLayersExposeCompleteQuadUvs() {
        ChestRenderer<?> renderer = new ChestRenderer<>(null);
        // JUnit has no Mixin transformer. Bind the accessors to the mapped fields directly.
        ChestPartsAccess parts = (ChestPartsAccess) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[]{ChestPartsAccess.class}, (self, method, args) -> {
                Field field = ChestRenderer.class.getDeclaredField(method.getName().substring(7));
                field.setAccessible(true);
                return field.get(renderer);
            });
        ObjVertexConsumer single = BlockEntityModelStage.captureChest(parts, "single");
        ObjVertexConsumer left = BlockEntityModelStage.captureChest(parts, "left");
        ObjVertexConsumer right = BlockEntityModelStage.captureChest(parts, "right");

        assertEquals(18, single.faceCount());
        assertEquals(18, left.faceCount());
        assertEquals(18, right.faceCount());
        assertTrue(single.meshJson("block_units", "source_texture_normalized")
            .getAsJsonArray("faces")
            .get(0)
            .getAsJsonObject()
            .has("uv_bounds"));
    }
}
