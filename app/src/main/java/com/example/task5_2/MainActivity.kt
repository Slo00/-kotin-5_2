package com.example.task5_2

import android.Manifest
import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.task5_2.ui.theme.Task5_2Theme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class PhotoItem(val file: File, val takenAt: Long)

class GalleryViewModel(app: Application) : AndroidViewModel(app) {

    private val _photos = MutableStateFlow<List<PhotoItem>>(emptyList())
    val photos = _photos.asStateFlow()

    init {
        viewModelScope.launch {
            _photos.value = withContext(Dispatchers.IO) { scanFolder() }
        }
    }

    private fun picturesDir(): File {
        val ctx: Context = getApplication()
        val dir = ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: File(ctx.filesDir, "Pictures")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun scanFolder(): List<PhotoItem> {
        val files = picturesDir().listFiles { f ->
            f.isFile && f.name.startsWith("IMG_") && f.name.endsWith(".jpg")
        } ?: return emptyList()
        return files.map { PhotoItem(it, it.lastModified()) }
            .sortedByDescending { it.takenAt }
    }

    fun newPhotoFile(): File {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        return File(picturesDir(), "IMG_$ts.jpg")
    }

    fun onPhotoCaptured(file: File) {
        if (!file.exists() || file.length() == 0L) return
        val item = PhotoItem(file, file.lastModified())
        _photos.value = listOf(item) + _photos.value.filterNot { it.file == file }
    }

    fun exportToGallery(file: File, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { copyToMediaStore(file) }
            onResult(ok)
        }
    }

    private fun copyToMediaStore(source: File): Boolean {
        if (!source.exists()) return false
        val resolver = getApplication<Application>().contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, source.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Task5_2")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            resolver.openOutputStream(uri).use { out ->
                source.inputStream().use { it.copyTo(out ?: return false) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            true
        } catch (t: Throwable) {
            resolver.delete(uri, null, null); false
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { Task5_2Theme { GalleryApp() } }
    }
}

@Composable
fun GalleryApp(viewModel: GalleryViewModel = viewModel()) {
    val context = LocalContext.current
    val photos by viewModel.photos.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var pendingPhotoFile by remember { mutableStateOf<File?>(null) }

    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = pendingPhotoFile
        if (success && file != null) viewModel.onPhotoCaptured(file)
        else file?.takeIf { it.exists() && it.length() == 0L }?.delete()
        pendingPhotoFile = null
    }

    fun launchCamera() {
        val file = viewModel.newPhotoFile()
        pendingPhotoFile = file
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        takePicture.launch(uri)
    }

    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchCamera()
        else scope.launch { snackbarHostState.showSnackbar("Нужно разрешение на камеру") }
    }

    fun requestAndLaunch() {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
        else cameraPermission.launch(Manifest.permission.CAMERA)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (photos.isNotEmpty()) {
                FloatingActionButton(onClick = { requestAndLaunch() }) {
                    Icon(Icons.Default.Add, contentDescription = "Сделать фото")
                }
            }
        }
    ) { padding ->
        if (photos.isEmpty()) EmptyState(Modifier.fillMaxSize().padding(padding)) { requestAndLaunch() }
        else PhotoGrid(photos, padding) { item ->
            viewModel.exportToGallery(item.file) { ok ->
                scope.launch {
                    snackbarHostState.showSnackbar(
                        if (ok) "Фото добавлено в галерею" else "Не удалось экспортировать фото"
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState(modifier: Modifier = Modifier, onTakePhoto: () -> Unit) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("У вас пока нет фото", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text("Сделайте первое!", style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            Button(onClick = onTakePhoto) { Text("Сделать первое фото") }
        }
    }
}

@Composable
private fun PhotoGrid(photos: List<PhotoItem>, contentPadding: PaddingValues, onExport: (PhotoItem) -> Unit) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 8.dp, end = 8.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 8.dp
        ),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(photos, key = { it.file.absolutePath }) { item ->
            PhotoCell(item) { onExport(item) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhotoCell(item: PhotoItem, onExport: () -> Unit) {
    val context = LocalContext.current
    var menuOpen by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .combinedClickable(onClick = {}, onLongClick = { menuOpen = true })
    ) {
        AsyncImage(
            model = ImageRequest.Builder(context).data(item.file).crossfade(true).build(),
            contentDescription = item.file.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text("Экспортировать в галерею") },
                onClick = { menuOpen = false; onExport() }
            )
        }
    }
}
