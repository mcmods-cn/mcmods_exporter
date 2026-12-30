package cn.mcmod.wiki.exporter.stage;

import mekanism.api.chemical.ChemicalStack;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JeiIngredientBridgeTest {
    @Test
    void unknownHelpersPreserveZeroAndOmitUnavailableValues() {
        var ingredient = new Object();
        assertEquals(0, JeiIngredientBridge.amount(ingredient, () -> 0));
        assertEquals(-1, JeiIngredientBridge.amount(ingredient, () -> { throw new NoSuchMethodError(); }));
        assertNull(JeiIngredientBridge.stackResource(ingredient));
        assertThrows(InternalError.class, () -> JeiIngredientBridge.amount(ingredient, () -> { throw new InternalError(); }));
    }

    @Test
    void optionalChemicalFallbackKeepsLongAmountsWithoutOverridingObservedZero() {
        var stack = new ChemicalStack();
        assertEquals(0, JeiIngredientBridge.amount(stack, () -> 0));
        assertEquals(5_000_000_000L, JeiIngredientBridge.amount(stack, () -> -1));
        var resource = JeiIngredientBridge.stackResource(stack);
        assertEquals("fixture:oxygen", resource.toString());
        assertEquals("fixture:oxygen", JeiIngredientBridge.uniqueId(null, stack, resource));
    }

    @Test
    void reflectedGetterDoesNotHideFatalErrors() {
        var stack = new ChemicalStack() {
            @Override public long getAmount() { throw new InternalError("fixture"); }
        };
        assertThrows(InternalError.class, () -> JeiIngredientBridge.amount(stack, () -> -1));
    }

    @Test
    void unifiedChemicalsRetainTheirFamilyWithoutGuessingLegacySubtypes() {
        String type = "mekanism.api.chemical.ChemicalStack";
        assertEquals("custom", JeiIngredientPolicy.kind("chemical", type));
        assertEquals("unknown", JeiIngredientPolicy.mekanismChemicalType(type));
        assertEquals("fluid", JeiIngredientPolicy.kind("fluid_stack", "net.neoforged.neoforge.fluids.FluidStack"));
    }
}
