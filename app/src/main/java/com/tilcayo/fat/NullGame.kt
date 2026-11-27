package com.tilcayo.fat

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** Константы и описания режима «Нулл» (стиль Nullscape). */
object ND {
    const val BELL = 0
    const val BABY = 1
    const val HUSK = 2
    const val ICBM = 3
    const val SPRING = 4
    const val MART = 5

    /** Один «тайл» в мировых единицах. */
    const val TILE = 16f
    const val ALTAR_Y = 150f
    const val FALL_DEATH = 330f
    const val HUSK_DELAY = 1.6f
    const val ICBM_R = 84f
    const val FLIP_T = 1.2f
    const val CLIMB_V = 240f

    val names = arrayOf("Колокол", "Малыш", "Хаск", "ICBM", "Спринглер", "Март")
    val descs = arrayOf(
        "Появляется где-то рядом. Касание подбрасывает и глючит экран. 3 касания подряд — овертюнд: следующее фатально.",
        "Всегда рядом. Каждые 3 секунды метит твоё место и делает туда рывок.",
        "Копирует твой путь с задержкой. Касание убивает.",
        "Метка следит за тобой 2 секунды, потом растёт — и падает ракета.",
        "Шахматный конь. Прыгает в ~20 тайлах, иногда прыгает на тебя. Под ним смерть.",
        "Медленно ползёт к тебе. Несколько Мартов сливаются: больше и быстрее.",
    )
    val naturalPool = intArrayOf(BELL, BABY, HUSK, ICBM, SPRING)
}

class Tile(val side: Int, val y0: Float, val y1: Float) {
    var touch = -1f
    var falling = false
    var gone = false
    var fallV = 0f
    var fallOff = 0f
}

class Pit(var y0: Float, var y1: Float)
class Gift(val x: Float, val y: Float) { var got = false }

class Ent(val kind: Int) {
    var x = 0f
    var y = 0f
    var tx = 0f
    var ty = 0f
    var sx = 0f
    var sy = 0f
    var t = 0f
    var aux = 0f
    var st = 0
    var lvl = 1
    var hops = 0
    var dur = 0.8f
    var attack = false
}

class NullGame {
    companion object {
        const val CARD = 0
        const val PLAY = 1
        const val FLIP = 2
        const val DEAD = 3
        const val CLEAR = 4
    }

    private val rnd = Random.Default
    private val W = Phys.W

    var state = CARD
    var stateT = 0f
    var round = 1
    var phase = 0
    var L = 1500f
    var viewH = 800f
    var camY = 0f
    var time = 0f

    val owned = ArrayList<Int>()
    val offer = ArrayList<Int>()
    val ents = ArrayList<Ent>()
    val tilesL = ArrayList<Tile>()
    val tilesR = ArrayList<Tile>()
    val pits = ArrayList<Pit>()
    val gifts = ArrayList<Gift>()
    var need = 5
    var got = 0

    // игрок
    var px = 0f
    var py = 0f
    var pvx = 0f
    var pvy = 0f
    var side = -1
    var face = 1
    var onWall = true
    var curTile: Tile? = null
    var jumpsLeft = Phys.MAX_AIR
    var squash = 0f
    var jumpBuf = 0f
    var gripT = 0f
    var wallVy = 0f
    var apex = 0f
    var climbT = 0f
    var climbDir = 0f
    val r = Phys.radius(3)
    val hr = Phys.hitRadius(3)

    // эффекты
    var glitch = 0f
    var overtuned = 0f
    var bellHits = 0
    var bellReset = 0f
    var deathReason = ""
    var deathRound = 1

    private val trail = ArrayDeque<FloatArray>()

    fun stickX(s: Int) = if (s < 0) Phys.WALL + hr else Phys.W - Phys.WALL - hr

    fun forwardDir() = if (pvx > 0f) 1 else if (pvx < 0f) -1 else -side

    // ------------------------------------------------------------------
    // Раунды и карточки
    // ------------------------------------------------------------------

    fun newRun() {
        round = 1
        owned.clear()
        openCards()
    }

    /** Карточки сущностей: на каждом нечётном раунде; Март — только по своей карточке. */
    fun openCards() {
        offer.clear()
        val pool = ND.naturalPool.filter { it !in owned }.shuffled()
        offer.addAll(pool.take(3))
        if (round >= 3 && rnd.nextFloat() < 0.4f) offer.add(ND.MART)
        if (offer.isEmpty()) {
            startRound()
        } else {
            state = CARD
            stateT = 0f
        }
    }

    fun pick(i: Int) {
        if (state != CARD || i !in offer.indices) return
        owned.add(offer[i])
        startRound()
    }

