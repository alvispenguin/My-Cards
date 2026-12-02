package com.alvispang.mycardsapp.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.util.LayoutDirection
import android.util.Rational
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.core.ViewPort
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import coil.compose.AsyncImage
import coil.imageLoader
import com.alvispang.mycardsapp.data.CardAnalysis
import com.alvispang.mycardsapp.data.CardMatch
import com.alvispang.mycardsapp.data.CardPhoto
import com.alvispang.mycardsapp.data.CardVisionRepository
import com.alvispang.mycardsapp.data.CardImportResult
import com.alvispang.mycardsapp.data.CardMigrationResult
import com.alvispang.mycardsapp.data.displayedCardMatches
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs

private val Ink = Color(0xFF111112)
private val Paper = Color(0xFFF2F1EE)
private val Muted = Color(0xFF929295)
private val Line = Color(0xFF38383B)
private val Accent = Color(0xFFFF4545)

private enum class AppTab(val label: String) {
    ADD("Add"),
    CHECK("Check"),
    CARDS("MY CARDS")
}

private enum class AppScreen {
    HOME,
    CAMERA,
    PREVIEW,
    CORNERS,
    MATCHES
}

private data class Capture(
    val uri: Uri,
    val dimensions: ImageDimensions,
    val fromGallery: Boolean,
    val initialCorners: List<CardCorner>? = null
)

private data class CameraSession(
    val previewView: PreviewView,
    val imageCapture: ImageCapture
)

