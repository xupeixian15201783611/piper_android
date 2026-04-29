# Android TTS 性能优化方案

## 当前性能问题分析

基于代码分析，Piper TTS 在 Android 上的性能瓶颈：

### 1. Phonemization 阶段（文本→音素）
- 使用 espeak-ng 进行音素转换
- 需要加载音素数据文件 (~50MB)
- 每次合成都要进行文本处理

### 2. 推理阶段（音素→音频）
- ONNX 模型推理
- 当前使用 `kk_KZ-raya-x_low.onnx` 已是最小模型
- 但仍需要完整的神经网络前向传播

### 3. 内存拷贝开销
- JNI 层使用 `std::vector<float>` 累积所有样本
- 一次性拷贝到 Java `jfloatArray`
- 对于长文本，内存分配和拷贝开销大

## 优化方案对比

| 方案 | 预计加速 | 实现难度 | 风险 |
|------|---------|---------|------|
| 1. Sherpa-onnx | 2-3x | 中 | 低 |
| 2. 模型量化 | 1.5-2x | 低 | 中（音质损失）|
| 3. 流式合成 | 感知加速 | 中 | 低 |
| 4. 缓存音素 | 1.3x | 低 | 低 |
| 5. 云端 API | 10x+ | 低 | 中（网络依赖）|

---

## 方案 1：使用 Sherpa-onnx（最推荐）

Sherpa-onnx 是 k2-fsa 开发的优化 TTS 引擎，专门针对移动端优化：

### 优势
- **流式合成**：边生成边播放，降低感知延迟
- **优化的内存管理**：减少内存拷贝
- **支持 Piper 模型**：可直接使用现有 `.onnx` 模型
- **完整的 Android 支持**：已有 APK 示例和 JNI 绑定
- **支持 NNAPI**：可尝试硬件加速

### 实现步骤

1. **添加 Sherpa-onnx 依赖**

```kotlin
// app/build.gradle.kts
dependencies {
    implementation("com.k2fsa.sherpa.onnx:sherpa-onnx:1.10.0")
}
```

2. **使用 Sherpa-onnx 替代 Piper JNI**

```kotlin
import sherpa.onnx.OnlineTts
import sherpa.onnx.OnlineTtsConfig

class SherpaTTS(private val context: Context) {
    private var tts: OnlineTts? = null
    
    fun init(modelPath: String) {
        val config = OnlineTtsConfig(
            // 使用 Piper 模型
            piper = PiperConfig(
                model = modelPath
            )
        )
        tts = OnlineTts(config)
    }
    
    suspend fun synthesize(text: String): FloatArray {
        return withContext(Dispatchers.IO) {
            val result = tts?.synthesize(text, 1.0f)
            result?.samples ?: floatArrayOf()
        }
    }
}
```

### 项目地址
https://github.com/k2-fsa/sherpa-onnx

---

## 方案 2：模型量化 + 优化

### INT8 量化
将 FP32 模型转换为 INT8，减少计算量：

```python
# 使用 onnxruntime 量化
from onnxruntime.quantization import quantize_dynamic, QuantType

quantize_dynamic(
    "kk_KZ-raya-x_low.onnx",
    "kk_KZ-raya-x_low_int8.onnx",
    weight_type=QuantType.QUInt8
)
```

**注意**：之前测试显示量化后可能更慢，因为量化/反量化开销超过了 INT8 计算收益。

### 优化 ONNX Runtime 配置

```cpp
// 在 JNI 层优化 ONNX Runtime 会话选项
#include <onnxruntime_cxx_api.h>

Ort::SessionOptions session_options;
session_options.SetIntraOpNumThreads(2);  // 减少线程数
session_options.SetGraphOptimizationLevel(GraphOptimizationLevel::ORT_ENABLE_ALL);
session_options.AddConfigEntry("session.inter_op_parallelism", "1");
```

---

## 方案 3：流式合成 + 边生成边播放

修改当前 Piper JNI，支持流式输出：

