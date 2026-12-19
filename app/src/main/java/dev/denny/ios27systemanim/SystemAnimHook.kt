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
import java.lang.reflect.Method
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

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName ?: return
        val isSystemUi = pkg == "com.android.systemui"
        val isLauncher = pkg == "com.transsion.launcher3" || pkg.contains("launcher", ignoreCase = true)
        if (!isSystemUi && !isLauncher) return

        val prefs = XSharedPreferences(MODULE_PKG, PREFS_NAME)
        prefs.makeWorldReadable()
        XposedBridge.log("$TAG v3 Aktif di $pkg")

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
        return prefs.getInt("duration_ms", 450).toLong().coerceIn(180L, 900L)
    }

    private fun bounceValue(prefs: XSharedPreferences): Int {
        prefs.reload()
        return prefs.getInt("bounce", 45).coerceIn(0, 100)
    }

    private fun springInterpolator(prefs: XSharedPreferences): Interpolator {
        val bounce = bounceValue(prefs)
        val damping = 0.95f - (bounce / 100f) * 0.34f
        val stiffness = 90f + (bounce / 100f) * 50f
        return IosSpringInterpolator(damping, stiffness)
    }

    private fun applySpringToAnimator(anim: Animator, interp: Interpolator, durMs: Long) {
        if (anim is ValueAnimator) {
            anim.interpolator = interp
            if (anim.duration in 60L..1400L) anim.duration = durMs
        } else if (anim is AnimatorSet) {
            for (child in anim.childAnimations) {
                applySpringToAnimator(child, interp, durMs)
            }
        }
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
                        if (orig in 60L..1400L) param.args[0] = targetDuration(prefs)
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

        val sfCls = XposedHelpers.findClassIfExists("androidx.dynamicanimation.animation.SpringForce", cl)
        if (sfCls != null) {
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
                            param.args[0] = (340f + (100 - b) * 2.4f).coerceIn(220f, 650f)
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
                val res = param.result
                if (res is Animator && isEnabled(prefs)) {
                    applySpringToAnimator(res, springInterpolator(prefs), targetDuration(prefs))
                }
                inTransition.set(false)
            }
        }

        val cornerHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!isEnabled(prefs) || param.args.size < 3) return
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
            val c = XposedHelpers.findClassIfExists(clsName, cl) ?: continue
            for (m in listOf("startAnimation", "loadAnimation", "buildSurfaceAnimation", "mergeAnimation")) {
                try { XposedBridge.hookAllMethods(c, m, wrapFlag) } catch (_: Throwable) {}
            }
            if (!clsName.contains("Recents")) {
                try { XposedBridge.hookAllMethods(c, "startAnimation", cornerHook) } catch (_: Throwable) {}
            }
        }

        val taCls = XposedHelpers.findClassIfExists("com.android.internal.policy.TransitionAnimation", cl)
        if (taCls != null) {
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
                if (!isEnabled(prefs)) return
                inTransition.set(true)
                // Terapkan kurva pegas ke argumen Animator/AnimatorSet bila ada
                for (arg in param.args) {
                    if (arg is Animator) applySpringToAnimator(arg, springInterpolator(prefs), targetDuration(prefs))
                }
            }
            override fun afterHookedMethod(param: MethodHookParam) {
                val res = param.result
                if (res is Animator && isEnabled(prefs)) {
                    applySpringToAnimator(res, springInterpolator(prefs), targetDuration(prefs))
                }
                inTransition.set(false)
            }
        }

        val targets = listOf(
            "com.android.launcher3.QuickstepTransitionManager",
            "com.android.quickstep.util.RectFSpringAnim",
            "com.android.quickstep.LauncherAnimationRunner",
            "com.android.quickstep.AbsSwipeUpHandler",
            "com.android.quickstep.LauncherSwipeHandlerV2",
            "com.android.launcher3.anim.PendingAnimation",
            "com.android.launcher3.anim.SpringAnimationBuilder"
        )
        for (clsName in targets) {
            val c = XposedHelpers.findClassIfExists(clsName, cl) ?: continue
            hookMatchingMethodsHierarchy(c, wrapFlag)
        }

        // Hook RectFSpringAnim.start untuk inspeksi & memperlambat/membuat kenyal animasi pulang ke ikon
        val rectSpring = XposedHelpers.findClassIfExists("com.android.quickstep.util.RectFSpringAnim", cl)
        if (rectSpring != null) {
            try {
                XposedBridge.hookAllMethods(rectSpring, "start", object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val obj = param.thisObject ?: return
                        dumpOnce(obj)
                        if (!isEnabled(prefs)) return
                        val b = bounceValue(prefs)
                        val targetDamp = (0.92f - (b / 100f) * 0.25f).coerceIn(0.65f, 0.94f)
                        val targetStiff = (340f + (100 - b) * 2.2f).coerceIn(220f, 620f)
                        tuneSpringFields(obj, targetDamp, targetStiff)
                    }
                })
            } catch (_: Throwable) {}
        }

        // Walk seluruh hierarki QuickstepLauncher -> BaseQuickstepLauncher -> Launcher!
        val launcherCls = XposedHelpers.findClassIfExists("com.android.launcher3.uioverrides.QuickstepLauncher", cl)
            ?: XposedHelpers.findClassIfExists("com.android.launcher3.Launcher", cl)

        if (launcherCls != null) {
            hookMethodInHierarchy(launcherCls, "startActivitySafely", object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!isEnabled(prefs)) return
                    val act = param.thisObject as? Activity ?: return
                    inTransition.set(true)
                    animateWorkspaceDepth(act, 0.91f, 0.85f, (targetDuration(prefs) * 0.65f).toLong(), prefs)
                }
                override fun afterHookedMethod(param: MethodHookParam) {
                    inTransition.set(false)
                }
            })

            hookMethodInHierarchy(launcherCls, "onResume", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!isEnabled(prefs)) return
                    val act = param.thisObject as? Activity ?: return
                    animateWorkspaceDepth(act, 1.0f, 1.0f, targetDuration(prefs), prefs)
                }
            })

            hookMethodInHierarchy(launcherCls, "onCreate", object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject ?: return
                    var c: Class<*>? = act.javaClass
                    while (c != null && c != Activity::class.java) {
                        for (f in c.declaredFields) {
                            if (f.name.contains("transition", true) || f.type.name.contains("TransitionManager", true)) {
                                try {
                                    f.isAccessible = true
                                    val tm = f.get(act) ?: continue
                                    XposedBridge.log("$TAG Menemukan TransitionMgr: ${f.name} -> ${tm.javaClass.name}")
                                    hookMatchingMethodsHierarchy(tm.javaClass, wrapFlag)
                                } catch (_: Throwable) {}
                            }
                        }
                        c = c.superclass
                    }
                }
            })
        }
    }

    private fun animateWorkspaceDepth(act: Activity, scale: Float, alpha: Float, dur: Long, prefs: XSharedPreferences) {
        val root = try { XposedHelpers.callMethod(act, "getDragLayer") as? View } catch (_: Throwable) { null }
            ?: act.window?.decorView ?: return
        root.post {
            root.animate().cancel()
            root.pivotX = root.width / 2f
            root.pivotY = root.height / 2f
            root.animate()
                .scaleX(scale).scaleY(scale).alpha(alpha)
                .setDuration(dur)
                .setInterpolator(springInterpolator(prefs))
                .start()
        }
    }

    private fun tuneSpringFields(obj: Any, damp: Float, stiff: Float) {
        var c: Class<*>? = obj.javaClass
        while (c != null && c != Any::class.java) {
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
            c = c.superclass
        }
    }

    private fun dumpOnce(obj: Any) {
        val name = obj.javaClass.name
        if (!dumpedClasses.add(name)) return
        val fields = obj.javaClass.declaredFields.joinToString(", ") { "${it.name}:${it.type.simpleName}" }
        XposedBridge.log("$TAG Fields $name: $fields")
    }

    private fun hookMethodInHierarchy(startCls: Class<*>, methodName: String, hook: XC_MethodHook) {
        var c: Class<*>? = startCls
        while (c != null && c != Any::class.java) {
            var found = false
            for (m in c.declaredMethods) {
                if (m.name == methodName) {
                    val sig = "${c.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                    if (hookedSignatures.add(sig)) {
                        try {
                            XposedBridge.hookMethod(m, hook)
                            XposedBridge.log("$TAG Hooked $sig")
                        } catch (_: Throwable) {}
                    }
                    found = true
                }
            }
            if (found) break
            c = c.superclass
        }
    }

    private fun hookMatchingMethodsHierarchy(startCls: Class<*>, hook: XC_MethodHook) {
        var c: Class<*>? = startCls
        while (c != null && c != Any::class.java && c != Object::class.java) {
            for (m: Method in c.declaredMethods) {
                val n = m.name.lowercase()
                if (n.contains("anim") || n.contains("launch") || n.contains("compose") ||
                    n.contains("start") || n.contains("window") || n.contains("option") ||
                    n.contains("home") || n.contains("spring") || n.contains("build")
                ) {
                    val sig = "${c.name}#${m.name}(${m.parameterTypes.joinToString { it.name }})"
                    if (hookedSignatures.add(sig)) {
                        try { XposedBridge.hookMethod(m, hook) } catch (_: Throwable) {}
                    }
                }
            }
            c = c.superclass
        }
    }

    private fun applySpringToAnimation(anim: Animation, interp: Interpolator, durMs: Long) {
        anim.interpolator = interp
        if (anim.duration in 60L..1400L) anim.duration = durMs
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