@Composable
fun MyCardsApp(repository: CardVisionRepository) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(AppTab.ADD) }
    var screen by rememberSaveable { mutableStateOf(AppScreen.HOME) }
    var capture by remember { mutableStateOf<Capture?>(null) }
    var analysis by remember { mutableStateOf<CardAnalysis?>(null) }
    var photos by remember { mutableStateOf<List<CardPhoto>>(emptyList()) }
    var selectedPhoto by remember { mutableStateOf<CardPhoto?>(null) }
    var ready by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var collectionColumns by rememberSaveable { mutableStateOf(2) }
    var collectionRevision by remember { mutableIntStateOf(0) }
    var cameraGuideBounds by remember { mutableStateOf<CameraGuideBounds?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var pendingImportFolder by remember { mutableStateOf<Uri?>(null) }
    var confirmInPlaceImport by remember { mutableStateOf(false) }
    var deleteFallback by remember { mutableStateOf<CardPhoto?>(null) }
    val cornerPoints = remember { mutableStateListOf<CardCorner>() }
    var storageError by remember { mutableStateOf<String?>(null) }
    var cameraPermissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    fun reportError(title: String, error: Throwable) {
        errorMessage = "$title\n\n${error.message ?: error.javaClass.simpleName}"
    }

    fun saveAnalysis(token: String) {
        scope.launch {
            busy = true
            try {
                val saved = repository.savePending(token)
                photos = listOf(saved) + photos
                analysis = null
                capture = null
                screen = AppScreen.HOME
            } catch (error: Exception) {
                reportError("Could not save photo", error)
            } finally {
                busy = false
            }
        }
    }

    fun importCollection(uri: Uri, allowInPlaceEdit: Boolean) {
        scope.launch {
            busy = true
            try {
                if (allowInPlaceEdit) {
                    context.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                }
                val migration = repository.migratePrivateCards()
                val result = repository.importCards(uri, allowInPlaceEdit)
                context.imageLoader.memoryCache?.clear()
                collectionRevision++
                photos = repository.listCards()
                errorMessage = importSummary(migration, result)
            } catch (error: Exception) {
                reportError("Could not import collection", error)
            } finally {
                busy = false
            }
        }
    }

    fun leaveFlow() {
        when (screen) {
            AppScreen.MATCHES -> {
                analysis?.let { item ->
                    scope.launch {
                        try {
                            repository.discardPending(item.token)
                        } catch (error: Exception) {
                            reportError("Could not discard comparison", error)
                        }
                    }
                }
                analysis = null
                capture = null
                screen = AppScreen.HOME
            }
            AppScreen.CORNERS -> screen = AppScreen.PREVIEW
            AppScreen.PREVIEW -> {
                capture = null
                screen = AppScreen.CAMERA
            }
            AppScreen.CAMERA -> {
                capture = null
                screen = AppScreen.HOME
            }
            AppScreen.HOME -> Unit
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        cameraPermissionGranted = granted
        if (granted) screen = AppScreen.CAMERA
        else errorMessage = "Camera permission is needed to take a card photo."
    }

    val storagePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val token = analysis?.token
        if (granted && token != null) saveAnalysis(token)
        else if (!granted) errorMessage = "Storage permission is required to save cards to Pictures/My-Cards."
    }

    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                try {
                    val dimensions = withContext(Dispatchers.IO) { readImageDimensions(context, uri) }
                    capture = Capture(uri, dimensions, true)
                    cornerPoints.clear()
                    screen = AppScreen.PREVIEW
                } catch (error: Exception) {
                    reportError("Could not open gallery photo", error)
                }
            }
        }
    }

    val importStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val uri = pendingImportFolder
        pendingImportFolder = null
        if (granted && uri != null) {
            importCollection(uri, repository.isDefaultCardFolder(uri))
        } else if (!granted) {
            errorMessage = "Storage permission is required to save cards to Pictures/My-Cards."
        }
    }

    fun startImport(uri: Uri, allowInPlaceEdit: Boolean) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingImportFolder = uri
            importStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            importCollection(uri, allowInPlaceEdit)
        }
    }

    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            if (repository.isDefaultCardFolder(uri)) {
                pendingImportFolder = uri
                confirmInPlaceImport = true
            } else {
                startImport(uri, false)
            }
        }
    }

    LaunchedEffect(repository) {
        try {
            repository.initialize()
            photos = repository.listCards()
            ready = true
        } catch (error: Exception) {
            storageError = error.message ?: error.javaClass.simpleName
        }
    }

    BackHandler(enabled = selectedPhoto != null || screen != AppScreen.HOME) {
        if (selectedPhoto != null) selectedPhoto = null else if (!busy) leaveFlow()
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Ink,
            surface = Color(0xFF1A1A1C),
            primary = Paper,
            onPrimary = Ink,
            onBackground = Paper,
            onSurface = Paper
        )
    ) {
        Surface(color = Ink, modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
            ) {
                when (screen) {
                    AppScreen.HOME -> {
                        AppHeader(tab)
                        if (tab == AppTab.CARDS) {
                            key(collectionRevision) {
                                CollectionScreen(
                                    modifier = Modifier.weight(1f),
                                    photos = photos,
                                    ready = ready,
                                    storageError = storageError,
                                    busy = busy,
                                    menuOpen = menuOpen,
                                    deleting = deleting,
                                    columns = collectionColumns,
                                    onColumnsChange = { collectionColumns = it },
                                    onMenu = { menuOpen = !menuOpen },
                                    onImport = {
                                        menuOpen = false
                                        folderLauncher.launch(null)
                                    },
                                    onDeleteMode = {
                                        deleting = !deleting
                                        menuOpen = false
                                    },
                                    onPhoto = { selectedPhoto = it },
                                    onDelete = { photo ->
                                        errorMessage = "Delete this photo from your collection?"
                                        deleteFallback = photo
                                    }
                                )
                            }
                        } else {
                            LandingScreen(
                                modifier = Modifier.weight(1f),
                                tab = tab,
                                onStart = {
                                    if (cameraPermissionGranted) screen = AppScreen.CAMERA
                                    else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                }
                            )
                        }
                        BottomNavigation(tab) {
                            tab = it
                            menuOpen = false
                            deleting = false
                        }
                    }
                    AppScreen.CAMERA -> CameraFlowScreen(
                        tab = tab,
                        cameraPermissionGranted = cameraPermissionGranted,
                        onGuideBounds = { cameraGuideBounds = it },
                        onRequestPermission = {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onGallery = { galleryLauncher.launch("image/*") },
                        onPhoto = { photo ->
                            capture = Capture(
                                photo.uri,
                                photo.dimensions,
                                false,
                                photo.corners
                            )
                            cornerPoints.clear()
                            screen = AppScreen.PREVIEW
                        },
                        onBack = ::leaveFlow,
                        onError = { reportError("Camera error", it) }
                    )
                    AppScreen.PREVIEW -> {
                        val currentCapture = capture
                        if (currentCapture != null) {
                            PreviewScreen(
                                capture = currentCapture,
                                busy = busy,
                                onBack = ::leaveFlow,
                                onChooseAnother = { galleryLauncher.launch("image/*") },
                                onContinue = {
                                    cornerPoints.clear()
                                    currentCapture.initialCorners?.let(cornerPoints::addAll)
                                    screen = AppScreen.CORNERS
                                }
                            )
                        }
                    }
                    AppScreen.CORNERS -> {
                        val currentCapture = capture
                        if (currentCapture != null) {
                            CornerScreen(
                                capture = currentCapture,
                                points = cornerPoints,
                                targetFrameWidthPx = cameraGuideBounds?.let { it.right - it.left } ?: 0f,
                                busy = busy,
                                onPointsChange = { next ->
                                    cornerPoints.clear()
                                    cornerPoints.addAll(next)
                                },
                                onBack = ::leaveFlow,
                                onAnalyze = {
                                    when (val validation = validateFrame(cornerPoints, currentCapture.dimensions)) {
                                        FrameValidation.VALID -> {
                                            if (!ready) {
                                                errorMessage = "Storage is not ready.\n\n${storageError ?: "Please wait and try again."}"
                                            } else {
                                                scope.launch {
                                                    busy = true
                                                    try {
                                                        val result = repository.analyze(
                                                            currentCapture.uri,
                                                            cornerPoints.flatMap { listOf(it.x.toDouble(), it.y.toDouble()) }
                                                        )
                                                        analysis = result
                                                        screen = AppScreen.MATCHES
                                                    } catch (error: Exception) {
                                                        reportError("Could not compare card", error)
                                                    } finally {
                                                        busy = false
                                                    }
                                                }
                                            }
                                        }
                                        FrameValidation.TOO_TALL ->
                                            errorMessage = "The frame is too tall for its width.\n\nAdjust the corners to a 1:1.55 ratio within 5%."
                                        FrameValidation.TOO_SHORT ->
                                            errorMessage = "The frame is too short for its width.\n\nAdjust the corners to a 1:1.55 ratio within 5%."
                                        FrameValidation.TOO_TILTED ->
                                            errorMessage = "The card is tilted too much.\n\nAdjust the corners so each edge is within 10° of horizontal or vertical."
                                        FrameValidation.INVALID ->
                                            errorMessage = "The frame must have four distinct corners in order and cannot cross itself."
                                    }
                                }
                            )
                        }
                    }
                    AppScreen.MATCHES -> {
                        val currentAnalysis = analysis
                        if (currentAnalysis != null) {
                            ResultsScreen(
                                tab = tab,
                                analysis = currentAnalysis,
                                busy = busy,
                                onBack = ::leaveFlow,
                                onSave = {
                                    if (Build.VERSION.SDK_INT <= 28 &&
                                        ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                                        ) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                    } else {
                                        saveAnalysis(currentAnalysis.token)
                                    }
                                },
                                onPhoto = { match ->
                                    selectedPhoto = CardPhoto(match.id, match.uri)
                                }
                            )
                        }
                    }
                }
            }
            if (busy) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.3f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = Paper)
                }
            }
            selectedPhoto?.let { photo ->
                PhotoViewer(photo.uri, onClose = { selectedPhoto = null })
            }
        }
    }

    if (confirmInPlaceImport) {
        AlertDialog(
            onDismissRequest = {
                confirmInPlaceImport = false
                pendingImportFolder = null
            },
            title = { Text("Edit photos in My-Cards?") },
            text = {
                Text("JPEG photos in Pictures/My-Cards that need resizing will be overwritten at 512 × 768. Photos with a different aspect ratio will be stretched, and their original metadata will be removed. Keep a backup if needed.")
            },
            confirmButton = {
                TextButton(onClick = {
                    val uri = pendingImportFolder
                    confirmInPlaceImport = false
                    pendingImportFolder = null
                    if (uri != null) startImport(uri, true)
                }) { Text("Allow editing") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmInPlaceImport = false
                    pendingImportFolder = null
                }) { Text("Cancel") }
            },
            containerColor = Color(0xFF252527),
            titleContentColor = Paper,
            textContentColor = Muted
        )
    }

    if (deleteFallback != null && errorMessage == "Delete this photo from your collection?") {
        AlertDialog(
            onDismissRequest = {
                errorMessage = null
                deleteFallback = null
            },
            title = { Text("Delete Photo") },
            text = { Text("Are you sure you want to delete this photo?") },
            confirmButton = {
                TextButton(onClick = {
                    val photo = deleteFallback
                    errorMessage = null
                    deleteFallback = null
                    if (photo != null) {
                        scope.launch {
                            busy = true
                            try {
                                repository.deleteCard(photo.id)
                                photos = photos.filterNot { it.id == photo.id }
                            } catch (error: Exception) {
                                deleteFallback = photo
                                errorMessage = "delete-failed:${error.message ?: error.javaClass.simpleName}"
                            } finally {
                                busy = false
                            }
                        }
                    }
                }) {
                    Text("DELETE", color = Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    errorMessage = null
                    deleteFallback = null
                }) { Text("CANCEL") }
            },
            containerColor = Color(0xFF252527),
            titleContentColor = Paper,
            textContentColor = Muted
        )
    } else if (errorMessage != null) {
        val failedDelete = errorMessage?.startsWith("delete-failed:") == true
        AlertDialog(
            onDismissRequest = {
                errorMessage = null
                if (!failedDelete) deleteFallback = null
            },
            title = { Text(if (failedDelete) "Could not delete shared photo" else "My Cards") },
            text = {
                Text(
                    if (failedDelete) {
                        "${errorMessage?.removePrefix("delete-failed:")}\n\nIf the photo was already removed or access was lost, you can remove its record without deleting the file."
                    } else errorMessage.orEmpty()
                )
            },
            confirmButton = {
                if (failedDelete && deleteFallback != null) {
                    TextButton(onClick = {
                        val photo = deleteFallback
                        errorMessage = null
                        deleteFallback = null
                        if (photo != null) {
                            scope.launch {
                                busy = true
                                try {
                                    repository.removeCardReference(photo.id)
                                    photos = photos.filterNot { it.id == photo.id }
                                } catch (error: Exception) {
                                    reportError("Could not remove record", error)
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }) { Text("REMOVE RECORD ONLY", color = Accent) }
                } else {
                    TextButton(onClick = {
                        errorMessage = null
                        deleteFallback = null
                    }) { Text("OK") }
                }
            },
            dismissButton = if (failedDelete) {
                {
                    TextButton(onClick = {
                        errorMessage = null
                        deleteFallback = null
                    }) { Text("CANCEL") }
                }
            } else null,
            containerColor = Color(0xFF252527),
            titleContentColor = Paper,
            textContentColor = Muted
        )
    }
}

@Composable
private fun AppHeader(tab: AppTab) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 25.dp, end = 25.dp, top = 20.dp, bottom = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column {
            Text("YOUR COLLECTION", color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
            Text(
                when (tab) {
                    AppTab.ADD -> "Add a card"
                    AppTab.CHECK -> "Check a card"
                    AppTab.CARDS -> "My cards"
                },
                color = Paper,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.8).sp,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
        Box(
            Modifier
                .size(40.dp)
                .border(1.dp, Line, RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text("M.", color = Paper, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}

@Composable
private fun LandingScreen(
    modifier: Modifier = Modifier,
    tab: AppTab,
    onStart: () -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 25.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .size(112.dp)
                .clip(CircleShape)
                .background(Paper)
                .clickable(onClick = onStart),
            contentAlignment = Alignment.Center
        ) {
            Text("+", fontSize = 62.sp, color = Ink, fontWeight = FontWeight.ExtraLight)
        }
        Text(
            if (tab == AppTab.ADD) "Add to your collection" else "Check your collection",
            color = Paper,
            fontSize = 19.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 25.dp)
        )
        Text(
            if (tab == AppTab.ADD) "Capture a photocard to keep it close." else "Capture a photocard to check if you have it.",
            color = Muted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp)
        )
        Spacer(Modifier.weight(1f))
        Text(
            "TAP THE PLUS TO GET STARTED",
            color = Color(0xFF6F6F72),
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 1.7.sp,
            modifier = Modifier.padding(bottom = 26.dp)
        )
    }
}

@Composable
private fun BottomNavigation(tab: AppTab, onTab: (AppTab) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .height(56.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF1A1A1C)),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppTab.entries.forEach { item ->
            val selected = item == tab
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (selected) Color(0xFF303033) else Color.Transparent)
                    .clickable { onTab(item) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    item.label,
                    color = if (selected) Paper else Muted,
                    fontSize = if (item == AppTab.CARDS) 10.sp else 12.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    letterSpacing = if (item == AppTab.CARDS) 0.5.sp else 0.sp
                )
            }
        }
    }
}

