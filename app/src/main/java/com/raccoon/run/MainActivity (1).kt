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

        fun addButton(text: String, action: () -> Unit) {
            val b = Button(this)
            b.text = text
            b.textSize = 11f
            b.setOnClickListener { action() }
            buttons.addView(b, LinearLayout.LayoutParams(0, 140, 1f))
        }

        addButton("Магазин") { showShop() }
        addButton("Уровни") { showLevels() }
        addButton("Ракета") { game.useRocket() }
        addButton("Щит") { game.useShield() }
        addButton("Магнит") { game.useMagnet() }
        addButton("×2 монеты") { if (game.useDouble()) toast("Двойные монеты 30 с") else toast("Нет бонуса ×2") }
        addButton("×3 монеты") { if (game.useTriple()) toast("Тройные монеты 15 с") else toast("Нет бонуса ×3") }
        addButton("Страус") { if (game.useOstrich()) toast("Страус!") else toast("Нет страусов") }
        addButton("Пауза") { if (game.isPaused()) game.resume() else game.pause() }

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
            "Страус — 200 монет (в запасе: $ostriches)",
            "Жизнь навсегда — $lifePrice монет (куплено: $extraLives из 4)"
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

    // цена жизни растёт: 500, 1500, 3000, 5000
    private fun lifePriceFor(bought: Int): Int = when (bought) {
        0 -> 500
        1 -> 1500
        2 -> 3000
        else -> 5000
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
        toast("Куплено. Страусов в запасе: $ostriches")
    }

    private fun buyLife() {
        if (extraLives >= 4) { toast("Все 4 жизни уже куплены"); return }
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

    private fun showLevels() {
        val items = (1..100).map {
            val goal = 500 + (it - 1) * 200
            val mark = when {
                it > unlocked -> "🔒"
                it == level -> "▶"
                else -> "✓"
            }
            "$mark Уровень $it · ${RunView.Loc.forLevel(it).title} · $goal м"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Выбор уровня")
            .setItems(items) { _, idx ->
                if (idx + 1 <= unlocked) startLevel(idx + 1)
                else toast("Уровень закрыт")
            }
            .setNegativeButton("Отмена", null)
            .show()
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
