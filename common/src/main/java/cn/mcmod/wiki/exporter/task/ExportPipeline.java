package cn.mcmod.wiki.exporter.task;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.stage.AdvancementStage;
import cn.mcmod.wiki.exporter.stage.BlockEntityModelStage;
import cn.mcmod.wiki.exporter.stage.BlockIconStage;
import cn.mcmod.wiki.exporter.stage.CompatibilityStage;
import cn.mcmod.wiki.exporter.stage.ContentAssociationStage;
import cn.mcmod.wiki.exporter.stage.EntityModelStage;
import cn.mcmod.wiki.exporter.stage.EntityRenderStage;
import cn.mcmod.wiki.exporter.stage.ItemIconStage;
import cn.mcmod.wiki.exporter.stage.LanguageStage;
import cn.mcmod.wiki.exporter.stage.MobEffectIconStage;
import cn.mcmod.wiki.exporter.stage.RecipeDataStage;
import cn.mcmod.wiki.exporter.stage.RegistryDataStage;
import cn.mcmod.wiki.exporter.stage.ResourceStage;
import cn.mcmod.wiki.exporter.stage.TagStage;
import cn.mcmod.wiki.exporter.stage.TradeDataStage;
import cn.mcmod.wiki.exporter.stage.WorldgenDataStage;
import com.google.common.collect.ImmutableList;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;

/** Builds the ordered export pipeline from independently selectable modules. */
public final class ExportPipeline {
    private static final List<ModuleDefinition> MODULES = ImmutableList.of(
        module("languages", ignored -> true, ignored -> ImmutableList.of(new LanguageStage())),
        module("compatibility", config -> config.profile().includesData(), ignored -> ImmutableList.of(new CompatibilityStage())),
        module("registries", config -> config.profile().includesData(), ignored -> ImmutableList.of(new RegistryDataStage())),
        module("associations", config -> config.profile().includesData(), ignored -> ImmutableList.of(new ContentAssociationStage())),
        module("trades", config -> config.profile().includesData(), ignored -> ImmutableList.of(new TradeDataStage())),
        module("tags", config -> config.profile().includesData(), ignored -> ImmutableList.of(new TagStage())),
        module("recipes", config -> config.profile().includesData(), ignored -> ImmutableList.of(new RecipeDataStage())),
        module("advancements", config -> config.profile().includesData(), ignored -> ImmutableList.of(new AdvancementStage())),
        module("worldgen", config -> config.profile().includesData(), ignored -> ImmutableList.of(new WorldgenDataStage())),
        module("resources", config -> config.profile().includesData(), ignored -> ImmutableList.of(new ResourceStage())),
        module("block_entity_models", config -> config.profile().includesData(), ignored -> ImmutableList.of(new BlockEntityModelStage())),
        module("entity_models", config -> config.profile().includesData(), ignored -> ImmutableList.of(new EntityModelStage())),
        module("item_icons", config -> config.profile().includesImages(), ignored -> ImmutableList.of(new ItemIconStage())),
        module("block_icons", config -> config.profile().includesImages(), ignored -> ImmutableList.of(new BlockIconStage())),
        module("effect_icons", config -> config.profile().includesImages(), ignored -> ImmutableList.of(new MobEffectIconStage())),
        module("jei", ExportPipeline::jeiEnabled, ExportPipeline::jeiStages),
        module("entity_renders", config -> config.profile().includesImages(), ignored -> ImmutableList.of(new EntityRenderStage()))
    );

    private ExportPipeline() {
    }

    public static Selection create(ExportConfig config) {
        List<ExportStage> stages = new ArrayList<>();
        Set<String> selectedModules = new LinkedHashSet<>();
        for (ModuleDefinition module : MODULES) {
            // Languages are required by all textual and JEI exports.
            if (!"languages".equals(module.id()) && !config.moduleEnabled(module.id())) {
                continue;
            }
            if (!module.available().test(config)) {
                continue;
            }
            List<ExportStage> moduleStages = module.factory().apply(config);
            if (moduleStages.isEmpty()) {
                continue;
            }
            selectedModules.add(module.id());
            stages.addAll(moduleStages);
        }
        return new Selection(ImmutableList.copyOf(stages), ImmutableList.copyOf(selectedModules));
    }

    // JEI 7 is Forge-specific. Fabric must never resolve its classes, even during automatic export.
    private static Function<ExportConfig, List<ExportStage>> jeiFactory;
    private static BooleanSupplier jeiReady = () -> false;

    public static void registerJei(BooleanSupplier ready, Function<ExportConfig, List<ExportStage>> factory) {
        jeiReady = ready;
        jeiFactory = factory;
    }

    public static boolean hasJei() { return jeiFactory != null; }
    public static boolean jeiAvailable() { return jeiReady.getAsBoolean(); }

    private static boolean jeiEnabled(ExportConfig config) {
        return hasJei() && (config.profile().includesData() || config.profile().includesImages());
    }

    private static List<ExportStage> jeiStages(ExportConfig config) {
        return jeiFactory.apply(config);
    }

    private static ModuleDefinition module(
        String id,
        Predicate<ExportConfig> available,
        Function<ExportConfig, List<ExportStage>> factory
    ) {
        return new ModuleDefinition(id, available, factory);
    }

    public static final class Selection {
        private final List<ExportStage> stages;
        private final List<String> modules;

        public Selection(List<ExportStage> stages, List<String> modules) {
            this.stages = stages;
            this.modules = modules;
        }

        public List<ExportStage> stages() { return stages; }
        public List<String> modules() { return modules; }
    }

    private static final class ModuleDefinition {
        private final String id;
        private final Predicate<ExportConfig> available;
        private final Function<ExportConfig, List<ExportStage>> factory;

        private ModuleDefinition(String id, Predicate<ExportConfig> available, Function<ExportConfig, List<ExportStage>> factory) {
            this.id = id;
            this.available = available;
            this.factory = factory;
        }

        public String id() { return id; }
        public Predicate<ExportConfig> available() { return available; }
        public Function<ExportConfig, List<ExportStage>> factory() { return factory; }
    }
}
