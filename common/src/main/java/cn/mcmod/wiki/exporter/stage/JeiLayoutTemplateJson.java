package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static cn.mcmod.wiki.exporter.util.JsonFiles.copyTree;

/** Splits JEI slot geometry from recipe-specific ingredient bindings. */
final class JeiLayoutTemplateJson {
    private JeiLayoutTemplateJson() {
    }

    // The importer accepts unavailable coordinates, but rejects a declared rectangle
    // outside the canvas. Keep alternatives even for hidden/scrolling widget slots.
    static void prepareForImport(JsonArray slots, int width, int height) {
        for (JsonElement element : slots) {
            JsonObject slot = element.getAsJsonObject();
            JsonObject rect = object(slot, "rect");
            if (rect != null) {
                int x = integer(rect, "x"), y = integer(rect, "y");
                int w = integer(rect, "width"), h = integer(rect, "height");
                if (x < 0 || y < 0 || w <= 0 || h <= 0 || x > width - w || y > height - h) {
                    slot.remove("rect");
                    slot.remove("visual_rect");
                }
            }
            if (!slot.has("alternatives")) continue;
            for (JsonElement value : slot.getAsJsonArray("alternatives")) {
                JsonObject candidate = value.getAsJsonObject();
                if (!candidate.has("amount")) continue;
                long amount = candidate.get("amount").getAsLong();
                if (candidate.has("count")) {
                    // Native item counts are authoritative when a helper returns a different amount.
                    candidate.addProperty("amount", candidate.get("count").getAsInt());
                } else if (amount > 9_007_199_254_740_991L) {
                    // The server decodes numbers through float64. Never round a native long.
                    candidate.addProperty("amount_exact", Long.toString(amount));
                    candidate.remove("amount");
                }
            }
        }
    }

    static int layoutCount(JsonArray index) {
        int count = 0;
        for (JsonElement summary : index) {
            if (summary.getAsJsonObject().get("layout_available").getAsBoolean()) count++;
        }
        return count;
    }

    static Split split(JsonArray serializedSlots) {
        return split(serializedSlots, null);
    }

    static Split split(JsonArray serializedSlots, java.awt.image.BufferedImage image) {
        List<JsonObject> ordered = new ArrayList<>();
        for (JsonElement element : serializedSlots) {
            ordered.add(element.getAsJsonObject());
        }
        ordered.sort(Comparator.comparing(JeiLayoutTemplateJson::sortKey));

        Map<String, Integer> roleIndexes = new HashMap<>();
        JsonArray templateSlots = new JsonArray();
        JsonArray bindings = new JsonArray();
        for (JsonObject source : ordered) {
            String role = source.get("role").getAsString();
            String jeiRole = identityRole(source);
            int roleIndex = roleIndexes.merge(jeiRole, 1, Integer::sum) - 1;
            String slotId = jeiRole + "_" + roleIndex;

            JsonObject templateSlot = new JsonObject();
            templateSlot.addProperty("slot_id", slotId);
            templateSlot.addProperty("role", role);
            templateSlot.addProperty("jei_role", jeiRole);
            copy(source, templateSlot, "name");
            copy(source, templateSlot, "output_index");
            boolean coordinatesAvailable = source.has("rect");
            templateSlot.addProperty("coordinates_available", coordinatesAvailable);
            copy(source, templateSlot, "rect");
            copy(source, templateSlot, "visual_rect");
            templateSlots.add(templateSlot);

            JsonArray alternatives = source.getAsJsonArray("alternatives");
            boolean ingredientPresent = alternatives != null && alternatives.size() > 0;
            JsonObject binding = new JsonObject();
            binding.addProperty("slot_id", slotId);
            binding.addProperty("semantic_role", role);
            binding.addProperty("ingredient_present", ingredientPresent);
            binding.addProperty("clickable", ingredientPresent && coordinatesAvailable);
            binding.add("alternatives", alternatives == null ? new JsonArray() : copyTree(alternatives));
            if (!ingredientPresent) {
                binding.addProperty("placeholder_item", "minecraft:air");
            }
            copy(source, binding, "item_tag_equivalent");
            copy(source, binding, "capacity_mb");
            copy(source, binding, "show_capacity");
            copy(source, binding, "role_source");
            copy(source, binding, "chance_available");
            copy(source, binding, "chance");
            copy(source, binding, "chance_percent");
            copy(source, binding, "chance_comparator");
            copy(source, binding, "chance_source");
            copy(source, binding, "chance_text");
            copy(source, binding, "chance_texts");
            copy(source, binding, "chance_translation_key");
            copy(source, binding, "chance_render_x");
            copy(source, binding, "chance_render_y");
            bindings.add(binding);
        }

        return new Split(templateId(templateSlots, image), templateSlots, bindings);
    }

