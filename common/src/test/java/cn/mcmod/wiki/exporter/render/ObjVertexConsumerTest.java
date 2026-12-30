package cn.mcmod.wiki.exporter.render;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ObjVertexConsumerTest {
    @Test
    void exportsExplicitQuadUvAndDirection() {
        ObjVertexConsumer consumer = new ObjVertexConsumer();
        vertex(consumer, 0, 1, 0, 0, 0);
        vertex(consumer, 1, 1, 0, 1, 0);
        vertex(consumer, 1, 1, 1, 1, 1);
        vertex(consumer, 0, 1, 1, 0, 1);

        JsonObject mesh = consumer.meshJson("block_units", "source_texture_normalized");
        JsonObject face = mesh.getAsJsonArray("faces").get(0).getAsJsonObject();

        assertEquals(1, mesh.get("quad_count").getAsInt());
        assertEquals("up", face.get("direction").getAsString());
        assertEquals(4, face.getAsJsonArray("vertices").size());
        assertEquals(0.0D, face.getAsJsonObject("uv_bounds").get("u_min").getAsDouble());
        assertEquals(1.0D, face.getAsJsonObject("uv_bounds").get("u_max").getAsDouble());
    }

    @Test
    void failedModelWritePreservesPreviousOutput(@TempDir Path temporary) throws Exception {
        ObjVertexConsumer consumer = new ObjVertexConsumer();
        vertex(consumer, 0, 1, 0, 0, 0);
        Path model = temporary.resolve("model.obj");
        consumer.write(model, "fixture");
        String complete = Files.readString(model);

        assertThrows(NullPointerException.class, () -> consumer.write(model, null));

        assertEquals(complete, Files.readString(model));
        try (var entries = Files.list(temporary)) {
            assertEquals(1, entries.count());
        }
    }

    private static void vertex(
        ObjVertexConsumer consumer,
        double x,
        double y,
        double z,
        float u,
        float v
    ) {
        consumer.addVertex((float) x, (float) y, (float) z)
            .setUv(u, v)
            .setNormal(0.0F, 1.0F, 0.0F);
    }
}
