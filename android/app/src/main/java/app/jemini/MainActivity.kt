package app.jemini

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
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
    private lateinit var transcriptScroll: ScrollView
    private lateinit var welcome: LinearLayout
    private lateinit var suggestions: HorizontalScrollView
    private lateinit var status: TextView
    private lateinit var prompt: EditText
    private lateinit var sendButton: TextView
    private lateinit var exportButtons: LinearLayout
    private lateinit var chooseModelButton: TextView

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
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(0xFF111111.toInt())
        }
        setContentView(root)

        val wideLayout = resources.configuration.screenWidthDp >= 700
        if (wideLayout) root.addView(buildSidebar(), LinearLayout.LayoutParams(dp(252), matchParent()))

        val chatPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF111111.toInt())
        }
        root.addView(chatPanel, LinearLayout.LayoutParams(0, matchParent(), 1f))

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            minimumHeight = dp(62)
        }
        val menuButton = roundControl("☰", 42) {
            if (wideLayout) showActionMenu(it) else showNavigationMenu(it)
        }
        if (!wideLayout) {
            header.addView(menuButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        }
        chooseModelButton = pill("Instan  ·  Lokal  ⌄") {
            showActionMenu(it)
        }
        header.addView(chooseModelButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            dp(44),
        ).apply {
            leftMargin = if (wideLayout) dp(4) else dp(10)
        })
        val headerSpacer = View(this)
        header.addView(headerSpacer, LinearLayout.LayoutParams(0, 1, 1f))
        val localBadge = TextView(this).apply {
            text = "●  AI lokal"
            textSize = 11f
            setTextColor(0xFF65D69B.toInt())
            gravity = Gravity.CENTER
            contentDescription = "AI diproses di perangkat"
            setPadding(dp(5), 0, dp(5), 0)
        }
        header.addView(localBadge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
        chatPanel.addView(header)

        val body = FrameLayout(this)
        chatPanel.addView(body, LinearLayout.LayoutParams(matchParent(), 0, 1f))

        transcriptScroll = ScrollView(this).apply {
            isFillViewport = true
            visibility = if (messages.isEmpty()) View.GONE else View.VISIBLE
        }
        transcript = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(24))
        }
        transcriptScroll.addView(transcript)
        body.addView(transcriptScroll, FrameLayout.LayoutParams(matchParent(), matchParent()))

        welcome = buildWelcome()
        body.addView(
            welcome,
            FrameLayout.LayoutParams(matchParent(), matchParent(), Gravity.CENTER),
        )

        suggestions = buildSuggestions()
        chatPanel.addView(suggestions, LinearLayout.LayoutParams(matchParent(), dp(54)).apply {
            bottomMargin = dp(4)
        })
        suggestions.visibility = if (messages.isEmpty()) View.VISIBLE else View.GONE

        val composerShell = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(5), dp(8), dp(5))
            background = roundedBackground(0xFF1B1B1B.toInt(), 32, 0xFF393939.toInt())
        }
        val composerArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(4), dp(24), dp(12))
        }
        composerArea.addView(composerShell, LinearLayout.LayoutParams(matchParent(), ViewGroup.LayoutParams.WRAP_CONTENT))
        status = TextView(this).apply {
            textSize = 11f
            setTextColor(0xFF858585.toInt())
            setPadding(dp(12), dp(6), dp(12), 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        composerArea.addView(status, matchWrap())
        chatPanel.addView(composerArea)

        val plusButton = roundControl("+", 38) { showActionMenu(it) }
        composerShell.addView(plusButton, LinearLayout.LayoutParams(dp(40), dp(40)))
        prompt = EditText(this).apply {
            hint = if (conversation == null) "Tanyakan apa saja kepada Jemini…" else "Tanyakan apa saja…"
            textSize = 16f
            setTextColor(0xFFE8E8E8.toInt())
            setHintTextColor(0xFF858585.toInt())
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            minLines = 1
            maxLines = 4
            setPadding(dp(12), dp(8), dp(8), dp(8))
        }
        composerShell.addView(prompt, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        sendButton = roundControl("↑", 40) { sendMessage() }
        composerShell.addView(sendButton, LinearLayout.LayoutParams(dp(40), dp(40)))

        exportButtons = LinearLayout(this)
        setStatus(if (messages.isEmpty()) "Pilih model AI lokal untuk mulai" else "Riwayat obrolan tersimpan di perangkat")
        updateConversationLayout()
        setChatEnabled(false)
    }

    private fun buildSidebar(): View {
        val sidebar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(14), dp(18))
            setBackgroundColor(0xFF202020.toInt())
        }
        val profileRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), 0, dp(24))
        }
        val profileIcon = TextView(this).apply {
            text = "●"
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(0xFFE8E8E8.toInt())
            background = roundedBackground(0xFF454545.toInt(), 24)
        }
        profileRow.addView(profileIcon, LinearLayout.LayoutParams(dp(42), dp(42)))
        profileRow.addView(TextView(this).apply {
            text = "Jemini"
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(0xFFF2F2F2.toInt())
            setPadding(dp(12), 0, 0, 0)
        })
        val newChat = roundControl("＋  Obrolan baru", 46) { clearConversation() }.apply {
            gravity = Gravity.CENTER_VERTICAL
            textSize = 14f
        }
        val navScroll = ScrollView(this)
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        fun section(label: String): TextView {
            return TextView(this).apply {
                text = label
                textSize = 13f
                setTextColor(0xFF929292.toInt())
                setPadding(dp(6), dp(22), 0, dp(8))
            }
        }
        fun navItem(label: String, action: () -> Unit = {}): TextView {
            return TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(0xFFE1E1E1.toInt())
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(8), 0)
                minHeight = dp(48)
                background = roundedBackground(0x00202020, 12)
                setOnClickListener { action() }
            }
        }
        nav.addView(section("RUANG KERJA"))
        nav.addView(navItem("✎   Obrolan baru") { clearConversation() })
        nav.addView(navItem("◈   Pilih model AI") { openModelPicker() })
        nav.addView(section("RIWAYAT OBROLAN"))
        nav.addView(navItem(if (messages.isEmpty()) "Belum ada obrolan" else "Obrolan saat ini"))
        navScroll.addView(nav)
        sidebar.addView(profileRow)
        sidebar.addView(newChat, matchWrap())
        sidebar.addView(navScroll, LinearLayout.LayoutParams(matchParent(), 0, 1f))
        sidebar.addView(TextView(this).apply {
            text = "●  AI berjalan di perangkat"
            textSize = 11f
            setTextColor(0xFF9A9A9A.toInt())
            setPadding(dp(5), dp(16), 0, 0)
        })
        return sidebar
    }

    private fun buildWelcome(): LinearLayout {
        val welcomeContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(24))
        }
        val botMark = TextView(this).apply {
            text = "◉"
            textSize = 30f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            background = roundedBackground(0xFF2587FF.toInt(), 64, 0xFF515F70.toInt())
            elevation = dp(3).toFloat()
        }
        welcomeContent.addView(botMark, LinearLayout.LayoutParams(dp(72), dp(72)).apply {
            bottomMargin = dp(28)
        })
        welcomeContent.addView(TextView(this).apply {
            text = "Hai! Mau melakukan apa bersama Jemini?"
            textSize = 25f
            gravity = Gravity.CENTER
            setTextColor(0xFFE1E1E1.toInt())
            setPadding(0, 0, 0, dp(10))
        })
        welcomeContent.addView(TextView(this).apply {
            text = "Asisten AI lokal yang siap membantu ide dan pekerjaanmu."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFF929292.toInt())
        })
        return welcomeContent
    }

    private fun buildSuggestions(): HorizontalScrollView {
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding(dp(18), dp(3), dp(18), dp(3))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val options = listOf(
            "✦  Buat proyek" to "Bantu aku merencanakan sebuah proyek baru.",
            "⌘  Tulis kode" to "Buatkan contoh kode sederhana untuk ",
            "▤  Buat slide" to "Buat outline presentasi dengan 5 slide tentang ",
            "✎  Tulis ide" to "Bantu aku mengembangkan ide tentang ",
        )
        options.forEach { (label, seed) ->
            val chip = pill(label) {
                prompt.setText(seed)
                prompt.setSelection(prompt.text.length)
                prompt.requestFocus()
            }
            row.addView(chip, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dp(42),
            ).apply {
                rightMargin = dp(8)
            })
        }
        scroll.addView(row)
        return scroll
    }

    private fun pill(label: String, action: (View) -> Unit) =
        TextView(this).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFFE2E2E2.toInt())
            setPadding(dp(15), 0, dp(15), 0)
            background = roundedBackground(0xFF1D1D1D.toInt(), 24)
            setOnClickListener(action)
        }

    private fun roundControl(label: String, size: Int, action: (View) -> Unit) =
        TextView(this).apply {
            text = label
            textSize = if (label == "↑") 24f else 19f
            gravity = Gravity.CENTER
            setTextColor(0xFFE8E8E8.toInt())
            background = roundedBackground(0xFF1B1B1B.toInt(), size, 0xFF393939.toInt())
            setOnClickListener(action)
        }

    private fun roundedBackground(color: Int, radius: Int, strokeColor: Int? = null) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            strokeColor?.let { setStroke(dp(1), it) }
        }

    private fun showActionMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("Pilih / ganti model AI").setOnMenuItemClickListener {
                openModelPicker()
                true
            }
            menu.add("Obrolan baru").setOnMenuItemClickListener {
                clearConversation()
                true
            }
            menu.add("Ekspor sebagai TXT").apply {
                isEnabled = hasAssistantReply()
                setOnMenuItemClickListener { exportText(); true }
            }
            menu.add("Ekspor sebagai PDF").apply {
                isEnabled = hasAssistantReply()
                setOnMenuItemClickListener { exportPdf(); true }
            }
            menu.add("Ekspor slide HTML").apply {
                isEnabled = hasAssistantReply()
                setOnMenuItemClickListener { exportSlides(); true }
            }
            menu.add("Ekspor kode").apply {
                isEnabled = hasAssistantReply()
                setOnMenuItemClickListener { exportCode(); true }
            }
            show()
        }
    }

    private fun showNavigationMenu(anchor: View) {
        PopupMenu(this, anchor).apply {
            menu.add("Obrolan baru").setOnMenuItemClickListener {
                clearConversation()
                true
            }
            menu.add("Pilih model AI").setOnMenuItemClickListener {
                openModelPicker()
                true
            }
            menu.add("Ekspor jawaban").apply {
                isEnabled = hasAssistantReply()
                setOnMenuItemClickListener { showActionMenu(anchor); true }
            }
            show()
        }
    }

    private fun openModelPicker() {
        pickModel.launch(arrayOf("*/*"))
    }

    private fun clearConversation() {
        if (busy) return
        messages.clear()
        saveHistory()
        transcript.removeAllViews()
        updateConversationLayout()
        if (engine != null) {
            conversation?.close()
            conversation = engine?.createConversation(
                ConversationConfig(
                    systemInstruction = com.google.ai.edge.litertlm.Contents.of(SYSTEM_INSTRUCTION),
                ),
            )
            setStatus("AI lokal siap")
            setChatEnabled(true)
        }
    }

    private fun updateConversationLayout() {
        val hasMessages = messages.isNotEmpty()
        transcriptScroll.visibility = if (hasMessages) View.VISIBLE else View.GONE
        welcome.visibility = if (hasMessages) View.GONE else View.VISIBLE
        suggestions.visibility = if (hasMessages) View.GONE else View.VISIBLE
        if (hasMessages) transcriptScroll.post { transcriptScroll.fullScroll(View.FOCUS_DOWN) }
    }
        }

    private fun sendMessage() {
        val question = prompt.text.toString().trim()
        if (question.isEmpty() || conversation == null || busy) return

        prompt.text.clear()
        messages += ChatMessage("user", question)
        saveHistory()
        updateConversationLayout()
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
                chooseModelButton.text = "Instan  ·  Lokal  ⌄"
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
        sendButton.alpha = if (enabled && !busy) 1f else 0.48f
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
        updateConversationLayout()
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
