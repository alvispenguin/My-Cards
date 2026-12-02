package com.alvispang.mycardsapp.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.SIFT
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.CLAHE
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sqrt

data class CardPhoto(val id: Long, val uri: String)

data class CardMatch(
    val id: Long,
    val uri: String,
    val inliers: Int,
    val matches: Int,
    val inlierRatio: Double,
    val bowScore: Float
)

data class CardAnalysis(
    val token: String,
    val previewUri: String,
    val matches: List<CardMatch>
)

data class CardImportResult(val imported: Int, val skipped: Int, val errors: List<String>)
data class CardMigrationResult(val migrated: Int, val errors: List<String>)

internal const val DISPLAYED_MATCH_COUNT = 5

internal fun sortCardMatches(matches: List<CardMatch>): List<CardMatch> =
    matches.sortedWith(
        compareByDescending<CardMatch> { it.inliers }
            .thenByDescending { it.inlierRatio }
            .thenByDescending { it.id }
    )

internal fun displayedCardMatches(matches: List<CardMatch>): List<CardMatch> =
    sortCardMatches(matches).take(DISPLAYED_MATCH_COUNT)

private const val MODEL_VERSION = 1
private const val CANONICAL_WIDTH = 512
private const val CANONICAL_HEIGHT = 768
private const val VOCABULARY_SIZE = 256
private const val DESCRIPTOR_SIZE = 128
private const val MAX_FEATURES = 1200
private const val LOWE_RATIO = 0.75
private const val RANSAC_REPROJECTION_THRESHOLD = 5.0
private const val DATABASE_NAME = "cards.db"
private const val CARD_DIRECTORY = "My-Cards"

internal fun needsImportResize(width: Int, height: Int, rotation: Int, flipped: Boolean): Boolean =
    width != CANONICAL_WIDTH || height != CANONICAL_HEIGHT || rotation != 0 || flipped

internal fun isDefaultCardFolder(authority: String?, documentId: String): Boolean =
    authority == "com.android.externalstorage.documents" && documentId == "primary:Pictures/$CARD_DIRECTORY"

private data class VisualModel(
    val vocabulary: FloatArray,
    val idf: FloatArray,
    val hash: String
)

private data class CardFeatures(
    val count: Int,
    val keypoints: ByteArray,
    val descriptors: ByteArray,
    val histogram: FloatArray
)

private data class PendingCard(val file: File, val features: CardFeatures)

class CardVisionRepository(context: Context) {
    private val appContext = context.applicationContext
    private val pendingCards = ConcurrentHashMap<String, PendingCard>()

    @Volatile
    private var model: VisualModel? = null

    suspend fun initialize(): Int = withContext(Dispatchers.IO) {
        ensureOpenCV()
        val loadedModel = loadModel()
        openDatabase(loadedModel).use { database ->
            database.rawQuery(
                "SELECT COUNT(*) FROM photocard_features WHERE model_version = ?",
                arrayOf(MODEL_VERSION.toString())
            ).use { cursor ->
                check(cursor.moveToFirst()) { "Could not read the card collection." }
                cursor.getInt(0)
            }
        }
    }

