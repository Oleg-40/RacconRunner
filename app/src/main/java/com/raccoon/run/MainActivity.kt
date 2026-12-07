package com.raccoon.run

import android.app.AlertDialog
import android.content.SharedPreferences
import android.os.Bundle
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.app.Activity
import android.view.View

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var game: RunView
    private lateinit var status: TextView
    private lateinit var rootLayout: LinearLayout
    private lateinit var container: FrameLayout
    private var buttonsRow: LinearLayout? = null
    private lateinit var sfx: Sfx

    private var level = 1
    private var doubles = 0
    private var triples = 0
    private var ostriches = 0
    private var extraLives = 0
    private var coins = 0
    private val CONTINUE_PRICE = 100
    private var rockets = 0
    private var shields = 0
    private var magnets = 0
    private var unlocked = 1
    private var bestMeters = 0
    private var lastSpin = 0L

    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tickRun = object : Runnable {
        override fun run() {
            game.tick()
            ticker.postDelayed(this, 16L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        prefs = getSharedPreferences("raccoon", MODE_PRIVATE)
        level = prefs.getInt("level", 1).coerceIn(1, 100)
        unlocked = prefs.getInt("unlocked", level).coerceIn(1, 100)
        coins = prefs.getInt("coins", 0)
        rockets = prefs.getInt("rockets", 0)
        shields = prefs.getInt("shields", 0)
        magnets = prefs.getInt("magnets", 0)
        bestMeters = prefs.getInt("bestMeters", 0)
        lastSpin = prefs.getLong("lastSpin", 0L)
        doubles = prefs.getInt("doubles", 0)
        triples = prefs.getInt("triples", 0)
        ostriches = prefs.getInt("ostriches", 0)
        extraLives = prefs.getInt("extraLives", 0)

        sfx = Sfx(this)

        status = TextView(this)
        status.setTextColor(0xFFFFFFFF.toInt())
        status.textSize = 15f
        status.setPadding(28, 28, 28, 28)
        status.text = "Уровень 1"

        game = RunView(this)

        rootLayout = LinearLayout(this)
        val root = rootLayout
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF121212.toInt())
        root.addView(status, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(game, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val buttons = LinearLayout(this)
        buttonsRow = buttons
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.setPadding(8, 8, 8, 8)

        fun addButton(icon: String, action: () -> Unit) {
            val b = Button(this)
            b.text = icon
            b.textSize = 20f
            b.setBackgroundColor(0xFF2A3138.toInt())
            b.setOnClickListener { action() }
            buttons.addView(b, LinearLayout.LayoutParams(0, 140, 1f))
        }

        addButton("\uD83D\uDED2") { showShop() }
        addButton("\uD83D\uDFE1") { showLevels() }
        addButton("\uD83D\uDE80") { game.useRocket() }
        addButton("\uD83D\uDEE1") { game.useShield() }
        addButton("\uD83E\uDDF2") { game.useMagnet() }
        addButton("\uD83E\uDE99\u00D72") { if (game.useDouble()) toast("\u0414\u0432\u043e\u0439\u043d\u044b\u0435 \u043c\u043e\u043d\u0435\u0442\u044b 30 \u0441") else toast("\u041d\u0435\u0442 \u0431\u043e\u043d\u0443\u0441\u0430 \u00d72") }
        addButton("\uD83E\uDE99\u00D73") { if (game.useTriple()) toast("\u0422\u0440\u043e\u0439\u043d\u044b\u0435 \u043c\u043e\u043d\u0435\u0442\u044b 15 \u0441") else toast("\u041d\u0435\u0442 \u0431\u043e\u043d\u0443\u0441\u0430 \u00d73") }
        addButton("\uD83E\uDD81") { if (game.useOstrich()) toast("\u041b\u0435\u0432!") else toast("\u041d\u0435\u0442 \u043b\u044c\u0432\u043e\u0432") }
        addButton("\u23F8") { if (game.isPaused()) game.resume() else game.pause() }

        root.addView(buttons, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        container = FrameLayout(this)
        container.addView(root)
        setContentView(container)
        game.visibility = View.GONE
        buttons.visibility = View.GONE
        status.visibility = View.GONE

        game.onStatus = { runOnUiThread { refreshStatus() } }
        game.onMessage = { msg -> runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() } }
        game.onCoinSound = { sfx.coin() }
        game.onJumpSound = { sfx.jump() }
        game.onHurtSound = { sfx.hurt() }
        game.onInventoryChanged = {
            rockets = game.bonusRockets
            shields = game.bonusShields
            magnets = game.bonusMagnets
            saveAll()
            runOnUiThread { refreshStatus() }
        }
        game.onLevelDone = { lvl, levelCoins ->
            runOnUiThread {
                sfx.win()
                coins += levelCoins
                recordRun(2500)
                val next = (lvl + 1).coerceAtMost(50)
                level = next
                if (unlocked < next) unlocked = next
                saveAll()
                AlertDialog.Builder(this)
                    .setTitle("Уровень $lvl пройден")
                    .setMessage("Собрано монет: $levelCoins\nВсего монет: $coins\nСердечки: ${game.heartsLeft()}\n\nДальше — уровень $next.")
                    .setCancelable(false)
                    .setPositiveButton("Следующий уровень") { _, _ ->
                        startLevel(next)
                    }
                    .setNegativeButton("В меню") { _, _ ->
                        level = next
                        startLevel(level)
                    }
                    .show()
            }
        }
        game.onDied = { levelCoins ->
            runOnUiThread {
                sfx.lose()
                coins += levelCoins
                recordRun(game.metersNow())
                saveAll()
                // окно на экране смерти рисует сам RunView:
                // причина, 5 секунд ожидания, затем «Продолжить» / «Заново»
            }
        }

        // «Продолжить» — сначала спрашиваем подтверждение, потом списываем
        game.onContinueTapped = {
            runOnUiThread {
                if (coins < CONTINUE_PRICE) {
                    AlertDialog.Builder(this)
                        .setTitle("Не хватает монет")
                        .setMessage("Нужно $CONTINUE_PRICE, у вас $coins.")
                        .setPositiveButton("Заново") { _, _ -> startLevel(level) }
                        .setNegativeButton("Отмена", null)
                        .show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Списать $CONTINUE_PRICE монет")
                        .setMessage("Продолжить бег? Вернутся сердечки, погоня отступит.")
                        .setCancelable(false)
                        .setPositiveButton("Да") { _, _ ->
                            coins -= CONTINUE_PRICE
                            saveAll()
                            game.continueRun()
                            refreshStatus()
                        }
                        .setNegativeButton("Нет") { _, _ -> }
                        .show()
                }
            }
        }

        // «Заново» на экране смерти
        game.onRestartTapped = {
            runOnUiThread { startLevel(level) }
        }


        // уровень не стартует сам — сначала главное меню
        showMainMenu()
    }

    private var playing = false

    private fun showMainMenu() {
        playing = false
        ticker.removeCallbacks(tickRun)
        game.visibility = View.GONE
        buttonsRow?.visibility = View.GONE
        status.visibility = View.GONE

        val menu = LinearLayout(this)
        menu.orientation = LinearLayout.VERTICAL
        menu.setBackgroundColor(0xFF121212.toInt())
        menu.gravity = android.view.Gravity.CENTER
        menu.setPadding(48, 48, 48, 48)

        val title = TextView(this)
        title.text = "ПОГОНЯ ЕНОТА"
        title.setTextColor(0xFFFFD54F.toInt())
        title.textSize = 30f
        title.gravity = android.view.Gravity.CENTER
        menu.addView(title)

        val sub = TextView(this)
        sub.text = "Уровень $level из 100 · Монеты: $coins"
        sub.setTextColor(0xFFBBBBBB.toInt())
        sub.textSize = 15f
        sub.gravity = android.view.Gravity.CENTER
        sub.setPadding(0, 12, 0, 36)
        menu.addView(sub)

        fun menuButton(text: String, color: Int, action: () -> Unit) {
            val b = Button(this)
            b.text = text
            b.textSize = 18f
            b.setTextColor(0xFFFFFFFF.toInt())
            b.setBackgroundColor(color)
            b.setOnClickListener { action() }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 0, 0, 18)
            menu.addView(b, lp)
        }

        menuButton("Играть", 0xFF43A047.toInt()) { startPlaying() }
        menuButton("Уровни", 0xFF5C6BC0.toInt()) { showLevels() }
        menuButton("Магазин", 0xFFFF8F00.toInt()) { showShop() }

        // иконка колеса вместо кнопки
        val wheelIcon = WheelIconView(this)
        wheelIcon.setOnClickListener { showWheel() }
        val wilp = LinearLayout.LayoutParams(180, 180)
        wilp.gravity = android.view.Gravity.CENTER_HORIZONTAL
        wilp.setMargins(0, 4, 0, 18)
        menu.addView(wheelIcon, wilp)

        container.removeAllViews()
        container.addView(menu)
    }

    private fun startPlaying() {
        playing = true
        container.removeAllViews()
        container.addView(rootLayout)
        game.visibility = View.VISIBLE
        buttonsRow?.visibility = View.VISIBLE
        status.visibility = View.GONE
        startLevel(level)
        ticker.removeCallbacks(tickRun)
        ticker.post(tickRun)
    }

    private fun startLevel(lvl: Int) {
        level = lvl.coerceIn(1, 100)
        if (level > unlocked) unlocked = level
        saveAll()
        game.setExtraLives(extraLives)
        game.startLevel(level, rockets, shields, magnets, doubles, triples, ostriches)
        refreshStatus()
    }

    private fun saveAll() {
        if (unlocked < level) unlocked = level
        prefs.edit()
            .putInt("level", level.coerceIn(1, 100))
            .putInt("unlocked", unlocked.coerceIn(1, 50))
            .putInt("coins", coins)
            .putInt("rockets", rockets)
            .putInt("shields", shields)
            .putInt("magnets", magnets)
            .putInt("doubles", doubles)
            .putInt("triples", triples)
            .putInt("ostriches", ostriches)
            .putInt("extraLives", extraLives)
            .putInt("bestMeters", bestMeters)
            .putLong("lastSpin", lastSpin)
            .apply()
    }

    private fun recordRun(meters: Int) {
        if (meters > bestMeters) {
            bestMeters = meters
            prefs.edit().putInt("bestMeters", bestMeters).apply()
        }
    }

    private fun refreshStatus() {
        status.text = "Уровень $level/100   Монеты: $coins   Р: $rockets  Щ: $shields  М: $magnets   Рекорд: $bestMeters м"
    }

    private fun showShop() {
        val lifePrice = lifePriceFor(extraLives)
        val items = arrayOf(
            "Ракета — 100 монет (в запасе: $rockets)",
            "Щит — 150 монет (в запасе: $shields)",
            "Магнит — 150 монет (в запасе: $magnets)",
            "×2 монеты 30 с — 50 монет (в запасе: $doubles)",
            "×3 монеты 15 с — 100 монет (в запасе: $triples)",
            "Лев — 200 монет (в запасе: $ostriches)",
            "Жизнь навсегда — $lifePrice монет (куплено: $extraLives из 5)"
        )
        AlertDialog.Builder(this)
            .setTitle("Магазин · монеты: $coins")
            .setItems(items) { _, idx ->
                when (idx) {
                    0 -> buyRocket()
                    1 -> buyShield()
                    2 -> buyMagnet()
                    3 -> buyDouble()
                    4 -> buyTriple()
                    5 -> buyOstrich()
                    6 -> buyLife()
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
    }

    // цена жизни растёт: 4000, 8000, 12000, 16000, 20000
    private fun lifePriceFor(bought: Int): Int = when (bought) {
        0 -> 4000
        1 -> 8000
        2 -> 12000
        3 -> 16000
        else -> 20000
    }

    private fun buyDouble() {
        if (coins < 50) { toast("Не хватает ${50 - coins} монет"); return }
        coins -= 50; doubles++; saveAll(); sfx.buy(); refreshStatus()
        toast("Куплено. ×2 монет в запасе: $doubles")
    }

    private fun buyTriple() {
        if (coins < 100) { toast("Не хватает ${100 - coins} монет"); return }
        coins -= 100; triples++; saveAll(); sfx.buy(); refreshStatus()
        toast("Куплено. ×3 монет в запасе: $triples")
    }

    private fun buyOstrich() {
        if (coins < 200) { toast("Не хватает ${200 - coins} монет"); return }
        coins -= 200; ostriches++; saveAll(); sfx.buy(); refreshStatus()
        toast("Куплено. Львов в запасе: $ostriches")
    }

    private fun buyLife() {
        if (extraLives >= 5) { toast("Все 5 жизней уже куплены"); return }
        val price = lifePriceFor(extraLives)
        if (coins < price) { toast("Не хватает ${price - coins} монет"); return }
        coins -= price
        extraLives++
        game.setExtraLives(extraLives)
        saveAll(); sfx.buy(); refreshStatus()
        toast("Жизней теперь ${3 + extraLives}")
    }

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun buyRocket() {
        if (coins < 100) {
            Toast.makeText(this, "Не хватает ${100 - coins} монет", Toast.LENGTH_SHORT).show()
            return
        }
        coins -= 100
        rockets++
        saveAll()
        sfx.buy()
        refreshStatus()
        Toast.makeText(this, "Куплено. Ракет в запасе: $rockets", Toast.LENGTH_SHORT).show()
    }

    private fun buyShield() {
        if (coins < 200) {
            Toast.makeText(this, "Не хватает ${200 - coins} монет", Toast.LENGTH_SHORT).show()
            return
        }
        coins -= 200
        shields++
        saveAll()
        sfx.buy()
        refreshStatus()
        Toast.makeText(this, "Куплено. Щитов в запасе: $shields", Toast.LENGTH_SHORT).show()
    }

    private fun buyMagnet() {
        if (coins < 150) {
            Toast.makeText(this, "Не хватает ${150 - coins} монет", Toast.LENGTH_SHORT).show()
            return
        }
        coins -= 150
        magnets++
        saveAll()
        sfx.buy()
        refreshStatus()
        Toast.makeText(this, "Куплено. Магнитов в запасе: $magnets", Toast.LENGTH_SHORT).show()
    }

    // Карта уровней в виде сетки шестиугольников
    private fun showLevels() {
        playing = false
        ticker.removeCallbacks(tickRun)
        game.pause()
        game.visibility = View.GONE
        buttonsRow?.visibility = View.GONE
        status.visibility = View.GONE

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF15202B.toInt())

        // верхняя строка со счётчиками
        val top = TextView(this)
        top.setTextColor(0xFFFFFFFF.toInt())
        top.textSize = 15f
        top.setPadding(28, 22, 28, 16)
        val stars = level - 1
        top.text = "🪙 $coins    ⭐ $stars/$level    🔓 $unlocked из 100"
        root.addView(top)

        // ── Заголовок с легендой локаций ──
        val legend = TextView(this)
        legend.textSize = 12f
        legend.setTextColor(0xFFB0BEC5.toInt())
        legend.setPadding(28, 0, 28, 8)
        legend.text = "🟫 Пустыня 1–25    🟩 Джунгли 26–50    🟨 Сафари 51–75    ⬜ Зима 76–100"
        root.addView(legend)

        val scroll = android.widget.ScrollView(this)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(14, 4, 14, 14)
        scroll.addView(column)

        // по 25 уровней на локацию — отдельный блок с названием
        val locNames = arrayOf("Пустыня", "Джунгли", "Сафари", "Зима")
        val locColors = intArrayOf(
            0xFFD9A45B.toInt(),
            0xFF4E9B57.toInt(),
            0xFFC2A05A.toInt(),
            0xFFB8CFE6.toInt()
        )
        val locTextColors = intArrayOf(
            0xFF3E2723.toInt(),
            0xFFE8F5E9.toInt(),
            0xFF3E2723.toInt(),
            0xFF1A3A52.toInt()
        )

        for (block in 0 until 4) {
            // заголовок локации
            val head = TextView(this)
            head.text = "${locNames[block]}  ·  ${block * 25 + 1}–${block * 25 + 25}"
            head.textSize = 17f
            head.setTypeface(null, android.graphics.Typeface.BOLD)
            head.setTextColor(0xFFFFFFFF.toInt())
            head.setBackgroundColor(locColors[block])
            head.setPadding(18, 10, 18, 10)
            val hlp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            hlp.setMargins(0, 12, 0, 8)
            column.addView(head, hlp)

            // сетка 5 в ряд — крупные клетки
            val grid = android.widget.GridLayout(this)
            grid.columnCount = 5
            column.addView(grid, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            for (i in 0 until 25) {
                val n = block * 25 + i + 1
                val cell = TextView(this)
                val lp = android.widget.GridLayout.LayoutParams()
                lp.columnSpec = android.widget.GridLayout.spec(i % 5, 1f)
                lp.rowSpec = android.widget.GridLayout.spec(i / 5, 1f)

                val locked = n > unlocked
                val done = n < level
                val current = n == level

                when {
                    current -> {
                        cell.setBackgroundColor(0xFFFFD54F.toInt())
                        cell.setTextColor(0xFF212121.toInt())
                    }
                    locked -> {
                        cell.setBackgroundColor(0xFF37474F.toInt())
                        cell.setTextColor(0xFF78909C.toInt())
                    }
                    done -> {
                        cell.setBackgroundColor(locColors[block])
                        cell.setTextColor(locTextColors[block])
                    }
                    else -> {
                        cell.setBackgroundColor(0xFF546E7A.toInt())
                        cell.setTextColor(0xFFFFFFFF.toInt())
                    }
                }

                cell.text = if (locked) "🔒" else "$n"
                cell.textSize = if (locked) 17f else 20f
                cell.gravity = android.view.Gravity.CENTER
                cell.setTypeface(null, android.graphics.Typeface.BOLD)
                cell.setPadding(4, 26, 4, 26)
                lp.setMargins(7, 7, 7, 7)
                cell.layoutParams = lp

                val target = n
                cell.setOnClickListener {
                    if (target <= unlocked) startPlaying2(target)
                    else toast("Уровень закрыт — пройдите предыдущие")
                }
                grid.addView(cell)
            }
        }

        val back = Button(this)
        back.text = "Назад"
        back.textSize = 16f
        back.setTextColor(0xFFFFFFFF.toInt())
        back.setBackgroundColor(0xFF37474F.toInt())
        back.setOnClickListener { showMainMenu() }
        val blp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        blp.setMargins(24, 8, 24, 24)
        root.addView(back, blp)

        container.removeAllViews()
        container.addView(root)
    }

    // запуск конкретного уровня с карты
    private fun startPlaying2(lvl: Int) {
        level = lvl
        startPlaying()
    }

    // ---------- Колесо удачи ----------
    private val wheelPrizes = arrayOf(
        "200 монет", "100 монет", "400 монет", "1 лев",
        "1 щит", "1 ракета", "×2 монеты", "×3 монеты"
    )
    private val wheelChances = intArrayOf(80, 100, 60, 40, 20, 10, 5, 1)
    private val wheelColors = intArrayOf(
        0xFFF9A825.toInt(), 0xFF43A047.toInt(), 0xFFE53935.toInt(), 0xFFE8A33D.toInt(),
        0xFF42A5F5.toInt(), 0xFFFF7043.toInt(), 0xFFAB47BC.toInt(), 0xFFD81B60.toInt()
    )
    private val SPIN_COOLDOWN_MS = 2L * 60L * 60L * 1000L

    private fun spinLeftMs(): Long =
        (lastSpin + SPIN_COOLDOWN_MS - System.currentTimeMillis()).coerceAtLeast(0L)

    private fun formatSpinLeft(ms: Long): String {
        val total = (ms / 1000L).toInt()
        val h = total / 3600
        val m = (total % 3600) / 60
        val sec = total % 60
        return if (h > 0) "${h} ч ${m} мин" else "${m} мин ${sec} с"
    }

    private fun showWheel() {
        playing = false
        ticker.removeCallbacks(tickRun)
        game.pause()
        game.visibility = View.GONE
        buttonsRow?.visibility = View.GONE
        status.visibility = View.GONE

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setBackgroundColor(0xFF1A1024.toInt())
        root.gravity = android.view.Gravity.CENTER
        root.setPadding(24, 24, 24, 24)

        val title = TextView(this)
        title.text = "КОЛЕСО УДАЧИ"
        title.setTextColor(0xFFFFD54F.toInt())
        title.textSize = 26f
        title.gravity = android.view.Gravity.CENTER
        root.addView(title)

        // центр: слева и справа легенда, между ними крупное колесо
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = android.view.Gravity.CENTER_VERTICAL

        fun legendColumn(items: Array<String>, cols: IntArray): LinearLayout {
            val col = LinearLayout(this)
            col.orientation = LinearLayout.VERTICAL
            for (i in items.indices) {
                val r = LinearLayout(this)
                r.orientation = LinearLayout.HORIZONTAL
                r.gravity = android.view.Gravity.CENTER_VERTICAL
                r.setPadding(0, 3, 0, 3)
                val dot = View(this)
                dot.setBackgroundColor(cols[i])
                r.addView(dot, LinearLayout.LayoutParams(16, 16))
                val lab = TextView(this)
                lab.text = items[i]
                lab.setTextColor(0xFFDDDDDD.toInt())
                lab.textSize = 11f
                lab.setPadding(6, 0, 0, 0)
                r.addView(lab)
                col.addView(r)
            }
            return col
        }

        val leftCol = legendColumn(
            arrayOf("200 монет", "100 монет", "400 монет", "×2 монеты"),
            intArrayOf(wheelColors[0], wheelColors[1], wheelColors[2], wheelColors[6])
        )
        row.addView(leftCol, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val wheelView = WheelView(this)
        wheelView.prizes = wheelPrizes
        wheelView.colors = wheelColors
        row.addView(wheelView, LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
        ))

        val rightCol = legendColumn(
            arrayOf("1 лев", "1 щит", "1 ракета", "×3 монеты"),
            intArrayOf(wheelColors[3], wheelColors[4], wheelColors[5], wheelColors[7])
        )
        row.addView(rightCol, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val rowLp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        )
        rowLp.setMargins(0, 8, 0, 8)
        root.addView(row, rowLp)

        val info = TextView(this)
        info.setTextColor(0xFFFFD54F.toInt())
        info.textSize = 15f
        info.gravity = android.view.Gravity.CENTER
        info.text = "Монеты: $coins"
        root.addView(info)

        val spin = Button(this)
        spin.textSize = 18f
        spin.setTextColor(0xFFFFFFFF.toInt())
        spin.setBackgroundColor(0xFF8E24AA.toInt())
        spin.text = if (spinLeftMs() > 0L) "Через ${formatSpinLeft(spinLeftMs())}" else "Крутить"
        spin.isEnabled = spinLeftMs() <= 0L
        root.addView(spin, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val back = Button(this)
        back.text = "Назад"
        back.textSize = 16f
        back.setTextColor(0xFFFFFFFF.toInt())
        back.setBackgroundColor(0xFF37474F.toInt())
        back.setOnClickListener { showMainMenu() }
        val blp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        blp.setMargins(0, 10, 0, 0)
        root.addView(back, blp)

        spin.setOnClickListener {
            if (spinLeftMs() > 0L) return@setOnClickListener
            val idx = pickPrizeIndex()
            spin.isEnabled = false
            spin.text = "Крутим…"
            wheelView.spinTo(idx) {
                runOnUiThread {
                    applyPrize(idx)
                    lastSpin = System.currentTimeMillis()
                    saveAll()
                    info.text = "Монеты: $coins"
                    spin.text = "Через ${formatSpinLeft(spinLeftMs())}"
                    spin.isEnabled = false
                    toast("Выпало: ${wheelPrizes[idx]}")
                }
            }
        }

        container.removeAllViews()
        container.addView(root)
    }

    private fun pickPrizeIndex(): Int {
        // призы с шансом берём пропорционально, без везения по пустым слотам
        val weights = intArrayOf(80, 100, 60, 40, 20, 10, 5, 1)
        val total = weights.sum()
        val roll = (1..total).random()
        var acc = 0
        for (i in weights.indices) {
            acc += weights[i]
            if (roll <= acc) return i
        }
        return weights.size - 1
    }

    private fun applyPrize(idx: Int) {
        when (idx) {
            0 -> coins += 200
            1 -> coins += 100
            2 -> coins += 400
            3 -> ostriches += 1
            4 -> shields += 1
            5 -> rockets += 1
            6 -> doubles += 1
            7 -> triples += 1
        }
    }

    override fun onPause() {
        super.onPause()
        game.pause()
    }
    override fun onResume() {
        super.onResume()
        game.resume()
    }
    override fun onDestroy() {
        super.onDestroy()
        ticker.removeCallbacks(tickRun)
        sfx.release()
    }
}
