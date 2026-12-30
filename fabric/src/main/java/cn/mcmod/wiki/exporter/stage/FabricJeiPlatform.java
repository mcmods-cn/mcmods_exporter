package cn.mcmod.wiki.exporter.stage;

import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.helpers.IPlatformFluidHelper;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.material.Fluid;

/** JEI 10 on Fabric constructs fluid ingredients in native units, including optional NBT. */
public final class FabricJeiPlatform extends JeiPlatform {
    public static void install() {
        instance = new FabricJeiPlatform();
    }

    @Override
    void addFluid(IJeiRuntime runtime, IRecipeSlotBuilder slot, Fluid fluid, long amount, CompoundTag tag) {
        add(runtime.getJeiHelpers().getPlatformFluidHelper(), slot, fluid, amount, tag);
    }

    private <T> void add(IPlatformFluidHelper<T> helper, IRecipeSlotBuilder slot, Fluid fluid, long amount, CompoundTag tag) {
        T value = tag == null ? helper.create(fluid, amount) : helper.create(fluid, amount, tag);
        slot.addIngredient(helper.getFluidIngredientType(), value);
    }
}
