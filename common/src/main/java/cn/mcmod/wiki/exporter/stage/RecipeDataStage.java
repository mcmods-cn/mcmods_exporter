package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.task.ExportContext;
import cn.mcmod.wiki.exporter.task.ExportReport;
import cn.mcmod.wiki.exporter.task.ExportStage;
import cn.mcmod.wiki.exporter.task.RecipeViewer;
import cn.mcmod.wiki.exporter.task.StageResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.display.RecipeDisplayEntry;
import net.minecraft.world.item.crafting.display.SlotDisplayContext;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

public final class RecipeDataStage implements ExportStage {
    public static final String ID = "recipes";
    private final JsonArray data = new JsonArray();
    private final JsonArray displays = new JsonArray();
    private int selected, excluded, templatesOnly;
    private boolean degraded;
    private String source;
    private CompletableFuture<Batch> pending;

    @Override
    public String id() { return ID; }

    @Override
    public void start(ExportContext context) {
        IntegratedServer server = context.minecraft().getSingleplayerServer();
        if (server == null) {
            clientFallback(context);
            return;
        }
        source = "integrated_server_recipe_map";
        ExportConfig config = context.config();
        pending = server.submit(() -> {
            // RecipeManager.getRecipes delegates to RecipeMap.values, including special,
            // undiscovered and non-book recipes. Never query the manager on the render thread.
            var recipes = selectedRecipes(server.getRecipeManager().getRecipes(), config);
            return batch(server.overworld(), recipes.iterator(), config);
        });
    }

    static List<RecipeHolder<?>> selectedRecipes(Collection<RecipeHolder<?>> recipes, ExportConfig config) {
        return recipes.stream().filter(holder -> config.matchesNamespace(holder.id().location().getNamespace()))
            .sorted(Comparator.comparing(holder -> holder.id().location().toString())).toList();
    }

    private static Batch batch(Level level, Iterator<RecipeHolder<?>> remaining, ExportConfig config) {
        var displayContext = SlotDisplayContext.fromLevel(level);
        List<RecipeCapture.Row> rows = new ArrayList<>();
        while (remaining.hasNext() && rows.size() < 64) {
            RecipeHolder<?> holder = remaining.next();
            try {
                rows.add(new RecipeCapture(level.registryAccess(), displayContext).capture(holder, config));
            } catch (Throwable failure) {
                ExportReport.rethrowFatal(failure);
                rows.add(new RecipeCapture.Row(holder.id().location(), null, null, List.of(failure)));
            }
        }
        return new Batch(rows, remaining.hasNext() ? remaining : null);
    }

    @Override
    public StageResult step(ExportContext context) throws Exception {
        if (pending != null) {
            if (!pending.isDone()) return StageResult.WAIT_FOR_TICK;
            Batch batch;
            try {
                batch = pending.join();
            } catch (CompletionException failure) {
                context.report().error(ID, "server_snapshot", failure.getCause());
                degraded = true;
                if (selected == 0) clientFallback(context);
                return finish(context);
            }
            accept(context, batch);
            if (batch.remaining != null) {
                IntegratedServer server = context.minecraft().getSingleplayerServer();
                ExportConfig config = context.config();
                pending = server.submit(() -> batch(server.overworld(), batch.remaining, config));
                return StageResult.WAIT_FOR_TICK;
            }
            pending = null;
        }
        return finish(context);
    }

    private void accept(ExportContext context, Batch batch) {
        for (var row : batch.rows) {
            selected++;
            for (var failure : row.failures()) {
                degraded = true;
                context.report().error(ID, row.id(), failure);
            }
            if (row.json() == null) continue;
            var type = row.json().get("type").getAsString();
            if (context.config().excludesRecipeType(type)) {
                excluded++;
                continue;
            }
            context.recipeLayouts().put(row.id(), row.layout());
            if (context.config().exportsRecipeTypeTemplatesOnly(type)) {
                templatesOnly++;
                continue;
            }
            RecipeSourceMetadata.add(row.json(), row.id(), "recipe_id_namespace");
            data.add(row.json());
        }
    }

    private void clientFallback(ExportContext context) {
        degraded = true;
        var viewer = RecipeViewer.current();
        var level = context.minecraft().level;
        var player = context.minecraft().player;
        var config = context.config();
        source = "client_recipe_book";
        try {
            var holders = selectedRecipes(viewer.clientRecipes(context), config);
            if (!holders.isEmpty()) source = viewer.source() + "_holders_and_client_recipe_book";
            var remaining = holders.iterator();
            while (remaining.hasNext()) accept(context, batch(level, remaining, config));
        } catch (Throwable failure) {
            context.report().error(ID, "viewer_recipes", failure);
        }
        // Unlocked displays carry no owner. A filtered export cannot attribute them
        // by output item, which often belongs to a different namespace.
        if (player == null || !config.namespaces().isEmpty()) return;
        var unique = new TreeMap<Integer, RecipeDisplayEntry>();
        player.getRecipeBook().getCollections().forEach(collection -> collection.getRecipes()
            .forEach(entry -> unique.putIfAbsent(entry.id().index(), entry)));
        var displayContext = SlotDisplayContext.fromLevel(level);
        for (var entry : unique.values()) {
            try {
                var capture = new RecipeCapture(level.registryAccess(), displayContext);
                JsonObject row = capture.clientDisplay(entry, config);
                if (row != null) displays.add(row);
                capture.failures().forEach(failure -> context.report().error(ID, "client_display", failure));
            } catch (Throwable failure) {
                context.report().error(ID, "client_display", failure);
            }
        }
    }

    private StageResult finish(ExportContext context) throws Exception {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-recipes/v2");
        root.addProperty("source", source);
        root.addProperty("selected_recipe_count", selected);
        root.addProperty("count", data.size());
        root.addProperty("excluded_recipe_type_count", excluded);
        root.addProperty("template_only_recipe_type_count", templatesOnly);
        root.add("recipes", data);
        if (!displays.isEmpty()) root.add("client_displays", displays);
        context.writeJson("recipes/recipes.json", root);
        context.recipeCapability(!degraded ? "available" : selected == 0 && displays.isEmpty() ? "unavailable" : "degraded", source);
        context.report().addCount(ID, "recipes", data.size());
        context.report().addCount(ID, "client_displays", displays.size());
        context.report().addCount(ID, "excluded_recipe_types", excluded);
        context.report().addCount(ID, "template_only_recipes_omitted", templatesOnly);
        return StageResult.DONE;
    }

    @Override
    public void discard() {
        if (pending != null) pending.cancel(false);
    }

    private record Batch(List<RecipeCapture.Row> rows, Iterator<RecipeHolder<?>> remaining) {}
}
