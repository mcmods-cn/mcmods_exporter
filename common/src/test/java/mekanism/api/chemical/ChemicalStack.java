package mekanism.api.chemical;

import net.minecraft.resources.ResourceLocation;

/** Test-only stand-in for the optional 10.7 public getters. Never packaged with the exporter. */
public class ChemicalStack {
    public ResourceLocation getTypeRegistryName() {
        return ResourceLocation.parse("fixture:oxygen");
    }

    public long getAmount() {
        return 5_000_000_000L;
    }
}
