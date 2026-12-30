package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.util.ProbabilityText;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IGuiFluidStackGroup;
import mezz.jei.api.gui.ingredient.IGuiIngredientGroup;
import mezz.jei.api.gui.ingredient.IGuiItemStackGroup;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.level.material.Fluids;
import net.minecraftforge.fluids.FluidStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Uses the published JEI 7 interfaces, including the Forge-only tank overload. */
class ForgeJeiLayoutTest {
    static final IIngredientType<Medium> GAS = () -> Medium.class;
    private static final IIngredientType<Medium> PIGMENT = () -> Medium.class;
    private final List<String> draws = new ArrayList<>();
    private final List<Throwable> failures = new ArrayList<>();

    public static final class Medium {
        final String id;
        final long quantity;

        Medium(String id, long quantity) {
            this.id = id;
            this.quantity = quantity;
        }

        public long getAmount() { return quantity; }
    }

    static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    static IIngredientManager ingredients() {
        IIngredientHelper<?> helper = proxy(IIngredientHelper.class, (self, method, args) -> {
            Medium medium = (Medium) args[0];
            switch (method.getName()) {
                case "getModId": return "fixture";
                case "getResourceId": return medium.id;
                case "getUniqueId": return "gas:" + medium.id;
                default: throw new AssertionError(method);
            }
        });
        return proxy(IIngredientManager.class, (self, method, args) -> {
            switch (method.getName()) {
                case "getIngredientType": return GAS;
                case "getIngredientRenderer": return null;
                case "getIngredientHelper": return helper;
                default: throw new AssertionError(method);
            }
        });
    }

    private IDrawable layer(String name) {
        return new IDrawable() {
            @Override public int getWidth() { return 96; }
            @Override public int getHeight() { return 64; }
            @Override public void draw(PoseStack pose, int x, int y) {
                draws.add(name + "@" + x + "," + y);
            }
        };
    }

    private final class Category implements IRecipeCategory<String> {
        private IIngredients declared;
        private final int tankHeight;

        Category(int tankHeight) { this.tankHeight = tankHeight; }

        @Override public ResourceLocation getUid() { return new ResourceLocation("fixture:machine"); }
        @Override public Class<String> getRecipeClass() { return String.class; }
        @Override public String getTitle() { return "Machine"; }
        @Override public IDrawable getBackground() { return layer("base"); }
        @Override public IDrawable getIcon() { return null; }

        @Override public void setIngredients(String recipe, IIngredients values) {
            declared = values;
            values.setInputLists(GAS, Arrays.asList(
                Arrays.asList(new Medium(recipe, 120), new Medium("oxygen", 80)),
                Collections.emptyList(), Collections.singletonList(new Medium("argon", 15))));
            values.setOutputs(GAS, Collections.singletonList(new Medium("water", 5)));
            values.setInput(PIGMENT, new Medium("red", 1));
            values.setInputLists(VanillaTypes.ITEM, Collections.singletonList(Collections.emptyList()));
        }

