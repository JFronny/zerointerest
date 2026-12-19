package dev.jfronny.zerointerest.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import de.connect2x.trixnity.client.room
import de.connect2x.trixnity.client.store.originTimestamp
import de.connect2x.trixnity.client.store.sender
import de.connect2x.trixnity.core.model.EventId
import de.connect2x.trixnity.core.model.RoomId
import de.connect2x.trixnity.core.model.UserId
import dev.jfronny.zerointerest.data.ZeroInterestTransactionEvent
import dev.jfronny.zerointerest.data.ZiConfigStateEvent
import dev.jfronny.zerointerest.data.money.MonetaryUnit
import dev.jfronny.zerointerest.data.money.toMoney
import dev.jfronny.zerointerest.formatLocalized
import dev.jfronny.zerointerest.service.SummaryTrustService
import dev.jfronny.zerointerest.service.client.MatrixZiClient
import dev.jfronny.zerointerest.shared.generated.resources.*
import dev.jfronny.zerointerest.ui.component.BackButton
import dev.jfronny.zerointerest.ui.component.IconSize
import dev.jfronny.zerointerest.ui.component.PreviewUserUI
import dev.jfronny.zerointerest.ui.component.UnsupportedRoomProtocolContent
import dev.jfronny.zerointerest.ui.component.UserUI
import dev.jfronny.zerointerest.ui.theme.AppTheme
import dev.jfronny.zerointerest.util.rx
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TransactionDetailsScreen(
    client: MatrixZiClient,
    roomId: RoomId,
    transactionId: EventId,
    onBack: () -> Unit,
) {
    val eventState by produceState<TransactionDetailsUiState>(
        initialValue = TransactionDetailsUiState.Loading,
        roomId,
        transactionId,
    ) {
        val timelineEvent = withTimeoutOrNull(6.seconds) {
            client.client.room.getTimelineEvent(roomId, transactionId) {
                fetchTimeout = 5.seconds
                allowReplaceContent = false
            }.filterNotNull().first()
        }
        value = if (timelineEvent == null) {
            TransactionDetailsUiState.NotFound
        } else {
            val content = timelineEvent.content?.getOrNull() as? ZeroInterestTransactionEvent
            if (content == null) {
                TransactionDetailsUiState.NotFound
            } else {
                TransactionDetailsUiState.Loaded(
                    content = content,
                    sender = timelineEvent.sender,
                    timestamp = timelineEvent.originTimestamp,
                    includedInSummary = null,
                )
            }
        }
    }
    val trust = koinInject<SummaryTrustService>()
    val included by remember(roomId, transactionId) {
        flow {
            emit(trust.getSummariesReferencingTransactions(roomId, setOf(transactionId)))
        }
    }.collectAsState(null)
    val userUI = UserUI(client.client, roomId)
    val roomConfig = client.getRoomConfigFlow(roomId).collectAsState(ZiConfigStateEvent.Unknown).rx
    val state = when (val current = eventState) {
        is TransactionDetailsUiState.Loaded -> current.copy(
            includedInSummary = included?.let { it[transactionId]?.isNotEmpty() == true },
        )

        else -> current
    }

    when (roomConfig) {
        ZiConfigStateEvent.Unknown -> {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(Res.string.transaction_details)) },
                        navigationIcon = { BackButton(onBack = onBack) },
                    )
                },
            ) { padding ->
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingIndicator(Modifier.size(128.dp))
                }
            }
        }

        is ZiConfigStateEvent.Newer -> {
            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(Res.string.transaction_details)) },
                        navigationIcon = { BackButton(onBack = onBack) },
                    )
                },
            ) { padding ->
                UnsupportedRoomProtocolContent(
                    version = roomConfig.version,
                    modifier = Modifier.fillMaxSize().padding(padding),
                )
            }
        }

        is ZiConfigStateEvent.Acceptable -> {
            TransactionDetailsContent(
                state = state,
                userUI = userUI,
                monetaryUnit = roomConfig.currency,
                onBack = onBack,
            )
        }
    }
}

sealed interface TransactionDetailsUiState {
    object Loading : TransactionDetailsUiState

    object NotFound : TransactionDetailsUiState

    data class Loaded(
        val content: ZeroInterestTransactionEvent,
        val sender: UserId,
        val timestamp: Long,
        val includedInSummary: Boolean?,
    ) : TransactionDetailsUiState
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TransactionDetailsContent(
    state: TransactionDetailsUiState,
    userUI: UserUI,
    monetaryUnit: MonetaryUnit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.transaction_details)) },
                navigationIcon = {
                    BackButton(onBack = onBack)
                },
            )
        },
    ) { padding ->
        when (state) {
            TransactionDetailsUiState.Loading -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    LoadingIndicator(Modifier.size(128.dp))
                }
            }

            TransactionDetailsUiState.NotFound -> {
                Box(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(Res.string.transaction_not_found),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }

            is TransactionDetailsUiState.Loaded -> TransactionDetailsLoadedContent(
                event = state,
                includedInSummary = state.includedInSummary,
                userUI = userUI,
                monetaryUnit = monetaryUnit,
                modifier = Modifier.padding(padding),
            )
        }
    }
}

@Composable
private fun TransactionDetailsLoadedContent(
    event: TransactionDetailsUiState.Loaded,
    includedInSummary: Boolean?,
    userUI: UserUI,
    monetaryUnit: MonetaryUnit,
    modifier: Modifier = Modifier,
) = Box(
    modifier = modifier.fillMaxSize(),
    contentAlignment = Alignment.TopCenter,
) {
    LazyColumn(
        modifier = Modifier
            .widthIn(max = 800.dp)
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (includedInSummary == false) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            stringResource(Res.string.not_included_in_summary),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }

        item {
            val descText = if (event.content.description == ZeroInterestTransactionEvent.PAYMENT_DESCRIPTION) stringResource(Res.string.payment) else event.content.description
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = event.content.total.format(monetaryUnit),
                    style = MaterialTheme.typography.displayMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = descText,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        item {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Schedule,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                stringResource(Res.string.timestamp),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = Instant.fromEpochMilliseconds(event.timestamp).formatLocalized(),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Person,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(Res.string.entered_by),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            userUI(event.sender, iconSize = IconSize.Small)
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Payments,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                stringResource(Res.string.lender),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(4.dp))
                            userUI(event.content.sender, iconSize = IconSize.Small)
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(Res.string.recipients),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }

        item {
            ElevatedCard(
                modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
            ) {
                Column {
                    val recipientsList = event.content.receivers.entries.toList()
                    recipientsList.forEachIndexed { index, [userId, amount] ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                userUI(userId)
                            }
                            Text(
                                text = amount.format(monetaryUnit),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        if (index < recipientsList.size - 1) {
                            HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Preview
@Composable
fun TransactionDetailsScreenPreview() = AppTheme {
    TransactionDetailsContent(
        state = TransactionDetailsUiState.Loaded(
            content = ZeroInterestTransactionEvent(
                ZeroInterestTransactionEvent.PAYMENT_DESCRIPTION,
                UserId("alice", "example.com"),
                mapOf(
                    UserId("bob", "example.com") to 100L.toMoney(),
                    UserId("charlie", "example.com") to 50L.toMoney(),
                ),
            ),
            sender = UserId("alice", "example.com"),
            timestamp = 1779611380000L,
            includedInSummary = false,
        ),
        userUI = PreviewUserUI,
        monetaryUnit = MonetaryUnit.default,
        onBack = {},
    )
}
