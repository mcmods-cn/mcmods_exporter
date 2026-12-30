package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.compat.jei.McModsJeiPlugin;
import cn.mcmod.wiki.exporter.config.*;
import cn.mcmod.wiki.exporter.task.*;
import cn.mcmod.wiki.exporter.util.JsonFiles;
import com.google.gson.*;
import mezz.jei.api.*;
import mezz.jei.api.gui.*;
import mezz.jei.api.ingredients.*;
import mezz.jei.api.recipe.*;
import mezz.jei.api.recipe.wrapper.ICraftingRecipeWrapper;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.function.BiFunction;
import static org.junit.jupiter.api.Assertions.*;

@SuppressWarnings({"deprecation", "unchecked"})
class Jei4CaptureTest {
    private static final IIngredientType<String> GAS = () -> String.class;
    private final List<String> events = new ArrayList<>();
    private final List<Throwable> errors = new ArrayList<>();

    private static <T> T proxy(Class<T> type, BiFunction<String,Object[],Object> body) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
            (proxy, method, args) -> body.apply(method.getName(), args)));
    }

    private final IIngredientRegistry ingredients = proxy(IIngredientRegistry.class, (method, args) -> {
        switch (method) {
            case "getIngredientType":
                if (args[0] == ItemStack.class) return VanillaTypes.ITEM;
                if (args[0] == FluidStack.class) return VanillaTypes.FLUID;
                return GAS;
            case "getIngredientHelper":
                return proxy(IIngredientHelper.class, (op, values) -> {
                    switch (op) {
                        case "expandSubtypes": return values[0];
                        case "getModId": return "minecraft";
                        case "getUniqueId": return "gas:" + values[0];
                        case "getResourceId": return values[0] instanceof ItemStack ?
                            ((ItemStack) values[0]).getItem().getRegistryName().toString() : values[0];
                        default: throw new AssertionError(op);
                    }
                });
            case "getIngredientRenderer": return null;
            default: throw new AssertionError(method);
        }
    });

    private IDrawable layer(String name) {
        return new IDrawable() {
            public int getWidth() { return 112; }
            public int getHeight() { return 54; }
            public void draw(Minecraft mc, int x, int y) { events.add(name + " " + x + " " + y); }
        };
    }

    private final IRecipeWrapper wrapper = new IRecipeWrapper() {
        @Override public void getIngredients(IIngredients out) {
            events.add("get");
            out.setInputLists(String.class, Arrays.asList(Arrays.asList("oxygen", "nitrogen"), Collections.singletonList("argon")));
            out.setOutput(GAS, "steam");
        }

        @Override public void drawInfo(Minecraft mc, int w, int h, int x, int y) {
            events.add("info " + w + " " + h + " " + x + " " + y);
            throw new IllegalStateException("fixture draw failure");
        }
    };

    private final IRecipeCategory<IRecipeWrapper> category = new IRecipeCategory<IRecipeWrapper>() {
        @Override public String getUid() { return "minecraft.machine"; }
        @Override public String getTitle() { return "Machine"; }
        @Override public String getModName() { return "Minecraft"; }
        @Override public IDrawable getBackground() { return layer("base"); }
        @Override public void drawExtras(Minecraft mc) { events.add("extras"); }
        @Override public void setRecipe(IRecipeLayout layout, IRecipeWrapper recipe, IIngredients in) {
            events.add("set");
            assertSame(this, layout.getRecipeCategory());
            assertSame(layout.getItemStacks(), layout.getIngredientsGroup(ItemStack.class));
            assertSame(layout.getFluidStacks(), layout.getIngredientsGroup(VanillaTypes.FLUID));
            assertNull(layout.getFocus());
            layout.setRecipeTransferButton(72, 0);
            layout.setShapeless();
            layout.getItemStacks().init(0, false, 94, 18);
            layout.getItemStacks().setBackground(0, layer("frame"));
            layout.getFluidStacks().init(0, true, 5, 6, 13, 42, 16000, true, layer("tank"));
            IGuiIngredientGroup<String> group = layout.getIngredientsGroup(String.class);
            assertSame(group, layout.getIngredientsGroup(GAS));
            group.init(19, true, 8, 4);
            group.init(19, true, 48, 10);
            group.init(1, false, 70, 18);
            IIngredientRenderer<String> renderer = proxy(IIngredientRenderer.class, (method, args) -> {
                if ("getTooltip".equals(method)) return Collections.singletonList("Gas");
                throw new AssertionError("Ingredient pixels requested");
            });
            group.init(4, true, renderer, 24, 4, 20, 44, 2, 3);
            group.set(in);
            group.addTooltipCallback((index,input,value,tooltip) -> { if (!input) tooltip.add("Chance 25%"); });
        }
    };

    @Test void tokenAndClassApisShareDataWithoutAliasingSlots() {
        IIngredients data = new JeiLegacyIngredients(ingredients);
        assertTrue(data.getInputs(GAS).isEmpty());
        data.setInput(String.class, "oxygen");
        assertEquals("oxygen", data.getInputs(GAS).get(0).get(0));
        data.setInputs(GAS, Arrays.asList("a","b"));
        assertEquals(2, data.getInputs(String.class).size());
        data.setInputs(String.class, Collections.singletonList("c"));
        assertEquals("c", data.getInputs(GAS).get(0).get(0));
        data.setOutput(String.class, "water");
        assertEquals("water", data.getOutputs(GAS).get(0).get(0));
        data.setOutputs(String.class, Arrays.asList("d","e"));
        assertEquals(2, data.getOutputs(String.class).size());
        List<String> mutable = new ArrayList<>(Arrays.asList("f","g"));
        data.setOutputLists(String.class, Arrays.asList(Collections.emptyList(), mutable));
        mutable.clear();
        assertTrue(data.getOutputs(GAS).get(0).isEmpty());
        assertEquals(Arrays.asList("f","g"), data.getOutputs(GAS).get(1));
        IIngredientType<String> second = () -> String.class;
        assertTrue(data.getInputs(second).isEmpty());
    }

    @Test void layoutPreservesPaddedItemsSparseCustomSlotsAndFluidOverlay() {
        JeiLayoutCapture layout = new JeiLayoutCapture(ingredients, errors::add);
        layout.capture(category, wrapper);
        assertEquals(Arrays.asList("get", "set"), events);
        assertTrue(layout.shapeless());
        assertEquals(5, layout.slots().size());
        assertEquals(new Rectangle(94,18,18,18), layout.slots().get(0).rect());
        assertEquals(new Rectangle(95,19,16,16), layout.slots().get(0).visualRect());
        assertEquals(16000, layout.slots().get(1).capacityMb.intValue());
        assertTrue(layout.slots().get(1).showCapacity);
        assertEquals(new Rectangle(5,6,13,42), layout.slots().get(1).visualRect());
        JeiLayoutCapture.Group<String> group = layout.getIngredientsGroup(GAS);
        assertEquals(Collections.singletonList("argon"), group.getGuiIngredients().get(19).getAllIngredients());
        assertEquals("steam", group.getGuiIngredients().get(1).getDisplayedIngredient());
        assertEquals(Arrays.asList("oxygen","nitrogen"), group.getGuiIngredients().get(4).getAllIngredients());
        assertEquals(new Rectangle(26,7,16,38), group.getGuiIngredients().get(4).visualRect());
        assertEquals(Collections.singletonList("Chance 25%"), group.getGuiIngredients().get(1).tooltip());
        group.set(19, (String) null);
        assertNull(group.getGuiIngredients().get(19).getDisplayedIngredient());
        layout.drawLayers(null, wrapper, category.getBackground(), Runnable::run);
        assertEquals(Arrays.asList("get", "set", "base 0 0", "frame 94 18", "tank 5 6", "extras", "info 112 54 -10000 -10000"), events);
        assertEquals(1, errors.size());
        assertEquals("fixture draw failure", errors.get(0).getMessage());
    }

    @Test void serializesActualWoolAndTaggedFluidStacksWithoutMergingMetadata(@TempDir Path root) {
        net.minecraft.init.Bootstrap.register();
        ExportContext context = new ExportContext(null,
            ExportConfig.fromSystemProperties(root, false, "minecraft", ExportProfile.ALL), root, new ExportReport());
        JeiLayoutCapture capture = new JeiLayoutCapture(ingredients, errors::add);
        IGuiItemStackGroup items = capture.getItemStacks();
        items.init(7, true, 4, 6);
        ItemStack green = new ItemStack(net.minecraft.init.Blocks.WOOL, 2, 13);
        ItemStack red = new ItemStack(net.minecraft.init.Blocks.WOOL, 2, 14);
        net.minecraft.nbt.NBTTagCompound nbt = new net.minecraft.nbt.NBTTagCompound();
        nbt.setString("variant", "cold");
        red.setTagCompound(nbt);
        items.set(7, Arrays.asList(green, red));
        FluidStack tank = new FluidStack(net.minecraftforge.fluids.FluidRegistry.WATER, 250, nbt);
        capture.getFluidStacks().init(3,false,55,2,13,50,4000,false,null);
        capture.getFluidStacks().set(3,tank);
        JsonArray slots = JeiRecipeGuiStage.serializeSlots(context, capture, ingredients);
        JsonArray variants = slots.get(0).getAsJsonObject().getAsJsonArray("alternatives");
        assertEquals(2, variants.size());
        assertEquals("minecraft:wool/__meta/13", variants.get(0).getAsJsonObject().get("item").getAsString());
        assertEquals("minecraft:wool/__meta/14", variants.get(1).getAsJsonObject().get("item").getAsString());
        assertEquals(nbt.toString(), variants.get(1).getAsJsonObject().get("nbt_snbt").getAsString());
        JsonObject fluid = slots.get(1).getAsJsonObject().getAsJsonArray("alternatives").get(0).getAsJsonObject();
        assertEquals("minecraft:water", fluid.get("resource_location").getAsString());
        assertEquals(250, fluid.get("amount").getAsInt());
        assertEquals(nbt.toString(), fluid.get("nbt_snbt").getAsString());
        assertEquals(4000, slots.get(1).getAsJsonObject().get("capacity_mb").getAsInt());
        assertTrue(errors.isEmpty(), errors.toString());
    }

    @Test void canonicalIdComesFromWrappedForgeRecipeOrWrapperAndNeverFromOutputs() {
        IRecipe inner = proxy(IRecipe.class, (key,args) -> new ResourceLocation("example:gear"));
        class Wrapped implements IRecipeWrapper {
            private final IRecipe recipe = inner;
            public void getIngredients(IIngredients ingredients) {}
        }
        JeiRecipeGuiStage.Category c = new JeiRecipeGuiStage.Category(new ResourceLocation("minecraft:crafting"), category, null,112,54);
        JeiRecipeGuiStage.RecipeId actual = JeiRecipeGuiStage.recipeId(null, c, new Wrapped(), 11);
        assertEquals("example:gear", actual.value().toString());
        assertTrue(actual.canonical());
        assertEquals("minecraft_recipe", actual.source());
        ICraftingRecipeWrapper exposed = new ICraftingRecipeWrapper() {
            public void getIngredients(IIngredients ingredients) {}
            public ResourceLocation getRegistryName() { return new ResourceLocation("example:public"); }
        };
        assertEquals("jei_category", JeiRecipeGuiStage.recipeId(null,c,exposed,3).source());
        assertFalse(JeiRecipeGuiStage.recipeId(null,c,wrapper,3).canonical());
        assertEquals("generated_index", JeiRecipeGuiStage.recipeId(null,c,wrapper,3).source());
    }

    public static final class Gas {
        public final int amount = 640;
    }
    public static final class Aspect {
        public String getTag() { return "aer"; }
    }
    public static final class Aspects {
        public Aspect[] getAspects() { return new Aspect[]{new Aspect()}; }
        public int getAmount(Aspect key) { return 17; }
    }
    @Test void readsLegacyGasQuantitiesAndAspectMapsWithoutACompileTimeModDependency() {
        JsonObject gas = new JsonObject(), aspect = new JsonObject();
        JeiIngredientCompat.writeStackData(gas, new Gas());
        JeiIngredientCompat.writeStackData(aspect, new Aspects());
        assertEquals(640, gas.get("amount").getAsInt());
        assertEquals(17, aspect.getAsJsonObject("aspects").get("aer").getAsInt());
        assertEquals("mekanism_gas", JeiIngredientPolicy.kind("gas", "mekanism.api.gas.GasStack"));
    }

    @Test void sameSlotsDifferentBackgroundPixelsRemainDifferentTemplates() {
        BufferedImage image = new BufferedImage(8,8,BufferedImage.TYPE_INT_ARGB);
        String first = JeiLayoutTemplateJson.split(new JsonArray(), image).templateId();
        image.setRGB(1,3,0xff00ff00);
        assertNotEquals(first, JeiLayoutTemplateJson.split(new JsonArray(), image).templateId());
    }

    @Test void writerJoinsRealPluginCollectorsCatalystsTemplatesAndBindings(@TempDir Path directory) throws Exception {
        Path output = Paths.get(System.getProperty("classic.contract.output", directory.toString()));
        IRecipeRegistry recipes = proxy(IRecipeRegistry.class, (method,args) -> {
            switch (method) {
                case "getRecipeCategories": return Collections.singletonList(category);
                case "getRecipeWrappers": return Arrays.asList(wrapper,wrapper);
                case "getRecipeCatalysts": return Collections.singletonList("reactor");
                default: throw new AssertionError(method);
            }
        });
        McModsJeiPlugin plugin = new McModsJeiPlugin();
        plugin.register(proxy(IModRegistry.class, (key,args) -> ingredients));
        plugin.onRuntimeAvailable(proxy(IJeiRuntime.class, (key,args) -> recipes));
        try {
            ExportConfig config = ExportConfig.fromSystemProperties(directory,false,"minecraft",ExportProfile.ALL);
            ExportContext context = new ExportContext(null,config,output,new ExportReport());
            JeiRecipeGuiStage stage = new JeiRecipeGuiStage((width,height,draw) ->
                new BufferedImage(width,height,BufferedImage.TYPE_INT_ARGB), ignored -> "en_us");
            context.report().stageStarted(stage.id());
            stage.start(context);
            while (stage.step(context) == StageResult.MORE_WORK) { }
            context.report().stageFinished(stage.id());
            context.report().finish(false);
            JsonObject manifest = context.report().manifest(config,context.languages(),"fixture.zip");
            assertEquals(0,manifest.get("error_count").getAsInt(),manifest.toString());
            context.writeJson("manifest.json", manifest);
            JsonObject index = read(output.resolve("recipes/jei/categories.json"));
            JsonObject cat = index.getAsJsonArray("categories").get(0).getAsJsonObject();
            assertEquals("gas:reactor",cat.getAsJsonArray("catalysts").get(0).getAsJsonObject().get("unique_id").getAsString());
            assertEquals(1,cat.get("background_count").getAsInt());
            JsonObject collection = read(output.resolve(cat.get("recipe_collection").getAsString()));
            assertEquals(2,collection.get("count").getAsInt());
            JsonObject first = collection.getAsJsonArray("recipes").get(0).getAsJsonObject();
            assertEquals(5,first.get("binding_count").getAsInt());
            assertTrue(first.toString().contains("capacity_mb"));
            assertTrue(first.toString().contains("gas:nitrogen"));
            assertTrue(first.toString().contains("chance_percent"));
            assertEquals(4,events.size());
        } finally { plugin.onRuntimeAvailable(null); }
    }

    private static JsonObject read(Path file) throws Exception {
        return new JsonParser().parse(new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
    }
}
