package cn.mcmod.wiki.exporter.stage;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Selects target-owned JEI recipes and keeps one preferred presentation per canonical recipe ID. */
final class JeiRecipeSelection {
    static final String FOREIGN_RECIPE_NAMESPACE = "foreign_recipe_namespace";
    static final String DUPLICATE_RECIPE_ID = "duplicate_recipe_id";

    private JeiRecipeSelection() {
    }

    static Result select(List<Candidate> candidates, Set<String> selectedNamespaces) {
        Map<Integer, String> exclusions = new LinkedHashMap<>();
        for (Candidate candidate : candidates) {
            if (selectedNamespaces.isEmpty()) {
                continue;
            }
            String sourceNamespace = candidate.canonicalRecipeId()
                ? namespace(candidate.recipeId())
                : namespace(candidate.presentationRecipeTypeId());
            if (!selectedNamespaces.contains(sourceNamespace)) {
                exclusions.put(candidate.ordinal(), FOREIGN_RECIPE_NAMESPACE);
            }
        }

        Map<String, List<Candidate>> groups = new LinkedHashMap<>();
        for (Candidate candidate : candidates) {
            if (exclusions.containsKey(candidate.ordinal())
                || !candidate.canonicalRecipeId()) {
                continue;
            }
            groups.computeIfAbsent(candidate.recipeId(), ignored -> new ArrayList<>()).add(candidate);
        }
        for (List<Candidate> group : groups.values()) {
            if (group.size() < 2) {
                continue;
            }
            Candidate preferred = group.stream()
                .min(Comparator
                    .comparingInt(JeiRecipeSelection::presentationPriority)
                    .thenComparingInt(Candidate::ordinal))
                .orElseThrow(IllegalStateException::new);
            for (Candidate candidate : group) {
                if (candidate.ordinal() != preferred.ordinal()) {
                    exclusions.put(candidate.ordinal(), DUPLICATE_RECIPE_ID);
                }
            }
        }

        Set<Integer> included = new HashSet<>();
        for (Candidate candidate : candidates) {
            if (!exclusions.containsKey(candidate.ordinal())) {
                included.add(candidate.ordinal());
            }
        }
        return new Result(ImmutableSet.copyOf(included), ImmutableMap.copyOf(exclusions));
    }

    private static int presentationPriority(Candidate candidate) {
        String presentationNamespace = namespace(candidate.presentationRecipeTypeId());
        boolean vanillaPresentation = "minecraft".equals(presentationNamespace);
        boolean ownerPresentation = namespace(candidate.recipeId()).equals(presentationNamespace);
        boolean nativePresentation = Objects.equals(
            candidate.presentationRecipeTypeId(),
            candidate.underlyingRecipeTypeId()
        );
        if (vanillaPresentation) {
            return 0;
        }
        if (ownerPresentation && nativePresentation) {
            return 1;
        }
        if (nativePresentation) {
            return 2;
        }
        if (ownerPresentation) {
            return 3;
        }
        return 4;
    }

    private static String namespace(String id) {
        int separator = id.indexOf(':');
        return separator > 0 ? id.substring(0, separator) : id;
    }

    static final class Candidate {
        private final int ordinal;
        private final String presentationRecipeTypeId;
        private final String recipeId;
        private final boolean canonicalRecipeId;
        private final String underlyingRecipeTypeId;

        Candidate(int ordinal, String presentationRecipeTypeId, String recipeId, boolean canonicalRecipeId, String underlyingRecipeTypeId) {
            this.ordinal = ordinal;
            this.presentationRecipeTypeId = presentationRecipeTypeId;
            this.recipeId = recipeId;
            this.canonicalRecipeId = canonicalRecipeId;
            this.underlyingRecipeTypeId = underlyingRecipeTypeId;
        }

        public int ordinal() { return ordinal; }
        public String presentationRecipeTypeId() { return presentationRecipeTypeId; }
        public String recipeId() { return recipeId; }
        public boolean canonicalRecipeId() { return canonicalRecipeId; }
        public String underlyingRecipeTypeId() { return underlyingRecipeTypeId; }

        @Override public boolean equals(Object value) {
            if (!(value instanceof Candidate)) return false;
            Candidate other = (Candidate) value;
            return Objects.equals(ordinal, other.ordinal)
                && Objects.equals(presentationRecipeTypeId, other.presentationRecipeTypeId)
                && Objects.equals(recipeId, other.recipeId)
                && Objects.equals(canonicalRecipeId, other.canonicalRecipeId)
                && Objects.equals(underlyingRecipeTypeId, other.underlyingRecipeTypeId);
        }

        @Override public int hashCode() {
            return Objects.hash(ordinal, presentationRecipeTypeId, recipeId, canonicalRecipeId, underlyingRecipeTypeId);
        }
    }

    static final class Result {
        private final Set<Integer> includedOrdinals;
        private final Map<Integer, String> exclusions;

        Result(Set<Integer> includedOrdinals, Map<Integer, String> exclusions) {
            this.includedOrdinals = includedOrdinals;
            this.exclusions = exclusions;
        }

        public Set<Integer> includedOrdinals() { return includedOrdinals; }
        public Map<Integer, String> exclusions() { return exclusions; }
    }
}