    private fun nextRound() {
        round++
        if (round % 2 == 1) openCards() else startRound()
    }

    fun startRound() {
        build()
        phase = 0
        got = 0
        need = min(4 + round * 2, 22)
        placeGifts()
        side = -1
        onWall = true
        py = L - 120f
        px = stickX(-1)
        curTile = tileAt(-1, py)
        pvx = 0f; pvy = 0f
        face = 1
        gripT = 0f; wallVy = 0f; climbT = 0f
        jumpsLeft = Phys.MAX_AIR
        jumpBuf = 0f
        apex = py
        time = 0f
        trail.clear()
        glitch = 0f; overtuned = 0f; bellHits = 0; bellReset = 0f
        camY = py - viewH * 0.62f
        spawnEnts()
        state = PLAY
        stateT = 0f
    }

    private fun build() {
        tilesL.clear(); tilesR.clear(); pits.clear(); gifts.clear()
        L = 1500f + 250f * min(round - 1, 5)
        val np = min(1 + round, 6)
        var tries = 0
        while (pits.size < np && tries < 300) {
            tries++
            val h = 170f + rnd.nextFloat() * 60f
            val y0 = 450f + rnd.nextFloat() * (L - 1150f)
            if (pits.any { abs(it.y0 - y0) < h + 320f }) continue
            pits.add(Pit(y0, y0 + h))
        }
        pits.sortBy { it.y0 }
        for (s in intArrayOf(-1, 1)) {
            var y = -60f
            while (y < L + 60f) {
                val a = y
                val b = y + 110f + rnd.nextFloat() * 130f
                val solid = b > L - 300f || a < 260f
                addPiece(s, a, b)
                y = b + if (solid) 0f else 40f + rnd.nextFloat() * 70f
            }
        }
    }

    private fun addPiece(s: Int, a: Float, b: Float) {
        var segs = ArrayList<FloatArray>()
        segs.add(floatArrayOf(a, b))
        for (p in pits) {
            val n = ArrayList<FloatArray>()
            for (sg in segs) {
                if (sg[1] <= p.y0 || sg[0] >= p.y1) {
                    n.add(sg)
                } else {
                    if (sg[0] < p.y0) n.add(floatArrayOf(sg[0], p.y0))
                    if (sg[1] > p.y1) n.add(floatArrayOf(p.y1, sg[1]))
                }
            }
            segs = n
        }
        for (sg in segs) {
            if (sg[1] - sg[0] > 30f) (if (s < 0) tilesL else tilesR).add(Tile(s, sg[0], sg[1]))
        }
    }

    /** Подарки разбросаны равномерно по всей длине шахты, не в пропастях. */
    private fun placeGifts() {
        val lo = 360f
        val hi = L - 220f
        for (i in 0 until need) {
            var y = lo + (hi - lo) * (i + 0.5f) / need + (rnd.nextFloat() - 0.5f) * 50f
            for (p in pits) if (y > p.y0 - 40f && y < p.y1 + 40f) y = p.y0 - 70f
            val x = 80f + rnd.nextFloat() * 200f
            gifts.add(Gift(x, y))
        }
    }

    // ------------------------------------------------------------------
    // Сущности
    // ------------------------------------------------------------------

    private fun spawnEnts() {
        ents.clear()
        var marts = 0
        for (k in owned) {
            val e = Ent(k)
            when (k) {
                ND.BELL -> placeBell(e)
                ND.BABY -> { e.x = if (px < W / 2) px + 70f else px - 70f; e.y = py - 60f; e.aux = 3f }
                ND.HUSK -> { e.x = px; e.y = py }
                ND.ICBM -> { e.aux = 4f }
                ND.SPRING -> { e.x = W / 2; e.y = (py - 320f).coerceIn(60f, L - 60f); e.aux = 1.2f }
                ND.MART -> {
                    e.x = 70f + rnd.nextFloat() * 220f
                    e.y = (if (marts % 2 == 0) py - 650f else py + 650f).coerceIn(-100f, L + 100f)
                    marts++
                }
            }
            ents.add(e)
        }
    }

    private fun placeBell(e: Ent) {
        val d = 150f + rnd.nextFloat() * (ND.TILE * 50f - 150f)
        val sg = if (rnd.nextBoolean()) 1f else -1f
        e.y = (py + sg * d).coerceIn(60f, L - 60f)
        e.x = 70f + rnd.nextFloat() * 220f
        e.t = 14f
    }

    fun martRadius(e: Ent) = 20f * (1f + 0.25f * (e.lvl - 1))
    private fun martSpeed(e: Ent) = 34f * Math.pow(1.22, (e.lvl - 1).toDouble()).toFloat()

