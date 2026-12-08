package com.smarteye.app

import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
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

        val prefs = getSharedPreferences("smarteye", Context.MODE_PRIVATE)

        val etPhone = findViewById<EditText>(R.id.etPhone)
        val etTimer = findViewById<EditText>(R.id.etTimer)
        val btnSave = findViewById<Button>(R.id.btnSaveSettings)
        val btnBack = findViewById<Button>(R.id.btnBack)

        // Load saved values
        etPhone.setText(prefs.getString("sos_number", "9930799603"))
        etTimer.setText(prefs.getInt("auto_call_delay", 10).toString())

        btnSave.setOnClickListener {
            val phone = etPhone.text.toString().trim()
            val timer = etTimer.text.toString().trim().toIntOrNull()

            if (phone.isEmpty()) {
                Toast.makeText(this, "Phone number cannot be empty", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (timer == null || timer < 5) {
                Toast.makeText(this, "Timer must be at least 5 seconds", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            prefs.edit()
                .putString("sos_number", phone)
                .putInt("auto_call_delay", timer)
                .apply()

            Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
            finish()
        }

        btnBack.setOnClickListener { finish() }
    }
}