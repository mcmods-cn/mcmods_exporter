package cn.mcmod.wiki.exporter.task;

import cn.mcmod.wiki.exporter.McModsExporter;
import cn.mcmod.wiki.exporter.config.ExportConfig;
import com.google.common.collect.ImmutableList;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import me.shedaniel.architectury.platform.Platform;
import net.minecraft.resources.ResourceLocation;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

public final class ExportReport {
    static final int MAX_ERROR_SAMPLES = 128;
    private final Instant startedAt = Instant.now();
    private final JsonArray errors = new JsonArray();
    private final Set<ErrorKey> sampled = new HashSet<>();
    private final LocalExportDiagnostics local;
    private long errorCount;
    private final Map<String, StageInfo> stages = new LinkedHashMap<>();
    private List<String> selectedModules = ImmutableList.of();
    private String status = "running";
    private Instant finishedAt;

    public ExportReport() {
        this.local = null;
    }

    ExportReport(Path logDirectory, Path staging, String archiveName) {
        this.local = new LocalExportDiagnostics(logDirectory, staging, archiveName);
    }

    /** Preserves fatal JVM errors across reflection and resource cleanup. */
    public static void rethrowFatal(Throwable throwable) {
        rethrowUnwrappedFatal(throwable);
        if (throwable instanceof InvocationTargetException) {
            InvocationTargetException invocation = (InvocationTargetException) throwable;
            rethrowSuppressedFatal(invocation.getCause());
        }
        rethrowSuppressedFatal(throwable);
    }

    private static void rethrowSuppressedFatal(Throwable throwable) {
        if (throwable != null) {
            // A failed write can be the primary exception even when its cleanup fails fatally.
            for (Throwable suppressed : throwable.getSuppressed()) {
                rethrowUnwrappedFatal(suppressed);
            }
        }
    }

    private static void rethrowUnwrappedFatal(Throwable throwable) {
        if (throwable instanceof InvocationTargetException) {
            InvocationTargetException invocation = (InvocationTargetException) throwable;
            throwable = invocation.getCause();
        }
        if (throwable instanceof VirtualMachineError) {
            VirtualMachineError fatal = (VirtualMachineError) throwable;
            throw fatal;
        }
        if (throwable instanceof ThreadDeath) {
            ThreadDeath death = (ThreadDeath) throwable;
            throw death;
        }
    }

    void recordStep(String id, long nanoseconds) {
        StageInfo stage = stages.get(id);
        if (stage == null) {
            return;
        }
        stage.workSteps++;
        stage.longestStepNanos = Math.max(stage.longestStepNanos, nanoseconds);
    }

    public void stageStarted(String id) {
        stages.computeIfAbsent(id, ignored -> new StageInfo()).startedAt = Instant.now();
    }

    public void stageFinished(String id) {
        StageInfo stage = stages.computeIfAbsent(id, ignored -> new StageInfo());
        stage.finishedAt = Instant.now();
        stage.status = "complete";
    }

    public void stageFailed(String id, Throwable throwable) {
        StageInfo stage = stages.computeIfAbsent(id, ignored -> new StageInfo());
        stage.finishedAt = Instant.now();
        stage.status = "failed";
        error(id, "stage", throwable);
    }

    public void addCount(String stageId, String key, long amount) {
        StageInfo stage = stages.computeIfAbsent(stageId, ignored -> new StageInfo());
        stage.counts.merge(key, amount, Long::sum);
    }

    public void modulesSelected(List<String> modules) {
        selectedModules = ImmutableList.copyOf(modules);
    }

    public void error(String stageId, String subject, Throwable throwable) {
        // Free-form context can come from third-party helpers. Only fixed operation
        // names or a typed Minecraft resource ID belong in an uploadable manifest.
        subject = subject == null ? "object" : subject;
        String publicSubject;
        switch (subject) {
            case "stage":
            case "zip":
            case "index":
            case "categories_index":
            case "manifest":
            case "create":
            case "staging_cleanup": publicSubject = subject; break;
            default: publicSubject = "object"; break;
        }
        recordError(stageId, subject, publicSubject, throwable);
    }

    public void error(String stageId, ResourceLocation object, Throwable throwable) {
        if (object == null) {
            error(stageId, "object", throwable);
            return;
        }
        String id = object.toString();
        String path = object.getPath();
        boolean safe = id.length() <= 256 && !path.startsWith("/") && !path.contains("..") && !path.contains("//");
        recordError(stageId, id, safe ? id : "object", throwable);
    }

    private void recordError(String stageId, String subject, String publicSubject, Throwable throwable) {
        rethrowFatal(throwable);
        errorCount++;
        // Keep one sample for a terminal archive failure even after an object error storm.
        boolean packageFailure = stageId.equals("package") && publicSubject.equals("zip");
        if (sampled.size() >= MAX_ERROR_SAMPLES - (packageFailure ? 0 : 1)) {
            return;
        }
        String key = subject.length() <= 512 ? subject : subject.substring(0, 512);
        if (!sampled.add(new ErrorKey(stageId, key, throwable.getClass()))) {
            return;
        }
        if (local != null) {
            local.sample(stageId, subject, throwable, packageFailure);
        }
        JsonObject error = new JsonObject();
        error.addProperty("stage", stageId);
        error.addProperty("subject", publicSubject);
        String failure = throwable.getClass().getSimpleName();
        error.addProperty("message", failure.isEmpty() ? "Export error" : failure);
        errors.add(error);
    }

