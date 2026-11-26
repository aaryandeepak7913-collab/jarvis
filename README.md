# Jarvis (v1)
Offline "Hey Jarvis" wake word (openWakeWord) + device commands. Speech-to-text: download Whisper from Hugging Face inside the app (step 5), runs fully offline via sherpa-onnx. Falls back to a system speech engine if no model is downloaded.

## Build the APK
1. Create a new GitHub repo and push this folder to `main`.
2. Open the Actions tab, wait for "Build APK", download the `jarvis-apk` artifact.
3. Install app-debug.apk.

## Setup in the app
1. Allow mic + notifications  2. Allow display over other apps  3. Battery unrestricted
4. (Optional) Shizuku: install it, start it over ADB, then tap "Connect Shizuku" for Wi-Fi/Bluetooth/data/airplane.
5. Set Whisper+ (or similar) as your system voice input / speech recognition service. If it only works as a popup, switch on "Use popup speech engine".
6. Start assistant, say "Hey Jarvis".

## Commands
timer for 5 minutes / cancel timer, torch on/off, wifi on/off, bluetooth on/off, mobile data on/off, airplane mode on/off,
volume up/down/mute/50, open <app>, what time is it, battery, search <anything> / what is <thing> (DuckDuckGo).

## Notes
- arm64 only (S21 FE is arm64). Needs internet once, for the model download.
- Includes sherpa-onnx (Apache-2.0) Kotlin API + libsherpa-onnx-jni.so v2.0.3, https://github.com/k2-fsa/sherpa-onnx
- Model files come from huggingface.co/csukuangfj/sherpa-onnx-whisper-<name>
