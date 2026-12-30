package cn.mcmod.wiki.exporter.render;

import cn.mcmod.wiki.exporter.util.ProbabilityText;
import com.google.common.collect.ImmutableList;
import com.mojang.math.Matrix4f;
import com.mojang.math.Vector4f;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Only the exporter thread's JEI pass intercepts direct GUI item draws and per-recipe labels. */
public final class JeiRenderScope implements AutoCloseable {
    private static final ThreadLocal<JeiRenderScope> CURRENT = new ThreadLocal<>();
    private final List<ProbabilityText.Draw> labels = new ArrayList<>();
    private final JeiRenderScope previous = CURRENT.get();

    JeiRenderScope() {
        CURRENT.set(this);
    }

    public static boolean active() {
        return CURRENT.get() != null;
    }

    public static boolean capture(String text, float x, float y, Matrix4f pose) {
        JeiRenderScope scope = CURRENT.get();
        if (scope == null) return false;
        Optional<ProbabilityText.Match> match = ProbabilityText.parse(text);
        if (!match.isPresent()) return false;
        Vector4f point = new Vector4f(x, y, 0, 1);
        point.transform(pose);
        scope.labels.add(new ProbabilityText.Draw(match.get(), Math.round(point.x()), Math.round(point.y())));
        return true;
    }

    public static boolean capture(FormattedCharSequence sequence, float x, float y, Matrix4f pose) {
        if (!active()) return false;
        StringBuilder text = new StringBuilder();
        sequence.accept((index, style, codePoint) -> {
            text.appendCodePoint(codePoint);
            return true;
        });
        return capture(text.toString(), x, y, pose);
    }

    List<ProbabilityText.Draw> labels() {
        return ImmutableList.copyOf(labels);
    }

    @Override
    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
