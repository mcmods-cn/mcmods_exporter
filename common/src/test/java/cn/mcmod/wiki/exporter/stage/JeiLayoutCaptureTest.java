package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.StageResult;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Vector4f;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.helpers.IJeiHelpers;
import mezz.jei.api.helpers.IPlatformFluidHelper;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientRenderer;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.IIngredientTypeWithSubtypes;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.IFocusFactory;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.IRecipeCatalystLookup;
import mezz.jei.api.recipe.IRecipeCategoriesLookup;
import mezz.jei.api.recipe.IRecipeLookup;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.RecipeType;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.SharedConstants;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmeltingRecipe;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.Fluids;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static mezz.jei.api.recipe.RecipeIngredientRole.*;
import static org.junit.jupiter.api.Assertions.*;

class JeiLayoutCaptureTest {
    private static final ResourceLocation ID = new ResourceLocation("fixture", "machine");
    private static final IIngredientType<String> CUSTOM = () -> String.class;
    private static final IIngredientTypeWithSubtypes<Fluid, Liquid> LIQUID = new IIngredientTypeWithSubtypes<>() {
        @Override public Class<Liquid> getIngredientClass() { return Liquid.class; }
        @Override public Class<Fluid> getIngredientBaseClass() { return Fluid.class; }
        @Override public Fluid getBase(Liquid value) { return value.fluid; }
    };
    private final List<String> draws = new ArrayList<>();
    private final List<Throwable> failures = new ArrayList<>();
    private final IIngredientManager manager = manager();
    private final JeiLayoutCapture layout = new JeiLayoutCapture(manager, new FluidsBridge(), failures::add);
    private final Category category = new Category();
    private final IFocusGroup emptyFocus = proxy(IFocusGroup.class, (self, method, args) -> {
        assertEquals("isEmpty", method.getName());
        return true;
    });

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void drawsOnlyBaseFramesCategoryAndOverlayWithExactOriginAndEmptyViews() {
        layout.capture(category, "resin", emptyFocus);
        assertEquals(4, layout.slots().size());
        assertTrue(layout.shapeless());
        assertEquals(List.of(INPUT, OUTPUT, CATALYST, RENDER_ONLY),
            layout.emptyView().getSlotViews().stream().map(slot -> slot.getRole()).toList());
        var empty = layout.emptyView();
        assertEquals(1, empty.getSlotViews(OUTPUT).size());
        assertTrue(empty.findSlotByName("missing").isEmpty());
        empty.getSlotViews().forEach(slot -> {
            assertTrue(slot.isEmpty());
            assertTrue(slot.getDisplayedIngredient().isEmpty());
            assertTrue(slot.getDisplayedIngredient(CUSTOM).isEmpty());
            assertTrue(slot.getDisplayedItemStack().isEmpty());
            assertEquals(0, slot.getAllIngredients().count());
            assertEquals(0, slot.getIngredients(LIQUID).count());
            assertEquals(0, slot.getItemStacks().count());
        });
        var pose = new PoseStack();
        layout.draw(category, "resin", category.getBackground(), pose, 4);
        assertTrue(pose.clear());
        assertEquals(List.of("base:4,4", "frame:8,12", "gauge:4,4", "overlay:64,8"), draws);
        assertEquals(List.of("resin", "ore"), layout.slots().get(1).view().getIngredients(CUSTOM).toList());
        assertTrue(failures.isEmpty());
    }

