package com.game.puzzle2048.game

data class GameProgressStats(
    val totalGames: Int,
    val wins: Int,
    val highestTile: Int,
    val bestScore: Int
)

object GameAchievements {
    fun resolveRank(stats: GameProgressStats): GameRank {
        val tile = stats.highestTile
        return when {
            tile >= 2048 -> GameRank.LEGEND
            tile >= 1024 -> GameRank.ELITE
            tile >= 512 -> GameRank.EXPERT
            tile >= 256 -> GameRank.ADVANCED
            tile >= 128 || stats.wins >= 1 -> GameRank.STEADY
            else -> GameRank.ROOKIE
        }
    }
}

enum class GameRank {
    ROOKIE,
    STEADY,
    ADVANCED,
    EXPERT,
    ELITE,
    LEGEND
}
