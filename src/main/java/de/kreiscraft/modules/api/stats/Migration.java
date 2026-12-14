package de.kreiscraft.modules.api.stats;

import java.util.ArrayList;
import java.util.List;

/** One numbered schema migration: SQL statements separated by semicolons. */
public record Migration(int version, String name, String sql) {

    public Migration {
        if (version < 1) {
            throw new IllegalArgumentException("migration version must be positive: " + version);
        }
    }

    /** The resource file name, e.g. {@code 001-init.sql}. */
    public String fileName() {
        return "%03d-%s.sql".formatted(version, name);
    }

    /** Individual statements with {@code --} comments removed. Triggers are not supported. */
    List<String> statements() {
        StringBuilder withoutComments = new StringBuilder();
        for (String line : sql.split("\n", -1)) {
            int comment = line.indexOf("--");
            withoutComments.append(comment >= 0 ? line.substring(0, comment) : line).append('\n');
        }
        List<String> out = new ArrayList<>();
        for (String statement : withoutComments.toString().split(";")) {
            if (!statement.isBlank()) {
                out.add(statement.strip());
            }
        }
        return out;
    }
}
