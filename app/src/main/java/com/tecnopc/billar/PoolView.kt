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
import kotlin.math.hypot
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
        moving = false
        charging = false
        power = 0f
        aimX = 0f
        aimY = -1f
        saved = null
        report()
        invalidate()
    }

    private fun remaining() = balls.count { it.number != 0 && !it.inPocket }

    private fun report() = onChange(shots, remaining(), remaining() == 0)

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
        val border = 40f
        scale = min(w / (W + border * 2 + BAR), h / (H + border * 2))
        offX = (w - (W + BAR) * scale) / 2
        offY = (h - H * scale) / 2
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (moving || remaining() == 0) return true
        val x = (e.x - offX) / scale
        val y = (e.y - offY) / scale
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                charging = x > W + 36
                chargeStart = y
                if (!charging) aim(x, y)
            }
            MotionEvent.ACTION_MOVE -> {
                if (charging) {
                    power = ((y - chargeStart) / MAX_PULL).coerceIn(0f, 1f)
                } else {
                    aim(x, y)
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

    private fun aim(x: Float, y: Float) {
        val dx = x - balls[0].x
        val dy = y - balls[0].y
        val d = hypot(dx, dy)
        if (d > 1f) {
            aimX = dx / d
            aimY = dy / d
        }
    }

    private fun shoot() {
        saved = balls.map { Triple(it.x, it.y, it.inPocket) }
        savedShots = shots
        balls[0].vx = aimX * power * MAX_SPEED
        balls[0].vy = aimY * power * MAX_SPEED
        shots++
        moving = true
        last = System.nanoTime()
        report()
    }

    private fun step(dt: Float) {
        for (b in balls) {
            if (b.inPocket) continue
            b.x += b.vx * dt
            b.y += b.vy * dt

            if (pockets.any { hypot(b.x - it.first, b.y - it.second) < POCKET }) {
                b.inPocket = true
                b.vx = 0f
                b.vy = 0f
                continue
            }
            // Rebote en las bandas
            if (b.x < R) { b.x = R; b.vx = -b.vx * 0.88f }
            if (b.x > W - R) { b.x = W - R; b.vx = -b.vx * 0.88f }
            if (b.y < R) { b.y = R; b.vy = -b.vy * 0.88f }
            if (b.y > H - R) { b.y = H - R; b.vy = -b.vy * 0.88f }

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
                val push = hit * 0.97f
                a.vx -= push * nx
                a.vy -= push * ny
                b.vx += push * nx
                b.vy += push * ny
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
            if (balls[0].inPocket) {
                shots++
                returnCueBall()
            }
            report()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (moving) update()
        canvas.save()
        canvas.translate(offX, offY)
        canvas.scale(scale, scale)

        drawTable(canvas)
        balls.filter { !it.inPocket }.forEach { drawBall(canvas, it) }
        if (!moving && remaining() > 0) drawAim(canvas)
        drawPowerBar(canvas)

        canvas.restore()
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
            if (balls.drop(1).any { !it.inPocket && hypot(it.x - x, it.y - y) < 2 * R }) {
                canvas.drawCircle(x, y, R, paint)
                break
            }
            t += 4f
        }
        canvas.drawLine(cue.x + aimX * R, cue.y + aimY * R, cue.x + aimX * t, cue.y + aimY * t, paint)

        val back = R + 8 + power * 80
        fun part(from: Float, to: Float, width: Float, color: Int) {
            paint.strokeWidth = width
            paint.color = color
            canvas.drawLine(cue.x - aimX * from, cue.y - aimY * from,
                cue.x - aimX * to, cue.y - aimY * to, paint)
        }
        part(back, back + 10, 6f, Color.rgb(60, 140, 220))
        part(back + 10, back + 190, 7f, Color.rgb(226, 190, 135))
        part(back + 190, back + 290, 9f, Color.rgb(45, 20, 10))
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
