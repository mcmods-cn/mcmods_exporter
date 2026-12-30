package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.util.ExportPaths;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;

public final class EntityRenderStage extends EntityModelStage {
    @Override public String id() { return "entity_renders"; }
    @Override void export(ExportContext context, ResourceLocation key, EntityLivingBase entity) throws Exception {
        for (int size : context.config().imageSizes()) {
            OffscreenRenderer.renderEntity(entity, size, ExportPaths.idFile(context.root(), "entities/renders", size, key, ".png"));
            context.report().addCount(id(), "images", 1);
        }
    }
}
