#include <jni.h>
#include <string>
#include <fstream>
#include <vector>
#include <android/log.h>
#include "include/piper.h"

#define LOG_TAG "PiperJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

// Global synthesizer instance
static piper_synthesizer* g_synth = nullptr;

extern "C" {

/**
 * Initialize the Piper TTS synthesizer
 * @param modelPath Path to the ONNX model file
 * @param configPath Path to the model config JSON file
 * @param espeakDataPath Path to espeak-ng-data directory
 * @return 0 on success, -1 on failure
 */
JNIEXPORT jint JNICALL
Java_com_piper_tts_PiperTTS_nativeInit(
    JNIEnv* env,
    jobject thiz,
    jstring modelPath,
    jstring configPath,
    jstring espeakDataPath
) {
    LOGI("nativeInit: Starting initialization");

    if (g_synth != nullptr) {
        LOGI("Synthesizer already initialized, freeing previous instance");
        piper_free(g_synth);
        g_synth = nullptr;
    }

    const char* model_path = env->GetStringUTFChars(modelPath, nullptr);
    const char* config_path = env->GetStringUTFChars(configPath, nullptr);
    const char* espeak_data_path = env->GetStringUTFChars(espeakDataPath, nullptr);

    LOGI("Initializing Piper TTS with model: %s", model_path);
    LOGI("Config: %s", config_path);
    LOGI("Espeak data: %s", espeak_data_path);

    // Check if files exist
    FILE* f = fopen(model_path, "rb");
    if (f) {
        fclose(f);
        LOGI("Model file exists");
    } else {
        LOGE("Model file does not exist or cannot be opened");
    }

    f = fopen(config_path, "rb");
    if (f) {
        fclose(f);
        LOGI("Config file exists");
    } else {
        LOGE("Config file does not exist or cannot be opened");
    }

    std::string phondata_path = std::string(espeak_data_path) + "/phondata";
    f = fopen(phondata_path.c_str(), "rb");
    if (f) {
        fclose(f);
        LOGI("phondata file exists");
    } else {
        LOGE("phondata file does not exist: %s", phondata_path.c_str());
    }

    LOGI("About to call piper_create...");
    g_synth = piper_create(model_path, config_path, espeak_data_path);
    LOGI("piper_create returned: %p", (void*)g_synth);

    if (g_synth == nullptr) {
        LOGE("Failed to create Piper synthesizer");
        return -1;
    }
    LOGI("Piper TTS initialized successfully");
    env->ReleaseStringUTFChars(modelPath, model_path);
    env->ReleaseStringUTFChars(configPath, config_path);
    env->ReleaseStringUTFChars(espeakDataPath, espeak_data_path);
    return 0;
}

/**
 * Synthesize text to audio
 * @param text Text to synthesize
 * @param speakerId Speaker ID for multi-speaker models (0 for single speaker)
 * @param lengthScale Speed multiplier (1.0 = normal, 0.5 = faster, 2.0 = slower)
 * @param noiseScale Noise scale (default 0.667 for single speaker)
 * @param noiseWScale Noise W scale (default 0.8)
 * @return Float array of audio samples, or null on failure
 */
JNIEXPORT jfloatArray JNICALL
Java_com_piper_tts_PiperTTS_nativeSynthesize(
    JNIEnv* env,
    jobject thiz,
    jstring text,
    jint speakerId,
    jfloat lengthScale,
    jfloat noiseScale,
    jfloat noiseWScale
) {
    if (g_synth == nullptr) {
        LOGE("Synthesizer not initialized");
        return nullptr;
    }

    const char* text_cstr = env->GetStringUTFChars(text, nullptr);
    LOGI("Synthesizing: %s", text_cstr);

    // Set synthesis options
    piper_synthesize_options options = piper_default_synthesize_options(g_synth);
    options.speaker_id = speakerId;
    options.length_scale = lengthScale;
    options.noise_scale = noiseScale;
    options.noise_w_scale = noiseWScale;

    // Start synthesis
    int result = piper_synthesize_start(g_synth, text_cstr, &options);
    env->ReleaseStringUTFChars(text, text_cstr);

    if (result != PIPER_OK) {
        LOGE("Failed to start synthesis: %d", result);
        return nullptr;
    }

    // Collect all audio samples
    std::vector<float> allSamples;
    piper_audio_chunk chunk;

    while (true) {
        result = piper_synthesize_next(g_synth, &chunk);
        if (result == PIPER_DONE) {
            break;
        }
        if (result != PIPER_OK) {
            LOGE("Synthesis error: %d", result);
            return nullptr;
        }

        // Append samples
        if (chunk.samples != nullptr && chunk.num_samples > 0) {
            allSamples.insert(allSamples.end(), chunk.samples, chunk.samples + chunk.num_samples);
        }
    }

    LOGI("Synthesis complete: %zu samples, sample rate: %d", allSamples.size(), chunk.sample_rate);

    // Create Java float array
    jfloatArray resultArray = env->NewFloatArray(allSamples.size());
    if (resultArray == nullptr) {
        LOGE("Failed to create float array");
        return nullptr;
    }

    env->SetFloatArrayRegion(resultArray, 0, allSamples.size(), allSamples.data());

    return resultArray;
}

/**
 * Get the sample rate of the current model
 * @return Sample rate in Hz
 */
JNIEXPORT jint JNICALL
Java_com_piper_tts_PiperTTS_nativeGetSampleRate(
    JNIEnv* env,
    jobject thiz
) {
    if (g_synth == nullptr) {
        LOGE("Synthesizer not initialized");
        return 22050; // Default sample rate
    }

    // Create a dummy synthesis to get sample rate
    piper_synthesize_options options = piper_default_synthesize_options(g_synth);
    piper_synthesize_start(g_synth, "", &options);

    piper_audio_chunk chunk;
    piper_synthesize_next(g_synth, &chunk);

    return chunk.sample_rate;
}

/**
 * Release the synthesizer resources
 */
JNIEXPORT void JNICALL
Java_com_piper_tts_PiperTTS_nativeRelease(
    JNIEnv* env,
    jobject thiz
) {
    if (g_synth != nullptr) {
        LOGI("Releasing Piper synthesizer");
        piper_free(g_synth);
        g_synth = nullptr;
    }
}

/**
 * Check if the synthesizer is initialized
 * @return true if initialized
 */
JNIEXPORT jboolean JNICALL
Java_com_piper_tts_PiperTTS_nativeIsInitialized(
    JNIEnv* env,
    jobject thiz
) {
    return g_synth != nullptr;
}

} // extern "C"
