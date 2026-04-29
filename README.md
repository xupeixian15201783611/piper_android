# Piper TTS Android

Android wrapper for Piper text-to-speech engine.

## Features

- Text-to-speech using Piper neural network models
- Kotlin API with coroutine support
- Adjustable speech speed and noise parameters
- Support for multiple speaker models

## Project Structure

```
android/
├── app/
│   ├── src/main/
│   │   ├── java/com/piper/tts/
│   │   │   ├── PiperTTS.kt        # Main TTS wrapper class
│   │   │   └── MainActivity.kt    # Demo activity
│   │   ├── jni/
│   │   │   ├── CMakeLists.txt     # Native build config
│   │   │   ├── piper_jni.cpp      # JNI native code
│   │   │   └── include/piper.h    # Piper C API header
│   │   ├── jniLibs/arm64-v8a/
│   │   │   ├── libpiper.so        # Piper library
│   │   │   └── libonnxruntime.so  # ONNX Runtime
│   │   ├── assets/
│   │   │   ├── models/            # Voice models
│   │   │   └── espeak-ng-data/    # eSpeak-NG data
│   │   └── res/                   # Android resources
│   └── build.gradle.kts
└── build.gradle.kts
```

## Usage

### Basic Usage

```kotlin
// Initialize
val piper = PiperTTS(context)
val success = piper.init() // Uses default model

// Synthesize text
val audioData = piper.synthesize("Hello, world!")

// Play audio
val audioTrack = AudioTrack(
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .build(),
    AudioFormat.Builder()
        .setSampleRate(audioData.sampleRate)
        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
        .build(),
    audioData.samples.size * 4,
    AudioTrack.MODE_STATIC,
    AudioManager.AUDIO_SESSION_ID_GENERATE
)
audioTrack.write(audioData.samples, 0, audioData.samples.size)
audioTrack.play()

// Release when done
piper.release()
```

### With Custom Parameters

```kotlin
val audioData = piper.synthesize(
    text = "Welcome to Piper TTS",
    speakerId = 0,           // For multi-speaker models
    lengthScale = 1.0f,      // Speed: 0.5 = faster, 2.0 = slower
    noiseScale = 0.667f,     // Noise scale
    noiseWScale = 0.8f       // Noise W scale
)
```

### Using Custom Model

```kotlin
// Place model files in assets/models/
// Then initialize with model name
piper.init("en_US-lessac-medium.onnx", "en_US-lessac-medium.onnx.json")

// Or with absolute paths (for downloaded models)
piper.initWithPaths(
    modelPath = "/sdcard/models/voice.onnx",
    configPath = "/sdcard/models/voice.onnx.json",
    espeakDataPath = "/sdcard/espeak-ng-data"
)
```

## Building

### Prerequisites

- Android Studio Hedgehog or later
- Android SDK with NDK 28.x
- Gradle 8.2+

### Build Steps

1. Open the project in Android Studio
2. Sync Gradle files
3. Build the APK

### Adding Support for Other ABIs

To build for other architectures (armeabi-v7a, x86_64, x86):

1. Build libpiper for the target ABI:
   ```bash
   cd libpiper
   ./build-android.sh armeabi-v7a
   ```

2. Copy the libraries:
   ```bash
   cp build-android-armeabi-v7a/libpiper.so ../android/app/src/main/jniLibs/armeabi-v7a/
   cp lib/onnxruntime-android-1.22.0/jni/armeabi-v7a/libonnxruntime.so ../android/app/src/main/jniLibs/armeabi-v7a/
   ```

3. Update `build.gradle.kts`:
   ```kotlin
   ndk {
       abiFilters += listOf("arm64-v8a", "armeabi-v7a")
   }
   ```

## Voice Models

Piper supports multiple voice models. Download from:
https://huggingface.co/rhasspy/piper-voices

Place model files in `assets/models/`:
- `voice.onnx` - The model file
- `voice.onnx.json` - The config file

## License

This project is licensed under GPL-3.0 (matching the Piper license).
