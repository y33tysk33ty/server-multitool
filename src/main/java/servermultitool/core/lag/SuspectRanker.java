package servermultitool.core.lag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Turns the measured tick times of one investigation into a ranked list of suspects. */
public final class SuspectRanker {
    /** Id of the one tick-event subject used when the time could not be split by mod. */
    public static final String UNSPLIT_ID = "mod tick events (not split)";

    static final int MAX_SUSPECTS = 10;
    /** Suspects with a smaller share than this are not listed as causes. */
    static final double MIN_LISTED_SHARE = 1.0;
    /** The game itself: its things get type lines but no "mod" total. */
    private static final String VANILLA = "minecraft";
    private static final double MEDIUM_SHARE = 10.0;
    private static final double HIGH_SHARE = 25.0;
    private static final int HIGH_MIN_SECONDS = 20;

    /** Who is near a suspect, and which entity types are mobs; supplied by the Minecraft side. */
    public interface NearbyLookup {
        List<String> playersNear(Subject s);

        Optional<String> lastInteractor(Subject s);

        /** True when entities of this type are mobs (they count as MOBS in the snapshots). */
        default boolean isMobType(String typeId) {
            return false;
        }
    }

    private record Candidate(Subject subject, long nanos) {}

    /** One kind of thing (a machine or mob type) in one chunk, and the costliest one of them. */
    private static final class KindThere {
        long total;
        Candidate top;
    }

    /**
     * What was measured in one chunk. A line about it points at the costliest thing of the costliest kind there: a
     * pile of cheap hoppers can cost far more than the one busy machine that beats each of them.
     */
    private static final class Spot {
        /** Equal costs: the lowest, then the one nearest the chunk's north-west corner, so the choice is stable. */
        private static final Comparator<Candidate> COSTLIEST_FIRST = Comparator.comparingLong(Candidate::nanos).reversed()
                .thenComparingInt(c -> c.subject().y()).thenComparingInt(c -> c.subject().x())
                .thenComparingInt(c -> c.subject().z());

        long total;
        int count;
        private final Map<String, KindThere> kinds = new HashMap<>(4);

        void add(Candidate c, int things) {
            total += c.nanos();
            count += things;
            Subject s = c.subject();
            boolean entity = s.kind() == Subject.Kind.ENTITY || s.kind() == Subject.Kind.ENTITY_TYPE;
            KindThere kind = kinds.computeIfAbsent((entity ? "entity " : "block entity ") + s.id(),
                    k -> new KindThere());
            kind.total += c.nanos();
            if (kind.top == null || COSTLIEST_FIRST.compare(c, kind.top) < 0) {
                kind.top = c;
            }
        }

        Subject place() {
            return kinds.values().stream()
                    .min(Comparator.comparingLong((KindThere k) -> k.total).reversed()
                            .thenComparing(k -> k.top, COSTLIEST_FIRST))
                    .orElseThrow().top.subject();
        }
    }

    private static final class TypeAcc {
        final String modId;
        long total;
        /** Things counted into this type; a folded bucket (many things past the subject cap) counts as two. */
        int count;
        final Map<ChunkRef, Spot> perChunk = new HashMap<>();

        TypeAcc(String modId) {
            this.modId = modId;
        }
    }

    private static final class ModAcc {
        long total;
        /** The different things (types and handlers) the mod's time came from. */
        final Set<String> sources = new HashSet<>();
    }

    private SuspectRanker() {
    }

