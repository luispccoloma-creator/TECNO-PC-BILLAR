package com.tecnopc.billar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.min

// La mesa mide 500 x 1000 unidades y se adapta a la pantalla
private const val W = 500f
private const val H = 1000f
private const val R = 14f
private const val POCKET = 30f
private const val MAX_PULL = 500f
private const val BAR = 70f // espacio de la barra de fuerza
private const val MAX_SPEED = 2400f

class Ball(val number: Int, var x: Float, var y: Float) {
    var vx = 0f
    var vy = 0f
    var inPocket = false
}

class PoolView(context: Context, private val onChange: (Int, Int, Boolean) -> Unit) : View(context) {
    private val balls = mutableListOf<Ball>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var scale = 1f
    private var land = false
    private var panelScale = 1f
    private var panelX = 0f
    private var panelY = 0f
    // Efecto: punto donde el taco golpea la bola blanca (-1 a 1)
    var spinX = 0f
        private set
    var spinY = 0f // positivo = arriba
        private set
    private var spinning = false
    private var picking = false // bola de efecto grande abierta
    private var pickTouch = false
    private var side = 0f
    private var follow = 0f
    // Conexion con el juego en linea
    var canPlay: () -> Boolean = { true }
    var onShot: (Float, Float) -> Unit = { _, _ -> }
    var onStop: (Int, Boolean) -> Unit = { _, _ -> }
    private var remote = false
    private var pending: String? = null
    private var leftBefore = 15
    private val prefs = context.getSharedPreferences("billar", Context.MODE_PRIVATE)
    private val sonido = Sonido().apply { activo = prefs.getBoolean("sonido", true) }
    private var lastClack = 0L
    private var touchAngle = 0f

    // Colores de cada taco: cana, empunadura, adorno
    val cueNames = arrayOf("Arce clásico", "Ébano y oro", "Carbono profesional", "Rubí", "Zafiro")
    private val cueStyles = arrayOf(
        intArrayOf(0xFFE6C48C.toInt(), 0xFF3A1A0A.toInt(), 0xFFF5EBD2.toInt()),
        intArrayOf(0xFFD9B275.toInt(), 0xFF121010.toInt(), 0xFFD4AF37.toInt()),
        intArrayOf(0xFF3C3F45.toInt(), 0xFF17181B.toInt(), 0xFFC8CDD6.toInt()),
        intArrayOf(0xFFEBCB98.toInt(), 0xFF8E0F24.toInt(), 0xFFEFEFEF.toInt()),
        intArrayOf(0xFFEBCB98.toInt(), 0xFF0E2C78.toInt(), 0xFF9FD8FF.toInt()))
    var cueStyle = prefs.getInt("taco", 0).coerceIn(0, 4)
        set(value) {
            field = value
            prefs.edit().putInt("taco", value).apply()
            invalidate()
        }
    var soundOn: Boolean
        get() = sonido.activo
        set(value) {
            sonido.activo = value
            prefs.edit().putBoolean("sonido", value).apply()
        }

    override fun onDetachedFromWindow() {
        sonido.liberar()
        super.onDetachedFromWindow()
    }
    private var offX = 0f
    private var offY = 0f
    private var shots = 0
    private var moving = false
    private var last = 0L

    // Apuntar en la mesa y dar fuerza con la barra del costado
    private var aimX = 0f
    private var aimY = -1f
    private var power = 0f
    private var charging = false
    private var chargeStart = 0f
    private var saved: List<Triple<Float, Float, Boolean>>? = null
    private var savedShots = 0

    private val pockets = listOf(
        0f to 0f, W to 0f, 0f to H / 2, W to H / 2, 0f to H, W to H)

    private val colors = intArrayOf(
        Color.WHITE, Color.rgb(250, 204, 21), Color.rgb(37, 99, 235), Color.rgb(220, 38, 38),
        Color.rgb(126, 34, 206), Color.rgb(249, 115, 22), Color.rgb(22, 163, 74),
        Color.rgb(136, 19, 55), Color.BLACK)

    init { restart() }

