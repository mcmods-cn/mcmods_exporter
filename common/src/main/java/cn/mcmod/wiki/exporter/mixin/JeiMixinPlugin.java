package cn.mcmod.wiki.exporter.mixin;

import com.google.common.collect.ImmutableList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** JEI 7 renderers are only present on Forge. */
public final class JeiMixinPlugin implements IMixinConfigPlugin {
    @Override
    public boolean shouldApplyMixin(String target, String mixin) {
        if (!mixin.endsWith(".JeiIngredientMixin")) return true;
        // Inspect resources without loading renderer classes before their mixins are applied.
        // If the mod loader hides JEI resources, leave target discovery to @Pseudo.
        ClassLoader loader = getClass().getClassLoader();
        return loader.getResource("mezz/jei/api/IModPlugin.class") != null
            && loader.getResource(target.replace('.', '/') + ".class") != null;
    }

    @Override public void onLoad(String mixinPackage) {}
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> ours, Set<String> others) {}
    @Override public List<String> getMixins() { return ImmutableList.of(); }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
