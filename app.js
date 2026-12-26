const MODEL_ID = "Qwen2.5-0.5B-Instruct-q4f16_1-MLC";
const STORAGE_KEY = "jemini-local-chat-v1";
const SYSTEM_PROMPT =
  "Kamu adalah Jemini, asisten AI yang ramah dan membantu. Jawab dalam bahasa yang digunakan pengguna. Jika tidak yakin, katakan dengan jujur.";
const MAX_HISTORY_MESSAGES = 24;

const elements = {
  chatForm: document.querySelector("#chat-form"),
  conversation: document.querySelector("#conversation"),
  downloadNote: document.querySelector("#download-note"),
  loadButton: document.querySelector("#load-model"),
  messageInput: document.querySelector("#message-input"),
  messages: document.querySelector("#messages"),
  modelProgress: document.querySelector("#model-progress"),
  modelStatus: document.querySelector("#model-status"),
  newChatButton: document.querySelector("#new-chat"),
  progressLabel: document.querySelector("#progress-label"),
  progressPercent: document.querySelector("#progress-percent"),
  progressWrap: document.querySelector("#progress-wrap"),
  sendButton: document.querySelector("#send-button"),
  statusDot: document.querySelector("#status-dot"),
  welcome: document.querySelector("#welcome"),
};

let engine;
let isGenerating = false;
let messages = loadMessages();

function loadMessages() {
  try {
    const saved = JSON.parse(localStorage.getItem(STORAGE_KEY) ?? "[]");
    if (!Array.isArray(saved)) return [];
    return saved.filter(
      (message) =>
        message &&
        (message.role === "user" || message.role === "assistant") &&
        typeof message.content === "string",
    );
  } catch (error) {
    console.error("Riwayat Jemini tidak dapat dibaca:", error);
    return [];
  }
}

function saveMessages() {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(messages));
  } catch (error) {
    console.error("Riwayat Jemini tidak dapat disimpan:", error);
    setStatus("Riwayat tidak dapat disimpan", "");
  }
}

function setStatus(label, state) {
  elements.modelStatus.textContent = label;
  elements.statusDot.className = `status-dot${state ? ` ${state}` : ""}`;
}

function renderMessages() {
  elements.messages.replaceChildren();
  elements.welcome.hidden = messages.length > 0 && Boolean(engine);

  for (const message of messages) {
    appendMessage(message.role, message.content);
  }
}

function appendMessage(role, content) {
  const item = document.createElement("article");
  item.className = `message ${role}`;

  const avatar = document.createElement("span");
  avatar.className = "message-avatar";
  avatar.setAttribute("aria-hidden", "true");
  avatar.textContent = role === "assistant" ? "✳" : "K";

  const text = document.createElement("div");
  text.className = "message-content";
  text.textContent = content;

  item.append(avatar, text);
  elements.messages.append(item);
  elements.conversation.scrollTop = elements.conversation.scrollHeight;
  return text;
}

function setBusy(busy) {
  isGenerating = busy;
  elements.sendButton.disabled = busy || !engine;
  elements.messageInput.disabled = busy || !engine;
  elements.newChatButton.disabled = busy;
}

