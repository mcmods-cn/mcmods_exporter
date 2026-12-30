package cn.mcmod.wiki.exporter.mixin;

import cn.mcmod.wiki.exporter.render.JeiRenderScope;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Extra guard for ingredient drawables embedded in a category's own draw method. */
@Pseudo
@Mixin(targets = {
    "mezz.jei.gui.elements.DrawableIngredient",
    "mezz.jei.plugins.vanilla.ingredients.item.ItemStackRenderer",
    "mezz.jei.forge.plugins.forge.ingredients.fluid.FluidStackRenderer",
    "mezz.jei.common.gui.elements.DrawableIngredient",
    "mezz.jei.common.render.FluidTankRenderer",
    "mezz.jei.common.render.ItemStackRenderer",
    "mezz.jei.library.render.FluidTankRenderer",
    "mezz.jei.library.render.ItemStackRenderer"
}, remap = false)
abstract class JeiIngredientMixin {
    @Inject(method = {"draw", "render"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void mcmods$skipJeiIngredient(CallbackInfo ci) {
        if (JeiRenderScope.active()) ci.cancel();
    }
}
