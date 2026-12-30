package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.render.OffscreenFramebufferProbe;
import cn.mcmod.wiki.exporter.stage.ForgeJeiLayoutTest.Medium;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.StageResult;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IGuiIngredientGroup;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.TooltipFlag;
import org.lwjgl.opengl.GL11;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import javax.imageio.ImageIO;

import static cn.mcmod.wiki.exporter.stage.ForgeJeiLayoutTest.GAS;
import static cn.mcmod.wiki.exporter.stage.ForgeJeiLayoutTest.proxy;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic JEI data, real category hooks, layout engine, GL readback, and v7/v2 writers. */
public final class JeiFramebufferProbe implements IRecipeCategory<String> {
    private int iconDraws;

    public static void main(String[] args) throws Exception {
        Path root = Files.createDirectories(Paths.get(args[0]));
        OffscreenFramebufferProbe.check(root.resolve("rgba.png"), probe -> new JeiFramebufferProbe().export(root, probe));
    }

    private void export(Path root, OffscreenFramebufferProbe probe) throws Exception {
        IRecipeManager recipes = proxy(IRecipeManager.class, (self, method, args) -> {
            switch (method.getName()) {
                case "getRecipeCategories": return Collections.singletonList(this);
                case "getRecipes": return Arrays.asList("steam", "oxygen", "argon");
                case "getRecipeCatalysts": return Collections.singletonList(new Medium("heater", 1));
                default: throw new AssertionError(method);
            }
        });
        IJeiRuntime runtime = proxy(IJeiRuntime.class, (self, method, args) -> {
            switch (method.getName()) {
                case "getRecipeManager": return recipes;
                case "getIngredientManager": return ForgeJeiLayoutTest.ingredients();
                default: throw new AssertionError(method);
            }
        });
        ExportContext context = new ExportContext(null,
            ExportConfig.fromSystemProperties(root, false, "all", ExportProfile.ALL), root, new ExportReport());
        new McModsJeiPlugin().onRuntimeAvailable(runtime);
        try {
            JeiRecipeGuiStage stage = new JeiRecipeGuiStage(probe::render, ignored -> "en_us");
            stage.start(context);
            while (stage.step(context) == StageResult.MORE_WORK) {
                // Exercise the production per-recipe stepping and final publication.
            }
        } finally {
            McModsJeiPlugin.clearRuntime();
        }

        assertEquals(0, iconDraws);
        JsonObject index = read(root.resolve("recipes/jei/categories.json"));
        JsonObject category = index.getAsJsonArray("categories").get(0).getAsJsonObject();
        assertEquals(3, category.get("exported_recipe_count").getAsInt());
        assertEquals(2, category.get("template_count").getAsInt());
        assertEquals(1, category.get("catalyst_count").getAsInt());
        String first = null;
        for (int i = 0; i < 3; i++) {
            JsonObject row = index.getAsJsonArray("recipes").get(i).getAsJsonObject();
            String template = row.get("template_id").getAsString();
            if (i == 0) first = template;
            else if (i == 1) assertEquals(first, template);
            else assertNotEquals(first, template);
            BufferedImage image = ImageIO.read(root.resolve(row.get("background").getAsString()).toFile());
            assertEquals(65, image.getWidth());
            assertEquals(37, image.getHeight());
            for (int y = 0; y < 37; y++) {
                for (int x = 0; x < 65; x++) {
                    int expected = x < 2 && y < 2 ? 0xffff0000
                        : x >= 3 && x < 7 && y >= 6 && y < 9 ? 0xff00ff00
                        : x >= 50 && x < 52 && y >= 7 && y < 9 ? 0xff0000ff
                        : x == 64 && y == 36 ? 0xffffffff : 0;
                    assertEquals(expected, image.getRGB(x, y), "pixel " + x + "," + y);
                }
            }
        }
        System.out.println("PASS JEI category draw, decorations, icon suppression, 3 bindings and 2 distinct templates");
    }

    private static JsonObject read(Path path) throws Exception {
        return new JsonParser().parse(new String(Files.readAllBytes(path), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static IDrawable color(int width, int height, int red, int green, int blue) {
        return new IDrawable() {
            @Override public int getWidth() { return width; }
            @Override public int getHeight() { return height; }
            @Override public void draw(PoseStack pose, int x, int y) {
                RenderSystem.disableTexture();
                RenderSystem.disableCull();
                RenderSystem.color4f(red, green, blue, 1);
                GL11.glRecti(x, y, x + Math.min(4, width), y + Math.min(3, height));
            }
        };
    }

    @Override public ResourceLocation getUid() { return new ResourceLocation("minecraft:framebuffer_probe"); }
    @Override public Class<String> getRecipeClass() { return String.class; }
    @Override public String getTitle() { return "Framebuffer probe"; }
    @Override public IDrawable getIcon() { return null; }

    @Override public IDrawable getBackground() {
        return new IDrawable() {
            @Override public int getWidth() { return 65; }
            @Override public int getHeight() { return 37; }
            @Override public void draw(PoseStack pose, int x, int y) { color(2, 2, 1, 0, 0).draw(pose, x, y); }
        };
    }

    @Override public void setIngredients(String recipe, IIngredients ingredients) {
        ingredients.setInput(GAS, new Medium(recipe, 100));
    }

    @Override public void setRecipe(IRecipeLayout layout, String recipe, IIngredients ingredients) {
        IGuiIngredientGroup<Medium> gas = layout.getIngredientsGroup(GAS);
        gas.init(2, true, new IIngredientRenderer<Medium>() {
            @Override public void render(PoseStack pose, int x, int y, Medium value) {
                iconDraws++;
                color(4, 3, 1, 0, 1).draw(pose, x, y);
            }
            @Override public List<Component> getTooltip(Medium value, TooltipFlag flag) {
                return Collections.emptyList();
            }
        }, 3, 6, 20, 28, 1, 1);
        gas.setBackground(2, color(4, 3, 0, 1, 0));
        gas.set(ingredients);
        layout.getFluidStacks().init(2, false, 50, 7, 12, recipe.equals("argon") ? 29 : 21,
            4000, true, color(2, 2, 0, 0, 1));
    }

    @Override public void draw(String recipe, PoseStack pose, double mouseX, double mouseY) {
        color(1, 1, 1, 1, 1).draw(pose, 64, 36);
    }
}