async function loadModel() {
  if (engine) return;

  if (!navigator.gpu) {
    setStatus("WebGPU tidak tersedia", "");
    elements.downloadNote.textContent =
      "Browser ini belum mendukung WebGPU. Coba Chrome atau Edge versi terbaru di perangkat yang kompatibel.";
    elements.loadButton.disabled = true;
    return;
  }

  elements.loadButton.disabled = true;
  elements.progressWrap.hidden = false;
  elements.downloadNote.hidden = true;
  setStatus("Mengunduh model…", "loading");

  try {
    const { CreateMLCEngine } = await import("https://esm.run/@mlc-ai/web-llm");
    engine = await CreateMLCEngine(MODEL_ID, {
      initProgressCallback: (progress) => {
        const percent = Math.round((progress.progress ?? 0) * 100);
        elements.modelProgress.value = progress.progress ?? 0;
        elements.progressPercent.textContent = `${percent}%`;
        elements.progressLabel.textContent =
          progress.text || "Menyiapkan model…";
        setStatus(percent < 100 ? "Mengunduh model…" : "Menyiapkan AI…", "loading");
      },
    });

    elements.welcome.hidden = messages.length > 0;
    elements.welcome.querySelector(".eyebrow").textContent = "SIAP DI PERANGKATMU";
    elements.welcome.querySelector(".welcome-copy").textContent =
      "Model sudah siap. Tanyakan sesuatu untuk memulai percakapan.";
    elements.progressWrap.hidden = true;
    elements.loadButton.hidden = true;
    elements.downloadNote.hidden = false;
    elements.downloadNote.textContent =
      "Siap ngobrol. Model tersimpan di browser untuk sesi berikutnya.";
    elements.messageInput.placeholder = "Tanya apa saja…";
    elements.messageInput.disabled = false;
    elements.sendButton.disabled = false;
    setStatus("AI siap di perangkat ini", "ready");
    elements.messageInput.focus();
  } catch (error) {
    console.error("Model Jemini gagal dimuat:", error);
    engine = undefined;
    elements.progressWrap.hidden = true;
    elements.downloadNote.hidden = false;
    elements.downloadNote.textContent =
      `Model gagal dimuat: ${error.message || "kesalahan tidak diketahui"}. Periksa koneksi dan dukungan WebGPU, lalu coba lagi.`;
    elements.loadButton.disabled = false;
    setStatus("Gagal memuat model", "");
  }
}

async function sendMessage(event) {
  event.preventDefault();
  const content = elements.messageInput.value.trim();
  if (!content || !engine || isGenerating) return;

  messages.push({ role: "user", content });
  saveMessages();
  appendMessage("user", content);
  elements.messageInput.value = "";
  elements.messageInput.style.height = "auto";

  const responseText = appendMessage("assistant", "");
  const assistantMessage = { role: "assistant", content: "" };
  setBusy(true);
  setStatus("Jemini sedang berpikir…", "loading");

  try {
    const history = messages.slice(-MAX_HISTORY_MESSAGES);
    const stream = await engine.chat.completions.create({
      messages: [{ role: "system", content: SYSTEM_PROMPT }, ...history],
      stream: true,
      temperature: 0.7,
    });

    for await (const chunk of stream) {
      const text = chunk.choices[0]?.delta?.content ?? "";
      assistantMessage.content += text;
      responseText.textContent = assistantMessage.content;
      elements.conversation.scrollTop = elements.conversation.scrollHeight;
    }

    messages.push(assistantMessage);
    saveMessages();
    setStatus("AI siap di perangkat ini", "ready");
  } catch (error) {
    console.error("Jemini gagal menghasilkan jawaban:", error);
    responseText.textContent =
      "Maaf, terjadi kesalahan saat membuat jawaban. Coba kirim pesan lagi.";
    if (assistantMessage.content) messages.push(assistantMessage);
    saveMessages();
    setStatus("Terjadi kesalahan", "");
  } finally {
    setBusy(false);
    if (engine) {
      elements.messageInput.focus();
      if (elements.modelStatus.textContent === "Terjadi kesalahan") {
        setStatus("AI siap di perangkat ini", "ready");
      }
    }
  }
}

function startNewChat() {
  if (isGenerating) return;
  messages = [];
  saveMessages();
  renderMessages();
  elements.messageInput.value = "";
  if (engine) elements.messageInput.focus();
}

elements.loadButton.addEventListener("click", loadModel);
elements.chatForm.addEventListener("submit", sendMessage);
elements.newChatButton.addEventListener("click", startNewChat);
elements.messageInput.addEventListener("input", () => {
  elements.messageInput.style.height = "auto";
  elements.messageInput.style.height = `${elements.messageInput.scrollHeight}px`;
});
elements.messageInput.addEventListener("keydown", (event) => {
  if (event.key === "Enter" && !event.shiftKey) {
    event.preventDefault();
    elements.chatForm.requestSubmit();
  }
});

renderMessages();
