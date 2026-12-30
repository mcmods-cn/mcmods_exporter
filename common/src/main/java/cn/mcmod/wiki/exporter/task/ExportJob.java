package cn.mcmod.wiki.exporter.task;

import cn.mcmod.wiki.exporter.config.ExportConfig;
import cn.mcmod.wiki.exporter.mixin.ServerResourcesAccess;
import cn.mcmod.wiki.exporter.util.ExportArchives;
import cn.mcmod.wiki.exporter.util.JsonFiles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LoadingOverlay;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;
import java.util.function.Consumer;

final class ExportJob {
    private static final DateTimeFormatter DIRECTORY_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT);

    private final ExportConfig config;
    private final Consumer<Component> notifier;
    private final Deque<ExportStage> stages;
    private final int stageCount;
    private final ClientLevel sourceLevel;
    private final ClientPacketListener sourceConnection;
    private final ResourceManager sourceServerResources;
    private final ExportContext context;
    private final Path archive;
    private final ExportPackage packaging;
    private Path output;
    private boolean stageStarted;
    private boolean cancelled;
    private Phase phase = Phase.COLLECTING;
    private long workSteps;

    ExportJob(Minecraft minecraft, ExportConfig config, Consumer<Component> notifier) throws IOException {
        this.config = config;
        this.notifier = notifier;
        this.sourceLevel = minecraft.level;
        this.sourceConnection = minecraft.getConnection();
        IntegratedServer server = minecraft.getSingleplayerServer();
        this.sourceServerResources = server == null ? null : ((ServerResourcesAccess) server).mcmods$resources().getResourceManager();
        String base = ExportArchives.modSetName(config.namespaces()) + "-" + DIRECTORY_TIME.format(LocalDateTime.now());
        ExportArchives.Destination paths = ExportArchives.reserve(config.outputRoot(), base);
        Path root = paths.staging();
        this.archive = paths.archive();
        this.output = root;
        ExportReport report = new ExportReport(minecraft.gameDirectory.toPath().resolve("logs"), root, archive.getFileName().toString());
        try {
            this.context = new ExportContext(minecraft, config, root, report);
            ExportPipeline.Selection pipeline = ExportPipeline.create(config);
            this.stages = new ArrayDeque<>(pipeline.stages());
            this.stageCount = stages.size();
            report.modulesSelected(pipeline.modules());
            this.packaging = new ExportPackage(paths);
        } catch (RuntimeException failure) {
            report.error("job", "create", failure);
            report.closeDiagnostics();
            throw failure;
        }
    }

    void tick() {
        if (isFinished()) {
            return;
        }
        if (phase == Phase.PUBLISHED || phase == Phase.RETAINING) {
            if (packaging.finalized()) {
                finish(false);
            }
            return;
        }
        if (cancelled || !sourceIsActive()) {
            retainCancelledExport();
            return;
        }
        if (phase == Phase.PACKAGING) {
            if (packaging.prepared()) {
                publishArchive();
            }
            return;
        }
        long deadline = System.nanoTime() + config.tickBudgetNanos();
        do {
            if (stages.isEmpty()) {
                context.report().finish(false);
                packaging.prepare(manifest(archive.getFileName().toString()));
                phase = Phase.PACKAGING;
                notify(new TextComponent("[mcmods_exporter] 正在打包。"));
                return;
            }
            ExportStage stage = stages.getFirst();
            long stepStart = System.nanoTime();
            try {
                if (!stageStarted) {
                    stageStarted = true;
                    context.report().stageStarted(stage.id());
                    stage.start(context);
                    notify(new TextComponent("[mcmods_exporter] 开始: " + stage.id()));
                }
                StageResult result = stage.step(context);
                workSteps++;
                if (result == StageResult.DONE) {
                    context.report().stageFinished(stage.id());
                    notify(new TextComponent("[mcmods_exporter] 完成: " + stage.id()));
                    stages.removeFirst();
                    stageStarted = false;
                } else if (workSteps % 100 == 0 && !stage.progress().trim().isEmpty()) {
                    notify(new TextComponent("[mcmods_exporter] " + stage.id() + " " + stage.progress()));
                }
            } catch (Throwable throwable) {
                discardStage(stage, throwable);
                ExportReport.rethrowFatal(throwable);
                context.report().stageFailed(stage.id(), throwable);
                notify(new TextComponent("[mcmods_exporter] 阶段失败，已记录并继续: " + stage.id()));
                stages.removeFirst();
                stageStarted = false;
            } finally {
                context.report().recordStep(stage.id(), System.nanoTime() - stepStart);
            }
        } while (System.nanoTime() < deadline);
    }

    private boolean sourceIsActive() {
        Minecraft minecraft = context.minecraft();
        IntegratedServer server = minecraft.getSingleplayerServer();
        return minecraft.level == sourceLevel && minecraft.getConnection() == sourceConnection
            && !(minecraft.getOverlay() instanceof LoadingOverlay)
            && (server == null ? null : ((ServerResourcesAccess) server).mcmods$resources().getResourceManager()) == sourceServerResources;
    }

    private void publishArchive() {
        try {
            packaging.publish();
            output = archive;
            phase = Phase.PUBLISHED;
        } catch (IOException failure) {
            context.report().packageFailed(failure);
            retainStaging();
        }
    }

    private void retainCancelledExport() {
        cancelled = true;
        if (stageStarted) {
            discardStage(stages.getFirst(), null);
            stageStarted = false;
        }
        context.report().finish(true);
        retainStaging();
    }

    private void discardStage(ExportStage stage, Throwable original) {
        try {
            stage.discard();
        } catch (Throwable cleanupFailure) {
            ExportReport.rethrowFatal(cleanupFailure);
            if (original == null) {
                context.report().error(stage.id(), "stage", cleanupFailure);
            } else if (original != cleanupFailure) {
                original.addSuppressed(cleanupFailure);
            }
        }
    }

    private void retainStaging() {
        packaging.retain(manifest(null));
        phase = Phase.RETAINING;
    }

    private String manifest(String archiveName) {
        return JsonFiles.GSON.toJson(context.report().manifest(config, context.languages(), archiveName));
    }

    private void finish(boolean clientStopping) {
        boolean packaged = phase == Phase.PUBLISHED;
        try {
            packaging.awaitFinalization();
        } catch (IOException failure) {
            context.report().error("package", packaged ? "staging_cleanup" : "manifest", failure);
        } finally {
            phase = Phase.FINISHED;
            context.report().closeDiagnostics();
        }
        if (packaged) {
            notify(new TextComponent("[mcmods_exporter] 导出完成: " + archive.toAbsolutePath()));
            if (!clientStopping && config.exitAfterExport() && sourceIsActive()) {
                context.minecraft().stop();
            }
        } else if (cancelled) {
            notify(new TextComponent("[mcmods_exporter] 已取消: " + context.root().toAbsolutePath()));
        } else {
            notify(new TextComponent("[mcmods_exporter] 无法生成 ZIP。请检查输出目录和本地游戏日志。"));
        }
    }

    boolean cancel() {
        if (phase != Phase.COLLECTING && phase != Phase.PACKAGING) {
            return false;
        }
        cancelled = true;
        packaging.requestCancellation();
        return true;
    }

    void clientStopping() {
        if (cancel()) {
            retainCancelledExport();
        }
        if (!isFinished()) {
            finish(true);
        }
    }

    boolean isFinished() {
        return phase == Phase.FINISHED;
    }

    String status() {
        switch (phase) {
            case COLLECTING: return stages.isEmpty() ? "running stage=packaging"
                : "running stage=" + stages.getFirst().id()
                    + " (" + (stageCount - stages.size() + 1) + "/" + stageCount + ")";
            case PACKAGING: return "running stage=packaging";
            case PUBLISHED: return "running stage=cleanup";
            case RETAINING: return "running stage=retaining_staging";
            case FINISHED: return "idle";
        }
        throw new AssertionError(phase);
    }

    Path output() {
        return output;
    }

    private void notify(Component message) {
        try {
            notifier.accept(message);
        } catch (Throwable failure) {
            ExportReport.rethrowFatal(failure);
        }
    }

    private enum Phase {
        COLLECTING, PACKAGING, PUBLISHED, RETAINING, FINISHED
    }
}
