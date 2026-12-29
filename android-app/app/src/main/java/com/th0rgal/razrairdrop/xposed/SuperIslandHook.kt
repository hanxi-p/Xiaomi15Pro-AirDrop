package com.th0rgal.razrairdrop.xposed

import dalvik.system.BaseDexClassLoader
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Minimal LSPosed hook scoped strictly to `com.android.systemui`.
 * Whitelists ONLY `com.th0rgal.razrairdrop` for HyperOS 4 native Super Island
 * custom expanded views (`miui.focus.rv` / `miui.focus.rv.island.expand`).
 */
class SuperIslandHook : IXposedHookLoadPackage {

    companion object {
        private const val TARGET_PKG = "com.th0rgal.razrairdrop"
        private const val SYSTEMUI_PKG = "com.android.systemui"
        private const val TAG = "[AirDropSuperIsland]"
        private val pluginHooked = AtomicBoolean(false)
        @Volatile private var airDropTheme: String = "dark"
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != SYSTEMUI_PKG) return
        XposedBridge.log("$TAG Loaded in $SYSTEMUI_PKG (${lpparam.processName})")

        hookSystemUiSettings(lpparam.classLoader)
        tryHookPluginSettings(lpparam.classLoader)

        runCatching {
            XposedBridge.hookAllConstructors(
                BaseDexClassLoader::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (pluginHooked.get()) return
                        val cl = param.thisObject as? ClassLoader ?: return
                        tryHookPluginSettings(cl)
                    }
                },
            )
        }.onFailure {
            XposedBridge.log("$TAG Failed to hook BaseDexClassLoader: ${it.message}")
        }
    }

    private fun hookSystemUiSettings(classLoader: ClassLoader) {
        runCatching {
            val cls = XposedHelpers.findClassIfExists(
                "com.miui.systemui.notification.NotificationSettingsManager",
                classLoader,
            ) ?: run {
                XposedBridge.log("$TAG com.miui.systemui.notification.NotificationSettingsManager not found")
                return
            }

            val allowStateHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val args = param.args ?: return
                    if (args.size >= 2 && args[1] == TARGET_PKG) {
                        param.result = 1
                    }
                }
            }
            XposedBridge.hookAllMethods(cls, "canShowFocusState", allowStateHook)
            XposedBridge.hookAllMethods(cls, "canShowFocusStateApp", allowStateHook)
            XposedBridge.log("$TAG Hooked MiuiSystemUI NotificationSettingsManager")
        }.onFailure {
            XposedBridge.log("$TAG Error hooking MiuiSystemUI NotificationSettingsManager: ${it.message}")
        }
    }

    private fun tryHookPluginSettings(classLoader: ClassLoader) {
        if (pluginHooked.get()) return
        runCatching {
            val cls = XposedHelpers.findClassIfExists(
                "miui.systemui.notification.NotificationSettingsManager",
                classLoader,
            ) ?: return

            if (!pluginHooked.compareAndSet(false, true)) return

            val allowTrueHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val args = param.args ?: return
                    if (args.isNotEmpty() && args[0] == TARGET_PKG) {
                        param.result = true
                    }
                }
            }
            XposedBridge.hookAllMethods(cls, "canPassXMSPermission", allowTrueHook)
            XposedBridge.hookAllMethods(cls, "canCustomFocus", allowTrueHook)
            XposedBridge.log("$TAG Hooked MIUISystemUIPlugin NotificationSettingsManager (canPassXMSPermission & canCustomFocus)")

            val promotedCls = XposedHelpers.findClassIfExists(
                "miui.systemui.util.liveupdate.PromotedNotificationParamUtils",
                classLoader,
            )
            if (promotedCls != null) {
                XposedBridge.hookAllMethods(
                    promotedCls,
                    "updatePromotedNotificationBundle",
                    object : XC_MethodHook() {
                        @Suppress("DEPRECATION")
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val args = param.args ?: return
                            if (args.size < 3) return
                            val bundle = args[1] as? android.os.Bundle ?: return
                            val sbn = args[2] as? android.service.notification.StatusBarNotification ?: return
                            if (sbn.packageName != TARGET_PKG) return
                            val customRv = bundle.getParcelable<android.widget.RemoteViews>("airdrop.custom.rv")
                                ?: sbn.notification?.extras?.getParcelable<android.widget.RemoteViews>("airdrop.custom.rv")
                                ?: return
                            val lightRv = bundle.getParcelable<android.widget.RemoteViews>("airdrop.custom.rv.light")
                                ?: sbn.notification?.extras?.getParcelable<android.widget.RemoteViews>("airdrop.custom.rv.light")
                            val darkRv = bundle.getParcelable<android.widget.RemoteViews>("airdrop.custom.rv.dark")
                                ?: sbn.notification?.extras?.getParcelable<android.widget.RemoteViews>("airdrop.custom.rv.dark")
                            bundle.putParcelable("miui.focus.rv", lightRv ?: customRv)
                            bundle.putParcelable("miui.focus.rvNight", darkRv ?: customRv)
                            bundle.putParcelable("miui.focus.rv.island.expand", customRv)
                            val noFloat = bundle.getBoolean("airdrop.no_float", false) ||
                                (sbn.notification?.extras?.getBoolean("airdrop.no_float", false) == true)
                            val theme = bundle.getString("airdrop.island_theme")
                                ?: sbn.notification?.extras?.getString("airdrop.island_theme")
                                ?: "dark"
                            airDropTheme = theme
                            val bgHex = if (theme == "light") "#FFFFFFFF" else "#FF000000"
                            patchFocusParams(bundle, "miui.focus.param.custom", noFloat, bgHex)
                            patchFocusParams(bundle, "miui.focus.param", noFloat, bgHex)
                        }
                    },
                )
                XposedBridge.log("$TAG Hooked PromotedNotificationParamUtils.updatePromotedNotificationBundle")
            }

            val expandedCls = XposedHelpers.findClassIfExists(
                "miui.systemui.dynamicisland.view.DynamicIslandExpandedView",
                classLoader,
            )
            if (expandedCls != null) {
                XposedBridge.hookAllMethods(
                    expandedCls,
                    "setContentView\$miui_dynamicisland_release",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val expandedView = param.thisObject as? android.view.ViewGroup ?: return
                            val contentView = param.args?.firstOrNull() as? android.view.View ?: return
                            val (matched, desc) = findTaggedView(contentView, 0) ?: return
                            val theme = if (desc == "airdrop_island_light") "light" else "dark"
                            airDropTheme = theme
                            val targetColor = if (theme == "light") 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
                            // Strip intermediate opaque wrapper backgrounds so the single native
                            // container/background layer shines through with zero double rim.
                            var p = matched.parent
                            while (p is android.view.View && p !== expandedView) {
                                p.background = null
                                p = p.parent
                            }
                            if (contentView is android.view.ViewGroup) {
                                for (i in 0 until contentView.childCount) {
                                    val child = contentView.getChildAt(i) ?: continue
                                    if (child !== matched && child.javaClass.name.contains("Background", ignoreCase = true)) {
                                        child.background = null
                                        child.alpha = 0f
                                    }
                                }
                            }
                            expandedView.background = null

                            // Walk up to the enclosing DynamicIslandBaseContentView / DynamicIslandContentView
                            // and repaint its native container/background immediately for in-place theme switches.
                            var ancestor = expandedView.parent
                            var depth = 0
                            while (ancestor != null && depth < 12) {
                                val clsName = ancestor.javaClass.name
                                if (clsName.endsWith("DynamicIslandBaseContentView") ||
                                    clsName.endsWith("DynamicIslandContentView")
                                ) {
                                    runCatching {
                                        val container = XposedHelpers.callMethod(ancestor, "getContainer") as? android.view.View
                                        if (container != null) {
                                            applySolidBackground(container, targetColor, classLoader)
                                        }
                                        val state = XposedHelpers.callMethod(ancestor, "getState")
                                        val isExpanded = state?.javaClass?.simpleName == "Expanded"
                                        styleBackgroundView(ancestor, isExpanded, theme)
                                    }
                                    break
                                }
                                ancestor = (ancestor as? android.view.View)?.parent
                                depth++
                            }
                        }
                    },
                )
                XposedBridge.log("$TAG Hooked DynamicIslandExpandedView.setContentView\$miui_dynamicisland_release")
            }

            val baseContentCls = XposedHelpers.findClassIfExists(
                "miui.systemui.dynamicisland.window.content.DynamicIslandBaseContentView",
                classLoader,
            )
            if (baseContentCls != null) {
                XposedBridge.hookAllMethods(
                    baseContentCls,
                    "updateBackgroundBg",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val target = param.thisObject ?: return
                            if (!isAirDropIsland(target)) return
                            val targetView = param.args?.firstOrNull() as? android.view.View ?: return
                            val theme = resolveAirDropTheme(target)
                            val targetColor = if (theme == "light") 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
                            applySolidBackground(targetView, targetColor, classLoader)
                        }
                    },
                )
                XposedBridge.log("$TAG Hooked DynamicIslandBaseContentView.updateBackgroundBg")

                XposedBridge.hookAllMethods(
                    baseContentCls,
                    "updateDarkLightMode",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val target = param.thisObject ?: return
                            if (!isAirDropIsland(target)) return
                            val isExpanded = param.args?.firstOrNull()?.javaClass?.simpleName == "Expanded"
                            val theme = resolveAirDropTheme(target)
                            styleBackgroundView(target, isExpanded, theme)
                            if (isExpanded) {
                                runCatching {
                                    val container = XposedHelpers.callMethod(target, "getContainer") as? android.view.View
                                        ?: return@runCatching
                                    val targetColor = if (theme == "light") 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
                                    applySolidBackground(container, targetColor, classLoader)
                                }
                            }
                        }
                    },
                )
                XposedBridge.log("$TAG Hooked DynamicIslandBaseContentView.updateDarkLightMode")
            }

            val propertyUpdaterCls = XposedHelpers.findClassIfExists(
                "miui.systemui.dynamicisland.anim.ui.animator.IslandPropertyUpdater",
                classLoader,
            )
            if (propertyUpdaterCls != null) {
                XposedBridge.hookAllMethods(
                    propertyUpdaterCls,
                    "updateContainer",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val updater = param.thisObject ?: return
                            val baseView = runCatching { XposedHelpers.getObjectField(updater, "view") }.getOrNull() ?: return
                            if (!isAirDropIsland(baseView)) return
                            val isExpanded = runCatching {
                                XposedHelpers.callMethod(baseView, "getState")?.javaClass?.simpleName == "Expanded"
                            }.getOrDefault(false)
                            val theme = resolveAirDropTheme(baseView)
                            val targetColor = if (theme == "light") 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
                            styleBackgroundView(baseView, isExpanded, theme)
                            if (isExpanded) {
                                runCatching {
                                    val container = XposedHelpers.callMethod(baseView, "getContainer") as? android.view.View
                                        ?: return@runCatching
                                    applySolidBackground(container, targetColor, classLoader)
                                }
                            }
                        }
                    },
                )
                XposedBridge.log("$TAG Hooked IslandPropertyUpdater.updateContainer")
            }
        }.onFailure {
            XposedBridge.log("$TAG Error hooking MIUISystemUIPlugin NotificationSettingsManager: ${it.message}")
        }
    }

    private fun resolveAirDropTheme(contentView: Any): String {
        val fromDataExtras = runCatching {
            val data = XposedHelpers.getObjectField(contentView, "currentIslandData") ?: return@runCatching null
            val extras = XposedHelpers.callMethod(data, "getExtras") as? android.os.Bundle ?: return@runCatching null
            extras.getString("airdrop.island_theme")
                ?: run {
                    @Suppress("DEPRECATION")
                    val sbn = extras.getParcelable<android.service.notification.StatusBarNotification>("miui.sbn")
                    sbn?.notification?.extras?.getString("airdrop.island_theme")
                }
        }.getOrNull()
        if (fromDataExtras == "light" || fromDataExtras == "dark") {
            airDropTheme = fromDataExtras
            return fromDataExtras
        }
        val fromTag = runCatching {
            val exp = XposedHelpers.callMethod(contentView, "getExpandedView") as? android.view.View ?: return@runCatching null
            when (findTaggedView(exp, 0)?.second) {
                "airdrop_island_light" -> "light"
                "airdrop_island_dark" -> "dark"
                else -> null
            }
        }.getOrNull()
        if (fromTag != null) {
            airDropTheme = fromTag
            return fromTag
        }
        return airDropTheme
    }

    private fun clearMiBlur(view: android.view.View, classLoader: ClassLoader) {
        runCatching {
            XposedHelpers.findClassIfExists("miui.systemui.util.MiBackgroundStyle", classLoader)?.let {
                XposedHelpers.callStaticMethod(it, "clearBionicsMaterial", view)
            }
        }
        runCatching {
            XposedHelpers.findClassIfExists("miui.systemui.util.MiBlurCompat", classLoader)?.let {
                XposedHelpers.callStaticMethod(it, "clearMiBackgroundBlendColorCompat", view)
                XposedHelpers.callStaticMethod(it, "setMiViewBlurModeCompat", view, 0)
            }
        }
    }

    private fun applySolidBackground(view: android.view.View, colorInt: Int, classLoader: ClassLoader) {
        clearMiBlur(view, classLoader)
        val existing = view.background
        if (existing is android.graphics.drawable.GradientDrawable) {
            val mutated = existing.mutate() as? android.graphics.drawable.GradientDrawable ?: return
            mutated.setColor(colorInt)
            mutated.setStroke(0, 0)
        } else {
            val gd = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                setColor(colorInt)
                setStroke(0, 0)
                cornerRadius = view.resources.displayMetrics.density * 28f
            }
            view.background = gd
        }
        view.invalidate()
    }

    private fun styleBackgroundView(baseContentView: Any, isExpanded: Boolean, theme: String) {
        runCatching {
            val bgView = XposedHelpers.getObjectField(baseContentView, "backgroundView") as? android.view.View ?: return
            val drawable = XposedHelpers.callMethod(bgView, "getDrawable")
                as? android.graphics.drawable.GradientDrawable ?: return
            val mutated = drawable.mutate() as? android.graphics.drawable.GradientDrawable ?: return
            mutated.setStroke(0, 0)
            mutated.setColor(if (isExpanded && theme == "light") 0xFFFFFFFF.toInt() else 0xFF000000.toInt())
            bgView.invalidate()
        }
    }

    private fun isAirDropIsland(contentView: Any): Boolean {
        val byPkg = runCatching {
            (XposedHelpers.callMethod(contentView, "getPkgName") as? String) == TARGET_PKG
        }.getOrDefault(false)
        if (byPkg) return true
        val byKey = runCatching {
            (XposedHelpers.callMethod(contentView, "getIslandKey") as? String)?.contains(TARGET_PKG) == true
        }.getOrDefault(false)
        if (byKey) return true
        val byData = runCatching {
            XposedHelpers.getObjectField(contentView, "currentIslandData")?.toString()?.contains(TARGET_PKG) == true
        }.getOrDefault(false)
        if (byData) return true
        return runCatching {
            val exp = XposedHelpers.callMethod(contentView, "getExpandedView") as? android.view.View
            exp != null && findTaggedView(exp, 0) != null
        }.getOrDefault(false)
    }

    private fun findTaggedView(view: android.view.View, depth: Int): Pair<android.view.View, String>? {
        if (depth > 6) return null
        val desc = view.contentDescription?.toString()
        if (desc == "airdrop_island_dark" || desc == "airdrop_island_light") {
            return view to desc
        }
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val child = view.getChildAt(i) ?: continue
                findTaggedView(child, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun patchFocusParams(bundle: android.os.Bundle, key: String, noFloat: Boolean, bgHex: String) {
        val raw = bundle.getString(key) ?: return
        runCatching {
            val root = org.json.JSONObject(raw)
            val bgInfo = org.json.JSONObject()
                .put("type", 1)
                .put("colorBg", bgHex)
                .put("colorBgDark", bgHex)
            root.put("bgInfo", bgInfo)
            if (noFloat) {
                root.put("enableFloat", false)
                root.put("islandFirstFloat", false)
            }
            root.optJSONObject("param_v2")?.let { v2 ->
                v2.put("bgInfo", bgInfo)
                if (noFloat) {
                    v2.put("enableFloat", false)
                    v2.put("islandFirstFloat", false)
                }
            }
            bundle.putString(key, root.toString())
        }
    }
}
