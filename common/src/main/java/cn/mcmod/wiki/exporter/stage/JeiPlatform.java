package cn.mcmod.wiki.exporter.stage;

import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.material.Fluid;

/** The two 1.18.2 JEI distributions expose different, loader-specific fluid APIs. */
abstract class JeiPlatform {
    // Installed by the client entrypoint before a JEI runtime can be exported.
    static JeiPlatform instance;

    JeiLegacyLayout legacy(JeiLayoutCapture capture, IFocusGroup focuses) {
        return new JeiLegacyLayout(capture, focuses);
    }

    abstract void addFluid(IJeiRuntime runtime, IRecipeSlotBuilder slot, Fluid fluid, long amount, CompoundTag tag);
}
