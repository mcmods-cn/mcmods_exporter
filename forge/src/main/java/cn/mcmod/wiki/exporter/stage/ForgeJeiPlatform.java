package cn.mcmod.wiki.exporter.stage;

import mezz.jei.api.forge.ForgeTypes;
import mezz.jei.api.gui.IRecipeLayout;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IGuiFluidStackGroup;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.material.Fluid;
import net.minecraftforge.fluids.FluidStack;

/** Only JEI 9's Forge IRecipeLayout declares getFluidStacks(). */
@SuppressWarnings("removal")
public final class ForgeJeiPlatform extends JeiPlatform {
    public static void install() {
        instance = new ForgeJeiPlatform();
    }

    @Override
    JeiLegacyLayout legacy(JeiLayoutCapture capture, IFocusGroup focuses) {
        return new ForgeLayout(capture, focuses);
    }

    @Override
    void addFluid(IJeiRuntime runtime, IRecipeSlotBuilder slot, Fluid fluid, long amount, CompoundTag tag) {
        // JEI 9 normally receives a native FluidStack via addIngredient.
        slot.addIngredient(ForgeTypes.FLUID_STACK, new FluidStack(fluid, Math.toIntExact(amount), tag));
    }

    private static final class ForgeLayout extends JeiLegacyLayout implements IRecipeLayout {
        private final Tanks tanks = new Tanks();

        ForgeLayout(JeiLayoutCapture capture, IFocusGroup focuses) {
            super(capture, focuses);
        }

        @Override public IGuiFluidStackGroup getFluidStacks() { return tanks; }

        private final class Tanks extends Group<FluidStack> implements IGuiFluidStackGroup {
            Tanks() { super(ForgeTypes.FLUID_STACK); }

            @Override public void init(int index, boolean input, int x, int y, int width, int height,
                                       int capacity, boolean showCapacity, IDrawable overlay) {
                initTank(index, input, x, y, width, height, overlay);
            }

            @Override public void set(int index, FluidStack stack) { super.set(index, stack); }
        }
    }
}