    fun restart() {
        balls.clear()
        balls.add(Ball(0, W / 2, H * 0.75f))
        val order = intArrayOf(1, 9, 2, 10, 8, 3, 11, 7, 14, 4, 5, 13, 15, 6, 12)
        var n = 0
        for (row in 0 until 5) for (i in 0..row) {
            balls.add(Ball(order[n++],
                W / 2 + (i - row / 2f) * (2 * R + 0.5f),
                H * 0.28f - row * (R * 1.74f)))
        }
        shots = 0
        spinX = 0f
        spinY = 0f
        moving = false
        pending = null
        charging = false
        power = 0f
        aimX = 0f
        aimY = -1f
        saved = null
        report()
        invalidate()
    }

    fun remaining() = balls.count { it.number != 0 && !it.inPocket }

    private fun report() = onChange(shots, remaining(), remaining() == 0)

    fun refresh() {
        report()
        invalidate()
    }

    fun state() = balls.joinToString(";") { "${it.x},${it.y},${it.inPocket}" }

    // Si las bolas aun se mueven, se aplica al terminar
    fun load(data: String) {
        if (moving) {
            pending = data
            return
        }
        pending = null
        data.split(";").forEachIndexed { i, item ->
            val p = item.split(",")
            balls[i].x = p[0].toFloat()
            balls[i].y = p[1].toFloat()
            balls[i].inPocket = p[2].toBoolean()
            balls[i].vx = 0f
            balls[i].vy = 0f
        }
        saved = null
        refresh()
    }

    fun remoteShot(vx: Float, vy: Float, ex: Float, ey: Float) {
        side = ex
        follow = ey
        moving = false
        pending?.let { load(it) }
        remote = true
        balls[0].vx = vx
        balls[0].vy = vy
        sonido.tocar(sonido.taco)
        moving = true
        last = System.nanoTime()
        invalidate()
    }

    // Devuelve las bolas a donde estaban antes del ultimo tiro
    fun repeatShot(): Boolean {
        val before = saved ?: return false
        if (moving) return false
        balls.forEachIndexed { i, b ->
            b.x = before[i].first
            b.y = before[i].second
            b.inPocket = before[i].third
            b.vx = 0f
            b.vy = 0f
        }
        shots = savedShots
        saved = null
        report()
        invalidate()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        land = w > h
        if (land) {
            // Mesa acostada y controles mas pequenos a la derecha
            scale = min(w / (H + 140), h / (W + 80))
            offX = (w - (H + 60) * scale) / 2
            offY = (h - W * scale) / 2
            panelScale = 0.78f
            panelX = H + 44 - (W + 40) * panelScale
            panelY = W / 2 - 585 * panelScale
        } else {
            scale = min(w / (W + 80 + BAR), h / (H + 80))
            offX = (w - (W + BAR) * scale) / 2
            offY = (h - H * scale) / 2
            panelScale = 1f
            panelX = 0f
            panelY = 0f
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (moving || remaining() == 0 || !canPlay()) return true
        if (picking) {
            pickSpin(e)
            return true
        }
        val sx = (e.x - offX) / scale
        val sy = (e.y - offY) / scale
        // Posicion en la mesa y en los controles
        val x = if (land) W - sy else sx
        val y = if (land) sx else sy
        val u = (sx - panelX) / panelScale
        val v = (sy - panelY) / panelScale
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                spinning = hypot(u - (W + 75), v - H * 0.88f) < 55f
                if (spinning) {
                    picking = true
                    pickTouch = false
                    charging = false
                    invalidate()
                    return true
                }
                charging = !spinning && u > W + 36
                chargeStart = v
                // Tocar no mueve el taco: solo guarda donde esta el dedo
                touchAngle = angle(x, y)
            }
            MotionEvent.ACTION_MOVE -> {
                if (charging) {
                    power = ((v - chargeStart) / MAX_PULL).coerceIn(0f, 1f)
                } else {
                    turn(x, y)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (charging && power > 0.04f) shoot()
                charging = false
                power = 0f
            }
            MotionEvent.ACTION_CANCEL -> {
                charging = false
                power = 0f
            }
        }
        invalidate()
        return true
    }

    // Radio de la bola grande, segun el tamano de la pantalla
    private fun pickRadius() = min(width, height) * 0.3f

