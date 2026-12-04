package io.github.yahyatamur.photodrop.ui

import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import android.Manifest
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.yahyatamur.photodrop.PhotoDropViewModel
import io.github.yahyatamur.photodrop.PhotoItem
import io.github.yahyatamur.photodrop.PhotoState
import io.github.yahyatamur.photodrop.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CaptureScreen(vm: PhotoDropViewModel) {
    val context = LocalContext.current
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<List<String>?>(null) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.onResume(); vm.startPolling() }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { vm.stopPolling() }
    // Back leaves delete mode first, then review.
    BackHandler(enabled = vm.deleting || vm.reviewId != null) {
        if (vm.deleting) vm.clearMarks() else vm.review(null)
    }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.addUris(uris)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.Ground),
    ) {
        CameraArea(
            vm = vm,
            onOpenSettings = { showSettings = true },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )

        PhotoStrip(
            photos = vm.photos,
            reviewId = vm.reviewId,
            marks = vm.deleteMarks,
            onTap = { id -> if (vm.deleting) vm.toggleMark(id) else vm.review(id) },
            onLongPress = vm::toggleMark,
            onAskDelete = { id -> confirmDelete = listOf(id) },
            onAdd = { pickFiles.launch(arrayOf("image/*")) },
            onDeleteMarked = { confirmDelete = vm.deleteMarks.toList() },
            modifier = Modifier.padding(top = 10.dp),
        )

        Row(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ActionButton(
                icon = R.drawable.ic_share, title = "Share", subtitle = "Claude app",
                primary = false, enabled = vm.hasReadyPhotos, modifier = Modifier.weight(1f),
            ) {
                val intent = vm.shareIntent(context) ?: return@ActionButton
                try {
                    context.startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    vm.shareFailed()
                    vm.showStatus("No app to share with")
                }
            }
            ActionButton(
                icon = R.drawable.ic_computer, title = "Send", subtitle = "Computers",
                primary = true, enabled = vm.hasUnsentPhotos && !vm.sending, modifier = Modifier.weight(1f),
            ) {
                if (!vm.send()) showSettings = true
            }
        }
    }

    if (showSettings) {
        SettingsDialog(store = vm.settingsStore, onDismiss = { showSettings = false })
    }

    confirmDelete?.let { ids ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(if (ids.size == 1) "Delete image?" else "Delete ${ids.size} images?") },
            confirmButton = {
                TextButton(onClick = { vm.delete(ids); confirmDelete = null }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }

    vm.keepPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = { vm.answerKeepPrompt(keep = true) },
            title = { Text(if (prompt.ids.size == 1) "Clear photo?" else "Clear photos?") },
            // Clear is the usual answer, so it's the filled button; dismissing keeps the photos.
            confirmButton = {
                Button(
                    onClick = { vm.answerKeepPrompt(keep = false) },
                    colors = ButtonDefaults.buttonColors(containerColor = Palette.Accent, contentColor = Palette.Ground),
                ) { Text("Clear", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { vm.answerKeepPrompt(keep = true) }) { Text("Keep") } },
        )
    }
}

