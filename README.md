# Phone Playground

An on-device take on [Nothing Playground](https://playground.nothing.tech/): describe a mini-app in plain language and Gemma 4 E2B, running locally on the phone through [LiteRT-LM](https://github.com/google-ai-edge/LiteRT-LM), writes it. No cloud, no account.

## How it works

1. You type a description ("a pomodoro timer with a big start button").
2. Gemma 4 E2B generates a single-file HTML/CSS/JS app.
3. The app is saved on the phone and runs in a locked-down WebView.
4. You can edit it with a follow-up prompt, or pin it to the home screen as a shortcut.

Safety: the app declares no `INTERNET` permission, the WebView blocks every network request and file access, and each mini-app gets its own storage origin.

## Setup

Requirements: JDK 17, Android SDK (platform 36), an arm64 phone with about 4 GB of free RAM and 3 GB of free storage.

```sh
# 1. Build and install
./gradlew :app:installDebug

# 2. Get the model (about 2.5 GB) and push it to the app's folder
curl -L -o gemma-4-E2B-it.litertlm \
  https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm
adb push gemma-4-E2B-it.litertlm /sdcard/Android/data/com.ayush.phonellm/files/
```

Open the app once before pushing so Android creates the folder.

## Layout

- `Gemma.kt`: loads the model and streams replies.
- `MiniApps.kt`: storage for generated apps, the system prompt, and HTML extraction.
- `MainActivity.kt`: prompt box, app list, edit, delete, add to home screen.
- `ViewerActivity.kt`: sandboxed WebView that runs a mini-app.

## Status

First version. CPU backend only; GPU backend and an in-app model downloader are next.