    private fun stepEnts(dt: Float) {
        for (e in ents) {
            when (e.kind) {
                ND.BELL -> {
                    e.t -= dt
                    if (e.t <= 0f) placeBell(e)
                    if (hypot(px - e.x, py - e.y) < hr + 24f) bellHit(e)
                }
                ND.BABY -> stepBaby(e, dt)
                ND.HUSK -> {
                    while (trail.size > 1 && trail[1][0] <= time - ND.HUSK_DELAY) trail.removeFirst()
                    if (time >= ND.HUSK_DELAY && trail.isNotEmpty()) {
                        e.x = trail[0][1]; e.y = trail[0][2]; e.st = 1
                    }
                    if (e.st == 1 && hypot(px - e.x, py - e.y) < hr + 14f) die("Хаск догнал твою тень")
                }
                ND.ICBM -> stepIcbm(e, dt)
                ND.SPRING -> stepSpring(e, dt)
                ND.MART -> {
                    val dx = px - e.x
                    val dy = py - e.y
                    val d = max(1f, hypot(dx, dy))
                    val sp = martSpeed(e)
                    e.x += dx / d * sp * dt
                    e.y += dy / d * sp * dt
                    if (d < hr + martRadius(e) * 0.8f) die("Март добрался до тебя")
                }
            }
            if (state != PLAY) return
        }
        mergeMarts()
    }

    private fun mergeMarts() {
        var i = 0
        while (i < ents.size) {
            val a = ents[i]
            if (a.kind == ND.MART) {
                var j = i + 1
                while (j < ents.size) {
                    val b = ents[j]
                    if (b.kind == ND.MART && hypot(a.x - b.x, a.y - b.y) < (martRadius(a) + martRadius(b)) * 0.8f) {
                        a.lvl += b.lvl
                        ents.removeAt(j)
                    } else {
                        j++
                    }
                }
            }
            i++
        }
    }

    private fun bellHit(e: Ent) {
        if (overtuned > 0f) { die("Овертюнд-колокол"); return }
        onWall = false
        curTile = null
        pvy = -720f
        pvx = (if (px < W / 2) 1f else -1f) * 220f
        jumpsLeft = Phys.MAX_AIR
        apex = py
        glitch = 1.2f
        bellHits++
        bellReset = 25f
        if (bellHits >= 3) { overtuned = 30f; bellHits = 0 }
        placeBell(e)
    }

    private fun stepBaby(e: Ent, dt: Float) {
        when (e.st) {
            0 -> {
                val dx = px - e.x
                val dy = (py - 20f) - e.y
                val d = hypot(dx, dy)
                if (d > 70f) {
                    e.x += dx / d * 90f * dt
                    e.y += dy / d * 90f * dt
                }
                e.aux -= dt
                if (e.aux <= 0f) { e.tx = px; e.ty = py; e.st = 1; e.t = 0f }
            }
            1 -> {
                e.t += dt
                if (e.t >= 0.7f) e.st = 2
            }
            2 -> {
                val dx = e.tx - e.x
                val dy = e.ty - e.y
                val d = hypot(dx, dy)
                val step = 620f * dt
                if (d <= step) { e.x = e.tx; e.y = e.ty; e.st = 0; e.aux = 3f }
                else { e.x += dx / d * step; e.y += dy / d * step }
            }
        }
        if (hypot(px - e.x, py - e.y) < hr + 16f) die("Малыш прыгнул на тебя")
    }

    private fun stepIcbm(e: Ent, dt: Float) {
        when (e.st) {
            0 -> {
                e.aux -= dt
                if (e.aux <= 0f) { e.st = 1; e.t = 0f; e.x = px; e.y = py }
            }
            1 -> {
                e.t += dt
                val k = min(1f, dt * 9f)
                e.x += (px - e.x) * k
                e.y += (py - e.y) * k
                if (e.t >= 2f) { e.st = 2; e.t = 0f }
            }
            2 -> {
                e.t += dt
                if (e.t >= 1.6f) { e.st = 3; e.t = 0f }
            }
            3 -> {
                e.t += dt
                if (e.t >= 0.35f) {
                    if (hypot(px - e.x, py - e.y) < ND.ICBM_R) die("Взрыв ICBM")
                    e.st = 4
                    e.t = 0f
                }
            }
            4 -> {
                e.t += dt
                if (e.t >= 0.5f) { e.st = 0; e.aux = 6f + rnd.nextFloat() * 3f }
            }
        }
    }

