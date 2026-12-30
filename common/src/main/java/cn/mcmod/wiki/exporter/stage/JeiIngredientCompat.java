package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.gson.JsonObject;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientType;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

import java.util.Optional;

/** JEI 11 predates type UIDs and helper quantities. Use the same identities in all three collections. */
final class JeiIngredientCompat {
    private JeiIngredientCompat() {}

    static String uid(IIngredientType<?> type) {
        if (type == VanillaTypes.ITEM_STACK) return "item_stack";
        String name = type.getIngredientClass().getName();
        return switch (name) {
            case "net.minecraftforge.fluids.FluidStack",
                 "mezz.jei.api.fabric.ingredients.fluids.IJeiFluidIngredient",
                 "mezz.jei.fabric.ingredients.fluid.JeiFluidIngredient" -> "fluid_stack";
            default -> name; // IIngredientType#getUid default in JEI 15
        };
    }

    static void writeStackData(JsonObject json, Object ingredient) {
        if (ingredient instanceof ItemStack item) {
            json.addProperty("amount", item.getCount());
            return;
        }
        // Forge and Fabric fluids and all four 1.19.2 Mekanism chemical stacks expose
        // getAmount(). Keep the original platform units (including Fabric droplets).
        if (read(ingredient, "getAmount") instanceof Number amount && amount.longValue() >= 0) {
            json.addProperty("amount", amount.longValue());
        }
        Object tag = read(ingredient, "getTag");
        if (tag instanceof Optional<?> optional) tag = optional.orElse(null);
        if (tag instanceof CompoundTag nbt) json.addProperty("nbt_snbt", nbt.toString());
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