    public static Findings rank(TickTimings t, long totalTickNanos, int measuredSeconds, List<Growth> growth,
            Set<MemoryFinding> memory, NearbyLookup nearby) {
        if (totalTickNanos <= 0) {
            return new Findings(List.of(), true, memory, t.hooksMissing(), t.unconfirmedKinds(), t.notTickingKinds(), 0.0, 0);
        }
        List<Candidate> candidates = new ArrayList<>();
        Map<String, TypeAcc> types = new HashMap<>();
        Map<String, TypeAcc> blockEntityTypes = new HashMap<>();
        Map<String, ModAcc> mods = new HashMap<>();
        Map<ChunkRef, Spot> chunks = new HashMap<>();
        Map<String, Map<ChunkRef, Spot>> blockEntitiesByMod = new HashMap<>();
        List<Subject> handlers = new ArrayList<>();
        Map<Subject, Long> totals = t.totals();
        long measured = 0;
        long handlerNanos = 0;

        for (Map.Entry<Subject, Long> e : totals.entrySet()) {
            Subject s = e.getKey();
            long nanos = e.getValue();
            if (nanos <= 0) {
                continue;
            }
            Candidate c = new Candidate(s, nanos);
            switch (s.kind()) {
                case BLOCK_ENTITY, BLOCK_ENTITY_TYPE -> {
                    // a BLOCK_ENTITY_TYPE here is many machines folded together past the cap: never a suspect by itself
                    boolean single = s.kind() == Subject.Kind.BLOCK_ENTITY;
                    int things = single ? 1 : 2;
                    measured += nanos;
                    if (single) {
                        candidates.add(c);
                    }
                    addToMod(mods, s.modId(), "block entity " + s.id(), nanos);
                    TypeAcc typeAcc = blockEntityTypes.computeIfAbsent(s.id(), k -> new TypeAcc(s.modId()));
                    typeAcc.total += nanos;
                    typeAcc.count += things;
                    if (s.hasPosition()) {
                        addToSpot(typeAcc.perChunk, c, things);
                        addToSpot(chunks, c, things);
                        addToSpot(blockEntitiesByMod.computeIfAbsent(s.modId(), k -> new HashMap<>()), c, things);
                    }
                }
                case ENTITY, ENTITY_TYPE -> {
                    measured += nanos;
                    addToMod(mods, s.modId(), "entity " + s.id(), nanos);
                    TypeAcc acc = types.computeIfAbsent(s.id(), k -> new TypeAcc(s.modId()));
                    acc.total += nanos;
                    acc.count++;
                    if (s.hasPosition()) {
                        int things = s.kind() == Subject.Kind.ENTITY ? 1 : 2;
                        addToSpot(acc.perChunk, c, things);
                        addToSpot(chunks, c, things);
                    }
                }
                case MOD_HANDLER -> {
                    addToMod(mods, s.modId(), "tick handler " + s.id(), nanos);
                    handlerNanos += nanos;
                    candidates.add(c);
                    handlers.add(s);
                }
                default -> {
                }
            }
        }

        long residual = t.tickEventNanos() - handlerNanos;
        if (residual > 0 && residual * 100 > t.tickEventNanos()) {
            candidates.add(new Candidate(new Subject(Subject.Kind.MOD_HANDLER, UNSPLIT_ID, "", "", 0, 0, 0),
                    residual));
            handlerNanos += residual;
        }
        measured += handlerNanos;

        List<Candidate> all = new ArrayList<>();
        for (Candidate c : candidates) {
            if (c.subject().kind() == Subject.Kind.MOD_HANDLER) {
                all.add(new Candidate(locateHandler(c.subject(), blockEntitiesByMod), c.nanos()));
            } else {
                all.add(c);
            }
        }
        for (Map.Entry<String, TypeAcc> e : types.entrySet()) {
            TypeAcc acc = e.getValue();
            all.add(new Candidate(spotSubject(Subject.Kind.ENTITY_TYPE, e.getKey(), acc.modId, busiest(acc)),
                    acc.total));
        }
        // one line per block-entity type (sum of all of them), placed at the costliest one in the chunk where it costs most
        for (Map.Entry<String, TypeAcc> e : blockEntityTypes.entrySet()) {
            TypeAcc acc = e.getValue();
            if (acc.count > 1) {
                all.add(new Candidate(spotSubject(Subject.Kind.BLOCK_ENTITY_TYPE, e.getKey(), acc.modId,
                        busiest(acc)), acc.total));
            }
        }
        // one line per mod whose time came from more than one kind of thing (else it repeats that thing's line)
        for (Map.Entry<String, ModAcc> e : mods.entrySet()) {
            if (e.getValue().sources.size() > 1) {
                all.add(new Candidate(new Subject(Subject.Kind.MOD, e.getKey(), e.getKey(), "", 0, 0, 0),
                        e.getValue().total));
            }
        }
        for (Spot spot : chunks.values()) {
            if (spot.count > 1) {
                all.add(new Candidate(spotSubject(Subject.Kind.CHUNK, "chunk", "", spot), spot.total));
            }
        }

        all.sort(Comparator.comparingLong(Candidate::nanos).reversed()
                .thenComparingInt((Candidate c) -> c.subject().kind().ordinal())
                .thenComparing(c -> c.subject().id())
                .thenComparing(c -> c.subject().dimension())
                .thenComparingInt(c -> c.subject().x())
                .thenComparingInt(c -> c.subject().z()));

        List<Suspect> suspects = new ArrayList<>();
        for (Candidate c : all) {
            if (suspects.size() >= MAX_SUSPECTS || c.nanos() * 100.0 / totalTickNanos < MIN_LISTED_SHARE) {
                break; // sorted biggest first: everything after is smaller
            }
            suspects.add(toSuspect(c, totalTickNanos, measuredSeconds, growth, nearby));
        }
        boolean spreadOut = suspects.stream().noneMatch(s -> s.sharePercent() >= MEDIUM_SHARE);
        double measuredShare = Math.min(100.0, measured * 100.0 / totalTickNanos);
        return new Findings(suspects, spreadOut, memory, t.hooksMissing(), t.unconfirmedKinds(), t.notTickingKinds(),
                measuredShare, all.size() - suspects.size(), t.overflowed());
    }