        @Override public void setRecipe(IRecipeLayout layout, String recipe, IIngredients values) {
            assertSame(declared, values);
            assertSame(this, layout.getRecipeCategory());
            assertNull(layout.getFocus());
            assertNull(layout.getFocus(GAS));
            IGuiItemStackGroup items = layout.getItemStacks();
            assertSame(items, layout.getIngredientsGroup(VanillaTypes.ITEM));
            items.init(0, true, -1, 7);
            items.setBackground(0, layer("item"));
            items.set(values);
            items.set(0, (ItemStack) null);
            IGuiFluidStackGroup fluids = layout.getFluidStacks();
            assertSame(fluids, layout.getIngredientsGroup(VanillaTypes.FLUID));
            fluids.init(0, false, 58, 6, 12, tankHeight, 8000, true, layer("gauge"));
            fluids.setBackground(0, layer("tank"));
            fluids.set(values);
            IGuiIngredientGroup<Medium> custom = layout.getIngredientsGroup(GAS);
            assertNotSame(custom, layout.getIngredientsGroup(PIGMENT));
            custom.addTooltipCallback((slot, input, value, lines) -> {
                if (!input && slot == 0) lines.add(new TextComponent("Chance: 25%"));
            });
            custom.init(19, true, 74, 21);
            custom.init(0, false, new IIngredientRenderer<Medium>() {
                @Override public void render(PoseStack pose, int x, int y, Medium value) {
                    fail("Ingredient icon leaked into the template pass");
                }
                @Override public List<Component> getTooltip(Medium value, TooltipFlag flag) {
                    return Collections.singletonList(new TextComponent(value.id));
                }
            }, 20, 11, 28, 32, 2, 3);
            custom.init(5, true, 39, 44);
            custom.init(3, true, 21, 44);
            custom.set(values);
            assertEquals("argon", custom.getGuiIngredients().get(19).getDisplayedIngredient().id);
            assertNull(custom.getGuiIngredients().get(5).getDisplayedIngredient());
            custom.set(19, new Medium("override", 9000000000L));
            custom.addTooltipCallback((slot, input, value, lines) -> lines.add(new TextComponent("after")));
            layout.setShapeless();
            layout.moveRecipeTransferButton(92, 36);
        }

        @Override public void draw(String recipe, PoseStack pose, double mouseX, double mouseY) {
            assertEquals(-10000.0, mouseX);
            assertEquals(-10000.0, mouseY);
            draws.add("draw");
        }
    }

    private static ExportContext context(Path root) {
        return new ExportContext(null, ExportConfig.fromSystemProperties(root, false, "all", ExportProfile.ALL),
            root, new ExportReport());
    }

    @Test
    void capturesDecorationsAndAllThreeGroupTypesWithoutRenderingIngredients(@TempDir Path root) {
        IIngredientManager manager = ingredients();
        JeiLayoutCapture capture = new JeiLayoutCapture(manager, failures::add);
        Category category = new Category(48);
        capture.capture(category, "steam");
        assertTrue(capture.shapeless());
        assertEquals(6, capture.slots().size());
        assertEquals(8000, capture.slots().get(1).capacityMb);
        assertTrue(capture.slots().get(1).showCapacity);
        JsonArray rows = JeiRecipeGuiStage.serializeSlots(context(root), capture, manager);
        JsonObject item = rows.get(0).getAsJsonObject();
        assertRect(item, "rect", -1, 7, 18, 18);
        assertRect(item, "visual_rect", 0, 8, 16, 16);
        assertFalse(item.get("clickable").getAsBoolean());
        assertEquals("input", item.get("role").getAsString());
        assertRect(rows.get(1).getAsJsonObject(), "rect", 58, 6, 12, 48);
        assertEquals("output", rows.get(1).getAsJsonObject().get("role").getAsString());
        assertEquals(9000000000L, alternative(rows, 2, 0).get("amount").getAsLong());
        assertRect(rows.get(3).getAsJsonObject(), "rect", 20, 11, 28, 32);
        assertRect(rows.get(3).getAsJsonObject(), "visual_rect", 22, 14, 24, 26);
        assertEquals(3, rows.get(3).getAsJsonObject().getAsJsonArray("_jei_tooltip").size());
        assertEquals("fixture:steam", alternative(rows, 5, 0).get("resource_location").getAsString());
        assertEquals("gas:oxygen", alternative(rows, 5, 1).get("unique_id").getAsString());
        JeiSlotSemantics.enrich(rows, Collections.<ProbabilityText.Draw>emptyList());
        assertEquals(0.25, rows.get(3).getAsJsonObject().get("chance").getAsDouble());
        capture.draw(category, "steam", category.getBackground(), new PoseStack());
        assertEquals(Arrays.asList("base@0,0", "item@-1,7", "tank@58,6", "draw", "gauge@58,6"), draws);
        assertTrue(failures.isEmpty(), failures.toString());
    }

