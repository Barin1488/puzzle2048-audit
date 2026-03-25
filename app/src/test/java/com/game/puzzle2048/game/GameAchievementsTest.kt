package com.game.puzzle2048.game

import org.junit.Assert.assertEquals
import org.junit.Test

class GameAchievementsTest {

    @Test
    fun rank_isRookieForFreshProfile() {
        val rank = GameAchievements.resolveRank(GameProgressStats(0, 0, 32, 128))
        assertEquals(GameRank.ROOKIE, rank)
    }

    @Test
    fun rank_isLegendFor2048Tile() {
        val rank = GameAchievements.resolveRank(GameProgressStats(42, 6, 2048, 18000))
        assertEquals(GameRank.LEGEND, rank)
    }
}