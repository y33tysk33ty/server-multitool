package servermultitool.core.lag;

import java.util.Optional;

/**
 * Something that got much bigger between two snapshots. {@code what} is an entity type id, {@link #BLOCK_ENTITIES_PREFIX}
 * plus a mod id, {@link #LOADED_CHUNKS_PREFIX} plus a dimension id, or (with {@code where}) a {@link Category} name.
 */
public record Growth(String what, Optional<ChunkRef> where, int from, int to, long minutes) {
    public static final String BLOCK_ENTITIES_PREFIX = "BLOCK_ENTITIES:";
    public static final String LOADED_CHUNKS_PREFIX = "LOADED_CHUNKS:";

    /** The category counted in a chunk, for chunk growth; empty for every other kind. */
    public Optional<Category> category() {
        if (where.isEmpty()) {
            return Optional.empty();
        }
        for (Category c : Category.values()) {
            if (c.name().equals(what)) {
                return Optional.of(c);
            }
        }
        return Optional.empty();
    }
}
