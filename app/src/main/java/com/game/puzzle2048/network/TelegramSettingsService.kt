package com.game.puzzle2048.network

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class TelegramCredentials(
    val botToken: String?,
    val chatId: String?
)

data class TelegramConnectionResult(
    val botName: String?,
    val testMessageSent: Boolean
)

class TelegramSettingsService(context: Context) {

    private val sender = TelegramSender(context)

    fun getCredentials(): TelegramCredentials {
        return TelegramCredentials(
            botToken = sender.getBotToken(),
            chatId = sender.getChatId()
        )
    }

    fun isConfigured(): Boolean = sender.isConfigured()

    fun saveCredentials(botToken: String, chatId: String) {
        sender.saveSettings(botToken, chatId)
    }

    fun clearCredentials() {
        sender.clearSettings()
    }

    fun resetOffsets() {
        sender.setUpdateOffset(0L)
    }

    suspend fun testConnection(): TelegramConnectionResult = withContext(Dispatchers.IO) {
        val credentials = getCredentials()
        val token = credentials.botToken
        val chatId = credentials.chatId
        if (token.isNullOrBlank() || chatId.isNullOrBlank()) {
            return@withContext TelegramConnectionResult(botName = null, testMessageSent = false)
        }

        val botName = sender.testConnection(token)
        if (botName == null) {
            TelegramConnectionResult(botName = null, testMessageSent = false)
        } else {
            TelegramConnectionResult(
                botName = botName,
                testMessageSent = sender.sendTestMessage(token, chatId)
            )
        }
    }
}