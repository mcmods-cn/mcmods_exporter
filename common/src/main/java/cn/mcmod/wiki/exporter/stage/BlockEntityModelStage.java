package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.render.ObjVertexConsumer;
import cn.mcmod.wiki.exporter.task.*;
import cn.mcmod.wiki.exporter.util.*;
import com.google.gson.*;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.Iterator;

public final class BlockEntityModelStage implements ExportStage {
    private Iterator<ResourceLocation> blocks;
    private final JsonArray entries = new JsonArray();

    @Override public String id() { return "block_entity_models"; }
    @Override public void start(ExportContext context) {
        blocks = RegistryDataStage.selected(context, ForgeRegistries.BLOCKS.getKeys()).iterator();
    }

    @Override public StageResult step(ExportContext context) throws Exception {
        if (blocks.hasNext()) {
            ContentAssociationStage.tiles(context, blocks.next(), (id, tile) -> capture(context, id, tile));
            return StageResult.MORE_WORK;
        }
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-block-entity-models/v1");
        root.addProperty("coordinate_space", "block_units");
        root.addProperty("uv_representation", "explicit_quad_vertices");
        root.addProperty("count", entries.size());
        root.add("block_entities", entries);
        context.writeJson("block_entities/index.json", root);
        return StageResult.DONE;
    }

    private void capture(ExportContext context, ResourceLocation id, TileEntity tile) throws Exception {
        Object renderer = TileEntityRendererDispatcher.instance.getRenderer(tile);
        JsonObject row = new JsonObject();
        row.addProperty("block_id", id.toString());
        ResourceLocation type = TileEntity.getKey(tile.getClass());
        if (type != null) row.addProperty("block_entity_type_id", type.toString());
        row.addProperty("model_source", renderer == null ? "renderer_unavailable" : "runtime_block_entity_renderer");
        JsonArray variants = new JsonArray();
        if (renderer != null) {
            JsonArray textures = new JsonArray();
            for (ResourceLocation tex : BlockEntityTextureResolver.textures(renderer)) {
                try {
                    Path path = BlockEntityTextureResolver.copy(context, tex);
                    BufferedImage image = ImageIO.read(path.toFile());
                    if (image == null) continue;
                    JsonObject info = new JsonObject();
                    info.addProperty("appearance", tex.getPath());
                    info.addProperty("texture_id", tex.toString());
                    info.addProperty("resource_id", tex.toString());
                    info.addProperty("path", relative(context, path));
                    info.addProperty("source", "renderer_resource_location");
                    info.addProperty("uv_transform_required", false);
                    info.addProperty("width", image.getWidth());
                    info.addProperty("height", image.getHeight());
                    textures.add(info);
                } catch (Throwable failure) { context.report().error(id(), tex, failure); }
            }
            for (ModelBase model : BlockEntityTextureResolver.fields(renderer, ModelBase.class)) {
                ObjVertexConsumer mesh = ClassicModel.mesh(model);
                if (mesh.vertexCount() == 0) continue;
                String variant = "model_" + variants.size();
                String key = "/" + variant;
                Path obj = ExportPaths.idFile(context.root(), "block_entities/models", null, id, key + ".obj");
                Path json = ExportPaths.idFile(context.root(), "block_entities/models", null, id, key + ".mesh.json");
                mesh.write(obj, id + "_" + variant);
                JsonFiles.write(json, mesh.meshJson("block_units", "source_texture_normalized"));
                JsonObject detail = new JsonObject();
                detail.addProperty("variant_id", variant);
                detail.addProperty("obj", relative(context, obj));
                detail.addProperty("mesh", relative(context, json));
                detail.addProperty("vertex_count", mesh.vertexCount());
                detail.addProperty("quad_count", mesh.faceCount());
                detail.addProperty("uv_space", "source_texture_normalized");
                detail.addProperty("uv_complete", true);
                detail.addProperty("texture_count", textures.size());
                detail.add("textures", textures);
                variants.add(detail);
            }
        }
        row.addProperty("variant_count", variants.size());
        row.addProperty("model_available", variants.size() > 0);
        row.add("variants", variants);
        entries.add(row);
        context.report().addCount(id(), "variants", variants.size());
    }

    private static String relative(ExportContext context, Path path) {
        return context.root().relativize(path).toString().replace('\\', '/');
    }
}
