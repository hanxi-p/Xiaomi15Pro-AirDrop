package io.github.wxxsfxyzm.miairdrop.coex;

import java.lang.reflect.Method;

import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindClass;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.ClassMatcher;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.ClassData;

/**
 * Resolves Xiaomi Share's "Everyone for 10 Minutes" AutoClose class and its
 * two timer/stop methods (5.5.2: {@code Ls1/b;->i()V} and {@code Ls1/b;->j()V})
 * by their unique log strings, never by obfuscated names.
 */
final class AutoCloseResolver {
    private static final String AUTO_CLOSE = "AutoClose";
    private static final String DELAY_STOP = "stopAdvertAllDelay";
    private static final String STOP = "stopAdvertAll";

    /** {@code [0]} schedule-delay method, {@code [1]} execute-stop method. */
    static Method[] resolve(String apkPath, ClassLoader loader) throws Exception {
        try (DexKitBridge bridge = StaInfoResolver.open(apkPath)) {
            ClassData autoClose = StaInfoResolver.unique(bridge.findClass(FindClass.create().matcher(
                    ClassMatcher.create().usingStrings(AUTO_CLOSE))), "auto close class");
            String className = autoClose.getName();
            Method[] result = new Method[2];
            String[] strings = {DELAY_STOP, STOP};
            for (int i = 0; i < 2; i++) {
                Method method = StaInfoResolver.unique(bridge.findMethod(FindMethod.create().matcher(
                        MethodMatcher.create()
                                .declaredClass(className)
                                .usingStrings(strings[i])
                                .returnType("void")
                                .paramCount(0))), strings[i]).getMethodInstance(loader);
                if (method.getParameterCount() != 0 || method.getReturnType() != void.class)
                    throw new IllegalStateException("unexpected auto close method " + method);
                method.setAccessible(true);
                result[i] = method;
            }
            return result;
        }
    }

    private AutoCloseResolver() {}
}