    void closeDiagnostics() {
        if (local != null) {
            local.close(errorCount);
        }
    }

    public void finish(boolean cancelled) {
        status = cancelled ? "cancelled" : "complete";
        finishedAt = Instant.now();
    }

    void packageFailed(IOException failure) {
        finishedAt = Instant.now();
        status = "failed";
        error("package", "zip", failure);
    }

    public JsonObject manifest(ExportConfig config, List<String> exportedLanguages, String archiveName) {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", McModsExporter.SCHEMA_VERSION);
        root.addProperty("exporter_version", Platform.getMod(McModsExporter.MOD_ID).getVersion());
        root.addProperty("started_at", startedAt.toString());
        if (finishedAt != null) {
            root.addProperty("finished_at", finishedAt.toString());
            root.addProperty("duration_ms", finishedAt.toEpochMilli() - startedAt.toEpochMilli());
        }
        root.addProperty("minecraft_version", Platform.getMinecraftVersion());
        root.addProperty("loader", Platform.isFabric() ? "fabric" : Platform.isForge() ? "forge" : "unknown");
        root.addProperty("package_format", archiveName == null ? "directory" : "zip");
        if (archiveName != null) {
            root.addProperty("archive_name", archiveName);
        }

        JsonObject configuration = new JsonObject();
        JsonArray namespaces = new JsonArray();
        config.namespaces().forEach(namespaces::add);
        configuration.add("namespaces", namespaces);
        configuration.addProperty("all_namespaces", config.namespaces().isEmpty());
        JsonArray languages = new JsonArray();
        exportedLanguages.forEach(languages::add);
        configuration.add("languages", languages);
        JsonArray sizes = new JsonArray();
        config.imageSizes().forEach(sizes::add);
        configuration.add("image_sizes", sizes);
        configuration.addProperty("profile", config.profile().wireId());
        configuration.addProperty("automatic", config.automatic());
        JsonArray modules = new JsonArray();
        selectedModules.forEach(modules::add);
        configuration.add("modules", modules);
        JsonArray excludedRecipeTypes = new JsonArray();
        config.excludedRecipeTypes().forEach(excludedRecipeTypes::add);
        configuration.add("excluded_recipe_type_ids", excludedRecipeTypes);
        JsonArray templateOnlyRecipeTypes = new JsonArray();
        config.templateOnlyRecipeTypes().forEach(templateOnlyRecipeTypes::add);
        configuration.add("template_only_recipe_type_ids", templateOnlyRecipeTypes);
        root.add("configuration", configuration);

        writeStageResults(root);
        return root;
    }

    void writeStageResults(JsonObject root) {
        root.addProperty("status", status);
        JsonArray stageArray = new JsonArray();
        stages.forEach((id, info) -> stageArray.add(info.toJson(id)));
        root.add("stages", stageArray);
        root.add("errors", errors);
        root.addProperty("error_count", errorCount);
        if (errorCount > errors.size()) {
            root.addProperty("errors_omitted", errorCount - errors.size());
        }
    }

    private static final class ErrorKey {
        private final String stage;
        private final String subject;
        private final Class<?> failure;

        private ErrorKey(String stage, String subject, Class<?> failure) {
            this.stage = stage;
            this.subject = subject;
            this.failure = failure;
        }

        @Override public boolean equals(Object value) {
            if (!(value instanceof ErrorKey)) return false;
            ErrorKey other = (ErrorKey) value;
            return Objects.equals(stage, other.stage)
                && Objects.equals(subject, other.subject)
                && Objects.equals(failure, other.failure);
        }

        @Override public int hashCode() {
            return Objects.hash(stage, subject, failure);
        }
    }

    private static final class StageInfo {
        private Instant startedAt;
        private Instant finishedAt;
        private String status = "running";
        private long workSteps;
        private long longestStepNanos;
        private final Map<String, Long> counts = new LinkedHashMap<>();

        private JsonObject toJson(String id) {
            JsonObject json = new JsonObject();
            json.addProperty("id", id);
            json.addProperty("status", status);
            if (workSteps > 0) {
                json.addProperty("work_steps", workSteps);
                json.addProperty("max_step_us", longestStepNanos / 1000);
            }
            if (startedAt != null && finishedAt != null) {
                json.addProperty("duration_ms", finishedAt.toEpochMilli() - startedAt.toEpochMilli());
            }
            JsonObject countJson = new JsonObject();
            counts.forEach(countJson::addProperty);
            json.add("counts", countJson);
            return json;
        }
    }
}
