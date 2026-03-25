package com.game.puzzle2048.network

import android.content.Context
import javax.crypto.spec.SecretKeySpec

class TelegramUpdateService(context: Context) {

    private val telegramSender = TelegramSender(context)
    private val telegramPoller = TelegramPoller(context)

    fun isConfigured(): Boolean = telegramSender.isConfigured()

    suspend fun pollUpdates(masterKey: SecretKeySpec): TelegramPoller.PollResult {
        return telegramPoller.poll(masterKey)
    }
}