package io.github.sp3wro.hamradiotoolkit.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/**
 * Nie wygasza ekranu, dopóki [enabled] – podczas nasłuchu dekoderów. Po zgaśnięciu ekranu Android
 * odcina aplikacji mikrofon i odbiór (np. obrazu SSTV) urywa się w połowie.
 */
@Composable
fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}
