package cn.mcmod.wiki.exporter.stage;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class WorldgenRegistryDefinitionsTest {
    @Test void preservesNamespacedDimensionAndVanillaIds() {
        assertEquals("minecraft:overworld", WorldgenRegistryDefinitions.dimension("Overworld", 0).toString());
        assertEquals("minecraft:the_nether", WorldgenRegistryDefinitions.dimension("Nether", -1).toString());
        assertEquals("minecraft:the_end", WorldgenRegistryDefinitions.dimension("End", 1).toString());
        assertEquals("example:moon_2", WorldgenRegistryDefinitions.dimension("Example:Moon 2", 12).toString());
        assertEquals("forge:outer_rim", WorldgenRegistryDefinitions.dimension("Outer Rim", 34).toString());
    }
}
