package com.subaruflugle.waaireply

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.google.android.material.button.MaterialButton

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        val groups = findViewById<SwitchCompat>(R.id.groupsSwitch)
        val instructions = findViewById<EditText>(R.id.instructions)
        val model = findViewById<Spinner>(R.id.model)
        val personality = findViewById<Spinner>(R.id.personality)
        val maxPerHour = findViewById<EditText>(R.id.maxPerHour)
        val cooldown = findViewById<EditText>(R.id.cooldown)
        val endpoint = findViewById<EditText>(R.id.endpoint)

        groups.isChecked = Prefs.groups(this)
        instructions.setText(Prefs.instructions(this))
        maxPerHour.setText(Prefs.maxPerHour(this).toString())
        cooldown.setText(Prefs.cooldownMinutes(this).toString())
        endpoint.setText(Prefs.endpoint(this))

        personality.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            Prefs.PERSONALITIES.map { it.label }
        )
        val personalityIndex = Prefs.PERSONALITIES.indexOfFirst { it.id == Prefs.personality(this).id }
        if (personalityIndex >= 0) personality.setSelection(personalityIndex)

        val labels = Prefs.MODELS.map { it.second }
        model.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        val current = Prefs.MODELS.indexOfFirst { it.first == Prefs.model(this) }
        if (current >= 0) model.setSelection(current)

        findViewById<MaterialButton>(R.id.save).setOnClickListener {
            Prefs.setGroups(this, groups.isChecked)
            Prefs.setInstructions(this, instructions.text.toString().trim())
            Prefs.setMaxPerHour(this, maxPerHour.text.toString().toIntOrNull()?.coerceIn(1, 200) ?: 30)
            Prefs.setCooldownMinutes(this, cooldown.text.toString().toIntOrNull()?.coerceIn(0, 600) ?: 1)
            val url = endpoint.text.toString().trim()
            Prefs.setEndpoint(this, if (url.isBlank()) Prefs.DEFAULT_ENDPOINT else url)
            val index = model.selectedItemPosition.coerceIn(0, Prefs.MODELS.size - 1)
            Prefs.setModel(this, Prefs.MODELS[index].first)
            val pIndex = personality.selectedItemPosition.coerceIn(0, Prefs.PERSONALITIES.size - 1)
            Prefs.setPersonality(this, Prefs.PERSONALITIES[pIndex].id)
            Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
