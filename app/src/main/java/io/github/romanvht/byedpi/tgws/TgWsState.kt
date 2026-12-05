package io.github.romanvht.byedpi.tgws

data class TgWsStats(
    val total: Long = 0L,
    val active: Long = 0L,
    val ws: Long = 0L,
    val cf: Long = 0L,
    val errors: Long = 0L,
    val upText: String = "",
    val downText: String = "",
    val rawSummary: String = "",
) {
    companion object {
        fun parse(raw: String?): TgWsStats {
            if (raw.isNullOrBlank()) return TgWsStats()
            val map = HashMap<String, String>(16)
            for (token in raw.trim().split(Regex("""\s+"""))) {
                val eq = token.indexOf('=')
                if (eq > 0 && eq < token.length - 1) {
                    map[token.substring(0, eq)] = token.substring(eq + 1)
                }
            }
            return TgWsStats(
                total = map["total"]?.toLongOrNull() ?: 0L,
                active = map["active"]?.toLongOrNull() ?: 0L,
                ws = map["ws"]?.toLongOrNull() ?: 0L,
                cf = map["cf"]?.toLongOrNull() ?: 0L,
                errors = map["err"]?.toLongOrNull() ?: 0L,
                upText = map["up"].orEmpty(),
                downText = map["down"].orEmpty(),
                rawSummary = raw.trim(),
            )
        }
    }
}

data class TgWsUiState(
    val isRunning: Boolean = false,
    val isBusy: Boolean = false,
    val port: Int = TgWsController.DEFAULT_PORT,
    val cfEnabled: Boolean = true,
    val httpPort80: Boolean = true,
    val activeDomain: String = "",
    val stats: TgWsStats = TgWsStats(),
    val lastError: String? = null,
)
