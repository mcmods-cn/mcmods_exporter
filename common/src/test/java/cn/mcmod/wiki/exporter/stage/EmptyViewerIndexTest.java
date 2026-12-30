package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonObject;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class EmptyViewerIndexTest {
    @Test
    void absentViewerCarriesFilterPolicyWithoutInventingLayouts() {
        JsonObject index = RecipeDataStage.emptyViewerIndex(Collections.singleton("test:excluded"),
            Collections.singleton("test:templates"));
        assertEquals("mcmods-jei-categories/v7", index.get("schema_version").getAsString());
        assertEquals(0, index.getAsJsonArray("categories").size());
        assertEquals(0, index.getAsJsonArray("recipes").size());
        JsonObject filters = index.getAsJsonObject("filter_summary");
        assertEquals("test:excluded", filters.getAsJsonArray("configured_excluded_recipe_type_ids").get(0).getAsString());
        assertEquals("test:templates", filters.getAsJsonArray("configured_template_only_recipe_type_ids").get(0).getAsString());
    }
}
