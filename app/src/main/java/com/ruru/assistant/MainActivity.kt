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
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var transcript: TextView
    private lateinit var keyInput: EditText
    private lateinit var promptInput: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 24, 22, 16)
            setBackgroundColor(0xFFF5F6FA.toInt())
        }
        root.addView(TextView(this).apply {
            text = "RURU AI"
            textSize = 28f
            setTextColor(0xFF222B45.toInt())
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(TextView(this).apply {
            text = "Your personal voice assistant • Say Hey RURU"
            textSize = 14f
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(-1, -2))

        keyInput = EditText(this).apply {
            hint = "Gemini API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        root.addView(keyInput, LinearLayout.LayoutParams(-1, -2))
        root.addView(Button(this).apply {
            text = "Save Gemini API key"
            setOnClickListener {
                getSharedPreferences("ruru", MODE_PRIVATE).edit()
                    .putString("api_key", keyInput.text.toString().trim()).apply()
                Toast.makeText(this@MainActivity, "Gemini key saved", Toast.LENGTH_SHORT).show()
            }
        })
        root.addView(Button(this).apply {
            text = "START HEY RURU"
            setOnClickListener { startAlwaysListening() }
        })
        root.addView(Button(this).apply {
            text = "STOP LISTENING"
            setOnClickListener {
                stopService(Intent(this@MainActivity, WakeWordService::class.java).setAction(WakeWordService.ACTION_STOP))
                Toast.makeText(this@MainActivity, "RURU stopped", Toast.LENGTH_SHORT).show()
            }
        })
        transcript = TextView(this).apply {
            text = "Ready. Save your Gemini API key, allow microphone permission, then tap START HEY RURU.\n\nSay: Hey RURU, then speak your question."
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
        keyInput.setText(getSharedPreferences("ruru", MODE_PRIVATE).getString("api_key", ""))
    }

    private fun startAlwaysListening() {
        val key = keyInput.text.toString().trim()
        if (key.isBlank()) {
            Toast.makeText(this, "Pehle Gemini API key save karo", Toast.LENGTH_LONG).show()
            return
        }
        getSharedPreferences("ruru", MODE_PRIVATE).edit().putString("api_key", key).apply()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 22)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 24)
        }
        val service = Intent(this, WakeWordService::class.java).setAction(WakeWordService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        transcript.append("\n\nRURU listening for Hey RURU.")
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 22 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startAlwaysListening()
    }

    private fun startVoiceInput() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Speech recognition is unavailable", Toast.LENGTH_LONG).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 23)
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to RURU")
        }
        try { startActivityForResult(intent, 23) } catch (_: Exception) {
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
        transcript.append("\n\nYou: " + message + "\n\nRURU: Thinking...")
        promptInput.text.clear()
        executor.execute {
            val answer = try { askGemini(key, message) } catch (e: Exception) { "Error: " + (e.message ?: "Could not connect") }
            runOnUiThread { transcript.append("\n" + answer) }
        }
    }

    private fun askGemini(apiKey: String, message: String): String {
        val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent?key=" + apiKey)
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
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val response = stream.bufferedReader().use { it.readText() }
        connection.disconnect()
        if (code !in 200..299) throw Exception("Gemini API " + code + ": " + response)
        return JSONObject(response).getJSONArray("candidates").getJSONObject(0)
            .getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text")
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
