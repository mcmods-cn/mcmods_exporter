package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.render.ObjVertexConsumer;
import cn.mcmod.wiki.exporter.task.*;
import cn.mcmod.wiki.exporter.util.*;
import com.google.gson.JsonObject;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.LayeredTexture;
import net.minecraft.client.resources.IResource;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.ArrayList;
import net.minecraft.client.renderer.entity.*;
import net.minecraft.entity.*;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.*;
import java.nio.file.Path;
import java.util.Iterator;

public class EntityModelStage implements ExportStage {
    private Iterator<ResourceLocation> ids;

    @Override public String id() { return "entity_models"; }
    @Override public void start(ExportContext context) {
        ids = RegistryDataStage.selected(context, ForgeRegistries.ENTITIES.getKeys()).iterator();
    }

    @Override public StageResult step(ExportContext context) {
        if (!ids.hasNext()) return StageResult.DONE;
        ResourceLocation key = ids.next();
        try {
            EntityEntry entry = ForgeRegistries.ENTITIES.getValue(key);
            if (EntityLivingBase.class.isAssignableFrom(entry.getEntityClass())) {
                EntityLivingBase entity = (EntityLivingBase) entry.newInstance(context.minecraft().world);
                if (entity != null) export(context, key, entity);
            }
        } catch (Throwable failure) { context.report().error(id(), key, failure); }
        return StageResult.MORE_WORK;
    }

    static ResourceLocation texture(ExportContext context, Entity entity) throws java.io.IOException {
        Render<?> renderer = context.minecraft().getRenderManager().getEntityRenderObject(entity);
        if (renderer == null) return null;
        ResourceLocation id = ClassicAccess.call(renderer, "getEntityTexture", "func_110775_a", Entity.class, entity);
        if (id == null) return null;
        // Horses and some modded mobs return a TextureManager key, not an asset path.
        ITextureObject texture = context.minecraft().getTextureManager().getTexture(id);
        if (!(texture instanceof LayeredTexture)) return id;
        List<ResourceLocation> layers = new ArrayList<>();
        for (String path : ((LayeredTexture) texture).layeredTextureNames) {
            if (path != null && !path.isEmpty()) layers.add(new ResourceLocation(path));
        }
        if (layers.isEmpty()) return null;
        if (layers.size() == 1) return layers.get(0);
        ResourceLocation composite = new ResourceLocation(id.getNamespace(),
            "textures/entity/mcmods_exporter/" + ClassicStacks.digest(layers.toString()) + ".png");
        Path output = ExportPaths.resourceFile(context.root(), "assets", composite);
        if (java.nio.file.Files.isRegularFile(output)) return composite;
        BufferedImage image = null;
        for (ResourceLocation layer : layers) {
            try (IResource resource = context.minecraft().getResourceManager().getResource(layer)) {
                BufferedImage next = javax.imageio.ImageIO.read(resource.getInputStream());
                if (image == null) image = new BufferedImage(next.getWidth(), next.getHeight(), BufferedImage.TYPE_INT_ARGB);
                java.awt.Graphics2D g = image.createGraphics();
                try { g.drawImage(next, 0, 0, null); } finally { g.dispose(); }
            }
        }
        cn.mcmod.wiki.exporter.render.OffscreenRenderer.write(image, output);
        return composite;
    }

    void export(ExportContext context, ResourceLocation key, EntityLivingBase entity) throws Exception {
        Render<?> renderer = context.minecraft().getRenderManager().getEntityRenderObject(entity);
        if (!(renderer instanceof RenderLivingBase)) return;
        ModelBase model = ((RenderLivingBase<?>) renderer).getMainModel();
        if (model == null) return;
        boolean child = model.isChild, riding = model.isRiding;
        float swing = model.swingProgress;
        ObjVertexConsumer geometry;
        try {
            model.isChild = false;
            model.isRiding = false;
            model.swingProgress = 0;
            model.setLivingAnimations(entity, 0, 0, 0);
            model.setRotationAngles(0, 0, 0, 0, 0, 1f / 16, entity);
            geometry = ClassicModel.mesh(model);
        } finally {
            model.isChild = child;
            model.isRiding = riding;
            model.swingProgress = swing;
        }
        if (geometry.vertexCount() == 0) {
            context.report().addCount(id(), "unsupported_models", 1);
            return;
        }
        Path obj = ExportPaths.idFile(context.root(), "entities/models", null, key, ".obj");
        geometry.write(obj, key.toString());
        ResourceLocation texture = texture(context, entity);
        if (texture != null) BlockEntityTextureResolver.copy(context, texture);
        JsonObject metadata = new JsonObject();
        metadata.addProperty("schema_version", "mcmods-entity-model/v1");
        metadata.addProperty("id", key.toString());
        metadata.addProperty("texture", texture == null ? "" : texture.toString());
        metadata.addProperty("vertex_count", geometry.vertexCount());
        metadata.addProperty("quad_count", geometry.faceCount());
        metadata.addProperty("obj", context.root().relativize(obj).toString().replace('\\', '/'));
        metadata.addProperty("snapshot_pose", "idle");
        metadata.addProperty("base_model_only", true);
        JsonFiles.write(ExportPaths.idFile(context.root(), "entities/models", null, key, ".json"), metadata);
        context.report().addCount(id(), "models", 1);
    }
}