    private fun pickSpin(e: MotionEvent) {
        if (e.action == MotionEvent.ACTION_DOWN) pickTouch = true
        // Ignora el mismo toque que abrio la bola grande
        if (!pickTouch) return
        val r = pickRadius()
        var dx = (e.x - width / 2f) / r
        var dy = (height / 2f - e.y) / r
        val d = hypot(dx, dy)
        if (d <= 1.4f && e.action != MotionEvent.ACTION_CANCEL) {
            if (d > 1f) {
                dx /= d
                dy /= d
            }
            // Cerca del centro se queda sin efecto
            spinX = if (d < 0.2f) 0f else dx
            spinY = if (d < 0.2f) 0f else dy
        }
        if (e.action == MotionEvent.ACTION_UP || e.action == MotionEvent.ACTION_CANCEL) picking = false
        invalidate()
    }

    private fun drawPicker(canvas: Canvas) {
        val x = width / 2f
        val y = height / 2f
        val r = pickRadius()
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(170, 0, 0, 0)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.color = Color.WHITE
        canvas.drawCircle(x, y, r, paint)
        paint.color = Color.argb(70, 0, 0, 0)
        canvas.drawRect(x - r, y - 2, x + r, y + 2, paint)
        canvas.drawRect(x - 2, y - r, x + 2, y + r, paint)
        paint.color = Color.rgb(220, 30, 40)
        canvas.drawCircle(x + spinX * r * 0.76f, y - spinY * r * 0.76f, r * 0.14f, paint)
        paint.color = Color.WHITE
        paint.textSize = r * 0.18f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("Toca donde golpear la bola", x, y - r * 1.3f, paint)
    }

    // Angulo del dedo alrededor de la bola blanca
    private fun angle(x: Float, y: Float) = atan2(y - balls[0].y, x - balls[0].x)

    // Al arrastrar, el taco gira poco a poco desde donde estaba
    private fun turn(x: Float, y: Float) {
        val now = angle(x, y)
        var delta = now - touchAngle
        if (delta > PI) delta -= (2 * PI).toFloat()
        if (delta < -PI) delta += (2 * PI).toFloat()
        touchAngle = now
        val new = atan2(aimY, aimX) + delta * 0.5f
        aimX = cos(new)
        aimY = sin(new)
    }

    private fun shoot() {
        remote = false
        side = spinX
        follow = spinY
        leftBefore = remaining()
        saved = balls.map { Triple(it.x, it.y, it.inPocket) }
        savedShots = shots
        balls[0].vx = aimX * power * MAX_SPEED
        balls[0].vy = aimY * power * MAX_SPEED
        shots++
        sonido.tocar(sonido.taco, 0.2f + power * 0.4f)
        moving = true
        last = System.nanoTime()
        report()
        onShot(balls[0].vx, balls[0].vy)
        spinX = 0f
        spinY = 0f
    }

    private fun step(dt: Float) {
        for (b in balls) {
            if (b.inPocket) continue
            b.x += b.vx * dt
            b.y += b.vy * dt

            if (pockets.any { hypot(b.x - it.first, b.y - it.second) < POCKET }) {
                b.inPocket = true
                sonido.tocar(sonido.tronera, 0.5f)
                b.vx = 0f
                b.vy = 0f
                continue
            }
            // Rebote en las bandas
            val wallX = if (b.x < R) 1f else if (b.x > W - R) -1f else 0f
            val wallY = if (b.y < R) 1f else if (b.y > H - R) -1f else 0f
            if (b.x < R) { b.x = R; b.vx = -b.vx * 0.88f }
            if (b.x > W - R) { b.x = W - R; b.vx = -b.vx * 0.88f }
            if (b.y < R) { b.y = R; b.vy = -b.vy * 0.88f }
            if (b.y > H - R) { b.y = H - R; b.vy = -b.vy * 0.88f }

            // El efecto lateral desvia la blanca al tocar la banda
            if (b.number == 0 && (wallX != 0f || wallY != 0f)) {
                val s = hypot(b.vx, b.vy)
                b.vx += wallY * side * s * 0.35f
                b.vy -= wallX * side * s * 0.35f
                side *= 0.6f
            }

            // Rozamiento del pano
            val speed = hypot(b.vx, b.vy)
            if (speed > 0f) {
                val new = maxOf(0f, speed - (90f + speed * 0.55f) * dt)
                b.vx *= new / speed
                b.vy *= new / speed
            }
        }
        // Choques entre bolas
        for (i in balls.indices) for (j in i + 1 until balls.size) {
            val a = balls[i]
            val b = balls[j]
            if (a.inPocket || b.inPocket) continue
            val dx = b.x - a.x
            val dy = b.y - a.y
            val d = hypot(dx, dy)
            if (d >= 2 * R || d == 0f) continue
            val nx = dx / d
            val ny = dy / d
            val overlap = (2 * R - d) / 2
            a.x -= nx * overlap
            a.y -= ny * overlap
            b.x += nx * overlap
            b.y += ny * overlap
            val hit = (a.vx - b.vx) * nx + (a.vy - b.vy) * ny
            if (hit > 0) {
                val beforeX = a.vx
                val beforeY = a.vy
                val now = System.currentTimeMillis()
                if (hit > 40f && now - lastClack > 45) {
                    lastClack = now
                    sonido.tocar(sonido.bola, hit / 2000f)
                }
                val push = hit * 0.97f
                a.vx -= push * nx
                a.vy -= push * ny
                b.vx += push * nx
                b.vy += push * ny
                // Arriba: la blanca sigue. Abajo: regresa
                if (i == 0 && follow != 0f) {
                    a.vx += beforeX * follow * 0.45f
                    a.vy += beforeY * follow * 0.45f
                    follow = 0f
                }
            }
        }
    }

