package dev.denny.ios27systemanim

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
    private val hookedClasses = HashSet<String>()

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName ?: return
        val isSystemUi = pkg == "com.android.systemui"
        val isLauncher = pkg.contains("launcher", ignoreCase = true)
        if (!isSystemUi && !isLauncher) return

        val prefs = XSharedPreferences(MODULE_PKG, PREFS_NAME)
        prefs.makeWorldReadable()
        XposedBridge.log("$TAG Aktif di $pkg")

        hookAnimatorsAndSprings(lpparam.classLoader, prefs)

        if (isSystemUi) {
            hookSystemUiTransitions(lpparam.classLoader, prefs)
        }
        if (isLauncher) {
            hookLauncherDynamic(lpparam.classLoader, prefs)
        }
    }

    private fun isEnabled(prefs: XSharedPreferences): Boolean {
        prefs.reload()
        return prefs.getBoolean("enabled", true)
    }

    private fun targetDuration(prefs: XSharedPreferences): Long {
        prefs.reload()
        return prefs.getInt("duration_ms", 430).toLong().coerceIn(180L, 850L)
    }

    private fun bounceValue(prefs: XSharedPreferences): Int {
        prefs.reload()
        return prefs.getInt("bounce", 45).coerceIn(0, 100)
    }

    private fun springInterpolator(prefs: XSharedPreferences): Interpolator {
        val bounce = bounceValue(prefs)
        val damping = 0.96f - (bounce / 100f) * 0.34f
        val stiffness = 92f + (bounce / 100f) * 48f
        return IosSpringInterpolator(damping, stiffness)
    }

    private fun hookAnimatorsAndSprings(cl: ClassLoader, prefs: XSharedPreferences) {
        try {
            val vaSetInterp = ValueAnimator::class.java.getDeclaredMethod("setInterpolator", TimeInterpolator::class.java)
            XposedBridge.hookMethod(vaSetInterp, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (inTransition.get() == true && isEnabled(prefs)) {
                        param.args[0] = springInterpolator(prefs)
                    }
                }
            })

            val vaSetDur = ValueAnimator::class.java.getDeclaredMethod("setDuration", Long::class.javaPrimitiveType)
            XposedBridge.hookMethod(vaSetDur, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (inTransition.get() == true && isEnabled(prefs)) {
                        val orig = param.args[0] as? Long ?: return
                        if (orig in 90L..1200L) param.args[0] = targetDuration(prefs)
                    }
                }
            })

            val vaStart = ValueAnimator::class.java.getDeclaredMethod("start")
            XposedBridge.hookMethod(vaStart, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (inTransition.get() == true && isEnabled(prefs)) {
                        val va = param.thisObject as? ValueAnimator ?: return
                        va.interpolator = springInterpolator(prefs)
                    }
                }
            })

            val asSetInterp = AnimatorSet::class.java.getDeclaredMethod("setInterpolator", TimeInterpolator::class.java)
            XposedBridge.hookMethod(asSetInterp, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (inTransition.get() == true && isEnabled(prefs)) {
                        param.args[0] = springInterpolator(prefs)
                    }
                }
            })

            val animSetInterp = Animation::class.java.getDeclaredMethod("setInterpolator", Interpolator::class.java)
            XposedBridge.hookMethod(animSetInterp, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (inTransition.get() == true && isEnabled(prefs)) {
                        param.args[0] = springInterpolator(prefs)
                    }
                }
            })
        } catch (_: Throwable) {}

        // Hook AndroidX SpringForce (dipakai RectFSpringAnim / Quickstep icon-zoom!)
        val sfCls = XposedHelpers.findClassIfExists("androidx.dynamicanimation.animation.SpringForce", cl)
        if (sfCls != null) {
            XposedBridge.log("$TAG Menemukan SpringForce!")
            try {
                XposedBridge.hookAllMethods(sfCls, "setDampingRatio", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (inTransition.get() == true && isEnabled(prefs) && param.args.isNotEmpty()) {
                            val b = bounceValue(prefs)
                            param.args[0] = (0.94f - (b / 100f) * 0.28f).coerceIn(0.62f, 0.96f)
                        }
                    }
                })
                XposedBridge.hookAllMethods(sfCls, "setStiffness", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (inTransition.get() == true && isEnabled(prefs) && param.args.isNotEmpty()) {
                            val b = bounceValue(prefs)
                            param.args[0] = (360f + (100 - b) * 2.4f).coerceIn(220f, 650f)
                        }
                    }
                })
            } catch (_: Throwable) {}
        }
    }

    private fun hookSystemUiTransitions(cl: ClassLoader, prefs: XSharedPreferences) {
        val wrapFlag = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isEnabled(prefs)) inTransition.set(true)
            }
            override fun afterHookedMethod(param: MethodHookParam) {
                inTransition.set(false)
            }
        }

        val defHandler = XposedHelpers.findClassIfExists("com.android.wm.shell.transition.DefaultTransitionHandler", cl)
        if (defHandler != null) {
            XposedBridge.log("$TAG Hooked DefaultTransitionHandler")
            for (m in listOf("startAnimation", "loadAnimation", "buildSurfaceAnimation")) {
                try { XposedBridge.hookAllMethods(defHandler, m, wrapFlag) } catch (_: Throwable) {}
            }
            // Terapkan sudut membulat iOS pada jendela yang bertransisi
            try {
                XposedBridge.hookAllMethods(defHandler, "startAnimation", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!isEnabled(prefs) || param.args.size < 3) return
                        val info = param.args[1] ?: return
                        val startT = param.args[2] ?: return
                        try {
                            val changes = XposedHelpers.callMethod(info, "getChanges") as? List<*> ?: return
                            for (chg in changes) {
                                val leash = XposedHelpers.callMethod(chg, "getLeash") ?: continue
                                XposedHelpers.callMethod(startT, "setCornerRadius", leash, 86f)
                            }
                        } catch (_: Throwable) {}
                    }
                })
            } catch (_: Throwable) {}
        }

        val shellTargets = listOf(
            "com.android.wm.shell.transition.RemoteTransitionHandler" to listOf("startAnimation", "mergeAnimation"),
            "com.android.wm.shell.recents.RecentsTransitionHandler" to listOf("startAnimation")
        )
        for ((clsName, methods) in shellTargets) {
            val c = XposedHelpers.findClassIfExists(clsName, cl)
            if (c != null) {
                XposedBridge.log("$TAG Hooked $clsName")
                for (m in methods) {
                    try { XposedBridge.hookAllMethods(c, m, wrapFlag) } catch (_: Throwable) {}
                }
            }
        }

        val taCls = XposedHelpers.findClassIfExists("com.android.internal.policy.TransitionAnimation", cl)
        if (taCls != null) {
            XposedBridge.log("$TAG Hooked TransitionAnimation")
            val animHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!isEnabled(prefs)) return
                    val anim = param.result as? Animation ?: return
                    applySpringToAnimation(anim, springInterpolator(prefs), targetDuration(prefs))
                }
            }
            for (m in listOf("loadDefaultAnimationAttr", "loadAnimationRes", "loadAppTransitionAnimation")) {
                try { XposedBridge.hookAllMethods(taCls, m, animHook) } catch (_: Throwable) {}
            }
        }
    }

    private fun hookLauncherDynamic(cl: ClassLoader, prefs: XSharedPreferences) {
        val wrapFlag = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isEnabled(prefs)) inTransition.set(true)
            }
            override fun afterHookedMethod(param: MethodHookParam) {
                inTransition.set(false)
            }
        }

        val staticTargets = listOf(
            "com.android.launcher3.QuickstepTransitionManager",
            "com.android.quickstep.util.RectFSpringAnim",
            "com.android.quickstep.LauncherAnimationRunner",
            "com.android.quickstep.AbsSwipeUpHandler",
            "com.android.quickstep.LauncherSwipeHandlerV2",
            "com.android.systemui.shared.system.RemoteAnimationRunnerCompat"
        )
        for (clsName in staticTargets) {
            val c = XposedHelpers.findClassIfExists(clsName, cl)
            if (c != null) hookAllTransitionMethods(c, wrapFlag)
        }

        // Deteksi otomatis class Launcher & mAppTransitionManager asli milik XOSLauncher
        try {
            XposedBridge.hookAllMethods(Activity::class.java, "onCreate", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    if (!act.javaClass.name.contains("launcher", ignoreCase = true)) return
                    XposedBridge.log("$TAG Launcher Activity terdeteksi: ${act.javaClass.name}")
                    inspectAndHookLauncher(act, wrapFlag, prefs)
                }
            })

            XposedBridge.hookAllMethods(Activity::class.java, "onResume", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!isEnabled(prefs)) return
                    val act = param.thisObject as? Activity ?: return
                    if (!act.javaClass.name.contains("launcher", ignoreCase = true)) return
                    val root = getDragLayerOrDecor(act) ?: return
                    root.animate().cancel()
                    root.pivotX = root.width / 2f
                    root.pivotY = root.height / 2f
                    root.animate()
                        .scaleX(1.0f).scaleY(1.0f).alpha(1.0f)
                        .setDuration(targetDuration(prefs))
                        .setInterpolator(springInterpolator(prefs))
                        .start()
                }
            })
        } catch (_: Throwable) {}
    }

    private fun inspectAndHookLauncher(act: Activity, wrapFlag: XC_MethodHook, prefs: XSharedPreferences) {
        val lCls = act.javaClass
        if (hookedClasses.add(lCls.name)) {
            try {
                XposedBridge.hookAllMethods(lCls, "startActivitySafely", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!isEnabled(prefs)) return
                        inTransition.set(true)
                        val root = getDragLayerOrDecor(act) ?: return
                        root.animate().cancel()
                        root.pivotX = root.width / 2f
                        root.pivotY = root.height / 2f
                        root.animate()
                            .scaleX(0.91f).scaleY(0.91f).alpha(0.84f)
                            .setDuration((targetDuration(prefs) * 0.65f).toLong())
                            .setInterpolator(springInterpolator(prefs))
                            .start()
                    }
                    override fun afterHookedMethod(param: MethodHookParam) {
                        inTransition.set(false)
                    }
                })
                XposedBridge.log("$TAG Hooked startActivitySafely pada ${lCls.name}")
            } catch (_: Throwable) {}
        }

        // Cari field/getter TransitionManager di dalam XOSLauncher
        var cls: Class<*>? = lCls
        while (cls != null && cls != Activity::class.java) {
            for (f in cls.declaredFields) {
                if (f.name.contains("transition", true) || f.type.name.contains("transition", true)) {
                    try {
                        f.isAccessible = true
                        val tm = f.get(act) ?: continue
                        XposedBridge.log("$TAG Menemukan TransitionManager XOS: ${tm.javaClass.name}")
                        hookAllTransitionMethods(tm.javaClass, wrapFlag)
                    } catch (_: Throwable) {}
                }
            }
            cls = cls.superclass
        }
    }

    private fun getDragLayerOrDecor(act: Activity): View? {
        return try {
            XposedHelpers.callMethod(act, "getDragLayer") as? View
        } catch (_: Throwable) {
            act.window?.decorView
        }
    }

    private fun hookAllTransitionMethods(cls: Class<*>, hook: XC_MethodHook) {
        if (!hookedClasses.add(cls.name)) return
        XposedBridge.log("$TAG Hooked Launcher class: ${cls.name}")
        for (c in listOf(cls, cls.superclass)) {
            if (c == null || c == Any::class.java) continue
            for (m in c.declaredMethods) {
                val n = m.name.lowercase()
                if (n.contains("anim") || n.contains("launch") || n.contains("compose") ||
                    n.contains("start") || n.contains("window") || n.contains("option") ||
                    n.contains("home") || n.contains("spring")
                ) {
                    try { XposedBridge.hookMethod(m, hook) } catch (_: Throwable) {}
                }
            }
            try { XposedBridge.hookAllConstructors(c, hook) } catch (_: Throwable) {}
        }
    }

    private fun applySpringToAnimation(anim: Animation, interp: Interpolator, durMs: Long) {
        anim.interpolator = interp
        if (anim.duration in 80L..1200L) anim.duration = durMs
        if (anim is AnimationSet) {
            for (child in anim.animations) applySpringToAnimation(child, interp, durMs)
        }
    }

    private class IosSpringInterpolator(
        private val damping: Float,
        private val stiffness: Float
    ) : Interpolator {
        override fun getInterpolation(t: Float): Float {
            if (t <= 0f) return 0f
            if (t >= 1f) return 1f
            val w = sqrt(stiffness)
            return if (damping < 1f) {
                val wd = w * sqrt(1f - damping * damping)
                val decay = exp((-damping * w * t).toDouble()).toFloat()
                val env = decay * (cos((wd * t).toDouble()).toFloat() +
                    (damping * w / wd) * sin((wd * t).toDouble()).toFloat())
                1f - env
            } else {
                val decay = exp((-w * t).toDouble()).toFloat()
                1f - decay * (1f + w * t)
            }
        }
    }
}
