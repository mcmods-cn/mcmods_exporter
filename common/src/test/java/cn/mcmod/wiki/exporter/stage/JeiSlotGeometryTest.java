package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonObject;
import java.util.List;
import net.minecraft.client.renderer.Rect2i;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class JeiSlotGeometryTest {
    @Test
    void craftingOutputUsesTheIngredientOriginWithCanvasPadding() {
        assertBounds(new Rect2i(95, 19, 16, 16), List.of(99, 23, 16, 16));
    }

    @Test
    void preservesTheCustomFluidRendererDimensionsWithAnOffsetTankFrame() {
        assertBounds(new Rect2i(90, 0, 16, 58), List.of(94, 4, 16, 58));
    }

    private static void assertBounds(Rect2i ingredient, List<Integer> expected) {
        JsonObject slot = new JsonObject();
        JeiRecipeGuiStage.writeSlotGeometry(slot, ingredient);
        for (String key : List.of("rect", "visual_rect")) {
            JsonObject bounds = slot.getAsJsonObject(key);
            assertEquals(expected, List.of("x", "y", "width", "height").stream()
                .map(field -> bounds.get(field).getAsInt()).toList(), key);
        }
    }
}