    // Si la blanca cae, vuelve a un lugar libre
    private fun returnCueBall() {
        val cue = balls[0]
        cue.x = W / 2
        cue.y = H * 0.75f
        while (balls.drop(1).any { !it.inPocket && hypot(it.x - cue.x, it.y - cue.y) < 2 * R }) {
            cue.y += 3f
            if (cue.y > H - R) cue.y = R
        }
        cue.inPocket = false
    }

    private fun update() {
        val now = System.nanoTime()
        val dt = min((now - last) / 1_000_000_000f, 0.033f)
        last = now
        for (i in 0 until 8) step(dt / 8)
        if (balls.none { !it.inPocket && hypot(it.vx, it.vy) > 2f }) {
            moving = false
            balls.forEach { it.vx = 0f; it.vy = 0f }
            // Penalidad: un tiro extra si cae la blanca
            val cueIn = balls[0].inPocket
            if (cueIn) {
                shots++
                returnCueBall()
            }
            report()
            if (!remote) onStop(leftBefore - remaining(), cueIn)
            pending?.let { load(it) }
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (moving) update()
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)

        canvas.save()
        if (land) {
            canvas.translate(0f, W)
            canvas.rotate(-90f)
        }
        drawTable(canvas)
        balls.filter { !it.inPocket }.forEach {
            canvas.save()
            if (land) canvas.rotate(90f, it.x, it.y)
            drawBall(canvas, it)
            canvas.restore()
        }
        if (!moving && remaining() > 0 && canPlay()) drawAim(canvas)
        canvas.restore()

        canvas.translate(panelX, panelY)
        canvas.scale(panelScale, panelScale)
        drawPowerBar(canvas)
        drawSpin(canvas)

        canvas.restore()
        if (picking) drawPicker(canvas)
        if (moving) postInvalidateOnAnimation()
    }

    private fun rounded(canvas: Canvas, l: Float, t: Float, r: Float, b: Float, round: Float, color: Int) {
        paint.color = color
        canvas.drawRoundRect(RectF(l, t, r, b), round, round, paint)
    }

