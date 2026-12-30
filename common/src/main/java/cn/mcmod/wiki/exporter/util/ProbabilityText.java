package cn.mcmod.wiki.exporter.util;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Locale-tolerant parsing for probability text emitted by JEI integrations. */
public final class ProbabilityText {
    private static final Pattern PERCENT = Pattern.compile(
        "(?<![\\d.])([<>≤≥]?)\\s*(\\d{1,3}(?:[.,]\\d+)?)\\s*[%％]"
    );

    private ProbabilityText() {
    }

    public static Optional<Match> parse(String text) {
        if (text == null || text.trim().isEmpty()) {
            return Optional.empty();
        }
        Matcher matcher = PERCENT.matcher(text);
        if (!matcher.find()) {
            return Optional.empty();
        }
        double percent;
        try {
            percent = Double.parseDouble(matcher.group(2).replace(',', '.'));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
        if (percent < 0.0D || percent > 100.0D) {
            return Optional.empty();
        }
        String comparator;
        switch (matcher.group(1)) {
            case "<": comparator = "less_than"; break;
            case ">": comparator = "greater_than"; break;
            case "≤": comparator = "less_than_or_equal"; break;
            case "≥": comparator = "greater_than_or_equal"; break;
            default: comparator = "exact"; break;
        }
        return Optional.of(new Match(percent / 100.0D, percent, comparator, text, matcher.start(), matcher.end()));
    }

    public static final class Match {
        private final double probability;
        private final double percent;
        private final String comparator;
        private final String text;
        private final int start;
        private final int end;

        public Match(double probability, double percent, String comparator, String text, int start, int end) {
            this.probability = probability;
            this.percent = percent;
            this.comparator = comparator;
            this.text = text;
            this.start = start;
            this.end = end;
        }

        public double probability() { return probability; }
        public double percent() { return percent; }
        public String comparator() { return comparator; }
        public String text() { return text; }
        public int start() { return start; }
        public int end() { return end; }

        @Override public boolean equals(Object value) {
            if (!(value instanceof Match)) return false;
            Match other = (Match) value;
            return Objects.equals(probability, other.probability)
                && Objects.equals(percent, other.percent)
                && Objects.equals(comparator, other.comparator)
                && Objects.equals(text, other.text)
                && Objects.equals(start, other.start)
                && Objects.equals(end, other.end);
        }

        @Override public int hashCode() {
            return Objects.hash(probability, percent, comparator, text, start, end);
        }
    }

    public static final class Draw {
        private final Match match;
        private final int x;
        private final int y;

        public Draw(Match match, int x, int y) {
            this.match = match;
            this.x = x;
            this.y = y;
        }

        public Match match() { return match; }
        public int x() { return x; }
        public int y() { return y; }

        @Override public boolean equals(Object value) {
            if (!(value instanceof Draw)) return false;
            Draw other = (Draw) value;
            return Objects.equals(match, other.match)
                && Objects.equals(x, other.x)
                && Objects.equals(y, other.y);
        }

        @Override public int hashCode() {
            return Objects.hash(match, x, y);
        }
    }
}
