package com.tohsoft.music.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.tohsoft.music.data.model.Song
import com.tohsoft.music.util.PlaybackQueueUtils
import kotlinx.coroutines.launch

private val QueueBgTop = Color(0xFF0E162B)
private val QueueBgBottom = Color(0xFF070B18)
private val QueueTurquoise = Color(0xFF00C996)
private val QueueMuted = Color(0xFF8EA0BE)
private val QueueDanger = Color(0xFFFCA5A5)

private data class KeyedQueueTrack(
    val stableKey: String,
    val song: Song
)

/**
 * Full-height slide-up playback queue drawer allowing users to:
 * - Jump to any track in the active queue
 * - Reorder tracks via vertical drag handle (☰) or one-tap ▲ / ▼ buttons
 * - Remove individual items or clear upcoming tracks
 * - Save the current queue directly as a persistent user playlist
 */
@Composable
fun PlaybackQueueDrawer(
    queue: List<Song>,
    queueTitle: String,
    currentSong: Song?,
    isPlaying: Boolean,
    onDismiss: () -> Unit,
    onPlayAtIndex: (Int) -> Unit,
    onMoveItem: (Int, Int) -> Unit,
    onRemoveItem: (Int) -> Unit,
    onRemoveItems: (Set<Int>) -> Unit = { indices ->
        indices.sortedDescending().forEach { onRemoveItem(it) }
    },
    onClearUpcoming: () -> Unit,
    onSaveAsPlaylist: (name: String, icon: String, colorHex: String) -> Unit
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showSaveDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isMultiSelectMode by remember { mutableStateOf(false) }
    var selectedIndices by remember { mutableStateOf(setOf<Int>()) }

    // Drag-to-reorder state tracked by stableKey so rapid swaps stay locked to the grabbed row
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableStateOf(0f) }
    val rowSwapThresholdPx = with(LocalDensity.current) { 64.dp.toPx() }

    val keyedQueue = remember(queue) {
        val seen = HashMap<Long, Int>(queue.size)
        queue.map { song ->
            val occurrence = seen[song.id] ?: 0
            seen[song.id] = occurrence + 1
            KeyedQueueTrack(stableKey = "${song.id}#$occurrence", song = song)
        }
    }
    val currentKeyedQueue by rememberUpdatedState(keyedQueue)
    val latestOnMoveItem by rememberUpdatedState(onMoveItem)
    val filteredIndexedQueue = remember(keyedQueue, searchQuery) {
        PlaybackQueueUtils.filterIndexedByQuery(
            items = keyedQueue,
            query = searchQuery,
            titleSelector = { it.song.title },
            artistSelector = { it.song.artist }
        )
    }
    LaunchedEffect(queue.size) {
        if (selectedIndices.isNotEmpty()) {
            selectedIndices = selectedIndices.filter { it in queue.indices }.toSet()
        }
    }

    val totalDurationMs = remember(queue) { queue.sumOf { it.durationMs.coerceAtLeast(0L) } }
    val summaryText = remember(queue.size, totalDurationMs) {
        PlaybackQueueUtils.formatQueueSummary(queue.size, totalDurationMs)
    }
    val currentTrackIndex = remember(queue, currentSong?.id) {
        if (currentSong == null) -1 else queue.indexOfFirst { it.id == currentSong.id }
    }

    // Auto-scroll to the active track when the drawer first opens
    LaunchedEffect(Unit) {
        if (currentTrackIndex > 1) {
            listState.scrollToItem((currentTrackIndex - 1).coerceAtLeast(0))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8040711))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) { onDismiss() }
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            color = QueueBgTop,
            border = BorderStroke(1.dp, Color(0x3838BDF8)),
            shadowElevation = 18.dp,
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .align(Alignment.BottomCenter)
                .clickable(
                    indication = null,
                    interactionSource = remember { MutableInteractionSource() }
                ) { /* consume clicks inside drawer */ }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(QueueBgTop, QueueBgBottom)))
                    .navigationBarsPadding()
            ) {
                // Drag indicator handle
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(42.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(Color(0x44FFFFFF))
                    )
                }

                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Очередь воспроизведения",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${queueTitle.ifBlank { "Все треки" }} • $summaryText",
                            color = QueueTurquoise,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(Modifier.width(10.dp))

                    Surface(
                        shape = CircleShape,
                        color = Color(0x1FFFFFFF),
                        border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .clickable { onDismiss() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("✕", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                // Action Bar: Save as Playlist, Jump to Current, Clear Upcoming
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (queue.isNotEmpty()) Color(0x2800C996) else Color(0x12FFFFFF),
                        border = BorderStroke(
                            1.dp,
                            if (queue.isNotEmpty()) QueueTurquoise else Color(0x22FFFFFF)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = queue.isNotEmpty()) { showSaveDialog = true }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("💾", fontSize = 13.sp)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Сохранить в плейлист",
                                color = if (queue.isNotEmpty()) QueueTurquoise else QueueMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (currentTrackIndex >= 0) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0x1A38BDF8),
                            border = BorderStroke(1.dp, Color(0x5538BDF8)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    scope.launch {
                                        listState.animateScrollToItem(currentTrackIndex)
                                    }
                                }
                        ) {
                            Text(
                                text = "▶ К треку",
                                color = Color(0xFFBAE6FD),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
                            )
                        }
                    }

                    val canClear = queue.size > 1 || (queue.size == 1 && currentSong == null)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isMultiSelectMode) Color(0x3338BDF8) else Color(0x16FFFFFF),
                        border = BorderStroke(
                            1.dp,
                            if (isMultiSelectMode) Color(0xFF38BDF8) else Color(0x28FFFFFF)
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = queue.isNotEmpty()) {
                                isMultiSelectMode = !isMultiSelectMode
                                selectedIndices = emptySet()
                            }
                    ) {
                        Text(
                            text = if (isMultiSelectMode) "Готово" else "☑ Выбрать",
                            color = if (isMultiSelectMode) Color(0xFFBAE6FD) else Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 9.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (canClear) Color(0x22EF4444) else Color(0x10FFFFFF),
                        border = BorderStroke(
                            1.dp,
                            if (canClear) Color(0x66EF4444) else Color(0x22FFFFFF)
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(enabled = canClear) { onClearUpcoming() }
                    ) {
                        Text(
                            text = "Очистить",
                            color = if (canClear) QueueDanger else QueueMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 9.dp)
                        )
                    }
                }

                // Поиск по очереди воспроизведения
                if (queue.size > 2) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Поиск по очереди (название или артист)...", color = QueueMuted, fontSize = 12.sp) },
                        singleLine = true,
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                Text(
                                    text = "✕",
                                    color = QueueMuted,
                                    fontSize = 13.sp,
                                    modifier = Modifier
                                        .clickable { searchQuery = "" }
                                        .padding(6.dp)
                                )
                            }
                        } else null,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White,
                            focusedBorderColor = QueueTurquoise,
                            unfocusedBorderColor = Color(0x33FFFFFF),
                            cursorColor = QueueTurquoise
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                // Панель группового удаления при включённом режиме выбора
                if (isMultiSelectMode) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Выбрано: ${selectedIndices.size}",
                            color = Color(0xFFBAE6FD),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                val visibleIdx = filteredIndexedQueue.map { it.index }.toSet()
                                selectedIndices = if (selectedIndices.containsAll(visibleIdx)) {
                                    emptySet()
                                } else {
                                    visibleIdx
                                }
                            }
                        ) {
                            Text("Выбрать все", color = QueueTurquoise, fontSize = 11.sp)
                        }
                        Button(
                            enabled = selectedIndices.isNotEmpty(),
                            onClick = {
                                val toRemove = selectedIndices
                                selectedIndices = emptySet()
                                isMultiSelectMode = false
                                onRemoveItems(toRemove)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFFEF4444),
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text("Удалить (${selectedIndices.size})", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else if (queue.size > 1 && searchQuery.isBlank()) {
                    Text(
                        text = "Потяните за ☰ или используйте ▲ / ▼ для смены порядка треков",
                        color = QueueMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                    )
                }

                HorizontalDivider(
                    color = Color(0x22FFFFFF),
                    modifier = Modifier.padding(top = 6.dp)
                )

                // Queue Items List
                if (filteredIndexedQueue.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text("🎶", fontSize = 36.sp)
                            Text(
                                text = "Очередь воспроизведения пуста",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = "Выберите любой трек, папку или плейлист, чтобы наполнить очередь.",
                                color = QueueMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        itemsIndexed(
                            items = filteredIndexedQueue,
                            key = { _, indexed -> indexed.value.stableKey }
                        ) { _, indexed ->
                            val index = indexed.index
                            val item = indexed.value
                            val song = item.song
                            val isCurrent = currentSong?.id == song.id
                            val isSelectedForBulk = index in selectedIndices
                            val isDragging = draggingKey == item.stableKey

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = when {
                                    isSelectedForBulk -> Color(0x33EF4444)
                                    isDragging -> Color(0xFF193055)
                                    isCurrent -> Color(0x2800C996)
                                    else -> Color(0x14FFFFFF)
                                },
                                border = BorderStroke(
                                    width = if (isSelectedForBulk || isDragging || isCurrent) 1.dp else 0.75.dp,
                                    color = when {
                                        isSelectedForBulk -> Color(0xFFEF4444)
                                        isDragging -> Color(0xFF38BDF8)
                                        isCurrent -> QueueTurquoise
                                        else -> Color(0x22FFFFFF)
                                    }
                                ),
                                shadowElevation = if (isDragging) 12.dp else 0.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .zIndex(if (isDragging) 10f else 0f)
                                    .graphicsLayer {
                                        translationY = if (isDragging) dragOffsetY else 0f
                                        scaleX = if (isDragging) 1.02f else 1f
                                        scaleY = if (isDragging) 1.02f else 1f
                                    }
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        if (isMultiSelectMode) {
                                            selectedIndices = if (index in selectedIndices) {
                                                selectedIndices - index
                                            } else {
                                                selectedIndices + index
                                            }
                                        } else {
                                            onPlayAtIndex(index)
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Tactile drag handle
                                    Box(
                                        modifier = Modifier
                                            .size(width = 30.dp, height = 42.dp)
                                            .pointerInput(item.stableKey) {
                                                detectVerticalDragGestures(
                                                    onDragStart = {
                                                        draggingKey = item.stableKey
                                                        dragOffsetY = 0f
                                                    },
                                                    onDragEnd = {
                                                        draggingKey = null
                                                        dragOffsetY = 0f
                                                    },
                                                    onDragCancel = {
                                                        draggingKey = null
                                                        dragOffsetY = 0f
                                                    },
                                                    onVerticalDrag = { change, dragAmount ->
                                                        change.consume()
                                                        dragOffsetY += dragAmount
                                                        val list = currentKeyedQueue
                                                        val curIdx = list.indexOfFirst { it.stableKey == item.stableKey }
                                                        if (curIdx != -1) {
                                                            if (dragOffsetY > rowSwapThresholdPx && curIdx < list.lastIndex) {
                                                                latestOnMoveItem(curIdx, curIdx + 1)
                                                                dragOffsetY -= rowSwapThresholdPx
                                                            } else if (dragOffsetY < -rowSwapThresholdPx && curIdx > 0) {
                                                                latestOnMoveItem(curIdx, curIdx - 1)
                                                                dragOffsetY += rowSwapThresholdPx
                                                            }
                                                        }
                                                    }
                                                )
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "☰",
                                            color = if (isDragging) Color(0xFF38BDF8) else QueueMuted,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    // Cover art preview
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color(0xFF132A4A)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        val imageSource = song.coverUrl ?: song.albumArtUri
                                        if (imageSource != null) {
                                            AsyncImage(
                                                model = imageSource,
                                                contentDescription = song.title,
                                                modifier = Modifier.fillMaxSize(),
                                                contentScale = ContentScale.Crop
                                            )
                                        } else {
                                            Text("♫", color = QueueTurquoise, fontSize = 17.sp)
                                        }
                                        if (isCurrent) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(Color(0x77040711)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = if (isPlaying) "▶" else "⏸",
                                                    color = QueueTurquoise,
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    Spacer(Modifier.width(10.dp))

                                    // Track info
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = song.title,
                                            color = if (isCurrent) QueueTurquoise else Color.White,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "${index + 1}. ${song.artist}",
                                            color = QueueMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Spacer(Modifier.width(6.dp))

                                    // Accessible Move Up / Down + Remove controls
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        val canMoveUp = index > 0
                                        val canMoveDown = index < keyedQueue.lastIndex

                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color(0x16FFFFFF),
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(enabled = canMoveUp) {
                                                    onMoveItem(index, index - 1)
                                                }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = "▲",
                                                    color = if (canMoveUp) Color.White else Color(0x33FFFFFF),
                                                    fontSize = 10.sp
                                                )
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color(0x16FFFFFF),
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable(enabled = canMoveDown) {
                                                    onMoveItem(index, index + 1)
                                                }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = "▼",
                                                    color = if (canMoveDown) Color.White else Color(0x33FFFFFF),
                                                    fontSize = 10.sp
                                                )
                                            }
                                        }

                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = Color(0x22EF4444),
                                            modifier = Modifier
                                                .size(28.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .clickable { onRemoveItem(index) }
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = "✕",
                                                    color = QueueDanger,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSaveDialog) {
        SaveQueueAsPlaylistDialog(
            suggestedName = PlaybackQueueUtils.suggestPlaylistName(queueTitle),
            trackCount = queue.size,
            onDismiss = { showSaveDialog = false },
            onConfirm = { name, icon, colorHex ->
                showSaveDialog = false
                onSaveAsPlaylist(name, icon, colorHex)
            }
        )
    }
}

@Composable
private fun SaveQueueAsPlaylistDialog(
    suggestedName: String,
    trackCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (name: String, icon: String, colorHex: String) -> Unit
) {
    var playlistName by remember(suggestedName) { mutableStateOf(suggestedName) }
    var selectedIcon by remember { mutableStateOf("🎶") }
    var selectedColor by remember { mutableStateOf("#00C996") }

    val icons = listOf("🎶", "🔥", "🚗", "🌙", "⚡", "💜")
    val colors = listOf(
        "#00C996" to Color(0xFF00C996),
        "#38BDF8" to Color(0xFF38BDF8),
        "#A855F7" to Color(0xFFA855F7),
        "#F59E0B" to Color(0xFFF59E0B),
        "#EF4444" to Color(0xFFEF4444)
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF14192B),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("💾", fontSize = 20.sp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Сохранить очередь",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Текущий порядок ($trackCount треков) будет сохранён как новый плейлист.",
                    color = QueueMuted,
                    fontSize = 12.sp
                )

                OutlinedTextField(
                    value = playlistName,
                    onValueChange = { playlistName = it },
                    label = { Text("Название плейлиста", color = QueueMuted) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = QueueTurquoise,
                        unfocusedBorderColor = Color(0x44FFFFFF),
                        cursorColor = QueueTurquoise
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    icons.forEach { icon ->
                        val isSelected = selectedIcon == icon
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isSelected) Color(0x3300C996) else Color(0x14FFFFFF),
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) QueueTurquoise else Color(0x22FFFFFF)
                            ),
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { selectedIcon = icon }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(icon, fontSize = 18.sp)
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    colors.forEach { (hex, color) ->
                        val isSelected = selectedColor == hex
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(CircleShape)
                                .background(color)
                                .border(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) Color.White else Color(0x44FFFFFF),
                                    shape = CircleShape
                                )
                                .clickable { selectedColor = hex }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(playlistName, selectedIcon, selectedColor) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = QueueTurquoise,
                    contentColor = Color(0xFF041418)
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Сохранить", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = QueueMuted)
            }
        }
    )
}
