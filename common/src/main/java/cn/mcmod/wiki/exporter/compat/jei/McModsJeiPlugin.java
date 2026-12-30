package cn.mcmod.wiki.exporter.compat.jei;

import cn.mcmod.wiki.exporter.McModsExporter;
import cn.mcmod.wiki.exporter.stage.JeiIngredientStage;
import cn.mcmod.wiki.exporter.stage.JeiRecipeGuiStage;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.RecipeViewer;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.List;
import java.util.TreeMap;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;

@JeiPlugin
public final class McModsJeiPlugin extends RecipeViewer implements IModPlugin {
    public McModsJeiPlugin() { RecipeViewer.install(this); }

    @Override
    public boolean ready() { return runtime != null; }

    @Override
    public String source() { return "jei"; }

    @Override
    public List<ExportStage> stages(boolean images) {
        return images ? List.of(new JeiIngredientStage(true), new JeiRecipeGuiStage())
            : List.of(new JeiIngredientStage(false));
    }

    @Override
    public List<RecipeHolder<?>> clientRecipes(ExportContext context) {
        var jei = runtime;
        if (jei == null) return List.of();
        var holders = new TreeMap<String, RecipeHolder<?>>();
        jei.getJeiHelpers().getAllRecipeTypes().forEach(type -> {
            try {
                jei.getRecipeManager().createRecipeLookup(type).includeHidden().get().forEach(recipe -> {
                    if (recipe instanceof RecipeHolder<?> holder) {
                        holders.putIfAbsent(holder.id().location().toString(), holder);
                    }
                });
            } catch (Throwable failure) {
                context.report().error("recipes", type.getUid(), failure);
            }
        });
        return List.copyOf(holders.values());
    }

    private static volatile IJeiRuntime runtime;

    @Override
    public ResourceLocation getPluginUid() {
        return ResourceLocation.fromNamespaceAndPath(McModsExporter.MOD_ID, "exporter");
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime jeiRuntime) {
        runtime = jeiRuntime;
    }

    @Override
    public void onRuntimeUnavailable() {
        runtime = null;
    }

    public static IJeiRuntime runtime() {
        return runtime;
    }
}
