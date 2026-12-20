package dev.denny.ios27systemanim

import android.animation.Animator
import android.animation.AnimatorSet
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.app.Activity
import android.view.View
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.Interpolator
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Modifier
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

class SystemAnimHook : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[iOS27SysAnim]"
        private const val MODULE_PKG = "dev.denny.ios27systemanim"
        private const val PREFS_NAME = "ios27_sys_anim"
    }

    private val inTransition = ThreadLocal<Boolean>().apply { set(false) }
    private val hookedSignatures = HashSet<String>()
    private val dumpedClasses = HashSet<String>()

    @Volatile private var cachedEnabled = true
    @Volatile private var cachedDurationMs = 430L
    @Volatile private var cachedBounce = 45

    private val int3Props = setOf(
        "ro.tr_perf.launch_start_exit.model",
        "ro.tr_perf.recent_animation.model",
        "ro.tr_perf.unlock_mode.model",
        "ro.tr_animation.platform_level",
        "ro.tr_perf.perf_feature.level",
        "tr_launcher.gaussianblur.support"
    )
    private val boolTrueProps = setOf(
        "ro.transsion_icon_consistent_support",
        "ro.transsion_remote_anim_support",
        "ro.surface_flinger.supports_background_blur",
        "ro.tr_perf.perio.feature.support",
        "persist.tr_perf.opt_animation_distance.feature.support"
    )

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName ?: return
        val isSystemUi = pkg == "com.android.systemui"
        val isLauncher = pkg == "com.transsion.launcher3" || pkg.contains("launcher", ignoreCase = true)
        if (!isSystemUi && !isLauncher) return

        val prefs = XSharedPreferences(MODULE_PKG, PREFS_NAME)
        prefs.makeWorldReadable()
        reloadPrefs(prefs)
        XposedBridge.log("$TAG v5 Aktif di $pkg (enabled=$cachedEnabled)")

        hookTranssionSystemProps(lpparam.classLoader)
        hookAnimatorsAndSprings(lpparam.classLoader)

        if (isSystemUi) {
            hookSystemUiTransitions(lpparam.classLoader, prefs)
        }
        if (isLauncher) {
            hookLauncherTranssion(lpparam.classLoader, prefs)
        }
    }

    private fun reloadPrefs(prefs: XSharedPreferences) {
        try {
            prefs.reload()
            cachedEnabled = prefs.getBoolean("enabled", true)
            cachedDurationMs = prefs.getInt("duration_ms", 430).toLong().coerceIn(180L, 900L)
            cachedBounce = prefs.getInt("bounce", 45).coerceIn(0, 100)
        } catch (_: Throwable) {}
    }

    private fun springInterpolator(): Interpolator {
        val b = cachedBounce
        val damping = 0.95f - (b / 100f) * 0.34f
        val stiffness = 92f + (b / 100f) * 50f
        return IosSpringInterpolator(damping, stiffness)
    }

    private fun hookTranssionSystemProps(cl: ClassLoader) {
        val sp = XposedHelpers.findClassIfExists("android.os.SystemProperties", cl) ?: return
        try {
            XposedBridge.hookAllMethods(sp, "getInt", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!cachedEnabled || param.args.isEmpty()) return
                    val k = param.args[0] as? String ?: return
                    if (k in int3Props) param.result = 3
                    else if (k in boolTrueProps) param.result = 1
                }
            })
            XposedBridge.hookAllMethods(sp, "getBoolean", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!cachedEnabled || param.args.isEmpty()) return
                    val k = param.args[0] as? String ?: return
                    if (k in boolTrueProps) param.result = true
                }
            })
            XposedBridge.hookAllMethods(sp, "get", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!cachedEnabled || param.args.isEmpty()) return
                    val k = param.args[0] as? String ?: return
                    if (k in int3Props) param.result = "3"
                    else if (k in boolTrueProps) param.result = "1"
                }
            })
            XposedBridge.log("$TAG Hooked SystemProperties untuk properti Transsion!")
        } catch (_: Throwable) {}
    }

    private fun applySpringToAnimator(anim: Animator, interp: Interpolator, durMs: Long) {
        try {
            if (anim is ValueAnimator) {
                anim.interpolator = interp
                if (anim.duration in 60L..1400L) anim.duration = durMs
            } else if (anim is AnimatorSet) {
                for (child in anim.childAnimations) applySpringToAnimator(child, interp, durMs)
            }
        } catch (_: Throwable) {}
    }

    private fun hookAnimatorsAndSprings(cl: ClassLoader) {
        try {
            val vaSetInterp = ValueAnimator::class.java.getDeclaredMethod("setInterpolator", TimeInterpolator::class.java)
            XposedBridge.hookMethod(vaSetInterp, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (inTransition.get() == true && cachedEnabled) param.args[0] = springInterpolator()
                }
            })

            val vaSetDur = ValueAnimator::class.java.getDeclaredMethod("setDuration", Long::class.javaPrimitiveType)
            XposedBridge.hookMethod(vaSetDur, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (inTransition.get() == true && cachedEnabled) {
                        val orig = param.args[0] as? Long ?: return
                        if (orig in 60L..1400L) param.args[0] = cachedDurationMs
                    }
                }
            })

            val asSetInterp = AnimatorSet::class.java.getDeclaredMethod("setInterpolator", TimeInterpolator::class.java)
            XposedBridge.hookMethod(asSetInterp, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (inTransition.get() == true && cachedEnabled) param.args[0] = springInterpolator()
                }
            })

            val animSetInterp = Animation::class.java.getDeclaredMethod("setInterpolator", Interpolator::class.java)
            XposedBridge.hookMethod(animSetInterp, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (inTransition.get() == true && cachedEnabled) param.args[0] = springInterpolator()
                }
            })
        } catch (_: Throwable) {}
    }

    private fun hookSystemUiTransitions(cl: ClassLoader, prefs: XSharedPreferences) {
        val wrapFlag = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                reloadPrefs(prefs)
                if (cachedEnabled) inTransition.set(true)
            }
            override fun afterHookedMethod(param: MethodHookParam) {
                val res = param.result
                if (res is Animator && cachedEnabled) applySpringToAnimator(res, springInterpolator(), cachedDurationMs)
                inTransition.set(false)
            }
        }

        val cornerHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!cachedEnabled || param.args.size < 3) return
                val info = param.args[1] ?: return
                val startT = param.args[2] ?: return
                try {
                    val changes = XposedHelpers.callMethod(info, "getChanges") as? List<*> ?: return
                    for (chg in changes) {
                        val leash = XposedHelpers.callMethod(chg, "getLeash") ?: continue
                        XposedHelpers.callMethod(startT, "setCornerRadius", leash, 88f)
                    }
                } catch (_: Throwable) {}
            }
        }

        for (clsName in listOf(
            "com.android.wm.shell.transition.DefaultTransitionHandler",
            "com.android.wm.shell.transition.RemoteTransitionHandler",
            "com.android.wm.shell.recents.RecentsTransitionHandler"
        )) {
            try {
                val c = XposedHelpers.findClassIfExists(clsName, cl) ?: continue
                XposedBridge.log("$TAG Hooked $clsName")
                for (m in listOf("startAnimation", "loadAnimation", "buildSurfaceAnimation", "mergeAnimation")) {
                    try { XposedBridge.hookAllMethods(c, m, wrapFlag) } catch (_: Throwable) {}
                }
                if (!clsName.contains("Recents")) {
                    try { XposedBridge.hookAllMethods(c, "startAnimation", cornerHook) } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {}
        }
    }

    private fun hookLauncherTranssion(cl: ClassLoader, prefs: XSharedPreferences) {
        val wrapFlag = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!cachedEnabled) return
                inTransition.set(true)
                for (arg in param.args) {
                    if (arg is Animator) applySpringToAnimator(arg, springInterpolator(), cachedDurationMs)
                }
            }
            override fun afterHookedMethod(param: MethodHookParam) {
                val res = param.result
                if (res is Animator && cachedEnabled) applySpringToAnimator(res, springInterpolator(), cachedDurationMs)
                inTransition.set(false)
            }
        }

        // 1. Buka kunci fitur di TranssionFeatures & FeatureFlags
        for (fClsName in listOf(
            "com.transsion.launcher3.TranssionFeatures",
            "com.android.launcher3.config.FeatureFlags",
            "com.android.launcher3.FeatureFlags"
        )) {
            unlockFeatureFlags(cl, fClsName)
        }

        // 2. Hook class animasi asli Transsion (TrQuickstepTransitionManager, TrRectFSpringAnim, ParallelStrategy!)
        val targets = listOf(
            "com.android.launcher3.TrQuickstepTransitionManager",
            "com.android.launcher3.TrQuickstepTransitionManager\$FloatingIconAnimRunner",
            "com.android.launcher3.TrQuickstepTransitionManager\$TrAppLaunchAnimRunner",
            "com.android.launcher3.TrQuickstepTransitionManager\$TrWallpaperOpenLauncherAnimationRunner",
            "com.android.launcher3.QuickstepTransitionManager",
            "com.android.launcher3.animation.TrRectFSpringAnim",
            "com.transsion.launcher3.gaussian.strategy.ParallelStrategy",
            "com.android.quickstep.util.RectFSpringAnim"
        )
        for (clsName in targets) {
            try {
                val c = XposedHelpers.findClassIfExists(clsName, cl) ?: continue
                hookMatchingMethodsHierarchy(c, wrapFlag)
            } catch (_: Throwable) {}
        }

        // 3. Tune langsung TrRectFSpringAnim.start() & log field-nya
        for (springClsName in listOf(
            "com.android.launcher3.animation.TrRectFSpringAnim",
            "com.android.quickstep.util.RectFSpringAnim"
        )) {
            try {
                val sc = XposedHelpers.findClassIfExists(springClsName, cl) ?: continue
                XposedBridge.hookAllMethods(sc, "start", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val obj = param.thisObject ?: return
                        dumpOnce(obj)
                        if (!cachedEnabled) return
                        val b = cachedBounce
                        val damp = (0.92f - (b / 100f) * 0.25f).coerceIn(0.64f, 0.94f)
                        val stiff = (320f + (100 - b) * 2.2f).coerceIn(210f, 600f)
                        tuneSpringFields(obj, damp, stiff)
                    }
                })
            } catch (_: Throwable) {}
        }

        // 4. Hook TrLauncher.startActivitySafely + onResume untuk Depth Zoom + Reload Prefs
        val launcherCls = XposedHelpers.findClassIfExists("com.android.launcher3.uioverrides.QuickstepLauncher", cl)
            ?: XposedHelpers.findClassIfExists("com.transsion.launcher3.TrLauncher", cl)
        if (launcherCls != null) {
            hookMethodInHierarchy(launcherCls, "startActivitySafely", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    reloadPrefs(prefs)
                    if (!cachedEnabled) return
                    val act = param.thisObject as? Activity ?: return
                    inTransition.set(true)
                    animateWorkspaceDepth(act, 0.91f, 0.85f, (cachedDurationMs * 0.65f).toLong())
                }
                override fun afterHookedMethod(param: MethodHookParam) {
                    inTransition.set(false)
                }
            })
            hookMethodInHierarchy(launcherCls, "onResume", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    reloadPrefs(prefs)
                    if (!cachedEnabled) return
                    val act = param.thisObject as? Activity ?: return
                    animateWorkspaceDepth(act, 1.0f, 1.0f, cachedDurationMs)
                }
            })
        }
    }

    private fun unlockFeatureFlags(cl: ClassLoader, clsName: String) {
        val c = XposedHelpers.findClassIfExists(clsName, cl) ?: return
        try {
            val logs = StringBuilder()
            for (f in c.declaredFields) {
                if (!Modifier.isStatic(f.modifiers)) continue
                f.isAccessible = true
                val fn = f.name
                val upper = fn.uppercase()
                val cur = try { f.get(null) } catch (_: Throwable) { "?" }
                if (upper.contains("CONCURRENT") || upper.contains("LIQUID") ||
                    upper.contains("PARALLEL") || upper.contains("CONSISTENT") ||
                    upper.contains("ANIM") || upper.contains("BLUR")
                ) {
                    logs.append("$fn=$cur; ")
                    if (f.type == Boolean::class.javaPrimitiveType && !upper.contains("DISABLE") && !upper.contains("NO_ANIM")) {
                        try { f.setBoolean(null, true) } catch (_: Throwable) {}
                    }
                }
            }
            if (logs.isNotEmpty()) XposedBridge.log("$TAG $clsName flags: $logs")

            for (m in c.declaredMethods) {
                val mn = m.name
                if ((mn.startsWith("is") || mn.startsWith("support")) &&
                    (mn.contains("Parallel", true) || mn.contains("Concurrent", true) ||
                        mn.contains("Liquid", true) || mn.contains("Consistent", true) ||
                        mn.contains("AllAppsBackgroundBlur", true))
                ) {
                    XposedBridge.hookMethod(m, object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            if (cachedEnabled && m.returnType == Boolean::class.javaPrimitiveType) {
                                param.result = true
                            }
                        }
                    })
                    XposedBridge.log("$TAG Force true: $clsName#$mn")
                }
            }
        } catch (_: Throwable) {}
    }

    private fun animateWorkspaceDepth(act: Activity, scale: Float, alpha: Float, dur: Long) {
        val root = try { XposedHelpers.callMethod(act, "getDragLayer") as? View } catch (_: Throwable) { null }
            ?: act.window?.decorView ?: return
        root.post {
            root.animate().cancel()
            root.pivotX = root.width / 2f
            root.pivotY = root.height / 2f
            root.animate().scaleX(scale).scaleY(scale).alpha(alpha)
                .setDuration(dur).setInterpolator(springInterpolator()).start()
        }
    }

    private fun tuneSpringFields(obj: Any, damp: Float, stiff: Float) {
        var c: Class<*>? = obj.javaClass
        while (c != null && c != Any::class.java) {
            try {
                for (f in c.declaredFields) {
                    try {
                        f.isAccessible = true
                        val v = f.get(obj) ?: continue
                        if (v.javaClass.name.contains("Spring", true)) {
                            try { XposedHelpers.callMethod(v, "setDampingRatio", damp) } catch (_: Throwable) {}
                            try { XposedHelpers.callMethod(v, "setStiffness", stiff) } catch (_: Throwable) {}
                        }
                    } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {}
            c = c.superclass
        }
    }

    private fun dumpOnce(obj: Any) {
        val name = obj.javaClass.name
        if (!dumpedClasses.add(name)) return
        try {
            val fields = obj.javaClass.declaredFields.joinToString(", ") { "${it.name}:${it.type.simpleName}" }
            XposedBridge.log("$TAG Fields $name: $fields")
        } catch (_: Throwable) {}
    }

    private fun hookMethodInHierarchy(startCls: Class<*>, methodName: String, hook: XC_MethodHook) {
        var c: Class<*>? = startCls
        while (c != null && c != Any::class.java) {
            var found = false
            try {
                for (m in c.declaredMethods) {
                    if (m.name == methodName) {
                        val sig = "${c.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                        if (hookedSignatures.add(sig)) {
                            try { XposedBridge.hookMethod(m, hook); XposedBridge.log("$TAG Hooked $sig") } catch (_: Throwable) {}
                        }
                        found = true
                    }
                }
            } catch (_: Throwable) {}
            if (found) break
            c = c.superclass
        }
    }

    private fun hookMatchingMethodsHierarchy(startCls: Class<*>, hook: XC_MethodHook) {
        XposedBridge.log("$TAG Hooked Transsion class: ${startCls.name}")
        var c: Class<*>? = startCls
        while (c != null && c != Any::class.java && c != Object::class.java) {
            try {
                for (m in c.declaredMethods) {
                    val n = m.name.lowercase()
                    if (n.contains("anim") || n.contains("launch") || n.contains("compose") ||
                        n.contains("start") || n.contains("parallel") || n.contains("spring") ||
                        n.contains("build") || n.contains("runner") || n.contains("strategy")
                    ) {
                        val sig = "${c.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                        if (hookedSignatures.add(sig)) {
                            try { XposedBridge.hookMethod(m, hook) } catch (_: Throwable) {}
                        }
                    }
                }
            } catch (_: Throwable) {}
            c = c.superclass
        }
    }

    private class IosSpringInterpolator(private val damping: Float, private val stiffness: Float) : Interpolator {
        override fun getInterpolation(t: Float): Float {
            if (t <= 0f) return 0f
            if (t >= 1f) return 1f
            val w = sqrt(stiffness)
            return if (damping < 1f) {
                val wd = w * sqrt(1f - damping * damping)
                val decay = exp((-damping * w * t).toDouble()).toFloat()
                val env = decay * (cos((wd * t).toDouble()).toFloat() + (damping * w / wd) * sin((wd * t).toDouble()).toFloat())
                1f - env
            } else {
                val decay = exp((-w * t).toDouble()).toFloat()
                1f - decay * (1f + w * t)
            }
        }
    }
}
