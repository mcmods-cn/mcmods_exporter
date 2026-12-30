package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.ITypedIngredient;
import mezz.jei.api.recipe.ICraftingStationLookup;
import mezz.jei.api.recipe.IRecipeManager;
import mezz.jei.api.recipe.types.IRecipeType;
import mezz.jei.api.runtime.IIngredientManager;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

class JeiStationTest {
    @Test
    void collectsHiddenStationsWithoutLosingLongFluidAmountsOrConfusingZeroWithMissing(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root) {
        var included = new AtomicBoolean();
        var lookup = api(ICraftingStationLookup.class, (instance, method, args) -> switch (method.getName()) {
            case "includeHidden" -> {
                included.set(true);
                yield instance;
            }
            case "get" -> List.of(fluid("water"), fluid("water"), fluid("lava"), fluid("unknown")).stream();
            default -> throw new AssertionError(method);
        });
        var manager = api(IRecipeManager.class, (self, method, args) -> {
            assertEquals("createCraftingStationLookup", method.getName());
            return lookup;
        });
        var helper = api(IIngredientHelper.class, (self, method, args) -> switch (method.getName()) {
            case "getResourceLocation" -> ResourceLocation.parse("fixture:" + args[0]);
            case "getUid" -> "fixture:" + args[0];
            case "getAmount" -> switch ((String) args[0]) {
                case "water" -> 5_000_000_000L;
                case "lava" -> 0L;
                default -> -1L;
            };
            default -> throw new AssertionError(method);
        });
        var ingredients = api(IIngredientManager.class, (self, method, args) -> {
            assertEquals("getIngredientHelper", method.getName());
            return helper;
        });
        var runtime = api(IJeiRuntime.class, (self, method, args) -> switch (method.getName()) {
            case "getRecipeManager" -> manager;
            case "getIngredientManager" -> ingredients;
            default -> throw new AssertionError(method);
        });
        var stage = new JeiRecipeGuiStage(runtime);
        var config = cn.mcmod.wiki.exporter.config.ExportConfig.fromSystemProperties(root, false, "all",
            cn.mcmod.wiki.exporter.config.ExportProfile.ALL);
        var context = new ExportContext(null, config, root, new ExportReport());
        var stations = stage.serializeRecipeCatalysts(context, IRecipeType.create("fixture", "tank", Object.class));
        assertTrue(included.get());
        assertEquals(3, stations.size());
        assertEquals(0L, stations.get(0).getAsJsonObject().get("amount").getAsLong());
        assertFalse(stations.get(1).getAsJsonObject().has("amount"));
        assertEquals(5_000_000_000L, stations.get(2).getAsJsonObject().get("amount").getAsLong());
    }

    private static ITypedIngredient<?> fluid(String name) {
        var type = api(IIngredientType.class, (self, method, args) -> "fluid_stack");
        return api(ITypedIngredient.class, (self, method, args) -> switch (method.getName()) {
            case "getType" -> type;
            case "getIngredient" -> name;
            case "getItemStack" -> Optional.empty();
            default -> throw new AssertionError(method);
        });
    }

    private static <T> T api(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
