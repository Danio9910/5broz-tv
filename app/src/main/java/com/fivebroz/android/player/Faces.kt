package com.fivebroz.android.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.media.FaceDetector
import android.util.Log
import com.fivebroz.android.data.CastMember
import com.fivebroz.android.data.Net
import okhttp3.Request
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.sqrt

/** Someone recognised in the paused frame. */
data class SceneActor(val name: String, val character: String?, val photo: String?, val score: Float)

/**
 * "In this scene": the faces in the paused frame, matched against the cast's photos.
 * Everything runs on the device: Android's own face finder locates the eyes, the face is
 * lined up from them, and MobileFaceNet (Apache-2.0, 4 MB) turns it into 128 numbers;
 * two pictures of the same person give close numbers. A name said in the subtitles around
 * now makes that actor easier to accept, since they are likely in the scene.
 */
class Faces(private val ctx: Context) {
    private var net: Interpreter? = null
    private var nchw = true
    private val castEmb = HashMap<String, FloatArray?>() // person id -> embedding (null: no usable face)

    private fun interpreter(): Interpreter? {
        net?.let { return it }
        return runCatching {
            val fd = ctx.assets.openFd("mobile_facenet.tflite")
            val buf = FileInputStream(fd.fileDescriptor).channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            Interpreter(buf, Interpreter.Options().setNumThreads(2)).also {
                val shape = it.getInputTensor(0).shape()
                nchw = shape.size == 4 && shape[1] == 3
                Log.i("5broz", "faces: model in=${shape.joinToString("x")} inputs=${it.inputTensorCount} out=${it.getOutputTensor(0).shape().joinToString("x")}")
                net = it
            }
        }.onFailure { Log.w("5broz", "faces: model failed: $it") }.getOrNull()
    }

    private class Found(val crop: Bitmap, val eyes: Float)

    /** Faces in [b], lined up to 112×112 the way the model was trained (eyes at fixed spots). */
    private fun find(b: Bitmap, max: Int = 6): List<Found> {
        // the finder wants RGB_565 and an even width
        val w = b.width and 1.inv()
        val src = Bitmap.createBitmap(b, 0, 0, w, b.height).copy(Bitmap.Config.RGB_565, false)
        val faces = arrayOfNulls<FaceDetector.Face>(max)
        val n = runCatching { FaceDetector(w, src.height, max).findFaces(src, faces) }.getOrDefault(0)
        val out = ArrayList<Found>()
        val mid = android.graphics.PointF()
        for (i in 0 until n) {
            val f = faces[i] ?: continue
            if (f.confidence() < 0.4f) continue
            val d = f.eyesDistance()
            if (d < 14f) continue // too small to tell who it is
            f.getMidPoint(mid)
            // ArcFace template: eyes 35.2 px apart, their midpoint at (55.9, 51.6) in 112×112
            val s = 35.24f / d
            val m = Matrix().apply { postTranslate(-mid.x, -mid.y); postScale(s, s); postTranslate(55.9f, 51.6f) }
            val crop = Bitmap.createBitmap(112, 112, Bitmap.Config.ARGB_8888)
            Canvas(crop).drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG))
            out += Found(crop, d)
        }
        return out.sortedByDescending { it.eyes }
    }

    private fun input(b: Bitmap): ByteBuffer {
        val buf = ByteBuffer.allocateDirect(4 * 3 * 112 * 112).order(ByteOrder.nativeOrder())
        val px = IntArray(112 * 112)
        b.getPixels(px, 0, 112, 0, 0, 112, 112)
        if (nchw) {
            for (c in 0 until 3) for (p in px) buf.putFloat(((p shr (16 - 8 * c)) and 255) / 255f)
        } else {
            for (p in px) { buf.putFloat(((p shr 16) and 255) / 255f); buf.putFloat(((p shr 8) and 255) / 255f); buf.putFloat((p and 255) / 255f) }
        }
        buf.rewind()
        return buf
    }

    /** Embeddings for up to two faces per run (the model takes a pair). */
    private fun embed(crops: List<Bitmap>): List<FloatArray> {
        val m = interpreter() ?: return emptyList()
        val out = ArrayList<FloatArray>()
        crops.chunked(2).forEach { pair ->
            val a = pair[0]
            val b = pair.getOrElse(1) { a }
            val res = Array(2) { FloatArray(128) }
            if (m.inputTensorCount >= 2) {
                m.runForMultipleInputsOutputs(arrayOf(input(a), input(b)), mapOf(0 to res))
            } else {
                val one = Array(1) { FloatArray(128) }
                m.run(input(a), one); res[0] = one[0]
                if (pair.size > 1) { m.run(input(b), one); res[1] = one[0].copyOf() }
            }
            out += norm(res[0])
            if (pair.size > 1) out += norm(res[1])
        }
        return out
    }

    private fun norm(v: FloatArray): FloatArray {
        var s = 0f
        for (x in v) s += x * x
        val n = sqrt(s).coerceAtLeast(1e-6f)
        return FloatArray(v.size) { v[it] / n }
    }

    private fun cos(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }

    private fun castEmbedding(c: CastMember): FloatArray? {
        if (castEmb.containsKey(c.id)) return castEmb[c.id]
        val e = runCatching {
            val url = c.photo?.replace("/w185/", "/h632/") ?: return@runCatching null
            val bytes = Net.client.newCall(Request.Builder().url(url).build()).execute().use { it.body?.bytes() } ?: return@runCatching null
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching null
            val face = find(bmp, 3).firstOrNull() ?: return@runCatching null
            embed(listOf(face.crop)).firstOrNull()
        }.getOrNull()
        castEmb[c.id] = e
        return e
    }

    /**
     * Who is in [frame]: each face goes to the cast member it is clearly closest to.
     * [spoken] are words from the subtitles around now (character names lower the bar a bit).
     */
    fun whoIsIn(frame: Bitmap, cast: List<CastMember>, spoken: String): List<SceneActor> {
        val faces = find(frame)
        if (faces.isEmpty()) { Log.i("5broz", "faces: none in frame"); return emptyList() }
        val people = cast.take(18).mapNotNull { c -> castEmbedding(c)?.let { c to it } }
        if (people.isEmpty()) { Log.i("5broz", "faces: no cast photos usable"); return emptyList() }
        val embs = embed(faces.map { it.crop })
        val said = spoken.lowercase()
        val found = LinkedHashMap<String, SceneActor>()
        embs.forEach { e ->
            val scored = people.map { (c, ce) -> c to cos(e, ce) }.sortedByDescending { it.second }
            val (best, s1) = scored.first()
            val s2 = scored.getOrNull(1)?.second ?: 0f
            val named = best.character?.split(' ', '/', '"', '(', ')')?.any { it.length >= 3 && said.contains(it.lowercase()) } == true
            val bar = if (named) 0.28f else 0.36f
            Log.i("5broz", "faces: best=${best.name} ${"%.2f".format(s1)} next=${"%.2f".format(s2)} named=$named")
            if (s1 >= bar && s1 - s2 >= 0.06f && !found.containsKey(best.id)) {
                found[best.id] = SceneActor(best.name, best.character?.takeIf { it.isNotBlank() }, best.photo, s1)
            }
        }
        return found.values.toList()
    }
}
