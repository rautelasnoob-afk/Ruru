package com.ruru.assistant

import ai.picovoice.porcupine.Porcupine
import ai.picovoice.porcupine.PorcupineException
import ai.picovoice.porcupine.PorcupineManager
import ai.picovoice.porcupine.PorcupineManagerCallback
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class WakeWordService : Service(), TextToSpeech.OnInitListener {
    companion object {
        const val ACTION_START = "com.ruru.assistant.START_WAKE"
        const val ACTION_STOP = "com.ruru.assistant.STOP_WAKE"
        private const val CHANNEL_ID = "ruru_always_listening"
        private const val NOTIFICATION_ID = 741
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var porcupine: PorcupineManager? = null
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var geminiKey = ""
    private var listeningForCommand = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("RURU is listening")
            .setContentText("Wake-word detection is active. Tap to open RURU.")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        tts = TextToSpeech(this, this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val prefs = getSharedPreferences("ruru", MODE_PRIVATE)
        geminiKey = prefs.getString("api_key", "").orEmpty()
        val accessKey = prefs.getString("picovoice_key", "").orEmpty()
        if (accessKey.isBlank()) {
            stopSelf()
            return START_NOT_STICKY
        }
        main.post { startWakeWord(accessKey) }
        return START_STICKY
    }

    private fun startWakeWord(accessKey: String) {
        if (porcupine != null) return
        try {
            porcupine = PorcupineManager.Builder()
                .setAccessKey(accessKey)
                .setKeyword(Porcupine.BuiltInKeyword.PORCUPINE)
                .build(applicationContext, object : PorcupineManagerCallback {
                    override fun invoke(keywordIndex: Int) {
                        main.post { onWakeWordDetected() }
                    }
                })
            porcupine?.start()
        } catch (e: Exception) {
            speak("RURU wake word start nahi ho paya. Access key check karo.")
            stopSelf()
        }
    }

    private fun onWakeWordDetected() {
        if (listeningForCommand) return
        listeningForCommand = true
        try { porcupine?.stop() } catch (_: Exception) {}
        tts?.speak("Haan, bolo.", TextToSpeech.QUEUE_FLUSH, null, "ruru_prompt")
        main.postDelayed({ listenForCommand() }, 900)
    }

    private fun listenForCommand() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            speak("Speech recognition available nahi hai.")
            listeningForCommand = false
            restartWakeWord()
            return
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onError(error: Int) {
                    main.post {
                        listeningForCommand = false
                        restartWakeWord()
                    }
                }
                override fun onResults(results: Bundle?) {
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (spoken.isBlank()) {
                        listeningForCommand = false
                        restartWakeWord()
                    } else {
                        answerWithGemini(spoken)
                    }
                }
            })
        }
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        try { recognizer?.startListening(request) } catch (_: Exception) {
            listeningForCommand = false
            restartWakeWord()
        }
    }

    private fun answerWithGemini(question: String) {
        if (geminiKey.isBlank()) {
            speak("Gemini API key app mein save karo.")
            listeningForCommand = false
            restartWakeWord()
            return
        }
        worker.execute {
            val answer = try {
                val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent?key=$geminiKey")
                val connection = (endpoint.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 30000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                val contents = JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "You are RURU, a helpful personal voice assistant. Reply naturally and concisely in the user's language. User says: $question"))))
                connection.outputStream.use { it.write(JSONObject().put("contents", contents).toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val raw = stream.bufferedReader().use { it.readText() }
                connection.disconnect()
                if (code !in 200..299) throw Exception("API $code")
                JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
            } catch (_: Exception) {
                "Maaf karo, abhi AI se connect nahi ho pa raha."
            }
            main.post { speak(answer) }
        }
    }

    private fun speak(text: String) {
        val engine = tts
        if (engine == null || !ttsReady) return
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "ruru_reply")
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) {
            tts?.language = Locale("hi", "IN")
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onError(utteranceId: String?) { main.post { listeningForCommand = false; restartWakeWord() } }
                override fun onDone(utteranceId: String?) {
                    if (utteranceId != "ruru_reply") return
                    main.post {
                        if (listeningForCommand) {
                            listeningForCommand = false
                            restartWakeWord()
                        }
                    }
                }
            })
        }
    }

    private fun restartWakeWord() {
        main.postDelayed({
            try { porcupine?.start() } catch (_: Exception) { stopSelf() }
        }, 700)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "RURU background listening", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        try { recognizer?.destroy() } catch (_: Exception) {}
        try { porcupine?.stop(); porcupine?.delete() } catch (_: Exception) {}
        tts?.stop()
        tts?.shutdown()
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