    @Test
    void serializesRealStacksAndLargeTaggedFluidsAndDeduplicatesAcrossRecipes(@TempDir Path root) {
        var context = new ExportContext(null,
            ExportConfig.fromSystemProperties(root, false, "all", ExportProfile.ALL), root, new ExportReport());
        layout.capture(category, "resin", emptyFocus);
        var slots = JeiRecipeGuiStage.serializeSlots(context, layout, manager);
        var input = slots.get(0).getAsJsonObject();
        assertEquals(2, input.getAsJsonArray("alternatives").size());
        var stone = input.getAsJsonArray("alternatives").get(0).getAsJsonObject();
        assertEquals("item_stack", stone.get("type").getAsString());
        assertEquals("minecraft:stone", stone.get("item").getAsString());
        assertEquals(3, stone.get("count").getAsInt());
        assertEquals(3, stone.get("amount").getAsInt());
        assertTrue(stone.get("nbt_snbt").getAsString().contains("quality:5"));
        assertEquals("fixture:rocks", input.get("item_tag_equivalent").getAsString());
        assertBounds(input, 9, 13, 16, 16);
        var output = slots.get(1).getAsJsonObject();
        assertBounds(output, 62, 11, 23, 11);
        assertEquals("result", output.get("name").getAsString());
        assertEquals(2, output.getAsJsonArray("alternatives").size());
        var tank = slots.get(2).getAsJsonObject();
        assertBounds(tank, 94, 4, 16, 58);
        var media = tank.getAsJsonArray("alternatives");
        assertEquals(2, media.size());
        assertEquals(8_100_000_000L, media.get(0).getAsJsonObject().get("amount").getAsLong());
        assertTrue(media.get(0).getAsJsonObject().get("nbt_snbt").getAsString().contains("quality:5"));
        assertEquals(1000, media.get(1).getAsJsonObject().get("amount").getAsInt());
        assertFalse(media.get(1).getAsJsonObject().has("nbt_snbt"));
        JeiSlotSemantics.enrich(slots, List.of());
        assertEquals(0.25, output.get("chance").getAsDouble());
        var first = JeiLayoutTemplateJson.split(slots);
        var other = new JeiLayoutCapture(manager, new FluidsBridge(), failures::add);
        other.capture(category, "quartz", emptyFocus);
        var otherSlots = JeiRecipeGuiStage.serializeSlots(context, other, manager);
        JeiSlotSemantics.enrich(otherSlots, List.of());
        var second = JeiLayoutTemplateJson.split(otherSlots);
        assertEquals(first.templateId(), second.templateId());
        assertNotEquals(first.bindings(), second.bindings());
        assertEquals(4, first.templateSlots().size());
        assertTrue(failures.isEmpty(), failures.toString());
    }

    @Test
    void handlesUnsafeMixedAlternativesAndIsolatesFailingCallbacks() {
        var slot = layout.addSlot(OUTPUT, 0, 0);
        slot.addIngredientsUnsafe(Arrays.asList("resin", null, new ItemStack(Items.COAL), "ore"));
        slot.addTooltipCallback((view, lines) -> { throw new LinkageError("optional mod"); });
        slot.addTooltipCallback((view, lines) -> lines.add(Component.literal("20%")));
        var captured = layout.slots().get(0);
        assertEquals(3, captured.view().getAllIngredients().count());
        assertEquals(1, captured.view().getItemStacks().count());
        assertEquals("20%", captured.tooltip(captured.view()).get(0).getString());
        assertEquals(1, failures.size());
        assertInstanceOf(LinkageError.class, failures.get(0));
    }

    @Test
    void ordersOnlyWithEvidenceAndResolvesBothCanonicalAndGeneratedIds() {
        var result = new ItemStack(Items.STICK);
        var inputs = NonNullList.of(Ingredient.EMPTY, Ingredient.of(Items.OAK_PLANKS));
        var shaped = new ShapedRecipe(ID, "", 1, 1, inputs, result);
        var shapeless = new ShapelessRecipe(ID, "", result, inputs);
        var furnace = new SmeltingRecipe(ID, "", inputs.get(0), result, 0, 20);
        var meta = new JeiRecipeGuiStage.Category(category.getRecipeType(), category, category.base, 120, 60);
        assertEquals(new JeiRecipeGuiStage.RecipeId(ID, "minecraft_recipe", true),
            JeiRecipeGuiStage.recipeId(null, meta, shaped, 2));
        assertEquals(new JeiRecipeGuiStage.RecipeId(new ResourceLocation("fixture:custom"), "jei_category", true),
            JeiRecipeGuiStage.recipeId(null, meta, "resin", 2));
        assertEquals(new JeiRecipeGuiStage.RecipeId(new ResourceLocation("fixture:machine/__generated/recipe_000002"),
            "generated_index", false), JeiRecipeGuiStage.recipeId(null, meta, new Object(), 2));

        JsonObject json = new JsonObject();
        RecipeLayoutNormalizer.write(json, shaped);
        RecipeLayoutNormalizer.applyJeiShapeless(json);
        assertTrue(json.get("ordered").getAsBoolean());
        RecipeLayoutNormalizer.write(json, shapeless);
        assertFalse(json.get("ordered").getAsBoolean());
        RecipeLayoutNormalizer.write(json, furnace);
        RecipeLayoutNormalizer.applyJeiShapeless(json);
        assertTrue(json.get("ordered").isJsonNull());
        RecipeLayoutNormalizer.write(json, new Object());
        assertTrue(json.get("ordered").isJsonNull());
        layout.setShapeless();
        if (layout.shapeless()) RecipeLayoutNormalizer.applyJeiShapeless(json);
        assertFalse(json.get("ordered").getAsBoolean());
        assertEquals("shapeless", json.get("layout_kind").getAsString());
    }

