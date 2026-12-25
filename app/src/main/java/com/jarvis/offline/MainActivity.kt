package com.jarvis.offline

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import android.content.Intent
import android.provider.Settings
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService
import android.speech.tts.TextToSpeech
import java.io.File
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity(), TextToSpeech.OnInitListener, RecognitionListener {
    private var tts: TextToSpeech? = null
    private var speechService: SpeechService? = null
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var input: EditText
    private lateinit var language: Spinner
    private var selected = "fa"
    private var modelReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(12, 12, 16)
        window.navigationBarColor = Color.rgb(12, 12, 16)
        tts = TextToSpeech(this, this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 16)
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.rgb(12, 12, 16))
        }
        val title = TextView(this).apply {
            text = "J.A.R.V.I.S"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(255, 145, 0))
            setPadding(0, 8, 0, 8)
        }
        status = TextView(this).apply {
            text = "مدل گفتار را انتخاب و آماده کنید"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.LTGRAY)
            setPadding(0, 8, 0, 8)
        }
        language = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf("فارسی", "English"))
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                    selected = if (position == 0) "fa" else "en"
                    modelReady = false
                    status.text = if (selected == "fa") "زبان فارسی انتخاب شد؛ مدل را آماده کنید" else "English selected; prepare model"
                }
            }
        }
        val prepare = Button(this).apply {
            text = "آماده‌سازی مدل انتخاب‌شده / Prepare model"
            setOnClickListener { prepareModel() }
        }
        val listen = Button(this).apply {
            text = "شروع شنود آفلاین / Start offline listening"
            setOnClickListener { startOfflineListening() }
        }
        val stop = Button(this).apply {
            text = "توقف شنود / Stop"
            setOnClickListener { stopListening() }
        }
        transcript = TextView(this).apply {
            text = "سلام! من جارویس هستم.\nHello! I am JARVIS."
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(8, 14, 8, 14)
        }
        val scroll = ScrollView(this).apply { addView(transcript) }
        input = EditText(this).apply {
            hint = "پیام فارسی یا English message"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            minLines = 2
            setPadding(12, 8, 12, 8)
            setBackgroundColor(Color.rgb(38, 38, 44))
        }
        val send = Button(this).apply {
            text = "ارسال / Send"
            setOnClickListener {
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) {
                    input.setText("")
                    handleText(text)
                }
            }
        }
        root.addView(title)
        root.addView(status)
        root.addView(language)
        root.addView(prepare)
        root.addView(listen)
        root.addView(stop)
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(send)
        setContentView(root)

        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 100)
        }
        status.text = "زبان را انتخاب کن؛ مدل فقط بار اول با اینترنت دانلود می‌شود."
    }

    private fun prepareModel() {
        val isPersian = selected == "fa"
        val folderName = if (isPersian) "vosk-model-small-fa-0.42" else "vosk-model-small-en-us-0.15"
        val modelUrl = if (isPersian)
            "https://alphacephei.com/vosk/models/vosk-model-small-fa-0.42.zip"
        else
            "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
        val modelsDir = File(filesDir, "models")
        val modelDir = File(modelsDir, folderName)
        status.text = if (isPersian) "در حال بررسی مدل فارسی..." else "Checking English model..."
        executor.execute {
            try {
                modelsDir.mkdirs()
                if (!isValidModel(modelDir)) {
                    runOnUiThread {
                        status.text = if (isPersian) "مدل فارسی در حال دانلود است؛ اینترنت را روشن نگه دار..." else "Downloading English model; keep internet on..."
                    }
                    downloadAndExtractModel(modelUrl, folderName, modelDir)
                }
                runOnUiThread { status.text = if (isPersian) "مدل دانلود شد؛ در حال بارگذاری..." else "Model downloaded; loading..." }
                val loaded = Model(modelDir.absolutePath)
                val newRecognizer = Recognizer(loaded, 16000.0f)
                runOnUiThread {
                    speechService?.stop()
                    recognizer?.close()
                    model?.close()
                    model = loaded
                    recognizer = newRecognizer
                    modelReady = true
                    status.text = if (isPersian) "مدل فارسی آماده است؛ از این به بعد آفلاین کار می‌کند." else "English model ready; it will work offline from now on."
                }
            } catch (e: Exception) {
                runOnUiThread {
                    modelReady = false
                    status.text = "خطا: ${e.message ?: "دانلود یا بارگذاری ناموفق بود"}؛ اینترنت و فضای خالی را بررسی کن."
                }
            }
        }
    }

    private fun isValidModel(dir: File): Boolean {
        return File(dir, "am/final.mdl").isFile && File(dir, "conf/model.conf").isFile
    }

    private fun downloadAndExtractModel(modelUrl: String, folderName: String, destination: File) {
        val zipFile = File(cacheDir, "$folderName.zip")
        val tempDir = File(cacheDir, "${folderName}_extract")
        zipFile.delete()
        deleteRecursively(tempDir)
        tempDir.mkdirs()

        val connection = (URL(modelUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("User-Agent", "JARVIS-Android/1.3")
        }
        try {
            connection.connect()
            if (connection.responseCode !in 200..299) throw Exception("HTTP ${connection.responseCode}")
            BufferedInputStream(connection.inputStream).use { input ->
                FileOutputStream(zipFile).use { output -> input.copyTo(output, 64 * 1024) }
            }
        } finally {
            connection.disconnect()
        }

        ZipInputStream(BufferedInputStream(zipFile.inputStream())).use { zis ->
            var entry = zis.nextEntry
            val rootCanonical = tempDir.canonicalPath + File.separator
            while (entry != null) {
                val outFile = File(tempDir, entry.name)
                if (!outFile.canonicalPath.startsWith(rootCanonical)) throw Exception("Invalid ZIP entry")
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    BufferedOutputStream(FileOutputStream(outFile)).use { output -> zis.copyTo(output, 64 * 1024) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        val modelRoot = findModelRoot(tempDir) ?: throw Exception("ساختار مدل معتبر نیست")
        deleteRecursively(destination)
        if (!modelRoot.renameTo(destination)) {
            copyDirectory(modelRoot, destination)
        }
        if (!isValidModel(destination)) throw Exception("فایل‌های مدل ناقص هستند")
        zipFile.delete()
        deleteRecursively(tempDir)
    }

    private fun findModelRoot(root: File): File? {
        if (isValidModel(root)) return root
        val children = root.listFiles() ?: return null
        for (child in children) {
            if (child.isDirectory) {
                val found = findModelRoot(child)
                if (found != null) return found
            }
        }
        return null
    }

    private fun copyDirectory(source: File, destination: File) {
        if (source.isDirectory) {
            destination.mkdirs()
            source.listFiles()?.forEach { copyDirectory(it, File(destination, it.name)) }
        } else {
            source.copyTo(destination, overwrite = true)
        }
    }

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach { deleteRecursively(it) }
        file.delete()
    }

    private fun startOfflineListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 100)
            return
        }
        if (!modelReady || model == null) {
            status.text = "اول مدل زبان انتخاب‌شده را آماده کن."
            return
        }
        try {
            speechService?.stop()
            speechService = SpeechService(recognizer, 16000.0f)
            speechService?.startListening(this)
            status.text = "در حال شنیدن آفلاین... / Listening offline..."
        } catch (e: Exception) {
            status.text = "خطای میکروفون: ${e.message}"
        }
    }

    private fun stopListening() {
        speechService?.stop()
        status.text = "شنود متوقف شد / Stopped"
    }

    override fun onPartialResult(hypothesis: String?) {
        if (!hypothesis.isNullOrBlank()) {
            val text = try { JSONObject(hypothesis).optString("partial") } catch (_: Exception) { "" }
            if (text.isNotBlank()) runOnUiThread { status.text = "در حال تشخیص: $text" }
        }
    }

    override fun onResult(hypothesis: String?) {
        val text = try { JSONObject(hypothesis ?: "{}").optString("text") } catch (_: Exception) { "" }
        if (text.isNotBlank()) runOnUiThread { handleText(text) }
    }

    override fun onFinalResult(hypothesis: String?) { onResult(hypothesis) }
    override fun onError(exception: Exception?) {
        runOnUiThread { status.text = "خطای تشخیص گفتار: ${exception?.message ?: "نامشخص"}" }
    }
    override fun onTimeout() {
        runOnUiThread { status.text = "پایان شنود؛ برای ادامه دوباره شروع کن." }
    }

    private fun handleText(raw: String) {
        val q = raw.lowercase(Locale.ROOT)
        val english = q.any { it in 'a'..'z' }
        val reply = when {
            q.contains("سلام") || q.contains("hello") || q == "hi" ->
                if (english) "Hello. At your service." else "سلام. در خدمتم."
            q.contains("ساعت") || q.contains("time") ->
                if (english) "The time is " + SimpleDateFormat("HH:mm", Locale.US).format(Date())
                else "ساعت " + SimpleDateFormat("HH:mm", Locale("fa", "IR")).format(Date()) + " است."
            q.contains("تاریخ") || q.contains("date") || q.contains("today") ->
                if (english) "Today is " + SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(Date())
                else "امروز " + SimpleDateFormat("yyyy/MM/dd", Locale("fa", "IR")).format(Date()) + " است."
            q.contains("تنظیمات") || q.contains("settings") -> {
                startActivity(Intent(Settings.ACTION_SETTINGS))
                if (english) "Opening Settings." else "تنظیمات را باز می‌کنم."
            }
            q.contains("خداحافظ") || q.contains("goodbye") -> if (english) "Goodbye." else "به امید دیدار."
            else -> if (english) "I heard: $raw. This command is not in my offline command list yet."
                else "شنیدم: $raw. این فرمان هنوز به فهرست فرمان‌های آفلاین من اضافه نشده است."
        }
        transcript.text = "You: $raw\n\nJARVIS: $reply"
        speak(reply, english)
        status.text = if (english) "Ready" else "آماده‌ام"
    }

    private fun speak(text: String, english: Boolean) {
        val locale = if (english) Locale.US else Locale("fa", "IR")
        val result = tts?.setLanguage(locale)
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            status.text = if (english) "Install English TTS voice data" else "داده صدای فارسی را در تنظیمات نصب کن"
        }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_reply")
    }

    override fun onInit(statusCode: Int) {
        if (statusCode == TextToSpeech.SUCCESS) tts?.setLanguage(Locale("fa", "IR"))
    }

    override fun onDestroy() {
        speechService?.stop()
        recognizer?.close()
        model?.close()
        tts?.stop()
        tts?.shutdown()
        executor.shutdown()
        super.onDestroy()
    }
}
