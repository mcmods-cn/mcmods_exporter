package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.ExportReport;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Read-only access to the few 1.12 fields with no public getters. Try MCP and production SRG names. */
final class ClassicAccess {
    private ClassicAccess() {}

    @SuppressWarnings("unchecked")
    static <T> T field(Object object, String... names) {
        if (object == null) return null;
        Class<?> type = object instanceof Class ? (Class<?>) object : object.getClass();
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (String name : names) {
                try {
                    Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    return (T) f.get(object instanceof Class ? null : object);
                } catch (ReflectiveOperationException | SecurityException ignored) { }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    static <T> T call(Object object, String name, String srg, Class<?> parameter, Object arg) {
        for (Class<?> c = object.getClass(); c != null; c = c.getSuperclass()) {
            for (String candidate : new String[]{name, srg}) {
                try {
                    Method m = parameter == null ? c.getDeclaredMethod(candidate) : c.getDeclaredMethod(candidate, parameter);
                    m.setAccessible(true);
                    return (T) (parameter == null ? m.invoke(object) : m.invoke(object, arg));
                } catch (ReflectiveOperationException | SecurityException failure) {
                    ExportReport.rethrowFatal(failure);
                }
            }
        }
        return null;
    }
}
