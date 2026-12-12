package app.ratatoskr.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// Alvo JVM só existe para os testes do núcleo no PC.
@Composable
actual fun ScreenAwake(keepOn: Boolean, dim: Boolean) = Unit

actual fun Modifier.excludeSystemGestures(): Modifier = this

actual fun uptimeMillis(): Long = System.nanoTime() / 1_000_000

actual fun systemRow(): Pair<String, String> = "JVM" to System.getProperty("java.version").orEmpty()

actual fun deviceModel(): String = System.getProperty("os.name").orEmpty()
