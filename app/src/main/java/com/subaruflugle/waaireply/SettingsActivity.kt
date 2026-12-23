package com.subaruflugle.waaireply

import android.content.Intent
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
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
        val assistantName = findViewById<EditText>(R.id.assistantName)
        val model = findViewById<Spinner>(R.id.model)
        val personality = findViewById<Spinner>(R.id.personality)
        val cooldown = findViewById<EditText>(R.id.cooldown)

        groups.isChecked = Prefs.groups(this)
        instructions.setText(Prefs.instructions(this))
        assistantName.setText(Prefs.assistantName(this))
        cooldown.setText(Prefs.gapSeconds(this).toString())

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
            Prefs.setAssistantName(this, assistantName.text.toString())
            Prefs.setGapSeconds(this, cooldown.text.toString().toIntOrNull()?.coerceIn(0, 60) ?: 2)
            val index = model.selectedItemPosition.coerceIn(0, Prefs.MODELS.size - 1)
            Prefs.setModel(this, Prefs.MODELS[index].first)
            val pIndex = personality.selectedItemPosition.coerceIn(0, Prefs.PERSONALITIES.size - 1)
            Prefs.setPersonality(this, Prefs.PERSONALITIES[pIndex].id)
            Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
            finish()
        }

        renderAccount()
        findViewById<MaterialButton>(R.id.accountButton).setOnClickListener {
            if (Prefs.signedIn(this)) Prefs.clearAuth(this)
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
        }
    }

    private fun renderAccount() {
        val signedIn = Prefs.signedIn(this)
        val account = findViewById<TextView>(R.id.accountState)
        account.text = when {
            !signedIn -> getString(R.string.account_none)
            Prefs.isAdmin(this) -> getString(R.string.account_admin, Prefs.username(this))
            else -> getString(R.string.account_signed, Prefs.username(this))
        }
        account.setTextColor(getColor(if (signedIn) R.color.ok else R.color.warn))
        findViewById<MaterialButton>(R.id.accountButton).text =
            getString(if (signedIn) R.string.account_signout else R.string.account_signin)
    }
}
