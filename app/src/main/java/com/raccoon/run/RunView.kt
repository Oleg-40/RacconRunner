package com.raccoon.run

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

class RunView(context: Context) : View(context) {

    // ---------- Колбэки в Activity ----------
    var onStatus: ((String) -> Unit)? = null
    var onMessage: ((String) -> Unit)? = null
    var onCoinSound: (() -> Unit)? = null
    var onHurtSound: (() -> Unit)? = null
    var onJumpSound: (() -> Unit)? = null
    var onLevelDone: ((Int, Int) -> Unit)? = null      // (уровень, монеты)
    var onDied: ((Int) -> Unit)? = null
    var onContinueTapped: (() -> Unit)? = null
    var onRestartTapped: (() -> Unit)? = null                // (монеты)
    var onInventoryChanged: (() -> Unit)? = null

    // ---------- Константы ----------
    private val levelsTotal = 100
    // цель уровня: 1-й — 500 м, каждый следующий +200 м
    private val goalMeters: Int
        get() = 500 + (level - 1) * 200
    private val baseSpeedPx = 260f          // пикселей/сек на первом уровне
    private val gravity = 2100f
    private val jumpPower = 760f

    private var extraLives = 0              // купленные навсегда жизни
    private val heartCount: Int
        get() = 3 + extraLives

    fun setExtraLives(n: Int) {
        extraLives = n.coerceIn(0, 5)
        if (!gameOver && !levelWon) hearts = max(hearts, 1).coerceAtMost(heartCount)
    }

    // ---------- Локации ----------
    enum class Loc(
        val title: String, val sky: Int, val skyLow: Int,
        val ground: Int, val groundDark: Int, val decor: Int,
        val chase: Int          // 0 лава, 1 змея, 2 гиены
    ) {
        DESERT("Пустыня", 0xFFFFD9A0.toInt(), 0xFFFFB877.toInt(), 0xFFD9A45B.toInt(), 0xFFB07E3B.toInt(), 0xFFC98B47.toInt(), 0),
        JUNGLE("Джунгли", 0xFF9BE39B.toInt(), 0xFF4E9B57.toInt(), 0xFF3E7B33.toInt(), 0xFF2A5623.toInt(), 0xFF1F4A1A.toInt(), 1),
        SAFARI("Сафари", 0xFFFFE082.toInt(), 0xFFE8B04B.toInt(), 0xFFC2A05A.toInt(), 0xFF8E7238.toInt(), 0xFF6E5A2C.toInt(), 2),
        WINTER("Зима", 0xFFDCE9F5.toInt(), 0xFFB8CFE6.toInt(), 0xFFE8F1F8.toInt(), 0xFFC3D6E6.toInt(), 0xFFAFC8DD.toInt(), 0);

        companion object {
            // 100 уровней: по 25 на локацию
            fun forLevel(level: Int): Loc {
                return when ((level - 1) / 25) {
                    0 -> DESERT
                    1 -> JUNGLE
                    2 -> SAFARI
                    else -> WINTER
                }
            }
        }
    }

    var level = 1
    var loc = Loc.DESERT

    // ---------- Состояние игры ----------
    private var paused = false
    private var gameOver = false
    private var levelWon = false
    // ── заставка начала уровня: енот засыпает и видит сон ──
    private var introMs = 0L            // 0 = заставка идёт
    private var deathMs = 0L            // время с гибели, для анимации
    private var introRunning = false
    private val introTotal = 4200L

    private var meters = 0f
    private var speed = baseSpeedPx
    private var hearts = 3
    private var coinsInLevel = 0
    var lastCoins = 0
    private var lavaGapMeters = 40f        // лава позади енота (в метрах)
    private var worldX = 0f                // сдвиг мира
    private var timeAnim = 0L
    private var coinsReported = 0
    private var deathReason = ""
    private var deathAtMs = 0L              // когда енот погиб
    private var confirmContinue = false     // ждём подтверждения списания
    private var throwGraceMs = 0L        // сразу после продолжения препятствия не бьют
    private var lastHitMs = 0L          // время последнего удара — для неуязвимости 1,2 с
    private var doubleUntil = 0L        // двойные монеты
    private var tripleUntil = 0L        // тройные монеты
    private var ostrichUntil = 0L       // енот на льве
    var bonusDouble = 0                 // куплено двойных в запасе
    var bonusTriple = 0                 // куплено тройных в запасе
    var bonusOstrich = 0                // куплено львов в запасе
    private var metersResumeMark = 0f    // с какого метра продолжили

    // енот
    private var raccoonY = 0f              // высота над землёй (0 = на земле)
    private var velY = 0f
    private var jumpsUsed = 0
    private val maxJumps = 2
    private var isSliding = false
    private var slideTime = 0f
    private var hurtFlash = 0f
    private var slowUntil = 0L
    private var boostUntil = 0L             // ил/пружина: замедление

    // бонусы
    private var shieldUntil = 0L
    private val shieldMs = 15_000L
    private var rocketActive = 0L          // мс «ракеты»: сколько ещё лава отстаёт

    // инвентарь, купленный в магазине
    var bonusRockets = 0
    var bonusShields = 0
    var bonusMagnets = 0

    // магнит: время действия и радиус притяжения
    private var magnetUntil = 0L
    private val magnetMs = 12_000L
    private val magnetRadiusPx = 420f
    private val magnetPullSpeed = 900f

    // препятствия и предметы
    private class Obj(
        var x: Float,          // в мировых пикселях
        var type: Int,         // см. TYPE_*
        var w: Float,
        var h: Float,
        var used: Boolean = false,
        var magnetY: Float = 0f     // смещение по вертикали при притяжении
    )

    companion object {
        const val TYPE_BARREL = 0       // бочка: прыжок
        const val TYPE_LOG = 1          // бревно: прыжок (низкое)
        const val TYPE_ROCK = 3         // валун: прыжок
        const val TYPE_PUDDLE = 5       // грязная лужа: замедляет бег
        const val TYPE_COIN = 6
        const val TYPE_ROCKET = 7
        const val TYPE_SHIELD = 8
        const val TYPE_MAGNET = 9
        const val TYPE_PORTAL = 10
        const val TYPE_CACTUS = 11       // пустыня: прыжок
        const val TYPE_SNOWDRIFT = 12    // зима: сугроб, прыжок
    }

