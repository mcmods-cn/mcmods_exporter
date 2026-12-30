package cn.mcmod.wiki.exporter.stage;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonObject;
import net.minecraft.client.renderer.Rect2i;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;

final class JeiSlotGeometryTest {
    @Test
    void craftingOutputUsesTheIngredientOriginWithoutCanvasPadding() {
        assertBounds(new Rect2i(95, 19, 16, 16), ImmutableList.of(95, 19, 16, 16));
    }

    @Test
    void preservesTheCustomFluidRendererDimensionsAtTheTankOrigin() {
        assertBounds(new Rect2i(90, 0, 16, 58), ImmutableList.of(90, 0, 16, 58));
    }

    private static void assertBounds(Rect2i ingredient, List<Integer> expected) {
        JsonObject slot = new JsonObject();
        JeiRecipeGuiStage.writeSlotGeometry(slot, ingredient);
        for (String key : ImmutableList.of("rect", "visual_rect")) {
            JsonObject bounds = slot.getAsJsonObject(key);
            assertEquals(expected, ImmutableList.of("x", "y", "width", "height").stream()
                .map(field -> bounds.get(field).getAsInt()).collect(Collectors.toList()), key);
        }
    }
}
