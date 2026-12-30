package cn.mcmod.wiki.exporter.stage;

import net.minecraft.client.model.ModelChest;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ChestUvModelTest {
    @Test void chestModelBoxesHaveNondegenerateUvAndUnitNormals() {
        JsonObject mesh = ClassicModel.mesh(new ModelChest()).meshJson("block_units", "source_texture_normalized");
        assertEquals(18, mesh.get("quad_count").getAsInt());
        for (JsonElement face : mesh.getAsJsonArray("faces")) {
            JsonObject bounds = face.getAsJsonObject().getAsJsonObject("uv_bounds");
            assertTrue(bounds.get("u_max").getAsDouble() > bounds.get("u_min").getAsDouble());
            assertTrue(bounds.get("v_max").getAsDouble() > bounds.get("v_min").getAsDouble());
            JsonArray normal = face.getAsJsonObject().getAsJsonArray("vertices").get(0).getAsJsonObject().getAsJsonArray("normal");
            double norm = 0;
            for (JsonElement v : normal) norm += v.getAsDouble() * v.getAsDouble();
            assertEquals(1, norm, .00001);
        }
    }
}
