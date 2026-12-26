package dev.multiprompt.companion.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.multiprompt.companion.reader.SessionReaderConnection
import dev.multiprompt.companion.voicecall.VoiceTranscriptReceipt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

@Composable
internal fun VoiceTranscriptReceiptLine(receipt: VoiceTranscriptReceipt?, modifier: Modifier = Modifier) {
    if (receipt == null) return
    Text(
        receipt.label,
        style = Kit.Hint,
        color = Kit.TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.fillMaxWidth().padding(horizontal = Kit.SideChange, vertical = 2.dp).testTag("voice-transcript-receipt"),
    )
}

@Composable
internal fun VoiceTranscriptDeliveryEffect(
    connection: SessionReaderConnection,
    receipt: VoiceTranscriptReceipt?,
    onDelivered: () -> Unit,
) {
    val currentOnDelivered by rememberUpdatedState(onDelivered)
    LaunchedEffect(connection, receipt) {
        if (receipt == null) return@LaunchedEffect
        connection.chatHistorySource.collectLatest { source ->
            if (source == null) return@collectLatest
            source.state.first { receipt.deliveredIn(it.history.multibotMessages) }
            currentOnDelivered()
        }
    }
}