@Composable
private fun CameraArea(vm: PhotoDropViewModel, onOpenSettings: () -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPermission = it }
    LaunchedEffect(Unit) { if (!hasPermission) requestPermission.launch(Manifest.permission.CAMERA) }

    var flashOn by rememberSaveable { mutableStateOf(false) }
    var front by rememberSaveable { mutableStateOf(false) }
    var flashing by remember { mutableStateOf(false) }
    val flipAngle by animateFloatAsState(if (front) 180f else 0f, tween(300), label = "flip")

    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
        }
    }
    LaunchedEffect(hasPermission) { if (hasPermission) controller.bindToLifecycle(lifecycleOwner) }
    LaunchedEffect(flashOn) { controller.imageCaptureFlashMode = if (flashOn) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF }
    LaunchedEffect(front) {
        val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        if (runCatching { controller.hasCamera(selector) }.getOrDefault(true)) controller.cameraSelector = selector
    }

    Box(
        modifier
            .clip(RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp))
            .background(Color(0xFF2A2F36)),
    ) {
        if (hasPermission) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        // TextureView-based, so the rounded clip applies to the preview too.
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        this.controller = controller
                    }
                },
            )
        } else {
            Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Camera access is off", color = Palette.Text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "You can still add photos from files with +.",
                    color = Palette.Muted, fontSize = 14.sp, textAlign = TextAlign.Center,
                )
                PillButton("Allow camera") { requestPermission.launch(Manifest.permission.CAMERA) }
            }
        }

        if (flashing) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.75f)))

        val reviewIndex = vm.photos.indexOfFirst { it.id == vm.reviewId }
        val reviewed = vm.photos.getOrNull(reviewIndex)
        if (reviewed != null) {
            ReviewImage(
                photo = reviewed,
                previous = vm.photos.getOrNull(reviewIndex - 1),
                next = vm.photos.getOrNull(reviewIndex + 1),
                onSelect = vm::review,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (reviewed != null || vm.deleting) {
            RoundIconButton(
                icon = R.drawable.ic_arrow_back, description = "Back", size = 44,
                modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp),
                onClick = { if (vm.deleting) vm.clearMarks() else vm.review(null) },
            )
        }

        // Settings: top right, out of the way.
        RoundIconButton(
            icon = R.drawable.ic_settings, description = "Settings", size = 44,
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp),
            onClick = onOpenSettings,
        )

        vm.status?.let { text ->
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 64.dp, start = 24.dp, end = 24.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xCC0E0F11))
                    .padding(horizontal = 18.dp, vertical = 10.dp)
                    .semantics { contentDescription = text },
            ) {
                Text(
                    text,
                    color = if (text.startsWith("Upload failed") || text.startsWith("Couldn't")) Palette.Error else Palette.Text,
                    fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
                )
            }
        }

        if (reviewed == null) Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                RoundIconButton(
                    icon = R.drawable.ic_flash,
                    description = if (flashOn) "Flash on" else "Flash off",
                    active = flashOn,
                    onClick = { flashOn = !flashOn },
                )
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                ShutterButton(enabled = hasPermission) {
                    flashing = true
                    scope.launch { delay(120); flashing = false }
                    controller.takePicture(
                        ContextCompat.getMainExecutor(context),
                        object : ImageCapture.OnImageCapturedCallback() {
                            override fun onCaptureSuccess(image: ImageProxy) {
                                val rotation = image.imageInfo.rotationDegrees
                                val crop = android.graphics.Rect(image.cropRect)
                                val buf = image.planes[0].buffer
                                val bytes = ByteArray(buf.remaining()).also { buf.get(it) }
                                image.close()
                                vm.addCameraCapture(bytes, rotation, crop)
                            }

                            override fun onError(exception: ImageCaptureException) {
                                vm.showStatus("Couldn't take the photo")
                            }
                        },
                    )
                }
            }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                RoundIconButton(
                    icon = R.drawable.ic_flip,
                    description = if (front) "Switch to back camera" else "Switch to front camera",
                    iconModifier = Modifier.rotate(flipAngle),
                    onClick = { front = !front },
                )
            }
        }
    }
}

/** How much of the previous and next photos shows at the sides. */
private val PeekWidth = 14.dp
/** Space between the photo's area and the peeking neighbours. */
private val PeekGap = 10.dp
/** Space above (below the status bar) and below the photo's area. */
private val ReviewMarginTop = 16.dp
private val ReviewMarginBottom = 20.dp

/** Decodes a photo's stripped copy, or null while it isn't ready. */
@Composable
private fun photoBitmap(photo: PhotoItem?): ImageBitmap? {
    val ready = photo != null && photo.state != PhotoState.Processing
    val bitmap by produceState<ImageBitmap?>(null, photo?.id, ready) {
        value = if (!ready) null else withContext(Dispatchers.IO) {
            runCatching {
                // Full-size photos are decoded at up to 4096 px on the long edge: enough to zoom.
                val path = photo!!.file.path
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
            }.getOrNull()
        }
    }
    return bitmap
}

