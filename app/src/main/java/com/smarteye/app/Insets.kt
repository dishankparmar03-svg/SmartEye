package com.smarteye.app
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
fun android.app.Activity.applySmartEyeInsets() {
    val root = findViewById<android.view.View>(android.R.id.content)
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
        val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        v.setPadding(b.left,b.top,b.right,b.bottom); insets
    }
    ViewCompat.requestApplyInsets(root)
}
