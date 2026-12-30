package cn.mcmod.wiki.exporter.util;

import com.google.common.collect.ImmutableMap;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ComponentLocalizerTest {
    @Test
    void localizesNestedArgumentsAndSiblings() {
        ITextComponent component = new TextComponentTranslation(
            "advancement.example.title",
            new TextComponentTranslation("item.examplemod.crystal")
        ).appendSibling(new TextComponentString("!"));

        String localized = ComponentLocalizer.localize(component, ImmutableMap.of(
            "advancement.example.title", "收集 %s",
            "item.examplemod.crystal", "水晶"
        ));

        assertEquals("收集 水晶!", localized);
    }

    @Test
    void supportsIndexedPlaceholdersAndEscapedPercent() {
        ITextComponent component = new TextComponentTranslation("format.example", "甲", "乙");

        String localized = ComponentLocalizer.localize(component, ImmutableMap.of(
            "format.example", "%2$s + %1$s = 100%%"
        ));

        assertEquals("乙 + 甲 = 100%", localized);
    }
}
