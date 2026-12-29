package com.tecnopc.billar

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.min

// La mesa mide 500 x 1000 unidades y se adapta a la pantalla
private const val W = 500f
private const val H = 1000f
private const val R = 14f
private const val POCKET = 30f
private const val MAX_PULL = 250f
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

    // Arrastre del dedo para apuntar
    private var aiming = false
    private var startX = 0f
    private var startY = 0f
    private var pullX = 0f
    private var pullY = 0f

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
        aiming = false
        report()
        invalidate()
    }

    private fun remaining() = balls.count { it.number != 0 && !it.inPocket }

    private fun report() = onChange(shots, remaining(), remaining() == 0)

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        val border = 40f
        scale = min(w / (W + border * 2), h / (H + border * 2))
        offX = (w - W * scale) / 2
        offY = (h - H * scale) / 2
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (moving || remaining() == 0) return true
        val x = (e.x - offX) / scale
        val y = (e.y - offY) / scale
        when (e.action) {
            MotionEvent.ACTION_DOWN -> {
                aiming = true
                startX = x
                startY = y
                pullX = 0f
                pullY = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                pullX = x - startX
                pullY = y - startY
            }
            MotionEvent.ACTION_UP -> {
                val pull = hypot(pullX, pullY)
                // Un toque corto no dispara
                if (aiming && pull > 15f) {
                    val speed = min(pull, MAX_PULL) / MAX_PULL * MAX_SPEED
                    balls[0].vx = -pullX / pull * speed
                    balls[0].vy = -pullY / pull * speed
                    shots++
                    moving = true
                    last = System.nanoTime()
                    report()
                }
                aiming = false
            }
            MotionEvent.ACTION_CANCEL -> aiming = false
        }
        invalidate()
        return true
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

        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(92, 52, 22)
        canvas.drawRoundRect(RectF(-38f, -38f, W + 38, H + 38), 34f, 34f, paint)
        paint.color = Color.rgb(12, 110, 62)
        canvas.drawRect(0f, 0f, W, H, paint)
        paint.color = Color.BLACK
        pockets.forEach { canvas.drawCircle(it.first, it.second, POCKET, paint) }

        balls.filter { !it.inPocket }.forEach { drawBall(canvas, it) }
        if (aiming && hypot(pullX, pullY) > 15f) drawAim(canvas)

        canvas.restore()
        if (moving) postInvalidateOnAnimation()
    }

    private fun drawBall(canvas: Canvas, b: Ball) {
        val color = colors[if (b.number > 8) b.number - 8 else b.number]
        paint.style = Paint.Style.FILL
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
    }

    // Guia de tiro, taco y barra de fuerza
    private fun drawAim(canvas: Canvas) {
        val cue = balls[0]
        val pull = hypot(pullX, pullY)
        val dx = -pullX / pull
        val dy = -pullY / pull
        val power = min(pull, MAX_PULL) / MAX_PULL

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f
        paint.color = Color.argb(200, 255, 255, 255)
        var t = R
        while (t < H) {
            val x = cue.x + dx * t
            val y = cue.y + dy * t
            if (x < R || x > W - R || y < R || y > H - R) break
            if (balls.drop(1).any { !it.inPocket && hypot(it.x - x, it.y - y) < 2 * R }) {
                canvas.drawCircle(x, y, R, paint)
                break
            }
            t += 4f
        }
        canvas.drawLine(cue.x + dx * R, cue.y + dy * R, cue.x + dx * t, cue.y + dy * t, paint)

        paint.strokeWidth = 8f
        paint.color = Color.rgb(222, 184, 135)
        val back = R + 8 + power * 60
        canvas.drawLine(cue.x - dx * back, cue.y - dy * back,
            cue.x - dx * (back + 260), cue.y - dy * (back + 260), paint)

        paint.style = Paint.Style.FILL
        paint.color = Color.rgb((255 * power).toInt(), (255 * (1 - power)).toInt(), 40)
        canvas.drawRect(W + 12, H - H * power, W + 28, H, paint)
    }
}