    private fun stepSpring(e: Ent, dt: Float) {
        if (e.st == 0) {
            e.aux -= dt
            if (e.aux <= 0f) { chooseHop(e); e.st = 1; e.t = 0f }
        } else {
            e.t += dt / e.dur
            if (e.t >= 1f) {
                e.x = e.tx; e.y = e.ty
                e.st = 0
                e.aux = 0.5f + rnd.nextFloat() * 0.4f
                e.hops++
                if (hypot(px - e.x, py - e.y) < 34f + hr) die("Спринглер раздавил тебя")
            } else {
                e.x = e.sx + (e.tx - e.sx) * e.t
                e.y = e.sy + (e.ty - e.sy) * e.t
            }
        }
    }

    /** Ход конём: 2+1 «клетки». Каждый третий прыжок — прямо на игрока. */
    private fun chooseHop(e: Ent) {
        e.sx = e.x; e.sy = e.y
        if (e.hops % 3 == 2) {
            e.tx = px; e.ty = py; e.dur = 0.95f; e.attack = true
            return
        }
        e.attack = false
        e.dur = 0.8f
        val s = ND.TILE * 5f
        val mv = arrayOf(
            floatArrayOf(2f, 1f), floatArrayOf(2f, -1f), floatArrayOf(-2f, 1f), floatArrayOf(-2f, -1f),
            floatArrayOf(1f, 2f), floatArrayOf(1f, -2f), floatArrayOf(-1f, 2f), floatArrayOf(-1f, -2f),
        )
        var bx = e.x
        var by = e.y
        var bd = 1e9f
        for (m in mv) {
            val nx = (e.x + m[0] * s).coerceIn(60f, W - 60f)
            val ny = (e.y + m[1] * s).coerceIn(40f, L - 40f)
            if (nx == e.x && ny == e.y) continue
            val d = abs(hypot(nx - px, ny - py) - ND.TILE * 20f)
            if (d < bd) { bd = d; bx = nx; by = ny }
        }
        e.tx = bx; e.ty = by
    }

    // ------------------------------------------------------------------
    // Игрок
    // ------------------------------------------------------------------

    fun tileAt(s: Int, y: Float): Tile? {
        val list = if (s < 0) tilesL else tilesR
        for (t in list) {
            if (t.gone || t.falling) continue
            if (y >= t.y0 - hr * 0.4f && y <= t.y1 + hr * 0.4f) return t
        }
        return null
    }

    fun jump() {
        onWall = false
        curTile = null
        face = -side
        pvx = face * Phys.JUMP_VX
        pvy = -Phys.JUMP_VY
        squash = -0.6f
        jumpBuf = 0f
        jumpsLeft = Phys.MAX_AIR
        apex = py
    }

    fun airJump(d: Int) {
        jumpsLeft--
        face = d
        pvx = d * Phys.JUMP_VX
        pvy = -Phys.AIR_VY
        squash = -0.5f
        apex = py
    }

    /** Движение по стене вверх (d = -1) или вниз (d = 1). */
    fun climb(d: Int) {
        if (!onWall) return
        climbT = 0.3f
        climbDir = d.toFloat()
        gripT = 0f
        wallVy = 0f
    }

    private fun land(s: Int, t: Tile) {
        side = s
        curTile = t
        px = stickX(s)
        onWall = true
        pvx = 0f; pvy = 0f
        gripT = 0f; wallVy = 0f; climbT = 0f
        squash = 1f
        jumpsLeft = Phys.MAX_AIR
        apex = py
        if (phase == 1 && t.touch < 0f) t.touch = time
        if (jumpBuf > 0f) jump()
    }

    private fun stepPlayer(dt: Float) {
        squash += (0f - squash) * min(1f, dt * 9f)
        jumpBuf = max(0f, jumpBuf - dt)
        if (onWall) {
            val t = curTile
            if (climbT > 0f) {
                climbT -= dt
                py += climbDir * ND.CLIMB_V * dt
                if (t != null && py < t.y0 + hr * 0.3f) py = t.y0 + hr * 0.3f
            } else {
                gripT += dt
                if (gripT > Phys.GRIP_TIME) {
                    wallVy = min(wallVy + Phys.FALL_ACC * dt, Phys.FALL_MAX)
                    py += wallVy * dt
                }
            }
            if (t == null || t.falling || t.gone || py - hr * 0.3f > t.y1) {
                onWall = false
                curTile = null
                pvx = 0f
                pvy = wallVy
                apex = py
            }
        } else {
            pvy = min(pvy + Phys.GRAV * dt, 950f)
            px += pvx * dt
            py += pvy * dt
            if (pvx != 0f) face = if (pvx > 0f) 1 else -1
            if (py < apex) apex = py
            val lx = stickX(-1)
            val rx = stickX(1)
            if (px <= lx) {
                px = lx
                val t = tileAt(-1, py)
                if (t != null && pvx <= 0f) land(-1, t) else if (pvx < 0f) pvx = 0f
            } else if (px >= rx) {
                px = rx
                val t = tileAt(1, py)
                if (t != null && pvx >= 0f) land(1, t) else if (pvx > 0f) pvx = 0f
            }
        }
        if (py < hr) { py = hr; if (pvy < 0f) pvy = 0f }
        if (!onWall && py - apex > ND.FALL_DEATH) die("Упал в пропасть")
        if (py > L + 80f) die("Упал в пропасть")
    }

