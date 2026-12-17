package app.lensly.ui.camera

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.lensly.ui.components.BannerTone
import app.lensly.ui.components.EmptyState
import app.lensly.ui.components.ErrorState
import app.lensly.ui.components.InlineBanner
import app.lensly.ui.components.LenslyScreen
import app.lensly.ui.components.pressFeedback
import app.lensly.ui.components.rememberKeyHaptics
import app.lensly.ui.components.tapHaptic
import app.lensly.ui.theme.LenslyPillShape
import app.lensly.ui.theme.LenslySpacing
import app.lensly.ui.theme.labelCase
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/** How long the deleted notice stays, in milliseconds. */
private const val DELETED_NOTICE_MS = 2500L

/** Height of the fade behind the viewer's controls, so they stay readable over a bright photo. */
private val VIEWER_SCRIM_HEIGHT = 112.dp

/** Grid of the photos and videos in [store], one vault's folder. Tap one to view it full screen. */
@Composable
fun GalleryScreen(
    store: PhotoStore,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var photos by remember { mutableStateOf(store.list()) }
    var openedName by rememberSaveable { mutableStateOf<String?>(null) }
    var deletions by remember { mutableIntStateOf(0) }
    var showDeleted by remember { mutableStateOf(false) }
    var deletedNotice by remember { mutableStateOf("") }
    val openedIndex = photos.indexOfFirst { it.file.name == openedName }
    val opened = photos.getOrNull(openedIndex)
    val scope = rememberCoroutineScope()

    // Each deletion restarts the notice, so a second delete shows it for the full time.
    LaunchedEffect(deletions) {
        if (deletions > 0) {
            showDeleted = true
            delay(DELETED_NOTICE_MS)
            showDeleted = false
        }
    }

    LenslyScreen(
        title = "Gallery",
        // While the viewer is open, the grid beneath it is hidden from accessibility.
        modifier = if (opened == null) modifier else modifier.semantics { hideFromAccessibility() },
        onBack = onBack,
        scrollable = false,
    ) {
        if (showDeleted) {
            InlineBanner(
                message = deletedNotice,
                tone = BannerTone.Info,
                modifier = Modifier.padding(bottom = LenslySpacing.sm),
            )
        }
        if (photos.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                EmptyState(
                    icon = CameraIcons.Photos,
                    title = "No Photos or Videos Yet",
                    body = "Photos and videos you take appear here. They stay on this phone.",
                    actionLabel = "Back to Camera",
                    onAction = onBack,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(bottom = LenslySpacing.md),
                verticalArrangement = Arrangement.spacedBy(LenslySpacing.xxs),
                horizontalArrangement = Arrangement.spacedBy(LenslySpacing.xxs),
            ) {
                itemsIndexed(photos, key = { _, media -> media.file.name }) { index, media ->
                    MediaTile(
                        store = store,
                        media = media,
                        position = index + 1,
                        count = photos.size,
                        onClick = { openedName = media.file.name },
                    )
                }
            }
        }
    }

    if (opened != null) {
        MediaViewer(
            store = store,
            media = opened,
            position = openedIndex + 1,
            count = photos.size,
            onClose = { openedName = null },
            onDelete = {
                deletedNotice = if (opened.isVideo) "Video deleted." else "Photo deleted."
                val gone = opened.file
                openedName = null
                deletions++
                // The delete waits for the sealer, which may be sealing a video, so it runs off the main thread. The photo leaves the grid at once.
                photos = photos.filter { it.file != gone }
                scope.launch {
                    withContext(Dispatchers.IO) { store.delete(gone) }
                    photos = store.list()
                }
            },
        )
    }
}

