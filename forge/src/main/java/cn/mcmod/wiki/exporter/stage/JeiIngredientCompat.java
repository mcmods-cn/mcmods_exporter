package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.gson.JsonObject;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.IIngredientType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/** JEI 7 predates type UIDs and helper quantities. Use the same identities in all three collections. */
final class JeiIngredientCompat {
    private JeiIngredientCompat() {}

    static String uid(IIngredientType<?> type) {
        if (type == VanillaTypes.ITEM) return "item_stack";
        if (type == VanillaTypes.FLUID) return "fluid_stack";
        return type.getIngredientClass().getName();
    }

    static <T> ResourceLocation resourceId(IIngredientHelper<T> helper, T ingredient) {
        String path = helper.getResourceId(ingredient);
        return path.indexOf(':') >= 0 ? new ResourceLocation(path) : new ResourceLocation(helper.getModId(ingredient), path);
    }

    static void writeStackData(JsonObject json, Object ingredient) {
        if (ingredient instanceof ItemStack) {
            json.addProperty("amount", ((ItemStack) ingredient).getCount());
            return;
        }
        // Both Forge tanks and Mekanism chemical stacks expose getAmount in their native units.
        Object amount = read(ingredient, "getAmount");
        if (amount instanceof Number && ((Number) amount).longValue() >= 0) {
            json.addProperty("amount", ((Number) amount).longValue());
        }
        Object tag = read(ingredient, "getTag");
        if (tag instanceof Optional<?>) tag = ((Optional<?>) tag).orElse(null);
        if (tag instanceof CompoundTag) json.addProperty("nbt_snbt", tag.toString());
    }

    private static Object read(Object value, String getter) {
        try {
            return value.getClass().getMethod(getter).invoke(value);
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
            return null;
        }
    }
}