    private static void assertRect(JsonObject slot, String key, int x, int y, int width, int height) {
        JsonObject rect = slot.getAsJsonObject(key);
        assertEquals(x, rect.get("x").getAsInt());
        assertEquals(y, rect.get("y").getAsInt());
        assertEquals(width, rect.get("width").getAsInt());
        assertEquals(height, rect.get("height").getAsInt());
    }

    private static JsonObject alternative(JsonArray rows, int slot, int index) {
        return rows.get(slot).getAsJsonObject().getAsJsonArray("alternatives").get(index).getAsJsonObject();
    }

    private JeiLayoutTemplateJson.Split template(Path root, String ingredient, int height) {
        IIngredientManager manager = ingredients();
        JeiLayoutCapture capture = new JeiLayoutCapture(manager, failures::add);
        capture.capture(new Category(height), ingredient);
        JsonArray rows = JeiRecipeGuiStage.serializeSlots(context(root), capture, manager);
        JeiSlotSemantics.enrich(rows, Collections.emptyList());
        return JeiLayoutTemplateJson.split(rows);
    }

    @Test
    void templateIdentityTracksGeometryAndExcludesCyclingValues(@TempDir Path root) {
        JeiLayoutTemplateJson.Split a = template(root, "steam", 42);
        JeiLayoutTemplateJson.Split b = template(root, "chlorine", 42);
        assertEquals(a.templateId(), b.templateId());
        assertEquals(a.templateSlots(), b.templateSlots());
        assertNotEquals(a.bindings(), b.bindings());
        assertNotEquals(a.templateId(), template(root, "steam", 43).templateId());
        assertTrue(failures.isEmpty());
    }

    @Test
    void nativeStacksKeepAmountsTagsAndAlternatives(@TempDir Path root) {
        Bootstrap.bootStrap();
        ItemStack stone = new ItemStack(Items.STONE, 3);
        stone.getOrCreateTag().putString("example", "stone");
        ItemStack stick = new ItemStack(Items.STICK, 2);
        FluidStack water = new FluidStack(
            Fluids.WATER, 750);
        water.getOrCreateTag().putString("grade", "hot");
        IIngredients data = new JeiLegacyIngredients();
        data.setInputIngredients(Collections.singletonList(Ingredient.of(stone, stick)));
        data.setOutput(VanillaTypes.FLUID, water);
        IIngredientHelper<?> helper = proxy(IIngredientHelper.class, (self, method, args) -> {
            String name = args[0] == water ? "water" : "item";
            return method.getName().equals("getModId") ? "minecraft" : name;
        });
        IIngredientManager manager = proxy(IIngredientManager.class, (self, method, args) ->
            method.getName().equals("getIngredientHelper") ? helper : null);
        JeiLayoutCapture capture = new JeiLayoutCapture(manager, failures::add);
        capture.getItemStacks().init(4, true, 2, 9);
        capture.getItemStacks().set(data);
        capture.getFluidStacks().init(4, false, 45, 8, 12, 32, 1000, false, null);
        capture.getFluidStacks().set(data);
        JsonArray rows = JeiRecipeGuiStage.serializeSlots(context(root), capture, manager);
        assertEquals(2, rows.get(0).getAsJsonObject().getAsJsonArray("alternatives").size());
        assertEquals(3, alternative(rows, 0, 0).get("count").getAsInt());
        assertTrue(alternative(rows, 0, 0).get("nbt_snbt").getAsString().contains("stone"));
        assertEquals("minecraft:stick", alternative(rows, 0, 1).get("item").getAsString());
        assertEquals("fluid_stack", alternative(rows, 1, 0).get("type").getAsString());
        assertEquals(750, alternative(rows, 1, 0).get("amount").getAsInt());
        assertTrue(alternative(rows, 1, 0).get("nbt_snbt").getAsString().contains("hot"));
        assertTrue(failures.isEmpty(), failures.toString());
    }

