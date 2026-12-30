package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.gson.JsonObject;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.recipe.IIngredientType;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.item.ItemStack;

import java.util.Optional;

/** JEI 4 predates type UIDs and helper quantities. Use the same identities in all three collections. */
final class JeiIngredientCompat {
    private JeiIngredientCompat() {}

    static String uid(IIngredientType<?> type) {
        if (type == VanillaTypes.ITEM) return "item_stack";
        if (type == VanillaTypes.FLUID) return "fluid_stack";
        String kind = JeiIngredientPolicy.kind("", type.getIngredientClass().getName());
        if (!"custom".equals(kind)) return kind;
        // Classes with the same simple name may represent unrelated ingredients in two mods.
        return "custom_" + ClassicStacks.digest(type.getIngredientClass().getName());
    }

    static <T> ResourceLocation resourceId(IIngredientHelper<T> helper, T ingredient) {
        if (ingredient instanceof net.minecraftforge.fluids.FluidStack) {
            return ClassicStacks.fluidId(((net.minecraftforge.fluids.FluidStack) ingredient).getFluid());
        }
        if (ingredient instanceof ItemStack) return ((ItemStack) ingredient).getItem().getRegistryName();
        String path = helper.getResourceId(ingredient);
        String ns = helper.getModId(ingredient);
        if (path == null || path.isEmpty()) path = helper.getUniqueId(ingredient);
        if (path.indexOf(':') > 0) {
            ns = path.substring(0, path.indexOf(':'));
            path = path.substring(path.indexOf(':') + 1);
        }
        if (ns == null || !ns.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]*")) ns = "jei";
        return new ResourceLocation(ns, ClassicStacks.path(path));
    }

    static void writeStackData(JsonObject json, Object ingredient) {
        if (ingredient instanceof ItemStack) {
            json.addProperty("amount", ((ItemStack) ingredient).getCount());
            return;
        }
        if (ingredient instanceof net.minecraftforge.fluids.FluidStack) {
            net.minecraftforge.fluids.FluidStack stack = (net.minecraftforge.fluids.FluidStack) ingredient;
            if (stack.amount >= 0) json.addProperty("amount", stack.amount);
            if (stack.tag != null) json.addProperty("nbt_snbt", stack.tag.toString());
            return;
        }
        // AspectList exposes the exact aspect-to-quantity relation, not a single scalar.
        Object aspects = read(ingredient, "getAspects");
        if (aspects instanceof Object[]) {
            JsonObject values = new JsonObject();
            for (Object aspect : (Object[]) aspects) {
                if (aspect == null) continue;
                try {
                    Object key = read(aspect, "getTag");
                    Object count = ingredient.getClass().getMethod("getAmount", aspect.getClass()).invoke(ingredient, aspect);
                    if (key instanceof String && count instanceof Number) values.addProperty((String) key, (Number) count);
                } catch (ReflectiveOperationException ex) { ExportReport.rethrowFatal(ex); }
            }
            if (values.size() > 0) json.add("aspects", values);
        }
        Object amount = read(ingredient, "getAmount");
        if (amount == null) {
            try { amount = ingredient.getClass().getField("amount").get(ingredient); }
            catch (ReflectiveOperationException ignored) { }
        }
        if (amount instanceof Number && ((Number) amount).longValue() >= 0) {
            json.addProperty("amount", ((Number) amount).longValue());
        }
        Object tag = read(ingredient, "getTag");
        if (tag instanceof Optional<?>) tag = ((Optional<?>) tag).orElse(null);
        if (tag instanceof NBTTagCompound) json.addProperty("nbt_snbt", tag.toString());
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
