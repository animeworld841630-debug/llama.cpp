
package com.example.llama

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.arm.aichat.AiChat
import com.arm.aichat.InferenceEngine
import com.arm.aichat.gguf.GgufMetadata
import com.arm.aichat.gguf.GgufMetadataReader
import com.google.android.material.floatingactionbutton.FloatingActionButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.UUID

class MainActivity : AppCompatActivity() {

    // Android views
    private lateinit var ggufTv: TextView
    private lateinit var messagesRv: RecyclerView
    private lateinit var userInputEt: EditText
    private lateinit var userActionFab: FloatingActionButton
    private lateinit var orb: OrbView

    // Arm AI Chat inference engine
    private lateinit var engine: InferenceEngine
    private var generationJob: Job? = null

    // Voice input
    private var recognizer: SpeechRecognizer? = null

    // Conversation states
    private var isModelReady = false
    private var isBusy = true
    private var currentModel: String? = null
    private var needsContext = true
    private var chatCount = 0
    private val messages = mutableListOf<Message>()
    private val lastAssistantMsg = StringBuilder()
    private val messageAdapter = MessageAdapter(messages)

    private val prefs by lazy { getSharedPreferences("happy", Context.MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)
        onBackPressedDispatcher.addCallback { Log.w(TAG, "Ignore back press for simplicity") }

        ggufTv = findViewById(R.id.gguf)
        messagesRv = findViewById(R.id.messages)
        messagesRv.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        messagesRv.adapter = messageAdapter
        userInputEt = findViewById(R.id.user_input)
        userActionFab = findViewById(R.id.fab)
        orb = findViewById(R.id.orb)
        findViewById<TextView>(R.id.models).setOnClickListener { showModels() }

        currentModel = prefs.getString(KEY_MODEL, null)
        loadChat()
        enableCopy()

        userActionFab.isEnabled = false
        lifecycleScope.launch {
            engine = withContext(Dispatchers.Default) {
                AiChat.getInferenceEngine(applicationContext)
            }
            restoreModel()
        }

        userActionFab.setOnClickListener {
            JarvisVoice.stop()
            orb.setSpeaking(false)
            if (isModelReady) {
                if (userInputEt.text.isNullOrBlank()) {
                    startListening()
                } else {
                    handleUserInput()
                }
            } else {
                getContent.launch(arrayOf("*/*"))
            }
        }
    }

