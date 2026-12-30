package cn.mcmod.wiki.exporter.task;

import java.io.IOException;

public interface ExportStage {
    String id();

    default void start(ExportContext context) throws Exception {
    }

    StageResult step(ExportContext context) throws Exception;

    /** Release incomplete work on the client thread before the job leaves this stage. */
    default void discard() throws IOException {
    }

    default String progress() {
        return "";
    }
}
