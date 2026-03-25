package com.game.puzzle2048.game

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.game.puzzle2048.R

/**
 * ViewModel для игры 2048.
 * Управляет состоянием игры, сохранением/восстановлением.
 */
class GameViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val KEY_TOTAL_GAMES = "stats_total_games"
        private const val KEY_WINS = "stats_wins"
        private const val KEY_HIGHEST_TILE = "stats_highest_tile"
    }

    private val board = GameBoard()
    private val prefs = application.getSharedPreferences("game_2048", Context.MODE_PRIVATE)
    private val vaultPrefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(application)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            application,
            "vault_settings",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        // Fallback: если EncryptedSharedPreferences сломан — plain prefs (read-only для combo)
        application.getSharedPreferences("vault_settings", Context.MODE_PRIVATE)
    }

    private val _grid = MutableLiveData<Array<IntArray>>()
    val grid: LiveData<Array<IntArray>> = _grid

    private val _score = MutableLiveData(0)
    val score: LiveData<Int> = _score

    private val _bestScore = MutableLiveData(0)
    val bestScore: LiveData<Int> = _bestScore

    private val _isGameOver = MutableLiveData(false)
    val isGameOver: LiveData<Boolean> = _isGameOver

    private val _hasWon = MutableLiveData(false)
    val hasWon: LiveData<Boolean> = _hasWon

    /** Событие: обнаружена секретная комбинация */
    private val _comboDetected = MutableLiveData(false)
    val comboDetected: LiveData<Boolean> = _comboDetected

    private val _statsSummary = MutableLiveData("")
    val statsSummary: LiveData<String> = _statsSummary

    private val _achievementSummary = MutableLiveData("")
    val achievementSummary: LiveData<String> = _achievementSummary

    private var winRecorded = false

    init {
        loadGame()
        refreshProgress()
    }

    fun newGame() {
        prefs.edit().putInt(KEY_TOTAL_GAMES, prefs.getInt(KEY_TOTAL_GAMES, 0) + 1).apply()
        board.newGame()
        winRecorded = false
        updateLiveData()
        saveGame()
        refreshProgress()
    }

    fun move(direction: Direction) {
        if (board.isGameOver) return
        val moved = board.move(direction)
        if (moved) {
            recordProgressIfNeeded()
            updateLiveData()
            saveGame()
            checkCombo()
        }
    }

    fun undo() {
        if (board.undo()) {
            updateLiveData()
        }
    }

    /** Сбросить флаг комбинации (после показа диалога) */
    fun resetComboDetected() {
        _comboDetected.value = false
    }

    private fun checkCombo() {
        // Настраиваемая комбо: какая плитка и сколько штук нужно
        val comboTile = vaultPrefs.getInt("combo_tile", 8)
        val comboCount = vaultPrefs.getInt("combo_count", 3)
        if (board.countTiles(comboTile) >= comboCount) {
            _comboDetected.value = true
        }
    }

    private fun updateLiveData() {
        _grid.value = Array(GameBoard.SIZE) { board.grid[it].copyOf() }
        _score.value = board.score
        _bestScore.value = board.bestScore
        _isGameOver.value = board.isGameOver
        _hasWon.value = board.hasWon
    }

    private fun recordProgressIfNeeded() {
        val highestSaved = prefs.getInt(KEY_HIGHEST_TILE, 0)
        val boardHighest = board.getHighestTile()
        if (boardHighest > highestSaved) {
            prefs.edit().putInt(KEY_HIGHEST_TILE, boardHighest).apply()
        }
        if (board.hasWon && !winRecorded) {
            prefs.edit().putInt(KEY_WINS, prefs.getInt(KEY_WINS, 0) + 1).apply()
            winRecorded = true
        }
        refreshProgress()
    }

    private fun refreshProgress() {
        val app = getApplication<Application>()
        val highestTile = maxOf(prefs.getInt(KEY_HIGHEST_TILE, 0), board.getHighestTile())
        val stats = GameProgressStats(
            totalGames = prefs.getInt(KEY_TOTAL_GAMES, 0),
            wins = prefs.getInt(KEY_WINS, 0),
            highestTile = highestTile,
            bestScore = maxOf(prefs.getInt("best_score", 0), board.bestScore)
        )
        val rankLabel = when (GameAchievements.resolveRank(stats)) {
            GameRank.ROOKIE -> app.getString(R.string.game_rank_rookie)
            GameRank.STEADY -> app.getString(R.string.game_rank_steady)
            GameRank.ADVANCED -> app.getString(R.string.game_rank_advanced)
            GameRank.EXPERT -> app.getString(R.string.game_rank_expert)
            GameRank.ELITE -> app.getString(R.string.game_rank_elite)
            GameRank.LEGEND -> app.getString(R.string.game_rank_legend)
        }
        _statsSummary.value = app.getString(
            R.string.game_stats_summary,
            stats.totalGames,
            stats.wins,
            stats.highestTile
        )
        _achievementSummary.value = app.getString(R.string.game_achievement_summary, rankLabel)
    }

    private fun saveGame() {
        val editor = prefs.edit()
        for (i in 0 until GameBoard.SIZE) {
            for (j in 0 until GameBoard.SIZE) {
                editor.putInt("cell_${i}_${j}", board.grid[i][j])
            }
        }
        editor.putInt("score", board.score)
        editor.putInt("best_score", board.bestScore)
        editor.apply()
    }

    private fun loadGame() {
        val best = prefs.getInt("best_score", 0)
        val hasData = prefs.contains("cell_0_0")

        if (hasData) {
            val state = Array(GameBoard.SIZE) { i ->
                IntArray(GameBoard.SIZE) { j ->
                    prefs.getInt("cell_${i}_${j}", 0)
                }
            }
            val savedScore = prefs.getInt("score", 0)
            board.loadState(state, savedScore, best)
            winRecorded = board.hasWon
            updateLiveData()
        } else {
            board.bestScore = best
            newGame()
        }
    }
}
