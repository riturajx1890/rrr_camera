package com.rrrcamera.app.data.datasource

import android.content.Context
import java.io.FileInputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import org.tensorflow.lite.Interpreter

/**
 * Shared LiteRT model loader, used by every on-device ML feature from here
 * on (segmentation, depth, and later scene detection / night denoise /
 * super-res). LiteRT is Google's TFLite successor (rebranded Sept 2024) —
 * only the Maven artifact changed (com.google.ai.edge.litert:litert); the
 * runtime API is still under the org.tensorflow.lite package for backward
 * compatibility, which is why the import above still says
 * org.tensorflow.lite.Interpreter and not something under
 * com.google.ai.edge.litert — verified against LiteRT's own migration docs,
 * not guessed.
 *
 * Model assets must be listed under android.androidResources.noCompress in
 * app/build.gradle.kts ("tflite") — memory-mapping a compressed asset entry
 * fails, and this loader always memory-maps rather than copying the model
 * into a heap byte array (unnecessary for a 60+MB model like MiDaS).
 */
object MlEngine {

    fun loadInterpreter(context: Context, assetPath: String, numThreads: Int = 4): Interpreter {
        val modelBuffer = loadModelFile(context, assetPath)
        val options = Interpreter.Options().apply {
            setNumThreads(numThreads)
        }
        return Interpreter(modelBuffer, options)
    }

    private fun loadModelFile(context: Context, assetPath: String): MappedByteBuffer {
        val afd = context.assets.openFd(assetPath)
        return afd.use {
            FileInputStream(it.fileDescriptor).use { stream ->
                stream.channel.map(FileChannel.MapMode.READ_ONLY, it.startOffset, it.declaredLength)
            }
        }
    }
}
