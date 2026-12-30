package cn.mcmod.wiki.exporter.stage;

import com.google.common.collect.ImmutableList;
import mezz.jei.api.recipe.IIngredientType;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.IIngredientRegistry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The outer list denotes slots, including blank ones. The inner list denotes cycling alternatives. */
final class JeiLegacyIngredients implements IIngredients {
    private final Map<IIngredientType<?>, List<?>> inputs = new IdentityHashMap<>();
    private final Map<IIngredientType<?>, List<?>> outputs = new IdentityHashMap<>();

    private final IIngredientRegistry registry;

    JeiLegacyIngredients(IIngredientRegistry registry) {
        this.registry = registry;
    }

    // A registry may associate multiple tokens with a Java base class.
    // Only resolve by class when a pre-4.12 plugin explicitly requests that API.
    @Override public <T> void setInput(Class<? extends T> c, T value) {
        setInput(registry.<T>getIngredientType(c), value);
    }

    @Override public <T> void setInputs(Class<? extends T> c, List<T> values) {
        setInputs(registry.<T>getIngredientType(c), values);
    }

    @Override public <T> void setInputLists(Class<? extends T> c, List<List<T>> values) {
        setInputLists(registry.<T>getIngredientType(c), values);
    }

    @Override public <T> void setOutput(Class<? extends T> c, T value) {
        setOutput(registry.<T>getIngredientType(c), value);
    }

    @Override public <T> void setOutputs(Class<? extends T> c, List<T> values) {
        setOutputs(registry.<T>getIngredientType(c), values);
    }

    @Override public <T> void setOutputLists(Class<? extends T> c, List<List<T>> values) {
        setOutputLists(registry.<T>getIngredientType(c), values);
    }

    @Override public <T> List<List<T>> getInputs(Class<? extends T> c) {
        return getInputs(registry.<T>getIngredientType(c));
    }

    @Override public <T> List<List<T>> getOutputs(Class<? extends T> c) {
        return getOutputs(registry.<T>getIngredientType(c));
    }

    private <T> List<List<T>> snapshot(IIngredientType<T> type, List<List<T>> slots) {
        List<List<T>> copy = new ArrayList<>();
        for (List<T> slot : slots) {
            List<T> values = slot == null ? new ArrayList<>() : new ArrayList<>(slot);
            if (!values.isEmpty()) {
                List<T> expanded = registry.getIngredientHelper(type).expandSubtypes(new ArrayList<>(values));
                if (expanded != null && !expanded.isEmpty()) values = new ArrayList<>(expanded);
            }
            copy.add(values);
        }
        return copy;
    }

    @Override public <T> void setInput(IIngredientType<T> type, T value) {
        setInputs(type, Collections.singletonList(value));
    }

    @Override public <T> void setInputs(IIngredientType<T> type, List<T> values) {
        setInputLists(type, values.stream().map(Collections::singletonList).collect(Collectors.toList()));
    }

    @Override public <T> void setInputLists(IIngredientType<T> type, List<List<T>> slots) {
        inputs.put(type, snapshot(type, slots));
    }

    @Override public <T> void setOutput(IIngredientType<T> type, T value) {
        setOutputs(type, Collections.singletonList(value));
    }

    @Override public <T> void setOutputs(IIngredientType<T> type, List<T> values) {
        setOutputLists(type, values.stream().map(Collections::singletonList).collect(Collectors.toList()));
    }

    @Override public <T> void setOutputLists(IIngredientType<T> type, List<List<T>> slots) {
        outputs.put(type, snapshot(type, slots));
    }

    // Each entry is written with the same type token as its key, even for mod-defined ingredients.
    @SuppressWarnings("unchecked")
    @Override public <T> List<List<T>> getInputs(IIngredientType<T> type) {
        return (List<List<T>>) inputs.getOrDefault(type, ImmutableList.of());
    }

    @SuppressWarnings("unchecked")
    @Override public <T> List<List<T>> getOutputs(IIngredientType<T> type) {
        return (List<List<T>>) outputs.getOrDefault(type, ImmutableList.of());
    }
}
