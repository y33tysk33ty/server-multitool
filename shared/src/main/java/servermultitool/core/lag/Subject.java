package servermultitool.core.lag;

import servermultitool.core.lag.fix.FreezeRegistry;

/**
 * One thing whose tick time is measured: a block entity or entity at a place, or a bucket without a place (an
 * entity type, a mod's tick-event handlers, or block entities folded together after the subject cap). Subjects with
 * an empty {@code dimension} have no position and their position fields are 0. {@link Kind#CHUNK} (chunk groups) and
 * {@link Kind#MOD} (everything from one mod; id and modId are the mod id) are made only by the ranker, never by
 * {@link TickTimings}. {@link Kind#BLOCK_ENTITY_TYPE} is all block entities of a type in a ranked list, and those of one
 * area past the subject cap in {@link TickTimings}.
 */
public record Subject(Kind kind, String id, String modId, String dimension, int x, int y, int z) {
    public enum Kind { BLOCK_ENTITY, ENTITY, ENTITY_TYPE, MOD_HANDLER, CHUNK, BLOCK_ENTITY_TYPE, MOD }

    public boolean hasPosition() {
        return !dimension.isEmpty();
    }

    /** The chunk holding this subject, packed like {@link FreezeRegistry#chunkKey(int, int)}. */
    public long chunkKey() {
        return FreezeRegistry.chunkKey(x >> 4, z >> 4);
    }
}