    suspend fun listCards(): List<CardPhoto> = withContext(Dispatchers.IO) {
        openDatabase(loadModel()).use { database ->
            database.rawQuery("SELECT id, filename FROM photos ORDER BY id DESC", null).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(CardPhoto(cursor.getLong(0), photoUri(cursor.getString(1)).toString()))
                    }
                }
            }
        }
    }

    suspend fun analyze(uri: Uri, normalizedCorners: List<Double>): CardAnalysis =
        withContext(Dispatchers.IO) {
            ensureOpenCV()
            require(normalizedCorners.size == 8) { "Select all four card corners before comparing." }
            val loadedModel = loadModel()
            val (features, previewBytes) = analyzeImage(uri, normalizedCorners, loadedModel)
            val token = UUID.randomUUID().toString()
            val pendingFile = File(appContext.cacheDir, "photocard-$token.jpg")
            pendingFile.writeBytes(previewBytes)
            check(pendingFile.isFile && pendingFile.length() > 0) { "Could not write the corrected preview photo." }
            try {
                val matches = openDatabase(loadedModel).use { database ->
                    validateSharedPhotos(database)
                    findMatches(database, features)
                }
                pendingCards[token] = PendingCard(pendingFile, features)
                CardAnalysis(token, Uri.fromFile(pendingFile).toString(), matches)
            } catch (error: Throwable) {
                pendingFile.delete()
                throw error
            }
        }

    suspend fun savePending(token: String): CardPhoto = withContext(Dispatchers.IO) {
        val pending = pendingCards[token]
            ?: throw IllegalStateException("The pending card has expired. Please compare it again.")
        val destination = createDefaultPhoto(pending.file)
        try {
            val loadedModel = loadModel()
            val id = openDatabase(loadedModel).use { database ->
                database.beginTransaction()
                try {
                    val photoValues = ContentValues().apply {
                        put("filename", destination.toString())
                        put("content_hash", hashPhoto(destination))
                    }
                    val photoId = database.insertOrThrow("photos", null, photoValues)
                    database.insertOrThrow("photocard_features", null, featureValues(photoId, pending.features))
                    database.setTransactionSuccessful()
                    photoId
                } finally {
                    database.endTransaction()
                }
            }
            pending.file.delete()
            pendingCards.remove(token)
            CardPhoto(id, destination.toString())
        } catch (error: Throwable) {
            try {
                check(appContext.contentResolver.delete(destination, null, null) == 1) {
                    "Could not remove the incomplete shared photo."
                }
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
    }

    suspend fun discardPending(token: String) = withContext(Dispatchers.IO) {
        pendingCards.remove(token)?.file?.let { file ->
            check(!file.exists() || file.delete()) { "Could not remove the temporary corrected photo." }
        }
    }

    suspend fun deleteCard(photoId: Long) = withContext(Dispatchers.IO) {
        openDatabase(loadModel()).use { database ->
            val filename = database.rawQuery(
                "SELECT filename FROM photos WHERE id = ?",
                arrayOf(photoId.toString())
            ).use { cursor ->
                check(cursor.moveToFirst()) { "The card was not found." }
                cursor.getString(0)
            }
            val uri = photoUri(filename)
            if (uri.scheme == "content") {
                if (DocumentsContract.isDocumentUri(appContext, uri)) {
                    check(DocumentsContract.deleteDocument(appContext.contentResolver, uri)) {
                        "Could not delete the shared photo."
                    }
                } else {
                    check(appContext.contentResolver.delete(uri, null, null) == 1) {
                        "Could not delete the shared photo."
                    }
                }
            } else {
                val file = File(requireNotNull(uri.path))
                if (file.exists()) check(file.delete()) { "Could not delete the private photo." }
            }
            database.beginTransaction()
            try {
                database.delete("imported_sources", "photo_id = ?", arrayOf(photoId.toString()))
                database.delete("photocard_features", "photo_id = ?", arrayOf(photoId.toString()))
                database.delete("photos", "id = ?", arrayOf(photoId.toString()))
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        }
    }

    suspend fun removeCardReference(photoId: Long) = withContext(Dispatchers.IO) {
        openDatabase(loadModel()).use { database ->
            database.beginTransaction()
            try {
                database.delete("imported_sources", "photo_id = ?", arrayOf(photoId.toString()))
                database.delete("photocard_features", "photo_id = ?", arrayOf(photoId.toString()))
                check(database.delete("photos", "id = ?", arrayOf(photoId.toString())) == 1) {
                    "The card was not found."
                }
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        }
    }

    fun isDefaultCardFolder(directoryUri: Uri): Boolean =
        DocumentsContract.isTreeUri(directoryUri) &&
            isDefaultCardFolder(directoryUri.authority, DocumentsContract.getTreeDocumentId(directoryUri))

    suspend fun migratePrivateCards(): CardMigrationResult = withContext(Dispatchers.IO) {
        var migrated = 0
        val errors = mutableListOf<String>()
        openDatabase(loadModel()).use { database ->
            val legacy = mutableListOf<Pair<Long, String>>()
            database.rawQuery("SELECT id, filename FROM photos", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val filename = cursor.getString(1)
                    if (!filename.startsWith("content:")) legacy.add(cursor.getLong(0) to filename)
                }
            }
            for ((id, filename) in legacy) {
                try {
                    val oldFile = File(requireNotNull(photoUri(filename).path))
                    check(oldFile.isFile) { "Private photo is missing." }
                    val destination = createDefaultPhoto(oldFile)
                    try {
                        check(
                            database.update(
                                "photos",
                                ContentValues().apply {
                                    put("filename", destination.toString())
                                    put("content_hash", hashPhoto(destination))
                                },
                                "id = ? AND filename = ?",
                                arrayOf(id.toString(), filename)
                            ) == 1
                        ) { "Card changed while moving the photo." }
                    } catch (error: Exception) {
                        try {
                            check(appContext.contentResolver.delete(destination, null, null) == 1) {
                                "Could not remove the incomplete shared photo."
                            }
                        } catch (cleanupError: Exception) {
                            error.addSuppressed(cleanupError)
                        }
                        throw error
                    }
                    migrated++
                    if (!oldFile.delete()) {
                        errors.add("$filename: shared photo saved, but the old private copy could not be removed.")
                    }
                } catch (error: Exception) {
                    errors.add("$filename: ${error.message}")
                }
            }
        }
        CardMigrationResult(migrated, errors)
    }

    suspend fun importCards(directoryUri: Uri, allowInPlaceEdit: Boolean = false): CardImportResult =
        withContext(Dispatchers.IO) {
        ensureOpenCV()
        val inPlace = isDefaultCardFolder(directoryUri)
        require(!inPlace || allowInPlaceEdit) {
            "Permission is required before editing photos in Pictures/My-Cards."
        }
        val resolver = appContext.contentResolver
        val tree = directoryUri
        val treeDocumentId = DocumentsContract.getTreeDocumentId(tree)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocumentId)
        val files = mutableListOf<Uri>()
        resolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            ),
            null,
            null,
            null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == "image/jpeg") {
                    files.add(DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0)))
                }
            }
        } ?: throw IllegalStateException("Could not read the selected folder.")

        val loadedModel = loadModel()
        var imported = 0
        var skipped = 0
        val errors = mutableListOf<String>()
        openDatabase(loadedModel).use { database ->
            for (fileUri in files) {
                try {
                    val contentHash = hashPhoto(fileUri)
                    if (!inPlace) {
                        if (importExternalPhoto(database, fileUri, contentHash, loadedModel)) imported++
                        else skipped++
                        continue
                    }
                    var existing = database.rawQuery(
                        "SELECT id, content_hash FROM photos WHERE filename = ?",
                        arrayOf(fileUri.toString())
                    ).use { cursor ->
                        if (cursor.moveToFirst()) cursor.getLong(0) to cursor.getString(1) else null
                    }
                    if (existing == null) {
                        val name = documentName(fileUri)
                        database.rawQuery(
                            "SELECT id, filename, content_hash FROM photos WHERE filename LIKE 'content://media/%'",
                            null
                        ).use { cursor ->
                            while (cursor.moveToNext()) {
                                if (documentName(Uri.parse(cursor.getString(1))) == name) {
                                    existing = cursor.getLong(0) to cursor.getString(2)
                                    break
                                }
                            }
                        }
                    }
                    val needsResize = photoNeedsImportResize(fileUri)
                    if (existing != null && existing.second == contentHash && !needsResize) {
                        check(hashPhoto(fileUri) == contentHash) { "Photo changed while indexing; try again." }
                        check(database.update(
                            "photos",
                            ContentValues().apply { put("filename", fileUri.toString()) },
                            "id = ?",
                            arrayOf(existing.first.toString())
                        ) == 1) { "Card changed while indexing; try again." }
                        skipped++
                        continue
                    }

                    val resized = if (needsResize) createResizedImport(fileUri) else null
                    try {
                        val indexedUri = resized?.let(Uri::fromFile) ?: fileUri
                        val features = analyzeImage(
                            indexedUri,
                            listOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0),
                            loadedModel
                        ).first
                        check(hashPhoto(fileUri) == contentHash) { "Photo changed while indexing; try again." }
                        val backup = if (resized != null) backupImport(fileUri, contentHash) else null
                        var writeStarted = false
                        var retainBackup = false
                        try {
                            val indexedHash = if (resized != null) hashPhoto(indexedUri) else contentHash
                            if (resized != null) {
                                check(hashPhoto(fileUri) == contentHash) { "Photo changed while indexing; try again." }
                                writeStarted = true
                                writeImport(fileUri, resized)
                                check(hashPhoto(fileUri) == indexedHash) { "Could not verify the resized photo." }
                            }
                            database.beginTransaction()
                            try {
                                val id = if (existing == null) {
                                    database.insertOrThrow(
                                        "photos",
                                        null,
                                        ContentValues().apply {
                                            put("filename", fileUri.toString())
                                            put("content_hash", indexedHash)
                                        }
                                    )
                                } else {
                                    check(database.update(
                                        "photos",
                                        ContentValues().apply {
                                            put("filename", fileUri.toString())
                                            put("content_hash", indexedHash)
                                        },
                                        "id = ?",
                                        arrayOf(existing.first.toString())
                                    ) == 1) { "Card changed while indexing; try again." }
                                    database.delete("photocard_features", "photo_id = ?", arrayOf(existing.first.toString()))
                                    existing.first
                                }
                                database.insertOrThrow("photocard_features", null, featureValues(id, features))
                                database.setTransactionSuccessful()
                            } finally {
                                database.endTransaction()
                            }
                        } catch (error: Exception) {
                            if (writeStarted && backup != null) {
                                try {
                                    writeImport(fileUri, backup)
                                    check(hashPhoto(fileUri) == contentHash) { "Restored photo verification failed." }
                                } catch (restoreError: Exception) {
                                    retainBackup = true
                                    throw IllegalStateException(
                                        "Import failed (${error.message}); the original could not be restored " +
                                            "(${restoreError.message}). Backup retained at ${backup.absolutePath}.",
                                        error
                                    )
                                }
                            }
                            throw error
                        } finally {
                            if (backup != null && !retainBackup && !backup.delete()) {
                                Log.w("CardVisionRepository", "Could not delete import backup ${backup.absolutePath}")
                            }
                        }
                    } finally {
                        if (resized != null && !resized.delete()) {
                            Log.w("CardVisionRepository", "Could not delete temporary resized photo ${resized.absolutePath}")
                        }
                    }
                    imported++
                } catch (error: Exception) {
                    errors.add("${fileUri.lastPathSegment}: ${error.message}")
                }
            }
        }
        CardImportResult(imported, skipped, errors)
    }

    private fun importExternalPhoto(
        database: SQLiteDatabase,
        source: Uri,
        sourceHash: String,
        loadedModel: VisualModel
    ): Boolean {
        val previous = database.rawQuery(
            """SELECT i.source_hash, p.filename, p.content_hash
               FROM imported_sources i JOIN photos p ON p.id = i.photo_id
               WHERE i.source_uri = ?""",
            arrayOf(source.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) Triple(cursor.getString(0), cursor.getString(1), cursor.getString(2))
            else null
        }
        if (previous != null && previous.first == sourceHash) {
            check(previous.third != null && hashPhoto(photoUri(previous.second)) == previous.third) {
                "The previously imported copy is missing or changed. Re-index it from Pictures/My-Cards."
            }
            check(hashPhoto(source) == sourceHash) { "Photo changed while indexing; try again." }
            return false
        }

        val resized = if (photoNeedsImportResize(source)) createResizedImport(source) else null
        val copy = resized ?: File.createTempFile("import-copy-", ".jpg", appContext.cacheDir)
        try {
            if (resized == null) {
                requireNotNull(appContext.contentResolver.openInputStream(source)) {
                    "Could not open the selected photo."
                }.use { input -> copy.outputStream().use { output -> input.copyTo(output) } }
            }
            val copyUri = Uri.fromFile(copy)
            val features = analyzeImage(
                copyUri,
                listOf(0.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 1.0),
                loadedModel
            ).first
            check(hashPhoto(source) == sourceHash) { "Photo changed while indexing; try again." }
            val copyHash = hashPhoto(copyUri)
            check(resized != null || copyHash == sourceHash) { "Photo changed while copying; try again." }
            val destination = createDefaultPhoto(copy)
            try {
                check(hashPhoto(destination) == copyHash) { "Could not verify the imported copy." }
                database.beginTransaction()
                try {
                    val oldId = database.rawQuery(
                        "SELECT id FROM photos WHERE filename = ?",
                        arrayOf(source.toString())
                    ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else null }
                    val id = if (oldId == null) {
                        database.insertOrThrow("photos", null, ContentValues().apply {
                            put("filename", destination.toString())
                            put("content_hash", copyHash)
                        })
                    } else {
                        check(database.update("photos", ContentValues().apply {
                            put("filename", destination.toString())
                            put("content_hash", copyHash)
                        }, "id = ?", arrayOf(oldId.toString())) == 1) { "Card changed while importing." }
                        database.delete("photocard_features", "photo_id = ?", arrayOf(oldId.toString()))
                        oldId
                    }
                    database.insertOrThrow("photocard_features", null, featureValues(id, features))
                    database.insertWithOnConflict(
                        "imported_sources", null, ContentValues().apply {
                            put("source_uri", source.toString())
                            put("source_hash", sourceHash)
                            put("photo_id", id)
                        }, SQLiteDatabase.CONFLICT_REPLACE
                    ).also { check(it != -1L) { "Could not record the imported source." } }
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
            } catch (error: Exception) {
                try {
                    check(appContext.contentResolver.delete(destination, null, null) == 1) {
                        "Could not remove the incomplete imported copy."
                    }
                } catch (cleanupError: Exception) {
                    throw IllegalStateException(
                        "Import failed (${error.message}); could not remove the incomplete copy " +
                            "$destination (${cleanupError.message}).",
                        error
                    )
                }
                throw error
            }
            return true
        } finally {
            if (!copy.delete()) Log.w("CardVisionRepository", "Could not delete temporary import ${copy.absolutePath}")
        }
    }

    private fun photoNeedsImportResize(uri: Uri): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        requireNotNull(appContext.contentResolver.openInputStream(uri)) {
            "Could not open the selected photo."
        }.use { BitmapFactory.decodeStream(it, null, options) }
        require(options.outWidth > 0 && options.outHeight > 0) { "The selected photo could not be decoded." }
        val orientation = requireNotNull(appContext.contentResolver.openInputStream(uri)) {
            "Could not open the selected photo."
        }.use { ExifInterface(it) }
        return needsImportResize(
            options.outWidth, options.outHeight, orientation.rotationDegrees, orientation.isFlipped
        )
    }

    private fun createResizedImport(uri: Uri): File {
        val bitmap = decodeUprightBitmap(uri)
        try {
            val resized = Bitmap.createScaledBitmap(bitmap, CANONICAL_WIDTH, CANONICAL_HEIGHT, true)
            try {
                val file = File.createTempFile("import-resized-", ".jpg", appContext.cacheDir)
                try {
                    file.outputStream().use { output ->
                        check(resized.compress(Bitmap.CompressFormat.JPEG, 95, output)) {
                            "Could not encode the resized photo."
                        }
                    }
                    return file
                } catch (error: Exception) {
                    if (!file.delete()) Log.w("CardVisionRepository", "Could not delete ${file.absolutePath}")
                    throw error
                }
            } finally {
                if (resized !== bitmap) resized.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun backupImport(uri: Uri, expectedHash: String): File {
        val backup = File.createTempFile("import-backup-", ".jpg", appContext.filesDir)
        try {
            requireNotNull(appContext.contentResolver.openInputStream(uri)) {
                "Could not open the original photo for backup."
            }.use { input -> backup.outputStream().use { output -> input.copyTo(output) } }
            check(hashPhoto(Uri.fromFile(backup)) == expectedHash) { "Photo changed while backing it up; try again." }
            return backup
        } catch (error: Exception) {
            if (!backup.delete()) Log.w("CardVisionRepository", "Could not delete ${backup.absolutePath}")
            throw error
        }
    }

    private fun writeImport(uri: Uri, source: File) {
        source.inputStream().use { input ->
            requireNotNull(appContext.contentResolver.openOutputStream(uri, "rwt")) {
                "Could not open the original photo for writing."
            }.use { output -> input.copyTo(output) }
        }
    }

    private fun photoUri(filename: String): Uri =
        if (filename.startsWith("content:") || filename.startsWith("file:")) Uri.parse(filename)
        else Uri.fromFile(File(File(appContext.filesDir, "cards"), filename))

    private fun documentName(uri: Uri): String =
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            check(cursor.moveToFirst()) { "Photo is missing: $uri" }
            requireNotNull(cursor.getString(0)) { "Photo has no name: $uri" }
        } ?: throw IllegalStateException("Could not read the photo name: $uri")

    private fun createDefaultPhoto(source: File): Uri {
        val resolver = appContext.contentResolver
        val filename = "photocard-${UUID.randomUUID()}.jpg"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$CARD_DIRECTORY")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                @Suppress("DEPRECATION")
                val directory = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    CARD_DIRECTORY
                )
                check(directory.isDirectory || directory.mkdirs()) {
                    "Could not create Pictures/$CARD_DIRECTORY."
                }
                @Suppress("DEPRECATION")
                put(MediaStore.Images.Media.DATA, File(directory, filename).absolutePath)
            }
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Could not create the shared card photo.")
        try {
            FileInputStream(source).use { input ->
                requireNotNull(resolver.openOutputStream(uri, "w")) {
                    "Could not write the shared card photo."
                }.use(input::copyTo)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                check(
                    resolver.update(
                        uri,
                        ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                        null,
                        null
                    ) == 1
                ) { "Could not publish the shared card photo." }
            }
            return uri
        } catch (error: Exception) {
            try {
                check(resolver.delete(uri, null, null) == 1) { "Could not remove the incomplete shared photo." }
            } catch (cleanupError: Exception) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
    }

    private fun hashPhoto(uri: Uri): String {
        val digest = MessageDigest.getInstance("SHA-256")
        requireNotNull(appContext.contentResolver.openInputStream(uri)) {
            "Could not open shared photo $uri."
        }.use { input ->
            val buffer = ByteArray(16_384)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun validateSharedPhotos(database: SQLiteDatabase) {
        database.rawQuery("SELECT filename, content_hash FROM photos WHERE filename LIKE 'content:%'", null)
            .use { cursor ->
                while (cursor.moveToNext()) {
                    val uri = Uri.parse(cursor.getString(0))
                    val expected = cursor.getString(1)
                    try {
                        check(expected != null && hashPhoto(uri) == expected) { "The photo has changed." }
                    } catch (error: Exception) {
                        throw IllegalStateException(
                            "A shared card is missing, inaccessible, or has changed. Restore access or use IMPORT in MY CARDS to re-index it: $uri",
                            error
                        )
                    }
                }
            }
    }

    private fun featureValues(photoId: Long, features: CardFeatures) = ContentValues().apply {
        put("photo_id", photoId)
        put("model_version", MODEL_VERSION)
        put("descriptor_count", features.count)
        put("keypoints", features.keypoints)
        put("descriptors", features.descriptors)
        put("bow", floatsToBytes(features.histogram))
    }

    private fun ensureOpenCV() {
        check(OpenCVLoader.initLocal()) { "Could not initialize the on-device OpenCV library." }
    }

    private fun loadModel(): VisualModel {
        model?.let { return it }
        synchronized(this) {
            model?.let { return it }
            val bytes = appContext.assets.open("photocard-model.bin").use { it.readBytes() }
            val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4)
            buffer.get(magic)
            require(String(magic, Charsets.US_ASCII) == "PCVM") {
                "The packaged photocard vocabulary is invalid."
            }
            val version = buffer.int
            val width = buffer.int
            val height = buffer.int
            val vocabularySize = buffer.int
            val descriptorSize = buffer.int
            require(
                version == MODEL_VERSION &&
                    width == CANONICAL_WIDTH &&
                    height == CANONICAL_HEIGHT &&
                    vocabularySize == VOCABULARY_SIZE &&
                    descriptorSize == DESCRIPTOR_SIZE &&
                    buffer.remaining() == (vocabularySize * descriptorSize + vocabularySize) * Float.SIZE_BYTES
            ) { "The packaged photocard vocabulary has an unsupported format." }
            val vocabulary = FloatArray(vocabularySize * descriptorSize)
            buffer.asFloatBuffer().get(vocabulary)
            buffer.position(buffer.position() + vocabulary.size * Float.SIZE_BYTES)
            val idf = FloatArray(vocabularySize)
            buffer.asFloatBuffer().get(idf)
            return VisualModel(vocabulary, idf, hash).also { model = it }
        }
    }

    private fun openDatabase(loadedModel: VisualModel): SQLiteDatabase {
        val databaseFile = appContext.getDatabasePath(DATABASE_NAME)
        databaseFile.parentFile?.mkdirs()
        val database = SQLiteDatabase.openDatabase(
            databaseFile.path,
            null,
            SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY
        )
        try {
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS photos (id INTEGER PRIMARY KEY AUTOINCREMENT, filename TEXT NOT NULL)"
            )
            val hasHash = database.rawQuery("PRAGMA table_info(photos)", null).use { cursor ->
                var found = false
                while (cursor.moveToNext()) if (cursor.getString(1) == "content_hash") found = true
                found
            }
            if (!hasHash) database.execSQL("ALTER TABLE photos ADD COLUMN content_hash TEXT")
            database.execSQL(
                """CREATE TABLE IF NOT EXISTS imported_sources (
                    source_uri TEXT PRIMARY KEY NOT NULL,
                    source_hash TEXT NOT NULL,
                    photo_id INTEGER NOT NULL
                )""".trimIndent()
            )
            database.execSQL(
                """
                CREATE TABLE IF NOT EXISTS photocard_features (
                  photo_id INTEGER PRIMARY KEY NOT NULL,
                  model_version INTEGER NOT NULL,
                  descriptor_count INTEGER NOT NULL,
                  keypoints BLOB NOT NULL,
                  descriptors BLOB NOT NULL,
                  bow BLOB NOT NULL,
                  FOREIGN KEY(photo_id) REFERENCES photos(id) ON DELETE CASCADE
                )
                """.trimIndent()
            )
            database.execSQL(
                "CREATE TABLE IF NOT EXISTS photocard_vision_metadata (key TEXT PRIMARY KEY NOT NULL, value BLOB NOT NULL)"
            )
            val existingHash = database.rawQuery(
                "SELECT value FROM photocard_vision_metadata WHERE key = 'model_hash'",
                null
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getBlob(0).toString(Charsets.UTF_8) else null
            }
            check(existingHash == null || existingHash == loadedModel.hash) {
                "Stored card features use a different photocard model. Re-index the collection before comparing."
            }
            if (existingHash == null) {
                database.beginTransaction()
                try {
                    database.execSQL(
                        "INSERT INTO photocard_vision_metadata(key, value) VALUES('model_hash', ?)",
                        arrayOf(loadedModel.hash.toByteArray(Charsets.UTF_8))
                    )
                    database.execSQL(
                        "INSERT INTO photocard_vision_metadata(key, value) VALUES('model_version', ?)",
                        arrayOf(MODEL_VERSION.toString().toByteArray(Charsets.UTF_8))
                    )
                    database.execSQL(
                        "INSERT INTO photocard_vision_metadata(key, value) VALUES('vocabulary', ?)",
                        arrayOf(floatsToBytes(loadedModel.vocabulary))
                    )
                    database.execSQL(
                        "INSERT INTO photocard_vision_metadata(key, value) VALUES('idf', ?)",
                        arrayOf(floatsToBytes(loadedModel.idf))
                    )
                    database.setTransactionSuccessful()
                } finally {
                    database.endTransaction()
                }
            }
            return database
        } catch (error: Throwable) {
            database.close()
            throw error
        }
    }

    private fun analyzeImage(
        uri: Uri,
        normalizedCorners: List<Double>,
        loadedModel: VisualModel
    ): Pair<CardFeatures, ByteArray> {
        val bitmap = decodeUprightBitmap(uri)
        val rgba = Mat()
        val bgr = Mat()
        val corrected = Mat()
        val gray = Mat()
        val enhanced = Mat()
        val mask = Mat()
        val keypointMat = MatOfKeyPoint()
        val descriptorMat = Mat()
        val clahe: CLAHE = Imgproc.createCLAHE(2.0, Size(8.0, 8.0))
        try {
            Utils.bitmapToMat(bitmap, rgba)
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            val points = normalizedCorners.chunked(2).map { pair ->
                val x = pair[0]
                val y = pair[1]
                require(x.isFinite() && y.isFinite() && x in 0.0..1.0 && y in 0.0..1.0) {
                    "A card corner is outside the image."
                }
                Point(x * (bgr.cols() - 1), y * (bgr.rows() - 1))
            }
            require(isConvexClockwise(points) && polygonArea(points) >= bgr.cols() * bgr.rows() * 0.02) {
                "The four card corners must form a clockwise convex quadrilateral covering at least 2% of the image."
            }
            val source = MatOfPoint2f(*points.toTypedArray())
            val destination = MatOfPoint2f(
                Point(0.0, 0.0),
                Point(CANONICAL_WIDTH - 1.0, 0.0),
                Point(CANONICAL_WIDTH - 1.0, CANONICAL_HEIGHT - 1.0),
                Point(0.0, CANONICAL_HEIGHT - 1.0)
            )
            try {
                val transform = Imgproc.getPerspectiveTransform(source, destination)
                try {
                    Imgproc.warpPerspective(
                        bgr,
                        corrected,
                        transform,
                        Size(CANONICAL_WIDTH.toDouble(), CANONICAL_HEIGHT.toDouble())
                    )
                } finally {
                    transform.release()
                }
            } finally {
                source.release()
                destination.release()
            }
            Imgproc.cvtColor(corrected, gray, Imgproc.COLOR_BGR2GRAY)
            clahe.apply(gray, enhanced)
            val sift = SIFT.create(MAX_FEATURES, 3, 0.02)
            try {
                sift.detectAndCompute(enhanced, mask, keypointMat, descriptorMat)
            } finally {
                sift.clear()
            }
            val count = descriptorMat.rows()
            require(count >= 4) {
                "Fewer than four SIFT features were found. Try a sharper, better-lit card photo."
            }
            val pointValues = FloatArray(count * 2)
            keypointMat.toArray().forEachIndexed { index, keypoint ->
                pointValues[index * 2] = keypoint.pt.x.toFloat()
                pointValues[index * 2 + 1] = keypoint.pt.y.toFloat()
            }
            val descriptorValues = readSiftDescriptors(descriptorMat, count, DESCRIPTOR_SIZE)
            val features = CardFeatures(
                count,
                floatsToBytes(pointValues),
                floatsToBytes(descriptorValues),
                histogram(descriptorValues, count, loadedModel)
            )
            val encoded = MatOfByte()
            try {
                val parameters = MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, 95)
                try {
                    check(Imgcodecs.imencode(".jpg", corrected, encoded, parameters)) {
                        "Could not encode the corrected card image."
                    }
                } finally {
                    parameters.release()
                }
                return features to encoded.toArray()
            } finally {
                encoded.release()
            }
        } finally {
            bitmap.recycle()
            rgba.release()
            bgr.release()
            corrected.release()
            gray.release()
            enhanced.release()
            mask.release()
            keypointMat.release()
            descriptorMat.release()
            clahe.collectGarbage()
        }
    }

    private fun decodeUprightBitmap(uri: Uri): Bitmap {
        val orientation = appContext.contentResolver.openInputStream(uri).use { stream ->
            requireNotNull(stream) { "Could not open the selected photo." }
            ExifInterface(stream).let { it.rotationDegrees to it.isFlipped }
        }
        val bitmap = appContext.contentResolver.openInputStream(uri).use { stream ->
            requireNotNull(stream) { "Could not open the selected photo." }
            BitmapFactory.decodeStream(stream)
        } ?: throw IllegalArgumentException("The selected photo could not be decoded.")
        if (orientation.first == 0 && !orientation.second) return bitmap
        val matrix = Matrix().apply {
            if (orientation.first != 0) postRotate(orientation.first.toFloat())
            if (orientation.second) postScale(-1f, 1f)
        }
        val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (upright !== bitmap) bitmap.recycle()
        return upright
    }

    private fun isConvexClockwise(points: List<Point>): Boolean {
        if (points.size != 4) return false
        return points.indices.all { index ->
            val first = points[index]
            val second = points[(index + 1) % 4]
            val third = points[(index + 2) % 4]
            val cross = (second.x - first.x) * (third.y - second.y) -
                (second.y - first.y) * (third.x - second.x)
            cross > 0.000001
        }
    }

    private fun polygonArea(points: List<Point>): Double =
        abs(points.indices.sumOf { index ->
            val first = points[index]
            val second = points[(index + 1) % points.size]
            first.x * second.y - second.x * first.y
        }) / 2.0

    private fun histogram(
        descriptors: FloatArray,
        descriptorCount: Int,
        loadedModel: VisualModel
    ): FloatArray {
        val histogram = FloatArray(VOCABULARY_SIZE)
        for (descriptorIndex in 0 until descriptorCount) {
            val descriptorOffset = descriptorIndex * DESCRIPTOR_SIZE
            var bestWord = 0
            var bestDistance = Float.POSITIVE_INFINITY
            for (word in 0 until VOCABULARY_SIZE) {
                val wordOffset = word * DESCRIPTOR_SIZE
                var distance = 0f
                for (component in 0 until DESCRIPTOR_SIZE) {
                    val difference =
                        descriptors[descriptorOffset + component] - loadedModel.vocabulary[wordOffset + component]
                    distance += difference * difference
                }
                if (distance < bestDistance) {
                    bestDistance = distance
                    bestWord = word
                }
            }
            histogram[bestWord] += 1f
        }
        var normSquared = 0f
        for (word in histogram.indices) {
            histogram[word] *= loadedModel.idf[word]
            normSquared += histogram[word] * histogram[word]
        }
        if (normSquared > 0f) {
            val norm = sqrt(normSquared)
            for (word in histogram.indices) histogram[word] /= norm
        }
        return histogram
    }

    private fun findMatches(database: SQLiteDatabase, query: CardFeatures): List<CardMatch> {
        val matches = mutableListOf<CardMatch>()
        database.rawQuery(
            """
            SELECT p.id, p.filename, f.descriptor_count, f.keypoints, f.descriptors, f.bow
            FROM photos p
            LEFT JOIN photocard_features f
                ON f.photo_id = p.id AND f.model_version = ?
            ORDER BY p.id DESC
            """.trimIndent(),
            arrayOf(MODEL_VERSION.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                val filename = cursor.getString(1)
                var inliers = 0
                var inlierRatio = 0.0
                var featureMatches = 0
                var bowScore = 0f
                if (!cursor.isNull(2)) {
                    val count = cursor.getInt(2)
                    if (!cursor.isNull(5)) {
                        val bow = bytesToFloats(cursor.getBlob(5), VOCABULARY_SIZE)
                        for (index in bow.indices) bowScore += query.histogram[index] * bow[index]
                    }
                    if (count >= 2 && !cursor.isNull(3) && !cursor.isNull(4)) {
                        val keypoints = bytesToFloats(cursor.getBlob(3), count * 2)
                        val descriptors = bytesToFloats(cursor.getBlob(4), count * DESCRIPTOR_SIZE)
                        val result = verifyCandidate(query, keypoints, descriptors, count)
                        inliers = result.first
                        inlierRatio = result.second
                        featureMatches = result.third
                    }
                }
                matches.add(
                    CardMatch(
                        id,
                        photoUri(filename).toString(),
                        inliers,
                        featureMatches,
                        inlierRatio,
                        bowScore
                    )
                )
            }
        }
        return sortCardMatches(matches)
    }

    private fun verifyCandidate(
        query: CardFeatures,
        targetKeypoints: FloatArray,
        targetDescriptors: FloatArray,
        targetCount: Int
    ): Triple<Int, Double, Int> {
        val queryDescriptors = Mat(query.count, DESCRIPTOR_SIZE, CvType.CV_32F)
        val trainDescriptors = Mat(targetCount, DESCRIPTOR_SIZE, CvType.CV_32F)
        val queryPointMat = MatOfPoint2f()
        val targetPointMat = MatOfPoint2f()
        val inlierMask = Mat()
        val matcher = BFMatcher.create(Core.NORM_L2, false)
        val pairList = ArrayList<MatOfDMatch>()
        try {
            queryDescriptors.put(0, 0, bytesToFloats(query.descriptors, query.count * DESCRIPTOR_SIZE))
            trainDescriptors.put(0, 0, targetDescriptors)
            matcher.knnMatch(queryDescriptors, trainDescriptors, pairList, 2)
            val queryPoints = bytesToFloats(query.keypoints, query.count * 2)
            val selectedQuery = mutableListOf<Point>()
            val selectedTarget = mutableListOf<Point>()
            for (matches in pairList) {
                val pair = matches.toArray()
                if (pair.size == 2 && pair[0].distance < LOWE_RATIO * pair[1].distance) {
                    val queryIndex = pair[0].queryIdx
                    val targetIndex = pair[0].trainIdx
                    selectedQuery.add(
                        Point(
                            queryPoints[queryIndex * 2].toDouble(),
                            queryPoints[queryIndex * 2 + 1].toDouble()
                        )
                    )
                    selectedTarget.add(
                        Point(
                            targetKeypoints[targetIndex * 2].toDouble(),
                            targetKeypoints[targetIndex * 2 + 1].toDouble()
                        )
                    )
                }
            }
            if (selectedQuery.size < 4) return Triple(0, 0.0, selectedQuery.size)
            queryPointMat.fromList(selectedQuery)
            targetPointMat.fromList(selectedTarget)
            val homography = Calib3d.findHomography(
                queryPointMat,
                targetPointMat,
                Calib3d.RANSAC,
                RANSAC_REPROJECTION_THRESHOLD,
                inlierMask,
                2000,
                0.995
            )
            try {
                if (homography.empty() || inlierMask.empty()) return Triple(0, 0.0, selectedQuery.size)
                val inliers = Core.countNonZero(inlierMask)
                return Triple(inliers, inliers.toDouble() / selectedQuery.size, selectedQuery.size)
            } finally {
                homography.release()
            }
        } finally {
            queryDescriptors.release()
            trainDescriptors.release()
            queryPointMat.release()
            targetPointMat.release()
            inlierMask.release()
            pairList.forEach(Mat::release)
            matcher.clear()
        }
    }

    private fun readSiftDescriptors(descriptors: Mat, count: Int, descriptorSize: Int): FloatArray {
        require(
            count > 0 && descriptorSize > 0 && descriptors.rows() == count &&
                descriptors.cols() == descriptorSize && descriptors.type() == CvType.CV_32FC1
        ) { "Invalid SIFT feature descriptors." }
        val values = FloatArray(Math.multiplyExact(count, descriptorSize))
        val expectedBytes = Math.multiplyExact(values.size, Float.SIZE_BYTES)
        val bytesRead = descriptors.get(0, 0, values)
        check(bytesRead == expectedBytes) {
            "Could not read the SIFT feature descriptors (read $bytesRead of $expectedBytes bytes)."
        }
        return values
    }

    private fun floatsToBytes(values: FloatArray): ByteArray =
        ByteBuffer.allocate(values.size * Float.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
            .apply { asFloatBuffer().put(values) }
            .array()

    private fun bytesToFloats(bytes: ByteArray, expectedSize: Int): FloatArray {
        require(bytes.size == expectedSize * Float.SIZE_BYTES) { "Stored photocard features are corrupt." }
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { buffer ->
            FloatArray(expectedSize).also(buffer::get)
        }
    }
}
