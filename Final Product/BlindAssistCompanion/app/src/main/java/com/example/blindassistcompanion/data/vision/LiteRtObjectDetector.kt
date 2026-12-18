package com.example.blindassistcompanion.data.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import com.example.blindassistcompanion.domain.vision.LocalObjectDetector
import com.example.blindassistcompanion.domain.vision.ObjectDetectionResult
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.Tensor
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.util.zip.ZipFile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * On-device LiteRT (16KB page-size compatible) object detector.
 * Prefers user-supplied YOLOv8n INT8 in app storage when present, otherwise runs bundled
 * official Apache-2.0 EfficientDet-Lite0 INT8 from assets/models/efficientdet_lite0_int8.tflite.
 */
@Singleton
class LiteRtObjectDetector @Inject constructor(
    @ApplicationContext private val context: Context
) : LocalObjectDetector {

    companion object {
        private const val TAG = "NeuroEdgeObjectDetect"
        private const val BUNDLED_ASSET_PATH = "models/efficientdet_lite0_int8.tflite"
        private const val OPTIONAL_YOLO_REL_PATH = "vision_models/yolov8n_int8.tflite"
        private const val NUM_THREADS = 4

        val COCO_90_FALLBACK_LABELS = listOf(
            "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat",
            "traffic light", "fire hydrant", "???", "stop sign", "parking meter", "bench", "bird",
            "cat", "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "???",
            "backpack", "umbrella", "???", "???", "handbag", "tie", "suitcase", "frisbee", "skis",
            "snowboard", "sports ball", "kite", "baseball bat", "baseball glove", "skateboard",
            "surfboard", "tennis racket", "bottle", "???", "wine glass", "cup", "fork", "knife",
            "spoon", "bowl", "banana", "apple", "sandwich", "orange", "broccoli", "carrot",
            "hot dog", "pizza", "donut", "cake", "chair", "couch", "potted plant", "bed", "???",
            "dining table", "???", "???", "toilet", "???", "tv", "laptop", "mouse", "remote",
            "keyboard", "cell phone", "microwave", "oven", "toaster", "sink", "refrigerator",
            "???", "book", "clock", "vase", "scissors", "teddy bear", "hair drier", "toothbrush"
        )
    }

    private val lock = Any()
    private var interpreter: Interpreter? = null
    private var labels: List<String> = COCO_90_FALLBACK_LABELS
    private var modelDisplayName: String? = null
    private var inputHeight: Int = 320
    private var inputWidth: Int = 320
    private var inputDataType: DataType = DataType.UINT8
    private var quantSummary: String = "uninitialized"

    override val isLoaded: Boolean
        get() = interpreter != null

    override val loadedModelName: String?
        get() = modelDisplayName

    override fun ensureInitialized(): Result<Unit> = synchronized(lock) {
        if (interpreter != null) return Result.success(Unit)
        return try {
            val yoloFile = File(context.filesDir, OPTIONAL_YOLO_REL_PATH)
            val modelBuffer: MappedByteBuffer
            val resolvedName: String
            val extractedLabels: List<String>?

            if (yoloFile.exists() && yoloFile.length() > 1_000_000L) {
                modelBuffer = mapFile(yoloFile)
                resolvedName = yoloFile.name
                extractedLabels = readEmbeddedZipLabelsFromFile(yoloFile)
            } else {
                modelBuffer = mapAsset(BUNDLED_ASSET_PATH)
                resolvedName = "efficientdet_lite0_int8.tflite"
                extractedLabels = readEmbeddedZipLabelsFromAsset(BUNDLED_ASSET_PATH)
            }

            val options = Interpreter.Options().apply {
                setNumThreads(NUM_THREADS)
            }
            val interp = Interpreter(modelBuffer, options)

            val inTensor = interp.getInputTensor(0)
            val inShape = inTensor.shape() // Expected [1, H, W, 3]
            inputHeight = inShape.getOrElse(1) { 320 }
            inputWidth = inShape.getOrElse(2) { 320 }
            inputDataType = inTensor.dataType()
            val q = inTensor.quantizationParams()
            quantSummary = "${inputDataType.name} (scale=${q.scale}, zp=${q.zeroPoint}, outputs=${interp.outputTensorCount})"

            interpreter = interp
            labels = extractedLabels ?: COCO_90_FALLBACK_LABELS
            modelDisplayName = resolvedName
            Log.d(TAG, "Initialized $resolvedName input=${inputWidth}x${inputHeight} $quantSummary labels=${labels.size}")
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed initializing object detector: ${t.localizedMessage}", t)
            Result.failure(t)
        }
    }

    override fun detectObjects(imageBytes: ByteArray): Result<ObjectDetectionResult> = synchronized(lock) {
        val initRes = ensureInitialized()
        if (initRes.isFailure) {
            return Result.failure(initRes.exceptionOrNull() ?: IllegalStateException("Detector init failed"))
        }
        val interp = interpreter
            ?: return Result.failure(IllegalStateException("Detector interpreter null"))
        if (imageBytes.isEmpty()) {
            return Result.failure(IllegalArgumentException("Empty image bytes"))
        }

        return try {
            val startNs = System.nanoTime()
            val bitmap = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)
                ?: return Result.failure(IllegalArgumentException("Unable to decode image for detection"))

            val letterbox = LetterboxTransform.compute(bitmap.width, bitmap.height, inputWidth)
            val resized = Bitmap.createBitmap(inputWidth, inputHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(resized)
            canvas.drawColor(Color.rgb(114, 114, 114))
            val dstW = (bitmap.width * letterbox.scale).toInt().coerceAtLeast(1)
            val dstH = (bitmap.height * letterbox.scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(bitmap, dstW, dstH, true)
            canvas.drawBitmap(scaled, letterbox.padX, letterbox.padY, null)
            scaled.recycle()
            bitmap.recycle()

            val inputBuffer = bitmapToInputBuffer(resized, interp.getInputTensor(0))
            resized.recycle()

            val outputCount = interp.outputTensorCount
            val objects = if (outputCount >= 4) {
                runSsdOutputs(interp, inputBuffer, letterbox)
            } else {
                runYoloSingleOutput(interp, inputBuffer, letterbox)
            }
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            Log.d(TAG, "Detected ${objects.size} object(s) in ${elapsedMs}ms [$modelDisplayName]")
            Result.success(
                ObjectDetectionResult(
                    objects = objects,
                    latencyMs = elapsedMs,
                    modelName = modelDisplayName ?: "unknown",
                    inputWidth = inputWidth,
                    inputHeight = inputHeight,
                    quantizationSummary = quantSummary
                )
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Detection inference error: ${t.localizedMessage}", t)
            Result.failure(t)
        }
    }

    override fun unload() {
        synchronized(lock) {
            runCatching { interpreter?.close() }
            interpreter = null
            modelDisplayName = null
            Log.d(TAG, "Unloaded LiteRT object detector interpreter.")
        }
    }

    private fun runSsdOutputs(
        interp: Interpreter,
        inputBuffer: ByteBuffer,
        letterbox: LetterboxTransform
    ): List<com.example.blindassistcompanion.domain.vision.DetectedObject> {
        val locShape = interp.getOutputTensor(0).shape() // [1, N, 4]
        val n = locShape.getOrElse(1) { 25 }
        val locations = Array(1) { Array(n) { FloatArray(4) } }
        val classes = Array(1) { FloatArray(n) }
        val scores = Array(1) { FloatArray(n) }
        val countArr = FloatArray(1)

        val outputs = hashMapOf<Int, Any>(
            0 to locations,
            1 to classes,
            2 to scores,
            3 to countArr
        )
        interp.runForMultipleInputsOutputs(arrayOf(inputBuffer), outputs)

        val flatLocations = FloatArray(n * 4)
        for (i in 0 until n) {
            flatLocations[i * 4] = locations[0][i][0]
            flatLocations[i * 4 + 1] = locations[0][i][1]
            flatLocations[i * 4 + 2] = locations[0][i][2]
            flatLocations[i * 4 + 3] = locations[0][i][3]
        }
        return ObjectDetectionPostProcessor.parseSsdDetections(
            locations = flatLocations,
            classes = classes[0],
            scores = scores[0],
            count = countArr[0].toInt(),
            labels = labels,
            letterbox = letterbox
        )
    }

    private fun runYoloSingleOutput(
        interp: Interpreter,
        inputBuffer: ByteBuffer,
        letterbox: LetterboxTransform
    ): List<com.example.blindassistcompanion.domain.vision.DetectedObject> {
        val outTensor = interp.getOutputTensor(0)
        val outShape = outTensor.shape() // [1, 84, 8400] or [1, 8400, 84]
        val dim1 = outShape.getOrElse(1) { 84 }
        val dim2 = outShape.getOrElse(2) { 8400 }
        val outDataType = outTensor.dataType()
        val outQuant = outTensor.quantizationParams()

        val flatFloats = FloatArray(dim1 * dim2)
        when (outDataType) {
            DataType.FLOAT32 -> {
                val arr = Array(1) { Array(dim1) { FloatArray(dim2) } }
                interp.run(inputBuffer, arr)
                for (i in 0 until dim1) {
                    System.arraycopy(arr[0][i], 0, flatFloats, i * dim2, dim2)
                }
            }
            DataType.INT8 -> {
                val arr = Array(1) { Array(dim1) { ByteArray(dim2) } }
                interp.run(inputBuffer, arr)
                for (i in 0 until dim1) {
                    for (j in 0 until dim2) {
                        flatFloats[i * dim2 + j] = (arr[0][i][j].toInt() - outQuant.zeroPoint) * outQuant.scale
                    }
                }
            }
            DataType.UINT8 -> {
                val arr = Array(1) { Array(dim1) { ByteArray(dim2) } }
                interp.run(inputBuffer, arr)
                for (i in 0 until dim1) {
                    for (j in 0 until dim2) {
                        val u = arr[0][i][j].toInt() and 0xFF
                        flatFloats[i * dim2 + j] = (u - outQuant.zeroPoint) * outQuant.scale
                    }
                }
            }
            else -> throw IllegalStateException("Unsupported YOLO output tensor type: $outDataType")
        }

        val channelsFirst = dim1 < dim2
        val numChannels = if (channelsFirst) dim1 else dim2
        val numAnchors = if (channelsFirst) dim2 else dim1
        return ObjectDetectionPostProcessor.parseYoloDetections(
            output = flatFloats,
            numChannels = numChannels,
            numAnchors = numAnchors,
            channelsFirst = channelsFirst,
            labels = labels,
            letterbox = letterbox
        )
    }

    private fun bitmapToInputBuffer(
        bitmap: Bitmap,
        inTensor: Tensor
    ): ByteBuffer {
        val pixels = IntArray(inputWidth * inputHeight)
        bitmap.getPixels(pixels, 0, inputWidth, 0, 0, inputWidth, inputHeight)
        val q = inTensor.quantizationParams()
        val type = inTensor.dataType()

        val bytesPerChannel = if (type == DataType.FLOAT32) 4 else 1
        val buf = ByteBuffer.allocateDirect(inputWidth * inputHeight * 3 * bytesPerChannel)
            .order(ByteOrder.nativeOrder())

        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            when (type) {
                DataType.UINT8 -> {
                    buf.put(r.toByte())
                    buf.put(g.toByte())
                    buf.put(b.toByte())
                }
                DataType.INT8 -> {
                    val scale = if (q.scale > 0f) q.scale else (1f / 255f)
                    buf.put((((r / 255f) / scale + q.zeroPoint).toInt().coerceIn(-128, 127)).toByte())
                    buf.put((((g / 255f) / scale + q.zeroPoint).toInt().coerceIn(-128, 127)).toByte())
                    buf.put((((b / 255f) / scale + q.zeroPoint).toInt().coerceIn(-128, 127)).toByte())
                }
                DataType.FLOAT32 -> {
                    buf.putFloat(r / 255f)
                    buf.putFloat(g / 255f)
                    buf.putFloat(b / 255f)
                }
                else -> throw IllegalStateException("Unsupported detector input tensor type: $type")
            }
        }
        buf.rewind()
        return buf
    }

    private fun mapAsset(assetPath: String): MappedByteBuffer {
        val fd = context.assets.openFd(assetPath)
        FileInputStream(fd.fileDescriptor).use { fis ->
            return fis.channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
    }

    private fun mapFile(file: File): MappedByteBuffer {
        FileInputStream(file).use { fis ->
            return fis.channel.map(FileChannel.MapMode.READ_ONLY, 0L, file.length())
        }
    }

    private fun readEmbeddedZipLabelsFromAsset(assetPath: String): List<String>? {
        return runCatching {
            val tmp = File(context.cacheDir, "tmp_labels_extract.tflite")
            context.assets.open(assetPath).use { input ->
                tmp.outputStream().use { out -> input.copyTo(out) }
            }
            readEmbeddedZipLabelsFromFile(tmp).also { tmp.delete() }
        }.getOrNull()
    }

    private fun readEmbeddedZipLabelsFromFile(file: File): List<String>? {
        return runCatching {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("labels.txt") ?: return@use null
                zip.getInputStream(entry).bufferedReader().readLines()
            }
        }.getOrNull()
    }
}
