package com.tilcayo.fat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Режим «Нулл»: подарки, раунды, алтарь и сущности в духе Nullscape. */
class NullView(context: Context, private val onExit: () -> Unit) : View(context) {
    private val g = NullGame()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val rect = RectF()
    private val path = Path()
    private val sp = context.getSharedPreferences("tilcayo_null", Context.MODE_PRIVATE)
    private var bestRound = sp.getInt("bestRound", 0)

    private var scale = 1f
    private var last = 0L
    private var started = false
    private var anim = 0f

    private fun load(id: Int): Bitmap? = try { BitmapFactory.decodeResource(resources, id) } catch (e: Throwable) { null }
    private val gift = load(R.drawable.null_gift)
    private val player = load(R.drawable.tilcayo)
    private val sprites: Array<Bitmap?> = arrayOf(
        load(R.drawable.null_bell), load(R.drawable.null_baby), load(R.drawable.null_husk),
        load(R.drawable.null_icbm), null, load(R.drawable.null_mart),
    )

    // жест: тап / свайп
    private var gActive = false
    private var gDone = false
    private var gx = 0f
    private var gy = 0f

    private fun k(v: Long) = v.toInt()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        scale = w / Phys.W
        g.viewH = h / scale
        if (!started) {
            started = true
            g.newRun()
        }
    }

    // ------------------------------------------------------------------
    // Ввод
    // ------------------------------------------------------------------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> down(e.x / scale, e.y / scale, e.x, e.y)
            MotionEvent.ACTION_MOVE -> if (gActive && !gDone) {
                val dx = (e.x - gx) / scale
                val dy = (e.y - gy) / scale
                if (abs(dx) > 26f && abs(dx) >= abs(dy)) { gDone = true; swipeH(if (dx > 0f) 1 else -1) }
                else if (abs(dy) > 26f) { gDone = true; swipeV(if (dy > 0f) 1 else -1) }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (gActive && !gDone && e.actionMasked == MotionEvent.ACTION_UP) tap()
                gActive = false
            }
        }
        return true
    }

    private fun down(ux: Float, uy: Float, rx: Float, ry: Float) {
        when (g.state) {
            NullGame.CARD -> {
                for (i in g.offer.indices) {
                    val y = 118f + i * 120f
                    if (ux in 20f..340f && uy in y..(y + 112f)) { g.pick(i); return }
                }
            }
            NullGame.DEAD -> {
                if (g.stateT < 0.5f) return
                if (ux in 50f..310f && uy in 520f..584f) g.newRun()
                else if (ux in 50f..310f && uy in 596f..648f) onExit()
            }
            NullGame.PLAY -> { gActive = true; gDone = false; gx = rx; gy = ry }
        }
    }

    private fun tap() {
        if (g.state != NullGame.PLAY) return
        when {
            g.onWall -> g.jump()
            g.jumpsLeft > 0 -> g.airJump(g.forwardDir())
            else -> g.jumpBuf = 0.2f
        }
    }

    private fun swipeH(d: Int) {
        if (g.state != NullGame.PLAY) return
        when {
            g.onWall -> g.jump()
            g.jumpsLeft > 0 -> g.airJump(d)
            else -> g.jumpBuf = 0.2f
        }
    }

    private fun swipeV(d: Int) {
        if (g.state != NullGame.PLAY) return
        if (g.onWall) g.climb(d)
    }

    // ------------------------------------------------------------------
    // Рисование
    // ------------------------------------------------------------------

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
        last = now
        anim += dt
        g.step(dt)
        if (g.state == NullGame.DEAD && g.deathRound > bestRound) {
            bestRound = g.deathRound
            sp.edit().putInt("bestRound", bestRound).apply()
        }

        val vh = g.viewH
        // фон
        val dark = g.phase == 1
        p.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(),
            if (dark) k(0xFF1D0036) else k(0xFF0B0016),
            if (dark) k(0xFF4A1580) else k(0xFF2B0B4D), Shader.TileMode.CLAMP,
        )
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        p.shader = null

        if (g.state == NullGame.CARD) {
            c.save(); c.scale(scale, scale)
            drawCards(c)
            c.restore()
            postInvalidateOnAnimation()
            return
        }

        c.save()
        c.scale(scale, scale)
        if (g.glitch > 0f) {
            val s = g.glitch / 1.2f * 7f
            c.translate((Random.nextFloat() - 0.5f) * s, (Random.nextFloat() - 0.5f) * s)
        }
        if (g.state == NullGame.FLIP) {
            val fk = (g.stateT / ND.FLIP_T).coerceIn(0f, 1f)
            val ease = fk * fk * (3f - 2f * fk)
            c.rotate(180f * ease, Phys.W / 2, vh / 2)
        }
        c.save()
        c.translate(0f, -g.camY)
        drawWorld(c)
        c.restore()
        c.restore()

        c.save()
        c.scale(scale, scale)
        if (g.glitch > 0f) drawGlitch(c)
        drawHud(c)
        if (g.state == NullGame.DEAD) drawDead(c)
        if (g.state == NullGame.CLEAR) drawClear(c)
        c.restore()
        postInvalidateOnAnimation()
    }

    private fun text(
        c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int = k(0xFFFFFFFF),
        align: Paint.Align = Paint.Align.CENTER, maxW: Float = 0f,
    ) {
        tp.textSize = size
        tp.textAlign = align
        if (maxW > 0f) {
            val w = tp.measureText(s)
            if (w > maxW) tp.textSize = size * maxW / w
        }
        tp.color = 0x88000000.toInt()
        c.drawText(s, x, y + size * 0.07f, tp)
        tp.color = color
        c.drawText(s, x, y, tp)
    }

    private fun panel(c: Canvas, x: Float, y: Float, w: Float, h: Float, color: Int, rad: Float = 14f) {
        p.style = Paint.Style.FILL
        p.color = color
        rect.set(x, y, x + w, y + h)
        c.drawRoundRect(rect, rad, rad, p)
    }

    private fun sprite(c: Canvas, b: Bitmap?, cx: Float, cy: Float, size: Float, flip: Boolean = false, alpha: Int = 255) {
        if (b == null) return
        val ar = b.width.toFloat() / b.height
        val w = if (ar >= 1f) size else size * ar
        val h = if (ar >= 1f) size / ar else size
        p.alpha = alpha
        c.save()
        c.translate(cx, cy)
        if (flip) c.scale(-1f, 1f)
        rect.set(-w / 2, -h / 2, w / 2, h / 2)
        c.drawBitmap(b, null, rect, p)
        c.restore()
        p.alpha = 255
    }

    private fun drawWorld(c: Canvas) {
        val top = g.camY - 40f
        val bot = g.camY + g.viewH + 40f
        val W = Phys.W
        val WL = Phys.WALL

        // шахта
        p.style = Paint.Style.FILL
        p.color = if (g.phase == 0) 0x337B3FD0 else 0x44A64DFF
        c.drawRect(WL, top, W - WL, bot, p)
        p.color = 0x14FFFFFF
        var gy0 = floor(top / 64f) * 64f
        while (gy0 < bot) {
            c.drawRect(WL, gy0, W - WL, gy0 + 1.5f, p)
            gy0 += 64f
        }

        // алтарь: внизу (тусклый) до переворота, вверху (яркий) после
        drawAltar(c, if (g.phase == 0) g.L - 40f else 40f, g.phase == 1)

        // пропасти
        for (pt in g.pits) {
            if (pt.y1 < top || pt.y0 > bot) continue
            p.style = Paint.Style.FILL
            p.color = k(0xFF020006)
            c.drawRect(0f, pt.y0, W, pt.y1, p)
            p.color = k(0xFF9B30FF)
            c.drawRect(0f, pt.y0, W, pt.y0 + 3f, p)
            c.drawRect(0f, pt.y1 - 3f, W, pt.y1, p)
            text(c, "ПРОПАСТЬ", W / 2, (pt.y0 + pt.y1) / 2 + 6f, 18f, 0x66B388FF, maxW = 200f)
        }

        // плитки стен
        drawTiles(c, g.tilesL, top, bot)
        drawTiles(c, g.tilesR, top, bot)

        // подарки
        if (g.phase == 0) {
            for (gf in g.gifts) {
                if (gf.got || gf.y < top - 30f || gf.y > bot + 30f) continue
                val bob = sin(anim * 3f + gf.x) * 3f
                p.color = 0x44FF4DDE
                c.drawCircle(gf.x, gf.y + bob, 26f, p)
                sprite(c, gift, gf.x, gf.y + bob, 38f)
            }
        }

        // метки сущностей (под ними)
        for (e in g.ents) drawEntMarks(c, e)

        // игрок
        drawPlayer(c)

        // сущности
        for (e in g.ents) drawEnt(c, e)
    }

    private fun drawAltar(c: Canvas, y: Float, active: Boolean) {
        val a = if (active) 255 else 90
        val pulse = 1f + sin(anim * 3f) * 0.06f
        p.style = Paint.Style.FILL
        p.color = (a / 4 shl 24) or 0xB000FF
        c.drawCircle(Phys.W / 2, y, 110f * pulse, p)
        p.color = (a / 3 shl 24) or 0xE040FB
        c.drawCircle(Phys.W / 2, y, 70f * pulse, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 4f
        p.color = (a shl 24) or 0xEA80FC
        c.drawCircle(Phys.W / 2, y, 90f, p)
        p.style = Paint.Style.FILL
        path.reset()
        for (i in 0 until 6) {
            val ang = (i * 60f + anim * 20f) * (PI.toFloat() / 180f)
            val x = Phys.W / 2 + kotlin.math.cos(ang) * 38f
            val yy = y + sin(ang) * 38f
            if (i == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
        }
        path.close()
        p.color = (a shl 24) or 0xFFFFFF
        c.drawPath(path, p)
        text(c, "АЛТАРЬ", Phys.W / 2, y + 62f, 16f, (a shl 24) or 0xF3E5F5)
    }

    private fun drawTiles(c: Canvas, list: List<Tile>, top: Float, bot: Float) {
        val W = Phys.W
        val WL = Phys.WALL
        for (t in list) {
            if (t.gone) continue
            val y0 = t.y0 + t.fallOff
            val y1 = t.y1 + t.fallOff
            if (y1 < top || y0 > bot) continue
            val shake = if (t.touch >= 0f && !t.falling) sin(anim * 70f) * 1.6f else 0f
            val x0 = (if (t.side < 0) 0f else W - WL) + shake
            val warn = t.touch >= 0f && !t.falling
            p.style = Paint.Style.FILL
            p.color = if (warn) k(0xFF6A2BB8) else k(0xFF3A1766)
            c.drawRect(x0, y0, x0 + WL, y1, p)
            p.color = k(0xFF8E4DE0)
            if (t.side < 0) c.drawRect(x0 + WL - 5f, y0, x0 + WL, y1, p) else c.drawRect(x0, y0, x0 + 5f, y1, p)
            p.color = 0x33FFFFFF
            var yy = y0 + ND.TILE
            while (yy < y1) { c.drawRect(x0, yy, x0 + WL, yy + 1f, p); yy += ND.TILE * 2f }
        }
    }

    private fun drawPlayer(c: Canvas) {
        if (g.state == NullGame.DEAD) return
        if (g.overtuned > 0f) {
            p.style = Paint.Style.FILL
            p.color = 0x55FF1744
            c.drawCircle(g.px, g.py, g.r + 8f + sin(anim * 12f) * 2f, p)
        }
        val sq = g.squash
        c.save()
        c.translate(g.px, g.py)
        c.scale(1f + sq * 0.15f, 1f - sq * 0.15f)
        sprite(c, player, 0f, 0f, g.r * 2.6f, flip = g.face < 0)
        c.restore()
    }

    private fun ring(c: Canvas, x: Float, y: Float, rad: Float, color: Int, w: Float = 3f) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = w
        p.color = color
        c.drawCircle(x, y, rad, p)
        p.style = Paint.Style.FILL
    }

    private fun drawEntMarks(c: Canvas, e: Ent) {
        when (e.kind) {
            ND.BABY -> if (e.st != 0) {
                ring(c, e.tx, e.ty, 26f + sin(anim * 20f) * 3f, k(0xFFFF4DDE), 4f)
                p.color = 0x33FF4DDE
                c.drawCircle(e.tx, e.ty, 26f, p)
            }
            ND.ICBM -> when (e.st) {
                1 -> ring(c, e.x, e.y, 30f + sin(anim * 14f) * 3f, k(0xFFFF5252), 4f)
                2 -> {
                    val rr = ND.ICBM_R * (e.t / 1.6f)
                    p.style = Paint.Style.FILL
                    p.color = 0x44FF1744
                    c.drawCircle(e.x, e.y, rr, p)
                    ring(c, e.x, e.y, ND.ICBM_R, k(0xFFFF5252), 3f)
                }
                3 -> {
                    p.style = Paint.Style.FILL
                    p.color = 0x55FF1744
                    c.drawCircle(e.x, e.y, ND.ICBM_R, p)
                    ring(c, e.x, e.y, ND.ICBM_R, k(0xFFFF5252), 3f)
                }
                4 -> {
                    val f = e.t / 0.5f
                    p.style = Paint.Style.FILL
                    p.color = ((1f - f) * 200f).toInt() shl 24 or 0xFF2DAA
                    c.drawCircle(e.x, e.y, ND.ICBM_R * (0.7f + 0.5f * f), p)
                }
            }
            ND.SPRING -> if (e.st == 1) {
                val col = if (e.attack) k(0xFFFF5252) else k(0xFFB388FF)
                ring(c, e.tx, e.ty, 40f + sin(anim * 16f) * 3f, col, 4f)
                p.style = Paint.Style.FILL
                p.color = if (e.attack) 0x33FF5252 else 0x22B388FF
                c.drawCircle(e.tx, e.ty, 40f, p)
            }
        }
    }

    private fun drawEnt(c: Canvas, e: Ent) {
        when (e.kind) {
            ND.BELL -> {
                if (g.overtuned > 0f) ring(c, e.x, e.y, 34f, k(0xFFFF1744), 4f)
                sprite(c, sprites[0], e.x, e.y + sin(anim * 4f) * 4f, 52f)
            }
            ND.BABY -> {
                val sq = if (e.st == 1) 1f + sin(anim * 30f) * 0.08f else 1f
                c.save(); c.translate(e.x, e.y); c.scale(sq, sq)
                sprite(c, sprites[1], 0f, 0f, 44f); c.restore()
            }
            ND.HUSK -> if (e.st == 1) sprite(c, sprites[2], e.x, e.y, 46f, alpha = 210)
            ND.ICBM -> if (e.st == 3) {
                val f = (e.t / 0.35f).coerceIn(0f, 1f)
                sprite(c, sprites[3], e.x, e.y - (1f - f) * 600f, 80f)
            }
            ND.SPRING -> drawKnight(c, e)
            ND.MART -> {
                val rr = g.martRadius(e)
                ring(c, e.x, e.y, rr * 1.15f, k(0x88FF1744), 3f)
                sprite(c, sprites[5], e.x, e.y, rr * 2.5f)
            }
        }
    }

    private fun drawKnight(c: Canvas, e: Ent) {
        val lift = if (e.st == 1) sin(e.t * PI.toFloat()) * 70f else 0f
        // тень на земле
        p.style = Paint.Style.FILL
        p.color = 0x55000000
        c.drawOval(e.x - 24f, e.y + 20f - 6f, e.x + 24f, e.y + 20f + 6f, p)
        val s = 56f * (1f + lift / 300f)
        val x = e.x - s / 2
        val y = e.y - lift - s / 2
        val pts = floatArrayOf(
            0.20f, 1.00f, 0.25f, 0.70f, 0.40f, 0.55f, 0.25f, 0.50f, 0.10f, 0.58f, 0.05f, 0.45f,
            0.30f, 0.15f, 0.45f, 0.05f, 0.50f, 0.18f, 0.65f, 0.20f, 0.80f, 0.45f, 0.85f, 0.75f, 0.80f, 1.00f,
        )
        path.reset()
        var i = 0
        while (i < pts.size) {
            val px = x + pts[i] * s
            val py = y + pts[i + 1] * s
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            i += 2
        }
        path.close()
        p.style = Paint.Style.FILL
        p.color = k(0xFFE6D0FF)
        c.drawPath(path, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = k(0xFF4B1D8F)
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
        p.color = k(0xFF1A0033)
        c.drawCircle(x + 0.40f * s, y + 0.30f * s, 3f, p)
    }

    private fun drawGlitch(c: Canvas) {
        val f = g.glitch / 1.2f
        val vh = g.viewH
        for (i in 0 until 8) {
            val y = Random.nextFloat() * vh
            val h = 4f + Random.nextFloat() * 28f
            val a = (f * 110f).toInt()
            p.style = Paint.Style.FILL
            p.color = if (i % 2 == 0) (a shl 24) or 0xFF00FF else (a shl 24) or 0x00FFFF
            val dx = (Random.nextFloat() - 0.5f) * 30f
            c.drawRect(dx, y, Phys.W + dx, y + h, p)
        }
        p.color = ((f * 60f).toInt() shl 24) or 0xFFFFFF
        c.drawRect(0f, 0f, Phys.W, vh, p)
    }

    private fun drawHud(c: Canvas) {
        panel(c, 8f, 8f, 344f, 40f, 0x77000000)
        text(c, "Раунд ${g.round}", 20f, 35f, 18f, k(0xFFE1BEE7), Paint.Align.LEFT, maxW = 100f)
        val gl = if (g.phase == 0) "🎁 ${g.got}/${g.need}" else "🎁 ${g.need}/${g.need}  ⬆ к алтарю!"
        text(c, gl, 180f, 35f, 18f, k(0xFFFF80AB), maxW = 150f)
        text(c, "лучш. ${max(bestRound, g.round)}", 340f, 35f, 14f, 0xAAFFFFFF.toInt(), Paint.Align.RIGHT, maxW = 70f)

        var ix = 22f
        for (kind in g.owned) {
            if (kind == ND.SPRING) {
                p.color = k(0xFFE6D0FF); c.drawCircle(ix, 66f, 9f, p)
            } else sprite(c, sprites[kind], ix, 66f, 22f)
            ix += 26f
        }
        if (g.overtuned > 0f) {
            text(c, "🔔 ОВЕРТЮНД ${g.overtuned.toInt() + 1}с — колокол смертелен!", 180f, 92f, 14f, k(0xFFFF5252), maxW = 330f)
        } else if (g.bellHits > 0) {
            text(c, "🔔 удары: ${g.bellHits}/3", 180f, 92f, 13f, k(0xFFFFCC80), maxW = 330f)
        }
        if (g.phase == 1) text(c, "плитки падают — не стой на месте!", 180f, g.viewH - 16f, 13f, k(0xCCE1BEE7), maxW = 330f)

        // стрелка на коня, когда он за экраном
        for (e in g.ents) {
            if (e.kind != ND.SPRING) continue
            val sy = e.y - g.camY
            if (sy in 0f..g.viewH) continue
            val up = sy < 0f
            val ay = if (up) 112f else g.viewH - 40f
            val ax = e.x.coerceIn(30f, Phys.W - 30f)
            path.reset()
            if (up) { path.moveTo(ax, ay - 12f); path.lineTo(ax - 12f, ay + 8f); path.lineTo(ax + 12f, ay + 8f) }
            else { path.moveTo(ax, ay + 12f); path.lineTo(ax - 12f, ay - 8f); path.lineTo(ax + 12f, ay - 8f) }
            path.close()
            p.style = Paint.Style.FILL
            p.color = k(0xFFE6D0FF)
            c.drawPath(path, p)
            val tiles = (abs(e.y - g.py) / ND.TILE).toInt()
            text(c, "конь $tiles", ax, if (up) ay + 28f else ay - 16f, 13f, k(0xFFE6D0FF))
        }
    }

    private fun drawCards(c: Canvas) {
        text(c, "РАУНД ${g.round}", 180f, 52f, 30f, k(0xFFE1BEE7))
        text(c, "выбери сущность — она останется до конца забега", 180f, 82f, 13f, 0xBBFFFFFF.toInt(), maxW = 330f)
        for ((i, kind) in g.offer.withIndex()) {
            val y = 118f + i * 120f
            val special = kind == ND.MART
            panel(c, 20f, y, 320f, 112f, if (special) k(0xCC5A0F1F) else k(0xCC2A0F4A), 16f)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 2f
            p.color = if (special) k(0xFFFF5252) else k(0xFF9B30FF)
            rect.set(20f, y, 340f, y + 112f)
            c.drawRoundRect(rect, 16f, 16f, p)
            p.style = Paint.Style.FILL
            if (kind == ND.SPRING) {
                drawKnight(c, Ent(ND.SPRING).also { it.x = 66f; it.y = y + 58f })
            } else sprite(c, sprites[kind], 66f, y + 56f, 80f)
            text(c, ND.names[kind] + if (special) "  (карточка)" else "", 120f, y + 30f, 21f, k(0xFFFFFFFF), Paint.Align.LEFT, maxW = 210f)
            val words = wrap(ND.descs[kind], 12.5f, 210f)
            for ((j, ln) in words.take(4).withIndex()) text(c, ln, 120f, y + 52f + j * 16f, 12.5f, 0xDDFFFFFF.toInt(), Paint.Align.LEFT)
        }
    }

    private fun wrap(s: String, size: Float, maxW: Float): List<String> {
        tp.textSize = size
        val out = ArrayList<String>()
        var cur = ""
        for (w in s.split(" ")) {
            val t = if (cur.isEmpty()) w else "$cur $w"
            if (tp.measureText(t) > maxW && cur.isNotEmpty()) { out.add(cur); cur = w } else cur = t
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    private fun drawDead(c: Canvas) {
        p.style = Paint.Style.FILL
        p.color = 0xAA0B0016.toInt()
        c.drawRect(0f, 0f, Phys.W, g.viewH, p)
        text(c, "ТЫ ПАЛ", 180f, 250f, 52f, k(0xFFFF5252))
        text(c, g.deathReason, 180f, 300f, 20f, k(0xFFE1BEE7), maxW = 320f)
        text(c, "Раунд ${g.deathRound}  ·  🎁 ${g.got}/${g.need}", 180f, 350f, 22f)
        text(c, "лучший раунд: $bestRound", 180f, 384f, 16f, 0xBBFFFFFF.toInt())
        panel(c, 50f, 520f, 260f, 64f, k(0xFF7B1FA2), 14f)
        text(c, "↻  ЗАНОВО", 180f, 562f, 26f)
        panel(c, 50f, 596f, 260f, 52f, k(0xFF37474F), 14f)
        text(c, "В МЕНЮ", 180f, 630f, 22f)
    }

    private fun drawClear(c: Canvas) {
        p.style = Paint.Style.FILL
        p.color = 0x660B0016
        c.drawRect(0f, 0f, Phys.W, g.viewH, p)
        text(c, "АЛТАРЬ ✨", 180f, g.viewH / 2 - 10f, 44f, k(0xFFEA80FC))
        text(c, "раунд ${g.round} пройден", 180f, g.viewH / 2 + 28f, 20f)
    }
}
