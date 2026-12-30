package cn.mcmod.wiki.exporter.stage;

import com.google.common.collect.ImmutableList;
import com.google.gson.JsonObject;
import net.minecraft.entity.ai.attributes.ModifiableAttributeInstance;
import net.minecraft.entity.ai.attributes.AttributeMap;
import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.entity.ai.attributes.RangedAttribute;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class RegistryPropertyExtractorTest {
    @Test
    void normalizesVanillaMiningTags() {
        JsonObject mining = RegistryPropertyExtractor.normalizeBlockMining(ImmutableList.of(
            "minecraft:needs_iron_tool",
            "minecraft:mineable/pickaxe"
        ), true);

        assertEquals(true, mining.get("requires_correct_tool").getAsBoolean());
        assertEquals("pickaxe", mining.getAsJsonArray("preferred_tools").get(0).getAsString());
        assertEquals("iron", mining.get("required_tier").getAsString());
        assertEquals(2, mining.get("required_mining_level").getAsInt());
    }

    @Test
    void preservesUnknownModdedTierWithoutInventingNumericLevel() {
        JsonObject mining = RegistryPropertyExtractor.normalizeBlockMining(ImmutableList.of(
            "example:mineable/hammers",
            "example:needs_osmium_tool"
        ), true);

        assertEquals("hammer", mining.getAsJsonArray("preferred_tools").get(0).getAsString());
        assertEquals("osmium", mining.get("required_tier").getAsString());
        assertFalse(mining.has("required_mining_level"));
    }

    @Test
    void selectsHighestKnownRequiredTier() {
        JsonObject mining = RegistryPropertyExtractor.normalizeBlockMining(ImmutableList.of(
            "minecraft:needs_stone_tool",
            "minecraft:needs_diamond_tool"
        ), true);

        assertEquals("diamond", mining.get("required_tier").getAsString());
        assertEquals(3, mining.get("required_mining_level").getAsInt());
    }

    @Test
    void appliesAttributeOperationsInMinecraftOrder() {
        List<AttributeModifier> modifiers = ImmutableList.of(
            new AttributeModifier("addition", 2.0D, 0),
            new AttributeModifier("base", 0.5D, 1),
            new AttributeModifier("total", 0.25D, 2)
        );

        RangedAttribute attribute = new RangedAttribute(null, "fixture.combat", 5.0D, 0.0D, 200.0D);
        ModifiableAttributeInstance game = new ModifiableAttributeInstance(new AttributeMap(), attribute);
        modifiers.forEach(game::applyModifier);

        assertEquals(13.125D, game.getAttributeValue());
        assertEquals(game.getAttributeValue(), RegistryPropertyExtractor.equippedValue(attribute, 5.0D, modifiers));
    }

    @Test
    void equippedDisplayUsesTheGameAttributeRangeAndSpecifiedPlayerBase() {
        RangedAttribute attribute = new RangedAttribute(null, "fixture.combat", 2.0D, 0.0D, 16.0D);
        AttributeModifier addition = new AttributeModifier("addition", 14.0D, 0);
        assertEquals(16.0D, RegistryPropertyExtractor.equippedValue(attribute, 4.0D, ImmutableList.of(addition)));
        assertEquals(4.0D, RegistryPropertyExtractor.equippedValue(attribute, 4.0D, ImmutableList.of()));
    }
}