    @Test
    void replacementDoesNotLeaveGhostSlotsOrStaleAlternatives() {
        JeiLayoutCapture capture = new JeiLayoutCapture(ingredients(), failures::add);
        IGuiIngredientGroup<Medium> group = capture.getIngredientsGroup(GAS);
        group.init(7, true, 0, 0);
        group.set(7, Arrays.asList(new Medium("first", 1), null, new Medium("second", 2)));
        assertEquals(2, group.getGuiIngredients().get(7).getAllIngredients().size());
        group.init(7, false, 1, 2);
        group.set(7, (List<Medium>) null);
        assertEquals(1, capture.slots().size());
        assertFalse(capture.slots().get(0).isInput());
        assertTrue(capture.slots().get(0).getAllIngredients().isEmpty());
    }

    @Test
    void distinguishesCanonicalAndGeneratedIds(@TempDir Path root) {
        ExportContext context = context(root);
        Category category = new Category(48);
        JeiRecipeGuiStage.Category meta = new JeiRecipeGuiStage.Category(category.getUid(), category, category.getBackground(), 96, 64);
        ResourceLocation id = new ResourceLocation("fixture:grind");
        Bootstrap.bootStrap();
        Recipe<?> recipe = new ShapelessRecipe(id, "",
            new ItemStack(Items.STICK), NonNullList.create());
        JeiRecipeGuiStage.RecipeId canonical = JeiRecipeGuiStage.recipeId(context, meta, recipe, 2);
        assertTrue(canonical.canonical());
        assertEquals("minecraft_recipe", canonical.source());
        assertEquals(id, canonical.value());
        JeiRecipeGuiStage.RecipeId synthetic = JeiRecipeGuiStage.recipeId(context, meta, "opaque", 2);
        assertFalse(synthetic.canonical());
        assertEquals("generated_index", synthetic.source());
        assertEquals("fixture:machine/__generated/recipe_000002", synthetic.value().toString());
    }

    @Test
    void discoversTemplatesOnlyCategoryAndRealManagerCatalysts(@TempDir Path root) throws Exception {
        Category category = new Category(48);
        IRecipeManager manager = proxy(IRecipeManager.class, (self, method, args) -> {
            switch (method.getName()) {
                case "getRecipeCategories": return Collections.singletonList(category);
                case "getRecipes":
                    assertSame(category, args[0]);
                    return Arrays.asList("a", "b");
                case "getRecipeCatalysts":
                    assertSame(category, args[0]);
                    return Arrays.asList(new Medium("heater", 2), new Medium("heater", 2));
                default: throw new AssertionError(method);
            }
        });
        IJeiRuntime runtime = proxy(IJeiRuntime.class, (self, method, args) -> {
            switch (method.getName()) {
                case "getRecipeManager": return manager;
                case "getIngredientManager": return ingredients();
                default: throw new AssertionError(method);
            }
        });
        Files.createDirectories(root.resolve("config"));
        Files.write(root.resolve("config/mcmods_exporter.properties"),
            Collections.singletonList("mcmods.export.recipeTypes.templateOnly=fixture:machine"), StandardCharsets.UTF_8);
        ExportContext context = context(root);
        new McModsJeiPlugin().onRuntimeAvailable(runtime);
        try {
            JeiRecipeGuiStage stage = new JeiRecipeGuiStage();
            stage.start(context);
            assertEquals("0/2", stage.progress());
            stage.writeOutputs(context);
        } finally {
            McModsJeiPlugin.clearRuntime();
        }
        JsonObject doc = new JsonParser().parse(new String(Files.readAllBytes(root.resolve("recipes/jei/categories.json")),
            StandardCharsets.UTF_8)).getAsJsonObject();
        JsonObject record = doc.getAsJsonArray("categories").get(0).getAsJsonObject();
        assertTrue(record.get("recipes_omitted").getAsBoolean());
        assertEquals(1, record.get("catalyst_count").getAsInt());
        assertEquals("fixture:heater", record.getAsJsonArray("catalysts").get(0).getAsJsonObject().get("resource_location").getAsString());
    }
}
