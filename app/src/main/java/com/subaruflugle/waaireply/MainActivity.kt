package com.subaruflugle.waaireply

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.NotificationManagerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var log: ReplyLog
    private lateinit var adapter: ReplyAdapter
    private val timeFormat = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        log = ReplyLog(this)
        adapter = ReplyAdapter()

        findViewById<RecyclerView>(R.id.list).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
        }

        findViewById<SwitchCompat>(R.id.enableSwitch).setOnCheckedChangeListener { _, checked ->
            Prefs.setEnabled(this, checked)
            if (checked) ReplyService.start(this) else ReplyService.stop(this)
            render()
        }

        findViewById<MaterialButton>(R.id.batteryButton).setOnClickListener {
            val power = getSystemService(PowerManager::class.java)
            if (power != null && power.isIgnoringBatteryOptimizations(packageName)) {
                render()
                return@setOnClickListener
            }
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + packageName)
                    )
                )
            } catch (t: Throwable) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        findViewById<MaterialButton>(R.id.accessButton).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (t: Throwable) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        findViewById<MaterialButton>(R.id.settingsButton).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        findViewById<MaterialButton>(R.id.clearButton).setOnClickListener {
            log.clear()
            refresh()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!Prefs.setupDone(this)) {
            startActivity(Intent(this, SetupActivity::class.java))
        } else if (Prefs.running(this)) {
            ReplyService.start(this)
        }
        render()
    }

    private fun render() {
        val enabled = Prefs.enabled(this)
        findViewById<SwitchCompat>(R.id.enableSwitch).isChecked = enabled

        val granted = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        findViewById<TextView>(R.id.accessState).apply {
            text = getString(if (granted) R.string.access_granted else R.string.access_missing)
            setTextColor(getColor(if (granted) R.color.ok else R.color.warn))
        }
        findViewById<TextView>(R.id.enableState).text =
            getString(if (enabled) R.string.enabled_on else R.string.enabled_off)
        findViewById<SwitchCompat>(R.id.enableSwitch).isEnabled = Prefs.setupDone(this)

        val power = getSystemService(PowerManager::class.java)
        val exempt = power != null && power.isIgnoringBatteryOptimizations(packageName)
        findViewById<TextView>(R.id.batteryState).apply {
            text = getString(if (exempt) R.string.battery_on else R.string.battery_off)
            setTextColor(getColor(if (exempt) R.color.ok else R.color.text_dim))
        }
        findViewById<MaterialButton>(R.id.batteryButton).visibility =
            if (exempt) View.GONE else View.VISIBLE
        refresh()
    }

    private fun refresh() {
        val rows = log.all()
        adapter.submit(rows)
        findViewById<View>(R.id.logEmpty).visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        findViewById<TextView>(R.id.logCount).text =
            getString(R.string.log_count, rows.size)
    }

    private inner class ReplyAdapter : RecyclerView.Adapter<ReplyAdapter.Holder>() {

        private val rows = ArrayList<ReplyLog.Entry>()

        fun submit(list: List<ReplyLog.Entry>) {
            rows.clear()
            rows.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_reply, parent, false)
            return Holder(view)
        }

        override fun getItemCount(): Int = rows.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(rows[position])
        }

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            private val chat: TextView = view.findViewById(R.id.chat)
            private val sender: TextView = view.findViewById(R.id.sender)
            private val time: TextView = view.findViewById(R.id.time)
            private val incoming: TextView = view.findViewById(R.id.incoming)
            private val reply: TextView = view.findViewById(R.id.reply)
            private val status: TextView = view.findViewById(R.id.status)

            fun bind(entry: ReplyLog.Entry) {
                chat.text = entry.chat.ifBlank { entry.sender }
                sender.text = entry.sender
                time.text = timeFormat.format(Date(entry.ts))
                incoming.text = if (entry.incoming.isBlank()) "—" else entry.incoming
                reply.text = entry.reply
                reply.visibility = if (entry.reply.isBlank()) View.GONE else View.VISIBLE
                when {
                    entry.status == "sent" -> {
                        status.text = getString(R.string.status_sent)
                        status.setTextColor(getColor(R.color.ok))
                    }
                    entry.status == "fallback" -> {
                        status.text = getString(R.string.status_emoji)
                        status.setTextColor(getColor(R.color.warn))
                    }
                    entry.status == "failed" -> {
                        status.text = getString(R.string.status_failed)
                        status.setTextColor(getColor(R.color.bad))
                    }
                    else -> {
                        status.text = getString(R.string.status_error)
                        status.setTextColor(getColor(R.color.bad))
                    }
                }
            }
        }
    }
}
