package com.tohsoft.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tohsoft.music.util.LyricLine
import com.tohsoft.music.util.LyricsParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val LyricsTurquoise = Color(0xFF00C996)
private val LyricsCyan = Color(0xFF38BDF8)
private val LyricsMuted = Color(0xFF8EA0BE)
private val LyricsCardBg = Color(0xCC0A1228)

/**
 * Synchronized scrolling lyrics display embedded directly inside the main playback screen.
 * - Highlights the current line in real time based on [currentPositionMs]
 * - Smoothly auto-scrolls to keep the active line centered (pauses briefly on manual scroll)
 * - Allows tapping any time-synced line to seek playback straight to that lyric
 * - Includes online refresh (LRCLIB) and an inline LRC / plain lyrics editor
 */
@Composable
fun SyncedLyricsView(
    songTitle: String,
    songArtist: String,
    lines: List<LyricLine>,
    isSynced: Boolean,
    sourceLabel: String,
    isLoading: Boolean,
    rawText: String,
    currentPositionMs: Long,
    onSeekTo: (Long) -> Unit,
    onRefreshOnline: () -> Unit,
    onSaveCustomLyrics: (String) -> Unit,
    onCloseLyrics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showEditorDialog by remember { mutableStateOf(false) }

    val activeIndex = remember(lines, isSynced, currentPositionMs) {
        if (isSynced) LyricsParser.findActiveLineIndex(lines, currentPositionMs) else -1
    }

    // Pause auto-scroll briefly when user drags the lyrics list manually
    var manualScrollActive by remember { mutableStateOf(false) }
    var lastManualScrollTimeMs by remember { mutableStateOf(0L) }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) {
            manualScrollActive = true
            lastManualScrollTimeMs = System.currentTimeMillis()
        } else if (manualScrollActive) {
            delay(3200L)
            if (!listState.isScrollInProgress && System.currentTimeMillis() - lastManualScrollTimeMs >= 3000L) {
                manualScrollActive = false
            }
        }
    }

    // Auto-scroll smoothly whenever active lyric line advances
    LaunchedEffect(activeIndex, isSynced, manualScrollActive) {
        if (isSynced && activeIndex >= 0 && !manualScrollActive && lines.isNotEmpty()) {
            val targetIndex = (activeIndex - 2).coerceAtLeast(0)
            listState.animateScrollToItem(index = targetIndex)
        }
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = LyricsCardBg,
        border = BorderStroke(1.dp, Color(0x3838BDF8)),
        modifier = modifier
            .fillMaxWidth()
            .fillMaxHeight()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color(0xFF0E1B3A),
                                Color(0xFF0A132B),
                                Color(0xFF070D1F)
                            )
                        )
                    )
            ) {
                // Compact Lyrics Header Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isSynced) Color(0x2800C996) else Color(0x1FFFFFFF),
                            border = BorderStroke(
                                1.dp,
                                if (isSynced) LyricsTurquoise else Color(0x33FFFFFF)
                            )
                        ) {
                            Text(
                                text = if (isSynced) "⚡ Синхро" else "📝 Текст",
                                color = if (isSynced) LyricsTurquoise else Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                        if (sourceLabel.isNotBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = sourceLabel,
                                color = LyricsMuted,
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0x1A38BDF8),
                            border = BorderStroke(1.dp, Color(0x4438BDF8)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = !isLoading) { onRefreshOnline() }
                        ) {
                            Text(
                                text = "🔄",
                                fontSize = 12.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0x1AFFFFFF),
                            border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showEditorDialog = true }
                        ) {
                            Text(
                                text = "✏️ LRC",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color(0x1AFFFFFF),
                            border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onCloseLyrics() }
                        ) {
                            Text(
                                text = "✕",
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color(0x22FFFFFF))

                // Body: Loading / Empty / Synchronized Scrolling List
                when {
                    isLoading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = LyricsTurquoise,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(30.dp)
                                )
                                Text(
                                    text = "Поиск синхронного текста…",
                                    color = LyricsMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }

                    lines.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text("🎤", fontSize = 32.sp)
                                Text(
                                    text = "Текст для «$songTitle» не найден",
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    textAlign = TextAlign.Center,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Положите файл .lrc рядом с треком, выполните онлайн-поиск или вставьте текст вручную.",
                                    color = LyricsMuted,
                                    fontSize = 11.sp,
                                    textAlign = TextAlign.Center,
                                    lineHeight = 16.sp
                                )
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.padding(top = 4.dp)
                                ) {
                                    Button(
                                        onClick = onRefreshOnline,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = LyricsTurquoise,
                                            contentColor = Color(0xFF041418)
                                        ),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text("🔍 Найти", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = { showEditorDialog = true },
                                        border = BorderStroke(1.dp, LyricsCyan),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text("✏️ Вставить LRC", color = Color(0xFFBAE6FD), fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 22.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            itemsIndexed(
                                items = lines,
                                key = { idx, line -> "${idx}_${line.timestampMs}" }
                            ) { index, line ->
                                val isActive = isSynced && index == activeIndex
                                val isNear = isSynced && activeIndex >= 0 && kotlin.math.abs(index - activeIndex) == 1
                                val isPast = isSynced && activeIndex >= 0 && index < activeIndex

                                val textColor by animateColorAsState(
                                    targetValue = when {
                                        isActive -> Color.White
                                        !isSynced -> Color(0xE6FFFFFF)
                                        isNear -> Color(0xBBDBEAFE)
                                        isPast -> Color(0x5A94A3B8)
                                        else -> Color(0x8894A3B8)
                                    },
                                    animationSpec = tween(220),
                                    label = "lyricColor"
                                )
                                val scale by animateFloatAsState(
                                    targetValue = if (isActive) 1.04f else 1.0f,
                                    animationSpec = tween(220),
                                    label = "lyricScale"
                                )

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .graphicsLayer {
                                            scaleX = scale
                                            scaleY = scale
                                        }
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (isActive) Color(0x2800C996) else Color.Transparent
                                        )
                                        .clickable(enabled = line.isSynced) {
                                            manualScrollActive = false
                                            onSeekTo(line.timestampMs)
                                        }
                                        .padding(
                                            horizontal = 10.dp,
                                            vertical = if (isActive) 8.dp else 4.dp
                                        )
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (line.isSynced) {
                                            Text(
                                                text = LyricsParser.formatTimestamp(line.timestampMs),
                                                color = if (isActive) LyricsTurquoise else Color(0x448EA0BE),
                                                fontSize = 10.sp,
                                                fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                                                modifier = Modifier.width(38.dp)
                                            )
                                        }
                                        Text(
                                            text = line.text,
                                            color = textColor,
                                            fontSize = if (isActive) 17.sp else 14.sp,
                                            fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.Medium,
                                            lineHeight = if (isActive) 22.sp else 20.sp,
                                            textAlign = if (line.isSynced) TextAlign.Start else TextAlign.Center,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Floating re-sync pill when user scrolls away during synced playback
            if (isSynced && activeIndex >= 0 && manualScrollActive) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xEE0F1E4A),
                    border = BorderStroke(1.dp, LyricsTurquoise),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            manualScrollActive = false
                            scope.launch {
                                listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
                            }
                        }
                ) {
                    Text(
                        text = "↓ К текущей строке",
                        color = LyricsTurquoise,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }

    if (showEditorDialog) {
        LyricsEditorDialog(
            songTitle = songTitle,
            songArtist = songArtist,
            initialText = rawText,
            onDismiss = { showEditorDialog = false },
            onSave = { updated ->
                showEditorDialog = false
                onSaveCustomLyrics(updated)
            }
        )
    }
}

@Composable
private fun LyricsEditorDialog(
    songTitle: String,
    songArtist: String,
    initialText: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var draft by remember(initialText) { mutableStateOf(initialText) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF14192B),
        title = {
            Column {
                Text(
                    text = "Редактор текста (LRC)",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
                Text(
                    text = "$songArtist — $songTitle",
                    color = LyricsMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Поддерживается формат с таймкодами [00:12.50] Строка или обычный текст.",
                    color = LyricsMuted,
                    fontSize = 11.sp
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            "[00:15.00] Первая строка...\n[00:20.50] Вторая строка...",
                            color = Color(0x668EA0BE),
                            fontSize = 12.sp
                        )
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        focusedBorderColor = LyricsTurquoise,
                        unfocusedBorderColor = Color(0x44FFFFFF),
                        cursorColor = LyricsTurquoise
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(draft) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = LyricsTurquoise,
                    contentColor = Color(0xFF041418)
                ),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Сохранить", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена", color = LyricsMuted)
            }
        }
    )
}
