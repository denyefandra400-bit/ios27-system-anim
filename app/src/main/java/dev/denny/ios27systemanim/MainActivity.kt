package dev.denny.ios27systemanim

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences

    @SuppressLint("WorldReadableFiles")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = try {
            @Suppress("DEPRECATION")
            getSharedPreferences("ios27_sys_anim", Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            getSharedPreferences("ios27_sys_anim", Context.MODE_PRIVATE)
        }

        val launcherPkg = detectDefaultLauncherPackage()

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#0D0F14")) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 72, 48, 64)
        }

        root.addView(TextView(this).apply {
            text = "iOS 27 System Animations"
            setTextColor(Color.WHITE)
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "Parallel Spring Engine (SystemUI + XOSLauncher)"
            setTextColor(Color.parseColor("#8E95A5"))
            textSize = 13f
            setPadding(0, 6, 0, 28)
        })

        val enableSwitch = Switch(this).apply {
            text = "Aktifkan Mesin Animasi iOS 27"
            setTextColor(Color.WHITE)
            textSize = 15.5f
            isChecked = prefs.getBoolean("enabled", true)
            setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("enabled", c).apply() }
        }
        root.addView(enableSwitch)

        addSlider(root, "Durasi / Kecepatan (ms)", "duration_ms", 420, 220, 650)
        addSlider(root, "Kekenyalan Pegas (Spring Bounce)", "bounce", 35, 0, 100)

        val parallelSwitch = Switch(this).apply {
            text = "Mode Paralel / Interupsi Cepat"
            setTextColor(Color.WHITE)
            textSize = 14.5f
            setPadding(0, 32, 0, 24)
            isChecked = prefs.getBoolean("parallel", true)
            setOnCheckedChangeListener { _, c -> prefs.edit().putBoolean("parallel", c).apply() }
        }
        root.addView(parallelSwitch)

        val infoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 28, 32, 28)
            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(Color.parseColor("#181C26"))
            }
        }
        infoCard.addView(TextView(this).apply {
            text = "Target Scope di LSPosed Manager:"
            setTextColor(Color.parseColor("#0A84FF"))
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
        })
        infoCard.addView(TextView(this).apply {
            text = "1. System UI (com.android.systemui)\n2. Launcher HP Anda ($launcherPkg)\n\nTidak perlu mencentang aplikasi lain satu per satu!"
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(0, 10, 0, 0)
        })
        root.addView(infoCard)

        val applyBtn = Button(this).apply {
            text = "Terapkan (Restart SystemUI + Launcher via Root)"
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = GradientDrawable().apply {
                cornerRadius = 30f
                setColor(Color.parseColor("#0A84FF"))
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = 32 }
            layoutParams = lp
            setOnClickListener {
                try {
                    Runtime.getRuntime().exec(arrayOf("su", "-c", "killall com.android.systemui $launcherPkg"))
                    Toast.makeText(this@MainActivity, "SystemUI & Launcher dimulai ulang...", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "Silakan reboot HP secara manual.", Toast.LENGTH_LONG).show()
                }
            }
        }
        root.addView(applyBtn)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun detectDefaultLauncherPackage(): String {
        return try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val ri = packageManager.resolveActivity(intent, 0)
            ri?.activityInfo?.packageName ?: "com.transsion.XOSLauncher"
        } catch (_: Throwable) {
            "com.transsion.XOSLauncher"
        }
    }

    private fun addSlider(parent: LinearLayout, title: String, key: String, defVal: Int, minVal: Int, maxVal: Int) {
        val cur = prefs.getInt(key, defVal).coerceIn(minVal, maxVal)
        val label = TextView(this).apply {
            text = "$title: $cur"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(0, 32, 0, 8)
        }
        val seek = SeekBar(this).apply {
            max = maxVal - minVal
            progress = cur - minVal
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, v: Int, fromUser: Boolean) {
                    val realVal = minVal + v
                    label.text = "$title: $realVal"
                    prefs.edit().putInt(key, realVal).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        parent.addView(label)
        parent.addView(seek)
    }
}
