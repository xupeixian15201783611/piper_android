package com.piper.tts

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Piper TTS Engine for Android
 *
 * A text-to-speech engine using Piper neural network models.
 *
 * Usage:
 * ```kotlin
 * val piper = PiperTTS(context)
 * piper.init() // Initialize with default model
 * val audioData = piper.synthesize("Hello, world!")
 * // Play audioData using AudioTrack
 * piper.release()
 * ```
 */
class PiperTTS(private val context: Context) {

    companion object {
        private const val TAG = "PiperTTS"

        // Default model files (included in assets)
//        private const val DEFAULT_MODEL_NAME = "en_US-lessac-medium.onnx"
//        private const val DEFAULT_CONFIG_NAME = "en_US-lessac-medium.onnx.json"

        private const val DEFAULT_MODEL_NAME = "kk_KZ-raya-x_low.onnx"
        private const val DEFAULT_CONFIG_NAME = "kk_KZ-raya-x_low.onnx.json"

//        private const val DEFAULT_MODEL_NAME = "kk_KZ-iseke-x_low.onnx"
//        private const val DEFAULT_CONFIG_NAME = "kk_KZ-iseke-x_low.onnx.json"

        private const val ESPEAK_DATA_DIR = "espeak-ng-data"

        // Load native library
        init {
            try {
                System.loadLibrary("c++_shared")
                System.loadLibrary("onnxruntime")
                System.loadLibrary("piper")
                System.loadLibrary("piperttsjni")
                Log.i(TAG, "Native libraries loaded successfully")
            } catch (e: UnsatisfiedLinkError) {
                Log.e(TAG, "Failed to load native libraries", e)
            }
        }
    }

    // Native methods
    private external fun nativeInit(
        modelPath: String,
        configPath: String,
        espeakDataPath: String
    ): Int

    private external fun nativeSynthesize(
        text: String,
        speakerId: Int,
        lengthScale: Float,
        noiseScale: Float,
        noiseWScale: Float
    ): FloatArray?

    private external fun nativeGetSampleRate(): Int

    private external fun nativeRelease()

    private external fun nativeIsInitialized(): Boolean

    // Properties
    var isInitialized: Boolean = false
        private set

    var sampleRate: Int = 22050
        private set

    /**
     * Initialize the TTS engine with the default model
     * @return true if initialization was successful
     */
    suspend fun init(): Boolean {
        return init(DEFAULT_MODEL_NAME, DEFAULT_CONFIG_NAME)
    }

    /**
     * Initialize the TTS engine with a specific model
     * @param modelFileName Name of the ONNX model file in assets/models/
     * @param configFileName Name of the config JSON file in assets/models/
     * @return true if initialization was successful
     */
    suspend fun init(modelFileName: String, configFileName: String): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                // Copy assets to internal storage
                val modelFile = copyAssetToInternalStorage("models/$modelFileName", modelFileName)
                val configFile = copyAssetToInternalStorage("models/$configFileName", configFileName)
                val espeakDataDir = copyEspeakDataToInternalStorage()

                // Initialize native synthesizer
                val result = nativeInit(
                    modelFile.absolutePath,
                    configFile.absolutePath,
                    espeakDataDir.absolutePath
                )

