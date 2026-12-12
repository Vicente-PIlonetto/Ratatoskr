package app.ratatoskr.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Mantém a tela acesa enquanto [keepOn]; com [dim], baixa o brilho ao mínimo. */
@Composable
expect fun ScreenAwake(keepOn: Boolean, dim: Boolean)

/** Pede ao sistema para não usar gestos de borda sobre o trackpad (Android). */
expect fun Modifier.excludeSystemGestures(): Modifier

/** Milissegundos monotônicos, para o relógio dos gestos. */
expect fun uptimeMillis(): Long

/** Nome do sistema e versão ("Android 12 (API 31)", "iPadOS 18.1"). */
expect fun systemRow(): Pair<String, String>

/** Fabricante e modelo do aparelho. */
expect fun deviceModel(): String
