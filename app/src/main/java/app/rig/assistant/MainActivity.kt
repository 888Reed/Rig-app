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
    private lateinit var notesField: EditText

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

        col.addView(label("Shop notes (Rig keeps these in mind every time)"))
        notesField = EditText(this)
        notesField.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        notesField.minLines = 3
        notesField.maxLines = 8
        notesField.hint = "What you work on, machines, controls, how you like answers..."
        notesField.setText(prefs.getString(OverlayService.KEY_NOTES, ""))
        col.addView(notesField)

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
        val help = TextView(this)
        help.text = "Glasses: pair them with the phone, start Rig, then press the glasses button and talk " +
            "after the beep. Press again to stop Rig talking. If music from another app is playing, " +
            "that app gets the button instead."
        help.textSize = 13f
        help.setPadding(0, (8 * resources.displayMetrics.density).toInt(), 0, 0)
        col.addView(help)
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
            .putString(OverlayService.KEY_NOTES, notesField.text.toString().trim())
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
        val missing = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 1)
            return // launch() runs once the user answers
        }
        launch()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                toast("No microphone: Rig will work by typing only")
            }
            launch()
        }
    }

    /** (Re)start the service so it picks up new settings and permissions. */
    private fun launch() {
        stopService(Intent(this, OverlayService::class.java))
        startForegroundService(Intent(this, OverlayService::class.java))
        toast("Rig is on duty")
    }
}
