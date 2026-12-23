package com.subaruflugle.waaireply

import android.app.ProgressDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.NotificationManagerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var log: ReplyLog
    private lateinit var adapter: ReplyAdapter
    private val timeFormat = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())
    private val ROUNDTRIP_OK = "selftest_ok"
    private val ROUNDTRIP_FAIL = "selftest_fail"
    private val clockFormat = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var updateCheckRunning = false
    private var lastUpdateCheckAt = 0L
    private var requiredUpdate: AppUpdater.RequiredUpdate? = null
    private var updateCheckDialog: AlertDialog? = null
    private var updatePrompt: AlertDialog? = null
    private var updateProgress: ProgressDialog? = null
    private var updateDownloadRunning = false

    companion object {
        private const val UNKNOWN_SOURCES_REQUEST = 4101
        private const val UPDATE_CHECK_INTERVAL_MS = 30 * 60 * 1000L
    }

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

        findViewById<MaterialButton>(R.id.testButton).setOnClickListener { button ->
            button.isEnabled = false
            Toast.makeText(this, R.string.test_running, Toast.LENGTH_SHORT).show()
            scope.launch {
                val roundTrip = roundTripCheck()
                val outcome = AiClient.reply(this@MainActivity, "selftest", "تجربة", "اختبار الاتصال", false, true)
                val rowLog = ReplyLog(this@MainActivity)
                val message = when (outcome) {
                    is AiClient.Outcome.Ok -> {
                        rowLog.add("تجربة", "تجربة", "اختبار الاتصال", outcome.reply, WaReplyListener.STATUS_SENT)
                        getString(R.string.test_ok, outcome.reply)
                    }
                    is AiClient.Outcome.NeedLogin -> {
                        rowLog.add("تجربة", "تجربة", "اختبار الاتصال", "", WaReplyListener.STATUS_NO_LOGIN)
                        getString(R.string.st_no_login)
                    }
                    is AiClient.Outcome.Fail -> {
                        rowLog.add("تجربة", "تجربة", "اختبار الاتصال", "", WaReplyListener.STATUS_ERROR + " " + outcome.reason)
                        getString(R.string.test_fail, outcome.reason)
                    }
                }
                rowLog.add("اختبار", "اختبار", "", "", if (roundTrip) ROUNDTRIP_OK else ROUNDTRIP_FAIL)
                rowLog.close()
                runOnUiThread {
                    Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
                    button.isEnabled = true
                    refresh()
                }
            }
        }

        findViewById<MaterialButton>(R.id.a11yButton).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (t: Throwable) {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            }
        }

        findViewById<MaterialButton>(R.id.instantButton).setOnClickListener { button ->
            button.isEnabled = false
            scope.launch {
                val service = WaReplyListener.current()
                val result = service?.instantProbe() ?: getString(R.string.instant_no_service)
                runOnUiThread {
                    Toast.makeText(this@MainActivity, result, Toast.LENGTH_LONG).show()
                    button.isEnabled = true
                    refresh()
                }
            }
        }

        findViewById<MaterialButton>(R.id.clearButton).setOnClickListener {
            log.clear()
            refresh()
        }
    }

    override fun onResume() {
        super.onResume()
        if (requiredUpdate != null) {
            showRequiredUpdate()
            return
        }
        if (updateCheckRunning) return
        if (System.currentTimeMillis() - lastUpdateCheckAt >= UPDATE_CHECK_INTERVAL_MS) {
            checkForRequiredUpdate()
            return
        }
        continueNormalStartup()
    }

    private fun continueNormalStartup() {
        if (!Prefs.setupDone(this)) {
            startActivity(Intent(this, SetupActivity::class.java))
        } else if (!Prefs.signedIn(this)) {
            startActivity(Intent(this, LoginActivity::class.java))
        } else if (Prefs.running(this)) {
            ReplyService.start(this)
        }
        render()
    }

    private fun checkForRequiredUpdate() {
        if (updateCheckRunning) return
        updateCheckRunning = true
        updateCheckDialog = AlertDialog.Builder(this)
            .setTitle(R.string.update_required_title)
            .setMessage(R.string.update_checking)
            .setCancelable(false)
            .create()
        updateCheckDialog?.show()
        scope.launch {
            val found = try {
                AppUpdater.findRequiredUpdate(this@MainActivity)
            } catch (_: Throwable) {
                null
            }
            runOnUiThread {
                updateCheckRunning = false
                lastUpdateCheckAt = System.currentTimeMillis()
                updateCheckDialog?.dismiss()
                updateCheckDialog = null
                if (found != null) {
                    requiredUpdate = found
                    val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                        packageManager.canRequestPackageInstalls()
                    if (canInstall) downloadAndInstall(found) else showRequiredUpdate()
                } else {
                    continueNormalStartup()
                }
            }
        }
    }

    private fun showRequiredUpdate() {
        val update = requiredUpdate ?: return
        if (isFinishing || updateDownloadRunning || updatePrompt?.isShowing == true) return
        val installPermissionMissing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !packageManager.canRequestPackageInstalls()
        val message = if (installPermissionMissing) {
            getString(R.string.update_permission_message, update.version)
        } else {
            getString(R.string.update_required_message, update.version)
        }
        updatePrompt = AlertDialog.Builder(this)
            .setTitle(R.string.update_required_title)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(if (installPermissionMissing) R.string.update_allow_install else R.string.update_download) { _, _ ->
                if (installPermissionMissing) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:$packageName")
                    )
                    startActivityForResult(intent, UNKNOWN_SOURCES_REQUEST)
                } else {
                    downloadAndInstall(update)
                }
            }
            .create()
        updatePrompt?.show()
        updatePrompt?.setCanceledOnTouchOutside(false)
    }

    @Deprecated("The installer and unknown-source settings return through this callback on supported Android versions")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == UNKNOWN_SOURCES_REQUEST) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()) {
                requiredUpdate?.let { downloadAndInstall(it) }
            } else {
                showRequiredUpdate()
            }
        }
    }

    private fun downloadAndInstall(update: AppUpdater.RequiredUpdate) {
        if (updateDownloadRunning) return
        updatePrompt?.dismiss()
        updateDownloadRunning = true
        val progress = ProgressDialog(this).apply {
            setTitle(R.string.update_downloading_title)
            setMessage(getString(R.string.update_downloading_message))
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = 100
            progress = 0
            setCancelable(false)
            show()
        }
        updateProgress = progress
        scope.launch {
            val result = try {
                Result.success(AppUpdater.downloadAndVerify(this@MainActivity, update) { value ->
                    runOnUiThread { progress.progress = value }
                })
            } catch (t: Throwable) {
                Result.failure(t)
            }
            runOnUiThread {
                updateDownloadRunning = false
                progress.dismiss()
                updateProgress = null
                result.onSuccess { apk ->
                    try {
                        startActivity(AppUpdater.installerIntent(this@MainActivity, apk))
                    } catch (t: Throwable) {
                        showUpdateError(t.message ?: getString(R.string.update_install_error))
                    }
                }.onFailure { error ->
                    showUpdateError(error.message ?: getString(R.string.update_download_error))
                }
            }
        }
    }

    private fun showUpdateError(message: String) {
        AlertDialog.Builder(this)
            .setTitle(R.string.update_error_title)
            .setMessage(message)
            .setCancelable(false)
            .setPositiveButton(R.string.update_retry) { _, _ -> showRequiredUpdate() }
            .show()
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

        val listenerOn = WaReplyListener.connected || Prefs.listenerWasConnected(this)
        findViewById<TextView>(R.id.diagAccess).apply {
            text = getString(if (granted) R.string.diag_access_ok else R.string.diag_access_no)
            setTextColor(getColor(if (granted) R.color.ok else R.color.warn))
        }
        findViewById<TextView>(R.id.diagListener).apply {
            text = getString(if (listenerOn) R.string.diag_listener_ok else R.string.diag_listener_no)
            setTextColor(getColor(if (listenerOn) R.color.ok else R.color.warn))
        }
        val serviceOn = Prefs.serviceRunning(this)
        findViewById<TextView>(R.id.diagService).apply {
            text = getString(if (serviceOn) R.string.diag_service_ok else R.string.diag_service_no)
            setTextColor(getColor(if (serviceOn) R.color.ok else R.color.text_dim))
        }
        findViewById<TextView>(R.id.diagCounts).text =
            getString(R.string.diag_counts, Prefs.seenTotal(this), Prefs.seenWhatsapp(this))
        val a11yOn = ReplyAccessibilityService.isEnabled(this)
        findViewById<TextView>(R.id.a11yState).apply {
            text = getString(if (a11yOn) R.string.a11y_on else R.string.a11y_off)
            setTextColor(getColor(if (a11yOn) R.color.ok else R.color.warn))
        }
        val last = Prefs.lastEvent(this)
        findViewById<TextView>(R.id.diagLast).text =
            if (last <= 0L) getString(R.string.diag_never) else getString(R.string.diag_last, clockFormat.format(Date(last)))
        findViewById<TextView>(R.id.diagAccount).apply {
            val signedIn = Prefs.signedIn(this@MainActivity)
            text = when {
                !signedIn -> getString(R.string.diag_account_none)
                Prefs.isAdmin(this@MainActivity) -> getString(R.string.diag_account_admin, Prefs.username(this@MainActivity))
                else -> getString(R.string.diag_account, Prefs.username(this@MainActivity))
            }
            setTextColor(getColor(if (signedIn) R.color.ok else R.color.warn))
        }
        refresh()
    }

    /** Proves the results really land in the intent under the RemoteInput's own key. */
    private fun roundTripCheck(): Boolean = try {
        val key = "wa_ai_reply_selftest"
        val input = android.app.RemoteInput.Builder(key).build()
        val results = android.os.Bundle()
        results.putCharSequence(key, "اختبار")
        val intent = android.content.Intent()
        android.app.RemoteInput.addResultsToIntent(arrayOf(input), intent, results)
        val back = android.app.RemoteInput.getResultsFromIntent(intent)?.getCharSequence(key)?.toString()
        back == "اختبار"
    } catch (t: Throwable) {
        false
    }

    private fun statusLabel(status: String): Pair<String, Int> = when {
        status == WaReplyListener.STATUS_SENT -> getString(R.string.status_sent) to R.color.ok
        status == WaReplyListener.STATUS_FALLBACK -> getString(R.string.status_emoji) to R.color.warn
        status == WaReplyListener.STATUS_SEND_FAILED -> getString(R.string.st_send_failed) to R.color.bad
        status == WaReplyListener.STATUS_STALE -> getString(R.string.st_stale) to R.color.warn
        status == WaReplyListener.STATUS_ATTEMPTED -> getString(R.string.st_attempted) to R.color.warn
        status == WaReplyListener.STATUS_CHAT_SENT -> getString(R.string.st_chat_sent) to R.color.ok
        status == WaReplyListener.STATUS_CHAT_FAILED -> getString(R.string.st_chat_failed) to R.color.bad
        status == WaReplyListener.STATUS_NO_ACCESSIBILITY -> getString(R.string.st_no_a11y) to R.color.bad
        status == ROUNDTRIP_OK -> getString(R.string.roundtrip_ok) to R.color.ok
        status == ROUNDTRIP_FAIL -> getString(R.string.roundtrip_fail) to R.color.bad
        status.startsWith(WaReplyListener.STATUS_ERROR) ->
            getString(R.string.status_error) + " " + status.removePrefix(WaReplyListener.STATUS_ERROR) to R.color.bad
        status == WaReplyListener.STATUS_CONNECTED -> getString(R.string.st_connected) to R.color.text_dim
        status == WaReplyListener.STATUS_NO_SETUP -> getString(R.string.st_no_setup) to R.color.warn
        status == WaReplyListener.STATUS_OFF -> getString(R.string.st_off) to R.color.warn
        status == WaReplyListener.STATUS_GROUP_SUMMARY -> getString(R.string.st_group_summary) to R.color.text_dim
        status == WaReplyListener.STATUS_NO_TEXT -> getString(R.string.st_no_text) to R.color.warn
        status == WaReplyListener.STATUS_SELF -> getString(R.string.st_self) to R.color.text_dim
        status == WaReplyListener.STATUS_GROUP_OFF -> getString(R.string.st_group_off) to R.color.text_dim
        status == WaReplyListener.STATUS_NO_ACTION -> getString(R.string.st_no_action) to R.color.bad
        status == WaReplyListener.STATUS_DUPLICATE -> getString(R.string.st_duplicate) to R.color.text_dim
        status == WaReplyListener.STATUS_NO_LOGIN -> getString(R.string.st_no_login) to R.color.warn
        else -> status to R.color.text_dim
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
            private val detail: TextView = view.findViewById(R.id.detail)

            fun bind(entry: ReplyLog.Entry) {
                chat.text = entry.chat.ifBlank { entry.sender }
                sender.text = entry.sender
                time.text = timeFormat.format(Date(entry.ts))
                incoming.text = if (entry.incoming.isBlank()) "—" else entry.incoming
                reply.text = entry.reply
                reply.visibility = if (entry.reply.isBlank()) View.GONE else View.VISIBLE
                val label = statusLabel(entry.status)
                status.text = label.first
                status.setTextColor(getColor(label.second))
                detail.text = entry.detail
                detail.visibility = if (entry.detail.isBlank()) View.GONE else View.VISIBLE
            }
        }
    }
}
