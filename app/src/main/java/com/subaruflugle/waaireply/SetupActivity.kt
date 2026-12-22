package com.subaruflugle.waaireply

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.button.MaterialButton

/** First run: model, personality, notification access. Nothing runs until this is done. */
class SetupActivity : AppCompatActivity() {

    private lateinit var accessState: TextView
    private lateinit var startButton: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup)

        val model = findViewById<Spinner>(R.id.model)
        val personality = findViewById<Spinner>(R.id.personality)
        accessState = findViewById(R.id.accessState)
        startButton = findViewById(R.id.startButton)

        model.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            Prefs.MODELS.map { it.second }
        )
        val modelIndex = Prefs.MODELS.indexOfFirst { it.first == Prefs.model(this) }
        if (modelIndex >= 0) model.setSelection(modelIndex)

        personality.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            Prefs.PERSONALITIES.map { it.label }
        )
        val personalityIndex = Prefs.PERSONALITIES.indexOfFirst { it.id == Prefs.personality(this).id }
        if (personalityIndex >= 0) personality.setSelection(personalityIndex)

        findViewById<MaterialButton>(R.id.accessButton).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (t: Throwable) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        startButton.setOnClickListener {
            Prefs.setModel(this, Prefs.MODELS[model.selectedItemPosition.coerceIn(0, Prefs.MODELS.size - 1)].first)
            Prefs.setPersonality(
                this,
                Prefs.PERSONALITIES[personality.selectedItemPosition.coerceIn(0, Prefs.PERSONALITIES.size - 1)].id
            )
            Prefs.setSetupDone(this, true)
            Prefs.setEnabled(this, true)
            ReplyService.start(this)
            finish()
        }
    }

    override fun onResume() {
        super.onResume()
        val granted = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        accessState.text = getString(if (granted) R.string.access_granted else R.string.access_missing)
        accessState.setTextColor(getColor(if (granted) R.color.ok else R.color.warn))
        startButton.isEnabled = granted
    }
}
