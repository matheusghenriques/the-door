package io.github.matheusghenriques.thedoor.ui.screen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * The one file the pause image lives in, inside the app's private storage.
 *
 * A private FILE, not a content URI: no permission to request, no grant that
 * expires, readable from the accessibility service and after reboots. The
 * picked original is never referenced again.
 */
internal const val PAUSE_IMAGE_FILE_NAME = "pause_image.jpg"

/**
 * Maps a stored pause-image name to its file, or null when there is nothing to
 * show or the name is anything other than exactly the pause image file (the
 * name is app-generated, but a corrupt DataStore value must never become a
 * path). Pure over [filesDir] so it is JVM-testable.
 */
internal fun resolvePauseImageFile(filesDir: File, name: String): File? =
    if (name.isBlank() || name != PAUSE_IMAGE_FILE_NAME) {
        null
    } else {
        File(filesDir, name)
    }

/**
 * Decodes the pause image as a bounded bitmap, so the settings preview and the
 * session screen can render it without OOM. Any failure (missing file,
 * unreadable file, decode error) returns null and the caller shows nothing —
 * a broken image must never break a session.
 */
internal fun loadPauseImageBitmap(context: Context, name: String, maxSizePx: Int): Bitmap? {
    val file = resolvePauseImageFile(context.filesDir, name) ?: return null
    if (!file.exists()) {
        Log.w("DoorBug", "PauseImage: file missing name=$name")
        return null
    }
    return try {
        decodeSampledFile(file, maxSizePx)
    } catch (e: IOException) {
        Log.w("DoorBug", "PauseImage: read failed ${e::class.java.simpleName}")
        null
    } catch (e: OutOfMemoryError) {
        Log.w("DoorBug", "PauseImage: decode OOM")
        null
    }
}

/**
 * Copies the image the user picked into the private pause image file, already
 * downscaled. Returns true on success; every failure is logged (DoorBug) so a
 * silent no-op can always be diagnosed from logcat.
 */
internal fun copyPickedImageToPauseFile(
    context: Context,
    uri: Uri,
    maxSizePx: Int
): Boolean {
    val decoded = try {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(stream, null, bounds)
            var sample = 1
            while (bounds.outWidth / sample >= maxSizePx * 2 &&
                bounds.outHeight / sample >= maxSizePx * 2
            ) {
                sample *= 2
            }
            context.contentResolver.openInputStream(uri).use { second ->
                BitmapFactory.decodeStream(
                    second, null, BitmapFactory.Options().apply { inSampleSize = sample }
                )
            }
        }
    } catch (e: IOException) {
        Log.w("DoorBug", "PauseImage: pick read failed ${e::class.java.simpleName}")
        null
    } catch (e: SecurityException) {
        Log.w("DoorBug", "PauseImage: pick not permitted ${e::class.java.simpleName}")
        null
    } catch (e: OutOfMemoryError) {
        Log.w("DoorBug", "PauseImage: pick decode OOM")
        null
    } ?: run {
        Log.w("DoorBug", "PauseImage: pick produced no bitmap")
        return false
    }

    return try {
        val file = File(context.filesDir, PAUSE_IMAGE_FILE_NAME)
        FileOutputStream(file).use { out ->
            decoded.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }
        Log.d(
            "DoorBug",
            "PauseImage: picked copied ${decoded.width}x${decoded.height} bytes=${file.length()}"
        )
        true
    } catch (e: IOException) {
        Log.w("DoorBug", "PauseImage: copy failed ${e::class.java.simpleName}")
        false
    }
}

/** Deletes the private pause image file. */
internal fun deletePauseImageFile(context: Context) {
    val file = File(context.filesDir, PAUSE_IMAGE_FILE_NAME)
    if (file.exists()) {
        file.delete()
        Log.d("DoorBug", "PauseImage: removed")
    }
}

private fun decodeSampledFile(file: File, maxSizePx: Int): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    var sample = 1
    while (bounds.outWidth / sample >= maxSizePx * 2 &&
        bounds.outHeight / sample >= maxSizePx * 2
    ) {
        sample *= 2
    }
    return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        ?: throw IOException("decode returned null")
}