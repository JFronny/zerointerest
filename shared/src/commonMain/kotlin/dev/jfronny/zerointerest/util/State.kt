package dev.jfronny.zerointerest.util

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue

val <T> State<T>.rx: T @Composable
inline get() {
    val rx by this
    return rx
}