/**
 * The full photo in place of the camera, inside an area with fixed margins, with the edges of
 * the previous and next photos showing at the sides (tap one to go to it). The margins are the
 * same whether or not there are neighbours. Pinch to zoom, drag to pan, double-tap to zoom in
 * or out; zooming fills the area up to its edges, whatever the photo's shape.
 */
@Composable
private fun ReviewImage(
    photo: PhotoItem, previous: PhotoItem?, next: PhotoItem?,
    onSelect: (String) -> Unit, modifier: Modifier,
) {
    val bitmap = photoBitmap(photo)
    var scale by remember(photo.id) { mutableFloatStateOf(1f) }
    var offset by remember(photo.id) { mutableStateOf(Offset.Zero) }
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    BoxWithConstraints(modifier.background(Palette.Ground)) {
        val density = LocalDensity.current
        // The area the photo may fill.
        val side = PeekWidth + PeekGap
        val areaTop = topInset + ReviewMarginTop
        val areaW = maxWidth - side * 2
        val areaH = maxHeight - areaTop - ReviewMarginBottom
        val boxW = with(density) { areaW.toPx() }
        val boxH = with(density) { areaH.toPx() }

        /** Size of an image fitted into the area, in dp. */
        fun fitted(image: ImageBitmap): Pair<Dp, Dp> {
            val fit = minOf(boxW / image.width, boxH / image.height)
            return with(density) { (image.width * fit).toDp() to (image.height * fit).toDp() }
        }

        // Neighbours: fitted like the current photo, placed so exactly PeekWidth of each shows.
        for ((neighbour, isPrevious) in listOf(previous to true, next to false)) {
            val image = photoBitmap(neighbour) ?: continue
            val (w, h) = fitted(image)
            val x = if (isPrevious) PeekWidth - w else maxWidth - PeekWidth
            Image(
                image, if (isPrevious) "Previous photo" else "Next photo",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .offset(x = x, y = areaTop + (areaH - h) / 2)
                    .size(w, h)
                    .clickable { onSelect(neighbour!!.id) },
            )
        }

        Box(
            Modifier
                .offset(x = side, y = areaTop)
                .size(areaW, areaH)
                .clipToBounds(),
            contentAlignment = Alignment.Center,
        ) {
            val image = bitmap
            if (image == null) {
                CircularProgressIndicator(Modifier.size(28.dp), color = Palette.Text, strokeWidth = 2.5.dp)
                return@Box
            }
            // Size of the image when fitted, before zooming; panning stops at the area's edges.
            val fit = minOf(boxW / image.width, boxH / image.height)
            val fitW = image.width * fit
            val fitH = image.height * fit
            fun clamp(o: Offset, s: Float) = Offset(
                o.x.coerceIn(-maxOf(0f, (fitW * s - boxW) / 2), maxOf(0f, (fitW * s - boxW) / 2)),
                o.y.coerceIn(-maxOf(0f, (fitH * s - boxH) / 2), maxOf(0f, (fitH * s - boxH) / 2)),
            )
            Image(
                image, "Photo under review",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(photo.id) {
                        detectTapGestures(onDoubleTap = { tap ->
                            if (scale > 1f) {
                                scale = 1f; offset = Offset.Zero
                            } else {
                                val c = tap - Offset(boxW / 2, boxH / 2)
                                scale = 2.5f
                                offset = clamp(c - c * 2.5f, 2.5f)
                            }
                        })
                    }
                    .pointerInput(photo.id) {
                        detectTransformGestures { centroid, pan, zoom, _ ->
                            val newScale = (scale * zoom).coerceIn(1f, 5f)
                            // Keep the point under the fingers in place while zooming.
                            val c = centroid - Offset(boxW / 2, boxH / 2)
                            offset = clamp(c - (c - offset) * (newScale / scale) + pan, newScale)
                            scale = newScale
                        }
                    }
                    .graphicsLayer {
                        scaleX = scale; scaleY = scale
                        translationX = offset.x; translationY = offset.y
                    },
            )
        }
    }
}

