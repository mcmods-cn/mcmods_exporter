package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportReport;
import com.google.common.collect.ImmutableSet;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Comparator;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** Conservative, cross-version extraction of common machine-recipe scalars. */
final class RecipeParameterExtractor {
    private static final Set<String> EXACT_METHODS = ImmutableSet.of(
        "getEnergy", "getEnergyRequired", "getEnergyUsage", "getEnergyPerTick",
        "getDuration", "getTime", "getProcessingTime", "getCookTime", "getCookingTime", "getTicks",
        "getTemperature", "getMinTemperature", "getMaxTemperature", "getPressure",
        "getChance", "getExperience", "getXp", "getHeat", "getRequiredHeat"
    );

    private RecipeParameterExtractor() {
    }

    static JsonObject extract(Object recipe) {
        JsonObject result = new JsonObject();
        if (recipe == null) {
            return result;
        }
        TreeSet<Method> methods = new TreeSet<>(Comparator.comparing(Method::getName));
        for (Method method : recipe.getClass().getMethods()) {
            if (Modifier.isPublic(method.getModifiers())
                && method.getParameterCount() == 0
                && isAllowed(method.getName())) {
                methods.add(method);
            }
        }
        for (Method method : methods) {
            try {
                Object value = method.invoke(recipe);
                addScalar(result, snakeCase(method.getName().substring(3)), value);
            } catch (Throwable failure) {
                ExportReport.rethrowFatal(failure);
                // Optional mod APIs are allowed to reject calls without a live machine.
            }
        }
        return result;
    }

    private static boolean isAllowed(String method) {
        if (EXACT_METHODS.contains(method)) {
            return true;
        }
        return method.matches("get(Min|Max)?(Energy|Time|Duration|Ticks|Temperature|Pressure|Chance|Heat)(Required|Usage|PerTick)?");
    }

    private static void addScalar(JsonObject target, String key, Object value) {
        if (value instanceof Number && !Double.isFinite(((Number) value).doubleValue())) return;
        if (value instanceof Byte || value instanceof Short || value instanceof Integer
            || value instanceof Long || value instanceof Float || value instanceof Double) {
            target.addProperty(key, (Number) value);
        } else if (value instanceof Boolean) target.addProperty(key, (Boolean) value);
        else if (value instanceof String) target.addProperty(key, (String) value);
        else if (value instanceof Enum<?>) target.addProperty(key, ((Enum<?>) value).name().toLowerCase(Locale.ROOT));
        else if (value instanceof ResourceLocation) target.addProperty(key, value.toString());
        else if (value != null && value.getClass().getSimpleName().equals("FloatingLong")) {
            target.addProperty(key, value.toString());
        }
    }

    private static String snakeCase(String value) {
        return value.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }
}
