package com.game.puzzle2048.game

import org.junit.Assert.assertEquals
import org.junit.Test

class GameBoardTest {

    @Test
    fun highestTile_isCalculatedFromLoadedState() {
        val board = GameBoard()
        board.loadState(
            arrayOf(
                intArrayOf(2, 4, 8, 16),
                intArrayOf(32, 64, 128, 256),
                intArrayOf(512, 1024, 0, 0),
                intArrayOf(0, 0, 0, 0)
            ),
            currentScore = 2048,
            best = 4096
        )

        assertEquals(1024, board.getHighestTile())
        assertEquals(1, board.countTiles(1024))
    }
}
