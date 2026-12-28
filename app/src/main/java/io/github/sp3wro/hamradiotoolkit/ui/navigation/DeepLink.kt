package io.github.sp3wro.hamradiotoolkit.ui.navigation

import android.content.Intent

/** Ekran do otwarcia po dotknięciu powiadomienia (dodatki Intentu dla MainActivity). */
sealed class DeepLink {
    data class Satellite(val name: String) : DeepLink()
    object Propagation : DeepLink()
    data class MeteorShower(val showerId: String) : DeepLink()
    object DxCluster : DeepLink()
    object Contests : DeepLink()

    fun writeTo(intent: Intent) {
        when (this) {
            is Satellite -> intent.putExtra(EXTRA_TARGET, TARGET_SATELLITE).putExtra(EXTRA_ARG, name)
            Propagation -> intent.putExtra(EXTRA_TARGET, TARGET_PROPAGATION)
            is MeteorShower -> intent.putExtra(EXTRA_TARGET, TARGET_METEORS).putExtra(EXTRA_ARG, showerId)
            DxCluster -> intent.putExtra(EXTRA_TARGET, TARGET_DX)
            Contests -> intent.putExtra(EXTRA_TARGET, TARGET_CONTESTS)
        }
    }

    companion object {
        private const val EXTRA_TARGET = "io.github.sp3wro.hamradiotoolkit.OPEN_TARGET"
        private const val EXTRA_ARG = "io.github.sp3wro.hamradiotoolkit.OPEN_ARG"
        private const val TARGET_SATELLITE = "satellite"
        private const val TARGET_PROPAGATION = "propagation"
        private const val TARGET_METEORS = "meteors"
        private const val TARGET_DX = "dx_cluster"
        private const val TARGET_CONTESTS = "contests"

        fun from(intent: Intent?): DeepLink? {
            val extras = intent ?: return null
            val arg = extras.getStringExtra(EXTRA_ARG).orEmpty()
            return when (extras.getStringExtra(EXTRA_TARGET)) {
                TARGET_SATELLITE -> Satellite(arg)
                TARGET_PROPAGATION -> Propagation
                TARGET_METEORS -> MeteorShower(arg)
                TARGET_DX -> DxCluster
                TARGET_CONTESTS -> Contests
                else -> null
            }
        }
    }
}
