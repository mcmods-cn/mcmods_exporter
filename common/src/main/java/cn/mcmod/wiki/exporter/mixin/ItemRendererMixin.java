package cn.mcmod.wiki.exporter.mixin;

import cn.mcmod.wiki.exporter.render.JeiRenderScope;
import net.minecraft.client.renderer.entity.ItemRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Covers categories which bypass JEI's slot view and paint an item directly. */
@Mixin(ItemRenderer.class)
abstract class ItemRendererMixin {
    @Inject(method = {
        "renderGuiItem(Lnet/minecraft/world/item/ItemStack;IILnet/minecraft/client/resources/model/BakedModel;)V",
        "renderGuiItemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;IILjava/lang/String;)V"
    }, at = @At("HEAD"), cancellable = true)
    private void mcmods$skipGuiItem(CallbackInfo ci) {
        if (JeiRenderScope.active()) ci.cancel();
    }
}