    @Test
    void isolatesBrokenCategoriesAndRecipesAndKeepsRealCatalysts(@TempDir Path root) throws Exception {
        var type = RecipeType.create("minecraft", "fixture", Object.class);
        List<Object> attempted = new ArrayList<>();
        Category broken = new Category() {
            @Override public IDrawable getBackground() { throw new LinkageError("missing extension"); }
        };
        Category machine = new Category() {
            @Override public RecipeType<Object> getRecipeType() { return type; }
            @Override public ResourceLocation getRegistryName(Object recipe) {
                return new ResourceLocation("minecraft", recipe.toString());
            }
            @Override public void setRecipe(IRecipeLayoutBuilder builder, Object recipe, IFocusGroup focuses) {
                attempted.add(recipe);
                throw new IllegalArgumentException("broken mod recipe");
            }
        };
        var catalyst = new Typed<>(VanillaTypes.ITEM_STACK, new ItemStack(Items.FURNACE));
        var recipeManager = proxy(IRecipeManager.class, (self, method, args) -> switch (method.getName()) {
            case "createRecipeCategoryLookup" -> proxy(IRecipeCategoriesLookup.class, (lookup, call, values) ->
                call.getName().equals("includeHidden") ? lookup : Stream.of(broken, machine));
            case "createRecipeLookup" -> proxy(IRecipeLookup.class, (lookup, call, values) ->
                call.getName().equals("includeHidden") ? lookup : Stream.of("first", "second"));
            case "createRecipeCatalystLookup" -> {
                assertEquals(type, args[0]);
                yield proxy(IRecipeCatalystLookup.class, (lookup, call, values) ->
                    call.getName().equals("includeHidden") ? lookup : Stream.of(catalyst, catalyst));
            }
            default -> throw new AssertionError(method);
        });
        IJeiHelpers helpers = proxy(IJeiHelpers.class, (self, method, args) -> switch (method.getName()) {
            case "getPlatformFluidHelper" -> new FluidsBridge();
            case "getFocusFactory" -> proxy(IFocusFactory.class, (factory, call, values) -> emptyFocus);
            default -> throw new AssertionError(method);
        });
        var runtime = proxy(IJeiRuntime.class, (self, method, args) -> switch (method.getName()) {
            case "getRecipeManager" -> recipeManager;
            case "getIngredientManager" -> manager;
            case "getJeiHelpers" -> helpers;
            default -> throw new AssertionError(method);
        });
        var context = new ExportContext(null,
            ExportConfig.fromSystemProperties(root, false, "all", ExportProfile.ALL), root, new ExportReport());
        var plugin = new McModsJeiPlugin();
        plugin.onRuntimeAvailable(runtime);
        try {
            var stage = new JeiRecipeGuiStage();
            stage.start(context);
            assertEquals(StageResult.MORE_WORK, stage.step(context));
            assertEquals(StageResult.DONE, stage.step(context));
        } finally {
            plugin.onRuntimeUnavailable();
        }
        assertEquals(List.of("first", "second"), attempted);
        var json = JsonParser.parseString(Files.readString(root.resolve("recipes/jei/categories.json"))).getAsJsonObject();
        assertEquals(1, json.get("category_count").getAsInt());
        var metadata = json.getAsJsonArray("categories").get(0).getAsJsonObject();
        assertEquals(1, metadata.get("catalyst_count").getAsInt());
        assertEquals("minecraft:furnace", metadata.getAsJsonArray("catalysts").get(0).getAsJsonObject().get("item").getAsString());
        assertEquals(0, metadata.get("background_count").getAsInt());
        assertEquals(2, json.get("recipe_count").getAsInt());
        assertFalse(json.getAsJsonArray("recipes").get(1).getAsJsonObject().get("layout_available").getAsBoolean());
    }

    private static void assertBounds(JsonObject slot, int x, int y, int width, int height) {
        JsonObject rect = slot.getAsJsonObject("rect");
        assertEquals(rect, slot.get("visual_rect"));
        assertEquals(List.of(x, y, width, height), List.of("x", "y", "width", "height").stream()
            .map(key -> rect.get(key).getAsInt()).toList());
    }

