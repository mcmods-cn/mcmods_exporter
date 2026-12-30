package cn.mcmod.wiki.exporter.stage;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RecipeParameterExtractorTest {
    @Test
    void onlyExportsAllowlistedScalarGetters() {
        JsonObject json = RecipeParameterExtractor.extract(new ExampleRecipe());
        assertEquals(200, json.get("energy_required").getAsInt());
        assertEquals(40, json.get("processing_time").getAsInt());
        assertFalse(json.has("secret"));
    }

    @Test
    void optionalGetterFailureKeepsOtherScalars() {
        RecipeWithUnavailableEnergy recipe = new RecipeWithUnavailableEnergy(() -> {
            throw new IllegalStateException("The machine is not running");
        });

        JsonObject json = RecipeParameterExtractor.extract(recipe);

        assertFalse(json.has("energy"));
        assertEquals(40, json.get("processing_time").getAsInt());
    }

    @Test
    void reflectedGetterPropagatesFatalVmError() {
        InternalError failure = new InternalError("Fixture VM failure");
        RecipeWithUnavailableEnergy recipe = new RecipeWithUnavailableEnergy(() -> { throw failure; });

        assertSame(failure, assertThrows(InternalError.class, () -> RecipeParameterExtractor.extract(recipe)));
    }

    @Test
    void reflectedGetterPropagatesThreadDeath() {
        ThreadDeath failure = new ThreadDeath();
        RecipeWithUnavailableEnergy recipe = new RecipeWithUnavailableEnergy(() -> { throw failure; });

        assertSame(failure, assertThrows(ThreadDeath.class, () -> RecipeParameterExtractor.extract(recipe)));
    }

    @Test
    void reflectedGetterCannotHideAFatalCloseFailureUnderAnIoError() {
        InternalError failure = new InternalError("Fixture VM failure at close");
        RecipeWithUnavailableEnergy recipe = new RecipeWithUnavailableEnergy(() -> {
            try (Closeable reading = () -> { throw failure; }) {
                throw new IOException("Could not read energy data");
            }
        });

        assertSame(failure, assertThrows(InternalError.class, () -> RecipeParameterExtractor.extract(recipe)));
    }

    public static final class ExampleRecipe {
        public int getEnergyRequired() { return 200; }
        public int getProcessingTime() { return 40; }
        public String getSecret() { return "do-not-export"; }
    }

    public static final class RecipeWithUnavailableEnergy {
        private final Callable<Integer> readEnergy;

        RecipeWithUnavailableEnergy(Callable<Integer> readEnergy) {
            this.readEnergy = readEnergy;
        }

        public int getEnergy() throws Exception {
            return readEnergy.call();
        }

        public int getProcessingTime() {
            return 40;
        }
    }
}
