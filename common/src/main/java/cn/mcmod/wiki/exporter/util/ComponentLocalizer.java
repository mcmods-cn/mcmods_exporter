package cn.mcmod.wiki.exporter.util;

import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentKeybind;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ComponentLocalizer {
    private static final Pattern FORMAT = Pattern.compile("%(?:(\\d+)\\$)?([A-Za-z%]|$)");

    private ComponentLocalizer() {
    }

    public static String localize(ITextComponent component, Map<String, String> translations) {
        if (!(component instanceof TextComponentString)
            && !(component instanceof TextComponentKeybind)
            && !(component instanceof TextComponentTranslation)) {
            return component.getUnformattedText();
        }
        StringBuilder output = new StringBuilder(localizeContents(component, translations));
        for (ITextComponent sibling : component.getSiblings()) {
            output.append(localize(sibling, translations));
        }
        return output.toString();
    }

    private static String localizeContents(ITextComponent component, Map<String, String> translations) {
        if (component instanceof TextComponentString) {
            TextComponentString literal = (TextComponentString) component;
            return literal.getText();
        }
        if (component instanceof TextComponentKeybind) {
            TextComponentKeybind keybind = (TextComponentKeybind) component;
            return translations.getOrDefault(keybind.getKeybind(), keybind.getKeybind());
        }
        if (component instanceof TextComponentTranslation) {
            TextComponentTranslation translatable = (TextComponentTranslation) component;
            String template = translations.get(translatable.getKey());
            if (template == null) {
                template = translatable.getKey();
            }
            return applyArguments(template, translatable.getFormatArgs(), translations);
        }
        return "";
    }

    private static String applyArguments(String template, Object[] arguments, Map<String, String> translations) {
        Matcher matcher = FORMAT.matcher(template);
        StringBuilder output = new StringBuilder();
        int cursor = 0;
        int implicitIndex = 0;
        while (matcher.find()) {
            output.append(template, cursor, matcher.start());
            String token = matcher.group(2);
            if ("%".equals(token) && "%%".equals(matcher.group())) {
                output.append('%');
            } else if ("s".equals(token)) {
                String explicit = matcher.group(1);
                int index = explicit == null ? implicitIndex++ : Integer.parseInt(explicit) - 1;
                output.append(argument(index, arguments, translations));
            } else {
                output.append(matcher.group());
            }
            cursor = matcher.end();
        }
        output.append(template, cursor, template.length());
        return output.toString();
    }

    private static String argument(int index, Object[] arguments, Map<String, String> translations) {
        if (index < 0 || index >= arguments.length) {
            return "%" + (index + 1) + "$s";
        }
        Object argument = arguments[index];
        if (argument instanceof ITextComponent) {
            ITextComponent component = (ITextComponent) argument;
            return localize(component, translations);
        }
        return String.valueOf(argument);
    }
}
