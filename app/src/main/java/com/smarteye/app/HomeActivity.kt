package com.smarteye.app

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class HomeActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_home)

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
        val intent = Intent(this, MainActivity::class.java)
        intent.putExtra("MODE", mode)
        startActivity(intent)
    }
}