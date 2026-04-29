package com.piper.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.piper.tts.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var piperTTS: PiperTTS? = null
    private var audioTrack: AudioTrack? = null

    companion object {
        private const val TAG = "MainActivity"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupUI()
        initPiper()
    }

    private fun setupUI() {
        binding.btnSpeak.setOnClickListener {
            val text = binding.etText.text.toString()
            if (text.isNotBlank()) {
                speakText(text, autoSave = false) // 默认不保存
            }
        }

        binding.btnSave.setOnClickListener {
            val text = binding.etText.text.toString()
            if (text.isNotBlank()) {
                speakText(text, autoSave = true) // 保存文件
            }
        }

        binding.btnStop.setOnClickListener {
            stopPlayback()
        }

        // Speed slider
        binding.sliderSpeed.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                updateSpeedLabel(value)
            }
        }
        updateSpeedLabel(binding.sliderSpeed.value)

        // Noise slider
        binding.sliderNoise.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                updateNoiseLabel(value)
            }
        }
        updateNoiseLabel(binding.sliderNoise.value)
    }

    private fun updateSpeedLabel(value: Float) {
        val speedText = if (value < 1f) {
            String.format("%.1fx (faster)", value)
        } else if (value > 1f) {
            String.format("%.1fx (slower)", value)
        } else {
            "1.0x (normal)"
        }
        binding.tvSpeedLabel.text = "Speed: $speedText"
    }

    private fun updateNoiseLabel(value: Float) {
        binding.tvNoiseLabel.text = String.format("Noise: %.2f", value)
    }

    private fun initPiper() {
        lifecycleScope.launch (Dispatchers.IO){
            try {
                updateStatus("Initializing Piper TTS...")
                binding.btnSpeak.isEnabled = false

                piperTTS = PiperTTS(this@MainActivity)
                val success = piperTTS!!.init()

                if (success) {
                    runOnUiThread {
                        updateStatus("Ready! Sample rate: ${piperTTS!!.sampleRate} Hz")
                        binding.btnSpeak.isEnabled = true
                    }
                } else {
                    updateStatus("Failed to initialize Piper TTS")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error initPiper", e)
            }
        }




    }

    private fun speakText(text: String, autoSave: Boolean = false) {
        lifecycleScope.launch {
            try {
                updateStatus("Synthesizing...")
                Log.e(TAG, "Synthesizing... start" )
                binding.btnSpeak.isEnabled = false

                val lengthScale = binding.sliderSpeed.value
                val noiseScale = binding.sliderNoise.value

                val audioData = piperTTS?.synthesizeToAudioData(
                    text = text,
                    lengthScale = lengthScale,
                    noiseScale = noiseScale
                )
                Log.e(TAG, "Synthesizing... end" )
                if (audioData != null) {
                    // Debug: check audio data statistics
                    val min = audioData.samples.min()
                    val max = audioData.samples.max()
                    val avg = audioData.samples.average()
                    Log.d(TAG, "Audio data: samples=${audioData.samples.size}, sampleRate=${audioData.sampleRate}, min=$min, max=$max, avg=$avg")

                    updateStatus("Playing audio (${audioData.durationSeconds.toFixed(1)}s)")
                    playAudio(audioData)

                    // 只在需要时保存音频文件
                    if (autoSave) {
                        saveAudioToFile(audioData, text)
                    }
                } else {
                    updateStatus("Synthesis failed")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error speaking text", e)
                updateStatus("Error: ${e.message}")
            } finally {
                binding.btnSpeak.isEnabled = true
            }
        }
    }

    private fun playAudio(audioData: PiperTTS.AudioData) {
        // Release previous AudioTrack
        audioTrack?.release()

        // Debug: log AudioTrack configuration
        Log.d(TAG, "AudioTrack config: sampleRate=${audioData.sampleRate}, size=${audioData.samples.size}")

        // For MODE_STATIC, buffer size should be at least the data size
        val bufferSize = audioData.samples.size * 4 // 4 bytes per float
        Log.d(TAG, "AudioTrack buffer size: $bufferSize")

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(audioData.sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        audioTrack?.let { track ->
            val written = track.write(audioData.samples, 0, audioData.samples.size, AudioTrack.WRITE_BLOCKING)
            Log.d(TAG, "AudioTrack write: $written samples (expected ${audioData.samples.size})")
            track.play()
        }
    }

    private fun stopPlayback() {
        audioTrack?.let {
            it.stop()
            it.release()
        }
        audioTrack = null
        updateStatus("Stopped")
    }

    private fun updateStatus(status: String) {
        lifecycleScope.launch ( ){
            binding.tvStatus.text = status
            Log.d(TAG, status)
        }
    }

    /**
     * 保存音频数据到 PCM 文件
     * @param audioData 音频数据
     * @param text 用于生成文件名的文本
     */
    private fun saveAudioToFile(audioData: PiperTTS.AudioData, text: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                // 获取外部存储目录
                val externalDir = getExternalFilesDir(null)
                if (externalDir == null) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "无法访问外部存储", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                // 创建音频目录
                val audioDir = File(externalDir, "audio")
                if (!audioDir.exists()) {
                    audioDir.mkdirs()
                }

                // 生成文件名 (使用时间戳 + 文本摘要)
                val timestamp = System.currentTimeMillis()
                val textSummary = text.replace(Regex("[^a-zA-Z0-9\\u4e00-\\u9fa5]"), "_")
                    .take(30) // 限制文件名长度
                val fileName = "tts_${timestamp}_${textSummary}.pcm"
                val outputFile = File(audioDir, fileName)

                // 保存文件 (增益 2.0 倍，增加音量)
                val success = audioData.saveToPcmFile(outputFile.absolutePath, gain = 2.0f)

                withContext(Dispatchers.Main) {
                    if (success) {
                        val msg = "音频已保存：${outputFile.absolutePath}"
                        Log.i(TAG, msg)
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(this@MainActivity, "保存音频失败", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error saving audio file", e)
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "保存出错：${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        audioTrack?.release()
        piperTTS?.release()
    }
}

// Extension function
private fun Float.toFixed(digits: Int): String = String.format("%.${digits}f", this)