    private class Category implements IRecipeCategory<Object> {
        private final IDrawable base = new Layer("base", 120, 60);
        @Override public RecipeType<Object> getRecipeType() { return new RecipeType<>(ID, Object.class); }
        @Override public Component getTitle() { return Component.literal("Processing"); }
        @Override public IDrawable getBackground() { return base; }
        @Override public IDrawable getIcon() { return null; }
        @Override public ResourceLocation getRegistryName(Object value) {
            return value instanceof String ? new ResourceLocation("fixture:custom") : null;
        }
        @Override public void setRecipe(IRecipeLayoutBuilder builder, Object value, IFocusGroup focuses) {
            assertTrue(focuses.isEmpty());
            builder.moveRecipeTransferButton(120, 8);
            builder.setShapeless(4, 5);
            var stack = new ItemStack(Items.STONE, 3);
            stack.getOrCreateTag().putInt("quality", 5);
            var input = builder.addSlot(INPUT, 5, 9).setBackground(new Layer("frame", 18, 18), -1, -1)
                .addItemStack(stack).addIngredients(Ingredient.of(Items.DIRT));
            var output = builder.addSlot(OUTPUT, 58, 7).setSlotName("result")
                .setCustomRenderer(CUSTOM, new TestRenderer(23, 11))
                .setOverlay(new Layer("overlay", 20, 20), 2, -3)
                .addIngredients(CUSTOM, List.of((String) value, "ore"))
                .addTooltipCallback((slot, lines) -> lines.add(Component.literal("Chance 25%")));
            builder.createFocusLink(input, output);
            builder.addSlot(CATALYST, 90, 0).setSlotName("tank").setFluidRenderer(10000, false, 16, 58)
                .addFluidStack(Fluids.WATER, 8_100_000_000L, stack.getTag()).addFluidStack(Fluids.LAVA, 1000);
            builder.addSlot(RENDER_ONLY, 0, 0).setBackground(base, 0, 0);
            builder.addInvisibleIngredients(INPUT).addIngredient(CUSTOM, "lookup-only");
        }
        @Override public void draw(Object value, IRecipeSlotsView slots, PoseStack pose, double x, double y) {
            assertEquals(-10000.0, x);
            assertEquals(-10000.0, y);
            assertEquals(CATALYST, slots.findSlotByName("tank").orElseThrow().getRole());
            assertTrue(slots.findSlotByName("result").orElseThrow().getDisplayedIngredient().isEmpty());
            new Layer("gauge", 1, 1).draw(pose);
        }
    }

    private final class Layer implements IDrawable {
        private final String name;
        private final int width, height;
        Layer(String name, int width, int height) {
            this.name = name;
            this.width = width;
            this.height = height;
        }
        @Override public int getWidth() { return width; }
        @Override public int getHeight() { return height; }
        @Override public void draw(PoseStack pose, int x, int y) {
            var point = new Vector4f(x, y, 0, 1);
            point.transform(pose.last().pose());
            draws.add(name + ":" + Math.round(point.x()) + "," + Math.round(point.y()));
        }
    }

    private record TestRenderer(int getWidth, int getHeight) implements IIngredientRenderer<String> {
        @Override public void render(PoseStack pose, String ingredient) { fail("ingredient rendered"); }
        @Override public List<Component> getTooltip(String value, TooltipFlag flag) { return List.of(); }
    }

    private record Typed<T>(IIngredientType<T> getType, T getIngredient) implements ITypedIngredient<T> {}
    public record Liquid(Fluid fluid, long getAmount, Optional<CompoundTag> getTag) {}
    private static final class FluidsBridge implements IPlatformFluidHelper<Liquid> {
        @Override public IIngredientTypeWithSubtypes<Fluid, Liquid> getFluidIngredientType() { return LIQUID; }
        @Override public long bucketVolume() { return 81000; }
        @Override public Liquid create(Fluid fluid, long n) { return create(fluid, n, null); }
        @Override public Liquid create(Fluid fluid, long n, CompoundTag tag) {
            return new Liquid(fluid, n, Optional.ofNullable(tag));
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static IIngredientManager manager() {
        var helper = proxy(IIngredientHelper.class, (self, method, args) -> switch (method.getName()) {
            case "getResourceLocation" -> ID;
            case "getUniqueId" -> args[0].toString();
            case "getTagEquivalent" -> Optional.of(new ResourceLocation("fixture:rocks"));
            default -> throw new AssertionError(method);
        });
        return proxy(IIngredientManager.class, (self, method, args) -> switch (method.getName()) {
            case "createTypedIngredient" -> Optional.of(new Typed((IIngredientType) args[0], args[1]));
            case "getIngredientTypeChecked" -> Optional.of(args[0] instanceof ItemStack ? VanillaTypes.ITEM_STACK : CUSTOM);
            case "getIngredientHelper" -> helper;
            case "getIngredientRenderer" -> proxy(IIngredientRenderer.class, (renderer, call, values) -> {
                if (call.getName().equals("getTooltip")) return List.of();
                throw new AssertionError(call);
            });
            default -> throw new AssertionError(method);
        });
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
