package app.rig.assistant

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var keyField: EditText
    private lateinit var modelField: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE)
        val pad = (20 * resources.displayMetrics.density).toInt()

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(pad, pad * 2, pad, pad)

        val title = TextView(this)
        title.text = "Rig"
        title.textSize = 28f
        col.addView(title)

        val rig = RigView(this)
        rig.state = RigView.State.LOOKING
        val rigSize = (140 * resources.displayMetrics.density).toInt()
        col.addView(rig, LinearLayout.LayoutParams(rigSize, rigSize))

        col.addView(label("Claude API key"))
        keyField = EditText(this)
        keyField.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        keyField.hint = "sk-ant-..."
        keyField.setText(prefs.getString(OverlayService.KEY_API, ""))
        col.addView(keyField)

        col.addView(label("Model"))
        modelField = EditText(this)
        modelField.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        modelField.setText(prefs.getString(OverlayService.KEY_MODEL, OverlayService.DEFAULT_MODEL))
        col.addView(modelField)

        col.addView(button("Save") {
            save()
            toast("Saved")
        })
        col.addView(button("Allow Rig over other apps") {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        })
        col.addView(button("Start Rig") { startRig() })
        col.addView(button("Stop Rig") {
            stopService(Intent(this, OverlayService::class.java))
        })

        val scroll = ScrollView(this)
        scroll.addView(col)
        setContentView(scroll)
    }

    private fun label(text: String): TextView {
        val tv = TextView(this)
        tv.text = text
        tv.textSize = 13f
        tv.setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, 0)
        return tv
    }

    private fun button(text: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = text
        b.setOnClickListener { onClick() }
        return b
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun save() {
        getSharedPreferences(OverlayService.PREFS, Context.MODE_PRIVATE).edit()
            .putString(OverlayService.KEY_API, keyField.text.toString().trim())
            .putString(
                OverlayService.KEY_MODEL,
                modelField.text.toString().trim().ifBlank { OverlayService.DEFAULT_MODEL }
            )
            .apply()
    }

    private fun startRig() {
        save()
        if (keyField.text.toString().isBlank()) {
            toast("Add your API key first")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("Allow Rig over other apps first")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        startForegroundService(Intent(this, OverlayService::class.java))
        toast("Rig is on duty")
    }
}
