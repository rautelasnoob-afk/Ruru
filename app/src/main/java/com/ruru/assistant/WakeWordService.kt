package com.ruru.assistant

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
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var geminiKey = ""
    private var waitingForCommand = false
    private var recognitionRunning = false
    private var destroyed = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("RURU is listening")
            .setContentText("Say Hey RURU to talk.")
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(NOTIFICATION_ID, notification)
        tts = TextToSpeech(this, this)
        try {
            val power = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RURU::HeyRURU")
            wakeLock?.acquire()
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        geminiKey = getSharedPreferences("ruru", MODE_PRIVATE).getString("api_key", "").orEmpty()
        main.post { beginRecognition() }
        return START_STICKY
    }

    private fun beginRecognition() {
        if (destroyed || recognitionRunning) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            sayAndResume("Phone par speech recognition available nahi hai.")
            return
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            recognizer?.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { recognitionRunning = true }
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() { recognitionRunning = false }
                override fun onEvent(eventType: Int, params: Bundle?) {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onError(error: Int) {
                    recognitionRunning = false
                    scheduleRecognition(1200)
                }
                override fun onResults(results: Bundle?) {
                    recognitionRunning = false
                    val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    handleRecognizedText(heard)
                }
            })
        }
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        try {
            recognitionRunning = true
            recognizer?.startListening(request)
        } catch (_: Exception) {
            recognitionRunning = false
            scheduleRecognition(1500)
        }
    }

    private fun handleRecognizedText(text: String) {
        val normalized = text.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9 ]"), " ").replace(Regex("\\s+"), " ").trim()
        if (!waitingForCommand) {
            if (normalized.contains("hey ruru") || normalized.contains("hey ru ru") || text.lowercase(Locale.ROOT).contains("हे रुरु") || text.lowercase(Locale.ROOT).contains("हे रुरू")) {
                waitingForCommand = true
                speak("Haan bolo.", "prompt")
            } else scheduleRecognition(500)
        } else {
            waitingForCommand = false
            if (text.isBlank()) scheduleRecognition(500) else answerWithGemini(text)
        }
    }

    private fun speak(text: String, id: String) {
        if (!ttsReady || tts == null) {
            scheduleRecognition(800)
            return
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private fun sayAndResume(text: String) {
        speak(text, "resume")
    }

    private fun answerWithGemini(question: String) {
        if (geminiKey.isBlank()) {
            speak("Gemini API key app mein save karo.", "reply")
            return
        }
        worker.execute {
            val answer = try {
                val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent?key=" + geminiKey)
                val connection = (endpoint.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 20000
                    readTimeout = 30000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                val prompt = "You are RURU, a helpful personal voice assistant. Reply naturally and briefly in the user's language. User says: " + question
                val contents = JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
                connection.outputStream.use { it.write(JSONObject().put("contents", contents).toString().toByteArray(Charsets.UTF_8)) }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val raw = stream.bufferedReader().use { it.readText() }
                connection.disconnect()
                if (code !in 200..299) throw Exception("Gemini API " + code)
                JSONObject(raw).getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
            } catch (_: Exception) {
                "Maaf karo, abhi AI se connect nahi ho pa raha."
            }
            main.post { speak(answer, "reply") }
        }
    }

    private fun scheduleRecognition(delay: Long) {
        main.postDelayed({
            if (!destroyed && !recognitionRunning && !waitingForCommand) beginRecognition()
            else if (!destroyed && !recognitionRunning && waitingForCommand) beginRecognition()
        }, delay)
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) {
            tts?.language = Locale("hi", "IN")
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onError(utteranceId: String?) { scheduleRecognition(500) }
                override fun onDone(utteranceId: String?) { scheduleRecognition(500) }
            })
        }
        scheduleRecognition(1000)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "RURU background listening", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        destroyed = true
        try { recognizer?.cancel(); recognizer?.destroy() } catch (_: Exception) {}
        tts?.stop()
        tts?.shutdown()
        worker.shutdownNow()
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
