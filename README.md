# 声记

基于 [TinyASR](https://github.com/dkaraush/tinyasr) 的 Android 离线语音转文字应用。识别全程在手机本地完成，只有下载额外语言包时才需要联网。

## 功能

- **实时录音转写**：边说边出字，停顿和结束时自动精修，带标点和自动分段。支持暂停和后台录音。
- **音视频文件转写**：导入音频或视频，或从其他应用分享过来。边解码边识别，长文件也不会占满内存。
- **字幕与导出**：导出 SRT、VTT、LRC 和 TXT，可调整每条字幕长度。支持回放、点按跳转和修改文字。
- **离线语音输入法**：在任意输入框里用语音打字，说完自动停止。
- **悬浮实时字幕**：识别手机内部播放的声音（Android 10+）或麦克风声音，字幕窗可拖动。
- **多语言**：内置简体和繁体中文，其余 36 个语言包按需下载或手动导入。支持自动识别语言。
- **专有名词提示**：在设置中填入中文或英文的人名、品牌名等，提高这些词的识别准确率。

## 构建

需要 JDK 17+、Android SDK 35、Android NDK（r27 或更新）、Rust（rustup）以及 bash、curl。

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleRelease
# 输出：app/build/outputs/apk/release/app-release.apk
```

首次构建会自动下载内置模型（`scripts/fetch-models.sh`）并编译 arm64-v8a 原生库（`scripts/build-native.sh`）。
如需在 x86_64 模拟器上运行，先执行 `scripts/build-native.sh x86_64`。
release 包默认使用本机调试密钥签名，正式发布前请在 `app/build.gradle.kts` 中换成自己的签名。

## 测试

```bash
./gradlew testDebugUnitTest
```

用真实引擎跑端到端测试：

```bash
scripts/build-native.sh host
# 目录中放 16 kHz 单声道 zh.wav，内容包含“今天天气很好……请大家提前准备好材料”
SHENGJI_TEST_AUDIO=/path/to/audio ./gradlew testDebugUnitTest
```

## 结构

- `native/tinyasr`：上游 TinyASR 引擎源码（提交 c2e03f2）。为让「专有名词提示」支持中文做了少量修改，见 `src/context/hotwords.rs` 和标有 `[shengji]` 的位置。修改原生代码后需手动重新运行 `scripts/build-native.sh`
- `native/jni.c`：JNI 桥接
- `app/src/main/java/com/shengji/asr/`
  - `core`：文本、字幕切分、重采样、语言表
  - `engine`：引擎封装与自动语言识别
  - `audio`：录音与媒体解码
  - `service`：录音/转写任务与悬浮字幕
  - `ime`：语音输入法
  - `ui`：Jetpack Compose 界面

## 许可

TinyASR 引擎与模型采用 Apache License 2.0，见 `native/tinyasr/LICENSE`。Silero VAD 采用 MIT 许可。
模型主要使用 YODAS v3（ESPnet，CC BY 3.0）训练。