    private static Suspect toSuspect(Candidate c, long totalTickNanos, int measuredSeconds, List<Growth> growth,
            NearbyLookup nearby) {
        Subject s = c.subject();
        // tick-event time can overlap other measured time or include work outside the base: never show over 100 %
        double share = Math.min(100.0, c.nanos() * 100.0 / totalTickNanos);
        List<Growth> related = growth.stream().filter(g -> linked(g, s, nearby)).toList();
        Confidence confidence;
        if (share >= HIGH_SHARE && measuredSeconds >= HIGH_MIN_SECONDS) {
            confidence = Confidence.HIGH;
        } else if (share >= MEDIUM_SHARE || !related.isEmpty()) {
            confidence = Confidence.MEDIUM;
        } else {
            confidence = Confidence.LOW;
        }
        List<String> players = List.of();
        Optional<String> last = Optional.empty();
        if (s.hasPosition()) {
            players = nearby.playersNear(s);
            last = nearby.lastInteractor(s);
        }
        return new Suspect(s, share, confidence, related, players, last, List.of());
    }

    /**
     * True when the growth is about the same thing as the suspect: chunk growth only for the same chunk and the same
     * kind of thing (a chunk suspect takes all of its chunk's growth), type growth for that type, a mod's block
     * entities for that mod's machines, handlers and total.
     */
    private static boolean linked(Growth g, Subject s, NearbyLookup nearby) {
        if (g.where().isPresent()) {
            ChunkRef w = g.where().get();
            boolean sameChunk = s.hasPosition() && w.dimension().equals(s.dimension()) && w.chunkX() == (s.x() >> 4)
                    && w.chunkZ() == (s.z() >> 4);
            if (!sameChunk) {
                return false;
            }
            if (s.kind() == Subject.Kind.CHUNK) {
                return true;
            }
            Optional<Category> c = g.category();
            if (c.isEmpty()) {
                return false;
            }
            return switch (s.kind()) {
                case BLOCK_ENTITY, BLOCK_ENTITY_TYPE, MOD_HANDLER -> c.get() == Category.BLOCK_ENTITIES;
                case ENTITY, ENTITY_TYPE -> c.get() == Category.ofEntity(s.id(), nearby.isMobType(s.id()));
                default -> false;
            };
        }
        if (s.kind() == Subject.Kind.CHUNK) {
            return false;
        }
        if (s.kind() != Subject.Kind.MOD && g.what().equals(s.id())) {
            return true;
        }
        boolean byMod = s.kind() == Subject.Kind.BLOCK_ENTITY || s.kind() == Subject.Kind.BLOCK_ENTITY_TYPE
                || s.kind() == Subject.Kind.MOD_HANDLER || s.kind() == Subject.Kind.MOD;
        return byMod && !s.modId().isEmpty() && g.what().equals(Growth.BLOCK_ENTITIES_PREFIX + s.modId());
    }

    private static Spot busiest(TypeAcc acc) {
        return acc.perChunk.values().stream().max(Comparator.comparingLong(spot -> spot.total)).orElse(null);
    }

    private static void addToMod(Map<String, ModAcc> mods, String modId, String source, long nanos) {
        if (modId.isEmpty() || VANILLA.equals(modId) || "unknown".equals(modId)) {
            return;
        }
        ModAcc acc = mods.computeIfAbsent(modId, k -> new ModAcc());
        acc.total += nanos;
        acc.sources.add(source);
    }

    private static Subject locateHandler(Subject handler, Map<String, Map<ChunkRef, Spot>> beByMod) {
        Map<ChunkRef, Spot> counts = beByMod.get(handler.id());
        if (counts == null) {
            counts = beByMod.get(handler.modId());
        }
        if (counts == null || counts.isEmpty()) {
            return handler;
        }
        Spot most = counts.values().stream().max(Comparator.comparingInt(spot -> spot.count)).orElseThrow();
        return spotSubject(Subject.Kind.MOD_HANDLER, handler.id(), handler.modId(), most);
    }

    /** A line about a whole chunk's worth of things, placed at {@link Spot#place()}; no place when there is none. */
    private static Subject spotSubject(Subject.Kind kind, String id, String modId, Spot where) {
        if (where == null) {
            return new Subject(kind, id, modId, "", 0, 0, 0);
        }
        Subject at = where.place();
        return new Subject(kind, id, modId, at.dimension(), at.x(), at.y(), at.z());
    }

    private static ChunkRef chunkOf(Subject s) {
        return new ChunkRef(s.dimension(), s.x() >> 4, s.z() >> 4);
    }

    private static void addToSpot(Map<ChunkRef, Spot> spots, Candidate c, int things) {
        spots.computeIfAbsent(chunkOf(c.subject()), k -> new Spot()).add(c, things);
    }
}
