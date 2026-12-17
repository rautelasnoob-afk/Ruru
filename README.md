# RURU AI for Android

A starter Android personal AI chat app for POCO/Android phones.

## Build
GitHub Actions builds a debug APK on pushes to `main` and on manual workflow dispatch. Download the APK from the Actions run artifact or the generated Release.

## First launch
1. Install the APK.
2. Create a Gemini API key from Google AI Studio.
3. Paste it into RURU and save it on the phone.
4. Type a message or tap Speak and allow microphone permission.

## Important limitations
- This first build uses tap-to-speak Android speech recognition; it does not provide an always-listening wake word.
- It does not listen while the screen is off. Reliable background hotword detection requires a foreground service, persistent notification, battery-optimization handling, and additional testing on the target POCO model.
- The Gemini API key is stored locally in app preferences. Do not share your APK if it contains a personal key.
- This is an initial working foundation, not a SonicAI-equivalent full phone-control assistant.
