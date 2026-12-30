package cn.mcmod.wiki.exporter.mixin;

import cn.mcmod.wiki.exporter.render.JeiRenderScope;
import com.mojang.math.Matrix4f;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Both immediate and batched 1.19.2 font calls pass through these two overloads. */
@Mixin(Font.class)
abstract class FontMixin {
    @Inject(method = "drawInternal(Ljava/lang/String;FFIZLcom/mojang/math/Matrix4f;Lnet/minecraft/client/renderer/MultiBufferSource;ZIIZ)I",
        at = @At("HEAD"), cancellable = true)
    private void mcmods$captureString(String text, float x, float y, int color, boolean shadow, Matrix4f pose,
        MultiBufferSource buffers, boolean seeThrough, int background, int light, boolean bidi, CallbackInfoReturnable<Integer> ci) {
        if (JeiRenderScope.capture(text, x, y, pose)) {
            ci.setReturnValue((int) x + ((Font) (Object) this).width(text) + (shadow ? 1 : 0));
        }
    }

    @Inject(method = "drawInternal(Lnet/minecraft/util/FormattedCharSequence;FFIZLcom/mojang/math/Matrix4f;Lnet/minecraft/client/renderer/MultiBufferSource;ZII)I",
        at = @At("HEAD"), cancellable = true)
    private void mcmods$captureSequence(FormattedCharSequence text, float x, float y, int color, boolean shadow,
        Matrix4f pose, MultiBufferSource buffers, boolean seeThrough, int background, int light, CallbackInfoReturnable<Integer> ci) {
        if (JeiRenderScope.capture(text, x, y, pose)) {
            ci.setReturnValue((int) x + ((Font) (Object) this).width(text) + (shadow ? 1 : 0));
        }
    }
}
