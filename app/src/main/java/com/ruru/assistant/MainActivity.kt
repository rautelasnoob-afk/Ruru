package com.ruru.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.widget.*
import android.text.InputType
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var transcript: TextView
    private lateinit var keyInput: EditText
    private lateinit var picovoiceInput: EditText
    private lateinit var promptInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 24, 22, 16)
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        val title = TextView(this).apply {
            text = "RURU AI PRO"
            textSize = 28f
            setTextColor(0xFF222B45.toInt())
            gravity = Gravity.CENTER
        }
        root.addView(title, LinearLayout.LayoutParams(-1, -2))
        val subtitle = TextView(this).apply {
            text = "Your personal voice assistant"
            textSize = 14f
            gravity = Gravity.CENTER
        }
        root.addView(subtitle, LinearLayout.LayoutParams(-1, -2))

        keyInput = EditText(this).apply {
            hint = "Gemini API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        root.addView(keyInput, LinearLayout.LayoutParams(-1, -2))

        picovoiceInput = EditText(this).apply {
            hint = "Picovoice AccessKey (wake word)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        root.addView(picovoiceInput, LinearLayout.LayoutParams(-1, -2))

        root.addView(Button(this).apply {
            text = "Save keys on this phone"
            setOnClickListener {
                getSharedPreferences("ruru", MODE_PRIVATE).edit()
                    .putString("api_key", keyInput.text.toString().trim())
                    .putString("picovoice_key", picovoiceInput.text.toString().trim())
                    .apply()
                Toast.makeText(this@MainActivity, "Keys saved on this phone", Toast.LENGTH_SHORT).show()
            }
        })

        root.addView(Button(this).apply {
            text = "START ALWAYS LISTENING"
            setOnClickListener { startAlwaysListening() }
        })
        root.addView(Button(this).apply {
            text = "STOP LISTENING"
            setOnClickListener {
                stopService(Intent(this@MainActivity, WakeWordService::class.java).setAction(WakeWordService.ACTION_STOP))
                Toast.makeText(this@MainActivity, "RURU listening stopped", Toast.LENGTH_SHORT).show()
            }
        })

        transcript = TextView(this).apply {
            text = "RURU is ready. Save both API keys to enable voice assistant.\n\nWake phrase in this first build: PORCUPINE. A custom Hey RURU model is not bundled yet."
            textSize = 15f
            setTextColor(0xFF202124.toInt())
            setPadding(12, 14, 12, 14)
        }
        val scroll = ScrollView(this)
        scroll.addView(transcript)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        promptInput = EditText(this).apply { hint = "Message RURU..." }
        root.addView(promptInput, LinearLayout.LayoutParams(-1, -2))
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply {
            text = "🎙 Speak"
            setOnClickListener { startVoiceInput() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(Button(this).apply {
            text = "Send"
            setOnClickListener { sendMessage() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(buttons)
        setContentView(root)

        val prefs = getSharedPreferences("ruru", MODE_PRIVATE)
        keyInput.setText(prefs.getString("api_key", ""))
        picovoiceInput.setText(prefs.getString("picovoice_key", ""))
    }

    private fun startAlwaysListening() {
        val prefs = getSharedPreferences("ruru", MODE_PRIVATE)
        val gemini = keyInput.text.toString().trim()
        val pv = picovoiceInput.text.toString().trim()
        if (gemini.isBlank() || pv.isBlank()) {
            Toast.makeText(this, "Save Gemini API key and Picovoice AccessKey first", Toast.LENGTH_LONG).show()
            return
        }
        prefs.edit().putString("api_key", gemini).putString("picovoice_key", pv).apply()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 22)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 24)
        }
        val service = Intent(this, WakeWordService::class.java).setAction(WakeWordService.ACTION_START)
        ContextCompat.startForegroundService(this, service)
        transcript.append("\n\nRURU background listening started. Say: PORCUPINE")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 22 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startAlwaysListening()
        }
    }

    private fun startVoiceInput() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Speech recognition is not available", Toast.LENGTH_LONG).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 23)
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to RURU")
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, 23)
        } catch (_: Exception) {
            Toast.makeText(this, "Could not start voice input", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Legacy speech result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 23 && resultCode == RESULT_OK) {
            val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (!spoken.isNullOrBlank()) { promptInput.setText(spoken); sendMessage() }
        }
    }

    private fun sendMessage() {
        val message = promptInput.text.toString().trim()
        val key = getSharedPreferences("ruru", MODE_PRIVATE).getString("api_key", "").orEmpty()
        if (message.isBlank()) return
        if (key.isBlank()) {
            Toast.makeText(this, "Please add your Gemini API key first", Toast.LENGTH_LONG).show()
            return
        }
        transcript.append("\n\nYou: $message\n\nRURU: Thinking...")
        promptInput.text.clear()
        executor.execute {
            val answer = try { askGemini(key, message) } catch (e: Exception) { "Error: ${e.message ?: "Could not connect"}" }
            runOnUiThread { transcript.append("\n$answer") }
        }
    }

    private fun askGemini(apiKey: String, message: String): String {
        val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent?key=$apiKey")
        val connection = (endpoint.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 30000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
        val body = JSONObject().put("contents", org.json.JSONArray().put(
            JSONObject().put("parts", org.json.JSONArray().put(JSONObject().put("text", message)))
        )).toString()
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val responseCode = connection.responseCode
        val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
        val response = stream.bufferedReader().use { it.readText() }
        connection.disconnect()
        if (responseCode !in 200..299) throw Exception("Gemini API $responseCode: $response")
        val json = JSONObject(response)
        return json.getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
