package cn.mcmod.wiki.exporter.compat.jei;

import cn.mcmod.wiki.exporter.McModsExporter;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.JeiPlugin;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.resources.ResourceLocation;

@JeiPlugin
public final class McModsJeiPlugin implements IModPlugin {
    private static volatile IJeiRuntime runtime;

    @Override
    public ResourceLocation getPluginUid() {
        return new ResourceLocation(McModsExporter.MOD_ID, "exporter");
    }

    @Override
    public void onRuntimeAvailable(IJeiRuntime jeiRuntime) {
        runtime = jeiRuntime;
    }

    // JEI 9.7 and early 10.x have no runtime-unavailable callback.
    public void onRuntimeUnavailable() {
        clearRuntime();
    }

    public static void clearRuntime() {
        runtime = null;
    }

    public static IJeiRuntime runtime() {
        return runtime;
    }
}
