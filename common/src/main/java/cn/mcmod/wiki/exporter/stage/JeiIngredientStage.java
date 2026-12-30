package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.StageResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.TooltipFlag;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Loader- and mod-independent export for non-item JEI ingredients. This covers
 * NeoForge/Fabric fluids as well as mod-defined media such as Mekanism chemicals.
 */
public final class JeiIngredientStage implements ExportStage {
    public static final String ID = "jei_ingredients";

    private final List<Entry> entries = new ArrayList<>();
    private final IngredientCatalog catalog = new IngredientCatalog();
    private final boolean renderImages;
    private IJeiRuntime runtime;
    private int index;

    public JeiIngredientStage(boolean renderImages) {
        this.renderImages = renderImages;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void start(ExportContext context) {
        runtime = McModsJeiPlugin.runtime();
        if (runtime == null) {
            return;
        }
        IIngredientManager manager = runtime.getIngredientManager();
        for (IIngredientType type : manager.getRegisteredIngredientTypes()) {
            if (type == VanillaTypes.ITEM_STACK) {
                continue;
            }
            String typeUid = "unknown";
            try {
                typeUid = type.getUid();
                String typeSlug = IngredientCatalog.safeSlug(typeUid);
                String ingredientClassName = type.getIngredientClass().getName();
                if (!JeiIngredientPolicy.includeInCatalog(typeUid, ingredientClassName)) {
                    continue;
                }
                String ingredientKind = JeiIngredientPolicy.kind(typeUid, ingredientClassName);
                String chemicalType = JeiIngredientPolicy.mekanismChemicalType(ingredientClassName);
                IIngredientHelper helper = manager.getIngredientHelper(type);
                IIngredientRenderer renderer = null;
                try {
                    renderer = manager.getIngredientRenderer(type);
                } catch (Throwable failure) {
                    context.report().error(ID, typeUid + ":renderer_lookup", failure);
                }
                List<?> ingredients = new ArrayList<>(manager.getAllIngredients(type));
                for (Object ingredient : ingredients) {
                    try {
                        ResourceLocation resourceId = JeiIngredientBridge.resource(helper, ingredient);
                        if (resourceId == null) {
                            context.report().addCount(ID, "missing_resource_id", 1);
                        } else if (context.matches(resourceId)) {
                            entries.add(new Entry(
                                typeUid,
                                typeSlug,
                                ingredientKind,
                                chemicalType,
                                JeiIngredientBridge.uniqueId(helper, ingredient, resourceId),
                                helper,
                                renderer,
                                ingredient,
                                resourceId
                            ));
                        }
                    } catch (Throwable throwable) {
                        context.report().error(ID, typeUid + ":resource_id", throwable);
                    }
                }
            } catch (Throwable throwable) {
                context.report().error(ID, typeUid, throwable);
            }
        }
        entries.sort(Comparator.comparing(Entry::typeUid)
            .thenComparing(entry -> entry.resourceId().toString())
            .thenComparing(Entry::uniqueId));
    }

    @Override
    public StageResult step(ExportContext context) throws Exception {
        if (runtime == null || index >= entries.size()) {
            catalog.writeIndex(context);
            return StageResult.DONE;
        }
        Entry entry = entries.get(index++);
        try {
            exportEntry(context, entry);
            context.report().addCount(ID, "ingredients", 1);
        } catch (Throwable throwable) {
            context.report().error(ID, entry.typeUid() + ":" + entry.resourceId(), throwable);
        }
        if (index >= entries.size()) {
            catalog.writeIndex(context);
            return StageResult.DONE;
        }
        return StageResult.MORE_WORK;
    }

    @SuppressWarnings({"rawtypes", "unchecked", "removal"})
    private void exportEntry(ExportContext context, Entry entry) throws Exception {
        IIngredientHelper helper = entry.helper();
        IIngredientRenderer renderer = entry.renderer();
        Object ingredient = entry.ingredient();
        String uniqueId = entry.uniqueId();

        JsonObject json = new JsonObject();
        json.addProperty("ingredient_kind", entry.ingredientKind());
        if (entry.chemicalType() != null) {
            json.addProperty("chemical_family", "mekanism");
            json.addProperty("chemical_type", entry.chemicalType());
        }
        json.addProperty("resource_location", entry.resourceId().toString());
        json.addProperty("unique_id", uniqueId);
        long amount = JeiIngredientBridge.amount(ingredient, () -> helper.getAmount(ingredient));
        if (amount >= 0) {
            json.addProperty("amount", amount);
        }
        JsonObject names = new JsonObject();
        if (entry.ingredientKind().equals("fluid")) {
            context.addComponents(json, "components", JeiIngredientBridge.fluidComponents(ingredient), entry.resourceId());
            String translationKey = IngredientCatalog.firstFluidTranslationKey(context, entry.resourceId());
            JsonObject translated = context.names(translationKey);
            if (translated.size() > 0) {
                json.addProperty("translation_key", translationKey);
                names = translated;
            }
        }
        try {
            List<Component> tooltip = renderer == null ? List.of() : renderer.getTooltip(ingredient, TooltipFlag.NORMAL);
            if (names.size() == 0 && !tooltip.isEmpty()) {
                names = context.componentNames(tooltip.get(0));
            }
        } catch (Throwable throwable) {
            context.report().error(ID, entry.resourceId() + ":tooltip", throwable);
        }
        json.add("names", names);

        JsonArray tags = new JsonArray();
        try {
            helper.getTagStream(ingredient).distinct().sorted().forEach(tag -> tags.add(tag.toString()));
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
        }
        json.add("tags", tags);

        JsonObject icons = new JsonObject();
        if (renderImages && renderer != null) {
            try {
                int logicalSize = Math.max(1, Math.max(renderer.getWidth(), renderer.getHeight()));
                int offsetX = (logicalSize - renderer.getWidth()) / 2;
                int offsetY = (logicalSize - renderer.getHeight()) / 2;
                for (int size : context.config().imageSizes()) {
                    Path path = IngredientCatalog.ingredientIconPath(context, entry.typeSlug(), entry.resourceId(), uniqueId, size);
                    OffscreenRenderer.renderGui(
                        size,
                        size,
                        logicalSize,
                        logicalSize,
                        path,
                        graphics -> renderer.render(graphics, ingredient, offsetX, offsetY)
                    );
                    icons.addProperty(Integer.toString(size), IngredientCatalog.relative(context, path));
                    context.report().addCount(ID, "images", 1);
                }
            } catch (Throwable failure) {
                context.report().error(ID, entry.resourceId() + ":renderer", failure);
            }
        }
        json.add("icons", icons);
        catalog.add(entry.typeUid(), entry.ingredientKind(), entry.chemicalType(), json);
    }

    @Override
    public String progress() {
        return index + "/" + entries.size();
    }

    @SuppressWarnings("rawtypes")
    private record Entry(
        String typeUid,
        String typeSlug,
        String ingredientKind,
        String chemicalType,
        String uniqueId,
        IIngredientHelper helper,
        IIngredientRenderer renderer,
        Object ingredient,
        ResourceLocation resourceId
    ) {
    }

}