@Composable
private fun CollectionScreen(
    modifier: Modifier = Modifier,
    photos: List<CardPhoto>,
    ready: Boolean,
    storageError: String?,
    busy: Boolean,
    menuOpen: Boolean,
    deleting: Boolean,
    columns: Int,
    onColumnsChange: (Int) -> Unit,
    onMenu: () -> Unit,
    onImport: () -> Unit,
    onDeleteMode: () -> Unit,
    onPhoto: (CardPhoto) -> Unit,
    onDelete: (CardPhoto) -> Unit
) {
    val currentColumns by androidx.compose.runtime.rememberUpdatedState(columns)
    val updateColumns by androidx.compose.runtime.rememberUpdatedState(onColumnsChange)
    Column(modifier.fillMaxSize().padding(horizontal = 25.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${photos.size} ${if (photos.size == 1) "CARD" else "CARDS"}",
                color = Muted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.5.sp
            )
            Text(
                if (deleting) "SELECT A PHOTO TO DELETE" else if (photos.isNotEmpty()) "PINCH TO CHANGE GRID" else "",
                color = Muted,
                fontSize = 9.sp,
                letterSpacing = 1.sp
            )
        }
        if (storageError != null) {
            Text("Storage unavailable: $storageError", color = Accent, fontSize = 12.sp)
        }
        if (!ready && storageError == null) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Paper)
            }
        } else if (photos.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("▧", color = Muted, fontSize = 42.sp)
                    Text("Your collection starts here", color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Add your first card to see it here.", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier
                    .weight(1f)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            var zoomState = CollectionGridZoom(currentColumns)
                            var multiTouch = false
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount >= 2) {
                                    multiTouch = true
                                    val next = zoomState.apply(event.calculateZoom())
                                    if (next.columns != zoomState.columns) {
                                        updateColumns(next.columns)
                                    }
                                    zoomState = next
                                } else {
                                    zoomState = CollectionGridZoom(zoomState.columns)
                                }
                                if (multiTouch) {
                                    event.changes.forEach { it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 12.dp)
            ) {
                items(photos, key = { it.id }) { photo ->
                    Box {
                        AsyncImage(
                            model = Uri.parse(photo.uri),
                            contentDescription = "View photo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(0.67f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xFF242426))
                                .clickable { if (!deleting) onPhoto(photo) else onDelete(photo) }
                        )
                        if (deleting) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                                    .size(30.dp)
                                    .clip(CircleShape)
                                    .background(Accent)
                                    .clickable(enabled = !busy) { onDelete(photo) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text("−", color = Color.White, fontSize = 24.sp, lineHeight = 24.sp)
                            }
                        }
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (menuOpen && !deleting) {
                SmallAction("IMPORT", enabled = ready && !busy, onClick = onImport)
            }
            if (menuOpen || deleting) {
                SmallAction(if (deleting) "DONE" else "DELETE", onClick = onDeleteMode)
            }
            Box(
                Modifier
                    .padding(start = 8.dp)
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF27272A))
                    .clickable(onClick = onMenu),
                contentAlignment = Alignment.Center
            ) {
                Text("☰", color = Paper, fontSize = 18.sp)
            }
        }
    }
}