    // Banda de goma con los extremos en angulo
    private fun cushion(canvas: Canvas, vararg p: Float) {
        val path = Path()
        path.moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) path.lineTo(p[i], p[i + 1])
        path.close()
        paint.color = Color.rgb(8, 92, 140)
        canvas.drawPath(path, paint)
    }

    private fun drawTable(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        // Marco de madera con brillo
        paint.shader = LinearGradient(-38f, 0f, W + 38, H,
            intArrayOf(Color.rgb(120, 62, 28), Color.rgb(64, 28, 12), Color.rgb(128, 68, 30)),
            null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(RectF(-38f, -38f, W + 38, H + 38), 40f, 40f, paint)
        // Pano azul de torneo con luz al centro
        paint.shader = RadialGradient(W / 2, H / 2, H * 0.62f,
            Color.rgb(30, 148, 205), Color.rgb(10, 92, 145), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, W, H, paint)
        paint.shader = null

        cushion(canvas, 24f, 0f, W - 24, 0f, W - 34, 9f, 34f, 9f)
        cushion(canvas, 24f, H, W - 24, H, W - 34, H - 9, 34f, H - 9)
        for ((a, b) in listOf(24f to H / 2 - 24, H / 2 + 24 to H - 24)) {
            cushion(canvas, 0f, a, 9f, a + 10, 9f, b - 10, 0f, b)
            cushion(canvas, W, a, W - 9, a + 10, W - 9, b - 10, W, b)
        }

        // Marcas de punteria en el marco
        paint.color = Color.rgb(240, 232, 205)
        for (i in 1..3) {
            canvas.drawCircle(W * i / 4, -20f, 3.5f, paint)
            canvas.drawCircle(W * i / 4, H + 20, 3.5f, paint)
        }
        for (i in intArrayOf(1, 2, 3, 5, 6, 7)) {
            canvas.drawCircle(-20f, H * i / 8, 3.5f, paint)
            canvas.drawCircle(W + 20, H * i / 8, 3.5f, paint)
        }
        // Linea de salida
        paint.color = Color.argb(90, 255, 255, 255)
        canvas.drawRect(9f, H * 0.75f, W - 9, H * 0.75f + 2, paint)

        // Troneras con aro metalico
        for ((x, y) in pockets) {
            paint.color = Color.rgb(196, 164, 92)
            canvas.drawCircle(x, y, POCKET + 4, paint)
            paint.color = Color.rgb(5, 5, 5)
            canvas.drawCircle(x, y, POCKET, paint)
        }
    }

    private fun drawBall(canvas: Canvas, b: Ball) {
        val color = colors[if (b.number > 8) b.number - 8 else b.number]
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(80, 0, 0, 0)
        canvas.drawCircle(b.x + 3, b.y + 5, R, paint)
        // Las bolas 9 a 15 son rayadas
        paint.color = if (b.number > 8) Color.WHITE else color
        canvas.drawCircle(b.x, b.y, R, paint)
        if (b.number > 8) {
            paint.color = color
            canvas.drawRoundRect(RectF(b.x - R + 1, b.y - 8, b.x + R - 1, b.y + 8), 5f, 5f, paint)
        }
        if (b.number != 0) {
            paint.color = Color.WHITE
            canvas.drawCircle(b.x, b.y, 7f, paint)
            paint.color = Color.BLACK
            paint.textSize = 10f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(b.number.toString(), b.x, b.y + 3.5f, paint)
        }
        // Reflejo de luz
        paint.color = Color.argb(150, 255, 255, 255)
        canvas.drawCircle(b.x - 5, b.y - 6, 3f, paint)
    }

    // Camino de la bola golpeada: dorado, o verde si va a una tronera
    private fun drawTargetPath(canvas: Canvas, target: Ball, hitX: Float, hitY: Float) {
        val d = hypot(target.x - hitX, target.y - hitY)
        if (d == 0f) return
        val dx = (target.x - hitX) / d
        val dy = (target.y - hitY) / d
        var x = target.x
        var y = target.y
        var pocket: Pair<Float, Float>? = null
        var t = 0f
        while (t < H * 1.2f) {
            x = target.x + dx * t
            y = target.y + dy * t
            pocket = pockets.firstOrNull { hypot(x - it.first, y - it.second) < POCKET }
            if (pocket != null || x < R || x > W - R || y < R || y > H - R) break
            if (balls.drop(1).any { it !== target && !it.inPocket && hypot(it.x - x, it.y - y) < 2 * R }) break
            t += 1f
        }
        val color = if (pocket != null) Color.rgb(57, 255, 110) else Color.rgb(255, 200, 40)
        val endX = pocket?.first ?: x
        val endY = pocket?.second ?: y

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        // Resplandor suave y linea brillante encima
        paint.color = color
        paint.alpha = 80
        paint.strokeWidth = 11f
        canvas.drawLine(target.x, target.y, endX, endY, paint)
        paint.alpha = 255
        paint.strokeWidth = 4f
        canvas.drawLine(target.x, target.y, endX, endY, paint)
        canvas.drawCircle(target.x, target.y, R + 4, paint)
        if (pocket != null) canvas.drawCircle(endX, endY, POCKET + 8, paint)

        // Deja el pincel como estaba para la linea blanca
        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeWidth = 2f
        paint.color = Color.argb(220, 255, 255, 255)
    }

    // Guia de tiro y taco
    private fun drawAim(canvas: Canvas) {
        val cue = balls[0]
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = Color.argb(220, 255, 255, 255)
        var t = R
        while (t < H * 1.2f) {
            val x = cue.x + aimX * t
            val y = cue.y + aimY * t
            if (x < R || x > W - R || y < R || y > H - R) break
            val target = balls.drop(1).firstOrNull {
                !it.inPocket && hypot(it.x - x, it.y - y) < 2 * R
            }
            if (target != null) {
                canvas.drawCircle(x, y, R, paint)
                drawTargetPath(canvas, target, x, y)
                break
            }
            t += 1f
        }
        canvas.drawLine(cue.x + aimX * R, cue.y + aimY * R, cue.x + aimX * t, cue.y + aimY * t, paint)

        // Taco grande que se afina hacia la punta
        val back = R + 8 + power * 80
        val length = 520f
        val style = cueStyles[cueStyle]
        fun width(d: Float) = 6f + 12f * d / length
        fun part(from: Float, to: Float, color: Int) {
            val path = Path()
            fun point(d: Float, side: Float, first: Boolean) {
                val x = cue.x - aimX * (back + d) - aimY * side * width(d) / 2
                val y = cue.y - aimY * (back + d) + aimX * side * width(d) / 2
                if (first) path.moveTo(x, y) else path.lineTo(x, y)
            }
            point(from, 1f, true)
            point(to, 1f, false)
            point(to, -1f, false)
            point(from, -1f, false)
            path.close()
            paint.style = Paint.Style.FILL
            paint.color = color
            canvas.drawPath(path, paint)
        }
        part(0f, 7f, 0xFF3C8CDC.toInt())      // tiza
        part(7f, 22f, 0xFFF4EFE2.toInt())     // casquillo
        part(22f, 300f, style[0])             // cana
        part(300f, 312f, style[2])
        part(312f, 390f, style[1])
        part(390f, 400f, style[2])
        part(400f, 480f, 0xFF222222.toInt())  // agarre
        part(480f, 490f, style[2])
        part(490f, length, style[1])

        // Brillo a lo largo del taco
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f
        paint.color = Color.argb(110, 255, 255, 255)
        canvas.drawLine(cue.x - aimX * (back + 22), cue.y - aimY * (back + 22),
            cue.x - aimX * (back + length), cue.y - aimY * (back + length), paint)
        paint.style = Paint.Style.FILL
    }

    // Bola pequena para elegir el efecto
    private fun drawSpin(canvas: Canvas) {
        val x = W + 75
        val y = H * 0.88f
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawCircle(x, y, 34f, paint)
        paint.color = Color.argb(70, 0, 0, 0)
        canvas.drawRect(x - 34, y - 1, x + 34, y + 1, paint)
        canvas.drawRect(x - 1, y - 34, x + 1, y + 34, paint)
        paint.color = Color.rgb(220, 30, 40)
        canvas.drawCircle(x + spinX * 26, y - spinY * 26, 8f, paint)
        paint.color = Color.WHITE
        paint.textSize = 20f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("Efecto", x, y - 46, paint)
        val name = when {
            spinY > 0.3f -> "Arriba"
            spinY < -0.3f -> "Abajo"
            spinX > 0.3f -> "Derecha"
            spinX < -0.3f -> "Izquierda"
            else -> "Centro"
        }
        canvas.drawText(name, x, y + 60, paint)
    }

    // Barra de fuerza: se jala hacia abajo y se suelta
    private fun drawPowerBar(canvas: Canvas) {
        val left = W + 52
        val top = H / 2 - MAX_PULL / 2
        val bottom = top + MAX_PULL
        paint.style = Paint.Style.FILL
        rounded(canvas, left, top, left + 46, bottom, 23f, Color.rgb(35, 45, 55))
        paint.color = Color.rgb((255 * min(1f, power * 2)).toInt(),
            (255 * min(1f, 2 - power * 2)).toInt(), 40)
        canvas.drawRoundRect(RectF(left + 8, top + 8, left + 38,
            top + 8 + (MAX_PULL - 16) * power), 15f, 15f, paint)
        val knob = top + 23 + (MAX_PULL - 46) * power
        paint.color = Color.WHITE
        canvas.drawCircle(left + 23, knob, 19f, paint)
        paint.textSize = 22f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText("Fuerza", left + 23, top - 14, paint)
        canvas.drawText("${(power * 100).toInt()} %", left + 23, bottom + 30, paint)
    }
}