```cpp
// 添加流式合成接口
JNIEXPORT jfloat JNICALL
Java_com_piper_tts_PiperTTS_nativeSynthesizeNext(JNIEnv* env, jobject thiz) {
    if (g_synth == nullptr) return 0.0f;
    
    piper_audio_chunk chunk;
    int result = piper_synthesize_next(g_synth, &chunk);
    
    if (result == PIPER_DONE) {
        return 0.0f; // 结束标志
    }
    
    // 返回单个样本或少量样本
    return chunk.num_samples > 0 ? chunk.samples[0] : 0.0f;
}
```

Kotlin 端流式播放：

```kotlin
suspend fun synthesizeAndPlayStreaming(text: String) {
    withContext(Dispatchers.IO) {
        // 启动合成
        nativeSynthesizeStart(text)
        
        // 创建 AudioTrack 流式模式
        val audioTrack = AudioTrack.Builder()
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        audioTrack.play()
        
        // 边生成边播放
        while (true) {
            val sample = nativeSynthesizeNext()
            if (sample == 0.0f) break // 结束
            audioTrack.write(floatArrayOf(sample), 0, 1)
        }
    }
}
```

---

## 方案 4：常用文本缓存

对于常用的哈萨克语文句，缓存合成结果：

```kotlin
class TtsCache(private val context: Context) {
    private val cache = mutableMapOf<String, FloatArray>()
    private val cacheFile = File(context.filesDir, "tts_cache.bin")
    
    fun getOrSynthesize(text: String, synthesizeFn: suspend () -> FloatArray): FloatArray {
        // 检查内存缓存
        cache[text]?.let { return it }
        
        // 检查磁盘缓存
        val cachedData = loadFromDisk(text)
        if (cachedData != null) {
            cache[text] = cachedData
            return cachedData
        }
        
        // 合成并缓存
        val audio = synthesizeFn()
        cache[text] = audio
        saveToDisk(text, audio)
        return audio
    }
}
```

---

## 方案 5：云端 API（SpeechGen）

如果本地合成无法满足性能要求，考虑使用在线 API：

### 优势
- **速度快**：服务器端 GPU 加速
- **音质好**：更高质量的模型
- **无需本地模型**：应用体积小

### 缺点
- **需要网络**：离线场景无法使用
- **按量付费**：有使用成本
- **隐私问题**：文本发送到云端

### 实现
您已创建的 `androidOnlineTTS` 项目可直接使用。

---

## 推荐方案

**短期方案（1-2 天）**：
1. 添加常用文本缓存（方案 4）
2. 优化 ONNX Runtime 配置（减少线程数）
3. 使用更小的模型（`x_low` 已是最小）

**中期方案（1 周）**：
1. 迁移到 Sherpa-onnx（方案 1）
2. 实现流式合成播放

**长期方案**：
1. 如果本地合成仍无法满足需求，考虑混合方案：
   - 离线：使用 Piper/Sherpa-onnx
   - 在线：使用 SpeechGen API

---

## 性能测试基准

在测试性能优化前，先建立基准：

```kotlin
// 在 MainActivity 中添加性能测试
fun benchmarkTTS(text: String, iterations: Int = 5) {
    lifecycleScope.launch {
        val times = mutableListOf<Long>()
        
        repeat(iterations) {
            val start = System.currentTimeMillis()
            val audio = piperTTS?.synthesize(text)
            val end = System.currentTimeMillis()
            
            times.add(end - start)
            Log.d("Benchmark", "Iteration $it: ${end - start}ms")
        }
        
        val avgTime = times.average()
        val audioDuration = audio?.samples?.size?.toDouble()?.div(piperTTS?.sampleRate ?: 22050) ?: 0.0
        val rtf = avgTime / 1000.0 / audioDuration
        
        Log.d("Benchmark", "Average: ${avgTime}ms")
        Log.d("Benchmark", "RTF: $rtf (lower is better, <1.0 = real-time)")
    }
}
```

RTF (Real-Time Factor) 解释：
- RTF < 1.0：快于实时（优秀）
- RTF = 1.0：实时
- RTF > 1.0：慢于实时（需要优化）
