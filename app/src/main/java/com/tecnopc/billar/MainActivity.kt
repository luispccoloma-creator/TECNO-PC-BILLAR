package com.tecnopc.billar

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.pm.PackageInstaller
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import org.json.JSONObject

class MainActivity : Activity() {
    private var updating = false
    private var online: Online? = null
    private var arrange: (Boolean) -> Unit = {}

    // Al girar el movil no se reinicia la partida
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        arrange(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }
    private val installAction = "com.tecnopc.billar.INSTALL"

    // Respuesta de Android mientras instala la actualizacion
    private val installReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (confirm != null) startActivity(confirm)
                }
                PackageInstaller.STATUS_SUCCESS -> toast("Actualización instalada")
                else -> toast("No se instaló la actualización")
            }
        }
    }

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val green = Color.rgb(57, 255, 75)
        val prefs = getSharedPreferences("billar", Context.MODE_PRIVATE)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(8, 20, 14))
            setOnApplyWindowInsetsListener { v, i ->
                @Suppress("DEPRECATION")
                v.setPadding(i.systemWindowInsetLeft + dp(8), i.systemWindowInsetTop + dp(6),
                    i.systemWindowInsetRight + dp(8), i.systemWindowInsetBottom + dp(6))
                i
            }
        }
        val score = TextView(this).apply {
            setTextColor(green)
            textSize = 16f
            gravity = Gravity.CENTER
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val menu = Button(this).apply {
            text = "☰"
            textSize = 22f
            contentDescription = "Configuración"
        }
        header.addView(menu, LinearLayout.LayoutParams(dp(60), -2))
        header.addView(score, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)

        val table = PoolView(this) { shots, left, won ->
            val room = online
            if (room?.code != null) {
                score.text = room.status(left)
                return@PoolView
            }
            var best = prefs.getInt("record", 0)
            if (won && (best == 0 || shots < best)) {
                best = shots
                prefs.edit().putInt("record", best).apply()
            }
            val record = if (best == 0) "-" else best.toString()
            val potted = 15 - left
            val points = potted * 10
            score.text = if (won) "¡Ganaste! $points puntos en $shots tiros\nRécord: $record tiros"
            else "Puntos: $points   Metidas: $potted de 15\nTiros: $shots   Récord: $record"
        }
        root.addView(table, LinearLayout.LayoutParams(-1, 0, 1f))
        val room = Online(table) { toast(it) }
        online = room

        val buttons = LinearLayout(this)
        fun button(s: String, action: () -> Unit) {
            val b = Button(this).apply {
                text = s
                isAllCaps = false
                setOnClickListener { action() }
            }
            buttons.addView(b, LinearLayout.LayoutParams(0, -2, 1f))
        }
        button("Nueva partida") {
            AlertDialog.Builder(this)
                .setTitle("¿Empezar de nuevo?")
                .setPositiveButton("Sí") { _, _ ->
                    if (room.code == null) table.restart() else room.newGame()
                }
                .setNegativeButton("No", null)
                .show()
        }
        button("↶ Repetir tiro") {
            if (room.code != null) toast("En línea no se puede repetir el tiro")
            else if (!table.repeatShot()) toast("No hay un tiro para repetir")
        }
        menu.setOnClickListener {
            PopupMenu(this, menu).apply {
                this.menu.add(0, 1, 0, "Un jugador")
                this.menu.add(0, 2, 1, "Crear sala en línea")
                this.menu.add(0, 6, 1, "Unirme a una sala")
                this.menu.add(0, 4, 2, "Cambiar taco")
                this.menu.add(0, 5, 3, if (table.soundOn) "Sonido: activado" else "Sonido: apagado")
                this.menu.add(0, 3, 4, "↻ Actualizar")
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        1 -> {
                            room.leave()
                            table.restart()
                        }
                        2 -> room.create()
                        6 -> {
                            val input = EditText(this@MainActivity).apply {
                                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                                hint = "Código de 6 números"
                            }
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("Unirme a una sala")
                                .setView(input)
                                .setPositiveButton("Entrar") { _, _ -> room.join(input.text.toString().trim()) }
                                .setNegativeButton("Cancelar", null)
                                .show()
                        }
                        3 -> checkUpdate(true)
                        4 -> AlertDialog.Builder(this@MainActivity)
                            .setTitle("Elige tu taco")
                            .setSingleChoiceItems(table.cueNames, table.cueStyle) { d, which ->
                                table.cueStyle = which
                                d.dismiss()
                            }
                            .show()
                        5 -> table.soundOn = !table.soundOn
                    }
                    true
                }
                show()
            }
        }
        root.addView(buttons)
        // En horizontal los botones suben junto al marcador
        arrange = { wide ->
            (buttons.parent as LinearLayout).removeView(buttons)
            if (wide) header.addView(buttons, LinearLayout.LayoutParams(dp(300), -2))
            else root.addView(buttons, LinearLayout.LayoutParams(-1, -2))
        }
        arrange(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        setContentView(root)

        val filter = IntentFilter(installAction)
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(installReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(installReceiver, filter)
        // Al abrir el juego avisa solo si hay una version nueva
        checkUpdate(false)
    }

    override fun onDestroy() {
        online?.leave()
        unregisterReceiver(installReceiver)
        super.onDestroy()
    }

    private fun buildNumber(version: String) = version.substringAfterLast('.').toIntOrNull() ?: 0

    private fun checkUpdate(manual: Boolean) {
        if (manual) toast("Buscando actualizaciones...")
        thread {
            try {
                val link = URL("https://api.github.com/repos/luispccoloma-creator/TECNO-PC-BILLAR/releases/latest")
                val connection = link.openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 15000
                val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                val latest = json.getString("tag_name").removePrefix("v")
                val apk = json.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
                @Suppress("DEPRECATION")
                val installed = packageManager.getPackageInfo(packageName, 0).versionName ?: "0"
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    if (buildNumber(latest) > buildNumber(installed)) {
                        AlertDialog.Builder(this)
                            .setTitle("Hay una actualización")
                            .setMessage("Versión nueva: $latest\nTu versión: $installed")
                            .setPositiveButton("Actualizar") { _, _ -> downloadAndInstall(apk) }
                            .setNegativeButton("Más tarde", null)
                            .show()
                    } else if (manual) {
                        toast("Ya tienes la última versión ($installed)")
                    }
                }
            } catch (e: Exception) {
                if (manual) runOnUiThread { toast("No se pudo buscar. Revisa tu Internet.") }
            }
        }
    }

    private fun downloadAndInstall(apk: String) {
        if (!packageManager.canRequestPackageInstalls()) {
            toast("Activa el permiso y vuelve a tocar Actualizar")
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")))
            return
        }
        if (updating) return
        updating = true
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
        }
        val status = TextView(this).apply {
            text = "Conectando..."
            gravity = Gravity.CENTER
            textSize = 16f
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(16))
            addView(bar, LinearLayout.LayoutParams(-1, -2))
            addView(status)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Descargando actualización")
            .setView(panel)
            .setCancelable(false)
            .show()
        thread {
            try {
                val installer = packageManager.packageInstaller
                val id = installer.createSession(
                    PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL))
                installer.openSession(id).use { session ->
                    val connection = URL(apk).openConnection() as HttpURLConnection
                    connection.connectTimeout = 15000
                    connection.readTimeout = 30000
                    connection.inputStream.use { input ->
                        session.openWrite("update.apk", 0, -1).use { output ->
                            val total = connection.contentLengthLong
                            val buffer = ByteArray(64 * 1024)
                            var done = 0L
                            var shown = -1
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                output.write(buffer, 0, count)
                                done += count
                                if (total > 0) {
                                    val percent = (done * 100 / total).toInt()
                                    if (percent != shown) {
                                        shown = percent
                                        runOnUiThread {
                                            bar.isIndeterminate = false
                                            bar.progress = percent
                                            status.text = "$percent %  (${done / 1048576} de ${total / 1048576} MB)"
                                        }
                                    }
                                }
                            }
                            session.fsync(output)
                        }
                    }
                    var flags = PendingIntent.FLAG_UPDATE_CURRENT
                    if (Build.VERSION.SDK_INT >= 31) flags = flags or PendingIntent.FLAG_MUTABLE
                    val result = PendingIntent.getBroadcast(this, id,
                        Intent(installAction).setPackage(packageName), flags)
                    session.commit(result.intentSender)
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Falló la descarga. Inténtalo otra vez.") }
            } finally {
                updating = false
                runOnUiThread { if (!isFinishing && !isDestroyed) dialog.dismiss() }
            }
        }
    }
}
