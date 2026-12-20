package com.example.learnitall.ui

import android.os.Bundle
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.FragmentActivity
import com.example.learnitall.R
import com.example.learnitall.app.AppState
import com.example.learnitall.net.YtDlpClient
import java.util.concurrent.Executors

/**
 * Settings (MENU key): yt-dlp resolver address + player preferences.
 * BACK saves and returns (mockup page 6: MENU -> search & settings).
 */
class SettingsActivity : FragmentActivity() {

    private lateinit var resolverInput: EditText
    private val executor = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppState.init(this)
        setContentView(R.layout.activity_settings)

        TopBarController(
            findViewById(R.id.top_bar),
            active = null,
            lifecycleOwner = this,
        ) { tab ->
            finish()
            startActivity(
                android.content.Intent(this, com.example.learnitall.MainActivity::class.java)
                    .putExtra(com.example.learnitall.MainActivity.EXTRA_TAB, tab.name)
            )
        }

        findViewById<TextView>(R.id.hint_text).setText(R.string.hint_settings)

        val settings = AppState.settings
        resolverInput = findViewById(R.id.resolver_input)
        resolverInput.setText(settings.resolverUrl)

        val autoplay: CheckBox = findViewById(R.id.setting_autoplay)
        val captions: CheckBox = findViewById(R.id.setting_captions)
        val bedtime: CheckBox = findViewById(R.id.setting_bedtime)
        val kids: CheckBox = findViewById(R.id.setting_kids_filter)
        autoplay.isChecked = settings.autoplay
        captions.isChecked = settings.captions
        bedtime.isChecked = settings.bedtime
        kids.isChecked = settings.kidsFilter

        autoplay.setOnCheckedChangeListener { _, v -> settings.autoplay = v }
        captions.setOnCheckedChangeListener { _, v -> settings.captions = v }
        bedtime.setOnCheckedChangeListener { _, v -> settings.bedtime = v }
        kids.setOnCheckedChangeListener { _, v -> settings.kidsFilter = v }

        val test: TextView = findViewById(R.id.btn_test_resolver)
        FocusFx.bind(test, radiusDp = 18f, lift = false)
        test.setOnClickListener {
            val raw = resolverInput.text.toString().trim()
            settings.resolverUrl = raw
            test.text = "…"
            executor.execute {
                val auto = raw.isEmpty() || raw.equals("auto", ignoreCase = true)
                val base = if (auto) YtDlpClient.discover() else raw
                val result = if (base == null) {
                    YtDlpClient.ProbeResult.Failed("no resolver answered on this Wi-Fi")
                } else {
                    YtDlpClient.probe(base)
                }
                runOnUiThread {
                    test.text = getString(R.string.setting_test)
                    val message = when (result) {
                        is YtDlpClient.ProbeResult.Ok ->
                            if (auto && base != null) {
                                getString(R.string.resolver_ok_at, result.status, base)
                            } else {
                                getString(R.string.resolver_ok, result.status)
                            }
                        is YtDlpClient.ProbeResult.Failed ->
                            getString(R.string.resolver_test_fail, base ?: "auto", result.reason)
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        AppState.settings.resolverUrl = resolverInput.text.toString()
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }
}
