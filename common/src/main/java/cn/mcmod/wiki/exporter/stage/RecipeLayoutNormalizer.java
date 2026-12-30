package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraftforge.common.crafting.IShapedRecipe;
import net.minecraftforge.oredict.ShapelessOreRecipe;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.ShapedRecipes;
import net.minecraft.item.crafting.ShapelessRecipes;

import java.util.Objects;

/** Normalizes Minecraft recipe implementations into stable website-facing layout semantics. */
final class RecipeLayoutNormalizer {
    private static final String CRAFTING_TYPE = "minecraft:crafting";
    private static final String SHAPED_SERIALIZER = "minecraft:crafting_shaped";
    private static final String SHAPELESS_SERIALIZER = "minecraft:crafting_shapeless";

    private RecipeLayoutNormalizer() {
    }

    static void finishBaseRecipe(JsonObject row) {
        // 1.12 has no RecipeSerializer registry. Identify our two conversion paths.
        String type = row.get("type").getAsString();
        row.addProperty("serializer", "minecraft:smelting".equals(type)
            ? "mcmods_exporter:legacy_smelting" : "mcmods_exporter:legacy_crafting");
        row.addProperty("serializer_source", "legacy_adapter");
        // A serializer ID alone cannot tell the importer the grid dimensions.
        if ("shaped".equals(row.get("layout_kind").getAsString())
            && (!row.has("width") || !row.has("height")
                || row.get("width").getAsInt() <= 0 || row.get("height").getAsInt() <= 0)) {
            row.remove("width");
            row.remove("height");
            write(row, new NormalizedLayout("unknown", null, "unavailable"));
        }
    }

    static void write(JsonObject target, Object recipeLike) {
        if (!(recipeLike instanceof IRecipe)) {
            write(target, new NormalizedLayout("unknown", null, "unavailable"));
            return;
        }
        IRecipe recipe = (IRecipe) recipeLike;

        write(target, classify(recipe, CRAFTING_TYPE, null));
    }

    static void writeType(JsonObject target, String type) {
        write(target, classifyIds(type, null));
    }

    static void writeShapedWrapper(JsonObject target) {
        write(target, new NormalizedLayout("shaped", true, "recipe_class"));
    }

    static void applyJeiShapeless(JsonObject target) {
        // An explicit declaration by the JEI recipe type can resolve an otherwise
        // unknown layout. Keep authoritative vanilla and machine classifications.
        if ("unknown".equals(target.get("layout_kind").getAsString())) {
            write(target, new NormalizedLayout("shapeless", false, "recipe_type"));
        }
    }

    static NormalizedLayout classify(IRecipe recipe, String recipeTypeId, String serializerId) {
        if (recipe instanceof ShapedRecipes || recipe instanceof IShapedRecipe) {
            return new NormalizedLayout("shaped", true, "recipe_class");
        }
        if (recipe instanceof ShapelessRecipes || recipe instanceof ShapelessOreRecipe) {
            return new NormalizedLayout("shapeless", false, "recipe_class");
        }
        return classifyIds(recipeTypeId, serializerId);
    }

    static NormalizedLayout classifyIds(String recipeTypeId, String serializerId) {
        if (SHAPED_SERIALIZER.equals(serializerId)) {
            return new NormalizedLayout("shaped", true, "serializer");
        }
        if (SHAPELESS_SERIALIZER.equals(serializerId)) {
            return new NormalizedLayout("shapeless", false, "serializer");
        }
        if (CRAFTING_TYPE.equals(recipeTypeId)) {
            return new NormalizedLayout("unknown", null, "recipe_type");
        }
        if (recipeTypeId != null) {
            return new NormalizedLayout("not_applicable", null, "recipe_type");
        }
        return new NormalizedLayout("unknown", null, "unavailable");
    }

    private static void write(JsonObject target, NormalizedLayout layout) {
        target.addProperty("layout_kind", layout.kind());
        if (layout.ordered() == null) {
            target.add("ordered", JsonNull.INSTANCE);
        } else {
            target.addProperty("ordered", layout.ordered());
        }
        target.addProperty("layout_classification_source", layout.source());
    }

    static final class NormalizedLayout {
        private final String kind;
        private final Boolean ordered;
        private final String source;

        NormalizedLayout(String kind, Boolean ordered, String source) {
            this.kind = kind;
            this.ordered = ordered;
            this.source = source;
        }

        public String kind() { return kind; }
        public Boolean ordered() { return ordered; }
        public String source() { return source; }

        @Override public boolean equals(Object value) {
            if (!(value instanceof NormalizedLayout)) return false;
            NormalizedLayout other = (NormalizedLayout) value;
            return Objects.equals(kind, other.kind)
                && Objects.equals(ordered, other.ordered)
                && Objects.equals(source, other.source);
        }

        @Override public int hashCode() {
            return Objects.hash(kind, ordered, source);
        }
    }
}
