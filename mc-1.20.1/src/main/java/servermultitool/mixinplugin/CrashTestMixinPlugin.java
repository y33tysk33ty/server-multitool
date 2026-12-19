package servermultitool.mixinplugin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Gate for {@code servermultitool.crashtest.mixins.json}: its test-only mixins are applied only when the JVM runs with
 * {@code -Dservermultitool.crashtest=true}. Without it they are never applied, so normal servers carry no trace of
 * them on the tick path. Lives outside the mixin packages and uses no game classes (it loads very early).
 */
public final class CrashTestMixinPlugin implements IMixinConfigPlugin {
    private static final String PROPERTY = "servermultitool.crashtest";

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        try {
            return Boolean.getBoolean(PROPERTY);
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
