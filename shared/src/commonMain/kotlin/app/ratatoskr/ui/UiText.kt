package app.ratatoskr.ui

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** Texto traduzível guardado em estado: a tela escolhe o idioma na hora de mostrar. */
class UiText(val res: StringResource, vararg val args: Any) {
    override fun equals(other: Any?) = other is UiText && other.res == res && other.args.contentEquals(args)
    override fun hashCode() = res.hashCode() * 31 + args.contentHashCode()
}

@Composable
fun UiText.asString(): String = stringResource(res, *args)

suspend fun UiText.load(): String = getString(res, *args)
