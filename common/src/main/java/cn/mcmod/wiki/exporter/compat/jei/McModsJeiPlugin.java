package cn.mcmod.wiki.exporter.compat.jei;

import cn.mcmod.wiki.exporter.stage.JeiIngredientStage;
import cn.mcmod.wiki.exporter.stage.JeiRecipeGuiStage;
import cn.mcmod.wiki.exporter.task.ExportPipeline;
import cn.mcmod.wiki.exporter.task.ExportStage;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.IModRegistry;
import mezz.jei.api.JEIPlugin;
import mezz.jei.api.ingredients.IIngredientRegistry;
import java.util.ArrayList;
import java.util.List;

@JEIPlugin
public final class McModsJeiPlugin implements IModPlugin {
    private static volatile IJeiRuntime runtime;
    private static IIngredientRegistry ingredients;

    @Override public void register(IModRegistry registry) {
        runtime = null;
        ingredients = registry.getIngredientRegistry();
        ExportPipeline.registerJei(() -> runtime != null, config -> {
            List<ExportStage> stages = new ArrayList<>();
            stages.add(new JeiIngredientStage(config.profile().includesImages()));
            if (config.profile().includesImages()) stages.add(new JeiRecipeGuiStage());
            return stages;
        });
    }

    @Override public void onRuntimeAvailable(IJeiRuntime value) { runtime = value; }
    public static IJeiRuntime runtime() { return runtime; }
    public static IIngredientRegistry ingredients() { return ingredients; }
}