    private fun stepTiles(dt: Float) {
        tickTiles(tilesL, dt)
        tickTiles(tilesR, dt)
    }

    private fun tickTiles(list: ArrayList<Tile>, dt: Float) {
        for (t in list) {
            if (t.gone) continue
            if (phase == 1 && !t.falling) {
                if ((t.touch >= 0f && time - t.touch > 0.85f) || t.y0 > py + 450f) t.falling = true
            }
            if (t.falling) {
                t.fallV += 1500f * dt
                t.fallOff += t.fallV * dt
                if (t.fallOff > 1400f) t.gone = true
            }
        }
    }

    // ------------------------------------------------------------------
    // Цикл
    // ------------------------------------------------------------------

    fun step(dt0: Float) {
        val dt = min(dt0, 0.033f)
        stateT += dt
        if (glitch > 0f) glitch = max(0f, glitch - dt)
        when (state) {
            PLAY -> play(dt)
            FLIP -> if (stateT >= ND.FLIP_T) { doMirror(); state = PLAY; stateT = 0f }
            CLEAR -> if (stateT > 1.4f) nextRound()
        }
    }

    private fun play(dt: Float) {
        time += dt
        stepPlayer(dt)
        if (state != PLAY) return
        stepTiles(dt)
        trail.addLast(floatArrayOf(time, px, py))
        stepEnts(dt)
        if (state != PLAY) return

        if (overtuned > 0f) overtuned = max(0f, overtuned - dt)
        if (bellReset > 0f) { bellReset -= dt; if (bellReset <= 0f) bellHits = 0 }

        for (g in gifts) {
            if (!g.got && hypot(g.x - px, g.y - py) < 36f) { g.got = true; got++ }
        }
        if (phase == 0 && got >= need) {
            state = FLIP
            stateT = 0f
            return
        }
        if (phase == 1 && py < ND.ALTAR_Y) {
            state = CLEAR
            stateT = 0f
            return
        }
        val target = py - viewH * 0.62f
        camY += (target - camY) * min(1f, dt * 7f)
        camY = camY.coerceIn(-100f, max(-100f, L + 100f - viewH))
    }

    /** Экран перевернулся: зеркалим мир, и теперь идти к алтарю — снова «вверх». */
    private fun doMirror() {
        val c = camY + viewH / 2
        val nl = ArrayList<Tile>()
        val nr = ArrayList<Tile>()
        for (t in tilesR) nl.add(Tile(-1, L - t.y1, L - t.y0))
        for (t in tilesL) nr.add(Tile(1, L - t.y1, L - t.y0))
        tilesL.clear(); tilesL.addAll(nl)
        tilesR.clear(); tilesR.addAll(nr)
        for (p in pits) { val a = L - p.y1; val b = L - p.y0; p.y0 = a; p.y1 = b }
        px = W - px
        py = L - py
        for (e in ents) {
            e.x = W - e.x; e.y = L - e.y
            e.tx = W - e.tx; e.ty = L - e.ty
            e.sx = W - e.sx; e.sy = L - e.sy
        }
        phase = 1
        trail.clear()
        for (e in ents) if (e.kind == ND.HUSK) e.st = 0
        time = 0f
        camY = L - c - viewH / 2
        snapPlayer()
    }

    private fun snapPlayer() {
        var best: Tile? = null
        var bd = 1e9f
        val pref = if (px < W / 2) -1 else 1
        for (t in tilesL + tilesR) {
            val cy = py.coerceIn(t.y0, t.y1)
            val d = abs(py - cy) + (if (t.side == pref) 0f else 10f)
            if (d < bd) { bd = d; best = t }
        }
        val t = best ?: return
        py = py.coerceIn(t.y0 + hr * 0.5f, t.y1 - hr * 0.5f)
        jumpBuf = 0f
        land(t.side, t)
    }

    private fun die(reason: String) {
        if (state == DEAD) return
        state = DEAD
        stateT = 0f
        deathReason = reason
        deathRound = round
    }
}
