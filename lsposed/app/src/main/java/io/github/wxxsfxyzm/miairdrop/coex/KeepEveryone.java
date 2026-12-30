package io.github.wxxsfxyzm.miairdrop.coex;

import android.app.Application;
import android.content.Context;
import android.provider.Settings;
import android.util.Log;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * Optionally suppresses Xiaomi Share's 10-minute "Everyone" auto-close timer.
 *
 * Controlled by {@code Settings.Global} key {@value #SETTING} (1 = keep on,
 * 0 = stock 10-minute timeout). Manual toggling in Settings or Control Center
 * is untouched because it writes {@code mishare_switch_status} directly rather
 * than going through AutoClose.
 */
final class KeepEveryone {
    static final String SETTING = "miairdrop_keep_everyone";

    void install(XposedModule module, String apkPath, ClassLoader loader) throws Exception {
        Method[] methods = AutoCloseResolver.resolve(apkPath, loader);
        String[] labels = {"stopAdvertAllDelay", "stopAdvertAll"};
        String[] ids = {"keep_everyone_delay", "keep_everyone_stop"};
        for (int i = 0; i < methods.length; i++) {
            final String label = labels[i];
            module.hook(methods[i])
                    .setId(ids[i])
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(chain -> {
                        if (enabled(currentApplication())) {
                            Log.i(CoexModule.TAG, "10-minute auto-close suppressed (" + label + ")");
                            return null;
                        }
                        return chain.proceed();
                    });
        }
        Log.i(CoexModule.TAG, "installed auto-close hooks=" + methods[0] + ", " + methods[1]);
    }

    static boolean enabled(Context context) {
        if (context == null) return false;
        try {
            return Settings.Global.getInt(context.getContentResolver(), SETTING, 0) == 1;
        } catch (Throwable error) {
            return false;
        }
    }

    static Application currentApplication() {
        try {
            return (Application) Class.forName("android.app.ActivityThread")
                    .getMethod("currentApplication").invoke(null);
        } catch (ReflectiveOperationException error) {
            return null;
        }
    }
}
