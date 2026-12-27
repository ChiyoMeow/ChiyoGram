package io.github.chiyomeow.chiyogram.core.config;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Versioned, idempotent one-shot migration runner for {@link ConfigStore} namespaces.
 */
public final class ConfigMigration {

    public static final String SCHEMA_VERSION_KEY = "_chiyo_config_schema_version";

    public static final class Step {
        public final int targetVersion;
        public final String name;
        public final Runnable action;

        public Step(int targetVersion, String name, Runnable action) {
            if (targetVersion <= 0) {
                throw new IllegalArgumentException("targetVersion must be positive");
            }
            this.targetVersion = targetVersion;
            this.name = Objects.requireNonNull(name, "name");
            this.action = Objects.requireNonNull(action, "action");
        }
    }

    private ConfigMigration() {
    }

    /**
     * Runs all migration steps whose {@code targetVersion} is strictly greater than
     * the currently stored version, updating the stored version after each step.
     *
     * <p>Every step must declare a unique positive {@code targetVersion}; duplicate
     * versions fail fast before any migration action executes so steps can never be
     * silently skipped.
     *
     * @return number of steps executed
     */
    public static int runPending(ConfigStore store, List<Step> steps) {
        Objects.requireNonNull(store, "store");
        if (steps == null || steps.isEmpty()) {
            return 0;
        }
        List<Step> ordered = new ArrayList<>(steps.size());
        Set<Integer> seenVersions = new HashSet<>();
        for (Step step : steps) {
            Objects.requireNonNull(step, "step");
            if (!seenVersions.add(step.targetVersion)) {
                throw new IllegalArgumentException(
                        "Duplicate ConfigMigration targetVersion: " + step.targetVersion);
            }
            ordered.add(step);
        }
        ordered.sort(Comparator.comparingInt(s -> s.targetVersion));

        int currentVersion = store.getInt(SCHEMA_VERSION_KEY, 0);
        int executed = 0;
        for (Step step : ordered) {
            if (step.targetVersion <= currentVersion) {
                continue;
            }
            step.action.run();
            store.putInt(SCHEMA_VERSION_KEY, step.targetVersion);
            currentVersion = step.targetVersion;
            executed++;
        }
        return executed;
    }
}
