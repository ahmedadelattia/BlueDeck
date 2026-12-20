package com.bluedeck.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.bluedeck.data.models.SurroundViewSnapshot
import java.io.File
import java.security.MessageDigest

/**
 * The last few surround-view snapshots, kept in the app's private storage (never backed up, never
 * shared) so the screen can show the most recent one without waking the car, and you can flip back
 * through earlier ones. Each snapshot is a folder named by its capture time.
 */
class SurroundCache(context: Context, private val keep: Int = 10) {
    private val root = File(context.filesDir, "surround")

    private fun dir(vin: String) = File(root, MessageDigest.getInstance("SHA-1").digest(vin.toByteArray()).take(6).joinToString("") { "%02x".format(it) })

    /** Capture times of the saved snapshots for a car, newest first. */
    fun list(vin: String): List<Long> =
        dir(vin).listFiles()?.mapNotNull { it.name.toLongOrNull() }?.sortedDescending().orEmpty()

    fun save(vin: String, snap: SurroundViewSnapshot, at: Long = snap.capturedAtMillis.takeIf { it > 0 } ?: System.currentTimeMillis()): Long {
        val d = File(dir(vin), at.toString()).apply { mkdirs() }
        fun put(name: String, bmp: Bitmap?) {
            bmp ?: return
            File(d, "$name.jpg").outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        }
        put("front", snap.front); put("rear", snap.rear); put("left", snap.left); put("right", snap.right); put("top", snap.top)
        list(vin).drop(keep).forEach { delete(vin, it) }
        return at
    }

    fun load(vin: String, at: Long): SurroundViewSnapshot? {
        val d = File(dir(vin), at.toString()).takeIf { it.isDirectory } ?: return null
        fun get(name: String) = File(d, "$name.jpg").takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) }
        return SurroundViewSnapshot(
            front = get("front"), rear = get("rear"), left = get("left"), right = get("right"), top = get("top"),
            capturedAtMillis = at
        ).takeIf { it.hasAnyImage }
    }

    fun delete(vin: String, at: Long) { File(dir(vin), at.toString()).deleteRecursively() }
}