@Composable
private fun SmallAction(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Text(label, color = Paper, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
private fun CameraFlowScreen(
    tab: AppTab,
    cameraPermissionGranted: Boolean,
    onGuideBounds: (CameraGuideBounds) -> Unit,
    onRequestPermission: () -> Unit,
    onGallery: () -> Unit,
    onPhoto: (MappedCameraPhoto) -> Unit,
    onBack: () -> Unit,
    onError: (Throwable) -> Unit
) {
    var cameraSession by remember { mutableStateOf<CameraSession?>(null) }
    var previewOrigin by remember { mutableStateOf(Offset.Zero) }
    var guideRootBounds by remember { mutableStateOf<RectF?>(null) }
    Column(Modifier.fillMaxSize()) {
        FlowHeader(if (tab == AppTab.ADD) "ADD A CARD" else "CHECK A CARD", "01 / 03")
        Box(Modifier.fillMaxWidth().weight(1f).background(Color.Black), contentAlignment = Alignment.Center) {
            if (cameraPermissionGranted) {
                LiveCamera(
                    modifier = Modifier.fillMaxSize(),
                    onCameraSession = { cameraSession = it },
                    onPreviewOrigin = { previewOrigin = it },
                    onError = onError
                )
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val guideWidth = minOf(maxWidth * 0.75f, maxHeight / 1.55f)
                    Box(
                        Modifier
                            .width(guideWidth)
                            .aspectRatio(1f / 1.55f)
                            .border(1.5.dp, Accent, RoundedCornerShape(3.dp))
                            .onGloballyPositioned { coordinates ->
                                val position = coordinates.positionInRoot()
                                guideRootBounds = RectF(
                                    position.x,
                                    position.y,
                                    position.x + coordinates.size.width,
                                    position.y + coordinates.size.height
                                )
                                val bounds = guideRootBounds ?: return@onGloballyPositioned
                                onGuideBounds(
                                    CameraGuideBounds(
                                        bounds.left - previewOrigin.x,
                                        bounds.top - previewOrigin.y,
                                        bounds.right - previewOrigin.x,
                                        bounds.bottom - previewOrigin.y
                                    )
                                )
                            }
                    )
                }
            } else {
                Column(
                    Modifier.padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("Camera access needed", color = Paper, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Allow camera access to photograph your cards.", color = Muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                    Button(onClick = onRequestPermission, modifier = Modifier.padding(top = 18.dp)) {
                        Text("ALLOW CAMERA")
                    }
                }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(Ink)
                .padding(horizontal = 25.dp, vertical = 15.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("POSITION YOUR CARD INSIDE THE FRAME", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
            Row(
                Modifier.fillMaxWidth().height(104.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                TextButton(onClick = onGallery, modifier = Modifier.weight(1f)) {
                    Text("▧  Gallery", color = Paper, fontSize = 13.sp)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    CaptureShutter(
                        cameraSession,
                        guideRootBounds?.let { bounds ->
                            CameraGuideBounds(
                                bounds.left - previewOrigin.x,
                                bounds.top - previewOrigin.y,
                                bounds.right - previewOrigin.x,
                                bounds.bottom - previewOrigin.y
                            )
                        },
                        onPhoto = onPhoto,
                        onError = onError
                    )
                }
                Spacer(Modifier.weight(1f))
            }
            TextButton(onClick = onBack) { Text("Back", color = Muted) }
        }
    }
}

@Composable
@androidx.annotation.OptIn(markerClass = [androidx.camera.view.TransformExperimental::class])
private fun CaptureShutter(
    cameraSession: CameraSession?,
    guide: CameraGuideBounds?,
    onPhoto: (MappedCameraPhoto) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var takingPhoto by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(72.dp)
            .border(3.dp, Paper, CircleShape)
            .padding(7.dp)
            .clip(CircleShape)
            .background(if (takingPhoto) Muted else Paper)
            .clickable(enabled = !takingPhoto) {
                val session = cameraSession ?: run {
                    onError(IllegalStateException("The camera is not ready yet."))
                    return@clickable
                }
                val cameraGuide = guide ?: run {
                    onError(IllegalStateException("The camera frame is not ready yet."))
                    return@clickable
                }
                takingPhoto = true
                val output = File(context.cacheDir, "capture-${System.nanoTime()}.jpg")
                session.imageCapture.takePicture(
                    ContextCompat.getMainExecutor(context),
                    object : ImageCapture.OnImageCapturedCallback() {
                        override fun onCaptureSuccess(image: androidx.camera.core.ImageProxy) {
                            val geometry = try {
                                mapCameraGuideToPhoto(image, session.previewView, cameraGuide)
                            } catch (error: Exception) {
                                image.close()
                                takingPhoto = false
                                onError(error)
                                return
                            }
                            scope.launch(Dispatchers.IO) {
                                try {
                                    val photo = saveMappedCameraPhoto(
                                        image,
                                        geometry,
                                        output
                                    )
                                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        takingPhoto = false
                                        onPhoto(photo)
                                    }
                                } catch (error: Exception) {
                                    withContext(kotlinx.coroutines.Dispatchers.Main) {
                                        takingPhoto = false
                                        onError(error)
                                    }
                                } finally {
                                    image.close()
                                }
                            }
                        }

                        override fun onError(exception: ImageCaptureException) {
                            takingPhoto = false
                            onError(exception)
                        }
                    }
                )
            }
    )
}

@Composable
private fun LiveCamera(
    modifier: Modifier = Modifier,
    onCameraSession: (CameraSession?) -> Unit,
    onPreviewOrigin: (Offset) -> Unit,
    onError: (Throwable) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    AndroidView(
        modifier = modifier.onGloballyPositioned { coordinates ->
            val position = coordinates.positionInRoot()
            onPreviewOrigin(position)
        },
        factory = { viewContext ->
            val previewView = PreviewView(viewContext).apply {
                scaleType = PreviewView.ScaleType.FILL_CENTER
            }
            val providerFuture = ProcessCameraProvider.getInstance(viewContext)
            providerFuture.addListener({
                try {
                    val provider = providerFuture.get()
                    cameraProvider = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    val imageCapture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                        .setTargetRotation(previewView.display?.rotation ?: android.view.Surface.ROTATION_0)
                        .build()
                    var isBound = false
                    var bindingFailed = false
                    val layoutListener = object : android.view.View.OnLayoutChangeListener {
                        override fun onLayoutChange(
                            view: android.view.View,
                            left: Int,
                            top: Int,
                            right: Int,
                            bottom: Int,
                            oldLeft: Int,
                            oldTop: Int,
                            oldRight: Int,
                            oldBottom: Int
                        ) {
                            if (isBound || bindingFailed || view.width <= 0 || view.height <= 0) {
                                return
                            }
                            try {
                                val rotation = previewView.display?.rotation
                                    ?: android.view.Surface.ROTATION_0
                                imageCapture.targetRotation = rotation
                                val viewPort = ViewPort.Builder(
                                    Rational(previewView.width, previewView.height),
                                    rotation
                                )
                                    .setScaleType(ViewPort.FILL_CENTER)
                                    .setLayoutDirection(
                                        if (previewView.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) {
                                            LayoutDirection.RTL
                                        } else {
                                            LayoutDirection.LTR
                                        }
                                    )
                                    .build()
                                val group = UseCaseGroup.Builder()
                                    .setViewPort(viewPort)
                                    .addUseCase(preview)
                                    .addUseCase(imageCapture)
                                    .build()
                                val camera = provider.bindToLifecycle(
                                    lifecycleOwner,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    group
                                )
                                imageCapture.flashMode = if (camera.cameraInfo.hasFlashUnit()) {
                                    ImageCapture.FLASH_MODE_ON
                                } else {
                                    ImageCapture.FLASH_MODE_OFF
                                }
                                isBound = true
                                previewView.removeOnLayoutChangeListener(this)
                                onCameraSession(CameraSession(previewView, imageCapture))
                            } catch (error: Exception) {
                                bindingFailed = true
                                onError(error)
                            }
                        }
                    }
                    previewView.addOnLayoutChangeListener(layoutListener)
                    if (previewView.width > 0 && previewView.height > 0) {
                        layoutListener.onLayoutChange(
                            previewView,
                            previewView.left,
                            previewView.top,
                            previewView.right,
                            previewView.bottom,
                            previewView.left,
                            previewView.top,
                            previewView.right,
                            previewView.bottom
                        )
                    }
                } catch (error: Exception) {
                    onError(error)
                }
            }, ContextCompat.getMainExecutor(viewContext))
            previewView
        }
    )
    DisposableEffect(lifecycleOwner) {
        onDispose {
            cameraProvider?.unbindAll()
            onCameraSession(null)
        }
    }
}

@Composable
private fun FlowHeader(title: String, step: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, color = Paper, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
        Text(step, color = Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
private fun PreviewScreen(
    capture: Capture,
    busy: Boolean,
    onBack: () -> Unit,
    onChooseAnother: () -> Unit,
    onContinue: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        FlowHeader("PREVIEW", "02 / 03")
        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            AsyncImage(
                model = capture.uri,
                contentDescription = "Selected card photo",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Happy with this photo?", color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
            if (capture.fromGallery) {
                TextButton(onClick = onChooseAnother, enabled = !busy) {
                    Text("Choose another photo", color = Muted, fontSize = 12.sp)
                }
            }
            ActionRow(onBack = onBack, onContinue = onContinue, continueLabel = "OK", busy = busy)
        }
    }
}

@Composable
private fun CornerScreen(
    capture: Capture,
    points: List<CardCorner>,
    targetFrameWidthPx: Float,
    busy: Boolean,
    onPointsChange: (List<CardCorner>) -> Unit,
    onBack: () -> Unit,
    onAnalyze: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        FlowHeader("ADJUST CORNERS", "03 / 03")
        CornerEditor(
            capture,
            points,
            targetFrameWidthPx,
            onPointsChange,
            Modifier.fillMaxWidth().weight(1f)
        )
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("Please match the dots to the photocard's corners.", color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
            ActionRow(onBack = onBack, onContinue = onAnalyze, continueLabel = "COMPARE", busy = busy)
        }
    }
}

@Composable
private fun CornerEditor(
    capture: Capture,
    points: List<CardCorner>,
    targetFrameWidthPx: Float,
    onPointsChange: (List<CardCorner>) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val aspect = capture.dimensions.width / capture.dimensions.height
        val imageWidth = minOf(maxWidth, maxHeight * aspect)
        val imageHeight = imageWidth / aspect
        val density = LocalDensity.current
        val imageWidthPx = with(density) { imageWidth.toPx() }
        val imageHeightPx = with(density) { imageHeight.toPx() }
        LaunchedEffect(imageWidthPx, imageHeightPx, targetFrameWidthPx) {
            if (points.isEmpty() && imageWidthPx > 0f && imageHeightPx > 0f && targetFrameWidthPx > 0f) {
                onPointsChange(
                    defaultFrame(
                        ImageDimensions(imageWidthPx, imageHeightPx),
                        targetFrameWidthPx
                    )
                )
            }
        }
        val latestPoints by androidx.compose.runtime.rememberUpdatedState(points)
        val latestChange by androidx.compose.runtime.rememberUpdatedState(onPointsChange)
        Box(Modifier.width(imageWidth).height(imageHeight)) {
            AsyncImage(
                model = capture.uri,
                contentDescription = "Card with adjustable corners",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize()
            )
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(capture.uri, imageWidthPx, imageHeightPx) {
                        var activeCorner = -1
                        detectDragGestures(
                            onDragStart = { position ->
                                activeCorner = findCornerAtTouch(
                                    latestPoints,
                                    ImageDimensions(size.width.toFloat(), size.height.toFloat()),
                                    position.x,
                                    position.y,
                                    with(density) { 40.dp.toPx() }
                                )
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                if (activeCorner >= 0) {
                                    val updated = latestPoints.toMutableList()
                                    updated[activeCorner] = CardCorner(
                                        (change.position.x / size.width).coerceIn(0f, 1f),
                                        (change.position.y / size.height).coerceIn(0f, 1f)
                                    )
                                    latestChange(updated)
                                }
                            },
                            onDragEnd = { activeCorner = -1 },
                            onDragCancel = { activeCorner = -1 }
                        )
                    }
            ) {
                if (points.size == 4) {
                    val path = Path().apply {
                        moveTo(points[0].x * size.width, points[0].y * size.height)
                        points.drop(1).forEach { lineTo(it.x * size.width, it.y * size.height) }
                        close()
                    }
                    drawPath(path, Accent.copy(alpha = 0.12f))
                    drawPath(path, Accent, style = Stroke(width = 2.dp.toPx()))
                    points.forEach { corner ->
                        drawCircle(
                            Color.White.copy(alpha = 0.25f),
                            radius = 23.dp.toPx(),
                            center = Offset(corner.x * size.width, corner.y * size.height)
                        )
                        drawCircle(
                            Accent,
                            radius = 8.dp.toPx(),
                            center = Offset(corner.x * size.width, corner.y * size.height)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultsScreen(
    tab: AppTab,
    analysis: CardAnalysis,
    busy: Boolean,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onPhoto: (CardMatch) -> Unit
) {
    val displayedMatches = displayedCardMatches(analysis.matches)
    Column(Modifier.fillMaxSize()) {
        FlowHeader(
            if (tab == AppTab.ADD) "CARD COMPARISON" else "CHECK RESULTS",
            "MOST SIMILAR"
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Column(
                Modifier.width(120.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                AsyncImage(
                    model = Uri.parse(analysis.previewUri),
                    contentDescription = "Corrected card preview",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(0.67f).clip(RoundedCornerShape(12.dp))
                )
                Text("NEW CARD", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (displayedMatches.isNotEmpty()) {
            Text(
                "These card faces look most similar",
                color = Paper,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 10.dp)
            )
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 24.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(displayedMatches.size) { index ->
                    val match = displayedMatches[index]
                    MatchCard(match, onClick = { onPhoto(match) })
                }
            }
        } else {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("✓", color = Muted, fontSize = 38.sp)
                Text("No cards in your collection", color = Paper, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Add cards to your collection to compare them with this image.",
                    color = Muted,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                if (tab == AppTab.ADD) {
                    if (analysis.matches.isEmpty()) "Add this corrected card to your collection?"
                    else "You can still add this card to your collection."
                } else "This check did not add a card to your collection.",
                color = Muted,
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
            ActionRow(
                onBack = onBack,
                onContinue = if (tab == AppTab.ADD) onSave else onBack,
                continueLabel = when {
                    tab != AppTab.ADD -> "DONE"
                    analysis.matches.isEmpty() -> "ADD CARD"
                    else -> "ADD ANYWAY"
                },
                busy = busy
            )
        }
    }
}

@Composable
private fun MatchCard(match: CardMatch, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1C1C1E))
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AsyncImage(
            model = Uri.parse(match.uri),
            contentDescription = "Matching collection card",
            contentScale = ContentScale.Crop,
            modifier = Modifier.width(54.dp).aspectRatio(0.67f).clip(RoundedCornerShape(7.dp))
        )
        Column(Modifier.padding(start = 12.dp)) {
            Text("${match.inliers} INLIERS", color = Paper, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
            Text("${match.matches} feature matches", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

@Composable
private fun ActionRow(
    onBack: () -> Unit,
    onContinue: () -> Unit,
    continueLabel: String,
    busy: Boolean
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedButton(
            onClick = onBack,
            enabled = !busy,
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Paper)
        ) {
            Text("CANCEL")
        }
        Button(
            onClick = onContinue,
            enabled = !busy,
            modifier = Modifier.weight(1f),
            colors = ButtonDefaults.buttonColors(containerColor = Paper, contentColor = Ink)
        ) {
            Text(continueLabel, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PhotoViewer(uri: String, onClose: () -> Unit) {
    val context = LocalContext.current
    var scale by remember(uri) { mutableFloatStateOf(1f) }
    var offset by remember(uri) { mutableStateOf(Offset.Zero) }
    var dimensions by remember(uri) { mutableStateOf<ImageDimensions?>(null) }
    var loadError by remember(uri) { mutableStateOf<String?>(null) }
    LaunchedEffect(uri) {
        try {
            dimensions = withContext(Dispatchers.IO) { readImageDimensions(context, Uri.parse(uri)) }
        } catch (error: Exception) {
            loadError = error.message ?: "The photo could not be loaded."
        }
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.9f))
            .clickable(onClick = onClose)
            .pointerInput(uri, dimensions) {
                detectTransformGestures { centroid, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 5f)
                    val factor = nextScale / scale
                    val focusX = centroid.x - size.width / 2f
                    val focusY = centroid.y - size.height / 2f
                    val nextOffset = Offset(
                        focusX + pan.x - (focusX - offset.x) * factor,
                        focusY + pan.y - (focusY - offset.y) * factor
                    )
                    val aspect = dimensions?.let { it.width / it.height } ?: (2f / 3f)
                    val imageWidth = minOf(size.width * 0.9f, size.height * 0.8f * aspect)
                    val imageHeight = imageWidth / aspect
                    offset = clampPhotoOffset(
                        nextOffset,
                        imageWidth,
                        imageHeight,
                        size.width.toFloat(),
                        size.height.toFloat(),
                        nextScale
                    )
                    scale = nextScale
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val imageDimensions = dimensions
        if (imageDimensions != null) {
            val aspect = imageDimensions.width / imageDimensions.height
            val imageWidth = minOf(maxWidth * 0.9f, maxHeight * 0.8f * aspect)
            val imageHeight = imageWidth / aspect
            AsyncImage(
                model = Uri.parse(uri),
                contentDescription = "Zoomable card photo",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .width(imageWidth)
                    .height(imageHeight)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = offset.x
                        translationY = offset.y
                    }
            )
        } else if (loadError == null) {
            CircularProgressIndicator(color = Paper)
        } else {
            Text("Could not load photo: $loadError", color = Paper, modifier = Modifier.padding(24.dp))
        }
    }
}

private fun clampPhotoOffset(
    offset: Offset,
    imageWidth: Float,
    imageHeight: Float,
    viewportWidth: Float,
    viewportHeight: Float,
    scale: Float
): Offset {
    val horizontal = abs(imageWidth * scale - viewportWidth) / 2f + viewportWidth * 0.1f
    val vertical = abs(imageHeight * scale - viewportHeight) / 2f
    return Offset(
        offset.x.coerceIn(-horizontal, horizontal),
        offset.y.coerceIn(-vertical, vertical)
    )
}

private fun importSummary(migration: CardMigrationResult, result: CardImportResult): String {
    val errors = migration.errors + result.errors
    return buildString {
        append("Collection import\n\nMoved ${migration.migrated} existing cards. ")
        append("Imported ${result.imported}; ${result.skipped} already indexed.")
        if (errors.isNotEmpty()) append("\n\nProblems:\n${errors.joinToString("\n")}")
    }
}

private fun readImageDimensions(context: Context, uri: Uri): ImageDimensions {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri).use { stream ->
        requireNotNull(stream) { "Could not open the selected photo." }
        BitmapFactory.decodeStream(stream, null, options)
    }
    require(options.outWidth > 0 && options.outHeight > 0) { "The selected photo has invalid dimensions." }
    val rotation = context.contentResolver.openInputStream(uri).use { stream ->
        requireNotNull(stream) { "Could not read the selected photo orientation." }
        ExifInterface(stream).rotationDegrees
    }
    return if (rotation == 90 || rotation == 270) {
        ImageDimensions(options.outHeight.toFloat(), options.outWidth.toFloat())
    } else {
        ImageDimensions(options.outWidth.toFloat(), options.outHeight.toFloat())
    }
}