    private val objects = mutableListOf<Obj>()
    private var nextSpawnX = 1200f
    private val rnd = Random(System.currentTimeMillis())

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)


    init {
        isFocusable = true
        setWillNotDraw(false)
    }

    // ---------------- Жизненный цикл ----------------
    fun startLevel(newLevel: Int, rockets: Int, shields: Int, magnets: Int = 0, doubles: Int = 0, triples: Int = 0, ostriches: Int = 0) {
        level = newLevel.coerceIn(1, levelsTotal)
        loc = Loc.forLevel(level)
        bonusRockets = rockets
        bonusShields = shields
        bonusMagnets = magnets
        bonusDouble = doubles
        bonusTriple = triples
        bonusOstrich = ostriches
        resetInternal()
        introMs = 0L
        introRunning = true
    }

    private fun resetInternal() {
        confirmContinue = false
        meters = 0f
        // скорость растёт на 4% за уровень, к 50-му примерно в 3 раза
        speed = baseSpeedPx * (1f + (level - 1) * 0.045f)
        hearts = heartCount
        coinsInLevel = 0
        lastCoins = 0
        coinsReported = 0
        deathReason = ""
        throwGraceMs = 0L
        metersResumeMark = 0f
        lavaGapMeters = 100f
        worldX = 0f
        raccoonY = 0f
        velY = 0f
        jumpsUsed = 0
        isSliding = false
        slideTime = 0f
        hurtFlash = 0f
        lastHitMs = 0L
        doubleUntil = 0L
        tripleUntil = 0L
        ostrichUntil = 0L
        slowUntil = 0L
        boostUntil = 0L
        shieldUntil = 0L
        magnetUntil = 0L
        rocketActive = 0L
        objects.clear()
        nextSpawnX = 900f
        gameOver = false
        levelWon = false
        paused = false
        timeAnim = 0L
        updateStatus()
    }

    fun pause() { paused = true }
    fun resume() { paused = false }
    fun isPaused(): Boolean = paused

    fun useDouble(): Boolean {
        if (!gameOver && !levelWon && bonusDouble > 0 && System.currentTimeMillis() >= doubleUntil) {
            bonusDouble--
            doubleUntil = System.currentTimeMillis() + 30_000L
            onMessage?.invoke("Двойные монеты 30 секунд")
            updateStatus()
            return true
        }
        return false
    }

    fun useTriple(): Boolean {
        if (!gameOver && !levelWon && bonusTriple > 0 && System.currentTimeMillis() >= tripleUntil) {
            bonusTriple--
            tripleUntil = System.currentTimeMillis() + 15_000L
            onMessage?.invoke("Тройные монеты 15 секунд")
            updateStatus()
            return true
        }
        return false
    }

    fun useOstrich(): Boolean {
        if (!gameOver && !levelWon && bonusOstrich > 0 && System.currentTimeMillis() >= ostrichUntil) {
            bonusOstrich--
            ostrichUntil = System.currentTimeMillis() + 9_000L
            onMessage?.invoke("Лев! Бежим от погони")
            updateStatus()
            return true
        }
        return false
    }

    fun ostrichLeft(): Int = bonusOstrich
    fun doubleLeft(): Int = bonusDouble
    fun tripleLeft(): Int = bonusTriple

    fun useRocket() {
        if (bonusRockets > 0) {
            bonusRockets--
            rocketActive = 600_000L
            onMessage?.invoke("Ракета! Погоня отстала")
            onInventoryChanged?.invoke()
            updateStatus()
        } else {
            onMessage?.invoke("Ракет в запасе нет")
        }
    }

    fun useShield() {
        if (bonusShields > 0) {
            bonusShields--
            shieldUntil = System.currentTimeMillis() + shieldMs
            onMessage?.invoke("Щит на 15 секунд")
            onInventoryChanged?.invoke()
            updateStatus()
        } else {
            onMessage?.invoke("Щитов в запасе нет")
        }
    }

    fun useMagnet() {
        if (bonusMagnets > 0) {
            bonusMagnets--
            magnetUntil = System.currentTimeMillis() + magnetMs
            onMessage?.invoke("Магнит на 12 секунд")
            onInventoryChanged?.invoke()
            updateStatus()
        } else {
            onMessage?.invoke("Магнитов в запасе нет")
        }
    }

    fun heartsLeft() = hearts
    fun metersNow(): Int = meters.toInt()
    fun coins() = lastCoins

    // тап во время заставки — сразу в игру
    private fun skipIntroIfAny() {
        if (introRunning) {
            introRunning = false
            lastTick = System.nanoTime()
        }
    }

    // ---------------- Ввод ----------------
    private var lastTapAt = 0L
    private var tapCount = 0
    private var downY = 0f
    private var downX = 0f
    private var swipeHandled = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (introRunning) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN) skipIntroIfAny()
            return true
        }
        if (paused || gameOver || levelWon) {
            // на экране смерти первые 5 секунд только смотрим причину
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                // сначала — окно подтверждения
                if (confirmContinue) {
                    val cTop = height * 0.35f
                    val cBottom = height * 0.55f
                    if (event.y > cTop && event.y < cBottom) {
                        if (event.x < width / 2f) {
                            confirmContinue = false
                            onContinueTapped?.invoke()
                        } else {
                            confirmContinue = false
                            invalidate()
                        }
                    }
                    return true
                }
                if (System.currentTimeMillis() - deathAtMs >= 5000L) {
                    val half = width / 2f
                    // область нажатия — там же, где нарисованы кнопки (btnTop..btnBottom)
                    if (event.y > height * 0.42f && event.y < height * 0.57f) {
                        if (event.x < half) {
                            // «Продолжить» — не списываем сразу, спрашиваем
                            confirmContinue = true
                            invalidate()
                        } else {
                            onRestartTapped?.invoke()
                        }
                    }
                }
            }
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = event.y
                downX = event.x
                swipeHandled = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!swipeHandled && event.y - downY > 90f && abs(event.x - downX) < 120f) {
                    swipeHandled = true
                    slide()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (swipeHandled) return true
                val now = System.currentTimeMillis()
                if (now - lastTapAt < 330) tapCount++ else tapCount = 1
                lastTapAt = now
                if (tapCount >= 2) {
                    tapCount = 0
                    doubleJump()
                } else {
                    singleJump()
                }
            }
        }
        return true
    }

    private fun singleJump() {
        // первый тап всегда прыгает (если не в подкате)
        if (isSliding) { isSliding = false; slideTime = 0f }
        if (jumpsUsed == 0 && raccoonY <= 1f) doJump()
    }

    private fun doubleJump() {
        if (isSliding) { isSliding = false; slideTime = 0f }
        if (jumpsUsed < maxJumps) doJump()
    }

    private fun doJump() {
        velY = jumpPower
        jumpsUsed++
        onJumpSound?.invoke()
    }

    private fun slide() {
        if (raccoonY > 2f) {
            // в воздухе подкат = быстрое падение
            velY = -1400f
        }
        isSliding = true
        slideTime = 0.55f
    }

    // ---------------- Логика ----------------
    private var lastTick = System.nanoTime()

    fun tick() {
        val now = System.nanoTime()
        val dt = min((now - lastTick) / 1_000_000_000f, 0.05f)
        lastTick = now
        if (gameOver) {
            deathMs += (dt * 1000).toLong()
            timeAnim += (dt * 1000).toLong()
            invalidate()
            return
        }
        if (introRunning) {
            introMs += (dt * 1000).toLong()
            timeAnim += (dt * 1000).toLong()
            if (introMs >= introTotal) {
                introRunning = false
                lastTick = System.nanoTime()
            }
        } else if (!paused && !gameOver && !levelWon) {
            update(dt)
        }
        invalidate()
    }

    private fun update(dt: Float) {
        timeAnim += (dt * 1000).toLong()
        val nowMs = System.currentTimeMillis()
        if (throwGraceMs > 0L) throwGraceMs -= (dt * 1000).toLong()

        // замедление от лужи/пружины
        val slowFactor = if (nowMs < slowUntil) 0.55f else 1f
        val boostFactor = if (nowMs < boostUntil) 1.7f else 1f
        val moveDelta = speed * slowFactor * boostFactor * dt
        worldX += moveDelta
        meters += moveDelta / 12f         // 12 пикселей = 1 метр

        // лев: погоня отстаёт, пока енот на нём
        if (System.currentTimeMillis() < ostrichUntil) {
            lavaGapMeters = max(lavaGapMeters, 70f)
        }

        // лава: отстаёт на время действия ракеты, иначе подбирается
        if (rocketActive > 0) {
            rocketActive -= (dt * 1000).toLong()
            lavaGapMeters = max(lavaGapMeters, 60f)
            if (rocketActive <= 0) onMessage?.invoke("Ракета кончилась")
        } else {
            lavaGapMeters -= (moveDelta / 12f) * 0.20f
        }
        // лава убивает только когда накрыла енота целиком, а не просто подошла
        if (lavaGapMeters <= -12f) {
            die("Буря накрыла енота")
            return
        }

        // подкат
        if (isSliding) {
            slideTime -= dt
            if (slideTime <= 0f) isSliding = false
        }

        // физика енота
        if (raccoonY > 0f || velY > 0f) {
            raccoonY += velY * dt
            velY -= gravity * dt
            if (raccoonY <= 0f) {
                raccoonY = 0f
                velY = 0f
                jumpsUsed = 0
            }
        }

        // генерация
        while (nextSpawnX < worldX + width + 800) {
            spawnRow(nextSpawnX)
            nextSpawnX += 420f + rnd.nextInt(260)
        }

        // магнит притягивает монеты
        val raccoonScreenX = width * 0.22f
        if (nowMs < magnetUntil) {
            val coy = raccoonY + 50f
            for (o in objects) {
                if (o.type != TYPE_COIN || o.used) continue
                val sx = o.x - worldX + raccoonScreenX
                val sy = height * 0.78f - 95f
                val dx = raccoonScreenX - sx
                val dy = (height * 0.78f - coy) - sy
                val dist = kotlin.math.sqrt(dx * dx + dy * dy)
                if (dist < magnetRadiusPx && dist > 1f) {
                    val step = magnetPullSpeed * dt
                    o.x += (dx / dist) * step * -1f
                    o.magnetY = (o.magnetY + (dy / dist) * step)
                }
            }
        }

        // столкновения
        val it = objects.iterator()
        while (it.hasNext()) {
            val o = it.next()
            val sx = o.x - worldX + raccoonScreenX - o.w / 2f

            if (o.x - worldX < -400f) {
                it.remove()
                continue
            }

            if (o.used) continue
            val overlapX = sx < raccoonScreenX + 34f && sx + o.w > raccoonScreenX - 34f
            if (!overlapX) continue

            when (o.type) {
                TYPE_PORTAL -> {
                    o.used = true
                    // портал переносит енота на 150 метров вперёд
                    val hopPx = 150f * 12f
                    worldX += hopPx
                    meters += 150f
                    boostUntil = System.currentTimeMillis() + 1600
                    onMessage?.invoke("Портал! +150 метров")
                    updateStatus()
                }
            TYPE_COIN -> {
                    if (nowMs < magnetUntil || raccoonY < 120f || inVerticalRange(o)) {
                        o.used = true
                        val nowC = System.currentTimeMillis()
                        val mult = when {
                            nowC < tripleUntil -> 3
                            nowC < doubleUntil -> 2
                            else -> 1
                        }
                        coinsInLevel += mult
                        onCoinSound?.invoke()
                        updateStatus()
                    }
                }
                TYPE_ROCKET -> {
                    o.used = true
                    rocketActive = 600_000L
                    lavaGapMeters = max(lavaGapMeters, 60f)
                    onMessage?.invoke("Ракета! Лава отстала")
                    updateStatus()
                }
                TYPE_SHIELD -> {
                    o.used = true
                    shieldUntil = System.currentTimeMillis() + shieldMs
                    onMessage?.invoke("Щит на 15 секунд")
                    updateStatus()
                }
                TYPE_MAGNET -> {
                    o.used = true
                    magnetUntil = System.currentTimeMillis() + magnetMs
                    onMessage?.invoke("Магнит на 12 секунд")
                    updateStatus()
                }
                TYPE_PORTAL -> {
                    o.used = true
                    // портал переносит енота на 150 метров вперёд
                    val hopPx = 150f * 12f
                    worldX += hopPx
                    meters += 150f
                    boostUntil = System.currentTimeMillis() + 1600
                    onMessage?.invoke("Портал! +150 метров")
                    updateStatus()
                }
                TYPE_PUDDLE -> {
                    if (raccoonY < 8f) {
                        o.used = true
                        slowUntil = System.currentTimeMillis() + 1400
                        onMessage?.invoke("Грязная лужа — бег замедлился")
                    }
                }
                TYPE_BARREL, TYPE_ROCK, TYPE_CACTUS, TYPE_SNOWDRIFT -> {
                    if (raccoonY < o.h) hit("Бочка! −1 сердце")
                    else o.used = true
                }
                TYPE_LOG -> {
                    if (raccoonY < 52f) hit("Бревно! −1 сердце")
                    else o.used = true
                }
            }
        }

        // победа по метражу
        if (meters >= goalMeters && !levelWon && !gameOver) {
            levelWon = true
            lastCoins = coinsInLevel - coinsReported
            onLevelDone?.invoke(level, lastCoins)
            updateStatus()
            return
        }

        if (hurtFlash > 0f) hurtFlash -= dt * 2f
        updateStatus()
    }

    private fun inVerticalRange(o: Obj): Boolean = raccoonY < 150f

    private fun hit(text: String) {
        if (throwGraceMs > 0L) return
        if (System.currentTimeMillis() - lastHitMs < 1200L) return
        lastHitMs = System.currentTimeMillis()
        if (shieldUntil > System.currentTimeMillis()) {
            onMessage?.invoke("Щит выдержал")
            return
        }
        hearts--
        hurtFlash = 1f
        lavaGapMeters -= 3f
        onHurtSound?.invoke()
        onMessage?.invoke(text)
        if (hearts <= 0) die("Енот потерял все сердечки")
        updateStatus()
    }

    // одиночная смерть — через одну точку
    private fun die(reason: String) {
        if (gameOver) return
        gameOver = true
        confirmContinue = false
        deathReason = reason
        deathAtMs = System.currentTimeMillis()
        lastCoins = coinsInLevel - coinsReported
        onDied?.invoke(lastCoins)
        updateStatus()
    }

    // продолжить бег за монеты: сердца, лава отодвигается, енот жив
    fun continueRun(): Boolean {
        if (!gameOver) return false
        hearts = heartCount
        lavaGapMeters = 60f
        throwGraceMs = 2500L
        hurtFlash = 0f
        lastHitMs = 0L
        gameOver = false
        metersResumeMark = meters
        deathMs = 0L
        updateStatus()
        return true
    }

    fun deathCause(): String = deathReason

    /** Основное препятствие для прыжка: своё в каждой локации */
    private fun groundObstacle(): Int = when (loc) {
        Loc.DESERT -> TYPE_CACTUS
        Loc.WINTER -> TYPE_SNOWDRIFT
        else -> TYPE_BARREL
    }

    private fun spawnRow(x: Float) {
        val r = rnd.nextInt(100)
        when {
            r < 18 -> objects.add(Obj(x, groundObstacle(), 46f, 74f))
            r < 30 -> objects.add(Obj(x, TYPE_LOG, 90f, 44f))
            r < 40 -> objects.add(Obj(x, TYPE_LOG, 90f, 40f))
            r < 48 -> objects.add(Obj(x, groundObstacle(), 58f, 62f))
            r < 56 -> objects.add(Obj(x, TYPE_PUDDLE, 120f, 16f))
            r < 88 -> {
                // дорожка монет
                var cx = x
                // дорожка монет 30–45 штук — полегче собирать
                val count = 30 + rnd.nextInt(16)
                for (i in 0 until count) {
                    objects.add(Obj(cx, TYPE_COIN, 30f, 30f))
                    cx += 46f
                }
            }
            r < 87 -> objects.add(Obj(x, TYPE_ROCKET, 42f, 42f))
            r < 91 -> objects.add(Obj(x, TYPE_SHIELD, 42f, 42f))
            r < 94 -> objects.add(Obj(x, TYPE_MAGNET, 42f, 42f))
            else -> objects.add(Obj(x, TYPE_PORTAL, 56f, 76f))
        }
    }

    private fun updateStatus() {
        if (!attached) return
        onStatus?.invoke(
            "Уровень $level · ${loc.title}   $meters/2500 м   ♥ $hearts   Монеты: $coinsInLevel"
        )
    }

    private var attached = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attached = true
    }

    override fun onDetachedFromWindow() {
        attached = false
        super.onDetachedFromWindow()
    }

    // ---------------- Отрисовка ----------------
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        drawScene(c)
        if (gameOver) {
            drawGameOver(c)
        } else {
            drawDanger(c)
        }
    }

    private fun drawDanger(c: Canvas) {
        if (levelWon || gameOver) return
        if (lavaGapMeters > 20f) return
        val w = width.toFloat()
        val h = height.toFloat()
        val closeness = 1f - (lavaGapMeters / 20f).coerceIn(0f, 1f)
        val pulse = (0.6f + 0.4f * abs(sin((timeAnim / 220.0).toFloat())).toFloat()) * (0.7f + 0.3f * closeness)
        val frameW = 12f + 14f * pulse
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = frameW
        paint.color = ((140 * pulse).toInt() shl 24) or 0xFFFF1744.toInt()
        c.drawRect(frameW / 2f, frameW / 2f, w - frameW / 2f, h - frameW / 2f, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFFEEEE.toInt()
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = w * 0.042f
        c.drawText("БУРЯ БЛИЗКО", w / 2f, h * 0.16f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    // ── Проигрыш: своя анимация по локации — погоня догнала енота ──
    private fun drawDeathScene(c: Canvas, w: Float, h: Float) {
        val t = (deathMs / 1000f).coerceIn(0f, 2.4f)     // 0..2.4 с
        val groundY = h * 0.82f

        // 1. Тьма наползает из левого края (от погони) — нарастающая
        val dark = (t / 1.1f).coerceIn(0f, 1f)
        paint.style = Paint.Style.FILL
        paint.color = ((150 * dark).toInt() shl 24) or 0x000000
        c.drawRect(0f, 0f, w * (0.25f + 0.75f * dark), h, paint)

        // 2. Тряска кадра — первые полсекунды
        val shake = if (t < 0.6f) (1f - t / 0.6f) * 18f else 0f
        val sx = sin(deathMs / 22f).toFloat() * shake
        val sy = sin(deathMs / 17f).toFloat() * shake * 0.5f

        // 3. Сама стихия, догнавшая енота — в правой части, крупно
        when (loc) {
            Loc.DESERT -> drawLavaCatch(c, w, h, groundY, t, sx, sy)
            Loc.WINTER -> drawSnowCatch(c, w, h, groundY, t, sx, sy)
            Loc.JUNGLE -> drawSnakeCatch(c, w, h, groundY, t, sx, sy)
            else -> drawDustCatch(c, w, h, groundY, t, sx, sy)
        }

        // 4. Вспышка белым в момент удара
        if (t in 0.15f..0.55f) {
            val f = (1f - (t - 0.15f) / 0.4f).coerceIn(0f, 1f)
            paint.color = ((180 * f).toInt() shl 24) or 0xFFFFFF
            c.drawRect(0f, 0f, w, h, paint)
        }

        // 5. Енот падает и подпрыгивает — только первые 1.2 с
        if (t < 1.4f) {
            val p = (t / 1.4f)
            val rx = w * 0.30f - p * w * 0.10f
            val ry = groundY - (sin(p * 3.14f) * h * 0.10f)
            paint.color = 0xFF9E9E9E.toInt()
            c.drawCircle(rx + sx, ry + sy, h * 0.042f, paint)
            paint.color = 0xFF37474F.toInt()
            c.drawRoundRect(RectF(rx - h * 0.038f + sx, ry - h * 0.013f + sy, rx + h * 0.038f + sx, ry + h * 0.011f + sy), 8f, 8f, paint)
            // перечёркнутые глаза
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f
            paint.color = 0xFFFFFFFF.toInt()
            val e = h * 0.009f
            c.drawLine(rx - h * 0.022f + sx, ry - e + sy, rx - h * 0.006f + sx, ry + e + sy, paint)
            c.drawLine(rx - h * 0.006f + sx, ry - e + sy, rx - h * 0.022f + sx, ry + e + sy, paint)
            c.drawLine(rx + h * 0.006f + sx, ry - e + sy, rx + h * 0.022f + sx, ry + e + sy, paint)
            c.drawLine(rx + h * 0.022f + sx, ry - e + sy, rx + h * 0.006f + sx, ry + e + sy, paint)
            paint.style = Paint.Style.FILL
        }

        // 6. Крупная надпись — «поймали»
        if (t > 0.5f) {
            val a = ((t - 0.5f) / 0.5f).coerceIn(0f, 1f)
            paint.textAlign = Paint.Align.CENTER
            paint.color = ((a * 255).toInt() shl 24) or 0xFFFF5252.toInt()
            paint.textSize = w * 0.115f
            c.drawText("ПОЙМАЛИ", w / 2f, h * 0.30f, paint)
            paint.textAlign = Paint.Align.LEFT
        }
    }

    // Лава накрывает енота: поднимающийся поток с искрами
    private fun drawLavaCatch(c: Canvas, w: Float, h: Float, groundY: Float, t: Float, sx: Float, sy: Float) {
        val rise = (t / 0.9f).coerceIn(0f, 1f)
        val topY = groundY + h * 0.30f - rise * h * 0.55f
        // тело лавы
        paint.color = 0xFFFF6D00.toInt()
        c.drawRect(0f + sx, topY + sy, w + sx, h + sy, paint)
        // гребень волны
        paint.color = 0xFFFFB300.toInt()
        var x = -40f
        while (x < w + 40f) {
            val wave = sin((x / 90f) + deathMs / 140f).toFloat() * 16f * (1f - rise * 0.4f)
            c.drawCircle(x + sx, topY + wave + sy, 34f, paint)
            x += 52f
        }
        // светлая пена
        paint.color = 0xFFFFF176.toInt()
        x = 0f
        while (x < w) {
            val wave = sin((x / 70f) + deathMs / 100f).toFloat() * 13f
            c.drawCircle(x + sx, topY + wave - 6f + sy, 13f, paint)
            x += 64f
        }
        // искры
        paint.color = 0xFFFFD54F.toInt()
        for (i in 0..11) {
            val px = (i * 97f + deathMs / 8f) % w
            val py = topY - ((i * 53f + deathMs / 6f) % (h * 0.35f))
            c.drawCircle(px + sx, py + sy, 3f + (i % 3), paint)
        }
        // дым сверху
        paint.color = 0x5537474F
        for (i in 0..5) {
            val px = (i * 141f + deathMs / 14f) % w
            val py = topY - h * 0.10f - ((i * 37f + deathMs / 11f) % (h * 0.18f))
            c.drawCircle(px + sx, py + sy, 30f + (i % 4) * 9f, paint)
        }
    }

    // Снежная буря накрывает: белые вихри и вой ветра полосами
    private fun drawSnowCatch(c: Canvas, w: Float, h: Float, groundY: Float, t: Float, sx: Float, sy: Float) {
        val rise = (t / 0.8f).coerceIn(0f, 1f)
        // белая стена
        paint.color = ((190 * rise).toInt() shl 24) or 0xE8F4FF.toInt()
        c.drawRect(w * (1f - rise) + sx, 0f + sy, w + sx, h + sy, paint)

        // завихрения — кольца
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 9f
        paint.color = 0xCCFFFFFF.toInt()
        for (i in 0..4) {
            val cx0 = w * (0.55f + i * 0.10f)
            val cy0 = h * (0.30f + (i % 3) * 0.18f)
            val r = (h * 0.06f) * (1f + sin(deathMs / 200f + i).toFloat() * 0.35f)
            c.drawCircle(cx0 + sx, cy0 + sy, r, paint)
        }
        paint.style = Paint.Style.FILL

        // полосы ветра
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = 0x99FFFFFF.toInt()
        for (i in 0..7) {
            val y0 = ((i * 71f + deathMs / 5f) % h)
            val len = w * (0.12f + (i % 3) * 0.06f)
            c.drawLine(w * 0.15f + sx, y0 + sy, w * 0.15f + len + sx, y0 + 22f + sy, paint)
        }
        paint.style = Paint.Style.FILL

        // крупные снежинки
        for (i in 0..17) {
            val px = (i * 61f + deathMs / 4f) % w
            val py = (i * 43f + deathMs / 3f) % h
            paint.color = 0xEEFFFFFF.toInt()
            c.drawCircle(px + sx, py + sy, 4f + (i % 3), paint)
        }
    }

    // Питон бросается вперёд и обвивает
    private fun drawSnakeCatch(c: Canvas, w: Float, h: Float, groundY: Float, t: Float, sx: Float, sy: Float) {
        val reach = (t / 0.9f).coerceIn(0f, 1f)
        val headX = w + w * 0.30f - reach * w * 0.75f
        val headY = groundY - h * 0.16f

        // тело — синусоида от края экрана к голове
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = h * 0.075f
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = 0xFF2E7D32.toInt()
        val path = Path()
        path.moveTo(w + 60f + sx, groundY + h * 0.20f + sy)
        var prevX = w + 60f
        var prevY = groundY + h * 0.20f
        val steps = 14
        for (i in 1..steps) {
            val f = i / steps.toFloat()
            val px = prevX + (headX - prevX) * (1f / (steps - i + 1).coerceAtLeast(1))
            val px2 = w + 60f + (headX - (w + 60f)) * f
            val py = groundY + h * 0.20f - sin(f * 7f + deathMs / 110f).toFloat() * h * 0.10f - (groundY + h * 0.20f - headY) * f
            path.lineTo(px2 + sx, py + sy)
            prevX = px2; prevY = py
        }
        c.drawPath(path, paint)

        // светлая полоса по спине
        paint.strokeWidth = h * 0.022f
        paint.color = 0xFF8BC34A.toInt()
        c.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT

        // глаза питона — жёлтые, зрачок-щель
        paint.color = 0xFFFFEB3B.toInt()
        c.drawCircle(headX - h * 0.030f + sx, headY - h * 0.020f + sy, h * 0.026f, paint)
        c.drawCircle(headX + h * 0.030f + sx, headY - h * 0.020f + sy, h * 0.026f, paint)
        paint.color = 0xFF000000.toInt()
        c.drawRect(headX - h * 0.036f + sx, headY - h * 0.038f + sy, headX - h * 0.032f + sx, headY - h * 0.002f + sy, paint)
        c.drawRect(headX + h * 0.032f + sx, headY - h * 0.038f + sy, headX + h * 0.036f + sx, headY - h * 0.002f + sy, paint)

        // пасть
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 7f
        paint.color = 0xFFB71C1C.toInt()
        c.drawArc(RectF(headX - h * 0.055f + sx, headY - h * 0.05f + sy, headX + h * 0.055f + sx, headY + h * 0.055f + sy), 20f, 140f, false, paint)
        paint.style = Paint.Style.FILL

        // раздвоенный язык — мелькает
        if (sin(deathMs / 70f) > 0.3f) {
            paint.color = 0xFFFF1744.toInt()
            val lx = headX + sx
            val ly = headY + h * 0.055f + sy
            c.drawRect(lx - 4f, ly, lx + 4f, ly + h * 0.075f, paint)
            c.drawRect(lx - 4f, ly + h * 0.070f, lx - 14f, ly + h * 0.095f, paint)
            c.drawRect(lx + 4f, ly + h * 0.070f, lx + 14f, ly + h * 0.095f, paint)
        }
    }

    // Сафари: пыльный вихрь накрывает енота
    private fun drawDustCatch(c: Canvas, w: Float, h: Float, groundY: Float, t: Float, sx: Float, sy: Float) {
        val reach = (t / 1.0f).coerceIn(0f, 1f)

        // стена пыли с правого края наезжает на кадр
        val wallW = w * (0.15f + reach * 0.55f)
        val right = w - wallW * 0.35f
        val tt = deathMs / 140.0

        // клубы снизу вверх, мельче кверху
        val layers = arrayOf(0xD6BA80, 0xC4A060, 0xA88248)
        for (idx in layers.indices) {
            val inset = idx * wallW * 0.10f
            val xShift = idx * 6f
            var y = groundY + h * 0.10f
            var k = 0
            while (y > -h * 0.15f) {
                val up = ((groundY + h * 0.10f - y) / (h * 0.9f)).coerceIn(0f, 1f)
                val r = (wallW * 0.55f) * (1f - up * 0.72f) + 18f
                val x = right - inset + sin((tt + k * 0.9 + idx).toFloat()) * 14f + xShift
                paint.color = (220 shl 24) or layers[idx]
                c.drawCircle(x + sx, y + sy, r, paint)
                y -= r * 0.62f
                k++
            }
        }

        // воронка — уходящие вверх спирали, крутятся
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 8f
        paint.color = 0x99E8CE96.toInt()
        for (k in 0 until 7) {
            val cy = groundY - h * (0.05f + k * 0.13f) + sy
            val rr = wallW * (0.34f + 0.06f * k)
            val spin = deathMs / 60f + k * 0.7f
            val off = sin(spin.toFloat()) * 18f
            c.drawArc(
                RectF(right - rr - off + sx, cy - rr * 0.60f, right + rr * 0.45f - off + sx, cy + rr * 0.60f),
                190f, 150f, false, paint
            )
        }
        // верх воронки — закрученная воронка к небу
        paint.strokeWidth = 6f
        paint.color = 0x77FFF3D6.toInt()
        for (k in 0 until 4) {
            val cx0 = right - wallW * 0.15f + sin((deathMs / 90f + k).toFloat()) * 30f + sx
            val cy0 = -h * 0.10f + k * h * 0.09f + sy
            val rr = h * (0.10f + k * 0.03f)
            c.drawArc(RectF(cx0 - rr, cy0 - rr * 0.5f, cx0 + rr, cy0 + rr * 0.5f), 200f + k * 20f, 200f, false, paint)
        }
        paint.style = Paint.Style.FILL

        // песчинки, летящие из стены вперёд
        for (k in 0 until 70) {
            val phase = (((deathMs / 420.0) + k * 0.137) % 1.0).toFloat()
            val px = right - phase * (wallW * 1.4f) + sx
            val py = groundY - ((k * 37) % (h * 0.80f).toInt()).toFloat() + sin((phase * 8f + k).toFloat()) * 10f + sy
            val a = (210 * (1.0 - phase)).toInt().coerceIn(0, 255)
            paint.color = (a shl 24) or 0xFFE2C891.toInt()
            c.drawCircle(px, py, 2.5f + (k % 3), paint)
        }

        // мелкая пыль по всему экрану — воздух густой
        for (k in 0 until 25) {
            val px = ((k * 91f + deathMs / 9f) % w)
            val py = ((k * 53f + deathMs / 13f) % h)
            paint.color = 0x44E2C891
            c.drawCircle(px + sx, py + sy, 3f + (k % 4), paint)
        }
    }


    private fun drawGameOver(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()

        // анимация «погоня догнала» — своя для каждой локации
        if (deathMs < 2400L) {
            paint.style = Paint.Style.FILL
            drawDeathScene(c, w, h)
        }

        // затемнение — без причины, монет и метров
        paint.style = Paint.Style.FILL
        val veil = if (deathMs < 2400L) ((deathMs / 2400f) * 0xF2).toInt() else 0xF2
        paint.color = (veil shl 24)
        c.drawRect(0f, 0f, w, h, paint)

        val elapsed = System.currentTimeMillis() - deathAtMs
        val canChoose = elapsed >= 5000L

        val btnTop = h * 0.44f
        val btnBottom = h * 0.55f
        val half = w / 2f
        val pad = w * 0.05f

        if (!canChoose) {
            val left = ((5000L - elapsed) / 1000L) + 1L
            paint.textAlign = Paint.Align.CENTER
            paint.color = 0xFFFFD277.toInt()
            paint.textSize = w * 0.050f
            c.drawText("Подождите $left с…", w / 2f, h * 0.40f, paint)

            val p = (elapsed / 5000f).coerceIn(0f, 1f)
            val bl = w * 0.25f
            val br = w * 0.75f
            val by = h * 0.60f
            paint.color = 0x44FFFFFF
            c.drawRoundRect(RectF(bl, by, br, by + 12f), 6f, 6f, paint)
            paint.color = 0xFFFFD277.toInt()
            c.drawRoundRect(RectF(bl, by, bl + (br - bl) * p, by + 12f), 6f, 6f, paint)
        } else {
            // кнопки бледнеют, пока идёт подтверждение
            val dim = if (confirmContinue) 0x66FFFFFF else 0xFFFFFFFF.toInt()

            paint.style = Paint.Style.FILL
            paint.color = if (confirmContinue) 0xFF2F4A31.toInt() else 0xFF43A047.toInt()
            c.drawRoundRect(RectF(pad, btnTop, half - pad / 2f, btnBottom), 16f, 16f, paint)
            paint.textAlign = Paint.Align.CENTER
            paint.color = dim
            paint.textSize = w * 0.042f
            c.drawText("Продолжить", (pad + half - pad / 2f) / 2f, btnTop + (btnBottom - btnTop) * 0.42f, paint)
            paint.textSize = w * 0.032f
            c.drawText("100 монет", (pad + half - pad / 2f) / 2f, btnTop + (btnBottom - btnTop) * 0.78f, paint)

            paint.color = if (confirmContinue) 0xFF2E3552.toInt() else 0xFF5C6BC0.toInt()
            c.drawRoundRect(RectF(half + pad / 2f, btnTop, w - pad, btnBottom), 16f, 16f, paint)
            paint.color = dim
            paint.textSize = w * 0.042f
            c.drawText("Заново", (half + pad / 2f + w - pad) / 2f, btnTop + (btnBottom - btnTop) * 0.58f, paint)
        }

        // ── подтверждение списания ──
        if (confirmContinue) {
            paint.style = Paint.Style.FILL
            paint.color = 0xF0000000.toInt()
            c.drawRect(0f, 0f, w, h, paint)

            val t = h * 0.30f
            val b = h * 0.55f
            val l = w * 0.10f
            val r = w * 0.90f
            paint.color = 0xFF1E1E28.toInt()
            c.drawRoundRect(RectF(l, t, r, b), 20f, 20f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f
            paint.color = 0xFFFFD277.toInt()
            c.drawRoundRect(RectF(l, t, r, b), 20f, 20f, paint)
            paint.style = Paint.Style.FILL

            paint.textAlign = Paint.Align.CENTER
            paint.color = 0xFFFFFFFF.toInt()
            paint.textSize = w * 0.052f
            c.drawText("Списать 100 монет?", w / 2f, t + (b - t) * 0.24f, paint)
            paint.textSize = w * 0.038f
            paint.color = 0xCCFFFFFF.toInt()
            c.drawText("Сердечки вернутся", w / 2f, t + (b - t) * 0.42f, paint)

            val yTop = t + (b - t) * 0.56f
            val yBottom = b - (b - t) * 0.12f
            val mid = w / 2f
            val gap = w * 0.04f

            paint.color = 0xFF43A047.toInt()
            c.drawRoundRect(RectF(l + gap, yTop, mid - gap / 2f, yBottom), 14f, 14f, paint)
            paint.color = 0xFFFFFFFF.toInt()
            paint.textSize = w * 0.044f
            c.drawText("Да", (l + gap + mid - gap / 2f) / 2f, yTop + (yBottom - yTop) * 0.65f, paint)

            paint.color = 0xFFB03030.toInt()
            c.drawRoundRect(RectF(mid + gap / 2f, yTop, r - gap, yBottom), 14f, 14f, paint)
            paint.color = 0xFFFFFFFF.toInt()
            c.drawText("Нет", (mid + gap / 2f + r - gap) / 2f, yTop + (yBottom - yTop) * 0.65f, paint)
        }

        paint.textAlign = Paint.Align.LEFT
    }
    private fun drawScene(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val groundY = h * 0.82f

        if (introRunning) { drawIntro(c, w, h); return }

        // небо градиентом из полос
        paint.style = Paint.Style.FILL
        val steps = 24
        for (i in 0 until steps) {
            val f = i / steps.toFloat()
            paint.color = blend(loc.sky, loc.skyLow, f)
            c.drawRect(0f, h * 0.1f * f, w, h * 0.1f * (f + 1), paint)
        }
        c.drawRect(0f, h * 0.1f * steps, w, groundY, paint)

        // дальний фон: холмы/дюны
        paint.color = withAlpha(loc.groundDark, 0.45f)
        var bx = -((worldX * 0.15f) % 600f)
        while (bx < w + 600f) {
            c.drawOval(RectF(bx, groundY - h * 0.18f, bx + 520f, groundY + h * 0.05f), paint)
            bx += 420f
        }

        // земля
        paint.color = loc.ground
        c.drawRect(0f, groundY, w, h, paint)
        paint.color = loc.groundDark
        c.drawRect(0f, groundY, w, groundY + 8f, paint)

        // текстура земли
        paint.color = withAlpha(loc.groundDark, 0.35f)
        var gx = -(worldX % 120f)
        while (gx < w) {
            c.drawRect(gx, groundY + 24f, gx + 46f, groundY + 30f, paint)
            gx += 120f
        }

        // объекты
        for (o in objects) {
            if (o.used && o.type != TYPE_COIN) continue
            if (o.used && o.type == TYPE_COIN) continue
            val sx = o.x - worldX + w * 0.28f
            if (sx < -200f || sx > w + 200f) continue
            drawObj(c, o, sx, groundY)
        }

        drawChase(c, w, h, groundY)
        drawRaccoon(c, w, groundY)

        // HUD
        drawHud(c, w, h)

        if (paused) overlay(c, w, h, "Пауза")
    }

    private fun drawObj(c: Canvas, o: Obj, sx: Float, groundY: Float) {
        paint.style = Paint.Style.FILL
        when (o.type) {
            TYPE_BARREL -> {
                val bl = sx - o.w / 2
                val br = sx + o.w / 2
                val bt = groundY - o.h
                // тень под бочкой
                paint.color = 0x55000000
                c.drawOval(RectF(bl - 4f, groundY - 8f, br + 4f, groundY + 8f), paint)
                // тёмная обводка — контраст с землёй
                paint.color = 0xFF1A0F0A.toInt()
                c.drawRoundRect(RectF(bl - 3f, bt - 3f, br + 3f, groundY + 3f), 14f, 14f, paint)
                // корпус ярче
                paint.color = 0xFFC98A4B.toInt()
                c.drawRoundRect(RectF(bl, bt, br, groundY), 12f, 12f, paint)
                // обручи
                paint.color = 0xFF7A4A15.toInt()
                c.drawRect(bl, bt + o.h * 0.22f, br, bt + o.h * 0.34f, paint)
                c.drawRect(bl, bt + o.h * 0.66f, br, bt + o.h * 0.78f, paint)
                // вертикальная доска
                paint.color = 0x66FFFFFF
                c.drawRect(sx - 3f, bt + 6f, sx + 3f, groundY - 6f, paint)
                // блик сверху слева
                paint.color = 0x88FFE0B2.toInt()
                c.drawRoundRect(RectF(bl + 6f, bt + 6f, bl + 14f, groundY - 8f), 4f, 4f, paint)
                // предупреждающая полоса сверху
                paint.color = 0xFFFFD54F.toInt()
                c.drawRoundRect(RectF(bl, bt - 1f, br, bt + o.h * 0.12f), 8f, 8f, paint)
            }
            TYPE_CACTUS -> {
                val cl = sx - o.w / 2
                val cr = sx + o.w / 2
                val ct = groundY - o.h
                val cw = (cr - cl) * 0.42f
                val midX = sx

                // тень
                paint.color = 0x55000000
                c.drawOval(RectF(cl - 6f, groundY - 8f, cr + 6f, groundY + 8f), paint)

                // тёмная обводка всего кактуса
                val back = Paint(paint)
                back.style = Paint.Style.STROKE
                back.strokeWidth = 7f
                back.color = 0xFF1B4D1B.toInt()
                back.strokeJoin = Paint.Join.ROUND

                // тело
                paint.color = 0xFF2E7D32.toInt()
                val body = RectF(midX - cw / 2, ct + 6f, midX + cw / 2, groundY)
                c.drawRoundRect(body, cw / 2, cw / 2, paint)
                c.drawRoundRect(body, cw / 2, cw / 2, back)

                // левая рука
                val larm = RectF(cl + 2f, ct + o.h * 0.42f, cl + 2f + cw * 0.8f, ct + o.h * 0.42f + cw * 0.8f)
                c.drawRoundRect(larm, cw * 0.4f, cw * 0.4f, paint)
                c.drawRoundRect(larm, cw * 0.4f, cw * 0.4f, back)
                val lup = RectF(cl + 2f, ct + o.h * 0.26f, cl + 2f + cw * 0.7f, ct + o.h * 0.55f)
                c.drawRoundRect(lup, cw * 0.35f, cw * 0.35f, paint)
                c.drawRoundRect(lup, cw * 0.35f, cw * 0.35f, back)

                // правая рука
                val rarm = RectF(cr - 2f - cw * 0.8f, ct + o.h * 0.55f, cr - 2f, ct + o.h * 0.55f + cw * 0.8f)
                c.drawRoundRect(rarm, cw * 0.4f, cw * 0.4f, paint)
                c.drawRoundRect(rarm, cw * 0.4f, cw * 0.4f, back)
                val rup = RectF(cr - 2f - cw * 0.7f, ct + o.h * 0.38f, cr - 2f, ct + o.h * 0.68f)
                c.drawRoundRect(rup, cw * 0.35f, cw * 0.35f, paint)
                c.drawRoundRect(rup, cw * 0.35f, cw * 0.35f, back)

                // светлый блик по центру тела
                paint.color = 0xFF66BB6A.toInt()
                c.drawRoundRect(RectF(midX - cw * 0.18f, ct + o.h * 0.14f, midX + cw * 0.02f, groundY - o.h * 0.06f), cw * 0.1f, cw * 0.1f, paint)

                // иголки
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3f
                paint.color = 0xFFEDE7B0.toInt()
                for (i in 0..5) {
                    val iy = ct + o.h * (0.20f + i * 0.13f)
                    c.drawLine(midX - cw * 0.5f, iy, midX - cw * 0.72f, iy - 6f, paint)
                    c.drawLine(midX + cw * 0.5f, iy, midX + cw * 0.72f, iy - 6f, paint)
                }
                paint.style = Paint.Style.FILL

                // румяный цветок на макушке
                paint.color = 0xFFFF4081.toInt()
                c.drawCircle(midX, ct + o.h * 0.08f, cw * 0.30f, paint)
                paint.color = 0xFFFFEB3B.toInt()
                c.drawCircle(midX, ct + o.h * 0.08f, cw * 0.13f, paint)
            }
            TYPE_SNOWDRIFT -> {
                val sl = sx - o.w / 2
                val sr = sx + o.w / 2
                val st = groundY - o.h

                // тень
                paint.color = 0x44000000
                c.drawOval(RectF(sl - 8f, groundY - 10f, sr + 8f, groundY + 10f), paint)

                // основание сугроба — три наложенных полукруга
                paint.color = 0xFFBBDEFB.toInt()
                c.drawOval(RectF(sl - 4f, st, sr + 4f, groundY + 14f), paint)

                paint.color = 0xFFE3F2FD.toInt()
                c.drawOval(RectF(sl + o.w * 0.06f, st + o.h * 0.22f, sr - o.w * 0.06f, groundY + 6f), paint)

                paint.color = 0xFFFFFFFF.toInt()
                val top = RectF(sx - o.w * 0.36f, st - o.h * 0.10f, sx + o.w * 0.36f, st + o.h * 0.65f)
                c.drawOval(top, paint)

                // голубая тень снизу-справа
                paint.color = 0x55A8C8E8
                c.drawOval(RectF(sx + o.w * 0.02f, st + o.h * 0.30f, sr + 2f, groundY + 4f), paint)

                // блики-снежинки
                paint.color = 0xCCFFFFFF.toInt()
                c.drawCircle(sx - o.w * 0.20f, st + o.h * 0.34f, 5f, paint)
                c.drawCircle(sx + o.w * 0.14f, st + o.h * 0.55f, 4f, paint)
                c.drawCircle(sx - o.w * 0.02f, st + o.h * 0.12f, 3.5f, paint)
            }
            TYPE_LOG -> {
                paint.color = 0xFF795548.toInt()
                c.drawRoundRect(RectF(sx - o.w / 2, groundY - o.h, sx + o.w / 2, groundY), 18f, 18f, paint)
                paint.color = 0xFF5D4037.toInt()
                c.drawCircle(sx + o.w / 2 - 10f, groundY - o.h / 2, o.h * 0.34f, paint)
            }
            TYPE_ROCK -> {
                paint.color = 0xFF9E9E9E.toInt()
                c.drawOval(RectF(sx - o.w / 2, groundY - o.h, sx + o.w / 2, groundY), paint)
                paint.color = 0xFF757575.toInt()
                c.drawOval(RectF(sx - o.w / 4, groundY - o.h * 0.8f, sx + o.w / 8, groundY - o.h * 0.3f), paint)
            }
            TYPE_PUDDLE -> {
                val pl = sx - o.w / 2
                val pr = sx + o.w / 2
                // светлый ободок-предупреждение
                paint.color = 0xFFFFF176.toInt()
                c.drawOval(RectF(pl - 5f, groundY - 12f, pr + 5f, groundY + 20f), paint)
                // сама лужа — тёмная, контрастная
                paint.color = 0xFF3E2723.toInt()
                c.drawOval(RectF(pl, groundY - 6f, pr, groundY + 12f), paint)
                // грязно-жёлтые пузыри
                paint.color = 0xFF6D4C41.toInt()
                c.drawOval(RectF(sx - o.w / 4, groundY - 2f, sx + o.w / 5, groundY + 8f), paint)
                // блик на поверхности
                paint.color = 0x66FFECB3.toInt()
                c.drawOval(RectF(pl + o.w * 0.12f, groundY - 4f, pl + o.w * 0.40f, groundY + 4f), paint)
                // пузырьки
                paint.color = 0xAAFFF59D.toInt()
                c.drawCircle(sx + o.w * 0.25f, groundY + 1f, 3.5f, paint)
                c.drawCircle(sx - o.w * 0.18f, groundY + 4f, 2.5f, paint)
            }
            TYPE_PORTAL -> {
                val pcy = groundY - o.h * 0.62f
                val pulse = (0.85f + 0.15f * sin((timeAnim / 180.0).toFloat()))
                paint.color = 0x3329B6F6
                c.drawOval(RectF(sx - 34f * pulse, pcy - 46f * pulse, sx + 34f * pulse, pcy + 46f * pulse), paint)
                paint.color = 0xFF7C4DFF.toInt()
                c.drawOval(RectF(sx - 26f, pcy - 38f, sx + 26f, pcy + 38f), paint)
                paint.color = 0xFF40C4FF.toInt()
                c.drawOval(RectF(sx - 17f, pcy - 28f, sx + 17f, pcy + 28f), paint)
                paint.color = 0xFFE1F5FE.toInt()
                c.drawOval(RectF(sx - 7f, pcy - 14f, sx + 7f, pcy + 14f), paint)
            }
            TYPE_COIN -> {
                val spin = abs(sin((timeAnim / 160.0).toFloat())).toFloat().coerceAtLeast(0.15f)
                val cy = groundY - 95f + o.magnetY
                paint.color = 0xFFFFC107.toInt()
                c.drawOval(RectF(sx - 15f * spin, cy - 15f, sx + 15f * spin, cy + 15f), paint)
                paint.color = 0xFFFFE082.toInt()
                c.drawOval(RectF(sx - 8f * spin, cy - 5f, sx + 6f * spin, cy + 5f), paint)
            }
            TYPE_ROCKET -> {
                paint.color = 0xFFFF7043.toInt()
                val body = Path()
                body.moveTo(sx + 18f, groundY - 150f)
                body.lineTo(sx - 14f, groundY - 175f)
                body.lineTo(sx - 14f, groundY - 120f)
                body.close()
                c.drawPath(body, paint)
                paint.color = 0xFFFFEB3B.toInt()
                c.drawCircle(sx - 16f, groundY - 147f, 8f, paint)
            }
            TYPE_SHIELD -> {
                paint.color = 0xFF42A5F5.toInt()
                val sh = Path()
                sh.moveTo(sx, groundY - 180f)
                sh.lineTo(sx + 20f, groundY - 168f)
                sh.lineTo(sx + 20f, groundY - 140f)
                sh.lineTo(sx, groundY - 118f)
                sh.lineTo(sx - 20f, groundY - 140f)
                sh.lineTo(sx - 20f, groundY - 168f)
                sh.close()
                c.drawPath(sh, paint)
                paint.color = 0xFFBBDEFB.toInt()
                c.drawCircle(sx, groundY - 152f, 7f, paint)
            }
            TYPE_MAGNET -> {
                // подкова: красная дуга с белыми полюсами
                val cy = groundY - 148f
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 12f
                paint.color = 0xFFE53935.toInt()
                c.drawArc(RectF(sx - 20f, cy - 22f, sx + 20f, cy + 18f), 180f, 180f, false, paint)
                c.drawLine(sx - 20f, cy - 2f, sx - 20f, cy + 16f, paint)
                c.drawLine(sx + 20f, cy - 2f, sx + 20f, cy + 16f, paint)
                paint.color = 0xFFFAFAFA.toInt()
                c.drawLine(sx - 20f, cy + 12f, sx - 20f, cy + 18f, paint)
                c.drawLine(sx + 20f, cy + 12f, sx + 20f, cy + 18f, paint)
                paint.style = Paint.Style.FILL
                // сияние
                paint.color = 0x33AB47BC
                c.drawCircle(sx, cy, 30f, paint)
            }
        }
    }

    private fun drawChase(c: Canvas, w: Float, h: Float, groundY: Float) {
        when {
            loc == Loc.WINTER -> drawSnowStorm(c, w, h, groundY)
            loc.chase == 1 -> drawSnake(c, w, h, groundY)
            loc.chase == 2 -> drawDustStorm(c, w, h, groundY)
            else -> drawLava(c, w, h, groundY)
        }
    }

    // ── снежная буря для зимних уровней ─────────────
    // ── Заставка начала уровня: енот ложится спать, ему снится бег ──
    private fun drawIntro(c: Canvas, w: Float, h: Float) {
        val t = introMs / 1000f                 // секунды
        val cx = w / 2f
        val groundY = h * 0.78f

        // 0.0–1.3 ночь и кровать · 1.3–2.5 сон начинается · 2.5–4.2 пробуждение
        val dreamStart = 1.3f
        val wakeAt = 2.8f

        // фон: ночная комната, к утру светлеет
        val dawn = ((t - wakeAt) / (introTotal / 1000f - wakeAt)).coerceIn(0f, 1f)
        paint.style = Paint.Style.FILL
        paint.color = blend(0xFF16213E.toInt(), 0xFFFFD9A0.toInt(), dawn)
        c.drawRect(0f, 0f, w, h, paint)

        // пол
        paint.color = blend(0xFF2A2440.toInt(), 0xFFD9A45B.toInt(), dawn)
        c.drawRect(0f, groundY, w, h, paint)

        // окно со звёздами
        val wx = w * 0.10f
        val wy = h * 0.14f
        val ww = w * 0.24f
        val wh = h * 0.20f
        paint.color = blend(0xFF0F1630.toInt(), 0xFFBBDEFB.toInt(), dawn)
        c.drawRoundRect(RectF(wx, wy, wx + ww, wy + wh), 10f, 10f, paint)
        if (dawn < 0.85f) {
            paint.color = 0xEEFFFFFF.toInt()
            for (i in 0..5) {
                val sx0 = wx + ww * (0.12f + i * 0.15f)
                val sy0 = wy + wh * (0.22f + (i % 3) * 0.22f)
                val tw = 2.5f + sin(t * 4f + i).toFloat() * 1.4f
                c.drawCircle(sx0, sy0, tw, paint)
            }
            // луна
            paint.color = 0xFFFFF59D.toInt()
            c.drawCircle(wx + ww * 0.74f, wy + wh * 0.30f, wh * 0.13f, paint)
            paint.color = blend(0xFF0F1630.toInt(), 0xFFBBDEFB.toInt(), dawn)
            c.drawCircle(wx + ww * 0.80f, wy + wh * 0.25f, wh * 0.11f, paint)
        }
        // рама
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 8f
        paint.color = blend(0xFF6D4C41.toInt(), 0xFF8D6E63.toInt(), dawn)
        c.drawRoundRect(RectF(wx, wy, wx + ww, wy + wh), 10f, 10f, paint)
        paint.style = Paint.Style.FILL

        // сон: облако-пузырь, растёт и тает
        if (t > dreamStart) {
            val grow = ((t - dreamStart) / 0.6f).coerceIn(0f, 1f)
            val fade = if (t > wakeAt) (1f - (t - wakeAt) / 0.7f).coerceIn(0f, 1f) else 1f
            val a = (grow * fade * 255).toInt()
            if (a > 10) {
                drawDreamBubble(c, w, h, a, t)
            }
        }

        // кровать
        val bw = w * 0.62f
        val bh = h * 0.16f
        val bx = cx - bw / 2f
        val by = groundY - bh

        // ножки
        paint.color = 0xFF5D4037.toInt()
        c.drawRect(bx + bw * 0.04f, by + bh * 0.85f, bx + bw * 0.09f, groundY + h * 0.03f, paint)
        c.drawRect(bx + bw * 0.91f, by + bh * 0.85f, bx + bw * 0.96f, groundY + h * 0.03f, paint)

        // спинка
        paint.color = 0xFF795548.toInt()
        c.drawRoundRect(RectF(bx, by - h * 0.10f, bx + bw * 0.10f, by + bh), 10f, 10f, paint)

        // матрас
        paint.color = 0xFFECEFF1.toInt()
        c.drawRoundRect(RectF(bx, by, bx + bw, by + bh * 0.75f), 16f, 16f, paint)

        // одеяло
        paint.color = 0xFFE53935.toInt()
        c.drawRoundRect(RectF(bx + bw * 0.26f, by + bh * 0.10f, bx + bw, by + bh * 0.92f), 18f, 18f, paint)
        paint.color = 0xFFC62828.toInt()
        c.drawRect(bx + bw * 0.26f, by + bh * 0.10f, bx + bw, by + bh * 0.22f, paint)

        // подушка
        paint.color = 0xFFFFFFFF.toInt()
        c.drawRoundRect(RectF(bx + bw * 0.06f, by + bh * 0.06f, bx + bw * 0.34f, by + bh * 0.46f), 18f, 18f, paint)

        // енот спит: дыхание — плавное покачивание
        val breath = sin(t * 3.2f).toFloat() * 3f
        val hx = bx + bw * 0.20f
        val hy = by + bh * 0.34f + breath

        paint.color = 0xFF9E9E9E.toInt()
        c.drawCircle(hx, hy, h * 0.045f, paint)
        // маска
        paint.color = 0xFF37474F.toInt()
        c.drawRoundRect(RectF(hx - h * 0.040f, hy - h * 0.014f, hx + h * 0.040f, hy + h * 0.012f), 8f, 8f, paint)
        // закрытые глаза — дуги
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3.5f
        paint.color = 0xFFFFFFFF.toInt()
        c.drawArc(RectF(hx - h * 0.026f, hy - h * 0.012f, hx - h * 0.004f, hy + h * 0.010f), 200f, 140f, false, paint)
        c.drawArc(RectF(hx + h * 0.004f, hy - h * 0.012f, hx + h * 0.026f, hy + h * 0.010f), 200f, 140f, false, paint)
        paint.style = Paint.Style.FILL
        // нос
        paint.color = 0xFF5D4037.toInt()
        c.drawCircle(hx, hy + h * 0.014f, 4f, paint)
        // ушки
        paint.color = 0xFF8D6E63.toInt()
        c.drawCircle(hx - h * 0.032f, hy - h * 0.036f, h * 0.016f, paint)
        c.drawCircle(hx + h * 0.032f, hy - h * 0.040f, h * 0.016f, paint)

        // «Z» — енот спит
        if (t < wakeAt) {
            paint.color = 0xCCFFFFFF.toInt()
            paint.textAlign = Paint.Align.CENTER
            for (i in 0..2) {
                val p = ((t * 0.55f + i * 0.33f) % 1f)
                val al = ((1f - p) * 200).toInt().coerceIn(0, 200)
                paint.color = (al shl 24) or 0xFFFFFF
                paint.textSize = h * (0.030f + p * 0.024f)
                c.drawText("z", hx + h * 0.06f + p * h * 0.05f, hy - h * 0.06f - p * h * 0.11f, paint)
            }
            paint.textAlign = Paint.Align.LEFT
        }

        // подпись
        paint.textAlign = Paint.Align.CENTER
        paint.color = blend(0xFFFFFFFF.toInt(), 0xFF3E2723.toInt(), dawn)
        paint.textSize = w * 0.052f
        val cap = when {
            t < dreamStart -> "Енот ложится спать…"
            t < wakeAt -> "…и видит во сне погоню"
            else -> "Пора бежать!"
        }
        c.drawText("Уровень $level · ${loc.title}", cx, h * 0.20f, paint)
        paint.textSize = w * 0.044f
        paint.color = blend(0xFFFFF176.toInt(), 0xFF6D4C41.toInt(), dawn)
        c.drawText(cap, cx, h * 0.26f, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    // Облако сна с мини-сценой бега
    private fun drawDreamBubble(c: Canvas, w: Float, h: Float, alpha: Int, t: Float) {
        val cx = w * 0.55f
        val cy = h * 0.34f
        val rw = w * 0.30f
        val rh = h * 0.13f

        // хвостики пузыря — три круга к голове енота
        paint.color = (alpha shl 24) or 0xFFFFFF
        c.drawCircle(w * 0.40f, h * 0.52f, h * 0.016f, paint)
        c.drawCircle(w * 0.44f, h * 0.47f, h * 0.022f, paint)
        c.drawCircle(w * 0.48f, h * 0.41f, h * 0.028f, paint)

        // само облако
        paint.color = (alpha shl 24) or 0xFFFFFF
        c.drawRoundRect(RectF(cx - rw, cy - rh, cx + rw, cy + rh), rh, rh, paint)
        c.drawCircle(cx - rw * 0.55f, cy - rh * 0.55f, rh * 0.75f, paint)
        c.drawCircle(cx + rw * 0.45f, cy - rh * 0.60f, rh * 0.65f, paint)

        // внутри — мини-пейзаж
        val il = cx - rw * 0.82f
        val ir = cx + rw * 0.82f
        val ib = cy + rh * 0.62f
        val it = cy - rh * 0.55f

        // небо сна
        paint.color = (alpha shl 24) or (loc.sky and 0xFFFFFF)
        c.drawRect(il, it, ir, ib, paint)
        // земля
        paint.color = (alpha shl 24) or (loc.ground and 0xFFFFFF)
        c.drawRect(il, ib - rh * 0.22f, ir, ib, paint)

        // бегущий енот
        val run = ((t * 260f) % (ir - il))
        val rx = il + run
        val ry = ib - rh * 0.22f
        val bob = sin(t * 12f).toFloat() * 2.5f

        paint.color = (alpha shl 24) or 0xFF9E9E9E.toInt()
        c.drawRoundRect(RectF(rx - 9f, ry - 26f + bob, rx + 9f, ry - 6f + bob), 7f, 7f, paint)
        paint.color = (alpha shl 24) or 0xFFBDBDBD.toInt()
        c.drawCircle(rx + 3f, ry - 30f + bob, 9f, paint)
        paint.color = (alpha shl 24) or 0xFF37474F.toInt()
        c.drawRoundRect(RectF(rx - 2f, ry - 34f + bob, rx + 12f, ry - 28f + bob), 3f, 3f, paint)
        // полоски скорости
        paint.color = ((alpha * 0.6f).toInt() shl 24) or 0xFFFFFF
        for (i in 1..3) {
            c.drawRect(rx - 14f - i * 10f, ry - 22f + bob + i * 4f, rx - 8f - i * 10f, ry - 20f + bob + i * 4f, paint)
        }
        // препятствие впереди
        paint.color = (alpha shl 24) or 0xFF2E7D32.toInt()
        val ox = il + ((run + (ir - il) * 0.55f) % (ir - il))
        c.drawRoundRect(RectF(ox - 4f, ry - 18f, ox + 4f, ry), 4f, 4f, paint)
    }

    private fun drawSnowStorm(c: Canvas, w: Float, h: Float, groundY: Float) {
        val intensity = (1f - (lavaGapMeters / 60f).coerceIn(0f, 1f))
        val stormW = 34f + intensity * w * 0.52f
        val t = timeAnim / 100f
        paint.style = Paint.Style.FILL

        var fx = -30f
        var i = 0
        while (fx < stormW + 30f) {
            val k = (fx / (stormW + 30f)).coerceIn(0f, 1f)
            val alpha = (238 - 40 * k).toInt().coerceIn(0, 255)
            val wob = sin((t * 0.5f + i).toFloat()) * 22f
            paint.color = (alpha shl 24) or 0xFFD6E6F4.toInt()
            val path = Path()
            path.moveTo(-30f, groundY + 40f)
            path.lineTo(-30f, -10f)
            path.quadTo(fx + wob, groundY * 0.5f, fx + 18f, groundY)
            path.lineTo(fx + 18f, groundY + 40f)
            path.close()
            c.drawPath(path, paint)
            fx += 24f
            i++
        }

        var ci = 0
        while (ci < 18) {
            val cx = ((ci * 47) % (stormW.toInt().coerceAtLeast(1))).toFloat()
            val span = (groundY - 100f).toInt().coerceAtLeast(1)
            val cy = groundY - 40f - ((ci * 89) % span)
            val r = 32f + (ci % 4) * 16f + sin(t + ci).toFloat() * 9f
            paint.color = 0x70ECF4FC
            c.drawCircle(cx, cy, r, paint)
            ci++
        }

        ci = 0
        while (ci < 12) {
            val cx = ((ci * 59 + 16) % (stormW.toInt().coerceAtLeast(1))).toFloat()
            val span = (groundY - 130f).toInt().coerceAtLeast(1)
            val cy = groundY - 60f - ((ci * 121) % span)
            val r = 22f + (ci % 3) * 14f
            paint.color = 0x5096B0CC
            c.drawCircle(cx, cy, r, paint)
            ci++
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = 0x99FFFFFF.toInt()
        ci = 0
        while (ci < 10) {
            val cx = ((ci * 71 + 24) % (stormW.toInt().coerceAtLeast(1))).toFloat()
            val span = (groundY - 160f).toInt().coerceAtLeast(1)
            val cy = groundY - 70f - ((ci * 143) % span)
            val rr = 22f + (ci % 3) * 12f
            c.drawArc(RectF(cx - rr, cy - rr, cx + rr, cy + rr),
                (t * 40f + ci * 37f) % 360f, 210f, false, paint)
            ci++
        }
        paint.style = Paint.Style.FILL

        for (k in 0 until 90) {
            val phase = ((timeAnim / 1100.0 + k * 0.29) % 1.0).toFloat()
            val sx = stormW * 0.5f + phase * w * 0.8f
            if (sx > w + 20f) continue
            val span = (groundY - 120f).toInt().coerceAtLeast(1)
            val sy = groundY - 24f - ((k * 67) % span)
            val a = (235 * (1.0 - phase)).toInt().coerceIn(0, 255)
            paint.color = (a shl 24) or 0xFFFFFF
            val r = 1.8f + (k % 3)
            c.drawCircle(sx, sy.toFloat() + sin((phase * 6.0 + k).toFloat()) * 7f, r, paint)
        }

        for (k in 0 until 14) {
            val phase = ((timeAnim / 1500.0 + k * 0.37) % 1.0).toFloat()
            val sx = stormW * 0.6f + phase * w * 0.7f
            if (sx > w) continue
            val span = (groundY - 200f).toInt().coerceAtLeast(1)
            val sy = groundY - 50f - ((k * 131) % span)
            val a = (190 * (1.0 - phase)).toInt().coerceIn(0, 255)
            paint.color = (a shl 24) or 0xFFFFFF
            paint.strokeWidth = 2f
            val rr = 5f + (k % 3)
            for (a1 in 0 until 180 step 60) {
                val rad = (a1 * Math.PI / 180.0).toFloat()
                val dx = (kotlin.math.cos(rad) * rr).toFloat()
                val dy = (kotlin.math.sin(rad) * rr).toFloat()
                c.drawLine(sx - dx, sy - dy, sx + dx, sy + dy, paint)
            }
            paint.style = Paint.Style.FILL
        }

        paint.strokeWidth = 2f
        for (k in 0 until 9) {
            val span = (groundY - 160f).toInt().coerceAtLeast(1)
            val y0 = groundY - 60f - ((k * 97) % span)
            val sx = stormW + 8f + sin((t * 0.5f + k).toFloat()) * 20f
            paint.color = 0x77FFFFFF
            c.drawLine(sx, y0.toFloat(), sx + 140f + (k % 3) * 60f, y0.toFloat() - 10f, paint)
        }

        paint.color = 0x33F5FAFF
        c.drawRect(0f, groundY - 80f, stormW + 130f, groundY + 20f, paint)

        if (lavaGapMeters < 15f && !levelWon && !gameOver) {
            paint.color = 0x1AFFFFFF
            c.drawRect(0f, 0f, w, h * 0.78f, paint)
        }
    }

    // ── змея: гигантский питон ползёт следом ─────────────
    private fun drawSnake(c: Canvas, w: Float, h: Float, groundY: Float) {
        val intensity = (1f - (lavaGapMeters / 60f).coerceIn(0f, 1f))
        val reach = 30f + intensity * w * 0.5f
        val t = timeAnim / 160.0

        // тело: волна из кругов, растёт к левому краю
        paint.style = Paint.Style.FILL
        var x = -30f
        var i = 0
        while (x < reach) {
            val wave = sin((t + i * 0.7).toFloat())
            val r = 22f + 10f * (1f - x / (reach + 1f))
            paint.color = if (i % 2 == 0) 0xFF2E7D32.toInt() else 0xFF388E3C.toInt()
            c.drawCircle(x, groundY - r * 0.8f + wave * 12f, r, paint)
            // пятна на теле
            paint.color = 0xFF1B5E20.toInt()
            c.drawCircle(x - r * 0.3f, groundY - r * 0.8f + wave * 12f - r * 0.2f, r * 0.32f, paint)
            x += 26f
            i++
        }

        // голова — на конце тела, ближе к еноту
        val headX = reach
        val headY = groundY - 34f + sin((t + i * 0.7).toFloat()) * 12f
        paint.color = 0xFF43A047.toInt()
        c.drawCircle(headX, headY, 34f, paint)
        // глаза
        paint.color = 0xFFFFEB3B.toInt()
        c.drawCircle(headX + 12f, headY - 10f, 9f, paint)
        c.drawCircle(headX + 26f, headY - 12f, 9f, paint)
        paint.color = 0xFF000000.toInt()
        c.drawCircle(headX + 13f, headY - 10f, 3.5f, paint)
        c.drawCircle(headX + 27f, headY - 12f, 3.5f, paint)
        // пасть
        paint.color = 0xFFB71C1C.toInt()
        val jaw = Path()
        jaw.moveTo(headX + 20f, headY + 12f)
        jaw.lineTo(headX + 40f, headY + 6f)
        jaw.lineTo(headX + 20f, headY + 22f)
        jaw.close()
        c.drawPath(jaw, paint)
        // язык
        paint.color = 0xFFFF1744.toInt()
        val tongue = Path()
        tongue.moveTo(headX + 34f, headY + 12f)
        tongue.lineTo(headX + 58f, headY + 6f)
        tongue.lineTo(headX + 58f, headY + 18f)
        tongue.close()
        c.drawPath(tongue, paint)
    }

    // ── песчаная буря: высокая стена пыли сбоку ──────────
    private fun drawDustStorm(c: Canvas, w: Float, h: Float, groundY: Float) {
        val intensity = (1f - (lavaGapMeters / 60f).coerceIn(0f, 1f))
        // ширина стены: чем ближе, тем шире она влезает в кадр
        val wallW = w * (0.20f + intensity * 0.45f)
        val right = wallW
        val t = timeAnim / 140.0

        paint.style = Paint.Style.FILL

        // три слоя клубов, от светлого дальнего к тёмному ближнему
        val layers = arrayOf(
            intArrayOf(0xD6BA80, 0),      // светлый
            intArrayOf(0xC4A060, 1),      // средний
            intArrayOf(0xA88248, 2)       // тёмный передний
        )
        for (lr in layers) {
            val color = lr[0]
            val idx = lr[1]
            val inset = idx * wallW * 0.10f
            val xShift = idx * 6f

            // клубы снизу вверх, всё мельче кверху
            var y = groundY + 20f
            var k = 0
            while (y > -h * 0.15f) {
                val up = ((groundY + 20f - y) / (h * 0.9f)).coerceIn(0f, 1f)
                val r = (wallW * 0.55f) * (1f - up * 0.72f) + 18f
                val x = right - inset + sin((t + k * 0.9 + idx).toFloat()) * 10f + xShift
                paint.color = color
                c.drawCircle(x, y, r, paint)
                y -= r * 0.62f
                k++
            }
        }

        // закручивающиеся вихри внутри стены
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 6f
        paint.color = 0x88E8CE96.toInt()
        for (k in 0 until 6) {
            val cy = groundY - h * (0.08f + k * 0.14f)
            val rr = wallW * (0.30f + 0.08f * k)
            val off = sin((t * 0.8 + k).toFloat()) * 12f
            c.drawArc(
                RectF(right - rr - off, cy - rr * 0.55f, right + rr * 0.4f - off, cy + rr * 0.55f),
                200f, 140f, false, paint
            )
        }
        paint.style = Paint.Style.FILL

        // песчинки, летящие из стены вперёд
        for (k in 0 until 60) {
            val seed = k * 73
            val phase = (((timeAnim / 420.0) + k * 0.137) % 1.0).toFloat()
            val x = right - (phase * (wallW * 1.1f)).toFloat()
            val y = groundY - ((seed * 37) % (h * 0.75f).toInt()).toFloat()
            val a = (200 * (1.0 - phase)).toInt().coerceIn(0, 255)
            paint.color = (a shl 24) or 0xFFE2C891.toInt()
            c.drawCircle(x, y + sin((phase * 8.0 + k).toFloat()) * 8f, 2.5f, paint)
        }

        // пелена по земле
        paint.color = 0x66CEB074
        c.drawRect(0f, groundY - 34f, right + 40f, groundY + 6f, paint)
    }

    // ореол огня без размытия: три круга убывающей прозрачности
    private fun glowDot(c: Canvas, x: Float, y: Float, r: Float) {
        paint.color = 0x22FF7A14
        c.drawCircle(x, y, r * 1.9f, paint)
        paint.color = 0x44FF8C1E
        c.drawCircle(x, y, r * 1.4f, paint)
        paint.color = 0x66FFA028
        c.drawCircle(x, y, r, paint)
    }

    private fun drawLava(c: Canvas, w: Float, h: Float, groundY: Float) {
        // «лавовая буря»: стена огненной пыли, наступающая слева
        val intensity = (1f - (lavaGapMeters / 60f).coerceIn(0f, 1f))
        val stormW = 34f + intensity * w * 0.52f
        val t = timeAnim / 100f

        paint.style = Paint.Style.FILL

        // 1. тёмное ядро стены
        var fx = -30f
        var i = 0
        while (fx < stormW + 30f) {
            val k = (fx / (stormW + 30f)).coerceIn(0f, 1f)
            val alpha = (242 - 46 * k).toInt().coerceIn(0, 255)
            val wob = sin((t * 0.55f + i).toFloat()) * 20f
            paint.color = (alpha shl 24) or 0xFF300E0C.toInt()
            val path = Path()
            path.moveTo(-30f, groundY + 40f)
            path.lineTo(-30f, -10f)
            path.quadTo(fx + wob, groundY * 0.5f, fx + 16f, groundY)
            path.lineTo(fx + 16f, groundY + 40f)
            path.close()
            c.drawPath(path, paint)
            fx += 24f
            i++
        }

        // 2. клубы дыма, подсвеченные
        var ci = 0
        while (ci < 16) {
            val cx = ((ci * 47) % (stormW.toInt().coerceAtLeast(1))).toFloat()
            val span = (groundY - 100f).toInt().coerceAtLeast(1)
            val cy = groundY - 40f - ((ci * 97) % span)
            val r = 30f + (ci % 4) * 16f + sin(t + ci).toFloat() * 9f
            paint.color = 0x50A03A26
            c.drawCircle(cx, cy, r, paint)
            ci++
        }

        // 3. огненные клубы с ореолом
        ci = 0
        while (ci < 12) {
            val cx = ((ci * 61 + 18) % (stormW.toInt().coerceAtLeast(1))).toFloat()
            val span = (groundY - 140f).toInt().coerceAtLeast(1)
            val cy = groundY - 60f - ((ci * 131) % span)
            val pulse = 0.7f + 0.3f * sin((t * 1.6f + ci * 1.1f).toFloat())
            val r = (20f + (ci % 3) * 12f) * pulse
            glowDot(c, cx, cy, r)
            ci++
        }

        // 4. раскалённые струи вверх
        paint.strokeWidth = 3f
        for (k in 0 until 10) {
            val x0 = ((k * 79 + 24) % (stormW.toInt().coerceAtLeast(1))).toFloat()
            val span = (groundY - 200f).toInt().coerceAtLeast(1)
            val y0 = groundY - 40f - ((k * 157) % span)
            val ln = 60f + (k % 4) * 34f
            paint.color = 0xAAFFAA3C.toInt()
            c.drawLine(x0, y0, x0 + sin((t * 0.9f + k).toFloat()) * 18f, y0 - ln, paint)
        }

        // 5. искры и угли, летящие вперёд
        for (k in 0 until 80) {
            val phase = ((timeAnim / 900.0 + k * 0.31) % 1.0).toFloat()
            val sx = stormW * 0.5f + phase * w * 0.8f
            if (sx > w + 20f) continue
            val span = (groundY - 120f).toInt().coerceAtLeast(1)
            val sy = groundY - 24f - ((k * 73) % span)
            val a = (220 * (1.0 - phase)).toInt().coerceIn(0, 255)
            val col = when (k % 3) {
                0 -> 0xFFFFC850.toInt()
                1 -> 0xFFFF8C1E.toInt()
                else -> 0xFFFF5A14.toInt()
            }
            paint.color = (a shl 24) or (col and 0x00FFFFFF)
            val r = 1.6f + (k % 3)
            c.drawCircle(sx, sy.toFloat() + sin((phase * 7.0 + k).toFloat()) * 6f, r, paint)
        }

        // 6. полосы ветра с пеплом
        paint.strokeWidth = 2f
        for (k in 0 until 8) {
            val span = (groundY - 160f).toInt().coerceAtLeast(1)
            val y0 = groundY - 60f - ((k * 101) % span)
            val sx = stormW + 8f + sin((t * 0.5f + k).toFloat()) * 18f
            paint.color = 0x50FFB45A
            c.drawLine(sx, y0.toFloat(), sx + 130f + (k % 3) * 55f, y0.toFloat() - 10f, paint)
        }

        // 7. зарево у земли
        paint.color = 0x33FF6E14
        c.drawRect(0f, groundY - 70f, stormW + 110f, groundY + 20f, paint)

        // 8. самый яркий передний край
        for (k in 0 until 7) {
            val y0 = groundY - k * 20f
            val r = 16f + sin(t * 2f + k).toFloat() * 5f
            glowDot(c, stormW + sin(k.toFloat()) * 10f - 10f, y0, r)
        }

        // предупреждение при близости
        if (lavaGapMeters < 15f && !levelWon && !gameOver) {
            paint.color = 0x22FF0000
            c.drawRect(0f, 0f, w, h * 0.78f, paint)
        }
    }
    private fun drawRaccoon(c: Canvas, w: Float, groundY: Float) {
        // на льве енот едет верхом
        if (System.currentTimeMillis() < ostrichUntil) {
            drawLion(c, w, groundY)
            return
        }
        val x = w * 0.28f
        val baseH = if (isSliding) 46f else 86f
        val y = groundY - raccoonY

        // тень
        paint.style = Paint.Style.FILL
        paint.color = withAlpha(0xFF000000.toInt(), 0.25f * (1f - (raccoonY / 260f).coerceIn(0f, 1f)))
        c.drawOval(RectF(x - 34f, groundY - 8f, x + 34f, groundY + 8f), paint)

        val bodyTop = y - baseH
        val runPhase = (timeAnim / 90.0).toFloat()

        // хвост полосатый
        paint.color = 0xFF6D4C41.toInt()
        val tail = Path()
        tail.moveTo(x - 26f, bodyTop + baseH * 0.5f)
        tail.quadTo(x - 66f, bodyTop + baseH * 0.15f, x - 58f, bodyTop - 18f)
        tail.quadTo(x - 40f, bodyTop + baseH * 0.1f, x - 20f, bodyTop + baseH * 0.45f)
        tail.close()
        c.drawPath(tail, paint)
        paint.color = 0xFF3E2723.toInt()
        c.drawCircle(x - 52f, bodyTop + 6f, 8f, paint)
        c.drawCircle(x - 40f, bodyTop + 24f, 8f, paint)

        // тело
        paint.color = 0xFF9E9E9E.toInt()
        c.drawRoundRect(RectF(x - 24f, bodyTop + baseH * 0.25f, x + 24f, bodyTop + baseH), 16f, 16f, paint)

        // лапы
        paint.color = 0xFF424242.toInt()
        if (isSliding) {
            c.drawRect(x - 30f, y - 12f, x + 10f, y, paint)
        } else {
            val legSwing = sin(runPhase).toFloat() * 12f
            c.drawRoundRect(RectF(x - 16f + legSwing, y - 20f, x - 2f + legSwing, y), 6f, 6f, paint)
            c.drawRoundRect(RectF(x + 2f - legSwing, y - 20f, x + 16f - legSwing, y), 6f, 6f, paint)
        }

        // голова
        val headY = if (isSliding) y - 26f else bodyTop + 4f
        paint.color = 0xFFBDBDBD.toInt()
        c.drawCircle(x + (if (isSliding) 16f else 6f), headY, 24f, paint)
        // маска
        paint.color = 0xFF37474F.toInt()
        c.drawRoundRect(
            RectF(x - 8f + (if (isSliding) 16f else 6f), headY - 10f, x + 30f + (if (isSliding) 16f else 6f), headY + 2f),
            8f, 8f, paint
        )
        // глаза
        paint.color = 0xFFFAFAFA.toInt()
        c.drawCircle(x + 16f, headY - 4f, 4.5f, paint)
        // уши
        paint.color = 0xFF8D6E63.toInt()
        c.drawCircle(x + (if (isSliding) 2f else -8f), headY - 20f, 8f, paint)
        c.drawCircle(x + (if (isSliding) 22f else 12f), headY - 22f, 8f, paint)
        // нос
        paint.color = 0xFF212121.toInt()
        c.drawCircle(x + (if (isSliding) 34f else 24f), headY + 4f, 4f, paint)

        // щит
        if (shieldUntil > System.currentTimeMillis()) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f
            paint.color = withAlpha(0xFF64B5F6.toInt(), 0.9f)
            c.drawCircle(x, y - baseH / 2, baseH * 0.85f, paint)
            paint.style = Paint.Style.FILL
        }

        // красная вспышка при ударе
        if (hurtFlash > 0f) {
            paint.color = withAlpha(0xFFFF0000.toInt(), 0.25f * hurtFlash)
            c.drawRect(0f, 0f, w, groundY, paint)
        }
    
        // тёплый отсвет от бури слева, чтобы енот не сливался с фоном
        val ga = ((1f - (lavaGapMeters / 60f).coerceIn(0f, 1f)) * 70).toInt().coerceIn(0, 90)
        if (ga > 8) {
            paint.color = (ga shl 24) or 0x00FF8C28
            c.drawCircle(w * 0.28f - 30f, groundY - raccoonY - 40f, 54f, paint)
        }
    }
    private fun drawHud(c: Canvas, w: Float, h: Float) {
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.LEFT

        // ── тёмная плашка сверху ──
        val panelH = h * 0.10f
        paint.color = 0x96000000.toInt()
        c.drawRect(0f, 0f, w, panelH, paint)

        // ── строка 1: уровень и локация ──
        paint.color = Color.WHITE
        paint.textSize = w * 0.038f
        c.drawText("Уровень $level · ${loc.title}", w * 0.04f, panelH * 0.55f, paint)

        // сердца — справа под надписью БУРЯ, мелкие
        val heartR = w * 0.017f
        val heartGap = heartR * 2.9f
        val heartY = panelH + w * 0.125f
        for (i in 0 until heartCount) {
            val hx = w - w * 0.04f - i * heartGap - heartR * 0.5f
            paint.color = if (i < hearts) 0xFFE53935.toInt() else 0x66FFFFFF
            drawHeart(c, hx, heartY, heartR)
        }

        // ── монеты — по центру панели, между уровнем и сердцами ──
        val coinY = panelH * 0.62f
        paint.textSize = w * 0.044f
        val coinText = "$coinsInLevel"
        val coinTextW = paint.measureText(coinText)
        val coinR = w * 0.019f
        val coinCx = w * 0.52f
        val groupW = coinR * 2f + w * 0.012f + coinTextW
        val coinLeft = coinCx - groupW / 2f
        paint.color = 0xFFFFC107.toInt()
        c.drawCircle(coinLeft + coinR, coinY - w * 0.016f, coinR, paint)
        paint.color = Color.WHITE
        c.drawText(coinText, coinLeft + coinR * 2f + w * 0.012f, coinY, paint)

        val lavaMeters = lavaGapMeters.toInt().coerceAtLeast(0)
        paint.textAlign = Paint.Align.RIGHT
        paint.textSize = w * 0.033f
        paint.isFakeBoldText = true
        paint.color = if (lavaGapMeters < 15f) 0xFFFFCDD2.toInt() else 0xFFFFF3E0.toInt()
        c.drawText("БУРЯ $lavaMeters м", w - w * 0.04f, panelH + w * 0.085f, paint)
        paint.isFakeBoldText = false
        paint.textAlign = Paint.Align.LEFT

        // ── полоса прогресса — тонкая, под плашкой ──
        val barY = panelH + 8f
        val barH = 10f
        paint.color = 0x66000000
        c.drawRoundRect(RectF(w * 0.04f, barY, w - w * 0.04f, barY + barH), 5f, 5f, paint)
        val prog = (meters / goalMeters).coerceIn(0f, 1f)
        paint.color = 0xFF66BB6A.toInt()
        c.drawRoundRect(RectF(w * 0.04f, barY, w * 0.04f + (w - w * 0.08f) * prog, barY + barH), 5f, 5f, paint)

        paint.color = 0xCCFFFFFF.toInt()
        paint.textSize = w * 0.032f
        c.drawText("${meters.toInt()} / ${goalMeters.toInt()} м", w * 0.04f, barY + barH + w * 0.042f, paint)

        // ── бонусы в запасе — компактной строкой ──
        var bx = w * 0.04f
        val by = barY + barH + w * 0.085f
        paint.textSize = w * 0.033f
        // одинаковая воздушная прослойка между бонусами
        val bonusGap = w * 0.11f
        var shown = false

        if (bonusRockets > 0) {
            if (shown) bx += bonusGap
            paint.color = 0xFFFF7043.toInt()
            c.drawText("ракеты $bonusRockets", bx, by, paint)
            bx += paint.measureText("ракеты $bonusRockets")
            shown = true
        }
        if (bonusShields > 0) {
            if (shown) bx += bonusGap
            paint.color = 0xFF42A5F5.toInt()
            c.drawText("щиты $bonusShields", bx, by, paint)
            bx += paint.measureText("щиты $bonusShields")
            shown = true
        }
        if (bonusMagnets > 0) {
            if (shown) bx += bonusGap
            paint.color = 0xFFCE93D8.toInt()
            c.drawText("магниты $bonusMagnets", bx, by, paint)
            bx += paint.measureText("магниты $bonusMagnets")
            shown = true
        }

        if (bonusOstrich > 0) {
            if (shown) bx += bonusGap
            paint.color = 0xFFE8A33D.toInt()
            c.drawText("лев $bonusOstrich", bx, by, paint)
            bx += paint.measureText("лев $bonusOstrich")
            shown = true
        }

        // ── активные эффекты — второй строкой ──
        val now = System.currentTimeMillis()
        var ay = by + w * 0.048f
        paint.textSize = w * 0.032f
        if (shieldUntil > now) {
            paint.color = 0xFF64B5F6.toInt()
            c.drawText("щит ${(shieldUntil - now) / 1000} с", w * 0.04f, ay, paint)
            ay += w * 0.045f
        }
        if (magnetUntil > now) {
            paint.color = 0xFFAB47BC.toInt()
            c.drawText("магнит ${(magnetUntil - now) / 1000} с", w * 0.04f, ay, paint)
            ay += w * 0.045f
        }
        if (doubleUntil > now) {
            paint.color = 0xFFFFD54F.toInt()
            c.drawText("×2 монеты ${(doubleUntil - now) / 1000} с", w * 0.04f, ay, paint)
            ay += w * 0.045f
        }
        if (tripleUntil > now) {
            paint.color = 0xFFFFB300.toInt()
            c.drawText("×3 монеты ${(tripleUntil - now) / 1000} с", w * 0.04f, ay, paint)
            ay += w * 0.045f
        }
        if (ostrichUntil > now) {
            paint.color = 0xFFE8A33D.toInt()
            c.drawText("лев ${(ostrichUntil - now) / 1000} с", w * 0.04f, ay, paint)
        }
    }
    // ── лев с енотом верхом ──
    private fun drawLion(c: Canvas, w: Float, groundY: Float) {
        val x = w * 0.28f
        val y = groundY
        val t = timeAnim / 90f
        val step = sin(t).toFloat()

        // лапы
        paint.color = 0xFFB8862B.toInt()
        c.drawRoundRect(RectF(x - 20f + step * 10f, y - 56f, x - 8f + step * 10f, y), 6f, 6f, paint)
        c.drawRoundRect(RectF(x + 4f - step * 10f, y - 56f, x + 16f - step * 10f, y), 6f, 6f, paint)
        // ступни
        paint.color = 0xFF8C6420.toInt()
        c.drawOval(RectF(x - 26f + step * 10f, y - 10f, x - 4f + step * 10f, y + 2f), paint)
        c.drawOval(RectF(x - 2f - step * 10f, y - 10f, x + 20f - step * 10f, y + 2f), paint)

        // тело
        paint.color = 0xFFE0A93C.toInt()
        c.drawOval(RectF(x - 38f, y - 104f, x + 34f, y - 48f), paint)

        // хвост с кисточкой
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f
        paint.color = 0xFFD49A2E.toInt()
        val tail = Path()
        tail.moveTo(x - 34f, y - 84f)
        tail.quadTo(x - 66f, y - 92f, x - 60f, y - 116f)
        c.drawPath(tail, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF6D4C1E.toInt()
        c.drawCircle(x - 60f, y - 120f, 8f, paint)

        // грива
        paint.color = 0xFF8D5518.toInt()
        c.drawCircle(x + 26f, y - 118f, 34f, paint)
        for (i in 0..9) {
            val ang = (-100 + i * 22) * Math.PI / 180.0
            val gx = x + 26f + (Math.cos(ang) * 32f).toFloat()
            val gy = y - 118f + (Math.sin(ang) * 32f).toFloat()
            c.drawCircle(gx, gy, 11f, paint)
        }

        // морда
        paint.color = 0xFFF0BE55.toInt()
        c.drawCircle(x + 30f, y - 116f, 24f, paint)
        // уши
        paint.color = 0xFFB8862B.toInt()
        c.drawCircle(x + 14f, y - 138f, 8f, paint)
        c.drawCircle(x + 46f, y - 138f, 8f, paint)
        // нос
        paint.color = 0xFF5D3A12.toInt()
        c.drawCircle(x + 50f, y - 112f, 6f, paint)
        // глаза
        paint.color = 0xFF212121.toInt()
        c.drawCircle(x + 36f, y - 124f, 4f, paint)
        c.drawCircle(x + 20f, y - 124f, 4f, paint)
        // пасть
        paint.color = 0xFF5D3A12.toInt()
        c.drawRect(x + 38f, y - 102f, x + 50f, y - 99f, paint)

        // енот верхом
        paint.color = 0xFF9E9E9E.toInt()
        c.drawRoundRect(RectF(x - 20f, y - 146f, x + 20f, y - 106f), 14f, 14f, paint)
        paint.color = 0xFFBDBDBD.toInt()
        c.drawCircle(x + 6f, y - 154f, 19f, paint)
        paint.color = 0xFF37474F.toInt()
        c.drawRoundRect(RectF(x - 4f, y - 162f, x + 30f, y - 152f), 6f, 6f, paint)
        paint.color = 0xFFFAFAFA.toInt()
        c.drawCircle(x + 16f, y - 156f, 3.5f, paint)
        paint.color = 0xFF8D6E63.toInt()
        c.drawCircle(x - 4f, y - 170f, 7f, paint)
        c.drawCircle(x + 14f, y - 172f, 7f, paint)

        // пыль из-под лап
        paint.color = 0x55FFFFFF
        for (k in 0..3) {
            c.drawCircle(x - 42f - k * 18f, y - 10f + sin(t + k).toFloat() * 6f, 10f - k * 2f, paint)
        }
    }

    private fun drawHeart(c: Canvas, cx: Float, cy: Float, r: Float) {
        val p = Path()
        p.moveTo(cx, cy + r * 0.7f)
        p.cubicTo(cx - r * 1.6f, cy - r * 0.4f, cx - r * 0.5f, cy - r * 1.4f, cx, cy - r * 0.4f)
        p.cubicTo(cx + r * 0.5f, cy - r * 1.4f, cx + r * 1.6f, cy - r * 0.4f, cx, cy + r * 0.7f)
        c.drawPath(p, paint)
    }

    private fun overlay(c: Canvas, w: Float, h: Float, text: String) {
        paint.color = 0xAA000000.toInt()
        c.drawRect(0f, 0f, w, h, paint)
        paint.color = Color.WHITE
        paint.textSize = 54f
        paint.textAlign = Paint.Align.CENTER
        c.drawText(text, w / 2, h / 2, paint)
        paint.textAlign = Paint.Align.LEFT
    }

    private fun blend(a: Int, b: Int, f: Float): Int {
        val ar = (a shr 16) and 0xFF
        val ag = (a shr 8) and 0xFF
        val ab = a and 0xFF
        val br = (b shr 16) and 0xFF
        val bg = (b shr 8) and 0xFF
        val bb = b and 0xFF
        val r = (ar + (br - ar) * f).toInt()
        val g = (ag + (bg - ag) * f).toInt()
        val bl = (ab + (bb - ab) * f).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }

    private fun withAlpha(color: Int, a: Float): Int {
        val alpha = (a.coerceIn(0f, 1f) * 255).toInt()
        return (alpha shl 24) or (color and 0x00FFFFFF)
    }

}