@Composable
private fun PhotoStrip(
    photos: List<PhotoItem>,
    reviewId: String?,
    marks: List<String>,
    onTap: (String) -> Unit,
    onLongPress: (String) -> Unit,
    onAskDelete: (String) -> Unit,
    onAdd: () -> Unit,
    onDeleteMarked: () -> Unit,
    modifier: Modifier,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(photos.size) { if (photos.isNotEmpty()) listState.animateScrollToItem(photos.size - 1) }
    val deleting = marks.isNotEmpty()

    Row(
        modifier
            .fillMaxWidth()
            .height(92.dp)
            .padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            LazyRow(
                state = listState,
                contentPadding = PaddingValues(start = 16.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(photos, key = { it.id }) { p ->
                    val marked = p.id in marks
                    Thumbnail(
                        photo = p,
                        number = photos.indexOf(p) + 1,
                        highlighted = if (reviewId != null) p.id == reviewId else p.id == photos.last().id,
                        marked = marked,
                        showRemove = reviewId != null && !deleting,
                        onTap = { onTap(p.id) },
                        onLongPress = { onLongPress(p.id) },
                        onRemove = { onAskDelete(p.id) },
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        if (deleting) {
            RoundIconButton(
                icon = R.drawable.ic_trash,
                description = if (marks.size == 1) "Delete 1 photo" else "Delete ${marks.size} photos",
                size = 56, background = Palette.Delete, onClick = onDeleteMarked,
            )
        } else {
            RoundIconButton(
                icon = R.drawable.ic_plus, description = "Add photos from files", size = 56,
                background = Palette.Raised, onClick = onAdd,
            )
        }
    }
}

/** Tight line box so a digit sits in the optical centre of a small badge. */
private val BadgeTextStyle = TextStyle(
    lineHeight = 11.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Thumbnail(
    photo: PhotoItem, number: Int, highlighted: Boolean, marked: Boolean, showRemove: Boolean,
    onTap: () -> Unit, onLongPress: () -> Unit, onRemove: () -> Unit,
) {
    val tileScale by animateFloatAsState(if (marked) 0.8f else 1f, tween(150), label = "mark")
    // 54×72 tile with room around it for the x badge (top right) and the number badge (bottom).
    Box(
        Modifier
            .size(width = 66.dp, height = 92.dp)
            .combinedClickable(
                onClickLabel = null,
                onLongClickLabel = "Mark for deletion",
                onClick = onTap,
                onLongClick = onLongPress,
            )
            .semantics {
                contentDescription = when {
                    marked -> "Photo $number, marked for deletion"
                    photo.state == PhotoState.Sent -> "Photo $number, sent to computers"
                    else -> "Photo $number"
                }
            },
    ) {
        val shape = RoundedCornerShape(10.dp)
        Box(
            Modifier
                .align(Alignment.Center)
                .size(width = 54.dp, height = 72.dp)
                .scale(tileScale)
                .clip(shape)
                .background(Palette.Raised)
                .then(if (highlighted) Modifier.border(BorderStroke(2.dp, Palette.Accent), shape) else Modifier),
        ) {
            photo.thumb?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            if (photo.state == PhotoState.Processing || photo.state == PhotoState.Uploading) {
                Box(Modifier.fillMaxSize().background(Palette.Scrim), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), color = Palette.Text, strokeWidth = 2.5.dp)
                }
            }
        }

        if (!marked) {
            val sent = photo.state == PhotoState.Sent
            val failed = photo.state == PhotoState.Failed
            Box(
                Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = (-2).dp)
                    .height(20.dp)
                    .width(if (number > 9) 28.dp else 22.dp)
                    .clip(CircleShape)
                    .background(Palette.Ground)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            failed -> Palette.Error
                            sent || highlighted -> Palette.Accent
                            else -> Palette.BadgeGray
                        }
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when { sent -> "✓"; failed -> "!"; else -> "$number" },
                    color = if (sent || highlighted || failed) Palette.Ground else Palette.Text,
                    fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    style = BadgeTextStyle,
                )
            }
        }

        val badge = Modifier.align(Alignment.TopEnd).offset(y = 2.dp)
        if (marked) {
            XBadge(fill = Palette.Delete, modifier = badge)
        } else if (showRemove) {
            XBadge(fill = Palette.CloseGray, modifier = badge, description = "Delete photo $number", onClick = onRemove)
        }
    }
}

