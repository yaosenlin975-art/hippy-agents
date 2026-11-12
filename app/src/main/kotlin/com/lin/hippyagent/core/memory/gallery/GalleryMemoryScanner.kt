package com.lin.hippyagent.core.memory.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.time.Instant

class GalleryMemoryScanner(private val context: Context) : GalleryImageSource {

    data class ImageEntry(
        val fileName: String,
        val dateTaken: Instant,
        val bucketName: String,
        val mimeType: String,
        val summary: String
    )

    fun hasRequiredPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    override suspend fun queryAfter(
        cursor: GalleryScanCursor,
        limit: Int
    ): List<GalleryImageItem> = withContext(Dispatchers.IO) {
        if (!hasRequiredPermission() || limit <= 0) return@withContext emptyList()

        val items = mutableListOf<GalleryImageItem>()
        try {
            val projection = arrayOf(
                MediaStore.Images.Media._ID,
                MediaStore.Images.Media.DISPLAY_NAME,
                MediaStore.Images.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Images.Media.MIME_TYPE,
                MediaStore.Images.Media.SIZE,
                MediaStore.Images.Media.WIDTH,
                MediaStore.Images.Media.HEIGHT,
                MediaStore.Images.Media.DATE_MODIFIED
            )
            // 高水位游标：同一修改时间内用 mediaId 打破平局，保证续跑边界不重不漏。
            val selection = "(${MediaStore.Images.Media.DATE_MODIFIED} > ? OR " +
                "(${MediaStore.Images.Media.DATE_MODIFIED} = ? AND ${MediaStore.Images.Media._ID} > ?))"
            val selectionArgs = arrayOf(
                cursor.lastModifiedSec.toString(),
                cursor.lastModifiedSec.toString(),
                cursor.lastMediaId.toString()
            )
            val sortOrder = "${MediaStore.Images.Media.DATE_MODIFIED} ASC, ${MediaStore.Images.Media._ID} ASC" +
                " LIMIT $limit"

            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { queryCursor ->
                val idIdx = queryCursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameIdx = queryCursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val bucketIdx = queryCursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                val mimeIdx = queryCursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
                val sizeIdx = queryCursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
                val widthIdx = queryCursor.getColumnIndexOrThrow(MediaStore.Images.Media.WIDTH)
                val heightIdx = queryCursor.getColumnIndexOrThrow(MediaStore.Images.Media.HEIGHT)
                val modifiedIdx = queryCursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)

                while (queryCursor.moveToNext()) {
                    items += GalleryImageItem(
                        mediaId = queryCursor.getLong(idIdx),
                        fileName = queryCursor.getString(nameIdx) ?: continue,
                        bucketName = queryCursor.getString(bucketIdx),
                        mimeType = queryCursor.getString(mimeIdx),
                        modifiedSec = queryCursor.getLong(modifiedIdx),
                        sizeBytes = if (queryCursor.isNull(sizeIdx)) null else queryCursor.getLong(sizeIdx),
                        width = if (queryCursor.isNull(widthIdx)) null else queryCursor.getInt(widthIdx),
                        height = if (queryCursor.isNull(heightIdx)) null else queryCursor.getInt(heightIdx)
                    )
                }
            }
        } catch (e: Exception) {
            Timber.w(e, "GalleryMemoryScanner: incremental scan failed")
        }
        items
    }
}
