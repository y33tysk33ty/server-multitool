package servermultitool.mixin;

import net.minecraft.world.entity.ExperienceOrb;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Reads an XP orb's age in ticks (the game has no getter for it). Used only when an investigation ends, to tell a
 * fresh spill from an old pile. If this mixin did not apply, the cast fails and orbs count as not fresh.
 */
@Mixin(ExperienceOrb.class)
public interface ExperienceOrbAccessor {
    @Accessor("age")
    int servermultitool$getAge();
}
