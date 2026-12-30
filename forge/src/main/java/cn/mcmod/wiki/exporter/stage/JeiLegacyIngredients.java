package cn.mcmod.wiki.exporter.stage;

import com.google.common.collect.ImmutableList;
import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.ingredients.IIngredientType;
import mezz.jei.api.ingredients.IIngredients;
import net.minecraft.world.item.crafting.Ingredient;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The outer list denotes slots, including blank ones. The inner list denotes cycling alternatives. */
final class JeiLegacyIngredients implements IIngredients {
    private final Map<IIngredientType<?>, List<?>> inputs = new IdentityHashMap<>();
    private final Map<IIngredientType<?>, List<?>> outputs = new IdentityHashMap<>();

    @Override
    public void setInputIngredients(List<Ingredient> values) {
        setInputLists(VanillaTypes.ITEM, values.stream()
            .map(value -> Arrays.asList(value.getItems())).collect(Collectors.toList()));
    }

    @Override public <T> void setInput(IIngredientType<T> type, T value) {
        setInputs(type, Collections.singletonList(value));
    }

    @Override public <T> void setInputs(IIngredientType<T> type, List<T> values) {
        setInputLists(type, values.stream().map(Collections::singletonList).collect(Collectors.toList()));
    }

    @Override public <T> void setInputLists(IIngredientType<T> type, List<List<T>> slots) {
        inputs.put(type, new ArrayList<>(slots));
    }

    @Override public <T> void setOutput(IIngredientType<T> type, T value) {
        setOutputs(type, Collections.singletonList(value));
    }

    @Override public <T> void setOutputs(IIngredientType<T> type, List<T> values) {
        setOutputLists(type, values.stream().map(Collections::singletonList).collect(Collectors.toList()));
    }

    @Override public <T> void setOutputLists(IIngredientType<T> type, List<List<T>> slots) {
        outputs.put(type, new ArrayList<>(slots));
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
