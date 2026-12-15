package servermultitool.core.lag;

/** A chunk in a dimension (named ChunkRef so it never clashes with Minecraft's ChunkPos). */
public record ChunkRef(String dimension, int chunkX, int chunkZ) {}
