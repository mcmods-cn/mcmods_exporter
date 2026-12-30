package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.render.ObjVertexConsumer;
import net.minecraft.client.model.*;
import org.junit.jupiter.api.Test;
import com.google.gson.*;
import static org.junit.jupiter.api.Assertions.*;

class BlockEntityModelStageTest {
    @Test void nestedPartsUsePivotRotationAndAreNotEmittedTwice() {
        ModelBase model = new ModelBase() {};
        ModelRenderer root = new ModelRenderer(model, 0, 0);
        root.setRotationPoint(16,0,0);
        root.rotateAngleZ = (float) Math.PI / 2;
        ModelRenderer child = new ModelRenderer(model, 0, 0);
        child.setRotationPoint(16,0,0);
        child.addBox(0,0,0,16,8,4);
        root.addChild(child);
        ObjVertexConsumer mesh = ClassicModel.mesh(model);
        assertEquals(6, mesh.faceCount());
        assertEquals(24, mesh.vertexCount());
        for (JsonElement face : mesh.meshJson("block_units", "source_texture_normalized").getAsJsonArray("faces")) {
            for (JsonElement point : face.getAsJsonObject().getAsJsonArray("vertices")) {
                JsonArray p = point.getAsJsonObject().getAsJsonArray("position");
                assertTrue(p.get(0).getAsDouble() > .49 && p.get(0).getAsDouble() < 1.01);
                assertTrue(p.get(1).getAsDouble() > .99 && p.get(1).getAsDouble() < 2.01);
            }
        }
        root.isHidden = true;
        assertEquals(0, ClassicModel.mesh(model).faceCount());
    }
}
