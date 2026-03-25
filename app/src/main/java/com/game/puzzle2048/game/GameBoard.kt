package com.game.puzzle2048.game

import kotlin.random.Random

/**
 * Ядро игровой логики 2048.
 * Чистая модель без зависимостей от Android.
 */
class GameBoard {

    companion object {
        const val SIZE = 4
    }

    val grid = Array(SIZE) { IntArray(SIZE) }
    var score: Int = 0
        private set
    var bestScore: Int = 0
    var isGameOver: Boolean = false
        private set
    var hasWon: Boolean = false
        private set

    private var previousGrid: Array<IntArray>? = null
    private var previousScore: Int = 0

    /** Начать новую игру */
    fun newGame() {
        for (row in grid) row.fill(0)
        score = 0
        isGameOver = false
        hasWon = false
        previousGrid = null
        addRandomTile()
        addRandomTile()
    }

    /** Загрузить состояние (при восстановлении) */
    fun loadState(state: Array<IntArray>, currentScore: Int, best: Int) {
        for (i in 0 until SIZE) {
            for (j in 0 until SIZE) {
                grid[i][j] = state[i][j]
            }
        }
        score = currentScore
        bestScore = best
        checkGameState()
    }

    /** Отменить последний ход */
    fun undo(): Boolean {
        val prev = previousGrid ?: return false
        for (i in 0 until SIZE) {
            for (j in 0 until SIZE) {
                grid[i][j] = prev[i][j]
            }
        }
        score = previousScore
        previousGrid = null
        isGameOver = false
        return true
    }

    /** Выполнить ход. Возвращает true если доска изменилась */
    fun move(direction: Direction): Boolean {
        savePreviousState()
        val moved = when (direction) {
            Direction.LEFT -> moveLeft()
            Direction.RIGHT -> moveRight()
            Direction.UP -> moveUp()
            Direction.DOWN -> moveDown()
        }
        if (moved) {
            addRandomTile()
            if (score > bestScore) bestScore = score
            checkGameState()
        }
        return moved
    }

    /** Подсчитать количество плиток с определённым значением */
    fun countTiles(value: Int): Int {
        var count = 0
        for (row in grid) {
            for (cell in row) {
                if (cell == value) count++
            }
        }
        return count
    }

    fun getHighestTile(): Int {
        var highest = 0
        for (row in grid) {
            for (cell in row) {
                if (cell > highest) highest = cell
            }
        }
        return highest
    }

    /** Получить список пустых клеток */
    private fun getEmptyCells(): List<Pair<Int, Int>> {
        val empty = mutableListOf<Pair<Int, Int>>()
        for (i in 0 until SIZE) {
            for (j in 0 until SIZE) {
                if (grid[i][j] == 0) empty.add(i to j)
            }
        }
        return empty
    }

    /** Добавить случайную плитку (90% — 2, 10% — 4) */
    private fun addRandomTile() {
        val empty = getEmptyCells()
        if (empty.isEmpty()) return
        val (row, col) = empty[Random.nextInt(empty.size)]
        grid[row][col] = if (Random.nextFloat() < 0.9f) 2 else 4
    }

    private fun savePreviousState() {
        previousGrid = Array(SIZE) { grid[it].copyOf() }
        previousScore = score
    }

    // === Ходы ===

    private fun moveLeft(): Boolean {
        var moved = false
        for (i in 0 until SIZE) {
            val result = mergeLine(grid[i])
            if (!result.contentEquals(grid[i])) moved = true
            grid[i] = result
        }
        return moved
    }

    private fun moveRight(): Boolean {
        var moved = false
        for (i in 0 until SIZE) {
            val reversed = grid[i].reversedArray()
            val result = mergeLine(reversed).reversedArray()
            if (!result.contentEquals(grid[i])) moved = true
            grid[i] = result
        }
        return moved
    }

    private fun moveUp(): Boolean {
        var moved = false
        for (j in 0 until SIZE) {
            val column = IntArray(SIZE) { grid[it][j] }
            val result = mergeLine(column)
            if (!result.contentEquals(column)) moved = true
            for (i in 0 until SIZE) grid[i][j] = result[i]
        }
        return moved
    }

    private fun moveDown(): Boolean {
        var moved = false
        for (j in 0 until SIZE) {
            val column = IntArray(SIZE) { grid[SIZE - 1 - it][j] }
            val result = mergeLine(column)
            if (!result.contentEquals(column)) moved = true
            for (i in 0 until SIZE) grid[SIZE - 1 - i][j] = result[i]
        }
        return moved
    }

    /**
     * Сжать и объединить линию влево.
     * [2, 0, 2, 4] → [4, 4, 0, 0]
     */
    private fun mergeLine(line: IntArray): IntArray {
        val result = IntArray(SIZE)
        var pos = 0
        var skipNext = false

        // Убрать нули
        val nonZero = line.filter { it != 0 }

        for (i in nonZero.indices) {
            if (skipNext) {
                skipNext = false
                continue
            }
            if (i + 1 < nonZero.size && nonZero[i] == nonZero[i + 1]) {
                result[pos] = nonZero[i] * 2
                score += result[pos]
                skipNext = true
            } else {
                result[pos] = nonZero[i]
            }
            pos++
        }
        return result
    }

    /** Проверить состояние: победа или поражение */
    private fun checkGameState() {
        // Проверка на 2048
        for (row in grid) {
            for (cell in row) {
                if (cell == 2048) hasWon = true
            }
        }

        // Проверка на game over
        if (getEmptyCells().isNotEmpty()) {
            isGameOver = false
            return
        }

        // Есть ли возможные слияния?
        for (i in 0 until SIZE) {
            for (j in 0 until SIZE) {
                val current = grid[i][j]
                if (j + 1 < SIZE && current == grid[i][j + 1]) { isGameOver = false; return }
                if (i + 1 < SIZE && current == grid[i + 1][j]) { isGameOver = false; return }
            }
        }
        isGameOver = true
    }
}

enum class Direction {
    LEFT, RIGHT, UP, DOWN
}