/**
 * A circle with a dark ring and an x drawn as two strokes crossing at the exact centre.
 * The strokes are 10% of the circle's diameter thick and span 40% of it.
 */
@Composable
private fun XBadge(fill: Color, modifier: Modifier = Modifier, description: String? = null, onClick: (() -> Unit)? = null) {
    Canvas(
        modifier
            .size(24.dp)
            .then(if (onClick != null) Modifier.clip(CircleShape).clickable(onClick = onClick) else Modifier)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
    ) {
        val outer = size.minDimension / 2
        drawCircle(Palette.Ground, outer)
        val radius = outer - 2.dp.toPx()
        drawCircle(fill, radius)
        val d = radius * 2
        val half = d * 0.2f
        val stroke = d * 0.1f
        drawLine(Palette.Text, center + Offset(-half, -half), center + Offset(half, half), stroke, StrokeCap.Round)
        drawLine(Palette.Text, center + Offset(half, -half), center + Offset(-half, half), stroke, StrokeCap.Round)
    }
}

@Composable
private fun ActionButton(
    icon: Int, title: String, subtitle: String, primary: Boolean, enabled: Boolean,
    modifier: Modifier, onClick: () -> Unit,
) {
    val fg = if (primary) Palette.Ground else Palette.Text
    androidx.compose.material3.Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(16.dp),
        color = if (primary) Palette.Accent else Palette.Surface,
        border = if (primary) null else BorderStroke(1.5.dp, Palette.Line),
        modifier = modifier.height(58.dp).alpha(if (enabled) 1f else 0.4f),
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(icon), null, tint = fg, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, color = fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp)
                Text(subtitle, color = fg.copy(alpha = 0.75f), fontSize = 11.sp, fontWeight = FontWeight.Medium, lineHeight = 13.sp)
            }
        }
    }
}

@Composable
private fun ShutterButton(enabled: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = Color.Transparent,
        border = BorderStroke(4.dp, Palette.Text),
        modifier = Modifier.size(80.dp).semantics { contentDescription = "Take photo" },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(if (enabled) Palette.Text else Palette.Muted))
        }
    }
}

@Composable
private fun RoundIconButton(
    icon: Int,
    description: String,
    modifier: Modifier = Modifier,
    size: Int = 52,
    iconSize: Int = 24,
    active: Boolean = false,
    background: Color = Palette.Scrim,
    ring: Boolean = false,
    iconModifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    androidx.compose.material3.Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (active) Palette.Accent else background,
        border = if (ring) BorderStroke(2.dp, Palette.Ground) else null,
        modifier = modifier.size(size.dp).semantics { contentDescription = description },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painterResource(icon), null,
                tint = if (active) Palette.Ground else Palette.Text,
                modifier = iconModifier.size(iconSize.dp),
            )
        }
    }
}

@Composable
private fun PillButton(text: String, onClick: () -> Unit) {
    androidx.compose.material3.Surface(
        onClick = onClick, shape = RoundedCornerShape(22.dp), color = Palette.Accent,
    ) {
        Text(
            text, color = Palette.Ground, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }
}
