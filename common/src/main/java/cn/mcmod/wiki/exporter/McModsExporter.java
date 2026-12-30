package cn.mcmod.wiki.exporter;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

public final class McModsExporter {
    public static final String VERSION = "0.10.2";
    public static final String MOD_ID = "mcmods_exporter";
    public static final String SCHEMA_VERSION = "mcmods-export/v1";
    public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

    private McModsExporter() {
    }
}