/** One grid cell. A video shows its length in the corner. It dims while pressed and plays the key haptic. */
@Composable
private fun MediaTile(store: PhotoStore, media: SavedMedia, position: Int, count: Int, onClick: () -> Unit) {
    val file = media.file
    val isVideo = media.isVideo
    val durationMs by rememberVideoDurationMs(store, media)
    val haptics = rememberKeyHaptics()
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .pressFeedback(interaction, enabled = true)
            .clip(MaterialTheme.shapes.extraSmall)
            .tapHaptic(haptics)
            .clickable(
                role = Role.Button,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .semantics { contentDescription = mediaLabel(media, position, count, durationMs) },
    ) {
        PhotoImage(
            store = store,
            file = file,
            isVideo = isVideo,
            maxSidePx = 320,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (isVideo) {
            DurationBadge(
                durationMs = durationMs,
                modifier = Modifier.align(Alignment.BottomEnd).padding(LenslySpacing.xxs),
            )
        }
    }
}

/**
 * The spoken label of a tile or the photo viewer: its kind, its place in the gallery and its capture time, and a video's length once it is read, such as
 * "Photo 3 of 12, taken 14:05".
 */
private fun mediaLabel(media: SavedMedia, position: Int, count: Int, durationMs: Long? = null): String {
    val kind = if (media.isVideo) "Video" else "Photo"
    val length = if (media.isVideo && durationMs != null) ", ${formatDuration(durationMs)} long" else ""
    val taken = CAPTURE_CLOCK.format(Instant.ofEpochMilli(media.capturedMs).atZone(ZoneId.systemDefault()))
    return "$kind $position of $count$length, taken $taken"
}

/** A video's length, read off the main thread. It stays null for a photo and until the file has been read. */
@Composable
private fun rememberVideoDurationMs(store: PhotoStore, media: SavedMedia): State<Long?> =
    produceState<Long?>(initialValue = null, store, media.file) {
        value = if (media.isVideo) withContext(Dispatchers.IO) { store.videoSource(media.file)?.use { videoDurationMs(it) } } else null
    }

private val CAPTURE_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

/** The length of a video in a small dark tag. It appears once the length has been read from the file. */
@Composable
private fun DurationBadge(durationMs: Long?, modifier: Modifier = Modifier) {
    durationMs?.let { ms ->
        Text(
            text = formatDuration(ms),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = modifier
                .clip(LenslyPillShape)
                .background(MaterialTheme.colorScheme.background.copy(alpha = 0.6f))
                .padding(horizontal = LenslySpacing.xs, vertical = LenslySpacing.xxs),
        )
    }
}

@Composable
private fun MediaViewer(
    store: PhotoStore,
    media: SavedMedia,
    position: Int,
    count: Int,
    onClose: () -> Unit,
    onDelete: () -> Unit,
) {
    BackHandler(onBack = onClose)
    var confirmingDelete by remember { mutableStateOf(false) }
    val file = media.file
    val isVideo = media.isVideo
    // The viewer speaks its tile's label, a video's length included, so it reads the length the tile reads.
    val durationMs by rememberVideoDurationMs(store, media)
    val label = mediaLabel(media, position, count, durationMs)
    val kind = if (isVideo) "video" else "photo"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (isVideo) {
            VideoPlayer(store = store, file = file, label = label, modifier = Modifier.fillMaxSize())
        } else {
            PhotoImage(
                store = store,
                file = file,
                isVideo = false,
                maxSidePx = 1600,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
                contentDescription = label,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(VIEWER_SCRIM_HEIGHT)
                .background(
                    Brush.verticalGradient(
                        listOf(MaterialTheme.colorScheme.background.copy(alpha = 0.7f), Color.Transparent),
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = LenslySpacing.xxs, vertical = LenslySpacing.xxs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Close",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = { confirmingDelete = true }) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete $kind",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Text(
                    text = labelCase("Delete $kind?"),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            },
            text = {
                Text(
                    text = "The $kind is removed from this phone. It cannot be undone.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(onClick = onDelete) {
                    Text(
                        text = labelCase("Delete"),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) {
                    Text(
                        text = labelCase("Cancel"),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )
    }
}

/**
 * Plays a saved video with the system's media controls. The video is decrypted as the player reads it. It starts when opened and stops
 * when closed. A video the store cannot open, or the player cannot play, shows the app's own error state. The box speaks [label].
 */
@Composable
private fun VideoPlayer(store: PhotoStore, file: File, label: String, modifier: Modifier = Modifier) {
    val source = remember(store, file) { store.videoSource(file) }
    var unplayable by remember(store, file) { mutableStateOf(false) }
    Box(modifier.semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        if (unplayable || source == null) {
            ErrorState(
                icon = CameraIcons.Photos,
                title = "Video can't be played",
                body = "The file may be damaged, or this phone may not read its format.",
            )
        } else {
            AndroidView(
                factory = { context -> SealedVideoView(context, source) { unplayable = true } },
                modifier = Modifier.fillMaxSize(),
                onRelease = { view ->
                    view.release()
                    source.close()
                },
            )
        }
    }
}
