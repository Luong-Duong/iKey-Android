package com.ikey.keyboard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.materialswitch.MaterialSwitch

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val btnEnableKeyboard = findViewById<Button>(R.id.btnEnableKeyboard)
        val btnSelectKeyboard = findViewById<Button>(R.id.btnSelectKeyboard)
        val switchHaptic = findViewById<MaterialSwitch>(R.id.switchHaptic)
        val switchSound = findViewById<MaterialSwitch>(R.id.switchSound)

        btnEnableKeyboard.setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }

        btnSelectKeyboard.setOnClickListener {
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }

        switchHaptic.isChecked = KeyboardPrefs.isHapticEnabled(this)
        switchHaptic.setOnCheckedChangeListener { _, isChecked ->
            KeyboardPrefs.setHapticEnabled(this, isChecked)
        }

        switchSound.isChecked = KeyboardPrefs.isSoundEnabled(this)
        switchSound.setOnCheckedChangeListener { _, isChecked ->
            KeyboardPrefs.setSoundEnabled(this, isChecked)
        }
    }
}
