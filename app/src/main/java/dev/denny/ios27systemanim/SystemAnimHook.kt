package dev.denny.ios27systemanim

import android.animation.AnimatorSet
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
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

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val pkg = lpparam.packageName ?: return
        val isSystemUi = pkg == "com.android.systemui"
        val isLauncher = pkg.contains("launcher", ignoreCase = true)
        if (!isSystemUi && !isLauncher) return

        val prefs = XSharedPreferences(MODULE_PKG, PREFS_NAME)
        prefs.makeWorldReadable()
        XposedBridge.log("$TAG Aktif di $pkg")

        hookAnimators(prefs)

        if (isSystemUi) {
            hookSystemUiTransitions(lpparam.classLoader, prefs)
        }
        if (isLauncher) {
            hookLauncherTransitions(lpparam.classLoader, prefs)
        }
    }

    private fun isEnabled(prefs: XSharedPreferences): Boolean {
        prefs.reload()
        return prefs.getBoolean("enabled", true)
    }

    private fun targetDuration(prefs: XSharedPreferences): Long {
        prefs.reload()
        return prefs.getInt("duration_ms", 420).toLong().coerceIn(180L, 800L)
    }

    private fun springInterpolator(prefs: XSharedPreferences): Interpolator {
        prefs.reload()
        val bounce = prefs.getInt("bounce", 35).coerceIn(0, 100)
        // damping 1.0 (halus tanpa mantul) -> 0.65 (pegas kenyal iOS)
        val damping = 1.0f - (bounce / 100f) * 0.35f
        val stiffness = 92f + (bounce / 100f) * 45f
        return IosSpringInterpolator(damping, stiffness)
    }

    private fun hookAnimators(prefs: XSharedPreferences) {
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
                        if (orig in 100L..1200L) {
                            param.args[0] = targetDuration(prefs)
                        }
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
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Animator hook err: ${t.message}")
        }

        try {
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

        val shellTargets = listOf(
            "com.android.wm.shell.transition.DefaultTransitionHandler" to listOf("startAnimation", "loadAnimation", "buildSurfaceAnimation"),
            "com.android.wm.shell.transition.RemoteTransitionHandler" to listOf("startAnimation", "mergeAnimation"),
            "com.android.wm.shell.recents.RecentsTransitionHandler" to listOf("startAnimation")
        )

        for ((clsName, methods) in shellTargets) {
            val c = XposedHelpers.findClassIfExists(clsName, cl)
            if (c != null) {
                XposedBridge.log("$TAG Hooked SystemUI class: $clsName")
                for (m in methods) {
                    try { XposedBridge.hookAllMethods(c, m, wrapFlag) } catch (_: Throwable) {}
                }
            }
        }

        // Hook TransitionAnimation XML loader (mengubah semua animasi buka/tutup Activity sistem)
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

        // Mode paralel: kurangi jeda serial pada mergeAnimation jika diaktifkan
        val transitionsCls = XposedHelpers.findClassIfExists("com.android.wm.shell.transition.Transitions", cl)
        if (transitionsCls != null) {
            XposedBridge.log("$TAG Menemukan WMShell Transitions")
        }
    }

    private fun hookLauncherTransitions(cl: ClassLoader, prefs: XSharedPreferences) {
        val wrapFlag = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (isEnabled(prefs)) inTransition.set(true)
            }
            override fun afterHookedMethod(param: MethodHookParam) {
                inTransition.set(false)
            }
        }

        val launcherTargets = listOf(
            "com.android.launcher3.QuickstepTransitionManager",
            "com.android.quickstep.LauncherAnimationRunner",
            "com.android.systemui.shared.system.RemoteAnimationRunnerCompat"
        )

        for (clsName in launcherTargets) {
            val c = XposedHelpers.findClassIfExists(clsName, cl)
            if (c != null) {
                XposedBridge.log("$TAG Hooked Launcher class: $clsName")
                for (m in listOf(
                    "composeIconLaunchAnimator",
                    "composeRecentsLaunchAnimator",
                    "createWindowAnimation",
                    "getActivityLaunchOptions",
                    "onAnimationStart"
                )) {
                    try { XposedBridge.hookAllMethods(c, m, wrapFlag) } catch (_: Throwable) {}
                }
            }
        }
    }

    private fun applySpringToAnimation(anim: Animation, interp: Interpolator, durMs: Long) {
        anim.interpolator = interp
        if (anim.duration in 80L..1200L) anim.duration = durMs
        if (anim is AnimationSet) {
            for (child in anim.animations) {
                applySpringToAnimation(child, interp, durMs)
            }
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
