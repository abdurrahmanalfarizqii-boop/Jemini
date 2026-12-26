package app.jemini

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

private data class ChatMessage(val role: String, val text: String)

class MainActivity : ComponentActivity() {
    private val messages = mutableListOf<ChatMessage>()
    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var busy = false
    private var saveMimeType = "text/plain"
    private var saveContent = ""
    private var saveFileName = "jemini.txt"

    private lateinit var transcript: LinearLayout
    private lateinit var status: TextView
    private lateinit var prompt: EditText
    private lateinit var sendButton: Button
    private lateinit var exportButtons: LinearLayout
    private lateinit var chooseModelButton: Button

    private val pickModel =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importModel(uri)
        }

    private val createFile =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                result.data?.data?.let(::writeExport)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadHistory()
        buildInterface()
        renderHistory()

        val modelFile = File(filesDir, MODEL_FILE_NAME)
        if (modelFile.isFile && modelFile.length() > 0) {
            initializeModel(modelFile)
        } else {
            setStatus(
                "Unduh model .litertlm yang kompatibel lewat browser, lalu pilih di sini. " +
                    "Setelah model tersedia, chat bisa berjalan offline tanpa API key.",
            )
        }
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(12))
            setBackgroundColor(0xFF11121B.toInt())
        }
        setContentView(root)

        val heading = TextView(this).apply {
            text = "✳  Jemini"
            textSize = 24f
            setTextColor(0xFFF2F0F8.toInt())
        }
        root.addView(heading)

        status = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFFB6B2C3.toInt())
            setPadding(0, dp(8), 0, dp(10))
        }
        root.addView(status)

        chooseModelButton = button("Pilih model .litertlm") {
            pickModel.launch(arrayOf("*/*"))
        }
        root.addView(chooseModelButton, matchWrap())

        val historyScroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(0xFF171822.toInt())
        }
        transcript = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        historyScroll.addView(
            transcript,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.addView(historyScroll, LinearLayout.LayoutParams( matchParent(), 0, 1f).apply {
            topMargin = dp(12)
            bottomMargin = dp(12)
        })

        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        prompt = EditText(this).apply {
            hint = "Tulis pesan…"
            setTextColor(0xFFF2F0F8.toInt())
            setHintTextColor(0xFF858493.toInt())
            setBackgroundColor(0xFF20212C.toInt())
            minLines = 1
            maxLines = 5
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        composer.addView(prompt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sendButton = button("Kirim") { sendMessage() }
        composer.addView(sendButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)).apply {
            leftMargin = dp(8)
        })
        root.addView(composer)

        exportButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        addExportButton("TXT") { exportText() }
        addExportButton("PDF") { exportPdf() }
        addExportButton("Slide HTML") { exportSlides() }
        addExportButton("Kode") { exportCode() }
        root.addView(exportButtons, matchWrap())
        setChatEnabled(false)
    }

    private fun addExportButton(label: String, action: () -> Unit) {
        val button = button(label, action)
        exportButtons.addView(button, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
            leftMargin = dp(3)
            rightMargin = dp(3)
        })
    }

    private fun button(label: String, action: () -> Unit) =
        Button(this).apply {
            text = label
            setTextColor(0xFFF2F0F8.toInt())
            setOnClickListener { action() }
        }

    private fun sendMessage() {
        val question = prompt.text.toString().trim()
        if (question.isEmpty() || conversation == null || busy) return

        prompt.text.clear()
        messages += ChatMessage("user", question)
        saveHistory()
        appendBubble("Kamu", question)
        busy = true
        setChatEnabled(false)
        setStatus("Jemini sedang berpikir di perangkat ini…")
        val answerView = appendBubble("Jemini", "")

        lifecycleScope.launch {
            try {
                val answer = withContext(Dispatchers.IO) {
                    val builder = StringBuilder()
                    conversation!!.sendMessageStream(question).collect { chunk ->
                        if (chunk.finishReason == null) builder.append(chunk.toString())
                    }
                    builder.toString().trim()
                }
                if (answer.isBlank()) {
                    throw IllegalStateException("Model tidak menghasilkan teks.")
                }
                answerView.text = "✳  $answer"
                messages += ChatMessage("assistant", answer)
                saveHistory()
                setStatus("AI lokal siap")
            } catch (error: Exception) {
                transcript.removeView(answerView)
                saveHistory()
                setStatus("Gagal membuat jawaban: ${error.message ?: "kesalahan model"}")
            } finally {
                busy = false
                setChatEnabled(conversation != null)
            }
        }
    }

    private fun importModel(uri: Uri) {
        val displayName = contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIndex >= 0) cursor.getString(nameIndex) else null
        }
        if (displayName?.endsWith(".litertlm", ignoreCase = true) != true) {
            setStatus("Pilih file model berformat .litertlm.")
            return
        }

        setChatEnabled(false)
        setStatus("Menyalin model ke penyimpanan aplikasi…")
        lifecycleScope.launch {
            try {
                val model = withContext(Dispatchers.IO) {
                    conversation?.close()
                    conversation = null
                    engine?.close()
                    engine = null
                    val destination = File(filesDir, MODEL_FILE_NAME)
                    val temporary = File(filesDir, "$MODEL_FILE_NAME.tmp")
                    contentResolver.openInputStream(uri)?.use { input ->
                        temporary.outputStream().use { output -> input.copyTo(output) }
                    } ?: throw IOException("File model tidak dapat dibuka.")
                    if (temporary.length() == 0L) {
                        temporary.delete()
                        throw IOException("File model kosong.")
                    }
                    if (destination.exists() && !destination.delete()) {
                        temporary.delete()
                        throw IOException("Model lama tidak dapat diganti.")
                    }
                    if (!temporary.renameTo(destination)) {
                        temporary.delete()
                        throw IOException("Model baru tidak dapat dipasang.")
                    }
                    destination
                }
                initializeModel(model)
            } catch (error: Exception) {
                setStatus("Model gagal disalin: ${error.message ?: "kesalahan file"}")
                setChatEnabled(conversation != null)
            }
        }
    }

    private fun initializeModel(modelFile: File) {
        setChatEnabled(false)
        setStatus("Memuat model lokal. Proses pertama dapat memerlukan waktu…")
        lifecycleScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val modelEngine = Engine(
                        EngineConfig(
                            modelPath = modelFile.absolutePath,
                            backend = Backend.CPU(),
                            cacheDir = cacheDir.absolutePath,
                        ),
                    ).also { it.initialize() }
                    val initialMessages = messages.takeLast(MAX_HISTORY).map {
                        if (it.role == "user") Message.user(it.text) else Message.model(it.text)
                    }
                    modelEngine to modelEngine.createConversation(
                        ConversationConfig(
                            systemInstruction = com.google.ai.edge.litertlm.Contents.of(SYSTEM_INSTRUCTION),
                            initialMessages = initialMessages,
                        ),
                    )
                }
                engine?.close()
                conversation?.close()
                engine = loaded.first
                conversation = loaded.second
                chooseModelButton.text = "Ganti model"
                val memoryInfo = ActivityManager.MemoryInfo()
                (getSystemService(ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memoryInfo)
                setStatus(
                    if (memoryInfo.totalMem < RECOMMENDED_MEMORY_BYTES) {
                        "Model siap, tetapi RAM di bawah rekomendasi 6 GB; respons bisa lambat."
                    } else {
                        "Model siap. Chat diproses lokal di perangkat."
                    },
                )
                setChatEnabled(true)
            } catch (error: Exception) {
                engine?.close()
                engine = null
                conversation = null
                setStatus("Model tidak didukung atau gagal dimuat: ${error.message ?: "kesalahan"}")
                setChatEnabled(false)
            }
        }
    }

    private fun setChatEnabled(enabled: Boolean) {
        prompt.isEnabled = enabled && !busy
        sendButton.isEnabled = enabled && !busy
        chooseModelButton.isEnabled = !busy
        exportButtons.isEnabled = hasAssistantReply() && !busy
        for (index in 0 until exportButtons.childCount) {
            exportButtons.getChildAt(index).isEnabled = hasAssistantReply() && !busy
        }
    }

    private fun appendBubble(author: String, text: String): TextView {
        val bubble = TextView(this).apply {
            this.text = if (text.isBlank()) "✳  " else "$author  $text"
            textSize = 14f
            setTextColor(0xFFF2F0F8.toInt())
            setBackgroundColor(if (author == "Kamu") 0xFF342E43.toInt() else 0xFF20212C.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        transcript.addView(bubble, LinearLayout.LayoutParams(matchParent(), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })
        return bubble
    }

    private fun renderHistory() {
        for (message in messages) {
            appendBubble(if (message.role == "user") "Kamu" else "Jemini", message.text)
        }
    }

    private fun saveHistory() {
        val array = JSONArray()
        messages.takeLast(MAX_HISTORY * 2).forEach { message ->
            array.put(JSONObject().put("role", message.role).put("text", message.text))
        }
        getSharedPreferences(PREFERENCES, MODE_PRIVATE).edit()
            .putString(HISTORY_KEY, array.toString())
            .apply()
    }

    private fun loadHistory() {
        val saved = getSharedPreferences(PREFERENCES, MODE_PRIVATE).getString(HISTORY_KEY, null)
            ?: return
        try {
            val array = JSONArray(saved)
            for (index in 0 until array.length()) {
                val item = array.getJSONObject(index)
                val role = item.optString("role")
                val text = item.optString("text")
                if ((role == "user" || role == "assistant") && text.isNotBlank()) {
                    messages += ChatMessage(role, text)
                }
            }
        } catch (error: Exception) {
            messages.clear()
            setStatus("Riwayat percakapan rusak dan tidak dapat dibaca.")
        }
    }

    private fun lastAnswer(): String? = messages.lastOrNull { it.role == "assistant" }?.text

    private fun hasAssistantReply() = lastAnswer() != null

    private fun exportText() {
        lastAnswer()?.let {
            requestSave("jemini.txt", "text/plain", it)
        }
    }

    private fun exportCode() {
        val answer = lastAnswer() ?: return
        val code = CODE_BLOCK.find(answer)
        val language = code?.groupValues?.get(1)?.lowercase(Locale.ROOT).orEmpty()
        val body = code?.groupValues?.get(2)?.trim() ?: answer
        val extension = CODE_EXTENSIONS[language] ?: "txt"
        requestSave("jemini.$extension", "text/plain", body)
    }

    private fun exportSlides() {
        val answer = lastAnswer() ?: return
        val slides = answer.split(Regex("\\n\\s*\\n")).filter { it.isNotBlank() }
        val htmlSlides = slides.mapIndexed { index, content ->
            val lines = content.lines().filter { it.isNotBlank() }
            val title = lines.firstOrNull()?.trim()?.trimStart('#', '*', '-') ?: "Bagian ${index + 1}"
            val body = lines.drop(1).ifEmpty { lines }.joinToString("\n")
            """<section class="slide"><small>JEMINI · ${index + 1} / ${slides.size}</small><h1>${escapeHtml(title)}</h1><p>${escapeHtml(body)}</p></section>"""
        }.joinToString("\n")
        val html = """<!doctype html><html lang="id"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Slide Jemini</title><style>*{box-sizing:border-box}body{margin:0;background:#11121b;color:#f2f0f8;font:20px system-ui;scroll-snap-type:y mandatory}.slide{min-height:100vh;padding:12vh 12vw;display:flex;flex-direction:column;justify-content:center;scroll-snap-align:start;border-bottom:1px solid #383947}.slide small{color:#b9a2ff;letter-spacing:.15em}.slide h1{font-size:clamp(2rem,6vw,4rem)}.slide p{white-space:pre-wrap;line-height:1.7;color:#d4d0df}</style><body>$htmlSlides</body></html>"""
        requestSave("jemini-slides.html", "text/html", html)
    }

    private fun exportPdf() {
        val answer = lastAnswer() ?: return
        requestSave("jemini.pdf", "application/pdf", answer)
    }

    private fun requestSave(fileName: String, mimeType: String, content: String) {
        saveFileName = fileName
        saveMimeType = mimeType
        saveContent = content
        createFile.launch(
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mimeType)
                .putExtra(Intent.EXTRA_TITLE, fileName),
        )
    }

    private fun writeExport(uri: Uri) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (saveMimeType == "application/pdf") {
                        writePdf(uri, saveContent)
                    } else {
                        contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                            it.write(saveContent)
                        } ?: throw IOException("File tujuan tidak dapat dibuka.")
                    }
                }
                Toast.makeText(this@MainActivity, "File berhasil disimpan.", Toast.LENGTH_SHORT).show()
            } catch (error: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "Gagal menyimpan ${saveFileName}: ${error.message ?: "kesalahan file"}",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun writePdf(uri: Uri, text: String) {
        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            textSize = 11f
        }
        val lines = wrapText(text, paint, 500f)
        var pageNumber = 1
        var lineIndex = 0
        while (lineIndex < lines.size) {
            val page = document.startPage(
                PdfDocument.PageInfo.Builder(595, 842, pageNumber++).create(),
            )
            val canvas: Canvas = page.canvas
            var y = 52f
            canvas.drawText("Jemini", 48f, y, paint.apply { textSize = 16f; isFakeBoldText = true })
            paint.textSize = 11f
            paint.isFakeBoldText = false
            y += 28f
            while (lineIndex < lines.size && y < 790f) {
                canvas.drawText(lines[lineIndex], 48f, y, paint)
                y += 17f
                lineIndex++
            }
            document.finishPage(page)
        }
        try {
            contentResolver.openOutputStream(uri)?.use { output -> document.writeTo(output) }
                ?: throw IOException("File PDF tujuan tidak dapat dibuka.")
        } finally {
            document.close()
        }
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        val result = mutableListOf<String>()
        text.lines().forEach { line ->
            if (line.isEmpty()) {
                result += ""
            } else {
                var current = ""
                line.split(Regex("\\s+")).forEach { word ->
                    val candidate = if (current.isEmpty()) word else "$current $word"
                    if (current.isNotEmpty() && paint.measureText(candidate) > maxWidth) {
                        result += current
                        current = word
                    } else {
                        current = candidate
                    }
                }
                if (current.isNotEmpty()) result += current
            }
        }
        return result.ifEmpty { listOf("") }
    }

    private fun escapeHtml(text: String): String =
        text.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")

    private fun setStatus(message: String) {
        if (::status.isInitialized) status.text = message
    }

    private fun matchWrap() =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun matchParent() = ViewGroup.LayoutParams.MATCH_PARENT
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        conversation?.close()
        engine?.close()
        super.onDestroy()
    }

    companion object {
        private const val MODEL_FILE_NAME = "jemini-model.litertlm"
        private const val PREFERENCES = "jemini-local"
        private const val HISTORY_KEY = "chat-history"
        private const val MAX_HISTORY = 20
        private const val RECOMMENDED_MEMORY_BYTES = 6L * 1024 * 1024 * 1024
        private val CODE_BLOCK = Regex("```([A-Za-z0-9+#.-]*)\\s*\\n([\\s\\S]*?)```")
        private val CODE_EXTENSIONS = mapOf(
            "py" to "py", "python" to "py", "javascript" to "js", "js" to "js",
            "typescript" to "ts", "ts" to "ts", "java" to "java", "kotlin" to "kt",
            "kt" to "kt", "c" to "c", "cpp" to "cpp", "c++" to "cpp",
            "csharp" to "cs", "c#" to "cs", "go" to "go", "rust" to "rs",
            "rs" to "rs", "php" to "php", "ruby" to "rb", "rb" to "rb",
            "swift" to "swift", "html" to "html", "css" to "css", "sql" to "sql",
            "bash" to "sh", "sh" to "sh",
        )
        private const val SYSTEM_INSTRUCTION =
            "Kamu adalah Jemini, asisten AI yang ramah dan membantu. Jawab dalam bahasa pengguna. " +
                "Bantu menulis dan menjelaskan kode dalam bahasa pemrograman apa pun. " +
                "Jika diminta membuat presentasi, susun judul dan bagian dengan baris kosong. " +
                "Jujur jika tidak yakin; jangan mengarang fakta."
    }
}
