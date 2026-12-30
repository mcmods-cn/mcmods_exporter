package cn.mcmod.wiki.exporter.task;

import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.List;
import java.util.Objects;

/** Loader-owned service. The default keeps standalone Fabric exports independent of viewer classes. */
public abstract class RecipeViewer {
    private static volatile RecipeViewer current = new RecipeViewer() {};

    public static void install(RecipeViewer viewer) {
        current = Objects.requireNonNull(viewer);
    }

    public static RecipeViewer current() { return current; }
    public boolean hasViewer() { return !"no_recipe_viewer".equals(source()); }
    public boolean ready() { return true; }
    public String source() { return "no_recipe_viewer"; }
    public List<ExportStage> stages(boolean images) { return List.of(); }
    public List<RecipeHolder<?>> clientRecipes(ExportContext context) { return List.of(); }
}