    /** Listen to the microphone once and turn speech into text */
    private fun startListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 7)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Speech recognition is not available", Toast.LENGTH_LONG).show()
            return
        }
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).also { sr ->
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    Toast.makeText(this@MainActivity, "Listening...", Toast.LENGTH_SHORT).show()
                    orb.setSpeaking(true)
                }

                override fun onResults(results: Bundle?) {
                    orb.setSpeaking(false)
                    val said = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        ?.lowercase()
                        .orEmpty()
                    if (said.isEmpty()) return
                    if (said.startsWith("happy ")) {
                        val command = said.removePrefix("happy ").trim()
                        if (!runCommand(command, instant = true)) {
                            userInputEt.setText(command)
                            handleUserInput()
                        }
                    } else {
                        userInputEt.setText(said)
                        handleUserInput()
                    }
                }

                override fun onError(error: Int) {
                    orb.setSpeaking(false)
                    Toast.makeText(this@MainActivity, "Didn't catch that", Toast.LENGTH_SHORT).show()
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            sr.startListening(intent)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 7 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startListening()
        }
    }

    override fun onDestroy() {
        recognizer?.destroy()
        super.onDestroy()
    }

    /** List the downloaded models and switch to the one tapped */
    private fun showModels() {
        if (isBusy || generationJob?.isActive == true) {
            Toast.makeText(this, "Please wait", Toast.LENGTH_SHORT).show()
            return
        }
        val names = ensureModelsDirectory().listFiles().orEmpty()
            .map { it.name }
            .filter { it.endsWith(FILE_EXTENSION_GGUF) }
            .sorted()
        val labels = names.map {
            val label = it.removeSuffix(FILE_EXTENSION_GGUF)
            if (it == currentModel && isModelReady) "✓ " + label else label
        } + "+ Add new model"

        AlertDialog.Builder(this)
            .setTitle("Models")
            .setItems(labels.toTypedArray()) { _, i ->
                if (i == names.size) {
                    getContent.launch(arrayOf("*/*"))
                } else if (names[i] != currentModel || !isModelReady) {
                    switchModel(names[i])
                }
            }
            .show()
    }

    private fun switchModel(name: String) {
        startLoading()
        lifecycleScope.launch {
            try {
                loadModel(File(ensureModelsDirectory(), name))
                useModel(name)
                showReady()
            } catch (e: Exception) {
                loadFailed(e)
            }
        }
    }

    /** Remember this model and show its own chat */
    private fun useModel(name: String) {
        currentModel = name
        prefs.edit().putString(KEY_MODEL, name).apply()
        loadChat()
    }

    private fun startLoading() {
        isBusy = true
        isModelReady = false
        userInputEt.isEnabled = false
        userActionFab.isEnabled = false
    }

    private suspend fun loadFailed(e: Exception) {
        Log.e(TAG, "Model failed to load", e)
        unload()
        isBusy = false
        userInputEt.hint = "Couldn't load. Try another model"
        userActionFab.setImageResource(R.drawable.outline_folder_open_24)
        userActionFab.isEnabled = true
    }

    /** Long-press any message to copy it */
    private fun enableCopy() {
        messagesRv.addOnChildAttachStateChangeListener(
            object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(view: View) {
                    view.setOnLongClickListener {
                        messages.getOrNull(messagesRv.getChildAdapterPosition(it))?.let { msg ->
                            val clipboard =
                                getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("message", msg.content))
                            Toast.makeText(this@MainActivity, "Copied", Toast.LENGTH_SHORT).show()
                        }
                        true
                    }
                }

                override fun onChildViewDetachedFromWindow(view: View) {}
            })
    }

    /** Each model has its own chat file */
    private fun chatFile() = currentModel?.let { File(filesDir, "chat_" + it + ".json") }

    private fun saveChat() {
        val target = chatFile() ?: return
        val array = JSONArray()
        messages.forEach {
            array.put(JSONObject().put("id", it.id).put("content", it.content).put("isUser", it.isUser))
        }
        val tmp = File(filesDir, "chat.tmp")
        tmp.writeText(array.toString())
        tmp.renameTo(target)
    }

    private fun loadChat() {
        messages.clear()
        chatFile()?.let { file ->
            val old = File(filesDir, "chat.json")
            if (old.exists() && !file.exists()) old.renameTo(file)
            if (file.exists()) {
                runCatching {
                    val array = JSONArray(file.readText())
                    for (i in 0 until array.length()) {
                        val o = array.getJSONObject(i)
                        messages.add(Message(o.getString("id"), o.getString("content"), o.getBoolean("isUser")))
                    }
                }.onFailure { Log.e(TAG, "Could not load chat", it) }
            }
        }
        messageAdapter.notifyDataSetChanged()
    }

    /** Load the last used model without asking again */
    private suspend fun restoreModel() {
        val state = engine.state.first {
            it is InferenceEngine.State.Initialized ||
                it is InferenceEngine.State.ModelReady ||
                it is InferenceEngine.State.Error
        }
        if (state is InferenceEngine.State.ModelReady) {
            showReady()
            return
        }
        val file = currentModel?.let { File(ensureModelsDirectory(), it) }
        if (file != null && file.exists()) {
            try {
                loadModel(file)
                showReady()
            } catch (e: Exception) {
                loadFailed(e)
            }
            return
        }
        isBusy = false
        userActionFab.isEnabled = true
    }

    private fun showReady() {
        isBusy = false
        isModelReady = true
        userInputEt.hint = "Type, or tap send to talk"
        userInputEt.isEnabled = true
        userActionFab.setImageResource(R.drawable.outline_send_24)
        userActionFab.isEnabled = true
    }

    private val getContent = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        Log.i(TAG, "Selected file uri: " + uri)
        uri?.let { handleSelectedModel(it) }
    }

    /**
     * Handles the file Uri from getContent result
     */
    private fun handleSelectedModel(uri: Uri) {
        startLoading()
        userInputEt.hint = "Parsing GGUF..."
        ggufTv.text = "Parsing metadata from selected file"

        lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val metadata = checkNotNull(contentResolver.openInputStream(uri)?.use {
                        GgufMetadataReader.create().readStructuredMetadata(it)
                    })
                    withContext(Dispatchers.Main) {
                        ggufTv.text = metadata.toString()
                    }
                    val modelName = metadata.filename() + FILE_EXTENSION_GGUF
                    checkNotNull(contentResolver.openInputStream(uri)?.use { input ->
                        ensureModelFile(modelName, input)
                    })
                }
                loadModel(file)
                useModel(file.name)
                showReady()
            } catch (e: Exception) {
                loadFailed(e)
            }
        }
    }

    /**
     * Prepare the model file within app's private storage
     */
    private suspend fun ensureModelFile(modelName: String, input: InputStream): File =
        withContext(Dispatchers.IO) {
            File(ensureModelsDirectory(), modelName).also { file ->
                if (!file.exists()) {
                    withContext(Dispatchers.Main) {
                        userInputEt.hint = "Copying file..."
                    }
                    // Copy to a temp file so a half-finished copy is never used
                    val tmp = File(file.path + ".tmp")
                    FileOutputStream(tmp).use { input.copyTo(it) }
                    check(tmp.renameTo(file)) { "Could not save model" }
                }
            }
        }

    /** Free the loaded model, if there is one */
    private suspend fun unload() = withContext(Dispatchers.IO) {
        val state = engine.state.value
        if (state is InferenceEngine.State.ModelReady || state is InferenceEngine.State.Error) {
            engine.cleanUp()
        }
    }

    /**
     * Load the model file from the app private storage
     */
    private suspend fun loadModel(modelFile: File) {
        withContext(Dispatchers.IO) {
            withContext(Dispatchers.Main) {
                userInputEt.hint = "Loading model..."
            }
            unload()
            needsContext = true
            chatCount = 0
            engine.loadModel(modelFile.path)
            // Gemma has no system role, so its instruction goes inside each message instead
            if (!modelFile.name.contains("gemma", ignoreCase = true)) {
                engine.setSystemPrompt(SYSTEM_PROMPT)
            }
        }
    }

    /**
     * Phone control. Returns true if the text was a command.
     * Commands: next, back, home, recents, scroll up, scroll down, open app name
     * When instant is true (spoken), there is no five second wait.
     */
    private fun runCommand(text: String, instant: Boolean = false): Boolean {
        val isCommand = text == "next" || text == "back" || text == "home" ||
            text == "recents" || text == "scroll up" || text == "scroll down" ||
            text.startsWith("open ")
        if (!isCommand) return false

        val service = HappyControlService.instance
        if (service == null) {
            Toast.makeText(this, "Turn on Happy AI in Settings, Accessibility", Toast.LENGTH_LONG).show()
            return true
        }
        userInputEt.text = null

        if (text.startsWith("open ")) {
            val ok = openApp(text.removePrefix("open ").trim())
            if (!ok) Toast.makeText(this, "App not found", Toast.LENGTH_SHORT).show()
            return true
        }

        val action = Runnable {
            when (text) {
                "next", "scroll down" -> service.swipeUp()
                "scroll up" -> service.swipeDown()
                "back" -> service.goBack()
                "home" -> service.goHome()
                "recents" -> service.openRecents()
            }
        }
        if (instant) {
            action.run()
        } else {
            Toast.makeText(this, "Doing it in 5 seconds", Toast.LENGTH_SHORT).show()
            Handler(mainLooper).postDelayed(action, 5000)
        }
        return true
    }

    /** Find an installed app by name and launch it */
    private fun openApp(name: String): Boolean {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
        val match = apps.firstOrNull {
            it.loadLabel(packageManager).toString().lowercase().contains(name)
        } ?: return false
        val intent = packageManager.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        return true
    }

    /**
     * Validate and send the user message into InferenceEngine
     */
    private fun handleUserInput() {
        val typed = userInputEt.text.toString().trim().lowercase()
        if (runCommand(typed)) return

        userInputEt.text.toString().also { userMsg ->
            if (userMsg.isEmpty()) {
                Toast.makeText(this, "Input message is empty!", Toast.LENGTH_SHORT).show()
            } else {
                userInputEt.text = null
                userInputEt.isEnabled = false
                userActionFab.isEnabled = false

                val isGemma = currentModel?.contains("gemma", ignoreCase = true) == true
                // After a model loads, remind it of the last few clean saved messages
                val history = if (needsContext && !isGemma) {
                    messages.filter { it.content.isNotBlank() && !it.content.contains("Assistant") }
                        .takeLast(4)
                        .joinToString("\n") {
                            (if (it.isUser) "User: " else "Happy: ") + it.content.take(200)
                        }
                } else ""
                needsContext = false
                // Gemma has no system role, so give it the instruction inside the message
                val sirNote = if (isGemma) "You are Happy. Call me sir. Answer briefly.\n\n" else ""
                val prompt = if (history.isBlank()) sirNote + userMsg
                else sirNote + "Our earlier chat:\n" + history + "\n\nNew message: " + userMsg

                messages.add(Message(UUID.randomUUID().toString(), userMsg, true))
                lastAssistantMsg.clear()
                messages.add(Message(UUID.randomUUID().toString(), lastAssistantMsg.toString(), false))
                messageAdapter.notifyItemRangeInserted(messages.size - 2, 2)
                saveChat()

                orb.setSpeaking(true)
                generationJob = lifecycleScope.launch(Dispatchers.Default) {
                    engine.sendUserPrompt(prompt)
                        .onCompletion {
                            withContext(NonCancellable + Dispatchers.Main) {
                                saveChat()
                                JarvisVoice.speak(applicationContext, lastAssistantMsg.toString()) { orb.setSpeaking(it) }
                                userInputEt.isEnabled = true
                                userActionFab.isEnabled = true
                                chatCount++
                                if (chatCount >= 5 || lastAssistantMsg.isBlank()) {
                                    currentModel?.let { switchModel(it) }
                                }
                            }
                        }.collect { token ->
                            withContext(Dispatchers.Main) {
                                val last = messages.size - 1
                                check(last >= 0 && !messages[last].isUser)
                                messages[last] = messages[last].copy(
                                    content = lastAssistantMsg.append(token).toString()
                                )
                                messageAdapter.notifyItemChanged(last)
                            }
                        }
                }
            }
        }
    }

    /**
     * Create the models directory if not exist.
     */
    private fun ensureModelsDirectory() =
        File(filesDir, DIRECTORY_MODELS).also {
            if (it.exists() && !it.isDirectory) { it.delete() }
            if (!it.exists()) { it.mkdir() }
        }

    override fun onStop() {
        JarvisVoice.stop()
        orb.setSpeaking(false)
        generationJob?.cancel()
        saveChat()
        super.onStop()
    }

    companion object {
        private val TAG = MainActivity::class.java.simpleName

        private const val DIRECTORY_MODELS = "models"
        private const val FILE_EXTENSION_GGUF = ".gguf"
        private const val KEY_MODEL = "model_name"
        private const val SYSTEM_PROMPT =
            "You are Happy, a calm assistant like Jarvis. " +
            "Always call me sir. Keep answers short."
    }
}

fun GgufMetadata.filename(): String {
    val name = basic.name
    if (name != null) {
        val size = basic.sizeLabel
        return if (size != null) name + "-" + size else name
    }
    val arch = architecture?.architecture ?: "model"
    return arch + "-" + System.currentTimeMillis().toString()
}
 
