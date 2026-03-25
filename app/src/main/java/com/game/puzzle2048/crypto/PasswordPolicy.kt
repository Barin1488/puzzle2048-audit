package com.game.puzzle2048.crypto

object PasswordPolicy {

    private const val MIN_LENGTH = 10
    private const val MAX_LENGTH = 128
    private val WEAK_PATTERNS = listOf(
        "password", "пароль", "qwerty", "1234", "12345", "123456",
        "admin", "secret", "vault", "letmein", "welcome"
    )

    fun validateNewSecret(secret: String, currentSecret: String? = null): String? {
        if (secret != secret.trim()) {
            return "Уберите пробелы в начале и конце кода"
        }
        if (secret.length < MIN_LENGTH) {
            return "Код должен быть не короче $MIN_LENGTH символов"
        }
        if (secret.length > MAX_LENGTH) {
            return "Код слишком длинный"
        }
        if (secret == secret.reversed()) {
            return "Код не должен быть палиндромом"
        }
        if (currentSecret != null && secret == currentSecret) {
            return "Новый код должен отличаться от текущего"
        }
        if (secret.toSet().size < 4) {
            return "Код слишком однообразный"
        }

        val categories = listOf(
            secret.any(Char::isLowerCase),
            secret.any(Char::isUpperCase),
            secret.any(Char::isDigit),
            secret.any { !it.isLetterOrDigit() }
        ).count { it }
        if (categories < 3 && !(categories >= 2 && secret.length >= 16)) {
            return "Используйте буквы разных регистров, цифры и знаки"
        }

        val lowered = secret.lowercase()
        if (WEAK_PATTERNS.any(lowered::contains)) {
            return "Код слишком предсказуемый"
        }
        if (isSimpleSequence(secret)) {
            return "Код не должен быть простой последовательностью"
        }
        return null
    }

    private fun isSimpleSequence(secret: String): Boolean {
        if (secret.length < 6) return false
        val chars = secret.toCharArray()
        var ascending = true
        var descending = true
        for (index in 1 until chars.size) {
            val delta = chars[index].code - chars[index - 1].code
            ascending = ascending && delta == 1
            descending = descending && delta == -1
        }
        return ascending || descending
    }
}