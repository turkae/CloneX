package com.clonex.app

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.clonex.engine.VirtualCore
import com.clonex.engine.pm.InstallException
import kotlin.concurrent.thread

/**
 * Faz 1: motor tanilama ekrani (Faz 2'de Jetpack Compose arayuzuyle degistirilir).
 * Kurulu uygulamalari listeler; dokununca klonlar ve baslatir.
 */
class MainActivity : Activity() {
    private lateinit var info: TextView
    private lateinit var list: ListView
    private data class Row(val pkg: String, val label: String)
    private val rows = ArrayList<Row>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#080B10"))
            fitsSystemWindows = true
        }
        info = TextView(this).apply { setTextColor(Color.parseColor("#00E5A0")); textSize = 12f; setPadding(32, 32, 32, 16) }
        list = ListView(this)
        root.addView(info)
        root.addView(list, LinearLayout.LayoutParams(-1, -1))
        setContentView(root)
        refreshInfo()
        thread { loadApps() }
        list.setOnItemClickListener { _, _, pos, _ -> cloneAndLaunch(rows[pos]) }
    }

    private fun refreshInfo() {
        val d = VirtualCore.diagnostics()
        info.text = "SDK ${d.sdk} · ${d.abi} · gizli API: ${d.hiddenApiReady} · native: ${d.nativeLoaded}\n" +
            "klon: ${d.cloneCount} · calisan: ${d.runningCount}/${d.poolSize}"
    }

    private fun loadApps() {
        val pm = packageManager
        val apps = pm.getInstalledApplications(0)
            .filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 && it.packageName != packageName }
            .map { Row(it.packageName, pm.getApplicationLabel(it).toString()) }
            .sortedBy { it.label.lowercase() }
        runOnUiThread {
            rows.clear(); rows.addAll(apps)
            list.adapter = object : ArrayAdapter<Row>(this, android.R.layout.simple_list_item_2, android.R.id.text1, rows) {
                override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup): android.view.View {
                    val v = super.getView(position, convertView, parent)
                    v.findViewById<TextView>(android.R.id.text1).apply { text = rows[position].label; setTextColor(Color.WHITE) }
                    v.findViewById<TextView>(android.R.id.text2).apply { text = rows[position].pkg; setTextColor(Color.GRAY) }
                    return v
                }
            }
        }
    }

    private fun cloneAndLaunch(row: Row) {
        Toast.makeText(this, "${row.label}: klonlaniyor…", Toast.LENGTH_SHORT).show()
        thread {
            val err = try {
                val inst = VirtualCore.addClone(row.pkg)
                runOnUiThread { refreshInfo() }
                var e: String? = null
                runOnUiThread { e = VirtualCore.launch(inst.pkg, inst.slot, this) }
                null
            } catch (e: InstallException) { e.message } catch (t: Throwable) { t.toString() }
            if (err != null) runOnUiThread { Toast.makeText(this, err, Toast.LENGTH_LONG).show() }
        }
    }
}
