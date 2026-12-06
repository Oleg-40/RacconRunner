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

class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var game: RunView
    private lateinit var status: TextView
    private lateinit var sfx: Sfx

    private var level = 1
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
        level = prefs.getInt("level", 1).coerceIn(1, 50)
        unlocked = prefs.getInt("unlocked", level).coerceIn(1, 50)
        coins = prefs.getInt("coins", 0)
        rockets = prefs.getInt("rockets", 0)
        shields = prefs.getInt("shields", 0)
        magnets = prefs.getInt("magnets", 0)
        bestMeters = prefs.getInt("bestMeters", 0)

        sfx = Sfx(this)

        status = TextView(this)
        status.setTextColor(0xFFFFFFFF.toInt())
        status.textSize = 15f
        status.setPadding(28, 28, 28, 28)
        status.text = "Уровень 1"

        game = RunView(this)

        val root = LinearLayout(this)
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
        addButton("Пауза") { if (game.isPaused()) game.resume() else game.pause() }

        root.addView(buttons, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        setContentView(root)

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


        startLevel(level)
        ticker.post(tickRun)
    }

    private fun startLevel(lvl: Int) {
        level = lvl.coerceIn(1, 50)
        if (level > unlocked) unlocked = level
        saveAll()
        game.startLevel(level, rockets, shields, magnets)
        refreshStatus()
    }

    private fun saveAll() {
        if (unlocked < level) unlocked = level
        prefs.edit()
            .putInt("level", level.coerceIn(1, 50))
            .putInt("unlocked", unlocked.coerceIn(1, 50))
            .putInt("coins", coins)
            .putInt("rockets", rockets)
            .putInt("shields", shields)
            .putInt("magnets", magnets)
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
        status.text = "Уровень $level/50   Монеты: $coins   Р: $rockets  Щ: $shields  М: $magnets   Рекорд: $bestMeters м"
    }

    private fun showShop() {
        val options = arrayOf(
            "Ракета — 100 монет (в запасе: $rockets)",
            "Щит — 200 монет (в запасе: $shields)",
            "Магнит — 150 монет (в запасе: $magnets)"
        )
        AlertDialog.Builder(this)
            .setTitle("Магазин · монеты: $coins")
            .setItems(options) { _, i ->
                when (i) {
                    0 -> buyRocket()
                    1 -> buyShield()
                    else -> buyMagnet()
                }
            }
            .setNegativeButton("Закрыть", null)
            .show()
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
        val unlockedCount = unlocked
        val items = (1..unlockedCount).map { "Уровень $it · ${RunView.Loc.forLevel(it).title}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Выбор уровня")
            .setItems(items) { _, idx ->
                startLevel(idx + 1)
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
