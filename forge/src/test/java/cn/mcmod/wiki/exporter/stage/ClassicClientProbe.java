package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.config.ExportProfile;
import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import cn.mcmod.wiki.exporter.task.*;
import cn.mcmod.wiki.exporter.util.*;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.color.*;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.*;
import net.minecraft.client.resources.*;
import net.minecraft.client.resources.data.*;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.RecipeBook;
import net.minecraft.stats.StatisticsManager;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.*;
import net.minecraftforge.fml.common.asm.FMLSanityChecker;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.*;
import java.util.*;

/**
 * Offline integration fixture for the mapped game classes. Uses a disconnected client world,
 * the classpath resource pack and a GPU pbuffer. This deliberately does not launch FML or JEI.
 */
final class ClassicClientProbe {
    static void run(Minecraft mc) throws Exception {
        Path root = Paths.get(".").toAbsolutePath().normalize();
        MetadataSerializer metadata = new MetadataSerializer();
        metadata.registerMetadataSectionType(new AnimationMetadataSectionSerializer(), AnimationMetadataSection.class);
        metadata.registerMetadataSectionType(new TextureMetadataSectionSerializer(), TextureMetadataSection.class);
        SimpleReloadableResourceManager resources = new SimpleReloadableResourceManager(metadata);
        resources.reloadResourcePack(mc.defaultResourcePack);
        install(mc, IReloadableResourceManager.class, resources);
        install(mc, LanguageManager.class, new LanguageManager(metadata, "en_us"));
        mc.renderEngine = new TextureManager(resources);
        RenderManager manager = new RenderManager(mc.renderEngine, null);
        install(mc, RenderManager.class, manager);
        mc.world = new WorldClient(null, new WorldSettings(1, GameType.SURVIVAL, false, false, WorldType.DEFAULT),
            0, EnumDifficulty.NORMAL, mc.profiler);
        NetHandlerPlayClient offline = new NetHandlerPlayClient(mc, null, null, new GameProfile(new UUID(0, 0), "Probe"));
        mc.player = new EntityPlayerSP(mc, mc.world, offline, new StatisticsManager(), new RecipeBook());
        manager.setWorld(mc.world);
        manager.options = mc.gameSettings;
        manager.renderViewEntity = mc.player;
        Map<ResourceLocation, Advancement.Builder> advancements = new HashMap<>();
        AdvancementManager definitions = new AdvancementManager(root.resolve("advancements").toFile());
        definitions.getAdvancements().forEach(value -> advancements.put(value.getId(), value.copy()));
        offline.getAdvancementManager().getAdvancementList().loadAdvancements(advancements);

        checkRenders(mc, resources, root.resolve("pixels"));
        ExportConfig config = ExportConfig.fromSystemProperties(root, false, "minecraft", ExportProfile.DATA);
        ExportReport report = new ExportReport();
        ExportArchives.Destination destination = ExportArchives.reserve(root, "offline");
        ExportContext context = new ExportContext(mc, config, destination.staging(), report);
        ExportPipeline.Selection selected = ExportPipeline.create(config);
        report.modulesSelected(selected.modules());
        for (ExportStage stage : selected.stages()) runStage(stage, context);
        runStage(new MobEffectIconStage(), context);
        report.finish(false);
        JsonObject manifest = report.manifest(config, context.languages(), destination.archive().getFileName().toString());
        System.out.println("Offline stage manifest " + manifest);
        try (ExportArchives.PreparedArchive draft = ExportArchives.prepare(context.root(), destination.archive(),
                JsonFiles.GSON.toJson(manifest), () -> false)) {
            draft.publish();
        }
        System.out.println("Offline fixture " + destination.archive());
        if (manifest.get("error_count").getAsInt() != 0) throw new AssertionError(manifest.get("errors"));
    }

    private static void runStage(ExportStage stage, ExportContext context) throws Exception {
        System.out.println("Collecting " + stage.id());
        context.report().stageStarted(stage.id());
        stage.start(context);
        while (stage.step(context) == StageResult.MORE_WORK) { /* drain this fixture synchronously */ }
        context.report().stageFinished(stage.id());
    }

    private static void checkRenders(Minecraft mc, SimpleReloadableResourceManager resources, Path output) throws Exception {
        TextureMap map = new TextureMap("textures");
        mc.renderEngine.loadTickableTexture(TextureMap.LOCATION_BLOCKS_TEXTURE, map);
        BlockColors colors = BlockColors.init();
        ItemColors items = ItemColors.init(colors);
        ModelManager models = new ModelManager(map);
        install(mc, TextureMap.class, map);
        install(mc, BlockColors.class, colors);
        install(mc, ItemColors.class, items);
        install(mc, ModelManager.class, models);
        FMLSanityChecker.fmlLocation = new File(FMLSanityChecker.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        models.onResourceManagerReload(resources);
        install(mc, RenderItem.class, new RenderItem(mc.renderEngine, models, items));
        for (int size : new int[]{32,128,256}) {
            Path directory = output.resolve(String.valueOf(size));
            OffscreenRenderer.renderEntity(new EntityCow(mc.world), size, directory.resolve("cow.png"));
            OffscreenRenderer.renderItem(new ItemStack(Items.DIAMOND), size, directory.resolve("diamond.png"));
            for (int color : new int[]{5,14}) {
                OffscreenRenderer.renderItem(new ItemStack(Blocks.WOOL, 1, color), size, directory.resolve("wool" + color + ".png"));
            }
            if (Arrays.equals(Files.readAllBytes(directory.resolve("wool5.png")), Files.readAllBytes(directory.resolve("wool14.png")))) {
                throw new AssertionError("Different wool metadata yielded the same image");
            }
            for (String name : Arrays.asList("diamond", "cow", "wool5", "wool14")) {
                BufferedImage result = ImageIO.read(directory.resolve(name + ".png").toFile());
                if (result.getWidth() != size || result.getHeight() != size || !result.getColorModel().hasAlpha() ||
                    (result.getRGB(0,0) >>> 24) != 0 || (result.getRGB(size/2,size/2) >>> 24) == 0) throw new AssertionError(name);
            }
        }
    }

    private static void install(Minecraft mc, Class<?> type, Object value) throws Exception {
        for (Field field : Minecraft.class.getDeclaredFields()) {
            if (field.getType() == type) {
                field.setAccessible(true);
                field.set(mc, value);
                return;
            }
        }
        throw new NoSuchFieldException(type.getSimpleName());
    }
}
