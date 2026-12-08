package com.smarteye.app

import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
class HomeActivity : AppCompatActivity() {

    private var selectedMode = "SURVEILLANCE"
    private val videoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            startActivity(Intent(this, MainActivity::class.java).apply {
                putExtra("MODE", selectedMode)
                putExtra("SOURCE", "VIDEO")
                data = uri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("selectedMode", selectedMode)
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)
        val rootView = findViewById<android.view.View>(android.R.id.content)

        ViewCompat.setOnApplyWindowInsetsListener(rootView) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        ViewCompat.requestApplyInsets(rootView)
        selectedMode = savedInstanceState?.getString("selectedMode") ?: "SURVEILLANCE"

        val btnClassroom = findViewById<android.widget.Button>(R.id.btnClassroom)
        val btnAttendance = findViewById<android.widget.Button>(R.id.btnAttendance)
        val btnSurveillance = findViewById<android.widget.Button>(R.id.btnSurveillance)
        val btnSettings = findViewById<Button>(R.id.btnSettings)
        btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        btnClassroom.setOnClickListener { startMode("CLASSROOM") }
        btnAttendance.setOnClickListener { startMode("ATTENDANCE") }
        btnSurveillance.setOnClickListener { startMode("SURVEILLANCE") }
    }

    private fun startMode(mode: String) {
        selectedMode = mode
        AlertDialog.Builder(this)
            .setTitle("Select input source")
            .setItems(arrayOf("Live Camera", "Video File")) { _, which ->
                if (which == 0) {
                    startActivity(Intent(this, MainActivity::class.java).apply {
                        putExtra("MODE", mode)
                    })
                } else videoPicker.launch("video/*")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
