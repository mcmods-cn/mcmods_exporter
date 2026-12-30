package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ImportSlotTest {
    @Test
    void onlyIndexedAvailableLayoutsCountTowardsTheCategoryIndex() {
        JsonArray index = new JsonArray();
        assertEquals(0, JeiLayoutTemplateJson.layoutCount(index));
        JsonObject unavailable = new JsonObject();
        unavailable.addProperty("layout_available", false);
        index.add(unavailable);
        JsonObject available = new JsonObject();
        available.addProperty("layout_available", true);
        index.add(available);
        assertEquals(1, JeiLayoutTemplateJson.layoutCount(index));
    }

    @Test
    void preservesEdgeSlotsAndExactLongsWithoutClaimingInvalidCoordinates() {
        JsonObject slot = new JsonObject();
        JsonObject rect = new JsonObject();
        rect.addProperty("x", 2);
        rect.addProperty("y", 0);
        rect.addProperty("width", 16);
        rect.addProperty("height", 16);
        slot.add("rect", rect);
        slot.add("visual_rect", rect);
        JsonArray slots = new JsonArray();
        slots.add(slot);
        JsonArray candidates = new JsonArray();
        slot.add("alternatives", candidates);
        for (long amount : new long[] {0, 5_000_000_000L, 9_007_199_254_740_991L, Long.MAX_VALUE}) {
            JsonObject value = new JsonObject();
            value.addProperty("amount", amount);
            candidates.add(value);
        }
        JeiLayoutTemplateJson.prepareForImport(slots, 18, 16);
        assertTrue(slot.has("rect"));
        assertEquals(0, candidates.get(0).getAsJsonObject().get("amount").getAsLong());
        assertEquals(5_000_000_000L, candidates.get(1).getAsJsonObject().get("amount").getAsLong());
        assertEquals(9_007_199_254_740_991L, candidates.get(2).getAsJsonObject().get("amount").getAsLong());
        assertFalse(candidates.get(3).getAsJsonObject().has("amount"));
        assertEquals(Long.toString(Long.MAX_VALUE), candidates.get(3).getAsJsonObject().get("amount_exact").getAsString());
        candidates.get(0).getAsJsonObject().addProperty("count", 4);
        JeiLayoutTemplateJson.prepareForImport(slots, 17, 16);
        assertFalse(slot.has("rect"));
        assertFalse(slot.has("visual_rect"));
        assertEquals(4, candidates.get(0).getAsJsonObject().get("amount").getAsInt());
    }
}