                if (result == 0) {
                    isInitialized = true
                    sampleRate = nativeGetSampleRate()
                    Log.i(TAG, "Piper TTS initialized. Sample rate: $sampleRate")
                    true
                } else {
                    Log.e(TAG, "Failed to initialize Piper TTS: $result")
                    false
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error initializing Piper TTS", e)
                false
            }
        }
    }

    /**
     * Initialize with custom model paths (files already on device)
     * @param modelPath Absolute path to the ONNX model file
     * @param configPath Absolute path to the config JSON file
     * @param espeakDataPath Absolute path to espeak-ng-data directory
     * @return true if initialization was successful
     */
    fun initWithPaths(modelPath: String, configPath: String, espeakDataPath: String): Boolean {
        val result = nativeInit(modelPath, configPath, espeakDataPath)
        if (result == 0) {
            isInitialized = true
            sampleRate = nativeGetSampleRate()
            Log.i(TAG, "Piper TTS initialized with custom paths. Sample rate: $sampleRate")
            return true
        }
        Log.e(TAG, "Failed to initialize Piper TTS: $result")
        return false
    }

    /**
     * Synthesize text to audio
     *
     * @param text Text to synthesize
     * @param speakerId Speaker ID for multi-speaker models (default: 0)
     * @param lengthScale Speed multiplier (default: 1.0, 0.5 = faster, 2.0 = slower)
     * @param noiseScale Noise scale (default: 0.667 for single speaker models)
     * @param noiseWScale Noise W scale (default: 0.8)
     * @return Float array of audio samples, or null on failure
     */
    suspend fun synthesize(
        text: String,
        speakerId: Int = 0,
        lengthScale: Float = 1.0f,
        noiseScale: Float = 0.667f,
        noiseWScale: Float = 0.8f
    ): FloatArray? {
        if (!isInitialized) {
            Log.e(TAG, "Synthesizer not initialized")
            return null
        }

        return withContext(Dispatchers.IO) {
            try {
                nativeSynthesize(text, speakerId, lengthScale, noiseScale, noiseWScale)
            } catch (e: Exception) {
                Log.e(TAG, "Error during synthesis", e)
                null
            }
        }
    }

    /**
     * Synthesize text and return AudioData with metadata
     */
    suspend fun synthesizeToAudioData(
        text: String,
        speakerId: Int = 0,
        lengthScale: Float = 1.0f,
        noiseScale: Float = 0.667f,
        noiseWScale: Float = 0.8f
    ): AudioData? {
        val samples = synthesize(text, speakerId, lengthScale, noiseScale, noiseWScale)
        return samples?.let {
            AudioData(
                samples = it,
                sampleRate = sampleRate
            )
        }
    }

    /**
     * Release resources
     */
    fun release() {
        if (isInitialized) {
            nativeRelease()
            isInitialized = false
            Log.i(TAG, "Piper TTS released")
        }
    }

    // Helper methods for copying assets

    private fun copyAssetToInternalStorage(assetPath: String, fileName: String): File {
        val outFile = File(context.filesDir, fileName)
        if (!outFile.exists()) {
            context.assets.open(assetPath).use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
            Log.d(TAG, "Copied asset: $assetPath -> ${outFile.absolutePath}")
        }
        return outFile
    }

    private fun copyEspeakDataToInternalStorage(): File {
        val espeakDir = File(context.filesDir, ESPEAK_DATA_DIR)
        // Always delete and recopy to ensure all files are present
        if (espeakDir.exists()) {
            deleteRecursively(espeakDir)
        }
        espeakDir.mkdirs()
        copyAssetFolder("espeak-ng-data", espeakDir)
        Log.d(TAG, "Copied espeak-ng-data to ${espeakDir.absolutePath}")

        // Verify phondata exists
        val phondataFile = File(espeakDir, "phondata")
        Log.d(TAG, "phondata exists: ${phondataFile.exists()}, path: ${phondataFile.absolutePath}")

        return espeakDir
    }

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) {
            file.listFiles()?.forEach { deleteRecursively(it) }
        }
        file.delete()
    }

    private fun copyAssetFolder(assetPath: String, destDir: File) {
        val assetManager = context.assets
        val files = assetManager.list(assetPath) ?: return

        for (file in files) {
            val srcPath = "$assetPath/$file"
            val destFile = File(destDir, file)

            // Check if it's a subdirectory
            val subFiles = assetManager.list(srcPath)
            if (!subFiles.isNullOrEmpty()) {
                destFile.mkdirs()
                copyAssetFolder(srcPath, destFile)
            } else {
                if (!destFile.exists()) {
                    assetManager.open(srcPath).use { input ->
                        FileOutputStream(destFile).use { output ->
                            input.copyTo(output)
                        }
                    }
                }
            }
        }
    }

    /**
     * Data class representing synthesized audio
     */
    data class AudioData(
        val samples: FloatArray,
        val sampleRate: Int
    ) {
        val durationMs: Long
            get() = (samples.size.toFloat() / sampleRate * 1000).toLong()

        val durationSeconds: Float
            get() = samples.size.toFloat() / sampleRate
    }
}

/**
 * 将 FloatArray 音频数据保存为 PCM 文件 (16-bit PCM, 小端序)
 * 16-bit PCM 兼容性更好，大多数播放器都能正确播放
 * @param filePath 输出文件的完整路径
 * @param gain 增益倍数，默认 1.0，2.0 表示音量放大 2 倍 (默认值：1.0)
 * @return 如果保存成功返回 true，否则返回 false
 */
fun PiperTTS.AudioData.saveToPcmFile(filePath: String, gain: Float = 3.0f): Boolean {
    return try {
        FileOutputStream(filePath).use { outputStream ->
            // 将 FloatArray (-1.0 to 1.0) 转换为 16-bit PCM，并应用增益
            val shortBuffer = ShortArray(samples.size)
            for (i in samples.indices) {
                // 应用增益并限制在有效范围内
                val sample = (samples[i] * gain).coerceIn(-1.0f, 1.0f)
                shortBuffer[i] = (sample * Short.MAX_VALUE).toInt().toShort()
            }

            // 写入 16-bit PCM 数据 (小端序)
            val byteBuffer = ByteBuffer.allocate(shortBuffer.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            byteBuffer.asShortBuffer().put(shortBuffer)
            outputStream.write(byteBuffer.array())
        }
        Log.i("AudioSave", "PCM file saved successfully: $filePath (16-bit PCM, gain=$gain)")
        true
    } catch (e: Exception) {
        Log.e("AudioSave", "Failed to save PCM file: $filePath", e)
        false
    }
}
