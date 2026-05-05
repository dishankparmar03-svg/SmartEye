package com.smarteye.app

import android.os.Bundle
import android.os.Environment
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.io.FileWriter

class ReportActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_report)

        val mode = intent.getStringExtra("MODE") ?: "UNKNOWN"
        val report = intent.getStringExtra("REPORT") ?: "No data."

        findViewById<TextView>(R.id.tvReportTitle).text = "$mode SESSION REPORT"
        findViewById<TextView>(R.id.tvReportContent).text = report

        findViewById<Button>(R.id.btnSaveReport).setOnClickListener {
            saveReport(report)
        }

        findViewById<Button>(R.id.btnDone).setOnClickListener {
            finish()
        }
    }

    private fun saveReport(report: String) {
        try {
            val dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)
            val fileName = "SmartEye_Report_${System.currentTimeMillis()}.txt"
            val file = File(dir, fileName)
            FileWriter(file).use { it.write(report) }
            Toast.makeText(this, "Saved to $fileName", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}