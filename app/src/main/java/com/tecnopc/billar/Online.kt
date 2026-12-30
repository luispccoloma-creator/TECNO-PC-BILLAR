package com.tecnopc.billar

import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import org.json.JSONObject

private const val BASE = "https://tecnopc-billar-default-rtdb.firebaseio.com/salas/"

// Salas de 2 a 4 jugadores que juegan por turnos
class Online(private val table: PoolView, private val toast: (String) -> Unit) {
    var code: String? = null
        private set
    private var me = 0
    private var players = 1
    private var turn = 0
    private var seq = 0L
    private val points = IntArray(4)
    private val main = Handler(Looper.getMainLooper())
    private val net = Executors.newSingleThreadExecutor()
    private var reading = false

    private val poll = object : Runnable {
        override fun run() {
            val room = code ?: return
            if (!reading) {
                reading = true
                net.execute {
                    val text = try { http("GET", room) } catch (e: Exception) { null }
                    main.post {
                        reading = false
                        if (code == room && text != null && text != "null") receive(JSONObject(text))
                    }
                }
            }
            main.postDelayed(this, 1000)
        }
    }

    init {
        table.canPlay = { code == null || (players > 1 && turn == me) }
        table.onShot = { vx, vy ->
            if (code != null) send(JSONObject().put("t", "tiro")
                .put("vx", vx.toDouble()).put("vy", vy.toDouble())
                .put("ex", table.spinX.toDouble()).put("ey", table.spinY.toDouble()))
        }
        table.onStop = { potted, cueIn ->
            if (code != null) {
                points[me] += potted * 10
                if (potted == 0 || cueIn) turn = (me + 1) % players
                sendState()
                table.refresh()
            }
        }
    }

    private fun http(method: String, path: String, body: String? = null,
                     match: String? = null, etag: Array<String?>? = null): String {
        val c = URL("$BASE$path.json").openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 10000
        c.requestMethod = method
        if (etag != null) c.setRequestProperty("X-Firebase-ETag", "true")
        if (match != null) c.setRequestProperty("if-match", match)
        if (body != null) {
            c.doOutput = true
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        val text = c.inputStream.bufferedReader().use { it.readText() }
        etag?.set(0, c.getHeaderField("ETag"))
        return text
    }

    private fun task(work: () -> Unit) = net.execute {
        try { work() } catch (e: Exception) {
            main.post { toast("Problema de conexión. Revisa tu Internet.") }
        }
    }

    private fun send(data: JSONObject) {
        val room = code ?: return
        data.put("seq", ++seq).put("por", me)
        task { http("PUT", "$room/juego", data.toString()) }
    }

    private fun sendState() = send(JSONObject().put("t", "fin")
        .put("bolas", table.state()).put("turno", turn)
        .put("puntos", points.joinToString(",")))

    private fun enter(room: String, player: Int) {
        leave()
        table.restart()
        code = room
        me = player
        players = player + 1
        table.refresh()
        main.post(poll)
    }

    fun create() = task {
        val room = (100000..999999).random().toString()
        if (http("GET", room) != "null") throw Exception()
        http("PUT", room, "{\"n\":1}")
        main.post { enter(room, 0) }
    }

    fun join(room: String) = task {
        if (!room.matches(Regex("[0-9]{6}"))) {
            main.post { toast("El código tiene 6 números") }
        } else {
            val tag = arrayOfNulls<String>(1)
            val n = http("GET", "$room/n", etag = tag).toIntOrNull()
            val problem = when {
                n == null -> "Esa sala no existe"
                n >= 4 -> "La sala está llena"
                http("GET", "$room/juego") != "null" -> "La partida ya empezó"
                else -> null
            }
            if (problem != null || n == null) {
                main.post { toast(problem ?: "No se pudo entrar") }
            } else {
                // Solo se guarda si nadie mas entro al mismo tiempo
                http("PUT", "$room/n", "${n + 1}", match = tag[0])
                main.post { enter(room, n) }
            }
        }
    }

    private fun receive(room: JSONObject) {
        val n = room.optInt("n", players)
        if (n != players) {
            players = n
            table.refresh()
        }
        val g = room.optJSONObject("juego") ?: return
        if (g.getLong("seq") <= seq) return
        seq = g.getLong("seq")
        if (g.getInt("por") == me) return
        if (g.getString("t") == "tiro") {
            table.remoteShot(g.getDouble("vx").toFloat(), g.getDouble("vy").toFloat(),
                g.optDouble("ex", 0.0).toFloat(), g.optDouble("ey", 0.0).toFloat())
        } else {
            turn = g.getInt("turno")
            g.getString("puntos").split(",").forEachIndexed { i, p -> points[i] = p.toInt() }
            table.load(g.getString("bolas"))
        }
    }

    fun newGame() {
        if (me != 0) {
            toast("Solo quien creó la sala puede reiniciar")
            return
        }
        points.fill(0)
        turn = 0
        table.restart()
        sendState()
    }

    fun leave() {
        code = null
        main.removeCallbacks(poll)
        points.fill(0)
        turn = 0
        seq = 0
    }

    fun status(left: Int): String {
        val list = (0 until players).joinToString("   ") { "J${it + 1}: ${points[it]}" }
        val info = when {
            players < 2 -> "Esperando jugadores..."
            left == 0 -> "¡Fin! Mayor puntaje: ${points.take(players).maxOrNull()}"
            turn == me -> "TU TURNO"
            else -> "Turno de J${turn + 1}"
        }
        return "Sala $code   Eres J${me + 1}\n$info\n$list"
    }
}