    private static String sortKey(JsonObject slot) {
        String role = identityRole(slot);
        JsonObject rect = object(slot, "rect");
        JsonObject visualRect = object(slot, "visual_rect");
        return role + '|'
            + padded(integer(rect, "y")) + '|'
            + padded(integer(rect, "x")) + '|'
            + padded(integer(rect, "width")) + '|'
            + padded(integer(rect, "height")) + '|'
            + padded(integer(visualRect, "y")) + '|'
            + padded(integer(visualRect, "x")) + '|'
            + string(slot, "name") + '|'
            + padded(integer(slot, "index"));
    }

    private static String templateId(JsonArray templateSlots, java.awt.image.BufferedImage image) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            JsonArray identitySlots = new JsonArray();
            for (JsonElement element : templateSlots) {
                JsonObject identity = copyTree(element.getAsJsonObject());
                identity.addProperty("role", identityRole(identity));
                identity.remove("jei_role");
                identitySlots.add(identity);
            }
            if (image != null) {
                for (int y = 0; y < image.getHeight(); y++) {
                    for (int x = 0; x < image.getWidth(); x++) {
                        int pixel = image.getRGB(x, y);
                        digest.update((byte) (pixel >>> 24));
                        digest.update((byte) (pixel >>> 16));
                        digest.update((byte) (pixel >>> 8));
                        digest.update((byte) pixel);
                    }
                }
            }
            byte[] hash = digest.digest(identitySlots.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder value = new StringBuilder("template_");
            for (int index = 0; index < 8; index++) {
                value.append(String.format(Locale.ROOT, "%02x", hash[index]));
            }
            return value.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static void copy(JsonObject source, JsonObject target, String key) {
        if (source.has(key)) {
            target.add(key, copyTree(source.get(key)));
        }
    }

    private static JsonObject object(JsonObject source, String key) {
        return source != null && source.has(key) && source.get(key).isJsonObject()
            ? source.getAsJsonObject(key)
            : null;
    }

    private static String string(JsonObject source, String key) {
        return source != null && source.has(key) ? source.get(key).getAsString() : "";
    }

    private static String identityRole(JsonObject slot) {
        String jeiRole = string(slot, "jei_role");
        return jeiRole.isEmpty() ? string(slot, "role") : jeiRole;
    }

    private static int integer(JsonObject source, String key) {
        return source != null && source.has(key) ? source.get(key).getAsInt() : Integer.MAX_VALUE;
    }

    private static String padded(int value) {
        return String.format(Locale.ROOT, "%011d", value);
    }

    static final class Split {
        private final String templateId;
        private final JsonArray templateSlots;
        private final JsonArray bindings;

        Split(String templateId, JsonArray templateSlots, JsonArray bindings) {
            this.templateId = templateId;
            this.templateSlots = templateSlots;
            this.bindings = bindings;
        }

        public String templateId() { return templateId; }
        public JsonArray templateSlots() { return templateSlots; }
        public JsonArray bindings() { return bindings; }
    }
}
