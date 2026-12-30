package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportReport;
import mezz.jei.api.ingredients.IIngredientHelper;
import mezz.jei.api.ingredients.subtypes.UidContext;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.material.Fluid;

import java.util.function.LongSupplier;

/** Optional 1.21 stack access. No mod classes are resolved unless JEI supplies an instance. */
final class JeiIngredientBridge {
    private static final String CHEMICAL = "mekanism.api.chemical.ChemicalStack";
    private static final String FABRIC_FLUID = "mezz.jei.api.fabric.ingredients.fluids.JeiFluidIngredient";
    private static final String FLUID = "net.neoforged.neoforge.fluids.FluidStack";

    private JeiIngredientBridge() {}

    static <T> ResourceLocation resource(IIngredientHelper<T> helper, T ingredient) {
        try {
            ResourceLocation id = helper.getResourceLocation(ingredient);
            if (id != null) {
                return id;
            }
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
        }
        return stackResource(ingredient);
    }

    static ResourceLocation stackResource(Object ingredient) {
        if (isStack(ingredient, CHEMICAL)) {
            // Mekanism 10.7 unifies the old gas, infusion, pigment and slurry stacks.
            if (call(ingredient, "getTypeRegistryName") instanceof ResourceLocation id) {
                return id;
            }
            if (call(ingredient, "getChemicalHolder") instanceof Holder<?> holder) {
                var key = holder.unwrapKey();
                if (key.isPresent()) {
                    return key.get().location();
                }
            }
        } else if (isStack(ingredient, FLUID) && call(ingredient, "getFluid") instanceof Fluid fluid) {
            return BuiltInRegistries.FLUID.getKey(fluid);
        }
        return null;
    }

    static DataComponentPatch fluidComponents(Object ingredient) {
        if (isStack(ingredient, FLUID)) {
            if (call(ingredient, "getComponentsPatch") instanceof DataComponentPatch patch) {
                return patch;
            }
        } else if (isStack(ingredient, FABRIC_FLUID)) {
            Object variant = call(ingredient, "getFluidVariant");
            if (variant != null) {
                try {
                    // The implementation class may be private. Invoke its public interface.
                    Class<?> api = Class.forName("net.fabricmc.fabric.api.transfer.v1.fluid.FluidVariant",
                        false, variant.getClass().getClassLoader());
                    if (api.getMethod("getComponents").invoke(variant) instanceof DataComponentPatch patch) {
                        return patch;
                    }
                } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                    ExportReport.rethrowFatal(failure);
                }
            }
        }
        return DataComponentPatch.EMPTY;
    }

    static <T> String uniqueId(IIngredientHelper<T> helper, T ingredient, ResourceLocation resource) {
        // A unified Chemical's object UID is not a portable string identity.
        if (resource != null && isStack(ingredient, CHEMICAL)) {
            return resource.toString();
        }
        try {
            Object uid = helper.getUid(ingredient, UidContext.Recipe);
            String text = uid == null ? null : uid.toString();
            if (text != null && !text.isBlank()) {
                return text;
            }
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
        }
        return resource == null ? null : resource.toString();
    }

    static long amount(Object ingredient, LongSupplier fromJei) {
        try {
            long observed = fromJei.getAsLong();
            if (observed >= 0) {
                return observed;
            }
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
        }
        if (isStack(ingredient, CHEMICAL) || isStack(ingredient, FLUID) || isStack(ingredient, FABRIC_FLUID)) {
            Object value = call(ingredient, "getAmount");
            if (value instanceof Long || value instanceof Integer) {
                return ((Number) value).longValue();
            }
        }
        return -1;
    }

    private static boolean isStack(Object value, String name) {
        for (Class<?> type = value.getClass(); type != null; type = type.getSuperclass()) {
            if (name.equals(type.getName())) {
                return true;
            }
        }
        return false;
    }

    private static Object call(Object target, String getter) {
        try {
            return target.getClass().getMethod(getter).invoke(target);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            ExportReport.rethrowFatal(failure);
            return null;
        }
    }
}
