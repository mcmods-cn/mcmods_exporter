package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import cn.mcmod.wiki.exporter.task.*;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import net.minecraft.client.gui.Gui;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import java.util.Iterator;

public final class MobEffectIconStage implements ExportStage {
    private Iterator<ResourceLocation> entries;
    @Override public String id() { return "mob_effect_icons"; }
    @Override public void start(ExportContext context) {
        entries = RegistryDataStage.selected(context, ForgeRegistries.POTIONS.getKeys()).iterator();
    }

    @Override public StageResult step(ExportContext context) {
        if (!entries.hasNext()) return StageResult.DONE;
        ResourceLocation id = entries.next();
        Potion potion = ForgeRegistries.POTIONS.getValue(id);
        for (int size : context.config().imageSizes()) {
            try {
                OffscreenRenderer.renderGui(size, size, 18, 18, ExportPaths.idFile(context.root(), "icons/mob_effects", size, id, ".png"), () -> {
                    context.minecraft().getTextureManager().bindTexture(new ResourceLocation("textures/gui/container/inventory.png"));
                    if (potion.hasStatusIcon()) {
                        int index = potion.getStatusIconIndex();
                        Gui.drawModalRectWithCustomSizedTexture(0, 0, index % 8 * 18, 198 + index / 8 * 18, 18, 18, 256, 256);
                    }
                    potion.renderInventoryEffect(-6, -7, new PotionEffect(potion, 200), context.minecraft());
                });
                context.report().addCount(id(), "images", 1);
            } catch (Throwable failure) { context.report().error(id(), id, failure); }
        }
        return StageResult.MORE_WORK;
    }
}
