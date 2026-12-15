package com.heforgor.moneynote.ledger

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

@Composable
internal fun TradePhotos(model: LedgerModel, draft: TradeDraft, memo: @Composable (@Composable () -> Unit) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var chooser by rememberSaveable { mutableStateOf(false) }
    var preview by rememberSaveable { mutableStateOf<String?>(null) }
    var cameraPath by rememberSaveable { mutableStateOf<String?>(null) }

    fun importPhotos(uris: List<Uri>, temporary: File? = null) {
        scope.launch {
            model.importingPhoto = true
            try {
                val available = MAX_PHOTOS - (model.draft?.photos?.size ?: MAX_PHOTOS)
                val photos = withContext(Dispatchers.IO) {
                    uris.take(available).map { DraftPhoto(ledgerId(), encodePhoto(context, it)) }
                }
                model.change { entry ->
                    if (entry.id == draft.id) entry.copy(photos = entry.photos + photos) else entry
                }
                if (uris.size > available) model.showError("사진은 최대 ${MAX_PHOTOS}장까지 첨부할 수 있습니다.")
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                model.showError("사진을 읽지 못했습니다. 다른 사진을 선택하세요.")
            } finally {
                temporary?.delete()
                model.importingPhoto = false
            }
        }
    }

    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_PHOTOS)) {
        if (it.isNotEmpty()) importPhotos(it)
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = cameraPath?.let(::File)
        cameraPath = null
        if (success && file != null) importPhotos(listOf(Uri.fromFile(file)), file)
        else file?.delete()
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val cutoff = System.currentTimeMillis() - 86_400_000L
            File(context.cacheDir, "ledger-camera").listFiles()?.forEach {
                if (it.absolutePath != cameraPath && it.lastModified() < cutoff) it.delete()
            }
        }
    }

    memo {
        IconButton(
            onClick = { chooser = true },
            enabled = !model.busy && !model.importingPhoto && draft.photos.size < MAX_PHOTOS,
            modifier = Modifier.semantics { contentDescription = "사진 첨부" }
        ) {
            com.heforgor.moneynote.ui.LineIcon(
                com.heforgor.moneynote.ui.Glyph.Camera, MaterialTheme.colorScheme.onSurfaceVariant, 24
            )
        }
    }
    if (model.importingPhoto) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (draft.photos.isNotEmpty()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = EntryGutter, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(draft.photos, key = { it.id }) { photo ->
                Surface(Modifier.size(56.dp).clickable { preview = photo.id }, shape = LedgerShape) {
                    PhotoImage(model, photo, Modifier.fillMaxSize(), thumbnail = true)
                }
            }
        }
    }

    if (chooser) AlertDialog(
        onDismissRequest = { chooser = false },
        title = { Text("사진 첨부") },
        text = {
            Column {
                TextButton(onClick = {
                    chooser = false
                    try {
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } catch (_: Exception) {
                        model.showError("사진 선택기를 열 수 없습니다.")
                    }
                }) { Text("갤러리에서 선택") }
                TextButton(onClick = {
                    chooser = false
                    try {
                        val dir = File(context.cacheDir, "ledger-camera").apply { mkdirs() }
                        val file = File.createTempFile("camera-", ".jpg", dir)
                        cameraPath = file.absolutePath
                        camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.ledger.photos", file))
                    } catch (_: Exception) {
                        cameraPath?.let { File(it).delete() }
                        cameraPath = null
                        model.showError("카메라를 열 수 없습니다.")
                    }
                }) { Text("카메라 촬영") }
            }
        },
        confirmButton = { TextButton(onClick = { chooser = false }) { Text("취소") } }
    )

    draft.photos.firstOrNull { it.id == preview }?.let { photo ->
        var scale by remember(photo.id) { mutableFloatStateOf(1f) }
        var translation by remember(photo.id) { mutableStateOf(Offset.Zero) }
        val transform = rememberTransformableState { zoom, pan, _ ->
            scale = (scale * zoom).coerceIn(1f, 5f)
            translation = if (scale == 1f) Offset.Zero else translation + pan
        }
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("첨부 사진") },
            text = {
                Box(Modifier.fillMaxWidth().heightIn(min = 180.dp, max = 330.dp)
                    .clip(LedgerShape).transformable(transform), contentAlignment = Alignment.Center) {
                    PhotoImage(model, photo, Modifier.fillMaxWidth().graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = translation.x
                        translationY = translation.y
                    }, thumbnail = false)
                }
            },
            confirmButton = { TextButton(onClick = { preview = null }) { Text("닫기") } },
            dismissButton = {
                TextButton(enabled = !model.busy, onClick = {
                    model.change { it.copy(photos = it.photos.filterNot { item -> item.id == photo.id }) }
                    preview = null
                }) { Text("사진 삭제") }
            }
        )
    }
}

@Composable
private fun PhotoImage(model: LedgerModel, photo: DraftPhoto, modifier: Modifier, thumbnail: Boolean) {
    val bitmap by produceState<Bitmap?>(null, photo.id, thumbnail) {
        try {
            val data = photo.jpeg ?: model.photo(photo.id)
            value = withContext(Dispatchers.IO) {
                data?.let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply {
                    inSampleSize = if (thumbnail) 8 else 1
                }) }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            model.showError("첨부 사진을 표시하지 못했습니다.")
        }
    }
    bitmap?.let {
        Image(it.asImageBitmap(), "첨부 사진", modifier,
            contentScale = if (thumbnail) ContentScale.Crop else ContentScale.Fit)
    }
}

private fun encodePhoto(context: Context, uri: Uri): ByteArray {
    val bitmap = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > 1600) decoder.setTargetSize(
                (info.size.width * 1600L / longest).toInt().coerceAtLeast(1),
                (info.size.height * 1600L / longest).toInt().coerceAtLeast(1)
            )
        }
    } else {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        require(options.outWidth > 0 && options.outHeight > 0)
        options.inJustDecodeBounds = false
        val ratio = ((maxOf(options.outWidth, options.outHeight).toLong() + 1599) / 1600).toInt()
        options.inSampleSize = if (ratio <= 1) 1 else Integer.highestOneBit(ratio - 1) * 2
        val decoded = requireNotNull(context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        })
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        } catch (_: java.io.IOException) {
            null
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
        }
        if (matrix.isIdentity) decoded else {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
                .also { if (it !== decoded) decoded.recycle() }
        }
    }
    try {
        val output = ByteArrayOutputStream()
        for (quality in listOf(87, 72, 55, 35, 20, 10)) {
            output.reset()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output))
            if (output.size() <= MAX_PHOTO_BYTES) return output.toByteArray()
        }
        error("Photo exceeds storage limit")
    } finally {
        bitmap.recycle()
    }
}
