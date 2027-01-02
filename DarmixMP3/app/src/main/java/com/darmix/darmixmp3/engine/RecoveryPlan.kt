package com.darmix.darmixmp3.engine

enum class Route(val arguments: String) {
    STANDARD("youtube:skip=translated_subs"),
    WITHOUT_VISIONOS("youtube:player_client=default,-visionos;skip=translated_subs"),
    SIMPLE("youtube:player_client=visionos,web_embedded;skip=translated_subs")
}

sealed interface RecoveryStep {
    data object WaitNetwork : RecoveryStep
    data class Retry(val delay: Long) : RecoveryStep
    data class CoolDown(val delay: Long) : RecoveryStep
    data class Update(val channel: EngineChannel) : RecoveryStep
    data object UsePrevious : RecoveryStep
    data object GiveUp : RecoveryStep
}

class RecoveryPlan {

    var route = Route.STANDARD
        private set
    var networkRetries = 0
        private set
    private var networkWaits = 0
    private var coolDowns = 0
    private var updates = 0
    private var previousTried = false

    fun next(reason: DownloadError, online: Boolean): RecoveryStep {
        val disconnected = !online && reason.retryWithUpdate
        return when {
            reason == DownloadError.NETWORK || disconnected -> afterNetworkError(online)
            reason == DownloadError.BOT_CHECK -> afterLimit()
            reason == DownloadError.ENGINE -> afterEngineError()
            else -> RecoveryStep.GiveUp
        }
    }

    fun restartRoutes() {
        route = Route.STANDARD
    }

    private fun afterNetworkError(online: Boolean): RecoveryStep {
        if (!online) {
            return if (networkWaits++ < MAX_WAITS) RecoveryStep.WaitNetwork else RecoveryStep.GiveUp
        }
        return if (networkRetries++ < MAX_RETRIES) {
            RecoveryStep.Retry(1_500L * networkRetries)
        } else {
            RecoveryStep.GiveUp
        }
    }

    private fun afterLimit(): RecoveryStep {
        if (route == Route.STANDARD) return advance()
        if (coolDowns >= COOL_DOWNS.size) return RecoveryStep.GiveUp
        restartRoutes()
        return RecoveryStep.CoolDown(COOL_DOWNS[coolDowns++])
    }

    private fun afterEngineError(): RecoveryStep {
        if (route != Route.entries.last()) return advance()
        if (updates < EngineChannel.entries.size) {
            return RecoveryStep.Update(EngineChannel.entries[updates++])
        }
        if (!previousTried) {
            previousTried = true
            return RecoveryStep.UsePrevious
        }
        return RecoveryStep.GiveUp
    }

    private fun advance(): RecoveryStep {
        route = Route.entries[route.ordinal + 1]
        return RecoveryStep.Retry(ROUTE_DELAY)
    }

    private companion object {
        const val MAX_WAITS = 5
        const val MAX_RETRIES = 3
        const val ROUTE_DELAY = 2_000L
        val COOL_DOWNS = longArrayOf(30_000L, 90_000L)
    }
}
