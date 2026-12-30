package cn.mcmod.wiki.exporter.mixin;

import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
abstract class ExportRenderTargetMixin {
    @Inject(method = "getMainRenderTarget", at = @At("HEAD"), cancellable = true)
    private void mcmodsExporter$target(CallbackInfoReturnable<RenderTarget> callback) {
        RenderTarget capture = OffscreenRenderer.captureTarget();
        if (capture != null) callback.setReturnValue(capture);
    }
}
